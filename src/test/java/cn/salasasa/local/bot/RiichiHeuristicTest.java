package cn.salasasa.local.bot;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.jupiter.api.Test;

class RiichiHeuristicTest {
    private static JsonObject sample(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    @Test
    void foldsToDealerGenbutsuWithFarHandAndNoSafeDraw() {
        var view =
                sample(
                        """
{"actions":["cut"],"hand":[14,15,25,29,34,36,38,42,43,45,46,47,11,22],
 "seat":1,"opponent_discards":[[29,31,41],[],[],[]],"opponent_riichi":[true,false,false,false],
 "dora_indicators":[14],"wall_left":35,"open_tanyao":true}
""");
        var action = RiichiHeuristic.choose(view);
        assertEquals("cut", action.get("action_type").getAsString());
        assertEquals(29, action.get("TileId").getAsInt());
        assertEquals(3, action.get("cutIndex").getAsInt());
        assertFalse(action.get("cutClass").getAsBoolean());
    }

    @Test
    void declaresOnTwoSidedWaitAndKeepsRedDora() {
        var view =
                sample(
                        """
{"actions":["cut","riichi_cut"],"hand":[12,13,14,205,26,27,32,33,34,17,18,22,22,39],
 "seat":1,"opponent_discards":[[],[],[],[]],"opponent_riichi":[false,false,false,false],
 "dora_indicators":[24],"wall_left":40,"riichi_candidate_cuts":[39],"riichi_waits":{"39":[16,19]}}
""");
        var action = RiichiHeuristic.choose(view);
        assertEquals("riichi_cut", action.get("action_type").getAsString());
        assertEquals(39, action.get("TileId").getAsInt());
        assertTrue(action.get("cutClass").getAsBoolean());
    }

    @Test
    void highValueDamatenAndChomboOfferAreDistinctFromLegitimateWins() {
        var view =
                sample(
                        """
{"actions":["cut","riichi_cut","hu_self"],"hand":[12,13,14,205,26,27,32,33,34,17,18,22,22,39],
 "seat":1,"opponent_discards":[[],[],[],[]],"opponent_riichi":[false,false,false,false],
 "dora_indicators":[24,21,21],"wall_left":40,"riichi_candidate_cuts":[39],"riichi_waits":{"39":[16,19]},"legal_win":false}
""");
        assertEquals("cut", RiichiHeuristic.choose(view).get("action_type").getAsString());
        view.addProperty("legal_win", true);
        assertEquals("hu_self", RiichiHeuristic.choose(view).get("action_type").getAsString());
    }

    @Test
    void pressuredHandRefusesDistantOpenCallAndDefendersKeepKanClosed() {
        var view =
                sample(
                        """
{"actions":["peng","pass"],"hand":[12,14,25,26,33,37,41,42,45,45,46,47,18],
 "seat":1,"opponent_discards":[[19,29],[],[],[]],"opponent_riichi":[true,false,false,false],
 "dora_indicators":[19],"wall_left":30,"offered_tile":45}
""");
        assertEquals("pass", RiichiHeuristic.choose(view).get("action_type").getAsString());
        var locked =
                sample(
                        """
{"actions":["cut","angang"],"hand":[11,11,11,21,22,23,34,35,36,46,46,46,45,11],
 "seat":1,"opponent_discards":[[],[],[],[]],"opponent_riichi":[true,true,false,false],
 "kong_candidates":{"angang":[11]},"wall_left":40}
""");
        assertEquals("cut", RiichiHeuristic.choose(locked).get("action_type").getAsString());
        locked.getAsJsonArray("opponent_riichi").set(0, new com.google.gson.JsonPrimitive(false));
        assertEquals("angang", RiichiHeuristic.choose(locked).get("action_type").getAsString());
    }
}
