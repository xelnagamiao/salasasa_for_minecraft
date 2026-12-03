package cn.salasasa.local;

import cn.salasasa.local.bot.BotStrategy;
import cn.salasasa.local.bot.BotFallbackBoundary;
import cn.salasasa.platform.SalasasaProtocol;
import com.google.gson.*;
import java.io.*;
import java.math.BigInteger;
import java.nio.file.*;
import java.util.*;
import static cn.salasasa.local.Wire.*;

/** Independent oracle for robot moves, using real private windows and a running LocalMatch. */
public final class BotDecisionEdges {
    private static final List<String> PRESETS=List.of("beginner","intermediate","advanced","majsoul","tenhou","sichuan","sichuan_exchange");
    private static final List<Integer> REGULAR=List.of(14,12,36,19,24,33,28,23,18,31,16,26,32,17);
    private static final List<Integer> QUAD=List.of(13,14,13,24,32,13,27,36,16,21,35,17,22,13);
    private static PrintWriter out;
    private static final Map<String,Integer> totals=new TreeMap<>();
    static void check(boolean valid,String why){if(!valid)throw new AssertionError(why);}
    static void record(String category,String name,JsonObject extras){
        extras.addProperty("category",category);extras.addProperty("scenario",name);
        totals.merge(category,1,Integer::sum);out.println(extras);
    }
    static final class Table implements AutoCloseable {
        final MixedSeatMatrix.Clock clock=new MixedSeatMatrix.Clock();
        final List<JsonObject> events=new ArrayList<>();
        final LocalMatch g;final TablePlayer bot;final int seat;final int kind;
        Table(String preset,int kind,int requestedSeat,List<Integer> hand,List<List<Integer>> melds,
              boolean draw,int discard) {
            this.kind=kind;
            var names=new LinkedHashMap<UUID,String>();var bots=new HashMap<UUID,Integer>();int rotation=new TableRandom(BigInteger.valueOf(187)).below(4);
            for(int n=0;n<4;n++){
                int physical=Math.floorMod(n-rotation,4);var id=new UUID(0,n+1);
                names.put(id,"QA"+n);if(physical==requestedSeat)bots.put(id,kind);
            }
            g=new LocalMatch(clock,events::add,preset,names,bots,obj("random_seed","%064x".formatted(187),"use_flowers",true,
                    "red_dora",true,"tactical_call",false,"claim_protection",false),()->clock.clock);
            seat=requestedSeat;bot=g.seats.get(seat);check(bot.bot==kind,"Mis-seated test robot");
            g.wall=new LocalWall(g.rule,true,true,new TableRandom(BigInteger.valueOf(187)));g.turn=seat;
            for(var p:g.seats)p.reset(g.roundTime);
            for(var m:melds){
                for(int i=1;i<m.size();i+=2)take(m.get(i));bot.melds.add(List.copyOf(m));
            }
            for(int tile:hand){take(tile);bot.hand.add(tile);}bot.drawn=draw;
            if(discard>0)take(discard);
            for(var p:g.seats)if(p!=bot)while(p.hand.size()<13){
                int tile=g.wall.tiles.stream().filter(n->n<50&&n!=discard).findFirst().orElseThrow();take(tile);p.hand.add(tile);
            }
            if(discard>0){
                var source=g.seats.get(Math.floorMod(seat-1,4));source.hand.add(discard);source.drawn=true;
                g.turn=g.seats.indexOf(source);g.handWindow();
                var wire=SalasasaProtocol.cut(g.channel,g.id,discard,13,true,g.tick);wire.addProperty("local_hand_index",13);
                g.action(source.id,wire);
            }
        }
        void take(int tile){check(g.wall.tiles.remove(Integer.valueOf(tile)),"Nonexistent physical tile "+tile);}
        void window(boolean called){g.afterClaim=called;g.called=called;g.handWindow();}
        JsonObject personal(){
            var ask=g.asks.get(bot);check(ask!=null,"Bot was never asked");
            var v=g.botView(bot,ask);
            check(ints(v.getAsJsonArray("hand")).equals(bot.hand)&&num(v,"seat",-1)==seat,"Misaddressed private hand");
            check(v.getAsJsonArray("actions").equals(ask.getAsJsonArray("action_list")),"Private actions changed");
            for(var row:v.getAsJsonArray("opponents"))
                check(!row.getAsJsonObject().has("hand")&&!row.getAsJsonObject().has("hand_tiles"),"Opponent hand exposed");
            var other=g.seats.get((seat+1)%4);
            int old=other.hand.getFirst();int alternate=g.wall.tiles.stream().filter(n->n!=old&&n<40).findFirst().orElseThrow();
            int wallIndex=g.wall.tiles.indexOf(alternate);
            try{
                other.hand.set(0,alternate);g.wall.tiles.set(wallIndex,old);
                check(v.equals(g.botView(bot,ask)),"Opponent's hidden tile changed the bot's input");
            }finally{other.hand.set(0,old);g.wall.tiles.set(wallIndex,alternate);}
            var legal=new ArrayList<Integer>();
            for(int i=0;i<bot.hand.size();i++)if(legalIndex(i))legal.add(bot.hand.get(i));
            check(legal.equals(ints(v.getAsJsonArray("legal_discards"))),"Legal candidate multiset disagreement");
            return v;
        }
        boolean legalIndex(int i){
            if(i<0||i>=bot.hand.size())return false;
            int tile=bot.hand.get(i);
            if(bot.forbidden.contains(normal(tile))||bot.riichi&&i!=bot.hand.size()-1)return false;
            return !g.sichuan||bot.missing<=0||tile/10==bot.missing||bot.hand.stream().noneMatch(t->t/10==bot.missing);
        }
        JsonObject choose(String name,Set<String> allowed,boolean apply){
            return choose(name,allowed,apply,false);
        }
        JsonObject choose(String name,Set<String> allowed,boolean apply,boolean forceGeneric){
            var ask=g.asks.get(bot);var privateView=personal();var before=privateView.deepCopy();
            var move=forceGeneric?BotFallbackBoundary.generic(privateView):BotStrategy.choose(kind,privateView);
            String a=str(move,"action_type","");
            check(before.equals(privateView),"Strategy mutated private input");
            check(LocalMatch.choices(ask).contains(a)&&allowed.contains(a),name+": unoffered "+move+" from "+ask.get("action_list"));
            if(a.equals("cut")||a.equals("riichi_cut")){
                int i=num(move,"cutIndex",-1);check(legalIndex(i)&&num(move,"TileId",0)==bot.hand.get(i),"Illegal physical discard "+move);
                check(flag(move,"cutClass",false)==(i==bot.hand.size()-1&&bot.drawn),"Wrong draw designation");
                if(a.equals("riichi_cut"))check(ask.getAsJsonObject("riichi_candidate_cuts").has(""+bot.hand.get(i)),"Undeclarable riichi cut");
            }
            if(a.equals("angang")||a.equals("jiagang"))check(ints(ask.getAsJsonObject("kong_candidates").getAsJsonArray(a)).contains(normal(num(move,"TileId",0))),"Unavailable kong");
            if(a.equals("buhua"))check(bot.hand.contains(num(move,"TileId",-1))&&num(move,"TileId",-1)>=51&&num(move,"TileId",-1)<=58,"No such flower");
            if(a.equals("dingque"))check(num(move,"dingque_suit",0)>=1&&num(move,"dingque_suit",0)<=3,"Invalid missing suit");
            if(a.equals("xueliu_exchange_three")){
                var copy=new ArrayList<>(bot.hand);var selected=ints(move.getAsJsonArray("selected_tiles"));
                check(selected.size()==3&&selected.stream().allMatch(t->copy.remove(Integer.valueOf(t))),"Illegal exchange inventory");
                check(selected.stream().map(t->t/10).distinct().count()==1,"Mixed suit exchange");
            }
            if(apply){
                var decision=forceGeneric?translate(move):g.automatic(bot);String submitted=str(decision,"action","");
                // READY is dispatched by LocalMatch itself, before invoking a strategy.
                check(a.equals(submitted),"Actual automatic callback disagreed: "+move+" "+decision);
                var initial=List.copyOf(bot.hand);int tick=g.tick;g.accept(bot,decision);
                check(!g.asks.containsKey(bot)||g.tick!=tick||g.answers.containsKey(bot),"Callback accepted without advancing");
                if(a.equals("cut")||a.equals("riichi_cut")){
                    var after=new ArrayList<>(initial);int tile=after.remove(num(move,"cutIndex",-1));
                    check(after.equals(bot.hand)&&bot.oldRiver.getLast()==tile,"Accepted cut removed a different copy");
                }
            }
            record(forceGeneric?"forced_generic_valid_window":"legal_private_window",name,
                    obj("preset",g.preset,"robot",kind,"seat",seat,"private",before,"decision",move,"submitted",apply));
            return move;
        }
        JsonObject translate(JsonObject move){
            var cmd=move.deepCopy();String a=str(cmd,"action_type","");
            cmd.addProperty("action",a);cmd.addProperty("targetTile",num(cmd,"TileId",0));return cmd;
        }
        public void close(){clock.shutdownNow();}
    }
    static void hands() {
        for(String preset:PRESETS)for(int kind:List.of(0,2,3)){
            try(var t=new Table(preset,kind,0,QUAD,List.of(),true,0)){
                t.window(false);t.choose("quadruplicate",Set.of("cut","angang"),true);
            }
            for(boolean seq:List.of(false,true)){
                if(seq&&preset.startsWith("sichuan"))continue;
                var group=seq?List.of(1,11,0,12,0,13):List.of(0,19,0,19,1,19);
                var hand=List.of(seq?32:19,11,24,28,13,33,22,14,17,26,13);
                try(var t=new Table(preset,kind,1,hand,List.of(group),false,0)){
                    if(t.g.riichi)t.bot.forbidden.add(seq?13:19);
                    t.window(true);
                    var decision=t.choose(seq?"after_chow":"after_pung",Set.of("cut"),true);
                    check(!flag(decision,"cutClass",false),"Claim created a draw slot");
                }
            }
            try(var t=new Table(preset,kind,3,List.of(14,22,32,16,24,36,18,28,38,17,19),
                    List.of(List.of(0,19,1,19,0,19)),true,0)){
                t.g.called=true;t.g.handWindow();
                check(LocalMatch.choices(t.g.asks.get(t.bot)).contains("jiagang"),"Promotable pung missing from the window");
                t.choose("optional_pung_promotion",Set.of("cut","jiagang"),true);
            }
            try(var t=new Table(preset,kind,2,List.of(11,12,13,14,15,16,17,18,19,12,13,14,16,16),List.of(),true,0)){
                t.window(false);
                check(LocalMatch.choices(t.g.asks.get(t.bot)).contains("hu_self"),"Winning hand was not offered");
                t.choose("legal_self_draw",kind==0?Set.of("cut"):Set.of("hu_self"),true);
            }
            if(preset.equals("majsoul")||preset.equals("tenhou"))for(int red:List.of(105,205,305)){
                var hand=new ArrayList<>(QUAD);hand.set(0,normal(red));hand.set(5,normal(red));hand.set(10,red);hand.set(13,normal(red));
                for(boolean locked:List.of(false,true))try(var t=new Table(preset,kind,2,hand,List.of(),true,0)){
                    t.bot.riichi=locked;t.window(false);var move=t.choose(locked?"riichi_duplicate_lock":"red_five",Set.of("cut","riichi_cut"),true);
                    if(locked)check(num(move,"cutIndex",-1)==13,"Discarded held copy after riichi");
                }
            }
            if(preset.startsWith("sichuan"))try(var t=new Table(preset,kind,3,REGULAR,List.of(),true,0)){
                t.bot.missing=1;t.window(false);var move=t.choose("must_clear_missing_suit",Set.of("cut"),true);
                check(num(move,"TileId",0)/10==1,"Kept a tile in the missing suit");
            }
            if(preset.equals("sichuan_exchange"))try(var t=new Table(preset,kind,0,REGULAR,List.of(),true,0)){
                t.g.start();
                check(t.g.phase==LocalMatch.Phase.EXCHANGE,"No exchange window");
                t.choose("exchange",Set.of("xueliu_exchange_three"),true);
            }
            if(preset.equals("sichuan"))try(var t=new Table(preset,kind,0,REGULAR,List.of(),true,0)){
                t.g.start();t.choose("choose_missing_suit",Set.of("dingque"),true);
            }
        }
    }
    static void flowers() {
        for(String preset:List.of("beginner","intermediate","advanced"))for(int kind:List.of(0,2,3))for(boolean opening:List.of(false,true)){
            var hand=new ArrayList<>(REGULAR);hand.set(7,51);hand.set(13,52);
            try(var t=new Table(preset,kind,0,hand,List.of(),true,0)){
                int idx=t.g.wall.tiles.indexOf(53);check(idx>=0,"Flower missing");
                Collections.swap(t.g.wall.tiles,idx,t.g.wall.tiles.size()-2);
                for(int n=0;n<3;n++){int at=t.g.wall.tiles.size()-1-n;if(at==t.g.wall.tiles.size()-2)continue;
                    if(t.g.wall.tiles.get(at)>=51){int plain=t.g.wall.tiles.stream().filter(x->x<40).findFirst().orElseThrow();Collections.swap(t.g.wall.tiles,at,t.g.wall.tiles.indexOf(plain));}}
                if(opening)t.g.openingFlowers(0);else t.window(false);
                int replacements=0;
                while(t.g.asks.containsKey(t.bot)&&LocalMatch.choices(t.g.asks.get(t.bot)).contains("buhua")){
                    t.choose(opening?"opening_chained_flowers":"normal_chained_flowers",Set.of("buhua"),true);
                    check(++replacements<=8,"Unbounded replacement");
                }
                check(replacements>=3&&t.bot.flowers.containsAll(List.of(51,52,53))&&t.bot.hand.size()==14,"Flower chain did not restore usable hand");
                t.choose("post_flower_discard",Set.of("cut","angang"),true);
            }
        }
    }
    static void claims() {
        for(String preset:PRESETS)for(int kind:List.of(0,2,3)){
            boolean sc=preset.startsWith("sichuan");
            var hand=List.of(11,12,13,13,16,19,22,24,26,29,31,35,38);
            try(var t=new Table(preset,kind,1,hand,List.of(),false,13)){
                check(t.g.phase==LocalMatch.Phase.CLAIM,"No claim window");
                t.choose("offered_claim",sc?Set.of("pass","peng"):Set.of("pass","peng","chi_left","chi_right","chi_mid"),true);
            }
            var three=new ArrayList<>(hand);three.set(5,13);
            try(var t=new Table(preset,kind,1,three,List.of(),false,13)){
                check(LocalMatch.choices(t.g.asks.get(t.bot)).contains("gang"),"Exposed kong not offered");
                t.choose("discard_offers_open_kong",sc?Set.of("pass","peng","gang"):
                        Set.of("pass","peng","gang","chi_left","chi_right","chi_mid"),true);
            }
            try(var t=new Table(preset,kind,2,hand,List.of(),false,sc?37:47)){
                check(t.g.phase==LocalMatch.Phase.HAND && t.g.turn==t.seat,"Unclaimed discard did not advance to next draw");
                t.choose("nobody_can_answer_draw",Set.of("cut","angang","riichi_cut","buhua"),true);
            }
        }
    }
    static void parity(Path reference)throws IOException{
        for(var line:Files.readAllLines(reference)){
            var r=JsonParser.parseString(line).getAsJsonObject();var personal=r.getAsJsonObject("personal");int kind=num(personal,"kind",0);
            var move=BotStrategy.choose(kind,personal);
            for(var e:r.getAsJsonObject("expected").entrySet())check(e.getValue().equals(move.get(e.getKey())),"Platform robot parity "+r+" "+move);
            record("platform_reference","previously_exported",obj("robot",kind,"rule",str(personal,"rule",""),"expected",r.get("expected"),"actual",move));
        }
    }
    static void fallbacks(String mode) {
        boolean forced=mode.equals("all")||mode.equals("forced");
        boolean legal=mode.equals("all")||mode.equals("legal");
        for(String preset:List.of("advanced","majsoul","sichuan")){
            boolean riichi=preset.equals("majsoul");
            if(forced)for(boolean locked:riichi?List.of(false,true):List.of(false)){
                try(var t=new Table(preset,3,1,QUAD,List.of(),true,0)){
                    t.bot.riichi=locked;
                    if(t.g.sichuan)t.bot.missing=1;
                    t.window(false);
                    t.choose(locked?"generic_riichi_lock":"generic_quad_or_legal_cut",Set.of("cut","riichi_cut","angang"),true,true);
                }
            }
            if(forced)try(var t=new Table(preset,3,1,List.of(11,12,13,13,16,19,22,24,26,29,31,35,38),List.of(),false,13)){
                t.choose("generic_claim_or_pass",Set.of("pass","chi_left","chi_right","chi_mid","peng"),true,true);
            }
            if(forced)try(var t=new Table(preset,3,1,List.of(11,12,14,15,13,13,13,19,22,28,31,35,38),List.of(),false,13)){
                var ask=LocalMatch.choices(t.g.asks.get(t.bot));
                check(ask.containsAll(List.of("gang","peng","pass")),"Missing expected claim candidates");
                if(!t.g.sichuan)check(ask.containsAll(List.of("chi_left","chi_right","chi_mid")),"Expected all three physical chi choices");
                t.choose("generic_competing_claims",new HashSet<>(ask),true,true);
            }
            if(forced)try(var t=new Table(preset,3,3,List.of(14,22,32,16,24,36,18,28,38,17,19),List.of(List.of(0,19,1,19,0,19)),true,0)){
                t.g.called=true;t.g.handWindow();
                t.choose("generic_pung_upgrade_or_cut",Set.of("jiagang","cut"),true,true);
            }
            if(forced&&riichi)try(var t=new Table(preset,3,2,List.of(11,12,13,21,22,23,31,32,33,41,41,15,16,47),List.of(),true,0)){
                t.window(false);
                check(LocalMatch.choices(t.g.asks.get(t.bot)).contains("riichi_cut"),"Expected riichi candidate");
                t.choose("generic_riichi_cut",Set.of("riichi_cut"),true,true);
            }
            if(legal)for(int kind:List.of(0,2,3))try(var t=new Table(preset,kind,2,REGULAR,List.of(),true,0)){
                t.g.finishRound(t.g.riichi?"ryuukyoku":"liuju");
                check(t.g.phase==LocalMatch.Phase.READY,"Settlement not waiting for ready");
                t.choose("settlement_ready_shortcut",Set.of("ready"),true);
            }
        }
        if(!mode.equals("all")&&!mode.equals("defensive"))return;
        // An intersecting nonflower discard exists in each normal GB cut window. Artificially
        // suppressing buhua and allowing only the flower makes the specialized plan return null.
        var synthetic=obj("rule","guobiao","actions",List.of("cut","pass"),"hand",List.of(13,51),
                "legal_discards",List.of(51),"has_draw_slot",true);
        var next=BotStrategy.choose(3,synthetic);
        check(str(next,"action_type","").equals("cut")&&num(next,"cutIndex",-1)==1&&num(next,"TileId",0)==51,"Null plan fallback");
        record("inconsistent_private_view","high_performance_no_plan",obj("input",synthetic,"decision",next));
        for(String rule:List.of("guobiao","sichuan","riichi"))for(int kind:List.of(0,2,3)){
            var lonePass=obj("rule",rule,"actions",List.of("pass"),"hand",REGULAR,"melds",List.of(),"offered_tile",0);
            var pass=BotStrategy.choose(kind,lonePass);
            check(str(pass,"action_type","").equals("pass"),"Pass-only fallback");
            record("direct_control_window","pass_only",obj("robot",kind,"rule",rule,"decision",pass));
        }
        for(int kind:List.of(0,2,3)){
            var empty=obj("rule","guobiao","actions",List.of(),"hand",REGULAR);
            boolean refused=false;
            try{BotStrategy.choose(kind,empty);}catch(IllegalArgumentException e){refused=true;}
            check(refused,"Empty actions accepted");record("inconsistent_private_view","empty_actions",obj("robot",kind,"rejected",true));
        }
        var bad=obj("rule","guobiao","actions",List.of("cut"),"hand",List.of(13,22),"legal_discards",List.of(41));
        boolean rejected=false;
        try{BotStrategy.choose(3,bad);}catch(IllegalArgumentException e){rejected=true;}
        check(rejected,"No legal move should be fabricated");
        record("inconsistent_private_view","no_legal_discard",obj("input",bad,"rejected",true));
    }
    public static void main(String[] args)throws Exception{
        Path dest=Path.of(args[0]);
        String mode=args.length>2?args[2]:"all";
        try(var writer=new PrintWriter(Files.newBufferedWriter(dest.resolve(mode.equals("all")?"cases.jsonl":mode+".jsonl")))){
            out=writer;
            if(mode.equals("all")||mode.equals("legal")){hands();flowers();claims();}
            fallbacks(mode);
            if(mode.equals("all")||mode.equals("reference"))parity(Path.of(args[1]));
        }
        System.out.println(totals);
    }
}
