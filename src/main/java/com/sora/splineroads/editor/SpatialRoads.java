package com.sora.splineroads.editor;

import com.sora.splineroads.graph.ForceBuild;
import com.sora.splineroads.graph.BoundaryMesh;
import com.sora.splineroads.graph.BridgeDesign;
import com.sora.splineroads.graph.BridgePiers;
import com.sora.splineroads.graph.ClassicSignRoutes;
import com.sora.splineroads.graph.CrossSection;
import com.sora.splineroads.graph.DeckClipIndex;
import com.sora.splineroads.graph.DeckColumnIndex;
import com.sora.splineroads.graph.DrawnAccess;
import com.sora.splineroads.graph.Footprint;
import com.sora.splineroads.graph.Gantries;
import com.sora.splineroads.graph.InterchangeLandings;
import com.sora.splineroads.graph.InterchangeLayout;
import com.sora.splineroads.graph.JunctionFaces;
import com.sora.splineroads.graph.JunctionFurniture;
import com.sora.splineroads.graph.JunctionMarkings;
import com.sora.splineroads.graph.LaneExitCrossing;
import com.sora.splineroads.graph.LaneJunctions;
import com.sora.splineroads.graph.LaneTapers;
import com.sora.splineroads.graph.LaneTransfers;
import com.sora.splineroads.graph.MedianTransitions;
import com.sora.splineroads.graph.PlantingPavement;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RailCrossings;
import com.sora.splineroads.graph.RailFittings;
import com.sora.splineroads.graph.RampGore;
import com.sora.splineroads.graph.RampMouthSurface;
import com.sora.splineroads.graph.RampMouths;
import com.sora.splineroads.graph.RampOptions;
import com.sora.splineroads.graph.RoadCut;
import com.sora.splineroads.graph.RoadEnvelope;
import com.sora.splineroads.graph.RoadFixtures;
import com.sora.splineroads.graph.RoadForm;
import com.sora.splineroads.graph.RoadGraph;
import com.sora.splineroads.graph.RoadJunctions;
import com.sora.splineroads.graph.RoadPaint;
import com.sora.splineroads.graph.RoadRibbon;
import com.sora.splineroads.graph.RoundaboutSigns;
import com.sora.splineroads.graph.RoundaboutWalks;
import com.sora.splineroads.graph.Roundabouts;
import com.sora.splineroads.graph.SectionTransitions;
import com.sora.splineroads.graph.SlipRefuges;
import com.sora.splineroads.graph.SlowCrossings;
import com.sora.splineroads.graph.StreetLights;
import com.sora.splineroads.graph.Streetscape;
import com.sora.splineroads.graph.TrafficSignals;
import com.sora.splineroads.graph.TunnelRoofContact;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.DoublePredicate;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction.Axis;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class SpatialRoads implements AutoCloseable {
   private Map<UUID, SpatialRoads.ClientRoad> clientRoads;
   private Map<UUID, SpatialRoads.DerivedRoad> clientPrepared;
   private Map<UUID, SpatialRoads.ClientRoad> lastClientRoads = Map.of();
   private SpatialRoads.InterchangeReplay replay;
   private SpatialRoads.ClientTopology clientTopology;
   private Set<Long> clientDirtyChunks = Set.of();
   private Set<Long> clientRemovedChunks = Set.of();
   private Set<UUID> clientRemovedRoads = Set.of();
   private final Set<UUID> signRoads = new TreeSet<>();
   private final Set<UUID> dirtySigns = new TreeSet<>();
   private final Map<UUID, Set<UUID>> signDependencies = new HashMap<>();
   private final Map<UUID, Set<UUID>> upstreamSigns = new HashMap<>();
   private boolean installingGuide;
   private final Map<UUID, Set<UUID>> incident = new HashMap<>();
   private final Set<UUID> accessHostIds = new HashSet<>();
   private final Map<UUID, Set<UUID>> alignments = new HashMap<>();
   private final Map<UUID, Set<UUID>> interchangeRoads = new HashMap<>();
   private final Map<UUID, RampGore.Layout> interchangeGores = new HashMap<>();
   private final Set<UUID> dirtyInterchangeGores = new HashSet<>();
   private final SpatialRoads.DerivationQueue derivation;
   private final Map<UUID, List<RoadEnvelope.Deck>> interchangeMasks = new HashMap<>();
   private final Map<UUID, Long> goreRevisions = new HashMap<>();
   private final Map<UUID, RampGore.Layout> accessGores = new HashMap<>();
   private final RailApproachIndex railApproaches = new RailApproachIndex();
   private final SpatialRoads.Neighbors topology = new SpatialRoads.Neighbors() {
      @Override
      public List<SpatialRoads.Geometry> at(UUID node) {
         return SpatialRoads.this.neighbors(node);
      }

      @Override
      public List<SpatialRoads.Geometry> attached(UUID node) {
         return SpatialRoads.this.attachedAt(node).stream().map(SpatialRoads.this::get).filter(Objects::nonNull).toList();
      }

      @Override
      public boolean transfers(UUID alignment) {
         return SpatialRoads.this.transferHostAlignments.contains(alignment);
      }
   };
   private final Map<UUID, Set<UUID>> socketBranches = new HashMap<>();
   private final Map<UUID, Map<Integer, List<RoadEnvelope.Deck>>> laneMasks = new HashMap<>();
   private final Map<UUID, List<RoadEnvelope.Deck>> laneDecks = new HashMap<>();
   private final Map<UUID, List<RoadEnvelope.Deck>> transferMasks = new HashMap<>();
   private final Set<UUID> transferHostAlignments = new HashSet<>();
   private final Set<UUID> transferBranchAlignments = new HashSet<>();
   private final Set<UUID> pendingTransfers = new HashSet<>();
   private final List<RoadGraph.Segment> pendingTransferChanges = new ArrayList<>();
   private int installingBatch;
   private final Map<UUID, SpatialRoads.PendingNode> pendingNodes = new LinkedHashMap<>();
   private final Set<UUID> pendingLaneDecks = new TreeSet<>();
   private final Set<UUID> pendingLaneAlignments = new HashSet<>();
   private Map<UUID, Boolean> batchSocketHosts;
   private final Map<UUID, SpatialRoads.Roadside> roadsideCache = new HashMap<>();
   private final Map<UUID, List<RoadEnvelope.Deck>> mouthPaint = new HashMap<>();
   private final Map<UUID, SpatialRoads.Crossing> crossingPaint = new HashMap<>();
   private final Map<UUID, Set<UUID>> taperRoads = new HashMap<>();
   private final Map<UUID, RoadJunctions.Hub> hubs = new HashMap<>();
   private final Map<UUID, ClassicSignRoutes.Group> classicSignGroups = new HashMap<>();
   private final Map<UUID, RoadRibbon> trimmed = new HashMap<>();
   private final Map<UUID, List<RoadEnvelope.Deck>> trimmedDecks = new HashMap<>();
   private final Map<Long, Set<UUID>> byChunk = new HashMap<>();
   private final Map<UUID, SpatialRoads.Geometry> byId = new HashMap<>();
   private final ConcurrentMap<Long, Long> revisions = new ConcurrentHashMap<>();
   private ConcurrentMap<Long, Long> actualBlockRevisions = new ConcurrentHashMap<>();
   private ConcurrentMap<Long, Long> lightRevisions = new ConcurrentHashMap<>();
   private ConcurrentMap<Long, Long> chunkObservations = new ConcurrentHashMap<>();
   private Map<UUID, WorldBoundary.Mesh> boundaries = new HashMap<>();
   private Set<UUID> invalidBoundaries = new HashSet<>();
   private Map<UUID, Long> boundaryRenderRevisions = new HashMap<>();
   private Map<UUID, Long> boundaryClientRevisions = new HashMap<>();
   private Map<UUID, SpatialRoads.RenderSnapshot> renderSnapshots = new HashMap<>();
   private AtomicLong serial = new AtomicLong();
   private final Map<UUID, Set<Long>> movedSignChunks = new HashMap<>();
   private final Map<Long, Set<UUID>> movedSignHubs = new HashMap<>();
   private final Set<UUID> pendingRingSigns = new LinkedHashSet<>();
   private final Map<Long, Integer> sectionKinds = new HashMap<>();
   private final Set<UUID> pendingAccessJoins = new HashSet<>();
   private final Map<UUID, SpatialRoads.Coverage> accessBaseCoverage = new HashMap<>();
   private final Map<UUID, Map<UUID, SpatialRoads.Passage>> passages = new HashMap<>();
   private final Map<UUID, Set<UUID>> crossingSections = new HashMap<>();
   private Thread geometryThread = Thread.currentThread();
   private final Map<Long, SpatialRoads.WeatherTile> weatherTiles = new LinkedHashMap<Long, SpatialRoads.WeatherTile>(64, 0.75F, true) {
      @Override
      protected boolean removeEldestEntry(Entry<Long, SpatialRoads.WeatherTile> entry) {
         return this.size() > 128;
      }
   };
   private static final Point3 RAIN_DIRECTION = new Point3(0.0, -1.0, 0.0);
   private final Map<Long, SpatialRoads.ChunkStamp> columnStamps = new HashMap<>();
   private final Map<Footprint.Cell, SpatialRoads.Column> columns = new LinkedHashMap<Footprint.Cell, SpatialRoads.Column>(256, 0.75F, true) {
      @Override
      protected boolean removeEldestEntry(Entry<Footprint.Cell, SpatialRoads.Column> entry) {
         return this.size() > 4096;
      }
   };
   private final Map<UUID, SpatialRoads.BoundaryHeight> collisionBoundaryHeights = new LinkedHashMap<UUID, SpatialRoads.BoundaryHeight>(64, 0.75F, true) {
      @Override
      protected boolean removeEldestEntry(Entry<UUID, SpatialRoads.BoundaryHeight> entry) {
         return this.size() > 512;
      }
   };
   private final DeckColumnIndex.Cache columnDecks = new DeckColumnIndex.Cache();
   volatile VehicleCollisionTiles vehicles;
   private boolean templatePreview;
   static final SpatialRoads.Report REJECT = (id, v, label) -> {
      if (!ForceBuild.enabled()) throw new RoadEnvelope.Conflict(v, label);
   };

   public SpatialRoads() {
      this(false);
   }

   public SpatialRoads(boolean clientAsync) {
      this.derivation = clientAsync ? new SpatialRoads.DerivationQueue() : null;
   }

   SpatialRoads(Executor executor) {
      this.derivation = new SpatialRoads.DerivationQueue(executor);
   }

   private static <K, V> void copySets(Map<K, Set<V>> source, Map<K, Set<V>> destination) {
      source.forEach((key, values) -> destination.put((K)key, new HashSet<>(values)));
   }

   SpatialRoads planningCopy() {
      SpatialRoads copy = new SpatialRoads();
      copy.byId.putAll(this.byId);
      copy.accessHostIds.addAll(this.accessHostIds);
      copy.sectionKinds.putAll(this.sectionKinds);
      copy.accessBaseCoverage.putAll(this.accessBaseCoverage);
      copySets(this.byChunk, copy.byChunk);
      copySets(this.incident, copy.incident);
      copySets(this.alignments, copy.alignments);
      copySets(this.interchangeRoads, copy.interchangeRoads);
      copySets(this.socketBranches, copy.socketBranches);
      copySets(this.taperRoads, copy.taperRoads);
      copySets(this.upstreamSigns, copy.upstreamSigns);
      copySets(this.signDependencies, copy.signDependencies);
      copy.signRoads.addAll(this.signRoads);
      copy.dirtySigns.addAll(this.dirtySigns);
      copySets(this.movedSignHubs, copy.movedSignHubs);
      copySets(this.movedSignChunks, copy.movedSignChunks);
      copySets(this.crossingSections, copy.crossingSections);
      this.passages.forEach((id, byNode) -> copy.passages.put(id, new HashMap<>((Map<? extends UUID, ? extends SpatialRoads.Passage>)byNode)));

      for (ClassicSignRoutes.Group group : this.classicSignGroups.values()) {
         for (RoadGraph.Segment section : group.sections()) {
            copy.updateClassicSignGroup(section, true);
         }
      }

      copy.railApproaches.copyFrom(this.railApproaches);
      copy.hubs.putAll(this.hubs);
      copy.trimmed.putAll(this.trimmed);
      copy.trimmedDecks.putAll(this.trimmedDecks);
      copy.laneMasks.putAll(this.laneMasks);
      copy.laneDecks.putAll(this.laneDecks);
      copy.transferMasks.putAll(this.transferMasks);
      copy.transferHostAlignments.addAll(this.transferHostAlignments);
      copy.transferBranchAlignments.addAll(this.transferBranchAlignments);
      copy.revisions.putAll(this.revisions);
      copy.actualBlockRevisions.putAll(this.actualBlockRevisions);
      copy.lightRevisions.putAll(this.lightRevisions);
      copy.chunkObservations.putAll(this.chunkObservations);
      copy.goreRevisions.putAll(this.goreRevisions);
      copy.serial.set(this.serial.get());
      return copy;
   }

   public Map<UUID, SpatialRoads.ClientRoad> clientRoads() {
      return this.clientRoads == null ? Map.of() : this.clientRoads;
   }

   public SpatialRoads.ClientTopology clientTopology() {
      return this.clientTopology;
   }

   public SpatialRoads prepareClientSnapshot(BooleanSupplier cancelled) {
      return this.prepareClientSnapshot(cancelled, null);
   }

   public SpatialRoads prepareClientSnapshot(BooleanSupplier cancelled, SpatialRoads.ClientTopology prior) {
      this.prepareGores();
      List<UUID> ids = List.copyOf(this.byId.keySet());

      for (UUID id : ids) {
         if (cancelled.getAsBoolean()) {
            throw new CancellationException();
         }

         this.goreMasks(id);
      }

      HashMap<UUID, SpatialRoads.ClientRoad> roads = new HashMap<>();
      HashMap<UUID, SpatialRoads.DerivedRoad> prepared = new HashMap<>();

      for (UUID id : ids) {
         if (cancelled.getAsBoolean()) {
            throw new CancellationException();
         }

         SpatialRoads.Geometry g = this.get(id);
         RoadRibbon path = this.ribbon(id);
         Map<Integer, List<RoadEnvelope.Deck>> lanes = this.laneMasks(id);
         List<RoadEnvelope.Deck> opening = this.mouthPaint(id);
         List<RoadEnvelope.Deck> gore = this.goreMasks(id);
         RailCrossings.Approaches approaches = this.railApproaches(g.segment(), path);
         SpatialRoads.ClientRoad active = this.lastClientRoads.get(id);
         SpatialRoads.ClientRoad old = active == null && this.replay != null ? this.replay.previous(id) : active;
         boolean samePaint = old != null
            && old.segment().equals(g.segment())
            && old.full().equals(g.ribbon())
            && old.path().equals(path)
            && old.approaches().equals(approaches);
         List<RoadPaint.Strip> paint = samePaint ? old.paint() : RoadPaint.strips(g.segment(), g.ribbon(), path, approaches.windows());
         SpatialRoads.Roadside side = this.roadside(id);
         boolean sameMouth = samePaint
            && old.paving().equals(side.paving())
            && old.lanes().equals(lanes)
            && old.opening().equals(opening)
            && old.gore().equals(gore);
         JunctionFaces surface = sameMouth
            ? old.surface()
            : (
               lanes.isEmpty() && opening.isEmpty() && gore.isEmpty()
                  ? null
                  : new JunctionFaces(path, g.segment().edge().profile(), paint, lanes, opening, gore, side.paving())
            );
         List<SlowCrossings.Mark> crossings = this.slowCrossings(id);
         List<RoadEnvelope.Deck> decks = this.solid(id);
         boolean unchanged = active != null && sameMouth && old.fixtures().equals(side.all()) && old.crossings().equals(crossings) && old.decks().equals(decks);
         SpatialRoads.ClientRoad road = unchanged
            ? old
            : new SpatialRoads.ClientRoad(
               g.segment(),
               g.ribbon(),
               path,
               decks,
               lanes,
               opening,
               gore,
               surface,
               side.all(),
               crossings,
               paint,
               approaches,
               side.paving(),
               this.serial.incrementAndGet()
            );
         roads.put(id, road);
         if (this.replay != null && road.segment().edge().interchange() != null) {
            this.replay.clipped(road);
         }

         prepared.put(
            id,
            new SpatialRoads.DerivedRoad(
               g, road.path(), road.lanes(), road.opening(), road.gore(), approaches.windows(), this.goreLayout(id), road.surface(), side
            )
         );
      }

      if (cancelled.getAsBoolean()) {
         throw new CancellationException();
      } else {
         SpatialRoads copy = this.planningCopy();
         copy.serial = this.serial;
         copy.clientRoads = Map.copyOf(roads);
         copy.clientPrepared = Map.copyOf(prepared);
         copy.crossingPaint.putAll(this.crossingPaint);
         copy.mouthPaint.putAll(this.mouthPaint);
         HashMap<UUID, Set<Long>> tracking = new HashMap<>();

         for (UUID id : ids) {
            tracking.put(id, Set.copyOf(this.trackingChunks(this.get(id))));
         }

         HashSet<Long> chunks = new HashSet<>(this.byChunk.keySet());
         chunks.addAll(this.movedSignHubs.keySet());
         copy.clientTopology = new SpatialRoads.ClientTopology(copy.clientRoads, Map.copyOf(tracking), Map.copyOf(this.hubs), Set.copyOf(chunks));
         HashSet<Long> dirty = new HashSet<>();
         HashSet<UUID> removed = new HashSet<>();
         HashSet<Long> goneChunks = new HashSet<>();
         if (prior == null) {
            dirty.addAll(chunks);
         } else {
            HashSet<UUID> all = new HashSet<>(prior.roads().keySet());
            all.addAll(ids);

            for (UUID id : all) {
               SpatialRoads.ClientRoad old = prior.roads().get(id);
               SpatialRoads.ClientRoad next = roads.get(id);
               Set<Long> oldChunks = prior.tracking().getOrDefault(id, Set.of());
               Set<Long> nextChunks = tracking.getOrDefault(id, Set.of());
               if (old != next || !oldChunks.equals(nextChunks)) {
                  dirty.addAll(oldChunks);
                  dirty.addAll(nextChunks);
               }

               if (next == null) {
                  removed.add(id);
               }
            }

            HashSet<UUID> nodes = new HashSet<>(prior.hubs().keySet());
            nodes.addAll(this.hubs.keySet());

            for (UUID id : nodes) {
               if (!Objects.equals(prior.hubs().get(id), this.hubs.get(id))) {
                  RoadJunctions.Hub oldx = prior.hubs().get(id);
                  RoadJunctions.Hub nextx = this.hubs.get(id);
                  if (oldx != null) {
                     for (UUID owner : oldx.cuts().keySet()) {
                        dirty.addAll(prior.tracking().getOrDefault(owner, Set.of()));
                     }
                  }

                  if (nextx != null) {
                     for (UUID owner : nextx.cuts().keySet()) {
                        dirty.addAll(tracking.getOrDefault(owner, Set.of()));
                     }
                  }
               }
            }

            goneChunks.addAll(prior.chunks());
            goneChunks.removeAll(chunks);
         }

         copy.clientDirtyChunks = Set.copyOf(dirty);
         copy.clientRemovedRoads = Set.copyOf(removed);
         copy.clientRemovedChunks = Set.copyOf(goneChunks);
         this.lastClientRoads = copy.clientRoads;
         return copy;
      }
   }

   void adoptClient(SpatialRoads previous) {
      this.geometryThread = Thread.currentThread();
      if (previous != null) {
         this.actualBlockRevisions = previous.actualBlockRevisions;
         this.lightRevisions = previous.lightRevisions;
         this.chunkObservations = previous.chunkObservations;
         this.boundaries = previous.boundaries;
         this.boundaryRenderRevisions = previous.boundaryRenderRevisions;
         this.invalidBoundaries = previous.invalidBoundaries;
         this.boundaryClientRevisions = previous.boundaryClientRevisions;
         this.renderSnapshots = previous.renderSnapshots;

         for (UUID id : this.clientRemovedRoads) {
            this.boundaries.remove(id);
            this.invalidBoundaries.remove(id);
            this.boundaryRenderRevisions.remove(id);
            this.boundaryClientRevisions.remove(id);
            this.renderSnapshots.remove(id);
         }

         for (long chunk : this.clientRemovedChunks) {
            this.actualBlockRevisions.remove(chunk);
            this.lightRevisions.remove(chunk);
            this.chunkObservations.remove(chunk);
         }

         this.vehicles = previous.vehicles;
         if (this.vehicles != null) {
            for (UUID id : this.clientRemovedRoads) {
               this.vehicles.removeRoad(id);
            }

            this.vehicles.changed(this.clientDirtyChunks);
         }
      }
   }

   private void signsChanged(SpatialRoads.Geometry geometry) {
      if (!this.installingGuide) {
         RoadGraph.Segment s = geometry.segment();
         UUID id = s.edge().id();
         if (this.signRoads.contains(id) || this.signDependencies.containsKey(id)) {
            this.dirtySigns.add(id);
         }

         if (!this.signRoads.isEmpty()) {
            this.dirtySigns.addAll(this.upstreamSigns.getOrDefault(id, Set.of()));

            for (RoadGraph.Node n : List.of(s.start(), s.end())) {
               this.dirtySigns.addAll(this.upstreamSigns.getOrDefault(n.id(), Set.of()));
               if (n.socket() != null) {
                  this.dirtySigns.addAll(this.upstreamSigns.getOrDefault(n.socket().hostNode(), Set.of()));
               }
            }

            for (long chunk : geometry.chunks()) {
               for (UUID nearby : this.in(chunk)) {
                  if (this.signRoads.contains(nearby)) {
                     this.dirtySigns.add(nearby);
                  }
               }
            }
         }
      }
   }

   private void forgetGuide(UUID id) {
      Set<UUID> old = this.signDependencies.remove(id);
      if (old != null) {
         for (UUID key : old) {
            Set<UUID> owners = this.upstreamSigns.get(key);
            owners.remove(id);
            if (owners.isEmpty()) {
               this.upstreamSigns.remove(key);
            }
         }
      }
   }

   RoadGraph.Segment guided(RoadGraph.Segment s) {
      return this.guided(s, new HashSet<>());
   }

   private RoadGraph.Segment guided(RoadGraph.Segment s, Set<UUID> dependencies) {
      List<Gantries.Gantry> values = s.edge().gantries();
      if (values.stream().noneMatch(gx -> gx.kind() == Gantries.Kind.INTERSECTION)) {
         return s;
      } else {
         ArrayList<Gantries.Gantry> fixtures = new ArrayList<>();

         for (Gantries.Gantry g : values) {
            fixtures.add(g.kind() == Gantries.Kind.INTERSECTION ? RoadGuides.ahead(this, s, g, dependencies) : g);
         }

         RoadGraph.Edge edge = s.edge().withGantries(fixtures);
         return edge == s.edge() ? s : new RoadGraph.Segment(s.start(), s.end(), edge);
      }
   }

   private static int fixtureSlot(List<Gantries.Gantry> fixtures, UUID id) {
      for (int i = 0; i < fixtures.size(); i++) {
         if (fixtures.get(i).id().equals(id)) {
            return i;
         }
      }

      return -1;
   }

   List<SpatialRoads.Geometry> refreshGuides() {
      ArrayList<SpatialRoads.Geometry> changed = new ArrayList<>();
      List<UUID> pending = List.copyOf(this.dirtySigns);
      this.dirtySigns.clear();

      for (UUID id : pending) {
         this.forgetGuide(id);
         SpatialRoads.Geometry current = this.get(id);
         if (current != null && this.signRoads.contains(id)) {
            RoadGraph.Segment s = current.segment();
            HashSet<UUID> deps = new HashSet<>();
            RoadGraph.Segment desired = this.guided(s, deps);
            this.signDependencies.put(id, deps);

            for (UUID key : deps) {
               this.upstreamSigns.computeIfAbsent(key, k -> new HashSet<>()).add(id);
            }

            if (!desired.equals(current.presented())) {
               SpatialRoads.Geometry next = SpatialRoads.Geometry.of(s);
               ArrayList<Gantries.Gantry> fixtures = new ArrayList<>(s.edge().gantries());

               for (Gantries.Gantry board : desired.edge().gantries()) {
                  if (board.branches() != 0) {
                     int i = fixtureSlot(fixtures, board.id());
                     Gantries.Gantry previous = i < 0 ? null : fixtures.get(i);
                     if (i < 0) {
                        fixtures.add(board);
                     } else {
                        fixtures.set(i, board);
                     }

                     SpatialRoads.Geometry candidate = SpatialRoads.Geometry.of(s, new RoadGraph.Segment(s.start(), s.end(), s.edge().withGantries(fixtures)));

                     try {
                        this.validate(candidate, Set.of(id));
                        next = candidate;
                     } catch (IllegalArgumentException var21) {
                        if (i < 0) {
                           fixtures.remove(fixtures.size() - 1);
                        } else {
                           fixtures.set(i, previous);
                        }
                     }
                  }
               }

               if (!next.presented().equals(current.presented())) {
                  this.installingGuide = true;

                  try {
                     this.remove(id);
                     this.add(next);
                  } finally {
                     this.installingGuide = false;
                  }

                  changed.add(next);
               }
            }
         }
      }

      return changed;
   }

   public boolean derivedClient(UUID id) {
      if (this.clientPrepared != null) {
         return this.clientPrepared.containsKey(id);
      } else {
         SpatialRoads.Geometry g = this.get(id);
         return this.derivation != null && !this.derivation.closed && g != null && g.segment().edge().interchange() != null;
      }
   }

   private SpatialRoads.DerivedRoad readyClient(UUID id) {
      return this.clientPrepared != null ? this.clientPrepared.get(id) : (this.derivation == null ? null : this.derivation.ready(id));
   }

   public JunctionFaces preparedSurface(UUID id) {
      SpatialRoads.DerivedRoad ready = this.readyClient(id);
      return ready == null ? null : ready.surface();
   }

   boolean deriving() {
      return this.derivation != null && (this.derivation.running != null || !this.derivation.pending.isEmpty());
   }

   long derivedBuildNanos() {
      return this.derivation == null ? 0L : this.derivation.buildNanos;
   }

   long derivedAccepted() {
      return this.derivation == null ? 0L : this.derivation.accepted;
   }

   long derivedDiscarded() {
      return this.derivation == null ? 0L : this.derivation.discarded;
   }

   int derivedBacklog() {
      return this.derivation == null ? 0 : this.derivation.pending.size() + (this.derivation.running == null ? 0 : 1);
   }

   @Override
   public void close() {
      if (this.derivation != null) {
         this.derivation.close();
      }
   }

   private SpatialRoads derivationCopy(List<UUID> members) {
      HashSet<UUID> ids = new HashSet<>(members);

      for (UUID id : members) {
         SpatialRoads.Geometry g = this.get(id);
         if (g != null) {
            ids.addAll(this.alignments.getOrDefault(g.segment().edge().alignment(), Set.of()));

            for (long chunk : g.chunks()) {
               ids.addAll(this.in(chunk));
            }

            for (RoadGraph.Node node : List.of(g.segment().start(), g.segment().end())) {
               ids.addAll(this.incident(node.id()));
               ids.addAll(this.attachedAt(node.id()));
               if (node.socket() != null) {
                  ids.addAll(this.incident(node.socket().hostNode()));
               }
            }
         }
      }

      SpatialRoads copy = new SpatialRoads();

      for (UUID idx : ids) {
         SpatialRoads.Geometry g = this.get(idx);
         if (g != null) {
            copy.byId.put(idx, g);
            RoadGraph.Segment s = g.segment();
            RoadGraph.Edge e = s.edge();
            if (savedAccessSurface(s)) {
               copy.accessHostIds.add(idx);
            }

            if (this.accessBaseCoverage.containsKey(idx)) {
               copy.accessBaseCoverage.put(idx, this.accessBaseCoverage.get(idx));
            }

            copy.railApproaches.changed(e, true, false, copy.serial);

            for (long chunk : g.chunks()) {
               copy.byChunk.computeIfAbsent(chunk, k -> new HashSet<>()).add(idx);
            }

            copy.alignments.computeIfAbsent(e.alignment(), k -> new HashSet<>()).add(idx);
            if (e.interchange() != null) {
               copy.interchangeRoads.computeIfAbsent(e.interchange().group(), k -> new HashSet<>()).add(idx);
            }

            for (RoadGraph.Node nodex : List.of(s.start(), s.end())) {
               copy.incident.computeIfAbsent(nodex.id(), k -> new HashSet<>()).add(idx);
               if (nodex.socket() != null) {
                  copy.socketBranches.computeIfAbsent(nodex.socket().hostNode(), k -> new HashSet<>()).add(idx);
               }

               RoadJunctions.Hub hub = this.hubs.get(nodex.id());
               if (hub != null) {
                  copy.hubs.put(nodex.id(), hub);
               }
            }

            if (this.trimmed.containsKey(idx)) {
               copy.trimmed.put(idx, this.trimmed.get(idx));
            }

            if (this.trimmedDecks.containsKey(idx)) {
               copy.trimmedDecks.put(idx, this.trimmedDecks.get(idx));
            }

            if (this.laneMasks.containsKey(idx)) {
               copy.laneMasks.put(idx, this.laneMasks.get(idx));
            }

            if (this.laneDecks.containsKey(idx)) {
               copy.laneDecks.put(idx, this.laneDecks.get(idx));
            }

            if (this.transferMasks.containsKey(idx)) {
               copy.transferMasks.put(idx, this.transferMasks.get(idx));
            }

            if (this.transferHostAlignments.contains(g.segment().edge().alignment())) {
               copy.transferHostAlignments.add(g.segment().edge().alignment());
            }

            if (this.transferBranchAlignments.contains(g.segment().edge().alignment())) {
               copy.transferBranchAlignments.add(g.segment().edge().alignment());
            }

            if (this.passages.containsKey(idx)) {
               copy.passages.put(idx, new HashMap<>(this.passages.get(idx)));
            }
         }
      }

      return copy;
   }

   private static SpatialRoads.DeriveResult derive(SpatialRoads.DeriveRequest request) {
      long started = System.nanoTime();
      SpatialRoads index = request.snapshot();
      UUID group = request.group();
      index.refreshInterchangeGore(group);
      HashMap<UUID, SpatialRoads.DerivedRoad> result = new HashMap<>();
      HashSet<UUID> changedContacts = new HashSet<>();

      for (UUID id : request.members()) {
         index.goreMasks(id);
      }

      for (UUID id : request.members()) {
         if (Thread.currentThread().isInterrupted()) {
            throw new CancellationException();
         }

         SpatialRoads.Geometry g = index.get(id);
         RoadRibbon path = index.ribbon(id);
         Map<Integer, List<RoadEnvelope.Deck>> lanes = index.laneMasks(id);
         List<RoadEnvelope.Deck> opening = index.mouthPaint(id);
         List<RoadEnvelope.Deck> gore = index.goreMasks(id);
         RampGore.Layout layout = index.goreLayout(id);
         List<RoadPaint.DividerSpan> railWindows = index.railApproaches(g.segment(), path).windows();
         SpatialRoads.DerivedRoad old = request.previous().get(id);
         SpatialRoads.Roadside roadside = index.roadside(id);
         boolean sameInputs = old != null
            && old.roadside().paving().equals(roadside.paving())
            && old.source() == g
            && old.path() == path
            && old.lanes().equals(lanes)
            && old.opening().equals(opening)
            && old.gore().equals(gore)
            && old.railWindows().equals(railWindows);
         JunctionFaces surface = sameInputs
            ? old.surface()
            : (
               lanes.isEmpty() && opening.isEmpty() && gore.isEmpty()
                  ? null
                  : new JunctionFaces(
                     path, g.segment().edge().profile(), RoadPaint.strips(g.segment(), g.ribbon(), path, railWindows), lanes, opening, gore, roadside.paving()
                  )
            );
         if (old == null ? !roadside.contacts().isEmpty() : !old.roadside().contacts().equals(roadside.contacts())) {
            changedContacts.add(id);
         }

         if (old != null
            && old.roadside().paving().equals(roadside.paving())
            && old.roadside().all().equals(roadside.all())
            && old.roadside().contacts().equals(roadside.contacts())) {
            roadside = old.roadside();
         }

         result.put(
            id,
            new SpatialRoads.DerivedRoad(
               g, path, lanes, sameInputs ? old.opening() : opening, sameInputs ? old.gore() : gore, railWindows, layout, surface, roadside
            )
         );
      }

      return new SpatialRoads.DeriveResult(request, Map.copyOf(result), Set.copyOf(changedContacts), System.nanoTime() - started);
   }

   private static boolean nativeRamp(RoadGraph.Segment road) {
      CrossSection profile = road.edge().profile();
      return road.edge().interchange() == null && road.edge().laneConnector() && profile.roadClass() != CrossSection.RoadClass.TURN_LANE;
   }

   private RampGore.Layout accessGore(RoadGraph.Segment seed) {
      UUID key = seed.edge().alignment();
      if (this.accessGores.containsKey(key)) {
         return this.accessGores.get(key);
      } else {
         LinkedHashSet<UUID> visited = new LinkedHashSet<>();
         ArrayDeque<UUID> pending = new ArrayDeque<>();
         ArrayList<RoadGraph.Segment> source = new ArrayList<>();
         pending.add(key);
         boolean hasRamp = false;

         while (!pending.isEmpty()) {
            UUID alignment = pending.removeFirst();
            if (visited.add(alignment)) {
               for (UUID id : this.alignments.getOrDefault(alignment, Set.of())) {
                  SpatialRoads.Geometry geometry = this.get(id);
                  if (geometry != null) {
                     RoadGraph.Segment road = geometry.segment();
                     if (road.edge().interchange() == null) {
                        source.add(road);
                        hasRamp |= nativeRamp(road);

                        for (RoadGraph.Node node : List.of(road.start(), road.end())) {
                           if (nativeRamp(road) && node.socket() != null) {
                              for (SpatialRoads.Geometry host : this.neighbors(node.socket().hostNode())) {
                                 if (LaneJunctions.attached(node, host.segment())) {
                                    pending.add(host.segment().edge().alignment());
                                 }
                              }
                           }

                           for (UUID branch : this.attachedAt(node.id())) {
                              SpatialRoads.Geometry peer = this.get(branch);
                              if (peer != null && nativeRamp(peer.segment())) {
                                 pending.add(peer.segment().edge().alignment());
                              }
                           }
                        }
                     }
                  }
               }
            }
         }

         RampGore.Layout layout = hasRamp && visited.size() > 1 ? new RampGore.Layout(source) : null;

         for (UUID alignment : visited) {
            this.accessGores.put(alignment, layout);
         }

         return layout;
      }
   }

   private void invalidateAccessGore(SpatialRoads.Geometry changed) {
      if (changed.segment().edge().interchange() == null) {
         HashSet<UUID> keys = new HashSet<>();
         keys.add(changed.segment().edge().alignment());

         for (RoadGraph.Node node : List.of(changed.segment().start(), changed.segment().end())) {
            if (node.socket() != null) {
               for (SpatialRoads.Geometry host : this.neighbors(node.socket().hostNode())) {
                  keys.add(host.segment().edge().alignment());
               }
            }

            for (UUID id : this.attachedAt(node.id())) {
               SpatialRoads.Geometry peer = this.get(id);
               if (peer != null) {
                  keys.add(peer.segment().edge().alignment());
               }
            }
         }

         HashSet<RampGore.Layout> layouts = new HashSet<>();

         for (UUID key : keys) {
            RampGore.Layout layout = this.accessGores.remove(key);
            if (layout != null) {
               layouts.add(layout);
            }
         }

         HashSet<Long> chunks = new HashSet<>();

         for (RampGore.Layout layout : layouts) {
            for (RampMouths.Alignment alignment : layout.geometry().alignments()) {
               for (RoadGraph.Segment road : alignment.pieces()) {
                  this.accessGores.remove(road.edge().alignment());
                  this.roadsideCache.remove(road.edge().id());
                  SpatialRoads.Geometry current = this.get(road.edge().id());
                  if (current != null) {
                     chunks.addAll(current.chunks());
                  }
               }
            }
         }

         for (long chunk : chunks) {
            this.revisions.put(chunk, this.serial.incrementAndGet());
         }
      }
   }

   private RampGore.Layout goreLayout(UUID id) {
      SpatialRoads.Geometry g = this.get(id);
      if (g == null) {
         return null;
      } else if (this.derivedClient(id)) {
         SpatialRoads.DerivedRoad ready = this.readyClient(id);
         return ready == null ? null : ready.layout();
      } else if (g.segment().edge().interchange() == null) {
         return this.accessGore(g.segment());
      } else {
         UUID group = g.segment().edge().interchange().group();
         if (!this.interchangeGores.containsKey(group) || this.dirtyInterchangeGores.contains(group)) {
            this.refreshInterchangeGore(group);
         }

         return this.interchangeGores.get(group);
      }
   }

   private void refreshInterchangeGore(UUID group) {
      Set<UUID> members = this.interchangeRoads.getOrDefault(group, Set.of());
      RampGore.Layout previous = this.interchangeGores.get(group);
      if (members.isEmpty()) {
         this.interchangeGores.remove(group);
         this.dirtyInterchangeGores.remove(group);
      } else {
         RampGore.Layout next = new RampGore.Layout(
            members.stream().map(this::get).filter(Objects::nonNull).map(SpatialRoads.Geometry::segment).toList(), previous
         );
         if (previous != null) {
            for (UUID id : members) {
               boolean changed = false;
               List<RoadEnvelope.Deck> oldMasks = this.interchangeMasks.get(id);
               if (oldMasks != null) {
                  List<RoadEnvelope.Deck> masks = next.masks(id);
                  if (!oldMasks.equals(masks)) {
                     this.interchangeMasks.put(id, masks);
                     changed = true;
                  }
               }

               if (!previous.parts(id).equals(next.parts(id))) {
                  this.roadsideCache.remove(id);
                  changed = true;
               }

               if (changed) {
                  this.goreRevisions.put(id, this.serial.incrementAndGet());
               }
            }
         }

         this.interchangeGores.put(group, next);
         this.dirtyInterchangeGores.remove(group);
      }
   }

   private void prepareGores() {
      if (this.clientPrepared == null) {
         if (Thread.currentThread() == this.geometryThread) {
            if (this.derivation != null) {
               this.derivation.poll();
            } else if (!this.dirtyInterchangeGores.isEmpty()) {
               for (UUID group : List.copyOf(this.dirtyInterchangeGores)) {
                  this.refreshInterchangeGore(group);
               }
            }
         }
      }
   }

   public List<RoadEnvelope.Deck> goreMasks(UUID id) {
      if (this.derivedClient(id)) {
         SpatialRoads.DerivedRoad ready = this.readyClient(id);
         return ready == null ? List.of() : ready.gore();
      } else {
         RampGore.Layout layout = this.goreLayout(id);
         if (layout == null) {
            return List.of();
         } else {
            RoadGraph.Segment road = this.get(id).segment();
            return road.edge().interchange() == null ? layout.masks(id) : this.interchangeMasks.computeIfAbsent(id, layout::masks);
         }
      }
   }

   Set<UUID> alignment(UUID id) {
      return this.alignments.getOrDefault(id, Set.of());
   }

   long railApproachVersion(UUID alignment) {
      return this.railApproaches.version(alignment);
   }

   public RailCrossings.Approaches railApproaches(RoadGraph.Segment road, RoadRibbon path) {
      return this.railApproaches.layout(this, road, path);
   }

   static boolean workCut(RoadGraph.Segment road, RoadGraph.Node node) {
      boolean start = node.id().equals(road.start().id());
      RoadGraph.Edge edge = road.edge();
      return node.curveCut() || (start ? edge.startPort() : edge.endPort()).equals(RoadJunctions.cutPort(edge.alignment(), node.id(), start));
   }

   Set<UUID> authoredRoad(UUID id) {
      return this.authoredRoad(id, false);
   }

   Set<UUID> dividerRoad(UUID id) {
      return this.authoredRoad(id, true);
   }

   private Set<UUID> authoredRoad(UUID id, boolean dividers) {
      LinkedHashSet<UUID> result = new LinkedHashSet<>();
      ArrayDeque<UUID> todo = new ArrayDeque<>();
      todo.add(id);

      while (!todo.isEmpty()) {
         UUID key = todo.remove();
         SpatialRoads.Geometry geometry = this.get(key);
         if (geometry != null && result.add(key)) {
            RoadGraph.Segment road = geometry.segment();
            if (road.edge().toll() == null) {
               for (RoadGraph.Node node : List.of(road.start(), road.end())) {
                  Set<UUID> arms = this.incident(node.id());
                  if (node.socket() == null) {
                     if (arms.size() != 2) {
                        if (dividers && node.oneSide() && !road.edge().profile().id().equals(CrossSection.ESTATE_DRIVE.id())) {
                           List<RoadGraph.Segment> links = this.neighbors(node.id()).stream().map(SpatialRoads.Geometry::segment).toList();
                           if (RoadJunctions.estateEntrance(node, links)) {
                              for (RoadGraph.Segment other : links) {
                                 RoadGraph.Edge edge = other.edge();
                                 if (!result.contains(edge.id())
                                    && !edge.profile().id().equals(CrossSection.ESTATE_DRIVE.id())
                                    && edge.profile().sameBaseAs(road.edge().profile())
                                    && RoadPaint.hasAuthoredLines(edge)) {
                                    todo.add(edge.id());
                                 }
                              }
                           }
                        }
                     } else if (workCut(road, node)) {
                        for (UUID arm : arms) {
                           if (!result.contains(arm) && this.get(arm).segment().edge().alignment().equals(road.edge().alignment())) {
                              todo.add(arm);
                           }
                        }
                     } else if (dividers && !node.oneSide()) {
                        SpatialRoads.ApproachPiece previous = new SpatialRoads.ApproachPiece(road, node.id().equals(road.end().id()));

                        for (UUID armx : arms) {
                           if (!result.contains(armx)) {
                              RoadGraph.Segment next = this.get(armx).segment();
                              boolean along = next.edge().start().equals(node.id());
                              if (previous.starts() == along
                                 && road.edge().profile().sameBaseAs(next.edge().profile())
                                 && this.approachJoin(previous, next, along)) {
                                 todo.add(armx);
                              }
                           }
                        }
                     }
                  }
               }
            }
         }
      }

      return result;
   }

   private List<SpatialRoads.Geometry> neighbors(UUID node) {
      return this.incident(node).stream().map(this::get).filter(Objects::nonNull).toList();
   }

   private static List<SpatialRoads.Geometry> contactHosts(SpatialRoads.Geometry host, SpatialRoads.Neighbors near) {
      LinkedHashMap<UUID, SpatialRoads.Geometry> result = new LinkedHashMap<>();
      ArrayDeque<SpatialRoads.Geometry> pending = new ArrayDeque<>();
      pending.add(host);

      while (!pending.isEmpty() && result.size() < 256) {
         SpatialRoads.Geometry next = pending.removeFirst();
         RoadGraph.Segment road = next.segment();
         if (result.putIfAbsent(road.edge().id(), next) == null) {
            for (RoadGraph.Node node : List.of(road.start(), road.end())) {
               if (node.socket() == null) {
                  List<SpatialRoads.Geometry> arms = near.at(node.id());
                  if (arms.size() == 2) {
                     for (SpatialRoads.Geometry peer : arms) {
                        if (peer.segment().edge().alignment().equals(host.segment().edge().alignment()) && !result.containsKey(peer.segment().edge().id())) {
                           pending.addLast(peer);
                        }
                     }
                  }
               }
            }
         }
      }

      return List.copyOf(result.values());
   }

   private static boolean contactAttached(RoadGraph.Node socket, List<SpatialRoads.Geometry> family) {
      if (socket.socket() == null) {
         return false;
      } else {
         for (SpatialRoads.Geometry member : family) {
            if (LaneJunctions.attached(socket, member.segment())) {
               return true;
            }
         }

         return false;
      }
   }

   private static List<SpatialRoads.Geometry> mouthChain(
      SpatialRoads.Geometry branch, boolean start, List<SpatialRoads.Geometry> family, SpatialRoads.Neighbors neighbors
   ) {
      RoadGraph.Segment road = branch.segment();
      RoadGraph.Node endpoint = start ? road.start() : road.end();
      Set<UUID> seen = new HashSet<>();
      seen.add(road.edge().id());
      ArrayList<SpatialRoads.Geometry> chain = new ArrayList<>();

      while (!contactAttached(endpoint, family)) {
         if (!endpoint.curveCut() || endpoint.socket() != null) {
            return null;
         }

         SpatialRoads.Geometry previous = null;

         for (SpatialRoads.Geometry next : neighbors.at(endpoint.id())) {
            RoadGraph.Edge edge = next.segment().edge();
            if (edge.alignment().equals(road.edge().alignment()) && !seen.contains(edge.id())) {
               if (previous != null) {
                  return null;
               }

               previous = next;
            }
         }

         if (previous == null) {
            return null;
         }

         seen.add(previous.segment().edge().id());
         chain.add(previous);
         RoadGraph.Segment peer = previous.segment();
         endpoint = peer.start().id().equals(endpoint.id()) ? peer.end() : peer.start();
      }

      return chain;
   }

   private static boolean joinedThrough(List<SpatialRoads.Geometry> chain, DeckClipIndex hostFaces) {
      if (chain == null) {
         return false;
      } else {
         ArrayList<RoadEnvelope.Deck> candidates = new ArrayList<>();

         for (SpatialRoads.Geometry previous : chain) {
            List<RoadEnvelope.Deck> span = previous.decks();
            HashSet<Integer> touches = new HashSet<>();

            for (RoadEnvelope.Deck f : span) {
               if (!touches.contains(f.strip())) {
                  candidates.clear();
                  hostFaces.collect(f.a(), f.b(), f.c(), f.c(), candidates);

                  for (RoadEnvelope.Deck h : candidates) {
                     if (RoadEnvelope.coplanarOverlap(f, h)) {
                        touches.add(f.strip());
                        break;
                     }
                  }
               }
            }

            if (touches.isEmpty() || span.stream().anyMatch(fx -> !touches.contains(fx.strip()))) {
               return false;
            }
         }

         return true;
      }
   }

   static String continuingSlowLane(String lane, SpatialRoads.Geometry host, List<SpatialRoads.Geometry> family) {
      CrossSection profile = host.segment().edge().profile();

      for (CrossSection.Band b : profile.bands()) {
         if (b.kind() == CrossSection.Kind.MOTOR && b.id().equals(lane)) {
            return lane;
         }
      }

      return SlowCrossings.continuingLane(lane, profile, family.stream().map(SpatialRoads.Geometry::segment).toList());
   }

   private static String slowLane(SpatialRoads.Geometry branch, SpatialRoads.Geometry host, SpatialRoads.Neighbors neighbors) {
      if (!TrafficSignals.slowPath(host.segment().edge().profile())) {
         return null;
      } else {
         HashSet<UUID> seen = new HashSet<>();
         ArrayDeque<SpatialRoads.Geometry> pending = new ArrayDeque<>();
         pending.add(branch);
         UUID alignment = branch.segment().edge().alignment();
         List<SpatialRoads.Geometry> family = contactHosts(host, neighbors);

         while (!pending.isEmpty()) {
            RoadGraph.Segment s = pending.removeFirst().segment();
            if (seen.add(s.edge().id())) {
               for (RoadGraph.Node n : List.of(s.start(), s.end())) {
                  if (n.socket() != null && n.socket().slowCrossing() && contactAttached(n, family)) {
                     return continuingSlowLane(n.socket().lane(), host, family);
                  }

                  if (n.socket() == null && n.curveCut()) {
                     for (SpatialRoads.Geometry peer : neighbors.at(n.id())) {
                        if (alignment.equals(peer.segment().edge().alignment()) && !seen.contains(peer.segment().edge().id())) {
                           pending.addLast(peer);
                        }
                     }
                  }
               }
            }
         }

         return null;
      }
   }

   private static Map<RoadEnvelope.Deck, RoadEnvelope.Deck> slowPlane(
      SpatialRoads.Geometry branch, SpatialRoads.Geometry host, RoadRibbon path, SpatialRoads.Neighbors neighbors
   ) {
      String lane = slowLane(branch, host, neighbors);
      return lane == null
         ? Map.of()
         : SlowCrossings.motorPlane(host.segment(), path, lane, branch.segment().edge().profile().roadClass() == CrossSection.RoadClass.RAMP);
   }

   private static Set<Integer> shared(
      SpatialRoads.Geometry branch, SpatialRoads.Geometry host, List<RoadEnvelope.Deck> faces, List<RoadEnvelope.Deck> main, SpatialRoads.Neighbors near
   ) {
      return shared(branch, host, faces, main, near, null);
   }

   private static Set<Integer> shared(
      SpatialRoads.Geometry branch,
      SpatialRoads.Geometry host,
      List<RoadEnvelope.Deck> faces,
      List<RoadEnvelope.Deck> main,
      SpatialRoads.Neighbors near,
      SpatialRoads.ContactMemo memo
   ) {
      if (!branch.segment().edge().laneConnector()) {
         return Set.of();
      } else {
         List<SpatialRoads.Geometry> family = contactHosts(host, near);
         List<SpatialRoads.Geometry> start = mouthChain(branch, true, family, near);
         List<SpatialRoads.Geometry> end = mouthChain(branch, false, family, near);
         if (start == null && end == null) {
            return Set.of();
         } else {
            ArrayList<RoadEnvelope.Deck> continuous = new ArrayList<>();
            ArrayList<List<RoadEnvelope.Deck>> members = memo == null ? null : new ArrayList<>(family.size());
            HashMap<UUID, Integer> sources = memo == null ? null : new HashMap<>();

            for (SpatialRoads.Geometry member : family) {
               UUID id = member.segment().edge().id();
               List<RoadEnvelope.Deck> source = id.equals(host.segment().edge().id())
                  ? main
                  : SlowCrossings.atMotorPlane(member.decks(), slowPlane(branch, member, member.ribbon(), near));
               if (memo == null) {
                  continuous.addAll(source);
               } else {
                  members.add(source);
                  sources.put(id, memo.id(source));
               }
            }

            SpatialRoads.ContactMemo.Key key = null;
            if (memo != null) {
               key = new SpatialRoads.ContactMemo.Key(branch.segment().edge().id(), memo.id(faces), sources);
               Set<Integer> hit = memo.strips.get(key);
               if (hit != null) {
                  return hit;
               }

               for (List<RoadEnvelope.Deck> source : members) {
                  continuous.addAll(source);
               }
            }

            DeckClipIndex index = new DeckClipIndex(continuous);
            Set<Integer> strips = LaneJunctions.sharedStrips(joinedThrough(start, index), joinedThrough(end, index), faces, index);
            if (memo != null) {
               memo.strips.put(key, strips);
            }

            return strips;
         }
      }
   }

   private Set<UUID> mouthBranches(RoadGraph.Segment host) {
      if (this.socketBranches.isEmpty()) {
         return Set.of();
      } else if (this.batchSocketHosts != null && !this.batchSocketHosts.computeIfAbsent(host.edge().alignment(), alignment -> {
         for (UUID idx : this.alignments.getOrDefault(alignment, Set.of())) {
            RoadGraph.Segment road = this.get(idx).segment();
            if (!this.attachedAt(road.start().id()).isEmpty() || !this.attachedAt(road.end().id()).isEmpty()) {
               return true;
            }
         }

         return false;
      })) {
         return Set.of();
      } else {
         HashSet<UUID> direct = new HashSet<>();
         SpatialRoads.Geometry current = this.get(host.edge().id());

         for (SpatialRoads.Geometry member : current == null ? List.<SpatialRoads.Geometry>of() : contactHosts(current, this::neighbors)) {
            direct.addAll(this.attachedAt(member.segment().start().id()));
            direct.addAll(this.attachedAt(member.segment().end().id()));
         }

         HashSet<UUID> result = new HashSet<>(direct);

         for (UUID id : direct) {
            SpatialRoads.Geometry g = this.get(id);
            if (g != null) {
               result.addAll(this.alignments.getOrDefault(g.segment().edge().alignment(), Set.of()));
            }
         }

         return result;
      }
   }

   boolean hasLaneTransfers(UUID alignment) {
      return this.transferHostAlignments.contains(alignment);
   }

   Set<UUID> transferDependents(Collection<RoadGraph.Segment> changed) {
      if (this.transferHostAlignments.isEmpty()) {
         return Set.of();
      } else {
         LinkedHashSet<UUID> roots = new LinkedHashSet<>();
         HashSet<UUID> seen = new HashSet<>();

         for (RoadGraph.Segment source : changed) {
            UUID alignment = source.edge().alignment();
            if (this.transferHostAlignments.contains(alignment) && this.get(source.edge().id()) != null) {
               roots.add(source.edge().id());
            }

            if (this.transferBranchAlignments.contains(alignment) && seen.add(alignment)) {
               for (UUID id : this.alignments.getOrDefault(alignment, Set.of())) {
                  RoadGraph.Segment road = this.get(id).segment();

                  for (RoadGraph.Node socket : List.of(road.start(), road.end())) {
                     if (socket.socket() != null) {
                        for (SpatialRoads.Geometry host : this.neighbors(socket.socket().hostNode())) {
                           if (this.transferHostAlignments.contains(host.segment().edge().alignment()) && LaneJunctions.attached(socket, host.segment())) {
                              roots.add(host.segment().edge().id());
                           }
                        }
                     }
                  }
               }
            }
         }

         LinkedHashSet<UUID> result = new LinkedHashSet<>();

         for (UUID id : roots) {
            if (!result.contains(id)) {
               for (SpatialRoads.Geometry hostx : contactHosts(this.get(id), this::neighbors)) {
                  result.add(hostx.segment().edge().id());
               }
            }
         }

         return Set.copyOf(result);
      }
   }

   private List<RoadEnvelope.Deck> fixtureOpenings(UUID id) {
      ArrayList<RoadEnvelope.Deck> openings = new ArrayList<>(this.mouthPaint(id));

      for (List<RoadEnvelope.Deck> masks : this.laneMasks(id).values()) {
         openings.addAll(masks);
      }

      return openings;
   }

   private Streetscape.Neighbor fixtureNeighbor(RoadGraph.Segment road, boolean start) {
      RoadGraph.Node node = start ? road.start() : road.end();
      Set<UUID> arms = this.incident(node.id());
      if (node.socket() == null && arms.size() == 2 && !this.hubs.containsKey(node.id())) {
         for (UUID id : arms) {
            if (!id.equals(road.edge().id())) {
               RoadGraph.Segment other = this.get(id).segment();
               if (!Streetscape.fittedBands(other.edge())) {
                  return null;
               }

               return new Streetscape.Neighbor(other, this.ribbon(id), other.start().id().equals(node.id()), this.fixtureOpenings(id));
            }
         }

         return null;
      } else {
         return null;
      }
   }

   private boolean plantingContinues(SpatialRoads.Geometry g, boolean start, double at) {
      RoadGraph.Segment road = g.segment();
      RoadGraph.Node node = start ? road.start() : road.end();
      boolean nativeSocket = node.socket() != null && node.socket().lane().equals("@drawn_access");
      UUID junction = nativeSocket ? node.socket().hostNode() : node.id();
      if (this.incident(junction).size() != 2) {
         return false;
      } else {
         RoadRibbon path = this.ribbon(road.edge().id());
         RoadRibbon.Station row = path.station(start ? 0.0 : path.length());
         Point3 p = row.at(at);
         LinkedHashSet<UUID> peers = new LinkedHashSet<>(this.incident(junction));

         for (UUID id : this.attachedAt(junction)) {
            SpatialRoads.Geometry attached = this.get(id);
            if (attached != null
               && Stream.of(attached.segment().start(), attached.segment().end())
                  .anyMatch(n -> n.socket() != null && n.socket().hostNode().equals(junction) && n.socket().lane().equals("@drawn_access"))) {
               peers.add(id);
            }
         }

         for (UUID idx : peers) {
            SpatialRoads.Geometry peer = this.get(idx);
            if (peer != g) {
               RoadGraph.Segment next = peer.segment();
               RoadRibbon otherPath = this.ribbon(next.edge().id());
               boolean otherStarts = next.start().id().equals(junction)
                  || next.start().socket() != null && next.start().socket().hostNode().equals(junction) && next.start().socket().lane().equals("@drawn_access");
               RoadRibbon.Station joint = otherPath.station(otherStarts ? 0.0 : otherPath.length());
               if (!((row.rightX() * joint.rightX() + row.rightZ() * joint.rightZ()) * (start == otherStarts ? 1 : -1) > -0.985)) {
                  RoadGraph.Edge edge = next.edge();
                  CrossSection profile = edge.profile();
                  double meter = joint.length();
                  double inside = otherStarts ? Math.min(0.2, otherPath.length() / 2.0) : Math.max(0.0, otherPath.length() - 0.2);
                  if (!RailCrossings.open(edge, inside)) {
                     boolean raised = edge.structure() == RoadGraph.Structure.ELEVATED
                        || edge.supports().raised(inside, -1)
                        || edge.supports().raised(inside, 1);
                     double x = -profile.width() / 2.0;

                     for (int i = 0; i < profile.bands().size(); i++) {
                        CrossSection.Band band = profile.bands().get(i);
                        double center = x + band.width() / 2.0;
                        x += band.width();
                        if (band.kind() == CrossSection.Kind.PLANTING
                           && !(joint.at(center).distance(p) >= 0.25)
                           && !otherPath.dividerOpening(inside, center, 0.0)
                           && (edge.form() == null || !edge.surfaceForm().medianOpening(inside, center))
                           && (!raised || !Streetscape.convertedMedian(profile, i))) {
                           return true;
                        }
                     }
                  }
               }
            }
         }

         return false;
      }
   }

   private SpatialRoads.Roadside roadside(UUID id) {
      if (this.derivedClient(id)) {
         SpatialRoads.DerivedRoad ready = this.readyClient(id);
         if (ready != null) {
            return ready.roadside();
         } else {
            SpatialRoads.Geometry g = this.get(id);
            return new SpatialRoads.Roadside(g == null ? List.of() : g.fixtures(), List.of(), CollisionFaceIndex.EMPTY, List.of());
         }
      } else {
         RampGore.Layout gore = this.goreLayout(id);
         return this.roadsideCache
            .computeIfAbsent(
               id,
               key -> {
                  SpatialRoads.Geometry gx = this.get(id);
                  List<RoadEnvelope.Deck> openings = this.fixtureOpenings(id);
                  RoadForm form = gx.segment().edge().surfaceForm();
                  RoadRibbon streetPath = this.ribbon(id);
                  if (form != null && !form.classic() && !form.faces().isEmpty()) {
                     streetPath = this.applyPassages(id, gx.segment(), streetPath);
                  }

                  ArrayList<PlantingPavement> paving = new ArrayList<>();
                  ArrayList<RoadFixtures.Part> parts = form != null && form.classic()
                     ? new ArrayList<>()
                     : new ArrayList<>(
                        Streetscape.parts(
                           gx.segment(),
                           streetPath,
                           openings,
                           (startx, at) -> this.plantingContinues(gx, startx, at),
                           gore == null ? null : gore.railClip(id),
                           startx -> this.fixtureNeighbor(gx.segment(), startx),
                           paving
                        )
                     );
                  if (gore != null) {
                     parts.addAll(gore.parts(id));
                  }

                  RoadGraph.Segment road = gx.segment();
                  List<RoadEnvelope.Deck> island = SlipRefuges.envelope(gx.segment(), gx.ribbon());
                  if (!island.isEmpty()) {
                     ArrayList<RoadEnvelope.Deck> masks = new ArrayList<>(gx.decks());
                     HashSet<UUID> hosts = new HashSet<>();
                     HashSet<RoadJunctions.Hub> junctions = new HashSet<>();
                     boolean walk = false;
                     ArrayList<RoadGraph.Segment> approaches = new ArrayList<>();

                     for (RoadGraph.Node n : List.of(gx.segment().start(), gx.segment().end())) {
                        hosts.addAll(this.incident(n.socket().hostNode()));
                     }

                     for (UUID host : hosts) {
                        SpatialRoads.Geometry arm = this.get(host);
                        if (arm != null) {
                           approaches.add(arm.segment());
                           walk |= TrafficSignals.slowPath(arm.segment().edge().profile());
                           masks.addAll(arm.decks());
                           this.gatherHubs(arm, junctions);
                        }
                     }

                     for (RoadJunctions.Hub hub : junctions) {
                        masks.addAll(hub.deck());
                     }

                     parts.addAll(SlipRefuges.parts(island, masks, walk, approaches));
                  }

                  ArrayList<RoadFixtures.Part> all = new ArrayList<>(gx.fixtures());
                  all.addAll(parts);
                  if (road.edge().rail().fittings().catenary()) {
                     for (boolean start : new boolean[]{true, false}) {
                        Point3 end = start ? road.start().position() : road.end().position();
                        double reach = road.edge().profile().width() / 2.0 + 1.0;
                        List<RoadGraph.Segment> neighbors = this.query(end.x() - reach, end.z() - reach, end.x() + reach, end.z() + reach)
                           .stream()
                           .map(SpatialRoads.Geometry::segment)
                           .filter(s -> !s.edge().rail().sources().isEmpty())
                           .toList();
                        RoadFixtures.connectContactWires(all, road, streetPath, start, neighbors);
                     }
                  }

                  ArrayList<RoadEnvelope.Deck> contacts = new ArrayList<>();

                  for (RoadFixtures.Part part : parts) {
                     contacts.addAll(part.collision());
                  }

                  if (form != null) {
                     contacts.addAll(form.fixtureContacts(road.start().position()));
                  }

                  List<RoadEnvelope.Deck> immutableContacts = List.copyOf(contacts);
                  return new SpatialRoads.Roadside(List.copyOf(all), immutableContacts, new CollisionFaceIndex(immutableContacts), List.copyOf(paving));
               }
            );
      }
   }

   public List<RoadFixtures.Part> fixtures(UUID id) {
      return this.roadside(id).all();
   }

   List<RoadEnvelope.Deck> roadsideContacts(UUID id) {
      return this.roadside(id).contacts();
   }

   List<RoadEnvelope.Deck> roadsideCell(UUID id, Footprint.Cell cell) {
      return this.roadside(id).cells().at(cell);
   }

   private SpatialRoads.Crossing crossing(UUID id) {
      SpatialRoads.Crossing cached = this.crossingPaint.get(id);
      if (cached != null) {
         return cached;
      } else {
         SpatialRoads.Geometry host = this.get(id);
         if (host != null && TrafficSignals.slowPath(host.segment().edge().profile()) && !this.socketBranches.isEmpty()) {
            RoadGraph.Segment road = host.segment();
            RoadRibbon path = this.ribbon(id);
            ArrayList<SlowCrossings.Mark> marks = new ArrayList<>();
            HashMap<Integer, List<RoadEnvelope.Deck>> cuts = new HashMap<>();
            List<RoadEnvelope.Deck> source = this.trimmedDecks.getOrDefault(id, host.decks());

            for (UUID other : this.mouthBranches(road).stream().sorted().toList()) {
               SpatialRoads.Geometry branch = this.get(other);
               if (branch != null) {
                  String lane = slowLane(branch, host, this::neighbors);
                  if (lane != null) {
                     boolean ramp = branch.segment().edge().profile().roadClass() == CrossSection.RoadClass.RAMP;
                     Map<RoadEnvelope.Deck, RoadEnvelope.Deck> plane = SlowCrossings.motorPlane(road, path, lane, ramp);
                     List<RoadEnvelope.Deck> main = SlowCrossings.atMotorPlane(source, plane);
                     List<RoadEnvelope.Deck> footprint = this.trimmedDecks.getOrDefault(other, branch.decks());
                     Set<Integer> strips = shared(branch, host, footprint, main, this::neighbors);
                     List<RoadEnvelope.Deck> contact = footprint.stream().filter(f -> strips.contains(f.strip())).toList();
                     if (ramp) {
                        SlowCrossings.cutWalk(cuts, source, plane, contact);
                     } else {
                        marks.addAll(SlowCrossings.paint(road, path, contact, lane));
                     }
                  }
               }
            }

            List<RoadEnvelope.Deck> base = this.laneDecks.getOrDefault(id, source);
            Map<Integer, List<RoadEnvelope.Deck>> masks = this.laneMasks.getOrDefault(id, Map.of());
            if (!cuts.isEmpty()) {
               base = List.copyOf(LaneJunctions.clipAll(base, cuts));
               HashMap<Integer, List<RoadEnvelope.Deck>> combined = new HashMap<>(masks);
               cuts.forEach((strip, local) -> {
                  ArrayList<RoadEnvelope.Deck> all = new ArrayList<>(combined.getOrDefault(strip, List.of()));
                  all.addAll(local);
                  combined.put(strip, List.copyOf(all));
               });
               masks = Map.copyOf(combined);
            }

            SpatialRoads.Crossing result = new SpatialRoads.Crossing(List.copyOf(marks), masks, base);
            this.crossingPaint.put(id, result);
            return result;
         } else {
            return null;
         }
      }
   }

   public List<SlowCrossings.Mark> slowCrossings(UUID id) {
      SpatialRoads.Crossing c = this.crossing(id);
      return c == null ? List.of() : c.marks();
   }

   public Map<Integer, List<RoadEnvelope.Deck>> laneMasks(UUID road) {
      SpatialRoads.Crossing c = this.crossing(road);
      return c == null ? this.laneMasks.getOrDefault(road, Map.of()) : c.masks();
   }

   Set<UUID> attachedAt(UUID node) {
      return this.socketBranches.getOrDefault(node, Set.of());
   }

   public List<RoadEnvelope.Deck> mouthPaint(UUID id) {
      return this.mouthPaint(id, null);
   }

   private List<RoadEnvelope.Deck> mouthPaint(UUID id, SpatialRoads.ContactMemo memo) {
      SpatialRoads.Geometry host = this.get(id);
      if (host == null) {
         return List.of();
      } else {
         RoadGraph.Segment s = host.segment();
         return s.edge().interchange() == null && this.mouthBranches(s).isEmpty()
            ? List.of()
            : this.mouthPaint
               .computeIfAbsent(
                  id,
                  key -> {
                     Set<UUID> branches = this.mouthBranches(s);
                     ArrayList<RoadEnvelope.Deck> cuts = new ArrayList<>();
                     InterchangeLayout.Piece piece = s.edge().interchange();
                     if (piece != null) {
                        HashSet<UUID> neighbors = new HashSet<>();

                        for (long chunk : host.chunks()) {
                           neighbors.addAll(this.in(chunk));
                        }

                        DeckClipIndex targets = null;

                        for (UUID other : neighbors.stream().sorted().toList()) {
                           SpatialRoads.Geometry branch = this.get(other);
                           if (branch != null
                              && InterchangeLayout.same(s.edge(), branch.segment().edge())
                              && InterchangeLayout.suppliesPavement(s.edge(), branch.segment().edge())) {
                              if (targets == null) {
                                 targets = new DeckClipIndex(host.decks());
                              }

                              LaneJunctions.appendOverlappingPavement(cuts, branch.decks(), targets);
                           }
                        }
                     }

                     for (UUID otherx : branches.stream().sorted().toList()) {
                        SpatialRoads.Geometry branch = this.get(otherx);
                        if (branch != null) {
                           List<RoadEnvelope.Deck> main = SlowCrossings.atMotorPlane(host.decks(), slowPlane(branch, host, host.ribbon(), this::neighbors));
                           Set<Integer> strips = shared(branch, host, branch.decks(), main, this::neighbors, memo);

                           for (RoadEnvelope.Deck face : branch.decks()) {
                              if (strips.contains(face.strip())) {
                                 cuts.add(face);
                              }
                           }
                        }
                     }

                     return List.copyOf(cuts);
                  }
               );
      }
   }

   Set<UUID> taperRoads(UUID id) {
      return this.taperRoads.getOrDefault(id, Set.of());
   }

   Collection<RoadGraph.Segment> turnSections(UUID group) {
      ClassicSignRoutes.Group sections = this.classicSignGroups.get(group);
      return (Collection<RoadGraph.Segment>)(sections == null ? List.of() : sections.sections());
   }

   private void updateClassicSignGroup(RoadGraph.Segment s, boolean added) {
      RoadForm form = s.edge().form();
      if (form != null && form.classic()) {
         if (added) {
            this.classicSignGroups.computeIfAbsent(form.group(), k -> new ClassicSignRoutes.Group()).add(s);
         } else {
            ClassicSignRoutes.Group group = this.classicSignGroups.get(form.group());
            group.remove(s.edge().id());
            if (group.sections().isEmpty()) {
               this.classicSignGroups.remove(form.group());
            }
         }
      }
   }

   private void refreshClassicSignHub(RoadGraph.Segment changed) {
      RoadForm form = changed.edge().form();
      if (form != null && form.classic()) {
         ClassicSignRoutes.Group group = this.classicSignGroups.get(form.group());
         if (group != null) {
            HashSet<UUID> seen = new HashSet<>();
            seen.add(changed.start().id());
            seen.add(changed.end().id());

            for (RoadGraph.Segment s : group.sections()) {
               if (s.edge().form().kind() == RoadForm.Kind.CLASSIC_ARM) {
                  for (RoadGraph.Node n : List.of(s.start(), s.end())) {
                     if (seen.add(n.id()) && this.incident(n.id()).size() >= 3) {
                        if (this.installingBatch > 0) {
                           this.pendingNodes.computeIfAbsent(n.id(), id -> new SpatialRoads.PendingNode(n, new HashSet<>()));
                        } else {
                           this.refreshNode(n);
                        }
                     }
                  }
               }
            }
         }
      }
   }

   void terrainChanged(long chunk) {
      this.revisions.computeIfPresent(chunk, (k, previous) -> this.serial.incrementAndGet());
   }

   void blockChanged(long chunk) {
      if (this.clientRoads != null) {
         if (this.revisions.containsKey(chunk)) {
            this.actualBlockRevisions.put(chunk, this.serial.incrementAndGet());
         }
      } else {
         this.revisions.computeIfPresent(chunk, (k, previous) -> {
            long next = this.serial.incrementAndGet();
            this.actualBlockRevisions.put(k, next);
            return next;
         });
      }
   }

   void clientChunkChanged(long chunk) {
      if (this.revisions.containsKey(chunk)) {
         this.chunkObservations.put(chunk, this.serial.incrementAndGet());
      }

      this.lightChanged(chunk);
   }

   private long observationStamp(SpatialRoads.Geometry geometry) {
      long latest = 0L;

      for (long chunk : geometry.chunks()) {
         latest = Math.max(latest, this.chunkObservations.getOrDefault(chunk, 0L));
      }

      return latest;
   }

   void lightChanged(long chunk) {
      if (this.revisions.containsKey(chunk)) {
         this.lightRevisions.put(chunk, this.serial.incrementAndGet());
      }
   }

   long renderStamp(UUID id) {
      SpatialRoads.Geometry g = this.get(id);
      if (g == null) {
         return 0L;
      } else if (this.clientRoads != null) {
         long latest = Math.max(this.clientRoads.get(id).revision(), this.boundaryRenderRevisions.getOrDefault(id, 0L));

         for (long chunk : g.chunks()) {
            latest = Math.max(latest, Math.max(this.actualBlockRevisions.getOrDefault(chunk, 0L), this.lightRevisions.getOrDefault(chunk, 0L)));
         }

         return Math.max(latest, this.observationStamp(g));
      } else {
         long latest = Math.max(
            Math.max(this.goreRevisions.getOrDefault(id, 0L), this.boundaryRenderRevisions.getOrDefault(id, 0L)),
            this.railApproaches.version(g.segment().edge().alignment())
         );

         for (long chunk : g.chunks()) {
            latest = Math.max(latest, Math.max(this.revisions.getOrDefault(chunk, 0L), this.lightRevisions.getOrDefault(chunk, 0L)));
         }

         return Math.max(latest, this.observationStamp(g));
      }
   }

   long epoch() {
      this.prepareGores();
      return this.serial.get();
   }

   long stamp(UUID id) {
      SpatialRoads.Geometry g = this.get(id);
      if (g == null) {
         return 0L;
      } else if (this.clientRoads != null) {
         long latest = this.clientRoads.get(id).revision();

         for (long chunk : g.chunks()) {
            latest = Math.max(latest, this.actualBlockRevisions.getOrDefault(chunk, 0L));
         }

         return latest;
      } else {
         long latest = this.goreRevisions.getOrDefault(id, 0L);

         for (long chunk : g.chunks()) {
            latest = Math.max(latest, this.revisions.getOrDefault(chunk, 0L));
         }

         return latest;
      }
   }

   long renderGeometryStamp(Level level, UUID id) {
      SpatialRoads.Geometry g = this.get(id);
      if (g == null) {
         return 0L;
      } else {
         WorldBoundary.Mesh previous = this.boundaries.get(id);
         if (previous != null
            && (
               this.invalidBoundaries.contains(id)
                  || this.boundaryStamp(g, previous) > previous.stamp()
                  || this.clientRoads != null && this.boundaryClientRevisions.getOrDefault(id, 0L) != this.clientRoads.get(id).revision()
            )) {
            previous = this.boundary(level, g);
         }

         if (this.clientRoads != null) {
            return Math.max(this.stamp(id), this.boundaryRenderRevisions.getOrDefault(id, 0L));
         } else {
            long input = Math.max(
               Math.max(this.stamp(id), this.boundaryRenderRevisions.getOrDefault(id, 0L)), this.railApproaches.version(g.segment().edge().alignment())
            );
            long blocks = 0L;

            for (long chunk : g.chunks()) {
               blocks = Math.max(blocks, this.actualBlockRevisions.getOrDefault(chunk, 0L));
            }

            SpatialRoads.RenderSnapshot cached = this.renderSnapshots.get(id);
            if (cached != null && cached.inputStamp() == input && cached.blockStamp() == blocks) {
               return cached.renderStamp();
            } else {
               RoadGraph.Edge edge = g.segment().edge();
               if (edge.profile().roadClass() == CrossSection.RoadClass.ORDINARY
                  && edge.form() == null
                  && edge.interchange() == null
                  && edge.toll() == null
                  && edge.rail().equals(RoadGraph.RailPath.NONE)
                  && edge.tapers().isEmpty()
                  && edge.crossings().isEmpty()
                  && g.segment().start().socket() == null
                  && g.segment().end().socket() == null
                  && this.mouthBranches(g.segment()).isEmpty()) {
                  Map<Integer, List<RoadEnvelope.Deck>> masks = this.laneMasks(id);
                  List<RoadEnvelope.Deck> opening = this.mouthPaint(id);
                  List<RoadEnvelope.Deck> gore = this.goreMasks(id);
                  if (masks.isEmpty() && opening.isEmpty() && gore.isEmpty()) {
                     if (previous == null) {
                        previous = this.boundary(level, g);
                     }

                     RoadRibbon path = this.ribbon(id);
                     RailCrossings.Approaches approaches = this.railApproaches(g.segment(), path);
                     SpatialRoads.RenderInputs old = cached == null ? null : cached.inputs();
                     List<RoadPaint.Strip> paint = old != null
                           && old.source().equals(g.segment())
                           && old.full().equals(g.ribbon())
                           && old.path().equals(path)
                           && old.approaches().equals(approaches)
                        ? old.paint()
                        : RoadPaint.strips(g.segment(), g.ribbon(), path, approaches.windows());
                     SpatialRoads.RenderInputs inputs = new SpatialRoads.RenderInputs(
                        g.segment(),
                        g.presented(),
                        g.ribbon(),
                        path,
                        this.solid(id),
                        masks,
                        opening,
                        gore,
                        this.slowCrossings(id),
                        this.fixtures(id),
                        paint,
                        approaches,
                        previous.faces()
                     );
                     boolean unchanged = cached != null && cached.blockStamp() == blocks && cached.inputs().equals(inputs);
                     long rendered = unchanged ? cached.renderStamp() : input;
                     this.renderSnapshots.put(id, new SpatialRoads.RenderSnapshot(input, blocks, rendered, unchanged ? cached.inputs() : inputs));
                     return rendered;
                  } else {
                     this.renderSnapshots.remove(id);
                     return input;
                  }
               } else {
                  this.renderSnapshots.remove(id);
                  return input;
               }
            }
         }
      }
   }

   void invalidateBoundary(UUID id) {
      this.invalidBoundaries.add(id);
   }

   private long boundaryInputs(SpatialRoads.Geometry geometry) {
      long latest = 0L;

      for (long chunk : geometry.chunks()) {
         latest = Math.max(latest, this.revisions.getOrDefault(chunk, 0L));
      }

      if (this.clientRoads != null) {
         for (long chunk : geometry.chunks()) {
            latest = Math.max(latest, this.actualBlockRevisions.getOrDefault(chunk, 0L));
         }
      }

      return latest;
   }

   private long boundaryStamp(SpatialRoads.Geometry geometry, WorldBoundary.Mesh previous) {
      long latest = this.boundaryInputs(geometry);

      for (long chunk : previous == null ? geometry.chunks() : previous.surveyedChunks()) {
         latest = Math.max(latest, this.chunkObservations.getOrDefault(chunk, 0L));
      }

      return latest;
   }

   WorldBoundary.Mesh boundary(Level level, SpatialRoads.Geometry g) {
      UUID id = g.segment().edge().id();
      WorldBoundary.Mesh previous = this.boundaries.get(id);
      long stamp = this.boundaryStamp(g, previous);
      if (previous == null
         || previous.stamp() != stamp
         || this.invalidBoundaries.contains(id)
         || this.clientRoads != null && this.boundaryClientRevisions.getOrDefault(id, 0L) != this.clientRoads.get(id).revision()) {
         if (previous != null
            && this.clientRoads != null
            && stamp > previous.stamp()
            && !this.invalidBoundaries.contains(id)
            && this.boundaryClientRevisions.getOrDefault(id, 0L) == this.clientRoads.get(id).revision()
            && this.boundaryInputs(g) <= previous.stamp()
            && previous.unchanged(level)) {
            WorldBoundary.Mesh checked = new WorldBoundary.Mesh(
               stamp, previous.faces(), previous.collision(), previous.cells(), previous.surveyed(), previous.surveyedChunks(), previous.observations()
            );
            this.boundaries.put(id, checked);
            return checked;
         } else {
            HashSet<UUID> ids = new HashSet<>();

            for (long chunk : g.chunks()) {
               ids.addAll(this.in(chunk));
            }

            ArrayList<RoadEnvelope.Deck> decks = new ArrayList<>();
            RoadGraph.Edge e = g.segment().edge();
            boolean roof = e.structure().tunnel() || e.excavation().spans().stream().anyMatch(RoadCut.Span::roof);
            ArrayList<TunnelRoofContact.Shell> roofNeighbors = new ArrayList<>();

            for (UUID other : ids) {
               decks.addAll(this.solid(other));
               if (roof && !other.equals(id)) {
                  SpatialRoads.Geometry peer = this.get(other);
                  RoadGraph.Edge edge = peer.segment().edge();
                  if (edge.structure().tunnel() || edge.excavation().spans().stream().anyMatch(RoadCut.Span::roof)) {
                     roofNeighbors.add(new TunnelRoofContact.Shell(peer.fixtures(), edge.profile().width()));
                  }
               }
            }

            boolean natural = e.structure() != RoadGraph.Structure.ELEVATED
               && e.rail().sources().isEmpty()
               && !e.laneConnector()
               && e.interchange() == null
               && e.toll() == null
               && e.form() == null;
            WorldBoundary.Mesh mesh = WorldBoundary.compute(
               level,
               this.ribbon(id),
               e.profile(),
               e.structure(),
               e.leftBoundary(),
               e.rightBoundary(),
               decks,
               stamp,
               e.excavation(),
               g.fixtures(),
               roofNeighbors,
               e.interchange(),
               natural && g.segment().start().socket() == null && this.incident(e.start()).size() == 1 && this.attachedAt(e.start()).isEmpty(),
               natural && g.segment().end().socket() == null && this.incident(e.end()).size() == 1 && this.attachedAt(e.end()).isEmpty()
            );
            if (previous != null) {
               if (previous.faces().equals(mesh.faces())) {
                  mesh = new WorldBoundary.Mesh(
                     stamp, previous.faces(), previous.collision(), previous.cells(), mesh.surveyed(), mesh.surveyedChunks(), mesh.observations()
                  );
               } else {
                  this.boundaryRenderRevisions.put(id, this.serial.incrementAndGet());
               }
            }

            this.invalidBoundaries.remove(id);
            if (this.clientRoads != null) {
               this.boundaryClientRevisions.put(id, this.clientRoads.get(id).revision());
            }

            this.boundaries.put(id, mesh);
            return mesh;
         }
      } else {
         return previous;
      }
   }

   public RoadRibbon ribbon(UUID id) {
      return this.trimmed.getOrDefault(id, this.get(id).ribbon());
   }

   private void updateSignChunks(UUID id, RoadJunctions.Hub hub) {
      this.updateSignChunks(id, hub, Set.of());
   }

   private void updateSignChunks(UUID id, RoadJunctions.Hub hub, Set<Long> ringCoverage) {
      Set<Long> old = this.movedSignChunks.remove(id);
      if (old != null) {
         this.vehicleChanged(old);
      }

      if (old != null) {
         for (long chunk : old) {
            Set<UUID> nodes = this.movedSignHubs.get(chunk);
            nodes.remove(id);
            if (nodes.isEmpty()) {
               this.movedSignHubs.remove(chunk);
            }
         }
      }

      HashSet<Long> covered = new HashSet<>(ringCoverage);
      if (hub != null) {
         for (JunctionFurniture.Sign sign : hub.furniture()) {
            SpatialRoads.Geometry owner = this.get(sign.road());
            if (owner != null
               && (
                  !sign.edit().offset().equals(JunctionFurniture.Edit.DEFAULT.offset())
                     || sign.edit().rotation() != 0
                     || owner.segment().edge().form() != null && owner.segment().edge().form().classic()
               )) {
               Point3 p = sign.foot();

               for (int x = Mth.floor(p.x() - 4.0) >> 4; x <= Mth.floor(p.x() + 4.0) >> 4; x++) {
                  for (int z = Mth.floor(p.z() - 4.0) >> 4; z <= Mth.floor(p.z() + 4.0) >> 4; z++) {
                     covered.add(ChunkPos.asLong(x, z));
                  }
               }
            }
         }
      }

      if (!covered.isEmpty()) {
         this.vehicleChanged(covered);
         this.movedSignChunks.put(id, covered);

         for (long chunkx : covered) {
            this.movedSignHubs.computeIfAbsent(chunkx, k -> new HashSet<>()).add(id);
         }
      }
   }

   private void flushRingSigns() {
      for (UUID alignment : this.pendingRingSigns) {
         ArrayList<RoadGraph.Segment> ring = new ArrayList<>();
         LinkedHashMap<UUID, RoadGraph.Node> nodes = new LinkedHashMap<>();

         for (UUID id : this.alignment(alignment)) {
            RoadGraph.Segment s = this.get(id).segment();
            if (Roundabouts.ring(s.edge().profile())) {
               ring.add(s);
               nodes.put(s.start().id(), s.start());
               nodes.put(s.end().id(), s.end());
            }
         }

         if (nodes.keySet().stream().noneMatch(this.hubs::containsKey)) {
            for (UUID idx : nodes.keySet()) {
               this.updateSignChunks(idx, null);
            }
         } else {
            HashMap<UUID, List<RoadJunctions.Arm>> local = new HashMap<>();

            for (RoadGraph.Node n : nodes.values()) {
               local.put(
                  n.id(),
                  this.incident(n.id())
                     .stream()
                     .map(idx -> RoadJunctions.Arm.at(this.get(idx).segment(), n))
                     .sorted(Comparator.comparingDouble(arm -> Math.atan2(arm.z(), arm.x())))
                     .toList()
               );
            }

            RoundaboutSigns routes = null;

            try {
               routes = new RoundaboutSigns(ring, local, this.hubs::get);
            } catch (IllegalArgumentException var19) {
            }

            HashSet<Long> coverage = new HashSet<>();
            if (routes != null) {
               for (RoadGraph.Segment s : ring) {
                  coverage.addAll(this.get(s.edge().id()).chunks());
               }
            }

            Map<UUID, RoadJunctions.Hub> walks = routes == null
               ? Map.of()
               : RoundaboutWalks.surfaces(ring, local, this.hubs::get, this::ribbon, this::extendApproach);

            for (RoadJunctions.Hub hub : walks.values()) {
               for (RoadEnvelope.Deck tile : hub.deck()) {
                  if (tile.contact() == RoadEnvelope.Contact.SIDEWALK) {
                     Footprint.forEachCell(
                        new Footprint.Triangle(tile.a(), tile.b(), tile.c()), 16384, c -> coverage.add(ChunkPos.asLong(c.x() >> 4, c.z() >> 4))
                     );
                  }
               }
            }

            for (RoadGraph.Node n : nodes.values()) {
               RoadJunctions.Hub old = this.hubs.get(n.id());
               if (old != null) {
                  RoadJunctions.Hub base = walks.getOrDefault(n.id(), old);
                  if (routes == null && old.deck().stream().anyMatch(d -> d.contact() == RoadEnvelope.Contact.SIDEWALK)) {
                     base = RoadJunctions.hub(n, local.get(n.id()).stream().map(RoadJunctions.Arm::segment).toList(), this::extendApproach);
                  }

                  if (base == null) {
                     this.hubs.remove(n.id());
                  } else {
                     RoadJunctions.Hub next = RoadJunctions.ringSigns(base, local.get(n.id()), this::extendApproach, routes);
                     if (!old.equals(next)) {
                        this.hubs.put(n.id(), next);
                     }

                     if (routes != null) {
                        for (JunctionFurniture.Sign sign : next.furniture()) {
                           Point3 p = sign.foot();

                           for (int x = Mth.floor(p.x() - 4.0) >> 4; x <= Mth.floor(p.x() + 4.0) >> 4; x++) {
                              for (int z = Mth.floor(p.z() - 4.0) >> 4; z <= Mth.floor(p.z() + 4.0) >> 4; z++) {
                                 coverage.add(ChunkPos.asLong(x, z));
                              }
                           }
                        }
                     }
                  }
               }
            }

            for (UUID idx : nodes.keySet()) {
               this.updateSignChunks(idx, this.hubs.get(idx), coverage);
            }
         }
      }

      this.pendingRingSigns.clear();
   }

   RoadJunctions.Hub hub(UUID node) {
      return this.hubs.get(node);
   }

   public Collection<RoadJunctions.Hub> hubs() {
      return this.hubs.values();
   }

   List<RoadEnvelope.Deck> solid(UUID id) {
      SpatialRoads.Crossing c = this.crossing(id);
      return c == null ? this.laneDecks.getOrDefault(id, this.trimmedDecks.getOrDefault(id, this.get(id).decks())) : c.decks();
   }

   static SpatialRoads.Geometry mouthGeometry(SpatialRoads.Geometry before, SpatialRoads.Neighbors topology) {
      RoadGraph.Segment road = before.segment();
      if (road.edge().laneConnector()
         && road.edge().profile().roadClass() != CrossSection.RoadClass.TURN_LANE
         && road.edge().form() == null
         && road.edge().interchange() == null) {
         HashMap<UUID, SpatialRoads.Geometry> known = new HashMap<>();
         known.put(road.edge().id(), before);
         Function<UUID, List<RoadGraph.Segment>> near = node -> {
            List<SpatialRoads.Geometry> peers = topology.at(node);

            for (SpatialRoads.Geometry peer : peers) {
               known.putIfAbsent(peer.segment().edge().id(), peer);
            }

            return peers.stream().map(SpatialRoads.Geometry::segment).toList();
         };
         Function<RoadGraph.Segment, RoadRibbon> source = peer -> {
            SpatialRoads.Geometry g = known.get(peer.edge().id());
            return g != null && !peer.edge().alignment().equals(road.edge().alignment()) ? g.ribbon() : peer.ribbon();
         };
         RoadRibbon path = RampMouthSurface.apply(road.ribbon(), road, near, source);
         SpatialRoads.Geometry rebuilt = path.equals(before.ribbon()) ? before : SpatialRoads.Geometry.withRibbon(before, path);
         List<RoadEnvelope.Deck> raw = RoadEnvelope.decks(path, road.edge().profile(), road.edge().clearance());
         List<RoadEnvelope.Deck> exact = RampMouthSurface.conform(raw, path, road, near, source, peer -> {
            SpatialRoads.Geometry g = known.get(peer.edge().id());
            return g == null ? RoadEnvelope.decks(source.apply(peer), peer.edge().profile(), peer.edge().clearance()) : g.decks();
         });
         rebuilt = SpatialRoads.Geometry.withDecks(rebuilt, exact);
         if (rebuilt == before) {
            return transferGeometry(before, topology);
         } else {
            HashSet<Footprint.Cell> cells = new HashSet<>(before.cells());
            cells.addAll(rebuilt.cells());
            HashSet<Long> chunks = new HashSet<>(before.chunks());
            chunks.addAll(rebuilt.chunks());
            return transferGeometry(
               new SpatialRoads.Geometry(
                  rebuilt.segment(),
                  rebuilt.presented(),
                  rebuilt.ribbon(),
                  rebuilt.decks(),
                  Set.copyOf(cells),
                  Set.copyOf(chunks),
                  rebuilt.fixtures(),
                  rebuilt.fittings(),
                  rebuilt.fixtureCells()
               ),
               topology
            );
         }
      } else {
         return transferGeometry(before, topology);
      }
   }

   private static SpatialRoads.Geometry transferGeometry(SpatialRoads.Geometry before, SpatialRoads.Neighbors topology) {
      RoadGraph.Segment road = before.segment();
      if (!topology.transfers(road.edge().alignment())) {
         return before;
      } else {
         HashMap<UUID, SpatialRoads.Geometry> known = new HashMap<>();
         known.put(road.edge().id(), before);
         Function<List<SpatialRoads.Geometry>, List<RoadGraph.Segment>> remember = peers -> {
            for (SpatialRoads.Geometry peer : peers) {
               known.putIfAbsent(peer.segment().edge().id(), peer);
            }

            return peers.stream().map(SpatialRoads.Geometry::segment).toList();
         };
         List<RoadEnvelope.Deck> cuts = LaneTransfers.connected(
               road, node -> remember.apply(topology.at(node)), node -> remember.apply(topology.attached(node)), peer -> {
                  SpatialRoads.Geometry g = known.get(peer.edge().id());
                  return g == null ? peer.ribbon() : g.ribbon();
               }
            )
            .getOrDefault(road.edge().id(), List.of());
         return SpatialRoads.Geometry.withDecks(before, LaneTransfers.clip(before.decks(), cuts));
      }
   }

   private void transferHost(RoadGraph.Node socket, boolean ordinary, Set<UUID> keys) {
      if (socket.socket() != null) {
         for (SpatialRoads.Geometry host : this.neighbors(socket.socket().hostNode())) {
            RoadGraph.Segment road = host.segment();
            if (LaneJunctions.attached(socket, road)) {
               LaneTapers.Lane lane = LaneTapers.lanes(road.edge().profile())
                  .stream()
                  .filter(l -> l.id().equals(socket.socket().lane()))
                  .findFirst()
                  .orElse(null);
               if (lane != null
                  && (
                     ordinary
                        || !RampOptions.outer(new LaneJunctions.Target(road, lane, road.start().id().equals(socket.socket().hostNode()) ? 0.0 : 1.0, 0.0, 0))
                  )) {
                  keys.add(road.edge().alignment());
               }
            }
         }
      }
   }

   private void refreshTransferDependents(RoadGraph.Segment changed) {
      if (this.installingBatch > 0) {
         this.pendingTransferChanges.add(changed);
      } else {
         this.refreshTransferDependents(changed, null);
      }
   }

   private void refreshTransferDependents(RoadGraph.Segment changed, Set<UUID> scanned) {
      if (!this.alignments.containsKey(changed.edge().alignment())) {
         this.transferBranchAlignments.remove(changed.edge().alignment());
      }

      if (!this.socketBranches.isEmpty() || !this.transferHostAlignments.isEmpty()) {
         HashSet<UUID> keys = new HashSet<>();
         UUID alignment = changed.edge().alignment();
         if (this.transferHostAlignments.contains(alignment)) {
            keys.add(alignment);
         }

         if (changed.edge().laneConnector()
            && changed.edge().profile().roadClass() != CrossSection.RoadClass.TURN_LANE
            && changed.edge().form() == null
            && changed.edge().interchange() == null) {
            for (RoadGraph.Node node : List.of(changed.start(), changed.end())) {
               this.transferHost(node, changed.edge().ordinaryGradeConnection(), keys);
            }

            if (!keys.isEmpty()) {
               this.transferBranchAlignments.add(alignment);
            }

            if (scanned != null ? scanned.add(alignment) : this.transferBranchAlignments.contains(alignment)) {
               for (UUID id : this.alignments.getOrDefault(alignment, Set.of())) {
                  RoadGraph.Segment road = this.get(id).segment();

                  for (RoadGraph.Node node : List.of(road.start(), road.end())) {
                     this.transferHost(node, road.edge().ordinaryGradeConnection(), keys);
                  }
               }
            }

            if (!this.alignments.containsKey(alignment)) {
               this.transferBranchAlignments.remove(alignment);
            }
         }

         for (RoadGraph.Node node : List.of(changed.start(), changed.end())) {
            for (UUID id : this.attachedAt(node.id())) {
               RoadGraph.Segment road = this.get(id).segment();
               if (road.edge().laneConnector() && road.edge().profile().roadClass() != CrossSection.RoadClass.TURN_LANE) {
                  for (RoadGraph.Node endpoint : List.of(road.start(), road.end())) {
                     this.transferHost(endpoint, road.edge().ordinaryGradeConnection(), keys);
                  }
               }
            }
         }

         if (this.installingBatch > 0) {
            this.pendingTransfers.addAll(keys);
         } else {
            for (UUID key : keys) {
               this.refreshTransfers(key);
            }
         }
      }
   }

   private void refreshTransfers(UUID alignment) {
      Set<UUID> ids = this.alignments.getOrDefault(alignment, Set.of());
      if (ids.isEmpty()) {
         this.transferHostAlignments.remove(alignment);
      } else {
         HashSet<UUID> branches = new HashSet<>();
         HashSet<UUID> active = new HashSet<>();
         LinkedHashSet<UUID> roots = new LinkedHashSet<>();

         for (UUID id : ids) {
            RoadGraph.Segment road = this.get(id).segment();

            for (RoadGraph.Node node : List.of(road.start(), road.end())) {
               for (UUID branchId : this.attachedAt(node.id())) {
                  SpatialRoads.Geometry branch = this.get(branchId);
                  if (branch != null
                     && branch.segment().edge().laneConnector()
                     && branch.segment().edge().profile().roadClass() != CrossSection.RoadClass.TURN_LANE) {
                     roots.add(id);
                     branches.addAll(this.alignments.getOrDefault(branch.segment().edge().alignment(), Set.of()));
                     HashSet<UUID> branchHosts = new HashSet<>();

                     for (RoadGraph.Node socket : List.of(branch.segment().start(), branch.segment().end())) {
                        this.transferHost(socket, branch.segment().edge().ordinaryGradeConnection(), branchHosts);
                     }

                     active.addAll(branchHosts);
                     if (!branchHosts.isEmpty()) {
                        this.transferBranchAlignments.add(branch.segment().edge().alignment());
                     }
                  }
               }
            }
         }

         if (active.contains(alignment)) {
            this.transferHostAlignments.add(alignment);
         } else {
            this.transferHostAlignments.remove(alignment);
         }

         LinkedHashMap<UUID, List<RoadEnvelope.Deck>> masks = new LinkedHashMap<>();
         HashSet<UUID> visited = new HashSet<>();
         if (active.contains(alignment)) {
            for (UUID root : roots) {
               if (visited.add(root)) {
                  for (SpatialRoads.Geometry member : contactHosts(this.get(root), this::neighbors)) {
                     visited.add(member.segment().edge().id());
                  }

                  LaneTransfers.connected(
                        this.get(root).segment(),
                        node -> this.neighbors(node).stream().map(SpatialRoads.Geometry::segment).toList(),
                        node -> this.topology.attached(node).stream().map(SpatialRoads.Geometry::segment).toList(),
                        roadx -> {
                           SpatialRoads.Geometry gx = this.get(roadx.edge().id());
                           return gx == null ? roadx.ribbon() : gx.ribbon();
                        }
                     )
                     .forEach((id, faces) -> masks.computeIfAbsent(id, k -> new ArrayList<>()).addAll(faces));
               }
            }
         }

         for (UUID id : List.copyOf(ids)) {
            SpatialRoads.Geometry g = this.get(id);
            List<RoadEnvelope.Deck> previous = this.transferMasks.getOrDefault(id, List.of());
            List<RoadEnvelope.Deck> next = List.copyOf(masks.getOrDefault(id, List.of()));
            if (!previous.isEmpty() || !next.isEmpty()) {
               if (next.isEmpty()) {
                  this.transferMasks.remove(id);
               } else {
                  this.transferMasks.put(id, next);
               }

               RoadGraph.Segment road = g.segment();
               List<RoadEnvelope.Deck> raw = LaneTransfers.originalDecks(road, g.ribbon());
               this.byId.put(id, SpatialRoads.Geometry.withDecks(g, LaneTransfers.clip(raw, next)));
               RoadRibbon path = this.trimmed.get(id);
               if (path != null) {
                  this.trimmedDecks.put(id, LaneTransfers.clip(LaneTransfers.originalDecks(road, path), next));
               }

               this.mouthPaint.remove(id);
               this.crossingPaint.remove(id);
               this.roadsideCache.remove(id);
               this.boundaries.remove(id);
               this.vehicleChanged(g.chunks());

               for (long chunk : g.chunks()) {
                  this.terrainChanged(chunk);
               }

               this.refreshLaneDeck(id);
            }
         }

         for (UUID idx : branches) {
            this.refreshLaneDeck(idx);
         }
      }
   }

   private SpatialRoads.Geometry mouthSurface(SpatialRoads.Geometry before) {
      SpatialRoads.Geometry next = mouthGeometry(before, this.topology);
      if (next == before) {
         return before;
      } else {
         RoadGraph.Segment road = before.segment();
         this.byId.put(road.edge().id(), next);
         RoadRibbon clipped = this.trimmed.get(road.edge().id());
         if (clipped != null) {
            RoadRibbon raw = road.ribbon();
            ArrayList<RoadRibbon.Station> rows = new ArrayList<>();

            for (RoadRibbon.Station row : clipped.stations()) {
               RoadRibbon.Station original = raw.station(row.length());
               Point3 center = new Point3(row.center().x(), original.center().y(), row.center().z());
               rows.add(new RoadRibbon.Station(center, row.rightX(), row.rightZ(), row.length(), row.widthScale(), row.widening(), original.crossGrade()));
            }

            RoadRibbon base = new RoadRibbon(
               rows,
               clipped.cycleSpans(),
               clipped.curbRamps(),
               clipped.branchSideAtStart(),
               clipped.branchSideAtEnd(),
               clipped.plainPavement(),
               clipped.crossingPaintGaps()
            );
            RoadRibbon updated = RampMouthSurface.apply(
               base, road, node -> this.neighbors(node).stream().map(SpatialRoads.Geometry::segment).toList(), peer -> {
                  SpatialRoads.Geometry g = this.get(peer.edge().id());
                  return g != null && !peer.edge().alignment().equals(road.edge().alignment()) ? g.ribbon() : peer.ribbon();
               }
            );
            List<RoadEnvelope.Deck> exact = RampMouthSurface.conform(
               RoadEnvelope.decks(updated, road.edge().profile(), road.edge().clearance()),
               updated,
               road,
               node -> this.neighbors(node).stream().map(SpatialRoads.Geometry::segment).toList(),
               peer -> {
                  SpatialRoads.Geometry g = this.get(peer.edge().id());
                  return g != null && !peer.edge().alignment().equals(road.edge().alignment()) ? g.ribbon() : peer.ribbon();
               },
               peer -> {
                  SpatialRoads.Geometry g = this.get(peer.edge().id());
                  return g == null ? RoadEnvelope.decks(peer.ribbon(), peer.edge().profile(), peer.edge().clearance()) : g.decks();
               }
            );
            this.trimmed.put(road.edge().id(), updated);
            this.trimmedDecks.put(road.edge().id(), exact);
         }

         this.boundaries.remove(road.edge().id());

         for (long chunk : next.chunks()) {
            this.terrainChanged(chunk);
         }

         return next;
      }
   }

   private void refreshLaneDeck(UUID id) {
      this.laneDecks.remove(id);
      this.laneMasks.remove(id);
      this.crossingPaint.remove(id);
      this.roadsideCache.remove(id);
      if (this.installingBatch > 0) {
         this.pendingLaneDecks.add(id);
      } else {
         SpatialRoads.Geometry branch = this.get(id);
         if (branch != null) {
            branch = this.mouthSurface(branch);
            this.vehicleChanged(branch.chunks());
            HashMap<Integer, List<RoadEnvelope.Deck>> masks = new HashMap<>();
            List<RoadEnvelope.Deck> faces = this.trimmedDecks.getOrDefault(id, branch.decks());
            List<RoadEnvelope.Deck> transferred = this.transferMasks.getOrDefault(id, List.of());
            if (!transferred.isEmpty()) {
               DeckClipIndex cuts = new DeckClipIndex(transferred);
               ArrayList<RoadEnvelope.Deck> candidates = new ArrayList<>();

               for (RoadEnvelope.Deck face : RoadEnvelope.decks(this.ribbon(id), branch.segment().edge().profile(), branch.segment().edge().clearance())) {
                  candidates.clear();
                  cuts.collect(face.a(), face.b(), face.c(), face.c(), candidates);
                  if (!candidates.isEmpty()) {
                     masks.computeIfAbsent(face.strip(), k -> new ArrayList<>()).addAll(candidates);
                  }
               }
            }

            InterchangeLayout.Piece piece = branch.segment().edge().interchange();
            if (piece != null) {
               HashSet<UUID> neighbors = new HashSet<>();

               for (long chunk : branch.chunks()) {
                  neighbors.addAll(this.in(chunk));
               }

               DeckClipIndex targets = null;
               ArrayList<RoadEnvelope.Deck> nearbyFaces = new ArrayList<>();

               for (UUID other : neighbors.stream().sorted().toList()) {
                  SpatialRoads.Geometry peer = this.get(other);
                  if (peer != null
                     && InterchangeLayout.same(branch.segment().edge(), peer.segment().edge())
                     && InterchangeLayout.suppliesPavement(peer.segment().edge(), branch.segment().edge())) {
                     if (targets == null) {
                        targets = new DeckClipIndex(faces);
                     }

                     boolean transferWalk = branch.segment().edge().profile().roadClass() == CrossSection.RoadClass.RAMP
                        && slowLane(branch, peer, this::neighbors) != null;

                     for (RoadEnvelope.Deck pavement : this.trimmedDecks.getOrDefault(other, peer.decks())) {
                        if (!transferWalk || pavement.contact() != RoadEnvelope.Contact.SIDEWALK) {
                           nearbyFaces.clear();
                           targets.collect(pavement.a(), pavement.b(), pavement.c(), pavement.c(), nearbyFaces);

                           for (RoadEnvelope.Deck facex : nearbyFaces) {
                              if (RoadEnvelope.coplanarOverlap(facex, pavement)) {
                                 masks.computeIfAbsent(facex.strip(), k -> new ArrayList<>()).add(pavement);
                              }
                           }
                        }
                     }
                  }
               }
            }

            if (RailCrossings.railway(branch.segment())) {
               for (RailCrossings.Window opening : branch.segment().edge().crossings()) {
                  SpatialRoads.Geometry peer = this.get(opening.peer());
                  if (peer != null) {
                     for (RoadEnvelope.Deck facexx : faces) {
                        for (RoadEnvelope.Deck pavementx : peer.decks()) {
                           if (RoadEnvelope.coplanarOverlap(facexx, pavementx)) {
                              masks.computeIfAbsent(facexx.strip(), k -> new ArrayList<>()).add(pavementx);
                           }
                        }
                     }
                  }
               }
            }

            HashSet<UUID> hosts = new HashSet<>();

            for (UUID sibling : this.alignments.getOrDefault(branch.segment().edge().alignment(), Set.of())) {
               SpatialRoads.Geometry peer = this.get(sibling);
               if (peer != null) {
                  for (RoadGraph.Node n : List.of(peer.segment().start(), peer.segment().end())) {
                     if (n.socket() != null) {
                        for (UUID key : this.incident(n.socket().hostNode())) {
                           for (SpatialRoads.Geometry member : contactHosts(this.get(key), this::neighbors)) {
                              hosts.add(member.segment().edge().id());
                           }
                        }
                     }
                  }
               }
            }

            SpatialRoads.ContactMemo contacts = this.templatePreview && !hosts.isEmpty() ? new SpatialRoads.ContactMemo() : null;

            for (UUID otherx : hosts.stream().sorted().toList()) {
               this.mouthPaint.remove(otherx);
               this.crossingPaint.remove(otherx);
               this.roadsideCache.remove(otherx);
               SpatialRoads.Geometry host = this.get(otherx);
               if (host != null) {
                  this.vehicleChanged(host.chunks());
                  List<RoadEnvelope.Deck> source = this.trimmedDecks.getOrDefault(otherx, host.decks());
                  Map<RoadEnvelope.Deck, RoadEnvelope.Deck> plane = slowPlane(branch, host, this.ribbon(otherx), this::neighbors);
                  List<RoadEnvelope.Deck> hostFaces = SlowCrossings.atMotorPlane(source, plane);
                  Set<Integer> strips = shared(branch, host, faces, hostFaces, this::neighbors, contacts);
                  if (!strips.isEmpty()
                     && branch.segment().edge().profile().roadClass() == CrossSection.RoadClass.RAMP
                     && slowLane(branch, host, this::neighbors) != null) {
                     hostFaces = SlowCrossings.atMotorPlane(source.stream().filter(f -> f.contact() != RoadEnvelope.Contact.SIDEWALK).toList(), plane);
                  }

                  for (int strip : strips) {
                     masks.computeIfAbsent(strip, k -> new ArrayList<>()).addAll(hostFaces);
                  }
               }
            }

            if (!masks.isEmpty()) {
               RoadGraph.Edge edge = branch.segment().edge();
               this.laneMasks
                  .put(
                     id,
                     (Map<Integer, List<RoadEnvelope.Deck>>)(edge.laneConnector()
                           && edge.profile().roadClass() != CrossSection.RoadClass.TURN_LANE
                           && edge.form() == null
                           && edge.interchange() == null
                        ? RampMouthSurface.renderMasks(this.ribbon(id), edge.profile(), faces, masks)
                        : masks)
                  );
               List<RoadEnvelope.Deck> result = LaneJunctions.clipAll(faces, masks);
               this.laneDecks.put(id, List.copyOf(result));
            }
         }
      }
   }

   private void refreshLaneAlignment(UUID alignment) {
      if (this.installingBatch > 0) {
         this.pendingLaneAlignments.add(alignment);
      } else {
         for (UUID id : this.alignments.getOrDefault(alignment, Set.of())) {
            this.refreshLaneDeck(id);
         }
      }
   }

   void gatherHubs(SpatialRoads.Geometry geometry, Set<RoadJunctions.Hub> result) {
      for (RoadGraph.Node n : List.of(geometry.segment().start(), geometry.segment().end())) {
         RoadJunctions.Hub hub = this.hubs.get(n.id());
         if (hub != null) {
            result.add(hub);
         }
      }
   }

   private static long sectionKind(RoadGraph.Segment road) {
      RoadGraph.Edge e = road.edge();
      if (e.form() == null
         && e.interchange() == null
         && e.toll() == null
         && e.rail().sources().isEmpty()
         && !e.tapers().stream().anyMatch(span -> !span.temporary())
         && (e.profile().roadClass() == CrossSection.RoadClass.ORDINARY || e.profile().roadClass() == CrossSection.RoadClass.HIGHWAY)) {
         int forward = 0;
         int reverse = 0;

         for (CrossSection.Band b : e.profile().bands()) {
            if (b.kind() == CrossSection.Kind.MOTOR || b.kind() == CrossSection.Kind.BUS) {
               if (b.direction() == CrossSection.Flow.FORWARD) {
                  forward++;
               } else if (b.direction() == CrossSection.Flow.REVERSE) {
                  reverse++;
               }
            }
         }

         return (long)Math.min(forward, reverse) << 32 | Math.max(forward, reverse);
      } else {
         return -1L;
      }
   }

   private Set<UUID> sectionDependents(RoadGraph.Segment road) {
      long kind = sectionKind(road);
      return kind >= 0L && !this.sectionKinds.isEmpty() && (this.sectionKinds.size() != 1 || !this.sectionKinds.containsKey(kind))
         ? SectionTransitions.dependents(road, node -> this.incident(node).stream().map(key -> this.get(key).segment()).toList())
         : Set.of();
   }

   private static boolean fixedEnd(RoadGraph.Segment road, boolean start) {
      RoadGraph.Edge edge = road.edge();
      if (!edge.structure().tunnel() && (edge.structure() != RoadGraph.Structure.ELEVATED || edge.profile().bridge().type() == BridgeDesign.Type.STANDARD)) {
         List<RoadCut.Span> spans = edge.excavation().spans();
         if (spans.isEmpty()) {
            return false;
         } else {
            RoadCut.Span span = spans.get(start ? 0 : spans.size() - 1);
            return (span.roof() || span.left() > 0.0 || span.right() > 0.0) && (start ? span.from() < 1.0E-6 : span.to() >= road.ribbon().length() - 1.0E-6);
         }
      } else {
         return true;
      }
   }

   private static boolean joinsStructure(RoadGraph.Segment road, boolean start, RoadGraph.Segment other, boolean otherStart) {
      return road.edge().form() == null
            && other.edge().form() == null
            && road.edge().interchange() == null
            && other.edge().interchange() == null
            && !road.edge().laneConnector()
            && !other.edge().laneConnector()
            && road.edge().toll() == null
            && other.edge().toll() == null
            && road.edge().rail().sources().isEmpty()
            && other.edge().rail().sources().isEmpty()
            && !road.edge().alignment().equals(other.edge().alignment())
         ? fixedEnd(road, start) != fixedEnd(other, otherStart)
         : false;
   }

   private RoadRibbon joinEnd(RoadRibbon path, RoadGraph.Segment road, boolean start) {
      RoadGraph.Node node = start ? road.start() : road.end();
      Set<UUID> neighbors = this.incident(node.id());
      if (neighbors.size() == 2 && node.socket() == null && road.edge().toll() == null && road.edge().rail().sources().isEmpty()) {
         UUID otherId = neighbors.stream().filter(id -> !id.equals(road.edge().id())).findFirst().orElseThrow();
         RoadGraph.Segment other = this.get(otherId).segment();
         if (!InterchangeLayout.same(road.edge(), other.edge()) && other.edge().toll() == null && other.edge().rail().sources().isEmpty()) {
            RoadJunctions.Arm mate = RoadJunctions.Arm.at(other, node);
            boolean otherStart = mate.starts();
            RoadRibbon.Station frame = mate.ribbon().station(otherStart ? 0.0 : mate.ribbon().length());
            if (road.edge().form() == null && other.edge().form() == null && road.edge().interchange() == null && other.edge().interchange() == null) {
               path = MedianTransitions.join(path, road.edge().profile(), start, other.edge().profile(), start == otherStart, frame);
            }

            RoadRibbon.Station end = path.stations().get(start ? 0 : path.stations().size() - 1);
            double sign = start == otherStart ? -1.0 : 1.0;
            double x = frame.rightX() * sign;
            double z = frame.rightZ() * sign;
            if (!this.accessHostIds.isEmpty()) {
               SpatialRoads.AccessFrame fixed = this.accessContinuation(other, node, new HashSet<>(Set.of(road.edge().id())), 0.0);
               if (fixed != null) {
                  return savedAccessSurface(road) ? path : this.joinSavedEnd(path, road, start, fixed.x() * sign, fixed.z() * sign);
               }

               SpatialRoads.AccessFrame carried = this.accessContinuation(road, node, new HashSet<>(Set.of(other.edge().id())), 0.0);
               if (carried != null && !savedAccessSurface(road)) {
                  return this.joinSavedEnd(path, road, !start, carried.x(), carried.z());
               }
            }

            double dot = end.rightX() * x + end.rightZ() * z;
            if (dot > 0.9999999999 || 1.0 + dot < 1.0E-6) {
               return path;
            } else if (dot > Math.cos(Math.PI / 6) && joinsStructure(road, start, other, otherStart)) {
               return fixedEnd(road, start) ? path : meetFrame(path, road, start, x, z, null);
            } else {
               double nx = (end.rightX() + x) / (1.0 + dot);
               double nz = (end.rightZ() + z) / (1.0 + dot);
               double half = Math.max(road.edge().profile().width(), other.edge().profile().width()) * 0.5;
               double reach = half * Math.abs(end.rightX() * z - end.rightZ() * x) / (1.0 + dot);
               ArrayList<RoadRibbon.Station> stations = new ArrayList<>(path.stations());
               int last = stations.size() - 1;
               double room = stations.get(last).length() - stations.get(0).length();
               RoadJunctions.Hub farHub = this.hubs.get((otherStart ? other.end() : other.start()).id());
               double otherRoom = mate.ribbon().length() - (farHub == null ? 0.0 : farHub.cuts().getOrDefault(otherId, 0.0));
               if (!(reach >= room) && !(reach >= otherRoom)) {
                  RoadRibbon.Station joint = new RoadRibbon.Station(end.center(), nx, nz, end.length(), end.widthScale(), end.widening(), end.crossGrade());
                  stations.set(start ? 0 : last, joint);
                  double blend = Math.min(room, Math.max(reach * 1.5, Math.min(half, room / 3.0)));
                  double distance = end.length() + (start ? 1 : -1) * blend;
                  if (start ? stations.get(1).length() > distance + 1.0E-7 : stations.get(last - 1).length() < distance - 1.0E-7) {
                     stations.add(start ? 1 : last, path.station(distance));
                  }

                  return new RoadRibbon(
                     stations,
                     path.cycleSpans(),
                     path.curbRamps(),
                     path.branchSideAtStart(),
                     path.branchSideAtEnd(),
                     path.plainPavement(),
                     path.crossingPaintGaps()
                  );
               } else {
                  return path;
               }
            }
         } else {
            return path;
         }
      } else {
         return path;
      }
   }

   private static boolean savedAccessSurface(RoadGraph.Segment road) {
      RoadForm form = road.edge().form();
      return form != null && form.kind() == RoadForm.Kind.ACCESS_HOST && !form.faces().isEmpty();
   }

   private static boolean ordinaryWork(RoadGraph.Segment road) {
      RoadGraph.Edge e = road.edge();
      return e.form() == null
         && e.interchange() == null
         && e.toll() == null
         && e.rail().sources().isEmpty()
         && e.profile().roadClass() == CrossSection.RoadClass.ORDINARY;
   }

   private RoadRibbon sourceRibbon(RoadGraph.Segment road) {
      SpatialRoads.Geometry g = this.get(road.edge().id());
      return g == null ? road.ribbon() : g.ribbon();
   }

   private boolean workContinuation(RoadGraph.Segment one, RoadGraph.Segment two, RoadGraph.Node node) {
      if (ordinaryWork(one) && ordinaryWork(two) && node.socket() == null && (node.curveCut() || one.edge().alignment().equals(two.edge().alignment()))) {
         boolean a = one.start().id().equals(node.id());
         boolean b = two.start().id().equals(node.id());
         if (!DrawnAccess.sameSpecification(one.edge().profile(), two.edge().profile(), a == b)) {
            return false;
         } else {
            RoadRibbon first = this.sourceRibbon(one);
            RoadRibbon second = this.sourceRibbon(two);
            RoadRibbon.Station x = first.station(a ? 0.0 : first.length());
            RoadRibbon.Station y = second.station(b ? 0.0 : second.length());
            return (a == b ? -1 : 1) * (x.rightX() * y.rightX() + x.rightZ() * y.rightZ()) > Math.cos(Math.PI / 6);
         }
      } else {
         return false;
      }
   }

   private static double accessBlend(RoadRibbon path, CrossSection profile, boolean start, double x, double z) {
      RoadRibbon.Station row = path.station(start ? 0.0 : path.length());
      double dot = row.rightX() * x + row.rightZ() * z;
      if (dot <= 1.0E-6) {
         return Double.POSITIVE_INFINITY;
      } else {
         double half = profile.width() / 2.0;
         double radius = Math.max(row.at(-half).distance(row.center()), row.at(half).distance(row.center()));
         double reach = radius * Math.abs(row.rightX() * z - row.rightZ() * x) / dot;
         return Math.max(reach * 1.5, half);
      }
   }

   private SpatialRoads.AccessFrame accessContinuation(RoadGraph.Segment road, RoadGraph.Node at, Set<UUID> visited, double distance) {
      if (visited.add(road.edge().id()) && visited.size() <= 32) {
         RoadRibbon path = this.sourceRibbon(road);
         boolean start = road.start().id().equals(at.id());
         if (savedAccessSurface(road)) {
            RoadRibbon.Station row = path.station(start ? 0.0 : path.length());
            return new SpatialRoads.AccessFrame(row.rightX(), row.rightZ());
         } else if (ordinaryWork(road)
            && !(path.length() >= road.edge().profile().width() * 2.0)
            && !(distance + path.length() > road.edge().profile().width() * 8.0)) {
            RoadGraph.Node far = start ? road.end() : road.start();
            Set<UUID> adjacent = this.incident(far.id());
            if (far.socket() == null && adjacent.size() == 2) {
               RoadGraph.Segment peer = this.get(adjacent.stream().filter(id -> !id.equals(road.edge().id())).findFirst().orElseThrow()).segment();
               if (!savedAccessSurface(peer) && !this.workContinuation(road, peer, far)) {
                  return null;
               } else {
                  SpatialRoads.AccessFrame fixed = this.accessContinuation(peer, far, visited, distance + path.length());
                  if (fixed == null) {
                     return null;
                  } else {
                     int sign = !start == peer.start().id().equals(far.id()) ? -1 : 1;
                     double x = fixed.x() * sign;
                     double z = fixed.z() * sign;
                     double blend = accessBlend(path, road.edge().profile(), !start, x, z);
                     return Double.isFinite(blend) && path.length() < blend ? new SpatialRoads.AccessFrame(x, z) : null;
                  }
               }
            } else {
               return null;
            }
         } else {
            return null;
         }
      } else {
         return null;
      }
   }

   private boolean accessCarryRoom(RoadGraph.Segment road, boolean start, double x, double z) {
      HashSet<UUID> seen = new HashSet<>();
      double distance = 0.0;
      double budget = road.edge().profile().width() * 8.0;

      while (seen.add(road.edge().id()) && seen.size() <= 32) {
         RoadRibbon path = this.sourceRibbon(road);
         double blend = accessBlend(path, road.edge().profile(), start, x, z);
         if (!Double.isFinite(blend)) {
            return false;
         }

         if (path.length() >= blend) {
            return true;
         }

         distance += path.length();
         if (distance > budget) {
            return false;
         }

         RoadGraph.Node far = start ? road.end() : road.start();
         Set<UUID> adjacent = this.incident(far.id());
         if (adjacent.size() == 1) {
            return true;
         }

         if (far.socket() != null || adjacent.size() != 2) {
            return false;
         }

         UUID roadId = road.edge().id();
         RoadGraph.Segment peer = this.get(adjacent.stream().filter(id -> !id.equals(roadId)).findFirst().orElseThrow()).segment();
         if (!this.workContinuation(road, peer, far)) {
            return false;
         }

         boolean peerStart = peer.start().id().equals(far.id());
         int sign = !start == peerStart ? -1 : 1;
         x *= sign;
         z *= sign;
         road = peer;
         start = peerStart;
      }

      return false;
   }

   private Set<UUID> accessJoinDependents(RoadGraph.Segment changed) {
      if (this.accessHostIds.isEmpty() && !savedAccessSurface(changed)) {
         return Set.of();
      } else if (!ordinaryWork(changed) && !savedAccessSurface(changed)) {
         return Set.of();
      } else {
         ArrayDeque<RoadGraph.Segment> queue = new ArrayDeque<>();
         LinkedHashSet<UUID> seen = new LinkedHashSet<>();
         boolean anchored = savedAccessSurface(changed);
         if (this.get(changed.edge().id()) != null) {
            queue.add(changed);
         }

         for (RoadGraph.Node node : List.of(changed.start(), changed.end())) {
            for (UUID id : this.incident(node.id())) {
               queue.add(this.get(id).segment());
            }
         }

         while (!queue.isEmpty() && seen.size() < 64) {
            RoadGraph.Segment road = queue.removeFirst();
            if (seen.add(road.edge().id())) {
               if (savedAccessSurface(road)) {
                  anchored = true;
               } else if (ordinaryWork(road) && (road == changed || !(this.sourceRibbon(road).length() >= road.edge().profile().width() * 2.0))) {
                  for (RoadGraph.Node node : List.of(road.start(), road.end())) {
                     Set<UUID> adjacent = this.incident(node.id());
                     if (node.socket() == null && adjacent.size() == 2) {
                        for (UUID id : adjacent) {
                           if (!id.equals(road.edge().id())) {
                              RoadGraph.Segment peer = this.get(id).segment();
                              if (savedAccessSurface(peer) || this.workContinuation(road, peer, node)) {
                                 queue.add(peer);
                              }
                           }
                        }
                     }
                  }
               }
            }
         }

         return anchored ? Set.copyOf(seen) : Set.of();
      }
   }

   private void refreshAccessJoins(Collection<UUID> affected) {
      this.pendingAccessJoins.addAll(affected);
      if (this.installingBatch <= 0) {
         this.flushAccessJoins();
      }
   }

   private void flushAccessJoins() {
      LinkedHashMap<UUID, RoadGraph.Node> nodes = new LinkedHashMap<>();

      for (UUID id : this.pendingAccessJoins) {
         SpatialRoads.Geometry g = this.get(id);
         if (g != null) {
            for (RoadGraph.Node node : List.of(g.segment().start(), g.segment().end())) {
               nodes.put(node.id(), node);
            }
         }
      }

      this.pendingAccessJoins.clear();

      for (RoadGraph.Node node : nodes.values()) {
         this.refreshNode(node);
      }
   }

   private boolean hasAccessJoin(RoadGraph.Segment road) {
      if (!this.accessHostIds.isEmpty() && ordinaryWork(road)) {
         for (RoadGraph.Node node : List.of(road.start(), road.end())) {
            Set<UUID> adjacent = this.incident(node.id());
            if (node.socket() == null && adjacent.size() == 2) {
               RoadGraph.Segment peer = this.get(adjacent.stream().filter(id -> !id.equals(road.edge().id())).findFirst().orElseThrow()).segment();
               if (this.accessContinuation(peer, node, new HashSet<>(Set.of(road.edge().id())), 0.0) != null
                  || this.accessContinuation(road, node, new HashSet<>(Set.of(peer.edge().id())), 0.0) != null) {
                  return true;
               }
            }
         }

         return false;
      } else {
         return false;
      }
   }

   private SpatialRoads.Geometry withCoverage(SpatialRoads.Geometry g, Set<Footprint.Cell> cells, Set<Long> chunks) {
      if (g.cells().equals(cells) && g.chunks().equals(chunks)) {
         return g;
      } else {
         HashSet<Long> allChunks = new HashSet<>(g.chunks());
         allChunks.addAll(chunks);
         UUID id = g.segment().edge().id();

         for (long chunk : allChunks) {
            if (chunks.contains(chunk) != g.chunks().contains(chunk)) {
               if (chunks.contains(chunk)) {
                  this.byChunk.computeIfAbsent(chunk, k -> new HashSet<>()).add(id);
               } else {
                  Set<UUID> ids = this.byChunk.get(chunk);
                  if (ids != null) {
                     ids.remove(id);
                     if (ids.isEmpty()) {
                        this.byChunk.remove(chunk);
                     }
                  }
               }

               this.revisions.put(chunk, this.serial.incrementAndGet());
               this.lightRevisions.putIfAbsent(chunk, 0L);
               this.columnStamps.remove(chunk);
            }
         }

         this.vehicleChanged(allChunks);
         SpatialRoads.Geometry result = new SpatialRoads.Geometry(
            g.segment(), g.presented(), g.ribbon(), g.decks(), Set.copyOf(cells), Set.copyOf(chunks), g.fixtures(), g.fittings(), g.fixtureCells()
         );
         this.byId.put(id, result);
         return result;
      }
   }

   private SpatialRoads.Geometry resetJoinedCoverage(SpatialRoads.Geometry g) {
      SpatialRoads.Coverage base = this.accessBaseCoverage.remove(g.segment().edge().id());
      return base == null ? g : this.withCoverage(g, base.cells(), base.chunks());
   }

   private SpatialRoads.Geometry includeJoinedCoverage(SpatialRoads.Geometry g, List<RoadEnvelope.Deck> decks) {
      UUID id = g.segment().edge().id();
      SpatialRoads.Coverage base = this.accessBaseCoverage.getOrDefault(id, new SpatialRoads.Coverage(g.cells(), g.chunks()));
      HashSet<Footprint.Cell> cells = new HashSet<>(base.cells());

      for (RoadEnvelope.Deck deck : decks) {
         Footprint.visit(new Footprint.Triangle(deck.a(), deck.b(), deck.c()), cells, 16384);
      }

      if (cells.size() == base.cells().size()) {
         return this.resetJoinedCoverage(g);
      } else {
         this.accessBaseCoverage.putIfAbsent(id, base);
         HashSet<Long> chunks = new HashSet<>(base.chunks());
         RoadGraph.Segment road = g.segment();
         RoadGraph.Edge edge = road.edge();
         int radius = (int)Math.ceil(Math.max(edge.leftBoundary().maximumReach(), edge.rightBoundary().maximumReach()));
         if (edge.structure().excavated()) {
            radius = Math.max(2, radius);
         }

         if (edge.profile().bands().stream().anyMatch(b -> b.planting() != CrossSection.Planting.NONE)) {
            radius = Math.max(5, radius);
         }

         for (Footprint.Cell cell : cells) {
            if (!base.cells().contains(cell)) {
               for (int cx = cell.x() - radius >> 4; cx <= cell.x() + radius >> 4; cx++) {
                  for (int cz = cell.z() - radius >> 4; cz <= cell.z() + radius >> 4; cz++) {
                     chunks.add(ChunkPos.asLong(cx, cz));
                  }
               }
            }
         }

         return this.withCoverage(g, cells, chunks);
      }
   }

   private RoadRibbon joinSavedEnd(RoadRibbon path, RoadGraph.Segment road, boolean start, double x, double z) {
      return meetFrame(path, road, start, x, z, this);
   }

   private static RoadRibbon meetFrame(RoadRibbon path, RoadGraph.Segment road, boolean start, double x, double z, SpatialRoads access) {
      RoadRibbon.Station end = path.stations().get(start ? 0 : path.stations().size() - 1);
      double dx = x - end.rightX();
      double dz = z - end.rightZ();
      if (Math.hypot(dx, dz) < 1.0E-10) {
         return path;
      } else {
         double dot = end.rightX() * x + end.rightZ() * z;
         if (dot <= 1.0E-6) {
            return path;
         } else {
            double half = road.edge().profile().width() / 2.0;
            double radius = Math.max(end.at(-half).distance(end.center()), end.at(half).distance(end.center()));
            double reach = radius * Math.abs(end.rightX() * z - end.rightZ() * x) / dot;
            double room = path.length() - path.stations().get(0).length();
            double desired = Math.max(reach * 1.5, half);
            boolean whole = room < desired && access != null && access.accessCarryRoom(road, start, x, z);
            if (whole) {
               List<RoadRibbon.Station> stations = path.stations()
                  .stream()
                  .map(rowx -> new RoadRibbon.Station(rowx.center(), x, z, rowx.length(), rowx.widthScale(), rowx.widening(), rowx.crossGrade()))
                  .toList();
               return new RoadRibbon(
                  stations,
                  path.cycleSpans(),
                  path.curbRamps(),
                  path.branchSideAtStart(),
                  path.branchSideAtEnd(),
                  path.plainPavement(),
                  path.crossingPaintGaps()
               );
            } else if (room <= reach) {
               return path;
            } else {
               double blend = Math.min(room, desired);
               TreeMap<Double, RoadRibbon.Station> rows = new TreeMap<>();

               for (RoadRibbon.Station row : path.stations()) {
                  rows.put(row.length(), row);
               }

               for (double fraction : new double[]{0.5, 1.0}) {
                  double d = end.length() + (start ? 1 : -1) * blend * fraction;
                  rows.put(d, path.station(d));
               }

               ArrayList<RoadRibbon.Station> stations = new ArrayList<>(rows.size());

               for (RoadRibbon.Station row : rows.values()) {
                  double distance = Math.abs(row.length() - end.length());
                  if (distance >= blend) {
                     stations.add(row);
                  } else {
                     double weight = 1.0 - distance / blend;
                     stations.add(
                        new RoadRibbon.Station(
                           row.center(),
                           row.rightX() + dx * weight,
                           row.rightZ() + dz * weight,
                           row.length(),
                           row.widthScale(),
                           row.widening(),
                           row.crossGrade()
                        )
                     );
                  }
               }

               return new RoadRibbon(
                  stations,
                  path.cycleSpans(),
                  path.curbRamps(),
                  path.branchSideAtStart(),
                  path.branchSideAtEnd(),
                  path.plainPavement(),
                  path.crossingPaintGaps()
               );
            }
         }
      }
   }

   private static boolean plainApproach(RoadGraph.Edge e) {
      return !e.profile().roadClass().connector()
         && e.interchange() == null
         && e.form() == null
         && e.toll() == null
         && e.rail().sources().isEmpty()
         && e.tapers().isEmpty();
   }

   private boolean approachJoin(SpatialRoads.ApproachPiece previous, RoadGraph.Segment next, boolean along) {
      RoadGraph.Segment road = previous.road();
      RoadGraph.Edge a = road.edge();
      RoadGraph.Edge b = next.edge();
      boolean flip = along != previous.starts();
      if (!flip && workCut(road, previous.far()) && a.alignment().equals(b.alignment()) && a.profile().sameBaseAs(b.profile())) {
         return true;
      } else if (plainApproach(a)
         && plainApproach(b)
         && a.profile().roadClass() == b.profile().roadClass()
         && DrawnAccess.sameSpecification(a.profile(), b.profile(), flip)) {
         RoadRibbon one = this.get(a.id()).ribbon();
         RoadRibbon two = this.get(b.id()).ribbon();
         RoadRibbon.Station x = one.station(previous.starts() ? one.length() : 0.0);
         RoadRibbon.Station y = two.station(along ? 0.0 : two.length());
         if (x.widening() == null && y.widening() == null) {
            double dot = x.rightX() * y.rightX() + x.rightZ() * y.rightZ();
            return (flip ? -dot : dot) > Math.cos(Math.PI / 6) * Math.hypot(x.rightX(), x.rightZ()) * Math.hypot(y.rightX(), y.rightZ());
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   private List<SpatialRoads.ApproachPiece> approachChain(RoadJunctions.Arm arm) {
      RoadGraph.Segment first = arm.segment();
      SpatialRoads.ApproachPiece current = new SpatialRoads.ApproachPiece(first, arm.starts());
      ArrayList<SpatialRoads.ApproachPiece> sections = new ArrayList<>();
      sections.add(current);
      HashSet<UUID> seen = new HashSet<>();
      seen.add(first.edge().id());
      double length = arm.ribbon().length();

      while (length < 64.0 && sections.size() < 128) {
         RoadGraph.Node node = current.far();
         if (node.socket() != null || node.oneSide() || this.incident(node.id()).size() != 2) {
            break;
         }

         RoadGraph.Segment next = null;

         for (UUID id : this.incident(node.id())) {
            if (seen.add(id)) {
               next = this.get(id).segment();
            }
         }

         if (next == null) {
            break;
         }

         boolean along = next.start().id().equals(node.id());
         if (!this.approachJoin(current, next, along)) {
            break;
         }

         current = new SpatialRoads.ApproachPiece(next, along);
         sections.add(current);
         length += this.get(next.edge().id()).ribbon().length();
      }

      return sections;
   }

   RoadJunctions.Arm extendApproach(RoadJunctions.Arm arm) {
      List<SpatialRoads.ApproachPiece> sections = this.approachChain(arm);
      if (sections.size() == 1) {
         return arm;
      } else {
         if (!arm.starts()) {
            Collections.reverse(sections);
         }

         ArrayList<RoadRibbon.Station> rows = new ArrayList<>();
         double offset = 0.0;

         for (SpatialRoads.ApproachPiece section : sections) {
            RoadRibbon path = this.get(section.road().edge().id()).ribbon();
            List<RoadRibbon.Station> stations = path.stations();
            boolean flip = section.starts() != arm.starts();
            int sign = flip ? -1 : 1;

            for (int j = rows.isEmpty() ? 0 : 1; j < stations.size(); j++) {
               RoadRibbon.Station st = stations.get(flip ? stations.size() - 1 - j : j);
               rows.add(
                  new RoadRibbon.Station(
                     st.center(),
                     sign * st.rightX(),
                     sign * st.rightZ(),
                     offset + (flip ? path.length() - st.length() : st.length()),
                     st.widthScale(),
                     st.widening(),
                     sign * st.crossGrade()
                  )
               );
            }

            offset += path.length();
         }

         return new RoadJunctions.Arm(arm.segment(), new RoadRibbon(rows), arm.starts(), arm.x(), arm.z());
      }
   }

   void addLandingBounds(RoadJunctions.Hub hub, Set<RoadEnvelope.Deck> bounds) {
      double height = 0.0;

      for (UUID id : this.crossingSections.getOrDefault(hub.node().id(), Set.of())) {
         SpatialRoads.Passage opening = this.passages.get(id).get(hub.node().id());
         SpatialRoads.Geometry geometry = this.get(id);

         for (int side : opening.landingSides()) {
            height = Math.max(height, RoadEnvelope.landingBounds(bounds, geometry.ribbon(), geometry.segment().edge().profile(), opening.landing(), side));
         }
      }

      if (height != 0.0) {
         Point3 rise = new Point3(0.0, height, 0.0);

         for (RoadEnvelope.Deck face : hub.deck()) {
            if (face.strip() == -2) {
               bounds.add(new RoadEnvelope.Deck(face.a().add(rise), face.b().add(rise), face.c().add(rise), 0.0, 0, height + face.thickness()));
            }
         }
      }
   }

   private RoadRibbon applyPassages(UUID id, RoadGraph.Segment road, RoadRibbon path) {
      for (SpatialRoads.Passage opening : this.passages.getOrDefault(id, Map.of()).values()) {
         DoublePredicate side = offset -> RoadJunctions.onBranchSide(opening.arm(), opening.flip() ? -offset : offset, opening.branch());

         for (int sign : opening.landingSides()) {
            path = path.withSidewalkLanding(road.edge().profile(), opening.landing(), sign);
         }

         if (opening.zebra()) {
            path = path.withCrossingRange(road.edge().profile(), opening.from(), opening.to(), side);
         }

         path = path.withPlainBusPavement(road.edge().profile(), opening.plainFrom(), opening.plainTo(), side);
         if (opening.lead() != null) {
            path = path.withApproach(opening.lead());
         }
      }

      return path;
   }

   private Set<UUID> updatePassages(RoadGraph.Node n, Set<UUID> roads, RoadJunctions.Hub hub) {
      HashSet<UUID> changed = new HashSet<>(roads);
      Set<UUID> old = this.crossingSections.remove(n.id());
      if (old != null) {
         for (UUID id : old) {
            Map<UUID, SpatialRoads.Passage> map = this.passages.get(id);
            map.remove(n.id());
            if (map.isEmpty()) {
               this.passages.remove(id);
            }

            if (this.get(id) != null) {
               changed.add(id);
            }
         }
      }

      if (hub != null && !hub.paint().isEmpty()) {
         List<RoadJunctions.Arm> arms = roads.stream().map(idx -> RoadJunctions.Arm.at(this.get(idx).segment(), n)).toList();
         List<RoadJunctions.Arm> sides = RoadJunctions.sideBranches(n, arms);
         RoadJunctions.Arm branch = sides.size() == 1 ? sides.get(0) : null;
         Map<UUID, JunctionMarkings.ThroughWalk> through = JunctionMarkings.throughWalks(arms);
         boolean estate = RoadJunctions.estateBranches(arms, sides);
         Iterator var11 = arms.iterator();

         while (true) {
            RoadJunctions.Arm arm;
            List<Integer> landingSides;
            boolean main;
            double cut;
            double end;
            boolean zebra;
            boolean bus;
            double stop;
            double plainEnd;
            boolean carry;
            double openingStart;
            List<SpatialRoads.ApproachPiece> chain;
            while (true) {
               if (!var11.hasNext()) {
                  return changed;
               }

               arm = (RoadJunctions.Arm)var11.next();
               UUID approachId = arm.segment().edge().id();
               landingSides = through.values().stream().map(w -> w.side(approachId)).filter(side -> side != 0).toList();
               main = !sides.isEmpty() && !sides.contains(arm);
               cut = hub.cuts().get(arm.segment().edge().id());
               end = JunctionMarkings.crossingEnd(arm.segment(), arm.starts(), cut);
               zebra = !main && end > cut;
               bus = (!estate || !main) && arm.segment().edge().profile().bands().stream().anyMatch(b -> b.kind() == CrossSection.Kind.BUS);
               stop = main ? cut + 0.225 : JunctionMarkings.stopDistance(arm.segment(), arm.starts(), cut);
               plainEnd = stop + 0.225;
               carry = (!estate || !main) && arm.ribbon().length() < plainEnd + 12.0 && RoadPaint.hasAuthoredLines(arm.segment().edge());
               if (zebra || bus || carry || !landingSides.isEmpty()) {
                  openingStart = JunctionMarkings.passageStart(cut, end);
                  chain = this.approachChain(arm);
                  double length = 0.0;

                  for (SpatialRoads.ApproachPiece piece : chain) {
                     length += this.get(piece.road().edge().id()).ribbon().length();
                  }

                  if (!(end > length)) {
                     break;
                  }

                  zebra = false;
                  if (!landingSides.isEmpty() || bus || carry) {
                     break;
                  }
               }
            }

            double behind = 0.0;

            for (SpatialRoads.ApproachPiece piece : chain) {
               RoadGraph.Segment road = piece.road();
               boolean starts = piece.starts();
               boolean flip = starts != arm.starts();
               UUID id = road.edge().id();
               double span = this.get(id).ribbon().length();
               double from = starts ? openingStart - behind : span + behind - end;
               double to = starts ? end - behind : span + behind - openingStart;
               double plainFrom = starts ? -behind : span + behind - plainEnd;
               double plainTo = starts ? plainEnd - behind : span + behind;
               double landing = starts ? cut - behind : span + behind - cut;
               RoadRibbon.Approach lead = null;
               if (carry && behind > 0.0 && behind < plainEnd + 12.0 && behind + span > plainEnd) {
                  int side = main && branch != null ? (RoadJunctions.onBranchSide(arm, 1.0, branch) ? 1 : -1) : 0;
                  lead = new RoadRibbon.Approach(starts, starts ? stop - behind : span + behind - stop, flip ? -side : side);
               }

               if (lead != null
                  || zebra && from < span + 1.5 && to > -1.5
                  || bus && plainFrom < span && plainTo > 0.0
                  || !landingSides.isEmpty() && landing < span + 1.5 && landing > -1.5) {
                  List<Integer> localSides = flip ? landingSides.stream().map(x -> -x).toList() : landingSides;
                  this.passages
                     .computeIfAbsent(id, k -> new HashMap<>())
                     .put(n.id(), new SpatialRoads.Passage(from, to, plainFrom, plainTo, zebra, landing, localSides, arm, branch, flip, lead));
                  this.crossingSections.computeIfAbsent(n.id(), k -> new HashSet<>()).add(id);
                  changed.add(id);
               }

               behind += span;
            }
         }
      } else {
         return changed;
      }
   }

   private int mainBranchSide(RoadGraph.Segment road, RoadJunctions.Hub hub) {
      if (hub != null && hub.node().oneSide()) {
         List<RoadJunctions.Arm> arms = hub.cuts().keySet().stream().map(id -> RoadJunctions.Arm.at(this.get(id).segment(), hub.node())).toList();
         List<RoadJunctions.Arm> sides = RoadJunctions.sideBranches(hub.node(), arms);
         if (!sides.isEmpty() && !sides.stream().anyMatch(a -> a.segment().edge().id().equals(road.edge().id()))) {
            boolean estate = RoadJunctions.estateBranches(arms, sides);
            if (sides.size() > 1) {
               return estate ? 3 : 0;
            } else {
               boolean right = RoadJunctions.onBranchSide(RoadJunctions.Arm.at(road, hub.node()), 1.0, sides.get(0));
               if (estate) {
                  return right ? 2 : -2;
               } else {
                  return right ? 1 : -1;
               }
            }
         } else {
            return 0;
         }
      } else {
         return 0;
      }
   }

   private void refresh(RoadGraph.Node n, UUID changedAlignment) {
      if (this.installingBatch > 0) {
         SpatialRoads.PendingNode prior = this.pendingNodes.get(n.id());
         Set<UUID> alignments = (Set<UUID>)(prior == null ? new HashSet<>() : prior.alignments());
         alignments.add(changedAlignment);
         this.pendingNodes.put(n.id(), new SpatialRoads.PendingNode(n, alignments));
      } else {
         this.railApproaches.junctionChanged(this, this.incident(n.id()), changedAlignment, this.serial);
         this.refreshNode(n);
         this.refreshFarApproaches(n, new HashSet<>());
      }
   }

   private void refreshFarApproaches(RoadGraph.Node n, Set<UUID> refreshed) {
      for (UUID id : this.incident(n.id())) {
         SpatialRoads.Geometry g = this.get(id);
         if (!(g.ribbon().length() >= 64.0)) {
            RoadJunctions.Arm arm = RoadJunctions.Arm.at(g.segment(), n);
            List<SpatialRoads.ApproachPiece> chain = this.approachChain(arm);
            RoadGraph.Node far = chain.get(chain.size() - 1).far();
            if (!far.id().equals(n.id()) && this.incident(far.id()).size() >= 3 && refreshed.add(far.id())) {
               this.refreshNode(far);
            }
         }
      }
   }

   private void refreshNode(RoadGraph.Node n) {
      this.refreshApproaches(this.refreshHub(n));
   }

   private SpatialRoads.NodeRefresh refreshHub(RoadGraph.Node n) {
      Set<UUID> roads = this.incident.getOrDefault(n.id(), Set.of());

      for (UUID id : roads) {
         RoadGraph.Edge edge = this.get(id).segment().edge();
         if (Roundabouts.ring(edge.profile())) {
            this.pendingRingSigns.add(edge.alignment());
         }
      }

      RoadGraph.Edge first = roads.isEmpty() ? null : this.get(roads.iterator().next()).segment().edge();
      boolean internal = first != null
         && first.interchange() != null
         && roads.stream().allMatch(idx -> InterchangeLayout.same(first, this.get(idx).segment().edge()));
      boolean terminal = internal && roads.size() >= 3 && roads.stream().allMatch(idx -> this.get(idx).segment().edge().interchange().junctionApproach());
      RoadJunctions.Hub previous = this.hubs.get(n.id());
      RoadForm form = first == null ? null : first.form();
      ClassicSignRoutes.Group signGroup = form != null && form.kind() == RoadForm.Kind.CLASSIC_ARM && roads.size() >= 3
         ? this.classicSignGroups.get(form.group())
         : null;
      RoadJunctions.Hub hub = roads.size() >= 2 && (!internal || terminal)
         ? RoadJunctions.hub(n, roads.stream().map(idx -> this.get(idx).segment()).toList(), this::extendApproach, signGroup)
         : null;
      if (hub == null) {
         this.hubs.remove(n.id());
      } else {
         this.hubs.put(n.id(), hub);
      }

      this.updateSignChunks(n.id(), hub);
      return new SpatialRoads.NodeRefresh(n, previous, internal && (terminal || previous != null));
   }

   private void refreshApproaches(SpatialRoads.NodeRefresh frame) {
      RoadGraph.Node n = frame.node();
      Set<UUID> roads = this.incident(n.id());
      RoadJunctions.Hub previous = frame.previous();
      RoadJunctions.Hub hub = this.hubs.get(n.id());
      HashSet<UUID> laneAlignments = new HashSet<>();

      for (UUID id : this.updatePassages(n, roads, hub)) {
         SpatialRoads.Geometry g = this.get(id);
         RoadGraph.Segment s = g.segment();
         RoadJunctions.Hub a = this.hubs.get(s.start().id());
         RoadJunctions.Hub b = this.hubs.get(s.end().id());
         double l = a == null ? 0.0 : a.cuts().getOrDefault(id, 0.0);
         double r = b == null ? 0.0 : b.cuts().getOrDefault(id, 0.0);
         this.trimmed.remove(id);
         this.trimmedDecks.remove(id);
         this.roadsideCache.remove(id);
         this.mouthPaint.remove(id);
         this.crossingPaint.remove(id);
         RoadRibbon path = l + r > 0.0 && l + r < g.ribbon().length() ? g.ribbon().trim(l, g.ribbon().length() - r) : g.ribbon();
         if (a == null) {
            path = this.joinEnd(path, s, true);
         }

         if (b == null) {
            path = this.joinEnd(path, s, false);
         }

         RoadRibbon priorSection = path;
         if (this.sectionKinds.size() > 1) {
            path = SectionTransitions.apply(path, s, node -> this.incident(node).stream().map(key -> this.get(key).segment()).toList());
         }

         boolean sectionChanged = path != priorSection;
         path = this.applyPassages(id, s, path).withBranchSides(this.mainBranchSide(s, a), this.mainBranchSide(s, b));
         if (!s.edge().streetLights().isEmpty()) {
            RoadRibbon visiblePath = path;
            List<StreetLights.Site> lights = s.edge().streetLights().stream().filter(site -> site.forced() || StreetLights.supportedMedian(s, visiblePath, site)).toList();
            RoadGraph.Edge visible = g.presented().edge().withStreetLights(lights);
            if (visible != g.presented().edge()) {
               SpatialRoads.Geometry corrected = SpatialRoads.Geometry.of(s, new RoadGraph.Segment(s.start(), s.end(), visible));
               g = new SpatialRoads.Geometry(
                  s, corrected.presented(), g.ribbon(), g.decks(), g.cells(), g.chunks(), corrected.fixtures(), corrected.fittings(), corrected.fixtureCells()
               );
               this.byId.put(id, g);
            }
         }

         if (path != g.ribbon() && (s.edge().form() == null || !s.edge().form().classic() && s.edge().surfaceForm().faces().isEmpty())) {
            this.trimmed.put(id, path);
            List<RoadEnvelope.Deck> decks = RoadEnvelope.decks(path, s.edge().profile(), s.edge().clearance());
            this.trimmedDecks.put(id, decks);
            if (!sectionChanged && !this.hasAccessJoin(s)) {
               g = this.resetJoinedCoverage(g);
            } else {
               g = this.includeJoinedCoverage(g, decks);
            }
         } else {
            g = this.resetJoinedCoverage(g);
         }

         this.vehicleChanged(g.chunks());
         this.boundaries.remove(id);

         for (long chunk : g.chunks()) {
            this.terrainChanged(chunk);
         }

         if (s.edge().interchange() == null && s.edge().laneConnector()) {
            laneAlignments.add(s.edge().alignment());
         }
      }

      HashSet<UUID> mouthUpdates = new HashSet<>(this.attachedAt(n.id()));

      for (UUID id : roads) {
         mouthUpdates.addAll(this.mouthBranches(this.get(id).segment()));
      }

      for (UUID id : mouthUpdates) {
         SpatialRoads.Geometry branch = this.get(id);
         if (branch != null) {
            laneAlignments.add(branch.segment().edge().alignment());
         }
      }

      for (UUID alignment : laneAlignments) {
         this.refreshLaneAlignment(alignment);
      }

      if (frame.compareCuts()) {
         for (UUID idx : roads) {
            double before = previous == null ? 0.0 : previous.cuts().getOrDefault(idx, 0.0);
            double after = hub == null ? 0.0 : hub.cuts().getOrDefault(idx, 0.0);
            if (before != after) {
               this.refreshAssembly(this.get(idx));
            }
         }
      }

      if (this.installingBatch == 0 && !this.pendingRingSigns.isEmpty()) {
         this.flushRingSigns();
      }
   }

   double precipitationSurface(int x, int z) {
      SpatialRoads.WeatherTile tile = this.weatherTile(x >> 4, z >> 4);
      return tile == null ? Double.NEGATIVE_INFINITY : tile.tops()[(z & 15) << 4 | x & 15];
   }

   void copyRainTops(int chunkX, int chunkZ, double[] target) {
      SpatialRoads.WeatherTile tile = this.weatherTile(chunkX, chunkZ);
      if (tile == null) {
         Arrays.fill(target, Double.NEGATIVE_INFINITY);
      } else {
         System.arraycopy(tile.tops(), 0, target, 0, 256);
      }
   }

   long rainStamp(int chunkX, int chunkZ) {
      long key = ChunkPos.asLong(chunkX, chunkZ);
      Set<UUID> ids = this.in(key);
      return ids.isEmpty() ? 0L : this.columnStamp(key, ids);
   }

   private SpatialRoads.WeatherTile weatherTile(int chunkX, int chunkZ) {
      if (Thread.currentThread() != this.geometryThread) {
         return null;
      } else {
         long key = ChunkPos.asLong(chunkX, chunkZ);
         Set<UUID> ids = this.in(key);
         if (ids.isEmpty()) {
            return null;
         } else {
            long stamp = this.columnStamp(key, ids);
            SpatialRoads.WeatherTile tile = this.weatherTiles.get(key);
            if (tile == null || tile.stamp() != stamp) {
               double[] tops = new double[256];
               Arrays.fill(tops, Double.NEGATIVE_INFINITY);
               int west = chunkX << 4;
               int north = chunkZ << 4;
               HashSet<RoadJunctions.Hub> hubs = new HashSet<>();

               for (UUID id : ids) {
                  for (RoadEnvelope.Deck face : this.solid(id)) {
                     addWeatherFace(tops, west, north, face);
                  }

                  for (RoadEnvelope.Deck face : this.get(id).fittings()) {
                     addWeatherFace(tops, west, north, face);
                  }

                  this.gatherHubs(this.get(id), hubs);
               }

               for (RoadJunctions.Hub hub : hubs) {
                  for (RoadEnvelope.Deck face : hub.deck()) {
                     addWeatherFace(tops, west, north, face);
                  }
               }

               tile = new SpatialRoads.WeatherTile(stamp, tops);
               this.weatherTiles.put(key, tile);
            }

            return tile;
         }
      }
   }

   private static void addWeatherFace(double[] tops, int west, int north, RoadEnvelope.Deck face) {
      Point3 a = face.a();
      Point3 b = face.b();
      Point3 c = face.c();
      int x0 = Math.max(west, (int)Math.ceil(Math.min(a.x(), Math.min(b.x(), c.x())) - 0.5000001));
      int x1 = Math.min(west + 15, (int)Math.floor(Math.max(a.x(), Math.max(b.x(), c.x())) - 0.4999999));
      int z0 = Math.max(north, (int)Math.ceil(Math.min(a.z(), Math.min(b.z(), c.z())) - 0.5000001));
      int z1 = Math.min(north + 15, (int)Math.floor(Math.max(a.z(), Math.max(b.z(), c.z())) - 0.4999999));
      double above = Math.max(a.y(), Math.max(b.y(), c.y())) + 1.0;

      for (int z = z0; z <= z1; z++) {
         for (int x = x0; x <= x1; x++) {
            double distance = face.ray(new Point3(x + 0.5, above, z + 0.5), RAIN_DIRECTION);
            int index = (z - north) * 16 + x - west;
            tops[index] = Math.max(tops[index], above - distance);
         }
      }
   }

   private long columnStamp(long chunk, Set<UUID> ids) {
      SpatialRoads.ChunkStamp cached = this.columnStamps.get(chunk);
      long epoch = this.derivation == null ? this.epoch() : this.serial.get();
      if (cached != null && cached.epoch() == epoch) {
         return cached.value();
      } else {
         long latest = 0L;

         for (UUID id : ids) {
            latest = Math.max(latest, Math.max(this.stamp(id), this.observationStamp(this.get(id))));
         }

         this.columnStamps.put(chunk, new SpatialRoads.ChunkStamp(epoch, latest));
         return latest;
      }
   }

   private static boolean nearBoundary(SpatialRoads.Geometry road, Footprint.Cell cell) {
      RoadGraph.Edge edge = road.segment().edge();
      if (edge.structure() == RoadGraph.Structure.ELEVATED) {
         return false;
      } else {
         double reach = Math.max(edge.leftBoundary().maximumReach(), edge.rightBoundary().maximumReach());
         if (reach <= 0.0) {
            return false;
         } else {
            int r = (int)Math.ceil(reach) + 1;
            if (r <= 4 && !road.cells().contains(cell)) {
               for (int x = cell.x() - r; x <= cell.x() + r; x++) {
                  for (int z = cell.z() - r; z <= cell.z() + r; z++) {
                     if (road.cells().contains(new Footprint.Cell(x, z))) {
                        return true;
                     }
                  }
               }

               return false;
            } else {
               return true;
            }
         }
      }
   }

   private SpatialRoads.BoundaryHeight boundaryHeight(SpatialRoads.Geometry road) {
      RoadGraph.Edge edge = road.segment().edge();
      RoadRibbon path = this.ribbon(edge.id());
      SpatialRoads.BoundaryHeight cached = this.collisionBoundaryHeights.get(edge.id());
      if (cached != null && cached.source() == road && cached.path() == path) {
         return cached;
      } else {
         double low = Double.POSITIVE_INFINITY;
         double high = Double.NEGATIVE_INFINITY;
         if (!edge.structure().tunnel() && edge.excavation().spans().isEmpty()) {
            List<CrossSection.Band> bands = edge.profile().bands();
            double half = edge.profile().width() / 2.0;
            double height = Math.max(edge.leftBoundary().maximumHeight(), edge.rightBoundary().maximumHeight());

            for (RoadRibbon.Station station : path.stations()) {
               low = Math.min(low, station.center().y());
               high = Math.max(high, station.center().y());

               for (int side = -1; side <= 1; side += 2) {
                  double offset = side * half;
                  double inside = side * (half - Math.min(0.001, half / 2.0));
                  double bare = station.at(offset).y();
                  double lifted = path.band(station, inside).at(offset).y() + (side < 0 ? bands.get(0) : bands.get(bands.size() - 1)).height();
                  low = Math.min(low, Math.min(bare, lifted));
                  high = Math.max(high, Math.max(bare, lifted));
               }
            }

            low -= height + 2.4414062E-4F;
            high += height + 2.4414062E-4F;
         } else {
            low = Double.NEGATIVE_INFINITY;
            high = Double.POSITIVE_INFINITY;
         }

         SpatialRoads.BoundaryHeight result = new SpatialRoads.BoundaryHeight(road, path, low, high);
         this.collisionBoundaryHeights.put(edge.id(), result);
         return result;
      }
   }

   private SpatialRoads.Column column(Level level, Footprint.Cell cell, Set<UUID> ids, long stamp) {
      SpatialRoads.Column cached = this.columns.get(cell);
      if (cached != null && cached.stamp() == stamp) {
         return cached;
      } else {
         SpatialRoads.Column result = this.projectedColumn(cell, ids, stamp, null);
         this.columns.put(cell, result);
         return result;
      }
   }

   private SpatialRoads.Column projectedColumn(Footprint.Cell cell, Set<UUID> ids, long stamp, Set<RoadEnvelope.Deck> seatTrim) {
      LinkedHashSet<RoadEnvelope.Deck> faces = new LinkedHashSet<>();
      HashSet<RoadJunctions.Hub> nearbyHubs = new HashSet<>();
      List<SpatialRoads.Geometry> pending = null;

      for (UUID id : ids) {
         SpatialRoads.Geometry road = this.get(id);
         this.columnDecks.collect(this.solid(id), cell.x(), cell.z(), faces);
         faces.addAll(road.fixtureCells().getOrDefault(cell, List.of()));
         if (seatTrim == null) {
            faces.addAll(this.roadsideCell(id, cell));
         } else {
            for (RoadEnvelope.Deck f : this.roadsideCell(id, cell)) {
               if (!seatTrim.contains(f)) {
                  faces.add(f);
               }
            }
         }

         if (nearBoundary(road, cell)) {
            if (pending == null) {
               pending = new ArrayList<>();
            }

            pending.add(road);
         }

         this.gatherHubs(road, nearbyHubs);
      }

      for (RoadJunctions.Hub hub : nearbyHubs) {
         this.columnDecks.collect(hub.deck(), cell.x(), cell.z(), faces);

         for (RoadFixtures.Part board : hub.boards()) {
            faces.addAll(board.collision());
         }
      }

      SpatialRoads.Column result = new SpatialRoads.Column(stamp, cell.x(), cell.z(), faces);
      if (pending != null) {
         for (SpatialRoads.Geometry roadx : pending) {
            result.deferBoundary(roadx, this.boundaryHeight(roadx));
         }
      }

      return result;
   }

   boolean clearAtSeat(Level level, BlockPos p, Set<RoadEnvelope.Deck> trim, BridgePiers.Pier seat) {
      Footprint.Cell cell = new Footprint.Cell(p.getX(), p.getZ());
      SpatialRoads.Column local = this.projectedColumn(cell, this.in(ChunkPos.asLong(p)), 0L, trim);
      if (!local.pendingBoundaries.isEmpty()) {
         LinkedHashSet<RoadEnvelope.Deck> faces = new LinkedHashSet<>(local.faces);

         for (SpatialRoads.Geometry road : local.pendingBoundaries) {
            faces.addAll(this.boundary(level, road).cells().getOrDefault(cell, List.of()));
         }

         local = new SpatialRoads.Column(0L, cell.x(), cell.z(), faces);
      }

      for (RoadEnvelope.Deck other : local.faces) {
         for (RoadFixtures.Part part : seat.parts()) {
            for (RoadEnvelope.Deck face : part.collision()) {
               if (RoadEnvelope.check(face.asPier(), other) != null) {
                  return false;
               }
            }
         }
      }

      return true;
   }

   private SpatialRoads.Column resolveBoundaries(Level level, SpatialRoads.Column column) {
      if (column.pendingBoundaries.isEmpty()) {
         return column;
      } else {
         LinkedHashSet<RoadEnvelope.Deck> faces = new LinkedHashSet<>(column.faces);
         Footprint.Cell cell = new Footprint.Cell(column.x, column.z);

         for (SpatialRoads.Geometry road : column.pendingBoundaries) {
            faces.addAll(this.boundary(level, road).cells().getOrDefault(cell, List.of()));
         }

         SpatialRoads.Column result = new SpatialRoads.Column(column.stamp, column.x, column.z, faces);
         this.columns.put(cell, result);
         return result;
      }
   }

   int rasterizedCollisionColumns() {
      int count = 0;

      for (SpatialRoads.Column column : this.columns.values()) {
         if (column.shapes != null) {
            count++;
         }
      }

      return count;
   }

   VoxelShape sidewalk(Level level, int x, int y, int z, VoxelShape raw) {
      if (Thread.currentThread() == this.geometryThread && !raw.isEmpty()) {
         long key = ChunkPos.asLong(x >> 4, z >> 4);
         Set<UUID> ids = this.in(key);
         if (ids.isEmpty()) {
            return raw;
         } else {
            SpatialRoads.Column local = this.column(level, new Footprint.Cell(x, z), ids, this.columnStamp(key, ids));
            return local.pedestrian == null ? raw : local.pedestrian.nativeContact(y, raw);
         }
      } else {
         return raw;
      }
   }

   void initializeVehicles() {
      if (this.vehicles == null) {
         this.vehicles = new VehicleCollisionTiles();
         this.vehicles.discover(this.byChunk.keySet());
         this.vehicles.discover(this.movedSignHubs.keySet());
      }
   }

   private void vehicleChanged(Collection<Long> chunks) {
      if (this.vehicles != null) {
         this.vehicles.changed(chunks);
      }
   }

   List<VoxelShape> columnShapes(Level level, int x, int z, double y0, double y1) {
      long key = ChunkPos.asLong(x >> 4, z >> 4);
      Set<UUID> ids = this.in(key);
      if (ids.isEmpty()) {
         return List.of();
      } else {
         SpatialRoads.Column local = this.column(level, new Footprint.Cell(x, z), ids, this.columnStamp(key, ids));
         if (!local.intersectsHeight(y0, y1)) {
            return List.of();
         } else {
            local = this.resolveBoundaries(level, local);
            if (!local.intersectsHeight(y0, y1)) {
               return List.of();
            } else {
               List<VoxelShape> shapes = local.shapes();
               return local.intersectsHeight(y0, y1) ? shapes : List.of();
            }
         }
      }
   }

   List<VoxelShape> collisionShapes(Level level, AABB box) {
      int x0 = Mth.floor(box.minX);
      int x1 = Mth.floor(box.maxX);
      int z0 = Mth.floor(box.minZ);
      int z1 = Mth.floor(box.maxZ);
      ArrayList<VoxelShape> result = new ArrayList<>();
      long count = (1L + (x1 >> 4) - (x0 >> 4)) * (1L + (z1 >> 4) - (z0 >> 4));
      if (count > this.byChunk.size() + this.movedSignHubs.size() + 4L) {
         Set<Long> keys = this.byChunk.keySet();
         if (!this.movedSignHubs.isEmpty()) {
            keys = new HashSet<>(keys);
            keys.addAll(this.movedSignHubs.keySet());
         }

         for (long key : keys) {
            int cx = ChunkPos.getX(key);
            int cz = ChunkPos.getZ(key);
            if (cx >= x0 >> 4 && cx <= x1 >> 4 && cz >= z0 >> 4 && cz <= z1 >> 4) {
               this.collectShapes(level, box, key, x0, z0, x1, z1, result);
            }
         }
      } else {
         for (int cx = x0 >> 4; cx <= x1 >> 4; cx++) {
            for (int cz = z0 >> 4; cz <= z1 >> 4; cz++) {
               this.collectShapes(level, box, ChunkPos.asLong(cx, cz), x0, z0, x1, z1, result);
            }
         }
      }

      return result;
   }

   private void collectShapes(Level level, AABB box, long key, int x0, int z0, int x1, int z1, List<VoxelShape> result) {
      Set<UUID> ids = this.in(key);
      if (!ids.isEmpty()) {
         int cx = ChunkPos.getX(key) * 16;
         int cz = ChunkPos.getZ(key) * 16;
         long latest = this.columnStamp(key, ids);

         for (int x = Math.max(x0, cx); x <= Math.min(x1, cx + 15); x++) {
            for (int z = Math.max(z0, cz); z <= Math.min(z1, cz + 15); z++) {
               SpatialRoads.Column local = this.column(level, new Footprint.Cell(x, z), ids, latest);
               if (local.intersectsHeight(box.minY, box.maxY)) {
                  local = this.resolveBoundaries(level, local);
                  if (local.intersectsHeight(box.minY, box.maxY)) {
                     for (VoxelShape shape : local.shapes()) {
                        if (intersects(shape, box)) {
                           result.add(shape);
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private static boolean intersects(VoxelShape shape, AABB box) {
      return shape.min(Axis.X) < box.maxX
         && shape.max(Axis.X) > box.minX
         && shape.min(Axis.Z) < box.maxZ
         && shape.max(Axis.Z) > box.minZ
         && shape.min(Axis.Y) < box.maxY
         && shape.max(Axis.Y) > box.minY;
   }

   boolean empty() {
      return this.byId.isEmpty();
   }

   List<SpatialRoads.Geometry> query(double x0, double z0, double x1, double z1) {
      int left = Mth.floor(x0) >> 4;
      int right = Mth.floor(x1) >> 4;
      int top = Mth.floor(z0) >> 4;
      int bottom = Mth.floor(z1) >> 4;
      if ((long)(right - left + 1) * (bottom - top + 1) > 4096L) {
         return this.byId.values().stream().toList();
      } else {
         HashSet<UUID> ids = new HashSet<>();

         for (int x = left; x <= right; x++) {
            for (int z = top; z <= bottom; z++) {
               ids.addAll(this.in(ChunkPos.asLong(x, z)));
            }
         }

         return ids.stream().map(this.byId::get).toList();
      }
   }

   public void install(RoadGraph.Segment segment) {
      if (this.derivation == null || !this.derivation.closed) {
         SpatialRoads.Geometry present = this.get(segment.edge().id());
         if (present == null || !present.segment().equals(segment)) {
            if (present != null && FixtureEdits.sameRoadShape(present.segment(), segment)) {
               this.replaceFixtures(SpatialRoads.Geometry.withFixtures(present, segment, segment));
            } else {
               this.remove(segment.edge().id());
               this.add(this.replay != null && segment.edge().interchange() != null ? this.replay.base(segment) : SpatialRoads.Geometry.of(segment));
            }
         }
      }
   }

   public void applyClientBatch(Collection<UUID> removed, Collection<RoadGraph.Segment> segments) {
      if (this.replay == null) {
         this.replay = new SpatialRoads.InterchangeReplay();
      }

      this.applyAll(removed, segments);
   }

   void beginTemplatePreview() {
      this.templatePreview = true;
   }

   public void installTemplatePreview(Collection<RoadGraph.Segment> segments) {
      this.beginTemplatePreview();

      try {
         this.installAll(segments);
         SpatialRoads.ContactMemo memo = new SpatialRoads.ContactMemo();

         for (RoadGraph.Segment road : segments) {
            if (Thread.currentThread().isInterrupted()) {
               throw new CancellationException();
            }

            this.mouthPaint(road.edge().id(), memo);
         }
      } finally {
         this.templatePreview = false;
      }
   }

   public void installAll(Collection<RoadGraph.Segment> segments) {
      this.applyAll(List.of(), segments);
   }

   public void applyAll(Collection<UUID> removed, Collection<RoadGraph.Segment> segments) {
      this.installingBatch++;

      try {
         for (UUID id : removed) {
            this.remove(id);
         }

         for (RoadGraph.Segment segment : segments) {
            this.install(segment);
         }
      } finally {
         this.finishInstallBatch();
      }
   }

   void replaceGeometry(Collection<UUID> removed, Collection<SpatialRoads.Geometry> added) {
      this.installingBatch++;

      try {
         for (UUID id : removed) {
            this.remove(id);
         }

         for (SpatialRoads.Geometry geometry : added) {
            UUID id = geometry.segment().edge().id();
            SpatialRoads.Geometry previous = this.get(id);
            if (!geometry.equals(previous)) {
               if (previous != null) {
                  this.remove(id);
               }

               this.add(geometry);
            }
         }
      } finally {
         this.finishInstallBatch();
      }
   }

   private void finishInstallBatch() {
      if (--this.installingBatch == 0) {
         this.batchSocketHosts = new HashMap<>();

         try {
            this.installingBatch++;

            try {
               List<SpatialRoads.PendingNode> nodes = List.copyOf(this.pendingNodes.values());
               this.pendingNodes.clear();
               ArrayList<SpatialRoads.NodeRefresh> frames = new ArrayList<>(nodes.size());

               for (SpatialRoads.PendingNode pending : nodes) {
                  RoadGraph.Node node = pending.node();

                  for (UUID alignment : pending.alignments()) {
                     this.railApproaches.junctionChanged(this, this.incident(node.id()), alignment, this.serial);
                  }

                  frames.add(this.refreshHub(node));
               }

               HashSet<UUID> refreshed = new HashSet<>();

               for (SpatialRoads.NodeRefresh frame : frames) {
                  refreshed.add(frame.node().id());
                  this.refreshApproaches(frame);
               }

               if (refreshed.size() < this.incident.size() || !refreshed.containsAll(this.incident.keySet())) {
                  for (SpatialRoads.NodeRefresh frame : frames) {
                     this.refreshFarApproaches(frame.node(), refreshed);
                  }
               }

               List<RoadGraph.Segment> changed = List.copyOf(this.pendingTransferChanges);
               this.pendingTransferChanges.clear();
               HashSet<UUID> scanned = new HashSet<>();

               for (RoadGraph.Segment road : changed) {
                  this.refreshTransferDependents(road, scanned);
               }

               this.flushAccessJoins();
               this.flushRingSigns();
            } finally {
               this.installingBatch--;
            }

            TreeSet<UUID> var16 = new TreeSet<>(this.pendingLaneDecks);
            this.pendingLaneDecks.clear();

            for (UUID alignment : this.pendingLaneAlignments) {
               var16.addAll(this.alignments.getOrDefault(alignment, Set.of()));
            }

            this.pendingLaneAlignments.clear();

            for (UUID id : var16) {
               this.refreshLaneDeck(id);
            }

            List<UUID> transfers = List.copyOf(this.pendingTransfers);
            this.pendingTransfers.clear();

            for (UUID alignment : transfers) {
               this.refreshTransfers(alignment);
            }
         } finally {
            this.batchSocketHosts = null;
         }
      }
   }

   private static SpatialRoads.Roadside withFixedFixtures(SpatialRoads.Roadside previous, List<RoadFixtures.Part> oldFixed, List<RoadFixtures.Part> fixed) {
      HashSet<RoadFixtures.Part> old = new HashSet<>(oldFixed);
      ArrayList<RoadFixtures.Part> parts = new ArrayList<>(fixed);

      for (RoadFixtures.Part part : previous.all()) {
         if (!old.contains(part)) {
            parts.add(part);
         }
      }

      return new SpatialRoads.Roadside(List.copyOf(parts), previous.contacts(), previous.cells(), previous.paving());
   }

   private static SpatialRoads.DerivedRoad withFixtureSource(SpatialRoads.DerivedRoad previous, SpatialRoads.Geometry next) {
      return new SpatialRoads.DerivedRoad(
         next,
         previous.path(),
         previous.lanes(),
         previous.opening(),
         previous.gore(),
         previous.railWindows(),
         previous.layout(),
         previous.surface(),
         withFixedFixtures(previous.roadside(), previous.source().fixtures(), next.fixtures())
      );
   }

   void replaceFixtures(SpatialRoads.Geometry next) {
      UUID id = next.segment().edge().id();
      SpatialRoads.Geometry previous = this.get(id);
      if (previous != null && FixtureEdits.sameRoadShape(previous.segment(), next.segment())) {
         this.accessBaseCoverage.remove(id);
         List<RoadEnvelope.Deck> joined = this.trimmedDecks.get(id);
         if (joined != null) {
            next = this.includeJoinedCoverage(next, joined);
         }

         this.byId.put(id, next);
         if (!previous.segment().edge().gantries().equals(next.segment().edge().gantries())) {
            this.forgetGuide(id);
            this.dirtySigns.remove(id);
            if (next.segment().edge().gantries().stream().anyMatch(g -> g.kind() == Gantries.Kind.INTERSECTION)) {
               this.signRoads.add(id);
               HashSet<UUID> dependencies = new HashSet<>();
               this.guided(next.segment(), dependencies);
               this.signDependencies.put(id, dependencies);

               for (UUID key : dependencies) {
                  this.upstreamSigns.computeIfAbsent(key, k -> new HashSet<>()).add(id);
               }
            } else {
               this.signRoads.remove(id);
            }
         }

         HashSet<Long> chunks = new HashSet<>(previous.chunks());
         chunks.addAll(next.chunks());

         for (long chunk : chunks) {
            if (next.chunks().contains(chunk)) {
               this.byChunk.computeIfAbsent(chunk, k -> new HashSet<>()).add(id);
            } else {
               Set<UUID> ids = this.byChunk.get(chunk);
               if (ids != null) {
                  ids.remove(id);
                  if (ids.isEmpty()) {
                     this.byChunk.remove(chunk);
                  }
               }
            }

            this.revisions.put(chunk, this.serial.incrementAndGet());
            this.lightRevisions.putIfAbsent(chunk, 0L);
            this.columnStamps.remove(chunk);
         }

         this.vehicleChanged(chunks);
         if (previous.segment().edge().rail().fittings().catenary() != next.segment().edge().rail().fittings().catenary()) {
            this.roadsideCache.remove(id);
            this.invalidateRailNeighbors(previous);
            this.invalidateRailNeighbors(next);
         }

         SpatialRoads.Roadside roadside = this.roadsideCache.get(id);
         if (roadside != null) {
            this.roadsideCache.put(id, withFixedFixtures(roadside, previous.fixtures(), next.fixtures()));
         }

         if (!previous.segment().start().equals(next.segment().start())) {
            this.refresh(next.segment().start(), next.segment().edge().alignment());
         }

         if (!previous.segment().end().equals(next.segment().end())) {
            this.refresh(next.segment().end(), next.segment().edge().alignment());
         }

         if (this.derivation != null && next.segment().edge().interchange() != null) {
            SpatialRoads.DerivedRoad ready = this.derivation.published.get(id);
            if (ready != null && ready.source() == previous) {
               this.derivation.published.put(id, withFixtureSource(ready, next));
            } else if (!this.derivation.derivingGroup(next)) {
               this.derivation.changed(next, false);
            }
         }
      } else {
         throw new IllegalArgumentException("设施更新的道路已变化");
      }
   }

   List<RoadGraph.Segment> continueMarkings(List<RoadGraph.Segment> route) {
      if (!this.empty() && !route.isEmpty()) {
         HashSet<RoadGraph.Segment> nearby = new HashSet<>();

         for (Point3 p : List.of(route.get(0).start().position(), route.get(route.size() - 1).end().position())) {
            for (SpatialRoads.Geometry g : this.query(p.x() - 0.05, p.z() - 0.05, p.x() + 0.05, p.z() + 0.05)) {
               nearby.add(g.segment());
            }
         }

         return RoadJunctions.continueMarkings(route, nearby);
      } else {
         return route;
      }
   }

   void checkContacts(List<RoadGraph.Segment> route, LaneJunctions.Choice from, LaneJunctions.Choice to) {
      if (!route.isEmpty() && !this.empty()) {
         for (boolean arrival : new boolean[]{false, true}) {
            Point3 p = arrival ? route.get(route.size() - 1).end().position() : route.get(0).start().position();
            List<RoadGraph.Segment> near = this.query(p.x() - 0.05, p.z() - 0.05, p.x() + 0.05, p.z() + 0.05)
               .stream()
               .map(SpatialRoads.Geometry::segment)
               .toList();
            LaneExitCrossing.check(route, near, node -> this.incident(node).stream().map(id -> this.get(id).segment()).toList(), arrival, arrival ? to : from);
         }
      }
   }

   void checkEditedDepartures(EditHistory.Change change) {
      Set<UUID> excluded = change.before().stream().map(sx -> sx.edge().id()).collect(Collectors.toSet());
      HashMap<UUID, List<RoadGraph.Segment>> replacements = new HashMap<>();

      for (RoadGraph.Segment s : change.after()) {
         for (RoadGraph.Node node : List.of(s.start(), s.end())) {
            replacements.computeIfAbsent(node.id(), k -> new ArrayList<>()).add(s);
         }
      }

      for (RoadGraph.Segment s : change.after()) {
         Point3 p = s.start().position();
         ArrayList<RoadGraph.Segment> near = new ArrayList<>();

         for (SpatialRoads.Geometry g : this.query(p.x() - 0.05, p.z() - 0.05, p.x() + 0.05, p.z() + 0.05)) {
            if (!excluded.contains(g.segment().edge().id())) {
               near.add(g.segment());
            }
         }

         near.addAll(change.after());
         LaneExitCrossing.check(List.of(s), near, node -> {
            ArrayList<RoadGraph.Segment> arms = new ArrayList<>(replacements.getOrDefault(node, List.of()));

            for (UUID id : this.incident(node)) {
               if (!excluded.contains(id)) {
                  arms.add(this.get(id).segment());
               }
            }

            return arms;
         });
      }
   }

   Set<UUID> incident(UUID node) {
      return this.incident.getOrDefault(node, Set.of());
   }

   Set<Long> trackingChunks(SpatialRoads.Geometry g) {
      SpatialRoads.Geometry installed = this.get(g.segment().edge().id());
      if (installed != null) {
         g = installed;
      }

      Set<Long> a = this.movedSignChunks.get(g.segment().start().id());
      Set<Long> b = this.movedSignChunks.get(g.segment().end().id());
      if (a == null && b == null) {
         return g.chunks();
      } else {
         HashSet<Long> keys = new HashSet<>(g.chunks());
         if (a != null) {
            keys.addAll(a);
         }

         if (b != null) {
            keys.addAll(b);
         }

         return keys;
      }
   }

   Set<UUID> in(long chunk) {
      Set<UUID> base = this.byChunk.getOrDefault(chunk, Set.of());
      Set<UUID> nodes = this.movedSignHubs.get(chunk);
      if (nodes == null) {
         return base;
      } else {
         HashSet<UUID> owners = new HashSet<>(base);

         for (UUID node : nodes) {
            owners.addAll(this.incident(node));
         }

         return owners;
      }
   }

   SpatialRoads.Geometry get(UUID id) {
      return this.byId.get(id);
   }

   Set<UUID> mapRoadIds() {
      return this.byId.keySet();
   }

   void addForValidation(SpatialRoads.Geometry geometry) {
      UUID id = geometry.segment().edge().id();
      this.byId.put(id, geometry);

      for (long chunk : geometry.chunks()) {
         this.byChunk.computeIfAbsent(chunk, key -> new HashSet<>()).add(id);
      }
   }

   void add(SpatialRoads.Geometry geometry) {
      HashSet<UUID> joined = new HashSet<>(this.accessJoinDependents(geometry.segment()));
      joined.addAll(this.sectionDependents(geometry.segment()));
      this.vehicleChanged(geometry.chunks());
      UUID id = geometry.segment().edge().id();
      this.byId.put(id, geometry);
      long kind = sectionKind(geometry.segment());
      if (kind >= 0L) {
         this.sectionKinds.merge(kind, 1, Integer::sum);
      }

      if (savedAccessSurface(geometry.segment())) {
         this.accessHostIds.add(id);
      }

      if (geometry.segment().edge().interchange() != null) {
         this.interchangeRoads.computeIfAbsent(geometry.segment().edge().interchange().group(), k -> new HashSet<>()).add(id);
      }

      this.updateClassicSignGroup(geometry.segment(), true);
      this.railApproaches.changed(geometry.segment().edge(), true, false, this.serial);
      if (geometry.segment().edge().gantries().stream().anyMatch(g -> g.kind() == Gantries.Kind.INTERSECTION)) {
         this.signRoads.add(id);
      }

      this.signsChanged(geometry);
      this.alignments.computeIfAbsent(geometry.segment().edge().alignment(), k -> new HashSet<>()).add(id);

      for (RoadGraph.Node n : List.of(geometry.segment().start(), geometry.segment().end())) {
         if (n.socket() != null) {
            this.socketBranches.computeIfAbsent(n.socket().hostNode(), k -> new HashSet<>()).add(id);
         }
      }

      for (LaneTapers.Span taper : geometry.segment().edge().tapers()) {
         this.taperRoads.computeIfAbsent(taper.id(), k -> new HashSet<>()).add(id);
      }

      for (long chunk : geometry.chunks()) {
         this.byChunk.computeIfAbsent(chunk, k -> new HashSet<>()).add(id);
         this.revisions.put(chunk, this.serial.incrementAndGet());
         this.lightRevisions.putIfAbsent(chunk, 0L);
      }

      List<RoadGraph.Node> endpoints = List.of(geometry.segment().start(), geometry.segment().end());

      for (RoadGraph.Node nx : endpoints) {
         this.incident.computeIfAbsent(nx.id(), k -> new HashSet<>()).add(id);
      }

      for (RoadGraph.Node nx : endpoints) {
         this.refresh(nx, geometry.segment().edge().alignment());
      }

      this.refreshClassicSignHub(geometry.segment());
      this.invalidateRailNeighbors(geometry);
      this.refreshAssembly(geometry);
      this.invalidateAccessGore(geometry);
      if (!geometry.segment().edge().crossings().isEmpty()) {
         this.refreshLaneDeck(id);

         for (RailCrossings.Window c : geometry.segment().edge().crossings()) {
            if (this.get(c.peer()) != null) {
               this.refreshLaneDeck(c.peer());
            }
         }
      }

      if (this.derivation != null) {
         this.derivation.changed(geometry, false);
      }

      joined.addAll(this.accessJoinDependents(geometry.segment()));
      joined.addAll(this.sectionDependents(geometry.segment()));
      this.refreshAccessJoins(joined);
      this.refreshTransferDependents(geometry.segment());
   }

   private void invalidateRailNeighbors(SpatialRoads.Geometry changed) {
      RoadGraph.RailPath rail = changed.segment().edge().rail();
      if (!rail.sources().isEmpty() && rail.fittings().catenary()) {
         for (RoadGraph.Node node : List.of(changed.segment().start(), changed.segment().end())) {
            Point3 p = node.position();
            double reach = changed.segment().edge().profile().width() / 2.0 + 1.0;

            for (SpatialRoads.Geometry peer : this.query(p.x() - reach, p.z() - reach, p.x() + reach, p.z() + reach)) {
               if (peer != null && peer.segment().edge().rail().fittings().catenary()) {
                  this.roadsideCache.remove(peer.segment().edge().id());
               }
            }
         }
      }
   }

   private void refreshAssembly(SpatialRoads.Geometry changed) {
      if (changed.segment().edge().interchange() != null) {
         UUID group = changed.segment().edge().interchange().group();
         if (this.interchangeGores.containsKey(group)) {
            this.dirtyInterchangeGores.add(group);
         }

         HashSet<UUID> affected = new HashSet<>();

         for (long chunk : changed.chunks()) {
            affected.addAll(this.in(chunk));
         }

         for (UUID id : affected) {
            SpatialRoads.Geometry other = this.get(id);
            if (other != null && InterchangeLayout.same(changed.segment().edge(), other.segment().edge())) {
               this.mouthPaint.remove(id);
               this.crossingPaint.remove(id);
               this.roadsideCache.remove(id);
               if (other.segment().edge().id().equals(changed.segment().edge().id())
                  || InterchangeLayout.suppliesPavement(changed.segment().edge(), other.segment().edge())) {
                  this.refreshLaneDeck(id);
               }
            }
         }
      }
   }

   public void remove(UUID id) {
      SpatialRoads.Geometry previous = this.get(id);
      HashSet<UUID> joined = new HashSet<>();
      if (previous != null) {
         joined.addAll(this.accessJoinDependents(previous.segment()));
         joined.addAll(this.sectionDependents(previous.segment()));
      }

      SpatialRoads.Geometry g = this.byId.remove(id);
      if (g != null) {
         long kind = sectionKind(g.segment());
         if (kind >= 0L) {
            this.sectionKinds.computeIfPresent(kind, (key, count) -> count <= 1 ? null : count - 1);
         }

         this.accessHostIds.remove(id);
         this.accessBaseCoverage.remove(id);
         this.invalidateAccessGore(g);
         if (g.segment().edge().interchange() != null) {
            UUID group = g.segment().edge().interchange().group();
            Set<UUID> members = this.interchangeRoads.get(group);
            if (members != null) {
               members.remove(id);
               if (members.isEmpty()) {
                  this.interchangeRoads.remove(group);
                  this.interchangeGores.remove(group);
                  this.dirtyInterchangeGores.remove(group);
               }
            }
         }

         this.updateClassicSignGroup(g.segment(), false);
         this.invalidateRailNeighbors(g);
         this.vehicleChanged(g.chunks());
         if (this.vehicles != null) {
            this.vehicles.removeRoad(id);
         }

         this.refreshAssembly(g);

         for (RailCrossings.Window crossing : g.segment().edge().crossings()) {
            if (this.get(crossing.peer()) != null) {
               this.refreshLaneDeck(crossing.peer());
            }
         }

         this.signsChanged(g);
         this.signRoads.remove(id);
         UUID alignment = g.segment().edge().alignment();
         Set<UUID> grouped = this.alignments.get(alignment);
         if (Roundabouts.ring(g.segment().edge().profile())) {
            this.pendingRingSigns.add(alignment);
         }

         grouped.remove(id);
         if (grouped.isEmpty()) {
            this.alignments.remove(alignment);
         }

         this.railApproaches.changed(g.segment().edge(), false, grouped.isEmpty(), this.serial);
         this.laneMasks.remove(id);
         this.laneDecks.remove(id);
         this.transferMasks.remove(id);
         this.mouthPaint.remove(id);
         this.crossingPaint.remove(id);
         this.roadsideCache.remove(id);
         this.interchangeMasks.remove(id);
         this.goreRevisions.remove(id);

         for (RoadGraph.Node n : List.of(g.segment().start(), g.segment().end())) {
            if (n.socket() != null) {
               for (UUID host : this.incident(n.socket().hostNode())) {
                  this.mouthPaint.remove(host);
                  this.crossingPaint.remove(host);
                  this.roadsideCache.remove(host);
               }

               Set<UUID> ids = this.socketBranches.get(n.socket().hostNode());
               if (ids != null) {
                  ids.remove(id);
                  if (ids.isEmpty()) {
                     this.socketBranches.remove(n.socket().hostNode());
                  }
               }
            }
         }

         for (LaneTapers.Span taper : g.segment().edge().tapers()) {
            Set<UUID> ids = this.taperRoads.get(taper.id());
            ids.remove(id);
            if (ids.isEmpty()) {
               this.taperRoads.remove(taper.id());
            }
         }

         this.boundaries.remove(id);
         this.invalidBoundaries.remove(id);
         this.boundaryRenderRevisions.remove(id);
         this.renderSnapshots.remove(id);
         this.collisionBoundaryHeights.remove(id);
         this.trimmed.remove(id);
         this.trimmedDecks.remove(id);
         List<RoadGraph.Node> endpoints = List.of(g.segment().start(), g.segment().end());

         for (RoadGraph.Node nx : endpoints) {
            Set<UUID> ids = this.incident.get(nx.id());
            ids.remove(id);
            if (ids.isEmpty()) {
               this.incident.remove(nx.id());
            }
         }

         for (RoadGraph.Node nxx : endpoints) {
            this.refresh(nxx, alignment);
         }

         this.refreshClassicSignHub(g.segment());

         for (long chunk : g.chunks()) {
            Set<UUID> ids = this.byChunk.get(chunk);
            ids.remove(id);
            if (ids.isEmpty()) {
               this.byChunk.remove(chunk);
               this.columnStamps.remove(chunk);
               this.revisions.remove(chunk);
               this.actualBlockRevisions.remove(chunk);
               this.lightRevisions.remove(chunk);
               this.chunkObservations.remove(chunk);
            } else {
               this.terrainChanged(chunk);
            }
         }

         if (this.derivation != null) {
            this.derivation.changed(g, true);
         }

         HashSet<UUID> affected = new HashSet<>(joined);
         affected.addAll(this.accessJoinDependents(g.segment()));
         this.refreshAccessJoins(affected);
         this.refreshTransferDependents(g.segment());
      }
   }

   void validate(SpatialRoads.Geometry geometry) {
      this.validate(geometry, Set.of());
   }

   void validate(SpatialRoads.Geometry geometry, Set<UUID> replacing) {
      this.validate(geometry, replacing, this.topology);
   }

   void validateFixtures(SpatialRoads.Geometry previous, SpatialRoads.Geometry next) {
      HashMap<UUID, Gantries.Gantry> oldSigns = new HashMap<>();

      for (Gantries.Gantry sign : previous.presented().edge().gantries()) {
         oldSigns.put(sign.id(), sign);
      }

      LinkedHashSet<RoadEnvelope.Deck> moved = new LinkedHashSet<>();
      ArrayList<RoadEnvelope.Deck> assemblies = new ArrayList<>();

      for (Gantries.Gantry sign : next.presented().edge().gantries()) {
         if (!sign.equals(oldSigns.get(sign.id()))) {
            double station = Gantries.project(next.ribbon(), sign.anchor());
            RoadGraph.Edge edge = next.segment().edge();
            boolean elevated = edge.structure() == RoadGraph.Structure.ELEVATED
               || edge.structure() == RoadGraph.Structure.AUTO && (edge.supports().raised(station, -1) || edge.supports().raised(station, 1));
            List<RoadEnvelope.Deck> contacts = Gantries.frameParts(sign, next.ribbon(), edge.profile(), elevated)
               .stream()
               .flatMap(part -> part.collision().stream())
               .toList();
            checkFixtures(contacts, assemblies, sign.id(), REJECT);
            assemblies.addAll(contacts);
            moved.addAll(contacts);
         }
      }

      int lamp = LampEdits.index(previous.segment(), next.segment());
      if (lamp >= 0) {
         for (RoadFixtures.Part part : next.segment().edge().streetLights().get(lamp).parts()) {
            moved.addAll(part.collision());
         }
      }

      HashSet<RoadEnvelope.Deck> oldContacts = new HashSet<>(previous.fittings());

      for (RoadEnvelope.Deck contact : next.fittings()) {
         if (!oldContacts.contains(contact)) {
            moved.add(contact);
         }
      }

      if (!moved.isEmpty()) {
         List<RoadEnvelope.Deck> contacts = List.copyOf(moved);
         RoadGraph.Segment prior = previous.segment();
         RoadGraph.Edge edge = prior.edge();
         RailFittings wire = edge.rail().fittings();
         boolean wireAdded = !edge.rail().sources().isEmpty()
            && !wire.catenary()
            && new RoadGraph.Segment(prior.start(), prior.end(), edge.withRailFittings(wire.withCatenary(true))).equals(next.segment());
         if (wireAdded) {
            for (Gantries.Gantry signx : next.presented().edge().gantries()) {
               double station = Gantries.project(next.ribbon(), signx.anchor());
               boolean raised = edge.structure() == RoadGraph.Structure.ELEVATED
                  || edge.structure() == RoadGraph.Structure.AUTO && (edge.supports().raised(station, -1) || edge.supports().raised(station, 1));
               List<RoadEnvelope.Deck> gantry = Gantries.frameParts(signx, next.ribbon(), edge.profile(), raised)
                  .stream()
                  .flatMap(part -> part.collision().stream())
                  .toList();
               checkFixtures(contacts, gantry, signx.id(), REJECT, next);
            }
         } else {
            List<RoadEnvelope.Deck> unchanged = next.fittings().stream().filter(part -> !moved.contains(part)).toList();
            if (lamp >= 0) {
               ArrayList<RoadEnvelope.Deck> remaining = new ArrayList<>(next.fittings());

               for (RoadEnvelope.Deck part : contacts) {
                  remaining.remove(part);
               }

               unchanged = remaining;
            }

            checkFixtures(contacts, unchanged, next.segment().edge().id(), REJECT, next);

            for (RoadEnvelope.Deck fixture : contacts) {
               for (RoadEnvelope.Deck deck : next.decks()) {
                  RoadEnvelope.Deck surface = lamp < 0 || deck.contact() != RoadEnvelope.Contact.SIDEWALK && !deck.plantingSeat()
                     ? deck
                     : new RoadEnvelope.Deck(deck.a(), deck.b(), deck.c(), 0.0, deck.strip(), deck.thickness());
                  RoadEnvelope.Violation problem = RoadEnvelope.check(fixture, surface);
                  if (problem != null && RoadEnvelope.aboveSurface(fixture, deck)) {
                     REJECT.problem(next.segment().edge().id(), problem, "设施 ");
                  }
               }
            }
         }

         HashSet<Footprint.Cell> cells = new HashSet<>();

         for (RoadEnvelope.Deck contactx : contacts) {
            Footprint.visit(new Footprint.Triangle(contactx.a(), contactx.b(), contactx.c()), cells, 16384);
         }

         HashSet<UUID> candidates = new HashSet<>();

         for (Footprint.Cell cell : cells) {
            candidates.addAll(this.in(ChunkPos.asLong(cell.x() >> 4, cell.z() >> 4)));
         }

         candidates.remove(next.segment().edge().id());

         for (UUID id : candidates) {
            SpatialRoads.Geometry other = this.get(id);
            if (other != null) {
               checkFixtures(contacts, other.decks(), id, REJECT, next);
               checkFixtures(contacts, other.fittings(), id, REJECT, next);
            }
         }
      }
   }

   void validate(SpatialRoads.Geometry geometry, Set<UUID> replacing, SpatialRoads.Neighbors near) {
      this.validate(geometry, replacing, near, REJECT);
   }

   void validate(SpatialRoads.Geometry geometry, Set<UUID> replacing, SpatialRoads.Neighbors near, SpatialRoads.Report report) {
      this.validate(geometry, replacing, near, report, g -> this.get(g.segment().edge().id()) == g ? this.solid(g.segment().edge().id()) : g.decks());
   }

   void validate(
      SpatialRoads.Geometry input,
      Set<UUID> replacing,
      SpatialRoads.Neighbors topology,
      SpatialRoads.Report report,
      Function<SpatialRoads.Geometry, List<RoadEnvelope.Deck>> pavement
   ) {
      this.validate(input, replacing, report, pavement, new SpatialRoads.ValidationSession(topology, List.of()));
   }

   void validate(
      SpatialRoads.Geometry input,
      Set<UUID> replacing,
      SpatialRoads.Report report,
      Function<SpatialRoads.Geometry, List<RoadEnvelope.Deck>> pavement,
      SpatialRoads.ValidationSession validation
   ) {
      // Ignore placement violations only. The caller still resolves topology,
      // bakes collision geometry and authorizes every affected chunk.
      if (ForceBuild.enabled()) return;
      SpatialRoads.Geometry geometry = validation.actual(input);
      SpatialRoads.Neighbors near = validation::at;
      boolean own = validation.checkedOwn.add(geometry.segment().edge().id());
      BitSet localFaces = new BitSet();
      ArrayList<RoadEnvelope.Deck> assemblies = new ArrayList<>();
      if (own) {
         for (Gantries.Gantry fixture : geometry.presented().edge().gantries()) {
            List<RoadFixtures.Part> pieces = Gantries.frameParts(
               fixture, geometry.ribbon(), geometry.segment().edge().profile(), geometry.segment().edge().structure() == RoadGraph.Structure.ELEVATED
            );
            List<RoadEnvelope.Deck> contacts = pieces.stream().flatMap(piece -> piece.collision().stream()).toList();
            checkFixtures(contacts, List.copyOf(assemblies), fixture.id(), report, null, validation);

            for (RoadEnvelope.Deck contact : contacts) {
               validation.index(geometry.decks()).collect(contact, localFaces);

               for (int i = localFaces.nextSetBit(0); i >= 0; i = localFaces.nextSetBit(i + 1)) {
                  RoadEnvelope.Deck deck = geometry.decks().get(i);
                  RoadEnvelope.Violation problem = RoadEnvelope.check(contact, deck);
                  if (problem != null && RoadEnvelope.aboveSurface(contact, deck)) {
                     report.problem(fixture.id(), problem, "龙门架 ");
                  }
               }
            }

            assemblies.addAll(contacts);
         }
      }

      HashSet<UUID> candidates = new HashSet<>();

      for (long chunk : geometry.chunks()) {
         candidates.addAll(this.in(chunk));
      }

      candidates.removeAll(replacing);
      candidates.removeIf(idx -> {
         SpatialRoads.Geometry peerx = validation.actual(this.get(idx));
         RoadForm a = geometry.segment().edge().form();
         RoadForm b = peerx.segment().edge().form();
         if (a != null && b != null && a.group().equals(b.group()) && a.classic() && b.classic()) {
            return true;
         } else if (!InterchangeLayout.same(geometry.segment().edge(), peerx.segment().edge())) {
            return false;
         } else {
            checkAdjusted(geometry, peerx, report, validation);
            checkFixtures(geometry.fittings(), peerx.decks(), idx, report, null, validation);
            checkFixtures(peerx.fittings(), geometry.decks(), idx, report, null, validation);
            checkFixtures(geometry.fittings(), peerx.fittings(), idx, report, null, validation);
            return true;
         }
      });
      HashMap<UUID, RoadJunctions.LocalOverlap> junctionMouths = new HashMap<>();
      HashMap<UUID, Set<Integer>> shared = new HashMap<>();
      HashMap<UUID, Set<Integer>> reverseShared = new HashMap<>();
      HashMap<UUID, Map<RoadEnvelope.Deck, RoadEnvelope.Deck>> planes = new HashMap<>();
      HashMap<UUID, Map<RoadEnvelope.Deck, RoadEnvelope.Deck>> reversePlanes = new HashMap<>();

      for (UUID id : candidates) {
         SpatialRoads.Geometry other = validation.actual(this.get(id));
         checkRoadFixtures(geometry, other, id, report, pavement, validation);
         checkRoadFixtures(other, geometry, id, report, pavement, validation);
         checkFixtures(geometry.fittings(), other.fittings(), id, report, geometry, validation);
         if (geometry.segment().edge().laneConnector()) {
            Map<RoadEnvelope.Deck, RoadEnvelope.Deck> plane = slowPlane(geometry, other, other.ribbon(), near);
            planes.put(id, plane);
            shared.put(id, shared(geometry, other, geometry.decks(), SlowCrossings.atMotorPlane(other.decks(), plane), near));
         }

         if (other.segment().edge().laneConnector()) {
            Map<RoadEnvelope.Deck, RoadEnvelope.Deck> plane = slowPlane(other, geometry, geometry.ribbon(), near);
            reversePlanes.put(id, plane);
            reverseShared.put(id, shared(other, geometry, other.decks(), SlowCrossings.atMotorPlane(geometry.decks(), plane), near));
         }
      }

      for (int ix = 0; ix < geometry.decks().size(); ix++) {
         if ((ix & 63) == 0) {
            LatestPreviewWork.check();
         }

         RoadEnvelope.Deck face = geometry.decks().get(ix);
         if (own && geometry.segment().edge().interchange() == null) {
            validation.index(geometry.decks()).collect(face, localFaces);

            for (int j = localFaces.nextSetBit(0); j >= 0 && j < ix; j = localFaces.nextSetBit(j + 1)) {
               RoadEnvelope.Deck otherx = geometry.decks().get(j);
               RoadEnvelope.Violation issue = RoadEnvelope.check(face, otherx);
               if (issue != null) {
                  report.problem(geometry.segment().edge().id(), issue, "同一路段 ");
               }
            }
         }

         for (UUID id : candidates) {
            SpatialRoads.Geometry peer = validation.actual(this.get(id));
            validation.index(peer.decks()).collect(face, localFaces);

            for (int jx = localFaces.nextSetBit(0); jx >= 0; jx = localFaces.nextSetBit(jx + 1)) {
               RoadEnvelope.Deck otherx = peer.decks().get(jx);
               RoadEnvelope.Violation issue = RoadEnvelope.check(face, otherx);
               if (issue != null) {
                  List<Point3> overlap = RoadEnvelope.overlap(face, otherx);
                  if ((
                        !shared.getOrDefault(id, Set.of()).contains(face.strip())
                           || !RoadEnvelope.coplanarOverlap(face, planes.get(id).getOrDefault(otherx, otherx))
                     )
                     && (
                        !reverseShared.getOrDefault(id, Set.of()).contains(otherx.strip())
                           || !RoadEnvelope.coplanarOverlap(reversePlanes.get(id).getOrDefault(face, face), otherx)
                     )) {
                     RoadGraph.Segment known = peer.segment();
                     if (!RailCrossings.shared(geometry.segment(), geometry.ribbon(), known, peer.ribbon(), overlap)) {
                        RoadJunctions.LocalOverlap mouth = junctionMouths.computeIfAbsent(
                           id, k -> RoadJunctions.localOverlap(geometry.segment(), known, geometry.ribbon(), peer.ribbon())
                        );
                        if (!mouth.allows(face, otherx, overlap)) {
                           report.problem(id, issue, "相邻路段 ");
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private static Map<Integer, List<RoadEnvelope.Deck>> referenceStrips(SpatialRoads.Geometry g) {
      RoadGraph.Edge e = g.segment().edge();
      InterchangeLayout.Piece piece = e.interchange();
      List<InterchangeLayout.Knot> ref = piece.nominal();
      InterchangeLayout.Piece base = new InterchangeLayout.Piece(piece.group(), piece.style(), piece.order(), piece.name(), ref);
      RoadRibbon nominal = base.ribbon(ref.get(0).point(), ref.get(ref.size() - 1).point(), e.profile().width());
      List<RoadRibbon.Station> authored = piece.ribbon(g.segment().start().position(), g.segment().end().position(), e.profile().width()).stations();
      List<RoadRibbon.Station> original = nominal.stations();
      ArrayList<RoadRibbon.Station> rows = new ArrayList<>();
      int next = 1;

      for (RoadRibbon.Station row : g.ribbon().stations()) {
         while (next < authored.size() - 1 && authored.get(next).length() < row.length()) {
            next++;
         }

         RoadRibbon.Station a = authored.get(next - 1);
         RoadRibbon.Station b = authored.get(next);
         double fraction = Math.max(0.0, Math.min(1.0, (row.length() - a.length()) / Math.max(1.0E-12, b.length() - a.length())));
         double meter = original.get(next - 1).length() + (original.get(next).length() - original.get(next - 1).length()) * fraction;
         RoadRibbon.Station at = nominal.station(meter);
         rows.add(new RoadRibbon.Station(at.center(), at.rightX(), at.rightZ(), row.length(), at.widthScale(), at.widening(), at.crossGrade()));
      }

      return RoadEnvelope.decks(new RoadRibbon(rows), e.profile(), e.clearance()).stream().collect(Collectors.groupingBy(RoadEnvelope.Deck::strip));
   }

   private static boolean touchingEnds(SpatialRoads.Geometry a, int stripA, SpatialRoads.Geometry b, int stripB) {
      HashSet<UUID> ends = new HashSet<>();
      if (stripA == 1) {
         ends.add(a.segment().start().id());
      }

      if (stripA == a.ribbon().stations().size() - 1) {
         ends.add(a.segment().end().id());
      }

      return stripB == 1 && ends.contains(b.segment().start().id()) || stripB == b.ribbon().stations().size() - 1 && ends.contains(b.segment().end().id());
   }

   static void checkAdjusted(SpatialRoads.Geometry first, SpatialRoads.Geometry second, SpatialRoads.Report report, SpatialRoads.ValidationSession validation) {
      InterchangeLayout.Piece a = first.segment().edge().interchange();
      InterchangeLayout.Piece b = second.segment().edge().interchange();
      if (!a.reference().isEmpty() || !b.reference().isEmpty()) {
         RoadGraph.Segment one = first.segment();
         RoadGraph.Segment two = second.segment();
         boolean joined = one.start().id().equals(two.start().id())
            || one.start().id().equals(two.end().id())
            || one.end().id().equals(two.start().id())
            || one.end().id().equals(two.end().id());
         RoadJunctions.LocalOverlap junction = joined ? RoadJunctions.localOverlap(one, two) : null;
         Map<Integer, List<RoadEnvelope.Deck>> left = null;
         Map<Integer, List<RoadEnvelope.Deck>> right = null;
         Map<RoadEnvelope.Deck, RoadEnvelope.Deck> plane = Map.of();
         Map<RoadEnvelope.Deck, RoadEnvelope.Deck> reversePlane = Map.of();
         Set<Integer> shared = Set.of();
         Set<Integer> reverseShared = Set.of();
         boolean contactsReady = false;
         BitSet candidates = new BitSet();

         for (RoadEnvelope.Deck f : first.decks()) {
            validation.index(second.decks()).collect(f, candidates);

            for (int j = candidates.nextSetBit(0); j >= 0; j = candidates.nextSetBit(j + 1)) {
               RoadEnvelope.Deck g = second.decks().get(j);
               RoadEnvelope.Violation issue = RoadEnvelope.check(f, g);
               if (issue != null) {
                  if (one.edge().laneConnector() != two.edge().laneConnector()) {
                     issue = one.edge().laneConnector()
                        ? InterchangeLandings.check(two, second.ribbon(), g, one, f, issue)
                        : InterchangeLandings.check(one, first.ribbon(), f, two, g, issue);
                     if (issue == null) {
                        continue;
                     }
                  }

                  if ((!first.segment().edge().alignment().equals(second.segment().edge().alignment()) || !touchingEnds(first, f.strip(), second, g.strip()))
                     && (junction == null || !RoadEnvelope.coplanarOverlap(f, g) || !junction.allows(f, g, RoadEnvelope.overlap(f, g)))) {
                     if (!contactsReady) {
                        SpatialRoads.Neighbors near = validation::at;
                        if (first.segment().edge().laneConnector() && TrafficSignals.slowPath(second.segment().edge().profile())) {
                           plane = slowPlane(first, second, second.ribbon(), near);
                           shared = shared(first, second, first.decks(), SlowCrossings.atMotorPlane(second.decks(), plane), near);
                        }

                        if (second.segment().edge().laneConnector() && TrafficSignals.slowPath(first.segment().edge().profile())) {
                           reversePlane = slowPlane(second, first, first.ribbon(), near);
                           reverseShared = shared(second, first, second.decks(), SlowCrossings.atMotorPlane(first.decks(), reversePlane), near);
                        }

                        contactsReady = true;
                     }

                     if ((!shared.contains(f.strip()) || !RoadEnvelope.coplanarOverlap(f, plane.getOrDefault(g, g)))
                        && (!reverseShared.contains(g.strip()) || !RoadEnvelope.coplanarOverlap(reversePlane.getOrDefault(f, f), g))) {
                        if (left == null) {
                           left = validation.reference(first);
                           right = validation.reference(second);
                        }

                        boolean merge = false;

                        for (RoadEnvelope.Deck rf : left.getOrDefault(f.strip(), List.of())) {
                           for (RoadEnvelope.Deck rg : right.getOrDefault(g.strip(), List.of())) {
                              if (RoadEnvelope.check(rf, rg) != null) {
                                 merge = true;
                                 break;
                              }
                           }
                        }

                        if ((merge || !a.junctionFill() || !b.junctionFill() || !RoadEnvelope.coplanarOverlap(f, g)) && !merge) {
                           report.problem(second.segment().edge().id(), issue, a.name() + " / " + b.name() + " ");
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private static List<RoadEnvelope.Deck> fixturePavement(SpatialRoads.Geometry owner, SpatialRoads.Geometry road, SpatialRoads.ValidationSession validation) {
      RoadGraph.Segment s = road.segment();
      RoadGraph.Segment peer = owner.segment();

      for (boolean start : new boolean[]{true, false}) {
         RoadGraph.Node node = start ? s.start() : s.end();
         boolean otherStart = node.id().equals(peer.start().id());
         if ((otherStart || node.id().equals(peer.end().id()))
            && node.socket() == null
            && joinsStructure(s, start, peer, otherStart)
            && fixedEnd(peer, otherStart)
            && !validation.topology
               .at(node.id())
               .stream()
               .anyMatch(g -> !g.segment().edge().id().equals(s.edge().id()) && !g.segment().edge().id().equals(peer.edge().id()))) {
            RoadRibbon.Station frame = owner.ribbon().station(otherStart ? 0.0 : owner.ribbon().length());
            RoadRibbon.Station end = road.ribbon().station(start ? 0.0 : road.ribbon().length());
            double sign = start == otherStart ? -1.0 : 1.0;
            double x = sign * frame.rightX();
            double z = sign * frame.rightZ();
            if (!(end.rightX() * x + end.rightZ() * z <= Math.cos(Math.PI / 6))) {
               RoadRibbon path = meetFrame(road.ribbon(), s, start, x, z, null);
               if (path != road.ribbon()) {
                  return RoadEnvelope.decks(path, s.edge().profile(), s.edge().clearance());
               }
            }
         }
      }

      return road.decks();
   }

   private static void checkRoadFixtures(
      SpatialRoads.Geometry owner,
      SpatialRoads.Geometry road,
      UUID id,
      SpatialRoads.Report report,
      Function<SpatialRoads.Geometry, List<RoadEnvelope.Deck>> pavement,
      SpatialRoads.ValidationSession validation
   ) {
      List<RoadEnvelope.Deck> fittings = owner.fittings();
      if (!fittings.isEmpty()) {
         List<RoadEnvelope.Deck> surface = fixturePavement(owner, road, validation);
         if (fittings.stream().noneMatch(d -> d.contact() == RoadEnvelope.Contact.SIGNAL_POST)) {
            checkFixtures(fittings, surface, id, report, owner, validation);
         } else {
            ArrayList<RoadEnvelope.Deck> posts = new ArrayList<>();
            ArrayList<RoadEnvelope.Deck> others = new ArrayList<>();

            for (RoadEnvelope.Deck part : fittings) {
               (part.contact() == RoadEnvelope.Contact.SIGNAL_POST ? posts : others).add(part);
            }

            checkFixtures(posts, pavement.apply(road), id, report, owner, validation);
            checkFixtures(others, surface, id, report, owner, validation);
         }
      }
   }

   private static void checkFixtures(List<RoadEnvelope.Deck> left, List<RoadEnvelope.Deck> right, UUID object, SpatialRoads.Report report) {
      checkFixtures(left, right, object, report, null);
   }

   private static void checkFixtures(
      List<RoadEnvelope.Deck> left, List<RoadEnvelope.Deck> right, UUID object, SpatialRoads.Report report, SpatialRoads.Geometry source
   ) {
      checkFixtures(left, right, object, report, source, null);
   }

   private static void checkFixtures(
      List<RoadEnvelope.Deck> left,
      List<RoadEnvelope.Deck> right,
      UUID object,
      SpatialRoads.Report report,
      SpatialRoads.Geometry source,
      SpatialRoads.ValidationSession validation
   ) {
      if (!left.isEmpty() && !right.isEmpty()) {
         ClearanceCandidates index = validation == null ? new ClearanceCandidates(right) : validation.index(right);
         BitSet nearby = new BitSet();
         Map<RoadEnvelope.Deck, String> gantryFaces = null;
         Map<RoadEnvelope.Deck, RoadFixtures.Part> fixtureFaces = null;

         for (RoadEnvelope.Deck a : left) {
            index.collect(a, nearby);

            for (int i = nearby.nextSetBit(0); i >= 0; i = nearby.nextSetBit(i + 1)) {
               RoadEnvelope.Deck b = right.get(i);
               RoadEnvelope.Violation conflict = RoadEnvelope.check(a, b);
               if (conflict != null) {
                  String label = "设施 ";
                  if (source != null) {
                     if (gantryFaces == null) {
                        gantryFaces = new HashMap<>();
                        RoadGraph.Edge edge = source.presented().edge();

                        for (Gantries.Gantry g : edge.gantries()) {
                           Point3 p = Gantries.foot(g, source.ribbon());
                           String detail = String.format(Locale.ROOT, "手动龙门架（%s，锚点 %.1f, %.1f, %.1f，可在设施面板移动架位） ", g.kind().label, p.x(), p.y(), p.z());

                           for (RoadFixtures.Part part : Gantries.frameParts(
                              g, source.ribbon(), edge.profile(), edge.structure() == RoadGraph.Structure.ELEVATED
                           )) {
                              for (RoadEnvelope.Deck face : part.collision()) {
                                 gantryFaces.put(face, detail);
                              }
                           }
                        }
                     }

                     label = gantryFaces.get(a);
                     if (label == null) {
                        if (fixtureFaces == null) {
                           fixtureFaces = new HashMap<>();

                           for (RoadFixtures.Part part : source.fixtures()) {
                              if (part.solid()) {
                                 for (RoadEnvelope.Deck face : part.collision()) {
                                    fixtureFaces.put(face, part);
                                    fixtureFaces.put(face.asPier(), part);
                                 }
                              }
                           }
                        }

                        RoadFixtures.Part partx = fixtureFaces.get(a);
                        label = (a.pier() ? "自动桥墩 " : "设施 ")
                           + (partx == null ? "" : String.format(Locale.ROOT, "%s/%.2f×%.2f m ", partx.surface(), partx.width(), partx.height()));
                     }
                  }

                  report.problem(object, conflict, label);
               }
            }
         }
      }
   }

   private record AccessFrame(double x, double z) {
   }

   private record ApproachPiece(RoadGraph.Segment road, boolean starts) {
      RoadGraph.Node far() {
         return this.starts ? this.road.end() : this.road.start();
      }
   }

   private record BoundaryHeight(SpatialRoads.Geometry source, RoadRibbon path, double low, double high) {
   }

   private record ChunkStamp(long epoch, long value) {
   }

   public record ClientRoad(
      RoadGraph.Segment segment,
      RoadRibbon full,
      RoadRibbon path,
      List<RoadEnvelope.Deck> decks,
      Map<Integer, List<RoadEnvelope.Deck>> lanes,
      List<RoadEnvelope.Deck> opening,
      List<RoadEnvelope.Deck> gore,
      JunctionFaces surface,
      List<RoadFixtures.Part> fixtures,
      List<SlowCrossings.Mark> crossings,
      List<RoadPaint.Strip> paint,
      RailCrossings.Approaches approaches,
      List<PlantingPavement> paving,
      long revision
   ) {
   }

   public record ClientTopology(Map<UUID, SpatialRoads.ClientRoad> roads, Map<UUID, Set<Long>> tracking, Map<UUID, RoadJunctions.Hub> hubs, Set<Long> chunks) {
   }

   private static final class Column {
      final long stamp;
      final int x;
      final int z;
      private final WalkEdge pedestrian;
      private List<RoadEnvelope.Deck> faces;
      private List<SpatialRoads.Geometry> pendingBoundaries = List.of();
      private List<VoxelShape> shapes;
      private double low = Double.POSITIVE_INFINITY;
      private double high = Double.NEGATIVE_INFINITY;

      Column(long stamp, int x, int z, Collection<RoadEnvelope.Deck> candidates) {
         this.stamp = stamp;
         this.x = x;
         this.z = z;
         ArrayList<RoadEnvelope.Deck> local = new ArrayList<>();

         for (RoadEnvelope.Deck face : candidates) {
            Point3 a = face.a();
            Point3 b = face.b();
            Point3 c = face.c();
            if (face.mayCover(x, z, x + 1, z + 1)) {
               local.add(face);
               this.low = Math.min(this.low, Math.min(a.y(), Math.min(b.y(), c.y())) - Math.max(2.4414062E-4F, face.thickness()));
               this.high = Math.max(this.high, Math.max(a.y(), Math.max(b.y(), c.y())));
            }
         }

         this.faces = List.copyOf(local);
         this.pedestrian = WalkEdge.of(x, z, this.faces);
      }

      void deferBoundary(SpatialRoads.Geometry road, SpatialRoads.BoundaryHeight range) {
         if (this.pendingBoundaries.isEmpty()) {
            this.pendingBoundaries = new ArrayList<>();
         }

         this.pendingBoundaries.add(road);
         this.low = Math.min(this.low, range.low());
         this.high = Math.max(this.high, range.high());
      }

      long stamp() {
         return this.stamp;
      }

      boolean intersectsHeight(double y0, double y1) {
         return y0 <= this.high && y1 >= this.low;
      }

      List<VoxelShape> shapes() {
         if (this.shapes == null) {
            this.shapes = CollisionColumnRaster.shapes(this.faces, this.x, this.z);
            this.faces = List.of();
            if (this.pedestrian != null) {
               this.shapes = this.pedestrian.contacts(this.shapes);
            }

            this.low = Double.POSITIVE_INFINITY;
            this.high = Double.NEGATIVE_INFINITY;

            for (VoxelShape shape : this.shapes) {
               this.low = Math.min(this.low, shape.min(Axis.Y));
               this.high = Math.max(this.high, shape.max(Axis.Y));
            }
         }

         return this.shapes;
      }
   }

   private static final class ContactMemo {
      final IdentityHashMap<List<RoadEnvelope.Deck>, Integer> ids = new IdentityHashMap<>();
      final Map<SpatialRoads.ContactMemo.Key, Set<Integer>> strips = new HashMap<>();

      int id(List<RoadEnvelope.Deck> faces) {
         return this.ids.computeIfAbsent(faces, k -> this.ids.size());
      }

      record Key(UUID branch, int faces, Map<UUID, Integer> family) {
      }
   }

   private record Coverage(Set<Footprint.Cell> cells, Set<Long> chunks) {
   }

   private record Crossing(List<SlowCrossings.Mark> marks, Map<Integer, List<RoadEnvelope.Deck>> masks, List<RoadEnvelope.Deck> decks) {
   }

   private final class DerivationQueue {
      private final Executor executor;
      private final ExecutorService owned;
      private final Map<UUID, Long> generations = new HashMap<>();
      private final LinkedHashSet<UUID> pending = new LinkedHashSet<>();
      private final Map<UUID, SpatialRoads.DerivedRoad> published = new HashMap<>();
      private FutureTask<SpatialRoads.DeriveResult> running;
      private UUID runningGroup;
      private long lifecycle;
      private long generation;
      private long buildNanos;
      private long accepted;
      private long discarded;
      private boolean closed;

      DerivationQueue() {
         this.owned = Executors.newSingleThreadExecutor(task -> {
            Thread worker = new Thread(task, "SplineRoads-client-geometry");
            worker.setDaemon(true);
            return worker;
         });
         this.executor = this.owned;
      }

      DerivationQueue(Executor executor) {
         this.executor = executor;
         this.owned = null;
      }

      void changed(SpatialRoads.Geometry g, boolean removed) {
         if (!this.closed) {
            UUID id = g.segment().edge().id();
            if (removed) {
               this.published.remove(id);
            }

            HashSet<UUID> groups = new HashSet<>();
            InterchangeLayout.Piece piece = g.segment().edge().interchange();
            if (piece != null) {
               groups.add(piece.group());
            }

            HashSet<UUID> affected = new HashSet<>();

            for (long chunk : g.chunks()) {
               affected.addAll(SpatialRoads.this.in(chunk));
            }

            for (RoadGraph.Node node : List.of(g.segment().start(), g.segment().end())) {
               affected.addAll(SpatialRoads.this.incident(node.id()));
            }

            affected.addAll(SpatialRoads.this.alignments.getOrDefault(g.segment().edge().alignment(), Set.of()));

            for (UUID other : affected) {
               SpatialRoads.Geometry peer = SpatialRoads.this.get(other);
               if (peer != null && peer.segment().edge().interchange() != null) {
                  groups.add(peer.segment().edge().interchange().group());
               }
            }

            for (UUID group : groups) {
               this.generations.put(group, ++this.generation);
               if (SpatialRoads.this.interchangeRoads.containsKey(group)) {
                  this.pending.add(group);
               } else {
                  this.pending.remove(group);
                  this.generations.remove(group);
               }
            }
         }
      }

      SpatialRoads.DerivedRoad ready(UUID id) {
         SpatialRoads.DerivedRoad ready = this.published.get(id);
         return ready != null && ready.source() == SpatialRoads.this.get(id) ? ready : null;
      }

      boolean derivingGroup(SpatialRoads.Geometry geometry) {
         InterchangeLayout.Piece piece = geometry.segment().edge().interchange();
         return piece != null && (piece.group().equals(this.runningGroup) || this.pending.contains(piece.group()));
      }

      void poll() {
         if (!this.closed) {
            if (this.running != null && this.running.isDone()) {
               SpatialRoads.DeriveResult result;
               try {
                  result = this.running.get();
               } catch (CancellationException var9) {
                  this.running = null;
                  this.runningGroup = null;
                  return;
               } catch (InterruptedException var10) {
                  Thread.currentThread().interrupt();
                  return;
               } catch (ExecutionException var11) {
                  this.running = null;
                  this.runningGroup = null;
                  throw new IllegalStateException("Road geometry worker failed", var11.getCause());
               }

               this.running = null;
               this.runningGroup = null;
               this.buildNanos = this.buildNanos + result.nanos();
               SpatialRoads.DeriveRequest request = result.request();
               if (request.lifecycle() == this.lifecycle && Objects.equals(this.generations.get(request.group()), request.generation())) {
                  HashSet<Long> collisionChunks = new HashSet<>();

                  for (Entry<UUID, SpatialRoads.DerivedRoad> entry : result.roads().entrySet()) {
                     UUID id = entry.getKey();
                     SpatialRoads.DerivedRoad next = entry.getValue();
                     if (SpatialRoads.this.get(id) != next.source()) {
                        SpatialRoads.Geometry current = SpatialRoads.this.get(id);
                        if (current == null
                           || !FixtureEdits.sameRoadShape(next.source().segment(), current.segment())
                           || !next.source().segment().start().equals(current.segment().start())
                           || !next.source().segment().end().equals(current.segment().end())) {
                           continue;
                        }

                        next = SpatialRoads.withFixtureSource(next, current);
                     }

                     SpatialRoads.DerivedRoad previous = this.published.put(id, next);
                     if (previous == null || previous.surface() != next.surface() || previous.roadside() != next.roadside()) {
                        SpatialRoads.this.goreRevisions.put(id, SpatialRoads.this.serial.incrementAndGet());
                     }

                     if (result.changedContacts().contains(id)) {
                        collisionChunks.addAll(next.source().chunks());
                     }
                  }

                  if (!collisionChunks.isEmpty()) {
                     SpatialRoads.this.vehicleChanged(collisionChunks);
                  }

                  this.accepted++;
               } else {
                  this.discarded++;
               }
            }

            if (this.running == null && !this.pending.isEmpty()) {
               Iterator<UUID> iterator = this.pending.iterator();
               UUID group = iterator.next();
               iterator.remove();
               List<UUID> members = SpatialRoads.this.interchangeRoads.getOrDefault(group, Set.of()).stream().sorted().toList();
               if (!members.isEmpty()) {
                  SpatialRoads snapshot = SpatialRoads.this.derivationCopy(members);
                  HashMap<UUID, SpatialRoads.DerivedRoad> previousx = new HashMap<>();

                  for (UUID idx : members) {
                     SpatialRoads.DerivedRoad ready = this.ready(idx);
                     if (ready != null) {
                        previousx.put(idx, ready);
                     }
                  }

                  for (SpatialRoads.DerivedRoad old : previousx.values()) {
                     if (old.layout() != null) {
                        snapshot.interchangeGores.put(group, old.layout());
                        break;
                     }
                  }

                  SpatialRoads.DeriveRequest request = new SpatialRoads.DeriveRequest(
                     group, this.generations.get(group), this.lifecycle, snapshot, members, Map.copyOf(previousx)
                  );
                  this.runningGroup = group;
                  this.running = new FutureTask<>(() -> SpatialRoads.derive(request));
                  this.executor.execute(this.running);
               }
            }
         }
      }

      void close() {
         this.closed = true;
         this.lifecycle++;
         this.pending.clear();
         this.generations.clear();
         this.published.clear();
         if (this.running != null) {
            this.running.cancel(true);
            this.running = null;
         }

         this.runningGroup = null;
         if (this.owned != null) {
            this.owned.shutdownNow();
         }
      }
   }

   private record DeriveRequest(
      UUID group, long generation, long lifecycle, SpatialRoads snapshot, List<UUID> members, Map<UUID, SpatialRoads.DerivedRoad> previous
   ) {
   }

   private record DeriveResult(SpatialRoads.DeriveRequest request, Map<UUID, SpatialRoads.DerivedRoad> roads, Set<UUID> changedContacts, long nanos) {
   }

   private record DerivedRoad(
      SpatialRoads.Geometry source,
      RoadRibbon path,
      Map<Integer, List<RoadEnvelope.Deck>> lanes,
      List<RoadEnvelope.Deck> opening,
      List<RoadEnvelope.Deck> gore,
      List<RoadPaint.DividerSpan> railWindows,
      RampGore.Layout layout,
      JunctionFaces surface,
      SpatialRoads.Roadside roadside
   ) {
   }

   record Geometry(
      RoadGraph.Segment segment,
      RoadGraph.Segment presented,
      RoadRibbon ribbon,
      List<RoadEnvelope.Deck> decks,
      Set<Footprint.Cell> cells,
      Set<Long> chunks,
      List<RoadFixtures.Part> fixtures,
      List<RoadEnvelope.Deck> fittings,
      Map<Footprint.Cell, List<RoadEnvelope.Deck>> fixtureCells
   ) {
      static SpatialRoads.Geometry of(RoadGraph.Segment s) {
         return of(s, s);
      }

      static SpatialRoads.Geometry of(RoadGraph.Segment s, RoadGraph.Segment presented) {
         return build(s, presented, null, null);
      }

      static SpatialRoads.Geometry withRibbon(SpatialRoads.Geometry previous, RoadRibbon ribbon) {
         return build(previous.segment(), previous.presented(), null, ribbon);
      }

      static SpatialRoads.Geometry withDecks(SpatialRoads.Geometry previous, List<RoadEnvelope.Deck> decks) {
         return decks.equals(previous.decks())
            ? previous
            : new SpatialRoads.Geometry(
               previous.segment(),
               previous.presented(),
               previous.ribbon(),
               decks,
               previous.cells(),
               previous.chunks(),
               previous.fixtures(),
               previous.fittings(),
               previous.fixtureCells()
            );
      }

      SpatialRoads.Geometry withSupports(RoadGraph.Segment road) {
         RoadGraph.Segment display = new RoadGraph.Segment(
            this.presented.start(), this.presented.end(), this.presented.edge().withSupports(road.edge().supports())
         );
         return build(road, display, this, null);
      }

      static SpatialRoads.Geometry withFixtures(SpatialRoads.Geometry previous, RoadGraph.Segment s, RoadGraph.Segment presented) {
         if (!FixtureEdits.sameRoadShape(previous.segment(), s)) {
            throw new IllegalArgumentException("设施更新改变了路面");
         } else {
            return build(s, presented, previous, null);
         }
      }

      private static SpatialRoads.Geometry build(RoadGraph.Segment s, RoadGraph.Segment presented, SpatialRoads.Geometry previous, RoadRibbon shape) {
         RoadRibbon ribbon = shape != null ? shape : (previous == null ? s.ribbon() : previous.ribbon());
         HashSet<Footprint.Cell> cells = new HashSet<>();
         Footprint.visit(ribbon, s.edge().profile().width(), cells, 16384);
         // Both centre options own the island terrain. Do not insert a
         // phantom collision surface where only the inner rail was selected.
         Roundabouts.includeIslandCells(s, ribbon, cells);

         for (RoadEnvelope.Deck face : SlipRefuges.envelope(s, ribbon)) {
            Footprint.visit(new Footprint.Triangle(face.a(), face.b(), face.c()), cells, 16384);
         }

         List<RoadEnvelope.Deck> decks = previous != null
            ? previous.decks()
            : (
               s.edge().form() != null && (s.edge().form().classic() || !s.edge().surfaceForm().faces().isEmpty())
                  ? s.edge().surfaceForm().decks(s.start().position(), s.edge().clearance(), ribbon, s.edge().profile())
                  : RoadEnvelope.decks(ribbon, s.edge().profile(), s.edge().clearance())
            );
         List<RoadFixtures.Part> pierList = s.edge().supports().piers().stream().flatMap(p -> BridgePiers.parts(p, s.edge(), decks).stream()).toList();
         List<RoadFixtures.Part> fixtures = RoadFixtures.fixed(presented, ribbon, pierList);
         HashSet<RoadFixtures.Part> pierParts = new HashSet<>(pierList);
         List<RoadEnvelope.Deck> contacts = fixtures.stream()
            .flatMap(part -> pierParts.contains(part) ? part.collision().stream().map(RoadEnvelope.Deck::asPier) : part.collision().stream())
            .toList();
         HashMap<Footprint.Cell, List<RoadEnvelope.Deck>> fixtureCells = new HashMap<>();

         for (RoadEnvelope.Deck deck : contacts) {
            Footprint.forEachCell(new Footprint.Triangle(deck.a(), deck.b(), deck.c()), 16384, cellx -> {
               cells.add(cellx);
               fixtureCells.computeIfAbsent(cellx, k -> new ArrayList<>()).add(deck);
            });
            if (cells.size() > 16384) {
               throw new Footprint.BudgetExceeded();
            }
         }

         if (s.edge().form() != null) {
            Point3 origin = s.start().position();

            for (RoadForm.Face f : s.edge().surfaceForm().faces()) {
               if (f.layer() == RoadForm.Layer.DECK || f.layer() == RoadForm.Layer.WALK || f.solidDepth() > 0.0) {
                  Footprint.visit(new Footprint.Triangle(origin.add(f.a()), origin.add(f.b()), origin.add(f.c())), cells, 16384);
               }
            }
         }

         Set<Long> chunks = new HashSet<>();
         int radius = (int)Math.ceil(Math.max(s.edge().leftBoundary().maximumReach(), s.edge().rightBoundary().maximumReach()));
         if (s.edge().structure().excavated()) {
            radius = Math.max(2, radius);
         }

         if (s.edge().profile().bands().stream().anyMatch(b -> b.planting() != CrossSection.Planting.NONE)) {
            radius = Math.max(5, radius);
         }

         for (Footprint.Cell cell : cells) {
            for (int cx = cell.x() - radius >> 4; cx <= cell.x() + radius >> 4; cx++) {
               for (int cz = cell.z() - radius >> 4; cz <= cell.z() + radius >> 4; cz++) {
                  chunks.add(ChunkPos.asLong(cx, cz));
               }
            }
         }

         return new SpatialRoads.Geometry(
            s, presented, ribbon, decks, Collections.unmodifiableSet(cells), Set.copyOf(chunks), fixtures, contacts, Map.copyOf(fixtureCells)
         );
      }
   }

   private static final class InterchangeReplay {
      private final LinkedHashMap<UUID, SpatialRoads.InterchangeReplay.Saved> cache = new LinkedHashMap<>(128, 0.75F, true);
      private long weight;

      private void remember(SpatialRoads.Geometry base, SpatialRoads.ClientRoad road) {
         long cost = base.cells().size()
            + base.decks().size()
            + base.fixtureCells().size()
            + base.fittings().size()
            + base.fixtures().size()
            + base.ribbon().stations().size();
         if (road != null) {
            cost += road.gore().size() + road.opening().size() + road.paint().size() + road.fixtures().size() + road.decks().size();

            for (List<RoadEnvelope.Deck> lane : road.lanes().values()) {
               cost += lane.size();
            }

            if (road.surface() != null) {
               cost += road.surface().quads().size();
            }
         }

         SpatialRoads.InterchangeReplay.Saved old = this.cache.put(base.segment().edge().id(), new SpatialRoads.InterchangeReplay.Saved(base, road, cost));
         this.weight = this.weight + (cost - (old == null ? 0L : old.weight()));
         Iterator<SpatialRoads.InterchangeReplay.Saved> it = this.cache.values().iterator();

         while (this.cache.size() > 192 || this.weight > 320000L) {
            this.weight = this.weight - it.next().weight();
            it.remove();
         }
      }

      SpatialRoads.Geometry base(RoadGraph.Segment segment) {
         SpatialRoads.InterchangeReplay.Saved old = this.cache.get(segment.edge().id());
         if (old != null && old.base().segment().equals(segment)) {
            return old.base();
         } else {
            SpatialRoads.Geometry base = SpatialRoads.Geometry.of(segment);
            this.remember(base, null);
            return base;
         }
      }

      SpatialRoads.ClientRoad previous(UUID id) {
         SpatialRoads.InterchangeReplay.Saved saved = this.cache.get(id);
         return saved == null ? null : saved.road();
      }

      void clipped(SpatialRoads.ClientRoad road) {
         SpatialRoads.InterchangeReplay.Saved saved = this.cache.get(road.segment().edge().id());
         if (saved != null && saved.road() != road && saved.base().segment().equals(road.segment())) {
            this.remember(saved.base(), road);
         }
      }

      private record Saved(SpatialRoads.Geometry base, SpatialRoads.ClientRoad road, long weight) {
      }
   }

   @FunctionalInterface
   interface Neighbors {
      List<SpatialRoads.Geometry> at(UUID var1);

      default List<SpatialRoads.Geometry> attached(UUID node) {
         return List.of();
      }

      default boolean transfers(UUID alignment) {
         return false;
      }
   }

   private record NodeRefresh(RoadGraph.Node node, RoadJunctions.Hub previous, boolean compareCuts) {
   }

   private record Passage(
      double from,
      double to,
      double plainFrom,
      double plainTo,
      boolean zebra,
      double landing,
      List<Integer> landingSides,
      RoadJunctions.Arm arm,
      RoadJunctions.Arm branch,
      boolean flip,
      RoadRibbon.Approach lead
   ) {
   }

   private record PendingNode(RoadGraph.Node node, Set<UUID> alignments) {
   }

   private record RenderInputs(
      RoadGraph.Segment source,
      RoadGraph.Segment presented,
      RoadRibbon full,
      RoadRibbon path,
      List<RoadEnvelope.Deck> decks,
      Map<Integer, List<RoadEnvelope.Deck>> masks,
      List<RoadEnvelope.Deck> opening,
      List<RoadEnvelope.Deck> gore,
      List<SlowCrossings.Mark> crossings,
      List<RoadFixtures.Part> fixtures,
      List<RoadPaint.Strip> paint,
      RailCrossings.Approaches approaches,
      List<BoundaryMesh.Face> boundary
   ) {
   }

   private record RenderSnapshot(long inputStamp, long blockStamp, long renderStamp, SpatialRoads.RenderInputs inputs) {
   }

   interface Report {
      void problem(UUID var1, RoadEnvelope.Violation var2, String var3);
   }

   private record Roadside(List<RoadFixtures.Part> all, List<RoadEnvelope.Deck> contacts, CollisionFaceIndex cells, List<PlantingPavement> paving) {
   }

   static final class ValidationSession {
      final SpatialRoads.Neighbors topology;
      final Map<UUID, SpatialRoads.Geometry> actual = new HashMap<>();
      final Map<UUID, List<SpatialRoads.Geometry>> nodes = new HashMap<>();
      final Map<UUID, Map<Integer, List<RoadEnvelope.Deck>>> references = new HashMap<>();
      final Set<UUID> checkedOwn = new HashSet<>();
      final IdentityHashMap<List<RoadEnvelope.Deck>, ClearanceCandidates> indexes = new IdentityHashMap<>();

      ValidationSession(SpatialRoads.Neighbors topology, Collection<SpatialRoads.Geometry> prepared) {
         this.topology = topology;

         for (SpatialRoads.Geometry geometry : prepared) {
            this.actual.put(geometry.segment().edge().id(), geometry);
         }
      }

      SpatialRoads.Geometry actual(SpatialRoads.Geometry geometry) {
         return this.actual.computeIfAbsent(geometry.segment().edge().id(), id -> SpatialRoads.mouthGeometry(geometry, this.topology));
      }

      List<SpatialRoads.Geometry> at(UUID node) {
         return this.nodes.computeIfAbsent(node, id -> this.topology.at(id).stream().map(this::actual).toList());
      }

      ClearanceCandidates index(List<RoadEnvelope.Deck> faces) {
         return this.indexes.computeIfAbsent(faces, ClearanceCandidates::new);
      }

      Map<Integer, List<RoadEnvelope.Deck>> reference(SpatialRoads.Geometry geometry) {
         return this.references.computeIfAbsent(geometry.segment().edge().id(), id -> SpatialRoads.referenceStrips(geometry));
      }
   }

   private record WeatherTile(long stamp, double[] tops) {
   }
}
