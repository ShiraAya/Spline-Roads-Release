package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.nbt.CompoundTag;

/** The construction planner must see the complete cycle route while publishing
 * only the current work step, regardless of host/ramp construction order. */
public final class CyclePassageBatchVerification {
    private static final UUID OWNER=new UUID(0,6120901);
    private static int checks;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static GraphStorage store(){var tag=new CompoundTag();tag.putInt("Schema",1);return GraphStorage.read(tag);}
    private static CrossSection profile(){
        var motor=StandardSections.divided(4,CrossSection.RoadClass.ORDINARY,"yellow").withLighting(StreetLights.Config.OFF);
        var bands=new ArrayList<CrossSection.Band>();
        bands.add(new CrossSection.Band("cycle_left",CrossSection.Kind.CYCLE,CrossSection.Flow.REVERSE,3,0,"splineroads:road/asphalt"));
        bands.addAll(motor.bands());
        bands.add(new CrossSection.Band("cycle_right",CrossSection.Kind.CYCLE,CrossSection.Flow.FORWARD,3,0,"splineroads:road/asphalt"));
        return new CrossSection("cycle_batch",1,bands,false,Map.of(),CrossSection.RoadClass.ORDINARY);
    }
    private static RoadGraph.Segment road(Point3 p,Point3 q,CrossSection profile){
        var a=new RoadGraph.Node(UUID.randomUUID(),p);var b=new RoadGraph.Node(UUID.randomUUID(),q);var curve=RoadCurve.line(p,q);
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),OWNER,a.id(),b.id(),curve.out(),curve.in(),profile,5,RoadGraph.Structure.GROUND));
    }
    private static void apply(GraphStorage store,EditHistory.Change change){
        store.graph.replace(store.graph.revision(),change.before(),change.after(),OWNER);
        for(var road:change.before())store.spatial.remove(road.edge().id());store.spatial.installAll(change.after());
    }
    private static void scenario(int order,boolean reverse){
        var hostProfile=profile();if(reverse)hostProfile=StandardSections.mirror(hostProfile);
        var origin=new Point3(5180.25,64,1720.25);
        var original=road(origin,origin.add(new Point3(320,0,0)),hostProfile);
        var hosts=RoadJunctions.workSections(original,64);
        var rampProfile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("r1")).findFirst().orElseThrow().withLighting(StreetLights.Config.OFF);
        int side=reverse?-1:1;
        // Cross one actual 3 m cycle band near a host work seam. The underpass
        // approaches span several independently constructed 64 m work pieces.
        var branch=road(origin.add(new Point3(128,0,side*8.6)),origin.add(new Point3(160,0,side*26)),rampProfile);
        var all=new ArrayList<>(hosts);all.add(branch);
        var fullStore=store();var phased=store();
        try{
            if(order==0){
                // The regression is observable when a work piece is mistaken
                // for the whole route; an actual route endpoint must still fail.
                var isolated=store();boolean truncatedRejected=false;
                try{
                    isolated.graph.insert(0,branch);isolated.spatial.installAll(List.of(branch));
                    for(var host:hosts)try{CyclePassagePlanner.plan(isolated,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(host)));}
                    catch(IllegalArgumentException expected){if(expected.getMessage().contains("下穿覆盖道路端点"))truncatedRejected=true;else throw expected;}
                }finally{isolated.spatial.close();}
                check(truncatedRejected,"fixture no longer exercises the truncated-route failure");
                var atEnd=road(origin.add(new Point3(0,0,side*8.6)),origin.add(new Point3(32,0,side*26)),rampProfile);
                var invalid=new ArrayList<>(hosts);invalid.add(atEnd);boolean endRejected=false;
                try{CyclePassagePlanner.plan(fullStore,new EditHistory.Change(UUID.randomUUID(),List.of(),invalid),invalid,List.of());}
                catch(IllegalArgumentException expected){if(expected.getMessage().contains("下穿覆盖道路端点"))endRejected=true;else throw expected;}
                check(endRejected,"full-route context bypassed a genuine bicycle endpoint conflict");
            }
            fullStore.graph.insert(0,original);fullStore.spatial.installAll(List.of(original));
            phased.graph.insert(0,original);phased.spatial.installAll(List.of(original));
            var expected=CyclePassagePlanner.plan(fullStore,new EditHistory.Change(UUID.randomUUID(),List.of(original),all));
            var expectedById=new HashMap<UUID,RoadGraph.Segment>();for(var road:expected.after())expectedById.put(road.edge().id(),road);
            check(expected.after().stream().anyMatch(r->!r.edge().cycleSpans().isEmpty()),"fixture did not create an actual bicycle underpass");
            var remove=CyclePassagePlanner.plan(phased,new EditHistory.Change(UUID.randomUUID(),List.of(original),List.of()),all,List.of(original));
            check(remove.after().isEmpty(),"removing an old road prematurely published an unbuilt candidate");apply(phased,remove);
            var sequence=new ArrayList<>(all);
            if(order==1){sequence.remove(branch);sequence.add(0,branch);}
            if(order==2)Collections.shuffle(sequence,new Random(113));
            int completed=0;
            for(var road:sequence){
                var step=CyclePassagePlanner.plan(phased,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(road)),all,List.of());
                for(var changed:step.after())check(changed.edge().id().equals(road.edge().id())||phased.graph.segment(changed.edge().id())!=null,"cycle context leaked a future work section into this step");
                for(var old:step.before())check(old.equals(phased.graph.segment(old.edge().id())),"cycle step lost the authoritative undo copy");
                apply(phased,step);check(phased.graph.edges().size()==++completed,"cycle planning changed construction-step publication count");
            }
            int lowered=0,seams=0;
            for(var host:hosts){
                var actual=phased.graph.segment(host.edge().id());var reference=expectedById.get(host.edge().id());
                check(actual.edge().cycleSpans().equals(reference.edge().cycleSpans()),"staged cycle floors differ from complete-plan floors");
                for(var span:actual.edge().cycleSpans()){
                    var path=actual.ribbon();double from=Math.max(0,span.from()),to=Math.min(path.length(),span.to());if(to<=from)continue;
                    var row=path.station((from+to)/2);var floor=path.band(row,(span.left()+span.right())/2);
                    check(Math.abs(row.center().y()-floor.center().y()-span.drop())<1e-6,"saved staged cycle floor did not physically descend");lowered++;
                    check(Math.abs(floor.at(span.right()).distance(floor.at(span.left()))-3)<1e-6,"staged cycle underpass narrowed the original track");
                }
            }
            for(int i=1;i<hosts.size();i++){
                var a=phased.graph.segment(hosts.get(i-1).edge().id());var b=phased.graph.segment(hosts.get(i).edge().id());
                var pa=a.ribbon();var pb=b.ribbon();double x=-hostProfile.width()/2;
                for(var band:hostProfile.bands()){
                    double middle=x+band.width()/2;x+=band.width();if(band.kind()!=CrossSection.Kind.CYCLE)continue;
                    var first=pa.band(pa.station(pa.length()),middle).at(middle);var second=pb.band(pb.station(0),middle).at(middle);
                    check(first.distance(second)<1e-6,"cycle floor broke at a construction seam");seams++;
                }
            }
            check(lowered>0&&seams>0,"staged cycle geometry was not actually inspected");
            System.out.println("CYCLE_BATCH order="+order+" reversed="+reverse+" pieces="+all.size()+" loweredCores="+lowered+" cycleSeams="+seams+" futureReadOnly=true");
        }finally{fullStore.spatial.close();phased.spatial.close();}
    }
    public static int run(){checks=0;for(int order=0;order<3;order++)for(boolean reversed:new boolean[]{false,true})scenario(order,reversed);return checks;}
    public static void main(String[] args){System.out.println("Cycle passage batch checks="+run());}
    private CyclePassageBatchVerification(){}
}
