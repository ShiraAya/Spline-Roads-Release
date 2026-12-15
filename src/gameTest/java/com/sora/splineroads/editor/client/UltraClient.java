package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.UltraFixture;
import com.sora.splineroads.editor.CreateCurveFixture;
import com.sora.splineroads.editor.UltraObserver;
import com.sora.splineroads.graph.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Run -PultraClient=seedValid once, then copy that run's saves/SR-Ultra into each
 * fresh -PultraDir before running -PultraClient=clover or small. -PultraHistory
 * appends the two toolbar operations. verify, return, rejoin and resume reopen an
 * existing test copy. The small template occupies an empty site in the same world.
 * On a seedLarge copy, ultra-pier.txt selects the optional clover bearing fixture.
 * Touch ultra-pier-shots in the verify directory for matched post-audit photos.
 */
@Mod.EventBusSubscriber(modid="splineroads", value=Dist.CLIENT)
public final class UltraClient {
    private static final String MODE = System.getProperty("sr.ultraClient", "");
    private static final boolean SEED = Set.of("seed", "seedLarge", "seedValid").contains(MODE);
    private static final String WORLD = "SR-Ultra";
    private static int ticks;
    private static String phase = "title";
    private static long stageStart = System.nanoTime(), lastLog;
    private static CompletableFuture<?> task;
    private static EditorScreen editor;
    private static CreateCurveFixture rail;

    public static synchronized void log(String text) {
        System.out.println("[SR Ultra] " + MODE + " " + text);
        try {
            Files.writeString(Path.of("ultra-" + MODE + ".log"), text + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (java.io.IOException e) {throw new java.io.UncheckedIOException(e);}
    }
    private static void stage(String name) {
        ticks = 0;
        stageStart = System.nanoTime();
        lastLog = 0;
        phase = name;
    }
    private static void capture(Minecraft mc, String suffix) throws Exception {
        try (var frame = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            frame.writeToFile(Path.of("ultra-" + MODE + "-" + suffix + ".png"));
        }
    }
    /** Fixed camera poses even when the pier is absent. The lower carriageway
     * hides the void at the first crossing. Soil checks belong to the server audit. */
    private static final class PierPhotos {
        private record View(String name, double x, double eye, double z, double targetY, int fov) {}
        private static final boolean EXTEND = Set.of("extend", "rimVoid").contains(UltraFixture.pierMode());
        private static final double X = EXTEND ? 19.9 : -16.92, Z = EXTEND ? 0 : -17.076;
        private static final View OVERVIEW = new View("overview", 0, 96, 0, -50, 102);
        private static final List<View> views = EXTEND
            ? List.of(new View("pier", 13, -56, 6, -54.5, 76),
                     new View("foot", 23.8, -57.5, 4.2, -59.1, 43),
                     new View("lane", 16, -58, 12, -55.1, 57),
                     new View("deck", 6, -35, 26, -50, 58), OVERVIEW)
            : List.of(new View("pier", -8.5, -56.1, -9, -55.2, 57),
                     new View("lane", -16.25, -57.9, -31, -55.4, 50),
                     new View("deck", -3, -35, -40, -50, 58), OVERVIEW);
        private static int index, stable;
        private static long previousFrame;
        private static CompletableFuture<Void> travel;

        private static void pose(Minecraft mc) {
            var v = views.get(index);
            boolean top = v == OVERVIEW;
            double dx = X - v.x, dz = Z - v.z;
            float yaw = top ? 180 : (float)Math.toDegrees(Math.atan2(-dx, dz));
            float pitch = top ? 90 : (float)Math.toDegrees(Math.atan2(v.eye - v.targetY, Math.hypot(dx, dz)));
            mc.options.hideGui = true;
            mc.options.setCameraType(CameraType.FIRST_PERSON);
            mc.options.fovEffectScale().set(0.0);
            mc.options.fov().set(v.fov);
            var server = mc.getSingleplayerServer();
            var id = mc.player.getUUID();
            travel = server.submit(() -> {
                var p = server.getPlayerList().getPlayer(id);
                p.getAbilities().flying = true;
                p.onUpdateAbilities();
                p.teleportTo(p.serverLevel(), v.x, v.eye - p.getEyeHeight(), v.z, yaw, pitch);
            });
            stable = 0;
            previousFrame = 0;
            stage("pier-photos");
            log("camera=" + v + " yaw=" + yaw + " pitch=" + pitch);
        }
        private static boolean terrainReady(Minecraft mc, View v) {
            if (!mc.levelRenderer.isChunkCompiled(BlockPos.containing(X, -61, Z))) return false;
            if (v == OVERVIEW) {
                for (int x = -168; x <= 168; x += 16) for (int z = -168; z <= 168; z += 16)
                    if (x*x + z*z <= 170*170 && !mc.levelRenderer.isChunkCompiled(new BlockPos(x, -61, z)))
                        return false;
            }
            return true;
        }
        private static long frame() {
            if (CityEditor.streamPending != 0 || CityEditor.pendingRegionBuilds != 0) return 0;
            for (var surface : CityEditor.surfaces()) {
                var piece = surface.segment().edge().interchange();
                if (piece == null || !piece.name().equals(EXTEND ? "主路 1" : "连续集散道 0")
                    || !surface.bounds.intersects(X-.1, -50.5, Z-.1, X+.1, -49.9, Z+.1)) continue;
                var region = surface.region;
                if (region != null && region.mesh != null && region.work == null && !region.needsBuild())
                    return region.lastVisibleFrame;
            }
            return 0;
        }
        private static void tick(Minecraft mc) throws Exception {
            var v = views.get(index);
            if (ticks > 1800) throw new IllegalStateException("View did not settle " + v.name +
                " frame=" + frame() + " terrain=" + terrainReady(mc, v) + " pending=" + CityEditor.pendingRegionBuilds);
            if (!travel.isDone()) return;
            travel.join();
            long frame = frame();
            var eye = mc.gameRenderer.getMainCamera().getPosition();
            if (mc.screen != null || mc.getOverlay() != null || eye.distanceToSqr(v.x, v.eye, v.z) > .01
                || frame == 0 || !terrainReady(mc, v)) {
                stable = 0;
                return;
            }
            if (previousFrame == frame) return;
            previousFrame = frame;
            // The aerial jump also queues terrain uploads beyond the immediate pier.
            if (++stable < (v == OVERVIEW ? 120 : 12)) return;
            capture(mc, v.name);
            log("photo=" + v.name + " eye=" + eye + " frame=" + frame + " regions=" + CityEditor.visibleRegionCount);
            if (++index < views.size()) pose(mc);
            else finish(mc, "PASS reloaded " + task.join());
        }
    }
    private static void finish(Minecraft mc, String result) {
        log(result);
        stage("exit");
        if (editor != null && mc.screen == editor) editor.onClose();
        mc.stop();
    }
    private static void start(Minecraft mc) {
        mc.options.renderDistance().set(16);
        mc.options.simulationDistance().set(5);
        stage("loading");
        if (!SEED && !MODE.equals("captions") && !MODE.equals("railCurve")) {
            if (!Files.isRegularFile(Path.of("saves", WORLD, "level.dat")))
                throw new IllegalStateException("Copy the SR-Ultra test world into this run directory first");
            mc.createWorldOpenFlows().loadLevel(mc.screen, WORLD);
            return;
        }
        if (Files.exists(Path.of("saves", WORLD))) throw new IllegalStateException("Use an empty seed directory");
        var settings = new LevelSettings(WORLD, GameType.CREATIVE, false, Difficulty.PEACEFUL, true,
            new GameRules(), WorldDataConfiguration.DEFAULT);
        mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(22L, false, false),
            r -> r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
    }

    // slow_DIAMOND_both, slow_DIRECTIONAL_T_walk, slow_Y_cycle, slow_STACK_mixed, slow_TURBINE_both.
    private static final boolean SLOW = MODE.startsWith("slow_");
    private static final boolean SMALL = MODE.equals("small") || SLOW;
    private static final InterchangeLayout.Style TEMPLATE = SLOW ?
            InterchangeLayout.Style.valueOf(MODE.substring(5,MODE.lastIndexOf('_'))) :
            SMALL ? InterchangeLayout.Style.SPUI : InterchangeLayout.Style.CLOVERLEAF;
    private static final boolean HISTORY = Boolean.getBoolean("sr.ultraHistory");
    private static final Point3 CENTER = MODE.equals("railCurve") ? new Point3(5.5,-60,1.5) : MODE.equals("captions") ? new Point3(359,-60,-87) : SLOW ? new Point3(1024,-60,960) : SMALL ? UltraFixture.SMALL : UltraFixture.CENTER;
    private static UUID inspection;
    private static String operation, original;
    private static long requested, clicked, rendered;
    private static boolean acknowledged;
    private static CompletableFuture<UltraObserver.Result> finished;
    private static CompletableFuture<String> audit;
    private static long elapsed, observed;
    private static int previewPieces;

    private static Object field(String name) throws Exception {
        var f = EditorScreen.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(editor);
    }
    private static void camera() throws Exception {
        for (var name : List.of("yaw", "pitch", "zoom", "pivot")) {
            var f = EditorScreen.class.getDeclaredField(name);
            f.setAccessible(true);
            switch (name) {
                case "yaw" -> f.setFloat(editor, 0);
                case "pitch" -> f.setFloat(editor, 75);
                case "zoom" -> f.setDouble(editor, MODE.equals("railCurve") ? 24 : 190);
                case "pivot" -> f.set(editor, new net.minecraft.world.phys.Vec3(CENTER.x(), CENTER.y(), CENTER.z()));
            }
        }
        var method = EditorScreen.class.getDeclaredMethod("updateCamera");
        method.setAccessible(true);
        method.invoke(editor);
    }
    private static long click(double x, double y) {
        long start = System.nanoTime();
        editor.mouseClicked(x, y, 0);
        editor.mouseReleased(x, y, 0);
        return start;
    }
    private static long press(String name) {
        var b = editor.children().stream().filter(c -> c instanceof Button button && button.active &&
            button.getMessage().getString().equals(name)).map(Button.class::cast).findFirst()
            .orElseThrow(() -> new IllegalStateException("Missing " + name + " / " + editor.message()));
        double scale = editor.height / 506d;
        return click((b.getX() + b.getWidth() * .5) * scale, (b.getY() + b.getHeight() * .5) * scale);
    }
    private static long choose(Point3 at, int count) throws Exception {
        var xy = editor.project(at);
        if (xy == null) throw new IllegalStateException("Offscreen pick " + at);
        long start = click(xy[0], xy[1]);
        if (((Map<?, ?>)field("selection")).size() != count)
            throw new IllegalStateException("Main road pick failed " + at + " " + editor.message());
        return start;
    }
    private static void activate(Minecraft mc) throws Exception {
        editor = new EditorScreen(mc);
        mc.setScreen(editor);
        camera();
        press("自动立交");
        if (SMALL) press("A · 既有主路");
        if (TEMPLATE.arms == 3) {
            press("4 向立交");
            press("5 向立交");
            press("6 向立交");
        }
        press("样式列表");
        press(TEMPLATE.label);
        if (SLOW) {
            var roads = InterchangeLayout.mainRoads(TEMPLATE);
            press("主路参数 · " + roads.size() + " 条独立设置");
            for (var road : roads) {
                if (!MODE.endsWith("_cycle")) press("人行道");
                if (!MODE.endsWith("_walk")) press("非机动车道");
                if (MODE.endsWith("_mixed")) break;
                press(road.label());
            }
            press("‹ 返回立交");
        }
        if (!SMALL && !Boolean.TRUE.equals(field("adjustEndpoints"))) press("自动调整端点 · 关");
        rendered = editor.renderedScreenFrames();
        stage("picks");
    }
    private static void submit(String verb, String button) {
        operation = verb;
        acknowledged = false;
        log("click=" + button + " inspection=" + inspection);
        clicked = press(button);
        finished = UltraObserver.watch(inspection, verb.equals("undo"), clicked);
        stage(verb);
    }
    private static String millis(long nanos) {
        return String.format(Locale.ROOT, "%.3f", nanos / 1e6);
    }
    private static void building(Minecraft mc) throws Exception {
        if (mc.screen != editor) throw new IllegalStateException("Editor closed during " + phase);
        switch (phase) {
            case "recover" -> {
                var state = editor.jobStatus();
                if (!state.hasUUID("JobId")) return;
                inspection = state.getUUID("JobId");
                log("loaded=" + inspection + " phase=" + state.getString("Phase") + " applied=" + state.getInt("Built")
                    + "/" + state.getInt("Total") + " paused=" + state.getBoolean("Paused") + " " + state.getString("ErrorText"));
                if (!state.getString("Phase").equals("BUILD"))
                    throw new IllegalStateException("Expected interrupted construction");
                clicked = state.getBoolean("Paused") ? press("继续") : System.nanoTime();
                stage("continuing");
            }
            case "continuing" -> {
                var state = editor.jobStatus();
                if (state.getBoolean("Paused")) {
                    if (ticks > 200) throw new IllegalStateException("Cannot resume " + state.getString("ErrorText"));
                    return;
                }
                operation = "resume";
                press("×");
                finished = UltraObserver.watch(inspection, false, clicked);
                stage(operation);
            }
            case "picks" -> {
                if (ticks < 25 || editor.renderedScreenFrames() - rendered < 4) return;
                if (SMALL) {
                    if (mc.level.getChunkSource().getChunkNow(64, SLOW ? 60 : 0) == null) return;
                    requested = click(editor.width / 2d, editor.height / 2d);
                    if (field("templateCenter") == null) throw new IllegalStateException("Template pick failed " + editor.message());
                } else {
                    if (CityEditor.surfaces().size() < 4) return;
                    choose(CENTER.add(new Point3(40, 10, 3)), 1);
                    requested = choose(CENTER.add(new Point3(3, 0, 42)), 2);
                }
                stage("preflight");
            }
            case "preflight" -> {
                if (editor.busy() || Boolean.TRUE.equals(field("inspectionRequested"))) return;
                if (!((List<?>)field("issues")).isEmpty()) throw new IllegalStateException("Inspection conflict " + field("reasons"));
                if (editor.interchangePreview.isEmpty() || !Boolean.TRUE.equals(field("inspectionClear"))) {
                    if (ticks > 200 && field("inspection") == null) throw new IllegalStateException("Missing inspection " + editor.message());
                    return;
                }
                inspection = (UUID)field("inspection");
                if (inspection == null) throw new IllegalStateException("No server inspection");
                var style = TEMPLATE;
                previewPieces = (int)editor.interchangePreview.stream().filter(s -> s.segment().edge().interchange() != null &&
                    s.segment().edge().interchange().style() == style).count();
                if (previewPieces < 1) throw new IllegalStateException("Wrong template");
                log("preflightMs=" + millis(System.nanoTime() - requested) + " template=" + style + " pieces=" + previewPieces +
                    " preview=" + editor.interchangePreview.size() + " message=" + editor.message());
                rendered = editor.renderedScreenFrames();
                stage("ready");
            }
            case "ready" -> {
                if (editor.renderedScreenFrames() <= rendered) return;
                capture(mc, "ready");
                submit("build", "确认建造");
            }
            case "build", "undo", "redo", "resume" -> {
                if (!editor.busy() && !acknowledged) {
                    acknowledged = true;
                    log("uiReplyMs=" + millis(System.nanoTime() - clicked) + " message=" + editor.message());
                }
                if (!finished.isDone()) return;
                var result = finished.join();
                if (phase.equals("build")) {
                    elapsed = result.nanos();
                    if (SLOW) {
                        double gap = com.sora.splineroads.graph.InterchangeLandings.verify(result.roads());
                        if (!Double.isFinite(gap)) throw new AssertionError("Missing slow components");
                        log("asBuiltClearance=" + gap);
                    }
                    if (result.roads().stream().filter(s -> s.edge().interchange() != null).count() != previewPieces)
                        throw new IllegalStateException("Confirmed geometry count differs from displayed template");
                }
                log("completed=" + phase + " clientObservedMs=" + millis(System.nanoTime() - clicked) + " " + result.details());
                stage("client-data");
            }
            case "client-data" -> {
                var result = finished.join();
                int local = 0, present = 0;
                for (var road : result.roads()) {
                    if (road.ribbon().stations().stream().noneMatch(p -> p.center().distance(CENTER) <= 112)) continue;
                    local++;
                    var surface = CityEditor.surface(road.edge().id());
                    if (surface != null && surface.segment().equals(road)) present++;
                }
                if (present < local || editor.busy()) {
                    if (ticks % 100 == 0) log("waitingForData=" + present + "/" + local + " message=" + editor.message());
                    if (ticks > 1600) throw new IllegalStateException("Missing client data " + present + "/" + local);
                    return;
                }
                if (local == 0 && !SMALL) throw new IllegalStateException("No local roads");
                long localElapsed = System.nanoTime() - clicked;
                if (operation.equals("build")) observed = localElapsed;
                log("clientDataMs=" + millis(localElapsed) + " local=" + present + "/" + local +
                    " message=" + editor.message());
                var server = mc.getSingleplayerServer();
                boolean undo = operation.equals("undo");
                audit = server.submit(() -> UltraObserver.audit(server.overworld(), inspection, undo));
                stage("audit");
            }
            case "audit" -> {
                if (!audit.isDone()) return;
                var receipt = audit.join();
                log("audit=" + operation + " " + receipt);
                if (operation.equals("build")) original = receipt;
                if (operation.equals("redo") && !receipt.equals(original))
                    throw new IllegalStateException("Redo did not restore the original output");
                capture(mc, operation);
                if (operation.equals("resume")) {
                    finish(mc, "PASS interrupted construction restored. Excluded from build timings.");
                } else if (HISTORY && operation.equals("build")) {
                    if (!Boolean.TRUE.equals(field("secondPage"))) press("›");
                    submit("undo", "撤销");
                } else if (operation.equals("undo")) {
                    if (!Boolean.TRUE.equals(field("secondPage"))) press("›");
                    submit("redo", "重做");
                } else finish(mc, (Math.max(elapsed, observed) > 30_000_000_000L ? "OVER_LIMIT" : "PASS")
                    + " clickToDurableMs=" + millis(elapsed) + " clickToLocalDataMs=" + millis(observed) + " history=" + HISTORY);
            }
        }
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (MODE.isEmpty() || phase.equals("exit") || event.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getInstance();
        mc.options.pauseOnLostFocus = false;
        ticks++;
        try {
            long now = System.nanoTime();
            if (now - lastLog >= 10_000_000_000L) {
                lastLog = now;
                log("phase=" + phase + " ms=" + (now - stageStart)/1_000_000 + " ticks=" + ticks +
                    " screen=" + (mc.screen == null ? "none" : mc.screen.getClass().getSimpleName()) +
                    (editor == null ? "" : " message=" + editor.message()));
            }
            if (now - stageStart > 900_000_000_000L) throw new IllegalStateException("Timeout in " + phase);
            switch (phase) {
                case "title" -> {
                    if (mc.screen != null && mc.getOverlay() == null && ticks > 30) start(mc);
                }
                case "loading" -> {
                    if (mc.screen instanceof ConfirmScreen screen) {
                        for (var child : screen.children()) if (child instanceof Button b &&
                            b.getMessage().getContents() instanceof TranslatableContents t && t.getKey().equals("gui.proceed")) {
                            b.onPress();
                            return;
                        }
                    }
                    if (mc.player == null || mc.level == null || mc.screen != null) return;
                    if (MODE.equals("return") || MODE.equals("rejoin")) {
                        if (UltraObserver.reloaded == null) return;
                        UltraReturnProbe.begin(UltraObserver.reloaded);
                        stage("render");
                        return;
                    }
                    if (ticks < 40) return;
                    var server = mc.getSingleplayerServer();
                    var owner = mc.player.getUUID();
                    if (SEED) {
                        task = server.submit(() -> UltraFixture.seed(server.getPlayerList().getPlayer(owner), MODE));
                        stage("seed");
                    } else if (MODE.equals("clover") && Files.isRegularFile(Path.of("ultra-pier.txt"))) {
                        task = server.submit(() -> UltraFixture.preparePierCheck(server.getPlayerList().getPlayer(owner)));
                        stage("pier-setup");
                    } else if (MODE.equals("resume")) {
                        editor = new EditorScreen(mc);
                        mc.setScreen(editor);
                        camera();
                        press("›");
                        press("施工任务");
                        stage("recover");
                    } else if (MODE.equals("verify")) {
                        task = server.submit(() -> {
                            var level = server.overworld();
                            return UltraObserver.audit(level, UltraObserver.onlyJob(level), false);
                        });
                        stage("verify");
                    } else if (MODE.equals("railCurve")) {
                        task=server.submit(()->CreateCurveFixture.install(server.overworld(),new BlockPos(0,-60,0)));
                        stage("rail-fixture");
                    } else if (MODE.equals("captions")) {
                        task = server.submit(() -> com.sora.splineroads.editor.WideSignalFixture.install(
                            server.getPlayerList().getPlayer(owner),true));
                        stage("signal-fixture");
                    } else if (MODE.equals("policy")) stage("policy");
                    else if (MODE.equals("clover") || SMALL) activate(mc);
                    else throw new IllegalStateException("Unknown mode " + MODE);
                }
                case "rail-fixture" -> {
                    if(!task.isDone())return;
                    rail=(CreateCurveFixture)task.join();
                    editor=new EditorScreen(mc);mc.setScreen(editor);camera();press("铁路");stage("straight");
                }
                case "straight","s-bend" -> {
                    boolean curve=phase.equals("s-bend");
                    if(ticks<(curve?20:100))return;
                    if(curve&&!editor.prepared()){
                        if(ticks>140)throw new AssertionError("Straight preview "+editor.message());
                        return;
                    }
                    capture(mc,curve?"straight":"tracks");
                    var at=curve?rail.truth().get(18):new Point3(5.5,-59.95,-5.5);
                    var xy=editor.project(at);
                    if(xy==null)throw new AssertionError("Offscreen "+at);
                    if(curve){
                        var eye=new net.minecraft.world.phys.Vec3(at.x(),at.y()+10,at.z());
                        var down=new net.minecraft.world.phys.Vec3(0,-1,0);
                        var fallback=com.sora.splineroads.rail.RailSelection.createHit(mc.level,eye,down,20,List.of());
                        log("emptyOutlineIndex="+fallback);
                    }
                    click(xy[0],xy[1]);
                    var pairs=(List<?>)field("railPairs");
                    log("pick="+at+" pairs="+pairs+" message="+editor.message());
                    if(pairs.size()!=1)throw new AssertionError("One click should locate both ends");
                    rail.check((com.sora.splineroads.rail.RailSelection.Pair)pairs.get(0),curve);
                    stage(curve?"rail-preview":"s-bend");
                }
                case "rail-preview" -> {
                    if(ticks<30)return;
                    if(!editor.prepared()){
                        if(ticks>160)throw new AssertionError("Curved preview "+editor.message());
                        return;
                    }
                    capture(mc,"selected");
                    editor.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER,0,0);
                    stage("rail-commit");
                }
                case "rail-commit" -> {
                    if(ticks<30||editor.busy())return;
                    if(Boolean.TRUE.equals(field("terrainDialog"))){
                        editor.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER,0,0);return;
                    }
                    var server=mc.getSingleplayerServer();
                    task=server.submit(()->rail.built(server.overworld()));
                    stage("rail-built");
                }
                case "rail-built" -> {
                    if(ticks<20||!task.isDone())return;
                    var result=task.join();
                    if(result==null)throw new AssertionError("No bed "+editor.message());
                    capture(mc,"built");finish(mc,"PASS straight and S-curve "+result);
                }
                case "signal-fixture" -> {
                    if (!task.isDone()) return;
                    task.join();
                    editor = new EditorScreen(mc);
                    mc.setScreen(editor);
                    camera();
                    stage("signal-hub");
                }
                case "signal-hub" -> {
                    var hubs = com.sora.splineroads.editor.ContinuousCollision.hubs(mc.level).stream()
                        .filter(h -> h.node().position().distance(CENTER)<.01).toList();
                    if (ticks<140 || hubs.isEmpty() || hubs.get(0).cuts().keySet().stream().anyMatch(id -> CityEditor.surface(id)==null)){
                        if(ticks>400) throw new AssertionError("Junction did not stream to editor");
                        return;
                    }
                    var panel=(SignalPanel)field("signalPanel");
                    var selected=SignalPanel.class.getDeclaredField("hubs");
                    selected.setAccessible(true);
                    selected.set(panel,hubs);
                    var choose=SignalPanel.class.getDeclaredMethod("select",int.class);
                    choose.setAccessible(true);
                    choose.invoke(panel,0);
                    stage("captions");
                }
                case "signal-preview" -> {
                    if(editor.busy())return;
                    if(field("batchToken")==null && !Boolean.TRUE.equals(field("terrainDialog"))){
                        if(ticks>300)throw new AssertionError("No signal preview " + editor.message());
                        return;
                    }
                    capture(mc,"preview");
                    editor.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER,0,0);
                    if(Boolean.TRUE.equals(field("terrainDialog")))editor.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER,0,0);
                    stage("signal-applied");
                }
                case "signal-applied" -> {
                    if(editor.busy()||ticks<40)return;
                    var hubs = com.sora.splineroads.editor.ContinuousCollision.hubs(mc.level);
                    if(hubs.stream().noneMatch(h -> h.node().position().distance(CENTER)<.01 && h.node().signals().enabled())){
                        if(ticks>200)throw new AssertionError("Missing installed signals " + editor.message());
                        return;
                    }
                    capture(mc,"applied");
                    finish(mc,"PASS selected junction, six caption frames, preview and apply");
                }
                case "captions" -> {
                    int step = (ticks-1)/18;
                    if (step == 6) { press("预览信号设置"); stage("signal-preview"); return; }
                    if (ticks%18 == 1) {
                        mc.options.guiScale().set(step/2 + 1);
                        mc.resizeDisplay();
                        var mode = EditorScreen.class.getDeclaredField("mode");
                        mode.setAccessible(true);
                        mode.set(editor,step%2 == 0 ? "环岛" : "路口信号");
                        editor.redraw();
                        if (step == 1) press("控制方式 · 无信号灯");
                        rendered = editor.renderedScreenFrames();
                    } else if (ticks%18 == 0) {
                        if (editor.renderedScreenFrames()<=rendered) throw new IllegalStateException("Panel not rendered");
                        capture(mc, (step%2==0?"ring":"signals") + "-" + (step/2+1));
                    }
                }
                case "render" -> {
                    if (UltraReturnProbe.tick()) finish(mc, "PASS " + MODE);
                }
                case "policy" -> {
                    // Test 3 shares this driver but has no new-creation policy.
                    if ((boolean)Class.forName(UltraClient.class.getPackageName()+".UltraPolicyClient")
                            .getMethod("tick").invoke(null)) finish(mc, "PASS policy");
                }
                case "verify" -> {
                    if (!task.isDone()) return;
                    var receipt = task.join();
                    if (Files.isRegularFile(Path.of("ultra-pier-shots"))) PierPhotos.pose(mc);
                    else finish(mc, "PASS reloaded " + receipt);
                }
                case "pier-setup" -> {
                    if (!task.isDone()) return;
                    task.join();
                    activate(mc);
                }
                case "pier-photos" -> PierPhotos.tick(mc);
                default -> building(mc);
                case "seed" -> {
                    if (!task.isDone()) return;
                    task.join();
                    finish(mc, "PASS seed sites=1 existing=8 world=" + WORLD);
                }
            }
        } catch (Throwable t) {
            t.printStackTrace();
            try { capture(mc, "failure"); } catch (Exception ignored) {}
            finish(mc, "FAIL " + phase + " " + t);
        }
    }
    private UltraClient() {}
}
