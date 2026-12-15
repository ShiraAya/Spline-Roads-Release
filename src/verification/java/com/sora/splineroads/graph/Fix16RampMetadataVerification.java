package com.sora.splineroads.graph;

import com.sora.splineroads.editor.GraphStorage;
import com.sora.splineroads.editor.NodeEditDraft;
import java.util.*;

/** Authored mode ownership must survive the actual subdivision and storage pipeline. */
public final class Fix16RampMetadataVerification {
    private static int checks;
    private static long sequence;
    private static final UUID OWNER=new UUID(0,161609);
    private static UUID id(){return new UUID(161609,++sequence);}
    private static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private static RoadGraph.Segment road(Point3 a,Point3 b,RampOptions options){
        var start=new RoadGraph.Node(id(),a);var end=new RoadGraph.Node(id(),b);var c=RoadCurve.line(a,b);
        var edge=new RoadGraph.Edge(id(),OWNER,start.id(),end.id(),c.out(),c.in(),RampOptions.standardSection(),5,RoadGraph.Structure.GROUND);
        return new RoadGraph.Segment(start,end,edge.withRampOptions(options));
    }
    private static void preserved(RoadGraph.Segment road,RampOptions expected,String operation){
        check(Objects.equals(road.edge().rampOptions(),expected),operation+" lost or changed authored ramp modes");
        var saved=GraphStorage.writeSegment(road);
        check(saved.contains("RampDefinition")== (expected!=null),operation+" invented or omitted a stored ramp definition");
        check(Objects.equals(GraphStorage.readSegment(saved).edge().rampOptions(),expected),operation+" lost modes after storage roundtrip");
    }
    private static void preserved(List<RoadGraph.Segment> pieces,RampOptions expected,String operation){
        check(pieces.size()>1,operation+" fixture did not exercise subdivision");
        for(var piece:pieces)preserved(piece,expected,operation);
    }
    private static RoadForm form(RoadGraph.Segment source){
        var rows=source.ribbon().stations().stream().map(s->new RoadForm.Row(s.center().sub(source.start().position()),
                s.rightX(),s.rightZ(),source.edge().profile().width()*s.widthScale())).toList();
        return new RoadForm(source.edge().alignment(),RoadForm.Kind.ACCESS_LINK,rows,List.of());
    }
    private static void transformations(RampOptions options){
        var source=road(new Point3(0,64,0),new Point3(140,68,0),options);var edge=source.edge();
        var moved=source.end().moved(new Point3(140,70,5));
        preserved(source.reshaped(source.start(),moved,edge.out(),edge.in().add(new Point3(0,2,5))),options,"reshaped");
        var nodeEdit=new NodeEditDraft.Edit(edge.id(),0,source.start().position(),moved.position(),edge.out(),edge.in().add(new Point3(0,2,5)));
        preserved(NodeEditDraft.apply(source,nodeEdit),options,"node edit apply");
        var section=edge.profile().withSpeedLimit(70);
        var copies=List.of(edge.withProfile(section),edge.withStructure(RoadGraph.Structure.ELEVATED),edge.withAlignment(id()),
                edge.withPaintPhase(12),edge.withForm(form(source)),edge.withSupports(BridgePiers.Layout.UNPLANNED),
                edge.withExcavation(RoadCut.Layout.NONE),edge.withTapers(List.of()));
        for(var copy:copies)preserved(new RoadGraph.Segment(source.start(),source.end(),copy),options,"edge property copy");
        preserved(RoadJunctions.workSections(source,29,true),options,"cubic work sections");
        preserved(RoadJunctions.splitAtMeters(source,23,87),options,"cubic station cuts");
        var surveyed=new RoadGraph.Segment(source.start(),source.end(),edge.withForm(form(source)));
        preserved(RoadJunctions.workSections(surveyed,29,true),options,"surveyed work sections");
        preserved(RoadJunctions.splitAtMeters(surveyed,23,87),options,"surveyed station cuts");
        var arc=CircularRoute.through(source.start().position(),new Point3(70,66,35),source.end().position());
        preserved(CircularRoute.segments(source,arc),options,"circular route");
        check(source.edge()==edge&&Objects.equals(edge.rampOptions(),options),"copy pipeline mutated the source road");
    }
    private static void connectedRamp(){
        var hostOptions=new RampOptions(RampOptions.Exit.AUXILIARY,RampOptions.Entry.DIRECT,RampOptions.Connection.DIRECTIONAL);
        var a=road(new Point3(-160,64,0),new Point3(160,64,0),hostOptions);
        var b=road(new Point3(100,64,-70),new Point3(100,64,250),null);
        var from=new LaneJunctions.Target(a,LaneTapers.lanes(a.edge().profile()).get(0),.5,0,0);
        var to=new LaneJunctions.Target(b,LaneTapers.lanes(b.edge().profile()).get(0),.5,0,0);
        var options=RampOptions.DEFAULT;
        var p=a.ribbon().station(a.ribbon().length()*.5).at(from.lane().center());
        var q=b.ribbon().station(b.ribbon().length()*.5).at(to.lane().center());
        var draft=RampSections.moveEndpoints(road(p,q,options),from,to,options);
        var route=RampRouting.fitClearance(draft,from,to,List.of(),options,
                (point,radius,y)->new RampRouting.Clearance(-64,320,Double.NEGATIVE_INFINITY,true,List.of()),List.of(a,b)).segments();
        check(!route.isEmpty(),"fitted route is empty");
        for(var piece:route)preserved(piece,options,"fitted branch");
        var pickA=RampSections.choice(new LaneJunctions.Choice(a.edge().id(),from.lane().id(),0,0,a.edge().alignment()),a,options,true,draft.edge().profile());
        var pickB=RampSections.choice(new LaneJunctions.Choice(b.edge().id(),to.lane().id(),0,0,b.edge().alignment()),b,options,false,draft.edge().profile());
        var state=new LinkedHashMap<UUID,RoadGraph.Segment>();state.put(a.edge().id(),a);state.put(b.edge().id(),b);
        for(int i=0;i<route.size();i++){
            var edit=RoadJunctions.connect(route.get(i),state.values(),i==0,i+1==route.size(),pickA,pickB,false,options,route);
            for(var old:edit.before())state.remove(old.edge().id());for(var next:edit.after())state.put(next.edge().id(),next);
        }
        int branches=0,hosts=0;
        for(var piece:state.values()){
            var alignment=piece.edge().alignment();
            if(alignment.equals(draft.edge().alignment())){preserved(piece,options,"connected branch");branches++;}
            else if(alignment.equals(a.edge().alignment())){preserved(piece,hostOptions,"split ramp host");hosts++;}
            else preserved(piece,null,"split host with unknown origin");
        }
        check(branches==route.size(),"connection lost a branch piece");
        check(hosts>1,"connection did not split the existing ramp host");
    }
    public static int run(){
        checks=0;sequence=0;
        for(var exit:RampOptions.Exit.values())for(var entry:RampOptions.Entry.values())for(var connection:RampOptions.Connection.values()){
            var options=new RampOptions(exit,entry,connection);
            preserved(road(new Point3(0,64,0),new Point3(100,64,0),options),options,"48-mode storage");
        }
        transformations(null);
        transformations(new RampOptions(RampOptions.Exit.KEEP_LANE,RampOptions.Entry.DIRECT,RampOptions.Connection.NON_DIRECTIONAL));
        transformations(new RampOptions(RampOptions.Exit.AUXILIARY,RampOptions.Entry.DIRECT,RampOptions.Connection.LOOP));
        connectedRamp();
        System.out.println("Fix16RampMetadataVerification: "+checks+" checks passed (48 mode roundtrips, cubic/surveyed/arc splits, connected ramp host)");
        return checks;
    }
    public static void main(String[] args){run();}
    private Fix16RampMetadataVerification(){}
}
