package cn.satori.mahjong.client;

import cn.salasasa.platform.LobbyRules;
import com.google.gson.JsonObject;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;

import static cn.satori.mahjong.client.SalasasaClient.*;

final class RoomPasswordScreen extends CompatScreen {
    private final SalasasaScreen parent;
    private final String roomId, instance;
    private SecretEditBox field;
    private Button join;
    private int x, y, span;
    private String error = "";

    RoomPasswordScreen(SalasasaScreen parent, JsonObject room) {
        super(Component.translatable("salasasa.rooms.password_for", str(room,"room_name",str(room,"room_id",""))));
        this.parent = parent;
        roomId = str(room,"room_id","");
        instance = str(room,"instance_id","");
    }

    @Override protected void init() {
        String draft = field == null ? "" : field.getValue();
        span = Math.min(248, width - 30);
        x = (width - span) / 2;
        y = height / 2 - 19;
        var label = Component.translatable("salasasa.ui.password");
        field = addRenderableWidget(new SecretEditBox(font, x, y, span, label));
        field.setMaxLength(128);
        field.setHint(label);
        int half = (span - 4) / 2;
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), b -> onClose())
                .bounds(x, y + 24, half, 20).build());
        join = addRenderableWidget(Button.builder(Component.translatable("salasasa.rooms.join"), b -> submit())
                .bounds(x + half + 4, y + 24, span - half - 4, 20).build());
        field.setResponder(s -> refreshJoin());
        field.setValue(draft);
        refreshJoin();
        setInitialFocus(field);
    }

    private void submit() {
        if (!join.active) return;
        for (var entry : parent.c.rooms) {
            if (!entry.isJsonObject()) continue;
            var room = entry.getAsJsonObject();
            if (roomId.equals(str(room,"room_id","")) && instance.equals(str(room,"instance_id",""))
                    && !flag(room,"is_game_running") && LobbyRules.supported(room)) {
                error = "";
                parent.c.joinRoom(roomId, flag(room,"has_password") ? field.getValue() : "", this);
                return;
            }
        }
        parent.c.message = Component.translatable("salasasa.rooms.unavailable").getString();
        onClose();
    }

    void failed(String reason) {
        error = reason;
        refreshJoin();
    }

    void refreshJoin() { join.active = !parent.c.waitingForRoomJoin() && !field.getValue().isEmpty(); }

    @Override public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (getFocused() == field && (keyCode == InputConstants.KEY_RETURN || keyCode == InputConstants.KEY_NUMPADENTER)) {
            submit();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override public void onClose() { field.setValue(""); RenderCompat.setScreen(minecraft, parent); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void render(GuiGraphics g, int mx, int my, float dt) {
        String status = parent.c.waitingForRoomJoin() ? parent.c.roomJoinStatus(this) : error;
        g.fill(x-7, y-24, x+span+7, y+(status.isBlank() ? 51 : 70), 0xf01b2528);
        g.drawString(font, font.plainSubstrByWidth(title.getString(),span), x, y-15, 0xfff1eadb, false);
        super.render(g,mx,my,dt);
        if (!status.isBlank()) g.drawCenteredString(font,
                font.plainSubstrByWidth(status,span), width/2, y+55, 0xffffd193);
    }
    //? if >=1.20.2 {
    @Override public void renderBackground(GuiGraphics g, int mx, int my, float dt) {}
    //?} else {
    /*@Override public void renderBackground(GuiGraphics g) {}
    *///?}
}
