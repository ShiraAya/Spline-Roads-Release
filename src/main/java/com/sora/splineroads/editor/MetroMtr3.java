package com.sora.splineroads.editor;

import static com.sora.splineroads.editor.MetroPlan.*;
import com.mojang.logging.LogUtils;
import com.sora.splineroads.graph.ForceBuild;
import com.sora.splineroads.rail.Mtr3RailGeometry;
import io.netty.buffer.Unpooled;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;
import mtr.Registry;
import mtr.data.DataCache;
import mtr.data.Platform;
import mtr.data.Rail;
import mtr.data.RailAngle;
import mtr.data.RailType;
import mtr.data.RailwayData;
import mtr.data.Siding;
import mtr.data.SignalBlocks;
import mtr.data.Station;
import mtr.data.TransportMode;
import mtr.packet.IPacket;
import mtr.packet.PacketTrainDataGuiServer;
import mtr.path.PathData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Tuple;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * MTR 3 owns a RailwayData per level, two directed Rail entries per physical
 * track, and XZ station rectangles. All reads and writes are server-thread only.
 * Objects returned to SR are immutable plans or delayed packet dispatchers.
 */
final class MetroMtr3 {
    private static final class Access {
        static final Field PATH=field(Siding.class,"path",List.class);
        static final Field SIGNALS=field(RailwayData.class,"signalBlocks",SignalBlocks.class);
        private static Field field(Class<?> owner,String name,Class<?> type){
            try{
                Field f=owner.getDeclaredField(name);
                require(type.isAssignableFrom(f.getType())&&f.trySetAccessible(),"无法读取 MTR 3 数据 · "+name);
                return f;
            }catch(ReflectiveOperationException e){throw new IllegalStateException("MTR 3 数据不兼容",e);}
        }
    }
    static boolean supported() throws ReflectiveOperationException {
        var level=net.minecraft.world.level.Level.class;
        RailwayData.class.getMethod("getInstance",level);
        Station.class.getConstructor(long.class);
        Platform.class.getConstructor(long.class,TransportMode.class,BlockPos.class,BlockPos.class);
        Rail.class.getConstructor(BlockPos.class,RailAngle.class,BlockPos.class,RailAngle.class,RailType.class,TransportMode.class);
        PacketTrainDataGuiServer.class.getMethod("createRailS2C",level,TransportMode.class,BlockPos.class,BlockPos.class,Rail.class,Rail.class,long.class);
        PacketTrainDataGuiServer.class.getMethod("removeRailConnectionS2C",level,BlockPos.class,BlockPos.class);
        Registry.class.getMethod("sendToPlayer",net.minecraft.server.level.ServerPlayer.class,ResourceLocation.class,FriendlyByteBuf.class);
        DataCache.class.getMethod("sync");
        Station.class.getMethod("setExitParent",String.class,String.class,Consumer.class);
        for(String field:List.of("stations","platforms","sidings","dataCache","routes"))RailwayData.class.getField(field);
        for(String field:List.of("platformIdToStation","stationIdMap","platformIdMap"))DataCache.class.getField(field);
        return Mtr3RailGeometry.available()&&Access.PATH!=null&&Access.SIGNALS!=null;
    }

    private final ServerLevel level;
    private final MetroPlan plan;
    private final RailwayData data;
    private final Map<BlockPos,Map<BlockPos,Rail>> graph;
    private final Map<Long,Station> stations=new LinkedHashMap<>();
    private final Map<Long,Pad> platforms=new LinkedHashMap<>();
    private final Map<UUID,Pair> rails=new LinkedHashMap<>();
    private final Set<BlockPos> nodes=new HashSet<>();
    private final Expansion expansion;

    private static void require(boolean test,String message){
        if(!test)throw new IllegalArgumentException(message);
    }
    private static long id(UUID project,int station,int track){
        String key="splineroads/metro/"+project+"/"+station+"/"+track;
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).getMostSignificantBits();
    }
    private static String exitName(int number){
        StringBuilder s=new StringBuilder();
        while(number>0){s.append((char)('A'+--number%26));number/=26;}
        return s.reverse().toString();
    }
    private static RailwayData network(ServerLevel level){
        require(level.getServer().isSameThread(),"请在服务器线程访问 MTR 轨道");
        var result=RailwayData.getInstance(level);
        require(result!=null,"MTR 3 路网尚未载入");
        return result;
    }
    private static void changed(RailwayData data){
        data.dataCache.sync();
        ((SavedData)data).setDirty();
    }

    private record Bounds(int x0,int z0,int x1,int z1){
        static Bounds of(Station s){
            require(s.corner1!=null&&s.corner2!=null,"MTR 车站尚未设置范围");
            int x=s.corner1.getA(),z=s.corner1.getB(),u=s.corner2.getA(),v=s.corner2.getB();
            return new Bounds(Math.min(x,u),Math.min(z,v),Math.max(x,u),Math.max(z,v));
        }
        static Bounds of(MetroPlan plan,int index){
            Stop stop=plan.request().stops().get(index);
            int length=plan.request().length(index)/2+2;
            int width=stop.length()==0?17:stop.halfWidth()+1;
            int dx=plan.forward().getStepX()==0?width:length;
            int dz=plan.forward().getStepZ()==0?width:length;
            int x=stop.center().getX(),z=stop.center().getZ();
            return new Bounds(x-dx,z-dz,x+dx,z+dz);
        }
        Bounds union(Bounds other){
            return new Bounds(Math.min(x0,other.x0),Math.min(z0,other.z0),Math.max(x1,other.x1),Math.max(z1,other.z1));
        }
        void set(Station s){
            boolean x=s.corner1==null||s.corner2==null||s.corner1.getA()<=s.corner2.getA();
            boolean z=s.corner1==null||s.corner2==null||s.corner1.getB()<=s.corner2.getB();
            s.corner1=new Tuple<>(x?x0:x1,z?z0:z1);
            s.corner2=new Tuple<>(x?x1:x0,z?z1:z0);
        }
        boolean contains(BlockPos p){return p.getX()>=x0&&p.getX()<=x1&&p.getZ()>=z0&&p.getZ()<=z1;}
        Origin origin(String name){return new Origin(new BlockPos(x0,0,z0),new BlockPos(x1,0,z1),name);}
    }
    private record Expansion(Station station,Bounds before,Bounds after){
        Bounds bounds(boolean added){return added?after:before;}
    }
    private record Pad(Platform pad,Station owner,BlockPos p,BlockPos q){}
    private record Pair(Span span,Rail forward,Rail reverse,long platformId){}
    private static UUID key(BlockPos a,BlockPos b){return PathData.getRailProduct(a,b);}
    private Rail get(BlockPos from,BlockPos to){return graph.getOrDefault(from,Map.of()).get(to);}
    private static Platform platform(RailwayData data,Station station,Site site,int track){
        var cache=data.dataCache;
        Platform p=cache.platformIdMap.get(id(site.id(),0,track));
        require(p!=null&&cache.platformIdToStation.get(p.id)==station&&p.transportMode==TransportMode.TRAIN
                &&p.containsPos(site.platform(-1,track))&&p.containsPos(site.platform(1,track)),
                "原站台位置或归属已变化 · "+station.name+" · "+track);
        return p;
    }
    private static Station root(RailwayData data,List<Site> sites){
        require(!sites.isEmpty(),"请选择要操作的车站");
        var root=sites.get(0).root();
        var station=data.dataCache.stationIdMap.get(id(root,0,0));
        require(station!=null,"原 MTR 车站不存在，请刷新站表");
        var groups=new HashSet<UUID>();
        for(var site:sites){
            require(root.equals(site.root())&&groups.add(site.id()),"站台组的归属或编号无效");
            for(int t=1;t<=2;t++)platform(data,station,site,t);
        }
        require(groups.contains(root),"缺少原车站记录，请刷新站表");
        return station;
    }
    static Origin origin(ServerLevel level,Request request){
        require(request.mode()==Mode.EXTEND&&request.stops().size()==1,"请选择要增建站台的车站");
        Station s=root(network(level),request.sites());
        return Bounds.of(s).origin(s.name);
    }
    static int sidingAngle(ServerLevel level,BlockPos p){
        var edges=Mtr3RailGeometry.rails(network(level)).get(p);
        require(edges!=null&&edges.size()==1,"请选择 MTR 车厂侧线的空闲端点");
        Rail r=edges.values().iterator().next();
        require(r.railType==RailType.SIDING&&r.isValid()&&r.transportMode==TransportMode.TRAIN,"所选端点不属于 MTR 列车侧线");
        return r.facingStart.getOpposite().ordinal();
    }
    static Consumer<ServerLevel> rename(ServerLevel level,List<Site> groups,String before,String after){
        var data=network(level);
        var station=root(data,groups);
        require(station.name.equals(before),"MTR 站名已变化，请核对面板");
        try{
            station.name=after;
            changed(data);
        }catch(RuntimeException|LinkageError e){
            station.name=before;
            changed(data);
            throw e;
        }
        return world->dispatch(()->station.setNameColor(buf->send(world,IPacket.PACKET_UPDATE_STATION,buf)));
    }

    MetroMtr3(ServerLevel level,UUID project,MetroPlan plan){
        this.level=level;
        this.plan=plan;
        this.data=network(level);
        this.graph=Mtr3RailGeometry.rails(data);
        Request req=plan.request();
        boolean link=req.mode()==Mode.LINK;
        boolean shared=req.mode()==Mode.SINGLE&&req.stops().size()>1;
        if(req.mode()==Mode.EXTEND){
            var original=root(data,req.sites());
            var origin=plan.origin();
            require(origin!=null,"缺少 MTR 站区预览，请重新预览");
            var before=new Bounds(origin.min().getX(),origin.min().getZ(),origin.max().getX(),origin.max().getZ());
            expansion=new Expansion(original,before,before.union(Bounds.of(plan,0)));
        }else expansion=null;
        if(!link&&expansion==null)for(int i=0;i<req.stops().size();i++){
            Stop stop=req.stops().get(i);
            Station s=new Station(id(project,i,0));
            s.name=stop.name();
            s.color=1937574;
            Bounds b=Bounds.of(plan,i);
            if(shared)for(int j=1;j<req.stops().size();j++)b=b.union(Bounds.of(plan,j));
            b.set(s);
            int exits=stop.exits().isEmpty()?2:stop.exits().size();
            for(int n=1;n<=exits;n++)s.exits.put(exitName(n),new ArrayList<>());
            stations.put(s.id,s);
            if(shared)break;
        }
        for(Span span:plan.spans()){
            var a=span.from();var b=span.to();var kind=span.kind().name();
            var forward=Mtr3RailGeometry.rail(a,span.angle1(),b,span.angle2(),kind,false);
            var reverse=Mtr3RailGeometry.rail(a,span.angle1(),b,span.angle2(),kind,true);
            nodes.add(a);nodes.add(b);
            long platformId=0;
            if(span.kind()==Kind.PLATFORM){
                int i=span.station(),t=span.track();
                require(!link&&(t==1||t==2),"站台轨道标识错误");
                Stop stop=req.stops().get(i);
                Station owner=expansion==null?stations.get(id(project,shared?0:i,0)):expansion.station();
                platformId=id(project,i,t);
                Platform p=new Platform(platformId,TransportMode.TRAIN,a,b);
                p.name=t==1?stop.one():stop.two();
                require((expansion==null?Bounds.of(owner):expansion.after()).contains(p.getMidPos())
                    &&platforms.putIfAbsent(p.id,new Pad(p,owner,a,b))==null,"MTR 站台归属无效 · "+stop.name());
            }
            require(forward.isValid()&&reverse.isValid()
                    &&rails.putIfAbsent(key(a,b),new Pair(span,forward,reverse,platformId))==null,
                    "MTR 轨道重复或无效 · "+a.toShortString());
        }
        require(!rails.isEmpty()&&platforms.size()==(link?0:req.stops().size()*2),"请检查站台轨道数量");
    }

    private static boolean same(Rail r,Rail expected){
        if(r==null||r.railType!=expected.railType||r.transportMode!=expected.transportMode||
            r.facingStart!=expected.facingStart||r.facingEnd!=expected.facingEnd||!r.isValid())return false;
        double length=r.getLength();
        if(Math.abs(length-expected.getLength())>.001)return false;
        for(int i=0;i<=4;i++)if(r.getPosition(length*i/4).distanceTo(expected.getPosition(length*i/4))>.001)return false;
        return true;
    }
    private boolean owns(){
        var cache=data.dataCache;
        boolean any=stations.keySet().stream().anyMatch(cache.stationIdMap::containsKey)
                ||platforms.keySet().stream().anyMatch(cache.platformIdMap::containsKey)
                ||rails.values().stream().anyMatch(r->get(r.span.from(),r.span.to())!=null||get(r.span.to(),r.span.from())!=null);
        if(expansion!=null)require(Bounds.of(expansion.station()).equals(expansion.bounds(any)),"MTR 站区范围已变化，请重新预览");
        if(!any)return false;
        for(Station s:stations.values()){
            var found=cache.stationIdMap.get(s.id);
            require(found!=null&&s.name.equals(found.name)&&s.color==found.color&&s.zone==found.zone
                &&s.exits.equals(found.exits)&&Bounds.of(s).equals(Bounds.of(found)),"MTR 车站缺失或已修改 · "+s.name);
        }
        for(Pad pad:platforms.values()){
            var p=pad.pad();
            var found=cache.platformIdMap.get(p.id);
            require(found!=null&&found.transportMode==p.transportMode&&found.name.equals(p.name)&&found.color==p.color
                &&found.getDwellTime()==p.getDwellTime()&&found.containsPos(pad.p())&&found.containsPos(pad.q())
                &&cache.platformIdToStation.get(p.id)==cache.stationIdMap.get(pad.owner().id),"MTR 站台缺失或已修改 · "+p.name);
        }
        for(var r:rails.values()){
            var a=r.span().from();var b=r.span().to();
            require(same(get(a,b),r.forward())&&same(get(b,a),r.reverse()),"MTR 轨道缺失或已修改 · "+a.toShortString());
        }
        return true;
    }
    boolean installed(){
        if(!owns())return false;
        contacts(false);
        return true;
    }

    private static int heading(Direction d){
        return switch(d){case EAST->0;case SOUTH->4;case WEST->8;case NORTH->12;
            default->throw new IllegalArgumentException("站台方向无效");};
    }
    private void stationRail(BlockPos p,BlockPos q,Direction dir,boolean platform){
        String kind=platform?"PLATFORM":"MAIN";
        int a=heading(dir),b=heading(dir.getOpposite());
        require(same(get(p,q),Mtr3RailGeometry.rail(p,a,q,b,kind,false))
            &&same(get(q,p),Mtr3RailGeometry.rail(p,a,q,b,kind,true)),
            "既有站台或接轨短轨已改变 · "+p.toShortString());
    }
    private record Contact(BlockPos node,Direction outward,BlockPos pad){
        boolean joins(BlockPos p){
            return (p.getX()-node.getX())*outward.getStepX()+(p.getZ()-node.getZ())*outward.getStepZ()==1;
        }
    }
    private Map<BlockPos,Contact> contacts(boolean undo){
        var req=plan.request();
        if(req.mode()!=Mode.LINK)return Map.of();
        require(req.sites().size()==2&&!req.sites().get(0).root().equals(req.sites().get(1).root()),"请选择两座不同的已建车站");
        var contacts=new HashMap<BlockPos,Contact>();
        var used=new HashMap<Long,Integer>();
        for(int i=0;i<2;i++){
            Site site=req.sites().get(i);
            var station=data.dataCache.stationIdMap.get(id(site.root(),0,0));
            require(station!=null&&site.stop().equals(req.stops().get(i)),"选定车站不存在或朝向已变 · "+site.stop().name());
            for(int t=1;t<=2;t++){
                Platform platform=platform(data,station,site,t);
                int sign=t==1?1:-1;
                var travel=sign>0?site.forward():site.forward().getOpposite();
                stationRail(site.platform(-sign,t),site.platform(sign,t),travel,true);
                used.put(platform.id,i);
                for(int side:new int[]{-1,1})if(side==req.linkSide(i)||(i==0?req.access():req.turnback())){
                    var out=side>0?site.forward():site.forward().getOpposite();
                    var node=site.node(side,t);var pad=site.platform(side,t);
                    boolean leaves=side==sign;
                    stationRail(leaves?pad:node,leaves?node:pad,travel,false);
                    int found=0;
                    for(var s:plan.spans())if(node.equals(s.from())||node.equals(s.to())){
                        require(s.kind()==Kind.MAIN&&s.track()==req.track(i,t)&&node.equals(leaves?s.from():s.to())
                            &&(leaves?s.angle1():s.angle2())==heading(out),"接轨方向或股道错误 · "+node.toShortString());
                        found++;
                    }
                    require(found==1&&contacts.putIfAbsent(node,new Contact(node,out,pad))==null,
                            "接轨端缺失或重复 · "+node.toShortString());
                }
            }
        }
        if(undo)for(var route:data.routes){
            Integer previous=null;
            for(var stop:route.platformIds){
                Integer current=used.get(stop.platformId);
                require(previous==null||current==null||previous.equals(current),"该区间已编入 MTR 运营线路 · "+route.name);
                previous=current;
            }
        }
        return contacts;
    }

    private void verifyUnused(){
        for(var s:stations.values()){
            long count=data.dataCache.platformIdToStation.values().stream().filter(a->a.id==s.id).count();
            require(count==(plan.request().mode()==Mode.SINGLE?platforms.size():2),"车站已有其他站台 · "+s.name);
        }
        for(var route:data.routes)for(var stop:route.platformIds)
            require(!platforms.containsKey(stop.platformId),"站台已编入 MTR 运营线路 · "+route.name);
        try{
            for(var siding:data.sidings)if(siding.transportMode==TransportMode.TRAIN)
                for(Object edge:(List<?>)Access.PATH.get(siding))
                    require(!rails.containsKey(((PathData)edge).getRailProduct()),"MTR 车厂仍在使用本段轨道");
            SignalBlocks signals=(SignalBlocks)Access.SIGNALS.get(data);
            for(var key:rails.keySet())
                require(signals.getSignalBlocksAtTrack(key).isEmpty(),"该段轨道已有信号区间，请先解除信号");
        }catch(IllegalAccessException e){throw new IllegalStateException("无法读取 MTR 运营数据",e);}
    }
    private void validate(boolean undo,Set<BlockPos> footprint){
        require(undo==owns(),undo?"MTR 记录已被删除，保留实体":"已安装此地铁工程");
        if(expansion!=null){
            var names=new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
            for(Platform p:data.platforms){
                if(data.dataCache.platformIdToStation.get(p.id)==expansion.station())names.add(p.name.strip());
                var mid=p.getMidPos();
                require(expansion.before().contains(mid)||!expansion.after().contains(mid)||undo&&platforms.containsKey(p.id),
                    "扩展站区包含其他 MTR 站台 · "+p.name);
            }
            if(!undo)for(var pad:platforms.values())require(names.add(pad.pad().name.strip()),"原车站已有同编号站台 · "+pad.pad().name);
        }
        var contacts=contacts(undo);
        BlockPos link=plan.request().siding();
        BlockPos existing=null;
        if(link!=null){
            require(nodes.contains(link),"未接入所选车厂侧线");
            for(var edge:graph.getOrDefault(link,Map.of()).entrySet()){
                Rail r=edge.getValue();
                if(r.railType==RailType.SIDING&&r.transportMode==TransportMode.TRAIN&&r.isValid()){
                    existing=edge.getKey();
                    int angle=r.facingStart.getOpposite().ordinal();
                    for(Span s:plan.spans()){
                        if(s.from().equals(link))require(s.angle1()==angle,"车厂侧线出库方向不符");
                        if(s.to().equals(link))require(s.angle2()==angle,"车厂侧线回库方向不符");
                    }
                }
            }
            require(existing!=null,"所选车厂侧线已经变化");
        }
        for(BlockPos node:nodes)for(BlockPos other:graph.getOrDefault(node,Map.of()).keySet()){
            Contact contact=contacts.get(node);
            require(undo&&rails.containsKey(key(node,other))||node.equals(link)&&other.equals(existing)
                ||contact!=null&&(contact.pad().equals(other)||ForceBuild.enabled()),"节点已有其他 MTR 轨道 · "+node.toShortString());
        }
        if(undo)verifyUnused();
        else{
            for(var area:data.stations)if(expansion==null||area!=expansion.station())
                for(var pad:platforms.values()){
                    BlockPos mid=pad.pad().getMidPos();
                    require(!area.inArea(mid.getX(),mid.getZ()),"站台落在既有 MTR 车站内 · "+area.name);
                }
            for(var pad:data.platforms){
                BlockPos mid=pad.getMidPos();
                for(var s:stations.values())require(!s.inArea(mid.getX(),mid.getZ()),"新站范围包含既有 MTR 站台 · "+pad.name);
            }
        }
        if(!ForceBuild.enabled()&&!footprint.isEmpty())
            clearance(footprint,contacts,link,existing==null?null:key(link,existing));
    }
    private void clearance(Set<BlockPos> footprint,Map<BlockPos,Contact> contacts,BlockPos siding,UUID existing){
        int lowX=Integer.MAX_VALUE,lowY=lowX,lowZ=lowX,hiX=Integer.MIN_VALUE,hiY=hiX,hiZ=hiX;
        Iterable<BlockPos> limits=footprint instanceof HubRails.Volume lot?List.of(lot.lo,lot.hi):footprint;
        for(var p:limits){
            lowX=Math.min(lowX,p.getX());lowY=Math.min(lowY,p.getY());lowZ=Math.min(lowZ,p.getZ());
            hiX=Math.max(hiX,p.getX());hiY=Math.max(hiY,p.getY());hiZ=Math.max(hiZ,p.getZ());
        }
        var probe=new BlockPos.MutableBlockPos();
        for(var row:graph.entrySet())for(var edge:row.getValue().entrySet()){
            var a=row.getKey();var b=edge.getKey();
            if(a.compareTo(b)>0&&get(b,a)!=null)continue;
            var id=key(a,b);
            if(rails.containsKey(id))continue;
            Rail r=edge.getValue();
            double length=r.getLength();
            require(Double.isFinite(length)&&length>0,"MTR 既有轨道长度无效 · "+a.toShortString());
            // No circular arc or S-bend can leave the sphere of its arc length.
            if(a.getX()+length+3<lowX||a.getX()-length-3>hiX||a.getZ()+length+3<lowZ||a.getZ()-length-3>hiZ)continue;
            Contact contact=contacts.get(a);
            if(contact==null||!contact.pad().equals(b)){
                contact=contacts.get(b);
                if(contact!=null&&!contact.pad().equals(a))contact=null;
            }
            int steps=(int)Math.ceil(2*length);
            for(int i=0;i<=steps;i++){
                var v=r.getPosition(Math.min(i*.5,length));
                int x=(int)Math.floor(v.x),y=(int)Math.floor(v.y),z=(int)Math.floor(v.z);
                if(x+1<lowX||x-1>hiX||y+3<lowY||y-1>hiY||z+1<lowZ||z-1>hiZ)continue;
                if(id.equals(existing)&&siding.distToCenterSqr(v.x,v.y,v.z)<=36)continue;
                for(int h=-1;h<=3;h++)for(int j=-1;j<=1;j++)for(int k=-1;k<=1;k++){
                    if(footprint.contains(probe.set(x+j,y+h,z+k))&&(contact==null||!contact.joins(probe)))
                        throw new IllegalArgumentException("施工范围与既有 MTR 轨道净空相交 · "+probe.toShortString());
                }
            }
        }
    }

    /** Swap only affected adjacency rows. Keep original references and records
     * intact until the native cache, station ownership and both directions agree. */
    void apply(boolean undo,boolean dryRun,Set<BlockPos> footprint){
        validate(undo,footprint);
        if(dryRun)return;
        Map<BlockPos,Map<BlockPos,Rail>> before=new HashMap<>(),after=new HashMap<>();
        for(BlockPos p:nodes){
            before.put(p,graph.get(p));
            after.put(p,new HashMap<>(graph.getOrDefault(p,Map.of())));
        }
        for(var r:rails.values()){
            var a=r.span().from();var b=r.span().to();
            if(undo){
                after.get(a).remove(b);
                after.get(b).remove(a);
            }else{
                after.get(a).put(b,r.forward());
                after.get(b).put(a,r.reverse());
            }
        }
        var areas=stations.values().stream().map(s->undo?data.dataCache.stationIdMap.get(s.id):s).toList();
        var pads=platforms.values().stream().map(p->undo?data.dataCache.platformIdMap.get(p.pad().id):p.pad()).toList();
        try{
            install(after,areas,pads,!undo);
            require(installed()!=undo,"MTR 未能同步完整站区与轨道");
        }catch(RuntimeException|LinkageError e){
            install(before,areas,pads,undo);
            throw e;
        }
        // Notification failure cannot turn a committed native edit into a
        // terrain-only rollback. The next native login also refreshes records.
        dispatch(()->notifyClients(undo));
    }
    private void install(Map<BlockPos,Map<BlockPos,Rail>> rows,List<Station> areas,List<Platform> pads,boolean add){
        rows.forEach((p,row)->{
            if(row==null||row.isEmpty())graph.remove(p);else graph.put(p,row);
        });
        if(expansion!=null)expansion.bounds(add).set(expansion.station());
        if(add){
            data.stations.addAll(areas);
            data.platforms.addAll(pads);
        }else{
            data.platforms.removeAll(pads);
            data.stations.removeAll(areas);
        }
        changed(data);
    }
    private static void dispatch(Runnable action){
        try{action.run();}
        catch(RuntimeException|LinkageError e){LogUtils.getLogger().warn("MTR 3 refresh deferred to native login",e);}
    }
    private static void send(ServerLevel level,ResourceLocation type,FriendlyByteBuf buf){
        for(var player:level.players())dispatch(()->Registry.sendToPlayer(player,type,buf));
    }
    private void remove(ResourceLocation type,long id){
        var buf=new FriendlyByteBuf(Unpooled.buffer());
        buf.writeLong(id);
        send(level,type,buf);
    }
    private void notifyClients(boolean undo){
        if(level.players().isEmpty())return;
        // Client rail creation instantiates platform objects. A station update
        // then syncs the client's id maps before the platform names are sent.
        for(var r:rails.values()){
            var a=r.span().from();var b=r.span().to();
            if(undo)PacketTrainDataGuiServer.removeRailConnectionS2C(level,a,b);
            else PacketTrainDataGuiServer.createRailS2C(level,TransportMode.TRAIN,a,b,r.forward(),r.reverse(),r.platformId());
        }
        Consumer<FriendlyByteBuf> station=buf->send(level,IPacket.PACKET_UPDATE_STATION,buf);
        if(undo){
            for(long id:platforms.keySet())remove(IPacket.PACKET_DELETE_PLATFORM,id);
            for(long id:stations.keySet())remove(IPacket.PACKET_DELETE_STATION,id);
        }else for(Station s:stations.values()){
            s.setNameColor(station);
            s.setCorners(station);
            var packet=new Station(s.id);
            for(var name:s.exits.keySet())packet.setExitParent("",name,station);
        }
        if(expansion!=null)expansion.station().setCorners(station);
        if(!undo)for(var pad:platforms.values())pad.pad().setNameColor(buf->send(level,IPacket.PACKET_UPDATE_PLATFORM,buf));
    }
}
