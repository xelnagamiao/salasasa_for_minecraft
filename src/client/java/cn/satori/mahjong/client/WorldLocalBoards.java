package cn.satori.mahjong.client;

import cn.salasasa.platform.TableActionCatalog;
import cn.salasasa.platform.PublicTableCall;
import cn.salasasa.platform.ProjectedWall;
import cn.salasasa.platform.HongqueWire;
import cn.satori.mahjong.TableBlockEntity;
import cn.satori.mahjong.protocol.SalasasaTableLayout;
import cn.satori.mahjong.protocol.TableCenter;
import cn.satori.mahjong.protocol.TableAnnouncements;
import cn.satori.mahjong.protocol.TableLayout;
import cn.satori.mahjong.protocol.TableOrientation;
import cn.satori.mahjong.protocol.TableScene.Tile;
import cn.satori.mahjong.protocol.TileGeometry;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.*;

/**
 * Live 3D table projection cache for nearby bystanders viewing any active local match on the server:
 * - Competitive mode: concealed hands are masked as blank white tiles (face=37).
 * - Casual mode: concealed hands are shown face-up openly so friends can spectate freely.
 */
final class WorldLocalBoards {
    record Snapshot(List<Tile> tiles, TableCenter center, float rotation, String game, boolean casual,
                    int[] hover, int[] revisions, HandDragPreview[] drags,
                    Map<Integer, List<Integer>> reveals, PlayHints hints) {
        List<Tile> renderTiles() {
            long now = System.nanoTime();
            List<Tile> frame = tiles;
            for (int seat = 0; seat < drags.length; seat++) {
                var drag = drags[seat];
                if (drag.active(now)) frame = drag.apply(frame, seat, handKey(seat, drag.index), true, now);
            }
            return frame;
        }

        Tile lightRevealedHand(Tile tile, int viewer) {
            if (!tile.key().startsWith("hand-") || tile.seat() == viewer || !reveals.containsKey(tile.seat())) return tile;
            var hand = reveals.get(tile.seat());
            String suffix = tile.key().substring(tile.key().lastIndexOf('-') + 1);
            try {
                int index = suffix.equals("drawn") ? hand.size() - 1 : Integer.parseInt(suffix);
                if (index >= 0 && index < hand.size())
                    return tile.pose(tile.x(), tile.y(), tile.z(), tile.yaw(), tile.pitch(), PlayBoard.face(hand.get(index)));
            } catch (NumberFormatException ignored) {
                // Only the ordinary standing-hand tile keys carry a physical hand index.
            }
            return tile;
        }
    }

    private record Key(ResourceKey<Level> dimension, BlockPos pos) {}

    private static final Map<Key, Snapshot> TABLES = new HashMap<>();
    private record Calls(TableAnnouncements timeline, float rotation) {}
    record NearbyCall(BlockPos pos, float rotation, TableAnnouncements.Call call) {}
    private static final Map<Key, Calls> CALLS = new HashMap<>();

    private WorldLocalBoards() {}

    static void accept(ResourceKey<Level> dimension, BlockPos pos, JsonObject game) {
        if (game == null || !game.has("players_info")) return;
        var key = new Key(dimension, pos.immutable());
        var next = build(game);
        var previous = TABLES.put(key, next);
        if (previous != null && next.casual && next.game.equals(previous.game)) {
            for (int i = 0; i < next.revisions.length; i++)
                if (next.revisions[i] == previous.revisions[i]) next.drags[i] = previous.drags[i];
        }
    }

    static void clear(ResourceKey<Level> dimension, BlockPos pos) {
        var key = new Key(dimension, pos.immutable());
        TABLES.remove(key);
        CALLS.remove(key);
    }

    static void announce(ResourceKey<Level> dimension, BlockPos pos, JsonObject packet) {
        if (packet == null) return;
        int actor = PlayBoard.number(packet, "actor", -1);
        var action = TableActionCatalog.resolve(PlayBoard.text(packet, "action"));
        if (PublicTableCall.meld(actor, action) == null) return;
        var key = new Key(dimension, pos.immutable());
        float rotation = TableOrientation.sceneDegrees(0, PlayBoard.number(packet, "chair_offset", 0));
        var calls = CALLS.computeIfAbsent(key, k -> new Calls(new TableAnnouncements(), rotation));
        calls.timeline().add(new TableAnnouncements.Call(actor, action, System.nanoTime()));
        if (calls.rotation() != rotation) CALLS.put(key, new Calls(calls.timeline(), rotation));
    }

    static List<NearbyCall> activeCalls(ResourceKey<Level> dimension, long now) {
        var result = new ArrayList<NearbyCall>();
        CALLS.entrySet().removeIf(entry -> {
            var calls = entry.getValue().timeline().visible(now);
            if (entry.getKey().dimension().equals(dimension))
                for (var call : calls) result.add(new NearbyCall(entry.getKey().pos(), entry.getValue().rotation(), call));
            return calls.isEmpty();
        });
        return result;
    }

    static void hover(ResourceKey<Level> dimension, BlockPos pos, JsonObject packet) {
        var snapshot = TABLES.get(new Key(dimension, pos));
        if (snapshot == null || !snapshot.casual || !snapshot.game.equals(PlayBoard.text(packet, "gamestate_id"))) return;
        int seat = PlayBoard.number(packet, "player_index", -1);
        if (seat < 0 || seat >= snapshot.hover.length) return;
        int index = PlayBoard.number(packet, "hand_index", -1);
        if (!PlayBoard.text(packet, "type").equals("gamestate/local_drag_tile")) {
            snapshot.hover[seat] = index;
            return;
        }
        var drag = snapshot.drags[seat];
        if (index < 0) drag.clear();
        else if (PlayBoard.number(packet, "revision", -1) == snapshot.revisions[seat])
            drag.update(index, PlayBoard.number(packet, "slot", -1), snapshot.revisions[seat],
                    PlayBoard.number(packet, "offset", 0) / 100f, PlayBoard.number(packet, "depth", 0) / 100f,
                    true, System.nanoTime());
    }

    static int hint(ResourceKey<Level> dimension, BlockPos pos, Tile tile) {
        var snapshot = TABLES.get(new Key(dimension, pos));
        if (snapshot == null) return 0;
        int style = snapshot.hints.doraStyle(tile);
        if (!snapshot.casual || !tile.key().startsWith("world-hand-") || tile.face() == 37) return style;
        var drag = snapshot.drags[tile.seat()];
        int index = drag.active(System.nanoTime()) ? drag.index : snapshot.hover[tile.seat()];
        return index >= 0 && tile.key().equals(handKey(tile.seat(), index))
                ? style | PlayHints.REMOTE_HOVER : style;
    }

    private static String handKey(int seat, int index) {
        return "world-hand-" + seat + "-" + index;
    }

    static void clearAll() {
        TABLES.clear();
        CALLS.clear();
    }

    static Snapshot forTable(TableBlockEntity table) {
        if (table.getLevel() == null) return null;
        return TABLES.get(new Key(table.getLevel().dimension(), table.getBlockPos()));
    }

    private static Snapshot build(JsonObject j) {
        String rule = PlayBoard.text(j, "room_rule");
        boolean casual = PlayBoard.bool(j, "casual");
        int playersCount = PlayBoard.text(j, "sub_rule").equals("riichi/sanma") ? 3 : 4;
        var chairs = PlayBoard.ints(j, "physical_chairs");
        List<Integer> displaySeats = chairs.size() == playersCount
                ? chairs.stream().map(TableOrientation::cloudSeat).toList() : List.of();
        int round = PlayBoard.number(j, "current_round", 1);
        int dealer = rule.equals("sichuan") ? Math.clamp(PlayBoard.number(j, "dealer_index", 0), 0, 3) : 0;
        int turn = PlayBoard.number(j, "current_player_index", 0);
        int remaining = PlayBoard.number(j, "tile_count", 0);
        int honba = PlayBoard.number(j, "honba", 0);
        int sticks = PlayBoard.number(j, "riichi_sticks", 0);
        List<Integer> dora = new ArrayList<>(PlayBoard.ints(j, "dora_indicators"));
        dora.addAll(PlayBoard.ints(j, "kan_dora_indicators"));

        List<Tile> list = new ArrayList<>();
        List<TableCenter.Seat> centerSeats = new ArrayList<>(4);
        JsonObject[] players = new JsonObject[4];
        Map<Integer, List<Integer>> reveals = new HashMap<>();
        int[] hover = {-1, -1, -1, -1};
        int[] revisions = {-1, -1, -1, -1};
        var drags = new HandDragPreview[]{new HandDragPreview(), new HandDragPreview(),
                new HandDragPreview(), new HandDragPreview()};
        for (JsonElement el : j.getAsJsonArray("players_info")) {
            JsonObject p = el.getAsJsonObject();
            int idx = PlayBoard.number(p, "player_index", -1);
            if (idx >= 0 && idx < 4) players[idx] = p;
        }
        for (int seat = 0; seat < playersCount; seat++) {
            int firstTile = list.size();
            JsonObject p = players[seat];
            if (p == null) {
                centerSeats.add(new TableCenter.Seat(0, seat, seat == dealer, false, turn == seat, -1, false));
                continue;
            }
            int score = PlayBoard.number(p, "score", 0);
            boolean stick = PlayBoard.bool(p, "riichi_accepted");
            int missing = Math.clamp(PlayBoard.number(p, "dingque_suit", 0), 0, 3);
            boolean won = PlayBoard.bool(p, "is_hu");
            centerSeats.add(new TableCenter.Seat(
                    score, Math.floorMod(seat - dealer, playersCount), seat == dealer, stick, turn == seat, missing - 1, won));

            List<Integer> hand = PlayBoard.ints(p, "hand_tiles");
            if (PlayBoard.bool(p, "hand_revealed")) reveals.put(seat, List.copyOf(hand));
            if (casual) hover[seat] = PlayBoard.number(p, "hovered_index", -1);
            boolean draw = PlayBoard.bool(p, "has_draw_slot")
                    || (hand.size() == 14 && hand.size() % 3 == 2 && !p.has("has_draw_slot"));
            draw = draw && (!(rule.equals("guobiao") || rule.equals("qingque")) || hand.size() % 3 == 2);
            var layout = HongqueWire.object(p, "local_hand_layout");
            List<Integer> order = List.of();
            if (layout != null) {
                revisions[seat] = PlayBoard.number(layout, "revision", -1);
                order = PlayBoard.ints(layout, "order");
            }
            if (order.isEmpty()) {
                var sorted = new ArrayList<Integer>(hand.size());
                for (int i = 0; i < hand.size(); i++) sorted.add(i);
                if (casual) sorted.subList(0, Math.max(0, hand.size() - (draw ? 1 : 0)))
                        .sort(Comparator.comparingInt(i -> PlayBoard.normal(hand.get(i))));
                order = sorted;
            }
            int position = 0;
            for (int i : order) {
                int code = hand.get(i);
                int face = code > 0 ? PlayBoard.face(code) : 37; // 37 = blank white tile for competitive masking
                boolean drawn = draw && i == hand.size() - 1 && position == hand.size() - 1;
                // Stand hand tiles upright in both casual (faces visible) and competitive (blank white tiles) modes.
                list.add(TableLayout.handTile(
                        handKey(seat, i),
                        seat,
                        face,
                        position++,
                        1,
                        drawn,
                        PlayBoard.bool(p, "settlement_revealed")));
            }
            List<Integer> river = PlayBoard.ints(p, "discard_tiles");
            List<Boolean> sideways = new ArrayList<>();
            if (p.has("discard_riichi_flags")) {
                for (JsonElement e : p.getAsJsonArray("discard_riichi_flags")) sideways.add(e.getAsBoolean());
            }
            while (sideways.size() < river.size()) sideways.add(false);
            float pitch = (TileGeometry.WIDTH + TileGeometry.GAP) * TileGeometry.RIVER_SCALE;
            for (int i = 0; i < river.size(); i++) {
                list.add(TableLayout.tile(
                        "river-" + seat + "-" + i,
                        seat,
                        PlayBoard.face(river.get(i)),
                        (i % 6 - 2.5f) * pitch,
                        TileGeometry.CENTER_HALF + .11f + Math.min(i / 6, 4) * .13f,
                        false,
                        sideways.get(i)));
            }
            List<List<Integer>> melds = new ArrayList<>();
            if (p.has("combination_mask")) {
                for (JsonElement m : p.getAsJsonArray("combination_mask")) {
                    List<Integer> mask = new ArrayList<>();
                    for (JsonElement e : m.getAsJsonArray()) mask.add(e.getAsInt());
                    melds.add(mask);
                }
            }
            SalasasaTableLayout.melds(list, seat, melds, PlayBoard::face, casual, rule.equals("hongque"));
            List<Integer> flowers = PlayBoard.ints(p, "huapai_list");
            for (int i = 0; i < flowers.size(); i++) {
                list.add(SalasasaTableLayout.flower(seat, i, PlayBoard.face(flowers.get(i))));
            }
            if (rule.equals("sichuan") && p.has("blood_hu_tile"))
                list.add(SalasasaTableLayout.sichuanWinTile(seat, flowers.size(),
                        PlayBoard.face(PlayBoard.number(p, "blood_hu_tile", 0)), PlayBoard.bool(p, "blood_hu_zimo")));
            if (stick && rule.equals("riichi")) {
                list.add(TableLayout.riichiStick("world-stick-" + seat, seat));
            }
            if (!displaySeats.isEmpty())
                for (int i = firstTile; i < list.size(); i++)
                    list.set(i, TableLayout.rotateSeat(list.get(i), displaySeats.get(seat)));
        }
        // Live wall representation for bystanders matching PlayBoard/ProjectedWall (dead wall slots 0..13 at tail).
        var wuhan = cn.salasasa.platform.RegionalGamePackets.info(j, "wuhan");
        int reserve = wuhan == null ? ProjectedWall.reservedTiles(rule) : PlayBoard.number(wuhan, "wall_reserve", 10);
        int wallCount = Math.clamp(remaining + reserve, 0, 136);
        int completedKans = 0;
        for (JsonObject p : players) {
            if (p == null) continue;
            if (!rule.equals("sichuan")) completedKans += PlayBoard.ints(p, "huapai_list").size();
            if (p.has("combination_mask")) {
                for (JsonElement m : p.getAsJsonArray("combination_mask"))
                    if (m.getAsJsonArray().size() == 8) completedKans++;
            }
        }
        var projected = new ProjectedWall();
        var replacementRule = ProjectedWall.Replacement.forRule(rule, j.getAsJsonArray("players_info").size());
        projected.restore(replacementRule, wallCount, PlayBoard.number(j, "replacement_draws", completedKans));
        for (int i : projected.frame(wallCount).remaining) {
            Tile t = TableLayout.wall(i, 0);
            int indicator = (i - 4) / 2;
            if (rule.equals("riichi") && i >= 4 && i % 2 == 0 && indicator < dora.size()) {
                t = t.pose(t.x(), t.y(), t.z(), t.yaw(), -90, PlayBoard.face(dora.get(indicator)));
            }
            list.add(t);
        }
        TableCenter center = new TableCenter(
                0,
                rule.equals("GB") ? "guobiao" : PlayBoard.text(j, "sub_rule")
                        .equals(cn.salasasa.platform.RuleCatalog.NANCHANG_STANDARD)
                        ? cn.salasasa.platform.RuleCatalog.NANCHANG_STANDARD : rule,
                "",
                round,
                Math.floorMod(Math.max(0, round - 1) / playersCount, 4),
                Math.max(0, round - 1) % playersCount + 1,
                remaining,
                honba,
                sticks,
                List.copyOf(centerSeats), displaySeats);
        var hints = new PlayHints();
        hints.snapshot(j);
        hints.indicators(dora, j.getAsJsonArray("players_info").size() == 3);
        hints.regionalFaces(cn.salasasa.platform.RegionalGamePackets.jokerFaces(rule,
                cn.salasasa.platform.RegionalGamePackets.info(j, rule)));
        return new Snapshot(List.copyOf(list), PlayBoard.bool(j, "hand_only") ? null : center,
                TableOrientation.sceneDegrees(0, PlayBoard.number(j, "chair_offset", 0)),
                PlayBoard.text(j, "gamestate_id"), casual, hover, revisions, drags, Map.copyOf(reveals), hints);
    }
}
