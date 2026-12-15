package com.sora.splineroads.graph;

import java.util.*;

final class MedianTransitionVerification {
    private static CrossSection preset(String id){
        return StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals(id)).findFirst().orElseThrow();
    }
    private static CrossSection paved(){
        var bands=new ArrayList<>(preset("o2_green").bands());
        for(int i=0;i<bands.size();i++)if(bands.get(i).kind()==CrossSection.Kind.PLANTING)
            bands.set(i,new CrossSection.Band("custom_divider",CrossSection.Kind.MEDIAN,CrossSection.Flow.NONE,1.6,.16,"minecraft:smooth_stone"));
        return new CrossSection("paved_divider",1,bands);
    }
    private static RoadGraph.Node node(double x,double y,double z){return new RoadGraph.Node(UUID.randomUUID(),new Point3(x,y,z));}
    private static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,CrossSection p,RoadGraph.Structure structure){
        var c=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,1),a.id(),b.id(),c.out(),c.in(),p,5,structure));
    }
    private static double width(CrossSection p){return p.bands().stream().filter(b->b.kind()==CrossSection.Kind.PLANTING||
        b.kind()==CrossSection.Kind.BARRIER||b.kind()==CrossSection.Kind.MEDIAN).mapToDouble(CrossSection.Band::width).findFirst().orElse(0);}
    private static double width(RoadRibbon path,double station,double w){
        var row=path.station(station);return row.at(w/2).distance(row.at(-w/2));
    }
    private static void check(boolean condition,String why){if(!condition)throw new AssertionError(why);}
    private static void splitHost(RoadGraph.Segment host,RoadGraph.Segment target,RoadGraph.Segment drawn){
        var split=RoadJunctions.splitAtMeters(host,150);
        var result=DrawnAccess.plan(split,split.get(0),130,target,target.start().id(),List.of(drawn),host.edge().owner());
        var through=LaneTapers.lanes(host.edge().profile()).stream().max(java.util.Comparator.comparingDouble(l->l.center())).orElseThrow();
        for(double x:new double[]{149.92,149.99,150.01,150.08}){
            var piece=result.stream().filter(r->r.edge().alignment().equals(host.edge().alignment()))
                    .filter(r->r.start().position().x()<=x&&r.end().position().x()>=x).findFirst().orElseThrow();
            var path=piece.ribbon();var row=path.station(Gantries.project(path,new Point3(x,40,0)));
            var lane=LaneTapers.lanes(piece.edge().profile()).stream().filter(l->l.id().equals(through.id())).findFirst().orElseThrow();
            var p=row.at(lane.center()).add(new Point3(0,3,0));
            var fixtures=Streetscape.parts(piece,path,List.of());
            check(fixtures.stream().flatMap(q->q.collision().stream()).noneMatch(d->d.ray(p,new Point3(0,-1,0))<2.8),
                    "a construction split added a transverse curb across the retained through lane");
        }
    }
    static int run(){
        var formats=List.of(preset("o2_green"),preset("o2_rail"),paved(),preset("o2_yellow"));
        var line=RoadRibbon.fromPoints(List.of(new Point3(0,0,0),new Point3(40,0,0)));int count=0;
        for(var from:formats)for(var to:formats)if(from!=to){
            var a=MedianTransitions.join(line,from,false,to,false);var b=MedianTransitions.join(line,to,true,from,false);
            check(MedianTransitions.join(line,from,false,to,false,line.station(0)).equals(a),"actual-end matching suppressed a real divider-width or material-kind transition");
            check(MedianTransitions.join(line,to,true,from,false,line.station(line.length())).equals(b),"actual-end matching changed the reciprocal real divider transition");
            count+=2;
            double own=width(from),next=width(to);
            check(Math.abs(width(a,40,own)-width(b,0,next))<.0001,"different median profiles disagree at the cut");
            check(Math.abs(width(a,16,own)-own)<.0001&&Math.abs(width(b,24,next)-next)<.0001,"taper extends into ordinary road");
            if(Math.abs(own-width(a,40,own))>.01)
                check(width(a,38,own)>width(a,40,own)&&width(a,38,own)<own,"divider does not taper progressively");
            count++;
        }
        for(var to:formats){
            var host=road(node(0,40,0),node(305,40,0),preset("o6_green"),RoadGraph.Structure.GROUND);
            var target=road(node(220,50,0),node(275,50,0),to,RoadGraph.Structure.ELEVATED);
            var drawn=DrawnAccessVerification.connector(host,130,target,false,false,true);
            var built=DrawnAccess.plan(List.of(host),host,130,target,target.start().id(),List.of(drawn),host.edge().owner());
            var link=DrawnAccessVerification.link(built);var path=link.ribbon();var form=link.edge().form();
            check(form.equals(RoadForm.decode(form.encode())),"native access section lost in save");
            check(DrawnAccess.sameSpecification(link.edge().profile(),to,false),"access link silently changed the target median specification");
            var fixtures=Streetscape.parts(link,path,List.of());
            var solids=new ArrayList<>(fixtures.stream().flatMap(p->p.collision().stream()).toList());
            solids.addAll(DrawnAccessVerification.decks(link));
            var end=path.station(path.length()-.5);var probe=end.center().add(new Point3(0,3,0));
            boolean raised=solids.stream().anyMatch(s->s.ray(probe,new Point3(0,-1,0))<2.98);
            check((width(to)>.1)==raised,"wrong central furniture at elevated target "+to.id());
            var mouth=path.station(3);
            for(var lane:LaneTapers.lanes(to))for(double walk:new double[]{-.35,0,.35}){
                var pos=mouth.at(lane.center()+lane.width()*walk).add(new Point3(0,3,0));
                check(solids.stream().noneMatch(s->s.ray(pos,new Point3(0,-1,0))<2.98),"median occupies a travel lane at the drawn access mouth");
            }
            if(to.id().equals("o2_green")){
                check(fixtures.stream().anyMatch(p->p.surface()==RoadFixtures.Surface.LEAVES),"native drawn green median is empty");
                splitHost(host,target,drawn);
            }
            if(to.id().equals("o2_yellow"))
                check(RoadPaint.strips(link,path,path).stream().anyMatch(s->(s.color()>>8&255)>(s.color()&255)+30),
                        "native drawn section lost yellow center markings");
            count++;
        }
        return count;
    }
    private MedianTransitionVerification(){}
}
