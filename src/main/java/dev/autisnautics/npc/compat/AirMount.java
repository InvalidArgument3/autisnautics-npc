package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/** Optional Cobblemon boundary. Check real seats and air behaviour, including forms. */
public final class AirMount {
    private static Object get(Object obj,String key) throws ReflectiveOperationException {
        return obj.getClass().getMethod("get"+key).invoke(obj);
    }
    private static boolean air(Object mon) throws ReflectiveOperationException {
        return supports(mon,"AIR");
    }
    private static boolean supports(Object mon,String style) throws ReflectiveOperationException {
        var riding=get(mon,"Riding");
        return riding!=null && !((List<?>)get(riding,"Seats")).isEmpty()
            && ((Map<?,?>)get(riding,"Behaviours")).keySet().stream().anyMatch(k->((Enum<?>)k).name().equals(style));
    }
    static int potential(Object mon,int depth) throws ReflectiveOperationException {
        if(air(mon)) return 3;
        if(depth==2) return 0;
        int best=0;
        for(var evo:(Iterable<?>)get(mon,"Evolutions")) {
            if(!Class.forName("com.cobblemon.mod.common.api.pokemon.evolution.PassiveEvolution").isInstance(evo)) continue;
            best=Math.max(best,branch(evo,depth));
        }
        return best;
    }
    static int branch(Object evo,int depth) throws ReflectiveOperationException {
        String name=(String)get(get(evo,"Result"),"Species");
        if(name==null) return 0;
        Object species=Class.forName("com.cobblemon.mod.common.api.pokemon.PokemonSpecies").getMethod("getByName",String.class)
            .invoke(null,name.substring(name.indexOf(':')+1));
        return species==null?0:Math.max(0,potential(species,depth+1)-1);
    }

    static boolean rested(Object mon) throws ReflectiveOperationException {
        if((float)get(mon,"RideStamina")>=0.25f) return true;
        var mod=Class.forName("com.cobblemon.mod.common.Cobblemon").getField("INSTANCE").get(null);
        return (boolean)get(get(mod,"Config"),"InfiniteRideStamina");
    }

    static boolean ready(Object mon) throws ReflectiveOperationException {
        return ready(mon,"AIR");
    }
    private static boolean ready(Object mon,String style) throws ReflectiveOperationException {
        return supports(mon,style) && 3*(int)get(mon,"CurrentHealth")>=(int)get(mon,"MaxHealth") && get(mon,"Entity")==null
            && get(mon,"TetheringId")==null && rested(mon);
    }
    public static boolean available(BotPlayer bot) {
        return Cobble.ready() && !bot.brain.training.active() && Compat.attempt("Check air mount",false,()->{
            for(Object mon:Cobble.team(bot)) if(ready(mon)) return true;
            return false;
        });
    }

    public static double speed(LivingEntity mount,String mode) {
        return Compat.attempt("Mount speed",0.3,()->{
            Object mon=Cobble.member(mount);
            var style=Class.forName("com.cobblemon.mod.common.api.riding.RidingStyle");
            var stat=Class.forName("com.cobblemon.mod.common.api.riding.stats.RidingStat");
            var speed=(float)mon.getClass().getMethod("getRideStat",style,stat)
                .invoke(mon,style.getField(mode).get(null),stat.getField("SPEED").get(null));
            return Math.clamp(0.24+speed*0.003,0.24,0.52);
        });
    }

    public static LivingEntity launch(BotPlayer bot,String mode) {
        if(!Cobble.ready() || bot.brain.training.active()) return null;
        return Compat.attempt("Air mount",null,()->{
            for(Object mon:Cobble.team(bot)) {
                if(!ready(mon,mode)) continue;
                var send=Arrays.stream(mon.getClass().getMethods()).filter(m->m.getName().equals("sendOut$default")).findFirst().orElseThrow();
                var e=(LivingEntity)send.invoke(null,mon,bot.serverLevel(),bot.position(),null,null,12,null);
                if(e!=null) return e;
            }
            return null;
        });
    }
    public static boolean ride(BotPlayer bot,LivingEntity e) {
        return Compat.attempt("Ride Pokémon",false,()->(boolean)e.getClass()
            .getMethod("tryRidingPokemon",ServerPlayer.class).invoke(e,bot) && bot.getVehicle()==e);
    }
    public static void recall(LivingEntity e) {
        Compat.attempt("Mount recall",false,()->{
            Object mon=Cobble.member(e);
            if(get(mon,"Entity")==e && !e.isVehicle()) mon.getClass().getMethod("recall").invoke(mon);
            return true;
        });
    }
}
