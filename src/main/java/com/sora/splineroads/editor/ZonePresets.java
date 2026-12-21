package com.sora.splineroads.editor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;

public record ZonePresets(Set<Integer> disabled, List<Integer> custom) {
   public static final ZonePresets ALL = new ZonePresets(Set.of(), List.of());

   public ZonePresets(Set<Integer> disabled, List<Integer> custom) {
      disabled = Set.copyOf(disabled);
      custom = List.copyOf(custom);
      if (disabled.size() <= 128
         && custom.size() <= 256
         && !disabled.stream().anyMatch(i -> i < 0)
         && !custom.stream().anyMatch(i -> i >= -1)
         && new HashSet<>(custom).size() == custom.size()) {
         this.disabled = disabled;
         this.custom = custom;
      } else {
         throw new IllegalArgumentException("预设建筑列表无效");
      }
   }

   public boolean enabled(int variant) {
      return variant < 0 ? this.custom.contains(variant) : !this.disabled.contains(variant);
   }

   public boolean unrestricted() {
      return this.disabled.isEmpty() && this.custom.isEmpty();
   }

   public static List<Integer> builtins(StreetZone.Use use, int civic) {
      ArrayList<Integer> ids = new ArrayList<>();
      if (civic == 0) {
         for (int i = 0; i < ZoneBuildings.selectionCount(use); i++) {
            ids.add(i);
         }
      } else {
         for (int size = 1; size <= 3; size++) {
            for (int model = 1; model <= (civic >= 6 ? 4 : 6); model++) {
               ids.add(civic >= 6 ? HubBuildings.code(civic, size, model) : ZoneCivic.code(civic, size, model));
            }
         }
      }

      return List.copyOf(ids);
   }

   public static String name(StreetZone.Use use, int id) {
      if (HubBuildings.isHub(id)) {
         return HubBuildings.family(id);
      } else {
         return id >= 100 ? ZoneCivic.family(id) : ZoneBuildings.family(use, id);
      }
   }

   public void write(CompoundTag tag) {
      if (!this.disabled.isEmpty()) {
         tag.putIntArray("ZoneOff", this.disabled.stream().mapToInt(i -> i).sorted().toArray());
      }

      if (!this.custom.isEmpty()) {
         tag.putIntArray("CustomPreset", this.custom.stream().mapToInt(i -> i).toArray());
      }
   }

   static ZonePresets read(CompoundTag tag) {
      if (!tag.contains("ZoneOff") && !tag.contains("CustomPreset")) {
         return ALL;
      } else if ((!tag.contains("ZoneOff") || tag.contains("ZoneOff", 11)) && (!tag.contains("CustomPreset") || tag.contains("CustomPreset", 11))) {
         int[] off = tag.getIntArray("ZoneOff");
         int[] on = tag.getIntArray("CustomPreset");
         if (off.length <= 128 && on.length <= 256) {
            return new ZonePresets(new HashSet<>(Arrays.stream(off).boxed().toList()), Arrays.stream(on).boxed().toList());
         } else {
            throw new IllegalArgumentException("预设建筑过多");
         }
      } else {
         throw new IllegalArgumentException("无法读取建筑预设");
      }
   }

   void authorize(ServerPlayer player, StreetZone.Request request) {
      if (!this.disabled.isEmpty() && !builtins(request.use(), request.civic()).containsAll(this.disabled)) {
         throw new IllegalArgumentException("用地与所选预设不匹配");
      } else if (!this.custom.isEmpty()) {
         if (request.civic() == 0 && !request.estate() && request.use() != StreetZone.Use.FARM && request.style() == 0) {
            HashSet<Integer> valid = new HashSet<>();

            for (CustomBuildings.Entry entry : CustomBuildings.forPlayer(player)) {
               if (entry.use() == request.use()) {
                  valid.add(entry.variant());
               }
            }

            if (!valid.containsAll(this.custom)) {
               throw new IllegalArgumentException("自定义预设已变更或没有权限，请刷新预设");
            }
         } else {
            throw new IllegalArgumentException("自定义预设请使用单栋混合风格");
         }
      }
   }
}
