package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.CustomBuildings;
import com.sora.splineroads.editor.EditorNetwork;
import com.sora.splineroads.editor.StreetZone;
import com.sora.splineroads.graph.Point3;
import java.util.function.IntConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;

final class CustomBuildingPanel {
   private final EditorScreen ui;
   private final StreetZone.Use use;
   private final Runnable back;
   private final IntConsumer saved;
   private Direction front = Direction.NORTH;
   private int picking;
   private EditBox floor, roof;
   private Drag drag;
   private record Handle(boolean top, BlockPos pos, double x, double y, int u, int v, int label) {
      boolean hits(double mx, double my) {
         return Math.abs(mx-u) <= 6 && Math.abs(my-v) <= 6
            || mx >= label && mx < label+27 && Math.abs(my-v) <= 8;
      }
   }
   // The axis and grab offset belong to the press, even if Ctrl is released before the mouse.
   private record Drag(Handle h, String original, double x, double y, boolean vertical,
                       double unitsPerPixel, Vec3 levelRight) {}
   private String a = "";
   private String b = "";
   private String name = "";
   private static CustomBuildingPanel pending;
   private static boolean synced;
   private static long counter;
   private long request;

   CustomBuildingPanel(EditorScreen ui, StreetZone.Use use, Runnable back, IntConsumer saved) {
      this.ui = ui;
      this.use = use;
      this.back = back;
      this.saved = saved;
   }

   static void leaveWorld() {
      pending = null;
      synced = false;
      CustomBuildings.clearClient();
   }

   static boolean ready() {
      return synced;
   }

   static void refresh() {
      CompoundTag msg = EditorNetwork.message("customList");
      CustomBuildings.requestCatalog(msg);
      EditorNetwork.send(msg);
   }

   static void receive(CompoundTag t) {
      Screen screen = Minecraft.getInstance().screen;
      try{
         t=CustomBuildings.complete(t);
         if(t==null)return;
      }catch(RuntimeException incomplete){
         CustomBuildings.clearClient();synced=false;pending=null;
         if(screen instanceof EditorScreen open){open.setMessage("建筑库同步未完成，请重新打开建筑预设");open.redraw();}
         return;
      }
      CustomBuildingPanel target = pending;
      boolean reply = target != null && target.request == t.getLong("Request");
      if (reply) {
         pending = null;
      }

      String message = t.getString("Text");
      boolean failed = t.getBoolean("Error");
      if (!failed) {
         try {
            CustomBuildings.receive(t);
            synced = true;
         } catch (RuntimeException var7) {
            CustomBuildings.clearClient();
            synced = false;
            failed = true;
            message = "自建预设无法载入，请检查方块版本";
         }
      }

      if (screen instanceof EditorScreen open && open.zoning()) {
         if (reply && target.ui == open && !failed && t.contains("Added")) {
            target.saved.accept(t.getInt("Added"));
         }

         if (!message.isEmpty()) {
            open.setMessage(message);
         }

         if (reply || t.contains("Catalog") || t.contains("CanStore")) {
            open.redraw();
         }
      }
   }

   private static int[] pos(String raw) {
      String[] coords = raw.strip().split("[,，\\s]+");
      if (coords.length != 3) {
         throw new NumberFormatException();
      } else {
         return new int[]{Integer.parseInt(coords[0]), Integer.parseInt(coords[1]), Integer.parseInt(coords[2])};
      }
   }

   private void choose(int corner) {
      this.picking = this.picking == corner ? 0 : corner;
      this.ui.setMessage(this.picking == 0 ? "已取消点选" : (this.picking == 1 ? "左键点击地板角方块 · Esc 取消" : "左键点击屋顶对角方块 · Esc 取消"));
      this.ui.redraw();
   }

   boolean cancelPick() {
      if (drag != null) {
         (drag.h.top ? roof : floor).setValue(drag.original);
         drag = null;
         ui.setMessage("已取消拖动");
         return true;
      }
      if (this.picking == 0) {
         return false;
      } else {
         this.choose(this.picking);
         return true;
      }
   }

   private static String coordinates(BlockPos p) {
      return p.getX() + " " + p.getY() + " " + p.getZ();
   }

   void pick(double x, double y) {
      if (pending == this) return;
      if (picking == 0) {
         beginDrag(x, y);
      } else {
         BlockPos p = this.ui.presetBlock(x, y);
         if (p == null) {
            this.ui.setMessage("请点已加载的方块，悬空角可直接输入坐标");
         } else {
            if (this.picking == 1) {
               this.a = coordinates(p);
            } else {
               this.b = coordinates(p);
            }

            this.ui.setMessage((this.picking == 1 ? "已选地板一角 " : "已选屋顶对角 ") + coordinates(p));
            this.picking = 0;
            this.ui.redraw();
         }
      }
   }

   // Share projection and label positions between rendering and hit testing.
   private Handle handle(boolean top) {
      String raw = top ? b : a;
      if (raw.isBlank()) return null;
      try {
         int[] p = pos(raw);
         double[] xy = ui.project(new Point3(p[0]+.5, p[1]+.5, p[2]+.5));
         if (xy == null) return null;
         int u = (int)(xy[0] / ui.metroScale()), v = (int)(xy[1] / ui.metroScale());
         if (u < 6 || u > ui.logicalWidth()-6 || v < 49 || v > 449) return null;
         int label = u+33 < ui.logicalWidth()-227 ? u+6 : u-33;
         return new Handle(top, new BlockPos(p[0], p[1], p[2]), xy[0], xy[1], u, v, label);
      } catch (NumberFormatException ex) {
         return null; // Still typing.
      }
   }

   private Handle[] handles() {
      Handle lo = handle(false), hi = handle(true);
      if (lo != null && hi != null && Math.abs(lo.u-hi.u) < 40 && Math.abs(lo.v-hi.v) < 18) {
         // A top-down view can put both corners on exactly the same pixel.
         boolean left = lo.u <= hi.u;
         lo = new Handle(false, lo.pos, lo.x, lo.y, lo.u, lo.v, lo.u+(left ? -33 : 6));
         hi = new Handle(true, hi.pos, hi.x, hi.y, hi.u, hi.v, hi.u+(left ? 6 : -33));
      }
      return new Handle[]{lo, hi};
   }

   private void beginDrag(double x, double y) {
      Handle hit = null;
      for (Handle h : handles()) {
         if (h != null && h.hits(x/ui.metroScale(), y/ui.metroScale()) &&
             (hit == null || Math.hypot(x-h.x,y-h.y) < Math.hypot(x-hit.x,y-hit.y))) hit = h;
      }
      if (hit == null) return;
      var camera = Minecraft.getInstance().gameRenderer.getMainCamera();
      var near = camera.getNearPlane();
      Vec3 forward = near.getPointOnPlane(0,0);
      Vec3 delta = Vec3.atCenterOf(hit.pos).subtract(camera.getPosition());
      double depth = delta.dot(forward) / forward.lengthSqr();
      double units = 2 * near.getPointOnPlane(0,1).subtract(forward).length() * depth / ui.height;
      // At eye height a ray / horizontal plane intersection is undefined. Use the
      // camera's horizontal axes there so the marker can still be moved.
      Vec3 right = Math.abs(delta.y) < .03 * delta.length()
         ? near.getPointOnPlane(1,0).subtract(forward).multiply(1,0,1).normalize() : null;
      drag = new Drag(hit, hit.top ? b : a, x, y, Screen.hasControlDown(), units, right);
      ui.setMessage((hit.top ? "顶角" : "底角") + (drag.vertical ? " · 上下拖动调高度" : " · 平移 X Z") + " · Esc 取消");
   }

   boolean moving() {
      return drag != null;
   }

   private BlockPos shifted(double dx, double dy) {
      BlockPos p = drag.h.pos;
      if (drag.vertical) {
         var level = Minecraft.getInstance().level;
         if (level == null) return null;
         long y = Math.round(p.getY() - dy*drag.unitsPerPixel);
         return new BlockPos(p.getX(), (int)Math.max(level.getMinBuildHeight(), Math.min(level.getMaxBuildHeight()-1, y)), p.getZ());
      }
      double x, z;
      if (drag.levelRight != null) {
         Vec3 right = drag.levelRight;
         x = p.getX()+.5 + (dx*right.x - dy*right.z)*drag.unitsPerPixel;
         z = p.getZ()+.5 + (dx*right.z + dy*right.x)*drag.unitsPerPixel;
      } else {
         Point3 q = ui.onPlane(drag.h.x+dx, drag.h.y+dy, p.getY()+.5);
         if (q == null) return null;
         x = q.x();
         z = q.z();
      }
      if (!Double.isFinite(x) || !Double.isFinite(z) || Math.abs(x) >= 3e7 || Math.abs(z) >= 3e7) return null;
      return BlockPos.containing(x, p.getY(), z);
   }

   void move(double x, double y, boolean inside, boolean release) {
      boolean top = drag.h.top;
      EditBox field = top ? roof : floor;
      BlockPos p = inside ? shifted(x-drag.x, y-drag.y) : null;
      if (p != null && !p.equals(drag.h.pos)) {
         String raw = coordinates(p);
         if (!raw.equals(field.getValue())) field.setValue(raw);
      } else if (p != null && !drag.original.equals(field.getValue())) {
         field.setValue(drag.original);
      }
      if (release) drag = null;
      ui.setMessage((top ? "顶角 " : "底角 ") + field.getValue()
         + (release ? "" : p == null ? " · 移回可见范围继续拖动" : " · Esc 取消"));
   }

   private void mark(GuiGraphics g, Handle h) {
      if (h == null) return;
      int color = h.top ? -10904 : -10104595;
      int fill = drag != null && drag.h.top == h.top ? color : -14074553;
      EditorStyle.box(g, h.u-4, h.v-4, 9, 9, fill, color);
      EditorStyle.box(g, h.label, h.v-8, 27, 16, -182966225, color);
      EditorStyle.label(g, h.top ? "顶角" : "底角", h.label+3, h.v-5, 1.0F, color);
   }

   private void submit() {
      this.picking = 0;
      Minecraft mc = Minecraft.getInstance();
      if (mc.level != null && pending != this) {
         CompoundTag msg = EditorNetwork.message("customSave");

         try {
            msg.putIntArray("A", pos(this.a));
            msg.putIntArray("B", pos(this.b));
         } catch (NumberFormatException var4) {
            this.ui.setMessage("两个对角坐标均需填写整数 X Y Z");
            return;
         }

         if (this.name.isBlank()) {
            this.ui.setMessage("请填写一个建筑名称");
         } else {
            msg.putString("Name", this.name);
            msg.putString("Use", this.use.name());
            msg.putString("Front", this.front.getName());
            msg.putString("World", mc.level.dimension().location().toString());
            msg.putLong("Request", this.request = ++counter);
            pending = this;
            EditorNetwork.send(msg);
            this.ui.setMessage("正在分批录入选区");
            this.ui.redraw();
         }
      }
   }

   private static String compass(Direction d) {
      return switch (d) {
         case NORTH -> "北 −Z";
         case SOUTH -> "南 +Z";
         case EAST -> "东 +X";
         default -> "西 −X";
      };
   }

   void controls() {
      int x = this.ui.logicalWidth() - 214;
      EditBox label = this.ui.field(x, 104, 188, this.name, "自建名称");
      label.setMaxLength(18);
      label.setResponder(s -> this.name = s);
      floor = this.ui.field(x, 149, 133, this.a, "底角 X Y Z");
      floor.setResponder(s -> this.a = s);
      roof = this.ui.field(x, 194, 133, this.b, "顶角 X Y Z");
      roof.setResponder(s -> this.b = s);
      this.ui.control(x + 137, 148, 51, 21, "选底角", this.picking == 1, () -> this.choose(1)).active = pending != this;
      this.ui.control(x + 137, 193, 51, 21, "选顶角", this.picking == 2, () -> this.choose(2)).active = pending != this;
      int j = 0;

      for (Direction d : new Direction[]{Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST}) {
         this.ui.control(x + j % 2 * 96, 240 + j / 2 * 25, 92, 22, compass(d), this.front == d, () -> {
            this.front = d;
            this.ui.redraw();
         }).active = pending != this;
         j++;
      }

      this.ui.control(x, 406, 65, 28, "返回", false, () -> {
         if (pending == this) {
            pending = null;
         }

         this.back.run();
      });
      this.ui.control(x + 70, 406, 118, 28, "保存建筑", true, this::submit).active = pending != this;
   }

   void draw(GuiGraphics g, int mx, int my) {
      int x = this.ui.logicalWidth() - 214;
      BlockPos hover = this.picking == 0 ? null : this.ui.presetBlock(mx, my);
      String hint = this.picking == 0
         ? "点选或输入坐标 · 左键拖角平移 · Ctrl + 左键上下调高 · 中键转视角"
         : (this.picking == 1 ? "点选地板角" : "点选屋顶对角") + "  ·  " + (hover == null ? "左键点选方块" : coordinates(hover)) + "  ·  Esc 取消";
      EditorStyle.fitLabel(g, hint, 193, 12, this.ui.logicalWidth() - 244, 1.12F, -1510925);
      for (Handle h : handles()) this.mark(g, h);
      EditorStyle.box(g, x - 13, 48, 217, this.ui.rightPanelHeight(48), -182966225, -12363423);
      EditorStyle.fitLabel(g, "录入建筑", x, 60, 102, 1.52F, -1510925);
      EditorStyle.fitLabel(g, this.use.label, x + 112, 62, 76, 1.2F, -10104595);
      EditorStyle.label(g, "名称", x, 85, 1.15F, -5456447);
      EditorStyle.label(g, "地板一角   X Y Z", x, 130, 1.12F, -5456447);
      EditorStyle.label(g, "屋顶对角   X Y Z", x, 175, 1.12F, -5456447);
      EditorStyle.label(g, "正门朝外方向", x, 221, 1.12F, -5456447);
      String size = "按方块坐标录入，含两端";

      try {
         int[] p = pos(this.a);
         int[] q = pos(this.b);
         long dx = Math.abs((long)p[0] - q[0]) + 1L;
         long dz = Math.abs((long)p[2] - q[2]) + 1L;
         long h = Math.abs((long)p[1] - q[1]) + 1L;
         size = "面宽 " + (this.front.getStepX() == 0 ? dx : dz) + "  进深 " + (this.front.getStepX() == 0 ? dz : dx) + "  高 " + h;
      } catch (NumberFormatException var16) {
      }

      EditorStyle.fitLabel(g, size, x, 296, 188, 1.16F, -10104595);
      EditorStyle.fitLabel(g, "按实际边界录入，可选局部。", x, 316, 188, 1.07F, -1510925);
      EditorStyle.fitLabel(g, "建议正面中央留通道。", x, 334, 188, 1.07F, -1510925);
      EditorStyle.fitLabel(g, "宽深 ≤96，高 ≤255，最多 262144 格", x, 352, 188, 1.01F, -5456447);
      EditorStyle.fitLabel(g, "同维度，无视距限制。不复制容器。", x, 370, 188, 1.02F, -5456447);
      EditorStyle.fitLabel(g, Minecraft.getInstance().hasSingleplayerServer() ? "本机共享 · sr_buildings" : "全服共享 · sr_buildings", x, 388, 188, 1.02F, -5456447);
   }
}
