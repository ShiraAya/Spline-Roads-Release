package com.sora.splineroads.editor;

import com.sora.splineroads.editor.TerrainEdits.Delta;
import com.sora.splineroads.editor.TerrainEdits.State;
import java.io.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;

/** Large zone pages only. Keep the precise order for journal prefix recovery,
 * and bound the palette to one page even for worlds full of tile entities.
 * A state includes its complete block-entity image, not just the block ID.
 * Pre-existing road ledgers, legacy pages and MTR journals retain their codecs. */
final class ZoneArchive {
    private static final String KEY="SRZonePalette";
    private static final int VERSION=1;
    private static final int PAGE=8192;
    private static final int MIN=4096;
    private ZoneArchive(){}

    static boolean packed(ListTag rows){
        return !rows.isEmpty()&&rows.getCompound(0).contains(KEY);
    }
    private static int index(State s, Map<State,Integer> ids, ListTag palette){
        Integer id=ids.get(s);
        if(id!=null)return id;
        int next=palette.size();
        ids.put(s,next);palette.add(s.save());return next;
    }
    static ListTag encode(List<Delta> edits){
        if(edits.size()<MIN)return TerrainEdits.encode(edits);
        var rows=new ListTag();
        for(int start=0;start<edits.size();){
            int count=Math.min(edits.size()-start,PAGE);
            var page=new CompoundTag();
            var palette=new ListTag();
            var ids=new HashMap<State,Integer>();
            long[] positions=new long[count];
            int[] pair=new int[count];
            for(int i=0;i<count;i++){
                var d=edits.get(start+i);
                positions[i]=d.pos().asLong();
                pair[i]=(index(d.before(),ids,palette)<<16)|index(d.after(),ids,palette);
            }
            page.putInt(KEY,VERSION);
            page.put("States",palette);
            page.putLongArray("Positions",positions);
            page.putIntArray("Pairs",pair);
            rows.add(page);
            start+=count;
        }
        return rows;
    }
    static List<Delta> decode(ListTag rows){
        var changes=new ArrayList<Delta>();
        for(Tag t:rows){
            var page=(CompoundTag)t;
            var palette=page.getList("States",Tag.TAG_COMPOUND);
            var pos=page.getLongArray("Positions");
            var pairs=page.getIntArray("Pairs");
            if(page.getInt(KEY)!=VERSION||pos.length==0||pos.length>PAGE||pos.length!=pairs.length
                    ||palette.isEmpty()||palette.size()>2*pos.length)
                throw new IllegalStateException("地块挖填记录格式不完整");
            var states=new State[palette.size()];
            for(int i=0;i<states.length;i++){
                CompoundTag saved=palette.getCompound(i);
                var state=State.read(saved);
                if(!saved.equals(state.save()))throw new IllegalStateException("挖填记录中有无法还原的方块");
                states[i]=state;
            }
            for(int i=0;i<pairs.length;i++){
                int old=pairs[i]>>>16,next=pairs[i]&0xffff;
                if(old>=states.length||next>=states.length)
                    throw new IllegalStateException("地块挖填记录索引无效");
                changes.add(new Delta(BlockPos.of(pos[i]),states[old],states[next]));
            }
        }
        return List.copyOf(changes);
    }
    static TerrainJournal.Prepared prepare(List<Delta> changes)throws IOException{
        if(changes.size()<MIN)return TerrainJournal.prepare(changes,true);
        UUID id=UUID.randomUUID();
        var tag=new CompoundTag();
        tag.putUUID("Id",id);tag.put("Changes",encode(changes));tag.putBoolean("Zone",true);
        var data=new ByteArrayOutputStream();
        NbtIo.writeCompressed(tag,data);
        return new TerrainJournal.Prepared(id,data.toByteArray());
    }
}
