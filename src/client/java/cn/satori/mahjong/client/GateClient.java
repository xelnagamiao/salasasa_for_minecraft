//? if >=1.20.5 {
package cn.satori.mahjong.client;

import cn.satori.mahjong.client.mixin.GateConnectionAccess;
import cn.salasasa.gate.JoinAccount;
//? if fabric {
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
//?} else {
/*import net.neoforged.neoforge.network.registration.PayloadRegistrar;
*///?}
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import net.minecraft.network.chat.Component;

public final class GateClient {
    private GateClient() {}

    //? if fabric {
    public static void installFabric() {
        //? if >=26.1 {
        /*PayloadTypeRegistry.clientboundConfiguration().register(GatePackets.Prompt.TYPE, GatePackets.Prompt.CODEC);
        PayloadTypeRegistry.serverboundConfiguration().register(GatePackets.Recheck.TYPE, GatePackets.Recheck.CODEC);
        *///?} else {
        PayloadTypeRegistry.configurationS2C().register(GatePackets.Prompt.TYPE, GatePackets.Prompt.CODEC);
        PayloadTypeRegistry.configurationC2S().register(GatePackets.Recheck.TYPE, GatePackets.Recheck.CODEC);
        //?}
        ClientConfigurationNetworking.registerGlobalReceiver(GatePackets.Prompt.TYPE, (packet, context) -> {
            var mc = context.client();
            //? if >=26.1 {
            /*var handler = context.packetListener();
            *///?} else {
            var handler = context.networkHandler();
            //?}
            var sender = context.responseSender();
            mc.execute(() -> handlePrompt(mc, handler, packet, () -> sender.sendPacket(new GatePackets.Recheck())));
        });
        ClientConfigurationConnectionEvents.COMPLETE.register((handler, mc) -> mc.execute(() -> {
            if (RenderCompat.getScreen(mc) instanceof GateScreen screen && screen.owner == handler) {
                RenderCompat.setScreen(mc, screen.parent);
            }
        }));
    }
    //?} else {
    /*public static void registerNeoForge(PayloadRegistrar registrar) {
        registrar.configurationToServer(GatePackets.Recheck.TYPE, GatePackets.Recheck.CODEC, (p, ctx) -> {});
        registrar.configurationToClient(GatePackets.Prompt.TYPE, GatePackets.Prompt.CODEC, (packet, ctx) -> {
            var mc = Minecraft.getInstance();
            mc.execute(() -> {
                var listener = ctx.connection().getPacketListener();
                if (listener instanceof ClientConfigurationPacketListenerImpl handler) {
                    handlePrompt(mc, handler, packet, () -> ctx.reply(new GatePackets.Recheck()));
                }
            });
        });
    }
    *///?}

    private static void handlePrompt(Minecraft mc, ClientConfigurationPacketListenerImpl handler,
                                     GatePackets.Prompt packet, Runnable sendRecheck) {
        var access = (GateConnectionAccess) handler;
        var connection = access.salasasa$connection();
        if (!connection.isConnected() || connection.getPacketListener() != handler) return;
        var data = access.salasasa$serverData();
        if (data == null || !JoinAccount.official(data.ip) || !RenderCompat.isEncrypted(connection)
                || !packet.player().equals(mc.getUser().getProfileId())
                || !JoinAccount.validPrompt(packet.state(), packet.code())) {
            connection.disconnect(Component.literal("请通过 mc.salasasa.cn 使用正版账号连接官服。"));
            return;
        }
        var currentScreen = RenderCompat.getScreen(mc);
        if (currentScreen instanceof GateScreen screen && screen.owner == handler) {
            screen.prompt(packet.state(), packet.code());
        } else if (currentScreen instanceof ConnectScreen parent) {
            var screen = new GateScreen(handler, parent, mc.getUser().getName(), packet.player(),
                    GateWeb::request, sendRecheck, () -> {
                        connection.disconnect(Component.translatable("connect.aborted"));
                        RenderCompat.setScreen(mc, new JoinMultiplayerScreen(new TitleScreen()));
                    });
            screen.prompt(packet.state(), packet.code());
            RenderCompat.setScreen(mc, screen);
        } else {
            connection.disconnect(Component.literal("请从多人游戏列表重新连接 mc.salasasa.cn。"));
        }
    }
}
//?}
