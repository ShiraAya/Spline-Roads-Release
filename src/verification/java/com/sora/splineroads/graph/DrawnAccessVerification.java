package com.sora.splineroads.graph;

import java.util.*;

/** The authored alignment is authoritative; capacity is checked in each physical traffic direction. */
public final class DrawnAccessVerification {
    static final UUID OWNER=new UUID(0,3311);
    private static int checks;
    static CrossSection profile(String id){return StandardSections.ALL.stream().map(StandardSections.Preset::section)
            .filter(p->p.id().equals(id)).findFirst().orElseThrow().withLighting(StreetLights.Config.OFF);}
    static RoadGraph.Node node(double x,double y,double z){return new RoadGraph.Node(UUID.randomUUID(),new Point3(x,y,z));}
    static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,CrossSection p,RoadGraph.Structure structure){
        return road(a,b,RoadCurve.line(a.position(),b.position()),p,structure);
    }
    static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,RoadCurve c,CrossSection p,RoadGraph.Structure structure){
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),OWNER,a.id(),b.id(),c.out(),c.in(),p,5,structure));
    }
    static CrossSection reverse(CrossSection p){
        var bands=new ArrayList<CrossSection.Band>();
        for(var b:p.bands())bands.add(0,new CrossSection.Band(b.id(),b.kind(),
                b.direction()==CrossSection.Flow.FORWARD?CrossSection.Flow.REVERSE:
                b.direction()==CrossSection.Flow.REVERSE?CrossSection.Flow.FORWARD:CrossSection.Flow.NONE,
                b.width(),b.height(),b.material(),b.planting(),b.spacing(),b.tactile()));
        return new CrossSection(p.id()+"_reverse",1,bands,p.dashedCenter(),p.markings(),p.roadClass(),p.medianConversion(),p.lighting(),p.bridge());
    }
    static CrossSection asym(int forward,int backward){
        var bands=new ArrayList<CrossSection.Band>();
        bands.add(StandardSections.band("left",CrossSection.Kind.CURB,CrossSection.Flow.NONE,.5));
        for(int i=0;i<backward;i++)bands.add(StandardSections.band("reverse_"+i,CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4));
        if(forward>0&&backward>0)bands.add(StandardSections.band("median",CrossSection.Kind.MEDIAN,CrossSection.Flow.NONE,2));
        for(int i=0;i<forward;i++)bands.add(StandardSections.band("forward_"+i,CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4));
        bands.add(StandardSections.band("right",CrossSection.Kind.CURB,CrossSection.Flow.NONE,.5));
        return new CrossSection("access_"+forward+"_"+backward,1,bands);
    }
    static RoadGraph.Segment link(List<RoadGraph.Segment> roads){return roads.stream().filter(r->r.edge().form()!=null&&
            r.edge().form().kind()==RoadForm.Kind.ACCESS_LINK).findFirst().orElseThrow();}
    static List<RoadEnvelope.Deck> decks(RoadGraph.Segment road){
        var f=road.edge().form();return f==null||f.faces().isEmpty()?RoadEnvelope.decks(road.ribbon(),road.edge().profile(),road.edge().clearance()):
                f.decks(road.start().position(),road.edge().clearance());
    }
    private static void check(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    private static void rejected(Runnable work,String word){
        try{work.run();throw new AssertionError("accepted invalid drawn access: "+word);}
        catch(IllegalArgumentException expected){check(expected.getMessage().contains(word),"wrong refusal: "+expected.getMessage());}
    }
    static RoadGraph.Segment connector(RoadGraph.Segment host,double station,RoadGraph.Segment target,
            boolean hostBackwards,boolean reverseDraw,boolean curved){
        var p=reverseDraw?reverse(target.edge().profile()):target.edge().profile();
        var landing=DrawnAccess.landing(host,station,p,hostBackwards!=reverseDraw);
        var ground=new RoadGraph.Node(UUID.randomUUID(),landing);var port=target.start();
        var start=ground.position();var end=port.position();var delta=end.sub(start);
        var c=curved?new RoadCurve(start,start.add(new Point3(delta.x()*.38,0,0)),
                end.sub(new Point3(delta.x()*.38,0,0)),end):RoadCurve.line(start,end);
        if(reverseDraw)c=new RoadCurve(c.end(),c.in(),c.out(),c.start());
        return road(reverseDraw?port:ground,reverseDraw?ground:port,c,p,RoadGraph.Structure.AUTO);
    }
    private static List<RoadGraph.Segment> scenario(CrossSection ground,CrossSection access,boolean hostBackwards,
            boolean reverseDraw,boolean below,boolean curved,double advance,double rise){
        var a=node(-130,50,0);var b=node(300,50,0);
        var host=road(hostBackwards?b:a,hostBackwards?a:b,hostBackwards?reverse(ground):ground,RoadGraph.Structure.GROUND);
        double station=hostBackwards?300:130;
        var target=road(node(advance,50+(below?-rise:rise),0),node(advance+60,50+(below?-rise:rise),0),access,
                below?RoadGraph.Structure.TUNNEL:RoadGraph.Structure.ELEVATED);
        var drawn=connector(host,station,target,hostBackwards,reverseDraw,curved);
        var result=DrawnAccess.plan(List.of(host),host,station,target,target.start().id(),List.of(drawn),OWNER);
        var link=link(result);var original=drawn.ribbon();var actual=link.ribbon();
        check(link.start().id().equals(drawn.start().id())&&link.end().id().equals(drawn.end().id()),"authored endpoint identities changed");
        check(link.curve().equals(drawn.curve()),"access planner replaced the authored curve");
        for(double f:new double[]{0,.13,.31,.57,.83,1}){
            var old=original.station(original.length()*f);var now=actual.station(actual.length()*f);
            check(old.center().distance(now.center())<1e-6,"drawn centerline was regenerated");
            if(f>0&&f<1)for(double x:new double[]{-access.width()/2,access.width()/2})
                check(old.at(x).distance(now.at(x))<1e-6,"interior drawn pavement width or bearing changed");
        }
        var contact=actual.station(reverseDraw?0:actual.length());var targetRow=target.ribbon().station(0);
        for(double x:new double[]{-access.width()/2,0,access.width()/2})
            check(contact.at(x).distance(targetRow.at(reverseDraw?-x:x))<1e-6,"drawn target frame does not meet the actual target cross section");
        var groundId=reverseDraw?link.end().id():link.start().id();
        var mouth=reverseDraw?link.end():link.start();var socket=mouth.socket();
        var hostNode=socket==null?groundId:socket.hostNode();
        check(result.stream().filter(r->r!=link).anyMatch(r->r.start().id().equals(hostNode)||r.end().id().equals(hostNode)),
                "the drawn road and the ground road have disconnected graph nodes");
        if(socket!=null)check(socket.lane().equals(DrawnAccess.SOCKET)&&result.stream().filter(r->r!=link)
                .filter(r->r.start().id().equals(hostNode)||r.end().id().equals(hostNode)).count()==2,
                "access socket is not connected to the two continuous host sections");
        for(var r:result)if(r.edge().form()!=null){
            var form=r.edge().form();check(form.equals(RoadForm.decode(form.encode())),"lateral mapping or native geometry lost in serialization");
        }
        var all=new ArrayList<>(result);all.add(target);var graph=new RoadGraph();
        for(var r:all)graph.insert(graph.revision(),r);
        check(graph.node(target.start().id())!=null,"access target disappeared from the graph");
        for(var r:result)if(r.edge().form()!=null&&r.edge().form().kind()==RoadForm.Kind.ACCESS_HOST){
            var row=r.ribbon().station(r.ribbon().length()/2);
            if(r.edge().form().medianGaps().stream().noneMatch(g->g.from()<row.length()&&g.to()>row.length()))continue;
            for(var band:r.edge().profile().bands())if(band.id().startsWith("access_through_")){
                var lane=LaneTapers.lanes(r.edge().profile()).stream().filter(l->l.id().equals(band.id())).findFirst().orElseThrow();
                check(row.at(lane.center()-lane.width()/2).distance(row.at(lane.center()+lane.width()/2))>=lane.width()-.01,
                        "the added through lane is still tapered inside the access opening");
                var point=row.at(lane.center());
                check(decks(r).stream().anyMatch(d->Double.isFinite(d.ray(point.add(new Point3(0,1,0)),new Point3(0,-1,0)))),
                        "the added through lane has no drivable deck beside the access opening");
            }
        }
        return result;
    }
    private static void reservations(){
        var equal=DrawnAccess.reservation(profile("o6_green"),profile("o6_green"),false);
        check(equal.auxiliary(CrossSection.Flow.FORWARD)&&equal.auxiliary(CrossSection.Flow.REVERSE),"equal counts need one surviving through lane in both directions");
        var less=DrawnAccess.reservation(profile("o6_green"),profile("o4_yellow"),false);
        check(less.directions().stream().noneMatch(DrawnAccess.Direction::auxiliary),"extra lanes were added when existing through lanes remain");
        for(boolean back:List.of(false,true)){
            var source=asym(3,2);var access=asym(3,1);if(back)access=reverse(access);
            var r=DrawnAccess.reservation(source,access,back);
            check(r.auxiliary(CrossSection.Flow.FORWARD)&&!r.auxiliary(CrossSection.Flow.REVERSE),"asymmetric counts were combined instead of handled by direction");
            check(r.directions().stream().filter(d->d.flow()==CrossSection.Flow.REVERSE).findFirst().orElseThrow().reserved().size()==1,
                    "one reverse lane must remain as the ground through lane");
        }
        var one=DrawnAccess.reservation(profile("o6_green"),profile("o1_one"),false);
        check(Math.abs(one.landing())>1,"a one-direction access must land in its own carriageway");
        check(one.directions().stream().filter(d->d.flow()==CrossSection.Flow.REVERSE).allMatch(d->d.access()==0&&!d.auxiliary()),
                "one-direction access changed the other carriageway");
        var left=DrawnAccess.reservation(StandardSections.mirror(asym(3,2)),StandardSections.mirror(asym(3,1)),false);
        check(left.auxiliary(CrossSection.Flow.FORWARD)&&!left.auxiliary(CrossSection.Flow.REVERSE),"left-hand placement changed directional capacity");
        rejected(()->DrawnAccess.reservation(asym(2,3),asym(3,1),false),"正向");
        rejected(()->DrawnAccess.reservation(asym(3,1),asym(1,2),false),"反向");
    }
    private static void specification(){
        var a=profile("o4_green");
        check(DrawnAccess.sameSpecification(a.withRoadName("new name"),a,false),"names or lamp settings became geometric restrictions");
        check(DrawnAccess.sameSpecification(reverse(a),a,true),"oppositely drawn matching section rejected");
        check(!DrawnAccess.sameSpecification(profile("o4_yellow"),a,false),"different median section accepted");
        var host=road(node(-130,50,0),node(300,50,0),profile("o6_green"),RoadGraph.Structure.GROUND);
        var target=road(node(135,62,0),node(197,62,0),a,RoadGraph.Structure.ELEVATED);
        var drawn=connector(host,130,target,false,false,false);
        var mismatched=new RoadGraph.Segment(drawn.start(),drawn.end(),drawn.edge().withProfile(profile("o2_yellow")));
        rejected(()->DrawnAccess.plan(List.of(host),host,130,target,target.start().id(),List.of(mismatched),OWNER),"横截面");
    }
    private static void independentAccesses(){
        var host=road(node(0,50,0),node(800,50,0),profile("o6_green"),RoadGraph.Structure.GROUND);
        var firstTarget=road(node(290,62,0),node(350,62,0),profile("o2_yellow"),RoadGraph.Structure.ELEVATED);
        var firstDrawn=connector(host,150,firstTarget,false,false,true);
        var first=DrawnAccess.plan(List.of(host),host,150,firstTarget,firstTarget.start().id(),List.of(firstDrawn),OWNER);
        var chain=first.stream().filter(r->r.edge().alignment().equals(host.edge().alignment())).toList();
        var selected=chain.stream().filter(r->r.start().position().x()<550&&r.end().position().x()>550).findFirst().orElseThrow();
        double local=Gantries.project(selected.ribbon(),new Point3(550,50,0));
        var target=road(node(690,38,0),node(750,38,0),profile("o2_yellow"),RoadGraph.Structure.TUNNEL);
        var drawn=connector(selected,local,target,false,false,true);
        var second=DrawnAccess.plan(chain,selected,local,target,target.start().id(),List.of(drawn),OWNER);
        for(var old:chain)if(old.edge().form()!=null)
            check(second.contains(old),"a distant second access rewrote the existing opening or auxiliary lanes");
        check(second.stream().anyMatch(r->r.edge().form()!=null&&r.edge().form().kind()==RoadForm.Kind.ACCESS_LINK),
                "a road that already has one access cannot accept another distant access");
    }
    public static int run(){
        checks=0;reservations();specification();independentAccesses();
        for(boolean hostBackwards:List.of(false,true))for(boolean backwards:List.of(false,true))for(boolean below:List.of(false,true))
            scenario(profile("o6_green"),profile("o2_yellow"),hostBackwards,backwards,below,true,140,12);
        scenario(profile("o6_green"),profile("o6_green"),false,false,false,false,110,16);
        scenario(asym(3,2),asym(3,1),false,false,false,true,140,12);
        scenario(asym(3,2),asym(3,1),true,true,true,true,140,12);
        scenario(StandardSections.mirror(asym(3,2)),StandardSections.mirror(asym(3,1)),false,false,false,true,140,12);
        scenario(profile("o6_green"),profile("o1_one"),false,false,false,true,140,12);
        var steep=scenario(profile("o6_green"),profile("o2_yellow"),false,false,false,false,22,30);
        var c=link(steep).curve();
        check(Math.abs(c.end().y()-c.start().y())/Math.hypot(c.end().x()-c.start().x(),c.end().z()-c.start().z())>.5,
                "steep authored access was flattened to an old hard limit");
        return checks;
    }
    public static void main(String[] args){System.out.println("Drawn access checks="+run());}
    private DrawnAccessVerification(){}
}
