package cn.salasasa.local;

import com.google.gson.JsonObject;
import java.io.*;
import java.nio.file.*;
import java.util.UUID;

/** Records the integrated Minecraft server's real table engine callbacks after seat changes. */
public final class NativeVoteTrace {
    private NativeVoteTrace() {}
    public static boolean keepOffChair(int peer,Path dir) {
        if(peer==2 && Files.isRegularFile(dir.resolve("ack-leave-request"))
                && !Files.isRegularFile(dir.resolve("server-ack-left"))) return true;
        // Remove the refusing player first, before the last participating humans leave.
        return peer==1 && Files.isRegularFile(dir.resolve("rejected-0"))
                && Files.isRegularFile(dir.resolve("rejected-1")) && Files.isRegularFile(dir.resolve("rejected-2"))
                || Files.isRegularFile(dir.resolve("server-refused-left"));
    }
    public static void connection(Object owner,UUID uuid,boolean online) {
        LocalMatch match=(LocalMatch)owner;
        var player=match.human(uuid);
        var ballot=match.votePacket().getAsJsonObject("vote_info");
        var state=new JsonObject();
        state.addProperty("name",player.name);state.addProperty("online",online);
        state.addProperty("phase",match.phase.name());state.add("vote",ballot);
        Path dir=Path.of(System.getProperty("salasasa.qa.report"));
        String mark=null;
        if(player.name.equals("SFMTest2") && match.voteKind.equals("end")
                && match.votePhase.equals("voting") && match.approvals.contains(uuid))
            mark=online ? "server-ack-return":"server-ack-left";
        if(player.name.equals("SFMTest1") && !online && match.votePhase.equals("rejected")
                && "refuse".equals(ballot.getAsJsonObject("votes").get(Integer.toString(match.seats.indexOf(player))).getAsString()))
            mark="server-refused-left";
        if(match.phase==LocalMatch.Phase.FINISHED && match.seats.stream().noneMatch(s->s.bot<0&&!s.disconnected))
            mark="server-all-offline-ended";
        try {
            Files.writeString(dir.resolve("server-ballots.jsonl"),state+System.lineSeparator(),
                    StandardOpenOption.CREATE,StandardOpenOption.APPEND);
            if(mark!=null)Files.writeString(dir.resolve(mark),state.toString());
        }catch(IOException e){throw new UncheckedIOException(e);}
    }
}
