package cn.satori.mahjong.client;

import cn.salasasa.platform.PlatformText;

import static cn.salasasa.platform.PlatformText.tr;

import static cn.satori.mahjong.client.SalasasaClient.*;
import static cn.satori.mahjong.client.SalasasaClient.Page.*;

import cn.salasasa.platform.*;
import cn.satori.mahjong.TablePackets;

import com.google.gson.*;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;

import java.util.*;

import static com.mojang.blaze3d.platform.InputConstants.KEY_RETURN;
import static com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE;
import static com.mojang.blaze3d.platform.InputConstants.KEY_NUMPADENTER;
import static com.mojang.blaze3d.platform.InputConstants.KEY_LSHIFT;
import static com.mojang.blaze3d.platform.InputConstants.KEY_TAB;

final class SalasasaScreen extends CompatScreen {
    //? if >=1.20.2 {
    static final WidgetSprites BUTTON_SPRITES = new WidgetSprites(
            ResourceLocation.withDefaultNamespace("widget/button"),
            ResourceLocation.withDefaultNamespace("widget/button_disabled"),
            ResourceLocation.withDefaultNamespace("widget/button_highlighted"));
    //?}
    private static final List<String> KEYS =
            List.of("beginner", "intermediate", "advanced", "mcrpl", "majsoul", "tenhou", "sichuan", "sichuan_exchange");
    private static final List<String> NAMES =
            List.of("国标初级", "国标中级", "国标高级", "国标 · MCRPL", "立直 · 雀魂规", "立直 · 天凤规", "四川 · 标准", "四川 · 换三张血战");
    private static final int SEAT_TITLE_GAP = 3;
    private static final int NOTICE_BUTTON_HEIGHT = 20;
    private static final int NOTICE_BOTTOM_PADDING = 8;
    private static final int NOTICE_LINE_HEIGHT = 12;
    private static final int NOTICE_PARAGRAPH_GAP = 8;
    final SalasasaClient c;
    private int x, y, w;
    private final RoomRulePicker rulePicker = new RoomRulePicker();
    private final RoomRuleGrid ruleGrid = new RoomRuleGrid();
    final RoomChoiceMenu choices = new RoomChoiceMenu();
    private final WaitingRoomPanel waitingRoom = new WaitingRoomPanel();
    private final SeatLobbyPanel seatLobby = new SeatLobbyPanel();
    private final SeatAccountForm accountForm = new SeatAccountForm();
    private int panelBottom;
    private int panelTop, panelInset, titleY, seatButtonHeight;
    private final List<String> labels = new ArrayList<>();
    private final List<Button> seatMenuButtons = new ArrayList<>();
    private final LobbyRoomBrowser roomBrowser = new LobbyRoomBrowser();
    private final StickerPicker stickerPicker = new StickerPicker();
    private EditBox roomName, createPassword;
    private String draftName, draftPassword = "";
    private String ruleError = "";
    private boolean settingsOpen;
    private int settingsTab;
    private boolean voteOpen;
    private boolean riichiAdvancedOpen;
    private boolean leaveConfirmOpen;
    private Button remoteLobbyNotice;
    private List<FormattedCharSequence> remoteLobbyNoticeLines = List.of();
    private List<FormattedCharSequence> remoteLobbyDurationLines = List.of();
    private int remoteLobbyNoticeWidth, remoteLobbyNoticeTop;
    private final List<Button> updateNoticeButtons = new ArrayList<>(2);
    private List<FormattedCharSequence> updateNoticeLines = List.of();
    private int updateNoticeLeft, updateNoticeTop, updateNoticeWidth, updateNoticeHeight;
    private String updateNoticeTitle = "", updateNoticeBadge = "";
    private String abandonConfirmation = "";
    private String rejoinTitle = "";
    private List<FormattedCharSequence> rejoinLines = List.of();
    private final List<Button> rejoinButtons = new ArrayList<>(2);
    private int rejoinLeft, rejoinTop, rejoinWidth, rejoinHeight;
    private long lastEmptyClickAt;

    boolean isRiichiAdvancedOpen() { return riichiAdvancedOpen; }
    void toggleRiichiAdvanced() { riichiAdvancedOpen = !riichiAdvancedOpen; }
    void openLeaveConfirm() {
        c.board.cancelHandDrag(true);
        c.board.clearHover();
        lastEmptyClickAt = 0;
        leaveConfirmOpen = true;
    }

    void closeLeaveConfirm() {
        leaveConfirmOpen = false;
        rebuildWidgets();
    }

    private void prepareLeaveConfirm() {
        int mw = leaveDialogWidth();
        int mh = leaveDialogHeight();
        int mx = (width - mw) / 2;
        int my = (height - mh) / 2;
        int bw = (mw - 28) / 2;
        button(tr("salasasa.leave.yes"), mx + 10, my + mh - 27, bw, () -> {
            leaveConfirmOpen = false;
            leave();
        });
        button(tr("salasasa.leave.no"), mx + 18 + bw, my + mh - 27, mw - 28 - bw, this::closeLeaveConfirm);
    }

    private void renderLeaveConfirm(GuiGraphics g, int mx, int my, float tick) {
        GuiCompat.pushPose(g);
        GuiCompat.translateZ(g, 400);
        g.fill(0, 0, width, height, 0x77000000);
        int mw = leaveDialogWidth();
        int mh = leaveDialogHeight();
        int modalX = (width - mw) / 2;
        int modalY = (height - mh) / 2;
        g.fill(modalX - 1, modalY - 1, modalX + mw + 1, modalY + mh + 1, 0xff5a7a8c);
        g.fill(modalX, modalY, modalX + mw, modalY + mh, 0xff172530);
        g.fill(modalX, modalY, modalX + mw, modalY + 2, 0xffffa63a);
        g.drawCenteredString(font, Component.translatable("salasasa.leave.title"),
                modalX + mw / 2, modalY + 17, 0xfff3eee4);
        if (c.online) {
            int lineY = modalY + 34;
            for (var line : font.split(leaveWarning(), mw - 24)) {
                g.drawCenteredString(font, line, modalX + mw / 2, lineY, 0xffdfcda8);
                lineY += 11;
            }
        }
        super.render(g, mx, my, tick);
        GuiCompat.popPose(g);
    }

    boolean remoteLobbyNoticeOpen() { return !updateNoticeOpen() && c.page == ROOMS && remoteLobbyNotice != null; }

    private void dismissRemoteLobbyNotice() {
        c.acknowledgeRemoteLobbyNotice();
        rebuildWidgets();
    }

    private void prepareRemoteLobbyNotice() {
        remoteLobbyNotice = null;
        if (updateNoticeOpen() || rejoinDialogOpen() || !c.needsRemoteLobbyNotice()) return;
        remoteLobbyNoticeWidth = Math.min(304, width - 24);
        remoteLobbyNoticeLines = font.split(Component.translatable("salasasa.remote_lobby.welcome_text"),
                remoteLobbyNoticeWidth - 32);
        remoteLobbyDurationLines = font.split(Component.translatable("salasasa.remote_lobby.duration_text"),
                remoteLobbyNoticeWidth - 32);
        int noticeHeight = 72 + NOTICE_PARAGRAPH_GAP
                + (remoteLobbyNoticeLines.size() + remoteLobbyDurationLines.size()) * NOTICE_LINE_HEIGHT;
        remoteLobbyNoticeTop = (height - noticeHeight) / 2;
        int buttonY = remoteLobbyNoticeTop + noticeHeight - NOTICE_BOTTOM_PADDING - NOTICE_BUTTON_HEIGHT;
        remoteLobbyNotice = addWidget(Button.builder(Component.translatable("gui.ok"), b -> dismissRemoteLobbyNotice())
                .bounds((width - 88) / 2, buttonY, 88, NOTICE_BUTTON_HEIGHT)
                .build());
        setInitialFocus(remoteLobbyNotice);
    }

    private void renderRemoteLobbyNotice(GuiGraphics g, int mx, int my, float t) {
        int left = (width - remoteLobbyNoticeWidth) / 2;
        int right = left + remoteLobbyNoticeWidth;
        int top = remoteLobbyNoticeTop, bottom = remoteLobbyNotice.getY() + NOTICE_BUTTON_HEIGHT + NOTICE_BOTTOM_PADDING;
        g.fill(left - 2, top - 2, right + 2, bottom + 2, 0xff101010);
        g.fill(left - 1, top - 1, right + 1, bottom + 1, 0xff646464);
        g.fill(left, top, right, bottom, 0xff242424);
        g.drawCenteredString(font, Component.translatable("salasasa.remote_lobby.welcome_title"),
                width / 2, top + 13, 0xffffffff);
        int durationY = drawNoticeLines(g, remoteLobbyNoticeLines, left + 16, top + 33) + NOTICE_PARAGRAPH_GAP;
        drawNoticeLines(g, remoteLobbyDurationLines, left + 16, durationY);
        GuiCompat.renderWidget(remoteLobbyNotice, g, mx, my, t);
    }

    private int drawNoticeLines(GuiGraphics g, List<FormattedCharSequence> lines, int x, int y) {
        for (var line : lines) {
            g.drawString(font, line, x, y, 0xffdddddd, true);
            y += NOTICE_LINE_HEIGHT;
        }
        return y;
    }

    boolean updateNoticeOpen() { return !updateNoticeButtons.isEmpty() && c.hasVisibleUpdateNotice(); }

    private void prepareUpdateNotice() {
        updateNoticeButtons.clear();
        updateNoticeLines = List.of();
        updateNoticeTitle = updateNoticeBadge = "";
        if (!c.hasVisibleUpdateNotice()) return;
        var notice = c.updateNotice;
        updateNoticeWidth = Math.min(330, Math.max(220, width - 24));
        updateNoticeTitle = notice.title();
        updateNoticeBadge = notice.requiredVersion() > 0
                ? tr("salasasa.update.version_pair", SalasasaProtocol.MC_VERSION, notice.requiredVersion())
                : "";
        var wrapped = new ArrayList<FormattedCharSequence>();
        int bodyWrap = updateNoticeWidth - 36;
        for (String paragraph : notice.content().split("\\r?\\n", -1)) {
            if (paragraph.isBlank()) {
                wrapped.add(FormattedCharSequence.EMPTY);
                continue;
            }
            wrapped.addAll(font.split(Component.literal(paragraph), bodyWrap));
        }
        int chromeHeight = updateNoticeBadge.isEmpty() ? 78 : 100;
        int maxLines = Math.max(2, (height - 32 - chromeHeight) / NOTICE_LINE_HEIGHT);
        if (wrapped.size() > maxLines) wrapped = new ArrayList<>(wrapped.subList(0, maxLines));
        updateNoticeLines = wrapped;
        updateNoticeHeight = chromeHeight + Math.max(2, updateNoticeLines.size()) * NOTICE_LINE_HEIGHT;
        updateNoticeLeft = (width - updateNoticeWidth) / 2;
        updateNoticeTop = (height - updateNoticeHeight) / 2;
        int gap = 10;
        int bw = (updateNoticeWidth - 32 - gap) / 2;
        int by = updateNoticeTop + updateNoticeHeight - 10 - NOTICE_BUTTON_HEIGHT;
        String secondary = tr(notice.forced() ? "salasasa.update.back" : "salasasa.update.later");
        var downloadBtn = addWidget(Button.builder(Component.translatable("salasasa.update.download"),
                b -> GuiCompat.confirmLinkNow(this, notice.downloadUrl()))
                .bounds(updateNoticeLeft + 16, by, bw, NOTICE_BUTTON_HEIGHT).build());
        var dismissBtn = addWidget(Button.builder(Component.literal(secondary), b -> c.dismissUpdateNotice())
                .bounds(updateNoticeLeft + 16 + bw + gap, by, updateNoticeWidth - 32 - gap - bw, NOTICE_BUTTON_HEIGHT)
                .build());
        updateNoticeButtons.add(downloadBtn);
        updateNoticeButtons.add(dismissBtn);
        setInitialFocus(downloadBtn);
    }

    private void renderUpdateNotice(GuiGraphics g, int mx, int my, float t) {
        GuiCompat.pushPose(g);
        GuiCompat.translateZ(g, 420);
        g.fill(0, 0, width, height, 0x91000000);
        int l = updateNoticeLeft, top = updateNoticeTop, r = l + updateNoticeWidth, b = top + updateNoticeHeight;
        g.fill(l - 2, top - 2, r + 2, b + 2, 0xff101010);
        g.fill(l - 1, top - 1, r + 1, b + 1, 0xff5a7a8c);
        g.fill(l, top, r, b, 0xff172530);
        g.fill(l, top, r, top + 2, 0xffffa63a);
        g.drawCenteredString(font, updateNoticeTitle, width / 2, top + 14, 0xfff3eee4);
        int cursorY = top + 30;
        if (!updateNoticeBadge.isEmpty()) {
            int badgeW = Math.min(updateNoticeWidth - 28, font.width(updateNoticeBadge) + 18);
            int bl = (width - badgeW) / 2;
            g.fill(bl, cursorY, bl + badgeW, cursorY + 14, 0xff233542);
            g.renderOutline(bl, cursorY, badgeW, 14, 0xff4a6676);
            g.drawCenteredString(font, updateNoticeBadge, width / 2, cursorY + 3, 0xffe2bd73);
            cursorY += 20;
        }
        g.fill(l + 15, cursorY, r - 15, cursorY + 1, 0xff405864);
        cursorY += 9;
        for (var line : updateNoticeLines) {
            if (line != FormattedCharSequence.EMPTY)
                g.drawString(font, line, l + 18, cursorY, 0xffdfcda8, true);
            cursorY += NOTICE_LINE_HEIGHT;
        }
        int div2Y = b - 39;
        g.fill(l + 15, div2Y, r - 15, div2Y + 1, 0xff304552);
        for (int i = 0; i < updateNoticeButtons.size(); i++) {
            var btn = updateNoticeButtons.get(i);
            GuiCompat.renderWidget(btn, g, mx, my, t);
            if (i == 0) g.renderOutline(btn.getX(), btn.getY(), btn.getWidth(), btn.getHeight(), 0xffffc66e);
        }
        GuiCompat.popPose(g);
    }

    private boolean rejoinDialogOpen() { return !rejoinTitle.isEmpty(); }

    private void prepareRejoinDialog() {
        rejoinButtons.clear();
        rejoinTitle = "";
        String offer = c.returnOfferId();
        if (!abandonConfirmation.equals(offer)) abandonConfirmation = "";
        boolean restoring = c.reconnectingGame() || c.returnInProgress();
        boolean shouldOffer = !offer.isEmpty() && (c.page == SEAT || c.page == ROOMS || c.page == ROOM);
        if (!restoring && !shouldOffer) return;

        boolean confirming = !abandonConfirmation.isEmpty() && !restoring;
        rejoinWidth = Math.min(width - 24, 276);
        rejoinLeft = (width - rejoinWidth) / 2;
        rejoinTitle = tr(restoring
                ? (c.reconnectFailed() ? "salasasa.rejoin.connection_failed" : "salasasa.rejoin.connecting")
                : (confirming ? "salasasa.rejoin.abandon_title" : "salasasa.rejoin.title"));
        rejoinLines = restoring ? List.of() : font.split(Component.translatable(confirming
                ? "salasasa.rejoin.abandon_prompt" : "salasasa.rejoin.prompt"), rejoinWidth - 32);
        rejoinHeight = restoring ? (c.reconnectFailed() ? 76 : 48) : 66 + rejoinLines.size() * NOTICE_LINE_HEIGHT;
        rejoinTop = (height - rejoinHeight) / 2;
        if (restoring) {
            if (c.reconnectFailed()) rejoinButton("salasasa.rejoin.retry", (width - 110) / 2,
                    height / 2 + 12, 110, c::retryRejoin);
            return;
        }

        int buttonY = rejoinTop + rejoinHeight - 31;
        int left = rejoinLeft + 12;
        int buttonWidth = (rejoinWidth - 32) / 2;
        if (confirming) {
            rejoinButton("salasasa.rejoin.abandon_cancel", left, buttonY, buttonWidth, this::cancelAbandon);
            rejoinButton("salasasa.rejoin.abandon_confirm", left + buttonWidth + 8, buttonY, buttonWidth,
                    () -> c.abandonOfferedMatch(offer));
        } else {
            rejoinButton("salasasa.rejoin.abandon", left, buttonY, buttonWidth, () -> {
                abandonConfirmation = offer;
                rebuildWidgets();
            });
            rejoinButton("salasasa.rejoin.resume", left + buttonWidth + 8, buttonY, buttonWidth, c::returnToMatch);
            setInitialFocus(cn.satori.mahjong.Java17Compat.last(rejoinButtons));
        }
    }

    private void rejoinButton(String label, int x, int y, int span, Runnable action) {
        var button = addWidget(Button.builder(Component.translatable(label), ignored -> action.run())
                .bounds(x, y, span, NOTICE_BUTTON_HEIGHT).build());
        if (rejoinButtons.isEmpty()) setInitialFocus(button);
        rejoinButtons.add(button);
    }

    private void cancelAbandon() {
        abandonConfirmation = "";
        rebuildWidgets();
    }

    private void renderRejoinDialog(GuiGraphics g, int mx, int my, float tick) {
        int right = rejoinLeft + rejoinWidth;
        int bottom = rejoinTop + rejoinHeight;
        GuiCompat.pushPose(g);
        GuiCompat.translateZ(g, 400);
        g.fill(0, 0, width, height, 0x66000000);
        g.fill(rejoinLeft - 2, rejoinTop - 2, right + 2, bottom + 2, 0xff101010);
        g.fill(rejoinLeft - 1, rejoinTop - 1, right + 1, bottom + 1, 0xff646464);
        g.fill(rejoinLeft, rejoinTop, right, bottom, 0xff242424);
        int titleY = rejoinLines.isEmpty() ? (height - font.lineHeight) / 2 : rejoinTop + 13;
        g.drawCenteredString(font, rejoinTitle, width / 2, titleY, 0xffffffff);
        int lineY = rejoinTop + 31;
        for (var line : rejoinLines) {
            g.drawCenteredString(font, line, width / 2, lineY, 0xffdddddd);
            lineY += NOTICE_LINE_HEIGHT;
        }
        for (var button : rejoinButtons) GuiCompat.renderWidget(button, g, mx, my, tick);
        GuiCompat.popPose(g);
    }

    private int leaveDialogWidth() { return Math.min(width - 24, c.online ? 276 : 196); }

    private int leaveDialogHeight() {
        return c.online ? 78 + font.split(leaveWarning(), leaveDialogWidth() - 24).size() * 11 : 72;
    }

    private Component leaveWarning() { return Component.translatable("salasasa.leave.online_warning"); }
    void openSettings() { settingsOpen = true; voteOpen = false; }
    void openVotePopup() { voteOpen = true; settingsOpen = false; }

    SalasasaScreen(SalasasaClient state) {
        super(Component.literal("salasasa").withStyle(st -> st.withColor(0xffa500))
                .append(Component.literal(" for minecraft").withStyle(st -> st.withColor(0xe4ede9))));
        c = state;
    }

    void refresh() {
        boolean focusedRules = waitingRoom.rules() != null && getFocused() == waitingRoom.rules();
        rebuildWidgets();
        if (focusedRules && inRoom() && !rejoinDialogOpen()) setFocused(waitingRoom.rules());
    }

    Button button(String text, int left, int top, int width, Runnable action) {
        return addRenderableWidget(
                Button.builder(Component.literal(text), b -> action.run())
                        .bounds(left, top, width, 19)
                        .build());
    }

    private Button row(String text, int offset, int line, int span, Runnable action) {
        return button(text, x + offset, y + line * 22, span, action);
    }

    <T extends AbstractWidget> T widget(T value) { return addRenderableWidget(value); }

    void removeChoice(Button item) { removeWidget(item); }

    EditBox field(String hint, int line, boolean secret, String initial) {
        var label = Component.literal(hint);
        var box =
                secret
                        ? new SecretEditBox(font, x, y + line * 22, w, label)
                        : new EditBox(font, x, y + line * 22, w, 19, label);
        box.setMaxLength(128);
        box.setHint(label);
        box.setValue(initial);
        if (c.page == LOGIN || c.page == REGISTER) {
            int labelWidth = Math.min(55, w / 4);
            box.setX(x + labelWidth);
            box.setWidth(w - labelWidth);
        }
        return addRenderableWidget(box);
    }

    @Override
    protected void init() {
        choices.close(this);
        seatMenuButtons.clear();
        if (roomName != null) draftName = roomName.getValue();
        if (createPassword != null) draftPassword = createPassword.getValue();
        w = Math.min(width - 24, switch (c.page) {
            case RULES -> 584;
            case ROOMS -> 540;
            case SEAT -> flag(c.seat, "created") ? 494 : c.seatLayout.width;
            case ROOM -> 494;
            case LOGIN, REGISTER -> 308;
            default -> 390;
        });
        x = (width - w) / 2;
        y = Math.max(23, (height - 180) / 2);
        panelBottom = Math.min(height - 13, y + 181);
        panelInset = 7;
        seatButtonHeight = 19;
        labels.clear();
        roomName = null;
        createPassword = null;
        switch (c.page) {
            case QUEUE -> {
                labels.add(tr("salasasa.ui.looking_for_other_players"));
                row(tr("salasasa.ranked.cancel_matching"), 0, 2, w, () -> c.send(SalasasaProtocol.cancelRanked()));
            }
            case SEAT -> seat();
            case LOGIN, REGISTER -> {
                boolean signedIn = c.page == LOGIN && c.userId > 0;
                int extra = !signedIn && c.customServerSelected && !c.accountEnvironmentFixed() ? 22 : 0;
                int formHeight = (c.page == REGISTER ? (7 * 22 + 16) : (4 * 22 + 16)) + extra;
                y = Math.max(23, (height - formHeight + 14) / 2);
                panelBottom = y + formHeight;
                if (!signedIn) environmentButtons();
                accountForm.init(this, c, x, y, w);
            }
            case ROOMS -> rooms();
            case ROOM -> waitingRoom(true);
            case RULES -> rules();
            case GAME -> {
                if (c.reconnectingGame()) break;
                if (leaveConfirmOpen) {
                    prepareLeaveConfirm();
                    break;
                }
                c.board.widgets(this);
                if (c.board.hasBlockingResultOverlay()) break;
                String menu = c.tools.menuLabel();
                button(menu, 6, 22, font.width(menu) + 14, c.tools::open);
                if (c.board.active) {
                    int right = width - (c.spectator ? 76 : 6);
                    int nextRight = right;
                    if (!c.spectator) {
                        // Top-right left-to-right order: 退出 投票 计分板 设置
                        String settingsLabel = tr("salasasa.ui.settings");
                        int setW = font.width(settingsLabel) + 14;
                        nextRight -= setW;
                        var setBtn = button(settingsLabel, nextRight, 6, setW, () -> {
                            settingsOpen = !settingsOpen;
                            if (settingsOpen) {
                                voteOpen = false;
                                c.board.closeSeatMenu();
                            }
                            rebuildWidgets();
                        });
                        if (settingsOpen) setBtn.setMessage(Component.literal(settingsLabel).withStyle(st -> st.withColor(0xffffb65c)));
                        nextRight -= 4;
                    }
                    String scoreboard = net.minecraft.client.resources.language.I18n.get("salasasa.ui.scoreboard");
                    int scoreWidth = font.width(scoreboard) + 14;
                    nextRight -= scoreWidth;
                    button(scoreboard, nextRight, 6, scoreWidth,
                            () -> c.tools.openGameTab(TableTools.Tab.SCORES));
                    nextRight -= 4;
                    if (c.tools.mayVote()) {
                        String vote = net.minecraft.client.resources.language.I18n.get("salasasa.game.vote");
                        int voteWidth = font.width(vote) + 14;
                        nextRight -= voteWidth;
                        var voteBtn = button(vote, nextRight, 6, voteWidth, () -> {
                            voteOpen = !voteOpen;
                            if (voteOpen) {
                                settingsOpen = false;
                                c.board.closeSeatMenu();
                            }
                            rebuildWidgets();
                        });
                        if (voteOpen || c.tools.isVoteActive()) {
                            voteBtn.setMessage(Component.literal(vote).withStyle(st -> st.withColor(0xffffb65c)));
                        }
                        nextRight -= 4;
                    }
                    if (!c.spectator) {
                        String quitLabel = tr("salasasa.ui.quit");
                        int quitW = font.width(quitLabel) + 14;
                        nextRight -= quitW;
                        button(quitLabel, nextRight, 6, quitW, () -> {
                            openLeaveConfirm();
                            rebuildWidgets();
                        });
                    }
                    if (!c.spectator && c.tools.mayVote() && !settingsOpen && (voteOpen || c.tools.isVoteActive())) {
                        int vw = 196;
                        int vx = Math.max(6, width - vw - 6);
                        int vy = 28;
                        String vPhase = str(c.tools.vote, "phase", "idle");
                        int halfW = (vw - 20) / 2;
                        if (vPhase.equals("voting") || vPhase.equals("resume_voting")) {
                            button(tr("salasasa.ui.agree_label"), vx + 8, vy + 30, halfW, () -> {
                                c.action(SalasasaProtocol.vote(c.board.id, "agree"));
                                rebuildWidgets();
                            });
                            button(tr("salasasa.ui.reject"), vx + 12 + halfW, vy + 30, vw - 20 - halfW, () -> {
                                c.action(SalasasaProtocol.vote(c.board.id, "refuse"));
                                rebuildWidgets();
                            });
                        } else if (vPhase.equals("paused")) {
                            button(tr("salasasa.ui.vote_to_resume"), vx + 8, vy + 30, vw - 16, () -> {
                                c.action(SalasasaProtocol.vote(c.board.id, "resume"));
                                rebuildWidgets();
                            });
                        } else if (vPhase.equals("idle")) {
                            if (c.online) {
                                button(tr("salasasa.ui.vote_to_pause"), vx + 8, vy + 20, halfW, () -> {
                                    c.action(SalasasaProtocol.vote(c.board.id, "pause"));
                                    voteOpen = false;
                                    rebuildWidgets();
                                });
                                String end = c.board.unlimited() ? tr(c.board.withdrew() ? "salasasa.unlimited.back" : "salasasa.unlimited.end") : tr("salasasa.ui.end_game");
                                button(end, vx + 12 + halfW, vy + 20, vw - 20 - halfW, () -> {
                                    if (c.board.unlimited()) c.board.setUnlimitedEnd();
                                    else c.action(SalasasaProtocol.vote(c.board.id, "end"));
                                    voteOpen = false;
                                    rebuildWidgets();
                                }).active = !c.board.endingUnlimited();
                            } else {
                                button(tr("salasasa.ui.end_game"), vx + 8, vy + 20, halfW + 24, () -> {
                                    c.action(SalasasaProtocol.vote(c.board.id, "end"));
                                    voteOpen = false;
                                    rebuildWidgets();
                                });
                                button(tr("salasasa.ui.cancel"), vx + 12 + halfW + 24, vy + 20, vw - 44 - halfW, () -> {
                                    voteOpen = false;
                                    rebuildWidgets();
                                });
                            }
                        }
                    }
                    int menuSeat = c.board.seatMenuOpen();
                    if (!c.spectator && menuSeat >= 0 && menuSeat < 4) {
                        var slot = c.board.scoreSlot(menuSeat, width, height);
                        int mw = 96;
                        int mx = slot.x() + slot.width() + 4;
                        if (mx + mw > width - 6) mx = Math.max(6, slot.x() - mw - 4);
                        int my = Math.clamp(slot.y(), 28, height - 92);
                        int rowY = my + 16;
                        if (!c.online && c.board.isEmptySeat(menuSeat)) {
                            int[] kinds = {0, 2, 3};
                            String[] names = {tr("salasasa.bot.moqie"), tr("salasasa.bot.efficiency"), tr("salasasa.bot.strong")};
                            for (int bi = 0; bi < kinds.length; bi++) {
                                int k = kinds[bi];
                                seatMenuButtons.add(button("+" + names[bi], mx + 5, rowY, mw - 10, () -> {
                                    var req = new JsonObject();
                                    req.addProperty("seat_original_index", c.board.seatOriginalIndex(menuSeat));
                                    req.addProperty("botKind", k);
                                    c.board.closeSeatMenu();
                                    c.local("addLocalMatchBot", req);
                                    rebuildWidgets();
                                }));
                                rowY += 21;
                            }
                        } else {
                            boolean hasProfile = c.online && c.userId > 0 && c.board.seatUid(menuSeat) > 10;
                            var profBtn = button(tr("salasasa.ui.view_profile"), mx + 5, rowY, mw - 10, () -> {
                                int uid = c.board.seatUid(menuSeat);
                                c.board.closeSeatMenu();
                                c.tools.openProfile(uid);
                            });
                            profBtn.active = hasProfile;
                            seatMenuButtons.add(profBtn);
                            if (!hasProfile) profBtn.setTooltip(Tooltip.create(Component.translatable("salasasa.ui.profile_online_only")));
                            rowY += 21;
                            if (menuSeat != c.board.viewer) {
                                boolean muted = c.board.isStickerMuted(menuSeat);
                                seatMenuButtons.add(button(muted ? tr("salasasa.ui.unmute_stickers") : tr("salasasa.ui.mute_stickers"), mx + 5, rowY, mw - 10, () -> {
                                    c.board.toggleMuteSticker(menuSeat);
                                    c.board.closeSeatMenu();
                                    rebuildWidgets();
                                }));
                                rowY += 21;
                            }
                            if (canKickBot(menuSeat)) {
                                var kickBtn = button(tr("salasasa.ui.kick_bot"), mx + 5, rowY, mw - 10, () -> {
                                    var req = new JsonObject();
                                    req.addProperty("seat_original_index", c.board.seatOriginalIndex(menuSeat));
                                    c.board.closeSeatMenu();
                                    c.local("kickLocalBot", req);
                                    rebuildWidgets();
                                });
                                kickBtn.setMessage(Component.translatable("salasasa.ui.kick_bot").withStyle(st -> st.withColor(0xffff8a8a)));
                                seatMenuButtons.add(kickBtn);
                            }
                        }
                    }
                    if (!c.spectator && settingsOpen) {
                        int pw = 276;
                        int px = Math.max(6, width - pw - 6);
                        int py = 28;
                        int rowW = pw - 16;
                        int halfW = (rowW - 4) / 2;
                        int rightW = rowW - halfW - 4;
                        // Unity-style header tab bar switching settings categories
                        var tab0 = button(tr("salasasa.settings.tab.visual"), px + 8, py + 6, halfW, () -> {
                            settingsTab = 0;
                            rebuildWidgets();
                        });
                        var tab1 = button(tr("salasasa.settings.tab.gameplay"), px + 8 + halfW + 4, py + 6, rightW, () -> {
                            settingsTab = 1;
                            rebuildWidgets();
                        });
                        if (settingsTab == 0) tab0.setMessage(Component.translatable("salasasa.settings.tab.visual").withStyle(st -> st.withColor(0xffffd479)));
                        else tab1.setMessage(Component.translatable("salasasa.settings.tab.gameplay").withStyle(st -> st.withColor(0xffffd479)));

                        int bodyY = py + 31;
                        if (settingsTab == 0) {
                            boolean rackOn = HandViewMode.current().hasRack;
                            // Top 2x2 grid: 4 rack settings (一排两个)
                            button(tr("salasasa.settings.hand_view", HandViewMode.current().displayName()), px + 8, bodyY, halfW, () -> {
                                HandViewMode.next();
                                rebuildWidgets();
                            });
                            button(rackOn ? tr("salasasa.settings.rack_off") : tr("salasasa.settings.rack_on"), px + 8 + halfW + 4, bodyY, rightW, () -> {
                                HandViewMode.set(rackOn ? HandViewMode.STANDARD : HandViewMode.RACK_FACING);
                                rebuildWidgets();
                            });
                            var shapeBtn = button(tr("salasasa.settings.rack_shape", rackOn ? HandViewMode.rackShape().displayName() : tr("salasasa.ui.disabled")), px + 8, bodyY + 23, halfW, () -> {
                                HandViewMode.nextRackShape();
                                rebuildWidgets();
                            });
                            shapeBtn.active = rackOn;
                            var styleBtn = button(tr("salasasa.settings.rack_style", rackOn ? HandViewMode.rackStyle().displayName() : tr("salasasa.ui.disabled")), px + 8 + halfW + 4, bodyY + 23, rightW, () -> {
                                HandViewMode.nextRackStyle();
                                rebuildWidgets();
                            });
                            styleBtn.active = rackOn;
                            button(tr("salasasa.settings.aura", PlayPreferences.auraStyle().label()), px + 8, bodyY + 46, rowW, () -> {
                                PlayPreferences.toggleAuraStyle();
                                rebuildWidgets();
                            });
                        } else {
                            // Claim style (full width)
                            button(tr("salasasa.settings.claim_style", PlayPreferences.claimStyle().label()), px + 8, bodyY, rowW, () -> {
                                PlayPreferences.toggleClaimStyle();
                                rebuildWidgets();
                            });
                            // Unity-exact mouse shortcuts (一排两个)
                            button(tr("salasasa.settings.moqie_shortcut", PlayPreferences.moqieShortcut().label()), px + 8, bodyY + 23, halfW, () -> {
                                PlayPreferences.cycleMoqieShortcut();
                                rebuildWidgets();
                            });
                            button(tr("salasasa.settings.pass_shortcut", PlayPreferences.passShortcut().label()), px + 8 + halfW + 4, bodyY + 23, rightW, () -> {
                                PlayPreferences.cyclePassShortcut();
                                rebuildWidgets();
                            });
                            // Give-up button toggle
                            button(tr("salasasa.settings.give_up_btn", tr(PlayPreferences.showGiveUpButton() ? "salasasa.ui.on" : "salasasa.ui.off")), px + 8, bodyY + 46, rowW, () -> {
                                PlayPreferences.toggleShowGiveUpButton();
                                rebuildWidgets();
                            });
                            button(tr("salasasa.settings.confirm_discard", tr(PlayPreferences.confirmDiscard() ? "salasasa.ui.on" : "salasasa.ui.off")), px + 8, bodyY + 69, rowW, () -> {
                                PlayPreferences.toggleConfirmDiscard();
                                c.board.clearDiscardSelection();
                                rebuildWidgets();
                            });
                        }
                        button(tr("salasasa.ui.done"), px + 8 + halfW + 4, bodyY + (settingsTab == 1 ? 94 : 71), rightW, () -> {
                            settingsOpen = false;
                            rebuildWidgets();
                        });
                    }
                }
                if (c.spectator) button(tr("salasasa.ui.stop_spectating"), width - 72, 6, 66, c::endSpectating);
                stickerPicker.populate(this);
            }
        }
        if (c.page != SEAT && !inRoom()) {
            panelTop = y - 22;
            titleY = y - 15;
        }
        prepareRejoinDialog();
        prepareRemoteLobbyNotice();
        prepareUpdateNotice();
    }

    static String ruleName(JsonObject room) {
        String rule = str(room, "room_rule", "");
        String sub = str(room, "sub_rule", "");
        // Keep the familiar preset names on the two supported Sichuan tables.
        if (sub.equals("sichuan/standard")) return presetName("sichuan");
        if (sub.equals("sichuan/xuezhan_exchange")) return presetName("sichuan_exchange");
        if (!sub.isBlank() && (!sub.endsWith("/standard") || sub.equals(RuleCatalog.NANCHANG_STANDARD))) {
            String key = "salasasa.rule." + sub.replace('/', '.');
            if (net.minecraft.locale.Language.getInstance().has(key)) return tr(key);
        }
        return Component.translatableWithFallback("salasasa.rule." + rule, rule).getString();
    }

    static String presetName(String preset) {
        if (preset.equals("qingque") || preset.equals("hongque")) return tr("salasasa.ranked." + preset);
        if (preset.equals("mleague")) return tr("salasasa.ui.riichi") + " · M.League";
        if (preset.equals("sichuan_doubles")) return tr("salasasa.social.rule.sichuan_doubles");
        if (preset.equals("sichuan_xueliu_exchange")) return tr("salasasa.rule.sichuan.xueliu_exchange");
        if (RuleCatalog.seatCountForPreset(preset) == 3)
            return tr("salasasa.ranked.sanma") + " · " + tr("salasasa.form."
                    + (preset.equals("sanma_tenhou") ? "tenhou" : "majsoul"));
        int index = KEYS.indexOf(preset);
        if (index >= 0) return PlatformText.label(NAMES.get(index));
        return RuleCatalog.byPreset(preset).map(spec -> tr("salasasa.rule."
                + (spec.roomRule().equals("nanchang") ? spec.subRule().replace('/', '.') : spec.roomRule()))).orElse(preset);
    }

    private boolean inRoom() {
        return c.page == ROOM || c.page == SEAT && flag(c.seat, "created");
    }

    private void waitingRoom(boolean platform) {
        panelInset = SeatLobbyLayout.HEADER_PADDING;
        seatButtonHeight = 19;
        int header = panelInset + seatButtonHeight + 7;
        int bodyHeight = Math.min(215, height - header - 18);
        panelTop = (height - bodyHeight - header) / 2;
        int accountY = panelTop + panelInset;
        // Vertically center "salasasa for minecraft" with the header buttons
        titleY = accountY + (seatButtonHeight - font.lineHeight) / 2 + 1;
        y = panelTop + header;
        panelBottom = y + bodyHeight;
        accountButton(SeatLobbyStyle.CURRENT, accountY);
        if (!platform) {
            boolean host = flag(c.seat, "host");
            boolean locked = flag(c.seat, "playing") || flag(c.seat, "publishing");
            String editLabel = tr("salasasa.ui.edit_local_rules");
            int editX = x + font.width(title) + 10;
            int accountW = Math.min(w / 2, Math.max(82, font.width(c.accountLabel()) + 12));
            int maxEditW = Math.max(60, (x + w - accountW - 28) - editX);
            int editW = Math.min(maxEditW, font.width(editLabel) + 14);
            var editBtn = seatButton(SeatLobbyStyle.CURRENT, SeatLobbyButton.Role.NORMAL, editLabel,
                    editX, accountY, editW, this::editTableRules);
            editBtn.active = host && !locked;
            if (!editBtn.active) {
                editBtn.setTooltip(Tooltip.create(Component.literal(
                        !host ? tr("salasasa.ui.only_the_host_can_set_the_rules") : tr("salasasa.ui.cannot_edit_rules"))));
            }
        }
        waitingRoom.populate(this, platform, x, y, w, panelBottom);
    }

    private void accountButton(SeatLobbyStyle style, int top) {
        String label = c.accountLabel();
        if (style != SeatLobbyStyle.CURRENT && c.userId > 0 && !label.equals(tr("salasasa.ui.manage_account"))) label = tr("salasasa.ui.account") + label;
        int span = Math.min(w / 2, Math.max(82, font.width(label) + 12));
        int accountX = x + w - span;
        seatButton(style, SeatLobbyButton.Role.NORMAL, label, accountX, top, span, c::openSeatAccount);
        int helpW = 19;
        var dyeHelp = seatButton(style, SeatLobbyButton.Role.NORMAL, "?", accountX - helpW - 4, top, helpW, () -> {});
        dyeHelp.setTooltip(Tooltip.create(Component.translatable("salasasa.ui.dye_help")));
    }

    private boolean expandedSeats() {
        return c.page == SEAT && !flag(c.seat, "created") && c.seatLayout == SeatLobbyLayout.UNDER;
    }

    private SeatLobbyStyle seatStyle() {
        return expandedSeats() ? c.seatStyle : SeatLobbyStyle.CURRENT;
    }

    private Button seatButton(SeatLobbyStyle style, SeatLobbyButton.Role role, String label,
                              int left, int top, int width, Runnable action) {
        if (style == SeatLobbyStyle.CURRENT)
            return widget(Button.builder(Component.literal(label), button -> action.run())
                    .bounds(left, top, width, seatButtonHeight).build());
        return widget(new SeatLobbyButton(style, role, left, top, width, seatButtonHeight, label, action));
    }

    private void seat() {
        if (flag(c.seat, "created")) {
            waitingRoom(false);
            return;
        }
        int bodyHeight = c.seatLayout.bodyHeight(), accountY;
        if (expandedSeats()) {
            panelInset = SeatLobbyLayout.HEADER_PADDING;
            seatButtonHeight = SeatLobbyLayout.FOOTER_BUTTON_HEIGHT;
            panelTop = Math.max(2, (height - SeatLobbyLayout.HEADER_HEIGHT - bodyHeight) / 2);
            accountY = panelTop + panelInset;
            y = panelTop + SeatLobbyLayout.HEADER_HEIGHT;
        } else {
            int header = SeatLobbyLayout.HEADER_HEIGHT;
            panelTop = Math.max(2, (height - header - bodyHeight) / 2);
            accountY = panelTop + SeatLobbyLayout.HEADER_PADDING;
            y = panelTop + header;
        }
        int titleBlockHeight = 2 * font.lineHeight + SEAT_TITLE_GAP;
        titleY = accountY + Math.floorDiv(seatButtonHeight - titleBlockHeight, 2) + 1;
        panelBottom = y + bodyHeight;
        var style = seatStyle();
        accountButton(style, accountY);
        seatLobby.populate(this, style, x, y + 2, w);
        int row = c.seatLayout.footer(y + 2), half = (w - 4) / 2;
        var configure = seatButton(style, SeatLobbyButton.Role.PRIMARY, tr("salasasa.ui.set_game_rules"), x, row, half, this::editTableRules);
        configure.active = flag(c.seat, "host");
        if (!configure.active) configure.setTooltip(Tooltip.create(Component.literal(tr("salasasa.ui.only_the_host_can_set_the_rules"))));
        var remote = seatButton(style, SeatLobbyButton.Role.NORMAL, tr("salasasa.ui.connect_to_server"), x + half + 4, row,
                w - half - 4, () -> c.command("online"));
        remote.active = c.userId > 0;
        if (!remote.active) remote.setTooltip(Tooltip.create(Component.translatable("salasasa.ui.login_required_remote")));
    }

    void previewLayout(SeatLobbyLayout layout) {
        if (c.page == SEAT && !flag(c.seat, "created")) {
            c.seatLayout = layout;
            refresh();
        }
    }

    void editTableRules() {
        c.preset = str(c.seat, "preset", "beginner");
        c.settings = LobbyRules.tableConfig(c.preset, c.seat.has("options") ? c.seat.getAsJsonObject("options") : new JsonObject());
        int rounds = c.settings.get("gameround").getAsInt();
        c.length = rounds == 4 ? "quanzhuang" : rounds == 3 ? "sanfeng" : rounds == 2 ? "banzhuang" : "dongfeng";
        c.choosingLocalMode = !c.online && !flag(c.seat, "created");
        c.show(RULES);
    }

    private void environmentButtons() {
        int gap = 4;
        int third = (w - gap * 2) / 3;
        environmentButton(SalasasaEnvironment.OFFICIAL, tr("salasasa.ui.remote_service"), 0, third);
        boolean customSel = c.customServerSelected && !c.accountEnvironmentFixed()
                || (c.accountEnvironmentFixed() && c.environment().isCustom());
        var customBtn = row(tr("salasasa.ui.custom_server"), third + gap, 0, third, c::selectCustomMode);
        customBtn.active = !customSel && !c.accountEnvironmentFixed();
        if (customSel) customBtn.setMessage(Component.translatable("salasasa.ui.custom_server").withStyle(st -> st.withColor(0xffffb65c)));
        environmentButton(SalasasaEnvironment.LOCAL, tr("salasasa.ui.local_service"), (third + gap) * 2, w - (third + gap) * 2);
    }

    private void environmentButton(SalasasaEnvironment environment, String label, int left, int width) {
        boolean selected = !c.customServerSelected && java.util.Objects.equals(c.environment(), environment)
                || (c.accountEnvironmentFixed() && java.util.Objects.equals(c.environment(), environment));
        var btn = row(label, left, 0, width, () -> c.selectEnvironment(environment));
        btn.active = !selected && !c.accountEnvironmentFixed();
        if (selected) btn.setMessage(Component.literal(label).withStyle(st -> st.withColor(0xffffb65c)));
    }

    private String destination() {
        String override = System.getProperty("salasasa.endpoint");
        if (override != null) {
            try {
                var uri = java.net.URI.create(override);
                if (uri.getHost() == null) return tr("salasasa.ui.invalid_launch_address");
                return tr("salasasa.ui.launch_address") + uri.getHost() + (uri.getPort() < 0 ? "" : ":" + uri.getPort());
            } catch (IllegalArgumentException ex) {
                return tr("salasasa.ui.invalid_launch_address");
            }
        }
        if (c.customServerSelected && !c.accountEnvironmentFixed()) {
            return c.customServerDraft.isBlank() ? tr("salasasa.ui.custom_server") : c.customServerDraft.strip();
        }
        var env = c.environment();
        if (env.isLocal()) return tr("salasasa.ui.local_localhost_8081");
        return env.displayHost();
    }

    private void rooms() {
        int body = Math.min(266, height - 48);
        y = Math.max(24, (height - body + 12) / 2);
        panelBottom = y + body;
        roomBrowser.populate(this, x, y, w, panelBottom, this::back);
    }

    @Override
    public void tick() {
        if (c.page == ROOMS && c.lobbyTab == LobbyTab.MATCH) c.ranked.tick();
        if (c.page == LOGIN && accountForm.isSignedInView() != (c.userId > 0)) refresh();
        super.tick();
    }

    private boolean isLocalCasual() {
        return !c.online
                && c.settings != null
                && c.settings.has("local_mode")
                && "casual".equals(c.settings.get("local_mode").getAsString());
    }

    private void addModeCardButton(int bx, int by, int bw, int bh,
                                   String heading, String desc,
                                   int bg, int hoverBg, int border, int accent,
                                   Runnable action) {
        widget(new CompatButton(bx, by, bw, bh, Component.literal(heading), b -> action.run(), n -> n.get()) {
            @Override
            protected void drawButton(GuiGraphics g, int mx, int my, float dt) {
                boolean hov = (isHovered() || isFocused());
                int gx = getX(), gy = getY(), gw = getWidth(), gh = getHeight();
                g.fill(gx - 1, gy - 1, gx + gw + 1, gy + gh + 1, hov ? accent : border);
                g.fill(gx, gy, gx + gw, gy + gh, hov ? hoverBg : bg);
                g.fill(gx, gy, gx + gw, gy + 3, accent);
                g.drawCenteredString(font, heading, gx + gw / 2, gy + 14, accent);
                var lines = font.split(Component.literal(desc), gw - 20);
                int ly = gy + 34;
                for (var line : lines) {
                    g.drawString(font, line, gx + 10, ly, 0xffe4ede9, false);
                    ly += font.lineHeight + 3;
                }
            }
        });
    }

    private void rules() {
        if (!c.online && c.choosingLocalMode) {
            int bodyH = 206;
            y = Math.max(24, (height - bodyH) / 2);
            panelBottom = y + bodyH;
            int gap = 12;
            int cardW = (w - gap) / 2;
            int cardH = 156;
            addModeCardButton(
                    x, y + 14, cardW, cardH,
                    tr("salasasa.mode.competitive"),
                    tr("salasasa.mode.competitive.desc"),
                    0xff1a2b42, 0xff223857, 0xff4678b4, 0xffffc468,
                    () -> {
                        c.settings.addProperty("local_mode", "competitive");
                        c.settings.addProperty("roundTimerValue", 0);
                        c.settings.addProperty("stepTimerValue", 0);
                        c.choosingLocalMode = false;
                        refresh();
                    });
            addModeCardButton(
                    x + cardW + gap, y + 14, w - cardW - gap, cardH,
                    tr("salasasa.mode.casual"),
                    tr("salasasa.mode.casual.desc"),
                    0xff16332c, 0xff1e453b, 0xff3b9b7a, 0xff70ebb4,
                    () -> {
                        c.settings.addProperty("local_mode", "casual");
                        c.settings.addProperty("roundTimerValue", 0);
                        c.settings.addProperty("stepTimerValue", 0);
                        c.choosingLocalMode = false;
                        refresh();
                    });
            int qW = w / 4;
            button(tr("salasasa.ui.table"), x + w - qW, panelBottom - 24, qW, () -> {
                c.choosingLocalMode = false;
                c.show(SEAT);
            });
            return;
        }
        y = Math.max(23, (height - 300) / 2);
        panelBottom = Math.min(height - 15, y + 300);
        int half = w / 2;
        rulePicker.populate(this, font, x, y, w);
        // Initialize Unity-style conditional toggles: 复现牌山 (use_custom_seed) & 修改起和番 (custom_hepai_limit)
        if (!c.settings.has("use_custom_seed")) {
            String seedVal = str(c.settings, "random_seed", "0");
            c.settings.addProperty("use_custom_seed", !seedVal.isBlank() && !seedVal.equals("0"));
        }
        boolean hasHepaiLimit = c.settings.has("hepai_limit");
        if (hasHepaiLimit && !c.settings.has("custom_hepai_limit")) {
            int defLimit = LobbyRules.isSichuanPreset(c.preset) ? 0 : 8;
            c.settings.addProperty("custom_hepai_limit", c.settings.get("hepai_limit").getAsInt() != defLimit);
        }
        boolean customSeedOn = flag(c.settings, "use_custom_seed");
        boolean customHepaiOn = hasHepaiLimit && flag(c.settings, "custom_hepai_limit");

        var options = new ArrayList<Option>();
        c.settings
                .entrySet()
                .forEach(
                        e -> {
                            String key = e.getKey();
                            if (!RoomRuleSummary.showsEditorOption(c.settings, key)) return;
                            if (key.equals("bot_speed") && (c.online || !flag(c.seat, "created"))) return;
                            if (!c.online && (key.equals("roundTimerValue") || key.equals("stepTimerValue"))) return;
                            if (e.getValue().isJsonPrimitive()) options.add(basicOption(key));
                        });
        // Unity-aligned conditional rows: 复现牌山 -> 随机种子; 修改起和番 -> 起和门槛
        options.add(basicOption("use_custom_seed"));
        if (customSeedOn) options.add(basicOption("random_seed"));
        if (hasHepaiLimit) {
            options.add(basicOption("custom_hepai_limit"));
            if (customHepaiOn) options.add(basicOption("hepai_limit"));
        }
        if (str(c.settings, "sub_rule", "").startsWith("riichi/") && c.settings.has("detailed_config")) {
            options.add(new Option(c.settings, RoomRuleGrid.RIICHI_ADVANCED_KEY, tr("salasasa.ui.advanced_settings"), null, null));
            if (riichiAdvancedOpen) {
                for (var raw : LobbyRules.riichiOptions()) {
                    var o = raw.getAsJsonObject();
                    options.add(
                            new Option(
                                    c.settings.getAsJsonObject("detailed_config"),
                                    str(o, "key", ""),
                                    PlatformText.label(str(o, "label", "")),
                                    o.getAsJsonArray("values"),
                                    o.getAsJsonArray("choices")));
                }
            }
        }
        int footer = panelBottom - 24;
        // Room name sits directly below 局制 (length row)
        int rnLabelW = font.width(tr("salasasa.ui.room_name")) + 6;
        int rnX = rulePicker.roomNameX() + rnLabelW;
        int rnY = rulePicker.roomNameY();
        int rnAvail = Math.max(80, rulePicker.roomNameWidth() - rnLabelW);
        roomName = field(tr("salasasa.ui.room_name"), 0, false, draftName == null ? str(c.settings, "roomname", "Minecraft") : draftName);
        roomName.setX(rnX);
        roomName.setY(rnY);
        roomName.setResponder(text -> clearRuleError());
        if (c.online) {
            int rnHalf = (rnAvail - 6) / 2;
            roomName.setWidth(rnHalf);
            createPassword = field(tr("salasasa.ui.room_password_optional"), 0, true, draftPassword);
            createPassword.setX(rnX + rnHalf + 6);
            createPassword.setY(rnY);
            createPassword.setWidth(rnAvail - rnHalf - 6);
        } else {
            roomName.setWidth(rnAvail);
        }
        ruleGrid.populate(this, options, rulePicker.optionsX(), rulePicker.optionsY(), rulePicker.optionsWidth(), footer - 5);

        // Bottom bar: start from midpoint, right half split equally into [返回牌桌/返回] (1/4) and [创建房间] (1/4)
        int rightStart = x + half;
        int gap = 4;
        int qW = (w - half - gap) / 2;
        if (c.online) {
            button(
                    tr("salasasa.ui.back"),
                    rightStart,
                    footer,
                    qW,
                    () -> c.show(ROOMS));
            button(
                    tr("salasasa.ui.create_room"),
                    rightStart + qW + gap,
                    footer,
                    w - half - qW - gap,
                    () -> {
                        if (!validSeed()) return;
                        var j = LobbyRules.effectiveRoom(c.settings.deepCopy());
                        if (!flag(j, "use_custom_seed")) j.addProperty("random_seed", "0");
                        j.remove("use_custom_seed");
                        j.remove("custom_hepai_limit");
                        j.addProperty("roomname", roomName.getValue());
                        j.addProperty("password", createPassword.getValue());
                        c.mixed.createFromLobby(c.preset, j);
                    });
        } else {
            if (!flag(c.seat, "created")) {
                button(tr("salasasa.ui.switch_mode"), x, footer, 78, () -> {
                    c.choosingLocalMode = true;
                    refresh();
                });
            }
            button(
                    flag(c.seat, "created") ? tr("salasasa.ui.back_to_room") : tr("salasasa.ui.table"),
                    rightStart,
                    footer,
                    qW,
                    () -> {
                        c.choosingLocalMode = false;
                        c.show(SEAT);
                    });
            button(
                    flag(c.seat, "created") ? tr("salasasa.ui.save_rules") : tr("salasasa.ui.create_room"),
                    rightStart + qW + gap,
                    footer,
                    w - half - qW - gap,
                    () -> {
                        if (!validSeed()) return;
                        var j = new JsonObject();
                        j.addProperty("preset", c.preset);
                        var opts = LobbyRules.effectiveRoom(c.settings.deepCopy());
                        if (!flag(opts, "use_custom_seed")) opts.addProperty("random_seed", "0");
                        opts.remove("use_custom_seed");
                        opts.remove("custom_hepai_limit");
                        opts.addProperty("roomname", roomName.getValue());
                        for (var pair :
                                Map.of(
                                                "gameround",
                                                "game_round",
                                                "stepTimerValue",
                                                "step_timer",
                                                "roundTimerValue",
                                                "round_timer")
                                        .entrySet())
                            if (opts.has(pair.getKey()))
                                opts.add(pair.getValue(), opts.remove(pair.getKey()));
                        j.add("options", opts);
                        c.local(flag(c.seat, "created") ? "configure" : "createLocalRoom", j);
                    });
        }
    }

    void applyRulePreset(String preset, boolean preserveLength) {
        clearRuleError();
        int rounds = c.settings.get("gameround").getAsInt();
        String prevMode = c.settings.has("local_mode") ? c.settings.get("local_mode").getAsString() : null;
        c.preset = preset;
        c.settings = c.online ? c.defaults() : LobbyRules.tableConfig(preset, new JsonObject());
        if (prevMode != null) {
            c.settings.addProperty("local_mode", prevMode);
            if ("casual".equals(prevMode)) {
                c.settings.addProperty("roundTimerValue", 0);
                c.settings.addProperty("stepTimerValue", 0);
            }
        }
        if (preserveLength && !RuleCatalog.NANCHANG_STANDARD.equals(str(c.settings, "sub_rule", ""))) {
            if (RuleCatalog.seatCountForPreset(preset) == 3) rounds = Math.min(rounds, 2);
            c.settings.addProperty("gameround", rounds);
        }
        else rounds = c.settings.get("gameround").getAsInt();
        c.length = rounds == 4 ? "quanzhuang" : rounds == 3 ? "sanfeng" : rounds == 2 ? "banzhuang" : "dongfeng";
        ruleGrid.reset();
        refresh();
    }

    void updateTierColors() {
        rulePicker.updateTierColors(c.settings);
    }

    void openRuleGuide() {
        GuiCompat.confirmLinkNow(this, "https://salasasa.cn/guide");
    }

    private boolean validSeed() {
        clearRuleError();
        if (roomName != null && roomName.getValue().isBlank()) return rejectRules(tr("salasasa.ui.enter_a_room_name"));
        String invalid = ruleGrid.invalidSetting();
        if (invalid != null) return rejectRules(invalid + tr("salasasa.ui.requires_a_whole_number"));
        String seed = str(c.settings, "random_seed", "");
        if (seed.isEmpty() || seed.equals("0") || seed.matches("(?i)(0x)?[0-9a-f]{64}"))
            return true;
        return rejectRules(tr("salasasa.ui.enter_0_or_a_64_digit_hexadecimal_seed_label"));
    }

    private boolean rejectRules(String reason) {
        c.message = ruleError = reason;
        return false;
    }

    void clearRuleError() {
        if (!ruleError.isEmpty() && c.message.equals(ruleError)) c.message = "";
        ruleError = "";
    }

    void clearNumberError(String label) {
        if (label != null && ruleError.equals(label + tr("salasasa.ui.requires_a_whole_number"))) clearRuleError();
    }

    private Option basicOption(String key) {
        if (key.equals("cuohe_type")) {
            var ids = new JsonArray();
            ids.add(0);
            ids.add(1);
            var names = new JsonArray();
            names.add(tr("salasasa.ui.cuohe_distribute"));
            names.add(tr("salasasa.ui.cuohe_penalty_only"));
            return new Option(c.settings, key, PlatformText.label(RoomRuleSummary.label(key)), ids, names);
        }
        String[] values =
                switch (key) {
                    case "jinluo_weather" ->
                            new String[] {
                                "dragon_pairs",
                                "seat_round_winds",
                                "terminal_pairs",
                                "all_simples",
                                "missing_suit",
                                "consecutive_pairs",
                                "same_rank_pairs",
                                "four_of_a_kind"
                            };
                    case "hepai_way" -> c.preset.equals("hongque")
                            ? new String[] {"multi_ron", "head_bump"}
                            : new String[] {"head_bump", "multi_ron", "three_ron_abort"};
                    case "bot_speed" -> new String[] {"instant", "fast", "medium", "slow"};
                    default -> null;
                };
        if (values == null) {
            String optLabel = switch (key) {
                case "use_custom_seed" -> tr("salasasa.rule.use_custom_seed");
                case "custom_hepai_limit" -> tr("salasasa.rule.custom_hepai_limit");
                default -> PlatformText.label(RoomRuleSummary.label(key));
            };
            return new Option(c.settings, key, optLabel, null, null);
        }
        String[] labels = switch (key) {
                    case "jinluo_weather" -> new String[] {
                            tr("salasasa.ui.dragon_pairs_2"), tr("salasasa.ui.seat_and_round_wind_label"), tr("salasasa.ui.terminal_pairs_3"), tr("salasasa.fan.all_simples"), tr("salasasa.ui.no_honors_and_a_missing_suit_label"), tr("salasasa.ui.consecutive_pairs"), tr("salasasa.ui.matching_pairs"), tr("salasasa.fan.tile_hog")
                        };
                    case "bot_speed" -> new String[] {tr("salasasa.ui.instant"), tr("salasasa.ui.fast"), tr("salasasa.ui.medium"), tr("salasasa.ui.slow")};
                    case "hepai_way" -> c.preset.equals("hongque")
                            ? new String[] {tr("salasasa.ui.multiple_discard_winners"), tr("salasasa.ui.head_bump")}
                            : new String[] {tr("salasasa.ui.head_bump"), tr("salasasa.ui.multiple_discard_winners"), tr("salasasa.ui.triple_ron_draw")};
                    default -> throw new IllegalArgumentException(key);
                };
        var ids = new JsonArray();
        var names = new JsonArray();
        for (int i = 0; i < values.length; i++) {
            ids.add(values[i]);
            names.add(labels[i]);
        }
        return new Option(c.settings, key, PlatformText.label(RoomRuleSummary.label(key)), ids, names);
    }

    record Option(
            JsonObject owner, String key, String label, JsonArray values, JsonArray choices) {}

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (updateNoticeOpen()) {
            for (var choice : updateNoticeButtons) if (GuiCompat.mouseClicked(choice, mx, my, button)) break;
            return true;
        }
        if (rejoinDialogOpen()) {
            for (var choice : rejoinButtons) if (GuiCompat.mouseClicked(choice, mx, my, button)) break;
            return true;
        }
        if (remoteLobbyNoticeOpen()) {
            GuiCompat.mouseClicked(remoteLobbyNotice, mx, my, button);
            return true;
        }
        if (c.page == GAME && (leaveConfirmOpen || c.board.hasBlockingResultOverlay())) {
            super.mouseClicked(mx, my, button);
            return true;
        }
        if (c.page == GAME && c.board.seatMenuOpen() >= 0)
            for (Button item : seatMenuButtons) if (GuiCompat.mouseClicked(item, mx, my, button)) return true;
        if (c.page == GAME && stickerPicker.click(this, mx, my, button)) return true;
        if (choices.click(this, mx, my, button)) return true;
        if (c.page == RULES && button == 0 && ruleGrid.press(mx, my)) return true;
        if (c.page == GAME && c.board.pointAtCurrentWait(mx, my, width, height)) return true;
        if (super.mouseClicked(mx, my, button)) {
            choices.focus(this);
            return true;
        }
        if (c.page == GAME && !c.spectator) {
            if (button == 0 && c.board.clickNameplate(mx, my, width, height)) {
                settingsOpen = false;
                voteOpen = false;
                lastEmptyClickAt = 0;
                return true;
            }
            if (c.board.seatMenuOpen() >= 0) {
                c.board.closeSeatMenu();
                rebuildWidgets();
                return true;
            }
            if (button == 0 && c.board.beginHandPress(mx, my, width, height)) {
                lastEmptyClickAt = 0;
                return true;
            }
            if (button == 0 && c.board.clearDiscardSelection()) rebuildWidgets();
            if (!settingsOpen && !voteOpen) {
                if (button == 1 && c.board.handleMouseShortcut(true)) {
                    lastEmptyClickAt = 0;
                    return true;
                }
                if (button == 0) {
                    long nowMs = System.currentTimeMillis();
                    if (nowMs - lastEmptyClickAt <= 350L) {
                        lastEmptyClickAt = 0;
                        if (c.board.handleMouseShortcut(false)) return true;
                    } else {
                        lastEmptyClickAt = nowMs;
                    }
                }
            }
        }
        return false;
    }

    //? if >=1.20.2 {
    @Override
    public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
    //?} else {
    /*@Override
    public boolean mouseScrolled(double mx, double my, double vertical) {
        double horizontal = 0;
    *///?}
        if (updateNoticeOpen() || leaveConfirmOpen || rejoinDialogOpen() || remoteLobbyNoticeOpen()) return true;
        if (c.page == GAME && c.board.hasBlockingResultOverlay()) {
            c.board.scrollResult(vertical);
            return true;
        }
        if (choices.scroll(this, vertical)) return true;
        if (c.page == ROOMS && roomBrowser.scroll(mx, my, vertical)) return true;
        if (c.page == RULES && ruleGrid.scroll(mx, my, vertical)) return true;
        //? if >=1.20.2 {
        return super.mouseScrolled(mx, my, horizontal, vertical);
        //?} else {
        /*return super.mouseScrolled(mx, my, vertical);
        *///?}
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (updateNoticeOpen() || leaveConfirmOpen || rejoinDialogOpen() || remoteLobbyNoticeOpen()) return true;
        if (c.page == GAME && !c.spectator && button == 0 && c.board.dragHand(mx, my, width, height)) return true;
        if (c.page == RULES && ruleGrid.drag(my)) return true;
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (updateNoticeOpen() || leaveConfirmOpen || rejoinDialogOpen() || remoteLobbyNoticeOpen()) return true;
        if (c.page == GAME && !c.spectator && button == 0 && c.board.releaseHand(mx, my, width, height)) return true;
        if (c.page == RULES && ruleGrid.release()) return true;
        return super.mouseReleased(mx, my, button);
    }

    EditBox optionField(int left, int top, int width, String label) {
        return addRenderableWidget(new EditBox(font, left, top, width, 19, Component.literal(label)));
    }

    private boolean canKickBot(int seat) {
        return !c.online && c.board.isBotSeat(seat)
                && (!c.seat.has("manageMatchBots") || SalasasaClient.flag(c.seat, "manageMatchBots"));
    }

    void leave() {
        if (c.pos != null || !c.handedOffRoom) SatoriClient.sendLeave();
        c.detachTable();
        RenderCompat.setScreen(minecraft, null);
    }

    private void back() {
        if (c.page == LOGIN || c.page == REGISTER) c.mixed.reset();
        if (c.spectator) c.endSpectating();
        else if (c.handedOffRoom) {
            if (c.page == ROOM && c.room.has("room_id"))
                c.send(cn.salasasa.platform.SalasasaProtocol.leave(str(c.room, "room_id", "")));
            else if (c.page == ROOMS) leave();
            else c.show(ROOMS);
        }
        else if (c.online) c.command("offline");
        else c.show(SEAT);
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (updateNoticeOpen()) {
            if (key == KEY_ESCAPE) onClose();
            else if (key == KEY_TAB && updateNoticeButtons.size() == 2)
                setFocused(updateNoticeButtons.get(getFocused() == cn.satori.mahjong.Java17Compat.first(updateNoticeButtons) ? 1 : 0));
            else if ((key == KEY_RETURN || key == KEY_NUMPADENTER)
                    && getFocused() instanceof Button focused && updateNoticeButtons.contains(focused))
                GuiCompat.pressButton(focused);
            return true;
        }
        if (rejoinDialogOpen()) {
            if (key == KEY_ESCAPE) onClose();
            else if (key == KEY_TAB && rejoinButtons.size() == 2)
                setFocused(rejoinButtons.get(getFocused() == cn.satori.mahjong.Java17Compat.first(rejoinButtons) ? 1 : 0));
            else if ((key == KEY_RETURN || key == KEY_NUMPADENTER)
                    && getFocused() instanceof Button focused && rejoinButtons.contains(focused))
                GuiCompat.pressButton(focused);
            return true;
        }
        if (remoteLobbyNoticeOpen()) {
            if (key == KEY_ESCAPE || key == KEY_RETURN || key == KEY_NUMPADENTER)
                dismissRemoteLobbyNotice();
            return true;
        }
        if (leaveConfirmOpen) {
            if (key == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) {
                closeLeaveConfirm();
                return true;
            }
            if (key == com.mojang.blaze3d.platform.InputConstants.KEY_RETURN || key == com.mojang.blaze3d.platform.InputConstants.KEY_NUMPADENTER) {
                leaveConfirmOpen = false;
                leave();
                return true;
            }
            return true;
        }
        if (c.page == GAME && stickerPicker.key(this, key, scanCode, modifiers)) return true;
        if (choices.key(this, key, scanCode, modifiers)) return true;
        if (key == KEY_LSHIFT && !c.spectator) {
            if (c.page == SEAT) {
                leave();
                return true;
            }
            if (c.page == GAME) {
                openLeaveConfirm();
                rebuildWidgets();
                return true;
            }
        }
        if (c.page == SEAT && !flag(c.seat, "created") && c.seatLayout == SeatLobbyLayout.UNDER
                && key == com.mojang.blaze3d.platform.InputConstants.KEY_F7) {
            c.seatStyle = c.seatStyle.next();
            refresh();
            return true;
        }
        if (c.page == SEAT && !flag(c.seat, "created") && key == com.mojang.blaze3d.platform.InputConstants.KEY_F6) {
            previewLayout(c.seatLayout.next());
            return true;
        }
        if ((c.page == LOGIN || c.page == REGISTER) && accountForm.key(this, key, scanCode, modifiers)) return true;
        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char character, int modifiers) {
        return updateNoticeOpen() || rejoinDialogOpen() || remoteLobbyNoticeOpen() || super.charTyped(character, modifiers);
    }

    @Override
    public void onClose() {
        if (updateNoticeOpen()) {
            c.dismissUpdateNotice();
        } else if (rejoinDialogOpen()) {
            if (!abandonConfirmation.isEmpty()) cancelAbandon();
            else if (c.reconnectingGame()) RenderCompat.setScreen(minecraft, new PauseScreen(true));
        } else if (leaveConfirmOpen) closeLeaveConfirm();
        else if (remoteLobbyNoticeOpen()) dismissRemoteLobbyNotice();
        else if (c.page == LOGIN || c.page == REGISTER) c.closeAccountPage();
        else if (c.page == RULES) c.show(c.online ? ROOMS : SEAT);
        else if (c.spectator) c.endSpectating();
        else if (c.page == GAME) {
            if (settingsOpen || voteOpen || c.board.seatMenuOpen() >= 0) {
                settingsOpen = false;
                voteOpen = false;
                c.board.closeSeatMenu();
                rebuildWidgets();
            } else {
                RenderCompat.setScreen(minecraft, new PauseScreen(true));
            }
        } else if (c.page == SEAT) RenderCompat.setScreen(minecraft, new PauseScreen(true));
        else back();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void removed() {
        c.board.cancelHandDrag(true);
        c.board.clearHover();
        c.board.clearDiscardSelection();
        super.removed();
    }

    //? if >=1.20.2 {
    @Override public void renderBackground(GuiGraphics g, int mx, int my, float dt) {}
    //?} else {
    /*@Override public void renderBackground(GuiGraphics g) {}
    *///?}

    @Override
    public void render(GuiGraphics g, int mx, int my, float t) {
        if (c.page == GAME) {
            if (updateNoticeOpen()) {
                c.board.render(g, font, width, height, -1, -1);
                renderUpdateNotice(g, mx, my, t);
                return;
            }
            if (c.reconnectingGame()) {
                c.board.render(g, font, width, height, -1, -1);
                renderRejoinDialog(g, mx, my, t);
                return;
            }
            if (leaveConfirmOpen) {
                c.board.render(g, font, width, height, -1, -1);
                renderLeaveConfirm(g, mx, my, t);
                return;
            }
            c.board.hover(mx, my, width, height);
            c.board.render(g, font, width, height, mx, my);
            if (c.board.hasBlockingResultOverlay()) {
                c.board.renderTopOverlay(g, font, width, height);
                super.render(g, mx, my, t);
                return;
            }
            if (!c.board.hasBlockingResultOverlay()) {
                if (settingsOpen && !c.spectator) {
                int pw = 276;
                int ph = settingsTab == 1 ? 151 : 128;
                int px = Math.max(6, width - pw - 6);
                int py = 28;
                int rowW = pw - 16;
                int halfW = (rowW - 4) / 2;
                g.fill(px - 1, py - 1, px + pw + 1, py + ph + 1, 0xff466273);
                g.fill(px, py, px + pw, py + ph, 0xf0172530);
                g.fill(px, py, px + pw, py + 2, 0xffffa63a);
                g.fill(px + 8, py + 27, px + pw - 8, py + 28, 0xff364f5e);
                int ulX = settingsTab == 0 ? (px + 8) : (px + 8 + halfW + 4);
                int ulW = settingsTab == 0 ? halfW : (rowW - halfW - 4);
                g.fill(ulX, py + 26, ulX + ulW, py + 28, 0xffffa63a);
            } else if (!c.spectator && c.tools.mayVote() && (voteOpen || c.tools.isVoteActive())) {
                int vw = 196;
                String vPhase = str(c.tools.vote, "phase", "idle");
                String vKind = str(c.tools.vote, "vote_type", "");
                int vh = (vPhase.equals("voting") || vPhase.equals("resume_voting") || vPhase.equals("paused")) ? 56 : 46;
                int vx = Math.max(6, width - vw - 6);
                int vy = 28;
                g.fill(vx - 1, vy - 1, vx + vw + 1, vy + vh + 1, 0xff466273);
                g.fill(vx, vy, vx + vw, vy + vh, 0xf0172530);
                g.fill(vx, vy, vx + vw, vy + 2, 0xffffa63a);
                int sec = c.tools.voteRemainingSeconds();
                String vTitle = switch (vPhase) {
                    case "voting" -> tr("end".equals(vKind) ? "salasasa.vote.end_title" : "salasasa.vote.pause_title") + (sec > 0 ? " (" + sec + "s)" : "");
                    case "resume_voting" -> tr("salasasa.vote.resume_title") + (sec > 0 ? " (" + sec + "s)" : "");
                    case "paused" -> tr("salasasa.vote.paused_title") + (sec > 0 ? " (" + sec + "s)" : "");
                    case "end_countdown" -> tr("salasasa.vote.end_countdown") + (sec > 0 ? " (" + sec + "s)" : "");
                    case "resume_countdown" -> tr("salasasa.vote.resume_countdown") + (sec > 0 ? " (" + sec + "s)" : "");
                    case "rejected" -> tr("salasasa.vote.rejected_title");
                    default -> tr(c.online ? "salasasa.vote.start_online" : "salasasa.vote.start_local");
                };
                g.drawString(font, vTitle, vx + 8, vy + 6, 0xffffd479, false);
                if (vPhase.equals("voting") || vPhase.equals("resume_voting")) {
                    g.drawString(font, tr("salasasa.vote.choose_prompt"), vx + 8, vy + 18, 0xffd0e0dc, false);
                }
            }
            int menuSeat = c.board.seatMenuOpen();
            if (!c.spectator && menuSeat >= 0 && menuSeat < 4) {
                var slot = c.board.scoreSlot(menuSeat, width, height);
                int rows = (!c.online && c.board.isEmptySeat(menuSeat))
                        ? 3
                        : 1 + (menuSeat != c.board.viewer ? 1 : 0) + (canKickBot(menuSeat) ? 1 : 0);
                int mw = 96;
                int mh = 18 + rows * 21 + 2;
                int pmx = slot.x() + slot.width() + 4;
                if (pmx + mw > width - 6) pmx = Math.max(6, slot.x() - mw - 4);
                int pmy = Math.clamp(slot.y(), 28, height - 92);
                g.fill(pmx - 1, pmy - 1, pmx + mw + 1, pmy + mh + 1, 0xff466273);
                g.fill(pmx, pmy, pmx + mw, pmy + mh, 0xf2172530);
                g.fill(pmx, pmy, pmx + mw, pmy + 2, 0xffffa63a);
                String hdr = (!c.online && c.board.isEmptySeat(menuSeat)) ? tr("salasasa.ui.add_bot") : c.board.seatName(menuSeat);
                g.drawString(font, font.plainSubstrByWidth(hdr, mw - 10), pmx + 5, pmy + 5, 0xffffd479, false);
            }
            if (!c.spectator && c.board.active && !c.board.finished()) renderLeaveHint(g);
            }
            c.board.renderTopOverlay(g, font, width, height);
        } else {
            var style = seatStyle();
            int left = x - panelInset, right = x + w + panelInset;
            if (c.page == RULES && !c.online && !c.choosingLocalMode) {
                boolean casual = isLocalCasual();
                int panelBg = casual ? 0xee132b25 : 0xee162436;
                int accent = casual ? 0xff68e0a8 : 0xffffc468;
                int border = casual ? 0xff3b9b7a : 0xff4678b4;
                g.fill(left - 1, panelTop - 1, right + 1, panelBottom + 1, border);
                g.fill(left, panelTop, right, panelBottom, panelBg);
                g.fill(left, panelTop, right, panelTop + 2, accent);
            } else if (style == SeatLobbyStyle.CURRENT) {
                g.fill(left, panelTop, right, panelBottom, style.surface.panel());
            } else {
                style.drawPanel(g, left, panelTop, right, panelBottom, y);
            }
            int titleX = expandedSeats() ? x + (seatButtonHeight - font.lineHeight) / 2 + 1 : x;
            g.drawString(font, title, titleX, titleY, 0xffffffff, false);
            if (c.page == SEAT && !inRoom()) {
                g.drawString(font, Component.translatable("salasasa.ui.player_group"),
                        titleX, titleY + font.lineHeight + SEAT_TITLE_GAP, 0xffffffff, false);
            }
            if (c.page == RULES && !c.online) {
                String badge = c.choosingLocalMode ? tr("salasasa.ui.choose_local_mode") : tr(isLocalCasual() ? "salasasa.mode.casual" : "salasasa.mode.competitive");
                int badgeCol = c.choosingLocalMode ? 0xffbecdc8 : (isLocalCasual() ? 0xff70ebb4 : 0xffffc468);
                g.drawString(font, badge, x + w - font.width(badge), titleY, badgeCol, false);
            }
            if (c.page == LOGIN || c.page == REGISTER) {
                String endpoint = font.plainSubstrByWidth(destination(), Math.max(0, w - font.width(title) - 8));
                g.drawString(font, endpoint, x + w - font.width(endpoint), y - 15, 0xffbecdc8, false);
            }
            if (c.page == ROOMS) roomBrowser.render(g, font);
            if (c.page == RULES && !c.choosingLocalMode) {
                rulePicker.render(g, font);
                ruleGrid.render(g, font);
            }
            if (inRoom()) waitingRoom.render(g, font);
            else if (c.page == SEAT) seatLobby.render(g, font);
            if (c.page == SEAT && !c.spectator) renderLeaveHint(g);
            if (c.page == LOGIN && accountForm.isSignedInView()) {
                g.fill(x, y + 6, x + w, y + 58, 0x55101c22);
                g.drawString(font, tr("salasasa.ui.signed_in_as", c.accountLabel(), c.userId), x + 8, y + 14, 0xffffd479, false);
                var env = c.environment();
                String svc = env.isLocal() ? tr("salasasa.ui.local_service") : env.isCustom() ? tr("salasasa.ui.custom_server") : tr("salasasa.ui.remote_service");
                g.drawString(font, tr("salasasa.ui.current_service", svc, destination()), x + 8, y + 34, 0xff9ee8ff, false);
            } else if (c.page == LOGIN || c.page == REGISTER) {
                boolean customMode = c.customServerSelected && !c.accountEnvironmentFixed();
                List<String> fields = new ArrayList<>();
                if (customMode) fields.add(tr("salasasa.account.server_domain"));
                if (c.page == LOGIN) {
                    fields.add(tr("salasasa.ui.username"));
                    fields.add(tr("salasasa.ui.password"));
                } else {
                    fields.add(tr("salasasa.ui.email"));
                    fields.add(tr("salasasa.ui.username"));
                    fields.add(tr("salasasa.ui.password"));
                    fields.add(tr("salasasa.ui.confirm_password"));
                }
                for (int i = 0; i < fields.size(); i++)
                    g.drawString(font, fields.get(i), x + 2, y + (i + 1) * 22 + 5, 0xffc9d5d4, false);
                if (!accountForm.formError.isEmpty()) {
                    int extraRow = customMode ? 1 : 0;
                    int errY = c.page == REGISTER ? (y + 22 * (6 + extraRow) - 2) : (y + 22 * (3 + extraRow) - 2);
                    g.drawString(font, font.plainSubstrByWidth(accountForm.formError, w - 4), x + 2, errY, 0xffff7b7b, false);
                }
            }
            for (int i = 0; i < labels.size(); i++) {
                String label = labels.get(i);
                g.drawString(font, label, x + 3, y + i * 22 + 5, 0xfff3ebdc, false);
            }
        }
        boolean noticeOpen = remoteLobbyNoticeOpen();
        boolean updateOpen = updateNoticeOpen();
        boolean modalOpen = updateOpen || rejoinDialogOpen() || noticeOpen;
        super.render(g, modalOpen ? -1 : mx, modalOpen ? -1 : my, t);
        if (!modalOpen) choices.render(g, mx, my, t);
        if (c.page == GAME && !stickerPicker.open()) c.board.renderHints(g, font, width, height, mx, my);
        if (!c.message.isBlank())
            g.drawString(
                    font,
                    font.plainSubstrByWidth(PlatformText.statusLine(c.message).getString(), width - 14),
                    7,
                    height - 10,
                    0xffffdb99,
                    true);
        if (noticeOpen) renderRemoteLobbyNotice(g, mx, my, t);
        if (rejoinDialogOpen()) renderRejoinDialog(g, mx, my, t);
        if (updateOpen) renderUpdateNotice(g, mx, my, t);
    }

    private void renderLeaveHint(GuiGraphics graphics) {
        graphics.drawString(font, tr("salasasa.ui.leave_hint"), 6, height - 36, 0xcce4ede9, true);
    }
}
