//? if >=1.20.5 {
package cn.satori.mahjong.client;

import cn.salasasa.gate.JoinAccount;
import cn.satori.mahjong.client.GateWeb.Route;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import net.minecraft.network.chat.Component;

final class GateScreen extends CompatScreen {
    private enum Dialog { REGISTER, LINK, CHANGE }
    private static final String SIGNUP = "https://salasasa.cn/register";
    private static final String ACCOUNT = "https://mc.salasasa.cn/#account";
    private static final String RESET = "https://salasasa.cn/forgot-password";
    final ClientConfigurationPacketListenerImpl owner;
    final Screen parent;
    private final String player;
    private final UUID uuid;
    private final GateWeb.Transport web;
    private final Runnable recheck, cancel;
    private final List<EditBox> inputs = new ArrayList<>();
    private final List<Component> labels = new ArrayList<>();
    private Dialog dialog;
    private Runnable confirmation;
    private List<net.minecraft.util.FormattedCharSequence> lines = List.of();
    private JoinAccount candidate;
    private int dialogTop, dialogBottom;
    private String code = "", user = "", destination = ACCOUNT;
    private Component notice;
    private boolean checking, closed;
    private int left, top, span;
    private long checkedAt;
    private Button submit, alternate, website, quit;
    private Runnable afterRefresh;
    private CompletableFuture<GateWeb.Reply> pending;

    GateScreen(ClientConfigurationPacketListenerImpl owner, Screen parent, String player, UUID uuid,
               GateWeb.Transport web, Runnable recheck, Runnable cancel) {
        super(Component.literal("Salasasa for Minecraft"));
        this.owner = owner;
        this.parent = parent;
        this.player = player;
        this.uuid = uuid;
        this.web = web;
        this.recheck = recheck;
        this.cancel = cancel;
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("salasasa.gate." + key, args);
    }

    void prompt(String state, String bindingCode) {
        if (closed) return;
        dismiss();
        cancelRequest();
        checking = false;
        Runnable resume = afterRefresh;
        afterRefresh = null;
        code = bindingCode;
        destination = ACCOUNT;
        notice = switch (state) {
            case "BIND" -> null;
            case "NOT_REGISTERED" -> tr("unregistered");
            case "BANNED" -> tr("banned");
            case "PLATFORM_RESTRICTED" -> tr("restricted");
            case "QQ_REQUIRED" -> tr("missing_qq");
            case "REVOKED" -> tr("revoked");
            default -> tr("network");
        };
        if (submit != null) syncControls();
        if (resume != null && "BIND".equals(state)) resume.run();
    }

    private void dismiss() {
        if (dialog == null) return;
        confirmation = null;
        candidate = null;
        dialog = null;
        rebuildWidgets();
        setFocused(inputs.get(1));
    }

    private void openDialog(Dialog next, JoinAccount profile, Runnable action) {
        if (busy() || closed || dialog != null) return;
        inputs.get(1).setValue("");
        dialog = next;
        candidate = profile;
        confirmation = action;
        rebuildWidgets();
    }

    private void confirm() {
        if (closed || busy() || dialog == null) return;
        var action = confirmation;
        dismiss();
        action.run();
    }

    @Override public void tick() {
        // Keep the configuration connection alive while the browser is open.
        parent.tick();
        if (checking && Util.getMillis() - checkedAt > 20000 && !closed) {
            checking = false;
            afterRefresh = null;
            fail(tr("timeout"));
        }
    }

    private void cancelRequest() {
        var request = pending;
        pending = null;
        if (request != null) request.cancel(true);
    }

    @Override public void removed() {
        closed = true;
        confirmation = null;
        candidate = null;
        afterRefresh = null;
        cancelRequest();
        inputs.forEach(field -> field.setValue(""));
        user = code = "";
    }

    @Override public void onClose() {
        if (dialog != null) dismiss();
        else if (!closed) cancel.run();
    }

    private boolean busy() { return pending != null || checking; }

    private void syncControls() {
        if (dialog != null) return;
        inputs.forEach(i -> i.setEditable(!busy()));
        submit.active = alternate.active = !busy();
        boolean showWebsite = !busy() && notice != null;
        GuiCompat.setVisible(website, showWebsite);
        website.active = showWebsite;
        submit.setWidth(showWebsite ? span / 2 - 2 : span);
    }

    private void fail(Component reason) {
        notice = reason;
        syncControls();
    }

    private void checkServer() {
        checking = true;
        checkedAt = Util.getMillis();
        syncControls();
        try {
            recheck.run();
        } catch (RuntimeException lost) {
            checking = false;
            afterRefresh = null;
            fail(tr("network"));
        }
    }

    private void send(Route route, String token, JsonObject body) {
        if (busy() || closed) return;
        try {
            var request = web.send(route, token, body);
            pending = request;
            syncControls();
            request.whenComplete((reply, failure) -> minecraft.execute(() -> {
                if (closed || pending != request || RenderCompat.getScreen(minecraft) != this) return;
                pending = null;
                if (failure != null) {
                    fail(tr("network"));
                    return;
                }
                try {
                    accept(route, token, reply);
                } catch (RuntimeException malformed) {
                    fail(tr("invalid_reply"));
                }
            }));
        } catch (RuntimeException unavailable) {
            pending = null;
            fail(tr("network"));
        }
    }

    private void accept(Route route, String token, GateWeb.Reply reply) {
        var result = reply.json();
        if (reply.status() / 100 != 2 || !result.has("success") || !result.get("success").getAsBoolean()) {
            if (reply.status() == 401 && route == Route.LOGIN) {
                destination = RESET;
                fail(tr("credentials"));
            } else if (reply.status() == 401) {
                fail(tr("expired"));
            } else if (reply.status() == 429) {
                fail(tr("rate"));
            } else if (reply.status() == 409 && route == Route.CONFIRM) {
                code = "";
                fail(result.has("message") ? Component.literal(result.get("message").getAsString()) : tr("expired"));
            } else if (reply.status() >= 500) {
                fail(tr("network"));
            } else {
                String reason = result.has("message") ? result.get("message").getAsString().strip() : "";
                fail(reason.isEmpty() ? tr("invalid_reply") : Component.literal(reason));
            }
            return;
        }
        var data = result.getAsJsonObject("data");
        if (route == Route.LOGIN) {
            String bearer = data.get("token").getAsString();
            if (bearer.isBlank()) throw new IllegalArgumentException();
            send(Route.PROFILE, bearer, new JsonObject());
            return;
        }
        JoinAccount profile = JoinAccount.from(data);
        switch (profile.step(uuid)) {
            case QQ -> fail(tr("missing_qq"));
            case REGISTRATION -> fail(tr("unregistered"));
            case BANNED -> fail(tr("banned"));
            case RESTRICTED -> fail(tr("restricted"));
            case LIMIT -> fail(tr("limit"));
            case RECHECK -> checkServer();
            case CONFIRM, CHANGE -> {
                if (route != Route.PROFILE) {
                    fail(tr("invalid_reply"));
                } else if (code.isEmpty()) {
                    // A previous attempt expired or the first eligibility check failed.
                    // Resume this explicit login only once and only on a fresh BIND.
                    afterRefresh = () -> send(Route.PROFILE, token, new JsonObject());
                    checkServer();
                } else {
                    var body = new JsonObject();
                    body.addProperty("code", code);
                    body.addProperty("expected_uuid", uuid.toString());
                    body.addProperty("previous_uuid", profile.linked() == null ? null : profile.linked().toString());
                    openDialog(profile.linked() == null ? Dialog.LINK : Dialog.CHANGE, profile,
                            () -> send(Route.CONFIRM, token, body));
                }
            }
        }
    }

    private void login() {
        if (busy() || closed) return;
        destination = ACCOUNT;
        user = cn.satori.mahjong.Java17Compat.first(inputs).getValue().trim();
        String password = inputs.get(1).getValue();
        if (user.isEmpty() || password.isEmpty()) {
            fail(tr("empty"));
            setFocused(inputs.get(user.isEmpty() ? 0 : 1));
            return;
        }
        notice = null;
        var body = new JsonObject();
        body.addProperty("username", user);
        body.addProperty("password", password);
        body.addProperty("keep_logged_in", false);
        for (int i = 1; i < inputs.size(); i++) inputs.get(i).setValue("");
        setFocused(inputs.get(1));
        send(Route.LOGIN, "", body);
    }

    private void field(String label, String value, int length, boolean secret) {
        var title = tr(label);
        int y = top + 42 + inputs.size() * 35;
        var field = secret ? new SecretEditBox(font, left, y, span, title)
                : new EditBox(font, left, y, span, 20, title);
        field.setMaxLength(length);
        field.setValue(value);
        labels.add(title);
        inputs.add(addRenderableWidget(field));
    }

    private Button button(String key, int x, int y, int w, Runnable task) {
        return addRenderableWidget(Button.builder(tr(key), ignored -> task.run()).bounds(x, y, w, 20).build());
    }

    @Override protected void init() {
        var values = inputs.stream().map(EditBox::getValue).toList();
        inputs.clear();
        labels.clear();
        span = Math.min(240, (width - 36) / 2 * 2);
        left = (width - span) / 2;
        top = (height - 173) / 2;
        field("username", user, 255, false);
        field("password", "", 128, true);
        for (int i = 0; i < values.size(); i++) inputs.get(i).setValue(values.get(i));
        int y = top + 129;
        int half = span / 2 - 2;
        submit = button("login", left, y, span, this::login);
        website = button("open", left + half + 4, y, half, () -> GuiCompat.openUri(destination));
        alternate = button("register", left, y + 24, half,
                () -> openDialog(Dialog.REGISTER, null, () -> GuiCompat.openUri(SIGNUP)));
        quit = button("quit", left + half + 4, y + 24, half, this::onClose);
        if (dialog == null) {
            syncControls();
            setInitialFocus(cn.satori.mahjong.Java17Compat.first(inputs));
            return;
        }

        // Only the two modal controls participate in input, including tab traversal.
        for (var input : inputs) {
            input.active = false;
            input.setEditable(false);
            removeWidget(input);
        }
        for (var b : List.of(submit, website, alternate, quit)) {
            b.active = false;
            removeWidget(b);
        }
        Component prompt = switch (dialog) {
            case REGISTER -> tr("signup_prompt");
            case LINK -> tr("link_prompt", player);
            case CHANGE -> tr("change_prompt", candidate.name(), player, candidate.remaining());
        };
        lines = font.split(prompt, span - 18);
        dialogTop = (height - (lines.size()*13 + 59)) / 2;
        dialogBottom = dialogTop + lines.size()*13 + 59;
        String label = switch (dialog) {
            case REGISTER -> "signup_go";
            case LINK -> "link";
            case CHANGE -> "change";
        };
        button(label, left + 8, dialogBottom - 28, half - 8, this::confirm);
        var back = button("cancel", left + half + 4, dialogBottom - 28, half - 8, this::dismiss);
        setInitialFocus(back);
    }

    @Override public boolean keyPressed(int key, int scan, int mods) {
        if (key == 256) { onClose(); return true; }
        if (dialog != null) return super.keyPressed(key, scan, mods);
        if (key == 257 || key == 335) {
            if (getFocused() instanceof Button) return super.keyPressed(key, scan, mods);
            if (busy()) return true;
            int i = inputs.indexOf(getFocused());
            if (i >= 0 && i+1 < inputs.size()) setFocused(inputs.get(i+1));
            else login();
            return true;
        }
        if (getFocused() instanceof SecretEditBox && (GuiCompat.isCopy(key, mods) || GuiCompat.isCut(key, mods))) return true;
        return super.keyPressed(key, scan, mods);
    }

    @Override public void renderBackground(GuiGraphics g, int mx, int my, float delta) {
        super.renderBackground(g, mx, my, delta);
        if (dialog != null) {
            GuiCompat.pushPose(g);
            GuiCompat.translateZ(g, -50);
        }
        g.fill(left - 12, top - 10, left + span + 12, top + 183, 0xCA101014);
        g.drawCenteredString(font, tr("title_login"), width/2, top, 0xFFFFFFFF);
        g.drawCenteredString(font, "mc.salasasa.cn  ·  " + player, width/2, top + 14, 0xFFFFBD77);
        for (int i = 0; i < inputs.size(); i++)
            g.drawString(font, labels.get(i), left, inputs.get(i).getY()-10, 0xFFFFFFFF);
        if (dialog != null) {
            for (var field : inputs) GuiCompat.renderWidget(field, g, -1, -1, delta);
            for (var b : List.of(submit, alternate, quit)) GuiCompat.renderWidget(b, g, -1, -1, delta);
            // Font and widget batches must finish before the dimmer and dialog.
            //? if <1.21.6 {
            g.flush();
            //?}
            GuiCompat.popPose(g);
            g.fill(0, 0, width, height, 0xAC000000);
            g.fill(left-1, dialogTop-1, left+span+1, dialogBottom+1, 0xFF777777);
            g.fill(left, dialogTop, left+span, dialogBottom, 0xFF18181B);
            //? if <1.21.6 {
            g.flush();
            //?}
            String title = switch (dialog) {
                case REGISTER -> "register";
                case LINK -> "link_title";
                case CHANGE -> "change_title";
            };
            g.drawCenteredString(font, tr(title), width/2, dialogTop+9, 0xFFFFBD77);
            for (int i=0;i<lines.size();i++)
                g.drawCenteredString(font, lines.get(i), width/2, dialogTop + 25 + i*13, 0xFFFFFFFF);
            return;
        }
        if (!busy() && notice == null) return;
        var lines = font.split(busy() ? tr(checking ? "joining" : "busy") : notice, span);
        int count = Math.min(2, lines.size());
        int start = top + 109 - (count - 1) * 5;
        int color = busy() ? 0xFFFFCC88 : 0xFFFF8989;
        for (int i = 0; i < count; i++)
            g.drawCenteredString(font, lines.get(i), width/2, start + i*11, color);
    }
}
//?}
