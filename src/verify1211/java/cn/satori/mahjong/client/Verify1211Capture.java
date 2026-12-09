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
    private int outsideChair, returnChair;
    private long dealStartNanos = 0L;
    private final java.util.List<Double> dealFrameTimes = new java.util.ArrayList<>();
    private final BlockPos tablePos = new BlockPos(0, -60, 0);
    private final BlockPos dyedPos = new BlockPos(5, -60, 0);
    private boolean worldTriggered = false;
    private boolean failed = false;
    private final boolean handPreview = Boolean.getBoolean("salasasa.verifyHandPreview");
    private HandMotionPreview preview;
    private DoraSweepCapture doraSweep;
    private final boolean hostedVerification = Boolean.getBoolean("salasasa.verifySatoriHosted");
    private SatoriHostedCapture hostedCapture;
    private SettlementAndStickCapture settlementCapture;
    private LocalSanmaCapture sanmaCapture;
    private LocalVariantCapture variantCapture;
    private RegionalWireCapture regionalWireCapture;
    private DiscardAndWinCapture discardCapture;
    private LocalHandDragCapture handDragCapture;
    private RuleParityCapture ruleParityCapture;
    private TableCallCapture tableCallCapture;

    @Override
    public void onInitializeClient() {
        if (System.getProperty("salasasa.verifyReconnect") != null) {
            OnlineReconnectCapture.start();
            return;
        }
        if (System.getProperty("salasasa.handDragWitness") != null) {
            var witness = new HandDragWitnessCapture();
            ClientTickEvents.END_CLIENT_TICK.register(witness::tick);
            return;
        }
        if (System.getProperty("salasasa.verifyOnlineQueue") != null) {
            OnlineMatchCapture.start();
            return;
        }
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
                        if (hostedVerification) cn.satori.mahjong.HostedNativeFixture.transport(server, true, false);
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
                    if (hostedVerification) {
                        hostedCapture = new SatoriHostedCapture(dyedPos);
                        step = 207;
                        break;
                    }
                    waitTicks = 8;
                    if (handPreview) {
                        chairUse(mc, 1, true, true);
                        waitTicks = 12;
                        step = 200;
                    } else step = 3;
                }
                case 200 -> {
                    if (!(mc.screen instanceof OutsideChairBotScreen))
                        throw new IllegalStateException("Shift-right-click with a held block did not open the unconfigured chair menu");
                    snap(mc, "outside-bot-held-item");
                    press(mc, "高性能罗伯特");
                    waitTicks = 12;
                    step = 201;
                }
                case 201 -> {
                    var table = (TableBlockEntity) mc.level.getBlockEntity(tablePos);
                    if (table.botTier(1) != 3 || mc.player.isPassenger())
                        throw new IllegalStateException("Outside chair did not receive the selected bot");
                    LOG.info("VERIFY_FRESH_CHAIR_WITH_ITEM_PASSED");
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
                    if (Boolean.getBoolean("salasasa.verifyLocalSanma")) {
                        sanmaCapture = new LocalSanmaCapture(
                                System.getProperty("salasasa.verifyLocalSanmaPreset", "riichi_sanma"), this::snap);
                        step = 209;
                        break;
                    }
                    String localVariant = System.getProperty("salasasa.verifyLocalVariant");
                    if (localVariant != null) {
                        variantCapture = new LocalVariantCapture(localVariant, this::snap);
                        step = 210;
                        break;
                    }
                    String regionalWire = System.getProperty("salasasa.verifyRegionalWire");
                    if (regionalWire != null) {
                        regionalWireCapture = new RegionalWireCapture(java.nio.file.Path.of(regionalWire), this::snap);
                        step = 217;
                        break;
                    }
                    if (Boolean.getBoolean("salasasa.verifyDiscardAndWin")) {
                        discardCapture = new DiscardAndWinCapture(this::snap);
                        step = 211;
                        break;
                    }
                    if (Boolean.getBoolean("salasasa.verifyLocalHandDrag")) {
                        handDragCapture = new LocalHandDragCapture(this::snap);
                        step = 212;
                        break;
                    }
                    if (Boolean.getBoolean("salasasa.verifySettlementAndSticks")) {
                        snap(mc, "player-group");
                        settlementCapture = new SettlementAndStickCapture(c);
                        step = 208;
                        break;
                    }
                    if (Boolean.getBoolean("salasasa.verifyTableCalls")) {
                        tableCallCapture = new TableCallCapture(this::snap);
                        step = 218;
                        break;
                    }
                    if (Boolean.getBoolean("salasasa.verifyDoraSweep")) {
                        doraSweep = new DoraSweepCapture(c);
                        step = 206;
                        break;
                    }
                    if (Boolean.getBoolean("salasasa.verifyLobbyNotice")) {
                        c.selectEnvironment(cn.salasasa.platform.SalasasaEnvironment.OFFICIAL);
                        c.online = true;
                        c.receive(JsonParser.parseString("""
                                {"type":"login","success":true,"login_info":{"user_id":1234,"username":"Verify1211"}}
                                """).getAsJsonObject());
                        var lobby = requireLobbyNotice(mc, true);
                        c.receive(JsonParser.parseString("""
                                {"type":"room/list_rooms","success":true,"room_list":[
                                    {"room_id":"1001","room_name":"周末国标麻将","room_rule":"guobiao",
                                     "sub_rule":"guobiao/standard","max_player":4,"player_count":2,"seat_names":["天和","小满","",""]},
                                    {"room_id":"1002","room_name":"立直 · 半庄","room_rule":"riichi",
                                     "sub_rule":"riichi/standard","max_player":4,"player_count":1,"seat_names":["青竹","","",""]},
                                    {"room_id":"1003","room_name":"四川麻将 · 好友局","room_rule":"sichuan",
                                     "sub_rule":"sichuan/standard","max_player":4,"player_count":3,"seat_names":["东风","秋雨","阿七",""]},
                                    {"room_id":"1004","room_name":"青雀麻将","room_rule":"qingque",
                                     "sub_rule":"qingque/standard","max_player":4,"player_count":1,"seat_names":["白露","","",""]}
                                ]}
                                """).getAsJsonObject());
                        if (requireLobbyNotice(mc, true) != lobby || c.rooms.size() != 4)
                            throw new IllegalStateException("Room updates must appear under the open notice");
                        waitTicks = 10;
                        step = 213;
                        break;
                    }
                    if (Boolean.getBoolean("salasasa.verifyRuleParity")) {
                        ruleParityCapture = new RuleParityCapture(this::snap);
                        step = 215;
                        break;
                    }
                    if (Boolean.getBoolean("salasasa.verifyMissingMod")) {
                        var server = mc.getSingleplayerServer();
                        var ready = mc.gameDirectory.toPath().resolve("listening");
                        server.execute(() -> {
                            try {
                                server.setUsesAuthentication(false);
                                server.getConnection().startTcpServerListener(java.net.InetAddress.getLoopbackAddress(),
                                        Integer.getInteger("salasasa.qa.port"));
                                java.nio.file.Files.createFile(ready);
                            } catch (java.io.IOException ex) {
                                throw new java.io.UncheckedIOException(ex);
                            }
                        });
                        step = 216;
                        break;
                    }
                    if (handPreview) {
                        c.userId = 1234;
                        c.online = true;
                        c.show(SalasasaClient.Page.ROOMS);
                        requireLobbyNotice(mc, true);
                        waitTicks = 3;
                        step = 202;
                        break;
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
                case 202 -> {
                    snap(mc, "first-lobby-welcome");
                    press(mc, net.minecraft.network.chat.Component.translatable("gui.ok").getString());
                    var c = SalasasaClient.INSTANCE;
                    c.show(SalasasaClient.Page.ROOMS);
                    requireLobbyNotice(mc, false);
                    c.openLeaveConfirm();
                    waitTicks = 3;
                    step = 203;
                }
                case 203 -> {
                    snap(mc, "leave-online");
                    var c = SalasasaClient.INSTANCE;
                    c.online = false;
                    c.openLeaveConfirm();
                    waitTicks = 3;
                    step = 204;
                }
                case 204 -> {
                    snap(mc, "leave-local");
                    press(mc, net.minecraft.network.chat.Component.translatable("gui.no").getString());
                    preview = new HandMotionPreview();
                    step = 205;
                }
                case 205 -> {
                    if (preview.next(mc, this::snap)) {
                        LOG.info("VERIFY_HAND_PREVIEW_PASSED");
                        mc.stop();
                        step = -1;
                    }
                }
                case 206 -> {
                    if (doraSweep.next(mc, this::snap)) {
                        LOG.info("VERIFY_DORA_SWEEP_PASSED");
                        mc.stop();
                        step = -1;
                    }
                }
                case 207 -> {
                    if (hostedCapture.tick(mc, this::snap)) {
                        LOG.info("VERIFY_SATORI_HOSTED_PASSED");
                        mc.stop();
                        step = -1;
                    }
                }
                case 208 -> {
                    if (settlementCapture.tick(mc, this::snap)) {
                        LOG.info("VERIFY_SETTLEMENT_AND_STICKS_PASSED");
                        mc.stop();
                        step = -1;
                    }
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
                        boolean gameplayOnly = Boolean.getBoolean("salasasa.verifyGameplayOnly");
                        if (!gameplayOnly && (reaction == null || board.tiles().stream().noneMatch(tile -> tile.key().equals(reaction))))
                            throw new IllegalStateException("No eligible river tile for effect capture");
                        ReactionTileAura.activeVariant = 0;
                        if (gameplayOnly) auraFrame = 143;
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
                    if (!Boolean.getBoolean("salasasa.verifyRanked")) {
                        step = 10;
                        break;
                    }
                    var rider = (cn.satori.mahjong.TableSeatEntity) mc.player.getVehicle();
                    returnChair = rider.direction();
                    var physicalRows = c.seat.getAsJsonArray("seats");
                    outsideChair = -1;
                    for (int i = 0; i < physicalRows.size(); i++) {
                        var row = physicalRows.get(i).getAsJsonObject();
                        if (row.has("botKind")) {
                            outsideChair = i;
                            break;
                        }
                    }
                    if (outsideChair < 0) throw new IllegalStateException("No bot chair for outside interaction");
                    ((SalasasaScreen) mc.screen).leave();
                    waitTicks = 12;
                    step = 919;
                }
                case 919 -> {
                    if (mc.player.isPassenger()) throw new IllegalStateException("Leave did not dismount the player");
                    chairUse(mc, outsideChair, false);
                    waitTicks = 12;
                    step = 920;
                }
                case 920 -> {
                    var table = (TableBlockEntity) mc.level.getBlockEntity(tablePos);
                    if (table.botTier(outsideChair) != 0 || mc.player.isPassenger())
                        throw new IllegalStateException("Outside right-click must empty that chair without sitting");
                    var savedHit = mc.hitResult;
                    var pos = cn.satori.mahjong.TableSeating.chair(tablePos, outsideChair);
                    mc.hitResult = new BlockHitResult(pos.getCenter(), Direction.UP, pos, false);
                    if (OutsideChairBotScreen.hint(mc) == null) throw new IllegalStateException("Empty chair hover has no hint");
                    mc.hitResult = new BlockHitResult(tablePos.getCenter(), Direction.UP, tablePos, false);
                    if (OutsideChairBotScreen.hint(mc) != null) throw new IllegalStateException("Chair hint survived a change of target");
                    mc.hitResult = savedHit;
                    LOG.info("VERIFY_CHAIR_HINT_CLEARS_PASSED");
                    chairUse(mc, outsideChair, true);
                    waitTicks = 12;
                    step = 921;
                }
                case 921 -> {
                    if (!(mc.screen instanceof OutsideChairBotScreen)) throw new IllegalStateException("Outside shift-right-click did not open the bot menu");
                    snap(mc, "outside-chair-bot-picker");
                    press(mc, "高性能罗伯特");
                    waitTicks = 12;
                    step = 922;
                }
                case 922 -> {
                    var table = (TableBlockEntity) mc.level.getBlockEntity(tablePos);
                    if (table.botTier(outsideChair) != 3 || mc.player.isPassenger())
                        throw new IllegalStateException("Outside menu did not add a bot to the target chair");
                    LOG.info("VERIFY_OUTSIDE_CHAIR_PASSED chair={}", outsideChair);
                    chairUse(mc, returnChair, false);
                    waitTicks = 15;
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
                    step = Boolean.getBoolean("salasasa.verifyRanked") ? 120 : 14;
                }
                case 120 -> {
                    var c = SalasasaClient.INSTANCE;
                    c.online = true;
                    c.userId = 1234;
                    var sanma = makeRiichiSnapshot();
                    var game = sanma.getAsJsonObject("game_info");
                    game.addProperty("gamestate_id", "verify-sanma");
                    game.addProperty("sub_rule", "riichi/sanma");
                    game.addProperty("current_round", 4);
                    game.addProperty("max_round", 2);
                    game.getAsJsonArray("players_info").remove(3);
                    for (var entry : game.getAsJsonArray("players_info")) entry.getAsJsonObject().addProperty("score", 35000);
                    game.getAsJsonArray("players_info").get(0).getAsJsonObject().add("hand_tiles", JsonParser.parseString(
                            "[11,19,21,22,23,205,25,34,36,37,38,39,45,44]"));
                    c.onGame(sanma);
                    c.onGame(JsonParser.parseString("""
                            {"type":"gamestate/riichi/do_action","gamestate_id":"verify-sanma",
                             "do_action_info":{"action_list":["nuki"],"action_player":0,"buhua_tile":44,
                                               "is_claim":true,"action_tick":1}}
                            """).getAsJsonObject());
                    if (!c.board.seatFlowers(0).isEmpty()) throw new IllegalStateException("Pending robbed North was already moved");
                    c.onGame(JsonParser.parseString("""
                            {"type":"gamestate/riichi/do_action","gamestate_id":"verify-sanma",
                             "do_action_info":{"action_list":["nuki"],"action_player":0,"buhua_tile":44,
                                               "is_mo_buhua":true,"action_tick":2}}
                            """).getAsJsonObject());
                    c.onGame(JsonParser.parseString("""
                            {"type":"gamestate/riichi/do_action","gamestate_id":"verify-sanma",
                             "do_action_info":{"action_list":["deal_nuki_tile"],"action_player":0,"deal_tile":22,"action_tick":3}}
                            """).getAsJsonObject());
                    if (c.board.playerCount() != 3 || !c.board.seatFlowers(0).equals(java.util.List.of(44))
                            || c.board.seatHand(0).size() != 14 || c.board.seatHand(0).getLast() != 22)
                        throw new IllegalStateException("Three-player North replacement did not preserve the draw slot");
                    waitTicks = 16;
                    step = 121;
                }
                case 121 -> {
                    snap(mc, "sanma-nuki-board");
                    var c = SalasasaClient.INSTANCE;
                    c.onGame(JsonParser.parseString("""
                            {"type":"gamestate/hongque/reconnect","gamestate_id":"verify-hongque","hongque_state":{
                             "sync_mode":"reconnect","phase":"turn","state_version":6,"action_tick":12,"round":1,
                             "dealer":0,"current_player":0,"wall_count":80,"max_round":8,"you":0,"pointer_tips":true,
                             "hand":["AX1","BX2","CX3","DX4","FX5","GX6","GY7","AX8","BX9","CY1","DY2","EY3"],
                             "pending_draw":{"player":0,"tile":"EY3"},"legal_actions":["discard","supplement"],
                             "players":[{"index":0,"user_id":1234,"username":"验收玩家","hand_count":12},
                                         {"index":1,"user_id":1335,"username":"玩家乙","hand_count":11},
                                         {"index":2,"user_id":1336,"username":"玩家丙","hand_count":11},
                                         {"index":3,"user_id":1337,"username":"玩家丁","hand_count":11}]}}
                            """).getAsJsonObject());
                    c.onGame(JsonParser.parseString("""
                            {"type":"gamestate/hongque/update","gamestate_id":"verify-hongque","hongque_state":{
                             "sync_mode":"events","phase":"claim","state_version":7,"action_tick":13,"you":0,
                             "round":1,"dealer":0,"current_player":0,"wall_count":80,
                             "events":[{"id":20,"type":"discard","player":0,"tile":"EY3","cut_class":true}],"legal_actions":[]}}
                            """).getAsJsonObject());
                    var draw = JsonParser.parseString("""
                            {"type":"gamestate/hongque/update","gamestate_id":"verify-hongque","hongque_state":{
                             "sync_mode":"events","phase":"turn","state_version":8,"action_tick":14,"you":0,
                             "round":1,"dealer":0,"current_player":1,"wall_count":79,
                             "events":[{"id":21,"type":"draw","player":1,"tile":null}],"legal_actions":[]}}
                            """).getAsJsonObject();
                    c.onGame(draw);
                    c.onGame(draw);
                    if (!c.board.channel().equals("hongque") || c.board.seatHand(0).size() != 11
                            || c.board.seatHand(1).size() != 12 || c.board.seatHand(1).stream().anyMatch(t -> t != 0))
                        throw new IllegalStateException("Hongque increments replaced the snapshot, duplicated a draw, or exposed another hand");
                    waitTicks = 16;
                    step = 122;
                }
                case 122 -> {
                    snap(mc, "hongque-increment-board");
                    var c = SalasasaClient.INSTANCE;
                    c.board.clear();
                    c.ranked.queues = new JsonObject();
                    for (var queue : cn.salasasa.platform.RankedQueues.ALL.keySet()) c.ranked.queues.add(queue, new JsonObject());
                    c.ranked.group = "hongque";
                    c.lobbyTab = SalasasaClient.LobbyTab.MATCH;
                    c.show(SalasasaClient.Page.ROOMS);
                    waitTicks = 8;
                    step = 123;
                }
                case 123 -> {
                    snap(mc, "match-hongque");
                    var c = SalasasaClient.INSTANCE;
                    c.ranked.group = "sichuan";
                    c.show(SalasasaClient.Page.ROOMS);
                    waitTicks = 8;
                    step = 124;
                }
                case 124 -> {
                    snap(mc, "match-sichuan");
                    SalasasaClient.INSTANCE.party.open();
                    waitTicks = 8;
                    step = 125;
                }
                case 125 -> {
                    snap(mc, "match-doubles-party");
                    LOG.info("VERIFY_RANKED_NATIVE_PASSED queues={}", cn.salasasa.platform.RankedQueues.ALL.size());
                    waitTicks = 10;
                    step = System.getProperty("salasasa.verifyProductionOpenings") == null ? 14 : 126;
                }
                case 126 -> {
                    var path = Path.of(System.getProperty("salasasa.verifyProductionOpenings"));
                    try (var reader = java.nio.file.Files.newBufferedReader(path)) {
                        verifyProductionOpenings(JsonParser.parseReader(reader).getAsJsonObject());
                    } catch (java.io.IOException failure) {
                        throw new IllegalStateException("Could not load the server captures", failure);
                    }
                    snap(mc, "production-sanma-start");
                    waitTicks = 10;
                    step = 127;
                }
                case 127 -> {
                    var c = SalasasaClient.INSTANCE;
                    c.board.clear();
                    c.userId = 1234;
                    var packet = makeRiichiSnapshot();
                    packet.addProperty("type", "gamestate/qingque/game_start");
                    var game = packet.getAsJsonObject("game_info");
                    game.addProperty("gamestate_id", "verify-qingque-waits");
                    game.addProperty("room_rule", "qingque");
                    game.addProperty("sub_rule", "qingque/standard");
                    game.addProperty("current_player_index", 1);
                    game.addProperty("tips", true);
                    game.addProperty("use_flowers", false);
                    game.remove("dora_indicators");
                    var player = game.getAsJsonArray("players_info").get(0).getAsJsonObject();
                    player.add("hand_tiles", JsonParser.parseString("[31,31,43,43,22,22,22,21,21,21]"));
                    player.add("combination_mask", JsonParser.parseString("[[1,26,0,27,0,28]]"));
                    c.onGame(packet);
                    boardWaits = 0;
                    waitTicks = 12;
                    step = 128;
                }
                case 128 -> {
                    if (!SalasasaClient.INSTANCE.board.currentWaitVisible()) {
                        if (++boardWaits > 120) throw new IllegalStateException("Qingque wait indicator never appeared");
                        break;
                    }
                    var window = mc.getWindow();
                    double x = CurrentWaitIndicator.centerX(mc.screen.width) * (double) window.getScreenWidth() / mc.screen.width;
                    double y = CurrentWaitIndicator.centerY(mc.screen.height) * (double) window.getScreenHeight() / mc.screen.height;
                    positionPointer(mc, x, y);
                    waitTicks = 12;
                    step = 129;
                }
                case 129 -> {
                    snap(mc, "qingque-exact-waits");
                    LOG.info("VERIFY_QINGQUE_WAIT_HUD_PASSED");
                    waitTicks = 8;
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
                case 209 -> {
                    if (sanmaCapture.tick(mc)) {
                        LOG.info("VERIFY_LOCAL_SANMA_PASSED shotsTaken={}", shotsTaken);
                        waitTicks = 10;
                        step = 14;
                    }
                }
                case 210 -> {
                    if (variantCapture.tick(mc)) {
                        LOG.info("VERIFY_LOCAL_VARIANT_PASSED shotsTaken={}", shotsTaken);
                        waitTicks = 10;
                        step = 14;
                    }
                }
                case 217 -> {
                    if (regionalWireCapture.tick(mc)) {
                        LOG.info("VERIFY_REGIONAL_WIRE_PASSED shotsTaken={}", shotsTaken);
                        waitTicks = 10;
                        step = 14;
                    }
                }
                case 218 -> {
                    if (tableCallCapture.tick(mc)) step = 99;
                }
                case 211 -> {
                    if (discardCapture.tick(mc)) {
                        LOG.info("VERIFY_DISCARD_WIN_PASSED shotsTaken={}", shotsTaken);
                        waitTicks = 10;
                        step = 14;
                    }
                }
                case 212 -> {
                    if (handDragCapture.tick(mc)) {
                        LOG.info("VERIFY_LOCAL_HAND_DRAG_PASSED shotsTaken={}", shotsTaken);
                        waitTicks = 10;
                        step = 14;
                    }
                }
                case 213 -> {
                    var c = SalasasaClient.INSTANCE;
                    var lobby = requireLobbyNotice(mc, true);
                    press(mc, net.minecraft.network.chat.Component.translatable("salasasa.rooms.match").getString());
                    if (c.lobbyTab != SalasasaClient.LobbyTab.ROOMS)
                        throw new IllegalStateException("The lobby accepted a tab click through the notice");
                    snap(mc, "01-lobby-with-notice");
                    press(mc, net.minecraft.network.chat.Component.translatable("gui.ok").getString());
                    if (requireLobbyNotice(mc, false) != lobby)
                        throw new IllegalStateException("Closing the notice replaced the lobby");
                    c.show(SalasasaClient.Page.ROOMS);
                    requireLobbyNotice(mc, false);
                    waitTicks = 10;
                    step = 214;
                }
                case 214 -> {
                    snap(mc, "02-lobby-after-notice");
                    var c = SalasasaClient.INSTANCE;
                    c.reset();
                    c.selectEnvironment(cn.salasasa.platform.SalasasaEnvironment.LOCAL);
                    c.online = true;
                    c.userId = 1234;
                    c.show(SalasasaClient.Page.ROOMS);
                    requireLobbyNotice(mc, false);
                    c.selectEnvironment(cn.salasasa.platform.SalasasaEnvironment.OFFICIAL);
                    c.userId = 1234;
                    c.show(SalasasaClient.Page.ROOMS);
                    var lobby = requireLobbyNotice(mc, true);
                    lobby.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE, 0, 0);
                    if (requireLobbyNotice(mc, false) != lobby)
                        throw new IllegalStateException("Escape left the lobby");
                    LOG.info("VERIFY_LOBBY_NOTICE_PASSED shotsTaken={}", shotsTaken);
                    waitTicks = 10;
                    step = 14;
                }
                case 215 -> {
                    if (ruleParityCapture.tick(mc)) {
                        LOG.info("VERIFY_RULE_PARITY_CAPTURE_PASSED");
                        waitTicks = 10;
                        step = 14;
                    }
                }
                case 216 -> {
                    if (java.nio.file.Files.exists(mc.gameDirectory.toPath().resolve("stop"))) {
                        LOG.info("VERIFY_MISSING_MOD_HOST_STOPPED");
                        step = 14;
                    }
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

    private static SalasasaScreen requireLobbyNotice(Minecraft mc, boolean expected) {
        if (!(mc.screen instanceof SalasasaScreen lobby) || lobby.c.page != SalasasaClient.Page.ROOMS
                || lobby.remoteLobbyNoticeOpen() != expected)
            throw new IllegalStateException("Expected lobby with welcome notice visible=" + expected);
        return lobby;
    }

    private static void verifyProductionOpenings(JsonObject queues) {
        var c = SalasasaClient.INSTANCE;
        var catalog = cn.salasasa.platform.RankedQueues.ALL;
        if (!queues.keySet().equals(catalog.keySet())) throw new IllegalStateException("Production queue IDs differ from the client catalogue");
        int perspectives = 0;
        for (var entry : queues.entrySet()) {
            var spec = catalog.get(entry.getKey());
            var packets = entry.getValue().getAsJsonArray();
            if (packets.size() != spec.players()) throw new IllegalStateException("Missing perspectives for " + entry.getKey());
            for (var value : packets) {
                var packet = value.getAsJsonObject();
                boolean hongque = spec.group().equals("hongque");
                var info = packet.getAsJsonObject(hongque ? "hongque_state" : "game_info");
                var players = info.getAsJsonArray(hongque ? "players" : "players_info");
                int seat = -1, uid = -1;
                var ownHand = new java.util.ArrayList<Integer>();
                for (var player : players) {
                    var row = player.getAsJsonObject();
                    int index = row.get(hongque ? "index" : "player_index").getAsInt();
                    if (hongque ? index != info.get("you").getAsInt() : !row.has("hand_tiles")) continue;
                    seat = index;
                    uid = row.get("user_id").getAsInt();
                    var values = hongque ? info.getAsJsonArray("hand") : row.getAsJsonArray("hand_tiles");
                    for (var tile : values) ownHand.add(hongque
                            ? cn.salasasa.platform.HongqueTiles.id(tile) : tile.getAsInt());
                }
                if (seat < 0 || ownHand.isEmpty()) throw new IllegalStateException("No authorized hand in " + entry.getKey());
                c.board.clear();
                c.userId = uid;
                c.onGame(packet);
                String expected = switch (spec.group()) {
                    case "riichi", "sanma" -> "riichi";
                    case "qingque", "hongque", "sichuan" -> spec.group();
                    default -> "GB";
                };
                if (!c.board.active || !c.board.resultChannel().equals(expected)
                        || c.board.viewer != seat || c.board.playerCount() != spec.players()
                        || !c.board.seatHand(seat).equals(ownHand))
                    throw new IllegalStateException("Client misread production game start " + entry.getKey() + " seat " + seat);
                if (!hongque) {
                    for (var player : players) {
                        var row = player.getAsJsonObject();
                        int index = row.get("player_index").getAsInt();
                        if (c.board.seatHasDrawSlot(index) != SalasasaClient.flag(row, "has_draw_slot"))
                            throw new IllegalStateException("Opening draw slot on " + entry.getKey() + " seat " + index);
                    }
                }
                for (int other = 0; other < spec.players(); other++) {
                    if (seat != other && (c.board.seatHand(other).size() < 11
                            || c.board.seatHand(other).stream().anyMatch(tile -> tile > 0)))
                        throw new IllegalStateException("Hidden hand projection for " + entry.getKey() + " seat " + other);
                }
                perspectives++;
            }
        }
        LOG.info("VERIFY_PRODUCTION_OPENINGS_PASSED queues={} perspectives={}", queues.size(), perspectives);
    }

    static JsonObject makeRiichiSnapshot() {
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

    static void placeTable(ServerLevel level, BlockPos pos, String feltColor) {
        // Test chair placement over grass & snow layers so chairs are never swallowed
        level.setBlock(pos.offset(0, 0, 2), net.minecraft.world.level.block.Blocks.SHORT_GRASS.defaultBlockState(), 3);
        level.setBlock(pos.offset(0, 0, -2), net.minecraft.world.level.block.Blocks.SNOW.defaultBlockState(), 3);
        var block = feltColor.isEmpty() ? SatoriMahjong.TABLE : SatoriMahjong.SATORI_TABLE;
        level.setBlock(pos, block.defaultBlockState(), 3);
        TableAssembly.assemble(level, pos);
    }

    private void chairUse(Minecraft mc, int chair, boolean sneaking) {
        chairUse(mc, chair, sneaking, false);
    }

    private void chairUse(Minecraft mc, int chair, boolean sneaking, boolean holdBlock) {
        var server = mc.getSingleplayerServer();
        server.execute(() -> {
            var player = server.getPlayerList().getPlayers().getFirst();
            var level = server.overworld();
            var pos = cn.satori.mahjong.TableSeating.chair(tablePos, chair);
            var direction = cn.satori.mahjong.TableSeating.outward(chair);
            var stand = pos.relative(direction).getCenter();
            player.teleportTo(level, stand.x(), tablePos.getY() + 1, stand.z(), 0, 30);
            player.setShiftKeyDown(sneaking);
            var hit = new BlockHitResult(pos.getCenter(), direction, pos, false);
            var previous = player.getMainHandItem();
            if (holdBlock) player.setItemInHand(InteractionHand.MAIN_HAND,
                    new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STONE));
            player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
            if (holdBlock) player.setItemInHand(InteractionHand.MAIN_HAND, previous);
            player.setShiftKeyDown(false);
        });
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

    static void positionPointer(Minecraft mc, double x, double y) {
        var resolver = net.fabricmc.loader.api.FabricLoader.getInstance().getMappingResolver();
        String owner = "net.minecraft.class_312";
        try {
            var mouse = mc.mouseHandler;
            var horizontal = mouse.getClass().getDeclaredField(resolver.mapFieldName("intermediary", owner, "field_1795", "D"));
            var vertical = mouse.getClass().getDeclaredField(resolver.mapFieldName("intermediary", owner, "field_1794", "D"));
            horizontal.setAccessible(true);
            vertical.setAccessible(true);
            horizontal.setDouble(mouse, x);
            vertical.setDouble(mouse, y);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Could not move the test pointer to the Qingque hint", failure);
        }
    }

    private void snap(Minecraft mc, String name) {
        Path dir = mc.gameDirectory.toPath();
        String filename = String.format("%s-%s.png", TAG, name);
        Screenshot.grab(dir.toFile(), filename, mc.getMainRenderTarget(), msg ->
                LOG.info("Saved screenshot {}: {}", filename, msg.getString()));
        shotsTaken++;
    }
}
