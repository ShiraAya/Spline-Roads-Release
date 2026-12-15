package com.sora.splineroads.editor.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.sora.splineroads.graph.Point3;
import java.util.*;
import org.lwjgl.opengl.GL11;

/** One static VBO per material. Only its visible index ranges change as the camera moves. */
final class GroundMarkingBuffer extends VertexBuffer {
    interface Quad { void draw(Point3 a,Point3 b,Point3 c,Point3 d); }
    private static final int CELL=4;
    static void split(Point3 a,Point3 b,Point3 c,Point3 d,Quad sink){
        var poly=c.equals(d)?List.of(a,b,c):List.of(a,b,c,d);
        split(poly,sink);
    }
    private static void split(List<Point3> poly,Quad sink){
        if(poly.size()<3)return;
        double minX=Double.POSITIVE_INFINITY,minZ=minX,maxX=-minX,maxZ=-minX;
        for(var p:poly){minX=Math.min(minX,p.x());maxX=Math.max(maxX,p.x());minZ=Math.min(minZ,p.z());maxZ=Math.max(maxZ,p.z());}
        int west=(int)Math.floor((minX+1e-8)/CELL),east=(int)Math.ceil((maxX-1e-8)/CELL)-1;
        int north=(int)Math.floor((minZ+1e-8)/CELL),south=(int)Math.ceil((maxZ-1e-8)/CELL)-1;
        if(west>=east&&north>=south){
            var a=poly.get(0);
            if(poly.size()==4)sink.draw(a,poly.get(1),poly.get(2),poly.get(3));
            else for(int i=2;i<poly.size();i++)sink.draw(a,poly.get(i-1),poly.get(i),poly.get(i));
            return;
        }
        boolean x=east-west>=south-north;
        double cut=CELL*(x?west+(east-west+1)/2:north+(south-north+1)/2);
        var near=new ArrayList<Point3>();var far=new ArrayList<Point3>();var a=poly.get(poly.size()-1);
        for(var b:poly){
            double u=(x?a.x():a.z())-cut,v=(x?b.x():b.z())-cut;
            if(u<0&&v>0||u>0&&v<0){var p=a.mix(b,u/(u-v));near.add(p);far.add(p);}
            if(v<=0)near.add(b);if(v>=0)far.add(b);a=b;
        }
        split(near,sink);split(far,sink);
    }
    private static final class Span {
        final int begin;int end;
        double minX=Double.POSITIVE_INFINITY,minY=minX,minZ=minX,maxX=-minX,maxY=-minX,maxZ=-minX;
        Span(int begin){this.begin=begin;end=begin;}
        void point(double x,double y,double z){minX=Math.min(minX,x);maxX=Math.max(maxX,x);minY=Math.min(minY,y);maxY=Math.max(maxY,y);minZ=Math.min(minZ,z);maxZ=Math.max(maxZ,z);}
        boolean inside(double x,double y,double z,double radiusSq){
            double dx=Math.max(Math.abs(minX-x),Math.abs(maxX-x));double dz=Math.max(Math.abs(minZ-z),Math.abs(maxZ-z));
            double dy=Math.max(Math.abs(minY-y),Math.abs(maxY-y));return dx*dx+dy*dy+dz*dz<=radiusSq;
        }
    }
    static final class Layout {
        final List<Span> spans=new ArrayList<>();final Span bounds=new Span(0);
        private Span quad=new Span(0);private int vertices,lastX,lastY,lastZ;
        void vertex(Point3 p,double lift){
            quad.point(p.x(),p.y()+lift,p.z());
            if((++vertices&3)!=0)return;
            int x=(int)Math.floor((quad.minX+quad.maxX)/(2*CELL)),z=(int)Math.floor((quad.minZ+quad.maxZ)/(2*CELL));
            int y=(int)Math.floor((quad.minY+quad.maxY)/(2*CELL)),end=vertices/4*6;
            if(spans.isEmpty()||lastX!=x||lastY!=y||lastZ!=z){spans.add(quad);lastX=x;lastY=y;lastZ=z;}
            var span=spans.get(spans.size()-1);
            span.point(quad.minX,quad.minY,quad.minZ);span.point(quad.maxX,quad.maxY,quad.maxZ);span.end=end;
            bounds.point(quad.minX,quad.minY,quad.minZ);bounds.point(quad.maxX,quad.maxY,quad.maxZ);bounds.end=end;
            quad=new Span(end);
        }
    }
    private final Layout layout;private final int[] starts,counts;private int ranges;
    private boolean whole;
    private int lastEyeX=Integer.MIN_VALUE,lastEyeY,lastEyeZ,lastRadius;
    GroundMarkingBuffer(Layout layout){
        super(Usage.STATIC);this.layout=layout;starts=new int[layout.spans.size()];counts=new int[starts.length];
    }
    boolean visible(double eyeX,double eyeY,double eyeZ,int radius){
        if(radius==0){whole=true;lastRadius=0;return true;}
        // Round to a half metre and reserve its maximum rounding error at the outside edge.
        int cx=(int)Math.round(eyeX*2),cy=(int)Math.round(eyeY*2),cz=(int)Math.round(eyeZ*2);
        if(cx==lastEyeX&&cy==lastEyeY&&cz==lastEyeZ&&radius==lastRadius)return whole||ranges!=0;
        lastEyeX=cx;lastEyeY=cy;lastEyeZ=cz;lastRadius=radius;
        double x=cx*.5,y=cy*.5,z=cz*.5,r=Math.max(0,radius-Math.sqrt(.1875)),rr=r*r;
        var bounds=layout.bounds;whole=bounds.inside(x,y,z,rr);ranges=0;
        if(whole)return true;
        double dx=Math.max(0,Math.max(bounds.minX-x,x-bounds.maxX)),dz=Math.max(0,Math.max(bounds.minZ-z,z-bounds.maxZ));
        double dy=Math.max(0,Math.max(bounds.minY-y,y-bounds.maxY));
        if(dx*dx+dy*dy+dz*dz>rr)return false;
        for(var span:layout.spans)if(span.inside(x,y,z,rr)){
            if(ranges>0&&starts[ranges-1]+counts[ranges-1]==span.begin)counts[ranges-1]+=span.end-span.begin;
            else{starts[ranges]=span.begin;counts[ranges++]=span.end-span.begin;}
        }
        return ranges!=0;
    }
    @Override public void draw(){
        if(whole){super.draw();return;}
        var type=RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS).type();
        for(int i=0;i<ranges;i++)GL11.glDrawElements(GL11.GL_TRIANGLES,counts[i],type.asGLType,(long)type.bytes*starts[i]);
    }
}
