package cn.salasasa.local.bot;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonParser;

import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

class PlatformStrategyTest {
    @Test
    void matchesPlatformDecisionsForLegalFanThresholdsCallsVoidSuitsAndExchange() throws Exception {
        try (var cases =
                new BufferedReader(
                        new InputStreamReader(
                                Objects.requireNonNull(
                                        getClass().getResourceAsStream("platform-decisions.jsonl")),
                                StandardCharsets.UTF_8))) {
            int number = 0;
            String input;
            while ((input = cases.readLine()) != null) {
                number++;
                var sample = JsonParser.parseString(input).getAsJsonObject();
                var seat = sample.getAsJsonObject("personal");
                var actual = BotStrategy.choose(seat.get("kind").getAsInt(), seat);
                for (var expected : sample.getAsJsonObject("expected").entrySet())
                    assertEquals(
                            expected.getValue(),
                            actual.get(expected.getKey()),
                            "Decision " + number + " " + expected.getKey());
            }
            assertTrue(number >= 40);
        }
    }

    @Test
    void noviceDiscardsLastLegalTileAndSkipsOptionalWins() {
        var seat =
                JsonParser.parseString(
                                """
{"rule":"guobiao","actions":["hu","cut"],"hand":[15,15,41],"legal_discards":[15],"has_draw_slot":true}
""")
                        .getAsJsonObject();
        var move = BotStrategy.choose(0, seat);
        assertEquals(1, move.get("cutIndex").getAsInt());
        assertFalse(move.get("cutClass").getAsBoolean());
        seat.add("actions", JsonParser.parseString("[\"hu\",\"pass\"]"));
        seat.addProperty("legal_win", false);
        for (int kind : new int[] {0, 2, 3})
            assertEquals("pass", BotStrategy.choose(kind, seat).get("action_type").getAsString());
    }
}
