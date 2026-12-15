package com.sora.splineroads.editor;

import com.sora.splineroads.RoadCollisionBlocks;
import com.sora.splineroads.editor.client.UltraClient;
import com.sora.splineroads.graph.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Server-thread observer. Does not call advance(), request tickets, or force loads during the measurement. */
@Mod.EventBusSubscriber(modid="splineroads", value=Dist.CLIENT)
public final class UltraObserver {
    public record Result(long nanos, List<RoadGraph.Segment> roads, String details) {}
    private record Watch(UUID id, boolean undo, long start, CompletableFuture<Result> finished) {}
    private static volatile Watch current;
    private static long accepted, done, previous, checkpointWait, nextLog;
    private static int pendingTicks, lastApplied;
    private static boolean wasPending;
    private static final String MODE = System.getProperty("sr.ultraClient", "");
    private static boolean auditedUndo;
    public static volatile List<RoadGraph.Segment> reloaded;

    public static CompletableFuture<Result> watch(UUID id, boolean undo, long start) {
        var w = new Watch(id, undo, start, new CompletableFuture<>());
        accepted = done = previous = checkpointWait = nextLog = 0;
        pendingTicks = 0;
        lastApplied = -1;
        wasPending = false;
        current = w;
        return w.finished();
    }
    @SuppressWarnings("unchecked")
    private static Map<UUID, ConstructionJobs.Job> jobs(GraphStorage store) throws ReflectiveOperationException {
        var field = ConstructionJobs.class.getDeclaredField("jobs");
        field.setAccessible(true);
        return (Map<UUID, ConstructionJobs.Job>) field.get(store.jobs);
    }
    public static UUID onlyJob(ServerLevel level) {
        try {
            var map = jobs(GraphStorage.in(level));
            if (map.size() != 1) throw new IllegalStateException("Expected one dedicated test job, found " + map.size());
            return map.keySet().iterator().next();
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }
    private static String ms(long nanos) {
        return String.format(Locale.ROOT, "%.3f", nanos / 1e6);
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void observe(TickEvent.LevelTickEvent event) {
        if (MODE.isEmpty() || event.phase != TickEvent.Phase.END || !(event.level instanceof ServerLevel level)
            || !level.dimension().equals(Level.OVERWORLD)) return;
        if (reloaded == null && (MODE.equals("return") || MODE.equals("rejoin"))) {
            var graph = GraphStorage.in(level).graph;
            var roads = graph.edges().stream().map(e -> graph.segment(e.id())).toList();
            if (roads.stream().anyMatch(s -> s.edge().interchange() != null)) reloaded = roads;
        }
        var w = current;
        if (w == null || w.finished().isDone()) return;
        try {
            var store = GraphStorage.in(level);
            var job = jobs(store).get(w.id());
            if (job == null) return;
            if (job.paused) throw new IllegalStateException("Paused " + job.phase + " " + job.message);
            if (job.speed != ConstructionJobs.Speed.BALANCED) throw new IllegalStateException("Non-default construction speed");
            long now = System.nanoTime();
            if (accepted == 0) accepted = now;
            boolean pending = Files.exists(TerrainJournal.file(level));
            if (wasPending) checkpointWait += now - previous;
            if (pending) pendingTicks++;
            wasPending = pending;
            previous = now;
            if (nextLog < now || (job.applied != lastApplied && job.applied % 10 == 0)) {
                UltraClient.log("server=" + job.phase + " id=" + job.id + " elapsedMs=" + ms(now - w.start())
                    + " applied=" + job.applied + "/" + job.steps.size() + " chunks=" + job.visited.size()
                    + " checkpoint=" + pending + " MSPT=" + level.getServer().getAverageTickTime());
                nextLog = now + 5_000_000_000L;
            }
            lastApplied = job.applied;
            if (job.phase != (w.undo() ? ConstructionJobs.Phase.CANCELLED : ConstructionJobs.Phase.DONE)) return;
            if (done == 0) done = now;
            if (pending) return;
            if (job.steps.isEmpty() || job.applied != (w.undo() ? 0 : job.steps.size()) ||
                !job.id.equals(store.history.pending(job.owner, !w.undo()).id()))
                throw new IllegalStateException("Cursor/history does not match confirmed transaction");
            var change = job.previewChange();
            var expected = w.undo() ? change.before() : change.after();
            var retired = w.undo() ? change.after() : change.before();
            var ids = new HashSet<UUID>();
            for (var road : expected) {
                var id = road.edge().id();
                ids.add(id);
                if (!road.equals(store.graph.segment(id)) || !road.equals(store.spatial.get(id).segment()))
                    throw new IllegalStateException("Graph or spatial index differs at " + id);
            }
            for (var road : retired) {
                var id = road.edge().id();
                if (!ids.contains(id) && (store.graph.segment(id) != null || store.spatial.get(id) != null))
                    throw new IllegalStateException("Obsolete segment still present " + id);
            }
            long complete = System.nanoTime();
            var details = "speed=" + job.speed + " firstJobTickMs=" + ms(accepted - w.start())
                + " doneMs=" + ms(done - w.start()) + " durableMs=" + ms(complete - w.start())
                + " checkpointPendingTicks=" + pendingTicks + " checkpointIntervalsMs=" + ms(checkpointWait)
                + " planWorkMs=" + ms(job.nanos[ConstructionJobs.Phase.PLAN.ordinal()])
                + " buildWorkMs=" + ms(job.nanos[ConstructionJobs.Phase.BUILD.ordinal()])
                + " rollbackWorkMs=" + ms(job.nanos[ConstructionJobs.Phase.ROLLBACK.ordinal()])
                + " sections=" + job.sections.size() + " steps=" + job.steps.size() + " replaced=" + change.before().size()
                + " output=" + change.after().size() + " chunks=" + job.visited.size() + " deltas=" + job.deltas().size()
                + " jobWrites=" + job.writes + " taskManagerMs=" + job.elapsedMillis;
            // Clients receive the presented road, including resolved sign legends and supported lights.
            var presented = expected.stream().map(s -> store.spatial.get(s.edge().id()).presented()).toList();
            w.finished().complete(new Result(complete - w.start(), presented, details));
        } catch (Throwable t) { w.finished().completeExceptionally(t); }
    }

    /** Detailed post-timing audit. No new chunks are requested until after the completion row. */
    public static String audit(ServerLevel level, UUID id, boolean undo) {
        try {
            var store = GraphStorage.in(level);
            var job = jobs(store).get(id);
            if (job == null || job.paused || job.steps.isEmpty() || job.applied != (undo ? 0 : job.steps.size())
                || job.phase != (undo ? ConstructionJobs.Phase.CANCELLED : ConstructionJobs.Phase.DONE)
                || !job.id.equals(store.history.pending(job.owner, !undo).id()))
                throw new IllegalStateException("Incomplete job or incorrect history cursor on audit");
            var transaction = job.previewChange();
            var installed = undo ? transaction.before() : transaction.after();
            for (var road : installed)
                if (!road.equals(store.graph.segment(road.edge().id())))
                    throw new IllegalStateException("Audit graph does not match confirmed work " + road.edge().id());
            var chunks = new TreeSet<>(job.visited);
            var lines = new ArrayList<String>();
            int template = 0, piers = 0;
            for (var edge : store.graph.edges()) {
                var road = store.graph.segment(edge.id());
                var g = store.spatial.get(edge.id());
                if (g == null || !road.equals(g.segment())) throw new IllegalStateException("Unindexed final road");
                chunks.addAll(g.chunks());
                var piece = edge.interchange();
                if (piece != null) template++;
                piers += edge.supports().piers().size();
                var line = new StringBuilder();
                line.append(piece == null ? "access" : piece.style() + "-" + piece.name()).append(edge.profile().bands())
                    .append(edge.structure()).append(edge.supports().piers().size());
                for (var row : road.ribbon().stations())
                    line.append(row.center()).append('/').append(row.rightX()).append('/').append(row.rightZ()).append('/').append(row.widthScale());
                for (var pier : edge.supports().piers()) line.append(pier.soffit()).append('/').append(pier.floor());
                lines.add(line.toString());
            }
            if (undo ? template != 0 || lines.size() != 8 : template == 0)
                throw new IllegalStateException("Unexpected road set, template=" + template);
            var geometry = MessageDigest.getInstance("SHA-256");
            lines.stream().sorted().forEach(line -> geometry.update((line + "\n").getBytes(StandardCharsets.UTF_8)));
            var terrain = MessageDigest.getInstance("SHA-256");
            for (var d : job.deltas()) {
                var expected = undo ? d.before() : d.after();
                var actual = TerrainEdits.State.at(level, d.pos());
                if (!expected.equals(actual))
                    throw new IllegalStateException("Terrain mismatch at " + d.pos() + " expected=" + expected + " actual=" + actual);
                terrain.update((d.pos().asLong() + " " + actual + "\n").getBytes(StandardCharsets.UTF_8));
            }
            int decks = 0, shaped = 0, lights = 0;
            var collision = MessageDigest.getInstance("SHA-256");
            var pos = new BlockPos.MutableBlockPos();
            for (long key : chunks) {
                var chunk = level.getChunk(ChunkPos.getX(key), ChunkPos.getZ(key));
                var sections = chunk.getSections();
                for (int i = 0; i < sections.length; i++) {
                    var section = sections[i];
                    if (section.hasOnlyAir()) continue;
                    for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) {
                        var state = section.getBlockState(x, y, z);
                        if (state.is(Blocks.LIGHT)) lights++;
                        else if (RoadCollisionBlocks.isDeck(state)) decks++;
                        else continue;
                        pos.set((ChunkPos.getX(key) << 4) + x, level.getMinBuildHeight() + i * 16 + y, (ChunkPos.getZ(key) << 4) + z);
                        collision.update((pos.asLong() + " " + state + "\n").getBytes(StandardCharsets.UTF_8));
                        if (state.is(RoadCollisionBlocks.SHAPED.get())) {
                            shaped++;
                            var boxes = chunk.getBlockEntity(pos).saveWithoutMetadata().getIntArray("Boxes");
                            if (boxes.length == 0 || boxes.length % 6 != 0) throw new IllegalStateException("Empty deck " + pos);
                            collision.update(Arrays.toString(boxes).getBytes(StandardCharsets.UTF_8));
                        }
                    }
                }
            }
            if (decks == 0 || Files.exists(TerrainJournal.file(level))) throw new IllegalStateException("Incomplete world writes");
            var pierMode = UltraFixture.pierMode();
            String foundations = pierMode.isEmpty() ? "" : auditPiers(level, store, job, undo, pierMode);
            return "graph=" + lines.size() + " template=" + template + " piers=" + piers + " terrainChecked=" + job.deltas().size()
                + " chunksScanned=" + chunks.size() + " deckBlocks=" + decks + " shaped=" + shaped + " lights=" + lights
                + " geometrySHA256=" + HexFormat.of().formatHex(geometry.digest()) + " terrainSHA256=" + HexFormat.of().formatHex(terrain.digest())
                + " deckLightSHA256=" + HexFormat.of().formatHex(collision.digest()) + foundations;
        } catch (Exception e) { throw new IllegalStateException("World audit failed", e); }
    }

    private static boolean collision(ServerLevel level, ServerPlayer player, AABB box) {
        return level.getBlockCollisions(player, box).iterator().hasNext();
    }

    /** Check the live server collision index and the vanilla player collision query separately.
     * All work runs after the timing and only on a marked copy of the thick-soil fixture. */
    private static String auditPiers(ServerLevel level, GraphStorage store, ConstructionJobs.Job job,
                                      boolean undo, String mode) throws Exception {
        var player = Objects.requireNonNull(level.getServer().getPlayerList().getPlayer(job.owner));
        String stage = MODE.equals("verify") ? "verify" : undo ? "undo" : auditedUndo ? "redo" : "build";
        if (undo) auditedUndo = true;
        var head = UltraFixture.pierHead(mode);
        boolean extended = !undo && mode.equals("extend");
        boolean rimVoid = mode.equals("rimVoid");
        UltraFixture.checkPierSoil(level, mode, mode.equals("void") || rimVoid, !undo);
        var targetCells = UltraFixture.bearing(mode);
        var cuts = new HashSet<BlockPos>();
        for (var delta : job.deltas()) {
            var pos = delta.pos();
            if (!targetCells.contains(new Footprint.Cell(pos.getX(), pos.getZ()))) continue;
            if ((rimVoid && pos.getX() != 18) || pos.getY() < -60 || pos.getY() >= UltraFixture.soilTop(mode) || !delta.before().block().is(Blocks.DIRT)
                || !delta.after().block().isAir()) throw new IllegalStateException("Unexpected shaft edit " + pos);
            cuts.add(pos);
        }
        if (cuts.size() != (UltraFixture.soilTop(mode) + 60) * (rimVoid ? 2 : targetCells.size()))
            throw new IllegalStateException("Missing cuts above the bearing " + cuts.size());

        int targets = 0, seats = 0, solidCells = 0, faces = 0;
        var otherPiers = new ArrayList<String>();
        var geometry = new ArrayList<SpatialRoads.Geometry>();
        for (var edge : store.graph.edges()) {
            var road = store.spatial.get(edge.id());
            geometry.add(road);
            var expected = new ArrayList<RoadEnvelope.Deck>();
            for (var pier : edge.supports().piers()) {
                boolean target = pier.soffit().distance(head) < 1e-6;
                if (target) {
                    targets++;
                    if (!extended || pier.single() || pier.rightFloor() != null || pier.shared() != null ||
                        edge.interchange() == null || !edge.interchange().name().equals("主路 1") ||
                        Math.abs(pier.station() - 2.5) > 1e-6 || pier.floor() != -60)
                        throw new IllegalStateException("Incorrect shaft or elevation " + pier);
                } else {
                    // Keep the other supports comparable across different UUID allocations.
                    var part = edge.interchange();
                    otherPiers.add((part == null ? "access" : part.name()) + "\t" + pier.station() + "\t" +
                        pier.soffit() + "\t" + pier.foundations() + "\t" + pier.rightX() + "\t" + pier.rightZ() +
                        "\t" + pier.reach() + "\t" + pier.capOffset() + "\t" + pier.single());
                }
                var parts = BridgePiers.parts(pier, edge, road.decks());
                if (!ContinuousCollision.fixtures(level, edge.id()).containsAll(parts))
                    throw new IllegalStateException("Pier missing from live geometry " + pier.soffit());
                for (var part : parts) for (var face : part.collision()) expected.add(face.asPier());
                // This flat fixture has soil foundations only. Read every block under the full footprint.
                double width = pier.shared() != null || pier.rightFloor() != null ? 2.15 : pier.single() ? 1.5 : 1.9;
                for (var base : pier.foundations()) {
                    if (base.y() != -55 && base.y() != -60) throw new IllegalStateException("Unexpected floor " + base);
                    for (var cell : BridgeFoundations.foundationCells(base, width, pier.rightX(), pier.rightZ())) {
                        var pos = new BlockPos(cell.x(), (int)base.y() - 1, cell.z());
                        if (!RoadCollisionBlocks.terrain(level, pos).isFaceSturdy(level, pos, Direction.UP))
                            throw new IllegalStateException("Missing ground at " + pos + " under " + base);
                        solidCells++;
                    }
                    var box = new AABB(base.x() - .10, base.y() + .12, base.z() - .10,
                        base.x() + .10, base.y() + .25, base.z() + .10);
                    if (store.spatial.collisionShapes(level, box).isEmpty() || !collision(level, player, box))
                        throw new IllegalStateException("No collision at bearing " + base);
                    seats++;
                }
            }
            var actual = road.fittings().stream().filter(RoadEnvelope.Deck::pier).toList();
            if (!expected.equals(actual))
                throw new IllegalStateException("Stale or missing post faces for " + edge.id());
            var byCell = new HashMap<Footprint.Cell,List<RoadEnvelope.Deck>>();
            for (var face : expected) {
                var projected = new Footprint.Triangle(face.a(), face.b(), face.c());
                Footprint.forEachCell(projected, 16384, cell ->
                    byCell.computeIfAbsent(cell, ignored -> new ArrayList<>()).add(face));
            }
            for (var entry : road.fixtureCells().entrySet()) {
                var indexed = entry.getValue().stream().filter(RoadEnvelope.Deck::pier).toList();
                if (indexed.isEmpty()) continue;
                if (!indexed.equals(byCell.remove(entry.getKey())))
                    throw new IllegalStateException("Stale post collision at " + entry.getKey());
            }
            if (!byCell.isEmpty()) throw new IllegalStateException("Unindexed post at " + byCell.keySet().iterator().next());
            faces += actual.size();
        }
        BridgeFoundations.verify(level, geometry, List.of());
        if (targets != (extended ? 1 : 0) || otherPiers.size() + targets != (undo ? 52 : rimVoid ? 147 : 148))
            throw new IllegalStateException("Wrong supports target=" + targets + " others=" + otherPiers.size());
        // Test the old shaft and the excavated extension, staying clear of both decks.
        for (double y : new double[]{-59.25, -57, -55.2, -54.65, -53, -51.5}) {
            var box = new AABB(head.x() - .25, y - .10, head.z() - .25, head.x() + .25, y + .10, head.z() + .25);
            boolean dynamic = !store.spatial.collisionShapes(level, box).isEmpty();
            boolean hit = collision(level, player, box);
            UltraClient.log("pierProbe=" + stage + " case=" + mode + " xyz=(" + head.x() + "," + y +
                "," + head.z() + ") spatial=" + dynamic + " player=" + hit);
            if (dynamic != extended || hit != (extended || ((undo || rimVoid) && y < UltraFixture.soilTop(mode))))
                throw new IllegalStateException("Unexpected live shaft collision " + box);
        }
        Collections.sort(otherPiers);
        var body = String.join("\n", otherPiers) + "\n";
        var digest = MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8));
        Files.writeString(Path.of("ultra-other-piers-" + stage + ".tsv"),
            "piece\tstation\tsoffit\tfoundations\trightX\trightZ\treach\tcapOffset\tsingle\n" + body);
        return " pierCase=" + mode + " checkedSeatCount=" + seats + " solidSeatCells=" + solidCells +
            " supportFaces=" + faces + " targetSoffit=" + head + " targetPosts=" + targets +
            " targetFloor=" + (extended ? "-60" : "none") + " cutsChecked=" + cuts.size() +
            " otherPiersSHA256=" + HexFormat.of().formatHex(digest);
    }
    private UltraObserver() {}
}
