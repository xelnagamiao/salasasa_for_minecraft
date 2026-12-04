package cn.satori.mahjong.client;

import cn.satori.mahjong.protocol.TableScene;
import cn.satori.mahjong.protocol.TileGeometry;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;

import org.joml.Matrix4f;

/**
 * Majsoul-style 3D reaction aura for claimable discards (Chi/Peng/Gang/Hu):
 * a pulsing golden base halo on the felt with 3 rising swirling light rings and vertical energy wisps.
 */
final class ReactionTileAura {
    private static final int SEGMENTS = 24;

    private ReactionTileAura() {}

    static void submit(
            TableScene.Tile tile, double timeSeconds, PoseStack pose, MultiBufferSource buffers) {
        pose.pushPose();
        // Anchor directly at the tile's table-space footprint (flat on the felt, rising along +Y)
        float scale = tile.scale();
        float halfW = (TileGeometry.WIDTH * scale) * 0.5f;
        float halfH = (TileGeometry.HEIGHT * scale) * 0.5f;
        float baseY = tile.y() - (TileGeometry.THICKNESS * scale) * 0.5f + 0.0025f;
        pose.translate(tile.x(), baseY, tile.z());
        pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(tile.yaw()));

        Matrix4f mat = pose.last().pose();
        VertexConsumer vc = buffers.getBuffer(RenderType.lightning());

        float pulse = 0.78f + 0.22f * (float) Math.sin(timeSeconds * 5.2);
        // 1. Pulsing golden base halo around the tile footprint
        float rxIn = halfW * 0.92f;
        float rzIn = halfH * 0.92f;
        float rxOut = halfW * (1.58f + 0.14f * pulse);
        float rzOut = halfH * (1.48f + 0.14f * pulse);
        drawFlatHalo(vc, mat, rxIn, rzIn, rxOut, rzOut, 0.001f, 1.0f, 0.84f, 0.22f, 0.72f * pulse);

        // 2. Three rising, swirling golden-white aura rings
        for (int ring = 0; ring < 3; ring++) {
            float phase = (float) ((timeSeconds * 0.78 + ring / 3.0) % 1.0);
            float y = 0.004f + phase * 0.115f;
            float alpha = (float) Math.sin(phase * Math.PI) * 0.78f;
            float expand = 1.08f + phase * 0.42f;
            float twist = phase * (float) Math.PI * 1.4f + ring * 2.094f;
            float bandH = 0.011f * (1.0f - 0.35f * phase);
            float r = 1.0f;
            float g = 0.80f + 0.18f * phase;
            float b = 0.22f + 0.52f * phase;
            drawSwirlRing(vc, mat, halfW * expand, halfH * expand, y, bandH, twist, r, g, b, alpha);
        }

        // 3. Four ascending spiral light ribbons hugging the tile perimeter
        for (int strand = 0; strand < 4; strand++) {
            float baseAngle = strand * ((float) Math.PI * 0.5f) + (float) (timeSeconds * 2.2);
            drawAscendingStrand(vc, mat, halfW * 1.18f, halfH * 1.16f, baseAngle, 0.095f, pulse);
        }

        pose.popPose();
    }

    private static void drawFlatHalo(
            VertexConsumer vc,
            Matrix4f mat,
            float rxIn,
            float rzIn,
            float rxOut,
            float rzOut,
            float y,
            float r,
            float g,
            float b,
            float alpha) {
        for (int i = 0; i < SEGMENTS; i++) {
            double a0 = (i * Math.PI * 2.0) / SEGMENTS;
            double a1 = ((i + 1) * Math.PI * 2.0) / SEGMENTS;
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            quad(
                    vc,
                    mat,
                    c0 * rxIn,
                    y,
                    s0 * rzIn,
                    c1 * rxIn,
                    y,
                    s1 * rzIn,
                    c1 * rxOut,
                    y,
                    s1 * rzOut,
                    c0 * rxOut,
                    y,
                    s0 * rzOut,
                    r,
                    g,
                    b,
                    alpha,
                    0.0f);
        }
    }

    private static void drawSwirlRing(
            VertexConsumer vc,
            Matrix4f mat,
            float rx,
            float rz,
            float y,
            float bandH,
            float twist,
            float r,
            float g,
            float b,
            float alpha) {
        for (int i = 0; i < SEGMENTS; i++) {
            double a0 = twist + (i * Math.PI * 2.0) / SEGMENTS;
            double a1 = twist + ((i + 1) * Math.PI * 2.0) / SEGMENTS;
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            // Gentle wave height modulation for Majsoul-like swirling ribbon feel
            float w0 = 0.006f * (float) Math.sin(a0 * 2.0);
            float w1 = 0.006f * (float) Math.sin(a1 * 2.0);
            float aMod0 = alpha * (0.55f + 0.45f * (float) Math.sin(a0 * 2.0 + 1.0));
            float aMod1 = alpha * (0.55f + 0.45f * (float) Math.sin(a1 * 2.0 + 1.0));
            float x0 = c0 * rx, z0 = s0 * rz;
            float x1 = c1 * rx, z1 = s1 * rz;
            quadDoubleSided(
                    vc,
                    mat,
                    x0,
                    y + w0,
                    z0,
                    x1,
                    y + w1,
                    z1,
                    x1,
                    y + w1 + bandH,
                    z1,
                    x0,
                    y + w0 + bandH,
                    z0,
                    r,
                    g,
                    b,
                    aMod0,
                    aMod1);
        }
    }

    private static void drawAscendingStrand(
            VertexConsumer vc,
            Matrix4f mat,
            float rx,
            float rz,
            float baseAngle,
            float height,
            float pulse) {
        int steps = 8;
        float ribbonW = 0.0055f;
        for (int i = 0; i < steps; i++) {
            float t0 = i / (float) steps;
            float t1 = (i + 1) / (float) steps;
            float a0 = baseAngle + t0 * 1.45f;
            float a1 = baseAngle + t1 * 1.45f;
            float y0 = 0.003f + t0 * height;
            float y1 = 0.003f + t1 * height;
            float rad0 = 1.0f + t0 * 0.25f;
            float rad1 = 1.0f + t1 * 0.25f;
            float x0 = (float) Math.cos(a0) * rx * rad0;
            float z0 = (float) Math.sin(a0) * rz * rad0;
            float x1 = (float) Math.cos(a1) * rx * rad1;
            float z1 = (float) Math.sin(a1) * rz * rad1;
            float al0 = (float) Math.sin(t0 * Math.PI) * 0.65f * pulse;
            float al1 = (float) Math.sin(t1 * Math.PI) * 0.65f * pulse;
            float nx0 = -(float) Math.sin(a0) * ribbonW;
            float nz0 = (float) Math.cos(a0) * ribbonW;
            float nx1 = -(float) Math.sin(a1) * ribbonW;
            float nz1 = (float) Math.cos(a1) * ribbonW;
            quadDoubleSided(
                    vc,
                    mat,
                    x0 - nx0,
                    y0,
                    z0 - nz0,
                    x0 + nx0,
                    y0,
                    z0 + nz0,
                    x1 + nx1,
                    y1,
                    z1 + nz1,
                    x1 - nx1,
                    y1,
                    z1 - nz1,
                    1.0f,
                    0.90f,
                    0.42f,
                    al0,
                    al1);
        }
    }

    private static void quad(
            VertexConsumer vc,
            Matrix4f mat,
            float x0,
            float y0,
            float z0,
            float x1,
            float y1,
            float z1,
            float x2,
            float y2,
            float z2,
            float x3,
            float y3,
            float z3,
            float r,
            float g,
            float b,
            float aInner,
            float aOuter) {
        vc.addVertex(mat, x0, y0, z0).setColor(r, g, b, aInner);
        vc.addVertex(mat, x1, y1, z1).setColor(r, g, b, aInner);
        vc.addVertex(mat, x2, y2, z2).setColor(r, g, b, aOuter);
        vc.addVertex(mat, x3, y3, z3).setColor(r, g, b, aOuter);
        // Backface so it's visible from every camera angle
        vc.addVertex(mat, x3, y3, z3).setColor(r, g, b, aOuter);
        vc.addVertex(mat, x2, y2, z2).setColor(r, g, b, aOuter);
        vc.addVertex(mat, x1, y1, z1).setColor(r, g, b, aInner);
        vc.addVertex(mat, x0, y0, z0).setColor(r, g, b, aInner);
    }

    private static void quadDoubleSided(
            VertexConsumer vc,
            Matrix4f mat,
            float x0,
            float y0,
            float z0,
            float x1,
            float y1,
            float z1,
            float x2,
            float y2,
            float z2,
            float x3,
            float y3,
            float z3,
            float r,
            float g,
            float b,
            float a0,
            float a1) {
        vc.addVertex(mat, x0, y0, z0).setColor(r, g, b, a0);
        vc.addVertex(mat, x1, y1, z1).setColor(r, g, b, a1);
        vc.addVertex(mat, x2, y2, z2).setColor(r, g, b, a1 * 0.4f);
        vc.addVertex(mat, x3, y3, z3).setColor(r, g, b, a0 * 0.4f);
        vc.addVertex(mat, x3, y3, z3).setColor(r, g, b, a0 * 0.4f);
        vc.addVertex(mat, x2, y2, z2).setColor(r, g, b, a1 * 0.4f);
        vc.addVertex(mat, x1, y1, z1).setColor(r, g, b, a1);
        vc.addVertex(mat, x0, y0, z0).setColor(r, g, b, a0);
    }
}
