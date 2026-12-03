package cn.satori.mahjong.client;

import static cn.salasasa.platform.PlatformText.tr;

import cn.salasasa.platform.SalasasaProtocol;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

final class SeatAccountForm {
    private List<EditBox> fields = List.of();
    private Runnable submit;
    private boolean agreedTerms;
    private boolean signedInView;
    String formError = "";

    boolean isSignedInView() {
        return signedInView;
    }

    void init(SalasasaScreen screen, SalasasaClient c, int x, int y, int width) {
        boolean register = c.page == SalasasaClient.Page.REGISTER;
        if (!register && c.userId > 0) {
            // Already signed in: show account status + profile + sign-out controls (no env switch buttons)
            signedInView = true;
            fields = List.of();
            formError = "";
            submit = () -> {};
            int gap = 4;
            int third = (width - gap * 2) / 3;
            int btnY = y + 22 * 3 + 4;
            screen.button(c.spectator ? tr("salasasa.ui.back_to_spectator_view") : tr("salasasa.ui.table"),
                    x, btnY, third, c::closeAccountPage);
            var profileBtn = screen.button("个人资料", x + third + gap, btnY, third,
                    () -> c.tools.openProfile(c.userId));
            profileBtn.active = c.userId > 10;
            screen.button("退出登录", x + 2 * (third + gap), btnY, width - 2 * (third + gap), c::signOut);
            return;
        }
        signedInView = false;
        var draft = fields.stream().map(EditBox::getValue).toList();
        int focused = 0;
        for (int i = 0; i < fields.size(); i++) if (fields.get(i).isFocused()) focused = i;
        var stored = register || !draft.isEmpty() ? null : c.savedAccount();

        EditBox email;
        EditBox user;
        EditBox password;
        EditBox confirm;
        if (register) {
            // Order: 电子邮箱 - 用户名 - 密码 - 确认密码
            email = screen.field(tr("salasasa.ui.email"), 1, false, draft.size() == 4 ? draft.get(0) : "");
            user = screen.field(tr("salasasa.ui.username"), 2, false, draft.size() == 4 ? draft.get(1) : "");
            password = screen.field(tr("salasasa.ui.password"), 3, true, draft.size() == 4 ? draft.get(2) : "");
            confirm = screen.field(tr("salasasa.ui.confirm_password"), 4, true, draft.size() == 4 ? draft.get(3) : "");
            fields = List.of(email, user, password, confirm);
        } else {
            email = null;
            user = screen.field(tr("salasasa.ui.username"), 1, false, draft.size() == 2 ? draft.get(0) : (stored == null ? "" : stored.name()));
            password = screen.field(tr("salasasa.ui.password"), 2, true, draft.size() == 2 ? draft.get(1) : (stored == null ? "" : stored.password()));
            confirm = null;
            fields = List.of(user, password);
        }
        screen.setFocused(fields.get(Math.min(focused, fields.size() - 1)));

        if (register) {
            int termsY = y + 22 * 5;
            var font = Minecraft.getInstance().font;
            var check = Checkbox.builder(Component.literal("我同意萨拉飒飒用户规约"), font)
                    .pos(x, termsY + 1)
                    .selected(agreedTerms)
                    .onValueChange((box, value) -> agreedTerms = value)
                    .build();
            screen.widget(check);
            String linkText = "查看用户规约";
            int linkW = font.width(linkText) + 10;
            screen.widget(new Button(x + width - linkW, termsY, linkW, 18, Component.literal(linkText),
                    b -> Minecraft.getInstance().setScreen(new RegulationsScreen(screen, () -> agreedTerms = true)),
                    n -> n.get()) {
                @Override
                protected void renderContents(GuiGraphics g, int mx, int my, float dt) {
                    int col = isHoveredOrFocused() ? 0xffffcc70 : 0xff8ed6b8;
                    int tx = getX() + (getWidth() - font.width(linkText)) / 2;
                    int ty = getY() + (getHeight() - font.lineHeight) / 2;
                    g.drawString(font, linkText, tx, ty, col, false);
                    g.fill(tx, ty + font.lineHeight, tx + font.width(linkText), ty + font.lineHeight + 1, col);
                }
            });
        }

        submit = () -> {
            if (c.pending) return;
            String name = user.getValue().strip(), secret = password.getValue();
            if (register && email.getValue().isBlank()) { formError = tr("salasasa.ui.enter_your_email"); return; }
            if (name.isEmpty() || secret.isEmpty()) { formError = tr("salasasa.ui.enter_your_username_and_password"); return; }
            if (register && !secret.equals(confirm.getValue())) { formError = tr("salasasa.ui.passwords_do_not_match"); return; }
            if (register && !agreedTerms) { formError = "请先阅读并同意《萨拉飒飒平台账户规约》"; return; }
            formError = "";
            c.authenticate(register ? SalasasaProtocol.register(email.getValue().strip(), name, secret, confirm.getValue())
                                    : SalasasaProtocol.login(name, secret));
        };
        if (register) {
            // Single bottom row: 返回牌桌 - 返回登录 - 注册并登录 (leaving space above for validation error below terms)
            int btnY = y + 22 * 6 + 10;
            int gap = 4;
            int third = (width - gap * 2) / 3;
            screen.button(c.spectator ? tr("salasasa.ui.back_to_spectator_view") : tr("salasasa.ui.table"),
                    x, btnY, third, c::closeAccountPage);
            screen.button("返回登录", x + third + gap, btnY, third, () -> {
                formError = "";
                c.openAccountPage(SalasasaClient.Page.LOGIN);
            });
            screen.button(tr("salasasa.ui.register_and_log_in"),
                    x + 2 * (third + gap), btnY, width - 2 * (third + gap), submit);
        } else {
            // Single bottom row: 返回牌桌 - 登录 - 注册账号
            int btnY = y + 22 * 3 + 10;
            int gap = 4;
            int third = (width - gap * 2) / 3;
            screen.button(c.spectator ? tr("salasasa.ui.back_to_spectator_view") : tr("salasasa.ui.table"),
                    x, btnY, third, c::closeAccountPage);
            screen.button(tr("salasasa.ui.sign_in"), x + third + gap, btnY, third, submit);
            screen.button(tr("salasasa.ui.register"), x + 2 * (third + gap), btnY, width - 2 * (third + gap), () -> {
                formError = "";
                c.openAccountPage(SalasasaClient.Page.REGISTER);
            });
        }
    }

    boolean key(SalasasaScreen screen, KeyEvent event) {
        if (event.key() != GLFW.GLFW_KEY_ENTER && event.key() != GLFW.GLFW_KEY_KP_ENTER) return false;
        if (screen.getFocused() == null) return false;
        int index = fields.indexOf(screen.getFocused());
        if (index < 0) return false;
        if (index + 1 < fields.size()) screen.setFocused(fields.get(index + 1));
        else submit.run();
        return true;
    }
}
