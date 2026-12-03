package cn.satori.mahjong.client;

import static cn.satori.mahjong.client.SalasasaClientCapture.*;

import cn.satori.mahjong.protocol.TableScene;
import com.google.gson.JsonElement;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;

/** Real client, integrated world and bundled local rules engine. No platform account or remote players. */
final class LocalBotsCapture {
    static void run(ClientGameTestContext ctx) {
        if (Boolean.getBoolean("salasasa.localBotTiming")) {
            LocalBotTiming.run(ctx);
            return;
        }
        var c=SalasasaClient.INSTANCE;
        ctx.getInput().setCursorPos(2,2);
        if (System.getProperty("salasasa.probeAccount") != null) LocalExtrasCapture.signIn(ctx);
        ctx.runOnClient(mc -> click(mc,"设定游戏规则"));
        waitPage(ctx,SalasasaClient.Page.RULES);
        ctx.runOnClient(mc -> click(mc,"创建房间"));
        ctx.waitFor(mc -> c.page==SalasasaClient.Page.SEAT && SalasasaClient.flag(c.seat,"created"));
        var summary = "51-local-room-rule-list";
        frames(ctx,summary,0,8);
        ctx.runOnClient(mc -> {
            var list=ruleList(mc);
            var slots=buttons(mc).stream().filter(b->b.getMessage().getString().equals("添加机器人")).toList();
            if(slots.size()!=3 || slots.stream().anyMatch(b->!b.active || b.getRight()>list.getX()))
                throw new AssertionError("Expected three empty player slots to the left of the rule list");
            if(slots.stream().map(AbstractWidget::getY).distinct().count()!=2 || slots.stream().map(AbstractWidget::getX).distinct().count()!=2)
                throw new AssertionError("Empty player slots do not follow a 2 x 2 arrangement");
            if(!mc.screen.mouseScrolled(list.getX()+list.getWidth()/2.,list.getY()+list.getHeight()/2.,0,-3) || list.scrollAmount()<=0)
                throw new AssertionError("No wheel input on the room rule list");
        });
        frames(ctx,summary,8,19);
        ctx.runOnClient(mc->{
            var list=ruleList(mc);
            double x=list.getRight()-3,y=list.getY()+8;
            var click=new MouseButtonEvent(x,y,new MouseButtonInfo(0,0));
            var end=new MouseButtonEvent(x,list.getBottom()-7,new MouseButtonInfo(0,0));
            if(!mc.screen.mouseClicked(click,false) || !mc.screen.mouseDragged(end,0,end.y()-y))
                throw new AssertionError("Rule scrollbar drag was not handled");
            mc.screen.mouseReleased(end);
            if(list.scrollAmount()<list.maxScrollAmount()-.5)throw new AssertionError("Rule list did not reach its final entries");
        });
        frames(ctx,summary,19,32);
        String bots="52-add-local-bots";
        frames(ctx,bots,0,4);
        var botNames=List.of("麻雀罗伯特","牌效罗伯特","高性能罗伯特");
        for(int i=0;i<3;i++) {
            int expected=i+1;
            ctx.runOnClient(mc -> click(mc,"添加机器人"));
            ctx.waitFor(mc->visible(mc,"麻雀罗伯特"));
            if(i==0) {
                ctx.runOnClient(mc->{if(!visible(mc,"牌效罗伯特") || !visible(mc,"高性能罗伯特"))throw new AssertionError("Missing bot options");});
                frames(ctx,bots,4,10);
            }
            var botName=botNames.get(i);
            ctx.runOnClient(mc -> click(mc,botName));
            ctx.waitFor(mc->botCount()==expected);
            frames(ctx,bots,10+i*6,16+i*6);
        }
        ctx.runOnClient(mc -> click(mc,"移除"));
        ctx.waitFor(mc->botCount()==2);
        ctx.runOnClient(mc -> click(mc,"添加机器人"));
        ctx.waitFor(mc->visible(mc,"麻雀罗伯特"));
        ctx.runOnClient(mc -> click(mc,"麻雀罗伯特"));
        ctx.waitFor(mc->botCount()==3 && SalasasaClient.flag(c.seat,"canStart"));
        ctx.runOnClient(mc->{
            var kinds=c.seat.getAsJsonArray("seats").asList().stream().map(JsonElement::getAsJsonObject).filter(v->SalasasaClient.flag(v,"bot"))
                    .map(v->v.get("botKind").getAsInt()).collect(java.util.stream.Collectors.toSet());
            if(!kinds.equals(Set.of(0,2,3)))throw new AssertionError("Expected three distinct engine bots: "+kinds);
        });
        frames(ctx,bots,28,32);
        String game="53-human-three-local-bots";
        frames(ctx,game,0,4);
        ctx.runOnClient(mc -> click(mc,"开始对局"));
        // Wait for this newly created table to publish a live deal.
        ctx.waitFor(mc -> c.page==SalasasaClient.Page.GAME && c.board.active && !c.board.id.isBlank(), 2400);
        if (System.getProperty("salasasa.probeAccount") != null) LocalExtrasCapture.dropAccountAndSendSticker(ctx);
        frames(ctx,game,4,12);
        Set<Integer> discarding=new HashSet<>();
        var manual=new SortedDiscardCheck();
        int next=12;
        long deadline=System.nanoTime()+java.time.Duration.ofMinutes(2).toNanos();
        for(int i=0;System.nanoTime()<deadline && (discarding.size()<4 || !manual.verified);i++) {
            ctx.runOnClient(mc->{
                var scene=c.board.scene();
                scene.sample(scene.now()).stream().filter(t->t.key().startsWith("river-")).map(TableScene.Tile::seat).forEach(discarding::add);
                if(manual.drive(mc,c))return;
                var enabled=buttons(mc).stream().filter(b->b.active).toList();
                var action=enabled.stream().filter(b->b.getMessage().getString().startsWith("补")).findFirst()
                        .or(()->enabled.stream().filter(b->b.getMessage().getString().endsWith("跳过")).findFirst())
                        .or(()->enabled.stream().filter(b->b.getY()==mc.screen.height-24).findFirst());
                action.ifPresent(b->press(mc,b));
            });
            if(next<26 && i%3==0) {frames(ctx,game,next,next+1);next++;}
            ctx.waitTicks(3);
        }
        if(discarding.size()!=4 || !manual.verified) {
            ctx.takeScreenshot("local-bots-stalled");
            String state=ctx.computeOnClient(mc->c.page+" "+c.message+" buttons="+buttons(mc).stream().filter(b->b.active).map(b->b.getMessage().getString()).toList());
            throw new AssertionError("Local game did not receive four distinct discards: "+discarding+"; "+state+" "+manual);
        }
        frames(ctx,game,next,32);
        try { Files.writeString(Path.of("local-bots-verified.txt"),"Native room: three bot seats, wheel and dragged scrollbar, add/remove, start and four distinct discarding seats in the bundled engine.\nSorted manual cut: "+manual+"\n"); }
        catch(IOException e){throw new UncheckedIOException(e);}
    }

    private static RoomRulesList ruleList(Minecraft mc) {
        return mc.screen.children().stream().filter(RoomRulesList.class::isInstance)
                .map(RoomRulesList.class::cast).findFirst().orElseThrow();
    }
    private static long botCount() {
        return SalasasaClient.INSTANCE.seat.getAsJsonArray("seats").asList().stream().map(JsonElement::getAsJsonObject)
                .filter(s->SalasasaClient.flag(s,"bot") && SalasasaClient.flag(s,"ready")).count();
    }
}

