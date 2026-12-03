package cn.satori.mahjong.client;

import net.minecraft.client.Minecraft;
import java.io.*;
import java.nio.file.*;
import java.util.function.Consumer;
import static cn.satori.mahjong.client.SalasasaClient.*;

/** Follow the public room's real roster while a physical participant leaves and sits again. */
final class MixedSeatReentry {
    private final Path out;
    private final int peer;
    private int ticks, releaseTick;
    private boolean steppedOut, observed, completed;
    MixedSeatReentry(Path out,int peer) { this.out=out;this.peer=peer; }
    static boolean canMount(Path report,int index) {
        return index!=1 || !Files.exists(report.resolve("public-stand")) || Files.exists(report.resolve("public-remount"));
    }
    boolean hold(Minecraft mc,SalasasaScreen screen,int occupied,int bound,int otherId,Consumer<String> note) {
        if(completed)return false;
        ticks++;
        var c=screen.c;
        if(peer==1) {
            if(!steppedOut && ticks>=22) {
                marker("public-stand");
                c.show(Page.SEAT);
                mc.screen.onClose();
                steppedOut=true;
                note.accept("left physical seat in published room");
            }
            return !Files.exists(out.resolve("public-reentry-ok"));
        }
        var ids=c.room.getAsJsonArray("player_list");
        boolean listed=ids!=null && ids.asList().stream().anyMatch(id->id.getAsInt()==otherId);
        if(Files.exists(out.resolve("public-stand")) && !observed && occupied==1 && !listed) {
            observed=true;releaseTick=ticks;note.accept("verified standing releases the platform seat");
        }
        if(observed && ticks-releaseTick>=30 && !Files.exists(out.resolve("public-remount")))marker("public-remount");
        if(observed && occupied==2 && bound==2 && listed) {
            if(!Files.exists(out.resolve("public-reentry-ok"))) {
                marker("public-reentry-ok"); releaseTick=ticks;
                note.accept("verified sitting reclaims the published seat");
            }
            if(ticks-releaseTick>20)completed=true;
        }
        return !completed;
    }
    private void marker(String name) {
        try{Files.writeString(out.resolve(name),"1");}catch(IOException e){throw new UncheckedIOException(e);}
    }
}
