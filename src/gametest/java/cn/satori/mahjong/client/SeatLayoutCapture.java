package cn.satori.mahjong.client;

import cn.salasasa.platform.SalasasaEnvironment;
import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.EditBox;
import org.lwjgl.glfw.GLFW;

/** Compare three production screens from the same physical rider before and after real transfers. */
final class SeatLayoutCapture {
    private static final List<SeatLobbyLayout> LAYOUTS = List.of(
            SeatLobbyLayout.UNDER, SeatLobbyLayout.OUTSIDE, SeatLobbyLayout.SELECTION);
    private static final List<String> CLIPS=List.of("58-under-host-transfer","59-outside-host-transfer","60-selection-host-transfer");
    private final int peer;
    private final Path out;
    private final Consumer<String> report;
    private final JsonArray accounts;
    private final SeatStyleCapture styles;
    private int scheme, phase, delay, movieFrame, movieTick, focusTicks;
    private boolean loginOpened, submitted, done;
    private double[] camera;

    SeatLayoutCapture(int peer, Path out, Consumer<String> report) {
        this.peer=peer;
        this.out=out;
        this.report=report;
        styles=System.getProperty("salasasa.qa.styleNames")==null ? null : new SeatStyleCapture(peer,out,report,this::shot);
        try {
            accounts=JsonParser.parseString(Files.readString(Path.of(System.getProperty("salasasa.qa.layoutAccounts")))).getAsJsonArray();
        } catch(IOException e){throw new UncheckedIOException(e);}
    }

    void drive(Minecraft mc) {
        if(styles!=null && styles.profile(mc))return;
        if(done || !(mc.screen instanceof SalasasaScreen screen)) return;
        var c=screen.c;
        if(peer<2 && c.page==SalasasaClient.Page.LOGIN && !submitted) {
            if(c.environment()!=SalasasaEnvironment.LOCAL) {SalasasaClientCapture.click(mc,"本地服务");return;}
            var fields=screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).toList();
            var id=accounts.get(peer).getAsJsonObject();
            fields.get(0).setValue(id.get("name").getAsString());
            fields.get(1).setValue(id.get("password").getAsString());
            SalasasaClientCapture.click(mc,"登录");
            submitted=true;
            return;
        }
        if(c.page!=SalasasaClient.Page.SEAT || !c.seat.has("seats")) return;
        // No seat hover is part of this shot; four native windows share one system cursor.
        for(var child:screen.children()) if(child instanceof WaitingSeat card)card.setTooltip(null);
        if(SalasasaClient.flag(c.seat,"created")) throw new AssertionError("A layout or host transfer created a room");
        if(peer<2 && !loginOpened && !SalasasaClient.flag(c.seat,"bound")) {
            SalasasaClientCapture.click(mc,"登录在线服务器");
            loginOpened=true;return;
        }
        var seats=c.seat.getAsJsonArray("seats");
        if(seats.asList().stream().anyMatch(s->!s.getAsJsonObject().has("uuid"))
                || seats.asList().stream().filter(s->s.getAsJsonObject().has("platformId")).count()!=2) return;
        int owner=-1;
        for(int i=0;i<4;i++) {
            var seat=seats.get(i).getAsJsonObject();
            if(!seat.get("name").getAsString().equals(physicalNames().get(i))) throw new AssertionError("Physical roster changed");
            if(SalasasaClient.flag(seat,"isHost")) {
                if(owner!=-1) throw new AssertionError("Duplicate host after transfer");
                owner=i;
            }
        }
        if(owner<0 || SalasasaClient.flag(c.seat,"host")!=(peer==owner)) throw new AssertionError("Authority disagrees with the host chair");
        if(styles!=null){styles.drive(mc,screen,owner);return;}
        var layout=LAYOUTS.get(scheme);
        String tag=String.valueOf("abc".charAt(scheme));
        if(peer==0 && phase>=1 && phase<=4 && ++movieTick%2==0)
            shot(mc,"clip-"+CLIPS.get(scheme)+"-"+String.format(java.util.Locale.ROOT,"%04d",movieFrame++));
        switch(phase) {
            case 0 -> {
                if(owner!=0) return;
                screen.previewLayout(layout);
                select(screen,0);
                neutral(mc);
                delay=0;phase++;
            }
            case 1 -> {
                if(delay==8)select(screen,1);
                if(++delay<24) return;
                verify(screen,owner,1);
                if(peer==0) shot(mc,tag+"-host");
                mark(tag+"-before");phase++;
            }
            case 2 -> {
                if(!all(tag+"-before")) return;
                if(peer==0) {
                    if(focusTicks++==0)screen.setFocused(transfer(screen,1));
                    if(focusTicks<9) return;
                    action(screen,1);
                }
                phase++;
            }
            case 3 -> {
                if(owner!=1) return;
                select(screen,1);
                neutral(mc);
                delay=0;phase++;
            }
            case 4 -> {
                if(++delay<22) return;
                verify(screen,owner,1);
                if(peer==0) shot(mc,tag+"-guest");
                mark(tag+"-after");phase++;
            }
            case 5 -> {
                if(!all(tag+"-after"))return;
                if(peer==1){select(screen,0);action(screen,0);}
                phase++;
            }
            case 6 -> {
                if(owner!=0) return;
                report.accept(layout+" verified host 0 → 1 → 0, crown and permission broadcast; room uncreated");
                mark(tag+"-restored");phase++;
            }
            case 7 -> {
                if(!all(tag+"-restored"))return;
                if(++scheme==LAYOUTS.size()){report.accept("verified three four-seat designs");done=true;}
                else {phase=0;movieFrame=0;movieTick=0;focusTicks=0;}
            }
            default -> throw new AssertionError();
        }
    }
    private void select(SalasasaScreen s,int chair) {
        if(LAYOUTS.get(scheme)!=SeatLobbyLayout.SELECTION)return;
        var card=s.children().stream().filter(WaitingSeat.class::isInstance).map(WaitingSeat.class::cast)
                .filter(b->b.chair()==chair).findFirst().orElseThrow();
        LanPeerHarness.press(card);
    }
    static List<String> physicalNames() {
        return List.of(System.getProperty("salasasa.qa.styleNames","SFMTest0,SFMTest1,SFMTest2,SFMTest3").split(","));
    }
    static void neutral(Minecraft mc) {
        mc.screen.setFocused(null);
        long window=mc.getWindow().handle();
        GLFW.glfwSetCursorPos(window,3,3);
        // GLFW may ignore cursor warps for a background window; deliver the same pointer
        // event to Minecraft so a tooltip cannot cover another player's controls.
        var callback=GLFW.glfwSetCursorPosCallback(window,null);
        if(callback!=null) {
            GLFW.glfwSetCursorPosCallback(window,callback);
            callback.invoke(window,3,3);
        }
    }
    private static void action(SalasasaScreen s,int chair) {
        LanPeerHarness.press(transfer(s,chair));
    }
    private static SeatLobbyAction transfer(SalasasaScreen s,int chair) {
        return s.children().stream().filter(SeatLobbyAction.class::isInstance).map(SeatLobbyAction.class::cast)
                .filter(b->b.chair()==chair && b.active && b.getMessage().getString().equals("转移房主")).findFirst()
                .orElseThrow(()->new AssertionError("No transfer control for chair "+chair));
    }
    private void verify(SalasasaScreen s,int host,int selected) {
        var cards=s.children().stream().filter(WaitingSeat.class::isInstance).map(WaitingSeat.class::cast).toList();
        if(cards.size()!=4 || cards.stream().anyMatch(b->b.host()!=(b.chair()==host)))throw new AssertionError("Visible crown mismatch");
        var rules=SalasasaClientCapture.buttons(Minecraft.getInstance()).stream().filter(b->b.getMessage().getString().equals("设定游戏规则")).findFirst().orElseThrow();
        if(rules.active!=(host==peer))throw new AssertionError("Only the current host should be able to configure the table");
        var actions=s.children().stream().filter(SeatLobbyAction.class::isInstance).map(SeatLobbyAction.class::cast).filter(b->b.visible).toList();
        var profiles=actions.stream().filter(b->b.getMessage().getString().equals("资料")).toList();
        var transfers=actions.stream().filter(b->b.getMessage().getString().equals("转移房主")).toList();
        var layout=LAYOUTS.get(scheme);
        int count=layout==SeatLobbyLayout.SELECTION ? 1 : 4;
        if(profiles.size()!=count || profiles.stream().anyMatch(b->b.active!=(b.chair()<2)))
            throw new AssertionError("Profiles do not identify the two bound seats: "+profiles.size());
        if(layout==SeatLobbyLayout.SELECTION && profiles.getFirst().chair()!=selected)throw new AssertionError("Wrong toolbar selection");
        int offered=switch(layout) {
            case UNDER -> 4;
            case OUTSIDE -> host==peer ? 3 : 0;
            case SELECTION -> host==peer && selected!=host ? 1 : 0;
        };
        if(transfers.size()!=offered
                || transfers.stream().anyMatch(b->b.active!=(host==peer && b.chair()!=host)))
            throw new AssertionError("Transfer affordances disagree with authority: "+transfers.size());
    }
    private void shot(Minecraft mc,String name) {
        var p=mc.player;
        double[] now={p.getX(),p.getY(),p.getZ(),p.getYRot(),p.getXRot(),mc.getWindow().getWidth(),mc.getWindow().getHeight()};
        if(camera==null)camera=now;
        else for(int i=0;i<now.length;i++) if(Math.abs(camera[i]-now[i])>.01) throw new AssertionError("Screenshot rider or camera shifted");
        Path file=out.resolve(name+".png");
        Screenshot.takeScreenshot(mc.getMainRenderTarget(), image->{
            try(image){image.writeToFile(file);}catch(IOException e){throw new UncheckedIOException(e);}
        });
    }
    private void mark(String name) {
        try{Files.writeString(out.resolve(name+"-"+peer),"observed");}catch(IOException e){throw new UncheckedIOException(e);}
    }
    private boolean all(String name) {
        for(int i=0;i<4;i++)if(!Files.exists(out.resolve(name+"-"+i)))return false;
        return true;
    }
}
