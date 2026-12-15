package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.PerformanceWorldFixture;
import com.sora.splineroads.editor.Fix17InvalidationWorldTests;
import com.sora.splineroads.graph.Point3;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.*;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.system.MemoryUtil;

/** Real key-driven player motion, server chunk tracking, client light events, vertex emission and GL uploads. */
@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class PerformanceClientSmoke {
    private static int phase,ticks,frame;
    private static long previousFrame,eventStart,eventNanos,started;
    private static final List<String> rows=new ArrayList<>();
    private static final List<String> phaseRows=new ArrayList<>();
    private static final String EXISTING_WORLD=System.getProperty("sr.performanceExistingWorld","").strip();
    private static final IdentityHashMap<CityEditor.Region,RoadMesh> meshes=new IdentityHashMap<>();
    private static Field regionField;
    private static double startPosition;
    private static java.util.concurrent.CompletableFuture<Integer> worldChecks;
    private static String phaseName="startup";
    private static final List<String> diagnosticRows=new ArrayList<>();
    private static final List<String> diagnosticFrames=new ArrayList<>();
    private static Map<Long,RegionSnapshot> diagnosticPrevious=Map.of(),diagnosticBefore=Map.of();
    private static Map<Long,String> diagnosticExposure=Map.of();
    private static long diagnosticGeometry,diagnosticLight;
    private static int diagnosticFrame;
    private static long diagnosticEpoch,diagnosticWorldLight;
    private static int diagnosticRegionChecks,diagnosticStampChanges;
    private static final List<LayoutBinding> layoutBindings=new ArrayList<>();
    private static final List<String> layoutRows=new ArrayList<>();
    private static long layoutGeometry,layoutLight;
    private static int layoutFrame;
    private static boolean layoutOriginal,layoutComplete;
    private static int settledQueueFrames;
    private static boolean startupScreenCaptured;
    private static boolean copiedWorldWarningAccepted;
    private static EditorScreen editor;
    private static Field editorPivot;
    private static java.lang.reflect.Method editorUpdateCamera;
    private static double editorFirstX;
    private static UUID editorSelectedRoad;
    private static boolean enabled(){return Boolean.getBoolean("sr.performanceClient");}
    private static boolean loadingScenario(){return System.getProperty("sr.performanceScenario","").equals("freeform5-load");}
    private static boolean diagnostics(){return Boolean.getBoolean("sr.performanceDiagnostics");}
    private static Path output(){return Path.of(System.getProperty("sr.performanceOutput","performance-client"));}
    private static boolean reuseWorld(){return !EXISTING_WORLD.isEmpty();}
    private static boolean editorScenario(){return System.getProperty("sr.performanceScenario","movement").equals("editor");}
    private static RenderLevelStageEvent.Stage roadStage(){
        return Minecraft.getInstance().screen instanceof EditorScreen&&!RoadMesh.shaderPackActive()
                ?RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS:RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES;
    }
    private static void phaseMarker(){
        long now=System.nanoTime();var wall=java.time.Instant.now();String utc=wall.toString();
        phaseRows.add(phase+","+phaseName+","+utc+","+wall.toEpochMilli()+","+now+","+(now-started)+","+reuseWorld());
        System.out.println("PERFORMANCE_PHASE "+phase+" "+phaseName+" epoch_ms="+wall.toEpochMilli()+" utc="+utc+" monotonic_ns="+now+" worldReuse="+reuseWorld());
    }
    private static void enterPhase(int value,String name){phase=value;ticks=0;previousFrame=0;phaseName=name;phaseMarker();}
    private static void next(String name){enterPhase(phase+1,name);}
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void before(RenderLevelStageEvent e)throws Exception{
        if(enabled()&&loadingScenario()){Loading.before(e);return;}
        if(enabled()&&e.getStage()==roadStage()){
            if(diagnostics()&&phase>=3&&phase<=7)diagnosticBefore();
            if(phase==10){
                boolean original=(layoutFrame/32&1)==1;
                if(original!=layoutOriginal)applyLayout(original);
            }
            eventStart=System.nanoTime();
        }
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void after(RenderLevelStageEvent e)throws Exception{
        if(!enabled())return;
        if(loadingScenario()){Loading.after(e);return;}
        if(e.getStage()==roadStage()){
            eventNanos=System.nanoTime()-eventStart;
            if(phase==4||phase==6||phase==11||phase==14){
                if(cityMetric("pendingRegionBuilds")==0)settledQueueFrames++;else settledQueueFrames=0;
            }
            if(diagnostics()&&phase>=3&&phase<=7)diagnosticAfter();
            if(phase==10&&!layoutComplete){
                if(metric("geometryUploads")!=layoutGeometry||metric("lightUploads")!=layoutLight)
                    throw new IllegalStateException("Layout comparison changed geometry or light while sampling");
                if(layoutFrame%32>=8)layoutRows.add(String.format(Locale.ROOT,"%d,%d,%s,%.6f,%d,%d,%d",
                        layoutFrame,layoutFrame/32,layoutOriginal?"original-interleaved":"auxiliary-light",eventNanos/1e6,
                        layoutBindings.size(),layoutGeometry,layoutLight));
                layoutFrame++;if(layoutFrame>=384)layoutComplete=true;
            }
            return;
        }
        if(e.getStage()!=RenderLevelStageEvent.Stage.AFTER_LEVEL||phase<3||phase>7&&phase!=11&&(phase<12||phase>14))return;
        var mc=Minecraft.getInstance();if(mc.player==null)return;
        var position=editorScenario()?e.getCamera().getPosition():mc.player.position();
        long now=System.nanoTime();int rebuilt=meshChanges();
        if(previousFrame!=0)rows.add(String.format(Locale.ROOT,"%s,%d,%d,%.5f,%.5f,%.5f,%.6f,%.6f,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%.6f",
            phaseName,ticks,frame++,position.x,position.y,position.z,(now-previousFrame)/1e6,eventNanos/1e6,
            CityEditor.surfaces().size(),rebuilt,metric("geometryUploads"),metric("geometryUploadBytes"),metric("lightUploads"),metric("lightUploadBytes"),
            cityMetric("visibleRegionCount"),cityMetric("pendingRegionBuilds"),cityMetric("pendingColdRegionBuilds"),
            cityMetric("oldestPendingRegionFrames"),cityMetric("regionBuildsThisFrame"),cityMetric("regionBuildNanos")/1e6));
        previousFrame=now;
    }
    @SuppressWarnings("unchecked") private static int meshChanges()throws Exception{
        if(regionField==null){regionField=CityEditor.class.getDeclaredField("regions");regionField.setAccessible(true);}
        var regions=(Map<Long,CityEditor.Region>)regionField.get(null);int count=0;
        meshes.keySet().removeIf(r->!regions.containsValue(r));
        for(var region:regions.values()){if(region.mesh!=null&&meshes.get(region)!=region.mesh)count++;meshes.put(region,region.mesh);}
        return count;
    }
    private static long metric(String field){try{var f=RoadMesh.class.getDeclaredField(field);f.setAccessible(true);return f.getLong(null);}catch(ReflectiveOperationException missing){return -1;}}
    private static long cityMetric(String field){try{var f=CityEditor.class.getDeclaredField(field);f.setAccessible(true);return ((Number)f.get(null)).longValue();}catch(ReflectiveOperationException missing){return -1;}}
    private static void verifySettledQueue(String phase){
        long pending=cityMetric("pendingRegionBuilds");if(pending<0)return;
        if(pending!=0||settledQueueFrames<5||cityMetric("visibleRegionCount")<=0)
            throw new IllegalStateException("Visible road builds failed to drain after "+phase+": pending="+pending+", completeFrames="+settledQueueFrames);
        System.out.println("PERFORMANCE_QUEUE_DRAINED phase="+phase+" visible="+cityMetric("visibleRegionCount")+" completeFrames="+settledQueueFrames);
    }
    /** Test input only: perform the same pivot assignment/updateCamera pair as
     * EditorScreen.tick's WASD path. locateJob also rebuilds all widgets, so it
     * is used only for setup. The normal screen tick owns cameraView packets. */
    private static void panEditor(double x)throws Exception{panEditor(x,0);}
    private static void panEditor(double x,double z)throws Exception{
        if(editorPivot==null){
            editorPivot=EditorScreen.class.getDeclaredField("pivot");editorPivot.setAccessible(true);
            editorUpdateCamera=EditorScreen.class.getDeclaredMethod("updateCamera");editorUpdateCamera.setAccessible(true);
        }
        editorPivot.set(editor,new net.minecraft.world.phys.Vec3(x,PerformanceWorldFixture.ROAD_Y,z));
        editorUpdateCamera.invoke(editor);
    }
    private static void editorButton(String label){
        for(var child:editor.children())if(child instanceof net.minecraft.client.gui.components.Button button
                &&button.active&&button.getMessage().getString().equals(label)){
            double scale=editor.height/506d;
            editor.mouseClicked((button.getX()+button.getWidth()*.5)*scale,(button.getY()+button.getHeight()*.5)*scale,0);return;
        }
        throw new IllegalStateException("Editor navigation button missing: "+label);
    }
    private static void openEditor(){
        var mc=Minecraft.getInstance();mc.options.keyUp.setDown(false);
        editor=new EditorScreen(mc);mc.setScreen(editor);
        editor.locateJob(new Point3(PerformanceWorldFixture.START_X,PerformanceWorldFixture.ROAD_Y,0));
        if(!editor.batchStaticRoads())throw new IllegalStateException("Fresh editor did not use static roads");
        editorFirstX=mc.getCameraEntity().getX();enterPhase(12,"editor-warmup");
        System.out.println("PERFORMANCE_EDITOR_INPUT fixed_step=2m_per_tick route=existing_fixture input=pivot_then_updateCamera packets=normal_screen_tick");
    }
    private static void beginEditorPreview()throws Exception{
        editor.locateJob(new Point3(PerformanceWorldFixture.END_X-16,PerformanceWorldFixture.ROAD_Y,72));
        enterPhase(15,"editor-preview-setup");
    }
    private static void createEditorPreview(){
        editor.mouseClicked(editor.width*.44,editor.height*.48,0);
        editor.mouseClicked(editor.width*.62,editor.height*.60,0);
        if(editor.draft==null||!editor.batchStaticRoads())throw new IllegalStateException("Ordinary draft did not retain static background");
        var draft=editor.draft;
        editor.mouseClicked(editor.width*.55,editor.height*.45,2);
        editor.mouseDragged(editor.width*.58,editor.height*.47,2,15,-6);
        editor.mouseReleased(editor.width*.58,editor.height*.47,2);
        if(editor.draft!=draft)throw new IllegalStateException("Camera orbit changed ordinary draft geometry");
        enterPhase(16,"editor-preview");
    }
    private static void beginEditorSelection()throws Exception{
        editor.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE,0,0);
        editor.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_T,0,0);
        editor.locateJob(new Point3(PerformanceWorldFixture.END_X-16,PerformanceWorldFixture.ROAD_Y,0));
        editorButton("选择");
        enterPhase(17,"editor-selection-setup");
    }
    private static void selectEditorRoad(){
        editorSelectedRoad=new UUID(1720,(long)((PerformanceWorldFixture.END_X-16)/PerformanceWorldFixture.SECTION_LENGTH));
        if(CityEditor.surface(editorSelectedRoad)==null)throw new IllegalStateException("Camera streaming did not load the selected corridor road");
        var point=editor.project(new Point3(PerformanceWorldFixture.END_X-16,PerformanceWorldFixture.ROAD_Y,-6));
        if(point==null)throw new IllegalStateException("Selected road could not be projected");
        editor.mouseClicked(point[0],point[1],0);editor.mouseReleased(point[0],point[1],0);
        if(!editor.selected(editorSelectedRoad)||editor.batchStaticRoads())throw new IllegalStateException("Actual editor selection did not leave static batching");
        enterPhase(18,"editor-selection");
    }
    private record RegionSnapshot(CityEditor.Region region,RoadMesh mesh,RoadMesh markings,long geometry,long stamp,long epoch,
                                  Map<UUID,Object> members,int surfaceSupported,int markingsSupported) {}
    private static Object field(Object owner,String name){
        if(owner==null)return null;
        try{var f=owner.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(owner);}
        catch(ReflectiveOperationException missing){return null;}
    }
    private static int supported(RoadMesh mesh){var value=field(mesh,"relightSupported");return value instanceof Boolean flag?(flag?1:0):-1;}
    @SuppressWarnings("unchecked") private static Map<Long,RegionSnapshot> regionSnapshots()throws Exception{
        if(regionField==null){regionField=CityEditor.class.getDeclaredField("regions");regionField.setAccessible(true);}
        var regions=(Map<Long,CityEditor.Region>)regionField.get(null);
        var result=new LinkedHashMap<Long,RegionSnapshot>();
        for(var entry:regions.entrySet()){
            var r=entry.getValue();var members=new LinkedHashMap<UUID,Object>();members.putAll(r.members);
            result.put(entry.getKey(),new RegionSnapshot(r,r.mesh,r.markings,r.geometryStamp,r.stamp,r.epoch,
                    members,supported(r.mesh),supported(r.markings)));
        }
        return result;
    }
    /** Optional diagnostic runs acknowledge unchanged exposure observations just as the
     * renderer does, but do not refresh lighting or alter mesh state. Normal timings
     * execute none of this reflection or per-region snapshot work. */
    private static void diagnosticBefore()throws Exception{
        diagnosticBefore=regionSnapshots();diagnosticGeometry=metric("geometryUploads");diagnosticLight=metric("lightUploads");
        var exposure=new HashMap<Long,String>();var level=Minecraft.getInstance().level;
        long current=com.sora.splineroads.editor.ContinuousCollision.renderEpoch(level);
        diagnosticEpoch=current;diagnosticRegionChecks=diagnosticStampChanges=0;
        try{var f=PavementLighting.class.getDeclaredField("worldRevision");f.setAccessible(true);diagnosticWorldLight=f.getLong(null);}
        catch(ReflectiveOperationException missing){diagnosticWorldLight=-1;}
        for(var entry:diagnosticBefore.entrySet()){
            var before=entry.getValue();String value="not-checked";
            if(before.mesh()!=null&&before.epoch()!=current){
                diagnosticRegionChecks++;
                long latest=0;for(var id:before.members().keySet())latest=Math.max(latest,com.sora.splineroads.editor.ContinuousCollision.renderStamp(level,id));
                if(latest!=before.stamp()){
                    diagnosticStampChanges++;
                    long geometry=0;for(var id:before.members().keySet())geometry=Math.max(geometry,com.sora.splineroads.editor.ContinuousCollision.renderGeometryStamp(level,id));
                    if(geometry!=before.geometry())value="geometry-changed";
                    else{
                        var samples=field(before.region(),"exposure");value="none";
                        if(samples!=null){
                            var unchanged=samples.getClass().getDeclaredMethod("unchanged",net.minecraft.client.multiplayer.ClientLevel.class);
                            unchanged.setAccessible(true);value=Boolean.TRUE.equals(unchanged.invoke(samples,level))?"unchanged":"changed";
                        }
                    }
                }
            }
            exposure.put(entry.getKey(),value);
        }
        diagnosticExposure=exposure;
    }
    private static int membersAdded(RegionSnapshot before,RegionSnapshot after){
        if(after==null)return 0;if(before==null)return after.members().size();
        int count=0;for(var id:after.members().keySet())if(!before.members().containsKey(id))count++;return count;
    }
    private static int membersReplaced(RegionSnapshot before,RegionSnapshot after){
        if(before==null||after==null)return 0;
        int count=0;for(var entry:after.members().entrySet())if(before.members().containsKey(entry.getKey())&&before.members().get(entry.getKey())!=entry.getValue())count++;return count;
    }
    private static String memberList(RegionSnapshot state){
        if(state==null)return "";var out=new StringJoiner(";");
        for(var entry:state.members().entrySet())out.add(entry.getKey()+"@"+Integer.toHexString(System.identityHashCode(entry.getValue())));
        return out.toString();
    }
    private static String meshId(RoadMesh mesh){return mesh==null?"none":Integer.toHexString(System.identityHashCode(mesh));}
    private static void diagnosticAfter()throws Exception{
        var after=regionSnapshots();var keys=new LinkedHashSet<Long>();keys.addAll(diagnosticPrevious.keySet());keys.addAll(after.keySet());
        long geometryDelta=metric("geometryUploads")-diagnosticGeometry,lightDelta=metric("lightUploads")-diagnosticLight;
        diagnosticFrames.add(String.join(",",phaseName,Integer.toString(ticks),Integer.toString(diagnosticFrame),
                Long.toString(diagnosticEpoch),Long.toString(diagnosticWorldLight),Integer.toString(diagnosticRegionChecks),
                Integer.toString(diagnosticStampChanges),Long.toString(geometryDelta),Long.toString(lightDelta),
                String.format(Locale.ROOT,"%.6f",eventNanos/1e6)));
        for(long key:keys){
            var previous=diagnosticPrevious.get(key);var before=diagnosticBefore.get(key);var now=after.get(key);
            boolean rebuilt=now!=null&&now.mesh()!=null&&(previous==null||previous.mesh()!=now.mesh());
            boolean paint=now!=null&&now.markings()!=null&&(previous==null||previous.markings()!=now.markings());
            int added=membersAdded(previous,now),removed=membersAdded(now,previous),replaced=membersReplaced(previous,now);
            if(!rebuilt&&!paint&&added==0&&removed==0&&replaced==0)continue;
            String exposure=diagnosticExposure.getOrDefault(key,"absent"),reason;
            if(previous==null)reason="first-region";
            else if(now==null)reason="region-removed";
            else if(added!=0||removed!=0||replaced!=0)reason="members-changed";
            else if(rebuilt&&previous.geometry()!=now.geometry())reason="geometry-stamp";
            else if(rebuilt&&exposure.equals("changed"))reason="exposure";
            else if(rebuilt&&(previous.surfaceSupported()==0||previous.markingsSupported()==0))reason="light-format-fallback";
            else if(rebuilt&&before!=null&&before.mesh()==null)reason="closed-between-frames";
            else if(rebuilt)reason="unclassified-rebuild";
            else reason="paint-only";
            diagnosticRows.add(String.join(",",phaseName,Integer.toString(ticks),Integer.toString(diagnosticFrame),
                    Integer.toString(net.minecraft.world.level.ChunkPos.getX(key)),Integer.toString(net.minecraft.world.level.ChunkPos.getZ(key)),
                    reason,Boolean.toString(rebuilt),Boolean.toString(paint),Integer.toString(added),Integer.toString(removed),Integer.toString(replaced),
                    Long.toString(previous==null?-1:previous.geometry()),Long.toString(now==null?-1:now.geometry()),
                    Long.toString(previous==null?-1:previous.stamp()),Long.toString(now==null?-1:now.stamp()),
                    Integer.toString(previous==null?-1:previous.surfaceSupported()),Integer.toString(previous==null?-1:previous.markingsSupported()),
                    exposure,meshId(previous==null?null:previous.mesh()),meshId(now==null?null:now.mesh()),
                    Long.toString(geometryDelta),Long.toString(lightDelta),memberList(previous),memberList(now)));
        }
        diagnosticPrevious=after;diagnosticFrame++;
    }
    private record LayoutBinding(VertexBuffer owner,int original,int auxiliary,int attribute,
                                 VertexFormatElement element,int offset,int stride) {}
    @SuppressWarnings("unchecked") private static void captureLayout()throws Exception{
        var vertexId=VertexBuffer.class.getDeclaredField("vertexBufferId");vertexId.setAccessible(true);
        var all=new ArrayList<RoadMesh>();
        for(var state:regionSnapshots().values()){
            if(state.mesh()!=null)all.add(state.mesh());if(state.markings()!=null)all.add(state.markings());
        }
        int previous=GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        try{
            for(var mesh:all){
                var lightBuffers=(List<?>)field(mesh,"lightBuffers");
                if(lightBuffers==null)continue;
                for(String bufferName:List.of("uploaded","fixturePaintBuffers")){
                    var buffers=(Map<?,VertexBuffer>)field(mesh,bufferName);
                    if(buffers==null)continue;
                    for(var owner:buffers.values()){
                        var format=owner.getFormat();int attribute=-1;
                        for(int i=0;i<format.getElements().size();i++){
                            var element=format.getElements().get(i);
                            if(element.getUsage()==VertexFormatElement.Usage.UV&&element.getIndex()==2){attribute=i;break;}
                        }
                        if(attribute<0)continue;
                        owner.bind();int auxiliary=GL20.glGetVertexAttribi(attribute,GL20.GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING);
                        int original=vertexId.getInt(owner);if(auxiliary==original)continue;
                        ByteBuffer light=null;
                        for(var tracked:lightBuffers)if(((Number)field(tracked,"buffer")).intValue()==auxiliary){
                            light=((ByteBuffer)field(tracked,"values")).duplicate().order(ByteOrder.nativeOrder());break;
                        }
                        if(light==null)throw new IllegalStateException("Unable to find auxiliary light data for the layout probe");
                        int stride=format.getVertexSize(),offset=format.getOffset(attribute);
                        GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER,original);
                        var bytes=MemoryUtil.memAlloc(GL15.glGetBufferParameteri(GL15.GL_ARRAY_BUFFER,GL15.GL_BUFFER_SIZE)).order(ByteOrder.nativeOrder());
                        try{
                            GL15.glGetBufferSubData(GL15.GL_ARRAY_BUFFER,0,bytes);
                            for(int vertex=0;vertex<light.limit()/4;vertex++)if(bytes.getInt(vertex*stride+offset)!=light.getInt(vertex*4))
                                throw new IllegalStateException("Layout probe requires identical original and auxiliary light values");
                        }finally{MemoryUtil.memFree(bytes);}
                        layoutBindings.add(new LayoutBinding(owner,original,auxiliary,attribute,format.getElements().get(attribute),offset,stride));
                    }
                }
            }
        }finally{VertexBuffer.unbind();GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER,previous);}
        if(layoutBindings.isEmpty())throw new IllegalStateException("Layout probe found no auxiliary-light vertex buffers");
        layoutGeometry=metric("geometryUploads");layoutLight=metric("lightUploads");layoutFrame=0;layoutOriginal=false;
        System.out.println("PERFORMANCE_LAYOUT_READY buffers="+layoutBindings.size()+" equal_light=true");
    }
    private static void applyLayout(boolean original){
        int previous=GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        try{
            for(var binding:layoutBindings){
                binding.owner().bind();GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER,original?binding.original():binding.auxiliary());
                binding.element().setupBufferState(binding.attribute(),original?binding.offset():0L,original?binding.stride():4);
            }
        }finally{VertexBuffer.unbind();GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER,previous);}
        layoutOriginal=original;
    }
    private static void screenshot(String name)throws Exception{
        var mc=Minecraft.getInstance();Files.createDirectories(output());try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())){image.writeToFile(output().resolve(name+".png"));}
    }
    private static void captureStartupScreen()throws Exception{
        var mc=Minecraft.getInstance();var screen=mc.screen;var lines=new ArrayList<String>();
        lines.add("screen="+(screen==null?"none":screen.getClass().getName()));
        lines.add("title="+(screen==null?"":screen.getTitle().getString()));
        lines.add("overlay="+(mc.getOverlay()==null?"none":mc.getOverlay().getClass().getName()));
        if(screen!=null){
            for(var child:screen.children())if(child instanceof net.minecraft.client.gui.components.AbstractWidget widget)
                lines.add("widget="+widget.getClass().getName()+" message="+widget.getMessage().getString()+" active="+widget.active+" visible="+widget.visible);
            for(Class<?> type=screen.getClass();type!=null&&type!=Object.class;type=type.getSuperclass())for(var member:type.getDeclaredFields()){
                if(!net.minecraft.network.chat.Component.class.isAssignableFrom(member.getType()))continue;
                member.setAccessible(true);var value=member.get(screen);
                if(value instanceof net.minecraft.network.chat.Component text)lines.add("component="+member.getName()+" text="+text.getString());
            }
        }
        screenshot("startup-screen");Files.writeString(output().resolve("startup-screen.txt"),String.join("\n",lines)+"\n");
        for(var line:lines)System.out.println("PERFORMANCE_STARTUP_SCREEN "+line);
        startupScreenCaptured=true;
    }
    private static boolean translation(net.minecraft.network.chat.Component text,String key){
        return text.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents translated&&translated.getKey().equals(key);
    }
    /** Only the observed Forge experimental-settings notice for this disposable,
     * explicitly selected test-world copy may proceed automatically. */
    private static void acceptCopiedWorldWarning()throws Exception{
        if(copiedWorldWarningAccepted||!reuseWorld()||!EXISTING_WORLD.equals("SR-Performance-Controlled"))return;
        var mc=Minecraft.getInstance();var screen=mc.screen;
        if(screen==null||screen.getClass()!=net.minecraft.client.gui.screens.ConfirmScreen.class
                ||!translation(screen.getTitle(),"selectWorld.backupQuestion.experimental"))return;
        var body=field(screen,"message");
        if(!(body instanceof net.minecraft.network.chat.Component message)
                ||!translation(message,"selectWorld.backupWarning.experimental")
                ||message.getSiblings().stream().noneMatch(part->translation(part,"forge.selectWorld.backupWarning.experimental.additional")))return;
        for(var child:screen.children())if(child instanceof net.minecraft.client.gui.components.Button button
                &&button.active&&button.visible&&translation(button.getMessage(),"gui.proceed")){
            if(!startupScreenCaptured)captureStartupScreen();
            copiedWorldWarningAccepted=true;
            System.out.println("PERFORMANCE_COPIED_WORLD_WARNING_ACCEPTED world="+EXISTING_WORLD
                    +" title_key=selectWorld.backupQuestion.experimental button_key=gui.proceed epoch_ms="+System.currentTimeMillis());
            button.onPress();return;
        }
    }
    /** This exact harness is copied into freeform4. New implementation counters
     * and ownership probes are optional reflection; movement and final coverage
     * assertions run identically in both executables. */
    private static final class Loading {
        private static int stage,ticks,frames,quiet;
        private static long started,phaseStarted,previousFrame,eventStart,eventNanos,lastUploads=-1;
        private static String name="startup";
        private static int previousRoads=-1;
        private static com.google.gson.JsonObject lastReport;
        private static boolean authoritativeVerified;
        private static final Set<UUID> seen=new HashSet<>(),rampAlignments=new HashSet<>();
        private static final List<String> csv=new ArrayList<>();
        private static final Map<String,Phase> phases=new LinkedHashMap<>();
        private static final java.util.concurrent.ExecutorService PROBE_WORKER=java.util.concurrent.Executors.newSingleThreadExecutor(task->{
            var thread=new Thread(task,"SplineRoads-native-cancel-probe");thread.setDaemon(true);return thread;
        });
        private static double routeEnd(){return PerformanceWorldFixture.LENGTH-48;}
        private static java.util.concurrent.CompletableFuture<Map<UUID,com.sora.splineroads.graph.RoadGraph.Segment>> expected;
        private static final class Phase {
            final List<Double> frameMs=new ArrayList<>(),roadMs=new ArrayList<>(),steadyRoadMs=new ArrayList<>();
            long elapsed;int startRoads,endRoads;String completion="";
        }
        private static void enter(int next,String label,String completion){
            long now=System.nanoTime();var old=phases.get(name);
            if(old!=null){old.elapsed=now-phaseStarted;old.endRoads=CityEditor.surfaces().size();old.completion=completion;}
            stage=next;ticks=quiet=0;previousFrame=0;name=label;phaseStarted=now;
            var phase=new Phase();phase.startRoads=CityEditor.surfaces().size();phases.put(label,phase);
            System.out.println("LOADING_PHASE "+label+" elapsed_ms="+(now-started)/1e6+" roads="+CityEditor.surfaces().size());
        }
        static void before(RenderLevelStageEvent event){if(event.getStage()==roadStage())eventStart=System.nanoTime();}
        static void after(RenderLevelStageEvent event){
            if(event.getStage()==roadStage()){
                eventNanos=System.nanoTime()-eventStart;
                long uploads=metric("geometryUploads");int roads=CityEditor.surfaces().size();
                boolean drained=cityMetric("pendingRegionBuilds")==0&&cityMetric("pendingColdRegionBuilds")==0&&cityMetric("streamPending")<=0;
                quiet=drained&&roads==previousRoads&&uploads==lastUploads?quiet+1:0;
                previousRoads=roads;lastUploads=uploads;return;
            }
            if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_LEVEL||stage<2||stage>=13)return;
            long now=System.nanoTime();var phase=phases.get(name);var camera=event.getCamera().getPosition();
            for(var surface:CityEditor.surfaces()){
                seen.add(surface.segment().edge().id());
                if(surface.segment().edge().freeRamp()!=null)rampAlignments.add(surface.segment().edge().alignment());
            }
            if(previousFrame!=0){
                double frame=(now-previousFrame)/1e6,road=eventNanos/1e6;phase.frameMs.add(frame);phase.roadMs.add(road);
                if(quiet>=8)phase.steadyRoadMs.add(road);
                csv.add(String.format(Locale.ROOT,"%s,%d,%d,%.4f,%.4f,%.4f,%.6f,%.6f,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%.6f,%.6f,%.6f,%.6f,%.6f,%d,%d",
                        name,ticks,frames++,camera.x,camera.y,camera.z,frame,road,CityEditor.surfaces().size(),seen.size(),
                        cityMetric("visibleRegionCount"),cityMetric("pendingRegionBuilds"),cityMetric("pendingColdRegionBuilds"),cityMetric("streamPending"),
                        metric("geometryUploads"),metric("geometryUploadBytes"),metric("streamedVertices"),cityMetric("streamCancelled"),
                        cityMetric("streamMainNanos")/1e6,cityMetric("regionUploadNanos")/1e6,cityMetric("boundaryCaptureNanos")/1e6,
                        cityMetric("drawPrepareNanos")/1e6,cityMetric("drawSubmitNanos")/1e6,
                        metric("drawCalls"),metric("modelViewUploads")));
            }
            previousFrame=now;
        }
        private static boolean settled(){return ticks>=80&&quiet>=64&&cityMetric("visibleRegionCount")>0;}
        static void tick(TickEvent.ClientTickEvent event)throws Exception{
            try{tickRun(event);}
            catch(Exception|Error failure){
                try{
                    if(lastReport==null)lastReport=measurements(-1);
                    lastReport.addProperty("correctness_complete",false);
                    lastReport.addProperty("failure",failure.getClass().getName()+": "+failure.getMessage());
                    saveMeasurements(lastReport);
                }catch(Exception saving){failure.addSuppressed(saving);}
                throw failure;
            }
        }
        private static void tickRun(TickEvent.ClientTickEvent event)throws Exception{
            if(event.phase!=TickEvent.Phase.END||stage==99)return;
            var mc=Minecraft.getInstance();ticks++;mc.options.pauseOnLostFocus=false;
            if(started==0){started=phaseStarted=System.nanoTime();phases.put(name,new Phase());}
            if(System.nanoTime()-started>720_000_000_000L)throw new IllegalStateException("Native loading benchmark timed out at "+name+" pending="+cityMetric("pendingRegionBuilds")+" stream="+cityMetric("streamPending"));
            if(stage==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>30){
                mc.options.enableVsync().set(false);mc.options.framerateLimit().set(260);mc.options.renderDistance().set(6);mc.options.simulationDistance().set(5);mc.options.fov().set(70);
                mc.options.hideGui=true;mc.options.setCameraType(CameraType.FIRST_PERSON);
                var settings=new LevelSettings("SR-Loading-"+UUID.randomUUID(),GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
                enter(1,"world-start","title ready");
                mc.createWorldOpenFlows().createFreshLevel(settings.levelName(),settings,new WorldOptions(1700,false,false),r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
            }else if(stage==1&&mc.player!=null&&mc.screen==null&&ticks>30){
                var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
                server.execute(()->PerformanceWorldFixture.install(server.getPlayerList().getPlayer(id)));
                enter(2,"initial-loading","world/player ready");
            }else if(stage==2&&PerformanceWorldFixture.ready&&mc.player.getX()< -180&&ticks>=100){
                enter(3,"player-outward","fixed fixture installed; initial scene preparation is reported separately");mc.options.keyUp.setDown(true);
            }else if(stage==3){
                mc.options.keyUp.setDown(true);mc.player.setYRot(-90);mc.player.setXRot(24);
                if(mc.player.getX()>routeEnd()){mc.options.keyUp.setDown(false);enter(4,"settle-far","player reached 1232 m, keeping the last road sections visible while subscribing through the 1280 m tail");}
            }else if(stage==4&&settled()){
                screenshot("loading-player-far");mc.player.setYRot(90);mc.options.keyUp.setDown(true);enter(5,"player-return","visible mesh queue and stream queue empty for 64 render frames");
            }else if(stage==5){
                mc.options.keyUp.setDown(true);mc.player.setYRot(90);mc.player.setXRot(24);
                if(mc.player.getX()<280){mc.options.keyUp.setDown(false);enter(6,"settle-dense","player returned through loaded chunk boundary");}
            }else if(stage==6&&settled()){
                screenshot("loading-dense-roads");editor=new EditorScreen(mc);mc.setScreen(editor);
                editor.locateJob(new Point3(256,PerformanceWorldFixture.ROAD_Y,72));enter(7,"editor-outward","dense region and stream drained");
            }else if(stage==7){
                if(mc.screen!=editor||!editor.batchStaticRoads())throw new IllegalStateException("Editor pan changed the static rendering path");
                double x=Math.min(routeEnd(),256+ticks*4.0);panEditor(x,72);
                if(x>=routeEnd())enter(8,"settle-editor-far","editor camera traversed x=256..1232 at z=72 through normal cameraView packets, covering ramp tails at z=144");
            }else if(stage==8&&settled()){
                enter(9,"editor-reentry","editor stream and visible mesh queue drained");
            }else if(stage==9){
                double x=Math.max(256,routeEnd()-ticks*8.0);panEditor(x,72);
                if(x<=256){editor.locateJob(new Point3(320,PerformanceWorldFixture.ROAD_Y+16,72));enter(10,"settle-reentry","camera returned to the heavy region while obsolete jobs could still be queued");}
            }else if(stage==10&&settled()){
                enter(11,"subscription-churn","re-entered view fully rendered; no offscreen work retained upload slots");
            }else if(stage==11){
                if(ticks<=6){var server=mc.getSingleplayerServer();var id=mc.player.getUUID();server.execute(()->PerformanceWorldFixture.replaySubscriptions(server.getPlayerList().getPlayer(id)));}
                if(ticks>40)enter(12,"settle-final","six real server remove/re-add subscription bursts sent");
            }else if(stage==12&&settled()){
                if(expected==null){
                    expected=new java.util.concurrent.CompletableFuture<>();var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
                    server.execute(()->{try{expected.complete(PerformanceWorldFixture.subscribed(server.getPlayerList().getPlayer(id)));}catch(Throwable failure){expected.completeExceptionally(failure);}});
                }else if(expected.isDone()){
                    var source=expected.join();var actual=new HashMap<UUID,com.sora.splineroads.graph.RoadGraph.Segment>();
                    for(var surface:CityEditor.surfaces())actual.put(surface.segment().edge().id(),surface.segment());
                    if(!actual.equals(source)){
                        if(ticks>300)throw new IllegalStateException("Final client stream differs from authoritative subscription: expected="+source.size()+" actual="+actual.size());
                        expected=null;return;
                    }
                    authoritativeVerified=true;
                    screenshot("loading-final-complete");enter(13,"correctness-checks","exact client segments equal server subscription; visible mesh queue empty; coverage and GPU checks follow");
                    finishLoading(source.size());
                }
            }
            if(stage>=2&&stage<13&&ticks%100==0)System.out.println("LOADING_PROGRESS phase="+name+" ticks="+ticks+" roads="+CityEditor.surfaces().size()+" seen="+seen.size()+" pending="+cityMetric("pendingRegionBuilds")+" stream="+cityMetric("streamPending"));
        }
        private static com.google.gson.JsonObject statistics(List<Double> values){
            var sorted=new ArrayList<>(values);Collections.sort(sorted);var result=new com.google.gson.JsonObject();
            result.addProperty("samples",sorted.size());double sum=sorted.stream().mapToDouble(Double::doubleValue).sum();
            result.addProperty("total_ms",sum);result.addProperty("max_ms",sorted.isEmpty()?0:sorted.get(sorted.size()-1));
            result.addProperty("p95_ms",sorted.isEmpty()?0:sorted.get(Math.min(sorted.size()-1,(int)Math.ceil(sorted.size()*.95)-1)));
            result.addProperty("median_ms",sorted.isEmpty()?0:sorted.get(sorted.size()/2));return result;
        }
        private static com.google.gson.JsonObject measurements(int subscribed){
            var mc=Minecraft.getInstance();
            var report=new com.google.gson.JsonObject();report.addProperty("variant",System.getenv().getOrDefault("SR_LOADING_VARIANT","local"));
            report.addProperty("renderer",GL11.glGetString(GL11.GL_RENDERER));report.addProperty("vendor",GL11.glGetString(GL11.GL_VENDOR));report.addProperty("gl_version",GL11.glGetString(GL11.GL_VERSION));
            report.addProperty("viewport",mc.getWindow().getWidth()+"x"+mc.getWindow().getHeight());report.addProperty("render_distance",mc.options.getEffectiveRenderDistance());
            report.addProperty("frames",frames);report.addProperty("fixture_roads",PerformanceWorldFixture.loadingRoads);report.addProperty("fixture_graph_sha256",PerformanceWorldFixture.loadingGraphHash);
            report.addProperty("observed_road_ids",seen.size());report.addProperty("observed_free_ramp_alignments",rampAlignments.size());report.addProperty("final_authoritative_subscribed_roads",subscribed);
            report.addProperty("coverage_verified",seen.size()==PerformanceWorldFixture.loadingRoads&&rampAlignments.size()==PerformanceWorldFixture.loadingRampAlignments);
            report.addProperty("authoritative_stream_verified",authoritativeVerified);
            report.addProperty("measurement_wall_ms",((stage>=13?phaseStarted:System.nanoTime())-started)/1e6);
            var missing=new TreeMap<UUID,String>();PerformanceWorldFixture.loadingDescriptions.forEach((id,description)->{if(!seen.contains(id))missing.put(id,description);});
            report.add("missing_fixture_roads",new com.google.gson.Gson().toJsonTree(missing));
            report.addProperty("route","player x=-200..1232 at z=-22 and back to x=280; editor x=256..1232 and back at z=72; final focus x=320,z=72; requested radius=6 chunks");
            report.addProperty("geometry_upload_bytes",metric("geometryUploadBytes"));report.addProperty("geometry_uploads",metric("geometryUploads"));
            report.addProperty("streamed_vertices",metric("streamedVertices"));report.addProperty("max_stream_upload_bytes",metric("largestStreamUploadBytes"));
            report.addProperty("draw_calls",metric("drawCalls"));report.addProperty("model_view_uploads",metric("modelViewUploads"));
            for(String metric:List.of("streamMainNanos","streamMainMaxNanos","streamWorkerNanos","streamPublishedRoads","streamPublishedBatches","streamCancelled",
                    "boundaryCaptureNanos","boundaryCaptureMaxNanos","regionWorkerNanos","regionUploadNanos","regionUploadMaxNanos"))report.addProperty(metric,cityMetric(metric));
            report.addProperty("component_note","Unavailable counters are -1 in the previous build. Worker nanoseconds sum elapsed task time, not CPU time. Paired main-thread road-event and native-frame timings use the same harness in both variants; software GL is not a player GPU/FPS estimate.");
            var stageData=new com.google.gson.JsonObject();
            for(var entry:phases.entrySet()){
                if(entry.getKey().equals("correctness-checks"))continue;var data=entry.getValue();var row=new com.google.gson.JsonObject();
                row.addProperty("wall_ms",(data.elapsed==0&&entry.getKey().equals(name)?System.nanoTime()-phaseStarted:data.elapsed)/1e6);row.addProperty("completion",data.completion);row.addProperty("roads_start",data.startRoads);row.addProperty("roads_end",data.endRoads);
                row.add("native_frame",statistics(data.frameMs));row.add("road_render_main_thread",statistics(data.roadMs));
                row.add("steady_road_render_main_thread",statistics(data.steadyRoadMs));stageData.add(entry.getKey(),row);
            }
            report.add("phases",stageData);
            report.addProperty("correctness_complete",false);return report;
        }
        private static void saveMeasurements(com.google.gson.JsonObject report)throws Exception{
            Files.createDirectories(output());
            Files.writeString(output().resolve("loading-performance.csv"),"phase,tick,frame,camera_x,camera_y,camera_z,frame_ms,road_event_ms,loaded_roads,unique_roads,visible_regions,pending_regions,pending_cold_regions,stream_pending,geometry_uploads,geometry_bytes,streamed_vertices,stream_cancelled,stream_main_total_ms,upload_main_total_ms,boundary_main_total_ms,draw_prepare_ms,draw_submit_ms,draw_calls,model_view_uploads\n"+String.join("\n",csv)+"\n");
            Files.writeString(output().resolve("loading-performance.json"),new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(report)+"\n");
        }
        private static void finishLoading(int subscribed)throws Exception{
            var mc=Minecraft.getInstance();mc.options.keyUp.setDown(false);
            var report=lastReport=measurements(subscribed);saveMeasurements(report);
            var failures=new ArrayList<String>();
            if(!report.get("coverage_verified").getAsBoolean())failures.add("Movement did not stream the complete fixed scene: roads="+seen.size()+"/"+PerformanceWorldFixture.loadingRoads+" rampAlignments="+rampAlignments.size()+" missing="+report.get("missing_fixture_roads"));
            // Always execute both independent probes, even if coverage failed,
            // so one diagnostic never hides a real actor/GPU correctness fault.
            try{report.addProperty("cancel_recovery_verified",actorRecovery());}
            catch(Exception|Error failure){failures.add("actor: "+failure);}
            try{report.addProperty("async_gpu_geometry_equals_sync",geometryOracle());}
            catch(Exception|Error failure){failures.add("GPU: "+failure);}
            report.addProperty("correctness_complete",failures.isEmpty());
            if(!failures.isEmpty())report.addProperty("failure",String.join("; ",failures));
            saveMeasurements(report);
            if(!failures.isEmpty())throw new IllegalStateException(String.join("; ",failures));
            System.out.println("PERFORMANCE_CLIENT_PASS loading=true frames="+frames+" seen="+seen.size()+" subscribed="+subscribed+" output="+output());
            stage=99;editor.onClose();mc.stop();
        }
        /** Deliberately hold a production actor task before it starts. Both
         * cancelled batches must still affect the final authoritative state. */
        @SuppressWarnings("unchecked") private static boolean actorRecovery()throws Exception{
            Class<?> type;try{type=Class.forName("com.sora.splineroads.editor.client.RoadStream");}catch(ClassNotFoundException baseline){return false;}
            var tasks=new ArrayDeque<Runnable>();java.util.concurrent.Executor executor=tasks::addLast;
            var constructor=type.getDeclaredConstructor(java.util.concurrent.Executor.class);constructor.setAccessible(true);var stream=constructor.newInstance(executor);
            var add=type.getDeclaredMethod("surface",net.minecraft.nbt.CompoundTag.class,long.class);add.setAccessible(true);
            var remove=type.getDeclaredMethod("remove",UUID.class);remove.setAccessible(true);var poll=type.getDeclaredMethod("poll");poll.setAccessible(true);
            var close=type.getDeclaredMethod("close");close.setAccessible(true);
            var sources=CityEditor.surfaces().stream().filter(surface->surface.segment().edge().freeRamp()==null).limit(2).toList();
            if(sources.size()!=2)throw new IllegalStateException("No ordinary roads for cancellation probe");
            var a=sources.get(0);var b=sources.get(1);
            try{
                add.invoke(stream,com.sora.splineroads.editor.GraphStorage.writeSegment(a.segment()),a.version());
                add.invoke(stream,com.sora.splineroads.editor.GraphStorage.writeSegment(b.segment()),b.version());poll.invoke(stream);
                remove.invoke(stream,a.segment().edge().id());runTask(tasks);poll.invoke(stream);
                add.invoke(stream,com.sora.splineroads.editor.GraphStorage.writeSegment(a.segment()),a.version()+1);runTask(tasks);poll.invoke(stream);
                runTask(tasks);var snapshot=poll.invoke(stream);var surfaces=(Map<UUID,CityEditor.Surface>)field(snapshot,"surfaces");
                if(surfaces==null||surfaces.size()!=2||surfaces.get(a.segment().edge().id()).version()!=a.version()+1||!surfaces.containsKey(b.segment().edge().id()))
                    throw new IllegalStateException("Cancelled actor batch lost a queued road or restored an old version");
                remove.invoke(stream,b.segment().edge().id());poll.invoke(stream);runTask(tasks);snapshot=poll.invoke(stream);surfaces=(Map<UUID,CityEditor.Surface>)field(snapshot,"surfaces");
                if(surfaces.size()!=1||surfaces.containsKey(b.segment().edge().id()))throw new IllegalStateException("Removed road resurrected after publication");
                System.out.println("LOADING_CANCEL_RECOVERY_PASS retained_unpublished_road=true latest_version=true remove_tombstone=true");return true;
            }finally{close.invoke(stream);PROBE_WORKER.shutdown();}
        }
        private static void runTask(ArrayDeque<Runnable> tasks)throws Exception{
            var task=tasks.pollFirst();if(task==null)throw new IllegalStateException("Actor did not schedule expected work");
            PROBE_WORKER.submit(task).get(30,java.util.concurrent.TimeUnit.SECONDS);
        }
        private record GeometryDigest(long vertices,Map<Object,String> materials){}
        private static GeometryDigest digest(RoadMesh mesh)throws Exception{
            if(mesh==null)return new GeometryDigest(0,Map.of());
            var draws=(Object[])field(mesh,"submissions");var hashes=new LinkedHashMap<Object,java.security.MessageDigest>();long vertices=0;
            var vertexId=VertexBuffer.class.getDeclaredField("vertexBufferId");vertexId.setAccessible(true);int original=GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
            try{
                for(var draw:draws){
                    var owner=(VertexBuffer)field(draw,"buffer");var type=field(draw,"type");var format=owner.getFormat();int stride=format.getVertexSize();
                    GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER,vertexId.getInt(owner));int size=GL15.glGetBufferParameteri(GL15.GL_ARRAY_BUFFER,GL15.GL_BUFFER_SIZE);
                    if(size%stride!=0)throw new IllegalStateException("Partial uploaded road vertex");
                    var bytes=MemoryUtil.memAlloc(size);try{
                        GL15.glGetBufferSubData(GL15.GL_ARRAY_BUFFER,0,bytes);var hash=hashes.get(type);
                        if(hash==null){hash=java.security.MessageDigest.getInstance("SHA-256");hashes.put(type,hash);}
                        vertices+=size/stride;
                        for(int at=0;at<size;at+=stride)for(int i=0;i<format.getElements().size();i++){
                            var element=format.getElements().get(i);if(element.getUsage()==VertexFormatElement.Usage.PADDING||element.getUsage()==VertexFormatElement.Usage.UV&&element.getIndex()==2)continue;
                            int start=at+format.getOffset(i);for(int b=0;b<element.getByteSize();b++)hash.update(bytes.get(start+b));
                        }
                    }finally{MemoryUtil.memFree(bytes);}
                }
            }finally{GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER,original);}
            var result=new LinkedHashMap<Object,String>();hashes.forEach((type,hash)->result.put(type,java.util.HexFormat.of().formatHex(hash.digest())));
            return new GeometryDigest(vertices,Map.copyOf(result));
        }
        private static boolean geometryOracle()throws Exception{
            java.lang.reflect.Method immediate;
            try{immediate=CityEditor.Region.class.getDeclaredMethod("buildImmediate",net.minecraft.client.multiplayer.ClientLevel.class,boolean.class,boolean.class);}
            catch(NoSuchMethodException baseline){return false;}
            immediate.setAccessible(true);CityEditor.Region largest=null;GeometryDigest actual=null;
            var visibility=CityEditor.class.getDeclaredField("visibleWorldRegions");visibility.setAccessible(true);
            for(var object:(Collection<?>)visibility.get(null)){
                var region=(CityEditor.Region)object;if(region.mesh==null||region.needsBuild())continue;
                var value=digest(region.mesh);if(actual==null||value.vertices()>actual.vertices()){largest=region;actual=value;}
            }
            if(largest==null||actual.vertices()<=8192)throw new IllegalStateException("Native workload did not exercise a multi-upload region");
            var oracle=new CityEditor.Region();oracle.members.putAll(largest.members);
            try{
                immediate.invoke(oracle,Minecraft.getInstance().level,true,largest.markings!=null);
                var expected=digest(oracle.mesh);
                if(!actual.equals(expected)||!digest(largest.markings).equals(digest(oracle.markings)))throw new IllegalStateException("Worker/partial-upload road vertices differ from the synchronous oracle: async="+actual.vertices()+" sync="+expected.vertices());
                System.out.println("LOADING_GPU_ORACLE_PASS vertices="+actual.vertices()+" material_groups="+actual.materials().size()+" all_nonlight_attributes_equal=true");return true;
            }finally{oracle.close();}
        }
    }
    private static void finish()throws Exception{
        var mc=Minecraft.getInstance();mc.options.keyUp.setDown(false);Files.createDirectories(output());
        if(Boolean.getBoolean("sr.performanceWorldChecks")&&worldChecks==null){
            worldChecks=new java.util.concurrent.CompletableFuture<>();
            var server=mc.getSingleplayerServer();
            server.execute(()->{
                try{
                    var checks=new java.util.concurrent.atomic.AtomicInteger();
                    Fix17InvalidationWorldTests.verify(server.overworld(),new net.minecraft.core.BlockPos(5000,90,5000),(ok,why)->{
                        checks.incrementAndGet();if(!ok)throw new AssertionError(why);
                    });
                    worldChecks.complete(checks.get());
                }catch(Throwable failure){worldChecks.completeExceptionally(failure);}
            });
            enterPhase(8,"terrain-checks");return;
        }
        if(worldChecks!=null)Files.writeString(output().resolve("terrain-checks.txt"),"PASS actual loaded terrain and block edits: "+worldChecks.join()+" assertions\n");
        Files.writeString(output().resolve("frames.csv"),"phase,tick,frame,x,y,z,frame_ms,road_event_ms,loaded_roads,rebuilt_regions,geometry_uploads,geometry_bytes,light_uploads,light_bytes,visible_regions,pending_regions,pending_cold_regions,oldest_pending_frames,region_builds,region_build_ms\n"+String.join("\n",rows)+"\n");
        if(diagnostics())Files.writeString(output().resolve("mesh-diagnostics.csv"),
                "phase,tick,render,region_x,region_z,reason,mesh_rebuilt,paint_rebuilt,members_added,members_removed,members_replaced,geometry_before,geometry_after,stamp_before,stamp_after,surface_relight_supported,markings_relight_supported,exposure_result,mesh_before,mesh_after,frame_geometry_uploads,frame_light_uploads,members_before,members_after\n"+String.join("\n",diagnosticRows)+"\n");
        if(diagnostics())Files.writeString(output().resolve("frame-diagnostics.csv"),
                "phase,tick,render,render_epoch,world_light_revision,region_epoch_changes,region_stamp_changes,geometry_uploads,light_uploads,road_event_ms\n"+String.join("\n",diagnosticFrames)+"\n");
        if(!layoutRows.isEmpty())Files.writeString(output().resolve("vertex-layout.csv"),
                "render,block,layout,road_event_ms,buffers,geometry_uploads,light_uploads\n"+String.join("\n",layoutRows)+"\n");
        Files.writeString(output().resolve("environment.txt"),"renderer="+GL11.glGetString(GL11.GL_RENDERER)+"\nvendor="+GL11.glGetString(GL11.GL_VENDOR)+"\nversion="+GL11.glGetString(GL11.GL_VERSION)+"\nresolution="+mc.getWindow().getWidth()+"x"+mc.getWindow().getHeight()+"\nrender_distance="+mc.options.getEffectiveRenderDistance()+"\nframes="+rows.size()+"\nworldReuse="+reuseWorld()+"\nworldFolder="+EXISTING_WORLD+"\n");
        enterPhase(99,"complete");
        Files.writeString(output().resolve("phases.csv"),"phase,name,utc,epoch_ms,monotonic_ns,elapsed_ns,worldReuse\n"+String.join("\n",phaseRows)+"\n");
        System.out.println("PERFORMANCE_CLIENT_PASS frames="+rows.size()+" output="+output()+" worldReuse="+reuseWorld());mc.stop();
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e)throws Exception{
        if(enabled()&&loadingScenario()){Loading.tick(e);return;}
        if(!enabled()||e.phase!=TickEvent.Phase.END||phase==99)return;
        var mc=Minecraft.getInstance();ticks++;mc.options.pauseOnLostFocus=false;
        if(started==0){started=System.nanoTime();phaseMarker();}
        if(System.nanoTime()-started>420_000_000_000L)throw new IllegalStateException("Performance client timed out, phase="+phase+" ticks="+ticks);
        if(phase==1&&mc.level==null)acceptCopiedWorldWarning();
        if(phase==1&&mc.level==null&&ticks>100&&!startupScreenCaptured)captureStartupScreen();
        if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>30){
            mc.options.enableVsync().set(false);mc.options.framerateLimit().set(260);
            mc.options.renderDistance().set(6);mc.options.simulationDistance().set(5);mc.options.fov().set(70);
            mc.options.hideGui=true;mc.options.setCameraType(CameraType.FIRST_PERSON);
            next("world-start");
            if(reuseWorld())mc.createWorldOpenFlows().loadLevel(mc.screen,EXISTING_WORLD);
            else{
                var cfg=new LevelSettings("SR-Performance-"+UUID.randomUUID(),GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
                mc.createWorldOpenFlows().createFreshLevel(cfg.levelName(),cfg,new WorldOptions(1700,false,false),r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
            }
        }else if(phase==1&&mc.player!=null&&mc.screen==null&&ticks>30){
            var server=mc.getSingleplayerServer();var id=mc.player.getUUID();server.execute(()->{
                var player=server.getPlayerList().getPlayer(id);
                if(reuseWorld())PerformanceWorldFixture.reuse(player);else PerformanceWorldFixture.install(player);
            });next("scene-setup");
        }else if(phase==2&&PerformanceWorldFixture.ready&&mc.player!=null&&mc.player.getX()< -180&&ticks>100){
            if(System.getProperty("sr.performanceScenario","movement").equals("boot")){screenshot("boot");finish();return;}
            if(editorScenario()){openEditor();return;}
            startPosition=mc.player.getX();next("flight-out");mc.options.keyUp.setDown(true);
        }else if(phase==3){
            mc.options.keyUp.setDown(true);mc.player.setYRot(-90);mc.player.setXRot(24);
            if(mc.player.getX()>PerformanceWorldFixture.END_X){mc.options.keyUp.setDown(false);settledQueueFrames=0;next("settle-far");}
        }else if(phase==4&&ticks>65){
            verifySettledQueue("flight end");
            screenshot("flight-far");
            if(System.getProperty("sr.performanceScenario","movement").equals("flight")){finish();return;}
            if(System.getProperty("sr.performanceScenario","movement").equals("layout")){
                CityEditor.clearMeshes();layoutLight=metric("lightUploads");enterPhase(9,"layout-warmup");return;
            }
            startPosition=mc.player.getX();mc.player.setYRot(90);next("flight-back");mc.options.keyUp.setDown(true);
        }else if(phase==5){
            mc.options.keyUp.setDown(true);mc.player.setYRot(90);mc.player.setXRot(24);
            if(mc.player.getX()<64){
                mc.options.keyUp.setDown(false);var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
                server.execute(()->PerformanceWorldFixture.move(server.getPlayerList().getPlayer(id),64,PerformanceWorldFixture.ROAD_Y+.05,-6,false));settledQueueFrames=0;next("settle-walk");
            }
        }else if(phase==6&&ticks>70){
            verifySettledQueue("walking start");
            screenshot("walking-start");startPosition=mc.player.getX();next("walk");mc.options.keyUp.setDown(true);
        }else if(phase==7){
            mc.options.keyUp.setDown(true);mc.player.setYRot(-90);mc.player.setXRot(12);
            if(mc.player.getY()<PerformanceWorldFixture.ROAD_Y-1)throw new IllegalStateException("Walking player fell through road: "+mc.player.position());
            if(mc.player.getX()>startPosition+96){
                mc.options.keyUp.setDown(false);settledQueueFrames=0;enterPhase(11,"settle-final");
            }
        }else if(phase==8&&worldChecks.isDone()){
            finish();
        }else if(phase==9&&ticks>25){
            if(metric("lightUploads")!=layoutLight){CityEditor.clearMeshes();layoutLight=metric("lightUploads");ticks=0;return;}
            captureLayout();enterPhase(10,"layout-compare");
        }else if(phase==10&&layoutComplete){
            applyLayout(false);finish();
        }else if(phase==11&&ticks>30){
            verifySettledQueue("walking end");screenshot("walking-end");finish();
        }else if(phase==12&&ticks>40){
            enterPhase(13,"editor-pan");
        }else if(phase==13){
            if(mc.screen!=editor||!editor.batchStaticRoads())throw new IllegalStateException("Static editor pan changed its render path");
            double x=Math.min(PerformanceWorldFixture.END_X,PerformanceWorldFixture.START_X+ticks*2.0);
            panEditor(x);
            if(x>=PerformanceWorldFixture.END_X){settledQueueFrames=0;enterPhase(14,"editor-settle");}
        }else if(phase==14&&ticks>80){
            verifySettledQueue("editor camera end");
            if(mc.getCameraEntity().getX()-editorFirstX<PerformanceWorldFixture.END_X-PerformanceWorldFixture.START_X-1)
                throw new IllegalStateException("Editor camera did not traverse the complete corridor");
            if(CityEditor.surfaces().size()<3)throw new IllegalStateException("Editor camera subscription did not stream roads");
            screenshot("editor-pan-end");beginEditorPreview();
        }else if(phase==15&&ticks>8){
            createEditorPreview();
        }else if(phase==16&&ticks>8){
            if(editor.draft==null)throw new IllegalStateException("Ordinary preview disappeared after rendering");
            screenshot("editor-ordinary-preview");beginEditorSelection();
        }else if(phase==17&&ticks>8){
            selectEditorRoad();
        }else if(phase==18&&ticks>8){
            var selected=CityEditor.surface(editorSelectedRoad);
            if(selected==null||selected.mesh==null||!selected.checkedSelected||selected.region==null||selected.region.batched)
                throw new IllegalStateException("Selected road was not rendered immediately by the individual path");
            screenshot("editor-selection");
            System.out.println("PERFORMANCE_EDITOR_CHECKS_PASS queue_check="+(cityMetric("pendingRegionBuilds")>=0?"verified":"unavailable")+" ordinary_preview=preserved selection=individual");
            editor.onClose();finish();
        }
        if(phase>=3&&phase<=7&&ticks%100==0&&mc.player!=null)System.out.printf(Locale.ROOT,"PERFORMANCE_PROGRESS phase=%s ticks=%d pos=%.1f,%.1f,%.1f roads=%d%n",phaseName,ticks,mc.player.getX(),mc.player.getY(),mc.player.getZ(),CityEditor.surfaces().size());
        if(phase==13&&ticks%100==0&&mc.getCameraEntity()!=null)System.out.printf(Locale.ROOT,"PERFORMANCE_PROGRESS phase=%s ticks=%d camera=%.1f,%.1f,%.1f roads=%d%n",phaseName,ticks,mc.getCameraEntity().getX(),mc.getCameraEntity().getY(),mc.getCameraEntity().getZ(),CityEditor.surfaces().size());
    }
}
