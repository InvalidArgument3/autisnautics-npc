package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Method;
import java.util.Comparator;
import java.util.function.Supplier;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.Level;

public final class EnigmaticScrolls {
    private static Method has,get,trigger,scan;
    private static Class<?> marker;
    private static Supplier<?> range;
    private static Supplier<DataComponentType<Boolean>> active,mode;
    private static Supplier<DataComponentType<Long>> stored;

    @SuppressWarnings("unchecked")
    static void init() throws ReflectiveOperationException {
        String root = "auviotre.enigmatic.legacy.";
        var api = Class.forName(root+"handlers.EnigmaticHandler");
        has = api.getMethod("hasCurio",LivingEntity.class,ItemLike.class);
        get = api.getMethod("getCurio",LivingEntity.class,ItemLike.class);
        var components = Class.forName(root+"registries.EnigmaticComponents");
        active = (Supplier<DataComponentType<Boolean>>)components.getField("XP_SCROLL_ACTIVE").get(null);
        mode = (Supplier<DataComponentType<Boolean>>)components.getField("XP_SCROLL_MODE").get(null);
        stored = (Supplier<DataComponentType<Long>>)components.getField("XP_SCROLL_STORED").get(null);
        marker = Class.forName(root+"contents.entity.misc.ExplorerMarker");
        var explorer = Class.forName(root+"contents.item.scrolls.ExplorerScroll");
        range = (Supplier<?>)explorer.getField("distance").get(null);
        scan = explorer.getMethod("trigger",Level.class,ServerPlayer.class);
        trigger = Class.forName(root+"contents.item.scrolls.XpScroll")
            .getMethod("trigger",Level.class,ItemStack.class,Player.class,InteractionHand.class,boolean.class);
    }

    private static ItemStack worn(BotPlayer bot,String name) throws ReflectiveOperationException {
        var item = BuiltInRegistries.ITEM.get(ResourceLocation.parse("enigmaticlegacyplus:"+name));
        return (boolean)has.invoke(null,bot,item) ? (ItemStack)get.invoke(null,bot,item) : ItemStack.EMPTY;
    }

    public static String use(BotPlayer bot,String action) {
        return use(bot,action,"any");
    }

    public static String use(BotPlayer bot,String action,String variant) {
        String error = "Scroll ability unavailable.";
        if (trigger==null) return error;
        return Compat.attempt("Enigmatic scrolls",error,() -> {
            if (action.equals("explore")) return explore(bot);
            var normal = worn(bot,"xp_scroll");
            var cursed = worn(bot,"cursed_xp_scroll");
            if (variant.equals("any") && !normal.isEmpty() && !cursed.isEmpty()) {
                if (action.equals("status") || action.equals("off"))
                    return apply(bot,normal,action)+" Cursed "+apply(bot,cursed,action);
                return "Choose normal or cursed after the scroll command.";
            }
            boolean useCursed = variant.equals("cursed") || variant.equals("any") && normal.isEmpty();
            var selected = useCursed ? cursed : normal;
            if (selected.isEmpty()) return "I need the selected XP scroll equipped and usable.";
            var other = useCursed ? normal : cursed;
            if (!other.isEmpty() && (action.equals("store") || action.equals("release")))
                apply(bot,other,"off");
            return (useCursed ? "Cursed " : "")+apply(bot,selected,action);
        });
    }

    private static String apply(BotPlayer bot,ItemStack scroll,String action) throws ReflectiveOperationException {
        if (!action.equals("status")) {
            var pose = bot.getPose();
            boolean enable = !action.equals("off");
            try {
                // Normal activation changes direction. Sneaking toggles continuous transfer.
                if (enable && scroll.getOrDefault(mode.get(),false)!=action.equals("store")) {
                    bot.setPose(Pose.STANDING);
                    trigger.invoke(null,bot.level(),scroll,bot,InteractionHand.MAIN_HAND,false);
                }
                if (enable!=scroll.getOrDefault(active.get(),false)) {
                    bot.setPose(Pose.CROUCHING);
                    trigger.invoke(null,bot.level(),scroll,bot,InteractionHand.MAIN_HAND,false);
                }
            } finally { bot.setPose(pose); }
        }
        String state = !scroll.getOrDefault(active.get(),false) ? "off" : scroll.getOrDefault(mode.get(),false) ? "storing" : "releasing";
        return "XP scroll "+state+", "+scroll.getOrDefault(stored.get(),0L)+" XP stored.";
    }

    private static String explore(BotPlayer bot) throws ReflectiveOperationException {
        var scroll = worn(bot,"explorer_scroll");
        if (scroll.isEmpty()) return "I need an equipped Explorer Scroll.";
        if (bot.getCooldowns().isOnCooldown(scroll.getItem())) return "Explorer Scroll is cooling down.";
        int radius = (int)range.get();
        var pos = bot.blockPosition();
        var level = bot.serverLevel();
        for (int x=(pos.getX()-radius)>>4;x<=(pos.getX()+radius)>>4;x++)
            for (int z=(pos.getZ()-radius)>>4;z<=(pos.getZ()+radius)>>4;z++)
                if (!level.hasChunk(x,z) || !Protection.fullAccess(bot,x,z)) return "I need access to the entire search area.";
        scan.invoke(null,level,bot);
        var marks = level.getEntitiesOfClass(Entity.class,bot.getBoundingBox().inflate(radius+1),
            e -> marker.isInstance(e) && e instanceof OwnableEntity owned && bot.getUUID().equals(owned.getOwnerUUID())
                && Protection.canUse(bot,e.blockPosition()));
        return marks.stream().min(Comparator.comparingDouble(e -> bot.distanceToSqr(e)))
            .map(e -> "Marked "+marks.size()+" loot containers. Nearest at "+e.blockPosition().toShortString()+".")
            .orElse("No marked loot containers nearby.");
    }
}
