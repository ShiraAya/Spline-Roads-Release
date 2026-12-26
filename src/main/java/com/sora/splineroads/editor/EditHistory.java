package com.sora.splineroads.editor;

import com.sora.splineroads.graph.ForceBuild;
import com.sora.splineroads.graph.RoadGraph;
import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.core.BlockPos;

/** Each history step retains authored values only; cached meshes and live world objects stay out of NBT. */
final class EditHistory {
    record Change(UUID id,List<RoadGraph.Segment> before,List<RoadGraph.Segment> after,TerrainEdits.Ownership previous,TerrainEdits.Ownership next,TerrainEdits.Ownership shared,Set<BlockPos> retained,SurfaceDecorations.Edit decoration,boolean forced){
        Change(UUID id,List<RoadGraph.Segment> before,List<RoadGraph.Segment> after,TerrainEdits.Ownership previous,TerrainEdits.Ownership next,TerrainEdits.Ownership shared,Set<BlockPos> retained,SurfaceDecorations.Edit decoration){
            this(id,before,after,previous,next,shared,retained,decoration,ForceBuild.enabled());
        }
        Change(UUID id,List<RoadGraph.Segment> before,List<RoadGraph.Segment> after,TerrainEdits.Ownership previous,TerrainEdits.Ownership next,TerrainEdits.Ownership shared,Set<BlockPos> retained){
            this(id,before,after,previous,next,shared,retained,null);
        }
        Change(UUID id,List<RoadGraph.Segment> before,List<RoadGraph.Segment> after,TerrainEdits.Ownership previous,TerrainEdits.Ownership next,TerrainEdits.Ownership shared){
            this(id,before,after,previous,next,shared,Set.of());
        }
        Change(UUID id,List<RoadGraph.Segment> before,List<RoadGraph.Segment> after){
            this(id,before,after,TerrainEdits.Ownership.EMPTY,TerrainEdits.Ownership.EMPTY,TerrainEdits.Ownership.EMPTY);
        }
        List<TerrainEdits.Delta> deltas(){
            var edits=TerrainEdits.difference(previous.with(shared),next.with(shared));
            return retained.isEmpty()?edits:edits.stream().filter(d->!retained.contains(d.pos())).toList();
        }
        Change {before=List.copyOf(before);after=List.copyOf(after);retained=Set.copyOf(retained);
            if(!retained.isEmpty()&&(!after.isEmpty()||!next.entries().isEmpty()))throw new IllegalArgumentException("保留外部方块仅适用于撤销新增道路");
        }
        Change reverse(){return new Change(id,after,before,next,previous,shared,Set.of(),decoration==null?null:decoration.reverse(),forced);}
    }
    private static final class Book{
        final Deque<Change> undo=new ArrayDeque<>(),redo=new ArrayDeque<>();
    }
    private final Map<UUID,Book> players=new HashMap<>();
    private final Map<UUID,Long> touched=new HashMap<>();
    private final Map<UUID,Long> authored=new HashMap<>();
    boolean retentionChanged;
    void parkingIndex(ParkingJobs index){
        for(var book:players.values()){
            for(var change:book.undo)index.legacy(change,true);
            for(var change:book.redo)index.legacy(change,false);
        }
    }
    // Only still-applied block edits are authored planting. The native
    // median meshes do not create log or leaf blocks in the world.
    Set<BlockPos> plantedStems(){
        var result=new HashSet<BlockPos>();
        for(var book:players.values())for(var c:book.undo)if(AreaPlanting.isBlockEdit(c))
            for(var d:c.next().entries().getOrDefault(c.id(),List.of()))
                if(ZoneVegetation.log(d.after().block()))result.add(d.pos());
        return result;
    }
    UUID ownerOf(UUID id){
        for(var e:players.entrySet()){
            for(var c:e.getValue().undo)if(c.id().equals(id))return e.getKey();
            for(var c:e.getValue().redo)if(c.id().equals(id))return e.getKey();
        }
        return null;
    }
    boolean contains(UUID id){return touched.containsKey(id);}
    void collect(Map<UUID,Long> all) { touched.forEach((id,time)->all.merge(id,time,Math::max)); }
    boolean retain(Set<UUID> ids) {
        if(!touched.keySet().retainAll(ids))return false;
        authored.keySet().retainAll(ids);
        for(var book:players.values()){
            book.undo.removeIf(c->!ids.contains(c.id()));book.redo.removeIf(c->!ids.contains(c.id()));
        }
        players.values().removeIf(book->book.undo.isEmpty()&&book.redo.isEmpty());
        return true;
    }
    private void touch(UUID id){
        touched.put(id,HistoryRetention.nextTime());
        retentionChanged=true;
    }
    void record(UUID player,Change change){
        record(player,change,HistoryRetention.nextTime());
    }
    /** Queued jobs keep the order of the user's build actions, even if distant chunks finish later. */
    void record(UUID player,Change change,long order){
        var book=players.computeIfAbsent(player,k->new Book());
        book.redo.forEach(c->{touched.remove(c.id());authored.remove(c.id());});book.redo.clear();
        authored.put(change.id(),order);HistoryRetention.observe(order);
        var changes=new ArrayList<>(book.undo);changes.add(change);
        changes.sort(Comparator.comparingLong(c->authored.get(c.id())));
        book.undo.clear();book.undo.addAll(changes);touch(change.id());
    }
    void forget(UUID player,UUID id){
        var book=players.get(player);if(book==null)return;
        touched.remove(id);authored.remove(id);book.undo.removeIf(c->c.id().equals(id));book.redo.removeIf(c->c.id().equals(id));
    }
    Change pending(UUID player,boolean undo){
        var book=players.get(player);
        var change=book==null?null:(undo?book.undo:book.redo).peekLast();
        if(change==null)throw new IllegalArgumentException("没有对应的历史记录");
        return undo?change.reverse():change;
    }
    long latestUndoOrder(UUID player){
        var book=players.get(player);var change=book==null?null:book.undo.peekLast();
        return change==null?Long.MIN_VALUE:authored.get(change.id());
    }
    void applied(UUID player,boolean undo){
        var book=players.get(player);
        var source=undo?book.undo:book.redo;var target=undo?book.redo:book.undo;
        var change=source.removeLast();target.addLast(change);touch(change.id());
    }

    /** Reverse an in-progress job by its own record, never consume a newer unrelated action. */
    boolean move(UUID player,UUID id,boolean undo){
        var book=players.get(player);if(book==null)return false;
        var source=undo?book.undo:book.redo;var target=undo?book.redo:book.undo;
        var found=source.stream().filter(c->c.id().equals(id)).findFirst().orElse(null);
        if(found==null)return target.stream().anyMatch(c->c.id().equals(id));
        source.remove(found);target.addLast(found);
        if(!undo){var ordered=new ArrayList<>(target);ordered.sort(Comparator.comparingLong(c->authored.get(c.id())));target.clear();target.addAll(ordered);}
        touch(id);return true;
    }

    ListTag save(){
        var playersTag=new ListTag();
        players.forEach((id,book)->{
            var entry=new CompoundTag();entry.putUUID("Owner",id);
            entry.put("Undo",saveBook(book.undo));entry.put("Redo",saveBook(book.redo));playersTag.add(entry);
        });return playersTag;
    }
    private ListTag saveBook(Collection<Change> changes){
        var list=saveSteps(changes);
        for(var value:list){var step=(CompoundTag)value;step.putLong("Touched",touched.get(step.getUUID("Id")));step.putLong("Authored",authored.get(step.getUUID("Id")));}
        return list;
    }
    private void readBook(ListTag list, Collection<Change> changes){
        readSteps(list,changes);
        for(int i=0;i<list.size();i++){
            var step=list.getCompound(i);
            long time=step.contains("Touched")?step.getLong("Touched"):i-list.size();
            touched.put(step.getUUID("Id"),time);HistoryRetention.observe(time);
            long order=step.contains("Authored")?step.getLong("Authored"):time;
            authored.put(step.getUUID("Id"),order);HistoryRetention.observe(order);
        }
    }
    void read(ListTag list){
        for(var entry:list){
            var tag=(CompoundTag)entry;var book=new Book();
            readBook(tag.getList("Undo",Tag.TAG_COMPOUND),book.undo);readBook(tag.getList("Redo",Tag.TAG_COMPOUND),book.redo);
            players.put(tag.getUUID("Owner"),book);
        }
    }
    static ListTag saveSteps(Collection<Change> list){
        var out=new ListTag();for(var c:list){
            var t=new CompoundTag();t.putUUID("Id",c.id);t.put("Before",writeSegments(c.before));t.put("After",writeSegments(c.after));
            t.put("PreviousTerrain",c.previous.save());t.put("NextTerrain",c.next.save());t.put("SharedTerrain",c.shared.save());
            if(c.forced)t.putBoolean("Forced",true);
            if(c.decoration!=null)t.put("Decoration",c.decoration.save());
            if(!c.retained.isEmpty())t.putLongArray("RetainedBlocks",c.retained.stream().mapToLong(BlockPos::asLong).toArray());out.add(t);
        }return out;
    }
    private static ListTag writeSegments(List<RoadGraph.Segment> input){
        var out=new ListTag();for(var s:input)out.add(GraphStorage.writeSegment(s));return out;
    }
    private static List<RoadGraph.Segment> segments(CompoundTag t,String key){
        return t.getList(key,Tag.TAG_COMPOUND).stream().map(tag->GraphStorage.readSegment((CompoundTag)tag)).toList();
    }
    static void readSteps(ListTag list,Collection<Change> out){
        for(var entry:list){var t=(CompoundTag)entry;out.add(new Change(t.getUUID("Id"),segments(t,"Before"),segments(t,"After"),
            TerrainEdits.Ownership.read(t.getList("PreviousTerrain",Tag.TAG_COMPOUND)),TerrainEdits.Ownership.read(t.getList("NextTerrain",Tag.TAG_COMPOUND)),TerrainEdits.Ownership.read(t.getList("SharedTerrain",Tag.TAG_COMPOUND)),
            Arrays.stream(t.getLongArray("RetainedBlocks")).mapToObj(BlockPos::of).collect(java.util.stream.Collectors.toSet()),t.contains("Decoration")?SurfaceDecorations.Edit.read(t.getCompound("Decoration")):null,t.getBoolean("Forced")));}
    }
}
