package cn.salasasa.platform;

import com.google.gson.JsonParser;
import cn.satori.mahjong.protocol.TableOrientation;
import org.junit.jupiter.api.Test;
import java.util.Set;
import java.util.stream.Collectors;
import static org.junit.jupiter.api.Assertions.*;

class RankedRuleParityTest {
    @Test void finalRatingsUseThePlatformsSavedDeltas() {
        var elo = JsonParser.parseString("""
                {"rating_rule":"qingque","rating_completed_hands":7,"elo_delta":-3.25,"pt":0}
                """).getAsJsonObject();
        var grade = JsonParser.parseString("""
                {"rating_system":"grade","rating_pt":25.5,"pt":25}
                """).getAsJsonObject();
        assertEquals("-3.25 Elo", RankedSettlement.ratingText(elo, true));
        assertEquals("+25.50 PT", RankedSettlement.ratingText(grade, true));
        assertEquals("– PT", RankedSettlement.ratingText(
                JsonParser.parseString("{\"rating_status\":\"missing\"}").getAsJsonObject(), true));
    }

    @Test void platformQueuesKeepTheirRatingIdentityAndMembership() {
        var counts = RankedQueues.ALL.values().stream().collect(Collectors.groupingBy(
                RankedQueues.Queue::ratingRule, Collectors.counting()));
        assertEquals(31, RankedQueues.ALL.size());
        assertEquals(Set.of("guobiao", "riichi", "riichi_sanma", "qingque", "hongque", "sichuan",
                "sichuan_doubles", "sichuan_xueliu_exchange"), counts.keySet());
        assertEquals(12L, counts.get("guobiao"));
        assertEquals(6L, counts.get("riichi_sanma"));
        assertEquals(6L, counts.get("riichi"));
        assertEquals(2L, counts.get("hongque"));
        assertEquals(2L, counts.get("qingque"));
        var doubles = RankedQueues.ALL.get(RankedQueues.DOUBLES);
        assertEquals(2, doubles.partySize());
        assertEquals(4, doubles.players());
        assertEquals(8, doubles.hands());
        assertEquals("other", RankedQueues.group("sichuan_xueliu_exchange_elo_quanzhuang"));
        for (int viewer = 0; viewer < 3; viewer++) {
            assertEquals(0, TableOrientation.relativeSeat(viewer, viewer, 3));
            assertEquals(1, TableOrientation.relativeSeat(viewer, (viewer + 1) % 3, 3));
            assertEquals(3, TableOrientation.relativeSeat(viewer, (viewer + 2) % 3, 3));
        }
    }

    @Test void hongqueSnapshotNeverDecodesOpponentHandAndRestoresReplacementCount() {
        var state = JsonParser.parseString("""
                {"you":1,"sync_mode":"reconnect","pending_draw":{"player":1,"tile":"AY3"},
                 "hand":["GX5","AY3"],"players":[
                   {"index":0,"username":"Hidden","hand_count":11,"hand":["AX2"],"supplements":1},
                   {"index":1,"username":"You","hand_count":2,"supplements":2,
                    "melds":[{"claimed_tile":"AX1","tiles":["AX1","AY1","BX1"]}]}]}
                """).getAsJsonObject();
        var game = HongqueWire.snapshot("game", state);
        var players = game.getAsJsonArray("players_info");
        assertEquals(3, game.get("replacement_draws").getAsInt());
        assertFalse(players.get(0).getAsJsonObject().has("hand_tiles"));
        assertEquals(11, players.get(0).getAsJsonObject().get("hand_tiles_count").getAsInt());
        var self = players.get(1).getAsJsonObject();
        assertTrue(self.get("has_draw_slot").getAsBoolean());
        assertEquals("[1125,1013]", self.get("hand_tiles").toString());
        assertEquals("[[1,1001,0,1011,0,1021]]", self.get("combination_mask").toString());
        assertEquals("gamestate/hongque/action", HongqueWire.action("game", 42, "claim", null, "choice", null).get("type").getAsString());
        assertEquals("result", HongqueWire.action("game", 42, "ready", null, null, "result").get("settlement_id").getAsString());
    }

    @Test void everyHongqueFaceMapsToItsPackagedTexture() {
        int faces = 0;
        for (int id = 1000; id < 1150; id++) {
            String code = HongqueTiles.code(id);
            if (code == null) continue;
            faces++;
            assertEquals(id, HongqueTiles.id(code));
            assertNotNull(getClass().getResource("/assets/satori_mahjong/" + HongqueTiles.texture(id)), code);
        }
        assertEquals(135, faces);
        assertEquals(0, HongqueTiles.id("AX0"));
    }

    @Test void hongqueReplayExtendsTheRecordedMeldAndConsumesEveryAddedTile() {
        var record = JsonParser.parseString("""
                {"game_title":{"rule":"hongque","sub_rule":"hongque/v1.6","player_count":4},"game_round":{
                   "round_index_0":{"p0_tiles":[1001,1002,1003,1004,1005,1006,1007,1008,1009,1011,1012,1013],
                    "p1_tiles":[1021,1031,1041,1029,1049,1069,1089,1109,1129,1139,1149],
                    "p2_tiles":[],"p3_tiles":[],"tiles_list":[1051,1059],
                    "action_ticks":[["c",1001,"F"],["p",1001,1,1021,1031],["bd",1051,1],
                                    ["jg",1051,"T",0,[1051,1041]],["c",1029,"F"]]}}}
                """).getAsJsonObject();
        var table = new RecordedTable("fixture", record);
        var opening = table.frame(0, 0, 0).getAsJsonObject("game_info").getAsJsonArray("players_info");
        assertTrue(opening.get(0).getAsJsonObject().get("has_draw_slot").getAsBoolean());
        var after = table.frame(0, 5, 1).getAsJsonObject("game_info").getAsJsonArray("players_info");
        assertTrue(after.get(0).getAsJsonObject().getAsJsonArray("discard_tiles").isEmpty());
        var claimant = after.get(1).getAsJsonObject();
        assertEquals("[[1,1001,0,1021,0,1031,0,1051,0,1041]]", claimant.get("combination_mask").toString());
        assertEquals("[1049,1069,1089,1109,1129,1139,1149]", claimant.get("hand_tiles").toString());
        assertEquals("[1029]", claimant.get("discard_tiles").toString());
    }
}
