package cn.salasasa.platform;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.*;
import cn.satori.mahjong.protocol.SalasasaTableLayout;
import java.util.List;
import org.junit.jupiter.api.Test;

class RecordedTableTest {
  @Test
  void claimedOriginFollowsTheExactRiverEntryAndSurvivesKongAndSeek() {
    var payload = JsonParser.parseString("""
      {"game_title":{"rule":"guobiao","sub_rule":"guobiao/standard"},
       "game_round":{"round_index_0":{"seats":[0,1,2,3],"start_player_index":0,
         "p0_tiles":[11,12],"p1_tiles":[15,15,15,27],"p2_tiles":[27,27],"p3_tiles":[],
         "action_ticks":[["d",15],["c",15,"T"],["p",15,1,15,15],["jg",15,"F"],
                         ["c",27,"F"],["p",27,2,27,27]]}}}
      """).getAsJsonObject();
    var record = new RecordedTable("origin", payload);
    for (int n : new int[] {3, 4, 6, 2, 6}) {
      var players = info(record, 0, n).getAsJsonArray("players_info");
      assertEquals(n == 2 ? "[true]" : "[]", players.get(0).getAsJsonObject().get("discard_moqie_flags").toString());
      assertEquals(n == 2 ? "[]" : "[true]", players.get(1).getAsJsonObject().get("combination_moqie_flags").toString());
      assertEquals(n == 6 ? "[false]" : "[]", players.get(2).getAsJsonObject().get("combination_moqie_flags").toString());
    }
  }

  @Test
  void calledKeyUsesReversedPhysicalSlotsAndIgnoresTheStack() {
    assertEquals("meld-2-1-2", SalasasaTableLayout.claimedMeldKey(2, 1, List.of(1, 105, 0, 14, 0, 13)));
    assertEquals("meld-0-0-1", SalasasaTableLayout.claimedMeldKey(0, 0, List.of(0, 15, 3, 15, 1, 105, 0, 15)));
    assertEquals("meld-1-2-0", SalasasaTableLayout.claimedMeldKey(1, 2, List.of(0, 15, 0, 15, 1, 15, 4, 0)));
    assertNull(SalasasaTableLayout.claimedMeldKey(0, 0, List.of(2, 15, 2, 15, 2, 15, 2, 15)));
  }

  @Test
  void wuhanRecordUsesTheSameWallCountThroughTheIndicatorKongAndSeaBottom() {
    var data = JsonParser.parseString("""
        {"game_title":{"rule":"wuhan","sub_rule":"wuhan/mil2025"},"game_round":{"round_index_0":{
          "p0_tiles":[11],"p1_tiles":[],"p2_tiles":[],"p3_tiles":[],
          "tiles_list":[12,13,14,15,16,17,18,19,21,22,23,24,25,26,27,28],
          "wuhan_info":{"skins":[45],"sea":false},"action_ticks":[["wuhan","indicator",12],
          ["wuhan","state",{"indicator":12,"joker":13,"skins":[11,12,45],"sea":false}],
          ["gd",27],["wuhan","sea",14],["d",13],["d",14],["d",15],["d",16]]}}}
        """).getAsJsonObject();
    var record = new RecordedTable("wuhan", data);
    int[] remaining = {6, 5, 5, 5, 4, 3, 2, 1, 0};
    for (int i = 0; i < remaining.length; i++)
      assertEquals(remaining[i], record.frame(0, i, 0).getAsJsonObject("game_info").get("tile_count").getAsInt());
    var mid = record.frame(0, 2, 0).getAsJsonObject("game_info").getAsJsonObject("wuhan_info");
    assertEquals(List.of(13), RegionalGamePackets.jokerFaces("wuhan", mid));
  }

  @Test
  void hongqueReplayAnnouncesUnexecutedClaimsWithoutChangingTheTable() {
    var data = JsonParser.parseString("""
        {"game_title":{"rule":"hongque","sub_rule":"hongque/v1.6"},"game_round":{"round_index_0":{
          "p0_tiles":[1003],"p1_tiles":[1001,1002],"p2_tiles":[],"p3_tiles":[1006,1009],
          "tiles_list":[1045,1059],"action_ticks":[["c",1003,"F"],["ca",3,"chi_third",1003],
          ["cl",1003,1,1001,1002],["bd",1045,1]]}}}
        """).getAsJsonObject();
    var table = new RecordedTable("tactical", data);
    assertEquals(table.frame(0, 1, 0).getAsJsonObject("game_info").get("players_info"),
            table.frame(0, 2, 0).getAsJsonObject("game_info").get("players_info"));
    assertEquals(new RecordedTable.ActionCue(3, "chi_third", "call.chi"), table.actionCue(0, 2, 1).orElseThrow());
    assertEquals(new RecordedTable.ActionCue(1, "cl", "call.chi"), table.actionCue(0, 3, 1).orElseThrow());
    assertEquals(new RecordedTable.ActionCue(1, "bd", "call.bupai"), table.actionCue(0, 4, 1).orElseThrow());
  }

  private static final String HEADER =
      """
      {"round_index":0,"current_round":1,"seats":[2,1,0,3],"p0_tiles":[13,14],"p1_tiles":[11,11],
       "p2_tiles":[11,19],"p3_tiles":[22],"tiles_list":[17,29],"start_player_index":2,
       "action_ticks":[["c",11,"F"],["p",11,1,11,11]]}
      """;

  private static RecordedTable sample() {
    var round = new JsonObject();
    round.add("round_index_0", JsonParser.parseString(HEADER));
    var root = new JsonObject();
    root.add(
        "game_title",
        JsonParser.parseString(
            """
{"rule":"guobiao","sub_rule":"guobiao/standard","p0_name":"A","p1_name":"B","p2_name":"C","p3_name":"D"}
"""));
    root.add("game_round", round);
    return new RecordedTable("room", root);
  }

  @Test
  void claimedTilesKeepTheirSourceAndTheAddedKongStacksAtThatSourceEvenAfterSeekingBack() {
    for (int source : List.of(1, 2, 3)) {
      for (String call : List.of("p", "g", "cl", "cm", "cr")) {
        var round = new JsonObject();
        round.addProperty("start_player_index", source);
        round.add("p0_tiles", JsonParser.parseString("[13,14,15,15,15,16,17]"));
        for (int seat=1;seat<4;seat++) round.add("p"+seat+"_tiles", JsonParser.parseString("[15]"));
        var action = switch (call) {
          case "g" -> "[\"g\",15,0,15,15,15]";
          case "cl" -> "[\"cl\",15,0,13,14]";
          case "cm" -> "[\"cm\",15,0,14,16]";
          case "cr" -> "[\"cr\",15,0,16,17]";
          default -> "[\"p\",15,0,15,15]";
        };
        round.add("action_ticks", JsonParser.parseString("[[\"c\",15,\"F\"],"+action
            +(call.equals("p") ? ",[\"d\",105],[\"jg\",15,\"T\",105]" : "")+"]"));
        var rounds = new JsonObject();
        rounds.add("round_index_0", round);
        var data = new JsonObject();
        data.add("game_title", JsonParser.parseString("{\"rule\":\"riichi\",\"sub_rule\":\"riichi/standard\"}"));
        data.add("game_round", rounds);
        var record = new RecordedTable("claim",data);
        var base = firstMeld(record,2);
        int claimed = 2 * (source == 3 ? 0 : source == 2 ? 1 : call.equals("g") ? 3 : 2);
        assertEquals(1,base.get(claimed).getAsInt(), call + " source " + source);
        if (call.equals("p")) {
          var added = firstMeld(record,4);
          assertEquals(3, added.get(claimed).getAsInt());
          assertEquals(105, added.get(claimed+1).getAsInt());
          assertEquals(1, added.get(claimed+2).getAsInt());
          assertEquals(15, added.get(claimed+3).getAsInt());
          assertEquals(base, firstMeld(record,2));
          assertEquals(added, firstMeld(record,4));
        }
      }
    }
  }

  private static JsonArray firstMeld(RecordedTable record, int step) {
    return record.frame(0,step,0).getAsJsonObject("game_info").getAsJsonArray("players_info")
        .get(0).getAsJsonObject().getAsJsonArray("combination_mask").get(0).getAsJsonArray();
  }

  @Test
  void delayedSettlementsRefundsAndRevealsSurviveSeekingAndChangingSeats() {
    var data = JsonParser.parseString("""
        {"game_title":{"rule":"sichuan","sub_rule":"sichuan/xuezhan_exchange","p0_uid":101},
         "game_round":{"1":{"seats":[2,3,0,1],"p0_tiles":[],"p1_tiles":[],"p2_tiles":[],"p3_tiles":[],
         "dingque_suits":{"0":1,"1":2,"2":3,"3":2},
         "action_ticks":[["blood","settle_hu","hu_first",1,2,[],[0,6,0,-6],1],
                         ["liuju","chajiao",3,"not_ready","[]",[2,2,2,-6],0],
                         ["liuju","settle_gang",[0,4,-4,0],[]],
                         ["liuju","cha_refund",[0,-4,4,0],1],
                         ["gr","gs",-6,2,2,2],
                         ["liuju","reveal_hu","{\\"2\\":[15,105]}"],
                         ["liuju","final",[-4,10,4,-10]],["end"]]},
         "2":{"seats":[1,2,3,0],"p0_tiles":[],"p1_tiles":[],"p2_tiles":[],"p3_tiles":[],
         "action_ticks":[]}}}
        """).getAsJsonObject();
    var record = new RecordedTable("sichuan", data);
    assertEquals(List.of(0,-6,0,6), scores(record,0,1));
    assertEquals(List.of(-2,-12,2,12), scores(record,0,3));
    assertEquals(List.of(2,-12,2,8), scores(record,0,4));
    assertEquals(List.of(4,-10,-4,10), scores(record,0,5));
    var player = info(record,0,6).getAsJsonArray("players_info").get(0).getAsJsonObject();
    assertEquals(2,player.get("player_index").getAsInt());
    assertEquals(101,player.get("user_id").getAsInt());
    assertEquals(3,player.get("dingque_suit").getAsInt());
    assertEquals("[15,105]",player.get("hand_tiles").toString());
    assertEquals(List.of(4,-10,-4,10), scores(record,0,7));
    assertEquals(List.of(4,-10,-4,10), scores(record,1,0));
    assertEquals(List.of(0,-6,0,6), scores(record,0,1));
  }

  @Test
  void finalDepositsOnlyApplyAtTheLastEndAndWrongWinsRestoreOpeningSticks() {
    var data = JsonParser.parseString("""
        {"game_title":{"rule":"riichi","sub_rule":"riichi/standard","starting_score":25000,
          "riichi_final_scores":[26600,25400,24000,24000],"riichi_final_sticks":0},
         "game_round":{"1":{"seats":[3,0,1,2],"p0_tiles":[],"p1_tiles":[],"p2_tiles":[],"p3_tiles":[],
           "riichi":{"riichi_sticks":1,"dora_marker":23},"action_ticks":[["riichi",0,1],
           ["hu_riichi",0,"hu_first",0,30,["错和"],[1000,0,0,0],[],[],0,0,0],
           ["ryuukyoku",[1,0,0,0],[3000,-1000,-1000,-1000],"exhaustive"],["end"]]},
         "2":{"seats":[2,3,0,1],"p0_tiles":[],"p1_tiles":[],"p2_tiles":[],"p3_tiles":[],
              "riichi":{"riichi_sticks":1},"action_ticks":[["end"]]}}}
        """).getAsJsonObject();
    var record = new RecordedTable("riichi",data);
    assertEquals(2,info(record,0,1).get("riichi_sticks").getAsInt());
    assertEquals(1,info(record,0,2).get("riichi_sticks").getAsInt());
    assertFalse(info(record,0,2).getAsJsonArray("players_info").get(1).getAsJsonObject().get("is_hu").getAsBoolean());
    assertEquals("[23]",info(record,0,2).get("dora_indicators").toString());
    assertEquals(List.of(24000,28000,24000,24000),scores(record,0,4));
    assertEquals(scores(record,0,4),scores(record,1,0));
    assertEquals(List.of(26600,25400,24000,24000),scores(record,1,1));
    assertEquals(0,info(record,1,1).get("riichi_sticks").getAsInt());
    assertEquals(1,info(record,1,0).get("riichi_sticks").getAsInt());
  }

  @Test
  void robbedRedAddedKongLeavesOriginalPonAndMovesTheExactWinningTile() {
    var data = JsonParser.parseString("""
        {"game_title":{"rule":"riichi","sub_rule":"riichi/standard"},"game_round":{"1":{
        "start_player_index":2,"p0_tiles":[35,35],"p1_tiles":[12,13],"p2_tiles":[35],"p3_tiles":[],
        "action_ticks":[["c",35,"F"],["p",35,0,35,35],["d",305],["rk",0,305,1,"jiagang",[35,35,35]],
         ["hu_riichi",1,"hu_first",3,40,["枪杠"],[-5200,5200,0,0],[],[],0,0,0]]}}}
        """).getAsJsonObject();
    var record = new RecordedTable("red",data);
    var players = info(record,0,5).getAsJsonArray("players_info");
    assertEquals("[[0,35,1,35,0,35]]",players.get(0).getAsJsonObject().get("combination_mask").toString());
    assertEquals("[]",players.get(0).getAsJsonObject().get("hand_tiles").toString());
    assertEquals("[12,13,305]",players.get(1).getAsJsonObject().get("hand_tiles").toString());
    assertEquals("[305]",info(record,0,3).getAsJsonArray("players_info").get(0).getAsJsonObject().get("hand_tiles").toString());
    var ticks = data.getAsJsonObject("game_round").getAsJsonObject("1").getAsJsonArray("action_ticks");
    ticks.remove(4);
    ticks.set(3,JsonParser.parseString("[\"jg\",35,\"T\",305]"));
    assertEquals("[0,35,3,305,1,35,0,35]",firstMeld(new RecordedTable("red",data),4).toString());
  }

  private static JsonObject info(RecordedTable record, int round, int step) {
    return record.frame(round,step,0).getAsJsonObject("game_info");
  }

  private static List<Integer> scores(RecordedTable record, int round, int step) {
    return info(record,round,step).getAsJsonArray("players_info").asList().stream()
        .map(row -> row.getAsJsonObject().get("score").getAsInt()).toList();
  }

  @Test
  void playerPerspectiveAndDrawnDiscardFlagsFollowTheRound() {
    var game = sample();
    assertEquals("A", game.playerName(0));
    assertEquals(2, game.playerSeat(0, 0));
    var beforeCall = game.frame(0, 1, 2).getAsJsonObject("game_info").getAsJsonArray("players_info");
    assertFalse(beforeCall.get(0).getAsJsonObject().getAsJsonArray("discard_moqie_flags").get(0).getAsBoolean());
    var afterCall = game.frame(0, 2, 2).getAsJsonObject("game_info").getAsJsonArray("players_info");
    assertTrue(afterCall.get(0).getAsJsonObject().getAsJsonArray("discard_moqie_flags").isEmpty());
    game.update(JsonParser.parseString("""
        [{"type":"ticks","round_index":0,"new_ticks":[["d",29],["c",29,"T"]]}]
        """).getAsJsonArray());
    var afterDraw = game.frame(0, 4, 1).getAsJsonObject("game_info").getAsJsonArray("players_info");
    assertTrue(afterDraw.get(1).getAsJsonObject().getAsJsonArray("discard_moqie_flags").get(0).getAsBoolean());
  }

  @Test
  void sichuanWithoutBloodBattleKeepsWinningTileInTheHand() {
    var root = new JsonObject();
    root.add("game_title", JsonParser.parseString(
        "{\"rule\":\"sichuan\",\"sub_rule\":\"sichuan/standard\",\"blood_battle\":false}"));
    var round = JsonParser.parseString(HEADER).getAsJsonObject();
    round.add("action_ticks", JsonParser.parseString("[[\"hu_self\",2,1,[],[0,0,0,0],19]]"));
    var rounds = new JsonObject();
    rounds.add("round_index_0", round);
    root.add("game_round", rounds);
    var rows = new RecordedTable("normal", root).frame(0, 1, 2).getAsJsonObject("game_info")
        .getAsJsonArray("players_info");
    var winner = rows.get(0).getAsJsonObject();
    assertEquals(2, winner.getAsJsonArray("hand_tiles").size());
    assertTrue(winner.getAsJsonArray("huapai_list").isEmpty());
  }

  @Test
  void aCalledDiscardMovesToTheMeldAndCanBeRewound() {
    var game = sample();
    var frame = game.frame(0, 2, 3).getAsJsonObject("game_info");
    var rows = frame.getAsJsonArray("players_info");
    assertEquals(3, frame.get("view_player_index").getAsInt());
    assertEquals(2, rows.get(0).getAsJsonObject().get("player_index").getAsInt());
    assertEquals("A", rows.get(0).getAsJsonObject().get("username").getAsString());
    assertEquals(0, rows.get(0).getAsJsonObject().getAsJsonArray("discard_tiles").size());
    assertEquals(
        6,
        rows.get(1)
            .getAsJsonObject()
            .getAsJsonArray("combination_mask")
            .get(0)
            .getAsJsonArray()
            .size());
    assertEquals(
        1,
        game.frame(0, 1, 0)
            .getAsJsonObject("game_info")
            .getAsJsonArray("players_info")
            .get(0)
            .getAsJsonObject()
            .getAsJsonArray("discard_tiles")
            .size());
  }

  @Test
  void spectatorChangesExtendTheSameReleasedTimeline() {
    var game = sample();
    game.update(
        JsonParser.parseString(
                """
                [{"type":"ticks","round_index":0,"new_ticks":[["d",29],["c",29,"T"]]}]
                """)
            .getAsJsonArray());
    assertEquals(4, game.steps(0));
    assertEquals(
        1,
        game.frame(0, 4, 1)
            .getAsJsonObject("game_info")
            .getAsJsonArray("players_info")
            .get(1)
            .getAsJsonObject()
            .getAsJsonArray("discard_tiles")
            .size());
    var added = new JsonObject();
    added.addProperty("type", "new_round");
    added.addProperty("round_index", 1);
    added.add("round_data", JsonParser.parseString(HEADER));
    var updates = new JsonArray();
    updates.add(added);
    game.update(updates);
    assertEquals(2, game.roundCount());
    assertEquals(2, game.steps(1));
  }
}
