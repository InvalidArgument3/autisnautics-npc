package dev.autisnautics.npc.build;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class AwsReader {
   public static final int MAX_SIDE = 128;
   public static final int MAX_CELLS = 500000;
   public static final int MAX_RULES = 2000;
   public static final int MAX_BYTES = 4194304;

   private AwsReader() {
   }

   public static Template read(BufferedReader in) throws IOException {
      AwsReader.Lines lines = new AwsReader.Lines(in);
      String name = null;
      String version = null;
      int[] size = null;
      int[] offset = null;
      short[] cells = null;
      Map<Integer, Template.Rule> rules = new LinkedHashMap<>();
      boolean[] writtenLayer = null;

      String line;
      while ((line = lines.next()) != null) {
         if (!line.isBlank() && !line.startsWith("#")) {
            if (line.startsWith("header:")) {
               for (String l : until(lines, "endheader")) {
                  if (l.startsWith("version=")) {
                     version = l.substring("version=".length()).trim();
                  } else if (l.startsWith("name=")) {
                     name = l.substring("name=".length()).trim();
                  } else if (l.startsWith("size=")) {
                     size = ints(lines, l.substring("size=".length()), "size");
                  } else if (l.startsWith("offset=")) {
                     offset = ints(lines, l.substring("offset=".length()), "offset");
                  } else if (!l.isBlank() && !l.startsWith("#") && !l.startsWith("mods=")) {
                     throw lines.error("unknown header line: " + l);
                  }
               }

               if (version != null && !version.isEmpty()) {
                  if (name != null && !name.isEmpty()) {
                     if (size == null) {
                        throw lines.error("header is missing size");
                     }

                     if (offset == null) {
                        throw lines.error("header is missing offset");
                     }

                     for (int side : size) {
                        if (side < 1 || side > 128) {
                           throw lines.error("size side " + side + " is outside 1..128");
                        }
                     }

                     long total = (long)size[0] * (long)size[1] * (long)size[2];
                     if (total > 500000L) {
                        throw lines.error("size makes " + total + " cells, over the 500000 limit");
                     }

                     cells = new short[(int)total];
                     writtenLayer = new boolean[size[1]];
                     continue;
                  }

                  throw lines.error("header is missing name");
               }

               throw lines.error("header is missing version");
            } else if (line.startsWith("rule:")) {
               if (rules.size() >= 2000) {
                  throw lines.error("more than 2000 rules");
               }

               readRule(lines, rules);
            } else if (line.startsWith("layer:")) {
               if (cells == null) {
                  throw lines.error("layer before header");
               }

               readLayer(lines, line, size, cells, writtenLayer);
            } else {
               if (!isSection(line)) {
                  throw lines.error("unexpected line outside a section: " + line);
               }

               String word = line.substring(0, line.indexOf(58));
               until(lines, "end" + word);
            }
         }
      }

      if (cells == null) {
         throw lines.error("template has no header section");
      } else {
         return new Template(name, size[0], size[1], size[2], offset[0], offset[1], offset[2], cells, rules);
      }
   }

   private static boolean isSection(String line) {
      int colon = line.indexOf(58);
      if (colon < 1) {
         return false;
      } else {
         for (int i = 0; i < colon; i++) {
            if (!Character.isLetter(line.charAt(i))) {
               return false;
            }
         }

         return true;
      }
   }

   private static List<String> until(AwsReader.Lines lines, String end) throws IOException {
      List<String> out = new ArrayList<>();

      String line;
      while ((line = lines.next()) != null) {
         if (line.startsWith(":" + end)) {
            return out;
         }

         out.add(line);
      }

      throw lines.error("section ended by end of file, expected :" + end);
   }

   private static int[] ints(AwsReader.Lines lines, String text, String what) throws IOException {
      String[] parts = text.trim().split(",");
      if (parts.length != 3) {
         throw lines.error(what + " needs 3 numbers, got: " + text.trim());
      } else {
         int[] out = new int[3];

         for (int i = 0; i < 3; i++) {
            try {
               out[i] = Integer.parseInt(parts[i].trim());
            } catch (NumberFormatException var7) {
               throw lines.error(what + " is not a number: " + parts[i].trim());
            }
         }

         return out;
      }
   }

   private static void readRule(AwsReader.Lines lines, Map<Integer, Template.Rule> rules) throws IOException {
      String plugin = null;
      String data = null;
      Integer number = null;

      String line;
      while ((line = lines.next()) != null && !line.startsWith(":endrule")) {
         if (line.startsWith("plugin=")) {
            plugin = line.substring("plugin=".length()).trim();
         } else if (line.startsWith("number=")) {
            try {
               number = Integer.parseInt(line.substring("number=".length()).trim());
            } catch (NumberFormatException var7) {
               throw lines.error("rule number is not a number: " + line.substring("number=".length()).trim());
            }

            if (number < 0) {
               throw lines.error("rule number is negative: " + number);
            }
         } else if (line.startsWith("data:")) {
            List<String> body = until(lines, "enddata");
            data = String.join("\n", body);
         } else if (!line.isBlank() && !line.startsWith("#")) {
            throw lines.error("unknown rule line: " + line);
         }
      }

      if (line == null) {
         throw lines.error("rule ended by end of file, expected :endrule");
      } else if (plugin == null || plugin.isEmpty()) {
         throw lines.error("rule is missing plugin");
      } else if (number == null) {
         throw lines.error("rule is missing number");
      } else if (data == null) {
         throw lines.error("rule " + number + " is missing data");
      } else if (rules.putIfAbsent(number, new Template.Rule(plugin, data)) != null) {
         throw lines.error("duplicate rule number " + number);
      }
   }

   private static void readLayer(AwsReader.Lines lines, String header, int[] size, short[] cells, boolean[] written) throws IOException {
      int sx = size[0];
      int sy = size[1];
      int sz = size[2];
      String range = header.substring("layer:".length()).trim();
      String[] parts = range.split("-", -1);
      if (parts.length > 2) {
         throw lines.error("bad layer range: " + range);
      } else {
         int min;
         int max;
         try {
            min = Integer.parseInt(parts[0].trim());
            max = parts.length == 2 ? Integer.parseInt(parts[1].trim()) : min;
         } catch (NumberFormatException var17) {
            throw lines.error("layer is not a number: " + range);
         }

         if (min >= 0 && max >= min && max < sy) {
            for (int y = min; y <= max; y++) {
               if (written[y]) {
                  throw lines.error("layer " + y + " is written twice");
               }
            }

            List<short[]> rows = new ArrayList<>();

            String line;
            while ((line = lines.next()) != null && !line.startsWith(":endlayer")) {
               if (!line.isBlank() && !line.startsWith("#")) {
                  for (short[] row : expandRow(lines, line, sx, sz - rows.size())) {
                     rows.add(row);
                  }

                  if (rows.size() > sz) {
                     throw lines.error("layer has more than " + sz + " rows");
                  }
               }
            }

            if (line == null) {
               throw lines.error("layer ended by end of file, expected :endlayer");
            } else if (rows.size() != sz) {
               throw lines.error("layer " + range + " has " + rows.size() + " rows, expected " + sz);
            } else {
               for (int yx = min; yx <= max; yx++) {
                  for (int z = 0; z < sz; z++) {
                     short[] row = rows.get(z);
                     System.arraycopy(row, 0, cells, yx * sx * sz + z * sx, sx);
                  }

                  written[yx] = true;
               }
            }
         } else {
            throw lines.error("layer " + range + " is outside the template height " + sy);
         }
      }
   }

   private static List<short[]> expandRow(AwsReader.Lines lines, String line, int sx, int remainingRows) throws IOException {
      String row = line.trim();
      int repeat = 1;
      int x = row.indexOf(120);
      if (x >= 0) {
         try {
            repeat = Integer.parseInt(row.substring(0, x).trim());
         } catch (NumberFormatException var18) {
            throw lines.error("bad row repeat in: " + row);
         }

         if (repeat < 1) {
            throw lines.error("row repeat is under 1 in: " + row);
         }

         row = row.substring(x + 1);
      }

      if (repeat > remainingRows) {
         throw lines.error("row repeat exceeds remaining layer height");
      }

      List<Short> ids = new ArrayList<>();

      for (String entry : row.split(",", -1)) {
         String e = entry.trim();
         String[] def = e.split("\\|", -1);
         if (def.length > 2 || def[0].isBlank()) {
            throw lines.error("bad cell entry '" + e + "' in row: " + row);
         }

         int count = 1;
         if (def.length == 2) {
            try {
               count = Integer.parseInt(def[1].trim());
            } catch (NumberFormatException var17) {
               throw lines.error("cell count is not a number in entry: " + e);
            }

            if (count < 1) {
               throw lines.error("cell count is under 1 in entry: " + e);
            }
         }

         short id;
         try {
            id = Short.parseShort(def[0].trim());
         } catch (NumberFormatException var16) {
            throw lines.error("cell id is not a number in entry: " + e);
         }

         if (id < 0) {
            throw lines.error("cell id is negative in entry: " + e);
         }

         if (count > sx - ids.size()) {
            throw lines.error("row is longer than " + sx + " cells: " + line.trim());
         }
         for (int i = 0; i < count; i++) {
            ids.add(id);
         }
      }

      if (ids.size() != sx) {
         throw lines.error("row has " + ids.size() + " cells, expected " + sx + ": " + line.trim());
      } else {
         short[] arr = new short[sx];

         for (int i = 0; i < sx; i++) {
            arr[i] = ids.get(i);
         }

         List<short[]> out = new ArrayList<>(repeat);

         for (int i = 0; i < repeat; i++) {
            out.add(arr);
         }

         return out;
      }
   }

   private static final class Lines {
      private final BufferedReader in;
      private int number;
      private int bytes;
      private String peeked;
      private boolean hasPeeked;

      Lines(BufferedReader in) {
         this.in = in;
      }

      String next() throws IOException {
         if (this.hasPeeked) {
            this.hasPeeked = false;
            return this.peeked;
         } else {
            return this.read();
         }
      }

      String peek() throws IOException {
         if (!this.hasPeeked) {
            this.peeked = this.read();
            this.hasPeeked = true;
         }

         return this.peeked;
      }

      private String read() throws IOException {
         String line = this.in.readLine();
         if (line == null) {
            return null;
         } else {
            this.number++;
            this.bytes = this.bytes + line.length() + 1;
            if (this.bytes > 4194304) {
               throw this.error("template is over the 4 MB limit");
            } else {
               return line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
            }
         }
      }

      IOException error(String what) {
         return new IOException("line " + Math.max(1, this.number) + ": " + what);
      }

      int number() {
         return this.number;
      }
   }
}
