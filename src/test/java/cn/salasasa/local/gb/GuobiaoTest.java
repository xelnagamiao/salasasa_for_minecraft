package cn.salasasa.local.gb;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.*;

import org.junit.jupiter.api.Test;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

class GuobiaoTest {
    /**
     * Reference snapshots from the original 0.3.3 rules, covering all 81 MCR and 4 optional fans.
     */
    @Test
    void originalScoringResultsIncludeEveryFanAndJinluoWeather() throws IOException {
        var covered = new HashSet<String>();
        var weathers = new HashSet<String>();
        var input = Objects.requireNonNull(getClass().getResourceAsStream("original-scores.jsonl"));
        try (var reader =
                new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null; ) {
                var sample = JsonParser.parseString(line).getAsJsonObject();
                var context = sample.getAsJsonObject("context");
                var result = Guobiao.score(context);
                assertEquals(sample.get("expected"), result, () -> sample.toString());
                for (var name : result.getAsJsonArray("names"))
                    covered.add(name.getAsString().split("\\*")[0]);
                if (context.has("config")
                        && context.getAsJsonObject("config").has("jinluo_weather"))
                    weathers.add(
                            context.getAsJsonObject("config").get("jinluo_weather").getAsString());
            }
        }
        assertEquals(85, covered.size());
        assertEquals(8, weathers.size());
    }

    @Test
    void settlesFourSeatPaymentsAndBothWrongWinRules() {
        assertArrayEquals(new int[] {-8, 36, -20, -8}, Guobiao.payments(1, 2, 12));
        assertArrayEquals(new int[] {-20, 60, -20, -20}, Guobiao.payments(1, -1, 12));
        assertArrayEquals(new int[] {10, 10, -30, 10}, Guobiao.wrongWin(2, 0));
        assertArrayEquals(new int[] {0, 0, -40, 0}, Guobiao.wrongWin(2, 1));
    }

    @Test
    void fiveExistingCopiesCannotProduceAWait() {
        var meld = JsonParser.parseString("[[1,11,0,11,0,11]]").getAsJsonArray();
        var impossibleHand = List.of(11, 11, 13, 14, 15, 24, 25, 26, 32, 32);
        assertTrue(Guobiao.waits(impossibleHand, meld).isEmpty());
    }
}
