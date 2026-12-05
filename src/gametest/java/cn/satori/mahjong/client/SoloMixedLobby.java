package cn.satori.mahjong.client;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

/** Optional native test of the lobby's Create button while exactly one player is seated. */
final class SoloMixedLobby {
    static final boolean ENABLED = Boolean.getBoolean("salasasa.qa.soloMixed");
    private static final String PUBLISHED = "solo-published";
    private boolean entered, rules, submitted, published;

    static boolean canMount(int peer, Path reports) {
        return !ENABLED || peer == 0 || Files.exists(reports.resolve(PUBLISHED));
    }

    void drive(SalasasaScreen screen, int peer, int occupied, int tick, Path reports, Consumer<String> note) {
        if (!ENABLED || peer != 0 || tick % 5 != 0) return;
        var c = screen.c;
        if (c.page == SalasasaClient.Page.SEAT && occupied == 1 && !entered) {
            MixedPeerHarness.click(screen, "连接服务器");
            entered = true;
        } else if (c.page == SalasasaClient.Page.ROOMS && !rules) {
            MixedPeerHarness.click(screen, "创建房间");
            rules = true;
        } else if (c.page == SalasasaClient.Page.RULES && rules && !submitted) {
            MixedPeerHarness.click(screen, "创建房间");
            submitted = true;
        } else if (c.page == SalasasaClient.Page.ROOM && !published && submitted
                && c.handedOffRoom) {
            if (occupied != 0 || !"custom".equals(SalasasaClient.str(c.room,"room_type",""))
                    || SalasasaClient.str(c.room,"instance_id","").isEmpty())
                throw new AssertionError("Solo handoff did not open a standard platform custom room");
            try {
                Files.createFile(reports.resolve(PUBLISHED));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            published = true;
            note.accept("solo handoff opened a platform room and released the local seat");
        }
    }
}
