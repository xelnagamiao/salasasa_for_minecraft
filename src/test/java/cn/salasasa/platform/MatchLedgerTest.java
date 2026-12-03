package cn.salasasa.platform;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.*;

import org.junit.jupiter.api.Test;

import java.util.List;

class MatchLedgerTest {
    private JsonObject obj(String s) {
        return JsonParser.parseString(s).getAsJsonObject();
    }

    private JsonObject snapshot(int round, int rotation, boolean scored) {
        var game = obj("{'gamestate_id':'unique','room_type':'custom','players_info':[]}");
        game.addProperty("current_round", round);
        for (int i = 0; i < 4; i++) {
            var p = obj("{'username':'duplicate','score_history':[],'round_number_history':[]}");
            p.addProperty("user_id", 101 + i);
            p.addProperty("player_index", (i + rotation) % 4);
            p.addProperty("original_player_index", i);
            p.addProperty("score", scored ? i : 0);
            if (scored) {
                p.getAsJsonArray("score_history").add("+" + i);
                p.getAsJsonArray("round_number_history").add(1);
            }
            game.getAsJsonArray("players_info").add(p);
        }
        var packet = new JsonObject();
        packet.add("game_info", game);
        return packet;
    }

    @Test
    void reconcilesResultsAcrossRotationReplayAndReconnect() {
        var l = new MatchLedger();
        l.accept(snapshot(1, 0, false));
        var result =
                obj(
                        "{'show_result_info':{'action_tick':88,'hu_fan':['平和'],'player_to_score':{'0':0,'1':1,'2':2,'3':3},'score_changes':{'0':0,'1':1,'2':2,'3':3}}}");
        l.accept(result);
        l.accept(result);
        assertEquals(1, l.hands().size());
        l.accept(snapshot(2, 2, true));
        assertEquals("平和", l.hands().getFirst().description());
        l.accept(obj("{'refresh_player_tag_list_info':{'player_to_score':{'0':100}}}"));
        assertEquals(100, l.players().get(2).score());
        assertEquals(102, l.players().get(1).uid());
        var rejoined = new MatchLedger();
        rejoined.accept(snapshot(2, 2, true));
        assertEquals(List.of(0, 1, 2, 3), rejoined.hands().getFirst().deltas());
        assertEquals(1, rejoined.hands().getFirst().round());
    }

    @Test
    void restoresPendingResultWithoutDuplicatingScoreHistory() {
        var l = new MatchLedger();
        var p = snapshot(1, 0, true);
        var replay =
                obj(
                        "{'show_result_info':{'action_tick':88,'hu_fan':['平和'],'score_changes':{'0':0,'1':1,'2':2,'3':3}}}");
        var arr = new JsonArray();
        arr.add(replay);
        p.add("settlement_restore", arr);
        l.accept(p);
        l.accept(replay);
        assertEquals(1, l.hands().size());
        assertEquals("平和", l.hands().getFirst().description());
    }

    @Test
    void routesSeatAndSpectatorOperations() {
        assertEquals(
                "room/add_smart_bot",
                SalasasaProtocol.addBot("42", 3, 2).get("type").getAsString());
        assertEquals(3, SalasasaProtocol.kick("42", 3, 0).get("seat_index").getAsInt());
        assertEquals(
                "id-v1",
                SalasasaProtocol.transferHost("42", "id-v1", 123, 4)
                        .get("instance_id")
                        .getAsString());
        assertEquals(
                "gamestate/vote_resume",
                SalasasaProtocol.vote("42", "resume").get("type").getAsString());
        assertEquals("agree", SalasasaProtocol.vote("42", "agree").get("vote").getAsString());
        assertThrows(
                IllegalArgumentException.class, () -> SalasasaProtocol.vote("42", "admin_pause"));
        assertEquals(
                "request",
                SalasasaProtocol.profile(301, "request").get("data_request_id").getAsString());
    }
}
