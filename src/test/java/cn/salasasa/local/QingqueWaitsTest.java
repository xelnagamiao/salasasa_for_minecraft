package cn.salasasa.local;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class QingqueWaitsTest {
    @Test void sevenPairsCanUseAllFourCopiesOfOneTile() {
        var hand = List.of(11, 11, 11, 11, 15, 15, 24, 24, 36, 36, 41, 41, 47);
        assertEquals("[{\"tile\":47}]", LocalScoring.qingqueWaits(hand, new JsonArray(), new JsonObject()).get("0").toString());
    }

    @Test void waitCannotRequestAFifthCopyAlreadyUsedByAKong() {
        var hand = List.of(17, 18, 21, 22, 23, 31, 32, 33, 43, 43);
        var melds = JsonParser.parseString("[[2,19,2,19,2,19,2,19]]").getAsJsonArray();
        assertEquals("[{\"tile\":16}]", LocalScoring.qingqueWaits(hand, melds, new JsonObject()).get("0").toString());
    }

    @Test void reportsTheSameDecimalFanAndWinEligibilityAsUnity() {
        assertEquals("{\"tile\":43,\"qingqueFan\":10.9548,\"only\":\"tsumo\"}",
                waitFor(List.of(31, 31, 43, 43, 22, 22, 22, 21, 21, 21), "[[1,26,0,27,0,28]]", 43, 0).toString());
        assertEquals("{\"tile\":11,\"reason\":\"qingque_no_fan\"}",
                waitFor(List.of(11), "[[1,22,0,23,0,24],[1,13,0,13,0,13],[1,26,0,26,0,26],[1,22,0,22,0,22]]",
                        11, 1).toString());
        assertEquals("{\"tile\":13,\"qingqueFan\":5.3994}",
                waitFor(List.of(47, 47, 13, 13, 39, 39, 39), "[[2,43,2,43,2,43,2,43],[1,13,0,14,0,15]]",
                        13, 1).toString());
        assertEquals("{\"tile\":46,\"qingqueFan\":18.6069}",
                waitFor(List.of(11, 19, 21, 29, 31, 39, 41, 42, 43, 44, 45, 47, 11), "[]", 46, 3).toString());
    }

    private JsonObject waitFor(List<Integer> hand, String masks, int tile, int seatWind) {
        var request = new JsonObject();
        request.addProperty("fan", true);
        request.addProperty("seatWind", seatWind);
        var waits = LocalScoring.qingqueWaits(hand, JsonParser.parseString(masks).getAsJsonArray(), request)
                .getAsJsonArray("0");
        for (var wait : waits) {
            var row = wait.getAsJsonObject();
            if (row.get("tile").getAsInt() == tile) return row;
        }
        throw new AssertionError("Missing wait " + tile);
    }
}
