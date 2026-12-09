package cn.satori.mahjong.client;

import cn.salasasa.platform.LobbyRules;
import cn.salasasa.platform.SalasasaEnvironment;
import cn.salasasa.platform.SalasasaProtocol;
import cn.satori.mahjong.TableSeating;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.slf4j.LoggerFactory;

/** Exercises Minecraft and Salasasa on separate sockets using an isolated verification world. */
final class OnlineReconnectCapture {
    private static final BlockPos FIRST = new BlockPos(0, -60, 0);
    private static final BlockPos SECOND = FIRST.offset(8, 0, 0);
    private static final Path REPORT = Path.of(System.getProperty("salasasa.reconnectReport"));
    private static final int PORT = Integer.getInteger("salasasa.reconnectPort");
    private final java.util.concurrent.ExecutorService writer = Executors.newSingleThreadExecutor();
    private int phase, wait, ticks, frame;
    private long nextFrame;
    private String clip, game = "";
    private boolean discarded, readied;

    static void start() {
        var verify = new OnlineReconnectCapture();
        if ("host".equals(System.getProperty("salasasa.verifyReconnect"))) {
            ClientTickEvents.END_CLIENT_TICK.register(verify::host);
            ServerTickEvents.END_SERVER_TICK.register(server -> {
                try {
                    var player = server.getPlayerList().getPlayerByName("ReconnectPlayer");
                    if (player == null || player.tickCount < 20) return;
                    if (verify.consume("mc-drop")) {
                        player.connection.disconnect(Component.literal("验收：Minecraft 服务器连接已断开"));
                        return;
                    }
                    BlockPos target = verify.consume("sit-first") ? FIRST : verify.consume("sit-second") ? SECOND : null;
                    if (target == null) return;
                    player.setGameMode(GameType.CREATIVE);
                    player.teleportTo(server.overworld(), target.getX() + .5, -59, 3.5, 180f, 12f);
                    if (!TableSeating.sit(player, target, 0)) throw new AssertionError("Unable to sit at " + target);
                } catch (Throwable error) {
                    verify.failed(error);
                }
            });
        } else ClientTickEvents.END_CLIENT_TICK.register(verify::player);
    }

    private void host(Minecraft mc) {
        if (phase == 0 && mc.screen instanceof TitleScreen) {
            var settings = new LevelSettings("Salasasa Reconnect QA", GameType.CREATIVE, false,
                    Difficulty.PEACEFUL, true, new GameRules(), WorldDataConfiguration.DEFAULT);
            mc.createWorldOpenFlows().createFreshLevel("reconnect-qa", settings, WorldOptions.defaultWithRandomSeed(),
                    registries -> registries.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT)
                            .value().createWorldDimensions(), null);
            phase++;
        } else if (phase == 1 && mc.player != null && mc.getSingleplayerServer() != null) {
            var server = mc.getSingleplayerServer();
            phase++;
            server.execute(() -> {
                try {
                    Verify1211Capture.placeTable(server.overworld(), FIRST, "");
                    Verify1211Capture.placeTable(server.overworld(), SECOND, "");
                    server.overworld().setDayTime(6000L);
                    server.setUsesAuthentication(false);
                    server.getConnection().startTcpServerListener(InetAddress.getLoopbackAddress(), PORT);
                    signal("listening");
                } catch (Throwable error) {
                    failed(error);
                }
            });
        }
    }

    private void player(Minecraft mc) {
        if (phase < 0) return;
        try {
            capture(mc);
            if (++ticks > 3200) throw new AssertionError("Timed out in phase " + phase);
            if (wait > 0) {
                wait--;
                return;
            }
            var c = SalasasaClient.INSTANCE;
            switch (phase) {
                case 0 -> {
                    if (!(mc.screen instanceof TitleScreen)) return;
                    connect(mc);
                }
                case 1 -> {
                    if (mc.player == null) return;
                    signal("sit-first");
                }
                case 2 -> {
                    if (c.pos == null) return;
                    c.selectEnvironment(SalasasaEnvironment.LOCAL);
                    c.authenticate(SalasasaProtocol.login("ReconnectQA", "reconnect-fixture"));
                }
                case 3 -> {
                    if (c.userId == 0) return;
                    c.command("online");
                }
                case 4 -> {
                    if (!c.board.active || !c.online) return;
                    game = c.board.id;
                    startClip("01-platform-short");
                    wait = 30;
                }
                case 5 -> signal("platform-drop");
                case 6 -> {
                    if (!c.reconnectingGame()) return;
                    if (!(mc.screen instanceof SalasasaScreen)) throw new AssertionError("Reconnect UI disappeared");
                }
                case 7 -> {
                    if (!resumed(c)) return;
                    check(mc.player.isPassenger(), "Short reconnect kept the Minecraft seat");
                    wait = 36;
                }
                case 8 -> {
                    startClip("02-minecraft-rejoin");
                    wait = 25;
                }
                case 9 -> signal("mc-drop");
                case 10 -> {
                    if (mc.level != null) return;
                    wait = 34;
                }
                case 11 -> connect(mc);
                case 12 -> {
                    if (mc.player == null) return;
                    signal("sit-first");
                }
                case 13 -> {
                    if (!c.hasReturnOffer()) return;
                    check(!c.online && c.userId != 0, "Saved sign-in advertised while still at seat");
                    wait = 36;
                }
                case 14 -> {
                    click(mc, "salasasa.rejoin.abandon");
                    check(c.hasReturnOffer() && !Files.exists(REPORT.resolve("abandon-accepted")),
                            "Opening confirmation does not abandon the match");
                    wait = 46;
                }
                case 15 -> {
                    click(mc, "salasasa.rejoin.abandon_cancel");
                    check(c.page == SalasasaClient.Page.SEAT && c.hasReturnOffer(),
                            "Cancel preserves the offer on the seat screen");
                    wait = 30;
                }
                case 16 -> {
                    if (c.hasReturnOffer() && !c.returnInProgress()) {
                        click(mc, "salasasa.rejoin.resume");
                        return;
                    }
                    if (!resumed(c)) return;
                    if (!discarded) {
                        if (!(mc.screen instanceof SalasasaScreen screen)) return;
                        var tile = screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                                .filter(widget -> widget.active && widget.getY() == screen.height - 24)
                                .findFirst().orElse(null);
                        if (tile == null) return;
                        discarded = true;
                        click(screen, tile);
                        return;
                    }
                    if (!Files.exists(REPORT.resolve("discard-accepted"))) return;
                    wait = 35;
                }
                case 17 -> {
                    clip = null;
                    signal("close-for-next");
                }
                case 18 -> {
                    if (c.board.active) return;
                    if (!(mc.screen instanceof SalasasaScreen screen)) return;
                    screen.leave();
                    java.util.concurrent.CompletableFuture.delayedExecutor(400, java.util.concurrent.TimeUnit.MILLISECONDS)
                            .execute(() -> {
                                try { signal("sit-first"); }
                                catch (IOException error) { failed(error); }
                            });
                    wait = 35;
                }
                case 19 -> {
                    if (c.userId == 0 || !SalasasaClient.flag(c.seat, "bound")) return;
                    var local = new JsonObject();
                    local.addProperty("preset", "hongque");
                    local.add("options", LobbyRules.tableConfig("hongque", new JsonObject()));
                    c.local("createLocalRoom", local);
                }
                case 20 -> {
                    if (!SalasasaClient.flag(c.seat, "created")) return;
                    startClip("03-public-table-settlement");
                    wait = 25;
                }
                case 21 -> c.command("publishRoom");
                case 22 -> {
                    if (!c.handedOffRoom) return;
                    signal("start-public");
                }
                case 23 -> {
                    if (!c.board.active) return;
                    game = c.board.id;
                    wait = 38;
                }
                case 24 -> signal("mc-drop");
                case 25 -> {
                    if (mc.level != null) return;
                    wait = 34;
                }
                case 26 -> connect(mc);
                case 27 -> {
                    if (mc.player == null) return;
                    signal("sit-second");
                }
                case 28 -> {
                    if (!c.hasReturnOffer()) return;
                    check(SECOND.equals(c.pos), "Public game recovered from a different physical table");
                    wait = 27;
                }
                case 29 -> click(mc, "salasasa.rejoin.resume");
                case 30 -> {
                    if (!resumed(c) || !c.handedOffRoom || !c.board.hasBlockingResultOverlay()) return;
                    if (!readied) {
                        var ready = findButton(mc, "salasasa.ui.ready_label");
                        if (ready == null) return;
                        readied = true;
                        click((SalasasaScreen) mc.screen, ready);
                        return;
                    }
                    if (!Files.exists(REPORT.resolve("ready-accepted"))) return;
                    wait = 44;
                }
                case 31 -> {
                    startClip("04-game-ended");
                    wait = 24;
                }
                case 32 -> {
                    signal("finish-offline");
                    signal("mc-drop");
                }
                case 33 -> {
                    if (mc.level != null) return;
                    wait = 30;
                }
                case 34 -> connect(mc);
                case 35 -> {
                    if (mc.player == null) return;
                    signal("sit-second");
                }
                case 36 -> {
                    if (c.userId == 0 || !SalasasaClient.flag(c.seat, "bound")) return;
                    check(!c.hasReturnOffer(), "Finished game left no offer at seat");
                    wait = 30;
                }
                case 37 -> c.command("online");
                case 38 -> {
                    if (c.page != SalasasaClient.Page.ROOMS) return;
                    check(!c.hasReturnOffer() && !c.board.active && !c.returnInProgress(),
                            "Finished game opened a normal lobby");
                    wait = 48;
                }
                case 39 -> {
                    signal("offer-in-lobby");
                }
                case 40 -> {
                    if (!c.hasReturnOffer()) return;
                    check(c.page == SalasasaClient.Page.ROOMS, "Late offer overlays the existing lobby");
                    wait = 36;
                }
                case 41 -> {
                    click(mc, "salasasa.rejoin.abandon");
                    check(!Files.exists(REPORT.resolve("abandon-accepted")), "No request before explicit confirmation");
                    wait = 45;
                }
                case 42 -> click(mc, "salasasa.rejoin.abandon_confirm");
                case 43 -> {
                    if (!Files.exists(REPORT.resolve("abandon-accepted"))) return;
                    check(c.page == SalasasaClient.Page.ROOMS && !c.hasReturnOffer(),
                            "Confirmed abandonment dismisses the lobby popup");
                    wait = 36;
                }
                case 44 -> {
                    clip = null;
                    writer.execute(() -> {
                        try { signal("passed"); }
                        catch (IOException error) { failed(error); }
                    });
                    phase = -1;
                    return;
                }
                default -> throw new AssertionError("Unknown phase " + phase);
            }
            LoggerFactory.getLogger("SalasasaReconnectQA").info("Completed phase {}", phase);
            phase++;
        } catch (Throwable error) {
            failed(error);
        }
    }

    private boolean resumed(SalasasaClient client) {
        return client.board.active && game.equals(client.board.id) && client.online && !client.returnInProgress()
                && client.page == SalasasaClient.Page.GAME;
    }

    private void click(Minecraft mc, String translation) {
        var button = findButton(mc, translation);
        if (button == null) throw new AssertionError("Missing button " + translation);
        click((SalasasaScreen) mc.screen, button);
    }

    private Button findButton(Minecraft mc, String translation) {
        if (!(mc.screen instanceof SalasasaScreen screen)) throw new AssertionError("Missing Salasasa menu");
        String label = Component.translatable(translation).getString();
        return screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(widget -> widget.active && label.equals(widget.getMessage().getString())).findFirst().orElse(null);
    }

    private void click(SalasasaScreen screen, Button button) {
        if (!screen.mouseClicked(button.getX() + button.getWidth() / 2.0,
                button.getY() + button.getHeight() / 2.0, 0))
            throw new AssertionError("Button did not accept " + button.getMessage().getString());
    }

    private void startClip(String name) throws IOException {
        Files.createDirectories(REPORT.resolve(name));
        clip = name;
        frame = 0;
        nextFrame = 0;
    }

    private void capture(Minecraft mc) {
        long now = System.nanoTime();
        if (clip == null || now < nextFrame) return;
        nextFrame = now + 100_000_000L;
        var image = Screenshot.takeScreenshot(mc.getMainRenderTarget());
        Path path = REPORT.resolve(clip).resolve("%06d.png".formatted(frame++));
        writer.execute(() -> {
            try (image) { image.writeToFile(path); }
            catch (IOException error) { failed(error); }
        });
    }

    private void connect(Minecraft mc) {
        String address = "127.0.0.1:" + PORT;
        ConnectScreen.startConnecting(new TitleScreen(), mc, ServerAddress.parseString(address),
                new ServerData("Salasasa QA", address, ServerData.Type.OTHER), false, null);
    }

    private void signal(String name) throws IOException { Files.writeString(REPORT.resolve(name), ""); }
    private boolean consume(String name) throws IOException { return Files.deleteIfExists(REPORT.resolve(name)); }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private void failed(Throwable error) {
        phase = -1;
        LoggerFactory.getLogger("SalasasaReconnectQA").error("Reconnect verification failed", error);
        try { Files.writeString(REPORT.resolve("failed"), error.toString()); }
        catch (IOException ignored) {}
    }
}
