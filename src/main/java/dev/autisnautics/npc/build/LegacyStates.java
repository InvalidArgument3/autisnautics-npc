package dev.autisnautics.npc.build;

import com.mojang.serialization.Dynamic;
import java.util.Set;
import javax.annotation.Nullable;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.util.datafix.fixes.References;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;

public final class LegacyStates {
   private static final int FROM_VERSION = 1343;
   public static final Set<String> ACCEPTED_PLUGINS = Set.of("vanillaBlocks", "blockTile", "doors", "bed", "vine", "inventory");

   private LegacyStates() {
   }

   @Nullable
   public static BlockState convert(String plugin, @Nullable String data) {
      return plugin != null && ACCEPTED_PLUGINS.contains(plugin) ? convert(data) : null;
   }

   @Nullable
   public static BlockState convert(@Nullable String data) {
      if (data == null) {
         return null;
      } else {
         String text = data.trim();
         if (!text.startsWith("JSON:")) {
            return null;
         } else {
            CompoundTag rule;
            try {
               Tag parsed = TagParser.parseTag(text.substring("JSON:".length()));
               if (!(parsed instanceof CompoundTag compound)) {
                  return null;
               }

               rule = compound;
            } catch (Exception var18) {
               return null;
            }

            if (!rule.contains("blockState", 10)) {
               return null;
            } else {
               CompoundTag old = rule.getCompound("blockState");
               String name = old.getString("blockName");
               if (!name.isEmpty() && !name.contains("%") && !name.startsWith("ancientwarfare")) {
                  ResourceLocation id = ResourceLocation.tryParse(name);
                  if (id == null) {
                     return null;
                  } else {
                     CompoundTag now = new CompoundTag();
                     now.putString("Name", name);
                     if (old.contains("properties", 10)) {
                        now.put("Properties", old.getCompound("properties").copy());
                     }

                     CompoundTag fixed;
                     try {
                        Tag updated = (Tag)DataFixers.getDataFixer()
                           .update(
                              References.BLOCK_STATE,
                              new Dynamic(NbtOps.INSTANCE, now),
                              1343,
                              SharedConstants.getCurrentVersion().getDataVersion().getVersion()
                           )
                           .getValue();
                        if (!(updated instanceof CompoundTag compound)) {
                           return null;
                        }

                        fixed = compound;
                     } catch (Exception var17) {
                        return null;
                     }

                     String fixedName = fixed.getString("Name");
                     if (!fixedName.isEmpty() && !fixedName.contains("%")) {
                        ResourceLocation fixedId = ResourceLocation.tryParse(fixedName);
                        if (fixedId != null && BuiltInRegistries.BLOCK.containsKey(fixedId)) {
                           BlockState state;
                           try {
                              state = NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), fixed);
                           } catch (Exception var16) {
                              return null;
                           }

                           if (state.isAir() && !name.equals("minecraft:air") && !name.equals("minecraft:cave_air") && !name.equals("minecraft:void_air")) {
                              return null;
                           } else {
                              if (state.getBlock() instanceof BedBlock && rule.contains("bedColor", 3)) {
                                 Block coloured = bedFor(DyeColor.byId(Math.floorMod(rule.getInt("bedColor"), 16)));
                                 BlockState swapped = coloured.defaultBlockState();

                                 for (Property<?> p : state.getValues().keySet()) {
                                    Property<?> q = swapped.getBlock().getStateDefinition().getProperty(p.getName());
                                    if (q != null) {
                                       swapped = setByName(swapped, q, state.getValue(p));
                                    }
                                 }

                                 state = swapped;
                              }

                              if (state.getBlock() instanceof LeavesBlock) {
                                 state = (BlockState)state.setValue(BlockStateProperties.PERSISTENT, true);
                              }

                              return state;
                           }
                        } else {
                           return null;
                        }
                     } else {
                        return null;
                     }
                  }
               } else {
                  return null;
               }
            }
         }
      }
   }

   private static Block bedFor(DyeColor color) {
      return switch (color) {
         case WHITE -> Blocks.WHITE_BED;
         case ORANGE -> Blocks.ORANGE_BED;
         case MAGENTA -> Blocks.MAGENTA_BED;
         case LIGHT_BLUE -> Blocks.LIGHT_BLUE_BED;
         case YELLOW -> Blocks.YELLOW_BED;
         case LIME -> Blocks.LIME_BED;
         case PINK -> Blocks.PINK_BED;
         case GRAY -> Blocks.GRAY_BED;
         case LIGHT_GRAY -> Blocks.LIGHT_GRAY_BED;
         case CYAN -> Blocks.CYAN_BED;
         case PURPLE -> Blocks.PURPLE_BED;
         case BLUE -> Blocks.BLUE_BED;
         case BROWN -> Blocks.BROWN_BED;
         case GREEN -> Blocks.GREEN_BED;
         case RED -> Blocks.RED_BED;
         case BLACK -> Blocks.BLACK_BED;
         default -> throw new MatchException(null, null);
      };
   }

   private static <T extends Comparable<T>> BlockState setByName(BlockState state, Property<T> property, Comparable<?> value) {
      try {
         if (!property.getValueClass().isInstance(value)) return state;
         return state.setValue(property, property.getValueClass().cast(value));
      } catch (IllegalArgumentException var4) {
         return state;
      }
   }
}
