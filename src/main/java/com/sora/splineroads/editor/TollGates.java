package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.*;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.shapes.VoxelShape;

/** One dynamic arm at each existing toll cabinet. Per-lane state is independent of the road mesh. */
public final class TollGates {
    private static final Map<Level,TollGates> active=Collections.synchronizedMap(new WeakHashMap<>());
    private final Set<UUID> closed=new HashSet<>();
    private final Map<UUID,BoomGate> arms=new LinkedHashMap<>();
    private final Map<UUID,TollFurniture.Gate> frames=new HashMap<>();
    private final Map<ServerPlayer,Set<UUID>> sent=new WeakHashMap<>();
    private long revision=-1;
    void load(ListTag list){for(var tag:list)closed.add(NbtUtils.loadUUID(tag));}
    ListTag save(){var list=new ListTag();for(var id:closed)list.add(NbtUtils.createUUID(id));return list;}
    public static Collection<BoomGate> arms(Level level){
        var data=active.get(level);return data==null?List.of():Collections.unmodifiableCollection(data.arms.values());
    }
    private void set(UUID id,boolean open,long time){
        var gate=frames.get(id);
        arms.put(id,new BoomGate(gate.pivot(),gate.axis(),gate.width()+.5,open,time,
                gate.automatic()?BoomGate.Mode.NEARBY:BoomGate.Mode.MANUAL));
        if(open)closed.remove(id);else closed.add(id);
    }
    private void change(ServerLevel level,UUID id,boolean open){
        set(id,open,arms.get(id).reverseAt(level.getGameTime()));GraphStorage.stored(level).setDirty();
        for(var p:level.players())if(sent.getOrDefault(p,Set.of()).contains(id))send(p,id,true);
    }
    private void send(ServerPlayer p,UUID id,boolean add){
        var msg=EditorNetwork.message("tollGate");msg.putUUID("Id",id);
        if(add){
            var frame=frames.get(id);var gate=arms.get(id);
            msg.put("Pivot",GraphStorage.point(frame.pivot()));msg.put("Axis",GraphStorage.point(frame.axis()));
            msg.putDouble("Width",frame.width());msg.putBoolean("Automatic",frame.automatic());
            msg.putBoolean("Open",gate.open);msg.putLong("Time",gate.changedAt);
        }
        EditorNetwork.tell(p,msg);
    }
    public static void receive(Level level,CompoundTag msg){
        var data=active.computeIfAbsent(level,k->new TollGates());var id=msg.getUUID("Id");
        if(!msg.contains("Pivot")){data.frames.remove(id);data.arms.remove(id);data.closed.remove(id);return;}
        data.frames.put(id,new TollFurniture.Gate("",GraphStorage.point(msg.getCompound("Pivot")),
                GraphStorage.point(msg.getCompound("Axis")),msg.getDouble("Width"),msg.getBoolean("Automatic")));
        data.set(id,msg.getBoolean("Open"),msg.getLong("Time"));
    }
    private static BlockPos position(Point3 v){return BlockPos.containing(v.x(),v.y(),v.z());}
    // The boom points across its lane in the signed carriageway frame. Its clockwise
    // perpendicular is downstream, including reverse lanes and rotated stations.
    static boolean approach(TollFurniture.Gate frame,double x,double z,double y){
        var axis=frame.axis();
        double across=x*axis.x()+z*axis.z(),along=x*axis.z()-z*axis.x();
        return across>=.6&&across<=frame.width()+.6&&along>=-12&&along<0&&y>=-2.65&&y<.5;
    }
    private static boolean occupied(ServerLevel level,TollFurniture.Gate frame){
        var p=frame.pivot();var at=position(p);
        for(var player:level.getEntitiesOfClass(Player.class,new AABB(at).inflate(17,4,17))){
            if(player.isSpectator()||!player.isAlive())continue;
            // Project a passenger onto the same signed lane frame as the ETC/manual booth.
            double x=player.getX()-p.x(),z=player.getZ()-p.z(),y=player.getRootVehicle().getY()-p.y();
            if(approach(frame,x,z,y))return true;
        }
        return false;
    }
    void tick(ServerLevel level,GraphStorage store){
        long now=level.getGameTime();
        boolean changed=revision!=store.graph.revision();
        if(changed){
            active.put(level,this);revision=store.graph.revision();
            var next=new HashMap<UUID,TollFurniture.Gate>();
            for(var edge:store.graph.edges())if(edge.toll()!=null){
                for(var frame:TollFurniture.gates(store.graph.segment(edge.id()))){
                    var id=UUID.nameUUIDFromBytes((edge.id()+"/"+frame.lane()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    next.put(id,frame);
                    if(!frame.equals(frames.put(id,frame)))set(id,!closed.contains(id),-1);
                }
            }
            frames.keySet().retainAll(next.keySet());arms.keySet().retainAll(next.keySet());
            closed.retainAll(next.keySet());
        }
        if(!changed&&now%4!=0)return;
        sent.keySet().removeIf(p->!level.players().contains(p));
        for(var p:level.players()){
            var known=sent.computeIfAbsent(p,k->new HashSet<>());
            for(var it=known.iterator();it.hasNext();){
                var id=it.next();
                if(!frames.containsKey(id)||!EditorServer.watching(p,new ChunkPos(position(frames.get(id).pivot())).toLong())){
                    send(p,id,false);it.remove();
                }
            }
            for(var id:frames.keySet())if(EditorServer.watching(p,new ChunkPos(position(frames.get(id).pivot())).toLong())&&(known.add(id)||changed))send(p,id,true);
        }
        frames.forEach((id,frame)->{
            var gate=arms.get(id);
            if(!frame.automatic()||gate.open&&gate.moving(now)||!level.hasChunkAt(position(frame.pivot())))return;
            // Only an upstream occupant can start a closed arm. Retain the existing crossing
            // hold and anti-crush reversal for an arm that is already up or moving.
            boolean crossing=(gate.open||gate.moving(now))&&gate.nearby(level,.55);
            boolean open=gate.held(now,occupied(level,frame)||crossing);
            if(gate.open!=open)change(level,id,open);
        });
    }
    public static UUID pick(Player p){
        var data=active.get(p.level());
        if(data==null||p.isSpectator()||p.isShiftKeyDown()||!p.getMainHandItem().isEmpty())return null;
        var eye=p.getEyePosition();var ray=p.getLookAngle();double best=p.blockInteractionRange();var end=eye.add(ray.scale(best));
        var hit=p.level().clip(new ClipContext(eye,end,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,p));
        if(hit.getType()!=HitResult.Type.MISS)best=eye.distanceTo(hit.getLocation());
        var deck=ContinuousCollision.pick(p.level(),eye,ray,best);if(deck!=null)best=eye.distanceTo(deck);
        UUID found=null;
        for(var entry:data.arms.entrySet()){
            var gate=entry.getValue();if(!gate.sweep().intersects(new AABB(eye,end).inflate(.1)))continue;
            for(var shape:gate.contacts(p.level().getGameTime())){
                var point=shape.bounds().inflate(.04).clip(eye,end);
                if(point.isPresent()&&eye.distanceTo(point.get())<best){
                    best=eye.distanceTo(point.get());found=entry.getKey();
                }
            }
        }
        return found;
    }
    static void use(ServerPlayer p,UUID id){
        if(!id.equals(pick(p)))return;
        var level=p.serverLevel();var data=GraphStorage.in(level).gates;var g=data.arms.get(id);
        if(g==null||g.mode!=BoomGate.Mode.MANUAL||g.moving(level.getGameTime())||g.open&&g.nearby(level,.65))return;
        if(level.mayInteract(p,position(data.frames.get(id).pivot())))data.change(level,id,!g.open);
    }
    static Iterable<VoxelShape> contacts(Iterable<VoxelShape> vanilla,Level level,AABB box){
        var added=new ArrayList<VoxelShape>();
        for(var arm:arms(level))if(arm.sweep().intersects(box))
            for(var shape:arm.contacts(level.getGameTime()))if(shape.bounds().intersects(box))added.add(shape);
        return added.isEmpty()?vanilla:com.google.common.collect.Iterables.concat(vanilla,added);
    }
}
