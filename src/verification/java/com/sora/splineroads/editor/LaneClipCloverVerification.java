package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.lang.reflect.*;
import java.util.*;

/** Actual fitted slow cloverleaf masks, including collector/loop sockets and
 * every connected host piece. Only unrelated terrain/fixture fields are empty. */
public final class LaneClipCloverVerification {
    private static final Class<?>[] SHARED={SpatialRoads.Geometry.class,SpatialRoads.Geometry.class,List.class,List.class,SpatialRoads.Neighbors.class};
    @SuppressWarnings("unchecked") private static <T>T call(String name,Class<?>[] types,Object...args)throws Exception{
        var method=SpatialRoads.class.getDeclaredMethod(name,types);method.setAccessible(true);
        try{return (T)method.invoke(null,args);}catch(InvocationTargetException failure){
            if(failure.getCause() instanceof Exception e)throw e;
            if(failure.getCause() instanceof Error e)throw e;
            throw failure;
        }
    }
    private static CrossSection profile(boolean slow,boolean left){
        var base=StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"green").withLighting(StreetLights.Config.OFF);
        if(!slow)return left?StandardSections.mirror(base):base;
        var bands=new ArrayList<CrossSection.Band>();
        bands.add(new CrossSection.Band("walk_left",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3,.15,"minecraft:smooth_stone"));
        bands.add(new CrossSection.Band("green_left",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,2.5,0,"minecraft:grass_block"));
        bands.add(new CrossSection.Band("cycle_left",CrossSection.Kind.CYCLE,CrossSection.Flow.REVERSE,3,0,"splineroads:road/asphalt"));
        bands.addAll(base.bands());
        bands.add(new CrossSection.Band("cycle_right",CrossSection.Kind.CYCLE,CrossSection.Flow.FORWARD,3,0,"splineroads:road/asphalt"));
        bands.add(new CrossSection.Band("green_right",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,2.5,0,"minecraft:grass_block"));
        bands.add(new CrossSection.Band("walk_right",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3,.15,"minecraft:smooth_stone"));
        var section=new CrossSection("clip_six_slow",1,bands,false,Map.of(),CrossSection.RoadClass.ORDINARY);
        return left?StandardSections.mirror(section):section;
    }
    private static List<RoadGraph.Segment> clover(boolean left){
        var center=new Point3(5208.5,-48,1791.5);var source=InterchangeLayout.place(InterchangeLayout.Style.CLOVERLEAF,new UUID(0,121211),center,-Math.PI/24,false,5,left);
        var ports=new ArrayList<>(source.ports());ports.sort(Comparator.comparingDouble(p->Math.atan2(p.position().z()-center.z(),p.position().x()-center.x())));
        var axes=new ArrayList<InterchangeEditor.Axis>();double ground=ports.stream().mapToDouble(p->p.position().y()).min().orElseThrow();
        for(var port:ports){
            var delta=port.position().sub(center);boolean upper=port.position().y()>ground+1;
            double yaw=upper?(delta.x()>0?0:Math.PI):Math.toRadians(delta.z()>0?75:255);
            var begin=new Point3(center.x(),ground+(upper?10:0),center.z());var end=begin.add(new Point3(Math.cos(yaw)*240,0,Math.sin(yaw)*240));
            var main=source.roads().stream().filter(r->!r.edge().laneConnector()&&(r.start().equals(port)||r.end().equals(port))).findFirst().orElseThrow();
            var path=main.ribbon();var tip=path.station(main.start().equals(port)?0:path.length());
            axes.add(new InterchangeEditor.Axis(RoadRibbon.fromPoints(List.of(begin,end)),profile(!upper,left),tip.widthScale()*main.edge().profile().width(),port.position()));
        }
        return InterchangeEditor.adapt(source,center,axes,false).roads();
    }
    private static void actual(String label,List<RoadGraph.Segment> roads)throws Exception{
        var byId=new TreeMap<UUID,SpatialRoads.Geometry>();var nodes=new HashMap<UUID,List<SpatialRoads.Geometry>>();var alignments=new HashMap<UUID,List<SpatialRoads.Geometry>>();
        for(var road:roads){
            var path=road.ribbon();var decks=LaneTransfers.originalDecks(road,path);
            var geometry=new SpatialRoads.Geometry(road,road,path,decks,Set.of(),Set.of(),List.of(),List.of(),Map.of());byId.put(road.edge().id(),geometry);
            nodes.computeIfAbsent(road.start().id(),id->new ArrayList<>()).add(geometry);nodes.computeIfAbsent(road.end().id(),id->new ArrayList<>()).add(geometry);
            alignments.computeIfAbsent(road.edge().alignment(),id->new ArrayList<>()).add(geometry);
        }
        SpatialRoads.Neighbors near=node->nodes.getOrDefault(node,List.of());int masked=0;
        for(var branch:byId.values()){
            var pavementSources=byId.values().stream().filter(peer->InterchangeLayout.same(branch.segment().edge(),peer.segment().edge())
                    &&InterchangeLayout.suppliesPavement(branch.segment().edge(),peer.segment().edge())).map(SpatialRoads.Geometry::decks).toList();
            InterchangePavementIndexVerification.compareMouth(label+"/"+branch.segment().edge().interchange().name(),branch.decks(),pavementSources);
            var masks=new HashMap<Integer,List<RoadEnvelope.Deck>>();var targets=new DeckClipIndex(branch.decks());var candidates=new ArrayList<RoadEnvelope.Deck>();
            for(var peer:byId.values())if(InterchangeLayout.same(branch.segment().edge(),peer.segment().edge())&&InterchangeLayout.suppliesPavement(peer.segment().edge(),branch.segment().edge()))
                for(var pavement:peer.decks()){
                    candidates.clear();targets.collect(pavement.a(),pavement.b(),pavement.c(),pavement.c(),candidates);
                    for(var face:candidates)if(RoadEnvelope.coplanarOverlap(face,pavement))masks.computeIfAbsent(face.strip(),key->new ArrayList<>()).add(pavement);
                }
            var hosts=new TreeSet<UUID>();
            for(var sibling:alignments.get(branch.segment().edge().alignment()))for(var node:List.of(sibling.segment().start(),sibling.segment().end()))if(node.socket()!=null)
                for(var host:near.at(node.socket().hostNode())){
                    List<SpatialRoads.Geometry> family=call("contactHosts",new Class<?>[]{SpatialRoads.Geometry.class,SpatialRoads.Neighbors.class},host,near);
                    for(var member:family)hosts.add(member.segment().edge().id());
                }
            for(var id:hosts){
                var host=byId.get(id);
                Map<RoadEnvelope.Deck,RoadEnvelope.Deck> plane=call("slowPlane",new Class<?>[]{SpatialRoads.Geometry.class,SpatialRoads.Geometry.class,RoadRibbon.class,SpatialRoads.Neighbors.class},branch,host,host.ribbon(),near);
                var hostFaces=SlowCrossings.atMotorPlane(host.decks(),plane);
                Set<Integer> shared=call("shared",SHARED,branch,host,branch.decks(),hostFaces,near);
                for(int strip:shared)masks.computeIfAbsent(strip,key->new ArrayList<>()).addAll(hostFaces);
            }
            LaneClipExactVerification.compare(label+"/"+branch.segment().edge().interchange().name(),branch.decks(),masks);
            if(!masks.isEmpty())masked++;
        }
        LaneClipExactVerification.check(masked>0,label+": no real masks exercised");
        System.out.println("LANE_CLIP_REAL scene="+label+" roads="+roads.size()+" maskedRoads="+masked);
    }
    public static void main(String[]args)throws Exception{
        LaneClipExactVerification.boundaries();
        actual("slow-clover-right",clover(false));actual("slow-clover-left",clover(true));
        var style=InterchangeLayout.Style.SPUI;
        for(double angle:new double[]{0,.37})actual("spui-"+angle,InterchangeLayout.place(style,new UUID(0,121212),new Point3(3500,64,-2500),angle,angle!=0,5,false,InterchangeLayout.MainRoadOptions.defaults(style)).roads());
        LaneClipExactVerification.report();
        InterchangePavementIndexVerification.mouthReport();
    }
    private LaneClipCloverVerification(){}
}
