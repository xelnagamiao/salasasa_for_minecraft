package cn.satori.mahjong.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/** Seat controls use the same palette as the nameplates, including keyboard focus. */
class SeatLobbyButton extends Button {
    enum Role { NORMAL, TRANSFER, PRIMARY }

    private final SeatLobbyStyle style;
    private final Role role;

    SeatLobbyButton(SeatLobbyStyle style, Role role, int x, int y, int width, int height,
                    String label, Runnable action) {
        super(x, y, width, height, Component.literal(label), button -> action.run(), DEFAULT_NARRATION);
        this.style = style;
        this.role = role;
    }

    @Override protected void renderContents(GuiGraphics g, int mx, int my, float dt) {
        if (style == SeatLobbyStyle.CURRENT) {
            if (active || role != Role.TRANSFER) {
                renderDefaultSprite(g);
                renderDefaultLabel(g.textRendererForWidget(this, GuiGraphics.HoveredTextEffects.NONE));
                return;
            }
            g.fill(getX(), getY(), getRight(), getBottom(), 0xff12191c);
            g.renderOutline(getX(), getY(), getWidth(), getHeight(), 0xff293437);
            var font = Minecraft.getInstance().font;
            g.drawCenteredString(font, getMessage(), getX() + getWidth() / 2,
                    getY() + (getHeight() - font.lineHeight) / 2 + 1, 0xff778181);
            return;
        }
        var surface = style.surface;
        var text = style.lettering;
        boolean focus = active && isHoveredOrFocused();
        int fill, edge, ink;
        if (!active) {
            if (role == Role.TRANSFER) {
                fill = 0xff14191d;
                edge = 0xff465156;
                ink = 0xffa4adb1;
            } else {
                boolean paper = style == SeatLobbyStyle.PAPER;
                fill = paper ? 0xffd8d4c8 : 0xff353c40;
                edge = paper ? 0xffa7a399 : 0xff687176;
                ink = paper ? 0xff555650 : 0xffbdc6ca;
            }
        } else if (role == Role.PRIMARY) {
            fill = surface.primary();
            edge = focus ? text.onPrimary() : surface.border();
            ink = text.onPrimary();
        } else {
            fill = focus ? surface.hover() : surface.button();
            edge = focus ? text.text() : surface.border();
            ink = text.text();
        }
        g.fill(getX(), getY(), getRight(), getBottom(), fill);
        g.renderOutline(getX(), getY(), getWidth(), getHeight(), edge);
        if (focus) g.renderOutline(getX() + 1, getY() + 1, getWidth() - 2, getHeight() - 2, edge);
        var font = Minecraft.getInstance().font;
        String label = getMessage().getString();
        int available = Math.max(1, getWidth() - 6);
        if (font.width(label) > available)
            label = font.plainSubstrByWidth(label, Math.max(0, available - font.width("…"))) + "…";
        g.drawString(font, label, getX() + (getWidth() - font.width(label)) / 2,
                getY() + (getHeight() - font.lineHeight) / 2 + 1, ink, false);
    }
}
