package cn.satori.mahjong.client;

import cn.salasasa.platform.PlatformText;
import cn.salasasa.platform.LobbyRules;

import static cn.salasasa.platform.PlatformText.tr;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/** Two-column option list with text on the left and control/button on the right, matching Unity CreatePanel. */
final class RoomRuleGrid {
    private static final int ROW_HEIGHT = 24;
    private final Map<String, String> drafts = new HashMap<>();
    private final Map<String, String> invalid = new LinkedHashMap<>();
    private List<SalasasaScreen.Option> options = List.of();
    private SalasasaScreen screen;
    private int columns = 2;
    private int firstRow, rowCount, visibleRows, x, top, width, height;
    private double grabOffset;
    private boolean dragging;

    void reset() {
        firstRow = 0;
        dragging = false;
        drafts.clear();
        invalid.clear();
    }

    String invalidSetting() {
        return invalid.entrySet().stream()
                .filter(entry -> !LobbyRules.jinluoLocks(screen.c.settings, entry.getKey()))
                .map(Map.Entry::getValue).findFirst().orElse(null);
    }

    void populate(SalasasaScreen screen, List<SalasasaScreen.Option> options,
                  int left, int top, int width, int bottom) {
        this.screen = screen;
        this.options = options;
        x = left;
        this.top = top;
        this.width = width;
        height = Math.max(ROW_HEIGHT, bottom - top);
        columns = width >= 380 ? 4 : (width >= 220 ? 2 : 1);
        rowCount = (options.size() + columns - 1) / columns;
        visibleRows = Math.max(1, height / ROW_HEIGHT);
        firstRow = Math.clamp(firstRow, 0, maxFirst());
        int end = Math.min(options.size(), (firstRow + visibleRows) * columns);
        var effective = LobbyRules.effectiveRoom(screen.c.settings);
        for (int index = firstRow * columns; index < end; index++) {
            var option = options.get(index);
            boolean locked = LobbyRules.jinluoLocks(option.owner(), option.key());
            var value = (locked ? effective : option.owner()).get(option.key());
            int cellX = cellX(index);
            int cellY = cellY(index) + 2;
            int cellWidth = cellWidth(index);
            int controlW = columns >= 4
                    ? Math.min(Math.max(36, cellWidth * 42 / 100), 54)
                    : Math.min(Math.max(54, cellWidth * 44 / 100), 108);
            int controlX = cellX + cellWidth - controlW;
            var tooltip = Tooltip.create(Component.literal(option.label()));
            if (locked && !value.getAsJsonPrimitive().isBoolean()) {
                var button = screen.button(PlatformText.value(value.getAsString() + " 番"), controlX, cellY, controlW, () -> {});
                button.active = false;
                button.setTooltip(tooltip);
            } else if (option.values() != null || value.getAsJsonPrimitive().isBoolean()) {
                int selected = option.values() == null ? -1 : option.values().asList().indexOf(value);
                boolean boolOn = option.values() == null && value.getAsBoolean();
                String display = option.values() == null ? (boolOn ? tr("salasasa.rule.enabled") : tr("salasasa.rule.disabled"))
                        : selected < 0 ? value.getAsString() : PlatformText.value(option.choices().get(selected).getAsString());
                Button button = screen.button(display, controlX, cellY, controlW, () -> {
                    if (option.values() == null)
                        LobbyRules.toggleRoomOption(option.owner(), option.key(), !value.getAsBoolean());
                    else option.owner().add(option.key(), option.values().get((selected + 1) % option.values().size()));
                    if (option.key().equals("jinluo_mode") && LobbyRules.jinluoEnabled(option.owner()))
                        screen.clearNumberError(invalid.get("hepai_limit"));
                    screen.refresh();
                });
                if (boolOn) button.setMessage(Component.literal(display).withColor(0xffffb65c));
                button.setTooltip(Tooltip.create(Component.literal(option.label() + " · " + display)));
                button.active = !locked && !("sichuan_exchange".equals(screen.c.preset) && option.key().equals("blood_battle"));
            } else {
                var field = screen.optionField(controlX, cellY, controlW, option.label());
                field.setTooltip(tooltip);
                if (option.key().equals("random_seed")) field.setMaxLength(66);
                field.setValue(drafts.getOrDefault(option.key(), value.getAsString()));
                field.setResponder(text -> {
                    screen.clearRuleError();
                    drafts.put(option.key(), text);
                    if (option.key().equals("random_seed") || !value.getAsJsonPrimitive().isNumber()) {
                        option.owner().addProperty(option.key(), text.strip());
                        return;
                    }
                    try {
                        option.owner().addProperty(option.key(), Integer.parseInt(text.strip()));
                        invalid.remove(option.key());
                        screen.updateTierColors();
                    } catch (NumberFormatException ex) {
                        invalid.put(option.key(), option.label());
                    }
                });
            }
        }
    }

    void render(GuiGraphics graphics, Font font) {
        graphics.fill(x, top - 2, x + width, top - 1, 0xff435854);
        int end = Math.min(options.size(), (firstRow + visibleRows) * columns);
        for (int index = firstRow * columns; index < end; index++) {
            var option = options.get(index);
            int cellX = cellX(index), cellY = cellY(index), cellWidth = cellWidth(index);
            int controlW = columns >= 4
                    ? Math.min(Math.max(36, cellWidth * 42 / 100), 54)
                    : Math.min(Math.max(54, cellWidth * 44 / 100), 108);
            int labelSpace = Math.max(16, cellWidth - controlW - 6);
            graphics.fill(cellX, cellY + 1, cellX + cellWidth, cellY + ROW_HEIGHT - 1, 0x1affffff);
            int color = invalid.containsKey(option.key()) && !LobbyRules.jinluoLocks(option.owner(), option.key()) ? 0xffffa58b : 0xffe2eae6;
            String label = option.label();
            if (font.width(label) > labelSpace)
                label = font.plainSubstrByWidth(label, Math.max(0, labelSpace - font.width("…"))) + "…";
            graphics.drawString(font, label, cellX + 3, cellY + (ROW_HEIGHT - font.lineHeight) / 2, color, false);
        }
        if (maxFirst() == 0) return;
        int bar = x + width - 4;
        int handle = handleTop();
        graphics.fill(bar, top, bar + 4, top + height, 0xff303e3d);
        graphics.fill(bar, handle, bar + 4, handle + handleHeight(), 0xffa4b7ab);
    }

    boolean scroll(double mx, double my, double distance) {
        if (maxFirst() == 0 || distance == 0 || mx < x || mx >= x + width || my < top || my >= top + height)
            return false;
        setRow(firstRow - (int) Math.copySign(Math.max(1, Math.round(Math.abs(distance))), distance));
        return true;
    }

    boolean press(double mx, double my) {
        if (maxFirst() == 0 || mx < x + width - 8 || mx >= x + width || my < top || my >= top + height)
            return false;
        dragging = true;
        int handle = handleTop();
        grabOffset = my >= handle && my < handle + handleHeight() ? my - handle : handleHeight() / 2.0;
        drag(my);
        return true;
    }

    boolean drag(double my) {
        if (!dragging) return false;
        setRow((int) Math.round((my - top - grabOffset) * maxFirst() / (height - handleHeight())));
        return true;
    }

    boolean release() {
        boolean wasDragging = dragging;
        dragging = false;
        return wasDragging;
    }

    private void setRow(int row) {
        int next = Math.clamp(row, 0, maxFirst());
        if (next == firstRow) return;
        firstRow = next;
        screen.refresh();
    }

    private int maxFirst() { return Math.max(0, rowCount - visibleRows); }
    private int handleHeight() { return Math.max(9, height * visibleRows / rowCount); }
    private int handleTop() { return top + (height - handleHeight()) * firstRow / maxFirst(); }
    private int contentWidth() { return width - (maxFirst() > 0 ? 9 : 0); }
    private int cellX(int index) { return x + (index % columns) * contentWidth() / columns; }
    private int cellY(int index) { return top + (index / columns - firstRow) * ROW_HEIGHT; }
    private int cellWidth(int index) {
        return x + (index % columns + 1) * contentWidth() / columns - cellX(index) - 4;
    }
}
