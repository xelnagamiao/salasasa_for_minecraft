package cn.satori.mahjong.client;

import cn.satori.mahjong.protocol.TableScene;
import cn.satori.mahjong.protocol.TileGeometry;
import cn.satori.mahjong.protocol.TileOutline;

import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;

import org.joml.Vector3f;

import java.util.List;

/** World-space outline: self-hidden edges are omitted, other occluders use the depth buffer. */
final class HandTileOutline {
    static void submit(
            TableScene.Tile tile,
            List<TileOutline.Edge> edges,
            PoseStack pose,
            MultiBufferSource buffers) {
        submit(tile, edges, pose, buffers, 0xFFEBD4A2, 2);
    }

    static void submit(
            TableScene.Tile tile,
            List<TileOutline.Edge> edges,
            PoseStack pose,
            MultiBufferSource buffers,
            int color,
            float width) {
        pose.pushPose();
        pose.mulPose(TileGeometry.localTransform(tile));
        var matrix = pose.last();
        var vertices = buffers.getBuffer(RenderType.lines());
        for (var edge : edges) {
            var a = TileOutline.corner(edge.from());
            var b = TileOutline.corner(edge.to());
            var direction = new Vector3f(b).sub(a).normalize();
            vertices.addVertex(matrix, a)
                    .setColor(color)
                    .setNormal(matrix, direction.x, direction.y, direction.z);
            vertices.addVertex(matrix, b)
                    .setColor(color)
                    .setNormal(matrix, direction.x, direction.y, direction.z);
        }
        pose.popPose();
    }
}
