package dev.autisnautics.npc.compat;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;
import java.util.Map;

/**
 * Create's moving contraptions (elevators, gantries, pistons, bearings, trains). Their blocks are not in any
 * level: an entity carries them, so to the world the space they fill is air. This gives the pathfinder a look at
 * them. {@code CreateCollisionMixin} is what makes a bot stand on them. Reflection only, so Create stays optional.
 */
public final class Contraptions {
    @Nullable private static Class<?> type;
    private static MethodHandle getContraption, getBlocks, toLocal, contactMotion;

    private Contraptions() {}

    static void init() throws ReflectiveOperationException {
        String root = "com.simibubi.create.content.contraptions.";
        Class<?> entity = Class.forName(root + "AbstractContraptionEntity");
        MethodHandles.Lookup l = MethodHandles.publicLookup();
        getContraption = l.unreflect(entity.getMethod("getContraption")).asType(MethodType.methodType(Object.class, Entity.class));
        getBlocks = l.unreflect(Class.forName(root + "Contraption").getMethod("getBlocks")).asType(MethodType.methodType(Map.class, Object.class));
        toLocal = l.unreflect(entity.getMethod("toLocalVector", Vec3.class, float.class)).asType(MethodType.methodType(Vec3.class, Entity.class, Vec3.class, float.class));
        contactMotion = l.unreflect(entity.getMethod("getContactPointMotion", Vec3.class)).asType(MethodType.methodType(Vec3.class, Entity.class, Vec3.class));
        type = entity;
    }

    public static boolean active() {
        return type != null;
    }

    /** Adds the contraptions that touch a box in the world to {@code out}. */
    public static void collect(Level level, AABB box, List<Entity> out) {
        if (type != null) out.addAll(level.getEntities((Entity) null, box, e -> type.isInstance(e) && e.isAlive()));
    }

    /** A point of the world in the contraption's own block grid. */
    public static Vec3 toLocal(Entity contraption, Vec3 world) {
        return Compat.attempt("Create", world, () -> {
            try {
                return (Vec3) toLocal.invokeExact(contraption, world, 1.0f);
            } catch (Throwable t) {
                throw new IllegalStateException(t);
            }
        });
    }

    /** The contraption's block at a position of its own grid, or null. */
    @Nullable
    public static BlockState block(Entity contraption, BlockPos local) {
        return Compat.attempt("Create", null, () -> {
            try {
                Object c = (Object) getContraption.invokeExact(contraption);
                if (c == null) return null;
                Map<?, ?> blocks = (Map<?, ?>) getBlocks.invokeExact(c);
                return blocks.get(local) instanceof StructureBlockInfo info ? info.state() : null;
            } catch (Throwable t) {
                throw new IllegalStateException(t);
            }
        });
    }

    /** How far the part of it at this point of the world moves per tick. */
    public static Vec3 motion(Entity contraption, Vec3 world) {
        return Compat.attempt("Create", Vec3.ZERO, () -> {
            try {
                return (Vec3) contactMotion.invokeExact(contraption, world);
            } catch (Throwable t) {
                throw new IllegalStateException(t);
            }
        });
    }

    public static boolean moving(Entity contraption) {
        AABB b = contraption.getBoundingBox();
        return motion(contraption, b.getMinPosition()).lengthSqr() > 4.0e-4 || motion(contraption, b.getMaxPosition()).lengthSqr() > 4.0e-4;
    }

    /** The contraption the entity stands on, or null. */
    @Nullable
    public static Entity under(Entity e) {
        if (type == null || !e.onGround()) return null;
        Vec3 feet = e.position().add(0, -0.2, 0);
        for (Entity c : e.level().getEntities(e, e.getBoundingBox().inflate(0.5), type::isInstance)) {
            Vec3 p = toLocal(c, feet);
            BlockState st = block(c, new BlockPos(Mth.floor(p.x), Mth.floor(p.y), Mth.floor(p.z)));
            if (st != null && !st.isAir()) return c;
        }
        return null;
    }
}
