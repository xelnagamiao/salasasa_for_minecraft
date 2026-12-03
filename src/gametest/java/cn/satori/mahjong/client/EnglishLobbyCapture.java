package cn.satori.mahjong.client;

import static cn.satori.mahjong.client.SalasasaClientCapture.*;

import cn.salasasa.platform.PlatformText;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;

final class EnglishLobbyCapture {
    private static void checkOutcome(String expected) {
        for (var id : new String[] {"liuju", "ryuukyoku"})
            if (!expected.equals(SalasasaClient.INSTANCE.board.handPattern(id)))
                throw new AssertionError("Unlocalized exhaustive draw " + id);
    }

    static void run(ClientGameTestContext context) {
        context.getInput().setCursorPos(2, 2);
        checkSeat(context, "设定游戏规则", "连接服务器", "空位");
        context.runOnClient(mc -> checkOutcome("荒牌流局"));
        snap(context, "seat-zh");
        if (Boolean.getBoolean("salasasa.captureSeatGeometry")) seatViews(context, "zh");
        useEnglish(context);
        checkSeat(context, "Set game rules", "Connect to server", "Empty");
        context.runOnClient(mc -> checkOutcome("Exhaustive draw"));
        snap(context, "seat-en");
        if (Boolean.getBoolean("salasasa.captureSeatGeometry")) {
            seatViews(context, "en");
            return;
        }
        compact(context, "seat-compact-en");

        context.runOnClient(mc -> {
            for (String family : new String[] {"changsha", "nanchang"}) {
                var room = new JsonObject();
                room.addProperty("room_rule", family);
                room.addProperty("sub_rule", family + "/standard");
                String expected = family.equals("changsha") ? "Changsha Mahjong" : "Nanchang Mahjong";
                if (!expected.equals(SalasasaScreen.ruleName(room))) throw new AssertionError("Regional rules: " + family);
            }
            if (!PlatformText.notice("密码错误").getString().equals("Incorrect password")
                    || !PlatformText.tableLine("在线房间 · 国标初级 · 东京牌友", 0).endsWith(" · 东京牌友"))
                throw new AssertionError("Localized server text or user-supplied room name");
            click(mc, SalasasaClient.INSTANCE.accountLabel());
        });
        waitPage(context, SalasasaClient.Page.LOGIN);
        snap(context, "login-en");
        context.getInput().pressKey(org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE);
        waitPage(context, SalasasaClient.Page.SEAT);
        context.runOnClient(mc -> click(mc, "Set game rules"));
        waitPage(context, SalasasaClient.Page.RULES);
        context.runOnClient(mc -> {
            if (!visible(mc, "Create room") || mc.screen.children().stream()
                    .noneMatch(w -> w instanceof EditBox e && e.getMessage().getString().equals("Room name")))
                throw new AssertionError("Room name or form action is not in English");
        });
        snap(context, "rules-en");
        compact(context, "rules-compact-en");
        context.runOnClient(mc -> click(mc, "Create room"));
        context.waitFor(mc -> mc.screen instanceof SalasasaScreen && SalasasaClient.flag(SalasasaClient.INSTANCE.seat, "created"));
        context.runOnClient(mc -> {
            if (buttons(mc).stream().filter(b -> b.getMessage().getString().equals("Add bot")).count() != 3)
                throw new AssertionError("Expected three English bot controls");
        });
        snap(context, "room-en");
        compact(context, "room-compact-en");
        context.runOnClient(mc -> click(mc, "Add bot"));
        context.waitFor(mc -> mc.screen instanceof SalasasaScreen s && s.choices.open() && visible(mc,"Mahjong Robert"));
        context.runOnClient(mc -> click(mc, "Mahjong Robert"));
        context.waitFor(mc -> mc.screen instanceof SalasasaScreen && visible(mc, "1.5s"));
        setSpeed(context, "slow", "1.5s");
        snap(context, "room-speed-slow-en");
        compact(context, "speed-compact-en");
        setSpeed(context, "fast", "0.5s");
        snap(context, "room-speed-fast-en");
        for (int added = 1; added < 3; added++) {
            int remaining = 2 - added;
            context.runOnClient(mc -> click(mc, "Add bot"));
            context.waitFor(mc -> mc.screen instanceof SalasasaScreen s && s.choices.open() && visible(mc,"Mahjong Robert"));
            context.runOnClient(mc -> click(mc, "Mahjong Robert"));
            context.waitFor(mc -> mc.screen instanceof SalasasaScreen && buttons(mc).stream()
                    .filter(b -> b.getMessage().getString().equals("Add bot")).count() == remaining);
        }
        context.waitFor(mc -> SalasasaClient.flag(SalasasaClient.INSTANCE.seat, "canStart"));
        context.runOnClient(mc -> click(mc, "Start match"));
        // A fresh instance can spend more than the default test window unpacking
        // and starting the bundled rules interpreter.
        context.waitFor(mc -> SalasasaClient.INSTANCE.page == SalasasaClient.Page.GAME &&
                SalasasaClient.INSTANCE.board.active && visible(mc, "Scoreboard"), 2400);
        context.waitTicks(75);
        snap(context, "game-en");
    }

    private static void useEnglish(ClientGameTestContext context) {
        var loaded = context.computeOnClient(mc -> {
            mc.getLanguageManager().setSelected("en_us");
            mc.options.languageCode = "en_us";
            return mc.reloadResourcePacks();
        });
        context.waitFor(mc -> loaded.isDone() && mc.getOverlay() == null);
        loaded.join();
        context.runOnClient(mc -> ((SalasasaScreen) mc.screen).refresh());
    }

    /** Mount the same real Minecraft player on each production chair and restore the host's original seat. */
    private static void seatViews(ClientGameTestContext context, String locale) {
        String[] compass = {"south", "west", "north", "east"};
        for (int next : new int[] {0, 1, 2, 3, 0}) {
            var moved = context.computeOnClient(mc -> mc.getSingleplayerServer().submit(() -> {
                var player = mc.getSingleplayerServer().getPlayerList().getPlayers().getFirst();
                return cn.satori.mahjong.TableSeating.sit(player, new net.minecraft.core.BlockPos(0, -60, 0), next);
            }));
            context.waitFor(mc -> moved.isDone());
            if (!moved.join()) throw new AssertionError("Failed to mount chair " + next);
            context.waitFor(mc -> mc.screen instanceof SalasasaScreen && buttons(mc).stream()
                    .filter(WaitingSeat.class::isInstance).map(WaitingSeat.class::cast)
                    .anyMatch(s -> s.chair() == next && s.host()));
            snap(context, "card-" + locale + "-" + compass[next]);
        }
    }

    private static void compact(ClientGameTestContext context, String label) {
        RoomDesignCapture.resize(context, true);
        snap(context, label);
        RoomDesignCapture.resize(context, false);
    }

    private static void setSpeed(ClientGameTestContext context, String value, String label) {
        context.runOnClient(mc -> {
            String selectedBefore = buttons(mc).stream().filter(b -> b.getMessage().getString().startsWith("✓ "))
                    .findFirst().orElseThrow().getMessage().getString();
            click(mc, label);
            if (!visible(mc, selectedBefore) || visible(mc, "✓ " + label))
                throw new AssertionError("Speed was selected before the server acknowledged it");
        });
        context.waitFor(mc -> value.equals(SalasasaClient.str(SalasasaClient.INSTANCE.seat.getAsJsonObject("options"), "bot_speed", ""))
                && visible(mc, "✓ " + label));
    }

    private static void checkSeat(ClientGameTestContext context, String rules, String connect, String empty) {
        context.runOnClient(mc -> {
            if (!visible(mc, rules) || !visible(mc, connect)) throw new AssertionError("Seat commands in selected language");
            var seats = buttons(mc).stream().filter(WaitingSeat.class::isInstance).map(WaitingSeat.class::cast).toList();
            if (seats.size() != 4 || seats.stream().filter(s -> s.getMessage().getString().contains(empty)).count() != 3
                    || seats.stream().anyMatch(Button::isFocused) || seats.stream().anyMatch(s -> s.getHeight() != SeatLobbyLayout.ACTION_HEIGHT))
                throw new AssertionError("One seated host and three centered empty cards matching the action-row height");
        });
    }

    private static void snap(ClientGameTestContext context, String name) {
        context.waitTicks(8);
        context.takeScreenshot("clip-l10n-" + name);
    }
}
