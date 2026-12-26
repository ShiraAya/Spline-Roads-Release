package com.sora.splineroads.editor;

import com.mojang.logging.LogUtils;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;
import com.sora.splineroads.rail.MtrRailGeometry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.mtr.core.data.Data;
import org.mtr.core.data.Depot;
import org.mtr.core.data.NameColorDataBase;
import org.mtr.core.data.PathData;
import org.mtr.core.data.Platform;
import org.mtr.core.data.Position;
import org.mtr.core.data.Rail;
import org.mtr.core.data.RailMath;
import org.mtr.core.data.Route;
import org.mtr.core.data.RoutePlatformData;
import org.mtr.core.data.Siding;
import org.mtr.core.data.Station;
import org.mtr.core.data.StationExit;
import org.mtr.core.data.TransportMode;
import org.mtr.core.data.TwoPositionsBase;
import org.mtr.core.operation.DeleteDataRequest;
import org.mtr.core.operation.UpdateDataRequest;
import org.mtr.core.serializer.JsonReader;
import org.mtr.core.serializer.JsonWriter;
import org.mtr.core.serializer.SerializedDataBase;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;
import org.mtr.core.tool.Utilities;
import org.mtr.core.tool.Vector;
import org.mtr.libraries.com.google.gson.JsonElement;
import org.mtr.libraries.com.google.gson.JsonObject;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.mtr.mapping.holder.ServerPlayerEntity;
import org.mtr.mapping.registry.PacketHandler;
import org.mtr.mod.Init;
import org.mtr.mod.packet.PacketDeleteData;
import org.mtr.mod.packet.PacketUpdateData;

final class MetroMtr {
   private final Simulator sim;
   private final MetroPlan plan;
   private final List<Station> stations = new ArrayList<>();
   private final Map<Platform, Station> platforms = new LinkedHashMap<>();
   private final Map<String, Rail> rails = new LinkedHashMap<>();
   private final Set<Position> nodes = new HashSet<>();
   private final MetroMtr.Expansion expansion;

   static String dimension(Object sim) {
      return ((Simulator)sim).dimension;
   }

   private static Position at(BlockPos p) {
      return new Position(p.getX(), p.getY(), p.getZ());
   }

   private static String xyz(Position p) {
      return p.getX() + ", " + p.getY() + ", " + p.getZ();
   }

   private static void require(boolean ok, String detail) {
      if (!ok) {
         throw new IllegalArgumentException(detail);
      }
   }

   static int sidingAngle(Object simulator, BlockPos p) {
      Simulator sim = (Simulator)simulator;
      Object2ObjectOpenHashMap<Position, Rail> outgoing = (Object2ObjectOpenHashMap<Position, Rail>)sim.positionsToRail.get(at(p));
      require(outgoing != null && outgoing.size() == 1, "请选择 MTR 车厂侧线的空闲端点");
      Rail rail = (Rail)outgoing.values().iterator().next();
      require(rail.isSiding() && rail.isValid() && rail.getTransportMode() == TransportMode.TRAIN, "所选端点不属于 MTR 列车侧线");
      return rail.getStartAngle(at(p)).getOpposite().ordinal();
   }

   private static long id(UUID project, int station, int track) {
      String key = "splineroads/metro/" + project + "/" + station + "/" + track;
      return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).getMostSignificantBits();
   }

   private static JsonReader withId(UUID project, int station, int track, NameColorDataBase data) {
      JsonObject json = Utilities.getJsonObjectFromData(data);
      json.addProperty("id", id(project, station, track));
      return new JsonReader(json);
   }

   private static String exitName(int number) {
      StringBuilder name = new StringBuilder();

      while (number > 0) {
         name.append((char)(65 + --number % 26));
         number /= 26;
      }

      return name.reverse().toString();
   }

   private static BlockPos block(Position p) {
      return new BlockPos(Math.toIntExact(p.getX()), Math.toIntExact(p.getY()), Math.toIntExact(p.getZ()));
   }

   private static Platform platform(Simulator sim, Station station, MetroPlan.Site site, int track) {
      Platform platform = (Platform)sim.platformIdMap.get(id(site.id(), 0, track));
      Position a = at(site.platform(-1, track));
      Position b = at(site.platform(1, track));
      require(
         platform != null
            && platform.area == station
            && station.savedRails.contains(platform)
            && platform.getTransportMode() == TransportMode.TRAIN
            && platform.containsPos(a)
            && platform.containsPos(b),
         "原站台位置或归属已变化 · " + station.getName() + " · " + track
      );
      return platform;
   }

   private static Station parent(Simulator sim, MetroPlan.Request request) {
      require(request.mode() == MetroPlan.Mode.EXTEND && request.stops().size() == 1 && !request.sites().isEmpty(), "请选择要增建站台的车站");
      UUID root = request.sites().get(0).root();
      Station station = (Station)sim.stationIdMap.get(id(root, 0, 0));
      require(station != null, "原 MTR 车站不存在，请刷新站表");
      HashSet<UUID> groups = new HashSet<>();

      for (MetroPlan.Site site : request.sites()) {
         require(site.root().equals(root) && groups.add(site.id()), "增建站台组的归属或编号无效");

         for (int track = 1; track <= 2; track++) {
            platform(sim, station, site, track);
         }
      }

      require(groups.contains(root), "缺少原车站记录，请刷新站表");
      return station;
   }

   static MetroPlan.Origin origin(Object simulator, MetroPlan.Request request) {
      Station station = parent((Simulator)simulator, request);
      MetroMtr.Bounds bounds = MetroMtr.Bounds.of(station);
      return new MetroPlan.Origin(block(bounds.min()), block(bounds.max()), station.getName());
   }

   static Consumer<ServerLevel> rename(Object simulator, List<MetroPlan.Site> groups, String before, String after) {
      Simulator sim = (Simulator)simulator;
      Station station = (Station)sim.stationIdMap.get(id(groups.get(0).root(), 0, 0));
      require(station != null && station.getName().equals(before), "MTR 站名已变化或车站不存在，请核对面板");

      for (MetroPlan.Site site : groups) {
         for (int track = 1; track <= 2; track++) {
            platform(sim, station, site, track);
         }
      }

      Station copy = new Station(new JsonReader(Utilities.getJsonObjectFromData(station)), sim);
      copy.setName(after);
      UpdateDataRequest update = new UpdateDataRequest(sim);
      update.addStation(copy);
      PacketUpdateData packet = new PacketUpdateData(update);

      try {
         station.setName(after);
         sim.sync();
         sim.save();
      } catch (LinkageError | RuntimeException var10) {
         station.setName(before);
         sim.sync();
         sim.save();
         throw var10;
      }

      return level -> {
         for (ServerPlayer player : level.players()) {
            try {
               Init.REGISTRY.sendPacketToClient(new ServerPlayerEntity(player), packet);
            } catch (LinkageError | RuntimeException var5x) {
               LogUtils.getLogger().warn("Station refresh deferred to native data request", var5x);
            }
         }
      };
   }

   MetroMtr(Object simulator, UUID project, MetroPlan plan) {
      this.sim = (Simulator)simulator;
      this.plan = plan;
      MetroPlan.Request request = plan.request();
      if (request.mode() == MetroPlan.Mode.EXTEND) {
         Station existing = parent(this.sim, request);
         MetroPlan.Origin origin = plan.origin();
         require(origin != null, "缺少 MTR 站区预览，请重新预览");
         MetroMtr.Bounds before = new MetroMtr.Bounds(at(origin.min()), at(origin.max()));
         this.expansion = new MetroMtr.Expansion(existing, before, before.union(MetroMtr.Bounds.of(plan, 0)));
      } else {
         this.expansion = null;
      }

      boolean link = request.mode() == MetroPlan.Mode.LINK;
      boolean shared = request.mode() == MetroPlan.Mode.SINGLE && request.stops().size() > 1;
      if (!link && this.expansion == null) {
         for (MetroPlan.Stop stop : request.stops()) {
            Station station = new Station(this.sim);
            station.setName(stop.name());
            station.setColor(1937574);
            MetroMtr.Bounds bounds = MetroMtr.Bounds.of(plan, this.stations.size());
            if (shared) {
               for (int i = 1; i < request.stops().size(); i++) {
                  bounds = bounds.union(MetroMtr.Bounds.of(plan, i));
               }
            }

            station.setCorners(bounds.min(), bounds.max());
            int exits = stop.exits().isEmpty() ? 2 : stop.exits().size();

            for (int n = 1; n <= exits; n++) {
               StationExit exit = new StationExit();
               exit.setName(exitName(n));
               station.getExits().add(exit);
            }

            this.stations.add(new Station(withId(project, this.stations.size(), 0, station), this.sim));
            if (shared) {
               break;
            }
         }
      }

      HashSet<Long> ids = new HashSet<>();

      for (MetroPlan.Span span : plan.spans()) {
         Rail rail = MetroRails4.rail(span);
         require(rail.isValid() && this.rails.putIfAbsent(rail.getHexId(), rail) == null, "MTR 轨道重复或无效 · " + span.from().toShortString());
         Position a = at(span.from());
         Position b = at(span.to());
         this.nodes.add(a);
         this.nodes.add(b);
         if (rail.isPlatform()) {
            require(!link, "区间不得包含既有站台轨道");
            int i = span.station();
            int track = span.track();
            MetroPlan.Stop stop = request.stops().get(i);
            Platform platform = new Platform(a, b, TransportMode.TRAIN, this.sim);
            platform.setName(track == 1 ? stop.one() : stop.two());
            platform = new Platform(withId(project, i, track, platform), this.sim);
            Station owner = this.expansion == null ? this.stations.get(shared ? 0 : i) : this.expansion.station();
            boolean inside = this.expansion == null ? owner.inArea(platform.getMidPosition()) : this.expansion.after().contains(platform.getMidPosition());
            require((track == 1 || track == 2) && ids.add(platform.getId()) && inside, "MTR 站台归属无效 · " + stop.name());
            this.platforms.put(platform, owner);
         }
      }

      require(!this.rails.isEmpty(), "未找到要建造的轨道");
      require(this.platforms.size() == (link ? 0 : request.stops().size() * 2), "各站台组需要两条 MTR 站台轨道");
   }

   private static boolean same(SerializedDataBase expected, SerializedDataBase actual) {
      return actual != null && Utilities.getJsonObjectFromData(expected).equals(Utilities.getJsonObjectFromData(actual));
   }

   boolean installed() {
      if (!this.ownsRecords()) {
         return false;
      } else {
         if (this.plan.request().mode() == MetroPlan.Mode.LINK) {
            this.contacts(false);
         }

         return true;
      }
   }

   private boolean ownsRecords() {
      boolean any = this.stations.stream().anyMatch(s -> this.sim.stationIdMap.containsKey(s.getId()))
         || this.platforms.keySet().stream().anyMatch(p -> this.sim.platformIdMap.containsKey(p.getId()))
         || this.rails.keySet().stream().anyMatch(this.sim.railIdMap::containsKey);
      if (this.expansion != null) {
         require(MetroMtr.Bounds.of(this.expansion.station()).equals(this.expansion.bounds(any)), "MTR 站区范围已变化，请核对其他站台组或重新预览");
      }

      if (!any) {
         return false;
      } else {
         for (Station s : this.stations) {
            require(same(s, (SerializedDataBase)this.sim.stationIdMap.get(s.getId())), "MTR 车站缺失或已修改 · " + s.getName());
         }

         this.platforms.forEach((p, s) -> {
            Platform found = (Platform)this.sim.platformIdMap.get(p.getId());
            require(same(p, found) && found.area == this.sim.stationIdMap.get(s.getId()), "MTR 站台缺失或已修改 · " + s.getName() + " " + p.getName());
         });

         for (Rail r : this.rails.values()) {
            require(same(r, (SerializedDataBase)this.sim.railIdMap.get(r.getHexId())), "MTR 轨道缺失、重复或已修改");
         }

         return true;
      }
   }

   private static Angle angle(Direction d) {
      return switch (d) {
         case EAST -> Angle.E;
         case WEST -> Angle.W;
         case SOUTH -> Angle.S;
         case NORTH -> Angle.N;
         default -> throw new IllegalArgumentException("站台方向无效");
      };
   }

   private Rail stationRail(BlockPos from, BlockPos to, Direction travel, boolean platform) {
      Position a = at(from);
      Position b = at(to);
      Rail rail = (Rail)Data.tryGet(this.sim.positionsToRail, a, b);
      require(
         rail != null
            && rail.isValid()
            && rail.getTransportMode() == TransportMode.TRAIN
            && rail.isPlatform() == platform
            && !rail.isSiding()
            && !rail.canTurnBack()
            && rail.getStartAngle(a) == angle(travel)
            && rail.getStartAngle(b) == angle(travel.getOpposite())
            && rail.getSpeedLimitKilometersPerHour(a.compareTo(b) > 0) > 0L
            && Math.abs(rail.railMath.getLength() - from.distManhattan(to)) < 0.01,
         "既有站台或接轨短轨已改变 · " + from.toShortString()
      );
      return rail;
   }

   private Map<Position, MetroMtr.Contact> contacts(boolean undo) {
      MetroPlan.Request request = this.plan.request();
      if (request.mode() != MetroPlan.Mode.LINK) {
         return Map.of();
      } else {
         List<MetroPlan.Site> sites = request.sites();
         require(sites.size() == 2 && !sites.get(0).root().equals(sites.get(1).root()), "请选择两座不同的已建车站");
         HashMap<Position, MetroMtr.Contact> allowed = new HashMap<>();
         HashMap<Long, Integer> used = new HashMap<>();

         for (int i = 0; i < 2; i++) {
            MetroPlan.Site site = sites.get(i);
            Station station = (Station)this.sim.stationIdMap.get(id(site.root(), 0, 0));
            require(station != null && site.stop().equals(request.stops().get(i)), "选定车站不存在或朝向已变 · " + site.stop().name());

            for (int track = 1; track <= 2; track++) {
               Platform platform = platform(this.sim, station, site, track);
               int sign = track == 1 ? 1 : -1;
               Direction travel = sign > 0 ? site.forward() : site.forward().getOpposite();
               BlockPos p = site.platform(-sign, track);
               BlockPos q = site.platform(sign, track);
               this.stationRail(p, q, travel, true);
               used.put(platform.getId(), i);

               for (int side : new int[]{-1, 1}) {
                  if (side == request.linkSide(i) || (i == 0 ? request.access() : request.turnback())) {
                     Direction out = side > 0 ? site.forward() : site.forward().getOpposite();
                     BlockPos node = site.node(side, track);
                     BlockPos pad = site.platform(side, track);
                     boolean leaves = side == sign;
                     Rail stub = leaves ? this.stationRail(pad, node, travel, false) : this.stationRail(node, pad, travel, false);
                     int found = 0;

                     for (MetroPlan.Span span : this.plan.spans()) {
                        if (node.equals(span.from()) || node.equals(span.to())) {
                           require(
                              span.kind() == MetroPlan.Kind.MAIN
                                 && span.track() == request.track(i, track)
                                 && node.equals(leaves ? span.from() : span.to())
                                 && (leaves ? span.angle1() : span.angle2()) == angle(out).ordinal(),
                              "接轨方向或股道错误 · " + node.toShortString()
                           );
                           found++;
                        }
                     }

                     require(found == 1 && allowed.put(at(node), new MetroMtr.Contact(node, out, stub)) == null, "接轨端缺失或重复 · " + node.toShortString());
                  }
               }
            }
         }

         if (undo) {
            java.util.Iterator<?> var27 = this.sim.routes.iterator();

            while (var27.hasNext()) {
               Route route = (Route)var27.next();
               Integer previous = null;
               java.util.Iterator<?> var30 = route.getRoutePlatforms().iterator();

               while (var30.hasNext()) {
                  RoutePlatformData stop = (RoutePlatformData)var30.next();
                  Integer current = stop.platform == null ? null : used.get(stop.platform.getId());
                  require(previous == null || current == null || previous.equals(current), "该区间已编入 MTR 运营线路，请先解除线路 · " + route.getName());
                  previous = current;
               }
            }
         }

         return allowed;
      }
   }

   private void validateExpansion(boolean undo) {
      Station station = this.expansion.station();
      if (!undo) {
         TreeSet<String> taken = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
         java.util.Iterator<?> pad = station.savedRails.iterator();

         while (pad.hasNext()) {
            Platform padx = (Platform)pad.next();
            taken.add(padx.getName().strip());
         }

         for (Platform padx : this.platforms.keySet()) {
            require(taken.add(padx.getName().strip()), "原车站已有同编号站台 · " + station.getName() + " · " + padx.getName());
         }
      }

      java.util.Iterator<?> var6 = this.sim.platforms.iterator();

      while (var6.hasNext()) {
         Platform pad = (Platform)var6.next();
         Position mid = pad.getMidPosition();
         if (!this.expansion.before().contains(mid)
            && this.expansion.after().contains(mid)
            && (!undo || !this.platforms.keySet().stream().anyMatch(p -> p.getId() == pad.getId()))) {
            throw new IllegalArgumentException("扩展站区包含其他 MTR 站台 · " + pad.getName() + " · " + xyz(mid));
         }
      }
   }

   private void validate(boolean undo, Set<BlockPos> footprint) {
      require(undo == this.ownsRecords(), undo ? "MTR 记录已被删除，保留实体" : "已安装此地铁工程");
      if (this.expansion != null) {
         this.validateExpansion(undo);
      }

      Map<Position, MetroMtr.Contact> contacts = this.contacts(undo);
      BlockPos siding = this.plan.request().siding();
      Position link = siding == null ? null : at(siding);
      Rail existing = null;
      if (link != null) {
         require(this.nodes.contains(link), "未接入所选车厂侧线");
         Object2ObjectOpenHashMap<Position, Rail> outgoing = (Object2ObjectOpenHashMap<Position, Rail>)this.sim.positionsToRail.get(link);
         if (outgoing != null) {
            java.util.Iterator<?> p = outgoing.values().iterator();

            while (p.hasNext()) {
               Rail rail = (Rail)p.next();
               if (rail.isSiding() && rail.getTransportMode() == TransportMode.TRAIN) {
                  existing = rail;
               }
            }
         }

         require(existing != null && existing.isValid(), "所选车厂侧线已经变化");
         int angle = existing.getStartAngle(link).getOpposite().ordinal();

         for (MetroPlan.Span s : this.plan.spans()) {
            if (s.from().equals(siding)) {
               require(s.angle1() == angle, "车厂侧线出库方向不符");
            }

            if (s.to().equals(siding)) {
               require(s.angle2() == angle, "车厂侧线回库方向不符");
            }
         }
      }

      for (Position node : this.nodes) {
         Object2ObjectOpenHashMap<Position, Rail> outgoing = (Object2ObjectOpenHashMap<Position, Rail>)this.sim.positionsToRail.get(node);
         if (outgoing != null) {
            java.util.Iterator<?> var35 = outgoing.values().iterator();

            while (var35.hasNext()) {
               Rail rail = (Rail)var35.next();
               MetroMtr.Contact contact = contacts.get(node);
               if ((!undo || !this.rails.containsKey(rail.getHexId())) && (!node.equals(link) || rail != existing) && (contact == null || rail != contact.stub && !com.sora.splineroads.graph.ForceBuild.enabled())
                  )
                {
                  throw new IllegalArgumentException("节点已有其他 MTR 轨道 · " + xyz(node));
               }
            }
         }
      }

      if (undo) {
         int expected = this.plan.request().mode() == MetroPlan.Mode.SINGLE ? this.platforms.size() : 2;

         for (Station station : this.stations) {
            require(((Station)this.sim.stationIdMap.get(station.getId())).savedRails.size() == expected, "车站已有其他站台 · " + station.getName());
         }

         for (Platform p : this.platforms.keySet()) {
            require(((Platform)this.sim.platformIdMap.get(p.getId())).routes.isEmpty(), "站台已编入 MTR 运营线路，请先解除线路");
         }

         java.util.Iterator<?> var23 = this.sim.depots.iterator();

         while (var23.hasNext()) {
            Depot depot = (Depot)var23.next();
            java.util.Iterator<?> var36 = depot.getPath().iterator();

            while (var36.hasNext()) {
               PathData edge = (PathData)var36.next();
               this.requireUnused(edge);
            }
         }

         var23 = this.sim.sidings.iterator();

         while (var23.hasNext()) {
            Siding yard = (Siding)var23.next();
            if (yard.getTransportMode() == TransportMode.TRAIN) {
               JsonObject data = new JsonObject();
               yard.serializeFullData(new JsonWriter(data));

               for (String key : List.of("pathSidingToMainRoute", "pathMainRouteToSiding")) {
                  for (JsonElement entry : data.getAsJsonArray(key)) {
                     this.requireUnused(new PathData(new JsonReader(entry)));
                  }
               }
            }
         }
      } else {
         java.util.Iterator<?> var17 = this.sim.stations.iterator();

         while (var17.hasNext()) {
            Station area = (Station)var17.next();
            if (this.expansion == null || area != this.expansion.station()) {
               for (Platform p : this.platforms.keySet()) {
                  require(!area.inArea(p.getMidPosition()), "站台落在既有 MTR 车站内 · " + area.getName());
               }
            }
         }

         var17 = this.sim.platforms.iterator();

         while (var17.hasNext()) {
            Platform p = (Platform)var17.next();

            for (Station area : this.stations) {
               require(!area.inArea(p.getMidPosition()), "新站范围包含既有 MTR 站台 · " + p.getName());
            }
         }
      }

      if (!com.sora.splineroads.graph.ForceBuild.enabled()) this.clearance(footprint, existing, siding, contacts.values());
   }

   private void requireUnused(PathData edge) {
      String id = TwoPositionsBase.getHexId(edge.getOrderedPosition1(), edge.getOrderedPosition2());
      require(!this.rails.containsKey(id), "MTR 车厂仍在使用本段轨道，请先解除出入库路径");
   }

   private void clearance(Set<BlockPos> blocks, Rail existing, BlockPos siding, Collection<MetroMtr.Contact> contacts) {
      if (!blocks.isEmpty() && !this.sim.rails.isEmpty()) {
         int x0 = Integer.MAX_VALUE;
         int x1 = Integer.MIN_VALUE;
         int y0 = x0;
         int y1 = x1;
         int z0 = x0;
         int z1 = x1;

         Iterable<BlockPos> limits = blocks instanceof HubRails.Volume volume ? List.of(volume.lo, volume.hi) : blocks;
         for (BlockPos p : limits) {
            x0 = Math.min(p.getX(), x0);
            x1 = Math.max(p.getX(), x1);
            y0 = Math.min(p.getY(), y0);
            y1 = Math.max(p.getY(), y1);
            z0 = Math.min(p.getZ(), z0);
            z1 = Math.max(p.getZ(), z1);
         }

         IdentityHashMap<Rail, MetroMtr.Contact> shared = new IdentityHashMap<>();

         for (MetroMtr.Contact contact : contacts) {
            shared.put(contact.stub, contact);
         }

         MutableBlockPos probe = new MutableBlockPos();
         java.util.Iterator<?> var31 = this.sim.rails.iterator();

         while (var31.hasNext()) {
            Rail rail = (Rail)var31.next();
            if (!this.rails.containsKey(rail.getHexId())) {
               MetroMtr.Contact contact = shared.get(rail);
               RailMath m = rail.railMath;
               if (MtrRailGeometry.overlaps(m, x0, x1, y0, y1, z0, z1)) {
                  int n = (int)Math.ceil(2.0 * m.getLength());

                  for (int i = 0; i <= n; i++) {
                     Vector v = m.getPosition(i * 0.5, false);
                     int x = (int)Math.floor(v.x);
                     int y = (int)Math.floor(v.y);
                     int z = (int)Math.floor(v.z);
                     if (rail != existing || !(siding.distToCenterSqr(v.x, v.y, v.z) <= 36.0)) {
                        for (int h = -1; h <= 3; h++) {
                           for (int j = -1; j <= 1; j++) {
                              for (int k = -1; k <= 1; k++) {
                                 if (blocks.contains(probe.set(x + j, y + h, z + k)) && (contact == null || !contact.joins(probe))) {
                                    throw new IllegalArgumentException("施工范围与既有 MTR 轨道净空相交 · " + probe.toShortString());
                                 }
                              }
                           }
                        }
                     }
                  }
               }
            }
         }
      }
   }

   Consumer<ServerLevel> apply(boolean undo, boolean dryRun, Set<BlockPos> footprint) {
      this.validate(undo, footprint);
      if (dryRun) {
         return null;
      } else {
         Consumer<ServerLevel> notify = this.packets(undo);
         List<Station> areas = undo ? this.stations.stream().map(s -> (Station)this.sim.stationIdMap.get(s.getId())).toList() : this.stations;
         Collection<Platform> pads = (Collection<Platform>)(undo
            ? this.platforms.keySet().stream().map(p -> (Platform)this.sim.platformIdMap.get(p.getId())).toList()
            : this.platforms.keySet());
         Collection<Rail> tracks = (Collection<Rail>)(undo ? this.rails.keySet().stream().<Rail>map(this.sim.railIdMap::get).toList() : this.rails.values());

         try {
            this.set(areas, pads, tracks, !undo);
            require(this.installed() != undo, "MTR 未能同步完整站区与轨道");
            this.sim.save();
            return notify;
         } catch (LinkageError | RuntimeException var9) {
            this.set(areas, pads, tracks, undo);
            this.sim.save();
            throw var9;
         }
      }
   }

   private void set(Collection<Station> areas, Collection<Platform> pads, Collection<Rail> tracks, boolean add) {
      if (this.expansion != null && this.expansion.changed()) {
         this.expansion.bounds(add).resize(this.expansion.station());
      }

      if (add) {
         this.sim.stations.addAll(areas);
         this.sim.platforms.addAll(pads);
         this.sim.rails.addAll(tracks);
      } else {
         this.sim.platforms.removeAll(pads);
         this.sim.stations.removeAll(areas);
         this.sim.rails.removeAll(tracks);
      }

      this.sim.sync();
   }

   private Consumer<ServerLevel> packets(boolean undo) {
      ArrayList<PacketHandler> messages = new ArrayList<>();
      ArrayList<SerializedDataBase> all = new ArrayList<>();
      all.addAll(this.rails.values());
      all.addAll(this.stations);
      all.addAll(this.platforms.keySet());
      PacketUpdateData resize = null;
      if (this.expansion != null && this.expansion.changed()) {
         JsonObject current = Utilities.getJsonObjectFromData(this.expansion.station());
         Station changed = new Station(new JsonReader(current), this.sim);
         this.expansion.bounds(!undo).resize(changed);
         if (undo) {
            UpdateDataRequest request = new UpdateDataRequest(this.sim);
            request.addStation(changed);
            resize = new PacketUpdateData(request);
         } else {
            all.add(0, changed);
         }
      }

      for (int start = 0; start < all.size(); start += 24) {
         UpdateDataRequest update = new UpdateDataRequest(this.sim);
         DeleteDataRequest remove = new DeleteDataRequest();

         for (SerializedDataBase record : all.subList(start, Math.min(start + 24, all.size()))) {
            if (record instanceof Station s) {
               if (undo) {
                  remove.addStationId(s.getId());
               } else {
                  update.addStation(s);
               }
            }

            if (record instanceof Platform p) {
               if (undo) {
                  remove.addPlatformId(p.getId());
               } else {
                  update.addPlatform(p);
               }
            }

            if (record instanceof Rail r) {
               if (undo) {
                  remove.addRailId(r.getHexId());
               } else {
                  update.addRail(r);
               }
            }
         }

         messages.add((PacketHandler)(undo ? new PacketDeleteData(remove) : new PacketUpdateData(update)));
      }

      if (resize != null) {
         messages.add(resize);
      }

      return level -> {
         for (ServerPlayer player : level.players()) {
            try {
               ServerPlayerEntity target = new ServerPlayerEntity(player);

               for (PacketHandler message : messages) {
                  Init.REGISTRY.sendPacketToClient(target, message);
               }
            } catch (LinkageError | RuntimeException var7x) {
               LogUtils.getLogger().warn("MTR client refresh failed, awaiting native data request", var7x);
            }
         }
      };
   }

   private record Bounds(Position min, Position max) {
      static MetroMtr.Bounds of(Station live) {
         return new MetroMtr.Bounds(new Position(live.getMinX(), live.getMinY(), live.getMinZ()), new Position(live.getMaxX(), live.getMaxY(), live.getMaxZ()));
      }

      static MetroMtr.Bounds of(MetroPlan plan, int i) {
         MetroPlan.Request request = plan.request();
         MetroPlan.Stop stop = request.stops().get(i);
         int extent = request.length(i) / 2 + 2;
         int width = stop.length() == 0 ? 17 : stop.halfWidth() + 1;
         int dx = plan.forward().getStepX() == 0 ? width : extent;
         int dz = plan.forward().getStepZ() == 0 ? width : extent;
         BlockPos center = stop.center();
         int floor = stop.length() == 0 ? -2 : Math.min(-2, stop.hallY() - center.getY() - 1);
         return new MetroMtr.Bounds(MetroMtr.at(center.offset(-dx, floor, -dz)), MetroMtr.at(center.offset(dx, Math.max(12, 4 - stop.offset()), dz)));
      }

      MetroMtr.Bounds union(MetroMtr.Bounds other) {
         return new MetroMtr.Bounds(Position.getMin(this.min, other.min), Position.getMax(this.max, other.max));
      }

      boolean contains(Position p) {
         return Utilities.isBetween(p, this.min, this.max, 0.0);
      }

      void resize(Station s) {
         JsonObject json = Utilities.getJsonObjectFromData(s);
         Position a = new Position(new JsonReader(json.getAsJsonObject("position1")));
         Position b = new Position(new JsonReader(json.getAsJsonObject("position2")));
         boolean x = a.getX() <= b.getX();
         boolean y = a.getY() <= b.getY();
         boolean z = a.getZ() <= b.getZ();
         s.setCorners(
            new Position((x ? this.min : this.max).getX(), (y ? this.min : this.max).getY(), (z ? this.min : this.max).getZ()),
            new Position((x ? this.max : this.min).getX(), (y ? this.max : this.min).getY(), (z ? this.max : this.min).getZ())
         );
      }
   }

   private record Contact(BlockPos node, Direction outward, Rail stub) {
      boolean joins(BlockPos p) {
         return (p.getX() - this.node.getX()) * this.outward.getStepX() + (p.getZ() - this.node.getZ()) * this.outward.getStepZ() == 1;
      }
   }

   private record Expansion(Station station, MetroMtr.Bounds before, MetroMtr.Bounds after) {
      MetroMtr.Bounds bounds(boolean added) {
         return added ? this.after : this.before;
      }

      boolean changed() {
         return !this.before.equals(this.after);
      }
   }
}
