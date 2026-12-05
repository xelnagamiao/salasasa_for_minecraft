package cn.satori.mahjong.client;

import cn.salasasa.platform.RankedQueues;
import cn.salasasa.platform.SalasasaProtocol;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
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

/** Online ranked acceptance using native Minecraft clients against a disposable loopback service. */
final class OnlineMatchCapture {
    private static final Logger LOG = LoggerFactory.getLogger("SalasasaOnlineMatchCapture");
    private static final BlockPos TABLE = new BlockPos(0, -60, 0);
    private static final BlockPos CHAIR = TABLE.offset(0, 0, 2);
    private static final String INITIAL_QUEUE = System.getProperty("salasasa.verifyOnlineQueue");
    private static final String PLAN = System.getProperty("salasasa.verifyOnlinePlan", "");
    private static final Field OPTIONS = field(PlayBoard.class, "options");
    private static final Field SEATS = field(PlayBoard.class, "seats");
    private static final Field ASK = field(PlayBoard.class, "ask");
    private static final Method CAN_CUT = method("canCut", int.class);
    private static final Method CHOOSE = method("chooseHand", int.class);
    private static final Method RESPOND = method("respond", String.class, int.class, int.class, List.class);
    private static final Method CHOICES = method("choices");
    private int step;
    private int wait;
    private int cuts;
    private boolean opening;
    private boolean openingCaptured;
    private boolean withdrawalRequested;
    private boolean acceptedInvite;
    private boolean startedParty;
    private String savedMatch;
    private String queue = INITIAL_QUEUE;

    static void start() {
        ClientTickEvents.END_CLIENT_TICK.register(new OnlineMatchCapture()::tick);
    }

    private void tick(Minecraft mc) {
        if (step == -1) return;
        if (wait > 0) {
            wait--;
            return;
        }
        try {
            var client = SalasasaClient.INSTANCE;
            switch (step) {
                case 0 -> {
                    if (!(mc.screen instanceof TitleScreen)) return;
                    var settings = new LevelSettings("Match QA", GameType.CREATIVE, false, Difficulty.PEACEFUL,
                            true, new GameRules(), WorldDataConfiguration.DEFAULT);
                    mc.createWorldOpenFlows().createFreshLevel("match-qa", settings, WorldOptions.defaultWithRandomSeed(),
                            reg -> reg.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT)
                                    .value().createWorldDimensions(), null);
                    step++;
                }
                case 1 -> {
                    var server = mc.getSingleplayerServer();
                    if (server == null || mc.player == null) return;
                    server.execute(() -> {
                        var level = server.overworld();
                        level.setDayTime(6000L);
                        Verify1211Capture.placeTable(level, TABLE, "");
                    });
                    wait = 12;
                    step++;
                }
                case 2 -> {
                    if (client.pos == null || !(mc.screen instanceof SalasasaScreen)) {
                        var server = mc.getSingleplayerServer();
                        if (server != null) server.execute(() -> {
                            var level = server.overworld();
                            var p = server.getPlayerList().getPlayers().getFirst();
                            if (p.isPassenger()) return;
                            p.teleportTo(level, 0.5, -59.0, 3.5, 180.0f, 12.0f);
                            var hit = new BlockHitResult(Vec3.atCenterOf(CHAIR), Direction.SOUTH, CHAIR, false);
                            p.gameMode.useItemOn(p, level, p.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
                        });
                        wait = 12;
                        return;
                    }
                    if (PLAN.isBlank()) {
                        authenticate(mc, client);
                        step++;
                    } else step = 8;
                }
                case 3 -> {
                    if (client.userId <= 0) return;
                    if (!client.online) client.command("online");
                    step++;
                }
                case 4 -> {
                    if (!client.online || client.page != SalasasaClient.Page.ROOMS) return;
                    client.ranked.open(RankedQueues.group(queue));
                    wait = 10;
                    step++;
                }
                case 5 -> {
                    client.ranked.change(queue, true);
                    if (queue.equals(RankedQueues.DOUBLES)) {
                        if (client.userId % 2 == 1) {
                            Method target = RankedParty.class.getDeclaredMethod("target", String.class, int.class);
                            target.setAccessible(true);
                            target.invoke(client.party, "invite", client.userId + 1);
                        }
                    } else LOG.info("ONLINE_MATCH_QUEUED queue={} user={}", queue, client.userId);
                    step++;
                }
                case 6 -> {
                    if (queue.equals(RankedQueues.DOUBLES) && !client.board.active) party(client);
                    else match(mc, client);
                }
                case 7 -> {
                    snap(mc, captureName("finish"));
                    step = PLAN.isBlank() ? -1 : 8;
                }
                case 8 -> next(mc, client);
                default -> throw new AssertionError(step);
            }
        } catch (IOException | ReflectiveOperationException | RuntimeException | AssertionError failure) {
            LOG.error("ONLINE_MATCH_VERIFY_FAILED phase={}", step, failure);
            step = -1;
            mc.stop();
        }
    }

    private void next(Minecraft mc, SalasasaClient client) throws IOException {
        Path path = Path.of(PLAN);
        if (!Files.isRegularFile(path)) return;
        String[] plan = Files.readString(path).strip().split(" ");
        if (plan.length != 2 || plan[0].equals(queue)) return;
        int users = RankedQueues.ALL.get(plan[0]).players();
        if (Integer.parseInt(mc.getUser().getName().substring(2)) > 910000 + users) return;
        queue = plan[0];
        System.setProperty("salasasa.endpoint", "ws://127.0.0.1:" + Integer.parseInt(plan[1]) + "/websocket");
        client.board.clear();
        client.tools.clearGame();
        client.ranked.reset();
        client.party.reset();
        client.mixed.reset();
        cuts = 0;
        opening = false;
        openingCaptured = false;
        withdrawalRequested = false;
        acceptedInvite = false;
        startedParty = false;
        savedMatch = null;
        authenticate(mc, client);
        step = 3;
    }

    private static void authenticate(Minecraft mc, SalasasaClient client) {
        client.authenticate(SalasasaProtocol.login(mc.getUser().getName(), "loopback-only"));
    }

    private String captureName(String stage) {
        return "online-" + (PLAN.isBlank() ? "" : queue + "-") + stage + ".png";
    }

    private void party(SalasasaClient client) throws ReflectiveOperationException {
        if (client.userId % 2 == 0 && !acceptedInvite) {
            var invites = (Map<?, ?>) field(RankedParty.class, "invites").get(client.party);
            if (!invites.isEmpty()) {
                String id = invites.keySet().iterator().next().toString();
                Method respond = RankedParty.class.getDeclaredMethod("respond", String.class, boolean.class);
                respond.setAccessible(true);
                respond.invoke(client.party, id, true);
                LOG.info("ONLINE_MATCH_PARTY_ACCEPTED user={}", client.userId);
                acceptedInvite = true;
            }
        }
        if (client.userId % 2 == 1 && !startedParty) {
            var group = (JsonObject) field(RankedParty.class, "party").get(client.party);
            if (group.has("members") && group.getAsJsonArray("members").size() == 2) {
                client.party.send("queue");
                LOG.info("ONLINE_MATCH_PARTY_QUEUED user={}", client.userId);
                startedParty = true;
            }
        }
    }

    private void match(Minecraft mc, SalasasaClient client) throws ReflectiveOperationException {
        PlayBoard board = client.board;
        if (!board.active) return;
        if (!opening) {
            int players = RankedQueues.ALL.get(queue).players();
            if (board.playerCount() != players || board.viewer < 0 || board.viewer >= players)
                throw new AssertionError("Incorrect player count or viewer");
            for (int i = 0; i < players; i++) {
                var hand = hand(board, i);
                if (hand.isEmpty() || (i == board.viewer ? hand.stream().anyMatch(tile -> tile <= 0)
                        : hand.stream().anyMatch(tile -> tile > 0)))
                    throw new AssertionError("Opening hand privacy failed for viewer " + board.viewer + " seat " + i);
            }
            savedMatch = board.id;
            opening = true;
            LOG.info("ONLINE_MATCH_OPEN match={} queue={} seat={}/{}", savedMatch, queue, board.viewer, players);
            wait = 3;
            return;
        }
        if (cuts == 0 && !openingCaptured) {
            snap(mc, captureName("opening"));
            openingCaptured = true;
        }
        if (board.finished() && !board.finalRanks().isEmpty()) {
            if (!savedMatch.equals(board.id) || cuts == 0 || board.finalRanks().size() != board.playerCount())
                throw new AssertionError("Missing settlement, match ID or discard");
            LOG.info("ONLINE_MATCH_PASSED match={} seat={} cuts={} ranks={}", savedMatch, board.viewer, cuts, board.finalRanks());
            step = 7;
            wait = 4;
            return;
        }
        @SuppressWarnings("unchecked")
        List<String> options = (List<String>) OPTIONS.get(board);
        if (options.isEmpty()) return;
        var tiles = hand(board, board.viewer);
        if (queue.equals("qingque_elo_unlimited") && board.viewer == 0 && !withdrawalRequested) {
            var vote = new JsonObject();
            vote.addProperty("type", "gamestate/unlimited_end");
            vote.addProperty("gamestate_id", board.id);
            vote.addProperty("withdrawn", true);
            client.action(vote);
            withdrawalRequested = true;
        }
        if (options.contains("buhua")) {
            for (int tile : tiles) if (tile >= 51 && tile <= 58) {
                respond(board, "buhua", tile, null);
                return;
            }
        }
        if (options.contains(SichuanBoard.EXCHANGE)) {
            var largest = new ArrayList<Integer>();
            for (int suit = 1; suit <= 3; suit++) {
                var group = new ArrayList<Integer>();
                for (int tile : tiles) if (tile / 10 == suit) group.add(tile);
                if (group.size() > largest.size()) largest = group;
            }
            respond(board, SichuanBoard.EXCHANGE, 0, largest.subList(0, 3));
            return;
        }
        if (options.contains("dingque")) {
            var counts = new int[4];
            for (int tile : tiles) if (tile / 10 >= 1 && tile / 10 <= 3) counts[tile / 10]++;
            int suit = counts[1] <= counts[2] ? 1 : 2;
            respond(board, "dingque", counts[suit] <= counts[3] ? suit : 3, null);
            return;
        }
        for (String option : options) if (option.startsWith("hu_") || option.equals("nuki")) {
            boolean hongqueSupplement = option.equals("nuki") && RankedQueues.group(queue).equals("hongque");
            if (hongqueSupplement) respond(board, "supplement", 0, null);
            else respond(board, option,
                    option.equals("nuki") ? 44 : PlayBoard.number((JsonObject) ASK.get(board), "targetTile", 0), null);
            return;
        }
        if (options.contains("cut")) {
            for (int i = tiles.size() - 1; i >= 0; i--) if ((boolean) CAN_CUT.invoke(board, i)) {
                CHOOSE.invoke(board, i);
                cuts++;
                return;
            }
            return;
        }
        if (options.contains("ready") || options.contains("pass") || options.contains("force_pass")) {
            String action = options.contains("ready") ? "ready" : options.contains("pass") ? "pass" : "force_pass";
            respond(board, action, 0, null);
            return;
        }
        @SuppressWarnings("unchecked")
        List<Object> choices = (List<Object>) CHOICES.invoke(board);
        if (choices.size() == 1) {
            Method press = choices.getFirst().getClass().getDeclaredMethod("press");
            press.setAccessible(true);
            ((Runnable) press.invoke(choices.getFirst())).run();
        }
    }

    private static void respond(PlayBoard board, String action, int tile, List<Integer> selected)
            throws ReflectiveOperationException {
        RESPOND.invoke(board, action, tile, 0, selected);
    }

    @SuppressWarnings("unchecked")
    private static List<Integer> hand(PlayBoard board, int seat) throws ReflectiveOperationException {
        Object player = ((Object[]) SEATS.get(board))[seat];
        return (List<Integer>) field(player.getClass(), "hand").get(player);
    }

    private static Field field(Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Method method(String name, Class<?>... parameters) {
        try {
            Method method = PlayBoard.class.getDeclaredMethod(name, parameters);
            method.setAccessible(true);
            return method;
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void snap(Minecraft mc, String name) {
        Screenshot.grab(mc.gameDirectory, name, mc.getMainRenderTarget(), message -> LOG.info("{}", message.getString()));
    }
}
