package cn.satori.mahjong.client;

import cn.salasasa.platform.TurtleSticker;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

/** Short-lived emotes belong to the player's seat and never enter the replay action stream. */
final class TableStickers {
    private final int[] stickers = new int[4];
    private final long[] received = new long[4];
    private long sent;

    void clear() {
        Arrays.fill(stickers, 0);
        sent = 0;
    }

    void clearSeat(int seat) {
        if (seat >= 0 && seat < 4) stickers[seat] = 0;
    }

    void show(int seat, int sticker) {
        if (seat < 0 || seat >= 4 || sticker == 0) return;
        stickers[seat] = sticker;
        received[seat] = System.nanoTime();
    }

    int cooldownSeconds() {
        if (sent == 0) return 0;
        long remaining = TurtleSticker.COOLDOWN_NANOS - (System.nanoTime() - sent);
        return (int) Math.max(0, (remaining + 999_999_999L) / 1_000_000_000L);
    }

    void send(SalasasaClient client, int number) {
        if (!client.board.active || client.board.finished() || client.spectator
                || client.library.table != null || cooldownSeconds() > 0) return;
        sent = System.nanoTime();
        client.action(TurtleSticker.request(client.board.id, number));
    }

    static void image(GuiGraphics g, int sticker, int x, int y, int size, int alpha) {
        String language = Minecraft.getInstance().getLanguageManager().getSelected();
        var texture = ResourceLocation.fromNamespaceAndPath("salasasa_for_minecraft",
                TurtleSticker.texturePath(sticker, language));
        int source = 534;
        GuiCompat.blitTinted(g, texture, x, y, size, size, 0f, 0f, source, source, source, source,
                1f, 1f, 1f, Math.clamp(alpha / 255f, 0f, 1f));
    }

    void draw(GuiGraphics g, int seat, int viewer, SeatCompass.Slot slot, int width, int height) {
        if (stickers[seat] == 0) return;
        double seconds = (System.nanoTime() - received[seat]) / 1e9;
        if (seconds >= 2.85) {
            stickers[seat] = 0;
            return;
        }
        double scale = seconds < .25 ? .55 + .60 * seconds / .25
                : seconds < .35 ? 1.15 - .15 * (seconds - .25) / .10 : 1.0;
        int size = (int) Math.round(Math.clamp(height / 6, 36, 48) * scale);
        int alpha = (int) Math.round(255 * Math.clamp((2.85 - seconds) / .5, 0.0, 1.0));
        int relative = Math.floorMod(seat - viewer, 4);
        int x = switch (relative) {
            case 1 -> slot.x() - size - 2;
            case 3 -> slot.x() + slot.width() + 2;
            default -> slot.x() + (slot.width() - size) / 2;
        };
        int y = switch (relative) {
            case 0 -> slot.y() - size - 2;
            case 2 -> slot.y() + 25;
            default -> slot.y() + (23 - size) / 2;
        };
        image(g, stickers[seat], Math.clamp(x, 0, width - size),
                Math.clamp(y, 0, height - size), size, alpha);
    }
}
