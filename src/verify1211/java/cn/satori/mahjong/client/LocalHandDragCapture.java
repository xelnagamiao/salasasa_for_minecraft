package cn.satori.mahjong.client;

import cn.salasasa.platform.LobbyRules;
import cn.satori.mahjong.TableSeating;
import cn.satori.mahjong.protocol.TableOrientation;
import cn.satori.mahjong.protocol.TableScene.Tile;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.GameType;

/** Drives the Minecraft input and local server paths for the manual hand arrangement. */
final class LocalHandDragCapture {
    private final SalasasaClient client = SalasasaClient.INSTANCE;
    private final BiConsumer<Minecraft, String> snap;
    private int phase, ticks, wait;
    private double startX, startY, endX, endY;
    private String held;
    private int physicalIndex;
    private int motionFrame;
    private boolean readySent;
    private List<Integer> canonical;
    private List<Tile> before;
    private final Path report = Path.of(System.getProperty("salasasa.handDragReport"));

    LocalHandDragCapture(BiConsumer<Minecraft, String> snap) {
        this.snap = snap;
    }

    boolean tick(Minecraft mc) throws IOException {
        if (++ticks > 1800) throw new AssertionError("Hand drag timed out at phase " + phase + ": " + client.message);
        if (wait > 0) { wait--; return false; }
        if (!(mc.screen instanceof SalasasaScreen screen)) return false;
        var board = client.board;
        switch (phase) {
            case 0 -> {
                var server = mc.getSingleplayerServer();
                var pos = client.pos.immutable();
                server.execute(() -> {
                    try {
                        server.setUsesAuthentication(false);
                        server.getConnection().startTcpServerListener(InetAddress.getLoopbackAddress(),
                                Integer.getInteger("salasasa.handDragPort"));
                        Files.createFile(report.resolve("listening"));
                    } catch (IOException ex) { throw new java.io.UncheckedIOException(ex); }
                });
                net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(s -> {
                    if (Files.exists(report.resolve("positioned"))) return;
                    var observer = s.getPlayerList().getPlayerByName("MahjongObserver");
                    var peer = s.getPlayerList().getPlayerByName("MahjongPeer");
                    if (observer == null || peer == null || observer.tickCount < 20 || peer.tickCount < 20) return;
                    observer.setGameMode(GameType.SPECTATOR);
                    observer.teleportTo(s.overworld(), 1.6, -57.05, 3.5, 161f, 43f);
                    peer.setGameMode(GameType.CREATIVE);
                    peer.teleportTo(s.overworld(), -.5, -59, -1.5, 0f, 20f);
                    if (!TableSeating.sit(peer, pos, 1)) throw new IllegalStateException("Second player could not sit");
                    try { Files.createFile(report.resolve("positioned")); }
                    catch (IOException ex) { throw new java.io.UncheckedIOException(ex); }
                });
                phase++;
            }
            case 1 -> {
                if (!Files.exists(report.resolve("positioned")) || !client.seat.has("seats")
                        || client.seat.getAsJsonArray("seats").asList().stream()
                        .noneMatch(s -> PlayBoard.text(s.getAsJsonObject(), "name").equals("MahjongPeer"))) break;
                var options = LobbyRules.tableConfig("beginner", new JsonObject());
                options.addProperty("use_flowers", false);
                options.addProperty("random_seed", "%064x".formatted(20261208));
                options.addProperty("local_mode", "casual");
                var request = new JsonObject();
                request.addProperty("preset", "beginner");
                request.add("options", options);
                client.local("createLocalRoom", request);
                wait = 8;
                phase++;
            }
            case 2 -> {
                if (!PlayBoard.bool(client.seat, "created")) break;
                int vacant = 0;
                var seats = client.seat.getAsJsonArray("seats");
                for (int i = 0; i < seats.size(); i++) if (!seats.get(i).getAsJsonObject().has("name")) {
                    vacant++;
                    if (vacant == 1)
                        RoomBotPicker.add(client, false, i, "", client.seat.get("roster_revision").getAsLong(), 0);
                }
                wait = 8;
                if (vacant == 0) {
                    var request = new JsonObject();
                    request.add("roster_revision", client.seat.get("roster_revision"));
                    if (!readySent) {
                        var server = mc.getSingleplayerServer();
                        var pos = client.pos.immutable();
                        request.addProperty("kind", "ready");
                        server.execute(() -> {
                            var guest = server.getPlayerList().getPlayerByName("MahjongPeer");
                            cn.satori.mahjong.TableSession.request(guest, new cn.satori.mahjong.HostedPackets.Request(
                                    guest.level().dimension(), pos, false, request.toString()));
                        });
                        readySent = true;
                        break;
                    }
                    if (!PlayBoard.bool(client.seat, "canStart")) break;
                    client.local("startLocalRoom", request);
                    wait = 100;
                    phase++;
                }
            }
            case 3 -> {
                if (!board.active || board.seatHand(board.viewer).size() < 10) break;
                var rotation = TableOrientation.sceneDegrees(board.viewer, SeatedCamera.direction());
                var regions = HandTilePicker.project(client.pos, rotation, board.tiles(), board.viewer, screen.width, screen.height)
                        .stream().sorted(java.util.Comparator.comparingInt(HandTilePicker.Region::left)).toList();
                var from = regions.get(2);
                var to = regions.get(8);
                startX = (from.left() + from.right()) / 2.0;
                startY = (from.top() + from.bottom()) / 2.0;
                endX = (to.left() + to.right()) / 2.0;
                endY = startY - 12;
                held = from.tile().key();
                physicalIndex = Integer.parseInt(held.substring(held.lastIndexOf('-') + 1));
                canonical = List.copyOf(board.seatHand(board.viewer));
                before = board.tiles();
                Files.writeString(report.resolve("tile"), board.viewer + " " + physicalIndex);
                snap.accept(mc, "01-before-hand-drag");
                wait = 18;
                phase++;
            }
            case 4 -> {
                pointer(mc, screen, startX, startY);
                board.hover((int) startX, (int) startY, screen.width, screen.height);
                if (!screen.mouseClicked(startX, startY, 0)) throw new AssertionError("Could not press hand tile");
                Files.createFile(report.resolve("hover"));
                wait = 20;
                phase++;
            }
            case 5 -> {
                double fraction = Math.min(1, ++motionFrame / 23.0);
                double x = startX + (endX - startX) * fraction;
                double y = startY + (endY - startY) * fraction;
                pointer(mc, screen, x, y);
                if (!screen.mouseDragged(x, y, 0, 0, 0))
                    throw new AssertionError("Minecraft screen did not accept the hand drag");
                if (motionFrame == 5) Files.createFile(report.resolve("drag"));
                if (motionFrame >= 23) {
                    wait = 20;
                    phase++;
                }
            }
            case 6 -> {
                var tile = find(board.renderHandDrags(board.tiles()), held);
                var original = find(before, held);
                if (tile.y() <= original.y() || Math.hypot(tile.x() - original.x(), tile.z() - original.z()) < 0.2)
                    throw new AssertionError("Held tile did not follow the pointer");
                snap.accept(mc, "02-during-hand-drag");
                screen.mouseReleased(endX, endY, 0);
                Files.createFile(report.resolve("release"));
                wait = 24;
                phase++;
            }
            case 7 -> {
                var tile = find(board.tiles(), held);
                var original = find(before, held);
                if (!canonical.equals(board.seatHand(board.viewer)))
                    throw new AssertionError("Manual order changed the canonical hand");
                if (Math.hypot(tile.x() - original.x(), tile.z() - original.z()) < 0.2)
                    throw new AssertionError("Server did not confirm the new visible hand order");
                snap.accept(mc, "03-after-hand-drag");
                phase++;
            }
            case 8 -> {
                if (Files.exists(report.resolve("observer.ok")) && Files.exists(report.resolve("peer.ok"))) return true;
            }
        }
        return false;
    }

    private static void pointer(Minecraft mc, SalasasaScreen screen, double x, double y) {
        Verify1211Capture.positionPointer(mc, x * mc.getWindow().getScreenWidth() / screen.width,
                y * mc.getWindow().getScreenHeight() / screen.height);
    }

    private static Tile find(List<Tile> tiles, String key) {
        return tiles.stream().filter(t -> t.key().equals(key)).findFirst().orElseThrow();
    }
}
