package cn.satori.mahjong.client.turntest;

import cn.satori.mahjong.client.BotRosterCapture;
import cn.satori.mahjong.client.TableTilePass;
import cn.satori.mahjong.protocol.TableCenter;
import cn.satori.mahjong.protocol.TableScene;
import java.util.List;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = TableTilePass.class, remap = false)
abstract class CircuitFrameProbe {
    @Inject(method = "beginFrame", at = @At("HEAD"))
    private static void begin(CallbackInfo ci) { BotRosterCapture.circuitFrameStart(); }

    @Inject(method = "collect", at = @At("RETURN"))
    private static void collect(BlockPos pos, List<TableScene.Tile> tiles, float rotation, TableCenter center, CallbackInfo ci) {
        BotRosterCapture.circuitCollect(pos, tiles);
    }

    @Inject(method = "render", at = @At("RETURN"))
    private static void painted(CallbackInfo ci) { BotRosterCapture.circuitFrameDrawn(); }
}
