package cn.satori.mahjong.client;

import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/** Independent input targets keep profile lookup and host transfer on their own controls. */
final class SeatLobbyAction extends SeatLobbyButton {
    private final int chair;

    SeatLobbyAction(SeatLobbyStyle style, Role role, int chair, SeatLobbyLayout.Slot area, String label,
                    boolean enabled, String tip, Runnable action) {
        super(style, role, area.x(), area.y(), area.width(), area.height(), label, action);
        this.chair = chair;
        active = enabled;
        setTooltip(Tooltip.create(Component.literal(tip)));
    }

    int chair() { return chair; }
}
