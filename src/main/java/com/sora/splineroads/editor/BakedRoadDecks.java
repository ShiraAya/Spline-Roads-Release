package com.sora.splineroads.editor;

import com.sora.splineroads.RoadCollisionBlocks;
import com.sora.splineroads.graph.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;

/** Rasterize at construction time. The vehicle subsequently reads ordinary chunk block states. */
final class BakedRoadDecks {
    private static final int N=8,Q=4096;
    private static final ExecutorService PREPARATION=Executors.newSingleThreadExecutor(task->{
        var thread=new Thread(task,"SplineRoads-baked-preview");thread.setDaemon(true);return thread;
    });
    private record Box(int x,int y,int z,int xx,int yy,int zz){}
    static final class Stale extends IllegalStateException {
        Stale(){super("路面碰撞准备期间道路、地形或原生路面已改变，正在重新校验");}
    }
    private record Bounds(double minX,double minZ,double maxX,double maxZ,int minY,int maxY){
        static Bounds at(ServerPlayer player){
            var level=player.serverLevel();var border=level.getWorldBorder();
            return new Bounds(border.getMinX(),border.getMinZ(),border.getMaxX(),border.getMaxZ(),level.getMinBuildHeight(),level.getMaxBuildHeight());
        }
    }
    /** All raw observations are retained, including cells that needed no write.
     * A changed deck block entity does not necessarily bump its chunk's version. */
    record Prepared(EditHistory.Change source,long graphRevision,Map<Long,Long> terrainSnapshot,
            Map<BlockPos,TerrainEdits.State> observed,List<TerrainEdits.Delta> edits,Bounds bounds,long workNanos){
        Prepared{terrainSnapshot=Map.copyOf(terrainSnapshot);observed=Collections.unmodifiableMap(new HashMap<>(observed));edits=List.copyOf(edits);}
        List<TerrainEdits.Delta> verify(ServerPlayer player,GraphStorage store,EditHistory.Change change){
            var level=player.serverLevel();
            if(!source.equals(change)||graphRevision!=store.graph.revision()||!bounds.equals(Bounds.at(player))
                    ||!ContinuousCollision.current(level,terrainSnapshot))throw new Stale();
            for(var entry:observed.entrySet()){
                var pos=entry.getKey();
                if(!level.hasChunkAt(pos)||!TerrainEdits.State.raw(level,pos).equals(entry.getValue()))throw new Stale();
            }
            for(var edit:edits)if(!level.mayInteract(player,edit.pos()))
                throw new IllegalStateException("路面碰撞位置的建造权限已变化："+edit.pos().toShortString());
            return edits;
        }
    }
    /** This record is the worker's entire input. No level, player, store or live
     * spatial index is reachable through it; road geometry and deck faces are immutable. */
    private record SurfaceSnapshot(List<SpatialRoads.Geometry> finalGeometry,List<SpatialRoads.Geometry> added,
            Set<RoadEnvelope.Deck> oldDirty,Map<UUID,Set<RoadEnvelope.Deck>> unchanged){
        SurfaceSnapshot{
            finalGeometry=List.copyOf(finalGeometry);added=List.copyOf(added);
            oldDirty=Collections.unmodifiableSet(new LinkedHashSet<>(oldDirty));
            var copy=new LinkedHashMap<UUID,Set<RoadEnvelope.Deck>>();
            unchanged.forEach((id,faces)->copy.put(id,Collections.unmodifiableSet(new LinkedHashSet<>(faces))));
            unchanged=Collections.unmodifiableMap(copy);
        }
    }
    private record Raster(Set<BlockPos> dirty,Map<BlockPos,Set<Box>> boxes,long nanos){
        Raster{
            long start=System.nanoTime();
            dirty=Collections.unmodifiableSet(new HashSet<>(dirty));
            var copy=new HashMap<BlockPos,Set<Box>>();boxes.forEach((pos,values)->copy.put(pos,Set.copyOf(values)));boxes=Map.copyOf(copy);
            nanos+=System.nanoTime()-start;
        }
    }
    /** Heavy immutable surface derivation and rasterization run independently;
     * every raw world read remains a bounded server-thread unit. */
    static final class Preparation implements AutoCloseable {
        private final ServerPlayer player;
        private final GraphStorage store;
        private final EditHistory.Change change;
        private final long revision;
        private final Bounds bounds;
        private final AtomicBoolean cancelled=new AtomicBoolean();
        private final FutureTask<Raster> calculation;
        private final Map<Long,Long> terrainSnapshot;
        private final Map<BlockPos,TerrainEdits.State> observed=new HashMap<>();
        private final Map<BlockPos,TerrainEdits.Delta> edits=new LinkedHashMap<>();
        private Raster raster;
        private Iterator<BlockPos> positions;
        private BlockPos current;
        private int progress;
        private Prepared ready;
        Preparation(ServerPlayer player,GraphStorage store,EditHistory.Change change,
                List<SpatialRoads.Geometry> removed,List<SpatialRoads.Geometry> added){
            this.player=player;this.store=store;this.change=change;revision=store.graph.revision();bounds=Bounds.at(player);
            var geometry=new ArrayList<>(removed);geometry.addAll(added);
            terrainSnapshot=new HashMap<>(ContinuousCollision.snapshot(player.serverLevel(),geometry,change.deltas().stream().map(TerrainEdits.Delta::pos).toList()));
            for(var delta:change.deltas())edits.put(delta.pos(),delta);
            var input=capture(store,removed,added);var cancellation=cancelled;
            calculation=new FutureTask<>(()->raster(input,cancellation));PREPARATION.execute(calculation);
        }
        int progress(){return progress;}
        long workNanos(){return raster==null?0:raster.nanos();}
        boolean advance(){
            LatestPreviewWork.check();if(cancelled.get())throw new CancellationException();
            var level=player.serverLevel();
            if(store.graph.revision()!=revision||!bounds.equals(Bounds.at(player))||!ContinuousCollision.current(level,terrainSnapshot))throw new Stale();
            if(ready!=null)return true;
            if(raster==null){
                if(!calculation.isDone())return false;
                try{raster=calculation.get();}
                catch(InterruptedException error){Thread.currentThread().interrupt();throw new IllegalStateException("路面碰撞准备被中断",error);}
                catch(ExecutionException error){
                    var cause=error.getCause();if(cause instanceof RuntimeException failure)throw failure;
                    throw new IllegalStateException("路面碰撞准备失败",cause);
                }
                var dirty=new HashSet<>(raster.dirty());dirty.addAll(edits.keySet());
                ContinuousCollision.snapshot(level,List.of(),dirty).forEach(terrainSnapshot::putIfAbsent);
                positions=dirty.iterator();
            }
            long deadline=System.nanoTime()+3_000_000;int count=0;
            while(current!=null||positions.hasNext()){
                LatestPreviewWork.check();if(current==null)current=positions.next();var pos=current;
                if(level.isInWorldBounds(pos)&&level.getWorldBorder().isWithinBounds(pos)){
                    if(!level.hasChunkAt(pos))throw new BuildWorkload.NeedsChunks(pos);
                    var old=TerrainEdits.State.raw(level,pos);observed.put(pos,old);var terrain=edits.get(pos);
                    var desired=terrain==null?(RoadCollisionBlocks.isDeck(old.block())?TerrainEdits.AIR:old):terrain.after();
                    if(desired.block().isAir()&&raster.boxes().containsKey(pos))desired=state(pos,raster.boxes().get(pos));
                    if(desired.equals(old))edits.remove(pos);
                    else{
                        if(!level.mayInteract(player,pos))throw new IllegalArgumentException("没有该位置的建造权限");
                        edits.put(pos,new TerrainEdits.Delta(pos,old,desired));
                    }
                }
                current=null;progress++;
                if(++count>=64||System.nanoTime()>=deadline)return false;
            }
            if(!ContinuousCollision.current(level,terrainSnapshot))throw new Stale();
            ready=new Prepared(change,revision,terrainSnapshot,observed,List.copyOf(edits.values()),bounds,raster.nanos());return true;
        }
        Prepared result(){if(ready==null)throw new IllegalStateException("路面碰撞尚未准备完成");return ready;}
        @Override public void close(){cancelled.set(true);calculation.cancel(false);}
    }
    /**
     * Unlike a ramp preview, a large installation must not snapshot thousands of
     * unloaded chunks or restart rasterization whenever a ticket arrives. Only
     * the immutable final surface crosses threads. Resolve it against live
     * blocks on the server, after the entire work area has become available.
     */
    static final class InterchangeBake implements AutoCloseable {
        private final AtomicBoolean cancelled=new AtomicBoolean();
        private record Deck(Set<BlockPos> dirty,Map<BlockPos,TerrainEdits.State> cells,long nanos){}
        private final FutureTask<Deck> worker;
        InterchangeBake(GraphStorage store,EditHistory.Change change,List<SpatialRoads.Geometry> geometry){
            var input=capture(store,change.before().stream().map(s->store.spatial.get(s.edge().id())).toList(),geometry);
            var stop=cancelled;
            // Reduce millions of sub-cell boxes to their exact native state
            // before publishing the result. The worker owns these buffers.
            worker=new FutureTask<>(()->raster(input,stop,(dirty,boxes,nanos)->{
                long start=System.nanoTime();
                var cells=new HashMap<BlockPos,TerrainEdits.State>();
                for(var entry:boxes.entrySet()){
                    check(stop);
                    cells.put(entry.getKey(),state(entry.getKey(),entry.getValue()));
                }
                return new Deck(Collections.unmodifiableSet(dirty),Collections.unmodifiableMap(cells),
                        nanos+System.nanoTime()-start);
            }));
            PREPARATION.execute(worker);
        }
        boolean ready(){return worker.isDone();}
        Prepared resolve(ServerPlayer player,GraphStorage store,EditHistory.Change change){
            Deck result;
            try{result=worker.get();}
            catch(InterruptedException ex){Thread.currentThread().interrupt();throw new IllegalStateException("碰撞烘焙已中断",ex);}
            catch(ExecutionException ex){throw new IllegalStateException("碰撞烘焙失败："+ex.getCause().getMessage(),ex.getCause());}
            var level=player.serverLevel();
            var edits=new LinkedHashMap<BlockPos,TerrainEdits.Delta>();
            for(var edit:change.deltas())edits.put(edit.pos(),edit);
            var dirty=new HashSet<>(result.dirty());dirty.addAll(edits.keySet());
            var observed=new HashMap<BlockPos,TerrainEdits.State>();
            for(var pos:dirty){
                if(!level.isInWorldBounds(pos)||!level.getWorldBorder().isWithinBounds(pos))continue;
                if(!level.hasChunkAt(pos))throw new BuildWorkload.NeedsChunks(pos);
                var old=TerrainEdits.State.raw(level,pos);observed.put(pos,old);
                var terrain=edits.get(pos);
                var desired=terrain==null?(RoadCollisionBlocks.isDeck(old.block())?TerrainEdits.AIR:old):terrain.after();
                if(desired.block().isAir())desired=result.cells().getOrDefault(pos,desired);
                if(desired.equals(old))edits.remove(pos);
                else edits.put(pos,new TerrainEdits.Delta(pos,old,desired));
            }
            return new Prepared(change,store.graph.revision(),ContinuousCollision.snapshot(level,List.of(),dirty),
                    observed,List.copyOf(edits.values()),Bounds.at(player),result.nanos());
        }
        @Override public void close(){cancelled.set(true);worker.cancel(false);}
    }
    private static Set<RoadEnvelope.Deck> faces(SpatialRoads index,Collection<SpatialRoads.Geometry> roads,boolean editBounds){
        var out=new LinkedHashSet<RoadEnvelope.Deck>();var hubs=new HashSet<RoadJunctions.Hub>();
        for(var road:roads){out.addAll(index.solid(road.segment().edge().id()));index.gatherHubs(road,hubs);}
        for(var hub:hubs){
            out.addAll(hub.deck());
            if(editBounds)index.addLandingBounds(hub,out);
        }
        return out;
    }
    record Surfaces(SpatialRoads next,Set<RoadEnvelope.Deck> dirty){}
    /** Changes at a shared end can reshape a neighbour without changing its stored segment. */
    static Surfaces surfaces(GraphStorage store,List<SpatialRoads.Geometry> removed,List<SpatialRoads.Geometry> added){
        var replaced=new HashSet<UUID>();for(var g:removed)replaced.add(g.segment().edge().id());
        var additions=new LinkedHashMap<UUID,SpatialRoads.Geometry>();var additionsAt=new HashMap<UUID,List<RoadGraph.Segment>>();
        for(var g:added){
            var road=g.segment();additions.put(road.edge().id(),g);
            for(var node:List.of(road.start(),road.end()))additionsAt.computeIfAbsent(node.id(),key->new ArrayList<>()).add(road);
        }
        java.util.function.Function<UUID,List<RoadGraph.Segment>> before=node->store.spatial.incident(node).stream().map(store.graph::segment).filter(Objects::nonNull).toList();
        java.util.function.Function<UUID,List<RoadGraph.Segment>> after=node->{
            var roads=new LinkedHashMap<UUID,RoadGraph.Segment>();
            for(var road:before.apply(node))if(!replaced.contains(road.edge().id()))roads.put(road.edge().id(),road);
            for(var road:additionsAt.getOrDefault(node,List.of()))roads.put(road.edge().id(),road);
            return List.copyOf(roads.values());
        };
        java.util.function.Function<UUID,RoadGraph.Segment> afterRoad=id->{
            var g=additions.get(id);return g!=null?g.segment():replaced.contains(id)?null:store.graph.segment(id);
        };
        var changed=new ArrayList<>(removed);changed.addAll(added);
        var candidates=new LinkedHashSet<UUID>();var topological=new LinkedHashSet<UUID>();
        for(var g:changed){
            candidates.add(g.segment().edge().id());topological.add(g.segment().edge().id());
            for(long chunk:g.chunks())candidates.addAll(store.spatial.in(chunk));
            for(var node:List.of(g.segment().start(),g.segment().end())){
                for(var road:before.apply(node.id()))topological.add(road.edge().id());
                for(var road:after.apply(node.id()))topological.add(road.edge().id());
            }
        }
        candidates.addAll(topological);
        // SectionTransitions owns the distance/section limits. A 1.5 m work tail must
        // carry a changed endpoint back into its preceding 64 m section, in either direction.
        for(var id:topological){
            var old=store.graph.segment(id);if(old!=null)candidates.addAll(SectionTransitions.dependents(old,before));
            var road=afterRoad.apply(id);if(road!=null)candidates.addAll(SectionTransitions.dependents(road,after));
        }
        var context=new LinkedHashSet<>(candidates);
        // Support roads are read-only context, never recursively promoted to candidates.
        // Include each candidate's bounded transition inputs and its adjacent end frames.
        for(var id:candidates){
            var old=store.graph.segment(id);var road=afterRoad.apply(id);
            if(old!=null){
                context.addAll(SectionTransitions.dependents(old,before));
                for(var node:List.of(old.start(),old.end()))for(var peer:before.apply(node.id()))context.add(peer.edge().id());
            }
            if(road!=null){
                context.addAll(SectionTransitions.dependents(road,after));
                for(var node:List.of(road.start(),road.end()))for(var peer:after.apply(node.id()))context.add(peer.edge().id());
            }
        }
        var area=new ArrayList<SpatialRoads.Geometry>(changed);
        for(var id:context){var g=store.spatial.get(id);if(g!=null)area.add(g);}
        var next=store.planningArea(area).spatial;
        next.replaceGeometry(removed.stream().map(g->g.segment().edge().id()).toList(),added);
        next.refreshGuides();
        var dirty=faces(store.spatial,removed,true);dirty.addAll(faces(next,added,true));
        for(var id:candidates){
            if(replaced.contains(id)||additions.containsKey(id))continue;
            var old=store.spatial.get(id);var road=next.get(id);if(old==null||road==null)continue;
            var previous=faces(store.spatial,List.of(old),true);var current=faces(next,List.of(road),true);
            if(previous.equals(current))continue;
            for(var face:previous)if(!current.contains(face))dirty.add(face);
            for(var face:current)if(!previous.contains(face))dirty.add(face);
        }
        return new Surfaces(next,dirty);
    }
    /** Ground fill needs only final physical pavement. Do not derive an old
     * intermediate topology or compare dirty collision faces for this read. */
    static SpatialRoads finalSurfaces(GraphStorage store,List<SpatialRoads.Geometry> removed,List<SpatialRoads.Geometry> added){
        var input=capture(store,removed,added,false);var next=new SpatialRoads();
        try{next.replaceGeometry(List.of(),input.finalGeometry());next.refreshGuides();return next;}
        catch(RuntimeException|Error failure){next.close();throw failure;}
    }
    /** Capture the same bounded context as surfaces(), without constructing the
     * old intermediate topology only to replace it again on the worker. */
    private static SurfaceSnapshot capture(GraphStorage store,List<SpatialRoads.Geometry> removed,List<SpatialRoads.Geometry> added){
        return capture(store,removed,added,true);
    }
    private static SurfaceSnapshot capture(GraphStorage store,List<SpatialRoads.Geometry> removed,List<SpatialRoads.Geometry> added,boolean dirty){
        var replaced=new HashSet<UUID>();for(var g:removed)replaced.add(g.segment().edge().id());
        var additions=new LinkedHashMap<UUID,SpatialRoads.Geometry>();var additionsAt=new HashMap<UUID,List<RoadGraph.Segment>>();
        for(var g:added){
            var road=g.segment();additions.put(road.edge().id(),g);
            for(var node:List.of(road.start(),road.end()))additionsAt.computeIfAbsent(node.id(),key->new ArrayList<>()).add(road);
        }
        java.util.function.Function<UUID,List<RoadGraph.Segment>> before=node->store.spatial.incident(node).stream().map(store.graph::segment).filter(Objects::nonNull).toList();
        java.util.function.Function<UUID,List<RoadGraph.Segment>> after=node->{
            var roads=new LinkedHashMap<UUID,RoadGraph.Segment>();
            for(var road:before.apply(node))if(!replaced.contains(road.edge().id()))roads.put(road.edge().id(),road);
            for(var road:additionsAt.getOrDefault(node,List.of()))roads.put(road.edge().id(),road);
            return List.copyOf(roads.values());
        };
        java.util.function.Function<UUID,RoadGraph.Segment> afterRoad=id->{
            var g=additions.get(id);return g!=null?g.segment():replaced.contains(id)?null:store.graph.segment(id);
        };
        var changed=new ArrayList<>(removed);changed.addAll(added);
        var candidates=new LinkedHashSet<UUID>();var topological=new LinkedHashSet<UUID>();
        for(var g:changed){
            candidates.add(g.segment().edge().id());topological.add(g.segment().edge().id());
            for(long chunk:g.chunks())candidates.addAll(store.spatial.in(chunk));
            for(var node:List.of(g.segment().start(),g.segment().end())){
                for(var road:before.apply(node.id()))topological.add(road.edge().id());
                for(var road:after.apply(node.id()))topological.add(road.edge().id());
            }
        }
        candidates.addAll(topological);
        for(var id:topological){
            var old=store.graph.segment(id);if(old!=null)candidates.addAll(SectionTransitions.dependents(old,before));
            var road=afterRoad.apply(id);if(road!=null)candidates.addAll(SectionTransitions.dependents(road,after));
        }
        var context=new LinkedHashSet<>(candidates);
        for(var id:candidates){
            var old=store.graph.segment(id);var road=afterRoad.apply(id);
            if(old!=null){
                context.addAll(SectionTransitions.dependents(old,before));
                for(var node:List.of(old.start(),old.end()))for(var peer:before.apply(node.id()))context.add(peer.edge().id());
            }
            if(road!=null){
                context.addAll(SectionTransitions.dependents(road,after));
                for(var node:List.of(road.start(),road.end()))for(var peer:after.apply(node.id()))context.add(peer.edge().id());
            }
        }
        var area=new ArrayList<SpatialRoads.Geometry>(changed);
        for(var id:context){var g=store.spatial.get(id);if(g!=null)area.add(g);}
        // Match GraphStorage.planningArea's chunk expansion, including unchanged
        // overlapping roads whose pavement can still support a dirty block.
        var ids=new HashSet<UUID>();for(var g:area)for(long chunk:g.chunks())ids.addAll(store.spatial.in(chunk));
        var finalGeometry=new LinkedHashMap<UUID,SpatialRoads.Geometry>();
        for(var id:ids)if(!replaced.contains(id)){var g=store.spatial.get(id);if(g!=null)finalGeometry.put(id,g);}
        for(var g:added)finalGeometry.put(g.segment().edge().id(),g);
        var unchanged=new LinkedHashMap<UUID,Set<RoadEnvelope.Deck>>();
        if(dirty)for(var id:candidates)if(!replaced.contains(id)&&!additions.containsKey(id)){
            var old=store.spatial.get(id);if(old!=null)unchanged.put(id,faces(store.spatial,List.of(old),true));
        }
        return new SurfaceSnapshot(List.copyOf(finalGeometry.values()),added,dirty?faces(store.spatial,removed,true):Set.of(),unchanged);
    }
    private static void check(AtomicBoolean cancelled){if(cancelled.get())throw new CancellationException();}
    private interface Finish<T> {
        T finish(Set<BlockPos> dirty,Map<BlockPos,Set<Box>> boxes,long nanos);
    }
    private static Raster raster(SurfaceSnapshot input,AtomicBoolean cancelled){
        return raster(input,cancelled,Raster::new);
    }
    private static <T> T raster(SurfaceSnapshot input,AtomicBoolean cancelled,Finish<T> output){
        long start=System.nanoTime();check(cancelled);var next=new SpatialRoads();
        try{
            next.replaceGeometry(List.of(),input.finalGeometry());check(cancelled);next.refreshGuides();check(cancelled);
            var dirtyFaces=new LinkedHashSet<>(input.oldDirty());dirtyFaces.addAll(faces(next,input.added(),true));
            for(var entry:input.unchanged().entrySet()){
                check(cancelled);var road=next.get(entry.getKey());if(road==null)continue;
                var previous=entry.getValue();var current=faces(next,List.of(road),true);if(previous.equals(current))continue;
                for(var face:previous)if(!current.contains(face))dirtyFaces.add(face);
                for(var face:current)if(!previous.contains(face))dirtyFaces.add(face);
            }
            var dirty=new HashSet<BlockPos>();
            for(var face:dirtyFaces){
                check(cancelled);var cells=new HashSet<Footprint.Cell>();Footprint.visit(new Footprint.Triangle(face.a(),face.b(),face.c()),cells,16384);
                for(var cell:cells){
                    check(cancelled);var h=face.heights(cell.x(),cell.z(),cell.x()+1,cell.z()+1);if(h==null)continue;
                    for(int y=(int)Math.floor(h[0]-face.thickness());y<(int)Math.ceil(h[1]);y++)dirty.add(new BlockPos(cell.x(),y,cell.z()));
                }
            }
            var neighbors=new LinkedHashSet<UUID>();var chunks=new HashSet<Long>();
            for(var pos:dirty)chunks.add(ChunkPos.asLong(pos.getX()>>4,pos.getZ()>>4));
            for(long chunk:chunks)neighbors.addAll(next.in(chunk));
            var raster=new HashMap<BlockPos,Set<Box>>();
            for(var face:faces(next,neighbors.stream().map(next::get).toList(),false)){
                check(cancelled);sample(face,dirty,raster,cancelled);
            }
            check(cancelled);return output.finish(dirty,raster,System.nanoTime()-start);
        }finally{next.close();}
    }
    static List<TerrainEdits.Delta> plan(ServerPlayer player,GraphStorage store,EditHistory.Change change,List<SpatialRoads.Geometry> removed,List<SpatialRoads.Geometry> added){
        var surfaces=surfaces(store,removed,added);var next=surfaces.next();
        var dirty=new HashSet<BlockPos>();
        for(var face:surfaces.dirty()){
            var cells=new HashSet<Footprint.Cell>();Footprint.visit(new Footprint.Triangle(face.a(),face.b(),face.c()),cells,16384);
            for(var c:cells){
                var h=face.heights(c.x(),c.z(),c.x()+1,c.z()+1);if(h==null)continue;
                for(int y=(int)Math.floor(h[0]-face.thickness());y<(int)Math.ceil(h[1]);y++)dirty.add(new BlockPos(c.x(),y,c.z()));
            }
        }
        var neighbors=new LinkedHashSet<UUID>();var chunks=new HashSet<Long>();
        for(var p:dirty)chunks.add(ChunkPos.asLong(p.getX()>>4,p.getZ()>>4));
        for(long c:chunks)neighbors.addAll(next.in(c));
        var raster=new HashMap<BlockPos,Set<Box>>();
        for(var face:faces(next,neighbors.stream().map(next::get).toList(),false))sample(face,dirty,raster);
        var edits=new LinkedHashMap<BlockPos,TerrainEdits.Delta>();
        for(var d:change.deltas())edits.put(d.pos(),d);
        dirty.addAll(edits.keySet());var level=player.serverLevel();
        for(var p:dirty){
            if(!level.isInWorldBounds(p)||!level.getWorldBorder().isWithinBounds(p))continue;
            if(!level.hasChunkAt(p))throw new BuildWorkload.NeedsChunks(p);
            var old=TerrainEdits.State.raw(level,p);var terrain=edits.get(p);
            var desired=terrain==null?(RoadCollisionBlocks.isDeck(old.block())?TerrainEdits.AIR:old):terrain.after();
            if(desired.block().isAir()&&raster.containsKey(p))desired=state(p,raster.get(p));
            if(desired.equals(old)){edits.remove(p);continue;}
            if(!level.mayInteract(player,p))throw new IllegalArgumentException("没有该位置的建造权限");
            edits.put(p,new TerrainEdits.Delta(p,old,desired));
        }
        return List.copyOf(edits.values());
    }
    private static void sample(RoadEnvelope.Deck face,Set<BlockPos> dirty,Map<BlockPos,Set<Box>> raster){
        sample(face,dirty,raster,null);
    }
    private static void sample(RoadEnvelope.Deck face,Set<BlockPos> dirty,Map<BlockPos,Set<Box>> raster,AtomicBoolean cancelled){
        var cells=new HashSet<Footprint.Cell>();Footprint.visit(new Footprint.Triangle(face.a(),face.b(),face.c()),cells,16384);
        // Reuse the movement raster's exact clipping arithmetic for every subcell of this face.
        var clip=new CollisionColumnRaster.Clip();
        clip.face(face);
        int step=Math.max(face.a().y(),Math.max(face.b().y(),face.c().y()))-Math.min(face.a().y(),Math.min(face.b().y(),face.c().y()))>1e-5?1:2;
        for(var c:cells){
            if(cancelled!=null)check(cancelled);
            if(!clip.heights(c.x(),c.z(),c.x()+1,c.z()+1))continue;
            int fromY=(int)Math.floor(clip.low-face.thickness()),toY=(int)Math.ceil(clip.high);
            for(int y=fromY;y<toY;y++){
                var p=new BlockPos(c.x(),y,c.z());if(!dirty.contains(p))continue;
                for(int z=0;z<N;z+=step)for(int x=0;x<N;x+=step){
                    if(!clip.heights(c.x()+x/(double)N,c.z()+z/(double)N,c.x()+(x+step)/(double)N,c.z()+(z+step)/(double)N))continue;
                    int low=(int)Math.max(0,Math.round((clip.low-face.thickness()-y)*Q)),high=(int)Math.min(Q,Math.round((clip.high-y)*Q));
                    if(high>low)raster.computeIfAbsent(p,k->new HashSet<>()).add(new Box(x,low,z,x+step,high,z+step));
                }
            }
        }
    }
    private static TerrainEdits.State state(BlockPos p,Set<Box> boxes){
        // Combine equal vertical intervals into rectangles. Typical flat pavement uses one shared block state.
        var layers=new TreeMap<Long,long[]>();
        for(var b:boxes){
            long key=((long)b.y()<<32)|b.yy();var rows=layers.computeIfAbsent(key,k->new long[N]);
            long mask=((1L<<(b.xx()-b.x()))-1)<<b.x();for(int z=b.z();z<b.zz();z++)rows[z]|=mask;
        }
        var encoded=new it.unimi.dsi.fastutil.ints.IntArrayList();
        for(var layer:layers.entrySet()){
            int lo=(int)(layer.getKey()>>>32),hi=layer.getKey().intValue();var rows=layer.getValue();
            if(layers.size()==1&&Arrays.stream(rows).allMatch(r->r==255)){
                var flat=RoadCollisionBlocks.flatSection(lo,hi);if(flat!=null)return new TerrainEdits.State(flat,null);
            }
            for(int z=0;z<N;z++)while(rows[z]!=0){
                int x=Long.numberOfTrailingZeros(rows[z]),xx=x+1;while(xx<N&&(rows[z]&(1L<<xx))!=0)xx++;
                long bits=((1L<<(xx-x))-1)<<x;int zz=z;
                while(zz<N&&(rows[zz]&bits)==bits){rows[zz]&=~bits;zz++;}
                for(int n:new int[]{x*Q/N,lo,z*Q/N,xx*Q/N,hi,zz*Q/N})encoded.add(n);
            }
        }
        var tag=new CompoundTag();tag.putString("id","splineroads:deck_shape");tag.putInt("x",p.getX());tag.putInt("y",p.getY());tag.putInt("z",p.getZ());tag.putIntArray("Boxes",encoded.toIntArray());
        return new TerrainEdits.State(RoadCollisionBlocks.SHAPED.get().defaultBlockState(),tag);
    }
    private BakedRoadDecks(){}
}
