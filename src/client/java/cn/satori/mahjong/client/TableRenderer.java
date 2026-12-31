package cn.satori.mahjong.client;

import static cn.salasasa.platform.PlatformText.tr;

import cn.satori.mahjong.*;
import cn.satori.mahjong.protocol.*;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

//? if >=1.21.9 {
/*import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.CameraRenderState;
import org.jetbrains.annotations.Nullable;
*///?} else {
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
//?}
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.*;

/** BlockEntityRenderer for the electric mahjong table, bots, center console, dice, and tiles. */
//? if >=1.21.9 {
/*public final class TableRenderer implements BlockEntityRenderer<TableBlockEntity, TableRenderer.State> {
    public static final class State extends BlockEntityRenderState {
        BlockPos pos = BlockPos.ZERO;
        List<TableScene.Tile> tiles = List.of();
        List<TableDice.Die> dice = List.of();
        boolean complete, lit, satoriTable, highlighted;
        float shutter, rotation, time, indicatorPulse;
        List<Integer> robots = List.of();
        int botSeats;
        int tableLight;
        int rackViewer;
        int destroyStage = -1;
        String feltTexture = "felt";
        String leatherTexture = "leather";
        String walnutTexture = "walnut";
        String brassTexture = "brass";
        String networkLabel = "";
        String[] seatLabels = {"", "", "", ""};
        boolean publicRoom;
        TableCenter center;
        TableScene.Tile selected;
        List<TileOutline.Edge> selectedEdges = List.of();
        TableScene.Tile reaction;
        List<TileOutline.Edge> reactionEdges = List.of();
        List<WorldLocalBoards.Ghost> ghosts = List.of();
        List<TableAnnouncements.Call> worldCalls = List.of();
    }
*///?} else {
public final class TableRenderer implements BlockEntityRenderer<TableBlockEntity> {
    public static final class State {
        BlockPos pos = BlockPos.ZERO;
        List<TableScene.Tile> tiles = List.of();
        List<TableDice.Die> dice = List.of();
        boolean complete, lit, satoriTable, highlighted;
        float shutter, rotation, time, indicatorPulse;
        List<Integer> robots = List.of();
        int botSeats;
        int tableLight;
        int rackViewer;
        int destroyStage = -1;
        String feltTexture = "felt";
        String leatherTexture = "leather";
        String walnutTexture = "walnut";
        String brassTexture = "brass";
        String networkLabel = "";
        String[] seatLabels = {"", "", "", ""};
        boolean publicRoom;
        TableCenter center;
        TableScene.Tile selected;
        List<TileOutline.Edge> selectedEdges = List.of();
        TableScene.Tile reaction;
        List<TileOutline.Edge> reactionEdges = List.of();
        List<WorldLocalBoards.Ghost> ghosts = List.of();
        List<TableAnnouncements.Call> worldCalls = List.of();
    }
    private final State sharedState = new State();
//?}

    private final TableCenterRenderer center;
    private final TableRobotModel robot = new TableRobotModel();
    private final TableVillagerModel villager = new TableVillagerModel();
    private final ElectricTableModel furniture = new ElectricTableModel();
    private final TableDiceModel diceModel = new TableDiceModel();

    public TableRenderer(BlockEntityRendererProvider.Context context) {
        center = new TableCenterRenderer();
    }

    private void populateState(TableBlockEntity table, State state, Vec3 camera, int fallbackLight) {
        var mc = Minecraft.getInstance();
        state.pos = table.getBlockPos();
        ClientController c = SatoriClient.TABLES.forTable(table);
        state.publicRoom = OnlineIndicator.publicRoom(table.roomLabel());
        state.networkLabel = table.roomLabel().isEmpty() ? "" : roomLabel(table);
        for (int i = 0; i < 4; i++) state.seatLabels[i] = table.seatLabel(i);
        state.highlighted = SatoriClient.TABLES.worldTables.highlighted(table);
        state.destroyStage = destroyStageForTable(mc, table);
        state.ghosts = List.copyOf(WorldLocalBoards.ghosts(table));
        state.worldCalls = List.copyOf(WorldLocalBoards.activeCallsForTable(table, System.nanoTime()));
        state.tiles = List.of();
        state.dice = List.of();
        state.robots = List.of();
        state.botSeats = table.botSeats();
        boolean isSatori = table.isSatoriTable();
        state.satoriTable = isSatori;
        String dye = table.feltColor();
        state.feltTexture = !dye.isEmpty() ? ("felt_" + dye) : (isSatori ? "felt_satori" : "felt");
        state.leatherTexture = isSatori ? "leather_satori" : "leather";
        state.walnutTexture = isSatori ? "rack_silver" : "walnut";
        state.brassTexture = isSatori ? "rack_sky" : "brass";
        state.time = (System.nanoTime() % 60_000_000_000L) / 1_000_000_000f;
        state.indicatorPulse = 0f;
        state.center = null;
        state.shutter = 0;
        state.rotation = 0;
        state.selected = null;
        state.selectedEdges = List.of();
        state.reaction = null;
        state.rackViewer = -1;
        state.reactionEdges = List.of();
        state.complete =
                table.getLevel() != null
                        && TableBlock.complete(table.getLevel(), table.getBlockPos());
        if (!state.complete) return;
        //? if <1.21.9 {
        state.tableLight = LevelRenderer.getLightColor(table.getLevel(), table.getBlockPos().above());
        //?} else {
        /*state.tableLight = fallbackLight;
        *///?}
        state.lit = table.getBlockState().getValue(TableBlock.LIT);
        var observer = SatoriClient.TABLES.worldTables.forTable(table);
        boolean physicallySeated =
                mc.player != null
                        && mc.player.getVehicle() instanceof TableSeatEntity chair
                        && chair.center().equals(table.getBlockPos());
        if (observer != null && (!physicallySeated || !observer.view.tableObserver())) {
            long now = observer.scene.now();
            state.tiles = observer.scene.sample(now);
            state.dice = observer.scene.dice(now);
            state.center = observer.scene.center(now);
            state.indicatorPulse = observer.scene.indicatorPulse(now);
            state.shutter = observer.scene.shutter(now);
            state.robots = observer.view.aiSeats();
            reaction(table, state, observer.scene, now, camera);
        }
        var salasasa = SalasasaClient.INSTANCE;
        if (table.getBlockPos().equals(salasasa.pos) && RenderCompat.getScreen(mc) != null)
            state.networkLabel = "";
        if (salasasa.board.active && table.getBlockPos().equals(salasasa.pos) && (physicallySeated || salasasa.spectator)) {
            state.networkLabel = "";
            var scene = salasasa.board.scene();
            long now = scene.now();
            state.tiles =
                    salasasa.board.presentation.peek(
                            scene.sampleForRender(now),
                            salasasa.board.canPeekMeld(salasasa.board.viewer)
                                    ? salasasa.board.viewer
                                    : -1);
            state.tiles = state.tiles.stream().map(salasasa.board::liftDiscardSelection).toList();
            state.tiles = salasasa.board.renderHandDrags(state.tiles);
            var nearby = WorldLocalBoards.forTable(table);
            if (nearby != null && nearby.game().equals(salasasa.board.id) && !nearby.reveals().isEmpty())
                state.tiles = state.tiles.stream().map(tile -> nearby.lightRevealedHand(tile, salasasa.board.viewer)).toList();
            state.center = scene.center(now);
            state.shutter = scene.shutter(now);
            state.indicatorPulse = scene.indicatorPulse(now);
            state.dice = salasasa.board.dice(now);
            state.rotation =
                    TableOrientation.sceneDegrees(salasasa.board.viewer, SeatedCamera.direction());
            if (physicallySeated && !salasasa.spectator && salasasa.library.table == null)
                state.rackViewer = salasasa.board.viewer;
            String reactKey = salasasa.board.reactionDiscardKey();
            if (reactKey != null) {
                reactionKey(table, state, reactKey, camera);
            } else {
                reaction(table, state, scene, now, camera);
            }
            return;
        }
        var localWorld = WorldLocalBoards.forTable(table);
        if (localWorld != null) {
            state.tiles = localWorld.renderTiles();
            state.center = localWorld.center();
            state.indicatorPulse = 0.5f + 0.5f * (float) Math.cos(state.time * (2.0 * Math.PI / 1.4));
            state.rotation = localWorld.rotation();
            return;
        }
        if (c == null) return;
        if (c.hosted != null && c.hosted.table() != null) {
            var robots = new ArrayList<Integer>();
            for (var raw : c.hosted.table().getAsJsonArray("seats")) {
                var row = raw.getAsJsonObject();
                if (row.get("kind").getAsString().equals("ai"))
                    robots.add(row.get("seat").getAsInt());
            }
            state.robots = List.copyOf(robots);
        }
        if (c.view != null
                && c.view.gameId.toString().equals(table.gameId())
                && (c.hosted == null || c.seated())) {
            long now = c.scene.now();
            state.indicatorPulse = c.scene.indicatorPulse(now);
            state.tiles = TableViewTiles.sample(c, table.getBlockPos(), camera, now);
            state.dice = c.scene.dice(now);
            state.shutter = c.scene.shutter(now);
            state.rotation = TableOrientation.sceneDegrees(c.view.viewerSeat, c.seatDirection);
            if (c.hosted != null && c.seated()) state.rackViewer = c.view.viewerSeat;
            state.center = c.scene.center(now);
            state.robots = c.view.aiSeats();
            reaction(table, state, c.scene, now, camera);
            if (c.seated()
                    && table.getBlockPos().equals(SeatedCamera.center())
                    && RenderCompat.getScreen(mc) instanceof SeatedTableScreen screen
                    && screen.controller() == c) {
                String key = screen.selectedTile();
                for (var tile : state.tiles) {
                    if (!tile.key().equals(key)) continue;
                    var pos = table.getBlockPos();
                    var eye =
                            new Vector3f(
                                    (float) (camera.x - pos.getX()),
                                    (float) (camera.y - pos.getY()),
                                    (float) (camera.z - pos.getZ()));
                    TileGeometry.transform(tile, state.rotation).invert().transformPosition(eye);
                    state.selected = tile;
                    state.selectedEdges = TileOutline.visibleEdges(eye);
                    break;
                }
            }
        }
        if (RenderCompat.getScreen(mc) instanceof CreateScreen create
                && create.client == c
                && c.table != null
                && c.table.pos().equals(table.getBlockPos())) {
            state.robots = create.aiSeats();
            if (c.seated())
                state.rotation =
                        TableOrientation.sceneDegrees(
                                create.referenceSeat(), SeatedCamera.direction());
        }
    }

    private static void drawCaption(PoseStack pose, RenderBuffers buffers, Quaternionf rotation, Font font,
            String text, boolean online, double x, double y, double z, float scale) {
        pose.pushPose();
        pose.translate(x, y, z);
        RenderCompat.rotate(pose, rotation);
        pose.scale(scale, -scale, scale);
        int row = 0;
        for (String line : text.split("\n")) {
            var label = OnlineIndicator.tableLine(line, row == 0 && online);
            float left = -font.width(label) / 2f;
            buffers.drawText(pose, label, left, row, 0xffa4f7ea, false,
                    Font.DisplayMode.SEE_THROUGH, 0x990a1821, RenderCompat.FULL_BRIGHT);
            buffers.drawText(pose, label, left, row, 0xffa4f7ea, false,
                    Font.DisplayMode.NORMAL, 0, RenderCompat.FULL_BRIGHT);
            row += 11;
        }
        pose.popPose();
    }

    private static String roomLabel(TableBlockEntity table) {
        String[] lines = table.roomLabel().split("\n");
        String heading = cn.salasasa.platform.PlatformText.tableLine(lines[0], 0);
        if (lines.length < 2) return heading;
        var mc = Minecraft.getInstance();
        boolean focused =
                mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit
                        && hit.getBlockPos().distSqr(table.getBlockPos()) <= 4;
        if (!focused || lines.length <= 2)
            return heading + "\n" + cn.salasasa.platform.PlatformText.tableLine(lines[1], 1);
        int offset = (int) ((table.getLevel().getGameTime() / 60) % (lines.length - 1));
        int row = 1 + offset, next = 1 + (offset + 1) % (lines.length - 1);
        return heading
                + "\n"
                + cn.salasasa.platform.PlatformText.tableLine(lines[row], row)
                + "\n"
                + cn.salasasa.platform.PlatformText.tableLine(lines[next], next);
    }

    private static void reaction(
            TableBlockEntity table, State state, TableScene scene, long now, Vec3 camera) {
        state.reaction = null;
        state.reactionEdges = List.of();
        if (!scene.reactionLit(now)) return;
        reactionKey(table, state, scene.reactionDiscard(now), camera);
    }

    private static void reactionKey(
            TableBlockEntity table, State state, String key, Vec3 camera) {
        state.reaction = null;
        state.reactionEdges = List.of();
        if (key == null || key.isEmpty()) return;
        for (var tile : state.tiles) {
            if (!tile.key().equals(key)) continue;
            var pos = table.getBlockPos();
            var eye =
                    new Vector3f(
                            (float) (camera.x - pos.getX()),
                            (float) (camera.y - pos.getY()),
                            (float) (camera.z - pos.getZ()));
            TileGeometry.transform(tile, state.rotation).invert().transformPosition(eye);
            state.reaction = tile;
            state.reactionEdges = TileOutline.visibleEdges(eye);
            return;
        }
    }

    //? if >=1.21.9 {
    /*@Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(TableBlockEntity table, State state, float partialTick, Vec3 cameraPos,
                                   @Nullable ModelFeatureRenderer.CrumblingOverlay crumblingOverlay) {
        BlockEntityRenderer.super.extractRenderState(table, state, partialTick, cameraPos, crumblingOverlay);
        populateState(table, state, cameraPos, state.lightCoords);
    }

    @Override
    public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState cameraState) {
        if (!state.complete) return;
        SubmitBufferSource sbs = new SubmitBufferSource();
        Quaternionf camOrientation = new Quaternionf(cameraState.orientation);
        renderCommon(state, pose, sbs, camOrientation);
        sbs.flush(collector);
    }

    @Override
    public boolean shouldRenderOffScreen() {
        return true;
    }
    *///?} else {
    @Override
    public boolean shouldRenderOffScreen(TableBlockEntity table) {
        return true;
    }

    @Override
    public boolean shouldRender(TableBlockEntity table, Vec3 camera) {
        return BlockEntityRenderer.super.shouldRender(table, camera)
                && TableVisibility.visible(table.getBlockPos());
    }

    @Override
    public void render(
            TableBlockEntity table,
            float delta,
            PoseStack pose,
            MultiBufferSource buffers,
            int packedLight,
            int packedOverlay) {
        var mc = Minecraft.getInstance();
        var mainCamera = mc.gameRenderer.getMainCamera();
        populateState(table, sharedState, mainCamera.getPosition(), packedLight);
        if (!sharedState.complete) return;
        renderCommon(sharedState, pose, RenderBuffers.of(buffers, mc.font), RenderCompat.camRot(mainCamera));
    }
    //?}

    public net.minecraft.world.phys.AABB getRenderBoundingBox(TableBlockEntity table) {
        return TableVisibility.bounds(table.getBlockPos());
    }

    @Override
    public int getViewDistance() {
        return 40;
    }

    private void renderCommon(State state, PoseStack pose, RenderBuffers buffers, Quaternionf camOrientation) {
        var mc = Minecraft.getInstance();
        pose.pushPose();
        pose.translate(.5, 0, .5);
        if (!state.networkLabel.isEmpty()) {
            double captionY = !state.ghosts.isEmpty() ? 3.34 : state.botSeats != 0 ? 2.97 : 2.38;
            drawCaption(pose, buffers, camOrientation, mc.font, state.networkLabel, state.publicRoom,
                    0, captionY, 0, .017f);
            for (int chair = 0; chair < 4; chair++) {
                var caption = state.seatLabels[chair];
                if (caption == null || caption.isEmpty()) continue;
                var dir = TableSeating.outward(chair);
                String[] lines = caption.split("\n");
                for (int i = 0; i < lines.length; i++)
                    lines[i] = cn.salasasa.platform.PlatformText.tableLine(lines[i], i);
                drawCaption(pose, buffers, camOrientation, mc.font, String.join("\n", lines), true,
                        2 * dir.getStepX(), 2.80, 2 * dir.getStepZ(), .016f);
            }
        }
        furniture.submit(
                pose,
                buffers,
                state.tableLight,
                state.shutter,
                state.lit,
                state.feltTexture,
                state.leatherTexture,
                state.walnutTexture,
                state.brassTexture);
        if (state.highlighted) {
            drawLineBox(pose, buffers.getBuffer(RenderCompat.lines()),
                    -1.52f, -.02f, -1.52f, 1.52f, 1.32f, 1.52f, 1f, .875f, 0f, 1f);
        }
        if (state.destroyStage >= 0) {
            furniture.submitCracks(pose, buffers, state.destroyStage);
        }
        for (var ghost : state.ghosts) {
            var dir = TableSeating.outward(ghost.chair());
            RemotePlayerModel.draw(ghost, pose, buffers, state.tableLight);
            drawCaption(pose, buffers, camOrientation, mc.font, ghost.name(), true,
                    2 * dir.getStepX(), 2.12, 2 * dir.getStepZ(), .014f);
        }
        if (state.botSeats != 0) {
            for (int chair = 0; chair < 4; chair++) {
                int tier = (state.botSeats >>> (chair * 4)) & 0xF;
                if (tier > 0)
                    villager.submit(
                            chair, tier, state.time, pose, buffers, camOrientation, state.tableLight);
            }
        }
        pose.mulPose(Axis.YP.rotationDegrees(state.rotation));
        //? if >=1.21.9 {
        /*TableTilePass.submitTiles(state.pos, state.tiles, state.rotation, state.center, state.rackViewer,
                pose, buffers, state.tableLight);
        *///?} else {
        TableTilePass.collect(state.pos, state.tiles, state.rotation, state.center, state.rackViewer);
        //?}
        for (var die : state.dice) diceModel.submit(die, pose, buffers, state.tableLight);
        center.submit(state.center, pose, buffers, state.indicatorPulse, state.satoriTable);
        for (int seat : state.robots)
            robot.submit(seat, state.time, pose, buffers, state.tableLight);
        if (state.selected != null)
            HandTileOutline.submit(state.selected, state.selectedEdges, pose, buffers);
        if (state.reaction != null) {
            ReactionTileAura.submit(state.reaction, state.time, pose, buffers);
        }
        long callNow = System.nanoTime();
        if (!state.worldCalls.isEmpty()) {
            Font font = mc.font;
            for (var call : state.worldCalls) {
                var style = TableCallStyle.forAction(call.action());
                float alpha = call.opacity(callNow);
                if (style == null || alpha < 0.04f) continue;
                String label = tr(style.label());
                var anchor = TableOrientation.callAnchor(call.actor(), 0f);
                float lift = style.slides() ? 0.10f * call.slide(callNow) : 0f;
                pose.pushPose();
                pose.translate(anchor.x - 0.5f, 1.38f + lift, anchor.z - 0.5f);
                pose.mulPose(Axis.YP.rotationDegrees(-state.rotation));
                RenderCompat.rotate(pose, camOrientation);
                float s = 0.022f;
                pose.scale(s, -s, s);
                int a = Math.clamp((int) (alpha * 255f), 8, 255);
                int bg = (Math.clamp((int) (alpha * 185f), 4, 200) << 24) | 0x10141A;
                int rgb = style.slides() ? 0xFFE066 : 0xFF6B6B;
                int fg = (a << 24) | rgb;
                float halfW = -font.width(label) * 0.5f;
                buffers.drawText(pose, Component.literal(label), halfW, -4.5f, fg, true,
                        Font.DisplayMode.NORMAL, bg, RenderCompat.FULL_BRIGHT);
                pose.popPose();
            }
        }
        pose.popPose();
    }

    private static void drawLineBox(PoseStack pose, com.mojang.blaze3d.vertex.VertexConsumer vc,
                                    float x0, float y0, float z0, float x1, float y1, float z1,
                                    float r, float g, float b, float a) {
        var mat = pose.last();
        line(vc, mat, x0, y0, z0, x1, y0, z0, r, g, b, a);
        line(vc, mat, x0, y0, z0, x0, y1, z0, r, g, b, a);
        line(vc, mat, x0, y0, z0, x0, y0, z1, r, g, b, a);
        line(vc, mat, x1, y0, z0, x1, y1, z0, r, g, b, a);
        line(vc, mat, x1, y1, z0, x0, y1, z0, r, g, b, a);
        line(vc, mat, x0, y1, z0, x0, y1, z1, r, g, b, a);
        line(vc, mat, x0, y1, z1, x0, y0, z1, r, g, b, a);
        line(vc, mat, x0, y0, z1, x1, y0, z1, r, g, b, a);
        line(vc, mat, x1, y0, z1, x1, y0, z0, r, g, b, a);
        line(vc, mat, x0, y1, z1, x1, y1, z1, r, g, b, a);
        line(vc, mat, x1, y0, z1, x1, y1, z1, r, g, b, a);
        line(vc, mat, x1, y1, z0, x1, y1, z1, r, g, b, a);
    }

    private static void line(com.mojang.blaze3d.vertex.VertexConsumer vc, PoseStack.Pose mat,
                             float x0, float y0, float z0, float x1, float y1, float z1,
                             float r, float g, float b, float a) {
        float dx = x1 - x0, dy = y1 - y0, dz = z1 - z0;
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len > 1e-6f) { dx /= len; dy /= len; dz /= len; }
        RenderCompat.line(vc, mat, x0, y0, z0, x1, y1, z1, r, g, b, a, dx, dy, dz);
    }

    private static int destroyStageForTable(Minecraft mc, TableBlockEntity table) {
        if (mc.gameMode == null || !mc.gameMode.isDestroying() || mc.level == null) return -1;
        if (!(mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit)) return -1;
        var hitPos = hit.getBlockPos();
        var hitState = mc.level.getBlockState(hitPos);
        if (!(hitState.getBlock() instanceof TableBlock)) return -1;
        if (!TableBlock.center(hitPos, hitState).equals(table.getBlockPos())) return -1;
        return Math.clamp(mc.gameMode.getDestroyStage(), 0, 9);
    }
}
