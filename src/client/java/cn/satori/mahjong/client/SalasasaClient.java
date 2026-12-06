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

final class SalasasaClient {
    enum Page {
        QUEUE,
        RECONNECT,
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

    void show(Page next) {
        page = next;
        var lobby = new SalasasaScreen(this);
        if (next == Page.ROOMS && online && userId > 0 && !environment().isLocal() && !remoteLobbyWelcomed) {
            remoteLobbyWelcomed = true;
            mc.setScreen(new net.minecraft.client.gui.screens.AlertScreen(
                    () -> mc.setScreen(lobby),
                    net.minecraft.network.chat.Component.translatable("salasasa.remote_lobby.welcome_title"),
                    net.minecraft.network.chat.Component.translatable("salasasa.remote_lobby.welcome_text"),
                    net.minecraft.network.chat.Component.translatable("gui.ok"), false));
        } else mc.setScreen(lobby);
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
                    var request = new JsonObject();
                    request.addProperty("type", "room/sync_my_room");
                    send(request);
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
        resetConnection();
        int current = epoch;
        SalasasaEnvironment selected = environment();
        try {
            URI endpoint = endpoint();
            credentialEndpoint=endpoint;
            candidate=automatic?null:new AccountVault.Saved(str(credentials,"username",""),str(credentials,"password",""));
            socket = new SalasasaConnection(
                        endpoint,
                        mc::execute,
                        j -> {
                            if (current == epoch) receive(j);
                        },
                        why -> {
                            if (current == epoch) {
                                ++epoch;
                                boolean lostOnlineGame = board.active && (online || spectator);
                                // Local rules and the private MC seat connection outlive the optional platform login.
                                if (online || spectator) board.clear();
                                spectator = false;
                                tools.clearSession();
                                pending = false;
                                userId = 0;
                                sessionName = "";
                                candidate = null;
                                sessionEnvironment = null;
                                finishRoomJoin(pendingRoomJoin, why);
                                socket = null;
                                library.reset();
                                ranked.reset();
                                message = environmentLabel() + " · " + PlatformText.notice(why).getString();
                                if ((!automatic || lostOnlineGame) && pos != null && (online || spectator) && page != Page.LOGIN && page != Page.REGISTER)
                                    show(Page.LOGIN);
                                else if(page==Page.SEAT || page==Page.GAME) update();
                            }
                        });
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
                                            pending = false;
                                            message = environmentLabel() + tr("salasasa.ui.connection_or_sign_in_failed");
                                        }
                                    });
                            return null;
                        });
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
        } else if (str(j, "message", "").equals("reconnect_ask") && online && !spectator) {
            show(Page.RECONNECT);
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
            else if (online && page != Page.GAME && !editingAccount && !flag(seat, "publishing")) show(Page.ROOM);
        } else if (type.contains("leave_room") && flag(j, "success")) {
            room = new JsonObject();
            if (online) {
                show(Page.ROOMS);
                send(SalasasaProtocol.rooms());
            }
        } else if (type.startsWith("gamestate/") && (online || spectator)) onGame(j);
    }

    void onGame(JsonObject j) {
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
        if (spectator || library.table != null) return;
        if (online) send(packet);
        else {
            var wrap = new JsonObject();
            wrap.add("packet", packet);
            local("action", wrap);
        }
    }

    JsonObject defaults() {
        if (LobbyRules.isSichuanPreset(preset)) return LobbyRules.createSichuan("Minecraft", preset);
        return preset.equals("majsoul") || preset.equals("tenhou")
                ? LobbyRules.createRiichi("Minecraft", preset)
                : LobbyRules.createGuobiao("Minecraft", preset, length);
    }

    void tick() {
        tools.tick();
        if (handedOffRoom) {
            board.tickQuickActions();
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
            board.tickQuickActions();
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
        finishRoomJoin(pendingRoomJoin, null);
        library.reset();
        ranked.reset();
        party.reset();
        ++epoch;
        tools.clearSession();
        if (socket != null) socket.close();
        socket = null;
        sessionEnvironment = null;
        sessionName = "";
        candidate=null;
        credentialEndpoint=null;
        userId = 0;
        pending = false;
        room = new JsonObject();
        rooms = new JsonArray();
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
