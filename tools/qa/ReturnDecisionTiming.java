package cn.salasasa.local;

import static cn.salasasa.local.Wire.obj;
import static java.util.concurrent.TimeUnit.*;
import java.util.*;
import java.util.concurrent.*;

/** Wall-clock companion to the deterministic LocalDecisionDeadlineTest, against a release JAR. */
public final class ReturnDecisionTiming {
    public static void main(String[] args) throws Exception {
        boolean hand = args.length > 0 && args[0].equals("hand");
        try (var loop = new ScheduledThreadPoolExecutor(1)) {
            var done = new CompletableFuture<Void>();
            Map<UUID, String> people = new LinkedHashMap<>();
            for (int i = 0; i < 4; i++) people.put(new UUID(0, i + 1), "QA" + i);
            var game = new LocalMatch(loop, e -> {}, "beginner", people, Map.of(),
                    obj("use_flowers", false, "random_seed", "0002", "round_timer", 5, "step_timer", 1));
            loop.submit(() -> {
                game.start();
                var owner = game.seats.get(hand ? game.turn : 1);
                var other = game.seats.get(2);
                if (!hand) {
                    game.config.addProperty("tactical_grace_seconds", 6);
                    game.window(LocalMatch.Phase.CLAIM);
                    game.ask(owner, List.of("pass"), obj("is_tactical_recheck", true));
                    other.bank += 60;
                    game.ask(other, List.of("pass"), obj());
                }
                long start = System.nanoTime();
                long original = game.deadlines.get(owner);
                long[] measured = {original, original};
                int revision = game.tick;
                loop.schedule(() -> {
                    game.connection(owner.id, true);
                    measured[0] = game.deadlines.get(owner);
                }, 1150, MILLISECONDS);
                loop.schedule(() -> {
                    game.connection(owner.id, false);
                    game.connection(owner.id, true);
                    measured[1] = game.deadlines.get(owner);
                }, 2300, MILLISECONDS);
                loop.scheduleWithFixedDelay(() -> {
                    if (done.isDone()) return;
                    if (!game.asks.containsKey(owner)) {
                        long observed = System.nanoTime();
                        if (hand ? owner.oldRiver.size() != 1 : game.tick != revision || !game.asks.containsKey(other) || !game.answers.containsKey(owner)) {
                            done.completeExceptionally(new AssertionError("Unintended window transition"));
                            return;
                        }
                        System.out.printf(Locale.ROOT,
                                "{\"seed\":2,\"action_tick\":%d,\"original_due_ms\":%d,\"duplicate_extension_ns\":%d,"
                                        + "\"cold_return_extension_ns\":%d,\"observed_timeout_ms\":%d,\"last_deadline_lateness_ms\":%d}%n",
                                revision, NANOSECONDS.toMillis(original-start), measured[0]-original,
                                measured[1]-measured[0], NANOSECONDS.toMillis(observed-start),
                                NANOSECONDS.toMillis(observed-measured[1]));
                        done.complete(null);
                    }
                }, 25, 10, MILLISECONDS);
            }).get(40, SECONDS);
            try {done.get(60, SECONDS);} finally {loop.shutdownNow();}
        }
    }
}
