package com.sora.splineroads.editor.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexBuffer.Usage;
import com.mojang.blaze3d.vertex.VertexFormat.IndexType;
import com.mojang.blaze3d.vertex.VertexFormat.Mode;
import com.sora.splineroads.graph.Point3;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos.MutableBlockPos;
import org.lwjgl.opengl.GL11;

final class GroundMarkingBuffer extends VertexBuffer {
   private static final int CELL = 4;
   private final GroundMarkingBuffer.Layout layout;
   private final int[] starts;
   private final int[] counts;
   private int ranges;
   private boolean whole;
   private int lastEyeX = Integer.MIN_VALUE;
   private int lastEyeY;
   private int lastEyeZ;
   private int lastRadius;
   private final MutableBlockPos section = new MutableBlockPos();

   static void split(Point3 a, Point3 b, Point3 c, Point3 d, GroundMarkingBuffer.Quad sink) {
      List<Point3> poly = c.equals(d) ? List.of(a, b, c) : List.of(a, b, c, d);
      split(poly, sink);
   }

   private static void split(List<Point3> poly, GroundMarkingBuffer.Quad sink) {
      if (poly.size() >= 3) {
         double minX = Double.POSITIVE_INFINITY;
         double minZ = minX;
         double maxX = -minX;
         double maxZ = -minX;

         for (Point3 p : poly) {
            minX = Math.min(minX, p.x());
            maxX = Math.max(maxX, p.x());
            minZ = Math.min(minZ, p.z());
            maxZ = Math.max(maxZ, p.z());
         }

         int west = (int)Math.floor((minX + 1.0E-8) / 4.0);
         int east = (int)Math.ceil((maxX - 1.0E-8) / 4.0) - 1;
         int north = (int)Math.floor((minZ + 1.0E-8) / 4.0);
         int south = (int)Math.ceil((maxZ - 1.0E-8) / 4.0) - 1;
         if (west >= east && north >= south) {
            Point3 a = poly.get(0);
            if (poly.size() == 4) {
               sink.draw(a, poly.get(1), poly.get(2), poly.get(3));
            } else {
               for (int i = 2; i < poly.size(); i++) {
                  sink.draw(a, poly.get(i - 1), poly.get(i), poly.get(i));
               }
            }
         } else {
            boolean x = east - west >= south - north;
            double cut = 4 * (x ? west + (east - west + 1) / 2 : north + (south - north + 1) / 2);
            ArrayList<Point3> near = new ArrayList<>();
            ArrayList<Point3> far = new ArrayList<>();
            Point3 a = poly.get(poly.size() - 1);

            for (Point3 b : poly) {
               double u = (x ? a.x() : a.z()) - cut;
               double v = (x ? b.x() : b.z()) - cut;
               if (u < 0.0 && v > 0.0 || u > 0.0 && v < 0.0) {
                  Point3 p = a.mix(b, u / (u - v));
                  near.add(p);
                  far.add(p);
               }

               if (v <= 0.0) {
                  near.add(b);
               }

               if (v >= 0.0) {
                  far.add(b);
               }

               a = b;
            }

            split(near, sink);
            split(far, sink);
         }
      }
   }

   GroundMarkingBuffer(GroundMarkingBuffer.Layout layout) {
      super(Usage.STATIC);
      this.layout = layout;
      this.starts = new int[layout.spans.size()];
      this.counts = new int[this.starts.length];
   }

   boolean visible(double eyeX, double eyeY, double eyeZ, int radius) {
      return this.visible(eyeX, eyeY, eyeZ, radius, 0);
   }

   boolean visible(double eyeX, double eyeY, double eyeZ, int radius, int handoff) {
      if (handoff > 0 && radius > 0) {
         this.lastRadius = -1;
         return this.terrain(eyeX, eyeY, eyeZ, radius, handoff);
      } else if (!this.layout.terrain && radius != 0) {
         int cx = (int)Math.round(eyeX * 2.0);
         int cy = (int)Math.round(eyeY * 2.0);
         int cz = (int)Math.round(eyeZ * 2.0);
         if (cx == this.lastEyeX && cy == this.lastEyeY && cz == this.lastEyeZ && radius == this.lastRadius) {
            return this.whole || this.ranges != 0;
         } else {
            this.lastEyeX = cx;
            this.lastEyeY = cy;
            this.lastEyeZ = cz;
            this.lastRadius = radius;
            double x = cx * 0.5;
            double y = cy * 0.5;
            double z = cz * 0.5;
            double r = Math.max(0.0, radius - Math.sqrt(0.1875));
            double rr = r * r;
            GroundMarkingBuffer.Span bounds = this.layout.bounds;
            this.whole = bounds.inside(x, y, z, rr);
            this.ranges = 0;
            if (this.whole) {
               return true;
            } else {
               double dx = Math.max(0.0, Math.max(bounds.minX - x, x - bounds.maxX));
               double dz = Math.max(0.0, Math.max(bounds.minZ - z, z - bounds.maxZ));
               double dy = Math.max(0.0, Math.max(bounds.minY - y, y - bounds.maxY));
               if (dx * dx + dy * dy + dz * dz > rr) {
                  return false;
               } else {
                  for (GroundMarkingBuffer.Span span : this.layout.spans) {
                     if (span.inside(x, y, z, rr)) {
                        if (this.ranges > 0 && this.starts[this.ranges - 1] + this.counts[this.ranges - 1] == span.begin) {
                           this.counts[this.ranges - 1] += span.end - span.begin;
                        } else {
                           this.starts[this.ranges] = span.begin;
                           this.counts[this.ranges++] = span.end - span.begin;
                        }
                     }
                  }

                  return this.ranges != 0;
               }
            }
         }
      } else {
         this.whole = true;
         this.lastRadius = 0;
         return true;
      }
   }

   private boolean terrain(double x, double y, double z, int radius, int handoff) {
      double overlap = Math.max((double)(handoff + 8), radius * 0.75);
      double inner = overlap * overlap;
      double maxRadius = (double)radius * radius;
      this.whole = this.layout.bounds.inside(x, y, z, this.layout.terrain ? inner : Math.min(inner, maxRadius));
      this.ranges = 0;
      if (this.whole) {
         return true;
      } else {
         LevelRenderer renderer = Minecraft.getInstance().levelRenderer;

         for (GroundMarkingBuffer.Span span : this.layout.spans) {
            if (this.layout.terrain || span.inside(x, y, z, maxRadius)) {
               double dx = Math.max(0.0, Math.max(span.minX - x, x - span.maxX));
               double dz = Math.max(0.0, Math.max(span.minZ - z, z - span.maxZ));
               double horizontal = dx * dx + dz * dz;
               if (horizontal > inner) {
                  if (horizontal > maxRadius) {
                     continue;
                  }

                  this.section.set((span.minX + span.maxX) * 0.5, (span.minY + span.maxY) * 0.5, (span.minZ + span.maxZ) * 0.5);
                  if (!renderer.isSectionCompiled(this.section)) {
                     continue;
                  }
               }

               if (this.ranges > 0 && this.starts[this.ranges - 1] + this.counts[this.ranges - 1] == span.begin) {
                  this.counts[this.ranges - 1] += span.end - span.begin;
               } else {
                  this.starts[this.ranges] = span.begin;
                  this.counts[this.ranges++] = span.end - span.begin;
               }
            }
         }

         return this.ranges != 0;
      }
   }

   public void draw() {
      if (this.whole) {
         super.draw();
      } else {
         IndexType type = RenderSystem.getSequentialBuffer(Mode.QUADS).type();

         for (int i = 0; i < this.ranges; i++) {
            GL11.glDrawElements(4, this.counts[i], type.asGLType, (long)type.bytes * this.starts[i]);
         }
      }
   }

   static final class Layout {
      final boolean terrain;
      final List<GroundMarkingBuffer.Span> spans = new ArrayList<>();
      final GroundMarkingBuffer.Span bounds = new GroundMarkingBuffer.Span(0);
      private GroundMarkingBuffer.Span quad = new GroundMarkingBuffer.Span(0);
      private int vertices;
      private int lastX;
      private int lastY;
      private int lastZ;

      Layout() {
         this(false);
      }

      Layout(boolean terrain) {
         this.terrain = terrain;
      }

      void vertex(Point3 p, double lift) {
         this.quad.point(p.x(), p.y() + lift, p.z());
         if ((++this.vertices & 3) == 0) {
            int x = (int)Math.floor((this.quad.minX + this.quad.maxX) / 8.0);
            int z = (int)Math.floor((this.quad.minZ + this.quad.maxZ) / 8.0);
            int y = (int)Math.floor((this.quad.minY + this.quad.maxY) / 8.0);
            int end = this.vertices / 4 * 6;
            if (this.spans.isEmpty() || this.lastX != x || this.lastY != y || this.lastZ != z) {
               this.spans.add(this.quad);
               this.lastX = x;
               this.lastY = y;
               this.lastZ = z;
            }

            GroundMarkingBuffer.Span span = this.spans.get(this.spans.size() - 1);
            span.point(this.quad.minX, this.quad.minY, this.quad.minZ);
            span.point(this.quad.maxX, this.quad.maxY, this.quad.maxZ);
            span.end = end;
            this.bounds.point(this.quad.minX, this.quad.minY, this.quad.minZ);
            this.bounds.point(this.quad.maxX, this.quad.maxY, this.quad.maxZ);
            this.bounds.end = end;
            this.quad = new GroundMarkingBuffer.Span(end);
         }
      }
   }

   interface Quad {
      void draw(Point3 var1, Point3 var2, Point3 var3, Point3 var4);
   }

   private static final class Span {
      final int begin;
      int end;
      double minX = Double.POSITIVE_INFINITY;
      double minY = this.minX;
      double minZ = this.minX;
      double maxX = -this.minX;
      double maxY = -this.minX;
      double maxZ = -this.minX;

      Span(int begin) {
         this.begin = begin;
         this.end = begin;
      }

      void point(double x, double y, double z) {
         this.minX = Math.min(this.minX, x);
         this.maxX = Math.max(this.maxX, x);
         this.minY = Math.min(this.minY, y);
         this.maxY = Math.max(this.maxY, y);
         this.minZ = Math.min(this.minZ, z);
         this.maxZ = Math.max(this.maxZ, z);
      }

      boolean inside(double x, double y, double z, double radiusSq) {
         double dx = Math.max(Math.abs(this.minX - x), Math.abs(this.maxX - x));
         double dz = Math.max(Math.abs(this.minZ - z), Math.abs(this.maxZ - z));
         double dy = Math.max(Math.abs(this.minY - y), Math.abs(this.maxY - y));
         return dx * dx + dy * dy + dz * dz <= radiusSq;
      }
   }
}
