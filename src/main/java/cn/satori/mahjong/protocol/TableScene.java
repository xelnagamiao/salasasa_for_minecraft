package cn.satori.mahjong.protocol;

import com.google.gson.JsonArray;

import java.util.*;
import java.util.function.LongSupplier;
import java.util.function.UnaryOperator;

/** A queue of presentation transitions, never a second mahjong state machine. */
public final class TableScene {
    public record Tile(
            String key,
            int seat,
            int face,
            float x,
            float y,
            float z,
            float yaw,
            boolean standing,
            boolean sideways,
            float pitch,
            float scale,
            float roll,
            TileViewTransform viewTransform,
            int concealedMeldFace) {
        public Tile(String key, int seat, int face, float x, float y, float z, float yaw,
                boolean standing, boolean sideways, float pitch, float scale, float roll,
                TileViewTransform viewTransform) {
            this(key, seat, face, x, y, z, yaw, standing, sideways, pitch, scale, roll, viewTransform, -1);
        }

        public boolean faceDownMeld() { return concealedMeldFace >= 0; }

        public boolean canPeek() { return faceDownMeld() && concealedMeldFace != 37 && pitch == 90; }

        public Tile concealedMeld(int authorizedFace) {
            return new Tile(key, seat, 37, x, y, z, yaw, standing, sideways, 90, scale, roll,
                    viewTransform, authorizedFace);
        }

        public Tile peek(String hoveredKey) {
            return canPeek() && key.equals(hoveredKey)
                    ? pose(x, y, z, yaw, -90, concealedMeldFace) : this;
        }
        public Tile(
                String key,
                int seat,
                int face,
                float x,
                float y,
                float z,
                float yaw,
                boolean standing,
                boolean sideways,
                float pitch,
                float scale,
                float roll) {
            this(key, seat, face, x, y, z, yaw, standing, sideways, pitch, scale, roll, null);
        }

        public Tile(
                String key,
                int seat,
                int face,
                float x,
                float y,
                float z,
                float yaw,
                boolean standing,
                boolean sideways,
                float pitch,
                float scale) {
            this(key, seat, face, x, y, z, yaw, standing, sideways, pitch, scale, 0);
        }

        public Tile(
                String key,
                int seat,
                int face,
                float x,
                float y,
                float z,
                float yaw,
                boolean standing,
                boolean sideways,
                float pitch) {
            this(key, seat, face, x, y, z, yaw, standing, sideways, pitch, TileGeometry.scale(key));
        }

        public Tile(
                String key,
                int seat,
                int face,
                float x,
                float y,
                float z,
                float yaw,
                boolean standing,
                boolean sideways) {
            this(
                    key,
                    seat,
                    face,
                    x,
                    y,
                    z,
                    yaw + (sideways ? 90 : 0),
                    standing,
                    sideways,
                    standing ? 0 : -90);
        }

        public Tile projected(TileViewTransform value) {
            return new Tile(
                    key, seat, face, x, y, z, yaw, standing, sideways, pitch, scale, roll, value, concealedMeldFace);
        }

        public Tile pose(float x, float y, float z, float yaw, float pitch, int face) {
            return new Tile(
                    key,
                    seat,
                    face,
                    x,
                    y,
                    z,
                    yaw,
                    standing,
                    sideways,
                    pitch,
                    scale,
                    roll,
                    viewTransform, concealedMeldFace);
        }

        public Tile rolled(float value) {
            return new Tile(
                    key,
                    seat,
                    face,
                    x,
                    y,
                    z,
                    yaw,
                    standing,
                    sideways,
                    pitch,
                    scale,
                    value,
                    viewTransform, concealedMeldFace);
        }

        public Tile scaled(float value) {
            return new Tile(
                    key,
                    seat,
                    face,
                    x,
                    y,
                    z,
                    yaw,
                    standing,
                    sideways,
                    pitch,
                    value,
                    roll,
                    viewTransform, concealedMeldFace);
        }
    }

    private final LongSupplier clock;

    public TableScene() {
        this(System::nanoTime);
    }

    public TableScene(LongSupplier clock) {
        this.clock = Objects.requireNonNull(clock);
    }

    public long now() {
        return clock.getAsLong();
    }

    private record Frame(
            TableTransition motion, TableCenter center, int previousActive, String reaction) {}

    private final Deque<Frame> queue = new ArrayDeque<>();
    private final Deque<Sound> sounds = new ArrayDeque<>();
    private final TableAnnouncements announcements = new TableAnnouncements();
    private long soundSerial;
    private boolean live, waitingForFirstDiscard, firstDiscardPassed;
    private Frame firstDiscard;
    private long firstDiscardShownAt = Long.MIN_VALUE;
    private List<Tile> settled = List.of(), target = List.of();
    private TableCenter settledCenter, targetCenter;
    private int indicatorSeat = -1;
    private long indicatorSince;
    private UUID game;
    private long version = -1;
    private String settledReaction, pulsingReaction;
    private long reactionSince;

    public static List<Tile> layout(CloudView view) {
        return TableLayout.layout(view);
    }

    public void update(CloudView view, boolean animate, long now) {
        JsonArray events = new JsonArray();
        if (animate) {
            var event = new com.google.gson.JsonObject();
            event.addProperty("type", "settle");
            events.add(event);
        }
        update(view, events, now);
    }

    public void update(CloudView view, JsonArray events, long now) {
        update(view, events, now, true);
    }

    /** Append a continuous frame; metadata-only updates preserve queued tile motion. */
    public void append(CloudView view, JsonArray events, long now) {
        update(view, events, now, false);
    }

    private void update(CloudView view, JsonArray events, long now, boolean snapshot) {
        updateProjected(view.gameId, view.version, layout(view), TableCenter.from(view),
                view.reactionDiscard(), view.wall, events, now, snapshot);
    }

    /** Accept a per-seat projection from a different authoritative rules service. */
    public void updateProjected(UUID gameId, long nextVersion, List<Tile> next, TableCenter center,
                                String reaction, TableWall wall, JsonArray events, long now, boolean snapshot) {
        if (gameId.equals(game)
                && (nextVersion < version || nextVersion == version && !events.isEmpty())) return;
        if (!gameId.equals(game) || snapshot) {
            announcements.clear();
            firstDiscard = null;
            firstDiscardPassed = false;
            firstDiscardShownAt = Long.MIN_VALUE;
            // Resync can occur during opening flower replacement without a start_kyoku cue.
            waitingForFirstDiscard = live && next.stream().noneMatch(tile ->
                    tile.key().startsWith("river-") || tile.key().startsWith("meld-"));
        }
        if (!gameId.equals(game)) {
            queue.clear();
            sounds.clear();
            settled = List.of();
            target = List.of();
            settledCenter = targetCenter = null;
            indicatorSeat = -1;
            settledReaction = pulsingReaction = null;
        }
        game = gameId;
        version = nextVersion;
        if (events.isEmpty() && (snapshot || queue.isEmpty())) {
            queue.clear();
            if (snapshot) sounds.clear();
            settled = next;
            settledCenter = center;
            settledReaction = reaction;
        } else if (events.isEmpty() && next.equals(target)) {
            var previous = cn.satori.mahjong.Java17Compat.removeLast(queue);
            var updated = new Frame(previous.motion(), center, previous.previousActive(), reaction);
            if (firstDiscard == previous) firstDiscard = updated;
            queue.addLast(updated);
        } else {
            long start;
            if (queue.isEmpty()) {
                start = now;
            } else {
                var lastMotion = cn.satori.mahjong.Java17Compat.last(queue).motion();
                long lastEnd = lastMotion.endsAt();
                boolean fastNormal = !events.isEmpty() && events.asList().stream().allMatch(e -> {
                    String t = e.getAsJsonObject().get("type").getAsString();
                    return t.equals("tsumo") || t.equals("dahai");
                });
                int nextActor = events.isEmpty() || !events.get(0).getAsJsonObject().has("actor")
                        ? -1 : events.get(0).getAsJsonObject().get("actor").getAsInt();
                // True concurrent multi-player animation: when Player B acts in real time while Player A is still
                // mid-flight (now > lastMotion.startsAt()), start B's motion immediately at `now` so A's discard
                // and B's draw animate simultaneously; same-timestamp batches stay sequential.
                if (fastNormal && lastMotion.isNormalTurn() && nextActor >= 0
                        && lastMotion.primaryActor() != nextActor
                        && now > lastMotion.startsAt() && now < lastEnd) {
                    start = now;
                } else if (fastNormal && lastMotion.isNormalTurn() && nextActor >= 0
                        && lastMotion.primaryActor() != nextActor
                        && lastEnd - now > 180_000_000L && lastEnd - now < 1_000_000_000L) {
                    start = Math.max(now, lastEnd - 90_000_000L);
                } else {
                    start = Math.max(now, lastEnd);
                }
            }
            var transition = new TableTransition(target, next, events, start, wall);
            transition.announcements().forEach(announcements::add);
            for (var sound : transition.sounds())
                sounds.add(new Sound(++soundSerial, sound.name(), sound.actor(), sound.at()));
            Frame frame = new Frame(
                            transition,
                            center,
                            targetCenter == null ? -1 : targetCenter.activeSeat(),
                            reaction);
            queue.add(frame);
            if (live) {
                for (var event : events) {
                    String cue = event.getAsJsonObject().get("type").getAsString();
                    if (waitingForFirstDiscard && cue.equals("dahai")) {
                        firstDiscard = frame;
                        waitingForFirstDiscard = false;
                    }
                }
            }
        }
        target = next;
        targetCenter = center;
    }

    private void advance(long now) {
        while (!queue.isEmpty() && now >= cn.satori.mahjong.Java17Compat.first(queue).motion().endsAt()) {
            var frame = cn.satori.mahjong.Java17Compat.removeFirst(queue);
            if (frame == firstDiscard) firstDiscardPassed = true;
            settled = frame.motion().target();
            settledCenter = frame.center();
            settledReaction = frame.reaction();
        }
    }

    /** Bring a live table up to date when newer actions have accumulated behind the current motion. */
    public void catchUpLive(long now) {
        live = true;
        advance(now);
        if (queue.size() < 3) return;
        long end = cn.satori.mahjong.Java17Compat.last(queue).motion().endsAt();
        // Allow up to 2.2s of queued animations so 0.5s bots never swallow draw/discard motions.
        if (end - cn.satori.mahjong.Java17Compat.first(queue).motion().endsAt() <= 2_200_000_000L) return;
        if (queue.stream().anyMatch(frame -> frame.motion().hasProtectedPresentation())) return;
        advance(end);
        sounds.removeIf(sound -> sound.at() > now);
        announcements.discardFuture(now);
    }

    /** Leave up to two seconds of live motion ahead of the settlement, even after a burst of bot moves. */
    public long prepareSettlement(long now) {
        advance(now);
        if (queue.isEmpty()) return 0L;
        long priorEnd = cn.satori.mahjong.Java17Compat.last(queue).motion().endsAt();
        if (priorEnd - now <= 2_200_000_000L) return priorEnd - now;
        advance(priorEnd);
        firstDiscard = null;
        sounds.removeIf(sound -> sound.at() > now);
        announcements.discardFuture(now);
        return 0L;
    }

    // An instant bot can claim the dealer's discard before the client paints even one
    // frame. Keep just that public projection while the network and animation queue advance.
    private Frame visibleFrame(long now) {
        advance(now);
        if (firstDiscard != null && firstDiscardPassed) {
            if (firstDiscardShownAt == Long.MIN_VALUE || now - firstDiscardShownAt < 200_000_000L)
                return firstDiscard;
            firstDiscard = null;
        }
        return queue.peekFirst();
    }

    private List<Tile> visibleTiles(long now, UnaryOperator<Tile> transform, boolean rendered) {
        Frame frame = visibleFrame(now);
        if (rendered && frame != null && frame == firstDiscard && firstDiscardShownAt == Long.MIN_VALUE
                && (firstDiscardPassed || now >= frame.motion().endsAt() - 20_000_000L))
            firstDiscardShownAt = now;
        if (frame != null && frame == firstDiscard && firstDiscardPassed) {
            // Keep the first discard visible while a fast claim catches up. The wall stays
            // live, so showing that discard cannot put already drawn tiles back in the wall.
            var current = sampleCurrentTiles(queue.peekFirst(), now, transform);
            var tiles = new ArrayList<Tile>();
            for (var tile : frame.motion().target()) if (!tile.key().startsWith("wall-"))
                tiles.add(transform == null ? tile : transform.apply(tile));
            for (var tile : current) if (tile.key().startsWith("wall-")) tiles.add(tile);
            return List.copyOf(tiles);
        }
        return sampleCurrentTiles(frame, now, transform);
    }

    private List<Tile> sampleCurrentTiles(Frame frame, long now, UnaryOperator<Tile> transform) {
        if (frame != null) {
            // Collect all frames that have already started (including faster frames that already
            // finished while an earlier frame at the head of the queue is still tidying its hand).
            // Using the latest started frame as `base` prevents drawn wall tiles from flashing back
            // into the wall while a previous player's discard/tidy animation finishes.
            List<Frame> started = null;
            for (Frame candidate : queue) {
                if (candidate.motion().startsAt() <= now) {
                    if (started == null) started = new ArrayList<>(2);
                    started.add(candidate);
                }
            }
            if (started != null && started.size() > 1) {
                UnaryOperator<Tile> op = transform == null ? UnaryOperator.identity() : transform;
                Frame latest = cn.satori.mahjong.Java17Compat.last(started);
                List<Tile> base = now >= latest.motion().endsAt()
                        ? (transform == null ? latest.motion().target()
                                : latest.motion().target().stream().map(op).toList())
                        : latest.motion().sample(now, op);
                Map<String, Tile> overlays = new LinkedHashMap<>();
                for (int i = started.size() - 2; i >= 0; i--) {
                    Frame earlier = started.get(i);
                    if (earlier.motion().endsAt() > now) {
                        for (var entry : earlier.motion().activeMovingTiles(now, op).entrySet()) {
                            String key = entry.getKey();
                            boolean replaced = false;
                            for (int newer = i + 1; newer < started.size(); newer++)
                                if (started.get(newer).motion().changesTile(key)) {
                                    replaced = true;
                                    break;
                                }
                            if (!replaced) overlays.putIfAbsent(key, entry.getValue());
                        }
                    }
                }
                if (!overlays.isEmpty()) {
                    List<Tile> merged = new ArrayList<>(base.size());
                    for (Tile t : base) {
                        Tile active = overlays.remove(t.key());
                        merged.add(active != null ? active : t);
                    }
                    return List.copyOf(merged);
                }
                return base;
            }
            return transform == null ? frame.motion().sample(now) : frame.motion().sample(now, transform);
        }
        return transform == null ? settled : settled.stream().map(transform).toList();
    }

    public List<Tile> sample(long now) {
        return visibleTiles(now, null, false);
    }

    /** Only the physical table renderer acknowledges that an opening discard reached a frame. */
    public List<Tile> sampleForRender(long now) {
        return visibleTiles(now, null, true);
    }

    /** Apply the current view to endpoints before interpolation, including discard/meld origins. */
    public List<Tile> sample(long now, UnaryOperator<Tile> viewTransform) {
        return visibleTiles(now, viewTransform, false);
    }

    public boolean animating(long now) {
        advance(now);
        return !queue.isEmpty();
    }

    public boolean openingDealPending(long now) {
        return queue.stream().anyMatch(frame -> frame.motion().isOpening() && now < frame.motion().endsAt());
    }

    public float shutter(long now) {
        advance(now);
        return queue.isEmpty() ? 0 : cn.satori.mahjong.Java17Compat.first(queue).motion().shutter(now);
    }

    public List<TableDice.Die> dice(long now) {
        advance(now);
        return queue.isEmpty() ? List.of() : cn.satori.mahjong.Java17Compat.first(queue).motion().dice(now);
    }

    /** Center information is frozen beside the same queued frame as its tile animation. */
    public TableCenter center(long now) {
        var frame = visibleFrame(now);
        if (frame == null) return settledCenter;
        if (frame == firstDiscard && firstDiscardPassed) return frame.center();
        var center =
                frame.center()
                        .withActiveSeat(frame.motion().decisionSeat(now, frame.previousActive()));
        return frame.motion().cue(now).equals("exchange_three_completed")
                ? center.withOpeningPhase("exchange_three")
                : center;
    }

    /** Each newly displayed player starts with a visible pulse, including short AI turns. */
    public boolean indicatorLit(long now) {
        var center = center(now);
        int seat = center == null ? -1 : center.activeSeat();
        if (seat != indicatorSeat) {
            indicatorSeat = seat;
            indicatorSince = now;
        }
        return seat >= 0 && Math.floorMod(now - indicatorSince, 650_000_000L) < 380_000_000L;
    }

    /** Smooth Salasasa-style sinusoidal brightness pulse (0..1) for the active turn indicator bar. */
    public float indicatorPulse(long now) {
        var center = center(now);
        int seat = center == null ? -1 : center.activeSeat();
        if (seat != indicatorSeat) {
            indicatorSeat = seat;
            indicatorSince = now;
        }
        if (seat < 0) return 0f;
        double phase = ((now - indicatorSince) / 1_400_000_000.0) * 2.0 * Math.PI;
        return 0.5f + 0.5f * (float) Math.cos(phase);
    }

    public record Call(long id, String voice, int actor) {}

    public List<TableAnnouncements.Call> announcements(long now) { return announcements.visible(now); }

    public record Sound(long id, String name, int actor, long at) {}

    /** Completed contacts survive animation advancement; each listener consumes serials once. */
    public List<Sound> sounds(long afterId, long now) {
        while (!sounds.isEmpty() && cn.satori.mahjong.Java17Compat.first(sounds).at() < now - 10_000_000_000L)
            cn.satori.mahjong.Java17Compat.removeFirst(sounds);
        return sounds.stream().filter(s -> s.id() > afterId && s.at() <= now).toList();
    }

    /**
     * The same queued projection as the visible river; never infer reactions from local actions.
     */
    public String reactionDiscard(long now) {
        var frame = visibleFrame(now);
        if (frame == null) return settledReaction;
        if (frame == firstDiscard && firstDiscardPassed) return frame.reaction();
        return frame.motion().cue(now).equals("dahai") ? null : frame.reaction();
    }

    public boolean reactionLit(long now) {
        String key = reactionDiscard(now);
        if (!Objects.equals(key, pulsingReaction)) {
            pulsingReaction = key;
            reactionSince = now;
        }
        return key != null && Math.floorMod(now - reactionSince, 600_000_000L) < 360_000_000L;
    }

    public Call call(long now) {
        var frame = visibleFrame(now);
        return frame == null || frame == firstDiscard && firstDiscardPassed ? null : frame.motion().call(now);
    }

    public String cue(long now) {
        var frame = visibleFrame(now);
        return frame == null || frame == firstDiscard && firstDiscardPassed ? "" : frame.motion().cue(now);
    }
}
