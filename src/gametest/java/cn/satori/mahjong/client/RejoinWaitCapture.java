package cn.satori.mahjong.client;

import com.google.gson.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.BiConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;

/** Seed 92995 deals North a closed six-pair hand waiting only for 2m. All packets use real LAN sockets. */
final class RejoinWaitCapture {
    private static final Gson JSON=new Gson();
    private static final int NORTH=3;
    private final int peer;
    private final Path output;
    private final BiConsumer<Minecraft,String> photo;
    private final boolean rejoined;
    private String game="", cutEvent="";
    private String frameStage="";
    private long steadySince;
    private List<Integer> expectedHand;
    private int ticks, stable, privateDraw;
    private boolean submitted;

    RejoinWaitCapture(int peer,Path output,BiConsumer<Minecraft,String> photo){
        this.peer=peer;this.output=output;this.photo=photo;
        rejoined=peer==2&&has("peer2-rejoin");
    }
    private boolean has(String file){return Files.isRegularFile(output.resolve(file));}
    private void write(String file,String value){
        try{Files.writeString(output.resolve(file),value);}catch(IOException ex){throw new UncheckedIOException(ex);}
    }
    private static Object field(Object owner,String name){
        try{var f=owner.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(owner);}
        catch(ReflectiveOperationException ex){throw new AssertionError(ex);}
    }
    @SuppressWarnings("unchecked")
    private static List<Integer> order(PlayBoard board,Object own){
        try{var m=PlayBoard.class.getDeclaredMethod("displayOrder",own.getClass());m.setAccessible(true);return (List<Integer>)m.invoke(board,own);}
        catch(ReflectiveOperationException ex){throw new AssertionError(ex);}
    }
    void packet(PlayBoard board,JsonObject packet){
        game=board.id;
        var info=packet.getAsJsonObject("game_info");
        if(info!=null)for(var item:info.getAsJsonArray("players_info")){
            var seat=item.getAsJsonObject();int at=seat.get("player_index").getAsInt();
            if(seat.has("hand_tiles")!=(at==board.viewer))throw new AssertionError("Private snapshot person "+at);
        }
        var ask=packet.getAsJsonObject("ask_hand_action_info");
        if(ask!=null && ask.has("local_hand_tiles")!=(ask.get("player_index").getAsInt()==board.viewer))
            throw new AssertionError("Private hand delivered to incorrect decision recipient");
        var action=packet.getAsJsonObject("do_action_info");
        if(action==null || action.has("is_claim"))return;
        int actor=action.get("action_player").getAsInt();
        var actions=action.getAsJsonArray("action_list").asList();
        if(actions.contains(new JsonPrimitive("deal_tile"))){
            if(action.has("deal_tile")!=(actor==board.viewer))throw new AssertionError("Draw recipient "+actor);
            if(has("wait-rejoined-2")) {
                if(actor==board.viewer)privateDraw=action.get("deal_tile").getAsInt();
                write("draw-audit-"+actor+"-"+peer,actor==board.viewer?"private draw":"face absent");
            }
        }
        if(actor==NORTH && actions.contains(new JsonPrimitive("cut")) && has("wait-chosen")){
            if(!cutEvent.isEmpty()) {
                if(!has("wait-auto-enabled") || !action.get("cut_class").getAsBoolean())
                    throw new AssertionError("Expected an automatic tsumogiri");
                if(peer==2 && action.get("cut_tile").getAsInt()!=privateDraw)
                    throw new AssertionError("Auto cut was not the tile just drawn");
                write("wait-auto-cut-"+peer,game+" "+action.get("action_tick")+" "+action.get("cut_tile"));
                return;
            }
            if(action.get("cut_tile").getAsInt()!=16 || action.get("cut_class").getAsBoolean())
                throw new AssertionError("Server accepted a different discard");
            cutEvent=game+" "+action.get("action_tick")+" "+action.get("cut_tile")+" "+action.get("cut_tile_index")+" "+action.get("local_hand_index");
            if(peer!=2)write("wait-cut-"+peer,cutEvent);
        }
    }
    @SuppressWarnings("unchecked")
    void drive(Minecraft mc,PlayBoard board){
        if(mc.player==null || mc.screen==null || ++ticks%3!=0)return;
        Object own=((Object[])field(board,"seats"))[board.viewer];
        List<Integer> hand=(List<Integer>)field(own,"hand");
        List<String> options=(List<String>)field(board,"options");
        var hints=(HandHints)field(board,"hints");
        var buttons=SalasasaClientCapture.buttons(mc);
        if(peer==2 && !has("wait-rejoined-2")){
            if(board.viewer!=NORTH || options.contains("cut") || hand.size()!=13)
                throw new AssertionError("Unexpected starting hand "+board.viewer+" "+hand+" "+options);
            if(!board.currentWaitVisible())return;
            if(++stable==1) {
                long window=mc.getWindow().handle();
                double x=CurrentWaitIndicator.centerX(mc.screen.width)*mc.getWindow().getScreenWidth()/(double)mc.screen.width;
                double y=CurrentWaitIndicator.centerY(mc.screen.height)*mc.getWindow().getScreenHeight()/(double)mc.screen.height;
                var callback=org.lwjgl.glfw.GLFW.glfwSetCursorPosCallback(window,null);
                if(callback!=null){org.lwjgl.glfw.GLFW.glfwSetCursorPosCallback(window,callback);callback.invoke(window,x,y);}
            }
            if(stable<5)return;
            var waits=hints.rows(0).asList().stream().map(v->v.getAsJsonObject().get("tile").getAsInt()).toList();
            if(!waits.equals(List.of(12)))throw new AssertionError("Unexpected natural wait "+waits);
            List<Integer> display=order(board,own).stream().map(hand::get).toList();
            var sorted=hand.stream().sorted(Comparator.comparingInt(PlayBoard::normal)).toList();
            if(!sorted.equals(display) || sorted.equals(hand))throw new AssertionError("Displayed order "+display);
            String stage=rejoined?"wait-rejoined":"wait-before";
            if(!settled(mc,board,stage))return;
            write(stage+"-2",JSON.toJson(List.of(game,hand,display,waits)));
            photo.accept(mc,stage);
            if(!rejoined) {write("peer2-rejoin",game);mc.stop();}
            return;
        }
        if(!has("wait-rejoined-2") || has("wait-auto-cut-"+peer))return;
        if(peer==2 && !cutEvent.isEmpty() && !has("wait-cut-2")){
            if(!hand.equals(expectedHand))throw new AssertionError("Wrong duplicate left in hand: "+hand+" expected "+expectedHand);
            if(hints.rows(0)==null || board.currentWaitVisible() || ++stable<10)return;
            if(!settled(mc,board,"wait-after-cut"))return;
            photo.accept(mc,"wait-after-cut");write("wait-cut-2",cutEvent);return;
        }
        if(!cutEvent.isEmpty()) {
            if(!has("wait-cut-2"))return;
            if(peer==2 && !has("wait-auto-enabled")){
                var button=buttons.stream().filter(b->b.active && b.getMessage().getString()
                        .contains(cn.salasasa.platform.PlatformText.tr("salasasa.auto.cut"))).findFirst().orElseThrow();
                SalasasaClientCapture.press(mc,button);
                if(!(boolean)field(board,"autoCut"))throw new AssertionError("Automatic tsumogiri toggle");
                write("wait-auto-enabled",game);return;
            }
            if(!has("wait-auto-enabled"))return;
            if(options.contains("pass") || options.contains("force_pass"))pass(mc,buttons);
            else if(peer!=2 && options.contains("cut"))cutDraw(mc,buttons);
            return;
        }
        if(submitted)return;
        if(peer==2 && options.contains("cut")){
            if(privateDraw<=0 || hand.size()!=14 || hand.getLast()!=privateDraw || !(boolean)field(own,"draw"))
                throw new AssertionError("Missing private separated draw");
            if(hints.rows(privateDraw)==null || ++stable<8)return;
            if(privateDraw==12 || board.currentWaitVisible())throw new AssertionError("Unexpected wait on nonwinning draw "+privateDraw);
            if(!settled(mc,board,"wait-draw"))return;
            var display=order(board,own);
            var targets=buttons.stream().filter(b->b.active && b.getMessage().getString().equals(PlayBoard.label(16)))
                    .sorted(Comparator.comparingInt(Button::getX)).toList();
            int slot=-1;
            for(int at=0;at<display.size();at++)if(hand.get(display.get(at))==16)slot=at;
            if(targets.size()!=2 || slot<0)throw new AssertionError("Duplicate buttons missing");
            expectedHand=new ArrayList<>(hand);int raw=display.get(slot);expectedHand.remove(raw);
            if(raw==slot)throw new AssertionError("Test requires a nontrivial display index");
            write("wait-chosen",game+" "+slot+" "+raw+" "+privateDraw);
            photo.accept(mc,"wait-draw");submitted=true;stable=0;
            SalasasaClientCapture.press(mc,targets.getLast());return;
        }
        if(has("wait-chosen"))return;
        if(options.contains("pass") || options.contains("force_pass")){
            pass(mc,buttons);
        }else if(peer!=2 && options.contains("cut")){
            cutDraw(mc,buttons);
        }
    }
    private static void pass(Minecraft mc,List<Button> buttons){
        buttons.stream().filter(b->b.active && List.of("过","跳过").contains(b.getMessage().getString())).findFirst()
                .ifPresent(b->SalasasaClientCapture.press(mc,b));
    }
    private static void cutDraw(Minecraft mc,List<Button> buttons){
        buttons.stream().filter(b->b.active&&b.getY()==mc.screen.height-24).max(Comparator.comparingInt(Button::getX))
                .ifPresent(b->SalasasaClientCapture.press(mc,b));
    }
    private boolean settled(Minecraft mc, PlayBoard board, String stage){
        var scene=board.scene();long now=scene.now();var center=scene.center(now);
        if(!frameStage.equals(stage) || scene.animating(now) || center==null
                || center.remaining()!=(int)field(board,"remaining")
                || !mc.levelRenderer.isSectionCompiledAndVisible(SalasasaClient.INSTANCE.pos)){
            frameStage=stage;steadySince=0;return false;
        }
        if(steadySince==0)steadySince=System.nanoTime();
        return System.nanoTime()-steadySince>=650_000_000L;
    }
}
