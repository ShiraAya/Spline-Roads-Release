package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import com.sora.splineroads.editor.client.UltraClient;
import java.nio.file.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.GameRules;

/** Only the eight existing access sections are fixtures. Both interchanges are built by the editor. */
public final class UltraFixture {
    public static final Point3 CENTER = new Point3(0, -60, 0);
    public static final Point3 SMALL = new Point3(1024, -60, 0);
    static boolean mainBearing(String mode) {
        return mode.equals("extend") || mode.equals("rimVoid");
    }
    static Point3 pierHead(String mode) {
        return mainBearing(mode) ? new Point3(19.9, -50.350001, 0) : new Point3(-16.92, -50.350001, -17.076);
    }

    static int soilTop(String mode) {
        return mainBearing(mode) ? -56 : -55;
    }

    public static String pierMode() {
        var marker = Path.of("ultra-pier.txt");
        if (!Files.isRegularFile(marker)) return "";
        try {
            var mode = Files.readString(marker).trim();
            if (!Set.of("blocked", "void", "extend", "rimVoid").contains(mode))
                throw new IllegalArgumentException("Unknown ultra-pier.txt case " + mode);
            return mode;
        } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    static Set<Footprint.Cell> bearing(String mode) {
        // The 1.9 m footing extends past the narrower 1.5 m shaft.
        if (mainBearing(mode)) return Set.of(new Footprint.Cell(18,-1), new Footprint.Cell(18,0),
            new Footprint.Cell(19,-1), new Footprint.Cell(19,0), new Footprint.Cell(20,-1), new Footprint.Cell(20,0));
        return Set.of(new Footprint.Cell(-18,-18), new Footprint.Cell(-18,-17),
            new Footprint.Cell(-17,-18), new Footprint.Cell(-17,-17));
    }

    static void checkPierSoil(ServerLevel level, String mode, boolean voidBelow, boolean excavated) {
        for (var cell : bearing(mode)) for (int y = -64; y <= -56; y++) {
            var pos = new BlockPos(cell.x(), y, cell.z());
            boolean retained = mode.equals("rimVoid") && voidBelow && cell.x() != 18;
            var expected = y >= -60 ? ((excavated && !retained) || y >= soilTop(mode) ? Blocks.AIR : Blocks.DIRT)
                : voidBelow ? Blocks.AIR : y == -64 ? Blocks.BEDROCK : y == -61 ? Blocks.GRASS_BLOCK : Blocks.DIRT;
            var actual = com.sora.splineroads.RoadCollisionBlocks.terrain(level, pos);
            if (!actual.is(expected)) throw new IllegalStateException("Unexpected bearing material " +
                pos.toShortString() + " expected=" + expected + " actual=" + actual);
        }
    }

    /** Opt-in disposable test copy, before any editor clicks. */
    public static void preparePierCheck(ServerPlayer player) {
        var level = player.serverLevel();
        var mode = pierMode();
        var store = GraphStorage.in(level);
        if (mode.isEmpty() || level.getSeed() != 22 || level.getMinBuildHeight() != -64 ||
            store.graph.edges().size() != 8 || store.graph.edges().stream().anyMatch(e ->
                e.interchange() != null || !player.getUUID().equals(e.owner())))
            throw new IllegalStateException("Pier checks require a fresh copy of the Ultra seed");
        boolean extend = mainBearing(mode);
        boolean voidBelow = mode.equals("void") || mode.equals("rimVoid");
        var head = pierHead(mode);
        var cells = bearing(mode);
        for (var cell : cells) level.getChunk(cell.x() >> 4, cell.z() >> 4);
        if (!BridgeFoundations.foundationCells(head, extend ? 1.9 : 1.5, 0, -1).equals(cells))
            throw new IllegalStateException("Bearing footprint changed");
        checkPierSoil(level, mode, false, extend);
        int edits = 0;
        if (extend || voidBelow) {
            for (var cell : cells) for (int y = voidBelow ? -64 : -60; y < (extend ? soilTop(mode) : -60); y++) {
                var pos = new BlockPos(cell.x(), y, cell.z());
                var fill = y >= -60 ? Blocks.DIRT : Blocks.AIR;
                if (y >= -60 && !level.getBlockState(pos).isAir()) throw new IllegalStateException("Occupied cell " + pos);
                if (!level.setBlock(pos, fill.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE))
                    throw new IllegalStateException("Could not prepare fixture " + pos);
                edits++;
            }
            checkPierSoil(level, mode, voidBelow, false);
        }
        UltraClient.log("pierCase=" + mode + " soffit=" + head + " soilTop=" + soilTop(mode) + " " +
            (extend ? "x=[18,19,20] z=[-1,0]" : "x=[-18,-17] z=[-18,-17]") +
            " lowerY=[-64,-61] fixtureEdits=" + edits + " originalSoilBlocks=" + cells.size() * (soilTop(mode) + 60));
    }
    public static void seed(ServerPlayer player, String mode) {
        boolean large = !mode.equals("seed");
        DiamondFeedbackFixture.daylight(player);
        var level = player.serverLevel();
        level.getGameRules().getRule(GameRules.RULE_RANDOMTICKING).set(0, level.getServer());
        if (!GraphStorage.in(level).graph.edges().isEmpty())
            throw new IllegalStateException("Seed must use an empty test world");
        var sources = new ArrayList<RoadGraph.Segment>();
        var section = StandardSections.divided(6, CrossSection.RoadClass.ORDINARY, "green").withLighting(StreetLights.Config.DEFAULT);
        // At this width the fitted ports are at +/-560 m. Leave 40 m for the join and
        // 20 m for each continuation to require splitting all four outer sections.
        int arm = large ? 620 : 160;
        for (int axis = 0; axis < 2; axis++) {
            var a = new RoadGraph.Node(UUID.randomUUID(), CENTER.add(axis == 0 ? new Point3(-arm, 10, 0) : new Point3(0, 0, -arm)));
            var b = new RoadGraph.Node(UUID.randomUUID(), CENTER.add(axis == 0 ? new Point3(arm, 10, 0) : new Point3(0, 0, arm)));
            var curve = RoadCurve.line(a.position(), b.position());
            var edge = new RoadGraph.Edge(UUID.randomUUID(), player.getUUID(), a.id(), b.id(),
                curve.out(), curve.in(), section, 5, RoadGraph.Structure.AUTO);
            sources.addAll(RoadJunctions.workSections(new RoadGraph.Segment(a, b, edge), arm / 2));
        }
        if (sources.size() != 8) throw new IllegalStateException("Expected 8 access sections");
        player.teleportTo(level, -48, -60, 48, -135, 0);
        DiamondFeedbackFixture.build(player, new EditHistory.Change(UUID.randomUUID(), List.of(), sources));
        if (GraphStorage.in(level).graph.edges().size() != 8) throw new IllegalStateException("Source roads not committed");
        if (large) earthworks(player, sources, mode);
    }

    /** Model a cut through five-block-high soil banks. Only the seed is prepared here.
     * Production inspection, structure planning, excavation and saving run fresh on every copy. */
    private static void earthworks(ServerPlayer player, List<RoadGraph.Segment> sources, String mode) {
        var level = player.serverLevel();
        var store = GraphStorage.in(level);
        var request = new CompoundTag();
        request.putString("Op", "interchange");
        request.putString("Style", "CLOVERLEAF");
        request.putBoolean("AdjustEndpoints", true);
        var selected = new ListTag();
        for (int index : new int[]{2, 6}) {
            var id = sources.get(index).edge().id();
            var row = new CompoundTag();
            row.putUUID("Id", id);
            row.putLong("Version", store.graph.versionOf(id));
            selected.add(row);
        }
        request.put("Selected", selected);
        var plan = InterchangeEditor.plan(player, store, request);
        if (plan.before().size() != 8 || plan.after().size() != 94)
            throw new IllegalStateException("Unexpected cloverleaf extent " + plan.before().size() + "/" + plan.after().size());
        var banks = new TreeSet<Long>();
        for (var road : plan.after()) {
            if (!road.edge().profile().roadClass().connector()) continue;
            for (var cell : Footprint.cells(road.ribbon(), road.edge().profile().width() + 4, 16384))
                banks.add(net.minecraft.world.level.ChunkPos.asLong(cell.x() >> 4, cell.z() >> 4));
        }
        int count = 0;
        var pos = new BlockPos.MutableBlockPos();
        for (long key : banks) {
            var chunk = new net.minecraft.world.level.ChunkPos(key);
            if (Math.max(Math.abs(chunk.x + .5), Math.abs(chunk.z + .5)) > 19) continue;
            if (Math.min(Math.abs(chunk.x + .5), Math.abs(chunk.z + .5)) < 1) continue;
            level.getChunk(chunk.x, chunk.z);
            for (int x = chunk.getMinBlockX(); x <= chunk.getMaxBlockX(); x++)
                for (int z = chunk.getMinBlockZ(); z <= chunk.getMaxBlockZ(); z++) {
                    if (Math.max(Math.abs(x + .5), Math.abs(z + .5)) > 294) continue;
                    // Keep the central crossing at grade. In the separate seedLarge
                    // regression fixture a later cut undercuts a bearing at (-18,-56,-18).
                    if (mode.equals("seedValid") && Math.max(Math.abs(x + .5), Math.abs(z + .5)) < 24) continue;
                    for (int y = -60; y < -55; y++) {
                        pos.set(x, y, z);
                        if (!level.getBlockState(pos).isAir()) throw new IllegalStateException("Soil would overlap existing work " + pos);
                        if (!level.setBlock(pos, Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE))
                            throw new IllegalStateException("Missing soil " + pos);
                        count++;
                    }
                }
        }
        System.out.println("SR Ultra " + mode + " input=8 output=94 soil=" + count);
    }
    private UltraFixture() {}
}
