package cn.salasasa.platform;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/** Platform-standard four-seat room presets. No client-side scoring decisions. */
public final class LobbyRules {
    private static final Set<String> TIERS = Set.of("beginner", "intermediate", "advanced", "mcrpl");
    private static final Set<String> LENGTHS = Set.of("dongfeng", "banzhuang", "sanfeng", "quanzhuang");
    private static final JsonObject CATALOG = loadRiichiOptions();

    private LobbyRules() {}

    private static JsonObject loadRiichiOptions() {
        try (InputStream stream =
                LobbyRules.class.getResourceAsStream("/data/salasasa/platform/riichi.json")) {
            if (stream == null) throw new IllegalStateException("缺少立直规则目录");
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                    .getAsJsonObject();
        } catch (IOException e) {
            throw new IllegalStateException("读取立直规则目录失败", e);
        }
    }

    public static JsonArray riichiOptions() {
        return CATALOG.getAsJsonArray("options").deepCopy();
    }

    public static boolean supported(JsonObject room) {
        return RuleCatalog.supportsOnlineRoom(room);
    }

    private static String string(JsonObject o, String key) {
        JsonElement element = o.get(key);
        return element == null || element.isJsonNull() ? "" : element.getAsString();
    }

    static void checkGuobiaoQueue(String tier, String length) {
        if (!TIERS.contains(tier) || !LENGTHS.contains(length))
            throw new IllegalArgumentException("未知国标场次");
    }

    private static JsonObject common(String type, String name) {
        JsonObject j = SalasasaProtocol.message(type);
        j.addProperty("roomname", name);
        j.addProperty("password", "");
        j.addProperty("random_seed", 0);
        j.addProperty("tourist_limit", false);
        j.addProperty("allow_spectator", true);
        j.addProperty("count_tips", false);
        j.addProperty("pointer_tips", true);
        j.addProperty("show_moqie_hint", false);
        return j;
    }

    public static JsonObject createGuobiao(String name, String tier, String length) {
        checkGuobiaoQueue(tier, length);
        JsonObject j = common("room/create_GB_room", name);
        j.addProperty("sub_rule", "guobiao/standard");
        j.addProperty(
                "gameround",
                length.equals("dongfeng")
                        ? 1
                        : length.equals("banzhuang") ? 2 : length.equals("sanfeng") ? 3 : 4);
        j.addProperty("roundTimerValue", 20);
        j.addProperty("stepTimerValue", tier.equals("intermediate") ? 8 : 5);
        j.addProperty("tips", tier.equals("beginner"));
        j.addProperty("count_tips", false);
        j.addProperty("pointer_tips", !tier.equals("mcrpl"));
        j.addProperty("open_cuohe", !tier.equals("beginner"));
        j.addProperty("cuohe_type", 0);
        j.addProperty("tactical_call", true);
        j.addProperty("claim_protection", true);
        j.addProperty("hepai_limit", 8);
        j.addProperty("use_flowers", true);
        j.addProperty("tian_di_ren_he", false);
        j.addProperty("jinluo_mode", false);
        j.addProperty("jinluo_weather", "dragon_pairs");
        return j;
    }

    public static boolean isSichuanPreset(String preset) {
        return RuleCatalog.byPreset(preset).map(spec -> spec.roomRule().equals("sichuan")).orElse(false);
    }

    public static boolean jinluoEnabled(JsonObject room) {
        String sub = string(room, "sub_rule");
        return ("guobiao/standard".equals(sub) || sub.isEmpty() && "guobiao".equals(string(room, "room_rule")))
                && room.has("jinluo_mode") && room.get("jinluo_mode").isJsonPrimitive()
                && room.get("jinluo_mode").getAsBoolean();
    }

    public static boolean jinluoLocks(JsonObject room, String key) {
        return jinluoEnabled(room) && switch (key) {
            case "hepai_limit", "open_cuohe", "tian_di_ren_he" -> true;
            default -> false;
        };
    }

    /** Resolve the same authoritative values as platform room creation without changing the editor's draft. */
    public static JsonObject effectiveRoom(JsonObject room) {
        if (RuleCatalog.NANCHANG_STANDARD.equals(string(room, "sub_rule"))) {
            var effective = room.deepCopy();
            effective.addProperty("gameround", 4);
            var detail = new JsonObject();
            detail.addProperty("rule_version", "nanchang-standard");
            effective.add("detailed_config", detail);
            return effective;
        }
        if (string(room, "sub_rule").equals("hongque/v1.6")) {
            var effective = room.deepCopy();
            effective.addProperty("hongque_colourless", true);
            effective.addProperty("hongque_min_fan", 0);
            effective.addProperty("hongque_min_points", 0);
            effective.addProperty("hepai_way", string(room, "hepai_way").equals("head_bump") ? "head_bump" : "multi_ron");
            return effective;
        }
        if (string(room, "sub_rule").startsWith("sichuan/")
                && !string(room, "sub_rule").equals("sichuan/xueliu_exchange")
                && !Boolean.parseBoolean(string(room, "blood_battle"))) {
            var effective = room.deepCopy();
            effective.addProperty("blood_battle", true);
            return effective;
        }
        if (!jinluoEnabled(room)) return room;
        var effective = room.deepCopy();
        effective.addProperty("hepai_limit", 8);
        effective.addProperty("open_cuohe", true);
        effective.addProperty("tian_di_ren_he", true);
        return effective;
    }

    /** Unity's standard Guobiao form keeps the normal fan-limit draft and the last weather selection. */
    public static void toggleRoomOption(JsonObject room, String key, boolean enabled) {
        if (jinluoLocks(room, key)) return;
        room.addProperty(key, enabled);
        if (!"guobiao/standard".equals(string(room, "sub_rule"))) return;
        if ("jinluo_mode".equals(key)) {
            if (enabled) {
                room.addProperty("open_cuohe", true);
                room.addProperty("tian_di_ren_he", true);
            } else if (room.get("open_cuohe").getAsBoolean()) {
                room.addProperty("tips", false);
            }
        } else if (enabled && !jinluoEnabled(room)) {
            if ("tips".equals(key)) room.addProperty("open_cuohe", false);
            if ("open_cuohe".equals(key)) room.addProperty("tips", false);
        }
    }

    public static JsonObject defaults(String preset, String length) {
        RuleCatalog.Spec spec = RuleCatalog.requirePreset(preset);
        return switch (spec.roomRule()) {
            case "guobiao" -> createGuobiao("Minecraft", preset, length);
            case "sichuan" -> createSichuan("Minecraft", preset);
            case "qingque" -> createQingque("Minecraft");
            case "hongque" -> createHongque("Minecraft");
            case "riichi" -> createRiichi("Minecraft", preset.equals("riichi_sanma") ? "sanma_majsoul" : preset);
            default -> createRegional("Minecraft", spec);
        };
    }

    private static JsonObject createRegional(String name, RuleCatalog.Spec spec) {
        var room = common(spec.createType(), name);
        String rule = spec.roomRule();
        room.addProperty("rule", rule);
        room.addProperty("sub_rule", spec.subRule());
        room.addProperty("gameround", 4);
        room.addProperty("roundTimerValue", 20);
        room.addProperty("stepTimerValue", 5);
        room.addProperty("tips", true);
        switch (rule) {
            case "zhongyong" -> {
                room.addProperty("tactical_call", false);
                room.addProperty("claim_protection", true);
            }
            case "nanchang" -> {
                room.addProperty("tactical_call", true);
                var detail = new JsonObject();
                detail.addProperty("rule_version", RuleCatalog.NANCHANG_STANDARD.equals(spec.subRule())
                        ? "nanchang-standard" : "mil-nanchang-2026");
                room.add("detailed_config", detail);
            }
            case "wuhan" -> {
                var detail = new JsonObject();
                detail.addProperty("rule_version", "mil2025");
                room.add("detailed_config", detail);
            }
            default -> { /* The corresponding server validators fill the fixed profile. */ }
        }
        return room;
    }

    /** Resolve the physical table's saved settings against the same presets used in the lobby. */
    public static JsonObject tableConfig(String preset, JsonObject options) {
        JsonObject room = defaults(preset, "dongfeng");
        room.addProperty("bot_speed", "medium");
        room.addProperty("local_mode", "competitive");
        for (var entry : options.entrySet()) {
            String key =
                    switch (entry.getKey()) {
                        case "game_round" -> "gameround";
                        case "step_timer" -> "stepTimerValue";
                        case "round_timer" -> "roundTimerValue";
                        default -> entry.getKey();
                    };
            if (key.equals("type") || key.equals("sub_rule") || !room.has(key)) continue;
            if (key.equals("detailed_config") && entry.getValue().isJsonObject()) {
                JsonObject detailed = room.getAsJsonObject(key);
                entry.getValue()
                        .getAsJsonObject()
                        .entrySet()
                        .forEach(
                                setting -> {
                                    if (detailed.has(setting.getKey()))
                                        detailed.add(
                                                setting.getKey(), setting.getValue().deepCopy());
                                });
            } else if (entry.getValue().isJsonPrimitive()) {
                room.add(key, entry.getValue().deepCopy());
            }
        }
        return effectiveRoom(room);
    }

    public static JsonObject createSichuan(String name, String preset) {
        if (!isSichuanPreset(preset)) throw new IllegalArgumentException("未知川麻预设：" + preset);
        JsonObject room = common("room/create_Sichuan_room", name);
        room.addProperty(
                "sub_rule",
                RuleCatalog.requirePreset(preset).subRule());
        room.addProperty("gameround", 1);
        room.addProperty("roundTimerValue", 20);
        room.addProperty("stepTimerValue", 5);
        room.addProperty("tips", true);
        room.addProperty("hepai_limit", 0);
        room.addProperty("blood_battle", !preset.equals("sichuan_xueliu_exchange"));
        room.addProperty("tactical_call", true);
        room.addProperty("tactical_grace_seconds", 5);
        room.addProperty("real_time", false);
        room.addProperty("claim_protection", true);
        return room;
    }

    public static JsonObject createRiichi(String name, String presetId) {
        for (JsonElement element : CATALOG.getAsJsonArray("presets")) {
            JsonObject preset = element.getAsJsonObject();
            if (!preset.get("id").getAsString().equals(presetId)) continue;
            JsonObject j = common("room/create_Riichi_room", name);
            JsonObject room = preset.getAsJsonObject("room");
            room.entrySet().forEach(entry -> j.add(entry.getKey(), entry.getValue().deepCopy()));
            j.add("gameround", j.remove("game_round"));
            String subRule = preset.has("sub_rule") ? preset.get("sub_rule").getAsString() : "riichi/standard";
            j.addProperty("sub_rule", subRule);
            if (subRule.equals("riichi/sanma")) j.addProperty("max_player", 3);
            j.addProperty("roundTimerValue", 20);
            j.addProperty("stepTimerValue", 5);
            j.addProperty("tips", false);
            j.addProperty("count_tips", true);
            j.addProperty("dora_tips", true);
            j.addProperty("claim_protection", false);
            j.add("detailed_config", preset.getAsJsonObject("values").deepCopy());
            return j;
        }
        throw new IllegalArgumentException("未知立直预设：" + presetId);
    }

    public static JsonObject createRiichiSanma(String name) {
        return createRiichi(name, "sanma_majsoul");
    }

    public static JsonObject createQingque(String name) {
        JsonObject room = common("room/create_Qingque_room", name);
        room.addProperty("sub_rule", "qingque/standard");
        room.addProperty("gameround", 1);
        room.addProperty("roundTimerValue", 20);
        room.addProperty("stepTimerValue", 5);
        room.addProperty("tips", true);
        room.addProperty("tactical_call", true);
        room.addProperty("claim_protection", true);
        room.addProperty("unlimited_rounds", false);
        return room;
    }

    public static JsonObject createHongque(String name) {
        JsonObject room = common("room/create_Hongque_room", name);
        room.addProperty("sub_rule", "hongque/v1.6");
        room.addProperty("gameround", 1);
        room.addProperty("roundTimerValue", 20);
        room.addProperty("stepTimerValue", 5);
        room.addProperty("tips", true);
        room.addProperty("hepai_way", "multi_ron");
        room.addProperty("hongque_colourless", true);
        room.addProperty("hongque_min_fan", 0);
        room.addProperty("hongque_min_points", 0);
        return room;
    }
}
