package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;

import cn.salasasa.platform.SalasasaProtocol;
import cn.satori.mahjong.TableSession;
import com.google.gson.JsonObject;
import java.lang.reflect.Field;
import java.math.BigInteger;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Test-only observation on a running two-human Minecraft table and its real rules mailbox. */
public final class HostedEndingProbe {
    public static final boolean ENABLED=Boolean.getBoolean("salasasa.qa.endingOnExit");
    public static final boolean WATCHING=Boolean.getBoolean("salasasa.qa.endingWitness");
    public static void clientReceived(JsonObject packet) {
        if(!ENABLED)return;
        var result=packet.getAsJsonObject("show_result_info");
        boolean award=result!=null && result.has("simultaneous_hu_hands")
                && result.getAsJsonObject("simultaneous_hu_hands").size()==3;
        if(!award && !packet.has("game_end_info"))return;
        try {
            String side=System.getProperty("salasasa.qa.seatReload");
            java.nio.file.Files.writeString(java.nio.file.Path.of(System.getProperty("salasasa.qa.report"),
                    side+(award?"-received-award":"-received-final")), "true");
        }catch(java.io.IOException e){throw new java.io.UncheckedIOException(e);}
    }
    private static Field field(Class<?> type,String name) {
        try {
            Field field=type.getDeclaredField(name);field.setAccessible(true);return field;
        } catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private static Object read(Object o,String name){
        try{return field(o.getClass(),name).get(o);}catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static boolean closed(TableSession session){return read(session,"engine")==null;}
    public volatile boolean awarded,ended;
    public final JsonObject audit=new JsonObject();
    private final Set<Integer> firstRecipients=new TreeSet<>();
    private int endPackets;

    public void start(TableSession session) {
        var host=(LocalRulesHost)read(session,"engine");
        var executor=(ScheduledExecutorService)read(host,"executor");
        executor.execute(()->{
            try{
                LocalMatch match=(LocalMatch)read(host,"match");
                var original=match.output;
                // Authenticating and reconnecting the spectator can span real turns or whole hands.
                var openingScores=match.seats.stream().map(p->p.score).toList();
                int priorSettlements=match.settlements.size();
                Consumer<JsonObject> observe=e->{
                    original.accept(e);
                    var packet=e.getAsJsonObject("packet");
                    if(packet!=null && packet.has("show_result_info") && e.has("player")){
                        int seat=match.seats.indexOf(match.identities.get(UUID.fromString(str(e,"player",""))));
                        var result=packet.getAsJsonObject("show_result_info");
                        if(result.has("simultaneous_hu_hands") && result.getAsJsonObject("simultaneous_hu_hands").size()==3){
                            if(seat>=0)firstRecipients.add(seat);
                            if(firstRecipients.size()==2)awarded=true;
                        }
                    }
                    if(packet!=null && packet.has("game_end_info"))endPackets++;
                    if(str(e,"event","").equals("ended")){
                        require(match.roundWinners.size()==3 && match.phase==LocalMatch.Phase.FINISHED,"Pending ron lost");
                        var scores=match.seats.stream().map(s->s.score).toList();
                        var delta=new int[4];
                        for(var result:match.settlements.subList(priorSettlements,match.settlements.size())){
                            var changes=result.getAsJsonObject("show_result_info").getAsJsonObject("score_changes");
                            if(changes!=null)for(int i=0;i<4;i++)delta[i]+=num(changes,""+match.seats.get(i).original,0);
                        }
                        var expected=new ArrayList<Integer>();
                        for(int i=0;i<4;i++)expected.add(openingScores.get(i)+delta[i]);
                        if(WATCHING){
                            var receipt=obj("phase",match.phase.name(),"winnerCount",match.roundWinners.size(),
                                    "openingScores",openingScores,"scores",scores,"expectedAfterThreeAwards",expected,
                                    "tabledScoresFromPriorResults",priorSettlements,
                                    "allHumansDisconnected",match.seats.stream().allMatch(p->p.bot>=0||p.disconnected),
                                    "terminalPacketCount",endPackets,"awardRecipients",firstRecipients);
                            try {
                                java.nio.file.Files.writeString(java.nio.file.Path.of(System.getProperty("salasasa.qa.report"),
                                        "engine-terminal-receipt.json"),receipt.toString());
                            } catch(java.io.IOException err){throw new java.io.UncheckedIOException(err);}
                        }
                        require(scores.equals(expected),"Final balance disagrees with all three settlements: "+scores+" "+expected);
                        require(endPackets==(WATCHING?1:0) && match.seats.stream().allMatch(p->p.bot>=0 || p.disconnected),"Wrong number of terminal packets");
                        audit.add("winners",obj("v",match.roundWinners).get("v"));
                        audit.add("scores",obj("v",scores).get("v"));
                        audit.add("scoresBeforeTripleRon",obj("v",openingScores).get("v"));
                        audit.add("sumOfPublishedPayments",obj("v",delta).get("v"));
                        audit.add("humanRecipientsOfTripleRonNotice",obj("v",firstRecipients).get("v"));
                        audit.addProperty("finalPacketsForAbsentSeats",0);
                        audit.addProperty("finalPacketsToWatcher",endPackets);
                        audit.addProperty("endedDeliveredToRoomMailbox",true);
                        ended=true;
                    }
                };
                field(LocalMatch.class,"output").set(match,observe);
                var humans=match.seats.stream().filter(p->p.bot<0).toList();
                require(humans.size()==2 && match.riichi,"Wrong live table");
                var source=humans.getFirst();int turn=match.seats.indexOf(source);
                match.clearWindow();match.config.addProperty("hepai_way","multi_ron");
                match.config.addProperty("tactical_call",false);
                match.wall=new LocalWall(match.rule,false,false,new TableRandom(BigInteger.valueOf(41)));
                for(var p:match.seats)p.reset(match.roundTime);
                match.called=true;match.turn=turn;
                for(int d=1;d<4;d++){
                    var p=match.seats.get((turn+d)%4);int pair=26+d;
                    give(match,p,12,13,14,22,23,24,32,33,34,36,37,pair,pair);
                }
                while(source.hand.size()<13)give(match,source,match.wall.tiles.stream().filter(n->n!=38).findFirst().orElseThrow());
                give(match,source,38);source.drawn=true;
                for(int i=0;i<5;i++){
                    match.wall.dora.set(i,match.wall.tiles.get(match.wall.tiles.size()-6-i*2));
                    match.wall.ura.set(i,match.wall.tiles.get(match.wall.tiles.size()-5-i*2));
                }
                require(match.wall.tiles.size()+match.seats.stream().mapToInt(s->s.hand.size()).sum()==136,"Physical inventory");
                match.handWindow();match.seats.stream().filter(p->p.bot<0).forEach(match::sendSnapshot);
                var cut=SalasasaProtocol.cut(match.channel,match.id,38,13,true,match.tick);cut.addProperty("local_hand_index",13);
                match.action(source.id,cut);
                var winner=humans.getLast();
                var ron=LocalMatch.choices(match.asks.get(winner)).stream().filter(a->a.startsWith("hu_")).findFirst().orElseThrow();
                host.action(winner.id,SalasasaProtocol.action(match.channel,match.id,ron,0,0,null,null,match.tick,null));
                audit.addProperty("source",turn);
            }catch(Throwable problem){problem.printStackTrace();throw new AssertionError(problem);}
        });
    }
    private static void give(LocalMatch match,TablePlayer p,int... tiles){
        for(int t:tiles){require(match.wall.tiles.remove(Integer.valueOf(t)),"Fifth physical tile "+t);p.hand.add(t);}
    }
}
