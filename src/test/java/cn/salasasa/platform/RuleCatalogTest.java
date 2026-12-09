package cn.salasasa.platform;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;

import org.junit.jupiter.api.Test;

final class RuleCatalogTest {

    @Test
    void catalogDefinesAllLocalAndOnlinePresets() {
        assertTrue(RuleCatalog.presetIds().containsAll(java.util.Set.of(
                "beginner", "intermediate", "advanced", "mcrpl",
                "majsoul", "tenhou", "sichuan", "sichuan_exchange",
                "qingque", "hongque", "riichi_sanma", "sanma_tenhou", "sichuan_doubles", "sichuan_xueliu_exchange", "mleague")));
        assertTrue(RuleCatalog.supportsLocalEngine("beginner"));
        assertTrue(RuleCatalog.supportsLocalEngine("majsoul"));
        assertTrue(RuleCatalog.supportsLocalEngine("sichuan_exchange"));
        assertTrue(RuleCatalog.supportsLocalEngine("qingque"));
        assertTrue(RuleCatalog.supportsLocalEngine("hongque"));
        assertTrue(RuleCatalog.supportsLocalEngine("riichi_sanma"));
        assertEquals(3, RuleCatalog.seatCountForPreset("riichi_sanma"));
        assertEquals(4, RuleCatalog.seatCountForPreset("qingque"));
    }

    @Test
    void defaultsAndTableConfigBuildValidPayloadsForEveryPreset() {
        for (String preset : RuleCatalog.presetIds()) {
            JsonObject config = LobbyRules.tableConfig(preset, new JsonObject());
            var spec = RuleCatalog.requirePreset(preset);
            assertEquals(spec.createType(), config.get("type").getAsString(), preset);
            assertEquals(spec.subRule(), config.get("sub_rule").getAsString(), preset);
            assertTrue(config.has("roomname"), preset);
            assertTrue(config.has("gameround"), preset);
        }
        JsonObject sanma = LobbyRules.tableConfig("riichi_sanma", new JsonObject());
        assertEquals(3, sanma.get("max_player").getAsInt());
        assertEquals(35000, sanma.get("starting_score").getAsInt());
        assertEquals(3, sanma.getAsJsonObject("detailed_config").get("riichi_min_live_tiles").getAsInt());
    }

    @Test
    void nanchangStandardUsesItsOwnFixedProfile() {
        var spec = RuleCatalog.requirePreset("nanchang_standard");
        assertTrue(spec.hasLocalEngine());
        assertTrue(RuleCatalog.supportsOnlinePreset(spec));
        var draft = LobbyRules.defaults("nanchang", "dongfeng");
        draft.addProperty("gameround", 1);
        var standard = LobbyRules.tableConfig(spec.preset(), draft);
        assertEquals("room/create_Nanchang_room", standard.get("type").getAsString());
        assertEquals(RuleCatalog.NANCHANG_STANDARD, standard.get("sub_rule").getAsString());
        assertEquals("nanchang-standard", standard.getAsJsonObject("detailed_config").get("rule_version").getAsString());
        assertEquals(4, standard.get("gameround").getAsInt());
        assertEquals(1, LobbyRules.tableConfig("nanchang", draft).get("gameround").getAsInt());
        standard.addProperty("room_rule", "nanchang");
        assertTrue(RuleCatalog.supportsOnlineRoom(standard));
        standard.addProperty("max_player", 3);
        assertFalse(RuleCatalog.supportsOnlineRoom(standard));
    }

    @Test
    void onlineRoomSupportMatchesPlatformRulesAndSeats() {
        JsonObject qingque = new JsonObject();
        qingque.addProperty("room_rule", "qingque");
        qingque.addProperty("sub_rule", "qingque/standard");
        qingque.addProperty("max_player", 4);
        assertTrue(LobbyRules.supported(qingque));

        JsonObject hongque = new JsonObject();
        hongque.addProperty("room_rule", "hongque");
        hongque.addProperty("sub_rule", "hongque/v1.6");
        hongque.addProperty("max_player", 4);
        assertTrue(LobbyRules.supported(hongque));

        JsonObject sanma = new JsonObject();
        sanma.addProperty("room_rule", "riichi");
        sanma.addProperty("sub_rule", "riichi/sanma");
        sanma.addProperty("max_player", 3);
        assertTrue(LobbyRules.supported(sanma));

        sanma.addProperty("max_player", 4);
        assertFalse(LobbyRules.supported(sanma));

        qingque.addProperty("is_duplicate", true);
        assertFalse(LobbyRules.supported(qingque));
    }
}
