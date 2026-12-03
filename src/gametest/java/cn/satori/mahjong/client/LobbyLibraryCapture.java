package cn.satori.mahjong.client;

import cn.salasasa.platform.*;
import cn.satori.mahjong.*;
import com.google.gson.*;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.util.*;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.*;
import net.minecraft.client.gui.components.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;

/** Visit the same native lobby screens as a player, using a real private PostgreSQL / Salasasa service. */
public final class LobbyLibraryCapture implements ClientModInitializer {
    private static final BlockPos TABLE=new BlockPos(1,-60,1);
    private Path out;private JsonObject account;
    private boolean seated;private int step,tick,since;
    private int nextView;
    private final boolean libraryOnly = Boolean.getBoolean("salasasa.qa.libraryOnly");
    private final Set<String> shots=new HashSet<>();
    @Override public void onInitializeClient() {
        if(!"library".equals(System.getProperty("salasasa.qa.tableStatus")))return;
        if(!System.getProperty("salasasa.endpoint","").startsWith("ws://127.0.0.1:"))throw new IllegalArgumentException("Loopback only");
        out=Path.of(System.getProperty("salasasa.qa.report"));
        try{account=JsonParser.parseString(Files.readString(Path.of(System.getProperty("salasasa.qa.accounts")))).getAsJsonArray().get(0).getAsJsonObject();}
        catch(IOException e){throw new UncheckedIOException(e);}
        ServerTickEvents.END_SERVER_TICK.register(server->{
            if(seated)return;
            var owner=server.getPlayerList().getPlayerByName("TableCedar");
            if(owner==null || owner.tickCount<15)return;
            for(var p:BlockPos.betweenClosed(TABLE.offset(-4,-1,-4),TABLE.offset(4,-1,4)))owner.level().setBlockAndUpdate(p,Blocks.BIRCH_PLANKS.defaultBlockState());
            owner.level().setBlockAndUpdate(TABLE,SatoriMahjong.table().defaultBlockState());TableAssembly.assemble(owner.level(),TABLE);
            owner.teleportTo(2.5,-60,3.5);seated=TableSeating.sit(owner,TABLE,0);
        });
        ClientTickEvents.END_CLIENT_TICK.register(mc->{
            mc.options.pauseOnLostFocus=false;
            if(has("stop")){mc.stop();return;}
            if(++tick%3!=0 || tick-since<12 || mc.screen==null)return;
            drive(mc);
        });
    }
    private void drive(Minecraft mc){
        var c=SalasasaClient.INSTANCE;var lib=c.library;var ranked=c.ranked;
        switch(step){
            case 0 -> {if(mc.screen instanceof SalasasaScreen && c.page==SalasasaClient.Page.SEAT){c.command("online");advance();}}
            case 1 -> {
                if(!(mc.screen instanceof SalasasaScreen) || c.page!=SalasasaClient.Page.LOGIN)return;
                if(c.environment()!=SalasasaEnvironment.LOCAL){press(mc,"本地服务");return;}
                var fields=mc.screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).toList();
                fields.getFirst().setValue(account.get("name").getAsString());fields.get(1).setValue(account.get("password").getAsString());
                press(mc,"登录");advance();
            }
            case 2 -> {if(c.page==SalasasaClient.Page.ROOMS && has("record-id")){photo(mc,"01-lobby");if(has("01-lobby.png")){
                if(libraryOnly){step=6;since=tick;}else{press(mc,PlatformText.tr("salasasa.rooms.match"));advance();}
            }}}
            case 3 -> {if(ranked.queues.has("beginner_banzhuang")){photo(mc,"02-queues");if(has("02-queues.png")){pressContains(mc,"初级 · 半庄");advance();}}}
            case 4 -> {if(ranked.joined.contains("beginner_banzhuang")){photo(mc,"03-queued");if(has("03-queued.png")){press(mc,RankedLobbyScreen.label("cancel_all").getString());advance();}}}
            case 5 -> {if(ranked.joined.isEmpty() && ranked.pending.isEmpty()){photo(mc,"04-cancelled");if(has("04-cancelled.png")){press(mc,LobbyLibrary.label("back").getString());advance();}}}
            case 6 -> {press(mc,PlatformText.tr("salasasa.rooms.records"));advance();}
            case 7 -> {
                if(lib.listing || lib.entries.isEmpty())return;
                if(lib.entries.stream().noneMatch(r->read("record-id").equals(SalasasaClient.str(r,"game_id",""))))throw new AssertionError("Seed record missing from real user's list");
                photo(mc,"05-records");if(has("05-records.png")){
                    if(has("local-completed-id")){
                        String local=read("local-completed-id");
                        if(lib.entries.stream().anyMatch(r->local.equals(SalasasaClient.str(r,"game_id",""))))
                            throw new AssertionError("Local-only table appeared in cloud history");
                        var field=mc.screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow();
                        field.setValue(local);press(mc,LobbyLibrary.label("open").getString());step=40;since=tick;
                    }else{press(mc,LobbyLibrary.label("other").getString());advance();}
                }
            }
            case 8 -> {if(!lib.supported){
                for (String rule:List.of("changsha","hongkong")) {
                    String wanted=read("record-id")+(rule.equals("changsha")?"CS":"HK");
                    var entry=lib.entries.stream().filter(r->wanted.equals(SalasasaClient.str(r,"game_id",""))).findFirst().orElseThrow();
                    String title=SalasasaScreen.ruleName(LobbyLibrary.rules(entry));
                    var row=mc.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                        .filter(b->b.getMessage().getString().startsWith(title)).findFirst().orElseThrow();
                    if(row.active || lib.supported(entry))throw new AssertionError("Unsupported record playable: "+rule);
                }
                photo(mc,"05b-read-only");if(has("05b-read-only.png")){press(mc,LobbyLibrary.label("supported").getString());advance();}
            }}
            case 9 -> {
                if(libraryOnly)pressContains(mc,account.get("name").getAsString());
                else {
                    var field=mc.screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow();
                    field.setValue(read("record-id"));press(mc,LobbyLibrary.label("open").getString());
                }
                advance();
            }
            case 40 -> {
                if(!lib.id.isEmpty() || lib.table!=null || !lib.status.getString().contains(read("local-completed-id")))return;
                photo(mc,"local-not-found");
                if(has("local-not-found.png")){pressContains(mc,account.get("name").getAsString());advance();}
            }
            case 41 -> {
                if(lib.table==null || !c.board.active || !lib.id.equals(read("record-id")))return;
                photo(mc,"online-reopened");
                if(has("online-reopened.png")){press(mc,LobbyLibrary.label("next_step").getString());advance();}
            }
            case 42 -> {
                if(lib.step!=1)return;
                mark("done","Local UUID absent and lookup rejected; actual cloud list row opened and advanced one step.");
                advance();
            }
            case 10 -> {if(lib.table!=null && c.board.active){photo(mc,"06-record-open");if(has("06-record-open.png")){press(mc,LobbyLibrary.label("next_step").getString());advance();}}}
            case 11 -> {if(lib.step==1){
                if(!lib.id.equals(read("record-id")) || lib.viewer!=nextView || c.board.viewer!=lib.table.playerSeat(lib.round,nextView))
                    throw new AssertionError("Wrong record viewpoint "+nextView);
                String shot="07-player-"+nextView;
                photo(mc,shot);if(!has(shot+".png"))return;
                pressContains(mc,lib.name(nextView));
                if(nextView<3){press(mc,lib.identity(++nextView));since=tick;}
                else{press(mc,lib.identity(1));advance();}
            }}
            case 12 -> {if(lib.viewer==1 && c.board.viewer==lib.table.playerSeat(lib.round,1)){photo(mc,"07-switched-seat");if(has("07-switched-seat.png")){press(mc,LobbyLibrary.label("next_round").getString());advance();}}}
            case 13 -> {if(lib.round==1){press(mc,LobbyLibrary.label("previous_round").getString());advance();}}
            case 14 -> {if(lib.round==0){press(mc,LobbyLibrary.label("play").getString());advance();}}
            case 15 -> {if(lib.step>=4){photo(mc,"08-playing");if(has("08-playing.png")){press(mc,LobbyLibrary.label("back").getString());advance();}}}
            case 16 -> {if(lib.table==null){press(mc,LobbyLibrary.label("back").getString());advance();}}
            case 17 -> {if(c.page==SalasasaClient.Page.ROOMS && has("live-id")){press(mc,PlatformText.tr("salasasa.rooms.watch"));advance();}}
            case 18 -> {
                if(lib.listing)return;
                var row=lib.entries.stream().filter(r->read("live-id").equals(SalasasaClient.str(r,"gamestate_id",""))).findFirst();
                if(row.isEmpty()){if(tick%60==0)lib.fetch(false);return;}
                photo(mc,"09-delayed-list");
                if(has("09-delayed-list.png")){pressContains(mc,SalasasaClient.str(row.get(),"player1_name",""));advance();}
            }
            case 19 -> {
                if(lib.table==null && lib.id.isEmpty() && tick-since>120) {step=18;since=tick;return;}
                if(lib.table!=null && lib.following && c.board.active){
                    photo(mc,"10-delayed-board");if(has("10-delayed-board.png")){mark("watched-step",lib.round+":"+lib.step);advance();}
                }
            }
            case 20 -> {
                if(lib.table!=null && !(lib.round+":"+lib.step).equals(read("watched-step"))){
                    step=43;
                    since=tick;
                }
            }
            // Screenshot reads the last rendered frame. Let the live update render before capturing it.
            case 43 -> {
                if(lib.table==null || !lib.following)throw new AssertionError("Lost delayed subscription before capture");
                photo(mc,"11-live-update");
                if(has("11-live-update.png")){
                    mark("watch-proof",lib.id+" at "+lib.round+":"+lib.step);
                    press(mc,LobbyLibrary.label("back").getString());
                    step=21;
                    since=tick;
                }
            }
            case 21 -> {if(lib.table==null){press(mc,LobbyLibrary.label("back").getString());advance();}}
            case 22 -> {if(c.page==SalasasaClient.Page.ROOMS){if(libraryOnly){
                if(lib.mode!=null || lib.table!=null || lib.following || !lib.id.isEmpty())throw new AssertionError("Still subscribed after exiting");
                photo(mc,"11b-return-lobby");if(has("11b-return-lobby.png")){mark("done","Real cloud record "+read("record-id")+" selected in list, supported/unsupported filters, four player views, delayed watch "+read("watch-proof")+" exited to lobby.");advance();}
            }else{press(mc,PlatformText.tr("salasasa.rooms.match"));advance();}}}
            case 23 -> {if(ranked.queues.has("beginner_banzhuang")){pressContains(mc,"初级 · 半庄");advance();}}
            case 24 -> {if(ranked.joined.contains("beginner_banzhuang")){mark("want-match","real native client queued");advance();}}
            case 25 -> {if(ranked.committed){photo(mc,"12-match-found");if(has("12-match-found.png"))advance();}}
            case 26 -> {if(c.page==SalasasaClient.Page.GAME && c.board.active && has("ranked-game-id")){
                if(!c.board.id.equals(read("ranked-game-id")) || c.spectator)throw new AssertionError("Ranked table was not the player's game");
                photo(mc,"13-ranked-game");if(has("13-ranked-game.png")){mark("done","Cloud record stepped, changed seats and rounds. Ranked queue joined then cancelled. Delayed subscription "+read("watch-proof")+". Native player entered ranked match "+c.board.id+" as seat "+c.board.viewer);advance();}
            }}
        }
    }
    private void press(Minecraft mc,String text){activate(mc,text,true);}
    private void pressContains(Minecraft mc,String text){activate(mc,text,false);}
    private void activate(Minecraft mc,String text,boolean exact){
        var button=mc.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b->b.active && (exact?b.getMessage().getString().equals(text):b.getMessage().getString().contains(text))).findFirst()
                .orElseThrow(()->new AssertionError("Fixture step "+step+" missing "+text));
        LanPeerHarness.press(button);
    }
    private void advance(){step++;since=tick;mark("progress",Integer.toString(step));}
    private boolean has(String name){return Files.isRegularFile(out.resolve(name));}
    private String read(String name){try{return Files.readString(out.resolve(name)).trim();}catch(IOException e){throw new UncheckedIOException(e);}}
    private void mark(String name,String value){try{Files.writeString(out.resolve(name),value);}catch(IOException e){throw new UncheckedIOException(e);}}
    private void photo(Minecraft mc,String name){
        if(!shots.add(name))return;
        Screenshot.takeScreenshot(mc.getMainRenderTarget(),img->{try(img){img.writeToFile(out.resolve(name+".png"));}catch(IOException e){throw new UncheckedIOException(e);}});
    }
}
