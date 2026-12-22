package dev.autisnautics.npc.llm;

/** All that is ever told about the key: whether there is one, and for which host. */
public enum KeyState {
    NONE, UNBOUND, THIS_HOST, OTHER_HOST
}
