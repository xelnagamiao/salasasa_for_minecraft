package cn.satori.mahjong.client;

import static cn.satori.mahjong.client.SalasasaClientCapture.*;
import com.google.gson.JsonElement;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import org.lwjgl.glfw.GLFW;

/** Real menu input and authoritative room state at minimum and full-size GUI resolutions. */
final class RoomDesignCapture {
    private static final List<String> PRESETS = List.of("beginner", "intermediate", "advanced", "majsoul", "tenhou", "sichuan", "sichuan_exchange");
    private static final List<Integer> KINDS = List.of(0, 2, 3);

    static void run(ClientGameTestContext ctx) {
        var client = SalasasaClient.INSTANCE;
        ctx.getInput().setCursorPos(2, 2);
        for (var compact : List.of(false, true)) {
            resize(ctx, compact);
            ctx.runOnClient(RoomDesignCapture::checkSeat);
            shot(ctx, "seat-" + (compact ? "compact" : "wide"));
        }
        ctx.runOnClient(mc -> click(mc, "设定游戏规则"));
        waitPage(ctx, SalasasaClient.Page.RULES);
        ctx.runOnClient(mc -> {
            field(mc).setValue("");
            click(mc, "创建房间");
            if (client.page != SalasasaClient.Page.RULES || !client.message.equals(cn.salasasa.platform.PlatformText.tr("salasasa.ui.enter_a_room_name")))
                throw new AssertionError("Blank room name bypassed validation");
            field(mc).setValue("四风测试桌");
            var seed = field(mc, "随机种子");
            seed.setValue("123");
            click(mc, "创建房间");
            if (!client.message.equals(cn.salasasa.platform.PlatformText.tr("salasasa.ui.enter_0_or_a_64_digit_hexadecimal_seed_label")))
                throw new AssertionError("Short custom wall seed bypassed validation");
            seed.setValue("0");
            var step = field(mc, "步时");
            step.setValue("abc");
            click(mc, "创建房间");
            if (!client.message.contains(cn.salasasa.platform.PlatformText.tr("salasasa.ui.requires_a_whole_number")))
                throw new AssertionError("Non-numeric turn time bypassed validation");
            step.setValue("5");
            click(mc, "国标麻将");
            var event = new MouseButtonEvent(1, 1, new MouseButtonInfo(0, 0));
            if (!mc.screen.mouseClicked(event, false) || ((SalasasaScreen) mc.screen).choices.open()
                    || !client.preset.equals("beginner")) throw new AssertionError("Outside click selected an item");
            click(mc, "国标麻将");
        });
        shot(ctx, "rule-family-dropdown");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_DOWN);
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
        ctx.waitFor(mc -> client.preset.equals("majsoul") && !((SalasasaScreen) mc.screen).choices.open());
        ctx.runOnClient(mc -> {
            click(mc, "天凤规");
            if (!client.preset.equals("tenhou")) throw new AssertionError("Riichi sidebar ignored the selected preset");
            click(mc, "我想添加自己的麻将规则");
        });
        ctx.waitFor(mc -> mc.screen instanceof ConfirmLinkScreen);
        shot(ctx, "guide-confirm");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
        waitPage(ctx, SalasasaClient.Page.RULES);
        ctx.runOnClient(mc -> {
            if (!field(mc).getValue().equals("四风测试桌")) throw new AssertionError("Returning from the manual discarded draft fields");
            selectRoomPreset(mc, "sichuan");
            click(mc, "标准川麻");
        });
        shot(ctx, "rule-variant-dropdown");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
        ctx.waitFor(mc -> mc.screen instanceof SalasasaScreen s && !s.choices.open());
        shot(ctx, "sichuan-compact");
        ctx.runOnClient(mc -> click(mc, "标准川麻"));
        resize(ctx, false);
        ctx.runOnClient(mc -> {
            if (((SalasasaScreen) mc.screen).choices.open() || !field(mc).getValue().equals("四风测试桌"))
                throw new AssertionError("Resizing must close the old popup and keep the room name");
            selectRoomPreset(mc, "beginner");
            var step = field(mc, "步时");
            step.setValue("12");
            if (exact(mc, "初级场").getMessage().getStyle().getColor() != null)
                throw new AssertionError("Customized Guobiao step time still claims to be the preset");
            step.setValue("5");
            if (exact(mc, "初级场").getMessage().getStyle().getColor() == null)
                throw new AssertionError("Restoring Guobiao options did not highlight the matching preset");
        });
        shot(ctx, "rule-presets-wide");

        for (int i = 0; i < PRESETS.size(); i++) {
            String preset = PRESETS.get(i);
            int rounds = new int[]{1, 2, 4}[i % 3];
            if (i > 0) {
                ctx.runOnClient(mc -> click(mc, "设定游戏规则"));
                waitPage(ctx, SalasasaClient.Page.RULES);
            }
            boolean create = i == 0;
            ctx.runOnClient(mc -> {
                selectRoomPreset(mc, preset);
                click(mc, rounds == 4 ? "全庄" : rounds == 2 ? "半庄" : "东风");
                if (client.settings.get("gameround").getAsInt() != rounds) throw new AssertionError("Round count not selected");
                click(mc, create ? "创建房间" : "保存规则");
            });
            ctx.waitFor(mc -> client.page == SalasasaClient.Page.SEAT && SalasasaClient.flag(client.seat, "created")
                    && client.seat.get("preset").getAsString().equals(preset)
                    && client.seat.getAsJsonObject("options").get("gameround").getAsInt() == rounds);
        }
        ctx.runOnClient(mc -> checkRoom(mc, false));
        shot(ctx, "waiting-room-wide");
        resize(ctx, true);
        ctx.runOnClient(mc -> checkRoom(mc, false));
        shot(ctx, "waiting-room-compact");
        ctx.runOnClient(mc -> click(mc, "添加机器人"));
        ctx.waitFor(mc -> mc.screen instanceof SalasasaScreen s && s.choices.open());
        shot(ctx, "bot-dropdown-compact");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
        ctx.waitFor(mc -> mc.screen instanceof SalasasaScreen s && !s.choices.open());
        for (int i = 0; i < KINDS.size(); i++) {
            int kind = KINDS.get(i), total = i + 1;
            ctx.runOnClient(mc -> {
                var screen = mc.screen;
                click(mc, "添加机器人");
                if (screen != mc.screen || !((SalasasaScreen) screen).choices.open()) throw new AssertionError("Bot picker replaced the room");
                click(mc, RoomBotPicker.name(kind));
            });
            ctx.waitFor(mc -> botKinds().size() == total && botKinds().contains(kind));
        }
        ctx.runOnClient(mc -> {
            checkRoom(mc, true);
            if (!SalasasaClient.flag(client.seat, "canStart")) throw new AssertionError("Four ready players required");
        });
        shot(ctx, "waiting-room-speed-compact");
        resize(ctx, false);
        shot(ctx, "waiting-room-speed-wide");
    }

    static void resize(ClientGameTestContext ctx, boolean compact) {
        ctx.runOnClient(mc -> {
            mc.getWindow().setWindowed(compact ? 660 : 1280, compact ? 490 : 800);
            mc.options.guiScale().set(2);
            mc.resizeDisplay();
        });
        ctx.waitFor(mc -> compact ? mc.screen.width < 380 : mc.screen.width > 600);
    }

    private static EditBox field(Minecraft mc) {
        return field(mc, "房间名称");
    }

    private static EditBox field(Minecraft mc, String label) {
        return mc.screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast)
                .filter(f -> f.getMessage().getString().equals(label)).findFirst().orElseThrow();
    }

    private static void checkSeat(Minecraft mc) {
        var controls = buttons(mc);
        var cards = controls.stream().filter(WaitingSeat.class::isInstance).map(WaitingSeat.class::cast).toList();
        if (cards.size() != 4) throw new AssertionError("Expected four seated nameplates");
        for (var card : cards) {
            var actions = controls.stream().filter(SeatLobbyAction.class::isInstance).map(SeatLobbyAction.class::cast)
                    .filter(b -> b.chair() == card.chair()).toList();
            if (actions.size() != 2 || actions.stream().anyMatch(b -> b.getHeight() != card.getHeight()
                    || b.getY() != card.getBottom() + 1)) throw new AssertionError("Seat rows differ in height or baseline");
        }
    }

    private static Button exact(Minecraft mc, String name) {
        return buttons(mc).stream().filter(b -> b.getMessage().getString().equals(name)).findFirst().orElseThrow();
    }

    private static List<Integer> botKinds() {
        return SalasasaClient.INSTANCE.seat.getAsJsonArray("seats").asList().stream().map(JsonElement::getAsJsonObject)
                .filter(s -> SalasasaClient.flag(s, "bot")).map(s -> s.get("botKind").getAsInt()).toList();
    }

    private static void checkRoom(Minecraft mc, boolean bots) {
        var rules = exact(mc, "设定游戏规则");
        var publish = exact(mc, "公开房间");
        var leave = exact(mc, "离开座位");
        var start = exact(mc, "开始对局");
        if (rules.getRight() > publish.getX() || publish.getRight() > leave.getX() || leave.getRight() > start.getX()
                || rules.getY() != start.getY() || rules.getY() != leave.getY() || rules.getY() != publish.getY())
            throw new AssertionError("Room footer must be a single ordered row");
        if (!rules.active || !leave.active || publish.active || start.active != bots)
            throw new AssertionError("Unexpected local seat, publish, or host permissions");
        var list = mc.screen.children().stream().filter(RoomRulesList.class::isInstance)
                .map(RoomRulesList.class::cast).findFirst().orElseThrow();
        if (exact(mc, SalasasaClient.INSTANCE.accountLabel()).getBottom() >= list.getY() - 12)
            throw new AssertionError("Account button overlaps the room's caption");
        if (bots) {
            var speeds = buttons(mc).stream().filter(b -> b.getMessage().getString().startsWith("✓ ")).toList();
            if (speeds.size() != 1 || speeds.getFirst().getBottom() > rules.getY()
                    || speeds.getFirst().getY() < list.getBottom()) throw new AssertionError("Bot speed row overlaps room controls");
        }
    }

    private static void shot(ClientGameTestContext ctx, String name) {
        ctx.waitTicks(4);
        ctx.takeScreenshot("clip-room-design-" + name);
    }
}
