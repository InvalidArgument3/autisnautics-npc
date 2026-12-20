package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.NpcTags;
import dev.autisnautics.npc.craft.FieldCrop;
import dev.autisnautics.npc.craft.Orchard;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Packs;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.compat.Ships;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.*;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.HoeItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.Comparator;
import java.util.Iterator;

/** Server-side renewable ingredient steps. Inventory changes only through normal player actions. */
final class FarmWork {
    // Cutting rice with a knife yields loose grain instead of the requested panicle.
    private static final net.minecraft.tags.TagKey<Item> KNIVES = net.minecraft.tags.TagKey.create(
        net.minecraft.core.registries.Registries.ITEM, net.minecraft.resources.ResourceLocation.parse("farmersdelight:tools/knives"));
    private final BotPlayer bot;
    private final Navigator nav;
    private final Miner miner;
    private final BotBrain brain;
    private int planted;
    private int ticks, scanAfter, nextUse, collectedAt;
    private BlockPos plot, replant, ripe, growing, soil, till, grass;
    private BlockPos recoveringHemp;
    private Iterator<BlockPos> scan;
    private Entity target;
    private Animal first, second;
    private FeedPlan feed;
    private boolean fedBoth;

    FarmWork(BotPlayer bot, Navigator nav, Miner miner, BotBrain brain) {
        this.bot = bot;
        this.nav = nav;
        this.miner = miner;
        this.brain = brain;
    }

    void reset() {
        honey=null;
        absent = false;
        planted = 0;
        ticks = scanAfter = nextUse = collectedAt = 0;
        recoveringHemp = plot = replant = ripe = growing = soil = till = grass = null;
        scan = null;
        target = first = second = null;
        fedBoth = false;
        feed = null;
    }

    private HoneyHarvest honey;
    private boolean absent;
    boolean absent() { return absent; }
    private String missing(String msg) { absent = true; return msg; }
    boolean active() { return ticks > 0; }
    boolean pending() { return replant != null || recoveringHemp != null; }

    private boolean select(Item item) {
        if (!bot.getInventory().contains(item.getDefaultInstance())) Packs.fetch(bot, s -> s.is(item), 1);
        for (int i = 0; i < bot.getInventory().items.size(); i++) {
            if (bot.getInventory().getItem(i).is(item)) {
                InventoryHelper.select(bot, i);
                return true;
            }
        }
        return false;
    }

    private boolean walk(Vec3 point, long key, double range) {
        if (nav.moveTo(Target.feet(point, range), key) == Navigator.State.FAILED) return false;
        nav.tick();
        return true;
    }

    private boolean approach(Entity e) {
        // A corner drop can be sqrt(0.5) blocks from every reachable cell center.
        // The pickup box and protection checks still decide whether to collect it.
        return walk(Ships.nativePos(e), e.getId() ^ e.blockPosition().asLong(), e instanceof ItemEntity ? 0.8 : 1.8);
    }

    private boolean canUse(Entity e) {
        return bot.canInteractWithEntity(e, 0) && bot.hasLineOfSight(e) && Protection.canUse(bot, Ships.nativeBlock(e));
    }

    private boolean interact(Animal animal, Item item) {
        nav.stop();
        if (!canUse(animal) || !select(item)) return false;
        Look.at(bot, animal.getX(), animal.getEyeY(), animal.getZ());
        boolean used = bot.interactOn(animal, InteractionHand.MAIN_HAND).consumesAction();
        if (used) bot.swing(InteractionHand.MAIN_HAND, true);
        return used;
    }

    private AABB area(Order o) {
        Vec3 center = Ships.toWorld(bot.level(), Vec3.atCenterOf(o.workCenter()));
        int radius = Math.min(24, o.radius);
        return new AABB(center, center).inflate(radius, 8, radius);
    }

    private String request(Order o, Item item, int count) {
        String id = BuiltInRegistries.ITEM.getKey(item).toString();
        if (++o.toolAttempts > 3 || id.equals(o.blocks)) return "I need " + count + " more " + id + " for this job.";
        for (Order parent = o.resume; parent != null; parent = parent.resume)
            if (id.equals(parent.blocks)) return "I cannot obtain " + id + " here.";
        brain.accept(Order.craft(id, count, o.pos, o.radius, o));
        return null;
    }

    String tick(Order o, Item want, int remaining) {
        ticks++;
        if (ticks < nextUse) return null;
        if (recoveringHemp != null && (remaining <= 0 || target == null)) {
            var p = recoveringHemp;
            var level = bot.serverLevel();
            recoveringHemp = null;
            if (level.isLoaded(p) && bot.canInteractWithBlock(p,0)) {
                var state = level.getBlockState(p);
                if (FieldCrop.HEMP.matches(state) && state.getBlock() instanceof CropBlock hemp
                        && !hemp.isMaxAge(state) && !state.is(NpcTags.NEVER_BREAK)
                        && Protection.canBreak(bot,p) && Protection.canUse(bot,p) && select(Items.BONE_MEAL)) {
                    nav.stop();
                    Clicks.use(bot,p,Direction.UP);
                    var after = level.getBlockState(p);
                    if (after.is(hemp) && hemp.getAge(after)>hemp.getAge(state) && !hemp.isMaxAge(after))
                        recoveringHemp = p;
                    nextUse = ticks + 5;
                    return null;
                }
            }
            if (remaining <= 0) return null;
        }
        if (target != null && (!target.isAlive() || target.level() != bot.level() || !area(o).intersects(target.getBoundingBox()))) target = null;
        if (target instanceof Chicken && ticks >= scanAfter) target = null;
        if (target == null && ticks >= scanAfter) {
            scanAfter = ticks + 20;
            Item planting = seed(want);
            target = bot.level().getEntitiesOfClass(ItemEntity.class, area(o),
                e -> e.isAlive() && (e.getItem().is(want) || planting != want && e.getItem().is(planting) && bot.getInventory().countItem(planting) == 0) && Protection.canUse(bot, Ships.nativeBlock(e)))
                .stream().min(Comparator.comparingDouble(bot::distanceToSqr)).orElse(null);
        }
        if (target instanceof ItemEntity drop) {
            if (!Protection.canUse(bot, Ships.nativeBlock(drop))) return "I cannot collect that drop here.";
            if (bot.getBoundingBox().inflate(0.8, 0.45, 0.8).intersects(drop.getBoundingBox())) {
                nav.stop();
                drop.playerTouch(bot);
                if (!drop.isAlive()) target = null;
                else if (InventoryHelper.isFull(bot) && !Packs.stowExtra(bot)) return "My inventory is full.";
            } else if (!approach(drop)) {
                return "I cannot reach the dropped ingredient.";
            } else if (nav.state() == Navigator.State.ARRIVED) {
                // A drop can drift within its original cell while the bot walks to it.
                // Recheck the actual pickup box instead of waiting on the old endpoint.
                Vec3 delta = drop.position().subtract(bot.position());
                double distance = delta.horizontalDistance();
                if (distance > 0.1 && distance <= 2 && bot.hasLineOfSight(drop)
                        && brain.combat.safeStep(delta.x / distance, delta.z / distance)) {
                    Look.face(bot, drop.getX(), drop.getZ());
                    bot.zza = 0.5f;
                }
                nav.invalidate();
            }
            return null;
        }
        if(want==Items.HONEY_BOTTLE) {
            if(!select(Items.GLASS_BOTTLE)) return request(o,Items.GLASS_BOTTLE,remaining);
            if(honey==null) honey=new HoneyHarvest(o.workCenter(),o.radius);
            var outcome=honey.tick(bot,nav);
            if(outcome!=HoneyHarvest.Result.WAIT) honey=null;
            return outcome==HoneyHarvest.Result.FAILED ? "I need a reachable full hive with campfire smoke and a plain glass bottle." : null;
        }
        if (want == Items.MILK_BUCKET || want == Items.EGG) {
            if (target == null) {
                target = bot.level().getEntitiesOfClass(Animal.class, area(o), a -> a.isAlive() && !a.isBaby()
                    && (want == Items.EGG ? a instanceof Chicken : a instanceof Cow)
                    && Protection.canUse(bot, Ships.nativeBlock(a))).stream().min(Comparator.comparingDouble(bot::distanceToSqr)).orElse(null);
                if (target == null) return missing(want == Items.EGG ? "I need an egg or an adult chicken nearby." : "I need an adult cow nearby.");
            }
            if (want == Items.EGG && ticks == 1) {
                // Stay close so the hen's chunk keeps ticking, and check periodically for a laid egg.
                brain.say(Component.literal("Waiting for a chicken to lay an egg."));
            }
            if (want == Items.MILK_BUCKET) {
                Packs.fetch(bot, s -> s.is(Items.BUCKET), remaining);
                int need = remaining - bot.getInventory().countItem(Items.BUCKET);
                if (need > 0) return request(o, Items.BUCKET, need);
            }
            if (!canUse(target)) {
                if (!approach(target)) return "I cannot reach the animal.";
            } else {
                nav.stop();
                if (want == Items.MILK_BUCKET) {
                    if (!interact((Animal)target, Items.BUCKET)) return "I could not milk that cow.";
                    nextUse = ticks + 6;
                }
            }
            return null;
        }
        Orchard orchard = Orchard.of(want);
        return orchard == null ? crop(o, want, remaining) : pickFruit(o, orchard);
    }

    private String pickFruit(Order o, Orchard orchard) {
        var level = bot.serverLevel();
        if (plot == null) {
            if (scan == null) {
                int radius = Math.min(16, o.radius);
                scan = BlockPos.betweenClosed(o.workCenter().offset(-radius,-4,-radius),
                    o.workCenter().offset(radius,7,radius)).iterator();
                ripe = growing = null;
            }
            Block block = orchard.block();
            for (int n = 0; n < 512 && scan.hasNext(); n++) {
                BlockPos p = scan.next();
                if (!level.isLoaded(p)) continue;
                var state = level.getBlockState(p);
                if (!state.is(block) || !orchard.matches(state) || Protection.protectedTerrain(bot,p) || !Protection.canUse(bot,p)) continue;
                if (orchard.ripe(state)) {
                    if (nearer(p,ripe)) ripe = p.immutable();
                } else if (nearer(p,growing)) growing = p.immutable();
            }
            if (scan.hasNext()) return null;
            scan = null;
            plot = ripe != null ? ripe : growing;
            // Leaves can drop their fruit on contact during a scan. Allow the item
            // search to see that drop before leaving the orchard.
            if (plot == null && !level.getEntitiesOfClass(ItemEntity.class, area(o),
                    e -> e.isAlive() && Orchard.of(e.getItem().getItem()) == orchard
                        && Protection.canUse(bot, Ships.nativeBlock(e))).isEmpty()) {
                scanAfter = ticks;
                return null;
            }
            if (plot == null) return missing("I need a nearby " + block.getName().getString() + ".");
        }
        if (!level.isLoaded(plot) || Protection.protectedTerrain(bot,plot) || !Protection.canUse(bot,plot) || !orchard.matches(level.getBlockState(plot))) {
            plot = null;
            return null;
        }
        if (!bot.canInteractWithBlock(plot,0)) {
            if (nav.shortcut(plot)) return null;
            var state = nav.moveTo(Target.near(Vec3.atCenterOf(plot),3.5),plot.asLong());
            if (state == Navigator.State.FAILED || state == Navigator.State.ARRIVED) return "I cannot reach the fruit.";
            nav.tick();
            return null;
        }
        nav.stop();
        var state = level.getBlockState(plot);
        if (orchard.ripe(state)) {
            if (!Clicks.use(bot,plot,Direction.UP)) return "I could not pick the fruit.";
            scanAfter = ticks + 1;
            nextUse = ticks + 12;
        } else if (state.getBlock() instanceof BonemealableBlock plant
                && plant.isValidBonemealTarget(level,plot,state) && select(Items.BONE_MEAL)) {
            Clicks.use(bot,plot,Direction.UP);
            scanAfter = ticks + 1;
            nextUse = ticks + 5;
        } else nextUse = ticks + 40;
        plot = null;
        return null;
    }

    static boolean cropMatches(Item item, BlockState state) {
        Orchard orchard = Orchard.of(item);
        if (orchard != null) return orchard.matches(state);
        FieldCrop crop = FieldCrop.of(item);
        return crop == null ? state.is(cropBlock(item)) : crop.matches(state);
    }

    private static Block cropBlock(Item item) {
        FieldCrop crop = FieldCrop.of(item);
        if (crop != null) return crop.block();
        if (item == Items.WHEAT || item == Items.WHEAT_SEEDS) return Blocks.WHEAT;
        if (item == Items.CARROT) return Blocks.CARROTS;
        if (item == Items.POTATO) return Blocks.POTATOES;
        if (item == Items.BEETROOT) return Blocks.BEETROOTS;
        return Blocks.SUGAR_CANE;
    }

    private static Item seed(Item item) {
        FieldCrop crop = FieldCrop.of(item);
        if (crop != null) return crop.seed();
        return item == Items.WHEAT ? Items.WHEAT_SEEDS : item == Items.BEETROOT ? Items.BEETROOT_SEEDS : item;
    }

    private boolean nearer(BlockPos p, BlockPos best) {
        return best == null || p.distSqr(Ships.nativeBlock(bot)) < best.distSqr(Ships.nativeBlock(bot));
    }

    private static final net.minecraft.tags.TagKey<Block> PINEAPPLE_SOIL = net.minecraft.tags.TagKey.create(
        net.minecraft.core.registries.Registries.BLOCK, net.minecraft.resources.ResourceLocation.parse("fruitsdelight:pineapple_grows_on"));

    private static boolean suitableSoil(FieldCrop field, BlockState soil) {
        if (field!=null && field.soilTag()!=null) return soil.is(field.soilTag());
        return field == FieldCrop.PINEAPPLE ? soil.is(PINEAPPLE_SOIL) : soil.is(Blocks.FARMLAND);
    }

    private boolean mature(BlockPos p, BlockState state) {
        if (FieldCrop.HEMP.matches(state)) return state.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.DOUBLE_BLOCK_HALF)
                == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER;
        if (FieldCrop.PINEAPPLE.matches(state)) return dev.autisnautics.npc.craft.CraftPlanning.matches(state,"[age=4]");
        return state.getBlock() instanceof CropBlock crop ? crop.isMaxAge(state)
            : state.is(Blocks.SUGAR_CANE) && bot.level().getBlockState(p.below()).is(Blocks.SUGAR_CANE);
    }

    private boolean tillable(BlockPos p, BlockState s) {
        if (!(s.is(Blocks.DIRT) || s.is(Blocks.GRASS_BLOCK)) || !bot.level().isEmptyBlock(p.above())) return false;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos water = p.relative(d);
            if (bot.level().isLoaded(water) && bot.level().getBlockState(water).is(Blocks.WATER))
                return Protection.canUse(bot,p) && Protection.canBreak(bot,p) && Protection.canPlace(bot,p.above());
        }
        return false;
    }

    private String till(Order o) {
        if(Protection.protectedTerrain(bot,plot.below())) return "This soil is protected.";
        for (int i = 0; i < bot.getInventory().items.size(); i++) {
            if (bot.getInventory().getItem(i).getItem() instanceof HoeItem) {
                InventoryHelper.select(bot,i);
                return Clicks.use(bot,plot.below(),Direction.UP) ? null : "I cannot till that soil.";
            }
        }
        return request(o, Items.WOODEN_HOE, 1);
    }

    private String crop(Order o, Item item, int remaining) {
        var level = bot.serverLevel();
        Block block = cropBlock(item);
        FieldCrop field = FieldCrop.of(item);
        boolean rice = field == FieldCrop.RICE;
        if (replant != null) {
            if (!level.isLoaded(replant)) return "The field is no longer loaded.";
            if (!level.isEmptyBlock(replant) || !suitableSoil(field, level.getBlockState(replant.below()))) {
                replant = null;
                return null;
            }
            if (!select(seed(item))) {
                if (ticks - collectedAt < 40) return null;
                replant = null;
                brain.say(Component.literal("No seeds left for replanting."));
                return null;
            }
            plot = replant;
        }
        if (plot == null) {
            if (ticks < collectedAt + 16 && collectedAt > 0) return null;
            if (scan == null) {
                int r = Math.min(16, o.radius);
                planted = 0;
                scan = BlockPos.betweenClosed(o.workCenter().offset(-r,-4,-r), o.workCenter().offset(r,4,r)).iterator();
                ripe = growing = soil = till = grass = null;
            }
            for (int n = 0; n < 512 && scan.hasNext(); n++) {
                BlockPos p = scan.next();
                if (!level.isLoaded(p)) continue;
                BlockState s = level.getBlockState(p);
                if ((field == null ? s.is(block) : field.matches(s)) && !s.is(NpcTags.NEVER_BREAK) && Protection.canBreak(bot,p)) {
                    // Elemental crops can survive on other soil without yielding a surplus.
                    if (field!=null && field.soilTag()!=null && !suitableSoil(field,level.getBlockState(p.below()))) continue;
                    // Once panicles appear, tend and harvest the upper block only.
                    if (rice && s.is(block) && field.matches(level.getBlockState(p.above()))) continue;
                    if (field == FieldCrop.FLAX && field.matches(level.getBlockState(p.below()))) continue;
                    if (field == FieldCrop.HEMP && field.matches(level.getBlockState(p.above()))) continue;
                    planted++;
                    if (mature(p,s)) {
                        if (nearer(p,ripe)) ripe = p.immutable();
                    } else if (nearer(p,growing)) growing = p.immutable();
                } else if (rice) {
                    if (s.is(Blocks.WATER) && s.getFluidState().isSource() && level.isEmptyBlock(p.above())
                            && level.getBlockState(p.below()).is(net.minecraft.tags.BlockTags.DIRT)
                            && Protection.canUse(bot,p.below()) && Protection.canPlace(bot,p) && nearer(p,soil)) soil = p.immutable();
                } else if (block == Blocks.WHEAT && s.is(Blocks.SHORT_GRASS) && !s.is(NpcTags.NEVER_BREAK)
                        && nearer(p,grass) && Protection.canBreak(bot,p)) grass = p.immutable();
                else if (field != FieldCrop.PINEAPPLE && (field==null || field.soilTag()==null) && block != Blocks.SUGAR_CANE && soil == null && tillable(p,s) && nearer(p.above(),till)) till = p.above();
                else if (block != Blocks.SUGAR_CANE && suitableSoil(field,s) && level.isEmptyBlock(p.above())
                        && Protection.canUse(bot,p) && Protection.canPlace(bot,p.above()) && nearer(p.above(),soil)) soil = p.above();
            }
            if (scan.hasNext()) return null;
            scan = null;
            plot = ripe != null ? ripe : growing != null ? growing : soil != null ? soil : till;
            if (item == Items.WHEAT_SEEDS && ripe == null && growing == null) {
                if (grass == null) return missing("I need short grass or growing wheat to collect seeds.");
                plot = grass;
            } else if (item == Items.WHEAT && ripe == null && growing == null && plot != null && !select(Items.WHEAT_SEEDS)) {
                plot = grass;
            } else if (ripe == null && growing != null && soil != null && planted < remaining
                    && item != Items.WHEAT_SEEDS && select(seed(item))) {
                plot = soil;
            }
            if (plot == null && field == FieldCrop.PINEAPPLE) return missing("I need a pineapple plant or sand, red sand or coarse dirt.");
            if (plot==null && field!=null && field.soilTag()!=null)
                return missing("I need a growing crop or "+field.soilTag().location()+" soil for "+field.product()+".");
            if (plot == null && rice) return missing("I need rice growing nearby or shallow water over dirt.");
            if (plot == null) return missing(block == Blocks.SUGAR_CANE ? "I need sugar cane growing nearby." : "I need crops, planting stock and farmland or dirt beside water.");
        }
        if (!level.isLoaded(plot)) return "The field is unloaded.";
        if (!bot.canInteractWithBlock(plot, 0) || !bot.canInteractWithBlock(plot.below(), 0)) {
            return walk(Vec3.atCenterOf(plot), plot.asLong(), 1.9) ? null : "I cannot reach the field.";
        }
        BlockState s = level.getBlockState(plot);
        if (field == FieldCrop.HEMP && field.matches(level.getBlockState(plot.above()))) {
            plot = null;
            return null;
        }
        // The remote ticket supplies random ticks in the bot's own chunk.
        if ((field == null ? s.is(block) : field.matches(s)) && !mature(plot,s) && !new net.minecraft.world.level.ChunkPos(plot).equals(bot.chunkPosition())
                && Ships.under(bot) == null) {
            BlockPos inside = plot.offset((plot.getX() & 15) < 8 ? 1 : -1, 0, (plot.getZ() & 15) < 8 ? 1 : -1);
            if (walk(Vec3.atBottomCenterOf(inside), plot.asLong() ^ 42L, 1)) return null;
        }
        if (!miner.drilling(plot)) nav.stop();
        if (rice && s.is(Blocks.WATER)) {
            if (!select(seed(item))) return missing("I need rice to plant.");
            if (!Protection.canPlace(bot,plot) || !Protection.canUse(bot,plot.below())
                    || !Clicks.use(bot,plot.below(),Direction.UP)) return "I cannot plant rice here.";
            plot = null;
        } else if (rice && s.is(block) && field.matches(level.getBlockState(plot.above()))) {
            plot = null;
        } else if (s.is(Blocks.SHORT_GRASS) && block == Blocks.WHEAT && plot.equals(grass)) {
            if (s.is(NpcTags.NEVER_BREAK) || !Protection.canBreak(bot,plot)) return "The grass is protected.";
            if (miner.tick(bot,plot)) {
                plot = null;
                scanAfter = ticks + 1;
                nextUse = ticks + 12;
            } else if (miner.failed()) return "I cannot gather seeds here.";
        } else if (!rice && field != FieldCrop.PINEAPPLE && s.isAir() && block != Blocks.SUGAR_CANE && tillable(plot.below(),level.getBlockState(plot.below()))) {
            if (!select(seed(item))) return missing("I need planting stock: " + seed(item).getDescription().getString());
            return till(o);
        } else if (!rice && s.isAir() && suitableSoil(field,level.getBlockState(plot.below())) && block != Blocks.SUGAR_CANE) {
            if (!select(seed(item))) return missing("I need planting stock: " + seed(item).getDescription().getString());
            if (!Protection.canPlace(bot,plot) || !Protection.canUse(bot,plot.below()) || !Clicks.use(bot,plot.below(),Direction.UP))
                return "I cannot plant here.";
            replant = plot = null;
        } else if (!(field == null ? s.is(block) : field.matches(s))) {
            plot = null;
        } else if (mature(plot,s)) {
            if (s.is(NpcTags.NEVER_BREAK) || !Protection.canBreak(bot,plot)) return "This crop is protected.";
            if (field != null && field.pick()) {
                if (!Protection.canUse(bot,plot) || !Clicks.use(bot,plot,Direction.UP)
                        || mature(plot,level.getBlockState(plot))) return "I could not pick this crop.";
                plot = null;
                collectedAt = ticks;
                scanAfter = ticks + 1;
                nextUse = ticks + 12;
            } else if (miner.tick(bot,plot, stack -> !rice || !stack.is(KNIVES))) {
                if (!rice && field != FieldCrop.HEMP && block != Blocks.SUGAR_CANE) replant = plot;
                plot = null;
                collectedAt = ticks;
                scanAfter = ticks + 1;
                nextUse = ticks + 12;
            } else if (miner.failed()) return "I could not harvest this crop.";
        } else {
            if (!Protection.protectedTerrain(bot,plot) && s.getBlock() instanceof BonemealableBlock && block != Blocks.SUGAR_CANE && Protection.canUse(bot,plot) && select(Items.BONE_MEAL)) {
                Clicks.use(bot,plot,Direction.UP);
                if (field == FieldCrop.HEMP) {
                    // Right-click harvest mods can reset the lower stalk instead of spawning the top.
                    var after = level.getBlockState(plot);
                    if (after.is(block) && block instanceof CropBlock hemp && hemp.getAge(after)<hemp.getAge(s))
                        recoveringHemp = plot;
                    plot = null;
                }
                nextUse = ticks + 5;
            } else {
                plot = null;
                nextUse = ticks + 60;
            }
        }
        return null;
    }

    private record FeedPlan(Item first,Item second,Item missing,int need) {}

    private FeedPlan chooseFeed(Order order, net.minecraft.resources.ResourceLocation species) {
        var stock = CarriedSupplies.counts(bot);
        var options = new java.util.LinkedHashSet<Item>();
        // Prefer already accessible food, even if a different kind is packed in bulk.
        for (var stack : bot.getInventory().items)
            if (RecipeSupplies.plain(stack) && stock.containsKey(stack.getItem())) options.add(stack.getItem());
        switch (species.toString()) {
            case "minecraft:cow", "minecraft:sheep" -> options.add(Items.WHEAT);
            case "minecraft:pig" -> options.add(Items.CARROT);
            case "minecraft:chicken" -> options.add(Items.WHEAT_SEEDS);
        }
        if (species.getNamespace().equals("alexsmobs")) {
            var tag = net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.ITEM,
                    species.withSuffix("_breedables"));
            BuiltInRegistries.ITEM.getTag(tag).ifPresent(items -> items.forEach(h -> options.add(h.value())));
        }
        options.addAll(stock.keySet());
        Item carried = null, fallback = null;
        for (var item : options) {
            var sample = item.getDefaultInstance();
            if (!first.isFood(sample) || !second.isFood(sample)) continue;
            if (fallback==null) fallback=item;
            int have = stock.getOrDefault(item,0);
            if (have==0) continue;
            if (carried!=null) return new FeedPlan(carried,item,null,0);
            if (have>=2) return new FeedPlan(item,item,null,0);
            carried=item;
        }
        // Acquire only the shortfall before putting either animal into love mode.
        int need = carried==null ? 2 : 1;
        var suppliers = bot.record.supplies.supplyItems(bot,order);
        if (carried!=null && suppliers.contains(BuiltInRegistries.ITEM.getKey(carried).toString()))
            return new FeedPlan(null,null,carried,1);
        for (String id : suppliers) {
            var candidate = BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse(id));
            var sample = candidate.getDefaultInstance();
            if (RecipeSupplies.plain(sample) && first.isFood(sample) && second.isFood(sample))
                return new FeedPlan(null,null,candidate,need);
        }
        return fallback==null ? null : new FeedPlan(null,null,fallback,need);
    }

    void breed(Order o) {
        ticks++;
        var species = net.minecraft.resources.ResourceLocation.tryParse(o.blocks);
        if (species==null || !BuiltInRegistries.ENTITY_TYPE.containsKey(species)) {
            brain.finish(Component.literal("Unknown animal."), true); return;
        }
        if (o.scoutAway) {
            if (!bot.blockPosition().closerThan(o.pos,5)) {
                if (!walk(Vec3.atBottomCenterOf(o.pos),o.pos.asLong(),3))
                    brain.finish(Component.literal("I cannot return to the breeding area."),true);
                return;
            }
            o.scoutAway=false;
        }
        if (first == null) {
            var animals = bot.level().getEntitiesOfClass(Animal.class, area(o), a -> a.isAlive() && a.getAge() == 0
                && a.canFallInLove() && BuiltInRegistries.ENTITY_TYPE.getKey(a.getType()).equals(species)
                && Protection.canUse(bot, Ships.nativeBlock(a)));
            for (Animal a : animals) {
                for (Animal b : animals) if (a != b && a.distanceToSqr(b) <= 49) { first = a; second = b; break; }
                if (first != null) break;
            }
            if (first == null) { brain.finish(Component.literal("I need two nearby adult " + o.blocks + "s ready to breed."), true); return; }
            feed = chooseFeed(o,species);
            if (feed==null) { brain.finish(Component.literal("I need suitable breeding food for "+species+"."),true); return; }
            if (feed.need()>0) {
                var missing = feed.missing();
                String id = BuiltInRegistries.ITEM.getKey(missing).toString();
                var trip = bot.record.supplies.supply(bot,o,missing.getDefaultInstance(),id,feed.need());
                if (trip!=null) { brain.accept(trip); return; }
                String error = request(o,missing,feed.need());
                if (error != null) brain.finish(Component.literal(error), true);
                return;
            }
        }
        if (!first.isAlive() || !second.isAlive() || first.level() != bot.level() || second.level() != bot.level()) {
            brain.finish(Component.literal("I lost the breeding pair."), true); return;
        }
        if (fedBoth) {
            if (first.getAge() > 0 && second.getAge() > 0) brain.finish(Component.literal("The animals bred."));
            else if (!first.isInLove() || !second.isInLove()) brain.finish(Component.literal("The pair could not breed."), true);
            return;
        }
        Animal a = first.isInLove() ? second : first;
        if (!canUse(a)) {
            if (!approach(a)) brain.finish(Component.literal("I cannot reach the pair."), true);
        } else {
            Item food = a==first ? feed.first() : feed.second();
            int slot = CarriedSupplies.slot(bot,s -> s.is(food),() -> 1);
            if (slot<0) { brain.finish(Component.literal("I lost the feed."),true); return; }
            InventoryHelper.select(bot,slot);
            nav.stop();
            Look.at(bot,a.getX(),a.getEyeY(),a.getZ());
            if (!a.isFood(bot.getMainHandItem()) || !bot.interactOn(a,InteractionHand.MAIN_HAND).consumesAction() || !a.isInLove()) {
                brain.finish(Component.literal("I could not feed the animal."),true);
                return;
            }
            bot.swing(InteractionHand.MAIN_HAND,true);
            fedBoth = first.isInLove() && second.isInLove();
        }
    }
}
