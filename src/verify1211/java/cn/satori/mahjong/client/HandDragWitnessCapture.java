package cn.satori.mahjong.client;

import cn.satori.mahjong.TableBlockEntity;
import cn.satori.mahjong.protocol.TableScene.Tile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import org.slf4j.LoggerFactory;

/** Live connections to the same test table, one in a chair and one in the world. */
final class HandDragWitnessCapture {
    private final Path report = Path.of(System.getProperty("salasasa.handDragReport"));
    private final String role = System.getProperty("salasasa.handDragWitness");
    private final boolean peer = role.equals("peer");
    private final BlockPos tablePos = new BlockPos(0, -60, 0);
    private int ticks, frame;
    private int seat, index;
    private Tile before;
    private boolean blueSeen, movementSeen, changedOrder;

    void tick(Minecraft mc) {
        try {
            if (++ticks > 3_000) throw new AssertionError("Witness timed out");
            if (mc.level == null || !Files.exists(report.resolve("tile"))) return;
            if (before == null) {
                var info = Files.readString(report.resolve("tile")).split(" ");
                if (info.length != 2 || info[1].isEmpty()) return;
                seat = Integer.parseInt(info[0]);
                index = Integer.parseInt(info[1]);
            }
            String key = (peer ? "hand-" : "world-hand-") + seat + "-" + index;
            var board = SalasasaClient.INSTANCE.board;
            WorldLocalBoards.Snapshot world = null;
            List<Tile> tiles;
            if (peer) {
                if (!board.active) return;
                tiles = board.renderHandDrags(board.tiles());
            } else {
                if (!(mc.level.getBlockEntity(tablePos) instanceof TableBlockEntity table)) return;
                world = WorldLocalBoards.forTable(table);
                if (world == null) return;
                tiles = world.renderTiles();
            }
            var tile = tiles.stream().filter(t -> t.key().equals(key)).findFirst().orElse(null);
            if (tile == null) return;
            if (before == null) before = tile;
            int style = peer ? board.presentation.style(tile) : WorldLocalBoards.hint(mc.level.dimension(), tablePos, tile);
            boolean blue = (style & PlayHints.REMOTE_HOVER) != 0;
            boolean released = Files.exists(report.resolve("release"));
            if (!released) {
                if (peer && (blue || tile.y() > before.y() + .02f))
                    throw new AssertionError("A seated player received a spectator-only action");
                if (blue && !Files.exists(report.resolve("drag"))) blueSeen = true;
                if (blue && tile.y() > before.y() + .04f) movementSeen = true;
            } else if (!blue && Math.hypot(before.x() - tile.x(), before.z() - tile.z()) > .18) {
                changedOrder = true;
            }
            if (ticks % 2 == 0)
                Screenshot.grab(mc.gameDirectory, "%04d.png".formatted(frame++), mc.getMainRenderTarget(), ignored -> {});
            if (released && changedOrder && frame > 36) {
                if (!peer && (!blueSeen || !movementSeen))
                    throw new AssertionError("Missing world action: hover=" + blueSeen + ", movement=" + movementSeen);
                Files.writeString(report.resolve(role + ".ok"), "Frames=" + frame + ", blue=" + blueSeen
                        + ", drag=" + movementSeen + ", final order=" + changedOrder);
                mc.stop();
            }
        } catch (IOException | RuntimeException | AssertionError failure) {
            LoggerFactory.getLogger(HandDragWitnessCapture.class).error("HAND_DRAG_WITNESS_FAILED " + role, failure);
            mc.stop();
        }
    }
}
