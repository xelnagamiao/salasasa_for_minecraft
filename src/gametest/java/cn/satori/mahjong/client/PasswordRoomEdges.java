package cn.satori.mahjong.client;

import cn.salasasa.platform.PlatformText;
import cn.salasasa.platform.SalasasaConnection;
import com.google.gson.*;
import java.net.URI;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.client.resources.language.I18n;
import org.lwjgl.glfw.GLFW;

import static cn.satori.mahjong.client.SalasasaClientCapture.*;

/** Drives the production browser and secret editor; the isolated socket records sends in order. */
final class PasswordRoomEdges {
    private static final String TARGET="Desk A", OTHER="Desk B", DRAFT="sample-only", RETRY="retry-only";
    private final SalasasaClient c=SalasasaClient.INSTANCE;
    private final List<JsonObject> joins=new CopyOnWriteArrayList<>();
    private final AtomicInteger barriers=new AtomicInteger();
    private int fence;
    private boolean lateReplyReceived;
    private static JsonObject packet(String type){
        var p=new JsonObject();p.addProperty("type",type);return p;
    }
    private static JsonObject desk(String id,String instance,String name){
        var r=new JsonObject();
        r.addProperty("room_id",id);r.addProperty("instance_id",instance);r.addProperty("room_name",name);
        r.addProperty("room_rule","guobiao");r.addProperty("has_password",true);return r;
    }
    private JsonObject record(JsonObject p){
        switch(p.get("type").getAsString()){
            case "room/join_room" -> joins.add(p.deepCopy());
            case "qa/order_barrier" -> barriers.incrementAndGet();
            case "qa/release_old_failure" -> {
                // The platform's wrong-password response carries neither a room ID nor a request ID.
                var error=packet("error_message");error.addProperty("success",false);error.addProperty("message","密码错误");
                return error;
            }
        }
        return packet("pong");
    }
    private void receive(JsonObject p){
        // The list-only fixture has no game world. Deliver its server response while attached.
        var prior=c.pos;
        try{c.pos=BlockPos.ZERO;c.receive(p);}finally{c.pos=prior;}
        if("error_message".equals(SalasasaClient.str(p,"type","")))lateReplyReceived=true;
    }
    private void list(JsonObject... rooms){
        var p=packet("room/get_room_list");var rows=new JsonArray();
        for(var room:rooms)rows.add(room);
        p.add("room_list",rows);receive(p);
    }
    private static SecretEditBox field(Minecraft mc){
        return mc.screen.children().stream().filter(SecretEditBox.class::isInstance).map(SecretEditBox.class::cast).findFirst().orElseThrow();
    }
    private static Button join(Minecraft mc){
        return buttons(mc).stream().filter(b->b.getMessage().getString().equals(I18n.get("salasasa.rooms.join"))).findFirst().orElseThrow();
    }
    private static String error(Minecraft mc){
        try{var e=RoomPasswordScreen.class.getDeclaredField("error");e.setAccessible(true);return (String)e.get(mc.screen);}
        catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    static void run(ClientGameTestContext ctx){new PasswordRoomEdges().check(ctx);}
    private void open(ClientGameTestContext ctx,String which){
        ctx.runOnClient(mc->{
            if(!(mc.screen instanceof SalasasaScreen) || c.page!=SalasasaClient.Page.ROOMS)c.show(SalasasaClient.Page.ROOMS);
            list(desk("A","one",TARGET),desk("B","two",OTHER));
            click(mc,which);
            if(!(mc.screen instanceof RoomPasswordScreen) || join(mc).active || !field(mc).getValue().isEmpty())
                throw new AssertionError("A newly opened password editor must be empty");
            field(mc).setValue(DRAFT);mc.screen.setFocused(field(mc));
        });
    }
    private void sent(ClientGameTestContext ctx,int expected){
        int sequence=++fence;
        ctx.runOnClient(mc->c.send(packet("qa/order_barrier")));
        ctx.waitFor(mc->barriers.get()>=sequence);
        if(joins.size()!=expected)throw new AssertionError("Expected "+expected+" joins, got "+joins.size());
    }
    private void wire(int ix,String id,String secret){
        JsonObject p=joins.get(ix);
        if(!p.get("room_id").getAsString().equals(id) || !p.get("password").getAsString().equals(secret))
            throw new AssertionError("Incorrect destination or password policy for join "+ix);
    }
    private void check(ClientGameTestContext ctx){
        try(var service=new CaptureRoomService(this::record)){
            ctx.runOnClient(mc->{
                c.online=true;c.supported=true;c.show(SalasasaClient.Page.ROOMS);
                c.socket=new SalasasaConnection(URI.create(service.uri()),mc::execute,this::receive,ignored->{});
                c.socket.connect().join();
            });
            if(Boolean.getBoolean("salasasa.captureLateRoomReply")){
                checkLateReply(ctx);
                return;
            }
            for(var change:List.of("removed","started","unsupported","replaced")){
                open(ctx,TARGET);
                ctx.runOnClient(mc->{
                    var a=desk("A","one",TARGET);var b=desk("B","two",OTHER);
                    switch(change){
                        case "removed" -> list(b);
                        case "started" -> {a.addProperty("is_game_running",true);list(b,a);}
                        case "unsupported" -> {a.addProperty("room_rule","changsha");list(b,a);}
                        case "replaced" -> {a.addProperty("instance_id","new-desk");list(b,a);}
                    }
                });
                ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);waitPage(ctx,SalasasaClient.Page.ROOMS);
                ctx.runOnClient(mc->{if(!c.message.equals(PlatformText.tr("salasasa.rooms.unavailable")))throw new AssertionError(change);});
                sent(ctx,0);
            }
            open(ctx,TARGET);ctx.runOnClient(mc->click(mc,I18n.get("gui.cancel")));waitPage(ctx,SalasasaClient.Page.ROOMS);sent(ctx,0);
            open(ctx,TARGET);ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);waitPage(ctx,SalasasaClient.Page.ROOMS);sent(ctx,0);
            open(ctx,TARGET);
            ctx.runOnClient(mc->{
                mc.getWindow().setWindowed(960,720);
                mc.options.guiScale().set(3);mc.resizeDisplay();
            });
            ctx.waitTicks(6);
            ctx.runOnClient(mc->{
                if(!field(mc).getValue().equals(DRAFT) || !join(mc).active)throw new AssertionError("GUI resize lost draft");
                var a=desk("A","one",TARGET);a.addProperty("has_password",false);
                list(desk("B","two",OTHER),a);
            });
            ctx.getInput().pressKey(GLFW.GLFW_KEY_KP_ENTER);
            sent(ctx,1);wire(0,"A","");
            ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
            ctx.getInput().pressKey(GLFW.GLFW_KEY_KP_ENTER);
            sent(ctx,1);
            ctx.runOnClient(mc->{
                if(join(mc).active)throw new AssertionError("In-flight join button active");
                var failure=packet("error_message");failure.addProperty("success",false);failure.addProperty("message","密码错误");receive(failure);
                if(!join(mc).active || !field(mc).getValue().equals(DRAFT) || !error(mc).equals(PlatformText.notice("密码错误").getString()))
                    throw new AssertionError("Failed request did not restore editor and its error");
            });
            ctx.waitTicks(3);ctx.takeScreenshot("password-send-failure");
            ctx.runOnClient(mc->{
                list(desk("B","two",OTHER),desk("A","one",TARGET));
                field(mc).setValue(RETRY);
            });
            ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
            sent(ctx,2);wire(1,"A",RETRY);
            ctx.runOnClient(mc->{if(!error(mc).isEmpty())throw new AssertionError("Old error on retry");});
            // End the accepted request before using the editor for a different room.
            ctx.runOnClient(mc->{
                var success=packet("room/join_room_done");success.addProperty("success",true);
                success.add("room_info",desk("A","one",TARGET));receive(success);
            });
            waitPage(ctx,SalasasaClient.Page.ROOM);
            open(ctx,OTHER);ctx.getInput().pressKey(GLFW.GLFW_KEY_KP_ENTER);
            sent(ctx,3);wire(2,"B",DRAFT);
            ctx.runOnClient(mc->{
                c.socket.close(); // A real failed write goes through SalasasaClient.send's async failure handler.
                var failure=packet("error_message");failure.addProperty("success",false);failure.addProperty("message","密码错误");receive(failure);
                field(mc).setValue(RETRY);
            });
            ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
            ctx.waitFor(mc->mc.screen instanceof RoomPasswordScreen && join(mc).active && !error(mc).isEmpty()
                    && error(mc).equals(c.message) && !error(mc).equals(PlatformText.notice("密码错误").getString()));
            ctx.waitTicks(2);ctx.takeScreenshot("password-transport-failure");
            System.out.println("PASSWORD_EDGE_PASS removed/started/unsupported/recycled/unlocked, resize, ENTER/KP_ENTER, cancel/Escape, duplicate, rejected and disconnected retry");
        }finally{ctx.runOnClient(mc->{if(c.socket!=null)c.socket.close();c.socket=null;c.online=false;});}
    }

    private void checkLateReply(ClientGameTestContext ctx){
        open(ctx,TARGET);
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
        sent(ctx,1);wire(0,"A",DRAFT);
        ctx.runOnClient(mc->click(mc,I18n.get("gui.cancel")));waitPage(ctx,SalasasaClient.Page.ROOMS);
        open(ctx,OTHER);
        ctx.runOnClient(mc->field(mc).setValue(RETRY));
        boolean allowedBeforeReply=ctx.computeOnClient(mc->join(mc).active);
        if(!allowedBeforeReply){ctx.waitTicks(2);ctx.takeScreenshot("previous-room-in-flight");}
        ctx.getInput().pressKey(GLFW.GLFW_KEY_KP_ENTER);
        sent(ctx,allowedBeforeReply ? 2 : 1);
        ctx.runOnClient(mc->c.send(packet("qa/release_old_failure")));
        ctx.waitFor(mc->lateReplyReceived);
        boolean reopened=ctx.computeOnClient(mc->join(mc).active && !error(mc).isEmpty());
        if(reopened){
            ctx.waitTicks(3);ctx.takeScreenshot("unrelated-room-error");
            ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
            sent(ctx,3);wire(1,"B",RETRY);wire(2,"B",RETRY);
            throw new AssertionError("A's delayed untagged rejection unlocked B; B's unchanged join was sent twice");
        }
        if(allowedBeforeReply)throw new AssertionError("Two indistinguishable concurrent room requests");
        ctx.runOnClient(mc->{if(!join(mc).active || !error(mc).isEmpty() || !field(mc).getValue().equals(RETRY))
            throw new AssertionError("Foreign reply changed room B's draft or displayed A's error");});
        ctx.waitTicks(2);ctx.takeScreenshot("new-room-can-submit");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_KP_ENTER);
        sent(ctx,2);wire(1,"B",RETRY);
        ctx.runOnClient(mc->{
            var tip=packet("tips");tip.addProperty("message","桌面提醒");receive(tip);
            if(join(mc).active)throw new AssertionError("An unrelated platform tip unlocked B");
            lateReplyReceived=false;c.send(packet("qa/release_old_failure"));
        });
        ctx.waitFor(mc->lateReplyReceived && join(mc).active && error(mc).equals(PlatformText.notice("密码错误").getString()));
        ctx.runOnClient(mc->click(mc,I18n.get("gui.cancel")));waitPage(ctx,SalasasaClient.Page.ROOMS);
        // Open rooms share the connection's request slot and never acquire a password.
        ctx.runOnClient(mc->{
            var a=desk("A","one",TARGET);a.addProperty("has_password",false);
            list(a,desk("B","two",OTHER));click(mc,TARGET);click(mc,TARGET);
        });
        sent(ctx,3);wire(2,"A","");
        open(ctx,OTHER);
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);sent(ctx,3);
        ctx.runOnClient(mc->{
            var ack=packet("room/refresh_room_info");ack.addProperty("success",true);
            ack.add("room_info",desk("A","one",TARGET));receive(ack);
        });
        waitPage(ctx,SalasasaClient.Page.ROOM);
        open(ctx,OTHER);ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);sent(ctx,4);wire(3,"B",DRAFT);
        ctx.runOnClient(mc->{
            c.resetConnection();
            if(!join(mc).active)throw new AssertionError("Session reset left the editor locked");
            list(desk("B","two",OTHER));
        });
        ctx.getInput().pressKey(GLFW.GLFW_KEY_KP_ENTER);
        ctx.waitFor(mc->join(mc).active && !error(mc).isEmpty());
        ctx.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);waitPage(ctx,SalasasaClient.Page.ROOMS);
        System.out.println("PASSWORD_EDGE_PASS late rejection, foreign tip, public join, reset, offline confirm and cancel");
    }
}
