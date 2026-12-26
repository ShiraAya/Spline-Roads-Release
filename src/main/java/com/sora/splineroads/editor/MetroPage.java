package com.sora.splineroads.editor;

import com.sora.splineroads.editor.TerrainEdits.Delta;
import com.sora.splineroads.graph.RoadGraph;
import com.sora.splineroads.editor.TerrainEdits.State;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;

/** One stable project identity, one history receipt. Palette compression keeps
 * the entire surveyed volume (including necessary air) cheap to verify. */
record MetroPage(UUID id,MetroPlan plan,List<Delta> volume,Set<BlockPos> footprint,List<RoadGraph.Segment> beds) {
    static Path path(Path data,UUID id){return data.resolve("splineroads_metro").resolve(id+".nbt");}
    static Path path(ServerLevel level,UUID id){return path(TerrainJournal.file(level).getParent(),id);}
    record Ready(MetroPage page,TerrainJournal.Prepared journal,List<Delta> changes){}
    static MetroPage create(UUID id,MetroPlan plan,List<Delta> volume){
        return create(id,plan,volume,List.of());
    }
    static MetroPage create(UUID id,MetroPlan plan,List<Delta> volume,List<RoadGraph.Segment> beds){
        var footprint=new HashSet<BlockPos>();
        for(var d:volume)footprint.add(d.pos());
        return new MetroPage(id,plan,List.copyOf(volume),Collections.unmodifiableSet(footprint),List.copyOf(beds));
    }
    static Ready read(Path file,boolean undo){return read(file,undo,false);}
    static Ready read(Path file,boolean undo,boolean forced){
        try{return decode(NbtIo.readCompressed(file,net.minecraft.nbt.NbtAccounter.unlimitedHeap())).prepare(null,undo,forced);}
        catch(IOException ex){throw new UncheckedIOException("无法读取地铁历史",ex);}
    }
    // Only for a new, still unpublished project. Persist the actual block
    // entity tags on its generated plates so a future undo can stay strict
    // and redo replays the same data, even after the server has restarted.
    Ready recordPlates(Path path,Map<BlockPos,State> installed){return recordPlates(path,installed,false);}
    Ready recordPlates(Path path,Map<BlockPos,State> installed,boolean forced){
        var entries=new ArrayList<Delta>(volume.size());
        for(var d:volume){
            State state=installed.get(d.pos());
            entries.add(state==null?d:new Delta(d.pos(),d.before(),state));
        }
        var revised=new MetroPage(id,plan,List.copyOf(entries),footprint,beds);
        var temp=path.resolveSibling(id+".plates.tmp");
        try{
            var result=revised.prepare(temp,false,forced);
            Files.move(temp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            return result;
        }catch(IOException ex){throw new UncheckedIOException("无法记录地铁碰撞板状态",ex);}
        finally{try{Files.deleteIfExists(temp);}catch(IOException ignored){}}
    }
    Ready prepare(Path first,boolean undo){return prepare(first,undo,false);}
    Ready prepare(Path first,boolean undo,boolean forced){
        try{
            var ticket=UUID.randomUUID();
            var t=new CompoundTag();t.putUUID("Id",ticket);t.putUUID("MetroId",id);
            t.put("Metro",plan.save());t.putBoolean("Undo",undo);t.putBoolean("Zone",true);
            // Only a native transaction may restore its already approved placement policy.
            if(forced&&!plan.markers())t.putBoolean("MetroForced",true);
            if(!beds.isEmpty()){
                var rows=new ListTag();
                for(var road:beds)rows.add(GraphStorage.writeSegment(road));
                t.put("MetroBeds",rows);
            }
            var palette=new LinkedHashMap<State,Integer>();
            long[] positions=new long[volume.size()];int[] values=new int[2*volume.size()];
            int i=0;
            for(var d:volume){
                positions[i]=d.pos().asLong();
                values[2*i]=palette.computeIfAbsent(d.before(),s->palette.size());
                values[2*i+1]=palette.computeIfAbsent(d.after(),s->palette.size());
                i++;
            }
            var states=new ListTag();
            for(var s:palette.keySet())states.add(s.save());
            t.putLongArray("Cells",positions);t.putIntArray("Pairs",values);t.put("Palette",states);
            var stream=new ByteArrayOutputStream();NbtIo.writeCompressed(t,stream);
            var bytes=stream.toByteArray();
            if(first!=null){
                Files.createDirectories(first.getParent());
                Files.write(first,bytes,StandardOpenOption.CREATE_NEW);
                try(var channel=FileChannel.open(first,StandardOpenOption.WRITE)){channel.force(true);}
            }
            return new Ready(this,new TerrainJournal.Prepared(ticket,bytes),changes(undo));
        }catch(IOException ex){throw new UncheckedIOException("无法持久保存地铁历史",ex);}
    }
    List<Delta> changes(boolean undo){
        var changes=new ArrayList<Delta>();
        for(var d:volume)if(!d.after().equals(d.before()))changes.add(undo?d.reversed():d);
        if(undo)Collections.reverse(changes);
        if(changes.isEmpty())throw new IllegalArgumentException("地铁方案没有方块变更");
        return List.copyOf(changes);
    }
    static MetroPage decode(CompoundTag t){
        var states=new ArrayList<State>();
        for(var s:t.getList("Palette",Tag.TAG_COMPOUND))states.add(State.read((CompoundTag)s));
        var cells=t.getLongArray("Cells");var values=t.getIntArray("Pairs");
        if(cells.length==0||values.length!=cells.length*2)throw new IllegalStateException("无效的地铁历史");
        var volume=new ArrayList<Delta>(cells.length);
        for(int i=0;i<cells.length;i++)volume.add(new Delta(BlockPos.of(cells[i]),states.get(values[2*i]),states.get(values[2*i+1])));
        var beds=new ArrayList<RoadGraph.Segment>();
        for(var row:t.getList("MetroBeds",Tag.TAG_COMPOUND))beds.add(GraphStorage.readSegment((CompoundTag)row));
        return create(t.getUUID("MetroId"),MetroPlan.read(t.getCompound("Metro")),volume,beds);
    }
}
