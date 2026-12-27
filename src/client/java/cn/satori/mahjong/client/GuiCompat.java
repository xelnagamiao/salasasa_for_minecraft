package cn.satori.mahjong.client;

import cn.satori.mahjong.SatoriMahjong;
import com.mojang.blaze3d.platform.InputConstants;
//? if <1.21.11 {
import com.mojang.blaze3d.systems.RenderSystem;
//?}
import java.net.URI;
import java.util.function.BiFunction;
import net.minecraft.SharedConstants;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
//? if >=26.4 {
/*import net.minecraft.client.gui.GuiPipeline;
*///?} else if >=1.21.11 {
/*import net.minecraft.client.renderer.RenderPipelines;
*///?}
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
//? if >=1.21.9 {
/*import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
*///?}
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.Holder;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.level.Level;

public final class GuiCompat {
    private GuiCompat() {}

    static void pushPose(GuiGraphics g) {
        //? if >=1.21.6 {
        /*g.pose().pushMatrix();
        *///?} else {
        g.pose().pushPose();
        //?}
    }

    static void popPose(GuiGraphics g) {
        //? if >=1.21.6 {
        /*g.pose().popMatrix();
        *///?} else {
        g.pose().popPose();
        //?}
    }

    static void translate(GuiGraphics g, float x, float y) {
        //? if >=1.21.6 {
        /*g.pose().translate(x, y);
        *///?} else {
        g.pose().translate(x, y, 0f);
        //?}
    }

    static void translateZ(GuiGraphics g, float z) {
        //? if <1.21.6 {
        g.pose().translate(0f, 0f, z);
        //?}
    }

    static void scale(GuiGraphics g, float sx, float sy) {
        //? if >=1.21.6 {
        /*g.pose().scale(sx, sy);
        *///?} else {
        g.pose().scale(sx, sy, 1f);
        //?}
    }

    static void rotateZ(GuiGraphics g, float radians) {
        //? if >=1.21.6 {
        /*g.pose().rotate(radians);
        *///?} else {
        g.pose().mulPose(com.mojang.math.Axis.ZP.rotation(radians));
        //?}
    }

    static void blit(GuiGraphics g, ResourceLocation texture, int x, int y,
                     float u, float v, int width, int height, int texWidth, int texHeight) {
        //? if >=26.4 {
        /*g.blit(GuiPipeline.TEXTURED, texture, x, y, u, v, width, height, texWidth, texHeight);
        *///?} else if >=1.21.11 {
        /*g.blit(RenderPipelines.GUI_TEXTURED, texture, x, y, u, v, width, height, texWidth, texHeight);
        *///?} else {
        g.blit(texture, x, y, u, v, width, height, texWidth, texHeight);
        //?}
    }

    static void blit(GuiGraphics g, ResourceLocation texture, int x, int y, int width, int height,
                     float u, float v, int uWidth, int vHeight, int texWidth, int texHeight) {
        //? if >=26.4 {
        /*g.blit(GuiPipeline.TEXTURED, texture, x, y, u, v, width, height, uWidth, vHeight, texWidth, texHeight);
        *///?} else if >=1.21.11 {
        /*g.blit(RenderPipelines.GUI_TEXTURED, texture, x, y, u, v, width, height, uWidth, vHeight, texWidth, texHeight);
        *///?} else {
        g.blit(texture, x, y, width, height, u, v, uWidth, vHeight, texWidth, texHeight);
        //?}
    }

    static void blitTinted(GuiGraphics g, ResourceLocation texture, int x, int y, int width, int height,
                           float u, float v, int uWidth, int vHeight, int texWidth, int texHeight,
                           float r, float gr, float b, float a) {
        //? if >=26.4 {
        /*g.blit(GuiPipeline.TEXTURED, texture, x, y, u, v, width, height, uWidth, vHeight, texWidth, texHeight, argb(r, gr, b, a));
        *///?} else if >=1.21.11 {
        /*g.blit(RenderPipelines.GUI_TEXTURED, texture, x, y, u, v, width, height, uWidth, vHeight, texWidth, texHeight, argb(r, gr, b, a));
        *///?} else {
        RenderSystem.enableBlend();
        g.setColor(r, gr, b, a);
        try {
            g.blit(texture, x, y, width, height, u, v, uWidth, vHeight, texWidth, texHeight);
        } finally {
            g.setColor(1f, 1f, 1f, 1f);
        }
        //?}
    }

    static void blitSprite(GuiGraphics g, ResourceLocation sprite, int x, int y, int width, int height) {
        //? if >=26.4 {
        /*g.blitSprite(GuiPipeline.TEXTURED, sprite, x, y, width, height);
        *///?} else if >=1.21.11 {
        /*g.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, x, y, width, height);
        *///?} else if >=1.20.2 {
        g.blitSprite(sprite, x, y, width, height);
        //?} else {
        /*g.fill(x, y, x + width, y + height, 0xFF000000);
        g.fill(x + 1, y + 1, x + width - 1, y + height - 1, 0xFF6B6B6B);
        g.fill(x + 2, y + 2, x + width - 1, y + height - 1, 0xFF555555);
        g.fill(x + 1, y + 1, x + width - 2, y + 2, 0xFFA0A0A0);
        g.fill(x + 1, y + 1, x + 2, y + height - 2, 0xFF8C8C8C);
        *///?}
    }

    static void blitSpriteTinted(GuiGraphics g, ResourceLocation sprite, int x, int y, int width, int height,
                                 float r, float gr, float b, float a) {
        //? if >=26.4 {
        /*g.blitSprite(GuiPipeline.TEXTURED, sprite, x, y, width, height, argb(r, gr, b, a));
        *///?} else if >=1.21.11 {
        /*g.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, x, y, width, height, argb(r, gr, b, a));
        *///?} else if >=1.20.2 {
        RenderSystem.enableBlend();
        g.setColor(r, gr, b, a);
        try {
            g.blitSprite(sprite, x, y, width, height);
        } finally {
            g.setColor(1f, 1f, 1f, 1f);
        }
        //?} else {
        /*int tint = argb(r, gr, b, a);
        g.fill(x, y, x + width, y + height, 0xFF000000);
        g.fill(x + 1, y + 1, x + width - 1, y + height - 1, tint);
        g.fill(x + 1, y + 1, x + width - 2, y + 2, 0x33FFFFFF);
        g.fill(x + 1, y + height - 2, x + width - 1, y + height - 1, 0x44000000);
        *///?}
    }

    private static int argb(float r, float g, float b, float a) {
        int ai = Math.clamp(Math.round(a * 255f), 0, 255);
        int ri = Math.clamp(Math.round(r * 255f), 0, 255);
        int gi = Math.clamp(Math.round(g * 255f), 0, 255);
        int bi = Math.clamp(Math.round(b * 255f), 0, 255);
        return (ai << 24) | (ri << 16) | (gi << 8) | bi;
    }

    static void renderWidget(AbstractWidget widget, GuiGraphics g, int mx, int my, float delta) {
        //? if >=26.4 {
        /*widget.extractRenderState(g);
        *///?} else if >=26.1 {
        /*widget.extractRenderState(g, mx, my, delta);
        *///?} else {
        widget.render(g, mx, my, delta);
        //?}
    }

    static boolean mouseClicked(AbstractWidget widget, double mx, double my, int button) {
        //? if >=1.21.9 {
        /*return widget.mouseClicked(new MouseButtonEvent(mx, my, new MouseButtonInfo(button, 0)), false);
        *///?} else {
        return widget.mouseClicked(mx, my, button);
        //?}
    }

    static void pressButton(Button button) {
        //? if >=1.21.9 {
        /*button.onPress(new MouseButtonEvent(button.getX(), button.getY(), new MouseButtonInfo(0, 0)));
        *///?} else {
        button.onPress();
        //?}
    }

    static void tooltip(GuiGraphics g, Font font, Component text, int mx, int my) {
        //? if >=1.21.11 {
        /*g.setTooltipForNextFrame(font, text, mx, my);
        *///?} else {
        g.renderTooltip(font, text, mx, my);
        //?}
    }

    static void playUiSound(ResourceLocation id, float pitch, float volume) {
        var event = SoundEvent.createVariableRangeEvent(id);
        //? if >=26.4 {
        /*Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(Holder.direct(event), pitch, volume));
        *///?} else {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(event, pitch, volume));
        //?}
    }

    static void clientMessage(Minecraft mc, Component message) {
        if (mc.player == null) return;
        //? if >=26.1 {
        /*mc.player.sendSystemMessage(message);
        *///?} else {
        mc.player.displayClientMessage(message, false);
        //?}
    }

    static void overlayMessage(Minecraft mc, Component message) {
        if (mc.player == null) return;
        //? if >=26.1 {
        /*mc.player.sendOverlayMessage(message);
        *///?} else {
        mc.player.displayClientMessage(message, true);
        //?}
    }

    static void confirmLinkNow(Screen parent, String url) {
        //? if >=26.3 {
        /*ConfirmLinkScreen.confirmLinkNow(parent, URI.create(url));
        *///?} else if >=1.20.5 {
        ConfirmLinkScreen.confirmLinkNow(parent, url);
        //?} else {
        /*ConfirmLinkScreen.confirmLinkNow(url, parent, true);
        *///?}
    }

    public static Button.OnPress confirmLink(Screen parent, String url, boolean trusted) {
        //? if >=26.3 {
        /*return ConfirmLinkScreen.confirmLink(parent, URI.create(url), trusted);
        *///?} else if >=1.20.5 {
        return ConfirmLinkScreen.confirmLink(parent, url, trusted);
        //?} else {
        /*return b -> net.minecraft.client.Minecraft.getInstance().setScreen(
                new ConfirmLinkScreen(ok -> { if (ok) openUri(url); net.minecraft.client.Minecraft.getInstance().setScreen(parent); }, url, trusted));
        *///?}
    }

    static void openUri(String url) {
        //? if >=26.3 {
        /*com.mojang.blaze3d.Blaze3D.openUri(URI.create(url));
        *///?} else {
        Util.getPlatform().openUri(URI.create(url));
        //?}
    }

    static boolean hasTranslation(String key) {
        return Language.getInstance().has(key);
    }

    static String textString(FormattedText text) {
        //? if >=26.4 {
        /*return text.getString(Integer.MAX_VALUE);
        *///?} else {
        return text.getString();
        //?}
    }

    static Style styleWithFont(Style style, ResourceLocation fontId) {
        //? if >=1.21.11 {
        /*return style.withFont(new net.minecraft.network.chat.FontDescription.Resource(fontId));
        *///?} else {
        return style.withFont(fontId);
        //?}
    }

    static void setEditBoxFormatter(EditBox box, BiFunction<String, Integer, FormattedCharSequence> fn) {
        //? if >=1.21.11 {
        /*box.addFormatter(fn::apply);
        *///?} else {
        box.setFormatter(fn);
        //?}
    }

    static MultiLineEditBox multiLineEditBox(Font font, int x, int y, int w, int h,
                                             Component placeholder, Component message) {
        //? if >=1.21.11 {
        /*return MultiLineEditBox.builder()
                .setX(x)
                .setY(y)
                .setPlaceholder(placeholder)
                .build(font, w, h, message);
        *///?} else {
        return new MultiLineEditBox(font, x, y, w, h, placeholder, message);
        //?}
    }

    static double mouseX(Minecraft mc, int screenWidth) {
        //? if >=26.4 {
        /*return mc.mouseHandler.getScaledXPos(mc.getWindow());
        *///?} else {
        return mc.mouseHandler.xpos() * screenWidth / mc.getWindow().getScreenWidth();
        //?}
    }

    static double mouseY(Minecraft mc, int screenHeight) {
        //? if >=26.4 {
        /*return mc.mouseHandler.getScaledYPos(mc.getWindow());
        *///?} else {
        return mc.mouseHandler.ypos() * screenHeight / mc.getWindow().getScreenHeight();
        //?}
    }

    static boolean isCopy(int key, int modifiers) {
        return key == InputConstants.KEY_C && (modifiers & (InputConstants.MOD_CONTROL | 8)) != 0;
    }

    static boolean isCut(int key, int modifiers) {
        return key == InputConstants.KEY_X && (modifiers & (InputConstants.MOD_CONTROL | 8)) != 0;
    }

    static String dimensionId(Level level) {
        //? if >=1.21.11 {
        /*return level.dimension().identifier().toString();
        *///?} else {
        return level.dimension().location().toString();
        //?}
    }

    static String gameVersionName() {
        //? if >=1.21.11 {
        /*return SharedConstants.getCurrentVersion().name();
        *///?} else {
        return SharedConstants.getCurrentVersion().getName();
        //?}
    }

    static void setVisible(AbstractWidget widget, boolean visible) {
        //? if >=26.4 {
        /*widget.setVisible(visible);
        *///?} else {
        widget.visible = visible;
        //?}
    }

    static boolean isVisible(AbstractWidget widget) {
        //? if >=26.4 {
        /*return widget.isVisible();
        *///?} else {
        return widget.visible;
        //?}
    }

    static void setHeight(net.minecraft.client.gui.components.AbstractWidget w, int h) {
        //? if >=1.20.5 {
        w.setHeight(h);
        //?} else {
        /*((cn.satori.mahjong.client.mixin.WidgetHeightAccess) w).salasasa$setHeight(h);
        *///?}
    }

    static void addChatMessage(Minecraft mc, Component message) {
        //? if >=26.2 {
        /*mc.gui.chatListener().handleSystemMessage(message, false);
        *///?} else if >=26.1 {
        /*mc.gui.getChat().addClientSystemMessage(message);
        *///?} else {
        mc.gui.getChat().addMessage(message);
        //?}
    }
}
