package cn.satori.mahjong.client;

import cn.satori.mahjong.HostedPackets;
import cn.satori.mahjong.SatoriMahjong;
import cn.satori.mahjong.ChairBlock;
import cn.satori.mahjong.TableBlockEntity;
import cn.satori.mahjong.TableSeating;
import cn.satori.mahjong.TableStatus;
import cn.satori.mahjong.TableSeatEntity;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

final class OutsideChairBotScreen extends CompatScreen {
    private final ResourceKey<Level> dimension;
    private final BlockPos table;
    private final JsonObject request;

    OutsideChairBotScreen(ResourceKey<Level> dimension, BlockPos table, JsonObject body) {
        super(Component.translatable("salasasa.ui.add_bot"));
        this.dimension = dimension;
        this.table = table;
        request = new JsonObject();
        request.addProperty("kind", "outsideChairAddBot");
        request.addProperty("chair", body.get("chair").getAsInt());
        request.addProperty("roster_revision", body.get("revision").getAsLong());
    }

    @Override protected void init() {
        int[] kinds = {0, 2, 3};
        int top = height / 2 - 40;
        for (int i = 0; i < kinds.length; i++) {
            int kind = kinds[i];
            addRenderableWidget(Button.builder(Component.translatable("salasasa.chair.bot." + kind), b -> {
                request.addProperty("botKind", kind);
                SatoriClient.sendHosted(new HostedPackets.Request(dimension, table, false, request.toString()));
                onClose();
            }).bounds(width / 2 - 74, top + i * 23, 148, 20).build());
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), b -> onClose())
                .bounds(width / 2 - 74, top + kinds.length * 23, 148, 20).build());
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.render(g, mouseX, mouseY, delta);
        g.drawCenteredString(font, title, width / 2, height / 2 - 57, 0xffffd479);
    }

    static void renderHint(GuiGraphics g) {
        var mc = Minecraft.getInstance();
        var hint = hint(mc);
        if (hint == null) return;
        int cx = g.guiWidth() / 2;
        int y = g.guiHeight() - 56;
        int w = mc.font.width(hint);
        g.fill(cx - w / 2 - 4, y - 3, cx + (w + 1) / 2 + 4, y + 11, 0xb0000000);
        g.drawCenteredString(mc.font, hint, cx, y, 0xffe7f2de);
    }

    static Component hint(Minecraft mc) {
        if (mc.player == null || mc.level == null || RenderCompat.getScreen(mc) != null || mc.player.isPassenger()
                || RenderCompat.isHudHidden(mc) || !(mc.hitResult instanceof BlockHitResult hit)
                || hit.getType() != HitResult.Type.BLOCK) return null;
        BlockPos pos = hit.getBlockPos();
        var state = mc.level.getBlockState(pos);
        if (!(state.getBlock() instanceof ChairBlock)) return null;
        BlockPos center = pos.relative(state.getValue(ChairBlock.FACING), 2);
        if (!(mc.level.getBlockEntity(center) instanceof TableBlockEntity table) || table.isSatoriTable()) return null;
        int chair = TableSeating.direction(center, SatoriMahjong.blockCenter(pos));
        int action = table.chairAction(chair);
        if (action != TableStatus.NONE) {
            String key = switch (action) {
                case TableStatus.ASK -> "ask";
                case TableStatus.PENDING -> "pending";
                case TableStatus.SHOWN -> "shown";
                case TableStatus.REMOVE -> "remove_hint";
                case TableStatus.EMPTY -> "empty_hint";
                case TableStatus.SEAT_ONLY -> "sit";
                default -> "";
            };
            return key.isEmpty() ? null : Component.translatable("salasasa.chair." + key)
                    .withStyle(st -> st.withColor(action == TableStatus.REMOVE ? 0xffd479 : 0xddffe4));
        }
        if (table.isOnlineProtected()) return null;
        boolean hasBot = table.botTier(chair) != 0;
        boolean occupied = !mc.level.getEntitiesOfClass(TableSeatEntity.class, new AABB(pos).inflate(.25),
                seat -> seat.center().equals(center) && seat.direction() == chair && seat.isVehicle()).isEmpty();
        if (occupied && !hasBot) return null;
        return Component.translatable(hasBot ? "salasasa.chair.remove_hint" : "salasasa.chair.empty_hint")
                .withStyle(st -> st.withColor(hasBot ? 0xffd479 : 0xddffe4));
    }
}
