package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;
import cn.salasasa.local.bot.BotStrategy;
import cn.salasasa.platform.SalasasaProtocol;
import com.google.gson.JsonObject;
import java.io.BufferedWriter;
import java.nio.file.*;
import java.math.BigInteger;
import java.util.*;

/** Captures both real human seats in naturally shuffled 2H/2B hands before/after confirmed calls. */
public final class NaturalCallViews {
    static final List<String> TARGETS = List.of("chi","peng","gang","angang","jiagang","riichi_cut");
    final Set<String> captured = new HashSet<>();
    final Map<String,Long> seeds = new LinkedHashMap<>();
    Map<String,Long> requestedSeeds;
    private final BufferedWriter output;
    private final boolean whiteDragons;
    private final int roster;
    private final int humanCount;
    private record Pair(int seat, JsonObject packet) {}
    private record Pending(String key,String action,String submitted,int actor,int tick,List<Pair> before) {}
    private NaturalCallViews(BufferedWriter output, boolean whiteDragons) { this(output,whiteDragons,-1); }

    NaturalCallViews(BufferedWriter output, boolean whiteDragons,int roster) {
        this.output=output;this.whiteDragons=whiteDragons;this.roster=roster;
        humanCount=roster<0?2:Integer.bitCount(humanMask(roster));
    }

    static int humanMask(int r) {
        int mask=0;for(int i=0;i<4;i++)if((r>>(2*i)&3)==0)mask|=1<<i;
        return mask;
    }

    private List<Pair> views(LocalMatch game) {
        var both=new ArrayList<Pair>();
        for(int i=0;i<4;i++) {
            var player=game.seats.get(i);
            if(player.bot>=0)continue;
            var packet=game.snapshot(player);
            var info=packet.getAsJsonObject("game_info");
            if(num(info,"view_player_index",-1)!=i)throw new AssertionError("Wrong private view");
            for(var v:info.getAsJsonArray("players_info")) {
                var row=v.getAsJsonObject();
                if((num(row,"player_index",-1)==i)!=row.has("hand_tiles"))
                    throw new AssertionError("Private hand escaped its owner");
            }
            both.add(new Pair(i,packet));
        }
        if(both.size()!=humanCount)throw new AssertionError("Wrong human observer count");
        return both;
    }

    private JsonObject choose(LocalMatch game,TablePlayer p) {
        var ask=game.asks.get(p);
        var choices=LocalMatch.choices(ask);
        if(game.phase==LocalMatch.Phase.CLAIM) {
            if(!game.riichi || whiteDragons && game.lastTile!=46) {
                for(String action:List.of("gang","peng","chi_left","chi_mid","chi_right"))
                    if(choices.contains(action))return obj("action",action);
            }
            return obj("action","pass");
        }
        if(game.phase!=LocalMatch.Phase.HAND) throw new AssertionError("Unexpected game phase: "+game.phase);
        for(String action:List.of("jiagang","angang")) {
            if(choices.contains(action)){
                var candidates=ints(ask.getAsJsonObject("kong_candidates").getAsJsonArray(action));
                return obj("action",action,"tile",whiteDragons && candidates.contains(46)?46:candidates.getFirst());
            }
        }
        if(!whiteDragons && choices.contains("riichi_cut")) {
            var candidates=ask.getAsJsonObject("riichi_candidate_cuts");
            for(int j=0;j<p.hand.size();j++)if(candidates.has(String.valueOf(p.hand.get(j))) && game.canCut(p,p.hand.get(j),j))
                return obj("action","riichi_cut","slot",j);
        }
        // Only the actor's own hand, legal actions and public state are used in discard selection.
        if(game.riichi && !whiteDragons) {
            var personal=game.botView(p,ask);
            personal.add("actions",obj("v",List.of("cut")).get("v"));
            var scored=BotStrategy.choose(2,personal);
            return obj("action","cut","slot",num(scored,"cutIndex",-1));
        }
        int chosen=-1,min=Integer.MAX_VALUE;
        for(int i=p.hand.size()-1;i>=0;i--) {
            int face=normal(p.hand.get(i));
            if(!game.canCut(p,p.hand.get(i),i))continue;
            int score=p.count(face)*10 + (whiteDragons && face==46?100:0);
            if(score<min) {min=score;chosen=i;}
        }
        return obj("action","cut","slot",chosen);
    }

    private static void send(LocalMatch g,TablePlayer p,JsonObject move) {
        String action=str(move,"action","");
        JsonObject wire;
        if(action.equals("cut") || action.equals("riichi_cut")) {
            int index=num(move,"slot",-1);
            if(index<0 || index>=p.hand.size() || !g.canCut(p,p.hand.get(index),index))
                throw new AssertionError("Sampler chose an illegal discard");
            int tile=p.hand.get(index);
            boolean drawn=p.drawn && index==p.hand.size()-1;
            wire=action.equals("cut") ? SalasasaProtocol.cut(g.channel,g.id,tile,index,drawn,g.tick)
                    : SalasasaProtocol.declareRiichi(g.id,tile,index,drawn,g.tick);
            wire.addProperty("local_hand_index",index);
        } else wire=SalasasaProtocol.action(g.channel,g.id,action,num(move,"tile",0),0,null,null,g.tick,null);
        g.action(p.id,wire);
    }

    private boolean confirmed(Pending pending, LocalMatch game, List<JsonObject> packets) {
        if(pending.action.equals("riichi_cut"))return game.seats.get(pending.actor).riichi;
        for(var e:packets) {
            var packet=e.getAsJsonObject("packet");
            if(packet==null)continue;
            var info=packet.getAsJsonObject("do_action_info");
            if(info==null || num(info,"action_player",-1)!=pending.actor || !info.has("combination_mask"))continue;
            for(var a:info.getAsJsonArray("action_list"))if(a.getAsString().equals(pending.submitted))return true;
        }
        return false;
    }

    private void write(String preset,long seed,Pending p,String stage,int tick,List<Pair> views) throws Exception {
        for(var view:views) {
            var row=obj("case",p.key,"action",p.action,"actor",p.actor,"viewer",view.seat,"stage",stage,
                    "seed",seed,"tick",tick,"preset",preset);
            if(roster>=0)row.addProperty("roster",roster);
            row.add("packet",view.packet);
            output.write(row.toString());output.newLine();
        }
    }

    void play(String preset,long seed) throws Exception {
        var names=new LinkedHashMap<UUID,String>();
        var bots=new HashMap<UUID,Integer>();
        int rotation=new TableRandom(BigInteger.valueOf(seed)).below(4);
        for(int i=0;i<4;i++) {
            int physical=roster<0?i:Math.floorMod(i-rotation,4);
            var id=new UUID(0,physical+1);names.put(id,"Seat"+(physical+1));
            if(roster<0) {if(i==1 || i==3)bots.put(id,0);}
            else {
                int code=roster>>(2*physical)&3;
                if(code>0)bots.put(id,code==1?0:code);
            }
        }
        var events=new ArrayList<JsonObject>();
        var pending=new ArrayList<Pending>();
        try(var clock=new MixedSeatMatrix.Clock()) {
            var game=new LocalMatch(clock,events::add,preset,names,bots,obj("random_seed","%064x".formatted(seed),
                    "bot_speed","instant","game_round",1,"use_flowers",false,"tactical_call",false));
            game.start();
            if(roster>=0)for(int i=0;i<4;i++) {
                int code=roster>>(2*i)&3,expectedBot=code==0?-1:code==1?0:code;
                if(game.seats.get(i).id.getLeastSignificantBits()!=i+1 || game.seats.get(i).bot!=expectedBot)
                    throw new AssertionError("The production shuffle did not produce ordered roster "+roster);
            }
            for(int step=0;step<1400;step++) {
                if(game.phase==LocalMatch.Phase.READY || game.phase==LocalMatch.Phase.FINISHED || game.round!=1)return;
                events.clear();
                var human=game.asks.keySet().stream().filter(p->p.bot<0).findFirst();
                if(human.isEmpty())clock.next();
                else {
                    var player=human.get();
                    var move=choose(game,player);
                    String requested=str(move,"action",""),action=requested.startsWith("chi_")?"chi":requested;
                    int actor=game.seats.indexOf(player);
                    String key=whiteDragons?"white-"+action:action+"-"+actor;
                    boolean target=whiteDragons
                            ? game.riichi && action.equals("angang") && num(move,"tile",0)==46
                                    || !game.riichi && Set.of("peng","gang").contains(action) && game.lastTile==46
                            : TARGETS.contains(action);
                    if(target && !captured.contains(key)
                            && (requestedSeeds==null || requestedSeeds.getOrDefault(key,-1L)==seed))
                        pending.add(new Pending(key,action,requested,actor,game.tick,views(game)));
                    send(game,player,move);
                }
                for(var iterator=pending.iterator();iterator.hasNext();) {
                    var req=iterator.next();
                    if(!captured.contains(req.key) && confirmed(req,game,events)) {
                        write(preset,seed,req,"before",req.tick,req.before);
                        write(preset,seed,req,"after",game.tick,views(game));
                        output.flush();captured.add(req.key);seeds.put(req.key,seed);
                        if(roster<0)System.out.println("seed="+seed+" "+req.key+" ("+captured.size()+"/"+(whiteDragons?3:24)+")");
                        iterator.remove();
                    }else if(game.phase!=LocalMatch.Phase.CLAIM)iterator.remove();
                }
                if(roster>=0 ? completePreset(game.riichi) : captured.size()==(whiteDragons?3:24))return;
            }
            throw new AssertionError("Could not finish natural round, seed="+seed+", tick="+game.tick);
        }
    }

    boolean completePreset(boolean riichi){
        int mask=humanMask(roster);
        for(int seat=0;seat<4;seat++)if((mask & (1<<seat))!=0)
            for(String key:TARGETS)if(key.equals("riichi_cut")==riichi && !captured.contains(key+"-"+seat))return false;
        return true;
    }

    public static void main(String[] args) throws Exception {
        Path out=Path.of(args[0]);Files.createDirectories(out.getParent());
        try(var writer=Files.newBufferedWriter(out)) {
            var run=new NaturalCallViews(writer,args.length>1 && args[1].equals("white-dragons"));
            int goal=run.whiteDragons?3:24;
            for(long seed=1;seed<=30000 && run.captured.size()<goal;seed++) {
                if(run.whiteDragons) {
                    boolean needGb=!run.captured.contains("white-peng")||!run.captured.contains("white-gang");
                    boolean riichi=!needGb || !run.captured.contains("white-angang") && seed%2==0;
                    run.play(riichi?"majsoul":"beginner",seed);
                    continue;
                }
                boolean riichiDone=true;
                for(int seat=0;seat<4;seat++)riichiDone &= run.captured.contains("riichi_cut-"+seat);
                boolean otherDone=run.captured.stream().filter(k->!k.startsWith("riichi_cut")).count()==20;
                boolean riichi=otherDone || !riichiDone && seed%3==0;
                run.play(riichi?"majsoul":"beginner",seed);
            }
            if(run.captured.size()!=goal)throw new AssertionError("Only captured "+run.captured);
        }
    }
}
