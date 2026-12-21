package dev.autisnautics.npc.llm;

import java.util.Locale;

/** Stable, relative fixtures shared by the prompt and the offline GameTests. */
public enum TrialScene {
    BENCH("Flat stone floor."),
    WORKSHOP("Powered Create press above depot at -3,0,0 and heated mixer above basin at 3,1,3. Motor speed varies between trials."),
    QUARRY("Stone terraces to the west. Oak logs at -5,2,0 and -5,3,0, exposed iron ore at -4,1,1. Stair approach varies north or south.");

    public final String description;
    TrialScene(String description) { this.description=description; }
    public String id() { return name().toLowerCase(Locale.ROOT); }
    public static TrialScene parse(String id) { return valueOf(id.toUpperCase(Locale.ROOT)); }
}
