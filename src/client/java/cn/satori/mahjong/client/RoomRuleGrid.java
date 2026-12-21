package cn.satori.mahjong.client;

import cn.salasasa.platform.PlatformText;
import cn.salasasa.platform.LobbyRules;

import static cn.salasasa.platform.PlatformText.tr;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/** Two-column option list with centered labels, centered numeric inputs, and dropdown menus for multi-choice options. */
final class RoomRuleGrid {
    static final String RIICHI_ADVANCED_KEY = "__riichi_advanced__";
    private static final int ROW_HEIGHT = 24;
    private final Map<String, String> drafts = new HashMap<>();
    private final Map<String, String> invalid = new LinkedHashMap<>();
    private List<SalasasaScreen.Option> options = List.of();
    private SalasasaScreen screen;
    private int columns = 2;
    private int firstRow, rowCount, visibleRows, x, top, width, height;
    private double grabOffset;
    private boolean dragging;

    /** EditBox that centers its value horizontally & vertically when unfocused so numbers like "0" align cleanly. */
    private static final class CenteredEditBox extends EditBox {
        CenteredEditBox(Font font, int x, int y, int width, int height, Component label) {
            super(font, x, y, width, height, label);
        }

        private void drawCentered(GuiGraphics g, Runnable superDraw) {
            if (isFocused()) {
                superDraw.run();
                return;
            }
            g.fill(getX(), getY(), getRight(), getBottom(), 0xff000000);
            g.renderOutline(getX(), getY(), getWidth(), getHeight(), 0xffa0a0a0);
            var font = Minecraft.getInstance().font;
            String val = font.plainSubstrByWidth(getValue(), Math.max(4, getWidth() - 6));
            int tx = getX() + (getWidth() - font.width(val)) / 2;
            int ty = getY() + (getHeight() - font.lineHeight) / 2 + 1;
            g.drawString(font, val, tx, ty, 0xffe0e0e0, false);
        }

        //? if >=26.4 {
        /*@Override
        public void extractWidgetRenderState(GuiGraphics g) {
            drawCentered(g, () -> super.extractWidgetRenderState(g));
        }
        *///?} else if >=26.1 {
        /*@Override
        public void extractWidgetRenderState(GuiGraphics g, int mx, int my, float dt) {
            drawCentered(g, () -> super.extractWidgetRenderState(g, mx, my, dt));
        }
        *///?} else {
        @Override
        public void renderWidget(GuiGraphics g, int mx, int my, float dt) {
            drawCentered(g, () -> super.renderWidget(g, mx, my, dt));
        }
        //?}
    }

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
        var font = Minecraft.getInstance().font;
        for (int index = firstRow * columns; index < end; index++) {
            var option = options.get(index);
            int cellX = cellX(index);
            int cellY = cellY(index) + 2;
            int cellWidth = cellWidth(index);
            int controlW = columns >= 4
                    ? Math.min(Math.max(44, cellWidth * 46 / 100), 66)
                    : Math.min(Math.max(60, cellWidth * 48 / 100), 116);
            int controlX = cellX + cellWidth - controlW;
            var tooltip = Tooltip.create(Component.literal(option.label()));

            // Special collapsible header button for Riichi advanced settings
            if (RIICHI_ADVANCED_KEY.equals(option.key())) {
                boolean expanded = screen.isRiichiAdvancedOpen();
                String caption = net.minecraft.client.resources.language.I18n.get(expanded ? "salasasa.ui.collapse_up" : "salasasa.ui.expand_down");
                var btn = screen.button(caption, controlX, cellY, controlW, () -> {
                    screen.toggleRiichiAdvanced();
                    screen.refresh();
                });
                GuiCompat.setHeight(btn, 19);
                btn.setMessage(Component.literal(caption).withStyle(st -> st.withColor(expanded ? 0xffffb65c : 0xff8ed6b8)));
                btn.setTooltip(Tooltip.create(Component.translatable("salasasa.ui.riichi_advanced_tip")));
                continue;
            }

            boolean locked = LobbyRules.jinluoLocks(option.owner(), option.key());
            var value = (locked ? effective : option.owner()).get(option.key());
            if (value == null || !value.isJsonPrimitive()) continue;

            if (locked && !value.getAsJsonPrimitive().isBoolean()) {
                var button = screen.button(PlatformText.value(value.getAsString() + " 番"), controlX, cellY, controlW, () -> {});
                GuiCompat.setHeight(button, 19);
                button.active = false;
                button.setTooltip(tooltip);
            } else if (option.values() != null) {
                // Multi-choice option -> top-layer dropdown list (RoomChoiceMenu) so full text is always readable
                int selected = option.values().asList().indexOf(value);
                String display = selected < 0 ? value.getAsString()
                        : PlatformText.value(option.choices().get(selected).getAsString());
                var choiceList = new ArrayList<RoomChoiceMenu.Choice>();
                for (int i = 0; i < option.values().size(); i++) {
                    int ci = i;
                    String label = PlatformText.value(option.choices().get(ci).getAsString());
                    choiceList.add(new RoomChoiceMenu.Choice(label, () -> {
                        option.owner().add(option.key(), option.values().get(ci));
                        screen.updateTierColors();
                        screen.refresh();
                    }));
                }
                var drop = screen.choices.button(screen, display, display, controlX, cellY, controlW, 19,
                        choiceList, Math.max(0, selected), false);
                drop.active = !locked;
                drop.setTooltip(Tooltip.create(Component.literal(option.label() + " · " + display)));
            } else if (value.getAsJsonPrimitive().isBoolean()) {
                boolean boolOn = value.getAsBoolean();
                String display = boolOn ? tr("salasasa.rule.enabled") : tr("salasasa.rule.disabled");
                Button button = screen.button(display, controlX, cellY, controlW, () -> {
                    boolean nextVal = !boolOn;
                    if ("use_custom_seed".equals(option.key())) {
                        option.owner().addProperty("use_custom_seed", nextVal);
                        if (!nextVal) {
                            option.owner().addProperty("random_seed", "0");
                            drafts.remove("random_seed");
                        }
                    } else if ("custom_hepai_limit".equals(option.key())) {
                        option.owner().addProperty("custom_hepai_limit", nextVal);
                        if (!nextVal) {
                            int def = LobbyRules.isSichuanPreset(screen.c.preset) ? 0 : 8;
                            option.owner().addProperty("hepai_limit", def);
                            drafts.remove("hepai_limit");
                            invalid.remove("hepai_limit");
                        }
                    } else {
                        LobbyRules.toggleRoomOption(option.owner(), option.key(), nextVal);
                    }
                    if (option.key().equals("jinluo_mode") && LobbyRules.jinluoEnabled(option.owner()))
                        screen.clearNumberError(invalid.get("hepai_limit"));
                    screen.updateTierColors();
                    screen.refresh();
                });
                GuiCompat.setHeight(button, 19);
                if (boolOn) button.setMessage(Component.literal(display).withStyle(st -> st.withColor(0xffffb65c)));
                button.setTooltip(Tooltip.create(Component.literal(option.label() + " · " + display)));
                button.active = !locked;
            } else {
                var field = screen.widget(new CenteredEditBox(font, controlX, cellY, controlW, 19, Component.literal(option.label())));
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
                    ? Math.min(Math.max(44, cellWidth * 46 / 100), 66)
                    : Math.min(Math.max(60, cellWidth * 48 / 100), 116);
            int labelSpace = Math.max(16, cellWidth - controlW - 6);
            boolean isHeader = RIICHI_ADVANCED_KEY.equals(option.key());
            graphics.fill(cellX, cellY + 1, cellX + cellWidth, cellY + ROW_HEIGHT - 1,
                    isHeader ? 0x33ffd479 : 0x1affffff);
            int color = isHeader ? 0xffffd479
                    : (invalid.containsKey(option.key()) && !LobbyRules.jinluoLocks(option.owner(), option.key()) ? 0xffffa58b : 0xffe2eae6);
            String label = option.label();
            if (font.width(label) > labelSpace)
                label = font.plainSubstrByWidth(label, Math.max(0, labelSpace - font.width("…"))) + "…";
            // Center label horizontally within its label column & vertically with the 19px control
            int labelX = cellX + 3 + Math.max(0, (labelSpace - font.width(label)) / 2);
            int labelY = cellY + (ROW_HEIGHT - font.lineHeight) / 2 + 1;
            graphics.drawString(font, label, labelX, labelY, color, false);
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
