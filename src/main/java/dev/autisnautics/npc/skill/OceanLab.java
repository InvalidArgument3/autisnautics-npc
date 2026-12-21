package dev.autisnautics.npc.skill;

import static dev.autisnautics.npc.skill.Undersea.*;
import dev.autisnautics.npc.bot.BotPlayer;
import java.nio.file.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Dedicated disposable fixture only. Coordinates match tools/ocean_stage.py. */
public final class OceanLab {
    private static OceanLab run;
    private final BlockPos floor = new BlockPos(8,-36,8);
    private final BotPlayer supplier, builder, miner;
    private final Order order;
    private final Route route;
    private final List<Action> actions;
    private int ticks, step, age, used, minAir = 300;
    private boolean abort, overDeck;

    public static boolean controls(BotPlayer bot) {
        return run != null && (run.route != Route.DIRECT || run.step > 0) && run.miner == bot;
    }

    public static void tick(MinecraftServer server) {
        var players = server.getPlayerList();
        if (run == null && players.getPlayerByName("Finn") instanceof BotPlayer f
                && players.getPlayerByName("Ada") instanceof BotPlayer a
                && players.getPlayerByName("Iris") instanceof BotPlayer i && f.removeTag("ocean")) {
            try {
                run = new OceanLab(a,i,f);
            } catch (Exception e) {
                System.out.println("OCEAN refused " + e);
            }
        }
        if (run != null && (server != run.miner.getServer() || run.advance())) run = null;
    }

    private OceanLab(BotPlayer a, BotPlayer i, BotPlayer f) throws Exception {
        order = Undersea.parse(Files.readString(Path.of("order.json"))).orElseThrow();
        var world = f.serverLevel();
        boolean columns = world.getBlockState(floor.west()).is(Blocks.MAGMA_BLOCK)
                && world.getBlockState(floor.east()).is(Blocks.SOUL_SAND)
                && world.getBlockState(floor.west().above(54)).is(Blocks.BUBBLE_COLUMN)
                && world.getBlockState(floor.east().above(54)).is(Blocks.BUBBLE_COLUMN);
        Choice choice = choose(order,a.getInventory().countItem(Items.GRAVEL),columns,f.getAirSupply());
        route = f.removeTag("direct") ? Route.DIRECT : choice.route();
        if (route != Route.DIRECT && !choice.guard().safeToRun()) throw new IllegalArgumentException();
        var crew = new EnumMap<Role,BotPlayer>(Role.class);
        var roles = dispatch(route);
        for (int j=0;j<3;j++) crew.put(roles.get(j), List.of(a,i,f).get(j));
        supplier = crew.get(Role.SUPPLIER);
        builder = crew.get(Role.BUILDER);
        miner = crew.getOrDefault(Role.MINER,crew.get(Role.DIVER));
        try (var stream = OceanLab.class.getResourceAsStream("/undersea/"+route+".json")) {
            actions = sequence(route,new String(stream.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
        }
        System.out.println("OCEAN start "+route+" "+roles);
    }

    private void steer(double x, double z, double dy) {
        Vec3 delta = new Vec3(x-miner.getX(),0,z-miner.getZ());
        if (delta.length() > .18) delta = delta.normalize().scale(.18);
        miner.setDeltaMovement(delta.x,dy,delta.z);
        miner.fallDistance = 0;
    }

    private boolean advance() {
        ticks++;
        age++;
        int air = miner.getAirSupply();
        minAir = Math.min(air,minAir);
        if (ticks > 1800 || !miner.isAlive() || miner.isRemoved()) return finish("failed");
        if (!abort && mustAbort(order, air)) {
            abort = true;
            System.out.println("OCEAN low air at "+miner.position());
            step = actions.size()-1;
        }
        var world = miner.serverLevel();
        var inv = miner.getInventory();
        if (age == 1 || ticks%40 == 0)
            System.out.println("OCEAN "+ticks+" "+actions.get(step)+" "+miner.position()+" air="+air+" used="+used);
        switch (actions.get(step)) {
            case GOTO -> {
                if (age == 1) {
                    var server = world.getServer();
                    server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),"npc goto Finn 8 -35 8");
                }
                if (age >= 400) return finish("timeout");
                if (miner.distanceToSqr(8.5,-35,8.5)>3) return false;
            }
            case SUPPLY -> {
                if (age < 30) return false;
                if (supplier.distanceTo(builder)>5) return finish("out-of-range");
                for (var stack : supplier.getInventory().items)
                    if (stack.is(Items.GRAVEL)) builder.getInventory().add(stack.split(stack.getCount()));
                supplier.swing(InteractionHand.MAIN_HAND);
            }
            case DROP -> {
                if (used < 486 && age%10 == 1) {
                    for (int x=-1;x<=1;x++) for (int z=-1;z<=1;z++) {
                        var pos = floor.offset(x,57,z);
                        int slot = builder.getInventory().findSlotMatchingItem(new ItemStack(Items.GRAVEL));
                        if (slot < 0 || !world.isEmptyBlock(pos)) return finish("blocked");
                        world.setBlockAndUpdate(pos,Blocks.GRAVEL.defaultBlockState());
                        builder.getInventory().getItem(slot).shrink(1);
                        builder.swing(InteractionHand.MAIN_HAND);
                        used++;
                    }
                }
                if (used < 486 || age < 585) return false;
                for (int y=1;y<=54;y++) for (int x=-1;x<=1;x++) for (int z=-1;z<=1;z++)
                    if (!world.getBlockState(floor.offset(x,y,z)).is(Blocks.GRAVEL)) return finish("leak");
            }
            case DIG -> {
                steer(8.5,8.5,miner.getDeltaMovement().y);
                if (miner.getY() > -34.9) {
                    var below = miner.blockPosition().below();
                    if (age%8 == 0 && miner.onGround() && below.getX()==8 && below.getZ()==8
                            && world.getBlockState(below).is(Blocks.GRAVEL)) {
                        miner.swing(InteractionHand.MAIN_HAND);
                        miner.gameMode.destroyBlock(below);
                    }
                    return false;
                }
            }
            case DESCEND -> {
                steer(7.5,8.5,miner.getZ()<7.9 ? 0 : -.22);
                if (miner.getY()>-34.5) return false;
            }
            case MINE -> {
                steer(8.5,8.5,-.1);
                if (age==15 && miner.distanceToSqr(8.5,-35,8.5)<3 && world.getBlockState(floor).is(Blocks.SANDSTONE)) {
                    miner.swing(InteractionHand.MAIN_HAND);
                    miner.gameMode.destroyBlock(floor);
                }
                if (age==30 && miner.distanceToSqr(8.5,-36,8.5)<3 && world.getBlockState(floor.below()).is(Blocks.DIAMOND_ORE)) {
                    miner.swing(InteractionHand.MAIN_HAND);
                    miner.gameMode.destroyBlock(floor.below());
                }
                if (inv.countItem(Items.DIAMOND)==0) return false;
            }
            case ASCEND -> {
                steer(route==Route.DIVE ? 9.5 : 8.5,8.5,abort ? .42 : .20);
                if (miner.getY()<19) return false;
                if (!overDeck && miner.getY()<23.2) { steer(8.5,8.5,.24); return false; }
                overDeck = true;
                steer(8.5,5.5,.02);
                if (miner.getZ()>6.2 || miner.getY()<23) return false;
                return finish(abort ? "abort" : "returned");
            }
        }
        step++;
        age=0;
        return false;
    }

    private boolean finish(String result) {
        if (route == Route.DIRECT && miner.isAlive() && !miner.isRemoved())
            miner.brain.accept(dev.autisnautics.npc.ai.Order.stay(miner.blockPosition()));
        System.out.println("OCEAN final "+miner.position());
        System.out.println("OCEAN result "+route+" "+result+" ticks="+ticks+" gravel="+used+
                " diamonds="+miner.getInventory().countItem(Items.DIAMOND)+" minAir="+minAir+
                " alive="+miner.isAlive()+" health="+miner.getHealth());
        return true;
    }
}
