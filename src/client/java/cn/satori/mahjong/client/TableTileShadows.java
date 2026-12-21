package cn.satori.mahjong.client;

import cn.satori.mahjong.SatoriMahjong;
import cn.satori.mahjong.protocol.TableScene;
import cn.satori.mahjong.protocol.TileContactShadow;

import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.renderer.texture.OverlayTexture;

/** Soft contact darkening on the real tabletop, respecting the world's depth buffer. */
final class TableTileShadows {
    static void render(TableScene.Tile tile, PoseStack pose, RenderBuffers buffers) {
        var shadow = TileContactShadow.footprint(tile);
        if (shadow.isEmpty()) return;
        var bounds = shadow.get();
        pose.pushPose();
        //? if >=1.21 {
        if (tile.viewTransform() != null) pose.mulPose(tile.viewTransform().matrix());
        //?} else {
        /*if (tile.viewTransform() != null) pose.mulPoseMatrix(tile.viewTransform().matrix());
        *///?}
        var matrix = pose.last();
        var vertices = buffers.getBuffer(RenderCompat.entityTranslucent(
                SatoriMahjong.id("textures/block/furniture/ivory.png")));
        float[] xs = {bounds.minX(), bounds.minX(), bounds.maxX(), bounds.maxX()};
        float[] zs = {bounds.minZ(), bounds.maxZ(), bounds.maxZ(), bounds.minZ()};
        for (int i = 0; i < 4; i++) {
            RenderCompat.v(vertices, matrix, xs[i], TileContactShadow.SURFACE, zs[i],
                    0, 0, 0, Math.round(bounds.opacity() * 0.65f * 255f), .5f, .5f,
                    OverlayTexture.NO_OVERLAY, RenderCompat.FULL_BRIGHT, 0, 1, 0);
        }
        pose.popPose();
    }
}
