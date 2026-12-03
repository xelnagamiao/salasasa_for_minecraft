package cn.salasasa.local;

import static cn.salasasa.local.Wire.*;
import com.google.gson.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** Run one comma-separated batch of physical rosters in a release-only JVM. Distinct JVMs own distinct rosters. */
public final class NaturalRosterCalls {
    private final Path root, progress;
    private final Path referenceProgress;
    private final JsonObject seedExamples;
    private final Map<String,Map<Long,Integer>> known = new HashMap<>();
    private NaturalRosterCalls(Path root,Path examples,Path referenceRoot) throws Exception {
        this.root=root;
        this.referenceProgress=referenceRoot==null?null:referenceRoot.resolve("progress");
        this.progress=root.resolve("progress");
        Files.createDirectories(progress);
        seedExamples=new JsonObject();
        try(var lines=Files.lines(examples)) {
            lines.forEach(line->{
                var r=JsonParser.parseString(line).getAsJsonObject();
                seedExamples.addProperty(str(r,"case",""),r.get("seed").getAsLong());
            });
        }
    }

    private void learn(String key,long seed,int weight) {
        known.computeIfAbsent(key,k->new HashMap<>()).merge(seed,weight,Integer::sum);
    }

    private void readCompleted(int roster) throws Exception {
        known.clear();
        for(var e:seedExamples.entrySet())learn(e.getKey(),e.getValue().getAsLong(),1);
        try(var files=Files.newDirectoryStream(progress,"*.json")) {
            for(Path f:files) {
                var j=JsonParser.parseString(Files.readString(f)).getAsJsonObject();
                int other=num(j,"roster",-1);
                int same=0;for(int i=0;i<4;i++)if((roster>>(2*i)&3)==(other>>(2*i)&3))same++;
                int weight=1+same + (NaturalCallViews.humanMask(roster)==NaturalCallViews.humanMask(other)?7:0);
                for(var e:j.getAsJsonObject("seeds").entrySet())learn(e.getKey(),e.getValue().getAsLong(),weight);
            }
        }
    }

    private long nextSeed(NaturalCallViews run,boolean riichi,Set<Long> visited,int roster) {
        var score=new TreeMap<Long,Integer>();
        for(int seat=0;seat<4;seat++)if((NaturalCallViews.humanMask(roster)&(1<<seat))!=0)
            for(String action:NaturalCallViews.TARGETS) {
                String key=action+"-"+seat;
                if(action.equals("riichi_cut")!=riichi || run.captured.contains(key))continue;
                known.getOrDefault(key,Map.of()).forEach((seed,weight)->{
                    if(!visited.contains(seed))score.merge(seed,weight,Integer::sum);
                });
            }
        long best=0;int top=0;
        for(var e:score.entrySet())if(e.getValue()>top){best=e.getKey();top=e.getValue();}
        if(best!=0)return best;
        for(long seed=1;;seed++)if(!visited.contains(seed))return seed;
    }

    private void run(int roster) throws Exception {
        String name="%03d".formatted(roster);
        Path destination=root.resolve(name+".jsonl"),summary=progress.resolve(name+".json");
        if(Files.exists(summary))return;
        int humans=Integer.bitCount(NaturalCallViews.humanMask(roster));
        if(humans==0)throw new IllegalArgumentException("All-bot roster "+roster);
        if(referenceProgress==null)readCompleted(roster);
        long started=System.nanoTime();
        int[] tried=new int[2];
        var samples=new LinkedHashMap<String,Long>();
        try(var writer=Files.newBufferedWriter(destination)) {
            var run=new NaturalCallViews(writer,false,roster);
            if(referenceProgress!=null){
                var reference=JsonParser.parseString(Files.readString(referenceProgress.resolve(name+".json"))).getAsJsonObject();
                var requested=new LinkedHashMap<String,Long>();
                reference.getAsJsonObject("seeds").entrySet().forEach(e->requested.put(e.getKey(),e.getValue().getAsLong()));
                if(num(reference,"roster",-1)!=roster || requested.size()!=humans*6)throw new AssertionError("Invalid reference "+name);
                run.requestedSeeds=Map.copyOf(requested);
                for(int r=0;r<2;r++) {
                    boolean riichi=r==1;
                    var rounds=new LinkedHashSet<Long>();
                    requested.forEach((key,seed)->{if(key.startsWith("riichi_cut-")==riichi)rounds.add(seed);});
                    for(long seed:rounds){run.play(riichi?"majsoul":"beginner",seed);tried[r]++;}
                    if(!run.completePreset(riichi))throw new AssertionError("Reference seeds failed to reproduce "+name+" "+run.captured);
                }
                if(!requested.equals(run.seeds))throw new AssertionError("Changed reference seeds "+name);
            }else for(int r=0;r<2;r++) {
                boolean riichi=r==1;
                var seen=new HashSet<Long>();
                while(!run.completePreset(riichi)) {
                    long seed=nextSeed(run,riichi,seen,roster);
                    seen.add(seed);tried[r]++;
                    run.play(riichi?"majsoul":"beginner",seed);
                    if(seen.size()>30000)throw new AssertionError("Incomplete roster "+roster+" "+run.captured);
                }
            }
            samples.putAll(run.seeds);
        }
        int rows=0;
        var unique=new HashSet<String>();
        try(var lines=Files.lines(destination)) {
            for(var it=lines.iterator();it.hasNext();) {
                var j=JsonParser.parseString(it.next()).getAsJsonObject();
                int viewer=num(j,"viewer",-1),actor=num(j,"actor",-1);
                if((roster>>(viewer*2)&3)!=0 || (roster>>(actor*2)&3)!=0 || num(j,"roster",-1)!=roster
                        || !unique.add(str(j,"case","")+"/"+viewer+"/"+str(j,"stage","")))throw new AssertionError("Unexpected view");
                rows++;
            }
        }
        if(samples.size()!=humans*6 || rows!=12*humans*humans)throw new AssertionError("Incomplete file "+name);
        var data=obj("roster",roster,"humans",humans,"cases",samples.size(),"views",rows,"seeds",samples,
                "natural_rounds_searched",List.of(tried[0],tried[1]),"elapsed_ms",(System.nanoTime()-started)/1_000_000L,
                "sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(destination))));
        var temp=Files.createTempFile(progress,name,".part");Files.writeString(temp,data.toString());
        Files.move(temp,summary,StandardCopyOption.ATOMIC_MOVE);
        System.out.println(data);
    }

    public static void main(String[] args) throws Exception {
        var batch=new NaturalRosterCalls(Path.of(args[0]),Path.of(args[1]),args.length>3?Path.of(args[3]):null);
        for(String code:args[2].split(","))batch.run(Integer.parseInt(code));
    }
}
