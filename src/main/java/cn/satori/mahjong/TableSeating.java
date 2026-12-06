package cn.satori.mahjong;

import net.minecraft.core.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.vehicle.DismountHelper;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.*;

/** Physical seating. Public lobby claims never authenticate a cloud game seat. */
public final class TableSeating {
    private TableSeating() {}

    public static Direction outward(int seat) {
        return switch (Math.floorMod(seat, 4)) {
            case 0 -> Direction.SOUTH;
            case 1 -> Direction.WEST;
            case 2 -> Direction.NORTH;
            default -> Direction.EAST;
        };
    }

    public static int direction(BlockPos center, Vec3 point) {
        double x = point.x - center.getX() - .5, z = point.z - center.getZ() - .5;
        return Math.abs(z) >= Math.abs(x) ? (z >= 0 ? 0 : 2) : (x < 0 ? 1 : 3);
    }

    public static BlockPos chair(BlockPos center, int seat) {
        return center.relative(outward(seat), 2);
    }

    /** The rider's animated feet sit inside the chair. Pick a supported, clear standing
     * position without dismounting the live player or disturbing the other seats. */
    public static Vec3 standingPosition(LivingEntity rider, BlockPos chair, Direction outward) {
        var level = rider.level();
        var left = outward.getCounterClockWise();
        var right = outward.getClockWise();
        var candidates = java.util.List.of(chair.relative(outward), chair.relative(left), chair.relative(right),
                chair.relative(outward).relative(left), chair.relative(outward).relative(right), chair);
        for (int height : new int[]{0, 1, -1, 2}) {
            for (BlockPos base : candidates) {
                BlockPos pos = base.above(height);
                if (!level.hasChunkAt(pos)) continue;
                Vec3 exit = DismountHelper.findSafeDismountLocation(rider.getType(), level, pos, true);
                if (exit == null) continue;
                var bounds = rider.getDimensions(Pose.STANDING).makeBoundingBox(exit);
                if (level.noCollision(rider, bounds)
                        && level.getEntities(rider, bounds, other -> other instanceof LivingEntity).isEmpty()) return exit;
            }
        }
        return null;
    }

    /** Legacy saves contain an empty RootVehicle at the exact cushion position.
     * Restrict migration to an actual chair beneath that specific seated pose. */
    public static boolean recoverLegacySeat(ServerPlayer player) {
        if (player.isPassenger()) return false;
        double feetOffset = TableSeatEntity.CUSHION_TOP - TableSeatEntity.PLAYER_HIP_HEIGHT * player.getScale();
        BlockPos chair = BlockPos.containing(player.getX(), player.getY() - feetOffset + .001, player.getZ());
        if (Math.abs(player.getX() - chair.getX() - .5) > .01
                || Math.abs(player.getZ() - chair.getZ() - .5) > .01
                || Math.abs(player.getY() - chair.getY() - feetOffset) > .01) return false;
        var state = player.level().getBlockState(chair);
        if (!state.is(SatoriMahjong.chair())) return false;
        Vec3 exit = standingPosition(player, chair, state.getValue(ChairBlock.FACING).getOpposite());
        if (exit == null) return false;
        player.teleportTo(exit.x, exit.y, exit.z);
        return true;
    }

    public static boolean furnish(Level level, BlockPos center) {
        if (!TableBlock.complete(level, center)) return false;
        for (int seat = 0; seat < 4; seat++) {
            BlockPos pos = chair(center, seat);
            var state = level.getBlockState(pos);
            var above = level.getBlockState(pos.above());
            if (!level.hasChunkAt(pos)
                    || !(above.isAir() || above.canBeReplaced())
                    || !(state.isAir()
                            || state.canBeReplaced()
                            || state.is(SatoriMahjong.chair())
                                    && state.getValue(ChairBlock.FACING)
                                            == outward(seat).getOpposite())) return false;
        }
        for (int seat = 0; seat < 4; seat++) {
            BlockPos pos = chair(center, seat);
            var above = level.getBlockState(pos.above());
            if (!above.isAir() && above.canBeReplaced()) {
                level.setBlockAndUpdate(pos.above(), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
            }
            level.setBlockAndUpdate(
                    pos,
                    SatoriMahjong.chair()
                            .defaultBlockState()
                            .setValue(ChairBlock.FACING, outward(seat).getOpposite()));
        }
        return true;
    }

    public static boolean sit(ServerPlayer player, BlockPos center, int seat) {
        var level = player.level();
        if (seat < 0
                || seat > 3
                || !level.hasChunkAt(center)
                || player.distanceToSqr(center.getCenter()) > 64
                || !level.mayInteract(player, center)) return false;
        if (!TableBlock.complete(level, center)) {
            player.displayClientMessage(Component.translatable("satori.table.incomplete"), true);
            return false;
        }
        var table = (TableBlockEntity) level.getBlockEntity(center);
        if (!table.isSatoriTable()) {
            // Only allow sitting on an empty chair (or own seat); clicking a bot chair never redirects to another seat.
            if (table.session.hasBotAtChair(seat)) {
                TableSession.tryToggleChairBot(table, player, seat);
                return false;
            }
            if (!table.session.allowsSeat(player, seat)) return false;
        } else if (!HostedServer.get(level.getServer()).allowsSeat(player, table, seat)) {
            player.displayClientMessage(Component.translatable("satori.seat.occupied"), true);
            return false;
        }
        final int targetSeat = seat;
        if (!furnish(level, center)) {
            player.displayClientMessage(Component.translatable("satori.seat.space"), true);
            return false;
        }
        if (player.getVehicle() instanceof TableSeatEntity existing
                && existing.center().equals(center)
                && existing.direction() == targetSeat) {
            open(player, center);
            return true;
        }
        BlockPos pos = chair(center, targetSeat);
        var occupied =
                level.getEntitiesOfClass(
                        TableSeatEntity.class,
                        new AABB(pos).inflate(.1),
                        entity ->
                                entity.center().equals(center)
                                        && entity.direction() == targetSeat
                                        && entity.isVehicle());
        if (!occupied.isEmpty()) {
            player.displayClientMessage(Component.translatable("satori.seat.occupied"), true);
            return false;
        }
        if (player.isPassenger()) player.stopRiding();
        TableSeatEntity entity = new TableSeatEntity(SatoriMahjong.seatEntityType(), level);
        entity.configure(center, targetSeat);
        level.addFreshEntity(entity);
        if (!player.startRiding(entity)) {
            entity.discard();
            return false;
        }
        player.setYRot(180 + targetSeat * 90);
        player.setYHeadRot(player.getYRot());
        player.setYBodyRot(player.getYRot());
        open(player, center);
        return true;
    }

    private static void open(ServerPlayer player, BlockPos center) {
        var table = (TableBlockEntity) player.level().getBlockEntity(center);
        if (table.isSatoriTable()) {
            HostedServer.get(player.level().getServer()).openTable(player, table);
        } else {
            table.session.open(player);
        }
    }
}
