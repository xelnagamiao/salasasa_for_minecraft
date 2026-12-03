package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;
import cn.salasasa.platform.SalasasaProtocol;
import com.google.gson.*;
import java.io.*;
import java.math.BigInteger;
import java.nio.file.*;
import java.util.*;

/** Conserved position fixtures for mixed-human/bot arbitration and adjudicated round scores. */
public final class MixedRareOutcomes {
    private static final int FACE=38;
    private static void check(boolean b,String s){if(!b)throw new AssertionError(s);}
    static final class Game implements AutoCloseable {
        final MixedSeatMatrix.Clock clock=new MixedSeatMatrix.Clock();
        final List<JsonObject> events=new ArrayList<>();
        final LocalMatch g;
        final int source;
        final boolean rob;
        final long seed=7307;

        Game(String preset,int source,int[] kinds,boolean rob,String policy){
            this.source=source;this.rob=rob;
            int rotation=new TableRandom(BigInteger.valueOf(seed)).below(4);
            var names=new LinkedHashMap<UUID,String>();var bots=new HashMap<UUID,Integer>();
            for(int i=0;i<4;i++){
                int seat=Math.floorMod(i-rotation,4);UUID id=new UUID(0,seat+1);
                names.put(id,"Seat"+seat);int kind=kinds[Math.floorMod(seat-source,4)];
                if(kind>=0)bots.put(id,kind);
            }
            g=new LocalMatch(clock,events::add,preset,names,bots,obj("random_seed","%064x".formatted(seed),
                    "bot_speed","instant","use_flowers",false,"tactical_call",false,"game_round",1));
            g.start();g.clearWindow();events.clear();
            // Directly select the deployed multiple-ron option; no kind changes after game creation.
            g.config.addProperty("hepai_way",policy);
            g.wall=new LocalWall(g.rule,false,false,new TableRandom(BigInteger.valueOf(41)));
            for(var p:g.seats){p.reset(g.roundTime);p.missing=g.sichuan?1:0;}
            g.called=true;g.turn=source;
        }
        TablePlayer p(int distance){return g.seats.get((source+distance)%4);}
        void give(TablePlayer p,int... ids){
            for(int id:ids) {check(g.wall.tiles.remove(Integer.valueOf(id)),"Fifth copy of "+id);p.hand.add(id);}
        }
        void position(){
            for(int d=1;d<4;d++){
                var p=p(d);
                // The 36/37 ryanmen contains none of the fourth tile used to declare a kakan.
                // Distinct pairs ensure that all three winning hands coexist in one real wall.
                int pair=26+d;
                if(g.sichuan)give(p,21,22,23,24,25,26,31,32,33,36,37,pair,pair);
                else give(p,12,13,14,22,23,24,32,33,34,36,37,pair,pair);
            }
            var declarer=p(0);
            if(rob) {
                for(int n=0;n<3;n++)check(g.wall.tiles.remove(Integer.valueOf(FACE)),"Pung inventory");
                declarer.melds.add(List.of(1,FACE,0,FACE,0,FACE));
                p(3).oldRiver.add(FACE); // Previously called discard, absent from its live river.
            }
            int count=rob?10:13;
            while(declarer.hand.size()<count) {
                int tile=g.wall.tiles.stream().filter(x->x!=FACE && (!g.sichuan || x/10!=1)).findFirst().orElseThrow();
                give(declarer,tile);
            }
            give(declarer,FACE);declarer.drawn=true;
            if(g.riichi)for(int i=0;i<5;i++) {
                g.wall.dora.set(i,g.wall.tiles.get(g.wall.tiles.size()-6-i*2));
                g.wall.ura.set(i,g.wall.tiles.get(g.wall.tiles.size()-5-i*2));
            }
            int total=g.wall.tiles.size()+g.seats.stream().mapToInt(p->p.hand.size()+p.melds.stream().mapToInt(m->m.size()/2).sum()).sum();
            check(total==(g.sichuan?108:136),"Inconsistent physical wall "+total);
            g.handWindow();
        }
        void open(){
            position();var p=p(0);events.clear();
            if(rob)act(p,"jiagang",FACE);
            else cut(p);
            int eligible=rob && g.riichi?2:3;
            check(g.phase==LocalMatch.Phase.CLAIM && g.asks.size()==eligible,"Unexpected responders "+g.phase+" "+g.asks.size());
            for(int d=1;d<=eligible;d++)check(winnerAction(p(d))!=null,"Missing eligible ron #"+d);
            if(eligible==2)check(!g.asks.containsKey(p(3)),"Original discarder was not furiten on the kakan tile");
            var delivered=new HashSet<Integer>();
            for(var e:events){
                var packet=e.getAsJsonObject("packet");if(packet==null)continue;
                var ask=packet.getAsJsonObject("ask_other_action_info");if(ask==null)continue;
                int seat=num(ask,"player_index",-1);
                check(seat>=0 && g.seats.get(seat).id.toString().equals(str(e,"player","")),"Private offer went to another seat");
                check(delivered.add(seat),"Duplicate private claim offer");
            }
            check(delivered.equals(g.asks.keySet().stream().filter(s->s.bot<0).map(g.seats::indexOf)
                    .collect(java.util.stream.Collectors.toSet())),"Missing actionable human offer");
        }
        void cut(TablePlayer p){
            int index=p.hand.size()-1;var req=SalasasaProtocol.cut(g.channel,g.id,p.hand.get(index),index,p.drawn,g.tick);
            req.addProperty("local_hand_index",index);
            if (p.bot < 0) g.action(p.id,req);
            else {
                // A conserved reaction fixture selects its trigger tile. The other three
                // seats still answer through their actual protocol or bot scheduler.
                req.addProperty("action","cut");
                g.accept(p,req);
            }
        }
        String winnerAction(TablePlayer p){
            return LocalMatch.choices(g.asks.get(p)).stream().filter(a->a.startsWith("hu_")).findFirst().orElse(null);
        }
        void act(TablePlayer p,String a,int tile){
            var request=SalasasaProtocol.action(g.channel,g.id,a,tile,0,null,null,g.tick,null);
            if(p.bot<0)g.action(p.id,request);
            else g.accept(p,request);
        }
        void privateViews(){
            for(int i=0;i<4;i++){
                var p=g.seats.get(i);if(p.bot>=0)continue;
                var info=g.snapshot(p).getAsJsonObject("game_info");
                check(num(info,"view_player_index",-1)==i,"View rotated unexpectedly");
                for(var x:info.getAsJsonArray("players_info")){
                    var d=x.getAsJsonObject();
                    check((num(d,"player_index",-1)==i)==d.has("hand_tiles"),"Another player's private hand leaked");
                }
            }
        }
        List<Integer> scores(){return g.seats.stream().map(p->p.score).toList();}
        List<JsonObject> results(){return g.settlements.stream().map(j->j.getAsJsonObject("show_result_info")).toList();}
        void readyUntil(int desired) throws Exception {
            for(int n=0;n<100 && g.roundWinners.size()<desired;n++){
                check(g.phase==LocalMatch.Phase.READY,"Expected staged acknowledgement");
                var p=g.asks.keySet().stream().filter(s->s.bot<0&&!s.disconnected).findFirst();
                if(p.isPresent())act(p.get(),"ready",0);else clock.next();
            }
            check(g.roundWinners.size()==desired,"Unconfirmed remaining winner");
        }
        public void close(){clock.shutdownNow();}
    }

    static void verifyDeltas(Game t,List<Integer> before) {
        var g=t.g;var after=t.scores();int[] actual=new int[4];
        for(var r:t.results()){
            var scores=r.getAsJsonObject("score_changes");if(scores==null)continue;
            for(int i=0;i<4;i++)actual[i]+=num(scores,""+i,0);
        }
        for(int i=0;i<4;i++)check(actual[g.riichi?g.seats.get(i).original:i]==after.get(i)-before.get(i),
                "Wrong published payment for seat "+i);
    }

    private static JsonObject exhaustion(String preset,int source,int robot) throws Exception {
        int[] roles={-1,-1,robot,-1};
        try(var t=new Game(preset,source,roles,false,"multi_ron")){
            t.position();
            var g=t.g;var p=t.p(0);
            int finalDiscard=g.sichuan?19:47;
            g.wall.tiles.addFirst(p.hand.removeLast());t.give(p,finalDiscard);
            // Transfer every physical live-wall copy to real rivers. Riichi's dead wall stays intact.
            int previous=0;
            while(g.wall.remaining()>0){
                int tile=g.wall.draw(false);var who=t.p(previous++%4);
                who.oldRiver.add(tile);who.river.add(tile);who.sideways.add(false);
            }
            g.turn=source;g.handWindow();
            if(g.riichi)g.action(t.p(3).id,obj("type","gamestate/riichi/set_ryuukyoku_tenpai",
                    "gamestate_id",g.id,"tenpai",false));
            var before=t.scores();
            g.connection(t.p(3).id,false);
            t.cut(p);
            check(g.outcome.equals(g.riichi?"ryuukyoku":"liuju") && g.phase==LocalMatch.Phase.READY,
                    "Final legal discard did not reach exhaustive draw: "+preset+" "+g.phase+"/"+g.outcome);
            g.connection(t.p(3).id,true);
            t.privateViews();verifyDeltas(t,before);
            var after=t.scores();
            if(g.gb)check(before.equals(after),"Guobiao charged an exhaustive draw");
            if(g.riichi){
                var result=t.results().getLast();
                var hands=result.getAsJsonObject("tenpai_hands");
                check(hands.has(""+g.seats.indexOf(t.p(1))) && hands.has(""+g.seats.indexOf(t.p(2)))
                        && !hands.has(""+g.seats.indexOf(t.p(3))),"Disclosure after offline declaration was wrong");
                int total=0;for(int i=0;i<4;i++)total+=Math.max(0,after.get(i)-before.get(i));
                check(total==3000,"Riichi noten pool was not 3000");
            }
            check(after.stream().mapToInt(Integer::intValue).sum()==before.stream().mapToInt(Integer::intValue).sum(),
                    "Exhaustive pool not conserved");
            return obj("case","last_discard_and_return","preset",preset,"source",source,"robot",robot,
                    "outcome",g.outcome,"score_before",before,"score_after",after);
        }
    }

    private static void voteToEnd(Game t) throws Exception {
        var online=t.g.seats.stream().filter(s->s.bot<0&&!s.disconnected).toList();
        t.g.action(online.getFirst().id,SalasasaProtocol.vote(t.g.id,"end"));
        for(int i=1;i<online.size();i++)t.g.action(online.get(i).id,SalasasaProtocol.vote(t.g.id,"agree"));
        for(int n=0;n<100 && t.g.phase!=LocalMatch.Phase.FINISHED;n++)t.clock.next();
        check(t.g.phase==LocalMatch.Phase.FINISHED,"End vote never finished");
    }

    private static void terminalReplay(Game t){
        var scores=t.scores();int results=t.results().size(),tick=t.g.tick;
        t.g.end();
        t.g.connection(t.p(0).id,true);
        boolean blocked=false;
        try{t.act(t.p(0),"ready",0);}catch(IllegalArgumentException e){blocked=true;}
        check(blocked && t.scores().equals(scores) && results==t.results().size() && tick==t.g.tick
                && t.events.stream().filter(e->str(e,"event","").equals("ended")).count()==1,
                "A late confirmation or reconnection reopened or re-paid the terminal match");
        for(var e:t.events){
            var pkt=e.getAsJsonObject("packet");if(pkt==null || !pkt.has("game_end_info"))continue;
            var rows=pkt.getAsJsonObject("game_end_info").getAsJsonObject("player_final_data");
            for(int i=0;i<4;i++)check(num(rows.getAsJsonObject(""+i),"score",Integer.MIN_VALUE)==scores.get(i),"Final board score diverged");
        }
    }

    private static JsonObject exitAfterAwards(String mode,boolean baseline) throws Exception {
        int[] roles={-1,-1,2,3};
        try(var t=new Game("majsoul",0,roles,false,"multi_ron")){
            var g=t.g;t.open();
            var before=t.scores();
            t.act(t.p(1),t.winnerAction(t.p(1)),0);
            while(g.phase==LocalMatch.Phase.CLAIM)t.clock.next();
            var result=t.results().getFirst();
            int confirmed=result.getAsJsonObject("simultaneous_hu_hands").size();
            check(confirmed==3 && g.roundWinners.size()==1,"Expected first of three staged winners");
            if(mode.startsWith("one")||mode.equals("all_disconnect"))g.connection(t.p(1).id,false);
            if(mode.equals("all_disconnect")){
                g.connection(t.p(0).id,false);
                check(g.phase==LocalMatch.Phase.FINISHED,"Unattended match remained running");
            }else if(mode.equals("vote_end"))voteToEnd(t);
            else {
                if(mode.equals("one_returns"))g.connection(t.p(1).id,true);
                t.readyUntil(confirmed);
                g.end();
            }
            terminalReplay(t);
            if(!baseline)check(g.roundWinners.size()==confirmed
                    && t.scores().equals(List.of(5700,32700,32700,28900)),"Confirmed ron was not paid on "+mode);
            return obj("case","majsoul_staged_"+mode,"preset","majsoul",
                    "confirmed_winners",confirmed,"awards_posted",g.roundWinners.size(),"score_before",before,
                    "score_after",t.scores(),"phase",g.phase.toString());
        }
    }

    private static JsonObject sichuanEnd(String mode, boolean baseline) throws Exception {
        try(var t=new Game("sichuan",0,new int[]{-1,-1,0,-1},true,"multi_ron")){
            var g=t.g;t.open();
            var before=t.scores();
            t.act(t.p(1),t.winnerAction(t.p(1)),0);t.act(t.p(3),t.winnerAction(t.p(3)),0);
            while(g.phase==LocalMatch.Phase.CLAIM)t.clock.next();
            check(g.roundWinners.size()==2 && t.scores().equals(before),"Two wins should be deferred");
            if(mode.equals("all_disconnect")) {
                for(var p:g.seats)if(p.bot<0)g.connection(p.id,false);
            }else if(mode.equals("vote_end"))voteToEnd(t);
            else {g.settleDeferred();g.end();}
            terminalReplay(t);verifyDeltas(t,before);
            if(!baseline)check(t.p(0).score<before.get(0) && t.p(1).score>before.get(1) && t.p(3).score>before.get(3),
                    "Confirmed blood battle results remained unpaid on "+mode);
            return obj("case","sichuan_deferred_"+mode,"score_before",before,"score_after",t.scores(),"phase",g.phase.toString());
        }
    }

    private static JsonObject pendingDeparture(String preset,int source,int robot,boolean returns)throws Exception{
        try(var t=new Game(preset,source,new int[]{-1,-1,robot,-1},false,"multi_ron")){
            var g=t.g;t.open();var before=t.scores();
            var seat=t.p(1);int tick=g.tick;String ron=t.winnerAction(seat);
            t.act(t.p(3),t.winnerAction(t.p(3)),0);
            g.connection(seat.id,false);
            if(returns){
                g.connection(seat.id,true);
                check(g.tick==tick && t.winnerAction(seat).equals(ron),"Pending hu was lost on immediate return");
                t.act(seat,ron,0);
            }
            while(g.phase==LocalMatch.Phase.CLAIM)t.clock.next();
            g.connection(seat.id,true);
            boolean rejected=false;
            try{g.action(seat.id,SalasasaProtocol.action(g.channel,g.id,ron,0,0,null,null,tick,null));}
            catch(IllegalArgumentException ex){rejected=true;}
            check(rejected,"Late replay was able to claim another win");
            var winners=new ArrayList<Integer>();
            if(returns)winners.add(g.seats.indexOf(seat));
            if(robot!=0)winners.add(g.seats.indexOf(t.p(2)));
            winners.add(g.seats.indexOf(t.p(3)));
            if(g.gb && winners.size()>1)winners.subList(1,winners.size()).clear();
            if(g.riichi)t.readyUntil(winners.size());
            if(g.sichuan)g.settleDeferred();
            check(winners.equals(g.roundWinners),"Offline/returned claimant changed the wrong outcome");
            t.privateViews();verifyDeltas(t,before);
            return obj("case",returns?"pending_hu_immediate_return":"pending_hu_offline_timeout","preset",preset,
                    "source",source,"robot",robot,"winners",winners,"score_after",t.scores());
        }
    }

    private static void checkInventory(Game t,int physicalWinningTile,int repeatedWinnerCopies) {
        var stock=new HashMap<Integer,Integer>();var g=t.g;
        for(int tile:g.wall.tiles)stock.merge(tile,1,Integer::sum);
        for(var p:g.seats){
            for(int tile:p.hand)stock.merge(tile,1,Integer::sum);
            for(int tile:p.river)stock.merge(tile,1,Integer::sum);
            for(var mask:p.melds)for(int i=1;i<mask.size();i+=2)stock.merge(mask.get(i),1,Integer::sum);
        }
        // Each ron hand contains the displayed winning tile; multiple winners share one physical copy.
        stock.merge(physicalWinningTile,-repeatedWinnerCopies,Integer::sum);
        check(stock.size()==27&&stock.values().stream().allMatch(n->n==4),"Unbalanced Sichuan physical inventory");
    }

    private static JsonObject robbedInventory(String preset,boolean robbed,boolean baseline,Path folder)throws Exception{
        try(var t=new Game(preset,0,new int[]{-1,-1,0,-1},true,"multi_ron")){
            var g=t.g;t.open();var source=t.p(0);int oldHand=source.hand.size(),oldWall=g.wall.remaining();
            var river=List.copyOf(source.river);var live=t.g.seats.stream().filter(p->p.bot<0).toList();
            var capture=new ArrayList<JsonObject>();
            for(var p:live)capture.add(obj("stage","before","viewer",g.seats.indexOf(p),"packet",g.snapshot(p)));
            t.events.clear();
            for(int distance:List.of(3,1)){
                var who=t.p(distance);t.act(who,robbed?t.winnerAction(who):"pass",0);
            }
            while(g.phase==LocalMatch.Phase.CLAIM)t.clock.next();
            for(var e:t.events){
                var packet=e.getAsJsonObject("packet");if(packet==null)continue;
                UUID id=UUID.fromString(str(e,"player",""));
                capture.add(obj("stage","wire","viewer",g.seats.indexOf(g.identities.get(id)),"packet",packet));
            }
            t.privateViews();
            for(var p:live)capture.add(obj("stage","after","viewer",g.seats.indexOf(p),"packet",g.snapshot(p)));
            check(source.river.equals(river) && g.wall.remaining()==oldWall-1 && g.turn==0,
                    "Robbed or unrobbed kong moved the wrong river/wall/current player");
            int count=source.count(FACE);
            // In both legal branches the source consumes the fourth copy and takes exactly one draw
            // (a normal turn after both winners, or the kong replacement when everyone passes).
            if(!baseline || !robbed) {
                checkInventory(t,FACE,robbed?1:0);
                check(source.hand.size()==oldHand && count==0 && source.drawn,"Robbed fourth tile remained in the caller's hand");
                check(source.melds.getFirst().size()==(robbed?6:8) && g.kongs==(robbed?0:1),"Incorrect declared pung/kong");
                check(t.p(1).hand.size()==(robbed?14:13) && t.p(3).hand.size()==(robbed?14:13),"Winning hands not reconciled");
                for(var p:live) {
                    long markers=capture.stream().filter(r->str(r,"stage","").equals("wire") && num(r,"viewer",-1)==g.seats.indexOf(p))
                            .map(r->r.getAsJsonObject("packet").getAsJsonObject("show_result_info"))
                            .filter(j->j!=null && j.has("local_robbed_hand_count")).count();
                    check(markers==(robbed?1:0),"Physical tile was consumed more than once for a recipient");
                }
            }
            String name=preset+(robbed?"-robbed":"-passed");
            if(folder!=null){
                Files.createDirectories(folder);
                try(var out=Files.newBufferedWriter(folder.resolve(name+".jsonl"))){
                    for(var entry:capture){entry.addProperty("case",name);entry.addProperty("source",0);
                        out.write(entry.toString());out.newLine();}
                }
            }
            return obj("case",name,"source_hand_before",oldHand,"source_hand_after",source.hand.size(),"source_remaining_38",count,
                    "winner1_hand_after",t.p(1).hand.size(),"winner2_hand_after",t.p(3).hand.size(),"wall_before",oldWall,
                    "wall_after",g.wall.remaining(),"meld",source.melds.getFirst(),"wins",g.roundWinners,"next_actor",g.turn);
        }
    }

    private static JsonObject exercise(String preset,int source,int[] roles,boolean rob,String policy,
                                       boolean lowerClaim,boolean disconnect,boolean botsFirst) throws Exception {
        try(var t=new Game(preset,source,roles,rob,policy)){
            var g=t.g;t.open();t.privateViews();
            var before=t.scores();
            var expected=new ArrayList<Integer>();
            for(int d=1;d<4;d++) {
                var p=t.p(d);
                if(g.asks.containsKey(p) && (d!=1 || !lowerClaim) && p.bot!=0)expected.add(g.seats.indexOf(p));
            }
            boolean abort=expected.size()==3 && policy.equals("three_ron_abort") && g.riichi;
            if(abort)expected.clear();
            if((g.gb || g.riichi && policy.equals("head_bump")) && expected.size()>1)expected.subList(1,expected.size()).clear();
            if(botsFirst)while(g.asks.keySet().stream().anyMatch(p->p.bot>=0))t.clock.next();
            // Distant human responds first. Optional closer chi must lose to any eligible ron.
            for(int d=3;d>=1;d--){
                var p=t.p(d);if(p.bot>=0 || !g.asks.containsKey(p))continue;
                String a=t.winnerAction(p);
                if(d==1 && lowerClaim)a=LocalMatch.choices(g.asks.get(p)).stream().filter(x->x.startsWith("chi_")).findFirst().orElseThrow();
                t.act(p,a,0);
            }
            while(g.phase==LocalMatch.Phase.CLAIM)t.clock.next();
            if(!abort && disconnect){
                // Quit during settlement after the first confirmed ron; a distinct human stays.
                g.connection(t.p(1).id,false);
                check(g.phase!=LocalMatch.Phase.FINISHED,"A single departure ended the table");
            }
            if(g.riichi&&!abort)t.readyUntil(expected.size());
            check(g.roundWinners.equals(expected),"Expected winners "+expected+" but got "+g.roundWinners);
            if(rob) {
                check(g.kongs==0 && t.p(0).melds.size()==1 && t.p(0).melds.getFirst().size()==6,"Robbed kong was completed");
                check(t.results().stream().filter(r->num(r,"hepai_player_index",-1)>=0).allMatch(r->flag(r,"is_qianggang",false)),
                        "Winning result lost chankan adjudication");
            }
            if(g.sichuan && !expected.isEmpty()){
                if(expected.size()<3)check(t.scores().equals(before),"Blood battle was charged before deferred settlement");
                g.settleDeferred();
            }
            var after=t.scores();
            check(before.stream().mapToInt(Integer::intValue).sum()==after.stream().mapToInt(Integer::intValue).sum(),"Score conservation");
            if(abort){
                check(g.outcome.equals("three_ron_abort") && before.equals(after),"Tenhou triple ron was charged");
            }else{
                check(after.get(source)<before.get(source),"Discarder was not charged");
                for(int winner:expected)check(after.get(winner)>before.get(winner),"Winner did not receive payment");
                for(int i=0;i<4;i++) {
                    if(i!=source && !expected.contains(i) && !g.gb)check(after.get(i).equals(before.get(i)),"Uninvolved non-GB seat paid");
                }
            }
            int[] projected=new int[4];
            for(var r:t.results()){
                var scores=r.getAsJsonObject("score_changes");if(scores==null)continue;
                for(int i=0;i<4;i++)projected[i]+=num(scores,""+i,0);
            }
            for(int i=0;i<4;i++)check(projected[g.riichi?g.seats.get(i).original:i]==after.get(i)-before.get(i),
                    "Settlement deltas differ from actual balance "+i+" "+Arrays.toString(projected)+" vs "+before+" "+after);
            t.privateViews();
            return obj("preset",preset,"source",source,"roles_from_source",roles,"rob",rob,"policy",policy,
                    "lower_chi",lowerClaim,"human_leaves_result",disconnect,"bots_first",botsFirst,
                    "winners",expected,"score_before",before,"score_after",after,"result_count",t.results().size(),
                    "outcome",g.outcome);
        }
    }

    private static JsonObject observedFinalAfterBothLeave() throws Exception {
        try(var t=new Game("majsoul",0,new int[]{-1,-1,2,3},false,"multi_ron")){
            t.open();
            UUID spectator=new UUID(0,901);
            t.g.watch(spectator,t.p(1).id);
            t.act(t.p(1),t.winnerAction(t.p(1)),0);
            while(t.g.phase==LocalMatch.Phase.CLAIM)t.clock.next();
            check(t.g.roundWinners.size()==1 && t.results().getFirst().getAsJsonObject("simultaneous_hu_hands").size()==3,
                    "Three confirmed wins must be awaiting presentation");
            t.events.clear();
            t.g.connection(t.p(0).id,false);t.g.connection(t.p(1).id,false);
            var finalEvents=t.events.stream().filter(e->e.has("packet") && e.getAsJsonObject("packet").has("game_end_info")).toList();
            check(finalEvents.size()==1 && str(finalEvents.getFirst(),"player","").equals(spectator.toString()),
                    "The lone watcher should receive the final standings");
            terminalReplay(t);
            check(t.scores().equals(List.of(5700,32700,32700,28900)),"Incorrect watcher balances");
            return obj("engine_case","watcher_remains_after_both_leave","confirmed_winners",3,"standings",t.scores(),
                    "packets_to_remaining_watcher",1,"packets_to_departed_humans",0,"room_ended",true);
        }
    }
    public static void main(String[] args)throws Exception {
        if(args.length==2 && args[0].equals("--observed-last-exit")){
            Files.writeString(Path.of(args[1]),observedFinalAfterBothLeave().toString());return;
        }
        Path file=Path.of(args[0]);Files.createDirectories(file.getParent());
        try(var out=Files.newBufferedWriter(file)) {
            for(int source=0;source<4;source++)for(boolean botsFirst:List.of(false,true)){
                for(int kind:List.of(0,2,3)){
                    int[] roles={-1,-1,kind,-1};
                    for(String preset:List.of("beginner","majsoul","tenhou","sichuan","sichuan_exchange")){
                        boolean chinese=preset.startsWith("sichuan");
                        for(boolean rob:List.of(false,true)){
                            boolean lower=!rob && !chinese;
                            String policy=preset.equals("tenhou")?"three_ron_abort":"multi_ron";
                            write(out,preset,source,roles,rob,policy,lower,!chinese,botsFirst);
                        }
                    }
                }
                for(String mode:List.of("multi_ron","head_bump","three_ron_abort")) {
                    int[] twoBots={-1,-1,2,3};
                    write(out,"tenhou",source,twoBots,false,mode,false,true,botsFirst);
                    write(out,"majsoul",source,twoBots,true,mode,false,true,botsFirst);
                }
            }
            for(String preset:List.of("beginner","majsoul","tenhou","sichuan","sichuan_exchange"))
                for(int s=0;s<4;s++)for(int bot:List.of(0,2,3)){
                    out.write(exhaustion(preset,s,bot).toString());out.newLine();out.flush();
                }
            boolean baseline=args.length>2 && args[2].equals("baseline");
            for(String mode:List.of("one_leaves","one_returns","all_disconnect","vote_end")){
                out.write(exitAfterAwards(mode,baseline).toString());out.newLine();
            }
            for(String mode:List.of("ordinary","vote_end","all_disconnect")){
                out.write(sichuanEnd(mode,baseline).toString());out.newLine();
            }
            for(String preset:List.of("sichuan","sichuan_exchange"))for(boolean robbed:List.of(false,true)){
                out.write(robbedInventory(preset,robbed,baseline,args.length>1?Path.of(args[1]):null).toString());out.newLine();
            }
            for(String preset:List.of("beginner","majsoul","tenhou","sichuan","sichuan_exchange"))
                for(int s=0;s<4;s++)for(int bot:List.of(0,2,3))for(boolean returns:List.of(false,true)){
                    out.write(pendingDeparture(preset,s,bot,returns).toString());out.newLine();
                }
        }
    }
    private static void write(BufferedWriter out,String preset,int source,int[] roles,boolean rob,String policy,
                              boolean lower,boolean disconnect,boolean botsFirst)throws Exception{
        try {
            var r=exercise(preset,source,roles,rob,policy,lower,disconnect,botsFirst);out.write(r.toString());out.newLine();out.flush();
        } catch(Throwable e) {throw new AssertionError(preset+" source="+source+" roles="+Arrays.toString(roles)+" rob="+rob+" policy="+policy+" lower="+lower+" botsFirst="+botsFirst,e);}
    }
}
