package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.ai.InventoryHelper;
import dev.autisnautics.npc.ai.Look;
import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Method;
import java.util.Comparator;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/** One normal ball use per command. Cobblemon resolves the projectile, capture odds and ownership. */
public final class Cobble {
    private static Class<?> entity, ball;
    private static Method pokemon, wild, battle, clone, uncatchable, storage, party;
    private static Object mod;

    private Cobble() {}

    static void init() throws ReflectiveOperationException {
        String root = "com.cobblemon.mod.common.";
        var type = Class.forName(root + "entity.pokemon.PokemonEntity");
        ball = Class.forName(root + "item.PokeBallItem");
        pokemon = type.getMethod("getPokemon");
        wild = pokemon.getReturnType().getMethod("isWild");
        battle = type.getMethod("getBattleId");
        clone = type.getMethod("isBattleClone");
        uncatchable = type.getMethod("isUncatchable");
        Class<?> entry = Class.forName(root + "Cobblemon");
        mod = entry.getField("INSTANCE").get(null);
        storage = entry.getMethod("getStorage");
        party = storage.getReturnType().getMethod("getParty", ServerPlayer.class);
        entity = type;
    }

    public static Iterable<?> team(BotPlayer bot) throws ReflectiveOperationException {
        return (Iterable<?>)party.invoke(storage.invoke(mod), bot);
    }

    public static String roster(BotPlayer bot) {
        if (entity == null) return "can't use Cobblemon here.";
        return Compat.attempt("Cobblemon party", "couldn't read my party.", () -> {
            var names = new java.util.StringJoiner(", ");
            var type = pokemon.getReturnType();
            var display = type.getMethod("getDisplayName", boolean.class);
            var level = type.getMethod("getLevel");
            var health = type.getMethod("getCurrentHealth");
            var max = type.getMethod("getMaxHealth");
            for (var member : team(bot)) {
                var name = (net.minecraft.network.chat.Component)display.invoke(member, false);
                names.add(name.getString() + " Lv. " + level.invoke(member) + " (" + health.invoke(member)
                    + "/" + max.invoke(member) + " HP)");
            }
            return names.length() == 0 ? "has an empty party." : "has " + names + ".";
        });
    }

    /** Find a standing position with a clear interaction ray to a permitted machine. */
    static BlockPos healerApproach(BotPlayer bot,BlockPos origin,java.util.Set<BlockPos> rejected) {
        var level=bot.serverLevel();
        var machine=BuiltInRegistries.BLOCK.get(ResourceLocation.parse("cobblemon:healing_machine"));
        if(machine==net.minecraft.world.level.block.Blocks.AIR) return null;
        BlockPos best=null;
        double distance=Double.POSITIVE_INFINITY;
        for(var pos:BlockPos.withinManhattan(origin,16,5,16)) {
            if(!level.isLoaded(pos) || !level.getBlockState(pos).is(machine)
                || !level.mayInteract(bot,pos) || !Protection.canUse(bot,pos)) continue;
            for(var p:BlockPos.withinManhattan(pos,3,2,3)) {
                if(rejected.contains(p) || !level.isLoaded(p) || !level.getWorldBorder().isWithinBounds(p)) continue;
                var feet=net.minecraft.world.phys.Vec3.atBottomCenterOf(p);
                var eye=feet.add(0,bot.getEyeHeight(),0);
                double d=bot.distanceToSqr(feet);
                if(d>=distance || eye.distanceTo(pos.getCenter())>bot.blockInteractionRange()-0.5) continue;
                var ground=level.getBlockState(p.below());
                if(!ground.isFaceSturdy(level,p.below(),net.minecraft.core.Direction.UP)
                    || dev.autisnautics.npc.ai.Snapshots.isDanger(ground)
                    || !level.getFluidState(p).isEmpty() || !level.noCollision(bot,bot.getBoundingBox().move(feet.subtract(bot.position())))) continue;
                var hit=level.clip(new ClipContext(eye,pos.getCenter(),ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,bot));
                if(hit.getType()!=HitResult.Type.BLOCK || !pos.equals(hit.getBlockPos())) continue;
                best=p.immutable();
                distance=d;
            }
        }
        return best;
    }

    /** Click a reachable healer. The machine enforces charge, battle and party rules. */
    public static String heal(BotPlayer bot) {
        if (entity == null) return "can't use Cobblemon here.";
        if (bot.brain.training.active() || bot.brain.fighting() || bot.isUsingItem() || bot.containerMenu != bot.inventoryMenu) return "is busy.";
        var level = bot.serverLevel();
        var block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("cobblemon:healing_machine"));
        if (block == net.minecraft.world.level.block.Blocks.AIR) return "can't find a healing machine.";
        var eye = bot.getEyePosition();
        int radius = (int)Math.ceil(bot.blockInteractionRange());
        var inv = bot.getInventory();
        for (var pos : BlockPos.withinManhattan(bot.blockPosition(), radius, radius, radius)) {
            if (!level.isLoaded(pos) || !level.getBlockState(pos).is(block)
                    || !bot.canInteractWithBlock(pos, 0) || !level.mayInteract(bot, pos) || !Protection.canUse(bot, pos)) continue;
            var hit = level.clip(new ClipContext(eye, pos.getCenter(), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, bot));
            if (hit.getType() != HitResult.Type.BLOCK || !pos.equals(hit.getBlockPos())) continue;
            var machine = level.getBlockEntity(pos);
            if (machine == null) continue;
            int previous = inv.selected;
            int free = bot.getMainHandItem().isEmpty() ? previous : inv.getFreeSlot();
            if (free < 0) return "needs a free slot to use the healer.";
            java.util.Collections.swap(inv.items, previous, free);
            try {
                var point = hit.getLocation();
                Look.at(bot, point.x, point.y, point.z);
                bot.gameMode.useItemOn(bot, level, bot.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
                boolean active = Compat.attempt("Cobblemon healer", false, () ->
                    bot.getUUID().equals(machine.getClass().getMethod("getCurrentUser").invoke(machine)));
                return active ? "is healing the party." : "couldn't start healing. Check party health and machine charge.";
            } finally {
                java.util.Collections.swap(inv.items, previous, free);
                inv.setChanged();
            }
        }
        return "can't reach a visible healing machine.";
    }

    public static boolean ready() { return entity != null; }
    static Object member(LivingEntity e) throws ReflectiveOperationException { return pokemon.invoke(e); }
    static boolean eligible(BotPlayer bot, LivingEntity e) {
        return bot.distanceToSqr(e) <= 36 && candidate(bot,e);
    }
    static boolean candidate(BotPlayer bot, LivingEntity e) {
        return entity.isInstance(e) && e.isAlive()
            && bot.hasLineOfSight(e) && bot.level().mayInteract(bot, e.blockPosition())
            && Protection.canUse(bot, e.blockPosition()) && Protection.canAttack(bot, e)
            && Compat.attempt("Cobblemon", false, () -> battle.invoke(e) == null
                && !(boolean)clone.invoke(e) && !(boolean)uncatchable.invoke(e)
                && (boolean)wild.invoke(pokemon.invoke(e)));
    }

    static LivingEntity nearby(BotPlayer bot) {
        if (entity == null) return null;
        return bot.level().getEntitiesOfClass(LivingEntity.class, bot.getBoundingBox().inflate(6),
            e -> eligible(bot, e)).stream().min(Comparator.comparingDouble(bot::distanceToSqr)).orElse(null);
    }

    public static String capture(BotPlayer bot, Predicate<ItemStack> selection) {
        if (entity == null) return "can't use Cobblemon here.";
        if (bot.brain.training.active() || bot.brain.fighting() || bot.isUsingItem() || bot.containerMenu != bot.inventoryMenu) return "is busy.";
        return capture(bot, selection, nearby(bot));
    }

    static String capture(BotPlayer bot, Predicate<ItemStack> selection, LivingEntity target) {
        if (target == null) return "can't see a catchable wild Pokémon within six blocks.";
        var point = target.getBoundingBox().getCenter();
        if (!bot.brain.combat.clearShot(target, bot.getEyePosition(), point)) return "can't get a clear throw.";
        var inv = bot.getInventory();
        Predicate<ItemStack> matches = s -> !s.isEmpty() && ball.isInstance(s.getItem())
                && (selection == null ? BuiltInRegistries.ITEM.getKey(s.getItem()).toString().equals("cobblemon:poke_ball")
                        : selection.test(s));
        if (inv.items.stream().noneMatch(matches)) {
            var packed = Packs.contents(bot).stream().filter(matches).findFirst().orElse(ItemStack.EMPTY);
            if (packed.isEmpty()) return "doesn't have that ball.";
            if (bot.getCooldowns().isOnCooldown(packed.getItem())) return "is waiting for the ball cooldown.";
            if (Packs.retrieve(bot, packed, 1) != 1) return "couldn't unpack that ball.";
        }
        for (int i = 0; i < inv.items.size(); i++) {
            var s = inv.getItem(i);
            if (!matches.test(s)) continue;
            if (bot.getCooldowns().isOnCooldown(s.getItem())) return "is waiting for the ball cooldown.";
            InventoryHelper.select(bot, i);
            Look.at(bot, point.x, point.y, point.z);
            var result = bot.gameMode.useItem(bot, bot.serverLevel(), bot.getMainHandItem(), InteractionHand.MAIN_HAND);
            return result.consumesAction() ? "threw a ball at " + target.getName().getString() + "." : "couldn't throw the ball.";
        }
        return "doesn't have that ball.";
    }
}
