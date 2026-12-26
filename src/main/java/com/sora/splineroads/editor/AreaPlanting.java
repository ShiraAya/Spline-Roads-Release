package com.sora.splineroads.editor;

import com.sora.splineroads.graph.ForceBuild;
import com.sora.splineroads.graph.Point3;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.features.TreeFeatures;
import net.minecraft.nbt.*;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.feature.configurations.TreeConfiguration;
import net.minecraft.world.level.levelgen.feature.foliageplacers.FoliagePlacer;

/** Plans mature trees in memory; the world and the undo stack receive one transaction per polygon. */
public final class AreaPlanting {
    public static final int MAX_VERTICES=32;
    public enum Species {
        OAK("橡树",Blocks.OAK_SAPLING,TreeFeatures.OAK),
        BIRCH("白桦",Blocks.BIRCH_SAPLING,TreeFeatures.BIRCH),
        SPRUCE("云杉",Blocks.SPRUCE_SAPLING,TreeFeatures.SPRUCE),
        CHERRY("樱花",Blocks.CHERRY_SAPLING,TreeFeatures.CHERRY),
        ACACIA("金合欢",Blocks.ACACIA_SAPLING,TreeFeatures.ACACIA),
        JUNGLE("丛林木",Blocks.JUNGLE_SAPLING,TreeFeatures.JUNGLE_TREE_NO_VINE);
        public final String label;
        final Block sapling;
        final ResourceKey<ConfiguredFeature<?,?>> feature;
        Species(String label,Block sapling,ResourceKey<ConfiguredFeature<?,?>> feature){
            this.label=label;this.sapling=sapling;this.feature=feature;
        }
    }
    public static final double MIN_DENSITY=.01, MAX_DENSITY=100;
    public static boolean validDensity(double density){
        return Double.isFinite(density)&&density>=MIN_DENSITY&&density<=MAX_DENSITY;
    }

    static Path2D boundary(List<Point3> points){
        if(points.size()<3||points.size()>MAX_VERTICES)throw new IllegalArgumentException("区域需要 3 至 "+MAX_VERTICES+" 个顶点");
        var path=new Path2D.Double();int n=points.size();
        for(int i=0;i<n;i++){
            var a=points.get(i);var b=points.get((i+1)%n);
            if(!Double.isFinite(a.x())||!Double.isFinite(a.z())||Math.abs(a.x())>30_000_000||Math.abs(a.z())>30_000_000)
                throw new IllegalArgumentException("植树坐标超出范围");
            if(Math.hypot(b.x()-a.x(),b.z()-a.z())<0.1)throw new IllegalArgumentException("请移除重叠顶点");
            for(int j=i+2;j<n;j++){
                if(i==0&&j==n-1)continue;
                var c=points.get(j);var d=points.get((j+1)%n);
                if(Line2D.linesIntersect(a.x(),a.z(),b.x(),b.z(),c.x(),c.z(),d.x(),d.z()))
                    throw new IllegalArgumentException("区域边线相交，请右键撤回顶点");
            }
            if(i==0)path.moveTo(a.x(),a.z());else path.lineTo(a.x(),a.z());
        }
        path.closePath();var box=path.getBounds();
        if(box.width>256||box.height>256||(long)box.width*box.height>16384)
            throw new IllegalArgumentException("区域过大，请分区植树（外框最多 16384 格，单边最多 256 格）");
        return path;
    }

    static int plant(ServerPlayer player,GraphStorage store,CompoundTag msg){
        var vertices=msg.getList("Vertices",Tag.TAG_COMPOUND);
        if(vertices.size()>MAX_VERTICES)throw new IllegalArgumentException("区域顶点过多");
        var path=boundary(vertices.stream().map(t->GraphStorage.point((CompoundTag)t)).toList());
        Species species;
        try{species=Species.valueOf(msg.getString("Species"));}
        catch(IllegalArgumentException ex){throw new IllegalArgumentException("树种无效");}
        double density=msg.getDouble("TreesPer100");
        if(!msg.contains("TreesPer100",Tag.TAG_ANY_NUMERIC)||!validDensity(density))
            throw new IllegalArgumentException("密度须为每 100 平方米 0.01 至 100 株");

        var level=player.serverLevel();var random=level.getRandom();
        var feature=level.registryAccess().registryOrThrow(Registries.CONFIGURED_FEATURE).get(species.feature);
        if(feature==null||!(feature.config() instanceof TreeConfiguration config))throw new IllegalArgumentException("此存档缺少所选树种的生成配置");
        var candidates=new ArrayList<BlockPos>();var bounds=path.getBounds();
        for(int x=bounds.x;x<bounds.x+bounds.width;x++)for(int z=bounds.y;z<bounds.y+bounds.height;z++){
            if(!path.contains(x+.5,z+.5))continue;
            var col=new BlockPos(x,0,z);
            if(!level.getWorldBorder().isWithinBounds(col)||!level.hasChunkAt(col))throw new IllegalArgumentException("请确保整个区域都在世界边界和已加载区块内");
            var root=level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,col);
            if(ForceBuild.enabled() || species.sapling.defaultBlockState().canSurvive(level,root)&&replaceable(level.getBlockState(root)))
                candidates.add(root);
        }
        Collections.shuffle(candidates,new Random(random.nextLong()));
        if(candidates.isEmpty())throw new IllegalArgumentException("范围内没有适合所选树种的地面");
        int target=(int)Math.round(candidates.size()*density/100.0);
        if(target==0)throw new IllegalArgumentException("可种植地面 "+candidates.size()+" 平方米，按此密度取整为 0 株，请提高密度或扩大区域");
        double minimumDistanceSquared=.55*100.0/density;
        var roots=new ArrayList<BlockPos>();var edits=new LinkedHashMap<BlockPos,TerrainEdits.Delta>();
        // A narrow or obstructed polygon may have many suitable soil cells but no room for a crown.
        int remainingPlans=Math.min(2048,32+target*5);
        for(var root:candidates){
            if(roots.size()>=target||remainingPlans==0)break;
            if(roots.stream().anyMatch(r->r.distToLowCornerSqr(root.getX(),r.getY(),root.getZ())<minimumDistanceSquared))continue;
            remainingPlans--;
            var tree=planTree(player,root,config,random,path,edits.keySet());
            if(tree.isEmpty())continue;
            if(edits.size()+tree.size()>16384)throw new IllegalArgumentException("树木方块过多，请缩小区域或降低密度");
            roots.add(root);edits.putAll(tree);
        }
        if(edits.isEmpty())throw new IllegalArgumentException("范围内没有能容纳所选树种的空地，请扩大区域或选择泥土、草方块地面");
        var id=UUID.randomUUID();
        var change=new EditHistory.Change(id,List.of(),List.of(),TerrainEdits.Ownership.EMPTY,
                new TerrainEdits.Ownership(Map.of(id,List.copyOf(edits.values()))),TerrainEdits.Ownership.EMPTY);
        apply(player,store,change);
        store.history.record(player.getUUID(),change);
        EditorServer.checkpoint(player,change);
        return roots.size();
    }

    private static boolean replaceable(BlockState state){return state.isAir()||state.is(Blocks.SHORT_GRASS)||state.is(Blocks.FERN);}

    private static Map<BlockPos,TerrainEdits.Delta> planTree(ServerPlayer player,BlockPos root,TreeConfiguration config,
            RandomSource random,Path2D area,Set<BlockPos> occupied){
        var level=player.serverLevel();int height=config.trunkPlacer.getTreeHeight(random);
        if(root.getY()+height+2>=level.getMaxBuildHeight()||!level.hasChunksAt(root.offset(-12,0,-12),root.offset(12,0,12)))return Map.of();
        for(int y=0;y<=height+1;y++){
            int r=config.minimumSize.getSizeAtHeight(height,y);
            for(int x=-r;x<=r;x++)for(int z=-r;z<=r;z++){
                var pos=root.offset(x,y,z);
                if(occupied.contains(pos)||!ForceBuild.enabled()&&!replaceable(level.getBlockState(pos)))return Map.of();
            }
        }
        var blocks=new LinkedHashMap<BlockPos,BlockState>();var leaves=new HashMap<BlockPos,BlockState>();
        int crown=config.foliagePlacer.foliageHeight(random,height,config),radius=config.foliagePlacer.foliageRadius(random,height-crown);
        var attachments=config.trunkPlacer.placeTrunk(level,(p,state)->blocks.put(p.immutable(),state),random,height,root,config);
        var setter=new FoliagePlacer.FoliageSetter(){
            public void set(BlockPos p,BlockState state){if(!blocks.containsKey(p))leaves.put(p.immutable(),state);}
            public boolean isSet(BlockPos p){return leaves.containsKey(p);}
        };
        for(var at:attachments)config.foliagePlacer.createFoliage(level,setter,random,config,height,at,crown,radius);
        if(!blocks.containsKey(root)||leaves.isEmpty())return Map.of();
        // Calculate vanilla leaf distances before committing so the forest survives random ticks.
        var frontier=blocks.entrySet().stream().filter(e->e.getValue().is(BlockTags.LOGS)).map(Map.Entry::getKey).toList();
        for(int distance=1;distance<=6&&!frontier.isEmpty();distance++){
            var next=new ArrayList<BlockPos>();
            for(var log:frontier)for(var dir:Direction.values()){
                var pos=log.relative(dir);var state=leaves.remove(pos);
                if(state!=null){blocks.put(pos,state.hasProperty(LeavesBlock.DISTANCE)?state.setValue(LeavesBlock.DISTANCE,distance):state);next.add(pos);}
            }
            frontier=next;
        }
        var result=new LinkedHashMap<BlockPos,TerrainEdits.Delta>();
        for(var cell:blocks.entrySet()){
            var pos=cell.getKey();var before=level.getBlockState(pos);
            if(!area.contains(pos.getX()+.5,pos.getZ()+.5)||occupied.contains(pos)||level.isOutsideBuildHeight(pos)
                ||!level.mayInteract(player,pos))return Map.of();
            if(before.hasBlockEntity()){
                // A planter may straddle a chest. Never replace its inventory
                // with the tree generator's proposed dirt or foliage.
                if(ForceBuild.enabled())continue;
                return Map.of();
            }
            if(!pos.equals(root.below())&&!replaceable(before)&&!ForceBuild.enabled())return Map.of();
            if(ForceBuild.enabled()&&(before.is(net.minecraft.world.level.block.Blocks.BEDROCK)
                ||com.sora.splineroads.RoadCollisionBlocks.isDeck(before)))continue;
            if(before!=cell.getValue())result.put(pos,new TerrainEdits.Delta(pos,new TerrainEdits.State(before,null),new TerrainEdits.State(cell.getValue(),null)));
        }
        return result;
    }

    static boolean isBlockEdit(EditHistory.Change change){
        return change.before().isEmpty()&&change.after().isEmpty()&&
                (change.previous().entries().containsKey(change.id())||change.next().entries().containsKey(change.id()));
    }

    static void apply(ServerPlayer player,GraphStorage store,EditHistory.Change change){
        apply(player,store,change,"植树");
    }
    static void apply(ServerPlayer player,GraphStorage store,EditHistory.Change change,String label){
        var level=player.serverLevel();var edits=change.deltas();
        // Deck cells are transparent in road terrain planning. Here they must compare as actual blocks.
        for(var d:edits){
            var pos=d.pos();
            if(!level.hasChunkAt(pos)||!level.getWorldBorder().isWithinBounds(pos)||!level.mayInteract(player,pos))
                throw new IllegalStateException(label+"区块或建造权限已变化："+pos.toShortString());
            if(!TerrainEdits.State.raw(level,pos).equals(d.before()))throw new IllegalStateException(label+"区域的方块已改变："+pos.toShortString());
        }
        var transaction=TerrainJournal.begin(level,edits);
        try{TerrainEdits.write(level,edits);}
        catch(RuntimeException error){TerrainJournal.recover(level,store);throw error;}
        store.lastTerrainTransaction=transaction;store.setDirty();
    }
    private AreaPlanting(){}
}
