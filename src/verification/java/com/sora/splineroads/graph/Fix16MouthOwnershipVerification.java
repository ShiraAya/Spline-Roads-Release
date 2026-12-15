package com.sora.splineroads.graph;

import java.util.*;
import java.util.function.Function;

/** Negative mouth-ownership cases: another level of the same looping host is
 * still a crossing, and a later re-entry after separation is not the socket. */
public final class Fix16MouthOwnershipVerification {
    private static final UUID OWNER=new UUID(0,1621);
    private static int checks;
    private static long sequence;
    private static UUID id(){return new UUID(1621,++sequence);}
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private static CrossSection profile(){return StandardSections.ALL.stream().map(StandardSections.Preset::section)
            .filter(p->p.id().equals("r1")).findFirst().orElseThrow().withLighting(StreetLights.Config.OFF);}
    private static RoadGraph.Node node(double x,double y,double z){return new RoadGraph.Node(id(),new Point3(x,y,z));}
    private static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,UUID alignment){
        return road(a,b,RoadCurve.line(a.position(),b.position()),alignment);
    }
    private static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,RoadCurve curve,UUID alignment){
        var edge=new RoadGraph.Edge(id(),OWNER,a.id(),b.id(),curve.out(),curve.in(),profile(),5,RoadGraph.Structure.AUTO).withAlignment(alignment);
        return new RoadGraph.Segment(a,b,edge);
    }
    private static RoadGraph.Node socket(RoadGraph.Segment host){
        var lane=LaneTapers.lanes(host.edge().profile()).get(0);
        var at=host.ribbon().station(0).at(lane.center()).add(new Point3(0,lane.height(),0));
        return new RoadGraph.Node(id(),at,Map.of(),new RoadGraph.LaneSocket(host.start().id(),lane.id(),host.edge().startPort(),host.edge().startPort(),0));
    }
    private static Function<UUID,List<RoadGraph.Segment>> topology(List<RoadGraph.Segment> roads){
        return node->roads.stream().filter(r->r.start().id().equals(node)||r.end().id().equals(node)).toList();
    }
    private static List<RoadEnvelope.Deck> decks(RoadGraph.Segment road){return RoadEnvelope.decks(road.ribbon(),road.edge().profile(),5);}
    private static void stackedOwner(double upperRise,boolean tightTurn){
        var alignment=id();
        var a=node(0,64,0);var b=node(100,64,0);var c=node(200,64,0);
        var d=node(200,64+upperRise,100);var e=node(100,64+upperRise,9.5);var f=node(0,64+upperRise,9.5);
        var lower=road(a,b,alignment);var upper=road(e,f,alignment);
        var family=List.of(lower,road(b,c,alignment),road(c,d,alignment),road(d,e,alignment),upper);
        var start=socket(lower);var end=tightTurn?node(30,64,30):node(60,64,9.5);
        var out=tightTurn?new Point3(10,64,0):new Point3(20,64,0);var in=tightTurn?new Point3(30,64,20):new Point3(40,64,9.5);
        var branch=road(start,end,new RoadCurve(start.position(),out,in,end.position()),id());
        var all=new ArrayList<>(family);all.add(branch);var near=topology(all);
        var raw=branch.ribbon();var rawDecks=RoadEnvelope.decks(raw,profile(),5);var upperDecks=decks(upper);
        check(rawDecks.stream().anyMatch(face->upperDecks.stream().anyMatch(other->RoadEnvelope.hasArea(RoadEnvelope.overlap(face,other)))),
                "stacked fixture really crosses the upper return of its own host alignment");
        check(rawDecks.stream().noneMatch(face->upperDecks.stream().anyMatch(other->RoadEnvelope.check(face,other)!=null)),
                "the upper return already has genuine vertical clearance above this lower branch");
        var fitted=RampMouthSurface.apply(raw,branch,near,RoadGraph.Segment::ribbon);
        double maximum=fitted.stations().stream().mapToDouble(row->Math.abs(row.center().y()-64)).max().orElseThrow();
        var corrected=RampMouthSurface.conform(rawDecks,raw,branch,near,RoadGraph.Segment::ribbon,Fix16MouthOwnershipVerification::decks);
        double delta=corrected.stream().flatMap(face->List.of(face.a(),face.b(),face.c()).stream()).mapToDouble(p->Math.abs(p.y()-64)).max().orElseThrow();
        System.out.printf(Locale.ROOT,"stacked owner rise=%.1f tightTurn=%s height changes: sampled=%.12f, exact=%.12f%n",upperRise,tightTurn,maximum,delta);
        check(maximum<1e-8,"same-alignment upper return must not pull a lower socket mouth upward: max height change="+maximum);
        check(delta<1e-8,"exact face overlay must not project lower mouth fragments onto an upper host-family member: max height change="+delta);
        // The preview planner selects its mouth before the installed-surface
        // overlay runs. Exercise that independent path against the same upper
        // return so it cannot manufacture an earlier hump either.
        var lane=LaneTapers.lanes(lower.edge().profile()).get(0);
        var from=new LaneJunctions.Target(lower,lane,0,0,0);
        RampRouting.ClearanceSurvey survey=(p,r,y)->{
            var obstacles=new ArrayList<RampRouting.Obstacle>();
            for(var host:family)for(var face:decks(host)){
                var range=face.heights(p.x()-r,p.z()-r,p.x()+r,p.z()+r);if(range==null)continue;
                obstacles.add(new RampRouting.Obstacle(range[0]-face.thickness()-5-.25,
                        range[1]+face.clearance()+RoadEnvelope.THICKNESS+.25,host.edge().alignment(),"stacked host",face));
            }
            return new RampRouting.Clearance(-64,320,Double.NEGATIVE_INFINITY,true,obstacles);
        };
        for(boolean authored:new boolean[]{false,true}){
            var via=authored?List.of(tightTurn?new Point3(12,64,8):new Point3(24,64,4.75)):List.<Point3>of();
            var planned=RampRouting.fitClearance(branch,from,null,via,RampOptions.DEFAULT,survey,family).segments();
            for(var piece:planned)for(var p:piece.curve().samples(.025))
                check(Math.abs(p.y()-64)<1e-8,"preview mouth must stay on its selected lower level before installed overlay");
        }
        System.out.println("PASS mouth ownership: stacked same-alignment host");
    }
    private static void reentry(){
        var host=road(node(0,64,0),node(100,64,0),id());var start=socket(host);var end=node(80,66,-15);
        var branch=road(start,end,new RoadCurve(start.position(),new Point3(20,64,0),new Point3(60,66,35),end.position()),id());
        var near=topology(List.of(host,branch));var path=branch.ribbon();var faces=RoadEnvelope.decks(path,profile(),5);
        var owner=decks(host);boolean left=false,returned=false;int firstReturn=Integer.MAX_VALUE;
        var touching=new HashSet<Integer>();for(var face:faces)for(var other:owner)if(RoadEnvelope.hasArea(RoadEnvelope.overlap(face,other)))touching.add(face.strip());
        for(int strip=1;strip<path.stations().size();strip++){
            if(!touching.contains(strip))left=true;
            if(left&&touching.contains(strip)){returned=true;firstReturn=Math.min(firstReturn,strip);}
        }
        check(returned,"negative fixture leaves the host and really returns later");
        var exact=RampMouthSurface.conform(faces,path,branch,near,RoadGraph.Segment::ribbon,Fix16MouthOwnershipVerification::decks);
        var byStrip=new HashMap<Integer,List<RoadEnvelope.Deck>>();for(var face:faces)byStrip.computeIfAbsent(face.strip(),k->new ArrayList<>()).add(face);
        boolean conflict=false;
        for(var face:exact)if(face.strip()>=firstReturn){
            for(var p:List.of(face.a(),face.b(),face.c())){
                var original=byStrip.get(face.strip()).stream().filter(t->t.containsXZ(p)).findFirst().orElseThrow();
                check(Math.abs(p.y()-original.yAt(p))<1e-7,"a later crossing retains the authored branch plane");
            }
            for(var other:owner)if(RoadEnvelope.check(face,other)!=null)conflict=true;
        }
        check(conflict,"later re-entry still requires clearance; it is not a shared-mouth exemption");
        System.out.println("PASS mouth ownership: genuine later re-entry");
    }
    private static void lowCeilingAtSocket(){
        var alignment=id();
        var a=node(0,64,0);var b=node(100,64,0);var c=node(200,64,0);
        var d=node(200,67,100);var e=node(100,67,0);var f=node(0,67,0);
        var lower=road(a,b,alignment);var upper=road(e,f,alignment);
        var family=List.of(lower,road(b,c,alignment),road(c,d,alignment),road(d,e,alignment),upper);
        var start=socket(lower);var draft=road(start,node(60,64,30),id());
        var lane=LaneTapers.lanes(lower.edge().profile()).get(0);
        var from=new LaneJunctions.Target(lower,lane,0,0,0);
        var upperDecks=decks(upper);
        check(decks(draft).stream().anyMatch(face->upperDecks.stream().anyMatch(cap->RoadEnvelope.check(face,cap)!=null)),
                "low-ceiling fixture has a real clearance conflict at the fixed lower socket");
        RampRouting.ClearanceSurvey survey=(p,r,y)->{
            var obstacles=new ArrayList<RampRouting.Obstacle>();
            for(var host:family)for(var face:decks(host)){
                var range=face.heights(p.x()-r,p.z()-r,p.x()+r,p.z()+r);if(range==null)continue;
                obstacles.add(new RampRouting.Obstacle(range[0]-face.thickness()-5-.25,
                        range[1]+face.clearance()+RoadEnvelope.THICKNESS+.25,host.edge().alignment(),"low upper return",face));
            }
            return new RampRouting.Clearance(-64,320,Double.NEGATIVE_INFINITY,true,obstacles);
        };
        var controls=List.of(new Point3(20,64,10));
        for(var mode:List.of("automatic","authored","edited")){
            boolean rejected=false;
            try{
                if(mode.equals("edited")){
                    var curves=RampRouting.plan(draft,from,null,controls,RampOptions.Connection.DIRECTIONAL);
                    RampRouting.fitEditedClearance(draft,from,null,controls,curves,RampOptions.DEFAULT,survey,family);
                }else RampRouting.fitClearance(draft,from,null,mode.equals("authored")?controls:List.of(),RampOptions.DEFAULT,survey,family);
            }catch(RoadEnvelope.Conflict expected){rejected=true;}
            check(rejected,"same-alignment upper return with only 3m clearance must not be exempted by the first mouth: "+mode);
        }
        System.out.println("PASS mouth ownership: low same-alignment ceiling rejected for automatic/authored/edited routes");
    }
    public static int run(){checks=0;stackedOwner(16,false);stackedOwner(6,true);reentry();lowCeilingAtSocket();return checks;}
    public static void main(String[] args){
        if(Arrays.asList(args).contains("reentry")){checks=0;reentry();}
        else if(Arrays.asList(args).contains("low-ceiling")){checks=0;lowCeilingAtSocket();}
        else run();
        System.out.println("Fix16 mouth ownership: "+checks+" checks");
    }
    private Fix16MouthOwnershipVerification(){}
}
