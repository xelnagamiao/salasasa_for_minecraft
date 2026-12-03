package cn.satori.mahjong.client;

import cn.satori.mahjong.protocol.TableOrientation;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Exercise actual scene projection and rendering after both a reconnect and a live public call. */
final class MeldVisibilityCapture {
    private static final Gson JSON = new Gson();
    private static final int[] HAND = {11,12,13,14,15,16,21,22,23,24,25,31,32};
    private static final List<Integer> PUNG = List.of(1,45,0,45,0,45);
    private static final List<Integer> KAKAN = List.of(3,45,1,45,0,45,0,45);

    static void run(ClientGameTestContext context) {
        var state = SalasasaClient.INSTANCE;
        var report = new ArrayList<String>();
        // The existing 10 views exercise four seats, responsive sizes and four complete melds.
        // Also check each of the four actual seats at both ends of the common pitch range.
        int[] extraViews = {0,1,2,0,1,3};
        for (int sample = 0; sample < 10 + extraViews.length; sample++) {
            final int view = sample < 10 ? sample % 4 : extraViews[sample - 10];
            int w = sample == 4 || sample == 8 || sample == 9 ? 960 : sample == 5 ? 1600 : 1280;
            int h = w == 1280 ? 800 : 720;
            int scale = sample==8 ? 3 : 2;
            boolean many = sample==9;
            int pitch = sample == 6 || sample >= 13 ? 65 : sample == 7 || sample >= 10 ? 40 : 45;
            String layout = w + "x" + h + (pitch!=45 ? "-pitch"+pitch : "")
                + (scale!=2 ? "-scale"+scale : "") + (many ? "-four-groups" : "");
            context.runOnClient(mc -> {
                mc.getWindow().setWindowed(w,h);
                mc.options.guiScale().set(scale);
                mc.resizeDisplay();
                SeatedCamera.settings(cn.satori.mahjong.protocol.TableCameraFraming.DEFAULT.withPitch(pitch));
            });
            final int upstream = Math.floorMod(view - 1, 4);
            context.runOnClient(mc -> {
                var packet = CurrentWaitCapture.packet("guobiao", HAND, 0, false, false);
                var game = packet.getAsJsonObject("game_info");
                game.addProperty("view_player_index", view);
                for (int i = 0; i < 4; i++) {
                    var seat = game.getAsJsonArray("players_info").get(i).getAsJsonObject();
                    seat.add("hand_tiles", i == view ? JSON.toJsonTree(HAND) : new JsonArray());
                    seat.add("combination_mask", JSON.toJsonTree(many ? List.of(PUNG,List.of(1,22,0,23,0,24),
                        List.of(0,41,1,41,0,41),List.of(0,21,0,21,1,21)) : List.of(PUNG)));
                    seat.add("huapai_list", JSON.toJsonTree(i == view ? List.of(51,52,53,54,55) : List.of(55 + Math.floorMod(i-view,4))));
                    seat.addProperty("hand_tiles_count", many ? 1 : 10);
                }
                state.onGame(packet);
            });
            context.waitTicks(35);
            check(context, state, report, view, upstream, 3, layout + "-restored");
            context.runOnClient(mc -> {
                var action = new JsonObject();
                action.add("action_list", JSON.toJsonTree(List.of("jiagang")));
                action.addProperty("action_player", upstream);
                action.addProperty("action_tick", 3);
                action.add("combination_mask", JSON.toJsonTree(KAKAN));
                var message = new JsonObject();
                message.add("do_action_info", action);
                state.onGame(message);
            });
            context.waitTicks(35);
            check(context, state, report, view, upstream, 4, layout + "-added-kong");
        }
        try { Files.write(Path.of("meld-visibility.txt"), report); }
        catch (java.io.IOException ex) { throw new AssertionError(ex); }
    }

    private static void check(ClientGameTestContext ctx, SalasasaClient client, List<String> report,
                              int viewer, int seat, int count, String stage) {
        String key = "clip-meld-" + viewer + "-" + stage;
        ctx.runOnClient(mc -> {
            var board = client.board;
            ReplayControlsCapture.checkOwnHud(mc,client);
            var tiles = board.tiles().stream().filter(t -> t.key().startsWith("meld-" + seat + "-0-")).toList();
            if (tiles.size() != count || tiles.stream().anyMatch(t -> t.face() != PlayBoard.face(45)))
                throw new AssertionError("Missing public red dragon tiles: " + tiles);
            float angle = TableOrientation.sceneDegrees(viewer, SeatedCamera.direction());
            var projected = HandTilePicker.project(client.pos, angle, tiles, -1, mc.screen.width, mc.screen.height);
            if (projected.size() != count) throw new AssertionError("Meld outside camera: " + key);
            var publicTiles = board.tiles().stream().filter(t -> t.key().startsWith("meld-") || t.key().startsWith("flower-")).toList();
            var regions = HandTilePicker.project(client.pos,angle,publicTiles,-1,mc.screen.width,mc.screen.height);
            if (regions.size() != publicTiles.size()) throw new AssertionError("Missing public tile on screen: " + key);
            for (var region : regions) {
                int inside=0, covered=0;
                var labels=new java.util.TreeSet<String>();
                for(int x=region.left();x<region.right();x+=2) for(int y=region.top();y<region.bottom();y+=2) {
                    if(!region.contains(x+.5,y+.5))continue;
                    inside++;
                    final int px=x,py=y;
                    var covers=mc.screen.children().stream()
                        .filter(net.minecraft.client.gui.components.AbstractWidget.class::isInstance)
                        .map(net.minecraft.client.gui.components.AbstractWidget.class::cast)
                        .filter(b -> b.visible && px>=b.getX() && px<b.getRight() && py>=b.getY() && py<b.getBottom())
                        .map(b -> b.getMessage().getString()).toList();
                    boolean score=false;
                    for(int s=0;s<4;s++) {
                        var bounds=board.scoreSlot(s,mc.screen.width,mc.screen.height);
                        if(px>=bounds.x() && px<bounds.x()+bounds.width() && py>=bounds.y() && py<bounds.y()+23)score=true;
                    }
                    if(score)labels.add("score");
                    labels.addAll(covers);
                    if(score || !covers.isEmpty())covered++;
                }
                String glyph = "";
                if (region.tile().key().startsWith("flower-")) {
                    double dx = 0, dy = 0;
                    for (int i=0;i<8;i++) {
                        // Corner indices follow the rendered cuboid's local x, y, z axes.
                        int sign = (i & 2) == 0 ? -1 : 1;
                        dx += sign * region.corners().get(i).x() / 4;
                        dy += sign * region.corners().get(i).y() / 4;
                    }
                    int relative = Math.floorMod(region.tile().seat() - viewer,4);
                    boolean inward = switch (relative) {
                        case 0 -> -dy > Math.abs(dx);
                        case 1 -> -dx > Math.abs(dy);
                        case 2 -> dy > Math.abs(dx);
                        default -> dx > Math.abs(dy);
                    };
                    if (!inward) throw new AssertionError("Wrong flower head: "+key+" "+region.tile().key()+" "+dx+","+dy);
                    glyph = String.format(java.util.Locale.ROOT," head=(%.1f,%.1f)",dx,dy);
                }
                report.add(key + " " + region.tile().key() + " " + region.left() + "," + region.top()
                        + "," + region.right() + "," + region.bottom() + " blocked=" + covered+"/"+inside+" "+labels+glyph);
                if (covered != 0) throw new AssertionError("Obscured public tile: " + report.getLast());
            }
        });
        ctx.takeScreenshot(key);
    }
}
