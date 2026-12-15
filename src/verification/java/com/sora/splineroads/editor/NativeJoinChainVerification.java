package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import net.minecraft.world.level.ChunkPos;
import java.util.*;

/** Real automatic remainder sections must keep their joined pavement, winding and spatial coverage. */
public final class NativeJoinChainVerification {
    private static final UUID OWNER=new UUID(0,13601);
    private static int checks;
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private static RoadGraph.Node node(Point3 position){return new RoadGraph.Node(UUID.randomUUID(),position);}
    private static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,CrossSection profile,RoadGraph.Structure structure){
        var curve=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),OWNER,a.id(),b.id(),curve.out(),curve.in(),profile,5,structure));
    }
    private static CrossSection yellow(){
        var bands=new ArrayList<CrossSection.Band>();
        bands.add(StandardSections.band("left_edge",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,2));
        for(int i=0;i<6;i++)bands.add(StandardSections.band("lane_"+i,CrossSection.Kind.MOTOR,
                i<3?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD,4));
        bands.add(StandardSections.band("right_edge",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,2));
        return new CrossSection("native_chain_yellow_28",1,bands).withLighting(StreetLights.Config.OFF);
    }
    private static CrossSection reverse(CrossSection profile){
        var bands=new ArrayList<CrossSection.Band>();
        for(var b:profile.bands())bands.add(0,new CrossSection.Band(b.id(),b.kind(),
                b.direction()==CrossSection.Flow.FORWARD?CrossSection.Flow.REVERSE:
                b.direction()==CrossSection.Flow.REVERSE?CrossSection.Flow.FORWARD:CrossSection.Flow.NONE,
                b.width(),b.height(),b.material(),b.planting(),b.spacing(),b.tactile()));
        return new CrossSection(profile.id()+"_reverse",1,bands).withLighting(StreetLights.Config.OFF);
    }
    private record Scene(List<RoadGraph.Segment> nativeRoads,RoadGraph.Segment anchor,
                         List<RoadGraph.Segment> pieces,RoadGraph.Node joint){}
    private static Scene scene(double angle,boolean backwards){
        // At angle zero, the ordinary square edge ends below z=16. Turning its
        // 14 m half width onto the native frame crosses that exact chunk edge.
        var origin=new Point3(941.25,63,2.07);var along=new Point3(Math.cos(angle),0,Math.sin(angle));
        var profile=yellow();var a=node(origin);var b=node(origin.add(along.mul(320)));
        var host=road(backwards?b:a,backwards?a:b,backwards?reverse(profile):profile,RoadGraph.Structure.GROUND);
        var access=StandardSections.divided(4,CrossSection.RoadClass.ORDINARY,"rail").withLighting(StreetLights.Config.OFF);
        var t=node(origin.add(along.mul(180)).add(new Point3(0,-12,0)));
        var target=road(t,node(origin.add(along.mul(250)).add(new Point3(0,-12,0))),access,RoadGraph.Structure.OPEN_CUT);
        double local=backwards?296:24;
        var landing=node(DrawnAccess.landing(host,local,access,backwards));
        var link=road(landing,t,access,RoadGraph.Structure.AUTO);
        var nativeRoads=new ArrayList<>(DrawnAccess.plan(List.of(host),host,local,target,t.id(),List.of(link),OWNER));
        var anchor=nativeRoads.stream().filter(r->r.start().id().equals(a.id())||r.end().id().equals(a.id())).findFirst().orElseThrow();
        check(anchor.edge().form()!=null&&anchor.edge().form().kind()==RoadForm.Kind.ACCESS_HOST,
                "automatic section fixture did not meet a real saved native host");
        nativeRoads.add(target);
        double bend=angle+Math.toRadians(8);var direction=new Point3(Math.cos(bend),0,Math.sin(bend));
        var far=node(origin.sub(direction.mul(65.5)));var ordinaryCurve=RoadCurve.line(far.position(),a.position());
        // A legal zero-reach protected boundary must not rely on the default
        // 2 m terrain subscription margin to hide missing pavement coverage.
        var protectedBoundary=new BoundaryMesh.Policy(BoundaryMesh.Mode.PROTECT,0,0,"");
        var ordinary=new RoadGraph.Segment(far,a,new RoadGraph.Edge(UUID.randomUUID(),OWNER,far.id(),a.id(),
                ordinaryCurve.out(),ordinaryCurve.in(),profile,5,RoadGraph.Structure.GROUND,RoadGraph.RailPath.NONE,
                protectedBoundary,protectedBoundary));
        var pieces=RoadJunctions.workSections(ordinary,64,false);
        check(pieces.size()==2&&Math.abs(pieces.get(0).ribbon().length()-64)<1e-8&&
                        Math.abs(pieces.get(1).ribbon().length()-1.5)<1e-8,
                "workSections no longer exercised the real 64 m plus 1.5 m remainder");
        check(pieces.get(0).end().curveCut()&&pieces.get(1).start().curveCut()&&
                        pieces.get(0).edge().alignment().equals(pieces.get(1).edge().alignment()),
                "automatic remainder lost its shared authoring alignment or curve-cut node");
        return new Scene(List.copyOf(nativeRoads),anchor,pieces,a);
    }
    private static double area(RoadEnvelope.Deck face){
        var a=face.a();var b=face.b();var c=face.c();
        return (b.x()-a.x())*(c.z()-a.z())-(b.z()-a.z())*(c.x()-a.x());
    }
    private static Set<Footprint.Cell> cells(List<RoadEnvelope.Deck> faces){
        var cells=new HashSet<Footprint.Cell>();
        for(var face:faces)Footprint.visit(new Footprint.Triangle(face.a(),face.b(),face.c()),cells,16384);
        return cells;
    }
    private static void verify(SpatialRoads index,Scene scene,boolean requireNewChunk){
        var first=index.ribbon(scene.pieces().get(0).edge().id());
        var second=index.ribbon(scene.pieces().get(1).edge().id());
        double half=scene.pieces().get(1).edge().profile().width()/2;
        for(double lateral:new double[]{-half,-8,-4,0,4,8,half})
            check(first.station(first.length()).at(lateral).distance(second.station(0).at(lateral))<1e-7,
                    "real automatic remainder moved the opening to its internal work seam");
        var fixed=scene.anchor().ribbon();boolean nativeStarts=scene.anchor().start().id().equals(scene.joint().id());
        var frame=fixed.station(nativeStarts?0:fixed.length());int sign=nativeStarts?1:-1;
        for(double lateral:new double[]{-half,0,half})
            check(second.station(second.length()).at(lateral).distance(frame.at(sign*lateral))<1e-7,
                    "real automatic remainder failed to meet the saved end frame");
        int newlyCoveredChunks=0;
        for(var piece:scene.pieces()){
            var id=piece.edge().id();var path=index.ribbon(id);
            var reference=RoadEnvelope.decks(piece.ribbon(),piece.edge().profile(),piece.edge().clearance());
            double winding=Math.signum(area(reference.get(0)));
            var actual=index.solid(id);
            for(var face:actual)check(winding*area(face)>1e-8,
                    "native join produced a reversed or degenerate pavement triangle in "+id);
            var occupied=cells(actual);var coverage=index.get(id);
            var rawChunks=new HashSet<Long>();
            for(var cell:cells(reference))rawChunks.add(ChunkPos.asLong(cell.x()>>4,cell.z()>>4));
            var extras=new HashSet<Long>();
            for(var cell:occupied){
                long chunk=ChunkPos.asLong(cell.x()>>4,cell.z()>>4);
                check(coverage.cells().contains(cell),"joined pavement cell is absent from geometry coverage");
                check(coverage.chunks().contains(chunk)&&index.in(chunk).contains(id),
                        "joined pavement crossed a chunk boundary without spatial indexing");
                if(!rawChunks.contains(chunk))extras.add(chunk);
            }
            newlyCoveredChunks+=extras.size();
            for(var row:path.stations())check(row.center().distance(piece.ribbon().station(row.length()).center())<1e-8,
                    "automatic join moved the authored centerline");
        }
        if(requireNewChunk)check(newlyCoveredChunks>0,"chunk-edge fixture failed to require any coverage beyond the raw footprint");
    }
    private static void sameCoverageAsFresh(SpatialRoads index,Collection<RoadGraph.Segment> active,List<RoadGraph.Segment> pieces){
        try(var fresh=new SpatialRoads()){
            fresh.installAll(active);
            for(var piece:pieces){
                var id=piece.edge().id();var actual=index.get(id);var expected=fresh.get(id);
                check(actual.cells().equals(expected.cells()),"obsolete joined footprint cells survived topology restoration");
                check(actual.chunks().equals(expected.chunks()),"obsolete joined chunk coverage survived topology restoration");
                var chunks=new HashSet<>(actual.chunks());chunks.addAll(expected.chunks());
                // Include the original extended chunk even after a correct rollback.
                chunks.add(ChunkPos.asLong(58,1));chunks.add(ChunkPos.asLong(59,1));
                for(long chunk:chunks)check(index.in(chunk).contains(id)==fresh.in(chunk).contains(id),
                        "byChunk retained or lost a native-join owner after topology restoration");
                check(index.solid(id).equals(fresh.solid(id)),"coverage refresh changed actual joined collision decks");
            }
        }
    }
    private static void fixturesAndRollback(Scene scene){
        var active=new ArrayList<>(scene.nativeRoads());active.addAll(scene.pieces());
        try(var index=new SpatialRoads()){
            index.installAll(active);verify(index,scene,true);
            var shortRoad=scene.pieces().get(1);var id=shortRoad.edge().id();
            var raw=index.get(id).ribbon();var joined=index.ribbon(id);var solid=index.solid(id);
            var sign=new Gantries.Gantry(UUID.randomUUID(),shortRoad.ribbon().station(.5).center(),5,
                    Gantries.Kind.FRAME,false,"","",160).withPose(new FacilityTransform.Pose(new Point3(0,2,-40),0));
            var edited=new RoadGraph.Segment(shortRoad.start(),shortRoad.end(),shortRoad.edge().withGantries(List.of(sign)));
            check(FixtureEdits.sameRoadShape(shortRoad,edited),"fixture probe did not use the fixture-only update path");
            // EditorServer retains this prepared after-geometry in its change
            // list while replaceFixtures installs an expanded coverage record.
            var prepared=SpatialRoads.Geometry.withFixtures(index.get(id),edited,edited);
            index.replaceFixtures(prepared);active.set(active.indexOf(shortRoad),edited);
            check(!prepared.chunks().containsAll(index.get(id).chunks()),
                    "fixture publish probe did not retain a raw after-geometry with narrower coverage");
            check(index.trackingChunks(prepared).containsAll(index.get(id).chunks()),
                    "fixture publication used its raw after-geometry and omitted joined pavement subscriptions");
            check(index.get(id).ribbon()==raw&&index.ribbon(id)==joined&&index.solid(id)==solid,
                    "fixture-only edit replaced authoritative or joined pavement geometry");
            verify(index,scene,true);sameCoverageAsFresh(index,active,scene.pieces());
            index.install(shortRoad);active.set(active.indexOf(edited),shortRoad);
            verify(index,scene,true);sameCoverageAsFresh(index,active,scene.pieces());
            var sourceCells=index.get(id).cells();var sourceChunks=index.get(id).chunks();
            try(var copy=index.planningCopy()){
                copy.remove(scene.anchor().edge().id());var without=new ArrayList<>(active);without.remove(scene.anchor());
                sameCoverageAsFresh(copy,without,scene.pieces());
                check(index.get(id).cells().equals(sourceCells)&&index.get(id).chunks().equals(sourceChunks)&&index.ribbon(id)==joined,
                        "planning-copy rollback mutated the published native join coverage");
            }
            index.remove(scene.anchor().edge().id());active.remove(scene.anchor());
            sameCoverageAsFresh(index,active,scene.pieces());
            index.install(scene.anchor());active.add(scene.anchor());
            verify(index,scene,true);sameCoverageAsFresh(index,active,scene.pieces());
        }
    }
    public static int run(){
        checks=0;int scenarios=0;
        for(double angle:new double[]{0,.713})for(boolean backwards:new boolean[]{false,true}){
            var scene=scene(angle,backwards);
            try(var index=new SpatialRoads()){
                index.installAll(scene.nativeRoads());
                for(var piece:scene.pieces())index.install(piece);
                verify(index,scene,angle==0);scenarios++;
            }
        }
        fixturesAndRollback(scene(0,false));
        System.out.println("Native automatic join chain scenarios="+scenarios+", checks="+checks);
        return checks;
    }
    private NativeJoinChainVerification(){}
}
