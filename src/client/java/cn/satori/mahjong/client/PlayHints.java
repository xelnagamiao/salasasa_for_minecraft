package cn.satori.mahjong.client;

import cn.satori.mahjong.protocol.TableScene.Tile;
import cn.satori.mahjong.protocol.SalasasaTableLayout;
import cn.salasasa.local.riichi.Riichi;

import com.google.gson.*;

import java.util.*;

/** Optional material hints use only tile faces in this client's authorized projection. */
final class PlayHints {
    static final int NONE = 0, GRAY = 1, DORA = 2, POINTER = 4, MATCH = 8, RED = 16, DIM = 32, REMOTE_HOVER = 64;
    private final Set<String> drawnDiscards = new HashSet<>();
    private final Set<Integer> doraFaces = new HashSet<>();
    private final Set<Integer> regionalFaces = new HashSet<>();
    private final Set<String> tenhouBright = new HashSet<>();
    private final Set<String> tenhouRed = new HashSet<>();
    private final String[] remoteHovers = new String[4];
    private boolean tenhouActive;
    private int tenhouSeat = -1;
    private boolean pointerEnabled, doraEnabled, grayEnabled, red;
    private String hoveredTile;
    private int hoveredFace = -1;

    void snapshot(JsonObject game) {
        drawnDiscards.clear();
        pointerEnabled = flag(game, "pointer_tips", true);
        doraEnabled =
                flag(game, "dora_tips", true)
                        && "riichi".equals(SalasasaClient.str(game, "room_rule", ""));
        regionalFaces.clear();
        grayEnabled = flag(game, "show_moqie_hint", false) && !flag(game, "hide_moqie", false);
        red = flag(game, "red_dora", true);
        Arrays.fill(remoteHovers, null);
        hovering(null, -1);
        if (!grayEnabled) return;
        for (var entry : game.getAsJsonArray("players_info")) {
            var p = entry.getAsJsonObject();
            int seat = p.get("player_index").getAsInt();
            if (p.has("discard_moqie_flags") && p.get("discard_moqie_flags").isJsonArray()) {
                int index = 0;
                for (var value : p.getAsJsonArray("discard_moqie_flags"))
                    discard(seat, index++, value.getAsBoolean());
            }
            if (!p.has("combination_moqie_flags") || !p.get("combination_moqie_flags").isJsonArray()
                    || !p.has("combination_mask") || !p.get("combination_mask").isJsonArray()) continue;
            var flags = p.getAsJsonArray("combination_moqie_flags");
            var masks = p.getAsJsonArray("combination_mask");
            for (int group = 0; group < Math.min(flags.size(), masks.size()); group++) {
                if (!flags.get(group).getAsBoolean()) continue;
                markClaim(seat, group, PlayBoard.intsOf(masks.get(group).getAsJsonArray()));
            }
        }
    }

    private static boolean flag(JsonObject o, String key, boolean fallback) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsBoolean() : fallback;
    }

    void indicators(List<Integer> physical, boolean sanma) {
        doraFaces.clear();
        if (!doraEnabled) return;
        for (int tile : physical) {
            tile = PlayBoard.normal(tile);
            if (tile < 11 || tile > 47 || tile % 10 == 0) continue;
            int next = Riichi.doraFromIndicator(tile, sanma);
            if (next >= 11 && next <= 47) doraFaces.add(PlayBoard.face(next));
        }
    }

    int doraStyle(Tile tile) {
        int face = tile.face();
        if (face < 0 || face > 36 || tile.faceDownMeld() && tile.canPeek()) return NONE;
        if (regionalFaces.contains(normalizedFace(face))) return DORA;
        return doraEnabled && (doraFaces.contains(normalizedFace(face)) || red && face >= 34) ? DORA : NONE;
    }

    void regionalFaces(List<Integer> faces) {
        regionalFaces.clear();
        faces.stream().map(PlayBoard::face).forEach(regionalFaces::add);
    }

    void discard(int seat, int index, boolean drawn) {
        if (!grayEnabled) return;
        String key = "river-" + seat + "-" + index;
        if (drawn) drawnDiscards.add(key);
        else drawnDiscards.remove(key);
    }

    void claim(int source, int index, int seat, int group, List<Integer> mask) {
        if (grayEnabled && drawnDiscards.remove("river-" + source + "-" + index))
            markClaim(seat, group, mask);
    }

    private void markClaim(int seat, int group, List<Integer> mask) {
        String key = SalasasaTableLayout.claimedMeldKey(seat, group, mask);
        if (key != null) drawnDiscards.add(key);
    }

    boolean pointer() {
        return pointerEnabled;
    }

    List<Tile> peek(List<Tile> tiles, int authorizedSeat) {
        if (hoveredTile == null || !hoveredTile.startsWith("meld-") || authorizedSeat < 0) return tiles;
        return tiles.stream().map(t -> t.seat() == authorizedSeat ? t.peek(hoveredTile) : t).toList();
    }

    void hovering(String key, int face) {
        hoveredTile = key;
        hoveredFace = normalizedFace(face);
    }

    private static int normalizedFace(int face) {
        return switch (face) {
                    case 34 -> 4;
                    case 35 -> 13;
                    case 36 -> 22;
                    default -> face;
                };
    }

    void tenhouState(boolean active, int seat, Collection<String> brightKeys, Collection<String> redKeys) {
        tenhouActive = active;
        tenhouSeat = seat;
        tenhouBright.clear();
        tenhouRed.clear();
        if (active) {
            if (brightKeys != null) tenhouBright.addAll(brightKeys);
            if (redKeys != null) tenhouRed.addAll(redKeys);
        }
    }

    void remoteHover(int seat, String key) {
        if (seat >= 0 && seat < remoteHovers.length) remoteHovers[seat] = key;
    }

    int style(Tile tile) {
        int face = tile.face();
        int hint = 0;
        int seat = tile.seat();
        if (seat >= 0 && seat < remoteHovers.length && tile.key().equals(remoteHovers[seat])) {
            hint |= REMOTE_HOVER;
        }
        if (face < 0 || face == 37) return hint;
        if (grayEnabled && drawnDiscards.contains(tile.key())) hint |= GRAY;
        int normalized = normalizedFace(face);
        hint |= doraStyle(tile);
        boolean hand = tile.key().startsWith("hand-");
        if (tile.key().equals(hoveredTile)) hint |= POINTER;
        if (tenhouActive && seat == tenhouSeat && hand) {
            if (tenhouRed.contains(tile.key())) hint |= RED;
            else if (!tenhouBright.contains(tile.key())) hint |= DIM;
            return hint;
        }
        if ((hint & POINTER) == 0 && pointerEnabled && !hand && !tile.faceDownMeld()
                && hoveredFace == normalized
                && hoveredTile != null)
            hint |= MATCH;
        return hint;
    }
}
