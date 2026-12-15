package com.sora.splineroads.editor.models;

import java.util.*;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Vector3d;

/** Geometry is in blocks, in Blockbench's world axes. Cube corner index bits select +X,+Y,+Z. */
public final class FacilityModel {
    public record Texture(byte[] png, int width, int height) {}
    public record Face(int side, int texture, double u0, double v0, double u1, double v1, int quarterTurns) {}
    public record Cube(List<Vec3> corners, List<Face> faces, boolean light, Vec3 center, List<Vec3> normals) {}
    // Top left, bottom left, bottom right, top right, looking at the outside of each face.
    public static final List<String> SIDES=List.of("north","east","south","west","up","down");
    private static final int[][] CORNERS={{3,1,0,2},{7,5,1,3},{6,4,5,7},{2,0,4,6},{2,6,7,3},{4,0,1,5}};
    public static int corner(int side,int vertex){return CORNERS[side][vertex];}

    public final String id,name,source;
    public final List<Texture> textures;
    public final List<Cube> cubes;
    private final Map<Integer,FacilityCollision> orientations=new HashMap<>();

    FacilityModel(String id,String name,String source,List<Texture> textures,List<Cube> cubes){
        this.id=id;this.name=name;this.source=source;this.textures=List.copyOf(textures);this.cubes=List.copyOf(cubes);
        if(cubes.isEmpty())throw new IllegalArgumentException("模型没有可见方块");
    }
    public synchronized FacilityCollision collision(int rotation){
        return orientations.computeIfAbsent(rotation,r->new FacilityCollision(cubes,r));
    }
    static Cube cube(Matrix4d pose,double[] from,double[] to,List<Face> faces,boolean light){
        var corners=new ArrayList<Vec3>(8);
        for(int i=0;i<8;i++){
            var p=pose.transformPosition(new Vector3d((i&1)==0?from[0]:to[0],(i&2)==0?from[1]:to[1],(i&4)==0?from[2]:to[2]));
            if(!p.isFinite()||Math.max(Math.abs(p.x),Math.max(Math.abs(p.y),Math.abs(p.z)))>2d*30000000*16)
                throw new IllegalArgumentException("模型顶点超出世界可放置范围");
            corners.add(new Vec3(p.x/16,p.y/16,p.z/16));
        }
        var normals=new ArrayList<Vec3>(6);
        for(int side=0;side<6;side++){
            var p=corners.get(corner(side,0));
            normals.add(corners.get(corner(side,1)).subtract(p).cross(corners.get(corner(side,3)).subtract(p)).normalize());
        }
        return new Cube(List.copyOf(corners),List.copyOf(faces),light,corners.get(0).add(corners.get(7)).scale(.5),List.copyOf(normals));
    }
}
