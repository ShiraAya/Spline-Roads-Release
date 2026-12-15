package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;

/** Fixed ordinary-road scene for actual client streaming, independent of ramp routing. */
public final class PerformanceWorldFixture {
    public static final int PIECES=Math.max(40,Math.min(160,Integer.getInteger("sr.performancePieces",40)));
    public static final double LENGTH=1280,SECTION_LENGTH=LENGTH/PIECES;
    public static final double ROAD_Y=-59.75,START_X=-200,END_X=1056;
    public static volatile boolean ready;
    public static volatile int loadingRoads,loadingRampAlignments;
    public static volatile String loadingGraphHash="";
    public static volatile Map<UUID,String> loadingDescriptions=Map.of();
    public static void install(ServerPlayer player){
        var level=player.serverLevel();var store=GraphStorage.in(level);
        level.setDayTime(6000);level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,level.getServer());
        player.setGameMode(GameType.CREATIVE);
        var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("o6_green")).findFirst().orElseThrow();
        int total=0;
        for(int row=-1;row<=1;row++){
            var alignment=new UUID(1700,row+2);RoadGraph.Node previous=null;
            for(int piece=0;piece<PIECES;piece++){
                var a=previous==null?new RoadGraph.Node(new UUID(1710+row,piece*2L),new Point3(piece*SECTION_LENGTH,ROAD_Y,row*36)):previous;
                var b=new RoadGraph.Node(new UUID(1710+row,piece*2L+1),new Point3((piece+1)*SECTION_LENGTH,ROAD_Y,row*36));previous=b;
                var line=RoadCurve.line(a.position(),b.position());
                var edge=new RoadGraph.Edge(new UUID(1720+row,piece),player.getUUID(),a.id(),b.id(),line.out(),line.in(),profile,5,RoadGraph.Structure.GROUND).withAlignment(alignment).withPaintPhase(piece*SECTION_LENGTH);
                var road=new RoadGraph.Segment(a,b,edge);
                road=new RoadGraph.Segment(a,b,edge.withStreetLights(StreetLights.candidates(road,1,1)));
                store.graph.insert(store.graph.revision(),road);store.spatial.install(road);total++;
            }
        }
        if(System.getProperty("sr.performanceScenario","").equals("freeform5-load"))installLoadingRamps(player,store);
        store.setDirty();move(player,START_X,ROAD_Y+25,-22,true);
        ready=true;System.out.println("PERFORMANCE_FIXTURE_READY roads="+total+" worldReuse=false");
    }
    private static void installLoadingRamps(ServerPlayer player,GraphStorage store){
        var bands=List.of(new CrossSection.Band("f0",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt"),
                new CrossSection.Band("f1",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt"));
        var section=new CrossSection("loading-ramp-two",1,bands,false,Map.of(),CrossSection.RoadClass.RAMP);
        // Six authored curved flyovers share the same first 64 m render region.
        // Ordinary rows retain plants and street lights from the movement fixture.
        for(int i=0;i<6;i++){
            double y=ROAD_Y+12+i*8;
            var a=new Point3(256,y,72);var b=new Point3(560,y,144);
            var draft=new FreeRampDraft(new UUID(1800,i),TerminalSpec.free(a),TerminalSpec.free(b),
                    List.of(new RampWaypoint(new Point3(368,y,12),ElevationMode.LOCKED_Y,1),
                            new RampWaypoint(new Point3(448,y,144),ElevationMode.LOCKED_Y,1)),
                    section,RoadGraph.Structure.ELEVATED,5,false,false);
            var plan=FreeRampPlanner.plan(store.graph,player.getUUID(),draft);
            if(!plan.before().isEmpty())throw new IllegalStateException("Loading fixture unexpectedly replaced a road");
            for(var road:plan.after())store.graph.insert(store.graph.revision(),road);
            store.spatial.installAll(plan.after());
        }
        loadingRoads=store.graph.edges().size();loadingRampAlignments=6;
        var descriptions=new TreeMap<UUID,String>();
        for(var edge:store.graph.edges()){
            var geometry=store.spatial.get(edge.id());var road=geometry.segment();var chunks=store.spatial.trackingChunks(geometry);
            int minX=Integer.MAX_VALUE,minZ=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,maxZ=Integer.MIN_VALUE;
            for(long key:chunks){var chunk=new net.minecraft.world.level.ChunkPos(key);minX=Math.min(minX,chunk.x);maxX=Math.max(maxX,chunk.x);minZ=Math.min(minZ,chunk.z);maxZ=Math.max(maxZ,chunk.z);}
            String description="start="+road.start().position()+" end="+road.end().position()+" station="+edge.paintPhase()+".."+(edge.paintPhase()+geometry.ribbon().length())+" trackingChunks=x["+minX+","+maxX+"]z["+minZ+","+maxZ+"]";
            descriptions.put(edge.id(),description);
            if(edge.freeRamp()!=null&&road.start().position().z()>=140)System.out.println("LOADING_FIXTURE_TAIL id="+edge.id()+" "+description);
        }
        loadingDescriptions=Map.copyOf(descriptions);
        try{
            var digest=java.security.MessageDigest.getInstance("SHA-256");
            for(var edge:store.graph.edges().stream().sorted(Comparator.comparing(RoadGraph.Edge::id)).toList()){
                var value=GraphStorage.writeSegment(store.graph.segment(edge.id()));value.remove("Owner");
                digest.update(value.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            loadingGraphHash=java.util.HexFormat.of().formatHex(digest.digest());
        }catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
        System.out.println("LOADING_FIXTURE roads="+loadingRoads+" freeRampAlignments="+loadingRampAlignments+" graphSha256="+loadingGraphHash);
        measureSavedRestore(store);
    }
    /** Exercise the actual saved-graph entry point. This isolates graph decoding
     * and topology restoration from terrain generation and the native renderer.
     * Both compared builds execute this identical harness and authored fixture. */
    private static void measureSavedRestore(GraphStorage source){
        var data=source.save(new net.minecraft.nbt.CompoundTag());var times=new ArrayList<Double>();
        for(int pass=0;pass<3;pass++){
            var input=data.copy();long start=System.nanoTime();var restored=GraphStorage.read(input);
            times.add((System.nanoTime()-start)/1e6);
            try{
                if(restored.graph.edges().size()!=source.graph.edges().size()||restored.graph.revision()!=source.graph.revision())
                    throw new IllegalStateException("Saved graph restore lost roads or revision");
                for(var edge:source.graph.edges()){
                    if(!source.graph.segment(edge.id()).equals(restored.graph.segment(edge.id()))
                            ||source.graph.versionOf(edge.id())!=restored.graph.versionOf(edge.id()))
                        throw new IllegalStateException("Saved graph restore changed authored road "+edge.id());
                    if(!source.spatial.solid(edge.id()).equals(restored.spatial.solid(edge.id()))
                            ||!source.spatial.ribbon(edge.id()).equals(restored.spatial.ribbon(edge.id())))
                        throw new IllegalStateException("Saved graph restore changed connected road geometry "+edge.id());
                }
            }finally{restored.spatial.close();}
        }
        var report=new com.google.gson.JsonObject();report.addProperty("roads",loadingRoads);
        report.addProperty("graph_sha256",loadingGraphHash);report.addProperty("geometry_and_versions_verified",true);
        var samples=new com.google.gson.JsonArray();times.forEach(samples::add);report.add("restore_ms",samples);
        report.addProperty("scope","GraphStorage.read from in-memory saved NBT; terrain generation, disk I/O and world opening excluded");
        try{
            var output=java.nio.file.Path.of(System.getProperty("sr.performanceOutput","performance-client"));java.nio.file.Files.createDirectories(output);
            java.nio.file.Files.writeString(output.resolve("saved-graph-restore.json"),new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(report));
        }catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
        System.out.println("SAVED_GRAPH_RESTORE_PASS roads="+loadingRoads+" samples_ms="+times);
    }
    /** Snapshot the exact server subscriptions, not a guessed camera radius. */
    @SuppressWarnings("unchecked") public static Map<UUID,RoadGraph.Segment> subscribed(ServerPlayer player){
        try{
            var field=EditorServer.class.getDeclaredField("watches");field.setAccessible(true);
            var watches=(Map<UUID,Set<Long>>)field.get(null);var normal=watches.getOrDefault(player.getUUID(),Set.of());
            var store=GraphStorage.in(player.serverLevel());var result=new HashMap<UUID,RoadGraph.Segment>();
            for(var edge:store.graph.edges()){
                var geometry=store.spatial.get(edge.id());var chunks=store.spatial.trackingChunks(geometry);
                if(!Collections.disjoint(normal,chunks)||EditorChunkView.watches(player.getUUID(),chunks))result.put(edge.id(),geometry.presented());
            }
            return Map.copyOf(result);
        }catch(ReflectiveOperationException failure){throw new IllegalStateException(failure);}
    }
    /** Real network churn for the currently subscribed roads. The final packet
     * for every ID is its exact authoritative segment/version. */
    public static void replaySubscriptions(ServerPlayer player){
        var store=GraphStorage.in(player.serverLevel());
        for(var road:subscribed(player).values()){
            var remove=EditorNetwork.message("remove");remove.putUUID("Id",road.edge().id());EditorNetwork.tell(player,remove);
            var add=EditorNetwork.message("surface");add.put("Segment",GraphStorage.writeSegment(road));
            add.putLong("Version",store.graph.versionOf(road.edge().id()));EditorNetwork.tell(player,add);
        }
    }
    /** Load the identical saved graph without reinstalling roads or touching terrain. */
    public static void reuse(ServerPlayer player){
        var level=player.serverLevel();var graph=GraphStorage.in(level).graph;
        int expected=PIECES*3,total=graph.edges().size();
        if(total!=expected)throw new IllegalStateException("Controlled performance world requires "+expected+" saved roads, found "+total);
        for(int row=-1;row<=1;row++)for(int piece=0;piece<PIECES;piece++){
            var road=graph.segment(new UUID(1720+row,piece));
            if(road==null||!road.edge().profile().id().equals("o6_green")
                    ||!road.start().position().equals(new Point3(piece*SECTION_LENGTH,ROAD_Y,row*36))
                    ||!road.end().position().equals(new Point3((piece+1)*SECTION_LENGTH,ROAD_Y,row*36)))
                throw new IllegalStateException("Controlled performance world has an unexpected road at row="+row+", piece="+piece);
        }
        level.setDayTime(6000);level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,level.getServer());
        player.setGameMode(GameType.CREATIVE);move(player,START_X,ROAD_Y+25,-22,true);
        ready=true;System.out.println("PERFORMANCE_FIXTURE_READY roads="+total+" worldReuse=true revision="+graph.revision());
    }
    public static void move(ServerPlayer player,double x,double y,double z,boolean fly){
        player.teleportTo(player.serverLevel(),x,y,z,-90,fly?24:12);
        player.getAbilities().mayfly=true;player.getAbilities().flying=fly;
        player.getAbilities().setFlyingSpeed(fly?.20f:.05f);player.onUpdateAbilities();
    }
    private PerformanceWorldFixture(){}
}
