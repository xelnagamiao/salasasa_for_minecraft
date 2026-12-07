package cn.satori.mahjong;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.networking.v1.*;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.*;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.PushReaction;

public final class SatoriMahjong implements ModInitializer {
    public static final String ID = "satori_mahjong";
    static final net.minecraft.server.level.TicketType<net.minecraft.world.level.ChunkPos> LOCAL_MATCH_TICKET =
            net.minecraft.server.level.TicketType.create(
                    "satori_mahjong:local_match",
                    java.util.Comparator.comparingLong(net.minecraft.world.level.ChunkPos::toLong));
    public static final TableBlock TABLE = register("table", false);
    public static final TableBlock SATORI_TABLE = register("satori_table", true);
    public static final ChairBlock CHAIR =
            Registry.register(
                    BuiltInRegistries.BLOCK,
                    id("chair"),
                    new ChairBlock(
                            BlockBehaviour.Properties.of()
                                    .strength(4.5f, 1.5f)
                                    .noOcclusion()
                                    .sound(SoundType.WOOD)
                                    .pushReaction(PushReaction.BLOCK)));
    public static final EntityType<TableSeatEntity> SEAT =
            Registry.register(
                    BuiltInRegistries.ENTITY_TYPE,
                    id("seat"),
                    EntityType.Builder.<TableSeatEntity>of(TableSeatEntity::new, MobCategory.MISC)
                            .sized(.5f, .1f)
                            .noSummon()
                            .clientTrackingRange(8)
                            .updateInterval(1)
                            .build("seat"));
    public static final BlockEntityType<TableBlockEntity> TABLE_ENTITY =
            Registry.register(
                    BuiltInRegistries.BLOCK_ENTITY_TYPE,
                    id("table"),
                    FabricBlockEntityTypeBuilder.create(TableBlockEntity::new, TABLE, SATORI_TABLE).build());

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(ID, path);
    }

    private static TableBlock register(String name, boolean satori) {
        ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, id(name));
        TableBlock block =
                new TableBlock(
                        BlockBehaviour.Properties.of()
                                .strength(4.5f, 1.5f)
                                .sound(SoundType.WOOD)
                                .noOcclusion()
                                .pushReaction(PushReaction.BLOCK),
                        satori);
        Registry.register(BuiltInRegistries.BLOCK, key, block);
        Registry.register(
                BuiltInRegistries.ITEM,
                id(name),
                new BlockItem(block, new Item.Properties()));
        return block;
    }

    @Override
    public void onInitialize() {
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            var pos = hit.getBlockPos();
            if (!(player instanceof ServerPlayer serverPlayer) || !player.isShiftKeyDown()
                    || hand != net.minecraft.world.InteractionHand.MAIN_HAND
                    || player.isSpectator() || !serverPlayer.canInteractWithBlock(pos, 0))
                return net.minecraft.world.InteractionResult.PASS;
            var state = level.getBlockState(pos);
            if (state.getBlock() instanceof TableBlock table && table.isSatori()
                    && HostedServer.get(serverPlayer.server).openControl(serverPlayer, TableBlock.center(pos, state)))
                return net.minecraft.world.InteractionResult.SUCCESS;
            if (state.getBlock() instanceof ChairBlock chair && chair.openBotMenu(serverPlayer, pos))
                return net.minecraft.world.InteractionResult.SUCCESS;
            return net.minecraft.world.InteractionResult.PASS;
        });
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(
                server -> {
                    TableSession.stop(server);
                    HostedServer.stop(server);
                });
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(
                HostedServer::tickIfPresent);
        PayloadTypeRegistry.playC2S()
                .register(HostedPackets.Request.TYPE, HostedPackets.Request.CODEC);
        PayloadTypeRegistry.playS2C().register(HostedPackets.State.TYPE, HostedPackets.State.CODEC);
        PayloadTypeRegistry.configurationS2C().register(HostedPackets.ClientSupport.TYPE, HostedPackets.ClientSupport.CODEC);
        ServerConfigurationConnectionEvents.BEFORE_CONFIGURE.register((handler, server) -> {
            if (!ServerConfigurationNetworking.canSend(handler, HostedPackets.ClientSupport.TYPE))
                handler.disconnect(clientModRequired());
        });
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.JOIN.register(
                (handler, sender, server) -> {
                    if (!ServerPlayNetworking.canSend(handler.player, HostedPackets.State.TYPE))
                        handler.disconnect(clientModRequired());
                });
        ServerPlayNetworking.registerGlobalReceiver(
                HostedPackets.Request.TYPE,
                (packet, context) -> {
                    var player = context.player();
                    if (player.level().dimension().equals(packet.dimension())
                            && player.level().hasChunkAt(packet.pos())
                            && player.level().getBlockState(packet.pos()).getBlock() instanceof TableBlock tb
                            && tb.isSatori()) {
                        HostedServer.get(context.server()).request(player, packet);
                    } else {
                        TableSession.request(player, packet);
                    }
                });
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS)
                .register(
                        entries -> {
                            entries.accept(TABLE);
                            entries.accept(SATORI_TABLE);
                        });
        PayloadTypeRegistry.playS2C().register(TablePackets.Lobby.TYPE, TablePackets.Lobby.CODEC);
        PayloadTypeRegistry.playC2S()
                .register(TablePackets.Presence.TYPE, TablePackets.Presence.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(
                TablePackets.Presence.TYPE,
                (packet, context) -> TableLobby.announce(context.player(), packet));
        PayloadTypeRegistry.playS2C().register(TablePackets.Open.TYPE, TablePackets.Open.CODEC);
        PayloadTypeRegistry.playS2C().register(TablePackets.Linked.TYPE, TablePackets.Linked.CODEC);
        PayloadTypeRegistry.playC2S().register(TablePackets.Link.TYPE, TablePackets.Link.CODEC);
        PayloadTypeRegistry.playC2S().register(TablePackets.Leave.TYPE, TablePackets.Leave.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(
                TablePackets.Leave.TYPE,
                (packet, context) -> {
                    if (context.player().getVehicle() instanceof TableSeatEntity)
                        context.player().stopRiding();
                });
        ServerPlayNetworking.registerGlobalReceiver(
                TablePackets.Link.TYPE,
                (packet, context) -> TableLinkHandler.handle(context.player(), packet));
    }

    private static Component clientModRequired() {
        String version = net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("salasasa_for_minecraft")
                .orElseThrow().getMetadata().getVersion().getFriendlyString();
        String minecraft = net.minecraft.SharedConstants.getCurrentVersion().getName();
        return Component.translatableWithFallback(
                "salasasa.connection.client_mod_required",
                "此服务器需要安装 Salasasa for Minecraft。\n请安装 %s 版模组（Minecraft %s · Fabric），然后重新连接。\n可以从salasasa.cn首页或%s\n1136412504 获取",
                version, minecraft, "Salasasa for Minecraft 玩家群");
    }

    public static ChairBlock chair() {
        return CHAIR;
    }

    public static java.nio.file.Path configPath() {
        return net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir();
    }

    public static void hostedState(ServerPlayer player, HostedPackets.State packet) {
        ServerPlayNetworking.send(player, packet);
    }

    public static EntityType<TableSeatEntity> seatEntityType() {
        return SEAT;
    }

    public static TableBlock table() {
        return TABLE;
    }

    public static BlockEntityType<TableBlockEntity> tableEntityType() {
        return TABLE_ENTITY;
    }

    public static void openTable(ServerPlayer player, TablePackets.Open packet) {
        ServerPlayNetworking.send(player, packet);
    }

    public static void tableLobby(ServerPlayer player, TablePackets.Lobby packet) {
        ServerPlayNetworking.send(player, packet);
    }

    public static void tableLinked(ServerPlayer player, TablePackets.Linked packet) {
        ServerPlayNetworking.send(player, packet);
    }
}
