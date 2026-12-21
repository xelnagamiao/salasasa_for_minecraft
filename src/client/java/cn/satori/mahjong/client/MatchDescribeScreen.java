package cn.satori.mahjong.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

/** Unity-style MatchDescribePanel modal showing tier rules, pt settlement, timers, and rank admission. */
final class MatchDescribeScreen extends CompatScreen {
    private final Screen parent;
    private final String group;
    private final List<FormattedCharSequence> lines = new ArrayList<>();
    private int left, top, panelW, panelH, bodyTop, bodyBottom, scroll, maxScroll;

    MatchDescribeScreen(Screen parent, String group) {
        super(Component.translatable("salasasa.ranked.guide." + guideGroup(group) + ".title"));
        this.parent = parent;
        this.group = guideGroup(group);
    }

    private static String guideGroup(String group) {
        return switch (group) {
            case "guobiao", "riichi", "sanma", "qingque", "hongque", "sichuan" -> group;
            default -> "other";
        };
    }

    @Override
    protected void init() {
        panelW = Math.min(440, width - 28);
        panelH = Math.min(260, height - 28);
        left = (width - panelW) / 2;
        top = (height - panelH) / 2;
        bodyTop = top + 24;
        bodyBottom = top + panelH - 30;

        lines.clear();
        int wrapW = panelW - 22;
        String body = Component.translatable("salasasa.ranked.guide." + group + ".body").getString();
        for (String paragraph : body.split("\n", -1)) {
            if (paragraph.isEmpty()) {
                lines.add(FormattedCharSequence.EMPTY);
            } else {
                lines.addAll(font.split(Component.literal(paragraph), wrapW));
            }
        }
        int lineH = font.lineHeight + 3;
        int visible = Math.max(1, (bodyBottom - bodyTop) / lineH);
        maxScroll = Math.max(0, lines.size() - visible);
        scroll = Math.clamp(scroll, 0, maxScroll);

        addRenderableWidget(
                Button.builder(Component.translatable("salasasa.ranked.guide.ok"), b -> onClose())
                        .bounds(left + (panelW - 96) / 2, top + panelH - 24, 96, 18)
                        .build());
    }

    //? if >=1.20.2 {
    @Override
    public boolean mouseScrolled(double mx, double my, double hx, double vy) {
    //?} else {
    /*@Override
    public boolean mouseScrolled(double mx, double my, double vy) {
        double hx = 0;
    *///?}
        if (maxScroll > 0 && vy != 0) {
            scroll = Math.clamp(scroll + (vy < 0 ? 1 : -1), 0, maxScroll);
            return true;
        }
        //? if >=1.20.2 {
        return super.mouseScrolled(mx, my, hx, vy);
        //?} else {
        /*return super.mouseScrolled(mx, my, vy);
        *///?}
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float delta) {
        g.fill(0, 0, width, height, 0x88000000);
        g.fill(left - 1, top - 1, left + panelW + 1, top + panelH + 1, 0xff456270);
        g.fill(left, top, left + panelW, top + panelH, 0xf517272e);
        g.fill(left, top, left + panelW, top + 2, 0xffffa63a);
        g.drawString(font, title, left + 10, top + 9, 0xffffd479, false);

        g.fill(left + 8, bodyTop - 2, left + panelW - 8, bodyBottom + 2, 0x55101b24);
        int lineH = font.lineHeight + 3;
        int visible = Math.max(1, (bodyBottom - bodyTop) / lineH);
        for (int i = 0; i < visible && scroll + i < lines.size(); i++) {
            g.drawString(font, lines.get(scroll + i), left + 12, bodyTop + i * lineH + 2, 0xffe4ede9, false);
        }
        if (maxScroll > 0) {
            int trackH = bodyBottom - bodyTop;
            int thumbH = Math.max(12, trackH * visible / Math.max(1, lines.size()));
            int thumbY = bodyTop + (trackH - thumbH) * scroll / maxScroll;
            g.fill(left + panelW - 11, bodyTop, left + panelW - 8, bodyBottom, 0xff263b47);
            g.fill(left + panelW - 11, thumbY, left + panelW - 8, thumbY + thumbH, 0xff8bd5dd);
        }
        super.render(g, mx, my, delta);
    }

    //? if >=1.20.2 {
    @Override public void renderBackground(GuiGraphics g, int mx, int my, float dt) {}
    //?} else {
    /*@Override public void renderBackground(GuiGraphics g) {}
    *///?}

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        RenderCompat.setScreen(minecraft, parent);
    }
}
