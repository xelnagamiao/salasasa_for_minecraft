package cn.satori.mahjong.client;

import cn.satori.mahjong.*;
import cn.satori.mahjong.protocol.*;

import com.google.gson.*;

import java.util.*;
import java.util.function.LongSupplier;

/** Ordered, read-only world frames, independent of seat command sessions. */
final class WorldTables {
    static final class Table {
        final UUID id;
        final CloudView view;
        final TableScene scene;
        final TableRenderFeed feed;

        Table(UUID id, TableRenderFeed feed) {
            this.id = id;
            this.feed = feed;
            this.view = feed.view();
            this.scene = feed.scene();
        }
    }

    private final Map<ClientTables.Address, Table> tables = new HashMap<>();
    private LongSupplier clock = System::nanoTime;

    void clock(LongSupplier clock) {
        if (!tables.isEmpty())
            throw new IllegalStateException("Table display clock already in use");
        this.clock = Objects.requireNonNull(clock);
    }

    void accept(HostedPackets.State packet, JsonObject json) {
        if (!"table_view".equals(json.get("kind").getAsString())) return;
        var address = new ClientTables.Address(packet.dimension(), packet.pos());
        if (json.get("view").isJsonNull()) {
            tables.remove(address);
            return;
        }
        UUID id = UUID.fromString(json.get("table_id").getAsString());
        var previous = tables.get(address);
        var feed =
                previous != null && previous.id.equals(id)
                        ? previous.feed
                        : new TableRenderFeed(clock);
        feed.accept(json);
        tables.put(address, new Table(id, feed));
    }

    Table forTable(TableBlockEntity block) {
        if (block.getLevel() == null) return null;
        var table =
                tables.get(
                        new ClientTables.Address(
                                block.getLevel().dimension(), block.getBlockPos()));
        return table != null
                        && table.id.equals(block.cloudTableId())
                        && table.view.gameId.toString().equals(block.gameId())
                ? table
                : null;
    }

    void clear() {
        tables.clear();
    }
}
