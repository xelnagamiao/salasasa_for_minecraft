package cn.salasasa.local;

import cn.salasasa.platform.LobbyRules;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;

/** Executes a covering array of settings against the same private action and bot paths as a normal local game. */
public final class MixedPairwiseRules {
    static JsonObject domains(String preset) {
        var factors = new JsonObject();
        var defaults = LobbyRules.tableConfig(preset, new JsonObject());
        for (var setting : MixedRuleOptions.settings(preset)) {
            var patch = setting.values();
            String key = patch.keySet().iterator().next();
            if (key.equals("detailed_config")) key += "." + patch.getAsJsonObject(key).keySet().iterator().next();
            // The disabled Jinluo control hides the weather. Keep every enabled weather in the same factor.
            if (key.equals("jinluo_mode") && patch.size() == 1 && patch.get(key).getAsBoolean()) continue;
            if (key.equals("open_cuohe") && defaults.has("cuohe_type")
                    && patch.size() == 1 && patch.get(key).getAsBoolean()) continue;
            if (preset.equals("sichuan_exchange") && key.equals("blood_battle")) continue;
            if (LobbyRules.isSichuanPreset(preset) && key.equals("show_moqie_hint")) continue;
            if (!factors.has(key)) factors.add(key, new JsonArray());
            factors.getAsJsonArray(key).add(patch);
        }
        return factors;
    }

    public static void main(String[] args) throws Exception {
        if (args[0].equals("--domains")) {
            System.out.println(domains(args[1]));
            return;
        }
        String preset = args[0];
        try (var input = Files.newBufferedReader(Path.of(args[1]));
             var output = Files.newBufferedWriter(Path.of(args[2]))) {
            output.write("row,humans,speed,roster,seed,discards,last_round,finish\n");
            for (String line; (line = input.readLine()) != null;) {
                var record = JsonParser.parseString(line).getAsJsonObject();
                int row = record.get("row").getAsInt();
                int humans = record.get("humans").getAsInt();
                int roster = record.get("roster").getAsInt();
                long seed = record.get("seed").getAsLong();
                String speed = record.get("speed").getAsString();
                try {
                    var result = MixedSeatMatrix.play(preset, speed, roster, -1, seed, record.getAsJsonObject("options"), true);
                    output.write("%d,%d,%s,%d,%d,%d,%d,%s%n".formatted(
                            row, humans, speed, roster, seed, result.cuts(), result.round(), result.finish()));
                    output.flush();
                } catch (Throwable error) {
                    throw new AssertionError(preset + " " + line, error);
                }
            }
        }
    }
}
