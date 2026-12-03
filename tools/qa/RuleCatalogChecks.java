package cn.salasasa.platform;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Set;

/** Check both list eligibility and the replay-open guard for each packaged platform rule. */
public final class RuleCatalogChecks {
    private static final Set<String> SUPPORTED = Set.of(
            "guobiao/standard", "riichi/standard", "sichuan/standard", "sichuan/xuezhan_exchange");

    private static JsonObject title(String family, String variant, int players, boolean duplicate) {
        var info = new JsonObject();
        info.addProperty("rule", family);
        info.addProperty("room_rule", family);
        info.addProperty("sub_rule", variant);
        info.addProperty("max_player", players);
        info.addProperty("player_count", players);
        info.addProperty("is_duplicate", duplicate);
        return info;
    }

    private static boolean opens(JsonObject info) {
        var round = new JsonObject();
        for (int seat = 0; seat < 4; seat++) round.add("p" + seat + "_tiles", new JsonArray());
        var rounds = new JsonObject();
        rounds.add("round_index_0", round);
        var payload = new JsonObject();
        payload.add("game_title", info);
        payload.add("game_round", rounds);
        try {
            new RecordedTable("catalog-test", payload);
            return true;
        } catch (IllegalArgumentException e) {
            if (!"Unsupported record rules".equals(e.getMessage())) throw e;
            return false;
        }
    }

    public static void main(String[] args) throws Exception {
        var resource = RuleCatalogChecks.class.getResourceAsStream("/assets/satori_mahjong/profile_rules.json");
        try (var reader = new InputStreamReader(Objects.requireNonNull(resource), StandardCharsets.UTF_8);
             var writer = Files.newBufferedWriter(Path.of(args[0]))) {
            writer.write("variant,players,duplicate,lobby,record\n");
            for (var value : JsonParser.parseReader(reader).getAsJsonArray()) {
                var row = value.getAsJsonObject();
                String family = row.get("rule").getAsString();
                String variant = row.get("sub_rule").getAsString();
                for (int players = 1; players <= 5; players++) {
                    for (boolean duplicate : new boolean[]{false, true}) {
                        boolean expected = !duplicate && players == 4 && SUPPORTED.contains(variant);
                        var info = title(family, variant, players, duplicate);
                        boolean lobby = LobbyRules.supported(info);
                        boolean record = opens(info);
                        if (lobby != expected || record != expected)
                            throw new AssertionError("Incorrect eligibility: " + info);
                        writer.write(variant + "," + players + "," + duplicate + "," + lobby + "," + record + "\n");
                    }
                }
            }
        }
    }
}
