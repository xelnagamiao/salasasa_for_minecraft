//? if fabric {
package cn.satori.mahjong.client.fabric;

//? if >=26.1 {
/*import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;
*///?} else {
import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;
//?}

import cn.satori.mahjong.HostedPackets;
import cn.satori.mahjong.SatoriMahjong;
import cn.satori.mahjong.TablePackets;
//? if >=1.20.5 {
import cn.satori.mahjong.client.GateClient;
//?}
import cn.satori.mahjong.client.SatoriClient;
import cn.satori.mahjong.client.TableRenderer;
import cn.satori.mahjong.client.platform.SatoriClientPlatform;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
//? if <1.21.4 {
import net.fabricmc.fabric.api.client.model.loading.v1.FabricBakedModelManager;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.resources.ResourceLocation;
//?}
//? if >=1.20.5 {
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationNetworking;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
//?} else {
/*import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.network.FriendlyByteBuf;
*///?}
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
//? if >=26.4 {
/*import net.minecraft.client.core.registries.BuiltInClientRegistries;
import net.minecraft.core.Registry;
*///?} else {
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderers;
//?}
//? if >=26.1 {
/*import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
*///?} else {
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
//?}
import net.minecraft.client.renderer.entity.NoopRenderer;
import net.minecraft.network.chat.Component;

public final class FabricSatoriClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        SatoriClientPlatform.init(new SatoriClientPlatform() {
            //? if >=1.20.5 {
            @Override
            public void sendToServer(CustomPacketPayload payload) {
                ClientPlayNetworking.send(payload);
            }

            @Override
            public boolean canSendToServer(CustomPacketPayload.Type<?> type) {
                return ClientPlayNetworking.canSend(type);
            }
            //?} else {
            /*@Override
            public void sendToServer(Object payload) {
                FriendlyByteBuf buf = PacketByteBufs.create();
                if (payload instanceof HostedPackets.Request p) {
                    HostedPackets.Request.encode(p, buf);
                    ClientPlayNetworking.send(HostedPackets.Request.ID, buf);
                } else if (payload instanceof TablePackets.Presence p) {
                    TablePackets.Presence.encode(p, buf);
                    ClientPlayNetworking.send(TablePackets.Presence.ID, buf);
                } else if (payload instanceof TablePackets.Leave p) {
                    TablePackets.Leave.encode(p, buf);
                    ClientPlayNetworking.send(TablePackets.Leave.ID, buf);
                } else if (payload instanceof TablePackets.Link p) {
                    TablePackets.Link.encode(p, buf);
                    ClientPlayNetworking.send(TablePackets.Link.ID, buf);
                }
            }

            @Override
            public boolean canSendToServer(ResourceLocation id) {
                return ClientPlayNetworking.canSend(id);
            }
            *///?}

            //? if <1.21.4 {
            @Override
            public BakedModel getModel(ModelManager manager, ResourceLocation modelId) {
                return ((FabricBakedModelManager) manager).getModel(modelId);
            }
            //?}
        });

        //? if >=1.20.5 {
        GateClient.installFabric();
        //?}

        //? if <1.21.4 {
        ModelLoadingPlugin.register(context -> context.addModels(SatoriClient.EXTRA_MODEL_IDS));
        //?}

        //? if >=1.20.5 {
        ClientConfigurationNetworking.registerGlobalReceiver(HostedPackets.ClientSupport.TYPE, (packet, context) -> {});
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            if (!ClientPlayNetworking.canSend(HostedPackets.Request.TYPE)) {
                handler.getConnection().disconnect(
                        Component.translatable("salasasa.connection.server_channel_missing", SatoriClient.release()));
            }
        });

        ClientPlayNetworking.registerGlobalReceiver(HostedPackets.State.TYPE, (packet, context) ->
                SatoriClient.handleHostedState(packet));
        ClientPlayNetworking.registerGlobalReceiver(TablePackets.Open.TYPE, (packet, context) ->
                SatoriClient.TABLES.open(packet));
        ClientPlayNetworking.registerGlobalReceiver(TablePackets.Lobby.TYPE, (packet, context) ->
                SatoriClient.TABLES.lobby(packet));
        ClientPlayNetworking.registerGlobalReceiver(TablePackets.Linked.TYPE, (packet, context) ->
                SatoriClient.TABLES.linked(packet));
        //?} else {
        /*ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            if (!ClientPlayNetworking.canSend(HostedPackets.Request.ID)) {
                handler.getConnection().disconnect(
                        Component.translatable("salasasa.connection.server_channel_missing", SatoriClient.release()));
            }
        });

        ClientPlayNetworking.registerGlobalReceiver(HostedPackets.State.ID, (client, handler, buf, responseSender) -> {
            HostedPackets.State packet = HostedPackets.State.decode(buf);
            client.execute(() -> SatoriClient.handleHostedState(packet));
        });
        ClientPlayNetworking.registerGlobalReceiver(TablePackets.Open.ID, (client, handler, buf, responseSender) -> {
            TablePackets.Open packet = TablePackets.Open.decode(buf);
            client.execute(() -> SatoriClient.TABLES.open(packet));
        });
        ClientPlayNetworking.registerGlobalReceiver(TablePackets.Lobby.ID, (client, handler, buf, responseSender) -> {
            TablePackets.Lobby packet = TablePackets.Lobby.decode(buf);
            client.execute(() -> SatoriClient.TABLES.lobby(packet));
        });
        ClientPlayNetworking.registerGlobalReceiver(TablePackets.Linked.ID, (client, handler, buf, responseSender) -> {
            TablePackets.Linked packet = TablePackets.Linked.decode(buf);
            client.execute(() -> SatoriClient.TABLES.linked(packet));
        });
        *///?}

        //? if >=26.4 {
        /*Registry.register(BuiltInClientRegistries.ENTITY_RENDERER, SatoriMahjong.id("seat"),
                (net.minecraft.client.renderer.entity.EntityRendererProvider<cn.satori.mahjong.TableSeatEntity>) NoopRenderer::new);
        Registry.register(BuiltInClientRegistries.BLOCK_ENTITY_RENDERER, SatoriMahjong.id("table"),
                (net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider<cn.satori.mahjong.TableBlockEntity, TableRenderer.State>) TableRenderer::new);
        *///?} else {
        EntityRendererRegistry.register(SatoriMahjong.seatEntityType(), NoopRenderer::new);
        BlockEntityRenderers.register(SatoriMahjong.tableEntityType(), TableRenderer::new);
        //?}

        ClientTickEvents.START_CLIENT_TICK.register(SatoriClient::onStartClientTick);
        ClientTickEvents.END_CLIENT_TICK.register(SatoriClient::onEndClientTick);

        //? if >=26.4 {
        /*HudElementRegistry.addLast(SatoriMahjong.id("hud"), SatoriClient::onRenderHud);
        *///?} else if >=26.1 {
        /*HudElementRegistry.addLast(SatoriMahjong.id("hud"), (graphics, tickCounter) -> SatoriClient.onRenderHud(graphics));
        *///?} else {
        HudRenderCallback.EVENT.register((graphics, tickCounter) -> SatoriClient.onRenderHud(graphics));
        //?}

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> SatoriClient.onDisconnect());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> SatoriClient.onClientStopping());

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) ->
                dispatcher.register(literal("salasasa").executes(ctx -> SatoriClient.executeSalasasaCommand())));
    }
}
//?}
