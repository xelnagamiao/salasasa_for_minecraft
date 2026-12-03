package cn.satori.mahjong.client;

import cn.salasasa.platform.SalasasaConnection;

import com.google.gson.*;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.EditBox;

import java.net.URI;
import java.util.*;

/** A real Minecraft screen and WebSocket connection with three isolated social lists. */
final class SocialPagesCapture {
    private static final int ME = 51001;
    private final Map<Integer, String> friends = new LinkedHashMap<>(),
            follows = new LinkedHashMap<>(),
            requests = new LinkedHashMap<>();
    private final Set<String> seen = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final Gson GSON = new Gson();

    private SocialPagesCapture() {
        for (int i = 0; i < 12; i++) friends.put(52000 + i, "QA 玩家 " + (i + 1));
        follows.put(53001, "东风");
        requests.put(54001, "星野");
        requests.put(54002, "北斗");
    }

    private JsonObject response(JsonObject req) {
        String type = req.get("type").getAsString();
        seen.add(type);
        JsonObject res = new JsonObject();
        res.addProperty("type", type);
        res.addProperty("success", true);
        res.addProperty("message", "ok");
        if (req.has("data_request_id")) res.add("data_request_id", req.get("data_request_id"));
        int uid = TableTools.integer(req, "userid", ME);
        switch (type) {
            case "friend/list_friends", "friend/list_following", "friend/list_friend_requests" -> {
                boolean following = type.endsWith("following"), asking = type.endsWith("requests");
                var list = new JsonArray();
                var rows = following ? follows : asking ? requests : friends;
                int i = 0;
                for (var e : rows.entrySet()) {
                    var r = new JsonObject();
                    r.addProperty("user_id", e.getKey());
                    r.addProperty("username", e.getValue());
                    r.addProperty("profile_image_id", i % 2 == 0 ? 2302 : 2303);
                    if (!asking) {
                        r.addProperty("state", List.of("in_game", "online", "offline").get(i % 3));
                        if (i % 3 == 0) r.addProperty("gamestate_id", "qa-social-match");
                    }
                    list.add(r);
                    i++;
                }
                res.add(asking ? "friend_request_list" : "friend_list", list);
                if (!asking) res.addProperty("friend_max", 128);
            }
            case "friend/add_following" ->
                    follows.put(req.get("friend_user_id").getAsInt(), "QA Follow");
            case "friend/remove_following" -> follows.remove(req.get("friend_user_id").getAsInt());
            case "friend/delete_friend" -> friends.remove(req.get("friend_user_id").getAsInt());
            case "friend/respond_friend_request" -> {
                int id = req.get("from_user_id").getAsInt();
                String name = requests.remove(id);
                if (req.get("accept").getAsBoolean()) friends.put(id, name);
            }
            case "friend/request_friend" -> {
                if (req.get("target_user_id").getAsInt() == 59999) {
                    res.addProperty("success", false);
                    res.addProperty("message", "玩家不存在");
                }
            }
            case "friend/request_realtime" -> {
                res.addProperty("type", "friend/realtime_request_result");
                res.addProperty("realtime_request_id", "social-qa");
            }
            case "friend/cancel_realtime" -> {
                res.addProperty("type", "friend/realtime_request_cancel_result");
                res.addProperty("realtime_request_id", "social-qa");
            }
            case "gamestate/get_spectator_list" -> res.add("spectator_list", new JsonArray());
            case "gamestate/GB/add_spectator" -> {
                res.addProperty("type", "spectator/record_init");
                var info = new JsonObject();
                info.addProperty("title", "qa-social-match");
                info.addProperty(
                        "content", "{\"game_title\":{\"rule\":\"nanchang\",\"player_count\":4}}");
                res.add("message_info", info);
            }
            case "data/get_guobiao_stats" -> {
                if (uid == 59999) {
                    res.addProperty("success", false);
                    res.addProperty("message", "玩家不存在");
                } else
                    res.add(
                            "player_info",
                            GSON.toJsonTree(
                                    Map.of(
                                            "user_id",
                                            uid,
                                            "user_settings",
                                            Map.of(
                                                    "username",
                                                    uid == ME ? "Sora QA" : "QA 玩家",
                                                    "profile_image_id",
                                                    2302,
                                                    "avatar_frame_id",
                                                    2202,
                                                    "title_id",
                                                    10),
                                            "ratings",
                                            Map.of(
                                                    "guobiao",
                                                    Map.of(
                                                            "system",
                                                            "grade",
                                                            "rank_name",
                                                            "初段",
                                                            "rank_score",
                                                            120),
                                                    "sichuan",
                                                    Map.of("system", "elo", "elo", 1512)))));
            }
            case "data/get_ranked_stats", "data/get_rule_stats" -> {
                String rule = req.get("rule").getAsString();
                List<Object> rows =
                        List.of(
                                Map.of(
                                        "rule",
                                        rule,
                                        "mode",
                                        "1/4",
                                        "total_games",
                                        18,
                                        "total_rounds",
                                        72,
                                        "win_count",
                                        16,
                                        "deal_in_count",
                                        11,
                                        "self_draw_count",
                                        5,
                                        "fulu_round_count",
                                        24,
                                        "first_place_count",
                                        7),
                                Map.of(
                                        "rule",
                                        rule,
                                        "mode",
                                        "4/4",
                                        "total_games",
                                        2,
                                        "total_rounds",
                                        32,
                                        "win_count",
                                        8));
                var body =
                        GSON.toJsonTree(
                                        Map.of(
                                                "rule",
                                                rule,
                                                "history_stats",
                                                rule.equals("guobiao") ? rows : List.of(),
                                                "ranked_fan_stats",
                                                Map.of("门前清", 7, "花龙", 2),
                                                "total_fan_stats",
                                                Map.of("清一色", 3)))
                                .getAsJsonObject();
                res.add("rule_stats", body);
            }
            case "data/get_player_recent_records" -> {
                List<Object> ranks = new ArrayList<>();
                int i = 1;
                for (int rank : List.of(3, 1, 4, 2, 1, 1, 3, 2)) {
                    ranks.add(
                            Map.of(
                                    "game_id",
                                    "qa-" + i,
                                    "rank",
                                    rank,
                                    "ended_at",
                                    "2026-12-0" + i));
                    i++;
                }
                var win =
                        Map.of(
                                "total_fan",
                                32,
                                "fans",
                                List.of("清一色", "门前清"),
                                "concealed_tiles",
                                List.of(11, 12, 13, 14, 15, 16, 17, 18, 19, 17, 18, 19, 12, 12),
                                "winning_tile",
                                12);
                res.add(
                        "player_recent_records",
                        GSON.toJsonTree(
                                Map.of(
                                        "user_id",
                                        uid,
                                        "request_id",
                                        req.get("request_id").getAsString(),
                                        "rules",
                                        Map.of(
                                                "guobiao",
                                                Map.of(
                                                        "match",
                                                        Map.of(
                                                                "placements",
                                                                ranks,
                                                                "big_win",
                                                                win))))));
            }
            case "title/catalog" ->
                    res.add(
                            "title_catalog",
                            GSON.toJsonTree(List.of(Map.of("title_id", 10, "name", "测试对局员"))));
            default -> {
                return null;
            }
        }
        return res;
    }

    private static void click(ClientGameTestContext ctx, String prefix) {
        ctx.runOnClient(mc -> SalasasaClientCapture.click(mc, prefix));
        ctx.waitTicks(3);
    }

    private static void snap(ClientGameTestContext ctx, String id) {
        ctx.waitTicks(3);
        ctx.takeScreenshot("social-" + id);
    }

    private static void input(ClientGameTestContext ctx, String value) {
        ctx.runOnClient(
                mc ->
                        mc.screen.children().stream()
                                .filter(EditBox.class::isInstance)
                                .map(EditBox.class::cast)
                                .findFirst()
                                .orElseThrow()
                                .setValue(value));
    }

    static void run(ClientGameTestContext ctx) {
        var fixture = new SocialPagesCapture();
        SalasasaClientCapture.prepareWindow(ctx);
        var c = SalasasaClient.INSTANCE;
        var social = c.tools.social;
        try (var platform = new CaptureRoomService(fixture::response);
                var world = ctx.worldBuilder().create()) {
            world.getClientWorld().waitForChunksRender();
            world.getServer()
                    .runOnServer(
                            server -> {
                                var level = server.overworld();
                                var center = new net.minecraft.core.BlockPos(0, -60, 0);
                                level.getChunkAt(center);
                                level.setBlockAndUpdate(
                                        center,
                                        cn.satori.mahjong.SatoriMahjong.table()
                                                .defaultBlockState());
                                cn.satori.mahjong.TableAssembly.assemble(level, center);
                                var player = server.getPlayerList().getPlayers().getFirst();
                                var chair = cn.satori.mahjong.TableSeating.chair(center, 0);
                                player.teleportTo(
                                        chair.getX() + .5, chair.getY(), chair.getZ() + .5);
                                if (!cn.satori.mahjong.TableSeating.sit(player, center, 0))
                                    throw new AssertionError("Social test seat unavailable");
                            });
            ctx.waitFor(mc -> c.pos != null && c.page == SalasasaClient.Page.SEAT);
            if (System.getProperty("salasasa.qa.socialAccounts") != null) {
                live(ctx, c);
                return;
            }
            ctx.runOnClient(
                    mc -> {
                        c.userId = ME;
                        c.online = true;
                        c.show(SalasasaClient.Page.ROOMS);
                        c.socket =
                                new SalasasaConnection(
                                        URI.create(platform.uri()),
                                        mc::execute,
                                        c::receive,
                                        ignored -> {});
                        c.socket.connect().join();
                        c.tools.openFriends();
                    });
            ctx.waitFor(mc -> social.lists.size() == 3);
            snap(ctx, "01-friends");
            ctx.runOnClient(
                    mc ->
                            mc.screen.mouseScrolled(
                                    mc.screen.width / 2, mc.screen.height / 2, 0, -3));
            snap(ctx, "02-scroll");
            ctx.runOnClient(
                    mc -> {
                        social.offset = 0;
                        social.refresh();
                    });
            click(ctx, "实时观战");
            ctx.waitFor(mc -> !c.tools.outgoing.isEmpty());
            snap(ctx, "03-watch-pending");
            click(ctx, "取消待处理");
            click(ctx, "删除好友");
            snap(ctx, "04-unfriend-confirm");
            click(ctx, "确认移除");
            ctx.waitFor(mc -> social.lists.get(SocialPages.People.FRIENDS).size() == 11);
            input(ctx, "1");
            click(ctx, "申请好友");
            snap(ctx, "05-invalid-uid");
            input(ctx, "59999");
            click(ctx, "申请好友");
            ctx.waitFor(mc -> social.busy.isEmpty());
            snap(ctx, "06-server-denied");
            input(ctx, "55001");
            click(ctx, "申请好友");
            ctx.waitFor(mc -> social.requested.contains(55001));
            click(ctx, "关注 ");
            input(ctx, "53002");
            click(ctx, "关注");
            ctx.waitFor(mc -> social.lists.get(SocialPages.People.FOLLOWING).size() == 2);
            snap(ctx, "07-following");
            click(ctx, "取消关注");
            click(ctx, "确认移除");
            ctx.waitFor(mc -> social.lists.get(SocialPages.People.FOLLOWING).size() == 1);
            click(ctx, "申请 ");
            snap(ctx, "08-inbox");
            click(ctx, "同意");
            ctx.waitFor(mc -> social.lists.get(SocialPages.People.REQUESTS).size() == 1);
            click(ctx, "拒绝");
            ctx.waitFor(mc -> social.lists.get(SocialPages.People.REQUESTS).isEmpty());
            snap(ctx, "09-inbox-empty");
            click(ctx, "好友 ");
            click(ctx, "资料");
            ctx.waitFor(
                    mc ->
                            !c.tools.profile.isEmpty()
                                    && social.stats != null
                                    && social.recent != null);
            snap(ctx, "10-friend-profile");
            click(ctx, "场次");
            snap(ctx, "11-single-format");
            click(ctx, "番种统计");
            snap(ctx, "12-fans");
            click(ctx, "近期战绩");
            snap(ctx, "13-rank-trend-hand");
            click(ctx, "自定义");
            ctx.waitFor(mc -> social.stats != null);
            snap(ctx, "14-custom");
            click(ctx, "国标（标准）");
            snap(ctx, "15-rule-catalog");
            ctx.runOnClient(
                    mc -> {
                        social.rule(
                                SocialPages.RULES.stream()
                                        .filter(r -> r.key().equals("nanchang"))
                                        .findFirst()
                                        .orElseThrow());
                    });
            ctx.waitFor(mc -> social.stats != null);
            snap(ctx, "16-regional-empty");
            click(ctx, "近期战绩");
            snap(ctx, "17-no-recent");
            click(ctx, "刷新");
            ctx.waitFor(
                    mc ->
                            social.stats != null
                                    && social.recent != null
                                    && !c.tools.profile.isEmpty());
            if (!social.rule.key().equals("nanchang")
                    || social.ranked
                    || social.details != SocialPages.Details.RECENT)
                throw new AssertionError("Refresh lost the selected profile details");
            ctx.runOnClient(mc -> mc.screen.onClose());
            ctx.waitFor(mc -> social.page == SocialPages.Page.FRIENDS);
            ctx.runOnClient(
                    mc -> {
                        c.tools.openProfile(59999);
                    });
            ctx.waitFor(mc -> c.tools.profileStatus.contains("玩家不存在"));
            snap(ctx, "18-missing-profile");
            ctx.runOnClient(
                    mc -> {
                        c.show(SalasasaClient.Page.ROOMS);
                        c.tools.openProfile(ME);
                    });
            ctx.waitFor(mc -> !c.tools.profile.isEmpty() && social.stats != null);
            snap(ctx, "19-my-profile");
            ctx.runOnClient(
                    mc -> {
                        mc.getLanguageManager().setSelected("en_us");
                        mc.options.languageCode = "en_us";
                    });
            var reload = ctx.computeOnClient(mc -> mc.reloadResourcePacks());
            ctx.waitFor(mc -> reload.isDone() && mc.getOverlay() == null);
            ctx.runOnClient(mc -> social.refresh());
            snap(ctx, "20-my-profile-en");
            ctx.runOnClient(
                    mc -> {
                        c.show(SalasasaClient.Page.ROOMS);
                        c.tools.openFriends();
                    });
            ctx.waitFor(mc -> social.lists.size() == 3);
            snap(ctx, "21-friends-en");
            click(ctx, "Spectate");
            ctx.waitFor(
                    mc ->
                            c.library.id.isEmpty()
                                    && c.library.status.equals(LobbyLibrary.label("unsupported")));
            snap(ctx, "28-unsupported-friend-watch");
            if (!fixture.seen.containsAll(
                    Set.of(
                            "friend/list_friends",
                            "friend/list_following",
                            "friend/list_friend_requests",
                            "friend/request_friend",
                            "friend/delete_friend",
                            "friend/add_following",
                            "friend/remove_following",
                            "friend/respond_friend_request",
                            "friend/request_realtime",
                            "friend/cancel_realtime",
                            "data/get_guobiao_stats",
                            "data/get_player_recent_records",
                            "data/get_ranked_stats",
                            "data/get_rule_stats"))) throw new AssertionError(fixture.seen);
            ctx.runOnClient(mc -> c.resetConnection());
        }
    }

    private static void live(ClientGameTestContext ctx, SalasasaClient c) {
        var endpoint = URI.create(System.getProperty("salasasa.endpoint"));
        if (!"127.0.0.1".equals(endpoint.getHost())
                || !"ws".equals(endpoint.getScheme())
                || endpoint.getPort() <= 0
                || endpoint.getPort() == 8081)
            throw new IllegalArgumentException("Use a dedicated loopback social test platform");
        JsonArray accounts;
        try {
            var path = java.nio.file.Path.of(System.getProperty("salasasa.qa.socialAccounts"));
            accounts =
                    JsonParser.parseString(java.nio.file.Files.readString(path)).getAsJsonArray();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        var owner = accounts.get(0).getAsJsonObject();
        var guest = accounts.get(1).getAsJsonObject();
        int first = owner.get("id").getAsInt(), second = guest.get("id").getAsInt();
        var social = c.tools.social;
        try (var peer = new PlatformMatchTest.Peer(endpoint, guest, false)) {
            ctx.waitFor(mc -> peer.received("login"));
            click(ctx, "登录在线服务器");
            ctx.runOnClient(
                    mc -> {
                        if (c.environment() != cn.salasasa.platform.SalasasaEnvironment.LOCAL)
                            SalasasaClientCapture.click(mc, "本地服务");
                        var fields =
                                mc.screen.children().stream()
                                        .filter(EditBox.class::isInstance)
                                        .map(EditBox.class::cast)
                                        .toList();
                        fields.get(0).setValue(owner.get("name").getAsString());
                        fields.get(1).setValue(owner.get("password").getAsString());
                        SalasasaClientCapture.click(mc, "登录");
                    });
            ctx.waitFor(mc -> c.userId == first && c.page == SalasasaClient.Page.SEAT);
            ctx.runOnClient(mc -> c.tools.openFriends());
            ctx.waitFor(mc -> social.lists.size() == 3);
            snap(ctx, "22-real-friends");
            if (contains(social, SocialPages.People.FRIENDS, second)
                    || contains(social, SocialPages.People.FOLLOWING, second)
                    || contains(social, SocialPages.People.REQUESTS, second))
                throw new AssertionError("Expected two unused social QA identities");
            click(ctx, "关注 ");
            input(ctx, "" + second);
            click(ctx, "关注");
            ctx.waitFor(mc -> contains(social, SocialPages.People.FOLLOWING, second));
            snap(ctx, "23-real-following");
            click(ctx, "取消关注");
            click(ctx, "确认移除");
            ctx.waitFor(mc -> !contains(social, SocialPages.People.FOLLOWING, second));
            var request = TableTools.message("friend/request_friend");
            request.addProperty("target_user_id", first);
            peer.send(request);
            ctx.waitFor(mc -> peer.received("friend/request_friend"));
            ctx.runOnClient(mc -> social.fetchFriends());
            ctx.waitFor(mc -> contains(social, SocialPages.People.REQUESTS, second));
            click(ctx, "申请 ");
            snap(ctx, "24-real-request");
            click(ctx, "同意");
            ctx.waitFor(mc -> contains(social, SocialPages.People.FRIENDS, second));
            click(ctx, "好友 ");
            snap(ctx, "25-real-friend-online");
            click(ctx, "资料");
            ctx.waitFor(
                    mc ->
                            c.tools.profileUid == second
                                    && !c.tools.profile.isEmpty()
                                    && social.stats != null
                                    && social.recent != null);
            snap(ctx, "26-real-profile");
            click(ctx, "近期战绩");
            snap(ctx, "27-real-recent");
            ctx.runOnClient(mc -> mc.screen.onClose());
            click(ctx, "删除好友");
            click(ctx, "确认移除");
            ctx.waitFor(mc -> !contains(social, SocialPages.People.FRIENDS, second));
            ctx.runOnClient(mc -> c.resetConnection());
        }
    }

    private static boolean contains(SocialPages social, SocialPages.People people, int uid) {
        return social.lists.getOrDefault(people, new JsonArray()).asList().stream()
                .anyMatch(row -> TableTools.integer(row.getAsJsonObject(), "user_id", 0) == uid);
    }
}
