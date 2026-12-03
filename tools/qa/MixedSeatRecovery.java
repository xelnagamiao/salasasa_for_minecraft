package cn.salasasa.local;

import cn.salasasa.platform.SalasasaProtocol;
import com.google.gson.JsonObject;
import java.io.*;
import java.math.BigInteger;
import java.nio.file.*;
import java.util.*;
import static cn.salasasa.local.Wire.*;

/** Short release-JAR protocol scenarios with ordered seats. Pass a fresh output directory. */
public final class MixedSeatRecovery {
    private static final String[] PRESETS={"beginner","intermediate","advanced","majsoul","tenhou","sichuan","sichuan_exchange"};
    private static final int[] KINDS={-1,0,2,3};
    private final Map<String,Integer> totals=new TreeMap<>();
    private final PrintWriter rows;
    private String preset; private int roster;
    private static int kind(int roster,int seat){return KINDS[roster>>(2*seat)&3];}
    private static int humans(int roster){int n=0;for(int i=0;i<4;i++)if(kind(roster,i)<0)n++;return n;}
    private static void check(boolean valid,String what){if(!valid)throw new AssertionError(what);}
    private void record(String scenario,int seat,int other,int detail){
        totals.merge(scenario,1,Integer::sum);
        rows.printf("%s,%d,%d,%s,%d,%d,%d%n",preset,roster,humans(roster),scenario,seat,other,detail);
    }
    private MixedSeatRecovery(PrintWriter rows){this.rows=rows;}
    private static final class Table implements AutoCloseable {
        final MixedSeatMatrix.Clock clock=new MixedSeatMatrix.Clock();
        final List<JsonObject> events=new ArrayList<>();
        final LocalMatch game;
        Table(String preset,int roster,long seed,boolean flowers){
            var names=new LinkedHashMap<UUID,String>();var bots=new HashMap<UUID,Integer>();
            int rotation=new TableRandom(BigInteger.valueOf(seed)).below(4);
            for(int i=0;i<4;i++){
                int seat=(i-rotation+4)%4;var id=new UUID(0,seat+1);
                names.put(id,"QA"+seat);if(kind(roster,seat)>=0)bots.put(id,kind(roster,seat));
            }
            game=new LocalMatch(clock,events::add,preset,names,bots,obj("random_seed","%064x".formatted(seed),
                    "bot_speed","instant","game_round",1,"use_flowers",flowers));
            game.start();
            for(int i=0;i<4;i++)check(game.seats.get(i).id.getLeastSignificantBits()==i+1
                    && game.seats.get(i).bot==kind(roster,i),"Ordered area changed");
        }
        @Override public void close(){clock.shutdownNow();}
        void step() throws Exception{
            var person=game.asks.keySet().stream().filter(p->p.bot<0).findFirst();
            if(person.isEmpty()){clock.next();return;}
            var who=person.get();var options=LocalMatch.choices(game.asks.get(who));
            if(options.contains("cut")){cut(who,legal(who));return;}
            if(options.contains("pass")){act(who,"pass");return;}
            var a=game.automatic(who);
            var tiles=a.has("selectedTiles")?ints(a.getAsJsonArray("selectedTiles")):null;
            game.action(who.id,SalasasaProtocol.action(game.channel,game.id,str(a,"action",""),num(a,"targetTile",0),
                    num(a,"chiComboIndex",0),tiles,null,game.tick,null));
        }
        int legal(TablePlayer p){
            for(int i=p.hand.size()-1;i>=0;i--)if(game.canCut(p,p.hand.get(i),i))return i;
            throw new AssertionError("No legal discard in hand window");
        }
        void act(TablePlayer p,String choice){act(p,choice,0);}
        void act(TablePlayer p,String choice,int tile){
            var cmd=SalasasaProtocol.action(game.channel,game.id,choice,tile,0,null,null,game.tick,null);
            if(p.bot<0)game.action(p.id,cmd);else game.accept(p,cmd);
        }
        void cut(TablePlayer p,int raw){
            var cmd=SalasasaProtocol.cut(game.channel,game.id,p.hand.get(raw),raw,p.drawn&&raw==p.hand.size()-1,game.tick);
            cmd.addProperty("local_hand_index",raw);
            if(p.bot<0)game.action(p.id,cmd);
            else {cmd.addProperty("action","cut");game.accept(p,cmd);}
        }
        void reconnect(TablePlayer who,boolean pending){
            var hand=List.copyOf(who.hand);var ask=game.asks.get(who);int tick=game.tick;
            game.connection(who.id,false);
            check(game.phase!=LocalMatch.Phase.FINISHED,"Unexpected final disconnect");
            events.clear();game.connection(who.id,true);
            check(game.tick==tick && who.hand.equals(hand) && game.asks.get(who)==ask,"Rejoin changed game/hand/pending window");
            int snapshots=0,prompts=0;
            for(var e:events){
                var p=e.getAsJsonObject("packet");if(p==null)continue;
                var info=p.getAsJsonObject("game_info");
                if(info!=null){
                    check(who.id.toString().equals(str(e,"player",""))&&num(info,"view_player_index",-1)==game.seats.indexOf(who),"Private snapshot recipient");
                    int known=0;for(var v:info.getAsJsonArray("players_info")){
                        var row=v.getAsJsonObject();boolean self=num(row,"player_index",-1)==game.seats.indexOf(who);
                        check(self==row.has("hand_tiles"),"Opponent saw private tiles");
                        if(self){known++;check(ints(row.getAsJsonArray("hand_tiles")).equals(hand)
                                && flag(row,"has_draw_slot",false)==who.drawn,"Wrong physical hand or draw slot on return");}
                    }check(known==1,"Missing own row");snapshots++;
                }
                var q=p.getAsJsonObject(game.phase==LocalMatch.Phase.CLAIM?"ask_other_action_info":"ask_hand_action_info");
                if(q!=null){check(pending && who.id.toString().equals(str(e,"player","")) && num(q,"action_tick",-1)==tick
                        && LocalMatch.choices(q).equals(LocalMatch.choices(ask)),"Unexpected restored action list");prompts++;}
            }
            check(snapshots==1 && prompts==(pending?1:0),"Restored snapshots/prompts "+snapshots+"/"+prompts);
        }
        void finalDisconnect(TablePlayer p){
            game.connection(p.id,false);
            check(game.phase==LocalMatch.Phase.FINISHED,"Solo table remained unattended");
            events.clear();game.connection(p.id,true);check(events.isEmpty(),"Finished solo game resurrected");
        }
        void invalidThenCut(TablePlayer who){
            var hand=List.copyOf(who.hand);var river=List.copyOf(who.oldRiver);var ask=game.asks.get(who);
            long due=game.deadlines.get(who);int tick=game.tick,wall=game.wall.remaining();
            var bad=SalasasaProtocol.cut(game.channel,game.id,99,0,false,tick);bad.addProperty("local_hand_index",0);
            events.clear();boolean rejected=false;
            try{game.action(who.id,bad);}catch(IllegalArgumentException ex){rejected=ex.getMessage().equals("无效的弃牌");}
            check(rejected && who.hand.equals(hand) && who.oldRiver.equals(river) && game.tick==tick
                    && game.wall.remaining()==wall && game.asks.get(who)==ask && game.deadlines.get(who)==due,"Invalid cut mutated the live decision");
            var packets=events.stream().filter(e->e.has("packet")).toList();
            check(packets.size()==1 && str(packets.getFirst(),"player","").equals(who.id.toString()),"Retry reached another player");
            var retry=packets.getFirst().getAsJsonObject("packet").getAsJsonObject("ask_hand_action_info");
            check(retry!=null && num(retry,"action_tick",-1)==tick && LocalMatch.choices(retry).equals(LocalMatch.choices(ask))
                    && ints(retry.getAsJsonArray("local_hand_tiles")).equals(hand),"Retry lost its hand or options");
            int raw=legal(who),tile=hand.get(raw);cut(who,raw);
            check(who.oldRiver.size()==river.size()+1 && who.oldRiver.getLast()==tile,"Valid correction was not accepted exactly once");
        }
    }

    private void turns(boolean soloActive) throws Exception {
        int count=humans(roster),required=0,active=0,waiting=0;
        for(int i=0;i<4;i++)if(kind(roster,i)<0)required|=1<<i;
        try(var t=new Table(preset,roster,7307,false)){
            var g=t.game;
            for(int step=0;step<350;step++){
                if(g.phase==LocalMatch.Phase.HAND){
                    int current=g.turn;var actor=g.seats.get(current);
                    if(count==1 && soloActive && actor.bot<0){
                        t.finalDisconnect(actor);record("sole_current_ends",current,-1,0);return;
                    }
                    if(!soloActive){
                        for(int i=0;i<4;i++)if(i!=current && (required&(1<<i))!=0 && (waiting&(1<<i))==0){
                            if(count==1){
                                if(active==required){t.finalDisconnect(g.seats.get(i));record("sole_waiting_ends",i,current,0);return;}
                            }else{
                                t.reconnect(g.seats.get(i),false);record("waiting_reconnect",i,current,0);waiting|=1<<i;
                            }
                        }
                        if(actor.bot<0 && (active&(1<<current))==0){
                            if(count>1){t.reconnect(actor,true);record("current_reconnect",current,-1,0);}
                            t.invalidThenCut(actor);record("invalid_then_legal",current,-1,0);active|=1<<current;
                            if(count>1 && active==required && waiting==required)return;
                            continue;
                        }
                        if(count>1 && active==required && waiting==required)return;
                    }
                }
                t.step();
            }
            throw new AssertionError("Turn roles not reached: "+active+"/"+waiting);
        }
    }

    private void flowers(boolean defer) throws Exception {
        int people=humans(roster),completed=0,required=0;
        for(int i=0;i<4;i++)if(kind(roster,i)<0)required|=1<<i;
        try(var t=new Table(preset,roster,2,true)) {
            var g=t.game;int[] initial=new int[4];
            for(int i=0;i<4;i++){
                var flowers=g.seats.get(i).hand.stream().filter(x->x>=51&&x<=58).toList();
                check(flowers.size()==1,"Seed must deal one flower per seat");initial[i]=flowers.getFirst();
            }
            for(int step=0;step<350;step++){
                var p=g.seats.get(g.turn);int seat=g.turn;
                if(g.phase==LocalMatch.Phase.FLOWERS && p.bot<0){
                    check(LocalMatch.choices(g.asks.get(p)).containsAll(List.of("pass","buhua")),"Missing optional opening replacement");
                    if(people>1){t.reconnect(p,true);record("flower_pending_reconnect",seat,-1,defer?1:0);}
                    if(defer){
                        int n=g.wall.remaining();var before=List.copyOf(p.hand);t.act(p,"pass");
                        check(g.wall.remaining()==n && p.hand.equals(before) && p.flowers.isEmpty(),"Passing consumed a flower");
                        record("opening_flower_deferred",seat,-1,0);
                    }else{replace(t,p,initial[seat]);completed|=1<<seat;record("opening_flower_replaced",seat,-1,0);}
                    continue;
                }
                if(g.phase==LocalMatch.Phase.HAND){
                    if(!defer){
                        check(completed==required && g.turn==0,"Opening did not reach dealer");
                        for(int i=1;i<4;i++)check(g.seats.get(i).hand.size()==13 && !g.seats.get(i).drawn,"Nondealer's thirteenth was separated");
                        return;
                    }
                    if(p.bot<0 && (completed&(1<<seat))==0){
                        check(LocalMatch.choices(g.asks.get(p)).contains("buhua") && p.hand.contains(initial[seat]),"Deferred flower disappeared");
                        replace(t,p,initial[seat]);completed|=1<<seat;
                        check(g.phase==LocalMatch.Phase.HAND && g.turn==seat && LocalMatch.choices(g.asks.get(p)).contains("cut"),
                                "Midturn replacement failed to restore discard permission");
                        record("deferred_flower_replaced_on_turn",seat,-1,0);
                        if(completed==required)return;
                    }
                }
                t.step();
            }
            throw new AssertionError("Missing flower turns "+completed+" / "+required);
        }
    }
    private static void replace(Table t,TablePlayer p,int flower){
        var g=t.game;int old=g.wall.remaining(),handSize=p.hand.size(),seen=g.seats.stream().mapToInt(s->s.flowers.size()).sum();
        int expected=g.wall.tiles.get(g.wall.tiles.size()-(seen%2==0?2:1));
        t.events.clear();t.act(p,"buhua",flower);
        check(p.flowers.getLast()==flower && p.hand.size()==handSize && p.hand.getLast()==expected && g.wall.remaining()==old-1,
                "Replacement wall slot/hand size mismatch");
        int witnesses=0;
        for(var e:t.events){
            var packet=e.getAsJsonObject("packet");if(packet==null)continue;
            var a=packet.getAsJsonObject("do_action_info");
            if(a==null || !a.getAsJsonArray("action_list").asList().contains(new com.google.gson.JsonPrimitive("deal_buhua_tile")))continue;
            boolean mine=str(e,"player","").equals(p.id.toString());
            check(a.has("deal_tile")==mine && (!mine || num(a,"deal_tile",0)==expected),"Flower draw privacy or authoritative face");
            witnesses++;
        }
        check(witnesses==g.seats.stream().filter(s->s.bot<0).count(),"Missing public replacement draw");
    }

    public static void main(String[] args) throws Exception {
        Path out=Path.of(args[0]);Files.createDirectories(out);String mode=args[1];
        int min=args.length>2?Integer.parseInt(args[2]):0,max=args.length>3?Integer.parseInt(args[3]):256;
        try(var rows=new PrintWriter(Files.newBufferedWriter(out.resolve(mode+"-"+min+"-"+max+".csv")))){
            rows.println("preset,ordered_roster,human_count,scenario,seat,other_seat,detail");
            var suite=new MixedSeatRecovery(rows);
            for(String preset:PRESETS){
                suite.preset=preset;
                for(int roster=min;roster<max;roster++){
                    int people=humans(roster);if(people==0)continue;suite.roster=roster;
                    try{
                        if(mode.equals("turns")){
                            suite.turns(false);if(people==1)suite.turns(true);
                        }else if(mode.equals("flowers") && (preset.equals("beginner") || preset.equals("intermediate") || preset.equals("advanced"))){
                            suite.flowers(false);suite.flowers(true);
                        }else if(mode.equals("claims"))suite.claims();
                    }catch(Throwable e){throw new AssertionError(preset+" roster="+roster+" mode="+mode,e);}
                }
                rows.flush();System.out.println("completed "+mode+" "+preset);
            }
            System.out.println(suite.totals);
        }
    }

    private static String offered(Table t, int seat, String prefix) {
        var ask=t.game.asks.get(t.game.seats.get(seat));
        check(ask!=null,"No claim for "+seat);
        return LocalMatch.choices(ask).stream().filter(s->s.startsWith(prefix)).findFirst()
                .orElseThrow(()->new AssertionError("Missing "+prefix+" at "+seat+" in "+LocalMatch.choices(ask)));
    }

    private static void passOthers(Table t, int a, int b) {
        var g=t.game;
        check(g.phase==LocalMatch.Phase.CLAIM,"Expected real discard response window");
        for (var p:List.copyOf(g.asks.keySet())) {
            int seat=g.seats.indexOf(p);
            if(seat!=a && seat!=b)t.act(p,"pass");
        }
    }

    private static void openChiAndPeng(Table t, int source, int pungSeat) {
        openChiAndPeng(t,source,pungSeat,false);
    }

    private static void openChiAndPeng(Table t, int source, int pungSeat, boolean needKong) {
        var g=t.game;
        g.config.addProperty("tactical_call",false);
        List<List<Integer>> hands=g.seats.stream().map(p->List.copyOf(p.hand)).toList();
        int next=(source+1)%4,other=6-source-next-pungSeat;
        int[] target={source,next,other,pungSeat};
        for(int i=0;i<4;i++){
            var p=g.seats.get(target[i]);
            p.hand.clear();p.hand.addAll(hands.get(i));p.drawn=i==0;
        }
        int tile=g.riichi?29:32;
        if(needKong)completeKongHand(g,source,pungSeat,tile);
        g.turn=source;g.handWindow();
        var p=g.seats.get(source);
        int raw=p.hand.indexOf(tile);
        check(raw>=0 && g.canCut(p,p.hand.get(raw),raw),"Claim fixture has no legal offered discard");
        t.cut(p,raw);passOthers(t,next,pungSeat);
        offered(t,next,"chi_");offered(t,pungSeat,"peng");
    }

    private static void completeKongHand(LocalMatch g,int source,int claimant,int face) {
        var hand=g.seats.get(claimant).hand;
        if(Collections.frequency(hand,face)==3)return;
        int spare=hand.stream().filter(x->x!=face).findFirst().orElseThrow();
        int index=hand.indexOf(spare);
        // Exchange the fourth physical copy while preserving the inventory and every hand size.
        int wallIndex=g.wall.tiles.indexOf(face);
        if(wallIndex>=0){
            g.wall.tiles.set(wallIndex,spare);
            if(g.riichi)for(int i=0;i<5;i++){
                if(wallIndex==g.wall.tiles.size()-6-i*2)g.wall.dora.set(i,spare);
                if(wallIndex==g.wall.tiles.size()-5-i*2)g.wall.ura.set(i,spare);
            }
        }else {
            boolean exchanged=false;
            for(int seat=0;seat<4;seat++){
                if(seat==claimant)continue;
                var other=g.seats.get(seat).hand;
                if(Collections.frequency(other,face)<(seat==source?2:1))continue;
                other.set(other.lastIndexOf(face),spare);exchanged=true;break;
            }
            check(exchanged,"Fourth kong tile is missing");
        }
        hand.set(index,face);
    }

    private void submitOnce(Table t,int first,String move,int second) {
        var g=t.game;
        var a=g.seats.get(first);
        var b=g.seats.get(second);
        int tick=g.tick;
        t.reconnect(a,true);
        t.act(a,move);
        check(!g.asks.containsKey(a) && g.asks.containsKey(b) && g.answers.containsKey(a)
                && g.tick==tick,"First reply closed, restarted or duplicated the claim window");
        t.reconnect(a,false);
        boolean rejected=false;
        try {t.act(a,move);}catch(IllegalArgumentException ex){rejected=ex.getMessage().equals("操作窗口已关闭");}
        check(rejected && g.tick==tick && g.asks.containsKey(b) && g.answers.containsKey(a),
                "Returning claimant replayed an answered action");
        t.reconnect(b,true);
    }

    private void chiAndPeng(int source,int pung,int order) throws Exception {
        int chi=(source+1)%4;
        int first=order==0?chi:pung,second=first==chi?pung:chi;
        try(var t=new Table(preset,roster,preset.equals("majsoul")||preset.equals("tenhou")?249:7,false)){
            var g=t.game;
            openChiAndPeng(t,source,pung);
            var a=g.seats.get(first);var b=g.seats.get(second);
            String chiMove=offered(t,chi,"chi_"),pungMove=order==2?"pass":"peng";
            String fa=first==chi?chiMove:pungMove,fb=second==chi?chiMove:pungMove;
            int winner=pungMove.equals("pass")?chi:pung;
            String category;
            if(a.bot<0 && b.bot<0) {
                submitOnce(t,first,fa,second);t.act(b,fb);
                category=order==2?"human_pass_yields_chi":order==0?"human_chi_then_peng":"human_peng_then_chi";
            }else if(a.bot<0) {
                if(humans(roster)>1)t.reconnect(a,true);
                t.act(a,fa);
                String botMove=str(g.automatic(b),"action","");
                t.clock.next();
                winner=first==pung || (second==pung && botMove.equals("peng")) ? pung:chi;
                category="human_responds_before_bot";
            }else {
                t.clock.next();
                check(g.asks.containsKey(b) && g.answers.containsKey(a),"Bot reply lost adjacent human decision");
                String botMove=str(g.answers.get(a),"action","");
                if(humans(roster)>1)t.reconnect(b,true);
                t.act(b,fb);
                winner=second==pung || (first==pung && botMove.equals("peng")) ? pung:chi;
                category="human_responds_after_bot";
            }
            var called=g.seats.get(winner);
            check(g.phase==LocalMatch.Phase.HAND && g.turn==winner && called.melds.size()==1
                    && g.seats.get(source).river.isEmpty() && g.seats.get(source).oldRiver.size()==1,
                    "Winning claim/river/turn wrong: expected="+winner+" actual="+g.turn+" at "+source+"/"+chi+"/"+pung+" order="+order);
            t.cut(called,t.legal(called));
            check(called.oldRiver.size()==1,"Winner cannot discard after the claim");
            record(category,first,second,source);
        }
    }

    private static void give(LocalMatch game, TablePlayer p, int... tiles) {
        for(int tile:tiles) {
            check(game.wall.tiles.remove(Integer.valueOf(tile)),"Hand fixture violates four-copy inventory");
            p.hand.add(tile);
        }
    }

    private static void openDualWin(Table t,int source,int a,int b) {
        var g=t.game;int other=6-source-a-b;
        g.config.addProperty("tactical_call",false);
        g.wall=new LocalWall(g.rule,false,false,new TableRandom(BigInteger.valueOf(3)));
        for(var p:g.seats)p.reset(g.roundTime);
        var aPlayer=g.seats.get(a);aPlayer.missing=3;
        var bPlayer=g.seats.get(b);bPlayer.missing=1;
        give(g,aPlayer,11,12,13,14,15,16,17,18,19,21,22,23,25);
        give(g,bPlayer,31,32,33,34,35,36,37,38,39,26,27,28,25);
        var discarder=g.seats.get(source);give(g,discarder,25);
        for(int index:new int[]{source,other}) {
            var p=g.seats.get(index);p.missing=3;
            while(p.hand.size()<(index==source?14:13)) {
                int tile=g.wall.tiles.stream().filter(x->x!=25 && x<30).findFirst().orElseThrow();
                give(g,p,tile);
            }
        }
        discarder.drawn=true;g.turn=source;g.handWindow();
        t.cut(discarder,discarder.hand.indexOf(25));passOthers(t,a,b);
        offered(t,a,"hu_");offered(t,b,"hu_");
    }

    private void dualWin(int source,int a,int b,boolean firstPass) throws Exception {
        try(var t=new Table(preset,roster,7,false)) {
            var g=t.game;openDualWin(t,source,a,b);
            var p=g.seats.get(a);var q=g.seats.get(b);
            String fa=firstPass?"pass":offered(t,a,"hu_");
            String fb=offered(t,b,"hu_");
            submitOnce(t,a,fa,b);t.act(q,fb);
            if(flag(g.config,"blood_battle",true))g.settleDeferred();
            check(p.won!=firstPass && q.won && Collections.frequency(g.roundWinners,a)==(firstPass?0:1)
                    && Collections.frequency(g.roundWinners,b)==1 && g.seats.get(source).score<g.seats.get(source).baseScore,
                    "Sichuan simultaneous or waived win lost, duplicated, or charged incorrectly");
            record(firstPass?"human_pass_then_second_hu":"human_dual_hu",a,b,source);
        }
    }

    private void chiAndKong(int source,int claimant,boolean kongFirst) {
        try(var t=new Table(preset,roster,preset.equals("majsoul")||preset.equals("tenhou")?249:7,false)){
            var g=t.game;
            int chi=(source+1)%4;
            openChiAndPeng(t,source,claimant,true);
            String chiMove=offered(t,chi,"chi_"),kong=offered(t,claimant,"gang");
            int wall=g.wall.remaining();
            int first=kongFirst?claimant:chi,second=kongFirst?chi:claimant;
            submitOnce(t,first,kongFirst?kong:chiMove,second);
            t.act(g.seats.get(second),kongFirst?chiMove:kong);
            var caller=g.seats.get(claimant);
            check(g.phase==LocalMatch.Phase.HAND && g.turn==claimant && caller.drawn && caller.melds.size()==1
                    && g.wall.remaining()==wall-1 && g.seats.get(source).river.isEmpty(),"Missed kong or replacement draw");
            t.reconnect(caller,true);
            t.cut(caller,t.legal(caller));
            check(caller.oldRiver.size()==1,"Cannot discard on return after kong");
            record(kongFirst?"human_kong_then_chi":"human_chi_then_kong",first,second,source);
        }
    }

    private void claims() throws Exception {
        boolean sichuan=preset.startsWith("sichuan");
        for(int source=0;source<4;source++) {
            if(sichuan) {
                for(int a=0;a<4;a++)for(int b=0;b<4;b++) {
                    if(a==source || b==source || a==b || kind(roster,a)>=0 || kind(roster,b)>=0)continue;
                    dualWin(source,a,b,false);dualWin(source,a,b,true);
                }
                continue;
            }
            for(int d=2;d<=3;d++) {
                int chi=(source+1)%4,pung=(source+d)%4;
                boolean x=kind(roster,chi)<0,y=kind(roster,pung)<0;
                if(!x && !y)continue;
                chiAndPeng(source,pung,0);chiAndPeng(source,pung,1);
                if(x && y){
                    chiAndPeng(source,pung,2);
                    chiAndKong(source,pung,false);chiAndKong(source,pung,true);
                }
                if(humans(roster)==1) {
                    try(var t=new Table(preset,roster,preset.equals("majsoul")||preset.equals("tenhou")?249:7,false)){
                        openChiAndPeng(t,source,pung);
                        int active=x?chi:pung;t.finalDisconnect(t.game.seats.get(active));
                        record("sole_claim_ends",active,x?pung:chi,source);
                    }
                }
            }
        }
    }
}
