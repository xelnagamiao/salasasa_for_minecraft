package cn.salasasa.local.gb;

import cn.salasasa.local.shape.HandShape;

import com.google.gson.*;

import java.util.*;

/** Pure Java scorer for the standard MCR beginner, intermediate and advanced tables. */
public final class Guobiao {
    private Guobiao() {}

    /** Standard four-player table payments in the current seat order. */
    public static int[] payments(int winner, int discarder, int fan) {
        if (winner < 0 || winner >= 4 || discarder >= 4 || fan < 0)
            throw new IllegalArgumentException("Invalid MCR settlement");
        int[] changes = new int[4];
        for (int seat = 0; seat < 4; seat++)
            if (seat != winner) {
                changes[seat] =
                        -8 - (discarder < 0 || discarder == winner || discarder == seat ? fan : 0);
                changes[winner] -= changes[seat];
            }
        return changes;
    }

    /** Type 1 is a forty-point deduction from the offender without distribution. */
    public static int[] wrongWin(int offender, int penaltyType) {
        if (offender < 0 || offender >= 4)
            throw new IllegalArgumentException("Invalid MCR offender");
        int[] changes = new int[4];
        if (penaltyType != 1) Arrays.fill(changes, 10);
        changes[offender] = penaltyType == 1 ? -40 : -30;
        return changes;
    }

    static final int[][] KNITTED = {
        {11, 14, 17, 22, 25, 28, 33, 36, 39}, {11, 14, 17, 32, 35, 38, 23, 26, 29},
        {21, 24, 27, 12, 15, 18, 33, 36, 39}, {21, 24, 27, 32, 35, 38, 13, 16, 19},
        {31, 34, 37, 22, 25, 28, 13, 16, 19}, {31, 34, 37, 12, 15, 18, 23, 26, 29}
    };

    record Group(char kind, int tile) {
        boolean chow() {
            return kind == 'S' || kind == 's';
        }

        boolean kong() {
            return kind == 'G' || kind == 'g';
        }

        boolean pung() {
            return kind == 'K' || kind == 'k' || kong();
        }

        boolean concealed() {
            return kind == 'K' || kind == 'G' || kind == 'S';
        }

        boolean has(int face) {
            return chow() ? Math.abs(tile - face) <= 1 : tile == face;
        }
    }

    record Form(List<Group> groups, List<String> specials, int knitted) {}

    record Result(int fan, List<String> names, List<String> keys) {}

    record Context(
            int tile,
            int seat,
            int round,
            int flowers,
            int minimum,
            boolean self,
            boolean last,
            boolean lastCopy,
            boolean afterKong,
            boolean rob,
            boolean first,
            String opening,
            boolean jinluo,
            String weather) {
        static Context read(JsonObject input) {
            JsonObject cfg =
                    input.has("config") && input.get("config").isJsonObject()
                            ? input.getAsJsonObject("config")
                            : new JsonObject();
            int seat = integer(input, "seatWind", 0);
            boolean self = bool(input, "self"),
                    first = bool(input, "firstTurn"),
                    kong = bool(input, "afterKong"),
                    rob = bool(input, "robKong");
            boolean jinluo = bool(cfg, "jinluo_mode"),
                    openingEnabled = jinluo || bool(cfg, "tian_di_ren_he");
            String opening = "";
            if (openingEnabled && !kong && !rob) {
                if (input.has("openingWin")) opening = input.get("openingWin").getAsString();
                else if (first)
                    opening = self ? (seat == 0 ? "天和" : "人和") : (seat == 0 ? "" : "地和");
            }
            int flowers =
                    input.has("flowers") && input.get("flowers").isJsonArray()
                            ? input.getAsJsonArray("flowers").size()
                            : integer(input, "flowers", 0);
            return new Context(
                    integer(input, "winning", 0),
                    seat,
                    integer(input, "roundWind", 0),
                    flowers,
                    integer(input, "minimum", integer(cfg, "hepai_limit", 8)),
                    self,
                    bool(input, "lastTile"),
                    bool(input, "lastCopy"),
                    kong,
                    rob,
                    first,
                    opening,
                    jinluo,
                    cfg.has("jinluo_weather")
                            ? cfg.get("jinluo_weather").getAsString()
                            : "dragon_pairs");
        }
    }

    static int integer(JsonObject j, String key, int fallback) {
        return j.has(key) ? j.get(key).getAsInt() : fallback;
    }

    static boolean bool(JsonObject j, String key) {
        return j.has(key) && j.get(key).getAsBoolean();
    }

    public static JsonObject score(JsonObject input) {
        Context ctx = Context.read(input);
        List<Integer> pre = tiles(input.getAsJsonArray("hand"));
        List<Group> melds = melds(input.getAsJsonArray("melds"));
        if (melds == null
                || !valid(ctx.tile)
                || pre.size() + melds.size() * 3 != 13
                || pre.stream().anyMatch(t -> !valid(t))) return response(null, false);
        List<Integer> full = new ArrayList<>(pre);
        full.add(ctx.tile);
        Collections.sort(full);
        if (!validCopies(full, melds)) return response(null, false);
        List<Form> forms = forms(full, melds);
        if (forms.isEmpty()) return response(null, false);
        boolean single =
                !ctx.first
                        && (input.has("singleWait")
                                ? bool(input, "singleWait")
                                : waits(pre, melds, true).size() == 1);
        Result best = null, bestLegal = null;
        for (Form form : forms) {
            Result result = FanScorer.score(full, melds.size(), form, ctx, single);
            boolean legal =
                    ctx.jinluo
                            ? Jinluo.allows(result, full, melds, ctx)
                            : result.fan - ctx.flowers >= ctx.minimum;
            if (best == null || result.fan > best.fan) best = result;
            if (legal && (bestLegal == null || result.fan > bestLegal.fan)) bestLegal = result;
        }
        return response(bestLegal == null ? best : bestLegal, bestLegal != null);
    }

    private static JsonObject response(Result result, boolean legal) {
        var out = new JsonObject();
        out.addProperty("win", result != null);
        out.addProperty("legal", legal);
        out.addProperty("fan", result == null ? 0 : result.fan);
        var names = new JsonArray();
        if (result != null) result.names.forEach(names::add);
        out.add("names", names);
        return out;
    }

    /** Structural waits use the pre-win hand, including knitted and irregular families. */
    public static Set<Integer> waits(List<Integer> pre, JsonArray masks) {
        List<Group> m = melds(masks);
        if (m == null
                || pre.size() + 3 * m.size() != 13
                || pre.stream().anyMatch(t -> !valid(t))
                || !validCopies(pre, m)) return Set.of();
        return waits(pre, m, false);
    }

    private static Set<Integer> waits(List<Integer> pre, List<Group> m, boolean stopOnSecond) {
        var results = new LinkedHashSet<Integer>();
        var full = new ArrayList<>(pre);
        for (int tile = 11; tile <= 47; tile++) {
            if (!valid(tile)) continue;
            full.add(tile);
            boolean win =
                    Collections.frequency(pre, tile) == 4
                            ? phantomWait(full, tile, m.size())
                            : !forms(full, m).isEmpty();
            if (win) results.add(tile);
            cn.satori.mahjong.Java17Compat.removeLast(full);
            if (stopOnSecond && results.size() > 1) break;
        }
        return results;
    }

    // MCR counts a theoretically completing fifth copy when deciding single-wait bonuses.
    // Physical wins still pass validCopies before scoring.
    private static boolean phantomWait(List<Integer> full, int tile, int open) {
        if (open >= 4) return false;
        var left = new ArrayList<>(full);
        for (int n = 0; n < 3; n++) left.remove(Integer.valueOf(tile));
        if (!HandShape.divisions(HandShape.counts(left), open + 1, true).isEmpty()) return true;
        if (tile >= 40) return false;
        for (int start = Math.max(tile / 10 * 10 + 1, tile - 2);
                start <= Math.min(tile / 10 * 10 + 7, tile);
                start++) {
            left = new ArrayList<>(full);
            if (left.remove(Integer.valueOf(start))
                    && left.remove(Integer.valueOf(start + 1))
                    && left.remove(Integer.valueOf(start + 2))
                    && !HandShape.divisions(HandShape.counts(left), open + 1, true).isEmpty())
                return true;
        }
        return false;
    }

    private static boolean valid(int t) {
        return t >= 11 && t <= 47 && t % 10 >= 1 && t % 10 <= 9;
    }

    private static List<Integer> tiles(JsonArray a) {
        var out = new ArrayList<Integer>();
        if (a != null) for (var e : a) out.add(e.getAsInt());
        return out;
    }

    static List<Group> melds(JsonArray masks) {
        var out = new ArrayList<Group>();
        if (masks == null) return out;
        for (var entry : masks) {
            if (!entry.isJsonArray()) return null;
            var mask = entry.getAsJsonArray();
            if (mask.size() != 6 && mask.size() != 8) return null;
            var faces = new ArrayList<Integer>();
            boolean closed = false;
            for (int i = 0; i < mask.size(); i += 2) {
                closed |= mask.get(i).getAsInt() == 2;
                faces.add(mask.get(i + 1).getAsInt());
            }
            if (faces.stream().anyMatch(t -> !valid(t))) return null;
            Collections.sort(faces);
            int first = cn.satori.mahjong.Java17Compat.first(faces), last = cn.satori.mahjong.Java17Compat.last(faces);
            if (first == last)
                out.add(new Group(faces.size() == 4 ? (closed ? 'G' : 'g') : 'k', first));
            else if (faces.size() == 3
                    && last < 40
                    && first / 10 == last / 10
                    && faces.get(1) == first + 1
                    && last == first + 2) out.add(new Group('s', first + 1));
            else return null;
        }
        return out;
    }

    private static boolean validCopies(List<Integer> full, List<Group> melds) {
        int[] counts = new int[48];
        for (int tile : full) counts[tile]++;
        for (Group g : melds) {
            if (g.chow()) {
                counts[g.tile - 1]++;
                counts[g.tile]++;
                counts[g.tile + 1]++;
            } else counts[g.tile] += g.kong() ? 4 : 3;
        }
        return Arrays.stream(counts).allMatch(n -> n <= 4);
    }

    private static List<Form> forms(List<Integer> full, List<Group> melds) {
        var out = new ArrayList<Form>();
        int[] counts = HandShape.counts(full);
        Set<Integer> distinct = new HashSet<>(full);
        if (melds.isEmpty() && HandShape.thirteenOrphans(counts))
            out.add(new Form(List.of(), List.of("shisanyao"), -1));
        if (distinct.size() >= 9) {
            for (int index = 0; index < KNITTED.length; index++) {
                int[] weave = KNITTED[index];
                if (distinct.size() == 14) {
                    boolean allowed =
                            full.stream()
                                    .allMatch(
                                            t ->
                                                    t >= 41
                                                            || Arrays.stream(weave)
                                                                    .anyMatch(v -> v == t));
                    if (!allowed) continue;
                    long honors = full.stream().filter(t -> t >= 41).count();
                    var specials =
                            honors == 7
                                    ? List.of("qixingbukao")
                                    : honors == 5
                                            ? List.of("quanbukao", "zuhelong")
                                            : List.of("quanbukao");
                    out.add(new Form(List.of(), specials, -1));
                    break;
                }
                if (!Arrays.stream(weave).allMatch(distinct::contains)) continue;
                var remaining = new ArrayList<>(full);
                for (int tile : weave) remaining.remove(Integer.valueOf(tile));
                standard(out, remaining, melds, index);
                break;
            }
        }
        if (melds.isEmpty() && HandShape.sevenPairs(counts, true)) {
            int first = Collections.min(full);
            boolean shifted =
                    distinct.size() == 7 && first < 40 && Collections.max(full) == first + 6;
            out.add(new Form(List.of(), List.of(shifted ? "lianqidui" : "qiduizi"), -1));
        }
        standard(out, full, melds, -1);
        return out;
    }

    private static void standard(
            List<Form> out, List<Integer> hand, List<Group> melds, int knitted) {
        int completed = melds.size() + (knitted < 0 ? 0 : 3);
        if (completed > 4) return;
        for (var division : HandShape.divisions(HandShape.counts(hand), completed, true)) {
            List<Group> groups = new ArrayList<>(melds);
            groups.add(new Group('q', division.pair()));
            for (var part : division.groups())
                groups.add(
                        new Group(
                                part.sequence() ? 'S' : 'K',
                                part.tile() + (part.sequence() ? 1 : 0)));
            out.add(new Form(groups, knitted < 0 ? List.of() : List.of("zuhelong"), knitted));
        }
    }
}
