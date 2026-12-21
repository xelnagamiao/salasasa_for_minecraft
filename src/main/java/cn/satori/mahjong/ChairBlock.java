package cn.satori.mahjong;

//? if >=1.20.5 && <26.3 {
import com.mojang.serialization.MapCodec;
//?}

import net.minecraft.core.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.block.state.properties.*;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.*;

/** A table-owned chair. Facing points toward its center, two blocks away. */
public final class ChairBlock extends HorizontalDirectionalBlock {
    public ChairBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    //? if >=1.20.5 && <26.3 {
    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() {
        return simpleCodec(ChairBlock::new);
    }
    //?}

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) {
        b.add(FACING);
    }

    @Override
    public VoxelShape getShape(
            BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        VoxelShape seat = Shapes.or(Block.box(1, 5, 1, 15, 10, 15), Block.box(6, 0, 6, 10, 5, 10));
        return Shapes.or(
                seat,
                switch (state.getValue(FACING)) {
                    case NORTH -> Block.box(1, 9, 12, 15, 23, 16);
                    case SOUTH -> Block.box(1, 9, 0, 15, 23, 4);
                    case EAST -> Block.box(0, 9, 1, 4, 23, 15);
                    case WEST -> Block.box(12, 9, 1, 16, 23, 15);
                    default -> throw new IllegalStateException("Horizontal chair facing required");
                });
    }

    //? if >=1.21.5 {
    /*@Override
    protected void affectNeighborsAfterRemoval(
            BlockState state, ServerLevel serverLevel, BlockPos pos, boolean moving) {
        super.affectNeighborsAfterRemoval(state, serverLevel, pos, moving);
        TableAssembly.removed(serverLevel, pos.relative(state.getValue(FACING), 2), false);
    }
    *///?} else {
    @Override
    public void onRemove(
            BlockState state,
            Level level,
            BlockPos pos,
            BlockState newState,
            boolean moving) {
        super.onRemove(state, level, pos, newState, moving);
        if (!state.is(newState.getBlock()) && level instanceof ServerLevel serverLevel) {
            TableAssembly.removed(serverLevel, pos.relative(state.getValue(FACING), 2), false);
        }
    }
    //?}

    @Override
    public float getDestroyProgress(
            BlockState state, Player player, BlockGetter level, BlockPos pos) {
        if (player.isCreative()) return super.getDestroyProgress(state, player, level, pos);
        BlockPos center = pos.relative(state.getValue(FACING), 2);
        if (TableBlock.isOnlineProtected(level, center)) return 0.0f;
        // Fixed 10.0 seconds (200 ticks) for both bare hands and any tool, no Shift required.
        return 1.0f / 200.0f;
    }

    //? if >=1.21.2 {
    /*@Override
    protected void onExplosionHit(
            BlockState state,
            ServerLevel level,
            BlockPos pos,
            Explosion explosion,
            java.util.function.BiConsumer<net.minecraft.world.item.ItemStack, BlockPos> dropConsumer) {
        BlockPos center = pos.relative(state.getValue(FACING), 2);
        if (TableBlock.isOnlineProtected(level, center)) return;
        super.onExplosionHit(state, level, pos, explosion, dropConsumer);
    }
    *///?} else if >=1.20.5 {
    @Override
    protected void onExplosionHit(
            BlockState state,
            Level level,
            BlockPos pos,
            Explosion explosion,
            java.util.function.BiConsumer<net.minecraft.world.item.ItemStack, BlockPos> dropConsumer) {
        BlockPos center = pos.relative(state.getValue(FACING), 2);
        if (TableBlock.isOnlineProtected(level, center)) return;
        super.onExplosionHit(state, level, pos, explosion, dropConsumer);
    }
    //?}

    //? if >=1.20.5 {
    @Override
    public BlockState playerWillDestroy(
            Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide() && player.isCreative())
            level.destroyBlock(pos.relative(state.getValue(FACING), 2), false);
        return super.playerWillDestroy(level, pos, state, player);
    }
    //?} else {
    /*@Override
    public void playerWillDestroy(
            Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide() && player.isCreative())
            level.destroyBlock(pos.relative(state.getValue(FACING), 2), false);
        super.playerWillDestroy(level, pos, state, player);
    }
    *///?}

    //? if >=1.20.5 {
    @Override
    protected InteractionResult useWithoutItem(
            BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        return handleUse(state, level, pos, player);
    }
    //?} else {
    /*@Override
    public InteractionResult use(
            BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        return handleUse(state, level, pos, player);
    }
    *///?}

    private InteractionResult handleUse(BlockState state, Level level, BlockPos pos, Player player) {
        if (player instanceof ServerPlayer serverPlayer) {
            BlockPos center = pos.relative(state.getValue(FACING), 2);
            int chair = TableSeating.direction(center, SatoriMahjong.blockCenter(pos));
            if (level.getBlockEntity(center) instanceof TableBlockEntity table) {
                if (player.isShiftKeyDown() && table.session.openChairBotMenu(serverPlayer, chair))
                    return InteractionResult.SUCCESS;
                if (!table.isSatoriTable() && table.session.requestHandReveal(serverPlayer, chair))
                    return InteractionResult.SUCCESS;
                if (TableSession.tryToggleChairBot(table, serverPlayer, chair)) return InteractionResult.SUCCESS;
            }
            if (!player.isShiftKeyDown()) TableSeating.sit(serverPlayer, center, chair);
        }
        return InteractionResult.SUCCESS;
    }

    boolean openBotMenu(ServerPlayer player, BlockPos pos) {
        var level = player.level();
        BlockPos center = pos.relative(level.getBlockState(pos).getValue(FACING), 2);
        return level.getBlockEntity(center) instanceof TableBlockEntity table
                && table.session.openChairBotMenu(player, TableSeating.direction(center, SatoriMahjong.blockCenter(pos)));
    }
}
