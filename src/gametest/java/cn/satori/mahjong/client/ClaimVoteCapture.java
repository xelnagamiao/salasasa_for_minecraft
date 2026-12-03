package cn.satori.mahjong.client;

import cn.salasasa.platform.SalasasaProtocol;
import com.google.gson.*;
import net.minecraft.client.Minecraft;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.*;

/** Native QA: two private claims on one naturally shuffled discard, cold TCP rejoin and votes. */
final class ClaimVoteCapture {
    private final int peer, humans, tile;
    private final Path dir;
    private final Consumer<String> note;
    private final BiConsumer<Minecraft,String> photo;
    private final boolean rejoined;
    private boolean offered, voting, castPause, castResume, scoreOpen, closedScores, finished, ending;
    private int tick, openingTick=-1, claimTick=-1, returnedAt=-1, steps;
    private long scoreSince;
    private boolean pauseTried, pauseVerified, resumeChecked;
    private long pauseSample, frozenLeft;
    private final boolean oldPause = Boolean.getBoolean("salasasa.qa.oldPause");
    private final boolean membership = Boolean.getBoolean("salasasa.qa.voteMembership");
    private final boolean returningVoter;
    private String game="";
    private final RejoinWaitCapture waitOrder;
    private static final Gson GSON=new Gson();

    ClaimVoteCapture(int peer,int humans,Path dir,Consumer<String> note,BiConsumer<Minecraft,String> photo) {
        this.peer=peer;this.humans=humans;this.dir=dir;this.note=note;this.photo=photo;
        waitOrder=Boolean.getBoolean("salasasa.qa.rejoinWait")
                ? new RejoinWaitCapture(peer,dir,photo) : null;
        tile="beginner".equals(System.getProperty("salasasa.qa.claim"))?32:29;
        rejoined=peer==2 && Files.isRegularFile(dir.resolve("peer2-rejoin"));
        returningVoter=membership && peer==2 && Files.isRegularFile(dir.resolve("voter-left")) && !rejoined;
    }

    private void write(String file,String text) {
        try {Files.writeString(dir.resolve(file),text);}
        catch(IOException e){throw new UncheckedIOException(e);}
    }
    private String read(String file) {
        try{return Files.readString(dir.resolve(file));}
        catch(IOException e){throw new UncheckedIOException(e);}
    }
    private boolean has(String f){return Files.isRegularFile(dir.resolve(f));}
    private boolean all(String f){for(int i=0;i<humans;i++)if(!has(f+i))return false;return true;}
    private int num(JsonObject o,String k){return TableTools.integer(o,k,-1);}

    void observe(PlayBoard board,JsonObject p) {
        if(waitOrder!=null){waitOrder.packet(board,p);return;}
        if (!game.isEmpty() && !game.equals(board.id))throw new AssertionError("Game changed during the rejoin");
        game=board.id;
        var info=p.getAsJsonObject("game_info");
        if(info!=null){
            int count=0;
            for(var r:info.getAsJsonArray("players_info")) {
                var row=r.getAsJsonObject();
                if(row.has("hand_tiles")){
                    if(num(row,"player_index")!=board.viewer)throw new AssertionError("Wrong private snapshot");
                    if(row.getAsJsonArray("hand_tiles").asList().stream().anyMatch(e->e.getAsInt()<=0))
                        throw new AssertionError("Missing private tile");
                    count++;
                }
            }
            if(count!=1)throw new AssertionError("Private snapshot row count "+count);
            if(rejoined && returnedAt<0){
                if(!read("peer2-rejoin").equals(game))throw new AssertionError("Rejoined another table");
                returnedAt=num(info,"action_tick");
                write("rejoined-private",game+" "+returnedAt);
                note.accept("RESTORED_PRIVATE tick="+returnedAt+" viewer="+board.viewer);
            }
        }
        var act=p.getAsJsonObject("do_action_info");
        if(act!=null&&!act.has("is_claim")){
            var actions=act.getAsJsonArray("action_list").asList().stream().map(JsonElement::getAsString).toList();
            int actor=num(act,"action_player");
            if(actions.stream().anyMatch(a->a.startsWith("deal_")) && act.has("deal_tile")!=(actor==board.viewer))
                throw new AssertionError("Wrong recipient for draw "+actor);
            if(actions.contains("cut") && has("rejoined-private")){
                steps++;
                if(actor==board.viewer)write("new-cut-"+peer,game);
            }
        }
        var a=p.getAsJsonObject("ask_other_action_info");
        if(a!=null&&!a.getAsJsonArray("action_list").isEmpty()){
            if(num(a,"player_index")!=board.viewer)throw new AssertionError("Leaked claim");
            if(!rejoined && !offered && num(a,"cut_tile")==tile && !has("peer2-rejoin")){
                offered=true;claimTick=num(a,"action_tick");
                write("offer-"+peer,claimTick+" "+a.getAsJsonArray("action_list"));
                note.accept("DUAL_CLAIM tick="+claimTick+" viewer="+board.viewer+" "+a.get("action_list"));
            }
        }
        var ask=p.getAsJsonObject("ask_hand_action_info");
        if(ask!=null && ask.has("local_hand_tiles") && num(ask,"player_index")!=board.viewer)
            throw new AssertionError("Leaked hand prompt");
    }

    private boolean click(Minecraft mc,String label) {
        var b=SalasasaClientCapture.buttons(mc).stream().filter(x->x.active&&label.equals(x.getMessage().getString())).findFirst();
        b.ifPresent(x->SalasasaClientCapture.press(mc,x));return b.isPresent();
    }
    private void gamePage(Minecraft mc,SalasasaClient c){
        if(!(mc.screen instanceof SalasasaScreen))c.show(SalasasaClient.Page.GAME);
    }

    void drive(Minecraft mc,SalasasaClient c){
        if(waitOrder!=null){waitOrder.drive(mc,c.board);return;}
        if(mc.player==null || mc.screen==null || ++tick%3!=0)return;
        if(!rejoined && !has("resume-done-"+peer)){
            voteAndScores(mc,c);return;
        }
        if(!all("resume-done-"))return;
        if(membership){membershipAfterResume(c);return;}
        if(ending) {
            if(!finished && System.nanoTime()-scoreSince>=650_000_000L) {
                photo.accept(mc,"settled-scores");write("claim-finished-"+peer,game);finished=true;
            }
            return;
        }
        gamePage(mc,c);
        if(peer==1 && !resumeChecked && !has("first-cut")){
            var cut=SalasasaClientCapture.buttons(mc).stream().filter(b->b.getMessage().getString().equals(PlayBoard.label(tile))).findFirst().orElseThrow();
            if(oldPause && cut.active)throw new AssertionError("Expected lost decision after RC1 paused click");
            if(oldPause) {
                write("lost-prompt-on-resume",game);
                var sync=new JsonObject();sync.addProperty("type","salasasa/resync_hand");
                sync.addProperty("gamestate_id",game);c.action(sync);
            } else if(!cut.active) throw new AssertionError("Resume failed to restore the dealer's discard");
            resumeChecked=true;return;
        }
        if(!has("peer2-rejoin")){
            if(!has("first-cut") && c.board.viewer==0 && click(mc,PlayBoard.label(tile))){
                write("first-cut",game);return;
            }
            if(has("offer-0") && has("offer-2") && peer==2){
                if(!read("offer-0").split(" ")[0].equals(Integer.toString(claimTick)))
                    throw new AssertionError("Claimants received different ticks");
                write("peer2-rejoin",game);mc.stop();
            }
            return;
        }
        if(!has("rejoined-private"))return;
        if(!c.tools.ledger.hands().isEmpty() && has("new-cut-"+peer) && !finished){
            gamePage(mc,c);
            if(!click(mc,"计分板"))return;
            write("ledger-end-"+peer,GSON.toJson(new Object[]{c.tools.ledger.players(),c.tools.ledger.hands()}));
            ending=true;scoreSince=System.nanoTime();
            return;
        }
        if(tick%6!=0)return;
        // Take a real legal claim after the disconnected caller's response is settled.
        var bs=SalasasaClientCapture.buttons(mc);
        if(steps<2) for(var b:bs)if(b.active && (b.getMessage().getString().startsWith("吃") || "碰".equals(b.getMessage().getString()))){
            SalasasaClientCapture.press(mc,b);return;
        }
        if(click(mc,"过")||click(mc,"跳过")||click(mc,"准备"))return;
        bs.stream().filter(b->b.active&&b.getY()==mc.screen.height-24).findFirst()
                .ifPresent(b->SalasasaClientCapture.press(mc,b));
    }

    private void voteAndScores(Minecraft mc,SalasasaClient c) {
        String phase=SalasasaClient.str(c.tools.vote,"phase","idle");
        if(phase.equals("idle") && !voting){
            if(peer==0){c.tools.openGameTab(TableTools.Tab.VOTE);if(click(mc,"发起暂停投票"))voting=true;}
            return;
        }
        if(phase.equals("voting")){
            voting=true;
            if(membership && peer==2 && !returningVoter) {
                if (num(c.tools.vote,"agree")==num(c.tools.vote,"total")-1) {
                    write("voter-left",game);
                    note.accept("Last pending human closed live TCP during ballot");
                    mc.stop();
                }
                return;
            }
            if(peer!=0 && !castPause){c.tools.openGameTab(TableTools.Tab.VOTE);castPause=click(mc,"同意");}
            return;
        }
        if(phase.equals("paused")&&!has("score-"+peer)){
            voting=true;
            if(membership){
                if(!has("voter-left"))throw new AssertionError("Paused before last voter disconnected");
                if(returningVoter)write("voter-rejoined-paused",game);
                write("quorum-paused-"+peer,game);
            }
            if(peer==1 && !pauseVerified) {
                if(!pauseTried){
                    gamePage(mc,c);
                    var b=SalasasaClientCapture.buttons(mc).stream().filter(x->
                            x.getMessage().getString().equals(PlayBoard.label(tile))).findFirst().orElseThrow();
                    if(b.active!=oldPause)throw new AssertionError("Unexpected paused state for discard button: "+b.active);
                    pauseSample=System.nanoTime();frozenLeft=clockLeft(c.board);pauseTried=true;
                    if(oldPause) SalasasaClientCapture.press(mc,b);
                    else {
                        var click=new net.minecraft.client.input.MouseButtonEvent(b.getX()+b.getWidth()/2.0,
                                b.getY()+b.getHeight()/2.0,new net.minecraft.client.input.MouseButtonInfo(0,0));
                        mc.screen.mouseClicked(click,false);
                        mc.screen.mouseReleased(click);
                    }
                    return;
                }
                if(System.nanoTime()-pauseSample<900_000_000L)return;
                long elapsed=frozenLeft-clockLeft(c.board);
                if(oldPause ? elapsed<600_000_000L : elapsed!=0)throw new AssertionError("Clock drift during pause: "+elapsed);
                write("paused-input",oldPause?"RC1 accepted paused click and clock kept decreasing":"Buttons disabled, original prompt retained and displayed time frozen");
                pauseVerified=true;
            }
            if(!scoreOpen){
                gamePage(mc,c);if(!click(mc,"计分板"))return;
                scoreOpen=true;scoreSince=System.nanoTime();return;
            }
            if(System.nanoTime()-scoreSince<600_000_000L)return;
            if(c.tools.ledger.players().stream().anyMatch(Objects::isNull))throw new AssertionError("Scoreboard missing a player");
            write("score-"+peer,GSON.toJson(c.tools.ledger.players()));
            photo.accept(mc,"paused-scores");note.accept("VOTED paused and saw 4 scores");return;
        }
        if(phase.equals("paused") && all("score-") && !closedScores) {
            c.tools.openGameTab(TableTools.Tab.VOTE);
            if(peer!=0 || click(mc,"发起恢复投票"))closedScores=true;
            return;
        }
        if(phase.equals("resume_voting") && peer!=0 && !castResume) {
            c.tools.openGameTab(TableTools.Tab.VOTE);castResume=click(mc,"同意");return;
        }
        if(phase.equals("resume_countdown")){write("countdown-"+peer,game);return;}
        if(phase.equals("idle")&&has("countdown-"+peer)) {
            gamePage(mc,c);write("resume-done-"+peer,game);note.accept("VOTED resumed");
        }
    }

    private void membershipAfterResume(SalasasaClient c) {
        String phase=SalasasaClient.str(c.tools.vote,"phase","idle");
        if(peer==0 && phase.equals("idle") && !has("end-vote-started")){
            write("end-vote-started",game);c.action(SalasasaProtocol.vote(game,"end"));return;
        }
        if(phase.equals("voting") && "end".equals(SalasasaClient.str(c.tools.vote,"vote_type",""))){
            var rows=c.tools.vote.getAsJsonObject("votes");
            if(peer==2 && !has("ack-cast")){
                write("ack-cast",game);c.action(SalasasaProtocol.vote(game,"agree"));
            } else if(peer==2 && "agree".equals(SalasasaClient.str(rows,Integer.toString(c.board.viewer),""))){
                write("ack-leave-request",game);
            }
            if(peer==1 && has("server-ack-return") && !has("refuse-cast")){
                write("refuse-cast",game);c.action(SalasasaProtocol.vote(game,"refuse"));
            }
        }
        if(phase.equals("rejected") && !has("rejected-"+peer)){
            if(!c.tools.vote.getAsJsonObject("votes").asMap().containsValue(new JsonPrimitive("refuse")))
                throw new AssertionError("Rejected without the refusing human's ballot");
            write("rejected-"+peer,game);
        }
    }

    private long clockLeft(PlayBoard b) {
        try {
            var field=PlayBoard.class.getDeclaredField("actionDeadline");field.setAccessible(true);
            long now=System.nanoTime();
            if(!oldPause){var clock=PlayBoard.class.getDeclaredMethod("actionClockNow");clock.setAccessible(true);now=(long)clock.invoke(b);}
            return field.getLong(b)-now;
        } catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
}
