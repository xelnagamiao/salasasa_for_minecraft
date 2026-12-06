package cn.satori.mahjong.client;

import cn.salasasa.local.riichi.RiichiPoints;
import cn.salasasa.local.sichuan.SichuanSettlement;
import cn.satori.mahjong.protocol.TableScene;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;

import java.util.List;
import java.util.function.BiConsumer;
import java.nio.file.Files;
import java.nio.file.Path;

/** Native-client recordings using deterministic settlement packets and real table projections. */
final class SettlementAndStickCapture {
    private final SalasasaClient client;
    private static final List<String> SICHUAN_HANDS = List.of(
            "[11,12,13,14,15,16,21,22,23,24,25,26,27]",
            "[11,11,12,14,16,18,21,23,25,27,29,29,29]",
            "[11,12,13,14,15,16,21,22,23,24,25,26,27]",
            "[11,12,13,14,15,16,21,22,23,24,25,26,27]");
    private static final int SICHUAN_KONG_SCORE = 2;
    private int stage, tick;
    private List<SichuanSettlement.Check> checks;
    private final int[] scores = new int[4];
    private final JsonObject pythonPackets;

    SettlementAndStickCapture(SalasasaClient client) {
        this.client = client;
        String packetFile = System.getProperty("salasasa.verifyPythonSichuan");
        try {
            pythonPackets = packetFile == null ? null : JsonParser.parseString(Files.readString(Path.of(packetFile)))
                    .getAsJsonObject();
        } catch (java.io.IOException error) {
            throw new IllegalStateException("Cannot read the Python settlement packets", error);
        }
    }

    boolean tick(Minecraft mc, BiConsumer<Minecraft, String> snap) {
        tick++;
        if (pythonPackets != null) {
            if (stage < 3) return capturePython(mc, snap);
            return captureSticks(mc, snap);
        }
        switch (stage) {
            case 0 -> {
                if (tick == 1) snapshot("riichi", 25000, 0, 0b0101);
                if (tick == 24) {
                    var result = result("ryuukyoku");
                    result.add("tenpai_hands", parse("{\"0\":[11,12,13,22,23,24,34,35,36,37,38,39,45],\"2\":[12,13,14,25,26,27,31,32,33,41,41,42,42]}"));
                    result.add("tenpai_tiles", parse("{\"0\":[45],\"2\":[41,42]}"));
                    var payments = RiichiPoints.drawPayments(List.of(0, 2), List.of(), 0, new JsonObject());
                    send("riichi", result, payments.asList().stream().mapToInt(e -> e.getAsInt()).toArray(), true);
                }
                if (tick == 143) ready("riichi");
                if (tick == 68) snap.accept(mc, "riichi-waits");
                if (tick == 156) snap.accept(mc, "riichi-noten-ready");
                if (tick % 2 == 0) snap.accept(mc, "draw-riichi-%03d".formatted(tick / 2));
                if (tick == 180) advance();
            }
            case 1 -> {
                if (tick == 1) snapshot("GB", 0, 0, 0);
                if (tick == 24) {
                    var result = result("liuju");
                    result.add("tenpai_hands", parse("{\"0\":[11,12,13,21,22,23,31,32,33,41,41,41,45]}"));
                    result.add("tenpai_tiles", parse("{\"0\":[45]}"));
                    send("GB", result, new int[4], false);
                }
                if (tick == 88) {
                    if (mc.screen.children().stream().filter(net.minecraft.client.gui.components.Button.class::isInstance)
                            .map(node -> ((net.minecraft.client.gui.components.Button) node).getMessage().getString())
                            .anyMatch(cn.salasasa.platform.PlatformText.tr("salasasa.ui.ready_label")::equals))
                        throw new AssertionError("Draw showed an acknowledgement without a ready window");
                    snap.accept(mc, "guobiao-waits-no-ready");
                }
                if (tick % 2 == 0) snap.accept(mc, "draw-guobiao-%03d".formatted(tick / 2));
                if (tick == 132) advance();
            }
            case 2, 3 -> {
                boolean paced = stage == 3;
                if (tick == 1) {
                    snapshot("sichuan", 0, 0, 0);
                    checks = SichuanSettlement.finish(List.of(
                            seat(SICHUAN_HANDS.get(0), 3, "[31]"),
                            seat(SICHUAN_HANDS.get(1), 3, "[31]"),
                            seat(SICHUAN_HANDS.get(2), 1, "[21]"),
                            seat(SICHUAN_HANDS.get(3), 3, "[31]")),
                            List.of(SichuanSettlement.kong("angang", 1, 0, new boolean[4])),
                            new JsonObject(), "sichuan/standard", -1);
                }
                if (!paced && tick == 22) {
                    var reveal = result("liuju");
                    reveal.addProperty("liuju_step", "reveal_hu");
                    reveal.add("liuju_hu_hands", parse("{\"0\":[11,12,13,14,15,16,21,22,23,24,25,26,27,27]}"));
                    send("sichuan", reveal, new int[4], false);
                    var win = result("hu_self");
                    win.addProperty("liuju_step", "settle_hu");
                    win.addProperty("hepai_player_index", 0);
                    win.addProperty("hepai_tile", 27);
                    win.addProperty("hu_score", 2);
                    win.addProperty("suppress_hand_reveal", true);
                    win.add("hepai_player_hand", parse("[11,12,13,14,15,16,21,22,23,24,25,26,27,27]"));
                    win.add("hu_fan", parse("[\"平和\"]"));
                    send("sichuan", win, new int[] {6, -2, -2, -2}, false);
                    for (int i = 0; i < checks.size(); i++) sichuanCheck(checks.get(i), i == checks.size() - 1);
                }
                if (paced && tick >= 22 && (tick - 22) % 70 == 0) {
                    int index = (tick - 22) / 70;
                    if (index < checks.size()) {
                        sichuanCheck(checks.get(index), index == checks.size() - 1);
                    }
                }
                int last = paced ? 22 + 70 * (checks.size() - 1) : 22 + 33 + 75 + 68 * (checks.size() - 1);
                if (tick == last + 36) ready("sichuan");
                if (!paced && tick == 100) snap.accept(mc, "sichuan-win");
                if (!paced && tick == 186) snap.accept(mc, "sichuan-check");
                if (!paced && tick == last + 50) snap.accept(mc, "sichuan-final-check");
                if (tick % 2 == 0) snap.accept(mc,
                        (paced ? "draw-sichuan-steps-%03d" : "draw-sichuan-local-%03d").formatted(tick / 2));
                if (tick >= last + 80) advance();
            }
            case 4 -> {
                if (tick == 1) {
                    snapshot("sichuan", 0, 0, 0);
                    groupedLedger();
                }
                if (tick == 18) snap.accept(mc, "sichuan-doubles-ledger");
                if (tick == 130) snap.accept(mc, "sichuan-doubles-total");
                if (tick == 135) advance();
            }
            case 5 -> {
                return captureSticks(mc, snap);
            }
            default -> throw new IllegalStateException("Unexpected capture stage " + stage);
        }
        return false;
    }

    private boolean capturePython(Minecraft mc, BiConsumer<Minecraft, String> snap) {
        boolean selfView = stage == 1;
        boolean zimo = stage < 2;
        String kind = zimo ? "zimo" : "ron";
        String view = selfView ? "winner" : "opponent";
        String tag = "python-" + kind + "-" + view;
        var sample = pythonPackets.getAsJsonObject(kind).getAsJsonObject(view);
        var packets = sample.getAsJsonArray("packets");
        if (tick == 1) client.onGame(sample.getAsJsonObject("start"));
        if (tick == 22) client.onGame(packets.get(0).getAsJsonObject());
        if (tick == 47 || tick == 68) {
            var tiles = client.board.tiles();
            var marker = tiles.stream().filter(tile -> tile.key().equals("sichuan-win-1")).findFirst()
                    .orElseThrow(() -> new AssertionError("Winning tile missing from the flower area"));
            if (marker.pitch() != (zimo ? 90 : -90)
                    || zimo && !selfView && marker.face() != 37
                    || tiles.stream().filter(tile -> tile.key().startsWith("hand-1-"))
                            .anyMatch(tile -> tile.pitch() == -90)
                    || client.board.hasBlockingResultOverlay())
                throw new AssertionError("The mid-hand Sichuan win exposed the concealed hand or result");
            snap.accept(mc, tag + (tick == 47 ? "-mid-hand" : "-reconnected"));
        }
        if (tick == 54) client.onGame(sample.getAsJsonObject("reconnect"));
        if (tick == 82) client.onGame(packets.get(1).getAsJsonObject());
        if (tick == 104) {
            var tiles = client.board.tiles();
            long revealedSeats = tiles.stream().filter(tile -> tile.key().startsWith("hand-") && tile.pitch() == -90)
                    .map(TableScene.Tile::seat).distinct().count();
            if (revealedSeats != 4 || tiles.stream().anyMatch(tile -> tile.key().startsWith("sichuan-win-")))
                throw new AssertionError("The final Sichuan reveal did not open four hands and clear the markers");
            snap.accept(mc, tag + "-all-hands");
        }
        if (tick == 119) {
            for (int index = 2; index < packets.size(); index++)
                client.onGame(packets.get(index).getAsJsonObject());
        }
        if (tick == 145) snap.accept(mc, tag + "-final-win");
        if (tick == 227) snap.accept(mc, tag + "-check");
        if (tick % 2 == 0) snap.accept(mc, tag + "-%03d".formatted(tick / 2));
        if (tick >= 360) advance();
        return false;
    }

    private boolean captureSticks(Minecraft mc, BiConsumer<Minecraft, String> snap) {
        if (tick == 1) snapshot("riichi", 25000, 50, 0b0101);
        if (tick == 20) captureStickSeats(mc, snap, List.of(0, 2), "riichi-sticks-near-and-far");
        if (tick == 22) snapshot("riichi", 25000, 50, 0b1010);
        if (tick == 42) captureStickSeats(mc, snap, List.of(1, 3), "riichi-sticks-left-and-right");
        return tick >= 46;
    }

    private void captureStickSeats(Minecraft mc, BiConsumer<Minecraft, String> snap,
            List<Integer> expected, String name) {
        var seats = client.board.tiles().stream().filter(tile -> tile.face() == -2)
                .map(TableScene.Tile::seat).sorted().toList();
        if (!seats.equals(expected)) throw new AssertionError("Incorrect riichi stick seats: " + seats);
        snap.accept(mc, name);
    }

    private void advance() {
        stage++;
        tick = 0;
    }

    private void sichuanCheck(SichuanSettlement.Check check, boolean finalStep) {
        var result = result("liuju");
        result.addProperty("liuju_step", "chajiao");
        result.addProperty("hepai_player_index", check.seat());
        result.addProperty("liuju_status_final", finalStep);
        var status = new JsonObject();
        status.addProperty(Integer.toString(check.seat()), check.status());
        result.add("liuju_status", status);
        var hands = new JsonObject();
        hands.add(Integer.toString(check.seat()), parse(SICHUAN_HANDS.get(check.seat())));
        result.add("liuju_hands", hands);
        var waits = new JsonObject();
        var tiles = new JsonArray();
        check.waits().forEach(tiles::add);
        waits.add(Integer.toString(check.seat()), tiles);
        result.add("tenpai_tiles", waits);
        result.addProperty("liuju_refund", check.refunded());
        send("sichuan", result, check.deltas(), finalStep);
    }

    private void groupedLedger() {
        var result = result("liuju");
        result.addProperty("liuju_step", "board_summary");
        result.addProperty("liuju_status_final", true);
        result.add("sichuan_settlement", parse("""
                {"round":1,"max_rounds":8,"team_changes":[4,-4],"team_totals":[4,-4],
                 "changes":{"0":6,"1":-2,"2":-1,"3":-3},
                 "players":[{"seat":0,"team_id":0,"username":"测试玩家甲"},
                            {"seat":1,"team_id":0,"username":"测试玩家乙"},
                            {"seat":2,"team_id":1,"username":"测试玩家丙"},
                            {"seat":3,"team_id":1,"username":"测试玩家丁"}],
                 "events":[{"seat":0,"kind":"zimo","fans":["平和"],"hand":[11,12,13,14,15,16,21,22,23,24,25,26,27,27],"win_tile":27,
                            "changes":{"0":6,"1":-2,"2":-2,"3":-2}},
                           {"seat":2,"kind":"chajiao","detail":"有叫","changes":{"2":1,"3":-1}}]}
                """));
        send("sichuan", result, new int[] {6, -2, -1, -3}, true);
    }

    private void snapshot(String channel, int initial, int remaining, int riichiSeats) {
        var packet = Verify1211Capture.makeRiichiSnapshot();
        packet.addProperty("type", "gamestate/" + channel + "/game_info");
        var game = packet.getAsJsonObject("game_info");
        game.addProperty("room_rule", channel);
        game.addProperty("gamestate_id", "verify-settlement-" + stage);
        game.addProperty("view_player_index", 0);
        game.addProperty("tile_count", remaining);
        game.addProperty("riichi_sticks", Integer.bitCount(riichiSeats));
        game.remove("ura_dora_indicators");
        if (!channel.equals("riichi")) game.remove("dora_indicators");
        if (channel.equals("sichuan")) game.addProperty("sub_rule", "sichuan/standard");
        var rows = game.getAsJsonArray("players_info");
        for (int i = 0; i < 4; i++) {
            var seat = rows.get(i).getAsJsonObject();
            boolean declared = (riichiSeats & (1 << i)) != 0;
            int score = initial - (declared ? 1000 : 0);
            if (channel.equals("sichuan")) {
                score += i == 1 ? 3 * SICHUAN_KONG_SCORE : -SICHUAN_KONG_SCORE;
                seat.addProperty("dingque_suit", i == 2 ? 1 : 3);
                if (i == 0) seat.add("hand_tiles", parse(SICHUAN_HANDS.getFirst()));
            }
            scores[i] = score;
            seat.addProperty("score", score);
            seat.addProperty("riichi_accepted", declared);
        }
        client.onGame(packet);
    }

    private static JsonObject seat(String hand, int dingque, String discards) {
        var row = new JsonObject();
        row.add("hand", parse(hand));
        row.add("melds", new JsonArray());
        row.addProperty("dingque", dingque);
        row.add("discards", parse(discards));
        return row;
    }

    private static JsonObject result(String kind) {
        var result = new JsonObject();
        result.addProperty("hu_class", kind);
        result.addProperty("hepai_player_index", -1);
        return result;
    }

    private void send(String channel, JsonObject result, int[] delta, boolean waiting) {
        result.addProperty("action_tick", tick);
        var changes = new JsonObject();
        var totals = new JsonObject();
        for (int i = 0; i < 4; i++) {
            scores[i] += delta[i];
            changes.addProperty(Integer.toString(i), delta[i]);
            totals.addProperty(Integer.toString(i), scores[i]);
        }
        result.add("score_changes", changes);
        result.add("player_to_score", totals);
        var packet = new JsonObject();
        packet.addProperty("type", "gamestate/" + channel + "/show_result");
        packet.add("show_result_info", result);
        if (waiting) packet.add("settlement_sync", readyState(false));
        client.onGame(packet);
    }

    private JsonObject readyState(boolean botsReady) {
        var state = new JsonObject();
        state.addProperty("gamestate_id", client.board.id);
        state.addProperty("phase", "waiting_ready");
        state.addProperty("result_id", "verify-settlement-ready-" + stage);
        var ready = new JsonObject();
        for (int i = 0; i < 4; i++) ready.addProperty(Integer.toString(i), botsReady && i != 0);
        state.add("player_to_ready", ready);
        return state;
    }

    private void ready(String channel) {
        var packet = new JsonObject();
        packet.addProperty("type", "gamestate/" + channel + "/ready_status");
        packet.add("settlement_sync", readyState(true));
        client.onGame(packet);
    }

    private static com.google.gson.JsonElement parse(String json) {
        return JsonParser.parseString(json);
    }
}
