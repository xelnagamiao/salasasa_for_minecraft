package cn.satori.mahjong.client;

import static cn.satori.mahjong.client.SalasasaClientCapture.*;
import com.google.gson.*;
import java.io.*;
import java.nio.file.*;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.narration.ScreenNarrationCollector;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;

/** Exercise the actual room widget with Fabric's native keyboard, mouse and wheel events. */
final class RoomRulesInputCapture {
    private final ClientGameTestContext ctx;
    private final JsonArray events = new JsonArray();
    private String size;

    private RoomRulesInputCapture(ClientGameTestContext ctx) { this.ctx=ctx; }

    static void run(ClientGameTestContext ctx) { new RoomRulesInputCapture(ctx).exercise(); }

    private void exercise() {
        var c=SalasasaClient.INSTANCE;
        ctx.runOnClient(mc -> click(mc,"设定游戏规则"));
        waitPage(ctx,SalasasaClient.Page.RULES);
        ctx.runOnClient(mc -> {
            selectRoomPreset(mc,"tenhou");
            click(mc,"创建房间");
        });
        ctx.waitFor(mc -> c.page==SalasasaClient.Page.SEAT && SalasasaClient.flag(c.seat,"created") && ready(mc));
        resize(960,720);
        check(log("zh-narration").get("narration").getAsString().contains("，"),"Chinese rule narration punctuation");
        shot("zh-room");
        var reload=ctx.computeOnClient(mc -> {
            mc.getLanguageManager().setSelected("en_us");
            mc.options.languageCode="en_us";
            return mc.reloadResourcePacks();
        });
        ctx.waitFor(mc -> reload.isDone() && mc.getOverlay()==null);
        reload.join();
        ctx.runOnClient(mc -> c.show(SalasasaClient.Page.SEAT));
        for (var dimensions:new int[][]{{960,720},{854,480}}) {
            resize(dimensions[0],dimensions[1]);
            ctx.runOnClient(mc -> c.show(SalasasaClient.Page.SEAT));
            ctx.waitFor(RoomRulesInputCapture::ready);
            checkFull();
            ctx.runOnClient(mc -> {
                // Deliberately sparse valid metadata to exercise the no-overflow presentation.
                c.room=new JsonObject();
                c.room.addProperty("room_rule","guobiao");
                c.room.addProperty("sub_rule","guobiao/standard");
                c.room.addProperty("room_name","Short configuration");
                c.room.addProperty("room_id","70001");
                c.room.addProperty("game_round",1);
                c.show(SalasasaClient.Page.ROOM);
            });
            ctx.waitFor(RoomRulesInputCapture::ready);
            var shortState=log("short-before");
            check(n(shortState,"maximum")==0 && !shortState.get("scrollbar").getAsBoolean(),"Unexpected short scroll range");
            pointer(.4,.5);
            ctx.getInput().scroll(-4);ctx.waitTicks(3);
            log("short-wheel");
            ctx.getInput().pressMouse(0);ctx.getInput().pressKey(GLFW.GLFW_KEY_END);ctx.waitTicks(2);
            check(n(log("short-end"),"offset")==0,"Short rule list moved");
            shot("short");
        }
    }

    private void resize(int w,int h) {
        size=w+"x"+h;
        ctx.runOnClient(mc -> {
            mc.options.guiScale().set(2);
            mc.getWindow().setWindowed(w,h);
            mc.resizeDisplay();
        });
        ctx.waitFor(mc -> mc.screen!=null && mc.getWindow().getWidth()==w && mc.getWindow().getHeight()==h);
        ctx.waitTicks(6);
    }

    private static boolean ready(Minecraft mc) {
        return mc.screen!=null && mc.screen.children().stream().anyMatch(RoomRulesList.class::isInstance);
    }

    private static RoomRulesList rules(Minecraft mc) {
        return mc.screen.children().stream().filter(RoomRulesList.class::isInstance).map(RoomRulesList.class::cast).findFirst().orElseThrow();
    }

    private void checkFull() {
        pointer(.45,.35);
        var start=log("before-focus");
        String narration=start.get("narration").getAsString();
        check(narration.contains(", ") && !narration.contains("，"),"English rule narration punctuation");
        check(n(start,"offset")==0 && n(start,"maximum")>n(start,"height"),"Tenhou detailed rules expected multiple pages");
        shot("before-focus");
        // Use Tab traversal to reach the scroll surface, not a direct setFocused() call.
        int tabs=0;
        while (!ctx.computeOnClient(mc -> mc.screen.getFocused()==rules(mc)) && tabs++<36) {
            ctx.getInput().pressKey(GLFW.GLFW_KEY_TAB);ctx.waitTicks(2);
        }
        var focused=log("tab-focus");
        check(focused.get("focused").getAsBoolean(),"Tab cannot reach room rules");
        shot("keyboard-focus");
        ctx.getInput().pressKey(GLFW.GLFW_KEY_TAB);ctx.waitTicks(2);
        check(!log("tab-away").get("focused").getAsBoolean(),"Tab cannot leave rules");
        pointer(.45,.35);ctx.getInput().pressMouse(0);ctx.waitTicks(2);
        check(log("click-focus").get("focused").getAsBoolean(),"Click cannot focus rules");
        ctx.getInput().scroll(-2);ctx.waitTicks(3);
        var wheel=log("wheel-down");
        check(n(wheel,"offset")>0,"Wheel down");
        ctx.getInput().scroll(1);ctx.waitTicks(3);
        check(n(log("wheel-up"),"offset")<n(wheel,"offset"),"Wheel up");
        var home=key("home",GLFW.GLFW_KEY_HOME);
        check(n(home,"offset")==0,"Home");
        double rate=n(key("down",GLFW.GLFW_KEY_DOWN),"offset");
        check(rate>0,"Down");
        check(n(key("up",GLFW.GLFW_KEY_UP),"offset")==0,"Up");
        double page=n(key("page-down",GLFW.GLFW_KEY_PAGE_DOWN),"offset");
        check(page==n(start,"height"),"PageDown must move one viewport");
        check(n(key("page-up",GLFW.GLFW_KEY_PAGE_UP),"offset")==0,"PageUp");
        var last=key("end",GLFW.GLFW_KEY_END);
        check(n(last,"offset")==n(last,"maximum"),"End");
        check(n(last,"last_row_bottom")==n(last,"y")+n(last,"height") && n(last,"last_row_top")>=n(last,"y"),"Final full row clipped");
        check(last.get("narration").getAsString().contains(last.get("last_row").getAsString()),"Narrator omitted final visible row");
        check(!start.get("narration").getAsString().contains(last.get("last_row").getAsString()),"Narrator included offscreen bottom row");
        shot("end");
        track(false);ctx.getInput().pressMouse(0);ctx.waitTicks(2);
        check(n(log("track-top"),"offset")==0,"Click scrollbar track top");
        track(true);ctx.getInput().pressMouse(0);ctx.waitTicks(2);
        check(n(log("track-bottom"),"offset")==n(last,"maximum"),"Click scrollbar track bottom");
        key("home-before-drag",GLFW.GLFW_KEY_HOME);
        thumb(4);
        ctx.getInput().holdMouse(0);ctx.waitTicks(2);
        thumb((int)(n(start,"height")*.46));ctx.waitTicks(3);
        double drag=n(log("drag-mid"),"offset");
        check(drag>0 && drag<n(last,"maximum"),"Thumb drag middle");
        shot("drag-mid");
        thumb((int)n(start,"height")-1);ctx.waitTicks(3);ctx.getInput().releaseMouse(0);ctx.waitTicks(2);
        check(n(log("drag-end"),"offset")==n(last,"maximum"),"Thumb drag bottom");
        pointer(.45,.2);ctx.waitTicks(2);
        check(n(log("released"),"offset")==n(last,"maximum"),"Released thumb still dragging");
        key("wrap-home",GLFW.GLFW_KEY_HOME);
        pointer(.35,.75);ctx.getInput().holdMouse(0);
        pointer(.35,.2);ctx.getInput().releaseMouse(0);ctx.waitTicks(2);
        check(n(log("body-drag"),"offset")==0,"Unexpected scrollbar drag outside the thumb");
        int attempts=0;
        JsonObject rows=log("wrap-search");
        while (!rows.has("target_value_lines") && attempts++<100 && n(rows,"offset")<n(last,"maximum"))
            rows=key("wrap-search",GLFW.GLFW_KEY_DOWN);
        check(rows.has("target_value_lines") && n(rows,"target_value_lines")>1
                && n(rows,"target_label_max_width")<=n(rows,"target_label_available")
                && n(rows,"target_value_max_width")<=n(rows,"target_value_available"),
                "Long English Tenhou row must wrap fully inside both columns");
        shot("wrapped");
    }

    private void track(boolean bottom) {
        int h=ctx.computeOnClient(mc -> rules(mc).getHeight());
        thumb(bottom?h-1:1);
    }

    private void thumb(int dy) {
        double[] xy=ctx.computeOnClient(mc -> position(mc,rules(mc).getRight()-3,rules(mc).getY()+dy));
        ctx.getInput().setCursorPos(xy[0],xy[1]);ctx.waitTicks(2);
    }

    private static double[] position(Minecraft mc,double x,double y) {
        return new double[]{x*mc.getWindow().getScreenWidth()/mc.screen.width,y*mc.getWindow().getScreenHeight()/mc.screen.height};
    }

    private void pointer(double fx,double fy) {
        double[] xy=ctx.computeOnClient(mc -> {
            var r=rules(mc);
            return position(mc,r.getX()+r.getWidth()*fx,r.getY()+r.getHeight()*fy);
        });
        ctx.getInput().setCursorPos(xy[0],xy[1]);ctx.waitTicks(2);
    }

    private JsonObject key(String name,int key) {
        ctx.getInput().pressKey(key);ctx.waitTicks(2);
        return log(name);
    }

    private JsonObject log(String name) {
        var state=ctx.computeOnClient(mc -> state(mc,name));
        events.add(state);
        try { Files.writeString(Path.of("room-rules-input.json"),events.toString()); }
        catch(IOException ex) { throw new UncheckedIOException(ex); }
        return state;
    }

    private JsonObject state(Minecraft mc,String event) {
        var r=rules(mc);
        var j=new JsonObject();
        j.addProperty("event",event);j.addProperty("size",size);
        j.addProperty("width",r.getWidth());j.addProperty("height",r.getHeight());
        j.addProperty("x",r.getX());j.addProperty("y",r.getY());
        j.addProperty("ui_width",mc.screen.width);j.addProperty("ui_height",mc.screen.height);
        j.addProperty("offset",r.scrollAmount());j.addProperty("maximum",r.maxScrollAmount());j.addProperty("scrollbar",r.maxScrollAmount()>0);
        j.addProperty("focused",mc.screen.getFocused()==r && r.isFocused());
        var narration=new ScreenNarrationCollector();
        narration.update(r::updateWidgetNarration);
        j.addProperty("narration",narration.collectNarrationText(true));
        try {
            var linesField=RoomRulesList.class.getDeclaredField("lines");
            linesField.setAccessible(true);
            var lines=(List<?>)linesField.get(r);
            j.addProperty("rule_count",lines.size());
            int y=r.getY()-(int)r.scrollAmount();
            boolean wrapped=false;
            for(var line:lines) {
                var cls=line.getClass();
                var h=cls.getDeclaredMethod("height");h.setAccessible(true);
                var t=cls.getDeclaredMethod("narration");t.setAccessible(true);
                int height=(Integer)h.invoke(line);
                String text=(String)t.invoke(line);
                int bottom=y+height;
                if(height>mc.font.lineHeight+8 && y>=r.getY() && bottom<=r.getBottom()) {
                    if(!wrapped)j.addProperty("wrapped_row",text);
                    wrapped=true;
                    if(text.startsWith("Temporary furiten ends ")) {
                        var lw=RoomRulesList.class.getDeclaredField("labelWidth");lw.setAccessible(true);
                        int label=lw.getInt(r);
                        j.addProperty("target_label_available",label-2);
                        j.addProperty("target_value_available",r.getWidth()-17-label);
                        j.addProperty("target_text",text);
                        j.addProperty("target_top",y);j.addProperty("target_bottom",bottom);
                        for(String key:List.of("label","value")) {
                            var parts=cls.getDeclaredMethod(key);parts.setAccessible(true);
                            var chunks=(List<?>)parts.invoke(line);
                            j.addProperty("target_"+key+"_lines",chunks.size());
                            j.addProperty("target_"+key+"_max_width",chunks.stream()
                                    .map(FormattedCharSequence.class::cast).mapToInt(mc.font::width).max().orElse(0));
                        }
                    }
                }
                j.addProperty("last_row_top",y);j.addProperty("last_row_bottom",bottom);j.addProperty("last_row",text);
                y=bottom;
            }
            j.addProperty("full_wrapped",wrapped);
        }catch(ReflectiveOperationException e){throw new IllegalStateException(e);}
        return j;
    }

    private void shot(String suffix) { ctx.waitTicks(4);ctx.takeScreenshot("clip-rules-input-"+size+"-"+suffix); }
    private static double n(JsonObject state,String key) { return state.get(key).getAsDouble(); }
    private static void check(boolean ok,String message) { if(!ok)throw new AssertionError(message); }
}
