package cn.satori.mahjong.client;

import cn.satori.mahjong.HostedNativeFixture;
import cn.satori.mahjong.HostedPackets;
import cn.satori.mahjong.TableSeating;
import cn.satori.mahjong.protocol.LocalTableSessionsFixture;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;

final class SatoriHostedCapture {
    private final BlockPos table;
    private final HttpClient fixtureClient = HttpClient.newHttpClient();
    private final boolean sichuan = Boolean.getBoolean("salasasa.verifySatoriSichuan");
    private int stage, ticks;
    private CompletableFuture<HttpResponse<String>> response;
    private String tableId;

    SatoriHostedCapture(BlockPos table) {
        this.table = table;
    }

    boolean tick(Minecraft mc, BiConsumer<Minecraft, String> snap) {
        if (HostedNativeFixture.http == null) throw new AssertionError("Fixture server failed to initialize");
        if (HostedNativeFixture.http.failure != null) throw new AssertionError(HostedNativeFixture.http.failure);
        if (++ticks > 600) throw new AssertionError("Timed out at Satori stage " + stage + " screen=" + mc.screen
                + " message=" + SatoriClient.TABLES.active().message);
        var client = SatoriClient.TABLES.active();
        switch (stage) {
            case 0 -> {
                client.account.api.close();
                client.account.api = LocalTableSessionsFixture.hostedApi();
                use(mc, table.offset(1, 0, 1), true, new ItemStack(Items.RED_DYE));
            }
            case 1 -> {
                if (!(mc.screen instanceof ControlScreen screen) || ticks < 8) return false;
                if (!screen.position.equals(table) || mc.player.isPassenger())
                    throw new AssertionError("Shift with a held item did not target the standing table console");
                snap.accept(mc, "satori-account-from-standing");
                screen.onClose();
                use(mc, TableSeating.chair(table, 0), false);
                stage = 69;
            }
            case 70 -> {
                if (!(mc.screen instanceof HostedLobbyScreen screen) || !client.seated() || ticks < 15) return false;
                if (client.hosted.configured() || button(mc, "hosted.game") == null || !screen.statusMessage().isEmpty())
                    throw new AssertionError("Unconfigured table has incorrect navigation or a duplicate prompt");
                snap.accept(mc, "satori-account-from-seat");
                click(mc, "control.title");
            }
            case 71 -> {
                if (!(mc.screen instanceof ControlScreen screen) || ticks < 8) return false;
                if (!mc.player.isPassenger() || button(mc, "hosted.game") == null)
                    throw new AssertionError("Account settings opened without a route back to the seated game");
                snap.accept(mc, "satori-account-login-seated");
                var fields = mc.screen.children().stream().filter(EditBox.class::isInstance)
                        .map(EditBox.class::cast).toList();
                fields.get(0).setValue("shared@example.test");
                fields.get(1).setValue("synthetic-password");
                screen.refreshButtons();
                click(mc, "account.login");
                stage = 1;
            }
            case 2 -> {
                if (!(mc.screen instanceof ControlScreen screen) || screen.client.busy
                        || button(mc, "control.no_ai") == null) return false;
                snap.accept(mc, "satori-console-keys");
                click(mc, "control.no_ai");
            }
            case 3 -> {
                if (!(mc.screen instanceof ControlScreen screen) || screen.client.busy) return false;
                click(mc, "hosted.game");
                if (!(mc.screen instanceof HostedLobbyScreen) || !client.seated())
                    throw new AssertionError("Returning to the game left the seat");
                stage = 29;
            }
            case 32 -> {
                if (!(mc.screen instanceof ControlScreen screen) || screen.client.busy) return false;
                var key = mc.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                        .filter(b -> b.getMessage().getString().contains("sk_***0010")).findFirst().orElse(null);
                if (key == null || !key.active) return false;
                key.onPress();
                stage = 3;
            }
            case 4 -> {
                if (!(mc.screen instanceof ControlScreen screen) || screen.client.busy) return false;
                if (mc.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                        .noneMatch(b -> b.getMessage().getString().startsWith("[x]") && b.getMessage().getString().contains("0010"))) return false;
                mc.screen.onClose();
                use(mc, TableSeating.chair(table, 0), false);
            }
            case 5 -> {
                if (!readyLobby(mc, client)) return false;
                snap.accept(mc, "satori-riichi-preparation");
                String packet = client.hosted.packet.toString();
                if (packet.contains("synthetic-password") || packet.contains("synthetic-selected-key") || client.user() != null)
                    throw new AssertionError("Shared Satori identity reached the play screen");
                tableId = client.hosted.packet.get("table_id").getAsString();
                click(mc, "rules.riichi");
            }
            case 6 -> {
                if (!readyLobby(mc, client) || !rule(client, "sichuan")) return false;
                snap.accept(mc, "satori-sichuan-preparation");
                click(mc, "help.title");
            }
            case 7 -> {
                if (!(mc.screen instanceof MahjongHelpScreen)) return false;
                snap.accept(mc, "satori-sichuan-help");
                mc.screen.onClose();
            }
            case 8 -> {
                if (!readyLobby(mc, client)) return false;
                if (!sichuan) click(mc, "rules.sichuan");
            }
            case 9, 10, 11 -> {
                if (!readyLobby(mc, client) || !rule(client, sichuan ? "sichuan" : "riichi")) return false;
                if (client.hosted.table().getAsJsonArray("seats").asList().stream()
                        .filter(e -> e.getAsJsonObject().get("kind").getAsString().equals("ai")).count() != stage - 9) return false;
                click(mc, "hosted.add_ai");
            }
            case 12 -> {
                if (!readyLobby(mc, client) || button(mc, "hosted.add_ai") != null) return false;
                snap.accept(mc, "satori-ai-ready");
                click(mc, "hosted.ready");
            }
            case 13 -> {
                if (!(mc.screen instanceof SeatedTableScreen) || client.view == null || !client.canAct()) return false;
                snap.accept(mc, "satori-playing");
                var tiles = TableViewTiles.sample(client, table, mc.gameRenderer.getMainCamera().getPosition(), client.scene.now());
                if (tiles.stream().noneMatch(t -> t.key().startsWith("hand-") && t.seat() == client.view.viewerSeat
                        && t.pitch() == HandViewMode.current().pitch))
                    throw new AssertionError("Shared hand view mode was not applied to the Satori hand");
                var configuredMode = HandViewMode.current();
                HandViewMode.set(HandViewMode.STANDARD);
                try {
                    var standing = TableViewTiles.sample(client, table, mc.gameRenderer.getMainCamera().getPosition(), client.scene.now());
                    if (standing.stream().noneMatch(t -> t.key().startsWith("hand-") && t.seat() == client.view.viewerSeat
                            && t.pitch() == HandViewMode.STANDARD.pitch))
                        throw new AssertionError("Satori did not return to standard standing tiles");
                } finally {
                    HandViewMode.set(configuredMode);
                }
                if (sichuan) {
                    var exchange = client.view.actions().stream().filter(a -> a.type().equals("exchange_three")).findFirst().orElseThrow();
                    var handSlots = client.view.handSlots();
                    for (var slot : exchange.display().getAsJsonArray("consume_slot_ids")) {
                        String key = handSlots.entrySet().stream()
                                .filter(entry -> entry.getValue().equals(slot.getAsString()))
                                .findFirst().orElseThrow().getKey();
                        var hand = mc.screen.children().stream().filter(HandTileButton.class::isInstance)
                                .map(HandTileButton.class::cast).filter(t -> t.tileKey.equals(key)).findFirst().orElseThrow();
                        hand.onPress();
                    }
                    stage = 47;
                    break;
                }
                var tile = mc.screen.children().stream().filter(HandTileButton.class::isInstance)
                        .map(HandTileButton.class::cast).filter(t -> t.visible && t.active).findFirst().orElse(null);
                if (tile == null) return false;
                tile.onPress();
            }
            case 14 -> {
                if (HostedNativeFixture.http.commands.isEmpty() || client.busy) return false;
                if (!sichuan) {
                    click(mc, "menu.open");
                    click(mc, "seat.leave");
                    stage = 59;
                    break;
                }
                response = fixtureClient.sendAsync(fixtureRequest("finish", true), HttpResponse.BodyHandlers.ofString());
            }
            case 15 -> {
                if (!(mc.screen instanceof MatchResultScreen) || response == null || !response.isDone()) return false;
                if (response.join().statusCode() != 200) throw new AssertionError("Fixture failed to finish game");
                var confirm = button(mc, "hosted.confirm");
                if (confirm == null || !confirm.active) return false;
                stage = 39;
            }
            case 16 -> {
                if (!readyLobby(mc, client) || !client.hosted.phase().equals("preparing")) return false;
                snap.accept(mc, "satori-return-to-table");
                click(mc, "seat.leave");
            }
            case 17 -> {
                if (mc.player.isPassenger()) return false;
                var server = mc.getSingleplayerServer();
                server.execute(() -> server.overworld().destroyBlock(table, false));
            }
            case 18 -> response = fixtureClient.sendAsync(fixtureRequest("hosted", false), HttpResponse.BodyHandlers.ofString());
            case 19 -> {
                if (!response.isDone()) return false;
                var state = com.google.gson.JsonParser.parseString(response.join().body()).getAsJsonObject();
                if (state.getAsJsonArray("released").asList().stream().noneMatch(e -> e.getAsString().equals(tableId))) {
                    stage--;
                    return false;
                }
                return true;
            }
            case 30 -> {
                if (!readyLobby(mc, client)) return false;
                var addAi = button(mc, "hosted.add_ai");
                if (addAi == null || addAi.active || client.hosted.packet.get("ai_enabled").getAsBoolean())
                    throw new AssertionError("Satori offered AI without an API key");
                snap.accept(mc, "satori-no-ai-key");
                click(mc, "seat.leave");
            }
            case 31 -> {
                if (mc.player.isPassenger()) return false;
                use(mc, table, true);
            }
            case 40 -> {
                if (ticks < 5) return false;
                snap.accept(mc, "satori-result");
                click(mc, "hosted.confirm");
                stage = 15;
            }
            case 48 -> {
                var exchange = button(mc, "action.exchange_three");
                if (exchange == null || !exchange.active) return false;
                snap.accept(mc, "satori-sichuan-exchange");
                exchange.onPress();
                stage = 49;
            }
            case 50 -> {
                if (!(mc.screen instanceof SeatedTableScreen) || client.view == null || !client.canAct()
                        || client.view.actions().stream().noneMatch(a -> a.type().equals("dingque"))) return false;
                var dingque = button(mc, "action.dingque.0");
                if (dingque == null || !dingque.active) return false;
                snap.accept(mc, "satori-sichuan-dingque");
                dingque.onPress();
            }
            case 51 -> {
                if (!(mc.screen instanceof SeatedTableScreen) || client.view == null || !client.canAct()
                        || client.view.actions().stream().noneMatch(a -> a.type().equals("dahai"))) return false;
                var tile = mc.screen.children().stream().filter(HandTileButton.class::isInstance)
                        .map(HandTileButton.class::cast).filter(t -> t.visible && t.active).findFirst().orElse(null);
                if (tile == null) return false;
                tile.onPress();
                stage = 13;
            }
            case 60 -> {
                if (mc.player.isPassenger() || client.game != null || client.view != null) return false;
                use(mc, table, true);
            }
            case 61 -> {
                if (!(mc.screen instanceof ControlScreen screen) || screen.client.busy) return false;
                var matches = mc.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                        .filter(b -> b.getMessage().getString().equals(Component.translatable("satori.control.matches", 1).getString()))
                        .findFirst().orElse(null);
                if (matches == null || !matches.active) return false;
                matches.onPress();
            }
            case 62 -> {
                var highlight = button(mc, "control.highlight");
                if (highlight == null || !highlight.active) return false;
                snap.accept(mc, "satori-console-live-match");
                highlight.onPress();
            }
            case 63 -> {
                if (mc.screen != null) return false;
                var block = (cn.satori.mahjong.TableBlockEntity) mc.level.getBlockEntity(table);
                if (block == null || !SatoriClient.TABLES.worldTables.highlighted(block)) return false;
                snap.accept(mc, "satori-live-table-highlight");
                use(mc, TableSeating.chair(table, 0), false);
            }
            case 64 -> {
                if (!(mc.screen instanceof SeatedTableScreen) || client.view == null || !client.canAct()) return false;
                if (!client.view.gameId.equals(LocalTableSessionsFixture.A))
                    throw new AssertionError("Rejoining replaced the current game");
                snap.accept(mc, "satori-rejoin-playing");
                response = fixtureClient.sendAsync(fixtureRequest("pause", true), HttpResponse.BodyHandlers.ofString());
            }
            case 65 -> {
                if (!(mc.screen instanceof HostedLobbyScreen) || client.view == null || response == null || !response.isDone()
                        || !client.hosted.phase().equals("paused") || client.busy) return false;
                var resume = button(mc, "manage.resume");
                if (resume == null || !resume.active) return false;
                snap.accept(mc, "satori-paused");
                resume.onPress();
            }
            case 66 -> {
                if (!(mc.screen instanceof SeatedTableScreen) || client.view == null || !client.canAct()) return false;
                if (!client.view.gameId.equals(LocalTableSessionsFixture.A))
                    throw new AssertionError("Resuming replaced the current game");
                snap.accept(mc, "satori-resumed");
                response = fixtureClient.sendAsync(fixtureRequest("finish", true), HttpResponse.BodyHandlers.ofString());
                stage = 14;
            }
            default -> throw new AssertionError(stage);
        }
        stage++;
        ticks = 0;
        return false;
    }

    private static boolean readyLobby(Minecraft mc, ClientController client) {
        return mc.screen instanceof HostedLobbyScreen && client.hosted != null && client.hosted.self() != null && !client.busy;
    }

    private static boolean rule(ClientController client, String mode) {
        return client.hosted.table().get("rule_mode").getAsString().equals(mode);
    }

    private void use(Minecraft mc, BlockPos pos, boolean shift) {
        use(mc, pos, shift, ItemStack.EMPTY);
    }

    private void use(Minecraft mc, BlockPos pos, boolean shift, ItemStack item) {
        var server = mc.getSingleplayerServer();
        server.execute(() -> {
            var player = server.getPlayerList().getPlayers().getFirst();
            player.teleportTo(pos.getX() + .5, pos.getY() + 1, pos.getZ() + 1.8);
            player.setShiftKeyDown(shift);
            try {
                player.setItemInHand(InteractionHand.MAIN_HAND, item);
                player.gameMode.useItemOn(player, player.level(), item,
                        InteractionHand.MAIN_HAND, new BlockHitResult(pos.getCenter(), Direction.UP, pos, false));
                if (item.is(Items.RED_DYE)
                        && !"".equals(((cn.satori.mahjong.TableBlockEntity) player.level().getBlockEntity(table)).feltColor()))
                    throw new AssertionError("Opening the console also applied the held dye");
            } finally {
                player.setShiftKeyDown(false);
            }
        });
    }

    private static HttpRequest fixtureRequest(String path, boolean post) {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:18767/fixture/" + path));
        return (post ? request.POST(HttpRequest.BodyPublishers.noBody()) : request.GET()).build();
    }

    private static Button button(Minecraft mc, String key) {
        String message = Component.translatable("satori." + key).getString();
        return mc.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> b.visible && b.getMessage().getString().equals(message)).findFirst().orElse(null);
    }

    private static void click(Minecraft mc, String key) {
        var button = button(mc, key);
        if (button == null || !button.active) throw new AssertionError("Unavailable button " + key);
        button.onPress();
    }
}
