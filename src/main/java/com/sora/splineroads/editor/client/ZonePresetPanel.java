package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.CustomBuildings;
import com.sora.splineroads.editor.StreetZone;
import com.sora.splineroads.editor.ZonePresets;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

final class ZonePresetPanel {
   private final EditorScreen ui;
   private final ZonePanel owner;
   private ZonePreferences profile;
   private ZonePreferences edit;
   private CustomBuildingPanel capture;
   private StreetZone.Use use;
   private int civic;
   private int page;
   private int enabled;
   private int pages;
   private List<ZonePresetPanel.Item> items = List.of();
   private static final int ROWS = 8;
   private static final String[] SCALE = new String[]{"小", "中", "大"};

   ZonePresetPanel(EditorScreen ui, ZonePanel owner) {
      this.ui = ui;
      this.owner = owner;
   }

   void enter() {
      try {
         this.profile = ZonePreferences.load(Minecraft.getInstance().player.getUUID());
      } catch (IOException var2) {
         this.profile = null;
         this.ui.setMessage("无法读取本机建筑预设，请检查 config 中的 splineroads-zoning 文件");
      }

      CustomBuildingPanel.refresh();
   }

   void open(StreetZone.Use use, int civic) {
      if (this.profile == null) {
         this.enter();
         if (this.profile == null) {
            return;
         }
      }

      this.use = use;
      this.civic = civic;
      this.edit = this.profile.copy();
      this.page = 0;
      CustomBuildingPanel.refresh();
      this.ui.setMessage("选择需要的款式，保存后用于当前用地。全关会停止该类生成");
      this.ui.redraw();
   }

   boolean active() {
      return this.edit != null;
   }

   void clear() {
      this.edit = null;
      this.capture = null;
      this.items = List.of();
   }

   void pick(double x, double y) {
      if (this.capture != null) {
         this.capture.pick(x, y);
      }
   }

   boolean movingCorner() {
      return this.capture != null && this.capture.moving();
   }

   void moveCorner(double x, double y, boolean inside, boolean release) {
      this.capture.move(x, y, inside, release);
   }

   void escape() {
      if (this.capture == null || !this.capture.cancelPick()) {
         if (this.capture != null) {
            this.capture = null;
         } else {
            this.clear();
            this.ui.setMessage("已取消预设选择");
         }

         this.ui.redraw();
      }
   }

   private void apply() {
      try {
         this.edit.save();
      } catch (IOException var2) {
         this.ui.setMessage("保存失败，请检查 config 文件夹的写入权限");
         return;
      }

      this.profile = this.edit;
      this.clear();
      this.owner.applyPresets(this.use, this.civic, this.enabled);
   }

   private void change(StreetZone.Use use, int civic) {
      this.use = use;
      this.civic = civic;
      this.page = 0;
      this.ui.redraw();
   }

   private void toggleAll(boolean on) {
      for (ZonePresetPanel.Item item : this.items) {
         this.edit.enable(this.use, this.civic, item.id, on);
      }

      this.ui.redraw();
   }

   private void capture() {
      this.capture = new CustomBuildingPanel(this.ui, this.use, this::escape, id -> {
         if (this.edit != null) {
            this.edit.enable(this.use, 0, id, true);
            this.capture = null;
            this.page = 0;
            this.ui.setMessage("已录入建筑。保存选择后将按原尺寸用于混合风格的单栋地块");
            this.ui.redraw();
         }
      });
      this.ui.redraw();
   }

   boolean enabled(StreetZone.Use use, int civic, int id) {
      return this.profile != null && this.profile.enabled(use, civic, id);
   }

   private static boolean supports(StreetZone.Use use, int civic) {
      return civic == 0 && use != StreetZone.Use.FARM;
   }

   ZonePresets selection(StreetZone.Use use, int civic, boolean enclosed, int style) {
      if (this.profile == null) {
         throw new IllegalArgumentException("未读到建筑预设设置，请重新打开划区");
      } else {
         HashSet<Integer> disabled = new HashSet<>();
         List<Integer> builtin = ZonePresets.builtins(use, civic);

         for (int id : builtin) {
            if (!this.profile.enabled(use, civic, id)) {
               disabled.add(id);
            }
         }

         ArrayList<Integer> custom = new ArrayList<>();
         if (supports(use, civic) && !enclosed && style == 0) {
            if (!CustomBuildingPanel.ready()) {
               throw new IllegalArgumentException("正在读取自定义预设，请稍后重新预览");
            }

            for (CustomBuildings.Entry entry : CustomBuildings.entries()) {
               if (entry.use() == use && this.profile.enabled(use, civic, entry.variant())) {
                  custom.add(entry.variant());
               }
            }
         }

         if (disabled.size() == builtin.size() && custom.isEmpty()) {
            throw new IllegalArgumentException(!supports(use, civic) || !enclosed && style == 0 ? "该用地的建筑预设已全关，请至少开启一款再预览" : "当前条件没有启用的预设，自定义建筑需要单栋和混合风格");
         } else {
            return new ZonePresets(disabled, custom);
         }
      }
   }

   private void populate() {
      ArrayList<ZonePresetPanel.Item> list = new ArrayList<>();
      if (supports(this.use, this.civic)) {
         HashMap<String, Integer> names = new HashMap<>();

         for (CustomBuildings.Entry e : CustomBuildings.entries()) {
            if (e.use() == this.use) {
               names.merge(e.name(), 1, Integer::sum);
            }
         }

         for (CustomBuildings.Entry ex : CustomBuildings.entries()) {
            if (ex.use() == this.use) {
               String prefix = names.get(ex.name()) > 1 ? "#" + Integer.toUnsignedString(ex.variant(), 36) + " " : "";
               list.add(new ZonePresetPanel.Item(ex.variant(), "自建 " + prefix + ex.name() + " · " + ex.width() + "×" + ex.depth()));
            }
         }
      }

      int index = 0;

      for (int id : ZonePresets.builtins(this.use, this.civic)) {
         String label = ZonePresets.name(this.use, id);
         if (this.civic > 0) {
            int count = this.civic >= 6 ? 4 : 6;
            label = SCALE[index / count] + " " + (char)(65 + index % count) + "  " + label;
         }

         list.add(new ZonePresetPanel.Item(id, label));
         index++;
      }

      this.items = List.copyOf(list);
      this.enabled = 0;

      for (ZonePresetPanel.Item item : this.items) {
         if (this.edit.enabled(this.use, this.civic, item.id)) {
            this.enabled++;
         }
      }

      this.pages = (this.items.size() + 8 - 1) / 8;
      this.page = Math.min(this.page, this.pages - 1);
   }

   private void group(int x, int y, int width, String title, boolean selected, Runnable click) {
      this.ui.control(x, y, width, 21, title, selected, click);
   }

   void controls() {
      if (this.capture != null) {
         this.capture.controls();
      } else {
         this.populate();
         int x = this.ui.logicalWidth() - 214;
         this.group(x, 81, 92, "用地", this.civic == 0, () -> this.change(this.use, 0));
         this.group(x + 96, 81, 92, "特殊建筑", this.civic > 0, () -> this.change(this.use, Math.max(1, this.civic)));

         for (int i = 0; i < 7; i++) {
            int step = i < 4 ? 48 : 64;
            int index = i < 4 ? i : i - 4;
            int j = i + 1;
            StreetZone.Use choice = StreetZone.Use.values()[i];
            this.group(
               x + step * index,
               i < 4 ? 106 : 131,
               step - 4,
               this.civic == 0 ? choice.label : ZonePanel.CIVIC.get(j),
               this.civic == 0 ? choice == this.use : this.civic == j,
               () -> this.change(this.civic == 0 ? choice : this.use, this.civic == 0 ? 0 : j)
            );
         }

         boolean ready = !supports(this.use, this.civic) || CustomBuildingPanel.ready();
         this.ui.control(x, 156, 49, 21, "全开", false, () -> this.toggleAll(true)).active = ready;
         this.ui.control(x + 53, 156, 49, 21, "全关", false, () -> this.toggleAll(false)).active = ready;
         if (supports(this.use, this.civic)) {
            this.ui.control(x + 106, 156, 82, 21, CustomBuildings.writable() ? "录入建筑" : "共享只读", false, this::capture).active = ready && CustomBuildings.writable();
         }

         for (int i = 0; i < 8 && i + this.page * 8 < this.items.size(); i++) {
            ZonePresetPanel.Item item = this.items.get(i + this.page * 8);
            boolean on = this.edit.enabled(this.use, this.civic, item.id);
            this.ui.control(x, 182 + i * 23, 188, 20, (on ? "开  " : "关  ") + item.label, on, () -> {
               this.edit.enable(this.use, this.civic, item.id, !on);
               this.ui.redraw();
            }).alignLeft();
         }

         this.ui.control(x, 368, 66, 21, "上一页", false, () -> {
            this.page--;
            this.ui.redraw();
         }).active = this.page > 0;
         this.ui.control(x + 122, 368, 66, 21, "下一页", false, () -> {
            this.page++;
            this.ui.redraw();
         }).active = this.page + 1 < this.pages;
         this.ui.control(x, 414, 64, 27, "取消", false, this::escape);
         this.ui.control(x + 68, 414, 120, 27, "保存选择", true, this::apply).active = ready;
      }
   }

   void draw(GuiGraphics g, int mx, int my) {
      if (this.capture != null) {
         this.capture.draw(g, mx, my);
      } else {
         int x = this.ui.logicalWidth() - 214;
         EditorStyle.fitLabel(g, "建筑预设  ·  只影响新的划区  ·  全开和全关作用于当前类别的全部页", 193, 12, this.ui.logicalWidth() - 244, 1.12F, -1510925);
         EditorStyle.box(g, x - 13, 48, 217, this.ui.rightPanelHeight(48), -182966225, -12363423);
         EditorStyle.label(g, "建筑预设", x, 58, 1.36F, -1510925);
         EditorStyle.fitLabel(g, "启用 " + this.enabled + " / " + this.items.size(), x + 89, 60, 98, 1.18F, this.enabled > 0 ? -10104595 : -20092);
         EditorStyle.fitLabel(g, this.page + 1 + " / " + this.pages, x + 77, 373, 41, 1.12F, -1510925);
         if (!supports(this.use, this.civic)) {
            EditorStyle.fitLabel(g, "内置款式", x + 112, 161, 74, 1.1F, -5456447);
         }

         boolean loading = supports(this.use, this.civic) && !CustomBuildingPanel.ready();
         String hint = loading ? "正在同步建筑预设" : (this.enabled == 0 ? "全部关闭 · 暂停生成" : (supports(this.use, this.civic) ? "自建用于混合单栋 · 保留原尺寸" : "保存后用于新选区，不改已建建筑"));
         EditorStyle.fitLabel(g, hint, x, 395, 188, 1.02F, this.enabled == 0 ? -20092 : -5456447);
      }
   }

   private record Item(int id, String label) {
   }
}
