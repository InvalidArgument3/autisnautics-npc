package dev.autisnautics.npc.bot;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import dev.autisnautics.npc.ai.Order;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * What survives a restart besides the bot's own playerdata file (which vanilla writes: inventory, equipment,
 * position, health, effects, and any player attachments other mods keep, e.g. curios).
 */
public final class BotRecord {
    public final UUID id;
    public final String name;
    public UUID owner;
    public String ownerName;
    @Nullable public String skinValue, skinSignature;
    public Order order = Order.follow();
    public ResourceKey<Level> dimension = Level.OVERWORLD;
    public BlockPos lastPos = BlockPos.ZERO;
    /** Never put to sleep (tests and admin-spawned bots). */
    public boolean alwaysActive;

    // runtime only
    @Nullable public transient BotPlayer entity;
    public transient boolean sleeping = true;
    public transient int deadTicks;
    public transient boolean pendingSpawn;
    @Nullable public transient net.minecraft.server.level.ServerLevel ticketLevel;
    @Nullable public transient net.minecraft.world.level.ChunkPos ticketPos;
    public transient int ticketRadius;

    public BotRecord(UUID id, String name, UUID owner, String ownerName) {
        this.id = id;
        this.name = name;
        this.owner = owner;
        this.ownerName = ownerName;
    }

    public boolean isOwner(ServerPlayer p) {
        return p.getUUID().equals(owner);
    }

    public GameProfile profile() {
        GameProfile p = new GameProfile(id, name);
        if (skinValue != null) p.getProperties().put("textures", new Property("textures", skinValue, skinSignature));
        return p;
    }

    public CompoundTag save() {
        CompoundTag t = new CompoundTag();
        t.putUUID("id", id);
        t.putString("name", name);
        t.putUUID("owner", owner);
        t.putString("ownerName", ownerName);
        if (skinValue != null) {
            t.putString("skin", skinValue);
            if (skinSignature != null) t.putString("skinSig", skinSignature);
        }
        t.put("order", order.save());
        t.putString("dim", dimension.location().toString());
        t.putLong("pos", lastPos.asLong());
        if (alwaysActive) t.putBoolean("alwaysActive", true);
        return t;
    }

    public static BotRecord load(CompoundTag t) {
        BotRecord r = new BotRecord(t.getUUID("id"), t.getString("name"), t.getUUID("owner"), t.getString("ownerName"));
        if (t.contains("skin")) {
            r.skinValue = t.getString("skin");
            r.skinSignature = t.contains("skinSig") ? t.getString("skinSig") : null;
        }
        r.order = Order.load(t.getCompound("order"));
        ResourceLocation dim = ResourceLocation.tryParse(t.getString("dim"));
        if (dim != null) r.dimension = ResourceKey.create(Registries.DIMENSION, dim);
        r.lastPos = BlockPos.of(t.getLong("pos"));
        r.alwaysActive = t.getBoolean("alwaysActive");
        return r;
    }
}
