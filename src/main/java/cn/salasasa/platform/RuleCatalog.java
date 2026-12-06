package cn.salasasa.platform;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.*;

/** Declarative catalog of supported presets and online room rules. */
public final class RuleCatalog {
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
                    new Spec("sanma_tenhou", "riichi", "riichi/sanma", "room/create_Riichi_room", "riichi", 3, true, false, true));

    private static final Map<String, Spec> BY_PRESET;
    private static final Map<String, Set<String>> ONLINE_SUB_RULES =
            Map.of(
                    "guobiao", Set.of("", "guobiao/standard"),
                    "qingque", Set.of("", "qingque/standard"),
                    "hongque", Set.of("hongque/v1.6"),
                    "sichuan",
                            Set.of(
                                    "",
                                    "sichuan/standard",
                                    "sichuan/xuezhan_exchange",
                                    "sichuan/xueliu_exchange",
                                    "sichuan/doubles"),
                    "riichi", Set.of("", "riichi/standard", "riichi/sanma"));

    static {
        Map<String, Spec> map = new LinkedHashMap<>();
        for (Spec spec : SPECS) map.put(spec.preset(), spec);
        BY_PRESET = Collections.unmodifiableMap(map);
    }

    private RuleCatalog() {}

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

    private static String string(JsonObject o, String key) {
        JsonElement element = o.get(key);
        return element == null || element.isJsonNull() ? "" : element.getAsString();
    }
}
