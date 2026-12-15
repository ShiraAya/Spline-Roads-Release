package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.gametest.framework.*;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class RailWorkCutMarkingTests {
    @GameTest(template="flat_plot")
    public static void bothRailwayApproachesSurviveConstructionCuts(GameTestHelper helper){
        verify();helper.succeed();
    }
    public static void verify(){
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,64,0));
        var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(128,64,0));
        var lanes=new ArrayList<CrossSection.Band>();
        for(var flow:List.of(CrossSection.Flow.REVERSE,CrossSection.Flow.FORWARD))
            for(int i=0;i<3;i++)lanes.add(new CrossSection.Band(flow.name()+i,CrossSection.Kind.MOTOR,flow,4,0,"minecraft:stone"));
        var profile=new CrossSection("qa_crossing_six",1,lanes);
        var c=RoadCurve.line(a.position(),b.position());
        var road=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),UUID.randomUUID(),a.id(),b.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.GROUND));
        var pieces=RoadJunctions.workSections(road,64);
        if(pieces.size()!=2)throw new AssertionError("Expected two real construction work pieces");
        // The first two intervals put the missing arrow on the preceding or following piece.
        // The third places an arrow center exactly at the seam; the fourth splits the crossing itself.
        for(var interval:List.of(new double[]{67.79,76.71},new double[]{51.29,60.21},new double[]{72.5,81.5},new double[]{62,66}))
            verifyInterval(pieces,interval[0],interval[1]);
        junctionInvalidation(new RoadGraph.Segment(a,b,road.edge().withProfile(CrossSection.TWO_LANE)));
    }
    private static void junctionInvalidation(RoadGraph.Segment main){
        var pieces=RoadJunctions.splitAtMeters(main,55,61,64);
        var index=new SpatialRoads();var crossing=pieces.get(3);
        for(var part:pieces){
            if(part==crossing){
                var window=new RailCrossings.Window(UUID.randomUUID(),3.79,12.71,part.start().position(),0,0,0);
                part=new RoadGraph.Segment(part.start(),part.end(),part.edge().withCrossings(List.of(window)));
            }
            index.install(part);
        }
        var owner=pieces.get(1);var seam=crossing.start();var group=main.edge().alignment();
        var end=new RoadGraph.Node(UUID.randomUUID(),seam.position().add(new Point3(0,0,40)));
        var curve=RoadCurve.line(seam.position(),end.position());
        var branch=new RoadGraph.Segment(seam,end,new RoadGraph.Edge(UUID.randomUUID(),main.edge().owner(),seam.id(),end.id(),curve.out(),curve.in(),CrossSection.TWO_LANE,5,RoadGraph.Structure.GROUND));
        if(arrows(index,owner)!=3)throw new AssertionError("Missing single incoming arrow");
        long before=index.railApproachVersion(group);
        index.install(branch);
        if(index.railApproachVersion(group)==before||arrows(index,owner)!=0)
            throw new AssertionError("Joining a branch failed to invalidate a remote approach");
        long opened=index.railApproachVersion(group);
        index.remove(branch.edge().id());
        if(index.railApproachVersion(group)==opened||arrows(index,owner)!=3)
            throw new AssertionError("Removing a branch did not restore the approach");
    }
    private static int arrows(SpatialRoads index,RoadGraph.Segment road){
        var path=index.ribbon(road.edge().id());
        return JunctionMarkings.railApproachArrows(road,path,index.railApproaches(road,path)).size();
    }
    private static void verifyInterval(List<RoadGraph.Segment> pieces,double from,double to){
        var index=new SpatialRoads();var peer=UUID.randomUUID();var installed=new ArrayList<RoadGraph.Segment>();
        for(var part:pieces){
            double offset=part.edge().paintPhase(),lo=Math.max(0,from-offset),hi=Math.min(part.ribbon().length(),to-offset);
            var windows=lo<hi?List.of(new RailCrossings.Window(peer,lo,hi,part.start().position(),0,0,0)):List.<RailCrossings.Window>of();
            var revised=new RoadGraph.Segment(part.start(),part.end(),part.edge().withCrossings(windows));
            var serialized=GraphStorage.writeSegment(revised);
            serialized.remove("StartCurveCut");serialized.remove("EndCurveCut"); // 3.0 saves also used deterministic work ports.
            var reloaded=GraphStorage.readSegment(serialized);index.install(reloaded);installed.add(reloaded);
        }
        int forward=0,reverse=0;
        for(var part:installed){
            var clip=index.ribbon(part.edge().id());var approaches=index.railApproaches(part,clip);
            var arrows=JunctionMarkings.railApproachArrows(part,clip,approaches);
            for(int i=0;i<arrows.size();i+=3){
                var stem=arrows.get(i);var tip=arrows.get(i+2);
                if(tip.a().x()>stem.a().x()){
                    if(tip.a().x()>=from)throw new AssertionError("Forward arrow extends into the crossing");
                    forward++;
                }else{
                    if(tip.a().x()<=to)throw new AssertionError("Reverse arrow extends into the crossing");
                    reverse++;
                }
            }
            var strips=RoadPaint.strips(part,part.ribbon(),clip,approaches.windows());
            for(var line:RoadPaint.lines(part.edge().profile())){
                var flow=RoadPaint.dividerFlow(part.edge().profile(),line.key());if(flow==CrossSection.Flow.NONE)continue;
                double beginning=flow==CrossSection.Flow.FORWARD?from-1.7-12:to+1.7;
                for(int k=0;k<120;k++){
                    double meter=beginning+.05+k*.1-part.edge().paintPhase();
                    if(meter<0||meter>clip.length())continue;
                    if(strips.stream().noneMatch(s->s.left()<line.x()&&s.right()>line.x()&&s.a().length()<=meter&&s.b().length()>=meter))
                        throw new AssertionError("Missing approach line at "+meter+" on "+flow);
                }
            }
        }
        if(forward!=3||reverse!=3)throw new AssertionError("Duplicate or missing arrows: "+forward+"/"+reverse);
        var first=installed.get(0);var last=installed.get(1);
        if(first.edge().crossings().isEmpty()){
            long version=index.renderStamp(first.edge().id());index.remove(last.edge().id());
            if(index.renderStamp(first.edge().id())==version||!index.railApproaches(first,index.ribbon(first.edge().id())).windows().isEmpty())
                throw new AssertionError("Removing the crossing did not invalidate the neighboring approach");
        }
    }
    private RailWorkCutMarkingTests(){}
}

