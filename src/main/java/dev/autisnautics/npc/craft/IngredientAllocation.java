package dev.autisnautics.npc.craft;

import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/** Assign one unit per recipe slot. A narrower requirement can displace an
 * earlier choice if the earlier slot can use a different material. */
public final class IngredientAllocation {
    private IngredientAllocation() {}

    public static <T> int[] match(List<? extends Predicate<T>> inputs, List<T> stacks, ToIntFunction<T> count) {
        int[] source = new int[inputs.size()];
        int[] free = stacks.stream().mapToInt(count).toArray();
        Arrays.fill(source, -1);
        for (int i = 0; i < inputs.size(); i++)
            if (!assign(i, inputs, stacks, source, free, new boolean[stacks.size()])) return null;
        return source;
    }

    private static <T> boolean assign(int slot, List<? extends Predicate<T>> inputs, List<T> stacks,
                                       int[] source, int[] free, boolean[] visited) {
        for (int s = 0; s < stacks.size(); s++) {
            if (visited[s] || !inputs.get(slot).test(stacks.get(s))) continue;
            visited[s] = true;
            if (free[s] > 0) {
                free[s]--;
                source[slot] = s;
                return true;
            }
            for (int i = 0; i < source.length; i++) {
                if (source[i] == s && assign(i, inputs, stacks, source, free, visited)) {
                    source[slot] = s;
                    return true;
                }
            }
        }
        return false;
    }
}
