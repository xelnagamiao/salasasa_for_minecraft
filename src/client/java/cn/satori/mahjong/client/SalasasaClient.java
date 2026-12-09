package cn.satori.mahjong.client;

import static cn.salasasa.platform.PlatformText.tr;

import cn.salasasa.platform.*;
import cn.satori.mahjong.*;

import com.google.gson.*;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

import java.net.URI;
import java.util.concurrent.TimeUnit;

final class SalasasaClient {
    enum Page {
        QUEUE,
        SEAT,
        LOGIN,
        REGISTER,
        ROOMS,
        ROOM,
        RULES,
        GAME
    }

    enum LobbyTab {
        ROOMS,
        MATCH,
        WATCH,
        FRIENDS,
        RECORDS
    }

    static final SalasasaClient INSTANCE = new SalasasaClient();
    final Minecraft mc = Minecraft.getInstance();
    BlockPos pos;
    JsonObject seat = new JsonObject(), room = new JsonObject(), settings = new JsonObject();
    JsonArray rooms = new JsonArray();
    String message = "", preset = "beginner", length = "dongfeng";
    private String rejectedActionMessage = "";
    int userId, epoch, dismountedTicks;
    boolean supported = true, online, spectator, pending, choosingLocalMode;
    Page page = Page.SEAT;
    LobbyTab lobbyTab = LobbyTab.ROOMS;
    SeatLobbyLayout seatLayout = SeatLobbyLayout.UNDER;
    SeatLobbyStyle seatStyle = SeatLobbyStyle.CURRENT;
    SalasasaConnection socket;
    private record RoomJoin(String id, RoomPasswordScreen editor) {}
    private RoomJoin pendingRoomJoin;
    final PlayBoard board = new PlayBoard(this);
    final MixedSeatControls mixed = new MixedSeatControls(this);
    final TableTools tools = new TableTools(this);
    final LobbyLibrary library = new LobbyLibrary(this);
    final RankedLobby ranked = new RankedLobby(this);
    final RankedParty party = new RankedParty(this);
    private final ClientEnvironmentPreference preference =
            new ClientEnvironmentPreference(FabricLoader.getInstance().getConfigDir());
    private final AccountVault vault = new AccountVault(FabricLoader.getInstance().getConfigDir());
    private SalasasaEnvironment preferredEnvironment = preference.load();
    boolean customServerSelected = preferredEnvironment.isCustom();
    String customServerDraft = preferredEnvironment.isCustom() ? preferredEnvironment.displayHost() : "";
    private SalasasaEnvironment sessionEnvironment;
    private SalasasaEnvironment seatEnvironment;
    private String sessionName = "", storageNotice = "";
    private AccountVault.Saved candidate;
    private AccountVault.Saved sessionAccount;
    private AccountVault.Saved reconnectAccount;
    private String offeredGame = "", restoringGame = "";
    private int reconnectAttempts;
    private long reconnectAt, restoreDeadline;
    private boolean reconnectingGame, reconnectFailed;
    private URI credentialEndpoint;
    private boolean triedSeatAccount, editingAccount, seatStateReceived, mounted;
    boolean handedOffRoom;

    private URI endpoint() {
        return URI.create(System.getProperty("salasasa.endpoint",environment().gameEndpoint().toString()));
    }

    AccountVault.Saved savedAccount() {
        try { return vault.load(environment(),endpoint()).orElse(null); }
        catch (java.io.IOException | IllegalArgumentException ex) {
            storageNotice=tr("salasasa.ui.could_not_read_the_saved_account_sign_in_manually");
            if (page==Page.LOGIN) message=storageNotice;
            return null;
        }
    }

    String accountLabel() {
        if(userId>0) return sessionName.isBlank()?tr("salasasa.ui.manage_account"):sessionName;
        return pending?tr("salasasa.ui.signing_in"):tr("salasasa.ui.sign_in_online");
    }

    private boolean fixedSeatIdentity() {
        return handedOffRoom && (room.has("room_id") || board.active)
                || flag(seat,"bound") && (flag(seat,"playing") || flag(seat,"publishing"));
    }

    void openSeatAccount() {
        triedSeatAccount=true;
        editingAccount=true;
        openAccountPage(Page.LOGIN);
    }

    void signOut() {
        if (fixedSeatIdentity()) {
            message = tr("salasasa.ui.this_seat_is_linked_to_the_current_match_leave_the_table_to_switch_accounts");
            update();
            return;
        }
        // Keep saved credentials per environment (Remote/Local) so signing out never wipes username/password.
        triedSeatAccount = true;
        if (flag(seat, "bound") && !spectator) command("clearSeatAccount");
        resetConnection();
        editingAccount = false;
        message = "";
        if (online) command("offline");
        else show(Page.SEAT);
    }

    void closeAccountPage() {
        editingAccount=false;
        if(pending || userId==0 && socket!=null) resetConnection();
        mixed.cancelLogin();
        message="";
        if(online && userId>0) show(room.has("room_id")?Page.ROOM:Page.ROOMS);
        else if(online) command("offline");
        else show(Page.SEAT);
    }

    SalasasaEnvironment environment() {
        return seatEnvironment==null?preferredEnvironment:seatEnvironment;
    }

    boolean accountEnvironmentFixed() {
        return seatEnvironment!=null || fixedSeatIdentity();
    }

    String environmentLabel() {
        var env = environment();
        if (env.isLocal()) return tr("salasasa.ui.local_service");
        if (env.isCustom()) return tr("salasasa.ui.custom_server_host", env.displayHost());
        return tr("salasasa.ui.official_service");
    }

    void selectCustomMode() {
        if (accountEnvironmentFixed()) return;
        if (!customServerSelected) {
            if (flag(seat, "bound") && !spectator) command("clearSeatAccount");
            resetConnection();
            board.clear();
            customServerSelected = true;
            message = "";
            show(page);
        }
    }

    void selectEnvironment(SalasasaEnvironment selected) {
        if (accountEnvironmentFixed()) return;
        boolean changed = !java.util.Objects.equals(preferredEnvironment, selected)
                || customServerSelected != selected.isCustom();
        if (!changed) return;
        if(flag(seat,"bound") && !spectator) command("clearSeatAccount");
        resetConnection();
        board.clear();
        preferredEnvironment = selected;
        customServerSelected = selected.isCustom();
        if (selected.isCustom()) customServerDraft = selected.displayHost();
        message = "";
        try {
            preference.save(selected);
        } catch (java.io.IOException ex) {
            message = tr("salasasa.ui.switched_to") + environmentLabel() + tr("salasasa.ui.could_not_save_preference");
        }
        // New widgets discard credentials entered for the previous destination.
        show(page);
    }

    /** Apply a custom server environment right before authenticating without rebuilding the form. */
    void applyCustomEnvironmentForAuth(SalasasaEnvironment selected) {
        if (accountEnvironmentFixed()) return;
        if (!java.util.Objects.equals(preferredEnvironment, selected)) {
            if (flag(seat, "bound") && !spectator) command("clearSeatAccount");
            resetConnection();
            board.clear();
            preferredEnvironment = selected;
            try {
                preference.save(selected);
            } catch (java.io.IOException ignored) {}
        }
        customServerSelected = true;
        customServerDraft = selected.displayHost();
    }

    void openAccountPage(Page next) {
        if (socket != null && userId == 0) resetConnection();
        if(next==Page.LOGIN || next==Page.REGISTER) triedSeatAccount=true;
        message = "";
        show(next);
    }

    static String str(JsonObject o, String key, String fallback) {
        var value = o.get(key);
        return value == null || value.isJsonNull() ? fallback : value.getAsString();
    }

    static boolean flag(JsonObject o, String key) {
        return Boolean.parseBoolean(str(o, key, "false"));
    }

    private boolean remoteLobbyWelcomed;

    boolean needsRemoteLobbyNotice() {
        return page == Page.ROOMS && online && userId > 0 && !environment().isLocal() && !remoteLobbyWelcomed;
    }

    void acknowledgeRemoteLobbyNotice() {
        remoteLobbyWelcomed = true;
    }

    void show(Page next) {
        page = next;
        mc.setScreen(new SalasasaScreen(this));
    }

    void openLeaveConfirm() {
        page = Page.GAME;
        var screen = new SalasasaScreen(this);
        screen.openLeaveConfirm();
        mc.setScreen(screen);
    }

    void update() {
        if (mc.screen instanceof SalasasaScreen screen) screen.refresh();
        else if (tools.visible()) tools.refresh();
    }

    void accept(HostedPackets.State packet, JsonObject j) {
        if (mc.level == null || !mc.level.dimension().equals(packet.dimension())) return;
        String type = j.get("salasasa").getAsString();
        if (type.equals("worldView")) {
            if (j.has("body") && j.get("body").isJsonObject()) {
                WorldLocalBoards.accept(packet.dimension(), packet.pos(), j.getAsJsonObject("body"));
            }
            return;
        }
        if (type.equals("worldViewClear")) {
            WorldLocalBoards.clear(packet.dimension(), packet.pos());
            return;
        }
        if (type.equals("worldHover")) {
            WorldLocalBoards.hover(packet.dimension(), packet.pos(), j.getAsJsonObject("body"));
            return;
        }
        if (type.equals("worldCall")) {
            WorldLocalBoards.announce(packet.dimension(), packet.pos(), j.getAsJsonObject("body"));
            return;
        }
        if (type.equals("handRevealPrompt")) {
            var body = j.getAsJsonObject("body");
            confirmHandReveal(accept -> {
                if (mc.level == null || !mc.level.dimension().equals(packet.dimension())) return;
                var answer = new JsonObject();
                answer.addProperty("kind", "handRevealResponse");
                answer.addProperty("request_id", str(body, "request_id", ""));
                answer.addProperty("accept", accept);
                SatoriClient.sendHosted(new HostedPackets.Request(
                        packet.dimension(), packet.pos(), false, answer.toString()));
            });
            return;
        }
        if (type.equals("outsideChairBotMenu")) {
            if (mc.player != null && !mc.player.isPassenger() && mc.screen == null) {
                mc.setScreen(new OutsideChairBotScreen(packet.dimension(), packet.pos(), j.getAsJsonObject("body")));
            }
            return;
        }
        boolean changed = !packet.pos().equals(pos);
        if (type.equals("roomHandoff") && changed) return;
        if (handedOffRoom) {
            if (!type.equals("seat") || !packet.open()) return;
            if (fixedSeatIdentity()) {
                ClientPlayNetworking.send(new TablePackets.Leave());
                return;
            }
            detachTable();
        }
        if (changed && pos != null)
            detachTable();
        pos = packet.pos();
        var body = j.get("body");
        switch (type) {
            case "seat" -> {
                seat = body.getAsJsonObject();
                seatStateReceived = true;
                seatEnvironment=SalasasaEnvironment.fromId(str(seat,"tableEnvironment","")).orElse(null);
                boolean was = online;
                online = flag(seat, "remote");
                // If sitting down at a freshly placed or non-playing local table (even at the same coordinates),
                // clear any stale board/game state left over from a destroyed table.
                if (packet.open() && !online && !flag(seat, "playing") && board.active) {
                    board.clear();
                    tools.clearGame();
                }
                if ((packet.open() || changed) && board.active) show(Page.GAME);
                else if (packet.open() || changed)
                    show(online ? (userId == 0 && savedAccount()==null ? Page.LOGIN : userId==0?Page.SEAT:Page.ROOMS) : Page.SEAT);
                else if (!was && online) {
                    show(userId == 0 ? Page.LOGIN : Page.ROOMS);
                    if (userId != 0 && flag(seat,"personalLobby")) {
                        send(SalasasaProtocol.rooms());
                        if (!flag(seat,"bound")) command("seatLogin");
                    }
                }
                else if (was && !online) {
                    if (userId == 0 || spectator || board.active) resetConnection();
                    else if (page == Page.QUEUE) send(SalasasaProtocol.cancelRanked());
                    else if (room.has("room_id") && !flag(room,"is_game_running"))
                        send(SalasasaProtocol.leave(str(room,"room_id","")));
                    room = new JsonObject();
                    show(Page.SEAT);
                } else if (page == Page.SEAT) update();
            }
            case "roomHandoff" -> {
                if (userId == 0 || sessionEnvironment == null) return;
                handedOffRoom = true;
                online = true;
                mounted = false;
                pos = null;
                seat = new JsonObject();
                seatStateReceived = false;
                editingAccount = false;
                mixed.reset();
                SeatedCamera.leave();
                var receipt = body.getAsJsonObject();
                if (room.has("instance_id") && str(room, "instance_id", "").equals(str(receipt, "instance_id", ""))) {
                    if (!board.active) show(Page.ROOM);
                } else {
                    room = new JsonObject();
                    send(SalasasaProtocol.syncMyRoom());
                    show(Page.ROOMS);
                }
            }
            case "bindSeat" -> mixed.begin(body.getAsJsonObject());
            case "boundSeat" -> {
                if(userId==0) break;
                message=storageNotice;
                mixed.bound();
            }
            case "game" -> {
                spectator = false;
                onGame(body.getAsJsonObject());
            }
            case "localRoomConfigured" -> {
                if (page == Page.RULES && !online) {
                    message = "";
                    show(Page.SEAT);
                }
            }
            case "error" -> message = PlatformText.notice(body.getAsString()).getString();
            case "notice" -> {
                var notice = body.getAsJsonObject();
                message =
                        str(
                                notice,
                                "reason",
                                str(notice, "error", str(notice, "message", tr("salasasa.ui.the_local_match_has_ended"))));
                message = PlatformText.notice(message).getString();
                if ("rejected".equals(str(notice, "event", ""))) rejectedActionMessage = message;
                if ("failed".equals(str(notice, "event", ""))) {
                    board.clear();
                    show(Page.SEAT);
                }
            }
        }
    }

    void local(String kind, JsonObject data) {
        if (mc.level == null || pos == null) return;
        var json = data.deepCopy();
        json.addProperty("kind", kind);
        SatoriClient.sendHosted(
                new HostedPackets.Request(mc.level.dimension(), pos, false, json.toString()));
    }

    void command(String kind) {
        local(kind, new JsonObject());
    }

    void endSpectating() {
        if (socket != null) send(SalasasaProtocol.exitSpectator());
        reset();
        mc.setScreen(null);
    }

    void authenticate(JsonObject credentials) {
        if (pending) return;
        String name=str(credentials,"username","");
        if (userId > 0 && "login".equals(str(credentials,"type","")) && java.util.Objects.equals(sessionEnvironment, environment())
                && sessionName.equalsIgnoreCase(name)) {
            var saved = savedAccount();
            if (saved != null && saved.name().equalsIgnoreCase(name)
                    && saved.password().equals(str(credentials,"password",""))) {
                closeAccountPage();
                return;
            }
        }
        if(userId>0 && !sessionName.equalsIgnoreCase(name) && fixedSeatIdentity()) {
            message=tr("salasasa.ui.this_seat_is_linked_to_the_current_match_leave_the_table_to_switch_accounts");
            return;
        }
        if(userId>0 && !sessionName.equalsIgnoreCase(name) && flag(seat,"bound") && !spectator)
            command("clearSeatAccount");
        authenticate(credentials,false);
    }

    private void authenticate(JsonObject credentials, boolean automatic) {
        authenticate(credentials, automatic, false);
    }

    private void authenticate(JsonObject credentials, boolean automatic, boolean recovering) {
        if (recovering) resetSocket();
        else resetConnection();
        int current = epoch;
        SalasasaEnvironment selected = environment();
        try {
            credentialEndpoint = endpoint();
            sessionAccount = new AccountVault.Saved(str(credentials, "username", ""), str(credentials, "password", ""));
            candidate = automatic ? null : sessionAccount;
            socket = new SalasasaConnection(
                        credentialEndpoint,
                        mc::execute,
                        j -> {
                            if (current == epoch) receive(j);
                        },
                        why -> { if (current == epoch) platformDisconnected(why, automatic); });
        } catch (IllegalArgumentException ex) {
            candidate=null;
            message = tr("salasasa.ui.invalid_salasasa_address_in_launch_options");
            return;
        }
        sessionEnvironment = selected;
        pending = true;
        message = "";
        var connection = socket;
        connection
                .connect()
                .thenCompose(v -> connection.send(credentials))
                .exceptionally(
                        ex -> {
                            mc.execute(
                                    () -> {
                                        if (current == epoch && socket == connection) {
                                            platformDisconnected(tr("salasasa.rejoin.connection_failed"), automatic);
                                        }
                                    });
                            return null;
                        });
    }

    private void platformDisconnected(String reason, boolean automatic) {
        if (!reconnectingGame && online && !spectator && board.active && !board.finished()) {
            reconnectingGame = true;
            restoringGame = board.id;
            reconnectAccount = sessionAccount;
            reconnectAttempts = 0;
        }
        finishRoomJoin(pendingRoomJoin, reason);
        resetSocket();
        offeredGame = "";
        restoreDeadline = 0;
        if (reconnectingGame) {
            scheduleReconnect();
            if (mc.screen instanceof SalasasaScreen || tools.visible()) show(Page.GAME);
            return;
        }
        restoringGame = "";
        if (online || spectator) board.clear();
        spectator = false;
        message = environmentLabel() + " · " + PlatformText.notice(reason).getString();
        if (!automatic && (pos != null || handedOffRoom) && online && page != Page.LOGIN && page != Page.REGISTER)
            show(Page.LOGIN);
        else update();
    }

    private void scheduleReconnect() {
        reconnectFailed = reconnectAccount == null || reconnectAttempts >= 3;
        reconnectAt = reconnectFailed ? 0 : System.nanoTime()
                + TimeUnit.SECONDS.toNanos(1L << reconnectAttempts);
    }

    boolean reconnectingGame() { return reconnectingGame; }
    boolean reconnectFailed() { return reconnectFailed; }
    boolean returnInProgress() { return !restoringGame.isEmpty(); }
    boolean hasReturnOffer() {
        return userId != 0 && !offeredGame.isEmpty() && !spectator && !board.active
                && !flag(seat, "playing") && !flag(seat, "publishing");
    }
    void returnToMatch() {
        if (!hasReturnOffer() || returnInProgress()) return;
        restoringGame = offeredGame;
        requestRestore();
        update();
    }

    String returnOfferId() { return hasReturnOffer() ? offeredGame : ""; }

    void abandonOfferedMatch(String game) {
        if (game.isEmpty() || !game.equals(returnOfferId()) || returnInProgress()) return;
        offeredGame = "";
        send(SalasasaProtocol.reconnect(false));
        send(SalasasaProtocol.syncMyRoom());
        update();
    }

    void retryRejoin() {
        if (!reconnectingGame || !reconnectFailed) return;
        reconnectAttempts = 0;
        scheduleReconnect();
        update();
    }

    private void requestRestore() {
        restoreDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
        send(SalasasaProtocol.resyncGame(restoringGame));
    }

    private void tickRejoin() {
        long now = System.nanoTime();
        if (reconnectAt != 0 && now - reconnectAt >= 0) {
            reconnectAt = 0;
            reconnectAttempts++;
            var account = reconnectAccount;
            authenticate(SalasasaProtocol.login(account.name(), account.password()), true, true);
            restoreDeadline = now + TimeUnit.SECONDS.toNanos(15);
        } else if (restoreDeadline != 0 && now - restoreDeadline >= 0) {
            restoreDeadline = 0;
            if (reconnectingGame) platformDisconnected(tr("salasasa.rejoin.connection_failed"), true);
            else {
                restoringGame = "";
                message = tr("salasasa.rejoin.connection_failed");
                update();
            }
        }
    }

    private void clearRejoin() {
        offeredGame = restoringGame = "";
        reconnectAt = restoreDeadline = 0;
        reconnectAttempts = 0;
        reconnectAccount = null;
        reconnectingGame = reconnectFailed = false;
    }

    private void finishRejoin(JsonObject snapshot) {
        boolean freeSeat = !online && pos != null;
        board.clear();
        tools.clearGame();
        clearRejoin();
        if (freeSeat) {
            ClientPlayNetworking.send(new TablePackets.Leave());
            handedOffRoom = true;
            online = true;
            mounted = false;
            pos = null;
            seat = new JsonObject();
            seatStateReceived = false;
            editingAccount = false;
            mixed.reset();
            SeatedCamera.leave();
        }
        message = "";
        onGame(snapshot);
        send(SalasasaProtocol.syncMyRoom());
    }

    private void closeRejoin(String game) {
        if (game.isEmpty()) return;
        if (game.equals(offeredGame)) offeredGame = "";
        if (game.equals(restoringGame) || online && !spectator && board.active
                && !board.finished() && game.equals(board.id)) {
            boolean gameVisible = page == Page.GAME;
            clearRejoin();
            if (gameVisible) {
                tools.clearGame();
                board.clear();
                show(room.has("room_id") ? Page.ROOM : Page.ROOMS);
                if (!room.has("room_id")) send(SalasasaProtocol.rooms());
                message = tr("salasasa.rejoin.unavailable");
            }
        }
        update();
    }

    boolean waitingForRoomJoin() { return pendingRoomJoin != null; }

    String roomJoinStatus(RoomPasswordScreen editor) {
        return tr(pendingRoomJoin.editor == editor ? "salasasa.rooms.join_pending" : "salasasa.rooms.previous_join_pending");
    }

    void joinRoom(String id, String password, RoomPasswordScreen editor) {
        if (waitingForRoomJoin()) {
            if (editor == null) message = tr("salasasa.rooms.previous_join_pending");
            return;
        }
        var request = new RoomJoin(id, editor);
        pendingRoomJoin = request;
        if (editor != null) editor.refreshJoin();
        send(SalasasaProtocol.join(id, password), request);
    }

    private void finishRoomJoin(RoomJoin request, String failure) {
        if (request == null || request != pendingRoomJoin) return;
        pendingRoomJoin = null;
        if (mc.screen instanceof RoomPasswordScreen visible) {
            if (visible == request.editor && failure != null) visible.failed(failure);
            else visible.refreshJoin();
        }
    }

    void send(JsonObject j) { send(j, null); }

    private void send(JsonObject j, RoomJoin join) {
        int current = epoch;
        if (socket == null) {
            if (join != null) sendFailed(join);
            return;
        }
        socket.send(j).exceptionally(ex -> {
            mc.execute(() -> {
                if (current == epoch && (join == null || join == pendingRoomJoin)) sendFailed(join);
            });
            return null;
        });
    }

    private void sendFailed(RoomJoin join) {
        message = tr("salasasa.ui.could_not_send_the_message_check_the") + environmentLabel() + tr("salasasa.ui.connection");
        finishRoomJoin(join, message);
    }

    private void confirmHandReveal(java.util.function.Consumer<Boolean> answer) {
        if (mc.screen instanceof net.minecraft.client.gui.screens.ConfirmScreen) return;
        var parent = mc.screen;
        mc.setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(
                accepted -> {
                    mc.setScreen(parent);
                    answer.accept(accepted);
                },
                net.minecraft.network.chat.Component.translatable("salasasa.share.title"),
                net.minecraft.network.chat.Component.translatable("salasasa.share.body")));
    }

    void receive(JsonObject j) {
        if (pos == null && !handedOffRoom) return;
        if ("room/minecraft_reveal_prompt".equals(str(j, "type", ""))) {
            confirmHandReveal(accept -> {
                var answer = new JsonObject();
                answer.addProperty("type", "room/minecraft_reveal_response");
                answer.addProperty("request_id", str(j, "request_id", ""));
                answer.addProperty("accept", accept);
                send(answer);
            });
            return;
        }
        if(mixed.receive(j)) return;
        String type = str(j, "type", "");
        String game = str(j, "gamestate_id", "");
        String notification = str(j, "message", "");
        if ("message".equals(type) && "login_kickout".equals(notification)) {
            resetConnection();
            if (online || spectator) {
                board.clear();
                tools.clearGame();
                spectator = false;
                show(Page.LOGIN);
            }
            message = tr("salasasa.rejoin.signed_in_elsewhere");
            update();
            return;
        }
        if ("message".equals(type) && "reconnect_ask".equals(notification)) {
            if (userId != 0 && !spectator && !game.isEmpty() && !reconnectingGame
                    && (!board.active || !game.equals(board.id))) {
                offeredGame = game;
                update();
            }
            return;
        }
        if ("gamestate/closed".equals(type) && !spectator) {
            closeRejoin(game);
            return;
        }
        if (type.endsWith("/game_end") && !game.isEmpty() && game.equals(offeredGame)) {
            offeredGame = "";
            update();
        }
        if (returnInProgress() && type.startsWith("gamestate/")) {
            if (restoringGame.equals(game) && SalasasaProtocol.isGameSnapshot(j)) finishRejoin(j);
            return;
        }
        if(library.receive(j,type))return;
        if (party.receive(type, j)) {
            ranked.receive(type, j);
            return;
        }
        if(ranked.receive(type,j))return;
        if (type.equals("pong") || type.equals("ping")) return;
        // The platform returns an untagged error_message for a rejected join. Keep only one
        // outstanding join on this connection and deliver its failure to its original editor.
        boolean joinFailure = pendingRoomJoin != null && !flag(j, "success")
                && (type.equals("error_message") || type.equals("room/join_room") || type.equals("room/join_room_done"));
        String notice = j.has("message") ? PlatformText.notice(str(j, "message", "")).getString() : "";
        boolean isAlert = !flag(j, "success") || type.equals("error_message") || type.equals("tips");
        if (j.has("message") && isAlert && (!joinFailure || mc.screen == pendingRoomJoin.editor
                || pendingRoomJoin.editor == null && !(mc.screen instanceof RoomPasswordScreen)))
            message = notice;
        if (joinFailure) finishRoomJoin(pendingRoomJoin, notice);
        else if (pendingRoomJoin != null && flag(j,"success") && j.has("room_info")
                && (type.equals("room/join_room") || type.equals("room/join_room_done") || type.equals("room/refresh_room_info"))
                && pendingRoomJoin.id.equals(str(j.getAsJsonObject("room_info"),"room_id","")))
            finishRoomJoin(pendingRoomJoin, null);
        if (pending && !flag(j,"success") && (type.equals("tips") || type.equals("login"))) {
            pending=false;
            candidate=null;
            if (reconnectingGame) {
                reconnectAttempts = 3;
                platformDisconnected(notice, true);
                return;
            }
            if(page==Page.SEAT) update();
        }
        if (tools.receive(j, type)) return;
        if (type.equals("login") && j.has("login_info")) {
            pending = false;
            var info=j.getAsJsonObject("login_info");
            userId = info.get("user_id").getAsInt();
            sessionName=str(info,"username","");
            ranked.setLoginInfo(info);
            send(SalasasaProtocol.partyStatus());
            message = "";
            storageNotice="";
            if(candidate!=null && credentialEndpoint!=null && sessionEnvironment!=null) {
                try { vault.save(sessionEnvironment,credentialEndpoint,candidate); }
                catch(java.io.IOException ex) { storageNotice=message=tr("salasasa.ui.signed_in_but_the_account_could_not_be_saved_securely"); }
            }
            candidate=null;
            editingAccount=false;
            if (reconnectingGame) {
                requestRestore();
                return;
            }
            if(mixed.loggedIn()) return;
            if (online) {
                show(Page.ROOMS);
                send(SalasasaProtocol.rooms());
                if (flag(seat,"personalLobby")) command("seatLogin");
            } else if(seatStateReceived) {
                command("seatLogin");
                if(page==Page.LOGIN || page==Page.REGISTER) show(Page.SEAT);
                else if(page==Page.SEAT) update();
            }
        } else if (type.equals("friend/realtime_ended") || type.equals("friend/realtime_kicked")) {
            if (spectator) {
                board.clear();
                spectator = false;
                show(online ? (room.has("room_id") ? Page.ROOM : Page.ROOMS) : Page.SEAT);
            }
        } else if (type.equals("match/join_queue_done") && online && flag(j, "success")) {
            show(Page.QUEUE);
        } else if (type.equals("match/leave_queue_done") && online && flag(j, "success")) {
            show(Page.ROOMS);
            send(SalasasaProtocol.rooms());
        } else if (j.has("room_list")) {
            rooms = j.getAsJsonArray("room_list");
            if (page == Page.ROOMS) update();
        } else if (j.has("room_info")) {
            String previous=str(room,"instance_id",str(room,"room_id",""));
            room = j.getAsJsonObject("room_info");
            boolean same=!previous.isEmpty() && previous.equals(str(room,"instance_id",str(room,"room_id","")));
            if (tools.visible()) tools.refresh();
            else if (same && page==Page.ROOM) update();
            else if (online && page != Page.GAME && !returnInProgress() && !editingAccount
                    && !flag(seat, "publishing")) show(Page.ROOM);
        } else if (type.equals("room/sync_not_in_room")) {
            room = new JsonObject();
            if (page == Page.ROOM) show(Page.ROOMS);
        } else if (type.contains("leave_room") && flag(j, "success")) {
            room = new JsonObject();
            if (online) {
                show(Page.ROOMS);
                send(SalasasaProtocol.rooms());
            }
        } else if (type.startsWith("gamestate/") && (online || spectator)) onGame(j);
    }

    void onGame(JsonObject j) {
        j = cn.salasasa.platform.RegionalGamePackets.forPresentation(j);
        var hongque = HongqueWire.object(j, "hongque_state");
        boolean hongqueSnapshot = hongque != null && hongque.has("players");
        if (board.active && !j.has("game_info") && !hongqueSnapshot && j.has("gamestate_id")
                && !board.id.equals(str(j,"gamestate_id",""))) return;
        if (str(j, "type", "").equals("gamestate/broadcast_sticker")) {
            if (library.table == null) board.receiveSticker(j);
            return;
        }
        if(library.table != null) {
            if(!j.has("game_info"))return;
            library.reset();
        }
        if (!rejectedActionMessage.isEmpty() && (j.has("game_info") || j.has("do_action_info")
                && TableTools.integer(j.getAsJsonObject("do_action_info"), "action_player", -1) == board.viewer
                && !flag(j.getAsJsonObject("do_action_info"), "is_claim"))) {
            if (message.equals(rejectedActionMessage)) message = "";
            rejectedActionMessage = "";
        }
        tools.game(j);
        board.accept(j);
        if (!board.active) return;
        if(ranked.open)ranked.reset();
        if (page != Page.GAME) show(Page.GAME);
        else if (tools.visible()) {
            if (j.has("vote_info") || j.has("game_info") || j.has("hongque_state")
                    || j.has("show_result_info") || j.has("game_end_info")) tools.refresh();
        }
        else update();
    }

    void action(JsonObject packet) {
        if (spectator || library.table != null || returnInProgress()) return;
        if (online) send(packet);
        else {
            var wrap = new JsonObject();
            wrap.add("packet", packet);
            local("action", wrap);
        }
    }

    JsonObject defaults() {
        return LobbyRules.defaults(preset, length);
    }

    void tick() {
        tickRejoin();
        tools.tick();
        if (handedOffRoom) {
            if (!returnInProgress()) board.tickQuickActions();
            if (page == Page.GAME && board.active && !board.finished() && mc.screen == null)
                show(Page.GAME);
            return;
        }
        if (pos == null) return;
        boolean present =
                mc.player != null
                        && mc.level != null
                        && mc.player.getVehicle() instanceof TableSeatEntity seat
                        && seat.center().equals(pos);
        if (present) {
            if (!returnInProgress()) board.tickQuickActions();
            dismountedTicks = 0;
            mounted=!spectator;
            // Closing Minecraft's ESC PauseScreen returns directly to the match UI instead of hiding it.
            if (!spectator && page == Page.GAME && board.active && !board.finished() && mc.screen == null) {
                mc.setScreen(new SalasasaScreen(this));
            }
            if(!spectator && seatStateReceived && !triedSeatAccount && !editingAccount) {
                triedSeatAccount=true;
                if(userId==0 && !pending) {
                    var saved=savedAccount();
                    if(saved!=null) authenticate(SalasasaProtocol.login(saved.name(),saved.password()),true);
                }
            }
            return;
        }
        if (mounted || ++dismountedTicks > 10) {
            if (mc.screen instanceof SalasasaScreen || mc.screen instanceof RoomPasswordScreen || tools.visible()) mc.setScreen(null);
            detachTable();
        }
    }

    void resetConnection() {
        resetSocket();
        clearRejoin();
        party.reset();
        room = new JsonObject();
        rooms = new JsonArray();
    }

    private void resetSocket() {
        finishRoomJoin(pendingRoomJoin, null);
        library.reset();
        ranked.reset();
        ++epoch;
        tools.clearSession();
        if (socket != null) socket.close();
        socket = null;
        sessionEnvironment = null;
        sessionName = "";
        sessionAccount = null;
        candidate=null;
        credentialEndpoint=null;
        userId = 0;
        pending = false;
    }

    void reset() {
        remoteLobbyWelcomed = false;
        detachTable();
    }

    void detachTable() {
        handedOffRoom = false;
        rejectedActionMessage = "";
        resetConnection();
        mixed.reset();
        tools.clearGame();
        seat=new JsonObject();
        seatStateReceived=false;
        mounted=false;
        triedSeatAccount=false;
        editingAccount=false;
        storageNotice="";
        pos = null;
        online = false;
        spectator = false;
        supported = true;
        seatEnvironment = null;
        dismountedTicks = 0;
        choosingLocalMode = false;
        page = Page.SEAT;
        message = "";
        board.clear();
    }
}
