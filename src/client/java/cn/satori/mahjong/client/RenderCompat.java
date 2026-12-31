package cn.satori.mahjong.client;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
//? if >=1.21.11 {
/*import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
*///?} else {
import net.minecraft.client.renderer.RenderType;
//?}
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

public final class RenderCompat {
    public static final int FULL_BRIGHT = 0x00F000F0;

    private RenderCompat() {}

    public static void v(VertexConsumer vc, PoseStack.Pose mat, float x, float y, float z,
                         int r, int g, int b, int a, float u, float vv,
                         int overlay, int light, float nx, float ny, float nz) {
        //? if >=1.21 {
        vc.addVertex(mat, x, y, z).setColor(r, g, b, a).setUv(u, vv)
                .setOverlay(overlay).setLight(light).setNormal(mat, nx, ny, nz);
        //?} else {
        /*vc.vertex(mat.pose(), x, y, z).color(r, g, b, a).uv(u, vv)
                .overlayCoords(overlay).uv2(light).normal(mat.normal(), nx, ny, nz).endVertex();
        *///?}
    }

    public static void v(VertexConsumer vc, PoseStack.Pose mat, float x, float y, float z,
                         int argb, float u, float vv, int light, float nx, float ny, float nz) {
        v(vc, mat, x, y, z, (argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF, (argb >>> 24) & 0xFF,
                u, vv, OverlayTexture.NO_OVERLAY, light, nx, ny, nz);
    }

    public static void line(VertexConsumer vc, PoseStack.Pose mat,
                            float x0, float y0, float z0, float x1, float y1, float z1,
                            float r, float g, float b, float a, float nx, float ny, float nz) {
        //? if >=1.21 {
        vc.addVertex(mat, x0, y0, z0).setColor(r, g, b, a).setNormal(mat, nx, ny, nz);
        vc.addVertex(mat, x1, y1, z1).setColor(r, g, b, a).setNormal(mat, nx, ny, nz);
        //?} else {
        /*vc.vertex(mat.pose(), x0, y0, z0).color(r, g, b, a).normal(mat.normal(), nx, ny, nz).endVertex();
        vc.vertex(mat.pose(), x1, y1, z1).color(r, g, b, a).normal(mat.normal(), nx, ny, nz).endVertex();
        *///?}
    }

    public static void line(VertexConsumer vc, PoseStack.Pose mat,
                            float x0, float y0, float z0, float x1, float y1, float z1,
                            int argb, float nx, float ny, float nz) {
        line(vc, mat, x0, y0, z0, x1, y1, z1,
                ((argb >> 16) & 0xFF) / 255f, ((argb >> 8) & 0xFF) / 255f,
                (argb & 0xFF) / 255f, ((argb >>> 24) & 0xFF) / 255f, nx, ny, nz);
    }

    public static void colorV(VertexConsumer vc, Matrix4f mat, float x, float y, float z,
                              float r, float g, float b, float a) {
        //? if >=1.21 {
        vc.addVertex(mat, x, y, z).setColor(r, g, b, a);
        //?} else {
        /*vc.vertex(mat, x, y, z).color(r, g, b, a).endVertex();
        *///?}
    }

    public static void v(VertexConsumer vc, Matrix4f mat, float x, float y, float z,
                         int r, int g, int b, int a, float u, float vv,
                         int overlay, int light, float nx, float ny, float nz) {
        //? if >=1.21 {
        vc.addVertex(mat, x, y, z).setColor(r, g, b, a).setUv(u, vv)
                .setOverlay(overlay).setLight(light).setNormal(nx, ny, nz);
        //?} else {
        /*vc.vertex(mat, x, y, z).color(r, g, b, a).uv(u, vv)
                .overlayCoords(overlay).uv2(light).normal(nx, ny, nz).endVertex();
        *///?}
    }

    public static void v(VertexConsumer vc, Matrix4f mat, float x, float y, float z,
                         int r, int g, int b, int a, float u, float vv,
                         int light, float nx, float ny, float nz) {
        v(vc, mat, x, y, z, r, g, b, a, u, vv, OverlayTexture.NO_OVERLAY, light, nx, ny, nz);
    }

    public static void v(VertexConsumer vc, Matrix4f mat, float x, float y, float z,
                         int argb, float u, float vv, int light, float nx, float ny, float nz) {
        v(vc, mat, x, y, z, (argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF, (argb >>> 24) & 0xFF,
                u, vv, OverlayTexture.NO_OVERLAY, light, nx, ny, nz);
    }

    public static RenderType entitySolid(ResourceLocation tex) {
        //? if >=1.21.11 {
        /*return RenderTypes.entitySolid(tex);
        *///?} else {
        return RenderType.entitySolid(tex);
        //?}
    }

    public static RenderType entityCutout(ResourceLocation tex) {
        //? if >=1.21.11 {
        /*return RenderTypes.entityCutout(tex);
        *///?} else {
        return RenderType.entityCutout(tex);
        //?}
    }

    public static RenderType entityCutoutNoCull(ResourceLocation tex) {
        //? if >=26.1 {
        /*return RenderTypes.entityCutout(tex);
        *///?} else if >=1.21.11 {
        /*return RenderTypes.entityCutoutNoCull(tex);
        *///?} else {
        return RenderType.entityCutoutNoCull(tex);
        //?}
    }

    public static RenderType entityTranslucent(ResourceLocation tex) {
        //? if >=1.21.11 {
        /*return RenderTypes.entityTranslucent(tex);
        *///?} else {
        return RenderType.entityTranslucent(tex);
        //?}
    }

    public static RenderType lines() {
        //? if >=1.21.11 {
        /*return RenderTypes.lines();
        *///?} else {
        return RenderType.lines();
        //?}
    }

    public static RenderType lightning() {
        //? if >=1.21.11 {
        /*return RenderTypes.lightning();
        *///?} else {
        return RenderType.lightning();
        //?}
    }

    public static RenderType crumbling(ResourceLocation tex) {
        //? if >=1.21.11 {
        /*return RenderTypes.crumbling(tex);
        *///?} else {
        return RenderType.crumbling(tex);
        //?}
    }

    public static Vec3 camPos(Camera cam) {
        //? if >=1.21.11 {
        /*return cam.position();
        *///?} else {
        return cam.getPosition();
        //?}
    }

    public static float camYRot(Camera cam) {
        //? if >=1.21.11 {
        /*return cam.yRot();
        *///?} else {
        return cam.getYRot();
        //?}
    }

    public static float camXRot(Camera cam) {
        //? if >=1.21.11 {
        /*return cam.xRot();
        *///?} else {
        return cam.getXRot();
        //?}
    }

    public static Quaternionf camRot(Camera cam) {
        //? if >=1.21.11 {
        /*return new Quaternionf(cam.rotation());
        *///?} else if >=1.21 {
        return new Quaternionf(cam.rotation());
        //?} else {
        /*return cn.satori.mahjong.protocol.TableCameraRotation.fromLegacy1201(cam.rotation());
        *///?}
    }

    public static Quaternionf camViewRot(Camera cam) {
        return camRot(cam).conjugate();
    }

    public static Vector3f camLook(Camera cam) {
        //? if >=1.21.11 {
        /*return new Vector3f(cam.forwardVector());
        *///?} else {
        return cam.getLookVector();
        //?}
    }

    public static Camera mainCamera(Minecraft mc) {
        //? if >=26.2 {
        /*return mc.gameRenderer.mainCamera();
        *///?} else {
        return mc.gameRenderer.getMainCamera();
        //?}
    }

    public static Screen getScreen(Minecraft mc) {
        //? if >=26.2 {
        /*return mc.gui.screen();
        *///?} else {
        return mc.screen;
        //?}
    }

    public static void setScreen(Minecraft mc, Screen screen) {
        //? if >=26.2 {
        /*mc.gui.setScreen(screen);
        *///?} else {
        mc.setScreen(screen);
        //?}
    }

    public static boolean isHudHidden(Minecraft mc) {
        //? if >=26.2 {
        /*return mc.gui.hud.isHidden();
        *///?} else {
        return mc.options.hideGui;
        //?}
    }

    public static void setHudHidden(Minecraft mc, boolean hidden) {
        //? if >=26.2 {
        /*if (mc.gui.hud.isHidden() != hidden) mc.gui.hud.toggle();
        *///?} else {
        mc.options.hideGui = hidden;
        //?}
    }

    public static void rotate(com.mojang.blaze3d.vertex.PoseStack pose, Quaternionf q) {
        //? if >=26.3 {
        /*pose.rotate(q);
        *///?} else {
        pose.mulPose(q);
        //?}
    }

    public static org.joml.Matrix4f projectionMatrix(Minecraft mc, float fovDegrees, float aspect) {
        //? if >=26.1 {
        /*return new org.joml.Matrix4f().perspective((float) Math.toRadians(fovDegrees), aspect, 0.05f, 1024f);
        *///?} else {
        return mc.gameRenderer.getProjectionMatrix(fovDegrees);
        //?}
    }

    public static boolean isEncrypted(net.minecraft.network.Connection connection) {
        //? if >=26.2 {
        /*return !connection.isMemoryConnection();
        *///?} else {
        return connection.isEncrypted();
        //?}
    }
}
