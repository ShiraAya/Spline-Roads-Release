package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import com.sora.splineroads.editor.ParkingLayout.Bounds;
import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.world.level.Level;

/** Public read-only, dimension-local navigation data. Read on the client thread, retain a Snapshot
 * on worker threads. Only complete revisions replace the last snapshot. Coordinates are in blocks. */
public final class RoadAccess {
    public static final int VERSION=1;
    public record Lane(UUID edge,String band,UUID from,UUID to,UUID fromPort,UUID toPort,
                       Point3 start,Point3 end,boolean forward,double meters){}
    public record Turn(UUID node,RoadGraph.TurnKey key,boolean enabled){}
    public record Entrance(UUID node,UUID edge,String band,Point3 position,boolean entering){}
    public record Parking(UUID id,Bounds area,int surfaceY,long spaces,List<Entrance> entrances){
        public Parking{entrances=List.copyOf(entrances);}
    }
    public record Snapshot(String dimension,long revision,List<Lane> lanes,List<Turn> turns,List<Parking> parking){
        public Snapshot{lanes=List.copyOf(lanes);turns=List.copyOf(turns);parking=List.copyOf(parking);}
    }
    public record SurfaceFinish(Bounds area,int y,String material){
        public boolean contains(int x,int height,int z){
            return height==y&&x>=area.x()&&z>=area.z()&&x<area.x()+area.width()&&z<area.z()+area.depth();
        }
    }
    public static List<SurfaceFinish> finishes(Level level){
        var client=clients.get(level);
        return client==null?List.of():client.finishes;
    }
    private static final class Client {
        final List<SurfaceFinish> incoming=new ArrayList<>();
        List<SurfaceFinish> finishes=List.of();
        Snapshot current;
        final Map<UUID,Set<UUID>> pendingEstate=new HashMap<>();
        Map<UUID,Set<UUID>> estate=Map.of();
        List<Parking> surfaces=List.of();
        final List<Lane> lanes=new ArrayList<>();
        final List<Turn> turns=new ArrayList<>();
        final Map<UUID,Parking> pads=new LinkedHashMap<>();
        final Map<UUID,List<Entrance>> entrances=new HashMap<>();
    }
    private static final Map<Level,Client> clients=new WeakHashMap<>();
    public static Optional<Snapshot> snapshot(Level level){
        var state=clients.get(level);
        return state==null?Optional.empty():Optional.ofNullable(state.current);
    }
    /** Client thread, same complete revision as snapshot(level). Keys are
     * through-road nodes; values are private access ports, never main ports.
     * A turn to a listed port enters, a turn from it exits. Through lanes still
     * obey Turn.enabled. Both the map and nested sets are safe to retain. */
    public static Map<UUID,Set<UUID>> estateDrivePorts(Level level){
        var state=clients.get(level);
        return state==null?Map.of():state.estate;
    }
    public static Set<UUID> estateEntrances(Level level){return estateDrivePorts(level).keySet();}
    public static void receive(Level level,CompoundTag msg){
        var c=clients.computeIfAbsent(level,k->new Client());
        if(msg.getBoolean("First")){c.lanes.clear();c.incoming.clear();c.pads.clear();c.turns.clear();c.entrances.clear();c.pendingEstate.clear();}
        for(var entry:msg.getList("Data",Tag.TAG_COMPOUND)){
            var t=(CompoundTag)entry;
            switch(t.getString("Type")){
                case "Pad" -> {
                    var p=ParkingJobs.Site.read(t);
                    if(!p.material().isEmpty())c.incoming.add(new SurfaceFinish(p.bounds(),p.y(),p.material()));
                    c.pads.put(p.id(),new Parking(p.id(),p.bounds(),p.y()+1,p.spaces(),List.of()));
                }
                case "Turn" -> {
                    var node=t.getUUID("Node");
                    c.turns.add(new Turn(node,GraphStorage.turn(t),t.getBoolean("Enabled")));
                    if(t.contains("EstatePorts",Tag.TAG_LIST)){
                        var ports=new HashSet<UUID>();
                        for(var id:t.getList("EstatePorts",Tag.TAG_INT_ARRAY))ports.add(NbtUtils.loadUUID(id));
                        if(!ports.isEmpty())c.pendingEstate.put(node,Set.copyOf(ports));
                    }
                }
                case "Lane" -> {
                    var lane=new Lane(t.getUUID("Id"),t.getString("Band"),t.getUUID("A"),t.getUUID("B"),
                            t.getUUID("From"),t.getUUID("To"),GraphStorage.point(t.getCompound("Start")),
                            GraphStorage.point(t.getCompound("End")),t.getBoolean("Forward"),t.getDouble("Length"));
                    c.lanes.add(lane);
                    for(boolean in:new boolean[]{true,false})if(t.hasUUID(in?"In":"Out"))
                        c.entrances.computeIfAbsent(t.getUUID(in?"In":"Out"),k->new ArrayList<>())
                                .add(new Entrance(in?lane.to:lane.from,lane.edge,lane.band,in?lane.end:lane.start,in));
                }
            }
        }
        if(msg.getBoolean("Last")){
            c.finishes=List.copyOf(c.incoming);
            c.surfaces=List.copyOf(c.pads.values());
            var parking=new ArrayList<Parking>();
            for(var pad:c.surfaces)if(pad.spaces>0)parking.add(new Parking(pad.id,pad.area,pad.surfaceY,pad.spaces,
                    c.entrances.getOrDefault(pad.id,List.of())));
            c.current=new Snapshot(level.dimension().location().toString(),msg.getLong("Revision"),c.lanes,c.turns,parking);
            c.estate=Map.copyOf(c.pendingEstate);
        }
    }

    // Includes unmarked surfaces, which deliberately do not appear as navigation destinations.
    public static Parking surfaceAt(Level level,double x,double y,double z){
        var client=clients.get(level);
        if(client!=null)for(var pad:client.surfaces){
            var b=pad.area;
            if(y>=pad.surfaceY-1e-5&&y<=pad.surfaceY+.25&&x>=b.x()&&x<b.x()+b.width()
                    &&z>=b.z()&&z<b.z()+b.depth())return pad;
        }
        return null;
    }

    private record Rim(Point3 point,Point3 outward){}
    private static Rim rim(Bounds b,int y,Point3 p,double half,double tolerance){
        if(Math.abs(p.y()-y)>1e-5)return null;
        for(int s:new int[]{-1,1}){
            double x=b.x()+(s<0?0:b.width()),z=b.z()+(s<0?0:b.depth());
            if(Math.abs(p.x()-x)<=tolerance&&p.z()>=b.z()+half&&p.z()<=b.z()+b.depth()-half)
                return new Rim(new Point3(x,y,p.z()),new Point3(s,0,0));
            if(Math.abs(p.z()-z)<=tolerance&&p.x()>=b.x()+half&&p.x()<=b.x()+b.width()-half)
                return new Rim(new Point3(p.x(),y,z),new Point3(0,0,s));
        }
        return null;
    }
    public static Point3 snap(Level level,Point3 at,CrossSection section){
        return snap(level,at,section,null);
    }
    public static Point3 snap(Level level,Point3 at,CrossSection section,Point3 from){
        var c=clients.get(level);
        if(c==null||section.roadClass()!=CrossSection.RoadClass.ORDINARY)return at;
        return snap(c.surfaces,at,section.width()/2,from);
    }
    // Only a free terminal may move. The approach must come from the exterior of
    // the *same* side, with room for both shoulders. Never depend on sync order.
    static Point3 snap(List<Parking> pads,Point3 at,double half,Point3 from){
        double radius=from==null?1.5:2.5,best=Double.POSITIVE_INFINITY,runner=best;
        Point3 result=at;
        for(var pad:pads){
            var b=pad.area;
            if(Math.abs(at.y()-pad.surfaceY)>1e-5||at.x()<b.x()-radius||at.z()<b.z()-radius
                    ||at.x()>b.x()+b.width()+radius||at.z()>b.z()+b.depth()+radius)continue;
            for(int side=0;side<4;side++){
                boolean x=side<2;
                double u=x?at.z()-b.z():at.x()-b.x();
                if(u<half||u>(x?b.depth():b.width())-half)continue;
                int sign=(side&1)==0?-1:1;
                double edge=x?b.x()+(sign<0?0:b.width()):b.z()+(sign<0?0:b.depth());
                double distance=Math.abs((x?at.x():at.z())-edge);
                if(distance>radius)continue;
                var candidate=x?new Point3(edge,pad.surfaceY,at.z()):new Point3(at.x(),pad.surfaceY,edge);
                if(from!=null){
                    double run=sign*((x?from.x():from.z())-edge);
                    double cross=Math.abs(x?from.z()-at.z():from.x()-at.x());
                    if(run<=1e-5||cross>2.5*run)continue;
                }
                if(distance<best){
                    runner=best;best=distance;result=candidate;
                }else if(!candidate.equals(result))runner=Math.min(runner,distance);
            }
        }
        return runner-best<.1?at:result;
    }
    public static boolean onRim(Level level,Point3 at,CrossSection section){
        var c=clients.get(level);
        if(c!=null&&at!=null&&section.roadClass()==CrossSection.RoadClass.ORDINARY)
            for(var pad:c.surfaces)if(rim(pad.area,pad.surfaceY,at,section.width()/2,1e-6)!=null)return true;
        return false;
    }
    /** Land squarely on the rim, including when the approach is oblique. Both sides share the
     * exact authored cubic, and only its end frame is locked to the analytical tangent. */
    private static Point3 handle(List<Parking> pads,Point3 p,Point3 control,Point3 other,double half){
        for(var pad:pads){
            var edge=rim(pad.area,pad.surfaceY,p,half,1e-6);if(edge==null)continue;
            var n=edge.outward;var d=other.sub(p);double run=d.x()*n.x()+d.z()*n.z();
            if(run<=0)continue;
            return p.add(n.mul(Math.min(run*.6,Math.max(run/3,p.distance(control)))));
        }
        return control;
    }
    public static RoadCurve land(Level level,RoadCurve c,CrossSection section){
        var client=clients.get(level);
        if(client==null||section.roadClass()!=CrossSection.RoadClass.ORDINARY)return c;
        var pads=client.surfaces;
        return new RoadCurve(c.start(),handle(pads,c.start(),c.out(),c.end(),section.width()/2),
                handle(pads,c.end(),c.in(),c.start(),section.width()/2),c.end());
    }
    static RoadGraph.Node endpoint(GraphStorage store,Point3 point,CrossSection profile){
        if(profile.roadClass()==CrossSection.RoadClass.ORDINARY)
            for(var site:store.parking.sites())if(site.paving()&&rim(site.bounds(),site.y()+1,point,profile.width()/2,1e-6)!=null)
                return new RoadGraph.Node(UUID.randomUUID(),point,Map.of(),null,TrafficSignals.NONE,true);
        return new RoadGraph.Node(UUID.randomUUID(),point);
    }

    private long graph=-1,parking=-1,serial;
    private final Map<ServerPlayer,Integer> nextPage=new WeakHashMap<>();
    private final List<CompoundTag> pages=new ArrayList<>();
    private ListTag page;
    private void add(CompoundTag t,String type){
        if(page.size()>=128)flush();
        t.putString("Type",type);page.add(t);
    }
    private void flush(){
        var msg=EditorNetwork.message("roadAccess");msg.putLong("Revision",serial);
        msg.putBoolean("First",pages.isEmpty());msg.put("Data",page);pages.add(msg);page=new ListTag();
    }
    private static UUID contact(List<ParkingJobs.Site> pads,RoadGraph.Edge edge,RoadRibbon.Station row,
                                boolean start,LaneTapers.Lane lane,Point3 at){
        if(edge.structure()!=RoadGraph.Structure.GROUND&&edge.structure()!=RoadGraph.Structure.AUTO||
                edge.profile().roadClass()!=CrossSection.RoadClass.ORDINARY||edge.toll()!=null||edge.interchange()!=null||
                LaneTapers.physicalWidth(lane,row)<1e-5)return null;
        for(var pad:pads){
            var rim=rim(pad.bounds(),pad.y()+1,at,lane.width()/2-1e-6,1e-5);
            if(rim==null)continue;
            var n=rim.outward;
            // No tangential roads, bridge overflights, nearby nodes, or banked lips.
            if((start?1:-1)*(row.rightZ()*n.x()-row.rightX()*n.z())>1-1e-9&&Math.abs(row.crossGrade())<1e-6)
                return pad.id();
        }
        return null;
    }
    private void rebuild(GraphStorage store){
        graph=store.graph.revision();parking=store.parking.revision;serial++;
        pages.clear();nextPage.clear();page=new ListTag();
        var sites=store.parking.sites();var pads=sites.stream().filter(ParkingJobs.Site::paving).toList();
        for(var pad:pads){
            long count=0;
            for(var zone:sites)if(!zone.paving()&&zone.y()==pad.y()&&pad.bounds().contains(zone.bounds()))count+=zone.spaces();
            var t=pad.save();t.putLong("Spaces",count);add(t,"Pad");
        }
        for(var edge:store.graph.edges()){
            if(!edge.rail().sources().isEmpty())continue;
            var path=store.spatial.get(edge.id()).ribbon();var rows=path.stations();
            var a=rows.get(0);var b=rows.get(rows.size()-1);
            for(var lane:LaneTapers.lanes(edge.profile())){
                var lift=new Point3(0,lane.height(),0);
                var x=a.at(lane.center()).add(lift);var z=b.at(lane.center()).add(lift);
                var first=contact(pads,edge,a,true,lane,x);var last=contact(pads,edge,b,false,lane,z);
                for(boolean forward:new boolean[]{true,false}){
                    if(!lane.flow().permits(forward?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE))continue;
                    var t=new CompoundTag();t.putUUID("Id",edge.id());t.putString("Band",lane.id());
                    t.putUUID("A",forward?edge.start():edge.end());t.putUUID("B",forward?edge.end():edge.start());
                    t.putUUID("From",forward?edge.startPort():edge.endPort());t.putUUID("To",forward?edge.endPort():edge.startPort());
                    t.put("Start",GraphStorage.point(forward?x:z));t.put("End",GraphStorage.point(forward?z:x));
                    t.putDouble("Length",path.length());t.putBoolean("Forward",forward);
                    if(first!=null)t.putUUID(forward?"Out":"In",first);
                    if(last!=null)t.putUUID(forward?"In":"Out",last);
                    add(t,"Lane");
                }
            }
        }
        for(var hub:store.spatial.hubs()){
            var ports=hub.node().oneSide()?RoadJunctions.estateDrivePorts(hub.node(),hub.cuts().keySet().stream()
                    .map(id->store.spatial.get(id).segment()).toList()):Set.<UUID>of();
            for(var turn:hub.options()){
                var t=GraphStorage.turn(turn.key());t.putUUID("Node",hub.node().id());t.putBoolean("Enabled",turn.enabled());
                // Optional field on the first existing row only. V1 clients
                // ignore it; old servers simply provide no entrance metadata.
                if(!ports.isEmpty()){
                    var ids=new ListTag();
                    for(var id:ports)ids.add(NbtUtils.createUUID(id));
                    t.put("EstatePorts",ids);ports=Set.of();
                }
                add(t,"Turn");
            }
        }
        flush();pages.get(pages.size()-1).putBoolean("Last",true);
    }
    void tick(ServerLevel level,GraphStorage store){
        nextPage.keySet().removeIf(p->!level.players().contains(p));
        if(level.players().isEmpty())return;
        if(graph!=store.graph.revision()||parking!=store.parking.revision)rebuild(store);
        for(var p:level.players())if(p.tickCount>5){
            int page=nextPage.getOrDefault(p,0);
            if(page>=pages.size())continue;
            // A newer graph restarts this stream with First. Never expose a partial revision.
            int end=Math.min(pages.size(),page+2);
            while(page<end)EditorNetwork.tell(p,pages.get(page++));
            nextPage.put(p,page);
        }
    }
}
