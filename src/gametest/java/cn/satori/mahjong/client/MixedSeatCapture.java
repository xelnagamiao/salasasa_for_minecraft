package cn.satori.mahjong.client;

import cn.salasasa.platform.LobbyRules;
import cn.salasasa.platform.PlatformText;
import cn.satori.mahjong.protocol.TableCameraFraming;
import cn.satori.mahjong.protocol.TableOrientation;
import cn.satori.mahjong.protocol.TableScene.Tile;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;

/** Renders every authorized real LocalMatch recipient by feeding its unchanged private packet to the client. */
final class MixedSeatCapture {
    static void run(ClientGameTestContext ctx, Path snapshots) {
        var c = SalasasaClient.INSTANCE;
        prepareCamera(ctx, c);
        if (Files.isDirectory(snapshots)) {
            try (var files = Files.list(snapshots)) {
                var batches = files.filter(path -> path.getFileName().toString().endsWith(".jsonl")).sorted().toList();
                require(!batches.isEmpty(), "No private snapshot batches");
                for (var batch : batches) {
                    String key = batch.getFileName().toString().replaceFirst("\\.jsonl$", "");
                    runBatch(ctx, c, batch, key + "-");
                }
            } catch (IOException e) { throw new UncheckedIOException(e); }
        } else {
            runBatch(ctx, c, snapshots, "");
        }
    }

    static void prepareCamera(ClientGameTestContext ctx, SalasasaClient c) {
        ctx.runOnClient(mc -> {
            mc.getWindow().setWindowed(1280, 800);
            mc.options.guiScale().set(2);
            mc.resizeDisplay();
        });
        ctx.waitFor(mc -> {
            if (!SeatedCamera.active()) return false;
            var window = mc.getWindow();
            var pose = TableCameraFraming.fit(SeatedCamera.settings(), SeatedCamera.direction(),
                    (double) window.getWidth() / window.getHeight());
            var eye = pose.eye();
            var camera = mc.gameRenderer.getMainCamera();
            return camera.position().distanceToSqr(c.pos.getX() + .5 + eye.x(), c.pos.getY() + eye.y(),
                    c.pos.getZ() + .5 + eye.z()) < .0004 && Math.abs(camera.xRot() - pose.pitch()) < .1;
        }, 250);
    }

    private static void runBatch(ClientGameTestContext ctx, SalasasaClient c, Path snapshots, String prefix) {
        var rosters = new HashSet<Integer>();
        var frames = new HashSet<String>();
        try (var input = Files.newBufferedReader(snapshots);
             var report = Files.newBufferedWriter(Path.of(prefix + "mixed-seat-proof.jsonl"))) {
            for (String line; (line = input.readLine()) != null;) {
                var frame = JsonParser.parseString(line).getAsJsonObject();
                int pattern = frame.get("roster").getAsInt(), viewer = frame.get("viewer").getAsInt();
                String name = prefix + "roster-%03d-view-%d".formatted(pattern, viewer);
                require(frames.add(name), name + " duplicate");
                rosters.add(pattern);
                var packet = frame.getAsJsonObject("packet");
                ctx.runOnClient(mc -> {
                    // These recipients have independent sessions. In particular, two different
                    // people at the same Sichuan table must not continue one another's exchange.
                    c.board.clear();
                    c.onGame(packet);
                });
                ctx.waitFor(mc -> c.board.active && c.board.viewer == viewer
                        && c.board.id.equals(packet.get("gamestate_id").getAsString())
                        && !c.board.scene().animating(c.board.scene().now()), 250);
                ctx.waitTicks(2);
                JsonObject checked;
                try {
                    checked = ctx.computeOnClient(mc -> verify(mc, c, frame));
                } catch (RuntimeException | AssertionError failure) {
                    ctx.takeScreenshot("failure-" + name);
                    throw failure;
                }
                ctx.takeScreenshot(name);
                checked.addProperty("screenshot", name);
                report.write(checked.toString());
                report.newLine();
                report.flush();
            }
        } catch (IOException ex) { throw new UncheckedIOException(ex); }
        require(rosters.size() == 175 && frames.size() == 256, "Incomplete ordered rosters or private recipients");
    }

    private static JsonObject verify(Minecraft mc, SalasasaClient c, JsonObject frame) {
        var info = frame.getAsJsonObject("packet").getAsJsonObject("game_info");
        int view = frame.get("viewer").getAsInt(), encoded = frame.get("roster").getAsInt();
        var center = c.board.scene().center(c.board.scene().now());
        String rule = frame.get("rule").getAsString();
        require(mc.screen instanceof SalasasaScreen && c.page == SalasasaClient.Page.GAME, "Game viewport");
        require(center != null && center.viewer() == view && center.ruleMode().equals(rule), "Rendered rule and view");
        require(info.get("view_player_index").getAsInt() == view, "Recipient");
        var options = new JsonObject();
        options.addProperty("game_round", 1);
        options.add("bot_speed", frame.get("speed"));
        options.addProperty("random_seed", "%064x".formatted(frame.get("seed").getAsLong()));
        var config = LobbyRules.tableConfig(frame.get("preset").getAsString(), options);
        for (var entry : config.entrySet())
            require(entry.getValue().equals(info.get(entry.getKey())), "Wrong preset option " + entry.getKey());
        var all = c.board.tiles();
        var labels = new ArrayList<String>();
        var counts = new ArrayList<Integer>();
        float angle = TableOrientation.sceneDegrees(view, SeatedCamera.direction());
        for (int seat = 0; seat < 4; seat++) {
            int current = seat;
            var p = info.getAsJsonArray("players_info").get(seat).getAsJsonObject();
            int kind = List.of(-1,0,2,3).get(encoded >> (2 * seat) & 3);
            require(kind == frame.getAsJsonArray("kinds").get(seat).getAsInt(), "Seat pattern");
            int uid = p.get("user_id").getAsInt();
            require(p.get("player_index").getAsInt() == seat && (kind < 0 ? uid == 101 + seat : uid == kind), "Seat identity");
            String label = hudLabel(c.board,seat);
            String expected = switch (kind) {
                case 0 -> PlatformText.tr("salasasa.ui.mahjong_robert");
                case 2 -> PlatformText.tr("salasasa.ui.tile_efficiency_robert");
                case 3 -> PlatformText.tr("salasasa.ui.high_performance_robert");
                default -> "Seat" + seat;
            };
            require(expected.equals(label), "Rendered seat label: " + label + " / " + expected);
            var slot = c.board.scoreSlot(seat, mc.screen.width, mc.screen.height);
            String wind = PlatformText.tr("salasasa.ui.eswn").substring(seat,seat+1);
            require(mc.font.width(wind + " " + label) <= slot.width() - 8, "Score panel truncates " + label);
            labels.add(label);
            boolean own = seat == view;
            require(p.has("hand_tiles") == own && (!own || kind < 0 && p.get("hand_tiles").equals(frame.get("hand"))),
                    "Recipient hand privacy");
            var hand = all.stream().filter(t -> t.seat() == current && t.key().startsWith("hand-")).toList();
            require(hand.size() == p.get("hand_tiles_count").getAsInt(), "Hand count " + hand.size());
            if (own) {
                var physical = p.getAsJsonArray("hand_tiles").asList().stream()
                        .map(t -> PlayBoard.face(t.getAsInt())).sorted().toList();
                require(physical.equals(hand.stream().map(Tile::face).sorted().toList()), "Own hand faces");
            } else require(hand.stream().allMatch(t -> t.face() == PlayBoard.face(0)), "Other hand rendered face up");
            var rivers = all.stream().filter(t -> t.seat() == current && t.key().startsWith("river-")).toList();
            require(!rivers.isEmpty() && rivers.size() == p.getAsJsonArray("discard_tiles").size(), "Visible river");
            int riverRects = HandTilePicker.project(c.pos, angle, rivers, -1, mc.screen.width, mc.screen.height).size();
            int handRects = HandTilePicker.project(c.pos, angle, hand, seat, mc.screen.width, mc.screen.height).size();
            require(riverRects == rivers.size() && handRects == hand.size(),
                    "Offscreen at roster " + encoded + " viewer " + view + " seat " + seat +
                    ": rivers " + riverRects + "/" + rivers.size() + ", hands " + handRects + "/" + hand.size() +
                    ", camera " + mc.gameRenderer.getMainCamera().position() + ", table " + c.pos + ", angle " + angle);
            counts.add(rivers.size());
            require(center.seats().get(seat).score() == p.get("score").getAsInt(), "Rendered score");
        }
        var proof = frame.deepCopy();
        proof.remove("packet"); proof.remove("hand");
        proof.addProperty("handCount", frame.getAsJsonArray("hand").size());
        proof.add("labels", new com.google.gson.Gson().toJsonTree(labels));
        proof.add("riverCounts", new com.google.gson.Gson().toJsonTree(counts));
        return proof;
    }

    private static String hudLabel(PlayBoard board, int seat) {
        try {
            var field = PlayBoard.class.getDeclaredField("seats");
            field.setAccessible(true);
            var row = ((Object[]) field.get(board))[seat];
            var label = row.getClass().getDeclaredMethod("displayName");
            label.setAccessible(true);
            return (String) label.invoke(row);
        } catch (ReflectiveOperationException ex) { throw new AssertionError(ex); }
    }

    private static void require(boolean result, String error) {
        if (!result) throw new AssertionError(error);
    }
}
