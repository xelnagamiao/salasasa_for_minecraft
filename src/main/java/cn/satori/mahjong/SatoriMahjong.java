package cn.satori.mahjong;

import cn.satori.mahjong.platform.SatoriPlatform;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
//? if >=26.4 {
/*import net.minecraft.world.level.block.sounds.BlockSoundSets;
*///?} else {
import net.minecraft.world.level.block.SoundType;
//?}
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.PushReaction;

import java.nio.file.Path;
import java.util.Comparator;

public final class SatoriMahjong {
    public static final String ID = "satori_mahjong";
    public static final String MOD_ID = "salasasa_for_minecraft";

    //? if <1.21.5 {
    static final TicketType<ChunkPos> LOCAL_MATCH_TICKET =
            TicketType.create("satori_mahjong:local_match", Comparator.comparingLong(ChunkPos::toLong));
    //?}

    public static TableBlock TABLE;
    public static TableBlock SATORI_TABLE;
    public static ChairBlock CHAIR;
    public static EntityType<TableSeatEntity> SEAT;
    public static BlockEntityType<TableBlockEntity> TABLE_ENTITY;

    private static boolean registered = false;

    private SatoriMahjong() {}

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(ID, path);
    }

    public static void registerAll() {
        if (registered) return;
        registered = true;
        registerBlocks((key, block) -> Registry.register(BuiltInRegistries.BLOCK, key, block));
        registerItems((key, item) -> Registry.register(BuiltInRegistries.ITEM, key, item));
        registerEntityTypes((key, type) -> Registry.register(BuiltInRegistries.ENTITY_TYPE, key, type));
        registerBlockEntities((key, type) -> Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, key, type));
    }

    public static void registerBlocks(java.util.function.BiConsumer<ResourceKey<Block>, Block> registrar) {
        if (TABLE != null) return;
        ResourceKey<Block> tableKey = ResourceKey.create(Registries.BLOCK, id("table"));
        TABLE = new TableBlock(woodProps(tableKey), false);
        registrar.accept(tableKey, TABLE);

        ResourceKey<Block> satoriKey = ResourceKey.create(Registries.BLOCK, id("satori_table"));
        SATORI_TABLE = new TableBlock(woodProps(satoriKey), true);
        registrar.accept(satoriKey, SATORI_TABLE);

        ResourceKey<Block> chairKey = ResourceKey.create(Registries.BLOCK, id("chair"));
        CHAIR = new ChairBlock(woodProps(chairKey));
        registrar.accept(chairKey, CHAIR);
    }

    public static void registerItems(java.util.function.BiConsumer<ResourceKey<Item>, Item> registrar) {
        if (TABLE == null || SATORI_TABLE == null) {
            throw new IllegalStateException("Mahjong blocks must be registered before items");
        }
        registerTableItem("table", TABLE, registrar);
        registerTableItem("satori_table", SATORI_TABLE, registrar);
    }

    private static void registerTableItem(
            String name, Block block, java.util.function.BiConsumer<ResourceKey<Item>, Item> registrar) {
        ResourceKey<Item> itemKey = ResourceKey.create(Registries.ITEM, id(name));
        Item.Properties itemProps = new Item.Properties();
        //? if >=1.21.2 {
        /*itemProps = itemProps.setId(itemKey).useBlockDescriptionPrefix();
        *///?}
        registrar.accept(itemKey, new BlockItem(block, itemProps));
    }

    public static void registerEntityTypes(
            java.util.function.BiConsumer<ResourceKey<EntityType<?>>, EntityType<?>> registrar) {
        if (SEAT != null) return;
        ResourceKey<EntityType<?>> key = ResourceKey.create(Registries.ENTITY_TYPE, id("seat"));
        var builder = EntityType.Builder.<TableSeatEntity>of(TableSeatEntity::new, MobCategory.MISC)
                .sized(.5f, .1f)
                .noSummon()
                .clientTrackingRange(8)
                .updateInterval(1);
        //? if >=1.21.2 {
        /*EntityType<TableSeatEntity> type = builder.build(key);
        *///?} else {
        EntityType<TableSeatEntity> type = builder.build("seat");
        //?}
        SEAT = type;
        registrar.accept(key, type);
    }

    public static void registerBlockEntities(
            java.util.function.BiConsumer<ResourceKey<BlockEntityType<?>>, BlockEntityType<?>> registrar) {
        if (TABLE_ENTITY != null) return;
        ResourceKey<BlockEntityType<?>> key = ResourceKey.create(Registries.BLOCK_ENTITY_TYPE, id("table"));
        TABLE_ENTITY = SatoriPlatform.get().createBlockEntityType(TableBlockEntity::new, TABLE, SATORI_TABLE);
        registrar.accept(key, TABLE_ENTITY);
    }

    private static BlockBehaviour.Properties woodProps(ResourceKey<Block> key) {
        var props = BlockBehaviour.Properties.of()
                //? if >=1.21.2 {
                /*.setId(key)
                *///?}
                .strength(4.5f, 1.5f)
                .noOcclusion()
                //? if >=26.3 {
                /*.pushReaction(PushReaction.IMMOVEABLE);
                *///?} else {
                .pushReaction(PushReaction.BLOCK);
                //?}
        //? if >=26.4 {
        /*return props.sound(BlockSoundSets.WOOD);
        *///?} else {
        return props.sound(SoundType.WOOD);
        //?}
    }

    public static InteractionResult onUseBlock(Player player, Level level, InteractionHand hand, BlockPos pos) {
        if (!(player instanceof ServerPlayer serverPlayer) || !player.isShiftKeyDown()
                || hand != InteractionHand.MAIN_HAND
                || player.isSpectator()
                || serverPlayer.distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(pos)) > 36)
            return InteractionResult.PASS;
        var state = level.getBlockState(pos);
        if (state.getBlock() instanceof TableBlock table && table.isSatori()
                && HostedServer.get(serverPlayer.level().getServer()).openControl(serverPlayer, TableBlock.center(pos, state)))
            return InteractionResult.SUCCESS;
        if (state.getBlock() instanceof ChairBlock chair && chair.openBotMenu(serverPlayer, pos))
            return InteractionResult.SUCCESS;
        return InteractionResult.PASS;
    }

    public static void onServerStopped(MinecraftServer server) {
        TableSession.stop(server);
        HostedServer.stop(server);
    }

    public static void onEndServerTick(MinecraftServer server) {
        HostedServer.tickIfPresent(server);
    }

    public static void handleHostedRequest(ServerPlayer player, HostedPackets.Request packet) {
        if (player.level().dimension().equals(packet.dimension())
                && player.level().hasChunkAt(packet.pos())
                && player.level().getBlockState(packet.pos()).getBlock() instanceof TableBlock tb
                && tb.isSatori()) {
            HostedServer.get(player.level().getServer()).request(player, packet);
        } else {
            TableSession.request(player, packet);
        }
    }

    public static void handlePresence(ServerPlayer player, TablePackets.Presence packet) {
        TableLobby.announce(player, packet);
    }

    public static void handleLeave(ServerPlayer player) {
        if (player.getVehicle() instanceof TableSeatEntity) {
            player.stopRiding();
        }
    }

    public static void handleLink(ServerPlayer player, TablePackets.Link packet) {
        TableLinkHandler.handle(player, packet);
    }

    public static Component clientModRequired() {
        String version = SatoriPlatform.get().modVersion();
        //? if >=1.21.6 {
        /*String minecraft = SharedConstants.getCurrentVersion().name();
        *///?} else {
        String minecraft = SharedConstants.getCurrentVersion().getName();
        //?}
        String loader = switch (SatoriPlatform.get().loaderName()) {
            case "fabric" -> "Fabric";
            case "forge" -> "Forge";
            default -> "NeoForge";
        };
        return Component.translatableWithFallback(
                "salasasa.connection.client_mod_required",
                "此服务器需要安装 Salasasa for Minecraft。\n请安装 %s 版模组（Minecraft %s · " + loader + "），然后重新连接。\n可以从salasasa.cn首页或%s\n1136412504 获取",
                version, minecraft, "Salasasa for Minecraft 玩家群");
    }

    public static void keepChunkLoaded(ServerLevel level, BlockPos pos, boolean keep) {
        ChunkPos chunk = new ChunkPos(pos.getX() >> 4, pos.getZ() >> 4);
        //? if >=1.21.5 {
        /*if (keep) {
            level.getChunkSource().addTicketWithRadius(TicketType.FORCED, chunk, 2);
        } else {
            level.getChunkSource().removeTicketWithRadius(TicketType.FORCED, chunk, 2);
        }
        *///?} else {
        if (keep) {
            level.getChunkSource().addRegionTicket(LOCAL_MATCH_TICKET, chunk, 2, chunk);
        } else {
            level.getChunkSource().removeRegionTicket(LOCAL_MATCH_TICKET, chunk, 2, chunk);
        }
        //?}
    }

    public static void actionBar(Player player, Component message) {
        if (player instanceof ServerPlayer sp) {
            sp.sendSystemMessage(message, true);
        } else {
            //? if >=26.1 {
            /*player.sendOverlayMessage(message);
            *///?} else {
            player.displayClientMessage(message, true);
            //?}
        }
    }

    public static String dimId(ResourceKey<Level> dimension) {
        //? if >=1.21.11 {
        /*return dimension.identifier().toString();
        *///?} else {
        return dimension.location().toString();
        //?}
    }

    public static String profileName(Player player) {
        //? if >=1.21.11 {
        /*return player.getGameProfile().name();
        *///?} else {
        return player.getGameProfile().getName();
        //?}
    }

    public static boolean isOperator(ServerPlayer player) {
        //? if >=1.21.11 {
        /*return player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER);
        *///?} else {
        return player.hasPermissions(2);
        //?}
    }

    public static boolean isSingleplayerOwner(MinecraftServer server, ServerPlayer player) {
        //? if >=1.21.11 {
        /*return server.isSingleplayerOwner(player.nameAndId());
        *///?} else {
        return server.isSingleplayerOwner(player.getGameProfile());
        //?}
    }

    public static net.minecraft.world.phys.Vec3 blockCenter(BlockPos pos) {
        return net.minecraft.world.phys.Vec3.atCenterOf(pos);
    }

    public static ChairBlock chair() {
        return CHAIR;
    }

    public static Path configPath() {
        return SatoriPlatform.configDirOrDefault();
    }

    public static void hostedState(ServerPlayer player, HostedPackets.State packet) {
        SatoriPlatform.get().sendToPlayer(player, packet);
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
        SatoriPlatform.get().sendToPlayer(player, packet);
    }

    public static void tableLobby(ServerPlayer player, TablePackets.Lobby packet) {
        SatoriPlatform.get().sendToPlayer(player, packet);
    }

    public static void tableLinked(ServerPlayer player, TablePackets.Linked packet) {
        SatoriPlatform.get().sendToPlayer(player, packet);
    }
}
