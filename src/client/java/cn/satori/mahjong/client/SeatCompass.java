package cn.satori.mahjong.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/** The viewed player is below the table. Turn order proceeds right, top, left. */
final class SeatCompass {
    record Slot(int x, int y, int width) {}

    static Slot position(int seat, int viewer, int x, int y, int width, int height, int cardWidth, int cardHeight) {
        int middleX = x + (width - cardWidth) / 2;
        int middleY = y + (height - cardHeight) / 2;
        return switch (Math.floorMod(seat - viewer, 4)) {
            case 0 -> new Slot(middleX, y + height - cardHeight, cardWidth);
            case 1 -> new Slot(x + width - cardWidth, middleY, cardWidth);
            case 2 -> new Slot(middleX, y, cardWidth);
            default -> new Slot(x, middleY, cardWidth);
        };
    }

    static void score(GuiGraphics graphics, Font font, Slot slot, String name, String value,
                      boolean currentTurn, boolean viewed) {
        int x = slot.x(), y = slot.y(), width = slot.width();
        graphics.fill(x, y, x + width, y + 23, 0xc51a2427);
        if (currentTurn) graphics.fill(x, y, x + 2, y + 23, 0xffffa500);
        graphics.drawString(font, font.plainSubstrByWidth(name, width - 8), x + 5, y + 2,
                viewed ? 0xffffd595 : 0xfff2f5f0, false);
        drawFittedLine(graphics, font, value, x + 5, y + 13, width, 0xffc3d1c9);
    }

    /** Both the score panel and the replay footer reserve eight pixels for horizontal padding. */
    static void drawFittedLine(GuiGraphics graphics, Font font, String value, int x, int y, int width, int color) {
        float scale = scoreScale(font.width(value), width);
        graphics.pose().pushPose();
        graphics.pose().translate(x, y + Math.round(font.lineHeight * (1 - scale) / 2), 0);
        graphics.pose().scale(scale, scale, 1f);
        graphics.drawString(font, value, 0, 0, color, false);
        graphics.pose().popPose();
    }

    static float scoreScale(int textWidth, int slotWidth) {
        return Math.min(1f, (float) (slotWidth - 8) / Math.max(1, textWidth));
    }
}
