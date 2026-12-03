package cn.satori.mahjong.mixin;

import cn.satori.mahjong.TableSeatEntity;
import cn.satori.mahjong.TableSeating;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A mahjong chair is a transient vehicle. Player files retain a safe position to stand
 * on next login; normal mounts still use vanilla's RootVehicle serialization. */
@Mixin(ServerPlayer.class)
abstract class SeatPlayerSaveMixin {
    @Inject(method = "addAdditionalSaveData", at = @At("TAIL"))
    private void salasasa$saveSeatExit(CompoundTag output, CallbackInfo ci) {
        var player = (ServerPlayer) (Object) this;
        if (!(player.getVehicle() instanceof TableSeatEntity seat)) return;
        Vec3 exit =
                TableSeating.standingPosition(
                        player,
                        TableSeating.chair(seat.center(), seat.direction()),
                        TableSeating.outward(seat.direction()));
        if (exit == null) return;
        ListTag pos = new ListTag();
        pos.add(DoubleTag.valueOf(exit.x));
        pos.add(DoubleTag.valueOf(exit.y));
        pos.add(DoubleTag.valueOf(exit.z));
        output.put("Pos", pos);
        output.remove("RootVehicle");
    }

    @Inject(method = "readAdditionalSaveData", at = @At("TAIL"))
    private void salasasa$recoverLegacyExit(CompoundTag input, CallbackInfo ci) {
        if (input.contains("RootVehicle")) {
            CompoundTag vehicle = input.getCompound("RootVehicle").getCompound("Entity");
            if (vehicle.getString("id").isEmpty()) {
                TableSeating.recoverLegacySeat((ServerPlayer) (Object) this);
            }
        }
    }
}
