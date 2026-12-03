package cn.salasasa.platform;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class PlatformLocalizationTest {
    private JsonObject locale(String language) throws Exception {
        String name = "/assets/satori_mahjong/lang/" + language + ".json";
        try (var in = getClass().getResourceAsStream(name)) {
            assertNotNull(in, name);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    @Test void bothLanguagesCoverAllRoomOptionsAndRegionalRules() throws Exception {
        var zh = locale("zh_cn");
        var en = locale("en_us");
        assertEquals(zh.keySet(), en.keySet());
        Set<String> labels = zh.entrySet().stream().filter(e -> e.getKey().startsWith("salasasa."))
                .map(e -> e.getValue().getAsString()).collect(Collectors.toSet());
        for (var raw : LobbyRules.riichiOptions()) {
            var option = raw.getAsJsonObject();
            assertTrue(labels.contains(option.get("label").getAsString()), option.toString());
            for (var choice : option.getAsJsonArray("choices")) {
                if (choice.getAsString().codePoints().anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN))
                    assertTrue(labels.contains(choice.getAsString()), option.toString());
            }
        }
        for (var rule : Map.of("changsha", "Changsha Mahjong", "nanchang", "Nanchang Mahjong").entrySet())
            assertEquals(rule.getValue(), en.get("salasasa.rule." + rule.getKey()).getAsString());
    }

    @Test void sourceAndTargetMessagesHaveMatchingFormatArgs() throws Exception {
        var zh = locale("zh_cn");
        var en = locale("en_us");
        for (String key : zh.keySet()) {
            if (!key.startsWith("salasasa.")) continue;
            assertEquals(zh.get(key).getAsString().split("%s", -1).length,
                    en.get(key).getAsString().split("%s", -1).length, key);
        }
    }
}
