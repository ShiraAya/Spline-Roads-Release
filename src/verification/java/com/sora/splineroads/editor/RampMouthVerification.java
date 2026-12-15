package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Real socket mouths span host work cuts, while physical crossfall and slow-path ownership agree. */
public final class RampMouthVerification {
    private static int checks;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection p){
        var x=new RoadGraph.Node(UUID.randomUUID(),a);var y=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(x,y,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,14140),x.id(),y.id(),c.out(),c.in(),p,5,RoadGraph.Structure.GROUND));
    }
    private static CrossSection profile(int mask){
        var bands=new ArrayList<CrossSection.Band>();
        if((mask&4)!=0)bands.add(new CrossSection.Band("walk_l",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2,.15,"minecraft:stone"));
        if((mask&2)!=0)bands.add(StandardSections.band("cycle_l",CrossSection.Kind.CYCLE,CrossSection.Flow.REVERSE,2));
        if((mask&1)!=0)bands.add(StandardSections.band("emergency_l",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,2.5));
        bands.add(StandardSections.band("r2",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4));bands.add(StandardSections.band("r1",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4));
        bands.add(StandardSections.band("median",CrossSection.Kind.MEDIAN,CrossSection.Flow.NONE,1));
        bands.add(StandardSections.band("f1",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4));bands.add(StandardSections.band("f2",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4));
        if((mask&1)!=0)bands.add(StandardSections.band("emergency_r",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,2.5));
        if((mask&2)!=0)bands.add(StandardSections.band("cycle_r",CrossSection.Kind.CYCLE,CrossSection.Flow.FORWARD,2));
        if((mask&4)!=0)bands.add(new CrossSection.Band("walk_r",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2,.15,"minecraft:stone"));
        return new CrossSection("mouth_"+mask,1,bands).withLighting(StreetLights.Config.OFF);
    }
    private static LaneJunctions.Target target(RoadGraph.Segment host,String id,double t){return new LaneJunctions.Target(host,LaneTapers.lanes(host.edge().profile()).stream().filter(l->l.id().equals(id)).findFirst().orElseThrow(),t,0,0);}
    private static Point3 point(LaneJunctions.Target target){var path=target.host().ribbon();return path.station(path.length()*target.parameter()).at(target.lane().center());}
    private static void fixture(int mask,boolean reverse,boolean slope){
        var p=profile(mask);var a0=new Point3(-240,64,0);var a1=new Point3(-24,slope?68:64,0);var b0=new Point3(0,slope?76:64,24);var b1=new Point3(0,slope?80:64,240);
        var left=RoadJunctions.workSections(road(reverse?a1:a0,reverse?a0:a1,p),64,true);var right=RoadJunctions.workSections(road(reverse?b1:b0,reverse?b0:b1,p),64,true);
        var originals=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var r:left)originals.put(r.edge().id(),r);for(var r:right)originals.put(r.edge().id(),r);
        var a=left.get(reverse?1:2);var b=right.get(reverse?2:1);String lane=reverse?"r2":"f2";
        var from=target(a,lane,reverse?.35:.65);var to=target(b,lane,reverse?.65:.35);
        var rp=new CrossSection("r1",1,List.of(StandardSections.band("ramp",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4)),false,Map.of(),CrossSection.RoadClass.RAMP).withLighting(StreetLights.Config.OFF);
        var options=new RampOptions(RampOptions.Exit.KEEP_LANE,RampOptions.Entry.DIRECT,RampOptions.Connection.DIRECTIONAL);
        var route=RampRouting.fitClearance(road(point(from),point(to),rp),from,to,List.of(),options,
                (at,radius,y)->new RampRouting.Clearance(-64,320,Double.NEGATIVE_INFINITY,true,List.of()),originals.values()).segments();
        var start=new LaneJunctions.Choice(a.edge().id(),lane,0,0,a.edge().alignment());var end=new LaneJunctions.Choice(b.edge().id(),lane,0,0,b.edge().alignment());
        var data=new LinkedHashMap<>(originals);var touched=new HashSet<UUID>();
        for(int i=0;i<route.size();i++){
            var edit=RoadJunctions.connect(route.get(i),data.values(),i==0,i==route.size()-1,start,end,false,options);
            for(var old:edit.before()){data.remove(old.edge().id());touched.add(old.edge().id());}for(var next:edit.after()){data.put(next.edge().id(),next);touched.add(next.edge().id());}
        }
        try(var initial=new SpatialRoads();var index=new SpatialRoads();var inside=new SpatialRoads()){
            initial.installAll(originals.values());index.installAll(data.values());
            var proposed=new HashMap<UUID,SpatialRoads.Geometry>();for(var r:data.values())proposed.put(r.edge().id(),SpatialRoads.Geometry.of(r));
            SpatialRoads.Neighbors near=node->data.values().stream().filter(r->r.start().id().equals(node)||r.end().id().equals(node)).map(r->proposed.get(r.edge().id())).toList();
            for(var r:data.values())if(touched.contains(r.edge().id())){
                var g=SpatialRoads.mouthGeometry(proposed.get(r.edge().id()),near);
                initial.validate(g,touched,near,SpatialRoads.REJECT,peer->index.solid(peer.segment().edge().id()));
                inside.validate(g,Set.of(),near,SpatialRoads.REJECT,peer->index.solid(peer.segment().edge().id()));inside.add(g);check(true,"editor transaction validates the real changed geometry");
                if(r.edge().profile().roadClass()!=CrossSection.RoadClass.RAMP)continue;
                for(var node:List.of(r.start(),r.end()))if(node.curveCut())for(var peer:near.at(node.id())){
                    if(peer.segment().edge().id().equals(r.edge().id())||!peer.segment().edge().alignment().equals(r.edge().alignment()))continue;
                    boolean first=r.start().id().equals(node.id()),otherFirst=peer.segment().start().id().equals(node.id());
                    var row=index.ribbon(r.edge().id()).station(first?0:r.ribbon().length());var other=index.ribbon(peer.segment().edge().id()).station(otherFirst?0:peer.ribbon().length());
                    for(double offset:new double[]{-2,0,2})check(row.at(offset).distance(other.at(first==otherFirst?-offset:offset))<1e-6,"mouth crossfall opens a step between ramp work sections");
                }
            }
            if(mask==0&&!reverse&&!slope){
                var middle=route.get(route.size()/2).ribbon();var row=middle.station(middle.length()/2);var delta=new Point3(row.rightX()*12,0,row.rightZ()*12);
                var blocked=road(row.center().sub(delta),row.center().add(delta),p);boolean rejected=false;
                try{index.validate(SpatialRoads.Geometry.of(blocked));}catch(RoadEnvelope.Conflict expected){rejected=true;}
                check(rejected,"an unrelated crossing still requires real vertical clearance");
            }
        }catch(IllegalArgumentException failure){throw new AssertionError("mouth fixture mask="+mask+", reverse="+reverse+", slope="+slope,failure);}
    }
    public static int run(){checks=0;for(int mask=0;mask<8;mask++)for(boolean reverse:new boolean[]{false,true})for(boolean slope:new boolean[]{false,true})fixture(mask,reverse,slope);return checks;}
    public static void main(String[] args){System.out.println("RampMouthVerification passed: "+run()+" checks");}
    private RampMouthVerification(){}
}
