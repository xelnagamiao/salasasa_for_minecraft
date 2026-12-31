//? if forge {
/*package cn.satori.mahjong.client.forge;

import cn.satori.mahjong.SatoriMahjong;
import cn.satori.mahjong.client.SatoriClient;
import cn.satori.mahjong.client.TableRenderer;
import cn.satori.mahjong.client.platform.SatoriClientPlatform;
import cn.satori.mahjong.forge.ForgeSatoriMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderers;
import net.minecraft.client.renderer.entity.NoopRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.commands.Commands;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.ModelEvent;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.GameShuttingDownEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

@Mod.EventBusSubscriber(modid = SatoriMahjong.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ForgeSatoriClient {
    private ForgeSatoriClient() {}

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        SatoriClientPlatform.init(new SatoriClientPlatform() {
            @Override
            public void sendToServer(Object payload) {
                ForgeSatoriMod.CHANNEL.sendToServer(payload);
            }

            @Override
            public boolean canSendToServer(ResourceLocation id) {
                return Minecraft.getInstance().getConnection() != null;
            }

            @Override
            public BakedModel getModel(ModelManager manager, ResourceLocation modelId) {
                return manager.getModel(modelId);
            }
        });

        ForgeSatoriMod.clientHostedStateHandler = p ->
                Minecraft.getInstance().execute(() -> SatoriClient.handleHostedState(p));
        ForgeSatoriMod.clientTableOpenHandler = p ->
                Minecraft.getInstance().execute(() -> SatoriClient.TABLES.open(p));
        ForgeSatoriMod.clientTableLobbyHandler = p ->
                Minecraft.getInstance().execute(() -> SatoriClient.TABLES.lobby(p));
        ForgeSatoriMod.clientTableLinkedHandler = p ->
                Minecraft.getInstance().execute(() -> SatoriClient.TABLES.linked(p));

        MinecraftForge.EVENT_BUS.addListener((TickEvent.ClientTickEvent e) -> {
            if (e.phase == TickEvent.Phase.START) SatoriClient.onStartClientTick(Minecraft.getInstance());
            else if (e.phase == TickEvent.Phase.END) SatoriClient.onEndClientTick(Minecraft.getInstance());
        });
        MinecraftForge.EVENT_BUS.addListener((RenderGuiEvent.Post e) ->
                SatoriClient.onRenderHud(e.getGuiGraphics()));
        MinecraftForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) ->
                Minecraft.getInstance().execute(SatoriClient::onDisconnect));
        MinecraftForge.EVENT_BUS.addListener((GameShuttingDownEvent e) ->
                SatoriClient.onClientStopping());
        MinecraftForge.EVENT_BUS.addListener((RegisterClientCommandsEvent e) ->
                e.getDispatcher().register(Commands.literal("salasasa")
                        .executes(ctx -> SatoriClient.executeSalasasaCommand())));
    }

    @SubscribeEvent
    public static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(SatoriMahjong.seatEntityType(), NoopRenderer::new);
        event.registerBlockEntityRenderer(SatoriMahjong.tableEntityType(), TableRenderer::new);
    }

    @SubscribeEvent
    public static void onRegisterAdditionalModels(ModelEvent.RegisterAdditional event) {
        for (ResourceLocation id : SatoriClient.EXTRA_MODEL_IDS) {
            event.register(id);
        }
    }
}
*///?}
