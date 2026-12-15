package com.sora.splineroads.editor;

import java.util.*;
import net.minecraft.nbt.*;

/** Metadata upgrade over a complete saved world, never an individual streamed chunk. */
final class InterchangeTerminalMigration {
    private record Route(UUID group,UUID alignment){}
    private record Entry(CompoundTag piece,Route route,UUID start,UUID end){}
    private static final class Nodes {
        final Set<UUID> incoming=new HashSet<>(),outgoing=new HashSet<>();
        final Set<UUID> starts=new HashSet<>(),ends=new HashSet<>(),internalStarts=new HashSet<>(),internalEnds=new HashSet<>();
    }
    static boolean upgrade(CompoundTag world){
        var entries=new ArrayList<Entry>();var routes=new HashMap<Route,Nodes>();
        collect(world.getList("Edges",Tag.TAG_COMPOUND),entries,routes);
        for(var value:world.getList("Jobs",Tag.TAG_COMPOUND)){
            var job=(CompoundTag)value;
            // Include planned but unapplied sections, including paused builds and rollback.
            // Their current 80 m frontier is not the end of the authored alignment.
            collect(job.getList("Sections",Tag.TAG_COMPOUND),entries,routes);
            steps(job.getList("Steps",Tag.TAG_COMPOUND),entries,routes);
        }
        for(var value:world.getList("History",Tag.TAG_COMPOUND)){
            var book=(CompoundTag)value;
            steps(book.getList("Undo",Tag.TAG_COMPOUND),entries,routes);
            steps(book.getList("Redo",Tag.TAG_COMPOUND),entries,routes);
        }
        boolean changed=false;
        for(var entry:entries){
            if(GraphStorage.terminalFlags(entry.piece())!=-1)continue;
            var nodes=routes.get(entry.route());
            boolean start=nodes.starts.contains(entry.start())
                    ||!nodes.incoming.contains(entry.start())&&!nodes.internalStarts.contains(entry.start());
            boolean end=nodes.ends.contains(entry.end())
                    ||!nodes.outgoing.contains(entry.end())&&!nodes.internalEnds.contains(entry.end());
            entry.piece().putInt("TerminalFlags",(start?1:0)|(end?2:0));changed=true;
        }
        return changed;
    }
    private static void steps(ListTag steps,List<Entry> entries,Map<Route,Nodes> routes){
        for(var value:steps){
            var change=(CompoundTag)value;
            collect(change.getList("Before",Tag.TAG_COMPOUND),entries,routes);
            collect(change.getList("After",Tag.TAG_COMPOUND),entries,routes);
        }
    }
    private static void collect(ListTag rows,List<Entry> entries,Map<Route,Nodes> routes){
        for(var value:rows){
            var road=(CompoundTag)value;if(!road.contains("InterchangePiece",Tag.TAG_COMPOUND))continue;
            var piece=road.getCompound("InterchangePiece");int flags=GraphStorage.terminalFlags(piece);
            var route=new Route(piece.getUUID("Group"),road.hasUUID("Alignment")?road.getUUID("Alignment"):road.getUUID("Id"));
            var start=road.getUUID("From");var end=road.getUUID("To");var nodes=routes.computeIfAbsent(route,k->new Nodes());
            nodes.outgoing.add(start);nodes.incoming.add(end);
            if(flags>=0){
                ((flags&1)!=0?nodes.starts:nodes.internalStarts).add(start);
                ((flags&2)!=0?nodes.ends:nodes.internalEnds).add(end);
            }
            entries.add(new Entry(piece,route,start,end));
        }
    }
    private InterchangeTerminalMigration(){}
}
