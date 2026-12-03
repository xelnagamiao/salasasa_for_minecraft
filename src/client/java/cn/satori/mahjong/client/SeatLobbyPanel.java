package cn.satori.mahjong.client;

import cn.salasasa.platform.PlatformText;

import static cn.salasasa.platform.PlatformText.tr;

import cn.satori.mahjong.client.SeatLobbyLayout.Slot;
import com.google.gson.JsonObject;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import static cn.satori.mahjong.client.SalasasaClient.flag;
import static cn.satori.mahjong.client.SalasasaClient.str;

/** Seating and ownership before anyone has chosen the game rules. */
final class SeatLobbyPanel {
    private record Occupant(int chair, String name, String uuid, int account, String environment,
                            boolean occupied, boolean host) {
        boolean signedIn() { return account > 10; }
    }

    private int selected = -1, captionX, captionY, captionWidth;
    private String caption = "";

    void populate(SalasasaScreen screen, SeatLobbyStyle style, int x, int top, int width) {
        var c = screen.c;
        var layout = c.seatLayout;
        int own = TableTools.integer(c.seat, "myChair", 0);
        if (selected < 0 || !occupant(c.seat, selected).occupied()) selected = own;
        caption = "";
        boolean viewerHost = flag(c.seat, "host") && !flag(c.seat, "publishing") && !flag(c.seat, "playing");
        for (int chair = 0; chair < 4; chair++) {
            var seat = occupant(c.seat, chair);
            var placement = layout.place(chair, own, x, top, width, viewerHost && eligible(seat));
            boolean selectable = layout == SeatLobbyLayout.SELECTION && seat.occupied();
            var card = screen.widget(new WaitingSeat(style, chair, own, placement.name(), seat.name(), seat.signedIn(),
                    seat.occupied(), seat.host(), selectable && selected == chair,
                    selectable ? () -> { selected = seat.chair(); screen.refresh(); } : null));
            String tip = WaitingSeat.relativeLabel(chair, own) + " · " + seat.name()
                    + (seat.host() ? tr("salasasa.ui.host") : "") + (seat.signedIn() ? tr("salasasa.ui.signed_in_to_salasasa") : "");
            card.setTooltip(Tooltip.create(Component.literal(tip)));
            if (placement.profile() != null) profile(screen, style, seat, placement.profile());
            if (placement.transfer() != null) transfer(screen, style, seat, placement.transfer(), viewerHost);
        }
        if (layout == SeatLobbyLayout.SELECTION) {
            var target = occupant(c.seat, selected);
            int y = top + 3 * layout.pitch + 2;
            boolean showTransfer = viewerHost && eligible(target);
            int profileWidth = 44, transferWidth = showTransfer ? 62 : 0;
            int profileX = x + width - profileWidth - (showTransfer ? transferWidth + 3 : 0);
            caption = WaitingSeat.relativeLabel(selected, own) + " · " + target.name();
            captionX = x + 4;
            captionY = y;
            captionWidth = profileX - captionX - 4;
            profile(screen, style, target, new Slot(profileX, y, profileWidth, SeatLobbyLayout.ACTION_HEIGHT));
            if (showTransfer) transfer(screen, style, target,
                    new Slot(x + width - transferWidth, y, transferWidth, SeatLobbyLayout.ACTION_HEIGHT), true);
        }
    }

    private static Occupant occupant(JsonObject state, int chair) {
        var seats = state.getAsJsonArray("seats");
        var raw = seats == null || chair < 0 || chair >= seats.size() ? new JsonObject() : seats.get(chair).getAsJsonObject();
        return new Occupant(chair, str(raw,"profileName",str(raw,"name",tr("salasasa.ui.empty"))),
                flag(raw,"bot") ? "" : str(raw,"uuid",""), TableTools.integer(raw,"platformId",-1),
                str(raw,"profileEnvironment",""), raw.has("name"), flag(raw,"isHost"));
    }

    private static boolean eligible(Occupant seat) {
        return seat.occupied() && !seat.host() && !seat.uuid().isEmpty();
    }

    private static void profile(SalasasaScreen s, SeatLobbyStyle style, Occupant seat, Slot slot) {
        String tip = seat.signedIn() ? tr("salasasa.ui.view") + seat.name() + tr("salasasa.ui.s_profile_suffix") : seat.occupied() ? tr("salasasa.ui.this_seat_is_not_signed_in_to_salasasa") : tr("salasasa.ui.empty");
        s.widget(new SeatLobbyAction(style, SeatLobbyButton.Role.NORMAL, seat.chair(), slot,
                PlatformText.label(style.profileLabel), seat.signedIn(), tip,
                () -> s.c.mixed.openProfile(seat.account(), seat.environment())));
    }

    private static void transfer(SalasasaScreen s, SeatLobbyStyle style, Occupant seat, Slot slot, boolean viewerHost) {
        var c = s.c;
        var revision = c.seat.get("roster_revision");
        boolean enabled = viewerHost && eligible(seat) && revision != null;
        String tip = !viewerHost ? tr("salasasa.ui.only_the_current_host_can_transfer_ownership") : seat.host() ? tr("salasasa.ui.current_host") :
                !eligible(seat) ? tr("salasasa.ui.select_another_seated_player") : tr("salasasa.ui.transfer_this_table_to") + seat.name();
        s.widget(new SeatLobbyAction(style, SeatLobbyButton.Role.TRANSFER, seat.chair(), slot,
                tr("salasasa.ui.transfer_host"), enabled, tip, () -> {
            var data = new JsonObject();
            data.addProperty("uuid", seat.uuid());
            data.add("roster_revision", revision);
            c.local("transferSeatHost", data);
        }));
    }

    void render(GuiGraphics graphics, Font font) {
        if (!caption.isEmpty()) graphics.drawString(font, font.plainSubstrByWidth(caption, captionWidth), captionX,
                captionY + (SeatLobbyLayout.ACTION_HEIGHT - font.lineHeight) / 2 + 1, 0xffc8d6d5, false);
    }
}
