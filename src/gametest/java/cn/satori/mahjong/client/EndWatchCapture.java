package cn.satori.mahjong.client;

import cn.salasasa.platform.SalasasaProtocol;
import com.google.gson.*;
import java.nio.file.*;
import java.io.*;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Screenshot;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.input.MouseButtonEvent;
import cn.satori.mahjong.HostedPackets;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;

/** A real nearby spectator verifies a local seat ticket with the isolated Salasasa server. */
final class EndWatchCapture {
    private final Path report=Path.of(System.getProperty("salasasa.qa.report"));
    private boolean login,ready,done;
    private int life;
    private String priorGrant;
    private int postEndTicks;
    private JsonObject pendingReport;
    private int afterClickFrames;
    void start(){
        ClientTickEvents.END_CLIENT_TICK.register(mc->{
            try{
                if(Files.exists(report.resolve("stop"))){mc.stop();return;}
                var c=SalasasaClient.INSTANCE;
                if(pendingReport!=null) {
                    if(++afterClickFrames==8)Screenshot.takeScreenshot(mc.getMainRenderTarget(),img->{
                        try(img){img.writeToFile(report.resolve("observer-after-click.png"));}
                        catch(IOException e){throw new UncheckedIOException(e);}
                    });
                    if(Files.exists(report.resolve("observer-after-click.png"))){
                        Files.writeString(report.resolve("observer.json"),pendingReport.toString());
                        pendingReport=null;
                    }
                    return;
                }
                if(life==2 && mc.level==null && mc.screen instanceof DisconnectedScreen) {
                    if(c.spectator || c.board.active || c.pos!=null)throw new AssertionError("Disconnected client retained old private view");
                    Files.writeString(report.resolve("observer-disconnected"),"cleared");
                    life=3;login=false;
                    String address="127.0.0.1:"+Integer.getInteger("salasasa.qa.port");
                    ConnectScreen.startConnecting(new TitleScreen(),mc,ServerAddress.parseString(address),
                            new ServerData("QA",address,ServerData.Type.OTHER),false,null);
                    return;
                }
                if(!login && c.spectator && !c.challenge.isEmpty()){
                    if(c.board.active)throw new AssertionError("Unverified spectator saw game");
                    var accounts=JsonParser.parseString(Files.readString(Path.of(System.getProperty("salasasa.qa.watcherAccount")))).getAsJsonArray();
                    var identity=accounts.get(accounts.size()-1).getAsJsonObject();
                    login=true;
                    c.authenticate(SalasasaProtocol.login(identity.get("name").getAsString(),identity.get("password").getAsString()));
                }
                if(!ready && c.spectator && c.page==SalasasaClient.Page.GAME && c.board.active){
                    if(c.userId==0 || !c.watchName.equals("SeatReloadQA") || mc.player.isPassenger())
                        throw new AssertionError("Illegal spectator admission");
                    if(Boolean.getBoolean("salasasa.qa.watchLifecycle")){
                        if(life==0){
                            priorGrant=grant(c);var pos=c.pos;stopButton(mc);
                            if(c.spectator || c.board.active || mc.screen!=null)throw new AssertionError("Stop action failed");
                            mc.setScreen(new net.minecraft.client.gui.screens.inventory.InventoryScreen(mc.player));
                            // Creative mode replaces the requested inventory with its own screen during init.
                            var unrelated=mc.screen;
                            if(unrelated==null || c.pos!=null)throw new AssertionError("Could not establish detached inventory");
                            lateEnd(mc,c,pos,priorGrant);
                            if(mc.screen!=unrelated || c.pos!=null)throw new AssertionError("Old response closed unrelated UI");
                            mc.setScreen(null);login=false;life=1;Files.writeString(report.resolve("observer-left"),"clicked");return;
                        }
                        if(life==1){
                            if(grant(c).equals(priorGrant))throw new AssertionError("Same watch grant reused");
                            var screen=mc.screen;
                            lateEnd(mc,c,c.pos,priorGrant);
                            lateEnd(mc,c,c.pos.east(),grant(c));
                            if(mc.screen!=screen || !c.spectator || !c.board.active)throw new AssertionError("Stale response ended new table view");
                            life=2;Files.writeString(report.resolve("observer-rejoined"),"late end ignored");return;
                        }
                        if(life!=3)return;
                    }
                    ready=true;Files.writeString(report.resolve("observer-ready"),"true");
                }
                if(done || !Files.exists(report.resolve("neighbor-observer-received-final")) || ++postEndTicks<35)return;
                done=true;
                var observation=new JsonObject();
                observation.addProperty("receivedFinalGamePacket",true);
                observation.addProperty("accountWasAuthenticated",ready);
                observation.addProperty("gameScreenStillOpen",mc.screen instanceof SalasasaScreen && c.page==SalasasaClient.Page.GAME);
                observation.addProperty("boardStillEnded",c.board.finished());
                observation.addProperty("ranksVisible",c.board.finalRanks().size());
                var ranks=new JsonArray();c.board.finalRanks().forEach(ranks::add);observation.add("rankText",ranks);
                Screenshot.takeScreenshot(mc.getMainRenderTarget(),img->{try(img){img.writeToFile(report.resolve("observer-final.png"));}catch(IOException e){throw new UncheckedIOException(e);}});
                if(mc.screen instanceof SalasasaScreen && !c.board.finalRanks().isEmpty()){
                    stopButton(mc);
                    observation.addProperty("dismissedByUser",!c.spectator && mc.screen==null && !c.board.active);
                }
                observation.addProperty("activeExitRewatchNetworkDisconnectReconnect",life==3);
                if(observation.has("dismissedByUser"))pendingReport=observation;
                else Files.writeString(report.resolve("observer.json"),observation.toString());
            }catch(IOException ex){throw new UncheckedIOException(ex);}
        });
    }
    private static String grant(SalasasaClient c) {
        try {var f=SalasasaClient.class.getDeclaredField("localWatchGrant");f.setAccessible(true);return (String)f.get(c);}
        catch(ReflectiveOperationException ex){throw new AssertionError(ex);}
    }
    private static void lateEnd(Minecraft mc, SalasasaClient c,net.minecraft.core.BlockPos at,String grant){
        var data=new JsonObject();data.addProperty("salasasa","localWatchEnd");data.addProperty("watchGrant",grant);data.addProperty("body","old");
        c.accept(new HostedPackets.State(mc.level.dimension(),at,false,false,data.toString()),data);
    }
    private static void stopButton(Minecraft mc) {
        var label=net.minecraft.client.resources.language.I18n.get("salasasa.ui.stop_spectating");
        var button=SalasasaClientCapture.buttons(mc).stream().filter(b->b.getMessage().getString().equals(label)).findFirst().orElseThrow();
        var mouse=new MouseButtonEvent(button.getX()+button.getWidth()*.5,button.getY()+button.getHeight()*.5,new MouseButtonInfo(0,0));
        var screen=mc.screen;
        if(!screen.mouseClicked(mouse,false))throw new AssertionError("Stop spectating click rejected");
        screen.mouseReleased(mouse);
    }
}
