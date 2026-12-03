package cn.satori.mahjong.client.turntest;

import cn.satori.mahjong.client.ThreeHumanTable;
import com.google.gson.JsonObject;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Test-JAR fault injection at the boundary between the real socket and the game projection. */
@Mixin(targets = "cn.satori.mahjong.client.SalasasaClient", remap = false)
abstract class PrivateTurnProbe {
    @Inject(method = "onGame", at = @At("HEAD"), cancellable = true)
    private void beforeTurn(JsonObject packet, CallbackInfo info) {
        if (ThreeHumanTable.dropOrMask(packet)) info.cancel();
    }

    @Inject(method = "onGame", at = @At("RETURN"))
    private void afterTurn(JsonObject packet, CallbackInfo info) {
        ThreeHumanTable.afterPacket(packet);
        cn.satori.mahjong.client.BotRosterCapture.afterPacket(packet);
        cn.satori.mahjong.client.ActivePublicReturn.afterPacket(packet);
        cn.salasasa.local.HostedEndingProbe.clientReceived(packet);
    }
}
