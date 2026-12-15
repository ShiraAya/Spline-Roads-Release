package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import io.netty.buffer.Unpooled;
import java.util.*;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.gametest.*;

/** Exercise the v1 consumer contract after restoring the graph and crossing the real NBT page boundary. */
@GameTestHolder("splineroads") @PrefixGameTestTemplate(false)
public final class UltraTurnAccessTests {
    private static final UUID OWNER=new UUID(100,1);
    private static final CrossSection TWO=CrossSection.TWO_LANE;
    private static final CrossSection FOUR=StandardSections.divided(4,CrossSection.RoadClass.ORDINARY,"yellow");
    private static final CrossSection RAIL=StandardSections.divided(4,CrossSection.RoadClass.ORDINARY,"rail");
    private static final CrossSection INBOUND=new CrossSection("o1_one",1,List.of(
        StandardSections.band("reverse",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4)));
    private static final List<Point3> ARMS=List.of(new Point3(64,0,0),new Point3(-64,0,0),
        new Point3(0,0,64),new Point3(0,0,-64));
    public static UUID edge(int site,int arm){return new UUID(site,1+arm);}
    public static UUID port(int site,int arm){return RoadGraph.Edge.port(edge(site,arm),true);}
    public static RoadGraph.TurnKey key(int site,int from,String lane,int to,String target){
        return new RoadGraph.TurnKey(port(site,from),lane,port(site,to),target);
    }
    public static RoadGraph.TurnKey key(int site,int from,int to){return key(site,from,"reverse",to,"forward");}
    // Viewed from +X, -X lies straight ahead, +Z is left and -Z is right.
    private static void add(ListTag edges,int site,CrossSection profile,boolean tee,Map<RoadGraph.TurnKey,Boolean> rules){
        add(edges,site,profile,tee,rules,false);
    }
    private static void add(ListTag edges,int site,CrossSection profile,boolean tee,Map<RoadGraph.TurnKey,Boolean> rules,boolean reverse){
        for(var road:arms(site,profile,tee,rules,reverse,OWNER,new Point3(192*site,64,0),64))
            edges.add(GraphStorage.writeSegment(road));
    }
    static List<RoadGraph.Segment> arms(int site,CrossSection profile,boolean tee,Map<RoadGraph.TurnKey,Boolean> rules,
            boolean reverse,UUID owner,Point3 center,double length){
        var node=new RoadGraph.Node(new UUID(site,0),center,rules,null,TrafficSignals.NONE,false);
        var result=new ArrayList<RoadGraph.Segment>();
        for(int i=0;i<4;i++){
            if(tee&&i==2)continue;
            var tip=new RoadGraph.Node(new UUID(site,11+i),node.position().add(ARMS.get(i).mul(length/64)));
            var a=reverse?tip:node;var b=reverse?node:tip;
            var curve=RoadCurve.line(a.position(),b.position());
            var section=profile==INBOUND&&i!=0?TWO:profile;
            var road=new RoadGraph.Edge(edge(site,i),owner,a.id(),b.id(),curve.out(),curve.in(),section,5,RoadGraph.Structure.GROUND);
            result.add(new RoadGraph.Segment(a,b,road));
        }
        return List.copyOf(result);
    }
    private static GraphStorage load(){
        var edges=new ListTag();
        add(edges,1,TWO,true,Map.of());                  // Circled straight + right approach.
        add(edges,2,TWO,false,Map.of());                 // Left shared with other movements.
        add(edges,3,TWO,false,Map.of(key(3,0,0),false)); // User closed the U-turn.
        add(edges,4,TWO,false,Map.of(key(4,0,2),false)); // User closed the left turn.
        add(edges,5,FOUR,false,Map.of());
        add(edges,6,FOUR,true,Map.of());                 // Existing dedicated U-turn lane.
        add(edges,7,RAIL,false,Map.of());
        add(edges,8,INBOUND,false,Map.of());             // Left is legal but this one-way arm cannot receive a return.
        add(edges,9,FOUR,false,Map.of(key(9,0,"lane_0",0,"lane_3"),true)); // Manually selected U-turn.
        add(edges,10,TWO,false,Map.of(),true);          // The hub is at the modeled end port.
        var data=new CompoundTag();data.putInt("Schema",1);data.putLong("Revision",1);data.put("Edges",edges);
        return GraphStorage.read(data);
    }
    private static boolean open(RoadAccess.Snapshot graph,RoadGraph.TurnKey key){
        return graph.turns().stream().anyMatch(t->t.enabled()&&t.key().equals(key));
    }
    private static long reversals(RoadAccess.Snapshot graph,int site){
        var port=port(site,0);
        return graph.turns().stream().filter(t->t.enabled()&&t.key().from().equals(port)&&t.key().to().equals(port)).count();
    }
    // Isolate the test from live player lists. Use the actual publisher, packet codec and receiver.
    private static List<?> publish(GraphStorage store)throws ReflectiveOperationException{
        var build=RoadAccess.class.getDeclaredMethod("rebuild",GraphStorage.class);build.setAccessible(true);
        build.invoke(store.access,store);
        var pages=RoadAccess.class.getDeclaredField("pages");pages.setAccessible(true);
        return (List<?>)pages.get(store.access);
    }
    @GameTest(template="flat_plot",batch="ultra_turn_access",timeoutTicks=400)
    public static void turnSnapshotMatchesRestoredGraph(GameTestHelper h){
        var store=load();var level=h.getLevel();
        try{
            var pages=publish(store);var previous=RoadAccess.snapshot(level);
            h.assertTrue(RoadAccess.VERSION==1&&pages.size()>1,"Test requires multiple v1 pages");
            for(int i=0;i<pages.size();i++){
                var wire=new FriendlyByteBuf(Unpooled.buffer());
                try{
                    wire.writeNbt((CompoundTag)pages.get(i));
                    RoadAccess.receive(level,Objects.requireNonNull(wire.readNbt()));
                }finally{wire.release();}
                if(i+1<pages.size())h.assertTrue(previous.equals(RoadAccess.snapshot(level)),"Partial navigation revision exposed");
            }
            var g=RoadAccess.snapshot(level).orElseThrow();
            var expected=new HashSet<RoadAccess.Turn>();
            for(var hub:store.spatial.hubs())for(var turn:hub.options())
                expected.add(new RoadAccess.Turn(hub.node().id(),turn.key(),turn.enabled()));
            h.assertTrue(g.turns().size()==expected.size()&&expected.equals(new HashSet<>(g.turns())),"Lost or duplicate lane rules");
            for(var turn:g.turns())if(turn.enabled()){
                var key=turn.key();
                var in=g.lanes().stream().filter(l->l.to().equals(turn.node())&&l.toPort().equals(key.from())&&l.band().equals(key.lane())).toList();
                var out=g.lanes().stream().filter(l->l.from().equals(turn.node())&&l.fromPort().equals(key.to())&&l.band().equals(key.target())).toList();
                h.assertTrue(in.size()==1&&out.size()==1,"Turn cannot resolve to a directed pair "+key);
                if(key.from().equals(key.to()))h.assertTrue(in.get(0).edge().equals(out.get(0).edge())
                        &&in.get(0).forward()!=out.get(0).forward(),"U-turn did not reverse direction "+key);
            }
            h.assertTrue(open(g,key(1,0,1))&&open(g,key(1,0,3))&&reversals(g,1)==0,"Circled T approach changed");
            h.assertTrue(open(g,key(1,1,3))&&open(g,key(1,1,1)),"Opposite T approach lost left or implicit U-turn");
            h.assertTrue(open(g,key(2,0,2))&&open(g,key(2,0,0))&&open(g,key(2,0,1))&&open(g,key(2,0,3)),"Shared lane mismatch");
            h.assertTrue(open(g,key(3,0,2))&&reversals(g,3)==0,"Explicit no U-turn ignored");
            h.assertTrue(!open(g,key(4,0,2))&&reversals(g,4)==0,"Manual left-turn restriction ignored");
            for(int site:List.of(5,6))h.assertTrue(reversals(g,site)==1&&open(g,key(site,0,"lane_1",0,"lane_2")),
                "Missing or repeated inner U-turn at site "+site);
            h.assertTrue(!open(g,key(6,0,"lane_1",1,"lane_2")),"Dedicated lane acquired straight travel");
            h.assertTrue(reversals(g,7)==0&&open(g,key(8,0,2))&&reversals(g,8)==0,"U-turn sent across a barrier or without a receiving lane");
            h.assertTrue(reversals(g,9)==1&&open(g,key(9,0,"lane_0",0,"lane_3")),"Manual U-turn lost or duplicated");
            var end=RoadGraph.Edge.port(edge(10,0),false);
            h.assertTrue(open(g,new RoadGraph.TurnKey(end,"forward",end,"reverse")),"End-port reversal missing");
            System.out.println("ULTRA_TURN_ACCESS v="+RoadAccess.VERSION+" pages="+pages.size()+" lanes="+g.lanes().size()
                +" options="+g.turns().size()+" sites=10 directedPairs=true explicitRules=true");
            h.succeed();
        }catch(ReflectiveOperationException e){throw new AssertionError(e);}
        finally{store.spatial.close();}
    }
    private UltraTurnAccessTests(){}
}
