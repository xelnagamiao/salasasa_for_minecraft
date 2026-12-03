package cn.satori.mahjong.client;

import cn.salasasa.platform.*;
import cn.satori.mahjong.*;
import com.google.gson.*;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.nio.file.*;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** One real table owner and a separate, unseated observer on a loopback Salasasa platform. */
public final class TableStatusCapture implements ClientModInitializer {
    private static final BlockPos TABLE = new BlockPos(1, -60, 1);
    private static final Vec3 CAMERA = new Vec3(4.0, -60, 4.45);
    private static final String ROOM = "青竹茶室";
    private final Set<String> initiated = new HashSet<>();
    private final Map<String, Integer> visibleSince = new HashMap<>();
    private Path out;
    private JsonObject account;
    private boolean host, listening, positioned, mounted, watchRequested;
    private int tick;
    private String last = "";

    @Override public void onInitializeClient() {
        String role = System.getProperty("salasasa.qa.tableStatus");
        if (role == null || role.equals("library")) return;
        host = role.equals("host");
        if (!host && !role.equals("observer")) throw new IllegalArgumentException("Unknown capture role");
        if (!System.getProperty("salasasa.endpoint", "").startsWith("ws://127.0.0.1:"))
            throw new IllegalArgumentException("A loopback test platform is required");
        out = Path.of(System.getProperty("salasasa.qa.report"));
        try {
            var accounts = JsonParser.parseString(Files.readString(Path.of(System.getProperty("salasasa.qa.accounts")))).getAsJsonArray();
            account = accounts.get(host ? 0 : 1).getAsJsonObject();
        } catch (IOException error) { throw new UncheckedIOException(error); }
        if (host) ServerTickEvents.END_SERVER_TICK.register(server -> {
            try { server(server); } catch (IOException error) { throw new UncheckedIOException(error); }
        });
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            mc.options.pauseOnLostFocus = false;
            if (has("stop")) { mc.stop(); return; }
            if (mc.level == null || mc.player == null || ++tick % 3 != 0) return;
            var c = SalasasaClient.INSTANCE;
            String state = c.page + " logged=" + (c.userId > 0) + " bound=" + SalasasaClient.flag(c.seat, "bound")
                    + " published=" + SalasasaClient.flag(c.seat, "publicRoom") + " game=" + c.board.active;
            if (!state.equals(last)) { note(state); last = state; }
            if (host) owner(mc, c); else observer(mc, c);
        });
    }

    private void server(MinecraftServer server) throws IOException {
        var players = server.getPlayerList();
        var owner = players.getPlayerByName("TableCedar");
        if (owner == null || owner.tickCount < 12) return;
        var level = owner.level();
        if (!listening) {
            for (var p : BlockPos.betweenClosed(TABLE.offset(-6, -1, -6), TABLE.offset(6, -1, 6))) {
                boolean dark = p.getX() == -4 || p.getX() == 6 || p.getZ() == -4 || p.getZ() == 6;
                level.setBlockAndUpdate(p, (dark ? Blocks.SPRUCE_PLANKS : Blocks.BIRCH_PLANKS).defaultBlockState());
            }
            level.setBlockAndUpdate(TABLE, SatoriMahjong.table().defaultBlockState());
            TableAssembly.assemble(level, TABLE);
            TableSeating.furnish(level, TABLE);
            owner.teleportTo(0, TABLE.getY(), -2);
            server.setUsesAuthentication(false);
            server.getConnection().startTcpServerListener(InetAddress.getByName("127.0.0.1"), Integer.getInteger("salasasa.qa.port"));
            Files.createFile(out.resolve("listening"));
            listening = true;
        }
        var viewer = players.getPlayerByName("TableBamboo");
        if (viewer == null || viewer.tickCount < 12) return;
        if (!positioned) {
            viewer.teleportTo(CAMERA.x, CAMERA.y, CAMERA.z);
            positioned = true;
        }
        if (!mounted && has("01-empty-table.png")) {
            if (!TableSeating.sit(owner, TABLE, 2)) throw new AssertionError("Host could not sit");
            mounted = true;
        }
        if (!watchRequested && has("05-playing-world.png") && owner.getVehicle() instanceof TableSeatEntity chair) {
            if (TableSeating.sit(viewer, TABLE, chair.direction())) throw new AssertionError("Observer took the owner's seat");
            watchRequested = true;
        }
    }

    private void owner(Minecraft mc, SalasasaClient c) {
        if (mc.screen instanceof SocialScreen && c.tools.profile.has("user_settings")) {
            if (c.tools.profileUid != account.get("id").getAsInt()) throw new AssertionError("Wrong profile");
            shot(mc, "03-account-profile");
            if (has("03-account-profile.png") && initiated.add("back")) press(mc, "返回");
            return;
        }
        if (!(mc.screen instanceof SalasasaScreen screen)) return;
        if (c.page == SalasasaClient.Page.LOGIN) { login(mc, c); return; }
        if (c.page == SalasasaClient.Page.SEAT && !SalasasaClient.flag(c.seat, "created") && initiated.add("create")) {
            var room = new JsonObject();
            room.addProperty("preset", "intermediate");
            var options = LobbyRules.createGuobiao(ROOM, "intermediate", "dongfeng");
            options.addProperty("stepTimerValue", 35);
            options.addProperty("roundTimerValue", 60);
            room.add("options", options);
            c.local("createLocalRoom", room);
            return;
        }
        if (c.page == SalasasaClient.Page.SEAT && has("02-local-rules.png") && c.userId == 0 && initiated.add("account"))
            press(mc, "登录在线服务器");
        if (c.page == SalasasaClient.Page.SEAT && SalasasaClient.flag(c.seat, "bound") && !SalasasaClient.flag(c.seat, "publicRoom")) {
            mark("signed-without-publishing", "Authenticated and bound to the physical seat. Public room still false.");
            shot(mc, "03-account-seat");
            if (has("03-account-seat.png") && initiated.add("profile")) press(mc, "资料");
            if (has("03-account-profile.png") && has("03-account-local-world.png") && initiated.add("publish"))
                press(mc, "公开房间");
        }
        if (c.page != SalasasaClient.Page.ROOM || !SalasasaClient.flag(c.room, "minecraft_table")) return;
        String roomId = c.room.get("room_id").getAsString();
        mark("published", "room_id=" + roomId);
        if (!has("04-online-world.png")) return;
        var seats = c.tools.seatList();
        if (seats.size() != 4) return;
        for (int i = 0; i < seats.size(); ++i) {
            var seat = seats.get(i);
            if (!seat.isJsonPrimitive() || seat.getAsInt() < 0) {
                if (initiated.add("bot-" + i)) c.send(SalasasaProtocol.addBot(roomId, i, 0));
                return;
            }
        }
        if (initiated.add("start")) press(mc, "开始对局");
    }

    private void observer(Minecraft mc, SalasasaClient c) {
        if (mc.screen instanceof SalasasaScreen) {
            mc.options.hideGui = false;
            if (c.page == SalasasaClient.Page.WATCH && !c.watch.isEmpty()) {
                shot(mc, "05-watch-entry");
                if (has("05-watch-entry.png") && initiated.add("watch")) press(mc, "实时观战");
            } else if (c.page == SalasasaClient.Page.LOGIN) login(mc, c);
            else if (c.page == SalasasaClient.Page.GAME && c.spectator && c.board.active && c.userId > 0) {
                shot(mc, "05-authorized-watch");
                if (has("05-authorized-watch.png")) mark("done", "game_id=" + c.board.id + " target=" + c.watch + " viewer=" + c.board.viewer);
            }
            return;
        }
        if (mc.screen != null || mc.player.position().distanceTo(CAMERA) > .15) return;
        mc.options.hideGui = true;
        Vec3 delta = new Vec3(TABLE.getX() + .5, TABLE.getY() + .64, TABLE.getZ() + .5).subtract(mc.player.getEyePosition());
        float yaw = (float)Math.toDegrees(Math.atan2(-delta.x, delta.z));
        mc.player.setYRot(yaw);
        mc.player.setYHeadRot(yaw);
        mc.player.setXRot((float)-Math.toDegrees(Math.atan2(delta.y, Math.hypot(delta.x, delta.z))));
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getBlockPos().distSqr(TABLE) > 4
                || !(mc.level.getBlockEntity(TABLE) instanceof TableBlockEntity table)) return;
        String label = table.roomLabel();
        if (label.isEmpty() && table.gameId().isEmpty()) {
            if (tick > 80) shot(mc, "01-empty-table");
            return;
        }
        if (!label.contains(ROOM) || !label.contains("国标中级")) return;
        if (label.contains("实时观战") && has("04-online-world.png")) shot(mc, "05-playing-world");
        else if (label.contains("在线房间") && has("published")) shot(mc, "04-online-world");
        else if (!label.contains("在线房间")) {
            if (!has("02-local-rules.png") && (mc.level.getGameTime() / 60) % (label.split("\n").length - 1) == 1)
                shot(mc, "02-local-rules");
            if (has("signed-without-publishing")) shot(mc, "03-account-local-world");
        }
    }

    private void login(Minecraft mc, SalasasaClient c) {
        if (c.environment() != SalasasaEnvironment.LOCAL) { press(mc, "本地服务"); return; }
        if (!initiated.add("credentials")) return;
        var boxes = mc.screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).toList();
        boxes.getFirst().setValue(account.get("name").getAsString());
        boxes.get(1).setValue(account.get("password").getAsString());
        press(mc, "登录");
    }

    private void press(Minecraft mc, String text) {
        var button = mc.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> b.active && b.getMessage().getString().equals(text)).findFirst().orElseThrow(
                        () -> new AssertionError("Missing active control: " + text));
        LanPeerHarness.press(button);
    }

    private boolean has(String file) { return Files.isRegularFile(out.resolve(file)); }
    private void shot(Minecraft mc, String name) {
        if (tick - visibleSince.computeIfAbsent(name, key -> tick) < 12) return;
        if (!initiated.add("screenshot-" + name)) return;
        Screenshot.takeScreenshot(mc.getMainRenderTarget(), image -> {
            try (image) { image.writeToFile(out.resolve(name + ".png")); }
            catch (IOException error) { throw new UncheckedIOException(error); }
        });
    }
    private void mark(String file, String message) {
        if (has(file)) return;
        try { Files.writeString(out.resolve(file), message); }
        catch (IOException error) { throw new UncheckedIOException(error); }
    }
    private void note(String message) {
        try { Files.writeString(out.resolve(host ? "owner.log" : "observer.log"), message + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND); }
        catch (IOException error) { throw new UncheckedIOException(error); }
    }
}
