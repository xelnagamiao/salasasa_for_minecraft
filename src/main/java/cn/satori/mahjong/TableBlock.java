package cn.satori.mahjong;

//? if >=1.20.5 && <26.3 {
import com.mojang.serialization.MapCodec;
//?}

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
//? if >=1.20.5 && <1.21.2 {
import net.minecraft.world.ItemInteractionResult;
//?}
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.*;

import org.jetbrains.annotations.Nullable;

public final class TableBlock extends BaseEntityBlock {
    public static final BooleanProperty LIT = BooleanProperty.create("lit");
    public static final IntegerProperty PART = IntegerProperty.create("part", 0, 8);
    private static final VoxelShape SHAPE =
            Shapes.or(
                    Block.box(0, 11, 0, 16, 16, 16),
                    Block.box(2, 0, 2, 5, 10, 5),
                    Block.box(11, 0, 11, 14, 10, 14));

    private final boolean satori;

    public TableBlock(Properties properties) {
        this(properties, false);
    }

    public TableBlock(Properties properties, boolean satori) {
        super(properties.lightLevel(state -> state.getValue(LIT) ? 15 : 0));
        this.satori = satori;
        registerDefaultState(stateDefinition.any().setValue(LIT, false).setValue(PART, 4));
    }

    public boolean isSatori() {
        return satori;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(LIT, PART);
    }

    @Override
    public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(
            Level level, BlockState state, BlockEntityType<T> type) {
        return state.getValue(PART) == 4 && !level.isClientSide()
                ? createTickerHelper(type, SatoriMahjong.tableEntityType(), TableLighting::tick)
                : null;
    }

    //? if >=1.21.5 {
    /*@Override
    protected void affectNeighborsAfterRemoval(
            BlockState state, ServerLevel serverLevel, BlockPos pos, boolean moving) {
        super.affectNeighborsAfterRemoval(state, serverLevel, pos, moving);
        TableAssembly.removed(serverLevel, center(pos, state), state.getValue(PART) == 4);
    }
    *///?} else {
    @Override
    public void onRemove(
            BlockState state, Level level, BlockPos pos, BlockState newState, boolean moving) {
        if (!state.is(newState.getBlock()) && level instanceof ServerLevel serverLevel) {
            if (state.getValue(PART) == 4 && level.getBlockEntity(pos) instanceof TableBlockEntity table) {
                if (table.isSatoriTable()) HostedServer.get(serverLevel.getServer()).destroyTable(table);
                else table.session.close();
            }
            super.onRemove(state, level, pos, newState, moving);
            TableAssembly.removed(serverLevel, center(pos, state), state.getValue(PART) == 4);
        } else {
            super.onRemove(state, level, pos, newState, moving);
        }
    }
    //?}

    //? if >=1.20.5 && <26.3 {
    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return simpleCodec(TableBlock::new);
    }
    //?}

    @Override
    public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return state.getValue(PART) == 4 ? new TableBlockEntity(pos, state) : null;
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    public VoxelShape getShape(
            BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override
    public void setPlacedBy(
            Level level,
            BlockPos pos,
            BlockState state,
            @Nullable LivingEntity placer,
            ItemStack stack) {
        if (placer != null && level.getBlockEntity(pos) instanceof TableBlockEntity table)
            table.setBuilder(placer.getUUID());
        if (!level.isClientSide()) TableAssembly.assemble(level, pos);
    }

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        return TableAssembly.canPlace(context) ? defaultBlockState() : null;
    }

    public static BlockState part(Block tableBlock, int x, int z) {
        return tableBlock.defaultBlockState().setValue(PART, (x + 1) * 3 + z + 1);
    }

    public static BlockState part(int x, int z) {
        return part(SatoriMahjong.table(), x, z);
    }

    public static BlockPos center(BlockPos pos, BlockState state) {
        int part = state.getValue(PART);
        return pos.offset(1 - part / 3, 0, 1 - part % 3);
    }

    public static boolean complete(Level level, BlockPos center) {
        if (!level.hasChunkAt(center)) return false;
        Block expected = level.getBlockState(center).getBlock();
        if (!(expected instanceof TableBlock)) return false;
        for (int x = -1; x <= 1; x++)
            for (int z = -1; z <= 1; z++) {
                BlockPos pos = center.offset(x, 0, z);
                if (!level.hasChunkAt(pos)) return false;
                var state = level.getBlockState(pos);
                if (!state.is(expected) || state.getValue(PART) != (x + 1) * 3 + z + 1)
                    return false;
            }
        return true;
    }

    @Override
    public float getDestroyProgress(
            BlockState state, Player player, BlockGetter level, BlockPos pos) {
        if (player.isCreative()) return super.getDestroyProgress(state, player, level, pos);
        if (isOnlineProtected(level, center(pos, state))) return 0.0f;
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
            java.util.function.BiConsumer<ItemStack, BlockPos> dropConsumer) {
        if (isOnlineProtected(level, center(pos, state))) return;
        super.onExplosionHit(state, level, pos, explosion, dropConsumer);
    }
    *///?} else if >=1.20.5 {
    @Override
    protected void onExplosionHit(
            BlockState state,
            Level level,
            BlockPos pos,
            Explosion explosion,
            java.util.function.BiConsumer<ItemStack, BlockPos> dropConsumer) {
        if (isOnlineProtected(level, center(pos, state))) return;
        super.onExplosionHit(state, level, pos, explosion, dropConsumer);
    }
    //?}

    static boolean isOnlineProtected(BlockGetter level, BlockPos center) {
        return level.getBlockEntity(center) instanceof TableBlockEntity table
                && table.isOnlineProtected();
    }

    //? if >=1.20.5 {
    @Override
    public BlockState playerWillDestroy(
            Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide() && player.isCreative() && state.getValue(PART) != 4)
            level.destroyBlock(center(pos, state), false);
        return super.playerWillDestroy(level, pos, state, player);
    }
    //?} else {
    /*@Override
    public void playerWillDestroy(
            Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide() && player.isCreative() && state.getValue(PART) != 4)
            level.destroyBlock(center(pos, state), false);
        super.playerWillDestroy(level, pos, state, player);
    }
    *///?}

    //? if >=1.21.2 {
    /*@Override
    protected InteractionResult useItemOn(
            ItemStack stack,
            BlockState state,
            Level level,
            BlockPos pos,
            Player player,
            net.minecraft.world.InteractionHand hand,
            BlockHitResult hit) {
        BlockPos center = center(pos, state);
        if (stack.getItem() instanceof net.minecraft.world.item.DyeItem dye) {
            if (!level.isClientSide() && level.getBlockEntity(center) instanceof TableBlockEntity table) {
                String dyeColor = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(dye).getPath().replace("_dye", "");
                table.setFeltColor(dyeColor);
                if (!player.isCreative()) stack.shrink(1);
                level.playSound(null, pos, net.minecraft.sounds.SoundEvents.DYE_USE,
                        net.minecraft.sounds.SoundSource.BLOCKS, 1.0f, 1.0f);
            }
            return InteractionResult.SUCCESS;
        }
        if (stack.is(net.minecraft.world.item.Items.WET_SPONGE)) {
            if (!level.isClientSide() && level.getBlockEntity(center) instanceof TableBlockEntity table) {
                table.setFeltColor("");
                level.playSound(null, pos, net.minecraft.sounds.SoundEvents.GENERIC_SPLASH,
                        net.minecraft.sounds.SoundSource.BLOCKS, 0.8f, 1.1f);
            }
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.TRY_WITH_EMPTY_HAND;
    }
    *///?} else if >=1.20.5 {
    @Override
    protected ItemInteractionResult useItemOn(
            ItemStack stack,
            BlockState state,
            Level level,
            BlockPos pos,
            Player player,
            net.minecraft.world.InteractionHand hand,
            BlockHitResult hit) {
        BlockPos center = center(pos, state);
        if (stack.getItem() instanceof net.minecraft.world.item.DyeItem dye) {
            if (!level.isClientSide() && level.getBlockEntity(center) instanceof TableBlockEntity table) {
                table.setFeltColor(dye.getDyeColor().getName());
                if (!player.isCreative()) stack.shrink(1);
                level.playSound(null, pos, net.minecraft.sounds.SoundEvents.DYE_USE,
                        net.minecraft.sounds.SoundSource.BLOCKS, 1.0f, 1.0f);
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide());
        }
        if (stack.is(net.minecraft.world.item.Items.WET_SPONGE)) {
            if (!level.isClientSide() && level.getBlockEntity(center) instanceof TableBlockEntity table) {
                table.setFeltColor("");
                level.playSound(null, pos, net.minecraft.sounds.SoundEvents.GENERIC_SPLASH,
                        net.minecraft.sounds.SoundSource.BLOCKS, 0.8f, 1.1f);
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide());
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }
    //?}

    //? if >=1.20.5 {
    @Override
    protected InteractionResult useWithoutItem(
            BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        return handleUse(state, level, pos, player);
    }
    //?} else {
    /*@Override
    public InteractionResult use(
            BlockState state, Level level, BlockPos pos, Player player, net.minecraft.world.InteractionHand hand, BlockHitResult hit) {
        ItemStack stack = player.getItemInHand(hand);
        BlockPos center = center(pos, state);
        if (stack.getItem() instanceof net.minecraft.world.item.DyeItem dye) {
            if (!level.isClientSide() && level.getBlockEntity(center) instanceof TableBlockEntity table) {
                table.setFeltColor(dye.getDyeColor().getName());
                if (!player.isCreative()) stack.shrink(1);
                level.playSound(null, pos, net.minecraft.sounds.SoundEvents.DYE_USE,
                        net.minecraft.sounds.SoundSource.BLOCKS, 1.0f, 1.0f);
            }
            return InteractionResult.sidedSuccess(level.isClientSide());
        }
        if (stack.is(net.minecraft.world.item.Items.WET_SPONGE)) {
            if (!level.isClientSide() && level.getBlockEntity(center) instanceof TableBlockEntity table) {
                table.setFeltColor("");
                level.playSound(null, pos, net.minecraft.sounds.SoundEvents.GENERIC_SPLASH,
                        net.minecraft.sounds.SoundSource.BLOCKS, 0.8f, 1.1f);
            }
            return InteractionResult.sidedSuccess(level.isClientSide());
        }
        return handleUse(state, level, pos, player);
    }
    *///?}

    private InteractionResult handleUse(BlockState state, Level level, BlockPos pos, Player player) {
        if (level.isClientSide()) return InteractionResult.SUCCESS;
        BlockPos center = center(pos, state);
        if (!complete(level, center)) {
            SatoriMahjong.actionBar(player, Component.translatable("satori.table.incomplete"));
            return InteractionResult.SUCCESS;
        }
        if (player instanceof ServerPlayer serverPlayer) {
            if (satori && player.isShiftKeyDown()) return InteractionResult.PASS;
            if (!player.isPassenger() && level.getBlockEntity(center) instanceof TableBlockEntity table
                    && !table.isSatoriTable() && table.session.localPlaying()) return InteractionResult.SUCCESS;
            TableSeating.sit(
                    serverPlayer, center, TableSeating.direction(center, player.position()));
        }
        return InteractionResult.SUCCESS;
    }
}
