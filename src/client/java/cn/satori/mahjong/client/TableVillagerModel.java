package cn.satori.mahjong.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import org.joml.Quaternionf;

/**
 * Multi-mob seated bot stand-ins with overhead ID nameplates:
 * - Tier 1 (摸打罗伯特, kind=0): Zombified Piglin / Nitwit Villager
 * - Tier 2 (牌效罗伯特, kind=2): Profession Villagers (Librarian, Cartographer, Cleric, Armorer)
 * - Tier 3 (高性能罗伯特, kind=3): Witch / Enderman / Wandering Trader
 */
final class TableVillagerModel {
    private static final ResourceLocation VILLAGER_TEX =
            ResourceLocation.withDefaultNamespace("textures/entity/villager/villager.png");
    private static final ResourceLocation NITWIT_TEX =
            ResourceLocation.withDefaultNamespace("textures/entity/villager/profession/nitwit.png");
    private static final ResourceLocation[] PROFESSION_TEX = {
            ResourceLocation.withDefaultNamespace("textures/entity/villager/profession/librarian.png"),
            ResourceLocation.withDefaultNamespace("textures/entity/villager/profession/cartographer.png"),
            ResourceLocation.withDefaultNamespace("textures/entity/villager/profession/cleric.png"),
            ResourceLocation.withDefaultNamespace("textures/entity/villager/profession/armorer.png")
    };
    private static final ResourceLocation PIGLIN_TEX =
            ResourceLocation.withDefaultNamespace("textures/entity/piglin/zombified_piglin.png");
    private static final ResourceLocation WITCH_TEX =
            ResourceLocation.withDefaultNamespace("textures/entity/witch.png");
    private static final ResourceLocation ENDERMAN_TEX =
            ResourceLocation.withDefaultNamespace("textures/entity/enderman/enderman.png");
    private static final ResourceLocation TRADER_TEX =
            ResourceLocation.withDefaultNamespace("textures/entity/wandering_trader.png");

    // Villager / Trader (64x64)
    private final ModelPart vHead, vBody, vArms, vLeftLeg, vRightLeg;
    // Villager profession overlay (slightly inflated so no z-fighting)
    private final ModelPart pHead, pBody, pArms, pLeftLeg, pRightLeg;
    // Witch (64x128) with pointed hat
    private final ModelPart wHead, wBody, wArms, wLeftLeg, wRightLeg;
    // Zombified Piglin (64x64)
    private final ModelPart zHead, zBody, zLeftArm, zRightArm, zLeftLeg, zRightLeg;
    // Enderman (64x32)
    private final ModelPart eHead, eBody, eLeftArm, eRightArm, eLeftLeg, eRightLeg;

    TableVillagerModel() {
        // Villager base (64x64)
        vHead = bake(64, 64, CubeListBuilder.create()
                .texOffs(0, 0).addBox(-4f, -10f, -4f, 8f, 10f, 8f)
                .texOffs(24, 0).addBox(-1f, -3f, -6f, 2f, 4f, 2f));
        vBody = bake(64, 64, CubeListBuilder.create()
                .texOffs(16, 20).addBox(-4f, 0f, -3f, 8f, 12f, 6f)
                .texOffs(0, 38).addBox(-4f, 0f, -3f, 8f, 13f, 6f));
        vArms = bake(64, 64, CubeListBuilder.create()
                .texOffs(44, 22).addBox(-8f, -2f, -2f, 4f, 8f, 4f)
                .texOffs(44, 22).addBox(4f, -2f, -2f, 4f, 8f, 4f)
                .texOffs(40, 38).addBox(-4f, 2f, -2f, 8f, 4f, 4f));
        vLeftLeg = bake(64, 64, CubeListBuilder.create().texOffs(0, 22).addBox(-2f, 0f, -2f, 4f, 12f, 4f));
        vRightLeg = bake(64, 64, CubeListBuilder.create().texOffs(0, 22).addBox(-2f, 0f, -2f, 4f, 12f, 4f));

        // Profession overlay (64x64, inflated by 0.25)
        var d = new CubeDeformation(0.25f);
        pHead = bake(64, 64, CubeListBuilder.create().texOffs(32, 0).addBox(-4f, -10f, -4f, 8f, 10f, 8f, d));
        pBody = bake(64, 64, CubeListBuilder.create()
                .texOffs(16, 20).addBox(-4f, 0f, -3f, 8f, 12f, 6f, d)
                .texOffs(0, 38).addBox(-4f, 0f, -3f, 8f, 13f, 6f, d));
        pArms = bake(64, 64, CubeListBuilder.create()
                .texOffs(44, 22).addBox(-8f, -2f, -2f, 4f, 8f, 4f, d)
                .texOffs(44, 22).addBox(4f, -2f, -2f, 4f, 8f, 4f, d)
                .texOffs(40, 38).addBox(-4f, 2f, -2f, 8f, 4f, 4f, d));
        pLeftLeg = bake(64, 64, CubeListBuilder.create().texOffs(0, 22).addBox(-2f, 0f, -2f, 4f, 12f, 4f, d));
        pRightLeg = bake(64, 64, CubeListBuilder.create().texOffs(0, 22).addBox(-2f, 0f, -2f, 4f, 12f, 4f, d));

        // Witch (64x128) with iconic tiered hat
        wHead = bake(64, 128, CubeListBuilder.create()
                .texOffs(0, 0).addBox(-4f, -10f, -4f, 8f, 10f, 8f)
                .texOffs(24, 0).addBox(-1f, -3f, -6f, 2f, 4f, 2f)
                .texOffs(0, 64).addBox(-5f, -10.5f, -5f, 10f, 2f, 10f)
                .texOffs(0, 76).addBox(-3.5f, -14.5f, -3.5f, 7f, 4f, 7f)
                .texOffs(0, 87).addBox(-2f, -18f, -2f, 4f, 4f, 4f));
        wBody = bake(64, 128, CubeListBuilder.create()
                .texOffs(16, 20).addBox(-4f, 0f, -3f, 8f, 12f, 6f)
                .texOffs(0, 38).addBox(-4f, 0f, -3f, 8f, 13f, 6f));
        wArms = bake(64, 128, CubeListBuilder.create()
                .texOffs(44, 22).addBox(-8f, -2f, -2f, 4f, 8f, 4f)
                .texOffs(44, 22).addBox(4f, -2f, -2f, 4f, 8f, 4f)
                .texOffs(40, 38).addBox(-4f, 2f, -2f, 8f, 4f, 4f));
        wLeftLeg = bake(64, 128, CubeListBuilder.create().texOffs(0, 22).addBox(-2f, 0f, -2f, 4f, 12f, 4f));
        wRightLeg = bake(64, 128, CubeListBuilder.create().texOffs(0, 22).addBox(-2f, 0f, -2f, 4f, 12f, 4f));

        // Zombified Piglin (64x64)
        zHead = bake(64, 64, CubeListBuilder.create()
                .texOffs(0, 0).addBox(-5f, -8f, -4f, 10f, 8f, 8f)
                .texOffs(31, 1).addBox(-2f, -4f, -5f, 4f, 4f, 1f)
                .texOffs(51, 6).addBox(-6f, -6f, -2f, 1f, 5f, 4f)
                .texOffs(39, 6).addBox(5f, -6f, -2f, 1f, 5f, 4f));
        zBody = bake(64, 64, CubeListBuilder.create().texOffs(16, 16).addBox(-4f, 0f, -2f, 8f, 12f, 4f));
        zLeftArm = bake(64, 64, CubeListBuilder.create().texOffs(32, 48).addBox(-1f, -2f, -2f, 4f, 12f, 4f));
        zRightArm = bake(64, 64, CubeListBuilder.create().texOffs(40, 16).addBox(-3f, -2f, -2f, 4f, 12f, 4f));
        zLeftLeg = bake(64, 64, CubeListBuilder.create().texOffs(16, 48).addBox(-2f, 0f, -2f, 4f, 12f, 4f));
        zRightLeg = bake(64, 64, CubeListBuilder.create().texOffs(0, 16).addBox(-2f, 0f, -2f, 4f, 12f, 4f));

        // Enderman (64x32)
        eHead = bake(64, 32, CubeListBuilder.create().texOffs(0, 0).addBox(-4f, -8f, -4f, 8f, 8f, 8f));
        eBody = bake(64, 32, CubeListBuilder.create().texOffs(32, 16).addBox(-4f, 0f, -2f, 8f, 12f, 4f));
        eLeftArm = bake(64, 32, CubeListBuilder.create().texOffs(56, 0).addBox(-1f, -2f, -1f, 2f, 14f, 2f));
        eRightArm = bake(64, 32, CubeListBuilder.create().texOffs(56, 0).addBox(-1f, -2f, -1f, 2f, 14f, 2f));
        eLeftLeg = bake(64, 32, CubeListBuilder.create().texOffs(56, 0).addBox(-1f, 0f, -1f, 2f, 14f, 2f));
        eRightLeg = bake(64, 32, CubeListBuilder.create().texOffs(56, 0).addBox(-1f, 0f, -1f, 2f, 14f, 2f));
    }

    private static ModelPart bake(int texW, int texH, CubeListBuilder cubes) {
        MeshDefinition mesh = new MeshDefinition();
        mesh.getRoot().addOrReplaceChild("part", cubes, PartPose.ZERO);
        return LayerDefinition.create(mesh, texW, texH).bakeRoot().getChild("part");
    }

    static String tierLabel(int tier) {
        return switch (tier) {
            case 3 -> "高性能罗伯特";
            case 2 -> "牌效罗伯特";
            default -> "摸打罗伯特";
        };
    }

    void submit(int chair, int tier, float time, PoseStack pose, MultiBufferSource buffers,
                Quaternionf cameraOrientation, int light) {
        pose.pushPose();
        // World-space physical chair direction: 0=South (+Z), 1=West (-X), 2=North (-Z), 3=East (+X).
        pose.mulPose(Axis.YP.rotationDegrees(-chair * 90f));
        pose.translate(0.0, 1.27, 2.06);

        float nameY = 0.62f;
        if (tier == 3) {
            int variant = Math.floorMod(chair, 3);
            if (variant == 0) {
                submitVillagerLike(WITCH_TEX, null, wHead, wBody, wArms, wLeftLeg, wRightLeg, chair, time, pose, buffers, light, 0.84f);
                nameY = 0.92f;
            } else if (variant == 1) {
                submitHumanoid(ENDERMAN_TEX, eHead, eBody, eLeftArm, eRightArm, eLeftLeg, eRightLeg, chair, time, pose, buffers, light, 0.88f);
                nameY = 0.76f;
            } else {
                submitVillagerLike(TRADER_TEX, null, vHead, vBody, vArms, vLeftLeg, vRightLeg, chair, time, pose, buffers, light, 0.84f);
            }
        } else if (tier == 2) {
            ResourceLocation prof = PROFESSION_TEX[Math.floorMod(chair, PROFESSION_TEX.length)];
            submitVillagerLike(VILLAGER_TEX, prof, vHead, vBody, vArms, vLeftLeg, vRightLeg, chair, time, pose, buffers, light, 0.84f);
        } else {
            if (chair % 2 == 0) {
                submitHumanoid(PIGLIN_TEX, zHead, zBody, zLeftArm, zRightArm, zLeftLeg, zRightLeg, chair, time, pose, buffers, light, 0.84f);
            } else {
                submitVillagerLike(VILLAGER_TEX, NITWIT_TEX, vHead, vBody, vArms, vLeftLeg, vRightLeg, chair, time, pose, buffers, light, 0.84f);
            }
        }

        // Floating ID nameplate above the bot's head, billboarded toward camera (MC 1.21.1 positive-X scale)
        pose.pushPose();
        pose.translate(0.0, nameY, 0.0);
        pose.mulPose(Axis.YP.rotationDegrees(chair * 90f));
        pose.mulPose(cameraOrientation);
        pose.scale(0.015f, -0.015f, 0.015f);
        Font font = Minecraft.getInstance().font;
        Component label = Component.literal(tierLabel(tier));
        float halfW = -font.width(label) / 2f;
        int color = tier == 3 ? 0xffffd479 : tier == 2 ? 0xff9ee8ff : 0xffe4ede9;
        font.drawInBatch(label, halfW, 0, color, false,
                pose.last().pose(), buffers, Font.DisplayMode.SEE_THROUGH, 0x990a1821, 15728880);
        font.drawInBatch(label, halfW, 0, color, false,
                pose.last().pose(), buffers, Font.DisplayMode.NORMAL, 0, 15728880);
        pose.popPose();

        pose.popPose();
    }

    private void submitVillagerLike(ResourceLocation baseTex, ResourceLocation profTex,
                                    ModelPart head, ModelPart body, ModelPart arms,
                                    ModelPart leftLeg, ModelPart rightLeg,
                                    int chair, float time, PoseStack pose, MultiBufferSource buffers,
                                    int light, float scale) {
        var baseType = RenderType.entityCutoutNoCull(baseTex);
        var profType = profTex == null ? null : RenderType.entityCutoutNoCull(profTex);
        pose.pushPose();
        pose.scale(scale, -scale, scale);

        pose.pushPose();
        pose.mulPose(Axis.XP.rotationDegrees(6f + (float) Math.sin(time * 1.6 + chair) * 2.5f));
        head.render(pose, buffers.getBuffer(baseType), light, OverlayTexture.NO_OVERLAY);
        if (profType != null) pHead.render(pose, buffers.getBuffer(profType), light, OverlayTexture.NO_OVERLAY);
        pose.popPose();

        body.render(pose, buffers.getBuffer(baseType), light, OverlayTexture.NO_OVERLAY);
        if (profType != null) pBody.render(pose, buffers.getBuffer(profType), light, OverlayTexture.NO_OVERLAY);

        pose.pushPose();
        pose.translate(0.0, 0.16, -0.06);
        pose.mulPose(Axis.XP.rotationDegrees(-43f));
        arms.render(pose, buffers.getBuffer(baseType), light, OverlayTexture.NO_OVERLAY);
        if (profType != null) pArms.render(pose, buffers.getBuffer(profType), light, OverlayTexture.NO_OVERLAY);
        pose.popPose();

        for (int side : new int[] {-1, 1}) {
            pose.pushPose();
            pose.translate(side * 0.13, 0.74, -0.02);
            pose.mulPose(Axis.XP.rotationDegrees(-82f));
            (side < 0 ? leftLeg : rightLeg).render(pose, buffers.getBuffer(baseType), light, OverlayTexture.NO_OVERLAY);
            if (profType != null) (side < 0 ? pLeftLeg : pRightLeg).render(pose, buffers.getBuffer(profType), light, OverlayTexture.NO_OVERLAY);
            pose.popPose();
        }
        pose.popPose();
    }

    private void submitHumanoid(ResourceLocation tex, ModelPart head, ModelPart body,
                                ModelPart leftArm, ModelPart rightArm, ModelPart leftLeg, ModelPart rightLeg,
                                int chair, float time, PoseStack pose, MultiBufferSource buffers,
                                int light, float scale) {
        var renderType = RenderType.entityCutoutNoCull(tex);
        pose.pushPose();
        pose.scale(scale, -scale, scale);

        pose.pushPose();
        pose.mulPose(Axis.XP.rotationDegrees(5f + (float) Math.sin(time * 1.6 + chair) * 2.5f));
        head.render(pose, buffers.getBuffer(renderType), light, OverlayTexture.NO_OVERLAY);
        pose.popPose();

        body.render(pose, buffers.getBuffer(renderType), light, OverlayTexture.NO_OVERLAY);

        for (int side : new int[] {-1, 1}) {
            pose.pushPose();
            pose.translate(side * 0.31, 0.12, -0.02);
            pose.mulPose(Axis.XP.rotationDegrees(-35f));
            (side < 0 ? leftArm : rightArm).render(pose, buffers.getBuffer(renderType), light, OverlayTexture.NO_OVERLAY);
            pose.popPose();

            pose.pushPose();
            pose.translate(side * 0.13, 0.74, -0.02);
            pose.mulPose(Axis.XP.rotationDegrees(-82f));
            (side < 0 ? leftLeg : rightLeg).render(pose, buffers.getBuffer(renderType), light, OverlayTexture.NO_OVERLAY);
            pose.popPose();
        }
        pose.popPose();
    }
}
