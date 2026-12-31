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
    /** Packed 4 seats x 4 bits: 0=none, 1=摸打(kind 0), 2=牌效(kind 2), 3=高性能(kind 3). */
    private int botSeats;
    private int chairActions;
    private final String[] seatLabels = {"", "", "", ""};

    public int chairAction(int chair) { return TableStatus.get(chairActions, chair); }
    public String seatLabel(int chair) { return seatLabels[chair]; }

    void updateChairs(int actions, String[] labels) {
        if (actions == chairActions && java.util.Arrays.equals(labels, seatLabels)) return;
        chairActions = actions;
        System.arraycopy(labels, 0, seatLabels, 0, 4);
        if (level != null) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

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

    public int botSeats() {
        return botSeats;
    }

    public int botTier(int chair) {
        return (botSeats >>> (chair * 4)) & 0xF;
    }

    void setBotSeats(int packed) {
        if (botSeats == packed) return;
        botSeats = packed;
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
    public void setRemoved() {
        if (level instanceof net.minecraft.server.level.ServerLevel)
            session.close();
        super.setRemoved();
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

    //? if >=1.21.5 {
    /*@Override
    public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        if (level instanceof net.minecraft.server.level.ServerLevel serverLevel) {
            if (isSatoriTable()) HostedServer.get(serverLevel.getServer()).destroyTable(this);
            else session.close();
        }
        super.preRemoveSideEffects(pos, state);
    }
    *///?}

    //? if >=1.21.6 {
    /*@Override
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
        String savedCloud = input.getStringOr("cloud_table_id", "");
        if (!savedCloud.isEmpty()) {
            try {
                cloudTable = UUID.fromString(savedCloud);
            } catch (IllegalArgumentException ignored) {}
        }
        onlineProtected = input.getBooleanOr("online_protected", false);
        feltColor = input.getStringOr("felt_color", "");
        botSeats = input.getIntOr("bot_seats", 0);
        chairActions = input.getIntOr("chair_actions", 0);
        for (int i = 0; i < 4; i++) seatLabels[i] = input.getStringOr("seat_status_" + i, "");
    }
    *///?} else if >=1.20.5 {
    @Override
    protected void saveAdditional(CompoundTag output, HolderLookup.Provider registries) {
        super.saveAdditional(output, registries);
        writeTableTag(output);
    }

    @Override
    protected void loadAdditional(CompoundTag input, HolderLookup.Provider registries) {
        super.loadAdditional(input, registries);
        readTableTag(input);
    }
    //?} else {
    /*@Override
    protected void saveAdditional(CompoundTag output) {
        super.saveAdditional(output);
        writeTableTag(output);
    }

    @Override
    public void load(CompoundTag input) {
        super.load(input);
        readTableTag(input);
    }
    *///?}

    //? if <1.21.6 {
    private void writeTableTag(CompoundTag output) {
        output.putString("game_id", gameId);
        output.putString("builder", builder);
        output.putString("cloud_table_id", cloudTable.toString());
        if (!feltColor.isEmpty()) output.putString("felt_color", feltColor);
    }

    private void readTableTag(CompoundTag input) {
        roomLabel = input.contains("room_label") ? input.getString("room_label") : "";
        gameId = input.contains("game_id") ? input.getString("game_id") : "";
        builder = input.contains("builder") ? input.getString("builder") : "";
        String savedCloud = input.contains("cloud_table_id") ? input.getString("cloud_table_id") : "";
        if (!savedCloud.isEmpty()) {
            try {
                cloudTable = UUID.fromString(savedCloud);
            } catch (IllegalArgumentException ignored) {}
        }
        onlineProtected = input.getBoolean("online_protected");
        feltColor = input.contains("felt_color") ? input.getString("felt_color") : "";
        botSeats = input.getInt("bot_seats");
        chairActions = input.getInt("chair_actions");
        for (int i = 0; i < 4; i++) seatLabels[i] = input.getString("seat_status_" + i);
    }
    //?}

    //? if >=1.20.5 {
    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return buildUpdateTag();
    }
    //?} else {
    /*@Override
    public CompoundTag getUpdateTag() {
        return buildUpdateTag();
    }
    *///?}

    private CompoundTag buildUpdateTag() {
        CompoundTag tag = new CompoundTag();
        tag.putString("room_label",roomLabel);
        tag.putString("game_id", gameId);
        tag.putString("cloud_table_id", cloudTable.toString());
        tag.putBoolean("online_protected", onlineProtected);
        tag.putString("felt_color", feltColor);
        tag.putInt("bot_seats", botSeats);
        tag.putInt("chair_actions", chairActions);
        for (int i = 0; i < 4; i++) if (!seatLabels[i].isEmpty()) tag.putString("seat_status_" + i, seatLabels[i]);
        return tag;
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    public net.minecraft.world.phys.AABB getRenderBoundingBox() {
        return new net.minecraft.world.phys.AABB(
                worldPosition.getX() - 2,
                worldPosition.getY(),
                worldPosition.getZ() - 2,
                worldPosition.getX() + 3,
                worldPosition.getY() + 4,
                worldPosition.getZ() + 3);
    }
}
