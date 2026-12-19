package dev.autisnautics.npc.build;

import java.util.Map;

public record Template(String name, int sx, int sy, int sz, int ox, int oy, int oz, short[] cells, Map<Integer, Template.Rule> rules) {
   public int index(int x, int y, int z) {
      return y * this.sx * this.sz + z * this.sx + x;
   }

   public static record Rule(String plugin, String data) {
   }
}
