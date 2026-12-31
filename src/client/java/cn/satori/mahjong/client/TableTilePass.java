package cn.satori.mahjong.client;

import cn.satori.mahjong.SatoriMahjong;
import cn.satori.mahjong.protocol.RoundedTileMesh;
import cn.satori.mahjong.protocol.TableCenter;
import cn.satori.mahjong.protocol.TableScene;
import cn.satori.mahjong.protocol.TileGeometry;
import cn.satori.mahjong.protocol.TileLighting;
import cn.satori.mahjong.protocol.TileOcclusion;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

//? if <1.21.9 {
//? if >=1.21 {
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
//?}
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
//?} else {
/*import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
*///?}
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import org.joml.Vector3f;

import java.util.*;

/** Frame-local presentation only. Shader packs finish the room before these depth-tested tiles. */
public final class TableTilePass {
    private static final TableStickModel STICKS = new TableStickModel();
    private static final TableRackModel RACK = new TableRackModel();

    //? if >=1.21.9 {
    /*private static final ResourceLocation[] SIDE_TEX = {
            SatoriMahjong.id("textures/block/furniture/web_tile_px.png"),
            SatoriMahjong.id("textures/block/furniture/web_tile_nx.png"),
            SatoriMahjong.id("textures/block/furniture/web_tile_py.png"),
            SatoriMahjong.id("textures/block/furniture/web_tile_ny.png"),
            SatoriMahjong.id("textures/block/furniture/web_tile_blank.png"),
            SatoriMahjong.id("textures/block/furniture/web_tile_back.png")
    };
    private static final ResourceLocation[] FACE_TEX = new ResourceLocation[46];
    private static final ResourceLocation[] VOID_FACE_TEX = new ResourceLocation[27];
    private static final ResourceLocation[] HONGQUE_TEX = new ResourceLocation[150];

    static {
        for (int i = 0; i < FACE_TEX.length; i++) FACE_TEX[i] = SatoriMahjong.id("textures/tiles/" + i + ".png");
        for (int i = 0; i < VOID_FACE_TEX.length; i++) VOID_FACE_TEX[i] = SatoriMahjong.id("textures/tiles/void/" + i + ".png");
        for (int i = 0; i < HONGQUE_TEX.length; i++) {
            String tex = cn.salasasa.platform.HongqueTiles.texture(1000 + i);
            if (tex != null) HONGQUE_TEX[i] = SatoriMahjong.id(tex);
        }
    }

    public static void beginFrame() {}
    public static void render() {}
    public static void close() {}

    static void submitTiles(
            BlockPos pos, List<TableScene.Tile> tiles, float rotation, TableCenter center, int rackViewer,
            PoseStack pose, RenderBuffers buffers, int packedLight) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || tiles.isEmpty()) return;

        for (var tile : tiles) TableTileShadows.render(tile, pose, buffers);

        var lamp = pose.last().pose().transformPosition(new Vector3f(0, 1.003f + TileLighting.height(), 0));
        var up = pose.last().pose().transformDirection(new Vector3f(0, 1, 0)).normalize();
        var mode = HandViewMode.current();
        var salasasa = SalasasaClient.INSTANCE;
        if (mode.hasRack && SeatedCamera.active() && rackViewer >= 0) {
            renderRack(rackViewer, mode, tiles, pose, buffers, lamp, up);
        }

        List<List<RoundedTileMesh.Vertex>> meshFaces = RoundedTileMesh.faces();
        int tileLight = Math.max(packedLight, 0x00D000D0);
        for (var tile : tiles) {
            if (!TileGeometry.isTileBody(tile)) {
                STICKS.render(tile, pose, buffers, lamp, up);
                continue;
            }
            boolean voidTile =
                    center != null
                            && center.ruleMode().equals("sichuan")
                            && tile.key().startsWith("hand-")
                            && tile.face() >= 0
                            && tile.face() < 27
                            && center.seats().get(tile.seat()).voidSuit() == tile.face() / 9;
            int style = salasasa.board.active && pos.equals(salasasa.pos)
                    ? salasasa.board.presentation.style(tile)
                    : WorldLocalBoards.hint(mc.level.dimension(), pos, tile);
            ResourceLocation faceTex = resolveFaceTex(tile, voidTile);
            int tint = tintForStyle(style);

            pose.pushPose();
            pose.mulPose(TileGeometry.localTransform(tile));
            var mat = pose.last();
            for (int side = 0; side < 6; side++) {
                var verts = meshFaces.get(side);
                var vc = buffers.getBuffer(RenderCompat.entitySolid(side == 4 ? faceTex : SIDE_TEX[side]));
                for (int i = 0, n = verts.size(); i < n; i++) {
                    var v = verts.get(i);
                    RenderCompat.v(vc, mat, v.x(), v.y(), v.z(), tint, v.u(), v.v(), tileLight, v.nx(), v.ny(), v.nz());
                }
            }
            pose.popPose();
        }
    }

    private static ResourceLocation resolveFaceTex(TableScene.Tile tile, boolean voidTile) {
        int hongque = tile.face() - 1000;
        if (hongque >= 0 && hongque < HONGQUE_TEX.length && HONGQUE_TEX[hongque] != null) {
            return HONGQUE_TEX[hongque];
        }
        if (tile.face() >= 0 && tile.face() < FACE_TEX.length
                && !(tile.face() == 37 && tile.key().startsWith("meld-"))) {
            return voidTile && tile.face() < VOID_FACE_TEX.length ? VOID_FACE_TEX[tile.face()] : FACE_TEX[tile.face()];
        }
        return SIDE_TEX[4];
    }

    private static int tintForStyle(int style) {
        if ((style & 32) != 0) return 0xFF767676;
        if ((style & 64) != 0) return 0xFF7AAEFF;
        boolean gray = (style & PlayHints.GRAY) != 0;
        if ((style & PlayHints.POINTER) != 0) return gray ? 0xFF749DB3 : 0xFFA3E3FF;
        if ((style & PlayHints.MATCH) != 0) return gray ? 0xFF96B3C0 : 0xFFDDF4FF;
        return gray ? 0xFFADADAD : 0xFFFFFFFF;
    }
    *///?} else {
    private record Table(
            BlockPos pos, List<TableScene.Tile> tiles, float rotation, TableCenter center, int rackViewer) {}

    private static final Map<BlockPos, Table> TABLES = new LinkedHashMap<>();
    //? if >=1.21 {
    private static final SequencedMap<RenderType, ByteBufferBuilder> BUFFERS = new LinkedHashMap<>();
    private static final ByteBufferBuilder SHARED = new ByteBufferBuilder(16384);
    private static final MultiBufferSource.BufferSource SOURCE =
            MultiBufferSource.immediateWithBuffers(BUFFERS, SHARED);
    private static TableTileInstances instances;
    private static final Map<BlockPos, TileOcclusion> OCCLUSION = new HashMap<>();
    private static final MultiBufferSource BATCHED =
            type -> {
                BUFFERS.computeIfAbsent(type, key -> new ByteBufferBuilder(16384));
                return SOURCE.getBuffer(type);
            };
    //?} else {
    /*private static final Map<RenderType, com.mojang.blaze3d.vertex.BufferBuilder> BUFFERS = new LinkedHashMap<>();
    private static final com.mojang.blaze3d.vertex.BufferBuilder SHARED = new com.mojang.blaze3d.vertex.BufferBuilder(16384);
    private static final MultiBufferSource.BufferSource SOURCE =
            MultiBufferSource.immediateWithBuffers(BUFFERS, SHARED);
    private static TableTileInstances instances;
    private static final Map<BlockPos, TileOcclusion> OCCLUSION = new HashMap<>();
    private static final MultiBufferSource BATCHED =
            type -> {
                BUFFERS.computeIfAbsent(type, key -> new com.mojang.blaze3d.vertex.BufferBuilder(16384));
                return SOURCE.getBuffer(type);
            };
    *///?}

    public static void beginFrame() {
        TABLES.clear();
        if (instances != null) instances.beginFrame();
    }

    static void collect(
            BlockPos pos, List<TableScene.Tile> tiles, float rotation, TableCenter center, int rackViewer) {
        TABLES.put(pos.immutable(), new Table(pos.immutable(), tiles, rotation, center, rackViewer));
    }

    public static void render() {
        var mc = Minecraft.getInstance();
        HandTilePicker.setProjectionMatrix(com.mojang.blaze3d.systems.RenderSystem.getProjectionMatrix());
        if (mc.level == null || TABLES.isEmpty()) return;
        OCCLUSION.keySet().retainAll(TABLES.keySet());
        mc.getMainRenderTarget().bindWrite(false);
        var camera = mc.gameRenderer.getMainCamera();
        var eye = camera.getPosition();
        var pose = new PoseStack();
        pose.mulPose(RenderCompat.camViewRot(camera));
        var renderBuffers = RenderBuffers.of(BATCHED, mc.font);
        //? if >=1.21 {
        var mvStack = com.mojang.blaze3d.systems.RenderSystem.getModelViewStack();
        mvStack.pushMatrix();
        mvStack.identity();
        //?} else {
        /*var mvStack = com.mojang.blaze3d.systems.RenderSystem.getModelViewStack();
        mvStack.pushPose();
        mvStack.setIdentity();
        *///?}
        com.mojang.blaze3d.systems.RenderSystem.applyModelViewMatrix();
        try {
            for (var table : TABLES.values()) {
                pose.pushPose();
                pose.translate(
                        table.pos.getX() + .5 - eye.x,
                        table.pos.getY() - eye.y,
                        table.pos.getZ() + .5 - eye.z);
                pose.mulPose(Axis.YP.rotationDegrees(table.rotation));
                for (var tile : table.tiles) TableTileShadows.render(tile, pose, renderBuffers);
                pose.popPose();
            }
            SOURCE.endBatch();
            for (var table : TABLES.values()) {
                pose.pushPose();
                pose.translate(
                        table.pos.getX() + .5 - eye.x,
                        table.pos.getY() - eye.y,
                        table.pos.getZ() + .5 - eye.z);
                pose.mulPose(Axis.YP.rotationDegrees(table.rotation));
                var lamp =
                        pose.last()
                                .pose()
                                .transformPosition(
                                        new Vector3f(0, 1.003f + TileLighting.height(), 0));
                var up = pose.last().pose().transformDirection(new Vector3f(0, 1, 0)).normalize();
                var visibility = OCCLUSION.computeIfAbsent(table.pos, key -> new TileOcclusion());
                float width = TileGeometry.WIDTH;
                visibility.update(
                        table.tiles.stream()
                                .filter(TileGeometry::isTileBody)
                                .map(
                                        tile ->
                                                new TileOcclusion.Pose(
                                                        tile.key(),
                                                        new Matrix4f()
                                                                .scaling(1 / width)
                                                                .mul(TileGeometry.localTransform(tile))
                                                                .scale(width)))
                                .toList(),
                        new Vector3f(0, (1.003f + TileLighting.height()) / width, 0));
                var mode = HandViewMode.current();
                var salasasa = SalasasaClient.INSTANCE;
                if (mode.hasRack && SeatedCamera.active() && table.rackViewer >= 0) {
                    renderRack(table.rackViewer, mode, table.tiles, pose, renderBuffers, lamp, up);
                }
                for (var tile : table.tiles) {
                    if (!TileGeometry.isTileBody(tile)) {
                        STICKS.render(tile, pose, renderBuffers, lamp, up);
                        continue;
                    }
                    boolean voidTile =
                            table.center != null
                                    && table.center.ruleMode().equals("sichuan")
                                    && tile.key().startsWith("hand-")
                                    && tile.face() >= 0
                                    && tile.face() < 27
                                    && table.center.seats().get(tile.seat()).voidSuit()
                                            == tile.face() / 9;
                    if (instances == null) instances = new TableTileInstances();
                    pose.pushPose();
                    //? if >=1.21 {
                    pose.mulPose(TileGeometry.localTransform(tile));
                    //?} else {
                    /*pose.mulPoseMatrix(TileGeometry.localTransform(tile));
                    *///?}
                    instances.add(
                            tile, new Matrix4f(pose.last().pose()), lamp, up, voidTile, visibility,
                            salasasa.board.active && table.pos.equals(salasasa.pos)
                                    ? salasasa.board.presentation.style(tile)
                                    : WorldLocalBoards.hint(mc.level.dimension(), table.pos, tile));
                    pose.popPose();
                }
                pose.popPose();
            }
            SOURCE.endBatch();
            if (instances != null) instances.draw();
        } finally {
            //? if >=1.21 {
            mvStack.popMatrix();
            //?} else {
            /*mvStack.popPose();
            *///?}
            com.mojang.blaze3d.systems.RenderSystem.applyModelViewMatrix();
            TABLES.clear();
        }
    }

    public static void close() {
        TABLES.clear();
        OCCLUSION.clear();
        //? if >=1.21 {
        BUFFERS.values().forEach(ByteBufferBuilder::close);
        BUFFERS.clear();
        SHARED.close();
        //?} else {
        /*BUFFERS.clear();
        *///?}
        if (instances != null) {
            instances.close();
            instances = null;
        }
    }
    //?}

    private static void renderRack(
            int viewer, HandViewMode mode, List<TableScene.Tile> tiles,
            PoseStack pose, RenderBuffers buffers, Vector3f lamp, Vector3f up) {
        float angle = -viewer * (float) Math.PI / 2;
        float cos = (float) Math.cos(angle);
        float sin = (float) Math.sin(angle);
        float minAlong = Float.POSITIVE_INFINITY;
        float maxAlong = Float.NEGATIVE_INFINITY;
        int handCount = 0;
        boolean hasDrawn = false;
        for (var t : tiles) {
            if (t.seat() == viewer
                    && t.key().startsWith("hand-")
                    && Math.abs(t.pitch() - mode.pitch) < 1f) {
                float along = t.x() * cos + t.z() * sin;
                if (along < minAlong) minAlong = along;
                if (along > maxAlong) maxAlong = along;
                handCount++;
                if (t.key().endsWith("-drawn")) hasDrawn = true;
            }
        }
        if (handCount > 0 && minAlong <= maxAlong) {
            int standingCount = hasDrawn ? Math.max(1, handCount - 1) : handCount;
            float reservedSpan =
                    (standingCount - 1) * TileGeometry.HAND_PITCH
                            + TileGeometry.HAND_PITCH
                            + TileGeometry.WIDTH * 0.45f;
            float targetMax = Math.max(maxAlong, minAlong + reservedSpan);
            float leftPad = TileGeometry.WIDTH * 0.72f;
            float rightPad = TileGeometry.WIDTH * 0.78f;
            RACK.render(viewer, mode, minAlong - leftPad, targetMax + rightPad, pose, buffers, lamp, up);
        }
    }
}
