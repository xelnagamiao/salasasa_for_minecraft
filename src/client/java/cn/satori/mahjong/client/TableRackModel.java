package cn.satori.mahjong.client;

import cn.satori.mahjong.protocol.TileGeometry;
import cn.satori.mahjong.protocol.TileLighting;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.renderer.MultiBufferSource;

import org.joml.Vector3f;

import java.util.EnumMap;
import java.util.Map;

/**
 * Three finalized, clean, zero-occlusion 3D tile rack designs (原版 / 极简 / 和风鸟居)
 * with modular undistorted end-ornaments and smooth dynamic width shrinking on Chi / Peng / Gang.
 */
final class TableRackModel {
    private static final float HAND_AWAY =
            1.342f - Math.max(.015f + TileGeometry.HEIGHT / 2, .055f + TileGeometry.THICKNESS / 2)
                    + HandViewMode.EDGE_PUSH;

    /**
     * Modular parts:
     * - span*: unit-length (1 block = 16 ModelPart units, x in [-8, +8]) scaled smoothly along X.
     * - left* / right*: fixed-width end pieces placed at +/- span/2 with zero X distortion.
     */
    private record Mesh(
            ModelPart spanBody,
            ModelPart spanTrim,
            ModelPart spanBase,
            ModelPart leftBody,
            ModelPart leftTrim,
            ModelPart leftGem,
            ModelPart rightBody,
            ModelPart rightTrim,
            ModelPart rightGem,
            ModelPart centerGem,
            boolean minimalNoGem) {}

    private final Map<HandViewMode.RackShape, Mesh> meshes = new EnumMap<>(HandViewMode.RackShape.class);

    // Smooth per-frame animated rack bounds along seat axis
    private float smoothMin = Float.NaN;
    private float smoothMax = Float.NaN;
    private int lastSeat = -1;
    private long lastNanos = 0L;

    TableRackModel() {
        ModelPart unitBase = ElectricTableModel.bake(
                CubeListBuilder.create().addBox(-8.0f, 0.0f, -0.82f, 16.0f, 0.16f, 1.64f));

        // 1. CLASSIC (原版 — 羽翼流光)
        meshes.put(HandViewMode.RackShape.CLASSIC, new Mesh(
                ElectricTableModel.bake(CubeListBuilder.create()
                        .addBox(-8.0f, -1.36f, -0.92f, 16.0f, 0.13f, 1.82f)
                        .addBox(-8.0f, -1.36f, -0.92f, 16.0f, 0.96f, 0.14f)),
                ElectricTableModel.bake(CubeListBuilder.create()
                        .addBox(-8.0f, -1.38f, 0.84f, 16.0f, 0.17f, 0.14f)
                        .addBox(-8.0f, -0.32f, -0.94f, 16.0f, 0.12f, 0.16f)),
                unitBase,
                ElectricTableModel.bake(CubeListBuilder.create()
                        .addBox(-0.45f, -1.36f, -0.92f, 0.45f, 0.56f, 1.84f)),
                ElectricTableModel.bake(CubeListBuilder.create()
                        .addBox(-0.75f, -1.36f, -0.52f, 0.30f, 0.34f, 1.18f)
                        .addBox(-0.32f, -1.38f, 0.84f, 0.32f, 0.17f, 0.14f)),
                ElectricTableModel.bake(CubeListBuilder.create()
                        .addBox(-0.62f, -0.98f, -0.22f, 0.28f, 0.28f, 0.44f)),
                ElectricTableModel.bake(CubeListBuilder.create()
                        .addBox(0.0f, -1.36f, -0.92f, 0.45f, 0.56f, 1.84f)),
                ElectricTableModel.bake(CubeListBuilder.create()
                        .addBox(0.45f, -1.36f, -0.52f, 0.30f, 0.34f, 1.18f)
                        .addBox(0.0f, -1.38f, 0.84f, 0.32f, 0.17f, 0.14f)),
                ElectricTableModel.bake(CubeListBuilder.create()
                        .addBox(0.34f, -0.98f, -0.22f, 0.28f, 0.28f, 0.44f)),
                ElectricTableModel.bake(CubeListBuilder.create()
                        .addBox(-0.42f, -1.39f, 0.92f, 0.84f, 0.15f, 0.10f)),
                false));

        // 2. MINIMAL (极简 — 纯净一字条，绝不露出木色/杂色，仅使用 body + trim 两色)
        meshes.put(HandViewMode.RackShape.MINIMAL, new Mesh(
                ElectricTableModel.bake(CubeListBuilder.create()
                        .addBox(-8.0f, -1.36f, -0.90f, 16.0f, 0.14f, 1.78f)
                        .addBox(-8.0f, -1.36f, -0.90f, 16.0f, 0.86f, 0.13f)),
                ElectricTableModel.bake(CubeListBuilder.create()
                        .addBox(-8.0f, -1.37f, 0.86f, 16.0f, 0.14f, 0.09f)
                        .addBox(-8.0f, -0.48f, -0.91f, 16.0f, 0.08f, 0.14f)),
                unitBase,
                null, null, null, null, null, null, null,
                true));

        // 3. TORII (和风鸟居 — 两侧双层飞檐鸟居翼柱，收缩时飞檐保持精致不变形)
        meshes.put(HandViewMode.RackShape.TORII, new Mesh(
                ElectricTableModel.bake(CubeListBuilder.create()
                        .addBox(-8.0f, -1.36f, -0.92f, 16.0f, 0.13f, 1.82f)
                        .addBox(-8.0f, -1.36f, -0.92f, 16.0f, 0.82f, 0.14f)),
                ElectricTableModel.bake(CubeListBuilder.create()
                        .addBox(-8.0f, -1.38f, 0.84f, 16.0f, 0.16f, 0.14f)),
                unitBase,
                ElectricTableModel.bake(CubeListBuilder.create()
                        .addBox(-0.46f, -1.36f, -0.96f, 0.46f, 1.18f, 0.42f)),
                ElectricTableModel.bake(CubeListBuilder.create()
                        .addBox(-1.25f, -0.22f, -1.04f, 1.55f, 0.16f, 0.62f)
                        .addBox(-0.85f, -0.56f, -0.98f, 1.05f, 0.12f, 0.48f)
                        .addBox(-0.30f, -1.38f, 0.84f, 0.30f, 0.16f, 0.14f)),
                ElectricTableModel.bake(CubeListBuilder.create()
                        .addBox(-0.36f, -1.39f, 0.86f, 0.48f, 0.18f, 0.16f)),
                ElectricTableModel.bake(CubeListBuilder.create()
                        .addBox(0.0f, -1.36f, -0.96f, 0.46f, 1.18f, 0.42f)),
                ElectricTableModel.bake(CubeListBuilder.create()
                        .addBox(-0.30f, -0.22f, -1.04f, 1.55f, 0.16f, 0.62f)
                        .addBox(-0.20f, -0.56f, -0.98f, 1.05f, 0.12f, 0.48f)
                        .addBox(0.0f, -1.38f, 0.84f, 0.30f, 0.16f, 0.14f)),
                ElectricTableModel.bake(CubeListBuilder.create()
                        .addBox(-0.12f, -1.39f, 0.86f, 0.48f, 0.18f, 0.16f)),
                ElectricTableModel.bake(CubeListBuilder.create()
                        .addBox(-0.62f, -0.62f, -0.98f, 1.24f, 0.34f, 0.14f)),
                false));
    }

    void render(
            int seat,
            HandViewMode mode,
            float targetMinAlong,
            float targetMaxAlong,
            PoseStack pose,
            MultiBufferSource buffers,
            Vector3f lamp,
            Vector3f up) {
        if (!mode.hasRack) return;

        long now = System.nanoTime();
        if (Float.isNaN(smoothMin) || seat != lastSeat || lastNanos == 0L) {
            smoothMin = targetMinAlong;
            smoothMax = targetMaxAlong;
            lastSeat = seat;
        } else {
            float dt = Math.min(0.1f, Math.max(0.001f, (now - lastNanos) / 1_000_000_000f));
            float alpha = 1f - (float) Math.exp(-dt * 14f);
            smoothMin += (targetMinAlong - smoothMin) * alpha;
            smoothMax += (targetMaxAlong - smoothMax) * alpha;
        }
        lastNanos = now;

        float spanBlocks = Math.max(TileGeometry.WIDTH * 1.6f, smoothMax - smoothMin);
        float centerAlong = (smoothMin + smoothMax) * 0.5f;

        HandViewMode.RackStyle style = HandViewMode.rackStyle();
        Mesh mesh = meshes.getOrDefault(HandViewMode.rackShape(), meshes.get(HandViewMode.RackShape.CLASSIC));

        float angle = -seat * (float) Math.PI / 2;
        float cos = (float) Math.cos(angle);
        float sin = (float) Math.sin(angle);
        float rx = centerAlong * cos - HAND_AWAY * sin;
        float rz = centerAlong * sin + HAND_AWAY * cos;

        float rad = (float) Math.toRadians(mode.pitch);
        float halfHeight =
                (TileGeometry.HEIGHT * (float) Math.cos(rad)
                                + TileGeometry.THICKNESS * Math.abs((float) Math.sin(rad)))
                        / 2;
        float tileCenterY = 1.003f + HandViewMode.RACK_LIFT + halfHeight;

        int light = net.minecraft.client.renderer.LightTexture.FULL_BRIGHT;
        int overlay = net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY;
        var bodyBuf = buffers.getBuffer(TableTileMaterial.furniture(style.bodyMat));
        var trimBuf = buffers.getBuffer(TableTileMaterial.furniture(style.trimMat));
        var gemBuf = mesh.minimalNoGem ? trimBuf : buffers.getBuffer(TableTileMaterial.furniture(style.gemMat));

        // 1. Felt-contacting base pad (scaled smoothly along X to match current hand span)
        pose.pushPose();
        pose.translate(rx, 1.003f, rz);
        pose.mulPose(Axis.YP.rotationDegrees(seat * 90f));
        pose.scale(spanBlocks, 1f, 1f);
        mesh.spanBase.render(pose, bodyBuf, light, overlay);
        pose.popPose();

        // 2. Tilted cradle frame
        pose.pushPose();
        pose.translate(rx, tileCenterY, rz);
        pose.mulPose(Axis.YP.rotationDegrees(seat * 90f));
        pose.mulPose(Axis.XP.rotationDegrees(mode.pitch));

        // Center stretchable rail
        pose.pushPose();
        pose.scale(spanBlocks, 1f, 1f);
        mesh.spanBody.render(pose, bodyBuf, light, overlay);
        mesh.spanTrim.render(pose, trimBuf, light, overlay);
        pose.popPose();

        // Center ornament (unscaled)
        if (mesh.centerGem != null) {
            mesh.centerGem.render(pose, gemBuf, light, overlay);
        }

        // Left fixed-width ornament (unscaled, anchored to -span/2)
        if (mesh.leftBody != null || mesh.leftTrim != null || mesh.leftGem != null) {
            pose.pushPose();
            pose.translate(-spanBlocks * 0.5f, 0f, 0f);
            if (mesh.leftBody != null) mesh.leftBody.render(pose, bodyBuf, light, overlay);
            if (mesh.leftTrim != null) mesh.leftTrim.render(pose, trimBuf, light, overlay);
            if (mesh.leftGem != null) mesh.leftGem.render(pose, gemBuf, light, overlay);
            pose.popPose();
        }

        // Right fixed-width ornament (unscaled, anchored to +span/2)
        if (mesh.rightBody != null || mesh.rightTrim != null || mesh.rightGem != null) {
            pose.pushPose();
            pose.translate(spanBlocks * 0.5f, 0f, 0f);
            if (mesh.rightBody != null) mesh.rightBody.render(pose, bodyBuf, light, overlay);
            if (mesh.rightTrim != null) mesh.rightTrim.render(pose, trimBuf, light, overlay);
            if (mesh.rightGem != null) mesh.rightGem.render(pose, gemBuf, light, overlay);
            pose.popPose();
        }

        pose.popPose();
    }
}
