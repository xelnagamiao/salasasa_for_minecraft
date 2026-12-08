package cn.satori.mahjong.client;

import cn.salasasa.platform.HongqueWire;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.client.Minecraft;

/** Runs local-service wire captures through the Minecraft renderer, including attached post-action snapshots. */
final class RegionalWireCapture {
    private final SalasasaClient client = SalasasaClient.INSTANCE;
    private final Deque<String> rules = new ArrayDeque<>(List.of("classical", "zhongyong", "hongzhong", "nanchang",
            "beijing", "shanghai", "wuhan"));
    private final Deque<JsonObject> frames = new ArrayDeque<>();
    private final Path folder;
    private final BiConsumer<Minecraft, String> snapshot;
    private String rule;
    private int delay, commits, expectedWall;
    private boolean settlement;

    RegionalWireCapture(Path folder, BiConsumer<Minecraft, String> snapshot) {
        this.folder = folder;
        this.snapshot = snapshot;
    }

    boolean tick(Minecraft mc) throws IOException {
        if (delay-- > 0) return false;
        if (settlement) {
            if (!client.board.hasBlockingResultOverlay()) throw new IllegalStateException(rule + " settlement missing");
            var scene = client.board.scene();
            if (rule.equals("wuhan") && expectedWall >= 0 && scene.center(scene.now()).remaining() != expectedWall)
                throw new IllegalStateException("Wuhan settlement opened before the wall reached " + expectedWall);
            snapshot.accept(mc, rule + "-03-settlement");
            frames.clear();
            settlement = false;
        }
        if (frames.isEmpty()) {
            if (rules.isEmpty()) return true;
            rule = rules.removeFirst();
            commits = 0;
            expectedWall = -1;
            client.board.clear();
            String prefix = System.getProperty("salasasa.verifyRegionalWirePrefix", "wire-");
            try (var lines = Files.lines(folder.resolve(prefix + rule + ".jsonl"))) {
                lines.map(line -> JsonParser.parseString(line).getAsJsonObject())
                        .filter(frame -> PlayBoard.text(frame, "type").startsWith("gamestate/"))
                        .forEach(frames::addLast);
            }
            client.onGame(frames.removeFirst());
            delay = 85;
            return false;
        }
        if (commits == 0) snapshot.accept(mc, rule + "-01-opening");
        for (int burst = 0; burst < 12 && !frames.isEmpty(); burst++) {
            var packet = frames.removeFirst();
            client.onGame(packet);
            var handAsk = HongqueWire.object(packet, "ask_hand_action_info");
            if (handAsk != null && handAsk.has("remain_tiles"))
                expectedWall = PlayBoard.number(handAsk, "remain_tiles", expectedWall);
            var action = HongqueWire.object(packet, "do_action_info");
            if (action != null && !PlayBoard.bool(action, "is_claim")) {
                assertHandCounts(packet);
                if (++commits == 12) {
                    snapshot.accept(mc, rule + "-02-actions");
                    return false;
                }
            }
            if (packet.has("show_result_info") || packet.has("show_shuhewei_info")) {
                settlement = true;
                delay = 180;
                return false;
            }
        }
        if (frames.isEmpty()) throw new IllegalStateException(rule + " has no recorded settlement");
        return false;
    }

    private void assertHandCounts(JsonObject packet) {
        var info = HongqueWire.object(packet, "game_info");
        if (info == null) return;
        for (var row : HongqueWire.array(info, "players_info")) {
            var player = row.getAsJsonObject();
            int index = PlayBoard.number(player, "player_index", -1);
            int expected = PlayBoard.number(player, "hand_tiles_count", -1);
            int actual = client.board.seatHand(index).size();
            if (expected >= 0 && expected != actual)
                throw new IllegalStateException(rule + " action " + commits + " seat " + index + " expected "
                        + expected + " tiles, got " + actual);
        }
    }
}
