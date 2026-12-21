package cn.satori.mahjong.client;

import static cn.satori.mahjong.client.SalasasaClient.*;
import static cn.satori.mahjong.client.TableTools.integer;

import cn.salasasa.platform.PlatformText;
import cn.salasasa.platform.SalasasaProtocol;

import com.google.gson.*;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class SocialPages {
    enum Page {
        FRIENDS,
        PROFILE
    }

    enum People {
        FRIENDS,
        FOLLOWING,
        REQUESTS
    }

    enum Details {
        STATS,
        FANS,
        RECENT,
        RULES
    }

    record Rule(
            String key,
            String family,
            String subRule,
            int players,
            boolean fans,
            List<String> customModes,
            List<String> rankedModes,
            String winUnit,
            String lossUnit) {
        boolean ranked() {
            return !rankedModes.isEmpty();
        }

        String label() {
            String prefix = "salasasa.social.rule." + key;
            return GuiCompat.hasTranslation(prefix) ? I18n.get(prefix) : PlatformText.ruleFamily(family);
        }
    }

    static final List<Rule> RULES = loadRules();

    private static List<Rule> loadRules() {
        try (var in =
                        Objects.requireNonNull(
                                SocialPages.class.getResourceAsStream(
                                        "/assets/satori_mahjong/profile_rules.json"));
                var reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            var rules = new ArrayList<Rule>();
            for (var item : JsonParser.parseReader(reader).getAsJsonArray()) {
                var r = item.getAsJsonObject();
                rules.add(
                        new Rule(
                                str(r, "key", ""),
                                str(r, "rule", ""),
                                str(r, "sub_rule", ""),
                                integer(r, "player_count", 4),
                                flag(r, "fan_stats"),
                                array(r, "custom_modes").asList().stream()
                                        .map(JsonElement::getAsString)
                                        .toList(),
                                array(r, "ranked_modes").asList().stream()
                                        .map(JsonElement::getAsString)
                                        .toList(),
                                str(r, "win_stat_unit", "none"),
                                str(r, "deal_in_stat_unit", "none")));
            }
            return List.copyOf(rules);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    final TableTools t;
    final SalasasaClient c;
    final Map<People, JsonArray> lists = new EnumMap<>(People.class);
    final Map<People, Integer> caps = new EnumMap<>(People.class);
    final Map<People, String> failures = new EnumMap<>(People.class);
    final Map<Integer, String> titles = new HashMap<>();
    final Set<Integer> requested = new HashSet<>();
    Page page;
    People people = People.FRIENDS;
    Details details = Details.STATS;
    Rule rule = cn.satori.mahjong.Java17Compat.first(RULES);
    boolean ranked = true;
    Screen previous;
    boolean fromFriends;
    JsonObject stats, recent;
    String statsId = "", recentId = "", statsError = "", recentError = "", notice = "", busy = "";
    String input = "";
    int selectedMode, offset, friendOffset;
    long nextPoll, busyUntil;

    SocialPages(TableTools t) {
        this.t = t;
        c = t.c;
    }

    static JsonArray array(JsonObject o, String k) {
        return o != null && o.has(k) && o.get(k).isJsonArray()
                ? o.getAsJsonArray(k)
                : new JsonArray();
    }

    static JsonObject object(JsonObject o, String k) {
        return o != null && o.has(k) && o.get(k).isJsonObject()
                ? o.getAsJsonObject(k)
                : new JsonObject();
    }

    static String tr(String key, Object... args) {
        return PlatformText.tr("salasasa.social." + key, args);
    }

    void clear() {
        page = null;
        previous = null;
        fromFriends = false;
        clearLists();
        titles.clear();
        requested.clear();
        busy = "";
        notice = "";
        input = "";
        stats = recent = null;
        statsId = recentId = "";
    }

    private void clearLists() {
        lists.clear();
        caps.clear();
        failures.clear();
    }

    void openFriends() {
        if (c.userId <= 10) {
            c.message = tr("login");
            c.update();
            return;
        }
        previous = RenderCompat.getScreen(c.mc);
        fromFriends = false;
        page = Page.FRIENDS;
        people = People.FRIENDS;
        offset = 0;
        input = "";
        notice = "";
        screen();
        fetchFriends();
    }

    void openProfile() {
        fromFriends = RenderCompat.getScreen(c.mc) instanceof SocialScreen && page == Page.FRIENDS;
        if (fromFriends) friendOffset = offset;
        else previous = RenderCompat.getScreen(c.mc);
        page = Page.PROFILE;
        details = Details.STATS;
        offset = 0;
        ranked = true;
        rule = cn.satori.mahjong.Java17Compat.first(RULES);
        stats = null;
        recent = null;
        statsError = recentError = notice = "";
        selectedMode = 0;
        screen();
        requestDetails();
    }

    private void requestDetails() {
        recent = null;
        recentError = "";
        recentId = UUID.randomUUID().toString();
        var req = TableTools.message("data/get_player_recent_records");
        req.addProperty("userid", t.profileUid);
        req.addProperty("request_id", recentId);
        c.send(req);
        fetchStats();
        c.send(SalasasaProtocol.friends());
        if (titles.isEmpty()) c.send(TableTools.message("title/catalog"));
    }

    void retry() {
        if (page == Page.FRIENDS) {
            fetchFriends();
            return;
        }
        t.requestProfile();
        requestDetails();
    }

    void fetchStats() {
        stats = null;
        statsError = "";
        statsId = UUID.randomUUID().toString();
        var req = TableTools.message(ranked ? "data/get_ranked_stats" : "data/get_rule_stats");
        req.addProperty("userid", t.profileUid);
        req.addProperty("rule", rule.key());
        req.addProperty("data_request_id", statsId);
        if (!ranked) {
            req.addProperty("source_rule", rule.family());
            req.addProperty("sub_rule", rule.subRule());
            req.addProperty("player_count", rule.players());
            req.addProperty("room_type", "custom");
        }
        c.send(req);
        refresh();
    }

    void fetchFriends() {
        if (c.userId <= 10) return;
        nextPoll = System.nanoTime() + 10_000_000_000L;
        for (String path : List.of("list_friends", "list_following", "list_friend_requests"))
            c.send(TableTools.message("friend/" + path));
    }

    void tick() {
        boolean inFriendsLobby =
                RenderCompat.getScreen(c.mc) instanceof SalasasaScreen
                        && c.page == SalasasaClient.Page.ROOMS
                        && c.lobbyTab == SalasasaClient.LobbyTab.FRIENDS;
        if (!(RenderCompat.getScreen(c.mc) instanceof SocialScreen) && !inFriendsLobby) return;
        long now = System.nanoTime();
        if ((page == Page.FRIENDS || inFriendsLobby) && now >= nextPoll) fetchFriends();
        if (!busy.isEmpty() && now >= busyUntil) {
            busy = "";
            notice = tr("timeout");
            fetchFriends();
            refresh();
        }
    }

    void people(People next) {
        people = next;
        offset = 0;
        notice = "";
        refresh();
    }

    void mode(boolean next) {
        ranked = next;
        if (ranked && !rule.ranked()) rule = cn.satori.mahjong.Java17Compat.first(RULES);
        rule(rule);
    }

    void rule(Rule next) {
        rule = next;
        details = Details.STATS;
        selectedMode = 0;
        offset = 0;
        fetchStats();
    }

    void detail(Details target) {
        details = target;
        offset = 0;
        refresh();
    }

    void screen() {
        RenderCompat.setScreen(c.mc, new SocialScreen(this));
    }

    void refresh() {
        if (RenderCompat.getScreen(c.mc) instanceof SocialScreen s) s.refresh();
        else if (RenderCompat.getScreen(c.mc) instanceof SalasasaScreen s && c.page == SalasasaClient.Page.ROOMS) s.refresh();
    }

    void back() {
        if (page == Page.PROFILE && details == Details.RULES) {
            detail(Details.STATS);
            return;
        }
        if (page == Page.PROFILE && fromFriends) {
            page = Page.FRIENDS;
            fromFriends = false;
            offset = friendOffset;
            notice = "";
            screen();
            return;
        }
        page = null;
        if (previous instanceof TableToolsScreen) RenderCompat.setScreen(c.mc, previous);
        else c.show(c.page);
        previous = null;
    }

    boolean related(int uid) {
        for (var f : lists.getOrDefault(People.FRIENDS, new JsonArray()))
            if (integer(f.getAsJsonObject(), "user_id", 0) == uid) return true;
        return false;
    }

    int submittedUid;

    void mutate(String path, int uid, boolean accept) {
        if (!busy.isEmpty()) return;
        if (uid <= 10 || uid == c.userId) {
            notice = tr("invalid_uid");
            refresh();
            return;
        }
        var j = TableTools.message("friend/" + path);
        j.addProperty(
                switch (path) {
                    case "request_friend" -> "target_user_id";
                    case "respond_friend_request" -> "from_user_id";
                    default -> "friend_user_id";
                },
                uid);
        if (path.equals("respond_friend_request")) j.addProperty("accept", accept);
        busy = path;
        submittedUid = uid;
        busyUntil = System.nanoTime() + 8_000_000_000L;
        notice = tr("sending");
        c.send(j);
        refresh();
    }

    void submitUid() {
        try {
            mutate(
                    people == People.FOLLOWING ? "add_following" : "request_friend",
                    Integer.parseInt(input.trim()),
                    false);
        } catch (NumberFormatException e) {
            notice = tr("invalid_uid");
            refresh();
        }
    }

    void delayed(JsonObject row) {
        var id = str(row, "gamestate_id", "");
        if (id.isEmpty() || !canWatch()) return;
        c.library.open(LobbyLibrary.Mode.WATCH);
        c.library.enter(id);
    }

    void realtime(int uid) {
        if (!canWatch() || !t.outgoing.isEmpty()) return;
        c.send(SalasasaProtocol.spectate(uid));
    }

    boolean canWatch() {
        return !c.board.active
                && !c.spectator
                && c.ranked.joined.isEmpty()
                && c.ranked.pending.isEmpty()
                && !c.ranked.committed;
    }

    boolean receive(String type, JsonObject j) {
        if (j.has("title_catalog") && j.get("title_catalog").isJsonArray()) {
            titles.clear();
            for (var item : array(j, "title_catalog")) {
                var title = item.getAsJsonObject();
                titles.put(integer(title, "title_id", 0), str(title, "name", ""));
            }
            for (var raw : array(j, "title_changes")) {
                var change = raw.getAsJsonObject();
                if (integer(change, "user_id", 0) == t.profileUid && t.profile.has("user_settings"))
                    t.profile
                            .getAsJsonObject("user_settings")
                            .add("title_id", change.get("title_id"));
            }
            refresh();
            if (type.equals("title/catalog")) return true;
        }
        if (type.equals("data/get_player_recent_records")) {
            var body = object(j, "player_recent_records");
            if (recentId.equals(str(body, "request_id", ""))
                    && integer(body, "user_id", 0) == t.profileUid) {
                recent = object(body, "rules");
                recentError = flag(j, "success") ? "" : error(j);
                refresh();
            }
            return true;
        }
        if (Set.of("data/get_rule_stats", "data/get_ranked_stats").contains(type)) {
            if (!statsId.isEmpty() && statsId.equals(str(j, "data_request_id", ""))) {
                stats = object(j, "rule_stats");
                statsError = flag(j, "success") ? "" : error(j);
                refresh();
            }
            return true;
        }
        if (!type.startsWith("friend/")) return false;
        String path = type.substring(7);
        if (!Set.of(
                        "list_friends",
                        "list_following",
                        "list_friend_requests",
                        "add_following",
                        "remove_following",
                        "request_friend",
                        "delete_friend",
                        "respond_friend_request")
                .contains(path)) {
            if (path.startsWith("realtime_")
                    && RenderCompat.getScreen(c.mc) instanceof SocialScreen
                    && j.has("message"))
                notice = PlatformText.notice(str(j, "message", "")).getString();
            return false;
        }
        boolean ok = flag(j, "success");
        People affected =
                switch (path) {
                    case "list_friend_requests" -> People.REQUESTS;
                    case "list_following", "add_following", "remove_following" -> People.FOLLOWING;
                    default -> People.FRIENDS;
                };
        if (j.has("friend_list")) {
            var list = array(j, "friend_list");
            lists.put(affected, list);
            if (affected == People.FRIENDS) t.friends = list;
            if (j.has("friend_max")) caps.put(affected, integer(j, "friend_max", 0));
        }
        if (j.has("friend_request_list"))
            lists.put(People.REQUESTS, array(j, "friend_request_list"));
        if (path.startsWith("list_")) {
            if (ok) failures.remove(affected);
            else failures.put(affected, error(j));
        } else {
            if (busy.equals(path)) {
                busy = "";
                notice =
                        PlatformText.notice(str(j, "message", ok ? tr("done") : tr("failed")))
                                .getString();
                if (ok && path.equals("request_friend")) requested.add(submittedUid);
                if (ok && path.equals("delete_friend")) requested.remove(submittedUid);
                if (ok) input = "";
            }
            if (ok) fetchFriends();
        }
        refresh();
        return true;
    }

    private static String error(JsonObject j) {
        return PlatformText.notice(str(j, "message", tr("failed"))).getString();
    }
}
