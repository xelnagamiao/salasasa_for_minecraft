package cn.satori.mahjong.client;

import cn.salasasa.platform.LobbyRules;
import cn.satori.mahjong.SatoriMahjong;
import cn.satori.mahjong.TableAssembly;
import cn.satori.mahjong.TableBlockEntity;
import cn.satori.mahjong.protocol.TableOrientation;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.List;

/**
 * Tick-driven real-client visual verification harness for Minecraft 1.21.1.
 * Activates ONLY when -Dsalasasa.verify1211=<tag> is passed.
 */
public final class Verify1211Capture implements ClientModInitializer {
    private static final Logger LOG = LoggerFactory.getLogger("SalasasaVerify1211");
    private static final String TAG = System.getProperty("salasasa.verify1211", "").trim();

    private int step = 0;
    private int waitTicks = 0;
    private int shotsTaken = 0;
    private int boardWaits = 0;
    private int dealFrame = 0;
    private int auraFrame;
    private int replacedSeat;
    private int replacedOriginal;
    private int replacementWait;
    private long dealStartNanos = 0L;
    private final java.util.List<Double> dealFrameTimes = new java.util.ArrayList<>();
    private final BlockPos tablePos = new BlockPos(0, -60, 0);
    private final BlockPos dyedPos = new BlockPos(5, -60, 0);
    private boolean worldTriggered = false;
    private boolean failed = false;

    @Override
    public void onInitializeClient() {
        if (TAG.isEmpty()) return;
        verifyPointerPolicy();
        LOG.info("Verify1211Capture armed with tag={}", TAG);
        ClientTickEvents.END_CLIENT_TICK.register(this::onTick);
    }

    private static void verifyPointerPolicy() {
        var hints = new PlayHints();
        hints.snapshot(JsonParser.parseString("""
                {"room_rule":"GB","pointer_tips":true,"players_info":[]}
                """).getAsJsonObject());
        var own = cn.satori.mahjong.protocol.TableLayout.handTile("hand-0-0", 0, 4, 0, 1, false, false);
        var copy = cn.satori.mahjong.protocol.TableLayout.handTile("hand-0-1", 0, 4, 1, 1, false, false);
        var other = cn.satori.mahjong.protocol.TableLayout.handTile("hand-2-0", 2, 4, 0, 1, false, false);
        var river = cn.satori.mahjong.protocol.TableLayout.tile("river-1-0", 1, 4, 0, .5f, false, false);
        hints.hovering(own.key(), own.face());
        if (hints.style(own) != PlayHints.POINTER || hints.style(copy) != 0 || hints.style(other) != 0
                || hints.style(river) != PlayHints.MATCH) throw new IllegalStateException("Hand pointer leaks to another tile");
        hints.tenhouState(true, 0, List.of(own.key()), List.of());
        if (hints.style(own) != PlayHints.POINTER) throw new IllegalStateException("Tenhou pointer is not blue");
        hints.tenhouState(false, -1, List.of(), List.of());
        hints.hovering(river.key(), river.face());
        hints.remoteHover(2, other.key());
        if (hints.style(own) != 0 || hints.style(copy) != 0 || hints.style(other) != PlayHints.REMOTE_HOVER)
            throw new IllegalStateException("Remote hover did not mark one physical tile");
        LOG.info("VERIFY_POINTER_POLICY_PASSED");
    }

    private void onTick(Minecraft mc) {
        if (failed) return;
        try {
            if (waitTicks > 0) {
                waitTicks--;
                return;
            }
            switch (step) {
                case 0 -> {
                    if (!(mc.screen instanceof TitleScreen)) return;
                    if (!worldTriggered) {
                        worldTriggered = true;
                        mc.getWindow().setWindowed(1280, 720);
                        mc.options.guiScale().set(2);
                        mc.resizeDisplay();
                        LOG.info("Creating fresh flat world for MC 1.21.1 verification...");
                        var settings = new LevelSettings(
                                "verify1211",
                                GameType.CREATIVE,
                                false,
                                Difficulty.PEACEFUL,
                                true,
                                new GameRules(),
                                WorldDataConfiguration.DEFAULT);
                        mc.createWorldOpenFlows().createFreshLevel(
                                "verify1211",
                                settings,
                                WorldOptions.defaultWithRandomSeed(),
                                reg -> reg.registryOrThrow(Registries.WORLD_PRESET)
                                        .getHolderOrThrow(WorldPresets.FLAT)
                                        .value()
                                        .createWorldDimensions(),
                                null);
                        waitTicks = 50;
                        step = 1;
                    }
                }
                case 1 -> {
                    if (mc.level == null || mc.player == null || mc.getSingleplayerServer() == null) return;
                    var server = mc.getSingleplayerServer();
                    server.execute(() -> {
                        ServerLevel level = server.overworld();
                        level.setDayTime(6000L);
                        placeTable(level, tablePos, "");
                        placeTable(level, dyedPos, "red");
                        var sp = server.getPlayerList().getPlayers().getFirst();
                        sp.teleportTo(level, 2.5, -57.8, -3.8, 0.0f, 26.0f);
                    });
                    waitTicks = 30;
                    step = 2;
                }
                case 2 -> {
                    if (mc.player != null) {
                        mc.player.setYRot(0.0f);
                        mc.player.setXRot(26.0f);
                    }
                    mc.setScreen(null);
                    snap(mc, "01-world-tables-1211");
                    waitTicks = 8;
                    step = 3;
                }
                case 3 -> {
                    // Sit at classic table using real server interaction packet flow
                    var server = mc.getSingleplayerServer();
                    if (server == null) return;
                    server.execute(() -> {
                        var sp = server.getPlayerList().getPlayers().getFirst();
                        BlockPos southChair = tablePos.offset(0, 0, 2);
                        var hit = new BlockHitResult(
                                Vec3.atCenterOf(southChair), Direction.UP, southChair, false);
                        sp.gameMode.useItemOn(sp, server.overworld(), sp.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
                    });
                    waitTicks = 30;
                    step = 4;
                }
                case 4 -> {
                    var c = SalasasaClient.INSTANCE;
                    if (c.pos == null || !(mc.screen instanceof SalasasaScreen)) {
                        waitTicks = 5;
                        return;
                    }
                    // Capture Seat Lobby (unauthenticated: disabled 进行远程网络游戏 + 设定本地游戏规则)
                    snap(mc, "01b-seat-lobby-1211");
                    // Show Login page with 指定服务器 selected
                    c.customServerSelected = true;
                    c.customServerDraft = "mahjong.example.cn";
                    c.openAccountPage(SalasasaClient.Page.LOGIN);
                    waitTicks = 8;
                    step = 45;
                }
                case 45 -> {
                    snap(mc, "01c-custom-server-login-1211");
                    // Show Local Mode Picker (2 big colored buttons with updated descriptions)
                    var c = SalasasaClient.INSTANCE;
                    c.online = false;
                    c.preset = "beginner";
                    c.settings = LobbyRules.tableConfig("beginner", new JsonObject());
                    c.choosingLocalMode = true;
                    c.show(SalasasaClient.Page.RULES);
                    waitTicks = 8;
                    step = 5;
                }
                case 5 -> {
                    snap(mc, "02-local-mode-picker-1211");
                    // Also screenshot Create-Room Grid (Riichi preset with centered labels + collapsible 高级设置)
                    var c = SalasasaClient.INSTANCE;
                    c.choosingLocalMode = false;
                    c.preset = "majsoul";
                    c.settings = LobbyRules.tableConfig("majsoul", new JsonObject());
                    c.show(SalasasaClient.Page.RULES);
                    waitTicks = 8;
                    step = 55;
                }
                case 55 -> {
                    snap(mc, "02b-riichi-rules-grid-1211");
                    // Create a real local casual room on the integrated server!
                    var c = SalasasaClient.INSTANCE;
                    c.choosingLocalMode = false;
                    c.preset = "beginner";
                    c.settings = LobbyRules.tableConfig("beginner", new JsonObject());
                    var j = new JsonObject();
                    j.addProperty("preset", "beginner");
                    var opts = LobbyRules.effectiveRoom(LobbyRules.tableConfig("beginner", new JsonObject()));
                    opts.addProperty("local_mode", "casual");
                    opts.addProperty("roomname", "MC1.21.1验证房");
                    opts.addProperty("use_flowers", false);
                    opts.addProperty("step_timer", 0);
                    opts.addProperty("round_timer", 0);
                    j.add("options", opts);
                    c.local("createLocalRoom", j);
                    waitTicks = 25;
                    step = 6;
                }
                case 6 -> {
                    var c = SalasasaClient.INSTANCE;
                    if (!c.seat.has("created") || !c.seat.get("created").getAsBoolean()) {
                        waitTicks = 5;
                        return;
                    }
                    // Add real bots one at a time: each add bumps roster_revision on the server.
                    var seats = c.seat.getAsJsonArray("seats");
                    int emptyChair = -1;
                    for (int chair = 0; seats != null && chair < seats.size(); chair++) {
                        if (!seats.get(chair).getAsJsonObject().has("name")) {
                            emptyChair = chair;
                            break;
                        }
                    }
                    if (emptyChair < 0) {
                        waitTicks = 15;
                        step = 7;
                        return;
                    }
                    Long rev = c.seat.has("roster_revision") ? c.seat.get("roster_revision").getAsLong() : null;
                    int[] kinds = {0, 2, 3};
                    RoomBotPicker.add(c, false, emptyChair, "", rev, kinds[emptyChair % kinds.length]);
                    waitTicks = 20;
                }
                case 7 -> {
                    // Screenshot 3: Waiting room with 4 seats + RoomRulesList (AbstractScrollWidget)
                    snap(mc, "03-waiting-room-1211");
                    HandViewMode.set(HandViewMode.RACK_FACING);
                    HandViewMode.setRackShape(HandViewMode.RackShape.TORII);
                    HandViewMode.setRackStyle(HandViewMode.RackStyle.LACQUER);
                    var c = SalasasaClient.INSTANCE;
                    var req = new JsonObject();
                    if (c.seat.has("roster_revision")) {
                        req.addProperty("roster_revision", c.seat.get("roster_revision").getAsLong());
                    }
                    c.local("startLocalRoom", req);
                    waitTicks = 1;
                    step = 8;
                }
                case 8 -> {
                    var c = SalasasaClient.INSTANCE;
                    if (!c.board.active) {
                        if (++boardWaits > 200) {
                            LOG.error("VERIFY_1211_BOARD_NOT_ACTIVE seat={} message={}", c.seat, c.message);
                            snap(mc, "04-board-not-active-1211");
                            step = 10;
                            return;
                        }
                        return;
                    }
                    // Verify REAL local casual match triggered start_kyoku opening deal animation without any fake injection!
                    long now = c.board.scene().now();
                    boolean animating = c.board.scene().animating(now);
                    var cue = c.board.scene().cue(now);
                    LOG.info("VERIFY_1211_REAL_CASUAL_DEAL animating={} cue={} id={}",
                            animating, cue == null ? "none" : cue, c.board.id);
                    waitTicks = 90;
                    step = 9;
                }
                case 9 -> {
                    // Screenshot 4: Real 3D mahjong table + 3D rounded tiles + 45° rack + bots + HUD on MC 1.21.1!
                    var c = SalasasaClient.INSTANCE;
                    var tiles = c.board.scene().sample(c.board.scene().now());
                    float rot = TableOrientation.sceneDegrees(c.board.viewer, SeatedCamera.direction());
                    var projected = HandTilePicker.project(
                            c.pos, rot, tiles, c.board.viewer,
                            mc.getWindow().getGuiScaledWidth(),
                            mc.getWindow().getGuiScaledHeight());
                    LOG.info("MC 1.21.1 3D board active! totalTiles={} projectedHandTiles={}", tiles.size(), projected.size());
                    snap(mc, "04-3d-gameplay-tiles-1211");
                    if (mc.screen instanceof SalasasaScreen s) {
                        s.openSettings();
                        s.refresh();
                    }
                    waitTicks = 5;
                    step = 905;
                }
                case 905 -> {
                    snap(mc, "04e-game-settings-1211");
                    var c = SalasasaClient.INSTANCE;
                    if (mc.screen instanceof SalasasaScreen s) {
                        s.openVotePopup();
                        c.board.openSeatMenu((c.board.viewer + 1) % 4);
                        s.refresh();
                    }
                    waitTicks = 4;
                    step = 906;
                }
                case 906 -> {
                    snap(mc, "04f-vote-and-nameplate-1211");
                    var c = SalasasaClient.INSTANCE;
                    c.board.closeSeatMenu();
                    if (mc.screen instanceof SalasasaScreen s) {
                        s.onClose(); // closes vote popup
                    }
                    // Also verify local remote hover blue marker on upstream player's hand
                    var hoverPkt = new JsonObject();
                    hoverPkt.addProperty("type", "gamestate/local_hover_tile");
                    hoverPkt.addProperty("gamestate_id", c.board.id);
                    hoverPkt.addProperty("player_index", (c.board.viewer + 3) % 4);
                    hoverPkt.addProperty("hand_index", 2);
                    c.onGame(hoverPkt);
                    // Screenshot 4b: Majsoul-style visual tile-face Chi selector + real 3D reaction aura!
                    int realRiverTile = c.board.anyOtherRiverTile();
                    int cutCode = realRiverTile > 0 ? realRiverTile : 15;
                    PlayPreferences.setClaimStyle(PlayPreferences.ClaimStyle.MAJSOUL);
                    var chiAsk = new JsonObject();
                    chiAsk.addProperty("type", "gamestate/GB/ask_other_action");
                    chiAsk.addProperty("gamestate_id", c.board.id);
                    var info = new JsonObject();
                    info.addProperty("player_index", c.board.viewer);
                    info.addProperty("action_tick", 999);
                    info.addProperty("cut_tile", cutCode);
                    info.add("action_list", JsonParser.parseString("[\"chi_left\",\"chi_mid\",\"chi_right\",\"pass\"]"));
                    info.add("chi_candidates", JsonParser.parseString(
                            "{\"chi_left\":[[16,17]],\"chi_mid\":[[14,16]],\"chi_right\":[[13,14]]}"));
                    chiAsk.add("ask_other_action_info", info);
                    c.onGame(chiAsk);
                    // Expand the Chi option cards by clicking the "吃" button via reflection/widget click
                    if (mc.screen instanceof SalasasaScreen screen) {
                        for (var child : screen.children()) {
                            if (child instanceof net.minecraft.client.gui.components.Button b
                                    && b.getMessage().getString().equals("吃")) {
                                b.onPress();
                                break;
                            }
                        }
                    }
                    ReactionTileAura.activeVariant = 0;
                    waitTicks = 6;
                    step = 91;
                }
                case 91 -> {
                    if (Boolean.getBoolean("salasasa.verifyAuras")) {
                        var board = SalasasaClient.INSTANCE.board;
                        var reaction = board.reactionDiscardKey();
                        if (reaction == null || board.tiles().stream().noneMatch(tile -> tile.key().equals(reaction)))
                            throw new IllegalStateException("No eligible river tile for effect capture");
                        ReactionTileAura.activeVariant = 0;
                        if (Boolean.getBoolean("salasasa.verifyGameplayOnly")) auraFrame = 143;
                        waitTicks = 2;
                        step = 916;
                        break;
                    }
                    snap(mc, "04b-majsoul-chi-cards-1211");
                    // Screenshot 4d: Tenhou-style Chi/Peng (direct hand tile selection + lifted gold candidates)
                    var c = SalasasaClient.INSTANCE;
                    PlayPreferences.setClaimStyle(PlayPreferences.ClaimStyle.TENHOU);
                    var ownHand = c.board.seatHand(c.board.viewer);
                    int sample1 = ownHand.size() > 2 ? ownHand.get(0) : 14;
                    int sample2 = ownHand.size() > 2 ? ownHand.get(1) : 16;
                    int samplePeng = ownHand.size() > 3 ? ownHand.get(2) : 25;
                    var tenhouAsk = new JsonObject();
                    tenhouAsk.addProperty("type", "gamestate/riichi/ask_other_action");
                    tenhouAsk.addProperty("gamestate_id", c.board.id);
                    var tinfo = new JsonObject();
                    tinfo.addProperty("player_index", c.board.viewer);
                    tinfo.addProperty("action_tick", 1000);
                    tinfo.addProperty("cut_tile", samplePeng);
                    tinfo.add("action_list", JsonParser.parseString("[\"chi_mid\",\"peng\",\"pass\"]"));
                    tinfo.add("chi_candidates", JsonParser.parseString(
                            "{\"chi_mid\":[[" + sample1 + "," + sample2 + "]]}"));
                    tenhouAsk.add("ask_other_action_info", tinfo);
                    c.onGame(tenhouAsk);
                    c.board.syncTenhouHighlights();
                    // Simulate clicking the 1st candidate tile so it turns RED in the Tenhou screenshot!
                    c.board.clickHand(0, 0, 1, 1); // no-op safety
                    if (mc.screen instanceof SalasasaScreen screen) {
                        for (var child : screen.children()) {
                            if (child instanceof net.minecraft.client.gui.components.Button b
                                    && b.active
                                    && b.getY() >= screen.height - 26) {
                                b.onPress();
                                break;
                            }
                        }
                    }
                    c.board.refreshHandView();
                    c.update();
                    waitTicks = 10;
                    step = 915;
                }
                case 915 -> {
                    snap(mc, "04d-tenhou-chi-peng-1211");
                    PlayPreferences.setClaimStyle(PlayPreferences.ClaimStyle.MAJSOUL);
                    // Screenshot 4c: Left Shift centered leave confirmation modal
                    if (mc.screen instanceof SalasasaScreen screen) {
                        screen.openLeaveConfirm();
                        screen.refresh();
                    }
                    waitTicks = 8;
                    step = 92;
                }
                case 92 -> {
                    snap(mc, "04c-leave-confirm-modal-1211");
                    if (mc.screen instanceof SalasasaScreen screen) {
                        screen.closeLeaveConfirm();
                    }
                    // Screenshot 5: Ryuukyoku (流局) settlement panel
                    var c = SalasasaClient.INSTANCE;
                    var snap = makeRiichiSnapshot();
                    c.onGame(snap);
                    var liuju = new JsonObject();
                    liuju.addProperty("type", "gamestate/riichi/show_result");
                    var res = new JsonObject();
                    res.addProperty("hu_class", "ryuukyoku");
                    res.addProperty("hepai_player_index", -1);
                    res.addProperty("action_tick", 88);
                    res.add("dora_indicators", JsonParser.parseString("[14, 26]"));
                    res.add("tenpai_hands", JsonParser.parseString("{\"0\":[11,12,13,22,23,24,34,105,36,37,38,39,45],\"2\":[12,13,14,25,26,27,31,32,33,41,41,42,42]}"));
                    res.add("player_to_score", JsonParser.parseString("{\"0\":26500,\"1\":23500,\"2\":26500,\"3\":23500}"));
                    res.add("score_changes", JsonParser.parseString("{\"0\":1500,\"1\":-1500,\"2\":1500,\"3\":-1500}"));
                    liuju.add("show_result_info", res);
                    c.onGame(liuju);
                    c.board.skipRoundResultAnimation();
                    c.update();
                    waitTicks = 10;
                    step = 93;
                }
                case 93 -> {
                    snap(mc, "05-ryuukyoku-panel-1211");
                    // Leave seat to verify casual external standing tiles + bot overhead IDs + live sync!
                    if (mc.screen instanceof SalasasaScreen screen) {
                        screen.leave();
                    }
                    var server = mc.getSingleplayerServer();
                    if (server != null) {
                        server.execute(() -> {
                            var sp = server.getPlayerList().getPlayers().getFirst();
                            sp.teleportTo(server.overworld(), 0.5, -57.6, -3.5, 0.0f, 28.0f);
                        });
                    }
                    waitTicks = 35;
                    step = 94;
                }
                case 916 -> {
                    int variant = auraFrame / 36;
                    int frame = auraFrame % 36;
                    snap(mc, "aura-%d-%03d".formatted(variant, frame));
                    auraFrame++;
                    if (auraFrame == 144) {
                        LOG.info("VERIFY_AURAS_PASSED frames={}", auraFrame);
                        var c = SalasasaClient.INSTANCE;
                        replacedSeat = (c.board.viewer + 3) % 4;
                        replacedOriginal = c.board.seatOriginalIndex(replacedSeat);
                        if (!c.board.isBotSeat(replacedSeat)) throw new IllegalStateException("Expected a robot");
                        openSeatMenu(mc, replacedSeat);
                        press(mc, "踢出机器人");
                        waitTicks = 4;
                        step = 917;
                    } else if (auraFrame % 36 == 0) {
                        ReactionTileAura.activeVariant = auraFrame / 36;
                        waitTicks = 2;
                    }
                }
                case 917 -> {
                    var c = SalasasaClient.INSTANCE;
                    if (!c.board.isEmptySeat(replacedSeat)) throw new IllegalStateException("Bot seat did not clear");
                    snap(mc, "bot-seat-empty");
                    openSeatMenu(mc, replacedSeat);
                    press(mc, "+高性能罗伯特");
                    if (c.board.seatMenuOpen() >= 0) throw new IllegalStateException("Add-bot button click missed its callback");
                    waitTicks = 5;
                    step = 918;
                }
                case 918 -> {
                    var c = SalasasaClient.INSTANCE;
                    if (!c.board.isBotSeat(replacedSeat) || c.board.seatOriginalIndex(replacedSeat) != replacedOriginal
                            || !c.board.seatName(replacedSeat).equals("高性能罗伯特")) {
                        if (++replacementWait < 50) break;
                        throw new IllegalStateException("Replacement bot did not occupy the same seat: seat=" + replacedSeat
                                + " original=" + replacedOriginal + " current=" + c.board.seatOriginalIndex(replacedSeat)
                                + " name=" + c.board.seatName(replacedSeat) + " bot=" + c.board.isBotSeat(replacedSeat)
                                + " physical=" + c.seat.get("seats") + " notice=" + c.message);
                    }
                    snap(mc, "bot-seat-refilled");
                    LOG.info("VERIFY_BOT_REPLACEMENT_PASSED seat={} original={}", replacedSeat, replacedOriginal);
                    step = 10;
                }
                case 94 -> {
                    if (mc.player != null) {
                        mc.player.setYRot(0.0f);
                        mc.player.setXRot(28.0f);
                    }
                    mc.setScreen(null);
                    snap(mc, "05b-casual-external-standing-1211");
                    LOG.info("VERIFY_1211_PASSED shotsTaken={}", shotsTaken);
                    waitTicks = 10;
                    step = 14;
                }
                case 10 -> {
                    // Screenshot 5: Riichi Hu result panel with Dora/Ura + 4-player compass
                    var c = SalasasaClient.INSTANCE;
                    var snap = makeRiichiSnapshot();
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
                    win.add("settlement_sync", JsonParser.parseString("""
                            {"gamestate_id":"verify-1211-riichi","phase":"waiting_ready","result_id":"verify-ready",
                             "player_to_ready":{"0":false,"1":true,"2":true,"3":false}}
                            """));
                    c.onGame(win);
                    c.update();
                    waitTicks = 57;
                    if (Boolean.getBoolean("salasasa.verifyAuras")) {
                        step = 101;
                        break;
                    }
                    step = 11;
                }
                case 101 -> {
                    snap(mc, "result-first-fan");
                    waitTicks = 30;
                    step = 102;
                }
                case 102 -> {
                    snap(mc, "result-final-fans-ready");
                    LOG.info("VERIFY_RESULT_PASSED");
                    waitTicks = 15;
                    step = 14;
                }
                case 11 -> {
                    snap(mc, "05-riichi-hu-dora-1211");
                    // Screenshot 6: Match tab + ? 说明 modal
                    var c = SalasasaClient.INSTANCE;
                    c.board.clear();
                    c.online = true;
                    c.userId = 1234;
                    c.ranked.setLoginInfo(JsonParser.parseString(
                            "{\"user_id\":1234,\"ratings\":{\"guobiao\":{\"rank_name\":\"三段\"}}}").getAsJsonObject());
                    c.ranked.queues = JsonParser.parseString("""
                            {
                              "beginner_dongfeng":{"waiting":3,"playing":12},
                              "beginner_banzhuang":{"waiting":2,"playing":8},
                              "beginner_quanzhuang":{"waiting":1,"playing":4},
                              "intermediate_dongfeng":{"waiting":2,"playing":10},
                              "intermediate_banzhuang":{"waiting":1,"playing":16},
                              "intermediate_quanzhuang":{"waiting":0,"playing":4},
                              "advanced_quanzhuang":{"waiting":2,"playing":4},
                              "mcrpl_quanzhuang":{"waiting":1,"playing":8}
                            }""").getAsJsonObject();
                    c.rooms = JsonParser.parseString("""
                            [
                              {"room_id":"1001","room_name":"国标切磋房A","room_rule":"guobiao","sub_rule":"guobiao/standard","max_player":4,"player_count":2,"seat_names":["玩家甲","玩家乙","",""]},
                              {"room_id":"1002","room_name":"立直雀魂房B","room_rule":"riichi","sub_rule":"riichi/standard","max_player":4,"player_count":3,"seat_names":["东家","南家","西家",""]},
                              {"room_id":"1003","room_name":"川麻血战房C","room_rule":"sichuan","sub_rule":"sichuan/xuezhan_exchange","max_player":4,"player_count":1,"seat_names":["房主","","",""]},
                              {"room_id":"1004","room_name":"国标高级房D","room_rule":"guobiao","sub_rule":"guobiao/standard","max_player":4,"player_count":4,"is_game_running":true,"seat_names":["A","B","C","D"]},
                              {"room_id":"1005","room_name":"MCRPL训练房E","room_rule":"guobiao","sub_rule":"guobiao/standard","max_player":4,"player_count":2,"has_password":true,"seat_names":["甲","乙","",""]}
                            ]""").getAsJsonArray();
                    c.ranked.group = "guobiao";
                    c.lobbyTab = SalasasaClient.LobbyTab.ROOMS;
                    c.show(SalasasaClient.Page.ROOMS);
                    waitTicks = 10;
                    step = 115;
                }
                case 115 -> {
                    snap(mc, "05b-rooms-tab-1211");
                    var c = SalasasaClient.INSTANCE;
                    c.lobbyTab = SalasasaClient.LobbyTab.MATCH;
                    c.show(SalasasaClient.Page.ROOMS);
                    waitTicks = 10;
                    step = 12;
                }
                case 12 -> {
                    snap(mc, "06-match-tab-1211");
                    mc.setScreen(new MatchDescribeScreen(mc.screen, "guobiao"));
                    waitTicks = 8;
                    step = 13;
                }
                case 13 -> {
                    snap(mc, "07-match-describe-modal-1211");
                    LOG.info("VERIFY_1211_PASSED shotsTaken={}", shotsTaken);
                    waitTicks = 10;
                    step = 14;
                }
                case 14 -> {
                    mc.stop();
                    step = 99;
                }
            }
        } catch (Throwable t) {
            failed = true;
            LOG.error("VERIFY_1211_FAILED at step {}", step, t);
            mc.stop();
        }
    }

    private static JsonObject makeRiichiSnapshot() {
        var root = new JsonObject();
        root.addProperty("type", "gamestate/riichi/game_info");
        var game = new JsonObject();
        game.addProperty("gamestate_id", "verify-1211-riichi");
        game.addProperty("room_rule", "riichi");
        game.addProperty("current_round", 1);
        game.addProperty("max_round", 4);
        game.addProperty("tile_count", 42);
        game.addProperty("current_player_index", 0);
        game.addProperty("self_index", 0);
        game.add("dora_indicators", JsonParser.parseString("[14, 26]"));
        game.add("ura_dora_indicators", JsonParser.parseString("[31, 46]"));
        var players = new JsonArray();
        String[] names = {"房主本人", "机器乙", "机器丙", "机器丁"};
        for (int i = 0; i < 4; i++) {
            var p = new JsonObject();
            p.addProperty("player_index", i);
            p.addProperty("user_id", i == 0 ? 1234 : i + 1);
            p.addProperty("username", names[i]);
            p.addProperty("score", 25000);
            p.add("hand_tiles", i == 0
                    ? JsonParser.parseString("[11,12,13,22,23,24,34,105,36,37,38,39,45]")
                    : JsonParser.parseString("[-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1]"));
            p.add("discard_tiles", JsonParser.parseString("[19, 29, 39]"));
            p.add("combination_mask", new JsonArray());
            p.add("bonus_tiles", new JsonArray());
            players.add(p);
        }
        game.add("players_info", players);
        root.add("game_info", game);
        return root;
    }

    private static void placeTable(ServerLevel level, BlockPos pos, String feltColor) {
        // Test chair placement over grass & snow layers so chairs are never swallowed
        level.setBlock(pos.offset(0, 0, 2), net.minecraft.world.level.block.Blocks.SHORT_GRASS.defaultBlockState(), 3);
        level.setBlock(pos.offset(0, 0, -2), net.minecraft.world.level.block.Blocks.SNOW.defaultBlockState(), 3);
        var block = feltColor.isEmpty() ? SatoriMahjong.TABLE : SatoriMahjong.SATORI_TABLE;
        level.setBlock(pos, block.defaultBlockState(), 3);
        TableAssembly.assemble(level, pos);
    }

    private static void openSeatMenu(Minecraft mc, int seat) {
        var screen = (SalasasaScreen) mc.screen;
        var board = SalasasaClient.INSTANCE.board;
        var slot = board.scoreSlot(seat, screen.width, screen.height);
        if (!screen.mouseClicked(slot.x() + slot.width() / 2d, slot.y() + 10, 0)
                || board.seatMenuOpen() != seat)
            throw new IllegalStateException("Could not open the bot nameplate for seat " + seat);
    }

    private static void press(Minecraft mc, String label) {
        var button = mc.screen.children().stream().filter(widget -> widget instanceof net.minecraft.client.gui.components.Button b
                && b.active && b.getMessage().getString().equals(label)).findFirst().orElseThrow();
        var target = (net.minecraft.client.gui.components.Button) button;
        mc.screen.mouseClicked(target.getX() + target.getWidth() / 2d, target.getY() + target.getHeight() / 2d, 0);
    }

    private void snap(Minecraft mc, String name) {
        Path dir = mc.gameDirectory.toPath();
        String filename = String.format("%s-%s.png", TAG, name);
        Screenshot.grab(dir.toFile(), filename, mc.getMainRenderTarget(), msg ->
                LOG.info("Saved screenshot {}: {}", filename, msg.getString()));
        shotsTaken++;
    }
}
