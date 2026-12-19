package dev.autisnautics.npc.build;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Map.Entry;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;
import javax.annotation.Nullable;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.loading.FMLPaths;

public final class TemplateStore {
   private static final Pattern NAME = Pattern.compile("[a-z0-9_-]+");
   private static final ExecutorService THREAD = Executors.newSingleThreadExecutor(r -> {
      Thread t = new Thread(r, "npc-templates");
      t.setDaemon(true);
      return t;
   });
   private static final ConcurrentHashMap<String, CompletableFuture<TemplateStore.Loaded>> CACHE = new ConcurrentHashMap<>();

   private TemplateStore() {
   }

   public static boolean validName(String name) {
      return name != null && NAME.matcher(name).matches();
   }

   public static CompletableFuture<TemplateStore.Loaded> load(String name) {
      if (!validName(name)) {
         return CompletableFuture.completedFuture(new TemplateStore.Loaded(null, Map.of(), "bad name"));
      } else {
         String key = name.equals("shelter") ? "hut" : name;
         return CACHE.computeIfAbsent(key, n -> CompletableFuture.supplyAsync(() -> read(n), THREAD));
      }
   }

   private static TemplateStore.Loaded read(String name) {
      Path planted = FMLPaths.CONFIGDIR.get().resolve("autisnautics_npc").resolve("buildings").resolve(name + ".aws");

      try {
         if (Files.isRegularFile(planted)) {
            TemplateStore.Loaded var13;
            try (BufferedReader in = lenient(planted)) {
               var13 = convert(AwsReader.read(in));
            }

            return var13;
         } else {
            InputStream jar = TemplateStore.class.getResourceAsStream("/data/autisnautics_npc/npc_buildings/" + name + ".aws");
            if (jar == null) {
               return new TemplateStore.Loaded(null, Map.of(), "no such template");
            } else {
               TemplateStore.Loaded var4;
               try (BufferedReader in = lenient(jar)) {
                  var4 = convert(AwsReader.read(in));
               }

               return var4;
            }
         }
      } catch (IOException var10) {
         return new TemplateStore.Loaded(null, Map.of(), var10.getMessage());
      } catch (RuntimeException var11) {
         return new TemplateStore.Loaded(null, Map.of(), String.valueOf(var11));
      }
   }

   private static BufferedReader lenient(Path file) throws IOException {
      return new BufferedReader(new InputStreamReader(Files.newInputStream(file), StandardCharsets.ISO_8859_1));
   }

   private static BufferedReader lenient(InputStream in) {
      return new BufferedReader(new InputStreamReader(in, StandardCharsets.ISO_8859_1));
   }

   private static TemplateStore.Loaded convert(Template template) {
      Map<Integer, BlockState> byRule = new HashMap<>();

      for (Entry<Integer, Template.Rule> e : template.rules().entrySet()) {
         BlockState state = LegacyStates.convert(e.getValue().plugin(), e.getValue().data());
         if (state != null) {
            byRule.put(e.getKey(), state);
         }
      }

      return new TemplateStore.Loaded(template, byRule, null);
   }

   public static record Loaded(@Nullable Template template, Map<Integer, BlockState> byRule, @Nullable String error) {
   }
}
