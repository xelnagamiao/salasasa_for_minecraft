package cn.salasasa.platform;

import com.google.gson.JsonObject;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LobbyRulesTest {
    @Test void publishedTableUsesItsSavedSettingsAndCompletesPartialPresets() {
        var settings = new JsonObject();
        settings.addProperty("game_round", 4);
        settings.addProperty("round_timer", 35);
        settings.addProperty("sub_rule", "other");
        var details = new JsonObject();
        details.addProperty("open_tanyao", false);
        settings.add("detailed_config", details);
        var room = LobbyRules.tableConfig("majsoul", settings);
        assertEquals(4, room.get("gameround").getAsInt());
        assertEquals(35, room.get("roundTimerValue").getAsInt());
        assertEquals("riichi/standard", room.get("sub_rule").getAsString());
        assertEquals(LobbyRules.riichiOptions().size(), room.getAsJsonObject("detailed_config").size());
        assertFalse(room.getAsJsonObject("detailed_config").get("open_tanyao").getAsBoolean());
        assertTrue(settings.has("game_round"));
    }
    @Test void offeredPresetsCarryAllPlatformOptionsAndReturnFreshCopies() {
        var options=LobbyRules.riichiOptions();
        assertEquals(52,options.size());
        for(String id:Set.of("majsoul","tenhou")) {
            var first=LobbyRules.createRiichi("桌",id);
            var values=first.getAsJsonObject("detailed_config");
            for(var raw:options) {
                var option=raw.getAsJsonObject();
                var key=option.get("key").getAsString();
                assertTrue(option.getAsJsonArray("values").contains(values.get(key)),key);
            }
            values.remove("open_tanyao");
            assertTrue(LobbyRules.createRiichi("桌",id).getAsJsonObject("detailed_config").has("open_tanyao"));
        }
    }

    @Test void filterRejectsUnsupportedSubrulesPlayerCountsAndDuplicateMatches() {
        JsonObject room=new JsonObject();
        room.addProperty("room_rule","riichi");
        room.addProperty("sub_rule","riichi/standard");
        room.addProperty("max_player",4);
        assertTrue(LobbyRules.supported(room));
        room.addProperty("sub_rule","riichi/sanma");
        assertFalse(LobbyRules.supported(room));
        room.addProperty("max_player",3);
        assertTrue(LobbyRules.supported(room));
        room.addProperty("room_rule","guobiao");
        room.addProperty("sub_rule","guobiao/standard");
        room.addProperty("max_player",3);
        assertFalse(LobbyRules.supported(room));
        room.addProperty("max_player",4);
        room.addProperty("is_duplicate",true);
        assertFalse(LobbyRules.supported(room));
    }

    @Test void nationalQueuesHaveAllNineTierAndLengthCombinations() {
        for(var tier:Set.of("beginner","intermediate","advanced"))
            for(var length:Set.of("dongfeng","banzhuang","quanzhuang")) {
                assertEquals(tier+"_"+length,SalasasaProtocol.ranked(tier,length).get("queue_type").getAsString());
                assertEquals("guobiao/standard",LobbyRules.createGuobiao("桌",tier,length).get("sub_rule").getAsString());
            }
    }

    @Test void sichuanPresetsUseTheNativeRoomAndActionRoutes() {
        for (String preset : Set.of("sichuan", "sichuan_exchange")) {
            var room = LobbyRules.createSichuan("川麻", preset);
            assertEquals("room/create_Sichuan_room", room.get("type").getAsString());
            assertEquals(preset.equals("sichuan") ? "sichuan/standard" : "sichuan/xuezhan_exchange",
                    room.get("sub_rule").getAsString());
            room.addProperty("room_rule", "sichuan");
            room.addProperty("max_player", 4);
            assertTrue(LobbyRules.supported(room));
            room.addProperty("sub_rule", "sichuan/xueliu_exchange");
            assertTrue(LobbyRules.supported(room));
            room.addProperty("sub_rule", "sichuan/doubles");
            assertTrue(LobbyRules.supported(room));
            room.addProperty("sub_rule", "sichuan/doubles_duplicate");
            assertFalse(LobbyRules.supported(room));
        }
        var exchange = SalasasaProtocol.action("sichuan", "game", "xueliu_exchange_three",
                0, 0, java.util.List.of(11, 11, 12), null, 3, null);
        assertEquals("gamestate/GB/send_action", exchange.get("type").getAsString());
        assertEquals("[11,11,12]", exchange.get("selectedTiles").toString());
    }
}
