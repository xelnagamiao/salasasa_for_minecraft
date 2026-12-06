package cn.satori.mahjong.protocol;

import cn.satori.mahjong.protocol.TableScene.Tile;

import com.google.gson.*;

import java.util.*;

/** Allocate outgoing tiles before survivors, so a single physical tile never moves twice. */
final class TileOrigins {
    final Map<String, Tile> origins = new HashMap<>();
    final Set<String> used = new HashSet<>();
    private final List<Tile> before;
    private final boolean projected;
    private final Set<String> afterKeys = new HashSet<>();

    TileOrigins(List<Tile> before, List<Tile> after, JsonArray events, TableWall wall) {
        this.before = before;
        projected = wall != null && wall.counted;
        after.forEach(t -> afterKeys.add(t.key()));
        Set<String> oldKeys = new HashSet<>();
        before.forEach(t -> oldKeys.add(t.key()));
        // Reserve every discard / consumed tile before assigning the sorted surviving hand.
        // Reserve the exposed faces before choosing the two face-down kan tiles.
        // Otherwise an anonymous outer tile could consume the red five's origin.
        for (Tile tile :
                after.stream()
                        .sorted(
                                Comparator.comparingInt(
                                        t -> t.key().startsWith("meld-") && t.face() == 37 ? 1 : 0))
                        .toList()) {
            if (oldKeys.contains(tile.key())) continue;
            if (tile.key().startsWith("sichuan-win-")) {
                var win = event(events, tile.seat(), Set.of("sichuan_hu"));
                if (win != null) put(tile, sichuanWinOrigin(tile, win));
            } else if (tile.key().startsWith("river-")) {
                JsonObject event = event(events, tile.seat(), Set.of("dahai"));
                if (event != null) put(tile, discarded(tile, event));
            } else if (tile.key().startsWith("flower-")) {
                var win = event(events, tile.seat(), Set.of("sichuan_flow_hu"));
                if (win != null) put(tile, sichuanWinOrigin(tile, win));
                JsonObject event = event(events, tile.seat(), Set.of("buhua"));
                if (event != null) {
                    Tile drawn = null;
                    if (event.has("from_drawn") && event.get("from_drawn").getAsBoolean())
                        drawn = before.stream().filter(t -> t.key().equals("hand-" + tile.seat() + "-drawn")
                                && !used.contains(t.key())).findFirst().orElse(null);
                    put(tile, drawn != null ? drawn : matchingHand(tile));
                }
            } else if (tile.key().startsWith("meld-")) {
                JsonObject event =
                        event(
                                events,
                                tile.seat(),
                                Set.of("chi", "pon", "daiminkan", "ankan", "kakan"));
                if (event == null) continue;
                boolean claimed = tile.sideways() || event.has("vertical_claim_face")
                        && event.get("vertical_claim_face").getAsInt() == tile.face();
                if (claimed && !event.get("type").getAsString().equals("kakan")) {
                    int seat = event.get("target").getAsInt();
                    put(
                            tile,
                            before.stream()
                                    .filter(
                                            t ->
                                                    t.key().startsWith("river-" + seat + "-")
                                                            && !afterKeys.contains(t.key())
                                                            && !used.contains(t.key())
                                                            && t.face() == tile.face())
                                    .reduce((a, b) -> b)
                                    .orElse(null));
                } else if (tile.faceDownMeld() && event.get("type").getAsString().equals("ankan")) {
                    put(tile, matchingHand(tile, tile.concealedMeldFace()));
                } else if (tile.face() == 37 && event.get("type").getAsString().equals("ankan")) {
                    String group = tile.key().substring(0, tile.key().lastIndexOf('-') + 1);
                    var showing =
                            after.stream()
                                    .filter(
                                            t ->
                                                    t.key().startsWith(group)
                                                            && t.face() >= 0
                                                            && t.face() < 34)
                                    .findFirst();
                    // GB masks may conceal all four identities, including both middle tiles.
                    int normal = projected && showing.isEmpty() ? 37 : showing.orElseThrow().face();
                    put(tile, matchingHand(tile, normal));
                } else put(tile, matchingHand(tile));
            }
        }
        for (Tile tile : after) {
            if (!tile.key().startsWith("hand-")) continue;
            JsonObject discard = event(events, tile.seat(), Set.of("dahai"));
            if (discard != null && discard.has("merged_draw_key")
                    && tile.key().equals(discard.get("merged_draw_key").getAsString()))
                put(tile, before.stream()
                        .filter(t -> t.key().equals("hand-" + tile.seat() + "-drawn") && !used.contains(t.key()))
                        .findFirst().orElse(null));
            JsonObject win = event(events, tile.seat(), Set.of("hora", "hu"));
            if (win != null && win.has("hand_key") && tile.key().equals(win.get("hand_key").getAsString()))
                put(tile, claimedRiver(tile, win.get("target").getAsInt()));
            JsonObject draw = wall == null ? null : event(events, tile.seat(), Set.of("tsumo"));
            if (draw != null && draw.has("hand_key") && tile.key().equals(draw.get("hand_key").getAsString()))
                put(tile, wallOrigin(wall, tile.seat()));
        }
        for (Tile tile : after) {
            if (!tile.key().startsWith("hand-")) continue;
            if (origins.containsKey(tile.key())) continue;
            Tile same =
                    before.stream()
                            .filter(
                                    t ->
                                            t.key().equals(tile.key())
                                                    && t.face() == tile.face()
                                                    && !used.contains(t.key()))
                            .findFirst()
                            .orElse(null);
            Tile origin = same != null ? same : matchingHand(tile);
            if (tile.key().endsWith("-drawn") && same == null) origin = null;
            // A projected draw can have the same masked face and key as the previous draw.
            // Only the new drawn hand tile may claim the disappearing wall slot.
            boolean useWall = projected ? tile.key().endsWith("-drawn") : origin == null;
            JsonObject draw = event(events, tile.seat(), Set.of("tsumo"));
            if (useWall && wall != null && draw != null && !draw.has("hand_key")) {
                String key = "wall-" + wall.drawnSlot(tile.seat());
                origin =
                        before.stream()
                                .filter(t -> t.key().equals(key) && !used.contains(t.key()))
                                .findFirst()
                                .orElse(null);
                if(origin == null && !wall.counted)
                    throw new IllegalArgumentException("missing_draw_origin:" + key);
            }
            if (origin == null) {
                JsonObject winEv = event(events, tile.seat(), Set.of("hora", "hu"));
                if (winEv != null && !winEv.has("hand_key") && winEv.has("target")) {
                    int fromSeat = winEv.get("target").getAsInt();
                    if (fromSeat >= 0 && fromSeat != tile.seat()) {
                        origin = claimedRiver(tile, fromSeat);
                    }
                }
            }
            put(tile, origin);
        }
    }

    private Tile sichuanWinOrigin(Tile tile, JsonObject event) {
        if (event.has("hand_key")) {
            String key = event.get("hand_key").getAsString();
            return before.stream().filter(t -> t.key().equals(key)).findFirst().orElse(null);
        }
        int source = event.get("target").getAsInt();
        if (source < 0 || source == tile.seat()) return null;
        if (event.has("robbed") && event.get("robbed").getAsBoolean())
            return before.stream().filter(t -> t.seat() == source && t.key().startsWith("hand-")
                            && !afterKeys.contains(t.key()) && (t.face() == tile.face() || t.face() == 37))
                    .reduce((a, b) -> b).orElse(null);
        return before.stream().filter(t -> t.seat() == source && t.key().startsWith("river-")
                        && t.face() == tile.face()).reduce((a, b) -> b).orElse(null);
    }

    private Tile claimedRiver(Tile tile, int fromSeat) {
        return before.stream().filter(t -> t.key().startsWith("river-" + fromSeat + "-")
                && !afterKeys.contains(t.key()) && !used.contains(t.key()) && t.face() == tile.face())
                .reduce((a, b) -> b).orElse(null);
    }

    private Tile wallOrigin(TableWall wall, int seat) {
        String key = "wall-" + wall.drawnSlot(seat);
        return before.stream().filter(t -> t.key().equals(key) && !used.contains(t.key()))
                .findFirst().orElse(null);
    }

    private void put(Tile tile, Tile origin) {
        if (origin == null) return;
        origins.put(tile.key(), origin);
        used.add(origin.key());
    }

    private Tile matchingHand(Tile tile) {
        return matchingHand(tile, tile.face());
    }

    private Tile matchingHand(Tile tile, int face) {
        return before.stream()
                .filter(
                        t ->
                                t.key().startsWith("hand-")
                                        && t.seat() == tile.seat()
                                        && !used.contains(t.key())
                                        && (t.face() == face || t.face() == 37))
                .findFirst()
                .orElse(null);
    }

    private Tile discarded(Tile tile, JsonObject event) {
        if (projected && event.has("hand_key")) {
            String key = event.get("hand_key").getAsString();
            for (Tile source : before)
                if (source.seat() == tile.seat() && (source.face() == tile.face() || source.face() == 37)
                        && source.key().equals(key) && !used.contains(key)) return source;
        }
        boolean tsumogiri = event.has("tsumogiri") && event.get("tsumogiri").getAsBoolean();
        if (tsumogiri) {
            var drawn = before.stream()
                    .filter(t -> t.key().equals("hand-" + tile.seat() + "-drawn"))
                    .findFirst();
            return projected ? drawn.orElse(null) : drawn.orElseThrow(
                    () -> new IllegalArgumentException("missing_drawn_discard_origin"));
        }
        List<Tile> hand =
                before.stream()
                        .filter(
                                t ->
                                        t.key().startsWith("hand-")
                                                && t.seat() == tile.seat()
                                                && !t.key().endsWith("-drawn")
                                                && !used.contains(t.key()))
                        .sorted(
                                Comparator.comparingInt((Tile t) -> CloudView.handOrder(t.face()))
                                        .thenComparingInt(
                                                t ->
                                                        Integer.parseInt(
                                                                t.key()
                                                                        .substring(
                                                                                t.key()
                                                                                                .lastIndexOf(
                                                                                                        '-')
                                                                                        + 1))))
                        .toList();
        if (hand.isEmpty()) return null;
        if (event.has("hand_index")) {
            int index = event.get("hand_index").getAsInt();
            if (index < 0 || index >= hand.size())
                throw new IllegalArgumentException("invalid_discard_hand_index");
            var selected = hand.get(index);
            if (selected.face() != 37 && selected.face() != tile.face())
                throw new IllegalArgumentException("discard_source_face_mismatch");
            return selected;
        }
        if (hand.stream().allMatch(t -> t.face() == 37)) {
            // Public river identity seeds the visual choice; never a hidden tile or real hand
            // order.
            int seed = tile.key().hashCode();
            seed ^= seed >>> 16;
            seed *= 0x45d9f3b;
            seed ^= seed >>> 16;
            return hand.get(Math.floorMod(seed, hand.size()));
        }
        return hand.stream().filter(t -> t.face() == tile.face()).findFirst().orElse(null);
    }

    private static JsonObject event(JsonArray events, int actor, Set<String> types) {
        for (JsonElement raw : events) {
            JsonObject e = raw.getAsJsonObject();
            if (e.has("actor")
                    && e.get("actor").getAsInt() == actor
                    && types.contains(e.get("type").getAsString())) return e;
        }
        return null;
    }
}
