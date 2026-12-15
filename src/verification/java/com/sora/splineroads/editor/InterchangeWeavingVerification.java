package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Reproduce the surveyed ordinary six-lane cloverleaf. Inspect the real band
 * coordinates and clipped pavement, including after construction work cuts. */
public final class InterchangeWeavingVerification {
    private static int checks;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static double horizontal(Point3 p){return Math.hypot(p.x(),p.z());}
    private static double area(RoadEnvelope.Deck face){return Math.abs((face.b().x()-face.a().x())*(face.c().z()-face.a().z())-(face.b().z()-face.a().z())*(face.c().x()-face.a().x()))/2;}
    private static double motorLoss(RoadGraph.Segment road,List<RoadEnvelope.Deck> masks){
        var path=road.ribbon();var rows=path.stations();var index=new DeckClipIndex(masks);var near=new ArrayList<RoadEnvelope.Deck>();double loss=0;
        for(var lane:LaneTapers.lanes(road.edge().profile()))for(int i=1;i<rows.size();i++){
            double left=lane.center()-lane.width()/2,right=lane.center()+lane.width()/2;var lift=new Point3(0,lane.height(),0);
            var a=rows.get(i-1).at(left).add(lift);var b=rows.get(i-1).at(right).add(lift);var c=rows.get(i).at(right).add(lift);var d=rows.get(i).at(left).add(lift);
            for(var face:List.of(new RoadEnvelope.Deck(a,b,c,0,i),new RoadEnvelope.Deck(a,c,d,0,i))){
                near.clear();index.collect(face.a(),face.b(),face.c(),face.c(),near);
                loss+=Math.max(0,area(face)-LaneJunctions.clip(face,near).stream().mapToDouble(InterchangeWeavingVerification::area).sum());
            }
        }
        return loss;
    }
    private static void workSeams(InterchangeLayout.Plan plan){
        int sections=0,inspected=0;
        for(var road:plan.roads()){
            if(InterchangeLayout.weavingSide(road.edge().profile())==0&&road.edge().profile().bands().stream().noneMatch(InterchangeWeaving::auxiliary))continue;
            inspected++;
            var original=road.ribbon();var pieces=RoadJunctions.workSections(road,32,true);double offset=0;
            RoadRibbon.Station previous=null;
            for(var part:pieces){
                var path=part.ribbon();var profile=part.edge().profile();
                for(double meter:new double[]{0,path.length()/2,path.length()}){
                    var row=path.station(meter);var expected=original.station(offset+meter);double x=-profile.width()/2;
                    for(var band:profile.bands()){
                        var a=row.at(x);var b=expected.at(x);
                        // Cubic aux tapers are sampled every metre. Evaluating
                        // a new cut between two old samples differs by at most
                        // W * max|smooth''| / (8 * 48^2) < 2 mm.
                        check(horizontal(a.sub(b))<.002,"construction cut moves "+band.id()+" beyond the taper's sampling bound on "+road.edge().interchange().name()
                                +" at "+(offset+meter)+" by "+horizontal(a.sub(b))+" m; actual="+a+", expected="+b+", widths="+row.widthScale()+"/"+expected.widthScale());
                        x+=band.width();
                    }
                    check(horizontal(row.at(x).sub(expected.at(x)))<.002,"construction cut moves the outer footway beyond the taper's sampling bound");
                }
                if(previous!=null){
                    var row=path.station(0);double x=-profile.width()/2;
                    for(var band:profile.bands()){
                        check(horizontal(previous.at(x).sub(row.at(x)))<1e-6,"adjacent work sections leave a real gap at "+band.id());x+=band.width();
                    }
                    check(horizontal(previous.at(x).sub(row.at(x)))<1e-6,"adjacent work sections split the outside footway");
                }
                previous=path.station(path.length());
                offset+=path.length();sections++;
            }
            check(Math.abs(offset-original.length())<1e-6,"construction cuts changed the measured road length");
        }
        check(sections>inspected,"work-seam regression did not subdivide the surveyed plan");
    }
    private static double distance(Point3 p,Point3 a,Point3 b){
        var d=b.sub(a);double n=d.x()*d.x()+d.z()*d.z();double t=n<1e-10?0:Math.max(0,Math.min(1,((p.x()-a.x())*d.x()+(p.z()-a.z())*d.z())/n));
        return horizontal(p.sub(a.mix(b,t)));
    }
    private static void rails(InterchangeLayout.Plan plan,RampGore.Layout model){
        int checked=0;
        for(var road:plan.roads())if(road.edge().laneConnector()){
            var id=road.edge().id();var furniture=Streetscape.parts(road,road.ribbon(),List.of(),(start,at)->false,(a,b,edgeA,edgeB)->model.rails(id,a,b,edgeA,edgeB));
            var spans=furniture.stream().filter(p->p.surface()==RoadFixtures.Surface.METAL&&horizontal(p.a().sub(p.b()))>.1).toList();
            for(var post:furniture)if(post.surface()==RoadFixtures.Surface.METAL&&post.a().distance(post.b())<1e-7&&post.height()>.5){
                check(spans.stream().anyMatch(s->distance(post.a(),s.a(),s.b())<.2),"fitted loop/collector leaves an isolated guardrail post");checked++;
            }
        }
        check(checked>0,"the fitted guardrail regression did not inspect actual posts");
    }
    private static void repeatedPrepare(InterchangeLayout.Plan plan){
        var repeated=InterchangeSlowRoutes.prepare(plan);check(repeated.roads().size()==plan.roads().size(),"a repeated slow-route preparation creates extra road pieces");
        var byId=new HashMap<UUID,RoadGraph.Segment>();for(var road:repeated.roads())byId.put(road.edge().id(),road);
        for(var road:plan.roads()){
            var again=byId.get(road.edge().id());check(again!=null,"a repeated preparation replaces a stable road ID");
            check(road.edge().profile().equals(again.edge().profile()),"a repeated preparation inserts a second auxiliary band");
            check(road.start().position().distance(again.start().position())<1e-8&&road.end().position().distance(again.end().position())<1e-8,
                    "a repeated preparation moves a real collector/loop endpoint twice");
            var before=road.ribbon();var after=again.ribbon();check(Math.abs(before.length()-after.length())<1e-7,"a repeated preparation changes route length");
            for(double t:new double[]{0,.25,.5,.75,1}){
                var a=before.station(before.length()*t);var b=after.station(after.length()*t);double x=-road.edge().profile().width()/2;
                for(var band:road.edge().profile().bands()){
                    double middle=x+band.width()/2;x+=band.width();
                    check(before.band(a,middle).at(middle).distance(after.band(b,middle).at(middle))<1e-6,
                            "a repeated preparation reapplies auxiliary taper or cycle lowering to "+band.id());
                }
            }
        }
    }
    private static CrossSection profile(boolean left,int lanes,double cycle,double green,double walk){
        var original=StandardSections.divided(lanes,CrossSection.RoadClass.ORDINARY,"green").withLighting(StreetLights.Config.OFF);
        var bands=new ArrayList<CrossSection.Band>();
        bands.add(new CrossSection.Band("walk_l",CrossSection.Kind.WALK,CrossSection.Flow.NONE,walk,.15,"minecraft:smooth_stone"));
        bands.add(new CrossSection.Band("cycle_l",CrossSection.Kind.CYCLE,CrossSection.Flow.REVERSE,cycle,0,"splineroads:road/asphalt"));
        bands.add(new CrossSection.Band("green_l",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,green,0,"minecraft:grass_block"));
        bands.addAll(original.bands());
        bands.add(new CrossSection.Band("green_r",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,green,0,"minecraft:grass_block"));
        bands.add(new CrossSection.Band("cycle_r",CrossSection.Kind.CYCLE,CrossSection.Flow.FORWARD,cycle,0,"splineroads:road/asphalt"));
        bands.add(new CrossSection.Band("walk_r",CrossSection.Kind.WALK,CrossSection.Flow.NONE,walk,.15,"minecraft:smooth_stone"));
        var section=new CrossSection("surveyed_six_slow",1,bands,false,Map.of(),CrossSection.RoadClass.ORDINARY);
        return left?StandardSections.mirror(section):section;
    }
    private static InterchangeLayout.Plan fixture(double degrees,boolean left,boolean different){
        var center=new Point3(137,64,-219);double angle=degrees==90?0:-Math.PI/24;
        var source=InterchangeLayout.place(InterchangeLayout.Style.CLOVERLEAF,new UUID(0,9017),center,angle,false,5,left);
        var ports=new ArrayList<>(source.ports());ports.sort(Comparator.comparingDouble(p->Math.atan2(p.position().z()-center.z(),p.position().x()-center.x())));
        double base=ports.stream().mapToDouble(p->p.position().y()).min().orElseThrow();var axes=new ArrayList<InterchangeEditor.Axis>();
        for(var port:ports){
            var delta=port.position().sub(center);boolean east=Math.abs(delta.x())>Math.abs(delta.z());
            double yaw=east?(delta.x()>0?0:Math.PI):Math.toRadians(delta.z()>0?degrees:degrees+180);
            boolean upper=port.position().y()>base+1;
            var section=profile(left,different&&upper?8:6,different&&upper?3:4,different&&upper?1.5:2,different&&upper?2.5:3);
            var begin=new Point3(center.x(),base+(upper?(different?10:8):0),center.z());var end=begin.add(new Point3(Math.cos(yaw)*600,0,Math.sin(yaw)*600));
            var main=source.roads().stream().filter(r->!r.edge().laneConnector()&&(r.start().equals(port)||r.end().equals(port))).findFirst().orElseThrow();
            var path=main.ribbon();var tip=path.station(main.start().equals(port)?0:path.length());
            axes.add(new InterchangeEditor.Axis(RoadRibbon.fromPoints(List.of(begin,end)),section,tip.widthScale()*main.edge().profile().width(),port.position()));
        }
        return InterchangeEditor.adapt(source,center,axes,false);
    }
    private static void verify(double degrees,boolean left,boolean different){
        var plan=fixture(degrees,left,different);var geometry=RampMouths.layout(plan.roads());
        int collectors=0,joints=0;double motorLoss=0;var model=new RampGore.Layout(geometry);
        for(var road:plan.roads()){
            var profile=road.edge().profile();var path=road.ribbon();
            if(!road.edge().laneConnector()){
                check(LaneTapers.lanes(profile).size()==(different&&road.start().position().y()>65?8:6),"a through lane disappeared from the fitted section");
                for(var row:path.stations()){
                    double x=-profile.width()/2;
                    for(var band:profile.bands()){
                        var a=row.at(x);var b=row.at(x+band.width());x+=band.width();
                        if(!InterchangeWeaving.auxiliary(band))check(Math.abs(horizontal(b.sub(a))-band.width())<1e-6,
                                "survey fitting stretched or narrowed "+band.id()+" ("+band.kind()+")");
                    }
                }
                motorLoss+=motorLoss(road,model.masks(road.edge().id()));
            }
        }
        for(var run:geometry.alignments()){
            var profile=run.profile();var path=run.path();
            if(InterchangeLayout.weavingSide(profile)==0)continue;
            collectors++;var middle=path.station(path.length()/2);
            var host=geometry.alignments().stream().filter(a->!a.laneConnector())
                    .min(Comparator.comparingDouble(a->{var p=RampMouths.project(a.path(),middle.center());return p.distance()+100*Math.abs(p.station().center().y()-middle.center().y());})).orElseThrow();
            for(var row:path.stations()){
                var projection=RampMouths.project(host.path(),row.center());var at=projection.station();var hp=host.profileAt(at.length());int side=projection.lateral()<0?-1:1;
                var axis=new Point3(at.rightX(),0,at.rightZ()).mul(side/Math.hypot(at.rightX(),at.rightZ()));
                var motor=at.at(RampMouths.motorEdge(hp,side));
                double inside=Math.min(RampMouths.dot(row.at(-profile.width()/2).sub(motor),axis),RampMouths.dot(row.at(profile.width()/2).sub(motor),axis));
                check(inside>=-.001,"collector invades the surveyed outer through lane by "+(-inside)+" m");
                double x=-hp.width()/2;
                for(var band:hp.bands()){
                    if(band.kind()==CrossSection.Kind.CYCLE||band.kind()==CrossSection.Kind.WALK){
                        double a=RampMouths.dot(at.at(x).sub(row.center()),axis),b=RampMouths.dot(at.at(x+band.width()).sub(row.center()),axis);
                        if(Math.max(a,b)>0)check(Math.min(a,b)>=row.widthScale()*profile.width()/2-.001,"collector consumes a parallel slow band");
                    }
                    x+=band.width();
                }
            }
            var first=run.pieces().get(0);var last=run.pieces().get(run.pieces().size()-1);
            for(var node:List.of(first.start(),last.end())){
                var peers=plan.roads().stream().filter(r->r.edge().laneConnector()&&InterchangeLayout.weavingSide(r.edge().profile())==0
                        &&(r.start().id().equals(node.id())||r.end().id().equals(node.id()))).toList();
                check(peers.size()==1,"collector lost its actual loop endpoint: "+peers.stream().map(r->r.edge().interchange().name()).toList());
                var peer=peers.get(0);var other=peer.ribbon();var a=path.station(first.start().id().equals(node.id())?0:path.length());var b=other.station(peer.start().id().equals(node.id())?0:other.length());
                check(a.center().distance(b.center())<1e-8,"loop and collector no longer share one real endpoint");
                check(Math.abs(a.rightX()*b.rightX()+a.rightZ()*b.rightZ())>1-1e-9,"loop cap rotates into its collector");
                check(Math.abs(a.widthScale()*profile.width()-b.widthScale()*peer.edge().profile().width())<1e-7,"loop and collector end widths diverge");
                check(node.socket()!=null&&node.socket().slowCrossing(),"a shared collector lost its recorded walking crossing");
                check(plan.roads().stream().anyMatch(r->LaneJunctions.attached(node,r)&&LaneJunctions.sitsOnLane(node,r)),
                        "a collector socket is not supported by its actual auxiliary pavement");joints++;
            }
        }
        check(collectors==4&&joints==8,"fixture missed a cloverleaf collector");
        check(motorLoss<1e-5,"native mouth clipping removes "+motorLoss+" m2 of the six-lane through road");
        // Original configured bands regain their original offsets at all four
        // outside ports; the auxiliary reserve must not spread along the arm.
        for(var port:plan.ports()){
            var road=plan.roads().stream().filter(r->!r.edge().laneConnector()&&(r.start().id().equals(port.id())||r.end().id().equals(port.id()))).findFirst().orElseThrow();
            var path=road.ribbon();var row=path.station(road.start().id().equals(port.id())?0:path.length());var section=road.edge().profile();
            double expected=section.bands().stream().filter(b->!InterchangeWeaving.auxiliary(b)).mapToDouble(CrossSection.Band::width).sum();
            check(Math.abs(horizontal(row.at(section.width()/2).sub(row.at(-section.width()/2)))-expected)<1e-6,"auxiliary widening remains at the existing-road connection");
        }
        workSeams(plan);
        if(degrees==90&&!left&&!different||degrees==75&&left&&different){rails(plan,model);repeatedPrepare(plan);}
        System.out.printf(Locale.ROOT,"Surveyed cloverleaf %.0f degrees, left=%s, different=%s: %d roads, motor loss %.8f m2%n",degrees,left,different,plan.roads().size(),motorLoss);
    }
    public static void main(String[] args){
        for(double degrees:new double[]{90,75})for(boolean left:List.of(false,true))for(boolean different:List.of(false,true))verify(degrees,left,different);
        System.out.println("Interchange weaving verification passed: "+checks+" checks");
    }
    private InterchangeWeavingVerification(){}
}
