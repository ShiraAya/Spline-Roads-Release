package com.sora.splineroads.editor;

import com.sora.splineroads.graph.ForceBuild;
import com.sora.splineroads.*;
import com.sora.splineroads.editor.ParkingLayout.Bounds;
import com.sora.splineroads.editor.TerrainEdits.Delta;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/** One history ID per gesture. The graph checkpoint holds only metadata and the durable cursor.
 * Immutable before/after pages live beside the graph, never inside an editor packet. */
final class ParkingJobs {
    // At most four detached pages per job. No level, chunk, player or storage is passed to the worker.
    private static final ExecutorService WORKER=Executors.newSingleThreadExecutor(task->{
        var thread=new Thread(task,"SplineRoads-parking");thread.setDaemon(true);return thread;
    });
    private static final TicketType<UUID> TICKET=TicketType.create("splineroads_parking",UUID::compareTo);
    record Site(UUID id,Bounds bounds,int y,long spaces,String material,boolean forced,UUID host){
        Site(UUID id,Bounds bounds,int y,long spaces,String material){this(id,bounds,y,spaces,material,false,null);}
        Site(UUID id,Bounds bounds,int y,long spaces){this(id,bounds,y,spaces,"");}
        boolean paving(){return spaces==0;}
        // Standalone forced marks provide their own asphalt. Use one site
        // and one set of pages for both the selectable pad and its spaces.
        boolean surface(){return paving()||forced&&host==null;}
        boolean belongsTo(Site pad){
            return !surface()&&y==pad.y&&(host==null||host.equals(pad.id))&&pad.bounds.contains(bounds);
        }
        long capacity(List<Site> visible){
            // A standalone pad's original markings remain in its undo pages.
            // An exact repaint supplants their count only while it is visible.
            long own=spaces,added=0;
            for(var zone:visible)if(zone.belongsTo(this)){
                if(own>0&&zone.forced&&zone.bounds.equals(bounds))own=0;
                added+=zone.spaces;
            }
            return own+added;
        }
        CompoundTag save(){
            var t=new CompoundTag();t.putUUID("Id",id);t.putLong("Spaces",spaces);t.putInt("Y",y);
            if(forced)t.putBoolean("Forced",true);
            if(host!=null)t.putUUID("Pad",host);
            if(!material.isEmpty())t.putString("Material",material);
            t.putInt("X0",bounds.x());t.putInt("Z0",bounds.z());
            t.putInt("X1",bounds.x()+bounds.width()-1);t.putInt("Z1",bounds.z()+bounds.depth()-1);return t;
        }
        static Site read(CompoundTag t){return new Site(t.getUUID("Id"),bounds(t),t.getInt("Y"),t.getLong("Spaces"),t.getString("Material"),
                t.getBoolean("Forced"),t.hasUUID("Pad")?t.getUUID("Pad"):null);}
        static Bounds bounds(CompoundTag t){return Bounds.of(t.getInt("X0"),t.getInt("Z0"),t.getInt("X1"),t.getInt("Z1"));}
    }
    private final Map<UUID,Site> entries=new LinkedHashMap<>();
    // 16.3.1 saved the pad ID and occupied rectangle in its block history. Index those
    // records when available without rewriting a block or changing how the old step replays.
    private final Set<UUID> legacy=new HashSet<>();
    // The parking surface and its marked rectangle participate in RoadAccess
    // exactly like standalone jobs. Their before-images live in the estate's
    // single transaction instead of a second, independent parking history.
    private final Set<UUID> zoned=new HashSet<>();
    private static boolean overlaps(Site a,Site b){
        var left=a.bounds;var right=b.bounds;
        return Math.abs(a.y-b.y)<4&&left.x()<right.x()+right.width()&&right.x()<left.x()+left.width()
                &&left.z()<right.z()+right.depth()&&right.z()<left.z()+left.depth();
    }
    // Identical asphalt states do not prove that a later pad is gone.
    // The pad and its own markings can be lifted as a single group.
    boolean canLift(Site target,List<Site> parts){
        boolean reached=false;
        Set<UUID> group=null;
        for(var id:live){
            if(id.equals(target.id)){reached=true;continue;}
            if(!reached||!overlaps(target,entries.get(id)))continue;
            // Migrated player books have no total order relative to one another.
            if(legacy.contains(target.id)&&legacy.contains(id))continue;
            if(group==null){group=new HashSet<>();for(var part:parts)group.add(part.id);}
            if(!group.contains(id))return false;
        }
        return reached;
    }
    boolean validEstate(UUID owner,List<Site> expected,boolean undo){
        for(var site:expected){
            if(undo){
                if(!live.contains(site.id)||!zoned.contains(site.id)||!owner.equals(owners.get(site.id))
                        ||!site.equals(entries.get(site.id)))return false;
            }else if(entries.containsKey(site.id))return false;
            if(!site.paving())continue;
            if(undo&&!canLift(site,expected))return false;
            for(var j:running.values())if(overlaps(site,j.site))return false;
            if (!ForceBuild.enabled()) for(var id:live)if(overlaps(site,entries.get(id))&&(!undo||!expected.contains(entries.get(id))))return false;
        }
        return true;
    }
    void estate(UUID owner,List<Site> sites,boolean undo){
        if(sites.isEmpty())return;
        if(!validEstate(owner,sites,undo))throw new IllegalArgumentException("园区停车场已变化，请重新检查");
        for(var site:sites){
            var id=site.id;
            if(undo){
                live.remove(id);zoned.remove(id);entries.remove(id);owners.remove(id);
            }else{
                entries.put(id,site);owners.put(id,owner);zoned.add(id);live.add(id);
            }
        }
        revision++;
    }
    void legacy(EditHistory.Change change,boolean applied){
        var edits=change.next().entries().get(change.id());
        if(edits==null||edits.isEmpty()||!(edits.get(0).after().block().getBlock() instanceof ParkingFloor))return;
        int corners=0,y=edits.get(0).pos().getY();
        int x0=Integer.MAX_VALUE,z0=x0,x1=Integer.MIN_VALUE,z1=x1;
        for(var edit:edits){
            var state=edit.after().block();if(!(state.getBlock() instanceof ParkingFloor))continue;
            var pos=edit.pos();x0=Math.min(x0,pos.getX());x1=Math.max(x1,pos.getX());
            z0=Math.min(z0,pos.getZ());z1=Math.max(z1,pos.getZ());
            switch(state.getValue(ParkingFloor.MARK)){case NW,NE,SE,SW->corners++;}
        }
        var id=change.id();
        entries.put(id,new Site(id,Bounds.of(x0,z0,x1,z1),y,corners/2));
        legacy.add(id);if(applied)live.add(id);
    }
    void rememberOwners(EditHistory history){
        for(var id:entries.keySet())if(!owners.containsKey(id)){
            var owner=history.ownerOf(id);if(owner!=null)owners.put(id,owner);
        }
    }
    void legacyApplied(UUID id,boolean undo){
        if(!legacy.contains(id))return;
        if(undo)live.remove(id);else reactivate(id);revision++;
    }
    private void reactivate(UUID id){
        // save() writes entries in insertion order; read() rebuilds live from it.
        // An old layer restored today must remain above intervening layers.
        if(live.add(id))entries.put(id,entries.remove(id));
    }
    private final Map<UUID,UUID> owners=new HashMap<>();
    private final Map<UUID,List<UUID>> removals=new HashMap<>();
    private final Set<UUID> live=new LinkedHashSet<>();
    private final Map<UUID,Job> running=new LinkedHashMap<>();
    private final Deque<Cleanup> cleanup=new ArrayDeque<>();
    record Cleanup(UUID id,long pages){}
    long revision;
    List<Site> sites(){return live.stream().map(entries::get).toList();}
    // The topmost coincident site supplies parking capacity and click targets.
    // Older layers remain live and are exposed again on removal or undo.
    List<Site> visibleSites(){
        var all=sites();
        if(all.stream().noneMatch(Site::forced))return all;
        var visible=new ArrayList<Site>();var above=new ArrayList<Site>();
        for(int i=all.size()-1;i>=0;i--){
            var s=all.get(i);
            if(above.stream().noneMatch(top->top.y==s.y&&(top.surface()||!s.surface())&&top.bounds.contains(s.bounds)))visible.add(s);
            if(s.forced)above.add(s);
        }
        Collections.reverse(visible);
        return visible;
    }
    private static Path dir(ServerLevel level,UUID id){
        return TerrainJournal.file(level).resolveSibling("splineroads_parking").resolve(id.toString());
    }
    private static final class Job {
        boolean forced = ForceBuild.enabled();
        final UUID player;
        final long request,order;
        final Site site;
        final boolean history,undo;
        ParkingLayout lot;
        BlockState floor;
        boolean stops,compare;
        long expected,checked,done;
        ParkingArea.Survey survey=new ParkingArea.Survey(0,0);
        String abort;
        ChunkPos ticket;
        final Set<ChunkPos> canopyTickets=new HashSet<>();
        Job(UUID player,long request,Site site,boolean history,boolean undo){
            this.player=player;this.request=request;this.site=site;this.history=history;this.undo=undo;
            order=HistoryRetention.nextTime();
        }
        void release(ServerLevel level){
            if(ticket!=null)level.getChunkSource().removeRegionTicket(TICKET,ticket,0,site.id);
            ticket=null;
            for(var extra:canopyTickets)level.getChunkSource().removeRegionTicket(TICKET,extra,0,site.id);
            canopyTickets.clear();
        }
        boolean ready(ServerLevel level,BlockPos at){
            var pos=new ChunkPos(at);
            if(pos.equals(ticket))return true;
            if(canopyTickets.add(pos))level.getChunkSource().addRegionTicket(TICKET,pos,0,site.id);
            return level.getChunkSource().getChunkNow(pos.x,pos.z)!=null;
        }
        void tell(ServerPlayer p,String text,boolean progress){
            if(p==null)return;
            var msg=EditorNetwork.message("status");msg.putLong("Request",request);msg.putString("Text",text);
            msg.putBoolean("ParkingProgress",progress);msg.putBoolean("ParkingBuilt",!progress&&!history&&abort==null);
            msg.putBoolean("Error",!progress&&abort!=null);EditorNetwork.tell(p,msg);
        }
        String result(){
            if(abort!=null)return abort;
            if(!removing.isEmpty())return history?(undo?"已撤销移除停车场":"已重做移除停车场"):"已移除选中铺面及所属车位";
            if(history)return (undo?"已撤销":"已重做")+(site.paving()?"停车场地面":"停车区");
            return site.paving()?"已铺设地面 · "+site.bounds.area()+" 格，可在铺面内划车位":"已划车位 · "+site.spaces+" 个车位，可继续框选";
        }
        Path page(ServerLevel level,long i){return dir(level,site.id).resolve(i+".nbt");}
        record Batch(List<Delta> edits,TerrainJournal.Prepared journal){}
        final Deque<CompletableFuture<Batch>> pages=new ArrayDeque<>();
        long submitted;
        boolean recovering;
        List<Site> removing=List.of();
        CompletableFuture<Map<BlockPos,Delta>> removalSources;
        static Map<BlockPos,Delta> sources(List<Path> files,Bounds b,Bounds whole,int low,int high){
            // Fold paving followed by each dependent zone into one ownership chain.
            // A mismatched intervening player state severs that chain.
            var columns=new LinkedHashMap<BlockPos,Delta>();
            for(var file:files){
                if(!Files.isRegularFile(file))throw new IllegalStateException("缺少停车场原始地形记录，请先恢复存档备份");
                for(var edit:read(file,false,false).edits){
                    var at=edit.pos();
                    if(at.getY()<low||at.getY()>=high||!ParkingArea.owns(b,whole,at))
                        throw new IllegalStateException("停车场地形记录越界");
                    if(!ParkingArea.onPage(b,at)&&(!edit.after().equals(TerrainEdits.AIR)
                            ||!edit.before().block().is(net.minecraft.tags.BlockTags.LEAVES)
                            &&!edit.before().block().is(net.minecraft.tags.BlockTags.LOGS)))
                        throw new IllegalStateException("停车场树冠记录越界");
                    var prev=columns.get(at);
                    if(prev!=null&&!prev.after().equals(edit.before()))throw new IllegalStateException("停车区与铺面记录不一致");
                    columns.put(at,prev==null?edit:new Delta(at,prev.before(),edit.after()));
                }
            }
            return columns;
        }
        static Batch dismantle(Path target,Map<BlockPos,Delta> columns,int y,Map<BlockPos,BlockState> current,Set<BlockPos> protectedPlants){
            var edits=new ArrayList<Delta>();
            for(var change:columns.values()){
                var at=change.pos();var base=new BlockPos(at.getX(),y,at.getZ());
                var surface=columns.get(base);
                // A blocked column may suppress grass regrowth, never an inventory.
                // Verify the exact old cell and its host before retiring the pad.
                if((change.before().data()!=null||change.before().block().hasBlockEntity())
                        &&!change.before().equals(change.after())){
                    if(surface==null||current.get(base)!=surface.after().block()
                            ||current.get(at)!=change.after().block())
                        throw new IllegalStateException("原方块实体的位置或铺面已变化，已保留停车场："+at.toShortString());
                    edits.add(change.reversed());
                    continue;
                }
                if(current.get(at)!=change.after().block())continue;
                if(surface==null){
                    if(!change.after().equals(TerrainEdits.AIR))throw new IllegalStateException("停车场原始地形记录不完整");
                    if(!protectedPlants.contains(base))edits.add(change.reversed());
                    continue;
                }
                if(at.getY()!=y&&!change.before().block().isAir()){
                    // Do not regrow grass into a later modification or an independent model.
                    if(protectedPlants.contains(base)||current.get(base)!=surface.after().block()){
                        if(HandPaving.isStop(change.after().block()))edits.add(new Delta(at,change.after(),TerrainEdits.AIR));
                        continue;
                    }
                }
                if(!change.before().equals(change.after()))edits.add(change.reversed());
            }
            return write(target,edits);
        }
        void submitRemoval(ServerLevel level,Bounds b){
            if(removalSources==null){
                var files=new ArrayList<Path>();
                for(var part:removing){
                    var r=part.bounds;
                    if(b.x()+b.width()<=r.x()||b.z()+b.depth()<=r.z()||b.x()>=r.x()+r.width()||b.z()>=r.z()+r.depth())continue;
                    long index=((b.z()>>4)-(r.z()>>4))*(long)(((r.x()+r.width()-1)>>4)-(r.x()>>4)+1)
                            +(b.x()>>4)-(r.x()>>4);
                    files.add(dir(level,part.id).resolve(index+".nbt"));
                }
                int low=level.getMinBuildHeight(),high=level.getMaxBuildHeight();
                var whole=site.bounds;
                removalSources=CompletableFuture.supplyAsync(()->sources(files,b,whole,low,high),WORKER);
                return;
            }
            if(!removalSources.isDone())return;
            var columns=removalSources.join();
            for(var at:columns.keySet())if(!ParkingArea.onPage(b,at)&&!ready(level,at))return;
            removalSources=null;
            var states=new HashMap<BlockPos,BlockState>();var blocked=new HashSet<BlockPos>();
            var decor=StreetDecorStore.server(level);
            // Source pages may contain deep fill and high cuts. Read only their
            // exact recorded cells plus the existing obstruction check, never an
            // arbitrary extension of the original three-layer capture.
            for(var at:columns.keySet()){
                states.put(at,level.getBlockState(at));
                if(!ParkingArea.onPage(b,at)&&decor.overlaps(new AABB(at)))blocked.add(at.atY(site.y));
            }
            for(int x=b.x();x<b.x()+b.width();x++)for(int z=b.z();z<b.z()+b.depth();z++){
                var base=new BlockPos(x,site.y,z);
                for(int h=0;h<=3;h++){
                    var pos=base.above(h);var value=level.getBlockState(pos);states.put(pos,value);
                    var saved=columns.get(pos);
                    if(h>0&&!value.isAir()&&!HandPaving.isStop(value)
                            &&(saved==null||!saved.before().equals(saved.after())||saved.after().block()!=value))blocked.add(base);
                }
                if(decor.overlaps(new AABB(base.above()).expandTowards(0,2,0)))blocked.add(base);
            }
            var target=page(level,submitted);int y=site.y;
            pages.add(CompletableFuture.supplyAsync(()->dismantle(target,columns,y,states,blocked),WORKER));
            submitted++;release(level);
        }
        static Batch plan(Path path,ParkingArea.Page page,ParkingLayout lot,BlockState floor,boolean stops){
            return write(path,ParkingArea.edits(page,lot,floor,stops));
        }
        static Batch write(Path path,List<Delta> edits){
            try{
                Files.createDirectories(path.getParent());
                var tag=new CompoundTag();tag.put("Changes",TerrainEdits.encode(edits));
                NbtIo.writeCompressed(tag,path);
                try(var file=FileChannel.open(path,StandardOpenOption.WRITE)){file.force(true);}
                return new Batch(edits,null);
            }catch(IOException ex){throw new UncheckedIOException(ex);}
        }
        static Batch read(Path path,boolean reverse,boolean prepare){
            try{
                var tag=NbtIo.readCompressed(path,net.minecraft.nbt.NbtAccounter.unlimitedHeap());
                if(!tag.contains("Changes",Tag.TAG_LIST))throw new IOException("停车场记录损坏");
                var edits=TerrainEdits.decode(tag.getList("Changes",Tag.TAG_COMPOUND));
                if(reverse)edits=edits.stream().map(Delta::reversed).toList();
                var writes=prepare?changed(edits):List.<Delta>of();
                return new Batch(edits,writes.isEmpty()?null:TerrainJournal.prepare(writes));
            }catch(IOException ex){throw new UncheckedIOException(ex);}
        }
        // Same-state entries still participate in verify(). Installing one
        // would needlessly clear and recreate an untouched block entity.
        static List<Delta> changed(List<Delta> edits){
            for(var d:edits)if(d.before().equals(d.after()))
                return edits.stream().filter(e->!e.before().equals(e.after())).toList();
            return edits;
        }
        // A cancelled writer must settle before cleanup. Discard forward reads before reversing.
        boolean drain(){
            if(pages.stream().anyMatch(f->!f.isDone()))return false;
            pages.clear();recovering=true;return true;
        }
        void prefetch(ServerLevel level,boolean scan){
            long total=site.bounds.pages();
            boolean reverse=undo!=recovering,prepare=!scan&&!recovering;
            while(pages.size()<4){
                long i=recovering?done-1-pages.size():(scan?checked:done)+pages.size();
                if(i<0||i>=total)break;
                var path=page(level,i);
                pages.add(CompletableFuture.supplyAsync(()->read(path,reverse,prepare),WORKER));
            }
        }
        boolean loaded(ServerLevel level,Bounds b){
            var pos=new ChunkPos(b.x()>>4,b.z()>>4);
            if(!pos.equals(ticket)){
                release(level);ticket=pos;
                level.getChunkSource().addRegionTicket(TICKET,pos,0,site.id);
            }
            return level.getChunkSource().getChunkNow(pos.x,pos.z)!=null;
        }
        void submit(ServerLevel level){
            var b=site.bounds.page(submitted);
            if(!loaded(level,b))return;
            if(!removing.isEmpty()){submitRemoval(level,b);return;}
            var data=new ParkingArea.Page(b,site.y);
            survey=survey.next(ParkingArea.inspect(level,b,site.y,site.paving(),site.bounds,data));
            if(compare&&submitted+1==site.bounds.pages()&&survey.fingerprint()!=expected)
                throw new IllegalArgumentException("地面在预览后已变化，请重新框选");
            var path=page(level,submitted);
            var layout=lot;var material=floor;boolean wheels=stops;
            pages.add(CompletableFuture.supplyAsync(()->plan(path,data,layout,material,wheels),WORKER));
            submitted++;release(level);
        }
        void verify(ServerLevel level,ServerPlayer p,Bounds b,List<Delta> edits){
            Set<BlockPos> occupied=new HashSet<>();
            for(var d:edits){
                var pos=d.pos();
                if(!level.getWorldBorder().isWithinBounds(pos)||!level.mayInteract(p,pos))
                    throw new IllegalStateException("停车场越界或缺少建造权限 · "+pos.toShortString());
                if(pos.getY()<site.y||pos.getY()>site.y+3||!ParkingArea.onPage(b,pos))
                    ParkingArea.clearance(level,new AABB(pos).deflate(1e-6));
                if(!TerrainEdits.State.raw(level,pos).equals(d.before()))
                    throw new IllegalStateException("停车场区域的方块已改变 · "+pos.toShortString());
                occupied.add(pos);
            }
            for(var d:edits)if(d.pos().getY()==site.y&&ParkingArea.onPage(b,d.pos())){
                ParkingArea.checkSupport(level,d.pos(),d.after().block());
                if(!removing.isEmpty())continue;
                for(int h=1;h<=3;h++){
                    var above=d.pos().above(h);
                    if(!occupied.contains(above)&&!level.isEmptyBlock(above))throw new IllegalStateException("停车场上方已变化 · "+above.toShortString());
                }
            }
            if(removing.isEmpty()&&!edits.isEmpty())ParkingArea.clearance(level,new AABB(b.x(),site.y,b.z(),b.x()+b.width(),site.y+4,b.z()+b.depth()).deflate(1e-6));
        }
        boolean step(ServerLevel level,GraphStorage store,ServerPlayer p){
            long total=site.bounds.pages();
            boolean scan=!recovering&&checked<total;
            if(scan&&!history){
                if(submitted<total&&pages.size()<4){
                    submit(level);return ticket==null;
                }
            }else prefetch(level,scan);
            var future=pages.getFirst();
            if(!future.isDone())return false;
            long i=recovering?done-1:scan?checked:done;
            var b=site.bounds.page(i);
            if(!loaded(level,b))return false;
            var batch=future.join();
            var edits=batch.edits;
            for(var d:edits)if(!ParkingArea.onPage(b,d.pos())&&!ready(level,d.pos()))return false;
            pages.removeFirst();
            if(!recovering)verify(level,p,b,edits);
            else edits=edits.stream().filter(d->TerrainEdits.State.raw(level,d.pos()).equals(d.before())).toList();
            if(scan){
                checked++;release(level);
                if(checked==total)prefetch(level,false);
                return checked<total;
            }
            edits=changed(edits);
            var transaction=TerrainJournal.begin(level,edits,batch.journal);
            try{TerrainEdits.write(level,edits);}
            catch(RuntimeException ex){TerrainJournal.recover(level,store);throw ex;}
            done+=recovering?-1:1;
            store.setDirty();
            if(transaction!=null){
                store.lastTerrainTransaction=transaction;
                TerrainJournal.queueCheckpoint(level);
            }
            release(level);
            return false;
        }
    }

    void checkIdle(ServerPlayer p){
        if(running.containsKey(p.getUUID()))throw new IllegalArgumentException("停车场任务尚未完成，可先取消");
    }
    private void enqueue(ServerPlayer p,Job job){
        checkIdle(p);
        // Only removal, redo of removal and undo of creation lift layers.
        if(job.removing.isEmpty()?job.undo&&!canLift(job.site,List.of(job.site))
                :!job.undo&&!canLift(job.removing.get(0),job.removing))
            throw new IllegalArgumentException("请先移除覆盖在上方的停车场铺面或车位区");
        var a=job.site.bounds;
        for(var other:running.values()){
            var b=other.site.bounds;
            if(Math.abs(job.site.y-other.site.y)<4&&a.x()<b.x()+b.width()&&b.x()<a.x()+a.width()&&a.z()<b.z()+b.depth()&&b.z()<a.z()+a.depth())
                throw new IllegalArgumentException("范围内已有停车场任务");
        }
        running.put(job.player,job);
        job.tell(p,"正在检查停车场 · "+a.pages()+" 个区块",true);
    }
    private void remove(ServerPlayer p,CompoundTag t){
        var id=t.getUUID("Pad");
        var pad=entries.get(id);
        if(pad==null||!live.contains(id)||!pad.surface())throw new IllegalArgumentException("铺面已变化，请重新选择");
        if(zoned.contains(id))throw new IllegalArgumentException("园区配套停车场请随街区一起撤销");
        var parts=new ArrayList<Site>();parts.add(pad);
        boolean reached=false;
        for(var other:sites()){
            if(other.id.equals(pad.id)){reached=true;continue;}
            if(other.surface()||other.y!=pad.y||other.host!=null&&!other.host.equals(id)||pad.forced&&!reached)continue;
            var a=pad.bounds;var b=other.bounds;
            if(a.contains(b))parts.add(other);
            else if(a.x()<b.x()+b.width()&&b.x()<a.x()+a.width()&&a.z()<b.z()+b.depth()&&b.z()<a.z()+a.depth())
                throw new IllegalArgumentException("有跨铺面的车位区，无法只移除这一块");
        }
        for(var part:parts){
            if(legacy.contains(part.id))throw new IllegalArgumentException("旧版铺面缺少独立恢复记录，请使用原施工历史");
            if(!p.getUUID().equals(owners.get(part.id))&&!EditorServer.administrator(p))
                throw new IllegalArgumentException("请由铺面和车位所有者或管理员移除");
        }
        var job=new Job(p.getUUID(),t.getLong("Request"),new Site(UUID.randomUUID(),pad.bounds,pad.y,0),false,false);
        if(parts.stream().anyMatch(Site::forced))job.forced=true;
        job.removing=List.copyOf(parts);enqueue(p,job);
    }
    void start(ServerPlayer p,CompoundTag t){
        if(t.getString("Op").equals("remove")){remove(p,t);return;}
        for(String key:List.of("X0","Z0","X1","Z1","Y"))
            if(!t.contains(key,Tag.TAG_INT))throw new IllegalArgumentException("缺少停车场参数");
        var b=Site.bounds(t);int y=t.getInt("Y");var level=p.serverLevel();
        if(y<level.getMinBuildHeight()||y>=level.getMaxBuildHeight()-3)throw new IllegalArgumentException("超出世界高度");
        ParkingLayout lot=null;BlockState floor=null;
        switch(t.getString("Op")){
            case "pave" -> floor=HandPaving.floor(ParkingFloor.Finish.parse(t.getString("Material")));
            case "mark" -> lot=ParkingLayout.plan(b,new ParkingLayout.Size(t.getInt("Length"),t.getInt("Width"),t.getInt("Aisle")),
                    ParkingLayout.Direction.valueOf(t.getString("Direction")));
            default -> throw new IllegalArgumentException("请选择铺设地面或划车位");
        }
        UUID host=null;
        if(lot!=null){
            if(ForceBuild.enabled()){
                b=new Bounds(lot.x(),lot.z(),lot.widthX(),lot.widthZ());
                floor=HandPaving.floor(ParkingFloor.Finish.ASPHALT);
            }
            // A later forced layer can cover an older pad. Bind marks to
            // their own surface so removing that layer leaves the older one.
            for(var s:sites())if(s.surface()&&s.y==y&&s.bounds.contains(b))
                host=ForceBuild.enabled()||s.forced?s.id:null;
        }
        String material=floor!=null&&floor.getValue(ParkingFloor.FINISH)==ParkingFloor.Finish.CUSTOM
                ?net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(SurfaceDecorations.block(t.getString("Material"))).toString():"";
        var site=new Site(UUID.randomUUID(),b,y,lot==null?0:lot.count(),material,ForceBuild.enabled(),host);
        var job=new Job(p.getUUID(),t.getLong("Request"),site,false,false);
        job.floor=floor;job.lot=lot;job.stops=t.getBoolean("Stops");
        job.compare=!t.getBoolean("Remote");job.expected=t.getLong("Ground");
        if(b.pages()==1&&level.hasChunkAt(new BlockPos(b.x(),y,b.z()))){
            var current=ParkingArea.inspect(level,b,y,site.paving());
            if(job.compare&&job.expected!=current.fingerprint())throw new IllegalArgumentException("地面在预览后已变化，请重新框选");
        }
        enqueue(p,job);
    }
    boolean history(ServerPlayer p,UUID id,boolean undo,long request){
        var site=entries.get(id);if(site==null||zoned.contains(id))return false;
        if(legacy.contains(id)){
            // Legacy undo writes via AreaPlanting, bypassing enqueue.
            if(undo){
                if(!canLift(site,List.of(site)))
                    throw new IllegalArgumentException("请先移除覆盖在上方的停车场铺面或车位区");
                for(var job:running.values())if(overlaps(site,job.site))throw new IllegalArgumentException("范围内已有停车场任务");
            }
            return false;
        }
        var job=new Job(p.getUUID(),request,site,true,undo);
        if(removals.containsKey(id)){
            var ids=removals.get(id);
            if(ids.stream().anyMatch(k->live.contains(k)==undo))throw new IllegalArgumentException("原停车场记录已变化");
            job.removing=ids.stream().map(entries::get).toList();
        }else if(live.contains(id)!=undo)throw new IllegalArgumentException("原停车场已移除或变化");
        enqueue(p,job);return true;
    }
    void cancel(ServerPlayer p){
        var j=running.get(p.getUUID());if(j!=null)j.abort="已取消停车场操作";
    }
    private final Set<UUID> retired=new HashSet<>();
    // Called after publishing the graph file, so a crash cannot leave the last durable
    // history pointing at pages already deleted by the retention budget.
    void afterSave(EditHistory history){
        // A live pad owns its before-images even after it falls out of the undo book.
        // An undoable removal pins those same source pages until its own history expires.
        var pinned=new HashSet<>(live);
        removals.forEach((id,sources)->{if(history.contains(id))pinned.addAll(sources);});
        entries.values().removeIf(site->{
            if(pinned.contains(site.id)||history.contains(site.id)||legacy.contains(site.id)||running.values().stream().anyMatch(j->j.site.id.equals(site.id)))return false;
            if(retired.add(site.id))cleanup.add(new Cleanup(site.id,site.bounds.pages()));
            owners.remove(site.id);removals.remove(site.id);return true;
        });
    }
    void tick(ServerLevel level,GraphStorage store){
        if(!cleanup.isEmpty()){
            var task=cleanup.remove();var path=dir(level,task.id);
            try{
                long n=task.pages;
                for(int i=0;i<8&&n>0;i++)Files.deleteIfExists(path.resolve(--n+".nbt"));
                if(n>0)cleanup.add(new Cleanup(task.id,n));else Files.deleteIfExists(path);
            }catch(IOException ex){com.mojang.logging.LogUtils.getLogger().warn("Parking history cleanup failed",ex);}
        }
        if(running.isEmpty()||!TerrainJournal.advanceCheckpoint(level))return;
        var job=running.values().iterator().next();
        try(var policy=ForceBuild.scope(job.forced)){
        var p=level.getServer().getPlayerList().getPlayer(job.player);
        if(p==null||p.serverLevel()!=level||!p.isCreative()||!p.mayBuild())job.abort="停车场操作中断，恢复地面";
        long total=job.site.bounds.pages();
        if(job.history&&job.abort==null&&!store.history.contains(job.site.id))
            job.abort="操作记录已改变，恢复地面";
        if(job.abort!=null&&!job.recovering&&!job.drain()){
            running.remove(job.player);running.put(job.player,job);return;
        }
        if(job.done==(job.abort==null?total:0)){
            job.release(level);running.remove(job.player);
            if(job.abort==null){
                var id=job.site.id;
                if(job.history)store.history.move(job.player,id,job.undo);
                else{
                    entries.put(id,job.site);owners.put(id,job.player);
                    if(!job.removing.isEmpty())removals.put(id,job.removing.stream().map(Site::id).toList());
                    store.history.record(job.player,new EditHistory.Change(id,List.of(),List.of()),job.order);
                }
                if(!job.removing.isEmpty()){
                    for(var part:job.removing)if(job.undo)reactivate(part.id);else live.remove(part.id);
                }else if(job.undo)live.remove(id);else if(job.history)reactivate(id);else live.add(id);
                revision++;
            }else if(!job.history)cleanup.add(new Cleanup(job.site.id,Math.max(job.checked,job.submitted)));
            store.setDirty();level.getDataStorage().save();
            job.tell(p,job.result(),false);return;
        }
        if(level.getGameTime()%10==0)job.tell(p,(job.abort!=null?"正在恢复":job.checked<total?"正在检查":"正在施工")+" · "+(job.abort==null&&job.checked<total?job.checked:job.done)+"/"+total+" 区块",true);
        try{
            long until=System.nanoTime()+3_000_000;
            for(int n=0;n<8;n++){
                if(!job.step(level,store,p)||System.nanoTime()>=until)break;
            }
        }catch(RuntimeException ex){
            if(job.abort!=null){
                job.pages.clear();
                com.mojang.logging.LogUtils.getLogger().error("Parking recovery blocked, keeping checkpoint",ex);
                job.tell(p,"恢复停车场失败，已保留记录 · "+ex.getMessage(),true);
            }else {
                var reason=ex instanceof CompletionException&&ex.getCause()!=null?ex.getCause():ex;
                job.abort=Objects.toString(reason.getMessage(),"停车场文件读写失败");
            }
        }
        if(running.size()>1){running.remove(job.player);running.put(job.player,job);}
        }
    }
    CompoundTag save(){
        var t=new CompoundTag();var records=new ListTag();var pending=new ListTag();
        entries.forEach((id,site)->{var row=site.save();row.putBoolean("Live",live.contains(id));row.putBoolean("Legacy",legacy.contains(id));
            if(zoned.contains(id))row.putBoolean("Zoned",true);
            if(owners.containsKey(id))row.putUUID("Owner",owners.get(id));
            if(removals.containsKey(id)){
                var parts=new ListTag();for(var part:removals.get(id))parts.add(NbtUtils.createUUID(part));row.put("Removed",parts);
            }
            records.add(row);
        });
        for(var job:running.values()){
            var row=job.site.save();row.putUUID("Player",job.player);row.putLong("Done",job.done);
            row.putLong("Checked",Math.max(job.submitted,job.checked));if(job.forced)row.putBoolean("Forced",true);row.putBoolean("History",job.history);row.putBoolean("Undo",job.undo);pending.add(row);
        }
        t.put("Sites",records);t.put("Running",pending);return t;
    }
    void read(CompoundTag t){
        for(var value:t.getList("Sites",Tag.TAG_COMPOUND)){
            var row=(CompoundTag)value;var site=Site.read(row);entries.put(site.id,site);if(row.getBoolean("Live"))live.add(site.id);if(row.getBoolean("Legacy"))legacy.add(site.id);
            if(row.getBoolean("Zoned"))zoned.add(site.id);
            if(row.hasUUID("Owner"))owners.put(site.id,row.getUUID("Owner"));
            if(row.contains("Removed"))removals.put(site.id,row.getList("Removed",Tag.TAG_INT_ARRAY).stream().map(NbtUtils::loadUUID).toList());
        }
        for(var value:t.getList("Running",Tag.TAG_COMPOUND)){
            var row=(CompoundTag)value;
            var job=new Job(row.getUUID("Player"),-1,Site.read(row),row.getBoolean("History"),row.getBoolean("Undo"));
            job.forced=row.getBoolean("Forced");job.checked=row.getLong("Checked");job.done=row.getLong("Done");job.abort="恢复上次未完成的停车场操作";running.put(job.player,job);
        }
    }
}
