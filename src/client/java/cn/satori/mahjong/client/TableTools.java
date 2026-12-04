package cn.satori.mahjong.client;

import static cn.salasasa.platform.PlatformText.tr;

import static cn.satori.mahjong.client.SalasasaClient.*;

import cn.salasasa.platform.*;

import com.google.gson.*;

import net.minecraft.network.chat.Component;

import java.util.*;

/**
 * Platform overlays share the existing connection and never send account credentials to the table.
 */
final class TableTools {
    enum Tab {
        MENU,
        ROOM,
        SEAT,
        REQUESTS,
        SCORES,
        VOTE
    }

    final SalasasaClient c;
    final SocialPages social;
    final MatchLedger ledger = new MatchLedger();
    final Map<String, String> requests = new LinkedHashMap<>();
    JsonArray friends = new JsonArray(), viewers = new JsonArray();
    JsonObject vote = new JsonObject(), profile = new JsonObject();
    String outgoing = "", profileRequest = "", gameId = "", profileStatus = "";
    int profileUid, seat;
    long voteEnds;
    boolean sharing, sharePending;
    long shareDeadline;

    TableTools(SalasasaClient c) {
        this.c = c;
        social = new SocialPages(this);
    }

    void open() {
        show(Tab.MENU);
    }

    void show(Tab tab) {
        c.mc.setScreen(new TableToolsScreen(this, tab));
    }

    boolean mayVote() {
        return c.board.active && !c.spectator && ledger.custom() && !c.board.finished();
    }

    boolean isVoteActive() {
        String phase = str(vote, "phase", "idle");
        return !phase.isEmpty() && !"idle".equals(phase);
    }

    int voteRemainingSeconds() {
        if (voteEnds <= 0) return 0;
        return (int) Math.max(0, (voteEnds - System.nanoTime() + 999_999_999L) / 1_000_000_000L);
    }

    void openGameTab(Tab tab) {
        if (!c.board.active || tab == Tab.VOTE && !mayVote()) return;
        var screen = new TableToolsScreen(this, tab);
        screen.returnToGame = true;
        c.mc.setScreen(screen);
    }

    boolean visible() {
        return c.mc.screen instanceof TableToolsScreen || c.mc.screen instanceof SocialScreen;
    }

    void refresh() {
        if (c.mc.screen instanceof TableToolsScreen screen) screen.refresh();
        if (c.mc.screen instanceof SocialScreen screen) screen.refresh();
        if (c.mc.screen instanceof SalasasaScreen screen && (c.page == Page.ROOMS || c.page == Page.GAME)) screen.refresh();
    }

    void clearSession() {
        if (sharing || sharePending) localStream(false);
        sharing = sharePending = false;
        requests.clear();
        social.clear();
        friends = new JsonArray();
        viewers = new JsonArray();
        profileRequest = "";
        profile = new JsonObject();
        outgoing = "";
    }

    void clearGame() {
        if (sharing || sharePending) setSharing(false);
        ledger.clear();
        gameId = "";
        vote = new JsonObject();
    }

    void setSharing(boolean enabled) {
        if (c.online || c.spectator || c.userId == 0 || gameId.isEmpty()) return;
        if (!enabled) {
            localStream(false);
            sharing = false;
        }
        var j = message("friend/minecraft_relay");
        j.addProperty("op", enabled ? "open" : "close");
        j.addProperty("source", gameId);
        sharePending = enabled;
        shareDeadline = System.nanoTime() + 8_000_000_000L;
        c.send(j);
        refresh();
    }

    private void localStream(boolean enabled) {
        var local = new JsonObject();
        local.addProperty("enabled", enabled);
        c.local("shareOwnSeat", local);
    }

    void forward(JsonObject packet) {
        if (!sharing || c.online || c.spectator || c.userId == 0) return;
        var frame = message("friend/minecraft_relay");
        frame.addProperty("op", "frame");
        frame.addProperty("source", gameId);
        frame.add("packet", packet);
        c.send(frame);
        if (str(packet, "type", "").endsWith("/game_end")) setSharing(false);
    }

    void tick() {
        social.tick();
        if (sharePending && System.nanoTime() >= shareDeadline) {
            sharePending = false;
            c.message = tr("salasasa.ui.the_platform_did_not_confirm_spectator_relay");
            refresh();
        }
    }

    String menuLabel() {
        if (!requests.isEmpty()) return tr("salasasa.ui.spectator_requests") + requests.size() + ")";
        String phase = str(vote, "phase", "");
        if (phase.equals("voting") || phase.equals("resume_voting")) return tr("salasasa.ui.vote");
        return tr("salasasa.ui.match_menu");
    }

    void openProfile(int uid) {
        if (c.userId == 0 || uid <= 10) {
            c.message = tr("salasasa.ui.sign_in_and_select_a_platform_player");
            return;
        }
        profileUid = uid;
        requestProfile();
        social.openProfile();
    }

    void requestProfile() {
        profileRequest = UUID.randomUUID().toString();
        profile = new JsonObject();
        profileStatus = tr("salasasa.ui.loading");
        c.send(SalasasaProtocol.profile(profileUid, profileRequest));
    }

    void openSeatProfile(int uid) {
        openProfile(uid);
    }

    void openFriends() { social.openFriends(); }

    void loadRequests() {
        show(Tab.REQUESTS);
        if (c.userId != 0) c.send(message("friend/list_realtime_spectators"));
    }

    static JsonObject message(String type) {
        JsonObject j = new JsonObject();
        j.addProperty("type", type);
        return j;
    }

    void notifyPlayer(String message) {
        if (c.mc.player != null)
            c.mc.player.displayClientMessage(Component.literal(message), false);
    }

    boolean receive(JsonObject j, String type) {
        String rid = str(j, "realtime_request_id", "");
        if (social.receive(type, j)) return true;
        switch (type) {
            case "friend/minecraft_relay" -> {
                if (!gameId.equals(str(j, "source", ""))) return true;
                sharePending = false;
                if ("open".equals(str(j, "op", ""))) sharing = flag(j, "success");
                else if ("close".equals(str(j, "op", "")) || !flag(j, "success")) sharing = false;
                localStream(sharing);
            }
            case "friend/minecraft_relay_refresh" -> {
                if (sharing && gameId.equals(str(j, "source", ""))) localStream(true);
            }
            case "friend/realtime_request_incoming" -> {
                if (rid.isEmpty()) return true;
                String name = str(j, "realtime_from_username", tr("salasasa.ui.friends"));
                requests.put(rid, name);
                notifyPlayer(name + tr("salasasa.ui.wants_to_spectate_respond_in_the_match_menu"));
            }
            case "friend/realtime_request_result" -> {
                if (flag(j, "success")) outgoing = rid;
            }
            case "friend/realtime_request_revoked",
                    "friend/realtime_request_timeout",
                    "friend/realtime_request_rejected",
                    "friend/realtime_request_respond_result",
                    "friend/realtime_request_cancel_result",
                    "friend/realtime_request_declined" -> {
                requests.remove(rid);
                if (rid.equals(outgoing)) outgoing = "";
            }
            case "friend/realtime_started" -> {
                outgoing = "";
                c.spectator = true;
                // The first authorized snapshot is the transition into the actual game screen.
                if (visible()) c.show(c.page);
            }
            case "friend/realtime_spectators_changed", "friend/list_realtime_spectators" -> {
                if (j.has("realtime_spectators")) viewers = j.getAsJsonArray("realtime_spectators");
            }
            case "data/get_guobiao_stats" -> {
                if (!profileRequest.equals(str(j, "data_request_id", ""))) return true;
                profile =
                        j.has("player_info") ? j.getAsJsonObject("player_info") : new JsonObject();
                profileStatus = profile.isEmpty() ? cn.salasasa.platform.PlatformText.notice(str(j, "message", tr("salasasa.ui.player_not_found"))).getString() : "";
            }
            default -> {
                return false;
            }
        }
        if (visible()) refresh();
        else c.update();
        return true;
    }

    void game(JsonObject packet) {
        var g = packet.getAsJsonObject("game_info");
        if (g != null && g.has("gamestate_id") && !gameId.equals(str(g, "gamestate_id", ""))) {
            clearGame();
            gameId = str(g, "gamestate_id", "");
        }
        ledger.accept(packet);
        if (packet.has("vote_info")) {
            String previous = str(vote, "phase", "");
            vote = packet.getAsJsonObject("vote_info");
            voteEnds = System.nanoTime() + (long) integer(vote, "countdown", 0) * 1_000_000_000L;
            String phase = str(vote, "phase", "");
            if (!phase.equals(previous)
                    && (phase.equals("voting") || phase.equals("resume_voting")))
                notifyPlayer(tr("salasasa.ui.a_table_vote_is_open_respond_in_the_match_menu"));
        }
    }

    static int integer(JsonObject j, String key, int fallback) {
        return j.has(key) && !j.get(key).isJsonNull() ? j.get(key).getAsInt() : fallback;
    }

    JsonArray seatList() {
        JsonArray list = c.room.getAsJsonArray("seat_list");
        if (list != null) return list;
        list =
                c.room.has("player_list")
                        ? c.room.getAsJsonArray("player_list").deepCopy()
                        : new JsonArray();
        while (list.size() < 4) list.add(-1);
        return list;
    }

    String seatName(int uid) {
        var profiles = c.room.getAsJsonObject("player_settings");
        var row = profiles == null ? null : profiles.getAsJsonObject(Integer.toString(uid));
        return uid < 0
                ? tr("salasasa.ui.empty")
                : cn.salasasa.platform.PlatformText.playerName(uid,
                        row == null ? Integer.toString(uid) : str(row, "username", Integer.toString(uid)));
    }

    boolean host() {
        return c.userId > 10 && integer(c.room, "host_user_id", 0) == c.userId;
    }

    String roomId() {
        return str(c.room, "room_id", "");
    }
}
