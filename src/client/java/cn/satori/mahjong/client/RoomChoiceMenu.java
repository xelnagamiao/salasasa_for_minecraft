package cn.satori.mahjong.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;

/**
 * An anchored choice list inside the current room or rule screen.
 * Popup items are rendered in a dedicated top-most pass so they always appear above
 * all underlying buttons, labels, and rule grids.
 */
final class RoomChoiceMenu {
    record Choice(String label, Runnable select) {}

    private final List<Button> items = new ArrayList<>();
    private List<Choice> entries = List.of();
    private Button anchor;
    private int highlighted;
    private int boxX, boxY, boxW, boxH;
    private int firstVisible, visibleRows;

    boolean open() { return anchor != null; }

    Button button(SalasasaScreen screen, String label, int x, int y, int width,
                  List<Choice> choices, int selected) {
        return button(screen, label, label, x, y, width, choices, selected);
    }

    Button button(SalasasaScreen screen, String label, String compactLabel, int x, int y, int width,
                  List<Choice> choices, int selected) {
        return button(screen, label, compactLabel, x, y, width, 19, choices, selected, false);
    }

    Button button(SalasasaScreen screen, String label, String compactLabel, int x, int y, int width, int height,
                  List<Choice> choices, int selected, boolean upward) {
        var button = new Anchor(x, y, width, height, label, compactLabel, upward,
                b -> open(screen, b, choices, selected, upward));
        button.active = !choices.isEmpty();
        button.setTooltip(Tooltip.create(Component.literal(label)));
        return screen.widget(button);
    }

    private static final class Anchor extends CompatButton {
        private final String compactLabel;
        private final boolean upward;

        Anchor(int x, int y, int width, int height, String label, String compactLabel, boolean upward, OnPress action) {
            super(x, y, width, height, Component.literal(label), action, DEFAULT_NARRATION);
            this.compactLabel = compactLabel;
            this.upward = upward;
        }

        @Override
        protected void drawButton(GuiGraphics g, int mx, int my, float dt) {
            //? if >=1.20.2 {
        GuiCompat.blitSprite(g, SalasasaScreen.BUTTON_SPRITES.get(this.active, (this.isHovered() || this.isFocused())),
                    getX(), getY(), getWidth(), getHeight());
        //?}
            var font = Minecraft.getInstance().font;
            int textWidth = Math.max(1, getWidth() - 18);
            String caption = getMessage().getString();
            if (font.width(caption) > textWidth) caption = compactLabel;
            if (font.width(caption) > textWidth)
                caption = font.plainSubstrByWidth(caption, Math.max(0, textWidth - font.width("…"))) + "…";
            int color = active ? 0xffffffff : 0xffa0a0a0;
            g.drawString(font, caption, getX() + 5, getY() + (getHeight() - font.lineHeight) / 2 + 1, color);
            int cx = getRight() - 7, cy = getY() + getHeight() / 2;
            if (upward) {
                g.fill(cx, cy - 2, cx + 1, cy - 1, color);
                g.fill(cx - 1, cy - 1, cx + 2, cy, color);
                g.fill(cx - 2, cy, cx + 3, cy + 1, color);
            } else {
                g.fill(cx - 2, cy - 1, cx + 3, cy, color);
                g.fill(cx - 1, cy, cx + 2, cy + 1, color);
                g.fill(cx, cy + 1, cx + 1, cy + 2, color);
            }
        }
    }

    private void open(SalasasaScreen screen, Button source, List<Choice> choices, int selected, boolean preferUpward) {
        close(screen);
        anchor = source;
        entries = choices;
        highlighted = Math.max(0, selected);
        var font = Minecraft.getInstance().font;
        int width = Math.min(screen.width - 6, Math.max(anchor.getWidth(), choices.stream()
                .mapToInt(c -> font.width(c.label()) + 14).max().orElse(20)));
        int x = Math.clamp(anchor.getX(), 3, screen.width - width - 3);
        int below = (screen.height - (anchor.getY() + anchor.getHeight()) - 3) / 20;
        int above = (anchor.getY() - 3) / 20;
        boolean upward = preferUpward ? above >= choices.size() || above >= below
                : below < choices.size() && above > below;
        visibleRows = Math.clamp(upward ? above : below, 1, choices.size());
        int height = visibleRows * 20;
        int y = Math.clamp(upward ? anchor.getY() - height - 1 : anchor.getY() + anchor.getHeight() + 1, 2,
                Math.max(2, screen.height - height - 2));
        boxX = x;
        boxY = y;
        boxW = width;
        boxH = height;
        firstVisible = Math.clamp(highlighted - visibleRows + 1, 0, choices.size() - visibleRows);
        for (Choice choice : choices) {
            var b = Button.builder(Component.literal(choice.label()), ignored -> select(screen, choice))
                    .bounds(x, y, width, 19)
                    .build();
            if (items.size() == selected) b.setMessage(Component.literal(choice.label()).withStyle(st -> st.withColor(0xffb65c)));
            items.add(b);
        }
        setPositions();
        focus(screen);
    }

    /** Render the open popup above every other screen widget and label. */
    void render(GuiGraphics g, int mx, int my, float dt) {
        if (!open()) return;
        GuiCompat.pushPose(g);
        GuiCompat.translateZ(g, 200);
        g.fill(boxX - 2, boxY - 2, boxX + boxW + 2, boxY + boxH + 1, 0xf2111d24);
        g.renderOutline(boxX - 2, boxY - 2, boxW + 4, boxH + 3, 0xffd9a75a);
        for (int i = firstVisible; i < firstVisible + visibleRows; i++) {
            var item = items.get(i);
            item.setFocused(i == highlighted);
            GuiCompat.renderWidget(item, g, mx, my, dt);
        }
        if (items.size() > visibleRows) {
            int thumb = Math.max(6, boxH * visibleRows / items.size());
            int y = boxY + (boxH - thumb) * firstVisible / (items.size() - visibleRows);
            g.fill(boxX + boxW, y, boxX + boxW + 1, y + thumb, 0xffd9a75a);
        }
        GuiCompat.popPose(g);
    }

    void focus(SalasasaScreen screen) {
        if (open()) screen.setFocused(items.get(highlighted));
    }

    private void setPositions() {
        for (int i = firstVisible; i < firstVisible + visibleRows; i++)
            items.get(i).setY(boxY + 20 * (i - firstVisible));
    }

    boolean scroll(SalasasaScreen screen, double delta) {
        if (!open()) return false;
        if (delta != 0) {
            firstVisible = Math.clamp(firstVisible + (delta < 0 ? 1 : -1), 0, items.size() - visibleRows);
            highlighted = Math.clamp(highlighted, firstVisible, firstVisible + visibleRows - 1);
            setPositions();
            focus(screen);
        }
        return true;
    }

    private void select(SalasasaScreen screen, Choice choice) {
        close(screen);
        choice.select().run();
    }

    void close(SalasasaScreen screen) {
        if (!open()) return;
        items.clear();
        entries = List.of();
        if (screen.children().contains(anchor)) screen.setFocused(anchor);
        anchor = null;
    }

    boolean click(SalasasaScreen screen, double mx, double my, int button) {
        if (!open()) return false;
        for (Button item : List.copyOf(items.subList(firstVisible, firstVisible + visibleRows))) {
            if (button == 0 && item.isMouseOver(mx, my))
                return GuiCompat.mouseClicked(item, mx, my, button);
        }
        close(screen);
        return true;
    }

    boolean key(SalasasaScreen screen, int key, int scanCode, int modifiers) {
        if (!open()) return false;
        if (key == InputConstants.KEY_ESCAPE) close(screen);
        else if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER || key == InputConstants.KEY_SPACE)
            select(screen, entries.get(highlighted));
        else if (key == InputConstants.KEY_UP || key == InputConstants.KEY_DOWN || key == InputConstants.KEY_TAB) {
            int step = key == InputConstants.KEY_UP || key == InputConstants.KEY_TAB && (modifiers & 1) != 0 ? -1 : 1;
            highlighted = Math.floorMod(highlighted + step, items.size());
            firstVisible = Math.clamp(firstVisible, Math.max(0, highlighted - visibleRows + 1),
                    Math.min(highlighted, items.size() - visibleRows));
            setPositions();
            focus(screen);
        }
        return true;
    }
}
