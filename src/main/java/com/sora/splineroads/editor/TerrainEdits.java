package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.world.Clearable;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;

/** Server-owned cut/fill records. The client receives block IDs and coordinates, never container contents. */
final class TerrainEdits {
    static final class BudgetExceeded extends IllegalArgumentException {BudgetExceeded(){super("单次挖填超出即时施工预算");}}
    record State(BlockState block,CompoundTag data){
        static State at(ServerLevel level,BlockPos p){
            return com.sora.splineroads.RoadCollisionBlocks.isDeck(level.getBlockState(p))?AIR:raw(level,p);
        }
        static State raw(ServerLevel level,BlockPos p){
            var block=level.getBlockState(p);if(block.isAir())return AIR;
            var entity=block.hasBlockEntity()?level.getBlockEntity(p):null;
            return new State(block,entity==null?null:entity.saveWithFullMetadata());
        }
        CompoundTag save(){
            var t=new CompoundTag();t.put("Block",NbtUtils.writeBlockState(block));
            if(data!=null)t.put("Data",data.copy());return t;
        }
        static State read(CompoundTag t){
            return new State(NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(),t.getCompound("Block")),
                t.contains("Data")?t.getCompound("Data").copy():null);
        }
        void install(ServerLevel level,BlockPos p){
            var current=level.getBlockState(p).hasBlockEntity()?level.getBlockEntity(p):null;
            if(current!=null){
                // Detach inventories before replacing the block so undo cannot duplicate dropped contents.
                if(current instanceof Clearable inventory)inventory.clearContent();
                level.removeBlockEntity(p);
            }
            if(level.getBlockState(p)!=block && !level.setBlock(p,block,Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE|Block.UPDATE_SUPPRESS_DROPS))
                throw new IllegalStateException("方块写入失败："+p.toShortString());
            if(data!=null){
                var restored=net.minecraft.world.level.block.entity.BlockEntity.loadStatic(p,block,data.copy());
                if(restored==null)throw new IllegalStateException("方块实体恢复失败："+p.toShortString());
                level.setBlockEntity(restored);restored.setChanged();level.sendBlockUpdated(p,block,block,Block.UPDATE_CLIENTS);
            }
        }
    }
    static final State AIR=new State(Blocks.AIR.defaultBlockState(),null),FILL=new State(Blocks.DIRT.defaultBlockState(),null);
    record Delta(BlockPos pos,State before,State after){
        static Delta shared(Delta a,Delta b){
            if(a.equals(b))return a;
            // Wet edges must stay sealed when a neighbouring tunnel also wants light or air in this cell.
            if(a.before.equals(b.before)){
                var seal=com.sora.splineroads.RoadCollisionBlocks.DRY_LINING.get();
                if(a.after.block().is(seal)&&(b.after.equals(AIR)||b.after.block().is(Blocks.LIGHT)))return a;
                if(b.after.block().is(seal)&&(a.after.equals(AIR)||a.after.block().is(Blocks.LIGHT)))return b;
                if(a.after.equals(AIR)&&b.after.block().is(Blocks.LIGHT))return b;
                if(b.after.equals(AIR)&&a.after.block().is(Blocks.LIGHT))return a;
            }
            throw new IllegalArgumentException("多个路段对同一方块的挖填要求冲突："+a.pos.toShortString());
        }
        Delta reversed(){return new Delta(pos,after,before);}
        CompoundTag save(){var t=new CompoundTag();t.putLong("At",pos.asLong());t.put("From",before.save());t.put("To",after.save());return t;}
        static Delta read(CompoundTag t){return new Delta(BlockPos.of(t.getLong("At")),State.read(t.getCompound("From")),State.read(t.getCompound("To")));}
    }
    interface View {State at(BlockPos at);}
    record Ownership(Map<UUID,List<Delta>> entries){
        static final Ownership EMPTY=new Ownership(Map.of());
        Ownership{entries=Map.copyOf(entries);}
        Ownership with(Ownership other){
            if(other.entries.isEmpty())return this;
            var all=new HashMap<>(entries);all.putAll(other.entries);return new Ownership(all);
        }
        ListTag save(){
            var out=new ListTag();entries.forEach((id,items)->{
                if(items.isEmpty())return;var record=new CompoundTag();record.putUUID("Road",id);record.put("Changes",encode(items));out.add(record);
            });return out;
        }
        static Ownership read(ListTag list){
            var result=new HashMap<UUID,List<Delta>>();
            for(var e:list){var t=(CompoundTag)e;result.put(t.getUUID("Road"),decode(t.getList("Changes",Tag.TAG_COMPOUND)));}
            return new Ownership(result);
        }
        Map<BlockPos,Delta> positions(){
            var result=new HashMap<BlockPos,Delta>();
            for(var list:entries.values())for(var d:list){
                result.merge(d.pos(),d,Delta::shared);
            }
            return result;
        }
    }
    static ListTag encode(List<Delta> changes){var out=new ListTag();for(var d:changes)out.add(d.save());return out;}
    static List<Delta> decode(ListTag list){return list.stream().map(t->Delta.read((CompoundTag)t)).toList();}
    static List<Delta> difference(Ownership before,Ownership after){
        var left=before.positions();var right=after.positions();var positions=new TreeSet<BlockPos>();positions.addAll(left.keySet());positions.addAll(right.keySet());
        var result=new ArrayList<Delta>();
        for(var p:positions){
            var a=left.get(p);var b=right.get(p);
            var old=a==null?b.before():a.after();var next=b==null?a.before():b.after();
            if(!old.equals(next))result.add(new Delta(p,old,next));
        }
        return List.copyOf(result);
    }
    static Ownership subset(Map<UUID,List<Delta>> ledger,List<RoadGraph.Segment> roads){
        var result=new HashMap<UUID,List<Delta>>();for(var s:roads){
            var edits=ledger.get(s.edge().id());if(edits!=null&&!edits.isEmpty())result.put(s.edge().id(),edits);
        }return new Ownership(result);
    }
    /** Undo a pure insertion from its exact receipt. Re-running terrain generation while
     * deleting a road can invent a different ledger after adjacent work or natural updates.
     * New blocks in cells formerly changed by this road belong to the world, so retain
     * them while releasing this road's ownership; no new geometry is placed by this path. */
    static EditHistory.Change removalReplay(ServerPlayer player,GraphStorage store,EditHistory.Change saved){
        if(!saved.after().isEmpty()||!saved.next().entries().isEmpty())throw new IllegalArgumentException("只有移除新增道路才能保留外部修改");
        if(!subset(store.terrain,saved.before()).equals(saved.previous()))throw new IllegalStateException("地形所有权已变化，请检查施工任务");
        var removed=saved.before().stream().map(s->s.edge().id()).collect(java.util.stream.Collectors.toSet());
        var positions=saved.previous().positions().keySet();var shared=new HashMap<UUID,List<Delta>>();
        for(var entry:store.terrain.entrySet())if(!removed.contains(entry.getKey())){
            var common=entry.getValue().stream().filter(d->positions.contains(d.pos())).toList();
            if(!common.isEmpty())shared.put(entry.getKey(),common);
        }
        var current=new EditHistory.Change(saved.id(),saved.before(),saved.after(),saved.previous(),saved.next(),new Ownership(shared));
        var retained=new HashSet<BlockPos>();var level=player.serverLevel();
        for(var delta:current.deltas()){
            var at=delta.pos();
            if(!level.hasChunkAt(at))throw new BuildWorkload.NeedsChunks(at);
            if(!level.mayInteract(player,at)||!level.getWorldBorder().isWithinBounds(at))
                throw new IllegalStateException("撤销位置的建造权限已变化："+at.toShortString());
            if(!State.at(level,at).equals(delta.before()))retained.add(at);
        }
        return retained.isEmpty()?current:new EditHistory.Change(current.id(),current.before(),current.after(),current.previous(),current.next(),current.shared(),retained);
    }

    static EditHistory.Change prepare(ServerPlayer player,GraphStorage store,EditHistory.Change change,List<SpatialRoads.Geometry> geometry){
        return prepare(player,store,change,geometry,p->State.at(player.serverLevel(),p));
    }
    static EditHistory.Change prepare(ServerPlayer player,GraphStorage store,EditHistory.Change change,List<SpatialRoads.Geometry> geometry,View observed){
        var planning=new Preparation(player,store,change,geometry,observed);
        while(!planning.advance()){}
        return planning.result();
    }
    /** Prepare bounded work sections over several ticks without publishing a partial graph edit. */
    static final class Preparation {
        final ServerPlayer player;
        final GraphStorage store;
        final EditHistory.Change change;
        final List<SpatialRoads.Geometry> geometry;
        final Map<Long,Long> terrainSnapshot;
        final long graphRevision;
        private final Ownership before;
        private final Map<BlockPos,Delta> original,allOwned;
        private final View observed;
        private final GroundFillSupport fillSupport;
        private final Map<UUID,List<Delta>> next=new HashMap<>();
        private int planned,progress;
        private ColumnPlan columnPlan;
        private EditHistory.Change ready;
        Preparation(ServerPlayer player,GraphStorage store,EditHistory.Change change,List<SpatialRoads.Geometry> geometry,View observed){
            this(player,store,change,geometry,observed,List.of());
        }
        Preparation(ServerPlayer player,GraphStorage store,EditHistory.Change change,List<SpatialRoads.Geometry> geometry,View observed,List<RoadGraph.Segment> fillContext){
            this.player=player;this.store=store;this.change=change;this.geometry=List.copyOf(geometry);this.observed=observed;
            fillSupport=GroundFillSupport.finished(store,change,geometry,fillContext);
            graphRevision=store.graph.revision();
            before=subset(store.terrain,change.before());original=before.positions();allOwned=new Ownership(store.terrain).positions();
            for(var d:original.values())if(!observed.at(d.pos()).equals(allOwned.get(d.pos()).after()))
                throw new IllegalStateException("SR 拥有的方块已被外部修改："+d.pos().toShortString());
            // Capture before the first unit, so changes during a long preview still force a recheck.
            terrainSnapshot=ContinuousCollision.snapshot(player.serverLevel(),geometry,original.keySet());
        }
        int planned(){return planned;}
        int progress(){return progress;}
        int total(){return geometry.size();}
        boolean advance(){
            if(ready!=null)return true;
            if(planned<geometry.size()){
                var g=geometry.get(planned);
                if(columnPlan==null)columnPlan=new ColumnPlan(player,g,p->originalAt(allOwned,p,observed.at(p)),fillSupport);
                int beforeProgress=columnPlan.progress;
                boolean finished=columnPlan.advance();
                progress+=columnPlan.progress-beforeProgress;
                if(!finished)return false;
                var deltas=columnPlan.result();
                if(!deltas.isEmpty())next.put(g.segment().edge().id(),deltas);
                columnPlan=null;planned++;progress++;
            }
            if(planned<geometry.size())return false;
            var after=new Ownership(next);
            ready=new EditHistory.Change(change.id(),change.before(),change.after(),before,after,
                    shared(store.terrain,change.before(),original,after));
            return true;
        }
        EditHistory.Change result(){
            if(ready==null)throw new IllegalStateException("地形规划尚未完成");
            return ready;
        }
    }
    static State originalAt(Map<BlockPos,Delta> owned,BlockPos p,State live){
        var prior=owned.get(p);
        if(prior==null)return live;
        if(!live.equals(prior.after()))throw new IllegalStateException("已有道路的地形被外部修改："+p.toShortString());
        return prior.before();
    }
    /** Same ownership rule for an initial survey and amended interchange receipts. */
    static Ownership shared(Map<UUID,List<Delta>> owners,List<RoadGraph.Segment> roads,Map<BlockPos,Delta> original,Ownership after){
        var used=after.positions();
        var replacing=roads.stream().map(s->s.edge().id()).collect(java.util.stream.Collectors.toSet());
        var shared=new HashMap<UUID,List<Delta>>();
        for(var entry:owners.entrySet())if(!replacing.contains(entry.getKey())){
            var common=new ArrayList<Delta>();
            for(var d:entry.getValue())if(used.containsKey(d.pos())||original.containsKey(d.pos())){
                if(used.containsKey(d.pos()))Delta.shared(used.get(d.pos()),d);
                common.add(d);
            }
            if(!common.isEmpty())shared.put(entry.getKey(),List.copyOf(common));
        }
        return new Ownership(shared);
    }
    static List<Delta> plan(ServerPlayer player,SpatialRoads.Geometry g,View view){
        return plan(player,g,view,GroundFillSupport.EMPTY);
    }
    private static List<Delta> plan(ServerPlayer player,SpatialRoads.Geometry g,View view,GroundFillSupport fillSupport){
        var planning=new ColumnPlan(player,g,view,fillSupport);
        while(!planning.advance()){}
        return planning.result();
    }
    /** A long sloping work piece may contain thousands of occupied columns. Keep
     * the exact terrain ledger, but yield between bounded groups of columns. */
    private static final class ColumnPlan {
        private static final int COLUMNS_PER_SLICE=64;
        private static final long SLICE_NANOS=3_000_000;
        final SpatialRoads.Geometry g;
        final RoadGraph.Edge edge;
        final ServerLevel level;
        final View view;
        final GroundFillSupport fillSupport;
        final boolean excavated,rail;
        final Map<BlockPos,Delta> changes=new TreeMap<>();
        final Set<BlockPos> slabCells=new HashSet<>();
        final Map<Footprint.Cell,Double> fillLimits;
        final Map<Footprint.Cell,List<RoadCut.Cavity>> cutCells=new HashMap<>();
        final Iterator<Footprint.Cell> cells;
        final DeckColumnIndex deckIndex;
        final List<RoadEnvelope.Deck> candidates=new ArrayList<>();
        Footprint.Cell current;
        int progress;
        List<Delta> ready;
        ColumnPlan(ServerPlayer player,SpatialRoads.Geometry g,View view,GroundFillSupport fillSupport){
            EditorServer.checkArea(player,g);
            this.g=g;this.edge=g.segment().edge();this.level=player.serverLevel();this.view=view;this.fillSupport=fillSupport;
            excavated=!edge.excavation().spans().isEmpty();rail=!edge.rail().sources().isEmpty();
            fillLimits=RailEmbankment.fillLimits(edge,g.ribbon());cells=g.cells().iterator();
            deckIndex=g.decks().size()<16||g.decks().size()>DeckColumnIndex.MAX_REFERENCES?null:new DeckColumnIndex(g.decks());
            var cavities=new ArrayList<>(RoadCut.interiors(g.ribbon(),edge));
            cavities.addAll(CycleUnderpass.openCuts(g.ribbon(),edge.profile()));
            for(var cavity:cavities){
                var face=cavity.floor();
                var covered=new HashSet<Footprint.Cell>();Footprint.visit(new Footprint.Triangle(face.a(),face.b(),face.c()),covered,16384);
                for(var cell:covered)cutCells.computeIfAbsent(cell,k->new ArrayList<>()).add(cavity);
            }
        }
        boolean advance(){
            if(ready!=null)return true;
            long deadline=System.nanoTime()+SLICE_NANOS;int count=0;
            while(current!=null||cells.hasNext()){
                LatestPreviewWork.check();
                if(current==null)current=cells.next();
                // Keep current on failure, so a newly requested chunk cannot make
                // its partially inspected column disappear from the resumed plan.
                column(current);current=null;progress++;
                if(++count>=COLUMNS_PER_SLICE||System.nanoTime()>=deadline)return false;
            }
            LatestPreviewWork.check();finish();ready=List.copyOf(changes.values());progress++;return true;
        }
        List<Delta> result(){
            if(ready==null)throw new IllegalStateException("地形列校验尚未完成");
            return ready;
        }
        private void column(Footprint.Cell cell){
            int x=cell.x(),z=cell.z();double support=Double.POSITIVE_INFINITY;
            candidates.clear();
            if(deckIndex==null)candidates.addAll(g.decks());else deckIndex.collect(x,z,candidates);
            for(var face:candidates){
                var h=face.heights(x,z,x+1,z+1);if(h==null)continue;support=Math.min(support,h[0]);
                if(!rail&&h[0]<=h[1]){
                    var seat=new BlockPos(x,(int)Math.floor(h[0]-1e-6),z);
                    if(view.at(seat).block().getBlock() instanceof com.sora.splineroads.ParkingFloor
                            &&face.heights(x+1e-5,z+1e-5,x+1-1e-5,z+1-1e-5)!=null)
                        throw blockConflict(seat,"道路进入停车场，请吸附至铺面边缘");
                }
                if(excavated)for(int y=(int)Math.floor(h[0]-face.thickness()+1e-7);y<(int)Math.ceil(h[1]-1e-7);y++)
                    slabCells.add(new BlockPos(x,y,z));
                obstructions(level,edge,rail,view,changes,face,x,z,h,0,face.clearance());
            }
            for(var cavity:cutCells.getOrDefault(cell,List.of())){
                var h=cavity.floor().heights(x,z,x+1,z+1);if(h==null)continue;
                h[1]=cavity.ceiling().heights(x,z,x+1,z+1)[1];
                obstructions(level,edge,rail,view,changes,cavity.floor(),x,z,h,0,0,cavity.ceiling(),Double.isFinite(support));
            }
            for(var face:g.fixtureCells().getOrDefault(cell,List.of())){
                var h=face.heights(x,z,x+1,z+1);if(h!=null)obstructions(level,edge,rail,view,changes,face,x,z,h,face.thickness(),0,null,false);
            }
            support=Math.min(support,fillLimits.getOrDefault(cell,Double.POSITIVE_INFINITY));
            if(!Double.isFinite(support)||edge.structure()!=RoadGraph.Structure.GROUND)return;
            // A work cut can divide one block column at a fractional height. Its
            // higher half may not fill through the lower half of the finished road.
            support=fillSupport.limit(cell,support);
            var pending=new ArrayList<BlockPos>();boolean grounded=false;
            for(int y=(int)Math.floor(support)-1;y>=level.getMinBuildHeight();y--){
                var pos=new BlockPos(x,y,z);var state=view.at(pos);
                if(Block.isShapeFullBlock(state.block().getCollisionShape(level,pos))){grounded=true;break;}
                if(!rail||!com.sora.splineroads.rail.RailSelection.preserve(state.block().getBlock()))pending.add(pos);
            }
            if(!grounded)throw new IllegalArgumentException("地面结构下方直至世界底部都没有地基");
            for(var pos:pending)add(edge,changes,pos,view.at(pos),FILL);
        }
        private void finish(){
            if(excavated){
                TunnelSurface.clearUnsupportedGrowth(level,g,view,changes);
                sealWaterBoundary(changes,view,slabCells);
            }
            var streetHeads=new HashSet<BlockPos>();
            for(var lamp:edge.streetLights())for(var part:lamp.parts())if(part.surface()==RoadFixtures.Surface.LAMP){
                var p=part.a().mix(part.b(),.5);streetHeads.add(BlockPos.containing(p.x(),p.y()-.05,p.z()));
            }
            for(var fixture:g.fixtures())if(fixture.surface()==RoadFixtures.Surface.LAMP||fixture.surface()==RoadFixtures.Surface.TOLL_BEACON){
                var p=fixture.a().mix(fixture.b(),.5);var pos=BlockPos.containing(p.x(),p.y()-.05,p.z());
                if(fixture.lining()!=null){
                    // A vanilla light occupies a whole cell. Put it inside the bore, clear of the
                    // roof and the wall even when the recessed lens sits on a fractional block edge.
                    var run=fixture.lining();var station=g.ribbon().station((run.from()+run.to())*.5);
                    double inward=-Math.signum(run.left()+run.right())*Math.min(1.5,edge.profile().width()/4);
                    pos=BlockPos.containing(p.x()+inward*station.rightX(),p.y()-1.5,p.z()+inward*station.rightZ());
                }
                var source=view.at(pos);
                var atHead=changes.get(pos);
                if((atHead==null?source:atHead.after()).block().isAir())
                    add(edge,changes,pos,source,new State(Blocks.LIGHT.defaultBlockState(),null));
                if(streetHeads.contains(pos)){
                    // A level-15 source at the lamp head loses half its light before reaching the deck.
                    // Carry the downward beam into free air only, using the existing reversible terrain journal.
                    for(int drop=1;drop<=4;drop++){
                        var below=pos.below(drop);var original=view.at(below);
                        var planned=changes.get(below);var block=planned==null?original.block():planned.after().block();
                        if(!block.isAir()&&!block.is(Blocks.LIGHT))break;
                        if(drop==4)add(edge,changes,below,original,new State(Blocks.LIGHT.defaultBlockState(),null));
                    }
                }
            }
            if(!rail)lightCarriageway(g,view,changes);
        }
    }
    private static void lightCarriageway(SpatialRoads.Geometry g,View view,Map<BlockPos,Delta> changes){
        var edge=g.segment().edge();var spans=edge.excavation().spans();double half=edge.profile().width()/2;
        // Ceiling light attenuates by one level per block in all three axes. Distribute its
        // downward beam across the bore so the centre of a wide or tall tunnel receives light.
        for(int i=0;i<spans.size();i++){
            var first=spans.get(i);if(!first.roof())continue;
            double end=first.to();
            while(i+1<spans.size()&&spans.get(i+1).roof()&&Math.abs(spans.get(i+1).from()-end)<1e-6)
                end=spans.get(++i).to();
            int rows=(int)Math.ceil((end-first.from())/4);
            for(int row=0;row<rows;row++){
                var station=g.ribbon().station(first.from()+(end-first.from())*(row+.5)/rows);
                var left=station.at(-half);var right=station.at(half);
                int count=Math.max(1,(int)Math.ceil(left.distance(right)/5));
                for(int col=0;col<count;col++){
                    var p=left.mix(right,(col+.5)/count);
                    var pos=BlockPos.containing(p.x(),p.y()+2.25,p.z());
                    var source=view.at(pos);var planned=changes.get(pos);
                    if((planned==null?source:planned.after()).block().isAir())
                        add(edge,changes,pos,source,new State(Blocks.LIGHT.defaultBlockState(),null));
                }
            }
        }
    }
    private static void sealWaterBoundary(Map<BlockPos,Delta> changes,View view,Set<BlockPos> slabCells){
        var seal=new State(com.sora.splineroads.RoadCollisionBlocks.DRY_LINING.get().defaultBlockState(),null);
        for(var entry:changes.entrySet()){
            var delta=entry.getValue();
            // Excavating the riverbed beside a footing can expose a previously solid cell to water too.
            if(!delta.after().equals(AIR)||slabCells.contains(delta.pos()))continue;
            var pos=delta.pos();
            for(var direction:net.minecraft.core.Direction.values()){
                var neighbor=pos.relative(direction);var planned=changes.get(neighbor);
                var outside=planned==null?view.at(neighbor):planned.after();
                if(!outside.block().getFluidState().is(net.minecraft.tags.FluidTags.WATER))continue;
                entry.setValue(new Delta(pos,delta.before(),seal));
                break;
            }
        }
    }
    private static void obstructions(net.minecraft.server.level.ServerLevel level,RoadGraph.Edge edge,boolean rail,View view,Map<BlockPos,Delta> changes,
                                     com.sora.splineroads.graph.RoadEnvelope.Deck face,int x,int z,double[] h,double below,double above){
        obstructions(level,edge,rail,view,changes,face,x,z,h,below,above,null,true);
    }
    private static void obstructions(ServerLevel level,RoadGraph.Edge edge,boolean rail,View view,Map<BlockPos,Delta> changes,
                                     RoadEnvelope.Deck face,int x,int z,double[] h,double below,double above,RoadEnvelope.Deck ceiling,boolean drainWater){
        if(h[0]-below<level.getMinBuildHeight()||h[1]+above>level.getMaxBuildHeight())throw new IllegalArgumentException("道路或设施超出世界高度");
        for(int y=(int)Math.floor(h[0]-below);y<(int)Math.ceil(h[1]+above);y++){
            var pos=new BlockPos(x,y,z);var state=view.at(pos);if(state.block().isAir())continue;
            // Sub-voxel pier and lining meshes displace only their visible volume. Keep the
            // river in the rest of the voxel; the drivable cavity is drained separately.
            if(!drainWater&&state.block().is(Blocks.WATER))continue;
            if((rail||!edge.crossings().isEmpty())&&com.sora.splineroads.rail.RailSelection.preserve(state.block().getBlock()))continue;
            var shape=state.block().getCollisionShape(level,pos);
            var boxes=shape.isEmpty()?List.of(new net.minecraft.world.phys.AABB(0,0,0,1,1,1)):shape.toAabbs();
            for(var local:boxes){
                var box=local.move(pos);var range=face.heights(box.minX,box.minZ,box.maxX,box.maxZ);
                if(range!=null&&ceiling!=null)range[1]=ceiling.heights(box.minX,box.minZ,box.maxX,box.maxZ)[1];
                if(range!=null&&box.maxY>range[0]-below+1e-7&&box.minY<range[1]+above-1e-7){add(edge,changes,pos,state,AIR);break;}
            }
        }
    }
    static void add(RoadGraph.Edge road,Map<BlockPos,Delta> changes,BlockPos p,State before,State after){
        if(before.block().getBlock() instanceof com.sora.splineroads.ParkingFloor||com.sora.splineroads.HandPaving.isStop(before.block()))
            throw blockConflict(p,"不能覆盖停车场地面或挡车器");
        if(before.block().is(Blocks.BEDROCK))throw blockConflict(p,"路体或净空与基岩相交");
        if(!road.terrainWork())throw blockConflict(p,"挖填已关闭，需要修改方块");
        changes.put(p,new Delta(p,before,after));
        if(changes.size()>16384)throw new BudgetExceeded();
    }
    private static RoadEnvelope.Conflict blockConflict(BlockPos pos,String reason){
        return new RoadEnvelope.Conflict(new Point3(pos.getX()+.5,pos.getY()+.5,pos.getZ()+.5),reason+"："+pos.toShortString());
    }
    static void verify(ServerPlayer p,List<Delta> edits){
        var level=p.serverLevel();for(var d:edits){
            var at=d.pos();if(!level.hasChunkAt(at)||!level.mayInteract(p,at)||!level.getWorldBorder().isWithinBounds(at))
                throw new IllegalStateException("挖填区块或建造权限已变化："+at.toShortString());
            if(!State.at(level,at).equals(d.before()))throw new IllegalStateException("方块在预览后已改变："+at.toShortString());
        }
    }
    static void write(ServerLevel level,List<Delta> edits){
        int begun=0;
        try{for(var d:edits){begun++;d.after().install(level,d.pos());}}
        catch(RuntimeException error){for(int i=begun-1;i>=0;i--){var d=edits.get(i);d.before().install(level,d.pos());}throw error;}
    }
    static boolean needsReview(Delta d){return !d.before().block().isAir()&&!d.before().block().is(Blocks.LIGHT);}
    static void preview(CompoundTag reply,List<Delta> changes,int page){
        changes=changes.stream().filter(TerrainEdits::needsReview).toList();
        int pages=Math.max(1,(changes.size()+7)/8);page=Math.max(0,Math.min(page,pages-1));
        reply.putInt("Count",changes.size());reply.putInt("Pages",pages);reply.putInt("Page",page);
        var list=new ListTag();
        for(int i=page*8;i<Math.min(changes.size(),(page+1)*8);i++){
            var d=changes.get(i);var t=new CompoundTag();t.putLong("At",d.pos.asLong());
            t.putString("From",BuiltInRegistries.BLOCK.getKey(d.before.block.getBlock()).toString());
            t.putString("To",BuiltInRegistries.BLOCK.getKey(d.after.block.getBlock()).toString());list.add(t);
        }
        reply.put("Deltas",list);
    }
    private TerrainEdits(){}
}
