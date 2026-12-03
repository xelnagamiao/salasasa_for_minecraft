package cn.satori.mahjong.client;

import cn.satori.mahjong.SatoriMahjong;
import cn.satori.mahjong.TableAssembly;
import cn.satori.mahjong.TableSeating;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.BlockPos;

import java.util.List;
import java.util.Locale;

/** Native client renders the production JAR; only the remote platform endpoint is simulated. */
public final class SalasasaClientCapture implements FabricClientGameTest {
    private static final BlockPos CENTER = new BlockPos(0, -60, 0);

    @Override
    public void runTest(ClientGameTestContext context) {
        if (System.getProperty("salasasa.platformBots") != null) { PlatformBotCapture.run(context); return; }
        if (Boolean.getBoolean("salasasa.captureSurvivalCrafting")) { SurvivalTableCapture.run(context); return; }
        if (Boolean.getBoolean("salasasa.captureSocial")) { SocialPagesCapture.run(context); return; }
        if (System.getProperty("salasasa.localLobbyIdentity") != null) {
            LocalLobbyTest.run(context);
            return;
        }
        if (System.getProperty("salasasa.platformTest") != null) {
            PlatformMatchTest.run(context);
            return;
        }
        if (System.getProperty("salasasa.captureSeatAccount") != null) {
            SeatAccountCapture.run(context);
            return;
        }
        String previous = System.getProperty("salasasa.endpoint");
        try (var platform = new CaptureRoomService()) {
            System.setProperty("salasasa.endpoint", platform.uri());
            prepareWindow(context);
            try (var world = context.worldBuilder().create()) {
                world.getClientWorld().waitForChunksRender();
                world.getServer().runCommand("gamemode creative @a");
                world.getServer().runOnServer(server -> {
                    var level = server.overworld();
                    level.getChunkAt(CENTER);
                    level.setBlockAndUpdate(CENTER, SatoriMahjong.table().defaultBlockState());
                    TableAssembly.assemble(level, CENTER);
                });
                world.getServer().runCommand("tp @a 0.5 -60 4.5 180 18");
                context.waitTicks(16);
                frames(context, "01-sit", 0, 8);
                world.getServer().runOnServer(server -> {
                    var player = server.getPlayerList().getPlayers().getFirst();
                    if (!TableSeating.sit(player, CENTER, 0)) throw new AssertionError("Seat refused");
                });
                waitPage(context, SalasasaClient.Page.SEAT);
                if (System.getProperty("salasasa.captureRobbedKongViews") != null) {
                    RobbedKongViewsCapture.run(context,java.nio.file.Path.of(System.getProperty("salasasa.captureRobbedKongViews")));
                    return;
                }
                if (System.getProperty("salasasa.captureMixedCalls") != null) {
                    MixedNaturalCapture.run(context, java.nio.file.Path.of(System.getProperty("salasasa.captureMixedCalls")));
                    return;
                }
                if (System.getProperty("salasasa.captureNaturalCalls") != null) {
                    NaturalCallsCapture.run(context, java.nio.file.Path.of(System.getProperty("salasasa.captureNaturalCalls")));
                    return;
                }
                if (System.getProperty("salasasa.captureMixedSeats") != null) {
                    MixedSeatCapture.run(context, java.nio.file.Path.of(System.getProperty("salasasa.captureMixedSeats")));
                    return;
                }
                if (System.getProperty("salasasa.captureUiOverhaul") != null) {
                    UiOverhaulCapture.run(context, platform, System.getProperty("salasasa.captureUiOverhaul"));
                    return;
                }
                if (Boolean.getBoolean("salasasa.captureRankedEdges")) { RankedEdgesCapture.run(context); return; }
                if (Boolean.getBoolean("salasasa.captureRoomDesign")) { RoomDesignCapture.run(context); return; }
                if (Boolean.getBoolean("salasasa.captureFinalStandings")) { FinalStandingsCapture.run(context); return; }
                if (Boolean.getBoolean("salasasa.captureReplayControls")) { ReplayControlsCapture.run(context); return; }
                if (Boolean.getBoolean("salasasa.captureMeldVisibility")) { MeldVisibilityCapture.run(context); return; }
                if (Boolean.getBoolean("salasasa.captureOpeningFlowers")) { OpeningFlowerCapture.run(context); return; }
                if (Boolean.getBoolean("salasasa.captureLobbyBrowser")) { LobbyBrowserCapture.run(context); return; }
                if (Boolean.getBoolean("salasasa.captureQuickControls")) { QuickControlsCapture.run(context, platform); return; }
                if (Boolean.getBoolean("salasasa.captureEnglish")) { EnglishLobbyCapture.run(context); return; }
                if (Boolean.getBoolean("salasasa.captureLongStyle")) { SeatStyleCapture.longName(context); return; }
                if (Boolean.getBoolean("salasasa.captureJinluo")) { JinluoCapture.run(context); return; }
                if (Boolean.getBoolean("salasasa.captureWaitBadge")) { CurrentWaitCapture.run(context); return; }
                if (System.getProperty("salasasa.captureSocial") != null) {
                    SocialMenuCapture.run(context, java.nio.file.Path.of(System.getProperty("salasasa.captureSocial")));
                    return;
                }
                if (System.getProperty("salasasa.captureTools") != null) {
                    TableToolsCapture.run(context, java.nio.file.Path.of(System.getProperty("salasasa.captureTools")));
                    return;
                }
                String recording = System.getProperty("salasasa.captureReplay");
                if (recording != null) {
                    RecordedActions.capture(context, java.nio.file.Path.of(recording));
                    return;
                }
                verifyFreshSeat(context);
                if (Boolean.getBoolean("salasasa.captureLocalBots")) {LocalBotsCapture.run(context); return;}
                context.getInput().setCursorPos(3, 3);
                frames(context, "01-sit", 8, 32);
                transition(context, "04-optional-login", "连接服务器", SalasasaClient.Page.LOGIN);
                transition(context, "05-register-form", "注册账号", SalasasaClient.Page.REGISTER);
                String[] signup = {"table_guest", "sample-password", "guest@example.invalid", "sample-password"};
                context.runOnClient(mc -> mc.screen.setFocused(mc.screen.children().stream().filter(EditBox.class::isInstance).findFirst().orElseThrow()));
                for(int i=0;i<signup.length;i++) {
                    int fieldIndex=i;
                    context.runOnClient(mc -> {
                        var fields=mc.screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).toList();
                        if(fields.size()!=signup.length || fields.get(fieldIndex)!=mc.screen.getFocused())
                            throw new AssertionError("Registration Enter focus on field "+fieldIndex);
                    });
                    context.getInput().typeChars(signup[i]);
                    if(i==3)frames(context,"06-register-to-lobby",0,8);
                    context.getInput().pressKey(org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER);
                }
                waitPage(context,SalasasaClient.Page.ROOMS);
                frames(context,"06-register-to-lobby",8,32);
                context.waitFor(mc -> SalasasaClient.INSTANCE.rooms.size()==4);
                context.runOnClient(mc -> {
                    if (!visible(mc,"国标测试桌") || !visible(mc,"川麻换三张桌") || visible(mc,"血流测试桌")) throw new AssertionError("Default supported room filter");
                });
                frames(context,"07-filter-rooms",0,8);
                context.runOnClient(mc -> click(mc,"未支持规则"));
                context.runOnClient(mc -> {
                    if (!visible(mc,"血流测试桌") || visible(mc,"国标测试桌")) throw new AssertionError("Unsupported room filter");
                });
                frames(context,"07-filter-rooms",8,32);
                context.runOnClient(mc -> pressMatching(mc,"已支持规则",false,true));
                transition(context,"08-join-room","国标测试桌",SalasasaClient.Page.ROOM);
                context.runOnClient(mc->SalasasaClient.INSTANCE.command("offline"));
                waitPage(context,SalasasaClient.Page.SEAT);
                context.getInput().setCursorPos(3, 3);
                frames(context,"24-create-local-room",0,9);
                context.runOnClient(mc->click(mc,"设定游戏规则"));
                waitPage(context,SalasasaClient.Page.RULES);
                if(context.computeOnClient(mc->SalasasaClient.flag(SalasasaClient.INSTANCE.seat,"created")))throw new AssertionError("Opening rules prematurely created a room");
                frames(context,"24-create-local-room",9,20);
                context.getInput().pressKey(org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE);
                waitPage(context,SalasasaClient.Page.SEAT);
                verifyFreshSeat(context);
                context.runOnClient(mc->click(mc,"设定游戏规则"));
                waitPage(context,SalasasaClient.Page.RULES);
                context.runOnClient(mc->click(mc,"创建房间"));
                context.waitFor(mc->mc.screen instanceof SalasasaScreen && SalasasaClient.flag(SalasasaClient.INSTANCE.seat,"created"));
                frames(context,"24-create-local-room",20,32);
                transition(context, "02-local-rules", "设定游戏规则", SalasasaClient.Page.RULES);
                frames(context, "03-presets", 0, 4);
                var presets = List.of("intermediate", "advanced", "majsoul", "tenhou");
                for (int i = 0; i < presets.size(); i++) {
                    String preset = presets.get(i);
                    context.runOnClient(mc -> selectRoomPreset(mc, preset));
                    frames(context, "03-presets", 4+i*7, 11+i*7);
                }
                frames(context,"16-scroll-rules",0,8);
                for(int i=0;i<3;i++) {
                    context.runOnClient(mc -> {
                        if (!mc.screen.mouseScrolled(mc.screen.width / 2., mc.screen.height / 2., 0, -3))
                            throw new AssertionError("Expected a scrollable four-column rule grid");
                    });
                    frames(context,"16-scroll-rules",8+i*8,16+i*8);
                }
                context.runOnClient(mc -> selectRoomPreset(mc, "sichuan"));
                frames(context,"17-sichuan-presets",0,10);
                context.runOnClient(mc -> {
                    selectRoomPreset(mc, "sichuan_exchange");
                    var roomName = mc.screen.children().stream().filter(EditBox.class::isInstance)
                            .map(EditBox.class::cast).filter(b -> b.getMessage().getString().equals("房间名称")).findFirst().orElseThrow();
                    roomName.setValue("换三张测试桌");
                });
                frames(context,"17-sichuan-presets",10,24);
                context.runOnClient(mc -> click(mc,"保存规则"));
                waitPage(context, SalasasaClient.Page.SEAT);
                context.waitFor(mc -> "sichuan_exchange".equals(SalasasaClient.str(SalasasaClient.INSTANCE.seat,"preset",""))
                        && "换三张测试桌".equals(SalasasaClient.str(SalasasaClient.INSTANCE.seat.getAsJsonObject("options"),"roomname","")));
                frames(context,"17-sichuan-presets",24,32);
                verifyEnvironmentIsolation(context);
            }
        } finally {
            if(previous==null)System.clearProperty("salasasa.endpoint");
            else System.setProperty("salasasa.endpoint",previous);
        }
    }

    private static void verifyFreshSeat(ClientGameTestContext context) {
        context.runOnClient(mc -> {
            if (!visible(mc,"连接服务器") || !visible(mc,"设定游戏规则") || !visible(mc,SalasasaClient.INSTANCE.accountLabel())
                    || visible(mc,"准备本地对局") || visible(mc,"规则：") || visible(mc,"登录此席账号"))
                throw new AssertionError("The fresh table should have only its two entry points");
            var controls=buttons(mc);
            var login=controls.stream().filter(b->b.getMessage().getString().equals(SalasasaClient.INSTANCE.accountLabel())).findFirst().orElseThrow();
            var rules=controls.stream().filter(b->b.getMessage().getString().equals("设定游戏规则")).findFirst().orElseThrow();
            var connect=controls.stream().filter(b->b.getMessage().getString().equals("连接服务器")).findFirst().orElseThrow();
            var seats=controls.stream().filter(WaitingSeat.class::isInstance).toList();
            if(seats.size()!=4 || rules.getX()>=connect.getX() || rules.getY()!=connect.getY()
                    || login.getX()<=mc.screen.width/2 || seats.stream().anyMatch(b->login.getY()>=b.getY() || b.getBottom()>rules.getY()))
                throw new AssertionError("Wrong fresh seat controls or position");
            var profiles=controls.stream().filter(b->b.getMessage().getString().equals("资料")).toList();
            if(profiles.size()!=4 || profiles.stream().anyMatch(b->b.active))
                throw new AssertionError("Fresh unbound/empty seats must each have a disabled profile button");
        });
    }

    private static void verifyEnvironmentIsolation(ClientGameTestContext context) {
        context.runOnClient(mc -> {
            var client = SalasasaClient.INSTANCE;
            var original = client.environment();
            var other = original == cn.salasasa.platform.SalasasaEnvironment.LOCAL
                    ? cn.salasasa.platform.SalasasaEnvironment.OFFICIAL : cn.salasasa.platform.SalasasaEnvironment.LOCAL;
            client.openAccountPage(SalasasaClient.Page.LOGIN);
            mc.screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast)
                    .forEach(field -> field.setValue("sample-only"));
            click(mc, other == cn.salasasa.platform.SalasasaEnvironment.LOCAL ? "本地服务" : "远程服务");
            if (client.environment() != other || client.userId != 0 || client.socket != null)
                throw new AssertionError("Switching environment must detach the previous session");
            if (mc.screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast)
                    .anyMatch(field -> !field.getValue().isEmpty()))
                throw new AssertionError("Account fields carried over to another environment");
            client.selectEnvironment(original);
            var packet = new com.google.gson.JsonObject();
            packet.addProperty("salasasa", "watch");
            packet.addProperty("body", "1234/test-game");
            packet.addProperty("environment", other.id());
            client.accept(new cn.satori.mahjong.HostedPackets.State(mc.level.dimension(), CENTER, false, true,
                    packet.toString()), packet);
            if (!client.watchEnvironmentFixed() || client.environment() != other)
                throw new AssertionError("Remote spectator login must use the publisher's environment");
            click(mc, "实时观战");
            if (client.page != SalasasaClient.Page.LOGIN || buttons(mc).stream().anyMatch(button ->
                    button.active && button.getMessage().getString().endsWith("服务")))
                throw new AssertionError("Remote spectator account screen allowed switching the target environment");
            client.reset();
            if (client.environment() != original)
                throw new AssertionError("A remote watch target changed the player's preferred environment");
        });
    }

    static void prepareWindow(ClientGameTestContext context) {
        var reload = context.computeOnClient(mc -> {
            mc.options.pauseOnLostFocus=false;
            mc.getWindow().setWindowed(1280,800);
            mc.options.guiScale().set(2);
            mc.resizeDisplay();
            mc.getLanguageManager().setSelected("zh_cn");
            mc.options.languageCode="zh_cn";
            return mc.reloadResourcePacks();
        });
        context.waitFor(mc -> reload.isDone() && mc.getOverlay()==null, 1800);
        reload.join();
    }
    static void frames(ClientGameTestContext context,String slug,int start,int end) {
        String requested = System.getenv("SALASASA_CAPTURE_SCENES");
        if (requested != null && !requested.isBlank() && !List.of(requested.split(",")).contains(slug)) return;
        for (int i=start;i<end;i++) {
            context.waitTicks(2);
            context.takeScreenshot("clip-"+slug+"-"+String.format(Locale.ROOT,"%04d",i));
        }
    }
    private static void transition(ClientGameTestContext c,String slug,String button,SalasasaClient.Page target) {
        frames(c,slug,0,8);
        c.runOnClient(mc -> click(mc,button));
        waitPage(c,target);
        frames(c,slug,8,32);
    }
    static void waitPage(ClientGameTestContext c, SalasasaClient.Page page) {
        try {
            c.waitFor(mc -> mc.screen instanceof SalasasaScreen screen && screen.c.page==page);
        } catch (AssertionError e) {
            String state = c.computeOnClient(mc -> SalasasaClient.INSTANCE.page + " / " + SalasasaClient.INSTANCE.message);
            throw new AssertionError("Expected " + page + ", current screen: " + state, e);
        }
    }
    static List<Button> buttons(Minecraft mc) {
        return mc.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast).filter(b->b.visible).toList();
    }
    static boolean visible(Minecraft mc,String prefix) {
        return buttons(mc).stream().anyMatch(b->b.getMessage().getString().startsWith(prefix));
    }
    static void click(Minecraft mc,String prefix) { pressMatching(mc,prefix,false,false); }
    static void selectRoomPreset(Minecraft mc, String next) {
        String current = SalasasaClient.INSTANCE.preset;
        String currentFamily = family(current), nextFamily = family(next);
        if (!currentFamily.equals(nextFamily)) {
            click(mc, cn.salasasa.platform.PlatformText.tr("salasasa.rule." + currentFamily));
            click(mc, cn.salasasa.platform.PlatformText.tr("salasasa.rule." + nextFamily));
        }
        if (nextFamily.equals("sichuan")) {
            if (!SalasasaClient.INSTANCE.preset.equals(next)) {
                click(mc, cn.salasasa.platform.PlatformText.tr("salasasa.form." + SalasasaClient.INSTANCE.preset));
                click(mc, cn.salasasa.platform.PlatformText.tr("salasasa.form." + next));
            }
        } else click(mc, cn.salasasa.platform.PlatformText.tr("salasasa.form." + next));
        if (!SalasasaClient.INSTANCE.preset.equals(next)) throw new AssertionError("Missing selected rule preset " + next);
    }

    private static String family(String preset) {
        if (preset.startsWith("sichuan")) return "sichuan";
        return preset.equals("majsoul") || preset.equals("tenhou") ? "riichi" : "guobiao";
    }
    private static void pressMatching(Minecraft mc,String text,boolean suffix,boolean exact) {
        var button=buttons(mc).stream().filter(b->{
            String label=b.getMessage().getString();
            return b.active && (exact?label.equals(text):suffix?label.endsWith(text):label.startsWith(text));
        }).findFirst().orElseThrow(()->new AssertionError("Missing control "+text));
        press(mc,button);
    }
    static void press(Minecraft mc,Button button) {
        var screen=mc.screen;
        var event=new MouseButtonEvent(button.getX()+button.getWidth()/2.0,button.getY()+button.getHeight()/2.0,new MouseButtonInfo(0,0));
        if(!screen.mouseClicked(event,false))throw new AssertionError("Control did not accept click: "+button.getMessage().getString());
        screen.mouseReleased(event);
    }
}
