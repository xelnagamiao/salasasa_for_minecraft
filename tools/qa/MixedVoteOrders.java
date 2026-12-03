package cn.salasasa.local;

import cn.salasasa.platform.SalasasaProtocol;
import com.google.gson.JsonObject;
import java.io.BufferedWriter;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import static cn.salasasa.local.Wire.*;

/** Exercise the public vote protocol while real turn callbacks can fire on a virtual clock. */
public final class MixedVoteOrders {
    private static final int[] KINDS = {-1, 0, 2, 3};
    private static final String[] SPEEDS = {"instant", "fast", "medium", "slow"};
    private static final List<String> BALLOTS = List.of("pause", "resume", "end");
    private static final long SEED = 873;
    private record Reply(int seat, char command) {
        @Override public String toString() { return seat + String.valueOf(command); }
    }

    private final String preset;
    private final BufferedWriter output;
    private MixedVoteOrders(String preset, BufferedWriter output) {
        this.preset = preset;
        this.output = output;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static int kind(int roster, int seat) { return KINDS[(roster >>> (2 * seat)) & 3]; }

    private LocalMatch start(MixedSeatMatrix.Clock clock, int roster, String speed) {
        var names = new LinkedHashMap<UUID,String>();
        var bots = new HashMap<UUID,Integer>();
        int rotation = new TableRandom(BigInteger.valueOf(SEED)).below(4);
        for (int index = 0; index < 4; index++) {
            int seat = Math.floorMod(index - rotation, 4);
            var id = new UUID(0, seat + 1);
            names.put(id, "Seat" + seat);
            if (kind(roster, seat) >= 0) bots.put(id, kind(roster, seat));
        }
        var options=obj("random_seed","%064x".formatted(SEED),"bot_speed",speed,"game_round",1);
        var match=new LocalMatch(clock, ignored -> {}, preset, names, bots, options, () -> clock.clock);
        match.start();
        return match;
    }

    private static void submit(LocalMatch game, int seat, String action) {
        game.action(game.seats.get(seat).id, SalasasaProtocol.vote(game.id, action));
    }

    private static void verify(LocalMatch game, String[] expected) {
        var status = game.votePacket().getAsJsonObject("vote_info");
        var votes = status.getAsJsonObject("votes");
        for (int seat = 0; seat < 4; seat++)
            check(expected[seat].equals(str(votes, Integer.toString(seat), "")), "Incorrect vote at seat "+seat+": "+status);
        check(num(status,"agree",-1) == Arrays.asList(expected).stream().filter("agree"::equals).count(), "Wrong quorum: "+status);
        check(num(status,"total",-1) == Arrays.asList(expected).stream().filter(s -> !s.equals("bot")).count(), "Bot counted as human");
    }

    private static void advance(MixedSeatMatrix.Clock clock, LocalMatch game, String transition) throws Exception {
        for (int calls = 0; calls < 1500; calls++) {
            if (game.votePhase.equals(transition) || transition.equals("finished") && game.phase == LocalMatch.Phase.FINISHED) return;
            clock.next();
        }
        throw new AssertionError("Missing transition "+transition+" from "+game.votePhase);
    }

    private void run(int roster, int starter, String speed, String ballot, List<Reply> replies) throws Exception {
        try (var clock = new MixedSeatMatrix.Clock()) {
            LocalMatch game = start(clock, roster, speed);
            String[] state = new String[4];
            for (int i = 0; i < 4; i++) {
                check(game.seats.get(i).bot == kind(roster,i), "Seat arrangement mismatch");
                state[i] = kind(roster,i) < 0 ? "pending" : "bot";
            }
            if (ballot.equals("resume")) {
                submit(game, starter, "pause");
                for (int i = 0; i < 4; i++) if (i != starter && kind(roster,i) < 0) submit(game,i,"agree");
                check(game.votePhase.equals("paused"),"Pause prerequisite failed");
            }
            submit(game, starter, ballot);
            state[starter] = "agree";
            verify(game,state);
            for (Reply reply : replies) {
                int seat = reply.seat();
                check(game.votePhase.endsWith("voting"),"Reply after decisive vote");
                if (reply.command() == 'D') {
                    game.connection(game.seats.get(seat).id, false);
                    state[seat] = "agree";
                    verify(game,state);
                    if (game.votePhase.endsWith("voting")) {
                        game.connection(game.seats.get(seat).id, true);
                        state[seat] = "pending";
                        verify(game,state);
                        game.connection(game.seats.get(seat).id, false);
                        state[seat] = "agree";
                    }
                } else {
                    String choice = reply.command() == 'R' ? "refuse" : "agree";
                    submit(game,seat,choice);
                    state[seat] = choice;
                    if (reply.command() == 'A' && game.votePhase.endsWith("voting")) {
                        submit(game,seat,"agree");
                        game.connection(game.seats.get(seat).id,false);
                        game.connection(game.seats.get(seat).id,true);
                    }
                }
                verify(game,state);
            }
            String outcome;
            if (Arrays.asList(state).contains("refuse")) {
                outcome="refused";
                check(game.votePhase.equals("rejected"),"Refusal did not reject vote");
            } else if (Arrays.asList(state).contains("pending")) {
                outcome="timed_out";
                check(game.votePhase.endsWith("voting"),"Outstanding humans must be awaited");
                advance(clock,game,"rejected");
                check(clock.clock == TimeUnit.SECONDS.toNanos(20),"Incorrect vote deadline");
            } else {
                outcome="unanimous";
                String accepted = switch (ballot) {
                    case "pause" -> "paused";
                    case "resume" -> "resume_countdown";
                    default -> "end_countdown";
                };
                check(game.votePhase.equals(accepted),"Unanimous vote failed");
                if (!ballot.equals("pause")) {
                    advance(clock,game,ballot.equals("resume") ? "idle" : "finished");
                    check(clock.clock == TimeUnit.SECONDS.toNanos(5),"Unexpected countdown duration");
                }
            }
            if (!outcome.equals("unanimous")) {
                for (int i=0;i<4;i++) if (kind(roster,i)<0 && !game.seats.get(i).disconnected) submit(game,i,"agree");
                check(game.votePhase.equals("rejected"),"Late response reopened decision");
                advance(clock,game,ballot.equals("resume") ? "paused" : "idle");
            }
            var history = String.join("-",replies.stream().map(Reply::toString).toList());
            output.write(String.join(",",preset,speed,Integer.toString(roster),Integer.toString(starter),ballot,history,outcome));
            output.newLine();
        }
    }

    /** Stopping with pending voters represents an actual timeout. A refusal ends the sequence immediately. */
    private void enumerate(int roster, int starter, String speed, String ballot, int pending, List<Reply> prefix) throws Exception {
        run(roster,starter,speed,ballot,prefix);
        for (int seat=0;seat<4;seat++) {
            if ((pending & (1 << seat)) == 0) continue;
            for (char response : new char[]{'A','D','R'}) {
                prefix.add(new Reply(seat,response));
                if (response=='R') run(roster,starter,speed,ballot,prefix);
                else enumerate(roster,starter,speed,ballot,pending ^ (1 << seat),prefix);
                prefix.removeLast();
            }
        }
    }

    public static void main(String[] args) throws Exception {
        try (var out = Files.newBufferedWriter(Path.of(args[1]))) {
            out.write("preset,speed,roster,initiator,ballot,ordered_responses,outcome\n");
            var suite=new MixedVoteOrders(args[0],out);
            for (int roster=0;roster<(args.length>2?Integer.parseInt(args[2]):256);roster++) {
                int humans=0;
                for(int i=0;i<4;i++) if(kind(roster,i)<0) humans |= 1 << i;
                for(int owner=0;owner<4;owner++) if((humans & (1 << owner))!=0)
                    for(String speed:SPEEDS) for(String vote:BALLOTS)
                        suite.enumerate(roster,owner,speed,vote,humans ^ (1 << owner),new ArrayList<>());
            }
        }
    }
}
