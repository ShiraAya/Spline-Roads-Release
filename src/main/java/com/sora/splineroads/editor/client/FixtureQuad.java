package com.sora.splineroads.editor.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sora.splineroads.graph.Point3;
import org.joml.Matrix4f;
import static org.joml.Math.fma;
import static org.joml.Math.invsqrt;

/** The fixture face's original JOML arithmetic, without temporary vectors/lists. */
final class FixtureQuad {
    @FunctionalInterface interface VertexSink {
        void emit(VertexConsumer consumer,Matrix4f matrix,Point3 point,int color,boolean luminous,
                  float u,float v,float normalX,float normalY,float normalZ);
    }
    static void emit(VertexConsumer consumer,Matrix4f matrix,Point3 a,Point3 b,Point3 c,Point3 d,
                     int color,boolean luminous,double[] uv,VertexSink sink){
        double ax=b.x()-a.x(),ay=b.y()-a.y(),az=b.z()-a.z();
        double cx=c.x()-a.x(),cy=c.y()-a.y(),cz=c.z()-a.z();
        double dx=d.x()-b.x(),dy=d.y()-b.y(),dz=d.z()-b.z();
        // Match Vector3d.cross/lengthSquared/normalize, including FMA order and
        // signed zeros. The diagonals also cover collapsed-edge triangles.
        double nx=fma(cy,dz,-cz*dy),ny=fma(cz,dx,-cx*dz),nz=fma(cx,dy,-cy*dx);
        double squared=fma(nx,nx,fma(ny,ny,nz*nz));
        if(squared<1e-14)return;
        double inverse=invsqrt(squared);nx*=inverse;ny*=inverse;nz*=inverse;
        squared=fma(ax,ax,fma(ay,ay,az*az));
        if(squared<1e-14){ax=cx;ay=cy;az=cz;squared=fma(ax,ax,fma(ay,ay,az*az));}
        inverse=invsqrt(squared);ax*=inverse;ay*=inverse;az*=inverse;
        double vx=fma(ny,az,-nz*ay),vy=fma(nz,ax,-nx*az),vz=fma(nx,ay,-ny*ax);

        // Matrix4f.transformDirection first casts the normalized double vector
        // to float; Vector3f.normalize then performs all arithmetic as float.
        float fx=(float)nx,fy=(float)ny,fz=(float)nz;
        float viewX=fma(matrix.m00(),fx,fma(matrix.m10(),fy,matrix.m20()*fz));
        float viewY=fma(matrix.m01(),fx,fma(matrix.m11(),fy,matrix.m21()*fz));
        float viewZ=fma(matrix.m02(),fx,fma(matrix.m12(),fy,matrix.m22()*fz));
        float scale=invsqrt(fma(viewX,viewX,fma(viewY,viewY,viewZ*viewZ)));
        viewX*=scale;viewY*=scale;viewZ*=scale;
        corner(consumer,matrix,a,a,color,luminous,uv,0,ax,ay,az,vx,vy,vz,viewX,viewY,viewZ,sink);
        corner(consumer,matrix,b,a,color,luminous,uv,2,ax,ay,az,vx,vy,vz,viewX,viewY,viewZ,sink);
        corner(consumer,matrix,c,a,color,luminous,uv,4,ax,ay,az,vx,vy,vz,viewX,viewY,viewZ,sink);
        corner(consumer,matrix,d,a,color,luminous,uv,6,ax,ay,az,vx,vy,vz,viewX,viewY,viewZ,sink);
    }
    private static void corner(VertexConsumer consumer,Matrix4f matrix,Point3 point,Point3 origin,int color,boolean luminous,
                               double[] uv,int index,double ax,double ay,double az,double vx,double vy,double vz,
                               float nx,float ny,float nz,VertexSink sink){
        double x=point.x()-origin.x(),y=point.y()-origin.y(),z=point.z()-origin.z();
        float u=(float)(uv==null?fma(x,ax,fma(y,ay,z*az)):uv[index]);
        float v=(float)(uv==null?fma(x,vx,fma(y,vy,z*vz)):uv[index+1]);
        sink.emit(consumer,matrix,point,color,luminous,u,v,nx,ny,nz);
    }
    private FixtureQuad(){}
}
