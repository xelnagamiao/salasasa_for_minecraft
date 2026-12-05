package cn.satori.mahjong.client;

import cn.salasasa.platform.SalasasaEnvironment;
import cn.salasasa.platform.SalasasaProtocol;
import com.google.gson.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;

import static cn.satori.mahjong.client.SalasasaClient.*;

/** Two native Minecraft processes and two independently authenticated protocol seats on a loopback platform. */
final class MixedPeerHarness {
    private final int peer;
    private final Path report;
    private final Consumer<String> note;
    private final JsonArray accounts;
    private final MixedSeatReentry reentry;
    private final ActivePublicReturn activeReturn = new ActivePublicReturn();
    private final URI endpoint;
    private final boolean externalPeers = Boolean.getBoolean("salasasa.qa.externalPeers");
    private final List<PlatformMatchTest.Peer> opponents = new ArrayList<>();
    private final Map<String,Integer> frames = new HashMap<>();
    private boolean chairVerified, profileOpened, profileDone;
    private int profileFrames, profileTicks;
    private final SoloMixedLobby solo = new SoloMixedLobby();
    private boolean loginOpened, loginSent, createSent, ruleSubmitted, publishSent, readySent, peersReady, startSent, playing, verified;
    private int tick, firstBoundTick, roomTick, startedTick, actions, hostCutAt = -1;
    private String lastState = "";

    MixedPeerHarness(int peer, Path report, Consumer<String> note) {
        this.peer = peer;
        this.report = report;
        reentry=new MixedSeatReentry(report,peer);
        this.note = note;
        endpoint = URI.create(System.getProperty("salasasa.endpoint"));
        if (!"127.0.0.1".equals(endpoint.getHost()) || !"ws".equals(endpoint.getScheme()))
            throw new IllegalArgumentException("Mixed table QA requires a loopback platform");
        try {
            accounts=JsonParser.parseString(Files.readString(Path.of(System.getProperty("salasasa.qa.mixedAccounts")))).getAsJsonArray();
        } catch (IOException err) { throw new UncheckedIOException(err); }
    }

    void drive(Minecraft mc, SalasasaScreen screen) {
        tick++;
        var c=screen.c;
        int occupied=0, bound=0;
        if(c.seat.has("seats")) for (var raw:c.seat.getAsJsonArray("seats")) {
            var seat=raw.getAsJsonObject();
            if(seat.has("uuid")) occupied++;
            if(seat.has("platformId") && seat.get("platformId").getAsInt()>0) bound++;
        }
        String state=c.page+" occupied="+occupied+" bound="+bound+" "+c.message;
        if (!state.equals(lastState)) { note.accept(state); lastState=state; }
        solo.drive(screen,peer,occupied,tick,report,note);
        if (!SoloMixedLobby.ENABLED && peer==0 && createSent && c.page==Page.RULES && !flag(c.seat,"created")) {
            if (!ruleSubmitted) { ruleSubmitted=true; click(screen,"创建房间"); }
            return;
        }
        if (!SoloMixedLobby.ENABLED && c.page==Page.SEAT && occupied==2) {
            if (!flag(c.seat,"created")) {
                if (peer==0 && !createSent) { click(screen,"设定游戏规则");createSent=true; }
                return;
            }
            if (bound<2 && tick%5==0 && !loginOpened && !flag(c.seat,"bound")) {
                click(screen,"登录在线服务器");loginOpened=true;return;
            }
            if (bound==2) {
                if(firstBoundTick==0) { firstBoundTick=tick;note.accept("two authenticated physical seats"); }
                if(peer==0 && tick%2==0) shot(mc,"18-mixed-bound",36);
                if (peer==0 && !externalPeers && !profileOpened) {
                    var profiles=screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                            .filter(b->b.getMessage().getString().equals("资料")).toList();
                    if(profiles.size()!=2 || profiles.stream().anyMatch(b->!b.active) || buttons(screen).stream().filter(b->b.getMessage().getString().equals("添加机器人")).count()!=2)
                        throw new AssertionError("Expected two authenticated profiles and two empty AI slots");
                    if(tick%2==0 && profileFrames<10){ shot(mc,"26-bound-seat-profile",32);profileFrames++; }
                    if(profileFrames>=10) {
                        String target=str(accounts.get(1).getAsJsonObject(),"name","");
                        var tile=buttons(screen).stream().filter(b->b.getMessage().getString().endsWith(" 号位 "+target)).findFirst().orElseThrow();
                        var profile=profiles.stream().filter(b->b.active && b.getX()==tile.getX() && b.getY()==tile.getBottom()+1)
                                .findFirst().orElseThrow();
                        profileOpened=true;LanPeerHarness.press(profile);return;
                    }
                }
                if(peer==0 && profileDone && profileFrames<32 && tick%2==0){ shot(mc,"26-bound-seat-profile",32);profileFrames++; }
                if(peer==0 && tick-firstBoundTick>76 && !publishSent && flag(c.seat,"created")) {
                    click(screen,"公开房间"); publishSent=true;
                }
            }
        }
        if (c.page==Page.LOGIN && !loginSent && tick%5==0) {
            if(c.environment()!=SalasasaEnvironment.LOCAL) { click(screen,"本地服务");return; }
            var boxes=screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).toList();
            var account=accounts.get(peer).getAsJsonObject();
            boxes.get(0).setValue(str(account,"name",""));boxes.get(1).setValue(str(account,"password",""));
            click(screen,"登录"); loginSent=true;
        }
        if(c.page==Page.ROOM && c.room.has("room_id")) {
            if(!c.handedOffRoom || !"custom".equals(str(c.room, "room_type", "")))
                throw new AssertionError("Handoff did not open a standard platform custom room");
            if(roomTick==0) {roomTick=tick;note.accept("room="+str(c.room,"room_id",""));}
            if(SoloMixedLobby.ENABLED && (occupied<2 || bound<2)) return;
            String id=str(c.room,"room_id","");
            if (!externalPeers && !SoloMixedLobby.ENABLED && !Files.exists(report.resolve("public-reentry-frames-done"))) {
                if(peer==0 && tick%2==0) shot(mc,"23-mixed-stand",120);
                boolean hold=reentry.hold(mc,screen,occupied,bound,accounts.get(1).getAsJsonObject().get("id").getAsInt(),note);
                if(hold) {
                    if(peer==1 && Files.exists(report.resolve("public-stand")))loginSent=false;
                    return;
                }
                if(peer==0) try{Files.writeString(report.resolve("public-reentry-frames-done"),"1");}
                catch(IOException e){throw new UncheckedIOException(e);}
            }
            if(peer==0 && tick%2==0 && tick-roomTick<180) shot(mc,"19-mixed-publish",65);
            if(peer==0 && !externalPeers && tick-roomTick>15 && opponents.isEmpty()) {
                for(int i=2;i<4;i++) opponents.add(new PlatformMatchTest.Peer(endpoint,accounts.get(i).getAsJsonObject(),true));
            }
            if(peer==0 && tick%6==0) {
                for(int i=0;i<opponents.size();i++) {
                    var opp=opponents.get(i);
                    if (!opp.received("login") || joined(opp)) continue;
                    if (i==1 && !joined(opponents.get(0))) continue;
                    opp.send(SalasasaProtocol.join(id,""));
                    break;
                }
                if(!peersReady && opponents.size()==2 && opponents.stream().allMatch(MixedPeerHarness::joined)) {
                    opponents.forEach(p->p.send(SalasasaProtocol.ready(id,true,null)));
                    peersReady=true;
                }
            }
            if(peer!=0 && !readySent && tick-roomTick>30 && tick%5==0
                    && c.room.has("player_list") && c.room.getAsJsonArray("player_list").size()==4) {
                click(screen,"准备");readySent=true;
            }
            if(peer==0 && !startSent && tick-roomTick>120 && c.room.has("ready_list")
                    && c.room.getAsJsonArray("ready_list").size()>=3) {
                click(screen,"开始对局");startSent=true;
            }
        }
        if (c.page!=Page.GAME || !c.board.active) return;
        if(!playing) {
            playing=true;startedTick=tick;note.accept("game="+c.board.id+" viewer="+c.board.viewer);
        }
        if(!chairVerified && mc.player != null && mc.player.getVehicle() instanceof cn.satori.mahjong.TableSeatEntity chair) {
            int expected=cn.satori.mahjong.protocol.TableOrientation.chairForSeat(c.board.viewer);
            if(chair.direction()==expected) {
                chairVerified=true;
                note.accept("verified physical chair="+chair.direction()+" wind="+c.board.viewer);
            } else if(tick-startedTick>140) {
                throw new AssertionError("Physical chair "+chair.direction()+" does not match platform wind "+c.board.viewer);
            }
        }
        if(peer==0 && tick%2==0) {
            int recorded = frames.getOrDefault("20-mixed-play",0);
            if (recorded<12 || hostCutAt>=0) shot(mc,"20-mixed-play",90);
        }
        if(tick-startedTick>17 && tick%15==0 && actions<16) {
            var bs=buttons(screen);
            var skip=bs.stream().filter(b->b.getMessage().getString().equals("跳过")).findFirst();
            var tile=bs.stream().filter(b->b.getY()==screen.height-24).findFirst();
            tile.or(()->skip).ifPresent(b->{
                if (peer==0 && b.getY()==screen.height-24 && hostCutAt<0) {
                    hostCutAt=tick;
                    note.accept("host GUI discard started at frame="+frames.getOrDefault("20-mixed-play",0));
                }
                note.accept("action="+b.getMessage().getString());LanPeerHarness.press(b);actions++;
            });
        }
        if(peer==0 && !verified && opponents.size()==2) {
            Set<Integer> acting=new HashSet<>();
            for(var event:opponents.getFirst().history) if(event.has("do_action_info")) {
                var d=event.getAsJsonObject("do_action_info");
                if(d.has("action_list") && d.getAsJsonArray("action_list").contains(new JsonPrimitive("cut")))
                    acting.add(d.get("action_player").getAsInt());
            }
            if(acting.size()==4 && opponents.get(0).seat!=opponents.get(1).seat && actions>0) {
                verified=true;note.accept("verified four published seats discarded: "+acting);
            }
        }
    }

    boolean auxiliary(Minecraft mc) {
        if (peer == 0 && activeReturn.drive(mc, report, opponents, note)) return true;
        if(!profileOpened || profileDone || !(mc.screen instanceof SocialScreen))return false;
        profileTicks++;
        var c=SalasasaClient.INSTANCE;
        if(c.tools.profile.isEmpty()) {
            if(profileTicks>250)throw new AssertionError("Platform profile did not load: "+c.tools.profileStatus);
            return true;
        }
        var target=accounts.get(1).getAsJsonObject();
        var settings=c.tools.profile.getAsJsonObject("user_settings");
        if(c.tools.profileUid!=target.get("id").getAsInt() || settings==null || !str(settings,"username","").equals(str(target,"name","")))
            throw new AssertionError("The west seat opened the wrong public profile");
        if(profileTicks%2==0) { shot(mc,"26-bound-seat-profile",32);profileFrames++; }
        if(profileFrames>=26) {
            var back=mc.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                    .filter(b->b.active && b.getMessage().getString().equals("返回")).findFirst().orElseThrow();
            LanPeerHarness.press(back);
            if(!(mc.screen instanceof SalasasaScreen) || c.page!=Page.SEAT || !flag(c.seat,"created"))
                throw new AssertionError("Public profile did not return to the original waiting room");
            profileDone=true;note.accept("verified west seat profile uid="+c.tools.profileUid+" username matches authenticated peer; clicked back to waiting room");
        }
        return true;
    }

    private static boolean joined(PlatformMatchTest.Peer p) {
        return p.history.stream().anyMatch(packet->"room/join_room_done".equals(str(packet,"type",""))
                && flag(packet,"success"));
    }
    private static List<Button> buttons(SalasasaScreen s) {
        return s.children().stream().filter(Button.class::isInstance).map(Button.class::cast).filter(b->b.active).toList();
    }
    static void click(SalasasaScreen screen, String text) {
        var button=buttons(screen).stream().filter(b->b.getMessage().getString().equals(text)).findFirst()
                .orElseThrow(()->new AssertionError("Missing mixed table control: "+text));
        LanPeerHarness.press(button);
    }
    private void shot(Minecraft mc,String scene,int limit) {
        int frame=frames.getOrDefault(scene,0);
        if(frame>=limit)return;
        frames.put(scene,frame+1);
        Path file=report.resolve("clip-"+scene+"-"+String.format(Locale.ROOT,"%04d.png",frame));
        Screenshot.takeScreenshot(mc.getMainRenderTarget(), image->{
            try(image){image.writeToFile(file);}catch(IOException e){throw new UncheckedIOException(e);}
        });
    }
}
