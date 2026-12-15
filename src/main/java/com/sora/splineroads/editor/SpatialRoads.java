package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.core.Direction.Axis;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Derived once from the authoritative segment. Shared by preview promotion and chunk sync. */
public final class SpatialRoads implements AutoCloseable {
    public SpatialRoads(){this(false);}
    public SpatialRoads(boolean clientAsync){derivation=clientAsync?new DerivationQueue():null;}
    SpatialRoads(java.util.concurrent.Executor executor){derivation=new DerivationQueue(executor);}

    private static <K,V> void copySets(Map<K,Set<V>> source, Map<K,Set<V>> destination){
        source.forEach((key,values)->destination.put(key,new HashSet<>(values)));
    }

    /** Fork the live topology for queued previews. Published geometry is immutable.
     * Mutable membership indexes belong to the fork so projected edits cannot affect the level. */
    SpatialRoads planningCopy(){
        var copy=new SpatialRoads();
        copy.byId.putAll(byId);
        copy.accessHostIds.addAll(accessHostIds);
        copy.sectionKinds.putAll(sectionKinds);
        copy.accessBaseCoverage.putAll(accessBaseCoverage);
        copySets(byChunk,copy.byChunk);
        copySets(incident,copy.incident);
        copySets(alignments,copy.alignments);
        copySets(interchangeRoads,copy.interchangeRoads);
        copySets(socketBranches,copy.socketBranches);
        copySets(taperRoads,copy.taperRoads);
        copySets(upstreamSigns,copy.upstreamSigns);
        copySets(signDependencies,copy.signDependencies);
        copy.signRoads.addAll(signRoads);
        copy.dirtySigns.addAll(dirtySigns);
        copySets(movedSignHubs,copy.movedSignHubs);
        copySets(movedSignChunks,copy.movedSignChunks);
        copySets(crossingSections,copy.crossingSections);
        passages.forEach((id,byNode)->copy.passages.put(id,new HashMap<>(byNode)));
        for(var group:classicSignGroups.values())
            for(var section:group.sections())copy.updateClassicSignGroup(section,true);
        copy.railApproaches.copyFrom(railApproaches);
        copy.hubs.putAll(hubs);
        copy.trimmed.putAll(trimmed);
        copy.trimmedDecks.putAll(trimmedDecks);
        // refreshLaneDeck constructs and replaces each mask as a whole.
        copy.laneMasks.putAll(laneMasks);
        copy.laneDecks.putAll(laneDecks);
        copy.transferMasks.putAll(transferMasks);
        copy.transferHostAlignments.addAll(transferHostAlignments);
        copy.transferBranchAlignments.addAll(transferBranchAlignments);
        copy.revisions.putAll(revisions);
        copy.actualBlockRevisions.putAll(actualBlockRevisions);
        copy.lightRevisions.putAll(lightRevisions);
        copy.chunkObservations.putAll(chunkObservations);
        copy.goreRevisions.putAll(goreRevisions);
        copy.serial.set(serial.get());
        return copy;
    }

    /** Immutable renderer inputs prepared by the client stream worker. No Level,
     * renderer, buffers or mutable live index is retained by these values. */
    public record ClientRoad(RoadGraph.Segment segment,RoadRibbon full,RoadRibbon path,
            List<RoadEnvelope.Deck> decks,Map<Integer,List<RoadEnvelope.Deck>> lanes,
            List<RoadEnvelope.Deck> opening,List<RoadEnvelope.Deck> gore,JunctionFaces surface,
            List<RoadFixtures.Part> fixtures,List<SlowCrossings.Mark> crossings,
            List<RoadPaint.Strip> paint,RailCrossings.Approaches approaches,List<PlantingPavement> paving,long revision){}
    private Map<UUID,ClientRoad> clientRoads;
    private Map<UUID,DerivedRoad> clientPrepared;
    private Map<UUID,ClientRoad> lastClientRoads=Map.of();
    private InterchangeReplay replay;
    /** Private to the ordered network worker. A road leaving view is still
     * removed from all topology, collision and rendering indexes. Retain only
     * bounded immutable inputs for another visit, never world observations,
     * neighbour subscriptions, live client revisions or GPU buffers. */
    private static final class InterchangeReplay {
        private record Saved(Geometry base,ClientRoad road,long weight){}
        private final LinkedHashMap<UUID,Saved> cache=new LinkedHashMap<>(128,.75f,true);
        private long weight;
        private void remember(Geometry base,ClientRoad road){
            long cost=base.cells().size()+base.decks().size()+base.fixtureCells().size()
                    +base.fittings().size()+base.fixtures().size()+base.ribbon().stations().size();
            if(road!=null){
                cost+=road.gore().size()+road.opening().size()+road.paint().size()+road.fixtures().size()+road.decks().size();
                for(var lane:road.lanes().values())cost+=lane.size();
                if(road.surface()!=null)cost+=road.surface().quads().size();
            }
            var old=cache.put(base.segment().edge().id(),new Saved(base,road,cost));
            weight+=cost-(old==null?0:old.weight());
            for(var it=cache.values().iterator();cache.size()>192||weight>320_000;){
                weight-=it.next().weight();it.remove();
            }
        }
        Geometry base(RoadGraph.Segment segment){
            var old=cache.get(segment.edge().id());
            if(old!=null&&old.base().segment().equals(segment))return old.base();
            var base=Geometry.of(segment);remember(base,null);return base;
        }
        ClientRoad previous(UUID id){var saved=cache.get(id);return saved==null?null:saved.road();}
        void clipped(ClientRoad road){
            var saved=cache.get(road.segment().edge().id());
            if(saved!=null&&saved.road()!=road&&saved.base().segment().equals(road.segment()))remember(saved.base(),road);
        }
    }
    public record ClientTopology(Map<UUID,ClientRoad> roads,Map<UUID,Set<Long>> tracking,
            Map<UUID,RoadJunctions.Hub> hubs,Set<Long> chunks){}
    private ClientTopology clientTopology;
    private Set<Long> clientDirtyChunks=Set.of(),clientRemovedChunks=Set.of();
    private Set<UUID> clientRemovedRoads=Set.of();
    public Map<UUID,ClientRoad> clientRoads(){return clientRoads==null?Map.of():clientRoads;}
    public ClientTopology clientTopology(){return clientTopology;}

    /** Called only by the stream's exclusive worker. The returned index has its
     * own mutable topology maps; only immutable, fully warmed products are shared.
     * In particular, no published index is subsequently edited by this worker. */
    public SpatialRoads prepareClientSnapshot(java.util.function.BooleanSupplier cancelled){
        return prepareClientSnapshot(cancelled,null);
    }
    public SpatialRoads prepareClientSnapshot(java.util.function.BooleanSupplier cancelled,ClientTopology prior){
        prepareGores();
        var ids=List.copyOf(byId.keySet());
        for(var id:ids){if(cancelled.getAsBoolean())throw new java.util.concurrent.CancellationException();goreMasks(id);}
        var roads=new HashMap<UUID,ClientRoad>();var prepared=new HashMap<UUID,DerivedRoad>();
        for(var id:ids){
            if(cancelled.getAsBoolean())throw new java.util.concurrent.CancellationException();
            var g=get(id);var path=ribbon(id);var lanes=laneMasks(id);var opening=mouthPaint(id);var gore=goreMasks(id);
            var approaches=railApproaches(g.segment(),path);var active=lastClientRoads.get(id);
            var old=active!=null||replay==null?active:replay.previous(id);
            boolean samePaint=old!=null&&old.segment().equals(g.segment())&&old.full().equals(g.ribbon())&&
                    old.path().equals(path)&&old.approaches().equals(approaches);
            var paint=samePaint?old.paint():RoadPaint.strips(g.segment(),g.ribbon(),path,approaches.windows());
            var side=roadside(id);
            boolean sameMouth=samePaint&&old.paving().equals(side.paving())&&old.lanes().equals(lanes)&&old.opening().equals(opening)&&old.gore().equals(gore);
            var surface=sameMouth?old.surface():lanes.isEmpty()&&opening.isEmpty()&&gore.isEmpty()?null:
                    new JunctionFaces(path,g.segment().edge().profile(),paint,lanes,opening,gore,side.paving());
            var crossings=slowCrossings(id);var decks=solid(id);
            // A return must get a fresh client revision. Reuse expensive clipped
            // faces only after checking all current masks, including neighbours.
            boolean unchanged=active!=null&&sameMouth&&old.fixtures().equals(side.all())&&old.crossings().equals(crossings)&&old.decks().equals(decks);
            var road=unchanged?old:new ClientRoad(g.segment(),g.ribbon(),path,decks,lanes,opening,gore,surface,
                    side.all(),crossings,paint,approaches,side.paving(),serial.incrementAndGet());
            roads.put(id,road);
            if(replay!=null&&road.segment().edge().interchange()!=null)replay.clipped(road);
            prepared.put(id,new DerivedRoad(g,road.path(),road.lanes(),road.opening(),road.gore(),approaches.windows(),
                    goreLayout(id),road.surface(),side));
        }
        if(cancelled.getAsBoolean())throw new java.util.concurrent.CancellationException();
        var copy=planningCopy();copy.serial=serial;
        copy.clientRoads=Map.copyOf(roads);copy.clientPrepared=Map.copyOf(prepared);
        copy.crossingPaint.putAll(crossingPaint);copy.mouthPaint.putAll(mouthPaint);
        var tracking=new HashMap<UUID,Set<Long>>();for(var id:ids)tracking.put(id,Set.copyOf(trackingChunks(get(id))));
        var chunks=new HashSet<Long>(byChunk.keySet());chunks.addAll(movedSignHubs.keySet());
        copy.clientTopology=new ClientTopology(copy.clientRoads,Map.copyOf(tracking),Map.copyOf(hubs),Set.copyOf(chunks));
        var dirty=new HashSet<Long>();var removed=new HashSet<UUID>();var goneChunks=new HashSet<Long>();
        if(prior==null)dirty.addAll(chunks);
        else{
            var all=new HashSet<UUID>(prior.roads().keySet());all.addAll(ids);
            for(var id:all){
                var old=prior.roads().get(id);var next=roads.get(id);
                var oldChunks=prior.tracking().getOrDefault(id,Set.of());var nextChunks=tracking.getOrDefault(id,Set.of());
                if(old!=next||!oldChunks.equals(nextChunks)){dirty.addAll(oldChunks);dirty.addAll(nextChunks);}
                if(next==null)removed.add(id);
            }
            var nodes=new HashSet<UUID>(prior.hubs().keySet());nodes.addAll(hubs.keySet());
            for(var id:nodes)if(!Objects.equals(prior.hubs().get(id),hubs.get(id))){
                var old=prior.hubs().get(id);var next=hubs.get(id);
                if(old!=null)for(var owner:old.cuts().keySet())dirty.addAll(prior.tracking().getOrDefault(owner,Set.of()));
                if(next!=null)for(var owner:next.cuts().keySet())dirty.addAll(tracking.getOrDefault(owner,Set.of()));
            }
            goneChunks.addAll(prior.chunks());goneChunks.removeAll(chunks);
        }
        copy.clientDirtyChunks=Set.copyOf(dirty);copy.clientRemovedRoads=Set.copyOf(removed);copy.clientRemovedChunks=Set.copyOf(goneChunks);
        lastClientRoads=copy.clientRoads;
        return copy;
    }

    /** Ownership hand-off, on the client thread. World observations stay on that
     * thread and survive a topology snapshot without an O(city size) copy. */
    void adoptClient(SpatialRoads previous){
        geometryThread=Thread.currentThread();
        if(previous==null)return;
        actualBlockRevisions=previous.actualBlockRevisions;lightRevisions=previous.lightRevisions;
        chunkObservations=previous.chunkObservations;boundaries=previous.boundaries;
        boundaryRenderRevisions=previous.boundaryRenderRevisions;invalidBoundaries=previous.invalidBoundaries;
        boundaryClientRevisions=previous.boundaryClientRevisions;renderSnapshots=previous.renderSnapshots;
        for(var id:clientRemovedRoads){
            boundaries.remove(id);invalidBoundaries.remove(id);boundaryRenderRevisions.remove(id);
            boundaryClientRevisions.remove(id);renderSnapshots.remove(id);
        }
        for(long chunk:clientRemovedChunks){actualBlockRevisions.remove(chunk);lightRevisions.remove(chunk);chunkObservations.remove(chunk);}
        // Vehicle tiles contain live world observations. They remain exclusive
        // to this thread, and their ordinary dirty/discovery queue is bounded.
        vehicles=previous.vehicles;
        if(vehicles!=null){for(var id:clientRemovedRoads)vehicles.removeRoad(id);vehicles.changed(clientDirtyChunks);}
    }

    record Geometry(RoadGraph.Segment segment,RoadGraph.Segment presented, RoadRibbon ribbon, List<RoadEnvelope.Deck> decks,
                    Set<Footprint.Cell> cells, Set<Long> chunks,List<RoadFixtures.Part> fixtures,List<RoadEnvelope.Deck> fittings,Map<Footprint.Cell,List<RoadEnvelope.Deck>> fixtureCells) {
        static Geometry of(RoadGraph.Segment s){return of(s,s);}
        static Geometry of(RoadGraph.Segment s,RoadGraph.Segment presented) {
            return build(s,presented,null,null);
        }
        static Geometry withRibbon(Geometry previous,RoadRibbon ribbon){return build(previous.segment(),previous.presented(),null,ribbon);}
        static Geometry withDecks(Geometry previous,List<RoadEnvelope.Deck> decks){
            return decks.equals(previous.decks())?previous:new Geometry(previous.segment(),previous.presented(),previous.ribbon(),decks,
                    previous.cells(),previous.chunks(),previous.fixtures(),previous.fittings(),previous.fixtureCells());
        }
        /** Rebuild support fixtures on the exact surveyed ribbon and its conformed decks. */
        Geometry withSupports(RoadGraph.Segment road){
            var display=new RoadGraph.Segment(presented.start(),presented.end(),presented.edge().withSupports(road.edge().supports()));
            return build(road,display,this,null);
        }
        static Geometry withFixtures(Geometry previous,RoadGraph.Segment s,RoadGraph.Segment presented){
            if(!FixtureEdits.sameRoadShape(previous.segment(),s))throw new IllegalArgumentException("设施更新改变了路面");
            return build(s,presented,previous,null);
        }
        private static Geometry build(RoadGraph.Segment s,RoadGraph.Segment presented,Geometry previous,RoadRibbon shape) {
            var ribbon = shape!=null?shape:previous==null?s.ribbon():previous.ribbon();
            var cells = new HashSet<Footprint.Cell>();
            Footprint.visit(ribbon,s.edge().profile().width(),cells,16384);
            // The island fills the corner outside the turning lane. Its cells must reach unloaded and neighbouring chunks as well.
            for(var face:SlipRefuges.envelope(s,ribbon))
                Footprint.visit(new Footprint.Triangle(face.a(),face.b(),face.c()),cells,16384);
            var decks = previous!=null?previous.decks():s.edge().form()==null||!s.edge().form().classic()&&s.edge().surfaceForm().faces().isEmpty()?RoadEnvelope.decks(ribbon,s.edge().profile(),s.edge().clearance()):s.edge().surfaceForm().decks(s.start().position(),s.edge().clearance(),ribbon,s.edge().profile());
            var pierList=s.edge().supports().piers().stream().flatMap(p->BridgePiers.parts(p,s.edge(),decks).stream()).toList();
            var fixtures=RoadFixtures.fixed(presented,ribbon,pierList);var pierParts=new HashSet<>(pierList);
            var contacts=fixtures.stream().flatMap(part->pierParts.contains(part)?part.collision().stream().map(RoadEnvelope.Deck::asPier):part.collision().stream()).toList();
            var fixtureCells=new HashMap<Footprint.Cell,List<RoadEnvelope.Deck>>();
            for(var deck:contacts){
                Footprint.forEachCell(new Footprint.Triangle(deck.a(),deck.b(),deck.c()),16384,cell->{
                    cells.add(cell);fixtureCells.computeIfAbsent(cell,k->new ArrayList<>()).add(deck);
                });
                if(cells.size()>16384)throw new Footprint.BudgetExceeded();
            }
            if(s.edge().form()!=null){var origin=s.start().position();for(var f:s.edge().surfaceForm().faces())
                if(f.layer()==RoadForm.Layer.DECK||f.layer()==RoadForm.Layer.WALK||f.solidDepth()>0)
                    Footprint.visit(new Footprint.Triangle(origin.add(f.a()),origin.add(f.b()),origin.add(f.c())),cells,16384);}
            Set<Long> chunks = new HashSet<>();
            int radius=(int)Math.ceil(Math.max(s.edge().leftBoundary().maximumReach(),s.edge().rightBoundary().maximumReach()));
            if(s.edge().structure().excavated())radius=Math.max(2,radius);
            if(s.edge().profile().bands().stream().anyMatch(b->b.planting()!=CrossSection.Planting.NONE))radius=Math.max(5,radius);
            for (var cell : cells) {
                for(int cx=(cell.x()-radius)>>4;cx<=(cell.x()+radius)>>4;cx++)
                    for(int cz=(cell.z()-radius)>>4;cz<=(cell.z()+radius)>>4;cz++)chunks.add(ChunkPos.asLong(cx,cz));
            }
            return new Geometry(s,presented,ribbon,decks,Collections.unmodifiableSet(cells),Set.copyOf(chunks),fixtures,contacts,Map.copyOf(fixtureCells));
        }
    }
    private final Set<UUID> signRoads=new TreeSet<>();
    private final Set<UUID> dirtySigns=new TreeSet<>();
    private final Map<UUID,Set<UUID>> signDependencies=new HashMap<>(),upstreamSigns=new HashMap<>();
    private boolean installingGuide;
    private void signsChanged(Geometry geometry){
        if(installingGuide)return;
        var s=geometry.segment();var id=s.edge().id();
        if(signRoads.contains(id)||signDependencies.containsKey(id))dirtySigns.add(id);
        if(signRoads.isEmpty())return;
        dirtySigns.addAll(upstreamSigns.getOrDefault(id,Set.of()));
        for(var n:List.of(s.start(),s.end())){
            dirtySigns.addAll(upstreamSigns.getOrDefault(n.id(),Set.of()));
            if(n.socket()!=null)dirtySigns.addAll(upstreamSigns.getOrDefault(n.socket().hostNode(),Set.of()));
        }
        // A previously blocked board can appear when a neighbouring clearance obstruction is removed.
        for(long chunk:geometry.chunks())for(UUID nearby:in(chunk))if(signRoads.contains(nearby))dirtySigns.add(nearby);
    }
    private void forgetGuide(UUID id){
        var old=signDependencies.remove(id);
        if(old!=null)for(var key:old){
            var owners=upstreamSigns.get(key);owners.remove(id);if(owners.isEmpty())upstreamSigns.remove(key);
        }
    }
    RoadGraph.Segment guided(RoadGraph.Segment s){return guided(s,new HashSet<>());}
    private RoadGraph.Segment guided(RoadGraph.Segment s,Set<UUID> dependencies){
        var values=s.edge().gantries();
        if(values.stream().noneMatch(g->g.kind()==Gantries.Kind.INTERSECTION))return s;
        var fixtures=new ArrayList<Gantries.Gantry>();
        for(var g:values)fixtures.add(g.kind()==Gantries.Kind.INTERSECTION?RoadGuides.ahead(this,s,g,dependencies):g);
        var edge=s.edge().withGantries(fixtures);
        return edge==s.edge()?s:new RoadGraph.Segment(s.start(),s.end(),edge);
    }
    private static int fixtureSlot(List<Gantries.Gantry> fixtures,UUID id){
        for(int i=0;i<fixtures.size();i++)if(fixtures.get(i).id().equals(id))return i;return -1;
    }
    List<Geometry> refreshGuides(){
        var changed=new ArrayList<Geometry>();
        var pending=List.copyOf(dirtySigns);dirtySigns.clear();
        for(UUID id:pending){
            forgetGuide(id);
            var current=get(id);if(current==null||!signRoads.contains(id))continue;
            var s=current.segment();var deps=new HashSet<UUID>();var desired=guided(s,deps);
            signDependencies.put(id,deps);for(var key:deps)upstreamSigns.computeIfAbsent(key,k->new HashSet<>()).add(id);
            if(desired.equals(current.presented()))continue;
            var next=Geometry.of(s);
            var fixtures=new ArrayList<>(s.edge().gantries());
            for(var board:desired.edge().gantries()){
                if(board.branches()==0)continue;
                int i=fixtureSlot(fixtures,board.id());var previous=i<0?null:fixtures.get(i);
                if(i<0)fixtures.add(board);else fixtures.set(i,board);
                var candidate=Geometry.of(s,new RoadGraph.Segment(s.start(),s.end(),s.edge().withGantries(fixtures)));
                try{validate(candidate,Set.of(id));next=candidate;}catch(IllegalArgumentException blocked){
                    if(i<0)fixtures.remove(fixtures.size()-1);else fixtures.set(i,previous);
                }
            }
            if(next.presented().equals(current.presented()))continue;
            installingGuide=true;
            try{remove(id);add(next);}finally{installingGuide=false;}
            changed.add(next);
        }
        return changed;
    }
    private final Map<UUID,Set<UUID>> incident=new HashMap<>();
    private final Set<UUID> accessHostIds=new HashSet<>();
    private final Map<UUID,Set<UUID>> alignments=new HashMap<>();
    private final Map<UUID,Set<UUID>> interchangeRoads=new HashMap<>();
    private final Map<UUID,RampGore.Layout> interchangeGores=new HashMap<>();
    private final Set<UUID> dirtyInterchangeGores=new HashSet<>();
    private final DerivationQueue derivation;
    private final Map<UUID,List<RoadEnvelope.Deck>> interchangeMasks=new HashMap<>();
    private final Map<UUID,Long> goreRevisions=new HashMap<>();
    // Socket ramps and all automatic work pieces of their hosts share one native paint plan.
    // Null entries memoize an alignment with no attached ramp.
    private final Map<UUID,RampGore.Layout> accessGores=new HashMap<>();
    /** Client-only immutable products. Geometry construction never falls back to the render thread. */
    private record DerivedRoad(Geometry source,RoadRibbon path,Map<Integer,List<RoadEnvelope.Deck>> lanes,
            List<RoadEnvelope.Deck> opening,List<RoadEnvelope.Deck> gore,List<RoadPaint.DividerSpan> railWindows,RampGore.Layout layout,
            JunctionFaces surface,Roadside roadside){}
    private record DeriveRequest(UUID group,long generation,long lifecycle,SpatialRoads snapshot,
            List<UUID> members,Map<UUID,DerivedRoad> previous){}
    private record DeriveResult(DeriveRequest request,Map<UUID,DerivedRoad> roads,Set<UUID> changedContacts,long nanos){}
    public boolean derivedClient(UUID id){
        if(clientPrepared!=null)return clientPrepared.containsKey(id);
        var g=get(id);return derivation!=null&&!derivation.closed&&g!=null&&
                g.segment().edge().interchange()!=null;
    }
    private DerivedRoad readyClient(UUID id){return clientPrepared!=null?clientPrepared.get(id):derivation==null?null:derivation.ready(id);}
    public JunctionFaces preparedSurface(UUID id){
        var ready=readyClient(id);return ready==null?null:ready.surface();
    }
    // Package-private diagnostics exercise the real scheduling path in verification/replay.
    boolean deriving(){return derivation!=null&&(derivation.running!=null||!derivation.pending.isEmpty());}
    long derivedBuildNanos(){return derivation==null?0:derivation.buildNanos;}
    long derivedAccepted(){return derivation==null?0:derivation.accepted;}
    long derivedDiscarded(){return derivation==null?0:derivation.discarded;}
    int derivedBacklog(){return derivation==null?0:derivation.pending.size()+(derivation.running==null?0:1);}
    @Override public void close(){if(derivation!=null)derivation.close();}
    private final class DerivationQueue {
        private final java.util.concurrent.Executor executor;
        private final java.util.concurrent.ExecutorService owned;
        private final Map<UUID,Long> generations=new HashMap<>();
        private final LinkedHashSet<UUID> pending=new LinkedHashSet<>();
        private final Map<UUID,DerivedRoad> published=new HashMap<>();
        private java.util.concurrent.FutureTask<DeriveResult> running;
        private UUID runningGroup;
        private long lifecycle,generation,buildNanos,accepted,discarded;
        private boolean closed;
        DerivationQueue(){
            owned=java.util.concurrent.Executors.newSingleThreadExecutor(task->{
                var worker=new Thread(task,"SplineRoads-client-geometry");worker.setDaemon(true);return worker;
            });executor=owned;
        }
        DerivationQueue(java.util.concurrent.Executor executor){this.executor=executor;owned=null;}
        void changed(Geometry g,boolean removed){
            if(closed)return;
            var id=g.segment().edge().id();if(removed)published.remove(id);
            var groups=new HashSet<UUID>();var piece=g.segment().edge().interchange();
            if(piece!=null)groups.add(piece.group());
            // A nearby non-template road can change trimming/openings as well,
            // but streaming elsewhere in the city must not invalidate this job.
            var affected=new HashSet<UUID>();for(long chunk:g.chunks())affected.addAll(in(chunk));
            for(var node:List.of(g.segment().start(),g.segment().end()))affected.addAll(incident(node.id()));
            affected.addAll(alignments.getOrDefault(g.segment().edge().alignment(),Set.of()));
            for(var other:affected){var peer=get(other);if(peer!=null&&peer.segment().edge().interchange()!=null)groups.add(peer.segment().edge().interchange().group());}
            for(var group:groups){
                generations.put(group,++generation);
                if(interchangeRoads.containsKey(group))pending.add(group);
                else {pending.remove(group);generations.remove(group);}
            }
        }
        DerivedRoad ready(UUID id){
            var ready=published.get(id);return ready!=null&&ready.source()==get(id)?ready:null;
        }
        boolean derivingGroup(Geometry geometry){
            var piece=geometry.segment().edge().interchange();
            return piece!=null&&(piece.group().equals(runningGroup)||pending.contains(piece.group()));
        }
        void poll(){
            if(closed)return;
            if(running!=null&&running.isDone()){
                DeriveResult result;
                try{result=running.get();}
                catch(java.util.concurrent.CancellationException ignored){running=null;runningGroup=null;return;}
                catch(InterruptedException interrupted){Thread.currentThread().interrupt();return;}
                catch(java.util.concurrent.ExecutionException failed){running=null;runningGroup=null;throw new IllegalStateException("Road geometry worker failed",failed.getCause());}
                running=null;runningGroup=null;buildNanos+=result.nanos();var request=result.request();
                if(request.lifecycle()!=lifecycle||!Objects.equals(generations.get(request.group()),request.generation()))discarded++;
                else{
                    // All expensive equality tests and clipping were done on the worker.
                    // Publication touches only road IDs and immutable object references.
                    var collisionChunks=new HashSet<Long>();
                    for(var entry:result.roads().entrySet()){
                        var id=entry.getKey();var next=entry.getValue();
                        if(get(id)!=next.source()){
                            var current=get(id);
                            if(current==null||!FixtureEdits.sameRoadShape(next.source().segment(),current.segment())
                                    ||!next.source().segment().start().equals(current.segment().start())
                                    ||!next.source().segment().end().equals(current.segment().end()))continue;
                            next=withFixtureSource(next,current);
                        }
                        var previous=published.put(id,next);
                        if(previous==null||previous.surface()!=next.surface()||previous.roadside()!=next.roadside())
                            goreRevisions.put(id,serial.incrementAndGet());
                        if(result.changedContacts().contains(id))collisionChunks.addAll(next.source().chunks());
                    }
                    // Vehicle tiles have their own completed-shape cache and do
                    // not consult render revisions. Publication must dirty them.
                    if(!collisionChunks.isEmpty())vehicleChanged(collisionChunks);
                    accepted++;
                }
            }
            if(running!=null||pending.isEmpty())return;
            var iterator=pending.iterator();var group=iterator.next();iterator.remove();
            List<UUID> members=interchangeRoads.getOrDefault(group,Set.of()).stream().sorted().toList();
            if(members.isEmpty())return;
            var snapshot=derivationCopy(members);
            // Reuse a completed layout only as immutable input to the next build.
            var previous=new HashMap<UUID,DerivedRoad>();
            for(var id:members){var ready=ready(id);if(ready!=null)previous.put(id,ready);}
            for(var old:previous.values()){
                if(old.layout()!=null){snapshot.interchangeGores.put(group,old.layout());break;}
            }
            var request=new DeriveRequest(group,generations.get(group),lifecycle,snapshot,members,Map.copyOf(previous));
            runningGroup=group;running=new java.util.concurrent.FutureTask<>(()->derive(request));executor.execute(running);
        }
        void close(){
            closed=true;lifecycle++;pending.clear();generations.clear();published.clear();
            if(running!=null){running.cancel(true);running=null;}runningGroup=null;
            if(owned!=null)owned.shutdownNow();
        }
    }
    /** Copy only the group and local topology consulted by its fixtures/openings.
     * No Level, mutable live membership map, or whole-city scan reaches the worker. */
    private SpatialRoads derivationCopy(List<UUID> members){
        var ids=new HashSet<>(members);
        for(var id:members){
            var g=get(id);if(g==null)continue;
            ids.addAll(alignments.getOrDefault(g.segment().edge().alignment(),Set.of()));
            for(long chunk:g.chunks())ids.addAll(in(chunk));
            for(var node:List.of(g.segment().start(),g.segment().end())){
                ids.addAll(incident(node.id()));ids.addAll(attachedAt(node.id()));
                if(node.socket()!=null)ids.addAll(incident(node.socket().hostNode()));
            }
        }
        var copy=new SpatialRoads();
        for(var id:ids){
            var g=get(id);if(g==null)continue;copy.byId.put(id,g);var s=g.segment();var e=s.edge();
            if(savedAccessSurface(s))copy.accessHostIds.add(id);
            if(accessBaseCoverage.containsKey(id))copy.accessBaseCoverage.put(id,accessBaseCoverage.get(id));
            copy.railApproaches.changed(e,true,false,copy.serial);
            for(long chunk:g.chunks())copy.byChunk.computeIfAbsent(chunk,k->new HashSet<>()).add(id);
            copy.alignments.computeIfAbsent(e.alignment(),k->new HashSet<>()).add(id);
            if(e.interchange()!=null)copy.interchangeRoads.computeIfAbsent(e.interchange().group(),k->new HashSet<>()).add(id);
            for(var node:List.of(s.start(),s.end())){
                copy.incident.computeIfAbsent(node.id(),k->new HashSet<>()).add(id);
                if(node.socket()!=null)copy.socketBranches.computeIfAbsent(node.socket().hostNode(),k->new HashSet<>()).add(id);
                var hub=hubs.get(node.id());if(hub!=null)copy.hubs.put(node.id(),hub);
            }
            if(trimmed.containsKey(id))copy.trimmed.put(id,trimmed.get(id));
            if(trimmedDecks.containsKey(id))copy.trimmedDecks.put(id,trimmedDecks.get(id));
            if(laneMasks.containsKey(id))copy.laneMasks.put(id,laneMasks.get(id));
            if(laneDecks.containsKey(id))copy.laneDecks.put(id,laneDecks.get(id));
            if(transferMasks.containsKey(id))copy.transferMasks.put(id,transferMasks.get(id));
            if(transferHostAlignments.contains(g.segment().edge().alignment()))copy.transferHostAlignments.add(g.segment().edge().alignment());
            if(transferBranchAlignments.contains(g.segment().edge().alignment()))copy.transferBranchAlignments.add(g.segment().edge().alignment());
            if(passages.containsKey(id))copy.passages.put(id,new HashMap<>(passages.get(id)));
        }
        return copy;
    }
    private static DeriveResult derive(DeriveRequest request){
        long started=System.nanoTime();var index=request.snapshot();var group=request.group();
        index.refreshInterchangeGore(group);
        var result=new HashMap<UUID,DerivedRoad>();var changedContacts=new HashSet<UUID>();
        // Force every lazy mask before publication; no worker can later mutate a
        // RampGore.Layout that the render/collision thread is reading.
        for(var id:request.members())index.goreMasks(id);
        for(var id:request.members()){
            if(Thread.currentThread().isInterrupted())throw new java.util.concurrent.CancellationException();
            var g=index.get(id);var path=index.ribbon(id);var lanes=index.laneMasks(id);
            var opening=index.mouthPaint(id);var gore=index.goreMasks(id);var layout=index.goreLayout(id);
            var railWindows=index.railApproaches(g.segment(),path).windows();
            var old=request.previous().get(id);
            var roadside=index.roadside(id);
            boolean sameInputs=old!=null&&old.roadside().paving().equals(roadside.paving())&&old.source()==g&&old.path()==path&&old.lanes().equals(lanes)
                    &&old.opening().equals(opening)&&old.gore().equals(gore)&&old.railWindows().equals(railWindows);
            var surface=sameInputs?old.surface():lanes.isEmpty()&&opening.isEmpty()&&gore.isEmpty()?null:
                    new JunctionFaces(path,g.segment().edge().profile(),RoadPaint.strips(g.segment(),g.ribbon(),path,railWindows),lanes,opening,gore,roadside.paving());
            if(old==null?!roadside.contacts().isEmpty():!old.roadside().contacts().equals(roadside.contacts()))changedContacts.add(id);
            if(old!=null&&old.roadside().paving().equals(roadside.paving())&&old.roadside().all().equals(roadside.all())&&old.roadside().contacts().equals(roadside.contacts()))roadside=old.roadside();
            result.put(id,new DerivedRoad(g,path,lanes,sameInputs?old.opening():opening,sameInputs?old.gore():gore,railWindows,layout,surface,roadside));
        }
        return new DeriveResult(request,Map.copyOf(result),Set.copyOf(changedContacts),System.nanoTime()-started);
    }
    private static boolean nativeRamp(RoadGraph.Segment road){
        var profile=road.edge().profile();return road.edge().interchange()==null&&road.edge().laneConnector()
                &&profile.roadClass()!=CrossSection.RoadClass.TURN_LANE;
    }
    private RampGore.Layout accessGore(RoadGraph.Segment seed){
        var key=seed.edge().alignment();if(accessGores.containsKey(key))return accessGores.get(key);
        var visited=new LinkedHashSet<UUID>();var pending=new ArrayDeque<UUID>();var source=new ArrayList<RoadGraph.Segment>();
        pending.add(key);boolean hasRamp=false;
        while(!pending.isEmpty()){
            var alignment=pending.removeFirst();if(!visited.add(alignment))continue;
            for(var id:alignments.getOrDefault(alignment,Set.of())){
                var geometry=get(id);if(geometry==null)continue;var road=geometry.segment();
                if(road.edge().interchange()!=null)continue;source.add(road);hasRamp|=nativeRamp(road);
                for(var node:List.of(road.start(),road.end())){
                    if(nativeRamp(road)&&node.socket()!=null)for(var host:neighbors(node.socket().hostNode()))
                        if(LaneJunctions.attached(node,host.segment()))pending.add(host.segment().edge().alignment());
                    for(var branch:attachedAt(node.id())){
                        var peer=get(branch);if(peer!=null&&nativeRamp(peer.segment()))pending.add(peer.segment().edge().alignment());
                    }
                }
            }
        }
        var layout=hasRamp&&visited.size()>1?new RampGore.Layout(source):null;
        for(var alignment:visited)accessGores.put(alignment,layout);
        return layout;
    }
    private void invalidateAccessGore(Geometry changed){
        if(changed.segment().edge().interchange()!=null)return;
        var keys=new HashSet<UUID>();keys.add(changed.segment().edge().alignment());
        for(var node:List.of(changed.segment().start(),changed.segment().end())){
            if(node.socket()!=null)for(var host:neighbors(node.socket().hostNode()))keys.add(host.segment().edge().alignment());
            for(var id:attachedAt(node.id())){var peer=get(id);if(peer!=null)keys.add(peer.segment().edge().alignment());}
        }
        var layouts=new HashSet<RampGore.Layout>();
        for(var key:keys){var layout=accessGores.remove(key);if(layout!=null)layouts.add(layout);}
        var chunks=new HashSet<Long>();
        for(var layout:layouts)for(var alignment:layout.geometry().alignments())for(var road:alignment.pieces()){
            accessGores.remove(road.edge().alignment());roadsideCache.remove(road.edge().id());
            var current=get(road.edge().id());if(current!=null)chunks.addAll(current.chunks());
        }
        for(long chunk:chunks)revisions.put(chunk,serial.incrementAndGet());
    }
    private RampGore.Layout goreLayout(UUID id){
        var g=get(id);if(g==null)return null;
        if(derivedClient(id)){var ready=readyClient(id);return ready==null?null:ready.layout();}
        if(g.segment().edge().interchange()==null)return accessGore(g.segment());
        var group=g.segment().edge().interchange().group();
        if(!interchangeGores.containsKey(group)||dirtyInterchangeGores.contains(group))refreshInterchangeGore(group);
        return interchangeGores.get(group);
    }
    private void refreshInterchangeGore(UUID group){
        var members=interchangeRoads.getOrDefault(group,Set.of());
        var previous=interchangeGores.get(group);
        if(members.isEmpty()){interchangeGores.remove(group);dirtyInterchangeGores.remove(group);return;}
        var next=new RampGore.Layout(members.stream().map(this::get).filter(Objects::nonNull).map(Geometry::segment).toList(),previous);
        if(previous!=null)for(var id:members){
            boolean changed=false;
            var oldMasks=interchangeMasks.get(id);
            if(oldMasks!=null){
                var masks=next.masks(id);
                // A remote streamed piece must not invalidate a local JunctionSurface
                // merely because the immutable group plan was recomputed.
                if(!oldMasks.equals(masks)){interchangeMasks.put(id,masks);changed=true;}
            }
            if(!previous.parts(id).equals(next.parts(id))){roadsideCache.remove(id);changed=true;}
            if(changed)goreRevisions.put(id,serial.incrementAndGet());
        }
        interchangeGores.put(group,next);dirtyInterchangeGores.remove(group);
    }
    private void prepareGores(){
        if(clientPrepared!=null)return;
        if(Thread.currentThread()!=geometryThread)return;
        if(derivation!=null){derivation.poll();return;}
        if(dirtyInterchangeGores.isEmpty())return;
        for(var group:List.copyOf(dirtyInterchangeGores))refreshInterchangeGore(group);
    }
    public List<RoadEnvelope.Deck> goreMasks(UUID id){
        if(derivedClient(id)){var ready=readyClient(id);return ready==null?List.of():ready.gore();}
        var layout=goreLayout(id);if(layout==null)return List.of();
        var road=get(id).segment();
        return road.edge().interchange()==null?layout.masks(id):interchangeMasks.computeIfAbsent(id,layout::masks);
    }
    Set<UUID> alignment(UUID id){return alignments.getOrDefault(id,Set.of());}
    private final RailApproachIndex railApproaches=new RailApproachIndex();
    long railApproachVersion(UUID alignment){return railApproaches.version(alignment);}
    public RailCrossings.Approaches railApproaches(RoadGraph.Segment road,RoadRibbon path){return railApproaches.layout(this,road,path);}
    static boolean workCut(RoadGraph.Segment road,RoadGraph.Node node){
        boolean start=node.id().equals(road.start().id());var edge=road.edge();
        return node.curveCut()||(start?edge.startPort():edge.endPort()).equals(RoadJunctions.cutPort(edge.alignment(),node.id(),start));
    }
    Set<UUID> authoredRoad(UUID id){
        var result=new LinkedHashSet<UUID>();var todo=new ArrayDeque<UUID>();todo.add(id);
        while(!todo.isEmpty()){
            var key=todo.remove();var geometry=get(key);if(geometry==null||!result.add(key))continue;
            var road=geometry.segment();if(road.edge().toll()!=null)continue;
            for(var node:List.of(road.start(),road.end())){
                var arms=incident(node.id());if(arms.size()!=2||node.socket()!=null)continue;
                // Older automatic work cuts carry deterministic ports without a curveCut flag.
                if(!workCut(road,node))continue;
                for(var arm:arms)if(!result.contains(arm)&&get(arm).segment().edge().alignment().equals(road.edge().alignment()))todo.add(arm);
            }
        }
        return result;
    }
    @FunctionalInterface interface Neighbors {
        List<Geometry> at(UUID node);
        default List<Geometry> attached(UUID node){return List.of();}
        default boolean transfers(UUID alignment){return false;}
    }
    /** One immutable transaction shares derived mouths and broad-phase indexes.
     * Nothing here survives a graph change or replaces the exact clearance checks. */
    static final class ValidationSession {
        final Neighbors topology;
        final Map<UUID,Geometry> actual=new HashMap<>();
        final Map<UUID,List<Geometry>> nodes=new HashMap<>();
        final Map<UUID,Map<Integer,List<RoadEnvelope.Deck>>> references=new HashMap<>();
        final Set<UUID> checkedOwn=new HashSet<>();
        final IdentityHashMap<List<RoadEnvelope.Deck>,ClearanceCandidates> indexes=new IdentityHashMap<>();
        ValidationSession(Neighbors topology,Collection<Geometry> prepared){
            this.topology=topology;for(var geometry:prepared)actual.put(geometry.segment().edge().id(),geometry);
        }
        Geometry actual(Geometry geometry){
            return actual.computeIfAbsent(geometry.segment().edge().id(),id->mouthGeometry(geometry,topology));
        }
        List<Geometry> at(UUID node){
            return nodes.computeIfAbsent(node,id->topology.at(id).stream().map(this::actual).toList());
        }
        ClearanceCandidates index(List<RoadEnvelope.Deck> faces){return indexes.computeIfAbsent(faces,ClearanceCandidates::new);}
        Map<Integer,List<RoadEnvelope.Deck>> reference(Geometry geometry){
            return references.computeIfAbsent(geometry.segment().edge().id(),id->referenceStrips(geometry));
        }
    }
    private List<Geometry> neighbors(UUID node){return incident(node).stream().map(this::get).filter(Objects::nonNull).toList();}
    private final Neighbors topology=new Neighbors(){
        public List<Geometry> at(UUID node){return neighbors(node);}
        public List<Geometry> attached(UUID node){return attachedAt(node).stream().map(SpatialRoads.this::get).filter(Objects::nonNull).toList();}
        public boolean transfers(UUID alignment){return transferHostAlignments.contains(alignment);}
    };
    /** A construction cut is not the end of the host's shared ramp mouth. */
    private static List<Geometry> contactHosts(Geometry host,Neighbors near){
        var result=new LinkedHashMap<UUID,Geometry>();var pending=new ArrayDeque<Geometry>();pending.add(host);
        while(!pending.isEmpty()&&result.size()<256){
            var next=pending.removeFirst();var road=next.segment();if(result.putIfAbsent(road.edge().id(),next)!=null)continue;
            for(var node:List.of(road.start(),road.end())){
                if(node.socket()!=null)continue;var arms=near.at(node.id());if(arms.size()!=2)continue;
                for(var peer:arms)if(peer.segment().edge().alignment().equals(host.segment().edge().alignment())&&!result.containsKey(peer.segment().edge().id()))pending.addLast(peer);
            }
        }
        return List.copyOf(result.values());
    }
    private static boolean contactAttached(RoadGraph.Node socket,List<Geometry> family){
        if(socket.socket()==null)return false;for(var member:family)if(LaneJunctions.attached(socket,member.segment()))return true;return false;
    }
    /** Locate a real attached socket before doing any surface intersections.
     * Other work sections of one long loop are common spatial peers, but their
     * terminal socket belongs to a different host. Testing all their own faces
     * against that loop first was quadratic work which could never authorize a mouth. */
    private static List<Geometry> mouthChain(Geometry branch,boolean start,List<Geometry> family,Neighbors neighbors){
        var road=branch.segment();var endpoint=start?road.start():road.end();
        Set<UUID> seen=new HashSet<>();seen.add(road.edge().id());var chain=new ArrayList<Geometry>();
        while(!contactAttached(endpoint,family)){
            if(!endpoint.curveCut()||endpoint.socket()!=null)return null;
            Geometry previous=null;
            for(var next:neighbors.at(endpoint.id())){
                var edge=next.segment().edge();if(!edge.alignment().equals(road.edge().alignment())||seen.contains(edge.id()))continue;
                if(previous!=null)return null;previous=next;
            }
            if(previous==null)return null;
            seen.add(previous.segment().edge().id());chain.add(previous);var peer=previous.segment();
            endpoint=peer.start().id().equals(endpoint.id())?peer.end():peer.start();
        }
        return chain;
    }
    private static boolean joinedThrough(List<Geometry> chain,DeckClipIndex hostFaces){
        if(chain==null)return false;var candidates=new ArrayList<RoadEnvelope.Deck>();
        for(var previous:chain){
            var span=previous.decks();
            var touches=new HashSet<Integer>();
            for(var f:span){
                if(touches.contains(f.strip()))continue;
                candidates.clear();hostFaces.collect(f.a(),f.b(),f.c(),f.c(),candidates);
                for(var h:candidates)if(RoadEnvelope.coplanarOverlap(f,h)){touches.add(f.strip());break;}
            }
            if(touches.isEmpty()||span.stream().anyMatch(f->!touches.contains(f.strip())))return false;
        }
        return true;
    }
    static String continuingSlowLane(String lane,Geometry host,List<Geometry> family){
        var profile=host.segment().edge().profile();
        for(var b:profile.bands())if(b.kind()==CrossSection.Kind.MOTOR&&b.id().equals(lane))return lane;
        return SlowCrossings.continuingLane(lane,profile,family.stream().map(Geometry::segment).toList());
    }
    private static String slowLane(Geometry branch,Geometry host,Neighbors neighbors){
        if(!TrafficSignals.slowPath(host.segment().edge().profile()))return null;
        var seen=new HashSet<UUID>();var pending=new ArrayDeque<Geometry>();pending.add(branch);
        var alignment=branch.segment().edge().alignment();var family=contactHosts(host,neighbors);
        while(!pending.isEmpty()){
            var s=pending.removeFirst().segment();if(!seen.add(s.edge().id()))continue;
            for(var n:List.of(s.start(),s.end())){
                if(n.socket()!=null&&n.socket().slowCrossing()&&contactAttached(n,family))return continuingSlowLane(n.socket().lane(),host,family);
                if(n.socket()==null&&n.curveCut())for(var peer:neighbors.at(n.id()))
                    if(alignment.equals(peer.segment().edge().alignment())&&!seen.contains(peer.segment().edge().id()))pending.addLast(peer);
            }
        }
        return null;
    }
    private static Map<RoadEnvelope.Deck,RoadEnvelope.Deck> slowPlane(Geometry branch,Geometry host,RoadRibbon path,Neighbors neighbors){
        var lane=slowLane(branch,host,neighbors);
        return lane==null?Map.of():SlowCrossings.motorPlane(host.segment(),path,lane,branch.segment().edge().profile().roadClass()==CrossSection.RoadClass.RAMP);
    }
    // One template projection or one immutable client preview. Only the
    // yes/no strip tests are order independent. Never reuse ordered masks.
    private static final class ContactMemo {
        record Key(UUID branch,int faces,Map<UUID,Integer> family){}
        final IdentityHashMap<List<RoadEnvelope.Deck>,Integer> ids=new IdentityHashMap<>();
        final Map<Key,Set<Integer>> strips=new HashMap<>();
        int id(List<RoadEnvelope.Deck> faces){return ids.computeIfAbsent(faces,k->ids.size());}
    }
    private static Set<Integer> shared(Geometry branch,Geometry host,List<RoadEnvelope.Deck> faces,List<RoadEnvelope.Deck> main,Neighbors near){
        return shared(branch,host,faces,main,near,null);
    }
    private static Set<Integer> shared(Geometry branch,Geometry host,List<RoadEnvelope.Deck> faces,List<RoadEnvelope.Deck> main,Neighbors near,ContactMemo memo){
        if(!branch.segment().edge().laneConnector())return Set.of();
        var family=contactHosts(host,near);var start=mouthChain(branch,true,family,near);var end=mouthChain(branch,false,family,near);
        if(start==null&&end==null)return Set.of();
        // The same branch is tested once per construction cut of its host.
        // Include the exact face lists: trimming, motor-plane projections and
        // a truncated host search must produce distinct keys.
        var continuous=new ArrayList<RoadEnvelope.Deck>();
        var members=memo==null?null:new ArrayList<List<RoadEnvelope.Deck>>(family.size());
        var sources=memo==null?null:new HashMap<UUID,Integer>();
        for(var member:family){
            var id=member.segment().edge().id();
            var source=id.equals(host.segment().edge().id())?main:
                    SlowCrossings.atMotorPlane(member.decks(),slowPlane(branch,member,member.ribbon(),near));
            if(memo==null)continuous.addAll(source);
            else{members.add(source);sources.put(id,memo.id(source));}
        }
        ContactMemo.Key key=null;
        if(memo!=null){
            key=new ContactMemo.Key(branch.segment().edge().id(),memo.id(faces),sources);
            var hit=memo.strips.get(key);if(hit!=null)return hit;
            for(var source:members)continuous.addAll(source);
        }
        var index=new DeckClipIndex(continuous);
        var strips=LaneJunctions.sharedStrips(joinedThrough(start,index),joinedThrough(end,index),faces,index);
        if(memo!=null)memo.strips.put(key,strips);
        return strips;
    }
    private Set<UUID> mouthBranches(RoadGraph.Segment host){
        if(socketBranches.isEmpty())return Set.of();
        // A final batch flush has a stable topology. Most long roads have no
        // sockets at all, even when a different road elsewhere has an access.
        // Scan that alignment once instead of walking its full component at
        // every work-section endpoint. The cache never survives a mutation.
        if(batchSocketHosts!=null&&!batchSocketHosts.computeIfAbsent(host.edge().alignment(),alignment->{
            for(var id:alignments.getOrDefault(alignment,Set.of())){
                var road=get(id).segment();
                if(!attachedAt(road.start().id()).isEmpty()||!attachedAt(road.end().id()).isEmpty())return true;
            }
            return false;
        }))return Set.of();
        var direct=new HashSet<UUID>();var current=get(host.edge().id());
        for(var member:current==null?List.<Geometry>of():contactHosts(current,this::neighbors)){
            direct.addAll(attachedAt(member.segment().start().id()));direct.addAll(attachedAt(member.segment().end().id()));
        }
        var result=new HashSet<>(direct);for(var id:direct){var g=get(id);if(g!=null)result.addAll(alignments.getOrDefault(g.segment().edge().alignment(),Set.of()));}
        return result;
    }
    private final Map<UUID,Set<UUID>> socketBranches=new HashMap<>();
    private final Map<UUID,Map<Integer,List<RoadEnvelope.Deck>>> laneMasks=new HashMap<>();
    private final Map<UUID,List<RoadEnvelope.Deck>> laneDecks=new HashMap<>();
    private final Map<UUID,List<RoadEnvelope.Deck>> transferMasks=new HashMap<>();
    private final Set<UUID> transferHostAlignments=new HashSet<>(),transferBranchAlignments=new HashSet<>(),pendingTransfers=new HashSet<>();
    private final List<RoadGraph.Segment> pendingTransferChanges=new ArrayList<>();
    boolean hasLaneTransfers(UUID alignment){return transferHostAlignments.contains(alignment);}
    /** Only authored edits of an existing inner peel can change these host decks.
     * Include its bounded host component in the same terrain/undo transaction. */
    Set<UUID> transferDependents(Collection<RoadGraph.Segment> changed){
        if(transferHostAlignments.isEmpty())return Set.of();
        var roots=new LinkedHashSet<UUID>();var seen=new HashSet<UUID>();
        for(var source:changed){
            var alignment=source.edge().alignment();
            if(transferHostAlignments.contains(alignment)&&get(source.edge().id())!=null)roots.add(source.edge().id());
            if(!transferBranchAlignments.contains(alignment)||!seen.add(alignment))continue;
            for(var id:alignments.getOrDefault(alignment,Set.of())){
                var road=get(id).segment();for(var socket:List.of(road.start(),road.end()))if(socket.socket()!=null){
                    for(var host:neighbors(socket.socket().hostNode()))if(transferHostAlignments.contains(host.segment().edge().alignment())&&LaneJunctions.attached(socket,host.segment()))
                        roots.add(host.segment().edge().id());
                }
            }
        }
        var result=new LinkedHashSet<UUID>();
        for(var id:roots)if(!result.contains(id))for(var host:contactHosts(get(id),this::neighbors))result.add(host.segment().edge().id());
        return Set.copyOf(result);
    }
    private int installingBatch;
    private record PendingNode(RoadGraph.Node node,Set<UUID> alignments){}
    private final Map<UUID,PendingNode> pendingNodes=new LinkedHashMap<>();
    private final Set<UUID> pendingLaneDecks=new TreeSet<>();
    private final Set<UUID> pendingLaneAlignments=new HashSet<>();
    private Map<UUID,Boolean> batchSocketHosts;
    private record Roadside(List<RoadFixtures.Part> all,List<RoadEnvelope.Deck> contacts,CollisionFaceIndex cells,
                            List<PlantingPavement> paving){}
    private final Map<UUID,Roadside> roadsideCache=new HashMap<>();
    private List<RoadEnvelope.Deck> fixtureOpenings(UUID id){
        var openings=new ArrayList<>(mouthPaint(id));
        for(var masks:laneMasks(id).values())openings.addAll(masks);
        return openings;
    }
    private Streetscape.Neighbor fixtureNeighbor(RoadGraph.Segment road,boolean start){
        var node=start?road.start():road.end();var arms=incident(node.id());
        if(node.socket()!=null||arms.size()!=2||hubs.containsKey(node.id()))return null;
        for(var id:arms)if(!id.equals(road.edge().id())){
            var other=get(id).segment();
            if(!Streetscape.fittedBands(other.edge()))return null;
            return new Streetscape.Neighbor(other,ribbon(id),other.start().id().equals(node.id()),fixtureOpenings(id));
        }
        return null;
    }
    private boolean plantingContinues(Geometry g,boolean start,double at){
        var road=g.segment();var node=start?road.start():road.end();
        boolean nativeSocket=node.socket()!=null&&node.socket().lane().equals(DrawnAccess.SOCKET);
        UUID junction=nativeSocket?node.socket().hostNode():node.id();
        if(incident(junction).size()!=2)return false;
        var path=ribbon(road.edge().id());
        var row=path.station(start?0:path.length());
        var p=row.at(at);
        var peers=new LinkedHashSet<UUID>(incident(junction));
        for(var id:attachedAt(junction)){
            var attached=get(id);if(attached==null)continue;
            if(java.util.stream.Stream.of(attached.segment().start(),attached.segment().end()).anyMatch(n->
                    n.socket()!=null&&n.socket().hostNode().equals(junction)&&n.socket().lane().equals(DrawnAccess.SOCKET)))peers.add(id);
        }
        for(var id:peers){
            var peer=get(id);
            if(peer==g)continue;
            var next=peer.segment();
            var otherPath=ribbon(next.edge().id());
            boolean otherStarts=next.start().id().equals(junction)||next.start().socket()!=null&&
                    next.start().socket().hostNode().equals(junction)&&next.start().socket().lane().equals(DrawnAccess.SOCKET);
            var joint=otherPath.station(otherStarts?0:otherPath.length());
            if((row.rightX()*joint.rightX()+row.rightZ()*joint.rightZ())*(start==otherStarts?1:-1)>-.985)continue;
            var edge=next.edge();var profile=edge.profile();double meter=joint.length();
            // A form gap deliberately excludes its exact boundary. Test inside
            // the neighbouring bed so a real exposed end receives its curb cap.
            double inside=otherStarts?Math.min(.2,otherPath.length()/2):Math.max(0,otherPath.length()-.2);
            if(RailCrossings.open(edge,inside))continue;
            boolean raised=edge.structure()==RoadGraph.Structure.ELEVATED||edge.supports().raised(inside,-1)||edge.supports().raised(inside,1);
            double x=-profile.width()/2;
            for(int i=0;i<profile.bands().size();i++){
                var band=profile.bands().get(i);double center=x+band.width()/2;x+=band.width();
                if(band.kind()!=CrossSection.Kind.PLANTING||joint.at(center).distance(p)>=.25)continue;
                if(otherPath.dividerOpening(inside,center,0)||edge.form()!=null&&edge.surfaceForm().medianOpening(inside,center))continue;
                if(!raised||!Streetscape.convertedMedian(profile,i))return true;
            }
        }
        return false;
    }
    private Roadside roadside(UUID id){
        if(derivedClient(id)){
            var ready=readyClient(id);if(ready!=null)return ready.roadside();
            var g=get(id);return new Roadside(g==null?List.of():g.fixtures(),List.of(),CollisionFaceIndex.EMPTY,List.of());
        }
        // Preparing a changed group can invalidate sibling roadside entries. Do it
        // before entering HashMap.computeIfAbsent's mapping function.
        var gore=goreLayout(id);
        return roadsideCache.computeIfAbsent(id,key->{
            var g=get(id);var openings=fixtureOpenings(id);
            var form=g.segment().edge().surfaceForm();
            var streetPath=ribbon(id);
            if(form!=null&&!form.classic()&&!form.faces().isEmpty())streetPath=applyPassages(id,g.segment(),streetPath);
            var paving=new ArrayList<PlantingPavement>();
            var parts=form!=null&&form.classic()?new ArrayList<RoadFixtures.Part>():new ArrayList<>(Streetscape.parts(g.segment(),streetPath,openings,(start,at)->plantingContinues(g,start,at),
                    gore==null?null:gore.railClip(id),start->fixtureNeighbor(g.segment(),start),paving));
            if(gore!=null)parts.addAll(gore.parts(id));
            var road=g.segment();
            var island=SlipRefuges.envelope(g.segment(),g.ribbon());
            if(!island.isEmpty()){
                var masks=new ArrayList<RoadEnvelope.Deck>(g.decks());
                var hosts=new HashSet<UUID>();var junctions=new HashSet<RoadJunctions.Hub>();boolean walk=false;var approaches=new ArrayList<RoadGraph.Segment>();
                for(var n:List.of(g.segment().start(),g.segment().end()))hosts.addAll(incident(n.socket().hostNode()));
                for(var host:hosts){
                    var arm=get(host);if(arm==null)continue;
                    approaches.add(arm.segment());walk|=TrafficSignals.slowPath(arm.segment().edge().profile());
                    masks.addAll(arm.decks());gatherHubs(arm,junctions);
                }
                for(var hub:junctions)masks.addAll(hub.deck());
                parts.addAll(SlipRefuges.parts(island,masks,walk,approaches));
            }
            var all=new ArrayList<>(g.fixtures());all.addAll(parts);
            if(road.edge().rail().fittings().catenary())for(boolean start:new boolean[]{true,false}){
                var end=start?road.start().position():road.end().position();
                double reach=road.edge().profile().width()/2+1;
                var neighbors=query(end.x()-reach,end.z()-reach,end.x()+reach,end.z()+reach).stream()
                        .map(Geometry::segment).filter(s->!s.edge().rail().sources().isEmpty()).toList();
                RoadFixtures.connectContactWires(all,road,streetPath,start,neighbors);
            }
            var contacts=new ArrayList<RoadEnvelope.Deck>();
            for(var part:parts)contacts.addAll(part.collision());
            if(form!=null)contacts.addAll(form.fixtureContacts(road.start().position()));
            var immutableContacts=List.copyOf(contacts);
            return new Roadside(List.copyOf(all),immutableContacts,new CollisionFaceIndex(immutableContacts),List.copyOf(paving));
        });
    }
    public List<RoadFixtures.Part> fixtures(UUID id){return roadside(id).all();}
    List<RoadEnvelope.Deck> roadsideContacts(UUID id){return roadside(id).contacts();}
    List<RoadEnvelope.Deck> roadsideCell(UUID id,Footprint.Cell cell){return roadside(id).cells().at(cell);}
    private final Map<UUID,List<RoadEnvelope.Deck>> mouthPaint=new HashMap<>();
    private record Crossing(List<SlowCrossings.Mark> marks,Map<Integer,List<RoadEnvelope.Deck>> masks,
                            List<RoadEnvelope.Deck> decks){}
    private final Map<UUID,Crossing> crossingPaint=new HashMap<>();
    private Crossing crossing(UUID id){
        var cached=crossingPaint.get(id);if(cached!=null)return cached;
        var host=get(id);if(host==null||!TrafficSignals.slowPath(host.segment().edge().profile())||socketBranches.isEmpty())return null;
        var road=host.segment();var path=ribbon(id);
        var marks=new ArrayList<SlowCrossings.Mark>();
        var cuts=new HashMap<Integer,List<RoadEnvelope.Deck>>();
        var source=trimmedDecks.getOrDefault(id,host.decks());
        for(var other:mouthBranches(road).stream().sorted().toList()){
            var branch=get(other);if(branch==null)continue;
            var lane=slowLane(branch,host,this::neighbors);if(lane==null)continue;
            boolean ramp=branch.segment().edge().profile().roadClass()==CrossSection.RoadClass.RAMP;
            var plane=SlowCrossings.motorPlane(road,path,lane,ramp);
            var main=SlowCrossings.atMotorPlane(source,plane);
            var footprint=trimmedDecks.getOrDefault(other,branch.decks());
            var strips=shared(branch,host,footprint,main,this::neighbors);
            var contact=footprint.stream().filter(f->strips.contains(f.strip())).toList();
            if(ramp){
                SlowCrossings.cutWalk(cuts,source,plane,contact);
            }else marks.addAll(SlowCrossings.paint(road,path,contact,lane));
        }
        var base=laneDecks.getOrDefault(id,source);
        var masks=laneMasks.getOrDefault(id,Map.of());
        if(!cuts.isEmpty()){
            base=List.copyOf(LaneJunctions.clipAll(base,cuts));
            var combined=new HashMap<>(masks);
            cuts.forEach((strip,local)->{
                var all=new ArrayList<>(combined.getOrDefault(strip,List.of()));
                all.addAll(local);combined.put(strip,List.copyOf(all));
            });
            masks=Map.copyOf(combined);
        }
        var result=new Crossing(List.copyOf(marks),masks,base);
        crossingPaint.put(id,result);return result;
    }
    public List<SlowCrossings.Mark> slowCrossings(UUID id){
        var c=crossing(id);return c==null?List.of():c.marks();
    }
    public Map<Integer,List<RoadEnvelope.Deck>> laneMasks(UUID road){
        var c=crossing(road);return c==null?laneMasks.getOrDefault(road,Map.of()):c.masks();
    }
    Set<UUID> attachedAt(UUID node){return socketBranches.getOrDefault(node,Set.of());}
    public List<RoadEnvelope.Deck> mouthPaint(UUID id){return mouthPaint(id,null);}
    private List<RoadEnvelope.Deck> mouthPaint(UUID id,ContactMemo memo){
        var host=get(id);if(host==null)return List.of();
        var s=host.segment();
        if(s.edge().interchange()==null&&mouthBranches(s).isEmpty())return List.of();
        return mouthPaint.computeIfAbsent(id,key->{
            var branches=mouthBranches(s);
            var cuts=new ArrayList<RoadEnvelope.Deck>();
            var piece=s.edge().interchange();
            if(piece!=null){
                var neighbors=new HashSet<UUID>();for(long chunk:host.chunks())neighbors.addAll(in(chunk));
                DeckClipIndex targets=null;
                for(var other:neighbors.stream().sorted().toList()){
                    var branch=get(other);
                    if(branch==null||!InterchangeLayout.same(s.edge(),branch.segment().edge())||!InterchangeLayout.suppliesPavement(s.edge(),branch.segment().edge()))continue;
                    if(targets==null)targets=new DeckClipIndex(host.decks());
                    LaneJunctions.appendOverlappingPavement(cuts,branch.decks(),targets);
                }
            }
            for(var other:branches.stream().sorted().toList()){
                var branch=get(other);if(branch==null)continue;
                var main=SlowCrossings.atMotorPlane(host.decks(),slowPlane(branch,host,host.ribbon(),this::neighbors));
                var strips=shared(branch,host,branch.decks(),main,this::neighbors,memo);
                for(var face:branch.decks())if(strips.contains(face.strip()))cuts.add(face);
            }
            return List.copyOf(cuts);
        });
    }
    private final Map<UUID,Set<UUID>> taperRoads=new HashMap<>();
    Set<UUID> taperRoads(UUID id){return taperRoads.getOrDefault(id,Set.of());}
    private final Map<UUID,RoadJunctions.Hub> hubs=new HashMap<>();
    Collection<RoadGraph.Segment> turnSections(UUID group){
        var sections=classicSignGroups.get(group);
        return sections==null?List.of():sections.sections();
    }
    private final Map<UUID,ClassicSignRoutes.Group> classicSignGroups=new HashMap<>();
    private void updateClassicSignGroup(RoadGraph.Segment s,boolean added){
        var form=s.edge().form();if(form==null||!form.classic())return;
        if(added)classicSignGroups.computeIfAbsent(form.group(),k->new ClassicSignRoutes.Group()).add(s);
        else{
            var group=classicSignGroups.get(form.group());group.remove(s.edge().id());
            if(group.sections().isEmpty())classicSignGroups.remove(form.group());
        }
    }

    // A connector socket can arrive after the center arms, including when loading an old save.
    private void refreshClassicSignHub(RoadGraph.Segment changed){
        var form=changed.edge().form();if(form==null||!form.classic())return;
        var group=classicSignGroups.get(form.group());if(group==null)return;
        var seen=new HashSet<UUID>();seen.add(changed.start().id());seen.add(changed.end().id());
        for(var s:group.sections())if(s.edge().form().kind()==RoadForm.Kind.CLASSIC_ARM){
            for(var n:List.of(s.start(),s.end()))if(seen.add(n.id())&&incident(n.id()).size()>=3){
                if(installingBatch>0)pendingNodes.computeIfAbsent(n.id(),id->new PendingNode(n,new HashSet<>()));
                else refreshNode(n);
            }
        }
    }
    private final Map<UUID,RoadRibbon> trimmed=new HashMap<>();
    private final Map<UUID,List<RoadEnvelope.Deck>> trimmedDecks=new HashMap<>();
    private final Map<Long, Set<UUID>> byChunk = new HashMap<>();
    private final Map<UUID, Geometry> byId = new HashMap<>();
    private final java.util.concurrent.ConcurrentMap<Long,Long> revisions=new java.util.concurrent.ConcurrentHashMap<>();
    private java.util.concurrent.ConcurrentMap<Long,Long> actualBlockRevisions=new java.util.concurrent.ConcurrentHashMap<>();
    private java.util.concurrent.ConcurrentMap<Long,Long> lightRevisions=new java.util.concurrent.ConcurrentHashMap<>();
    // A client chunk becoming available changes terrain observations and light,
    // not the authored road. Keep that event out of the mesh geometry revision.
    private java.util.concurrent.ConcurrentMap<Long,Long> chunkObservations=new java.util.concurrent.ConcurrentHashMap<>();
    private Map<UUID,WorldBoundary.Mesh> boundaries=new HashMap<>();
    private Set<UUID> invalidBoundaries=new HashSet<>();
    private Map<UUID,Long> boundaryRenderRevisions=new HashMap<>();
    private Map<UUID,Long> boundaryClientRevisions=new HashMap<>();
    private record RenderInputs(RoadGraph.Segment source,RoadGraph.Segment presented,RoadRibbon full,RoadRibbon path,
            List<RoadEnvelope.Deck> decks,Map<Integer,List<RoadEnvelope.Deck>> masks,List<RoadEnvelope.Deck> opening,List<RoadEnvelope.Deck> gore,
            List<SlowCrossings.Mark> crossings,List<RoadFixtures.Part> fixtures,List<RoadPaint.Strip> paint,
            RailCrossings.Approaches approaches,List<BoundaryMesh.Face> boundary){}
    private record RenderSnapshot(long inputStamp,long blockStamp,long renderStamp,RenderInputs inputs){}
    private Map<UUID,RenderSnapshot> renderSnapshots=new HashMap<>();
    private java.util.concurrent.atomic.AtomicLong serial=new java.util.concurrent.atomic.AtomicLong();
    void terrainChanged(long chunk){
        revisions.computeIfPresent(chunk,(k,previous)->serial.incrementAndGet());
    }
    /** A real block edit must also rebuild covered pavement, even when its road
     * and side-boundary faces are unchanged. Topology invalidation uses the broad
     * terrain revision without pretending that a vanilla block was edited. */
    void blockChanged(long chunk){
        if(clientRoads!=null){if(revisions.containsKey(chunk))actualBlockRevisions.put(chunk,serial.incrementAndGet());return;}
        revisions.computeIfPresent(chunk,(k,previous)->{long next=serial.incrementAndGet();actualBlockRevisions.put(k,next);return next;});
    }
    void clientChunkChanged(long chunk){
        if(revisions.containsKey(chunk))chunkObservations.put(chunk,serial.incrementAndGet());
        lightChanged(chunk);
    }
    private long observationStamp(Geometry geometry){
        long latest=0;for(long chunk:geometry.chunks())latest=Math.max(latest,chunkObservations.getOrDefault(chunk,0L));return latest;
    }
    void lightChanged(long chunk){if(revisions.containsKey(chunk))lightRevisions.put(chunk,serial.incrementAndGet());}
    long renderStamp(UUID id){
        var g=get(id);if(g==null)return 0;
        if(clientRoads!=null){
            long latest=Math.max(clientRoads.get(id).revision(),boundaryRenderRevisions.getOrDefault(id,0L));
            for(long chunk:g.chunks())latest=Math.max(latest,Math.max(actualBlockRevisions.getOrDefault(chunk,0L),lightRevisions.getOrDefault(chunk,0L)));
            return Math.max(latest,observationStamp(g));
        }
        long latest=Math.max(Math.max(goreRevisions.getOrDefault(id,0L),boundaryRenderRevisions.getOrDefault(id,0L)),railApproaches.version(g.segment().edge().alignment()));
        for(long chunk:g.chunks())latest=Math.max(latest,Math.max(revisions.getOrDefault(chunk,0L),lightRevisions.getOrDefault(chunk,0L)));
        return Math.max(latest,observationStamp(g));
    }
    long epoch(){prepareGores();return serial.get();}
    long stamp(UUID id){
        var g=get(id);if(g==null)return 0;
        if(clientRoads!=null){long latest=clientRoads.get(id).revision();for(long chunk:g.chunks())latest=Math.max(latest,actualBlockRevisions.getOrDefault(chunk,0L));return latest;}
        long latest=goreRevisions.getOrDefault(id,0L);for(long chunk:g.chunks())latest=Math.max(latest,revisions.getOrDefault(chunk,0L));return latest;
    }
    long renderGeometryStamp(net.minecraft.world.level.Level level,UUID id){
        var g=get(id);if(g==null)return 0;
        // A previously drawn boundary knows exactly which terrain columns it
        // sampled, including unloaded columns. Recheck only those observations;
        // an unrelated arriving chunk must not rebuild this whole road region.
        var previous=boundaries.get(id);
        if(previous!=null&&(invalidBoundaries.contains(id)||boundaryStamp(g,previous)>previous.stamp()||
                clientRoads!=null&&boundaryClientRevisions.getOrDefault(id,0L)!=clientRoads.get(id).revision()))previous=boundary(level,g);
        if(clientRoads!=null)return Math.max(stamp(id),boundaryRenderRevisions.getOrDefault(id,0L));
        long input=Math.max(Math.max(stamp(id),boundaryRenderRevisions.getOrDefault(id,0L)),railApproaches.version(g.segment().edge().alignment()));
        long blocks=0;for(long chunk:g.chunks())blocks=Math.max(blocks,actualBlockRevisions.getOrDefault(chunk,0L));
        var cached=renderSnapshots.get(id);
        if(cached!=null&&cached.inputStamp()==input&&cached.blockStamp()==blocks)return cached.renderStamp();
        var edge=g.segment().edge();
        // Keep the established invalidation behavior for ramps, saved junction
        // surfaces and special lane/rail layouts. Ordinary work sections can
        // share broad collision chunks without sharing any rendered geometry.
        if(edge.profile().roadClass()!=CrossSection.RoadClass.ORDINARY||edge.form()!=null||edge.interchange()!=null||edge.toll()!=null||
                !edge.rail().equals(RoadGraph.RailPath.NONE)||!edge.tapers().isEmpty()||!edge.crossings().isEmpty()||
                g.segment().start().socket()!=null||g.segment().end().socket()!=null||!mouthBranches(g.segment()).isEmpty()){
            renderSnapshots.remove(id);return input;
        }
        var masks=laneMasks(id);var opening=mouthPaint(id);var gore=goreMasks(id);
        if(!masks.isEmpty()||!opening.isEmpty()||!gore.isEmpty()){renderSnapshots.remove(id);return input;}
        if(previous==null)previous=boundary(level,g);
        var path=ribbon(id);var approaches=railApproaches(g.segment(),path);
        var old=cached==null?null:cached.inputs();
        var paint=old!=null&&old.source().equals(g.segment())&&old.full().equals(g.ribbon())&&old.path().equals(path)&&old.approaches().equals(approaches)
                ?old.paint():RoadPaint.strips(g.segment(),g.ribbon(),path,approaches.windows());
        var inputs=new RenderInputs(g.segment(),g.presented(),g.ribbon(),path,solid(id),masks,opening,gore,slowCrossings(id),fixtures(id),paint,approaches,previous.faces());
        boolean unchanged=cached!=null&&cached.blockStamp()==blocks&&cached.inputs().equals(inputs);
        long rendered=unchanged?cached.renderStamp():input;
        renderSnapshots.put(id,new RenderSnapshot(input,blocks,rendered,unchanged?cached.inputs():inputs));
        return rendered;
    }
    void invalidateBoundary(UUID id){invalidBoundaries.add(id);}
    private long boundaryStamp(Geometry geometry,WorldBoundary.Mesh previous){
        long latest=0;for(long chunk:geometry.chunks())latest=Math.max(latest,revisions.getOrDefault(chunk,0L));
        if(clientRoads!=null)for(long chunk:geometry.chunks())latest=Math.max(latest,actualBlockRevisions.getOrDefault(chunk,0L));
        for(long chunk:previous==null?geometry.chunks():previous.surveyedChunks())
            latest=Math.max(latest,chunkObservations.getOrDefault(chunk,0L));
        return latest;
    }
    WorldBoundary.Mesh boundary(net.minecraft.world.level.Level level,Geometry g){
        var id=g.segment().edge().id();
        var previous=boundaries.get(id);
        long stamp=boundaryStamp(g,previous);
        if(previous!=null&&previous.stamp()==stamp&&!invalidBoundaries.contains(id)&&
                (clientRoads==null||boundaryClientRevisions.getOrDefault(id,0L)==clientRoads.get(id).revision()))return previous;
        var ids=new HashSet<UUID>();for(long chunk:g.chunks())ids.addAll(in(chunk));
        var decks=new ArrayList<RoadEnvelope.Deck>();
        var e=g.segment().edge();
        boolean roof=e.structure().tunnel()||e.excavation().spans().stream().anyMatch(RoadCut.Span::roof);
        var roofNeighbors=new ArrayList<TunnelRoofContact.Shell>();
        for(var other:ids){
            decks.addAll(solid(other));
            if(roof&&!other.equals(id)){
                var peer=get(other);var edge=peer.segment().edge();
                if(edge.structure().tunnel()||edge.excavation().spans().stream().anyMatch(RoadCut.Span::roof))
                    roofNeighbors.add(new TunnelRoofContact.Shell(peer.fixtures(),edge.profile().width()));
            }
        }
        boolean natural=e.structure()!=RoadGraph.Structure.ELEVATED&&e.rail().sources().isEmpty()&&!e.laneConnector()
                &&e.interchange()==null&&e.toll()==null&&e.form()==null;
        var mesh=WorldBoundary.compute(level,ribbon(id),e.profile(),e.structure(),e.leftBoundary(),e.rightBoundary(),
                decks,stamp,e.excavation(),g.fixtures(),roofNeighbors,e.interchange(),
                natural&&g.segment().start().socket()==null&&incident(e.start()).size()==1&&attachedAt(e.start()).isEmpty(),
                natural&&g.segment().end().socket()==null&&incident(e.end()).size()==1&&attachedAt(e.end()).isEmpty());
        if(previous!=null){
            if(previous.faces().equals(mesh.faces())){
                // Preserve render/collision object identity when a load packet
                // only confirms the same terrain. Watches still use the fresh
                // surveyed columns so future real edits cannot be missed.
                mesh=new WorldBoundary.Mesh(stamp,previous.faces(),previous.collision(),previous.cells(),mesh.surveyed(),mesh.surveyedChunks());
            }else boundaryRenderRevisions.put(id,serial.incrementAndGet());
        }
        invalidBoundaries.remove(id);
        if(clientRoads!=null)boundaryClientRevisions.put(id,clientRoads.get(id).revision());
        boundaries.put(id,mesh);return mesh;
    }
    public RoadRibbon ribbon(UUID id){return trimmed.getOrDefault(id,get(id).ribbon());}
    // A manually moved sign can sit in a chunk with no road deck. Include its junction
    // approaches so collision queries and newly tracking clients resolve the same model.
    private final Map<UUID,Set<Long>> movedSignChunks=new HashMap<>();
    private final Map<Long,Set<UUID>> movedSignHubs=new HashMap<>();
    private final Set<UUID> pendingRingSigns=new LinkedHashSet<>();

    private void updateSignChunks(UUID id,RoadJunctions.Hub hub){updateSignChunks(id,hub,Set.of());}
    private void updateSignChunks(UUID id,RoadJunctions.Hub hub,Set<Long> ringCoverage){
        var old=movedSignChunks.remove(id);if(old!=null)vehicleChanged(old);
        if(old!=null)for(long chunk:old){
            var nodes=movedSignHubs.get(chunk);nodes.remove(id);if(nodes.isEmpty())movedSignHubs.remove(chunk);
        }
        var covered=new HashSet<>(ringCoverage);
        if(hub!=null)for(var sign:hub.furniture()){
            var owner=get(sign.road());if(owner==null)continue;
            // Baked turn signs can stand on the far side of a different work section.
            if(sign.edit().offset().equals(JunctionFurniture.Edit.DEFAULT.offset())&&sign.edit().rotation()==0&&
                    (owner.segment().edge().form()==null||!owner.segment().edge().form().classic()))continue;
            var p=sign.foot();
            for(int x=net.minecraft.util.Mth.floor(p.x()-4)>>4;x<=net.minecraft.util.Mth.floor(p.x()+4)>>4;x++)
                for(int z=net.minecraft.util.Mth.floor(p.z()-4)>>4;z<=net.minecraft.util.Mth.floor(p.z()+4)>>4;z++)covered.add(ChunkPos.asLong(x,z));
        }
        if(covered.isEmpty())return;
        vehicleChanged(covered);movedSignChunks.put(id,covered);for(long chunk:covered)movedSignHubs.computeIfAbsent(chunk,k->new HashSet<>()).add(id);
    }
    /** A remote exit or lane restriction also changes signs at the other entries of this ring. */
    private void flushRingSigns(){
        for(var alignment:pendingRingSigns){
            var ring=new ArrayList<RoadGraph.Segment>();
            var nodes=new LinkedHashMap<UUID,RoadGraph.Node>();
            for(var id:alignment(alignment)){
                var s=get(id).segment();
                if(!Roundabouts.ring(s.edge().profile()))continue;
                ring.add(s);nodes.put(s.start().id(),s.start());nodes.put(s.end().id(),s.end());
            }
            if(nodes.keySet().stream().noneMatch(hubs::containsKey)){
                for(var id:nodes.keySet())updateSignChunks(id,null);
                continue;
            }
            var local=new HashMap<UUID,List<RoadJunctions.Arm>>();
            for(var n:nodes.values())local.put(n.id(),incident(n.id()).stream().map(id->RoadJunctions.Arm.at(get(id).segment(),n))
                    .sorted(Comparator.comparingDouble(arm->Math.atan2(arm.z(),arm.x()))).toList());
            RoundaboutSigns routes=null;
            try{routes=new RoundaboutSigns(ring,local,hubs::get);}
            catch(IllegalArgumentException incomplete){/* A partial ring has no certified exit diagram. */}
            var coverage=new HashSet<Long>();
            if(routes!=null)for(var s:ring)coverage.addAll(get(s.edge().id()).chunks());
            for(var n:nodes.values()){
                var old=hubs.get(n.id());if(old==null)continue;
                var next=RoadJunctions.ringSigns(old,local.get(n.id()),this::extendApproach,routes);
                if(!old.equals(next))hubs.put(n.id(),next);
                if(routes!=null)for(var sign:next.furniture()){
                    var p=sign.foot();
                    for(int x=net.minecraft.util.Mth.floor(p.x()-4)>>4;x<=net.minecraft.util.Mth.floor(p.x()+4)>>4;x++)
                        for(int z=net.minecraft.util.Mth.floor(p.z()-4)>>4;z<=net.minecraft.util.Mth.floor(p.z()+4)>>4;z++)coverage.add(ChunkPos.asLong(x,z));
                }
            }
            // Clients tracking a sign need the remote exit ports (including split ring pieces).
            for(var id:nodes.keySet())updateSignChunks(id,hubs.get(id),coverage);
        }
        pendingRingSigns.clear();
    }

    RoadJunctions.Hub hub(UUID node){return hubs.get(node);}
    public Collection<RoadJunctions.Hub> hubs(){return hubs.values();}
    List<RoadEnvelope.Deck> solid(UUID id){
        var c=crossing(id);return c==null?laneDecks.getOrDefault(id,trimmedDecks.getOrDefault(id,get(id).decks())):c.decks();
    }
    /** The preview validator supplies a complete topology even before any changed road is installed. */
    static Geometry mouthGeometry(Geometry before,Neighbors topology){
        var road=before.segment();
        if(!road.edge().laneConnector()||road.edge().profile().roadClass()==CrossSection.RoadClass.TURN_LANE||road.edge().form()!=null||road.edge().interchange()!=null)return transferGeometry(before,topology);
        var known=new HashMap<UUID,Geometry>();known.put(road.edge().id(),before);
        java.util.function.Function<UUID,List<RoadGraph.Segment>> near=node->{
            var peers=topology.at(node);for(var peer:peers)known.putIfAbsent(peer.segment().edge().id(),peer);
            return peers.stream().map(Geometry::segment).toList();
        };
        // The ramp's derived mouth must not feed back into its own contact extent.
        // Host ribbons still carry their installed grades and transverse surfaces.
        java.util.function.Function<RoadGraph.Segment,RoadRibbon> source=peer->{var g=known.get(peer.edge().id());return g==null||peer.edge().alignment().equals(road.edge().alignment())?peer.ribbon():g.ribbon();};
        var path=RampMouthSurface.apply(road.ribbon(),road,near,source);
        var rebuilt=path.equals(before.ribbon())?before:Geometry.withRibbon(before,path);
        var raw=RoadEnvelope.decks(path,road.edge().profile(),road.edge().clearance());
        var exact=RampMouthSurface.conform(raw,path,road,near,source,peer->{
            var g=known.get(peer.edge().id());return g==null?RoadEnvelope.decks(source.apply(peer),peer.edge().profile(),peer.edge().clearance()):g.decks();
        });
        rebuilt=Geometry.withDecks(rebuilt,exact);
        if(rebuilt==before)return transferGeometry(before,topology);
        var cells=new HashSet<>(before.cells());cells.addAll(rebuilt.cells());
        var chunks=new HashSet<>(before.chunks());chunks.addAll(rebuilt.chunks());
        return transferGeometry(new Geometry(rebuilt.segment(),rebuilt.presented(),rebuilt.ribbon(),rebuilt.decks(),Set.copyOf(cells),Set.copyOf(chunks),rebuilt.fixtures(),rebuilt.fittings(),rebuilt.fixtureCells()),topology);
    }
    private static Geometry transferGeometry(Geometry before,Neighbors topology){
        var road=before.segment();
        if(!topology.transfers(road.edge().alignment()))return before;
        var known=new HashMap<UUID,Geometry>();known.put(road.edge().id(),before);
        java.util.function.Function<List<Geometry>,List<RoadGraph.Segment>> remember=peers->{
            for(var peer:peers)known.putIfAbsent(peer.segment().edge().id(),peer);return peers.stream().map(Geometry::segment).toList();
        };
        var cuts=LaneTransfers.connected(road,node->remember.apply(topology.at(node)),node->remember.apply(topology.attached(node)),
                peer->{var g=known.get(peer.edge().id());return g==null?peer.ribbon():g.ribbon();}).getOrDefault(road.edge().id(),List.of());
        return Geometry.withDecks(before,LaneTransfers.clip(before.decks(),cuts));
    }
    private void transferHost(RoadGraph.Node socket,boolean ordinary,Set<UUID> keys){
        if(socket.socket()==null)return;
        for(var host:neighbors(socket.socket().hostNode())){
            var road=host.segment();if(!LaneJunctions.attached(socket,road))continue;
            var lane=LaneTapers.lanes(road.edge().profile()).stream().filter(l->l.id().equals(socket.socket().lane())).findFirst().orElse(null);
            if(lane!=null&&(ordinary||!RampOptions.outer(new LaneJunctions.Target(road,lane,road.start().id().equals(socket.socket().hostNode())?0:1,0,0))))keys.add(road.edge().alignment());
        }
    }
    private void refreshTransferDependents(RoadGraph.Segment changed){
        if(installingBatch>0){pendingTransferChanges.add(changed);return;}
        refreshTransferDependents(changed,null);
    }
    private void refreshTransferDependents(RoadGraph.Segment changed,Set<UUID> scanned){
        if(!alignments.containsKey(changed.edge().alignment()))transferBranchAlignments.remove(changed.edge().alignment());
        if(socketBranches.isEmpty()&&transferHostAlignments.isEmpty())return;
        var keys=new HashSet<UUID>();var alignment=changed.edge().alignment();
        if(transferHostAlignments.contains(alignment))keys.add(alignment);
        if(changed.edge().laneConnector()&&changed.edge().profile().roadClass()!=CrossSection.RoadClass.TURN_LANE&&changed.edge().form()==null&&changed.edge().interchange()==null){
            for(var node:List.of(changed.start(),changed.end()))transferHost(node,changed.edge().ordinaryGradeConnection(),keys);
            if(!keys.isEmpty())transferBranchAlignments.add(alignment);
            // A later piece can supply this final alignment's socket. Scan it
            // once per batch, retaining old endpoints for deleted-host cleanup.
            if(scanned!=null?scanned.add(alignment):transferBranchAlignments.contains(alignment))for(var id:alignments.getOrDefault(alignment,Set.of())){
                    var road=get(id).segment();for(var node:List.of(road.start(),road.end()))transferHost(node,road.edge().ordinaryGradeConnection(),keys);
                }
            if(!alignments.containsKey(alignment))transferBranchAlignments.remove(alignment);
        }
        for(var node:List.of(changed.start(),changed.end()))for(var id:attachedAt(node.id())){
            var road=get(id).segment();if(road.edge().laneConnector()&&road.edge().profile().roadClass()!=CrossSection.RoadClass.TURN_LANE)
                for(var endpoint:List.of(road.start(),road.end()))transferHost(endpoint,road.edge().ordinaryGradeConnection(),keys);
        }
        if(installingBatch>0){pendingTransfers.addAll(keys);return;}
        for(var key:keys)refreshTransfers(key);
    }
    private void refreshTransfers(UUID alignment){
        var ids=alignments.getOrDefault(alignment,Set.of());if(ids.isEmpty()){transferHostAlignments.remove(alignment);return;}
        var branches=new HashSet<UUID>();var active=new HashSet<UUID>();var roots=new LinkedHashSet<UUID>();
        for(var id:ids){var road=get(id).segment();for(var node:List.of(road.start(),road.end()))for(var branchId:attachedAt(node.id())){
            var branch=get(branchId);if(branch==null||!branch.segment().edge().laneConnector()||branch.segment().edge().profile().roadClass()==CrossSection.RoadClass.TURN_LANE)continue;
            roots.add(id);
            branches.addAll(alignments.getOrDefault(branch.segment().edge().alignment(),Set.of()));
            var branchHosts=new HashSet<UUID>();for(var socket:List.of(branch.segment().start(),branch.segment().end()))transferHost(socket,branch.segment().edge().ordinaryGradeConnection(),branchHosts);
            active.addAll(branchHosts);if(!branchHosts.isEmpty())transferBranchAlignments.add(branch.segment().edge().alignment());
        }}
        if(active.contains(alignment))transferHostAlignments.add(alignment);else transferHostAlignments.remove(alignment);
        var masks=new LinkedHashMap<UUID,List<RoadEnvelope.Deck>>();var visited=new HashSet<UUID>();
        if(active.contains(alignment))for(var root:roots){
            if(!visited.add(root))continue;
            for(var member:contactHosts(get(root),this::neighbors))visited.add(member.segment().edge().id());
            LaneTransfers.connected(get(root).segment(),node->neighbors(node).stream().map(Geometry::segment).toList(),
                    node->topology.attached(node).stream().map(Geometry::segment).toList(),
                    road->{var g=get(road.edge().id());return g==null?road.ribbon():g.ribbon();})
                    .forEach((id,faces)->masks.computeIfAbsent(id,k->new ArrayList<>()).addAll(faces));
        }
        for(var id:List.copyOf(ids)){
            var g=get(id);var previous=transferMasks.getOrDefault(id,List.of());var next=List.copyOf(masks.getOrDefault(id,List.of()));
            if(previous.isEmpty()&&next.isEmpty())continue;
            if(next.isEmpty())transferMasks.remove(id);else transferMasks.put(id,next);
            var road=g.segment();var raw=LaneTransfers.originalDecks(road,g.ribbon());
            byId.put(id,Geometry.withDecks(g,LaneTransfers.clip(raw,next)));
            var path=trimmed.get(id);if(path!=null)trimmedDecks.put(id,LaneTransfers.clip(LaneTransfers.originalDecks(road,path),next));
            mouthPaint.remove(id);crossingPaint.remove(id);roadsideCache.remove(id);boundaries.remove(id);
            vehicleChanged(g.chunks());for(long chunk:g.chunks())terrainChanged(chunk);
            refreshLaneDeck(id);
        }
        for(var id:branches)refreshLaneDeck(id);
    }
    private Geometry mouthSurface(Geometry before){
        var next=mouthGeometry(before,topology);if(next==before)return before;
        var road=before.segment();byId.put(road.edge().id(),next);
        var clipped=trimmed.get(road.edge().id());
        if(clipped!=null){
            // Joined end frames and section/crossing metadata do not author Y.
            // Reset both derived ordinates before applying the mouth again;
            // blending a previously adjusted centre height moves the easing tail.
            var raw=road.ribbon();var rows=new ArrayList<RoadRibbon.Station>();
            for(var row:clipped.stations()){
                var original=raw.station(row.length());var center=new Point3(row.center().x(),original.center().y(),row.center().z());
                rows.add(new RoadRibbon.Station(center,row.rightX(),row.rightZ(),row.length(),row.widthScale(),row.widening(),original.crossGrade()));
            }
            var base=new RoadRibbon(rows,clipped.cycleSpans(),clipped.curbRamps(),clipped.branchSideAtStart(),clipped.branchSideAtEnd(),clipped.plainPavement(),clipped.crossingPaintGaps());
            var updated=RampMouthSurface.apply(base,road,node->neighbors(node).stream().map(Geometry::segment).toList(),peer->{var g=get(peer.edge().id());return g==null||peer.edge().alignment().equals(road.edge().alignment())?peer.ribbon():g.ribbon();});
            var exact=RampMouthSurface.conform(RoadEnvelope.decks(updated,road.edge().profile(),road.edge().clearance()),updated,road,
                    node->neighbors(node).stream().map(Geometry::segment).toList(),peer->{var g=get(peer.edge().id());return g==null||peer.edge().alignment().equals(road.edge().alignment())?peer.ribbon():g.ribbon();},
                    peer->{var g=get(peer.edge().id());return g==null?RoadEnvelope.decks(peer.ribbon(),peer.edge().profile(),peer.edge().clearance()):g.decks();});
            trimmed.put(road.edge().id(),updated);trimmedDecks.put(road.edge().id(),exact);
        }
        boundaries.remove(road.edge().id());for(long chunk:next.chunks())terrainChanged(chunk);
        return next;
    }
    private void refreshLaneDeck(UUID id){
        laneDecks.remove(id);laneMasks.remove(id);crossingPaint.remove(id);roadsideCache.remove(id);
        if(installingBatch>0){pendingLaneDecks.add(id);return;}
        var branch=get(id);if(branch==null)return;branch=mouthSurface(branch);vehicleChanged(branch.chunks());
        var masks=new HashMap<Integer,List<RoadEnvelope.Deck>>();
        var faces=trimmedDecks.getOrDefault(id,branch.decks());
        var transferred=transferMasks.getOrDefault(id,List.of());
        if(!transferred.isEmpty()){
            var cuts=new DeckClipIndex(transferred);var candidates=new ArrayList<RoadEnvelope.Deck>();
            for(var face:RoadEnvelope.decks(ribbon(id),branch.segment().edge().profile(),branch.segment().edge().clearance())){
                candidates.clear();cuts.collect(face.a(),face.b(),face.c(),face.c(),candidates);
                if(!candidates.isEmpty())masks.computeIfAbsent(face.strip(),k->new ArrayList<>()).addAll(candidates);
            }
        }
        var piece=branch.segment().edge().interchange();
        if(piece!=null){
            var neighbors=new HashSet<UUID>();for(long chunk:branch.chunks())neighbors.addAll(in(chunk));
            // Sequential polygon subtraction must see the same owner order in
            // a streamed live index, a worker snapshot, and a fresh rebuild.
            // HashSet bucket order changes after removals and UUID collisions.
            DeckClipIndex targets=null;var nearbyFaces=new ArrayList<RoadEnvelope.Deck>();
            for(var other:neighbors.stream().sorted().toList()){
                var peer=get(other);if(peer==null||!InterchangeLayout.same(branch.segment().edge(),peer.segment().edge())||!InterchangeLayout.suppliesPavement(peer.segment().edge(),branch.segment().edge()))continue;
                if(targets==null)targets=new DeckClipIndex(faces);
                // A junction's center owns the trimmed ends. Only pavement still present on the peer can mask this road.
                // Keep pavement first and candidate faces in their original order,
                // including repeated faces/masks: ordered subtraction is observable.
                boolean transferWalk=branch.segment().edge().profile().roadClass()==CrossSection.RoadClass.RAMP
                        &&slowLane(branch,peer,this::neighbors)!=null;
                for(var pavement:trimmedDecks.getOrDefault(other,peer.decks())){
                    if(transferWalk&&pavement.contact()==RoadEnvelope.Contact.SIDEWALK)continue;
                    nearbyFaces.clear();targets.collect(pavement.a(),pavement.b(),pavement.c(),pavement.c(),nearbyFaces);
                    for(var face:nearbyFaces)if(RoadEnvelope.coplanarOverlap(face,pavement))
                        masks.computeIfAbsent(face.strip(),k->new ArrayList<>()).add(pavement);
                }
            }
        }
        if(RailCrossings.railway(branch.segment()))for(var opening:branch.segment().edge().crossings()){
            var peer=get(opening.peer());if(peer==null)continue;
            for(var face:faces)for(var pavement:peer.decks()){
                if(RoadEnvelope.coplanarOverlap(face,pavement))
                    masks.computeIfAbsent(face.strip(),k->new ArrayList<>()).add(pavement);
            }
        }
        var hosts=new HashSet<UUID>();
        for(var sibling:alignments.getOrDefault(branch.segment().edge().alignment(),Set.of())){
            var peer=get(sibling);if(peer==null)continue;
            for(var n:List.of(peer.segment().start(),peer.segment().end()))if(n.socket()!=null)for(var key:incident(n.socket().hostNode()))
                for(var member:contactHosts(get(key),this::neighbors))hosts.add(member.segment().edge().id());
        }
        // Local to this branch refresh. Projecting the next section may
        // change attachments and connectivity, even for unchanged faces.
        var contacts=templatePreview&&!hosts.isEmpty()?new ContactMemo():null;
        for(var other:hosts.stream().sorted().toList()){
            mouthPaint.remove(other);crossingPaint.remove(other);roadsideCache.remove(other);var host=get(other);if(host==null)continue;vehicleChanged(host.chunks());
            var source=trimmedDecks.getOrDefault(other,host.decks());
            var plane=slowPlane(branch,host,ribbon(other),this::neighbors);
            var hostFaces=SlowCrossings.atMotorPlane(source,plane);
            var strips=shared(branch,host,faces,hostFaces,this::neighbors,contacts);
            // Compute connectivity on the full motor reference plane. Only
            // afterwards transfer the sidewalk footprint to the ramp.
            if(!strips.isEmpty()&&branch.segment().edge().profile().roadClass()==CrossSection.RoadClass.RAMP
                    &&slowLane(branch,host,this::neighbors)!=null)
                hostFaces=SlowCrossings.atMotorPlane(source.stream().filter(f->f.contact()!=RoadEnvelope.Contact.SIDEWALK).toList(),plane);
            for(int strip:strips)masks.computeIfAbsent(strip,k->new ArrayList<>()).addAll(hostFaces);
        }
        if(!masks.isEmpty()){
            var edge=branch.segment().edge();
            laneMasks.put(id,edge.laneConnector()&&edge.profile().roadClass()!=CrossSection.RoadClass.TURN_LANE&&edge.form()==null&&edge.interchange()==null
                    ?RampMouthSurface.renderMasks(ribbon(id),edge.profile(),faces,masks):masks);
            var result=LaneJunctions.clipAll(faces,masks);
            laneDecks.put(id,List.copyOf(result));
        }
    }
    private void refreshLaneAlignment(UUID alignment){
        if(installingBatch>0){pendingLaneAlignments.add(alignment);return;}
        for(var id:alignments.getOrDefault(alignment,Set.of()))refreshLaneDeck(id);
    }
    void gatherHubs(Geometry geometry,Set<RoadJunctions.Hub> result){
        for(var n:List.of(geometry.segment().start(),geometry.segment().end())){var hub=hubs.get(n.id());if(hub!=null)result.add(hub);}
    }
    private final Map<Long,Integer> sectionKinds=new HashMap<>();
    private static long sectionKind(RoadGraph.Segment road){
        var e=road.edge();
        if(e.form()!=null||e.interchange()!=null||e.toll()!=null||!e.rail().sources().isEmpty()||e.tapers().stream().anyMatch(span->!span.temporary())||
                e.profile().roadClass()!=CrossSection.RoadClass.ORDINARY&&e.profile().roadClass()!=CrossSection.RoadClass.HIGHWAY)return -1;
        int forward=0,reverse=0;
        for(var b:e.profile().bands())if(b.kind()==CrossSection.Kind.MOTOR||b.kind()==CrossSection.Kind.BUS){
            if(b.direction()==CrossSection.Flow.FORWARD)forward++;else if(b.direction()==CrossSection.Flow.REVERSE)reverse++;
        }
        return ((long)Math.min(forward,reverse)<<32)|Math.max(forward,reverse);
    }
    private Set<UUID> sectionDependents(RoadGraph.Segment road){
        long kind=sectionKind(road);
        if(kind<0||sectionKinds.isEmpty()||sectionKinds.size()==1&&sectionKinds.containsKey(kind))return Set.of();
        return SectionTransitions.dependents(road,node->incident(node).stream().map(key->get(key).segment()).toList());
    }
    // A longitudinal girder or portal keeps the surveyed cross section. A symmetric
    // half-miter leaves the descending pavement penetrating this fixed concrete.
    private static boolean fixedEnd(RoadGraph.Segment road,boolean start){
        var edge=road.edge();
        if(edge.structure().tunnel()||edge.structure()==RoadGraph.Structure.ELEVATED
                &&edge.profile().bridge().type()!=BridgeDesign.Type.STANDARD)return true;
        var spans=edge.excavation().spans();
        if(spans.isEmpty())return false;
        var span=spans.get(start?0:spans.size()-1);
        return (span.roof()||span.left()>0||span.right()>0)
                &&(start?span.from()<1e-6:span.to()>=road.ribbon().length()-1e-6);
    }
    private static boolean joinsStructure(RoadGraph.Segment road,boolean start,RoadGraph.Segment other,boolean otherStart){
        if(road.edge().form()!=null||other.edge().form()!=null||road.edge().interchange()!=null||other.edge().interchange()!=null
                ||road.edge().laneConnector()||other.edge().laneConnector()||road.edge().toll()!=null||other.edge().toll()!=null
                ||!road.edge().rail().sources().isEmpty()||!other.edge().rail().sources().isEmpty()
                ||road.edge().alignment().equals(other.edge().alignment()))return false;
        return fixedEnd(road,start)!=fixedEnd(other,otherStart);
    }
    private RoadRibbon joinEnd(RoadRibbon path,RoadGraph.Segment road,boolean start){
        var node=start?road.start():road.end();var neighbors=incident(node.id());
        if(neighbors.size()!=2||node.socket()!=null||road.edge().toll()!=null||!road.edge().rail().sources().isEmpty())return path;
        var otherId=neighbors.stream().filter(id->!id.equals(road.edge().id())).findFirst().orElseThrow();
        var other=get(otherId).segment();
        if(InterchangeLayout.same(road.edge(),other.edge())||other.edge().toll()!=null||!other.edge().rail().sources().isEmpty())return path;
        var mate=RoadJunctions.Arm.at(other,node);
        boolean otherStart=mate.starts();var frame=mate.ribbon().station(otherStart?0:mate.ribbon().length());
        if(road.edge().form()==null&&other.edge().form()==null&&road.edge().interchange()==null&&other.edge().interchange()==null)
            path=MedianTransitions.join(path,road.edge().profile(),start,other.edge().profile(),start==otherStart,frame);
        var end=path.stations().get(start?0:path.stations().size()-1);
        double sign=start==otherStart?-1:1,x=frame.rightX()*sign,z=frame.rightZ()*sign;
        // A saved surface keeps its surveyed, clipped end faces. A symmetric
        // miter on only its ordinary neighbour leaves the other half of the
        // corner uncovered. Meet that fixed cross section from the editable
        // side, preserving every native excavation and painted cut face.
        if(!accessHostIds.isEmpty()){
            var fixed=accessContinuation(other,node,new HashSet<>(Set.of(road.edge().id())),0);
            if(fixed!=null)return savedAccessSurface(road)?path:joinSavedEnd(path,road,start,fixed.x()*sign,fixed.z()*sign);
            // A short work section may carry the saved end frame through this node.
            // Do not replace that shared frame by a second, symmetric half-miter.
            var carried=accessContinuation(road,node,new HashSet<>(Set.of(other.edge().id())),0);
            if(carried!=null&&!savedAccessSurface(road))return joinSavedEnd(path,road,!start,carried.x(),carried.z());
        }
        double dot=end.rightX()*x+end.rightZ()*z;
        if(dot>1-1e-10||1+dot<1e-6)return path;
        if(dot>Math.cos(Math.PI/6)&&joinsStructure(road,start,other,otherStart))
            return fixedEnd(road,start)?path:meetFrame(path,road,start,x,z,null);
        double nx=(end.rightX()+x)/(1+dot),nz=(end.rightZ()+z)/(1+dot);
        // Only the tangent component extends beyond a square end. Using the full miter
        // radius incorrectly rejects gentle bends next to a short, clipped junction arm.
        double half=Math.max(road.edge().profile().width(),other.edge().profile().width())*.5;
        double reach=half*Math.abs(end.rightX()*z-end.rightZ()*x)/(1+dot);
        var stations=new ArrayList<>(path.stations());int last=stations.size()-1;
        double room=stations.get(last).length()-stations.get(0).length();
        var farHub=hubs.get((otherStart?other.end():other.start()).id());
        double otherRoom=mate.ribbon().length()-(farHub==null?0:farHub.cuts().getOrDefault(otherId,0d));
        if(reach>=room||reach>=otherRoom)return path;
        var joint=new RoadRibbon.Station(end.center(),nx,nz,end.length(),end.widthScale(),end.widening(),end.crossGrade());
        stations.set(start?0:last,joint);
        double blend=Math.min(room,Math.max(reach*1.5,Math.min(half,room/3)));
        double distance=end.length()+(start?1:-1)*blend;
        if(start?stations.get(1).length()>distance+1e-7:stations.get(last-1).length()<distance-1e-7)
            stations.add(start?1:last,path.station(distance));
        return new RoadRibbon(stations,path.cycleSpans(),path.curbRamps(),path.branchSideAtStart(),path.branchSideAtEnd(),path.plainPavement(),path.crossingPaintGaps());
    }
    private static boolean savedAccessSurface(RoadGraph.Segment road){
        var form=road.edge().form();return form!=null&&form.kind()==RoadForm.Kind.ACCESS_HOST&&!form.faces().isEmpty();
    }
    private record AccessFrame(double x,double z){}
    private static boolean ordinaryWork(RoadGraph.Segment road){
        var e=road.edge();return e.form()==null&&e.interchange()==null&&e.toll()==null&&e.rail().sources().isEmpty()
                &&e.profile().roadClass()==CrossSection.RoadClass.ORDINARY;
    }
    private RoadRibbon sourceRibbon(RoadGraph.Segment road){
        var g=get(road.edge().id());return g==null?road.ribbon():g.ribbon();
    }
    private boolean workContinuation(RoadGraph.Segment one,RoadGraph.Segment two,RoadGraph.Node node){
        if(!ordinaryWork(one)||!ordinaryWork(two)||node.socket()!=null||
                !node.curveCut()&&!one.edge().alignment().equals(two.edge().alignment()))return false;
        boolean a=one.start().id().equals(node.id()),b=two.start().id().equals(node.id());
        if(!DrawnAccess.sameSpecification(one.edge().profile(),two.edge().profile(),a==b))return false;
        var first=sourceRibbon(one);var second=sourceRibbon(two);
        var x=first.station(a?0:first.length());var y=second.station(b?0:second.length());
        return (a==b?-1:1)*(x.rightX()*y.rightX()+x.rightZ()*y.rightZ())>Math.cos(Math.PI/6);
    }
    private static double accessBlend(RoadRibbon path,CrossSection profile,boolean start,double x,double z){
        var row=path.station(start?0:path.length());double dot=row.rightX()*x+row.rightZ()*z;
        if(dot<=1e-6)return Double.POSITIVE_INFINITY;
        double half=profile.width()/2;
        double radius=Math.max(row.at(-half).distance(row.center()),row.at(half).distance(row.center()));
        double reach=radius*Math.abs(row.rightX()*z-row.rightZ()*x)/dot;
        return Math.max(reach*1.5,half);
    }
    /** Look through only short, continuous authoring work sections. All reads
     * use authoritative ribbons, so install order cannot accumulate corrections. */
    private AccessFrame accessContinuation(RoadGraph.Segment road,RoadGraph.Node at,Set<UUID> visited,double distance){
        if(!visited.add(road.edge().id())||visited.size()>32)return null;
        var path=sourceRibbon(road);boolean start=road.start().id().equals(at.id());
        if(savedAccessSurface(road)){
            var row=path.station(start?0:path.length());return new AccessFrame(row.rightX(),row.rightZ());
        }
        if(!ordinaryWork(road)||path.length()>=road.edge().profile().width()*2||
                distance+path.length()>road.edge().profile().width()*8)return null;
        var far=start?road.end():road.start();var adjacent=incident(far.id());
        if(far.socket()!=null||adjacent.size()!=2)return null;
        var peer=get(adjacent.stream().filter(id->!id.equals(road.edge().id())).findFirst().orElseThrow()).segment();
        if(!savedAccessSurface(peer)&&!workContinuation(road,peer,far))return null;
        var fixed=accessContinuation(peer,far,visited,distance+path.length());if(fixed==null)return null;
        int sign=(!start)==peer.start().id().equals(far.id())?-1:1;
        double x=fixed.x()*sign,z=fixed.z()*sign;
        double blend=accessBlend(path,road.edge().profile(),!start,x,z);
        return Double.isFinite(blend)&&path.length()<blend?new AccessFrame(x,z):null;
    }
    private boolean accessCarryRoom(RoadGraph.Segment road,boolean start,double x,double z){
        var seen=new HashSet<UUID>();double distance=0,budget=road.edge().profile().width()*8;
        while(seen.add(road.edge().id())&&seen.size()<=32){
            var path=sourceRibbon(road);double blend=accessBlend(path,road.edge().profile(),start,x,z);
            if(!Double.isFinite(blend))return false;
            if(path.length()>=blend)return true;
            distance+=path.length();if(distance>budget)return false;
            var far=start?road.end():road.start();var adjacent=incident(far.id());
            if(adjacent.size()==1)return true;
            if(far.socket()!=null||adjacent.size()!=2)return false;
            var roadId=road.edge().id();
            var peer=get(adjacent.stream().filter(id->!id.equals(roadId)).findFirst().orElseThrow()).segment();
            if(!workContinuation(road,peer,far))return false;
            boolean peerStart=peer.start().id().equals(far.id());int sign=(!start)==peerStart?-1:1;
            x*=sign;z*=sign;road=peer;start=peerStart;
        }
        return false;
    }
    private Set<UUID> accessJoinDependents(RoadGraph.Segment changed){
        if(accessHostIds.isEmpty()&&!savedAccessSurface(changed))return Set.of();
        if(!ordinaryWork(changed)&&!savedAccessSurface(changed))return Set.of();
        var queue=new ArrayDeque<RoadGraph.Segment>();var seen=new LinkedHashSet<UUID>();
        boolean anchored=savedAccessSurface(changed);
        if(get(changed.edge().id())!=null)queue.add(changed);
        for(var node:List.of(changed.start(),changed.end()))for(var id:incident(node.id()))queue.add(get(id).segment());
        while(!queue.isEmpty()&&seen.size()<64){
            var road=queue.removeFirst();if(!seen.add(road.edge().id()))continue;
            if(savedAccessSurface(road)){anchored=true;continue;}
            if(!ordinaryWork(road)||road!=changed&&sourceRibbon(road).length()>=road.edge().profile().width()*2)continue;
            for(var node:List.of(road.start(),road.end())){
                var adjacent=incident(node.id());if(node.socket()!=null||adjacent.size()!=2)continue;
                for(var id:adjacent)if(!id.equals(road.edge().id())){
                    var peer=get(id).segment();
                    if(savedAccessSurface(peer)||workContinuation(road,peer,node))queue.add(peer);
                }
            }
        }
        return anchored?Set.copyOf(seen):Set.of();
    }
    private final Set<UUID> pendingAccessJoins=new HashSet<>();
    private void refreshAccessJoins(Collection<UUID> affected){
        pendingAccessJoins.addAll(affected);if(installingBatch>0)return;
        flushAccessJoins();
    }
    private void flushAccessJoins(){
        var nodes=new LinkedHashMap<UUID,RoadGraph.Node>();
        for(var id:pendingAccessJoins){var g=get(id);if(g!=null)for(var node:List.of(g.segment().start(),g.segment().end()))nodes.put(node.id(),node);}
        pendingAccessJoins.clear();for(var node:nodes.values())refreshNode(node);
    }
    private boolean hasAccessJoin(RoadGraph.Segment road){
        if(accessHostIds.isEmpty()||!ordinaryWork(road))return false;
        for(var node:List.of(road.start(),road.end())){
            var adjacent=incident(node.id());if(node.socket()!=null||adjacent.size()!=2)continue;
            var peer=get(adjacent.stream().filter(id->!id.equals(road.edge().id())).findFirst().orElseThrow()).segment();
            if(accessContinuation(peer,node,new HashSet<>(Set.of(road.edge().id())),0)!=null||
                    accessContinuation(road,node,new HashSet<>(Set.of(peer.edge().id())),0)!=null)return true;
        }
        return false;
    }
    private record Coverage(Set<Footprint.Cell> cells,Set<Long> chunks){}
    private final Map<UUID,Coverage> accessBaseCoverage=new HashMap<>();
    private Geometry withCoverage(Geometry g,Set<Footprint.Cell> cells,Set<Long> chunks){
        if(g.cells().equals(cells)&&g.chunks().equals(chunks))return g;
        var allChunks=new HashSet<>(g.chunks());allChunks.addAll(chunks);var id=g.segment().edge().id();
        for(long chunk:allChunks){
            if(chunks.contains(chunk)==g.chunks().contains(chunk))continue;
            if(chunks.contains(chunk))byChunk.computeIfAbsent(chunk,k->new HashSet<>()).add(id);
            else {var ids=byChunk.get(chunk);if(ids!=null){ids.remove(id);if(ids.isEmpty())byChunk.remove(chunk);}}
            revisions.put(chunk,serial.incrementAndGet());lightRevisions.putIfAbsent(chunk,0L);columnStamps.remove(chunk);
        }
        vehicleChanged(allChunks);
        var result=new Geometry(g.segment(),g.presented(),g.ribbon(),g.decks(),Set.copyOf(cells),Set.copyOf(chunks),g.fixtures(),g.fittings(),g.fixtureCells());
        byId.put(id,result);return result;
    }
    private Geometry resetJoinedCoverage(Geometry g){
        var base=accessBaseCoverage.remove(g.segment().edge().id());
        return base==null?g:withCoverage(g,base.cells(),base.chunks());
    }
    private Geometry includeJoinedCoverage(Geometry g,List<RoadEnvelope.Deck> decks){
        var id=g.segment().edge().id();var base=accessBaseCoverage.getOrDefault(id,new Coverage(g.cells(),g.chunks()));
        var cells=new HashSet<>(base.cells());
        for(var deck:decks)Footprint.visit(new Footprint.Triangle(deck.a(),deck.b(),deck.c()),cells,16384);
        if(cells.size()==base.cells().size())return resetJoinedCoverage(g);
        accessBaseCoverage.putIfAbsent(id,base);
        var chunks=new HashSet<>(base.chunks());var road=g.segment();var edge=road.edge();
        int radius=(int)Math.ceil(Math.max(edge.leftBoundary().maximumReach(),edge.rightBoundary().maximumReach()));
        if(edge.structure().excavated())radius=Math.max(2,radius);
        if(edge.profile().bands().stream().anyMatch(b->b.planting()!=CrossSection.Planting.NONE))radius=Math.max(5,radius);
        for(var cell:cells)if(!base.cells().contains(cell))for(int cx=(cell.x()-radius)>>4;cx<=(cell.x()+radius)>>4;cx++)
            for(int cz=(cell.z()-radius)>>4;cz<=(cell.z()+radius)>>4;cz++)chunks.add(ChunkPos.asLong(cx,cz));
        return withCoverage(g,cells,chunks);
    }
    private RoadRibbon joinSavedEnd(RoadRibbon path,RoadGraph.Segment road,boolean start,double x,double z){
        return meetFrame(path,road,start,x,z,this);
    }
    private static RoadRibbon meetFrame(RoadRibbon path,RoadGraph.Segment road,boolean start,double x,double z,SpatialRoads access){
        var end=path.stations().get(start?0:path.stations().size()-1);
        double dx=x-end.rightX(),dz=z-end.rightZ();
        if(Math.hypot(dx,dz)<1e-10)return path;
        double dot=end.rightX()*x+end.rightZ()*z;
        if(dot<=1e-6)return path;
        double half=road.edge().profile().width()/2;
        double radius=Math.max(end.at(-half).distance(end.center()),end.at(half).distance(end.center()));
        double reach=radius*Math.abs(end.rightX()*z-end.rightZ()*x)/dot;
        double room=path.length()-path.stations().get(0).length();
        double desired=Math.max(reach*1.5,half);
        boolean whole=room<desired&&access!=null&&access.accessCarryRoom(road,start,x,z);
        if(whole){
            var stations=path.stations().stream().map(row->new RoadRibbon.Station(row.center(),x,z,row.length(),
                    row.widthScale(),row.widening(),row.crossGrade())).toList();
            return new RoadRibbon(stations,path.cycleSpans(),path.curbRamps(),path.branchSideAtStart(),path.branchSideAtEnd(),path.plainPavement(),path.crossingPaintGaps());
        }
        if(room<=reach)return path;
        double blend=Math.min(room,desired);
        var rows=new TreeMap<Double,RoadRibbon.Station>();
        for(var row:path.stations())rows.put(row.length(),row);
        // Keep the intermediate edge linear too. Renormalizing just two unit
        // end frames would bow interpolated dash vertices outside the deck.
        for(double fraction:new double[]{.5,1}){
            double d=end.length()+(start?1:-1)*blend*fraction;
            rows.put(d,path.station(d));
        }
        var stations=new ArrayList<RoadRibbon.Station>(rows.size());
        for(var row:rows.values()){
            double distance=Math.abs(row.length()-end.length());
            if(distance>=blend){stations.add(row);continue;}
            double weight=1-distance/blend;
            stations.add(new RoadRibbon.Station(row.center(),row.rightX()+dx*weight,row.rightZ()+dz*weight,
                    row.length(),row.widthScale(),row.widening(),row.crossGrade()));
        }
        return new RoadRibbon(stations,path.cycleSpans(),path.curbRamps(),path.branchSideAtStart(),path.branchSideAtEnd(),path.plainPavement(),path.crossingPaintGaps());
    }
    private List<RoadGraph.Segment> approachChain(RoadJunctions.Arm arm){
        var first=arm.segment();var node=arm.starts()?first.end():first.start();
        var sections=new ArrayList<RoadGraph.Segment>();sections.add(first);
        var seen=new HashSet<UUID>();seen.add(first.edge().id());double length=arm.ribbon().length();
        while(length<64&&node.curveCut()&&incident(node.id()).size()==2){
            RoadGraph.Segment next=null;
            for(var id:incident(node.id()))if(seen.add(id))next=get(id).segment();
            if(next==null||!next.edge().alignment().equals(first.edge().alignment())||!next.edge().profile().sameBaseAs(first.edge().profile()))break;
            boolean along=next.start().id().equals(node.id());
            if(along!=arm.starts())break;
            sections.add(next);length+=get(next.edge().id()).ribbon().length();node=along?next.end():next.start();
        }
        return sections;
    }
    RoadJunctions.Arm extendApproach(RoadJunctions.Arm arm){
        var sections=approachChain(arm);if(sections.size()==1)return arm;
        if(!arm.starts())Collections.reverse(sections);
        var rows=new ArrayList<RoadRibbon.Station>();double offset=0;
        for(var section:sections){var stations=get(section.edge().id()).ribbon().stations();
            for(var st:stations){if(st.length()==0&&!rows.isEmpty())continue;rows.add(new RoadRibbon.Station(st.center(),st.rightX(),st.rightZ(),st.length()+offset,st.widthScale(),st.widening(),st.crossGrade()));}
            offset+=stations.get(stations.size()-1).length();
        }
        return new RoadJunctions.Arm(arm.segment(),new RoadRibbon(rows),arm.starts(),arm.x(),arm.z());
    }
    private record Passage(double from,double to,double plainFrom,double plainTo,boolean zebra,double landing,List<Integer> landingSides,RoadJunctions.Arm arm,RoadJunctions.Arm branch){}
    private final Map<UUID,Map<UUID,Passage>> passages=new HashMap<>();
    private final Map<UUID,Set<UUID>> crossingSections=new HashMap<>();
    void addLandingBounds(RoadJunctions.Hub hub,Set<RoadEnvelope.Deck> bounds){
        double height=0;
        for(var id:crossingSections.getOrDefault(hub.node().id(),Set.of())){
            var opening=passages.get(id).get(hub.node().id());var geometry=get(id);
            for(int side:opening.landingSides())
                height=Math.max(height,RoadEnvelope.landingBounds(bounds,geometry.ribbon(),geometry.segment().edge().profile(),opening.landing(),side));
        }
        if(height==0)return;
        // The old curb can also extend between the trimmed approach and the edge of the bare road.
        var rise=new Point3(0,height,0);
        for(var face:hub.deck())if(face.strip()==-2)
            bounds.add(new RoadEnvelope.Deck(face.a().add(rise),face.b().add(rise),face.c().add(rise),0,0,height+face.thickness()));
    }
    private RoadRibbon applyPassages(UUID id,RoadGraph.Segment road,RoadRibbon path){
        for(var opening:passages.getOrDefault(id,Map.of()).values()){
            java.util.function.DoublePredicate side=offset->RoadJunctions.onBranchSide(opening.arm(),offset,opening.branch());
            for(int sign:opening.landingSides())path=path.withSidewalkLanding(road.edge().profile(),opening.landing(),sign);
            if(opening.zebra())path=path.withCrossingRange(road.edge().profile(),opening.from(),opening.to(),side);
            path=path.withPlainBusPavement(road.edge().profile(),opening.plainFrom(),opening.plainTo(),side);
        }
        return path;
    }
    private Set<UUID> updatePassages(RoadGraph.Node n,Set<UUID> roads,RoadJunctions.Hub hub){
        var changed=new HashSet<>(roads);var old=crossingSections.remove(n.id());
        if(old!=null)for(var id:old){
            var map=passages.get(id);map.remove(n.id());if(map.isEmpty())passages.remove(id);if(get(id)!=null)changed.add(id);
        }
        if(hub==null||hub.paint().isEmpty())return changed;
        var arms=roads.stream().map(id->RoadJunctions.Arm.at(get(id).segment(),n)).toList();
        var sides=RoadJunctions.sideBranches(n,arms);
        var branch=sides.size()==1?sides.get(0):null;
        var through=JunctionMarkings.throughWalks(arms);
        for(var arm:arms){
            var landingSides=through.values().stream().map(w->w.side(arm.segment().edge().id())).filter(side->side!=0).toList();
            boolean main=!sides.isEmpty()&&!sides.contains(arm);
            double cut=hub.cuts().get(arm.segment().edge().id()),end=JunctionMarkings.crossingEnd(arm.segment(),arm.starts(),cut);
            boolean zebra=!main&&end>cut;
            boolean bus=arm.segment().edge().profile().bands().stream().anyMatch(b->b.kind()==CrossSection.Kind.BUS);
            if(!zebra&&!bus&&landingSides.isEmpty())continue;
            double plainEnd=(main?cut+.225:JunctionMarkings.stopDistance(arm.segment(),arm.starts(),cut))+.225;
            double openingStart=JunctionMarkings.passageStart(cut,end);
            var chain=approachChain(arm);double length=0;
            for(var road:chain)length+=get(road.edge().id()).ribbon().length();
            if(end>length){zebra=false;if(landingSides.isEmpty()&&!bus)continue;}
            double behind=0;
            for(var road:chain){
                var id=road.edge().id();double span=get(id).ribbon().length();
                double from=arm.starts()?openingStart-behind:span+behind-end,to=arm.starts()?end-behind:span+behind-openingStart;
                double plainFrom=arm.starts()?-behind:span+behind-plainEnd,plainTo=arm.starts()?plainEnd-behind:span+behind;
                double landing=arm.starts()?cut-behind:span+behind-cut;
                if(zebra&&from<span+1.5&&to> -1.5||bus&&plainFrom<span&&plainTo>0||!landingSides.isEmpty()&&landing<span+1.5&&landing> -1.5){
                    passages.computeIfAbsent(id,k->new HashMap<>()).put(n.id(),new Passage(from,to,plainFrom,plainTo,zebra,landing,landingSides,arm,branch));
                    crossingSections.computeIfAbsent(n.id(),k->new HashSet<>()).add(id);changed.add(id);
                }
                behind+=span;
            }
        }
        return changed;
    }
    private int mainBranchSide(RoadGraph.Segment road,RoadJunctions.Hub hub){
        if(hub==null||!hub.node().oneSide())return 0;
        var arms=hub.cuts().keySet().stream().map(id->RoadJunctions.Arm.at(get(id).segment(),hub.node())).toList();
        var branch=RoadJunctions.sideBranch(arms);
        if(branch==null||branch.segment().edge().id().equals(road.edge().id()))return 0;
        return RoadJunctions.onBranchSide(RoadJunctions.Arm.at(road,hub.node()),1,branch)?1:-1;
    }
    private void refresh(RoadGraph.Node n,UUID changedAlignment){
        if(installingBatch>0){
            var prior=pendingNodes.get(n.id());
            var alignments=prior==null?new HashSet<UUID>():prior.alignments();
            alignments.add(changedAlignment);pendingNodes.put(n.id(),new PendingNode(n,alignments));return;
        }
        railApproaches.junctionChanged(this,incident(n.id()),changedAlignment,serial);
        refreshNode(n);
        if(!n.curveCut())return;
        for(var id:incident(n.id())){
            var arm=RoadJunctions.Arm.at(get(id).segment(),n);var chain=approachChain(arm);
            var last=chain.get(chain.size()-1);var far=arm.starts()?last.end():last.start();
            if(!far.id().equals(n.id())&&incident(far.id()).size()>=3)refreshNode(far);
        }
    }
    private record NodeRefresh(RoadGraph.Node node,RoadJunctions.Hub previous,boolean compareCuts){}
    private void refreshNode(RoadGraph.Node n){
        refreshApproaches(refreshHub(n));
    }
    private NodeRefresh refreshHub(RoadGraph.Node n){
        var roads=incident.getOrDefault(n.id(),Set.of());
        for(var id:roads){
            var edge=get(id).segment().edge();
            if(Roundabouts.ring(edge.profile()))pendingRingSigns.add(edge.alignment());
        }
        var first=roads.isEmpty()?null:get(roads.iterator().next()).segment().edge();
        boolean internal=first!=null&&first.interchange()!=null&&roads.stream().allMatch(id->InterchangeLayout.same(first,get(id).segment().edge()));
        boolean terminal=internal&&roads.size()>=3&&
            roads.stream().allMatch(id->get(id).segment().edge().interchange().junctionApproach());
        var previous=hubs.get(n.id());
        var form=first==null?null:first.form();
        var signGroup=form!=null&&form.kind()==RoadForm.Kind.CLASSIC_ARM&&roads.size()>=3
                ?classicSignGroups.get(form.group()):null;
        var hub=roads.size()<2||internal&&!terminal?null:RoadJunctions.hub(n,roads.stream().map(id->get(id).segment()).toList(),this::extendApproach,signGroup);
        if(hub==null)hubs.remove(n.id());else hubs.put(n.id(),hub);
        updateSignChunks(n.id(),hub);
        return new NodeRefresh(n,previous,internal&&(terminal||previous!=null));
    }
    private void refreshApproaches(NodeRefresh frame){
        var n=frame.node();var roads=incident(n.id());
        var previous=frame.previous();var hub=hubs.get(n.id());
        var laneAlignments=new HashSet<UUID>();
        for(var id:updatePassages(n,roads,hub)){
            var g=get(id);var s=g.segment();
            var a=hubs.get(s.start().id());var b=hubs.get(s.end().id());
            double l=a==null?0:a.cuts().getOrDefault(id,0d),r=b==null?0:b.cuts().getOrDefault(id,0d);
            trimmed.remove(id);trimmedDecks.remove(id);roadsideCache.remove(id);mouthPaint.remove(id);crossingPaint.remove(id);
            var path=l+r>0&&l+r<g.ribbon().length()?g.ribbon().trim(l,g.ribbon().length()-r):g.ribbon();
            if(a==null)path=joinEnd(path,s,true);
            if(b==null)path=joinEnd(path,s,false);
            var priorSection=path;
            if(sectionKinds.size()>1)path=SectionTransitions.apply(path,s,node->incident(node).stream().map(key->get(key).segment()).toList());
            boolean sectionChanged=path!=priorSection;
            path=applyPassages(id,s,path).withBranchSides(mainBranchSide(s,a),mainBranchSide(s,b));
            if(!s.edge().streetLights().isEmpty()){
                var surveyed=path;
                var lights=s.edge().streetLights().stream().filter(site->StreetLights.supportedMedian(s,surveyed,site)).toList();
                var visible=g.presented().edge().withStreetLights(lights);
                if(visible!=g.presented().edge()){
                    var corrected=Geometry.of(s,new RoadGraph.Segment(s.start(),s.end(),visible));
                    // Keep the index coverage stable if an existing crossing is toggled during an edit.
                    g=new Geometry(s,corrected.presented(),g.ribbon(),g.decks(),g.cells(),g.chunks(),corrected.fixtures(),corrected.fittings(),corrected.fixtureCells());
                    byId.put(id,g);
                }
            }
            if(path!=g.ribbon()&&(s.edge().form()==null||!s.edge().form().classic()&&s.edge().surfaceForm().faces().isEmpty())){
                trimmed.put(id,path);
                var decks=RoadEnvelope.decks(path,s.edge().profile(),s.edge().clearance());
                trimmedDecks.put(id,decks);
                if(sectionChanged||hasAccessJoin(s))g=includeJoinedCoverage(g,decks);
                else g=resetJoinedCoverage(g);
            }else g=resetJoinedCoverage(g);
            vehicleChanged(g.chunks());boundaries.remove(id);for(long chunk:g.chunks())terrainChanged(chunk);
            if(s.edge().interchange()==null&&s.edge().laneConnector())laneAlignments.add(s.edge().alignment());
        }
        var mouthUpdates=new HashSet<UUID>(attachedAt(n.id()));
        for(var id:roads)mouthUpdates.addAll(mouthBranches(get(id).segment()));
        for(var id:mouthUpdates){var branch=get(id);if(branch!=null)laneAlignments.add(branch.segment().edge().alignment());}
        for(var alignment:laneAlignments)refreshLaneAlignment(alignment);
        if(frame.compareCuts())for(var id:roads){
            double before=previous==null?0:previous.cuts().getOrDefault(id,0d);
            double after=hub==null?0:hub.cuts().getOrDefault(id,0d);
            if(before!=after)refreshAssembly(get(id));
        }
        if(installingBatch==0&&!pendingRingSigns.isEmpty())flushRingSigns();
    }
    private Thread geometryThread=Thread.currentThread();
    private record WeatherTile(long stamp,double[] tops){}
    private final Map<Long,WeatherTile> weatherTiles=new LinkedHashMap<>(64,.75f,true){
        protected boolean removeEldestEntry(Map.Entry<Long,WeatherTile> entry){return size()>128;}
    };
    double precipitationSurface(int x,int z){
        var tile=weatherTile(x>>4,z>>4);
        return tile==null?Double.NEGATIVE_INFINITY:tile.tops()[((z&15)<<4)|(x&15)];
    }
    void copyRainTops(int chunkX,int chunkZ,double[] target){
        var tile=weatherTile(chunkX,chunkZ);
        if(tile==null)Arrays.fill(target,Double.NEGATIVE_INFINITY);
        else System.arraycopy(tile.tops(),0,target,0,256);
    }
    /** The exact dependency revision used by the SR rain columns. In particular,
     * an upper road or roof fitting can change a lower road's exposure without
     * changing that lower road's own render inputs. Light alone is not a dependency. */
    long rainStamp(int chunkX,int chunkZ){
        long key=ChunkPos.asLong(chunkX,chunkZ);var ids=in(key);
        return ids.isEmpty()?0:columnStamp(key,ids);
    }
    private WeatherTile weatherTile(int chunkX,int chunkZ){
        // World generation workers can request a height before a chunk is published.
        if(Thread.currentThread()!=geometryThread)return null;
        long key=ChunkPos.asLong(chunkX,chunkZ);
        var ids=in(key);if(ids.isEmpty())return null;
        long stamp=columnStamp(key,ids);var tile=weatherTiles.get(key);
        if(tile==null||tile.stamp()!=stamp){
            var tops=new double[256];Arrays.fill(tops,Double.NEGATIVE_INFINITY);
            int west=chunkX<<4,north=chunkZ<<4;
            var hubs=new HashSet<RoadJunctions.Hub>();
            for(var id:ids){
                for(var face:solid(id))addWeatherFace(tops,west,north,face);
                for(var face:get(id).fittings())addWeatherFace(tops,west,north,face);
                gatherHubs(get(id),hubs);
            }
            for(var hub:hubs)for(var face:hub.deck())addWeatherFace(tops,west,north,face);
            tile=new WeatherTile(stamp,tops);weatherTiles.put(key,tile);
        }
        return tile;
    }
    private static final Point3 RAIN_DIRECTION=new Point3(0,-1,0);
    private static void addWeatherFace(double[] tops,int west,int north,RoadEnvelope.Deck face){
        var a=face.a();var b=face.b();var c=face.c();
        int x0=Math.max(west,(int)Math.ceil(Math.min(a.x(),Math.min(b.x(),c.x()))-.5000001));
        int x1=Math.min(west+15,(int)Math.floor(Math.max(a.x(),Math.max(b.x(),c.x()))-.4999999));
        int z0=Math.max(north,(int)Math.ceil(Math.min(a.z(),Math.min(b.z(),c.z()))-.5000001));
        int z1=Math.min(north+15,(int)Math.floor(Math.max(a.z(),Math.max(b.z(),c.z()))-.4999999));
        double above=Math.max(a.y(),Math.max(b.y(),c.y()))+1;
        for(int z=z0;z<=z1;z++)for(int x=x0;x<=x1;x++){
            double distance=face.ray(new Point3(x+.5,above,z+.5),RAIN_DIRECTION);
            int index=(z-north)*16+x-west;tops[index]=Math.max(tops[index],above-distance);
        }
    }
    private static final class Column {
        final long stamp;
        final int x,z;
        private List<RoadEnvelope.Deck> faces;
        private List<Geometry> pendingBoundaries=List.of();
        private List<net.minecraft.world.phys.shapes.VoxelShape> shapes;
        private double low=Double.POSITIVE_INFINITY,high=Double.NEGATIVE_INFINITY;
        Column(long stamp,int x,int z,Collection<RoadEnvelope.Deck> candidates){
            this.stamp=stamp;this.x=x;this.z=z;
            var local=new ArrayList<RoadEnvelope.Deck>();
            for(var face:candidates){
                var a=face.a();var b=face.b();var c=face.c();
                if(!face.mayCover(x,z,x+1,z+1))continue;
                local.add(face);
                low=Math.min(low,Math.min(a.y(),Math.min(b.y(),c.y()))-Math.max(1./4096,face.thickness()));
                high=Math.max(high,Math.max(a.y(),Math.max(b.y(),c.y())));
            }
            faces=List.copyOf(local);
        }
        void deferBoundary(Geometry road,BoundaryHeight range){
            if(pendingBoundaries.isEmpty())pendingBoundaries=new ArrayList<>();
            pendingBoundaries.add(road);low=Math.min(low,range.low());high=Math.max(high,range.high());
        }
        long stamp(){return stamp;}
        boolean intersectsHeight(double y0,double y1){return y0<=high&&y1>=low;}
        List<net.minecraft.world.phys.shapes.VoxelShape> shapes(){
            if(shapes==null){
                // Flying above or below a road only needs its conservative height range.
                // The first real contact keeps the same 1/8-block sloped collision precision.
                shapes=CollisionColumnRaster.shapes(faces,x,z);faces=List.of();
                low=Double.POSITIVE_INFINITY;high=Double.NEGATIVE_INFINITY;
                for(var shape:shapes){low=Math.min(low,shape.min(Axis.Y));high=Math.max(high,shape.max(Axis.Y));}
            }
            return shapes;
        }
    }
    private record ChunkStamp(long epoch,long value){}
    private final Map<Long,ChunkStamp> columnStamps=new HashMap<>();
    private long columnStamp(long chunk,Set<UUID> ids){
        var cached=columnStamps.get(chunk);long epoch=derivation==null?epoch():serial.get();
        if(cached!=null&&cached.epoch()==epoch)return cached.value();
        long latest=0;for(var id:ids)latest=Math.max(latest,Math.max(stamp(id),observationStamp(get(id))));
        columnStamps.put(chunk,new ChunkStamp(epoch,latest));return latest;
    }
    private final Map<Footprint.Cell,Column> columns=new LinkedHashMap<>(256,.75f,true){
        protected boolean removeEldestEntry(Map.Entry<Footprint.Cell,Column> entry){return size()>4096;}
    };
    private static boolean nearBoundary(Geometry road,Footprint.Cell cell){
        var edge=road.segment().edge();if(edge.structure()==RoadGraph.Structure.ELEVATED)return false;
        double reach=Math.max(edge.leftBoundary().maximumReach(),edge.rightBoundary().maximumReach());
        if(reach<=0)return false;
        int r=(int)Math.ceil(reach)+1;
        if(r>4||road.cells().contains(cell))return true;
        for(int x=cell.x()-r;x<=cell.x()+r;x++)for(int z=cell.z()-r;z<=cell.z()+r;z++)
            if(road.cells().contains(new Footprint.Cell(x,z)))return true;
        return false;
    }
    private record BoundaryHeight(Geometry source,RoadRibbon path,double low,double high){}
    private final Map<UUID,BoundaryHeight> collisionBoundaryHeights=new LinkedHashMap<>(64,.75f,true){
        protected boolean removeEldestEntry(Map.Entry<UUID,BoundaryHeight> entry){return size()>512;}
    };
    private BoundaryHeight boundaryHeight(Geometry road){
        var edge=road.segment().edge();var path=ribbon(edge.id());
        var cached=collisionBoundaryHeights.get(edge.id());
        if(cached!=null&&cached.source()==road&&cached.path()==path)return cached;
        double low=Double.POSITIVE_INFINITY,high=Double.NEGATIVE_INFINITY;
        // Excavated walls and roof contacts can reach above the ordinary roadside
        // survey. Keep their existing eager path rather than guess a smaller range.
        if(edge.structure().tunnel()||!edge.excavation().spans().isEmpty()){
            low=Double.NEGATIVE_INFINITY;high=Double.POSITIVE_INFINITY;
        }else{
            var bands=edge.profile().bands();double half=edge.profile().width()/2;
            double height=Math.max(edge.leftBoundary().maximumHeight(),edge.rightBoundary().maximumHeight());
            for(var station:path.stations()){
                low=Math.min(low,station.center().y());high=Math.max(high,station.center().y());
                for(int side=-1;side<=1;side+=2){
                    double offset=side*half,inside=side*(half-Math.min(.001,half/2));
                    double bare=station.at(offset).y();
                    double lifted=path.band(station,inside).at(offset).y()+(side<0?bands.get(0):bands.get(bands.size()-1)).height();
                    low=Math.min(low,Math.min(bare,lifted));high=Math.max(high,Math.max(bare,lifted));
                }
            }
            // BoundaryMesh only accepts terrain within the authored height limit.
            // Include its contact skin thickness and inclusive survey comparisons.
            low-=height+1./4096;high+=height+1./4096;
        }
        var result=new BoundaryHeight(road,path,low,high);collisionBoundaryHeights.put(edge.id(),result);return result;
    }
    private final DeckColumnIndex.Cache columnDecks=new DeckColumnIndex.Cache();
    private Column column(net.minecraft.world.level.Level level,Footprint.Cell cell,Set<UUID> ids,long stamp){
        var cached=columns.get(cell);if(cached!=null&&cached.stamp()==stamp)return cached;
        var faces=new LinkedHashSet<RoadEnvelope.Deck>();var nearbyHubs=new HashSet<RoadJunctions.Hub>();
        List<Geometry> pending=null;
        for(var id:ids){
            var road=get(id);columnDecks.collect(solid(id),cell.x(),cell.z(),faces);faces.addAll(road.fixtureCells().getOrDefault(cell,List.of()));
            faces.addAll(roadsideCell(id,cell));
            if(nearBoundary(road,cell)){if(pending==null)pending=new ArrayList<>();pending.add(road);}
            gatherHubs(road,nearbyHubs);
        }
        for(var hub:nearbyHubs){
            columnDecks.collect(hub.deck(),cell.x(),cell.z(),faces);
            for(var board:hub.boards())faces.addAll(board.collision());
        }
        var result=new Column(stamp,cell.x(),cell.z(),faces);
        if(pending!=null)for(var road:pending)result.deferBoundary(road,boundaryHeight(road));
        columns.put(cell,result);return result;
    }
    private Column resolveBoundaries(net.minecraft.world.level.Level level,Column column){
        if(column.pendingBoundaries.isEmpty())return column;
        var faces=new LinkedHashSet<>(column.faces);var cell=new Footprint.Cell(column.x,column.z);
        for(var road:column.pendingBoundaries)faces.addAll(boundary(level,road).cells().getOrDefault(cell,List.of()));
        var result=new Column(column.stamp,column.x,column.z,faces);columns.put(cell,result);return result;
    }
    // Package-private diagnostics distinguish a cached broad phase from real raster work.
    int rasterizedCollisionColumns(){int count=0;for(var column:columns.values())if(column.shapes!=null)count++;return count;}

    volatile VehicleCollisionTiles vehicles;
    void initializeVehicles(){
        if(vehicles==null){
            vehicles=new VehicleCollisionTiles();
            vehicles.discover(byChunk.keySet());vehicles.discover(movedSignHubs.keySet());
        }
    }
    private void vehicleChanged(Collection<Long> chunks){if(vehicles!=null)vehicles.changed(chunks);}
    List<net.minecraft.world.phys.shapes.VoxelShape> columnShapes(net.minecraft.world.level.Level level,int x,int z,double y0,double y1){
        long key=ChunkPos.asLong(x>>4,z>>4);var ids=in(key);if(ids.isEmpty())return List.of();
        var local=column(level,new Footprint.Cell(x,z),ids,columnStamp(key,ids));
        if(!local.intersectsHeight(y0,y1))return List.of();
        local=resolveBoundaries(level,local);if(!local.intersectsHeight(y0,y1))return List.of();
        var shapes=local.shapes();return local.intersectsHeight(y0,y1)?shapes:List.of();
    }
    List<net.minecraft.world.phys.shapes.VoxelShape> collisionShapes(net.minecraft.world.level.Level level,net.minecraft.world.phys.AABB box){
        int x0=net.minecraft.util.Mth.floor(box.minX),x1=net.minecraft.util.Mth.floor(box.maxX);
        int z0=net.minecraft.util.Mth.floor(box.minZ),z1=net.minecraft.util.Mth.floor(box.maxZ);
        var result=new ArrayList<net.minecraft.world.phys.shapes.VoxelShape>();
        long count=(1L+(x1>>4)-(x0>>4))*(1L+(z1>>4)-(z0>>4));
        if(count>byChunk.size()+movedSignHubs.size()+4L){
            Set<Long> keys=byChunk.keySet();
            if(!movedSignHubs.isEmpty()){keys=new HashSet<>(keys);keys.addAll(movedSignHubs.keySet());}
            for(long key:keys){
                int cx=ChunkPos.getX(key),cz=ChunkPos.getZ(key);
                if(cx>=(x0>>4)&&cx<=(x1>>4)&&cz>=(z0>>4)&&cz<=(z1>>4))collectShapes(level,box,key,x0,z0,x1,z1,result);
            }
        }else for(int cx=x0>>4;cx<=x1>>4;cx++)for(int cz=z0>>4;cz<=z1>>4;cz++)collectShapes(level,box,ChunkPos.asLong(cx,cz),x0,z0,x1,z1,result);
        return result;
    }
    private void collectShapes(net.minecraft.world.level.Level level,net.minecraft.world.phys.AABB box,long key,int x0,int z0,int x1,int z1,List<net.minecraft.world.phys.shapes.VoxelShape> result){
        var ids=in(key);if(ids.isEmpty())return;
        int cx=ChunkPos.getX(key)*16,cz=ChunkPos.getZ(key)*16;long latest=columnStamp(key,ids);
        for(int x=Math.max(x0,cx);x<=Math.min(x1,cx+15);x++)for(int z=Math.max(z0,cz);z<=Math.min(z1,cz+15);z++){
            var local=column(level,new Footprint.Cell(x,z),ids,latest);if(!local.intersectsHeight(box.minY,box.maxY))continue;
            local=resolveBoundaries(level,local);if(!local.intersectsHeight(box.minY,box.maxY))continue;
            for(var shape:local.shapes())if(intersects(shape,box))result.add(shape);
        }
    }
    // Match AABB.intersects with strict bounds while avoiding a temporary box per candidate.
    private static boolean intersects(VoxelShape shape,AABB box){
        return shape.min(Axis.X)<box.maxX && shape.max(Axis.X)>box.minX
                && shape.min(Axis.Z)<box.maxZ && shape.max(Axis.Z)>box.minZ
                && shape.min(Axis.Y)<box.maxY && shape.max(Axis.Y)>box.minY;
    }
    boolean empty(){return byId.isEmpty();}
    List<Geometry> query(double x0,double z0,double x1,double z1) {
        int left=net.minecraft.util.Mth.floor(x0)>>4, right=net.minecraft.util.Mth.floor(x1)>>4;
        int top=net.minecraft.util.Mth.floor(z0)>>4, bottom=net.minecraft.util.Mth.floor(z1)>>4;
        if ((long)(right-left+1)*(bottom-top+1)>4096) return byId.values().stream().toList();
        var ids=new HashSet<UUID>();
        for(int x=left;x<=right;x++)for(int z=top;z<=bottom;z++)ids.addAll(in(ChunkPos.asLong(x,z)));
        return ids.stream().map(byId::get).toList();
    }
    public void install(RoadGraph.Segment segment){
        if(derivation!=null&&derivation.closed)return;
        var present=get(segment.edge().id());if(present!=null&&present.segment().equals(segment))return;
        if(present!=null&&FixtureEdits.sameRoadShape(present.segment(),segment)){
            replaceFixtures(Geometry.withFixtures(present,segment,segment));return;
        }
        remove(segment.edge().id());add(replay!=null&&segment.edge().interchange()!=null?replay.base(segment):Geometry.of(segment));
    }
    /** Enable replay only on the private stream index, never for construction,
     * previews, persistence or the live client collision snapshot. */
    public void applyClientBatch(Collection<UUID> removed,Collection<RoadGraph.Segment> segments){
        if(replay==null)replay=new InterchangeReplay();
        applyAll(removed,segments);
    }
    private boolean templatePreview;
    void beginTemplatePreview(){templatePreview=true;}
    /** Only the new private template index is populated here. Its topology
     * is complete before resolving any paint shared between host sections. */
    public void installTemplatePreview(Collection<RoadGraph.Segment> segments){
        beginTemplatePreview();
        try{
            installAll(segments);
            var memo=new ContactMemo();
            for(var road:segments){
                if(Thread.currentThread().isInterrupted())throw new java.util.concurrent.CancellationException();
                mouthPaint(road.edge().id(),memo);
            }
        }finally{templatePreview=false;}
    }
    /** A complete preview arrives as one topology update, not many partially built junctions. */
    public void installAll(Collection<RoadGraph.Segment> segments){
        applyAll(List.of(),segments);
    }
    /** A network burst has one final topology; a removal and its neighbours
     * must not each rebuild a partly installed lane mouth. */
    public void applyAll(Collection<UUID> removed,Collection<RoadGraph.Segment> segments){
        installingBatch++;
        try{for(var id:removed)remove(id);for(var segment:segments)install(segment);}
        finally{finishInstallBatch();}
    }
    /** Replace a geometry snapshot without deriving each temporary mouth. */
    void replaceGeometry(Collection<UUID> removed,Collection<Geometry> added){
        installingBatch++;
        try{
            for(var id:removed)remove(id);
            for(var geometry:added){
                var id=geometry.segment().edge().id();var previous=get(id);
                if(geometry.equals(previous))continue;
                // Read-only context can already be installed in the snapshot.
                // Preserve the supplied geometry, but never register its ID twice.
                if(previous!=null)remove(id);
                add(geometry);
            }
        }finally{finishInstallBatch();}
    }
    private void finishInstallBatch(){
        if(--installingBatch==0){
            batchSocketHosts=new HashMap<>();
            try{
                // Keep lane-deck/transfer derivation deferred while all final node
                // frames are refreshed. Shared work-section nodes are visited once.
                installingBatch++;
                try{
                    var nodes=List.copyOf(pendingNodes.values());pendingNodes.clear();
                    // Each surviving road reads both endpoint hubs. Refresh all cuts
                    // first so the far hub cannot refer to an arm removed in this batch.
                    var frames=new ArrayList<NodeRefresh>(nodes.size());
                    for(var pending:nodes){
                        var node=pending.node();
                        for(var alignment:pending.alignments())railApproaches.junctionChanged(this,incident(node.id()),alignment,serial);
                        frames.add(refreshHub(node));
                    }
                    for(var frame:frames){
                        var node=frame.node();
                        refreshApproaches(frame);
                        if(node.curveCut())for(var id:incident(node.id())){
                            var arm=RoadJunctions.Arm.at(get(id).segment(),node);var chain=approachChain(arm);
                            var last=chain.get(chain.size()-1);var far=arm.starts()?last.end():last.start();
                            if(!far.id().equals(node.id())&&incident(far.id()).size()>=3)refreshNode(far);
                        }
                    }
                    var changed=List.copyOf(pendingTransferChanges);pendingTransferChanges.clear();
                    var scanned=new HashSet<UUID>();
                    for(var road:changed)refreshTransferDependents(road,scanned);
                    // Access continuations can refresh the same lane alignment
                    // from several endpoints. Settle their frames now; derive
                    // each affected lane deck once in the final flush below.
                    flushAccessJoins();
                    flushRingSigns();
                }finally{installingBatch--;}
                var affected=new TreeSet<>(pendingLaneDecks);pendingLaneDecks.clear();
                for(var alignment:pendingLaneAlignments)affected.addAll(alignments.getOrDefault(alignment,Set.of()));
                pendingLaneAlignments.clear();
                for(var id:affected)refreshLaneDeck(id);
                var transfers=List.copyOf(pendingTransfers);pendingTransfers.clear();for(var alignment:transfers)refreshTransfers(alignment);
            }finally{batchSocketHosts=null;}
        }
    }
    private static Roadside withFixedFixtures(Roadside previous,List<RoadFixtures.Part> oldFixed,List<RoadFixtures.Part> fixed){
        var old=new HashSet<>(oldFixed);var parts=new ArrayList<>(fixed);
        for(var part:previous.all())if(!old.contains(part))parts.add(part);
        return new Roadside(List.copyOf(parts),previous.contacts(),previous.cells(),previous.paving());
    }
    private static DerivedRoad withFixtureSource(DerivedRoad previous,Geometry next){
        return new DerivedRoad(next,previous.path(),previous.lanes(),previous.opening(),previous.gore(),previous.railWindows(),
                previous.layout(),previous.surface(),withFixedFixtures(previous.roadside(),previous.source().fixtures(),next.fixtures()));
    }
    /** Replace the fixture index while preserving lane clipping, gore plans and bridge surfaces. */
    void replaceFixtures(Geometry next){
        UUID id=next.segment().edge().id();var previous=get(id);
        if(previous==null||!FixtureEdits.sameRoadShape(previous.segment(),next.segment()))throw new IllegalArgumentException("设施更新的道路已变化");
        accessBaseCoverage.remove(id);
        var joined=trimmedDecks.get(id);
        if(joined!=null)next=includeJoinedCoverage(next,joined);
        byId.put(id,next);
        if(!previous.segment().edge().gantries().equals(next.segment().edge().gantries())){
            // A local fixture edit may also add/remove a guide. Keep its topology
            // subscriptions current without invalidating the roads it points to.
            forgetGuide(id);dirtySigns.remove(id);
            if(next.segment().edge().gantries().stream().anyMatch(g->g.kind()==Gantries.Kind.INTERSECTION)){
                signRoads.add(id);var dependencies=new HashSet<UUID>();guided(next.segment(),dependencies);
                signDependencies.put(id,dependencies);
                for(var key:dependencies)upstreamSigns.computeIfAbsent(key,k->new HashSet<>()).add(id);
            }else signRoads.remove(id);
        }
        var chunks=new HashSet<>(previous.chunks());chunks.addAll(next.chunks());
        for(long chunk:chunks){
            if(next.chunks().contains(chunk))byChunk.computeIfAbsent(chunk,k->new HashSet<>()).add(id);
            else {var ids=byChunk.get(chunk);if(ids!=null){ids.remove(id);if(ids.isEmpty())byChunk.remove(chunk);}}
            revisions.put(chunk,serial.incrementAndGet());lightRevisions.putIfAbsent(chunk,0L);columnStamps.remove(chunk);
        }
        vehicleChanged(chunks);
        if(previous.segment().edge().rail().fittings().catenary()!=next.segment().edge().rail().fittings().catenary()){
            roadsideCache.remove(id);
            invalidateRailNeighbors(previous);
            invalidateRailNeighbors(next);
        }
        var roadside=roadsideCache.get(id);
        if(roadside!=null)roadsideCache.put(id,withFixedFixtures(roadside,previous.fixtures(),next.fixtures()));
        if(!previous.segment().start().equals(next.segment().start()))refresh(next.segment().start(),next.segment().edge().alignment());
        if(!previous.segment().end().equals(next.segment().end()))refresh(next.segment().end(),next.segment().edge().alignment());
        if(derivation!=null&&next.segment().edge().interchange()!=null){
            var ready=derivation.published.get(id);
            if(ready!=null&&ready.source()==previous)derivation.published.put(id,withFixtureSource(ready,next));
            // An initial group build already in flight can overlay this pose at publication.
            else if(!derivation.derivingGroup(next))derivation.changed(next,false);
        }
    }
    List<RoadGraph.Segment> continueMarkings(List<RoadGraph.Segment> route){
        if(empty()||route.isEmpty())return route;
        var nearby=new HashSet<RoadGraph.Segment>();
        for(var p:List.of(route.get(0).start().position(),route.get(route.size()-1).end().position()))
            for(var g:query(p.x()-.05,p.z()-.05,p.x()+.05,p.z()+.05))nearby.add(g.segment());
        return RoadJunctions.continueMarkings(route,nearby);
    }
    void checkContacts(List<RoadGraph.Segment> route,LaneJunctions.Choice from,LaneJunctions.Choice to){
        if(route.isEmpty()||empty())return;
        for(boolean arrival:new boolean[]{false,true}){
            var p=arrival?route.get(route.size()-1).end().position():route.get(0).start().position();
            var near=query(p.x()-.05,p.z()-.05,p.x()+.05,p.z()+.05).stream().map(Geometry::segment).toList();
            LaneExitCrossing.check(route,near,node->incident(node).stream().map(id->get(id).segment()).toList(),arrival,arrival?to:from);
        }
    }
    void checkEditedDepartures(EditHistory.Change change){
        var excluded=change.before().stream().map(s->s.edge().id()).collect(java.util.stream.Collectors.toSet());
        var replacements=new HashMap<UUID,List<RoadGraph.Segment>>();
        for(var s:change.after())for(var node:List.of(s.start(),s.end()))replacements.computeIfAbsent(node.id(),k->new ArrayList<>()).add(s);
        for(var s:change.after()){
            var p=s.start().position();var near=new ArrayList<RoadGraph.Segment>();
            for(var g:query(p.x()-.05,p.z()-.05,p.x()+.05,p.z()+.05))if(!excluded.contains(g.segment().edge().id()))near.add(g.segment());
            near.addAll(change.after());
            LaneExitCrossing.check(List.of(s),near,node->{
                var arms=new ArrayList<>(replacements.getOrDefault(node,List.of()));
                for(var id:incident(node))if(!excluded.contains(id))arms.add(get(id).segment());
                return arms;
            });
        }
    }

    Set<UUID> incident(UUID node){return incident.getOrDefault(node,Set.of());}
    Set<Long> trackingChunks(Geometry g){
        // Fixture-only publication may still hold the pre-install geometry.
        // The installed record also owns any native-join coverage extension.
        var installed=get(g.segment().edge().id());if(installed!=null)g=installed;
        var a=movedSignChunks.get(g.segment().start().id());var b=movedSignChunks.get(g.segment().end().id());
        if(a==null&&b==null)return g.chunks();
        var keys=new HashSet<>(g.chunks());if(a!=null)keys.addAll(a);if(b!=null)keys.addAll(b);
        return keys;
    }
    Set<UUID> in(long chunk) {
        var base=byChunk.getOrDefault(chunk,Set.of());var nodes=movedSignHubs.get(chunk);
        if(nodes==null)return base;
        var owners=new HashSet<>(base);for(var node:nodes)owners.addAll(incident(node));return owners;
    }
    Geometry get(UUID id) { return byId.get(id); }
    Set<UUID> mapRoadIds(){return byId.keySet();}
    /** Validation already has the complete proposed topology. Its temporary collision
     * index needs membership only, not renderer, paint, gore or junction installation. */
    void addForValidation(Geometry geometry){
        var id=geometry.segment().edge().id();byId.put(id,geometry);
        for(long chunk:geometry.chunks())byChunk.computeIfAbsent(chunk,key->new HashSet<>()).add(id);
    }
    void add(Geometry geometry) {
        var joined=new HashSet<>(accessJoinDependents(geometry.segment()));
        joined.addAll(sectionDependents(geometry.segment()));
        vehicleChanged(geometry.chunks());
        var id = geometry.segment().edge().id();
        byId.put(id,geometry);
        long kind=sectionKind(geometry.segment());if(kind>=0)sectionKinds.merge(kind,1,Integer::sum);
        if(savedAccessSurface(geometry.segment()))accessHostIds.add(id);
        if(geometry.segment().edge().interchange()!=null)interchangeRoads.computeIfAbsent(geometry.segment().edge().interchange().group(),k->new HashSet<>()).add(id);
        updateClassicSignGroup(geometry.segment(),true);
        railApproaches.changed(geometry.segment().edge(),true,false,serial);
        if(geometry.segment().edge().gantries().stream().anyMatch(g->g.kind()==Gantries.Kind.INTERSECTION))signRoads.add(id);
        signsChanged(geometry);
        alignments.computeIfAbsent(geometry.segment().edge().alignment(),k->new HashSet<>()).add(id);
        for(var n:List.of(geometry.segment().start(),geometry.segment().end()))
            if(n.socket()!=null)socketBranches.computeIfAbsent(n.socket().hostNode(),k->new HashSet<>()).add(id);
        for(var taper:geometry.segment().edge().tapers())taperRoads.computeIfAbsent(taper.id(),k->new HashSet<>()).add(id);
        for (long chunk : geometry.chunks()){
            byChunk.computeIfAbsent(chunk,k -> new HashSet<>()).add(id);
            revisions.put(chunk,serial.incrementAndGet());lightRevisions.putIfAbsent(chunk,0L);
        }
        var endpoints=List.of(geometry.segment().start(),geometry.segment().end());
        for(var n:endpoints)incident.computeIfAbsent(n.id(),k->new HashSet<>()).add(id);
        for(var n:endpoints)refresh(n,geometry.segment().edge().alignment());
        refreshClassicSignHub(geometry.segment());
        invalidateRailNeighbors(geometry);
        refreshAssembly(geometry);
        invalidateAccessGore(geometry);
        if(!geometry.segment().edge().crossings().isEmpty()){
            refreshLaneDeck(id);
            for(var c:geometry.segment().edge().crossings())if(get(c.peer())!=null)refreshLaneDeck(c.peer());
        }
        if(derivation!=null)derivation.changed(geometry,false);
        joined.addAll(accessJoinDependents(geometry.segment()));
        joined.addAll(sectionDependents(geometry.segment()));refreshAccessJoins(joined);
        refreshTransferDependents(geometry.segment());
    }
    private void invalidateRailNeighbors(Geometry changed){
        var rail=changed.segment().edge().rail();
        if(rail.sources().isEmpty()||!rail.fittings().catenary())return;
        for(var node:List.of(changed.segment().start(),changed.segment().end())){
            var p=node.position();double reach=changed.segment().edge().profile().width()/2+1;
            for(var peer:query(p.x()-reach,p.z()-reach,p.x()+reach,p.z()+reach))
                if(peer!=null&&peer.segment().edge().rail().fittings().catenary())roadsideCache.remove(peer.segment().edge().id());
        }
    }
    private void refreshAssembly(Geometry changed){
        if(changed.segment().edge().interchange()==null)return;
        var group=changed.segment().edge().interchange().group();
        if(interchangeGores.containsKey(group))dirtyInterchangeGores.add(group);
        var affected=new HashSet<UUID>();for(long chunk:changed.chunks())affected.addAll(in(chunk));
        for(var id:affected){
            var other=get(id);if(other==null||!InterchangeLayout.same(changed.segment().edge(),other.segment().edge()))continue;
            mouthPaint.remove(id);crossingPaint.remove(id);roadsideCache.remove(id);
            if(other.segment().edge().id().equals(changed.segment().edge().id())||
                InterchangeLayout.suppliesPavement(changed.segment().edge(),other.segment().edge()))refreshLaneDeck(id);
        }
    }
    public void remove(UUID id) {
        var previous=get(id);var joined=new HashSet<UUID>();
        if(previous!=null){joined.addAll(accessJoinDependents(previous.segment()));joined.addAll(sectionDependents(previous.segment()));}
        var g = byId.remove(id);
        if (g == null) return;
        long kind=sectionKind(g.segment());if(kind>=0)sectionKinds.computeIfPresent(kind,(key,count)->count<=1?null:count-1);
        accessHostIds.remove(id);
        accessBaseCoverage.remove(id);
        invalidateAccessGore(g);
        if(g.segment().edge().interchange()!=null){
            var group=g.segment().edge().interchange().group();var members=interchangeRoads.get(group);
            if(members!=null){
                members.remove(id);
                if(members.isEmpty()){interchangeRoads.remove(group);interchangeGores.remove(group);dirtyInterchangeGores.remove(group);}
            }
        }
        updateClassicSignGroup(g.segment(),false);
        invalidateRailNeighbors(g);
        vehicleChanged(g.chunks());if(vehicles!=null)vehicles.removeRoad(id);
        refreshAssembly(g);
        for(var crossing:g.segment().edge().crossings())if(get(crossing.peer())!=null)refreshLaneDeck(crossing.peer());
        signsChanged(g);signRoads.remove(id);
        var alignment=g.segment().edge().alignment();var grouped=alignments.get(alignment);
        if(Roundabouts.ring(g.segment().edge().profile()))pendingRingSigns.add(alignment);
        grouped.remove(id);if(grouped.isEmpty())alignments.remove(alignment);
        railApproaches.changed(g.segment().edge(),false,grouped.isEmpty(),serial);
        laneMasks.remove(id);laneDecks.remove(id);transferMasks.remove(id);mouthPaint.remove(id);crossingPaint.remove(id);roadsideCache.remove(id);
        interchangeMasks.remove(id);goreRevisions.remove(id);
        for(var n:List.of(g.segment().start(),g.segment().end()))if(n.socket()!=null){
            for(var host:incident(n.socket().hostNode())){mouthPaint.remove(host);crossingPaint.remove(host);roadsideCache.remove(host);}
            var ids=socketBranches.get(n.socket().hostNode());if(ids!=null){ids.remove(id);if(ids.isEmpty())socketBranches.remove(n.socket().hostNode());}
        }
        for(var taper:g.segment().edge().tapers()){
            var ids=taperRoads.get(taper.id());ids.remove(id);if(ids.isEmpty())taperRoads.remove(taper.id());
        }
        boundaries.remove(id);invalidBoundaries.remove(id);boundaryRenderRevisions.remove(id);renderSnapshots.remove(id);collisionBoundaryHeights.remove(id);trimmed.remove(id);trimmedDecks.remove(id);
        var endpoints=List.of(g.segment().start(),g.segment().end());
        for(var n:endpoints){var ids=incident.get(n.id());ids.remove(id);if(ids.isEmpty())incident.remove(n.id());}
        for(var n:endpoints)refresh(n,alignment);
        refreshClassicSignHub(g.segment());
        for (long chunk : g.chunks()) {
            var ids = byChunk.get(chunk); ids.remove(id);
            if (ids.isEmpty()){byChunk.remove(chunk);columnStamps.remove(chunk);revisions.remove(chunk);actualBlockRevisions.remove(chunk);lightRevisions.remove(chunk);chunkObservations.remove(chunk);}else terrainChanged(chunk);
        }
        if(derivation!=null)derivation.changed(g,true);
        var affected=new HashSet<>(joined);affected.addAll(accessJoinDependents(g.segment()));refreshAccessJoins(affected);
        refreshTransferDependents(g.segment());
    }
    void validate(Geometry geometry) {
        validate(geometry,Set.of());
    }
    void validate(Geometry geometry,Set<UUID> replacing) { validate(geometry,replacing,topology); }
    interface Report {void problem(UUID object,RoadEnvelope.Violation violation,String label);}
    static final Report REJECT=(id,v,label)->{throw new RoadEnvelope.Conflict(v,label);};
    /** Validate moved fixtures against nearby finished roads without rechecking unchanged pavement. */
    void validateFixtures(Geometry previous,Geometry next){
        var oldSigns=new HashMap<UUID,Gantries.Gantry>();
        for(var sign:previous.presented().edge().gantries())oldSigns.put(sign.id(),sign);
        var moved=new LinkedHashSet<RoadEnvelope.Deck>();
        var assemblies=new ArrayList<RoadEnvelope.Deck>();
        for(var sign:next.presented().edge().gantries())if(!sign.equals(oldSigns.get(sign.id()))){
            double station=Gantries.project(next.ribbon(),sign.anchor());var edge=next.segment().edge();
            boolean elevated=edge.structure()==RoadGraph.Structure.ELEVATED||edge.structure()==RoadGraph.Structure.AUTO
                    &&(edge.supports().raised(station,-1)||edge.supports().raised(station,1));
            var contacts=Gantries.frameParts(sign,next.ribbon(),edge.profile(),elevated).stream().flatMap(part->part.collision().stream()).toList();
            checkFixtures(contacts,assemblies,sign.id(),REJECT);assemblies.addAll(contacts);moved.addAll(contacts);
        }
        var oldContacts=new HashSet<>(previous.fittings());
        for(var contact:next.fittings())if(!oldContacts.contains(contact))moved.add(contact);
        if(moved.isEmpty())return;
        var contacts=List.copyOf(moved);
        var prior=previous.segment();var edge=prior.edge();var wire=edge.rail().fittings();
        boolean wireAdded=!edge.rail().sources().isEmpty()&&!wire.catenary()&&new RoadGraph.Segment(prior.start(),prior.end(),
                edge.withRailFittings(wire.withCatenary(true))).equals(next.segment());
        if(wireAdded){
            // The standard mast is embedded in its own bed's fence by design, just as on a new bed.
            // Authored gantries and fixtures on other roads are still obstacles.
            for(var sign:next.presented().edge().gantries()){
                double station=Gantries.project(next.ribbon(),sign.anchor());
                boolean raised=edge.structure()==RoadGraph.Structure.ELEVATED||edge.structure()==RoadGraph.Structure.AUTO
                        &&(edge.supports().raised(station,-1)||edge.supports().raised(station,1));
                var gantry=Gantries.frameParts(sign,next.ribbon(),edge.profile(),raised).stream().flatMap(part->part.collision().stream()).toList();
                checkFixtures(contacts,gantry,sign.id(),REJECT,next);
            }
        }else{
            var unchanged=next.fittings().stream().filter(part->!moved.contains(part)).toList();
            checkFixtures(contacts,unchanged,next.segment().edge().id(),REJECT,next);
            for(var fixture:contacts)for(var deck:next.decks()){
                var problem=RoadEnvelope.check(fixture,deck);
                if(problem!=null&&RoadEnvelope.aboveSurface(fixture,deck))REJECT.problem(next.segment().edge().id(),problem,"设施 ");
            }
        }
        var cells=new HashSet<Footprint.Cell>();
        for(var contact:contacts)Footprint.visit(new Footprint.Triangle(contact.a(),contact.b(),contact.c()),cells,16384);
        var candidates=new HashSet<UUID>();
        for(var cell:cells)candidates.addAll(in(ChunkPos.asLong(cell.x()>>4,cell.z()>>4)));
        candidates.remove(next.segment().edge().id());
        for(var id:candidates){
            var other=get(id);if(other==null)continue;
            checkFixtures(contacts,other.decks(),id,REJECT,next);checkFixtures(contacts,other.fittings(),id,REJECT,next);
        }
    }
    void validate(Geometry geometry,Set<UUID> replacing,Neighbors near){validate(geometry,replacing,near,REJECT);}
    void validate(Geometry geometry,Set<UUID> replacing,Neighbors near,Report report) {
        validate(geometry,replacing,near,report,g->get(g.segment().edge().id())==g?solid(g.segment().edge().id()):g.decks());
    }
    void validate(Geometry input,Set<UUID> replacing,Neighbors topology,Report report,java.util.function.Function<Geometry,List<RoadEnvelope.Deck>> pavement) {
        validate(input,replacing,report,pavement,new ValidationSession(topology,List.of()));
    }
    void validate(Geometry input,Set<UUID> replacing,Report report,java.util.function.Function<Geometry,List<RoadEnvelope.Deck>> pavement,ValidationSession validation) {
        var geometry=validation.actual(input);
        Neighbors near=validation::at;
        boolean own=validation.checkedOwn.add(geometry.segment().edge().id());
        var localFaces=new BitSet();

        // Approach posts and trusses must clear their own carriageway as well as neighboring roads.
        var assemblies=new ArrayList<RoadEnvelope.Deck>();
        if(own)for(var fixture:geometry.presented().edge().gantries()){
            var pieces=Gantries.frameParts(fixture,geometry.ribbon(),geometry.segment().edge().profile(),geometry.segment().edge().structure()==RoadGraph.Structure.ELEVATED);
            var contacts=pieces.stream().flatMap(piece->piece.collision().stream()).toList();checkFixtures(contacts,List.copyOf(assemblies),fixture.id(),report,null,validation);
            for(var contact:contacts){
                validation.index(geometry.decks()).collect(contact,localFaces);
                for(int i=localFaces.nextSetBit(0);i>=0;i=localFaces.nextSetBit(i+1)){
                    var deck=geometry.decks().get(i);var problem=RoadEnvelope.check(contact,deck);
                    if(problem!=null&&RoadEnvelope.aboveSurface(contact,deck))report.problem(fixture.id(),problem,"龙门架 ");
                }
            }
            assemblies.addAll(contacts);
        }
        var candidates = new HashSet<UUID>();
        for (long chunk : geometry.chunks()) candidates.addAll(in(chunk));
        candidates.removeAll(replacing);
        candidates.removeIf(id->{
            var peer=validation.actual(get(id));
            var a=geometry.segment().edge().form();var b=peer.segment().edge().form();
            if(a!=null&&b!=null&&a.group().equals(b.group())&&a.classic()&&b.classic())return true;
            if(!InterchangeLayout.same(geometry.segment().edge(),peer.segment().edge()))return false;
            checkAdjusted(geometry,peer,report,validation);
            checkFixtures(geometry.fittings(),peer.decks(),id,report,null,validation);checkFixtures(peer.fittings(),geometry.decks(),id,report,null,validation);checkFixtures(geometry.fittings(),peer.fittings(),id,report,null,validation);
            return true;
        });
        var junctionMouths=new HashMap<UUID,RoadJunctions.LocalOverlap>();
        var shared=new HashMap<UUID,Set<Integer>>();var reverseShared=new HashMap<UUID,Set<Integer>>();
        var planes=new HashMap<UUID,Map<RoadEnvelope.Deck,RoadEnvelope.Deck>>();var reversePlanes=new HashMap<UUID,Map<RoadEnvelope.Deck,RoadEnvelope.Deck>>();
        for(UUID id:candidates){
            var other=validation.actual(get(id));
            checkRoadFixtures(geometry,other,id,report,pavement,validation);checkRoadFixtures(other,geometry,id,report,pavement,validation);
            checkFixtures(geometry.fittings(),other.fittings(),id,report,geometry,validation);
            if(geometry.segment().edge().laneConnector()){
                var plane=slowPlane(geometry,other,other.ribbon(),near);planes.put(id,plane);
                shared.put(id,shared(geometry,other,geometry.decks(),SlowCrossings.atMotorPlane(other.decks(),plane),near));
            }
            if(other.segment().edge().laneConnector()){
                var plane=slowPlane(other,geometry,geometry.ribbon(),near);reversePlanes.put(id,plane);
                reverseShared.put(id,shared(other,geometry,other.decks(),SlowCrossings.atMotorPlane(geometry.decks(),plane),near));
            }
        }
        for (int i = 0; i < geometry.decks().size(); i++) {
            if((i&63)==0)LatestPreviewWork.check();
            var face = geometry.decks().get(i);
            if(own&&geometry.segment().edge().interchange()==null){
                validation.index(geometry.decks()).collect(face,localFaces);
                for(int j=localFaces.nextSetBit(0);j>=0&&j<i;j=localFaces.nextSetBit(j+1)){
                    var other=geometry.decks().get(j);var issue=RoadEnvelope.check(face,other);
                    if(issue!=null)report.problem(geometry.segment().edge().id(),issue,"同一路段 ");
                }
            }
            for (UUID id : candidates) {
                var peer=validation.actual(get(id));
                validation.index(peer.decks()).collect(face,localFaces);
                for(int j=localFaces.nextSetBit(0);j>=0;j=localFaces.nextSetBit(j+1)){
                    var other=peer.decks().get(j);
                    // RoadEnvelope.check also conservatively rejects fully separated heights.
                    // Construct an overlap polygon for socket classification only for a real contact.
                    var issue=RoadEnvelope.check(face,other);
                    if(issue!=null){
                        var overlap=RoadEnvelope.overlap(face,other);
                        if(shared.getOrDefault(id,Set.of()).contains(face.strip())&&RoadEnvelope.coplanarOverlap(face,planes.get(id).getOrDefault(other,other)))continue;
                        if(reverseShared.getOrDefault(id,Set.of()).contains(other.strip())&&RoadEnvelope.coplanarOverlap(reversePlanes.get(id).getOrDefault(face,face),other))continue;
                        var known=peer.segment();
                        if(RailCrossings.shared(geometry.segment(),geometry.ribbon(),known,peer.ribbon(),overlap))continue;
                        var mouth=junctionMouths.computeIfAbsent(id,k->RoadJunctions.localOverlap(geometry.segment(),known,geometry.ribbon(),peer.ribbon()));
                        if(!mouth.allows(face,other,overlap))
                            report.problem(id,issue,"相邻路段 ");
                    }
                }
            }
        }
    }
    private static Map<Integer,List<RoadEnvelope.Deck>> referenceStrips(Geometry g){
        var e=g.segment().edge();var piece=e.interchange();var ref=piece.nominal();
        var base=new InterchangeLayout.Piece(piece.group(),piece.style(),piece.order(),piece.name(),ref);
        var nominal=base.ribbon(ref.get(0).point(),ref.get(ref.size()-1).point(),e.profile().width());
        var authored=piece.ribbon(g.segment().start().position(),g.segment().end().position(),e.profile().width()).stations();
        var original=nominal.stations();var rows=new ArrayList<RoadRibbon.Station>();int next=1;
        // Cycle floors and curb openings insert actual stations. Their strip
        // numbers no longer address the authored reference strips. Map each
        // measured station through the corresponding authored knot interval.
        for(var row:g.ribbon().stations()){
            while(next<authored.size()-1&&authored.get(next).length()<row.length())next++;
            var a=authored.get(next-1);var b=authored.get(next);
            double fraction=Math.max(0,Math.min(1,(row.length()-a.length())/Math.max(1e-12,b.length()-a.length())));
            double meter=original.get(next-1).length()+(original.get(next).length()-original.get(next-1).length())*fraction;
            var at=nominal.station(meter);
            rows.add(new RoadRibbon.Station(at.center(),at.rightX(),at.rightZ(),row.length(),at.widthScale(),at.widening(),at.crossGrade()));
        }
        return RoadEnvelope.decks(new RoadRibbon(rows),e.profile(),e.clearance()).stream().collect(java.util.stream.Collectors.groupingBy(RoadEnvelope.Deck::strip));
    }
    private static boolean touchingEnds(Geometry a,int stripA,Geometry b,int stripB){
        var ends=new HashSet<UUID>();
        if(stripA==1)ends.add(a.segment().start().id());
        if(stripA==a.ribbon().stations().size()-1)ends.add(a.segment().end().id());
        return stripB==1&&ends.contains(b.segment().start().id())||stripB==b.ribbon().stations().size()-1&&ends.contains(b.segment().end().id());
    }
    static void checkAdjusted(Geometry first,Geometry second,Report report,ValidationSession validation){
        var a=first.segment().edge().interchange();var b=second.segment().edge().interchange();
        if(a.reference().isEmpty()&&b.reference().isEmpty())return;
        // Resolve the actual connected mouth before comparing authored strips.
        // Saved forms have independent face IDs, and a fitted loop can share
        // a collector endpoint after the slow corridor moves that endpoint.
        var one=first.segment();var two=second.segment();
        boolean joined=one.start().id().equals(two.start().id())||one.start().id().equals(two.end().id())
                ||one.end().id().equals(two.start().id())||one.end().id().equals(two.end().id());
        var junction=joined?RoadJunctions.localOverlap(one,two):null;
        Map<Integer,List<RoadEnvelope.Deck>> left=null,right=null;
        Map<RoadEnvelope.Deck,RoadEnvelope.Deck> plane=Map.of(),reversePlane=Map.of();
        Set<Integer> shared=Set.of(),reverseShared=Set.of();boolean contactsReady=false;
        var candidates=new BitSet();
        for(var f:first.decks()){
            validation.index(second.decks()).collect(f,candidates);
            for(int j=candidates.nextSetBit(0);j>=0;j=candidates.nextSetBit(j+1)){
                var g=second.decks().get(j);
                var issue=RoadEnvelope.check(f,g);if(issue==null)continue;
                if(one.edge().laneConnector()!=two.edge().laneConnector()){
                    issue=one.edge().laneConnector()?InterchangeLandings.check(two,second.ribbon(),g,one,f,issue)
                            :InterchangeLandings.check(one,first.ribbon(),f,two,g,issue);
                    if(issue==null)continue;
                }
                if(first.segment().edge().alignment().equals(second.segment().edge().alignment())&&touchingEnds(first,f.strip(),second,g.strip()))continue;
                if(junction!=null&&RoadEnvelope.coplanarOverlap(f,g)&&junction.allows(f,g,RoadEnvelope.overlap(f,g)))continue;
                if(!contactsReady){
                    Neighbors near=validation::at;
                    if(first.segment().edge().laneConnector()&&TrafficSignals.slowPath(second.segment().edge().profile())){
                        plane=slowPlane(first,second,second.ribbon(),near);
                        shared=shared(first,second,first.decks(),SlowCrossings.atMotorPlane(second.decks(),plane),near);
                    }
                    if(second.segment().edge().laneConnector()&&TrafficSignals.slowPath(first.segment().edge().profile())){
                        reversePlane=slowPlane(second,first,first.ribbon(),near);
                        reverseShared=shared(second,first,second.decks(),SlowCrossings.atMotorPlane(first.decks(),reversePlane),near);
                    }
                    contactsReady=true;
                }
                // A fitted template uses the same recorded slow-mouth ownership
                // as an ordinary ramp. Only its continuous, coplanar contact is
                // shared; a later return or an insufficient underpass still fails.
                if(shared.contains(f.strip())&&RoadEnvelope.coplanarOverlap(f,plane.getOrDefault(g,g)))continue;
                if(reverseShared.contains(g.strip())&&RoadEnvelope.coplanarOverlap(reversePlane.getOrDefault(f,f),g))continue;
                if(left==null){left=validation.reference(first);right=validation.reference(second);}
                // Permit designed merge pavement only at the corresponding original stations.
                boolean merge=false;
                for(var rf:left.getOrDefault(f.strip(),List.of()))for(var rg:right.getOrDefault(g.strip(),List.of()))
                    if(RoadEnvelope.check(rf,rg)!=null){merge=true;break;}
                if(!merge&&a.junctionFill()&&b.junctionFill()&&RoadEnvelope.coplanarOverlap(f,g))continue;
                if(!merge)report.problem(second.segment().edge().id(),issue,a.name()+" / "+b.name()+" ");
            }
        }
    }
    private static List<RoadEnvelope.Deck> fixturePavement(Geometry owner,Geometry road,ValidationSession validation){
        var s=road.segment();var peer=owner.segment();
        for(boolean start:new boolean[]{true,false}){
            var node=start?s.start():s.end();
            boolean otherStart=node.id().equals(peer.start().id());
            if(!otherStart&&!node.id().equals(peer.end().id())||node.socket()!=null
                    ||!joinsStructure(s,start,peer,otherStart)||!fixedEnd(peer,otherStart))continue;
            // During a single-piece preview the new edge need not be indexed yet.
            // An actual junction, side attachment or later crossing gets no exception.
            if(validation.topology.at(node.id()).stream().anyMatch(g->!g.segment().edge().id().equals(s.edge().id())
                    &&!g.segment().edge().id().equals(peer.edge().id())))continue;
            var frame=owner.ribbon().station(otherStart?0:owner.ribbon().length());
            var end=road.ribbon().station(start?0:road.ribbon().length());
            double sign=start==otherStart?-1:1,x=sign*frame.rightX(),z=sign*frame.rightZ();
            if(end.rightX()*x+end.rightZ()*z<=Math.cos(Math.PI/6))continue;
            var path=meetFrame(road.ribbon(),s,start,x,z,null);
            if(path!=road.ribbon())return RoadEnvelope.decks(path,s.edge().profile(),s.edge().clearance());
        }
        return road.decks();
    }
    private static void checkRoadFixtures(Geometry owner,Geometry road,UUID id,Report report,
            java.util.function.Function<Geometry,List<RoadEnvelope.Deck>> pavement,ValidationSession validation){
        var fittings=owner.fittings();
        if(fittings.isEmpty())return;
        var surface=fixturePavement(owner,road,validation);
        if(fittings.stream().noneMatch(d->d.contact()==RoadEnvelope.Contact.SIGNAL_POST)){
            checkFixtures(fittings,surface,id,report,owner,validation);return;
        }
        var posts=new ArrayList<RoadEnvelope.Deck>();var others=new ArrayList<RoadEnvelope.Deck>();
        for(var part:fittings)(part.contact()==RoadEnvelope.Contact.SIGNAL_POST?posts:others).add(part);
        checkFixtures(posts,pavement.apply(road),id,report,owner,validation);checkFixtures(others,surface,id,report,owner,validation);
    }
    private static void checkFixtures(List<RoadEnvelope.Deck> left,List<RoadEnvelope.Deck> right,UUID object,Report report){
        checkFixtures(left,right,object,report,null);
    }
    private static void checkFixtures(List<RoadEnvelope.Deck> left,List<RoadEnvelope.Deck> right,UUID object,Report report,Geometry source){
        checkFixtures(left,right,object,report,source,null);
    }
    private static void checkFixtures(List<RoadEnvelope.Deck> left,List<RoadEnvelope.Deck> right,UUID object,Report report,Geometry source,ValidationSession validation){
        if(left.isEmpty()||right.isEmpty())return;
        var index=validation==null?new ClearanceCandidates(right):validation.index(right);var nearby=new BitSet();
        Map<RoadEnvelope.Deck,String> gantryFaces=null;
        Map<RoadEnvelope.Deck,RoadFixtures.Part> fixtureFaces=null;
        for(var a:left){
            index.collect(a,nearby);
            for(int i=nearby.nextSetBit(0);i>=0;i=nearby.nextSetBit(i+1)){
            var b=right.get(i);
            var conflict=RoadEnvelope.check(a,b);if(conflict==null)continue;
            String label="设施 ";
            if(source!=null){
                if(gantryFaces==null){
                    gantryFaces=new HashMap<>();var edge=source.presented().edge();
                    for(var g:edge.gantries()){
                        var p=Gantries.foot(g,source.ribbon());
                        var detail=String.format(Locale.ROOT,"手动龙门架（%s，锚点 %.1f, %.1f, %.1f，可在设施面板移动架位） ",g.kind().label,p.x(),p.y(),p.z());
                        for(var part:Gantries.frameParts(g,source.ribbon(),edge.profile(),edge.structure()==RoadGraph.Structure.ELEVATED))
                            for(var face:part.collision())gantryFaces.put(face,detail);
                    }
                }
                label=gantryFaces.get(a);
                if(label==null){
                    if(fixtureFaces==null){
                        fixtureFaces=new HashMap<>();
                        for(var part:source.fixtures())if(part.solid())for(var face:part.collision()){
                            fixtureFaces.put(face,part);fixtureFaces.put(face.asPier(),part);
                        }
                    }
                    var part=fixtureFaces.get(a);
                    label=(a.pier()?"自动桥墩 ":"设施 ")+(part==null?"":String.format(Locale.ROOT,"%s/%.2f×%.2f m ",part.surface(),part.width(),part.height()));
                }
            }
            report.problem(object,conflict,label);
            }
        }
    }
}
