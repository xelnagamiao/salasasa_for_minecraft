package cn.satori.mahjong.client;

import com.google.gson.JsonArray;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;

/** The current-hand wait diamond and its private, pointer-only popup. */
final class CurrentWaitIndicator {
    private static final int RADIUS = 11;

    static int centerX(int width) { return width - RADIUS - 7; }
    static int centerY(int height) { return height - 60; }

    static boolean contains(int width, int height, double x, double y) {
        return Math.abs(x - centerX(width)) + Math.abs(y - centerY(height)) <= RADIUS + 2;
    }

    static void draw(GuiGraphics g, Font font, int width, int height, boolean hover) {
        int x = centerX(width), y = centerY(height);
        for (int dy = -RADIUS; dy <= RADIUS; dy++) {
            int span = RADIUS - Math.abs(dy);
            g.fill(x-span, y+dy, x+span+1, y+dy+1, 0xffe8cc8f);
            if (span > 1) g.fill(x-span+2, y+dy, x+span-1, y+dy+1, hover ? 0xff52665a : 0xff344a43);
        }
        g.drawCenteredString(font, I18n.get("salasasa.wait.indicator"), x, y-4, 0xfffaf1d5);
    }

    static void popup(GuiGraphics g, Font font, int width, int height, JsonArray rows, List<String> labels) {
        if (rows == null || rows.isEmpty()) return;
        int rowHeight = 20, bottom = centerY(height)-RADIUS-4;
        int perCol = Math.max(1, (bottom-24)/rowHeight);
        int cols = (rows.size()+perCol-1)/perCol;
        int cell = Math.min((width-16)/cols, 21 + labels.stream().mapToInt(font::width).max().orElse(45));
        int w = Math.max(font.width(I18n.get("salasasa.wait.title"))+8, cols*cell+8);
        int x = width-w-6, top = bottom-16-Math.min(rows.size(),perCol)*rowHeight;
        g.fill(x, top, width-6, bottom, 0xf421302d);
        g.fill(x, top, width-6, top+1, 0xffd3b982);
        g.drawString(font, I18n.get("salasasa.wait.title"), x+4, top+4, 0xfffaf1d5);
        for (int i = 0; i < rows.size(); i++) {
            int px = x+4+(i/perCol)*cell, py = top+15+(i%perCol)*rowHeight;
            int face = PlayBoard.face(rows.get(i).getAsJsonObject().get("tile").getAsInt());
            GuiTile.draw(g, face, px, py, 13, 17);
            g.drawString(font, font.plainSubstrByWidth(labels.get(i), Math.max(1,cell-17)), px+16, py+4, 0xfff5efdf);
        }
    }
}
