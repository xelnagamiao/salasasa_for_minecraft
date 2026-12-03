package cn.satori.mahjong.client;

import cn.salasasa.platform.PlatformText;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.resources.language.I18n;
import org.lwjgl.glfw.GLFW;
import static cn.satori.mahjong.client.SalasasaClientCapture.*;

/** Adverse list refreshes, short windows and long pages that supplement the live room test. */
final class LobbyBrowserCapture {
    static void run(ClientGameTestContext ctx) {
        if(Boolean.getBoolean("salasasa.capturePasswordEdges")){
            PasswordRoomEdges.run(ctx);
            return;
        }
        var c = SalasasaClient.INSTANCE;
        for (String lang : List.of("zh_cn","en_us")) {
            var reload=ctx.computeOnClient(mc->{
                mc.getLanguageManager().setSelected(lang);
                mc.options.languageCode=lang;
                return mc.reloadResourcePacks();
            });
            ctx.waitFor(mc->reload.isDone() && mc.getOverlay()==null);
            reload.join();
            ctx.runOnClient(mc->{
                String unavailable=I18n.get("salasasa.rooms.unavailable");
                for (String previous : List.of("该房间已无法加入。", "This room is no longer available."))
                    if (!PlatformText.statusLine(previous).getString().equals(unavailable))
                        throw new AssertionError("Cached room notice did not follow "+lang);
                if (lang.equals("en_us") && !PlatformText.statusLine(c.message).getString().equals(unavailable))
                    throw new AssertionError("Previous room error stayed in the old language");
            });
            for (int scale : List.of(2,3)) {
                ctx.runOnClient(mc->{
                    mc.getWindow().setWindowed(scale == 3 ? 960 : 1280, scale == 3 ? 720 : 800);
                    mc.options.guiScale().set(scale);
                    mc.resizeDisplay();
                    c.supported = true;
                    c.rooms = new JsonArray();
                    c.show(SalasasaClient.Page.ROOMS);
                });
                ctx.waitTicks(3);
                ctx.runOnClient(mc->{
                    if (!visible(mc,I18n.get("salasasa.rooms.empty"))) throw new AssertionError("Empty category");
                    for (int i=0;i<35;i++) {
                        var room=new JsonObject();
                        room.addProperty("room_id","id"+i);
                        room.addProperty("instance_id","live-"+i);
                        room.addProperty("room_name","Desk "+String.format(java.util.Locale.ROOT,"%02d",i));
                        room.addProperty("room_rule",i<33 ? "guobiao" : i==33 ? "changsha" : "nanchang");
                        room.addProperty("is_game_running",i==2);
                        room.addProperty("has_password",i==0);
                        c.rooms.add(room);
                    }
                    c.update();
                    var filters=buttons(mc).stream().filter(b->b.getMessage().getString().contains(I18n.get("salasasa.library.supported"))).toList();
                    var rows=buttons(mc).stream().filter(b->b.getMessage().getString().startsWith("Desk")).toList();
                    if(filters.isEmpty() || filters.getFirst().getRight()>=rows.getFirst().getX() ||
                            buttons(mc).stream().anyMatch(b->b.getX()<0 || b.getRight()>mc.screen.width || b.getBottom()>mc.screen.height))
                        throw new AssertionError("Room browser geometry");
                    for (var button : buttons(mc)) {
                        if (button.getX() == filters.getFirst().getX() && button.getWidth() == filters.getFirst().getWidth()
                                && mc.font.width(button.getMessage()) > button.getWidth() - 6)
                            throw new AssertionError("Room list filter or refresh text will scroll offscreen");
                    }
                    var running=rows.stream().filter(b->b.getMessage().getString().startsWith("Desk 02")).findFirst().orElseThrow();
                    if(running.active)throw new AssertionError("Running table could be joined");
                    Button first=rows.getFirst();
                    int rowX=first.getX(), rowY=first.getY();
                    // A scroll in the category rail, footer, or header must leave the list alone.
                    int[][] outside={{rowX-1,rowY+1},{first.getRight(),rowY+1},
                            {rowX+1,rowY-1},{rowX+1,mc.screen.height-1}};
                    for (int[] at : outside) {
                        mc.screen.mouseScrolled(at[0],at[1],0,-1);
                        if (!visible(mc,"Desk 00")) throw new AssertionError("Wheel escaped the list bounds");
                    }
                    mc.screen.mouseScrolled(rowX+1,rowY+1,0,0);
                    mc.screen.mouseScrolled(rowX+1,rowY+1,0,1);
                    if (!visible(mc,"Desk 00")) throw new AssertionError("First page underflow");
                    mc.screen.mouseScrolled(first.getX()+3,first.getY()+4,0,-1);
                    if(visible(mc,"Desk 00"))throw new AssertionError("Wheel did not page forward");
                    mc.screen.mouseScrolled(first.getX()+3,first.getY()+4,0,1);
                    if(!visible(mc,"Desk 00"))throw new AssertionError("Wheel did not page back");
                    for (int n=0;n<33 && !visible(mc,"Desk 32");n++) click(mc,"›");
                    mc.screen.mouseScrolled(rowX+1,rowY+1,0,-1);
                    if (!visible(mc,"Desk 32") || buttons(mc).stream().anyMatch(b ->
                            b.getMessage().getString().equals("›") && b.active))
                        throw new AssertionError("Last page overflow");
                    for (int n=0;n<33 && !visible(mc,"Desk 00");n++) click(mc,"‹");
                    if (!visible(mc,"Desk 00")) throw new AssertionError("First page button");
                });
                ctx.waitTicks(2);
                ctx.takeScreenshot("clip-room-browser-"+lang+"-"+scale+"-supported");
                ctx.runOnClient(mc->{
                    click(mc,I18n.get("salasasa.library.other"));
                    var rows=buttons(mc).stream().filter(b->b.getMessage().getString().startsWith("Desk")).toList();
                    if(rows.size()!=2 || rows.stream().anyMatch(b->b.active)) throw new AssertionError("Unsupported room action");
                    Button top=rows.getFirst();
                    mc.screen.mouseScrolled(top.getX()+2,top.getY()+2,0,-1);
                    if (!visible(mc,"Desk 33")) throw new AssertionError("Single page wheel");
                    if(lang.equals("en_us") && (rows.getFirst().getMessage().getString().contains("salasasa.") ||
                            !rows.getFirst().getMessage().getString().contains("Changsha")))
                        throw new AssertionError(rows.getFirst().getMessage().getString());
                });
                ctx.waitTicks(2);
                ctx.takeScreenshot("clip-room-browser-"+lang+"-"+scale+"-unsupported");
                ctx.runOnClient(mc->{
                    click(mc,I18n.get("salasasa.library.supported"));
                    click(mc,"Desk 00");
                });
                ctx.waitFor(mc->mc.screen instanceof RoomPasswordScreen);
                // A room with the old public ID has been replaced while its password dialog was open.
                ctx.runOnClient(mc->{
                    c.rooms.get(0).getAsJsonObject().addProperty("instance_id","recycled");
                    ((SecretEditBox)mc.screen.getFocused()).setValue("example-only");
                });
                ctx.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
                waitPage(ctx,SalasasaClient.Page.ROOMS);
                ctx.runOnClient(mc->{
                    if(!c.message.equals(PlatformText.tr("salasasa.rooms.unavailable")))
                        throw new AssertionError("Stale-room password sent");
                });
            }
        }
    }
}
