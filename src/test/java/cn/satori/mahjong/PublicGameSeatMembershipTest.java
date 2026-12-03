package cn.satori.mahjong;

import cn.salasasa.platform.SalasasaEnvironment;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PublicGameSeatMembershipTest {
    private static final UUID FIRST = new UUID(0, 1), SECOND = new UUID(0, 2), OTHER = new UUID(0, 3);
    private static final int ALICE = 302, BOB = 303;
    private final MixedTableRoom room = new MixedTableRoom(null, null);
    private final JsonObject snapshot;

    PublicGameSeatMembershipTest() throws ReflectiveOperationException {
        var field = MixedTableRoom.class.getDeclaredField("snapshot");
        field.setAccessible(true);
        snapshot = (JsonObject) field.get(room);
        var playing = JsonParser.parseString("""
                {"room_id":"2","playing":true,"game":"first-game","seats":[{"uid":302},{"uid":303},null,null],
                 "winds":[401,303,402,302]}""").getAsJsonObject();
        playing.entrySet().forEach(entry -> snapshot.add(entry.getKey(), entry.getValue()));
        bind(FIRST, ALICE);
        bind(SECOND, BOB);
        map("participants").put(FIRST, ALICE);
        map("participants").put(SECOND, BOB);
    }

    @Test void standingBeforeAndAfterTheLobbyPollKeepsTheVerifiedPlayerInTheirActiveGame() {
        assertTrue(room.member(FIRST));
        snapshot.getAsJsonArray("seats").set(0, JsonNull.INSTANCE);
        assertTrue(room.member(FIRST), "A lobby poll removed the waiting seat while the game retained the wind");
        assertTrue(room.member(SECOND));
    }

    @Test void activeWindRequiresBothTheOriginalMinecraftPlayerAndTheAuthenticatedPlatformUid()
            throws ReflectiveOperationException {
        snapshot.getAsJsonArray("seats").set(0, JsonNull.INSTANCE);
        bind(OTHER, ALICE);
        assertFalse(room.member(OTHER), "Another Minecraft identity has no game reservation");
        assertFalse(room.member(new UUID(0, 42)), "An unsigned user has no game reservation");
        bind(FIRST, 403);
        assertFalse(room.member(FIRST), "A same-named platform account cannot inherit the wind");
        bind(FIRST, ALICE);
        snapshot.getAsJsonArray("winds").set(3, new JsonPrimitive(404));
        assertFalse(room.member(FIRST), "Old reservation is absent from this game");
    }

    @Test void waitingRoomsAndFinishedGamesUseOnlyThePlatformRoomRoster() {
        snapshot.addProperty("playing", false);
        assertTrue(room.member(FIRST));
        snapshot.getAsJsonArray("seats").set(0, JsonNull.INSTANCE);
        assertFalse(room.member(FIRST));
        snapshot.remove("room_id");
        assertFalse(room.member(SECOND));
    }

    @Test void retainedWaitingRowCannotAuthorizeAReplacementAndAStartingGameKeepsItsBoundSeat() throws Exception {
        bind(OTHER, ALICE);
        assertFalse(room.member(OTHER), "A stale pre-poll lobby row cannot transfer an active wind");
        snapshot.remove("winds");
        assertTrue(room.member(FIRST), "The first game poll can precede the wind assignment");
        assertFalse(room.member(OTHER));
        var partial = new JsonArray();
        snapshot.add("winds", partial);
        assertTrue(room.member(FIRST), "An empty wind list can only fall back to the bound waiting seat");
        partial.add(BOB);
        partial.add(401);
        partial.add(402);
        assertTrue(room.member(FIRST), "An incomplete assignment cannot replace the waiting roster");
        assertFalse(room.member(OTHER), "The fallback still requires the original participant");
        snapshot.getAsJsonArray("seats").set(0, JsonNull.INSTANCE);
        assertFalse(room.member(FIRST));
        partial.add(ALICE);
        assertTrue(room.member(FIRST), "The complete running-game wind survives the cleared waiting seat");
    }

    private void bind(UUID player, int uid) throws ReflectiveOperationException {
        var type = Class.forName(MixedTableRoom.class.getName() + "$Account");
        var constructor = type.getDeclaredConstructor(int.class, String.class, String.class, SalasasaEnvironment.class);
        constructor.setAccessible(true);
        map("accounts").put(player, constructor.newInstance(uid, "SameName", "fixture", SalasasaEnvironment.LOCAL));
    }

    @SuppressWarnings("unchecked")
    private Map<UUID, Object> map(String name) throws ReflectiveOperationException {
        var field = MixedTableRoom.class.getDeclaredField(name);
        field.setAccessible(true);
        return (Map<UUID, Object>) field.get(room);
    }
}
