package com.sora.splineroads.editor;

import com.sora.splineroads.graph.CrossSection;
import com.sora.splineroads.graph.JunctionMarkings;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadEnvelope;
import com.sora.splineroads.graph.RoadFixtures;
import com.sora.splineroads.graph.RoadForm;
import com.sora.splineroads.graph.RoadGraph;
import com.sora.splineroads.graph.RoadJunctions;
import com.sora.splineroads.graph.RoadPaint;
import com.sora.splineroads.graph.RoadRibbon;
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap.Entry;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

final class CartographicMesh {
   private static final int[] COLORS = new int[]{
      -13289411, -6579050, -9211538, -4605522, -6182227, -9022150, -9860799, -9285321, -11372741, -3435354, -8350827, -1118486
   };
   final List<CartographicMesh.Face> faces = new ArrayList<>();
   double minX = Double.POSITIVE_INFINITY;
   double minY = this.minX;
   double minZ = this.minX;
   double maxX = -this.minX;
   double maxY = -this.minX;
   double maxZ = -this.minX;
   static final int FORMAT = 7;
   // Two bits in each face describe map appearance independently of its DH material.
   private static final byte BURIED = 1, STREET = 2, VIADUCT = 3;
   private byte mapLayer;
   private static byte roadLayer(RoadGraph.Edge edge, double meter) {
      if (edge.structure().tunnel()) return BURIED;
      for (var span : edge.excavation().spans()) {
         if (span.roof() && meter >= span.from() && meter < span.to()) return BURIED;
      }
      if (edge.structure() == RoadGraph.Structure.ELEVATED
            || edge.supports().raised(meter, -1) || edge.supports().raised(meter, 1)) return VIADUCT;
      return STREET;
   }
   private static final CartographicMesh.Material[] MATERIALS = CartographicMesh.Material.values();
   private final Map<Long, List<CartographicMesh.Face>> byChunk = new HashMap<>();

   byte[] encode() throws IOException {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();

      try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new DeflaterOutputStream(bytes)))) {
         out.writeInt(FORMAT);
         out.writeInt(this.faces.size());

         for (CartographicMesh.Face f : this.faces) {
            RoadEnvelope.Deck d = f.triangle();
            out.writeByte(f.material().ordinal() | (f.layer() << 5) | (f.groundMarking() ? 128 : 0));
            out.writeInt(f.color());

            for (Point3 p : List.of(d.a(), d.b(), d.c())) {
               out.writeDouble(p.x());
               out.writeDouble(p.y());
               out.writeDouble(p.z());
            }

            out.writeFloat((float)d.thickness());
         }
      }

      return bytes.toByteArray();
   }

   static CartographicMesh decode(byte[] bytes) throws IOException {
      CartographicMesh mesh = new CartographicMesh();

      try (DataInputStream in = new DataInputStream(new BufferedInputStream(new InflaterInputStream(new ByteArrayInputStream(bytes))))) {
         if (in.readInt() != FORMAT) {
            throw new IOException("Road mesh version");
         }

         int count = in.readInt();
         if (count < 0 || count > 1000000) {
            throw new IOException("Road mesh size");
         }

         for (int i = 0; i < count; i++) {
            int flags = in.readUnsignedByte();
            int m = flags & 31;
            mesh.mapLayer = (byte)((flags >> 5) & 3);
            int rgb = in.readInt();
            if (m >= MATERIALS.length) {
               throw new IOException("Road material");
            }

            Point3 a = point(in);
            Point3 b = point(in);
            Point3 c = point(in);
            float depth = in.readFloat();
            if (!Float.isFinite(depth)
               || Math.abs(depth) > 4096.0F
               || Math.max(Math.abs(a.x() - b.x()), Math.abs(a.z() - b.z())) > 4096.0
               || Math.max(Math.abs(a.x() - c.x()), Math.abs(a.z() - c.z())) > 4096.0) {
               throw new IOException("Road face bounds");
            }

            mesh.add(new RoadEnvelope.Deck(a, b, c, 0.0, -1, depth), MATERIALS[m], rgb, (flags & 128) != 0);
         }

         if (in.read() != -1) {
            throw new IOException("Road mesh trailing data");
         }
      }

      return mesh;
   }

   private static Point3 point(DataInputStream in) throws IOException {
      double x = in.readDouble();
      double y = in.readDouble();
      double z = in.readDouble();
      if (Double.isFinite(x)
         && Double.isFinite(y)
         && Double.isFinite(z)
         && !(Math.abs(x) > 3.0000016E7)
         && !(Math.abs(z) > 3.0000016E7)
         && !(Math.abs(y) > 8192.0)) {
         return new Point3(x, y, z);
      } else {
         throw new IOException("Road coordinate");
      }
   }

   Set<Long> chunks() {
      return this.byChunk.keySet();
   }

   static CartographicMesh capture(SpatialRoads index, UUID id) {
      CartographicMesh mesh = new CartographicMesh();
      SpatialRoads.Geometry geometry = index.get(id);
      RoadGraph.Segment s = geometry.segment();
      RoadGraph.Edge edge = s.edge();
      CrossSection profile = edge.profile();

      for (RoadEnvelope.Deck face : index.solid(id)) {
         mesh.add(face, CartographicMesh.Material.ASPHALT, 0);
      }

      mesh.mapLayer = roadLayer(edge, 0);
      RoadForm form = edge.surfaceForm();
      if (form != null && !form.faces().isEmpty()) {
         Point3 o = s.start().position();

         for (RoadForm.Face f : form.faces()) {
            CartographicMesh.Material material = switch (f.layer()) {
               case PAINT -> CartographicMesh.Material.INK;
               case DECK, BUS_PAVEMENT, CYCLE_PAVEMENT -> CartographicMesh.Material.ASPHALT;
               case WALK -> CartographicMesh.Material.PAVING;
               case SOIL -> CartographicMesh.Material.SOIL;
               case LEAVES -> CartographicMesh.Material.GREEN;
               case WALL -> CartographicMesh.Material.CONCRETE;
               case METAL -> CartographicMesh.Material.STEEL;
            };
            if (material != null) {
               RoadEnvelope.Deck face = new RoadEnvelope.Deck(o.add(f.a()), o.add(f.b()), o.add(f.c()), 0.0, -1, Math.max(0.018, f.solidDepth()));
               mesh.add(face, material, material == CartographicMesh.Material.INK ? f.color() : COLORS[material.ordinal()], form.groundMarking(f));
            }
         }
      } else {
         RoadRibbon path = index.ribbon(id);
         double left = -profile.width() / 2.0;

         for (CrossSection.Band band : profile.bands()) {
            double right = left + band.width();

            CartographicMesh.Material material = switch (band.kind()) {
               case WALK -> CartographicMesh.Material.PAVING;
               case PLANTING -> CartographicMesh.Material.GREEN;
               case RAILBED -> CartographicMesh.Material.RAILBED;
               case BARRIER, NOISE_WALL, MEDIAN, CURB -> CartographicMesh.Material.CONCRETE;
               default -> CartographicMesh.Material.ASPHALT;
            };
            if (material != null) {
               Point3 previousLeft = null;
               Point3 previousRight = null;
               double previousMeter = 0.0;
               double center = (left + right) / 2.0;

               for (RoadRibbon.Station row : path.stations()) {
                  RoadRibbon.Station frame = path.band(row, center);
                  Point3 lift = new Point3(0.0, band.height(), 0.0);
                  Point3 a = frame.at(left).add(lift);
                  Point3 b = frame.at(right).add(lift);
                  if (previousLeft != null) {
                     CartographicMesh.Material surface = path.asphaltSurface(band, (previousMeter + row.length()) / 2.0, center)
                        ? CartographicMesh.Material.ASPHALT
                        : material;
                     mesh.mapLayer = roadLayer(edge, (previousMeter + row.length()) * 0.5);
                     mesh.face(previousLeft, previousRight, b, 0.2, surface);
                     mesh.face(previousLeft, b, a, 0.2, surface);
                  }

                  previousLeft = a;
                  previousRight = b;
                  previousMeter = row.length();
               }
            }

            left = right;
         }

         for (RoadPaint.Strip stripe : RoadPaint.strips(s, geometry.ribbon(), path)) {
            Point3 lift = new Point3(0.0, stripe.lift() + 0.06, 0.0);
            RoadRibbon.Station a = stripe.a();
            RoadRibbon.Station b = stripe.b();
            Point3 al = a.at(stripe.left()).add(lift);
            Point3 ar = a.at(stripe.right()).add(lift);
            Point3 bl = b.at(stripe.left()).add(lift);
            Point3 br = b.at(stripe.right()).add(lift);
            mesh.add(new RoadEnvelope.Deck(al, ar, br, 0.0, -1, 0.01), CartographicMesh.Material.INK, stripe.color());
            mesh.add(new RoadEnvelope.Deck(al, br, bl, 0.0, -1, 0.01), CartographicMesh.Material.INK, stripe.color());
         }
      }

      mesh.mapLayer = roadLayer(edge, 0);
      HashSet<RoadJunctions.Hub> hubs = new HashSet<>();
      index.gatherHubs(geometry, hubs);

      for (RoadJunctions.Hub hub : hubs) {
         if (hub.node().oneSide() && !hub.boards().isEmpty() && !profile.id().equals(CrossSection.ESTATE_DRIVE.id())) {
            List<RoadGraph.Segment> arms = hub.cuts().keySet().stream().map(index::get).filter(Objects::nonNull).map(SpatialRoads.Geometry::segment).toList();
            if (arms.stream().noneMatch(ax -> ax.edge().id().compareTo(id) < 0 && !ax.edge().profile().id().equals(CrossSection.ESTATE_DRIVE.id()))
               && RoadJunctions.estateEntrance(hub.node(), arms)) {
               mesh.fixtures(hub.boards());
            }
         }

         for (RoadEnvelope.Deck face : hub.deck()) {
            if (face.strip() != -2) {
               mesh.add(face, CartographicMesh.Material.ASPHALT);
            }
         }

         for (JunctionMarkings.Patch patch : hub.paint()) {
            CartographicMesh.Material material = switch (patch.kind()) {
               case WALK -> CartographicMesh.Material.PAVING;
               case CURB, WALK_WALL, DIVIDER -> CartographicMesh.Material.CONCRETE;
               case GREEN_DIVIDER -> CartographicMesh.Material.GREEN;
               default -> CartographicMesh.Material.INK;
            };

            int color = switch (patch.kind()) {
               case TACTILE -> -1984439;
               case TACTILE_RIDGE -> -1588381;
               default -> COLORS[material.ordinal()];
            };
            double lift = material == CartographicMesh.Material.INK ? 0.06 : 0.0;
            Point3 up = new Point3(0.0, lift, 0.0);
            Point3 a = patch.a().add(up);
            Point3 b = patch.b().add(up);
            Point3 c = patch.c().add(up);
            Point3 d = patch.d().add(up);
            mesh.add(new RoadEnvelope.Deck(a, b, c, 0.0, -1, 0.02), material, color);
            if (!a.equals(d)) {
               mesh.add(new RoadEnvelope.Deck(a, c, d, 0.0, -1, 0.02), material, color);
            }
         }
      }

      mesh.fixtures(index.fixtures(id));
      return mesh;
   }

   private void fixtures(List<RoadFixtures.Part> parts) {
      for (RoadFixtures.Part part : parts) {
         if (part.visible() && (!(part.height() < 0.055) || !(part.width() < 0.12))) {
            CartographicMesh.Material material = switch (part.surface()) {
               case METAL, SIGN_METAL -> CartographicMesh.Material.STEEL;
               case GLASS -> CartographicMesh.Material.GLASS;
               case SOIL -> CartographicMesh.Material.SOIL;
               case LEAVES, OAK_LEAVES, SPRUCE_LEAVES, BIRCH_LEAVES -> CartographicMesh.Material.LEAVES;
               case CHERRY_LEAVES -> CartographicMesh.Material.CHERRY;
               case OAK_LOG, BIRCH_LOG, SPRUCE_LOG, CHERRY_LOG -> CartographicMesh.Material.LOG;
               case PAINT, ROAD_MARKING, SIGN_BOARD, TOLL_STRUCTURE -> !part.solid() && !(part.height() > 0.09) ? null : CartographicMesh.Material.CONCRETE;
               case CONCRETE, PIER -> CartographicMesh.Material.CONCRETE;
               case ROAD_PAVEMENT -> CartographicMesh.Material.ASPHALT;
               case LAMP, TOLL_BEACON -> CartographicMesh.Material.PAVING;
            };
            if (material != null) {
               boolean marking = part.surface() == RoadFixtures.Surface.ROAD_MARKING;
               List<Point3> top = part.top();
               double depth = Math.max(0.05, part.height() * (part.up() == null ? 1.0 : Math.abs(part.up().y())));
               int color = part.surface() == RoadFixtures.Surface.ROAD_PAVEMENT ? 0 : part.color();
               this.add(new RoadEnvelope.Deck(top.get(0), top.get(1), top.get(2), 0.0, -1, depth), material, color, marking);
               this.add(new RoadEnvelope.Deck(top.get(0), top.get(2), top.get(3), 0.0, -1, depth), material, color, marking);
               if (part.up() != null && Math.hypot(part.up().x(), part.up().z()) > 0.01) {
                  List<Point3> bottom = part.bottom();

                  for (int i = 0; i < 4; i++) {
                     int j = (i + 1) % 4;
                     this.add(new RoadEnvelope.Deck(bottom.get(i), bottom.get(j), top.get(j), 0.0, -1, 0.05), material, COLORS[material.ordinal()], marking);
                     this.add(new RoadEnvelope.Deck(bottom.get(i), top.get(j), top.get(i), 0.0, -1, 0.05), material, COLORS[material.ordinal()], marking);
                  }
               }
            }
         }
      }
   }

   private void face(Point3 a, Point3 b, Point3 c, double depth, CartographicMesh.Material material) {
      this.add(new RoadEnvelope.Deck(a, b, c, 0.0, -1, depth), material);
   }

   private void add(RoadEnvelope.Deck d, CartographicMesh.Material material) {
      this.add(d, material, COLORS[material.ordinal()]);
   }

   private void add(RoadEnvelope.Deck d, CartographicMesh.Material material, int color) {
      this.add(d, material, color, material == CartographicMesh.Material.INK);
   }

   private void add(RoadEnvelope.Deck d, CartographicMesh.Material material, int color, boolean groundMarking) {
      Point3 a = d.a();
      Point3 b = d.b();
      Point3 c = d.c();
      int west = (int)Math.floor(Math.min(a.x(), Math.min(b.x(), c.x())));
      int east = (int)Math.ceil(Math.max(a.x(), Math.max(b.x(), c.x()))) - 1;
      int north = (int)Math.floor(Math.min(a.z(), Math.min(b.z(), c.z())));
      int south = (int)Math.ceil(Math.max(a.z(), Math.max(b.z(), c.z()))) - 1;
      CartographicMesh.Face face = new CartographicMesh.Face(d, material, color, groundMarking,
         material == Material.ASPHALT ? mapLayer : (byte)0);
      this.faces.add(face);
      this.minX = Math.min(this.minX, Math.min(a.x(), Math.min(b.x(), c.x())));
      this.maxX = Math.max(this.maxX, Math.max(a.x(), Math.max(b.x(), c.x())));
      this.minY = Math.min(this.minY, Math.min(a.y(), Math.min(b.y(), c.y())) - d.thickness());
      this.maxY = Math.max(this.maxY, Math.max(a.y(), Math.max(b.y(), c.y())));
      this.minZ = Math.min(this.minZ, Math.min(a.z(), Math.min(b.z(), c.z())));
      this.maxZ = Math.max(this.maxZ, Math.max(a.z(), Math.max(b.z(), c.z())));
      if (material != CartographicMesh.Material.INK) {
         for (int x = west >> 4; x <= east >> 4; x++) {
            for (int z = north >> 4; z <= south >> 4; z++) {
               this.byChunk.computeIfAbsent(ChunkPos.asLong(x, z), k -> new ArrayList<>()).add(face);
            }
         }
      }
   }

   record Face(RoadEnvelope.Deck triangle, CartographicMesh.Material material, int color, boolean groundMarking, byte layer) {
      double lodLift() {
         if (this.material != CartographicMesh.Material.ASPHALT && this.material != CartographicMesh.Material.PAVING) {
            return (this.material == CartographicMesh.Material.GREEN || this.material == CartographicMesh.Material.CONCRETE)
                  && this.triangle.thickness() < 0.05
               ? 0.065
               : 0.018;
         } else {
            return 0.055;
         }
      }
   }

   static enum Material {
      ASPHALT(Blocks.GRAY_CONCRETE),
      PAVING(Blocks.SMOOTH_STONE),
      RAILBED(Blocks.GRAVEL),
      CONCRETE(Blocks.LIGHT_GRAY_CONCRETE),
      STEEL(Blocks.IRON_BLOCK),
      SOIL(Blocks.DIRT),
      GREEN(Blocks.MOSS_BLOCK),
      LOG(Blocks.OAK_LOG),
      LEAVES(Blocks.OAK_LEAVES),
      CHERRY(Blocks.CHERRY_LEAVES),
      GLASS(Blocks.LIGHT_GRAY_STAINED_GLASS),
      INK(Blocks.WHITE_CONCRETE);

      final BlockState state;

      private Material(Block block) {
         this.state = block.defaultBlockState();
      }
   }

   static final class Tile {
      private final Int2ObjectOpenHashMap<CartographicMesh.Material> cells = new Int2ObjectOpenHashMap();
      final int[] tops = new int[256];
      private final byte[] roads = new byte[256];

      BlockState overlay(int column) {
         return switch (roads[column]) {
            case STREET -> Blocks.GRAY_CONCRETE.defaultBlockState();
            case VIADUCT -> Blocks.LIGHT_GRAY_CONCRETE.defaultBlockState();
            case BURIED -> Blocks.YELLOW_TERRACOTTA.defaultBlockState();
            default -> null;
         };
      }
      int highest = Integer.MIN_VALUE;
      int lowest = Integer.MAX_VALUE;

      Tile(long chunk, List<CartographicMesh> meshes) {
         Arrays.fill(this.tops, Integer.MIN_VALUE);
         ChunkPos pos = new ChunkPos(chunk);
         Int2FloatOpenHashMap elevations = new Int2FloatOpenHashMap();
         elevations.defaultReturnValue(Float.NEGATIVE_INFINITY);

         double[] decks = new double[256];
         Arrays.fill(decks, Double.NEGATIVE_INFINITY);
         for (CartographicMesh m : meshes) {
            for (CartographicMesh.Face face : m.byChunk.getOrDefault(chunk, List.of())) {
               this.raster(pos, face, elevations, decks);
            }
         }
      }

      private void raster(ChunkPos pos, CartographicMesh.Face f, Int2FloatOpenHashMap elevations, double[] decks) {
         RoadEnvelope.Deck d = f.triangle();
         Point3 a = d.a();
         Point3 b = d.b();
         Point3 c = d.c();
         int west = Math.max(pos.getMinBlockX(), (int)Math.floor(Math.min(a.x(), Math.min(b.x(), c.x()))));
         int east = Math.min(pos.getMaxBlockX(), (int)Math.ceil(Math.max(a.x(), Math.max(b.x(), c.x()))) - 1);
         int north = Math.max(pos.getMinBlockZ(), (int)Math.floor(Math.min(a.z(), Math.min(b.z(), c.z()))));
         int south = Math.min(pos.getMaxBlockZ(), (int)Math.ceil(Math.max(a.z(), Math.max(b.z(), c.z()))) - 1);

         for (int z = north; z <= south; z++) {
            for (int x = west; x <= east; x++) {
               double[] heights = d.heights(x, z, x + 1, z + 1);
               if (heights != null) {
                  int top = (int)Math.ceil(heights[1] - 1.0E-6) - 1;
                  int bottom = (int)Math.floor(heights[0] - Math.max(d.thickness(), 0.05) + 1.0E-6);
                  int column = (z & 15) << 4 | x & 15;
                  // Keep the highest traversable road where different levels cross.
                  if (f.layer() != 0 && (heights[1] > decks[column]
                        || heights[1] == decks[column] && f.layer() > roads[column])) {
                     roads[column] = f.layer();
                     decks[column] = heights[1];
                  }
                  this.tops[column] = Math.max(this.tops[column], top);
                  this.highest = Math.max(this.highest, top);
                  this.lowest = Math.min(this.lowest, bottom);

                  for (int y = bottom; y <= top; y++) {
                     int cell = y << 8 | column;
                     CartographicMesh.Material old = (CartographicMesh.Material)this.cells.get(cell);
                     float elevation = (float)Math.min((double)(y + 1), heights[1]);
                     float previous = elevations.get(cell);
                     if (elevation > previous || elevation == previous && (old == null || f.material().ordinal() > old.ordinal())) {
                        this.cells.put(cell, f.material());
                        elevations.put(cell, elevation);
                     }
                  }
               }
            }
         }
      }

      void write(DataOutput out) throws IOException {
         out.write(roads);
         out.writeInt(this.cells.size());
         ObjectIterator<Entry<CartographicMesh.Material>> it = this.cells.int2ObjectEntrySet().fastIterator();

         while (it.hasNext()) {
            Entry<CartographicMesh.Material> e = (Entry<CartographicMesh.Material>)it.next();
            out.writeInt(e.getIntKey());
            out.writeByte(((CartographicMesh.Material)e.getValue()).ordinal());
         }
      }

      Tile(DataInput in) throws IOException {
         Arrays.fill(this.tops, Integer.MIN_VALUE);
         in.readFully(roads);
         int count = in.readInt();
         if (count >= 0 && count <= 1048576) {
            for (int i = 0; i < count; i++) {
               int k = in.readInt();
               int m = in.readUnsignedByte();
               int y = k >> 8;
               if (m >= CartographicMesh.MATERIALS.length || Math.abs(y) > 8192) {
                  throw new IOException("Road tile cell");
               }

               this.cells.put(k, CartographicMesh.MATERIALS[m]);
               this.tops[k & 0xFF] = Math.max(this.tops[k & 0xFF], y);
               this.highest = Math.max(this.highest, y);
               this.lowest = Math.min(this.lowest, y);
            }
         } else {
            throw new IOException("Road tile size");
         }
      }

      BlockState at(int x, int y, int z) {
         if (y >= this.lowest && y <= this.highest) {
            CartographicMesh.Material material = (CartographicMesh.Material)this.cells.get(y << 8 | (z & 15) << 4 | x & 15);
            return material == null ? null : material.state;
         } else {
            return null;
         }
      }
   }
}
