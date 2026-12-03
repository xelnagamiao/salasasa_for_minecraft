package cn.satori.mahjong;

import net.minecraft.core.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.*;

import java.util.UUID;

/** World metadata only. No Satori identity, credentials or mahjong state can enter NBT. */
public final class TableBlockEntity extends BlockEntity {
    public final TableLobby lobby = new TableLobby(this);
    public final TableSession session = new TableSession(this);
    private String gameId = "";
    private String roomLabel = "";
    private String builder = "";
    private UUID cloudTable = UUID.randomUUID();
    private boolean onlineProtected;
    private String feltColor = "";
    private int botMask;

    public TableBlockEntity(BlockPos pos, BlockState state) {
        super(SatoriMahjong.tableEntityType(), pos, state);
    }

    public String gameId() {
        return gameId;
    }

    public String roomLabel() { return roomLabel; }

    public boolean isOnlineProtected() {
        return onlineProtected;
    }

    public boolean isSatoriTable() {
        return getBlockState().getBlock() instanceof TableBlock tb && tb.isSatori();
    }

    public String feltColor() {
        return feltColor;
    }

    public void setFeltColor(String color) {
        String next = color == null ? "" : color;
        if (feltColor.equals(next)) return;
        feltColor = next;
        setChanged();
        if (level != null) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    public int botMask() {
        return botMask;
    }

    void setBotMask(int mask) {
        if (botMask == mask) return;
        botMask = mask;
        if (level != null) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    void setOnlineProtected(boolean value) {
        if (onlineProtected == value) return;
        onlineProtected = value;
        if (level != null) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    void label(String text) {
        if (roomLabel.equals(text)) return;
        roomLabel = text;
        if (level != null) level.sendBlockUpdated(worldPosition,getBlockState(),getBlockState(),3);
    }

    public UUID cloudTableId() {
        return cloudTable;
    }

    @Override
    public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        if (level instanceof net.minecraft.server.level.ServerLevel serverLevel)
            session.close();
        super.preRemoveSideEffects(pos, state);
    }

    public void setBuilder(UUID id) {
        builder = id.toString();
        setChanged();
    }

    public boolean canEdit(UUID id) {
        return builder.equals(id.toString());
    }

    public void link(String id) {
        gameId = id;
        setChanged();
        if (level != null)
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.putString("game_id", gameId);
        output.putString("builder", builder);
        output.putString("cloud_table_id", cloudTable.toString());
        if (!feltColor.isEmpty()) output.putString("felt_color", feltColor);
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        roomLabel = input.getStringOr("room_label", "");
        gameId = input.getStringOr("game_id", "");
        builder = input.getStringOr("builder", "");
        cloudTable = UUID.fromString(input.getStringOr("cloud_table_id", cloudTable.toString()));
        onlineProtected = input.getBooleanOr("online_protected", false);
        feltColor = input.getStringOr("felt_color", "");
        botMask = input.getIntOr("bot_mask", 0);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        tag.putString("room_label",roomLabel);
        tag.putString("game_id", gameId);
        tag.putString("cloud_table_id", cloudTable.toString());
        tag.putBoolean("online_protected", onlineProtected);
        tag.putString("felt_color", feltColor);
        tag.putInt("bot_mask", botMask);
        return tag;
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
