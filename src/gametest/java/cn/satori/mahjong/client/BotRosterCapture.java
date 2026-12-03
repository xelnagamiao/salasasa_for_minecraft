package cn.satori.mahjong.client;

import static cn.satori.mahjong.client.SalasasaClientCapture.buttons;
import static cn.satori.mahjong.client.SalasasaClientCapture.click;
import cn.salasasa.platform.PlatformText;
import cn.salasasa.platform.RoomRuleSummary;
import cn.satori.mahjong.SatoriMahjong;
import cn.satori.mahjong.TableBlock;
import cn.satori.mahjong.TableSeating;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;

/** A normal network client playing one configured mixed roster against the production-only dedicated server. */
public final class BotRosterCapture implements ClientModInitializer {
    private BlockPos table = new BlockPos(0, -60, 0);
    private static final List<Integer> CARD_ORDER = List.of(0, 3, 2, 1);
    private static BotRosterCapture active;
    private final Set<String> photos = new HashSet<>();
    private final Map<Integer, List<Integer>> wireCuts = new HashMap<>();
    private final Map<Integer, List<String>> openingActions = new HashMap<>();
    private final int[] discards = new int[4];
    private JsonObject spec, evidence;
    private Path root;
    private int peer, chair, ticks, dealer = -1, previousView = -1, round = -1;
    private int first = -1, submitted;
    private boolean created, finished, started;
    private String id;
    private long boardAt;
    private int wireRound;
    private JsonObject standings;
    private boolean wholeMatch, returning;
    private int finishObserved = -1, scoreOpened = -1;
    private BotRosterLag lag;
    private int openingClipFrames;
    private boolean filmOpeningChoices;
    private long openingClipStart;
    private final boolean shutterClip = Boolean.getBoolean("salasasa.qa.shutterClip");
    private long lastClipRequest;
    private boolean clipReadPending;
    private final SouthSeatReturnCapture southReturn = new SouthSeatReturnCapture();
    private NaturalSeatAction natural;
    private OrderedRosterReceipt transport;
    private final boolean settledCircuit = Boolean.getBoolean("salasasa.qa.settledCircuit");
    private List<cn.satori.mahjong.protocol.TableScene.Tile> frameTiles;
    private Map<String,Integer> previousPaint = Map.of();
    private net.minecraft.world.phys.Vec3 previousEye;
    private org.joml.Quaternionf previousOrientation;
    private int settledFrames;

    public static void circuitFrameStart() {
        if (active != null && active.settledCircuit) active.frameTiles = null;
    }

    public static void circuitCollect(BlockPos pos, List<cn.satori.mahjong.protocol.TableScene.Tile> tiles) {
        if (active != null && active.settledCircuit && active.table.equals(pos)) active.frameTiles = tiles;
    }

    public static void circuitFrameDrawn() {
        if (active != null && active.settledCircuit && active.transport != null && !active.finished)
            active.inspectPaint(Minecraft.getInstance());
    }

    private void inspectPaint(Minecraft mc) {
        var c = SalasasaClient.INSTANCE;
        if (frameTiles == null || !transport.complete(c.board.id) || !c.board.active
                || !(mc.screen instanceof SalasasaScreen) || c.page != SalasasaClient.Page.GAME
                || !SeatedCamera.active() || !table.equals(SeatedCamera.center())) {
            settledFrames = 0;
            return;
        }
        var scene = c.board.scene();
        long now = scene.now();
        var actual = transport.physicalTiles(frameTiles);
        var expected = transport.physicalTiles(c.board.tiles());
        if (scene.animating(now) || scene.shutter(now) != 0 || !actual.equals(expected)
                || !transport.hasFourRiversAndHand(actual)) {
            settledFrames = 0;
            return;
        }
        var camera = mc.gameRenderer.getMainCamera();
        var eye = camera.position();
        var rotation = camera.rotation();
        boolean unchanged = actual.equals(previousPaint) && previousEye != null
                && eye.distanceToSqr(previousEye) < .000001
                && Math.abs(rotation.dot(previousOrientation)) > .99999f;
        settledFrames = unchanged ? settledFrames + 1 : 1;
        previousPaint = actual;
        previousEye = eye;
        previousOrientation = new org.joml.Quaternionf(rotation);
    }

    @Override public void onInitializeClient() {
        String batch = System.getProperty("salasasa.qa.orderedRosters");
        if (batch != null) {
            new OrderedRosterBatch(Path.of(batch)).start();
            return;
        }
        String scenario = System.getProperty("salasasa.qa.roster");
        if (scenario == null) return;
        root = Path.of(scenario);
        spec = JsonParser.parseString(read("case.json")).getAsJsonObject();
        if (Boolean.getBoolean("salasasa.qa.rosterHost")) {
            startIntegratedServer();
            return;
        }
        startPeer(root, table, Integer.getInteger("salasasa.qa.rosterPeer"), false);
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            try { step(mc); }
            catch (RuntimeException | AssertionError ex) { write("failure-" + peer, ex.toString()); throw ex; }
        });
    }

    void startPeer(Path folder, BlockPos position, int index, boolean ordered) {
        root = folder;
        table = position;
        peer = index;
        spec = JsonParser.parseString(read("case.json")).getAsJsonObject();
        filmOpeningChoices = peer == 0 && spec.has("opening_film") && spec.get("opening_film").getAsBoolean();
        active = this;
        chair = spec.getAsJsonArray("humans").get(peer).getAsInt();
        wholeMatch = spec.has("whole_match") && spec.get("whole_match").getAsBoolean();
        evidence = new JsonObject();
        evidence.addProperty("profile", "SallasQA" + peer);
        evidence.addProperty("initial_chair", chair);
        evidence.add("rounds", new JsonArray());
        if (spec.has("action")) natural = new NaturalSeatAction(spec.get("action").getAsString(), evidence);
        if (ordered) transport = new OrderedRosterReceipt((3 - chair - spec.get("rotation").getAsInt() + 4) % 4);
    }

    void stopPeer() { if (active == this) active = null; }

    public static void afterPacket(JsonObject packet) {
        if (active == null) return;
        if (active.transport != null) active.transport.packet(packet);
        active.southReturn.packet(packet);
        var reopened = active.southReturn.committedOnce();
        if (reopened != null) active.write("south-committed-"+active.peer+".json",reopened.toString());
        if (active.natural != null) active.natural.packet(packet);
        if (packet.has("game_end_info"))
            active.standings = packet.getAsJsonObject("game_end_info").getAsJsonObject("player_final_data").deepCopy();
        var info = packet.getAsJsonObject("game_info");
        if (info != null && info.has("current_round")) {
            active.wireRound = info.get("current_round").getAsInt();
            if (info.has("players_info")) {
                var snapshot = new JsonObject();
                snapshot.add("type", packet.get("type"));
                snapshot.add("action_tick", info.get("action_tick"));
                var rows = new JsonArray();
                for (var raw : info.getAsJsonArray("players_info")) {
                    var seat = raw.getAsJsonObject();
                    var row = new JsonObject();
                    for (String key : List.of("player_index", "hand_tiles_count", "has_draw_slot"))
                        if (seat.has(key)) row.add(key, seat.get(key));
                    for (String key : List.of("discard_tiles", "combination_mask", "huapai_list"))
                        if (seat.has(key)) row.addProperty(key + "_count", seat.getAsJsonArray(key).size());
                    rows.add(row);
                }
                snapshot.add("seats", rows);
                active.openingActions.computeIfAbsent(active.wireRound, unused -> new ArrayList<>()).add(snapshot.toString());
                active.write("snapshot-trace-" + active.wireRound + "-" + active.peer + ".json",
                        new com.google.gson.Gson().toJson(active.openingActions.get(active.wireRound)));
            }
        }
        var action = packet.getAsJsonObject("do_action_info");
        if (action == null || !action.has("action_list")) return;
        var opening = active.openingActions.computeIfAbsent(active.wireRound, unused -> new ArrayList<>());
        if (opening.size() < 40) {
            var entry = new JsonObject();
            for (String key : List.of("action_tick", "action_player", "action_list", "cut_from_player",
                    "cut_tile", "combination_mask", "is_claim"))
                if (action.has(key)) entry.add(key, action.get(key).deepCopy());
            opening.add(entry.toString());
        }
        if (SalasasaClient.flag(action, "is_claim")) return;
        for (var op : action.getAsJsonArray("action_list")) {
            if (!Set.of("cut", "riichi_cut").contains(op.getAsString())) continue;
            active.wireCuts.computeIfAbsent(active.wireRound, unused -> new ArrayList<>())
                    .add(action.get("action_player").getAsInt());
        }
    }

    private void startIntegratedServer() {
        int port = Integer.getInteger("salasasa.qa.port");
        var prepared = new HashSet<String>();
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> {
            var level = server.overworld();
            var host = server.getPlayerList().getPlayerByName("RotorHost");
            if (host == null) return;
            if (prepared.add("host")) {
                level.getChunkAt(table);
                for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) {
                    level.setBlockAndUpdate(table.offset(x, -1, z), net.minecraft.world.level.block.Blocks.SMOOTH_STONE.defaultBlockState());
                    for (int y = 0; y < 4; y++) level.setBlockAndUpdate(table.offset(x, y, z), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
                }
                host.setGameMode(net.minecraft.world.level.GameType.SPECTATOR);
                host.teleportTo(7.5, -57, 7.5);
                server.setUsesAuthentication(false);
                try { server.getConnection().startTcpServerListener(java.net.InetAddress.getByName("127.0.0.1"), port); }
                catch (IOException ex) { throw new UncheckedIOException(ex); }
                write("listening", "integrated");
            }
            for (int i = 0; i < spec.getAsJsonArray("humans").size(); i++) {
                var p = server.getPlayerList().getPlayerByName("SallasQA" + i);
                if (p == null || !prepared.add("player" + i)) continue;
                int seat = spec.getAsJsonArray("humans").get(i).getAsInt();
                var dir = TableSeating.outward(seat);
                p.teleportTo(.5 + dir.getStepX() * 3, -60, .5 + dir.getStepZ() * 3);
                p.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
                if (i == 0) p.getInventory().setItem(0, SatoriMahjong.table().asItem().getDefaultInstance());
                write("joined-" + i, "tcp");
            }
            if (!Files.exists(root.resolve("setup")) && prepared.size() == 1 + spec.getAsJsonArray("humans").size())
                write("setup", "ready");
        });
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            mc.options.pauseOnLostFocus = false;
            if (Files.exists(root.resolve("stop"))) mc.stop();
        });
    }

    void step(Minecraft mc) {
        ticks++;
        mc.options.pauseOnLostFocus = false;
        if (Files.exists(root.resolve("stop"))) { mc.stop(); return; }
        if (mc.player == null || mc.level == null || finished || !Files.exists(root.resolve("setup"))) return;
        var c = SalasasaClient.INSTANCE;
        if (southReturn.needsChair(mc, ticks)) {
            if (!(mc.player.getVehicle() instanceof cn.satori.mahjong.TableSeatEntity seat))
                throw new AssertionError("South dismounted while closing the game view");
            use(mc, TableSeating.chair(table, seat.direction()), TableSeating.outward(seat.direction()));
            return;
        }
        if (wholeMatch && scoreOpened >= 0 && mc.screen instanceof TableToolsScreen) {
            if (ticks >= scoreOpened + 6) photo(mc, "scoreboard-final");
            if (ticks >= scoreOpened + 12) mc.screen.onClose();
            return;
        }
        if (!(mc.screen instanceof SalasasaScreen page)) {
            if (mc.screen instanceof SettlementScreen && ticks % 4 == 0) {
                buttons(mc).stream().filter(b -> b.active && b.getMessage().getString().contains("准备"))
                        .findFirst().ifPresent(b -> SalasasaClientCapture.press(mc, b));
            }
            if (mc.screen != null || ticks % 8 != 0 || started) return;
            if (!TableBlock.complete(mc.level, table)) {
                if (peer == 0 && mc.player.getMainHandItem().is(SatoriMahjong.table().asItem()))
                    use(mc, table.below(), Direction.UP);
                return;
            }
            if (peer == 0 || Files.exists(root.resolve("seated-0")))
                use(mc, TableSeating.chair(table, chair), TableSeating.outward(chair));
            return;
        }
        if (c.page == SalasasaClient.Page.GAME && c.board.active) { play(mc, c); return; }
        if (ticks % 8 != 0) return;
        if (wholeMatch && standings != null && c.page == SalasasaClient.Page.SEAT && !SalasasaClient.flag(c.seat, "playing")) {
            if (!mc.player.isPassenger() || standings.size() != 4) throw new AssertionError("Final table or standings lost");
            if (!photos.contains("returned-room")) { photo(mc, "returned-room"); return; }
            evidence.add("final_standings", standings);
            evidence.addProperty("returned_to_physical_seat", true);
            finish();
            return;
        }
        if (c.page == SalasasaClient.Page.RULES && peer == 0 && !created) {
            if (spec.has("preset")) SalasasaClientCapture.selectRoomPreset(mc, spec.get("preset").getAsString());
            var label = PlatformText.label(RoomRuleSummary.label("random_seed"));
            var seed = mc.screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast)
                    .filter(e -> e.getMessage().getString().equals(label)).findFirst().orElseThrow();
            seed.setValue(spec.get("seed").getAsString());
            click(mc, "创建房间");
            created = true;
            return;
        }
        if (c.page != SalasasaClient.Page.SEAT || !c.seat.has("seats")) return;
        var seats = c.seat.getAsJsonArray("seats");
        if (!Files.exists(root.resolve("seated-" + peer))) {
            if (TableTools.integer(c.seat, "myChair", -1) != chair) throw new AssertionError("Wrong physical chair: " + c.seat);
            write("seated-" + peer, Integer.toString(chair));
        }
        for (var ix : spec.getAsJsonArray("humans"))
            if (!seats.get(ix.getAsInt()).getAsJsonObject().has("uuid")) return;
        if (!SalasasaClient.flag(c.seat, "created")) {
            if (peer == 0) click(mc, "设定游戏规则");
            return;
        }
        if (peer == 0) {
            for (int arm : CARD_ORDER) {
                var seat = seats.get(arm).getAsJsonObject();
                int bot = spec.getAsJsonArray("bot_kinds").get(arm).getAsInt();
                if (bot < 0) continue;
                if (!seat.has("name")) {
                    if (!page.choices.open()) click(mc, "添加机器人");
                    else click(mc, RoomBotPicker.name(bot));
                    return;
                }
                if (TableTools.integer(seat, "botKind", -1) != bot) throw new AssertionError("Wrong bot at " + arm);
            }
            String speed = spec.get("speed").getAsString();
            if (spec.getAsJsonArray("humans").size() < 4
                    && !speed.equals(c.seat.getAsJsonObject("options").get("bot_speed").getAsString())) {
                click(mc, PlatformText.tr("salasasa.speed." + speed));
                return;
            }
            if (SalasasaClient.flag(c.seat, "canStart") && !started) {
                photo(mc, "room");
                click(mc, "开始对局");
                started = true;
            }
        } else {
            var reserved = Set.of("设定游戏规则", "公开房间", "添加机器人", "移除");
            if (buttons(mc).stream().anyMatch(b -> b.active && (reserved.contains(b.getMessage().getString())
                    || b.getMessage().getString().contains("秒"))))
                throw new AssertionError("A guest has host permissions on the physical table");
            if (!SalasasaClient.flag(c.seat, "ready")) click(mc, "准备");
        }
    }

    private void play(Minecraft mc, SalasasaClient c) {
        if (natural != null && natural.step(mc, c.board.viewer, ticks, this::photo)) {
            if (natural.finished()) { id = c.board.id; finish(); }
            return;
        }
        if (wholeMatch && c.board.finished() && standings != null) {
            if (finishObserved < 0) finishObserved = ticks;
            // Network events arrive before the corresponding framebuffer has been presented.
            if (ticks < finishObserved + 8) return;
            if (!photos.contains("final-standings")) { photo(mc, "final-standings"); return; }
            if (scoreOpened < 0) {
                scoreOpened = ticks;
                click(mc, PlatformText.tr("salasasa.ui.scoreboard"));
            } else if (photos.contains("scoreboard-final") && !returning && ticks >= scoreOpened + 16) {
                click(mc, PlatformText.tr("salasasa.ui.table"));
                returning = true;
            }
            return;
        }
        var scene = c.board.scene();
        long now = scene.now();
        var center = scene.center(now);
        if (center == null || center.seats().size() != 4) return;
        int currentRound = center.matchRound();
        if (filmOpeningChoices && !clipReadPending && openingClipFrames < 150
                && System.nanoTime() - lastClipRequest >= 50_000_000L) {
            photo(mc, "clip-opening-" + String.format(java.util.Locale.ROOT, "%03d", openingClipFrames++));
        }
        // The framebuffer read here contains the last presented image. A sequence records
        // both sides of the discarded tile being painted, including the subsequent claim.
        if (peer == 0 && currentRound == 1 && Boolean.getBoolean("salasasa.qa.openingClip")
                && !wireCuts.getOrDefault(currentRound, List.of()).isEmpty() && openingClipFrames < 36
                && (!shutterClip || (!clipReadPending && System.nanoTime() - lastClipRequest >= 35_000_000L)))
            photo(mc, "clip-dealer-" + String.format(java.util.Locale.ROOT, "%03d", openingClipFrames++));
        if (boardAt == 0) {
            boardAt = System.nanoTime();
            id = c.board.id;
            int expectedView = (3 - chair - spec.get("rotation").getAsInt() + 4) % 4;
            if (c.board.viewer != expectedView) throw new AssertionError("Expected seeded viewer " + expectedView + " got " + c.board.viewer);
        }
        if (!id.equals(c.board.id)) throw new AssertionError("Unexpected game change");
        if (round != currentRound) {
            if (round > 0 && previousView == c.board.viewer) throw new AssertionError("Guobiao dealer did not rotate for this player");
            round = currentRound;
            previousView = c.board.viewer;
            Arrays.fill(discards, 0);
            first = -1;
            dealer = -1;
            lag = new BotRosterLag();
            for (int i = 0; i < 4; i++) if (center.seats().get(i).dealer()) dealer = i;
            if (dealer < 0) throw new AssertionError("Center lacks dealer");
            JsonObject row = new JsonObject();
            row.addProperty("round", round); row.addProperty("viewer", c.board.viewer); row.addProperty("dealer", dealer);
            evidence.getAsJsonArray("rounds").add(row);
        }
        int[] counts = new int[4];
        var visible = scene.sample(now);
        for (var tile : visible) if (tile.key().startsWith("river-")) counts[tile.seat()]++;
        if (wholeMatch) {
            var rounds = evidence.getAsJsonArray("rounds");
            lag.sample(scene, now, round, visible, counts, rounds.get(rounds.size() - 1).getAsJsonObject());
        }
        for (int i = 0; i < 4; i++) discards[i] = Math.max(discards[i], counts[i]);
        if (first == -1 && Arrays.stream(counts).sum() > 0) {
            if (counts[dealer] < 1) {
                String detail = "Missing dealer's first painted discard, round=" + round
                        + ", dealer=" + dealer + ", visible=" + Arrays.toString(counts)
                        + ", wire cuts=" + wireCuts.get(round) + ", wire opening=" + openingActions.get(round);
                write("first-paint-trace-" + round + "-" + peer + ".txt", detail);
                if (!Boolean.getBoolean("salasasa.qa.observeFirstRiver")) throw new AssertionError(detail);
            }
            var rounds = evidence.getAsJsonArray("rounds");
            var row = rounds.get(rounds.size() - 1).getAsJsonObject();
            row.addProperty("dealer_first_visible", counts[dealer] > 0);
            row.add("first_visible_rivers", new com.google.gson.Gson().toJsonTree(counts));
            first = counts[dealer] > 0 ? dealer : -2;
            photo(mc, "first-discard-" + round);
        }
        if (transport != null && first >= 0 && transport.complete(id)) {
            if (!settledCircuit) {
                evidence.add("transport", transport.result());
                photo(mc, "confirmed-first-circuit");
                finish();
                return;
            }
            if (photos.contains("confirmed-first-circuit")) return;
            if (transport.hasFourRiversAndHand(transport.physicalTiles(c.board.tiles()))) {
                if (settledFrames >= 3 && previousPaint.equals(transport.physicalTiles(c.board.tiles()))) {
                    transport.settled(previousPaint, settledFrames);
                    evidence.add("transport", transport.result());
                    photo(mc, "confirmed-first-circuit");
                }
                return;
            }
        }
        if (Arrays.stream(discards).min().orElseThrow() >= 2) {
            var allRounds = evidence.getAsJsonArray("rounds");
            var row = allRounds.get(allRounds.size() - 1).getAsJsonObject();
            row.add("river_counts", new com.google.gson.Gson().toJsonTree(discards));
            row.addProperty("first_discard_seat", first);
            var cuts = wireCuts.getOrDefault(round, List.of());
            int[] wireCounts = new int[4];
            for (int actor : cuts) wireCounts[actor]++;
            if (cuts.isEmpty() || cuts.getFirst() != dealer || Arrays.stream(wireCounts).min().orElse(0) < 2)
                throw new AssertionError("Wire discards disagree with painted rivers: " + wireCuts);
            row.addProperty("first_authoritative_discard", cuts.getFirst());
            row.add("authoritative_cuts", new com.google.gson.Gson().toJsonTree(wireCounts));
            photo(mc, "four-rivers-" + round);
            if (transport == null && natural == null && !wholeMatch && round >= spec.get("rounds").getAsInt() && submitted > 0) {
                finish();
                return;
            }
        }
        if (ticks % (filmOpeningChoices ? 9 : 3) != 0) return;
        var available = buttons(mc).stream().filter(b -> b.active).toList();
        if (transport != null && spec.has("preset") && spec.get("preset").getAsString().startsWith("sichuan")
                && chooseOpeningControl(mc, c.board, available)) return;
        var cut = available.stream().filter(b -> b.getY() == mc.screen.height - 24).findFirst();
        var secondary = available.stream().filter(b -> Set.of("跳过", "过", "补花", "准备", "继续", "下一局")
                .contains(b.getMessage().getString())).findFirst();
        if (secondary.isEmpty() && cut.isPresent()
                && southReturn.inspect(mc, c.board.viewer, round, first, ticks, cut.get(), evidence, this::photo)) return;
        if (secondary.isEmpty() && cut.isPresent()) {
            // Let the native board finish its first render before the camera player's first physical input.
            if (shutterClip && submitted == 0 && System.nanoTime() - boardAt < 2_500_000_000L) return;
            submitted++;
            if (transport != null) transport.click(cut.get().getMessage().getString());
        }
        secondary.or(() -> cut).ifPresent(b -> SalasasaClientCapture.press(mc, b));
    }

    private void finish() {
        evidence.addProperty("native_hand_clicks", submitted);
        evidence.addProperty("game", id);
        evidence.addProperty("elapsed_ms", (System.nanoTime() - boardAt) / 1_000_000);
        write("verified-" + peer + ".json", evidence.toString());
        finished = true;
    }

    private boolean chooseOpeningControl(Minecraft mc, PlayBoard board,
            List<net.minecraft.client.gui.components.Button> available) {
        for (int suit=0; suit<3; suit++) {
            String title=PlatformText.tr("salasasa.seat.void_suit", SichuanBoard.suit(suit));
            var choice=available.stream().filter(b -> b.getMessage().getString().equals(title)).findFirst();
            if (choice.isPresent()) {
                photo(mc,"opening-dingque");
                SalasasaClientCapture.press(mc,choice.get());
                evidence.addProperty("nativeVoidSuit",suit+1);
                return true;
            }
        }
        var confirm=available.stream().filter(b -> b.getMessage().getString().equals(
                PlatformText.tr("salasasa.ui.confirm_exchange"))).findFirst();
        if (confirm.isPresent()) {
            photo(mc,"opening-three-selected");
            SalasasaClientCapture.press(mc,confirm.get());
            evidence.addProperty("nativeExchangeConfirmed",true);
            return true;
        }
        boolean exchanging=false;
        for (int selected=0;selected<=3;selected++)
            exchanging |= board.sichuanStatus().equals(PlatformText.tr("salasasa.status.missing_tiles",selected));
        if (!exchanging) return false;
        var hand=available.stream().filter(b -> b.getY()==mc.screen.height-24).toList();
        for (int suit=0;suit<3;suit++) {
            String suffix=PlayBoard.label((suit+1)*10+1).substring(1);
            var suited=hand.stream().filter(b -> b.getMessage().getString().endsWith(suffix)).toList();
            if (suited.size()<3) continue;
            var next=suited.stream().filter(b -> !b.getMessage().getString().startsWith("✓")).findFirst();
            if (next.isPresent()) SalasasaClientCapture.press(mc,next.get());
            return true;
        }
        return true;
    }

    private void use(Minecraft mc, BlockPos p, Direction face) {
        var hit = p.getCenter().add(face.getStepX() * .5, face.getStepY() * .5, face.getStepZ() * .5);
        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, new BlockHitResult(hit, face, p, false));
    }

    private String read(String file) {
        try { return Files.readString(root.resolve(file)); }
        catch (IOException ex) { throw new UncheckedIOException(ex); }
    }
    private void write(String file, String value) {
        try { Files.writeString(root.resolve(file), value); }
        catch (IOException ex) { throw new UncheckedIOException(ex); }
    }
    private void photo(Minecraft mc, String label) {
        if (transport != null && !Set.of("confirmed-first-circuit","opening-three-selected","opening-dingque").contains(label)
                && !(filmOpeningChoices && label.startsWith("clip-opening-"))) return;
        if (!photos.add(label)) return;
        boolean clip = label.startsWith("clip-dealer-") || label.startsWith("clip-opening-");
        long requested = System.nanoTime();
        if (clip && openingClipStart == 0) openingClipStart = requested;
        if (clip && (shutterClip || filmOpeningChoices)) {
            lastClipRequest = requested;
            clipReadPending = true;
        }
        int captureTick = ticks;
        int captureRound = wireRound;
        var opening = clip ? List.copyOf(openingActions.getOrDefault(captureRound, List.of())) : List.<String>of();
        Screenshot.takeScreenshot(mc.getMainRenderTarget(), image -> {
            long framebufferReady = System.nanoTime();
            try (image) {
                String basename = label + "-" + peer;
                image.writeToFile(root.resolve(basename + ".png"));
                if (settledCircuit && label.equals("confirmed-first-circuit")) {
                    evidence.addProperty("settled_png_written", true);
                    finish();
                }
                if (clip) {
                    JsonObject stamp = new JsonObject();
                    stamp.addProperty("tick", captureTick);
                    stamp.addProperty("round", captureRound);
                    stamp.addProperty("request_ns", requested - openingClipStart);
                    stamp.addProperty("ready_ns", framebufferReady - openingClipStart);
                    if (shutterClip || filmOpeningChoices) stamp.addProperty("single_pending_read", true);
                    var actions = new JsonArray();
                    opening.forEach(action -> actions.add(JsonParser.parseString(action)));
                    stamp.add("opening_actions", actions);
                    write(basename + ".time.json", stamp.toString());
                }
            }
            catch (IOException ex) { throw new UncheckedIOException(ex); }
            finally { if (clip && (shutterClip || filmOpeningChoices)) clipReadPending = false; }
        });
    }
}
