package com.sora.splineroads.editor.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.sora.splineroads.editor.ContinuousCollision;
import com.sora.splineroads.editor.MarkingVisibility;
import com.sora.splineroads.editor.SpatialRoads;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadGraph;
import com.sora.splineroads.graph.RoadJunctions;
import com.sora.splineroads.graph.RoadPaint;
import com.sora.splineroads.graph.RoadRibbon;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.phys.Vec3;

final class LaneMarkingPanel {
   private static final RoadPaint.Pattern[][] PATTERNS = new RoadPaint.Pattern[][]{
      {RoadPaint.Pattern.WHITE, RoadPaint.Pattern.DASH_WHITE, RoadPaint.Pattern.WHITE_DS, RoadPaint.Pattern.WHITE_SD},
      {RoadPaint.Pattern.YELLOW, RoadPaint.Pattern.DASH_YELLOW, RoadPaint.Pattern.YELLOW_DS, RoadPaint.Pattern.YELLOW_SD}
   };
   private static final String[] STYLES = new String[]{"实线", "虚线", "左虚右实", "左实右虚"};
   private final EditorScreen ui;
   private List<LaneMarkingPanel.Hit> selected = List.of();
   private int color;
   private int style;
   private double x0;
   private double y0;
   private double x1;
   private double y1;
   private boolean dragging;

   LaneMarkingPanel(EditorScreen screen) {
      this.ui = screen;
   }

   void clear() {
      this.selected = List.of();
      this.dragging = false;
   }

   void begin(double x, double y) {
      this.clear();
      this.ui.clearTaperPreview();
      this.dragging = true;
      this.x0 = this.x1 = x;
      this.y0 = this.y1 = y;
   }

   void drag(double x, double y) {
      this.x1 = x;
      this.y1 = y;
   }

   boolean dragging() {
      return this.dragging;
   }

   void release(double x, double y) {
      this.drag(x, y);
      this.dragging = false;
      double l = Math.min(this.x0, this.x1);
      double r = Math.max(this.x0, this.x1);
      double t = Math.min(this.y0, this.y1);
      double b = Math.max(this.y0, this.y1);
      if (!(r - l < 2.0) && !(b - t < 2.0)) {
         ArrayList<LaneMarkingPanel.Candidate> candidates = new ArrayList<>();
         ClientLevel level = Minecraft.getInstance().level;

         for (CityEditor.Surface surface : CityEditor.surfaces()) {
            RoadGraph.Edge edge = surface.segment().edge();
            if (this.ui.eligible(edge.id()) && RoadPaint.hasAuthoredLines(edge)) {
               RoadRibbon path = ContinuousCollision.ribbon(level, edge.id());
               if (path != null) {
                  path = RoadPaint.dividerPath(surface.ribbon(), path);

                  for (RoadPaint.Line line : RoadPaint.lines(edge.profile())) {
                     List<RoadPaint.DividerSpan> spans = RoadPaint.dividerSpans(surface.segment(), surface.ribbon(), path, line);
                     if (!spans.isEmpty()) {
                        List<RoadRibbon.Station> stations = path.stations();
                        RoadRibbon.Station prev = stations.get(0);
                        double[] xy = this.ui.project(prev.at(line.x()).add(new Point3(0.0, line.height() + 0.036, 0.0)));

                        for (int i = 1; i < stations.size(); i++) {
                           RoadRibbon.Station st = stations.get(i);
                           double[] end = this.ui.project(st.at(line.x()).add(new Point3(0.0, line.height() + 0.036, 0.0)));
                           MarkingVisibility.Range box = MarkingVisibility.withinBox(xy, end, l, t, r, b);
                           if (box != null) {
                              double length = st.length() - prev.length();
                              double start = prev.length() + box.from() * length;
                              double stop = prev.length() + box.to() * length;

                              for (RoadPaint.DividerSpan span : spans) {
                                 double lo = Math.max(start, span.from());
                                 double hi = Math.min(stop, span.to());
                                 if (!(hi - lo <= 1.0E-5)) {
                                    Point3 lift = new Point3(0.0, line.height() + 0.036, 0.0);
                                    Point3 a = prev.at(line.x()).add(lift);
                                    Point3 z = st.at(line.x()).add(lift);
                                    candidates.add(
                                       new LaneMarkingPanel.Candidate(
                                          new LaneMarkingPanel.Hit(edge.id(), surface.version(), line.key(), line.x(), line.height(), lo, hi, edge.paintPhase()),
                                          a.mix(z, (lo - prev.length()) / length),
                                          a.mix(z, (hi - prev.length()) / length)
                                       )
                                    );
                                 }
                              }
                           }

                           xy = end;
                           prev = st;
                        }
                     }
                  }
               }
            }
         }

         ArrayList<LaneMarkingPanel.Hit> hits = new ArrayList<>();
         if (!candidates.isEmpty()) {
            double minX = Double.POSITIVE_INFINITY;
            double minZ = minX;
            double maxX = Double.NEGATIVE_INFINITY;
            double maxZ = maxX;

            for (LaneMarkingPanel.Candidate candidate : candidates) {
               for (Point3 p : List.of(candidate.start(), candidate.end())) {
                  minX = Math.min(minX, p.x());
                  minZ = Math.min(minZ, p.z());
                  maxX = Math.max(maxX, p.x());
                  maxZ = Math.max(maxZ, p.z());
               }
            }

            Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
            Point3 eye = new Point3(camera.x, camera.y, camera.z);
            Vec3 front = Minecraft.getInstance().gameRenderer.getMainCamera().getNearPlane().getPointOnPlane(0.0F, 0.0F);
            MarkingVisibility visibility = ContinuousCollision.markingVisibility(
               level, eye, new Point3(front.x, front.y, front.z), minX, minZ, maxX, maxZ, id -> !this.ui.hideLayer(id)
            );

            for (LaneMarkingPanel.Candidate candidate : candidates) {
               LaneMarkingPanel.Hit hit = candidate.hit();
               double length = hit.to() - hit.from();

               for (MarkingVisibility.Range visible : visibility.visible(candidate.start(), candidate.end())) {
                  double lo = hit.from() + length * visible.from();
                  double hi = hit.from() + length * visible.to();
                  if (!(hi - lo < 1.0E-5)) {
                     if (!hits.isEmpty()) {
                        LaneMarkingPanel.Hit last = hits.get(hits.size() - 1);
                        if (last.id().equals(hit.id()) && last.key().equals(hit.key()) && Math.abs(last.to() - lo) < 1.0E-5) {
                           lo = last.from();
                           hits.remove(hits.size() - 1);
                        }
                     }

                     hits.add(new LaneMarkingPanel.Hit(hit.id(), hit.version(), hit.key(), hit.x(), hit.height(), lo, hi, hit.phase()));
                  }
               }
            }
         }

         hits.sort(Comparator.comparingDouble(hx -> hx.phase() + hx.from()));
         if (hits.isEmpty()) {
            this.ui.setMessage("框内没有可见的同向车道分界线");
         } else {
            LaneMarkingPanel.Hit first = hits.get(0);
            Set<UUID> road = ContinuousCollision.dividerRoad(level, first.id());
            boolean contiguous = true;

            for (int i = 0; i < hits.size(); i++) {
               LaneMarkingPanel.Hit h = hits.get(i);
               if (!road.contains(h.id()) || !h.key().equals(first.key())) {
                  contiguous = false;
                  break;
               }

               if (i > 0) {
                  LaneMarkingPanel.Hit prev = hits.get(i - 1);
                  RoadGraph.Segment old = CityEditor.surface(prev.id()).segment();
                  RoadGraph.Segment next = CityEditor.surface(h.id()).segment();
                  if (!old.end().id().equals(next.start().id()) || Math.abs(old.ribbon().length() - prev.to()) > 0.01 || h.from() > 0.01) {
                     contiguous = false;
                     break;
                  }
               }
            }

            if (contiguous) {
               this.selected = List.copyOf(hits);
               this.ui.setMessage("已选分界线区间，选择颜色和线型后预览");
            } else {
               this.ui.setMessage("请缩小选框，只框同一根分界线的一段可见区间");
            }
         }

         this.ui.redraw();
      } else {
         this.ui.setMessage("请拖出矩形，框住分界线的一段");
         this.ui.redraw();
      }
   }

   void previewHubs() {
      ClientLevel level = Minecraft.getInstance().level;
      HashSet<UUID> seen = new HashSet<>();
      LinkedHashMap<UUID, RoadGraph.Segment> patch = new LinkedHashMap<>();

      for (CityEditor.Surface surface : this.ui.staged.values()) {
         RoadGraph.Segment road = surface.segment();

         for (RoadGraph.Node node : List.of(road.start(), road.end())) {
            if (node.oneSide() && seen.add(node.id())) {
               RoadJunctions.Hub hub = ContinuousCollision.hub(level, node.id());
               if (hub != null) {
                  ArrayList<RoadGraph.Segment> incident = new ArrayList<>();

                  for (UUID id : hub.cuts().keySet()) {
                     CityEditor.Surface arm = this.ui.staged.getOrDefault(id, CityEditor.surface(id));
                     if (arm != null) {
                        incident.add(arm.segment());
                     }
                  }

                  if (incident.size() == hub.cuts().size() && RoadJunctions.estateEntrance(node, incident)) {
                     for (RoadGraph.Segment arm : incident) {
                        patch.put(arm.edge().id(), arm);
                     }
                  }
               }
            }
         }
      }

      if (!patch.isEmpty()) {
         this.ui.lanePreviewIndex = new SpatialRoads();
         this.ui.lanePreviewIndex.installAll(patch.values());
      }
   }

   void controls() {
      int x = this.ui.logicalWidth() - 214;

      for (int i = 0; i < 2; i++) {
         int k = i;
         this.ui.control(x + i * 97, 105, 91, 25, i == 0 ? "白色" : "黄色", i == this.color, () -> {
            this.color = k;
            this.ui.clearTaperPreview();
            this.ui.redraw();
         }).active = !this.ui.busy();
      }

      for (int i = 0; i < 4; i++) {
         int k = i;
         this.ui.control(x + i % 2 * 97, 164 + i / 2 * 31, 91, 25, STYLES[i], this.style == i, () -> {
            this.style = k;
            this.ui.clearTaperPreview();
            this.ui.redraw();
         }).active = !this.ui.busy();
      }

      this.ui.control(x, 274, 91, 26, "预览标线", false, () -> {
         ListTag rows = new ListTag();

         for (LaneMarkingPanel.Hit h : this.selected) {
            CompoundTag row = new CompoundTag();
            row.putUUID("Id", h.id());
            row.putLong("Version", h.version());
            row.putDouble("From", h.from());
            row.putDouble("To", h.to());
            rows.add(row);
         }

         this.ui.previewMarking(rows, this.selected.get(0).key(), PATTERNS[this.color][this.style]);
      }).active = !this.selected.isEmpty() && !this.ui.busy();
      this.ui.control(x + 97, 274, 91, 26, "确认保存", true, this.ui::confirmTaper).active = this.ui.taperReady();
      this.ui.control(x, 313, 188, 24, "重新框选", false, () -> {
         this.clear();
         this.ui.clearTaperPreview();
         this.ui.setMessage("拖框选中一条同向车道分界线");
         this.ui.redraw();
      }).active = !this.ui.busy();
   }

   void draw(GuiGraphics g) {
      int x = this.ui.logicalWidth() - 227;
      float scale = this.ui.height / 506.0F;
      if (this.dragging) {
         int l = (int)(Math.min(this.x0, this.x1) / scale);
         int t = (int)(Math.min(this.y0, this.y1) / scale);
         int w = (int)(Math.abs(this.x1 - this.x0) / scale);
         int h = (int)(Math.abs(this.y1 - this.y0) / scale);
         g.fill(l, t, l + w, t + h, 894157524);
         g.renderOutline(l, t, w, h, -10104595);
      } else if (!this.ui.taperReady()) {
         for (LaneMarkingPanel.Hit hit : this.selected) {
            CityEditor.Surface surface = CityEditor.surface(hit.id());
            if (surface != null) {
               RoadRibbon path = surface.ribbon();
               double[] prev = null;
               double d = hit.from();

               while (true) {
                  double[] pt = this.ui.project(path.station(d).at(hit.x()).add(new Point3(0.0, hit.height() + 0.036, 0.0)));
                  if (prev != null && pt != null) {
                     double dx = (pt[0] - prev[0]) / scale;
                     double dy = (pt[1] - prev[1]) / scale;
                     PoseStack pose = g.pose();
                     pose.pushPose();
                     pose.translate(prev[0] / scale, prev[1] / scale, 0.0);
                     pose.mulPose(Axis.ZP.rotation((float)Math.atan2(dy, dx)));
                     g.fill(0, -1, (int)Math.ceil(Math.hypot(dx, dy)), 1, -10104595);
                     pose.popPose();
                  }

                  if (d >= hit.to()) {
                     break;
                  }

                  prev = pt;
                  d = Math.min(hit.to(), d + 2.0);
               }
            }
         }
      }

      EditorStyle.box(g, x, 48, 217, this.ui.rightPanelHeight(48), -182966225, -12363423);
      EditorStyle.label(g, "局部车道标线", x + 13, 63, 1.5F, -1510925);
      EditorStyle.label(g, "颜色", x + 13, 86, 1.1F, -5456447);
      EditorStyle.label(g, "线型（按车道行驶方向）", x + 13, 145, 1.1F, -5456447);
      double meters = this.selected.stream().mapToDouble(h -> h.to() - h.from()).sum();
      EditorStyle.label(g, this.selected.isEmpty() ? "拖框选择单根同向分界线" : String.format(Locale.ROOT, "已选 %.2f 米", meters), x + 13, 242, 1.1F, -1510925);
   }

   private record Candidate(LaneMarkingPanel.Hit hit, Point3 start, Point3 end) {
   }

   private record Hit(UUID id, long version, String key, double x, double height, double from, double to, double phase) {
   }
}
