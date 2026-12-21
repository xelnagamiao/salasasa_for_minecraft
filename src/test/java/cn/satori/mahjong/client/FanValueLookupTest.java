package cn.satori.mahjong.client;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class FanValueLookupTest {
    private static final List<String> LOCALES = List.of("zh_cn", "en_us", "ja_jp");
    private static final Set<String> RIICHI_NON_TRANSLATED_ALIASES =
            Set.of("役牌", "场风", "自风", "两立直", "海底摸月", "抢杠");

    private JsonObject loadLang(String locale) throws Exception {
        String path = "/assets/satori_mahjong/lang/" + locale + ".json";
        try (var stream = getClass().getResourceAsStream(path)) {
            assertNotNull(stream, path);
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private Function<String, String> riichiTranslator(JsonObject zh, JsonObject target) {
        Map<String, String> zhToKey = new HashMap<>();
        for (var entry : zh.entrySet()) {
            if (entry.getKey().startsWith("salasasa.riichi.yaku.")) {
                zhToKey.put(entry.getValue().getAsString(), entry.getKey());
            }
        }
        return name -> {
            String key = zhToKey.get(name);
            return key != null && target.has(key) ? target.get(key).getAsString() : name;
        };
    }

    @Test
    void concealedAndOpenSuffixesAreStrippedFromDisplayButUsedForHanLookup() throws Exception {
        JsonObject zh = loadLang("zh_cn");
        JsonObject en = loadLang("en_us");
        JsonObject ja = loadLang("ja_jp");

        record Case(String raw, String expectedBase, String expectedValue) {}
        List<Case> cases = List.of(
                new Case("一气通贯（门清）", "一气通贯", "2番"),
                new Case("一气通贯（食下）", "一气通贯", "1番"),
                new Case("三色同顺（门清）", "三色同顺", "2番"),
                new Case("三色同顺（食下）", "三色同顺", "1番"),
                new Case("混全带幺九（门清）", "混全带幺九", "2番"),
                new Case("混全带幺九（食下）", "混全带幺九", "1番"),
                new Case("纯全带幺九（门清）", "纯全带幺九", "3番"),
                new Case("纯全带幺九（食下）", "纯全带幺九", "2番"),
                new Case("混一色（门清）", "混一色", "3番"),
                new Case("混一色（食下）", "混一色", "2番"),
                new Case("清一色（门清）", "清一色", "6番"),
                new Case("清一色（食下）", "清一色", "5番"));

        for (Case c : cases) {
            var zhEntry = FanValueLookup.format("riichi", c.raw(), riichiTranslator(zh, zh));
            assertEquals(c.expectedBase(), zhEntry.name(), c.raw());
            assertEquals(c.expectedValue(), zhEntry.value(), c.raw());

            var enEntry = FanValueLookup.format("riichi", c.raw(), riichiTranslator(zh, en));
            assertEquals(riichiTranslator(zh, en).apply(c.expectedBase()), enEntry.name(), "en " + c.raw());
            assertEquals(c.expectedValue(), enEntry.value(), "en value " + c.raw());
            assertFalse(enEntry.name().contains("Concealed"), "en suffix leaked: " + enEntry.name());
            assertFalse(enEntry.name().contains("Open"), "en suffix leaked: " + enEntry.name());

            var jaEntry = FanValueLookup.format("riichi", c.raw(), riichiTranslator(zh, ja));
            assertEquals(riichiTranslator(zh, ja).apply(c.expectedBase()), jaEntry.name(), "ja " + c.raw());
            assertEquals(c.expectedValue(), jaEntry.value(), "ja value " + jaEntry.name());
            assertFalse(jaEntry.name().contains("門前"), "ja suffix leaked: " + jaEntry.name());
            assertFalse(jaEntry.name().contains("食い下がり"), "ja suffix leaked: " + jaEntry.name());
        }
    }

    @Test
    void multipliersSpecialYakuAndAliasesReturnExpectedValues() {
        assertEquals(new FanValueLookup.FanEntry("宝牌*2", "2番"), FanValueLookup.format("riichi", "宝牌*2"));
        assertEquals(new FanValueLookup.FanEntry("赤宝牌*3", "3番"), FanValueLookup.format("riichi", "赤宝牌*3"));
        assertEquals(new FanValueLookup.FanEntry("里宝牌*4", "4番"), FanValueLookup.format("riichi", "里宝牌*4"));
        assertEquals(new FanValueLookup.FanEntry("拔北宝牌*2", "2番"), FanValueLookup.format("riichi", "拔北宝牌*2"));
        assertEquals(new FanValueLookup.FanEntry("流局满贯", "满贯"), FanValueLookup.format("riichi", "流局满贯"));
        assertEquals(new FanValueLookup.FanEntry("国士无双", "役满"), FanValueLookup.format("riichi", "国士无双"));
        assertEquals(new FanValueLookup.FanEntry("四暗刻单骑", "双倍役满"), FanValueLookup.format("riichi", "四暗刻单骑"));
        assertEquals(new FanValueLookup.FanEntry("大四喜", "双倍役满"), FanValueLookup.format("riichi", "大四喜"));
        assertEquals(new FanValueLookup.FanEntry("双立直", "2番"), FanValueLookup.format("riichi", "双立直"));
        assertEquals(new FanValueLookup.FanEntry("两立直", "2番"), FanValueLookup.format("riichi", "两立直"));
        assertEquals(new FanValueLookup.FanEntry("海底捞月", "1番"), FanValueLookup.format("riichi", "海底捞月"));
        assertEquals(new FanValueLookup.FanEntry("海底摸月", "1番"), FanValueLookup.format("riichi", "海底摸月"));
        assertEquals(new FanValueLookup.FanEntry("枪杠", "1番"), FanValueLookup.format("riichi", "枪杠"));
        assertEquals(new FanValueLookup.FanEntry("抢杠", "1番"), FanValueLookup.format("riichi", "抢杠"));
        assertEquals(new FanValueLookup.FanEntry("清一色", "24番"), FanValueLookup.format("guobiao", "清一色"));
        assertEquals(new FanValueLookup.FanEntry("清一色", "2番"), FanValueLookup.format("sichuan", "清一色"));
    }

    @Test
    void allRiichiHanKeysHaveTranslationsInAllLocales() throws Exception {
        JsonObject zh = loadLang("zh_cn");
        Map<String, String> zhToKey = new HashMap<>();
        for (var entry : zh.entrySet()) {
            if (entry.getKey().startsWith("salasasa.riichi.yaku.")) {
                zhToKey.put(entry.getValue().getAsString(), entry.getKey());
            }
        }
        for (String locale : LOCALES) {
            JsonObject target = loadLang(locale);
            for (String rawKey : FanValueLookup.RIICHI_HAN.keySet()) {
                String base = FanValueLookup.stripSuffix(rawKey);
                if (RIICHI_NON_TRANSLATED_ALIASES.contains(base)) continue;
                String langKey = zhToKey.get(base);
                assertNotNull(langKey, "Missing zh_cn salasasa.riichi.yaku.* entry for: " + base);
                assertTrue(target.has(langKey), "Missing " + locale + " entry for key: " + langKey + " (" + base + ")");
                assertFalse(target.get(langKey).getAsString().isBlank(),
                        "Blank " + locale + " entry for key: " + langKey);
            }
        }
    }
}
