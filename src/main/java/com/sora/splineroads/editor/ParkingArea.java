package com.sora.splineroads.editor;

import com.sora.splineroads.graph.ForceBuild;
import com.sora.splineroads.HandPaving;
import com.sora.splineroads.ParkingFloor;
import com.sora.splineroads.editor.ParkingLayout.Bounds;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import com.sora.splineroads.RoadCollisionBlocks;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/** One level pad, with the original surface, earthwork and vegetation journalled in the same edit. */
public final class ParkingArea {
    public record Survey(long fingerprint,long grass,long cut,long fill,long water) {
        public Survey(long fingerprint,long grass){this(fingerprint,grass,0,0,0);}
        public Survey next(Survey part){
            return new Survey(fingerprint*31+part.fingerprint,grass+part.grass,cut+part.cut,fill+part.fill,water+part.water);
        }
    }

    // Recheck ownership and exact state in ParkingJobs.verify. A suspended
    // block is still a valid journal entry and is restored with flag 50.
    static void checkSupport(Level level,BlockPos base,BlockState state){
        if(!level.getWorldBorder().isWithinBounds(base)) throw blocked(base,state);
    }

    static void clearance(Level level,AABB box){
        if (ForceBuild.enabled()) return;
        var decor=level instanceof ServerLevel server?StreetDecorStore.server(server):StreetDecorStore.client(level);
        if(decor.overlaps(box))throw new IllegalArgumentException("范围内有既有设施");
        if(ContinuousCollision.decorationTop(level,box,box.minY)>box.minY ||
            ContinuousCollision.blockShapes(List.of(),level,box,null).iterator().hasNext())
            throw new IllegalArgumentException("范围内有道路或附属设施");
    }

    public static Survey inspect(Level level,Bounds lot,int y,boolean paving){
        return inspect(level,lot,y,paving,lot,null);
    }
    public static Survey inspect(Level level,Bounds lot,int y,boolean paving,Bounds whole){
        return inspect(level,lot,y,paving,whole,null);
    }
    private static IllegalArgumentException blocked(BlockPos at,BlockState state){
        return new IllegalArgumentException(BuiltInRegistries.BLOCK.getKey(state.getBlock())+" · "+at.toShortString());
    }
    private static void protect(Level level,BlockPos at,BlockState state){
        if(ForceBuild.enabled()) return;
        if(state.is(Blocks.BEDROCK)) throw blocked(at,state);
        if(RoadCollisionBlocks.isDeck(state)) throw blocked(at,state);
        if(level instanceof ServerLevel server && state.is(Blocks.LIGHT)
                && TerrainEdits.roadLight(GraphStorage.stored(server),at))
            throw new IllegalArgumentException("与 SR 道路光源重叠 · "+at.toShortString());
        if(level instanceof ServerLevel server && (state.getBlock() instanceof ParkingFloor || HandPaving.isStop(state)))
            for(var site:GraphStorage.stored(server).parking.sites())
                if((site.y()==at.getY()||site.y()+1==at.getY())&&onPage(site.bounds(),at))
                    throw new IllegalArgumentException("与已登记停车场重叠 · "+at.toShortString());
    }
    private static boolean earth(BlockState state){
        return state.is(BlockTags.OVERWORLD_CARVER_REPLACEABLES)||state.is(BlockTags.NETHER_CARVER_REPLACEABLES);
    }
    static boolean onPage(Bounds page,BlockPos at){
        return at.getX()>=page.x()&&at.getX()<page.x()+page.width()
                &&at.getZ()>=page.z()&&at.getZ()<page.z()+page.depth();
    }
    static boolean owns(Bounds page,Bounds whole,BlockPos at){
        // Assign an overhanging crown to exactly one boundary page. Its
        // coordinates stay outside the lot and it never becomes parking.
        return onPage(page,new BlockPos(Math.max(whole.x(),Math.min(at.getX(),whole.x()+whole.width()-1)),
                at.getY(),Math.max(whole.z(),Math.min(at.getZ(),whole.z()+whole.depth()-1))));
    }
    private static boolean support(Level level,BlockPos at,BlockState s){
        return s.isFaceSturdy(level,at,Direction.UP);
    }
    static Survey inspect(Level level,Bounds lot,int y,boolean paving,Bounds whole,Page capture){
        int x=lot.x(),z=lot.z(),endX=x+lot.width(),endZ=z+lot.depth();
        if(y<level.getMinBuildHeight()||y>=level.getMaxBuildHeight()-3||
            x< -29999984||z< -29999984||x>29999984-lot.width()||z>29999984-lot.depth())
            throw new IllegalArgumentException("超出世界范围");
        var data=capture==null?new Page(lot,y):capture;

        long hash=1,water=0;
        clearance(level,new AABB(x,y,z,endX,y+4,endZ).deflate(1e-6));
        for(int i=x;i<endX;i++)for(int j=z;j<endZ;j++){
            var base=new BlockPos(i,y,j);
            if(!level.hasChunkAt(base)||!level.getWorldBorder().isWithinBounds(base))
                throw new IllegalArgumentException("请在世界边界和已加载区块内框选");
            var state=level.getBlockState(base);
            data.states[data.offset(i,j,0)]=state;
            hash=31*hash+Block.getId(state);
            if(!paving&&(!ForceBuild.enabled()||state.getBlock() instanceof ParkingFloor)){
                if(!(state.getBlock() instanceof ParkingFloor))throw new IllegalArgumentException("越出停车场地面，请先铺设地面");
                if(!ForceBuild.enabled()&&state.getValue(ParkingFloor.MARK)!=ParkingFloor.Mark.FREE)throw new IllegalArgumentException("与已有停车区重叠，请重新框选");
            }else{
                protect(level,base,state);
                if(state.is(Blocks.WATER))water++;
                if(state.hasBlockEntity() && level instanceof ServerLevel server)
                    data.entities.put(base,TerrainEdits.State.raw(server,base));
                for(int bottom=y-1;bottom>=level.getMinBuildHeight();bottom--){
                    var at=new BlockPos(i,bottom,j);var existing=level.getBlockState(at);
                    if(support(level,at,existing))break;
                    protect(level,at,existing);
                    data.change(level,at,existing,TerrainEdits.FILL);
                }
            }
            int crown=level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE,i,j)-1;
            boolean contiguous=true,stem=false;
            for(int h=1;y+h<=crown;h++){
                BlockPos at=base.above(h);
                var existing=level.getBlockState(at);
                if(existing.isAir()){
                    contiguous=false;stem=false;
                    if(h>35)break;
                    continue;
                }
                // Do not follow a material match through an air gap into a
                // separate timber roof or a player's persistent hedge.
                boolean log=existing.is(BlockTags.LOGS);
                if(h>3 && !contiguous && !(stem&&log) && !naturalLeaf(existing))break;
                stem=log;
                protect(level,at,existing);
                data.change(level,at,existing,TerrainEdits.AIR);
            }
        }
        long cut=0,fill=0,grass=0;
        for(var edit:data.extras.values()){
            var at=edit.pos();var s=edit.before().block();
            if(s.is(Blocks.WATER))water++;
            if(edit.after().equals(TerrainEdits.FILL))fill++;
            else if(earth(s)||s.is(Blocks.WATER))cut++;
            else grass++;
            hash=(hash*31+at.asLong())*31+Block.getId(s);
            if(at.getY()<y||at.getY()>y+3||!onPage(lot,at))clearance(level,new AABB(at).deflate(1e-6));
        }
        return new Survey(hash,grass,cut,fill,water);
    }

    private static boolean naturalLeaf(BlockState state){
        return state.is(BlockTags.LEAVES) &&
                (!state.hasProperty(LeavesBlock.PERSISTENT)||!state.getValue(LeavesBlock.PERSISTENT));
    }

    private static Direction edge(int sign,Direction low){
        return sign==0?null:sign<0?low:low.getOpposite();
    }

    static void build(ServerPlayer player,GraphStorage store,CompoundTag msg){
        store.parking.start(player,msg);
    }

    /** Only immutable block states are handed to the worker. The owning thread checks the
     * border, support, overhead and road contacts while capturing a single chunk page. */
    static final class Page {
        final Bounds area;
        final int y;
        private final BlockState[] states;
        private final Map<BlockPos,TerrainEdits.Delta> extras=new TreeMap<>();
        private final Map<BlockPos,TerrainEdits.State> entities=new HashMap<>();
        void change(Level level,BlockPos pos,BlockState block,TerrainEdits.State after){
            var before=block.hasBlockEntity()&&level instanceof ServerLevel server ? TerrainEdits.State.raw(server,pos)
                : block.isAir()?TerrainEdits.AIR:new TerrainEdits.State(block,null);
            // An overhead bridge or lamp may pass through the requested
            // clearance. Record an exact observation without dismantling it.
            // At an actual stop location wheelStop folds this same before-image
            // into the reversible placement.
            if(ForceBuild.enabled()&&(RoadCollisionBlocks.isDeck(block)||block.is(Blocks.LIGHT)
                    ||block.is(RoadCollisionBlocks.DRY_LINING.get()))){
                extras.put(pos,new TerrainEdits.Delta(pos,before,before));
                return;
            }
            if(!before.equals(after))extras.put(pos,new TerrainEdits.Delta(pos,before,after));
        }
        Map<BlockPos,TerrainEdits.Delta> extraChanges(ParkingLayout lot){
            // The selected box can exceed the fitted group of marked stalls.
            // A marking job neither paves nor clears its unused border.
            if(lot==null)return extras;
            var extra=new TreeMap<>(extras);
            extra.keySet().removeIf(at -> at.getX()<lot.x()||at.getX()>=lot.x()+lot.widthX()
                 ||at.getZ()<lot.z()||at.getZ()>=lot.z()+lot.widthZ());
            return extra;
        }
        static TerrainEdits.Delta wheelStop(Map<BlockPos,TerrainEdits.Delta> extra,BlockPos pos,TerrainEdits.State stop){
            // A single delta restores even a filled chest replaced by a
            // wheel stop. Never write a second clear to the same position.
            var clearance=extra.remove(pos);
            return new TerrainEdits.Delta(pos,clearance==null?TerrainEdits.AIR:clearance.before(),stop);
        }
        Page(Bounds area,int y){
            this.area=area;this.y=y;states=new BlockState[Math.toIntExact(area.area())*3];
        }
        private int offset(int x,int z,int h){return ((x-area.x())*area.depth()+z-area.z())*3+h;}
        TerrainEdits.State before(int x,int z,int h){
            var state=states[offset(x,z,h)];
            if(state!=null&&state.hasBlockEntity())return entities.get(new BlockPos(x,y+h,z));
            return state==null||state.isAir()?TerrainEdits.AIR:new TerrainEdits.State(state,null);
        }
    }

    static List<TerrainEdits.Delta> edits(Page source,ParkingLayout lot,BlockState floor,boolean stops){
        var page=source.area;int y=source.y;
        var edits=new ArrayList<TerrainEdits.Delta>();
        var extra=source.extraChanges(lot);
        for(int x=page.x();x<page.x()+page.width();x++)for(int z=page.z();z<page.z()+page.depth();z++){
            var base=new BlockPos(x,y,z);
            if(lot==null){
                edits.add(new TerrainEdits.Delta(base,source.before(x,z,0),new TerrainEdits.State(floor,null)));
                continue;
            }
            int dx=x-lot.x(),dz=z-lot.z();
            if(dx<0||dz<0||dx>=lot.widthX()||dz>=lot.widthZ())continue;
            var cell=lot.cell(lot.alongX()?dx:dz,lot.alongX()?dz:dx);
            Direction left=lot.alongX()?Direction.WEST:Direction.NORTH;
            Direction near=lot.alongX()?Direction.NORTH:Direction.WEST;
            var before=source.before(x,z,0);
            var mark=ParkingFloor.Mark.of(edge(cell.side(),left),edge(cell.back(),near));
            // A forced standalone marking supplies asphalt only on missing
            // tiles. Keep any existing finish and the exact original snapshot.
            var tile=before.block().getBlock() instanceof ParkingFloor?before.block():Objects.requireNonNull(floor);
            edits.add(new TerrainEdits.Delta(base,before,new TerrainEdits.State(tile.setValue(ParkingFloor.MARK,mark),null)));
            if(stops&&cell.stop()!=ParkingLayout.Stop.NONE){
                var pos=base.above();
                var stop=new TerrainEdits.State(HandPaving.stop(cell.stop(),left),null);
                edits.add(Page.wheelStop(extra,pos,stop));
            }
        }
        edits.addAll(extra.values());
        return edits;
    }

    /** Recognize the persisted painted blocks without changing the format of previous history entries. */
    static String checkHistory(ServerLevel level,EditHistory.Change change,boolean undo){
        var edits=(undo?change.previous():change.next()).entries().get(change.id());
        if(edits==null)return "植树";
        String label=null;
        for(var edit:edits){
            var state=edit.after().block();
            if(HandPaving.marked(state)){label="停车场";break;}
            if(state.getBlock() instanceof ParkingFloor){
                label=state.getValue(ParkingFloor.MARK)==ParkingFloor.Mark.FREE?"停车场地面":"停车区";
                break;
            }
        }
        if(label==null)return "植树";
        // Only the edit's own stops or original grass can occupy the clearance volume.
        // AreaPlanting.apply compares their exact states before writing the transaction.
        var aboveEdits=new HashSet<BlockPos>();
        for(var edit:edits)if(edit.after().equals(TerrainEdits.AIR)||HandPaving.isStop(edit.after().block()))
            aboveEdits.add(edit.pos());
        AABB box=null;
        for(var edit:edits){
            if(aboveEdits.contains(edit.pos()))continue;
            var pos=edit.pos();
            if(!level.hasChunkAt(pos))throw new IllegalArgumentException("停车场区块未加载");
            checkSupport(level,pos,edit.before().block());
            for(int h=1;h<=3;h++){
                var above=pos.above(h);
                if(!level.isEmptyBlock(above) && !aboveEdits.contains(above))throw new IllegalArgumentException("停车场上方已变化："+pos.toShortString());
            }
            box=box==null?new AABB(pos):box.minmax(new AABB(pos));
        }
        clearance(level,box.expandTowards(0,3,0).deflate(1e-6));
        return label;
    }
    private ParkingArea(){}
}
