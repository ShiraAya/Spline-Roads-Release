package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.nbt.*;

final class InterchangeEditor {
    private static final double FIT_STEP=8;
    private record Arm(UUID source,List<RoadGraph.Segment> pieces,RoadGraph.Node center,Point3 direction){}
    private record Crossing(Point3 at,double first,double second){}
    private static double cross(Point3 a,Point3 b){return a.x()*b.z()-a.z()*b.x();}
    private static double angle(Point3 p){return Math.atan2(p.z(),p.x());}
    private static double distance(Point3 a,Point3 b){return Math.hypot(a.x()-b.x(),a.z()-b.z());}
    private static Point3 unit(Point3 v){return new Point3(v.x(),0,v.z()).mul(1/Math.max(1e-8,Math.hypot(v.x(),v.z())));}
    private static double station(RoadRibbon path,Point3 center){
        var points=path.stations();double station=0,best=Double.POSITIVE_INFINITY;
        for(int i=1;i<points.size();i++){
            var a=points.get(i-1);var b=points.get(i);var v=b.center().sub(a.center());
            double t=Math.max(0,Math.min(1,((center.x()-a.center().x())*v.x()+(center.z()-a.center().z())*v.z())/Math.max(1e-10,v.x()*v.x()+v.z()*v.z())));
            double d=distance(a.center().mix(b.center(),t),center);
            if(d<best){best=d;station=a.length()+t*(b.length()-a.length());}
        }
        return station;
    }
    private static Crossing intersection(RoadGraph.Segment first,RoadGraph.Segment second){
        var one=first.ribbon().stations();var two=second.ribbon().stations();
        for(int i=1;i<one.size();i++)for(int j=1;j<two.size();j++){
            var a=one.get(i-1);var b=one.get(i);var c=two.get(j-1);var d=two.get(j);
            var u=b.center().sub(a.center());var v=d.center().sub(c.center());double det=cross(u,v);
            if(Math.abs(det)<1e-7)continue;
            var delta=c.center().sub(a.center());double t=cross(delta,v)/det,s=cross(delta,u)/det;
            if(t<-.00001||t>1.00001||s<-.00001||s>1.00001)continue;
            var hit=a.center().mix(b.center(),t);var other=c.center().mix(d.center(),s);
            return new Crossing(new Point3(hit.x(),Math.min(hit.y(),other.y()),hit.z()),a.length()+t*(b.length()-a.length()),c.length()+s*(d.length()-c.length()));
        }
        return null;
    }
    private static boolean eligible(RoadGraph.Segment s){
        var e=s.edge();return e.interchange()==null&&!e.profile().roadClass().connector()&&e.toll()==null&&e.rail().sources().isEmpty()&&!Roundabouts.ring(e.profile());
    }
    private static void adjacent(GraphStorage store,Map<UUID,RoadGraph.Segment> roads,RoadGraph.Segment s,Point3 at){
        for(var n:List.of(s.start(),s.end()))if(distance(n.position(),at)<.15)
            for(var id:store.spatial.incident(n.id())){var peer=store.graph.segment(id);if(eligible(peer))roads.put(id,peer);}
    }
    /** Keep the geometry planner usable for previously authored layouts. */
    static EditHistory.Change request(net.minecraft.server.level.ServerPlayer player,GraphStorage store,CompoundTag tag){
        if(!tag.getBoolean("Place")){
            for(var value:tag.getList("Selected",Tag.TAG_COMPOUND)){
                var road=store.graph.segment(((CompoundTag)value).getUUID("Id"));
                if(road!=null)NewRampPolicy.requireInterchange(tag,List.of(road));
            }
        }
        var change=plan(player,store,tag);
        // The fitted arms can extend beyond the segments picked on screen.
        NewRampPolicy.requireInterchange(tag,change.before());
        NewRampPolicy.requireInterchange(tag,change.after());
        return change;
    }
    static EditHistory.Change plan(net.minecraft.server.level.ServerPlayer player,GraphStorage store,CompoundTag tag){
        var style=InterchangeLayout.Style.valueOf(tag.getString("Style"));var owner=player.getUUID();
        int loops=tag.contains("LoopMask")?tag.getInt("LoopMask"):style.defaultLoops();
        boolean mirror=tag.getBoolean("Mirror");var mapping=tag.getIntArray("Pairs");
        if(mapping.length!=0&&(mapping.length!=style.arms||Arrays.stream(mapping).distinct().count()!=style.arms||Arrays.stream(mapping).anyMatch(i->i<0||i>=style.arms)))throw new IllegalArgumentException("路臂配对无效");
        if(tag.getBoolean("Place")){
            var options=InterchangeOptions.readRoads(tag,style);InterchangeOptions.writeRoads(tag,style,options);
            var p=GraphStorage.point(tag.getCompound("Center"));EditorServer.checkPoint(player,p);
            tag.put("DesignCenter",GraphStorage.point(p));tag.putDouble("DesignAngle",Math.toRadians(tag.getInt("Angle")));
            var plan=InterchangeLayout.place(style,owner,p,tag.getDouble("DesignAngle"),mirror,loops,false,options);
            return new EditHistory.Change(UUID.randomUUID(),List.of(),InterchangeLayout.trumpetToll(plan,tag.getBoolean("TrumpetToll")).roads());
        }
        var picked=new ArrayList<RoadGraph.Segment>();
        var selected=tag.getList("Selected",Tag.TAG_COMPOUND);
        if(selected.size()<2||selected.size()>6)throw new IllegalArgumentException("请顺序点选主路 A、B，五六向可补选第三条主路");
        for(var value:selected){
            var row=(CompoundTag)value;var id=row.getUUID("Id");var s=store.graph.segment(id);
            if(s==null||store.graph.versionOf(id)!=row.getLong("Version")||!eligible(s))throw new IllegalArgumentException("所选主路不可用或已改变");
            picked.add(s);
        }
        if(style==InterchangeLayout.Style.DIAMOND)
            throw new IllegalArgumentException("既有主路模式请使用“菱形”，选择上层高架和下层道路");
        if(style==InterchangeLayout.Style.SPUI)return existingDiamond(player,store,tag,picked);
        var first=picked.get(0);var second=picked.get(1);Crossing hit=null;
        outer:for(var a:candidates(store,first))for(var b:candidates(store,second)){
            if(a.edge().alignment().equals(b.edge().alignment()))continue;
            var contact=intersection(a,b);if(contact!=null){hit=contact;first=a;second=b;break outer;}
        }
        if(hit==null)throw new IllegalArgumentException("主路 A、B 的水平投影没有交点");
        var center=hit.at();var sources=new LinkedHashMap<UUID,RoadGraph.Segment>();sources.put(first.edge().id(),first);sources.put(second.edge().id(),second);
        for(int i=2;i<picked.size();i++){
            var closest=candidates(store,picked.get(i)).stream().min(Comparator.comparingDouble(s->distance(s.ribbon().station(station(s.ribbon(),center)).center(),center))).orElseThrow();
            sources.put(closest.edge().id(),closest);
        }
        for(var s:List.copyOf(sources.values()))adjacent(store,sources,s,center);
        var arms=new ArrayList<Arm>();var before=new LinkedHashMap<>(sources);
        for(var s:sources.values()){
            var path=s.ribbon();double d=station(path,center);
            if(distance(path.station(d).center(),center)>Math.max(2,s.edge().profile().width()/2))throw new IllegalArgumentException("所选道路未汇入同一交点");
            var chunks=d<.05||d>path.length()-.05?List.of(s):RoadJunctions.splitAtMeters(s,d);
            for(var part:chunks){
                boolean starts=distance(part.start().position(),center)<distance(part.end().position(),center);
                var at=starts?part.start():part.end();var end=starts?part.end():part.start();
                var dir=starts?part.curve().tangent(0):part.curve().tangent(1).mul(-1);
                var chain=new ArrayList<RoadGraph.Segment>();chain.add(part);
                var current=s;var cursor=end;
                while(store.spatial.incident(cursor.id()).size()==2){
                    var id=current.edge().id();var next=store.spatial.incident(cursor.id()).stream().filter(x->!x.equals(id)).findFirst().orElseThrow();
                    var peer=store.graph.segment(next);
                    if(!peer.edge().alignment().equals(s.edge().alignment())||before.containsKey(next)||!eligible(peer))break;
                    chain.add(peer);before.put(next,peer);cursor=peer.start().id().equals(cursor.id())?peer.end():peer.start();current=peer;
                }
                arms.add(new Arm(s.edge().id(),chain,at,unit(dir)));
            }
        }
        if(arms.size()!=style.arms)throw new IllegalArgumentException("当前交点识别出 "+arms.size()+" 个路臂，请选择对应向数");
        double firstAngle=angle(arms.get(0).direction());arms.sort(Comparator.comparingDouble(a->angle(a.direction())));
        for(int i=0;i<arms.size();i++){
            double a=angle(arms.get(i).direction()),b=angle(arms.get((i+1)%arms.size()).direction());
            if(((b-a+2*Math.PI)%(2*Math.PI))<Math.toRadians(25)-1e-7)throw new IllegalArgumentException("相邻路臂夹角不足 25°");
        }
        var localPorts=InterchangeLayout.portPositions(style,mirror);
        tag.put("DesignCenter",GraphStorage.point(center));tag.putDouble("DesignAngle",siteAngle(arms,localPorts,firstAngle-Math.PI));
        boolean left=leftTraffic(arms);
        var plan=InterchangeLayout.place(style,owner,center,tag.getDouble("DesignAngle"),mirror,loops,left);
        var ports=new ArrayList<>(plan.ports());ports.sort(Comparator.comparingDouble(n->angle(n.position().sub(center))));
        int best=0;double error=Double.POSITIVE_INFINITY;
        for(int shift=0;shift<arms.size();shift++){
            double sum=0;for(int k=0;k<arms.size();k++)sum+=arms.get(k).direction().distance(unit(ports.get((k+shift)%ports.size()).position().sub(center)));
            if(sum<error){error=sum;best=shift;}
        }
        var axes=new ArrayList<Axis>(Collections.nCopies(arms.size(),null));
        for(int i=0;i<arms.size();i++){
            int j=Math.floorMod((mapping.length==0?i:mapping[i])+best,ports.size());
            axes.set(j,Axis.of(arms.get(i),ports.get(j),plan));
        }
        var fitted=adapt(plan,center,axes,tag.getBoolean("AllowLowering"));
        for(int j=0;j<ports.size();j++)ports.set(j,fitted.ports().get(plan.ports().indexOf(ports.get(j))));
        plan=InterchangeLayout.trumpetToll(fitted,tag.getBoolean("TrumpetToll"));
        var locations=new ListTag();for(var port:plan.ports())locations.add(GraphStorage.point(port.position()));tag.put("FittedPorts",locations);
        var result=new ArrayList<>(plan.roads());var impact=new ListTag();var pairing=new ListTag();
        for(int i=0;i<arms.size();i++){
            var arm=arms.get(i);int pick=Math.floorMod((mapping.length==0?i:mapping[i])+best,ports.size());
            var port=ports.get(pick);var axis=axes.get(pick);var end=arm.center();
            var description=new CompoundTag();description.putUUID("Road",arm.source());description.putInt("Port",plan.ports().indexOf(port)+1);pairing.add(description);
            // The fitted port may move outward when the selected main road is
            // wider, or follow a curved surveyed axis. The old template radius
            // can then put the exterior endpoint behind the new port.
            double extent=axis.meter(port.position()),traveled=0;boolean joined=false;
            var main=plan.roads().stream().filter(s->!s.edge().profile().roadClass().connector()&&(s.start().id().equals(port.id())||s.end().id().equals(port.id()))).findFirst().orElseThrow();
            var mainPath=main.ribbon();boolean tip=main.start().id().equals(port.id());
            var inside=mainPath.station(tip?Math.min(1,mainPath.length()):Math.max(0,mainPath.length()-1)).center();
            var portTangent=port.position().sub(inside);portTangent=portTangent.mul(1/Math.max(1e-7,distance(port.position(),inside)));
            // A fitted template can end many metres beside a skew surveyed
            // alignment. A fixed forty-metre run then turns that lateral gap
            // into a short S bend. Find space on the actual alignment before
            // selecting/splitting an exterior work section.
            double joinStation=approachStation(axis,port.position(),portTangent);
            for(var road:arm.pieces()){
                boolean forward=road.start().id().equals(end.id());end=forward?road.end():road.start();
                if(joined){result.add(road);continue;}
                var path=road.ribbon();double begin=traveled;traveled+=path.length();
                if(joinStation>traveled+1e-7)continue;
                checkPortTraffic(i,road,forward,left);
                double offset=Math.max(0,Math.min(path.length(),joinStation-begin));
                double d=forward?offset:path.length()-offset;
                var pieces=d>.1&&d<path.length()-.1?RoadJunctions.splitAtMeters(road,d):List.of(road);
                var near=pieces.get(forward?0:pieces.size()-1);
                var fixed=forward?near.end():near.start();
                description.put("ArmEnd",GraphStorage.point(fixed.position()));
                var tangent=forward?near.curve().tangent(1):near.curve().tangent(0).mul(-1);
                var connection=approach(port.position(),fixed.position(),portTangent,tangent);
                result.add(near.reshaped(forward?port:fixed,forward?fixed:port,forward?connection.out():connection.in(),forward?connection.in():connection.out()));
                if(pieces.size()==2)result.add(pieces.get(forward?1:0));joined=true;
            }
            if(!joined){
                if(!tag.getBoolean("AdjustEndpoints"))
                    throw new IllegalArgumentException("端点固定，接坡空间不足。请延长主路或开启自动调整端点。路臂 "+(i+1)+" 约 "+Math.round(traveled)+" 米，模板端口距中心约 "+Math.round(extent)+" 米。");
                if(store.spatial.incident(end.id()).stream().anyMatch(id->!before.containsKey(id))||end.socket()!=null)
                    throw new IllegalArgumentException("路臂外端已有接线，自动延长会移动该接点");
                var outer=arm.pieces().get(arm.pieces().size()-1);boolean forward=outer.end().id().equals(end.id());
                checkPortTraffic(i,outer,forward,left);
                double target=Math.max(48,Math.max(traveled-extent,Math.abs(end.position().y()-port.position().y())*16));
                // This is a free outer node: both its position and direction
                // may adapt. Continue the fitted port instead of immediately
                // bending back to the superseded source line and its tangent.
                var connection=extendedApproach(port.position(),end.position(),portTangent,target,tag.getBoolean("AllowLowering"));
                var extension=connection.end();
                description.put("ArmEnd",GraphStorage.point(extension));
                var far=new RoadGraph.Node(end.id(),extension,end.rules(),null,end.signals(),end.curveCut(),end.oneSide(),end.mainPort(),end.furniture());
                result.add(outer.reshaped(forward?port:far,forward?far:port,forward?connection.out():connection.in(),forward?connection.in():connection.out()));
            }
        }
        var unchanged=new HashSet<UUID>();
        for(var road:result)if(road.equals(before.get(road.edge().id())))unchanged.add(road.edge().id());
        result.removeIf(road->unchanged.contains(road.edge().id()));before.keySet().removeAll(unchanged);
        for(var road:before.values()){EditorServer.requireOwner(player,road);var row=new CompoundTag();row.putUUID("Id",road.edge().id());impact.add(row);}
        tag.put("RingImpact",impact);tag.put("InterchangePairs",pairing);
        return new EditHistory.Change(UUID.randomUUID(),List.copyOf(before.values()),result);
    }
    private static EditHistory.Change existingDiamond(net.minecraft.server.level.ServerPlayer player,GraphStorage store,CompoundTag tag,List<RoadGraph.Segment> picked){
        if(picked.size()!=2)throw new IllegalArgumentException("菱形只需选择上下两条主路：上层高架和下层道路");
        var sources=new LinkedHashMap<UUID,RoadGraph.Segment>();
        for(var road:picked)for(var part:candidates(store,road)){
            if(!eligible(part))throw new IllegalArgumentException("所选主路包含其他立交、收费站或接入设施，请选择完整普通主路");
            sources.put(part.edge().id(),part);
        }
        var context=new LinkedHashMap<>(sources);
        for(var road:sources.values())for(var node:List.of(road.start(),road.end()))for(var id:store.spatial.incident(node.id())){
            var neighbor=store.graph.segment(id);if(neighbor!=null)context.put(id,neighbor);
        }
        double range=tag.contains("DiamondRange")?tag.getDouble("DiamondRange"):600;
        var plan=ExistingDiamondLayout.place(List.copyOf(sources.values()),context.values(),picked.get(0),picked.get(1),player.getUUID(),range);
        tag.put("DesignCenter",GraphStorage.point(plan.center()));tag.putDouble("DesignAngle",0);
        var locations=new ListTag();for(var port:plan.ports())locations.add(GraphStorage.point(port.position()));tag.put("FittedPorts",locations);
        var before=new LinkedHashMap<>(sources);var after=new ArrayList<RoadGraph.Segment>();var previewContext=new ListTag();
        var unchanged=new HashSet<UUID>();
        for(var road:plan.roads()){
            if(road.equals(sources.get(road.edge().id()))){unchanged.add(road.edge().id());previewContext.add(GraphStorage.writeSegment(road));}
            else after.add(road);
        }
        before.keySet().removeAll(unchanged);
        for(var road:context.values())if(!sources.containsKey(road.edge().id()))previewContext.add(GraphStorage.writeSegment(road));
        tag.put("DiamondContext",previewContext);
        var impact=new ListTag();for(var road:before.values()){
            EditorServer.requireOwner(player,road);var item=new CompoundTag();item.putUUID("Id",road.edge().id());impact.add(item);
        }
        tag.put("RingImpact",impact);var pairing=new ListTag();
        for(int i=0;i<2;i++){
            var road=picked.get(i);var row=new CompoundTag();row.putUUID("Road",road.edge().id());
            row.putInt("Port",i+1);row.put("ArmEnd",GraphStorage.point(road.ribbon().station(road.ribbon().length()/2).center()));
            row.putString("Label",road.edge().alignment().equals(plan.upper())?"上层高架":"下层道路 · "+plan.junctionCount()+" 个路口"+(plan.createdJunction()?"（自动生成）":"（沿用）"));pairing.add(row);
        }
        tag.put("InterchangePairs",pairing);
        return new EditHistory.Change(UUID.randomUUID(),List.copyOf(before.values()),List.copyOf(after));
    }
    private static boolean leftTraffic(List<Arm> arms){
        Boolean left=null;
        for(int i=0;i<arms.size();i++){
            var arm=arms.get(i);var road=arm.pieces().get(0);
            boolean here=trafficSide(road,road.start().id().equals(arm.center().id()),"路臂 "+(i+1));
            if(left!=null&&left!=here)throw new IllegalArgumentException("路臂 "+(i+1)+" 与路臂 1 通行侧相反，连接两臂的匝道无法同时顺向接入");
            left=here;
        }
        return Boolean.TRUE.equals(left);
    }
    private static boolean trafficSide(RoadGraph.Segment road,boolean outward,String label){
        var lanes=LaneTapers.lanes(road.edge().profile());
        var incoming=outward?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
        if(lanes.stream().noneMatch(l->l.flow()==incoming))throw new IllegalArgumentException(label+" 没有驶入立交的机动车道");
        if(lanes.stream().noneMatch(l->l.flow()!=incoming))throw new IllegalArgumentException(label+" 没有驶出立交的机动车道");
        var first=lanes.get(0).flow();var last=lanes.get(lanes.size()-1).flow();
        if(first==last)throw new IllegalArgumentException(label+" 两侧最外机动车道同向，另一方向的匝道无法顺向接入");
        return first==CrossSection.Flow.FORWARD;
    }
    private static void checkPortTraffic(int arm,RoadGraph.Segment road,boolean outward,boolean left){
        String label="路臂 "+(arm+1)+" 的实际接回路段";
        if(trafficSide(road,outward,label)!=left)throw new IllegalArgumentException(label+" 与中心通行侧相反，无法顺向接入");
    }
    /** Express a surveyed cross section in the opposite station direction while keeping
     * every physical lane, fixture side and permission marking in the same place. */
    private static CrossSection oppositeFrame(CrossSection section){
        var bands=new ArrayList<CrossSection.Band>();
        for(int i=section.bands().size()-1;i>=0;i--){
            var b=section.bands().get(i);
            var flow=switch(b.direction()){case FORWARD->CrossSection.Flow.REVERSE;case REVERSE->CrossSection.Flow.FORWARD;case NONE,BOTH->b.direction();};
            bands.add(new CrossSection.Band(b.id(),b.kind(),flow,b.width(),b.height(),b.material(),b.planting(),b.spacing(),b.tactile()));
        }
        var paint=new HashMap<String,RoadPaint.Style>();
        section.markings().forEach((key,style)->{
            var pattern=switch(style.pattern()){
                case WHITE_SD->RoadPaint.Pattern.WHITE_DS;case WHITE_DS->RoadPaint.Pattern.WHITE_SD;
                case YELLOW_SD->RoadPaint.Pattern.YELLOW_DS;case YELLOW_DS->RoadPaint.Pattern.YELLOW_SD;
                default->style.pattern();
            };
            paint.put(key,new RoadPaint.Style(pattern,style.width()));
        });
        var lights=section.lighting();
        var side=switch(lights.side()){case LEFT->StreetLights.Side.RIGHT;case RIGHT->StreetLights.Side.LEFT;default->lights.side();};
        var bridge=section.bridge();
        var extension=switch(bridge.extension()){case START->BridgeDesign.Extension.END;case END->BridgeDesign.Extension.START;default->bridge.extension();};
        return new CrossSection(section.id(),section.version(),bands,section.dashedCenter(),paint,section.roadClass(),section.medianConversion(),
            new StreetLights.Config(side,lights.spacing(),lights.sidewalk()),new BridgeDesign.Settings(bridge.type(),bridge.span(),bridge.rise(),
            bridge.maxGrade(),bridge.tunnelDepth(),extension,bridge.tunnelWall()),section.speedLimit(),section.roadName());
    }
    /** Cubic handles retain the surveyed grade as well as the horizontal heading. */
    static RoadCurve approach(Point3 from,Point3 to,Point3 departure,Point3 arrival){
        double reach=distance(from,to)/3;
        var out=departure.mul(reach/Math.max(1e-8,Math.hypot(departure.x(),departure.z())));
        var in=arrival.mul(reach/Math.max(1e-8,Math.hypot(arrival.x(),arrival.z())));
        return new RoadCurve(from,from.add(out),to.sub(in),to);
    }
    /** A movable outer end needs no lateral return to an alignment that was removed. */
    static RoadCurve extendedApproach(Point3 port,Point3 oldEnd,Point3 departure,double run,boolean allowLowering){
        double horizontal=Math.max(1e-8,Math.hypot(departure.x(),departure.z()));
        var delta=departure.mul(run/horizontal);var end=port.add(delta);
        if(!allowLowering&&end.y()<oldEnd.y())end=new Point3(end.x(),oldEnd.y(),end.z());
        var arrival=new Point3(departure.x()/horizontal,(end.y()-port.y())/run,departure.z()/horizontal);
        return approach(port,end,departure,arrival);
    }
    /** Locate a genuinely gentle connection, not merely an endpoint beyond the template radius. */
    private static double approachStation(Axis axis,Point3 port,Point3 departure){
        double station=axis.meter(port)+40,step=Math.max(8,axis.profile().width()/2);
        for(int tries=0;tries<2048&&station<=axis.path().length()+1e-7;tries++,station+=step){
            var end=axis.at(station);var arrival=axis.at(station+.1).sub(axis.at(Math.max(0,station-.1)));
            if(distance(port,end)<40||distance(port,end)<Math.abs(port.y()-end.y())*12)continue;
            if(approachFits(approach(port,end,departure,arrival),axis.profile().width()))return station;
        }
        return Double.POSITIVE_INFINITY;
    }
    static boolean approachFits(RoadCurve curve,double width){
        var chord=curve.end().sub(curve.start());double length=Math.hypot(chord.x(),chord.z());
        if(length<1e-7)return false;
        double radius=Math.max(48,width*4);
        var a=curve.in().sub(curve.out().mul(2)).add(curve.start());
        var b=curve.end().sub(curve.in().mul(2)).add(curve.out());
        for(int i=0;i<=64;i++){
            double t=i/64.;var tangent=curve.tangent(t);double speed=Math.hypot(tangent.x(),tangent.z());
            // Every section advances along the join, and neither endpoint has
            // to turn almost sideways across a wide carriageway.
            if(tangent.x()*chord.x()+tangent.z()*chord.z()<speed*length*.75)return false;
            var acceleration=a.mix(b,t).mul(6);
            if(Math.abs(cross(tangent,acceleration))*radius>speed*speed*speed+1e-7)return false;
        }
        return true;
    }
    /** Sample each selected alignment outwards from the crossing, extrapolating its last tangent for short arms. */
    record Axis(RoadRibbon path,CrossSection profile,double baseWidth,Point3 port){
        Point3 at(double d){
            if(d<=path.length())return path.station(d).center();
            var end=path.station(path.length());var prev=path.stations().get(path.stations().size()-2);
            var delta=end.center().sub(prev.center());return end.center().add(delta.mul((d-path.length())/Math.max(.0001,delta.distance(new Point3(0,0,0)))));
        }
        double meter(Point3 point){
            double d=station(path,point);
            if(d<path.length()-1e-7)return d;
            var end=path.station(path.length()).center();var previous=path.stations().get(path.stations().size()-2).center();
            var direction=end.sub(previous);double horizontal=direction.x()*direction.x()+direction.z()*direction.z();
            double beyond=((point.x()-end.x())*direction.x()+(point.z()-end.z())*direction.z())/Math.max(1e-10,horizontal);
            return path.length()+Math.max(0,beyond)*direction.distance(new Point3(0,0,0));
        }
        Point3 beyond(Point3 fittedPort,double minimumStation,double reserve){
            return at(Math.max(minimumStation,meter(fittedPort))+reserve);
        }
        static Axis of(Arm arm,RoadGraph.Node port,InterchangeLayout.Plan plan){
            var points=new ArrayList<Point3>();var node=arm.center();
            for(var road:arm.pieces()){
                var stations=new ArrayList<>(road.ribbon().stations());boolean forward=node.id().equals(road.start().id());
                if(!forward)Collections.reverse(stations);
                for(var st:stations)if(points.isEmpty()||points.get(points.size()-1).distance(st.center())>.001)points.add(st.center());
                node=forward?road.end():road.start();
            }
            var main=plan.roads().stream().filter(s->s.start().equals(port)||s.end().equals(port)).filter(s->!s.edge().profile().roadClass().connector()).findFirst().orElseThrow();
            var ribbon=main.ribbon();var tip=ribbon.station(main.start().equals(port)?0:ribbon.length());
            var source=arm.pieces().get(0);var profile=source.edge().profile();
            if(source.start().id().equals(arm.center().id())!=main.end().equals(port))profile=oppositeFrame(profile);
            return new Axis(RoadRibbon.fromPoints(points),profile,tip.widthScale()*main.edge().profile().width(),port.position());
        }
    }
    private record Fit(Point3 point,double scale,CrossSection profile){}
    /** Align the whole template before fitting individual approaches, including asymmetric T and Y sites. */
    private static double siteAngle(List<Arm> arms,List<Point3> ports,double preferred){
        double best=preferred,score=Double.POSITIVE_INFINITY;
        for(int shift=0;shift<ports.size();shift++){
            double sin=0,cos=0;
            for(int i=0;i<arms.size();i++){
                double delta=angle(arms.get(i).direction())-angle(ports.get((i+shift)%ports.size()));
                sin+=Math.sin(delta);cos+=Math.cos(delta);
            }
            double yaw=Math.atan2(sin,cos);
            double minOffset=Double.POSITIVE_INFINITY,maxOffset=Double.NEGATIVE_INFINITY;
            for(int i=0;i<arms.size();i++){
                double dy=arms.get(i).center().position().y()-ports.get((i+shift)%ports.size()).y();
                minOffset=Math.min(minOffset,dy);maxOffset=Math.max(maxOffset,dy);
            }
            double cost=arms.size()-Math.hypot(sin,cos)+1e-6*(maxOffset-minOffset)+1e-10*Math.abs(wrapped(yaw-preferred));
            if(cost<score){score=cost;best=yaw;}
        }
        return best;
    }
    private static double wrapped(double a){return Math.atan2(Math.sin(a),Math.cos(a));}
    private static Fit fit(Point3 p,Point3 center,List<Axis> axes,double protectedRadius,double coreScale){
        double theta=angle(p.sub(center)),r=distance(p,center);int right=0;
        while(right<axes.size()&&angle(axes.get(right).port().sub(center))<theta)right++;
        var a=axes.get(Math.floorMod(right-1,axes.size()));var b=axes.get(right%axes.size());
        double aa=angle(a.port().sub(center)),ab=angle(b.port().sub(center));
        double sector=(ab-aa+2*Math.PI)%(2*Math.PI);double t=Math.min(1,((theta-aa+2*Math.PI)%(2*Math.PI))/sector);
        var pa=a.at(r);var pb=b.at(r);
        double da=wrapped(angle(pa.sub(center))-aa),db=wrapped(angle(pb.sub(center))-ab);
        double yaw=theta+da+wrapped(db-da)*t;
        double radius=distance(center,pa)*(1-t)+distance(center,pb)*t;
        // Template elevations encode the separation between crossing movements. Anchor the outer ends to the surveyed elevations.
        var near=t<.5?a:b;
        double offset=wrapped(theta-angle(near.port().sub(center)));
        double along=Math.max(0,r*Math.cos(offset)),across=r*Math.sin(offset);
        var axisPoint=near.at(along);
        var tangent=unit(near.at(along+.1).sub(near.at(Math.max(0,along-.1))));
        double scale=near.profile().width()/near.baseWidth();
        var surveyed=new Point3(axisPoint.x()-tangent.z()*across*scale,p.y(),axisPoint.z()+tangent.x()*across*scale);
        double core=Math.min(1,r/Math.max(12,near.profile().width()));
        double weight=Math.max(0,1-Math.min(t,1-t)*2);weight=weight*weight*(3-2*weight);
        var horizontal=new Point3(center.x()+radius*Math.cos(yaw),p.y(),center.z()+radius*Math.sin(yaw)).mix(surveyed,weight);
        double fade=Math.min(1,r/Math.max(1,distance(center,near.port())));fade=fade*fade*(3-2*fade);
        // A merge occupies both the ramp and its host. Transform their shared footprint by
        // one similarity so that an authored gore cannot cut through a neighboring lane.
        double portDistance=distance(center,near.port());
        double room=portDistance-protectedRadius;
        double blend=room<24?0:Math.max(0,Math.min(1,(r-protectedRadius)/room));
        blend=blend*blend*(3-2*blend);
        var common=new Point3(center.x()+(p.x()-center.x())*coreScale,p.y(),center.z()+(p.z()-center.z())*coreScale);
        double shift=(axisPoint.y()-near.at(0).y())*core+(near.at(0).y()-near.port().y())*fade;
        var target=new Point3(horizontal.x(),p.y()+shift*weight,horizontal.z());
        // Decide once for the complete outer arm. A fraction of an impossible
        // return still makes a short S bend inside the template; reducing its
        // amplitude does not supply the missing approach length. Keep that arm
        // in the protected frame and let the exterior connector make the join.
        var portDelta=near.port().sub(center);
        var commonPort=center.add(new Point3(portDelta.x()*coreScale,portDelta.y(),portDelta.z()*coreScale));
        if(room<3*distance(commonPort,near.at(portDistance)))blend=0;
        var fitted=common.mix(target,blend);
        double width=(1-t)*a.profile().width()/a.baseWidth()+t*b.profile().width()/b.baseWidth();
        // Horizontal fit may be limited by short site arms. Width still has to reach
        // the surveyed profile before the template ends at the unscaled exterior road.
        double widthBlend=Math.max(0,Math.min(1,(r-protectedRadius)/Math.max(1,room)));
        widthBlend=widthBlend*widthBlend*(3-2*widthBlend);
        double sectionScale=Math.min(1.15,coreScale);
        return new Fit(fitted,sectionScale+(width-sectionScale)*widthBlend,near.profile());
    }
    /** Interpolate the surveyed elevation correction between decks so ramps keep their endpoint heights. */
    private static double protectedHeight(Point3 p,Point3 center,List<Axis> axes){
        double lower=Double.NEGATIVE_INFINITY,upper=Double.POSITIVE_INFINITY;
        double lowerLift=0,upperLift=0,lowerProjection=Double.NEGATIVE_INFINITY,upperProjection=Double.NEGATIVE_INFINITY;
        for(var axis:axes){
            var direction=unit(axis.port().sub(center));
            double projection=(p.x()-center.x())*direction.x()+(p.z()-center.z())*direction.z();
            double along=Math.max(0,projection);
            double deck=axis.port().y();
            double lift=axis.at(along).y()-deck;
            if(deck<=p.y()){
                if(deck>lower||deck==lower&&projection>lowerProjection){lower=deck;lowerLift=lift;lowerProjection=projection;}
                else if(deck==lower&&projection==lowerProjection)lowerLift=Math.max(lowerLift,lift);
            }
            if(deck>=p.y()){
                if(deck<upper||deck==upper&&projection>upperProjection){upper=deck;upperLift=lift;upperProjection=projection;}
                else if(deck==upper&&projection==upperProjection)upperLift=Math.max(upperLift,lift);
            }
        }
        if(!Double.isFinite(upper))return p.y()+lowerLift;
        if(!Double.isFinite(lower))return p.y()+upperLift;
        if(upper==lower)return p.y()+lowerLift;
        double t=(p.y()-lower)/(upper-lower);
        return p.y()+lowerLift*(1-t)+upperLift*t;
    }
    private record WeaveShift(Point3 mouth,Point3 delta){}
    /** The 2.2 highway template reuses the shoulder. Keep the outside through lane
     * when the selected road has a narrower shoulder than the baked highway. */
    private static Map<UUID,List<WeaveShift>> weavingShifts(InterchangeLayout.Plan plan,Point3 center,List<Axis> axes,double scale){
        var result=new HashMap<UUID,List<WeaveShift>>();
        var loops=new HashMap<UUID,UUID>();
        for(var road:plan.roads())if(road.edge().interchange().name().endsWith(" 环绕")){
            loops.put(road.start().id(),road.edge().alignment());loops.put(road.end().id(),road.edge().alignment());
        }
        for(var road:plan.roads()){
            int inner=InterchangeLayout.weavingSide(road.edge().profile());if(inner==0)continue;
            var path=road.ribbon();
            for(var node:List.of(road.start(),road.end())){
                var st=path.station(node==road.start()?0:path.length());
                var outward=new Point3(-inner*st.rightX(),0,-inner*st.rightZ());
                var along=new Point3(st.rightZ(),0,-st.rightX());
                var p=node.position();if((p.x()-center.x())*along.x()+(p.z()-center.z())*along.z()<0)along=along.mul(-1);
                var dir=along;
                var axis=axes.stream().max(Comparator.comparingDouble(a->{
                    var v=unit(a.port().sub(center));return v.x()*dir.x()+v.z()*dir.z();
                })).orElseThrow();
                var main=plan.roads().stream().filter(s->!s.edge().profile().roadClass().connector())
                    .filter(s->s.start().position().equals(axis.port())||s.end().position().equals(axis.port())).findFirst().orElseThrow();
                var ms=main.ribbon().stations().get(0);boolean positive=ms.rightX()*outward.x()+ms.rightZ()*outward.z()>0;
                double at=-axis.profile().width()/2,outer=0;
                for(var band:axis.profile().bands()){
                    if(band.kind()==CrossSection.Kind.MOTOR||band.kind()==CrossSection.Kind.BUS)outer=Math.max(outer,positive?at+band.width():-at);
                    at+=band.width();
                }
                double offset=(p.x()-center.x())*outward.x()+(p.z()-center.z())*outward.z();
                double move=Math.max(0,outer*axis.baseWidth()/axis.profile().width()+st.widthScale()*road.edge().profile().width()/2-.2-offset);
                if(!TrafficSignals.slowPath(axis.profile())&&!InterchangeLayout.hasEmergencyShoulder(axis.profile(),positive?1:-1)){
                    // The collector shares the surveyed motor edge, but the
                    // adjoining loops still live in the scaled template.
                    double edge=InterchangeLayout.fanEdge(axis.profile(),positive?1:-1);
                    move=(edge+Math.min(1.15,scale)*st.widthScale()*road.edge().profile().width()/2)/scale-offset;
                }
                var shift=new WeaveShift(p,outward.mul(move));
                result.computeIfAbsent(road.edge().id(),k->new ArrayList<>()).add(shift);
                var loop=loops.get(node.id());
                if(loop!=null&&Math.abs(move)>1e-6)result.computeIfAbsent(loop,k->new ArrayList<>()).add(shift);
            }
        }
        return result;
    }
    private static Point3 shiftWeave(Point3 p,RoadGraph.Edge edge,Map<UUID,List<WeaveShift>> shifts){
        var ends=shifts.get(edge.id());
        if(ends!=null){
            var a=ends.get(0);var b=ends.get(1);
            return p.add(a.delta().mix(b.delta(),Math.min(1,p.distance(a.mouth())/a.mouth().distance(b.mouth()))));
        }
        for(var mouth:shifts.getOrDefault(edge.alignment(),List.of())){
            // Keep the first/last fitted interval rigid with the collector.
            // Starting the fade at the node rotates its first sampled chord,
            // so two joined end frames form a thin overlapping wedge even
            // though their centers and their original template faces meet.
            double t=Math.max(0,1-Math.max(0,p.distance(mouth.mouth())-FIT_STEP)/32);
            p=p.add(mouth.delta().mul(t*t*(3-2*t)));
        }
        return p;
    }
    private static List<Double> hostStations(RampMouths.Mouth mouth,double first,double span,int count,double spacing){
        if(span<1e-7)return null;
        // Use the common host station grid through the widening. Locally
        // subdividing unrelated template chords can put nominal and fitted
        // inside edges on opposite sides of a host work strip.
        var steps=new ArrayList<Double>();
        double a=mouth.hostAt(first).length(),b=mouth.hostAt(first+span).length();
        double lo=Math.min(a,b),hi=Math.max(a,b);
        for(double x=Math.ceil(lo/spacing)*spacing;x<hi-1e-5;x+=spacing){
            if(x<=lo+1e-5)continue;
            double f=(x-a)/(b-a);steps.add(mouth.start()?f:1-f);
        }
        if(steps.size()<count-1)return null;
        Collections.sort(steps);steps.add(1d);
        return steps;
    }
    // A short stem ends at a shared fork. On a wider surveyed host the
    // template fork can itself be inside a through lane. Fit the whole stem,
    // then carry that same displacement onto BOTH movements at the fork.
    private record ForkFan(double length,double scale,double full,double rise,double turn){
        List<Double> stations(RampMouths.Mouth mouth,double meter,double span,int count){
            double first=mouth.start()?meter:length-meter-span;
            if(first*scale>=18&&first+span<=length-turn)return null;
            return hostStations(mouth,first,span,count,.5);
        }
        double bend(double d){
            double t=Math.max(0,1-(length-d)/turn);
            return rise*t*t;
        }
    }
    private static double lateral(RampMouths.Mouth mouth,double d){
        var host=mouth.hostAt(d);
        return mouth.side()*RampMouths.dot(mouth.rampAt(d).center().sub(host.center()),new Point3(host.rightX(),0,host.rightZ()));
    }
    private static ForkFan forkFan(RampMouths.Mouth mouth,CrossSection profile,double scale,Map<UUID,Point3> forks){
        var run=mouth.ramp();double length=run.path().length();
        double full=run.profile().width()*Math.min(1.15,scale);
        var end=mouth.hostAt(length);var outward=new Point3(end.rightX(),0,end.rightZ()).mul(mouth.side());
        double fork=lateral(mouth,length)*scale;
        double lane=InterchangeLayout.surveyedFan(profile,mouth.side(),length*scale,length*scale,full).center();
        // Preserve the template's outward sweep relative to the parallel
        // section, including when the retained motor edge moves outwards.
        double rise=Math.max(fork-lane,fork-lateral(mouth,length/2)*scale);
        var tangent=RampMouths.tangent(mouth.rampAt(length)).mul(mouth.start()?1:-1);
        // Match the outgoing lateral derivative with a tangent parabola,
        // starting after the full-width auxiliary lane has opened.
        double slope=scale*RampMouths.dot(tangent,outward);
        if(slope<=1e-7||rise<=1e-7||length*scale<=18)return null;
        double turn=Math.min(length-18/scale,2*rise/slope);
        var node=mouth.start()?run.pieces().get(run.pieces().size()-1).end():run.pieces().get(0).start();
        forks.put(node.id(),outward.mul(lane+rise-fork));
        return new ForkFan(length,scale,full,rise,turn);
    }
    private static Point3 followFork(Point3 point,Point3 shift,double d){
        // The movements still share pavement beyond the node. Keep that
        // first 120 m rigid, then return to each template over the next 120 m.
        if(shift==null||d>=240)return point;
        double t=Math.max(0,(d-120)/120);
        return point.add(shift.mul(1-t*t*(3-2*t)));
    }
    // Beyond a widening, the surveyed width can consume the complete
    // gap to the ramp. Keep room for both decks in the common horizontal
    // frame so the fan does not have to return across a through lane.
    private static double departureScale(RampMouths.Layout geometry,Point3 center,List<Axis> axes,double radius,double scale){
        double minimum=scale;
        for(var mouth:geometry.mouths()){
            var ramp=mouth.ramp();
            if(mouth.host().laneConnector()||ramp.path().length()<150||mouth.rampAt(0).widthScale()>=.94||
                    InterchangeLayout.weavingSide(ramp.profile())!=0)continue;
            var h=mouth.hostAt(0);
            var profile=fit(h.center(),center,axes,radius,scale).profile();
            if(TrafficSignals.slowPath(profile)||InterchangeLayout.hasEmergencyShoulder(profile,mouth.side()))continue;
            double offset=lateral(mouth,90);
            double half=ramp.profile().width()/2;
            if(offset<=half)continue;
            // Expand the horizontal frame only where the original outer
            // trace would run into the retained through pavement. The ramp
            // profile keeps its original upper scale bound.
            double edge=profile.width()/2+1;
            minimum=Math.max(minimum,Math.min(edge/(offset-half),(edge+1.15*half)/offset));
        }
        return minimum;
    }
    static InterchangeLayout.Plan adapt(InterchangeLayout.Plan plan,Point3 center,List<Axis> axes,boolean allowLowering){
        double protectedRadius=plan.roads().stream().filter(r->r.edge().profile().roadClass().connector())
            .flatMap(r->r.edge().interchange().knots().stream()).mapToDouble(k->distance(k.point(),center)+k.width()/2+2).max().orElse(0);
        double coreScale=Math.max(.85,Math.min(1.15,axes.stream().mapToDouble(a->a.profile().width()/a.baseWidth()).average().orElse(1)));
        var geometry=RampMouths.layout(plan.roads());
        coreScale=departureScale(geometry,center,axes,protectedRadius,coreScale);
        var weaves=weavingShifts(plan,center,axes,coreScale);
        // The default highway template has a three-metre shoulder cap. A surveyed
        // ordinary road must keep its own lane widths and start the fan at its motor edge.
        var fans=new HashMap<UUID,List<RampMouths.Mouth>>();var surveyed=new HashSet<UUID>();
        var stems=new HashMap<UUID,ForkFan>();var forks=new HashMap<UUID,Point3>();
        var ramps=new HashMap<UUID,RampMouths.Alignment>();
        var degree=new HashMap<UUID,Integer>();
        var departures=new IdentityHashMap<RampMouths.Mouth,InterchangeLayout.Departure>();
        for(var run:geometry.alignments()){
            var edge=run.pieces().get(0).edge();
            if(!run.laneConnector())continue;
            ramps.put(edge.alignment(),run);
            degree.merge(run.pieces().get(0).start().id(),1,Integer::sum);
            degree.merge(run.pieces().get(run.pieces().size()-1).end().id(),1,Integer::sum);
        }
        for(var mouth:geometry.mouths()){
            var host=mouth.host();var ramp=mouth.ramp();
            // Only the collector itself uses weavingShifts. Other ramps in
            // the same layout still need a fan on their surveyed main.
            if(host.laneConnector()||mouth.rampAt(0).widthScale()>=.94||InterchangeLayout.weavingSide(ramp.profile())!=0)continue;
            var profile=fit(mouth.hostAt(0).center(),center,axes,protectedRadius,coreScale).profile();
            if(TrafficSignals.slowPath(profile)||InterchangeLayout.hasEmergencyShoulder(profile,mouth.side()))continue;
            var id=ramp.pieces().get(0).edge().alignment();
            var other=mouth.start()?ramp.pieces().get(ramp.pieces().size()-1).end():ramp.pieces().get(0).start();
            var stem=degree.get(other.id())>2&&ramp.path().length()<105?forkFan(mouth,profile,coreScale,forks):null;
            if(stem!=null)stems.put(id,stem);
            else{
                var h=mouth.hostAt(0);
                var outward=new Point3(h.rightX(),0,h.rightZ()).mul(mouth.side());
                double edge=InterchangeLayout.fanEdge(profile,mouth.side());
                var curve=InterchangeLayout.departure(ramp.path(),mouth.start(),h.center(),outward,coreScale,edge,ramp.profile().width()*Math.min(1.15,coreScale));
                if(curve!=null)departures.put(mouth,curve);
            }
            surveyed.add(host.pieces().get(0).edge().alignment());
            fans.computeIfAbsent(ramp.pieces().get(0).edge().alignment(),key->new ArrayList<>()).add(mouth);
        }
        var mapped=new HashMap<UUID,RoadGraph.Node>();var roads=new ArrayList<RoadGraph.Segment>();
        for(var s:plan.roads()){
            var raw=s.edge().interchange();var knots=new ArrayList<InterchangeLayout.Knot>();var reference=new ArrayList<InterchangeLayout.Knot>();boolean ramp=s.edge().profile().roadClass().connector();
            var profile=ramp||raw.junctionFill()?s.edge().profile():fit(raw.knots().get(raw.knots().size()/2).point(),center,axes,protectedRadius,coreScale).profile();
            // The site's horizontal scale is not a lane-width setting. Keep a
            // surveyed corridor intact where a fan or a direct landing
            // depends on its motor edge.
            boolean fullProfile=!ramp&&!raw.junctionFill()&&(surveyed.contains(s.edge().alignment())||TrafficSignals.slowPath(profile));
            var approaches=fans.getOrDefault(s.edge().alignment(),List.of());double meter=s.edge().paintPhase();
            var run=ramps.get(s.edge().alignment());var stem=stems.get(s.edge().alignment());
            for(int i=0;i<raw.knots().size();i++){
                var k=raw.knots().get(i);var prev=i==0?k:raw.knots().get(i-1);
                // A rotated 80 m straight may measure a few ulps longer.
                // Keep the same ten host strips at every orientation.
                double roundoff=surveyed.contains(s.edge().alignment())?1e-7:0;
                double span=k.point().distance(prev.point()),base=meter;
                int count=Math.max(1,(int)Math.ceil((span-roundoff)/FIT_STEP));
                var steps=stem==null?null:stem.stations(approaches.get(0),base,span,count);
                if(stem==null)for(var mouth:approaches){
                    var curve=departures.get(mouth);
                    double first=mouth.start()?meter:mouth.ramp().path().length()-meter-span;
                    if(curve!=null&&curve.curved(first,first+span)){
                        // Width changes rapidly only at the tip. Beyond it,
                        // match the much gentler centreline on a coarser
                        // subset of the same host grid.
                        double spacing=first*curve.scale()<18?.5:2;
                        steps=hostStations(mouth,first,span,count,spacing);
                    }
                }
                if(steps!=null)count=steps.size();
                for(int j=1;j<=count;j++){
                    double t=steps==null?(double)j/count:steps.get(j-1);var pos=j==count?k.point():prev.point().mix(k.point(),t);
                    reference.add(new InterchangeLayout.Knot(pos,prev.width()+(k.width()-prev.width())*t));
                    pos=shiftWeave(pos,s.edge(),weaves);
                    var fit=fit(pos,center,axes,protectedRadius,coreScale);
                    var point=fit.point();
                    if(!allowLowering){
                        double minY=protectedHeight(pos,center,axes);
                        if(point.y()<minY)point=new Point3(point.x(),minY,point.z());
                    }
                    double width=prev.width()+(k.width()-prev.width())*t;
                    width*=fullProfile?profile.width()/s.edge().profile().width():fit.scale();
                    meter=steps==null?meter+span/count:base+span*t;
                    if(!forks.isEmpty()&&run!=null&&stem==null){
                        point=followFork(point,forks.get(run.pieces().get(0).start().id()),meter);
                        point=followFork(point,forks.get(run.pieces().get(run.pieces().size()-1).end().id()),run.path().length()-meter);
                    }
                    for(var mouth:approaches){
                        double distance=mouth.start()?meter:mouth.ramp().path().length()-meter;
                        double reach=Math.min(80,mouth.ramp().path().length()/2);
                        var curve=departures.get(mouth);
                        if(stem==null&&distance>=(curve!=null?curve.end():reach))continue;
                        var row=RampMouths.project(mouth.host().path(),pos).station();
                        var main=fit(row.center(),center,axes,protectedRadius,coreScale);
                        var axis=new Point3(row.rightX(),0,row.rightZ());
                        InterchangeLayout.Fan fan;
                        if(curve!=null)fan=curve.at(distance);
                        else if(stem!=null)fan=InterchangeLayout.surveyedFan(main.profile(),mouth.side(),distance*stem.scale(),stem.length()*stem.scale(),stem.full());
                        else fan=InterchangeLayout.surveyedFan(main.profile(),mouth.side(),distance,reach,mouth.ramp().profile().width()*fit.scale());
                        width=fan.width();
                        double lateral=mouth.side()*RampMouths.dot(point.sub(main.point()),axis);
                        if(stem!=null||curve!=null){
                            point=point.add(axis.mul(mouth.side()*(fan.center()+(stem==null?0:stem.bend(distance))-lateral)));
                            continue;
                        }
                        double weight=Math.min(1,Math.max(0,(distance-18)/Math.max(1,reach-18)));
                        weight*=weight*(3-2*weight);
                        double correction=fan.center()-lateral;
                        point=point.add(axis.mul(mouth.side()*(correction<0?correction*(1-weight):correction)));
                    }
                    knots.add(new InterchangeLayout.Knot(point,width));
                }
            }
            var piece=new InterchangeLayout.Piece(raw.group(),raw.style(),raw.order(),raw.name(),knots,reference,raw.terminalFlags());
            var a=mapped.computeIfAbsent(s.start().id(),id->s.start().moved(knots.get(0).point()));
            var b=mapped.computeIfAbsent(s.end().id(),id->s.end().moved(knots.get(knots.size()-1).point()));
            var out=a.position().mix(knots.get(1).point(),1./3);var in=b.position().mix(knots.get(knots.size()-2).point(),1./3);
            var e=new RoadGraph.Edge(s.edge().id(),s.edge().owner(),a.id(),b.id(),out,in,profile,s.edge().clearance(),s.edge().structure())
                .withAlignment(s.edge().alignment()).withPaintPhase(s.edge().paintPhase()).withInterchange(piece).withRampOptions(s.edge().rampOptions()).withFreeRamp(s.edge().freeRamp());
            roads.add(new RoadGraph.Segment(a,b,e));
        }
        return InterchangeSigns.decorate(InterchangeSlowRoutes.prepare(new InterchangeLayout.Plan(List.copyOf(roads),plan.ports().stream().map(n->mapped.get(n.id())).toList())));
    }
    private static List<RoadGraph.Segment> candidates(GraphStorage store,RoadGraph.Segment first){
        var list=new ArrayList<RoadGraph.Segment>();list.add(first);
        for(var id:store.spatial.alignment(first.edge().alignment()))if(!id.equals(first.edge().id()))list.add(store.graph.segment(id));
        return list;
    }
    private InterchangeEditor(){}
}
