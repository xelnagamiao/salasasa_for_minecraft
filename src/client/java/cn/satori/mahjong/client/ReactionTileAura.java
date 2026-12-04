package cn.satori.mahjong.client;

import cn.satori.mahjong.protocol.TableScene;
import cn.satori.mahjong.protocol.TileGeometry;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;

import org.joml.Matrix4f;

/**
 * A rectangular pool of light and rising particles mark a claimable discard.
 */
final class ReactionTileAura {
    /** 0 = A (Champagne Gold), 1 = B (Ethereal Cyan-White), 2 = C (Warm Amber + Wisps), 3 = D (Minimalist). */
    static volatile int activeVariant = 0;

    private ReactionTileAura() {}

    static void submit(
            TableScene.Tile tile, double timeSeconds, PoseStack pose, MultiBufferSource buffers) {
        pose.pushPose();
        float scale = tile.scale();
        float halfW = (TileGeometry.WIDTH * scale) * 0.5f;
        float halfH = (TileGeometry.HEIGHT * scale) * 0.5f;
        float baseY = tile.y() - (TileGeometry.THICKNESS * scale) * 0.5f + 0.0018f;
        pose.translate(tile.x(), baseY, tile.z());
        pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(tile.yaw()));

        Matrix4f mat = pose.last().pose();
        VertexConsumer vc = buffers.getBuffer(RenderType.lightning());

        float pulse = 0.84f + 0.16f * (float) Math.sin(timeSeconds * 3.8);
        PlayPreferences.auraStyle(); // ensure saved preference is loaded
        int variant = activeVariant;

        float r1, g1, b1; // primary light color
        float r2, g2, b2; // highlight / particle core color
        float rise, baseAlpha;
        int particleCount;
        boolean wisps = false;

        switch (variant) {
            case 1 -> { // B: Ethereal Cyan-White
                r1 = 0.45f; g1 = 0.88f; b1 = 1.00f;
                r2 = 0.88f; g2 = 0.98f; b2 = 1.00f;
                rise = 0.095f;
                baseAlpha = 0.55f;
                particleCount = 18;
            }
            case 2 -> { // C: Warm Amber + Fine Rising Light Wisps
                r1 = 1.00f; g1 = 0.72f; b1 = 0.24f;
                r2 = 1.00f; g2 = 0.94f; b2 = 0.68f;
                rise = 0.105f;
                baseAlpha = 0.60f;
                particleCount = 16;
                wisps = true;
            }
            case 3 -> { // D: Minimalist Subtle Warm-White
                r1 = 1.00f; g1 = 0.90f; b1 = 0.66f;
                r2 = 1.00f; g2 = 0.97f; b2 = 0.86f;
                rise = 0.055f;
                baseAlpha = 0.42f;
                particleCount = 10;
            }
            default -> { // A: Majsoul Classic Champagne Gold
                r1 = 1.00f; g1 = 0.84f; b1 = 0.42f;
                r2 = 1.00f; g2 = 0.96f; b2 = 0.76f;
                rise = 0.085f;
                baseAlpha = 0.54f;
                particleCount = 18;
            }
        }

        // Fill the visible perimeter under the tile, then soften the outer edge on the felt.
        float inW = halfW * 1.02f;
        float inH = halfH * 1.02f;
        float midW = halfW * 1.24f;
        float midH = halfH * 1.20f;
        float outW = halfW * 1.50f;
        float outH = halfH * 1.42f;
        flatQuad(vc, mat, -inW, 0, -inH, inW, 0, -inH, inW, 0, inH, -inW, 0, inH,
                r1, g1, b1, baseAlpha * .48f * pulse);
        // Inner crisp rim fading into soft outer skirt
        drawFeatheredRectRing(vc, mat, inW, inH, midW, midH, 0.0006f, r2, g2, b2, baseAlpha * pulse, baseAlpha * 0.36f * pulse);
        drawFeatheredRectRing(vc, mat, midW, midH, outW, outH, 0.0003f, r1, g1, b1, baseAlpha * 0.36f * pulse, 0.0f);

        // Each emitter rises in place so no sweep crosses the printed tile face.
        for (int i = 0; i < particleCount; i++) {
            float seed = i / (float) particleCount;
            float speed = (variant == 3 ? 0.32f : 0.48f) + (i % 4) * 0.07f;
            float phase = (float) ((timeSeconds * speed + seed * 4.37) % 1.0);
            float edge = seed * 4.0f;
            float spread = 1.06f + (i % 3) * 0.07f + phase * 0.08f;
            float rw = halfW * spread;
            float rz = halfH * spread;
            float px;
            float pz;
            if (edge < 1.0f) {
                px = -rw + edge * 2.0f * rw;
                pz = -rz;
            } else if (edge < 2.0f) {
                px = rw;
                pz = -rz + (edge - 1.0f) * 2.0f * rz;
            } else if (edge < 3.0f) {
                px = rw - (edge - 2.0f) * 2.0f * rw;
                pz = rz;
            } else {
                px = -rw;
                pz = rz - (edge - 3.0f) * 2.0f * rz;
            }
            float py = 0.004f + phase * (rise * 1.25f);
            float fade = (float) Math.sin(phase * Math.PI);
            float alpha = fade * fade * (variant == 3 ? 0.62f : 0.85f);
            float pr = (i % 2 == 0) ? r2 : r1;
            float pg = (i % 2 == 0) ? g2 : g1;
            float pb = (i % 2 == 0) ? b2 : b1;
            if (wisps) {
                float w = 0.0018f * (1.0f - 0.3f * phase);
                float h = (0.014f + (i % 3) * 0.005f) * (1.0f - 0.25f * phase);
                drawWisp(vc, mat, px, py, pz, w, h, pr, pg, pb, alpha);
            } else {
                float s = (0.0022f + (i % 3) * 0.0007f) * (1.0f - 0.35f * phase);
                drawSoftMote(vc, mat, px, py, pz, s, pr, pg, pb, alpha);
            }
        }

        pose.popPose();
    }

    private static void drawFeatheredRectRing(
            VertexConsumer vc,
            Matrix4f mat,
            float iw,
            float ih,
            float ow,
            float oh,
            float y,
            float r,
            float g,
            float b,
            float aIn,
            float aOut) {
        // 4 trapezoidal strips with smooth alpha gradient from inner edge (aIn) to outer edge (aOut)
        gradQuad(vc, mat, -iw, y, -ih, iw, y, -ih, ow, y, -oh, -ow, y, -oh, r, g, b, aIn, aOut);
        gradQuad(vc, mat, iw, y, ih, -iw, y, ih, -ow, y, oh, ow, y, oh, r, g, b, aIn, aOut);
        gradQuad(vc, mat, -iw, y, ih, -iw, y, -ih, -ow, y, -oh, -ow, y, oh, r, g, b, aIn, aOut);
        gradQuad(vc, mat, iw, y, -ih, iw, y, ih, ow, y, oh, ow, y, -oh, r, g, b, aIn, aOut);
    }

    private static void drawSoftMote(
            VertexConsumer vc,
            Matrix4f mat,
            float x,
            float y,
            float z,
            float s,
            float r,
            float g,
            float b,
            float a) {
        // Two ultra-fine crossed vertical diamonds (soft luminous speck from any 3D angle)
        flatQuad(vc, mat, x, y + s, z, x + s, y, z, x, y - s, z, x - s, y, z, r, g, b, a);
        flatQuad(vc, mat, x, y + s, z, x, y, z + s, x, y - s, z, x, y, z - s, r, g, b, a);
    }

    private static void drawWisp(
            VertexConsumer vc,
            Matrix4f mat,
            float x,
            float y,
            float z,
            float w,
            float h,
            float r,
            float g,
            float b,
            float a) {
        // Slender ascending vertical light filament (bright core fading at top and bottom)
        gradQuad(vc, mat, x - w, y, z, x + w, y, z, x + w * 0.4f, y + h, z, x - w * 0.4f, y + h, z, r, g, b, a, 0.0f);
        gradQuad(vc, mat, x, y, z - w, x, y, z + w, x, y + h, z + w * 0.4f, x, y + h, z - w * 0.4f, r, g, b, a, 0.0f);
    }

    private static void gradQuad(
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
        vc.addVertex(mat, x1, y1, z1).setColor(r, g, b, a0);
        vc.addVertex(mat, x2, y2, z2).setColor(r, g, b, a1);
        vc.addVertex(mat, x3, y3, z3).setColor(r, g, b, a1);
        // Backface for full 3D visibility
        vc.addVertex(mat, x3, y3, z3).setColor(r, g, b, a1);
        vc.addVertex(mat, x2, y2, z2).setColor(r, g, b, a1);
        vc.addVertex(mat, x1, y1, z1).setColor(r, g, b, a0);
        vc.addVertex(mat, x0, y0, z0).setColor(r, g, b, a0);
    }

    private static void flatQuad(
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
            float a) {
        gradQuad(vc, mat, x0, y0, z0, x1, y1, z1, x2, y2, z2, x3, y3, z3, r, g, b, a, a);
    }
}
