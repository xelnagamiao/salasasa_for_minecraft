package cn.satori.mahjong.client;

import cn.satori.mahjong.SatoriMahjong;
import cn.satori.mahjong.protocol.TableCenter;

import com.google.gson.*;
import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.texture.OverlayTexture;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** High-resolution glyphs retain normal world depth, perspective and seat orientation. */
final class TableCenterGlyphs {
    private static final JsonObject ATLAS = load();
    private static final JsonObject GLYPHS = ATLAS.getAsJsonObject("glyphs");
    private static final float CELL = ATLAS.get("cell").getAsFloat();
    private static final float EM = ATLAS.get("size").getAsFloat();
    private static final int COLUMNS = ATLAS.get("columns").getAsInt();
    private static final float WIDTH = ATLAS.get("width").getAsFloat();
    private static final float HEIGHT = ATLAS.get("height").getAsFloat();

    private static JsonObject load() {
        try (var reader =
                new InputStreamReader(
                        Objects.requireNonNull(
                                TableCenterGlyphs.class.getResourceAsStream(
                                        "/assets/satori_mahjong/textures/gui/center-glyphs.json")),
                        StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static float width(String text, float size) {
        float width = 0;
        for (char c : text.toCharArray()) {
            JsonObject metric = GLYPHS.getAsJsonObject(String.valueOf(c));
            width += (metric != null ? metric.get("advance").getAsFloat() : 1.0f) * size;
        }
        return width;
    }

    private static JsonObject glyphOrNull(char character) {
        return GLYPHS.getAsJsonObject(String.valueOf(character));
    }

    static void submit(
            String text,
            float x,
            float z,
            float size,
            int color,
            PoseStack pose,
            MultiBufferSource buffers) {
        float left = x - width(text, size) / 2;
        var matrix = pose.last();
        var glyphLayer = RenderType.entityTranslucent(SatoriMahjong.id("textures/gui/center-glyphs.png"));
        float cursor = left;
        float half = size * CELL / EM / 2, u = TableCenter.UNIT;
        for (char c : text.toCharArray()) {
            JsonObject glyph = glyphOrNull(c);
            if (glyph == null) {
                float advance = size;
                float center = cursor + advance / 2;
                var font = net.minecraft.client.Minecraft.getInstance().font;
                String s = String.valueOf(c);
                pose.pushPose();
                pose.translate(center * u, TableCenter.GLYPH_Y, z * u);
                pose.mulPose(com.mojang.math.Axis.XP.rotationDegrees(90f));
                float scale = size * u / Math.max(1f, font.lineHeight);
                pose.scale(scale, scale, scale);
                font.drawInBatch(
                        s,
                        -font.width(s) / 2f,
                        -font.lineHeight / 2f,
                        color,
                        false,
                        pose.last().pose(),
                        buffers,
                        net.minecraft.client.gui.Font.DisplayMode.NORMAL,
                        0,
                        LightTexture.FULL_BRIGHT);
                pose.popPose();
                cursor += advance;
                continue;
            }
            int index = glyph.get("index").getAsInt();
            float advance = glyph.get("advance").getAsFloat() * size;
            float center = cursor + advance / 2;
            float u0 = index % COLUMNS * CELL / WIDTH,
                    v0 = index / COLUMNS * CELL / HEIGHT;
            float u1 = u0 + CELL / WIDTH, v1 = v0 + CELL / HEIGHT;
            // The fallback font can flush this layer when it switches to its own render type.
            var vertices = buffers.getBuffer(glyphLayer);
            vertices.addVertex(matrix, (center - half) * u, TableCenter.GLYPH_Y, (z + half) * u)
                    .setColor(color)
                    .setUv(u0, v1)
                    .setOverlay(OverlayTexture.NO_OVERLAY)
                    .setLight(LightTexture.FULL_BRIGHT)
                    .setNormal(matrix, 0, 1, 0);
            vertices.addVertex(matrix, (center + half) * u, TableCenter.GLYPH_Y, (z + half) * u)
                    .setColor(color)
                    .setUv(u1, v1)
                    .setOverlay(OverlayTexture.NO_OVERLAY)
                    .setLight(LightTexture.FULL_BRIGHT)
                    .setNormal(matrix, 0, 1, 0);
            vertices.addVertex(matrix, (center + half) * u, TableCenter.GLYPH_Y, (z - half) * u)
                    .setColor(color)
                    .setUv(u1, v0)
                    .setOverlay(OverlayTexture.NO_OVERLAY)
                    .setLight(LightTexture.FULL_BRIGHT)
                    .setNormal(matrix, 0, 1, 0);
            vertices.addVertex(matrix, (center - half) * u, TableCenter.GLYPH_Y, (z - half) * u)
                    .setColor(color)
                    .setUv(u0, v0)
                    .setOverlay(OverlayTexture.NO_OVERLAY)
                    .setLight(LightTexture.FULL_BRIGHT)
                    .setNormal(matrix, 0, 1, 0);
            cursor += advance;
        }
    }
}
