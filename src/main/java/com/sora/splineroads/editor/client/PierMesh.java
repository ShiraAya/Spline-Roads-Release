package com.sora.splineroads.editor.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadFixtures;
import java.util.List;
import org.joml.Matrix4f;
import static org.joml.Math.fma;
import static org.joml.Math.invsqrt;

/** Exterior of the same square shafts, corbels and cap beams used for collision.
 * A cast panel has two full-height reveals, with pours registered to each foot
 * rather than the world grid. All faces use the existing smooth stone batch. */
final class PierMesh {
    private static final int BOTTOM=1, TOP=2;

    // The footprint may be offset relative to its beam. Never mask that joint.
    // Surveyed posts are concentric squares ordered shaft, footing, three steps.
    // In a filtered preview, only cull when the covering square is present.
    private static int covered(List<RoadFixtures.Part> parts,int index,RoadFixtures.Part post){
        if(post.startRight()==null)return 0;
        double bottom=post.a().y(),top=bottom+post.height();
        int mask=0;
        for(int j=index+1;j<parts.size()&&j<=index+4;j++){
            var p=parts.get(j);
            if(p.surface()!=RoadFixtures.Surface.PIER || !post.startRight().equals(p.startRight()))break;
            if(!p.visible() || p.width()<=post.width() || p.height()<=0)continue;
            if(Math.abs(p.a().x()+p.b().x()-post.a().x()-post.b().x())>1e-7 ||
               Math.abs(p.a().z()+p.b().z()-post.a().z()-post.b().z())>1e-7)break;
            double from=p.a().y(),to=from+p.height();
            if(from<=bottom+1e-9 && to>bottom)mask|=BOTTOM;
            if(from<=top+1e-9 && to>=top-1e-9)mask|=TOP;
        }
        return mask;
    }

    static void emit(VertexConsumer out,Matrix4f m,List<RoadFixtures.Part> parts,int index,
                     List<Point3> a,List<Point3> b,FixtureQuad.VertexSink sink){
        var part=parts.get(index);
        int mask=covered(parts,index,part),color=part.color();
        if((mask&TOP)==0)
            FixtureQuad.emit(out,m,b.get(0),b.get(1),b.get(2),b.get(3),color,false,null,sink);
        if((mask&BOTTOM)==0)
            FixtureQuad.emit(out,m,a.get(3),a.get(2),a.get(1),a.get(0),color,false,null,sink);
        // The two plinth heights are .35 and .36 m. Each capital course is .2 m.
        boolean shaft=part.startRight()!=null && part.height()>.36;
        float courses=shaft?Math.max(1,Math.round((float)(part.height()/3))):1;
        for(int i=0;i<4;i++){
            int j=(i+1)&3;
            Point3 p=a.get(i),q=a.get(j),r=b.get(j),s=b.get(i);
            double dx=q.x()-p.x(),dz=q.z()-p.z(),width=Math.sqrt(dx*dx+dz*dz);
            if(width*part.height()<=5e-8)continue;
            float nx=(float)(-dz/width),nz=(float)(dx/width);
            float x=fma(m.m00(),nx,m.m20()*nz),y=fma(m.m01(),nx,m.m21()*nz),z=fma(m.m02(),nx,m.m22()*nz);
            float inverse=invsqrt(fma(x,x,fma(y,y,z*z)));
            x*=inverse;y*=inverse;z*=inverse;

            // The dark borders in the concrete tile become paired vertical
            // reveals on a shaft and centred expansion joints on long beams.
            float u0=shaft?-.28f:.10f;
            float u1=shaft?1.28f:Math.max(1,Math.round((float)(width/3)))-.10f;
            int head=shaft?0xffb6c0c1:color;
            sink.emit(out,m,p,color,false,u0,.10f,x,y,z);
            sink.emit(out,m,q,color,false,u1,.10f,x,y,z);
            sink.emit(out,m,r,head,false,u1,courses-.10f,x,y,z);
            sink.emit(out,m,s,head,false,u0,courses-.10f,x,y,z);
        }
    }
    private PierMesh(){}
}
