package cn.satori.mahjong.client;

import cn.salasasa.platform.TurtleSticker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** A nine-tile palette that can stay open while play packets refresh the board. */
final class StickerPicker {
    private final Button[] items = new Button[TurtleSticker.COUNT];
    private boolean open;
    private int selected;
    private Button anchor;

    boolean open() { return open; }

    void populate(SalasasaScreen screen) {
        var c = screen.c;
        if (!c.board.active || c.board.finished() || c.spectator || c.library.table != null) {
            open = false;
            return;
        }
        String label = Component.translatable("salasasa.sticker.open").getString();
        String compact = Component.translatable("salasasa.sticker.short").getString();
        // The compact text fits the narrow vertical button and the tooltip uses the full label.
        int btnW = 16;
        int btnH = 26;
        int anchorY = Math.max(58, screen.height - 101);
        var verticalBtn = new Button(screen.width - btnW - 5, anchorY, btnW, btnH,
                Component.literal(label), b -> {
                    open = !open;
                    screen.refresh();
                    restoreFocus(screen);
                }, narration -> narration.get()) {
            @Override
            protected void renderWidget(GuiGraphics g, int mx, int my, float dt) {
                g.blitSprite(SalasasaScreen.BUTTON_SPRITES.get(this.active, this.isHoveredOrFocused()),
                        getX(), getY(), getWidth(), getHeight());
                var font = Minecraft.getInstance().font;
                int color = isHoveredOrFocused() ? 0xffffe29c : 0xffffffff;
                if (compact.length() == 2) {
                    g.drawCenteredString(font, compact.substring(0, 1), getX() + getWidth() / 2, getY() + 3, color);
                    g.drawCenteredString(font, compact.substring(1), getX() + getWidth() / 2, getY() + 14, color);
                } else {
                    g.drawCenteredString(font, compact, getX() + getWidth() / 2, getY() + (getHeight() - 8) / 2, color);
                }
            }
        };
        verticalBtn.setTooltip(Tooltip.create(Component.literal(label)));
        anchor = screen.widget(verticalBtn);
        if (!open) return;
        int cell = Math.min(28, Math.max(18, (anchor.getY() - 8) / 3));
        int x = screen.width - 6 - cell * 3;
        int y = Math.max(4, anchor.getY() - 2 - cell * 3);
        for (int i = 0; i < items.length; i++) {
            int number = i + 1;
            var title = Component.translatable("salasasa.sticker.choose", number);
            var button = new Button(x + i % 3 * cell, y + i / 3 * cell, cell, cell,
                    title, b -> choose(screen, number), narration -> narration.get()) {
                @Override protected void renderWidget(GuiGraphics g, int mx, int my, float dt) {
                    g.blitSprite(SalasasaScreen.BUTTON_SPRITES.get(this.active, this.isHoveredOrFocused()), getX(), getY(), getWidth(), getHeight());
                    int cooldown = c.board.stickers.cooldownSeconds();
                    TableStickers.image(g, number, getX() + 2, getY() + 2, cell - 4, cooldown == 0 ? 255 : 130);
                    if (cooldown > 0) g.drawCenteredString(Minecraft.getInstance().font,
                            Integer.toString(cooldown), getX() + cell / 2, getY() + (cell - 8) / 2, -1);
                }
            };
            button.setTooltip(Tooltip.create(title));
            items[i] = screen.widget(button);
        }
    }

    private void restoreFocus(SalasasaScreen screen) {
        screen.setFocused(open ? items[selected] : anchor);
    }

    private void close(SalasasaScreen screen) {
        open = false;
        screen.refresh();
        restoreFocus(screen);
    }

    private void choose(SalasasaScreen screen, int number) {
        if (screen.c.board.stickers.cooldownSeconds() > 0) return;
        screen.c.board.stickers.send(screen.c, number);
        close(screen);
    }

    boolean click(SalasasaScreen screen, double mx, double my, int button) {
        if (!open) return false;
        for (var b : items) if (button == 0 && b.isMouseOver(mx, my)) {
            b.mouseClicked(mx, my, button);
            return true;
        }
        close(screen);
        return true;
    }

    boolean key(SalasasaScreen screen, int key, int scanCode, int modifiers) {
        if (!open) return false;
        if (key >= GLFW.GLFW_KEY_1 && key <= GLFW.GLFW_KEY_9)
            choose(screen, key - GLFW.GLFW_KEY_1 + 1);
        else if (key == GLFW.GLFW_KEY_ESCAPE) close(screen);
        else if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_SPACE)
            choose(screen, selected + 1);
        else {
            int step = switch (key) {
                case GLFW.GLFW_KEY_UP -> -3;
                case GLFW.GLFW_KEY_DOWN -> 3;
                case GLFW.GLFW_KEY_LEFT -> -1;
                case GLFW.GLFW_KEY_RIGHT -> 1;
                case GLFW.GLFW_KEY_TAB -> (modifiers & GLFW.GLFW_MOD_SHIFT) == 0 ? 1 : -1;
                default -> 0;
            };
            selected = Math.floorMod(selected + step, items.length);
            restoreFocus(screen);
        }
        return true;
    }
}
