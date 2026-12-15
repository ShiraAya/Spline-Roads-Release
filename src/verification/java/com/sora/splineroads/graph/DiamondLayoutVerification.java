package com.sora.splineroads.graph;

import java.util.*;

/** User-drawn parallel diamond layouts and retrofits, using their saved native graph geometry. */
public final class DiamondLayoutVerification {
    private static final UUID OWNER=new UUID(0,61208);
    private static int checks;
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private static List<RoadJunctions.Hub> hubs(List<RoadGraph.Segment> roads){
        var nodes=new LinkedHashMap<UUID,RoadGraph.Node>();for(var road:roads){nodes.put(road.start().id(),road.start());nodes.put(road.end().id(),road.end());}
        return nodes.values().stream().map(n->RoadJunctions.hub(n,roads.stream().filter(s->s.start().id().equals(n.id())||s.end().id().equals(n.id())).toList())).filter(Objects::nonNull).toList();
    }
    private static void ramps(List<RoadGraph.Segment> roads,UUID upper,UUID lower){
        var routes=RampMouths.layout(roads).alignments().stream().filter(a->a.profile().roadClass()==CrossSection.RoadClass.RAMP).toList();
        check(routes.size()==4,"diamond requires exactly four complete ramps");
        var hostNodes=new HashMap<UUID,RoadGraph.Node>();for(var road:roads)for(var n:List.of(road.start(),road.end()))hostNodes.put(n.id(),n);
        for(var ramp:routes){
            var ends=List.of(ramp.pieces().get(0).start(),ramp.pieces().get(ramp.pieces().size()-1).end());
            check(ends.stream().allMatch(n->n.socket()!=null),"ramp needs native sockets at both ends");
            int ground=0,raised=0;
            for(var tip:ends){
                var socket=tip.socket();var host=roads.stream().filter(r->r.start().id().equals(socket.hostNode())||r.end().id().equals(socket.hostNode())).findFirst().orElseThrow();
                var path=host.ribbon();double meter=host.start().id().equals(socket.hostNode())?0:path.length();var row=path.station(meter);
                var lane=LaneTapers.lanes(host.edge().profile()).stream().filter(l->l.id().equals(socket.lane())).findFirst().orElseThrow();
                boolean first=tip.id().equals(ends.get(0).id());var endpoint=ramp.path().station(first?0:ramp.path().length());
                check((RampMouths.dot(RampMouths.tangent(endpoint),RampMouths.tangent(row))>0)==(lane.flow()==CrossSection.Flow.FORWARD),"ramp reverses the host lane's traffic");
                if(host.edge().alignment().equals(lower)){
                    ground++;var required=DiamondLayout.lane(host.edge().profile(),lane.flow(),1);
                    check(required.id().equals(socket.lane())&&socket.side()==0,"lower landing is not the second lane from outside");
                    check(row.at(required.center()).add(new Point3(0,required.height(),0)).distance(tip.position())<1e-5,"lower landing moved outside its real lane");
                }else{
                    raised++;check(host.edge().alignment().equals(upper),"ramp attached to the transverse road");
                    double expected=InterchangeLayout.mainMouthLateral(host.edge().profile(),socket.side(),1,host.edge().profile().width()/2,.25);
                    check(socket.side()!=0&&Math.abs(RampMouths.project(path,tip.position()).lateral()-socket.side()*expected)<1e-5,"upper mouth misses the native paved carriageway mouth");
                }
            }
            check(ground==1&&raised==1,"ramp must join one upper and one lower road");
            for(var piece:ramp.pieces())check(piece.ribbon().length()<=64.0001,"ramp construction piece exceeded 64 m");
        }
        var forms=roads.stream().filter(s->s.edge().alignment().equals(lower)&&s.edge().form()!=null).toList();
        check(!forms.isEmpty(),"descending ramps did not reserve their shallow footprint in the lower road");
        for(var road:forms){
            var form=road.edge().surfaceForm();check(!form.faces().isEmpty(),"ground reservation lost all surfaces");
            check(RoadForm.decode(form.encode()).equals(form),"ground reservation did not survive save/load");
        }
    }
    private static void template(InterchangeLayout.Style style,int lanes,boolean mirror,boolean left){template(style,lanes,mirror,left,CrossSection.RoadClass.HIGHWAY);}
    private static void template(InterchangeLayout.Style style,int lanes,boolean mirror,boolean left,CrossSection.RoadClass type){
        var config=InterchangeLayout.MainRoadOptions.defaults(style)
                .with("main_1",new InterchangeLayout.Options(lanes,type,InterchangeLayout.Divider.BARRIER,false))
                .with("main_3",new InterchangeLayout.Options(2,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.YELLOW,true));
        if(style==InterchangeLayout.Style.DIAMOND)config=config.with("main_4",new InterchangeLayout.Options(6,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.GREEN,false));
        var plan=InterchangeLayout.place(style,OWNER,new Point3(81,54,-120),.31,mirror,5,left,config);
        check(plan.ports().size()==(style==InterchangeLayout.Style.SPUI?6:8),"parallel corridors and cross roads lost a port");
        var roads=plan.roads();UUID upper=null,lower=null;
        for(var road:roads){
            String main=InterchangeLayout.mainRoadId(style,road.edge().interchange().name());if(main==null)continue;
            int count=LaneTapers.lanes(road.edge().profile()).size();
            if(main.equals("main_1")){upper=road.edge().alignment();check(count==lanes,"upper lane setting was lost");}
            if(main.equals("main_2")){
                lower=road.edge().alignment();check(count==lanes+4,"lower road must add two lanes in each direction");
                check(road.edge().profile().bands().stream().anyMatch(b->b.kind()==CrossSection.Kind.PLANTING),"lower road lost its green divider");
            }
            if(main.equals("main_3"))check(count==2,"cross road A did not retain its independent lane count");
            if(main.equals("main_4"))check(count==6,"cross road B did not retain its independent lane count");
        }
        var junctions=hubs(roads);check(junctions.size()==(style==InterchangeLayout.Style.SPUI?1:2),"wrong number of ground intersections: "+style+" / "+lanes+" / "+mirror+" / "+left+" found "+junctions.size());
        for(var hub:junctions){
            check(hub.cuts().size()==4&&!hub.deck().isEmpty()&&!hub.turns().isEmpty(),"ground intersection is not a normal editable four-arm junction");
            check(roads.stream().filter(s->hub.cuts().containsKey(s.edge().id())).allMatch(s->s.edge().interchange().junctionApproach()),"native spatial index would suppress the authored ground hub as an internal template seam");
        }
        ramps(roads,upper,lower);
        if(lanes==4&&(type==CrossSection.RoadClass.ORDINARY||!mirror))verifyGeometry(roads);
    }
    private record Fixture(List<RoadGraph.Segment> sources,List<RoadGraph.Segment> all,RoadGraph.Segment upper,RoadGraph.Segment lower,List<RoadGraph.Node> junctions){}
    private static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,CrossSection profile,UUID alignment){
        var curve=RoadCurve.line(a.position(),b.position());return new RoadGraph.Segment(a,b,
                new RoadGraph.Edge(UUID.randomUUID(),OWNER,a.id(),b.id(),curve.out(),curve.in(),profile,5,a.position().y()>64?RoadGraph.Structure.ELEVATED:RoadGraph.Structure.GROUND).withAlignment(alignment));
    }
    private static Fixture fixture(int count,boolean opposite){
        var upperSection=new InterchangeLayout.Options(4,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.YELLOW,false).profile(false);
        var lowerSection=new InterchangeLayout.Options(8,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.GREEN,true).profile(false);
        var upper=road(new RoadGraph.Node(UUID.randomUUID(),new Point3(opposite?650:-650,74,0)),new RoadGraph.Node(UUID.randomUUID(),new Point3(opposite?-650:650,74,0)),upperSection,UUID.randomUUID());
        var lower=road(new RoadGraph.Node(UUID.randomUUID(),new Point3(-650,64,0)),new RoadGraph.Node(UUID.randomUUID(),new Point3(650,64,0)),lowerSection,UUID.randomUUID());
        double[] cuts=count==0?new double[0]:count==1?new double[]{650}:count==2?new double[]{550,750}:new double[]{500,650,800};
        var lowerParts=cuts.length==0?List.of(lower):RoadJunctions.splitAtMeters(lower,cuts);
        var source=new ArrayList<RoadGraph.Segment>();source.add(upper);source.addAll(lowerParts);var all=new ArrayList<>(source);var junctions=new ArrayList<RoadGraph.Node>();
        var crossSection=new InterchangeLayout.Options(4,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.YELLOW,false).profile(false);
        for(int i=0;i<cuts.length;i++){
            var original=lowerParts.get(i).end();var node=new RoadGraph.Node(original.id(),original.position(),original.rules(),null,TrafficSignals.NONE,false);
            for(int k=0;k<source.size();k++){var s=source.get(k);source.set(k,new RoadGraph.Segment(s.start().id().equals(node.id())?node:s.start(),s.end().id().equals(node.id())?node:s.end(),s.edge()));}
            var alignment=UUID.randomUUID();all.add(road(new RoadGraph.Node(UUID.randomUUID(),node.position().add(new Point3(0,0,-100))),node,crossSection,alignment));
            all.add(road(node,new RoadGraph.Node(UUID.randomUUID(),node.position().add(new Point3(0,0,100))),crossSection,alignment));junctions.add(node);
        }
        all.removeIf(s->source.stream().anyMatch(p->p.edge().id().equals(s.edge().id())));all.addAll(source);
        return new Fixture(List.copyOf(source),List.copyOf(all),source.get(0),source.get(1),List.copyOf(junctions));
    }
    private static void existing(int count,boolean reverseSelection,boolean opposite){
        var fixture=fixture(count,opposite);var plan=ExistingDiamondLayout.place(fixture.sources(),fixture.all(),reverseSelection?fixture.lower():fixture.upper(),reverseSelection?fixture.upper():fixture.lower(),OWNER,1200);
        check(plan.junctionCount()==Math.max(1,count)&&plan.createdJunction()==(count==0),"existing junction count was not respected");
        check(plan.upper().equals(fixture.upper().edge().alignment())&&plan.lower().equals(fixture.lower().edge().alignment()),"selection order confused the upper and lower roads");
        var generated=plan.roads().stream().filter(s->s.edge().interchange()!=null&&"main_3".equals(InterchangeLayout.mainRoadId(s.edge().interchange().style(),s.edge().interchange().name()))).toList();
        check(generated.size()==(count==0?2:0),"existing cross roads were rebuilt or missing cross road was not created");
        for(var node:fixture.junctions())check(plan.roads().stream().filter(s->s.start().id().equals(node.id())||s.end().id().equals(node.id()))
                .allMatch(s->(s.start().id().equals(node.id())?s.start():s.end()).equals(node)),"existing junction node/rules were replaced");
        var before=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var r:fixture.sources())before.put(r.edge().id(),r);
        var after=new ArrayList<RoadGraph.Segment>();for(var r:plan.roads())if(r.equals(before.get(r.edge().id())))before.remove(r.edge().id());else after.add(r);
        check(before.values().stream().noneMatch(r->!r.edge().alignment().equals(plan.upper())&&!r.edge().alignment().equals(plan.lower())),"retrofit touched an existing cross road");
        var graph=RoadGraph.restore(fixture.all().size(),fixture.all());graph.replace(graph.revision(),List.copyOf(before.values()),after,OWNER);
        graph.replace(graph.revision(),after,List.copyOf(before.values()),OWNER);
        check(graph.edges().size()==fixture.all().size()&&fixture.all().stream().allMatch(r->r.equals(graph.segment(r.edge().id()))),"diamond retrofit undo did not restore the exact original graph");
        ramps(plan.roads(),plan.upper(),plan.lower());
    }
    private static void newlyCreatedCrossingReplansOnlyItsCollidingPier(){
        var fixture=fixture(0,false);var upper=fixture.upper();var path=upper.ribbon();
        var central=new BridgePiers.Pier(650,new Point3(0,73.4,0),64,0,1,8,false);
        var remote=new BridgePiers.Pier(250,new Point3(-400,73.4,0),64,0,1,8,false);
        upper=new RoadGraph.Segment(upper.start(),upper.end(),upper.edge().withSupports(new BridgePiers.Layout(true,List.of(remote,central),List.of(new BridgePiers.Span(0,path.length(),true,true)))));
        var source=List.of(upper,fixture.lower());var plan=ExistingDiamondLayout.place(source,source,upper,fixture.lower(),OWNER,600);
        var cross=plan.roads().stream().filter(s->s.edge().interchange()!=null&&s.edge().interchange().name().equals("主路 3"))
                .flatMap(s->RoadEnvelope.decks(s.ribbon(),s.edge().profile(),5).stream()).toList();
        check(central.parts().stream().flatMap(p->p.collision().stream()).anyMatch(p->cross.stream().anyMatch(c->RoadEnvelope.check(p,c)!=null)),"targeted old pier did not actually intersect the newly created cross road");
        var high=plan.roads().stream().filter(s->s.edge().alignment().equals(plan.upper())).toList();
        check(high.stream().anyMatch(s->!s.edge().supports().resolved()&&s.ribbon().length()<=64.0001),"colliding old pier was not put through bounded real structure replanning");
        check(high.stream().flatMap(s->s.edge().supports().piers().stream()).noneMatch(p->p.soffit().equals(central.soffit())),"the old conflicting pillar remains in the proposed surface junction");
        check(high.stream().flatMap(s->s.edge().supports().piers().stream()).anyMatch(p->p.soffit().equals(remote.soffit())&&p.floor()==remote.floor()),"unrelated old bridge support was discarded");
        check(upper.edge().supports().piers().contains(central)&&upper.edge().supports().piers().contains(remote),"preview mutated the old support copy needed by undo");
    }
    private static void groundLandingHasNoDoubleSlab(){
        var plan=InterchangeLayout.place(InterchangeLayout.Style.SPUI,OWNER,new Point3(0,64,0),0,false);
        var lower=plan.roads().stream().filter(s->s.edge().interchange().name().equals("主路 2")).toList();
        var deck=lower.stream().flatMap(s->s.edge().form()==null?RoadEnvelope.decks(s.ribbon(),s.edge().profile(),s.edge().clearance()).stream():s.edge().surfaceForm().decks(s.start().position(),s.edge().clearance()).stream()).toList();
        for(var road:plan.roads())if(road.edge().profile().roadClass()==CrossSection.RoadClass.RAMP
                &&(road.start().socket()!=null&&road.start().socket().side()==0||road.end().socket()!=null&&road.end().socket().side()==0)){
            for(var ramp:RoadEnvelope.decks(road.ribbon(),road.edge().profile(),road.edge().clearance()))for(var ground:deck){
                var conflict=RoadEnvelope.check(ramp,ground);
                check(conflict==null,"low ramp still overlaps the host's real pavement slab: "+conflict);
            }
        }
    }
    private record Inspection(List<Point3> upperMouths,List<Point3> lowerMouths,List<Point3> slowMouths,int laneSamples,int railOpenings){}
    /** Read the same saved road faces and native rail/gore model used by the
     * editor. These points are deliberately close to the actual join, not the
     * interchange centre, so native captures expose the driving corridor. */
    private static Inspection verifyGeometry(Collection<RoadGraph.Segment> input){
        var roads=List.copyOf(input);var model=new RampGore.Layout(roads);var high=new ArrayList<Point3>();var low=new ArrayList<Point3>();var slow=new ArrayList<Point3>();
        var decks=new HashMap<UUID,DeckClipIndex>();int samples=0,openings=0;
        for(var run:model.geometry().alignments()){
            var template=run.pieces().get(0).edge().interchange();
            if(template==null||!DiamondLayout.matches(template.style())||!template.name().startsWith("菱形匝道"))continue;
            var first=run.pieces().get(0).start();var last=run.pieces().get(run.pieces().size()-1).end();
            var landing=first.socket()!=null&&first.socket().side()==0?first:last;
            require(landing.socket()!=null&&landing.socket().side()==0,"菱形低口缺少第二外车道原生接点");
            var host=model.geometry().alignments().stream().filter(a->a.pieces().stream().anyMatch(r->LaneJunctions.attached(landing,r))).findFirst().orElseThrow();
            boolean fromStart=landing.id().equals(first.id());low.add(run.fromEnd(fromStart,12).center());
            for(double d=0;d<=run.path().length();d+=4){
                var row=run.fromEnd(fromStart,d);var q=RampMouths.project(host.path(),row.center());var at=q.station();
                double height=row.center().y()-at.center().y();if(height<-.01||height>5.8)continue;
                var road=host.owner(at.length());var profile=road.edge().profile();
                var selected=LaneTapers.lanes(profile).stream().filter(l->l.id().equals(landing.socket().lane())).findFirst().orElseThrow();
                var outside=DiamondLayout.lane(profile,selected.flow(),0);
                require(DiamondLayout.lane(profile,selected.flow(),1).id().equals(selected.id()),"浅坡没有跟随原第二外车道");
                require(Math.abs(LaneTapers.physicalWidth(outside,at)-outside.width())<1e-4,"下层最外侧通行车道被缩窄");
                require(Math.abs(LaneTapers.physicalWidth(selected,at)-selected.width())<1e-4,"下层接入车道宽度被缩放");
                var inner=at.at(selected.center()-selected.width()/2);var outer=at.at(selected.center()+selected.width()/2);
                var axis=new Point3(at.rightX(),0,at.rightZ());double a=RampMouths.dot(inner.sub(at.center()),axis),b=RampMouths.dot(outer.sub(at.center()),axis);
                for(double side:new double[]{-1,1}){
                    var edge=row.at(side*run.profile().width()/2);double value=RampMouths.dot(edge.sub(at.center()),axis);
                    require(value>=Math.min(a,b)-.025&&value<=Math.max(a,b)+.025,"浅坡占用了第二外车道之外的通行路面");
                }
                var index=decks.computeIfAbsent(road.edge().id(),id->new DeckClipIndex(actualDecks(road)));
                for(double fraction:new double[]{.05,.25,.5,.75,.95}){
                    var point=at.at(outside.center()+outside.width()*(fraction-.5)).add(new Point3(0,outside.height(),0));
                    var near=new ArrayList<RoadEnvelope.Deck>();index.collect(point,point,point,point,near);
                    require(near.stream().anyMatch(f->covers(f,point,1e-4)),"下层最外侧车道实际铺装被匝道裁空："+point);samples++;
                }
            }
        }
        for(var mouth:model.geometry().mouths()){
            var route=mouth.ramp();var edge=route.pieces().get(0).edge();
            var node=mouth.start()?route.pieces().get(0).start():route.pieces().get(route.pieces().size()-1).end();
            if(node.socket()!=null&&node.socket().slowCrossing())slow.add(mouth.rampAt(Math.max(18,mouth.nose()-8)).center());
            if(edge.interchange()==null||!DiamondLayout.matches(edge.interchange().style())||node.socket()==null||node.socket().side()==0)continue;
            high.add(mouth.rampAt(18).center());int local=0;
            for(double d:new double[]{10,14,18,22}){
                var a=mouth.hostAt(d-.1);var b=mouth.hostAt(d+.1);double nominal=mouth.side()*mouth.host().profile().width()/2;
                var ea=a.at(nominal);var eb=b.at(nominal);var point=ea.mix(eb,.5);
                boolean shared=route.pieces().stream().flatMap(r->RoadEnvelope.decks(r.ribbon(),r.edge().profile(),0).stream()).anyMatch(f->covers(f,point,.04));
                if(!shared)continue;
                double inset=mouth.host().profile().roadClass()==CrossSection.RoadClass.HIGHWAY?.31:.21;
                var id=mouth.host().owner((a.length()+b.length())/2).edge().id();
                double blocked=model.rails(id,a.at(nominal-mouth.side()*inset),b.at(nominal-mouth.side()*inset),ea,eb).stream().mapToDouble(l->l.a().distance(l.b())).sum();
                require(blocked<1e-5,"上层护栏仍截断真实共面匝道口");local++;openings++;
            }
            require(local>=2,"上层缺少可实际汇入/汇出的共面开口");
            var ink=route.pieces().stream().flatMap(r->model.parts(r.edge().id()).stream()).toList();
            boolean guide=false;
            for(var part:ink){
                var p=part.a().mix(part.b(),.5);double d=RampMouths.project(route.path(),p).station().length();d=mouth.start()?d:route.path().length()-d;
                if(d<2||d>17)continue;var row=mouth.hostAt(d);var profile=mouth.host().profileAt(row.length());
                var line=row.at(RampMouths.motorPaintEdge(profile,mouth.side()));
                if(Math.hypot(p.x()-line.x(),p.z()-line.z())<.35)guide=true;
            }
            require(guide,"上层匝道与最外侧机动车道之间缺少原生虚线引导");
        }
        if(!low.isEmpty())require(low.size()==4&&high.size()==4,"菱形未完整检查四组高低口");
        for(var road:roads)for(var opening:road.edge().tapers())if(opening.opening()){
            var path=road.ribbon();double x=-road.edge().profile().width()/2;
            for(var band:road.edge().profile().bands()){
                double mid=x+band.width()/2;x+=band.width();if(!band.id().equals(opening.lane()))continue;
                double d=(opening.from()+opening.to())/2;var row=path.station(d);
                require(path.dividerOpening(d,mid,0)&&path.surfaceMaterial(band,d,mid).equals("splineroads:road/asphalt"),"慢行隔离带开口未形成真实沥青通道");
                var point=path.band(row,mid).at(mid).add(new Point3(0,band.height(),0));
                require(RoadEnvelope.decks(path,road.edge().profile(),5).stream().noneMatch(f->f.plantingSeat()&&covers(f,point,1e6)),"车辆开口仍被标成可落桥墩绿带");
            }
        }
        return new Inspection(List.copyOf(high),List.copyOf(low),List.copyOf(slow),samples,openings);
    }
    private static List<RoadEnvelope.Deck> actualDecks(RoadGraph.Segment road){return road.edge().form()==null?RoadEnvelope.decks(road.ribbon(),road.edge().profile(),5):road.edge().surfaceForm().decks(road.start().position(),5);}
    private static boolean covers(RoadEnvelope.Deck face,Point3 p,double tolerance){
        var a=face.a();var b=face.b();var c=face.c();double bx=b.x()-a.x(),bz=b.z()-a.z(),cx=c.x()-a.x(),cz=c.z()-a.z();
        double area=bx*cz-bz*cx;if(Math.abs(area)<1e-12)return false;
        double px=p.x()-a.x(),pz=p.z()-a.z(),u=(px*cz-pz*cx)/area,v=(bx*pz-bz*px)/area;
        return u>=-1e-7&&v>=-1e-7&&u+v<=1+1e-7&&Math.abs(a.y()+(b.y()-a.y())*u+(c.y()-a.y())*v-p.y())<tolerance;
    }
    private static void require(boolean value,String message){check(value,message);}
    private static CrossSection slow(CrossSection original,boolean cycle,boolean walk){
        var bands=new ArrayList<CrossSection.Band>();
        var leftFlow=LaneTapers.lanes(original).get(0).flow();var rightFlow=leftFlow==CrossSection.Flow.FORWARD?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
        if(walk)bands.add(new CrossSection.Band("test_walk_l",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3,.15,"minecraft:smooth_stone"));
        bands.add(new CrossSection.Band("test_green_l",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,2.5,0,"minecraft:grass_block"));
        if(cycle)bands.add(new CrossSection.Band("test_cycle_l",CrossSection.Kind.CYCLE,leftFlow,3,0,"splineroads:road/asphalt"));
        bands.addAll(original.bands());
        if(cycle)bands.add(new CrossSection.Band("test_cycle_r",CrossSection.Kind.CYCLE,rightFlow,3,0,"splineroads:road/asphalt"));
        bands.add(new CrossSection.Band("test_green_r",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,2.5,0,"minecraft:grass_block"));
        if(walk)bands.add(new CrossSection.Band("test_walk_r",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3,.15,"minecraft:smooth_stone"));
        return new CrossSection("slow_verification",1,bands,false,Map.of(),CrossSection.RoadClass.ORDINARY);
    }
    private static void slowRouteMatrix(){
        for(int mode=1;mode<=3;mode++){
            boolean cycle=(mode&1)!=0,walk=(mode&2)!=0,left=mode==3;
            var base=InterchangeLayout.place(InterchangeLayout.Style.CLOVERLEAF,OWNER,new Point3(0,96,0),.31,left,15,left,
                    new InterchangeLayout.Options(4,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.YELLOW,false));
            var source=new ArrayList<RoadGraph.Segment>();
            for(var road:base.roads()){
                if(road.edge().laneConnector()){source.add(road);continue;}
                var profile=slow(road.edge().profile(),cycle,walk);
                var template=road.edge().interchange();double width=profile.width();
                var knots=template.knots().stream().map(k->new InterchangeLayout.Knot(k.point(),width)).toList();
                var piece=new InterchangeLayout.Piece(template.group(),template.style(),template.order(),template.name(),knots,List.of(),template.terminalFlags());
                source.add(new RoadGraph.Segment(road.start(),road.end(),road.edge().withProfile(profile).withInterchange(piece)));
            }
            var roads=InterchangeSlowRoutes.prepare(new InterchangeLayout.Plan(source,base.ports())).roads();
            var model=new RampGore.Layout(roads);var protectedFloors=new ArrayList<RoadEnvelope.Deck>();int spans=0,openings=0;
            for(var road:roads){
                if(road.edge().laneConnector())continue;var path=road.ribbon();var index=new DeckClipIndex(actualDecks(road));
                spans+=road.edge().cycleSpans().size();openings+=road.edge().tapers().stream().filter(LaneTapers.Span::opening).count();
                double offset=-road.edge().profile().width()/2;
                for(var band:road.edge().profile().bands()){
                    double lo=offset,hi=lo+band.width();offset=hi;if(band.kind()!=CrossSection.Kind.CYCLE&&band.kind()!=CrossSection.Kind.WALK)continue;
                    protectedFloors.addAll(RoadEnvelope.strip(path,lo,hi,band.height(),0));
                    for(var row:path.stations()){
                        var floor=path.band(row,(lo+hi)/2);check(Math.abs(floor.at(lo).distance(floor.at(hi))-band.width())<1e-5,"slow through band was narrowed");
                        if(band.kind()==CrossSection.Kind.WALK)check(Math.abs(floor.center().y()-row.center().y())<band.height()+1e-5,"pedestrian path was diverted into bicycle underpass");
                        var point=floor.at((lo+hi)/2).add(new Point3(0,band.height(),0));var nearby=new ArrayList<RoadEnvelope.Deck>();index.collect(point,point,point,point,nearby);
                        check(nearby.stream().anyMatch(f->covers(f,point,1e-4)),"slow through band has no actual pavement at "+point);
                    }
                }
                for(var span:road.edge().cycleSpans()){
                    double from=Math.max(0,span.from()),to=Math.min(path.length(),span.to());if(to<=from)continue;
                    var row=path.station((from+to)/2);double middle=(span.left()+span.right())/2;
                    check(Math.abs(row.center().y()-path.band(row,middle).center().y()-span.drop())<1e-5,"cycle floor did not use its recorded vertical underpass");
                }
            }
            check((spans>0)==cycle,"cycle-only service choice did not control actual underpasses");check(openings>0,"outer green separators were not opened for motor access");
            var slowIndex=new DeckClipIndex(protectedFloors);
            for(var road:roads)for(var part:model.parts(road.edge().id())){
                var corners=part.top();var center=corners.get(0).add(corners.get(1)).add(corners.get(2)).mul(1d/3);var nearby=new ArrayList<RoadEnvelope.Deck>();slowIndex.collect(center,center,center,center,nearby);
                check(nearby.stream().noneMatch(f->covers(f,center,.18)),"motor gore was painted over a real slow through band");
            }
            check(model.geometry().mouths().stream().filter(m->!m.host().laneConnector()).allMatch(m->{var n=m.start()?m.ramp().pieces().get(0).start():m.ramp().pieces().get(m.ramp().pieces().size()-1).end();return n.socket()!=null&&n.socket().slowCrossing();}),"slow native mouth lost its crossing role");
        }
    }
    /** A legal mouth must survive translating the same existing roads away
     * from the origin. World-space rounding used to introduce zero-area taper
     * strips after work-section slicing and interrupt the native shared mouth. */
    private static void translatedExistingMouthsStayContiguous(){
        for(var center:List.of(new Point3(0,64,0),new Point3(38400.25,64,22000.25))){
            var lower=road(new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(-500,0,0))),
                    new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(500,0,0))),
                    StandardSections.divided(8,CrossSection.RoadClass.ORDINARY,"green").withLighting(StreetLights.Config.OFF),UUID.randomUUID());
            var upper=road(new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(-500,10,0))),
                    new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(500,10,0))),
                    StandardSections.divided(4,CrossSection.RoadClass.HIGHWAY,"rail").withLighting(StreetLights.Config.OFF),UUID.randomUUID());
            var lows=RoadJunctions.workSections(lower,64);var highs=RoadJunctions.workSections(upper,64);
            var sources=new ArrayList<RoadGraph.Segment>();sources.addAll(highs);sources.addAll(lows);
            var first=highs.stream().min(Comparator.comparingDouble(r->Math.abs(r.ribbon().station(r.ribbon().length()/2).center().x()-center.x()))).orElseThrow();
            var second=lows.stream().min(Comparator.comparingDouble(r->Math.abs(r.ribbon().station(r.ribbon().length()/2).center().x()-center.x()))).orElseThrow();
            var plan=ExistingDiamondLayout.place(sources,sources,first,second,OWNER,600);var layout=RampMouths.layout(plan.roads());
            var host=layout.alignments().stream().filter(a->a.pieces().get(0).edge().alignment().equals(upper.edge().alignment())).findFirst().orElseThrow();
            var main=host.pieces().stream().flatMap(r->RoadEnvelope.decks(r.ribbon(),r.edge().profile(),5).stream()).toList();int contacts=0;
            for(var run:layout.alignments())if(run.profile().roadClass()==CrossSection.RoadClass.RAMP){
                boolean start=run.pieces().get(0).start().socket()!=null&&run.pieces().get(0).start().socket().side()!=0;
                var pieces=new ArrayList<>(run.pieces());if(!start)Collections.reverse(pieces);boolean through=true;
                for(var ramp:pieces){
                    var path=ramp.ribbon();var decks=RoadEnvelope.decks(path,ramp.edge().profile(),5);
                    for(int i=1;i<path.stations().size();i++)check(path.stations().get(i).length()-path.stations().get(i-1).length()>1e-9,
                            "translated taper generated a duplicate station that breaks the mouth");
                    var shared=LaneJunctions.sharedStrips(start&&through,!start&&through,decks,main);var touching=new HashSet<Integer>();
                    for(var f:decks)for(var g:main){
                        boolean coplanar=RoadEnvelope.coplanarOverlap(f,g);if(coplanar)touching.add(f.strip());
                        if(RoadEnvelope.check(f,g)==null)continue;
                        contacts++;check(shared.contains(f.strip())&&coplanar,"translated existing diamond loses its continuous high-mouth pavement");
                    }
                    through&=!touching.isEmpty()&&decks.stream().allMatch(f->touching.contains(f.strip()));
                }
            }
            check(contacts>0,"translated mouth regression did not exercise real shared pavement");
        }
    }
    public static int run(){
        checks=0;
        for(var style:List.of(InterchangeLayout.Style.SPUI,InterchangeLayout.Style.DIAMOND))for(int lanes:new int[]{2,4,8})for(boolean mirror:new boolean[]{false,true})template(style,lanes,mirror,lanes==8);
        for(var style:List.of(InterchangeLayout.Style.SPUI,InterchangeLayout.Style.DIAMOND))template(style,4,true,true,CrossSection.RoadClass.ORDINARY);
        slowRouteMatrix();
        for(int count=0;count<=3;count++){existing(count,false,false);existing(count,true,true);}
        newlyCreatedCrossingReplansOnlyItsCollidingPier();
        groundLandingHasNoDoubleSlab();
        translatedExistingMouthsStayContiguous();
        return checks;
    }
    public static void main(String[] args){System.out.println("Diamond layout checks="+run());}
    private DiamondLayoutVerification(){}
}
