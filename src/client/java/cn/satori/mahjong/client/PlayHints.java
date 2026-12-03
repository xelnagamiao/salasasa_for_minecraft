package cn.satori.mahjong.client;

import cn.satori.mahjong.protocol.TableScene.Tile;

import com.google.gson.*;

import java.util.*;

/** Optional material hints use only tile faces in this client's authorized projection. */
final class PlayHints {
    static final int NONE = 0, GRAY = 1, DORA = 2, POINTER = 4, MATCH = 8;
    private final Set<String> drawnDiscards = new HashSet<>();
    private final Set<Integer> doraFaces = new HashSet<>();
    private boolean pointerEnabled, doraEnabled, grayEnabled, red;
    private String hoveredTile;
    private int hoveredFace = -1;

    void snapshot(JsonObject game) {
        drawnDiscards.clear();
        pointerEnabled = flag(game, "pointer_tips", true);
        doraEnabled =
                flag(game, "dora_tips", true)
                        && "riichi".equals(SalasasaClient.str(game, "room_rule", ""));
        grayEnabled = flag(game, "show_moqie_hint", false);
        red = flag(game, "red_dora", true);
        hovering(null, -1);
        for (var entry : game.getAsJsonArray("players_info")) {
            var p = entry.getAsJsonObject();
            if (!p.has("discard_moqie_flags")) continue;
            int index = 0;
            for (var value : p.getAsJsonArray("discard_moqie_flags"))
                discard(p.get("player_index").getAsInt(), index++, value.getAsBoolean());
        }
    }

    private static boolean flag(JsonObject o, String key, boolean fallback) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsBoolean() : fallback;
    }

    void indicators(List<Integer> physical) {
        doraFaces.clear();
        for (int tile : physical) {
            tile =
                    switch (tile) {
                        case 105 -> 15;
                        case 205 -> 25;
                        case 305 -> 35;
                        default -> tile;
                    };
            int next =
                    tile <= 39
                            ? (tile % 10 == 9 ? tile - 8 : tile + 1)
                            : tile == 44 ? 41 : tile == 47 ? 45 : tile + 1;
            if (next >= 11 && next <= 47) doraFaces.add(PlayBoard.face(next));
        }
    }

    void discard(int seat, int index, boolean drawn) {
        String key = "river-" + seat + "-" + index;
        if (drawn) drawnDiscards.add(key);
        else drawnDiscards.remove(key);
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

    int style(Tile tile) {
        int face = tile.face();
        if (face < 0 || face == 37) return NONE;
        int hint = grayEnabled && drawnDiscards.contains(tile.key()) ? GRAY : 0;
        int normalized = normalizedFace(face);
        if (!tile.key().startsWith("wall-") && doraEnabled && (doraFaces.contains(normalized) || red && face >= 34 && face <= 36))
            hint |= DORA;
        if (tile.key().equals(hoveredTile)) hint |= POINTER;
        else if (pointerEnabled && hoveredFace == normalized) hint |= MATCH;
        return hint;
    }
}
