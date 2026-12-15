package com.sora.splineroads.graph;

import com.sora.splineroads.legacy22.JunctionPaint;
import com.sora.splineroads.legacy22.RoadGeometry.Sample;
import com.sora.splineroads.legacy22.RoadGeometry.V;
import com.sora.splineroads.legacy22.RoadSurface;
import java.util.*;

public final class GraphVerification {
    private static int checks;
    private static void require(boolean ok,String note) {
        if(!ok)throw new AssertionError(note);
        checks++;
    }
    private static void fails(Runnable work,String note){
        try{work.run();}catch(IllegalArgumentException e){checks++;return;}
        throw new AssertionError(note);
    }
    private static RoadGraph.Node node(double x,double y,double z){
        return new RoadGraph.Node(UUID.randomUUID(),new Point3(x,y,z));
    }
    private static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b, UUID owner){
        var curve=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),owner,a.id(),b.id(),curve.out(),curve.in(),CrossSection.TWO_LANE,5));
    }
    private static RoadEnvelope.Deck testFace(double h,double clearance,double dx){
        return new RoadEnvelope.Deck(new Point3(dx,h,0),new Point3(dx+10,h,0),new Point3(dx,h,10),clearance,1);
    }
    private static void arrowAcrossGradeChanges(){
        var left=new V(0,0,1);
        var samples=List.of(new Sample(new V(0,0,0),left,0,4),new Sample(new V(2,0,0),left,0,4),
                new Sample(new V(4,.6,0),left,0,4),new Sample(new V(6,.6,0),left,0,4));
        var mesh=com.sora.splineroads.legacy22.RoadRibbon.mesh(samples,ClassicRoads.settings(CrossSection.TWO_LANE));
        var shaft=List.of(new V(0,0,1),new V(6,.6,1),new V(6,.6,1.22),new V(0,0,1.22));
        var upper=shaft.stream().map(p->p.add(new V(0,3,0))).toList();
        var paint=RoadSurface.custom(new RoadSurface.Geometry(List.of(),List.of()),mesh,
                List.of(new RoadSurface.Face(shaft,0xffffff),new RoadSurface.Face(upper,0xffff00))).markings();
        double area=paint.stream().mapToDouble(f->Math.abs(JunctionPaint.area(f.points()))).sum();
        require(Math.abs(area-Math.abs(JunctionPaint.area(shaft)))<1e-8,"arrow shaft covers all three grades");
        require(paint.stream().allMatch(f->f.color()==0xffffff),"paint from a separate deck stays off this grade");
        require(paint.stream().flatMap(f->f.points().stream()).allMatch(p->
                Math.abs(p.y()-Math.max(0,Math.min(.6,(p.x()-2)*.3)))<1e-8),"arrow follows each actual deck facet");
    }
    private static void descendingRetainingWalls(){
        var road=road(node(0,60,0),node(12,57,0),UUID.randomUUID());
        var path=road.ribbon();var spans=new ArrayList<RoadCut.Span>();
        for(int i=0;i<5;i++){
            double depth=62-path.station(i+.5).center().y();
            spans.add(new RoadCut.Span(i,i+1,6,depth,depth+.5,false));
        }
        var walls=new ArrayList<RoadFixtures.Part>();
        RoadCut.fittings(walls,path,road.edge().withExcavation(new RoadCut.Layout(true,spans)));
        require(walls.size()==spans.size()*2,"both retaining walls run along the entire open cut");
        for(int i=0;i<walls.size();i++){
            double target=i%2==0?62:62.5;
            require(walls.get(i).top().stream().allMatch(p->Math.abs(p.y()-target)<1e-7),
                    "descending road follows a level retaining wall crest, including each span boundary");
        }
    }
    private static void tunnelPortalAndLightSeams(){
        var road=road(node(0,60,0),node(12,57,0),UUID.randomUUID());
        var path=road.ribbon();double half=road.edge().profile().width()/2;
        var spans=new ArrayList<RoadCut.Span>();
        for(int i=0;i<5;i++)spans.add(new RoadCut.Span(i,i+1,6,i<2?2:6,i<2?2:6,i>=2));
        var parts=new ArrayList<RoadFixtures.Part>();
        RoadCut.fittings(parts,path,road.edge().withExcavation(new RoadCut.Layout(true,spans)));
        var overhead=parts.stream().filter(p->Math.abs(p.a().z())<half+.01).toList();
        require(overhead.stream().allMatch(p->p.bottom().stream().allMatch(v->
                v.x()>=path.station(2).center().x()-1e-7&&v.y()>=60-v.x()*.25+6-1e-7)),
                "a graded entrance has no lintel or lamp in the open cut or below its declared headroom");
        var lamps=parts.stream().filter(p->p.surface()==RoadFixtures.Surface.LAMP).toList();
        require(lamps.size()==6,"two continuous recessed ribbons on all three covered spans");
        require(lamps.stream().allMatch(p->p.lining().from()>=2.3&&p.lining().to()<=4.7),
                "emissive strips are set back from both portal faces");
        for(var lamp:List.of(lamps.get(0),lamps.get(1),lamps.get(4),lamps.get(5))){
            var lens=lamp.lining();boolean start=lens.from()<3;
            require(parts.stream().anyMatch(p->p.surface()==RoadFixtures.Surface.CONCRETE&&p.lining().left()==lens.left()
                    &&p.lining().right()==lens.right()&&p.height()>1
                    &&(start?p.lining().startCap()&&p.lining().from()==2&&p.lining().to()==lens.from()
                            :p.lining().endCap()&&p.lining().to()==5&&p.lining().from()==lens.to())),
                    "a solid lining panel covers the full height of each exposed lens end");
        }
        for(int i=2;i<lamps.size();i++){
            var end=lamps.get(i-2).bottom();var start=lamps.get(i).bottom();
            require(end.get(3).distance(start.get(0))<1e-7&&end.get(2).distance(start.get(1))<1e-7,
                    "both sides of the recessed light aperture meet the next span");
        }
        var shoulders=parts.stream().filter(p->p.a().y()<60-p.a().x()*.25).toList();
        require(shoulders.size()==10&&shoulders.stream().allMatch(p->p.top().stream().allMatch(v->Math.abs(v.z())>=half-1e-7)),
                "both entrance columns remain outside the carriageway");
        for(int i=2;i<shoulders.size();i++){
            var prev=shoulders.get(i-2);var current=shoulders.get(i);
            require(prev.lining().along(2)==current.lining().along(1)&&prev.lining().across(2)==current.lining().across(1)
                    &&!prev.lining().endCap()&&!current.lining().startCap(),
                    "entrance walls share longitudinal texture stations and omit coincident internal end faces");
        }
        var wide=new RoadRibbon(List.of(new RoadRibbon.Station(new Point3(0,60,0),0,1,0,1.35),
                new RoadRibbon.Station(new Point3(5,59,0),0,1,Math.hypot(5,1),1.1)));
        var widened=new ArrayList<RoadFixtures.Part>();
        RoadCut.fittings(widened,wide,road.edge().withExcavation(new RoadCut.Layout(true,spans)));
        var soffit=new ArrayList<RoadEnvelope.Deck>();
        for(var part:widened){
            if(part.height()>2)continue;
            var p=part.bottom();
            soffit.add(new RoadEnvelope.Deck(p.get(0),p.get(1),p.get(2),0,0));
            soffit.add(new RoadEnvelope.Deck(p.get(0),p.get(2),p.get(3),0,0));
        }
        for(double station:new double[]{2.1,2.75,3.5,4.85}){
            var st=wide.station(station);
            double largestGap=0;
            for(double z=-half-.95;z<half+.95;z+=.025){
                var floor=st.at(z);var up=new Point3(0,1,0);
                double head=soffit.stream().mapToDouble(f->f.ray(floor,up)).min().orElseThrow();
                largestGap=Math.max(largestGap,Math.abs(head-6));
            }
            require(largestGap<1e-6,"widening leaves no daylight between the roof, recessed lights and walls");
        }
    }
    private static RoadGraph.Segment approach(RoadGraph.Node a,RoadGraph.Node b,UUID owner,CrossSection profile){
        var c=RoadCurve.line(a.position(),b.position());return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),owner,a.id(),b.id(),c.out(),c.in(),profile,5));
    }
    private static void addTurnAfterSplittingBypass(){
        var n=node(0,64,0);var owner=UUID.randomUUID();
        var section=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("o6_green")).findFirst().orElseThrow();
        var arms=List.of(approach(n,node(108,64,0),owner,section),approach(n,node(-108,64,0),owner,section),
                approach(n,node(0,64,108),owner,section),approach(n,node(0,64,-108),owner,section));
        var hub=RoadJunctions.hub(n,arms);var choice=SlipTurns.choices(hub,arms,false).get(0);
        var installed=new ArrayList<>(SlipTurns.plan(hub,arms,choice,false,owner));
        var turn=installed.remove(installed.size()-1);var parts=RoadJunctions.splitAtMeters(turn,turn.ribbon().length()*.43);
        installed.addAll(parts);
        var at=installed.stream().filter(s->n.id().equals(s.start().id())||n.id().equals(s.end().id())).toList();
        var center=at.get(0).start().id().equals(n.id())?at.get(0).start():at.get(0).end();
        var nextHub=RoadJunctions.hub(center,at);
        String nextSource=choice.label().split(" → ")[1];
        var next=SlipTurns.choices(nextHub,at,false).stream().filter(c->c.label().startsWith(nextSource+" →")).findFirst().orElseThrow();
        var result=SlipTurns.plan(nextHub,at,next,false,owner,
                id->installed.stream().filter(s->s.start().id().equals(id)||s.end().id().equals(id)).toList(),new HashMap<>(),SlipTurns.flatTerrain(),parts);
        for(var part:parts){
            var saved=result.stream().filter(s->s.edge().id().equals(part.edge().id())).findFirst().orElseThrow();
            require(saved.start().id().equals(part.start().id())&&saved.end().id().equals(part.end().id())
                    &&saved.edge().startPort().equals(part.edge().startPort())&&saved.edge().endPort().equals(part.edge().endPort()),
                    "adding a turn preserves the original bypass section and its ports");
            require(!saved.edge().form().faces().isEmpty()&&saved.ribbon().station(0).center().distance(saved.start().position())<1e-5
                    &&saved.ribbon().station(saved.ribbon().length()).center().distance(saved.end().position())<1e-5,
                    "regenerated split turn geometry lands on its original seam");
        }
    }
    private static void laneTaperAtJunction(){
        var temporary=new LaneTapers.Span(UUID.randomUUID(),"inside","next",5,65,0,1,.25,.7);
        require(temporary.shift(5)==0&&temporary.shift(35)==1&&temporary.shift(65)==0,"lane diverts, remains closed and reopens");
        var remainder=temporary.slice(21,65);
        require(remainder.temporary()&&Math.abs(remainder.shift(20)-temporary.shift(41))<1e-8,"closure survives a construction seam");
        var tpl=InterchangeLayout.place(InterchangeLayout.Style.DOUBLE_TRUMPET,UUID.randomUUID(),new Point3(0,60,0),.37,true);
        var tollPlan=InterchangeLayout.trumpetToll(tpl,true);
        var tollSections=tollPlan.roads().stream().filter(s->s.edge().toll()!=null).toList();
        require(tollSections.stream().map(s->s.edge().toll().zone()).distinct().count()==3&&tollPlan.ports().equals(tpl.ports()),"double trumpet retains all ports with three station zones");
        var booth=tollSections.stream().filter(s->s.edge().toll().zone()==TollStation.Zone.CORE).findFirst().orElseThrow();
        require(!TollFurniture.build(booth,booth.ribbon()).parts().isEmpty()&&booth.edge().toll().config().charged()==3,"double trumpet has actual bidirectional toll equipment");
        for(var part:tollSections)for(var slice:RoadJunctions.workSections(part,10))require(slice.edge().toll()!=null,"template construction preserves station ranges");
        for(var preset:StandardSections.ALL){
            var section=preset.section();double expected=preset.group().equals("高速")?4.5:4;
            require(section.roadClass().laneWidth==expected&&section.bands().stream().filter(v->v.kind()==CrossSection.Kind.MOTOR).allMatch(v->v.width()==expected),
                "default travel widths agree with the library category "+section.id());
            require((section.roadClass()==CrossSection.RoadClass.RAMP)==preset.group().equals("匝道"),"ramp profiles belong to the ramp tool");
        }
        var left=new CrossSection.Band("inner",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"minecraft:stone");
        var right=new CrossSection.Band("outer",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"minecraft:stone");
        var profile=new CrossSection("one-way",1,List.of(left,right));var owner=UUID.randomUUID();
        var start=node(0,8,0);var seam=node(30,8,0);var junction=node(40,8,0);
        var one=approach(start,seam,owner,profile);var two=approach(seam,junction,owner,profile);
        var through=approach(junction,node(75,8,0),owner,profile);
        var side=approach(junction,node(40,8,36),owner,CrossSection.TWO_LANE);
        var roads=List.of(one,two,through,side);
        java.util.function.Function<UUID,List<RoadGraph.Segment>> incident=id->roads.stream().filter(s->s.start().id().equals(id)||s.end().id().equals(id)).toList();
        var plan=LaneTapers.plan(UUID.randomUUID(),one,"outer","inner",23.5,32,incident);
        require(Math.abs(plan.length()-12)<1e-6&&plan.pieces().size()==2,"32m shortened to the 12m before the actual junction mouth across a section seam");
        var a=plan.pieces().get(0);var b=plan.pieces().get(1);
        var first=LaneTapers.path(a.road().ribbon(),profile,a.span());var last=LaneTapers.path(b.road().ribbon(),profile,b.span());
        require(first.get(0).distance(new Point3(23.5,8,2))<1e-7,"manual lane anchor remained at its chosen world point");
        require(first.get(first.size()-1).distance(last.get(0))<1e-7,"lane change is continuous through a work section split");
        require(last.get(last.size()-1).distance(new Point3(35.5,8,-2))<1e-7,"lane change reaches the receiving lane at the junction mouth");
        require(Math.abs(LaneTapers.plan(UUID.randomUUID(),one,"outer","inner",23.5,6,incident).length()-6)<1e-7,"short explicit requests remain as authored");
        fails(()->LaneTapers.plan(UUID.randomUUID(),two,"outer","inner",8,32,incident),"anchor inside the junction is never moved upstream");
    }
    private static void throughPointsAndSignalHeads(){
        var p=List.of(new Point3(-28,64,0),new Point3(-14,65,3),new Point3(0,67,9),new Point3(18,66,12),new Point3(32,64,10));
        var curves=ThroughRoute.curves(p.get(0),p.subList(1,4),p.get(4));require(curves.size()==4,"five clicks yield four cubic spans");
        for(int i=0;i<curves.size();i++){
            var c=curves.get(i);require(c.start().equals(p.get(i))&&c.end().equals(p.get(i+1)),"spline interpolates exact XYZ anchors");
            if(i>0){var u=curves.get(i-1).tangent(1);var v=c.tangent(0);
                require(Math.abs(u.x()*v.y()-u.y()*v.x())<1e-8&&Math.abs(u.x()*v.z()-u.z()*v.x())<1e-8,"spline tangent is continuous in grade and plan");}
        }
        var a=UUID.randomUUID();var b=UUID.randomUUID();var s=new TrafficSignals(true,5,2,1,0,Map.of(a,new TrafficSignals.Mount(0,3,true,Set.of("left")),b,new TrafficSignals.Mount(1,3)));
        require(s.lamp(a,49,false)==1&&s.lamp(a,50,false)==0&&s.lamp(a,50,true)==1&&s.lamp(a,100,true)==2,"split left follows the half-green transition");
        require(s.pedestrian(a,49)==0&&s.pedestrian(a,70)==0&&s.pedestrian(a,130)==0&&s.pedestrian(a,140)==1&&s.pedestrian(a,170)==1,"pedestrian follows its own approach's straight and protected vehicle indications");
    }
    private static List<RoadPaint.Strip> stationInk(RoadGraph.Segment s){
        var r=s.ribbon();return RoadPaint.strips(s,r,r);
    }
    private static boolean dividerAt(List<RoadPaint.Strip> ink,double x,int side){
        return ink.stream().anyMatch(s->Math.abs(s.right()-s.left()-.15)<1e-7&&s.a().center().x()<=x&&s.b().center().x()>=x&&
            (side==0||side*s.a().center().z()>0));
    }
    private static void tollPaint(){
        var owner=UUID.randomUUID();var axis=road(node(0,4,0),node(160,4,0),owner);
        var pieces=TollStation.plan(axis,TollStation.Config.DEFAULT);
        var all=pieces.stream().flatMap(r->stationInk(r).stream()).toList();
        require(dividerAt(all,2,0)&&dividerAt(all,152,0),"A and B ports keep their short dividers");
        require(dividerAt(all,52,0)&&dividerAt(all,108,0),"guidance resumes on the approach to both islands");
        require(!dividerAt(all,6,0)&&!dividerAt(all,39,0)&&!dividerAt(all,121,0)&&!dividerAt(all,80,0),"4 m dashes and both unpainted fans stop at the island noses");
        for(var s:List.of(pieces.get(0),pieces.get(2))){
            var full=s.ribbon();var trim=full.trim(22,40);
            var strips=RoadPaint.strips(s,full,trim);
            require(!strips.isEmpty()&&strips.stream().allMatch(d->Math.abs(d.right()-d.left()-.12)<1e-8&&d.a().length()>=22-1e-7&&d.b().length()<=40+1e-7),"only the two outer edges survive inside a clipped plaza fan");
        }
        for(var left:List.of(false,true)){
            var lanes=new TollStation.Direction(2,2,1,1);
            var cfg=new TollStation.Config("单向收费",true,false,left,false,lanes,lanes,1,4,5,6);
            var road=TollStation.plan(axis,cfg);
            var bypass=road.stream().flatMap(r->stationInk(r).stream()).toList();
            int freeSide=left?1:-1;
            require(dividerAt(bypass,36,freeSide)&&!dividerAt(bypass,36,-freeSide)&&dividerAt(bypass,120,freeSide)&&!dividerAt(bypass,120,-freeSide),"only the exempt flow retains dividers through both fans");
        }
        var split=pieces.stream().flatMap(r->RoadJunctions.workSections(r,9.25).stream()).flatMap(r->stationInk(r).stream()).toList();
        boolean same=true;
        for(double x=.03;x<160;x+=.1)if(dividerAt(all,x,0)!=dividerAt(split,x,0)){same=false;break;}
        require(same,"splitting a toll approach or island never restarts booth dashes or end-interface marks");
        var original=approach(node(0,7,0),node(245,7,0),owner,CrossSection.TWO_LANE);
        var host=original.reshaped(original.start(),original.end(),new Point3(32,8,18),new Point3(174,9,24));
        var inline=InlineStation.insert(host,host.ribbon().length()/2,InlineStation.defaults(host));
        for(int i:new int[]{0,4}){
            var r=inline.get(i);require(stationInk(r).equals(RoadPaint.strips(r.ribbon(),r.edge().profile(),r.edge().paintPhase())),"exterior fragments retain their original paint and dash phase");
        }
        for(int i:new int[]{1,3}){
            var s=inline.get(i);double mid=s.ribbon().length()/2;
            var ink=stationInk(s).stream().filter(d->d.a().length()<=mid&&d.b().length()>=mid).toList();
            require(ink.size()>=2&&ink.stream().allMatch(d->Math.abs(d.right()-d.left()-.12)<1e-8),"curved inline fan carries edge paint alone");
        }
    }
    private static void guideLegends(){
        var section=StandardSections.ALL.get(0).section();var road=RoadRibbon.of(RoadCurve.line(new Point3(0,0,0),new Point3(35,0,0)));
        var turn=new GuideSigns.Branch("turn",1,GuideSigns.Form.DIRECT,"");
        for(int side:new int[]{-1,1}){
            var direct=GuideSigns.classify("a",side,side*Math.PI/2,side*Math.PI/2,"");
            var indirect=GuideSigns.classify("b",-side,side*Math.PI/2,side*Math.PI/2,"");
            var loop=GuideSigns.classify("c",-side,side*Math.PI/2,-side*1.5*Math.PI,"");
            require(direct.form()==GuideSigns.Form.DIRECT&&indirect.form()==GuideSigns.Form.INDIRECT&&loop.form()==GuideSigns.Form.LOOP,"three ramp symbols per turning direction");
            require(GuideSigns.symbol(direct,0).equals(GuideSigns.symbol(GuideSigns.classify("detour",side,side*1.35,side*1.35,""),0)),"a slightly different surveyed ramp has identical artwork");
            for(var b:List.of(direct,indirect,loop)){
                var points=GuideSigns.symbol(b,0);var end=points.get(points.size()-1);
                require(side*end.x()>1.5&&Math.abs(end.z()-points.get(points.size()-2).z())<.0001,"arrow head horizontal on intended side");
            }
            require(GuideSigns.symbol(loop,0).stream().anyMatch(p->p.x()*side<-.4),"loop drawn on opposite side");
        }
        var fields=new EnumMap<GuideSigns.Field,String>(GuideSigns.Field.class);
        for(var f:GuideSigns.Field.values())fields.put(f,f.name());
        for(var kind:List.of(Gantries.Kind.EXIT,Gantries.Kind.JUNCTION,Gantries.Kind.FORK)){
            var base=new Gantries.Gantry(UUID.randomUUID(),new Point3(2,0,0),5.6,kind,false,"","",128).withRoutes(List.of(GuideSigns.THROUGH,turn));
            if(kind==Gantries.Kind.FORK)base=base.withPost(base.anchor(),new Gantries.ForkPost(0,1,false));
            int without=-1;
            for(int mask=0;mask<16;mask++){
                boolean number=(mask&1)!=0,name=(mask&2)!=0,exit=(mask&4)!=0,distance=(mask&8)!=0;
                var legend=new GuideSigns.Legend(fields,number,name,exit,distance);
                var sign=base.withLegends(Map.of("through",legend,"turn",legend,GuideSigns.HEADER,legend));
                var words=Gantries.inscriptions(sign,road,section).stream().map(Gantries.Inscription::text).toList();
                require(words.contains("MAIN")&&words.contains("SUB")&&words.contains("ROUTE")==number&&words.contains("ROAD")==name&&words.contains("ROAD_SUB")==name&&words.contains("EXIT")==exit&&words.contains("DISTANCE")==distance,"four independent switches: "+kind+" "+mask);
                int parts=Gantries.frameParts(sign,road,section,false).size();
                if(mask==0)without=parts;
                require((parts>without)==(exit||distance),"top panel and clamps follow both accessory switches");
            }
        }
    }
    private static void thirdRound(){
        var owner=UUID.randomUUID();var at=new Point3(123,70,-123);
        for(var style:InterchangeLayout.Style.values()){
            var plan=InterchangeLayout.place(style,owner,at,.17,true);
            require(plan.ports().size()==style.arms&&new HashSet<>(plan.ports()).size()==style.arms,"unique template approaches "+style);
            require(plan.roads().stream().allMatch(s->s.ribbon().length()>0&&s.edge().interchange().style()==style),"all template paths persist "+style);
        }
        require(StandardSections.band("walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2).height()==.5,"new sidewalk curb height");
        var a=node(0,10,0);var b=node(300,10,300);
        var first=approach(a,node(330,10,0),owner,CrossSection.TWO_LANE);
        var last=approach(node(300,10,-50),b,owner,CrossSection.TWO_LANE);
        var from=new LaneJunctions.Target(first,LaneTapers.lanes(first.edge().profile()).get(1),0,0,0);
        var to=new LaneJunctions.Target(last,LaneTapers.lanes(last.edge().profile()).get(1),1,0,0);
        var ramp=approach(a,b,owner,StandardSections.ALL.stream().filter(p->p.section().id().equals("r1")).findFirst().orElseThrow().section());
        var route=RampRouting.fit(ramp,from,to,(p,r,base)->p.x()>185&&p.x()<197?15.6:Double.NEGATIVE_INFINITY);
        fails(()->RampRouting.fit(ramp,from,to,(p,r,base)->p.x()<8?24:Double.NEGATIVE_INFINITY),"obstructed lane mouth needs a different attachment");
        require(route.get(0).start().equals(a)&&route.get(route.size()-1).end().equals(b),"retains both selected lanes");
        require(route.stream().flatMap(s->s.ribbon().stations().stream()).anyMatch(st->st.center().y()>=15.59),"clears intermediate obstacle");
        var via=new Point3(190,90,110);
        var drawn=RampRouting.fit(ramp,from,to,List.of(via),(p,r,base)->p.x()>186&&p.x()<196?18:Double.NEGATIVE_INFINITY);
        require(drawn.stream().anyMatch(s->Math.hypot(s.end().position().x()-via.x(),s.end().position().z()-via.z())<1e-6&&s.end().position().y()>=18),"survey preserves the hand-drawn waypoint in plan");
        wideRampMouths(owner,ramp.edge().profile());
        var spans=CycleUnderpass.fit("cycle",4,8,List.of(new CycleUnderpass.Core(100,105,5.15)),.16,230);
        require(CycleUnderpass.offset(spans,102,6)<-5&&CycleUnderpass.offset(spans,102,1)==0&&CycleUnderpass.offset(spans,102,9)==0,"only cycle band lowers");
    }
    private static void wideRampMouths(UUID owner,CrossSection rampProfile){
        // Two broad streets end before the bend. Their sidewalks must not extend the selected lanes into the gap.
        var profile=new CrossSection("wide_ramp_host",1,List.of(
            StandardSections.band("west",CrossSection.Kind.WALK,CrossSection.Flow.NONE,24),
            StandardSections.band("lane",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4),
            StandardSections.band("east",CrossSection.Kind.WALK,CrossSection.Flow.NONE,24)));
        var first=approach(node(190,56,115),node(240,56,115),owner,profile);
        var last=approach(node(264,56,147),node(264,56,211),owner,profile);
        var a=node(228,56,115);var b=node(264,56,159);
        var from=LaneJunctions.find(a,List.of(first));var to=LaneJunctions.find(b,List.of(last));
        var ramp=approach(a,b,owner,rampProfile);var via=List.of(new Point3(261,56,118),new Point3(267,56,132));
        RampRouting.Survey clear=(p,r,y)->Double.NEGATIVE_INFINITY;
        var fit=RampRouting.fit(ramp,from,to,via,clear);
        require(fit.get(0).start().equals(a)&&fit.get(fit.size()-1).end().equals(b),"gap beyond wide host ends permits a lane-to-lane ramp");
        var onFirst=node(238,56,115);var duplicate=approach(a,onFirst,owner,rampProfile);
        try{
            RampRouting.fit(duplicate,from,LaneJunctions.find(onFirst,List.of(first)),clear);
            throw new AssertionError("continuous overlap with the same lane must remain locked");
        }catch(RoadEnvelope.Conflict conflict){require(conflict.getMessage().contains("接入区重叠"),"genuinely overlapping lane mouths stay blocked");}
        fails(()->RampRouting.fit(ramp,from,to,via,(p,r,y)->p.distance(a.position())<1?64:y),
                "clearance remains mandatory at a valid ramp departure");
        var upper=approach(node(-128,64,0),node(128,64,0),owner,CrossSection.TWO_LANE);
        var lower=approach(node(0,56,-128),node(0,56,128),owner,CrossSection.TWO_LANE);
        var slope=approach(node(-110,64,2),node(-2,56,108),owner,rampProfile);
        var inclined=RampRouting.fit(slope,LaneJunctions.find(slope.start(),List.of(upper)),LaneJunctions.find(slope.end(),List.of(lower)),clear);
        for(var host:List.of(upper,lower)){
            var asphalt=RoadEnvelope.decks(host.ribbon(),host.edge().profile(),5);
            require(inclined.stream().flatMap(s->RoadEnvelope.decks(s.ribbon(),s.edge().profile(),5).stream())
                .noneMatch(face->asphalt.stream().anyMatch(h->RoadEnvelope.check(face,h)!=null&&!RoadEnvelope.coplanarOverlap(face,h))),
                "ramp clears the host shoulder before changing elevation");
        }
    }
    private static void streetDetails(){
        var owner=UUID.randomUUID();var hubNode=node(0,5,0);
        var green=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("o6_green")).findFirst().orElseThrow();
        require(green.lighting().side()==StreetLights.Side.BOTH&&!green.lighting().sidewalk(),"new city roads light the carriageway and default sidewalk lamps off");
        var arms=new ArrayList<RoadGraph.Segment>();
        for(int[] p:new int[][]{{100,0},{0,100},{-100,0},{0,-100}})arms.add(approach(hubNode,node(p[0],5,p[1]),owner,green));
        var hub=RoadJunctions.hub(hubNode,arms);var first=arms.get(0);
        var moves=new HashMap<String,Set<String>>();
        for(var t:hub.turns())if(t.key().from().equals(first.edge().startPort()))moves.computeIfAbsent(t.key().lane(),key->new HashSet<>()).add(t.movement());
        require(new HashSet<>(moves.values()).equals(Set.of(Set.of("左转","直行"),Set.of("直行"),Set.of("直行","右转"))),"six lane junction reserves left and right turns for the innermost and outermost lanes");
        double cut=hub.cuts().get(first.edge().id());var full=first.ribbon();var clipped=full.trim(cut,full.length());
        var stripes=RoadPaint.strips(first,full,clipped);
        require(stripes.stream().filter(v->v.left()<0&&v.right()<0&&Math.abs(v.right()-v.left()-.12)<1e-6&&Math.abs((v.right()+v.left())/2)>2&&Math.abs((v.right()+v.left())/2)<12)
                .noneMatch(v->v.a().length()<JunctionMarkings.stopDistance(first,true,cut)+.224),"incoming dashed stripes stop on the upstream face of the stop bar");
        require(Streetscape.parts(first,clipped,List.of()).stream().anyMatch(v->v.surface()==RoadFixtures.Surface.CONCRETE&&v.a().distance(v.b())>2&&Math.abs(v.a().x()-v.b().x())<.01),"green median has transverse stone edging at its cut");
        var lamps=StreetLights.candidates(first,0,0);
        require(!lamps.isEmpty()&&lamps.stream().allMatch(l->l.style()==1),"ground green median has double arm lamps");
        var walk=StandardSections.band("walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,4);
        var bus=StandardSections.band("bus",CrossSection.Kind.BUS,CrossSection.Flow.FORWARD,4);
        var withWalk=new CrossSection("bus_walk",1,List.of(bus,walk)).withLighting(new StreetLights.Config(StreetLights.Side.BOTH,24,true));
        var busRoad=approach(hubNode,node(280,5,0),owner,withWalk);var ribbon=busRoad.ribbon();
        var signs=RoadPaint.strips(busRoad,ribbon,ribbon).stream().filter(v->v.color()==0xfff8f3).toList();
        for(double meter:new double[]{16,136,256})require(signs.stream().anyMatch(v->Math.abs(v.a().length()-meter)<2),"120 m bus lane lettering");
        require(signs.stream().allMatch(v->v.left()>-4&&v.right()<0),"bus paint stays inside the bus lane");
        require(StreetLights.candidates(busRoad,0,0).stream().anyMatch(l->l.style()==5),"explicit sidewalk lamps use their own row");
        var cycle=StandardSections.band("cycle",CrossSection.Kind.CYCLE,CrossSection.Flow.FORWARD,3);
        var rail=StandardSections.band("separator",CrossSection.Kind.BARRIER,CrossSection.Flow.NONE,1);
        var mixture=new CrossSection("with_cycle",1,List.of(bus,rail,cycle,walk)).withLighting(new StreetLights.Config(StreetLights.Side.RIGHT,24,true));
        var cycleRoad=approach(node(0,5,0),node(90,5,0),owner,mixture);
        require(StreetLights.candidates(cycleRoad,0,0).stream().anyMatch(l->l.style()==3),"ground rail and pedestrian lights use the single arm road lamp");
        var edge=cycleRoad.edge();
        var bridge=new RoadGraph.Segment(cycleRoad.start(),cycleRoad.end(),new RoadGraph.Edge(edge.id(),owner,edge.start(),edge.end(),edge.out(),edge.in(),mixture,5,RoadGraph.Structure.ELEVATED));
        var bridgeLights=StreetLights.candidates(bridge,0,0);
        require(!bridgeLights.isEmpty()&&bridgeLights.stream().allMatch(l->l.style()==2),"bridge cycle and walk lanes use staggered double arms");
        var config=InlineStation.defaults(approach(node(0,5,0),node(240,17,0),owner,green));
        var host=approach(node(0,5,0),node(240,17,0),owner,green);
        var station=InlineStation.insert(host,120,config);
        var core=station.stream().filter(v->v.edge().toll()!=null&&v.edge().toll().zone()==TollStation.Zone.CORE).findFirst().orElseThrow();
        var model=TollFurniture.build(core,core.ribbon());
        var posts=model.parts().stream().filter(v->v.up()!=null&&v.height()>4).toList();
        require(!posts.isEmpty()&&posts.stream().allMatch(v->Math.abs(v.up().x()+.05*v.up().y())<1e-5),"sloped booth columns are normal to the approach");
        require(model.parts().stream().filter(v->v.up()!=null).flatMap(v->v.bottom().stream()).allMatch(p->p.y()>=5+.05*p.x()-.015),"booth islands and supports stay above the deck underside");
        require(core.edge().profile().bands().stream().anyMatch(b->b.id().equals("central_green")),"inline plaza retains the host median through the core");
    }
    private static void verifyTurnArrowSeams(RoadGraph.Node center,List<RoadGraph.Segment> roads,RoadJunctions.Hub hub){
        var arms=roads.stream().map(road->RoadJunctions.Arm.at(road,center)).toList();
        var arm=arms.get(2);var profile=arm.segment().edge().profile();var port=TrafficSignals.port(arm);
        var motor=LaneTapers.lanes(profile).stream().filter(l->l.flow()==CrossSection.Flow.REVERSE).findFirst().orElseThrow();
        var key=hub.options().stream().map(RoadJunctions.Turn::key).filter(k->k.from().equals(port)&&k.lane().equals(motor.id())).findFirst().orElseThrow();
        double station=JunctionMarkings.stopDistance(arm.segment(),true,hub.cuts().get(arm.segment().edge().id()))+7;
        double scale=Math.min(1,(motor.width()-.5)/3.8);
        var seam=arm.portal(station+.25*scale);
        var left=seam.at(motor.center()-.11*scale);var right=seam.at(motor.center()+.11*scale);
        var tail=arm.portal(station+2.1*scale).at(motor.center()-.11*scale);
        for(var moves:List.of(List.of("右转"),List.of("左转"),List.of("直行","右转"),List.of("左转","右转"))){
            var turns=moves.stream().map(m->new RoadJunctions.Turn(key,m,center.position(),center.position(),true,true)).toList();
            var ink=JunctionMarkings.plan(arms,hub.cuts(),turns).stream().filter(p->p.kind()==JunctionMarkings.Kind.ARROW).toList();
            var stem=ink.stream().filter(p->p.a().distance(tail)<1e-7).findFirst().orElseThrow();
            require(stem.b().distance(left)<1e-7&&stem.c().distance(right)<1e-7,"arrow stem ends at the tangent of "+moves);
            long branches=ink.stream().filter(p->p.a().distance(left)<1e-7&&p.d().distance(right)<1e-7).count();
            require(branches==moves.size(),"every enabled arrow branch joins both edges of the stem "+moves);
        }
    }
    private static void mixedSidewalkAndShiftedLights(){
        var owner=UUID.randomUUID();var center=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,64,0),Map.of(),null,TrafficSignals.NONE,false,true);
        var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("o6_green_walk")).findFirst().orElseThrow();
        var west=approach(center,node(-100,64,0),owner,profile);
        var east=approach(node(100,64,0),center,owner,profile);
        var branch=approach(center,node(3,64,78),owner,CrossSection.TWO_LANE);
        var hub=RoadJunctions.hub(center,List.of(west,east,branch));
        var branchArm=RoadJunctions.Arm.at(branch,center);
        var cross=JunctionMarkings.throughWalks(List.of(RoadJunctions.Arm.at(west,center),branchArm,RoadJunctions.Arm.at(east,center))).get(branch.edge().id());
        require(cross!=null,"a bare side road interrupts a through sidewalk");
        var stripes=hub.paint().stream().filter(p->p.kind()==JunctionMarkings.Kind.CROSSWALK).toList();
        require(stripes.size()>=6&&stripes.stream().allMatch(p->Math.abs(p.a().y()-64)<1e-6&&p.a().z()>10),
                "stripes cross the mouth of the bare side road at carriageway height");
        for(var main:List.of(west,east)){
            int side=cross.side(main.edge().id());
            var path=main.ribbon();boolean starts=main.start().id().equals(center.id());
            double cut=hub.cuts().get(main.edge().id()),at=starts?cut:path.length()-cut;
            path=path.withSidewalkLanding(profile,at,side);
            double offset=side*(profile.width()/2-1.5);
            require(Math.abs(path.band(path.station(at),offset).at(offset).y()+.5-64)<1e-6
                            &&Math.abs(path.band(path.station(at),-offset).at(-offset).y()-64)<1e-6
                            &&Math.abs(path.band(path.station(at+(starts?1:-1)*1.5),offset).at(offset).y()-64)<1e-6,
                    "only the sidewalk facing the side road slopes to the landing");
            var grass=BoundaryMesh.generate(path,profile.width(),RoadGraph.Structure.GROUND,BoundaryMesh.Policy.AUTO,BoundaryMesh.Policy.AUTO,
                    (x,z,y,max)->Math.abs(z+.5)<profile.width()/2+1?null:new BoundaryMesh.Ground(64,"minecraft:grass_block"),
                    List.of(),.5,.5,RoadCut.Layout.NONE,true,true);
            require(!grass.isEmpty()&&grass.stream().allMatch(t->Math.abs(t.a().y()-64)+Math.abs(t.b().y()-64)+Math.abs(t.c().y()-64)<1e-6),
                    "automatic terrain meets the base of the sidewalk through the ramp");
        }
        var closed=new RoadGraph.Node(center.id(),center.position(),Map.of(),null,
                new TrafficSignals(false,20,3,1,0,Map.of(TrafficSignals.port(branchArm),new TrafficSignals.Mount(0,5,false,Set.of()))),false,true);
        var closedHub=RoadJunctions.hub(closed,List.of(new RoadGraph.Segment(closed,west.end(),west.edge()),
                new RoadGraph.Segment(east.start(),closed,east.edge()),new RoadGraph.Segment(closed,branch.end(),branch.edge())));
        require(closedHub.paint().stream().noneMatch(p->p.kind()==JunctionMarkings.Kind.CROSSWALK),"manually disabled crossing remains closed");
        for(int sign:new int[]{-1,1}){
            var edge=branchArm.portal(0).at(sign*branch.edge().profile().width()/2);
            var caps=closedHub.paint().stream().filter(p->p.kind()==JunctionMarkings.Kind.CURB
                    &&Math.abs(p.c().y()-p.b().y()-.5)<1e-6
                    &&Math.abs((p.a().x()-edge.x())*branchArm.z()-(p.a().z()-edge.z())*branchArm.x())<1e-5
                    &&Math.abs((p.b().x()-edge.x())*branchArm.z()-(p.b().z()-edge.z())*branchArm.x())<1e-5
                    &&p.a().distance(p.b())>=3-1e-6).count();
            require(caps==1,"a closed crossing keeps its full-width curb at the bare branch edge "+sign);
        }
        var right=profile.withLighting(new StreetLights.Config(StreetLights.Side.RIGHT,24,true));
        var host=approach(node(0,64,0),node(72,64,0),owner,right);
        var group=UUID.randomUUID();var rows=List.of(new RoadForm.Row(new Point3(0,0,0),0,1,right.width()),new RoadForm.Row(new Point3(72,0,0),0,1,right.width()));
        double curb=right.width()/2-3+4,far=curb+3;
        var a=new Point3(0,.32,curb);var b=new Point3(72,.32,curb);var c=new Point3(72,.32,far);var d=new Point3(0,.32,far);
        var feet=new TurnLightSeats();var slab=List.of(new RoadForm.Face(a,b,c,0xffffff,RoadForm.Layer.WALK),new RoadForm.Face(a,c,d,0xffffff,RoadForm.Layer.WALK));
        feet.add(new RoadGraph.Segment(host.start(),host.end(),host.edge().withForm(new RoadForm(group,RoadForm.Kind.CLASSIC_TURN,rows,slab))));
        var arm=new RoadGraph.Segment(host.start(),host.end(),host.edge().withForm(new RoadForm(group,RoadForm.Kind.CLASSIC_ARM,rows,List.of())));
        var lamps=StreetLights.candidates(arm,0,0,feet);
        require(lamps.size()==6,"three roadside and three path lamps have matching sidewalk on the group connector");
        require(lamps.stream().allMatch(l->Math.abs(l.foot().z()-(curb+(l.style()==5?1.5:.65)))<1e-6&&Math.abs(l.foot().y()-64.32)<1e-6),
                "both lamp rows track the widened curb and the actual paved height");
    }
    private static void feedbackFour(){
        var owner=UUID.randomUUID();var center=node(0,64,0);
        var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("o6_green_walk")).findFirst().orElseThrow();
        var arms=new ArrayList<RoadGraph.Segment>();
        for(int[] offset:new int[][]{{55,0},{-55,0},{0,55}})arms.add(approach(center,node(offset[0],64,offset[1]),owner,profile.withRoadName("街道"+arms.size())));
        var hub=RoadJunctions.hub(center,arms);
        verifyTurnArrowSeams(center,arms,hub);
        require(hub.labels().stream().anyMatch(s->s.text().contains("街道1")),"signed destinations use the exit road name");
        require(hub.turns().stream().anyMatch(s->s.movement().equals("掉头")),"T approach with no left exit gets an inside U turn");
        require(hub.paint().stream().anyMatch(p->p.kind()==JunctionMarkings.Kind.WALK),"junction corner contains connected footway");
        var corners=hub.deck().stream().filter(f->f.strip()==-2).toList();
        require(!corners.isEmpty()&&corners.stream().flatMap(f->List.of(f.a(),f.b(),f.c()).stream()).allMatch(p->Math.abs(p.y()-64)<1e-6),"all corner paving meets the road plane");
        require(corners.stream().noneMatch(w->hub.deck().stream().anyMatch(a->a.strip()!=-2&&RoadEnvelope.hasArea(RoadEnvelope.overlap(w,a)))),"no positive area shared by paving and asphalt at a corner");
        var side=new RoadGraph.Node(center.id(),center.position(),Map.of(),null,TrafficSignals.NONE,false,true);
        var restricted=RoadJunctions.hub(side,arms);var branch=arms.get(2).edge().startPort();
        require(restricted.options().stream().filter(t->t.key().from().equals(branch)||t.key().to().equals(branch)).allMatch(t->t.movement().equals("右转")),"one-sided junction forbids crossing the median");
        require(restricted.turns().stream().anyMatch(t->t.key().from().equals(branch))&&restricted.turns().stream().anyMatch(t->t.key().to().equals(branch)),"one-sided junction retains separate entry and exit");
        require(restricted.boards().stream().anyMatch(p->p.surface()==RoadFixtures.Surface.SOIL),"median extends across the branch");
        var path=arms.get(0).ribbon();var curb=path.withCrossing(arms.get(0),true,hub.cuts().get(arms.get(0).edge().id()));
        double cut=hub.cuts().get(arms.get(0).edge().id());var clipped=path.trim(cut,path.length());
        var longitudinal=RoadPaint.strips(arms.get(0),path,clipped);
        require(!longitudinal.isEmpty()&&longitudinal.stream().allMatch(l->l.a().length()>=JunctionMarkings.crossingEnd(arms.get(0),true,cut)-1e-6),"ingoing and outgoing stripes both stop outside zebra paint");
        var ramp=curb.curbRamps().get(0);double d=(ramp.from()+ramp.to())/2;
        require(Math.abs(curb.band(curb.station(d),(ramp.lateralMin()+ramp.lateralMax())/2).center().y()+ramp.drop()-64)<.00001,"zebra crossing meets the depressed footway at road level");
        var faces=RoadEnvelope.decks(path,profile,5);var seat=faces.stream().filter(RoadEnvelope.Deck::plantingSeat).findFirst().orElseThrow();
        require(RoadEnvelope.check(seat,seat.asPier())==null&&RoadEnvelope.check(seat,seat)!=null,"planting band admits only pier contact");
        var traffic=faces.stream().filter(f->!f.plantingSeat()).findFirst().orElseThrow();
        require(RoadEnvelope.check(traffic,traffic.asPier())!=null,"pier cannot occupy a driving band");
        var main=approach(node(0,64,0),node(70,64,0),owner,CrossSection.TWO_LANE);
        var rampProfile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("r1")).findFirst().orElseThrow();
        var start=node(0,64,main.edge().profile().width()/2);var end=node(50,64,16);var split=approach(start,end,owner,rampProfile);
        var diagonal=RampGore.plan(split,true,List.of(main));
        require(!diagonal.isEmpty()&&diagonal.stream().allMatch(p->p.height()==.008&&p.color()==(0xff000000|RoadPaint.WHITE_COLOR)),"native 3.0 diverging paint uses the regular white-line material on the paved union");
        var parallel=approach(start,node(50,64,start.position().z()),owner,rampProfile);var dashed=RampGore.plan(parallel,true,List.of(main));
        var dashSpans=dashed.stream().map(p->{var xs=p.top().stream().mapToDouble(Point3::x).summaryStatistics();return new double[]{xs.getMin(),xs.getMax()};})
            .sorted(Comparator.comparingDouble(s->s[0])).toList();
        double dashLength=0,dashEnd=Double.NEGATIVE_INFINITY;
        for(var span:dashSpans){dashLength+=Math.max(0,span[1]-Math.max(span[0],dashEnd));dashEnd=Math.max(dashEnd,span[1]);}
        require(!dashed.isEmpty()&&dashed.stream().allMatch(p->p.height()==.008&&p.color()==(0xff000000|RoadPaint.WHITE_COLOR))
            &&dashLength>parallel.ribbon().length()*.35&&dashLength<parallel.ribbon().length()*.65,"parallel auxiliary roadway has real alternating painted and open seam intervals");
        var bridgeProfile=profile.withBridge(new BridgeDesign.Settings(BridgeDesign.Type.SUSPENSION,192,0,0));
        var bridgeEnd=node(180,64,0);var curve=RoadCurve.line(center.position(),bridgeEnd.position());
        var bridge=new RoadGraph.Segment(center,bridgeEnd,new RoadGraph.Edge(UUID.randomUUID(),owner,center.id(),bridgeEnd.id(),curve.out(),curve.in(),bridgeProfile,5,RoadGraph.Structure.ELEVATED));
        var structural=new ArrayList<RoadFixtures.Part>();BridgeDesign.structure(structural,bridge,bridge.ribbon());
        var towers=structural.stream().filter(p->p.surface()==RoadFixtures.Surface.CONCRETE&&p.a().equals(p.b())&&p.height()>10).toList();
        var cables=structural.stream().filter(p->p.surface()==RoadFixtures.Surface.METAL&&(p.width()==.32||p.width()==.12)).toList();
        require(towers.size()==4&&!cables.isEmpty()&&towers.stream().noneMatch(t->cables.stream().anyMatch(c->t.collision().stream().anyMatch(td->c.collision().stream().anyMatch(cd->RoadEnvelope.check(td,cd)!=null)))),"suspension cable and hangers clear the actual tower solids");
        for(var style:List.of(InterchangeLayout.Style.SPUI,InterchangeLayout.Style.CLOVER_INDIRECT)){
            var plan=InterchangeLayout.place(style,owner,center.position(),.24,false);
            require(plan.ports().size()==(style==InterchangeLayout.Style.SPUI?6:4),"interchange exposes each real corridor's external ports");
            if(style==InterchangeLayout.Style.SPUI){
                var tip=plan.roads().stream().flatMap(s->java.util.stream.Stream.of(s.start(),s.end())).min(Comparator.comparingDouble(n->n.position().distance(center.position()))).orElseThrow();
                var legs=plan.roads().stream().filter(s->s.start().id().equals(tip.id())||s.end().id().equals(tip.id())).toList();
                var j=RoadJunctions.hub(tip,legs);
                require(j!=null&&j.cuts().size()==4&&j.turns().stream().anyMatch(t->t.movement().equals("左转")),"single-point diamond has one editable four-arm surface junction below its high road");
            }
        }
    }
    static void medianAccess(){
        var main=DrawnAccessVerification.profile("o6_green");var upper=DrawnAccessVerification.profile("o2_yellow");
        var owner=UUID.randomUUID();
        var host=approach(new RoadGraph.Node(UUID.randomUUID(),new Point3(-130,50,0)),new RoadGraph.Node(UUID.randomUUID(),new Point3(175,50,0)),owner,main);
        for(int sign:List.of(1,-1)){
            var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(90,50+sign*10,0));var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(145,50+sign*10,0));
            var curve=RoadCurve.line(a.position(),b.position());
            var target=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),owner,a.id(),b.id(),curve.out(),curve.in(),upper,5,sign>0?RoadGraph.Structure.ELEVATED:RoadGraph.Structure.TUNNEL));
            var ground=new RoadGraph.Node(UUID.randomUUID(),DrawnAccess.landing(host,130,upper,false));
            var draw=RoadCurve.line(ground.position(),a.position());
            var drawn=new RoadGraph.Segment(ground,a,new RoadGraph.Edge(UUID.randomUUID(),owner,ground.id(),a.id(),draw.out(),draw.in(),upper,5,RoadGraph.Structure.AUTO));
            var after=DrawnAccess.plan(List.of(host),host,130,target,a.id(),List.of(drawn),owner);
            var link=DrawnAccessVerification.link(after);
            require(link.end().equals(a)&&link.curve().equals(draw),"native drawn access preserves the authored alignment and target node");
            var receiving=after.stream().filter(r->r.edge().form()!=null&&r.edge().form().kind()==RoadForm.Kind.ACCESS_HOST&&!r.edge().form().medianGaps().isEmpty()).toList();
            require(!receiving.isEmpty(),"drawn access creates a receiving opening");
            for(var road:receiving){
                var form=road.edge().form();var gap=form.medianGaps().get(0);
                require(form.medianOpening((gap.from()+gap.to())/2,0),"reserved lanes clear the central hedge and lamp mounts");
                require(form.equals(RoadForm.decode(form.encode())),"native access mapping and materials survive save");
                require(!transverseAtAccess(road,host.ribbon().station(130)),"no transverse paint at the continuous access mouth");
                double seam=(gap.from()+gap.to())/2;
                if(seam>.01&&seam<road.ribbon().length()-.01){
                    var split=RoadJunctions.splitAtMeters(road,seam);
                    require(split.size()==2&&split.stream().allMatch(r->r.edge().form().group().equals(form.group())),"split native host keeps its group");
                    require(split.get(0).edge().form().medianOpening(seam,0)&&split.get(1).edge().form().medianOpening(0,0),"a cut inside the access opening does not reinstate median planting");
                }
            }
            if(sign<0)verifyAccessHeadroom(after,link);
        }
    }
    private static boolean transverseAtAccess(RoadGraph.Segment host,RoadRibbon.Station mouth){
        var origin=host.start().position();
        for(var face:host.edge().form().faces())if(face.layer()==RoadForm.Layer.PAINT){
            double from=Double.POSITIVE_INFINITY,to=Double.NEGATIVE_INFINITY,low=from,high=to;
            for(var p:List.of(face.a(),face.b(),face.c())){
                var d=origin.add(p).sub(mouth.center());
                double along=d.x()*mouth.rightZ()-d.z()*mouth.rightX(),side=d.x()*mouth.rightX()+d.z()*mouth.rightZ();
                from=Math.min(from,along);to=Math.max(to,along);low=Math.min(low,side);high=Math.max(high,side);
            }
            if(from>=-.3&&to<=.3&&high-low>1)return true;
        }
        return false;
    }
    private static void verifyAccessHeadroom(List<RoadGraph.Segment> hosts,RoadGraph.Segment ramp){
        var lower=DrawnAccessVerification.decks(ramp);double minimum=Double.POSITIVE_INFINITY;
        for(var host:hosts)if(host!=ramp)for(var high:DrawnAccessVerification.decks(host))for(var low:lower){
            var overlap=RoadEnvelope.overlap(high,low);if(!RoadEnvelope.hasArea(overlap))continue;
            for(var p:overlap)minimum=Math.min(minimum,high.yAt(p)-high.thickness()-low.yAt(p));
        }
        require(Double.isFinite(minimum)&&minimum>=RoadCut.HEADROOM-.025,"actual native soffit clears the descending drawn road, measured "+minimum);
    }
    private static void splitSurveyedSurface(){
        var profile=StandardSections.ALL.get(0).section();
        var at=new Point3(820,64,-410);
        var a=new RoadGraph.Node(UUID.randomUUID(),at);
        var b=new RoadGraph.Node(UUID.randomUUID(),at.add(new Point3(12,0,0)));
        var road=approach(a,b,UUID.randomUUID(),profile);
        var rows=List.of(new RoadForm.Row(new Point3(0,0,0),0,1,8),new RoadForm.Row(new Point3(12,0,0),0,1,8));
        var face=new RoadForm.Face(new Point3(0,0,0),new Point3(12,0,0),new Point3(12,0,4),0xffeedd,RoadForm.Layer.WALK,.4);
        var form=new RoadForm(UUID.randomUUID(),RoadForm.Kind.CLASSIC_ARM,rows,List.of(face));
        var pieces=RoadJunctions.splitAt(new RoadGraph.Segment(a,b,road.edge().withForm(form)),.5);
        double area=0;
        for(var piece:pieces){
            var saved=RoadForm.decode(piece.edge().form().encode());
            require(saved.group().equals(form.group())&&saved.kind()==form.kind()&&!saved.faces().isEmpty(),"surveyed split survives reload");
            var origin=piece.start().position();
            for(var f:saved.faces()){
                require(f.color()==face.color()&&f.layer()==face.layer()&&f.solidDepth()==face.solidDepth(),"split preserves surface material and thickness");
                for(var pt:List.of(f.a(),f.b(),f.c())){
                    var world=pt.add(origin);
                    require(world.x()>=origin.x()-1e-8&&world.x()<=piece.end().position().x()+1e-8&&Math.abs(world.y()-at.y())<1e-8
                        &&world.z()>=at.z()-1e-8&&world.z()<=at.z()+(world.x()-at.x())/3+1e-8,"fragment stays inside original world-space triangle and its station interval");
                }
                area+=Math.abs(new RoadEnvelope.Deck(f.a(),f.b(),f.c(),0,0).area())/2;
            }
        }
        require(Math.abs(area-24)<1e-8,"both split fragments together retain exactly the original paved area");
    }
    private static void sidewalkGantry(){
        var bands=new ArrayList<>(CrossSection.TWO_LANE.bands());
        bands.add(0,new CrossSection.Band("walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,4,.24,"minecraft:stone"));
        var profile=new CrossSection("asymmetric",1,bands);
        var path=RoadRibbon.of(RoadCurve.line(new Point3(0,64,0),new Point3(40,64,40)));
        var station=path.station(15);
        for(boolean reverse:List.of(false,true)){
            var gantry=new Gantries.Gantry(UUID.randomUUID(),station.center(),6,Gantries.Kind.SPEED,reverse,"","",128);
            var feet=Gantries.frameParts(gantry,path,profile,true).stream()
                .filter(p->p.width()==1.2&&p.height()==.45&&p.a().equals(p.b())).toList();
            require(feet.size()==2,"two foundations");
            for(var foot:feet){
                double x=(foot.a().x()-station.center().x())*station.rightX()+(foot.a().z()-station.center().z())*station.rightZ();
                if(x<0){
                    require(Math.abs(foot.a().y()-64.24)<1.e-6,"foot sits on raised pavement");
                    for(var v:foot.bottom()){
                        double across=(v.x()-station.center().x())*station.rightX()+(v.z()-station.center().z())*station.rightZ();
                        require(across>=-profile.width()/2&&across<=-profile.width()/2+4,"entire diagonal foot inside sidewalk");
                    }
                }else require(Math.abs(x-profile.width()/2-1.3)<1.e-6,"unsidewalked verge retains clearance");
            }
        }
    }
    private static void flatCollisionColumns(){
        for(double origin:new double[]{0,-27,29_990_000}){
            int x=(int)origin;
            var a=new Point3(x,63,-4);var b=new Point3(x+8,63,-4);var c=new Point3(x,63,4);
            for(var f:List.of(new RoadEnvelope.Deck(a,b,c,5,1),new RoadEnvelope.Deck(b,a,c,5,1))){
                require(f.flatOverColumn(x+1,-3),"horizontal interior column");
                require(!f.flatOverColumn(x+6,-2)&&!f.flatOverColumn(x-1,-4),"partial or outside column");
            }
            require(!new RoadEnvelope.Deck(a,b,new Point3(x,63.001,4),5,1).flatOverColumn(x+1,-3),"keep subcell precision on slopes");
            require(!new RoadEnvelope.Deck(a,b,b,5,1).flatOverColumn(x,-4),"zero area has no collision");
        }
    }
    private static void diagonalFootprints(){
        var section=StandardSections.ALL.stream().filter(p->p.section().id().equals("o6_green")).findFirst().orElseThrow().section();
        var origin=new Point3(-200.5,-60,-130.375);
        for(int degrees:new int[]{0,31,39,45,51,90,135,225,315}){
            double angle=Math.toRadians(degrees);
            var end=origin.add(new Point3(365.7*Math.cos(angle),0,365.7*Math.sin(angle)));
            var path=RoadRibbon.of(RoadCurve.line(origin,end));
            var covered=new HashSet<Footprint.Cell>();
            for(var deck:RoadEnvelope.decks(path,section,5)){
                var tri=new Footprint.Triangle(deck.a(),deck.b(),deck.c());
                var expected=new HashSet<Footprint.Cell>();
                var points=List.of(tri.a(),tri.b(),tri.c());
                var xs=points.stream().mapToDouble(Point3::x).summaryStatistics();
                var zs=points.stream().mapToDouble(Point3::z).summaryStatistics();
                for(int z=(int)Math.floor(zs.getMin());z<Math.ceil(zs.getMax());z++)
                    for(int x=(int)Math.floor(xs.getMin());x<Math.ceil(xs.getMax());x++)
                        if(tri.overlapsCell(x,z))expected.add(new Footprint.Cell(x,z));
                var actual=new HashSet<Footprint.Cell>();
                Footprint.visit(tri,actual,16384);
                require(actual.equals(expected),"365.7 m deck face differs from exhaustive cell check at "+degrees+" degrees");
                covered.addAll(actual);
            }
            require(covered.size()>10000&&covered.size()<11300,"six-lane deck footprint size at "+degrees+" degrees");
        }
    }

    public static void main(String[] args){
        checks+=com.sora.splineroads.editor.client.RampControlEditorVerification.run();
        checks+=com.sora.splineroads.editor.Fix15EditedRouteVerification.run();
        checks+=com.sora.splineroads.editor.Fix15RampGeometryVerification.run();
        checks+=com.sora.splineroads.editor.RampMouthVerification.run();

        checks+=RampSideVerification.run();

        checks+=com.sora.splineroads.editor.Fix14RoadGeometryVerification.run();
        checks+=com.sora.splineroads.editor.NativeNoseClosureVerification.run();
        checks+=com.sora.splineroads.editor.RampModesVerification.run();
        checks+=com.sora.splineroads.editor.RouteModesVerification.run();
        checks+=com.sora.splineroads.editor.ClearanceRouteVerification.run();
        checks+=com.sora.splineroads.editor.LaneTransferVerification.run();
        checks+=com.sora.splineroads.editor.InnerLaneRouteVerification.run();
        checks+=com.sora.splineroads.editor.CycleTaperWallVerification.run();
        checks+=com.sora.splineroads.editor.RampQueueOrderVerification.run();
        checks+=com.sora.splineroads.editor.CycleBandChainVerification.run();
        checks+=LaneReservationPaintVerification.run();
        checks+=RoadEnvelopeHeightBoundsVerification.run();
        checks+=com.sora.splineroads.editor.StreetLightObstacleIndexVerification.run();
        checks+=com.sora.splineroads.editor.FootprintStreamingVerification.run();
        checks+=TurnMarkingVerification.run();
        checks+=BoundaryTerrainVerification.run();
        checks+=BoundaryAbutmentVerification.run();
        checks+=BridgeOrientationVerification.run();
        checks+=com.sora.splineroads.editor.BridgeFoundationFootprintVerification.run();
        checks+=com.sora.splineroads.editor.AccessRetainingVerification.run();
        checks+=SlopeAdvisoryVerification.run();
        checks+=BridgeBearingVerification.run();
        checks+=TunnelRoofContactVerification.run();
        checks+=TollFeedbackVerification.run();
        checks+=SignTextVerification.run();
        checks+=SignFixtureVerification.run();
        checks+=com.sora.splineroads.editor.SignPostStorageVerification.run();
        checks+=com.sora.splineroads.editor.LocalEditHistoryVerification.run();
        checks+=StreetLightPhaseVerification.run();
        checks+=com.sora.splineroads.editor.StackedStreetLightingVerification.run();
        checks+=com.sora.splineroads.editor.CollectorMergePaintVerification.run();
        checks+=RoadSectionFeedbackVerification.run();
        checks+=FacilityTransformVerification.run();
        checks+=com.sora.splineroads.editor.BusShelterSupportVerification.run();
        checks+=com.sora.splineroads.editor.BusShelterSurfaceVerification.run();
        checks+=com.sora.splineroads.editor.client.StaticVisibilityVerification.run();
        checks+=com.sora.splineroads.editor.client.DynamicRenderVerification.run();
        checks+=com.sora.splineroads.editor.client.DecorBatchVerification.run();
        checks+=com.sora.splineroads.editor.client.TollTextDepthVerification.run();
        checks+=com.sora.splineroads.editor.client.DecorEditReplyVerification.run();
        checks+=DeckColumnIndexVerification.run();
        checks+=com.sora.splineroads.editor.client.RenderReuseVerification.run();
        checks+=CutWallVerification.run();
        checks+=SidewalkFormVerification.run();
        checks+=com.sora.splineroads.editor.client.SidewalkUndersideVerification.run();
        checks+=com.sora.splineroads.editor.client.SlabTextureVerification.run();
        diagonalFootprints();
        flatCollisionColumns();
        sidewalkGantry();
        arrowAcrossGradeChanges();
        checks+=DrawnAccessDraftVerification.run();
        checks+=DrawnAccessVerification.run();
        checks+=NativeAccessAppearanceVerification.run();
        checks+=NativeAccessMarkingVerification.run();
        checks+=NativeAccessStructureVerification.run();
        checks+=com.sora.splineroads.editor.NativeFormJoinVerification.run();
        checks+=com.sora.splineroads.editor.NativeJoinChainVerification.run();
        checks+=NativeMedianTransitionVerification.run();
        checks+=AccessGeometryVerification.run();
        checks+=MedianTransitionVerification.run();
        checks+=CurveContactVerification.run();
        checks+=InterchangeShapeVerification.run();
        checks+=InterchangeOptionsVerification.run();
        checks+=com.sora.splineroads.editor.InterchangeTerminalMigrationVerification.run();
        checks+=InterchangeSignsVerification.run();
        checks+=com.sora.splineroads.editor.client.InterchangePreviewVerification.run();
        checks+=InterchangeGoreVerification.run();
        checks+=InterchangeGeometryFeedbackVerification.run();
        checks+=InterchangeGradeVerification.run();
        checks+=InterchangeIndirectTopologyVerification.run();
        checks+=InterchangePavementMouthVerification.run();
        checks+=InterchangeExtentVerification.run();
        checks+=com.sora.splineroads.editor.InterchangeApproachVerification.run();
        checks+=InterchangeSurfaceFeedbackVerification.run();
        checks+=TerminalClosureVerification.run();
        checks+=BridgeSeatVerification.run();
        checks+=com.sora.splineroads.editor.client.PreviewLightingVerification.run();
        checks+=com.sora.splineroads.editor.HalfCloverSurfaceVerification.run();
        checks+=com.sora.splineroads.editor.SharedNoseCoverageVerification.run();
        checks+=com.sora.splineroads.editor.SharedForkOutlineVerification.run();
        checks+=com.sora.splineroads.editor.EmergencyShoulderGoreVerification.run();
        checks+=CloverPavementContinuityVerification.run();
        checks+=PavementSeamRasterVerification.run();
        checks+=CollectorEndFaceVerification.run();
        checks+=ConvexOwnershipClipVerification.run();
        checks+=com.sora.splineroads.editor.InterchangeNosePaintVerification.run();
        checks+=com.sora.splineroads.editor.EditorInteractionVerification.run();
        checks+=CardinalDrawingVerification.run();

        checks+=DeckClipIndexVerification.run();
        checks+=com.sora.splineroads.editor.CollisionRasterVerification.run();
        checks+=com.sora.splineroads.editor.InterchangeStreamingVerification.run();
        checks+=com.sora.splineroads.editor.AsyncInterchangeVerification.run();
        checks+=com.sora.splineroads.editor.AsyncMaskOrderVerification.run();
        checks+=com.sora.splineroads.editor.client.NativeRampSurfaceVerification.run();
        checks+=com.sora.splineroads.editor.client.WeavingSurfaceVerification.run();
        checks+=com.sora.splineroads.editor.client.FormBoundsVerification.run();
        addTurnAfterSplittingBypass();
        SlipPavingVerification.run();
        splitSurveyedSurface();
        medianAccess();
        mixedSidewalkAndShiftedLights();
        feedbackFour();
        streetDetails();
        thirdRound();
        guideLegends();
        tollPaint();
        throughPointsAndSignalHeads();
        laneTaperAtJunction();
        descendingRetainingWalls();
        tunnelPortalAndLightSeams();
        var path=RoadRibbon.of(RoadCurve.line(new Point3(0,5,0),new Point3(8,5,0)));
        var def=BoundaryMesh.Policy.AUTO;var protect=new BoundaryMesh.Policy(BoundaryMesh.Mode.PROTECT,2,2,"");
        BoundaryMesh.Terrain terrain=(x,z,y,max)->z==4?new BoundaryMesh.Ground(3,"stone"):null;
        var skin=BoundaryMesh.generate(path,4,RoadGraph.Structure.GROUND,def,def,terrain,List.of());
        var shifted=RoadRibbon.of(RoadCurve.line(new Point3(0,5,.36),new Point3(8,5,.36)));
        var ramped=new RoadRibbon(List.of(shifted.station(0),shifted.station(4),shifted.station(5.5),shifted.station(8)),List.of(),
                List.of(new RoadRibbon.CurbRamp(1,2,0,4,.35)));
        var verge=BoundaryMesh.generate(ramped,4,RoadGraph.Structure.GROUND,protect,def,
                (x,z,y,limit)->new BoundaryMesh.Ground(5,"grass"),List.of(),0,.35);
        require(!verge.isEmpty()&&verge.stream().flatMap(f->List.of(f.a(),f.b(),f.c()).stream()).allMatch(v->
                v.y()<=5+.35*Math.max(0,Math.min(1,(v.x()-4)/1.5))+1e-7),
                "ground boundary follows the outer sidewalk down to the crossing and back up the ramp");
        BoundaryMesh.Terrain sameCell=(x,z,y,max)->z==3?new BoundaryMesh.Ground(5,"stone"):null;
        var separate=new ArrayList<RoadEnvelope.Deck>();
        for(int k=0;k<160;k++){
            double x=.001+k*.003;
            separate.add(new RoadEnvelope.Deck(new Point3(x,5,2.01),new Point3(x+.15,5,2.10),new Point3(x+.30,5,2.33),0,k));
        }
        var referenceSkin=BoundaryMesh.generate(shifted,4,RoadGraph.Structure.GROUND,protect,def,sameCell,List.of());
        require(!referenceSkin.isEmpty()&&referenceSkin.equals(BoundaryMesh.generate(shifted,4,RoadGraph.Structure.GROUND,protect,def,sameCell,separate)),
            "dense disjoint triangles in the same block preserve boundary faces without fragmenting them");
        require(!skin.isEmpty()&&skin.stream().allMatch(f->f.side()==1&&f.cellZ()>=2&&f.cellZ()<4),"2m reach and height inclusive");
        var shoulder=BoundaryMesh.generate(shifted,4,RoadGraph.Structure.GROUND,protect,def,
            (x,z,y,max)->new BoundaryMesh.Ground(z>=3?6:4,"grass"),List.of());
        require(!shoulder.isEmpty()&&shoulder.stream().allMatch(f->f.material().equals("minecraft:gravel")
            &&f.a().y()==5&&f.b().y()==5&&f.c().y()==5),"raised natural bank retains a level shoulder above an excavated edge cell");
        var levelBank=BoundaryMesh.generate(shifted,4,RoadGraph.Structure.GROUND,protect,def,
            (x,z,y,max)->new BoundaryMesh.Ground(z>=3?5:4,"grass"),List.of());
        require(!levelBank.isEmpty()&&levelBank.stream().flatMap(f->List.of(f.a(),f.b(),f.c()).stream())
            .allMatch(v->v.y()==5&&v.z()<=3+1e-7),"edge clearance beside a level bank is covered up to the intact block face");
        var aboveBank=BoundaryMesh.generate(shifted,4,RoadGraph.Structure.GROUND,protect,def,
            (x,z,y,max)->new BoundaryMesh.Ground(z>=3?5:4,"grass"),List.of(),0,.25);
        require(!aboveBank.isEmpty()&&aboveBank.stream().flatMap(f->List.of(f.a(),f.b(),f.c()).stream())
            .allMatch(v->v.y()>=5&&v.y()<=5.25&&v.z()<=3+1e-7),"fractional road height grades gently to intact bank instead of exposed pit floor");
        var backfill=BoundaryMesh.generate(shifted,4,RoadGraph.Structure.GROUND,protect,def,
            (x,z,y,max)->new BoundaryMesh.Ground(5,z<3?"minecraft:dirt":"minecraft:grass_block"),List.of(),0,.25);
        require(!backfill.isEmpty()&&backfill.stream().allMatch(f->f.material().equals("minecraft:grass_block")),
            "exposed backfill against a level grass bank takes the outer topsoil finish");
        var mosaic=BoundaryMesh.generate(shifted,4,RoadGraph.Structure.GROUND,protect,def,
            (x,z,y,max)->new BoundaryMesh.Ground(5,z<3?"minecraft:stone":"minecraft:sand"),List.of(),0,.25);
        require(!mosaic.isEmpty()&&mosaic.stream().allMatch(f->f.material().equals("minecraft:stone")&&f.cellZ()<3),
            "a natural stone verge retains its finish beside an equal-height sand bank");
        var roundShell=BoundaryMesh.generate(shifted,4,RoadGraph.Structure.ROUND_TUNNEL,protect,def,
            (x,z,y,max)->z>=4?new BoundaryMesh.Ground(10,"grass"):null,List.of(),0,0,
            new RoadCut.Layout(true,List.of(new RoadCut.Span(0,8,6,6,6,true))));
        require(!roundShell.isEmpty()&&roundShell.stream().flatMap(f->List.of(f.a(),f.b(),f.c()).stream())
            .allMatch(v->v.y()==10&&v.z()>=.36+2+RoadCut.WALL_WIDTH-1e-7&&v.z()<=4+1e-7),
            "round tunnel outer wall joins terrain above spring height without overlaying intact grass");
        var shell=BoundaryMesh.generate(shifted,4,RoadGraph.Structure.TUNNEL,protect,def,
            (x,z,y,max)->z>=4?new BoundaryMesh.Ground(9,"grass"):null,List.of());
        var shellVertices=shell.stream().flatMap(f->List.of(f.a(),f.b(),f.c()).stream()).toList();
        require(!shellVertices.isEmpty()&&shellVertices.stream().allMatch(v->v.y()==9&&v.z()>=.36+2+RoadCut.WALL_WIDTH-1e-7)
            &&shellVertices.stream().anyMatch(v->Math.abs(v.z()-(.36+2+RoadCut.WALL_WIDTH))<1e-7),
            "terrain at the wall's midheight meets the exterior of the tunnel shell");
        require(BoundaryMesh.generate(path,4,RoadGraph.Structure.ELEVATED,def,def,terrain,List.of()).isEmpty(),"bridges stay open");
        require(BoundaryMesh.generate(path,4,RoadGraph.Structure.GROUND,def,def,(x,z,y,h)->z==5?new BoundaryMesh.Ground(5,"far"):null,List.of()).isEmpty(),"no distant extension");
        require(BoundaryMesh.generate(path,4,RoadGraph.Structure.GROUND,def,def,(x,z,y,h)->new BoundaryMesh.Ground(2.99,"low"),List.of()).isEmpty(),"reject excess height");
        var mask=def.paint(2.25,5.75,protect);
        var limited=BoundaryMesh.generate(path,4,RoadGraph.Structure.GROUND,protect,mask,terrain,List.of());
        require(!limited.isEmpty()&&limited.stream().allMatch(f->Math.max(f.a().x(),Math.max(f.b().x(),f.c().x()))<=2.25||Math.min(f.a().x(),Math.min(f.b().x(),f.c().x()))>=5.75),"exact interval endpoints");
        require(mask.within(4,8).at(1)==protect&&mask.within(4,8).at(2).mode()==BoundaryMesh.Mode.AUTO,"split remaps station overrides");
        var owner=UUID.randomUUID();
        var graph=new RoadGraph();
        var a=node(-32,64,0);var b=node(0,64,0);var c=node(32,64,0);
        var first=road(a,b,owner);var second=road(b,c,owner);
        graph.insert(0,first);graph.insert(1,second);
        require(graph.nodes().size()==3,"shared logical node");
        require(graph.edges().size()==2,"both segments");
        fails(()->graph.remove(1,first.edge().id(),owner),"stale revision");
        fails(()->graph.remove(2,first.edge().id(),UUID.randomUUID()),"wrong owner");
        var other=new RoadGraph.Node(b.id(),a.position());var conflict=road(c,other,owner);
        fails(()->graph.insert(2,conflict),"inconsistent node");
        require(graph.revision()==2&&graph.nodes().size()==3,"failed edits are atomic");
        var removed=graph.remove(2,first.edge().id(),owner);
        require(graph.node(a.id())==null&&graph.node(b.id())!=null,"only orphan nodes removed");
        graph.insert(3,removed);
        var restored=RoadGraph.restore(4,List.of(first,second));
        require(restored.segment(first.edge().id()).equals(first)&&restored.revision()==4,"stable IDs after restore");
        require(CrossSection.TWO_LANE.width()==9,"2.2 road width");
        var arch=CircularRoute.through(new Point3(20,3,0),new Point3(0,9,20),new Point3(-20,5,0));
        var archRibbon=CircularRoute.ribbon(arch);
        require(archRibbon.stations().stream().allMatch(s->Math.abs(Math.hypot(s.center().x(),s.center().z())-20)<.01),"circular alignment has bounded radial error");
        require(archRibbon.stations().stream().anyMatch(s->s.center().equals(new Point3(0,9,20))),"arc passes through authored middle elevation");
        fails(()->CircularRoute.through(new Point3(0,0,0),new Point3(1,2,0),new Point3(2,1,0)),"collinear circular arc");
        var anchor=new Point3(24,10,2);
        var fixture=new Gantries.Gantry(UUID.randomUUID(),anchor,5.6,Gantries.Kind.SIGN,false,"市区","Central",128);
        var line=RoadRibbon.of(RoadCurve.line(new Point3(0,10,0),new Point3(60,10,0)));
        var moved=RoadRibbon.of(RoadCurve.line(new Point3(10,10,0),new Point3(90,10,0)));
        require(Gantries.project(line,anchor)==24&&Gantries.project(moved,anchor)==14,"world-space facility survives endpoint moves");
        require(Gantries.within(List.of(fixture),line,0,24,false).isEmpty()&&Gantries.within(List.of(fixture),line,24,60,true).equals(List.of(fixture)),"split owns the boundary fixture exactly once");
        var nodeHit=RoadSnapping.find(first.start().position(),List.of(first),java.util.EnumSet.allOf(RoadSnapping.Mode.class),1);
        require(nodeHit!=null&&nodeHit.node().equals(first.start().id()),"graph node wins at a coincident edge snap");
        var aim=RoadSnapping.constrain(new Point3(4,0,1),new Point3(0,0,0),null,Set.of(RoadSnapping.Mode.ANGLE),90,1);
        require(Math.abs(aim.z())<1e-7&&Math.abs(aim.x()-Math.sqrt(17))<1e-7,"angle locking preserves length");
        var dashed=StandardSections.ALL.stream().filter(p->p.section().id().equals("o2_dashed")).findFirst().orElseThrow().section();
        var sample=RoadRibbon.of(RoadCurve.line(new Point3(0,1,0),new Point3(20,1,0)));
        var paint=RoadPaint.strips(sample,dashed,0).stream().filter(s->s.color()==0xffcc40).toList();
        require(paint.size()==4&&paint.get(0).b().length()==3&&paint.get(1).a().length()==6&&paint.get(3).b().length()==20,"3 m on/off marking clipped at endpoint");
        var phased=RoadPaint.strips(sample.trim(4,12),dashed,1).stream().filter(s->s.color()==0xffcc40).toList();
        require(phased.size()==2&&phased.get(0).a().length()==5&&phased.get(0).b().length()==8,"trim preserves original paint station");
        var sections=RoadJunctions.workSections(first,11);
        require(sections.size()==3&&Math.abs(sections.get(1).edge().paintPhase()-11)<1e-5&&sections.get(1).end().equals(sections.get(2).start()),"work sections share exact nodes and paint phase");
        require(StandardSections.mirror(dashed).bands().get(1).direction()==CrossSection.Flow.FORWARD&&StandardSections.mirror(dashed).dashedCenter(),"left-hand mirror keeps travel signs");
        var curve=new RoadCurve(a.position(),new Point3(-32,68,22),new Point3(-16,71,-22),b.position());
        require(curve.samples(.025).size()>2,"S-curve is not replaced by a chord");
        require(curve.samples(.025).equals(curve.samples(.025)),"deterministic samples");
        for(int angle:new int[]{0,15,30,45,60,90}){
            double r=Math.toRadians(angle);
            for(double slope:new double[]{0,.02,.05,.08,.10}){
                var start=new Point3(-24,60,-36);
                var end=new Point3(-24+100*Math.cos(r),60+100*slope,-36+100*Math.sin(r));
                var ribbon=RoadRibbon.of(RoadCurve.line(start,end));
                var cells=Footprint.cells(ribbon,9,16384);
                require(cells.size()>=890&&cells.size()<1200,"100 m footprint at "+angle+" degrees and grade "+slope);
                require(ribbon.stations().get(0).center().equals(start)&&ribbon.stations().get(1).center().equals(end),"exact endpoints");
                var decks=RoadEnvelope.decks(ribbon,9,5);
                require(RoadEnvelope.check(decks.get(0),decks.get(1))==null,"shared tessellation diagonal");
            }
        }
        require(RoadEnvelope.check(testFace(5.35,3,0),testFace(0,5,0))==null,"exact underside clearance accepted");
        require(RoadEnvelope.check(testFace(4.9,3,0),testFace(0,5,0))!=null,"insufficient clearance");
        require(RoadEnvelope.check(testFace(0,5,0),testFace(0,5,0)).available()==0,"overlap");
        require(RoadEnvelope.check(testFace(0,5,0),testFace(0,5,10))==null,"point touching");
        require(RoadEnvelope.check(testFace(0,5,0),testFace(3,5,20))==null,"separated in plan");
        fails(()->Footprint.cells(RoadRibbon.of(first.curve()),9,5),"footprint work limit");
        System.out.println("GraphVerification: "+checks+" checks passed");
    }
}
