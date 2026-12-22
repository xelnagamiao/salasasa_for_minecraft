package cn.satori.mahjong.client;

import static cn.salasasa.platform.PlatformText.tr;

import cn.salasasa.platform.SalasasaEnvironment;
import cn.salasasa.platform.SalasasaProtocol;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;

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
            var profileBtn = screen.button(tr("salasasa.account.profile"), x + third + gap, btnY, third,
                    () -> c.tools.openProfile(c.userId));
            profileBtn.active = c.userId > 10;
            screen.button(tr("salasasa.account.sign_out"), x + 2 * (third + gap), btnY, width - 2 * (third + gap), c::signOut);
            return;
        }
        signedInView = false;
        boolean customMode = c.customServerSelected && !c.accountEnvironmentFixed();
        var draft = fields.stream().map(EditBox::getValue).toList();
        int focused = 0;
        for (int i = 0; i < fields.size(); i++) if (fields.get(i).isFocused()) focused = i;
        var stored = register || !draft.isEmpty() ? null : c.savedAccount();

        int expectedCount = (register ? 4 : 2) + (customMode ? 1 : 0);
        boolean reuseDraft = draft.size() == expectedCount;
        int rowIdx = 1;
        int dIdx = 0;

        EditBox domainBox = null;
        if (customMode) {
            String initDomain = reuseDraft ? draft.get(dIdx++) : c.customServerDraft;
            domainBox = screen.field(tr("salasasa.account.server_domain"), rowIdx++, false, initDomain);
            domainBox.setHint(Component.translatable("salasasa.account.server_hint"));
            domainBox.setResponder(v -> c.customServerDraft = v);
        }

        EditBox email;
        EditBox user;
        EditBox password;
        EditBox confirm;
        var builtFields = new ArrayList<EditBox>();
        if (domainBox != null) builtFields.add(domainBox);
        if (register) {
            // Order: [服务器域名] - 电子邮箱 - 用户名 - 密码 - 确认密码
            email = screen.field(tr("salasasa.ui.email"), rowIdx++, false, reuseDraft ? draft.get(dIdx++) : "");
            user = screen.field(tr("salasasa.ui.username"), rowIdx++, false, reuseDraft ? draft.get(dIdx++) : "");
            password = screen.field(tr("salasasa.ui.password"), rowIdx++, true, reuseDraft ? draft.get(dIdx++) : "");
            confirm = screen.field(tr("salasasa.ui.confirm_password"), rowIdx++, true, reuseDraft ? draft.get(dIdx++) : "");
            builtFields.add(email);
            builtFields.add(user);
            builtFields.add(password);
            builtFields.add(confirm);
        } else {
            email = null;
            user = screen.field(tr("salasasa.ui.username"), rowIdx++, false, reuseDraft ? draft.get(dIdx++) : (stored == null ? "" : stored.name()));
            password = screen.field(tr("salasasa.ui.password"), rowIdx++, true, reuseDraft ? draft.get(dIdx++) : (stored == null ? "" : stored.password()));
            confirm = null;
            builtFields.add(user);
            builtFields.add(password);
        }
        fields = List.copyOf(builtFields);
        screen.setFocused(fields.get(Math.min(focused, fields.size() - 1)));

        int extraRow = customMode ? 1 : 0;
        if (register) {
            int termsY = y + 22 * (5 + extraRow);
            var font = Minecraft.getInstance().font;
            //? if >=1.20.3 {
            var check = Checkbox.builder(Component.translatable("salasasa.account.agree_terms"), font)
                    .pos(x, termsY + 1)
                    .selected(agreedTerms)
                    .onValueChange((box, value) -> agreedTerms = value)
                    .build();
            //?} else {
            /*var check = new TermsCheckbox(x, termsY + 1, Math.min(180, width - 60), 20,
                    Component.translatable("salasasa.account.agree_terms"), agreedTerms,
                    checked -> agreedTerms = checked);
            *///?}
            screen.widget(check);
            String linkText = tr("salasasa.account.view_terms");
            int linkW = font.width(linkText) + 10;
            screen.widget(new CompatButton(x + width - linkW, termsY, linkW, 18, Component.literal(linkText),
                    b -> RenderCompat.setScreen(Minecraft.getInstance(), new RegulationsScreen(screen, () -> agreedTerms = true)),
                    n -> n.get()) {
                @Override
                protected void drawButton(GuiGraphics g, int mx, int my, float dt) {
                    int col = (isHovered() || isFocused()) ? 0xffffcc70 : 0xff8ed6b8;
                    int tx = getX() + (getWidth() - font.width(linkText)) / 2;
                    int ty = getY() + (getHeight() - font.lineHeight) / 2;
                    g.drawString(font, linkText, tx, ty, col, false);
                    g.fill(tx, ty + font.lineHeight, tx + font.width(linkText), ty + font.lineHeight + 1, col);
                }
            });
        }

        final EditBox finalDomainBox = domainBox;
        submit = () -> {
            if (c.pending) return;
            if (finalDomainBox != null) {
                var parsed = SalasasaEnvironment.custom(finalDomainBox.getValue());
                if (parsed.isEmpty()) {
                    formError = tr("salasasa.account.invalid_domain");
                    return;
                }
                c.applyCustomEnvironmentForAuth(parsed.get());
            }
            String name = user.getValue().strip(), secret = password.getValue();
            if (register && email.getValue().isBlank()) { formError = tr("salasasa.ui.enter_your_email"); return; }
            if (name.isEmpty() || secret.isEmpty()) { formError = tr("salasasa.ui.enter_your_username_and_password"); return; }
            if (register && !secret.equals(confirm.getValue())) { formError = tr("salasasa.ui.passwords_do_not_match"); return; }
            if (register && !agreedTerms) { formError = tr("salasasa.account.must_agree"); return; }
            formError = "";
            c.authenticate(register ? SalasasaProtocol.register(email.getValue().strip(), name, secret, confirm.getValue())
                                    : SalasasaProtocol.login(name, secret));
        };
        if (register) {
            // Single bottom row: 返回牌桌 - 返回登录 - 注册并登录 (leaving space above for validation error below terms)
            int btnY = y + 22 * (6 + extraRow) + 10;
            int gap = 4;
            int third = (width - gap * 2) / 3;
            screen.button(c.spectator ? tr("salasasa.ui.back_to_spectator_view") : tr("salasasa.ui.table"),
                    x, btnY, third, c::closeAccountPage);
            screen.button(tr("salasasa.account.back_login"), x + third + gap, btnY, third, () -> {
                formError = "";
                c.openAccountPage(SalasasaClient.Page.LOGIN);
            });
            screen.button(tr("salasasa.ui.register_and_log_in"),
                    x + 2 * (third + gap), btnY, width - 2 * (third + gap), submit);
        } else {
            // Single bottom row: 返回牌桌 - 登录 - 注册账号
            int btnY = y + 22 * (3 + extraRow) + 10;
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

    boolean key(SalasasaScreen screen, int keyCode, int scanCode, int modifiers) {
        if (keyCode != InputConstants.KEY_RETURN && keyCode != InputConstants.KEY_NUMPADENTER) return false;
        if (screen.getFocused() == null) return false;
        int index = fields.indexOf(screen.getFocused());
        if (index < 0) return false;
        if (index + 1 < fields.size()) screen.setFocused(fields.get(index + 1));
        else submit.run();
        return true;
    }

    //? if <1.20.3 {
    /*private static final class TermsCheckbox extends Checkbox {
        private final java.util.function.Consumer<Boolean> onValue;

        TermsCheckbox(int x, int y, int width, int height, Component message, boolean selected,
                      java.util.function.Consumer<Boolean> onValue) {
            super(x, y, width, height, message, selected);
            this.onValue = onValue;
        }

        @Override
        public void onPress() {
            super.onPress();
            onValue.accept(selected());
        }
    }
    *///?}
}
