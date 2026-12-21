package cn.satori.mahjong.client;

import static cn.salasasa.platform.PlatformText.tr;

import static cn.satori.mahjong.client.SalasasaClient.flag;
import static cn.satori.mahjong.client.SalasasaClient.str;

import cn.salasasa.platform.LobbyRules;
import cn.salasasa.platform.RoomRuleSummary;
import cn.salasasa.platform.RuleCatalog;
import cn.salasasa.platform.SalasasaProtocol;
import cn.satori.mahjong.protocol.TableOrientation;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Shared waiting room for both physical tables and Salasasa rooms. */
final class WaitingRoomPanel {
    private static final List<String> SPEEDS = List.of("instant", "fast", "medium", "slow");

    private record Seat(
            int address, int uid, String name, String issuer, boolean occupied,
            boolean host, boolean ready, boolean bot) {}

    private record CardRect(int x, int y, int w, int h, int number, Seat seat, String status) {}

    private int x, y, ruleX, speedLabelX, speedLabelY;
    private boolean showSpeedLabel;
    private String identity = "", caption = "", rulesName = "";
    private JsonObject lastConfig = new JsonObject();
    private RoomRulesList rules;
    private final List<CardRect> cards = new ArrayList<>();

    RoomRulesList rules() { return rules; }

    void populate(SalasasaScreen s, boolean platform, int x, int y, int width, int bottom) {
        this.x = x;
        this.y = y;
        cards.clear();
        var c = s.c;
        var state = platform ? c.room : c.seat;
        boolean host = platform ? c.tools.host() : flag(state, "host");
        boolean locked = platform ? flag(state, "is_game_running") : flag(state, "playing") || flag(state, "publishing");
        String roomId = platform ? str(state, "room_id", "") : str(state, "roomId", "");
        Long revision = state.has("roster_revision") ? state.get("roster_revision").getAsLong() : null;
        String preset = str(c.seat, "preset", "beginner");
        JsonObject config = platform ? state : LobbyRules.tableConfig(preset, state.getAsJsonObject("options") == null
                ? new JsonObject() : state.getAsJsonObject("options"));
        String roomName = platform ? str(state, "room_name", tr("salasasa.ui.room")) : str(config, "roomname", "Minecraft");
        int capacity = platform
                ? RuleCatalog.seatCountForRoom(str(state, "room_rule", ""), str(state, "sub_rule", ""))
                : RuleCatalog.seatCountForPreset(preset);
        if (!platform) {
            config.remove("roundTimerValue");
            config.remove("stepTimerValue");
        }
        String ruleName = platform ? SalasasaScreen.ruleName(state) : SalasasaScreen.presetName(preset);
        caption = roomName + (roomId.isBlank() ? "" : "  #" + roomId);

        List<Seat> seats = new ArrayList<>(4);
        for (int i = 0; i < (platform ? capacity : 4); i++)
            seats.add(platform ? platformSeat(c, i) : physicalSeat(s, i));
        int gap = 7, left = (width - gap) * 52 / 100, top = y + 15, footer = bottom - 23;
        ruleX = x + left + gap;
        // Keep constant body height regardless of bots (bot speed is an upward dropdown in the footer)
        int height = footer - 5 - top;
        String tableId = platform ? "p/" + roomId + "/" + str(state, "instance_id", "") : "l/" + c.pos;
        int ruleWidth = width - left - gap;
        if (!tableId.equals(identity) || rules == null || rules.getWidth() != ruleWidth || rules.getHeight() != height
                || !ruleName.equals(rulesName) || !config.equals(lastConfig)) {
            double offset = tableId.equals(identity) && rules != null ? rules.currentScroll() : 0;
            rules = new RoomRulesList(Minecraft.getInstance().font, ruleX, top, ruleWidth, height,
                    RoomRuleSummary.rows(config, ruleName));
            rules.scrollTo(offset);
            identity = tableId;
            rulesName = ruleName;
            lastConfig = config.deepCopy();
        }
        rules.setX(ruleX);
        rules.setY(top);
        s.widget(rules);

        int myChair = !platform && c.seat.has("myChair") ? c.seat.get("myChair").getAsInt() : -1;
        boolean allReady = true, selfReady = false, everyoneBound = true;
        String issuer = "";
        int total = (int) seats.stream().filter(Seat::occupied).count();
        int cellGap = 4;
        int cellWidth = (left - cellGap) / 2, cellHeight = (height - cellGap) / 2;
        for (int i = 0; i < seats.size(); i++) {
            var seat = seats.get(i);
            if (seat.occupied()) {
                if (!seat.host() && !seat.bot() && !seat.ready()) allReady = false;
                if (!seat.bot()) {
                    if (seat.uid() <= 10 || !issuer.isEmpty() && !issuer.equals(seat.issuer())) everyoneBound = false;
                    if (!seat.issuer().isEmpty()) issuer = seat.issuer();
                }
                if (platform && seat.uid() == c.userId) selfReady = seat.ready();
            }
            addSeatCard(s, platform, seat, i, myChair,
                    x + i % 2 * (cellWidth + cellGap),
                    top + i / 2 * (cellHeight + cellGap),
                    cellWidth, cellHeight,
                    host && !locked && (seat.occupied() || total < capacity), roomId, revision);
        }

        int[] column = new int[5];
        for (int i = 0; i < column.length; i++) column[i] = x + (width + 3) * i / 4;
        int fourthWidth = x + width - column[3];
        showSpeedLabel = !platform;
        if (platform) {
            s.button(tr("salasasa.ui.room_management"), column[0], footer, column[1] - column[0] - 3,
                    () -> c.tools.show(TableTools.Tab.ROOM));
            s.button(tr("salasasa.ui.friends_spectating"), column[1], footer, column[2] - column[1] - 3, c.tools::open);
            s.button(tr("salasasa.ui.leave_room"), column[2], footer, column[3] - column[2] - 3,
                    () -> c.send(SalasasaProtocol.leave(roomId)));
            if (host) {
                s.button(tr("salasasa.ui.start_match"), column[3], footer, fourthWidth,
                        () -> c.send(SalasasaProtocol.start(roomId, revision)))
                        .active = !locked && total == capacity && allReady;
            } else {
                boolean ready = selfReady;
                s.button(ready ? tr("salasasa.ui.unready") : tr("salasasa.ui.ready_label"), column[3], footer, fourthWidth,
                        () -> c.send(SalasasaProtocol.ready(roomId, !ready, revision))).active = !locked;
            }
        } else {
            // Left: "机器人出牌速度" label + upward-opening speed dropdown; right 3 buttons share remaining width
            var font = Minecraft.getInstance().font;
            String speedPrefix = tr("salasasa.ui.bot_speed");
            int prefixW = font.width(speedPrefix) + 4;
            speedLabelX = x;
            speedLabelY = footer + (18 - font.lineHeight) / 2 + 1;
            int dropW = Math.min(72, Math.max(54, width / 6));
            int dropX = x + prefixW;

            String rawSpeed = str(config, "bot_speed", "medium");
            String currentSpeed = SPEEDS.contains(rawSpeed) ? rawSpeed : "fast";
            int selectedIdx = SPEEDS.indexOf(currentSpeed);
            String currentName = Component.translatable("salasasa.speed." + currentSpeed).getString();
            var speedChoices = SPEEDS.stream().map(spd -> new RoomChoiceMenu.Choice(
                    Component.translatable("salasasa.speed." + spd).getString(),
                    () -> {
                        var req = revision(revision);
                        req.addProperty("bot_speed", spd);
                        c.local("setLocalBotSpeed", req);
                    })).toList();
            var speedBtn = s.choices.button(s, currentName, currentName,
                    dropX, footer, dropW, 18, speedChoices, selectedIdx, true);
            speedBtn.active = host && !locked;
            speedBtn.setTooltip(Tooltip.create(Component.literal(speedPrefix + "：" + currentName)));

            int rightStart = dropX + dropW + 5;
            int rightAvail = Math.max(90, x + width - rightStart);
            int btnGap = 3;
            int btnW1 = (rightAvail - btnGap * 2) / 3;
            int btnW2 = (rightAvail - btnGap * 2) / 3;
            int btnW3 = rightAvail - btnW1 - btnW2 - btnGap * 2;
            int bx1 = rightStart;
            int bx2 = bx1 + btnW1 + btnGap;
            int bx3 = bx2 + btnW2 + btnGap;

            var publish = s.button(tr("salasasa.ui.publish_room"),
                    bx1, footer, btnW1, () -> c.command("publishRoom"));
            boolean rulePublishable = !state.has("canPublishRule") || flag(state, "canPublishRule");
            publish.active = flag(state, "retryPublish") || host && everyoneBound && rulePublishable && !locked;
            if (!everyoneBound && !flag(state, "retryPublish"))
                publish.setTooltip(Tooltip.create(Component.literal(
                        tr("salasasa.ui.all_seated_players_must_sign_in_to_the_same_salasasa_service_before_publishing"))));
            else if (!rulePublishable && !flag(state, "retryPublish"))
                publish.setTooltip(Tooltip.create(cn.salasasa.platform.PlatformText.notice(
                        str(state, "publishBlockedReason", "当前 Salasasa 服务端暂不支持公开此规则"))));
            s.button(tr("salasasa.ui.leave_seat"), bx2, footer, btnW2, s::leave);
            if (flag(state, "playing")) {
                s.button(tr("salasasa.ui.joining_match"), bx3, footer, btnW3, () -> {}).active = false;
            } else if (host) {
                boolean hasLocalEngine = !state.has("hasLocalEngine") || flag(state, "hasLocalEngine");
                var startBtn = s.button(tr("salasasa.ui.start_match"), bx3, footer, btnW3,
                        () -> c.local("startLocalRoom", revision(revision)));
                startBtn.active = !locked && hasLocalEngine && flag(state, "canStart");
                if (!hasLocalEngine) {
                    startBtn.setTooltip(Tooltip.create(Component.translatable("salasasa.room.online_rule_only")));
                }
            } else {
                boolean ready = flag(state, "ready");
                s.button(ready ? tr("salasasa.ui.unready") : tr("salasasa.ui.ready_label"), bx3, footer, btnW3,
                        () -> c.local("ready", revision(revision))).active = !locked;
            }
        }
    }

    private static Seat physicalSeat(SalasasaScreen s, int index) {
        var c = s.c;
        int chair = TableOrientation.chairForSeat(index);
        JsonArray seats = c.seat.getAsJsonArray("seats");
        var raw = seats == null || seats.size() <= chair ? new JsonObject() : seats.get(chair).getAsJsonObject();
        int uid = TableTools.integer(raw, "platformId", -1);
        return new Seat(chair, uid,
                (flag(raw, "bot") ? cn.salasasa.platform.PlatformText.label(str(raw, "name", "")) : str(raw, "profileName", str(raw, "name", tr("salasasa.ui.empty")))),
                str(raw, "profileEnvironment", ""),
                raw.has("name"), flag(raw, "isHost"), flag(raw, "ready"), flag(raw, "bot"));
    }

    private static Seat platformSeat(SalasasaClient c, int index) {
        var roster = c.tools.seatList();
        int uid = index < roster.size() && roster.get(index).isJsonPrimitive() ? roster.get(index).getAsInt() : -1;
        var ready = c.room.getAsJsonArray("ready_list");
        return new Seat(index, uid, c.tools.seatName(uid), c.environment().id(), uid >= 0,
                uid >= 0 && uid == TableTools.integer(c.room, "host_user_id", -1),
                ready != null && ready.asList().contains(new JsonPrimitive(uid)), uid >= 0 && uid <= 10);
    }

    private static JsonObject revision(Long revision) {
        var request = new JsonObject();
        if (revision != null) request.addProperty("roster_revision", revision);
        return request;
    }

    private void addSeatCard(SalasasaScreen s, boolean platform, Seat seat, int index, int myChair,
                             int x, int y, int width, int height,
                             boolean canManage, String room, Long revision) {
        var c = s.c;
        String status = !seat.occupied() ? ""
                : seat.host() ? tr("salasasa.ui.host_label")
                : seat.bot() ? tr("salasasa.ui.bot")
                : seat.ready() ? tr("salasasa.ui.ready_label2")
                : tr("salasasa.ui.not_ready_label");
        cards.add(new CardRect(x, y, width, height, index + 1, seat, status));

        // Action button placed INSIDE the bottom of the seat card (no click-to-swap on card)
        int btnX = x + 4;
        int btnW = width - 8;
        int btnH = 18;
        int btnY = y + height - btnH - 4;
        if (!seat.occupied()) {
            var kinds = new ArrayList<Integer>();
            if (!platform && c.seat.has("botKinds")) c.seat.getAsJsonArray("botKinds").forEach(k -> kinds.add(k.getAsInt()));
            else kinds.addAll(List.of(0, 2, 3));
            var options = kinds.stream().map(kind -> new RoomChoiceMenu.Choice(RoomBotPicker.name(kind),
                    () -> RoomBotPicker.add(c, platform, seat.address(), room, revision, kind))).toList();
            s.choices.button(s, tr("salasasa.ui.add_bot"), tr("salasasa.ui.add_bot"),
                    btnX, btnY, btnW, btnH, options, -1, false).active = canManage && !options.isEmpty();
            return;
        }
        if (seat.bot()) {
            String rmLabel = tr("salasasa.ui.remove_label");
            var removeBtn = new CompatButton(btnX, btnY, btnW, btnH, Component.literal(rmLabel), b -> {
                if (platform) c.send(SalasasaProtocol.kick(room, seat.address(), seat.uid()));
                else {
                    var req = revision(revision);
                    req.addProperty("chair", seat.address());
                    c.local("removeLocalBot", req);
                }
            }, n -> n.get()) {
                @Override
                protected void drawButton(GuiGraphics g, int mx, int my, float dt) {
                    int gx = getX(), gy = getY(), gw = getWidth(), gh = getHeight();
                    int bg = !this.active ? 0xff4a2a2d : (this.isHovered() || this.isFocused()) ? 0xffb83238 : 0xff8e262b;
                    int border = !this.active ? 0xff6e4246 : (this.isHovered() || this.isFocused()) ? 0xffff7a7e : 0xffc7454b;
                    g.fill(gx, gy, gx + gw, gy + gh, bg);
                    g.renderOutline(gx, gy, gw, gh, border);
                    var font = Minecraft.getInstance().font;
                    g.drawCenteredString(font, getMessage(), gx + gw / 2, gy + (gh - font.lineHeight) / 2 + 1,
                            this.active ? 0xfffff2f2 : 0xffbfa5a5);
                }
            };
            removeBtn.active = canManage;
            s.widget(removeBtn);
            return;
        }
        // Human player profile button: works in local room too when logged in!
        int resolvedUid = seat.uid() > 10 ? seat.uid() : (!platform && seat.address() == myChair && c.userId > 10 ? c.userId : -1);
        Button b = s.button(tr("salasasa.ui.profile_label"), btnX, btnY, btnW, () -> {
            if (seat.uid() > 10) c.mixed.openProfile(seat.uid(), seat.issuer());
            else if (resolvedUid > 10) c.tools.openProfile(resolvedUid);
        });
        GuiCompat.setHeight(b, btnH);
        b.active = resolvedUid > 10;
        if (resolvedUid > 10) {
            b.setTooltip(Tooltip.create(Component.literal(tr("salasasa.profile.view", seat.name()))));
        } else {
            b.setTooltip(Tooltip.create(Component.literal(
                    platform ? tr("salasasa.ui.this_seat_is_not_signed_in_to_salasasa") : tr("salasasa.ui.local_no_profile"))));
        }
    }

    void render(GuiGraphics g, net.minecraft.client.gui.Font font) {
        g.drawString(font, font.plainSubstrByWidth(caption, ruleX - x - 8), x + 1, y + 1, 0xfff1e6d6, false);
        g.drawString(font, tr("salasasa.ui.room_rules"), ruleX + 1, y + 1, 0xfff1e6d6, false);
        if (showSpeedLabel) {
            g.drawString(font, tr("salasasa.ui.bot_speed"), speedLabelX, speedLabelY, 0xfff1e6d6, false);
        }
        for (var card : cards) {
            int cx = card.x(), cy = card.y(), cw = card.w(), ch = card.h();
            // Distinct card fills for human player (rich teal-blue), bot (warm indigo-slate), and empty seat (muted dark)
            int fill = !card.seat().occupied()
                    ? 0xff1c2930
                    : card.seat().bot() ? 0xff2f3548 : 0xff224654;
            int outline = !card.seat().occupied()
                    ? 0xff32454f
                    : card.seat().bot() ? 0xff6b78a3 : 0xff4fa6bd;
            g.fill(cx, cy, cx + cw, cy + ch, fill);
            g.renderOutline(cx, cy, cw, ch, outline);
            int textAreaH = ch - 24;
            int shift = Math.max(4, (textAreaH - 2 * font.lineHeight - 4) / 2);
            g.drawString(font, tr("salasasa.slot.number", card.number()), cx + 5, cy + shift, 0xffb9cace, false);
            g.drawString(font, card.status(), cx + cw - 5 - font.width(card.status()), cy + shift,
                    card.seat().host() ? 0xfff7ca80 : card.seat().ready() || card.seat().bot() ? 0xff9ed4af : 0xffacbdc2, false);
            int nameY = cy + shift + font.lineHeight + 3;
            boolean signedIn = card.seat().uid() > 10;
            int iconWidth = signedIn ? font.width(OnlineIndicator.ICON) + 3 : 0;
            if (signedIn) g.drawString(font, OnlineIndicator.ICON, cx + cw - iconWidth - 2, nameY, 0xffffffff, false);
            String name = card.seat().name();
            int available = cw - 10 - iconWidth;
            if (font.width(name) > available)
                name = font.plainSubstrByWidth(name, Math.max(0, available - font.width("…"))) + "…";
            g.drawString(font, name, cx + 5, nameY,
                    signedIn ? 0xffffa500 : card.seat().occupied() ? 0xfff0ece1 : 0xffabbac0, false);
        }
    }
}
