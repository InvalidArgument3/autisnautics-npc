package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.NpcMod;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.Method;

/**
 * Optional Patchouli integration via reflection so standalone builds need no Patchouli jar.
 */
public final class PatchouliGuide {
    public static final ResourceLocation BOOK_ID = ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "field_manual");

    private static Method getApi;
    private static Method getBookStack;

    private PatchouliGuide() {}

    static void init() throws ReflectiveOperationException {
        Class<?> apiClass = Class.forName("vazkii.patchouli.api.PatchouliAPI");
        Method apiGetter = apiClass.getMethod("get");
        Method stackGetter = apiGetter.getReturnType().getMethod("getBookStack", ResourceLocation.class);
        getApi = apiGetter;
        getBookStack = stackGetter;
    }

    public static boolean available() {
        return getApi != null && getBookStack != null;
    }

    public static ItemStack bookStack() {
        if (!available()) return ItemStack.EMPTY;
        return Compat.attempt("Patchouli", ItemStack.EMPTY, () -> {
            Object api = getApi.invoke(null);
            if (api == null) return ItemStack.EMPTY;
            Object out = getBookStack.invoke(api, BOOK_ID);
            return out instanceof ItemStack stack && !stack.isEmpty() ? stack.copy() : ItemStack.EMPTY;
        });
    }
}
