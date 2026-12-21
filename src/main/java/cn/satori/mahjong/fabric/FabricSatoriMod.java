//? if fabric {
package cn.satori.mahjong.fabric;

import cn.satori.mahjong.HostedPackets;
import cn.satori.mahjong.SatoriMahjong;
import cn.satori.mahjong.TablePackets;
import cn.satori.mahjong.platform.SatoriPlatform;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
//? if >=26.1 {
/*import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
*///?} else {
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
//?}
//? if >=1.20.5 {
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationNetworking;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
//?} else {
/*import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.network.FriendlyByteBuf;
*///?}
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

import java.nio.file.Path;
import java.util.function.BiFunction;

public final class FabricSatoriMod implements ModInitializer {
    @Override
    public void onInitialize() {
        SatoriPlatform.init(new SatoriPlatform() {
            @Override
            public Path configDir() {
                return FabricLoader.getInstance().getConfigDir();
            }

            @Override
            public String modVersion() {
                return FabricLoader.getInstance().getModContainer(SatoriMahjong.MOD_ID)
                        .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("0.0.0");
            }

            @Override
            public String loaderName() {
                return "fabric";
            }

            //? if >=1.20.5 {
            @Override
            public void sendToPlayer(ServerPlayer player, CustomPacketPayload payload) {
                ServerPlayNetworking.send(player, payload);
            }
            //?} else {
            /*@Override
            public void sendToPlayer(ServerPlayer player, Object payload) {
                FriendlyByteBuf buf = PacketByteBufs.create();
                if (payload instanceof HostedPackets.State p) {
                    HostedPackets.State.encode(p, buf);
                    ServerPlayNetworking.send(player, HostedPackets.State.ID, buf);
                } else if (payload instanceof TablePackets.Lobby p) {
                    TablePackets.Lobby.encode(p, buf);
                    ServerPlayNetworking.send(player, TablePackets.Lobby.ID, buf);
                } else if (payload instanceof TablePackets.Open p) {
                    TablePackets.Open.encode(p, buf);
                    ServerPlayNetworking.send(player, TablePackets.Open.ID, buf);
                } else if (payload instanceof TablePackets.Linked p) {
                    TablePackets.Linked.encode(p, buf);
                    ServerPlayNetworking.send(player, TablePackets.Linked.ID, buf);
                }
            }
            *///?}

            @Override
            public <T extends BlockEntity> BlockEntityType<T> createBlockEntityType(
                    BiFunction<BlockPos, BlockState, T> factory, Block... blocks) {
                return FabricBlockEntityTypeBuilder.create(factory::apply, blocks).build();
            }
        });

        SatoriMahjong.registerAll();

        UseBlockCallback.EVENT.register((player, level, hand, hit) ->
                SatoriMahjong.onUseBlock(player, level, hand, hit.getBlockPos()));
        ServerLifecycleEvents.SERVER_STOPPED.register(SatoriMahjong::onServerStopped);
        ServerTickEvents.END_SERVER_TICK.register(SatoriMahjong::onEndServerTick);

        //? if >=26.1 {
        /*PayloadTypeRegistry.serverboundPlay().register(HostedPackets.Request.TYPE, HostedPackets.Request.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(HostedPackets.State.TYPE, HostedPackets.State.CODEC);
        PayloadTypeRegistry.clientboundConfiguration().register(HostedPackets.ClientSupport.TYPE, HostedPackets.ClientSupport.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(TablePackets.Lobby.TYPE, TablePackets.Lobby.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(TablePackets.Presence.TYPE, TablePackets.Presence.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(TablePackets.Open.TYPE, TablePackets.Open.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(TablePackets.Linked.TYPE, TablePackets.Linked.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(TablePackets.Link.TYPE, TablePackets.Link.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(TablePackets.Leave.TYPE, TablePackets.Leave.CODEC);
        *///?} else if >=1.20.5 {
        PayloadTypeRegistry.playC2S().register(HostedPackets.Request.TYPE, HostedPackets.Request.CODEC);
        PayloadTypeRegistry.playS2C().register(HostedPackets.State.TYPE, HostedPackets.State.CODEC);
        PayloadTypeRegistry.configurationS2C().register(HostedPackets.ClientSupport.TYPE, HostedPackets.ClientSupport.CODEC);
        PayloadTypeRegistry.playS2C().register(TablePackets.Lobby.TYPE, TablePackets.Lobby.CODEC);
        PayloadTypeRegistry.playC2S().register(TablePackets.Presence.TYPE, TablePackets.Presence.CODEC);
        PayloadTypeRegistry.playS2C().register(TablePackets.Open.TYPE, TablePackets.Open.CODEC);
        PayloadTypeRegistry.playS2C().register(TablePackets.Linked.TYPE, TablePackets.Linked.CODEC);
        PayloadTypeRegistry.playC2S().register(TablePackets.Link.TYPE, TablePackets.Link.CODEC);
        PayloadTypeRegistry.playC2S().register(TablePackets.Leave.TYPE, TablePackets.Leave.CODEC);
        //?}

        //? if >=1.20.5 {
        ServerConfigurationConnectionEvents.BEFORE_CONFIGURE.register((handler, server) -> {
            if (!ServerConfigurationNetworking.canSend(handler, HostedPackets.ClientSupport.TYPE))
                handler.disconnect(SatoriMahjong.clientModRequired());
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            if (!ServerPlayNetworking.canSend(handler.player, HostedPackets.State.TYPE))
                handler.disconnect(SatoriMahjong.clientModRequired());
        });

        ServerPlayNetworking.registerGlobalReceiver(HostedPackets.Request.TYPE, (packet, context) ->
                SatoriMahjong.handleHostedRequest(context.player(), packet));
        ServerPlayNetworking.registerGlobalReceiver(TablePackets.Presence.TYPE, (packet, context) ->
                SatoriMahjong.handlePresence(context.player(), packet));
        ServerPlayNetworking.registerGlobalReceiver(TablePackets.Leave.TYPE, (packet, context) ->
                SatoriMahjong.handleLeave(context.player()));
        ServerPlayNetworking.registerGlobalReceiver(TablePackets.Link.TYPE, (packet, context) ->
                SatoriMahjong.handleLink(context.player(), packet));
        //?} else {
        /*ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            if (!ServerPlayNetworking.canSend(handler.player, HostedPackets.State.ID))
                handler.disconnect(SatoriMahjong.clientModRequired());
        });

        ServerPlayNetworking.registerGlobalReceiver(HostedPackets.Request.ID, (server, player, handler, buf, responseSender) -> {
            HostedPackets.Request packet = HostedPackets.Request.decode(buf);
            server.execute(() -> SatoriMahjong.handleHostedRequest(player, packet));
        });
        ServerPlayNetworking.registerGlobalReceiver(TablePackets.Presence.ID, (server, player, handler, buf, responseSender) -> {
            TablePackets.Presence packet = TablePackets.Presence.decode(buf);
            server.execute(() -> SatoriMahjong.handlePresence(player, packet));
        });
        ServerPlayNetworking.registerGlobalReceiver(TablePackets.Leave.ID, (server, player, handler, buf, responseSender) ->
                server.execute(() -> SatoriMahjong.handleLeave(player)));
        ServerPlayNetworking.registerGlobalReceiver(TablePackets.Link.ID, (server, player, handler, buf, responseSender) -> {
            TablePackets.Link packet = TablePackets.Link.decode(buf);
            server.execute(() -> SatoriMahjong.handleLink(player, packet));
        });
        *///?}

        //? if >=26.1 {
        /*CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS).register(entries -> {
            entries.accept(SatoriMahjong.TABLE);
            entries.accept(SatoriMahjong.SATORI_TABLE);
        });
        *///?} else {
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS).register(entries -> {
            entries.accept(SatoriMahjong.TABLE);
            entries.accept(SatoriMahjong.SATORI_TABLE);
        });
        //?}
    }
}
//?}
