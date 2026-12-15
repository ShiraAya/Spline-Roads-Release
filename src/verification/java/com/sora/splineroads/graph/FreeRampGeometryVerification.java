package com.sora.splineroads.graph;

import java.util.*;

/** Independent behavioural checks for authored routes, terminal contracts and vertical clearance. */
public final class FreeRampGeometryVerification {
    private static int checks;
    private static final UUID OWNER=new UUID(41,7);
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static CrossSection section(CrossSection.RoadClass type,int count,boolean reverse){
        var bands=new ArrayList<CrossSection.Band>();for(int i=0;i<count;i++)bands.add(new CrossSection.Band("lane"+i,CrossSection.Kind.MOTOR,reverse?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt"));
        return new CrossSection("freeform_test_"+type+count+reverse,1,bands,false,Map.of(),type);
    }
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection section){
        var from=new RoadGraph.Node(UUID.randomUUID(),a);var to=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);
        var edge=new RoadGraph.Edge(UUID.randomUUID(),OWNER,from.id(),to.id(),c.out(),c.in(),section,5,RoadGraph.Structure.AUTO);
        return new RoadGraph.Segment(from,to,edge);
    }
    private static RoadGraph graph(RoadGraph.Segment... roads){return RoadGraph.restore(roads.length,List.of(roads));}
    private static TerminalSpec terminal(TerminalKind kind,RoadGraph.Segment host,double local,String lane,TaperMode mode){
        return new TerminalSpec(kind,host.edge().id(),host.edge().alignment(),host.edge().paintPhase()+local,lane,1,mode,32,14,host.ribbon().station(local).center(),null);
    }
    private static FreeRampDraft draft(TerminalSpec a,TerminalSpec b,List<RampWaypoint> points,boolean auto){
        return new FreeRampDraft(UUID.randomUUID(),a,b,points,section(CrossSection.RoadClass.RAMP,1,false),RoadGraph.Structure.AUTO,5,auto,false);
    }
    private static double norm(Point3 p){return Math.sqrt(p.x()*p.x()+p.y()*p.y()+p.z()*p.z());}
    private static double dot(Point3 a,Point3 b){return (a.x()*b.x()+a.y()*b.y()+a.z()*b.z())/(norm(a)*norm(b));}
    private static double yNearX(List<RoadCurve> curves,double x){double error=Double.POSITIVE_INFINITY,y=0;for(var c:curves)for(int i=0;i<=100;i++){var p=c.at(i/100.);if(Math.abs(p.x()-x)<error){error=Math.abs(p.x()-x);y=p.y();}}return y;}
    private static void smooth(List<RoadCurve> curves){for(int i=1;i<curves.size();i++){var a=curves.get(i-1);var b=curves.get(i);check(a.end().distance(b.start())<1e-8,"chain seam disconnected");check(dot(a.tangent(1),b.tangent(0))>1-1e-7,"route tangents lose G1 at seam "+i);}}
    private static void shortContinuation(){
        var source=road(new Point3(-60,64,0),new Point3(0,64,0),section(CrossSection.RoadClass.RAMP,1,false));
        var start=new TerminalSpec(TerminalKind.FREE_NODE,null,null,0,"lane0",1,TaperMode.AUXILIARY,32,14,
            source.end().position(),source.end().id());
        var waypoint=new RampWaypoint(new Point3(15,64,-2.5));
        for(var height:List.of(.55,12.)){
            var target=road(new Point3(-80,64+height,-12),new Point3(160,64+height,-12),
                section(CrossSection.RoadClass.ORDINARY,2,false));
            var end=terminal(TerminalKind.LANE_TAPER,target,110,"lane1",TaperMode.AUXILIARY);
            var input=draft(start,end,List.of(waypoint),true);
            var network=graph(source,target);
            var result=FreeRampGeometry.solve(input,network);
            boolean steep=result.warnings().stream().anyMatch(w->w.message().contains("纵坡"));
            check(steep==(height>1),"Actual steepness lost or synthetic grade spike "+result.issues());
            if(height>1)continue;
            check(result.valid(),"Legal continuation rejected: "+result.errors());
            smooth(result.curves());
            for(var curve:result.curves())for(int i=0;i<=20;i++)
                check(curve.tangent(i/20.).x()>0,"Nose doubles back through the authored point");
            check(!com.sora.splineroads.editor.FreeRampPlanner.plan(network,OWNER,input).after().isEmpty(),"No continuation plan");
            var crossing=road(new Point3(15,64,-8),new Point3(15,64,10),section(CrossSection.RoadClass.ORDINARY,1,false));
            check(!FreeRampGeometry.solve(input.withAutoElevation(false),graph(source,target,crossing)).valid(),
                "An unrelated road was treated as part of the connecting mouth");
        }
    }
    private static void freeRoutes(){
        var empty=new RoadGraph();var a=TerminalSpec.free(new Point3(0,64,0));var b=TerminalSpec.free(new Point3(200,74,100));
        var points=List.of(new RampWaypoint(new Point3(60,69,45),ElevationMode.LOCKED_Y,1),new RampWaypoint(new Point3(140,100,20),ElevationMode.AUTO,.8));
        var input=draft(a,b,points,true);var solved=FreeRampGeometry.solve(input,empty);
        check(solved.valid(),"free route invalid "+solved.issues());check(solved.draft().waypoints().equals(input.waypoints()),"solver mutated authored intent");smooth(solved.curves());
        check(solved.curves().stream().anyMatch(c->c.end().distance(points.get(0).position())<1e-6),"locked waypoint was not visited exactly");
        var flat=draft(a,TerminalSpec.free(new Point3(200,64,100)),List.of(new RampWaypoint(new Point3(60,150,45))),true);
        var plane=FreeRampGeometry.solve(flat,empty);for(var c:plane.curves())for(var p:c.samples(.01))check(Math.abs(p.y()-64)<1e-7,"AUTO inherited an old cached height");
        var locked=FreeRampGeometry.solve(flat.withWaypoints(List.of(new RampWaypoint(new Point3(60,90,45),ElevationMode.LOCKED_Y,1))),empty);
        check(locked.curves().stream().anyMatch(c->Math.abs(c.end().y()-90)<1e-7),"manual height was ignored");
        var deleted=FreeRampGeometry.solve(flat.withWaypoints(List.of()),empty);for(var c:deleted.curves())check(c.start().y()==64&&c.end().y()==64,"deleted waypoint left a phantom hump");
        var relative=FreeRampGeometry.solve(draft(a,b,List.of(new RampWaypoint(new Point3(100,3,50),ElevationMode.RELATIVE,1)),true),empty);
        check(relative.curves().stream().anyMatch(c->Math.abs(c.end().y()-72)<.02),"RELATIVE is not offset from endpoint baseline");
        check(Math.abs(FreeRampGeometry.baselineAt(draft(a,b,List.of(),true),new Point3(100,0,50),empty)-69)<.03,"relative UI baseline mismatch");
        var steep=FreeRampGeometry.solve(draft(a,TerminalSpec.free(new Point3(20,100,0)),List.of(),true),empty);
        check(steep.valid()&&!steep.warnings().isEmpty(),"steep creative road was blocked instead of warned");
    }
    private static double peakGrade(List<RoadCurve> curves){
        double peak=0;for(var c:curves)for(int i=0;i<=80;i++){var v=c.tangent(i/80.);peak=Math.max(peak,Math.abs(v.y())/Math.max(1e-7,Math.hypot(v.x(),v.z())));}return peak;
    }
    private static void shortStackedTransitions(){
        var upper=road(new Point3(-150,66,0),new Point3(350,66,0),section(CrossSection.RoadClass.HIGHWAY,3,false));
        var lower=road(new Point3(-150,56,0),new Point3(350,56,0),section(CrossSection.RoadClass.HIGHWAY,3,false));
        var g=graph(upper,lower);
        var input=draft(terminal(TerminalKind.LANE_TAPER,upper,150,"lane2",TaperMode.AUXILIARY),terminal(TerminalKind.LANE_TAPER,lower,250,"lane2",TaperMode.AUXILIARY),List.of(),true);
        var solved=FreeRampGeometry.solve(input,g);
        check(solved.valid(),"stacked straight roads must have a smooth outside transition: "+solved.issues());
        check(solved.guardStart()+solved.guardEnd()<95,"stacked protection leaves space for vertical transition");
        check(peakGrade(solved.curves())<.6,"stacked transition became a vertical cliff");smooth(solved.curves());
        var preview=FreeRampGeometry.preview(input,g);check(!preview.curves().isEmpty()&&peakGrade(preview.curves())<.6,"fast pointer preview must remain continuous between stacked roads");
        var locked=input.withWaypoints(List.of(new RampWaypoint(new Point3(50,61,0),ElevationMode.LOCKED_Y,1)));
        var blocked=FreeRampGeometry.solve(locked,g);
        check(!blocked.valid(),"real overlap through the two carriageways must remain blocking");
        check(peakGrade(blocked.curves())<10,"invalid geometry still must not draw a discontinuous 500000-percent cliff");
        // Optional protection is shortened when the actual road contact is already clear.
        var free=draft(terminal(TerminalKind.LANE_TAPER,upper,150,"lane2",TaperMode.AUXILIARY),TerminalSpec.free(new Point3(100,60,60)),List.of(new RampWaypoint(new Point3(20,65,25),ElevationMode.LOCKED_Y,1)),true);
        var flexible=FreeRampGeometry.solve(free,graph(upper));
        check(flexible.valid(),"an external locked point may shorten optional level protection: "+flexible.issues());
        var pointer=FreeRampGeometry.preview(free,graph(upper));check(pointer.curves().stream().anyMatch(c->c.end().distance(free.waypoints().get(0).position())<1e-6),"fast preview must move the authored point in the same call");
    }
    private static void terminalDirections(){
        for(boolean reverse:new boolean[]{false,true})for(boolean flow:new boolean[]{false,true}){
            var host=road(new Point3(-200,64,0),new Point3(400,76,0),section(CrossSection.RoadClass.HIGHWAY,3,reverse));var graph=graph(host);
            var selected=reverse?"lane0":"lane2";var spec=terminal(TerminalKind.LANE_TAPER,host,200,selected,TaperMode.AUXILIARY);
            var resolved=FreeRampGeometry.resolve(spec,graph,flow,section(CrossSection.RoadClass.RAMP,1,false),true);
            check(resolved.tangent().x()*(reverse?-1:1)*(flow?-1:1)>0,"host/reverseFlow derivative sign incorrect");
            double expected=(reverse?-1:1)*8;check(Math.abs(resolved.position().z()-expected)<.001,"auxiliary mount not outside chosen traffic side");
            var to=terminal(TerminalKind.LANE_TAPER,host,400,selected,TaperMode.LANE_DROP);
            var end=FreeRampGeometry.resolve(to,graph,flow,section(CrossSection.RoadClass.RAMP,1,false),false);
            check(dot(resolved.tangent(),end.tangent())>.999999,"arrival derivative was inverted");
        }
        var host=road(new Point3(0,64,0),new Point3(300,64,0),section(CrossSection.RoadClass.HIGHWAY,3,false));var split=RoadJunctions.splitAt(host,.5);var g=RoadGraph.restore(split.size(),split);
        var old=terminal(TerminalKind.LANE_TAPER,host,230,"lane2",TaperMode.LANE_DROP);
        var endpoint=FreeRampGeometry.resolve(old,g,false,section(CrossSection.RoadClass.RAMP,2,false),true);
        check(Math.abs(endpoint.position().x()-230)<.01,"global station moved after host split");check(Math.abs(endpoint.position().z()-2)<.01,"two-lane drop is not centred on two original lanes");
        var slide=FreeRampGeometry.moveTerminal(old,new Point3(80,64,4),g);check(Math.abs(slide.hostStation()-80)<.01,"slider did not cross segment seam");
        var ramp=road(new Point3(0,64,20),new Point3(200,64,20),section(CrossSection.RoadClass.RAMP,1,false));
        var fork=FreeRampGeometry.resolve(terminal(TerminalKind.RAMP_FORK,ramp,80,"lane0",TaperMode.AUXILIARY),graph(ramp),false,section(CrossSection.RoadClass.RAMP,1,false),true);
        check(Math.abs(fork.position().z()-20)<.001,"one-lane fork departure must share original lane");
        var hit=new RoadSnapping.Hit(ramp.end().position(),ramp.curve().tangent(1),ramp.end().id(),RoadSnapping.Mode.NODE,0,ramp.edge().id(),"",0);
        check(FreeRampGeometry.infer(hit,hit.point(),null,graph(ramp)).kind()==TerminalKind.FREE_NODE,"open ramp port was misclassified as fork");
    }
    private static void asymmetricAuxiliary(){
        var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("r2_shoulder")).findFirst().orElseThrow();
        var host=road(new Point3(-100,64,0),new Point3(400,64,0),section(CrossSection.RoadClass.HIGHWAY,3,false));var g=graph(host);
        var terminal=terminal(TerminalKind.LANE_TAPER,host,100,"lane2",TaperMode.AUXILIARY);
        for(boolean reverse:new boolean[]{false,true}){
            var end=FreeRampGeometry.resolve(terminal,g,reverse,profile,true);check(Math.abs(end.position().z()-(reverse?8.5:11.5))<1e-7,"asymmetric auxiliary road centre is misplaced");
            var right=end.tangent().left();var motor=LaneTapers.lanes(profile);double low=Double.POSITIVE_INFINITY,high=Double.NEGATIVE_INFINITY;
            for(var lane:motor)for(double edge:new double[]{lane.center()-lane.width()/2,lane.center()+lane.width()/2}){double z=end.position().add(right.mul(edge)).z();low=Math.min(low,z);high=Math.max(high,z);}
            check(Math.abs(low-6)<1e-7&&Math.abs(high-14)<1e-7,"asymmetric emergency shoulder displaced actual motor pavement");
        }
        var input=new FreeRampDraft(UUID.randomUUID(),terminal,TerminalSpec.free(new Point3(250,74,100)),List.of(new RampWaypoint(new Point3(120,68,40))),profile,RoadGraph.Structure.AUTO,5,true,false);
        var solved=FreeRampGeometry.solve(input,g);check(solved.valid(),"asymmetric auxiliary route rejected "+solved.issues());
        // A submillimetre surface approximation can exceed the old ownership
        // heuristic even though an explicit freeform mouth is still coplanar.
        var legacy=road(new Point3(0,64.0002,0),new Point3(60,64.0002,2),section(CrossSection.RoadClass.RAMP,2,false));
        var inner=new LaneJunctions.Target(host,LaneTapers.lanes(host.edge().profile()).get(1),.2,0,0);
        check(!LaneTransfers.plan(List.of(legacy),inner,false,List.of(host)).isEmpty(),"legacy ownership regression fixture has no overlap");
        var branch=new RoadGraph.Segment(legacy.start(),legacy.end(),legacy.edge().withFreeRamp(solved.draft()));
        check(LaneTransfers.plan(List.of(branch),inner,false,List.of(host)).isEmpty(),"freeform lane ownership fell back to legacy height heuristics");
    }
    private static void delayedGrade(){
        var host=road(new Point3(-200,60,0),new Point3(400,72,0),section(CrossSection.RoadClass.HIGHWAY,3,false));var g=graph(host);
        var from=terminal(TerminalKind.LANE_TAPER,host,200*Math.sqrt(1.0004),"lane2",TaperMode.AUXILIARY);
        var input=draft(from,TerminalSpec.free(new Point3(230,82,120)),List.of(new RampWaypoint(new Point3(90,65,35))),true);
        var solved=FreeRampGeometry.solve(input,g);check(solved.valid(),"sloped host route invalid "+solved.issues());check(solved.guardStart()>=14,"nose guard shortened");
        double length=0;for(var c:solved.curves()){
            var samples=c.samples(.005);for(int i=0;i<samples.size();i++){if(i>0)length+=Math.hypot(samples.get(i).x()-samples.get(i-1).x(),samples.get(i).z()-samples.get(i-1).z());if(length<=solved.guardStart()-.05)check(Math.abs(samples.get(i).y()-(64+.02*samples.get(i).x()))<1e-3,"nose protection failed on sloped host");}
        }
        double phase=0,planar=0;
        for(var c:solved.curves()){
            var first=new RoadGraph.Node(UUID.randomUUID(),c.start());var last=new RoadGraph.Node(UUID.randomUUID(),c.end());
            var edge=new RoadGraph.Edge(UUID.randomUUID(),OWNER,first.id(),last.id(),c.out(),c.in(),input.profile(),5).withPaintPhase(phase).withFreeRamp(solved.draft());
            var ribbon=new RoadGraph.Segment(first,last,edge).ribbon();var prev=ribbon.stations().get(0).center();
            for(var row:ribbon.stations()){planar+=Math.hypot(row.center().x()-prev.x(),row.center().z()-prev.z());prev=row.center();if(planar<solved.guardStart()-.08)for(double lateral:new double[]{-2,-1,0,1,2}){var p=row.at(lateral);check(Math.abs(p.y()-(64+.02*p.x()))<1e-3,"full ribbon cross-section leaves sloped host plane");}}
            phase+=ribbon.length();
        }
        smooth(solved.curves());
        var tooClose=input.withWaypoints(List.of(new RampWaypoint(new Point3(3,90,7),ElevationMode.LOCKED_Y,1)));
        check(!FreeRampGeometry.solve(tooClose,g).valid(),"locked point may not tear common nose surface");
    }
    private static void curvedGrade(){
        var from=new RoadGraph.Node(UUID.randomUUID(),new Point3(-200,60,0));var to=new RoadGraph.Node(UUID.randomUUID(),new Point3(300,70,80));
        var host=new RoadGraph.Segment(from,to,new RoadGraph.Edge(UUID.randomUUID(),OWNER,from.id(),to.id(),new Point3(-100,63,-80),new Point3(100,69,-30),section(CrossSection.RoadClass.HIGHWAY,3,false),5));
        var g=graph(host);double station=Gantries.project(host.ribbon(),host.curve().at(.45));
        var terminal=terminal(TerminalKind.LANE_TAPER,host,station,"lane2",TaperMode.LANE_DROP);
        var input=draft(terminal,TerminalSpec.free(new Point3(260,84,220)),List.of(new RampWaypoint(new Point3(160,80,120))),true);
        var solved=FreeRampGeometry.solve(input,g);check(solved.valid(),"curved graded host route invalid "+solved.issues());
        var faces=RoadEnvelope.decks(host.ribbon(),host.edge().profile(),5);double phase=0,planar=0,maxError=0;int contacts=0;
        for(var c:solved.curves()){
            var first=new RoadGraph.Node(UUID.randomUUID(),c.start());var last=new RoadGraph.Node(UUID.randomUUID(),c.end());
            var edge=new RoadGraph.Edge(UUID.randomUUID(),OWNER,first.id(),last.id(),c.out(),c.in(),input.profile(),5).withPaintPhase(phase).withFreeRamp(solved.draft());
            var ribbon=new RoadGraph.Segment(first,last,edge).ribbon();var previous=ribbon.stations().get(0).center();
            for(var row:ribbon.stations()){
                planar+=Math.hypot(row.center().x()-previous.x(),row.center().z()-previous.z());previous=row.center();
                if(planar>solved.guardStart())continue;
                for(double lateral:new double[]{-2,-1,0,1,2}){var point=row.at(lateral);for(var face:faces)if(face.containsXZ(point)){maxError=Math.max(maxError,Math.abs(point.y()-face.yAt(point)));contacts++;break;}}
            }
            phase+=ribbon.length();
        }
        check(contacts>10,"curved guard fixture did not sample shared pavement");
        check(maxError<1e-3,"curved graded host shared ribbon differs from actual host triangles by "+maxError);
    }
    private static void clearance(){
        var first=road(new Point3(0,64,-50),new Point3(0,64,50),section(CrossSection.RoadClass.HIGHWAY,2,false));
        var second=road(new Point3(200,70,-50),new Point3(200,70,50),section(CrossSection.RoadClass.HIGHWAY,2,false));var g=graph(first,second);
        var input=draft(TerminalSpec.free(new Point3(-150,64,0)),TerminalSpec.free(new Point3(350,64,0)),List.of(new RampWaypoint(new Point3(200,64,0),ElevationMode.LOCKED_Y,1)),true);
        var solved=FreeRampGeometry.solve(input,g);check(solved.valid(),"mixed crossing solve failed "+solved.issues());
        check(yNearX(solved.curves(),0)>=69.35-.03,"first crossing lacks upper clearance: y="+yNearX(solved.curves(),0)+", issues="+solved.issues());check(yNearX(solved.curves(),200)<=64.65+.03,"second crossing did not stay below bridge");smooth(solved.curves());
        var narrowProfile=new CrossSection("narrow_host",1,List.of(new CrossSection.Band("thin",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,.2,0,"splineroads:road/asphalt")),false,Map.of(),CrossSection.RoadClass.ORDINARY);
        var narrow=road(new Point3(.317,64,-50),new Point3(.317,64,50),narrowProfile);
        var narrowDraft=draft(TerminalSpec.free(new Point3(-150,64,0)),TerminalSpec.free(new Point3(350,64,0)),List.of(),true);
        var swept=FreeRampGeometry.solve(narrowDraft,graph(narrow));check(swept.valid()&&yNearX(swept.curves(),.317)>=69.32,"swept scan missed a sub-sample narrow road");
        var off=FreeRampGeometry.solve(input.withAutoElevation(false),g);check(!off.valid(),"manual clearance conflict silently accepted");
        var bad=FreeRampGeometry.solve(input.withWaypoints(List.of(new RampWaypoint(new Point3(0,65,0),ElevationMode.LOCKED_Y,1))),g);
        check(!bad.valid(),"auto solver ignored impossible locked crossing height");check(bad.curves().stream().anyMatch(c->Math.abs(c.end().x())<1e-6&&Math.abs(c.end().y()-65)<1e-6),"auto solver changed locked crossing height");
    }
    public static void main(String[] args){
        checks=0;shortContinuation();shortStackedTransitions();freeRoutes();terminalDirections();asymmetricAuxiliary();delayedGrade();curvedGrade();clearance();
        var input=draft(TerminalSpec.free(new Point3(0,64,0)),TerminalSpec.free(new Point3(100,64,0)),List.of(),true);var road=road(input.startTerminal().freePosition(),input.endTerminal().freePosition(),input.profile());
        var e=road.edge().withFreeRamp(input);check(e.withStructure(RoadGraph.Structure.ELEVATED).freeRamp()==input,"structure copy lost intent");check(e.withPaintPhase(12).freeRamp()==input,"phase copy lost intent");check(e.withTapers(List.of()).freeRamp()==input,"taper copy lost intent");check(e.withForm(null).freeRamp()==input,"form copy lost intent");check(e.withRampOptions(null).freeRamp()==input,"legacy options copy lost intent");
        var updated=new RoadGraph.Segment(road.start(),road.end(),e);for(var part:RoadJunctions.splitAt(updated,.4))check(part.edge().freeRamp()==input,"split lost authoritative draft");
        System.out.println("PASS freeform geometry: G1, delayed grade, flow, mixed crossings, locked/relative heights, station edits, metadata; checks="+checks);
    }
}
