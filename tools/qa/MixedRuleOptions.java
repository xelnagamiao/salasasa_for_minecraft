package cn.salasasa.local;

import cn.salasasa.platform.LobbyRules;
import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import static cn.salasasa.local.Wire.obj;

/** Play complete matches for every enumerated rule setting with one to four human inputs. */
public final class MixedRuleOptions {
    record Setting(String label, JsonObject values) {}

    static List<Setting> settings(String preset) {
        var result = new ArrayList<Setting>();
        var defaults = LobbyRules.tableConfig(preset, new JsonObject());
        for (var field : defaults.entrySet()) {
            String key = field.getKey();
            var value = field.getValue();
            // The two Sichuan variants available to players both require turn-based play.
            if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean() && !key.equals("real_time")) {
                result.add(new Setting(key + "=on", obj(key, true)));
                result.add(new Setting(key + "=off", obj(key, false)));
            }
        }
        for (int winds : List.of(1, 2, 4)) result.add(new Setting("winds=" + winds, obj("gameround", winds)));
        for (int timer : List.of(0, 1, 100)) result.add(new Setting("stepTime=" + timer, obj("stepTimerValue", timer)));
        for (int bank : List.of(0, 1, 1000)) result.add(new Setting("bank=" + bank, obj("roundTimerValue", bank)));
        int minimum = LobbyRules.isSichuanPreset(preset) ? 0 : 1;
        for (int limit : List.of(minimum, 8, 64)) result.add(new Setting("minimum=" + limit, obj("hepai_limit", limit)));
        if (defaults.has("cuohe_type")) {
            for (int value : List.of(0, 1)) {
                result.add(new Setting("cuohe_type=" + value, obj("open_cuohe", true, "cuohe_type", value)));
            }
        }
        if (defaults.has("jinluo_weather")) {
            for (String weather : List.of("dragon_pairs", "seat_round_winds", "terminal_pairs", "all_simples",
                    "missing_suit", "consecutive_pairs", "same_rank_pairs", "four_of_a_kind")) {
                result.add(new Setting("weather=" + weather, obj("jinluo_mode", true, "jinluo_weather", weather)));
            }
        }
        if (defaults.has("detailed_config")) {
            for (String policy : List.of("head_bump", "multi_ron", "three_ron_abort")) {
                result.add(new Setting("ron=" + policy, obj("hepai_way", policy)));
            }
            for (int start : List.of(1000, 25000, 1000000)) {
                result.add(new Setting("points=" + start, obj("starting_score", start)));
            }
            for (var element : LobbyRules.riichiOptions()) {
                var row = element.getAsJsonObject();
                String key = row.get("key").getAsString();
                for (var value : row.getAsJsonArray("values")) {
                    var change = new JsonObject();
                    change.add(key, value);
                    var patch = new JsonObject();
                    patch.add("detailed_config", change);
                    result.add(new Setting(key + "=" + value.getAsString(), patch));
                }
            }
        }
        return result;
    }

    public static void main(String[] args) throws Exception {
        String preset = args[0];
        long seed = 202612030L;
        try (var out = Files.newBufferedWriter(Path.of(args[1]))) {
            out.write("preset,option,humans,seat_pattern,seed,discards,last_round,finish\n");
            for (var setting : settings(preset)) {
                // From one human and all three bot kinds through a four-human table.
                int humans = 0;
                for (int pattern : List.of(228, 176, 192, 0)) {
                    ++humans;
                    ++seed;
                    try {
                        var result = MixedSeatMatrix.play(preset, "instant", pattern, -1, seed, setting.values, true);
                        out.write("%s,%s,%d,%d,%d,%d,%d,%s%n".formatted(preset, setting.label, humans,
                                pattern, seed, result.cuts(), result.round(), result.finish()));
                        out.flush();
                    } catch (Throwable error) {
                        throw new AssertionError(preset + " " + setting.label + " pattern=" + pattern + " seed=" + seed, error);
                    }
                }
            }
        }
    }
}
