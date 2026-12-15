package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.nbt.CompoundTag;

/** Compare the complete planner with its pre-memo ordered snapshot. These
 * timings isolate repeated ribbon construction; both planners use the same
 * independently verified exact contact routine. No world or revision cache. */
public final class CyclePassageMemoVerification {
    private static final UUID OWNER=new UUID(0,6121009);
    private static int checks;
    private static volatile int consumed;
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private static GraphStorage store(){var tag=new CompoundTag();tag.putInt("Schema",1);return GraphStorage.read(tag);}
    private static CrossSection profile(boolean slow,boolean left){
        var base=StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"green").withLighting(StreetLights.Config.OFF);
        if(!slow)return left?StandardSections.mirror(base):base;
        var bands=new ArrayList<CrossSection.Band>();
        bands.add(new CrossSection.Band("walk_left",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3,.15,"minecraft:smooth_stone"));
        bands.add(new CrossSection.Band("green_left",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,2.5,0,"minecraft:grass_block"));
        bands.add(new CrossSection.Band("cycle_left",CrossSection.Kind.CYCLE,CrossSection.Flow.REVERSE,3,0,"splineroads:road/asphalt"));
        bands.addAll(base.bands());
        bands.add(new CrossSection.Band("cycle_right",CrossSection.Kind.CYCLE,CrossSection.Flow.FORWARD,3,0,"splineroads:road/asphalt"));
        bands.add(new CrossSection.Band("green_right",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,2.5,0,"minecraft:grass_block"));
        bands.add(new CrossSection.Band("walk_right",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3,.15,"minecraft:smooth_stone"));
        var result=new CrossSection("memo_slow_six",1,bands,false,Map.of(),CrossSection.RoadClass.ORDINARY);
        return left?StandardSections.mirror(result):result;
    }
    private static List<RoadGraph.Segment> clover(boolean both,boolean left){
        var center=new Point3(60000.25,-47.75,22000.25);
        var source=InterchangeLayout.place(InterchangeLayout.Style.CLOVERLEAF,OWNER,center,-Math.PI/24,false,5,left);
        var ports=new ArrayList<>(source.ports());ports.sort(Comparator.comparingDouble(p->Math.atan2(p.position().z()-center.z(),p.position().x()-center.x())));
        var axes=new ArrayList<InterchangeEditor.Axis>();double ground=ports.stream().mapToDouble(p->p.position().y()).min().orElseThrow();
        for(var port:ports){
            var delta=port.position().sub(center);boolean upper=port.position().y()>ground+1;
            double yaw=upper?(delta.x()>0?0:Math.PI):Math.toRadians(delta.z()>0?75:255);
            var begin=new Point3(center.x(),ground+(upper?10:0),center.z());var end=begin.add(new Point3(Math.cos(yaw)*240,0,Math.sin(yaw)*240));
            var main=source.roads().stream().filter(r->!r.edge().laneConnector()&&(r.start().equals(port)||r.end().equals(port))).findFirst().orElseThrow();
            var path=main.ribbon();var tip=path.station(main.start().equals(port)?0:path.length());
            axes.add(new InterchangeEditor.Axis(RoadRibbon.fromPoints(List.of(begin,end)),profile(both||!upper,left),tip.widthScale()*main.edge().profile().width(),port.position()));
        }
        return InterchangeEditor.adapt(source,center,axes,false).roads();
    }
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile,boolean railway){
        var first=new RoadGraph.Node(UUID.randomUUID(),a);var last=new RoadGraph.Node(UUID.randomUUID(),b);var line=RoadCurve.line(a,b);
        var rail=railway?new RoadGraph.RailPath(List.of("memo_real_rail"),List.of(a,b)):RoadGraph.RailPath.NONE;
        return new RoadGraph.Segment(first,last,new RoadGraph.Edge(UUID.randomUUID(),OWNER,first.id(),last.id(),line.out(),line.in(),profile,5,RoadGraph.Structure.GROUND,rail));
    }
    private static EditHistory.Change same(GraphStorage live,EditHistory.Change change,List<RoadGraph.Segment> route,List<RoadGraph.Segment> removed){
        long revision=live.graph.revision();var before=live.graph.edges().stream().map(e->live.graph.segment(e.id())).toList();
        var expected=CyclePassageMemoOracle.plan(live,change,route,removed);var actual=CyclePassagePlanner.plan(live,change,route,removed);
        check(actual.equals(expected),"scoped memo changed the ordered before/after plan");
        check(live.graph.revision()==revision&&before.equals(live.graph.edges().stream().map(e->live.graph.segment(e.id())).toList()),"planning memo changed the live graph");
        return actual;
    }
    private static void roles(boolean reversed){
        var p=profile(true,reversed);var first=new Point3(0,64,0);var last=new Point3(320,64,0);
        var original=road(reversed?last:first,reversed?first:last,p,false);var hosts=RoadJunctions.workSections(original,64);
        double x=-p.width()/2,cycle=0;for(var band:p.bands()){if(band.kind()==CrossSection.Kind.CYCLE)cycle=x+band.width()/2;x+=band.width();}
        var rampBase=RampOptions.standardSection().withLighting(StreetLights.Config.OFF);
        for(var role:List.of(CrossSection.RoadClass.TURN_LANE,CrossSection.RoadClass.RAMP,CrossSection.RoadClass.ORDINARY))for(boolean withRail:new boolean[]{false,true}){
            var branchProfile=new CrossSection("memo_"+role,1,rampBase.bands(),false,Map.of(),role);
            var branch=road(new Point3(126,64,cycle-5),new Point3(130,64,cycle+5),branchProfile,false);
            if(role==CrossSection.RoadClass.ORDINARY)branch=new RoadGraph.Segment(branch.start(),branch.end(),branch.edge().withRampOptions(RampOptions.DEFAULT));
            var all=new ArrayList<>(hosts);all.add(branch);
            if(withRail){
                var railProfile=new CrossSection("memo_rail",1,rampBase.bands(),false,Map.of(),CrossSection.RoadClass.ORDINARY);
                all.add(road(new Point3(148,64,cycle-7),new Point3(152,64,cycle+7),railProfile,true));
            }
            var live=store();
            try{
                var change=new EditHistory.Change(UUID.randomUUID(),List.of(),all);var actual=same(live,change,all,List.of());
                boolean lowered=actual.after().stream().anyMatch(s->!s.edge().cycleSpans().isEmpty());
                // A railway does not start an underpass by itself. It only
                // extends an existing ramp passage into a safe continuous bed.
                check(lowered==(role!=CrossSection.RoadClass.TURN_LANE),"memo changed the at-grade versus grade-separated crossing rule");
                if(role==CrossSection.RoadClass.RAMP&&!withRail){
                    var built=actual.after();for(var s:built)live.graph.insert(live.graph.revision(),s);live.spatial.installAll(built);
                    var installed=live.graph.segment(branch.edge().id());var shifted=installed.reshaped(
                            new RoadGraph.Node(installed.start().id(),installed.start().position().add(new Point3(0,12,0))),
                            new RoadGraph.Node(installed.end().id(),installed.end().position().add(new Point3(0,12,0))),
                            installed.edge().out().add(new Point3(0,12,0)),installed.edge().in().add(new Point3(0,12,0)));
                    var moved=same(live,new EditHistory.Change(UUID.randomUUID(),List.of(installed),List.of(shifted)),List.of(),List.of());
                    check(moved.after().stream().allMatch(s->s.edge().cycleSpans().isEmpty()),"same-ID changed geometry reused a stale cycle underpass");
                }
            }finally{live.spatial.close();}
        }
    }
    private static void identity(){
        var p=profile(true,false);var road=road(new Point3(0,64,0),new Point3(320,64,0),p,false);
        double x=-p.width()/2,left=0,right=0;for(var band:p.bands()){if(band.kind()==CrossSection.Kind.CYCLE){left=x;right=x+band.width();}x+=band.width();}
        var lowered=new RoadGraph.Segment(road.start(),road.end(),road.edge().withCycleSpans(List.of(new CycleUnderpass.Span("cycle_right",left,right,50,100,180,230,5.1))));
        var geometry=new CycleUnderpass.PlanningGeometry();
        check(geometry.actual(road)==geometry.actual(road),"identical source ribbon was rebuilt");
        check(geometry.plain(road)==geometry.actual(road),"unlowered raw/plain ribbon was built twice");
        check(geometry.actual(lowered).equals(lowered.ribbon()),"actual cycle floor was stripped for a spatial query");
        check(geometry.plain(lowered).equals(road.ribbon()),"a previous cycle floor leaked into the plain fitting path");
        check(!geometry.actual(lowered).equals(geometry.plain(lowered)),"actual/plain memo entries aliased despite a real height difference");
        check(geometry.actual(lowered)==geometry.actual(lowered)&&geometry.plain(lowered)==geometry.plain(lowered),"lowered route geometry was rebuilt");
    }
    private static long measured(GraphStorage live,EditHistory.Change change,boolean memo){
        long start=System.nanoTime();var value=memo?CyclePassagePlanner.plan(live,change):CyclePassageMemoOracle.plan(live,change);
        consumed=value.after().size();return System.nanoTime()-start;
    }
    public static int run(){
        checks=0;identity();roles(false);roles(true);
        for(boolean both:new boolean[]{false,true})for(boolean left:new boolean[]{false,true}){
            var roads=clover(both,left);var live=store();var change=new EditHistory.Change(UUID.randomUUID(),List.of(),roads);
            try{
                var actual=same(live,change,List.of(),List.of());check(actual.after().stream().anyMatch(s->!s.edge().cycleSpans().isEmpty()),"real clover fixture has no lowered cycle floor");
                // A second complete call must start from the same authored
                // values; only geometry within that call may be reused.
                check(actual.equals(CyclePassagePlanner.plan(live,change)),"memo escaped its planning invocation");
                if(both&&!left){
                    for(int i=0;i<3;i++){measured(live,change,false);measured(live,change,true);}
                    var old=new long[7];var memo=new long[7];
                    for(int i=0;i<7;i++)if((i&1)==0){old[i]=measured(live,change,false);memo[i]=measured(live,change,true);}
                    else{memo[i]=measured(live,change,true);old[i]=measured(live,change,false);}
                    Arrays.sort(old);Arrays.sort(memo);
                    System.out.printf(Locale.ROOT,"CYCLE_PLAN_MEMO samples=7 warmups=3 roads=%d oldRibbonPlannerMedianMs=%.3f memoRibbonPlannerMedianMs=%.3f projectionRoutineShared=true%n",consumed,old[3]/1e6,memo[3]/1e6);
                }
                System.out.println("CYCLE_PLAN_MEMO_CASE clover=true bothSlow="+both+" leftTraffic="+left+" roads="+roads.size()+" orderedExact=true liveGraphUnchanged=true");
            }finally{live.spatial.close();}
        }
        System.out.println("CYCLE_PLAN_MEMO_PASS checks="+checks+" cloverCases=4 crossingRoleCases=12 sameIdReplacementCases=2 rawPlainSeparated=true");return checks;
    }
    public static void main(String[] args){run();}
    private CyclePassageMemoVerification(){}
}
