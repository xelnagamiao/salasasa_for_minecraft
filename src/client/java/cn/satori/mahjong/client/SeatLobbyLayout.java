package cn.satori.mahjong.client;

import cn.satori.mahjong.TableSeating;
import net.minecraft.core.Direction;

enum SeatLobbyLayout {
    UNDER(330, 38), OUTSIDE(326, 36), SELECTION(256, 25);

    static final int ACTION_HEIGHT = 16;
    static final int FOOTER_BUTTON_HEIGHT = 21;
    static final int HEADER_PADDING = 10;
    static final int HEADER_HEIGHT = HEADER_PADDING + FOOTER_BUTTON_HEIGHT + 11;
    final int width;
    final int pitch;

    SeatLobbyLayout(int width, int pitch) {
        this.width = width;
        this.pitch = pitch;
    }

    record Slot(int x, int y, int width, int height) {}
    record Placement(Slot name, Slot profile, Slot transfer) {}

    int footer(int top) { return top + 3 * pitch + (this == SELECTION ? 25 : 3); }
    int bodyHeight() { return footer(2) + (this == UNDER ? FOOTER_BUTTON_HEIGHT + 8 : 25); }

    Placement place(int chair, int own, int x, int top, int span, boolean showTransfer) {
        // Rotate relative to the player's own seated chair so self is always at the bottom,
        // physical left is on the left, opposite is at the top, and physical right is on the right.
        int relative = Math.floorMod(chair - own, 4);
        int row = relative == 2 ? 0 : relative == 0 ? 2 : 1;
        int y = top + row * pitch;
        int gap = this == UNDER ? 14 : 8;
        int cell = (span - gap) / 2;
        int left = switch (relative) {
            case 1 -> x;
            case 3 -> x + span - cell;
            default -> x + (span - cell) / 2;
        };
        if (this == SELECTION) return new Placement(new Slot(left, y, cell, WaitingSeat.HEIGHT), null, null);
        if (this == UNDER) {
            int profile = (cell - 2) * 42 / 100;
            int actions = y + ACTION_HEIGHT + 1;
            return new Placement(new Slot(left, y, cell, ACTION_HEIGHT), new Slot(left, actions, profile, ACTION_HEIGHT),
                    new Slot(left + profile + 2, actions, cell - profile - 2, ACTION_HEIGHT));
        }
        int rail = Math.min(50, Math.max(42, cell / 3)), name = cell - rail - 2;
        int centre = x + (span - name) / 2;
        int cardY = y + (pitch - WaitingSeat.HEIGHT) / 2;
        if (row != 1) {
            int buttonY = y + (pitch - ACTION_HEIGHT) / 2;
            return new Placement(new Slot(centre, cardY, name, WaitingSeat.HEIGHT),
                    new Slot(centre - rail - 2, buttonY, rail, ACTION_HEIGHT),
                    showTransfer ? new Slot(centre + name + 2, buttonY, rail, ACTION_HEIGHT) : null);
        }
        boolean onLeft = relative == 1;
        int railX = onLeft ? left : left + name + 2;
        return new Placement(new Slot(onLeft ? left + rail + 2 : left, cardY, name, WaitingSeat.HEIGHT),
                new Slot(railX, y + (showTransfer ? 1 : (pitch - ACTION_HEIGHT) / 2), rail, ACTION_HEIGHT),
                showTransfer ? new Slot(railX, y + ACTION_HEIGHT + 3, rail, ACTION_HEIGHT) : null);
    }

    SeatLobbyLayout next() {
        return switch (this) { case UNDER -> OUTSIDE; case OUTSIDE -> SELECTION; case SELECTION -> UNDER; };
    }
}
