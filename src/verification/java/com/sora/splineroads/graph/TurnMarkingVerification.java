package com.sora.splineroads.graph;

import java.util.*;

/** Channelized turns keep their entry opening and every approach's stop-line lead-in. */
public final class TurnMarkingVerification {
    private static final UUID OWNER=new UUID(3,914);
    private static int checks;
    private static void require(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static RoadGraph.Node node(double x,double z){return new RoadGraph.Node(UUID.randomUUID(),new Point3(x,64+.012*x-.008*z,z));}
    private static boolean ink(List<RoadGraph.Segment> roads,Point3 p){
        for(var road:roads){
            var o=road.start().position();
            for(var f:road.edge().form().faces())if(f.layer()==RoadForm.Layer.PAINT){
                var face=new RoadEnvelope.Deck(o.add(f.a()),o.add(f.b()),o.add(f.c()),0,0);
                if(Math.abs(face.area())>1e-10&&face.containsXZ(p)&&Math.abs(face.yAt(p)-p.y())<.01)return true;
            }
        }
        return false;
    }
    private static List<RoadGraph.Segment> roads(RoadGraph.Node center,CrossSection profile,boolean reverse){
        var result=new ArrayList<RoadGraph.Segment>();
        for(var d:List.of(new int[]{130,13},new int[]{-13,130},new int[]{-130,-13},new int[]{13,-130})){
            var far=node(center.position().x()+d[0],center.position().z()+d[1]);
            var a=reverse?far:center;var b=reverse?center:far;var curve=RoadCurve.line(a.position(),b.position());
            result.add(new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),OWNER,a.id(),b.id(),curve.out(),curve.in(),profile,5)));
        }
        return result;
    }
    private static void layout(boolean left,boolean reverse,boolean split){
        var center=node(17,-23);
        var section=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("o6_green_walk")).findFirst().orElseThrow();
        section=new CrossSection("sidegreen_walk",1,section.bands().stream().map(b->b.kind()==CrossSection.Kind.SHOULDER?
                StandardSections.band(b.id(),CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,1.5):b).toList());
        if(left)section=StandardSections.mirror(section);
        var originals=roads(center,section,reverse);var initial=RoadJunctions.hub(center,originals);
        var mouths=new ArrayList<RoadGraph.Segment>();var all=new ArrayList<RoadGraph.Segment>();
        for(var road:originals){
            double cut=initial.cuts().get(road.edge().id());
            if(split){
                double first=cut+7,second=cut+14;
                var parts=RoadJunctions.splitAtMeters(road,reverse?road.ribbon().length()-second:first,reverse?road.ribbon().length()-first:second);
                mouths.add(parts.get(reverse?parts.size()-1:0));all.addAll(parts);
            }else{mouths.add(road);all.add(road);}
        }
        var hub=RoadJunctions.hub(center,mouths);var choice=SlipTurns.choices(hub,mouths,left).get(0);
        var chains=mouths.stream().map(road->SlipTurns.chain(RoadJunctions.Arm.at(road,center),200,
                id->all.stream().filter(r->r.start().id().equals(id)||r.end().id().equals(id)).toList())).toList();
        int from=-1,to=-1;for(int i=0;i<mouths.size();i++){
            if(mouths.get(i).edge().id().equals(choice.from()))from=i;
            if(mouths.get(i).edge().id().equals(choice.to()))to=i;
        }
        var geometry=new TurnGeometry(hub,chains,from,to,List.of());
        var built=SlipTurns.plan(hub,mouths,choice,left,OWNER,
                id->all.stream().filter(r->r.start().id().equals(id)||r.end().id().equals(id)).toList(),new HashMap<>());
        var savedCenter=built.stream().flatMap(r->java.util.stream.Stream.of(r.start(),r.end())).filter(n->n.id().equals(center.id())).findFirst().orElseThrow();
        var saved=built.stream().map(r->new RoadGraph.Segment(r.start(),r.end(),r.edge().withForm(RoadForm.decode(r.edge().form().encode())))).toList();
        var rebuilt=ClassicTurnPaint.rebuild(savedCenter,saved,SlipTurns.flatTerrain());
        for(var group:List.of(built,rebuilt)){
            String label="left="+left+" reverse="+reverse+" split="+split+" rebuilt="+(group==rebuilt);
            for(int i=0;i<mouths.size();i++){
                var arm=RoadJunctions.Arm.at(originals.get(i),center);
                var profile=arm.segment().edge().profile();
                var flow=arm.starts()?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
                var line=RoadPaint.lines(profile).stream().filter(l->RoadPaint.dividerFlow(profile,l.key())==flow)
                        .min(Comparator.comparingDouble(l->Math.abs(l.x()))).orElseThrow();
                double stop=JunctionMarkings.stopDistance(mouths.get(i),!reverse,hub.cuts().get(mouths.get(i).edge().id()));
                for(double d=stop+.4;d<stop+12.2;d+=.4)
                    require(ink(group,arm.portal(d).at(line.x())),"Missing continuous approach solid at "+d+" arm="+i+" "+label);
                for(double d=stop+14;d<stop+23;d+=.5){
                    double station=arm.starts()?d:arm.ribbon().length()-d;
                    double phase=station%6;if(Math.abs(phase-3)<.02||phase<.02||phase>5.98)continue;
                    require(ink(group,arm.portal(d).at(line.x()))==(phase<3),"Approach solid changed upstream dash phase at "+d+" arm="+i+" "+label);
                }
            }
            var source=chains.get(from).get(0);var profile=source.segment().edge().profile();
            var edge=RoadPaint.lines(profile).stream().filter(l->Math.abs(l.x()-geometry.entry.edge())<.6)
                    .min(Comparator.comparingDouble(l->Math.abs(l.x()-geometry.entry.edge()))).orElseThrow();
            var rows=geometry.ribbon.stations();
            for(int i=5;i<=geometry.bendStart;i++){
                var a=rows.get(i-1);var b=rows.get(i);var middle=geometry.inner(a).mix(geometry.inner(b),.5);
                double offset=(edge.x()-geometry.entry.edge())*(source.starts()?-1:1);
                var host=TurnGeometry.offset(a,middle,offset,0);
                if((i/3)%2!=0){
                    require(!ink(group,host),"Host solid edge covers the bypass dash gap at row "+i+" "+label);
                    require(!ink(group,middle),"Bypass opening filled a dash gap at row "+i+" "+label);
                }else require(ink(group,middle),"Lost the bypass opening dash at row "+i+" "+label);
            }
        }
    }
    private static void editedDivider(){
        var center=node(0,0);var section=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("o6_green_walk")).findFirst().orElseThrow();
        var line=RoadPaint.lines(section).stream().filter(l->RoadPaint.dividerFlow(section,l.key())==CrossSection.Flow.REVERSE).findFirst().orElseThrow();
        var style=new RoadPaint.Style(RoadPaint.Pattern.DASH_WHITE,.12).paint(new RoadPaint.Range(26,34,RoadPaint.Pattern.DASH_WHITE));
        var road=roads(center,section.withMarkings(Map.of(line.key(),style)),false).get(0);
        var parts=RoadJunctions.splitAtMeters(road,25,30);double meter=0;
        for(var part:parts){
            var path=part.ribbon();var source=RoadPaint.strips(part,path,path);
            var paint=RoadPaint.approachStrips(part,path,source,true,22-meter);
            for(double at=26.25;at<34;at+=.5){
                double local=at-meter;if(local<0||local>path.length())continue;
                boolean before=source.stream().anyMatch(s->s.left()<line.x()&&s.right()>line.x()&&s.a().length()<local&&s.b().length()>local);
                boolean after=paint.stream().anyMatch(s->s.left()<line.x()&&s.right()>line.x()&&s.a().length()<local&&s.b().length()>local);
                require(before==after,"Default approach solid overwrote an authored dashed range at "+at);
            }
            meter+=path.length();
        }
    }
    public static int run(){
        checks=0;
        for(boolean left:new boolean[]{false,true})for(boolean reverse:new boolean[]{false,true})for(boolean split:new boolean[]{false,true})layout(left,reverse,split);
        editedDivider();
        return checks;
    }
    public static void main(String[] args){System.out.println("Turn marking verification passed: "+run()+" checks");}
}
