package com.sora.splineroads.graph;

import java.util.*;
import java.util.function.Function;

/** Exact physical and rendered ownership at an oblique host grade seam. */
public final class Fix16MouthSurfaceVerification {
    private static int checks;
    private static long sequence;
    private static final UUID OWNER=new UUID(0,1622);
    private static UUID id(){return new UUID(1622,++sequence);}
    private static void check(boolean yes,String why){checks++;if(!yes)throw new AssertionError(why);}
    private static CrossSection profile(){return StandardSections.ALL.stream().map(StandardSections.Preset::section)
            .filter(p->p.id().equals("r1")).findFirst().orElseThrow().withLighting(StreetLights.Config.OFF);}
    private static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,UUID alignment){
        var c=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(id(),OWNER,a.id(),b.id(),c.out(),c.in(),profile(),5,RoadGraph.Structure.AUTO).withAlignment(alignment));
    }
    private static double area(Collection<RoadEnvelope.Deck> faces){return faces.stream().mapToDouble(f->Math.abs(f.area())/2).sum();}
    private static List<RoadEnvelope.Deck> triangles(List<Point3> polygon,int strip){
        var result=new ArrayList<RoadEnvelope.Deck>();for(int i=2;i<polygon.size();i++){
            var face=new RoadEnvelope.Deck(polygon.get(0),polygon.get(i-1),polygon.get(i),0,strip);
            if(Math.abs(face.area())>1e-10)result.add(face);
        }
        return result;
    }
    private static List<RoadEnvelope.Deck> rendered(RoadRibbon path,Map<Integer,List<RoadEnvelope.Deck>> masks){
        var result=new ArrayList<RoadEnvelope.Deck>();
        for(var q:new JunctionFaces(path,profile(),List.of(),masks,List.of()).quads())if(q.layer()==JunctionFaces.Layer.BAND){
            result.addAll(triangles(List.of(q.a(),q.b(),q.c(),q.d()),0));
        }
        return result;
    }
    private static RoadRibbon path(){
        double[] xs={0,8,14,18,22,26,30,34,45},zs={0,.08,.3,.7,1.25,1.9,2.7,4.8,8};
        var points=new ArrayList<Point3>();for(int i=0;i<xs.length;i++)points.add(new Point3(xs[i],64+.15*Math.max(0,xs[i]-20),zs[i]));
        var rows=new ArrayList<RoadRibbon.Station>();double meter=0;
        for(int i=0;i<points.size();i++){
            if(i>0)meter+=points.get(i).distance(points.get(i-1));
            var direction=points.get(Math.min(points.size()-1,i+1)).sub(points.get(Math.max(0,i-1)));double length=Math.hypot(direction.x(),direction.z());
            rows.add(new RoadRibbon.Station(points.get(i),-direction.z()/length,direction.x()/length,meter));
        }
        return new RoadRibbon(rows);
    }
    private static void exactSurface(){
        var start=new RoadGraph.Node(id(),new Point3(0,64,0));var seam=new RoadGraph.Node(id(),new Point3(20,64,0));var end=new RoadGraph.Node(id(),new Point3(80,73,0));
        var alignment=id();var first=road(start,seam,alignment);var last=road(seam,end,alignment);var lane=LaneTapers.lanes(profile()).get(0);
        var socket=new RoadGraph.Node(id(),start.position(),Map.of(),new RoadGraph.LaneSocket(start.id(),lane.id(),first.edge().startPort(),first.edge().startPort(),0));
        var rawPath=path();var branch=road(socket,new RoadGraph.Node(id(),rawPath.stations().get(rawPath.stations().size()-1).center()),id());
        var all=List.of(first,last,branch);Function<UUID,List<RoadGraph.Segment>> near=node->all.stream().filter(r->r.start().id().equals(node)||r.end().id().equals(node)).toList();
        Function<RoadGraph.Segment,RoadRibbon> ribbons=r->r.edge().id().equals(branch.edge().id())?rawPath:r.ribbon();
        Function<RoadGraph.Segment,List<RoadEnvelope.Deck>> surfaces=r->RoadEnvelope.decks(ribbons.apply(r),r.edge().profile(),5);
        var fitted=RampMouthSurface.apply(rawPath,branch,near,ribbons);var raw=RoadEnvelope.decks(fitted,profile(),5);
        var owners=new ArrayList<RoadEnvelope.Deck>();owners.addAll(surfaces.apply(first));owners.addAll(surfaces.apply(last));
        int mismatches=0;for(var face:raw)for(var owner:owners)if(RoadEnvelope.hasArea(RoadEnvelope.overlap(face,owner))&&!RoadEnvelope.coplanarOverlap(face,owner))mismatches++;
        check(mismatches>0,"fixture has a real diagonal host grade seam which row crossfall cannot represent");
        var exact=RampMouthSurface.conform(raw,fitted,branch,near,ribbons,surfaces);
        check(Math.abs(area(raw)-area(exact))<1e-7,"exact mouth partition retains every square metre of projected pavement");
        var masks=new HashMap<Integer,List<RoadEnvelope.Deck>>();var shared=new ArrayList<RoadEnvelope.Deck>();
        double maximum=0;
        for(var face:exact)for(var owner:owners){
            var overlap=RoadEnvelope.overlap(face,owner);if(!RoadEnvelope.hasArea(overlap))continue;
            check(RoadEnvelope.coplanarOverlap(face,owner),"every shared physical fragment is exactly on its owner plane");
            for(var p:overlap)maximum=Math.max(maximum,Math.abs(face.yAt(p)-owner.yAt(p)));
            shared.addAll(triangles(overlap,face.strip()));masks.computeIfAbsent(face.strip(),key->new ArrayList<>()).add(owner);
        }
        check(maximum<1e-8,"shared fragment height discrepancy is numerical roundoff only");
        var physical=new ArrayList<RoadEnvelope.Deck>();for(var face:exact)physical.addAll(LaneJunctions.clip(face,masks.getOrDefault(face.strip(),List.of())));
        var visual=rendered(fitted,RampMouthSurface.renderMasks(fitted,profile(),exact,masks));
        check(Math.abs(area(physical)+area(shared)-area(raw))<1e-7,"host and remaining physical deck exactly cover the original footprint");
        check(Math.abs(area(visual)-area(physical))<1e-7,"per-band renderer and merged physical deck erase exactly the same shared area");
        var index=new DeckClipIndex(shared);var local=new ArrayList<RoadEnvelope.Deck>();double duplicate=0;
        for(var face:visual){local.clear();index.collect(face.a(),face.b(),face.c(),face.c(),local);for(var owner:local)duplicate+=area(triangles(RoadEnvelope.overlap(face,owner),0));}
        check(duplicate<1e-7,"no raw rendered triangle remains above or below a host-owned fragment");
        System.out.printf(Locale.ROOT,"mouth seam: %d raw plane mismatches, exact max error %.12g m, footprint %.9f m2, shared %.9f m2, physical/render %.9f/%.9f m2%n",
                mismatches,maximum,area(raw),area(shared),area(physical),area(visual));

        var unconnected=new RoadGraph.Segment(new RoadGraph.Node(socket.id(),socket.position()),branch.end(),branch.edge());
        check(RampMouthSurface.conform(raw,fitted,unconnected,near,ribbons,surfaces)==raw,"an unrelated road has no socket conformation permission");
    }
    private static void foreignRenderMask(){
        var path=RoadRibbon.of(RoadCurve.line(new Point3(0,64,0),new Point3(20,64,0)),true,true);var physical=RoadEnvelope.decks(path,profile(),5);
        var foreign=new HashMap<Integer,List<RoadEnvelope.Deck>>();var rise=new Point3(0,6,0);
        for(var face:physical)foreign.computeIfAbsent(face.strip(),key->new ArrayList<>()).add(new RoadEnvelope.Deck(face.a().add(rise),face.b().add(rise),face.c().add(rise),5,face.strip()));
        var visible=rendered(path,RampMouthSurface.renderMasks(path,profile(),physical,foreign));
        check(Math.abs(area(visible)-area(physical))<1e-8,"an owner at another level cannot erase any raw rendered pavement");
    }
    public static int run(){checks=0;exactSurface();foreignRenderMask();System.out.println("Fix16 mouth surface: "+checks+" checks");return checks;}
    public static void main(String[] args){run();}
    private Fix16MouthSurfaceVerification(){}
}
