package cn.satori.mahjong.client;

import static cn.satori.mahjong.client.SalasasaClientCapture.*;

import java.util.Optional;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.narration.ScreenNarrationCollector;
import cn.salasasa.platform.PlatformText;
import cn.salasasa.platform.RoomRuleSummary;

/** Render both states of the real Guobiao form, then save and reopen the chosen weather. */
final class JinluoCapture {
    static void run(ClientGameTestContext ctx) {
        String scene="57-jinluo-weather";
        ctx.getInput().setCursorPos(2,2);
        ctx.runOnClient(mc->click(mc,"设定游戏规则"));
        waitPage(ctx,SalasasaClient.Page.RULES);
        ctx.runOnClient(mc->{
            mc.screen.mouseScrolled(mc.screen.width/2.,mc.screen.height/2.,0,-100);
            if(caption(mc,"金锣天气").isPresent())throw new AssertionError("Disabled mode still exposes weather");
            if(!caption(mc,"金锣赛").orElseThrow().getMessage().getString().equals("关闭"))throw new AssertionError("Unexpected initial value");
        });
        frames(ctx,scene,0,12);
        ctx.runOnClient(mc->{
            press(mc,caption(mc,"金锣赛").orElseThrow());
            mc.screen.mouseScrolled(mc.screen.width/2.,mc.screen.height/2.,0,-100);
            if(caption(mc,"金锣天气").isEmpty())throw new AssertionError("Enabling failed to expose weather");
        });
        frames(ctx,scene,12,24);
        ctx.runOnClient(mc->press(mc,caption(mc,"金锣天气").orElseThrow()));
        frames(ctx,scene,24,36);
        ctx.runOnClient(mc->{
            press(mc,caption(mc,"金锣赛").orElseThrow());
            if(caption(mc,"金锣天气").isPresent())throw new AssertionError("Weather did not hide on disable");
        });
        frames(ctx,scene,36,46);
        ctx.runOnClient(mc->{
            press(mc,caption(mc,"金锣赛").orElseThrow());
            mc.screen.mouseScrolled(mc.screen.width/2.,mc.screen.height/2.,0,-100);
            if(!caption(mc,"金锣天气").orElseThrow().getMessage().getString().equals("门风＋场风"))throw new AssertionError("Re-enabling discarded the last choice");
            click(mc,"创建房间");
        });
        waitPage(ctx,SalasasaClient.Page.SEAT);
        ctx.waitFor(mc->SalasasaClient.flag(SalasasaClient.INSTANCE.seat,"created"));
        var options=ctx.computeOnClient(mc->SalasasaClient.INSTANCE.seat.getAsJsonObject("options").deepCopy());
        if(!options.get("jinluo_mode").getAsBoolean() || !options.get("jinluo_weather").getAsString().equals("seat_round_winds"))
            throw new AssertionError("Game server did not keep the displayed mode and weather");
        verifyEffectiveForm(ctx);
    }

    private static void verifyEffectiveForm(ClientGameTestContext ctx) {
        var c=SalasasaClient.INSTANCE;
        ctx.runOnClient(mc->{
            mc.getWindow().setWindowed(860,480);mc.options.guiScale().set(2);mc.resizeDisplay();
            ((SalasasaScreen)mc.screen).editTableRules();
        });
        ctx.waitFor(mc->mc.screen!=null && mc.screen.width==430 && c.page==SalasasaClient.Page.RULES);
        ctx.runOnClient(mc->{
            checkbox(mc,"允许错和",false,true);
            checkbox(mc,"天地人和",false,true);
            find(mc,()->buttons(mc).stream().filter(b->b.getMessage().getString().equals(PlatformText.value("8 番")) && !b.active).findFirst());
        });
        snap(ctx,"860-locked-minimum");
        ctx.runOnClient(mc->{
            clickOption(mc,"金锣赛");
            checkbox(mc,"允许错和",true,true);
            checkbox(mc,"天地人和",true,true);
            checkbox(mc,"听牌番数提示",true,false);
            minimum(mc).setValue("14");
            clickOption(mc,"金锣赛");
            clickOption(mc,"听牌番数提示");
            checkbox(mc,"允许错和",false,true);
            clickOption(mc,"金锣赛");
            if(!minimum(mc).getValue().equals("14"))throw new AssertionError("Valid threshold draft was lost");
            minimum(mc).setValue("12x");
            clickOption(mc,"金锣赛");
            clickOption(mc,"金锣赛");
            if(!minimum(mc).getValue().equals("12x"))throw new AssertionError("Incomplete threshold draft was lost");
            click(mc,"保存规则");
            if(c.page!=SalasasaClient.Page.RULES || !c.message.contains(PlatformText.tr("salasasa.ui.requires_a_whole_number")))
                throw new AssertionError("An invalid ordinary threshold was submitted");
            clickOption(mc,"金锣赛");
            if(c.message.contains(PlatformText.tr("salasasa.ui.requires_a_whole_number")))
                throw new AssertionError("Locked threshold still shows the ordinary draft validation message");
            checkbox(mc,"允许错和",false,true);
            checkbox(mc,"天地人和",false,true);
        });
        snap(ctx,"860-locked-opening-wins");
        ctx.runOnClient(mc->click(mc,"保存规则"));
        ctx.waitFor(mc->c.page==SalasasaClient.Page.SEAT && SalasasaClient.flag(c.seat,"created"));
        ctx.runOnClient(mc->{
            var saved=c.seat.getAsJsonObject("options");
            if(!saved.get("open_cuohe").getAsBoolean() || !saved.get("tian_di_ren_he").getAsBoolean()
                    || saved.get("hepai_limit").getAsInt()!=8 || !saved.get("jinluo_weather").getAsString().equals("seat_round_winds"))
                throw new AssertionError("Server saved a draft rather than the fixed room rules");
            var rows=RoomRuleSummary.rows(saved,"国标");
            if(!rows.contains(new RoomRuleSummary.Row("起和门槛","8 番")))throw new AssertionError("Waiting room minimum");
            var list=mc.screen.children().stream().filter(RoomRulesList.class::isInstance).map(RoomRulesList.class::cast).findFirst().orElseThrow();
            mc.screen.mouseScrolled(list.getX()+8,list.getY()+12,0,-100);
        });
        snap(ctx,"860-effective-room");
        ctx.runOnClient(mc->((SalasasaScreen)mc.screen).editTableRules());
        waitPage(ctx,SalasasaClient.Page.RULES);
        ctx.runOnClient(mc->{
            clickOption(mc,"金锣赛");
            if(!minimum(mc).getValue().equals("8"))throw new AssertionError("Reopen must start from the saved effective limit");
            minimum(mc).setValue("16");
            numeric(mc,"步时").setValue("broken");
            click(mc,"保存规则");
            String stepError="步时"+PlatformText.tr("salasasa.ui.requires_a_whole_number");
            if(!c.message.equals(stepError))throw new AssertionError("Missing ordinary turn-time error");
            clickOption(mc,"金锣赛");
            if(!c.message.equals(stepError))throw new AssertionError("Jinluo cleared another option's validation message");
            click(mc,"保存规则");
            if(!c.message.equals(stepError) || c.page!=SalasasaClient.Page.RULES)
                throw new AssertionError("Jinluo submitted a bad turn time");
        });
        snap(ctx,"860-independent-step-error");
        ctx.runOnClient(mc->{
            clickOption(mc,"金锣赛");
            numeric(mc,"步时").setValue("5");
            if(!minimum(mc).getValue().equals("16"))throw new AssertionError("Ordinary limit draft not restored");
            minimum(mc).setValue("18x");
            click(mc,"保存规则");
            if(!c.message.equals("起和门槛"+PlatformText.tr("salasasa.ui.requires_a_whole_number")))throw new AssertionError("Invalid second edit accepted");
            minimum(mc).setValue("16");
            click(mc,"保存规则");
        });
        ctx.waitFor(mc->c.page==SalasasaClient.Page.SEAT && c.seat.getAsJsonObject("options").get("hepai_limit").getAsInt()==16
                && !c.seat.getAsJsonObject("options").get("jinluo_mode").getAsBoolean());
        snap(ctx,"860-ordinary-edited");
    }

    private static void snap(ClientGameTestContext ctx,String name){ctx.waitTicks(5);ctx.takeScreenshot("clip-jinluo-"+name);}

    private static <T> T find(Minecraft mc,java.util.function.Supplier<Optional<T>> item){
        double x=mc.screen.width*.70, y=mc.screen.height*.50;
        mc.screen.mouseScrolled(x,y,0,100);
        for(int i=0;i<30;i++){
            var found=item.get();if(found.isPresent())return found.get();
            if(!mc.screen.mouseScrolled(x,y,0,-1))break;
        }
        throw new AssertionError("Rule control missing");
    }

    private static EditBox minimum(Minecraft mc){
        return numeric(mc,"起和门槛");
    }

    private static EditBox numeric(Minecraft mc,String name){
        return find(mc,()->mc.screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast)
                .filter(e->e.getMessage().getString().equals(name)).findFirst());
    }

    private static void clickOption(Minecraft mc,String name){
        var b=find(mc,()->caption(mc,name));
        if(!b.active)throw new AssertionError("Disabled "+name);
        press(mc,b);
    }

    private static void checkbox(Minecraft mc,String name,boolean active,boolean on){
        var b=find(mc,()->caption(mc,name));
        if(b.active!=active || !b.getMessage().getString().equals(on?"开启":"关闭"))
            throw new AssertionError(name+" active="+b.active+" value="+b.getMessage().getString());
    }
    private static Optional<Button> caption(Minecraft mc,String name) {
        return buttons(mc).stream().filter(b->{
            var narration=new ScreenNarrationCollector();
            narration.update(b::updateNarration);
            return narration.collectNarrationText(true).contains(name+" · ");
        }).findFirst();
    }
}
