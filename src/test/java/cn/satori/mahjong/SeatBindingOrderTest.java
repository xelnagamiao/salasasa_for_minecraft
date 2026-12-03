package cn.satori.mahjong;

import java.util.HashMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SeatBindingOrderTest {
    @Test void reseatAcceptsTheCurrentTicketOnceWhenThePriorTicketArrivesAfterItWasIssued() {
        var pending = new HashMap<UUID, MixedTableRoom.Binding>();
        var player = new UUID(0, 1);
        var otherPlayer = new UUID(0, 2);
        var prior = new MixedTableRoom.Binding("prior", 90);
        var current = new MixedTableRoom.Binding("current", 110);
        pending.put(player, prior);
        pending.put(player, current);
        pending.put(otherPlayer, prior);
        assertNull(MixedTableRoom.Binding.consume(pending, player, "prior", 85));
        assertSame(current, pending.get(player));
        assertSame(current, MixedTableRoom.Binding.consume(pending, player, "current", 100));
        assertNull(MixedTableRoom.Binding.consume(pending, player, "current", 101));
        assertSame(prior, pending.get(otherPlayer));
        assertNull(MixedTableRoom.Binding.consume(pending, otherPlayer, "prior", 90));
        assertFalse(pending.containsKey(otherPlayer));
    }
}
