package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.lang.reflect.*;
import java.util.*;

/** Uses real generated lamp bodies, real work cuts and the actual production relocation transaction. */
public final class Fix16HostFixtureVerification {
    private static int checks;
    private static final UUID OWNER=new UUID(0,1619);
    private static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private static CrossSection preset(String id){return StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals(id)).findFirst().orElseThrow();}
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile,RoadGraph.Structure structure){
        var x=new RoadGraph.Node(UUID.randomUUID(),a);var y=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(x,y,new RoadGraph.Edge(UUID.randomUUID(),OWNER,x.id(),y.id(),c.out(),c.in(),profile,5,structure));
    }
    private static List<RoadGraph.Segment> lit(List<RoadGraph.Segment> roads,boolean piers){
        var result=new ArrayList<RoadGraph.Segment>();
        for(var r:roads){
            if(piers){var path=r.ribbon();var row=path.station(path.length()*.5);
                var pier=new BridgePiers.Pier(path.length()*.5,row.center().add(new Point3(0,-.35,0)),40,row.rightX(),row.rightZ(),3,false);
                r=new RoadGraph.Segment(r.start(),r.end(),r.edge().withSupports(new BridgePiers.Layout(true,List.of(pier))));
            }
            result.add(new RoadGraph.Segment(r.start(),r.end(),r.edge().withStreetLights(StreetLights.candidates(r,1,1))));
        }
        return List.copyOf(result);
    }
    private static LaneJunctions.Target target(List<RoadGraph.Segment> roads,Point3 point,String id){
        for(var r:roads){var path=r.ribbon();double meter=Gantries.project(path,point);
            if(path.station(meter).center().distance(point)<1e-6)return new LaneJunctions.Target(r,LaneTapers.lanes(r.edge().profile()).stream().filter(l->l.id().equals(id)).findFirst().orElseThrow(),meter/path.length(),0,0);
        }
        throw new AssertionError("fixture target missing");
    }
    private static Point3 at(LaneJunctions.Target t){var path=t.host().ribbon();return path.station(path.length()*t.parameter()).at(t.lane().center());}
    @SuppressWarnings("unchecked") private static Map<UUID,List<RoadEnvelope.Deck>> hostFittings(List<RoadGraph.Segment> family,SpatialRoads spatial,LaneJunctions.Target from,LaneJunctions.Target to){
        try{var method=EditorServer.class.getDeclaredMethod("rampHostFittings",Collection.class,SpatialRoads.class);method.setAccessible(true);return (Map<UUID,List<RoadEnvelope.Deck>>)method.invoke(null,family,spatial);}
        catch(NoSuchMethodException fix15){
            // Exact fix15 inline behavior, retained only so this regression can
            // be run against the frozen release without modifying that release.
            var result=new HashMap<UUID,List<RoadEnvelope.Deck>>();
            for(var t:List.of(from,to)){var host=spatial.get(t.host().edge().id());var lamps=new HashSet<RoadFixtures.Part>();
                for(var lamp:host.segment().edge().streetLights())lamps.addAll(lamp.parts());
                if(!lamps.isEmpty())result.put(host.segment().edge().id(),host.fixtures().stream().filter(p->!lamps.contains(p)).flatMap(p->p.collision().stream()).toList());
            }
            return result;
        }catch(InvocationTargetException failure){throw new IllegalStateException(failure.getCause());}
        catch(ReflectiveOperationException failure){throw new IllegalStateException(failure);}
    }
    private static EditHistory.Change include(SpatialRoads spatial,EditHistory.Change change,List<RoadGraph.Segment> route){
        try{var method=StreetLighting.class.getDeclaredMethod("includeRampHostLights",SpatialRoads.class,EditHistory.Change.class,Collection.class);method.setAccessible(true);return (EditHistory.Change)method.invoke(null,spatial,change,route);}
        catch(NoSuchMethodException fix15){return change;}
        catch(InvocationTargetException failure){throw new IllegalStateException(failure.getCause());}
        catch(ReflectiveOperationException failure){throw new IllegalStateException(failure);}
    }
    private static void obstacles(List<RampRouting.Obstacle> out,List<RoadEnvelope.Deck> faces,Point3 p,double r,UUID owner,String label){
        for(var face:faces){var h=face.heights(p.x()-r,p.z()-r,p.x()+r,p.z()+r);if(h==null)continue;
            out.add(new RampRouting.Obstacle(h[0]-face.thickness()-5-.25,h[1]+face.clearance()+RoadEnvelope.THICKNESS+.25,owner,label,face));}
    }
    private static RampRouting.ClearanceSurvey survey(SpatialRoads spatial,Map<UUID,List<RoadEnvelope.Deck>> fittings,boolean fixtures){
        return(p,r,y)->{
            var result=new ArrayList<RampRouting.Obstacle>();
            for(var g:spatial.query(p.x()-r,p.z()-r,p.x()+r,p.z()+r)){
                obstacles(result,g.decks(),p,r,g.segment().edge().alignment(),"road");
                if(fixtures)obstacles(result,fittings.getOrDefault(g.segment().edge().id(),g.fittings()),p,r,null,"道路设施");
            }
            return new RampRouting.Clearance(-64,320,Double.NEGATIVE_INFINITY,true,result);
        };
    }
    private static double grade(List<RoadGraph.Segment> route){
        double maximum=0;for(var r:route)for(int i=0;i<=128;i++){var t=r.curve().tangent(i/128d);maximum=Math.max(maximum,Math.abs(t.y())/Math.hypot(t.x(),t.z()));}return maximum;
    }
    private static EditHistory.Change connect(List<RoadGraph.Segment> original,List<RoadGraph.Segment> route,LaneJunctions.Target from,LaneJunctions.Target to){
        var old=new LinkedHashMap<UUID,RoadGraph.Segment>();var data=new LinkedHashMap<UUID,RoadGraph.Segment>();
        for(var r:original){old.put(r.edge().id(),r);data.put(r.edge().id(),r);}
        var touched=new HashSet<UUID>();var replaced=new HashSet<UUID>();
        var a=new LaneJunctions.Choice(from.host().edge().id(),from.lane().id(),0,0,from.host().edge().alignment());
        var b=new LaneJunctions.Choice(to.host().edge().id(),to.lane().id(),0,0,to.host().edge().alignment());
        for(int i=0;i<route.size();i++){
            var edit=RoadJunctions.connect(route.get(i),data.values(),i==0,i+1==route.size(),a,b,false,RampOptions.DEFAULT,route);
            for(var r:edit.before()){data.remove(r.edge().id());if(old.containsKey(r.edge().id()))replaced.add(r.edge().id());}
            for(var r:edit.after()){data.put(r.edge().id(),r);touched.add(r.edge().id());}
        }
        return new EditHistory.Change(UUID.randomUUID(),replaced.stream().map(old::get).toList(),data.values().stream().filter(r->touched.contains(r.edge().id())).toList());
    }
    private static boolean blocks(StreetLights.Site lamp,List<RoadEnvelope.Deck> pavement){
        var checks=new StreetLighting.ObstacleChecks();return checks.blocked(lamp.parts().stream().flatMap(p->p.collision().stream()).toList(),pavement);
    }
    private static void staged(List<RoadGraph.Segment> original,List<RoadGraph.Segment> route,LaneJunctions.Target from,LaneJunctions.Target to){
        var state=new net.minecraft.nbt.CompoundTag();state.putInt("Schema",1);var store=GraphStorage.read(state);
        try{
            for(var road:original){store.graph.insert(store.graph.revision(),road);store.spatial.install(road);}
            var reserved=new HashMap<Long,List<RoadEnvelope.Deck>>();
            for(var road:route){var geometry=SpatialRoads.Geometry.of(road);for(long chunk:geometry.chunks())reserved.computeIfAbsent(chunk,k->new ArrayList<>()).addAll(geometry.decks());}
            var a=new LaneJunctions.Choice(from.host().edge().id(),from.lane().id(),0,0,from.host().edge().alignment());
            var b=new LaneJunctions.Choice(to.host().edge().id(),to.lane().id(),0,0,to.host().edge().alignment());
            var steps=new ArrayList<EditHistory.Change>();int left=0,right=route.size()-1;boolean forward=true;
            while(left<=right){
                int i=forward?left++:right--;forward=!forward;
                var current=store.graph.edges().stream().map(e->store.graph.segment(e.id())).toList();
                var layout=RoadJunctions.connect(route.get(i),current,i==0,i+1==route.size(),a,b,false,RampOptions.DEFAULT,route);
                var change=new EditHistory.Change(UUID.randomUUID(),layout.before(),layout.after());
                change=StreetLighting.plan(null,store,change,reserved,p->{throw new AssertionError("fixture lamps should use deck or bracket support");},route);
                for(var before:change.before())check(before.equals(store.graph.segment(before.edge().id())),"staged replan did not retain the exact original lamp state");
                store.graph.replace(store.graph.revision(),change.before(),change.after(),OWNER,true);
                for(var before:change.before())store.spatial.remove(before.edge().id());for(var after:change.after())store.spatial.install(after);
                for(var after:change.after())store.spatial.validate(store.spatial.get(after.edge().id()),Set.of(after.edge().id()));
                steps.add(change);
            }
            for(var edge:store.graph.edges())store.spatial.validate(store.spatial.get(edge.id()),Set.of(edge.id()));
            for(int i=steps.size()-1;i>=0;i--){
                var undo=steps.get(i).reverse();store.graph.replace(store.graph.revision(),undo.before(),undo.after(),OWNER,true);
                for(var before:undo.before())store.spatial.remove(before.edge().id());for(var after:undo.after())store.spatial.install(after);
            }
            check(store.graph.edges().size()==original.size()&&original.stream().allMatch(r->r.equals(store.graph.segment(r.edge().id()))),"staged undo did not restore original lights, supports and work cuts");
            System.out.println("staged lamp relocation/validation/undo passed for "+steps.size()+" actual route sections");
        }finally{store.spatial.close();}
    }
    private static void fixture(boolean reverse){
        var profile=preset("o6_green").withLighting(StreetLights.Config.DEFAULT);
        var a0=new Point3(-160,56,0);var a1=new Point3(80,56,0);var b0=new Point3(100,66.4,-60);var b1=new Point3(100,66.4,220);
        var a=road(reverse?a1:a0,reverse?a0:a1,profile,RoadGraph.Structure.GROUND);
        var b=road(reverse?b1:b0,reverse?b0:b1,profile,RoadGraph.Structure.ELEVATED);
        // Reversing the alignment also moves its 64m work cuts. Each phase puts
        // a generated outer lamp just beyond the selected piece's upstream cut.
        b=new RoadGraph.Segment(b.start(),b.end(),b.edge().withPaintPhase(reverse?12:4));
        var left=lit(RoadJunctions.workSections(a,64,false),false);var right=lit(RoadJunctions.workSections(b,64,false),true);
        var from=target(left,new Point3(0,56,0),reverse?"lane_0":"lane_5");
        var to=target(right,new Point3(100,66.4,reverse?96:76),reverse?"lane_0":"lane_5");
        var other=road(new Point3(500,66.4,400),new Point3(500,66.4,520),profile,RoadGraph.Structure.ELEVATED);
        other=new RoadGraph.Segment(other.start(),other.end(),other.edge().withAlignment(b.edge().alignment()).withStreetLights(StreetLights.candidates(other,1,1)));
        var original=new ArrayList<>(left);original.addAll(right);original.add(other);
        var tag=new net.minecraft.nbt.CompoundTag();tag.putInt("Schema",1);var store=GraphStorage.read(tag);
        try{
            for(var r:original){store.graph.insert(store.graph.revision(),r);store.spatial.install(r);}
            var familyIds=new HashSet<UUID>();familyIds.addAll(store.spatial.authoredRoad(from.host().edge().id()));familyIds.addAll(store.spatial.authoredRoad(to.host().edge().id()));
            var family=familyIds.stream().map(store.graph::segment).toList();
            check(!familyIds.contains(other.edge().id()),"disconnected road with same alignment is not a socket host family");
            var draft=road(at(from),at(to),preset("r1").withLighting(StreetLights.Config.OFF),RoadGraph.Structure.AUTO);
            var reference=RampRouting.fitClearance(draft,from,to,List.of(),RampOptions.DEFAULT,survey(store.spatial,Map.of(),false),family).segments();
            var filtered=hostFittings(family,store.spatial,from,to);
            for(var host:family){
                var remaining=filtered.getOrDefault(host.edge().id(),store.spatial.get(host.edge().id()).fittings());
                for(var lamp:host.edge().streetLights())for(var part:lamp.parts())for(var face:part.collision())
                    check(!remaining.contains(face),"generated lamp on a connected neighboring work piece remains a fixed survey obstacle");
            }
            var fitted=RampRouting.fitClearance(draft,from,to,List.of(),RampOptions.DEFAULT,survey(store.spatial,filtered,true),family).segments();
            System.out.printf(Locale.ROOT,"fixture %s reference/fitted maximum grade %.3f%% / %.3f%%%n",reverse?"lane_0":"lane_5",grade(reference)*100,grade(fitted)*100);
            check(grade(fitted)<=grade(reference)+.025,"owned generated lamp creates an unnecessary sharp grade spike: "+grade(fitted)+" vs clean "+grade(reference));
            // Relocation applies to the actual fitted pavement, including its
            // fixed pier avoidance, rather than a fixture-free reference shape.
            var faces=fitted.stream().flatMap(r->RoadEnvelope.decks(r.ribbon(),r.edge().profile(),5).stream()).toList();
            var neighboring=new ArrayList<RoadGraph.Segment>();
            for(var r:family)if(!r.edge().id().equals(from.host().edge().id())&&!r.edge().id().equals(to.host().edge().id())&&r.edge().streetLights().stream().anyMatch(l->blocks(l,faces)))neighboring.add(r);
            if(Boolean.getBoolean("fix16.trace"))for(var r:family){
                boolean chosen=r.edge().id().equals(from.host().edge().id())||r.edge().id().equals(to.host().edge().id());
                for(var lamp:r.edge().streetLights())if(r.edge().alignment().equals(b.edge().alignment()))
                    System.out.println("trace lamp "+lamp.foot()+" selectedPiece="+chosen+" blocks="+blocks(lamp,faces));
            }
            check(!neighboring.isEmpty(),"fixture must hit an actual generated lamp on an adjacent work piece");
            System.out.printf(Locale.ROOT,"fixture %s neighbor lamps obstruct %d work pieces, clean max grade %.3f%%%n",reverse?"lane_0":"lane_5",neighboring.size(),grade(reference)*100);
            for(var r:family){var g=store.spatial.get(r.edge().id());
                var keep=filtered.getOrDefault(r.edge().id(),g.fittings());
                for(var deck:g.fittings())if(deck.pier())check(keep.contains(deck),"fixed support or its PIER identity was removed from the real survey");
            }
            check(!filtered.containsKey(other.edge().id()),"unrelated generated lamps are not exempted from clearance");
            var change=connect(original,fitted,from,to);var before=include(store.spatial,change,fitted);
            for(var adjacent:neighboring){
                check(before.before().stream().anyMatch(r->r.equals(adjacent)),"relocation transaction omits neighboring lamp's original placement for undo");
                check(before.after().stream().anyMatch(r->r.edge().id().equals(adjacent.edge().id())),"omitted survey lamp is not actually included for re-planning");
            }
            for(var host:family)if(change.before().stream().noneMatch(r->r.edge().id().equals(host.edge().id()))
                    &&host.edge().streetLights().stream().noneMatch(l->blocks(l,faces)))
                check(before.before().stream().noneMatch(r->r.edge().id().equals(host.edge().id())),"nonobstructing connected lamp piece was needlessly replanned");
            var planned=StreetLighting.plan(null,store,before,Map.of(),p->{throw new AssertionError("central or bracket lamp should not request terrain");},fitted);
            var rampFaces=planned.after().stream().filter(r->r.edge().profile().roadClass()==CrossSection.RoadClass.RAMP).flatMap(r->RoadEnvelope.decks(r.ribbon(),r.edge().profile(),5).stream()).toList();
            for(var r:planned.after())for(var lamp:r.edge().streetLights())check(!blocks(lamp,rampFaces),"relocated generated lamp still blocks the actual ramp");
            var result=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var r:original)result.put(r.edge().id(),r);
            for(var r:planned.before())result.remove(r.edge().id());for(var r:planned.after())result.put(r.edge().id(),r);
            try(var index=new SpatialRoads()){
                index.installAll(result.values());for(var r:result.values())index.validate(index.get(r.edge().id()),Set.of(r.edge().id()));
            }
            check(result.get(other.edge().id()).equals(other),"lamp transaction altered an unrelated same-alignment component");
            for(var r:planned.after())result.remove(r.edge().id());for(var r:planned.before())result.put(r.edge().id(),r);
            check(result.size()==original.size()&&original.stream().allMatch(r->r.equals(result.get(r.edge().id()))),"undo does not restore the precise original lamp sites and supports");
            staged(original,fitted,from,to);
            System.out.printf(Locale.ROOT,"PASS fix16 %s: real neighbor lamp relocated, fixed supports retained, undo exact, grade %.3f%%%n",reverse?"lane_0":"lane_5",grade(fitted)*100);
        }finally{store.spatial.close();}
    }
    public static int run(){checks=0;fixture(false);fixture(true);System.out.println("Fix16 host fixture checks: "+checks);return checks;}
    public static void main(String[] args){run();}
    private Fix16HostFixtureVerification(){}
}
