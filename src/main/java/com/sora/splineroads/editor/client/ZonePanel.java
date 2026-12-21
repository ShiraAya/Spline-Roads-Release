package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.CustomBuildings;
import com.sora.splineroads.editor.EditorNetwork;
import com.sora.splineroads.editor.HubBuildings;
import com.sora.splineroads.editor.HubForecourt;
import com.sora.splineroads.editor.HubPlacement;
import com.sora.splineroads.editor.StreetZone;
import com.sora.splineroads.editor.ZoneBuildings;
import com.sora.splineroads.editor.ZoneCampus;
import com.sora.splineroads.editor.ZoneCivic;
import com.sora.splineroads.editor.ZoneEstate;
import com.sora.splineroads.editor.ZoneFarm;
import com.sora.splineroads.editor.ZoneLayout;
import com.sora.splineroads.editor.ZonePresets;
import com.sora.splineroads.editor.ZoneFarm.Tile;
import com.sora.splineroads.editor.client.CityEditor.Surface;
import com.sora.splineroads.editor.client.EditorStyle.Control;
import com.sora.splineroads.graph.CrossSection;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadGraph.Edge;
import com.sora.splineroads.graph.RoadGraph.Segment;
import com.sora.splineroads.graph.RoadGraph.Structure;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.LongPredicate;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.phys.Vec3;

final class ZonePanel {
   static final List<String> CIVIC = List.of("用地", "警局", "消防局", "医院", "诊所", "公园", "高铁站", "机场");
   private static final List<String> SIZES = List.of("自动", "小", "中", "大", "混合");
   private final EditorScreen ui;
   private ZoneLayout.Corridor road;
   private double anchor;
   private double from;
   private double to;
   private double length;
   private double regularFrom;
   private double regularTo;
   private boolean dragging;
   private boolean building;
   private boolean estate;
   private boolean merge = true;
   private String beginText;
   private String endText;
   private String frontage = "";
   private String depth = "";
   private StreetZone.Use use = StreetZone.Use.HOME;
   private int side;
   private int seed;
   private int buildings;
   private int style;
   private int size;
   private int civic;
   private int civicModel;
   private int hubSize = 1;
   private int hubModel = 1;
   private String earthwork = "";
   private int hubSide = 1;
   private int hubRoad;
   private String setback = "48";
   private static final List<Direction> FACES = List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST);
   private BlockPos siteDoor;
   private Direction siteFace;
   private StreetZone.Request surveying;
   private UUID token;
   private List<StreetZone.Lot> lots = List.of();
   private final BitSet blocked = new BitSet();
   private final BitSet reserved = new BitSet();
   private List<String> conflicts = List.of();
   private ZonePreview model;
   private Control confirm;
   private ZonePreview.Hit pressed;
   private double pressX;
   private double pressY;
   private boolean displaced;
   private boolean undoMove;
   private ZonePanel.Move pending;
   private final Deque<ZonePanel.Move> moves = new ArrayDeque<>();
   private static final Map<ClientLevel, Map<UUID, LongOpenHashSet>> HOLDS = new WeakHashMap<>();
   private LongOpenHashSet held = new LongOpenHashSet();
   final ZonePresetPanel presets;

   private boolean located() {
      return this.road != null || this.siteDoor != null;
   }

   private boolean orientable() {
      return this.siteDoor != null || this.detached() && this.road == null;
   }

   private void resetSite() {
      this.siteDoor = null;
      this.siteFace = null;
      this.resetRange();
   }

   private boolean hub() {
      return this.civic >= 6;
   }

   boolean detached() {
      return this.hub() && this.hubRoad > 0;
   }

   private int variant() {
      return HubBuildings.code(this.civic, this.hubSize, this.hubModel);
   }

   private void chooseCivic(int next) {
      if (this.hub() != next >= 6) {
         if (this.hub()) {
            this.resetSite();
            this.from = this.regularFrom;
            this.to = this.regularTo;
         } else {
            this.regularFrom = this.from;
            this.regularTo = this.to;
         }
      }

      this.civic = next;
      if (this.hub()) {
         this.selectHubSize(this.hubSize);
      } else if (this.civic > 0 && this.civicModel > 0 && !this.availableCivic(this.civicModel)) {
         this.civicModel = 0;
      }
   }

   private void center(double at) {
      this.resetRange();
      double margin = Math.min(1.0, Math.min(at, this.length - at));
      this.from = Math.max(0.0, at - Math.max(0.1, margin));
      this.to = Math.min(this.length, at + Math.max(0.1, margin));
   }

   void site(Vec3 at) {
      if (at == null) {
         this.ui.setMessage("请点击站场正门所在的地面");
      } else {
         this.resetRange();
         this.siteDoor = BlockPos.containing(at.x, Math.ceil(at.y - 1.0E-5), at.z);
         if (this.siteFace == null) {
            this.siteFace = towardStreet(at);
         }

         this.preview();
      }
   }

   private static Direction towardStreet(Vec3 at) {
      Point3 point = new Point3(at.x, at.y, at.z);
      double best = 192.0;
      Direction direction = Direction.NORTH;

      for (Surface surface : CityEditor.surfaces()) {
         Segment segment = surface.segment();
         Edge e = segment.edge();
         if (e.structure() != Structure.ELEVATED
            && !e.structure().tunnel()
            && e.form() == null
            && e.interchange() == null
            && e.rail().sources().isEmpty()
            && !e.profile().roadClass().connector()
            && !e.profile().id().equals(CrossSection.ESTATE_DRIVE.id())) {
            Point3 near = ZoneLayout.at(segment, ZoneLayout.nearest(segment, point));
            double d = near.distance(point);
            if (d < best && Math.abs(near.y() - at.y) < 4.0) {
               best = d;
               direction = Direction.getNearest(near.x() - at.x, 0.0, near.z() - at.z);
            }
         }
      }

      return direction;
   }

   ZonePanel(EditorScreen ui) {
      this.ui = ui;
      this.presets = new ZonePresetPanel(ui, this);
   }

   void enter() {
      this.clear();
      this.presets.enter();
   }

   void applyPresets(StreetZone.Use use, int civic, int count) {
      boolean different = this.use != use || this.civic != civic;
      this.chooseCivic(civic);
      this.use = use;
      if (different) {
         this.style = 0;
         this.civicModel = 0;
      }

      if (this.hub()) {
         if (!this.presets.enabled(use, civic, this.variant())) {
            for (int id : ZonePresets.builtins(use, civic)) {
               if (this.presets.enabled(use, civic, id)) {
                  this.hubSize = id % 10 / 2 + 1;
                  this.hubModel = HubBuildings.style(id);
                  break;
               }
            }
         }
      } else if (civic > 0) {
         this.civicModel = 0;
         if (this.size > 0 && this.size < 4 && !this.availableCivic(0)) {
            this.size = 0;
         }
      } else if (use != StreetZone.Use.FARM) {
         this.style = 0;
         if (CustomBuildings.entries().stream().anyMatch(e -> e.use() == use && this.presets.enabled(use, 0, e.variant()))) {
            this.estate = false;
         }
      }

      this.discard();
      if (count != 0 && this.located()) {
         this.preview();
      } else {
         this.ui.setMessage(count == 0 ? "该类预设已全关 · 开启后才可生成" : "已保存建筑预设 · 启用 " + count + " 款");
         this.ui.redraw();
      }
   }

   private boolean availableCivic(int model) {
      for (int s = 1; s <= 3; s++) {
         if (this.size == 0 || this.size == 4 || s == this.size) {
            for (int m = 1; m <= 6; m++) {
               if ((model == 0 || model == m) && this.presets.enabled(this.use, this.civic, ZoneCivic.code(this.civic, s, m))) {
                  return true;
               }
            }
         }
      }

      return false;
   }

   private int nextModel() {
      for (int offset=1; offset<HubBuildings.STYLES; offset++) {
         int model=(hubModel-1+offset)%HubBuildings.STYLES+1;
         if (presets.enabled(use,civic,HubBuildings.code(civic,hubSize,model))) return model;
      }
      return hubModel;
   }

   private void selectHubSize(int next) {
      hubSize = next;
      if (!presets.enabled(use,civic,variant())) hubModel = nextModel();
   }

   UUID roadId() {
      return this.road == null ? null : this.road.edge().id();
   }

   boolean containsEdge(UUID id) {
      return this.road != null && this.road.ids().contains(id);
   }

   boolean dragging() {
      return this.dragging;
   }

   ZonePreview model() {
      return this.model;
   }

   private boolean low() {
      return this.civic == 0 && (this.use == StreetZone.Use.HOME || this.use == StreetZone.Use.SHOP);
   }

   private boolean farm() {
      return this.civic == 0 && this.use == StreetZone.Use.FARM;
   }

   private boolean canEnclose() {
      return this.civic == 0 && (this.use == StreetZone.Use.APARTMENT || this.use == StreetZone.Use.OFFICE || this.use == StreetZone.Use.FACTORY);
   }

   private void discard() {
      if (this.model != null) {
         this.model.retire();
      }

      this.pressed = null;
      this.pending = null;
      this.surveying = null;
      this.moves.clear();
      this.undoMove = false;
      this.token = null;
      this.lots = List.of();
      this.earthwork="";
      this.blocked.clear();
      this.reserved.clear();
      this.conflicts = List.of();
      this.model = null;
      this.buildings = 0;
   }

   private String siteHint() {
      return this.detached() ? "点空地定正门 · 也可点主路按退距放置" : "点主路选入口 · 独立模式可直接点空地";
   }

   void clear() {
      this.presets.clear();
      this.resetSite();
      this.discard();
      this.road = null;
      this.dragging = this.building = false;
      this.held = new LongOpenHashSet();
      this.ui.setMessage(this.hub() ? this.siteHint() : "点击道路选整段 · 拖动选择范围 · 预览后拖动单栋，单击地块留空或恢复");
   }

   void begin(Surface target, Vec3 at) {
      if (target != null && at != null) {
         this.resetSite();
         this.discard();
         this.road = ZoneLayout.corridor(target.segment(), CityEditor.surfaces().stream().<Segment>map(Surface::segment).toList());
         Map<UUID, LongOpenHashSet> saved = HOLDS.computeIfAbsent(Minecraft.getInstance().level, k -> new HashMap<>());
         HashSet<UUID> keys = new HashSet<>();

         for (UUID id : this.road.ids()) {
            Surface visible = CityEditor.surface(id);
            keys.add(visible == null ? id : visible.segment().edge().alignment());
         }

         this.held = saved.computeIfAbsent(this.road.edge().alignment(), k -> new LongOpenHashSet());

         for (UUID key : keys) {
            LongOpenHashSet old = saved.put(key, this.held);
            if (old != null && old != this.held) {
               this.held.addAll(old);
               saved.replaceAll((id, marks) -> marks == old ? this.held : marks);
            }
         }

         this.length = ZoneLayout.length(this.road);
         this.anchor = this.nearest(at);
         this.dragging = true;
         this.from = this.regularFrom = 0.0;
         this.to = this.regularTo = this.length;
         if (this.hub()) {
            this.center(this.anchor);
         }

         this.mark();
         this.ui.redraw();
      } else {
         this.ui.setMessage("请点选已建成的地面街道");
      }
   }

   private double nearest(Vec3 p) {
      return Math.max(0.0, Math.min(this.length, ZoneLayout.nearest(this.road, new Point3(p.x, p.y, p.z))));
   }

   void drag(Vec3 at, boolean release) {
      if (at != null) {
         double d = this.nearest(at);
         if (Math.abs(d - this.anchor) > 1.0) {
            this.from = Math.min(this.anchor, d);
            this.to = Math.max(this.anchor, d);
            this.mark();
         }
      }

      if (release) {
         this.dragging = false;
         this.preview();
      }
   }

   private void mark() {
      this.model = new ZonePreview(this.road, this.from, this.to);
      this.ui.setMessage(String.format(Locale.ROOT, "沿路 %.1f – %.1f 米", this.from, this.to));
   }

   private void resetRange() {
      this.beginText = this.endText = null;
   }

   private static String metres(double m) {
      return String.format(Locale.ROOT, "%.2f", m);
   }

   private void preview() {
      if (!this.ui.busy()) {
         this.discard();
         if (!this.located()) {
            if (this.hub()) {
               this.ui.setMessage(this.siteHint());
            }

            this.ui.redraw();
         } else {
            if (this.beginText != null || this.endText != null) {
               try {
                  double a = this.beginText == null ? this.from : Double.parseDouble(this.beginText);
                  double b = this.endText == null ? this.to : Double.parseDouble(this.endText);
                  if (!Double.isFinite(a + b) || a < 0.0 || a >= b || b > this.length + 0.005) {
                     throw new NumberFormatException();
                  }

                  this.from = a;
                  this.to = Math.min(b, this.length);
                  this.resetRange();
               } catch (NumberFormatException var7) {
                  this.ui.setMessage("起终点须在 0 – " + metres(this.length) + " 米内，终点应大于起点");
                  this.ui.redraw();
                  return;
               }
            }

            if (this.siteDoor == null) {
               this.mark();
            }

            try {
               if (this.hub()) {
                  this.surveyHub();
                  return;
               }

               int width = this.frontage.isEmpty() ? 0 : Integer.parseInt(this.frontage);
               int deep = this.depth.isEmpty() ? 0 : Integer.parseInt(this.depth);
               if (width < 0 || deep < 0) {
                  throw new IllegalArgumentException("面宽和进深不能为负数，留空为自动");
               }

               if (this.farm() && (width > 0 && width < 15 || deep > 0 && deep < 15)) {
                  throw new IllegalArgumentException("农田面宽和进深均需至少 15 米，留空为自动");
               }

               this.ui.submitZone(this.request(width, deep), "正在切分地块并检查净空");
            } catch (NumberFormatException var5) {
               this.ui.setMessage(this.hub() ? "独立退距请填整数米，范围 24–192" : "面宽、进深请填写整数米，留空为自动");
               this.ui.redraw();
            } catch (IllegalArgumentException var6) {
               this.ui.setMessage(var6.getMessage());
               this.ui.redraw();
            }
         }
      }
   }

   private void surveyHub() {
      if (!this.presets.enabled(this.use, this.civic, this.variant())) {
         throw new IllegalArgumentException("该款已关闭，请切换尺寸或在建筑预设中开启");
      } else {
         boolean free = this.siteDoor != null;
         int offset = !free && this.detached() ? Integer.parseInt(this.setback) : 0;
         StreetZone.Request req = new StreetZone.Request(
            this.roadId(),
            free ? 0.0 : this.from,
            free ? 1.0 : this.to,
            free ? 1 : this.hubSide,
            StreetZone.Use.OFFICE,
            this.seed,
            this.hubRoad,
            this.hubSize,
            0,
            offset,
            this.civic,
            this.hubModel,
            false,
            false,
            spans(this.held),
            this.presets.selection(this.use, this.civic, false, 0)
         );
         CompoundTag msg = free ? req.at(this.siteDoor, this.siteFace) : req.message();
         if (!free) {
            this.road.identify(msg);
         }

         this.surveying = req;
         this.ui.submitZone(msg, "正在检查站场净空、入口和接路");
      }
   }

   private CompoundTag request(int width, int deep) {
      boolean enclosed = this.canEnclose() && this.estate;
      CompoundTag msg = new StreetZone.Request(
            this.road.edge().id(),
            this.from,
            this.to,
            this.side,
            this.use,
            this.seed,
            this.civic == 0 ? this.style : 0,
            this.low() ? 0 : this.size,
            width,
            deep,
            this.civic,
            this.civic == 0 ? 0 : this.civicModel,
            enclosed,
            enclosed && this.merge,
            spans(this.held),
            this.presets.selection(this.use, this.civic, enclosed, this.style)
         )
         .message();
      this.road.identify(msg);
      return msg;
   }

   void confirm() {
      if (!this.presets.active() && !this.ui.busy() && this.token != null && this.buildings != 0 && this.pressed == null && this.pending == null) {
         CompoundTag msg = EditorNetwork.message("zoneCommit");
         msg.putUUID("ZoneToken", this.token);
         if (!this.reserved.isEmpty()) {
            msg.putIntArray("ZoneSkip", this.reserved.stream().toArray());
         }

         this.token = null;
         this.building = true;
         this.ui.submitZone(msg, "正在提交街区");
      }
   }

   static List<StreetZone.Hold> spans(LongOpenHashSet marks) {
      ArrayList<StreetZone.Hold> out = new ArrayList<>();
      LongIterator cells = marks.iterator();

      while (cells.hasNext()) {
         long cell = cells.nextLong();
         int x = BlockPos.getX(cell);
         int z = BlockPos.getZ(cell);
         if (!marks.contains(BlockPos.asLong(x - 1, 0, z))) {
            int end = x;

            while (marks.contains(BlockPos.asLong(end + 1, 0, z))) {
               end++;
            }

            out.add(new StreetZone.Hold(z, x, end));
         }
      }

      return out;
   }

   private static long column(BlockPos p) {
      return BlockPos.asLong(p.getX(), 0, p.getZ());
   }

   private static boolean anyColumn(StreetZone.Lot plot, LongPredicate visit) {
      if (plot.estate() != null) {
         StreetZone.Estate site = plot.estate();
         if (rectangle(site.gate(), plot, site.width(), site.depth(), visit)) {
            return true;
         }
      } else {
         for (StreetZone.Lot part : plot.members()) {
            if (part.angle() == 0) {
               if (rectangle(part.door(), part, part.width(), part.depth(), visit)) {
                  return true;
               }
            } else {
               for (BlockPos p : part.footprint()) {
                  if (visit.test(column(p))) {
                     return true;
                  }
               }
            }
         }
      }

      for (BlockPos px : plot.path()) {
         if (visit.test(column(px))) {
            return true;
         }
      }

      return plot.link() != null && plot.link().anyColumn(plot, visit);
   }

   private static boolean rectangle(BlockPos gate, StreetZone.Lot plot, int width, int depth, LongPredicate visit) {
      int x = plot.facing().getStepX();
      int z = plot.facing().getStepZ();

      for (int v = 0; v < depth; v++) {
         for (int u = 0; u < width; u++) {
            int w = u - width / 2;
            if (visit.test(BlockPos.asLong(gate.getX() - z * w - x * v, 0, gate.getZ() + x * w - z * v))) {
               return true;
            }
         }
      }

      return false;
   }

   private void recount() {
      this.buildings = 0;

      for (int i = 0; i < this.lots.size(); i++) {
         if (!this.blocked.get(i) && !this.reserved.get(i)) {
            this.buildings = this.buildings + 1 + this.lots.get(i).wings().size();
         }
      }

      this.model.reservations(this.reserved);
   }

   private String totals() {
      return "可建 " + this.buildings + (this.farm() ? " 块" : " 栋") + "  ·  留空 " + this.reserved.cardinality() + "  ·  冲突 " + this.blocked.cardinality() + (this.reserved.isEmpty()?this.earthwork:"");
   }

   private ZonePreview.Hit target(double x, double y) {
      if (this.model != null && !this.lots.isEmpty() && !this.ui.busy() && (this.token != null || this.hub())) {
         Camera cam = Minecraft.getInstance().gameRenderer.getMainCamera();
         Vec3 direction = cam.getNearPlane().getPointOnPlane((float)(2.0 * x / this.ui.width - 1.0), (float)(1.0 - 2.0 * y / this.ui.height)).normalize();
         return this.model.target(cam.getPosition(), direction);
      } else {
         return null;
      }
   }

   private int hit(double x, double y) {
      ZonePreview.Hit part = this.target(x, y);
      return part == null ? -1 : part.plot();
   }

   boolean toggle(double x, double y) {
      this.pressed = this.target(x, y);
      this.pressX = x;
      this.pressY = y;
      this.displaced = false;
      return this.pressed != null;
   }

   private void toggleHold(int i) {
      boolean unmark = this.reserved.get(i);
      anyColumn(this.lots.get(i), cell -> {
         if (unmark) {
            this.held.remove(cell);
         } else {
            this.held.add(cell);
         }

         return false;
      });
      this.reserved.flip(i);
      this.recount();
      this.ui.redraw();
      this.ui.setMessage(this.totals() + (unmark ? " · 已取消此处留空" : " · 再点留空处可恢复"));
   }

   boolean moving() {
      return this.presets.movingCorner() || this.pressed != null;
   }

   void cancelMove() {
      this.pressed = null;
      if (this.model != null) {
         this.model.move(null, 0, 0);
      }

      this.ui.setMessage("已取消移动 · " + this.totals());
   }

   void move(double x, double y, boolean inside, boolean release) {
      if (this.presets.movingCorner()) {
         this.presets.moveCorner(x, y, inside, release);
         return;
      }
      ZonePreview.Hit part = this.pressed;
      if (part != null) {
         if (!this.ui.busy() && (this.token != null || this.hub())) {
            this.displaced = this.displaced | Math.hypot(x - this.pressX, y - this.pressY) > 1.8 * this.ui.metroScale();
            if (!this.displaced) {
               if (release) {
                  this.pressed = null;
                  if (inside && this.token != null) {
                     this.toggleHold(part.plot());
                  } else if (inside) {
                     this.ui.setMessage("按住红色站场拖动可调整位置 · " + this.conflicts.get(part.plot()));
                  }
               }
            } else if (this.hub() || part.member() >= 0 && !this.reserved.get(part.plot())) {
               Point3 at = inside ? this.ui.onPlane(x, y, part.at().y) : null;
               if (at != null && Math.abs(at.x()) <= 3.0E7 && Math.abs(at.z()) <= 3.0E7) {
                  int dx = (int)Math.round(at.x() - part.at().x);
                  int dz = (int)Math.round(at.z() - part.at().z);
                  this.model.move(part, dx, dz);
                  if (this.hub()) {
                     StreetZone.Lot lot = this.lots.get(part.plot());
                     BlockPos door = lot.door().offset(dx, 0, dz);
                     if (!release) {
                        this.ui.setMessage("整体移动 · 正门 " + door.toShortString() + " · 松开复核接路 · 右键取消");
                     } else if (dx == 0 && dz == 0) {
                        this.cancelMove();
                     } else {
                        this.resetRange();
                        this.siteFace = lot.facing();
                        this.siteDoor = door;
                        this.pressed = null;
                        this.token = null;

                        try {
                           this.surveyHub();
                        } catch (IllegalArgumentException var14) {
                           this.discard();
                           this.ui.setMessage(var14.getMessage());
                           this.ui.redraw();
                        }
                     }
                  } else {
                     ZonePanel.Move step = new ZonePanel.Move(part.plot(), part.member(), dx, dz);
                     if (release) {
                        if (dx == 0 && dz == 0) {
                           this.cancelMove();
                           return;
                        }

                        this.pressed = null;
                        this.submitMove(step, false);
                     } else {
                        this.ui.setMessage(step.detail() + " · 松开检查落位和入户 · 右键取消");
                     }
                  }
               } else {
                  if (release) {
                     this.cancelMove();
                  } else {
                     this.model.move(null, 0, 0);
                     this.ui.setMessage("移回地图继续拖动 · 在地图外松开可取消");
                  }
               }
            } else {
               if (release) {
                  this.pressed = null;
               }

               this.ui.setMessage(this.reserved.get(part.plot()) ? "此地块已留空 · 单击可恢复" : "请按住楼体拖动 · 单击地块可留空");
            }
         } else {
            this.cancelMove();
         }
      }
   }

   private void submitMove(ZonePanel.Move step, boolean undo) {
      if (!this.ui.busy() && this.token != null && this.pending == null) {
         try {
            CompoundTag msg = this.request(
               this.frontage.isEmpty() ? 0 : Integer.parseInt(this.frontage), this.depth.isEmpty() ? 0 : Integer.parseInt(this.depth)
            );
            msg.putUUID("ZoneToken", this.token);
            msg.putIntArray("ZoneMove", new int[]{step.plot, step.member, step.dx, step.dz});
            this.pending = step;
            this.undoMove = undo;
            this.ui.submitZone(msg, step.dx == 0 && step.dz == 0 ? "正在复核调整后的落位" : step.name() + " · 正在检查冲突和入户");
         } catch (IllegalArgumentException var4) {
            this.model.move(null, 0, 0);
            this.pending = null;
            this.ui.setMessage(var4.getMessage());
         }
      }
   }

   private void recheck() {
      if (this.token != null && !this.moves.isEmpty()) {
         this.submitMove(new ZonePanel.Move(0, 0, 0, 0), false);
      } else {
         this.preview();
      }
   }

   void receive(CompoundTag t) {
      StreetZone.Request attempted = this.surveying;
      this.surveying = null;
      if (t.contains("ZoneLots")) {
         this.earthwork=t.getString("Earthwork");
         ArrayList<StreetZone.Lot> next = new ArrayList<>();
         ArrayList<String> notes = new ArrayList<>();
         HashMap<Integer, BlockPos> obstacles = new HashMap<>();
         this.blocked.clear();
         this.reserved.clear();

         for (Tag value : t.getList("ZoneLots", 10)) {
            CompoundTag row = (CompoundTag)value;
            if (row.contains("Conflict")) {
               this.blocked.set(next.size());
            }

            if (row.contains("Obstacle")) {
               obstacles.put(next.size(), BlockPos.of(row.getLong("Obstacle")));
            }

            StreetZone.Lot plot = StreetZone.Lot.read(row);
            if (!this.held.isEmpty() && anyColumn(plot, this.held::contains)) {
               this.reserved.set(next.size());
            }

            next.add(plot);
            notes.add(row.getString("Conflict"));
         }

         if (this.model != null) {
            this.model.retire();
         }

         this.token = t.getUUID("ZoneToken");
         this.lots = List.copyOf(next);
         this.conflicts = List.copyOf(notes);
         this.model = new ZonePreview(this.siteDoor == null ? this.road : null, this.from, this.to);
         this.model.build(this.lots, this.blocked, obstacles);
         this.recount();
         if (this.pending != null) {
            String error = t.getString("MoveError");
            if (!error.isBlank()) {
               this.ui.setMessage(this.pending.name() + " · 已保留原位置 · " + error);
            } else if (this.pending.dx == 0 && this.pending.dz == 0) {
               this.ui.setMessage("已原位复核 · " + this.totals());
            } else {
               if (this.undoMove) {
                  this.moves.pop();
               } else {
                  this.moves.push(this.pending);
               }

               String result = this.blocked.get(this.pending.plot) ? "仍有冲突，可继续拖动 · " + this.conflicts.get(this.pending.plot) : this.totals();
               this.ui.setMessage((this.undoMove ? "已撤回移动 · " : "已移动 · ") + this.pending.detail() + " · " + result);
            }

            this.pending = null;
            this.undoMove = false;
         } else if (!this.blocked.isEmpty()) {
            this.ui.setMessage(this.hub() ? "可继续拖动 · " + this.conflicts.get(0) : this.totals() + " · 拖动红色楼体可调整，确认时跳过冲突地块");
         } else if (!this.reserved.isEmpty()) {
            this.ui.setMessage(this.totals() + " · 本次游戏内保留，点青色地块恢复");
         }
      } else if (this.building || t.getBoolean("Error")) {
         this.building = false;
         this.discard();
         if (attempted != null && t.getBoolean("Error")) {
            try {
               StreetZone.Lot lot = this.siteDoor == null
                  ? HubPlacement.ghost(attempted, this.road)
                  : HubPlacement.ghost(attempted, this.siteDoor, this.siteFace);
               this.lots = List.of(lot);
               this.blocked.set(0);
               this.conflicts = List.of(t.getString("Text"));
               this.model = new ZonePreview(this.siteDoor == null ? this.road : null, this.from, this.to);
               this.model.build(this.lots, this.blocked);
               this.ui.setMessage("可继续拖动 · " + this.conflicts.get(0));
            } catch (IllegalArgumentException var10) {
               this.ui.setMessage(t.getString("Text"));
            }
         }
      }
   }

   private void numeric(int x, int y, int w, String value, String name, boolean metres, Consumer<String> change) {
      EditBox box = this.ui.field(x, y, w, value, name);
      box.setMaxLength(12);
      box.setEditable(!this.ui.busy());
      box.setFilter(v -> v.matches(metres ? "-?[0-9]*([.][0-9]*)?" : "-?[0-9]*"));
      if (!metres) {
         box.setHint(EditorStyle.styled("自动"));
      }

      box.setResponder(v -> {
         change.accept(v);
         this.discard();
         this.ui.setMessage("参数已改变 · 点击重新预览");
         if (this.confirm != null) {
            this.confirm.active = false;
         }
      });
   }

   private void row(int x, int y, List<String> labels, int chosen, IntConsumer change) {
      int columns = labels.size();
      int step = 192 / columns;

      for (int i = 0; i < columns; i++) {
         int value = i;
         this.ui.control(x + step * i, y, step - 4, 21, labels.get(i), i == chosen, () -> {
            change.accept(value);
            this.preview();
         }).active = !this.ui.busy();
      }
   }

   private void styleRow(int x, List<String> names) {
      int last = names.size() - 1;
      this.row(x, 159, names, this.style == 6 ? last : this.style, i -> this.style = i == last ? 6 : i);
   }

   void controls() {
      if (this.presets.active()) {
         this.presets.controls();
      } else {
         int x = this.ui.logicalWidth() - 214;
         boolean idle = !this.ui.busy();
         this.ui.control(x + 59, 55, 69, 21, "建筑预设", false, () -> this.presets.open(this.use, this.civic)).active = idle && !this.building && !this.dragging;
         this.ui.control(x + 132, 55, 56, 21, this.hub() ? "换款式" : "换一组", false, () -> {
            if (this.hub()) {
               this.hubModel = this.nextModel();
            } else {
               this.seed++;
            }

            this.preview();
         }).active = idle
            && (this.hub() ? this.nextModel() != this.hubModel : this.road != null);
         this.row(x, 81, List.of("用地", "特殊建筑"), this.civic == 0 ? 0 : 1, ix -> this.chooseCivic(ix == 0 ? 0 : Math.max(1, this.civic)));
         if (this.civic == 0) {
            for (StreetZone.Use kind : StreetZone.Use.values()) {
               int i = kind.ordinal();
               int left = i < 4 ? i % 3 * 64 : 64 + (i - 4) * 42;
               this.ui.control(x + left, i < 3 ? 107 : 132, i < 4 ? 60 : 38, 22, kind.label, this.use == kind, () -> {
                  if (this.use != kind) {
                     this.style = 0;
                  }

                  this.use = kind;
                  this.preview();
               }).active = idle;
            }

            if (this.low()) {
               if (this.use == StreetZone.Use.HOME) {
                  this.row(x, 159, List.of("混合", "日式", "中式", "欧式"), this.style, ix -> this.style = ix);
                  this.row(x, 184, List.of("日式特色", "中式特色", "新款"), this.style - 4, ix -> this.style = ix + 4);
               } else {
                  this.styleRow(x, List.of("混合", "日式", "中式", "欧式", "新款"));
               }
            } else if (this.use == StreetZone.Use.OFFICE) {
               this.styleRow(x, List.of("混合", "普通", "CBD", "新款"));
            } else {
               for (int i = 0; i < 2; i++) {
                  int value = i == 0 ? 0 : 6;
                  this.ui.control(x + 39 * i, 159, 35, 21, i == 0 ? "混合" : "新款", this.style == value, () -> {
                     this.style = value;
                     this.preview();
                  }).active = idle;
               }
            }

            if (this.canEnclose()) {
               this.ui.control(x, 184, 44, 21, "单栋", !this.estate, () -> {
                  this.estate = false;
                  this.preview();
               }).active = idle;
               this.ui.control(x + 48, 184, 44, 21, this.use == StreetZone.Use.APARTMENT ? "小区" : "园区", this.estate, () -> {
                  this.estate = true;
                  this.preview();
               }).active = idle;
               this.ui.control(x + 96, 184, 44, 21, "合并", this.estate && this.merge, () -> {
                  this.estate = true;
                  this.merge = true;
                  this.preview();
               }).active = idle;
               this.ui.control(x + 144, 184, 44, 21, "分片", this.estate && !this.merge, () -> {
                  this.estate = true;
                  this.merge = false;
                  this.preview();
               }).active = idle;
            }
         } else {
            for (int index = 1; index < CIVIC.size(); index++) {
               final int kind=index;
               int step = kind <= 4 ? 48 : 64;
               this.ui.control(x + (kind <= 4 ? kind - 1 : kind - 5) * step, kind <= 4 ? 107 : 132, step - 4, 22, CIVIC.get(kind), this.civic == kind, () -> {
                  this.chooseCivic(kind);
                  this.preview();
               }).active = idle;
            }

            if (!this.hub()) {
               for (int i = 0; i <= 6; i++) {
                  int model = i;
                  this.ui.control(x + 27 * i, 159, 23, 21, i == 0 ? "随机" : String.valueOf((char)(65 + i - 1)), this.civicModel == i, () -> {
                     this.civicModel = model;
                     this.preview();
                  }).active = idle && this.availableCivic(i);
               }
            }
         }

         if (this.hub()) {
            this.row(x, 159, List.of("小型", "中型", "大型"), this.hubSize - 1, ix -> this.selectHubSize(ix + 1));

            for (int i = 1; i <= HubBuildings.STYLES; i++) {
               int model = i;
               int id = HubBuildings.code(this.civic, this.hubSize, i);
               this.ui.control(x + 96 * ((i - 1) % 2), 182 + (i - 1) / 2 * 19, 92, 18, HubBuildings.family(id), this.hubModel == i, () -> {
                  this.hubModel = model;
                  this.preview();
               }).active = idle && this.presets.enabled(this.use, this.civic, id);
            }

            this.row(x, 221, List.of("贴路", "独立·2道", "独立·4道"), this.hubRoad, ix -> this.hubRoad = ix);
            if (this.orientable()) {
               this.row(x, 263, List.of("朝北", "朝东", "朝南", "朝西"), this.siteFace == null ? -1 : FACES.indexOf(this.siteFace), ix -> this.siteFace = FACES.get(ix));
            } else {
               if (this.detached()) {
                  this.numeric(x + 131, 243, 56, this.setback, "独立退距（米）", false, v -> this.setback = v);
               }

               this.row(x, 263, List.of("主路左侧", "主路右侧"), this.hubSide < 0 ? 0 : 1, ix -> this.hubSide = ix * 2 - 1);
            }
         } else {
            if (!this.low()) {
               this.row(x, 209, SIZES, this.size, ix -> {
                  this.size = ix;
                  if (this.civic > 0 && this.civicModel > 0 && !this.availableCivic(this.civicModel)) {
                     this.civicModel = 0;
                  }
               });
            }

            this.numeric(x + 33, 237, 57, this.frontage, "面宽（米）", false, v -> this.frontage = v);
            this.numeric(x + 131, 237, 56, this.depth, "进深（米）", false, v -> this.depth = v);
            this.row(x, 263, List.of("左侧", "双侧", "右侧"), this.side + 1, ix -> this.side = ix - 1);
         }

         if (this.road != null && !this.dragging && this.siteDoor == null) {
            this.numeric(x + 1, 304, 61, this.beginText == null ? metres(this.from) : this.beginText, "起点里程", true, v -> this.beginText = v);
            this.numeric(x + 73, 304, 61, this.endText == null ? metres(this.to) : this.endText, "终点里程", true, v -> this.endText = v);
         }

         if (!this.orientable()) {
            this.ui.control(x + 140, 302, 48, 23, "整段", false, () -> {
               this.resetRange();
               this.from = 0.0;
               this.to = this.length;
               this.preview();
            }).active = idle && this.road != null;
         }

         if (!this.moves.isEmpty()) {
            ZonePanel.Move last = this.moves.peek();
            this.ui.control(x + 125, 332, 63, 24, "撤回移动", false, () -> this.submitMove(last.reverse(), true)).active = idle
               && this.token != null
               && !this.reserved.get(last.plot);
         }

         this.ui.control(x, 385, 72, 23, "重新预览", false, this::recheck).active = idle && this.located();
         this.ui.control(x + 76, 385, 68, 23, "取消留空", false, () -> {
            this.held.clear();
            this.reserved.clear();
            if (this.model != null) {
               this.recount();
            }

            this.ui.redraw();
            this.ui.setMessage(this.token == null ? "已取消本次选区留空" : this.totals());
         }).active = idle && this.located() && !this.held.isEmpty();
         this.ui.control(x + 148, 385, 40, 23, "清空", false, () -> {
            this.clear();
            this.ui.redraw();
         }).active = idle && this.located();
         if (this.building) {
            this.ui.control(x, 414, 188, 27, "停止后续建造", false, () -> EditorNetwork.send(EditorNetwork.message("zoneCancel")));
         } else {
            this.confirm = this.ui.control(x, 414, 188, 27, "确认建造", true, this::confirm);
            this.confirm.active = idle && this.token != null && this.buildings > 0;
         }
      }
   }

   private String hint() {
      if (this.low()) {
         return "建筑风格随本次选区生效";
      } else if (this.civic != 0) {
         return "每侧一处 · 填面宽可重复布置";
      } else if (this.farm()) {
         return "最小 15 × 15 米";
      } else if (this.canEnclose() && this.estate) {
         return this.merge ? "连续地块合并" : "分片可单独留空";
      } else {
         return "按面宽划分地块";
      }
   }

   void draw(GuiGraphics g, int mx, int my) {
      if (this.presets.active()) {
         this.presets.draw(g, mx, my);
      } else {
         int x = this.ui.logicalWidth() - 214;
         String tip = this.pressed != null && this.displaced
            ? "松开复核入户与冲突 · 右键或 Esc 取消"
            : (
               !this.blocked.isEmpty()
                  ? "拖动楼体调整冲突 · 单击留空或恢复 · Enter 只建可建地块"
                  : (this.token != null ? "拖楼体移单栋 · 单击留空或恢复 · Shift 选路 · Enter 确认" : "点道路选整段 · 拖选范围 · 预览后按住楼体拖动")
            );
         if (this.hub()) {
            tip = this.pressed != null && this.displaced
               ? "松开复核站场与接路 · 右键或 Esc 取消"
               : (!this.lots.isEmpty() ? "按住楼体、车位或接送路拖动整组 · Shift 选路 · Enter 确认" : (this.detached() ? "点空地定正门 · 可独立建造 · 正前方有合适道路时自动接入" : "点主路选入口 · 拖选以中点为准"));
         }

         EditorStyle.fitLabel(g, tip, 193, 12, this.ui.logicalWidth() - 244, 1.12F, -1510925);
         EditorStyle.box(g, x - 13, 48, 217, this.ui.rightPanelHeight(48), -182966225, -12363423);
         EditorStyle.fitLabel(g, "划区 #" + (this.seed + 1), x, 60, 56, 1.2F, -1510925);
         if (this.civic == 0 && this.use != StreetZone.Use.OFFICE && !this.low()) {
            EditorStyle.fitLabel(g, this.hint(), x + 79, 165, 109, 1.04F, -5456447);
         }

         if (!this.hub() && (this.civic != 0 || this.use == StreetZone.Use.SHOP)) {
            EditorStyle.fitLabel(g, this.hint(), x, 190, 188, 1.08F, -5456447);
         }

         if (this.low()) {
            EditorStyle.fitLabel(g, "面宽和进深填整数米，留空为自动", x, 215, 188, 1.06F, -5456447);
         }

         if (this.civic == 0 && this.use == StreetZone.Use.MALL) {
            EditorStyle.fitLabel(g, "选择建筑规模或手动填写尺寸", x, 190, 188, 1.08F, -5456447);
         }

         if (this.farm()) {
            for (Tile tile : ZonePreview.FIELD_TILES) {
               int left = x + tile.ordinal() * 32;
               g.fill(left, 191, left + 7, 199, ZonePreview.fieldColor(tile) | 0xFF000000);

               String name = switch (tile) {
                  case RIDGE -> "田埂";
                  case WATER -> "水渠";
                  case WHEAT -> "小麦";
                  case CARROT -> "胡萝卜";
                  case POTATO -> "土豆";
                  case BEET -> "甜菜";
                  default -> throw new IncompatibleClassChangeError();
               };
               EditorStyle.fitLabel(g, name, left + 9, 190, 21, 1.0F, -1510925);
            }
         }

         if (this.hub()) {
            int variant = this.variant();
            EditorStyle.fitLabel(g, HubForecourt.width(variant) + " × " + (HubBuildings.depth(variant) + 12) + " m", x, 247, 84, 1.1F, -1510925);
            if (this.orientable()) {
               String link = this.lots.isEmpty()
                  ? (this.detached() ? "可独立建造" : "贴路选址")
                  : (this.surveying != null ? "检查接路中" : (this.token == null ? "待调整" : (this.lots.get(0).link().connected() ? "已接外路" : "无外接道路")));
               EditorStyle.fitLabel(g, link, x + 91, 247, 94, 1.1F, -5456447);
            } else {
               EditorStyle.fitLabel(g, this.detached() ? "退距" : "平行接送路", x + 91, 247, this.detached() ? 37 : 94, 1.1F, -5456447);
            }
         } else {
            EditorStyle.label(g, "面宽", x, 242, 1.1F, -5456447);
            EditorStyle.label(g, "进深", x + 98, 242, 1.1F, -5456447);
         }

         if (this.orientable()) {
            EditorStyle.fitLabel(g, this.siteDoor == null ? "点空地放置 · 上方选择正门朝向" : "正门 " + this.siteDoor.toShortString(), x, 289, 188, 1.02F, -1510925);
            EditorStyle.fitLabel(g, this.detached() ? "整组可拖动 · 外路可选" : "整组可拖动 · 须接入主路", x, 309, 188, 1.07F, -10104595);
         } else {
            EditorStyle.fitLabel(
               g,
               this.road == null
                  ? "点击道路或沿路拖动"
                  : "起止里程 (m)   ·   " + (this.road.ids().size() > 1 ? this.road.ids().size() + " 段合计 " : "全长 ") + metres(this.length),
               x,
               289,
               188,
               1.02F,
               -1510925
            );
         }

         if (this.dragging) {
            EditorStyle.fitLabel(g, metres(this.from) + " – " + metres(this.to) + " m", x, 309, 132, 1.07F, -10104595);
         } else if (this.road != null && this.siteDoor == null) {
            EditorStyle.label(g, "–", x + 65, 309, 1.0F, -5456447);
         }

         int room = this.moves.isEmpty() ? 188 : 121;
         EditorStyle.fitLabel(
            g,
            this.lots.isEmpty() ? (this.detached() ? "点空地或主路选择站场位置" : (this.hub() ? "选择主路 · 以里程中点为入口" : "预览后拖楼体移动 · 单击留空")) : this.totals(),
            x,
            332,
            room,
            1.1F,
            -1510925
         );
         ZonePreview.Hit hover = this.pressed != null ? this.pressed : this.target(mx, my);
         int selected = hover == null ? -1 : hover.plot();
         String detail = this.hub()
            ? (this.civic == 6 ? this.hubSize * 2 + " 轨 · " : "") + "平行接送路 · " + HubForecourt.count(this.variant()) + " 个车位"
            : "拖动楼体移位 · 单击地块留空";
         if (selected >= 0) {
            StreetZone.Lot plot = this.lots.get(selected);
            String context = ZoneFarm.isFarm(plot)
               ? "农田 " + plot.width() + " × " + plot.depth() + " m  ·  " + ZoneBuildings.family(plot)
               : (
                  plot.estate() != null
                     ? ZoneEstate.label(plot) + "  " + plot.estate().width() + " × " + plot.estate().depth() + " m"
                     : (!plot.wings().isEmpty() ? ZoneCampus.label(plot) : ZoneBuildings.family(plot) + "  " + plot.width() + " × " + plot.depth() + " m")
               );
            String part = hover.member() >= 0 && !plot.wings().isEmpty() ? "第 " + (hover.member() + 1) + " 栋 · " : "";
            detail = this.reserved.get(selected)
               ? "已留空 · 再点恢复"
               : (
                  this.blocked.get(selected)
                     ? part + "冲突 · " + this.conflicts.get(selected)
                     : part
                        + context
                        + (plot.estate() != null ? "  " + (1 + plot.wings().size()) + " 栋" : (this.civic == 5 ? "" : "  " + plot.floors() + " 层"))
               );
         }

         EditorStyle.fitLabel(g, detail, x, 349, room, 1.06F, selected >= 0 && this.blocked.get(selected) ? -26741 : -5456447);
         int[] colors = new int[]{(this.hub() ? StreetZone.Use.OFFICE : this.use).color | 0xFF000000, -10904, -10881299, -36248};

         for (int i = 0; i < 4; i++) {
            int left = x + i * 48;
            g.fill(left, 368, left + 8, 376, colors[i]);
            EditorStyle.label(g, List.of(this.farm() ? "农舍" : "建筑", "入口", "留空", "冲突").get(i), left + 12, 367, 1.0F, -1510925);
         }
      }
   }

   private record Move(int plot, int member, int dx, int dz) {
      ZonePanel.Move reverse() {
         return new ZonePanel.Move(this.plot, this.member, -this.dx, -this.dz);
      }

      String name() {
         return "地块 " + (this.plot + 1) + " · 第 " + (this.member + 1) + " 栋";
      }

      String detail() {
         return this.name() + " · ΔX " + this.dx + "  ΔZ " + this.dz;
      }
   }
}
