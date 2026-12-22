package dev.autisnautics.npc.skin;

/** Where signed skin textures come from. Both calls block, so never make them on the server thread. */
public interface SkinSource {
    /** A Mojang-signed "textures" property. */
    record Signed(String value, String signature) {}

    enum Reason { UNKNOWN_PLAYER, NO_SKIN, NETWORK, BUSY, BAD_LINK, BAD_IMAGE, SLOW, SERVICE }

    final class Failed extends Exception {
        public final Reason reason;

        public Failed(Reason reason) {
            this(reason, "");
        }

        public Failed(Reason reason, String detail) {
            super(detail);
            this.reason = reason;
        }
    }

    /** What the Java account of that name wears now. */
    Signed player(String name) throws Failed;

    /** The image behind an https link, turned into a signed skin. @param slim null: let the service decide. */
    Signed link(String url, Boolean slim) throws Failed;
}
