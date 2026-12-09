package cn.satori.mahjong.client;

import static cn.salasasa.platform.PlatformText.tr;

import cn.salasasa.platform.TableActionCatalog;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/** Styling for private, currently legal choices in the decision panel. */
record TableActionButtonStyle(String label, int accent) {
    private static final Map<TableActionCatalog, TableActionButtonStyle> STYLES = Map.ofEntries(
            entry(TableActionCatalog.CHI, "chow", 0x10B721),
            entry(TableActionCatalog.PENG, "pung", 0x24B4D1),
            entry(TableActionCatalog.GANG, "melded_kong", 0x4744CD),
            entry(TableActionCatalog.ANGANG, "concealed_kong", 0x4744CD),
            entry(TableActionCatalog.JIAGANG, "added_kong", 0x4744CD),
            entry(TableActionCatalog.HU, "win", 0xFF4E4E),
            entry(TableActionCatalog.TSUMO, "self_drawn", 0xFF4E4E),
            entry(TableActionCatalog.FLOWER, "replace_flower", 0xC46CD6),
            entry(TableActionCatalog.NUKI, "nuki", 0xC46CD6),
            entry(TableActionCatalog.SUPPLEMENT, "supplement", 0xC46CD6),
            entry(TableActionCatalog.RAINBOW, "rainbow", 0xC46CD6),
            entry(TableActionCatalog.DOUBLE, "double", 0xD6976C),
            entry(TableActionCatalog.RIICHI, "riichi", 0xFFC14E),
            entry(TableActionCatalog.SHANGHAI_READY, "shanghai_ready", 0xFFC14E),
            entry(TableActionCatalog.TIANTING, "beijing_ready", 0xFFC14E),
            entry(TableActionCatalog.JINGDIAO, "nanchang_ready", 0xFFC14E),
            entry(TableActionCatalog.PASS, "pass", 0x8C8886),
            entry(TableActionCatalog.FORCE_PASS, "forced_pass", 0x676461),
            entry(TableActionCatalog.CANCEL, "cancel", 0x8C8886));

    private static Map.Entry<TableActionCatalog, TableActionButtonStyle> entry(TableActionCatalog action, String label,
                                                                              int accent) {
        return Map.entry(action, new TableActionButtonStyle("salasasa.action." + label, accent));
    }

    static TableActionButtonStyle forAction(TableActionCatalog action) {
        return action == null ? null : STYLES.get(action);
    }

    String caption() { return tr(label); }

    Button createButton(String title, int x, int y, int width, Runnable press) {
        return new Button(x, y, width, 20, Component.literal(title), button -> press.run(), message -> message.get()) {
            @Override
            protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
                super.renderWidget(graphics, mouseX, mouseY, delta);
                int alpha = active ? (isHoveredOrFocused() ? 255 : 204) : 102;
                graphics.fill(getX() + 4, getBottom() - 4, getRight() - 4, getBottom() - 2, alpha << 24 | accent);
            }
        };
    }
}
