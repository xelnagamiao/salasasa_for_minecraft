package cn.satori.mahjong.client;

import static cn.salasasa.platform.PlatformText.tr;

import cn.satori.mahjong.TableSeating;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/** A physical seat before a room exists. The player's ID is centred independently of its badges. */
final class WaitingSeat extends CompatButton {
    static final int HEIGHT = 21;
    static final int EAST_COLOR = SeatLobbyStyle.CURRENT.lettering.east();
    private static final int CROWN_WIDTH = 9;
    private final int chair;
    private final int own;
    private final String name;
    private final boolean signedIn, occupied, host, selected;
    private final SeatLobbyStyle style;

    static String label(int chair) {
        return switch (TableSeating.outward(chair)) {
            case NORTH -> tr("salasasa.ui.north");
            case SOUTH -> tr("salasasa.ui.south");
            case WEST -> tr("salasasa.ui.west");
            case EAST -> tr("salasasa.ui.east");
            default -> throw new IllegalArgumentException("Expected a horizontal chair");
        };
    }

    /** Wind label relative to the seated player's facing direction (self=东, right=南, opposite=西, left=北). */
    static String relativeLabel(int chair, int own) {
        return switch (Math.floorMod(chair - own, 4)) {
            case 0 -> tr("salasasa.ui.east");
            case 3 -> tr("salasasa.ui.south");
            case 2 -> tr("salasasa.ui.west");
            default -> tr("salasasa.ui.north");
        };
    }

    private static int windColor(int chair, int own, SeatLobbyStyle style) {
        return Math.floorMod(chair - own, 4) == 0
                ? style.lettering.east() : style.lettering.secondary();
    }

    WaitingSeat(SeatLobbyStyle style, int chair, int own, SeatLobbyLayout.Slot area, String name, boolean signedIn,
                boolean occupied, boolean host, boolean selected, Runnable choose) {
        super(area.x(), area.y(), area.width(), area.height(), Component.literal(relativeLabel(chair, own)).withStyle(st -> st.withColor(windColor(chair, own, style) & 0xffffff))
                        .append(Component.literal(" " + name).withStyle(st -> st.withColor((signedIn ? style.lettering.signedName() : style.lettering.text()) & 0xffffff)))
                        .append(host ? Component.literal(tr("salasasa.ui.host_suffix")).withStyle(st -> st.withColor(0xf5c153)) : Component.empty())
                        .append(style != SeatLobbyStyle.CURRENT && occupied ? Component.literal(signedIn ? tr("salasasa.ui.signed_in") : tr("salasasa.ui.signed_out")) : Component.empty()),
                button -> { if (choose != null) choose.run(); }, DEFAULT_NARRATION);
        this.style = style;
        this.chair = chair;
        this.own = own;
        this.name = name;
        this.signedIn = signedIn;
        this.occupied = occupied;
        this.host = host;
        this.selected = selected;
        active = choose != null;
    }

    int chair() { return chair; }
    boolean host() { return host; }

    @Override protected void drawButton(GuiGraphics g, int mx, int my, float dt) {
        var font = Minecraft.getInstance().font;
        int x = getX(), y = getY(), h = getHeight(), baseline = y + (h - (font.lineHeight - 1)) / 2;
        var surface = style.surface;
        var ink = style.lettering;
        g.fill(x, y, getRight(), getBottom(), active && (isHovered() || isFocused()) ? surface.hover() : surface.card());
        if (style != SeatLobbyStyle.CURRENT) g.renderOutline(x, y, getWidth(), h, surface.border());
        if (selected || isFocused()) g.renderOutline(x, y, getWidth(), h, selected ? 0xffe2bd73 : 0xffa7bfc3);
        String wind = relativeLabel(chair, own);
        int directionInk = windColor(chair, own, style), windWidth = font.width(wind);
        int gap = 4;
        int badges = (host ? CROWN_WIDTH + 2 : 0) + (signedIn ? 6 : 0);
        int reserve = 3 + Math.max(windWidth + gap, badges);
        int available = Math.max(1, getWidth() - 2 * reserve);
        String text = name;
        if (font.width(text) > available)
            text = font.plainSubstrByWidth(name, Math.max(0, available - font.width("…"))) + "…";
        int textWidth = font.width(text);
        int start = x + (getWidth() - textWidth) / 2;
        g.drawString(font, wind, start - gap - windWidth, baseline, directionInk, false);
        g.drawString(font, text, start, baseline, signedIn ? ink.signedName() : occupied ? ink.text() : ink.secondary(), false);
        int badgeX = start + textWidth + 2;
        if (host) {
            drawCrown(g, badgeX, y + (h - 7) / 2);
            badgeX += CROWN_WIDTH + 2;
        }
        if (signedIn) {
            int dotY = y + (h - 3) / 2;
            g.fill(badgeX, dotY, badgeX + 3, dotY + 3, ink.online());
        }
    }

    /** Pixel crown, independent of the player's font or Unicode resource pack. */
    private void drawCrown(GuiGraphics g, int x, int y) {
        int gold = style == SeatLobbyStyle.PAPER ? 0xff995b08 : 0xffe4a735;
        int light = style == SeatLobbyStyle.PAPER ? 0xffad7112 : 0xffffdc78;
        g.fill(x, y + 1, x + 1, y + 4, light);
        g.fill(x + 4, y, x + 5, y + 4, light);
        g.fill(x + 8, y + 1, x + 9, y + 4, light);
        g.fill(x + 1, y + 3, x + 3, y + 5, gold);
        g.fill(x + 3, y + 2, x + 6, y + 5, gold);
        g.fill(x + 6, y + 3, x + 8, y + 5, gold);
        g.fill(x + 1, y + 5, x + 8, y + 6, light);
        g.fill(x + 1, y + 6, x + 8, y + 7, 0xff91691f);
    }
}
