package cn.satori.mahjong.client;

import static cn.satori.mahjong.client.SalasasaClient.str;
import static cn.satori.mahjong.client.SocialPages.*;
import static cn.satori.mahjong.client.TableTools.integer;

import cn.salasasa.platform.PlatformText;
import cn.satori.mahjong.SatoriMahjong;

import com.google.gson.*;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.*;

final class SocialScreen extends CompatScreen {
    private static final Map<String, Integer> GRADE_TARGET =
            Map.ofEntries(
                    Map.entry("10级", 20),
                    Map.entry("9级", 20),
                    Map.entry("8级", 20),
                    Map.entry("7级", 20),
                    Map.entry("6级", 40),
                    Map.entry("5级", 40),
                    Map.entry("4级", 60),
                    Map.entry("3级", 60),
                    Map.entry("2级", 80),
                    Map.entry("1级", 100),
                    Map.entry("初段", 400),
                    Map.entry("二段", 800),
                    Map.entry("三段", 1200),
                    Map.entry("四段", 1600),
                    Map.entry("五段", 2000),
                    Map.entry("六段", 2400),
                    Map.entry("七段", 2800),
                    Map.entry("八段", 3200),
                    Map.entry("九段", 7000),
                    Map.entry("十段", 100));
    private static final int TEXT = 0xfff3eee4,
            MUTED = 0xffbac9c8,
            GOLD = 0xffffb465,
            BLUE = 0xff8bd5dd;

    private record Line(String left, String right, int color) {}

    final SocialPages s;
    private final List<Line> lines = new ArrayList<>();
    private final Map<Integer, JsonObject> peopleRows = new HashMap<>();
    private int left, top, span, bottom, start, capacity, rowHeight, total, confirmId, chartY;
    private String confirmName = "";
    private EditBox uid;
    private List<Integer> trend = List.of();
    private List<List<Integer>> tileGroups = List.of();
    private String bigWinHeader = "", bigWinFans = "";
    private int tileY, summaryY;
    private boolean twoColumn, draggingBar;
    private boolean ruleDropdownOpen;
    private int dropX, dropY, dropW, dropScroll;
    private List<Rule> dropRules = List.of();

    SocialScreen(SocialPages model) {
        super(Component.literal(tr(model.page == Page.FRIENDS ? "people" : "profile")));
        s = model;
    }

    void refresh() {
        boolean focused = uid != null && getFocused() == uid;
        int cursor = uid == null ? 0 : uid.getCursorPosition();
        rebuildWidgets();
        if (focused && uid != null) {
            setFocused(uid);
            uid.setCursorPosition(Math.min(cursor, uid.getValue().length()));
        }
    }

    private Button button(String name, int x, int y, int w, Runnable r, boolean enabled) {
        var b =
                addRenderableWidget(
                        Button.builder(Component.literal(name), ignored -> r.run())
                                .bounds(x, y, Math.max(12, w), 18)
                                .build());
        b.active = enabled;
        return b;
    }

    private void tab(String label, int i, int count, int y, Runnable run, boolean selected) {
        int gap = 2, available = span - (count - 1) * gap;
        int x = i * available / count, end = (i + 1) * available / count;
        button(label, left + x + i * gap, y, end - x, run, !selected);
    }

    @Override
    protected void init() {
        lines.clear();
        peopleRows.clear();
        trend = List.of();
        tileGroups = List.of();
        bigWinHeader = bigWinFans = "";
        chartY = tileY = summaryY = -1;
        twoColumn = false;
        uid = null;
        span = Math.min(466, width - 22);
        left = (width - span) / 2;
        top = Math.max(5, (height - Math.min(height - 10, 320)) / 2);
        bottom = Math.min(height - 5, top + 320);
        if (s.page == Page.FRIENDS) {
            friends();
            button(tr("back"), left, bottom - 21, 52, this::onClose, true);
            button(tr("refresh"), left + 55, bottom - 21, 55, s::retry, true);
        } else {
            profile();
        }
    }

    private int listBottom() {
        return s.page == Page.PROFILE ? bottom - 10 : bottom - 39;
    }

    private void list(int y, int rh, int count) {
        start = y;
        rowHeight = rh;
        capacity = Math.max(1, (listBottom() - y) / rh);
        total = count;
        s.offset = Math.clamp(s.offset, 0, Math.max(0, total - capacity));
    }

    private void friends() {
        int y = top + 18;
        for (var p : People.values()) {
            int count = s.lists.getOrDefault(p, new JsonArray()).size();
            String tally =
                    s.lists.containsKey(p)
                            ? " " + count + (s.caps.containsKey(p) ? "/" + s.caps.get(p) : "")
                            : "";
            tab(
                    tr(p.name().toLowerCase(Locale.ROOT)) + tally,
                    p.ordinal(),
                    3,
                    y,
                    () -> {
                        confirmId = 0;
                        s.people(p);
                    },
                    s.people == p);
        }
        y += 21;
        if (s.people != People.REQUESTS) {
            uid =
                    addRenderableWidget(
                            new EditBox(
                                    font, left, y, span - 93, 18, Component.literal(tr("uid"))));
            uid.setHint(Component.literal(tr("uid")));
            uid.setMaxLength(12);
            uid.setValue(s.input);
            uid.setResponder(value -> s.input = value);
            button(
                    tr(s.people == People.FOLLOWING ? "follow" : "add"),
                    left + span - 91,
                    y,
                    91,
                    s::submitUid,
                    s.busy.isEmpty());
            y += 21;
        }
        if (confirmId > 0) {
            button(
                    tr("confirm", confirmName),
                    left,
                    y,
                    span - 61,
                    () -> {
                        int target = confirmId;
                        confirmId = 0;
                        s.mutate(
                                s.people == People.FOLLOWING ? "remove_following" : "delete_friend",
                                target,
                                false);
                    },
                    true);
            button(
                    tr("cancel"),
                    left + span - 59,
                    y,
                    59,
                    () -> {
                        confirmId = 0;
                        refresh();
                    },
                    true);
            y += 21;
        }
        if (!s.t.outgoing.isEmpty()) {
            button(
                    tr("cancel_watch"),
                    left,
                    y,
                    span,
                    () -> s.c.send(cn.salasasa.platform.SalasasaProtocol.watchCancel(s.t.outgoing)),
                    true);
            y += 21;
        }
        var rows = s.lists.get(s.people);
        list(y + 2, 38, rows == null ? 0 : rows.size());
        if (rows == null || rows.isEmpty()) {
            line(
                    s.failures.getOrDefault(
                            s.people,
                            rows == null
                                    ? tr("loading")
                                    : tr("empty_" + s.people.name().toLowerCase(Locale.ROOT))),
                    "",
                    MUTED);
            return;
        }
        for (int i = s.offset; i < Math.min(total, s.offset + capacity); i++) {
            var row = rows.get(i).getAsJsonObject();
            int n = i - s.offset, py = start + n * rowHeight;
            int id = integer(row, "user_id", 0);
            String name = str(row, "username", Integer.toString(id));
            peopleRows.put(n, row);
            boolean waiting = s.busy.isEmpty(), request = s.people == People.REQUESTS;
            int count = request ? 3 : s.people == People.FRIENDS ? 4 : 3;
            int w = Math.min(72, (span - 31) / count);
            int x = left + 30;
            button(tr("details"), x, py + 16, w - 2, () -> s.t.openProfile(id), id > 10);
            if (request) {
                button(
                        tr("accept"),
                        x + w,
                        py + 16,
                        w - 2,
                        () -> s.mutate("respond_friend_request", id, true),
                        waiting);
                button(
                        tr("decline"),
                        x + 2 * w,
                        py + 16,
                        w - 2,
                        () -> s.mutate("respond_friend_request", id, false),
                        waiting);
            } else {
                boolean playing = "in_game".equals(str(row, "state", ""));
                button(
                        tr("delayed"),
                        x + w,
                        py + 16,
                        w - 2,
                        () -> s.delayed(row),
                        playing && !str(row, "gamestate_id", "").isEmpty() && s.canWatch());
                if (s.people == People.FRIENDS)
                    button(
                            tr("realtime"),
                            x + 2 * w,
                            py + 16,
                            w - 2,
                            () -> s.realtime(id),
                            playing && s.t.outgoing.isEmpty() && s.canWatch());
                button(
                        tr(s.people == People.FRIENDS ? "remove" : "unfollow"),
                        x + (count - 1) * w,
                        py + 16,
                        w - 2,
                        () -> {
                            confirmId = id;
                            confirmName = name;
                            refresh();
                        },
                        waiting);
            }
        }
    }

    private void profile() {
        int y = top + 41;
        int backW = 52;
        int copyW = 65;
        button(tr("back"), left + span - backW, top + 3, backW, this::onClose, true);
        button(
                tr("copy_uid"),
                left + span - backW - 4 - copyW,
                top + 3,
                copyW,
                () -> {
                    s.c.mc.keyboardHandler.setClipboard(Integer.toString(s.t.profileUid));
                    s.notice = tr("copied");
                    refresh();
                },
                true);
        if (s.t.profileUid != s.c.userId) {
            var friend = s.related(s.t.profileUid);
            String label =
                    friend ? "friends" : s.requested.contains(s.t.profileUid) ? "pending" : "add";
            button(
                    tr(label),
                    left + span - 65,
                    top + 23,
                    65,
                    () -> s.mutate("request_friend", s.t.profileUid, false),
                    !friend
                            && !s.requested.contains(s.t.profileUid)
                            && s.busy.isEmpty()
                            && s.lists.containsKey(People.FRIENDS));
        }
        if (s.t.profile.size() == 0) {
            list(y + 9, 15, 0);
            line(s.t.profileStatus, "", MUTED);
            return;
        }
        int categoryWidth = Math.min(92, span / 4);
        button(tr("ranked"), left, y, categoryWidth - 2, () -> {
            ruleDropdownOpen = false;
            s.mode(true);
        }, !s.ranked);
        button(
                tr("custom"),
                left + categoryWidth,
                y,
                categoryWidth - 2,
                () -> {
                    ruleDropdownOpen = false;
                    s.mode(false);
                },
                s.ranked);
        dropX = left + categoryWidth * 2;
        dropW = span - categoryWidth * 2;
        dropY = y + 19;
        dropRules = RULES.stream().filter(r -> !s.ranked || r.ranked()).toList();
        button(
                s.rule.label() + (ruleDropdownOpen ? " ▴" : " ▾"),
                dropX,
                y,
                dropW,
                () -> {
                    ruleDropdownOpen = !ruleDropdownOpen;
                    dropScroll = 0;
                    refresh();
                },
                true);
        y += 21;
        // Always populate fixed Recent Big Win + 10-game trend strip (matching Unity PlayerInfoPanel)
        summaryY = y;
        prepareFixedRecent(y);
        y += 58;
        if (s.details == Details.RULES || s.details == Details.RECENT) s.details = Details.STATS;
        var tabs =
                s.rule.fans()
                        ? List.of(Details.STATS, Details.FANS)
                        : List.of(Details.STATS);
        for (var d : tabs) {
            tab(
                    tr(d.name().toLowerCase(Locale.ROOT)),
                    tabs.indexOf(d),
                    tabs.size(),
                    y,
                    () -> s.detail(d),
                    s.details == d);
        }
        y += 21;
        if (!s.statsError.isEmpty() || s.stats == null) {
            list(y, 15, 0);
            line(s.statsError.isEmpty() ? tr("loading") : s.statsError, "", MUTED);
            return;
        }
        if (s.details == Details.FANS) {
            var fan = object(s.stats, s.ranked ? "ranked_fan_stats" : "total_fan_stats");
            if (fan.size() == 0 && s.ranked) fan = object(s.stats, "total_fan_stats");
            fan.entrySet().stream()
                    .sorted(
                            (a, b) ->
                                    Integer.compare(
                                            b.getValue().getAsInt(), a.getValue().getAsInt()))
                    .forEach(
                            e -> {
                                if (e.getValue().getAsInt() > 0)
                                    line(
                                            PlatformText.handPattern(s.rule.family(), e.getKey()),
                                            e.getValue().getAsString(),
                                            TEXT);
                            });
            if (lines.isEmpty()) line(tr("empty_fans"), "", MUTED);
            twoColumn = lines.size() > 1;
            list(y + 4, 15, twoColumn ? (lines.size() + 1) / 2 : lines.size());
            return;
        }
        var history = array(s.stats, "history_stats");
        var modes = new ArrayList<>(s.ranked ? s.rule.rankedModes() : s.rule.customModes());
        for (var raw : history) {
            String mode = normalizeMode(raw.getAsJsonObject());
            if (!mode.isEmpty() && !modes.contains(mode)) modes.add(mode);
        }
        modes.sort(cn.satori.mahjong.Java17Compat.reversed(Comparator.comparingInt(SocialScreen::lengthOfMode)));
        s.selectedMode = Math.clamp(s.selectedMode, 0, modes.size());
        String mode = s.selectedMode == 0 ? "" : modes.get(s.selectedMode - 1);
        if (!modes.isEmpty()) {
            button(
                    tr("format", mode.isEmpty() ? tr("all") : modeName(mode)) + " ›",
                    left,
                    y,
                    span,
                    () -> {
                        s.selectedMode = (s.selectedMode + 1) % (modes.size() + 1);
                        s.offset = 0;
                        refresh();
                    },
                    true);
            y += 21;
        }
        var values = new LinkedHashMap<String, Long>();
        for (int i = 0; i < history.size(); i++)
            if (mode.isEmpty() || mode.equals(normalizeMode(history.get(i).getAsJsonObject()))) {
                var r = history.get(i).getAsJsonObject();
                if (!str(r, "rule", s.rule.key()).equals(s.rule.key())) continue;
                for (var e : r.entrySet()) {
                    if (e.getValue().isJsonPrimitive()
                            && e.getValue().getAsJsonPrimitive().isNumber())
                        values.merge(e.getKey(), e.getValue().getAsLong(), Long::sum);
                }
                for (var e : object(r, "riichi_details").entrySet())
                    if (e.getValue().isJsonPrimitive()
                            && e.getValue().getAsJsonPrimitive().isNumber())
                        values.merge(e.getKey(), e.getValue().getAsLong(), Long::sum);
            }
        if (values.isEmpty()) line(tr("empty_stats"), "", MUTED);
        else {
            for (var pair :
                    List.of(
                            new String[] {"win_count", "total_rounds", "win_rate"},
                            new String[] {"deal_in_count", "total_rounds", "deal_rate"},
                            new String[] {"self_draw_count", "win_count", "self_rate"},
                            new String[] {"fulu_round_count", "total_rounds", "call_rate"},
                            new String[] {"riichi_round_count", "total_rounds", "riichi_rate"},
                            new String[] {"busted_count", "final_score_count", "busted_rate"},
                            new String[] {"cuohe_count", "total_rounds", "false_win_rate"})) {
                if (pair[0].equals("cuohe_count") && !s.rule.family().equals("guobiao")) continue;
                long denom = values.getOrDefault(pair[1], 0L);
                if (denom > 0 && values.containsKey(pair[0]))
                    line(
                            tr(pair[2]),
                            String.format(
                                    Locale.ROOT, "%.2f%%", 100d * values.get(pair[0]) / denom),
                            BLUE);
            }
            long games = values.getOrDefault("total_games", 0L);
            long weighted = 0;
            boolean hasPlaces = false;
            var places =
                    List.of(
                            "first_place_count",
                            "second_place_count",
                            "third_place_count",
                            "fourth_place_count");
            if (s.rule.family().equals("riichi"))
                games =
                        places.stream()
                                .limit(s.rule.players())
                                .mapToLong(k -> values.getOrDefault(k, 0L))
                                .sum();
            for (int i = 0; i < s.rule.players() && i < places.size(); i++)
                if (values.containsKey(places.get(i))) {
                    weighted += (i + 1) * values.get(places.get(i));
                    hasPlaces = true;
                    if (games > 0)
                        line(
                                tr("place_rate", i + 1),
                                String.format(
                                        Locale.ROOT,
                                        "%.2f%%",
                                        100d * values.get(places.get(i)) / games),
                                BLUE);
                }
            if (hasPlaces && games > 0)
                line(
                        tr("mean_place"),
                        String.format(Locale.ROOT, "%.2f", weighted / (double) games),
                        BLUE);
            for (var pair :
                    List.of(
                            new String[] {"total_win_turn", "win_count", "mean_turn"},
                            new String[] {"total_fan_score", "win_count", "mean_win"},
                            new String[] {"total_fangchong_score", "deal_in_count", "mean_loss"},
                            new String[] {"total_round_score", "total_games", "mean_score"},
                            new String[] {"total_riichi_turn", "riichi_round_count", "mean_riichi"},
                            new String[] {"total_win_points", "win_count", "mean_win_points"})) {
                long denom = values.getOrDefault(pair[1], 0L);
                String statKey = pair[2];
                if (statKey.equals("mean_win") || statKey.equals("mean_loss")) {
                    String unit = statKey.equals("mean_win") ? s.rule.winUnit() : s.rule.lossUnit();
                    if (unit.equals("none")) continue;
                    statKey += "." + unit;
                }
                if (denom > 0 && values.containsKey(pair[0]))
                    line(
                            tr(statKey),
                            String.format(
                                    Locale.ROOT, "%.2f", values.get(pair[0]) / (double) denom),
                            BLUE);
            }
            values.forEach(
                    (k, v) -> {
                        String key = "salasasa.social.stat." + k;
                        line(
                                GuiCompat.hasTranslation(key)
                                        ? net.minecraft.client.resources.language.I18n.get(key)
                                        : k.replace('_', ' '),
                                v.toString(),
                                TEXT);
                    });
        }
        twoColumn = lines.size() > 1;
        list(y + 4, 15, twoColumn ? (lines.size() + 1) / 2 : lines.size());
    }

    private String normalizeMode(JsonObject row) {
        String value = str(row, "mode", "");
        if (s.rule.players() == 3)
            value = value.replace("/4_sanma", "/3").replace("/3_sanma", "/3");
        return s.ranked && !value.isEmpty() && !value.endsWith("_rank") ? value + "_rank" : value;
    }

    private static int lengthOfMode(String mode) {
        try {
            return Integer.parseInt(mode.split("/", 2)[0]);
        } catch (NumberFormatException badMode) {
            return 0;
        }
    }

    private String modeName(String mode) {
        int length = lengthOfMode(mode);
        if (length <= 0) return tr("mode.unlimited");
        if (s.rule.family().equals("sichuan")) return tr("mode.hands", length * s.rule.players());
        if (s.rule.key().equals("sanhua")) return tr("mode.hands", length);
        if (s.rule.family().equals("hongque") || length > 4) return tr("mode.rounds", length);
        return tr("mode." + length);
    }

    private void prepareFixedRecent(int y) {
        chartY = y + 12;
        if (s.recent == null) return;
        var category = object(object(s.recent, s.rule.key()), s.ranked ? "match" : "custom");
        var rows = array(category, "placements");
        var positions = new ArrayList<Integer>();
        for (var v : rows) {
            int rank = integer(v.getAsJsonObject(), "rank", 0);
            if (rank >= 1 && rank <= s.rule.players()) positions.add(rank);
        }
        if (positions.size() > 10) {
            positions = new ArrayList<>(positions.subList(positions.size() - 10, positions.size()));
        }
        trend = List.copyOf(positions);
        var win = object(category, "big_win");
        if (win.size() > 0) {
            bigWinHeader = tr("big_win") + "  " + tr("fan_amount", integer(win, "total_fan", 0));
            var f = array(win, "fans");
            String fans =
                    String.join(
                            " · ",
                            f.asList().stream()
                                    .map(
                                            e ->
                                                    PlatformText.handPattern(
                                                            s.rule.family(), e.getAsString()))
                                    .toList());
            if (fans.isBlank() && win.has("fan_name"))
                fans = PlatformText.handPattern(s.rule.family(), str(win, "fan_name", ""));
            bigWinFans = fans;
            var groups = new ArrayList<List<Integer>>();
            var concealed = array(win, "concealed_tiles");
            if (!concealed.isEmpty())
                groups.add(concealed.asList().stream().map(JsonElement::getAsInt).toList());
            for (var meld : array(win, "melds"))
                if (meld.isJsonArray() && !meld.getAsJsonArray().isEmpty())
                    groups.add(meld.getAsJsonArray().asList().stream().map(JsonElement::getAsInt).toList());
            if (!groups.isEmpty()) {
                tileGroups = groups;
                tileY = y + 29;
            }
        }
    }

    private void line(String left, String right, int color) {
        lines.add(new Line(left, right, color));
    }

    private void scroll(int d) {
        int next = Math.clamp(s.offset + d, 0, Math.max(0, total - capacity));
        if (next != s.offset) {
            s.offset = next;
            refresh();
        }
    }

    private int dropVisible() {
        return Math.max(1, Math.min(dropRules.size(), (bottom - 24 - dropY) / 17));
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (ruleDropdownOpen && button == 0) {
            int vis = dropVisible();
            int dropH = vis * 17 + 4;
            if (mx >= dropX && mx <= dropX + dropW && my >= dropY && my <= dropY + dropH) {
                int idx = dropScroll + (int) ((my - dropY - 2) / 17);
                if (idx >= 0 && idx < dropRules.size()) {
                    ruleDropdownOpen = false;
                    s.rule(dropRules.get(idx));
                    return true;
                }
            }
            ruleDropdownOpen = false;
            refresh();
            return true;
        }
        if (total > capacity && button == 0 && mx >= left + span - 4 && mx <= left + span + 5
                && my >= start && my <= listBottom()) {
            draggingBar = true;
            dragBar(my);
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (draggingBar) {
            dragBar(my);
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (draggingBar) {
            draggingBar = false;
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    private void dragBar(double my) {
        int h = Math.max(1, listBottom() - start);
        int maxOff = Math.max(0, total - capacity);
        int next = Math.clamp((int) Math.round((my - start) * maxOff / h), 0, maxOff);
        if (next != s.offset) {
            s.offset = next;
            if (s.page == Page.FRIENDS) refresh();
        }
    }

    //? if >=1.20.2 {
    @Override
    public boolean mouseScrolled(double x, double y, double h, double v) {
    //?} else {
    /*@Override
    public boolean mouseScrolled(double x, double y, double v) {
        double h = 0;
    *///?}
        if (ruleDropdownOpen && v != 0) {
            int maxDrop = Math.max(0, dropRules.size() - dropVisible());
            dropScroll = Math.clamp(dropScroll + (v > 0 ? -1 : 1), 0, maxDrop);
            return true;
        }
        if (v != 0 && x >= left && x <= left + span && y >= start && y <= bottom) {
            scroll(v > 0 ? -1 : 1);
            return true;
        }
        //? if >=1.20.2 {
        return super.mouseScrolled(x, y, h, v);
        //?} else {
        /*return super.mouseScrolled(x, y, v);
        *///?}
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (ruleDropdownOpen && key == 256) {
            ruleDropdownOpen = false;
            refresh();
            return true;
        }
        if (uid != null && uid.isFocused() && (key == 257 || key == 335)) {
            s.submitUid();
            return true;
        }
        if (key == 266 || key == 267) {
            scroll(key == 266 ? -capacity : capacity);
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        s.back();
    }

    //? if >=1.20.2 {
    @Override public void renderBackground(GuiGraphics g, int mx, int my, float dt) {}
    //?} else {
    /*@Override public void renderBackground(GuiGraphics g) {}
    *///?}

    private void text(GuiGraphics g, String txt, int x, int y, int limit, int color) {
        if (limit < 1) return;
        String clipped =
                font.width(txt) > limit
                        ? font.plainSubstrByWidth(txt, Math.max(1, limit - font.width("…"))) + "…"
                        : txt;
        g.drawString(font, clipped, x, y, color, false);
    }

    private void portrait(GuiGraphics g, int id, int x, int y, int size, int frame) {
        int image =
                switch (id) {
                    case 2302, 2303 -> id;
                    default -> 1;
                };
        int tex = image == 1 ? 300 : 512;
        g.fill(x - 1, y - 1, x + size + 1, y + size + 1, frame == 2202 ? 0xff7acde4 : 0xffefc23d);
        GuiCompat.blit(
                g,
                SatoriMahjong.id("textures/social/" + image + ".png"),
                x,
                y,
                size,
                size,
                0f,
                0f,
                tex,
                tex,
                tex,
                tex);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float dt) {
        g.fill(left - 5, top - 4, left + span + 5, bottom, 0xf5223035);
        g.fill(left - 5, top - 4, left + span + 5, top - 2, 0xffff9d52);
        if (s.page == Page.FRIENDS) {
            text(g, tr("people"), left, top + 2, span, TEXT);
            for (var e : peopleRows.entrySet()) {
                var r = e.getValue();
                int y = start + e.getKey() * rowHeight;
                portrait(g, integer(r, "profile_image_id", 1), left + 1, y + 4, 23, 0);
                String state = str(r, "state", "");
                String status =
                        Set.of("offline", "online", "in_game", "in_room").contains(state)
                                ? tr(state)
                                : state;
                int distance = status.isEmpty() ? 0 : font.width(status) + 6;
                text(
                        g,
                        str(r, "username", "") + "  ·  " + integer(r, "user_id", 0),
                        left + 30,
                        y + 3,
                        span - 32 - distance,
                        TEXT);
                text(
                        g,
                        status,
                        left + span - distance,
                        y + 3,
                        distance,
                        "in_game".equals(state)
                                ? BLUE
                                : "online".equals(state) ? 0xff9fdb8b : MUTED);
            }
        } else {
            var info = object(s.t.profile, "user_settings");
            portrait(
                    g,
                    integer(info, "profile_image_id", 1),
                    left + 2,
                    top + 3,
                    31,
                    integer(info, "avatar_frame_id", 0));
            int id = integer(info, "title_id", 0);
            String display = s.titles.getOrDefault(id, "");
            text(g, str(info, "username", tr("profile")), left + 40, top + 2, span - 113, GOLD);
            text(
                    g,
                    "UID " + s.t.profileUid + (display.isBlank() ? "" : "   " + display),
                    left + 40,
                    top + 14,
                    span - 113,
                    MUTED);
            var rating = object(object(s.t.profile, "ratings"), s.rule.key());
            String rank = str(rating, "rank_name", ""),
                    score = str(rating, "elo", str(rating, "rank_score", ""));
            if (rating.size() == 0 && s.rule.key().equals("guobiao")) {
                rank = str(s.t.profile, "guobiao_rank", "");
                score = str(s.t.profile, "guobiao_score", "");
            }
            if (!score.isEmpty() || !rank.isEmpty()) {
                String system = str(rating, "system", "");
                text(
                        g,
                        s.rule.label()
                                + "  "
                                + ("elo".equals(system) ? "Elo" : PlatformText.label(rank))
                                + "  "
                                + score,
                        left + 40,
                        top + 24,
                        span - 113,
                        TEXT);
                Integer target = GRADE_TARGET.get(rank);
                if (target != null && !"elo".equals(system)) {
                    var value =
                            rating.has("rank_score")
                                    ? rating.get("rank_score")
                                    : s.t.profile.get("guobiao_score");
                    if (value != null
                            && value.isJsonPrimitive()
                            && value.getAsJsonPrimitive().isNumber()) {
                        int w = Math.min(142, Math.max(12, span - 116));
                        int end = (int) (w * Math.clamp(value.getAsDouble() / target, 0d, 1d));
                        g.fill(left + 40, top + 35, left + 40 + w, top + 37, 0xff45575b);
                        g.fill(left + 40, top + 35, left + 40 + end, top + 37, GOLD);
                    }
                }
            }
            if (summaryY >= 0) {
                // Fixed side-by-side strip: Left = 10-game trend chart, Right = Recent Big Win (Unity PlayerInfoPanel)
                int chartBoxW = (span - 6) * 52 / 100;
                int winBoxX = left + chartBoxW + 6;
                int winBoxW = span - chartBoxW - 6;
                int boxH = 54;
                // Left card: 10-game trend chart
                g.fill(left, summaryY, left + chartBoxW, summaryY + boxH, 0x55122029);
                text(g, tr("recent"), left + 5, summaryY + 3, chartBoxW - 10, GOLD);
                final int capacitySlots = 10;
                int x0 = left + 16, cw = chartBoxW - 22, n = Math.min(trend.size(), capacitySlots), max = s.rule.players();
                int cyTop = summaryY + 15, cySpan = 30;
                for (int r = 1; r <= max; r++) {
                    int ry = cyTop + (r - 1) * cySpan / Math.max(1, max - 1);
                    g.fill(x0, ry, x0 + cw, ry + 1, 0xff41575b);
                    g.drawString(font, Integer.toString(r), left + 4, ry - 3, MUTED, false);
                }
                for (int slot = 0; slot < capacitySlots; slot++) {
                    int sx = x0 + slot * (cw - 4) / (capacitySlots - 1);
                    g.fill(sx, cyTop, sx + 1, cyTop + cySpan + 1, 0x2268858d);
                }
                for (int i = 0; i < n; i++) {
                    int px2 = x0 + i * (cw - 4) / (capacitySlots - 1),
                            py2 = cyTop + (trend.get(i) - 1) * cySpan / Math.max(1, max - 1);
                    if (i > 0) {
                        int px1 = x0 + (i - 1) * (cw - 4) / (capacitySlots - 1),
                                py1 = cyTop + (trend.get(i - 1) - 1) * cySpan / Math.max(1, max - 1);
                        int steps = Math.max(1, Math.max(px2 - px1, Math.abs(py2 - py1)));
                        for (int k = 0; k <= steps; k++) {
                            int xx = px1 + (px2 - px1) * k / steps, yy = py1 + (py2 - py1) * k / steps;
                            g.fill(xx, yy, xx + 1, yy + 1, GOLD);
                        }
                    }
                    g.fill(px2 - 2, py2 - 2, px2 + 3, py2 + 3, 0xffffd84d);
                }
                if (n == 0) {
                    text(g, s.recent == null ? tr("loading") : tr("empty_recent"), x0 + 6, cyTop + 10, cw - 10, MUTED);
                }
                // Right card: Recent Big Win
                g.fill(winBoxX, summaryY, winBoxX + winBoxW, summaryY + boxH, 0x55122029);
                if (!bigWinHeader.isEmpty()) {
                    text(g, bigWinHeader, winBoxX + 5, summaryY + 3, winBoxW - 10, GOLD);
                    if (!bigWinFans.isEmpty()) {
                        text(g, bigWinFans, winBoxX + 5, summaryY + 14, winBoxW - 10, TEXT);
                    }
                    if (!tileGroups.isEmpty() && tileY >= 0) {
                        int count = tileGroups.stream().mapToInt(List::size).sum();
                        int tw = Math.min(13, Math.max(5, (winBoxW - 10 - (tileGroups.size() - 1) * 3) / Math.max(1, count)));
                        int th = Math.min(20, Math.round(tw * 1.38f));
                        int tx = winBoxX + 5;
                        for (var group : tileGroups) {
                            for (int tile : group) {
                                GuiTile.draw(g, PlayBoard.face(tile), tx, summaryY + 28, tw, th);
                                tx += tw;
                            }
                            tx += 3;
                        }
                    }
                } else {
                    text(g, tr("big_win"), winBoxX + 5, summaryY + 3, winBoxW - 10, GOLD);
                    text(g, s.recent == null ? tr("loading") : tr("empty_recent"), winBoxX + 5, summaryY + 22, winBoxW - 10, MUTED);
                }
            }
        }
        int first = total == 0 ? 0 : s.offset;
        if (twoColumn) {
            int colW = (span - 10) / 2;
            int midX = left + colW + 4;
            g.fill(midX, start, midX + 1, Math.min(listBottom(), start + Math.min(capacity, total - first) * rowHeight), 0x4458747d);
            for (int row = first; row < Math.min(total, first + capacity); row++) {
                int y = start + (row - first) * rowHeight;
                if (row % 2 == 0) g.fill(left, y, left + span - 4, y + rowHeight - 1, 0x16ffffff);
                for (int col = 0; col < 2; col++) {
                    int idx = row * 2 + col;
                    if (idx >= lines.size()) break;
                    var r = lines.get(idx);
                    int cx = col == 0 ? left + 4 : midX + 5;
                    int rightW = font.width(r.right());
                    text(g, r.left(), cx, y + 3, colW - rightW - 10, r.color());
                    text(g, r.right(), cx + colW - rightW - 6, y + 3, rightW + 1, r.color());
                }
            }
        } else {
            for (int i = first; i < Math.min(lines.size(), first + capacity); i++) {
                var r = lines.get(i);
                int y = start + (i - first) * rowHeight + 2;
                int rightW = font.width(r.right());
                text(g, r.left(), left + 3, y, span - rightW - 12, r.color());
                text(g, r.right(), left + span - rightW - 4, y, rightW + 1, r.color());
            }
        }
        if (!s.notice.isEmpty()) text(g, s.notice, left + 2, s.page == Page.PROFILE ? top + 24 : bottom - 35, span - 140, GOLD);
        if (total > capacity) {
            int h = (listBottom() - start);
            int thumb = Math.max(8, h * capacity / total),
                    y = start + (h - thumb) * s.offset / Math.max(1, total - capacity);
            g.fill(left + span - 2, start, left + span + 2, start + h, 0xff2b3e46);
            g.fill(left + span - 2, y, left + span + 2, y + thumb, BLUE);
        }
        super.render(g, mx, my, dt);
        if (ruleDropdownOpen) {
            int vis = dropVisible();
            int dropH = vis * 17 + 4;
            g.fill(dropX - 1, dropY - 1, dropX + dropW + 1, dropY + dropH + 1, 0xff5a7a88);
            g.fill(dropX, dropY, dropX + dropW, dropY + dropH, 0xf8192831);
            for (int i = 0; i < vis && dropScroll + i < dropRules.size(); i++) {
                var r = dropRules.get(dropScroll + i);
                int ry = dropY + 2 + i * 17;
                boolean hovered = mx >= dropX && mx <= dropX + dropW && my >= ry && my < ry + 17;
                boolean selected = r.equals(s.rule);
                if (hovered) g.fill(dropX + 1, ry, dropX + dropW - 1, ry + 16, 0xff2e4756);
                else if (selected) g.fill(dropX + 1, ry, dropX + dropW - 1, ry + 16, 0xff243a47);
                text(g, r.label(), dropX + 6, ry + 4, dropW - 12, selected ? GOLD : TEXT);
            }
        }
    }
}
