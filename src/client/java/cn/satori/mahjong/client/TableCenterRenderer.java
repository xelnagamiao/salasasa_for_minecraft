package cn.satori.mahjong.client;

import cn.satori.mahjong.protocol.TableCenter;
import static cn.salasasa.platform.PlatformText.tr;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.math.Axis;

import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;

/** Native rendering of the same center square, score ring and wind badges as MahjongBoard3D. */
final class TableCenterRenderer {
    private static final float OUTER_BORDER_Y = TableCenter.SCORE_SURFACE_Y - TableCenter.PRINT_LAYER_STEP;
    private static final float MARKING_Y = TableCenter.SCORE_SURFACE_Y + TableCenter.PRINT_LAYER_STEP;
    private static final float INNER_SURFACE_Y = MARKING_Y + TableCenter.PRINT_LAYER_STEP;

    // Opaque, non-blended quads with depth write so center surfaces never sort over TableCenterGlyphs.
    private static final RenderType PANEL =
            RenderType.create(
                    "satori_table_center",
                    DefaultVertexFormat.POSITION_COLOR,
                    VertexFormat.Mode.QUADS,
                    256,
                    false,
                    false,
                    RenderType.CompositeState.builder()
                            .setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
                            .setTransparencyState(RenderStateShard.NO_TRANSPARENCY)
                            .setCullState(RenderStateShard.NO_CULL)
                            .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                            .setWriteMaskState(RenderStateShard.COLOR_DEPTH_WRITE)
                            .createCompositeState(false));
    void submit(TableCenter center, PoseStack pose, MultiBufferSource buffers, float indicatorPulse, boolean satoriTable) {
        float u = TableCenter.UNIT;
        rect(-218, -218, 218, 218, OUTER_BORDER_Y, 0xFF22375C, pose, buffers);
        rect(-211, -211, 211, 211, TableCenter.SCORE_SURFACE_Y, 0xFF14233D, pose, buffers);
        float inner = TableCenter.INNER_HALF / u;
        rect(-inner - 1, -inner - 1, inner + 1, inner + 1, MARKING_Y, 0xFF526D8B, pose, buffers);
        rect(-inner, -inner, inner, inner, INNER_SURFACE_Y, 0xFF0D1A30, pose, buffers);
        if (center == null) {
            text(satoriTable ? "SATORI" : "SALASASA", 0, -24, satoriTable ? 39 : 30, 0xFFF0D489, pose, buffers);
            text(tr("salasasa.center.left", 0), 0, 34, 34, 0xFFCFE0F2, pose, buffers);
            return;
        }
        float clampedPulse = Math.clamp(indicatorPulse, 0f, 1f);
        int activeBarColor = lerpColor(0xFF6B5932, 0xFFFFD866, clampedPulse);
        int players = center.seats().size();
        for (int seat = 0; seat < players; seat++) {
            var info = center.seats().get(seat);
            pose.pushPose();
            int displayed = cn.satori.mahjong.protocol.TableOrientation.displayedSeat(center.viewer(), seat, players);
            pose.mulPose(Axis.YP.rotationDegrees(displayed * 90));
            rect(
                    -212,
                    146,
                    -146,
                    212,
                    MARKING_Y,
                    info.dealer() ? 0xFFC8601E : 0xFF1E304C,
                    pose,
                    buffers);
            text(wind(info.wind()), -179, 179, 46, 0xFFF3EEE2, pose, buffers);
            rect(
                    -100,
                    124,
                    100,
                    130,
                    MARKING_Y,
                    info.active() ? activeBarColor : 0xFF344357,
                    pose,
                    buffers);
            score(info.score(), TableCenter.SCORE_RADIUS / u, 0xFFEEF2F7, pose, buffers);
            if (center.ruleMode().equals("sichuan"))
                text(
                        info.won()
                                ? tr("salasasa.center.won")
                                : info.voidSuit() < 0
                                        ? center.openingPhase().equals("exchange_three")
                                                ? tr("salasasa.center.swap")
                                                : tr("salasasa.center.choose")
                                        : tr("salasasa.center.void." + info.voidSuit()),
                        0,
                        199,
                        23,
                        info.won() ? 0xFFF0D489 : 0xFF77E0C8,
                        pose,
                        buffers);
            pose.popPose();
        }
        pose.pushPose();
        pose.mulPose(Axis.YP.rotationDegrees(center.viewer() * 90));
        boolean guobiao = center.ruleMode().equals("guobiao");
        text(
                center.ruleMode().equals("sichuan")
                        ? tr("salasasa.center.hand", center.matchRound())
                        : guobiao
                                ? tr(
                                        "salasasa.center.wind_hand",
                                        wind(center.roundWind()),
                                        wind(Math.floorMod(center.round() - 1, 4)))
                                : tr(
                                        "salasasa.center.riichi_hand",
                                        wind(center.roundWind()),
                                        center.round()),
                0,
                -40,
                guobiao ? 48 : 52,
                0xFFF0D489,
                pose,
                buffers);
        text(tr("salasasa.center.left", center.remaining()), 0, guobiao ? 40 : 44, 42, 0xFFCFE0F2, pose, buffers);
        if (center.ruleMode().equals("riichi")) text(
                tr("salasasa.center.counters", center.honba(), center.kyotaku()),
                0,
                95,
                28,
                0xFFACBFD4,
                pose,
                buffers);
        pose.popPose();
    }

    private static int lerpColor(int a, int b, float t) {
        int r = Math.round(((a >>> 16) & 0xFF) + (((b >>> 16) & 0xFF) - ((a >>> 16) & 0xFF)) * t);
        int g = Math.round(((a >>> 8) & 0xFF) + (((b >>> 8) & 0xFF) - ((a >>> 8) & 0xFF)) * t);
        int bl = Math.round((a & 0xFF) + ((b & 0xFF) - (a & 0xFF)) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    private static String wind(int value) {
        return tr("salasasa.center.wind." + value);
    }

    private void score(
            int value, float radius, int color, PoseStack pose, MultiBufferSource buffers) {
        String all = Integer.toString(value);
        boolean split = Math.abs((long) value) >= 100;
        String high = split ? all.substring(0, all.length() - 2) : all;
        String low = split ? all.substring(all.length() - 2) : "";
        float large = TableCenterGlyphs.width(high, 46), small = TableCenterGlyphs.width(low, 30);
        float width = large + small;
        text(high, -width / 2 + large / 2, radius, 46, color, pose, buffers);
        if (split) text(low, width / 2 - small / 2, radius + 7, 30, color, pose, buffers);
    }

    private void text(
            String value,
            float x,
            float z,
            float size,
            int color,
            PoseStack pose,
            MultiBufferSource buffers) {
        TableCenterGlyphs.submit(value, x, z, size, color, pose, buffers);
    }

    private void rect(
            float left,
            float top,
            float right,
            float bottom,
            float y,
            int color,
            PoseStack pose,
            MultiBufferSource buffers) {
        float u = TableCenter.UNIT;
        var matrix = pose.last();
        var vertices = buffers.getBuffer(PANEL);
        vertices.addVertex(matrix, left * u, y, bottom * u).setColor(color);
        vertices.addVertex(matrix, right * u, y, bottom * u).setColor(color);
        vertices.addVertex(matrix, right * u, y, top * u).setColor(color);
        vertices.addVertex(matrix, left * u, y, top * u).setColor(color);
    }
}
