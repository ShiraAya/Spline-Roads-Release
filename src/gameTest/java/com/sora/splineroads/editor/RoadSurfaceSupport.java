package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;

/** Independent support-height oracle: clip authored surface triangles on the existing fix13 grid. */
final class RoadSurfaceSupport {
    static final double HEIGHT_ERROR=1./4096+1e-6;
    private final SpatialRoads index;
    private final Map<Footprint.Cell,List<AABB>> sampled=new HashMap<>();
    RoadSurfaceSupport(SpatialRoads index){this.index=index;}

    double top(Entity entity,Point3 at){
        var body=entity.getBoundingBox();double halfX=(body.maxX-body.minX)/2,halfZ=(body.maxZ-body.minZ)/2;
        double minX=at.x()-halfX,maxX=at.x()+halfX,minZ=at.z()-halfZ,maxZ=at.z()+halfZ;
        double top=Double.NEGATIVE_INFINITY;
        for(int x=(int)Math.floor(minX);x<=Math.floor(maxX);x++)for(int z=(int)Math.floor(minZ);z<=Math.floor(maxZ);z++){
            for(var box:sampled.computeIfAbsent(new Footprint.Cell(x,z),this::column)){
                if(box.maxX>minX&&box.minX<maxX&&box.maxZ>minZ&&box.minZ<maxZ
                        &&box.maxY>=at.y()-.6&&box.maxY<=at.y()+.6)top=Math.max(top,box.maxY);
            }
        }
        if(!Double.isFinite(top))throw new IllegalStateException("没有可行走的道路顶面："+at);
        return top;
    }
    private List<AABB> column(Footprint.Cell cell){
        int x=cell.x(),z=cell.z();var faces=new LinkedHashSet<RoadEnvelope.Deck>();var out=new ArrayList<AABB>();
        for(var road:index.query(x,z,x+1,z+1))faces.addAll(index.solid(road.segment().edge().id()));
        for(var face:faces){
            if(face.heights(x,z,x+1,z+1)==null)continue;
            double min=Math.min(face.a().y(),Math.min(face.b().y(),face.c().y()));
            double max=Math.max(face.a().y(),Math.max(face.b().y(),face.c().y()));
            int n=max-min>1e-5?8:4;
            for(int dz=0;dz<n;dz++)for(int dx=0;dx<n;dx++){
                double left=x+(double)dx/n,right=x+(dx+1.)/n,north=z+(double)dz/n,south=z+(dz+1.)/n;
                var height=face.heights(left,north,right,south);if(height==null)continue;
                out.add(new AABB(left,height[0]-Math.max(1./4096,face.thickness()),north,right,height[1],south));
            }
        }
        return List.copyOf(out);
    }
}
