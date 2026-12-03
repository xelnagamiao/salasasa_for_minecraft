package cn.satori.mahjong.client;

import cn.salasasa.platform.SalasasaProtocol;
import com.google.gson.*;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** Captures before/after screenshots of every screen covered by the UI overhaul. */
final class UiOverhaulCapture {
    private static final int[] TILES = {13, 19, 13, 18, 17, 16, 21, 22, 23, 24, 25, 26, 51};

    private static void setCollapsed(PlayBoard board, boolean collapsed) {
        try {
            var f = PlayBoard.class.getDeclaredField("quickControlsCollapsed");
            f.setAccessible(true);
            f.setBoolean(board, collapsed);
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError(ex);
        }
    }

    static void run(ClientGameTestContext ctx, CaptureRoomService platform, String tag) {
        if (tag.startsWith("v3")) {
            runV3(ctx, platform, tag);
            return;
        }
        var c = SalasasaClient.INSTANCE;
        ctx.runOnClient(mc -> {
            c.online = true;
            c.authenticate(SalasasaProtocol.register("qa@example.invalid", "玩家甲", "qatest12", "qatest12"));
        });
        ctx.waitFor(mc -> c.userId > 10);

        // 0. Register form (Item C: 3-button bottom row + inline validation)
        ctx.runOnClient(mc -> c.show(SalasasaClient.Page.REGISTER));
        ctx.waitTicks(6);
        ctx.takeScreenshot(tag + "-00-register-form");

        // 0b. Dyed mahjong tables showcase + seated Villagers (Items D & B)
        String[] dyeShowcase = {"", "blue", "red", "pink", "purple", "cyan", "black", "satori"};
        for (int d = 0; d < dyeShowcase.length; d++) {
            String dyeName = dyeShowcase[d];
            ctx.runOnClient(mc -> {
                c.board.clear();
                mc.setScreen(null);
                if (mc.level != null && c.pos != null && mc.level.getBlockEntity(c.pos) instanceof cn.satori.mahjong.TableBlockEntity tb) {
                    tb.setFeltColor(dyeName);
                    try {
                        var f = cn.satori.mahjong.TableBlockEntity.class.getDeclaredField("botSeats");
                        f.setAccessible(true);
                        f.setInt(tb, (3 << 4) | (2 << 8) | (1 << 12)); // 3 tiers seated at chairs 1, 2, 3
                    } catch (ReflectiveOperationException ignored) {}
                }
            });
            ctx.waitTicks(4);
            ctx.takeScreenshot(tag + "-dye-" + String.format("%02d-", d + 1) + (dyeName.isEmpty() ? "green" : dyeName));
        }
        ctx.runOnClient(mc -> {
            if (mc.level != null && c.pos != null && mc.level.getBlockEntity(c.pos) instanceof cn.satori.mahjong.TableBlockEntity tb) {
                tb.setFeltColor("");
                try {
                    var f = cn.satori.mahjong.TableBlockEntity.class.getDeclaredField("botSeats");
                    f.setAccessible(true);
                    f.setInt(tb, 0);
                } catch (ReflectiveOperationException ignored) {}
            }
        });

        // 1. In-game Guobiao HUD (Item 2 countdown position + Item 3 3D plastic rack at 45°)
        ctx.runOnClient(mc -> {
            HandViewMode.set(HandViewMode.RACK_FACING);
            var snap = CurrentWaitCapture.packet("guobiao", TILES, 28, true, false);
            var game = snap.getAsJsonObject("game_info");
            game.addProperty("max_round", 1);
            c.onGame(snap);
            var draw = new JsonObject();
            draw.addProperty("type", "gamestate/GB/do_action");
            var info = new JsonObject();
            info.addProperty("action_player", 1);
            var list = new JsonArray();
            list.add("deal_tile");
            info.add("action_list", list);
            draw.add("do_action_info", info);
            c.onGame(draw);
            var ask = new JsonObject();
            ask.addProperty("type", "gamestate/GB/ask_hand_action");
            var askInfo = new JsonObject();
            var acts = new JsonArray();
            acts.add("cut");
            askInfo.add("action_list", acts);
            askInfo.addProperty("remain_time", 15);
            ask.add("ask_hand_action_info", askInfo);
            c.onGame(ask);
            setCollapsed(c.board, true);
            HandViewMode.setRackStyle(HandViewMode.RackStyle.STARLIGHT);
            HandViewMode.setRackShape(HandViewMode.RackShape.CLASSIC);
            c.update();
        });
        ctx.waitTicks(65);
        // Capture 3 finalized shapes (原版 / 极简+碧青流光 / 和风鸟居+樱红漆艺) with fixed flower tile
        HandViewMode.RackStyle[] showcaseStyles = {
            HandViewMode.RackStyle.STARLIGHT,
            HandViewMode.RackStyle.CYAN,
            HandViewMode.RackStyle.LACQUER
        };
        HandViewMode.RackShape[] shapes = HandViewMode.RackShape.values();
        for (int i = 0; i < shapes.length; i++) {
            var shape = shapes[i];
            var style = showcaseStyles[i % showcaseStyles.length];
            ctx.runOnClient(mc -> {
                HandViewMode.setRackShape(shape);
                HandViewMode.setRackStyle(style);
                c.update();
            });
            ctx.waitTicks(4);
            ctx.takeScreenshot(tag + "-shape-" + String.format("%02d-", i + 1) + shape.name().toLowerCase());
        }

        // Record smooth Chi -> Peng -> Gang auto-shrinking 3D rack video sequence (48 frames)
        ctx.runOnClient(mc -> {
            HandViewMode.setRackShape(HandViewMode.RackShape.TORII);
            HandViewMode.setRackStyle(HandViewMode.RackStyle.LACQUER);
            var snap = CurrentWaitCapture.packet("guobiao",
                    new int[]{11, 12, 13, 14, 15, 22, 22, 22, 33, 33, 33, 45, 51}, 51, false, false);
            c.onGame(snap);
            c.update();
        });
        ctx.waitTicks(55);
        int frameIdx = 0;
        for (int f = 0; f < 10; f++) {
            ctx.waitTicks(1);
            ctx.takeScreenshot(tag + "-vid-" + String.format("%03d", frameIdx++));
        }
        // Step 1: Chi (吃 11-12-13, hand 13 -> 10 tiles)
        ctx.runOnClient(mc -> {
            var act = new JsonObject();
            act.addProperty("type", "gamestate/GB/do_action");
            var info = new JsonObject();
            info.addProperty("action_player", 0);
            info.addProperty("cut_from_player", 3);
            info.add("action_list", JsonParser.parseString("[\"chi_left\"]"));
            info.add("combination_mask", JsonParser.parseString("[1,11,0,12,0,13]"));
            act.add("do_action_info", info);
            c.onGame(act);
            c.update();
        });
        for (int f = 0; f < 12; f++) {
            ctx.waitTicks(1);
            ctx.takeScreenshot(tag + "-vid-" + String.format("%03d", frameIdx++));
        }
        // Step 2: Peng (碰 22-22-22, hand 10 -> 7 tiles)
        ctx.runOnClient(mc -> {
            var act = new JsonObject();
            act.addProperty("type", "gamestate/GB/do_action");
            var info = new JsonObject();
            info.addProperty("action_player", 0);
            info.addProperty("cut_from_player", 2);
            info.add("action_list", JsonParser.parseString("[\"peng\"]"));
            info.add("combination_mask", JsonParser.parseString("[0,22,1,22,0,22]"));
            act.add("do_action_info", info);
            c.onGame(act);
            c.update();
        });
        for (int f = 0; f < 12; f++) {
            ctx.waitTicks(1);
            ctx.takeScreenshot(tag + "-vid-" + String.format("%03d", frameIdx++));
        }
        // Step 3: Gang (杠 33-33-33-33, hand 7 -> 4 tiles)
        ctx.runOnClient(mc -> {
            var act = new JsonObject();
            act.addProperty("type", "gamestate/GB/do_action");
            var info = new JsonObject();
            info.addProperty("action_player", 0);
            info.addProperty("cut_from_player", 1);
            info.add("action_list", JsonParser.parseString("[\"gang\"]"));
            info.add("combination_mask", JsonParser.parseString("[0,33,0,33,0,33,1,33]"));
            act.add("do_action_info", info);
            c.onGame(act);
            c.update();
        });
        for (int f = 0; f < 14; f++) {
            ctx.waitTicks(1);
            ctx.takeScreenshot(tag + "-vid-" + String.format("%03d", frameIdx++));
        }

        // 3. In-game Hu / Win settlement panel
        ctx.runOnClient(mc -> {
            var snap = CurrentWaitCapture.packet("guobiao", new int[]{11, 12, 13, 14, 15, 16, 22, 23, 24, 35, 36, 37, 45}, 45, true, false);
            c.onGame(snap);
            var win = new JsonObject();
            win.addProperty("type", "gamestate/GB/show_result");
            var res = new JsonObject();
            res.addProperty("hu_class", "hu_self");
            res.addProperty("hepai_player_index", 0);
            res.addProperty("hu_score", 24);
            res.addProperty("win_tile", 45);
            res.addProperty("is_zimo", true);
            res.addProperty("action_tick", 42);
            res.add("hepai_player_hand", JsonParser.parseString("[14,13,12,15,15,15,16,22,23,24,35,36,37,45]"));
            res.add("hepai_player_combination_mask", JsonParser.parseString("[]"));
            res.add("hepai_player_huapai", JsonParser.parseString("[51,52]"));
            res.add("hu_fan", JsonParser.parseString("[\"平和\",\"断幺\",\"四归一 ×2\",\"缺一门\",\"喜相逢 ×1\",\"连六 ×1\",\"花牌 ×2\"]"));
            res.add("player_to_score", JsonParser.parseString("{\"0\":78,\"1\":-26,\"2\":-26,\"3\":-26}"));
            res.add("score_changes", JsonParser.parseString("{\"0\":78,\"1\":-26,\"2\":-26,\"3\":-26}"));
            win.add("show_result_info", res);
            c.onGame(win);
            c.update();
        });
        ctx.waitTicks(8);
        ctx.takeScreenshot(tag + "-04-hu-panel");

        // 4. Scoreboard with multiple completed hands
        ctx.runOnClient(mc -> {
            var h2 = new JsonObject();
            h2.addProperty("type", "gamestate/GB/show_result");
            var r2 = new JsonObject();
            r2.addProperty("hu_class", "hu_first");
            r2.addProperty("hepai_player_index", 1);
            r2.addProperty("dianpao_player_index", 2);
            r2.addProperty("hu_score", 16);
            r2.addProperty("action_tick", 88);
            r2.add("hu_fan", JsonParser.parseString("[\"碰碰和\",\"混一色\"]"));
            r2.add("player_to_score", JsonParser.parseString("{\"0\":70,\"1\":14,\"2\":-50,\"3\":-34}"));
            r2.add("score_changes", JsonParser.parseString("{\"0\":-8,\"1\":40,\"2\":-24,\"3\":-8}"));
            h2.add("show_result_info", r2);
            c.onGame(h2);
            c.tools.openGameTab(TableTools.Tab.SCORES);
        });
        ctx.waitTicks(6);
        ctx.takeScreenshot(tag + "-05-scoreboard");

        // 5. Statistics panel (overview, fans, recent with 4 games)
        ctx.runOnClient(mc -> {
            c.board.clear();
            var profile = JsonParser.parseString("""
                {
                  "user_settings":{"username":"玩家甲","profile_image_id":2302,"avatar_frame_id":2202,"title_id":0},
                  "ratings":{"guobiao":{"rank_name":"三段","rank_score":620,"system":"grade"}},
                  "guobiao_rank":"三段","guobiao_score":620
                }""").getAsJsonObject();
            c.tools.profileUid = c.userId;
            c.tools.profile = profile;
            c.tools.social.stats = JsonParser.parseString("""
                {
                  "history_stats":[{
                    "rule":"guobiao","mode":"4/4_rank","total_games":12,"total_rounds":192,
                    "win_count":48,"deal_in_count":22,"self_draw_count":18,"fulu_round_count":64,
                    "first_place_count":5,"second_place_count":3,"third_place_count":2,"fourth_place_count":2,
                    "total_win_turn":432,"total_fan_score":720,"total_fangchong_score":264,"total_round_score":310
                  }],
                  "ranked_fan_stats":{
                    "平和":18,"清一色":4,"混一色":7,"碰碰和":9,"门前清":14,"自摸":18,
                    "七对":3,"三色三步高":6,"花龙":5,"箭刻":11,"断幺":12,"一般高":8
                  }
                }""").getAsJsonObject();
            c.tools.social.recent = JsonParser.parseString("""
                {
                  "guobiao":{
                    "match":{
                      "placements":[
                        {"rank":2,"ended_at":"12-01 20:10"},
                        {"rank":1,"ended_at":"12-02 18:30"},
                        {"rank":4,"ended_at":"12-02 21:05"},
                        {"rank":1,"ended_at":"12-03 10:15"}
                      ],
                      "big_win":{
                        "total_fan":24,
                        "fans":["清一色","平和","自摸"],
                        "concealed_tiles":[11,12,13,14,15,16,17,18,19,12,13,14,15,15],
                        "melds":[]
                      }
                    }
                  }
                }""").getAsJsonObject();
            c.tools.social.page = SocialPages.Page.PROFILE;
            c.tools.social.ranked = true;
            c.tools.social.details = SocialPages.Details.STATS;
            mc.setScreen(new SocialScreen(c.tools.social));
        });
        ctx.waitTicks(6);
        ctx.takeScreenshot(tag + "-06-stats-overview");

        ctx.runOnClient(mc -> {
            c.tools.social.details = SocialPages.Details.FANS;
            if (mc.screen instanceof SocialScreen ss) ss.refresh();
        });
        ctx.waitTicks(6);
        ctx.takeScreenshot(tag + "-07-stats-fans");

        ctx.runOnClient(mc -> {
            c.tools.social.details = SocialPages.Details.RECENT;
            if (mc.screen instanceof SocialScreen ss) ss.refresh();
        });
        ctx.waitTicks(6);
        ctx.takeScreenshot(tag + "-08-stats-recent");

        // 6. Create room panel (Guobiao & Sichuan)
        ctx.runOnClient(mc -> {
            c.preset = "beginner";
            c.settings = c.defaults();
            c.show(SalasasaClient.Page.RULES);
        });
        ctx.waitTicks(6);
        ctx.takeScreenshot(tag + "-09-create-room-gb");

        ctx.runOnClient(mc -> {
            c.preset = "sichuan_exchange";
            c.settings = c.defaults();
            c.show(SalasasaClient.Page.RULES);
        });
        ctx.waitTicks(6);
        ctx.takeScreenshot(tag + "-10-create-room-sichuan");

        // 7 & 8. Connected lobby (Rooms prefab, Match prefab, Watch prefab, Friends)
        ctx.runOnClient(mc -> {
            c.rooms = JsonParser.parseString("""
                [
                  {"room_id":"101","room_name":"国标友谊赛","room_rule":"guobiao","sub_rule":"guobiao/standard","max_player":4,"host_user_id":1001,"player_list":[1001,1002,-1,-1],"ready_list":[1002],"seat_names":["东风","星野","",""],"is_game_running":false,"has_password":false},
                  {"room_id":"102","room_name":"雀魂立直半庄","room_rule":"riichi","sub_rule":"riichi/standard","max_player":4,"host_user_id":2001,"player_list":[2001,2002,2003,-1],"ready_list":[2002,2003],"seat_names":["北斗","千鹤","月见",""],"is_game_running":false,"has_password":true},
                  {"room_id":"103","room_name":"川麻换三张","room_rule":"sichuan","sub_rule":"sichuan/xuezhan_exchange","max_player":4,"host_user_id":3001,"player_list":[3001,3002,3003,3004],"ready_list":[3001,3002,3003,3004],"seat_names":["巴蜀","蓉城","锦官","天府"],"is_game_running":true,"has_password":false}
                ]""").getAsJsonArray();
            c.supported = true;
            c.lobbyTab = SalasasaClient.LobbyTab.ROOMS;
            c.show(SalasasaClient.Page.ROOMS);
        });
        ctx.waitTicks(6);
        ctx.takeScreenshot(tag + "-11-lobby-rooms");

        ctx.runOnClient(mc -> {
            c.ranked.queues = JsonParser.parseString("""
                {
                  "beginner_dongfeng":{"waiting":3,"playing":12},
                  "beginner_banzhuang":{"waiting":2,"playing":8},
                  "intermediate_banzhuang":{"waiting":1,"playing":16},
                  "advanced_quanzhuang":{"waiting":2,"playing":4},
                  "mcrpl_quanzhuang":{"waiting":1,"playing":8}
                }""").getAsJsonObject();
            c.ranked.group = "guobiao";
            c.ranked.joined.clear();
            c.ranked.joined.add("beginner_dongfeng");
            c.ranked.joined.add("intermediate_banzhuang");
            c.lobbyTab = SalasasaClient.LobbyTab.MATCH;
            c.update();
        });
        ctx.waitTicks(6);
        ctx.takeScreenshot(tag + "-12-lobby-match");

        ctx.runOnClient(mc -> {
            c.library.entries.clear();
            c.library.entries.add(JsonParser.parseString("""
                {"gamestate_id":"gm928410ab","room_type":"match","rule":"guobiao","sub_rule":"guobiao/standard","round_progress":"东三局","player1_name":"星野","player2_name":"北斗","player3_name":"千鹤","player4_name":"月见"}""").getAsJsonObject());
            c.library.entries.add(JsonParser.parseString("""
                {"gamestate_id":"gm773104cd","room_type":"custom","rule":"riichi","sub_rule":"riichi/standard","round_progress":"南一局","player1_name":"东风","player2_name":"西风","player3_name":"南风","player4_name":"北风"}""").getAsJsonObject());
            c.lobbyTab = SalasasaClient.LobbyTab.WATCH;
            c.update();
        });
        ctx.waitTicks(6);
        ctx.takeScreenshot(tag + "-13-lobby-watch");

        ctx.runOnClient(mc -> {
            c.lobbyTab = SalasasaClient.LobbyTab.FRIENDS;
            c.tools.social.lists.put(SocialPages.People.FRIENDS, JsonParser.parseString("""
                [
                  {"user_id":52001,"username":"东风","state":"in_game","gamestate_id":"g1"},
                  {"user_id":52002,"username":"星野","state":"online"},
                  {"user_id":52003,"username":"北斗","state":"offline"}
                ]""").getAsJsonArray());
            c.update();
        });
        ctx.waitTicks(6);
        ctx.takeScreenshot(tag + "-14-lobby-friends");
    }

    private static void runV3(ClientGameTestContext ctx, CaptureRoomService platform, String tag) {
        var c = SalasasaClient.INSTANCE;

        // v3-01: Relative SEWN pre-room seat lobby (self=东 at bottom, 南 right, 西 top, 北 left)
        ctx.runOnClient(mc -> {
            c.online = false;
            c.seat = JsonParser.parseString("""
                {
                  "created":false,"host":true,"myChair":2,"roster_revision":1,
                  "seats":[
                    {"name":"对家玩家","isHost":false},
                    {"name":"右家玩家","isHost":false},
                    {"name":"房主本人","isHost":true,"platformId":1234,"profileName":"房主本人"},
                    {"name":"左家玩家","isHost":false}
                  ]
                }""").getAsJsonObject();
            c.show(SalasasaClient.Page.SEAT);
        });
        ctx.waitTicks(6);
        ctx.takeScreenshot(tag + "-01-relative-seats");

        // v3-02: Local mode 2 big colored buttons (竞技模式 vs 休闲模式)
        ctx.runOnClient(mc -> {
            c.online = false;
            c.preset = "beginner";
            c.settings = cn.salasasa.platform.LobbyRules.tableConfig("beginner", new JsonObject());
            c.choosingLocalMode = true;
            c.show(SalasasaClient.Page.RULES);
        });
        ctx.waitTicks(6);
        ctx.takeScreenshot(tag + "-02-local-mode-picker");

        // v3-03: Local casual mode Create Room panel (emerald-teal theme + 休闲模式 badge + 切换模式)
        ctx.runOnClient(mc -> {
            c.choosingLocalMode = false;
            c.settings.addProperty("local_mode", "casual");
            c.settings.addProperty("roundTimerValue", 0);
            c.settings.addProperty("stepTimerValue", 0);
            c.show(SalasasaClient.Page.RULES);
        });
        ctx.waitTicks(6);
        ctx.takeScreenshot(tag + "-03-local-casual-rules");

        // v3-04: Local competitive mode Create Room panel (sapphire-gold theme + MCRPL + 指针提示 开启)
        ctx.runOnClient(mc -> {
            c.preset = "mcrpl";
            c.settings = cn.salasasa.platform.LobbyRules.tableConfig("mcrpl", new JsonObject());
            c.settings.addProperty("local_mode", "competitive");
            c.settings.addProperty("pointer_tips", true);
            c.choosingLocalMode = false;
            c.show(SalasasaClient.Page.RULES);
        });
        ctx.waitTicks(6);
        ctx.takeScreenshot(tag + "-04-local-comp-mcrpl");

        // v3-05: In-game HUD showing [陪打] tag, Sichuan [缺万/筒/索] tags, and single "吃" action button
        ctx.runOnClient(mc -> {
            HandViewMode.set(HandViewMode.RACK_FACING);
            var snap = CurrentWaitCapture.packet("sichuan", new int[]{11, 12, 13, 14, 15, 22, 23, 24, 33, 34, 35, 36, 37}, 13, false, false);
            var players = snap.getAsJsonObject("game_info").getAsJsonArray("players_info");
            players.get(0).getAsJsonObject().addProperty("missing_suit", "wan");
            players.get(1).getAsJsonObject().addProperty("missing_suit", "tong");
            players.get(2).getAsJsonObject().addProperty("missing_suit", "tiao");
            players.get(3).getAsJsonObject().addProperty("missing_suit", "wan");
            players.get(1).getAsJsonObject().add("tag_list", JsonParser.parseString("[\"peida\"]"));
            players.get(3).getAsJsonObject().add("tag_list", JsonParser.parseString("[\"peida\"]"));
            c.onGame(snap);
            var ask = new JsonObject();
            ask.addProperty("type", "gamestate/GB/ask_other_action");
            var info = new JsonObject();
            info.add("action_list", JsonParser.parseString("[\"chi_left\",\"chi_mid\",\"peng\",\"pass\"]"));
            info.addProperty("cut_tile", 13);
            info.addProperty("remain_time", 12);
            ask.add("ask_other_action_info", info);
            c.onGame(ask);
            c.update();
        });
        ctx.waitTicks(45);
        ctx.takeScreenshot(tag + "-05-peida-dingque-chi-hud");

        // v3-06: Riichi Hu settlement panel with 宝牌指示 + 里宝牌指示 + 番符点数 + 赤宝牌
        ctx.runOnClient(mc -> {
            var snap = CurrentWaitCapture.packet("riichi", new int[]{11, 12, 13, 22, 23, 24, 34, 105, 36, 37, 38, 39, 45}, 45, true, false);
            var game = snap.getAsJsonObject("game_info");
            game.add("dora_indicators", JsonParser.parseString("[14, 26]"));
            game.add("ura_dora_indicators", JsonParser.parseString("[31, 46]"));
            c.onGame(snap);
            var win = new JsonObject();
            win.addProperty("type", "gamestate/riichi/show_result");
            var res = new JsonObject();
            res.addProperty("hu_class", "hu_self");
            res.addProperty("hepai_player_index", 0);
            res.addProperty("hu_score", 2600);
            res.addProperty("han", 3);
            res.addProperty("fu", 40);
            res.addProperty("win_tile", 45);
            res.addProperty("is_zimo", true);
            res.addProperty("action_tick", 54);
            res.add("dora_indicators", JsonParser.parseString("[14, 26]"));
            res.add("ura_dora_indicators", JsonParser.parseString("[31, 46]"));
            res.add("hepai_player_hand", JsonParser.parseString("[11,12,13,22,23,24,34,105,36,37,38,39,45,45]"));
            res.add("hepai_player_combination_mask", JsonParser.parseString("[]"));
            res.add("hu_fan", JsonParser.parseString("[\"立直 1番\",\"门前清自摸和 1番\",\"赤宝牌 1番\"]"));
            res.add("player_to_score", JsonParser.parseString("{\"0\":30200,\"1\":23700,\"2\":22400,\"3\":23700}"));
            res.add("score_changes", JsonParser.parseString("{\"0\":5200,\"1\":-1300,\"2\":-2600,\"3\":-1300}"));
            win.add("show_result_info", res);
            c.onGame(win);
            c.update();
        });
        ctx.waitTicks(8);
        ctx.takeScreenshot(tag + "-06-riichi-hu-dora");

        // v3-07: Connected lobby Match tab with prominent "? 说明" button + rank-locked "段位不足" cards
        ctx.runOnClient(mc -> {
            c.board.clear();
            c.online = true;
            c.authenticate(SalasasaProtocol.register("qa@example.invalid", "玩家甲", "qatest12", "qatest12"));
        });
        ctx.waitFor(mc -> c.userId > 10);
        ctx.runOnClient(mc -> {
            c.ranked.setLoginInfo(JsonParser.parseString("{\"user_id\":1234,\"ratings\":{\"guobiao\":{\"rank_name\":\"三段\"}}}").getAsJsonObject());
            c.ranked.queues = JsonParser.parseString("""
                {
                  "beginner_dongfeng":{"waiting":3,"playing":12},
                  "beginner_banzhuang":{"waiting":2,"playing":8},
                  "intermediate_banzhuang":{"waiting":1,"playing":16},
                  "advanced_quanzhuang":{"waiting":2,"playing":4},
                  "mcrpl_quanzhuang":{"waiting":1,"playing":8}
                }""").getAsJsonObject();
            c.ranked.group = "guobiao";
            c.ranked.joined.clear();
            c.ranked.joined.add("beginner_dongfeng");
            c.lobbyTab = SalasasaClient.LobbyTab.MATCH;
            c.show(SalasasaClient.Page.ROOMS);
        });
        ctx.waitTicks(6);
        ctx.takeScreenshot(tag + "-07-match-tab-help-and-rank-lock");

        // v3-08: Opened MatchDescribeScreen ("? 说明" modal)
        ctx.runOnClient(mc -> mc.setScreen(new MatchDescribeScreen(mc.screen, "guobiao")));
        ctx.waitTicks(6);
        ctx.takeScreenshot(tag + "-08-match-describe-modal");
    }
}
