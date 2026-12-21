package cn.satori.mahjong.client.mixin;

//? if <1.21.9 {
import cn.satori.mahjong.client.TableTilePass;
import cn.satori.mahjong.client.TableVisibility;

import net.minecraft.client.renderer.GameRenderer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class TableTilePassMixin {
    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void satori$beginTiles(CallbackInfo ci) {
        TableVisibility.beginFrame();
        TableTilePass.beginFrame();
    }

    //? if >=1.21 {
    @Inject(
            method = "renderLevel",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/client/renderer/LevelRenderer;renderLevel(Lnet/minecraft/client/DeltaTracker;ZLnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/GameRenderer;Lnet/minecraft/client/renderer/LightTexture;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;)V",
                            shift = At.Shift.AFTER))
    private void satori$drawTiles(CallbackInfo ci) {
        TableTilePass.render();
    }
    //?} else {
    /*@Inject(
            method = "renderLevel",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/client/renderer/LevelRenderer;renderLevel(Lcom/mojang/blaze3d/vertex/PoseStack;FJZLnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/GameRenderer;Lnet/minecraft/client/renderer/LightTexture;Lorg/joml/Matrix4f;)V",
                            shift = At.Shift.AFTER))
    private void satori$drawTiles(CallbackInfo ci) {
        TableTilePass.render();
    }
    *///?}

    @Inject(method = "close", at = @At("HEAD"))
    private void satori$closeTiles(CallbackInfo ci) {
        TableTilePass.close();
    }
}
//?} else {
/*import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(GameRenderer.class)
abstract class TableTilePassMixin {
}
*///?}
