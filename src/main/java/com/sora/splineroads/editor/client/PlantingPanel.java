package com.sora.splineroads.editor.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.sora.splineroads.editor.AreaPlanting;
import com.sora.splineroads.editor.EditorNetwork;
import com.sora.splineroads.editor.GraphStorage;
import com.sora.splineroads.graph.Point3;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.phys.Vec3;

final class PlantingPanel {
   private final EditorScreen ui;
   private final List<Point3> vertices = new ArrayList<>();
   private AreaPlanting.Species species = AreaPlanting.Species.OAK;
   private String densityText = "1.25";

   private double density() {
      try {
         return Double.parseDouble(this.densityText);
      } catch (NumberFormatException var2) {
         return Double.NaN;
      }
   }

   PlantingPanel(EditorScreen ui) {
      this.ui = ui;
   }

   void clear() {
      this.vertices.clear();
   }

   void click(Vec3 p, int button) {
      if (!this.ui.busy()) {
         if (button == 1) {
            if (!this.vertices.isEmpty()) {
               this.vertices.remove(this.vertices.size() - 1);
            }
         } else if (button == 0) {
            if (p == null) {
               this.ui.setMessage("请点击已加载的地面");
               return;
            }

            if (this.vertices.size() >= 32) {
               this.ui.setMessage("已达到区域顶点上限");
               return;
            }

            this.vertices.add(new Point3(p.x, p.y, p.z));
         }

         this.ui.setMessage("左键添加顶点 · 右键撤回上一点");
         this.ui.redraw();
      }
   }

   void controls() {
      int x = this.ui.logicalWidth() - 214;

      for (AreaPlanting.Species kind : AreaPlanting.Species.values()) {
         int i = kind.ordinal();
         this.ui.control(x + i % 3 * 64, 106 + i / 3 * 29, 62, 25, kind.label, kind == this.species, () -> {
            this.species = kind;
            this.ui.redraw();
         }).active = !this.ui.busy();
      }

      EditBox field = this.ui.field(x, 194, 188, this.densityText, "每 100 平方米目标株数");
      field.setMaxLength(12);
      field.setFilter(v -> v.matches("[0-9]*([.][0-9]*)?"));
      field.setEditable(!this.ui.busy());
      this.ui.control(x, 316, 188, 26, "清除植被", false, () -> {
         CompoundTag msg = EditorNetwork.message("clearVegetation");
         ListTag points = new ListTag();
         this.vertices.forEach(p -> points.add(GraphStorage.point(p)));
         msg.put("Vertices", points);
         msg.putString("Species", this.species.name());
         this.ui.submitPlanting(msg);
      }).active = !this.ui.busy() && this.vertices.size() >= 3;
      EditorStyle.Control plant = this.ui.control(x, 352, 92, 26, "植树", true, () -> {
         CompoundTag msg = EditorNetwork.message("plantArea");
         ListTag points = new ListTag();
         this.vertices.forEach(p -> points.add(GraphStorage.point(p)));
         msg.put("Vertices", points);
         msg.putString("Species", this.species.name());
         msg.putDouble("TreesPer100", this.density());
         this.ui.submitPlanting(msg);
      });
      plant.active = !this.ui.busy() && this.vertices.size() >= 3 && AreaPlanting.validDensity(this.density());
      field.setResponder(value -> {
         this.densityText = value;
         plant.active = !this.ui.busy() && this.vertices.size() >= 3 && AreaPlanting.validDensity(this.density());
      });
      this.ui.control(x + 96, 352, 92, 26, "清空区域", false, () -> {
         this.clear();
         this.ui.redraw();
      }).active = !this.ui.busy() && !this.vertices.isEmpty();
   }

   void draw(GuiGraphics g) {
      float scale = this.ui.height / 506.0F;

      for (int i = 0; i < this.vertices.size(); i++) {
         double[] a = this.ui.project(this.vertices.get(i));
         if (a != null) {
            double[] b = this.ui.project(this.vertices.get((i + 1) % this.vertices.size()));
            int x = (int)(a[0] / scale);
            int y = (int)(a[1] / scale);
            if (b != null && this.vertices.size() > 1) {
               double dx = (b[0] - a[0]) / scale;
               double dy = (b[1] - a[1]) / scale;
               PoseStack pose = g.pose();
               pose.pushPose();
               pose.translate(x, y, 0.0F);
               pose.mulPose(Axis.ZP.rotation((float)Math.atan2(dy, dx)));
               g.fill(0, 0, (int)Math.ceil(Math.hypot(dx, dy)), 1, -10104595);
               pose.popPose();
            }

            g.fill(x - 2, y - 2, x + 3, y + 3, -10104595);
         }
      }

      int x = this.ui.logicalWidth() - 227;
      EditorStyle.box(g, x, 48, 217, this.ui.rightPanelHeight(48), -182966225, -12363423);
      EditorStyle.label(g, "区域植树", x + 13, 62, 1.5F, -1510925);
      EditorStyle.label(g, "树种", x + 13, 88, 1.1F, -5456447);
      EditorStyle.label(g, "每 100 平方米目标株数", x + 13, 172, 1.1F, -5456447);
      EditorStyle.label(g, "0.01 至 100 株，可输入小数", x + 13, 221, 1.0F, AreaPlanting.validDensity(this.density()) ? -5456447 : -31618);
      EditorStyle.fitLabel(g, "外框最多 16384 平方米，单边最多 256 米", x + 13, 239, 188, 1.0F, -5456447);
      EditorStyle.fitLabel(g, "种植上限 16384 方块，空间不足会减量", x + 13, 256, 188, 1.0F, -5456447);
      EditorStyle.fitLabel(g, "按树根位置清除选中树种，含界外树冠", x + 13, 297, 188, 1.0F, -5456447);
      EditorStyle.fitLabel(g, "已绘制 " + this.vertices.size() + " 个顶点 · 清除全部" + this.species.label, x + 13, 277, 188, 1.1F, -1510925);
   }
}
