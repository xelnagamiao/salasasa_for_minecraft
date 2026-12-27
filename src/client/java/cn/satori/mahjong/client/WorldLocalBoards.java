package cn.satori.mahjong.client;

import cn.salasasa.platform.TableActionCatalog;
import cn.salasasa.platform.PublicTableCall;
import cn.salasasa.platform.ProjectedWall;
import cn.salasasa.platform.HongqueWire;
import cn.satori.mahjong.TableBlockEntity;
import cn.satori.mahjong.protocol.SalasasaTableLayout;
import cn.satori.mahjong.protocol.TableCenter;
import cn.satori.mahjong.protocol.ObserverHand;
import cn.satori.mahjong.protocol.Rinshan;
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
 * - Competitive mode: concealed hands are masked as question marks (face=37).
 * - Casual mode: concealed hands are shown face-up openly so friends can spectate freely.
 */
final class WorldLocalBoards {
    record Motion(float fx, float fy, float fz, float fyaw, float fpitch, float lift, long started, long duration) {}

    record Snapshot(List<Tile> tiles, TableCenter center, float rotation, String game, boolean casual,
                    int serial, Map<String, Integer> copyIds, Set<String> drawn, long openingAt,
                    int[] hover, int[] revisions, HandDragPreview[] drags,
                    Map<Integer, List<Integer>> reveals, PlayHints hints, Map<String, Motion> motions) {
        List<Tile> renderTiles() {
            return renderTiles(System.nanoTime(), null);
        }

        private List<Tile> renderTiles(long now, int[] continuingDrag) {
            List<Tile> frame = tiles;
            if (!motions.isEmpty()) {
                List<Tile> animated = new ArrayList<>(tiles.size());
                boolean anyActive = false;
                for (Tile t : tiles) {
                    Motion m = motions.get(t.key());
                    if (m != null) {
                        long elapsed = now - m.started();
                        if (elapsed < m.duration()) {
                            anyActive = true;
                            float p = Math.clamp(elapsed / (float) m.duration(), 0f, 1f);
                            boolean insert = m.duration() == INSERT_NS;
                            float e = insert ? smooth((p - .14f) / .64f) : smooth(p);
                            float arc = insert ? m.lift() * smooth(p / .24f) * (1 - smooth((p - .72f) / .28f))
                                    : 4f * p * (1f - p) * m.lift();
                            float x = m.fx() + (t.x() - m.fx()) * e;
                            float y = m.fy() + (t.y() - m.fy()) * e + arc;
                            float z = m.fz() + (t.z() - m.fz()) * e;
                            float yaw = lerpAngle(m.fyaw(), t.yaw(), e);
                            float pitch = m.fpitch() + (t.pitch() - m.fpitch()) * e;
                            animated.add(t.pose(x, y, z, yaw, pitch, t.face()));
                            continue;
                        }
                    }
                    animated.add(t);
                }
                if (anyActive) frame = animated;
            }
            if (openingAt != 0 && now < openingAt + Rinshan.CONTACT_NS) {
                float progress = ((now - openingAt) / 1_000_000_000f - Rinshan.START) / Rinshan.DURATION;
                var opening = new ArrayList<>(frame);
                for (int i = 0; i < opening.size(); i++) {
                    Tile tile = opening.get(i);
                    if (tile.key().equals("wall-0") || tile.key().equals("wall-4"))
                        opening.set(i, Rinshan.opening(tile, 0, progress));
                }
                frame = opening;
            }
            for (int seat = 0; seat < drags.length; seat++) {
                // A live drag will be applied once on top of the next snapshot.
                if (continuingDrag != null && continuingDrag[seat] == revisions[seat]) continue;
                var drag = drags[seat];
                if (drag.active(now)) frame = drag.apply(frame, seat, handKey(seat, drag.index), true, now);
            }
            return frame;
        }

        private static float smooth(float value) {
            float t = Math.clamp(value, 0f, 1f);
            return t * t * (3 - 2 * t);
        }

        private static float lerpAngle(float a, float b, float t) {
            float diff = ((b - a + 540f) % 360f) - 180f;
            return a + diff * t;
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

    private static final long INSERT_NS = 480_000_000L;
    private record Key(ResourceKey<Level> dimension, BlockPos pos) {}

    record Ghost(int chair, String name, long started, boolean discard, int river, int count) {}
    private static final Map<Key, List<Ghost>> GHOSTS = new HashMap<>();
    static List<Ghost> ghosts(TableBlockEntity table) {
        return GHOSTS.getOrDefault(new Key(table.getLevel().dimension(), table.getBlockPos()), List.of());
    }

    static void roster(ResourceKey<Level> dimension, BlockPos pos, JsonObject packet) {
        var key = new Key(dimension, pos.immutable());
        var old = GHOSTS.getOrDefault(key, List.of());
        var players = new ArrayList<Ghost>();
        for (var value : packet.getAsJsonArray("ghosts")) {
            var row = value.getAsJsonObject();
            int chair = PlayBoard.number(row, "chair", -1);
            if (chair < 0 || chair > 3) continue;
            String name = PlayBoard.text(row, "name");
            int river = PlayBoard.number(row, "river", 0);
            int count = PlayBoard.number(row, "count", 0);
            Ghost prior = old.stream().filter(g -> g.chair == chair && g.name.equals(name)).findFirst().orElse(null);
            boolean cut = prior != null && river > prior.river;
            boolean draw = prior != null && count == prior.count + 1;
            players.add(new Ghost(chair, name, cut || draw ? System.nanoTime() : prior == null ? 0 : prior.started,
                    cut || !draw && prior != null && prior.discard, river, count));
        }
        if (players.isEmpty()) GHOSTS.remove(key);
        else GHOSTS.put(key, List.copyOf(players));
    }

    private static final Map<Key, Snapshot> TABLES = new HashMap<>();
    private record Calls(TableAnnouncements timeline, float rotation) {}
    record NearbyCall(BlockPos pos, float rotation, TableAnnouncements.Call call) {}
    private static final Map<Key, Calls> CALLS = new HashMap<>();

    private WorldLocalBoards() {}

    static void accept(ResourceKey<Level> dimension, BlockPos pos, JsonObject game) {
        if (game == null || !game.has("players_info")) return;
        var key = new Key(dimension, pos.immutable());
        var previous = TABLES.get(key);
        int serial = PlayBoard.number(game, "hand_serial", PlayBoard.number(game, "current_round", 0));
        if (previous != null && (previous.serial != serial || !previous.game.equals(PlayBoard.text(game, "gamestate_id"))
                || previous.casual != PlayBoard.bool(game, "casual"))) previous = null;
        var next = build(game, previous, serial);
        TABLES.put(key, next);
        if (previous != null && next.casual && next.game.equals(previous.game)) {
            for (int i = 0; i < next.revisions.length; i++)
                if (next.revisions[i] == previous.revisions[i]) next.drags[i] = previous.drags[i];
        }
    }

    static void clear(ResourceKey<Level> dimension, BlockPos pos) {
        var key = new Key(dimension, pos.immutable());
        TABLES.remove(key);
        GHOSTS.remove(key);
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
        GHOSTS.clear();
        CALLS.clear();
    }

    static List<TableAnnouncements.Call> activeCallsForTable(TableBlockEntity table, long now) {
        if (table.getLevel() == null) return List.of();
        var calls = CALLS.get(new Key(table.getLevel().dimension(), table.getBlockPos()));
        return calls == null ? List.of() : calls.timeline().visible(now);
    }

    static Snapshot forTable(TableBlockEntity table) {
        if (table.getLevel() == null) return null;
        return TABLES.get(new Key(table.getLevel().dimension(), table.getBlockPos()));
    }

    private static Snapshot build(JsonObject j, Snapshot previous, int serial) {
        var copyIds = new HashMap<String, Integer>();
        var drawnKeys = new HashSet<String>();
        String rule = PlayBoard.text(j, "room_rule");
        boolean casual = PlayBoard.bool(j, "casual");
        int playersCount = PlayBoard.bool(j, "public_board") ? j.getAsJsonArray("players_info").size()
                : PlayBoard.text(j, "sub_rule").equals("riichi/sanma") ? 3 : 4;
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
            if (order.size() != hand.size() || new HashSet<>(order).size() != order.size()
                    || order.stream().anyMatch(index -> index < 0 || index >= hand.size())) {
                var sorted = new ArrayList<Integer>(hand.size());
                for (int i = 0; i < hand.size(); i++) sorted.add(i);
                if (casual) sorted.subList(0, Math.max(0, hand.size() - (draw ? 1 : 0)))
                        .sort(Comparator.comparingInt(i -> PlayBoard.normal(hand.get(i))));
                order = sorted;
            }
            var ids = casual && layout != null ? PlayBoard.ints(layout, "copy_ids") : List.<Integer>of();
            if (ids.size() == hand.size() && new HashSet<>(ids).size() == ids.size())
                for (int i = 0; i < ids.size(); i++) copyIds.put(handKey(seat, i), ids.get(i));
            int position = 0;
            for (int i : order) {
                int code = hand.get(i);
                int face = code > 0 ? PlayBoard.face(code) : 37; // 37 = question mark for competitive masking
                boolean drawn = draw && i == hand.size() - 1 && position == hand.size() - 1;
                if (drawn) drawnKeys.add(handKey(seat, i));
                // Stand hand tiles upright in both casual (faces visible) and competitive (question marks) modes.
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
            for (int i = 0; i < river.size(); i++) {
                list.add(TableLayout.tile(
                        "river-" + seat + "-" + i,
                        seat,
                        PlayBoard.face(river.get(i)),
                        SalasasaTableLayout.riverAlong(sideways, i),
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
        // Independently matched players share physical furniture only. They have no common wall or center.
        if (PlayBoard.bool(j, "hand_only")) {
            var motions = computeMotions(previous, list, copyIds, revisions, drawnKeys, false, System.nanoTime());
            return new Snapshot(List.copyOf(list), null, TableOrientation.sceneDegrees(0, PlayBoard.number(j, "chair_offset", 0)),
                    PlayBoard.text(j, "gamestate_id"), casual, serial, Map.copyOf(copyIds), Set.copyOf(drawnKeys), 0,
                    hover, revisions, drags, Map.copyOf(reveals), new PlayHints(), motions);
        }
        // Live wall representation for bystanders matching PlayBoard/ProjectedWall (dead wall slots 0..13 at tail).
        var wuhan = cn.salasasa.platform.RegionalGamePackets.info(j, "wuhan");
        int reserve = wuhan == null ? ProjectedWall.reservedTiles(rule) : PlayBoard.number(wuhan, "wall_reserve", 10);
        int wallCount = Math.clamp(PlayBoard.number(j, "wall_count", remaining + reserve), 0, 136);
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
        var wall = projected.frame(wallCount);
        for (int i : wall.remaining) {
            Tile t = wall.tile(i);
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
        String gameId = PlayBoard.text(j, "gamestate_id");
        long now = System.nanoTime();
        long openingAt = wall.rinshanSlot < 0 ? 0
                : previous != null ? previous.openingAt : PlayBoard.bool(j, "opening_deal") ? now : 0;
        boolean tookRinshan = rule.equals("riichi") && wall.rinshanSlot < 0;
        Map<String, Motion> motions = computeMotions(previous, list, copyIds, revisions, drawnKeys, tookRinshan, now);
        return new Snapshot(List.copyOf(list), center,
                TableOrientation.sceneDegrees(0, PlayBoard.number(j, "chair_offset", 0)),
                gameId, casual, serial, Map.copyOf(copyIds), Set.copyOf(drawnKeys), openingAt,
                hover, revisions, drags, Map.copyOf(reveals), hints, motions);
    }

    /** Computes smooth 3D draw, discard, meld (Chi/Pon/Kan), and hand-reflow animations between snapshots. */
    private static Map<String, Motion> computeMotions(Snapshot previous, List<Tile> nextTiles,
            Map<String, Integer> copyIds, int[] revisions, Set<String> drawnKeys, boolean tookRinshan, long now) {
        if (previous == null) return Map.of();
        List<Tile> prevFrame = previous.renderTiles(now, revisions);
        var sources = ObserverHand.sources(prevFrame, previous.copyIds, nextTiles, copyIds);
        var survivors = new HashSet<>(sources.values());
        var outgoing = prevFrame.stream().filter(t -> ObserverHand.isHand(t) && !survivors.contains(t)).toList();
        var targets = new HashMap<String, Tile>();
        for (var t : previous.tiles) targets.put(t.key(), t);
        Map<String, Tile> prevByKey = new HashMap<>(prevFrame.size() * 2);
        float[] hx = new float[4], hy = new float[4], hz = new float[4];
        int[] hc = new int[4];
        for (Tile pt : prevFrame) {
            prevByKey.put(pt.key(), pt);
            if (pt.key().startsWith("world-hand-") && pt.seat() >= 0 && pt.seat() < 4) {
                hx[pt.seat()] += pt.x();
                hy[pt.seat()] += pt.y();
                hz[pt.seat()] += pt.z();
                hc[pt.seat()]++;
            }
        }
        for (int s = 0; s < 4; s++) {
            if (hc[s] > 0) {
                hx[s] /= hc[s];
                hy[s] /= hc[s];
                hz[s] /= hc[s];
            } else {
                hy[s] = 1.05f;
            }
        }

        Map<String, Motion> motions = new HashMap<>();
        for (Tile nt : nextTiles) {
            String k = nt.key();
            if (k.startsWith("wall-")) continue;
            boolean hand = ObserverHand.isHand(nt);
            Tile pt = hand && previous.casual ? sources.get(k) : prevByKey.get(k);
            if (pt != null) {
                // A new event on another seat must not restart a slide already in flight.
                var running = previous.motions.get(pt.key());
                Tile oldTarget = targets.get(pt.key());
                if (running != null && now - running.started() < running.duration()
                        && oldTarget.face() == nt.face() && oldTarget.x() == nt.x() && oldTarget.y() == nt.y()
                        && oldTarget.z() == nt.z() && oldTarget.pitch() == nt.pitch() && oldTarget.yaw() == nt.yaw()) {
                    motions.put(k, running);
                    continue;
                }
                float distSq = (nt.x() - pt.x()) * (nt.x() - pt.x())
                        + (nt.y() - pt.y()) * (nt.y() - pt.y())
                        + (nt.z() - pt.z()) * (nt.z() - pt.z());
                if (distSq > 0.0001f || Math.abs(nt.yaw() - pt.yaw()) > 1f || Math.abs(nt.pitch() - pt.pitch()) > 1f) {
                    boolean insert = hand && previous.drawn.contains(pt.key()) && !drawnKeys.contains(k)
                            && pt.face() != 37 && Math.hypot(nt.x() - pt.x(), nt.z() - pt.z())
                                    > TileGeometry.HAND_PITCH + TileGeometry.WIDTH * .5f;
                    motions.put(k, new Motion(pt.x(), pt.y(), pt.z(), pt.yaw(), pt.pitch(),
                            insert ? TileGeometry.HEIGHT * 1.05f : hand ? 0 : .015f,
                            now, insert ? INSERT_NS : hand ? 260_000_000L : 190_000_000L));
                }
            } else {
                int s = Math.clamp(nt.seat(), 0, 3);
                if (k.startsWith("river-")) {
                    Tile cut = previous.casual ? outgoing.stream()
                            .filter(t -> t.seat() == s && t.face() == nt.face()).findFirst().orElse(null) : null;
                    motions.put(k, cut == null
                            ? new Motion(hx[s], hy[s] + .06f, hz[s], nt.yaw(), 0, .11f, now, 260_000_000L)
                            : new Motion(cut.x(), cut.y(), cut.z(), cut.yaw(), cut.pitch(), .11f, now, 260_000_000L));
                } else if (hand) {
                    if (tookRinshan && drawnKeys.contains(k) && prevByKey.containsKey("wall-0")) {
                        Tile origin = prevByKey.get("wall-0");
                        motions.put(k, new Motion(origin.x(), origin.y(), origin.z(), origin.yaw(),
                                origin.pitch(), .1f, now, 220_000_000L));
                        tookRinshan = false;
                        continue;
                    }
                    // Draw drop-in from above/inward into hand slot
                    motions.put(k, new Motion(nt.x() * 0.86f, nt.y() + 0.14f, nt.z() * 0.86f, nt.yaw(), nt.pitch(),
                            0.03f, now, 220_000_000L));
                } else {
                    // Chi / Pon / Kan meld, flower, or riichi stick formation glide
                    motions.put(k, new Motion(hx[s], hy[s] + 0.05f, hz[s], nt.yaw(), nt.pitch(),
                            0.10f, now, 280_000_000L));
                }
            }
        }
        return motions.isEmpty() ? Map.of() : motions;
    }
}
