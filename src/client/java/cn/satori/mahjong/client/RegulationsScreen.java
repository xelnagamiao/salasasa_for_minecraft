package cn.satori.mahjong.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

/** Scrollable modal showing the Salasasa platform account regulations (matching Unity LoginPanel). */
final class RegulationsScreen extends CompatScreen {
    private final Screen parent;
    private final Runnable onAgree;
    private final List<FormattedCharSequence> wrapped = new ArrayList<>();
    private int left, top, panelW, panelH, bodyTop, bodyBottom, scrollOffset, visibleLines;

    RegulationsScreen(Screen parent, Runnable onAgree) {
        super(Component.translatable("salasasa.account.regulations.title"));
        this.parent = parent;
        this.onAgree = onAgree;
    }

    @Override
    protected void init() {
        panelW = Math.min(440, width - 28);
        panelH = Math.min(280, height - 24);
        left = (width - panelW) / 2;
        top = (height - panelH) / 2;
        bodyTop = top + 24;
        bodyBottom = top + panelH - 30;
        wrapped.clear();
        String body = Component.translatable("salasasa.account.regulations.body").getString();
        for (String p : body.split("\n", -1)) {
            if (p.isEmpty()) wrapped.add(FormattedCharSequence.EMPTY);
            else wrapped.addAll(font.split(Component.literal(p), panelW - 24));
        }
        visibleLines = Math.max(1, (bodyBottom - bodyTop) / 12);
        scrollOffset = Math.clamp(scrollOffset, 0, Math.max(0, wrapped.size() - visibleLines));
        int btnW = 100;
        addRenderableWidget(Button.builder(Component.translatable("salasasa.account.regulations.accept"), b -> {
            if (onAgree != null) onAgree.run();
            RenderCompat.setScreen(minecraft, parent);
        }).bounds(left + panelW / 2 - btnW - 4, bodyBottom + 6, btnW, 19).build());
        addRenderableWidget(Button.builder(Component.translatable("satori.close"), b -> onClose())
                .bounds(left + panelW / 2 + 4, bodyBottom + 6, btnW, 19).build());
    }

    //? if >=1.20.2 {
    @Override
    public boolean mouseScrolled(double mx, double my, double h, double v) {
    //?} else {
    /*@Override
    public boolean mouseScrolled(double mx, double my, double v) {
        double h = 0;
    *///?}
        if (v != 0) {
            scrollOffset = Math.clamp(scrollOffset + (v > 0 ? -2 : 2), 0, Math.max(0, wrapped.size() - visibleLines));
            return true;
        }
        //? if >=1.20.2 {
        return super.mouseScrolled(mx, my, h, v);
        //?} else {
        /*return super.mouseScrolled(mx, my, v);
        *///?}
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float dt) {
        g.fill(left - 1, top - 1, left + panelW + 1, top + panelH + 1, 0xff4c5956);
        g.fill(left, top, left + panelW, top + panelH, 0xf51c2422);
        g.fill(left, top, left + panelW, top + 2, 0xffffa63a);
        g.drawString(font, title, left + 10, top + 8, 0xffffd479, false);
        for (int i = 0; i < visibleLines && scrollOffset + i < wrapped.size(); i++) {
            g.drawString(font, wrapped.get(scrollOffset + i), left + 10, bodyTop + i * 12, 0xffe4e9e6, false);
        }
        if (wrapped.size() > visibleLines) {
            int barH = bodyBottom - bodyTop;
            int thumbH = Math.max(10, barH * visibleLines / wrapped.size());
            int thumbY = bodyTop + (barH - thumbH) * scrollOffset / Math.max(1, wrapped.size() - visibleLines);
            g.fill(left + panelW - 6, bodyTop, left + panelW - 3, bodyBottom, 0xff2b3532);
            g.fill(left + panelW - 6, thumbY, left + panelW - 3, thumbY + thumbH, 0xff9eb3aa);
        }
        super.render(g, mx, my, dt);
    }

    //? if >=1.20.2 {
    @Override public void renderBackground(GuiGraphics g, int mx, int my, float dt) {}
    //?} else {
    /*@Override public void renderBackground(GuiGraphics g) {}
    *///?}
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { RenderCompat.setScreen(minecraft, parent); }
}
