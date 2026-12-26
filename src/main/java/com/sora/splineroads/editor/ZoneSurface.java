package com.sora.splineroads.editor;

import com.sora.splineroads.graph.ForceBuild;
import com.sora.splineroads.editor.StreetZone.Lot;
import com.sora.splineroads.editor.ParkingLayout.Bounds;
import java.lang.ref.WeakReference;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

/**
 * Grade only the rotated lot, its actual walk and stalls. The road engine owns
 * its separate road prism. The datum is selected by the player or by the road,
 * never by the highest obstruction. A new survey yields after a small number
 * of columns. Neither preview nor this class writes to the world.
 */
final class ZoneSurface {
    private ZoneSurface(){}
    private static final long MASK=0xffff000000000000L, VERSION=0x4754000000000000L;
    private static final BlockState AIR=Blocks.AIR.defaultBlockState(), FILL=Blocks.STONE_BRICKS.defaultBlockState();
    private static final ThreadLocal<WeakReference<Progress>> ACTIVE=new ThreadLocal<>();
    private record Totals(int cuts,int fills,int entities){}
    // Display only, never the source of an approved edit. Do not retain worlds
    // or player inventories after a preview has been sent.
    private static final Map<Lot,Totals> totals=Collections.synchronizedMap(new WeakHashMap<>());

    static String description(Collection<Lot> lots){
        int cuts=0,fills=0,entities=0;
        for(var lot:lots){
            var n=totals.get(lot);
            if(n!=null){cuts+=n.cuts();fills+=n.fills();entities+=n.entities();}
        }
        return lots.isEmpty()?"":" · 挖 "+cuts+" 填 "+fills+(entities==0?"":" · 含方块实体 "+entities);
    }
    static void includeRoad(Lot lot,List<TerrainEdits.Delta> deltas){
        var t=totals.get(lot);
        if(t==null)return;
        int cuts=t.cuts(),fills=t.fills(),entities=t.entities();
        for(var d:deltas){
            if(!d.before().block().isAir()&&d.after().block().isAir())cuts++;
            if(d.before().block().isAir()&&d.after().equals(TerrainEdits.FILL))fills++;
            if(d.before().data()!=null)entities++;
        }
        totals.put(lot,new Totals(cuts,fills,entities));
    }
    private static boolean legacy(Lot lot){return lot.ground()!=0 && (lot.ground()&MASK)!=VERSION;}
    static Lot inspect(ServerLevel level,Lot lot,Map<BlockPos,BlockState> edits,Set<BlockPos> keep){
        return inspect(level,lot,edits,keep,null);
    }
    static Lot inspect(ServerLevel level,Lot lot,Map<BlockPos,BlockState> edits,Set<BlockPos> keep,Map<BlockPos,BlockState> template){
        if(legacy(lot))return LegacyZoneSupport.inspect(level,lot,edits,keep,template);
        var ref=ACTIVE.get();
        var progress=ref==null?null:ref.get();
        var scan=progress==null?null:progress.scan;
        if(scan==null||scan.result==null||scan.level!=level||lot!=scan.result&&lot!=scan.source&&!lot.equals(scan.source)){
            // Existing callers can refit an individual small estate after a
            // setback. Large station/airport work uses Progress on every pass.
            scan=new Scan(level,lot);
            while(!scan.step()){}
        }
        if(edits!=null)scan.writePlan(edits);
        return scan.result;
    }

    static final class Progress {
        private Scan scan;
        SiteApproval receipt(ServerLevel level,Lot lot){
            if(scan==null || scan.level!=level || scan.result!=lot){
                scan=new Scan(level,lot);
                while(!scan.step()){}
            }
            return scan.recorded;
        }
        boolean advance(ServerLevel level,Lot lot){return advance(level,lot,null);}
        boolean advance(ServerLevel level,Lot lot,SiteApproval approved){
            if(legacy(lot))return true;
            if(scan==null||scan.level!=level||scan.source!=lot&&!scan.source.equals(lot))scan=new Scan(level,lot,approved);
            if(scan.result==null&&!scan.step())return false;
            ACTIVE.set(new WeakReference<>(this));
            return true;
        }
        void reset(){
            scan=null;
            var ref=ACTIVE.get();
            if(ref!=null&&ref.get()==this)ACTIVE.remove();
        }
    }

    private static final class Scan {
        final ServerLevel level;
        final Lot source;
        final GraphStorage store;
        final StreetDecorStore decor;
        final List<ParkingJobs.Site> sites;
        final List<Lot> members;
        final int datum;
        // A large cut can run into millions of blocks. A long and one bit
        // per sample suffice. Allocate BlockPos objects only if a template
        // actually needs to merge the cut with its detailed geometry.
        final LongArrayList columns=new LongArrayList();
        final BitSet foundation=new BitSet();
        void support(BlockPos pos){
            foundation.set(columns.size());
            columns.add(pos.asLong());
        }
        void writePlan(Map<BlockPos,BlockState> edits){
            for(int i=0;i<columns.size();i++)
                edits.put(BlockPos.of(columns.getLong(i)),foundation.get(i)?FILL:AIR);
        }
        final IdentityHashMap<BlockState,Integer> names=new IdentityHashMap<>();
        final List<BlockPos> path;
        final List<Boolean> halves;
        final BlockPos.MutableBlockPos cursor=new BlockPos.MutableBlockPos();
        final long revision;
        List<BlockPos> angled;
        Set<BlockPos> house;
        int part,cell,count,height,cuts,fills,entities;
        long profile=0xcbf29ce484222325L;
        Lot result;
        final SiteApproval recorded, expected;
        int seen;
        Scan(ServerLevel level,Lot lot){this(level,lot,null);}
        Scan(ServerLevel level,Lot lot,SiteApproval approved){
            expected=approved;
            recorded=approved==null ? new SiteApproval() : null;
            this.level=level;source=lot;datum=lot.door().getY();
            store=GraphStorage.stored(level);revision=store.graph.revision();
            sites=store.parking.sites();decor=StreetDecorStore.server(level);
            members=lot.members();
            int n=lot.path().size();
            if(lot.estate()!=null||lot.link()!=null){
                path=lot.path().stream().map(p->p.atY(datum-1)).toList();
                halves=Collections.nCopies(n,false);
            }else{
                // Retain the half-step transition into a sloping street without
                // treating arbitrary terrain as a mandatory stair or a fixed pad.
                int[] supports=new int[n];double[] surface=new double[n];
                Arrays.fill(supports,datum-1);Arrays.fill(surface,datum);
                path=new ArrayList<>(n);halves=new ArrayList<>(n);
                LegacyZoneSupport.walk(level,lot,datum,datum,0,supports,surface,new boolean[n],path,halves);
            }
            begin();
        }
        private void begin(){
            cell=0;
            if(part==members.size()){
                count=path.size();height=source.link()!=null?5:3;
                angled=path;house=null;
            }else if(part<members.size()){
                Lot l=members.get(part);
                height=Math.max(2,ZoneBuildings.roofHeight(l));
                angled=l.angle()==0?null:l.footprint();
                count=angled==null?Math.multiplyExact(l.width(),l.depth()):angled.size();
                house=ZoneFarm.isFarm(source)?new HashSet<>(ZoneFarm.house(l).footprint()):null;
            }
        }
        boolean step(){
            if(revision!=store.graph.revision())throw new IllegalArgumentException("挖填预览期间路网已变化，请重新预览");
            long until=System.nanoTime()+4_000_000L;
            int units=0;
            while(part<=members.size()){
                if(cell==count){part++;begin();continue;}
                BlockPos tile;
                if(angled==null){
                    var l=members.get(part);
                    tile=l.pos(cell/l.depth(),-1,cell%l.depth());
                }else tile=angled.get(cell);
                column(tile,house!=null&&!house.contains(tile)?2:height);
                cell++;
                if((++units&63)==0&&(units>=4096||System.nanoTime()>=until))return false;
            }
            long signature=VERSION|(profile&~MASK);
            if(expected!=null)expected.finish(level,seen);
            if(source.ground()!=0){
                if(!source.path().equals(path)||!source.halfSteps().equals(halves))
                    throw new StreetZone.Facility("入户路径或坡度已改变",source.door());
                if(source.ground()!=signature && expected==null)
                    throw new StreetZone.Facility("地块与原施工记录不符",source.door());
                result=source.ground()==signature?source:source.placed(0,signature,path,halves);
            }else result=source.placed(0,signature,path,halves);
            totals.put(result,new Totals(cuts,fills,entities));
            return true;
        }
        private void mix(long value){profile=(profile^value)*0x100000001b3L;}
        private void record(BlockPos pos,BlockState state){
            if(state.is(Blocks.BEDROCK)&&!ForceBuild.enabled())throw new StreetZone.Facility("基岩不能挖除",pos);
            if(state.is(Blocks.LIGHT)&&TerrainEdits.roadLight(store,pos)&&!ForceBuild.enabled())
                throw new StreetZone.Facility("与 SR 道路光源重叠",pos);
            mix(pos.asLong());
            mix(names.computeIfAbsent(state,s->s.toString().hashCode()));
            net.minecraft.nbt.CompoundTag tag=null;
            if(state.hasBlockEntity()){
                // NBT goes only into the server's journal. The client receives
                // counts, never inventory contents or block entity tags.
                var entity=level.getBlockEntity(pos);
                if(entity!=null){entities++;tag=entity.saveWithFullMetadata(level.registryAccess());mix(tag.hashCode());}
            }
            if(expected==null)recorded.record(pos,state,tag);
            else seen=expected.compare(level,seen,pos,state,tag);
        }
        private void column(BlockPos floor,int height){
            int x=floor.getX(),y=floor.getY(),z=floor.getZ();
            if(level.isOutsideBuildHeight(floor)||y+height>=level.getMaxBuildHeight())
                throw new StreetZone.Facility("超出建造高度",floor);
            if(!level.getWorldBorder().isWithinBounds(floor))throw new StreetZone.Facility("超出世界边界",floor);
            if(!level.hasChunkAt(floor))throw new BuildWorkload.NeedsChunks(floor);
            int bottom=y;
            // Fill cavities below the *new* platform, stopping at the first
            // supporting surface. Bedrock below the works can be left in place.
            for(int h=y-1;h>=level.getMinBuildHeight();h--){
                cursor.set(x,h,z);
                var s=level.getBlockState(cursor);
                if(s.is(Blocks.BEDROCK)||s.isFaceSturdy(level,cursor,Direction.UP))break;
                record(cursor,s);bottom=h;
                support(cursor);
                fills++;
            }
            var base=level.getBlockState(floor);
            record(floor,base);
            // A cut-out in a custom floor still needs ground. All actual
            // template blocks and paving are applied after this base course.
            if(!base.isFaceSturdy(level,floor,Direction.UP)||base.hasBlockEntity()||!base.getFluidState().isEmpty()){
                support(floor);
                if(base.isAir())fills++;else cuts++;
            }
            int crown=level.getHeight(Heightmap.Types.WORLD_SURFACE,x,z)-1;
            int top=y+height;
            boolean continuous=true,stem=false;
            for(int h=y+1;h<=crown;h++){
                cursor.set(x,h,z);
                BlockState state=level.getBlockState(cursor);
                boolean leaf=state.is(BlockTags.LEAVES)&&(!state.hasProperty(LeavesBlock.PERSISTENT)||!state.getValue(LeavesBlock.PERSISTENT));
                boolean log=state.is(BlockTags.LOGS);
                if(h>top){
                    // Only extend a cut through solid terrain still connected
                    // to the excavation, a severed trunk, or its natural crown.
                    // An air gap protects unrelated structures overhead.
                    if(state.isAir()){
                        continuous=false;stem=false;
                        if(h>top+32)break;
                        continue;
                    }
                    if(!continuous&&!leaf&&!(stem&&log))break;
                    top=h;
                }
                if(state.isAir()){continuous=false;stem=false;continue;}
                stem=log;
                record(cursor,state);
                columns.add(cursor.asLong());
                cuts++;
            }
            checkInfrastructure(floor,bottom,top);
        }
        private void checkInfrastructure(BlockPos floor,int bottom,int top){
            if (ForceBuild.enabled()) return;
            int x=floor.getX(),z=floor.getZ();
            for(var site:sites){
                var b=site.bounds();
                if(site.y()>=bottom&&site.y()<=top&&x>=b.x()&&x<b.x()+b.width()&&z>=b.z()&&z<b.z()+b.depth())
                    throw new StreetZone.Facility("与既有 SR 停车区重叠",floor.atY(site.y()));
            }
            boolean roads=!store.spatial.in(ChunkPos.asLong(floor)).isEmpty();
            if(decor.objects().isEmpty()&&!roads)return;
            var bounds=new AABB(x,bottom,z,x+1,top+1,z+1).deflate(.001);
            if(!decor.objects().isEmpty()&&decor.overlaps(bounds)){
                for(var item:decor.objects())if(item.bounds().intersects(bounds))
                    throw new StreetZone.Facility("与道路设施重叠 · "+item.label(),floor.atY((int)Math.floor(Math.max(bounds.minY,item.bounds().minY))));
            }
            if(roads){
                var hits=store.spatial.collisionShapes(level,bounds);
                if(!hits.isEmpty())throw new StreetZone.Facility("与 SR 道路或附属结构重叠",
                        floor.atY((int)Math.floor(Math.max(bounds.minY,hits.get(0).min(Direction.Axis.Y)))));
            }
        }
    }
    static void checkParking(ServerLevel level,Lot lot,List<ParkingJobs.Site> sites){
        int y=EstateRoads.parkingY(lot);
        var pads=HubForecourt.present(lot)?HubForecourt.courts(lot).stream().map(HubForecourt.Court::paving).toList()
                :ZoneEstate.parking(lot).stream().map(px->new Bounds(px.x(),px.z(),px.widthX(),px.widthZ())).toList();
        for(var b:pads){
            int count=0;
            for(int i=0;i<lot.path().size();i++){
                var p=lot.path().get(i);
                if(p.getX()>=b.x()&&p.getX()<b.x()+b.width()&&p.getZ()>=b.z()&&p.getZ()<b.z()+b.depth()){
                    if(p.getY()!=y||lot.halfSteps().get(i))throw new StreetZone.Facility("停车区与车道有高差",p);
                    count++;
                }
            }
            if(count!=(long)b.width()*b.depth())throw new IllegalArgumentException("停车场超出已勘测地面");
        }
    }
}
