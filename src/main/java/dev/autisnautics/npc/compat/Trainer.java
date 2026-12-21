package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.*;
import dev.autisnautics.npc.ai.*;
import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/** One resumable training goal per active NPC. Party data belongs to Cobblemon. */
public final class Trainer {
    private static final String ROOT="com.cobblemon.mod.common.";
    private static final List<String> STARTERS=List.of(("bulbasaur charmander squirtle chikorita cyndaquil totodile treecko torchic mudkip "+
        "turtwig chimchar piplup snivy tepig oshawott chespin fennekin froakie rowlet litten popplio grookey scorbunny sobble sprigatito fuecoco quaxly").split(" "));
    private static final Set<String> TYPES=Set.of("balanced normal fighting flying poison ground rock bug ghost steel fire water grass electric psychic ice dragon dark fairy".split(" "));
    private boolean openChallenges;
    private UUID invitation;
    private long expiry,next,until,rotateAt;
    private boolean autonomous,recruit;
    private String lastNotice="";
    private void finish(BotPlayer b) {
        cancel();
        b.record.trainingPlan="";
        b.record.trainingHome=null; b.record.trainingMember=null;
        b.brain.nav.stop();
    }
    private String goal="",species="";
    private int level;
    private UUID trainee;
    private String evolution,focusEv;
    private static final List<String> STATS=List.of("HP","ATTACK","SPECIAL_ATTACK","DEFENCE","SPECIAL_DEFENCE","SPEED");
    private static Object branchFor(Object mon,String target) throws ReflectiveOperationException {
        for(var e:(Iterable<?>)get(mon,"Evolutions")) {
            if(!Class.forName(ROOT+"api.pokemon.evolution.PassiveEvolution").isInstance(e)) continue;
            String result=(String)get(get(e,"Result"),"Species");
            if(result!=null && result.substring(result.indexOf(':')+1).equalsIgnoreCase(target)) return e;
        }
        return null;
    }
    private LivingEntity target;
    private net.minecraft.core.BlockPos healer,home,patrol;
    private final Set<net.minecraft.core.BlockPos> failedApproaches=new HashSet<>();
    private long approachUntil;
    private ResourceLocation ball;
    private long wanderAt;
    public void cancel() {
        autonomous=false; goal=""; target=null; healer=patrol=null;
        bracket.clear(); first=second=null;
    }
    private final ArrayDeque<UUID> bracket=new ArrayDeque<>();
    private UUID first,second;
    private static Object get(Object o,String name) throws ReflectiveOperationException {
        return o.getClass().getMethod("get"+name).invoke(o);
    }
    private static int number(Object o,String key) throws ReflectiveOperationException { return (int)get(o,key); }
    private static String name(Object mon) throws ReflectiveOperationException {
        return get(get(mon,"Species"),"Name").toString().toLowerCase(Locale.ROOT);
    }
    private static Set<String> types(Object mon) throws ReflectiveOperationException {
        Set<String> out=new HashSet<>();
        for(var t:(Iterable<?>)get(mon,"Types")) out.add(get(t,"Name").toString().toLowerCase(Locale.ROOT));
        return out;
    }
    private static Object slot(Object store,int i) throws ReflectiveOperationException {
        return store.getClass().getMethod("get",int.class).invoke(store,i);
    }
    private static void say(BotPlayer b,String msg) { b.brain.say(Component.literal(msg)); }

    public void starterTick(BotPlayer b,int elapsed) {
        if (!Cobble.ready() || b.record.starterTicks<=0) return;
        if ((b.record.starterTicks-=elapsed)<=0) say(b,command(b,"starter","random"));
    }
    private String starter(BotPlayer b,String choice) throws ReflectiveOperationException {
        var party=Cobble.team(b);
        if(b.record.gotStarter || party.iterator().hasNext()) return "already has a team or starter.";
        if(choice.equals("random")) choice=STARTERS.get(b.getRandom().nextInt(STARTERS.size()));
        if(!STARTERS.contains(choice)) return "needs a standard regional starter or random.";
        var parser=Class.forName(ROOT+"api.pokemon.PokemonProperties").getField("Companion").get(null);
        var spec=parser.getClass().getMethod("parse",String.class).invoke(parser,choice+" level=5");
        var mon=spec.getClass().getMethod("create").invoke(spec);
        mon.getClass().getMethod("setTradeable",boolean.class).invoke(mon,false);
        if(!(boolean)party.getClass().getMethod("add",mon.getClass()).invoke(party,mon)) return "couldn't add starter.";
        b.record.gotStarter=true;
        b.record.starterTicks=0;
        return "chose "+choice+".";
    }

    public static String challenge(ServerPlayer player,String bot) {
        var r=BotManager.get().byName(bot);
        if(r==null || r.entity==null || !r.entity.brain.training.trainer.openChallenges)
            return "This trainer isn't accepting challenges.";
        return Compat.attempt("NPC duel","Battle unavailable.",()->Training.duel(r.entity,player));
    }
    public static String accept(ServerPlayer player,String bot) {
        var r=BotManager.get().byName(bot);
        if(r==null || r.entity==null) return "No active challenger.";
        var t=r.entity.brain.training.trainer;
        if(!player.getUUID().equals(t.invitation) || player.level().getGameTime()>t.expiry) return "No current invitation.";
        t.invitation=null;
        return Compat.attempt("NPC duel","Battle unavailable.",()->Training.duel(r.entity,player));
    }
    private String battle(BotPlayer b,String opponent) throws ReflectiveOperationException {
        var r=BotManager.get().byName(opponent);
        if(r!=null) {
            if(r.entity==null || !r.owner.equals(b.record.owner)) return "needs an active bot of the same owner.";
            return Training.duel(b,r.entity);
        }
        var p=b.serverLevel().getServer().getPlayerList().getPlayerByName(opponent);
        if(p==null || p.level()!=b.level() || p.distanceToSqr(b)>1024) return "needs a nearby player.";
        invitation=p.getUUID();
        expiry=b.level().getGameTime()+1200;
        p.sendSystemMessage(Component.literal(b.record.name+" challenges you. Use /npc acceptbattle "+b.record.name+" within 60 seconds."));
        return "sent a challenge.";
    }
    public static boolean breedingEgg(ItemStack stack) {
        return !stack.isEmpty() && stack.getItem().getClass().getName().equals("ludichat.cobbreeding.PokemonEgg");
    }

    private String collectEgg(BotPlayer b) throws ReflectiveOperationException {
        var level=b.serverLevel();
        var inv=b.getInventory();
        if(b.containerMenu!=b.inventoryMenu || b.isUsingItem() || b.isPassenger()) return "is busy.";
        for(var p:net.minecraft.core.BlockPos.withinManhattan(b.blockPosition(),5,5,5)) {
            if(!level.isLoaded(p) || !b.canInteractWithBlock(p,0)) continue;
            var state=level.getBlockState(p);
            if(!BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString().equals("cobblemon:pasture")
                || !level.mayInteract(b,p) || !Protection.canUse(b,p)) continue;
            var block=state.getBlock();
            if(!p.equals(block.getClass().getMethod("getBasePosition",state.getClass(),net.minecraft.core.BlockPos.class)
                    .invoke(block,state,p))) continue;
            var entity=level.getBlockEntity(p);
            if(!(entity instanceof net.minecraft.world.Container eggs) || eggs.isEmpty()) continue;
            var owner=get(entity,"OwnerId");
            if(!b.getUUID().equals(owner) && !b.record.owner.equals(owner)) continue;
            int slot=0;
            while(slot<eggs.getContainerSize() && eggs.getItem(slot).isEmpty()) slot++;
            if(slot==eggs.getContainerSize() || !breedingEgg(eggs.getItem(slot))) continue;
            var hit=level.clip(new net.minecraft.world.level.ClipContext(b.getEyePosition(),p.getCenter(),
                net.minecraft.world.level.ClipContext.Block.OUTLINE,net.minecraft.world.level.ClipContext.Fluid.NONE,b));
            if(hit.getType()!=net.minecraft.world.phys.HitResult.Type.BLOCK || !hit.getBlockPos().equals(p)) continue;
            int hand=inv.selected, empty=inv.getFreeSlot();
            Collections.swap(inv.items,hand,empty);
            try {
                b.gameMode.useItemOn(b,level,b.getMainHandItem(),net.minecraft.world.InteractionHand.MAIN_HAND,hit);
            } finally {
                Collections.swap(inv.items,hand,empty);
                inv.setChanged();
            }
            return inv.items.stream().anyMatch(Trainer::breedingEgg) ? "collected a pasture egg." : "couldn't collect the egg.";
        }
        return "needs a visible pasture with an egg within reach, belonging to me or my owner.";
    }

    private String incubate(BotPlayer b,boolean collect) throws ReflectiveOperationException {
        if(!net.neoforged.fml.ModList.get().isLoaded("cobbreeding")) return "needs Cobbreeding.";
        if(b.getInventory().items.stream().anyMatch(Trainer::breedingEgg)) return "already carries an incubating egg.";
        var party=Cobble.team(b);
        int free=0;
        while(free<6 && slot(party,free)!=null) free++;
        if(free==6) return "needs an open party slot before unpacking an egg.";
        if(b.getInventory().getFreeSlot()<0) return "needs a free inventory slot for an egg.";
        if(collect) return collectEgg(b);
        if(Packs.fetch(b,Trainer::breedingEgg,1)!=1) return "needs a Cobbreeding egg in a backpack.";
        return "is carrying an egg until it hatches.";
    }

    public String command(BotPlayer b,String cmd,String options) {
        if(!Cobble.ready()) return "needs Cobblemon.";
        if(options.isBlank()) return "needs an argument.";
        if(cmd.equals("train") && options.equalsIgnoreCase("stop")) {
            finish(b); return "stopped training after this battle.";
        }
        if(b.brain.training.active()) return "is battling.";
        String[] a=options.trim().split(" +");
        String arg=a[0].toLowerCase(Locale.ROOT);
        return Compat.attempt("NPC trainer","couldn't perform that trainer action.",()->{
            switch(cmd) {
                case "starter": return starter(b,arg.replace("cobblemon:",""));
                case "battle": return battle(b,a[0]);
                case "specialize":
                    if(!TYPES.contains(arg)) return "needs a Pokémon type or balanced.";
                    b.record.specialty=arg;
                    return "prefers "+arg+".";
                case "team":
                    if((arg.equals("hatch") || arg.equals("collect")) && a.length==1) return incubate(b,arg.equals("collect"));
                    if(arg.equals("challenges") && a.length==2 && Set.of("on","off").contains(a[1])) {
                        openChallenges=a[1].equals("on");
                        return "player challenges "+a[1];
                    }
                    return manage(b,a);
                case "tournament":
                    var ids=new LinkedHashSet<UUID>();
                    ids.add(b.getUUID());
                    for(String n:a) {
                        var r=BotManager.get().byName(n);
                        if(r==null || r.entity==null || !r.owner.equals(b.record.owner)) return "needs active bots of one owner.";
                        ids.add(r.entity.getUUID());
                    }
                    if(ids.size()<2) return "needs opponents.";
                    bracket.clear(); bracket.addAll(ids); first=second=null;
                    break;
                case "train":
                    if(arg.equals("ev")) {
                        if(a.length!=3 || !a[1].matches("[1-6]") || !STATS.contains(a[2].toUpperCase(Locale.ROOT)))
                            return "Use ev <slot> <hp|attack|special_attack|defence|special_defence|speed>.";
                        var member=slot(Cobble.team(b),Integer.parseInt(a[1])-1);
                        if(member==null) return "Empty party slot.";
                        trainee=(UUID)get(member,"Uuid"); focusEv=a[2].toUpperCase(Locale.ROOT); level=101;
                        break;
                    }
                    if(arg.equals("evolve")) {
                        if(a.length!=3 || !a[1].matches("[1-6]")) return "Use evolve <slot> <species>.";
                        var member=slot(Cobble.team(b),Integer.parseInt(a[1])-1);
                        var to=a[2].replace("cobblemon:","").toLowerCase(Locale.ROOT);
                        if(member==null || branchFor(member,to)==null) return "No such passive evolution.";
                        trainee=(UUID)get(member,"Uuid"); evolution=to; level=100;
                        break;
                    }
                    if(arg.equals("auto") || arg.equals("flyer")) { level=100; break; }
                    if(!arg.matches("[1-9][0-9]?|100")) return "needs a level from 1 to 100.";
                    level=Integer.parseInt(arg);
                    break;
                case "buildteam":
                    if(!TYPES.contains(arg)) return "needs balanced or a type.";
                    b.record.specialty=arg;
                    break;
                case "catch":
                    var id=ResourceLocation.tryParse(arg);
                    if(id==null) return "needs a species or ball ID.";
                    if(BuiltInRegistries.ITEM.containsKey(id)) return Cobble.capture(b,s->s.is(BuiltInRegistries.ITEM.get(id)));
                    if(Class.forName(ROOT+"api.pokemon.PokemonSpecies").getMethod("getByName",String.class).invoke(null,id.getPath())==null)
                        return "doesn't recognize that species.";
                    species=id.getPath();
                    break;
                default: return "unknown action.";
            }
            ball=null;
            boolean flyer=cmd.equals("train") && arg.equals("flyer");
            boolean swap=flyer && a.length>1 && a[1].equalsIgnoreCase("swap");
            if(swap && (a.length!=3 || !a[2].matches("[1-6]"))) return "use flyer swap <slot 1–6>.";
            if(!swap && (flyer || cmd.equals("catch") || cmd.equals("buildteam")) && a.length>1) {
                var selected=ResourceLocation.tryParse(a[1]);
                if(selected==null || !BuiltInRegistries.ITEM.containsKey(selected)) return "invalid ball.";
                ball=selected;
            }
            if(flyer) {
                String failure=recruitStoredFlyer(b,swap?Integer.parseInt(a[2])-1:-1);
                if(failure!=null) return failure;
            }
            if(!cmd.equals("train") || !arg.equals("ev")) focusEv=null;
            if(focusEv==null && (!cmd.equals("train") || !arg.equals("evolve"))) trainee=null;
            autonomous=cmd.equals("train") && arg.equals("auto");
            rotateAt=0; recruit=false; lastNotice="";
            home=b.blockPosition();
            boolean save=cmd.equals("train") || cmd.equals("buildteam") || cmd.equals("catch");
            b.record.trainingPlan=save?cmd+" "+options.trim():"";
            b.record.trainingHome=save?home:null;
            b.record.trainingMember=save?trainee:null;
            // A PC replacement is a one-time authorization, never replay it after a reload.
            if(swap) b.record.trainingPlan="train flyer";
            healer=patrol=null; wanderAt=0; failedApproaches.clear();
            goal=cmd.equals("train") && arg.equals("flyer")?"flyer":cmd;
            b.brain.nav.stop();
            target=null;
            next=0;
            until=b.level().getGameTime()+24000;
            return "started "+cmd+" "+options+".";
        });
    }

    private static Iterable<?> storage(BotPlayer b,Iterable<?> party) throws ReflectiveOperationException {
        return (Iterable<?>)party.getClass().getMethod("getOverflowPC",net.minecraft.core.RegistryAccess.class)
            .invoke(party,b.level().registryAccess());
    }

    private static boolean transfer(Object from,Object to,Object mon) throws ReflectiveOperationException {
        var add=to.getClass().getMethod("add",mon.getClass());
        var restore=from.getClass().getMethod("add",mon.getClass());
        if(!(boolean)from.getClass().getMethod("remove",mon.getClass()).invoke(from,mon)) return false;
        boolean moved=false;
        try { moved=(boolean)add.invoke(to,mon); }
        finally { if(!moved) restore.invoke(from,mon); }
        return moved;
    }

    // Only scan the PC on an explicit flyer request, never on each training tick.
    private static String recruitStoredFlyer(BotPlayer b,int replace) throws ReflectiveOperationException {
        var party=Cobble.team(b);
        boolean full=get(party,"FirstAvailablePosition")==null;
        if(full && replace<0) return null;
        boolean trainingCandidate=false;
        for(var mon:party) {
            if(AirMount.ready(mon)) return null;
            if(flightRank(mon)>0) trainingCandidate=true;
        }
        var pc=storage(b,party);
        Object pick=null;
        int rank=0;
        for(var mon:pc) {
            if(get(mon,"TetheringId")!=null || get(mon,"Entity")!=null || number(mon,"CurrentHealth")<=0) continue;
            if(AirMount.ready(mon)) { pick=mon; break; }
            if(trainingCandidate) continue;
            int potential=flightRank(mon);
            if(potential<3 && potential>rank) { pick=mon; rank=potential; }
        }
        if(pick==null) return null;
        Object outgoing=null;
        if(full) {
            outgoing=slot(party,replace);
            if(outgoing==null || get(outgoing,"Entity")!=null || get(outgoing,"TetheringId")!=null)
                return "Recall the selected teammate before swapping.";
            if(get(pc,"FirstAvailablePosition")==null || !transfer(party,pc,outgoing))
                return "I need space in my PC for the selected teammate.";
        }
        boolean moved=false;
        try { moved=transfer(pc,party,pick); }
        finally {
            if(!moved && outgoing!=null && !transfer(pc,party,outgoing))
                say(b,"Could not restore the selected teammate from my PC.");
        }
        if(!moved) return "Could not withdraw my flyer.";
        say(b,(outgoing==null?"":"Stored "+name(outgoing)+". ")+"Withdrew "+name(pick)+" from my PC for flight training.");
        return null;
    }

    private static String manage(BotPlayer b,String[] a) throws ReflectiveOperationException {
        var party=Cobble.team(b);
        if(a[0].equals("optimize")) return optimizeTeam(b,party);
        if(a[0].equals("style")) {
            if(a.length<2 || !Set.of("cautious","balanced","bold").contains(a[1])) return "needs cautious, balanced or bold.";
            b.record.trainerStyle=a[1];
            return "training style "+a[1];
        }
        if(a[0].equals("favorite")) {
            if(a.length!=2 || !a[1].matches("[a-z0-9_]+")) return "needs a species name or none.";
            b.record.favorite=a[1].equals("none")?"":a[1];
            return "favorite "+a[1];
        }
        if(a[0].equals("pc") || a[0].equals("withdraw") || a[0].equals("deposit")) {
            var pc=storage(b,party);
            if(a[0].equals("pc")) {
                var list=new StringJoiner(", "); int n=0;
                for(var m:pc) { list.add(++n+" "+name(m)); if(n>=30) break; }
                return "PC "+list;
            }
            boolean deposit=a[0].equals("deposit");
            var from=deposit?party:pc;
            var to=deposit?pc:party;
            var mons=new ArrayList<>(); from.forEach(mons::add);
            if(deposit && mons.size()<2 || get(to,"FirstAvailablePosition")==null) return "needs room and one remaining team member.";
            if(a.length<2 || !a[1].matches("[1-9][0-9]{0,3}")) return "needs a slot.";
            int i=Integer.parseInt(a[1])-1;
            var mon=deposit ? (i<6?slot(party,i):null) : (i<mons.size()?mons.get(i):null);
            if(mon==null) return "empty slot.";
            return transfer(from,to,mon)?"transferred "+name(mon):"transfer failed.";
        }
        if(a.length<2 || !a[1].matches("[1-6]")) return "needs party slot 1–6.";
        int i=Integer.parseInt(a[1])-1;
        var mon=slot(party,i);
        if(mon==null) return "empty party slot.";
        switch(a[0]) {
            case "lead": party.getClass().getMethod("swap",int.class,int.class).invoke(party,0,i); return "changed lead.";
            case "ability":
                if(a.length==2) return get(get(mon,"Ability"),"Name").toString();
                if(a.length!=3 || !Set.of("capsule","patch").contains(a[2])) return "Use ability <slot> [patch|capsule].";
                if(get(mon,"Entity")!=null || get(mon,"TetheringId")!=null) return "Recall that Pokémon first.";
                var change=ResourceLocation.parse("cobblemon:ability_"+a[2]);
                for(var stack:b.getInventory().items) {
                    if(stack.isEmpty() || !BuiltInRegistries.ITEM.getKey(stack.getItem()).equals(change)) continue;
                    var changer=get(stack.getItem(),"Changer");
                    if(!(boolean)Class.forName(ROOT+"api.item.ability.AbilityChanger").getMethod("performChange",mon.getClass()).invoke(changer,mon))
                        return "No compatible ability change.";
                    stack.shrink(1);
                    b.getInventory().setChanged();
                    return "Ability changed to "+get(get(mon,"Ability"),"Name");
                }
                return "Missing "+change;
            case "trade": return trade(b,mon,a);
            case "evolve": return a.length==3?itemEvolution(b,mon,a[2]):evolve(mon);
            case "hold":
                if(a.length!=3) return "needs item ID or none.";
                var id=ResourceLocation.tryParse(a[2]);
                for(var s:b.getInventory().items) {
                    boolean clear=a[2].equals("none");
                    if(!clear && (s.isEmpty() || !BuiltInRegistries.ITEM.getKey(s.getItem()).equals(id))) continue;
                    var offer=clear?ItemStack.EMPTY:s;
                    var old=(ItemStack)mon.getClass().getMethod("swapHeldItem",ItemStack.class,boolean.class,boolean.class).invoke(mon,offer,true,true);
                    if(!old.isEmpty()) b.getInventory().placeItemBackInInventory(old);
                    return "held item "+get(mon,"HeldItem$common");
                }
                return "doesn't have that item.";
            case "moves":
                var names=new StringJoiner(", ");
                for(var move:(Iterable<?>)get(mon,"MoveSet")) names.add(get(get(move,"Template"),"Name").toString());
                return names.toString();
            case "learn":
                if(a.length!=4 || !a[2].matches("[1-4]")) return "needs move slot and move name.";
                var old=slot(get(mon,"MoveSet"),Integer.parseInt(a[2])-1);
                if(old!=null) for(var m:(Iterable<?>)get(mon,"RelearnableMoves"))
                    if(get(m,"Name").toString().equalsIgnoreCase(a[3]))
                        return "move exchanged "+mon.getClass().getMethod("exchangeMove",m.getClass(),m.getClass()).invoke(mon,get(old,"Template"),m);
                return "can't relearn that move.";
        }
        return "unknown team action.";
    }
    private static int flightRank(Object mon) throws ReflectiveOperationException {
        int rank=AirMount.potential(mon,0);
        if(rank==0 || rank==3) return rank;
        if(get(mon,"Entity")!=null || get(mon,"TetheringId")!=null) return 0;
        // At the level cap a future evolution is useful only if it can start now.
        if(number(mon,"Level")>=100 && !passiveEvolution(mon,true,false)) return 0;
        return rank;
    }

    private static String evolve(Object mon) throws ReflectiveOperationException {
        return passiveEvolution(mon,false,true)?"evolving.":"no eligible passive evolution.";
    }

    private static boolean passiveEvolution(Object mon,boolean flightOnly,boolean start) throws ReflectiveOperationException {
        return passiveEvolution(mon,flightOnly,start,null);
    }
    private static boolean passiveEvolution(Object mon,boolean flightOnly,boolean start,Object selected) throws ReflectiveOperationException {
        var passive=Class.forName(ROOT+"api.pokemon.evolution.PassiveEvolution");
        var proxy=get(mon,"EvolutionProxy");
        var controller=Class.forName(ROOT+"api.pokemon.evolution.EvolutionProxy").getMethod("server").invoke(proxy);
        var pending=(Set<?>)controller;
        for(var e:(Iterable<?>)get(mon,"Evolutions")) {
            if(selected!=null && !selected.equals(e) || !passive.isInstance(e) || flightOnly && AirMount.branch(e,0)==0) continue;
            if(!pending.contains(e) && !(boolean)passive.getMethod("test",mon.getClass()).invoke(e,mon)) continue;
            if(!start) return true;
            if(!pending.contains(e) && !(boolean)passive.getMethod("evolve",mon.getClass()).invoke(e,mon)) continue;
            if(pending.contains(e)) controller.getClass().getMethod("start",Class.forName(ROOT+"api.pokemon.evolution.Evolution")).invoke(controller,e);
            return true;
        }
        return false;
    }

    private String round(BotPlayer b) throws ReflectiveOperationException {
        var manager=BotManager.get();
        if(first!=null) {
            var a=manager.byId(first); var c=manager.byId(second);
            if(a==null || c==null || a.entity==null || c.entity==null) return "Participant unavailable.";
            var x=a.entity.brain.training; var y=c.entity.brain.training;
            if(x.active() || y.active()) return null;
            if(!x.won && !y.won) return "Tournament ended in a draw.";
            bracket.add(x.won?first:second);
            first=second=null;
        }
        if(bracket.size()==1) {
            var winner=manager.byId(bracket.remove());
            return winner==null?"Winner unavailable.":"Tournament winner is "+winner.name;
        }
        first=bracket.remove(); second=bracket.remove();
        var a=manager.byId(first); var c=manager.byId(second);
        if(a==null || c==null || a.entity==null || c.entity==null) return "Participant unavailable.";
        if(a.entity.brain.training.active() || c.entity.brain.training.active()) return "Participant busy.";
        var result=Training.duel(a.entity,c.entity);
        if(!a.entity.brain.training.active() || !c.entity.brain.training.active()) return result;
        say(b,a.name+" versus "+c.name);
        return null;
    }

    public boolean tick(BotPlayer b) {
        if(goal.isEmpty() && !b.record.trainingPlan.isEmpty() && Cobble.ready()) {
            var saved=b.record.trainingPlan.split(" ",2);
            var anchor=b.record.trainingHome;
            if(b.record.trainingMember!=null && saved.length==2) {
                int pos=Compat.attempt("Resume trainee",-1,()->{
                    var party=Cobble.team(b);
                    for(int i=0;i<6;i++) {
                        var member=slot(party,i);
                        if(member!=null && b.record.trainingMember.equals(get(member,"Uuid"))) return i;
                    }
                    return -1;
                });
                if(pos<0) { finish(b); say(b,"Trainee unavailable."); return false; }
                saved[1]=saved[1].replaceFirst(" [1-6] "," "+(pos+1)+" ");
            }
            String result=saved.length==2?command(b,saved[0],saved[1]):"Invalid trainer task.";
            if(goal.isEmpty()) { finish(b); say(b,result); return false; }
            if(anchor!=null) b.record.trainingHome=home=anchor;
        }
        if(goal.isEmpty()) return false;
        long now=b.level().getGameTime();
        if(now>=next) {
            next=now+b.brain.practice.style("TRAINING").choose(20,15,25);
            String end=now>until && !goal.equals("train") && !goal.equals("flyer") && !autonomous?"Trainer search timed out.":Compat.attempt("Trainer task","Trainer task failed.",()->step(b,now));
            if(end!=null) {
                if(!autonomous) { finish(b); say(b,end); return false; }
                target=null; patrol=healer=null; b.brain.nav.stop();
                if(!lastNotice.equals(end)) { say(b,end); lastNotice=end; }
                next=now+200; rotateAt=0;
            }
        }
        if(target!=null && target.isAlive() && target.level()==b.level() && b.distanceToSqr(target)>25) {
            b.brain.nav.moveTo(Target.feet(target.position(),3),target.getId());
            b.brain.nav.tick();
        } else if(healer!=null) {
            var state=b.brain.nav.moveTo(Target.feet(net.minecraft.world.phys.Vec3.atBottomCenterOf(healer),0.45),healer.asLong());
            if(state==Navigator.State.FAILED || now>=approachUntil) {
                failedApproaches.add(healer);
                healer=null;
                b.brain.nav.stop();
                next=now+1;
            } else if(state==Navigator.State.ARRIVED) next=now+1;
            else b.brain.nav.tick();
        } else if(patrol!=null && target==null && now>=next-20) {
            b.brain.nav.moveTo(Target.feet(net.minecraft.world.phys.Vec3.atBottomCenterOf(patrol),2),patrol.asLong());
            b.brain.nav.tick();
        } else b.brain.nav.stop();
        return true;
    }
    private static boolean medicine(BotPlayer b,Object member) throws ReflectiveOperationException {
        if(member==null || b.isUsingItem() || b.brain.fighting() || b.brain.training.active()
            || b.containerMenu!=b.inventoryMenu || get(member,"TetheringId")!=null) return false;
        int hp=number(member,"CurrentHealth");
        var choices=hp==0 ? List.of("revive","max_revive")
            : List.of("potion","super_potion","hyper_potion","max_potion","full_restore");
        var inv=b.getInventory();
        for(String id:choices) {
            var item=BuiltInRegistries.ITEM.get(ResourceLocation.parse("cobblemon:"+id));
            if(item==net.minecraft.world.item.Items.AIR) continue;
            if(inv.countItem(item)==0 && Packs.fetch(b,s->s.is(item),1)==0) continue;
            for(int i=0;i<inv.items.size();i++) {
                var stack=inv.items.get(i);
                if(!stack.is(item)) continue;
                if(hp==0) revive(b,member,i);
                else {
                    var types=new Class<?>[]{ItemStack.class,member.getClass()};
                    if(!(boolean)item.getClass().getMethod("canUseOnPokemon",types).invoke(item,stack,member)) return false;
                    item.getClass().getMethod("applyToPokemon",ServerPlayer.class,ItemStack.class,member.getClass())
                        .invoke(item,b,stack,member);
                }
                inv.setChanged();
                return number(member,"CurrentHealth")>hp;
            }
        }
        return false;
    }

    // Revives open Cobblemon's party picker. Respond only to the prompt this use created.
    private static void revive(BotPlayer b,Object member,int index) throws ReflectiveOperationException {
        var cls=Class.forName(ROOT+"api.callback.PartySelectCallbacks");
        var picker=cls.getField("INSTANCE").get(null);
        var callbacks=(Map<?,?>)get(picker,"Callbacks");
        if(callbacks.containsKey(b.getUUID())) return;
        var members=new ArrayList<>();
        Cobble.team(b).forEach(members::add);
        int choice=members.indexOf(member);
        if(choice<0) return;
        var inv=b.getInventory();
        int hand=inv.selected;
        Collections.swap(inv.items,hand,index);
        try {
            b.gameMode.useItem(b,b.serverLevel(),b.getMainHandItem(),net.minecraft.world.InteractionHand.MAIN_HAND);
            var prompt=callbacks.get(b.getUUID());
            if(prompt==null) return;
            var uuid=get(prompt,"Uuid");
            var shown=(List<?>)get(prompt,"ShownPokemon");
            if(shown.size()==members.size() && (boolean)get(shown.get(choice),"Enabled"))
                cls.getMethod("handleCallback",ServerPlayer.class,UUID.class,int.class).invoke(picker,b,uuid,choice);
            else cls.getMethod("handleCancelled",ServerPlayer.class,UUID.class).invoke(picker,b,uuid);
        } finally {
            Collections.swap(inv.items,hand,index);
        }
    }

    private String step(BotPlayer b,long now) throws ReflectiveOperationException {
        if(goal.equals("tournament")) return round(b);
        target=null;
        var party=Cobble.team(b);
        if(autonomous && now>=rotateAt) {
            int members=0;
            for(var member:party) {
                members++;
                if(get(member,"Entity")==null && passiveEvolution(member,false,true)) {
                    next=now+120; return null;
                }
            }
            if(members==0) return "Waiting for a starter.";
            recruit=!recruit && members<6;
            goal=recruit?"buildteam":"train";
            if(!recruit) optimizeTeam(b,party);
            rotateAt=now+1200;
            failedApproaches.clear(); healer=patrol=null;
        }
        if(trainee!=null) {
            int index=0;
            while(index<6) {
                var candidate=slot(party,index);
                if(candidate!=null && trainee.equals(get(candidate,"Uuid"))) break;
                index++;
            }
            if(index==6) return "Trainee left the party.";
            var member=slot(party,index);
            if(index>0) party.getClass().getMethod("swap",int.class,int.class).invoke(party,0,index);
            if(focusEv!=null) {
                b.record.trainingPlan="train ev 1 "+focusEv;
                if(desiredEv(member,focusEv).isEmpty()) return "Reached the "+focusEv+" or total EV limit.";
            } else {
                if(name(member).equals(evolution)) return "Evolved into "+evolution+".";
                var branch=branchFor(member,evolution);
                if(branch==null) return "Evolution path changed.";
                b.record.trainingPlan="train evolve 1 "+evolution;
                if(passiveEvolution(member,false,true,branch)) { next=now+120; return null; }
                StringJoiner missing=new StringJoiner(", ");
                boolean trainable=false;
                for(Object req:(Iterable<?>)get(branch,"Requirements")) {
                    if((boolean)req.getClass().getMethod("check",member.getClass()).invoke(req,member)) continue;
                    String key=req.getClass().getSimpleName().replace("Requirement","");
                    if(key.equals("Friendship")) {
                        trainable=true;
                        key+=" "+get(member,"Friendship")+"/"+get(req,"Amount");
                    }
                    if(key.contains("Level")) trainable=true;
                    missing.add(key);
                }
                String notice="Waiting for "+evolution+": "+missing;
                if(!notice.equals(lastNotice)) { say(b,notice); lastNotice=notice; }
                if(!trainable || number(member,"Level")>=100) { patrol=healer=null; next=now+100; return null; }
            }
        }
        var seen=new HashSet<String>(); var coverage=new HashSet<String>();
        int count=0,low=101,lead=-1,physicalCount=0;
        Object patient=null;
        boolean injured=false;
        int prospective=-1, rank=0;
        boolean hasFlyer=false, flyer=goal.equals("flyer"), resting=false, deployed=false;
        for(int i=0;i<6;i++) {
            var mon=slot(party,i);
            if(mon==null || trainee!=null && i!=0) continue;
            count++;
            if(physical(mon)) physicalCount++;
            seen.add(name(mon)); coverage.addAll(types(mon));
            int hp=number(mon,"CurrentHealth"), lv=number(mon,"Level");
            int potential=flyer?flightRank(mon):AirMount.potential(mon,0);
            if(flyer && potential==0) continue;
            if(hp*3<number(mon,"MaxHealth") && (flyer || lv<level)
                && (patient==null || flyer && potential==3)) patient=mon;
            if(potential==3) {
                if(AirMount.ready(mon)) hasFlyer=true;
                if(flyer) {
                    if(get(mon,"Entity")!=null || get(mon,"TetheringId")!=null) deployed=true;
                    else if(hp*3<number(mon,"MaxHealth")) injured=true;
                    else if(!AirMount.rested(mon)) resting=true;
                    continue;
                }
            }
            if(potential>rank && (flyer || lv<level) && hp*3>=number(mon,"MaxHealth")) {
                prospective=i; rank=potential;
            }
            if((flyer || lv<level) && hp*3<number(mon,"MaxHealth")) injured=true;
            else if(lv<low) { lead=i; low=lv; }
        }
        if(autonomous && (injured || count==6)) goal="train";
        if(flyer && hasFlyer) return "I have a flying mount.";
        if(flyer && resting) {
            healer=patrol=null;
            return null;
        }
        if(flyer && deployed && !injured && prospective<0) return "Recall my flying mount before riding.";
        boolean train=goal.equals("train") || flyer && (prospective>=0 || injured);
        if(train) {
            if(count==0) return "I need a Pokémon.";
            if(low>=level && !(flyer && prospective>=0)) {
                if(!injured) return "Team reached level "+level+".";
                String result=Cobble.heal(b);
                if(result.contains("is healing")) { healer=null; next=now+300; return null; }
                if(!result.contains("reach")) {
                    healer=null;
                    return medicine(b,patient)?null:result;
                }
                patrol=null;
                if(healer!=null && b.brain.nav.state()==Navigator.State.ARRIVED) {
                    failedApproaches.add(healer);
                    b.brain.nav.stop();
                    healer=null;
                }
                if(healer==null && failedApproaches.size()<4) {
                    healer=Cobble.healerApproach(b,home,failedApproaches);
                    approachUntil=now+200;
                }
                return healer==null && !medicine(b,patient)?result:null;
            }
            healer=null;
            if(!hasFlyer && prospective>=0) {
                lead=prospective;
                low=number(slot(party,lead),"Level");
            }
            if(lead>0) party.getClass().getMethod("swap",int.class,int.class).invoke(party,0,lead);
            var mon=slot(party,0);
            mon.getClass().getMethod("teachLearnableMoves",boolean.class).invoke(mon,false);
            if(trainee==null && passiveEvolution(mon,flyer,true)) { next=now+120; return null; }
            if(flyer && low>=level) return "My flyer cannot evolve at the level cap.";
        } else if(goal.equals("catch") && seen.contains(species)) return "Species present in party.";
        else if(count>=6) return "Party full.";
        String ev=train?desiredEv(slot(party,0),focusEv):"";
        double best=Double.MAX_VALUE;
        for(var e:b.level().getEntitiesOfClass(LivingEntity.class,b.getBoundingBox().inflate(40),e->b.distanceToSqr(e)<=1600 && Cobble.candidate(b,e))) {
            var wild=Cobble.member(e);
            double score=b.distanceTo(e);
            if(train) {
                int lv=number(wild,"Level");
                int offset=switch(b.record.trainerStyle) {
                    case "cautious" -> -3;
                    case "bold" -> 3;
                    default -> 0;
                };
                if(lv>Math.max(1,low+offset+2)) continue;
                score+=Math.abs(low+offset-lv)*2;
                int points=0;
                if(!ev.isEmpty()) for(var entry:((Map<?,?>)get(get(wild,"Form"),"EvYield")).entrySet())
                    if(((Enum<?>)entry.getKey()).name().equals(ev)) points=(int)entry.getValue();
                if(focusEv!=null && points==0) continue;
                score-=10*points;
            } else if(goal.equals("catch")) {
                if(!name(wild).equals(species)) continue;
            } else {
                if(seen.contains(name(wild))) continue;
                var types=types(wild);
                int potential=hasFlyer?0:AirMount.potential(wild,0);
                if(flyer && potential==0) continue;
                if(!flyer && !b.record.specialty.equals("balanced") && !types.contains(b.record.specialty)) continue;
                score-=300*potential;
                if(name(wild).equals(b.record.favorite)) score-=125;
                // Prefer a missing attacking role when choosing between similarly useful recruits.
                if(count>0 && (physicalCount==0 || physicalCount==count) && physical(wild)!=(physicalCount>0)) score-=20;
                types.removeAll(coverage); score-=types.size()*50;
            }
            if(score<best) { target=e; best=score; }
        }
        if(target==null) {
            if(now>=wanderAt) {
                wanderAt=now+200;
                var p=home.offset(b.getRandom().nextInt(49)-24,0,b.getRandom().nextInt(49)-24);
                if(b.level().isLoaded(p)) patrol=b.level().getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,p);
            }
            return null;
        }
        patrol=null;
        if(b.distanceToSqr(target)>36 || b.isUsingItem() || b.containerMenu!=b.inventoryMenu) return null;
        var chosen=target; target=null;
        String result=train?b.brain.training.start(b,chosen):Cobble.capture(b,ball==null?null:s->s.is(BuiltInRegistries.ITEM.get(ball)),chosen);
        next=now+(train?40:160);
        return result.contains("doesn't have")?result:null;
    }

    private static boolean physical(Object mon) throws ReflectiveOperationException {
        String ability=get(get(mon,"Ability"),"Name").toString();
        return Set.of("hugepower","purepower","guts").contains(ability)
            || number(mon,"Attack")>=number(mon,"SpecialAttack");
    }

    private static String desiredEv(Object mon,String requested) throws ReflectiveOperationException {
        var stats=Class.forName(ROOT+"api.pokemon.stats.Stats");
        var values=get(mon,"Evs");
        var read=values.getClass().getMethod("getOrDefault",Class.forName(ROOT+"api.pokemon.stats.Stat"));
        int total=0;
        for(String key:STATS)
            total+=(int)read.invoke(values,stats.getField(key).get(null));
        if(total>=510) return "";
        for(String key:requested!=null?List.of(requested):List.of(physical(mon)?"ATTACK":"SPECIAL_ATTACK","SPEED","HP"))
            if((int)read.invoke(values,stats.getField(key).get(null))<252) return key;
        return "";
    }

    private static double value(Object move,boolean physical,String ability,Set<String> types) throws ReflectiveOperationException {
        String category=get(get(move,"DamageCategory"),"Name").toString();
        double power=(double)get(move,"Power");
        if(power<=0) return 0;
        if(ability.equals("technician") && power<=60) power*=1.5;
        double accuracy=(double)get(move,"Accuracy");
        if(accuracy>0 && accuracy<=100 && !ability.equals("noguard")) power*=accuracy/100;
        if(category.equalsIgnoreCase("physical")!=physical) power*=0.74;
        if(types.contains(get(get(move,"ElementalType"),"Name").toString().toLowerCase(Locale.ROOT)))
            power*=ability.equals("adaptability")?2:1.5;
        return power;
    }

    private static String optimizeTeam(BotPlayer b,Iterable<?> party) throws ReflectiveOperationException {
        int changes=0,equipped=0;
        for(Object mon:party) {
            if(get(mon,"Entity")!=null || get(mon,"TetheringId")!=null) continue;
            boolean attack=physical(mon);
            String ability=get(get(mon,"Ability"),"Name").toString();
            var types=types(mon);
            mon.getClass().getMethod("teachLearnableMoves",boolean.class).invoke(mon,false);
            var known=new ArrayList<Object>();
            for(Object move:(Iterable<?>)get(mon,"MoveSet")) known.add(get(move,"Template"));
            // Preserve utility moves. Replace damaging moves only for a strictly better set.
            for(int n=0;n<4;n++) {
                double gain=1;
                Object replace=null,learn=null;
                for(Object candidate:(Iterable<?>)get(mon,"RelearnableMoves")) {
                    if(known.contains(candidate)) continue;
                    double score=value(candidate,attack,ability,types);
                    if(score<=0) continue;
                    for(Object old:known) {
                        double before=value(old,attack,ability,types);
                        if(before<=0) continue;
                        double delta=score-before;
                        for(Object other:known) if(other!=old && value(other,attack,ability,types)>0) {
                            if(get(old,"ElementalType")==get(other,"ElementalType")) delta+=15;
                            if(get(candidate,"ElementalType")==get(other,"ElementalType")) delta-=15;
                        }
                        if(delta>gain) { gain=delta; replace=old; learn=candidate; }
                    }
                }
                if(learn==null) break;
                if(!(boolean)mon.getClass().getMethod("exchangeMove",learn.getClass(),learn.getClass()).invoke(mon,replace,learn)) break;
                known.set(known.indexOf(replace),learn); changes++;
            }
            if(!((ItemStack)get(mon,"HeldItem$common")).isEmpty()) continue;
            for(String item:List.of(ability.equals("magicguard")?"life_orb":attack?"muscle_band":"wise_glasses","leftovers","sitrus_berry")) {
                var id=ResourceLocation.parse("cobblemon:"+item);
                if(b.getInventory().items.stream().noneMatch(s->!s.isEmpty() && BuiltInRegistries.ITEM.getKey(s.getItem()).equals(id))) continue;
                int index=0;
                while(index<6 && slot(party,index)!=mon) index++;
                if(index<6 && manage(b,new String[]{"hold",""+(index+1),id.toString()}).startsWith("held")) equipped++;
                break;
            }
        }
        return "Optimized "+changes+" moves and equipped "+equipped+" items.";
    }

    private static String itemEvolution(BotPlayer b,Object mon,String item) throws ReflectiveOperationException {
        var id=ResourceLocation.tryParse(item);
        if(get(mon,"Entity")!=null || get(mon,"TetheringId")!=null) return "Recall that Pokémon first.";
        var variant=Class.forName(ROOT+"pokemon.evolution.variants.ItemInteractionEvolution");
        var context=Class.forName(variant.getName()+"$ItemInteractionContext");
        for(var stack:b.getInventory().items) {
            if(stack.isEmpty() || !BuiltInRegistries.ITEM.getKey(stack.getItem()).equals(id)) continue;
            var use=context.getConstructor(ItemStack.class,net.minecraft.world.level.Level.class).newInstance(stack,b.level());
            for(var evo:(Iterable<?>)get(mon,"Evolutions")) {
                if(!variant.isInstance(evo)) continue;
                int count=stack.getCount();
                if((boolean)variant.getMethod("attemptEvolution",mon.getClass(),context).invoke(evo,mon,use)) {
                    if(stack.getCount()==count) stack.shrink(1);
                    startPending(mon,evo);
                    return "evolving with "+id;
                }
            }
            return "Evolution requirements not met.";
        }
        return "Missing "+item;
    }

    private static void startPending(Object mon,Object evo) throws ReflectiveOperationException {
        var controller=Class.forName(ROOT+"api.pokemon.evolution.EvolutionProxy").getMethod("server").invoke(get(mon,"EvolutionProxy"));
        for(var pending:List.copyOf((Set<?>)controller))
            if(evo==null?pending.getClass().getSimpleName().equals("TradeEvolution"):pending.equals(evo))
                controller.getClass().getMethod("start",Class.forName(ROOT+"api.pokemon.evolution.Evolution")).invoke(controller,pending);
    }

    private static String trade(BotPlayer b,Object mon,String[] args) throws ReflectiveOperationException {
        if(args.length!=4 || !args[3].matches("[1-6]")) return "Use trade <slot> <bot> <slot>.";
        var record=BotManager.get().byName(args[2]);
        if(record==null || !record.owner.equals(b.record.owner) || record.entity==null || record.entity==b
            || b.level()!=record.entity.level() || b.distanceToSqr(record.entity)>64 || record.entity.brain.training.active())
            return "Needs another nearby idle bot you own.";
        var peer=record.entity;
        var other=slot(Cobble.team(peer),Integer.parseInt(args[3])-1);
        if(other==null) return "Empty trade slot.";
        var manager=Class.forName(ROOT+"trade.TradeManager");
        var instance=manager.getField("INSTANCE").get(null);
        for(var bot:List.of(b,peer))
            if(bot.brain.fighting() || bot.isPassenger() || manager.getMethod("getActiveTrade",UUID.class).invoke(instance,bot.getUUID())!=null)
                return "Trainer busy.";
        for(Object offer:List.of(mon,other))
            if(!(boolean)get(offer,"Tradeable") || get(offer,"Entity")!=null || get(offer,"TetheringId")!=null)
                return "Both Pokémon must be recalled and tradeable.";
        var participant=Class.forName(ROOT+"trade.TradeParticipant");
        var player=Class.forName(ROOT+"trade.PlayerTradeParticipant").getConstructor(ServerPlayer.class);
        var active=Class.forName(ROOT+"trade.ActiveTrade");
        var left=player.newInstance(b);
        var right=player.newInstance(peer);
        var transaction=active.getConstructor(participant,participant).newInstance(left,right);
        var offer=active.getMethod("updateOffer",participant,mon.getClass());
        offer.invoke(transaction,left,mon);
        offer.invoke(transaction,right,other);
        var accept=active.getMethod("updateAcceptance",participant,boolean.class);
        accept.invoke(transaction,left,true);
        accept.invoke(transaction,right,true);
        active.getMethod("performTrade",participant).invoke(transaction,left);
        if(!contains(Cobble.team(peer),mon) || !contains(Cobble.team(b),other)) return "Trade did not complete.";
        startPending(mon,null); startPending(other,null);
        return "Traded with "+peer.record.name+".";
    }
    private static boolean contains(Iterable<?> party,Object mon) {
        for(Object member:party) if(member==mon) return true;
        return false;
    }
}
