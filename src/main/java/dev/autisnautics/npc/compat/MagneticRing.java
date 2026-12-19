package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import java.lang.reflect.Method;
import java.util.function.Supplier;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.attachment.AttachmentType;

/** Enigmatic Legacy Plus stores the magnetic switch on the player, not the ring. */
public final class MagneticRing {
    private static Supplier<AttachmentType<Object>> attachment;
    private static Method enabled, toggle;

    @SuppressWarnings("unchecked")
    static void init() throws ReflectiveOperationException {
        var data = Class.forName("auviotre.enigmatic.legacy.contents.attachement.EnigmaticData");
        enabled = data.getMethod("isMagnetRingEnable");
        toggle = data.getMethod("toggleMagnetRingEffect");
        attachment = (Supplier<AttachmentType<Object>>)Class.forName("auviotre.enigmatic.legacy.registries.EnigmaticAttachments")
            .getField("ENIGMATIC_DATA").get(null);
    }

    static boolean matches(ItemStack item) {
        return attachment != null && net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item.getItem())
            .toString().equals("enigmaticlegacyplus:magnet_ring");
    }

    static String activate(BotPlayer bot,boolean toggleExisting) {
        return Compat.attempt("Magnetic Ring","Magnetic Ring unavailable.",() -> {
            var data = bot.getData(attachment);
            if (toggleExisting || !(boolean)enabled.invoke(data)) toggle.invoke(data);
            return ((boolean)enabled.invoke(data) ? "Enabled " : "Disabled ") + "Magnetic Ring";
        });
    }
}
