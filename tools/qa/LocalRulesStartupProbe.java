import cn.salasasa.local.LocalRulesHost;
import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Headless timing of the shipped Java JSONL adapter, from opening its worker to the first private hand. */
public class LocalRulesStartupProbe {
    public static void main(String[] args) throws Exception {
        var names = new LinkedHashMap<UUID, String>();
        var ids = new UUID[4];
        for (int i = 0; i < 4; i++) {
            ids[i] = UUID.randomUUID();
            names.put(ids[i], "QA" + i);
        }
        var options = new JsonObject();
        options.addProperty("random_seed", "%064x".formatted(20261206));
        options.addProperty("bot_speed", "fast");
        options.addProperty("game_round", 1);
        options.addProperty("round_timer", 20);
        options.addProperty("step_timer", 5);
        var firstHand = new CountDownLatch(1);
        long started = System.nanoTime();
        try (var host = LocalRulesHost.open(event -> {
            String type = event.get("event").getAsString();
            if (type.equals("started")) System.out.println("rules_started_ms=" + elapsed(started));
            if (type.equals("failed")) System.err.println(event.get("message"));
            if (type.equals("packet") && event.getAsJsonObject("packet").has("game_info")
                    && firstHand.getCount() != 0) {
                System.out.println("private_hand_ms=" + elapsed(started));
                firstHand.countDown();
            }
        })) {
            System.out.println("worker_open_ms=" + elapsed(started));
            host.start("beginner", names, Map.of(ids[0], 3, ids[1], 2, ids[2], 0), options);
            if (!firstHand.await(45, TimeUnit.SECONDS)) throw new AssertionError("No first hand");
        }
    }

    private static long elapsed(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }
}
