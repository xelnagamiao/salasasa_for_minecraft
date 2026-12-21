package cn.satori.mahjong.client;

import cn.salasasa.platform.LobbyRules;
import cn.salasasa.platform.SalasasaProtocol;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static cn.salasasa.platform.PlatformText.tr;
import static cn.satori.mahjong.client.SalasasaClient.*;
import static cn.satori.mahjong.client.TableTools.integer;

/**
 * Unified connected lobby with classic blue-slate 2-layer layout, Unity-style Room/Spectator/Match
 * prefabs, bottom-of-sidebar "退出联机服务器", and compact Room ID join bar.
 */
final class LobbyRoomBrowser {
    enum RuleFilter {
        SUPPORTED("salasasa.library.supported"),
        ALL("salasasa.library.all"),
        UNSUPPORTED("salasasa.library.other");

        final String key;

        RuleFilter(String key) {
            this.key = key;
        }

        boolean matches(boolean isSupported) {
            return switch (this) {
                case SUPPORTED -> isSupported;
                case ALL -> true;
                case UNSUPPORTED -> !isSupported;
            };
        }
    }

    private record RoomCard(int x, int y, int w, int h, JsonObject room, boolean supported) {}
    private record WatchCard(int x, int y, int w, int h, JsonObject row, boolean supported) {}
    private record MatchCard(int x, int y, int w, int h, String key, JsonObject stat, boolean enrolled, boolean playable, String lockReason) {}
    private record FriendRow(int y, JsonObject row) {}

    /** Button clipped visually and for pointer hit-testing to a scrollable list viewport. */
    private static class ClippedButton extends CompatButton {
        final int clipL, clipT, clipR, clipB;

        ClippedButton(int x, int y, int w, int h, Component label, OnPress press,
                      int clipL, int clipT, int clipR, int clipB) {
            super(x, y, w, h, label, press, DEFAULT_NARRATION);
            this.clipL = clipL;
            this.clipT = clipT;
            this.clipR = clipR;
            this.clipB = clipB;
        }

        private boolean insideClip(double mx, double my) {
            return mx >= clipL && mx < clipR && my >= clipT && my < clipB;
        }

        @Override
        public boolean isMouseOver(double mx, double my) {
            return insideClip(mx, my) && super.isMouseOver(mx, my);
        }

        @Override
        public boolean mouseClicked(double mx, double my, int button) {
            return insideClip(mx, my) && super.mouseClicked(mx, my, button);
        }

        @Override
        protected void drawButton(GuiGraphics g, int mx, int my, float dt) {
            g.enableScissor(clipL, clipT, clipR, clipB);
            drawClipped(g, mx, my, dt);
            g.disableScissor();
        }

        protected void drawClipped(GuiGraphics g, int mx, int my, float dt) {
            drawDefaultButton(g, mx, my, dt);
        }
    }

    private SalasasaScreen screen;
    private RuleFilter roomFilter = RuleFilter.SUPPORTED;
    private RuleFilter libraryFilter = RuleFilter.SUPPORTED;
    private int railX, railRight, bodyTop, bodyBottom, listX, listY, listRight, listBottom, footerY;
    private int activeTabX, activeTabW, headerY;
    private int scrollPx, contentHeight, viewportTop, viewportBottom, scrollStepPx = 16;
    private String roomIdInput = "";
    private String recordLookup = "";
    private final List<FriendRow> visiblePeople = new ArrayList<>();
    private final List<RoomCard> visibleRooms = new ArrayList<>();
    private final List<WatchCard> visibleWatches = new ArrayList<>();
    private final List<MatchCard> visibleMatches = new ArrayList<>();
    private int friendRowHeight = 36;
    private int matchHeaderY, matchSlotsY;
    private String matchSummaryText = "";

    void populate(SalasasaScreen owner, int x, int y, int width, int bottom, Runnable leave) {
        screen = owner;
        var client = screen.c;
        visiblePeople.clear();
        visibleRooms.clear();
        visibleWatches.clear();
        visibleMatches.clear();
        matchSummaryText = "";
        headerY = y;

        // 1. Persistent 5-tab header bar: 房间 - 匹配 - 观战 - 好友 - 牌谱
        var tabs = LobbyTab.values();
        String[] keys = {"rooms", "match", "watch", "friends", "records"};
        int gap = 3;
        boolean lockedQueue = !client.ranked.joined.isEmpty() || client.ranked.committed;
        for (int i = 0; i < tabs.length; i++) {
            int start = i * (width + gap) / tabs.length;
            int end = (i + 1) * (width + gap) / tabs.length - gap;
            var tabEnum = tabs[i];
            boolean selected = client.lobbyTab == tabEnum;
            int bx = x + start, bw = end - start;
            if (selected) {
                activeTabX = bx;
                activeTabW = bw;
            }
            var btn = screen.button(tr("salasasa.rooms." + keys[i]), bx, y, bw, () -> selectTab(tabEnum));
            if (selected) {
                btn.setMessage(Component.literal(tr("salasasa.rooms." + keys[i])).withStyle(st -> st.withColor(0xffffb65c)));
            }
            if ((tabEnum == LobbyTab.WATCH || tabEnum == LobbyTab.RECORDS) && lockedQueue) {
                btn.active = false;
            }
        }

        // 2. Narrow left sidebar (Layer 1) with "退出联机服务器" pinned at the very bottom
        var font = client.mc.font;
        int railText = Math.max(font.width(tr("salasasa.rooms.leave")),
                Math.max(font.width(tr("salasasa.library.supported")), font.width(tr("salasasa.library.other"))));
        int railW = Math.min(86, Math.max(70, railText + 10));
        railX = x;
        railRight = x + railW;
        bodyTop = y + 24;
        bodyBottom = bottom;
        listX = railRight + 5;
        listRight = x + width;
        listY = bodyTop + 5;
        footerY = bodyBottom - 23;
        listBottom = footerY - 5;

        // Bottom-most sidebar button across ALL tabs: 退出联机服务器 (aligned with footerY / 刷新房间 row)
        var exitBtn = screen.button(tr("salasasa.rooms.leave"), railX, footerY, railW, leave);
        if (client.lobbyTab == LobbyTab.MATCH && client.ranked.committed) {
            exitBtn.active = false;
        }

        switch (client.lobbyTab) {
            case ROOMS -> populateRooms(client, font);
            case MATCH -> populateMatch(client, font);
            case WATCH -> populateWatch(client, font);
            case FRIENDS -> populateFriends(client, font);
            case RECORDS -> populateRecords(client, font);
        }
    }

    private void selectTab(LobbyTab next) {
        var c = screen.c;
        if (c.lobbyTab == next) return;
        c.lobbyTab = next;
        scrollPx = 0;
        switch (next) {
            case ROOMS -> c.send(SalasasaProtocol.rooms());
            case MATCH -> {
                c.ranked.open = true;
                c.ranked.poll();
            }
            case WATCH -> {
                c.library.mode = LobbyLibrary.Mode.WATCH;
                libraryFilter = RuleFilter.SUPPORTED;
                c.library.supported = true;
                c.library.fetch(false);
            }
            case FRIENDS -> {
                c.tools.social.page = SocialPages.Page.FRIENDS;
                c.tools.social.people(c.tools.social.people);
                c.tools.social.fetchFriends();
            }
            case RECORDS -> {
                c.library.mode = LobbyLibrary.Mode.RECORD;
                libraryFilter = RuleFilter.SUPPORTED;
                c.library.supported = true;
                c.library.fetch(false);
            }
        }
        screen.refresh();
    }

    // -------------------------------------------------------------------------
    // 1. ROOMS TAB (Unity RoomItem 2-band prefab + 刷新房间 | 输入房间ID | 加入房间 | 创建房间)
    // -------------------------------------------------------------------------
    private void populateRooms(SalasasaClient client, Font font) {
        int railW = railRight - railX;
        var filters = RuleFilter.values();
        for (int i = 0; i < filters.length; i++) {
            var f = filters[i];
            String caption = tr(f.key);
            boolean active = roomFilter == f;
            var btn = screen.button(caption, railX, bodyTop + 22 * i, railW, () -> {
                roomFilter = f;
                client.supported = (f != RuleFilter.UNSUPPORTED);
                scrollPx = 0;
                screen.refresh();
            });
            if (active) btn.setMessage(Component.literal(caption).withStyle(st -> st.withColor(0xffffb65c)));
        }

        var rows = new ArrayList<JsonObject>();
        for (var value : client.rooms) {
            if (!value.isJsonObject()) continue;
            var obj = value.getAsJsonObject();
            if (roomFilter.matches(LobbyRules.supported(obj))) rows.add(obj);
        }
        int cardH = 40;
        int rowStep = 44;
        viewportTop = listY;
        viewportBottom = listBottom;
        scrollStepPx = 16;
        contentHeight = rows.isEmpty() ? 0 : (rows.size() * rowStep - (rowStep - cardH));
        int viewH = Math.max(1, viewportBottom - viewportTop);
        int maxScroll = Math.max(0, contentHeight - viewH);
        scrollPx = Math.clamp(scrollPx, 0, maxScroll);
        int barReserve = maxScroll > 0 ? 7 : 0;
        int innerLeft = listX + 5;
        int cardW = listRight - innerLeft - 5 - barReserve;

        for (int i = 0; i < rows.size(); i++) {
            int cy = viewportTop + i * rowStep - scrollPx;
            if (cy + cardH <= viewportTop || cy >= viewportBottom) continue;
            var room = rows.get(i);
            boolean canPlay = LobbyRules.supported(room);
            boolean locked = flag(room, "has_password");
            boolean running = flag(room, "is_game_running");
            String id = str(room, "room_id", "");
            int count = roomPlayerCount(room);
            int capacity = Math.max(1, integer(room, "max_player", 4));
            visibleRooms.add(new RoomCard(innerLeft, cy, cardW, cardH, room, canPlay));

            String joinText = running ? tr("salasasa.rooms.in_game") : count >= capacity ? tr("salasasa.rooms.full") : tr("salasasa.rooms.join");
            int btnW = 50;
            var joinBtn = screen.widget(new ClippedButton(
                    innerLeft + cardW - btnW - 3, cy + 2, btnW, 16, Component.literal(joinText),
                    b -> {
                        if (locked) {
                            client.message = "";
                            RenderCompat.setScreen(client.mc, new RoomPasswordScreen(screen, room));
                        } else client.joinRoom(id, "", null);
                    }, listX + 1, viewportTop, listRight - 1, viewportBottom));
            joinBtn.active = canPlay && !running && count < capacity && !id.isBlank();
        }
        if (rows.isEmpty()) {
            screen.button(tr("salasasa.rooms.empty"), innerLeft, listY, cardW, () -> {}).active = false;
        }

        // Bottom bar: 刷新房间 | 输入房间 ID | 加入房间 (disabled when empty) | 创建房间
        int footLeft = listX + 5;
        int footW = listRight - footLeft - 5;
        int gap = 4;
        int refreshW = Math.min(64, Math.max(52, font.width(tr("salasasa.ui.refresh_rooms")) + 10));
        int joinW = Math.min(64, Math.max(52, font.width(tr("salasasa.rooms.join")) + 10));
        int createW = Math.min(68, Math.max(56, font.width(tr("salasasa.rooms.create")) + 10));
        int inputW = Math.max(50, footW - refreshW - joinW - createW - gap * 3);

        screen.button(tr("salasasa.ui.refresh_rooms"), footLeft, footerY, refreshW,
                () -> client.send(SalasasaProtocol.rooms()));

        int inputX = footLeft + refreshW + gap;
        var idBox = screen.widget(new EditBox(font, inputX, footerY, inputW, 18, Component.translatable("salasasa.rooms.enter_id")));
        idBox.setHint(Component.translatable("salasasa.rooms.enter_id"));
        idBox.setMaxLength(32);
        idBox.setValue(roomIdInput);

        int joinX = inputX + inputW + gap;
        var joinByIdBtn = screen.button(tr("salasasa.rooms.join"), joinX, footerY, joinW, () -> {
            String target = roomIdInput.trim();
            if (target.isEmpty()) return;
            for (var v : client.rooms) {
                if (v.isJsonObject() && target.equals(str(v.getAsJsonObject(), "room_id", ""))
                        && flag(v.getAsJsonObject(), "has_password")) {
                    client.message = "";
                    RenderCompat.setScreen(client.mc, new RoomPasswordScreen(screen, v.getAsJsonObject()));
                    return;
                }
            }
            client.joinRoom(target, "", null);
        });
        joinByIdBtn.active = !roomIdInput.trim().isEmpty();
        idBox.setResponder(v -> {
            roomIdInput = v;
            joinByIdBtn.active = !v.trim().isEmpty();
        });

        int createX = joinX + joinW + gap;
        screen.button(tr("salasasa.rooms.create"), createX, footerY, footLeft + footW - createX, () -> {
            client.settings = client.defaults();
            client.show(SalasasaClient.Page.RULES);
        });
    }

    // -------------------------------------------------------------------------
    // 2. MATCH TAB (Unity MatchLobbyView + 2-column MatchButton cards + MatchQueueSlot pills)
    // -------------------------------------------------------------------------
    private void populateMatch(SalasasaClient client, Font font) {
        var model = client.ranked;
        int railW = railRight - railX;
        var groups = cn.salasasa.platform.RankedQueues.GROUPS;
        int groupStep = Math.min(22, Math.max(12, (bodyBottom - bodyTop) / groups.size()));
        for (int i = 0; i < groups.size(); i++) {
            String g = groups.get(i);
            boolean active = model.group.equals(g);
            int totalPlayers = 0;
            for (var entry : model.queues.entrySet()) {
                if (RankedLobby.groupOf(entry.getKey()).equals(g) && entry.getValue().isJsonObject()) {
                    var st = entry.getValue().getAsJsonObject();
                    totalPlayers += integer(st, "waiting", 0) + integer(st, "playing", 0);
                }
            }
            String caption = RankedLobbyScreen.label(g).getString() + (totalPlayers > 0 ? " " + totalPlayers : "");
            var btn = screen.button(caption, railX, bodyTop + groupStep * i, railW, () -> {
                model.group = g;
                scrollPx = 0;
                screen.refresh();
            });
            GuiCompat.setHeight(btn, groupStep - 2);
            if (active) btn.setMessage(Component.literal(caption).withStyle(st -> st.withColor(0xffffb65c)));
        }

        int innerLeft = listX + 5;
        int innerW = listRight - innerLeft - 5;
        matchHeaderY = listY;
        String groupName = RankedLobbyScreen.label(model.group).getString();
        matchSummaryText = tr("salasasa.ranked.summary", groupName, model.joined.size());

        // Top-right prominent "? 说明", Refresh & Cancel All buttons in match header
        int helpW = Math.max(42, font.width(tr("salasasa.ranked.help_btn")) + 10);
        var helpBtn = screen.button(tr("salasasa.ranked.help_btn"), innerLeft + innerW - helpW, matchHeaderY, helpW,
                () -> RenderCompat.setScreen(client.mc, new MatchDescribeScreen(screen, model.group)));
        GuiCompat.setHeight(helpBtn, 16);
        helpBtn.setMessage(Component.translatable("salasasa.ranked.help_btn").withStyle(st -> st.withColor(0xffffd479)));
        helpBtn.setTooltip(Tooltip.create(Component.translatable("salasasa.ranked.help_tip")));
        int refW = 38;
        int refX = innerLeft + innerW - helpW - refW - 3;
        var refBtn = screen.button(tr("salasasa.social.refresh"), refX, matchHeaderY, refW, model::poll);
        GuiCompat.setHeight(refBtn, 16);
        if (!model.joined.isEmpty()) {
            int canW = 58;
            var cancelBtn = screen.button(RankedLobbyScreen.label("cancel_all").getString(),
                    refX - canW - 3, matchHeaderY, canW, () -> model.change("", false));
            GuiCompat.setHeight(cancelBtn, 16);
            cancelBtn.active = !model.committed && model.pending.isEmpty();
        }

        // 2-column MatchButton cards grid with smooth pixel scrolling
        var available = model.queues.keySet().stream()
                .filter(q -> RankedLobby.groupOf(q).equals(model.group))
                .toList();
        int gridTop = matchHeaderY + 21;
        matchSlotsY = bodyBottom - 23;
        int gridBottom = matchSlotsY - 5;
        int cardH = 34;
        int rowStep = 38;
        int cols = 2;
        int rowCount = (available.size() + cols - 1) / cols;
        viewportTop = gridTop;
        viewportBottom = gridBottom;
        scrollStepPx = 14;
        contentHeight = rowCount == 0 ? 0 : (rowCount * rowStep - (rowStep - cardH));
        int viewH = Math.max(1, viewportBottom - viewportTop);
        int maxScroll = Math.max(0, contentHeight - viewH);
        scrollPx = Math.clamp(scrollPx, 0, maxScroll);
        int barReserve = maxScroll > 0 ? 7 : 0;
        int colGap = 5;
        int cardW = (innerW - barReserve - colGap) / cols;

        for (int row = 0; row < rowCount; row++) {
            int cy = viewportTop + row * rowStep - scrollPx;
            if (cy + cardH <= viewportTop || cy >= viewportBottom) continue;
            for (int col = 0; col < cols; col++) {
                int idx = row * cols + col;
                if (idx >= available.size()) break;
                String key = available.get(idx);
                var stat = model.queues.getAsJsonObject(key);
                boolean enrolled = model.joined.contains(key);
                boolean playable = RankedLobby.playable(key);
                String lockReason = model.lockReason(key, stat);
                boolean eligible = lockReason.isEmpty();
                int cx = innerLeft + col * (cardW + colGap);
                visibleMatches.add(new MatchCard(cx, cy, cardW, cardH, key, stat, enrolled, playable, lockReason));

                // Transparent clipped full-card hit button so clicking the card toggles queue enrollment
                var cardBtn = screen.widget(new ClippedButton(cx, cy, cardW, cardH,
                        RankedLobbyScreen.name(key), b -> model.change(key, !enrolled),
                        listX + 1, viewportTop, listRight - 1, viewportBottom) {
                    @Override protected void drawClipped(GuiGraphics g, int mx, int my, float dt) {
                        if ((isHovered() || isFocused()) && active) {
                            g.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), 0x18ffffff);
                        }
                    }
                });
                cardBtn.active = !model.committed && model.pending.isEmpty()
                        && (enrolled || (eligible && model.joined.size() < 4));
                if (!eligible && !enrolled) {
                    cardBtn.setTooltip(Tooltip.create(Component.translatable("salasasa.ranked.lock_tip", lockReason)));
                }
            }
        }
        if (available.isEmpty()) {
            screen.button(tr("salasasa.ui.loading"), innerLeft, gridTop, innerW, () -> {}).active = false;
        }

        // Bottom MatchQueueSlot pills for currently enrolled queues (up to 4)
        var joinedList = new ArrayList<>(model.joined);
        if (!joinedList.isEmpty()) {
            int slotGap = 4;
            int slotW = Math.min(110, (innerW - slotGap * (joinedList.size() - 1)) / joinedList.size());
            for (int i = 0; i < joinedList.size(); i++) {
                String qKey = joinedList.get(i);
                String pill = RankedLobbyScreen.name(qKey).getString() + " ×";
                var pillBtn = screen.button(pill, innerLeft + i * (slotW + slotGap), matchSlotsY, slotW,
                        () -> model.change(qKey, false));
                GuiCompat.setHeight(pillBtn, 18);
                pillBtn.active = !model.committed && model.pending.isEmpty();
                pillBtn.setMessage(Component.literal(pill).withStyle(st -> st.withColor(0xffffb65c)));
            }
        }
    }

    // -------------------------------------------------------------------------
    // 3. WATCH TAB (Unity SpectatorPrefab 2-band cards with 4 player slots)
    // -------------------------------------------------------------------------
    private void populateWatch(SalasasaClient client, Font font) {
        var library = client.library;
        library.mode = LobbyLibrary.Mode.WATCH;
        int railW = railRight - railX;
        var filters = RuleFilter.values();
        for (int i = 0; i < filters.length; i++) {
            var f = filters[i];
            String caption = tr(f.key);
            boolean active = libraryFilter == f;
            var btn = screen.button(caption, railX, bodyTop + 22 * i, railW, () -> {
                libraryFilter = f;
                library.supported = (f != RuleFilter.UNSUPPORTED);
                scrollPx = 0;
                screen.refresh();
            });
            if (active) btn.setMessage(Component.literal(caption).withStyle(st -> st.withColor(0xffffb65c)));
        }

        List<JsonObject> rows = library.entries.stream()
                .filter(r -> libraryFilter.matches(library.supported(r)))
                .toList();
        int cardH = 40;
        int rowStep = 44;
        viewportTop = listY;
        viewportBottom = listBottom;
        scrollStepPx = 16;
        contentHeight = rows.isEmpty() ? 0 : (rows.size() * rowStep - (rowStep - cardH));
        int viewH = Math.max(1, viewportBottom - viewportTop);
        int maxScroll = Math.max(0, contentHeight - viewH);
        scrollPx = Math.clamp(scrollPx, 0, maxScroll);
        int barReserve = maxScroll > 0 ? 7 : 0;
        int innerLeft = listX + 5;
        int cardW = listRight - innerLeft - 5 - barReserve;

        for (int i = 0; i < rows.size(); i++) {
            int cy = viewportTop + i * rowStep - scrollPx;
            if (cy + cardH <= viewportTop || cy >= viewportBottom) continue;
            var row = rows.get(i);
            boolean supported = library.supported(row);
            visibleWatches.add(new WatchCard(innerLeft, cy, cardW, cardH, row, supported));
            int btnW = 46;
            var watchBtn = screen.widget(new ClippedButton(
                    innerLeft + cardW - btnW - 3, cy + 2, btnW, 16,
                    Component.literal(tr("salasasa.rooms.watch")), b -> library.enter(row),
                    listX + 1, viewportTop, listRight - 1, viewportBottom));
            watchBtn.active = supported && library.id.isEmpty();
        }
        if (rows.isEmpty()) {
            String empty = library.listing ? tr("salasasa.ui.loading") : tr("salasasa.library.empty");
            screen.button(empty, innerLeft, listY, cardW, () -> {}).active = false;
        }

        int footLeft = listX + 5;
        int footW = listRight - footLeft - 5;
        int half = (footW - 4) / 2;
        var refreshBtn = screen.button(LobbyLibrary.label("refresh").getString(), footLeft, footerY, half,
                () -> library.fetch(false));
        refreshBtn.active = !library.listing && library.id.isEmpty();
        var moreBtn = screen.button(LobbyLibrary.label("load_more").getString(), footLeft + half + 4, footerY, footW - half - 4,
                () -> library.fetch(true));
        moreBtn.active = library.more && !library.listing;
    }

    // -------------------------------------------------------------------------
    // 4. FRIENDS TAB (No bottom Refresh / Leave buttons; full-height list)
    // -------------------------------------------------------------------------
    private void populateFriends(SalasasaClient client, Font font) {
        var s = client.tools.social;
        if (!s.lists.containsKey(s.people) && System.nanoTime() >= s.nextPoll) {
            s.fetchFriends();
        }
        int railW = railRight - railX;
        for (var p : SocialPages.People.values()) {
            int count = s.lists.getOrDefault(p, new JsonArray()).size();
            String label = SocialPages.tr(p.name().toLowerCase(Locale.ROOT))
                    + (s.lists.containsKey(p) ? " (" + count + ")" : "");
            boolean active = s.people == p;
            var btn = screen.button(label, railX, bodyTop + 22 * p.ordinal(), railW, () -> {
                scrollPx = 0;
                s.people(p);
                s.fetchFriends();
                screen.refresh();
            });
            if (active) btn.setMessage(Component.literal(label).withStyle(st -> st.withColor(0xffffb65c)));
        }

        int innerLeft = listX + 5;
        int areaW = listRight - innerLeft - 5;
        int curY = listY;
        if (s.people != SocialPages.People.REQUESTS) {
            var uidBox = screen.widget(new EditBox(font, innerLeft, curY, areaW - 68, 18,
                    Component.literal(SocialPages.tr("uid"))));
            uidBox.setHint(Component.literal(SocialPages.tr("uid")));
            uidBox.setMaxLength(12);
            uidBox.setValue(s.input);
            uidBox.setResponder(v -> s.input = v);
            var addBtn = screen.button(SocialPages.tr(s.people == SocialPages.People.FOLLOWING ? "follow" : "add"),
                    innerLeft + areaW - 64, curY, 64, () -> { s.submitUid(); screen.refresh(); });
            addBtn.active = s.busy.isEmpty();
            curY += 22;
        }

        viewportTop = curY;
        viewportBottom = bodyBottom - 5;
        scrollStepPx = 14;
        var rows = s.lists.get(s.people);
        int rowCount = rows == null ? 0 : rows.size();
        contentHeight = rowCount * friendRowHeight;
        int viewH = Math.max(1, viewportBottom - viewportTop);
        int maxScroll = Math.max(0, contentHeight - viewH);
        scrollPx = Math.clamp(scrollPx, 0, maxScroll);
        int barReserve = maxScroll > 0 ? 7 : 0;
        int rowW = areaW - barReserve;

        if (rows == null || rows.isEmpty()) {
            String msg = s.failures.getOrDefault(s.people,
                    rows == null ? SocialPages.tr("loading") : SocialPages.tr("empty_" + s.people.name().toLowerCase(Locale.ROOT)));
            screen.button(msg, innerLeft, viewportTop, rowW, () -> {}).active = false;
        } else {
            for (int i = 0; i < rows.size(); i++) {
                int py = viewportTop + i * friendRowHeight - scrollPx;
                if (py + friendRowHeight <= viewportTop || py >= viewportBottom) continue;
                var row = rows.get(i).getAsJsonObject();
                visiblePeople.add(new FriendRow(py, row));
                int id = integer(row, "user_id", 0);
                boolean waiting = s.busy.isEmpty();
                boolean req = s.people == SocialPages.People.REQUESTS;
                int count = req ? 3 : s.people == SocialPages.People.FRIENDS ? 4 : 3;
                int bw = Math.min(68, (rowW - 4) / count);
                int bx = innerLeft + 2;
                var detail = screen.widget(new ClippedButton(bx, py + 15, bw - 2, 18,
                        Component.literal(SocialPages.tr("details")), b -> s.t.openProfile(id),
                        listX + 1, viewportTop, listRight - 1, viewportBottom));
                detail.active = id > 10;
                if (req) {
                    var acc = screen.widget(new ClippedButton(bx + bw, py + 15, bw - 2, 18,
                            Component.literal(SocialPages.tr("accept")), b -> s.mutate("respond_friend_request", id, true),
                            listX + 1, viewportTop, listRight - 1, viewportBottom));
                    acc.active = waiting;
                    var dec = screen.widget(new ClippedButton(bx + 2 * bw, py + 15, bw - 2, 18,
                            Component.literal(SocialPages.tr("decline")), b -> s.mutate("respond_friend_request", id, false),
                            listX + 1, viewportTop, listRight - 1, viewportBottom));
                    dec.active = waiting;
                } else {
                    boolean playing = "in_game".equals(str(row, "state", ""));
                    var delayed = screen.widget(new ClippedButton(bx + bw, py + 15, bw - 2, 18,
                            Component.literal(SocialPages.tr("delayed")), b -> s.delayed(row),
                            listX + 1, viewportTop, listRight - 1, viewportBottom));
                    delayed.active = playing && !str(row, "gamestate_id", "").isEmpty() && s.canWatch();
                    if (s.people == SocialPages.People.FRIENDS) {
                        var rt = screen.widget(new ClippedButton(bx + 2 * bw, py + 15, bw - 2, 18,
                                Component.literal(SocialPages.tr("realtime")), b -> s.realtime(id),
                                listX + 1, viewportTop, listRight - 1, viewportBottom));
                        rt.active = playing && s.t.outgoing.isEmpty() && s.canWatch();
                    }
                    var rem = screen.widget(new ClippedButton(bx + (count - 1) * bw, py + 15, bw - 2, 18,
                            Component.literal(SocialPages.tr(s.people == SocialPages.People.FRIENDS ? "remove" : "unfollow")),
                            b -> s.mutate(s.people == SocialPages.People.FOLLOWING ? "remove_following" : "delete_friend", id, false),
                            listX + 1, viewportTop, listRight - 1, viewportBottom));
                    rem.active = waiting;
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // 5. RECORDS TAB
    // -------------------------------------------------------------------------
    private void populateRecords(SalasasaClient client, Font font) {
        var library = client.library;
        library.mode = LobbyLibrary.Mode.RECORD;
        int railW = railRight - railX;
        var filters = RuleFilter.values();
        for (int i = 0; i < filters.length; i++) {
            var f = filters[i];
            String caption = tr(f.key);
            boolean active = libraryFilter == f;
            var btn = screen.button(caption, railX, bodyTop + 22 * i, railW, () -> {
                libraryFilter = f;
                library.supported = (f != RuleFilter.UNSUPPORTED);
                scrollPx = 0;
                screen.refresh();
            });
            if (active) btn.setMessage(Component.literal(caption).withStyle(st -> st.withColor(0xffffb65c)));
        }

        int usableBottom = listBottom - 23;
        List<JsonObject> rows = library.entries.stream()
                .filter(r -> libraryFilter.matches(library.supported(r)))
                .toList();
        int rowStep = 21;
        viewportTop = listY;
        viewportBottom = usableBottom;
        scrollStepPx = 14;
        contentHeight = rows.isEmpty() ? 0 : (rows.size() * rowStep - 2);
        int viewH = Math.max(1, viewportBottom - viewportTop);
        int maxScroll = Math.max(0, contentHeight - viewH);
        scrollPx = Math.clamp(scrollPx, 0, maxScroll);
        int barReserve = maxScroll > 0 ? 7 : 0;
        int innerLeft = listX + 5;
        int rowWidth = listRight - innerLeft - 5 - barReserve;

        for (int i = 0; i < rows.size(); i++) {
            int ry = viewportTop + i * rowStep - scrollPx;
            if (ry + 19 <= viewportTop || ry >= viewportBottom) continue;
            var row = rows.get(i);
            String desc = describeRecordRow(row);
            var b = screen.widget(new ClippedButton(innerLeft, ry, rowWidth, 19, Component.literal(desc),
                    ignored -> library.enter(row), listX + 1, viewportTop, listRight - 1, viewportBottom) {
                @Override protected void drawClipped(GuiGraphics g, int mx, int my, float dt) {
                    //? if >=1.20.2 {
        GuiCompat.blitSprite(g, SalasasaScreen.BUTTON_SPRITES.get(this.active, (this.isHovered() || this.isFocused())), getX(), getY(), getWidth(), getHeight());
        //?}
                    g.drawString(font, font.plainSubstrByWidth(getMessage().getString(), getWidth() - 10),
                            getX() + 5, getY() + (getHeight() - font.lineHeight) / 2 + 1,
                            active ? 0xfff3f0e8 : 0xffaeb4b7, false);
                }
            });
            b.active = library.supported(row) && library.id.isEmpty();
            b.setTooltip(Tooltip.create(Component.literal(desc)));
        }
        if (rows.isEmpty()) {
            String empty = library.listing ? tr("salasasa.ui.loading") : tr("salasasa.library.empty");
            screen.button(empty, innerLeft, listY, rowWidth, () -> {}).active = false;
        }

        var idBox = screen.widget(new EditBox(font, innerLeft, usableBottom + 2, listRight - innerLeft - 69, 18,
                LobbyLibrary.label("id")));
        idBox.setHint(LobbyLibrary.label("id"));
        idBox.setMaxLength(100);
        idBox.setValue(recordLookup);
        idBox.setResponder(v -> recordLookup = v);
        var openBtn = screen.button(LobbyLibrary.label("open").getString(), listRight - 65, usableBottom + 2, 60,
                () -> library.enter(recordLookup.trim()));
        openBtn.active = library.id.isEmpty();

        int footLeft = listX + 5;
        int footW = listRight - footLeft - 5;
        int half = (footW - 4) / 2;
        var refreshBtn = screen.button(LobbyLibrary.label("refresh").getString(), footLeft, footerY, half,
                () -> library.fetch(false));
        refreshBtn.active = !library.listing && library.id.isEmpty();
        var moreBtn = screen.button(LobbyLibrary.label("load_more").getString(), footLeft + half + 4, footerY, footW - half - 4,
                () -> library.fetch(true));
        moreBtn.active = library.more && !library.listing;
    }

    private static String describeRecordRow(JsonObject row) {
        String rule = SalasasaScreen.ruleName(LobbyLibrary.rules(row));
        String name = str(row, "created_at", "");
        var players = row.getAsJsonArray("players");
        if (players != null && !players.isEmpty()) {
            name += " · " + String.join(" / ", players.asList().stream()
                    .map(p -> str(p.getAsJsonObject(), "username", ""))
                    .filter(s -> !s.isBlank()).limit(4).toList());
        }
        return rule + "   " + name;
    }

    static int roomPlayerCount(JsonObject room) {
        if (room.has("player_list") && room.get("player_list").isJsonArray()) {
            int n = 0;
            for (JsonElement el : room.getAsJsonArray("player_list")) {
                if (el.isJsonPrimitive() && el.getAsInt() >= 0) n++;
            }
            return n;
        }
        return integer(room, "player_count", 0);
    }

    private static String roomSeatName(JsonObject room, int seat) {
        if (room.has("seat_names") && room.get("seat_names").isJsonArray()) {
            var arr = room.getAsJsonArray("seat_names");
            if (seat < arr.size() && !arr.get(seat).isJsonNull()) {
                String n = arr.get(seat).getAsString();
                if (!n.isBlank()) return n;
            }
        }
        if (room.has("player_list") && room.get("player_list").isJsonArray()) {
            var plist = room.getAsJsonArray("player_list");
            if (seat < plist.size()) {
                int uid = plist.get(seat).getAsInt();
                if (uid >= 0) {
                    if (room.has("player_settings") && room.get("player_settings").isJsonObject()) {
                        var ps = room.getAsJsonObject("player_settings");
                        if (ps.has(Integer.toString(uid)) && ps.get(Integer.toString(uid)).isJsonObject()) {
                            String un = str(ps.getAsJsonObject(Integer.toString(uid)), "username", "");
                            if (!un.isBlank()) return un;
                        }
                    }
                    if (uid <= 10) return tr("salasasa.rooms.bot");
                    return tr("salasasa.rooms.player_uid", uid);
                }
            }
        }
        return "";
    }

    private static String roomSeatStatus(JsonObject room, int seat) {
        if (room.has("player_list") && room.get("player_list").isJsonArray()) {
            var plist = room.getAsJsonArray("player_list");
            if (seat >= plist.size() || plist.get(seat).getAsInt() < 0) return tr("salasasa.ui.empty_seat");
            int uid = plist.get(seat).getAsInt();
            int host = integer(room, "host_user_id", -1);
            if (uid == host) return tr("salasasa.rooms.host");
            if (room.has("ready_list") && room.get("ready_list").isJsonArray()) {
                for (JsonElement el : room.getAsJsonArray("ready_list")) {
                    if (el.isJsonPrimitive() && el.getAsInt() == uid) return tr("salasasa.rooms.ready");
                }
            }
            return tr("salasasa.rooms.not_ready");
        }
        return tr("salasasa.ui.empty_seat");
    }

    private static int tierAccentColor(String key) {
        if (key.contains("mcrpl")) return 0xffff6b6b;
        if (key.contains("advanced") || key.contains("high")) return 0xffffb65c;
        if (key.contains("intermediate") || key.contains("mid")) return 0xff6fc8e8;
        return 0xff76d6a4;
    }

    // -------------------------------------------------------------------------
    // RENDERING (Classic Blue-Slate 2-layer container + Unity-style prefabs)
    // -------------------------------------------------------------------------
    void render(GuiGraphics g, Font font) {
        // Active header tab gold underline
        if (activeTabW > 0) {
            g.fill(activeTabX, headerY + 19, activeTabX + activeTabW, headerY + 21, 0xffffa63a);
        }
        // Classic blue-slate Layer 2 container (holds list + bottom controls)
        g.fill(listX, bodyTop, listRight, bodyBottom, 0xff1c2f3a);
        g.fill(listX, bodyTop, listRight, bodyTop + 1, 0xff3b5867);
        g.fill(listX, bodyBottom - 1, listRight, bodyBottom, 0xff3b5867);
        g.fill(listX, bodyTop, listX + 1, bodyBottom, 0xff3b5867);
        g.fill(listRight - 1, bodyTop, listRight, bodyBottom, 0xff3b5867);

        // 1. Render Unity-style RoomItem cards (clipped to viewport so partial bottom card peeks cleanly)
        if (!visibleRooms.isEmpty()) {
            g.enableScissor(listX + 1, viewportTop, listRight - 1, viewportBottom);
            for (var card : visibleRooms) {
                var r = card.room;
                int x = card.x, y = card.y, w = card.w, h = card.h;
                int upperH = 20;
                g.fill(x, y, x + w, y + upperH, 0xff273f4d);
                g.fill(x, y + upperH, x + w, y + h, 0xff162630);
                g.fill(x, y, x + w, y + 1, 0xff3f5e6e);
                g.fill(x, y + h - 1, x + w, y + h, 0xff2b4352);

                String title = str(r, "room_name", str(r, "room_id", tr("salasasa.rooms.unnamed")));
                String rule = SalasasaScreen.ruleName(r);
                int count = roomPlayerCount(r);
                int cap = Math.max(1, integer(r, "max_player", 4));
                boolean running = flag(r, "is_game_running");
                boolean locked = flag(r, "has_password");
                String status = (running ? tr("salasasa.rooms.in_game") : count >= cap ? tr("salasasa.rooms.full") : tr("salasasa.rooms.waiting"))
                        + " · " + count + "/" + cap + " · " + (locked ? tr("salasasa.rooms.locked") : tr("salasasa.rooms.public"));

                int statusW = font.width(status);
                int statusRight = x + w - 58;
                int titleAvail = Math.max(40, statusRight - x - 12 - statusW);
                String headLeft = title + "  " + rule;
                g.drawString(font, font.plainSubstrByWidth(headLeft, titleAvail), x + 5, y + 6, 0xfff3f0e8, false);
                g.drawString(font, status, statusRight - statusW, y + 6, running ? 0xffffc468 : 0xff9bdccc, false);

                // Lower band: 4 seat cells (东 / 南 / 西 / 北)
                int cellW = w / 4;
                for (int s = 0; s < 4; s++) {
                    int sx = x + s * cellW;
                    if (s > 0) g.fill(sx, y + upperH + 2, sx + 1, y + h - 2, 0x44567280);
                    String seatName = roomSeatName(r, s);
                    String seatState = roomSeatStatus(r, s);
                    if (seatName.isEmpty()) {
                        g.drawString(font, tr("salasasa.ui.empty_seat"), sx + 5, y + upperH + 6, 0xff6e848e, false);
                    } else {
                        int stW = font.width(seatState);
                        g.drawString(font, font.plainSubstrByWidth(seatName, Math.max(16, cellW - stW - 10)),
                                sx + 5, y + upperH + 6, 0xffe4ede9, false);
                        int stColor = tr("salasasa.rooms.host").equals(seatState) ? 0xffffc468 : tr("salasasa.rooms.ready").equals(seatState) ? 0xff8bd5dd : 0xff9fb0b5;
                        g.drawString(font, seatState, sx + cellW - stW - 4, y + upperH + 6, stColor, false);
                    }
                }
            }
            g.disableScissor();
        }

        // 2. Render Unity-style MatchLobbyView header (with live timer) + 2-column MatchButton cards
        if (screen.c.lobbyTab == LobbyTab.MATCH) {
            var model = screen.c.ranked;
            String timer = model.elapsedText();
            String headerLine = matchSummaryText + (timer.isEmpty() ? "" : tr("salasasa.ranked.matching_time", timer));
            g.drawString(font, headerLine, listX + 6, matchHeaderY + 4, 0xffffd479, false);
            if (!visibleMatches.isEmpty()) {
                g.enableScissor(listX + 1, viewportTop, listRight - 1, viewportBottom);
                for (var card : visibleMatches) {
                    int x = card.x, y = card.y, w = card.w, h = card.h;
                    boolean unlocked = card.playable && card.lockReason.isEmpty();
                    int bg = !unlocked ? 0xff18262f : card.enrolled ? 0xff284658 : 0xff213643;
                    int border = !unlocked ? 0xff2b3e4a : card.enrolled ? 0xffffb65c : 0xff3b5867;
                    g.fill(x, y, x + w, y + h, bg);
                    g.fill(x, y, x + w, y + 1, border);
                    g.fill(x, y + h - 1, x + w, y + h, border);
                    g.fill(x, y, x + 3, y + h, unlocked ? tierAccentColor(card.key) : 0xff4a5c66);
                    g.fill(x + w - 1, y, x + w, y + h, border);

                    String name = RankedLobbyScreen.name(card.key).getString();
                    String badge = card.enrolled ? tr("salasasa.ranked.joined") : unlocked ? tr("salasasa.ranked.join") : card.lockReason;
                    int bw = font.width(badge);
                    int titleColor = !unlocked ? 0xff7b8f99 : card.enrolled ? 0xffffd479 : 0xfff3f0e8;
                    g.drawString(font, font.plainSubstrByWidth(name, Math.max(24, w - bw - 14)),
                            x + 7, y + 6, titleColor, false);
                    g.drawString(font, badge, x + w - bw - 5, y + 6,
                            card.enrolled ? 0xffffb65c : unlocked ? 0xff8bd5dd : 0xffd08878, false);

                    int waiting = integer(card.stat, "waiting", 0);
                    int playing = integer(card.stat, "playing", 0);
                    String counts = !card.playable
                            ? tr("salasasa.ranked.unsupported")
                            : !unlocked
                                ? tr("salasasa.ranked.waiting_lock", waiting, card.lockReason)
                                : tr("salasasa.ranked.waiting_playing", waiting, playing);
                    g.drawString(font, counts, x + 7, y + 20, unlocked ? 0xffa7bfc9 : 0xff6a7d87, false);
                }
                g.disableScissor();
            }
            if (model.joined.isEmpty()) {
                String hint = model.status != null && !model.status.getString().isBlank()
                        ? model.status.getString()
                        : tr("salasasa.ranked.footer_hint");
                g.drawString(font, hint, listX + 6, matchSlotsY + 5, 0xff8ea7b2, false);
            }
        }

        // 3. Render Unity-style SpectatorPrefab cards
        if (!visibleWatches.isEmpty()) {
            g.enableScissor(listX + 1, viewportTop, listRight - 1, viewportBottom);
            for (var card : visibleWatches) {
                var r = card.row;
                int x = card.x, y = card.y, w = card.w, h = card.h;
                int upperH = 20;
                boolean ranked = "match".equals(str(r, "room_type", "")) || "ranked".equals(str(r, "room_type", ""));
                g.fill(x, y, x + w, y + upperH, 0xff273f4d);
                g.fill(x, y + upperH, x + w, y + h, 0xff162630);
                g.fill(x, y, x + w, y + 1, 0xff3f5e6e);
                g.fill(x, y + h - 1, x + w, y + h, 0xff2b4352);
                if (ranked) g.fill(x, y, x + 3, y + h, 0xffffb65c);

                String rule = SalasasaScreen.ruleName(LobbyLibrary.rules(r));
                String gid = str(r, "gamestate_id", "");
                String progress = str(r, "round_progress", "");
                String headerLeft = rule + (progress.isEmpty() ? "" : " · " + progress);
                g.drawString(font, font.plainSubstrByWidth(headerLeft, Math.max(40, w - 130)),
                        x + 6, y + 6, 0xffffd479, false);
                if (!gid.isEmpty()) {
                    String idLabel = "ID " + gid.substring(0, Math.min(8, gid.length()));
                    int idW = font.width(idLabel);
                    g.drawString(font, idLabel, x + w - 54 - idW, y + 6, 0xff9fb0b5, false);
                }

                // Lower band: 4 player names side by side
                int cellW = w / 4;
                for (int p = 0; p < 4; p++) {
                    int px = x + p * cellW;
                    if (p > 0) g.fill(px, y + upperH + 2, px + 1, y + h - 2, 0x44567280);
                    String pname = str(r, "player" + (p + 1) + "_name", "");
                    if (pname.isEmpty()) pname = "—";
                    g.drawString(font, font.plainSubstrByWidth(pname, cellW - 8),
                            px + 5, y + upperH + 6, 0xffe4ede9, false);
                }
            }
            g.disableScissor();
        }

        // 4. Friend row headers when on FRIENDS tab
        if (screen.c.lobbyTab == LobbyTab.FRIENDS && !visiblePeople.isEmpty()) {
            int rowW = listRight - listX - 14;
            g.enableScissor(listX + 1, viewportTop, listRight - 1, viewportBottom);
            for (var item : visiblePeople) {
                var r = item.row;
                int py = item.y;
                g.fill(listX + 5, py, listRight - 5, py + friendRowHeight - 2, 0x20ffffff);
                String state = str(r, "state", "");
                String status = Set.of("offline", "online", "in_game", "in_room").contains(state)
                        ? SocialPages.tr(state) : state;
                int sw = status.isEmpty() ? 0 : font.width(status) + 6;
                String title = str(r, "username", "") + " · UID " + integer(r, "user_id", 0);
                g.drawString(font, font.plainSubstrByWidth(title, Math.max(20, rowW - sw)),
                        listX + 8, py + 3, 0xfff3eee4, false);
                if (!status.isEmpty()) {
                    int col = "in_game".equals(state) ? 0xff8bd5dd : "online".equals(state) ? 0xff9fdb8b : 0xff9fb0b5;
                    g.drawString(font, status, listRight - 8 - font.width(status), py + 3, col, false);
                }
            }
            g.disableScissor();
        }

        // Smooth pixel scrollbar for right list
        int viewH = Math.max(1, viewportBottom - viewportTop);
        int maxScroll = Math.max(0, contentHeight - viewH);
        if (maxScroll > 0) {
            int trackTop = viewportTop + 1;
            int trackBottom = viewportBottom - 1;
            int trackH = Math.max(10, trackBottom - trackTop);
            int thumbH = Math.max(12, trackH * viewH / Math.max(viewH, contentHeight));
            int thumbY = trackTop + (trackH - thumbH) * scrollPx / maxScroll;
            g.fill(listRight - 6, trackTop, listRight - 3, trackBottom, 0xff263b47);
            g.fill(listRight - 6, thumbY, listRight - 3, thumbY + thumbH, 0xff8bd5dd);
        }
    }

    boolean scroll(double x, double y, double dy) {
        int viewH = Math.max(1, viewportBottom - viewportTop);
        int maxScroll = Math.max(0, contentHeight - viewH);
        if (dy == 0 || maxScroll <= 0 || x < listX || x >= listRight || y < viewportTop || y >= viewportBottom) return false;
        int next = Math.clamp(scrollPx + (dy < 0 ? scrollStepPx : -scrollStepPx), 0, maxScroll);
        if (next != scrollPx) {
            scrollPx = next;
            screen.refresh();
            return true;
        }
        return false;
    }
}
