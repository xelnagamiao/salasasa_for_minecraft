package cn.satori.mahjong.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** An anchored choice list inside the current room or rule screen. */
final class RoomChoiceMenu {
    record Choice(String label, Runnable select) {}

    private final List<Button> items = new ArrayList<>();
    private List<Choice> entries = List.of();
    private Button anchor;
    private int highlighted;

    boolean open() { return anchor != null; }

    Button button(SalasasaScreen screen, String label, int x, int y, int width,
                  List<Choice> choices, int selected) {
        return button(screen, label, label, x, y, width, choices, selected);
    }

    Button button(SalasasaScreen screen, String label, String compactLabel, int x, int y, int width,
                  List<Choice> choices, int selected) {
        var button = new Anchor(x, y, width, label, compactLabel, b -> open(screen, b, choices, selected));
        button.active = !choices.isEmpty();
        button.setTooltip(Tooltip.create(Component.literal(label)));
        return screen.widget(button);
    }

    private static final class Anchor extends Button {
        private final String compactLabel;
        Anchor(int x, int y, int width, String label, String compactLabel, OnPress action) {
            super(x, y, width, 19, Component.literal(label), action, DEFAULT_NARRATION);
            this.compactLabel = compactLabel;
        }
        @Override protected void renderContents(GuiGraphics g, int mx, int my, float dt) {
            renderDefaultSprite(g);
            var font = Minecraft.getInstance().font;
            int textWidth = Math.max(1, getWidth() - 18);
            String caption = getMessage().getString();
            if (font.width(caption) > textWidth) caption = compactLabel;
            if (font.width(caption) > textWidth)
                caption = font.plainSubstrByWidth(caption, Math.max(0, textWidth - font.width("…"))) + "…";
            int color = active ? 0xffffffff : 0xffa0a0a0;
            g.drawString(font, caption, getX() + 5, getY() + (getHeight() - font.lineHeight) / 2 + 1, color);
            int cx = getRight() - 7, cy = getY() + getHeight() / 2;
            g.fill(cx - 2, cy - 1, cx + 3, cy, color);
            g.fill(cx - 1, cy, cx + 2, cy + 1, color);
            g.fill(cx, cy + 1, cx + 1, cy + 2, color);
        }
    }

    private void open(SalasasaScreen screen, Button source, List<Choice> choices, int selected) {
        close(screen);
        anchor = source;
        entries = choices;
        highlighted = Math.max(0, selected);
        var font = Minecraft.getInstance().font;
        int width = Math.min(screen.width - 6, Math.max(anchor.getWidth(), choices.stream()
                .mapToInt(c -> font.width(c.label()) + 14).max().orElse(20)));
        int x = Math.clamp(anchor.getX(), 3, screen.width - width - 3);
        int height = choices.size() * 20;
        int y = anchor.getBottom() + 1;
        if (y + height > screen.height - 2) y = Math.max(2, anchor.getY() - height - 1);
        for (Choice choice : choices) {
            var b = screen.button(choice.label(), x, y, width, () -> select(screen, choice));
            if (items.size() == selected) b.setMessage(Component.literal(choice.label()).withColor(0xffb65c));
            items.add(b);
            y += 20;
        }
        focus(screen);
    }

    void focus(SalasasaScreen screen) {
        if (open()) screen.setFocused(items.get(highlighted));
    }

    private void select(SalasasaScreen screen, Choice choice) {
        close(screen);
        choice.select().run();
    }

    void close(SalasasaScreen screen) {
        if (!open()) return;
        for (var item : items) screen.removeChoice(item);
        items.clear();
        entries = List.of();
        if (screen.children().contains(anchor)) screen.setFocused(anchor);
        anchor = null;
    }

    boolean click(SalasasaScreen screen, MouseButtonEvent event, boolean doubleClick) {
        if (!open()) return false;
        for (Button item : List.copyOf(items)) {
            if (event.button() == 0 && item.isMouseOver(event.x(), event.y()))
                return item.mouseClicked(event, doubleClick);
        }
        close(screen);
        return true;
    }

    boolean key(SalasasaScreen screen, KeyEvent event) {
        if (!open()) return false;
        int key = event.key();
        if (key == GLFW.GLFW_KEY_ESCAPE) close(screen);
        else if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_SPACE)
            select(screen, entries.get(highlighted));
        else if (key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_DOWN || key == GLFW.GLFW_KEY_TAB) {
            int step = key == GLFW.GLFW_KEY_UP || key == GLFW.GLFW_KEY_TAB && (event.modifiers() & GLFW.GLFW_MOD_SHIFT) != 0 ? -1 : 1;
            highlighted = Math.floorMod(highlighted + step, items.size());
            focus(screen);
        }
        return true;
    }
}
