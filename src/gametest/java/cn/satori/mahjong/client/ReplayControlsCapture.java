package cn.satori.mahjong.client;

import static cn.satori.mahjong.client.SalasasaClientCapture.buttons;
import static cn.satori.mahjong.client.SalasasaClientCapture.press;

import cn.salasasa.platform.RecordedTable;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import org.lwjgl.glfw.GLFW;

/** Checks the native controls on an occupied Minecraft table with a deterministic two-round record. */
final class ReplayControlsCapture {
    static void run(ClientGameTestContext ctx) {
        String recordDirectory = System.getProperty("salasasa.captureReplayToolMatrix");
        if (recordDirectory != null) {
            ReplayToolMatrixCapture.run(ctx, java.nio.file.Path.of(recordDirectory));
            return;
        }
        var c = SalasasaClient.INSTANCE;
        var lib = c.library;
        ctx.runOnClient(mc -> checkEventLabels());
        ctx.runOnClient(mc -> c.onGame(CurrentWaitCapture.packet("guobiao",
            new int[]{11,12,13,14,15,16,17,18,19,21,22,23,24}, 25, true, false)));
        ctx.waitTicks(90);
        ctx.runOnClient(mc -> {
            checkOwnHud(mc,c);
            click(mc, "‹");
            require(buttons(mc).stream().noneMatch(b -> b.getMessage().getString().contains("自动理牌")), "Live toolbar did not collapse");
        });
        photo(ctx, "01-game-collapsed");
        ctx.runOnClient(mc -> click(mc, "›"));
        photo(ctx, "02-game-expanded");
        for (var mode : LobbyLibrary.Mode.values()) {
            ctx.runOnClient(mc -> {
                lib.open(mode);
                boolean records = mode == LobbyLibrary.Mode.RECORD;
                var message = new JsonObject();
                var rows = new JsonArray();
                for (String rule : new String[]{"guobiao","riichi","changsha"}) {
                    var row = new JsonObject();
                    row.addProperty("rule", rule);
                    row.addProperty("sub_rule", rule + "/standard");
                    row.addProperty("created_at", "2026-12-02 20:12");
                    row.addProperty("player1_name", "Rin");
                    row.add("players", JsonParser.parseString("[{\"username\":\"Rin\"},{\"username\":\"Aki\"},{\"username\":\"Hana\"},{\"username\":\"Yuki\"}]"));
                    rows.add(row);
                }
                message.add(records ? "record_list" : "spectator_list", rows);
                lib.receive(message, records ? "data/get_record_list" : "gamestate/get_spectator_list");
            });
            photo(ctx, mode == LobbyLibrary.Mode.RECORD ? "04-records" : "03-watch");
            ctx.runOnClient(mc -> {
                click(mc, LobbyLibrary.label("other").getString());
                require(!lib.supported, "Unsupported filter");
                click(mc, LobbyLibrary.label("supported").getString());
            });
        }
        ctx.runOnClient(mc -> {
            lib.mode = LobbyLibrary.Mode.RECORD;
            lib.id = "qa-replay";
            lib.table = sample();
            require(lib.renderFrame(), "Frame failed");
            lib.screen();
            press(mc, buttons(mc).stream().filter(b -> b.getMessage().getString().contains("Rin")).findFirst().orElseThrow());
        });
        photo(ctx, "05-perspectives");
        ctx.runOnClient(mc -> {
            click(mc, lib.identity(2));
            require(lib.viewer == 2 && c.board.viewer == 2, "Wrong viewpoint");
            key(mc, GLFW.GLFW_KEY_RIGHT, true);
            require(lib.round == 1 && c.board.viewer == 3, "Perspective did not follow the player across a seat change");
            key(mc, GLFW.GLFW_KEY_LEFT, true);
            key(mc, GLFW.GLFW_KEY_RIGHT, false);
            key(mc, GLFW.GLFW_KEY_RIGHT, false);
            require(lib.step == 2 && marked(c) && flat(c), "Drawn discard / exposed hand presentation");
        });
        photo(ctx, "06-replay-tools");
        ctx.runOnClient(mc -> {
            tool(mc, "show_cuts");
            tool(mc, "open_hands");
            tool(mc, "hide_names");
            require(!marked(c) && !flat(c) && !lib.name(2).equals("Hana"), "Replay switches did not affect the board");
            key(mc, GLFW.GLFW_KEY_LEFT, false);
            require(lib.step == 1, "Step backwards");
            key(mc, GLFW.GLFW_KEY_SPACE, false);
            require(lib.auto, "Playback did not start");
            key(mc, GLFW.GLFW_KEY_SPACE, false);
            require(!lib.auto, "Playback did not pause");
        });
        photo(ctx, "07-replay-closed-anonymous");
        ctx.runOnClient(mc -> click(mc,"‹"));
        photo(ctx, "08-replay-collapsed");
        ctx.runOnClient(mc -> {
            click(mc,"›");
            tool(mc, "open_hands");
            tool(mc, "hide_names");
            while (lib.step < 5) key(mc, GLFW.GLFW_KEY_RIGHT, false);
            require(meld(lib).size() == 6 && meld(lib).get(0).getAsInt() == 1, "Left player's claimed tile");
        });
        photo(ctx, "09-replay-pon");
        ctx.runOnClient(mc -> {
            while (lib.step < lib.table.steps(lib.round)) key(mc, GLFW.GLFW_KEY_RIGHT, false);
            var upgraded = meld(lib);
            require(upgraded.size() == 8 && upgraded.get(0).getAsInt() == 3
                && upgraded.get(2).getAsInt() == 1, "Added kong did not preserve the original claim");
            key(mc, GLFW.GLFW_KEY_LEFT, false);
            require(meld(lib).size() == 6, "Rewind did not restore the pon");
            key(mc, GLFW.GLFW_KEY_RIGHT, false);
            require(upgraded.equals(meld(lib)), "Seeking forward changed the added kong");
        });
        photo(ctx, "10-replay-added-kong");
        int[][] viewports={{960,720,3},{1280,800,2},{1600,720,2}};
        for (int i=0;i<viewports.length;i++) {
            int[] size=viewports[i];
            final int target=i;
            String name=(11+i*2)+"-"+size[0]+"x"+size[1]+"-scale"+size[2];
            ctx.runOnClient(mc->{
                mc.getWindow().setWindowed(size[0],size[1]);
                mc.options.guiScale().set(size[2]);
                mc.resizeDisplay();
                for (var button : buttons(mc)) {
                    if (button.getY() == mc.screen.height - 26)
                        require(mc.font.width(button.getMessage()) <= button.getWidth() - 4,
                                "Replay navigation label is clipped: " + button.getMessage().getString());
                }
                var head=buttons(mc).stream().filter(b->b.getMessage().getString().endsWith("▾")).findFirst().orElseThrow();
                mouse(mc,head);
                for (int p=0;p<4;p++) {
                    String identity=lib.identity(p);
                    var option=buttons(mc).stream().filter(b->b.getMessage().getString().equals(identity)).findFirst().orElseThrow();
                    require(option.getX()>=0 && option.getRight()<=mc.screen.width && option.getBottom()<=mc.screen.height,
                            "Viewpoint option outside screen: "+identity);
                }
                require(mc.font.width(LobbyLibrary.label("keys"))+8<=mc.screen.width,"Shortcut help exceeds screen width");
            });
            ctx.runOnClient(mc->checkOwnHud(mc,c));
            photo(ctx,name+"-menu");
            ctx.runOnClient(mc->{
                var opt=buttons(mc).stream().filter(b->b.getMessage().getString().equals(lib.identity(target))).findFirst().orElseThrow();
                mouse(mc,opt);
                require(lib.viewer==target,"Pointer did not select the visible ID");
                key(mc,GLFW.GLFW_KEY_RIGHT,true);
                require(lib.round==1 && c.board.viewer==lib.table.playerSeat(1,target),"Shift+Right lost viewpoint");
                key(mc,GLFW.GLFW_KEY_LEFT,true);
                key(mc,GLFW.GLFW_KEY_RIGHT,false);
                require(lib.round==0 && lib.step==1,"Left/right round/step navigation");
                key(mc,GLFW.GLFW_KEY_SPACE,false);
                require(lib.auto,"Space did not play");
                key(mc,GLFW.GLFW_KEY_SPACE,false);
                require(!lib.auto,"Space did not pause");
            });
            photo(ctx,(12+i*2)+"-"+size[0]+"x"+size[1]+"-selected");
        }
        ctx.runOnClient(mc -> {
            lib.back();
        });
    }

    static void checkEventLabels() {
        var font = Minecraft.getInstance().font;
        for (String score : new String[] {"-2  和牌 1", "-18600 Wins 12", "61700  和牌 12", "0 Flowers 3"}) {
            int width = font.width(score);
            float scale = SeatCompass.scoreScale(width, 48);
            require(scale > 0 && width * scale <= 40.001 && SeatCompass.scoreScale(width, width + 8) == 1f,
                    "Compact score labels must remain complete: " + score);
        }
        var refund = JsonParser.parseString("[\"gr\",\"gs\",0,-2,0,2]").getAsJsonArray();
        require(LobbyLibraryScreen.eventText(refund).equals(LobbyLibrary.label("gr").getString()),
                "Kong refund must have its own label");
        var kong = JsonParser.parseString("[\"ag\",21,\"F\",21,21,21,21]").getAsJsonArray();
        String withoutPayment = LobbyLibraryScreen.eventText(kong);
        kong.add("gs");
        for (int delta : new int[] {6,-2,-2,-2}) kong.add(delta);
        require(LobbyLibraryScreen.eventText(kong).equals(withoutPayment + " · " + LobbyLibrary.label("gs").getString()),
                "The kong tile and the payment must both be visible in the replay text");
        for (String settlement : new String[] {"chajiao", "settle_hu", "reveal_hu", "cha_refund", "settle_gang", "final"}) {
            var event = new JsonArray();
            event.add("liuju");
            event.add(settlement);
            String key = "settlement." + settlement;
            require(net.minecraft.client.resources.language.I18n.exists("salasasa.library." + key)
                            && LobbyLibraryScreen.eventText(event).equals(LobbyLibrary.label(key).getString()),
                    "Untranslated settlement step " + settlement);
        }
    }

    private static void mouse(Minecraft mc,Button button) {
        var event=new MouseButtonEvent(button.getX()+button.getWidth()*.5,button.getY()+button.getHeight()*.5,new MouseButtonInfo(0,0));
        require(mc.screen.mouseClicked(event,false),"Screen did not accept click on "+button.getMessage().getString());
        mc.screen.mouseReleased(event);
    }

    static void checkOwnHud(Minecraft mc, SalasasaClient client) {
        var board=client.board;
        int w=mc.screen.width,h=mc.screen.height;
        var score=board.scoreSlot(board.viewer,w,h);
        float rot=cn.satori.mahjong.protocol.TableOrientation.sceneDegrees(board.viewer,SeatedCamera.direction());
        var hand=HandTilePicker.project(client.pos,rot,board.tiles(),board.viewer,w,h);
        require(!hand.isEmpty(),"No projected hand to check");
        for (var tile:hand)
            for(int x=Math.max(score.x(),tile.left());x<Math.min(score.x()+score.width(),tile.right());x++)
                for(int y=Math.max(score.y(),tile.top());y<Math.min(score.y()+23,tile.bottom());y++)
                    if(tile.contains(x+.5,y+.5))throw new AssertionError("Score covers "+tile.tile().key()+" at "+x+","+y+"; score="+score+"; tile="+tile.left()+","+tile.top()+","+tile.right()+","+tile.bottom()+"; viewport="+w+"x"+h);
        if (client.library.table==null) {
            for(int x=score.x();x<score.x()+score.width();x++) for(int y=score.y();y<score.y()+23;y++)
                require(!CurrentWaitIndicator.contains(w,h,x,y),"Score covers wait hint");
        } else if(PlayBoard.sideFooter(h)) {
            var keys=LobbyLibrary.label("keys_short");
            require(8+mc.font.width(keys)<score.x(),"Shortcut help overlaps the compact score");
        }
    }

    private static JsonArray meld(LobbyLibrary lib) {
        return lib.table.frame(lib.round,lib.step,2).getAsJsonObject("game_info")
            .getAsJsonArray("players_info").get(2).getAsJsonObject().getAsJsonArray("combination_mask").get(0).getAsJsonArray();
    }

    private static void photo(ClientGameTestContext ctx, String name) {
        ctx.waitTicks(4);
        ctx.takeScreenshot("replay-controls-" + name);
    }

    private static boolean flat(SalasasaClient c) {
        return c.board.tiles().stream().filter(t -> t.key().startsWith("hand-")).allMatch(t -> t.pitch() == -90);
    }

    private static boolean marked(SalasasaClient c) {
        return c.board.tiles().stream().filter(t -> t.key().startsWith("river-"))
                .anyMatch(t -> (c.board.presentation.style(t) & PlayHints.GRAY) != 0);
    }

    private static void click(Minecraft mc, String label) {
        press(mc, buttons(mc).stream().filter(b -> b.active && b.getMessage().getString().equals(label)).findFirst().orElseThrow());
    }

    private static void tool(Minecraft mc, String key) {
        press(mc, buttons(mc).stream().filter(b -> b.getMessage().getString().endsWith(LobbyLibrary.label(key).getString())).findFirst().orElseThrow());
    }

    private static void key(Minecraft mc, int key, boolean shift) {
        require(mc.screen.keyPressed(new KeyEvent(key, 0, shift ? GLFW.GLFW_MOD_SHIFT : 0)), "Navigation key was ignored");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static RecordedTable sample() {
        var payload = new JsonObject();
        payload.add("game_title", JsonParser.parseString("""
            {"rule":"guobiao","sub_rule":"guobiao/standard","starting_score":100,"max_round":4,
             "p0_name":"Rin","p1_name":"Aki","p2_name":"Hana","p3_name":"Yuki",
             "p0_uid":101,"p1_uid":102,"p2_uid":103,"p3_uid":104}
            """));
        var rounds = new JsonObject();
        for (int i=0;i<2;i++) {
            var r = new JsonObject();
            r.addProperty("round_index", i);
            r.addProperty("current_round", i+1);
            r.add("seats", JsonParser.parseString(i == 0 ? "[0,1,2,3]" : "[1,0,3,2]"));
            for (int seat=0;seat<4;seat++) {
                var hand = new JsonArray();
                for (int j=0;j<13;j++) hand.add(11 + j%9 + 10*((j+seat)%3));
                r.add("p"+seat+"_tiles", hand);
            }
            var wall = new JsonArray();
            for (int j=0;j<84;j++) wall.add(11 + j%9);
            r.add("tiles_list", wall);
            r.add("action_ticks", JsonParser.parseString("""
                [["d",29],["c",29,"T"],["d",34],["c",34,"T"],["p",34,2,34,34],["c",31,"F"],
                 ["d",19],["c",19,"T"],["d",15],["c",15,"T"],["d",22],["c",22,"T"],["d",34],["jg",34,"T",34]]
                """));
            rounds.add("round_index_"+i, r);
        }
        payload.add("game_round", rounds);
        return new RecordedTable("qa-replay", payload);
    }
}
