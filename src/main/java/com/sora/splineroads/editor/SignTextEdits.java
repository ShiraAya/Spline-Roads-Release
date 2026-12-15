package com.sora.splineroads.editor;

import com.sora.splineroads.RoadCollisionBlocks;
import com.sora.splineroads.SplineTools;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.*;

/** Right-click text changes use server picking, version checks and the normal road undo history. */
final class SignTextEdits {
    static final double REACH=32;
    enum Kind { JUNCTION, GANTRY, TOLL }
    record Target(Kind kind,UUID road,UUID node,UUID fixture,JunctionFurniture.Key key,double distance){}
    private record Pending(UUID token,ServerLevel level,long expires,Target target,Point3 hit,
                           List<RoadGraph.Segment> before,Map<UUID,Long> versions,List<SignText.Field> fields){}
    private static final Map<UUID,Pending> pending=new HashMap<>();

    static boolean action(String name){return Set.of("openSignText","saveSignText","cancelSignText").contains(name);}
    static void forget(UUID player){pending.remove(player);}
    static void clear(){pending.clear();}
    static void command(ServerPlayer player,GraphStorage store,CompoundTag request,CompoundTag reply){
        String action=request.getString("Action");reply.putBoolean("SignTextReply",true);
        if(action.equals("cancelSignText")){
            var current=pending.get(player.getUUID());
            if(current!=null&&request.hasUUID("Token")&&current.token().equals(request.getUUID("Token")))pending.remove(player.getUUID());
            reply.putBoolean("SignTextCanceled",true);return;
        }
        if(!player.getMainHandItem().is(SplineTools.TEXT_TOOL.get()))throw new IllegalArgumentException("请手持文字工具");
        if(action.equals("openSignText")){open(player,store,reply);return;}
        var draft=pending.get(player.getUUID());
        if(draft==null||draft.level()!=player.serverLevel()||player.serverLevel().getGameTime()>draft.expires()
                ||!request.hasUUID("Token")||!draft.token().equals(request.getUUID("Token")))
            throw new IllegalArgumentException("文字编辑已过期，请重新右键标牌");
        reply.putUUID("Token",draft.token());
        if(point(player.getEyePosition()).distance(draft.hit())>REACH+4)throw new IllegalArgumentException("离标牌太远，请靠近后重新右键");
        checkPosition(player,draft.hit());
        for(var road:draft.before()){
            UUID id=road.edge().id();
            if(store.graph.versionOf(id)!=draft.versions().get(id)||!road.equals(store.graph.segment(id)))
                throw new IllegalArgumentException("标牌或所在道路已被修改，请重新右键");
            EditorServer.requireOwner(player,road);
        }
        if(!request.contains("Words",Tag.TAG_COMPOUND))throw new IllegalArgumentException("缺少标牌文字");
        var words=request.getCompound("Words");var values=new LinkedHashMap<String,String>();
        for(String key:words.getAllKeys()){
            if(!words.contains(key,Tag.TAG_STRING))throw new IllegalArgumentException("标牌文字字段无效");
            values.put(key,words.getString(key));
        }
        values=new LinkedHashMap<>(SignText.validate(draft.fields(),values));
        var change=change(store,draft.target(),draft.before(),values);
        if(!change.before().equals(change.after())){
            List<SpatialRoads.Geometry> updated;
            if(onlyText(change))updated=geometry(store,change);
            else{
                // The validated words may add, remove or resize the physical exit
                // plate. Rebuild its fittings and run the ordinary fixture checks.
                updated=FixtureEdits.geometry(store,change);
                FixtureEdits.validate(player,store,change,updated);
            }
            EditorServer.applyChange(player,store,store.graph.revision(),change,updated);
            store.history.record(player.getUUID(),change);EditorServer.checkpoint(player,change);
        }
        pending.remove(player.getUUID());reply.putBoolean("SignTextSaved",true);reply.putString("Text","标牌文字已保存");
    }
    private static void open(ServerPlayer player,GraphStorage store,CompoundTag reply){
        var eye=player.getEyePosition();var dir=player.getLookAngle();
        var target=pick(store,point(eye),point(dir),REACH);
        if(target==null)throw new IllegalArgumentException("请对准 32 米内可编辑的道路标牌或收费站");
        var hit=eye.add(dir.scale(target.distance()));
        if(occluded(player,store,eye,dir,target.distance()))throw new IllegalArgumentException("标牌被遮挡，请移动到能看见它的位置");
        var before=roads(store,target);for(var road:before)EditorServer.requireOwner(player,road);
        checkPosition(player,point(hit));var fields=fields(store,target);
        if(fields.isEmpty())throw new IllegalArgumentException("这个设施没有可编辑的文字");
        var versions=new HashMap<UUID,Long>();for(var road:before)versions.put(road.edge().id(),store.graph.versionOf(road.edge().id()));
        var draft=new Pending(UUID.randomUUID(),player.serverLevel(),player.serverLevel().getGameTime()+12_000,target,point(hit),before,Map.copyOf(versions),fields);
        pending.put(player.getUUID(),draft);
        reply.putBoolean("SignTextOpen",true);reply.putUUID("Token",draft.token());
        reply.putString("Title",switch(target.kind()){
            case TOLL->"收费站名称";
            case GANTRY->gantry(store,target).kind().label;
            case JUNCTION->target.key().slot()==JunctionFurniture.ADVANCE?"路口指路牌":"道路名称牌";
        });
        var rows=new ListTag();for(var field:fields){
            var row=new CompoundTag();row.putString("Key",field.key());row.putString("Label",field.label());row.putString("Value",field.value());row.putInt("Limit",field.limit());rows.add(row);
        }
        reply.put("Fields",rows);
    }
    private static void checkPosition(ServerPlayer player,Point3 point){
        EditorServer.checkPoint(player,point);var pos=BlockPos.containing(point.x(),point.y(),point.z());
        if(!player.serverLevel().hasChunkAt(pos)||!player.serverLevel().mayInteract(player,pos))throw new IllegalArgumentException("标牌位置未加载或受保护");
    }
    private static Gantries.Gantry gantry(GraphStorage store,Target target){
        return store.spatial.get(target.road()).presented().edge().gantries().stream().filter(g->g.id().equals(target.fixture())).findFirst().orElseThrow();
    }
    static List<SignText.Field> fields(GraphStorage store,Target target){
        if(target.kind()==Kind.TOLL)return SignText.fields(store.graph.segment(target.road()).edge().toll().config());
        if(target.kind()==Kind.GANTRY)return SignText.fields(gantry(store,target),store.graph.segment(target.road()).edge().profile());
        var hub=store.spatial.hub(target.node());
        var sign=hub.furniture().stream().filter(s->s.key().equals(target.key())).findFirst().orElseThrow();
        return SignText.fields(sign,hub);
    }
    static List<RoadGraph.Segment> roads(GraphStorage store,Target target){
        Collection<UUID> ids=target.kind()==Kind.JUNCTION?store.spatial.incident(target.node()):target.kind()==Kind.TOLL?
                store.spatial.alignment(store.graph.segment(target.road()).edge().alignment()):List.of(target.road());
        return ids.stream().sorted().map(store.graph::segment).filter(s->target.kind()!=Kind.TOLL||s.edge().toll()!=null).toList();
    }
    static EditHistory.Change change(GraphStorage store,Target target,List<RoadGraph.Segment> before,Map<String,String> values){
        var after=new ArrayList<RoadGraph.Segment>();RoadGraph.Node changed=null;
        if(target.kind()==Kind.JUNCTION){
            var node=store.graph.node(target.node());var edit=node.furniture().getOrDefault(target.key(),JunctionFurniture.Edit.DEFAULT);
            changed=node.withFurniture(target.key(),SignText.update(edit,values));
        }
        for(var road:before){
            var edge=road.edge();
            if(target.kind()==Kind.JUNCTION){
                after.add(new RoadGraph.Segment(road.start().id().equals(changed.id())?changed:road.start(),road.end().id().equals(changed.id())?changed:road.end(),edge));
            }else if(target.kind()==Kind.GANTRY){
                var signs=new ArrayList<Gantries.Gantry>();boolean found=false;
                for(var g:edge.gantries())if(g.id().equals(target.fixture())){signs.add(SignText.update(g,values,gantry(store,target)));found=true;}else signs.add(g);
                if(!found)throw new IllegalArgumentException("标牌已被移除");
                after.add(new RoadGraph.Segment(road.start(),road.end(),edge.withGantries(signs)));
            }else{
                var p=edge.toll();var config=values.containsKey("name")?p.config().withName(values.get("name")):p.config();
                after.add(new RoadGraph.Segment(road.start(),road.end(),edge.withToll(new TollStation.Piece(config,p.zone(),p.from(),p.to(),p.inline(),p.approachA(),p.axis()))));
            }
        }
        var terrain=TerrainEdits.subset(store.terrain,before);
        return new EditHistory.Change(UUID.randomUUID(),before,after,terrain,terrain,TerrainEdits.Ownership.EMPTY);
    }
    static boolean onlyText(EditHistory.Change change){
        if(change.before().isEmpty()||change.before().size()!=change.after().size()||!change.previous().equals(change.next()))return false;
        boolean different=false;
        for(int i=0;i<change.before().size();i++){
            var a=change.before().get(i);var b=change.after().get(i);
            if(!SignText.sameGeometry(a,b))return false;different|=!a.equals(b);
        }
        return different;
    }
    static List<SpatialRoads.Geometry> geometry(GraphStorage store,EditHistory.Change change){
        var result=new ArrayList<SpatialRoads.Geometry>();
        for(int i=0;i<change.after().size();i++){
            var road=change.after().get(i);var g=store.spatial.get(road.edge().id());
            if(g==null||!g.segment().equals(change.before().get(i)))throw new IllegalStateException("道路已变化，请重新右键标牌");
            result.add(new SpatialRoads.Geometry(road,SignText.overlay(g.presented(),road),g.ribbon(),g.decks(),g.cells(),g.chunks(),g.fixtures(),g.fittings(),g.fixtureCells()));
        }
        return List.copyOf(result);
    }
    static Target pick(GraphStorage store,Point3 eye,Point3 ray,double max){
        var end=eye.add(ray.mul(max));Target found=null;double closest=max+1e-6;
        var nearby=nearby(store,eye,end);
        var hubs=new HashSet<RoadJunctions.Hub>();
        for(var geometry:nearby){
            store.spatial.gatherHubs(geometry,hubs);var road=geometry.presented();var edge=road.edge();
            for(var g:edge.gantries()){
                if(Gantries.hidden(g)||SignText.fields(g,edge.profile()).isEmpty())continue;
                double distance=parts(eye,ray,Gantries.frameParts(g,geometry.ribbon(),edge.profile(),edge.structure()==RoadGraph.Structure.ELEVATED));
                for(var face:Gantries.symbols(g,geometry.ribbon(),edge.profile()))distance=Math.min(distance,triangle(eye,ray,face.a(),face.b(),face.c()));
                if(distance<closest){closest=distance;found=new Target(Kind.GANTRY,edge.id(),null,g.id(),null,distance);}
            }
            if(edge.toll()!=null&&edge.toll().zone()==TollStation.Zone.CORE){
                double distance=parts(eye,ray,TollFurniture.build(road,geometry.ribbon()).parts());
                if(distance<closest){closest=distance;found=new Target(Kind.TOLL,edge.id(),null,null,null,distance);}
            }
        }
        for(var hub:hubs)for(var sign:hub.furniture()){
            if(sign.edit().hidden()||sign.fields().isEmpty())continue;
            double distance=parts(eye,ray,sign.parts());
            for(var face:sign.faces())distance=Math.min(distance,triangle(eye,ray,face.a(),face.b(),face.c()));
            if(distance<closest){closest=distance;found=new Target(Kind.JUNCTION,sign.road(),hub.node().id(),null,sign.key(),distance);}
        }
        return found;
    }
    private static List<SpatialRoads.Geometry> nearby(GraphStorage store,Point3 eye,Point3 end){
        // Default roadside junction boards can extend past the road's indexed chunk.
        // Explicitly moved boards and gantries already have their own spatial coverage.
        return store.spatial.query(Math.min(eye.x(),end.x())-8,Math.min(eye.z(),end.z())-8,
                Math.max(eye.x(),end.x())+8,Math.max(eye.z(),end.z())+8);
    }
    private static boolean occluded(ServerPlayer player,GraphStorage store,Vec3 eye,Vec3 dir,double distance){
        var end=eye.add(dir.scale(distance));var level=player.serverLevel();
        var block=BlockGetter.traverseBlocks(eye,end,level,(world,pos)->RoadCollisionBlocks.terrain(world,pos).getShape(world,pos).clip(eye,end,pos),world->null);
        if(block!=null&&eye.distanceTo(block.getLocation())<distance-.03)return true;
        var road=ContinuousCollision.pick(level,eye,dir,distance);
        if(road!=null&&eye.distanceTo(road)<distance-.03)return true;
        // Synthetic collision blocks were removed from the terrain ray above. Check
        // their real visible geometry as well, including vertical tunnel/noise walls.
        var origin=point(eye);var ray=point(dir);var hubs=new HashSet<RoadJunctions.Hub>();
        for(var geometry:nearby(store,origin,point(end))){
            if(parts(origin,ray,store.spatial.fixtures(geometry.segment().edge().id()))<distance-.03)return true;
            store.spatial.gatherHubs(geometry,hubs);
        }
        for(var hub:hubs){
            if(parts(origin,ray,hub.boards())<distance-.03)return true;
            for(var face:hub.signs())if(triangle(origin,ray,face.a(),face.b(),face.c())<distance-.03)return true;
        }
        var decor=StreetDecorStore.server(level).pickNearby(eye,end);
        if(decor!=null&&decor.hit(eye,end)<distance-.03)return true;
        var entity=ProjectileUtil.getEntityHitResult(level,player,eye,end,new AABB(eye,end).inflate(.5),
                e->e.isPickable()&&!e.isSpectator()&&e.getRootVehicle()!=player.getRootVehicle());
        return entity!=null&&eye.distanceTo(entity.getLocation())<distance-.03;
    }
    private static double parts(Point3 eye,Point3 ray,List<RoadFixtures.Part> parts){
        double at=Double.POSITIVE_INFINITY;
        for(var part:parts){
            if(!part.visible())continue;
            var bottom=part.bottom();var top=part.top();
            at=Math.min(at,quad(eye,ray,bottom.get(0),bottom.get(1),bottom.get(2),bottom.get(3)));
            at=Math.min(at,quad(eye,ray,top.get(0),top.get(1),top.get(2),top.get(3)));
            for(int i=0;i<4;i++){int j=(i+1)%4;at=Math.min(at,quad(eye,ray,bottom.get(i),bottom.get(j),top.get(j),top.get(i)));}
        }
        return at;
    }
    private static double quad(Point3 eye,Point3 ray,Point3 a,Point3 b,Point3 c,Point3 d){return Math.min(triangle(eye,ray,a,b,c),triangle(eye,ray,a,c,d));}
    private static double triangle(Point3 eye,Point3 ray,Point3 a,Point3 b,Point3 c){
        // RoadEnvelope.Deck.ray is a height-field query; sign boards also have vertical faces.
        var edge1=vector(b.sub(a));var edge2=vector(c.sub(a));var direction=vector(ray);
        var h=direction.cross(edge2);double determinant=edge1.dot(h);
        if(Math.abs(determinant)<1e-10)return Double.POSITIVE_INFINITY;
        var s=vector(eye.sub(a));double u=s.dot(h)/determinant;if(u<0||u>1)return Double.POSITIVE_INFINITY;
        var q=s.cross(edge1);double v=direction.dot(q)/determinant;if(v<0||u+v>1)return Double.POSITIVE_INFINITY;
        double distance=edge2.dot(q)/determinant;return distance>=0?distance:Double.POSITIVE_INFINITY;
    }
    private static Vec3 vector(Point3 p){return new Vec3(p.x(),p.y(),p.z());}
    private static Point3 point(Vec3 p){return new Point3(p.x,p.y,p.z);}
    private SignTextEdits(){}
}
