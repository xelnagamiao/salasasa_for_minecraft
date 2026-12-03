package cn.satori.mahjong.client;

import cn.satori.mahjong.TableSeatEntity;
import cn.satori.mahjong.TableSeating;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;

/** Reopen a real cloud match from a chair after a vanilla dismount, starting in a copied legacy world. */
public final class ActivePublicReturn {
    static final boolean ENABLED = Boolean.getBoolean("salasasa.qa.activePublicReturn");
    private static volatile ActivePublicReturn camera;
    private final JsonObject proof = new JsonObject();
    private BlockPos chair;
    private int uid, viewer, cutTick, elapsed;
    private String game, label;
    private List<Integer> hand;
    private boolean stood, clickedSeat, reconnectClicked, submitted, done;
    private String progress = "";

    static void observePlatformPoll(net.minecraft.server.level.ServerLevel level, BlockPos center, Path report) {
        var run = camera;
        if (run == null || Files.exists(report.resolve("active-public-roster-cleared"))) return;
        try {
            var table = (cn.satori.mahjong.TableBlockEntity) level.getBlockEntity(center);
            var mixedField = table.session.getClass().getDeclaredField("mixed");
            mixedField.setAccessible(true);
            var mixed = mixedField.get(table.session);
            var snapField = mixed.getClass().getDeclaredField("snapshot");
            snapField.setAccessible(true);
            var snap = (JsonObject) snapField.get(mixed);
            if (!run.game.equals(SalasasaClient.str(snap, "game", "")) || !snap.has("winds")) return;
            var seats = snap.getAsJsonArray("seats");
            if (seats.asList().stream().anyMatch(s -> s.isJsonObject() && s.getAsJsonObject().get("uid").getAsInt() == run.uid)) return;
            if (snap.getAsJsonArray("winds").get(run.viewer).getAsInt() != run.uid)
                throw new AssertionError("Cloud no longer reserves the game wind");
            write(report.resolve("active-public-roster-cleared"), Long.toString(snap.get("sequence").getAsLong()));
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    public static void afterPacket(JsonObject packet) {
        if (camera == null || !camera.clickedSeat || !packet.has("game_info")) return;
        var info = packet.getAsJsonObject("game_info");
        if (!camera.game.equals(SalasasaClient.str(info, "gamestate_id", ""))) return;
        for (var raw : info.getAsJsonArray("players_info")) {
            var row = raw.getAsJsonObject();
            var tiles = row.getAsJsonArray("hand_tiles");
            if (row.get("player_index").getAsInt() == camera.viewer) {
                if (tiles == null || tiles.isEmpty() || tiles.asList().stream().anyMatch(t -> t.getAsInt() <= 0))
                    throw new AssertionError("Personal reconnect snapshot omits own hand");
                var faces = tiles.asList().stream().map(t -> t.getAsInt()).sorted().toList();
                if (!faces.equals(privateHand(SalasasaClient.INSTANCE.board)))
                    throw new AssertionError("Restored board disagrees with own reconnect snapshot");
                camera.proof.addProperty("reconnectPrivateSnapshotTiles", faces.size());
            } else if (tiles != null && tiles.asList().stream().anyMatch(t -> t.getAsInt() > 0)) {
                throw new AssertionError("Personal reconnect snapshot exposes another hand");
            }
        }
    }

    static void checkLegacyEntry(ServerPlayer player, Path report) {
        if (!ENABLED) return;
        var pos = player.position();
        if (pos.distanceToSqr(1.5, -60.0, 4.5) > .001 || player.isPassenger()
                || !player.level().noCollision(player, player.getBoundingBox()))
            throw new AssertionError("Old save did not put the host safely outside its chair: " + pos);
        write(report.resolve("legacy-entry.json"), "{\"x\":1.5,\"y\":-60,\"z\":4.5,\"clear\":true,\"mounted\":false}");
    }

    static boolean holdAutoMount(Path report, int peer) {
        return ENABLED && peer == 0 && Files.isRegularFile(report.resolve("active-public-stand"));
    }

    boolean drive(Minecraft mc, Path report, List<PlatformMatchTest.Peer> witnesses, Consumer<String> note) {
        if (done || !ENABLED || mc.player == null) return false;
        var c = SalasasaClient.INSTANCE;
        if (chair == null) {
            if (c.page != SalasasaClient.Page.GAME || !c.board.active || mc.screen == null
                    || !SalasasaClient.flag(c.seat, "platformPlaying")
                    || !(mc.player.getVehicle() instanceof TableSeatEntity seat)) return false;
            var cut = cutButton(mc);
            if (cut == null || witnesses.size() != 2) return false;
            long previousCutters = witnesses.getFirst().history.stream().filter(event -> event.has("do_action_info"))
                    .map(event -> event.getAsJsonObject("do_action_info"))
                    .filter(action -> action.has("cut_tile") && action.has("action_list")
                            && action.getAsJsonArray("action_list").asList().stream().anyMatch(a -> a.getAsString().equals("cut")))
                    .map(action -> action.get("action_player").getAsInt()).distinct().count();
            if (previousCutters != 4) return false;
            proof.addProperty("distinctPublicCuttersBeforeStanding", previousCutters);
            var ask = ask(c.board);
            if (!ask.has("action_tick") || !ask.has("action_list")
                    || ask.getAsJsonArray("action_list").asList().stream().noneMatch(a -> a.getAsString().equals("cut"))) return false;
            hand = privateHand(c.board);
            if (hand.stream().anyMatch(tile -> tile >= 51 && tile <= 58)) return false;
            if (!ownTiles(c.board).equals(hand.stream().map(PlayBoard::face).sorted().toList())) return true;
            uid = c.userId;
            viewer = c.board.viewer;
            game = c.board.id;
            cutTick = ask.get("action_tick").getAsInt();
            if (hand.isEmpty() || hand.stream().anyMatch(t -> t <= 0)) throw new AssertionError("Missing private hand");
            chair = TableSeating.chair(seat.center(), seat.direction());
            proof.addProperty("game", game);
            proof.addProperty("seat", viewer);
            proof.addProperty("askTickBeforeDismount", cutTick);
            proof.addProperty("ownTiles", hand.size());
            photo(mc, report, "before");
            write(report.resolve("active-public-stand"), "1");
            camera = this;
            note.accept("active public game prepared to stand, game=" + game + " viewer=" + viewer + " ask=" + cutTick);
            mc.screen.onClose();
            mc.options.keyShift.setDown(true);
            return true;
        }
        String current = c.page + " riding=" + (mc.player.getVehicle() instanceof TableSeatEntity seat ? seat.direction() : -1)
                + " uidMatched=" + (c.userId == uid) + " cloud=" + c.online + " pending=" + c.pending
                + " public=" + SalasasaClient.flag(c.seat, "publicRoom") + " active=" + SalasasaClient.flag(c.seat, "platformPlaying")
                + " bound=" + SalasasaClient.flag(c.seat, "bound") + " verified=" + c.seatSessionVerified
                + " board=" + c.board.active + " status=" + c.message;
        if (!current.equals(progress)) {
            progress = current;
            note.accept("public return " + elapsed + " " + current);
        }
        if (++elapsed > 900) throw new AssertionError("Active public reseat timed out after status " + proof + ": " + current);
        if (!stood) {
            if (mc.player.isPassenger() || c.pos != null || c.userId != 0) return true;
            mc.options.keyShift.setDown(false);
            stood = true;
            proof.addProperty("standingLoggedOut", true);
            photo(mc, report, "standing");
            return true;
        }
        if (!clickedSeat) {
            var cleared = report.resolve("active-public-roster-cleared");
            if (elapsed < 10 || !Files.exists(cleared)) return true;
            try { proof.addProperty("clearLobbyPollBeforeChairClick", Long.parseLong(Files.readString(cleared))); }
            catch (IOException e) { throw new UncheckedIOException(e); }
            var hit = chair.getCenter().add(0, .5, 0);
            mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, new BlockHitResult(hit, Direction.UP, chair, false));
            clickedSeat = true;
            proof.addProperty("clickedOwnChair", true);
            return true;
        }
        if (c.page == SalasasaClient.Page.RECONNECT && !reconnectClicked && mc.screen instanceof SalasasaScreen screen) {
            reconnectClicked = true;
            MixedPeerHarness.click(screen, net.minecraft.network.chat.Component.translatable("salasasa.ui.rejoin_match").getString());
            return true;
        }
        if (c.page != SalasasaClient.Page.GAME || !c.board.active || !(mc.player.getVehicle() instanceof TableSeatEntity)) return true;
        if (c.userId != uid || c.board.viewer != viewer || !game.equals(c.board.id) || c.spectator)
            throw new AssertionError("Reclaimed game, account, seat or perspective changed");
        if (!submitted) {
            var cut = cutButton(mc);
            if (cut == null) return true;
            var ask = ask(c.board);
            int restoredTick = ask.get("action_tick").getAsInt();
            var restored = privateHand(c.board);
            if (!proof.has("reconnectPrivateSnapshotTiles") || restoredTick < cutTick
                    || restoredTick == cutTick && !hand.equals(restored))
                throw new AssertionError("Restored private hand or pending action disagrees with the server");
            if (!ownTiles(c.board).equals(restored.stream().map(PlayBoard::face).sorted().toList())) return true;
            if (c.board.tiles().stream().anyMatch(t -> t.key().startsWith("hand-") && t.seat() != viewer && t.face() != PlayBoard.face(0)))
                throw new AssertionError("Another player's hand was visible");
            proof.addProperty("sameAccount", true);
            proof.addProperty("samePendingHand", restoredTick == cutTick && hand.equals(restored));
            proof.addProperty("restoredAskTick", restoredTick);
            cutTick = restoredTick;
            proof.addProperty("otherHandsHidden", true);
            photo(mc, report, "rejoined");
            label = cut.getMessage().getString();
            LanPeerHarness.press(cut);
            submitted = true;
            return true;
        }
        for (var packet : witnesses.getFirst().history) {
            var action = packet.getAsJsonObject("do_action_info");
            if (action == null || !action.has("cut_tile") || !action.has("action_tick")
                    || action.get("action_tick").getAsInt() != cutTick + 1 || action.get("action_player").getAsInt() != viewer
                    || !label.equals(PlayBoard.label(action.get("cut_tile").getAsInt()))) continue;
            proof.addProperty("confirmedCutTick", cutTick + 1);
            proof.addProperty("confirmedCutTile", action.get("cut_tile").getAsInt());
            proof.addProperty("button", label);
            photo(mc, report, "committed");
            write(report.resolve("active-public-return.json"), proof.toString());
            done = true;
            camera = null;
            note.accept("verified active cloud participant stood, reclaimed own chair and cut");
            return false;
        }
        return true;
    }

    private static Button cutButton(Minecraft mc) {
        if (!(mc.screen instanceof SalasasaScreen screen)) return null;
        return screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> b.active && b.getY() == screen.height - 24).findFirst().orElse(null);
    }

    private static JsonObject ask(PlayBoard board) {
        try {
            var field = PlayBoard.class.getDeclaredField("ask");
            field.setAccessible(true);
            return (JsonObject) field.get(board);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static List<Integer> ownTiles(PlayBoard board) {
        return board.tiles().stream().filter(t -> t.key().startsWith("hand-") && t.seat() == board.viewer)
                .map(t -> t.face()).sorted().toList();
    }

    private static List<Integer> privateHand(PlayBoard board) {
        try {
            var seats = PlayBoard.class.getDeclaredField("seats");
            seats.setAccessible(true);
            var own = ((Object[]) seats.get(board))[board.viewer];
            var hand = own.getClass().getDeclaredField("hand");
            hand.setAccessible(true);
            return ((List<?>) hand.get(own)).stream().map(Integer.class::cast).sorted().toList();
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static void write(Path file, String value) {
        try { Files.writeString(file, value); } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    private static void photo(Minecraft mc, Path report, String stage) {
        Screenshot.takeScreenshot(mc.getMainRenderTarget(), img -> {
            try (img) { img.writeToFile(report.resolve("active-public-" + stage + ".png")); }
            catch (IOException e) { throw new UncheckedIOException(e); }
        });
    }
}
