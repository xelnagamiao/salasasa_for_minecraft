package cn.salasasa.platform;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Rule rows for the waiting room, in the order used by Unity's RoomConfigContainer. */
public final class RoomRuleSummary {
    public record Row(String label, String value) {}

    private static final List<String> FIELDS = List.of(
            "game_round", "round_timer", "step_timer", "random_seed", "tips",
            "use_flowers", "tian_di_ren_he", "jinluo_mode", "jinluo_weather",
            "joker_multi_wait", "no_joker_bonus", "black_flower_progressive",
            "blood_battle", "open_cuohe", "cuohe_type", "tactical_call", "tactical_grace_seconds", "real_time",
            "claim_protection", "hepai_limit", "starting_score", "red_dora", "allow_kuikae", "open_xiru",
            "open_tobi", "hepai_way", "count_tips", "pointer_tips", "dora_tips",
            "has_password", "tourist_limit", "allow_spectator", "bot_speed");
    private static final Set<String> COMMON_EDITOR_FIELDS = Set.of(
            "roundTimerValue", "stepTimerValue", "tips", "count_tips", "pointer_tips",
            "tourist_limit", "allow_spectator", "bot_speed");

    private RoomRuleSummary() {}

    public static boolean showsOption(JsonObject config, String key) {
        String rule = text(config, "sub_rule");
        if (rule.isEmpty()) rule = text(config, "room_rule");
        if ("show_moqie_hint".equals(key) || key.startsWith("hongque_") && !rule.startsWith("hongque/w-")) return false;
        if (rule.startsWith("hongque") && Set.of("tactical_call", "tactical_grace_seconds", "claim_protection").contains(key))
            return false;
        if (rule.startsWith("sichuan") && Set.of("blood_battle", "real_time", "tactical_grace_seconds").contains(key))
            return false;
        if ("jinluo_weather".equals(key)) return Boolean.parseBoolean(text(config, "jinluo_mode"));
        if ("cuohe_type".equals(key)) return Boolean.parseBoolean(text(config, "open_cuohe"));
        if ("tactical_grace_seconds".equals(key)) return Boolean.parseBoolean(text(config, "tactical_call"));
        return true;
    }

    public static boolean showsEditorOption(JsonObject config, String key) {
        if (!showsOption(config, key)) return false;
        if (COMMON_EDITOR_FIELDS.contains(key)) return true;
        String rule = text(config, "sub_rule").split("/", 2)[0];
        return switch (rule) {
            case "guobiao" -> Set.of("claim_protection", "use_flowers", "tian_di_ren_he", "jinluo_mode",
                    "jinluo_weather", "open_cuohe", "cuohe_type", "tactical_call").contains(key);
            case "riichi" -> Set.of("claim_protection", "dora_tips", "open_cuohe", "starting_score",
                    "red_dora", "allow_kuikae", "open_xiru", "open_tobi", "hepai_way").contains(key);
            case "sichuan", "qingque" -> Set.of("claim_protection", "tactical_call").contains(key);
            case "nanchang" -> key.equals("tactical_call");
            case "hongque" -> key.equals("hepai_way");
            default -> false;
        };
    }

    public static List<Row> rows(JsonObject config, String rule) {
        config = LobbyRules.effectiveRoom(config);
        var result = new ArrayList<Row>();
        result.add(new Row("规则", rule));
        for (String key : FIELDS) {
            if (!showsOption(config, key)) continue;
            JsonElement raw = config.get(key);
            if (raw == null) raw = config.get(switch (key) {
                case "game_round" -> "gameround";
                case "round_timer" -> "roundTimerValue";
                case "step_timer" -> "stepTimerValue";
                default -> key;
            });
            if (key.equals("has_password") && raw == null && config.has("password")) {
                result.add(new Row(label(key), config.get("password").getAsString().isEmpty() ? "无" : "有"));
            } else if (raw != null && raw.isJsonPrimitive()) {
                result.add(new Row(label(key), value(config, key, raw)));
            }
        }
        JsonObject detail = config.has("detailed_config") && config.get("detailed_config").isJsonObject()
                ? config.getAsJsonObject("detailed_config") : new JsonObject();
        if ("riichi".equals(text(config, "room_rule")) || text(config, "sub_rule").startsWith("riichi/")) {
            var catalog = LobbyRules.riichiOptions();
            for (var raw : catalog) {
                JsonObject option = raw.getAsJsonObject();
                String key = text(option, "key");
                JsonElement v = detail.get(key);
                if (v == null || v.isJsonNull()) v = option.get("default");
                if (v == null || !v.isJsonPrimitive()) continue;
                int index = option.getAsJsonArray("values").asList().indexOf(v);
                String formatted = index < 0 ? v.getAsString() : option.getAsJsonArray("choices").get(index).getAsString();
                result.add(new Row(text(option, "label"), formatted));
            }
        }
        return List.copyOf(result);
    }

    private static String text(JsonObject o, String key) {
        var raw = o.get(key);
        return raw != null && raw.isJsonPrimitive() ? raw.getAsString() : "";
    }

    private static String value(JsonObject config, String key, JsonElement raw) {
        String v = raw.getAsString();
        return switch (key) {
            case "hepai_limit" -> LobbyRules.jinluoEnabled(config) ? v + " 番" : v;
            case "game_round" -> RuleCatalog.NANCHANG_STANDARD.equals(text(config, "sub_rule")) ? "四圈"
                    : switch (v) { case "1" -> "东风"; case "2" -> "半庄"; case "4" -> "全庄"; default -> v + " 圈"; };
            case "round_timer", "step_timer", "tactical_grace_seconds" -> v + " 秒";
            case "random_seed" -> {
                boolean fixed = config.has("is_player_set_random_seed")
                        ? config.get("is_player_set_random_seed").getAsBoolean() : !v.isBlank() && !v.equals("0");
                yield fixed ? "指定种子" : "随机生成";
            }
            case "has_password" -> raw.getAsBoolean() ? "有" : "无";
            case "cuohe_type" -> v.equals("1") ? "−40 / 0" : "−30 / +10";
            case "hepai_way", "jinluo_weather", "bot_speed" -> switch (v) {
                case "head_bump" -> "头跳"; case "multi_ron" -> "一炮多响"; case "three_ron_abort" -> "三家和流局";
                case "dragon_pairs" -> "箭牌对子×2"; case "seat_round_winds" -> "门风＋场风";
                case "terminal_pairs" -> "数牌幺九对×3"; case "all_simples" -> "断幺";
                case "missing_suit" -> "无字＋缺门"; case "consecutive_pairs" -> "连对";
                case "same_rank_pairs" -> "同对"; case "four_of_a_kind" -> "四归一";
                case "instant" -> "瞬时"; case "fast" -> "快"; case "medium" -> "中"; case "slow" -> "慢";
                default -> v;
            };
            default -> raw.getAsJsonPrimitive().isBoolean() ? (raw.getAsBoolean() ? "开启" : "关闭") : v;
        };
    }

    public static String label(String key) {
        return switch (key) {
            case "gameround", "game_round" -> "圈数";
            case "roundTimerValue", "round_timer" -> "局时";
            case "stepTimerValue", "step_timer" -> "步时";
            case "random_seed" -> "随机种子";
            case "has_password" -> "房间密码";
            case "tourist_limit" -> "限制游客";
            case "allow_spectator" -> "允许观战";
            case "count_tips" -> "枚数提示";
            case "pointer_tips" -> "指针提示";
            case "tips" -> "番数提示";
            case "open_cuohe" -> "错和";
            case "cuohe_type" -> "错和形式";
            case "use_custom_seed" -> "复现牌山";
            case "custom_hepai_limit" -> "修改起和番";
            case "tactical_call" -> "战术鸣牌";
            case "claim_protection" -> "鸣牌保护";
            case "hepai_limit" -> "起和门槛";
            case "use_flowers" -> "使用花牌";
            case "blood_battle" -> "血战到底";
            case "real_time" -> "实时模式";
            case "tactical_grace_seconds" -> "战术宽限";
            case "tian_di_ren_he" -> "天地人和";
            case "jinluo_mode" -> "金锣赛";
            case "jinluo_weather" -> "金锣天气";
            case "joker_multi_wait" -> "百搭多面听";
            case "no_joker_bonus" -> "无百搭加番";
            case "black_flower_progressive" -> "黑花递增";
            case "starting_score" -> "起始点数";
            case "red_dora" -> "赤宝牌";
            case "allow_kuikae" -> "允许食替";
            case "open_xiru" -> "西入";
            case "open_tobi" -> "击飞";
            case "hepai_way" -> "多人荣和处理";
            case "dora_tips" -> "宝牌提示";
            case "bot_speed" -> "机器人速度";
            default -> key;
        };
    }
}
