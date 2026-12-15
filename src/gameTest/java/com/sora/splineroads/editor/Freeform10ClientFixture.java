package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.phys.Vec3;

/** Ordinary roads are installed once; every independent turn is built by native UI input. */
public final class Freeform10ClientFixture {
    public record Site(UUID node,Point3 center,List<RoadGraph.Segment> original,Set<BlockPos> originalCycleSupport){}
    public record Arrow(int arm,String lane,Point3 tip,Set<String> movements){}
    public record Inspection(List<RoadGraph.Segment> roads,List<Arrow> arrows,List<Point3> cycleFloors,int turns,int supportSamples,int collisionSamples){}
    private static void require(boolean value,String message){if(!value)throw new IllegalStateException("Freeform10 fixture: "+message);}
    private static CrossSection section(){
        var bands=new ArrayList<CrossSection.Band>();
        bands.add(StandardSections.band("left_walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3));
        bands.add(StandardSections.band("left_cycle",CrossSection.Kind.CYCLE,CrossSection.Flow.REVERSE,3));
        bands.add(StandardSections.band("left_green",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,1.5));
        bands.add(StandardSections.band("left_edge",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5));
        for(int i=0;i<3;i++)bands.add(StandardSections.band("reverse_"+i,CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4));
        bands.add(StandardSections.band("central_green",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,3));
        for(int i=0;i<3;i++)bands.add(StandardSections.band("forward_"+i,CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4));
        bands.add(StandardSections.band("right_edge",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5));
        bands.add(StandardSections.band("right_green",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,1.5));
        bands.add(StandardSections.band("right_cycle",CrossSection.Kind.CYCLE,CrossSection.Flow.FORWARD,3));
        bands.add(StandardSections.band("right_walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3));
        return new CrossSection("freeform10_ordinary_six_cycle_walk",1,bands).withLighting(StreetLights.Config.OFF);
    }
    public static Site install(ServerPlayer player,Point3 center){
        var level=player.serverLevel();level.setDayTime(6000);level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,level.getServer());
        var node=new RoadGraph.Node(UUID.randomUUID(),center);var profile=section();var roads=new ArrayList<RoadGraph.Segment>();
        for(var offset:List.of(new Point3(150,0,0),new Point3(0,0,150),new Point3(-150,0,0),new Point3(0,0,-150))){
            var end=new RoadGraph.Node(UUID.randomUUID(),center.add(offset));var curve=RoadCurve.line(center,end.position());
            roads.add(new RoadGraph.Segment(node,end,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),node.id(),end.id(),curve.out(),curve.in(),profile,5,RoadGraph.Structure.GROUND)));
        }
        DiamondFeedbackFixture.build(player,new EditHistory.Change(UUID.randomUUID(),List.of(),roads));
        var store=GraphStorage.in(level);var originals=roads.stream().map(r->store.graph.segment(r.edge().id())).toList();
        var support=new HashSet<BlockPos>();
        for(var road:originals){
            var path=road.ribbon();double side=-profile.width()/2;
            for(var band:profile.bands()){
                double mid=side+band.width()/2;side+=band.width();if(band.kind()!=CrossSection.Kind.CYCLE)continue;
                for(double d=32;d<path.length()-2;d+=2){
                    var point=path.station(d).at(mid).add(new Point3(0,band.height(),0));
                    var below=BlockPos.containing(point.x(),point.y()-.2,point.z());
                    if(!level.getBlockState(below).isAir())support.add(below);
                }
            }
        }
        require(!support.isEmpty(),"ordinary cycle fixture has no real ground beneath its surface");
        return new Site(node.id(),center,originals,Set.copyOf(support));
    }
    private static List<RoadGraph.Segment> group(Collection<RoadGraph.Segment> roads,Site site){
        var first=roads.stream().filter(r->r.edge().form()!=null&&r.edge().form().kind()==RoadForm.Kind.CLASSIC_ARM
                &&(r.start().id().equals(site.node)||r.end().id().equals(site.node))).findFirst().orElse(null);
        if(first==null)return List.of();var group=first.edge().form().group();
        return roads.stream().filter(r->r.edge().form()!=null&&r.edge().form().group().equals(group)).toList();
    }
    private static boolean covers(RoadEnvelope.Deck face,Point3 point){
        var a=face.a();var b=face.b();var c=face.c();double bx=b.x()-a.x(),bz=b.z()-a.z(),cx=c.x()-a.x(),cz=c.z()-a.z();
        double area=bx*cz-bz*cx;if(Math.abs(area)<1e-10)return false;
        double px=point.x()-a.x(),pz=point.z()-a.z(),u=(px*cz-pz*cx)/area,v=(bx*pz-bz*px)/area;
        return u>=-1e-7&&v>=-1e-7&&u+v<=1+1e-7&&Math.abs(a.y()+(b.y()-a.y())*u+(c.y()-a.y())*v-point.y())<.015;
    }
    public static Inspection geometry(Collection<RoadGraph.Segment> input,Site site,int expectedTurns){
        var roads=group(input,site);require(!roads.isEmpty(),"independent-turn group is missing");
        int turns=(int)roads.stream().filter(r->r.edge().form().kind()==RoadForm.Kind.CLASSIC_TURN&&r.start().socket()!=null).count();
        require(turns==expectedTurns,"expected "+expectedTurns+" independent turns, found "+turns);
        var mouths=roads.stream().filter(r->r.start().id().equals(site.node)||r.end().id().equals(site.node)).toList();
        require(mouths.size()==4,"saved crossroad lost one of its four approaches");
        var first=mouths.get(0);var node=first.start().id().equals(site.node)?first.start():first.end();var hub=RoadJunctions.hub(node,mouths);
        require(hub!=null,"saved crossroad has no lane connection hub");
        var paint=new ArrayList<RoadEnvelope.Deck>();
        for(var road:roads){
            require(road.edge().cycleSpans().isEmpty(),"ordinary at-grade independent turn created a cycle underpass on "+road.edge().id());
            for(var face:road.edge().surfaceForm().faces())if(face.layer()==RoadForm.Layer.PAINT){
                var o=road.start().position();var triangle=new RoadEnvelope.Deck(o.add(face.a()),o.add(face.b()),o.add(face.c()),0,0);
                if(Math.abs((triangle.b().x()-triangle.a().x())*(triangle.c().z()-triangle.a().z())
                        -(triangle.b().z()-triangle.a().z())*(triangle.c().x()-triangle.a().x()))>1e-10)paint.add(triangle);
            }
        }
        var arrows=new ArrayList<Arrow>();
        for(var road:mouths){
            var arm=RoadJunctions.Arm.at(road,node);var flow=arm.starts()?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
            int ordinal=-1;for(int i=0;i<site.original.size();i++)if(site.original.get(i).edge().alignment().equals(road.edge().alignment()))ordinal=i;
            require(ordinal>=0,"saved approach changed its source alignment");var full=site.original.get(ordinal);var fullPath=full.ribbon();
            double stop=JunctionMarkings.stopDistance(road,arm.starts(),hub.cuts().get(road.edge().id()));
            for(var lane:LaneTapers.lanes(road.edge().profile()))if(lane.flow()==flow){
                var movements=new TreeSet<String>();
                for(var turn:hub.turns())if(turn.key().from().equals(TrafficSignals.port(arm))&&turn.key().lane().equals(lane.id()))movements.add(turn.movement());
                require(!movements.isEmpty(),"zero-exit lane / empty-direction cross: arm="+ordinal+" lane="+lane.id());
                require(movements.contains("直行"),"independent turn removed the main lane's straight route: arm="+ordinal+" lane="+lane.id());
                double scale=Math.min(1,(lane.width()-.5)/3.8),distance=stop+7-2.3*scale;
                var point=fullPath.station(full.start().id().equals(site.node)?distance:fullPath.length()-distance).at(lane.center()).add(new Point3(0,lane.height(),0));
                require(paint.stream().anyMatch(f->covers(f,point)),"actual saved arrowhead is missing for arm="+ordinal+" lane="+lane.id());
                arrows.add(new Arrow(ordinal,lane.id(),point,Set.copyOf(movements)));
            }
        }
        require(arrows.size()==12,"did not inspect all twelve incoming motor lanes");
        var cycles=new ArrayList<Point3>();
        for(var road:roads)if(road.edge().form().kind()==RoadForm.Kind.CLASSIC_ARM){
            var o=road.start().position();var cycleDecks=road.edge().surfaceForm().faces().stream()
                    .filter(f->f.layer()==RoadForm.Layer.DECK&&f.material().equals("splineroads:road/asphalt"))
                    .map(f->new RoadEnvelope.Deck(o.add(f.a()),o.add(f.b()),o.add(f.c()),0,0)).toList();
            var path=road.ribbon();double side=-road.edge().profile().width()/2;
            for(var band:road.edge().profile().bands()){
                double mid=side+band.width()/2;side+=band.width();if(band.kind()!=CrossSection.Kind.CYCLE)continue;
                for(double d=1;d<path.length();d+=2){
                    var row=path.station(d);var point=path.band(row,mid).at(mid).add(new Point3(0,band.height(),0));
                    require(Math.abs(point.y()-site.center.y()-band.height())<1e-5,"cycle ribbon was dug below its authored elevation at "+point);
                    // A bypass can replace this former band with its grass
                    // verge. Sample unchanged cycle asphalt owned by this arm,
                    // never a different road's grass DECK at the same height.
                    var from=point.add(new Point3(0,2,0));var down=new Point3(0,-1,0);
                    if(cycleDecks.stream().anyMatch(f->covers(f,point)&&Math.abs(f.ray(from,down)-2)<.025))cycles.add(point);
                }
            }
        }
        require(cycles.size()>100,"insufficient actual ordinary cycle deck samples");
        return new Inspection(roads,List.copyOf(arrows),List.copyOf(cycles),turns,0,0);
    }
    /** A polling read: incomplete construction returns null; a complete but bad
     * construction throws and cannot be mistaken for a successful screenshot. */
    public static Inspection installed(ServerPlayer player,Site site,int expectedTurns){
        var level=player.serverLevel();var store=GraphStorage.in(level);
        var roads=store.graph.edges().stream().map(e->store.graph.segment(e.id())).toList();var candidates=group(roads,site);
        if(candidates.stream().filter(r->r.edge().form().kind()==RoadForm.Kind.CLASSIC_TURN&&r.start().socket()!=null).count()!=expectedTurns)return null;
        var result=geometry(candidates,site,expectedTurns);var ids=new HashSet<UUID>();for(var road:result.roads)ids.add(road.edge().id());
        int support=0,collision=0;
        for(var point:result.cycleFloors){
            var below=BlockPos.containing(point.x(),point.y()-.2,point.z());
            if(site.originalCycleSupport.contains(below)){
                require(!level.getBlockState(below).isAir(),"construction dug a trench under an unchanged ordinary cycle strip at "+below);support++;
            }
            var from=point.add(new Point3(0,2,0));var down=new Point3(0,-1,0);double floor=Double.POSITIVE_INFINITY;
            for(var id:ids)for(var face:store.spatial.solid(id))floor=Math.min(floor,face.ray(from,down));
            // roadHits is an editor selection ray: it also selects signposts,
            // planting and other fixtures. The physics floor is spatial.solid.
            if(Math.abs(floor-2)>=.025){
                var hits=ContinuousCollision.roadHits(level,new Vec3(from.x(),from.y(),from.z()),new Vec3(0,-1,0),2.1,ids::contains);
                var detail=new ArrayList<String>();
                for(var id:ids){var geometry=store.spatial.get(id);double fixtures=geometry.fittings().stream().mapToDouble(f->f.ray(from,down)).min().orElse(Double.POSITIVE_INFINITY);
                    double roadside=store.spatial.roadsideContacts(id).stream().mapToDouble(f->f.ray(from,down)).min().orElse(Double.POSITIVE_INFINITY);
                    double solid=store.spatial.solid(id).stream().mapToDouble(f->f.ray(from,down)).min().orElse(Double.POSITIVE_INFINITY);
                    if(Math.min(solid,Math.min(fixtures,roadside))<=2.1)detail.add(id+" solid="+solid+" fittings="+fixtures+" roadside="+roadside);
                }
                require(false,"actual cycle collision floor is absent or below its surface at "+point+"; solid="+floor+"; selection="+hits+"; components="+detail);
            }
            collision++;
        }
        require(support>20&&collision>100,"ordinary cycle ground/collision inspection was incomplete");
        return new Inspection(result.roads,result.arrows,result.cycleFloors,result.turns,support,collision);
    }
    private Freeform10ClientFixture(){}
}
