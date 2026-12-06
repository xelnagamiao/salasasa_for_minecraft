package cn.satori.mahjong;

import cn.salasasa.platform.LobbyRules;
import cn.salasasa.platform.RuleCatalog;
import com.google.gson.JsonObject;
import java.util.Set;

/** Validate the creation form before changing the physical table or any rider's lobby. */
final class LocalRoomSettings {
    private static final Set<String> BOT_SPEEDS = Set.of("instant", "fast", "medium", "slow");
    private static final Set<String> JINLUO_WEATHERS = Set.of(
            "dragon_pairs", "seat_round_winds", "terminal_pairs", "all_simples", "missing_suit",
            "consecutive_pairs", "same_rank_pairs", "four_of_a_kind");
    private static final Set<String> RON_POLICIES = Set.of("head_bump", "multi_ron", "three_ron_abort");

    private LocalRoomSettings() {}

    static String botSpeed(String value) {
        if ("standard".equals(value)) return "fast";
        if (!BOT_SPEEDS.contains(value)) throw new IllegalArgumentException("机器人速度无效");
        return value;
    }

    static JsonObject read(String preset, JsonObject input) {
        var defaults = LobbyRules.tableConfig(preset, new JsonObject());
        var room = LobbyRules.tableConfig(preset, input);
        for (var field : defaults.entrySet()) {
            String key = field.getKey();
            if (!field.getValue().isJsonPrimitive() || key.equals("random_seed")) continue;
            var expected = field.getValue().getAsJsonPrimitive();
            var value = room.getAsJsonPrimitive(key);
            if (expected.isBoolean() != value.isBoolean() || expected.isNumber() != value.isNumber())
                throw new IllegalArgumentException("房间设置的格式不正确：" + key);
        }
        if (room.get("roomname").getAsString().isBlank()) throw new IllegalArgumentException("请输入房间名称");
        room.addProperty("bot_speed", botSpeed(room.get("bot_speed").getAsString()));
        if (room.has("local_mode")) {
            String mode = room.get("local_mode").getAsString();
            if (!mode.equals("competitive") && !mode.equals("casual"))
                throw new IllegalArgumentException("请选择有效的本地对局模式");
        }
        integer(room, "gameround", 1, RuleCatalog.seatCountForPreset(preset) == 3 ? 2 : 4);
        integer(room, "roundTimerValue", 0, 1000);
        integer(room, "stepTimerValue", 0, 100);
        if (room.has("hepai_limit")) {
            integer(room, "hepai_limit", LobbyRules.isSichuanPreset(preset) ? 0 : 1, 64);
        }
        if (room.has("hongque_min_fan")) integer(room, "hongque_min_fan", 0, 64);
        if (room.has("hongque_min_points")) integer(room, "hongque_min_points", 0, 10000);
        if (room.has("max_player")) integer(room, "max_player", 2, 4);
        if (room.has("cuohe_type")) integer(room, "cuohe_type", 0, 1);
        if (room.has("starting_score") && integer(room, "starting_score", 1000, 1000000) % 100 != 0)
            throw new IllegalArgumentException("立直起始点数必须为 100 的倍数");
        if (room.has("jinluo_weather") && !JINLUO_WEATHERS.contains(room.get("jinluo_weather").getAsString()))
            throw new IllegalArgumentException("请选择有效的金锣天气");
        if (room.has("hepai_way") && !RON_POLICIES.contains(room.get("hepai_way").getAsString()))
            throw new IllegalArgumentException("请选择有效的立直荣和方式");
        if (LobbyRules.isSichuanPreset(preset)
                && (room.get("real_time").getAsBoolean() || room.get("tactical_grace_seconds").getAsInt() != 5))
            throw new IllegalArgumentException("真实时间与第二等待时间仅适用于川麻双打复式");
        String seed = room.get("random_seed").getAsString().strip();
        if (!seed.isEmpty() && !seed.equals("0") && !seed.matches("(?i)(0x)?[0-9a-f]{64}"))
            throw new IllegalArgumentException("随机种子请填 0 或 64 位十六进制数");
        if (room.has("detailed_config")) {
            var detail = room.getAsJsonObject("detailed_config");
            for (var item : LobbyRules.riichiOptions()) {
                var option = item.getAsJsonObject();
                var value = detail.get(option.get("key").getAsString());
                if (value != null && !option.getAsJsonArray("values").contains(value))
                    throw new IllegalArgumentException("立直规则设置无效：" + option.get("label").getAsString());
            }
        }
        return room;
    }

    private static int integer(JsonObject room, String key, int min, int max) {
        try {
            int number = room.get(key).getAsBigDecimal().intValueExact();
            if (number >= min && number <= max) return number;
        } catch (ArithmeticException | NumberFormatException ignored) {
        }
        throw new IllegalArgumentException(key + " 需要填写 " + min + " 至 " + max + " 的整数");
    }
}
