package com.sora.splineroads.graph;

import java.util.*;

/** Continuous end faces at automatic fill/bridge transitions, with real deck clearance clipping. */
public final class BoundaryAbutmentVerification {
    private static final BoundaryMesh.Terrain GROUND=(x,z,y,h)->Math.abs(y)<=h+1e-6?
            new BoundaryMesh.Ground(0,"minecraft:grass_block"):null;
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    private static List<BoundaryMesh.Face> mesh(RoadRibbon road,List<RoadEnvelope.Deck> decks){
        return BoundaryMesh.generate(road,5,RoadGraph.Structure.AUTO,BoundaryMesh.Policy.AUTO,BoundaryMesh.Policy.AUTO,GROUND,decks);
    }
    private static double side(double ax,double ay,double bx,double by,double x,double y){return (bx-ax)*(y-ay)-(by-ay)*(x-ax);}
    private static boolean covers(BoundaryMesh.Face f,RoadRibbon.Station row,double x,double y){
        var vertices=List.of(f.a(),f.b(),f.c());double[] vx=new double[3],vy=new double[3];
        for(int i=0;i<3;i++){var p=vertices.get(i).sub(row.center());vx[i]=p.x()*row.rightX()+p.z()*row.rightZ();vy[i]=vertices.get(i).y();}
        double sign=Math.signum(side(vx[0],vy[0],vx[1],vy[1],vx[2],vy[2]));
        return sign!=0&&sign*side(vx[0],vy[0],vx[1],vy[1],x,y)>=-1e-6
                &&sign*side(vx[1],vy[1],vx[2],vy[2],x,y)>=-1e-6&&sign*side(vx[2],vy[2],vx[0],vy[0],x,y)>=-1e-6;
    }
    private static double area(BoundaryMesh.Face f,RoadRibbon.Station row){
        var u=f.b().sub(f.a());var v=f.c().sub(f.a());
        return Math.abs((u.x()*row.rightX()+u.z()*row.rightZ())*v.y()
                -(v.x()*row.rightX()+v.z()*row.rightZ())*u.y())/2;
    }
    public static int run(){
        int checked=0;
        for(double yaw:new double[]{0,.27,.79}){
            var road=RoadRibbon.of(RoadCurve.line(new Point3(.25,1,.25),new Point3(.25+80*Math.cos(yaw),3,.25+80*Math.sin(yaw))));
            var own=RoadEnvelope.decks(road,5,0);
            var faces=mesh(road,own);
            var diamond=BoundaryMesh.generate(road,5,RoadGraph.Structure.AUTO,BoundaryMesh.Policy.AUTO,BoundaryMesh.Policy.AUTO,
                    GROUND,own,0,0,RoadCut.Layout.NONE,false,false,true);
            check(diamond.equals(faces),"A surviving ramp fill retains its complete skin and solid abutment");checked++;
            var caps=faces.stream().filter(f->f.endCap()&&List.of(f.a(),f.b(),f.c()).stream()
                    .mapToDouble(p->Gantries.project(road,p)).average().orElse(0)>10).toList();
            check(!caps.isEmpty(),"automatic fill/bridge transition must have a cross-section");
            double meter=road.length()/2;var row=road.station(meter);
            for(double lateral:new double[]{-2,-1,0,1,2})for(double y:new double[]{.1,.8,1.6})
                check(caps.stream().anyMatch(f->covers(f,row,lateral,y)),"open fill core at "+yaw+" / "+lateral+" / "+y);
            check(caps.size()<100,"an automatic end must use bounded continuous faces");
            check(caps.stream().allMatch(f->f.material().equals("minecraft:grass_block")),"automatic fill ends must continue their adjoining grass finish");
            check(caps.stream().allMatch(f->{
                var u=f.b().sub(f.a());var v=f.c().sub(f.a());
                return (u.y()*v.z()-u.z()*v.y())*row.rightZ()-(u.x()*v.y()-u.y()*v.x())*row.rightX()>-1e-8;
            }),"both halves of the abutment must face outward with the same lighting normal");
            check(caps.stream().flatMap(f->List.of(f.a(),f.b(),f.c()).stream()).allMatch(p->Math.abs(Gantries.project(road,p)-meter)<.2),
                    "the end face must occur once at the fill limit, not every sampled strip");
            var split=new ArrayList<BoundaryMesh.Face>();split.addAll(mesh(road.trim(0,meter),own));split.addAll(mesh(road.trim(meter,road.length()),own));
            double wholeArea=caps.stream().mapToDouble(f->area(f,row)).sum();
            double splitArea=split.stream().filter(f->f.endCap()&&Gantries.project(road,f.a())>10).mapToDouble(f->area(f,row)).sum();
            check(Math.abs(wholeArea-splitArea)<.01,"a fill limit exactly on a work-section seam must have one cap without holes or overlap");
            var lower=RoadRibbon.of(RoadCurve.line(row.center().add(new Point3(-row.rightX()*9,-1,-row.rightZ()*9)),
                    row.center().add(new Point3(row.rightX()*9,-1,row.rightZ()*9))));
            var other=RoadEnvelope.decks(lower,8,3);var neighbors=new ArrayList<>(own);neighbors.addAll(other);
            for(var face:mesh(road,neighbors))if(face.endCap())for(var deck:other){
                var poly=RoadEnvelope.overlap(new RoadEnvelope.Deck(face.a(),face.b(),face.c(),0,0,0),deck);
                check(poly.stream().allMatch(p->p.y()<=.65001||p.y()>=3.99999),"cap closes another road's deck or clearance");
            }
            checked+=22;
        }
        var full=RoadRibbon.of(RoadCurve.line(new Point3(.25,1,.25),new Point3(80.25,1,.25)));
        var neighbors=RoadEnvelope.decks(full,5,0);
        var halves=new ArrayList<BoundaryMesh.Face>();halves.addAll(mesh(full.trim(0,40),neighbors));halves.addAll(mesh(full.trim(40,80),neighbors));
        check(halves.stream().filter(BoundaryMesh.Face::endCap).flatMap(f->List.of(f.a(),f.b(),f.c()).stream())
                .noneMatch(p->Math.abs(p.x()-40.25)<.5),"construction section boundaries must not create internal abutments");
        check(BoundaryMesh.generate(full,5,RoadGraph.Structure.ELEVATED,BoundaryMesh.Policy.AUTO,BoundaryMesh.Policy.AUTO,GROUND,neighbors).isEmpty(),
                "explicit bridge space must remain open");
        return checked+2;
    }
    public static void main(String[] args){System.out.println("Boundary abutment checks: "+run());}
    private BoundaryAbutmentVerification(){}
}
