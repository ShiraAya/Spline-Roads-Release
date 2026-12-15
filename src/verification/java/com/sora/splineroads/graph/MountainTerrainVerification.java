package com.sora.splineroads.graph;

import java.util.*;

/** Covered ridges and complete local terrain contact, including oblique voxel corners. */
public final class MountainTerrainVerification {
    private static int checks;
    private static void check(boolean condition,String message){checks++;if(!condition)throw new AssertionError(message);}
    private static final BoundaryMesh.Policy OFF=new BoundaryMesh.Policy(BoundaryMesh.Mode.PROTECT,2,2,"");
    private static void coveredRidges(){
        for(int flank:new int[]{0,1})for(int length:new int[]{1,4,12,24}){
            int[] kind=new int[2*(length+8)+length];Arrays.fill(kind,flank);
            Arrays.fill(kind,length+8,2*length+8,2);RoadCut.normalize(kind);
            for(int i=length+8;i<2*length+8;i++)check(kind[i]==2,"a short thick ridge was changed into a shaft to the surface");
        }
        for(int length:new int[]{1,4,12}){
            int[] kind=new int[2*(length+8)+length];Arrays.fill(kind,2);
            Arrays.fill(kind,length+8,2*length+8,0);RoadCut.normalize(kind);
            for(int value:kind)check(value==2,"a bounded short crack interrupted the surrounding bore");
        }
    }
    private static void nearestBank(){
        var path=RoadRibbon.of(RoadCurve.line(new Point3(.25,64,.25),new Point3(12.25,64,.25)));
        var faces=BoundaryMesh.generate(path,4,RoadGraph.Structure.AUTO,OFF,BoundaryMesh.Policy.AUTO,
                (x,z,y,h)->new BoundaryMesh.Ground(z<3?62:z==3?63:65,"minecraft:grass_block"),List.of());
        check(!faces.isEmpty(),"the first outside soil terrace must retain a road contact");
        for(var face:faces)for(var p:List.of(face.a(),face.b(),face.c())){
            check(p.z()<=3+1e-6,"the road skirt skipped the nearby low bank to reach a distant high block");
            check(p.y()<=64+1e-6,"an unrelated higher terrace raised the local road boundary");
        }
    }
    private static double exit(Point3 edge,double nx,double nz){
        int x=(int)Math.floor(edge.x()+nx*1e-7),z=(int)Math.floor(edge.z()+nz*1e-7);
        double tx=nx>0?(x+1-edge.x())/nx:nx<0?(x-edge.x())/nx:Double.POSITIVE_INFINITY;
        double tz=nz>0?(z+1-edge.z())/nz:nz<0?(z-edge.z())/nz:Double.POSITIVE_INFINITY;
        return Math.min(tx,tz);
    }
    private static void voxelCorners(){
        for(double slope:new double[]{.31,.73,-.47}){
            var path=RoadRibbon.of(RoadCurve.line(new Point3(.17,65.25,.29),new Point3(24.37,65.25,.29+24.2*slope)));
            var faces=BoundaryMesh.generate(path,4,RoadGraph.Structure.AUTO,BoundaryMesh.Policy.AUTO,BoundaryMesh.Policy.AUTO,
                    (x,z,y,h)->new BoundaryMesh.Ground(64,"minecraft:grass_block"),List.of());
            var decks=faces.stream().filter(f->!f.endCap()).map(f->new RoadEnvelope.Deck(f.a(),f.b(),f.c(),0,0,0)).toList();
            for(double distance=.08;distance<path.length()-.08;distance+=.073){
                var station=path.station(distance);
                for(int side:new int[]{-1,1}){
                    var edge=station.at(side*2);double nx=side*station.rightX(),nz=side*station.rightZ();
                    double reach=Math.min(1.9,exit(edge,nx,nz));
                    if(reach<.02)continue;
                    for(double fraction:new double[]{.1,.5,.9}){
                        var point=new Point3(edge.x()+nx*reach*fraction,64,edge.z()+nz*reach*fraction);
                        check(decks.stream().anyMatch(d->d.containsXZ(point)&&d.yAt(point)>64-1e-6),
                                "uncovered voxel-corner triangle beside road at "+point+", side="+side+", slope="+slope);
                    }
                }
            }
        }
    }
    public static int run(){checks=0;coveredRidges();nearestBank();voxelCorners();return checks;}
    public static void main(String[] args){
        checks=0;
        if(args.length==0)run();else switch(args[0]){case "ridge"->coveredRidges();case "bank"->nearestBank();case "corners"->voxelCorners();default->throw new IllegalArgumentException(args[0]);}
        System.out.println("Mountain terrain: "+checks+" checks passed");
    }
    private MountainTerrainVerification(){}
}
