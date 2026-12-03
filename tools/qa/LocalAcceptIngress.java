package cn.salasasa.local;

import cn.salasasa.platform.SalasasaProtocol;
import com.google.gson.*;
import java.io.*;
import java.math.BigInteger;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static cn.salasasa.local.Wire.*;

/** Human input from the public envelope through the frozen local adjudicator. */
public final class LocalAcceptIngress {
    private static final List<Integer> HAND=List.of(14,12,36,19,24,33,28,23,18,31,16,26,32,17);
    private static PrintWriter out;
    private static final Map<String,Integer> totals=new TreeMap<>();
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static void record(String name,JsonObject data){data.addProperty("case",name);out.println(data);totals.merge(name,1,Integer::sum);}
    static LinkedHashMap<UUID,String> names(){
        var result=new LinkedHashMap<UUID,String>();for(int i=1;i<=4;i++)result.put(new UUID(0,i),"Seat"+i);return result;
    }
    static final class Table implements AutoCloseable {
        final MixedSeatMatrix.Clock clock=new MixedSeatMatrix.Clock();final List<JsonObject> events=new ArrayList<>();
        final LocalMatch g;final TablePlayer p;final int seat;
        Table(String preset,int seat,List<Integer> hand,boolean drawn,int incoming){
            this(preset,seat,hand,drawn,incoming,1);
        }
        Table(String preset,int seat,List<Integer> hand,boolean drawn,int incoming,int fromDistance){
            g=new LocalMatch(clock,events::add,preset,names(),Map.of(),obj("random_seed","%064x".formatted(531),"use_flowers",true,
                    "red_dora",true,"tactical_call",false,"claim_protection",false),()->clock.clock);
            this.seat=seat;p=g.seats.get(seat);g.turn=seat;
            g.wall=new LocalWall(g.rule,true,true,new TableRandom(BigInteger.valueOf(531)));
            for(var x:g.seats){x.reset(g.roundTime);if(g.sichuan)x.missing=1;}
            for(int tile:hand){take(tile);p.hand.add(tile);}p.drawn=drawn;
            if(incoming>0)take(incoming);
            for(var x:g.seats)if(x!=p)while(x.hand.size()<13){
                var tile=g.wall.tiles.stream().filter(t->t<50&&t!=incoming&&(!g.sichuan||t/10!=1)).findFirst().orElseThrow();
                take(tile);x.hand.add(tile);
            }
            if(incoming>0){
                var source=g.seats.get(Math.floorMod(seat-fromDistance,4));source.hand.add(incoming);source.drawn=true;g.turn=g.seats.indexOf(source);
                g.handWindow();var cmd=SalasasaProtocol.cut(g.channel,g.id,incoming,13,true,g.tick);cmd.addProperty("local_hand_index",13);g.action(source.id,cmd);
            }
            events.clear();
        }
        void take(int tile){check(g.wall.tiles.remove(Integer.valueOf(tile)),"Fifth physical tile "+tile);}
        JsonObject action(String a,int target,int combo,List<Integer> selected,String settlement){
            return SalasasaProtocol.action(g.channel,g.id,a,target,combo,selected,null,g.tick,settlement);
        }
        JsonObject action(String a,int target){return action(a,target,0,null,null);}
        List<JsonObject> poses(){return g.seats.stream().map(s->obj("snapshot",g.snapshot(s),"old",s.oldRiver,"sideways",s.sideways,
                "declinedPungs",s.passedPungs,"passedRonFan",s.passedRonFan,"disconnected",s.disconnected,"bank",s.bank)).toList();}
        record State(List<JsonObject> positions,List<Integer> wall,Map<TablePlayer,Long> deadlines,Map<TablePlayer,?> alarms,
                     Map<TablePlayer,JsonObject> asks,Map<TablePlayer,JsonObject> answers,Map<TablePlayer,List<Integer>> exchange,
                     String phase,String vote,int tick,int turn,JsonObject ballot,Set<UUID> approvals){}
        State state(){var qs=new HashMap<TablePlayer,JsonObject>();g.asks.forEach((s,q)->qs.put(s,q.deepCopy()));
            return new State(poses(),List.copyOf(g.wall.tiles),Map.copyOf(g.deadlines),Map.copyOf(g.alarms),qs,Map.copyOf(g.answers),Map.copyOf(g.exchanged),
                    g.phase.name(),g.votePhase,g.tick,g.turn,g.votePacket(),Set.copyOf(g.approvals));}
        void reject(String tag,TablePlayer who,JsonObject cmd,String why){
            var before=state();events.clear();String error=null;
            try{g.action(who.id,cmd.deepCopy());}catch(IllegalArgumentException e){error=e.getMessage();}
            check(error!=null && error.equals(why),tag+" wrong outcome "+error);
            check(before.equals(state())&&events.isEmpty(),tag+" changed the table, deadline or sent an event");
            record(tag,obj("preset",g.preset,"phase",g.phase.name(),"seat",g.seats.indexOf(who),"tick",g.tick,"reason",error));
        }
        void ok(String tag,TablePlayer who,JsonObject cmd){
            int prior=g.tick;events.clear();g.action(who.id,cmd.deepCopy());checkPrivate();
            record(tag,obj("preset",g.preset,"seat",g.seats.indexOf(who),"type",str(cmd,"type",""),
                    "action",str(cmd,"action",""),"beforeTick",prior,"afterTick",g.tick,"afterPhase",g.phase.name(),"events",events.size()));
        }
        void checkPrivate(){
            for(var e:events){
                var packet=e.getAsJsonObject("packet");if(packet==null)continue;
                var recipient=g.identities.get(UUID.fromString(str(e,"player","")));
                for(String key:List.of("ask_hand_action_info","ask_other_action_info","do_action_info")){
                    var body=packet.getAsJsonObject(key);if(body==null)continue;
                    if(body.has("local_hand_tiles") || body.has("deal_tile"))
                        check(g.seats.indexOf(recipient)==num(body,body.has("deal_tile")?"action_player":"player_index",-1),"Disclosed another seat's private tile");
                    if(body.has("xueliu_exchange")){
                        var tiles=ints(body.getAsJsonObject("xueliu_exchange").getAsJsonArray("outgoing_tiles"));
                        check(g.seats.indexOf(recipient)==num(body,"player_index",-1)&&tiles.equals(g.exchanged.get(recipient)),"Wrong exchange recipient");
                    }
                }
            }
        }
        void returnToSeat(){
            var before=p.hand.stream().toList();events.clear();g.connection(p.id,true);checkPrivate();
            var msg=events.stream().filter(e->e.has("packet")&&e.getAsJsonObject("packet").has("game_info")).toList();
            check(msg.size()==1&&str(msg.getFirst(),"player","").equals(p.id.toString()),"Wrong reconnect snapshot recipient");
            var players=msg.getFirst().getAsJsonObject("packet").getAsJsonObject("game_info").getAsJsonArray("players_info");
            for(int i=0;i<4;i++){var row=players.get(i).getAsJsonObject();check((i==seat)==row.has("hand_tiles"),"Reconnect revealed another hand");
                if(i==seat)check(before.equals(ints(row.getAsJsonArray("hand_tiles"))),"Own hand changed");}
        }
        public void close(){clock.shutdownNow();}
    }
    static void flowerAndKong(){
        for(String preset:List.of("beginner","intermediate","advanced"))for(boolean opening:List.of(false,true))
            for(int seat=0;seat<4;seat++)for(boolean defaultTarget:List.of(false,true)){
                var hand=new ArrayList<>(HAND);if(opening&&seat>0)hand.removeLast();
                hand.set(2,51);hand.set(hand.size()-1,52);
                try(var t=new Table(preset,seat,hand,!opening||seat==0,0)){
                    var g=t.g;if(opening)g.openingFlowers(0);else g.handWindow();
                    check(LocalMatch.choices(g.asks.get(t.p)).contains("buhua"),"No flower option");
                    for(int bad:List.of(41,59,58))t.reject("flower_outside_or_absent",t.p,t.action("buhua",bad),"无效的花牌");
                    var expected=defaultTarget?51:52;var old=t.p.hand.size();
                    t.ok(defaultTarget?"flower_default":"flower_selected",t.p,t.action("buhua",defaultTarget?0:52));
                    check(t.p.flowers.contains(expected)&&t.p.hand.size()==old,"Wrong replacement");
                }
            }
        for(String preset:List.of("advanced","majsoul","tenhou","sichuan"))
            for(boolean second:List.of(false,true))for(boolean defaultTarget:List.of(false,true)){
                var hand=new ArrayList<>(List.of(22,22,22,22,33,33,33,33,24,26,29,31,35,38));if(!second)hand.set(7,34);
                try(var t=new Table(preset,2,hand,true,0)){
                    var g=t.g;g.handWindow();check(LocalMatch.choices(g.asks.get(t.p)).contains("angang"),"No kong offered");
                    t.reject("kong_wrong_candidate",t.p,t.action("angang",26),"无效的杠牌");
                    if(second)t.reject("ambiguous_kong",t.p,t.action("angang",0),"无效的杠牌");
                    int raw=defaultTarget&&!second?0:second?33:22,expected=raw==0?22:raw;
                    t.ok(raw==0?"singleton_kong_default":"kong_selected",t.p,t.action("angang",raw));
                    check(t.p.melds.stream().anyMatch(m->m.size()==8&&m.get(1)==expected),"Wrong kong");
                }
            }
    }
    static void claims(){
        for(String preset:List.of("beginner","majsoul","tenhou"))for(String choice:List.of("chi_left","chi_mid","chi_right","pass")){
            var h=List.of(11,12,14,15,17,19,22,24,26,29,31,35,38);
            try(var t=new Table(preset,1,h,false,13)){
                var g=t.g;var ask=g.asks.get(t.p);check(ask!=null&&LocalMatch.choices(ask).containsAll(List.of("chi_left","chi_mid","chi_right")),"Wrong chi window");
                for(int bad:List.of(-1,ask.getAsJsonObject("chi_candidates").getAsJsonArray("chi_mid").size()))
                    t.reject("chi_combo_outside_window",t.p,t.action("chi_mid",13,bad,null,null),"无效的吃牌");
                var cmd=t.action(choice,choice.equals("pass")?0:13);t.ok("valid_"+choice,t.p,cmd);
                check(!g.asks.containsKey(t.p)||g.phase!=LocalMatch.Phase.CLAIM,"Reply left own claim pending");
                t.reject("repeat_claim",t.p,cmd,"操作窗口已关闭");
            }
        }
        for(String preset:List.of("sichuan","sichuan_exchange"))for(String choice:List.of("pass","peng","hu_first")){
            try(var t=new Table(preset,1,List.of(21,21,22,23,24,25,26,27,31,32,33,35,35),false,21,2)){
                var ask=LocalMatch.choices(t.g.asks.get(t.p));var hu=ask.stream().filter(s->s.startsWith("hu_")).findFirst().orElseThrow();
                check(ask.contains("peng"),"Expected alternative pung to the ron");int before=t.p.passedRonFan;
                t.ok("sichuan_hu_or_pung_"+choice,t.p,t.action(choice.startsWith("hu_")?hu:choice,0));
                if(choice.equals("pass"))check(t.p.passedRonFan>=0,"Passed ron missing");
                if(choice.equals("peng"))check(t.p.passedRonFan==before,"Pung incorrectly applied passed-ron fan");
            }
        }
    }
    static void exchangeAndMissing(){
        for(String preset:List.of("sichuan","sichuan_exchange")){
            try(var t=new Table(preset,0,HAND,true,0)){
                var g=t.g;g.start();
                if(g.exchange){
                    check(g.phase==LocalMatch.Phase.EXCHANGE,"Missing opening exchange");
                    for(var p:g.seats){
                        var h=p.hand;var groups=new TreeMap<Integer,List<Integer>>();
                        for(int tile:h)groups.computeIfAbsent(tile/10,x->new ArrayList<>()).add(tile);
                        var good=groups.values().stream().filter(a->a.size()>=3).findFirst().orElseThrow().subList(0,3);
                        for(var bad:List.of(List.of(),List.of(11,21,31),List.of(19,19,19,19)))
                            t.reject("exchange_wrong_length_or_suit",p,t.action("xueliu_exchange_three",0,0,bad.stream().map(x->(Integer)x).toList(),null),"请选择手中同门的三张牌");
                        int few=11;while(Collections.frequency(h,few)>=3)few++;
                        t.reject("exchange_too_few_copies",p,t.action("xueliu_exchange_three",0,0,List.of(few,few,few),null),"请选择手中同门的三张牌");
                        var move=t.action("xueliu_exchange_three",0,0,good,null);t.ok("exchange_valid",p,move);
                        t.reject("exchange_already_submitted",p,move,"操作窗口已关闭");
                    }
                    check(g.phase==LocalMatch.Phase.EXCHANGE_ANIMATION,"Missing exchange transition");
                    t.reject("during_exchange_animation",t.p,t.action("pass",0),"操作窗口已关闭");
                    try{for(int i=0;i<20&&g.phase!=LocalMatch.Phase.VOID;i++)t.clock.next();}catch(Exception e){throw new AssertionError(e);}
                }
                check(g.phase==LocalMatch.Phase.VOID,"No void-suit request");
                for(var p:g.seats){
                    for(int bad:List.of(0,4))t.reject("void_suit_outside_range",p,t.action("dingque",bad),"请选择缺门");
                    var move=t.action("dingque",1);t.ok("void_suit_valid",p,move);
                    t.reject("duplicate_void_suit",p,move,"操作窗口已关闭");
                }
                check(g.phase==LocalMatch.Phase.HAND,"Opening did not reach ordinary game");
            }
        }
    }
    static void abortAndReady(){
        for(String preset:List.of("majsoul","tenhou"))try(var t=new Table(preset,0,
                List.of(11,19,21,29,31,39,41,42,43,44,45,46,47,15),true,0)){
            var g=t.g;g.handWindow();check(LocalMatch.choices(g.asks.get(t.p)).contains("jiuzhongjiupai"),"Nine-terminals option missing");
            t.ok("nine_terminals_abort",t.p,t.action("jiuzhongjiupai",0));check(g.phase==LocalMatch.Phase.READY,"No settlement");
            String result=g.resultId;
            for(int i=0;i<4;i++){
                var p=g.seats.get(i);
                t.reject("old_settlement_id",p,t.action("ready",0,0,null,"previous-finished-round"),"本次结算已结束");
                var cmd=t.action("ready",0,0,null,i%2==0?result:null);
                t.ok(i%2==0?"ready_confirmed_id":"ready_legacy_omits_id",p,cmd);t.reject("repeat_ready",p,cmd,"操作窗口已关闭");
            }
            check(g.phase!=LocalMatch.Phase.READY,"All four readiness replies did not advance");
        }
    }
    static void lifecycle()throws Exception{
        for(String preset:List.of("beginner","majsoul","sichuan"))try(var t=new Table(preset,2,HAND,true,0)){
            var g=t.g;g.handWindow();var move=t.action("hu_third",0);
            t.reject("unoffered_action",t.p,move,"此时不能进行该操作");
            var mismatch=move.deepCopy();mismatch.addProperty("gamestate_id",new UUID(1,33).toString());
            t.reject("different_table_id",t.p,mismatch,"对局已失效");
            var lobby=SalasasaProtocol.rooms();
            t.reject("lobby_envelope_at_game_entry",t.p,lobby,"对局已失效");
            lobby.addProperty("gamestate_id",g.id);lobby.addProperty("action_tick",g.tick);
            t.reject("lobby_route_with_active_game",t.p,lobby,"此时不能进行该操作");
            var cut=SalasasaProtocol.cut(g.channel,g.id,t.p.hand.getLast(),13,true,g.tick);cut.addProperty("local_hand_index",13);
            t.reject("other_seat_reply",g.seats.get(0),cut,"操作窗口已关闭");
            g.connection(t.p.id,false);t.reject("left_seat_with_pending",t.p,cut,"对局已失效");t.returnToSeat();
            for(int i=0;i<4;i++)t.ok("pause_ballot",g.seats.get(i),SalasasaProtocol.vote(g.id,i==0?"pause":"agree"));
            check(g.votePhase.equals("paused")&&g.frozen(),"Did not enter pause");
            t.reject("click_while_paused",t.p,cut,"操作窗口已关闭");
            for(int i=0;i<4;i++)t.ok("resume_ballot",g.seats.get(i),SalasasaProtocol.vote(g.id,i==0?"resume":"agree"));
            check(g.votePhase.equals("resume_countdown"),"Missing resume countdown");
            t.reject("click_during_resume_countdown",t.p,cut,"操作窗口已关闭");
            for(int n=0;n<20&&g.frozen();n++)t.clock.next();check(!g.frozen(),"Could not resume");
            t.ok("restored_turn_click",t.p,cut);
            for(var p:g.seats)g.connection(p.id,false);
            check(g.phase==LocalMatch.Phase.FINISHED,"Room survived final departure");t.events.clear();g.connection(t.p.id,true);
            check(t.events.isEmpty(),"Re-entering ended room spawned a new hand");
            t.reject("return_to_finished_game",t.p,cut,"对局已失效");
        }
    }
    static void hostRejection()throws Exception{
        var sent=new LinkedBlockingQueue<JsonObject>();var seats=names();var owner=seats.keySet().iterator().next();
        try(var host=LocalRulesHost.open(sent::add)){
            host.start("sichuan_exchange",seats,Map.of(),obj("random_seed","%064x".formatted(412)));
            String id=null;int revision=-1;var offers=new HashMap<UUID,List<Integer>>();var timeout=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
            while((id==null||revision<0||offers.size()<4)&&System.nanoTime()<timeout){
                var e=sent.poll(1,TimeUnit.SECONDS);if(e==null)continue;
                if(str(e,"event","").equals("started"))id=str(e,"game","");
                var packet=e.getAsJsonObject("packet");if(packet==null)continue;
                var info=packet.getAsJsonObject("game_info");
                if(info!=null){
                    var roster=info.getAsJsonArray("players_info");int own=num(info,"view_player_index",-1);
                    check(roster.asList().stream().map(JsonElement::getAsJsonObject).filter(p->p.has("hand_tiles")).count()==1,"Private mailbox exposed multiple hands");
                    var hand=ints(roster.get(own).getAsJsonObject().getAsJsonArray("hand_tiles"));
                    var suit=hand.stream().filter(tile->hand.stream().filter(other->other/10==tile/10).count()>=3).findFirst().orElseThrow()/10;
                    offers.put(UUID.fromString(str(e,"player","")),hand.stream().filter(tile->tile/10==suit).limit(3).toList());
                }
                if(!str(e,"player","").equals(owner.toString()))continue;
                var ask=packet.getAsJsonObject("ask_hand_action_info");if(ask!=null)revision=num(ask,"action_tick",-1);
            }
            check(id!=null&&revision>=0,"No private opening prompt over real host mailbox");
            var wrong=SalasasaProtocol.action("sichuan",id,"xueliu_exchange_three",0,0,List.of(11,21,31),null,revision,null);
            host.action(owner,wrong);boolean found=false;
            while(!found&&System.nanoTime()<timeout){
                var e=sent.poll(1,TimeUnit.SECONDS);if(e==null)continue;
                check(!str(e,"event","").equals("failed"),"Invalid human input closed room");
                if(str(e,"event","").equals("rejected")){check(str(e,"player","").equals(owner.toString()),"Host surfaced another player's rejection");found=true;}
            }
            check(found,"Missing targeted rejection");check(offers.size()==4,"No authorized hands from host");
            for(var seat:seats.keySet())host.action(seat,SalasasaProtocol.action("sichuan",id,"xueliu_exchange_three",0,0,offers.get(seat),null,revision,null));
            var acknowledgments=new HashSet<UUID>();
            while(acknowledgments.size()<4&&System.nanoTime()<timeout){
                var event=sent.poll(1,TimeUnit.SECONDS);if(event==null)continue;
                check(!List.of("rejected","failed").contains(str(event,"event","")),"Valid corrections failed");
                var packet=event.getAsJsonObject("packet");if(packet==null)continue;
                var ask=packet.getAsJsonObject("ask_hand_action_info");if(ask==null||!ask.has("xueliu_exchange"))continue;
                var recipient=UUID.fromString(str(event,"player",""));
                check(ints(ask.getAsJsonObject("xueliu_exchange").getAsJsonArray("outgoing_tiles")).equals(offers.get(recipient)),"Other seat's chosen three in mailbox");
                acknowledgments.add(recipient);
            }
            check(acknowledgments.size()==4,"Room did not survive recoverable input");
            record("serial_mailbox_owner_only",obj("recipient","requesting seat","fourSlotsAcknowledged",4,"roomRemainedLive",true));
        }
    }
    public static void main(String[] args)throws Exception{
        try(var writer=new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))){
            out=writer;flowerAndKong();claims();exchangeAndMissing();abortAndReady();lifecycle();hostRejection();
        }
        System.out.println(totals);
    }
}
