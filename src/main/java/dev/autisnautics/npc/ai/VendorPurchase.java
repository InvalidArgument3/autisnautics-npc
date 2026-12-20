package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Protection;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.network.chat.Component;

/** One player click on a quoted Numismatics offer. Never retry an ambiguous payment. */
final class VendorPurchase {
    static void tick(BotPlayer bot, Order order) {
        var p=order.pos;
        var nav=bot.brain.nav;
        if(!bot.level().dimension().location().toString().equals(order.marketDimension)) {
            bot.brain.finish(Component.literal("The destination is in another dimension."));
            return;
        }
        if(!bot.canInteractWithBlock(p,-0.25)) {
            var state=nav.moveTo(Target.near(p.getCenter(),3.5),p.asLong());
            if(state==Navigator.State.FAILED || state==Navigator.State.ARRIVED)
                bot.brain.finish(Component.literal("I couldn't reach the destination."));
            else nav.tick();
            return;
        }
        nav.stop();
        String report;
        try { report=order.banking()?BankTransfer.execute(bot,order):trade(bot,order); }
        catch(ReflectiveOperationException | LinkageError e) {
            report="I couldn't verify the transaction.";
        }
        bot.brain.finish(Component.literal(report));
    }

    private static String trade(BotPlayer bot,Order o) throws ReflectiveOperationException {
        var level=bot.serverLevel();
        var p=o.pos;
        if(o.progress!=0 || bot.isCreative() || bot.isSpectator() || !level.mayInteract(bot,p)
                || !Protection.canUse(bot,p) || !BuiltInRegistries.BLOCK.getKey(level.getBlockState(p).getBlock())
                    .toString().equals("numismatics:vendor")) return "I can't trade here.";
        var hit=level.clip(new ClipContext(bot.getEyePosition(),p.getCenter(),ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,bot));
        if(hit.getType()!=HitResult.Type.BLOCK || !hit.getBlockPos().equals(p)) return "The destination is obstructed.";
        var vendor=level.getBlockEntity(p);
        if(vendor==null) return "Vendor unavailable.";
        boolean selling=o.type==Order.Type.SELL;
        var type=vendor.getClass();
        if(!((Enum<?>)type.getMethod("getMode").invoke(vendor)).name().equals(selling?"BUY":"SELL")
                || (boolean)type.getMethod("filterActsSpecial").invoke(vendor)) return "I need a fixed trade offer.";
        var offer=(ItemStack)type.getMethod("getFilterItem").invoke(vendor);
        int price=(int)type.getMethod("getTotalPrice").invoke(vendor);
        if(offer.isEmpty() || offer.is(COINS) || !BuiltInRegistries.ITEM.getKey(offer.getItem()).toString().equals(o.blocks)
                || offer.getCount()!=o.count || o.count>offer.getMaxStackSize() || !RecipeSupplies.plain(offer)
                || price<=0 || (selling ? price<o.priceLimit : price>o.priceLimit)) return "The vendor doesn't match the requested lot and budget.";
        var inv=bot.getInventory();
        if(inv.getFreeSlot()<0) return "I need a free inventory slot.";
        int slot=-1;
        for(int i=0;i<inv.items.size();i++) {
            var stack=inv.getItem(i);
            if(selling ? stack.getCount()>=o.count && ItemStack.isSameItemSameComponents(stack,offer)
                       : stack.is(COINS)) { slot=i; break; }
        }
        if(slot<0) return selling?"I need the requested goods in one plain stack.":"I need loose coins.";
        long balance=selling?balance(bot):0;
        if(selling) {
            var coin=Class.forName("dev.ithundxr.createnumismatics.content.backend.Coin");
            int slots=0;
            for(var denomination:coin.getEnumConstants()) {
                int count=(int)type.getMethod("getPrice",coin).invoke(vendor,denomination);
                if(count>0) {
                    var money=(ItemStack)coin.getMethod("asStack").invoke(denomination);
                    slots+=1+(count-1)/money.getMaxStackSize();
                }
            }
            if(inv.items.stream().filter(ItemStack::isEmpty).count()<slots) return "I need room for the payout.";
        }
        var item=offer.getItem();
        int before=inv.countItem(item);
        int selected=inv.selected;
        boolean sneak=bot.isShiftKeyDown();
        o.progress=1;
        try {
            InventoryHelper.select(bot,slot);
            bot.setShiftKeyDown(false);
            Clicks.use(bot,p,hit.getDirection());
        } finally {
            inv.selected=selected;
            bot.setShiftKeyDown(sneak);
        }
        if(selling) return before-inv.countItem(item)==o.count && balance(bot)-balance==price
            ? "Sold "+o.count+" "+o.blocks+" for "+price+" spurs."
            : "Sale unconfirmed. Check the vendor and my inventory before retrying.";
        return inv.countItem(item)-before==o.count ? "Bought "+o.count+" "+o.blocks+" for "+price+" spurs."
            : "Purchase unconfirmed. Check stock and coin denominations.";
    }

    private static long balance(BotPlayer bot) throws ReflectiveOperationException {
        var coin=Class.forName("dev.ithundxr.createnumismatics.content.backend.Coin");
        long total=0;
        for(var denomination:coin.getEnumConstants()) {
            var money=(ItemStack)coin.getMethod("asStack").invoke(denomination);
            total+=(long)coin.getField("value").getInt(denomination)*bot.getInventory().countItem(money.getItem());
        }
        return total;
    }

    private static final net.minecraft.tags.TagKey<net.minecraft.world.item.Item> COINS=net.minecraft.tags.TagKey.create(
        net.minecraft.core.registries.Registries.ITEM,net.minecraft.resources.ResourceLocation.parse("numismatics:coins"));
}
