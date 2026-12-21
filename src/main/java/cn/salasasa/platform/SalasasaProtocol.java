package cn.salasasa.platform;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.UUID;

/** Messages accepted by the game WebSocket. Passwords are transient form inputs. */
public final class SalasasaProtocol {
    public static final int RELEASE = 41;
    public static final int MC_VERSION = 1;
    private SalasasaProtocol() {}

    static JsonObject message(String type) {
        JsonObject json = new JsonObject();
        json.addProperty("type", type);
        return json;
    }

    public static JsonObject version() {
        JsonObject j = message("send_release_version");
        j.addProperty("release_version", RELEASE);
        j.addProperty("mc_version", MC_VERSION);
        j.addProperty("version_declaration", "Salasasa for Minecraft (非官方修改版)");
        return j;
    }

    public static JsonObject login(String name, String password) {
        JsonObject j = message("login");
        j.addProperty("username", name);
        j.addProperty("password", password);
        j.addProperty("login_type", "account");
        j.addProperty("is_tourist", false);
        return j;
    }

    public static JsonObject register(String email, String name, String password, String confirm) {
        JsonObject j = message("register");
        j.addProperty("email", email);
        j.addProperty("username", name);
        j.addProperty("password", password);
        j.addProperty("confirm_password", confirm);
        return j;
    }

    public static JsonObject rooms() {
        JsonObject j = message("room/get_room_list");
        j.addProperty("show_tip", false);
        return j;
    }

    public static JsonObject syncMyRoom() {
        return message("room/sync_my_room");
    }

    private static JsonObject room(String type, String id, Long revision) {
        JsonObject j = message("room/" + type);
        j.addProperty("room_id", id);
        if (revision != null) j.addProperty("roster_revision", revision);
        return j;
    }

    public static JsonObject join(String id, String password) {
        JsonObject j = room("join_room", id, null);
        j.addProperty("password", password == null ? "" : password);
        return j;
    }

    public static JsonObject ready(String id, boolean ready, Long revision) {
        JsonObject j = room("set_ready", id, revision);
        j.addProperty("ready", ready);
        return j;
    }

    public static JsonObject start(String id, Long revision) { return room("start_game", id, revision); }
    public static JsonObject spectatorGames() { return message("gamestate/get_spectator_list"); }
    public static JsonObject delayedWatch(String id, boolean join) {
        var request = message("gamestate/GB/" + (join ? "add_spectator" : "remove_spectator"));
        request.addProperty("gamestate_id", id);
        return request;
    }
    public static JsonObject recordList(int offset) {
        var request = message("data/get_record_list");
        request.addProperty("limit", 20);
        request.addProperty("offset", offset);
        request.addProperty("favorites_only", false);
        return request;
    }
    public static JsonObject record(String game) {
        var request = message("data/get_record_by_id");
        request.addProperty("game_id", game);
        return request;
    }
    public static JsonObject leave(String id) { return room("leave_room", id, null); }

    public static JsonObject ranked(String tier, String length) {
        LobbyRules.checkGuobiaoQueue(tier, length);
        JsonObject j = message("match/join_queue");
        j.addProperty("queue_type", tier + "_" + length);
        j.addProperty("match_request_id", UUID.randomUUID().toString());
        return j;
    }

    public static JsonObject cancelRanked() {
        JsonObject j = message("match/leave_queue");
        j.addProperty("match_request_id", UUID.randomUUID().toString());
        return j;
    }

    public static JsonObject rankedQueue(String queue, boolean join) {
        JsonObject j = message(join ? "match/join_queue" : "match/leave_queue");
        if (!queue.isEmpty()) j.addProperty("queue_type", queue);
        j.addProperty("match_request_id", UUID.randomUUID().toString());
        return j;
    }
    public static JsonObject rankedStatus() { return message("match/get_queue_status"); }
    public static JsonObject partyStatus() { return message("party/get"); }

    public static JsonObject spectate(int hostUserId) {
        JsonObject j = message("friend/request_realtime");
        j.addProperty("target_user_id", hostUserId);
        return j;
    }

    public static JsonObject respondSpectator(String requestId, boolean accept) {
        JsonObject j = message("friend/respond_realtime");
        j.addProperty("request_id", requestId);
        j.addProperty("accept", accept);
        return j;
    }

    public static JsonObject exitSpectator() { return message("friend/exit_realtime"); }

    public static JsonObject friends() { return message("friend/list_friends"); }

    public static JsonObject watchCancel(String id) {
        JsonObject j = message("friend/cancel_realtime");
        j.addProperty("request_id", id);
        return j;
    }

    public static JsonObject profile(int id, String requestId) {
        JsonObject j = message("data/get_guobiao_stats");
        j.addProperty("userid", id);
        j.addProperty("need_player_info", true);
        j.addProperty("data_request_id", requestId);
        return j;
    }

    public static JsonObject addBot(String id, int seat, int kind) {
        JsonObject j = room(switch (kind) {
            case 0 -> "add_bot";
            case 2 -> "add_smart_bot";
            case 3 -> "add_guobiao_heuristic_bot";
            default -> throw new IllegalArgumentException("未知机器人");
        }, id, null);
        j.addProperty("seat_index", seat);
        return j;
    }

    public static JsonObject kick(String id, int seat, int uid) {
        JsonObject j = room("kick_player", id, null);
        j.addProperty("target_user_id", uid);
        j.addProperty("seat_index", seat);
        return j;
    }

    public static JsonObject setBotSpeed(String id, String speed) {
        JsonObject j = room("set_bot_speed", id, null);
        j.addProperty("bot_speed", speed);
        return j;
    }

    public static JsonObject vote(String id, String command) {
        JsonObject j = switch (command) {
            case "agree", "refuse" -> message("gamestate/vote_response");
            case "pause", "end" -> message("gamestate/vote_start");
            case "resume" -> message("gamestate/vote_resume");
            default -> throw new IllegalArgumentException("未知投票");
        };
        j.addProperty("gamestate_id", id);
        if (command.equals("agree") || command.equals("refuse")) j.addProperty("vote", command);
        if (command.equals("pause") || command.equals("end")) j.addProperty("vote_type", command);
        return j;
    }

    public static JsonObject unlimitedEnd(String id, boolean withdrawn) {
        JsonObject request = message("gamestate/unlimited_end");
        request.addProperty("gamestate_id", id);
        request.addProperty("withdrawn", withdrawn);
        return request;
    }

    private static JsonObject game(String channel, String event, String id, Integer actionTick) {
        JsonObject j = message("gamestate/" + RuleCatalog.actionChannel(channel) + "/" + event);
        j.addProperty("gamestate_id", id);
        if (actionTick != null) j.addProperty("action_tick", actionTick);
        return j;
    }

    public static JsonObject cut(String channel, String id, int tile, int index, boolean fromDraw, Integer tick) {
        JsonObject j = game(channel, "cut_tile", id, tick);
        j.addProperty("TileId", tile);
        j.addProperty("cutIndex", index);
        j.addProperty("cutClass", fromDraw);
        return j;
    }

    public static JsonObject declareRiichi(String id, int tile, int index, boolean fromDraw, Integer tick) {
        JsonObject j = cut("riichi", id, tile, index, fromDraw, tick);
        j.addProperty("type", "gamestate/riichi/riichi_cut");
        return j;
    }

    public static JsonObject action(String channel, String id, String action, int targetTile,
                                    int combo, List<Integer> selectedTiles, String choiceId,
                                    Integer tick, String settlementId) {
        JsonObject j = game(channel, "send_action", id, tick);
        j.addProperty("action", action);
        j.addProperty("targetTile", targetTile);
        j.addProperty("chiComboIndex", combo);
        if (selectedTiles != null) {
            JsonArray tiles = new JsonArray();
            selectedTiles.forEach(tiles::add);
            j.add("selectedTiles", tiles);
        }
        if (choiceId != null) j.addProperty("choice_id", choiceId);
        if (settlementId != null) j.addProperty("settlement_id", settlementId);
        return j;
    }

    public static JsonObject revealTenpai(String id, boolean reveal) {
        JsonObject j = game("riichi", "set_ryuukyoku_tenpai", id, null);
        j.addProperty("tenpai", reveal);
        return j;
    }

    public static JsonObject reconnect(boolean accept) {
        JsonObject j = message("reconnect_response");
        j.addProperty("reconnect", accept);
        return j;
    }

    public static JsonObject resyncGame(String gameId) {
        JsonObject request = message("resync_gamestate");
        request.addProperty("gamestate_id", gameId);
        return request;
    }

    public static boolean isGameSnapshot(JsonObject packet) {
        if (!packet.has("type") || !packet.get("type").isJsonPrimitive()) return false;
        String type = packet.get("type").getAsString();
        if (!type.endsWith("/game_start") && !type.endsWith("/reconnect")) return false;
        var info = HongqueWire.object(packet, "game_info");
        var hongque = HongqueWire.object(packet, "hongque_state");
        return info != null || hongque != null && hongque.has("players")
                && hongque.has("sync_mode") && hongque.get("sync_mode").isJsonPrimitive()
                && "reconnect".equals(hongque.get("sync_mode").getAsString());
    }
}


