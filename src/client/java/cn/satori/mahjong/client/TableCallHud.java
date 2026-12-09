package cn.satori.mahjong.client;

import static cn.salasasa.platform.PlatformText.tr;

import cn.satori.mahjong.TableBlock;
import cn.satori.mahjong.protocol.TableAnnouncements;
import cn.satori.mahjong.protocol.TableCenter;
import cn.satori.mahjong.protocol.TableOrientation;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.level.ClipContext;

/** Projects the seated layout around the center panel and nearby calls at each seat. */
final class TableCallHud {
    private static final float ANCHOR_SCALE = .72f;

    private TableCallHud() {}

    static void renderBoard(GuiGraphics graphics, Font font, int width, int height, PlayBoard board, BlockPos table) {
        long now = board.scene().now();
        var calls = board.visibleCalls(now);
        if (table == null || calls.isEmpty()) return;

        var center = project(new Vec3(table.getX() + .5, table.getY() + TableCenter.SCORE_SURFACE_Y,
                table.getZ() + .5), width, height);
        if (center == null) return;
        float rotation = TableOrientation.sceneDegrees(board.viewer, SeatedCamera.direction());
        for (var call : calls) {
            if (call.actor() >= board.playerCount()) continue;
            int seat = board.displaySeat(call.actor());
            int relative = Math.floorMod(seat - board.viewer, 4);
            var anchor = projectSeat(table, seat, rotation, width, height);
            if (anchor == null) continue;

            if (relative == 1 || relative == 3) {
                var aligned = new HandTilePicker.Point(anchor.x(), center.y());
                draw(graphics, font, width, height, aligned, call, now, true, relative == 1 ? 1 : -1, 0);
            } else {
                double inset = height * (relative == 0 ? .075 : .039);
                var aligned = new HandTilePicker.Point(center.x(), anchor.y() + inset);
                draw(graphics, font, width, height, aligned, call, now, true, 0, relative == 0 ? 1 : -1);
            }
        }
    }

    static void renderNearby(GuiGraphics graphics) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || mc.level == null || mc.player == null) return;
        long now = System.nanoTime();
        int width = graphics.guiWidth(), height = graphics.guiHeight();
        for (var source : WorldLocalBoards.activeCalls(mc.level.dimension(), now)) {
            var camera = mc.gameRenderer.getMainCamera();
            double distance = camera.getPosition().distanceToSqr(source.pos().getCenter());
            if (distance > 16 * 16 || !TableBlock.complete(mc.level, source.pos())) continue;
            var sight = mc.level.clip(new ClipContext(camera.getPosition(), source.pos().getCenter().add(0, 1.1, 0),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc.player));
            if (sight.getType() == HitResult.Type.BLOCK && sight.getBlockPos().distManhattan(source.pos()) > 1) continue;
            var point = projectSeat(source.pos(), source.call().actor(), source.rotation(), width, height);
            if (point != null) draw(graphics, mc.font, width, height, point, source.call(), now, false,
                    point.x() <= width / 2f ? -1 : 1, 0);
        }
    }

    private static HandTilePicker.Point projectSeat(BlockPos table, int seat, float rotation, int width, int height) {
        var anchor = TableOrientation.callAnchor(seat, rotation).sub(.5f, 0, .5f)
                .mul(ANCHOR_SCALE, 1f, ANCHOR_SCALE).add(.5f, 0, .5f);
        return project(new Vec3(table.getX() + anchor.x, table.getY() + anchor.y, table.getZ() + anchor.z),
                width, height);
    }

    private static HandTilePicker.Point project(Vec3 world, int width, int height) {
        var ndc = HandTilePicker.projectWorldPoint(world);
        if (!Double.isFinite(ndc.x + ndc.y + ndc.z) || ndc.z < -1 || ndc.z >= 1
                || Math.abs(ndc.x) > 1 || Math.abs(ndc.y) > 1) return null;
        return new HandTilePicker.Point((ndc.x + 1) * width / 2, (1 - ndc.y) * height / 2);
    }

    private static void draw(GuiGraphics g, Font font, int width, int height, HandTilePicker.Point anchor,
                             TableAnnouncements.Call call, long now, boolean seated, int slideX, int slideY) {
        var style = TableCallStyle.forAction(call.action());
        float alpha = call.opacity(now);
        if (style == null || alpha < .03f) return;
        String label = tr(style.label());
        float slide = style.slides() ? 10 * call.slide(now) : 0;
        float scale = seated ? 2f : 1.5f;
        int labelWidth = font.width(label);
        if (labelWidth * scale > width - 26) scale = Math.max(1, width - 26) / (float) labelWidth;
        int panelWidth = Math.max(seated ? 44 : 36, Math.round(labelWidth * scale) + 18);
        int panelHeight = Math.round(font.lineHeight * scale) + 10;
        int half = panelWidth / 2 + 3;
        int x = Math.clamp(Math.round((float) anchor.x() + slideX * slide), half, Math.max(half, width - half));
        int margin = seated ? 36 : panelHeight / 2 + 2;
        int y = Math.clamp((int) (anchor.y() + slideY * slide), margin, Math.max(margin, height - (seated ? 62 : margin)));
        int left = x - panelWidth / 2, top = y - panelHeight / 2;
        float light = call.light(now);
        RenderSystem.enableBlend();
        g.setColor(light, light, light, alpha);
        try {
            g.blitSprite(SalasasaScreen.BUTTON_SPRITES.get(true, false), left, top, panelWidth, panelHeight);
        } finally {
            g.setColor(1, 1, 1, 1);
        }
        var pose = g.pose();
        pose.pushPose();
        pose.translate(x - labelWidth * scale / 2, y - font.lineHeight * scale / 2, 0);
        pose.scale(scale, scale, 1);
        g.drawString(font, label, 0, 0, argb(alpha, 0xFFFFFF), true);
        pose.popPose();
    }

    private static int argb(float opacity, int rgb) { return Math.round(opacity * 255) << 24 | rgb; }

}
