package cn.satori.mahjong.client.mixin;

import cn.satori.mahjong.client.SeatedCamera;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Give an authenticated observer the same unobstructed near-hand view as the seated player. */
@Mixin(EntityRenderDispatcher.class)
abstract class WatchedPlayerRenderMixin {
    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private void salasasa$hideWatchedPlayer(Entity entity, Frustum frustum, double x, double y, double z,
                                           CallbackInfoReturnable<Boolean> result) {
        if (SeatedCamera.hidesWatchedPlayer(entity)) result.setReturnValue(false);
    }
}
