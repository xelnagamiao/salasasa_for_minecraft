package cn.salasasa.local.bot;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.*;

import org.junit.jupiter.api.Test;

class RiichiEfficiencyTest {
    @Test
    void normalBotAcceptsAnkanWithoutLossAndMinkanWhichImprovesLiveAcceptance() {
        var self =
                sample(
                        """
{"actions":["cut","angang"],"hand":[11,11,11,21,22,23,34,35,36,46,46,46,45,11],
 "kong_candidates":{"angang":[11]},"has_draw_slot":true}
""");
        var concealed = RiichiEfficiency.choose(self);
        assertEquals("angang", action(concealed));
        assertEquals(11, concealed.get("TileId").getAsInt());
        var call =
                sample(
                        """
                        {"actions":["pass","gang"],"hand":[13,13,13,11,12,21,22,23,45,45,45,29,29],
                         "offered_tile":13,"visible":[13]}
                        """);
        assertEquals("gang", action(RiichiEfficiency.choose(call)));
    }

    private static JsonObject sample(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    private static String action(JsonObject answer) {
        return answer.get("action_type").getAsString();
    }

    @Test
    void bothBotsOpenTwoSidedChisForAKnownYakuAndPromoteTheirDragonPon() {
        var chi =
                sample(
                        """
{"seat":1,"actions":["pass","chi_left"],"offered_tile":15,"hand":[13,14,25,26,31,32,33,45,45,45,28,28,29],
 "opponent_discards":[[],[],[],[]],"opponent_riichi":[false,false,false,false],"wall_left":40}
""");
        assertEquals("chi_left", action(RiichiEfficiency.choose(chi)));
        assertEquals("chi_left", action(RiichiHeuristic.choose(chi)));
        chi.getAsJsonArray("actions").set(1, new JsonPrimitive("chi_right"));
        chi.getAsJsonArray("hand").set(0, new JsonPrimitive(16));
        chi.getAsJsonArray("hand").set(1, new JsonPrimitive(17));
        assertEquals("chi_right", action(RiichiEfficiency.choose(chi)));
        assertEquals("chi_right", action(RiichiHeuristic.choose(chi)));
        var kan =
                sample(
                        """
{"seat":1,"actions":["cut","jiagang"],"hand":[11,12,13,25,26,27,31,32,28,28,45],
 "melds":[[1,45,0,45,0,45]],"visible":[45,45,45],"kong_candidates":{"jiagang":[45]},"wall_left":40}
""");
        for (var result :
                java.util.List.of(RiichiEfficiency.choose(kan), RiichiHeuristic.choose(kan))) {
            assertEquals("jiagang", action(result));
            assertEquals(45, result.get("TileId").getAsInt());
        }
    }

    @Test
    void ordinaryBotCannotRonInFuritenButCanTsumoAndPrefersRiichiOverAnkan() {
        var claim =
                sample(
                        """
{"hand":[11,12,13,21,22,23,31,32,33,41,41,41,45],"seat":1,"furiten":true,"legal_win":true,
 "actions":["hu_first","pass"],"offered_tile":45}
""");
        assertEquals("pass", action(RiichiEfficiency.choose(claim)));
        claim.getAsJsonArray("actions").set(0, new JsonPrimitive("hu_self"));
        assertEquals("hu_self", action(RiichiEfficiency.choose(claim)));
        var cut =
                sample(
                        """
{"actions":["riichi_cut","cut","angang"],"hand":[11,11,11,21,22,23,34,35,36,46,46,46,45,11],
 "riichi_candidate_cuts":[45],"riichi_waits":{"45":[11]},"kong_candidates":{"angang":[11]},"has_draw_slot":true}
""");
        var result = RiichiEfficiency.choose(cut);
        assertEquals("riichi_cut", action(result));
        assertEquals(12, result.get("cutIndex").getAsInt());
        assertFalse(result.get("cutClass").getAsBoolean());
    }

    @Test
    void openHandMustKeepAnAttainableYakuAndRespectKuikaeAndDrawSlot() {
        var claim =
                sample(
                        """
{"actions":["chi_left","pass"],"hand":[13,14,25,26,31,32,33,41,41,41,28,28,29],"offered_tile":15,
 "round_wind":1,"seat":2,"open_tanyao":false}
""");
        assertEquals("pass", action(RiichiEfficiency.choose(claim)));
        var forced =
                sample(
                        """
{"actions":["cut"],"hand":[105,15,19,21,22,23,34,35,36,46,46],"legal_discards":[46],
 "melds":[[1,15,0,13,0,14]],"has_draw_slot":false}
""");
        var result = RiichiEfficiency.choose(forced);
        assertEquals(46, result.get("TileId").getAsInt());
        assertFalse(result.get("cutClass").getAsBoolean());
    }
}
