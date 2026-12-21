package cn.satori.mahjong.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.resources.ResourceLocation;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Client-only avatar. No synthetic player, collision, tab list entry or skin request. */
final class RemotePlayerModel {
    private static final ModelPart HEAD = bake(CubeListBuilder.create().texOffs(0, 0).addBox(-4f, -8f, -4f, 8f, 8f, 8f));
    private static final ModelPart BODY = bake(CubeListBuilder.create().texOffs(16, 16).addBox(-4f, 0f, -2f, 8f, 12f, 4f));
    private static final ModelPart LEFT_ARM = bake(CubeListBuilder.create().texOffs(32, 48).addBox(-1f, -2f, -2f, 4f, 12f, 4f));
    private static final ModelPart RIGHT_ARM = bake(CubeListBuilder.create().texOffs(40, 16).addBox(-3f, -2f, -2f, 4f, 12f, 4f));
    private static final ModelPart LEFT_LEG = bake(CubeListBuilder.create().texOffs(16, 48).addBox(-2f, 0f, -2f, 4f, 12f, 4f));
    private static final ModelPart RIGHT_LEG = bake(CubeListBuilder.create().texOffs(0, 16).addBox(-2f, 0f, -2f, 4f, 12f, 4f));

    private static ModelPart bake(CubeListBuilder cubes) {
        MeshDefinition mesh = new MeshDefinition();
        mesh.getRoot().addOrReplaceChild("part", cubes, PartPose.ZERO);
        return LayerDefinition.create(mesh, 64, 64).bakeRoot().getChild("part");
    }

    static void draw(WorldLocalBoards.Ghost ghost, PoseStack pose, RenderBuffers buffers, int light) {
        //? if >=1.21.11 {
        /*var skin = DefaultPlayerSkin.get(UUID.nameUUIDFromBytes(ghost.name().getBytes(StandardCharsets.UTF_8)));
        ResourceLocation tex = skin.body().texturePath();
        *///?} else if >=1.20.5 {
        var skin = DefaultPlayerSkin.get(UUID.nameUUIDFromBytes(ghost.name().getBytes(StandardCharsets.UTF_8)));
        ResourceLocation tex = skin.texture();
        //?} else {
        /*ResourceLocation tex = DefaultPlayerSkin.getDefaultSkin(UUID.nameUUIDFromBytes(ghost.name().getBytes(StandardCharsets.UTF_8)));
        *///?}
        float t = Math.clamp((System.nanoTime() - ghost.started()) / 420_000_000f, 0f, 1f);
        float reach = (float) Math.sin(t * Math.PI);
        var vc = buffers.getBuffer(RenderCompat.entityTranslucent(tex));
        int tint = 0xbfffffff;

        pose.pushPose();
        pose.mulPose(Axis.YP.rotationDegrees(-90f * ghost.chair()));
        pose.translate(0, cn.satori.mahjong.TableSeatEntity.CUSHION_TOP + .75 * .9375, 2.0);
        pose.scale(.9375f, -.9375f, .9375f);

        pose.pushPose();
        pose.mulPose(Axis.XP.rotation(.17f + (ghost.discard() ? 0 : reach * .27f)));
        renderPart(HEAD, pose, vc, light, tint);
        pose.popPose();

        renderPart(BODY, pose, vc, light, tint);

        pose.pushPose();
        pose.translate(-0.31, 0.12, 0.0);
        pose.mulPose(Axis.XP.rotation(-.72f - (ghost.discard() ? reach * .87f : 0)));
        renderPart(RIGHT_ARM, pose, vc, light, tint);
        pose.popPose();

        pose.pushPose();
        pose.translate(0.31, 0.12, 0.0);
        pose.mulPose(Axis.XP.rotation(-.72f));
        renderPart(LEFT_ARM, pose, vc, light, tint);
        pose.popPose();

        pose.pushPose();
        pose.translate(-0.12, 0.75, 0.0);
        pose.mulPose(Axis.YP.rotation(.28f));
        pose.mulPose(Axis.XP.rotation(-1.45f));
        renderPart(RIGHT_LEG, pose, vc, light, tint);
        pose.popPose();

        pose.pushPose();
        pose.translate(0.12, 0.75, 0.0);
        pose.mulPose(Axis.YP.rotation(-.28f));
        pose.mulPose(Axis.XP.rotation(-1.45f));
        renderPart(LEFT_LEG, pose, vc, light, tint);
        pose.popPose();

        pose.popPose();
    }

    private static void renderPart(ModelPart part, PoseStack pose, com.mojang.blaze3d.vertex.VertexConsumer vc, int light, int tint) {
        //? if >=1.21 {
        part.render(pose, vc, light, OverlayTexture.NO_OVERLAY, tint);
        //?} else {
        /*float a = ((tint >>> 24) & 0xFF) / 255f;
        float r = ((tint >>> 16) & 0xFF) / 255f;
        float g = ((tint >>> 8) & 0xFF) / 255f;
        float b = (tint & 0xFF) / 255f;
        part.render(pose, vc, light, OverlayTexture.NO_OVERLAY, r, g, b, a);
        *///?}
    }
}
