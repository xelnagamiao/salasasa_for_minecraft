package cn.satori.mahjong.client;

import cn.salasasa.local.HongqueClaimsFixture;
import cn.salasasa.platform.LobbyRules;
import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;

final class RuleParityCapture {
    private final BiConsumer<Minecraft, String> snap;
    private final List<String> applications = new ArrayList<>();
    private HongqueClaimsFixture fixture;
    private long start;
    private int stage;
    private boolean committed;
    private boolean japaneseSupplementCaptured;

    RuleParityCapture(BiConsumer<Minecraft, String> snap) { this.snap = snap; }

    boolean tick(Minecraft mc) throws Exception {
        if (!Files.exists(mc.gameDirectory.toPath().resolve("capture.start"))) return false;
        var client = SalasasaClient.INSTANCE;
        if (stage == 0) {
            start = System.nanoTime();
            client.choosingLocalMode = false;
            client.online = true;
            client.preset = "hongque";
            client.settings = LobbyRules.tableConfig("hongque", new JsonObject());
            client.show(SalasasaClient.Page.RULES);
            mark(mc, "rules");
            stage++;
            return false;
        }
        long millis = (System.nanoTime() - start) / 1_000_000L;
        if (stage == 3 && millis >= 4_850 && !japaneseSupplementCaptured
                && "ja_jp".equals(mc.options.languageCode)) {
            if (!I18n.get("salasasa.hongque.supplement").equals("補充牌"))
                throw new IllegalStateException("Minecraft did not load the Japanese supplement label");
            snap.accept(mc, "supplement");
            japaneseSupplementCaptured = true;
        }
        if (stage == 1 && millis >= 2_300) {
            snap.accept(mc, "rules");
            client.online = false;
            fixture = new HongqueClaimsFixture(packet -> mc.execute(() -> {
                var state = packet.getAsJsonObject("hongque_state");
                if (state != null) for (var raw : state.getAsJsonArray("events")) {
                    var event = raw.getAsJsonObject();
                    String type = event.get("type").getAsString();
                    if (type.equals("claim_apply")) applications.add(event.get("player").getAsString());
                    if (type.equals("sequence") && event.get("player").getAsInt() == 1) committed = true;
                }
                client.onGame(packet);
            }));
            stage++;
        } else if (stage == 2 && millis >= 4_600) {
            fixture.supplement();
            mark(mc, "supplement");
            stage++;
        } else if (stage == 3 && millis >= 6_300) {
            fixture.discard();
            mark(mc, "discard");
            stage++;
        } else if (stage == 4 && millis >= 9_900) {
            Files.writeString(mc.gameDirectory.toPath().resolve("audit.txt"),
                    "before_manual_pass=" + committed + "\nclaim_apply=" + applications + "\n");
            fixture.answerHuman();
            mark(mc, "manual-pass");
            stage++;
        } else if (stage == 5 && millis >= 12_400) {
            fixture.close();
            snap.accept(mc, "final");
            mark(mc, "end");
            return true;
        }
        return false;
    }

    private static void mark(Minecraft mc, String name) throws java.io.IOException {
        Path file = mc.gameDirectory.toPath().resolve(name + ".mark");
        Files.writeString(file, Long.toString(System.currentTimeMillis()));
    }
}
