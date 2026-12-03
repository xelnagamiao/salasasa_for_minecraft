package cn.satori.mahjong.mixin;

import cn.satori.mahjong.TableSeatEntity;
import cn.satori.mahjong.TableSeating;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A mahjong chair is a transient vehicle. Player files retain a safe position to stand
 * on next login; normal mounts still use vanilla's RootVehicle serialization. */
@Mixin(ServerPlayer.class)
abstract class SeatPlayerSaveMixin {
    @Inject(method = "saveParentVehicle", at = @At("HEAD"), cancellable = true)
    private void salasasa$saveSeatExit(ValueOutput output, CallbackInfo ci) {
        var player = (ServerPlayer)(Object)this;
        if (!(player.getVehicle() instanceof TableSeatEntity seat)) return;
        Vec3 exit = TableSeating.standingPosition(player, TableSeating.chair(seat.center(), seat.direction()),
                TableSeating.outward(seat.direction()));
        if (exit == null) return;
        output.store("Pos", Vec3.CODEC, exit);
        ci.cancel();
    }

    @Inject(method = "loadAndSpawnParentVehicle", at = @At("HEAD"), cancellable = true)
    private void salasasa$recoverLegacyExit(ValueInput input, CallbackInfo ci) {
        var vehicle = input.child("RootVehicle").flatMap(root -> root.child("Entity"));
        if (vehicle.isPresent() && vehicle.get().getString("id").isEmpty()
                && TableSeating.recoverLegacySeat((ServerPlayer)(Object)this)) ci.cancel();
    }
}
