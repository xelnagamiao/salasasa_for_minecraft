package cn.salasasa.platform;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.*;

/** Declarative catalog of supported presets and online room rules. */
public final class RuleCatalog {
    public static final String NANCHANG_STANDARD = "nanchang/standard";
    public record Spec(
            String preset,
            String roomRule,
            String subRule,
            String createType,
            String channel,
            int seatCount,
            boolean hasLocalEngine,
            boolean hasFlowers,
            boolean hasDora) {}

    private static final List<Spec> SPECS =
            List.of(
                    new Spec("beginner", "guobiao", "guobiao/standard", "room/create_GB_room", "GB", 4, true, true, false),
                    new Spec("intermediate", "guobiao", "guobiao/standard", "room/create_GB_room", "GB", 4, true, true, false),
                    new Spec("advanced", "guobiao", "guobiao/standard", "room/create_GB_room", "GB", 4, true, true, false),
                    new Spec("mcrpl", "guobiao", "guobiao/standard", "room/create_GB_room", "GB", 4, true, true, false),
                    new Spec("majsoul", "riichi", "riichi/standard", "room/create_Riichi_room", "riichi", 4, true, false, true),
                    new Spec("tenhou", "riichi", "riichi/standard", "room/create_Riichi_room", "riichi", 4, true, false, true),
                    new Spec("mleague", "riichi", "riichi/standard", "room/create_Riichi_room", "riichi", 4, true, false, true),
                    new Spec("sichuan", "sichuan", "sichuan/standard", "room/create_Sichuan_room", "sichuan", 4, true, false, false),
                    new Spec("sichuan_exchange", "sichuan", "sichuan/xuezhan_exchange", "room/create_Sichuan_room", "sichuan", 4, true, false, false),
                    new Spec("sichuan_doubles", "sichuan", "sichuan/doubles", "room/create_Sichuan_room", "sichuan", 4, true, false, false),
                    new Spec("sichuan_xueliu_exchange", "sichuan", "sichuan/xueliu_exchange", "room/create_Sichuan_room", "sichuan", 4, true, false, false),
                    new Spec("qingque", "qingque", "qingque/standard", "room/create_Qingque_room", "qingque", 4, true, false, false),
                    new Spec("hongque", "hongque", "hongque/v1.6", "room/create_Hongque_room", "hongque", 4, true, false, false),
                    new Spec("riichi_sanma", "riichi", "riichi/sanma", "room/create_Riichi_room", "riichi", 3, true, false, true),
                    new Spec("sanma_tenhou", "riichi", "riichi/sanma", "room/create_Riichi_room", "riichi", 3, true, false, true),
                    regional("classical", "standard", "Classical", true, false),
                    regional("zhongyong", "standard", "Zhongyong", true, false),
                    regional("hongzhong", "mil2024", "Hongzhong", true, false),
                    regional("nanchang", "mil2026", "Nanchang", true, false),
                    new Spec("nanchang_standard", "nanchang", NANCHANG_STANDARD,
                            "room/create_Nanchang_room", "nanchang", 4, true, false, false),
                    regional("beijing", "chipengti", "Beijing", true, false),
                    regional("shanghai", "qiaoma", "Shanghai", true, true),
                    regional("wuhan", "mil2025", "Wuhan", true, false));

    private static final Map<String, Spec> BY_PRESET;
    private static final Map<String, Set<String>> ONLINE_SUB_RULES =
            Map.ofEntries(
                    Map.entry("guobiao", Set.of("", "guobiao/standard")),
                    Map.entry("qingque", Set.of("", "qingque/standard")),
                    Map.entry("hongque", Set.of("hongque/v1.6")),
                    Map.entry("sichuan", Set.of(
                                    "",
                                    "sichuan/standard",
                                    "sichuan/xuezhan_exchange",
                                    "sichuan/xueliu_exchange",
                                    "sichuan/doubles")),
                    Map.entry("riichi", Set.of("", "riichi/standard", "riichi/sanma")),
                    Map.entry("classical", Set.of("classical/standard")),
                    Map.entry("zhongyong", Set.of("zhongyong/standard")),
                    Map.entry("hongzhong", Set.of("hongzhong/mil2024")),
                    Map.entry("nanchang", Set.of("nanchang/mil2026", NANCHANG_STANDARD)),
                    Map.entry("beijing", Set.of("beijing/chipengti")),
                    Map.entry("shanghai", Set.of("shanghai/qiaoma")),
                    Map.entry("wuhan", Set.of("wuhan/mil2025")));

    static {
        Map<String, Spec> map = new LinkedHashMap<>();
        for (Spec spec : SPECS) map.put(spec.preset(), spec);
        BY_PRESET = Collections.unmodifiableMap(map);
    }

    private RuleCatalog() {}

    private static Spec regional(String rule, String profile, String createName, boolean local, boolean flowers) {
        return new Spec(rule, rule, rule + "/" + profile,
                "room/create_" + createName + "_room", rule, 4, local, flowers, false);
    }

    /** Display and local engine rules use their own IDs, even when the server shares an input route. */
    public static String actionChannel(String rule) {
        return switch (rule) {
            case "guobiao", "qingque", "sichuan", "classical", "shanghai" -> "GB";
            case "GB", "riichi", "zhongyong", "hongzhong", "nanchang", "beijing", "wuhan" -> rule;
            default -> throw new IllegalArgumentException("未知操作通道：" + rule);
        };
    }

    public static List<Spec> all() {
        return SPECS;
    }

    public static Set<String> presetIds() {
        return BY_PRESET.keySet();
    }

    public static Optional<Spec> byPreset(String preset) {
        return preset == null ? Optional.empty() : Optional.ofNullable(BY_PRESET.get(preset));
    }

    public static Spec requirePreset(String preset) {
        return byPreset(preset).orElseThrow(() -> new IllegalArgumentException("未知规则预设：" + preset));
    }

    public static boolean supportsLocalEngine(String preset) {
        return byPreset(preset).map(Spec::hasLocalEngine).orElse(false);
    }

    public static int seatCountForPreset(String preset) {
        return byPreset(preset).map(Spec::seatCount).orElse(4);
    }

    public static int seatCountForRoom(String roomRule, String subRule) {
        if ("riichi/sanma".equals(subRule)) return 3;
        for (Spec spec : SPECS) {
            if (spec.subRule().equals(subRule) && (roomRule == null || roomRule.isEmpty() || spec.roomRule().equals(roomRule))) {
                return spec.seatCount();
            }
        }
        return 4;
    }

    public static boolean supportsOnlineRoom(JsonObject room) {
        if (room == null) return false;
        if (room.has("is_duplicate") && room.get("is_duplicate").isJsonPrimitive()
                && room.get("is_duplicate").getAsBoolean()) return false;
        String rule = string(room, "room_rule");
        String sub = string(room, "sub_rule");
        Set<String> allowedSubs = ONLINE_SUB_RULES.get(rule);
        if (allowedSubs == null || !allowedSubs.contains(sub)) return false;
        int seats = seatCountForRoom(rule, sub);
        return !room.has("max_player") || !room.get("max_player").isJsonPrimitive()
                || room.get("max_player").getAsInt() == seats;
    }

    public static boolean supportsOnlinePreset(Spec spec) {
        return ONLINE_SUB_RULES.getOrDefault(spec.roomRule(), Set.of()).contains(spec.subRule());
    }

    private static String string(JsonObject o, String key) {
        JsonElement element = o.get(key);
        return element == null || element.isJsonNull() ? "" : element.getAsString();
    }
}
