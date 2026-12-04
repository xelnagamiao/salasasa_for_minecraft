package cn.satori.mahjong.client;

import static cn.salasasa.platform.PlatformText.tr;
import cn.salasasa.platform.PlatformText;

import static cn.satori.mahjong.client.SalasasaClient.*;
import static cn.satori.mahjong.client.TableTools.*;

import cn.salasasa.platform.*;

import com.google.gson.*;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.*;

final class TableToolsScreen extends Screen {
    private record Entry(String label, boolean enabled, Runnable action) {}

    private final TableTools t;
    private final SalasasaClient c;
    private final Tab tab;
    boolean returnToGame;
    private final List<Entry> entries = new ArrayList<>();
    private int page, left, top, span, perPage, scoreOffset, scoreVisible, scoreBodyTop, scoreBodyBottom;

    TableToolsScreen(TableTools tools, Tab tab) {
        super(
                Component.literal(
                        switch (tab) {
                            case MENU -> tr("salasasa.ui.table_menu");
                            case ROOM -> tr("salasasa.ui.room_management");
                            case SEAT -> tr("salasasa.ui.seat_actions");
                            case REQUESTS -> tr("salasasa.ui.spectate_live_label");
                            case SCORES -> tr("salasasa.ui.scoreboard");
                            case VOTE -> tr("salasasa.ui.table_votes");
                        }));
        t = tools;
        c = tools.c;
        this.tab = tab;
    }

    void refresh() {
        rebuildWidgets();
    }

    private void item(String s, Runnable r) {
        entries.add(new Entry(s, true, r));
    }

    private void label(String s) {
        entries.add(new Entry(s, false, null));
    }

    private void button(String s, int x, int y, int w, Runnable r) {
        addRenderableWidget(
                Button.builder(Component.literal(s), b -> r.run()).bounds(x, y, w, 18).build());
    }

    @Override
    protected void init() {
        entries.clear();
        if (tab == Tab.SCORES) {
            span = Math.min(486, width - 22);
            left = (width - span) / 2;
            int panelH = Math.min(height - 24, 276);
            top = (height - panelH) / 2 + 16;
            scoreBodyTop = top + 26;
            scoreBodyBottom = top + panelH - 40;
            scoreVisible = Math.max(1, (scoreBodyBottom - scoreBodyTop) / 18);
            int totalHands = t.ledger.hands().size();
            scoreOffset = Math.clamp(scoreOffset, 0, Math.max(0, totalHands - scoreVisible));
            button(tr("salasasa.ui.back"), left, scoreBodyBottom + 6, 84, this::onClose);
            return;
        }
        span = Math.min(364, width - 28);
        left = (width - span) / 2;
        perPage = Math.max(2, Math.min(11, (height - 75) / 20));
        top = (height - perPage * 20 - 45) / 2 + 17;
        switch (tab) {
            case MENU -> menu();
            case ROOM -> room();
            case SEAT -> seat();
            case VOTE -> vote();
            case REQUESTS -> requests();
            case SCORES -> scores();
        }
        page = Math.max(0, Math.min(page, (Math.max(1, entries.size()) - 1) / perPage));
        for (int i = page * perPage; i < Math.min(entries.size(), (page + 1) * perPage); i++) {
            var e = entries.get(i);
            if (e.enabled) button(e.label, left, top + (i % perPage) * 20, span, e.action);
        }
        int bottom = top + perPage * 20 + 2;
        button(tr("salasasa.ui.back"), left, bottom, span / 2 - 2, this::onClose);
        if (page > 0)
            button(
                    tr("salasasa.ui.previous"),
                    left + span / 2,
                    bottom,
                    span / 4 - 2,
                    () -> {
                        page--;
                        refresh();
                    });
        if ((page + 1) * perPage < entries.size())
            button(
                    tr("salasasa.ui.next"),
                    left + 3 * span / 4,
                    bottom,
                    span / 4,
                    () -> {
                        page++;
                        refresh();
                    });
    }

    private void menu() {
        if (!t.roomId().isEmpty() && !c.board.active) item(tr("salasasa.ui.manage_room_and_seats"), () -> t.show(Tab.ROOM));
        if (c.userId != 0) {
            if (!c.online && c.board.active && !c.board.finished() && !c.spectator)
                item(
                        t.sharing ? tr("salasasa.ui.disable_friend_spectating") : t.sharePending ? tr("salasasa.ui.cancel_spectator_access") : tr("salasasa.ui.allow_friends_to_request_spectating"),
                        () -> t.setSharing(!t.sharing && !t.sharePending));
            item(tr("salasasa.ui.friends_and_spectator_requests"), t::openFriends);
            item(tr("salasasa.ui.requests_and_viewers") + t.requests.size() + ")", t::loadRequests);
            item(tr("salasasa.ui.my_public_profile"), () -> t.openProfile(c.userId));
        }
    }

    private void room() {
        var seats = t.seatList();
        for (int i = 0; i < seats.size(); i++) {
            int seat = i, uid = seats.get(i).getAsInt();
            item(
                    tr("salasasa.slot.player", i + 1, t.seatName(uid)),
                    () -> {
                        t.seat = seat;
                        t.show(Tab.SEAT);
                    });
        }
        if (t.host() && !flag(c.room, "is_game_running")) {
            var speeds = List.of("instant", "fast", "medium", "slow");
            var names = List.of(tr("salasasa.ui.instant"), tr("salasasa.ui.fast"), tr("salasasa.ui.medium"), tr("salasasa.ui.slow"));
            int current = Math.max(0, speeds.indexOf(str(c.room, "bot_speed", "fast")));
            item(
                    tr("salasasa.ui.bot_speed_prefix") + names.get(current) + " ›",
                    () ->
                            c.send(
                                    SalasasaProtocol.setBotSpeed(
                                            t.roomId(),
                                            speeds.get((current + 1) % speeds.size()))));
            if (c.room.has("claim_protection"))
                item(
                        tr("salasasa.ui.call_protection_prefix") + (flag(c.room, "claim_protection") ? tr("salasasa.ui.on_label") : tr("salasasa.ui.close")),
                        () -> {
                            var p = message("room/set_claim_protection");
                            p.addProperty("room_id", t.roomId());
                            p.addProperty("claim_protection", !flag(c.room, "claim_protection"));
                            c.send(p);
                        });
        }
    }

    private void seat() {
        var seats = t.seatList();
        if (t.seat >= seats.size()) return;
        int uid = seats.get(t.seat).getAsInt();
        label(tr("salasasa.slot.player", t.seat + 1, t.seatName(uid)));
        if (uid > 10) item(tr("salasasa.ui.view_public_profile"), () -> t.openProfile(uid));
        if (flag(c.room, "minecraft_table") && !flag(c.room, "is_game_running")) {
            int source = t.seat;
            int mine = seats.asList().indexOf(new com.google.gson.JsonPrimitive(c.userId));
            long revision = integer(c.room, "roster_revision", 0);
            String room = t.roomId(), instance = str(c.room, "instance_id", "");
            if (uid < 0 && mine >= 0)
                item(
                        tr("salasasa.ui.move_to_this_empty_seat"),
                        () ->
                                MixedSeatControls.movePlatform(
                                        c, room, instance, revision, mine, source));
            if (uid >= 0 && (t.host() || uid == c.userId))
                for (int i = 0; i < seats.size(); i++) {
                    int target = i;
                    boolean occupied = seats.get(i).getAsInt() >= 0;
                    if (target == source || occupied && !t.host()) continue;
                    item(
                            tr(occupied ? "salasasa.slot.swap_number" : "salasasa.slot.move_number", target + 1),
                            () ->
                                    MixedSeatControls.movePlatform(
                                            c, room, instance, revision, source, target));
                }
        }
        if (!t.host() || flag(c.room, "is_game_running")) return;
        if (uid < 0) {
            item(tr("salasasa.ui.add_mahjong_robert"), () -> c.send(SalasasaProtocol.addBot(t.roomId(), t.seat, 0)));
            item(tr("salasasa.ui.add_efficiency_robert"), () -> c.send(SalasasaProtocol.addBot(t.roomId(), t.seat, 2)));
            item(tr("salasasa.ui.add_advanced_robert"), () -> c.send(SalasasaProtocol.addBot(t.roomId(), t.seat, 3)));
        } else if (uid != c.userId) {
            if (uid > 10 && flag(c.room, "minecraft_table"))
                item(
                        tr("salasasa.slots.transfer", t.seatName(uid)),
                        () ->
                                c.send(
                                        SalasasaProtocol.transferHost(
                                                t.roomId(),
                                                str(c.room, "instance_id", ""),
                                                uid,
                                                integer(c.room, "roster_revision", 0))));
            item(
                    tr("salasasa.room.remove_named", t.seatName(uid)),
                    () -> c.send(SalasasaProtocol.kick(t.roomId(), t.seat, uid)));
        }
    }

    private void requests() {
        if (t.requests.isEmpty() && t.viewers.isEmpty()) label(tr("salasasa.ui.no_requests_or_viewers"));
        t.requests.forEach(
                (id, name) -> {
                    item(
                            tr("salasasa.ui.agree_prefix") + name + tr("salasasa.ui.to_spectate"),
                            () -> c.send(SalasasaProtocol.respondSpectator(id, true)));
                    item(
                            tr("salasasa.ui.reject_prefix") + name + tr("salasasa.ui.to_spectate"),
                            () -> c.send(SalasasaProtocol.respondSpectator(id, false)));
                });
        for (var value : t.viewers) {
            var v = value.getAsJsonObject();
            int uid = integer(v, "user_id", -1);
            String name = str(v, "username", Integer.toString(uid));
            if (integer(v, "host_user_id", c.userId) == c.userId && uid > 10)
                item(
                        tr("salasasa.ui.remove_viewer") + name,
                        () -> {
                            var p = message("friend/kick_realtime");
                            p.addProperty("spectator_user_id", uid);
                            c.send(p);
                        });
            else label(tr("salasasa.ui.viewer") + name);
        }
    }

    private void vote() {
        String phase = str(t.vote, "phase", "idle");
        label(
                switch (phase) {
                    case "voting", "resume_voting" ->
                            tr("salasasa.ui.voting")
                                    + integer(t.vote, "agree", 0)
                                    + "/"
                                    + integer(t.vote, "total", 0)
                                    + tr("salasasa.ui.agree");
                    case "pause_pending" -> tr("salasasa.ui.everyone_agreed_waiting_for_a_safe_point_to_pause");
                    case "paused" -> tr("salasasa.ui.game_paused");
                    case "resume_countdown" -> tr("salasasa.ui.resuming_shortly");
                    case "end_countdown" -> tr("salasasa.ui.ending_shortly");
                    case "rejected" -> tr("salasasa.ui.vote_rejected");
                    default -> tr("salasasa.ui.match_in_progress");
                });
        switch (phase) {
            case "voting", "resume_voting" -> {
                cast(tr("salasasa.ui.agree_label"), "agree");
                cast(tr("salasasa.ui.reject"), "refuse");
            }
            case "paused" -> cast(tr("salasasa.ui.vote_to_resume"), "resume");
            case "idle" -> {
                if (c.online) cast(tr("salasasa.ui.vote_to_pause"), "pause");
                cast("结束游戏", "end");
            }
        }
    }

    private void cast(String label, String cmd) {
        item(label, () -> c.action(SalasasaProtocol.vote(c.board.id, cmd)));
    }

    private void scores() {
        var names = new ArrayList<String>();
        var ranks = c.board.finalRanks();
        for (String rank : ranks) FinalStandingsHud.wrap(font, rank, Math.max(1, span - 6)).forEach(this::label);
        for (var p : t.ledger.players()) {
            if (p == null) continue;
            String name = PlatformText.playerName(p.uid(), p.name());
            names.add(name);
            if (ranks.isEmpty()) label(name + "　" + p.score());
        }
        if (t.ledger.hands().isEmpty()) {
            label(tr("salasasa.ui.no_completed_hands"));
            return;
        }
        label(tr("salasasa.ui.score_changes_by_hand") + String.join(" / ", names));
        for (var h : t.ledger.hands()) {
            label(
                    tr("salasasa.ledger.hand", h.round(), String.join(" / ", h.deltas().stream()
                                    .map(n -> n > 0 ? "+" + n : n.toString()).toList())));
            if (!h.description().isEmpty()) label("　" + String.join(" · ",
                    java.util.Arrays.stream(h.description().split(" · ")).map(c.board::handPattern).toList()));
        }
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double h, double v) {
        if (tab == Tab.SCORES && v != 0 && mx >= left && mx <= left + span && my >= scoreBodyTop && my <= scoreBodyBottom) {
            int maxOff = Math.max(0, t.ledger.hands().size() - scoreVisible);
            int next = Math.clamp(scoreOffset + (v > 0 ? -1 : 1), 0, maxOff);
            if (next != scoreOffset) {
                scoreOffset = next;
                return true;
            }
        }
        return super.mouseScrolled(mx, my, h, v);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float delta) {
        if (tab == Tab.SCORES) {
            renderScoreboard(g, mx, my, delta);
            return;
        }
        g.fill(left - 7, top - 17, left + span + 7, top + perPage * 20 + 24, 0xf01b282e);
        g.drawString(font, title, left, top - 13, 0xff9bdccc, false);
        if (tab == Tab.VOTE && t.voteEnds > System.nanoTime()) {
            String remaining =
                    (Math.max(0, t.voteEnds - System.nanoTime()) / 1_000_000_000L + 1) + tr("salasasa.ui.s_suffix");
            g.drawString(
                    font,
                    remaining,
                    left + span - font.width(remaining),
                    top - 13,
                    0xffffd897,
                    false);
        }
        for (int i = page * perPage; i < Math.min(entries.size(), (page + 1) * perPage); i++) {
            var e = entries.get(i);
            if (!e.enabled)
                g.drawString(
                        font,
                        font.plainSubstrByWidth(e.label, span),
                        left + 3,
                        top + i % perPage * 20 + 5,
                        0xfff2e6cd,
                        false);
        }
        super.render(g, mx, my, delta);
        if (!c.message.isBlank())
            g.drawString(
                    font,
                    font.plainSubstrByWidth(PlatformText.statusLine(c.message).getString(), width - 12),
                    6,
                    height - 11,
                    0xffffd897,
                    true);
    }

    private void renderScoreboard(GuiGraphics g, int mx, int my, float delta) {
        int panelTop = top - 18;
        int panelBottom = scoreBodyBottom + 28;
        g.fill(left - 7, panelTop, left + span + 7, panelBottom, 0xf216232b);
        g.fill(left - 7, panelTop, left + span + 7, panelTop + 2, 0xffffa63a);
        g.drawString(font, title, left, panelTop + 6, 0xff9bdccc, false);

        // Column widths: Round (46) | Main Fan (76) | 4 Players (equal share of remainder)
        var players = t.ledger.players();
        int roundW = 46;
        int fanW = Math.min(82, Math.max(62, span / 6));
        int playerArea = span - roundW - fanW - 6;
        int colW = playerArea / 4;
        int xRound = left;
        int xFan = xRound + roundW;
        int xPlayers = xFan + fanW;

        // Compact header background (26px tall, centered labels)
        g.fill(left, top, left + span, scoreBodyTop - 1, 0xff223542);
        g.drawCenteredString(font, tr("salasasa.scoreboard.round"), xRound + roundW / 2, top + 9, 0xffc6d9df);
        g.drawCenteredString(font, tr("salasasa.scoreboard.main_fan"), xFan + fanW / 2, top + 9, 0xffc6d9df);
        for (int i = 0; i < 4; i++) {
            int cx = xPlayers + i * colW;
            g.fill(cx, top, cx + 1, scoreBodyBottom, 0x44567280);
            var p = i < players.size() ? players.get(i) : null;
            String name = p == null ? ("P" + (i + 1)) : PlatformText.playerName(p.uid(), p.name());
            g.drawCenteredString(font, font.plainSubstrByWidth(name, colW - 6), cx + colW / 2, top + 2, 0xfff3eee4);
            String curScore = p == null ? "0" : Integer.toString(p.score());
            g.drawString(font, tr("salasasa.scoreboard.delta"), cx + 4, top + 14, 0xff8ea5ad, false);
            int sw = font.width(curScore);
            g.drawString(font, curScore, cx + colW - sw - 4, top + 14, 0xffffd479, false);
        }
        g.fill(xFan, top, xFan + 1, scoreBodyBottom, 0x44567280);
        g.fill(left, scoreBodyTop - 1, left + span, scoreBodyTop, 0xff456270);

        // Rows
        var hands = t.ledger.hands();
        String hoveredFullFan = null;
        if (hands.isEmpty()) {
            g.drawCenteredString(font, tr("salasasa.ui.no_completed_hands"), left + span / 2, scoreBodyTop + 14, 0xffa6b3ac);
        } else {
            int rowH = 18;
            int end = Math.min(hands.size(), scoreOffset + scoreVisible);
            for (int idx = scoreOffset; idx < end; idx++) {
                var h = hands.get(idx);
                int ry = scoreBodyTop + (idx - scoreOffset) * rowH;
                g.fill(left, ry, left + span, ry + rowH, (idx % 2 == 0) ? 0x1cffffff : 0x0affffff);
                g.fill(left, ry + rowH - 1, left + span, ry + rowH, 0x225a6b63);

                String roundName = t.ledger.formatRound(h.round());
                g.drawCenteredString(font, font.plainSubstrByWidth(roundName, roundW - 4), xRound + roundW / 2, ry + 5, 0xffe4ede9);

                String fullFan = h.description().isEmpty() ? "" : String.join(" · ",
                        java.util.Arrays.stream(h.description().split(" · ")).map(c.board::handPattern).toList());
                String mainFan = fullFan.contains(" · ") ? fullFan.substring(0, fullFan.indexOf(" · ")) : fullFan;
                g.drawCenteredString(font, font.plainSubstrByWidth(mainFan, fanW - 6), xFan + fanW / 2, ry + 5, 0xffffe29c);
                if (!fullFan.isEmpty() && mx >= xFan && mx < xPlayers && my >= ry && my < ry + rowH) {
                    hoveredFullFan = fullFan;
                }

                for (int i = 0; i < 4; i++) {
                    int cx = xPlayers + i * colW;
                    int d = i < h.deltas().size() ? h.deltas().get(i) : 0;
                    String dStr = d > 0 ? "+" + d : Integer.toString(d);
                    int dColor = d > 0 ? 0xff66e078 : d < 0 ? (h.tsumo() ? 0xff6fc8e8 : 0xffff6b6b) : 0xff92a09a;
                    g.drawString(font, dStr, cx + 4, ry + 5, dColor, false);
                    if (i < h.totals().size()) {
                        String totStr = Integer.toString(h.totals().get(i));
                        int tw = font.width(totStr);
                        g.drawString(font, totStr, cx + colW - tw - 4, ry + 5, 0xffd5ddd8, false);
                    }
                }
            }
            if (hands.size() > scoreVisible) {
                int barH = scoreBodyBottom - scoreBodyTop;
                int thumbH = Math.max(10, barH * scoreVisible / hands.size());
                int thumbY = scoreBodyTop + (barH - thumbH) * scoreOffset / Math.max(1, hands.size() - scoreVisible);
                g.fill(left + span - 3, scoreBodyTop, left + span, scoreBodyBottom, 0xff2b3632);
                g.fill(left + span - 3, thumbY, left + span, thumbY + thumbH, 0xffffb65c);
            }
        }
        super.render(g, mx, my, delta);
        if (hoveredFullFan != null) {
            g.renderTooltip(font, Component.literal(hoveredFullFan), mx, my);
        }
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float delta) {}

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        if (returnToGame) {
            c.show(c.page);
            return;
        }
        if (tab == Tab.MENU) c.show(c.page);
        else if (tab == Tab.SEAT && !t.roomId().isEmpty()) t.show(Tab.ROOM);
        else t.open();
    }
}
