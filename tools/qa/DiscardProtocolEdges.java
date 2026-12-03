package cn.salasasa.local;

import cn.salasasa.platform.SalasasaProtocol;
import cn.satori.mahjong.client.DiscardClickProbe;
import com.google.gson.*;
import java.io.*;
import java.math.BigInteger;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static cn.salasasa.local.Wire.*;

/** Exercises release click serialization and local adjudication, including exact-copy rejection. */
public final class DiscardProtocolEdges {
    private static final String[] PRESETS = {"beginner","intermediate","advanced","majsoul","tenhou","sichuan","sichuan_exchange"};
    private static final Map<String,Integer> counts = new TreeMap<>();
    private static final Map<String,JsonObject> samples = new TreeMap<>();
    private static DiscardClickProbe client;
    private static PrintWriter rows;
    private static PrintWriter remote;

    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    static final class Table implements AutoCloseable {
        final MixedSeatMatrix.Clock clock = new MixedSeatMatrix.Clock();
        final List<JsonObject> events = new ArrayList<>();
        final LocalMatch game;
        final TablePlayer owner;

        Table(String preset, int actor, List<Integer> hand, boolean draw, boolean afterCall) {
            var names = new LinkedHashMap<UUID,String>();
            for (int i=0; i<4; i++) names.put(new UUID(0, i+1), "QA"+i);
            var config = obj("random_seed","%064x".formatted(187),"use_flowers",true,
                    "red_dora",true,"tactical_call",false,"claim_protection",false);
            game = new LocalMatch(clock, events::add, preset, names, Map.of(), config, () -> clock.clock);
            game.wall = new LocalWall(game.rule,true,true,new TableRandom(BigInteger.valueOf(187)));
            game.turn = actor;
            owner = game.seats.get(actor);
            for (var player : game.seats) player.reset(game.roundTime);
            for (int tile : hand) give(owner,tile);
            if (afterCall) {
                for (int n=0;n<3;n++) take(19);
                owner.melds.add(List.of(0,19,1,19,0,19));
                game.afterClaim = true;
                game.called = true;
            }
            owner.drawn = draw;
            for (var player : game.seats) {
                if (player==owner) continue;
                while (player.hand.size()<13) {
                    int tile = game.wall.tiles.stream().filter(t->t<50).findFirst().orElseThrow();
                    give(player,tile);
                }
            }
            game.handWindow();
            events.clear();
        }
        void take(int tile) { check(game.wall.tiles.remove(Integer.valueOf(tile)),"Nonexistent physical copy "+tile); }
        void give(TablePlayer player,int tile) { take(tile);player.hand.add(tile); }
        JsonObject click(int raw,int layout,boolean declaration,boolean online) throws Exception {
            return client.click(game.channel,game.id,game.turn,owner.drawn,owner.riichi,owner.missing,
                    owner.hand,game.asks.get(owner),raw,layout==0,layout==2?5:0,declaration,online);
        }
        void reconnect() {
            var hand=List.copyOf(owner.hand);long deadline=game.deadlines.get(owner);
            game.connection(owner.id,false);game.connection(owner.id,true);
            check(game.deadlines.get(owner)==deadline,"Reconnection extended the turn");
            var snapshots=events.stream().filter(e->e.has("packet")&&e.getAsJsonObject("packet").has("game_info")).toList();
            check(snapshots.size()==1 && str(snapshots.getFirst(),"player","").equals(owner.id.toString()),"Unexpected reconnect recipients");
            var info=snapshots.getFirst().getAsJsonObject("packet").getAsJsonObject("game_info");
            var self=info.getAsJsonArray("players_info").get(game.turn).getAsJsonObject();
            check(ints(self.getAsJsonArray("hand_tiles")).equals(hand)&&flag(self,"has_draw_slot",false)==owner.drawn,"Reconnect hand changed");
            for(var row:info.getAsJsonArray("players_info"))
                if(row!=self)check(!row.getAsJsonObject().has("hand_tiles"),"Other hand revealed");
            events.clear();
        }
        @Override public void close(){clock.shutdownNow();}
    }

    static void record(String group, JsonObject entry) {
        entry.addProperty("case",group);
        counts.merge(group,1,Integer::sum);
        samples.putIfAbsent(group,entry.deepCopy());
        rows.println(entry);
    }

    // Includes all four views, timers and physical wall order. A legal refusal can re-send the prompt.
    record Decision(List<JsonObject> seats, List<Integer> wall, LocalMatch.Phase phase, int tick,
                    Map<TablePlayer,JsonObject> asks, Map<TablePlayer,Long> deadlines,
                    Map<TablePlayer,?> alarms, int turn, Map<TablePlayer,JsonObject> answers) {}
    static Decision state(Table t) {
        var g=t.game;
        var views=g.seats.stream().map(p->obj("view",p.view(g.seats.indexOf(p),true),"old",p.oldRiver,
                "bank",p.bank,"draw",p.drawn,"forbidden",p.forbidden)).toList();
        var asks=new HashMap<TablePlayer,JsonObject>();g.asks.forEach((p,a)->asks.put(p,a.deepCopy()));
        return new Decision(views,List.copyOf(g.wall.tiles),g.phase,g.tick,asks,Map.copyOf(g.deadlines),
                Map.copyOf(g.alarms),g.turn,Map.copyOf(g.answers));
    }
    static void refuse(Table t,TablePlayer who,JsonObject bad,String kind,boolean retry) {
        var before=state(t);t.events.clear();String why=null;
        try{t.game.action(who.id,bad.deepCopy());}catch(IllegalArgumentException ex){why=ex.getMessage();}
        check(why!=null && before.equals(state(t)),"Rejected action changed state or succeeded: "+kind+" "+bad);
        check(t.events.size()==(retry?1:0),"Unexpected public or extra retry: "+kind);
        if(retry){
            var event=t.events.getFirst();check(str(event,"player","").equals(who.id.toString()),"Retry reached another seat");
            var ask=event.getAsJsonObject("packet").getAsJsonObject("ask_hand_action_info");
            check(ask!=null && num(ask,"action_tick",-1)==before.tick && ints(ask.getAsJsonArray("local_hand_tiles")).equals(who.hand),"Wrong retry hand");
            long remain=num(ask,"remaining_time_ms",-1)+num(ask,"step_remaining_ms",-1);
            check(remain==TimeUnit.NANOSECONDS.toMillis(before.deadlines.get(who)-t.clock.clock),"Retry timer changed");
        }
        record(kind,obj("preset",t.game.preset,"actor",t.game.seats.indexOf(who),"reason",why,"tick",before.tick));
    }
    static void accept(Table t, JsonObject packet, int raw, int layout, String group) throws Exception {
        check(packet!=null,"Click suppressed "+group);
        var g=t.game;var p=t.owner;var before=new ArrayList<>(p.hand);int tile=before.remove(raw);
        boolean draw=p.drawn && raw==p.hand.size()-1;
        check(num(packet,"TileId",0)==tile&&flag(packet,"cutClass",false)==draw,"Incorrect wire tile/class");
        if(packet.has("local_hand_index")){
            check(num(packet,"local_hand_index",-1)==raw,"Wrong wire copy");
            var order=new ArrayList<Integer>();
            int prefix=p.hand.size()-(p.drawn?1:0);
            for(int n=0;n<prefix;n++)order.add(n);
            order.subList(0,layout==0?prefix:layout==2?Math.min(5,prefix):0)
                    .sort(Comparator.comparingInt(n->normal(p.hand.get(n))));
            if(p.drawn)order.add(prefix);
            check(num(packet,"cutIndex",-1)==order.indexOf(raw),"Visual slot disagrees with physical copy");
            boolean declaration=str(packet,"type","").endsWith("/riichi_cut");
            var online=t.click(raw,layout,declaration,true);
            var expected=packet.deepCopy();expected.remove("local_hand_index");
            check(expected.equals(online),"Online wire changed other fields");
            remote.println(obj("preset",g.preset,"group",group,"layout",layout,"physical_hand",p.hand,
                    "clicked",raw,"has_draw",p.drawn,"wire",online));
        }
        var river=List.copyOf(p.oldRiver);int seat=g.seats.indexOf(p);t.events.clear();
        var clicked=packet.deepCopy();g.action(p.id,clicked);
        check(p.hand.equals(before)&&p.oldRiver.size()==river.size()+1&&p.oldRiver.getLast()==tile,"Changed wrong physical copy "+group+" "+packet);
        int receipts=0;
        for(var event:t.events){
            if(!event.has("packet"))continue;
            var action=event.getAsJsonObject("packet").getAsJsonObject("do_action_info");
            if(action==null||!action.has("cut_tile"))continue;
            boolean mine=str(event,"player","").equals(p.id.toString());
            int transmitted=num(packet,"cutIndex",-1);
            check(num(action,"cut_tile",0)==tile && flag(action,"cut_class",false)==draw &&
                    num(action,"cut_tile_index",-1)==(transmitted<0?raw:transmitted),"Cut broadcast changed");
            check(mine==action.has("local_hand_index") && (!mine||num(action,"local_hand_index",-1)==raw),"Raw index leaked or did not round trip");
            receipts++;
        }
        check(receipts==4,"Expected four public playback receipts, got "+receipts);
        record(group,obj("preset",g.preset,"seat",seat,"raw",raw,"tile",tile,"layout",layout,
                "sortEnabled",layout==0,"frozenPrefix",layout==2?5:0,"wire",packet,"beforeCount",before.size()+1,"draw",draw));
        refuse(t,p,packet,"repeat_after_accept",false);
    }
    static List<Integer> copyHand(int copyCount,int target,boolean shorter,int rotation) {
        var hand=new ArrayList<>(List.of(32,11,22,18,35,26,17,33,12,28,16,24,14,23));
        if(shorter)hand.subList(11,hand.size()).clear();
        for(int j=0;j<copyCount;j++)hand.set(new int[]{0,3,8,hand.size()-1}[j],target);
        Collections.rotate(hand,rotation);
        return hand;
    }
    static void clicks() throws Exception {
        for(var preset:PRESETS)for(boolean drawn:List.of(false,true))for(int copies=1;copies<=4;copies++){
            for(int rotation=0;rotation<(drawn?14:11);rotation++) {
                var hand=copyHand(copies,13,!drawn,rotation);
                for(int raw=0;raw<hand.size();raw++)if(hand.get(raw)==13)for(int layout=0;layout<3;layout++){
                    try(var t=new Table(preset,(copies+rotation+layout)%4,hand,drawn,!drawn)){
                        var wire=t.click(raw,layout,false,false);
                        accept(t,wire,raw,layout,"physical_duplicate_click");
                    }
                }
            }
        }
        for(var preset:List.of("majsoul","tenhou"))for(int red:List.of(105,205,305))
            for(int rotation:List.of(0,1,6))for(int layout=0;layout<3;layout++){
            var hand=new ArrayList<>(List.of(42,12,41,14,39,17,36,23,33,24,28,37,32,44));
            hand.set(1,normal(red));hand.set(7,normal(red));hand.set(10,normal(red));hand.set(13,red);
            Collections.rotate(hand,rotation);
            for(int raw=0;raw<hand.size();raw++)if(normal(hand.get(raw))==normal(red)){
                try(var t=new Table(preset,rotation%4,hand,true,false)){
                    var wire=t.click(raw,layout,false,false);var wrong=wire.deepCopy();
                    wrong.addProperty("TileId",hand.get(raw)==red?normal(red):red);
                    refuse(t,t.owner,wrong,"red_five_mismatch",true);
                    accept(t,wire,raw,layout,"red_or_ordinary_five");
                }
            }
        }
    }
    static void rejectionAndReturn() throws Exception {
        for(var preset:PRESETS)for(int seat=0;seat<4;seat++)for(int layout=0;layout<3;layout++){
            var hand=copyHand(4,13,false,1);
            try(var t=new Table(preset,seat,hand,true,false)){
                var g=t.game;var p=t.owner;
                var wire=t.click(1,layout,false,false);check(wire!=null,"Expected a legal click");
                t.clock.clock+=TimeUnit.MILLISECONDS.toNanos(137);
                for(int index:List.of(-1,hand.size(),hand.indexOf(22))){
                    var bad=wire.deepCopy();bad.addProperty("local_hand_index",index);
                    refuse(t,p,bad,"out_or_mismatched_physical_index",true);
                }
                var bad=wire.deepCopy();bad.addProperty("cutClass",true);refuse(t,p,bad,"wrong_draw_class",true);
                bad=wire.deepCopy();bad.addProperty("action_tick",g.tick-1);refuse(t,p,bad,"old_window",false);
                bad=wire.deepCopy();bad.addProperty("gamestate_id",new UUID(0,12).toString());refuse(t,p,bad,"previous_game",false);
                bad=wire.deepCopy();bad.addProperty("type","gamestate/"+(g.riichi?"GB":"riichi")+"/cut_tile");refuse(t,p,bad,"wrong_channel",false);
                refuse(t,g.seats.get((seat+1)%4),wire,"wrong_actor",false);
                g.connection(p.id,false);refuse(t,p,wire,"offline_actor",false);
                g.connection(p.id,true);t.events.clear();t.reconnect();
                bad=wire.deepCopy();g.votePhase="paused";refuse(t,p,bad,"paused_click",false);g.votePhase="idle";
                accept(t,wire,1,layout,"same_turn_returned_click");
            }
        }
    }
    static void flowers() throws Exception {
        for(var preset:List.of("beginner","intermediate","advanced"))for(int seat=0;seat<4;seat++)
            for(int layout=0;layout<3;layout++)for(boolean last:List.of(false,true)){
            var hand=copyHand(3,13,false,1);hand.set(last?13:3,51);
            try(var t=new Table(preset,seat,hand,true,false)){
                var g=t.game;var p=t.owner;var stale=t.click(1,layout,false,false);
                while(g.wall.tiles.get(g.wall.tiles.size()-2)>=51)
                    Collections.swap(g.wall.tiles,g.wall.tiles.size()-2,g.wall.tiles.stream().filter(n->n<40).mapToInt(g.wall.tiles::indexOf).findFirst().orElseThrow());
                var previous=List.copyOf(p.hand);int replacement=g.wall.tiles.get(g.wall.tiles.size()-2);
                g.action(p.id,SalasasaProtocol.action(g.channel,g.id,"buhua",51,0,null,null,g.tick,null));
                var expected=new ArrayList<>(previous);expected.remove(Integer.valueOf(51));expected.add(replacement);
                check(p.hand.equals(expected)&&p.flowers.equals(List.of(51))&&p.drawn,"Flower replacement changed physical order");
                refuse(t,p,stale,"before_replacement_request",false);
                t.reconnect();int raw=last?p.hand.size()-1:p.hand.indexOf(13);
                accept(t,t.click(raw,layout,false,false),raw,layout,"flower_reconnect_click");
            }
        }
    }
    static void rules() throws Exception {
        for(var preset:List.of("majsoul","tenhou")){
            var hand=List.of(11,12,13,21,22,23,31,32,33,41,41,41,15,105);
            for(int raw:List.of(12,13))try(var t=new Table(preset,0,hand,true,false)){
                var g=t.game;var p=t.owner;var ask=g.asks.get(p);
                check(LocalMatch.choices(ask).contains("riichi_cut"),"Declaration not offered");
                var valid=t.click(raw,0,true,false);
                accept(t,valid,raw,0,"riichi_declaration_red_pair");
            }
            try(var t=new Table(preset,2,List.of(11,12,13,21,22,23,31,32,33,41,41,15,16,47),true,false)){
                var g=t.game;var p=t.owner;var asks=g.asks.get(p).getAsJsonObject("riichi_candidate_cuts");
                check(asks.has("47") && !asks.has("11"),"Expected mixed legal and illegal riichi candidates");
                check(t.click(0,0,true,false)==null,"Noncandidate emitted");
                var bad=SalasasaProtocol.declareRiichi(g.id,11,0,false,g.tick);
                bad.addProperty("local_hand_index",0);refuse(t,p,bad,"invalid_riichi_candidate",true);
                accept(t,t.click(13,0,true,false),13,0,"legal_riichi_candidate");
            }
            try(var t=new Table(preset,1,copyHand(4,13,false,0),true,false)){
                t.owner.riichi=true;t.game.handWindow();
                check(t.click(0,1,false,false)==null,"Hand cut while declared");
                var bad=SalasasaProtocol.cut(t.game.channel,t.game.id,13,0,false,t.game.tick);
                bad.addProperty("local_hand_index",0);refuse(t,t.owner,bad,"declared_riichi_handcut",true);
                accept(t,t.click(13,1,false,false),13,1,"declared_riichi_drawcut");
            }
        }
        for(var preset:List.of("sichuan","sichuan_exchange"))try(var t=new Table(preset,2,copyHand(1,13,false,0),true,false)){
            t.owner.missing=1;t.game.handWindow();
            int index=t.owner.hand.indexOf(35);check(t.click(index,0,false,false)==null,"Missing suit ignored");
            var bad=SalasasaProtocol.cut(t.game.channel,t.game.id,35,index,false,t.game.tick);
            bad.addProperty("local_hand_index",index);refuse(t,t.owner,bad,"sichuan_missing_suit",true);
            accept(t,t.click(0,0,false,false),0,0,"sichuan_forced_suit");
        }
        try(var t=new Table("tenhou",0,copyHand(2,13,true,0),false,true)){
            var p=t.owner;var g=t.game;p.forbidden.add(13);g.handWindow();
            var bad=SalasasaProtocol.cut(g.channel,g.id,13,0,false,g.tick);
            bad.addProperty("local_hand_index",0);refuse(t,p,bad,"forbidden_after_call",true);
            check(t.click(0,0,false,false)==null,"Forbidden tile submitted");
            int valid=p.hand.indexOf(11);accept(t,t.click(valid,0,false,false),valid,0,"legal_after_call");
        }
        try(var t=new Table("tenhou",0,copyHand(4,13,false,0),true,false)){
            t.take(22);t.owner.river.add(22);t.owner.oldRiver.add(22);t.owner.sideways.add(false);
            var prior=SalasasaProtocol.cut("riichi",t.game.id,13,-1,false,t.game.tick);
            prior.remove("cutClass");
            int raw=t.owner.hand.subList(0,t.owner.hand.size()-1).lastIndexOf(13);
            accept(t,prior,raw,1,"legacy_unspecified_display_slot");
        }
    }

    static void openingFlowers() throws Exception {
        for(var preset:List.of("beginner","intermediate","advanced"))for(int actor=0;actor<4;actor++)
            for(boolean replace:List.of(false,true)) {
            var hand=copyHand(2,13,false,1);
            if(actor!=0)hand.removeLast();
            hand.set(6,51);
            try(var t=new Table(preset,actor,hand,actor==0,false)){
                var g=t.game;var p=t.owner;
                if(actor!=0){var dealer=g.seats.getFirst();int extra=g.wall.tiles.stream().filter(n->n<40).findFirst().orElseThrow();
                    t.give(dealer,extra);dealer.drawn=true;}
                g.openingFlowers(0);
                check(g.turn==actor&&g.phase==LocalMatch.Phase.FLOWERS,"Expected opening flower window");
                check(t.click(1,0,false,false)==null,"Opening flower decision allowed a cut");
                var bad=SalasasaProtocol.cut(g.channel,g.id,13,1,false,g.tick);
                bad.addProperty("local_hand_index",1);
                refuse(t,p,bad,"opening_flower_window_cut",false);
                if(replace){
                    // Keep one replacement in this focused case; counts still come from the real wall.
                    int i=g.wall.tiles.size()-2;
                    if(g.wall.tiles.get(i)>=51)Collections.swap(g.wall.tiles,i,g.wall.tiles.indexOf(g.wall.tiles.stream().filter(n->n<40).findFirst().orElseThrow()));
                }
                g.action(p.id,SalasasaProtocol.action(g.channel,g.id,replace?"buhua":"pass",replace?51:0,0,null,null,g.tick,null));
                check(p.flowers.size()==(replace?1:0)&&p.hand.size()==(actor==0?14:13)&&g.turn==0&&g.phase==LocalMatch.Phase.HAND,"Opening flow/order");
                if(actor!=0){
                    check(!p.drawn,"Nondealer got a draw slot before receiving a normal draw");
                    g.connection(p.id,false);g.connection(p.id,true);
                    refuse(t,p,bad,"nondealer_waiting_after_flowers",false);
                    for(int guard=0;g.phase!=LocalMatch.Phase.HAND||g.turn!=actor;guard++){
                        check(guard<20,"Could not reach first draw");
                        var asked=g.asks.keySet().stream().findFirst().orElseThrow();var offers=LocalMatch.choices(g.asks.get(asked));
                        if(offers.contains("cut")){
                            int raw=asked.hand.size()-1;int tile=asked.hand.get(raw);
                            var cut=SalasasaProtocol.cut(g.channel,g.id,tile,raw,asked.drawn,g.tick);cut.addProperty("local_hand_index",raw);g.action(asked.id,cut);
                        }else{check(offers.contains("pass"),"Unexpected initial decision");g.action(asked.id,SalasasaProtocol.action(g.channel,g.id,"pass",0,0,null,null,g.tick,null));}
                    }
                }
                t.events.clear();t.reconnect();
                int raw=p.hand.size()-1;
                accept(t,t.click(raw,0,false,false),raw,0,replace?"first_draw_after_opening_replacement":"first_draw_after_skipping_flower");
            }
        }
    }

    // Every physically possible occupancy of 1–4 identical tiles in 14 concealed slots.
    // Online input has a visual index and a draw/hand designation, without the local-only index.
    static void resolver(Path dest) throws Exception {
        long exact=0, fallback=0;int positions=0;
        var seat=new TablePlayer(new UUID(0,1),"QA",1,-1,0);
        for(int length:List.of(0,2,11,14))for(int mask=0;mask<(1<<length);mask++){
            if(Integer.bitCount(mask)>4)continue;
            positions++;seat.hand.clear();
            for(int i=0;i<length;i++)seat.hand.add((mask&(1<<i))!=0?13:22+(i%6));
            for(boolean drawn:List.of(false,true)){
                seat.drawn=drawn;
                for(int slot=-1;slot<=length;slot++)for(boolean declared:List.of(false,true)){
                    int last=length-1;boolean drawMatches=drawn && last>=0 && seat.hand.get(last)==13;
                    var msg=obj("cutClass",declared);
                    int groupEnd=length-(drawn&&length>0?1:0);
                    int expected=-1;
                    if(declared&&drawMatches)expected=last;
                    else if(slot>=0&&slot<groupEnd && seat.hand.get(slot)==13)expected=slot;
                    else{
                        var body=seat.hand.subList(0,groupEnd);
                        expected=body.lastIndexOf(13);
                        if(expected<0&&drawMatches)expected=last;
                    }
                    check(LocalMatch.discardIndex(seat,13,msg,slot)==expected,"Legacy resolver");
                    fallback++;
                    msg.addProperty("local_hand_index",slot);
                    boolean valid=slot>=0&&slot<length&&seat.hand.get(slot)==13;
                    int raw=valid&&(declared==(drawn&&slot==last))?slot:-1;
                    check(LocalMatch.discardIndex(seat,13,msg,slot)==raw,"Raw resolver disagrees");
                    msg.remove("cutClass");
                    check(LocalMatch.discardIndex(seat,13,msg,slot)==(valid?slot:-1),"No class field");
                    exact+=2;
                }
            }
        }
        Files.writeString(dest.resolve("resolver.json"),obj("distinct_occupancies",positions,"strict_individual_cases",exact,
                "without_local_index_cases",fallback,"lengths",List.of(0,2,11,14)).toString());
        try(var t=new Table("beginner",0,copyHand(4,13,false,0),true,false)){
            check(!t.game.canCut(t.owner,13,-1)&&!t.game.canCut(t.owner,13,14)&&!t.game.canCut(t.owner,44,0),"Direct cut guard");
        }
        {
            for(String preset:PRESETS)for(int layout=0;layout<3;layout++)for(boolean drawn:List.of(false,true)){
                var hand=copyHand(4,13,!drawn,0);
                for(int raw=0;raw<hand.size();raw++)if(hand.get(raw)==13){
                    try(var t=new Table(preset,(raw+layout)%4,hand,drawn,!drawn)){
                        var p=t.owner;var wire=t.click(raw,layout,false,true);
                        check(wire!=null&&!wire.has("local_hand_index"),"Incorrect remote request");
                        remote.println(obj("preset",preset,"group","legacy_display_index_click","layout",layout,
                                "physical_hand",hand,"clicked",raw,"has_draw",drawn,"wire",wire));
                        int resolved=LocalMatch.discardIndex(p,13,wire,num(wire,"cutIndex",-1));
                        accept(t,wire,resolved,layout,"legacy_display_index_click");
                    }
                }
            }
        }
    }
    public static void main(String[] args)throws Exception {
        Path dest=Path.of(args[0]);client=new DiscardClickProbe();
        try(var writer=new PrintWriter(Files.newBufferedWriter(dest.resolve("cases.jsonl")));
            var platformRows=new PrintWriter(Files.newBufferedWriter(dest.resolve("platform-clicks.jsonl")))){
            rows=writer;remote=platformRows;clicks();rejectionAndReturn();flowers();rules();openingFlowers();resolver(dest);
        }
        Files.writeString(dest.resolve("events.json"),new GsonBuilder().setPrettyPrinting().create().toJson(obj("counts",counts,"samples",samples)));
        System.out.println(counts);
    }
}
