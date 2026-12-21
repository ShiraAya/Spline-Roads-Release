package com.sora.splineroads.editor;

import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadEnvelope;
import java.nio.ByteBuffer;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.system.MemoryUtil;

final class Dh34Mesh {
   final double x;
   final double y;
   final double z;
   private int vao;
   private int vbo;
   private int vertices;

   Dh34Mesh(CartographicMesh mesh) {
      this.x = mesh.minX;
      this.y = mesh.minY;
      this.z = mesh.minZ;

      for (CartographicMesh.Face f : mesh.faces) {
         if (visible(f)) {
            this.vertices = this.vertices + (f.triangle().thickness() >= 0.05 ? 24 : 3);
         }
      }

      if (this.vertices != 0) {
         ByteBuffer bytes = MemoryUtil.memAlloc(Math.multiplyExact(this.vertices, 16));

         try {
            for (CartographicMesh.Face fx : mesh.faces) {
               if (visible(fx)) {
                  RoadEnvelope.Deck d = fx.triangle();
                  Point3 a = d.a();
                  Point3 b = d.b();
                  Point3 c = d.c();
                  double top = fx.lodLift();
                  int color = fx.color();
                  this.vertex(bytes, a, top, color, 1.0, 1);
                  this.vertex(bytes, b, top, color, 1.0, 1);
                  this.vertex(bytes, c, top, color, 1.0, 1);
                  if (!(d.thickness() < 0.05)) {
                     double bottom = top - d.thickness();
                     this.vertex(bytes, c, bottom, color, 0.66, 0);
                     this.vertex(bytes, b, bottom, color, 0.66, 0);
                     this.vertex(bytes, a, bottom, color, 0.66, 0);
                     this.side(bytes, a, b, c, top, bottom, color);
                     this.side(bytes, b, c, a, top, bottom, color);
                     this.side(bytes, c, a, b, top, bottom, color);
                  }
               }
            }

            bytes.flip();
            this.vao = GL33C.glGenVertexArrays();
            this.vbo = GL33C.glGenBuffers();
            GL33C.glBindVertexArray(this.vao);
            GL33C.glBindBuffer(34962, this.vbo);
            GL33C.glBufferData(34962, bytes, 35044);
            GL33C.glVertexAttribPointer(0, 3, 5126, false, 16, 0L);
            GL33C.glVertexAttribPointer(1, 4, 5121, true, 16, 12L);
            GL33C.glEnableVertexAttribArray(0);
            GL33C.glEnableVertexAttribArray(1);
         } catch (RuntimeException var17) {
            this.close();
            throw var17;
         } finally {
            MemoryUtil.memFree(bytes);
         }
      }
   }

   private static boolean visible(CartographicMesh.Face f) {
      return f.color() != 0 && !f.groundMarking();
   }

   private void side(ByteBuffer out, Point3 a, Point3 b, Point3 inside, double top, double bottom, int color) {
      double nx = b.z() - a.z();
      double nz = a.x() - b.x();
      if (nx * (inside.x() - a.x()) + nz * (inside.z() - a.z()) > 0.0) {
         nx = -nx;
         nz = -nz;
      }

      int face = Math.abs(nz) >= Math.abs(nx) ? (nz < 0.0 ? 2 : 3) : (nx < 0.0 ? 4 : 5);
      double shade = Math.abs(b.x() - a.x()) > Math.abs(b.z() - a.z()) ? 0.8 : 0.88;
      this.vertex(out, a, top, color, shade, face);
      this.vertex(out, b, top, color, shade, face);
      this.vertex(out, b, bottom, color, shade, face);
      this.vertex(out, a, top, color, shade, face);
      this.vertex(out, b, bottom, color, shade, face);
      this.vertex(out, a, bottom, color, shade, face);
   }

   private void vertex(ByteBuffer out, Point3 p, double lift, int color, double shade, int face) {
      out.putFloat((float)(p.x() - this.x)).putFloat((float)(p.y() - this.y + lift)).putFloat((float)(p.z() - this.z));
      out.put((byte)((color >> 16 & 0xFF) * shade)).put((byte)((color >> 8 & 0xFF) * shade)).put((byte)((color & 0xFF) * shade)).put((byte)face);
   }

   boolean empty() {
      return this.vertices == 0;
   }

   void drawPack(float x, float y, float z) {
      if (this.vertices != 0) {
         OculusFarRoads.draw(this.vbo, this.vertices, x, y, z);
         RoadMapSampling.count("dh34RoadDraws");
      }
   }

   void draw() {
      if (this.vertices != 0) {
         GL33C.glBindVertexArray(this.vao);
         GL33C.glDrawArrays(4, 0, this.vertices);
         RoadMapSampling.count("dh34RoadDraws");
      }
   }

   void close() {
      if (this.vbo != 0) {
         GL33C.glDeleteBuffers(this.vbo);
      }

      if (this.vao != 0) {
         GL33C.glDeleteVertexArrays(this.vao);
      }
   }
}
