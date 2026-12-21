package cn.satori.mahjong.client;

import static cn.salasasa.platform.PlatformText.tr;

import cn.salasasa.local.LocalRulesHost;

import com.google.gson.JsonObject;

import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Optional, client-local wait previews. Only the seated player's known tiles enter the calculator.
 */
final class HandHints {
    private LocalRulesHost worker;
    private JsonObject latest, submitted, waits;
    private boolean starting, busy;
    private int generation, sequence;
    private String error = "";

    void query(JsonObject visible) {
        if (visible.equals(latest)) return;
        latest = visible;
        waits = null;
        error = "";
        if (worker != null) {
            sendLatest();
            return;
        }
        if (starting) return;
        starting = true;
        var mc = Minecraft.getInstance();
        int epoch = generation;
        Thread previewThread = new Thread(
                        () -> {
                            try {
                                var process =
                                        LocalRulesHost.openHints(
                                                event ->
                                                        mc.execute(
                                                                () -> {
                                                                    if (epoch == generation)
                                                                        receive(event);
                                                                }));
                                mc.execute(
                                        () -> {
                                            if (epoch != generation) {
                                                process.close();
                                                return;
                                            }
                                            starting = false;
                                            worker = process;
                                            sendLatest();
                                        });
                            } catch (IOException | RuntimeException e) {
                                mc.execute(
                                        () -> {
                                            if (generation == epoch) failed();
                                        });
                            }
                        }, "Salasasa wait preview");
        previewThread.setDaemon(true);
        previewThread.start();
    }

    private void sendLatest() {
        if (busy || worker == null || latest == null) return;
        submitted = latest;
        var request = latest.deepCopy();
        request.addProperty("request", ++sequence);
        busy = true;
        try {
            worker.hints(request);
        } catch (RuntimeException e) {
            failed();
        }
    }

    private void receive(JsonObject event) {
        if (!event.has("request")) {
            failed();
            return;
        }
        if (event.get("request").getAsInt() != sequence) return;
        busy = false;
        if (!submitted.equals(latest)) {
            sendLatest();
            return;
        }
        waits = event.getAsJsonObject("waits");
        if (waits == null) error = tr("salasasa.ui.this_hand_cannot_be_evaluated_yet");
    }

    private void failed() {
        clear();
        error = tr("salasasa.ui.the_waits_calculator_is_unavailable");
    }

    void clear() {
        ++generation;
        if (worker != null) worker.close();
        worker = null;
        latest = submitted = waits = null;
        busy = starting = false;
        error = "";
    }

    void clearWhenUnused() {
        if (latest != null || worker != null || starting) clear();
    }

    com.google.gson.JsonArray rows(int discard) {
        return waits == null || discard < 0 ? null : waits.getAsJsonArray(Integer.toString(discard));
    }

    boolean hasCurrentWait(int discard, boolean drawn) {
        var rows = rows(discard);
        if (rows == null || rows.isEmpty()) return false;
        return !drawn || rows.asList().stream().anyMatch(row ->
                PlayBoard.normal(row.getAsJsonObject().get("tile").getAsInt()) == PlayBoard.normal(discard));
    }

    List<String> describe(int discard, int[] visible, boolean fan, boolean count) {
        if (!error.isEmpty()) return List.of(error);
        if (discard < 0) return List.of(tr("salasasa.ui.point_at_a_tile_to_see_the_waits_after_discarding_it"));
        if (waits == null) return List.of(tr("salasasa.ui.calculating_waits"));
        var rows = waits.getAsJsonArray(Integer.toString(discard));
        if (rows == null || rows.isEmpty()) return List.of(tr("salasasa.ui.no_waits"));
        var items = new ArrayList<String>();
        for (var raw : rows) {
            var row = raw.getAsJsonObject();
            int tile = row.get("tile").getAsInt();
            int normal = PlayBoard.normal(tile);
            String name = PlayBoard.label(tile);
            if (count && normal >= 0 && normal < visible.length)
                name += " · " + tr("salasasa.wait.remaining", Math.max(0, 4 - visible[normal]));
            if (fan && row.has("qingqueFan")) {
                String value = java.math.BigDecimal.valueOf(row.get("qingqueFan").getAsDouble())
                        .setScale(5, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
                name += " · " + tr(row.has("only") ? "salasasa.wait.only_tsumo" : "salasasa.wait.qingque_fan", value);
            } else if (fan && row.has("points")) {
                name += " · " + tr(row.has("only") ? "salasasa.wait.hongque_self" : "salasasa.wait.hongque_points",
                        row.get("points").getAsInt());
            } else if (fan && row.has("reason"))
                name += " · " + tr("salasasa.wait." + row.get("reason").getAsString());
            else if (fan && row.has("only")) {
                String mode = row.get("only").getAsString();
                name += " · " + tr("salasasa.wait.only_" + mode, row.get(mode).getAsInt());
            }
            else if (fan) {
                boolean riichi = latest != null && latest.has("rule") && "riichi".equals(latest.get("rule").getAsString());
                name += " · " + tr(riichi ? "salasasa.wait.riichi_score" : "salasasa.wait.fan_score",
                        row.get("ron").getAsInt(), row.get("tsumo").getAsInt());
            }
            items.add(name);
        }
        return items;
    }
}
