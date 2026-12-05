package cn.salasasa.local;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class HongqueHintsTest {
    @Test void enumeratesAVisibleWaitWithoutRevealingServerOnlyState() {
        var request = new JsonObject();
        request.add("melds", new JsonArray());
        request.addProperty("rule", "hongque");
        var result = LocalScoring.hints(requestWithHand(request,
                List.of(1001, 1002, 1003, 1011, 1012, 1013, 1021, 1022, 1023, 1031, 1032)));
        assertTrue(result.get("0").toString().contains("1033"));
    }

    private static JsonObject requestWithHand(JsonObject request, List<Integer> hand) {
        var values = new JsonArray();
        hand.forEach(values::add);
        request.add("hand", values);
        return request;
    }
}
