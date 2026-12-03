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
                && SalasasaClient.flag(c.seat, "publicRoom")) {
            if (occupied != 1 || !SalasasaClient.flag(c.room,"minecraft_table")
                    || !SalasasaClient.str(c.seat,"instanceId","").equals(SalasasaClient.str(c.room,"instance_id","")))
                throw new AssertionError("Solo lobby room did not bind the original physical table");
            try {
                Files.createFile(reports.resolve(PUBLISHED));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            published = true;
            note.accept("solo lobby create bound the original table before the second native rider");
        }
    }
}
