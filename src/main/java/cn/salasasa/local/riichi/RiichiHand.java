package cn.salasasa.local.riichi;

import cn.salasasa.local.shape.HandShape;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class RiichiHand {
    enum Kind {
        SEQUENCE,
        TRIPLET,
        KONG
    }

    record Group(int tile, Kind kind, boolean open) {
        boolean sequence() {
            return kind == Kind.SEQUENCE;
        }

        boolean accepts(int win) {
            return sequence() ? win >= tile && win <= tile + 2 : win == tile;
        }

        boolean outside() {
            return sequence() ? tile % 10 == 1 || tile % 10 == 7 : terminalOrHonor(tile);
        }
    }

    final JsonObject context;
    final JsonObject config;
    final List<Integer> hand;
    final List<Integer> meldTiles = new ArrayList<>();
    final List<Group> melds = new ArrayList<>();
    final int seat, round;
    final boolean self, declared, doubleRiichi;
    boolean closed = true;
    boolean valid = true;

    RiichiHand(JsonObject context) {
        this.context = context;
        this.config = object(context, "config");
        hand = tiles(context, "hand");
        seat = number(context, "seatWind", 0);
        round = number(context, "roundWind", 0);
        self = flag(context, "self", false);
        doubleRiichi =
                flag(context, "doubleRiichi", false) || flag(context, "daburu_riichi", false);
        declared = doubleRiichi || flag(context, "riichi", false);
        JsonArray masks = array(context, "melds");
        for (JsonElement mask : masks) readMeld(mask.getAsJsonArray());
        valid &= seat >= 0 && seat < 4 && round >= 0 && round < 4;
        valid &= !(declared && !closed);
    }

    private void readMeld(JsonArray mask) {
        if (mask.size() != 6 && mask.size() != 8) {
            valid = false;
            return;
        }
        int[] ids = new int[mask.size() / 2];
        boolean hasConcealedFlag = false;
        for (int n = 0; n < ids.length; n++) {
            int tile = mask.get(2 * n + 1).getAsInt();
            int direction = mask.get(2 * n).getAsInt();
            if (!isTile(tile) || direction < 0 || direction > 3) {
                valid = false;
                return;
            }
            hasConcealedFlag |= direction == 2;
            meldTiles.add(tile);
            ids[n] = HandShape.normal(tile);
        }
        Arrays.sort(ids);
        int t = ids[0];
        Kind kind;
        if (ids.length == 3 && t < 40 && t % 10 <= 7 && ids[1] == t + 1 && ids[2] == t + 2)
            kind = Kind.SEQUENCE;
        else if (ids[ids.length - 1] == t) kind = ids.length == 3 ? Kind.TRIPLET : Kind.KONG;
        else {
            valid = false;
            return;
        }
        boolean open = !(kind == Kind.KONG && hasConcealedFlag);
        closed &= !open;
        melds.add(new Group(t, kind, open));
    }

    static boolean isTile(int id) {
        int t = HandShape.normal(id);
        return t >= 11 && t <= 39 && t % 10 >= 1 && t % 10 <= 9 || t >= 41 && t <= 47;
    }

    static boolean terminalOrHonor(int t) {
        return t >= 41 || t % 10 == 1 || t % 10 == 9;
    }

    static int nextDora(int t) {
        t = HandShape.normal(t);
        if (t <= 39) return t % 10 == 9 ? t - 8 : t + 1;
        if (t <= 44) return t == 44 ? 41 : t + 1;
        return t == 47 ? 45 : t + 1;
    }

    int option(String key, int fallback) {
        return number(detail(config, key), key, fallback);
    }

    boolean option(String key, boolean fallback) {
        return flag(detail(config, key), key, fallback);
    }

    String option(String key, String fallback) {
        return string(detail(config, key), key, fallback);
    }

    static JsonObject detail(JsonObject config, String key) {
        JsonObject detail = object(config, "detailed_config");
        return detail.has(key) ? detail : config;
    }

    static JsonObject object(JsonObject j, String k) {
        return j != null && j.has(k) && j.get(k).isJsonObject()
                ? j.getAsJsonObject(k)
                : new JsonObject();
    }

    static JsonArray array(JsonObject j, String k) {
        return j != null && j.has(k) && j.get(k).isJsonArray()
                ? j.getAsJsonArray(k)
                : new JsonArray();
    }

    static boolean flag(JsonObject j, String k, boolean fallback) {
        return j != null && j.has(k) && !j.get(k).isJsonNull() ? j.get(k).getAsBoolean() : fallback;
    }

    static int number(JsonObject j, String k, int fallback) {
        return j != null && j.has(k) && !j.get(k).isJsonNull() ? j.get(k).getAsInt() : fallback;
    }

    static String string(JsonObject j, String k, String fallback) {
        return j != null && j.has(k) && !j.get(k).isJsonNull() ? j.get(k).getAsString() : fallback;
    }

    static List<Integer> tiles(JsonObject obj, String field) {
        ArrayList<Integer> ids = new ArrayList<>();
        for (JsonElement el : array(obj, field)) ids.add(el.getAsInt());
        return ids;
    }

    static JsonArray json(List<Integer> ids) {
        JsonArray a = new JsonArray();
        ids.forEach(a::add);
        return a;
    }
}
