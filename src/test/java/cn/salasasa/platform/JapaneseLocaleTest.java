package cn.salasasa.platform;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JapaneseLocaleTest {
    private static final String SATORI = "satori_mahjong";
    private static final String SALASASA = "salasasa_for_minecraft";
    private static final Pattern PLACEHOLDER = Pattern.compile(
            "%(?:\\d+\\$)?[a-zA-Z]|\\{[\\w.:-]+\\}|§[0-9a-fk-or]");

    @Test
    void japaneseCoversBothNamespacesAndPreservesFormatArguments() throws IOException {
        for (String namespace : List.of(SATORI, SALASASA)) {
            var japanese = language(namespace, "ja_jp");
            for (String locale : List.of("en_us", "zh_cn")) {
                var source = language(namespace, locale);
                assertEquals(source.keySet(), japanese.keySet(), namespace + "/" + locale);
                for (String key : source.keySet()) {
                    String translation = japanese.get(key).getAsString();
                    assertFalse(translation.isBlank(), key);
                    assertEquals(placeholders(source.get(key).getAsString()),
                            placeholders(translation), namespace + "/" + locale + "/" + key);
                }
            }
        }
    }

    @Test
    void sharedKeysAndSoundSubtitlesUseConsistentTerms() throws IOException {
        var satori = language(SATORI, "ja_jp");
        var salasasa = language(SALASASA, "ja_jp");
        for (String key : satori.keySet()) {
            if (salasasa.has(key)) assertEquals(satori.get(key), salasasa.get(key), key);
        }
        assertEquals("補充牌", satori.get("salasasa.action.supplement").getAsString());
        assertEquals("補充牌", satori.get("salasasa.ui.replace_tiles").getAsString());
        assertEquals("補充牌", satori.get("salasasa.regional.nanchang_draw").getAsString());
        assertEquals("補充牌", salasasa.get("salasasa.hongque.supplement").getAsString());

        var sounds = resource(SATORI, "sounds.json");
        for (var entry : sounds.entrySet()) {
            var sound = entry.getValue().getAsJsonObject();
            if (sound.has("subtitle")) {
                String key = sound.get("subtitle").getAsString();
                assertTrue(satori.has(key) || salasasa.has(key), entry.getKey() + ": " + key);
            }
        }
        assertEquals("salasasa.hongque.supplement",
                sounds.getAsJsonObject("call.bupai").get("subtitle").getAsString());
    }

    @Test
    void compactSidebarLabelsFitAndRemainDistinct() throws IOException {
        var japanese = language(SALASASA, "ja_jp");
        var labels = List.of("sort", "flower", "win", "pass", "cut").stream()
                .map(action -> japanese.get("salasasa.auto.single." + action).getAsString())
                .toList();
        assertTrue(labels.stream().allMatch(label -> label.length() == 1), labels::toString);
        assertEquals(labels.size(), labels.stream().distinct().count());
        assertTrue(japanese.get("salasasa.sticker.short").getAsString().length() <= 2);
    }

    private static List<String> placeholders(String text) {
        return PLACEHOLDER.matcher(text).results().map(match -> match.group()).sorted().toList();
    }

    private static JsonObject language(String namespace, String locale) throws IOException {
        return resource(namespace, "lang/" + locale + ".json");
    }

    private static JsonObject resource(String namespace, String name) throws IOException {
        String path = "/assets/" + namespace + "/" + name;
        try (var stream = JapaneseLocaleTest.class.getResourceAsStream(path)) {
            assertNotNull(stream, path);
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
}
