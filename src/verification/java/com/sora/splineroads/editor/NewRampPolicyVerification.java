package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.nbt.*;

/** Exercise the real request/queue checks, including pre-upgrade drafts without a client preview. */
public final class NewRampPolicyVerification {
    private static int checks;
    private static void check(boolean passed,String message){
        checks++;if(!passed)throw new AssertionError(message);
    }
    private static void blocked(Runnable action){blocked(action,NewRampPolicy.REASON);}
    private static void blocked(Runnable action,String reason){
        try{action.run();throw new AssertionError("Unexpectedly accepted a restricted road");}
        catch(IllegalArgumentException e){check(reason.equals(e.getMessage()),"Wrong rejection: "+e);}
    }
    private static CrossSection add(CrossSection original,CrossSection.Kind kind,boolean left){
        var bands=new ArrayList<>(original.bands());
        var direction=kind==CrossSection.Kind.CYCLE?(left?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD):CrossSection.Flow.NONE;
        bands.add(left?0:bands.size(),new CrossSection.Band("custom",kind,direction,2,0,"splineroads:road/asphalt"));
        return new CrossSection(original.id(),1,bands,false,Map.of(),original.roadClass());
    }
    private static RoadGraph.Segment road(CrossSection profile,int z){
        var start=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,64,z));
        var end=new RoadGraph.Node(UUID.randomUUID(),new Point3(100,64,z));
        var curve=RoadCurve.line(start.position(),end.position());
        return new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),UUID.randomUUID(),start.id(),end.id(),
            curve.out(),curve.in(),profile,5,RoadGraph.Structure.AUTO));
    }
    private static GraphStorage reload(RoadGraph.Segment... roads){
        var data=new CompoundTag();data.putInt("Schema",1);data.putLong("Revision",1);
        var edges=new ListTag();for(var road:roads)edges.add(GraphStorage.writeSegment(road));
        data.put("Edges",edges);return GraphStorage.read(data);
    }
    private static CompoundTag edit(String op){
        var tag=new CompoundTag();tag.putString("Action","batchPrepare");tag.putString("Op",op);return tag;
    }
    private static ConstructionJobs.Job queued(RoadGraph.Segment... roads){
        return new ConstructionJobs.Job(UUID.randomUUID(),UUID.randomUUID(),List.of(roads),1);
    }
    private static void verify(CrossSection.Kind kind,boolean left){
        var host=road(add(CrossSection.TWO_LANE,kind,left),0);
        var plain=road(CrossSection.TWO_LANE,50);var allowed=road(RampOptions.standardSection(),100);
        var restricted=road(add(RampOptions.standardSection(),kind,left),150);
        var store=reload(host,plain,restricted);
        try{
            var graph=store.graph;
            check(host.equals(graph.segment(host.edge().id()))&&restricted.equals(graph.segment(restricted.edge().id())),
                "Reading an existing road or ramp changed its bands");
            var normal=GraphStorage.writeSegment(host);normal.putString("Action","prepare");
            check(EditorServer.inputProfile(normal).equals(host.edge().profile()),"Ordinary road was rejected");
            var fixed=GraphStorage.writeSegment(restricted);fixed.putString("Action","prepare");fixed.putString("RampExit","DROP_LANE");
            blocked(()->EditorServer.inputProfile(fixed));
            blocked(()->NewRampPolicy.requireCopy(List.of(restricted)));
            NewRampPolicy.requireCopy(List.of(host,plain,allowed));
            var input=edit("interchange");input.putString("Style","CLOVERLEAF");
            var selected=new ListTag();
            for(var segment:List.of(plain,host)){
                var row=new CompoundTag();row.putUUID("Id",segment.edge().id());
                row.putLong("Version",graph.versionOf(segment.edge().id()));selected.add(row);
            }
            input.put("Selected",selected);
            // Rejection must precede layout, permissions and world access.
            var interchange=queued(plain,host,allowed);interchange.removalCount=2;interchange.editRequest=input;
            for(var style:InterchangeLayout.Style.values()){
                input.putString("Style",style.name());
                if(style.supportsSlowRoads(false))interchange.requireCreationAllowed(graph);
                else{
                    blocked(()->EditorServer.changes(null,store,input),InterchangeLayout.SLOW_ROAD_HINT);
                    blocked(()->interchange.requireCreationAllowed(graph),InterchangeLayout.SLOW_ROAD_HINT);
                }
            }
            input.putString("Style","CLOVERLEAF");
            interchange.historyRecorded=true;interchange.requireCreationAllowed(graph);
            interchange.historyRecorded=false;interchange.applied=1;interchange.requireCreationAllowed(graph);
            var lane=new LaneJunctions.Choice(host.edge().id(),"forward",0,1,host.edge().alignment());
            var access=edit("drawnAccess");access.putUUID("Host",host.edge().id());access.putUUID("Target",plain.edge().id());
            GraphStorage.writeProfile(access,allowed.edge().profile());
            var link=queued(plain);link.editRequest=access;
            blocked(()->link.requireCreationAllowed(graph));
            NewRampPolicy.requireAccess(graph,CrossSection.TWO_LANE,access);
            var old=queued(allowed);old.startPick=lane;
            blocked(()->old.requireCreationAllowed(graph));
            old.startPick=null;old.endPick=lane;
            blocked(()->old.requireCreationAllowed(graph));
            old.endPick=null;old.requireCreationAllowed(graph);
            var open=TerminalSpec.free(plain.end().position());
            var draft=new FreeRampDraft(UUID.randomUUID(),open,TerminalSpec.free(allowed.end().position()),List.of(),
                allowed.edge().profile(),RoadGraph.Structure.AUTO,5,true,false);
            NewRampPolicy.requireDraft(graph,draft);
            blocked(()->NewRampPolicy.requireDraft(graph,draft.withProfile(restricted.edge().profile())));
            for(var terminal:List.of(
                new TerminalSpec(TerminalKind.FREE_NODE,null,null,0,"",0,TaperMode.AUXILIARY,32,14,host.end().position(),host.end().id()),
                new TerminalSpec(TerminalKind.LANE_TAPER,null,host.edge().alignment(),10,"forward",1,TaperMode.AUXILIARY,32,14,host.start().position(),null),
                new TerminalSpec(TerminalKind.SURFACE_JUNCTION,host.edge().id(),null,50,"forward",1,TaperMode.AUXILIARY,32,14,host.start().position(),null)
            )){
                for(var proposed:List.of(draft.withStartTerminal(terminal),draft.withEndTerminal(terminal))){
                    var free=edit("freeRamp");free.put("FreeRampDraft",FreeRampCodec.write(proposed));
                    blocked(()->EditorServer.changes(null,store,free));
                    var job=queued(allowed);job.editRequest=free;
                    blocked(()->job.requireCreationAllowed(graph));
                }
            }
            check(graph.revision()==1&&graph.edges().size()==3,"Rejected construction changed the graph");
        }finally{store.spatial.close();}
    }
    public static void main(String[] args){
        for(var kind:List.of(CrossSection.Kind.WALK,CrossSection.Kind.CYCLE))
            for(boolean left:new boolean[]{true,false})verify(kind,left);
        check(!NewRampPolicy.restricted(add(CrossSection.TWO_LANE,CrossSection.Kind.CURB,true)),"Curb misidentified as sidewalk");
        System.out.println("NewRampPolicyVerification: "+checks+" checks passed");
    }
    private NewRampPolicyVerification(){}
}
