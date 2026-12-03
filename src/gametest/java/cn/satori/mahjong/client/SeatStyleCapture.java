package cn.satori.mahjong.client;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

/** Record the same production table and riders while the real style-preview key cycles. */
final class SeatStyleCapture {
    private static final List<SeatLobbyStyle> STYLES=List.of(SeatLobbyStyle.CURRENT,SeatLobbyStyle.FELT,SeatLobbyStyle.PAPER,SeatLobbyStyle.INK);
    private static final List<String> SLUGS=List.of("current","a","b","c");
    private final int peer;
    private final Path dir;
    private final Consumer<String> report;
    private final BiConsumer<Minecraft,String> shot;
    private int index,ticks,frame;
    private boolean done, checkingProfile;
    private int profileUid;

    SeatStyleCapture(int peer,Path dir,Consumer<String> report,BiConsumer<Minecraft,String> shot){
        this.peer=peer;this.dir=dir;this.report=report;this.shot=shot;
    }

    void drive(Minecraft mc,SalasasaScreen screen,int owner) {
        if(done)return;
        if(owner!=0 || screen.c.seatLayout!=SeatLobbyLayout.UNDER)throw new AssertionError("Original owner/layout changed");
        if(ticks==0)SeatLayoutCapture.neutral(mc);
        ticks++;
        if(ticks<3)return;
        var expected=STYLES.get(index%4);
        if(screen.c.seatStyle!=expected)throw new AssertionError("Real F7 did not select "+expected+"; currently "+screen.c.seatStyle);
        if(peer==0 && ticks%2==0)shot.accept(mc,"clip-61-seat-style-cycle-"+String.format(Locale.ROOT,"%04d",frame++));
        if(ticks==20) {
            verify(mc,screen,owner,expected);
            if(index<4 && peer<2)shot.accept(mc,"style-"+SLUGS.get(index)+"-"+(peer==0?"host":"guest"));
            mark();
        }
        if(ticks<30 || !all())return;
        if(index==4) {
            if(peer==0) {
                var west=screen.c.seat.getAsJsonArray("seats").get(1).getAsJsonObject();
                profileUid=west.get("platformId").getAsInt();
                var profile=screen.children().stream().filter(SeatLobbyAction.class::isInstance).map(SeatLobbyAction.class::cast)
                        .filter(b->b.chair()==1 && b.getMessage().getString().equals("资料")).findFirst().orElseThrow();
                checkingProfile=true;
                LanPeerHarness.press(profile);
            } else finish();
            return;
        }
        f7(mc);
        index++;ticks=0;
    }
    boolean profile(Minecraft mc) {
        if(!checkingProfile)return false;
        var c=SalasasaClient.INSTANCE;
        if(!(mc.screen instanceof TableToolsScreen))throw new AssertionError("Profile control did not open the native profile screen");
        if(c.tools.profile.isEmpty())return true;
        if(c.tools.profileUid!=profileUid || !SalasasaClient.str(c.tools.profile.getAsJsonObject("user_settings"),"username","").equals("Kohaku"))
            throw new AssertionError("Profile did not match the authenticated west seat");
        LanPeerHarness.press(SalasasaClientCapture.buttons(mc).stream().filter(b->b.active && b.getMessage().getString().equals("返回")).findFirst().orElseThrow());
        if(!(mc.screen instanceof SalasasaScreen) || c.page!=SalasasaClient.Page.SEAT)throw new AssertionError("Back lost the original table");
        checkingProfile=false;
        report.accept("verified west profile belongs to Kohaku, original seat remains uncreated");
        finish();return true;
    }
    private void finish() {
        report.accept("verified four looks with real F7; original owner and under-seat controls preserved");
        done=true;
    }

    private static void verify(Minecraft mc,SalasasaScreen screen,int owner,SeatLobbyStyle style) {
        var controls=SalasasaClientCapture.buttons(mc);
        var cards=controls.stream().filter(WaitingSeat.class::isInstance).map(WaitingSeat.class::cast).toList();
        if(cards.size()!=4 || cards.stream().anyMatch(c->c.host()!=(c.chair()==owner)))throw new AssertionError("Missing seat or wrong crown");
        var rules=controls.stream().filter(b->b.getMessage().getString().equals("设定游戏规则")).findFirst().orElseThrow();
        boolean host=SalasasaClient.flag(screen.c.seat,"host");
        if(rules.active!=host)throw new AssertionError("Rule control disagrees with authority");
        String profileText=switch(style){case CURRENT,INK->"资料";case FELT->"查看资料";case PAPER->"个人资料";};
        var actions=controls.stream().filter(SeatLobbyAction.class::isInstance).map(SeatLobbyAction.class::cast).toList();
        var profiles=actions.stream().filter(b->b.getMessage().getString().equals(profileText)).toList();
        var transfers=actions.stream().filter(b->b.getMessage().getString().equals("转移房主")).toList();
        if(profiles.size()!=4 || transfers.size()!=4)throw new AssertionError("Wrong controls for "+style);
        for(var card:cards) {
            var data=screen.c.seat.getAsJsonArray("seats").get(card.chair()).getAsJsonObject();
            var profile=profiles.stream().filter(b->b.chair()==card.chair()).findFirst().orElseThrow();
            var transfer=transfers.stream().filter(b->b.chair()==card.chair()).findFirst().orElseThrow();
            if(profile.active!=data.has("platformId") || transfer.active!=(host && card.chair()!=owner && data.has("uuid"))
                    || profile.getY()<=card.getY() || transfer.getY()!=profile.getY() || profile.getX()>=transfer.getX())
                throw new AssertionError("Profile, transfer permission, or under-seat placement changed at chair "+card.chair());
        }
    }
    private static void f7(Minecraft mc) {
        long window=mc.getWindow().handle();
        var key=GLFW.glfwSetKeyCallback(window,null);
        if(key==null)throw new AssertionError("Missing native Minecraft keyboard callback");
        GLFW.glfwSetKeyCallback(window,key);
        int scan=GLFW.glfwGetKeyScancode(GLFW.GLFW_KEY_F7);
        key.invoke(window,GLFW.GLFW_KEY_F7,scan,GLFW.GLFW_PRESS,0);
        key.invoke(window,GLFW.GLFW_KEY_F7,scan,GLFW.GLFW_RELEASE,0);
    }
    private void mark(){
        try{Files.writeString(dir.resolve("verified-look-"+index+"-"+peer),"OK");}catch(IOException e){throw new UncheckedIOException(e);}
    }
    private boolean all(){
        for(int i=0;i<4;i++)if(!Files.exists(dir.resolve("verified-look-"+index+"-"+i)))return false;
        return true;
    }

    static void longName(ClientGameTestContext ctx) {
        ctx.getInput().setCursorPos(2,2);
        for(int i=0;i<4;i++) {
            var style=STYLES.get(i);
            ctx.runOnClient(mc->{
                var screen=(SalasasaScreen)mc.screen;
                if(screen.c.seatStyle!=style || !mc.player.getGameProfile().name().equals("WisteriaMoonbeam"))throw new AssertionError("Wrong long-name test rider");
                verify(mc,screen,0,style);
            });
            SalasasaClientCapture.frames(ctx,"long-name-"+SLUGS.get(i),0,1);
            ctx.getInput().pressKey(GLFW.GLFW_KEY_F7);
            ctx.waitTicks(4);
        }
    }
}
