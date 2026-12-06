package cn.satori.mahjong;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.jupiter.api.Test;

import java.util.Map;

final class MixedTableCapabilitiesTest {

    private static MixedTableRoom.Capabilities sampleCapabilities() {
        JsonObject raw =
                JsonParser.parseString(
                                """
                                {
                                  "protocol": 2,
                                  "create_types": [
                                    "room/create_GB_room",
                                    "room/create_Riichi_room",
                                    "room/create_Qingque_room",
                                    "room/create_Hongque_room"
                                  ],
                                  "blocked_sub_rules": [
                                    "riichi/washizu_doubles",
                                    "sichuan/xuezhan_duplicate"
                                  ],
                                  "seat_counts": [2, 3, 4]
                                }
                                """)
                        .getAsJsonObject();
        return MixedTableRoom.Capabilities.parse(raw);
    }

    @Test
    void capabilitiesAllowAnyListedCreateRouteAndBlockRestrictedModes() {
        var caps = sampleCapabilities();
        assertNotNull(caps);
        assertEquals(2, caps.protocol());

        JsonObject qingque = new JsonObject();
        qingque.addProperty("type", "room/create_Qingque_room");
        qingque.addProperty("sub_rule", "qingque/standard");
        assertTrue(caps.supports(qingque, 4));

        JsonObject sanma = new JsonObject();
        sanma.addProperty("type", "room/create_Riichi_room");
        sanma.addProperty("sub_rule", "riichi/sanma");
        assertTrue(caps.supports(sanma, 3));

        JsonObject blockedSub = new JsonObject();
        blockedSub.addProperty("type", "room/create_Riichi_room");
        blockedSub.addProperty("sub_rule", "riichi/washizu_doubles");
        assertFalse(caps.supports(blockedSub, 4));

        JsonObject eventRoom = new JsonObject();
        eventRoom.addProperty("type", "room/create_GB_room");
        eventRoom.addProperty("event_id", 12);
        assertFalse(caps.supports(eventRoom, 4));

        JsonObject dupRoom = new JsonObject();
        dupRoom.addProperty("type", "room/create_GB_room");
        dupRoom.addProperty("duplicate_key", "dup-key");
        assertFalse(caps.supports(dupRoom, 4));

        JsonObject unknownType = new JsonObject();
        unknownType.addProperty("type", "room/create_Unknown_room");
        assertFalse(caps.supports(unknownType, 4));
    }

    @Test
    void packSeatsSupportsFourSeatsAndThreeSeatCompaction() {
        JsonArray four =
                MixedTableRoom.packSeats(
                        Map.of(0, "lease-a", 2, "lease-b"), Map.of(1, 3), 4);
        assertEquals(4, four.size());
        assertEquals("lease-a", four.get(0).getAsString());
        assertEquals(3, four.get(1).getAsJsonObject().get("bot").getAsInt());
        assertEquals("lease-b", four.get(2).getAsString());
        assertTrue(four.get(3).isJsonNull());

        // Trailing seat empty: preserves exact indices 0..2
        JsonArray threeExact =
                MixedTableRoom.packSeats(Map.of(0, "lease-a"), Map.of(2, 2), 3);
        assertEquals(3, threeExact.size());
        assertEquals("lease-a", threeExact.get(0).getAsString());
        assertTrue(threeExact.get(1).isJsonNull());
        assertEquals(2, threeExact.get(2).getAsJsonObject().get("bot").getAsInt());

        // Occupied seat in slot 3 with an empty gap earlier: compacts in order
        JsonArray threeCompact =
                MixedTableRoom.packSeats(
                        Map.of(1, "lease-a", 3, "lease-b"), Map.of(2, 0), 3);
        assertEquals(3, threeCompact.size());
        assertEquals("lease-a", threeCompact.get(0).getAsString());
        assertEquals(0, threeCompact.get(1).getAsJsonObject().get("bot").getAsInt());
        assertEquals("lease-b", threeCompact.get(2).getAsString());

        // 4 occupants cannot fit in a 3-seat rule
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        MixedTableRoom.packSeats(
                                Map.of(0, "lease-a", 1, "lease-b"), Map.of(2, 0, 3, 2), 3));
    }
}
