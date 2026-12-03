package cn.salasasa.platform;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BoardPerspectiveTest {
    @Test void snapshotsWithHiddenOrIncompleteRowsUseTheExplicitOrLastKnownSeat() {
        var packet = com.google.gson.JsonParser.parseString("""
                {"view_player_index":3,"game_info":{"view_player_index":4,"players_info":[
                  null,{"player_index":-1},{"player_index":5},{"player_index":"unknown"},
                  {"player_index":0,"hand_tiles":"hidden"},
                  {"player_index":1,"original_player_index":2},
                  {"player_index":2,"hand_tiles":[null,"?",0]},
                  {"player_index":3,"hand_tiles":[]}]}}
                """).getAsJsonObject();
        assertEquals(3, BoardPerspective.resolve(packet,0,2,0));
        packet.addProperty("view_player_index",5);
        assertEquals(1, BoardPerspective.resolve(packet,0,2,0));
        assertEquals(0, BoardPerspective.resolve(packet,0,-1,-1));
        packet.add("view_player_index",new JsonArray());
        assertEquals(3, BoardPerspective.resolve(packet,0,-1,4));
    }

    @Test void paddedHiddenHandsCannotStealTheActivePlayersSeat() {
        for (int view=0; view<4; view++) {
            var message = new JsonObject();
            var game = new JsonObject();
            var rows = new JsonArray();
            message.add("game_info", game);
            game.add("players_info", rows);
            for (int i=0; i<4; i++) {
                var p = new JsonObject();
                p.addProperty("player_index", i);
                p.addProperty("original_player_index", (i+1)%4);
                p.addProperty("user_id", 101+i);
                var hand = new JsonArray();
                for (int n=0; n<13; n++) hand.add(i==view ? 23 : 0);
                p.add("hand_tiles",hand);
                rows.add(p);
            }
            assertEquals(view, BoardPerspective.resolve(message,0,-1,3));
            int next = (view+1)%4;
            rows.get(next).getAsJsonObject().getAsJsonArray("hand_tiles").set(2, new com.google.gson.JsonPrimitive(18));
            assertEquals(view, BoardPerspective.resolve(message,101+view,-1,next));
            assertEquals(view, BoardPerspective.resolve(message,0,(view+1)%4,next));
            message.addProperty("view_player_index",next);
            assertEquals(next, BoardPerspective.resolve(message,0,-1,view));
            game.addProperty("view_player_index",view);
            assertEquals(view, BoardPerspective.resolve(message,0,-1,next));
        }
    }

    @Test void stickerNumbersMatchTheUnityNames() {
        for (int n=1; n<=9; n++) {
            assertEquals(n,TurtleSticker.number("turtle/"+n));
            assertEquals(n,TurtleSticker.number("guigui/"+n));
            assertEquals("turtle/"+n,TurtleSticker.request("room", n).get("sticker").getAsString());
        }
        for (String malformed : List.of("turtle/0","turtle/10","turtle/x","guigui","other/2","turtle/../1"))
            assertEquals(0,TurtleSticker.number(malformed));
        for (int invalid : List.of(0,10))
            assertThrows(IllegalArgumentException.class, () -> TurtleSticker.request("room", invalid));
    }
}
