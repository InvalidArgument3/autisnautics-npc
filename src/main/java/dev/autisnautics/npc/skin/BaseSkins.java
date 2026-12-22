package dev.autisnautics.npc.skin;

import java.util.List;
import java.util.Locale;

/**
 * The nine skins vanilla ships, in both arm widths. A choice travels as "slim/alex" or "wide/steve" in the
 * profile; each client draws it from its own copy of the game, so nothing is downloaded or signed.
 */
public final class BaseSkins {
    public static final List<String> NAMES =
        List.of("steve", "alex", "ari", "efe", "kai", "makena", "noor", "sunny", "zuri");

    private BaseSkins() {}

    /** @param model "classic", "slim" or null for the usual one (slim for alex, classic for the rest). */
    public static String id(String name, String model) {
        String skin = name.toLowerCase(Locale.ROOT);
        if (!NAMES.contains(skin)) throw new IllegalArgumentException("skin " + name);
        boolean slim = model == null ? skin.equals("alex") : model.equals("slim");
        return (slim ? "slim/" : "wide/") + skin;
    }

    /** Whether a profile value names a skin this version can draw. */
    public static boolean valid(String id) {
        if (id == null) return false;
        int slash = id.indexOf('/');
        if (slash < 0) return false;
        String arms = id.substring(0, slash);
        return (arms.equals("slim") || arms.equals("wide")) && NAMES.contains(id.substring(slash + 1));
    }
}
