package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.StreetZone;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import net.minecraftforge.fml.loading.FMLPaths;

final class ZonePreferences {
   private final Path file;
   private final Map<String, Set<Integer>> disabled;

   ZonePreferences(Path file) {
      this.file = file;
      this.disabled = new TreeMap<>();
   }

   static ZonePreferences load(UUID player) throws IOException {
      return read(FMLPaths.CONFIGDIR.get().resolve("splineroads-zoning-" + player + ".txt"));
   }

   static ZonePreferences read(Path file) throws IOException {
      ZonePreferences data = new ZonePreferences(file);
      if (Files.notExists(file)) {
         return data;
      } else if (Files.size(file) > 1048576L) {
         throw new IOException("建筑预设设置过大");
      } else {
         for (String row : Files.readAllLines(file)) {
            if (!row.isBlank() && !row.startsWith("#")) {
               String[] cell = row.split(" ", 2);
               if (cell.length != 2 || !cell[0].matches("[A-Za-z0-9_]{1,32}")) {
                  throw new IOException("建筑预设设置格式有误");
               }

               try {
                  data.disabled.computeIfAbsent(cell[0], k -> new TreeSet<>()).add(Integer.valueOf(cell[1]));
               } catch (NumberFormatException var6) {
                  throw new IOException("建筑预设编号有误", var6);
               }
            }
         }

         return data;
      }
   }

   ZonePreferences copy() {
      ZonePreferences work = new ZonePreferences(this.file);
      this.disabled.forEach((name, ids) -> work.disabled.put(name, new TreeSet<>(ids)));
      return work;
   }

   private static String key(StreetZone.Use use, int civic) {
      return civic == 0 ? use.name() : "CIVIC_" + civic;
   }

   boolean enabled(StreetZone.Use use, int civic, int id) {
      return !this.disabled.getOrDefault(key(use, civic), Set.of()).contains(id);
   }

   void enable(StreetZone.Use use, int civic, int id, boolean enabled) {
      Set<Integer> ids = this.disabled.computeIfAbsent(key(use, civic), k -> new TreeSet<>());
      if (enabled) {
         ids.remove(id);
      } else {
         ids.add(id);
      }
   }

   void save() throws IOException {
      ArrayList<String> rows = new ArrayList<>();
      rows.add("# Spline Roads | disabled building presets");
      this.disabled.forEach((name, ids) -> ids.forEach(id -> rows.add(name + " " + id)));
      Files.createDirectories(this.file.getParent());
      Path temp = Files.createTempFile(this.file.getParent(), "sr-zoning-", ".tmp");

      try {
         Files.write(temp, rows);

         try {
            Files.move(temp, this.file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
         } catch (AtomicMoveNotSupportedException var7) {
            Files.move(temp, this.file, StandardCopyOption.REPLACE_EXISTING);
         }
      } finally {
         Files.deleteIfExists(temp);
      }
   }
}
