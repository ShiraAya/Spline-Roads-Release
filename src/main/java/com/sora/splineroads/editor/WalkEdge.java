package com.sora.splineroads.editor;

import com.sora.splineroads.graph.RoadEnvelope;
import java.util.*;
import net.minecraft.core.Direction.Axis;
import net.minecraft.world.phys.shapes.*;

/**
 * The native and vehicle rasters conservatively fill any touched 1/4 m
 * square. Keep those receipts stable, but bound their contact to the actual
 * pavement at a sidewalk edge. Coordinates here are local to the block.
 * The same mask serves picking, native blocks, movement and vehicle probes.
 */
final class WalkEdge {
    private final int x,z;
    private final List<RoadEnvelope.Deck> faces;
    private final Map<Integer,List<Rect>> limits=new HashMap<>();
    private record Rect(double lowX,double lowZ,double highX,double highZ) {}
    private WalkEdge(int x,int z,List<RoadEnvelope.Deck> faces){this.x=x;this.z=z;this.faces=faces;}
    static WalkEdge of(int x,int z,List<RoadEnvelope.Deck> faces){
        for(var f:faces)if(f.contact()==RoadEnvelope.Contact.SIDEWALK)return new WalkEdge(x,z,faces);
        return null;
    }
    private static final int N=16;
    private List<Rect> measure(int y){
        var clip=new CollisionColumnRaster.Clip();
        var relevant=new ArrayList<RoadEnvelope.Deck>();
        boolean walk=false;double spanX=0,spanZ=0;
        for(var f:faces){
            clip.face(f);
            if(!clip.heights(x,z,x+1,z+1)||clip.high<=y+1e-7||clip.low-f.thickness()>=y+1-1e-7)continue;
            if(f.flatOverColumn(x,z))return List.of();
            relevant.add(f);
            if(f.contact()==RoadEnvelope.Contact.SIDEWALK){
                walk=true;
                spanX=Math.max(spanX,Math.max(f.a().x(),Math.max(f.b().x(),f.c().x()))-Math.min(f.a().x(),Math.min(f.b().x(),f.c().x())));
                spanZ=Math.max(spanZ,Math.max(f.a().z(),Math.max(f.b().z(),f.c().z()))-Math.min(f.a().z(),Math.min(f.b().z(),f.c().z())));
            }
        }
        if(!walk)return List.of();
        boolean alongX=spanX>=spanZ;
        // Union projected extents within each narrow strip. The diagonal
        // between the two triangles of a quad is never an exposed curb.
        var result=new ArrayList<Rect>();
        for(int i=0;i<N;i++){
            double from=i/(double)N,to=(i+1.)/N;
            double[] b={1,1,0,0};
            for(var f:relevant){
                clip.face(f);
                if(clip.heights(x+(alongX?from:0),z+(alongX?0:from),x+(alongX?to:1),z+(alongX?1:to)))
                    clip.extend(b,x,z);
            }
            if(b[2]-b[0]<1e-7||b[3]-b[1]<1e-7)continue;
            var last=result.isEmpty()?null:result.get(result.size()-1);
            if(last!=null&&(alongX?
                    close(last.highX,b[0])&&close(last.lowZ,b[1])&&close(last.highZ,b[3]):
                    close(last.highZ,b[1])&&close(last.lowX,b[0])&&close(last.highX,b[2]))){
                result.remove(result.size()-1);
                b[0]=last.lowX;b[1]=last.lowZ;
            }
            result.add(new Rect(b[0],b[1],b[2],b[3]));
        }
        if(result.size()==1){
            var b=result.get(0);
            if(close(b.lowX,0)&&close(b.lowZ,0)&&close(b.highX,1)&&close(b.highZ,1))return List.of();
        }
        return result;
    }
    private static boolean close(double a,double b){return Math.abs(a-b)<1e-7;}
    // Native flat sections and entity shapes are immutable. Reuse the
    // result on repeated movement probes until the column stamp changes.
    private VoxelShape previous,result;
    private int previousY;
    VoxelShape nativeContact(int y,VoxelShape raw){
        if(previous==raw&&previousY==y)return result;
        result=limit(y,raw);previous=raw;previousY=y;
        return result;
    }
    private VoxelShape limit(int y,VoxelShape raw){
        if(raw.isEmpty())return raw;
        var rects=limits.computeIfAbsent(y,this::measure);
        if(rects.isEmpty())return raw;
        var r=raw.bounds();
        var mask=Shapes.empty();
        for(var b:rects){
            if(r.maxX<=b.lowX||r.minX>=b.highX||r.maxZ<=b.lowZ||r.minZ>=b.highZ)continue;
            if(r.minX>=b.lowX&&r.maxX<=b.highX&&r.minZ>=b.lowZ&&r.maxZ<=b.highZ)return raw;
            mask=Shapes.joinUnoptimized(mask,Shapes.box(b.lowX,r.minY,b.lowZ,b.highX,r.maxY,b.highZ),BooleanOp.OR);
        }
        return Shapes.joinUnoptimized(raw,mask,BooleanOp.AND);
    }
    List<VoxelShape> contacts(List<VoxelShape> original){
        var result=new ArrayList<VoxelShape>();
        for(var shape:original){
            int y=(int)Math.floor(shape.max(Axis.Y)-1e-7);
            var local=shape.move(-x,-y,-z);
            var trim=limit(y,local);
            if(trim==local)result.add(shape);
            else if(!trim.isEmpty())trim.forAllBoxes((a,b,c,d,e,f)->result.add(Shapes.box(x+a,y+b,z+c,x+d,y+e,z+f)));
        }
        return List.copyOf(result);
    }
}
