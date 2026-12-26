package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Bounds new soil fill by every final pavement sharing the work column. */
final class GroundFillSupport {
    static final GroundFillSupport EMPTY=new GroundFillSupport(List.of());
    private final List<CollisionFaceIndex> pavement;
    private final Map<Footprint.Cell,Double> columns=new HashMap<>();

    GroundFillSupport(List<RoadEnvelope.Deck> faces){
        // A whole interchange can exceed the single-index budget. Keep each
        // block below it, reserving room for faces which cross chunk borders.
        // Preserve every face and its order, including broad-face fallbacks.
        int size=DeckColumnIndex.MAX_REFERENCES/2;
        var blocks=new ArrayList<CollisionFaceIndex>();
        for(int i=0;i<faces.size();i+=size)
            blocks.add(new CollisionFaceIndex(faces.subList(i,Math.min(i+size,faces.size()))));
        pavement=List.copyOf(blocks);
    }

    double limit(Footprint.Cell cell,double original){
        if(this==EMPTY)return original;
        double floor=columns.computeIfAbsent(cell,key->{
            double low=Double.POSITIVE_INFINITY;
            for(var block:pavement)for(var face:block.at(key)){
                var h=face.heights(key.x(),key.z(),key.x()+1,key.z()+1);
                if(h!=null)low=Math.min(low,h[0]);
            }
            return low;
        });
        return Math.min(original,floor);
    }

    private static boolean near(RoadGraph.Segment road,double x0,double z0,double x1,double z1,double width){
        var path=road.ribbon();double half=road.edge().profile().width()/2;
        double lowX=Double.POSITIVE_INFINITY,lowZ=lowX,highX=Double.NEGATIVE_INFINITY,highZ=highX;
        for(var row:path.stations())for(double side:new double[]{-half,half}){
            var p=row.at(side);lowX=Math.min(lowX,p.x());lowZ=Math.min(lowZ,p.z());highX=Math.max(highX,p.x());highZ=Math.max(highZ,p.z());
        }
        if(road.edge().surfaceForm()!=null)for(var face:road.edge().surfaceForm().faces())for(var local:List.of(face.a(),face.b(),face.c())){
            var p=road.start().position().add(local);lowX=Math.min(lowX,p.x());lowZ=Math.min(lowZ,p.z());highX=Math.max(highX,p.x());highZ=Math.max(highZ,p.z());
        }
        double reach=path.length()+width;
        return lowX-reach<x1&&highX+reach>x0&&lowZ-reach<z1&&highZ+reach>z0;
    }

    static GroundFillSupport finished(GraphStorage store,EditHistory.Change change,
                                      List<SpatialRoads.Geometry> geometry,List<RoadGraph.Segment> context){
        if(geometry.stream().noneMatch(g->g.segment().edge().structure()==RoadGraph.Structure.GROUND))return EMPTY;
        var after=new LinkedHashMap<UUID,SpatialRoads.Geometry>();
        var replaced=new HashSet<UUID>();for(var road:change.before())replaced.add(road.edge().id());
        var current=new HashSet<UUID>();for(var g:geometry)current.add(g.segment().edge().id());
        var routes=new LinkedHashMap<UUID,RoadGraph.Segment>();
        for(var road:context){
            var id=road.edge().id();if(replaced.contains(id)&&!current.contains(id))continue;
            var installed=store.spatial.get(id);routes.put(id,installed==null?road:installed.segment());
        }
        for(var g:geometry)routes.put(g.segment().edge().id(),g.segment());
        var at=new HashMap<UUID,List<RoadGraph.Segment>>();
        for(var road:routes.values())for(var node:List.of(road.start(),road.end()))
            at.computeIfAbsent(node.id(),key->new ArrayList<>()).add(road);
        java.util.function.Function<UUID,List<RoadGraph.Segment>> incident=node->{
            var peers=new LinkedHashMap<UUID,RoadGraph.Segment>();
            for(var id:store.spatial.incident(node))if(!replaced.contains(id)&&!routes.containsKey(id))peers.put(id,store.spatial.get(id).segment());
            for(var road:at.getOrDefault(node,List.of()))peers.put(road.edge().id(),road);
            return List.copyOf(peers.values());
        };
        double x0=Double.POSITIVE_INFINITY,z0=x0,x1=Double.NEGATIVE_INFINITY,z1=x1,width=0;
        for(var g:geometry)for(var cell:g.cells()){
            x0=Math.min(x0,cell.x());z0=Math.min(z0,cell.z());x1=Math.max(x1,cell.x()+1);z1=Math.max(z1,cell.z()+1);
        }
        for(var road:routes.values())width=Math.max(width,road.edge().profile().width());
        var selected=new LinkedHashSet<UUID>(current);
        // Filter the complete route before constructing heavy fixture geometry or
        // a planning index. A miter cannot extend by its whole section length;
        // the extra reach below conservatively retains such joined end frames.
        for(var road:routes.values())if(near(road,x0,z0,x1,z1,width))selected.add(road.edge().id());
        var seeds=List.copyOf(selected);
        for(var id:seeds){var road=routes.get(id);if(road==null)continue;
            selected.addAll(SectionTransitions.dependents(road,incident));
            for(var node:List.of(road.start(),road.end()))for(var peer:incident.apply(node.id()))selected.add(peer.edge().id());
        }
        // The complete queued route supplies not-yet-built neighbouring sections,
        // independent of whether construction starts at either end.
        for(var id:selected){
            if(current.contains(id))continue;var road=routes.get(id);if(road==null)continue;
            var installed=store.spatial.get(id);
            after.put(id,installed==null?SpatialRoads.Geometry.of(road):installed);
        }
        // Validated current geometry already contains socket surface conformation.
        // Always prefer it to the corresponding saved route's raw ribbon.
        for(var g:geometry)after.put(g.segment().edge().id(),g);
        var removed=change.before().stream().map(s->store.spatial.get(s.edge().id())).filter(Objects::nonNull).toList();
        var faces=new ArrayList<RoadEnvelope.Deck>();
        try(var next=BakedRoadDecks.finalSurfaces(store,removed,List.copyOf(after.values()))){
            var hubs=new HashSet<RoadJunctions.Hub>();
            var chunks=new HashSet<Long>();for(var g:geometry)chunks.addAll(g.chunks());
            // A forced crossing need not share a node with the existing lower
            // pavement. Limit the new fill against that pavement as well.
            Set<UUID> included=after.keySet();
            if(ForceBuild.enabled()){
                included=new LinkedHashSet<>(included);
                for(long chunk:chunks)included.addAll(next.in(chunk));
            }
            for(var id:included){
                var g=next.get(id);if(g==null||Collections.disjoint(g.chunks(),chunks))continue;
                faces.addAll(next.solid(id));next.gatherHubs(g,hubs);
            }
            for(var hub:hubs)faces.addAll(hub.deck());
        }
        // This object only limits newly generated fill. Obstruction checks,
        // external blocks, cut permissions and the reversible ledger stay unchanged.
        return new GroundFillSupport(faces);
    }
}
