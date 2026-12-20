package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Protection;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;

/** Use only the bot's own Numismatics account and the terminal's live coin slots. */
final class BankTransfer {
    static String execute(BotPlayer bot,Order o) throws ReflectiveOperationException {
        var level=bot.serverLevel();
        var p=o.pos;
        if(o.progress!=0 || bot.isCreative() || bot.isSpectator() || !level.mayInteract(bot,p)
                || !Protection.canUse(bot,p) || !BuiltInRegistries.BLOCK.getKey(level.getBlockState(p).getBlock())
                    .toString().equals("numismatics:bank_terminal")) return "I can't use this bank terminal.";
        var hit=level.clip(new ClipContext(bot.getEyePosition(),p.getCenter(),ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,bot));
        if(hit.getType()!=HitResult.Type.BLOCK || !hit.getBlockPos().equals(p)) return "The bank terminal is obstructed.";
        var inv=bot.getInventory();
        int free=inv.getFreeSlot();
        if(free<0 || bot.containerMenu!=bot.inventoryMenu || !bot.inventoryMenu.getCarried().isEmpty())
            return "I need a free inventory slot and an empty cursor.";
        int selected=inv.selected;
        boolean shift=bot.isShiftKeyDown();
        try {
            InventoryHelper.select(bot,free);
            bot.setShiftKeyDown(false);
            Clicks.use(bot,p,hit.getDirection());
            var menu=bot.containerMenu;
            var type=menu.getClass();
            if(!type.getName().equals("dev.ithundxr.createnumismatics.content.bank.BankMenu")
                    || !menu.stillValid(bot) || !menu.getCarried().isEmpty()) return "I couldn't open the bank.";
            var account=type.getField("contentHolder").get(menu);
            if(!bot.getUUID().equals(account.getClass().getField("id").get(account))) return "Wrong account.";
            var balance=account.getClass().getMethod("getBalance");
            int before=(int)balance.invoke(account);
            var coins=Class.forName("dev.ithundxr.createnumismatics.content.backend.Coin");
            for(var coin:coins.getEnumConstants()) {
                var sample=(ItemStack)coins.getMethod("asStack").invoke(coin);
                if(!BuiltInRegistries.ITEM.getKey(sample.getItem()).toString().equals(o.blocks)) continue;
                if(o.count<1 || o.count>sample.getMaxStackSize()) return "Invalid coin count.";
                boolean deposit=o.type==Order.Type.BANK_IN;
                long amount=(long)o.count*coins.getField("value").getInt(coin);
                long expected=before+(deposit?amount:-amount);
                if(expected<0 || expected>Integer.MAX_VALUE) return "That transfer exceeds the account limits.";
                int carried=inv.countItem(sample.getItem());
                if(deposit) {
                    var input=menu.getSlot(type.getField("COIN_INPUT_SLOT_INDEX").getInt(null));
                    var from=Clicks.find(bot,menu,s->ItemStack.isSameItemSameComponents(s,sample) && s.getCount()>=o.count);
                    if(from==null || !from.mayPickup(bot) || !input.mayPlace(sample)) return "I need the coins in one plain stack.";
                    o.progress=1;
                    Clicks.move(bot,menu,from,input,o.count);
                } else {
                    var output=menu.getSlot(((Enum<?>)coin).ordinal());
                    if(!output.getItem().is(sample.getItem()) || !output.mayPickup(bot)) return "That denomination isn't available.";
                    o.progress=1;
                    var taken=output.safeTake(o.count,o.count,bot);
                    if(!taken.isEmpty()) inv.placeItemBackInInventory(taken);
                }
                if((int)balance.invoke(account)!=expected || inv.countItem(sample.getItem())!=carried+(deposit?-o.count:o.count))
                    return "Transfer unconfirmed. Check my account and inventory before retrying.";
                return (deposit?"Deposited ":"Withdrew ")+o.count+" "+o.blocks+". Balance "+expected+" spurs.";
            }
            return "I need a Numismatics coin denomination.";
        } finally {
            Clicks.close(bot);
            inv.selected=selected;
            bot.setShiftKeyDown(shift);
        }
    }
}
