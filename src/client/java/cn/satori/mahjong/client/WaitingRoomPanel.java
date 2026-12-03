package cn.satori.mahjong.client;

import static cn.salasasa.platform.PlatformText.tr;

import static cn.satori.mahjong.client.SalasasaClient.flag;
import static cn.satori.mahjong.client.SalasasaClient.str;

import cn.salasasa.platform.LobbyRules;
import cn.salasasa.platform.RoomRuleSummary;
import cn.salasasa.platform.SalasasaProtocol;
import cn.satori.mahjong.protocol.TableOrientation;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/** Local and platform rooms share the same cards, rule viewport and host/guest actions. */
final class WaitingRoomPanel {
    private record Seat(int address, int uid, String name, String issuer, boolean occupied, boolean host,
                        boolean ready, boolean bot, Runnable manage) {}

    private RoomRulesList rules;
    private JsonObject lastConfig;
    private String caption, rulesName = "", identity = "";
    private int x, y, ruleX;
    private int speedY = -1;
    private static final List<String> SPEEDS = List.of("instant", "fast", "medium", "slow");

    RoomRulesList rules() { return rules; }

    void populate(SalasasaScreen s, boolean platform, int x, int y, int width, int bottom) {
        var c = s.c;
        this.x = x;
        this.y = y;
        var state = platform ? c.room : c.seat;
        boolean publicRoom = !platform && flag(state, "publicRoom");
        boolean host = platform ? c.tools.host() : flag(state, "host");
        boolean locked = flag(state, "is_game_running") || flag(state, "playing") || flag(state, "platformPlaying")
                || flag(state, "publishing") || publicRoom;
        String roomId = platform ? str(state, "room_id", "") : str(state, "roomId", "");
        Long revision = state.has("roster_revision") ? state.get("roster_revision").getAsLong() : null;
        String preset = str(c.seat, "preset", "beginner");
        JsonObject config = platform ? state : LobbyRules.tableConfig(preset, state.getAsJsonObject("options") == null
                ? new JsonObject() : state.getAsJsonObject("options"));
        String roomName = platform ? str(state, "room_name", tr("salasasa.ui.room")) : str(config, "roomname", "Minecraft");
        String ruleName = platform ? SalasasaScreen.ruleName(state) : SalasasaScreen.presetName(preset);
        caption = roomName + (roomId.isBlank() ? "" : "  #" + roomId);

        List<Seat> seats = new ArrayList<>(4);
        for (int i = 0; i < 4; i++) seats.add(platform ? platformSeat(c, i) : physicalSeat(s, i));
        boolean hasBots = seats.stream().anyMatch(Seat::bot);
        int gap = 7, left = (width - gap) * 52 / 100, top = y + 15, footer = bottom - 23;
        ruleX = x + left + gap;
        speedY = hasBots ? footer - 22 : -1;
        int height = (hasBots ? speedY : footer) - 5 - top;
        String tableId = platform ? "p/" + roomId + "/" + str(state,"instance_id","") : "l/" + c.pos;
        int ruleWidth = width - left - gap;
        if (!tableId.equals(identity) || rules == null || rules.getWidth() != ruleWidth || rules.getHeight() != height
                || !ruleName.equals(rulesName) || !config.equals(lastConfig)) {
            double offset = tableId.equals(identity) && rules != null ? rules.scrollAmount() : 0;
            rules = new RoomRulesList(Minecraft.getInstance().font, ruleX, top, ruleWidth, height,
                    RoomRuleSummary.rows(config, ruleName));
            rules.setScrollAmount(offset);
            identity = tableId;
            rulesName = ruleName;
            lastConfig = config.deepCopy();
        }
        rules.setX(ruleX);
        rules.setY(top);
        s.widget(rules);

        boolean allReady = true, selfReady = false, everyoneBound = true;
        String issuer = "";
        int total = 0, cellGap = 4;
        int cellWidth = (left - cellGap) / 2, cellHeight = (height - cellGap) / 2;
        for (int i = 0; i < 4; i++) {
            var seat = seats.get(i);
            if (seat.occupied()) {
                total++;
                if (!seat.host() && !seat.bot() && !seat.ready()) allReady = false;
                if (!seat.bot()) {
                    if (seat.uid() <= 10 || !issuer.isEmpty() && !issuer.equals(seat.issuer())) everyoneBound = false;
                    if (!seat.issuer().isEmpty()) issuer = seat.issuer();
                }
                if (platform && seat.uid() == c.userId) selfReady = seat.ready();
            }
            drawCard(s, platform, seat, i, x + i % 2 * (cellWidth + cellGap),
                    top + i / 2 * (cellHeight + cellGap), cellWidth, cellHeight,
                    host && !locked, locked, roomId, revision);
        }

        int[] column = new int[5];
        for (int i = 0; i < column.length; i++) column[i] = x + (width + 3) * i / 4;
        int fourthWidth = x + width - column[3];
        if (platform) {
            s.button(tr("salasasa.ui.room_management"), column[0], footer, column[1] - column[0] - 3,
                    () -> c.tools.show(TableTools.Tab.ROOM));
            s.button(tr("salasasa.ui.friends_spectating"), column[1], footer, column[2] - column[1] - 3, c.tools::open);
            s.button(tr("salasasa.ui.leave_room"), column[2], footer, column[3] - column[2] - 3,
                    () -> c.send(SalasasaProtocol.leave(roomId)));
        } else {
            int rulesWidth = column[1] - column[0] - 3;
            String rulesLabel = tr("salasasa.ui.set_game_rules");
            String caption = Minecraft.getInstance().font.width(rulesLabel) + 8 <= rulesWidth
                    ? rulesLabel : tr("salasasa.form.short_rules");
            var rulesButton = s.button(caption, column[0], footer, rulesWidth, s::editTableRules);
            rulesButton.active = host && !locked;
            if (!rulesLabel.equals(caption)) rulesButton.setTooltip(Tooltip.create(Component.literal(rulesLabel)));
            var publish = s.button(publicRoom ? tr("salasasa.ui.enter_online_room") : tr("salasasa.ui.publish_room"),
                    column[1], footer, column[2] - column[1] - 3, () -> {
                if (!publicRoom) c.command("publishRoom");
                else if (c.userId == 0 || !flag(state, "bound")) c.openSeatAccount();
                else c.mixed.openRoom();
            });
            publish.active = publicRoom || host && everyoneBound && !locked;
            if (!publicRoom && !everyoneBound)
                publish.setTooltip(Tooltip.create(Component.literal(tr("salasasa.ui.all_seated_players_must_sign_in_to_the_same_salasasa_service_before_publishing"))));
            s.button(tr("salasasa.ui.leave_seat"), column[2], footer, column[3] - column[2] - 3, s::leave);
        }
        if (!platform && flag(state, "playing")) {
            s.button(tr("salasasa.ui.joining_match"), column[3], footer, fourthWidth, () -> {}).active = false;
        } else if (host) {
            s.button(tr("salasasa.ui.start_match"), column[3], footer, fourthWidth, () -> {
                if (platform) c.send(SalasasaProtocol.start(roomId, revision));
                else c.local("startLocalRoom", revision(revision));
            }).active = !locked && (platform ? total == 4 && allReady : flag(state, "canStart"));
        } else {
            boolean ready = platform ? selfReady : flag(state, "ready");
            s.button(ready ? tr("salasasa.ui.unready") : tr("salasasa.ui.ready_label"), column[3], footer, fourthWidth, () -> {
                if (platform) c.send(SalasasaProtocol.ready(roomId, !ready, revision));
                else c.local("ready", revision(revision));
            }).active = !locked;
        }
        if (hasBots) {
            boolean platformConnected = roomId.equals(c.tools.roomId()) && c.online && c.userId > 10;
            boolean mayEdit = publicRoom ? platformConnected && c.tools.host() && !flag(state, "platformPlaying")
                    && !flag(c.room, "is_game_running") : host && !locked;
            String speed = str(publicRoom && platformConnected ? c.room : config, "bot_speed", "fast");
            speedButtons(s, x, width, SPEEDS.contains(speed) ? speed : "fast", mayEdit,
                    platform || publicRoom, roomId, revision);
        }
    }

    private void speedButtons(SalasasaScreen s, int left, int width, String current, boolean mayEdit,
                              boolean network, String roomId, Long revision) {
        int start = left + Minecraft.getInstance().font.width(Component.translatable("salasasa.speed.label")) + 8;
        int available = left + width - start;
        for (int i = 0; i < SPEEDS.size(); i++) {
            String speed = SPEEDS.get(i);
            String name = Component.translatable("salasasa.speed." + speed).getString();
            int buttonX = start + available * i / SPEEDS.size();
            int end = start + available * (i + 1) / SPEEDS.size();
            var button = s.button(name, buttonX, speedY, end - buttonX - 2, () -> {
                if (network) s.c.send(SalasasaProtocol.setBotSpeed(roomId, speed));
                else {
                    var request = revision(revision);
                    request.addProperty("bot_speed", speed);
                    s.c.local("setLocalBotSpeed", request);
                }
            });
            if (speed.equals(current)) button.setMessage(Component.literal(name).withColor(0xffffb65c));
            button.active = mayEdit && !speed.equals(current);
        }
    }

    private static Seat physicalSeat(SalasasaScreen s, int index) {
        var c = s.c;
        int chair = TableOrientation.chairForSeat(index);
        JsonArray seats = c.seat.getAsJsonArray("seats");
        var raw = seats == null || seats.size() <= chair ? new JsonObject() : seats.get(chair).getAsJsonObject();
        int uid = TableTools.integer(raw, "platformId", -1);
        return new Seat(chair, uid, (flag(raw,"bot") ? cn.salasasa.platform.PlatformText.label(str(raw,"name","")) : str(raw,"profileName",str(raw,"name",tr("salasasa.ui.empty")))),str(raw,"profileEnvironment",""),
                raw.has("name"), flag(raw,"isHost"), flag(raw,"ready"), flag(raw,"bot"),
                () -> MixedSeatControls.member(s, raw, chair));
    }

    private static Seat platformSeat(SalasasaClient c, int index) {
        var roster = c.tools.seatList();
        int uid = index < roster.size() && roster.get(index).isJsonPrimitive() ? roster.get(index).getAsInt() : -1;
        var ready = c.room.getAsJsonArray("ready_list");
        return new Seat(index, uid, c.tools.seatName(uid), c.environment().id(), uid >= 0,
                uid >= 0 && uid == TableTools.integer(c.room,"host_user_id",-1),
                ready != null && ready.asList().contains(new JsonPrimitive(uid)), uid >= 0 && uid <= 10, () -> {
                    c.tools.seat = index;
                    c.tools.show(TableTools.Tab.SEAT);
                });
    }

    private static JsonObject revision(Long revision) {
        var request = new JsonObject();
        if (revision != null) request.addProperty("roster_revision", revision);
        return request;
    }

    private static void drawCard(SalasasaScreen s, boolean platform, Seat seat, int index, int x, int y,
                                 int width, int height, boolean canManage, boolean locked, String room, Long revision) {
        var c = s.c;
        String status = !seat.occupied() ? "" : seat.host() ? tr("salasasa.ui.host_label") : seat.bot() ? tr("salasasa.ui.bot") : seat.ready() ? tr("salasasa.ui.ready_label2") : tr("salasasa.ui.not_ready_label");
        var card = new PlayerCard(x, y, width, height - 21, index, seat, status);
        card.active = !locked;
        s.widget(card);
        if (!seat.occupied()) {
            var kinds = new ArrayList<Integer>();
            if (!platform && c.seat.has("botKinds")) c.seat.getAsJsonArray("botKinds").forEach(k -> kinds.add(k.getAsInt()));
            else kinds.addAll(List.of(0, 2, 3));
            var options = kinds.stream().map(kind -> new RoomChoiceMenu.Choice(RoomBotPicker.name(kind),
                    () -> RoomBotPicker.add(c, platform, seat.address(), room, revision, kind))).toList();
            s.choices.button(s, tr("salasasa.ui.add_bot"), x, y + height - 20, width, options, -1).active =
                    canManage && !options.isEmpty();
            return;
        }
        String action = seat.bot() ? tr("salasasa.ui.remove_label") : tr("salasasa.ui.profile_label");
        Button b = s.button(action, x, y + height - 20, width, () -> {
            if (seat.bot()) {
                if (platform) c.send(SalasasaProtocol.kick(room, seat.address(), seat.uid()));
                else {
                    var req = revision(revision);
                    req.addProperty("chair", seat.address());
                    c.local("removeLocalBot", req);
                }
            } else c.mixed.openProfile(seat.uid(), seat.issuer());
        });
        b.active = seat.occupied() && !seat.bot() ? seat.uid() > 10 : canManage;
        if (seat.occupied() && !seat.bot()) b.setTooltip(Tooltip.create(Component.literal(
                seat.uid() > 10 ? tr("salasasa.profile.view", seat.name()) : tr("salasasa.ui.this_seat_is_not_signed_in_to_salasasa"))));
    }

    private static final class PlayerCard extends Button {
        private final int number;
        private final Seat seat;
        private final String status;
        PlayerCard(int x, int y, int width, int height, int index, Seat seat, String status) {
            super(x, y, width, height, Component.literal(tr("salasasa.slot.player", index + 1, seat.name())),
                    b -> seat.manage().run(), DEFAULT_NARRATION);
            this.number = index + 1;
            this.seat = seat;
            this.status = status;
            setTooltip(Tooltip.create(Component.literal(getMessage().getString() + "  " + status)));
        }
        @Override protected void renderContents(GuiGraphics g, int mx, int my, float dt) {
            var font = Minecraft.getInstance().font;
            int x = getX(), y = getY(), w = getWidth();
            g.fill(x, y, getRight(), getBottom(), active && isHoveredOrFocused() ? 0xff3b535e : 0xff2a404b);
            if (isFocused()) g.renderOutline(x, y, w, getHeight(), 0xffa5bbbd);
            int shift = Math.max(1, (getHeight() - 2 * font.lineHeight - 2) / 2);
            g.drawString(font, tr("salasasa.slot.number", number), x + 4, y + shift, 0xffb9cace, false);
            g.drawString(font, status, getRight() - 4 - font.width(status), y + shift,
                    seat.host() ? 0xfff7ca80 : seat.ready() || seat.bot() ? 0xff9ed4af : 0xffacbdc2, false);
            int nameY = y + shift + font.lineHeight + 2;
            boolean signedIn = seat.uid() > 10;
            int iconWidth = signedIn ? font.width(OnlineIndicator.ICON) + 3 : 0;
            if (signedIn) g.drawString(font, OnlineIndicator.ICON, getRight() - iconWidth - 1, nameY, 0xffffffff, false);
            String name = seat.name();
            int available = w - 8 - iconWidth;
            if (font.width(name) > available)
                name = font.plainSubstrByWidth(name, Math.max(0, available - font.width("…"))) + "…";
            g.drawString(font, name, x + 4, nameY,
                    signedIn ? 0xffffa500 : seat.occupied() ? 0xfff0ece1 : 0xffabbac0, false);
        }
    }

    void render(GuiGraphics g, net.minecraft.client.gui.Font font) {
        if (speedY >= 0) g.drawString(font, Component.translatable("salasasa.speed.label"),
                x, speedY + (19 - font.lineHeight) / 2 + 1, 0xfff1e6d6, false);
        g.drawString(font, font.plainSubstrByWidth(caption, ruleX - x - 8), x + 1, y + 1, 0xfff1e6d6, false);
        g.drawString(font, tr("salasasa.ui.room_rules"), ruleX + 1, y + 1, 0xfff1e6d6, false);
    }
}
