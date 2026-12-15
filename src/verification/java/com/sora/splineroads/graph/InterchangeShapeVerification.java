package com.sora.splineroads.graph;

import java.util.*;

final class InterchangeShapeVerification {
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    private static Map<String,List<InterchangeLayout.Knot>> alignments(InterchangeLayout.Style style,int mask){
        var plan=InterchangeLayout.place(style,new UUID(0,1),new Point3(0,0,0),0,false,mask);
        var lines=new LinkedHashMap<String,List<InterchangeLayout.Knot>>();
        for(var road:plan.roads()){
            var p=road.edge().interchange();
            var points=lines.computeIfAbsent(p.name(),k->new ArrayList<>());
            points.addAll(p.knots().subList(points.isEmpty()?0:1,p.knots().size()));
        }
        return lines;
    }
    static int run(){
        int checks=checkSurveyedCuts();
        for(var style:InterchangeLayout.Style.values()){
            for(int mask:style.selectableLoops()?List.of(3,5,6,9,10,12):List.of(15)){
                checkMirroredTraffic(style,mask);checks++;
            }
        }
        for(var style:List.of(InterchangeLayout.Style.CLOVERLEAF,InterchangeLayout.Style.HYBRID,InterchangeLayout.Style.CLOVER_INDIRECT)){
            for(int mask:style.selectableLoops()?List.of(3,5,6,9,10,12):List.of(15))for(boolean mirror:List.of(false,true)){
                var center=new Point3(81,34,-107);
                var plan=InterchangeLayout.place(style,new UUID(0,1),center,.27,mirror,mask);
                var roads=plan.roads();
                var loops=roads.stream().filter(r->r.edge().interchange().name().endsWith(" 环绕")).toList();
                var paired=new HashSet<UUID>();
                for(var road:roads){
                    int side=InterchangeLayout.weavingSide(road.edge().profile());if(side==0)continue;
                    var peers=roads.stream().filter(s->s.edge().alignment().equals(road.edge().alignment())).toList();
                    var a=peers.get(0).start();var b=peers.get(peers.size()-1).end();
                    boolean incoming=loops.stream().anyMatch(s->s.end().id().equals(a.id()));
                    boolean outgoing=loops.stream().anyMatch(s->s.start().id().equals(b.id()));
                    check(incoming||outgoing,"collector must serve at least one actual loop");
                    if(incoming&&outgoing)paired.add(road.edge().alignment());
                    var path=road.ribbon();var mid=path.station(path.length()/2);double width=road.edge().profile().width();
                    var out=mid.at(-side*width/2);var in=mid.at(side*width/2);
                    check(Math.hypot(out.x()-center.x(),out.z()-center.z())>Math.hypot(in.x()-center.x(),in.z()-center.z()),"marked outside edge as weaving line");
                    // A one-ended collector can leave a millimetre-long work fragment.
                    // Its dash phase belongs to the whole authored alignment, not that fragment.
                    double ink=0,total=0;
                    for(var peer:peers){var sub=peer.ribbon();total+=sub.length();
                        ink+=RoadPaint.strips(peer,sub,sub).stream().filter(s->side*(s.left()+s.right())>0)
                            .mapToDouble(s->s.b().length()-s.a().length()).sum();
                    }
                    check(ink>total*.35&&ink<total*.65,"weaving seam is missing or continuous");
                }
                int expected=Integer.bitCount(mask&((mask>>1)|((mask&1)<<3)));
                check(paired.size()==expected,"wrong number of paired collectors "+style+" "+mask);
                check(roads.stream().filter(r->r.edge().interchange().name().startsWith("连续集散道 "))
                    .allMatch(r->InterchangeLayout.weavingSide(r.edge().profile())!=0),"single-ended collector lost native paint ownership");checks++;
            }
        }
        var full=alignments(InterchangeLayout.Style.CLOVERLEAF,0);
        for(var e:full.entrySet())if(e.getKey().endsWith("环绕")){
            var xs=e.getValue().stream().mapToDouble(k->k.point().x()).summaryStatistics();
            check(xs.getMax()-xs.getMin()>123,"full clover loop too narrow");checks++;
        }
        for(var style:List.of(InterchangeLayout.Style.HYBRID,InterchangeLayout.Style.CLOVER_INDIRECT))
            for(int mask:List.of(5,10,3,6,12,9)){
                var lines=alignments(style,mask);
                for(int i=0;i<4;i++){
                    String prefix=List.of("A→C","C→B","B→D","D→A").get(i);
                    boolean departure=(mask&(1<<i))!=0,arrival=(mask&(1<<((i+1)%4)))!=0;
                    check(lines.containsKey(prefix+" 环绕")==departure,"wrong selected loop "+mask+" "+prefix);
                    var collector=lines.get("连续集散道 "+i);
                    check((collector!=null)==(departure||arrival),"unattached collector "+mask);
                    if(collector!=null){
                        check((collector.get(0).width()>4)==arrival&&(collector.get(collector.size()-1).width()>4)==departure,"collector lacks a taper on the unused end");
                    }
                }
                if(style==InterchangeLayout.Style.CLOVER_INDIRECT)checkCrossings(lines);
                checks++;
            }
        var spui=alignments(InterchangeLayout.Style.SPUI,0);
        for(var e:spui.entrySet())if(e.getKey().startsWith("单点接入")){
            var original=spui.get(e.getKey().substring("单点接入 · ".length()));
            var approach=e.getValue();var a=approach.get(0).point();boolean inward=a.distance(original.get(original.size()-1).point())<.001;
            var p=inward?original.get(original.size()-2).point():original.get(1).point();
            var mouth=inward?a:approach.get(approach.size()-1).point();
            var b=inward?approach.get(1).point():approach.get(approach.size()-2).point();
            var u=mouth.sub(p);var v=b.sub(mouth);
            check((u.x()*v.x()+u.z()*v.z())/Math.hypot(u.x(),u.z())/Math.hypot(v.x(),v.z())>.997,"SPUI approach has a visible kink");
            checks++;
        }
        return checks;
    }
    private static Map<Integer,List<RoadGraph.Segment>> movements(InterchangeLayout.Plan plan){
        var routes=new LinkedHashMap<Integer,List<RoadGraph.Segment>>();
        for(var road:plan.roads())routes.computeIfAbsent(road.edge().interchange().order(),k->new ArrayList<>()).add(road);
        return routes;
    }
    private static InterchangeLayout.Knot at(List<RoadGraph.Segment> route,double meter){
        for(var road:route){
            var path=road.ribbon();
            if(meter<=path.length()+1e-6){
                var s=path.station(Math.min(path.length(),meter));
                return new InterchangeLayout.Knot(s.center(),s.widthScale()*road.edge().profile().width());
            }
            meter-=path.length();
        }
        throw new AssertionError("road ended before its reflected partner");
    }
    private static void checkMirroredTraffic(InterchangeLayout.Style style,int mask){
        var owner=new UUID(0,3);var center=new Point3(0,52,0);
        var plain=InterchangeLayout.place(style,owner,center,0,false,mask);
        var normal=movements(plain);
        var mirrored=InterchangeLayout.place(style,owner,center,0,true,mask);
        checkHostTraffic(plain);checkHostTraffic(mirrored);
        for(boolean mirror:List.of(false,true)){
            var left=InterchangeLayout.place(style,owner,center,0,mirror,mask,true);
            checkHostTraffic(left);
            if(style==InterchangeLayout.Style.DOUBLE_TRUMPET){
                for(var plan:List.of(left,mirror?mirrored:plain)){
                    var stations=InterchangeLayout.trumpetToll(plan,true).roads().stream().filter(s->s.edge().toll()!=null).toList();
                    var flow=plan==left?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE;
                    check(!stations.isEmpty()&&stations.stream().allMatch(s->LaneTapers.lanes(s.edge().profile()).get(0).flow()==flow
                        &&s.edge().toll().config().left()==(plan==left)),"double trumpet toll reverses a carriageway");
                }
            }
            for(var road:left.roads())if(InterchangeLayout.weavingSide(road.edge().profile())!=0)
                check(InterchangeLayout.weavingSide(road.edge().profile())==1,"left-traffic weave has its dashed line on the wrong side");
        }
        var reflected=movements(mirrored);int quadrants=0;
        for(var entry:normal.entrySet()){
            var route=entry.getValue();var peer=reflected.get(entry.getKey());
            boolean ramp=route.get(0).edge().profile().roadClass().connector();
            double length=route.stream().mapToDouble(s->s.ribbon().length()).sum();
            for(double f:List.of(0.,.17,.5,.83,1.)){
                var a=at(route,length*f);var b=at(peer,length*(ramp?1-f:f));
                check(new Point3(a.point().x(),a.point().y(),-a.point().z()).distance(b.point())<1e-5
                    &&Math.abs(a.width()-b.width())<1e-5,style+" mirrored movement or road width mismatch at "+f);
            }
            if((style==InterchangeLayout.Style.CLOVERLEAF||style.selectableLoops())&&peer.get(0).edge().interchange().name().endsWith(" 环绕")){
                var p=at(peer,length*.5).point();
                int index=p.x()>0?(p.z()>0?0:3):(p.z()>0?1:2);
                quadrants|=1<<index;
            }
        }
        if(style==InterchangeLayout.Style.CLOVERLEAF||style.selectableLoops()){
            int expected=0;for(int i=0;i<4;i++)if((mask&(1<<i))!=0)expected|=1<<(3-i);
            check(quadrants==expected,style+" mirrored loop occupies the wrong quadrant "+mask);
        }
        if(style==InterchangeLayout.Style.DIAMOND||style==InterchangeLayout.Style.SPUI){
            var approaches=new HashMap<RoadGraph.Node,List<RoadGraph.Segment>>();
            for(var road:mirrored.roads())if(!road.edge().profile().roadClass().connector())
                for(var n:List.of(road.start(),road.end()))approaches.computeIfAbsent(n,k->new ArrayList<>()).add(road);
            int hubs=0;
            for(var e:approaches.entrySet())if(e.getValue().size()>=4){
                var hub=RoadJunctions.hub(e.getKey(),e.getValue());hubs++;
                check(hub!=null&&!hub.deck().isEmpty(),style+" missing mirrored junction");
                for(var leg:e.getValue())if(leg.edge().profile().roadClass().connector()){
                    boolean departs=leg.start().equals(e.getKey());
                    var port=departs?leg.edge().startPort():leg.edge().endPort();
                    boolean from=hub.turns().stream().anyMatch(t->t.key().from().equals(port));
                    boolean to=hub.turns().stream().anyMatch(t->t.key().to().equals(port));
                    check(from!=departs&&to==departs,style+" inconsistent ramp lane in mirrored junction");
                }
            }
            check(hubs==(style==InterchangeLayout.Style.SPUI?1:2),style+" wrong number of mirrored junctions");
        }
    }
    private record HostStrip(RoadRibbon.Station a,RoadRibbon.Station b,CrossSection section){}
    private static void checkHostTraffic(InterchangeLayout.Plan plan){
        var host=new ArrayList<HostStrip>();
        for(var road:plan.roads())if(!road.edge().profile().roadClass().connector()&&!road.edge().interchange().junctionFill()){
            var ss=road.ribbon().stations();
            for(int i=1;i<ss.size();i++)host.add(new HostStrip(ss.get(i-1),ss.get(i),road.edge().profile()));
        }
        int mouths=0;
        for(var route:movements(plan).values())if(route.get(0).edge().profile().roadClass().connector()){
            var start=route.get(0).ribbon();var finish=route.get(route.size()-1).ribbon();
            for(var tip:List.of(start.station(0),finish.station(finish.length()))){
                // Seek a tangent mainline lane on the same structural deck at horizontal
                // ramp ends. Crossing a road above or below does not define a lane mouth.
                for(var strip:host){
                    var a=strip.a();var span=strip.b().center().sub(a.center());var delta=tip.center().sub(a.center());
                    double t=(span.x()*delta.x()+span.z()*delta.z())/(span.x()*span.x()+span.z()*span.z());
                    if(t<0||t>1)continue;
                    var on=a.center().mix(strip.b().center(),t);if(Math.abs(tip.center().y()-on.y())>.18)continue;
                    double width=strip.section().width()*(a.widthScale()+(strip.b().widthScale()-a.widthScale())*t);
                    double lateral=(tip.center().x()-on.x())*a.rightX()+(tip.center().z()-on.z())*a.rightZ();
                    double tangent=tip.rightX()*a.rightX()+tip.rightZ()*a.rightZ();
                    if(Math.abs(lateral)<.18*width||Math.abs(lateral)>.5*width+3||Math.abs(tangent)<.93)continue;
                    var lanes=strip.section().bands().stream().filter(b->b.kind()==CrossSection.Kind.MOTOR).toList();
                    var lane=lanes.get(lateral<0?0:lanes.size()-1);
                    check((tangent>0)==(lane.direction()==CrossSection.Flow.FORWARD),"ramp opposes its adjacent through lane: "+route.get(0).edge().interchange().name());
                    mouths++;break;
                }
            }
        }
        check(mouths>0,"no signed mainline mouths exercised");
    }
    private static void checkCrossings(Map<String,List<InterchangeLayout.Knot>> routes){
        var indirect=routes.entrySet().stream().filter(e->e.getKey().endsWith("非定向左转")).toList();
        check(indirect.size()==2,"two indirect left turns required");
        for(var one:indirect)for(var other:routes.entrySet()){
            if(one.getKey().equals(other.getKey()))continue;
            var a=one.getValue();var b=other.getValue();
            for(int i=1;i<a.size();i++)for(int j=1;j<b.size();j++){
                var p=a.get(i-1).point();var q=b.get(j-1).point();
                var u=a.get(i).point().sub(p);var v=b.get(j).point().sub(q);var delta=q.sub(p);
                double det=u.x()*v.z()-u.z()*v.x();if(Math.abs(det)<1e-8)continue;
                double t=(delta.x()*v.z()-delta.z()*v.x())/det,s=(delta.x()*u.z()-delta.z()*u.x())/det;
                if(t<=1e-5||t>=1-1e-5||s<=1e-5||s>=1-1e-5)continue;
                double separation=Math.abs(p.y()+u.y()*t-q.y()-v.y()*s);
                check(separation>=5.3,"indirect ramps cross without vertical clearance: "+one.getKey()+" / "+other.getKey()+" "+separation);
            }
        }
    }
    private static int checkSurveyedCuts(){
        for(var style:InterchangeLayout.Style.values()){
            var plan=InterchangeLayout.place(style,new UUID(0,1),new Point3(-74,63,6),.37,true);
            for(var road:plan.roads()){
                var path=road.ribbon();
                if(path.length()<12)continue;
                double meter=path.length()*.34;
                var parts=RoadJunctions.splitAtMeters(road,meter);
                var seam=parts.get(0).end();
                check(seam.equals(parts.get(1).start())&&seam.position().distance(path.station(meter).center())<1e-5,
                    style+" split node does not sit on the template at the requested meter");
                for(boolean balance:List.of(true,false)){
                    double from=0;
                    for(var part:RoadJunctions.workSections(road,12,balance)){
                        var sub=part.ribbon();
                        check(sub.length()<=12.00001&&part.start().position().distance(path.station(from).center())<1e-5,
                            style+" construction section left its surveyed road");
                        from+=sub.length();
                    }
                    check(Math.abs(from-path.length())<1e-5,style+" construction cuts changed the surveyed length");
                }
            }
        }
        return InterchangeLayout.Style.values().length;
    }
    private InterchangeShapeVerification(){}
}
