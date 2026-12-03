package cn.satori.mahjong.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;

/** Authentic seated Minecraft Villager rendered at chairs occupied by local Robert bots. */
final class TableVillagerModel {
    private static final Identifier TEXTURE =
            Identifier.withDefaultNamespace("textures/entity/villager/villager.png");

    private final ModelPart head;
    private final ModelPart body;
    private final ModelPart arms;
    private final ModelPart leftLeg;
    private final ModelPart rightLeg;

    TableVillagerModel() {
        head = bake64(CubeListBuilder.create()
                .texOffs(0, 0).addBox(-4f, -10f, -4f, 8f, 10f, 8f)
                .texOffs(24, 0).addBox(-1f, -3f, -6f, 2f, 4f, 2f));
        body = bake64(CubeListBuilder.create()
                .texOffs(16, 20).addBox(-4f, 0f, -3f, 8f, 12f, 6f)
                .texOffs(0, 38).addBox(-4f, 0f, -3f, 8f, 13f, 6f));
        arms = bake64(CubeListBuilder.create()
                .texOffs(44, 22).addBox(-8f, -2f, -2f, 4f, 8f, 4f)
                .texOffs(44, 22).addBox(4f, -2f, -2f, 4f, 8f, 4f)
                .texOffs(40, 38).addBox(-4f, 2f, -2f, 8f, 4f, 4f));
        leftLeg = bake64(CubeListBuilder.create()
                .texOffs(0, 22).addBox(-2f, 0f, -2f, 4f, 12f, 4f));
        rightLeg = bake64(CubeListBuilder.create()
                .texOffs(0, 22).addBox(-2f, 0f, -2f, 4f, 12f, 4f));
    }

    private static ModelPart bake64(CubeListBuilder cubes) {
        MeshDefinition mesh = new MeshDefinition();
        mesh.getRoot().addOrReplaceChild("part", cubes, PartPose.ZERO);
        return LayerDefinition.create(mesh, 64, 64).bakeRoot().getChild("part");
    }

    void submit(int seat, float time, PoseStack pose, SubmitNodeCollector queue, int light) {
        var renderType = RenderTypes.entityCutoutNoCull(TEXTURE);
        pose.pushPose();
        // Chair cushion sits at y ≈ 0.62, z = 2.0; villager faces inward (-Z) toward table center.
        pose.mulPose(Axis.YP.rotationDegrees(seat * 90f));
        // Origin (neck/shoulders, local y = 0) at world y = 1.27 so hips (local y = 0.75) rest on chair at y ≈ 0.64.
        pose.translate(0.0, 1.27, 2.06);
        // Flip Y so standard Minecraft entity model coordinates (+Y down) render upright.
        pose.scale(0.84f, -0.84f, 0.84f);

        // Subtle idle head bob
        pose.pushPose();
        pose.mulPose(Axis.XP.rotationDegrees(6f + (float) Math.sin(time * 1.6 + seat) * 2.5f));
        queue.submitModelPart(head, pose, renderType, light, OverlayTexture.NO_OVERLAY, null);
        pose.popPose();

        queue.submitModelPart(body, pose, renderType, light, OverlayTexture.NO_OVERLAY, null);

        pose.pushPose();
        pose.translate(0.0, 0.16, -0.06);
        pose.mulPose(Axis.XP.rotationDegrees(-43f));
        queue.submitModelPart(arms, pose, renderType, light, OverlayTexture.NO_OVERLAY, null);
        pose.popPose();

        // Seated legs extending forward under the table rim
        for (int side : new int[] {-1, 1}) {
            pose.pushPose();
            pose.translate(side * 0.13, 0.74, -0.02);
            pose.mulPose(Axis.XP.rotationDegrees(-82f));
            queue.submitModelPart(side < 0 ? leftLeg : rightLeg, pose, renderType, light, OverlayTexture.NO_OVERLAY, null);
            pose.popPose();
        }
        pose.popPose();
    }
}
