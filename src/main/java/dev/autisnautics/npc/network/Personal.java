package dev.autisnautics.npc.network;

import com.google.gson.*;
import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.bot.*;
import dev.autisnautics.npc.llm.*;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import java.util.*;
import java.util.concurrent.*;

/** Per-server relay. Only the authenticated owner can answer a single-use ticket. */
public final class Personal implements LlmClient {
    public record Query(UUID ticket,String json) implements CustomPacketPayload {
        public static final Type<Query> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(NpcMod.MODID,"query"));
        public static final StreamCodec<RegistryFriendlyByteBuf,Query> CODEC=StreamCodec.of(
            (b,p)->{b.writeUUID(p.ticket); b.writeUtf(p.json,24000);},b->new Query(b.readUUID(),b.readUtf(24000)));
        public Type<Query> type(){return TYPE;}
    }
    public record Reply(UUID ticket,String json) implements CustomPacketPayload {
        public static final Type<Reply> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath(NpcMod.MODID,"reply"));
        public static final StreamCodec<RegistryFriendlyByteBuf,Reply> CODEC=StreamCodec.of(
            (b,p)->{b.writeUUID(p.ticket); b.writeUtf(p.json,6000);},b->new Reply(b.readUUID(),b.readUtf(6000)));
        public Type<Reply> type(){return TYPE;}
    }
    private record Ticket(ServerPlayer player,BotPlayer bot,String dimension,long expires,CompletableFuture<JsonObject> result){}
    private final Map<UUID,Ticket> tickets=new HashMap<>();
    private final LlmBudget limits=new LlmBudget(1000000,120,12);
    public static boolean supported(ServerPlayer player){
        return NetworkRegistry.hasChannel(player.connection,Query.TYPE.id()) && NetworkRegistry.hasChannel(player.connection,Reply.TYPE.id());
    }
    @Override public CompletableFuture<JsonObject> ask(Request request){
        var manager=BotManager.get();
        var r=manager.byId(request.botId());
        var p=r==null?null:manager.onlineOwner(r);
        if(p==null || r.entity==null || !r.personal || !r.llmMode || !r.owner.equals(request.askerId()) || !supported(p))
            return CompletableFuture.failedFuture(new IllegalStateException("Personal client unavailable"));
        var json=new Gson().toJson(request);
        if(json.length()>24000 || tickets.size()>=64 || tickets.values().stream().anyMatch(t->t.bot==r.entity)
            || !limits.tryAcquire(r.owner)) return CompletableFuture.failedFuture(new IllegalStateException("Personal limit"));
        var ticket=open(p,r.entity);
        var result=tickets.get(ticket).result;
        PacketDistributor.sendToPlayer(p,new Query(ticket,json));
        return result;
    }
    public UUID open(ServerPlayer player,BotPlayer bot){
        var id=UUID.randomUUID();
        tickets.put(id,new Ticket(player,bot,bot.level().dimension().location().toString(),System.nanoTime()+TimeUnit.SECONDS.toNanos(95),new CompletableFuture<>()));
        return id;
    }
    private boolean valid(Ticket t){
        var r=t.bot.record;
        return !t.result.isDone() && System.nanoTime()-t.expires<0 && r.entity==t.bot && t.bot.isAlive()
            && r.llmMode && r.personal && r.isOwner(t.player) && BotManager.get().onlineOwner(r)==t.player
            && t.bot.level().dimension().location().toString().equals(t.dimension);
    }
    public boolean receive(ServerPlayer player,Reply reply){
        var t=tickets.get(reply.ticket);
        if(t==null || player!=t.player || !valid(t)) return false;
        tickets.remove(reply.ticket);
        try {
            if(reply.json.length()>6000 || reply.json.chars().filter(c->c=='[' || c=='{').count()>192) throw new IllegalArgumentException();
            return t.result.complete(JsonParser.parseString(reply.json).getAsJsonObject());
        } catch(RuntimeException invalid) { t.result.cancel(false); return false; }
    }
    public void tick(){
        tickets.values().removeIf(t->{if(valid(t))return false;t.result.cancel(false);return true;});
    }
}
