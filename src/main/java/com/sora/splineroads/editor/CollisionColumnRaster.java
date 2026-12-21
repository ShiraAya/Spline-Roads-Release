package com.sora.splineroads.editor;

import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadEnvelope;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Exact column raster with reusable clipping storage for the first visit to a slope. */
final class CollisionColumnRaster {
    private CollisionColumnRaster() {}

    static List<VoxelShape> shapes(Collection<RoadEnvelope.Deck> faces,int x,int z) {
        var result=new ArrayList<VoxelShape>();
        var clip=new Clip();
        for(var face:faces) {
            double thickness=Math.max(1./4096,face.thickness());
            if(face.flatOverColumn(x,z)) {
                double top=face.a().y();
                result.add(Shapes.box(x,top-thickness,z,x+1,top,z+1));
                continue;
            }
            clip.face(face);
            if(!clip.heights(x,z,x+1,z+1))continue;
            int n=clip.maxY-clip.minY>1e-5?8:4;
            for(int j=0;j<n;j++) {
                double z0=z+(double)j/n,z1=z+(j+1.)/n;
                int begin=0;
                boolean span=false;
                double low=0,high=0;
                for(int i=0;i<=n;i++) {
                    boolean next=i<n&&clip.heights(x+(double)i/n,z0,x+(i+1.)/n,z1);
                    if(span==next&&(!span||(Double.doubleToLongBits(low)==Double.doubleToLongBits(clip.low)
                            &&Double.doubleToLongBits(high)==Double.doubleToLongBits(clip.high))))continue;
                    if(span)result.add(Shapes.box(x+(double)begin/n,low-thickness,z0,x+(double)i/n,high,z1));
                    begin=i;span=next;low=clip.low;high=clip.high;
                }
            }
        }
        return List.copyOf(result);
    }

    /** Sutherland-Hodgman with the same edge order, arithmetic and area predicate as Deck.heights. */
    static final class Clip {
        // A triangle clipped by four rectangle sides has at most seven vertices.
        private final double[][] first={new double[10],new double[10],new double[10]};
        private final double[][] second={new double[10],new double[10],new double[10]};
        private double[][] input,output;
        private Point3 a,b,c;
        private double minX,maxX,minZ,maxZ,minY,maxY,winding,area;
        double low,high;
        private int vertices;
        void extend(double[] bounds,int x,int z){
            for(int i=0;i<vertices;i++){
                double u=Math.max(0,Math.min(1,input[0][i]-x)),v=Math.max(0,Math.min(1,input[2][i]-z));
                bounds[0]=Math.min(bounds[0],u);bounds[1]=Math.min(bounds[1],v);
                bounds[2]=Math.max(bounds[2],u);bounds[3]=Math.max(bounds[3],v);
            }
        }

        void face(RoadEnvelope.Deck face) {
            a=face.a();b=face.b();c=face.c();
            minX=Math.min(a.x(),Math.min(b.x(),c.x()));maxX=Math.max(a.x(),Math.max(b.x(),c.x()));
            minZ=Math.min(a.z(),Math.min(b.z(),c.z()));maxZ=Math.max(a.z(),Math.max(b.z(),c.z()));
            minY=Math.min(a.y(),Math.min(b.y(),c.y()));maxY=Math.max(a.y(),Math.max(b.y(),c.y()));
            area=(b.x()-a.x())*(c.z()-a.z())-(b.z()-a.z())*(c.x()-a.x());
            winding=Math.signum(area);
        }

        boolean heights(double x0,double z0,double x1,double z1) {
            if(x1<=minX||x0>=maxX||z1<=minZ||z0>=maxZ||Math.abs(area)<1e-12)return false;
            if(outside(a,b,x0,z0,x1,z1)||outside(b,c,x0,z0,x1,z1)||outside(c,a,x0,z0,x1,z1))return false;
            input=first;output=second;
            set(input,0,a);set(input,1,b);set(input,2,c);
            int count=clip(3,x0,z0,x1,z0);
            count=clip(count,x1,z0,x1,z1);
            count=clip(count,x1,z1,x0,z1);
            count=clip(count,x0,z1,x0,z0);
            if(!hasArea(count))return false;
            vertices=count;
            low=Double.POSITIVE_INFINITY;high=Double.NEGATIVE_INFINITY;
            for(int i=0;i<count;i++){low=Math.min(low,input[1][i]);high=Math.max(high,input[1][i]);}
            return true;
        }

        private boolean outside(Point3 p,Point3 q,double x0,double z0,double x1,double z1) {
            double dx=(q.x()-p.x())*winding,dz=(q.z()-p.z())*winding;
            double x=dz>0?x0:x1,z=dx<0?z0:z1;
            return dx*(z-p.z())-dz*(x-p.x())< -1e-9;
        }

        private static void set(double[][] target,int at,Point3 p) {
            target[0][at]=p.x();target[1][at]=p.y();target[2][at]=p.z();
        }

        private int clip(int count,double ax,double az,double bx,double bz) {
            if(count==0)return 0;
            int size=0,last=count-1;
            double dx=bx-ax,dz=bz-az;
            double previous=dx*(input[2][last]-az)-dz*(input[0][last]-ax);
            for(int current=0;current<count;current++) {
                double distance=dx*(input[2][current]-az)-dz*(input[0][current]-ax);
                if((distance<0)!=(previous<0)) {
                    double t=previous/(previous-distance);
                    for(int axis=0;axis<3;axis++)
                        output[axis][size]=input[axis][last]+(input[axis][current]-input[axis][last])*t;
                    size++;
                }
                if(distance>=0) {
                    for(int axis=0;axis<3;axis++)output[axis][size]=input[axis][current];
                    size++;
                }
                previous=distance;last=current;
            }
            var swap=input;input=output;output=swap;
            return size;
        }

        private boolean hasArea(int count) {
            if(count<3)return false;
            double ax=input[0][0],az=input[2][0];
            for(int i=2;i<count;i++) {
                double bx=input[0][i-1],bz=input[2][i-1],cx=input[0][i],cz=input[2][i];
                double span=Math.abs(bx-ax)+Math.abs(bz-az)+Math.abs(cx-ax)+Math.abs(cz-az);
                double scale=Math.max(Math.abs(ax),Math.abs(az))+span;
                if(Math.abs((bx-ax)*(cz-az)-(bz-az)*(cx-ax))>Math.max(1e-10,16*Math.ulp(scale)*span))return true;
            }
            return false;
        }
    }
}
