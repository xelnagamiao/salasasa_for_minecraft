package cn.satori.mahjong;

import cn.salasasa.platform.SalasasaEnvironment;
import java.util.UUID;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TableLobbyStateTest {
    private final UUID first=UUID.randomUUID(), second=UUID.randomUUID();
    private final TableLobbyState lobby=new TableLobbyState();

    @Test void physicalHostTransferRequiresTheCurrentRosterAndAnotherSeatedHuman() {
        var riders = List.of(first, second);
        var virtualBot = UUID.randomUUID();
        assertTrue(lobby.connect(second));
        assertFalse(lobby.canTransferHost(second, first, first, riders, 9, 9));
        assertFalse(lobby.canTransferHost(first, first, first, riders, 9, 9));
        assertFalse(lobby.canTransferHost(first, first, virtualBot, riders, 9, 9));
        assertFalse(lobby.canTransferHost(first, first, second, List.of(first), 9, 9));
        assertFalse(lobby.canTransferHost(first, first, second, List.of(second), 9, 9));
        assertFalse(lobby.canTransferHost(first, first, second, riders, 8, 9));
        assertTrue(lobby.canTransferHost(first, first, second, riders, 9, 9));
        assertFalse(lobby.created());
        assertTrue(lobby.browsing(second));
        assertFalse(lobby.createLocal(first, second));
        assertTrue(lobby.createLocal(second, second));
        assertFalse(lobby.canTransferHost(first, second, second, riders, 9, 10));
        assertTrue(lobby.canTransferHost(second, second, first, riders, 10, 10));
        assertTrue(lobby.created());
    }

    @Test void guestsBrowseIndependentlyAndOnlyTheHostCanCreateTheRoom() {
        assertFalse(lobby.created());
        assertTrue(lobby.connect(first));
        assertFalse(lobby.browsing(second));
        assertTrue(lobby.connect(second));
        assertFalse(lobby.created());
        assertFalse(lobby.createLocal(second,first));
        lobby.leave(first);
        assertTrue(lobby.browsing(second));
        assertTrue(lobby.createLocal(first,first));
        assertTrue(lobby.created());
        assertFalse(lobby.browsing(second));
        assertFalse(lobby.createLocal(first,first));
        assertFalse(lobby.connect(second));
        lobby.clear();
        assertFalse(lobby.created());
        assertTrue(lobby.connect(second));
    }

    @Test void watchTargetsFollowTheirRidersRatherThanLockingTheWholeTable() {
        lobby.connect(first); lobby.connect(second);
        lobby.watch(first,"11/a",SalasasaEnvironment.LOCAL);
        lobby.watch(second,"22/b",SalasasaEnvironment.OFFICIAL);
        assertEquals("11/a",lobby.watch(first).target());
        assertEquals(SalasasaEnvironment.OFFICIAL,lobby.watch(second).environment());
        lobby.leave(first);
        assertNull(lobby.watch(first));
        assertTrue(lobby.hasWatch());
        assertFalse(lobby.createLocal(first,first));
        lobby.clearWatch(second);
        assertTrue(lobby.browsing(second));
        assertFalse(lobby.hasWatch());
        assertTrue(lobby.createLocal(first,first));
    }
}
