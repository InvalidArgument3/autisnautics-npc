package dev.autisnautics.npc.bot;

import com.google.gson.*;
import dev.autisnautics.npc.ai.*;
import dev.autisnautics.npc.build.TemplateStore;
import dev.autisnautics.npc.llm.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.*;
import java.util.*;
import java.util.concurrent.*;

/** World-owned faction. Only server-thread code commits jobs and exchanges. */
public final class Settlement {
    public static final UUID OWNER=UUID.fromString("ff80ff4b-a312-4ab5-b79d-b1eefd699b32");
    private static final Gson JSON=new Gson();
    private record Project(String item,int target,String template,long site){}
    private record Offer(String wanted,int amount,String payment,int reward){}
    private record Memory(int reputation,String last){}
    private static final class State {
        boolean running;
        String dimension="", mission="Maintain the settlement";
        long home;
        List<Project> jobs=new ArrayList<>();
        Map<String,Offer> offers=new LinkedHashMap<>();
        Map<UUID,Memory> memory=new LinkedHashMap<>();
        Map<String,String> personas=new LinkedHashMap<>();
        List<String> audit=new ArrayList<>();
    }
    private State state=new State();
    private final Map<UUID,Long> cooldown=new HashMap<>();
    private CompletableFuture<JsonObject> plan,conversation;
    private ServerPlayer visitor;
    private UUID speaker;
    private String question;
    private long nextPlan,nextTalk;
    private int failures;
    private List<UUID> roster=List.of();
    private List<Project> choices=List.of();
    public void report(BotRecord r,Component event){
        String text=event.getString();
        log(r.name+" "+text.substring(0,Math.min(text.length(),160)));
    }
    public String pause(){
        state.running=false;
        cancel();
        for(var r:workers()){
            if(r.entity!=null)r.entity.brain.accept(Order.stay(r.entity.blockPosition()));
            r.team=null;
            r.order=Order.stay(r.lastPos);
        }
        return log("Paused and cancelled active work.");
    }

    public boolean awake(BotRecord r){return state.running && OWNER.equals(r.owner);}
    String save(){return JSON.toJson(state);}
    void load(String data){if(!data.isEmpty())state=JSON.fromJson(data,State.class);}
    private String log(String line){
        if(state.audit.size()>=32)state.audit.removeFirst();
        state.audit.add(System.currentTimeMillis()+" "+line);
        return line;
    }
    private List<BotRecord> workers(){return BotManager.get().botsOf(OWNER);}
    private static Item item(String key){
        var i=BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(key)).orElseThrow();
        if(i==Items.AIR)throw new IllegalArgumentException();
        return i;
    }
    private static int count(String n,int max){
        int value=Integer.parseInt(n);
        if(value<1 || value>max) throw new IllegalArgumentException();
        return value;
    }
    private static String id(String key){return BuiltInRegistries.ITEM.getKey(item(key)).toString();}
    private static boolean near(ServerPlayer p,BotPlayer b){
        return b!=null && b.isAlive() && p.isAlive() && !p.isSpectator() && p.level()==b.level() && p.distanceToSqr(b)<=64;
    }
    private static String dim(ServerPlayer player){return player.level().dimension().location().toString();}
    private void remember(UUID player,Memory value){
        state.memory.remove(player);
        if(state.memory.size()>=256)state.memory.remove(state.memory.keySet().iterator().next());
        state.memory.put(player,value);
    }
    private Memory memory(ServerPlayer player){return state.memory.getOrDefault(player.getUUID(),new Memory(0,""));}
    private int stock(String key){
        int n=0;
        for(var r:workers()) if(r.entity!=null) n+=r.entity.getInventory().countItem(item(key));
        return n;
    }
    private String board(){
        var out=new StringBuilder();
        state.offers.forEach((name,o)->{
            int need=shortage(o.wanted);
            if(need>=o.amount && stock(o.payment)>=o.reward)
                out.append(name+" bring "+o.amount+" "+o.wanted+" for "+o.reward+" "+o.payment+"; ");
        });
        return out.isEmpty()?"No funded shortages.":out.toString();
    }
    private int shortage(String key){
        return state.jobs.stream().filter(j->j.item.equals(key)).mapToInt(Project::target).max().orElse(0)-stock(key);
    }
    private static int slot(ServerPlayer p,String key,int count){
        var list=p.getInventory().items;
        for(int i=0;i<list.size();i++){
            var stack=list.get(i);
            if(stack.is(item(key)) && stack.getCount()>=count && stack.getComponentsPatch().isEmpty())return i;
        }
        return -1;
    }
    private String trade(ServerPlayer p,BotPlayer b,String name){
        var o=state.offers.get(name);
        if(o==null || shortage(o.wanted)<o.amount || !b.brain.availableForTeam() || b.brain.fighting()
            || p.containerMenu!=p.inventoryMenu || b.containerMenu!=b.inventoryMenu)return "Contract unavailable.";
        var a=p.getInventory();
        var z=b.getInventory();
        int src=slot(p,o.wanted,o.amount), pay=slot(b,o.payment,o.reward);
        int dst=a.getFreeSlot(), receive=z.getFreeSlot();
        if(Math.min(Math.min(src,pay),Math.min(dst,receive))<0)return "Need plain stock in one stack and one free slot each.";
        var goods=a.getItem(src).split(o.amount);
        var payment=z.getItem(pay).split(o.reward);
        z.setItem(receive,goods);
        a.setItem(dst,payment);
        a.setChanged();
        z.setChanged();
        var mem=memory(p);
        remember(p.getUUID(),new Memory(mem.reputation+1,mem.last));
        return log("Completed "+name+" with "+p.getUUID()+" via "+b.record.name);
    }

    public String command(ServerPlayer p,String line){
        if(line.isBlank() || line.length()>360)return "Invalid request.";
        String[] a=line.strip().split(" +");
        var manager=BotManager.get();
        try{
            if(a[0].equals("status") && p.hasPermissions(2))return (state.running?"Running":"Paused")+" | "+state.mission+" | "+workers().size()+" workers | "+state.jobs;
            if(a[0].equals("board"))return board()+" Reputation "+memory(p).reputation;
            if(a[0].equals("talk") || a[0].equals("trade")){
                var r=manager.byName(a[1]);
                if(!state.running || r==null || !awake(r) || !near(p,r.entity))return "Approach an active settlement worker.";
                if(a[0].equals("trade"))return trade(p,r.entity,a[2]);
                return talk(p,r,line.strip().split(" +",3)[2]);
            }
            if(!p.hasPermissions(2))return "Operator only.";
            if(a[0].equals("audit"))return String.join("\n",state.audit);
            if(a[0].equals("pause"))return pause();
            if(a[0].equals("start")){
                if(state.dimension.isBlank()){
                    state.home=p.blockPosition().asLong();
                    state.dimension=dim(p);
                }
                state.running=true;
                nextPlan=0;
                return log("Settlement active.");
            }
            if(!state.running || !dim(p).equals(state.dimension) || !p.blockPosition().closerThan(BlockPos.of(state.home),96))
                return "Start or approach the settlement first.";
            switch(a[0]){
                case "hire" -> {
                    if(workers().size()>=Math.min(8,manager.maxBotsFor(OWNER)) || manager.validateNewName(a[1])!=null)return "Limit or invalid name.";
                    var r=manager.hire(OWNER,"Settlement",a[1],p.serverLevel(),p.position(),null,true);
                    r.llmMode=true;
                    r.autoEquip=true;
                    r.skills.live(true);
                    manager.issueOrder(r,Order.stay(p.blockPosition()));
                    state.personas.put(r.name,a.length>2?line.strip().split(" +",3)[2]:"helpful settler");
                }
                case "supply" -> {
                    var pos=new BlockPos(Integer.parseInt(a[2]),Integer.parseInt(a[3]),Integer.parseInt(a[4]));
                    if(!pos.closerThan(p.blockPosition(),8) || workers().isEmpty())return "Approach the supply block with a crew hired.";
                    var key=id(a[1]);
                    for(var worker:workers())worker.supplies.set(p.level().dimension().location(),pos,key);
                }
                case "mission" -> state.mission=line.strip().split(" +",2)[1];
                case "stock" -> {
                    String key=id(a[1]);
                    int amount=count(a[2],256);
                    if(state.jobs.size()>=16)return "Project limit.";
                    state.jobs.removeIf(j->j.item.equals(key));
                    state.jobs.add(new Project(key,amount,"",state.home));
                }
                case "build" -> {
                    if(!TemplateStore.validName(a[1]) || state.jobs.size()>=16)return "Invalid template or project limit.";
                    state.jobs.add(new Project("",0,a[1],p.blockPosition().asLong()));
                }
                case "contract" -> {
                    if(!a[1].matches("[a-z0-9_]{1,24}") || state.offers.size()>=16 || item(a[2])==item(a[4]))return "Invalid offer.";
                    state.offers.put(a[1],new Offer(id(a[2]),count(a[3],item(a[2]).getDefaultInstance().getMaxStackSize()),
                        id(a[4]),count(a[5],item(a[4]).getDefaultInstance().getMaxStackSize())));
                }
                case "clear" -> {state.jobs.clear();state.offers.clear();}
                default -> {return "Use start, hire, mission, stock, build, contract, board, trade, talk, status, pause, clear or audit.";}
            }
            if(plan!=null)plan.cancel(false);
            plan=null;
            return log(p.getUUID()+" "+line);
        }catch(RuntimeException invalid){return "Invalid settlement arguments.";}
    }
    private void cancel(){
        if(plan!=null)plan.cancel(false);
        if(conversation!=null)conversation.cancel(false);
        plan=conversation=null;
        visitor=null;
    }
    private Request request(BotRecord r,String task,String context){
        return new Request(r.id,OWNER,r.name,task,r.entity.getX(),r.entity.getY(),r.entity.getZ(),r.entity.getHealth(),
            Map.of(),List.of(),List.of(context),List.of(),null,true);
    }
    private String talk(ServerPlayer p,BotRecord r,String message){
        long now=System.nanoTime();
        var client=LlmService.directorClient();
        if(client==null || conversation!=null || now<nextTalk || now<cooldown.getOrDefault(p.getUUID(),0L))
            return "Conversation unavailable or cooling down.";
        nextTalk=now+TimeUnit.SECONDS.toNanos(5);
        cooldown.put(p.getUUID(),now+TimeUnit.SECONDS.toNanos(20));
        visitor=p;
        speaker=r.id;
        question=message;
        conversation=client.ask(request(r,Request.TALK,"Role "+state.personas.get(r.name)+" mission "+state.mission+
            " offers "+board()+" prior private context "+memory(p)+" visitor says "+message)).orTimeout(90,TimeUnit.SECONDS);
        return "Waiting for "+r.name;
    }
    private void answer(BotManager manager){
        if(conversation==null || !conversation.isDone())return;
        try{
            var r=manager.byId(speaker);
            if(r==null || !awake(r) || !near(visitor,r.entity) || visitor.getServer().getPlayerList().getPlayer(visitor.getUUID())!=visitor)return;
            var result=conversation.join();
            if(!"say".equals(result.get("action").getAsString()))throw new IllegalArgumentException();
            var msg=result.get("text").getAsString().replaceAll("[\\p{Cntrl}§]"," ").strip();
            if(msg.isBlank() || msg.length()>400)throw new IllegalArgumentException();
            visitor.sendSystemMessage(Component.literal(r.name+" whispers: "+msg));
            remember(visitor.getUUID(),new Memory(memory(visitor).reputation,question+" / "+msg));
        }catch(RuntimeException invalid){visitor.sendSystemMessage(Component.literal("No valid reply."));}
        finally{conversation=null;visitor=null;}
    }
    public void tick(BotManager manager,int now){
        if(!state.running || now%20!=0)return;
        answer(manager);
        if(now%1200==0){
            cooldown.entrySet().removeIf(e->e.getValue()<System.nanoTime());
            var faction=workers();
            for(var teacher:faction)for(var student:faction)if(teacher!=student)teacher.skills.teach(student.skills);
        }
        if((plan==null && now<nextPlan) || (plan!=null && !plan.isDone()))return;
        var crew=workers().stream().filter(r->r.entity!=null && r.entity.isAlive() && dim(r.entity).equals(state.dimension)
            && r.entity.brain.availableForTeam() && !r.entity.brain.fighting()).limit(8).toList();
        if(crew.isEmpty() || state.jobs.isEmpty()){plan=null;nextPlan=now+100;return;}
        if(plan==null){
            nextPlan=now+1200;
            var client=LlmService.directorClient();
            if(client==null)return;
            // A response indexes the exact menu shown, including when earlier targets are full.
            choices=state.jobs.stream().filter(j->j.item.isEmpty() || shortage(j.item)>0).toList();
            if(choices.isEmpty())return;
            var menu=new ArrayList<String>();
            for(int i=0;i<choices.size();i++){
                var j=choices.get(i);
                menu.add("project "+i+" "+j+" deficit "+(j.item.isEmpty()?1:shortage(j.item)));
            }
            roster=crew.stream().map(r->r.id).toList();
            String context=state.mission+" workers "+crew.stream().map(r->r.name+" "+state.personas.get(r.name)).toList()
                +" available projects "+menu;
            try{plan=client.ask(request(crew.getFirst(),Request.DIRECT,context)).orTimeout(90,TimeUnit.SECONDS);}
            catch(RuntimeException e){log("Planner unavailable");}
            return;
        }
        try{
            if(!roster.equals(crew.stream().map(r->r.id).toList()))return;
            var result=plan.join();
            if(!"plan".equals(result.get("action").getAsString()))throw new IllegalArgumentException();
            int index=result.get("project").getAsBigDecimal().intValueExact();
            var job=choices.get(index);
            if(!state.jobs.contains(job))return;
            int leader=result.has("worker")?result.get("worker").getAsBigDecimal().intValueExact():0;
            var r=crew.get(leader);
            if(!job.template.isEmpty()){
                manager.issueOrder(r,Order.build(job.template,BlockPos.of(job.site),0));
                state.jobs.remove(job);
                log("Assigned template "+job.template+" to "+r.name);
            }else{
                int n=shortage(job.item);
                if(n<=0 || workers().stream().anyMatch(m->m.team!=null))return;
                var goal=new TeamGoal(job.item,Math.min(n,32),crew.size(),k->4);
                for(int i=0;i<crew.size();i++)crew.get((i+leader)%crew.size()).entity.brain.joinTeam(goal,i);
                log("Assigned "+job.item+" to "+crew.size()+" workers");
            }
            failures=0;
        }catch(RuntimeException invalid){log("Rejected director reply");failures++;}
        finally {plan=null;nextPlan=now+1200L*(1+Math.min(4,failures));}
    }
}
