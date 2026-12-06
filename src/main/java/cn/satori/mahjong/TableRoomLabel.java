package cn.satori.mahjong;

import cn.salasasa.platform.LobbyRules;
import cn.salasasa.platform.RoomRuleSummary;
import cn.salasasa.platform.RuleCatalog;

import com.google.gson.*;

import java.util.*;

final class TableRoomLabel {
    private static final Map<String, String> PRESETS =
            Map.of(
                    "beginner",
                    "国标初级",
                    "intermediate",
                    "国标中级",
                    "advanced",
                    "国标高级",
                    "mcrpl",
                    "国标 · MCRPL",
                    "majsoul",
                    "立直 · 雀魂规",
                    "tenhou",
                    "立直 · 天凤规",
                    "sichuan",
                    "川麻 · 血战到底",
                    "sichuan_exchange",
                    "川麻 · 血战换三张");
    private static final Map<String, String> NAMES =
            Map.ofEntries(
                    Map.entry("game_round", "局制"),
                    Map.entry("gameround", "局制"),
                    Map.entry("step_timer", "步时"),
                    Map.entry("round_timer", "局时"),
                    Map.entry("stepTimerValue", "步时"),
                    Map.entry("roundTimerValue", "局时"),
                    Map.entry("tips", "提示"),
                    Map.entry("use_flowers", "花牌"),
                    Map.entry("hepai_limit", "起和"),
                    Map.entry("open_cuohe", "错和"),
                    Map.entry("cuohe_type", "错和类型"),
                    Map.entry("open_xiru", "西入"),
                    Map.entry("allow_spectator", "观战"),
                    Map.entry("count_tips", "余牌提示"),
                    Map.entry("red_dora", "赤宝牌"),
                    Map.entry("open_tobi", "击飞"),
                    Map.entry("allow_kuikae", "食替"),
                    Map.entry("dora_tips", "宝牌提示"),
                    Map.entry("starting_score", "起始点"),
                    Map.entry("tactical_call", "战术鸣牌"),
                    Map.entry("show_moqie_hint", "摸切提示"),
                    Map.entry("pointer_tips", "指向提示"),
                    Map.entry("claim_protection", "鸣牌保护"),
                    Map.entry("hepai_way", "和牌方式"),
                    Map.entry("tian_di_ren_he", "天地人和"),
                    Map.entry("jinluo_mode", RoomRuleSummary.label("jinluo_mode")),
                    Map.entry("jinluo_weather", RoomRuleSummary.label("jinluo_weather")),
                    Map.entry("blood_battle", "血战到底"),
                    Map.entry("real_time", "实时模式"),
                    Map.entry("tactical_grace_seconds", "战术宽限"),
                    Map.entry("tourist_limit", "限制游客"));
    private static final Map<String, String> VALUES =
            Map.ofEntries(
                    Map.entry("head_bump", "头跳"),
                    Map.entry("multi_ron", "一炮多响"),
                    Map.entry("three_ron_abort", "三家和流局"),
                    Map.entry("dragon_pairs", "箭牌对子"),
                    Map.entry("seat_round_winds", "门风与场风"),
                    Map.entry("terminal_pairs", "幺九对子"),
                    Map.entry("all_simples", "断幺"),
                    Map.entry("missing_suit", "无字缺门"),
                    Map.entry("consecutive_pairs", "连对"),
                    Map.entry("same_rank_pairs", "同对"),
                    Map.entry("four_of_a_kind", "四归一"),
                    Map.entry("true", "开"),
                    Map.entry("false", "关"));

    private static final Map<String, String> FAMILY_NAMES =
            Map.of(
                    "beginner", "国标麻将",
                    "intermediate", "国标麻将",
                    "advanced", "国标麻将",
                    "mcrpl", "国标麻将",
                    "majsoul", "立直麻将",
                    "tenhou", "立直麻将",
                    "sichuan", "四川麻将",
                    "sichuan_exchange", "四川麻将");
    private static final Map<String, String> PRESET_SHORT =
            Map.of(
                    "beginner", "初级",
                    "intermediate", "中级",
                    "advanced", "高级",
                    "mcrpl", "MCRPL",
                    "majsoul", "雀魂规",
                    "tenhou", "天凤规",
                    "sichuan", "血战到底",
                    "sichuan_exchange", "换三张");

    static String describeCompact(String preset, JsonObject options, boolean online, boolean playing, int count) {
        String family = switch (preset) {
            case "riichi_sanma", "sanma_tenhou" -> "三人立直";
            case "mleague" -> "四人立直";
            case "qingque" -> "青雀";
            case "hongque" -> "虹雀";
            case "sichuan_doubles", "sichuan_xueliu_exchange" -> "四川麻将";
            default -> FAMILY_NAMES.getOrDefault(preset, "麻将");
        };
        String shortPreset = switch (preset) {
            case "riichi_sanma" -> "雀魂规";
            case "sanma_tenhou" -> "天凤规";
            case "mleague" -> "M.League";
            case "sichuan_doubles" -> "血战双打";
            case "sichuan_xueliu_exchange" -> "血流换三张";
            case "qingque", "hongque" -> "";
            default -> PRESET_SHORT.getOrDefault(preset, preset);
        };
        String occupancy = count + "/" + RuleCatalog.seatCountForPreset(preset);
        String status = playing ? "已开始" : "等候中";
        if (online) {
            return "远程联机房间\n" + family + " " + status + " " + occupancy;
        }
        boolean casual = options != null
                && options.has("local_mode")
                && "casual".equals(options.get("local_mode").getAsString());
        if (casual) {
            return "本地房间 休闲模式\n" + (family + " " + shortPreset).strip() + " " + occupancy;
        }
        return "本地房间 竞技模式\n" + (family + " " + shortPreset).strip() + " " + status + " " + occupancy;
    }

    static String describe(String preset, JsonObject options, boolean online) {
        var lines = new ArrayList<String>();
        JsonObject room = LobbyRules.tableConfig(preset, options);
        if (online) room.addProperty("tourist_limit", true);
        String name = room.get("roomname").getAsString().strip();
        name = name.replaceAll("[\\p{Cntrl}§]", "");
        if (name.codePointCount(0, name.length()) > 16)
            name = name.substring(0, name.offsetByCodePoints(0, 16)) + "…";
        lines.add(
                (online ? "在线房间 · " : "")
                        + PRESETS.getOrDefault(preset, preset)
                        + (name.isEmpty() || name.equals("Minecraft") ? "" : " · " + name));
        String length =
                switch (room.get("gameround").getAsString()) {
                    case "1" -> "东风";
                    case "2" -> "半庄";
                    case "4" -> "全庄";
                    default -> room.get("gameround") + "圈";
                };
        lines.add(online
                ? length
                        + " · 每步 "
                        + room.get("stepTimerValue")
                        + " 秒 · 每局 "
                        + room.get("roundTimerValue")
                        + " 秒" : length);
        List<String> entries = new ArrayList<>();
        for (var field : room.entrySet()) {
            String key = field.getKey();
            if (!NAMES.containsKey(key)
                    || Set.of("gameround", "stepTimerValue", "roundTimerValue").contains(key))
                continue;
            if (!RoomRuleSummary.showsOption(room, key)) continue;
            String v = field.getValue().getAsString();
            if (key.equals("hepai_limit") && LobbyRules.jinluoEnabled(room)) v += " 番";
            entries.add(NAMES.get(key) + " " + VALUES.getOrDefault(v, v));
        }
        if (room.has("detailed_config")) {
            var details = room.getAsJsonObject("detailed_config");
            for (var raw : LobbyRules.riichiOptions()) {
                var option = raw.getAsJsonObject();
                var value = details.get(option.get("key").getAsString());
                int i = option.getAsJsonArray("values").asList().indexOf(value);
                if (i >= 0)
                    entries.add(
                            option.get("label").getAsString()
                                    + " "
                                    + option.getAsJsonArray("choices").get(i).getAsString());
            }
        }
        for (int i = 0; i < entries.size(); i += 2)
            lines.add(String.join("　", entries.subList(i, Math.min(i + 2, entries.size()))));
        return String.join("\n", lines);
    }
}
