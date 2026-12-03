package cn.satori.mahjong.client;

import cn.satori.mahjong.client.turntest.RosterSceneProbe;
import cn.satori.mahjong.protocol.TableScene;
import com.google.gson.JsonObject;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** Compare the visible and latest accepted river on the same client tick, after initial dealing. */
final class BotRosterLag {
    private record RiverTile(String index, int face) {}
    private final Map<RiverTile, Long> pendingSince = new HashMap<>();
    private int samples, maxTable, maxSeat;
    private long maxAge;

    void sample(TableScene scene, long now, int round, List<TableScene.Tile> visible,
                int[] renderedCounts, JsonObject summary) {
        var probe = (RosterSceneProbe)(Object)scene;
        if (probe.salasasa$latestCenter() == null || probe.salasasa$latestCenter().matchRound() != round
                || Arrays.stream(renderedCounts).min().orElse(0) < 1) return;
        var painted = new HashSet<RiverTile>();
        for (var tile : visible)
            if (tile.key().startsWith("river-")) painted.add(new RiverTile(tile.key(), tile.face()));
        var outstanding = new HashSet<RiverTile>();
        int[] leads = new int[4];
        for (var tile : probe.salasasa$latestTiles()) {
            if (!tile.key().startsWith("river-")) continue;
            var id = new RiverTile(tile.key(), tile.face());
            if (painted.contains(id)) continue;
            outstanding.add(id);
            leads[tile.seat()]++;
            long since = pendingSince.computeIfAbsent(id, unused -> now);
            maxAge = Math.max(maxAge, now - since);
        }
        pendingSince.keySet().retainAll(outstanding);
        maxTable = Math.max(maxTable, outstanding.size());
        maxSeat = Math.max(maxSeat, Arrays.stream(leads).max().orElse(0));
        summary.addProperty("samples_after_all_four_rivers", ++samples);
        summary.addProperty("peak_missing_river_tiles", maxTable);
        summary.addProperty("peak_missing_at_one_seat", maxSeat);
        summary.addProperty("oldest_missing_river_ms", maxAge / 1_000_000);
    }
}
