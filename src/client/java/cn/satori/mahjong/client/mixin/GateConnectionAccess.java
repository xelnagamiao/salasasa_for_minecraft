//? if >=1.20.5 {
package cn.satori.mahjong.client.mixin;

import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ClientCommonPacketListenerImpl.class)
public interface GateConnectionAccess {
    @Accessor("connection") Connection salasasa$connection();
    @Accessor("serverData") ServerData salasasa$serverData();
}
//?}
