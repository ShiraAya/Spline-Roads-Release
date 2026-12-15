package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.nbt.CompoundTag;

/** Ordinary channelized turns retain level bicycle crossings, while true ramp
 * crossings keep their continuous underpasses in preview and construction. */
public final class SlipTurnCycleVerification {
    private static final UUID OWNER=new UUID(0,6121002);
    private static int checks;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static GraphStorage store(){var tag=new CompoundTag();tag.putInt("Schema",1);return GraphStorage.read(tag);}
    private static CrossSection profile(boolean left){
        var source=StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"green").withLighting(StreetLights.Config.OFF);
        var bands=new ArrayList<CrossSection.Band>();
        bands.add(new CrossSection.Band("walk_l",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3,.15,"minecraft:stone"));
        bands.add(new CrossSection.Band("cycle_l",CrossSection.Kind.CYCLE,CrossSection.Flow.REVERSE,3,0,"splineroads:road/asphalt"));
        bands.addAll(source.bands());
        bands.add(new CrossSection.Band("cycle_r",CrossSection.Kind.CYCLE,CrossSection.Flow.FORWARD,3,0,"splineroads:road/asphalt"));
        bands.add(new CrossSection.Band("walk_r",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3,.15,"minecraft:stone"));
        var result=new CrossSection("slip_cycle",1,bands,false,Map.of(),CrossSection.RoadClass.ORDINARY).withLighting(StreetLights.Config.OFF);
        return left?StandardSections.mirror(result):result;
    }
    private static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,CrossSection profile){
        var line=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),OWNER,a.id(),b.id(),line.out(),line.in(),profile,5,RoadGraph.Structure.GROUND));
    }
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile){return road(new RoadGraph.Node(UUID.randomUUID(),a),new RoadGraph.Node(UUID.randomUUID(),b),profile);}
    private static void level(RoadGraph.Segment road,String context){
        check(road.edge().cycleSpans().isEmpty(),"ordinary turn generated a bicycle underpass: "+context);
        var path=road.ribbon();check(CycleUnderpass.openCuts(path,road.edge().profile()).isEmpty(),"ordinary turn generated bicycle excavation cavities: "+context);
        double x=-road.edge().profile().width()/2;
        for(var band:road.edge().profile().bands()){
            double middle=x+band.width()/2;x+=band.width();if(band.kind()!=CrossSection.Kind.CYCLE)continue;
            for(var row:path.stations())check(Math.abs(path.band(row,middle).at(middle).y()-64)<1e-6,"cycle floor moved below the authored street: "+context);
        }
    }
    private static void ordinaryIntersection(boolean left,boolean reverse){
        var p=profile(left);var center=new RoadGraph.Node(UUID.randomUUID(),new Point3(1200.25,64,-819.75));
        var originals=new ArrayList<RoadGraph.Segment>();
        for(var d:List.of(new Point3(180,0,0),new Point3(0,0,180),new Point3(-180,0,0),new Point3(0,0,-180))){
            var far=new RoadGraph.Node(UUID.randomUUID(),center.position().add(d));originals.add(road(reverse?far:center,reverse?center:far,p));
        }
        var hub=RoadJunctions.hub(center,originals);check(hub!=null,"ordinary crossroad fixture has no hub");
        var choices=SlipTurns.choices(hub,originals,left);check(choices.size()==4,"ordinary crossroad fixture has no four turn choices");
        for(int turn=0;turn<choices.size();turn++){
            var built=SlipTurns.plan(hub,originals,choices.get(turn),left,OWNER);
            check(built.stream().anyMatch(r->r.edge().profile().roadClass()==CrossSection.RoadClass.TURN_LANE),"fixture contains no actual independent turn");
            var store=store();
            try{
                for(var original:originals)store.graph.insert(store.graph.revision(),original);store.spatial.installAll(originals);
                var change=CyclePassagePlanner.plan(store,new EditHistory.Change(UUID.randomUUID(),originals,built));
                check(change.after().size()==built.size(),"ordinary turn replanned unrelated roads");
                for(var after:change.after())level(after,"left="+left+" reverse="+reverse+" turn="+turn);
            }finally{store.spatial.close();}
        }
        System.out.println("SLIP_CYCLE left="+left+" reverse="+reverse+" directions=4 planar=true excavationCavities=0");
    }
    private static void crossingRoles(boolean left){
        var p=profile(left);var original=road(new Point3(0,64,0),new Point3(320,64,0),p);
        var hosts=RoadJunctions.workSections(original,64);double x=-p.width()/2,cycle=0;
        for(var band:p.bands()){if(band.kind()==CrossSection.Kind.CYCLE&&band.direction()==CrossSection.Flow.FORWARD)cycle=x+band.width()/2;x+=band.width();}
        var branchProfile=RampOptions.standardSection().withLighting(StreetLights.Config.OFF);
        var raw=road(new Point3(126,64,cycle-5),new Point3(130,64,cycle+5),branchProfile);
        for(var type:List.of(CrossSection.RoadClass.TURN_LANE,CrossSection.RoadClass.RAMP,CrossSection.RoadClass.ORDINARY)){
            var section=new CrossSection("crossing_"+type,1,branchProfile.bands(),false,Map.of(),type).withLighting(StreetLights.Config.OFF);
            var edge=raw.edge().withProfile(section);if(type==CrossSection.RoadClass.ORDINARY)edge=edge.withRampOptions(RampOptions.DEFAULT);
            var branch=new RoadGraph.Segment(raw.start(),raw.end(),edge);var spans=CycleUnderpass.plan(hosts,List.of(branch),List.of());
            boolean separated=type!=CrossSection.RoadClass.TURN_LANE;
            check(spans.isEmpty()!=separated,"shared preview confused crossing role "+type+" left="+left);
            var store=store();
            try{
                for(var host:hosts)store.graph.insert(store.graph.revision(),host);store.spatial.installAll(hosts);
                var actual=CyclePassagePlanner.plan(store,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(branch)));
                var lowered=actual.after().stream().filter(r->!r.edge().cycleSpans().isEmpty()).toList();
                check(lowered.isEmpty()!=separated,"construction confused crossing role "+type+" left="+left);
                for(var road:lowered)check(road.edge().cycleSpans().equals(spans.get(road.edge().id())),"preview and construction cycle levels differ");
                if(separated)check(lowered.size()>1,"true-ramp underpass failed to span construction seams");
                else for(var host:hosts)level(host,"plain level crossing");
            }finally{store.spatial.close();}
        }
    }
    public static int run(){
        checks=0;for(boolean left:new boolean[]{false,true}){
            crossingRoles(left);for(boolean reverse:new boolean[]{false,true})ordinaryIntersection(left,reverse);
        }
        return checks;
    }
    public static void main(String[] args){System.out.println("Slip-turn cycle checks="+run());}
    private SlipTurnCycleVerification(){}
}
