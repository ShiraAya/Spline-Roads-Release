package com.sora.splineroads.editor;

import com.sora.splineroads.graph.ForceBuild;
import com.sora.splineroads.editor.CollisionColumnRaster.Clip;
import com.sora.splineroads.editor.EditHistory.Change;
import com.sora.splineroads.editor.SpatialRoads.Geometry;
import com.sora.splineroads.graph.CrossSection;
import com.sora.splineroads.graph.Footprint;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadEnvelope;
import com.sora.splineroads.graph.CrossSection.Band;
import com.sora.splineroads.graph.CrossSection.Kind;
import com.sora.splineroads.graph.Footprint.Cell;
import com.sora.splineroads.graph.Footprint.Triangle;
import com.sora.splineroads.graph.RoadEnvelope.Deck;
import com.sora.splineroads.graph.RoadGraph.Segment;
import com.sora.splineroads.graph.RoadRibbon.Station;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

public final class HubPlacement {
   public static final int APRON = 6;
   public static final int MIN_OFFSET = 24;
   public static final int MAX_OFFSET = 192;

   private HubPlacement() {
   }

   static void check(int side, int style, int depth, int frontage, int size, int model, boolean estate) {
      if (side != 0 && size >= 1 && size <= 3 && model >= 1 && model <= HubBuildings.STYLES && style >= 0 && style <= 2 && !estate && frontage == 0) {
         if (depth != 0 && (style == 0 || depth < 24 || depth > 192)) {
            throw new IllegalArgumentException("独立站场退距须在 24–192 米之间");
         }
      } else {
         throw new IllegalArgumentException("请指定站场一侧、规模、款式与接路规格");
      }
   }

   static StreetZone.Lot plan(StreetZone.Request request, ZoneLayout.Corridor road, Set<Cell> street, Set<Cell> obstacles) {
      if (request.style() > 0 && request.depth() == 0) {
         throw new IllegalArgumentException("请点选站场正门位置");
      } else {
         List<Band> bands = road.edge().profile().bands();
         Band edge = bands.get(request.side() < 0 ? 0 : bands.size() - 1);
         if (request.style() != 0 || edge.kind() != Kind.BARRIER && edge.kind() != Kind.NOISE_WALL) {
            StreetZone.Lot lot = along(request, road, street);
            if (edge.kind() == Kind.BARRIER || edge.kind() == Kind.NOISE_WALL) {
               lot = ghost(request, lot.door(), lot.facing());
            }

            for (BlockPos p : lot.coverage()) {
               if (!ForceBuild.enabled() && (street.contains(cell(p)) || obstacles.contains(cell(p)))) {
                  throw new IllegalArgumentException("站场与道路交叠，请调整里程、侧别或独立退距");
               }
            }

            for (int u = 0; u < lot.width(); u++) {
               for (int offset = -3; offset <= 3; offset++) {
                  Cell px = cell(lot.pos(u, 0, -8 + offset));
                  if (!ForceBuild.enabled() && (street.contains(px) || obstacles.contains(px))) {
                     throw new IllegalArgumentException("站前接送路与既有道路重叠，请调整位置");
                  }
               }
            }

            return lot;
         } else {
            throw new IllegalArgumentException("所选一侧有道路屏障，无法接入站场");
         }
      }
   }

   public static StreetZone.Lot ghost(StreetZone.Request request, ZoneLayout.Corridor road) {
      return along(request, road, Footprint.cells(road.ribbon(), road.edge().profile().width(), Integer.MAX_VALUE));
   }

   private static StreetZone.Lot along(StreetZone.Request request, ZoneLayout.Corridor road, Set<Cell> street) {
      CrossSection profile = road.edge().profile();
      int side = request.side();
      List<Band> bands = profile.bands();
      Band edge = bands.get(side < 0 ? 0 : bands.size() - 1);
      double distance = (request.from() + request.to()) * 0.5;
      Station st = road.ribbon().station(distance);
      Point3 center = st.center();
      Point3 curb = road.ribbon().band(st, side * (profile.width() * 0.5 - 0.001)).at(side * profile.width() * 0.5);
      double normal = Math.hypot(st.rightX(), st.rightZ());
      double nx = side * st.rightX() / normal;
      double nz = side * st.rightZ() / normal;
      Direction face = Math.abs(nx) > Math.abs(nz) ? (nx > 0.0 ? Direction.WEST : Direction.EAST) : (nz > 0.0 ? Direction.NORTH : Direction.SOUTH);
      double axis = Math.max(Math.abs(nx), Math.abs(nz));
      double skew = Math.min(Math.abs(nx), Math.abs(nz));
      int variant = HubBuildings.code(request.civic(), request.size(), request.model());
      boolean detached = request.style() > 0;
      int setback = detached ? request.depth() : 28 + (int)Math.ceil((HubForecourt.width(variant) * 0.5 + 1.0) * skew / axis);
      BlockPos axisCell = BlockPos.containing(center.x(), Math.ceil(curb.y() + edge.height() - 0.500001), center.z());
      BlockPos outer = axisCell;

      int span;
      for (span = 0; street.contains(cell(outer)); outer = outer.relative(face.getOpposite())) {
         if (++span > 256) {
            throw new IllegalArgumentException("站场入口无法离开道路边界");
         }
      }

      if (span == 0) {
         throw new IllegalArgumentException("无法确定道路外缘");
      } else {
         BlockPos door = outer.relative(face.getOpposite(), setback - 1);
         return site(request, door, face, distance, outer);
      }
   }

   public static StreetZone.Lot ghost(StreetZone.Request request, BlockPos door, Direction face) {
      return site(request, door, face, 0.0, null);
   }

   private static StreetZone.Lot site(StreetZone.Request request, BlockPos door, Direction face, double station, BlockPos gate) {
      if (face != null && face.getAxis().isHorizontal()) {
         int v = HubBuildings.code(request.civic(), request.size(), request.model());
         int lanes = request.style() == 2 ? 4 : 2;
         HubPlacement.Link link = new HubPlacement.Link(gate == null ? door.relative(face, 8) : gate, lanes, List.of(), true, gate != null);
         List<BlockPos> path = HubForecourt.path(door, face, v);
         return new StreetZone.Lot(
            StreetZone.Use.OFFICE,
            v,
            request.seed(),
            HubBuildings.width(v),
            HubBuildings.depth(v),
            HubBuildings.floors(v),
            door,
            face,
            path,
            station,
            request.side(),
            0,
            List.of(),
            path.size(),
            0,
            0L,
            List.of(),
            null,
            null,
            false,
            link
         );
      } else {
         throw new IllegalArgumentException("请选择站场正门朝向");
      }
   }

   static HubPlacement.Placement positioned(StreetZone.Request request, BlockPos door, Direction face, List<Segment> roads) {
      int v = HubBuildings.code(request.civic(), request.size(), request.model());
      if (!request.presets().enabled(v)) {
         throw new IllegalArgumentException("该站场款式已关闭，请在建筑预设中开启或更换款式");
      } else {
         EstateRoads.Contact contact = EstateRoads.contact(roads, door, face, request.style() == 0, HubForecourt.width(v));
         if (contact == null && request.style() == 0) {
            throw new IllegalArgumentException("贴路模式需要正门前方有可接入的街道，请拖动站场或选择独立建造");
         } else {
            StreetZone.Lot lot = site(request, door, face, 0.0, contact == null ? null : contact.gate());
            return new HubPlacement.Placement(lot, contact == null ? Set.of() : Set.of(contact.alignment()));
         }
      }
   }

   static void checkGroundRoads(StreetZone.Lot lot, List<Geometry> nearby) {
      if (!nearby.isEmpty()) {
         HashSet<Cell> occupied = new HashSet<>();

         for (BlockPos p : lot.coverage()) {
            occupied.add(cell(p));
         }

         int y = lot.door().getY();

         for (Geometry g : nearby) {
            if (!Collections.disjoint(g.cells(), occupied)) {
               for (Deck deck : g.decks()) {
                  double low = Math.min(deck.a().y(), Math.min(deck.b().y(), deck.c().y()));
                  double high = Math.max(deck.a().y(), Math.max(deck.b().y(), deck.c().y()));
                  if (!(low > y + 1) && !(high < y - 1)) {
                     Footprint.forEachCell(new Triangle(deck.a(), deck.b(), deck.c()), 16384, px -> {
                        if (!ForceBuild.enabled() && occupied.contains(px)) {
                           throw new IllegalArgumentException("站场与既有道路重叠，请调整位置");
                        }
                     });
                  }
               }
            }
         }
      }
   }

   private static Cell cell(BlockPos p) {
      return new Cell(p.getX(), p.getZ());
   }

   public static HubPlacement.Pick pick(ZoneLayout.Corridor road, Point3 point) {
      double distance = ZoneLayout.nearest(road, point);

      for (int i = 0; i < 8; i++) {
         Station s = road.ribbon().station(distance);
         Point3 delta = point.sub(s.center());
         double norm = Math.hypot(s.rightX(), s.rightZ());
         double nx = s.rightX() / norm;
         double nz = s.rightZ() / norm;
         double lateral = delta.x() * nx + delta.z() * nz;
         Point3 onAxis = Math.abs(nx) > Math.abs(nz)
            ? new Point3(point.x() - lateral / nx, s.center().y(), point.z())
            : new Point3(point.x(), s.center().y(), point.z() - lateral / nz);
         double next = ZoneLayout.nearest(road, onAxis);
         if (Math.abs(next - distance) < 0.01) {
            break;
         }

         distance = next;
      }

      Station s = road.ribbon().station(distance);
      Point3 delta = point.sub(s.center());
      double lateral = (delta.x() * s.rightX() + delta.z() * s.rightZ()) / Math.hypot(s.rightX(), s.rightZ());
      double scale = Math.max(Math.abs(s.rightX()), Math.abs(s.rightZ())) / Math.hypot(s.rightX(), s.rightZ());
      int offset = (int)Math.round((Math.abs(lateral) - road.edge().profile().width() * 0.5) / scale);
      return new HubPlacement.Pick(distance, lateral > 0.0 ? 1 : -1, offset);
   }

   public record Link(BlockPos gate, int lanes, List<Integer> rows, boolean frontage, boolean connected) {
      public static final int MAX_ROWS = 464;

      public Link(BlockPos gate, int lanes, List<Integer> rows, boolean frontage) {
         this(gate, lanes, rows, frontage, true);
      }

      public Link(BlockPos gate, int lanes) {
         this(gate, lanes, List.of(), false);
      }

      public Link(BlockPos gate, int lanes, List<Integer> rows) {
         this(gate, lanes, rows, false);
      }

      public Link(BlockPos gate, int lanes, List<Integer> rows, boolean frontage, boolean connected) {
         if (lanes != 2 && lanes != 4) {
            throw new IllegalArgumentException("接路须为双向两车道或四车道");
         } else if (rows.size() > 464) {
            throw new IllegalArgumentException("站场接路预览超长");
         } else if (connected || frontage && rows.isEmpty()) {
            rows = List.copyOf(rows);
            this.gate = gate;
            this.lanes = lanes;
            this.rows = rows;
            this.frontage = frontage;
            this.connected = connected;
         } else {
            throw new IllegalArgumentException("独立站场接路数据无效");
         }
      }

      public BlockPos end(StreetZone.Lot l) {
         return l.door().relative(l.facing(), this.frontage ? 8 : 7);
      }

      public double width() {
         return this.lanes * 3.5;
      }

      private static void raster(Set<Cell> cells, Segment s, boolean add) {
         Clip clip = new Clip();

         for (Deck deck : RoadEnvelope.decks(s.ribbon(), s.edge().profile(), s.edge().clearance())) {
            clip.face(deck);
            Footprint.forEachCell(new Triangle(deck.a(), deck.b(), deck.c()), 16384, c -> {
               if (add || cells.contains(c)) {
                  if (clip.heights(c.x(), c.z(), c.x() + 1, c.z() + 1)) {
                     if (add) {
                        cells.add(c);
                     } else {
                        cells.remove(c);
                     }
                  }
               }
            });
         }
      }

      int[] preview(StreetZone.Lot lot, Change change) {
         if (!this.connected) {
            return new int[0];
         } else {
            HashSet<Cell> cells = new HashSet<>();

            for (Segment s : change.after()) {
               if (s.edge().profile().id().equals(CrossSection.ESTATE_DRIVE.id())
                  && !change.before().stream().anyMatch(b -> b.edge().alignment().equals(s.edge().alignment()))) {
                  raster(cells, s, true);
               }
            }

            for (Segment sx : change.before()) {
               raster(cells, sx, false);
            }

            int[] mask = new int[464];
            BlockPos start = this.end(lot);
            Direction face = lot.facing();
            int x = face.getStepX();
            int z = face.getStepZ();
            int count = 0;

            for (Cell p : cells) {
               int dx = p.x() - start.getX();
               int dz = p.z() - start.getZ();
               int along = dx * x + dz * z;
               int bit = 16 + dz * x - dx * z;
               if ((!this.frontage || Math.abs(along) > 3 || Math.abs(bit - 16) > lot.width() / 2)
                  && (this.frontage || along != -1 || !(Math.abs(bit - 16) <= Math.ceil(this.width() * 0.5) + 1.0))) {
                  if (along < 0 || along >= 464 || bit < 0 || bit > 31) {
                     throw new IllegalArgumentException("站场接路超出可预览范围，请调整位置");
                  }

                  mask[along] |= 1 << bit;
                  count = Math.max(count, along + 1);
               }
            }

            if (count == 0) {
               throw new IllegalArgumentException("站场没有可用接路，请调整位置");
            } else {
               return Arrays.copyOf(mask, count);
            }
         }
      }

      public boolean anyColumn(StreetZone.Lot lot, LongPredicate visit) {
         BlockPos start = this.end(lot);
         Direction face = lot.facing();
         int x = face.getStepX();
         int z = face.getStepZ();
         if (this.frontage) {
            for (int v = -3; v <= 3; v++) {
               for (int u = 0; u < lot.width(); u++) {
                  BlockPos p = lot.pos(u, 0, v - 8);
                  if (visit.test(BlockPos.asLong(p.getX(), 0, p.getZ()))) {
                     return true;
                  }
               }
            }
         }

         if (!this.connected) {
            return false;
         } else {
            int radius = (int)(this.width() * 0.5);
            int straight = (1 << radius * 2 + 1) - 1 << 16 - radius;
            int n = this.rows.isEmpty() ? Math.min(192, 1 + (this.gate.getX() - start.getX()) * x + (this.gate.getZ() - start.getZ()) * z) : this.rows.size();

            for (int i = 0; i < n; i++) {
               for (int mask = this.rows.isEmpty() ? straight : this.rows.get(i); mask != 0; mask &= mask - 1) {
                  int side = Integer.numberOfTrailingZeros(mask) - 16;
                  if (visit.test(BlockPos.asLong(start.getX() + i * x - side * z, 0, start.getZ() + i * z + side * x))) {
                     return true;
                  }
               }
            }

            return false;
         }
      }
   }

   public record Pick(double distance, int side, int offset) {
   }

   record Placement(StreetZone.Lot lot, Set<UUID> streets) {
   }
}
