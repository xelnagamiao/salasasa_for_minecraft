package cn.satori.mahjong.client;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

import cn.satori.mahjong.*;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.*;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderers;
import net.minecraft.client.renderer.entity.NoopRenderer;

public final class SatoriClient implements ClientModInitializer {
    public static final ClientTables TABLES =
            new ClientTables(
                    new cn.satori.mahjong.protocol.AccountConfig(
                            net.fabricmc.loader.api.FabricLoader.getInstance()
                                    .getConfigDir()
                                    .resolve("satori-mahjong-account.json")));

    public static String release() {
        return net.fabricmc.loader.api.FabricLoader.getInstance()
                .getModContainer("salasasa_for_minecraft")
                .orElseThrow()
                .getMetadata()
                .getVersion()
                .getFriendlyString();
    }

    public static String loader() {
        return "fabric";
    }

    public static void sendPresence(TablePackets.Presence packet) {
        ClientPlayNetworking.send(packet);
    }

    public static void sendHosted(HostedPackets.Request packet) {
        ClientPlayNetworking.send(packet);
    }

    public static void sendLink(TablePackets.Link packet) {
        ClientPlayNetworking.send(packet);
    }

    public static void leaveSeat() {
        if (SeatedCamera.leave()) ClientPlayNetworking.send(new TablePackets.Leave());
    }

    @Override
    public void onInitializeClient() {
        ClientConfigurationNetworking.registerGlobalReceiver(HostedPackets.ClientSupport.TYPE, (packet, context) -> {});
        ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> {
                    if (!ClientPlayNetworking.canSend(HostedPackets.Request.TYPE))
                        handler.getConnection()
                                .disconnect(
                                        net.minecraft.network.chat.Component.translatable(
                                                "salasasa.connection.server_channel_missing", release()));
                });
        ClientPlayNetworking.registerGlobalReceiver(
                HostedPackets.State.TYPE, (packet, context) -> {
                    var json = com.google.gson.JsonParser.parseString(packet.json()).getAsJsonObject();
                    if (json.has("salasasa")) SalasasaClient.INSTANCE.accept(packet, json);
                    else TABLES.hosted(packet);
                });
        EntityRendererRegistry.register(SatoriMahjong.seatEntityType(), NoopRenderer::new);
        ClientTickEvents.START_CLIENT_TICK.register(
                client -> {
                    var session = SalasasaClient.INSTANCE;
                    if (client.player != null
                            && client.screen == null
                            && client.player.getVehicle() instanceof TableSeatEntity seat
                            && seat.center().equals(session.pos)
                            && session.board.active
                            && !session.spectator
                            && client.options.keyShift.isDown()) {
                        client.options.keyShift.setDown(false);
                        session.openLeaveConfirm();
                    }
                });
        ClientTickEvents.END_CLIENT_TICK.register(
                client -> {
                    SalasasaClient.INSTANCE.tick();
                    TABLES.tick();
                    SeatedCamera.tick();
                });
        BlockEntityRenderers.register(SatoriMahjong.tableEntityType(), TableRenderer::new);
        net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback.EVENT.register(
                (graphics, tickCounter) -> {
                    TableCallHud.renderNearby(graphics);
                    OutsideChairBotScreen.renderHint(graphics);
                });
        ClientPlayNetworking.registerGlobalReceiver(
                TablePackets.Open.TYPE, (packet, context) -> TABLES.open(packet));
        ClientPlayNetworking.registerGlobalReceiver(
                TablePackets.Lobby.TYPE, (packet, context) -> TABLES.lobby(packet));
        ClientPlayNetworking.registerGlobalReceiver(
                TablePackets.Linked.TYPE, (packet, context) -> TABLES.linked(packet));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> { SalasasaClient.INSTANCE.reset(); TABLES.disconnect(); });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> TABLES.disconnect());
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) ->
                dispatcher.register(literal("salasasa").executes(ctx -> {
                    var session = SalasasaClient.INSTANCE;
                    if (session.pos != null || session.handedOffRoom) session.show(session.page);
                    return 1;
                })));
    }
}
