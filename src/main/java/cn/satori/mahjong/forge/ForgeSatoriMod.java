//? if forge {
/*package cn.satori.mahjong.forge;

import cn.satori.mahjong.HostedPackets;
import cn.satori.mahjong.SatoriMahjong;
import cn.satori.mahjong.TablePackets;
import cn.satori.mahjong.platform.SatoriPlatform;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import net.minecraftforge.registries.RegisterEvent;

import java.nio.file.Path;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Consumer;

@Mod(SatoriMahjong.MOD_ID)
public final class ForgeSatoriMod {
    private static final String PROTOCOL = "1";
    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath(SatoriMahjong.MOD_ID, "main"),
            () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals
    );

    public static Consumer<HostedPackets.State> clientHostedStateHandler = p -> {};
    public static Consumer<TablePackets.Open> clientTableOpenHandler = p -> {};
    public static Consumer<TablePackets.Lobby> clientTableLobbyHandler = p -> {};
    public static Consumer<TablePackets.Linked> clientTableLinkedHandler = p -> {};

    public ForgeSatoriMod() {
        SatoriPlatform.init(new SatoriPlatform() {
            @Override
            public Path configDir() {
                return FMLPaths.CONFIGDIR.get();
            }

            @Override
            public String modVersion() {
                return ModList.get().getModContainerById(SatoriMahjong.MOD_ID)
                        .map(c -> c.getModInfo().getVersion().toString()).orElse("0.0.0");
            }

            @Override
            public String loaderName() {
                return "forge";
            }

            @Override
            public void sendToPlayer(ServerPlayer player, Object payload) {
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), payload);
            }

            @Override
            public <T extends BlockEntity> BlockEntityType<T> createBlockEntityType(
                    BiFunction<BlockPos, BlockState, T> factory, Block... blocks) {
                return BlockEntityType.Builder.of(factory::apply, blocks).build(null);
            }
        });

        int id = 0;
        CHANNEL.registerMessage(id++, HostedPackets.Request.class,
                HostedPackets.Request::encode, HostedPackets.Request::decode,
                (msg, ctxSupplier) -> {
                    var ctx = ctxSupplier.get();
                    ctx.enqueueWork(() -> {
                        ServerPlayer player = ctx.getSender();
                        if (player != null) SatoriMahjong.handleHostedRequest(player, msg);
                    });
                    ctx.setPacketHandled(true);
                }, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(id++, TablePackets.Presence.class,
                TablePackets.Presence::encode, TablePackets.Presence::decode,
                (msg, ctxSupplier) -> {
                    var ctx = ctxSupplier.get();
                    ctx.enqueueWork(() -> {
                        ServerPlayer player = ctx.getSender();
                        if (player != null) SatoriMahjong.handlePresence(player, msg);
                    });
                    ctx.setPacketHandled(true);
                }, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(id++, TablePackets.Leave.class,
                TablePackets.Leave::encode, TablePackets.Leave::decode,
                (msg, ctxSupplier) -> {
                    var ctx = ctxSupplier.get();
                    ctx.enqueueWork(() -> {
                        ServerPlayer player = ctx.getSender();
                        if (player != null) SatoriMahjong.handleLeave(player);
                    });
                    ctx.setPacketHandled(true);
                }, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(id++, TablePackets.Link.class,
                TablePackets.Link::encode, TablePackets.Link::decode,
                (msg, ctxSupplier) -> {
                    var ctx = ctxSupplier.get();
                    ctx.enqueueWork(() -> {
                        ServerPlayer player = ctx.getSender();
                        if (player != null) SatoriMahjong.handleLink(player, msg);
                    });
                    ctx.setPacketHandled(true);
                }, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(id++, HostedPackets.State.class,
                HostedPackets.State::encode, HostedPackets.State::decode,
                (msg, ctxSupplier) -> {
                    var ctx = ctxSupplier.get();
                    ctx.enqueueWork(() -> clientHostedStateHandler.accept(msg));
                    ctx.setPacketHandled(true);
                }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(id++, TablePackets.Open.class,
                TablePackets.Open::encode, TablePackets.Open::decode,
                (msg, ctxSupplier) -> {
                    var ctx = ctxSupplier.get();
                    ctx.enqueueWork(() -> clientTableOpenHandler.accept(msg));
                    ctx.setPacketHandled(true);
                }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(id++, TablePackets.Lobby.class,
                TablePackets.Lobby::encode, TablePackets.Lobby::decode,
                (msg, ctxSupplier) -> {
                    var ctx = ctxSupplier.get();
                    ctx.enqueueWork(() -> clientTableLobbyHandler.accept(msg));
                    ctx.setPacketHandled(true);
                }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(id++, TablePackets.Linked.class,
                TablePackets.Linked::encode, TablePackets.Linked::decode,
                (msg, ctxSupplier) -> {
                    var ctx = ctxSupplier.get();
                    ctx.enqueueWork(() -> clientTableLinkedHandler.accept(msg));
                    ctx.setPacketHandled(true);
                }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        modBus.addListener(this::onRegister);
        modBus.addListener(this::onCreativeTabContents);

        MinecraftForge.EVENT_BUS.addListener((PlayerInteractEvent.RightClickBlock e) -> {
            InteractionResult res = SatoriMahjong.onUseBlock(e.getEntity(), e.getLevel(), e.getHand(), e.getPos());
            if (res != InteractionResult.PASS) {
                e.setCanceled(true);
                e.setCancellationResult(res);
            }
        });
        MinecraftForge.EVENT_BUS.addListener((ServerStoppedEvent e) -> SatoriMahjong.onServerStopped(e.getServer()));
        MinecraftForge.EVENT_BUS.addListener((TickEvent.ServerTickEvent e) -> {
            if (e.phase == TickEvent.Phase.END) SatoriMahjong.onEndServerTick(e.getServer());
        });
    }

    private void onRegister(RegisterEvent event) {
        var regs = net.minecraft.core.registries.Registries.BLOCK;
        event.register(regs, helper -> SatoriMahjong.registerBlocks(helper::register));
        event.register(net.minecraft.core.registries.Registries.ITEM, helper -> SatoriMahjong.registerItems(helper::register));
        event.register(net.minecraft.core.registries.Registries.ENTITY_TYPE, helper -> SatoriMahjong.registerEntityTypes(helper::register));
        event.register(net.minecraft.core.registries.Registries.BLOCK_ENTITY_TYPE, helper -> SatoriMahjong.registerBlockEntities(helper::register));
    }

    private void onCreativeTabContents(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey().equals(CreativeModeTabs.FUNCTIONAL_BLOCKS)) {
            event.accept(SatoriMahjong.TABLE);
            event.accept(SatoriMahjong.SATORI_TABLE);
        }
    }
}
*///?}
