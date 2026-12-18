package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Packs;
import dev.autisnautics.npc.compat.TideBait;
import net.minecraft.world.inventory.ClickType;
import dev.autisnautics.npc.compat.Protection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.Vec3;

/** Use the installed fishing mod's own workstation and attachment filters. */
final class Tackle {
    private Tackle() {}

    static boolean menu(AbstractContainerMenu menu) {
        return menu.getClass().getName().equals("com.teammetallurgy.aquaculture.inventory.container.TackleBoxContainer");
    }

    private static final net.minecraft.tags.TagKey<net.minecraft.world.item.Item> TIDE_RODS =
            net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.ITEM,
                    net.minecraft.resources.ResourceLocation.parse("tide:fishing_rods"));

    static boolean angling(AbstractContainerMenu menu) {
        return menu.getClass().getName().equals("com.li64.tide.client.gui.menus.AnglingTableMenu");
    }

    static void prepare(BotPlayer bot) {
        if (!bot.record.autoEquip || bot.containerMenu!=bot.inventoryMenu) return;
        var held=bot.getMainHandItem();
        boolean aqua=BuiltInRegistries.ITEM.getKey(held.getItem()).getNamespace().equals("aquaculture");
        if (!aqua && !held.is(TIDE_RODS)) return;
        String workstation=aqua ? "aquaculture:tackle_box" : "tide:angling_table";
        var level=bot.serverLevel();
        var origin=bot.blockPosition();
        for (var p : BlockPos.withinManhattan(origin,3,2,3)) {
            if (!level.isLoaded(p) || !BuiltInRegistries.BLOCK.getKey(level.getBlockState(p).getBlock()).toString().equals(workstation)
                    || !bot.canInteractWithBlock(p,0) || !level.mayInteract(bot,p) || !Protection.canUse(bot,p)) continue;
            var hit=level.clip(new ClipContext(bot.getEyePosition(),Vec3.atCenterOf(p),ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,bot));
            if (!hit.getBlockPos().equals(p)) continue;
            try {
                if (!Clicks.open(bot,p.immutable())) continue;
                var menu=bot.containerMenu;
                if (!(aqua ? menu(menu) : angling(menu)) || !menu.stillValid(bot) || menu.getSlot(0).hasItem()) continue;
                var hand=Clicks.find(bot,menu,s -> s==bot.getMainHandItem());
                var rod=menu.getSlot(0);
                if (hand==null || !rod.mayPlace(hand.getItem()) || !hand.mayPickup(bot)
                        || Clicks.move(bot,menu,hand,rod,1)!=1) continue;
                try {
                    for (int i=1;i<=(aqua ? 4 : 3);i++) fit(bot,menu,menu.getSlot(i));
                } finally {
                    // Tide separates fitted parts when the rod enters the table.
                    // Taking the output reassembles them and consumes the inputs.
                    var result=!aqua && menu.getSlot(4).hasItem() ? menu.getSlot(4) : rod;
                    var dest=hand.hasItem() ? menu.slots.stream().filter(s -> Clicks.own(bot,s) && !s.hasItem())
                            .findFirst().orElse(null) : hand;
                    if (dest!=null && result.mayPickup(bot)) Clicks.move(bot,menu,result,dest,1);
                }
                return;
            } finally {
                Clicks.close(bot);
            }
        }
    }

    static void bait(BotPlayer bot) {
        if (!bot.record.autoEquip || bot.containerMenu!=bot.inventoryMenu || !bot.inventoryMenu.getCarried().isEmpty()
                || !TideBait.empty(bot.getMainHandItem())) return;
        var menu=bot.inventoryMenu;
        var source=Clicks.find(bot,menu,TideBait::accepts);
        if (source==null && !InventoryHelper.isFull(bot) && Packs.fetch(bot,TideBait::accepts,1)==1)
            source=Clicks.find(bot,menu,TideBait::accepts);
        var hand=Clicks.find(bot,menu,s -> s==bot.getMainHandItem());
        if (source==null || hand==null || !hand.mayPickup(bot) || !source.mayPickup(bot)) return;
        // Tide handles secondary clicks on a bait stack with the rod on the cursor.
        menu.clicked(hand.index,0,ClickType.PICKUP,bot);
        try {
            if (TideBait.empty(menu.getCarried())) menu.clicked(source.index,1,ClickType.PICKUP,bot);
        } finally {
            if (!menu.getCarried().isEmpty()) menu.clicked(hand.index,0,ClickType.PICKUP,bot);
        }
    }

    private static void fit(BotPlayer bot,AbstractContainerMenu menu,Slot socket) {
        if (!socket.isActive() || socket.hasItem()) return;
        var source=Clicks.find(bot,menu,socket::mayPlace);
        // Reserve space to take the rod back even if the attachment is rejected.
        if (source==null && bot.getInventory().items.stream().filter(s -> s.isEmpty()).limit(2).count()==2
                && Packs.fetch(bot,socket::mayPlace,1)==1) source=Clicks.find(bot,menu,socket::mayPlace);
        if (source!=null && source.mayPickup(bot)) Clicks.move(bot,menu,source,socket,1);
    }
}
