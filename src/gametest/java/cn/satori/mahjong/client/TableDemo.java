package cn.satori.mahjong.client;

import cn.satori.mahjong.TableBlockEntity;
import cn.satori.mahjong.TableSeating;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;

/** One initial mount and a framebuffer photo. The interactive demo then belongs to the player. */
public final class TableDemo implements ClientModInitializer {
    private static final BlockPos TABLE=new BlockPos(0,-60,0);
    private boolean seated, captured;
    private int visibleTicks;

    @Override public void onInitializeClient() {
        if(!Boolean.getBoolean("salasasa.demo.interactive"))return;
        ServerTickEvents.END_SERVER_TICK.register(server->{
            if(seated || server.getPlayerList().getPlayers().isEmpty())return;
            var world=server.overworld();
            world.getChunkAt(TABLE);
            if(!(world.getBlockEntity(TABLE) instanceof TableBlockEntity))return;
            var player=server.getPlayerList().getPlayers().getFirst();
            var south=TableSeating.chair(TABLE,0);
            player.teleportTo(south.getX()+.5,south.getY(),south.getZ()+.5);
            seated=TableSeating.sit(player,TABLE,0);
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::photograph);
    }

    private void photograph(Minecraft mc) {
        if(captured || !(mc.screen instanceof SalasasaScreen screen)
                || screen.c.page!=SalasasaClient.Page.SEAT || !SalasasaClient.flag(screen.c.seat,"host"))return;
        if(++visibleTicks==1) {
            mc.getWindow().setTitle("Salasasa for Minecraft · 牌桌演示");
            SeatLayoutCapture.neutral(mc);
        }
        if(visibleTicks<45)return;
        captured=true;
        if(SalasasaClient.flag(screen.c.seat,"created") || screen.c.seatStyle!=SeatLobbyStyle.CURRENT
                || screen.c.seatLayout!=SeatLobbyLayout.UNDER || screen.c.seat.get("myChair").getAsInt()!=0)
            throw new AssertionError("Demo should start at the original uncreated south host seat");
        var account=screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b->b.getMessage().getString().equals(screen.c.accountLabel())).findFirst().orElseThrow();
        var cards=screen.children().stream().filter(WaitingSeat.class::isInstance).map(WaitingSeat.class::cast).toList();
        if(cards.size()!=4 || cards.stream().noneMatch(c->c.chair()==0 && c.host()))throw new AssertionError("Missing south host");
        Path gameDir=mc.gameDirectory.toPath();
        var window=mc.getWindow();
        String bounds="pixels="+window.getWidth()+"x"+window.getHeight()+"\ngui="+screen.width+"x"+screen.height
                +"\naccount="+account.getX()+","+account.getY()+","+account.getWidth()+","+account.getHeight()
                +"\nplayers=1\nopenSeats=3\ncreated=false\n";
        Screenshot.takeScreenshot(mc.getMainRenderTarget(),image->{
            try(image) {
                image.writeToFile(gameDir.resolve("live-seat.png"));
                Files.writeString(gameDir.resolve("demo-ready.txt"),bounds);
            }catch(IOException ex){throw new UncheckedIOException(ex);}
        });
    }
}
