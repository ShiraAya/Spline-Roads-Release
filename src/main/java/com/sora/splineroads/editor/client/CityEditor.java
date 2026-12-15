package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.GraphStorage;
import com.sora.splineroads.editor.StreetDecorStore;
import com.sora.splineroads.editor.ContinuousCollision;
import com.sora.splineroads.editor.SpatialRoads;
import com.sora.splineroads.graph.*;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.*;
import net.minecraft.client.*;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.*;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class CityEditor {
    public static boolean shaderPackActive(){return RoadMesh.shaderPackActive();}
    private static final class LayerOverlay extends RenderStateShard {
        static final RenderType TYPE=RenderType.create("splineroads_layer_overlay",com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_COLOR,
            com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS,32768,false,true,RenderType.CompositeState.builder()
                .setShaderState(POSITION_COLOR_SHADER).setTransparencyState(TRANSLUCENT_TRANSPARENCY).setDepthTestState(NO_DEPTH_TEST)
                .setCullState(NO_CULL).setWriteMaskState(COLOR_WRITE).createCompositeState(false));
        static final RenderType GHOST=RenderType.create("splineroads_fixture_ghost",com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_COLOR,
            com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS,32768,false,true,RenderType.CompositeState.builder()
                .setShaderState(POSITION_COLOR_SHADER).setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                .setCullState(NO_CULL).setWriteMaskState(COLOR_WRITE).createCompositeState(false));
        static final RenderType OCCLUDED_PREVIEW=RenderType.create("splineroads_occluded_preview",com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_COLOR,
            com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS,32768,false,true,RenderType.CompositeState.builder()
                .setShaderState(POSITION_COLOR_SHADER).setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                .setDepthTestState(new DepthTestStateShard(">",org.lwjgl.opengl.GL11.GL_GREATER))
                .setCullState(NO_CULL).setWriteMaskState(COLOR_WRITE).createCompositeState(false));
        private LayerOverlay(){super("splineroads_layers",()->{},()->{});}
    }
    static final KeyMapping OPEN = new KeyMapping("key.splineroads.editor", GLFW.GLFW_KEY_P,"key.categories.splineroads");
    private static final ResourceLocation ASPHALT = new ResourceLocation("splineroads","textures/road/asphalt.png");
    private static final class RenderMaterials {
        static final RenderType STONE_WALL=RenderType.entitySolid(new ResourceLocation("minecraft","textures/block/smooth_stone.png"));
        static void initialize(){}
    }
    static final ResourceLocation WHITE = new ResourceLocation("splineroads","textures/road/white.png");
    record PreviewGeometry(RoadRibbon ribbon,JunctionSurface mouth,List<RoadPaint.Strip> paint,
                           List<SlowCrossings.Mark> crossings,List<RoadFixtures.Part> fixtures){}
    record RenderRoad(SpatialRoads.ClientRoad road,List<BoundaryMesh.Face> boundary){}
    record MaterialKey(String material,Point3 position){}
    private static final ThreadLocal<Map<MaterialKey,Appearance>> backgroundAppearances=new ThreadLocal<>();
    static void backgroundAppearances(Map<MaterialKey,Appearance> values){if(values==null)backgroundAppearances.remove();else backgroundAppearances.set(values);}
    static RenderRoad captureRoad(Surface surface,net.minecraft.client.multiplayer.ClientLevel level){
        long started=System.nanoTime();var boundary=ContinuousCollision.boundary(level,surface.segment().edge().id());
        long elapsed=System.nanoTime()-started;boundaryCaptureNanos+=elapsed;boundaryCaptureMaxNanos=Math.max(boundaryCaptureMaxNanos,elapsed);
        return new RenderRoad(surface.streamedRoad(),boundary);
    }
    static List<MaterialKey> materialKeys(List<RenderRoad> roads,java.util.function.BooleanSupplier cancelled){
        var result=new LinkedHashSet<MaterialKey>();
        for(var input:roads){
            if(cancelled.getAsBoolean())throw new java.util.concurrent.CancellationException();
            var road=input.road();var segment=road.segment();var edge=segment.edge();var form=edge.surfaceForm();
            var materials=new HashSet<String>();
            if(form!=null&&(form.classic()||!form.faces().isEmpty())){
                for(var face:form.faces()){
                    if(RoadPaint.savedPaint(face))continue;
                    String id=RoadForm.displayMaterial(face);
                    if(id.isEmpty())id=face.layer()==RoadForm.Layer.DECK?"splineroads:road/asphalt":"minecraft:smooth_stone";
                    if(materials.add(id))result.add(new MaterialKey(id,segment.start().position()));
                }
            }else if(road.surface()!=null){
                for(var quad:road.surface().quads())if(quad.layer()!=JunctionFaces.Layer.PAINT&&!quad.material().isEmpty()&&materials.add(quad.material()))
                    result.add(new MaterialKey(quad.material(),quad.a()));
            }else{
                var path=road.path();var profile=edge.profile();var stations=renderStations(path,profile,edge.excavation().spans().stream().anyMatch(RoadCut.Span::roof));
                for(var cut:road.paving())if(materials.add(cut.paving()))result.add(new MaterialKey(cut.paving(),stations.get(0).center()));
                double from=-profile.width()/2;
                for(var band:profile.bands()){
                    double at=from+band.width()/2;from+=band.width();
                    for(int i=1;i<stations.size();i++){
                        String id=path.surfaceMaterial(band,(stations.get(i-1).length()+stations.get(i).length())/2,at);
                        if(materials.add(id))result.add(new MaterialKey(id,stations.get(0).center()));
                    }
                }
            }
            materials.clear();
            for(var face:input.boundary())if(materials.add(face.material()))result.add(new MaterialKey(face.material(),face.a()));
        }
        return List.copyOf(result);
    }
    static Appearance resolveMaterial(MaterialKey key){return appearance(key.material(),key.position());}
    static Map<ResourceLocation,RenderType> materialTypes(Collection<Appearance> materials){
        RenderMaterials.initialize();
        var result=new HashMap<ResourceLocation,RenderType>();
        result.put(ASPHALT,RoadMesh.cutout(ASPHALT));result.put(WHITE,RoadMesh.cutout(WHITE));
        for(var texture:MATERIALS.values())result.put(texture,RoadMesh.cutout(texture));
        for(var material:materials)result.put(material.texture(),RoadMesh.cutout(material.texture()));
        return Map.copyOf(result);
    }
    static void emitRoad(RenderRoad input,RoadMesh surface,RoadMesh paint){
        var road=input.road();var s=new Surface(road.segment(),road.full(),0);s.prepared(road);
        var mouth=road.surface()==null?null:new JunctionSurface(road.surface());
        if(surface!=null)staticGeometry(surface.local,surface,s,road.path(),mouth,false,false,List.of(),road.crossings(),input.boundary(),road.fixtures(),0xf8f8f4);
        if(paint!=null)drawRoadDetail(paint.local,paint,s,mouth,road.paint(),road.path());
    }
    static final class Surface {
        private final RoadGraph.Segment segment;
        private final RoadRibbon ribbon;
        private final long version;
        final net.minecraft.world.phys.AABB bounds;
        RoadMesh mesh;long checkedEpoch;boolean checkedSelected,checkedPaint;
        boolean previewComplete;
        PavementLighting.Samples previewLighting;
        net.minecraft.world.phys.Vec3 previewLightingShift=net.minecraft.world.phys.Vec3.ZERO;
        Region region;
        final List<TrafficSignals.Head> signals;
        List<SignalMesh.Installed> signalMeshes=List.of();
        final List<Gantries.Inscription> signs;
        final List<Gantries.Face> speedSymbols;
        final double paintResolution;
        final double minRoadY,maxRoadY;
        final List<List<Point3>> taperGuides;
        private RoadRibbon painted;
        private RailCrossings.Approaches approaches;
        private long approachStamp=Long.MIN_VALUE;
        private List<RoadPaint.Strip> markings=List.of();
        private RoadRibbon mouthRibbon;
        private Map<Integer,List<RoadEnvelope.Deck>> mouthMasks;
        private List<RoadEnvelope.Deck> opening,goreMasks;
        private JunctionSurface mouth;
        private List<RoadPaint.Strip> mouthMarkings;
        private List<RoadFixtures.Part> previewParts;
        private SpatialRoads.ClientRoad streamed;
        private Map<Integer,List<RoadEnvelope.Deck>> nativeMasks=Map.of(),nativeFacesSource;
        private List<RoadForm.Face> nativeFaces;
        SpatialRoads.ClientRoad streamedRoad(){return streamed;}
        void prepared(SpatialRoads.ClientRoad road){
            streamed=road;painted=road.path();markings=road.paint();approaches=road.approaches();
            nativeMasks=road.lanes();
            preparedFaces=road.surface();preparedMouth=preparedFaces==null?null:new JunctionSurface(preparedFaces);
            if(!signals.isEmpty())signalMeshes=signals.stream().map(SignalMesh.Installed::new).toList();
        }
        List<RoadFixtures.Part> previewParts(){if(previewParts==null)previewParts=RoadFixtures.generate(segment,ribbon);return previewParts;}
        private SpatialRoads interchangeIndex;
        private PreviewGeometry interchangeGeometry;
        PreviewGeometry interchangeGeometry(SpatialRoads index){
            if(interchangeIndex!=index){
                UUID id=segment.edge().id();var path=index.ribbon(id);
                var paint=RoadPaint.strips(segment,ribbon,path);
                var masks=index.laneMasks(id);var open=index.mouthPaint(id);var closed=index.goreMasks(id);
                nativeMasks=masks;
                var mouth=masks.isEmpty()&&open.isEmpty()&&closed.isEmpty()?null:new JunctionSurface(path,segment.edge().profile(),paint,masks,open,closed);
                interchangeGeometry=new PreviewGeometry(path,mouth,paint,index.slowCrossings(id),index.fixtures(id));
                interchangeIndex=index;
            }
            return interchangeGeometry;
        }
        private JunctionFaces preparedFaces;
        private JunctionSurface preparedMouth;
        JunctionSurface liveMouth(net.minecraft.world.level.Level level,UUID id,RoadRibbon path){
            nativeMasks=ContinuousCollision.laneMasks(level,id);
            if(!ContinuousCollision.derivedClient(level,id))return mouth(path,ContinuousCollision.laneMasks(level,id),ContinuousCollision.mouthPaint(level,id),ContinuousCollision.goreMasks(level,id));
            var ready=ContinuousCollision.preparedSurface(level,id);
            if(ready==null)return null;
            if(preparedFaces!=ready){preparedFaces=ready;preparedMouth=new JunctionSurface(ready);}
            return preparedMouth;
        }
        JunctionSurface mouth(RoadRibbon path,Map<Integer,List<RoadEnvelope.Deck>> masks,List<RoadEnvelope.Deck> open,List<RoadEnvelope.Deck> closed){
            nativeMasks=masks;
            if(masks.isEmpty()&&open.isEmpty()&&closed.isEmpty())return null;
            var ink=markings(path);
            if(mouthRibbon!=path||mouthMasks!=masks||opening!=open||goreMasks!=closed||mouthMarkings!=ink){
                mouth=new JunctionSurface(path,segment.edge().profile(),ink,masks,open,closed);mouthMarkings=ink;
                mouthRibbon=path;mouthMasks=masks;opening=open;goreMasks=closed;
            }
            return mouth;
        }
        List<RoadForm.Face> nativeFaces(){
            if(nativeFacesSource!=nativeMasks){
                var form=segment.edge().surfaceForm();
                nativeFaces=LaneTransfers.formFaces(form,segment.start().position(),nativeMasks.values().stream().flatMap(Collection::stream).toList());
                nativeFacesSource=nativeMasks;
            }
            return nativeFaces;
        }
        Surface(RoadGraph.Segment segment,RoadRibbon ribbon,long version){
            this.segment=segment;this.ribbon=ribbon;this.version=version;signals=TrafficSignals.heads(segment,ribbon);var e=segment.edge();var labels=new ArrayList<>(TollFurniture.build(segment,ribbon).signs());var symbols=new ArrayList<Gantries.Face>();
            for(var g:e.gantries()){labels.addAll(Gantries.inscriptions(g,ribbon,e.profile()));symbols.addAll(Gantries.symbols(g,ribbon,e.profile()));}
            signs=List.copyOf(labels);speedSymbols=List.copyOf(symbols);var p=ribbon.stations().get(0).center();
            var box=new net.minecraft.world.phys.AABB(p.x(),p.y(),p.z(),p.x(),p.y(),p.z());
            for(var s:ribbon.stations()){var q=s.center();box=box.minmax(new net.minecraft.world.phys.AABB(q.x(),q.y(),q.z(),q.x(),q.y(),q.z()));}
            minRoadY=box.minY-e.cycleSpans().stream().mapToDouble(CycleUnderpass.Span::drop).max().orElse(0)+e.profile().bands().stream().mapToDouble(CrossSection.Band::height).min().orElse(0);
            maxRoadY=box.maxY+e.profile().bands().stream().mapToDouble(CrossSection.Band::height).max().orElse(0);
            double horizontal=e.profile().width()*ribbon.stations().stream().mapToDouble(RoadRibbon.Station::widthScale).max().orElse(1)/2+Math.max(2,Math.max(e.leftBoundary().maximumReach(),e.rightBoundary().maximumReach()))+1;
            double vertical=e.profile().bands().stream().mapToDouble(b->Math.abs(b.height())).max().orElse(0)+Math.max(e.leftBoundary().maximumHeight(),e.rightBoundary().maximumHeight())+2;
            if(e.profile().bands().stream().anyMatch(b->b.planting()!=CrossSection.Planting.NONE)){
                vertical=Math.max(vertical,13);horizontal=Math.max(horizontal,e.profile().width()/2+5);
            }
            if(e.structure()==RoadGraph.Structure.ELEVATED&&e.profile().bridge().type()!=BridgeDesign.Type.STANDARD){
                vertical=Math.max(vertical,Math.max(32,e.profile().bridge().span()*.22+4));horizontal+=5;
            }
            for(var span:e.cycleSpans())vertical=Math.max(vertical,span.drop()+2);
            if(!e.streetLights().isEmpty())vertical=Math.max(vertical,10);
            if(!e.rail().sources().isEmpty())vertical=Math.max(vertical,e.rail().fittings().wireHeight()+1);
            for(var g:e.gantries()){
                vertical=Math.max(vertical,g.clearance()+4);
                if(g.post()!=null)for(var face:g.post().pavement())for(var p0:List.of(face.a(),face.b(),face.c())){
                    var p1=FacilityTransform.around(g.anchor().add(p0),g.anchor(),g.pose().rotation(),g.pose().offset());
                    box=box.minmax(new net.minecraft.world.phys.AABB(p1.x(),p1.y()-RoadEnvelope.THICKNESS,p1.z(),p1.x(),p1.y(),p1.z()));
                }
                if(!g.pose().equals(FacilityTransform.Pose.IDENTITY)||!g.kind().available()&&g.post()!=null){
                    var foot=Gantries.foot(g,ribbon);double reach=Math.max(e.profile().width()/2+3,g.routes().size()*2.4);
                    box=box.minmax(new net.minecraft.world.phys.AABB(foot.x()-reach,foot.y(),foot.z()-reach,foot.x()+reach,foot.y()+g.clearance()+5,foot.z()+reach));
                }
            }
            if(e.toll()!=null){vertical=Math.max(vertical,e.toll().config().height()+3);horizontal=Math.max(horizontal,e.toll().config().section(TollStation.Zone.CORE).width()/2+3);}
            for(var head:signals){
                var p0=head.origin();var foot=head.pole().a();
                box=box.minmax(new net.minecraft.world.phys.AABB(p0.x(),p0.y()+2,p0.z(),foot.x(),foot.y(),foot.z()));
            }
            var envelope=box.inflate(horizontal,vertical,horizontal);
            bounds=e.surfaceForm()==null?envelope:formedBounds(envelope,segment,ribbon);
            paintResolution=2*e.profile().markings().values().stream().mapToDouble(RoadPaint.Style::width).reduce(.15,Math::max);
            taperGuides=e.tapers().stream().map(t->LaneTapers.guide(ribbon,e.profile(),t)).filter(t->!t.isEmpty()).toList();
        }
        private static net.minecraft.world.phys.AABB formedBounds(net.minecraft.world.phys.AABB envelope,
                                                                  RoadGraph.Segment segment, RoadRibbon ribbon) {
            var extent=new FormExtent(envelope);
            var origin=segment.start().position();
            // Saved intersections may put the entire junction deck on a short turn connector.
            for (var face:segment.edge().surfaceForm().faces()) {
                extent.includeFacePoint(origin,face.a());
                extent.includeFacePoint(origin,face.b());
                extent.includeFacePoint(origin,face.c());
            }
            double half=segment.edge().profile().width()/2;
            for (var station:ribbon.stations()) {
                var left=station.at(-half);
                var right=station.at(half);
                extent.include(left.x(),left.y(),left.z());
                extent.include(right.x(),right.y(),right.z());
            }
            return new net.minecraft.world.phys.AABB(extent.minX,extent.minY,extent.minZ,
                    extent.maxX,extent.maxY+RoadPaint.SURFACE_LIFT,extent.maxZ);
        }
        private static final class FormExtent {
            double minX,minY,minZ,maxX,maxY,maxZ;
            FormExtent(net.minecraft.world.phys.AABB box) {
                minX=box.minX;minY=box.minY;minZ=box.minZ;
                maxX=box.maxX;maxY=box.maxY;maxZ=box.maxZ;
            }
            void includeFacePoint(Point3 origin, Point3 local) {
                include(origin.x()+local.x(),origin.y()+local.y(),origin.z()+local.z());
            }
            void include(double x,double y,double z) {
                minX=Math.min(minX,x);minY=Math.min(minY,y);minZ=Math.min(minZ,z);
                maxX=Math.max(maxX,x);maxY=Math.max(maxY,y);maxZ=Math.max(maxZ,z);
            }
        }
        RoadGraph.Segment segment(){return segment;} RoadRibbon ribbon(){return ribbon;} long version(){return version;}
        List<RoadPaint.Strip> markings(RoadRibbon clipped){
            if(streamed!=null&&streamed.path()==clipped)return streamed.paint();
            var level=Minecraft.getInstance().level;
            boolean installed=level!=null&&visible.get(segment.edge().id())==this;
            long stamp=installed?ContinuousCollision.railApproachVersion(level,segment.edge().alignment()):0;
            if(painted!=clipped||approachStamp!=stamp){
                painted=clipped;approachStamp=stamp;
                approaches=installed&&stamp!=0?ContinuousCollision.railApproaches(level,segment,clipped):RailCrossings.Approaches.local(segment,clipped);
                markings=RoadPaint.strips(segment,ribbon,clipped,approaches.windows());
            }
            return markings;
        }
    }
    /** Ordinary world rendering batches nearby static roads into one buffer per material. */
    static final class Region {
        final Map<UUID,Surface> members;
        Region previous;
        RegionWork work;
        net.minecraft.world.phys.AABB bounds;
        RoadMesh mesh,markings;
        long epoch,stamp,geometryStamp;
        PavementLighting.Samples lighting,paintLighting;
        PavementExposure.Samples exposure;
        double resolution=Double.POSITIVE_INFINITY;
        boolean batched,refreshPending,drawPaint;
        long buildQueuedAt,buildAttemptFrame;
        long lastVisibleFrame,lastWarmFrame;
        double viewDistanceSquared;
        Region(){members=new LinkedHashMap<>();}
        Region(Map<UUID,Surface> values){
            members=Map.copyOf(values);
            for(var surface:members.values()){
                bounds=bounds==null?surface.bounds:bounds.minmax(surface.bounds);
                resolution=Math.min(resolution,surface.paintResolution);
            }
        }
        boolean canBatch(java.util.function.Predicate<UUID> changed){
            if(changed==null)return true;
            for(var id:members.keySet())if(changed.test(id))return false;
            return true;
        }
        void close(){
            cancelWork();
            if(mesh!=null){mesh.close();mesh=null;}
            if(markings!=null){markings.close();markings=null;}
            if(lighting!=null)lighting.close();lighting=null;
            if(paintLighting!=null)paintLighting.close();paintLighting=null;
            if(exposure!=null)exposure.close();exposure=null;
            refreshPending=false;buildQueuedAt=buildAttemptFrame=0;
            if(previous!=null){retiredRegions.add(List.of(previous).iterator());previous=null;}
        }
        void cancelWork(){buildingRegions.remove(this);if(work!=null){work.cancel();retiredWorks.add(work);work=null;}}
        void update(){
            long waiting=buildQueuedAt,attempted=buildAttemptFrame;
            close();buildQueuedAt=members.isEmpty()?0:waiting;buildAttemptFrame=members.isEmpty()?0:attempted;bounds=null;resolution=Double.POSITIVE_INFINITY;
            for(var s:members.values()){
                bounds=bounds==null?s.bounds:bounds.minmax(s.bounds);
                resolution=Math.min(resolution,s.paintResolution);
            }
            regionVisibility.invalidate();
        }
        void queue(net.minecraft.client.multiplayer.ClientLevel level,long current,boolean includePaint,Matrix4f view,
                   net.minecraft.world.phys.Vec3 eye,RoadMesh.Batches draws){
            long deadline=System.nanoTime()+2_000_000L;
            lastVisibleFrame=worldBuildFrame;
            prepare(level,current,includePaint,worldBuildFrame,deadline);
            if(needsBuild())build(level,deadline);
            draw(view,eye,draws);
        }
        void prepare(net.minecraft.client.multiplayer.ClientLevel level,long current,boolean includePaint,long frame,long deadline){
            drawPaint=includePaint;
            if(epoch!=current||mesh==null){
                long latest=0;for(var id:members.keySet())latest=Math.max(latest,ContinuousCollision.renderStamp(level,id));
                if(mesh==null||latest!=stamp){
                    long geometry=0;for(var id:members.keySet())geometry=Math.max(geometry,ContinuousCollision.renderGeometryStamp(level,id));
                    if(mesh!=null){
                        if(geometry!=geometryStamp||exposure!=null&&!exposure.unchanged(level))refreshPending=true;
                    }
                    if(work!=null&&work.revision!=geometry)cancelWork();
                    geometryStamp=geometry;stamp=latest;
                }
                boolean complete=true;
                if(mesh!=null&&!refreshPending){
                    var refreshed=lighting.refresh(level,deadline,256);var changed=refreshed.changed();complete=refreshed.complete();
                    if(!changed.isEmpty()&&(!mesh.relight(changed)||markings!=null&&paintLighting==null&&!markings.relight(changed)))refreshPending=true;
                    if(paintLighting!=null&&System.nanoTime()<deadline){
                        var painted=paintLighting.refresh(level,deadline,256);var paintChanges=painted.changed();complete&=painted.complete();
                        if(!paintChanges.isEmpty()&&markings!=null&&!markings.relight(paintChanges))refreshPending=true;
                    }else if(paintLighting!=null&&paintLighting.dirty())complete=false;
                }
                if(complete||refreshPending)epoch=current;
            }
            if(needsBuild()||epoch!=current){if(buildQueuedAt==0)buildQueuedAt=Math.max(1,frame);}
            else buildQueuedAt=0;
        }
        boolean needsBuild(){return mesh==null||refreshPending||drawPaint&&markings==null;}
        void build(net.minecraft.client.multiplayer.ClientLevel level){build(level,System.nanoTime()+2_000_000L);}
        void build(net.minecraft.client.multiplayer.ClientLevel level,long deadline){
            boolean surfaceNeeded=mesh==null||refreshPending;
            boolean markingsNeeded=surfaceNeeded?(drawPaint||markings!=null):drawPaint&&markings==null;
            if(RoadMesh.supportsBackground()&&members.values().stream().allMatch(surface->surface.streamedRoad()!=null)){
                if(work==null){work=new RegionWork(members.values(),geometryStamp,surfaceNeeded,markingsNeeded,lighting);buildingRegions.add(this);}
                if(!work.advance(level,deadline))return;
                var replacement=work.take();
                if(work.surfaceNeeded){
                    if(mesh!=null)mesh.close();if(lighting!=null)lighting.close();if(exposure!=null)exposure.close();
                    if(paintLighting!=null)paintLighting.close();paintLighting=null;
                    mesh=replacement.surface();lighting=work.lighting;exposure=work.exposure;
                }
                if(work.paintNeeded){
                    if(markings!=null)markings.close();markings=replacement.paint();
                    if(!work.surfaceNeeded){if(paintLighting!=null)paintLighting.close();paintLighting=work.lighting;}
                }
                work=null;buildingRegions.remove(this);refreshPending=false;buildQueuedAt=0;epoch=stamp=Long.MIN_VALUE;
                if(previous!=null){retiredRegions.add(List.of(previous).iterator());previous=null;}
                return;
            }
            buildImmediate(level,surfaceNeeded,markingsNeeded);
        }
        /** Kept for shader/DH formats and the native exact-geometry oracle. */
        private void buildImmediate(net.minecraft.client.multiplayer.ClientLevel level,boolean surfaceNeeded,boolean markingsNeeded){
            if(surfaceNeeded||markingsNeeded){
                var origin=members.values().iterator().next().ribbon().stations().get(0).center();
                var nextMesh=surfaceNeeded?new RoadMesh(origin):mesh;
                var nextMarkings=markingsNeeded?new RoadMesh(origin):markings;
                var nextLighting=surfaceNeeded?new PavementLighting.Samples():lighting;
                var nextExposure=surfaceNeeded?new PavementExposure.Samples():exposure;
                PavementLighting.capture(nextLighting);PavementExposure.capture(nextExposure);
                try{
                    for(var entry:members.entrySet()){
                        var id=entry.getKey();var s=entry.getValue();var path=ContinuousCollision.ribbon(level,id);if(path==null)continue;
                        var mouth=s.liveMouth(level,id,path);
                        if(surfaceNeeded)staticGeometry(nextMesh.local,nextMesh,s,path,mouth,false,false,List.of(),ContinuousCollision.slowCrossings(level,id),
                                ContinuousCollision.boundary(level,id),ContinuousCollision.fixtures(level,id),0xf8f8f4);
                        if(markingsNeeded)drawRoadDetail(nextMarkings.local,nextMarkings,s,mouth,s.markings(path),path);
                    }
                    if(surfaceNeeded)nextMesh.upload();
                    if(markingsNeeded)nextMarkings.upload();
                }catch(RuntimeException ex){
                    if(surfaceNeeded){nextMesh.close();nextLighting.close();nextExposure.close();}
                    if(markingsNeeded)nextMarkings.close();
                    throw ex;
                }
                finally{PavementLighting.capture(null);PavementExposure.capture(null);}
                // Keep the previous complete geometry until every replacement upload
                // succeeds. Membership edits use update()/close() and cannot reuse it.
                if(surfaceNeeded){
                    if(mesh!=null)mesh.close();if(lighting!=null)lighting.close();if(exposure!=null)exposure.close();
                    if(paintLighting!=null)paintLighting.close();paintLighting=null;
                    mesh=nextMesh;lighting=nextLighting;exposure=nextExposure;
                }
                if(markingsNeeded){if(markings!=null)markings.close();markings=nextMarkings;}
            }
            refreshPending=false;buildQueuedAt=0;
            if(previous!=null){retiredRegions.add(List.of(previous).iterator());previous=null;}
        }
        void draw(Matrix4f view,net.minecraft.world.phys.Vec3 eye,RoadMesh.Batches draws){
            if(mesh==null&&previous!=null){
                var ready=previous;while(ready.mesh==null&&ready.previous!=null)ready=ready.previous;
                if(ready.mesh!=null)ready.mesh.queue(draws,view,eye);
                if(drawPaint&&ready.markings!=null)ready.markings.queue(draws,view,eye);
                return;
            }
            if(mesh!=null)mesh.queue(draws,view,eye);
            if(drawPaint&&markings!=null)markings.queue(draws,view,eye);
        }
    }
    private static Map<Long,Region> regions=Map.of();
    private static List<Region> nearbyInterchanges=List.of();
    private static StaticVisibilityIndex<Region> regionVisibility=new StaticVisibilityIndex<>();
    private static final List<Region> visibleWorldRegions=new ArrayList<>(),pendingWorldRegions=new ArrayList<>();
    private static final Set<Region> buildingRegions=Collections.newSetFromMap(new IdentityHashMap<>());
    private static final RegionBuildBudget worldBuildBudget=new RegionBuildBudget();
    private static long worldBuildFrame;
    // Runtime gates observe queue completion without logging from the renderer.
    static int visibleRegionCount,pendingRegionBuilds,pendingColdRegionBuilds,regionBuildsThisFrame;
    static long oldestPendingRegionFrames,regionBuildNanos;
    private static void queueWorldRegions(net.minecraft.client.multiplayer.ClientLevel level,long epoch,double pixelScale,
                                         net.minecraft.client.renderer.culling.Frustum frustum,Matrix4f view,
                                         net.minecraft.world.phys.Vec3 eye,RoadMesh.Batches draws){
        worldBuildBudget.begin();visibleWorldRegions.clear();pendingWorldRegions.clear();
        regionVisibility.visit(regions.values(),region->region.bounds,frustum::isVisible,region->{visibleWorldRegions.add(region);return 0;});
        for(var region:visibleWorldRegions){
            region.viewDistanceSquared=region.bounds.distanceToSqr(eye);
            region.lastVisibleFrame=worldBuildFrame;
            region.drawPaint=region.viewDistanceSquared*pixelScale<=region.resolution*region.resolution;
            if(region.epoch!=epoch||region.needsBuild()){
                if(region.buildQueuedAt==0)region.buildQueuedAt=worldBuildFrame;
                pendingWorldRegions.add(region);
            }
        }
        // Release existing native buffers before assigning more capture work.
        // Keep every eighth pass in ordinary FIFO order even under constant load.
        boolean drainFirst=worldBuildFrame%RegionBuildBudget.PRIORITY_WAIT_FRAMES!=0;
        pendingWorldRegions.sort((a,b)->{
            if(drainFirst){
                boolean left=a.work!=null&&a.work.ownsUploadSlot(),right=b.work!=null&&b.work.ownsUploadSlot();
                if(left!=right)return left?-1:1;
            }
            return RegionBuildBudget.compare(worldBuildFrame,a.buildQueuedAt,a.buildAttemptFrame,a.viewDistanceSquared,
                    b.buildQueuedAt,b.buildAttemptFrame,b.viewDistanceSquared);
        });
        for(var region:pendingWorldRegions){
            if(region.work!=null&&region.work.interchange&&region.needsBuild()&&!region.work.readyToResume())continue;
            if(!worldBuildBudget.advance(()->{
                region.buildAttemptFrame=worldBuildFrame;
                region.prepare(level,epoch,region.drawPaint,worldBuildFrame,worldBuildBudget.deadline());
                if(region.needsBuild())region.build(level,worldBuildBudget.deadline());
            }))break;
        }
        // On a returning interchange the two buffer slots used to stall behind
        // one 512-sample upload step per rendered frame, wasting the remaining
        // allowance. Give every visible job its normal pass first. Then rotate
        // through ready steps under the SAME deadline until all are waiting.
        boolean progress=true;
        while(progress&&System.nanoTime()<worldBuildBudget.deadline()){
            progress=false;
            for(var region:pendingWorldRegions){
                if(region.work==null||region.buildAttemptFrame!=worldBuildFrame||!region.needsBuild()||!region.work.readyToResume())continue;
                if(!worldBuildBudget.admit())break;
                region.build(level,worldBuildBudget.deadline());progress=true;
            }
        }
        warmSubscribedInterchange(level,epoch,pixelScale,eye);
        visibleRegionCount=visibleWorldRegions.size();pendingRegionBuilds=pendingColdRegionBuilds=0;oldestPendingRegionFrames=0;
        regionBuildsThisFrame=worldBuildBudget.builds();regionBuildNanos=worldBuildBudget.elapsed();
        for(var region:visibleWorldRegions){
            if(region.needsBuild()||region.epoch!=epoch){
                pendingRegionBuilds++;if(region.mesh==null)pendingColdRegionBuilds++;
                oldestPendingRegionFrames=Math.max(oldestPendingRegionFrames,worldBuildFrame-region.buildQueuedAt);
            }
            region.draw(view,eye,draws);
        }
    }
    /** A camera turn should not restart an entire cloverleaf. Spend only spare
     * time on one already subscribed, in-range region outside the frustum. No
     * extra draw, chunk request, worker or buffer slot is introduced. */
    private static void warmSubscribedInterchange(net.minecraft.client.multiplayer.ClientLevel level,long epoch,
                                                   double pixelScale,net.minecraft.world.phys.Vec3 eye){
        long deadline=worldBuildBudget.deadline();
        if(nearbyInterchanges.isEmpty()||System.nanoTime()>=deadline||!RoadMesh.supportsBackground())return;
        double range=16.0*Minecraft.getInstance().options.getEffectiveRenderDistance();
        Region next=null;double best=range*range;
        for(var candidate:nearbyInterchanges){
            if(System.nanoTime()>=deadline)return;
            if(candidate.lastVisibleFrame==worldBuildFrame||candidate.mesh!=null)continue;
            double distance=candidate.bounds.distanceToSqr(eye);
            if(distance>range*range)continue;
            if(candidate.work!=null){next=candidate;best=distance;break;}
            if(distance<=best){next=candidate;best=distance;}
        }
        if(next==null)return;
        next.lastWarmFrame=worldBuildFrame;
        if(next.work!=null&&!next.work.readyToResume())return;
        // No guaranteed over-budget first step for speculative work.
        if(System.nanoTime()+1_000_000L>=deadline||!worldBuildBudget.admit())return;
        next.prepare(level,epoch,best*pixelScale<=next.resolution*next.resolution,worldBuildFrame,deadline);
        while(next.needsBuild()&&System.nanoTime()<deadline){
            next.build(level,deadline);
            if(next.work==null||!next.work.readyToResume()||!worldBuildBudget.admit())break;
        }
    }
    private static Set<Surface> dynamicSurfaces=Set.of();
    static long regionKey(Surface s){var p=s.segment().start().position();return net.minecraft.world.level.ChunkPos.asLong(net.minecraft.util.Mth.floor(p.x())>>6,net.minecraft.util.Mth.floor(p.z())>>6);}
    private static final class HubMesh {
        final RoadJunctions.Hub hub;
        final net.minecraft.world.phys.AABB bounds;
        RoadMesh mesh;
        long stamp,epoch;
        HubMesh(RoadJunctions.Hub hub){
            this.hub=hub;
            var pos=hub.node().position();double radius=0;
            for(var arm:hub.cuts().entrySet()){
                var s=surface(arm.getKey());radius=Math.max(radius,arm.getValue()+(s==null?0:s.segment().edge().profile().width()));
            }
            var box=new net.minecraft.world.phys.AABB(pos.x(),pos.y(),pos.z(),pos.x(),pos.y(),pos.z()).inflate(radius+35);
            for(var sign:hub.furniture()){
                var foot=sign.foot();
                box=box.minmax(new net.minecraft.world.phys.AABB(foot.x()-5,foot.y()-1,foot.z()-5,foot.x()+5,foot.y()+9,foot.z()+5));
            }
            bounds=box;
        }
        void close(){if(mesh!=null){mesh.close();mesh=null;}}
    }
    private static boolean checkRemovedHubs;
    private static final Map<UUID,HubMesh> hubMeshes=new HashMap<>();
    private static final StaticVisibilityIndex<HubMesh> hubVisibility=new StaticVisibilityIndex<>();
    private static void clearHubs(){
        for(var h:hubMeshes.values())h.close();hubMeshes.clear();
        hubVisibility.clear();checkRemovedHubs=true;
    }
    private static void updateHubs(net.minecraft.world.level.Level level){
        if(!checkRemovedHubs)return;
        hubMeshes.entrySet().removeIf(entry->{
            if(ContinuousCollision.hub(level,entry.getKey())==entry.getValue().hub)return false;
            entry.getValue().close();return true;
        });
        for(var hub:ContinuousCollision.hubs(level))hubMeshes.computeIfAbsent(hub.node().id(),key->new HubMesh(hub));
        hubVisibility.invalidate();checkRemovedHubs=false;
    }
    private static Map<UUID,Surface> visible = Map.of();
    private static RoadStream roadStream=new RoadStream();
    private static final Deque<java.util.Iterator<Surface>> retiredSurfaces=new ArrayDeque<>();
    private static final Deque<java.util.Iterator<Region>> retiredRegions=new ArrayDeque<>();
    private static final Deque<java.util.Iterator<Region>> replacedRegions=new ArrayDeque<>();
    private static final Deque<RegionWork> retiredWorks=new ArrayDeque<>();
    static long streamMainNanos,streamMainMaxNanos,streamWorkerNanos,streamPublishedRoads,streamPublishedBatches,streamCancelled;
    static long boundaryCaptureNanos,boundaryCaptureMaxNanos,regionWorkerNanos,regionUploadNanos,regionUploadMaxNanos;
    static int streamPending;
    private static void drainRetired(long deadline){
        int count=0;
        while(!replacedRegions.isEmpty()&&(count==0||System.nanoTime()<deadline)){
            var batch=replacedRegions.peek();if(!batch.hasNext()){replacedRegions.remove();continue;}
            var replacement=batch.next();var previous=replacement.previous;
            for(var surface:replacement.members.values())surface.region=replacement;
            while(previous!=null&&previous.mesh==null){
                var older=previous.previous;previous.previous=null;previous.close();previous=older;
            }
            replacement.previous=previous;if(previous!=null)previous.cancelWork();count++;
        }
        while(!retiredSurfaces.isEmpty()&&(count==0||System.nanoTime()<deadline)){
            var batch=retiredSurfaces.peek();if(!batch.hasNext()){retiredSurfaces.remove();continue;}
            release(batch.next());count++;
        }
        while(!retiredRegions.isEmpty()&&(count==0||System.nanoTime()<deadline)){
            var batch=retiredRegions.peek();if(!batch.hasNext()){retiredRegions.remove();continue;}
            batch.next().close();count++;
        }
        int pending=retiredWorks.size();
        while(pending-->0&&!retiredWorks.isEmpty()&&(count==0||System.nanoTime()<deadline)){
            var work=retiredWorks.remove();if(!work.release())retiredWorks.add(work);count++;
        }
    }
    private static void pollStream(){
        long started=System.nanoTime();
        if(Minecraft.getInstance().level==null){drainRetired(started+1_000_000L);return;}
        var ready=roadStream.poll();
        if(ready!=null){
            ContinuousCollision.clientSnapshot(Minecraft.getInstance().level,ready.index());
            visible=ready.surfaces();regions=ready.regions();nearbyInterchanges=ready.interchanges();dynamicSurfaces=ready.dynamic();regionVisibility=ready.visibility();
            checkRemovedHubs=true;
            if(!ready.retiredSurfaces().isEmpty())retiredSurfaces.add(ready.retiredSurfaces().iterator());
            if(!ready.retiredRegions().isEmpty())retiredRegions.add(ready.retiredRegions().iterator());
            if(!ready.replacements().isEmpty())replacedRegions.add(ready.replacements().iterator());
            streamPublishedBatches++;streamPublishedRoads+=ready.updates();
        }
        drainRetired(started+1_000_000L);
        streamPending=roadStream.pending();streamWorkerNanos=roadStream.workerNanos;streamCancelled=roadStream.cancelledBatches;
        regionWorkerNanos=RegionWork.workerNanos();
        long elapsed=System.nanoTime()-started;streamMainNanos+=elapsed;streamMainMaxNanos=Math.max(streamMainMaxNanos,elapsed);
    }
    static Collection<Surface> surfaces(){return visible.values();}
    static Surface surface(UUID id){return visible.get(id);}
    private static Object lastLevel;
    @Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
    public static final class Keys {
        @SubscribeEvent public static void shaders(RegisterShadersEvent event)throws java.io.IOException{PavementMaterial.registerShader(event); }
        @SubscribeEvent public static void reload(RegisterClientReloadListenersEvent e){e.registerReloadListener((net.minecraft.server.packs.resources.ResourceManagerReloadListener)resources->Minecraft.getInstance().execute(CityEditor::clearMeshes));}
        @SubscribeEvent public static void keys(RegisterKeyMappingsEvent e) { e.register(OPEN); }
    }
    private static void updateLevel() {
        var level = Minecraft.getInstance().level;
        if (level != lastLevel) {
            RoadAsphaltModel.resetFinishes();
            roadStream.close();roadStream=new RoadStream();
            clearMeshes();regions=Map.of();nearbyInterchanges=List.of();regionVisibility=new StaticVisibilityIndex<>();dynamicSurfaces=Set.of();visible=Map.of();
            drainRetired(Long.MAX_VALUE);
            visibleWorldRegions.clear();pendingWorldRegions.clear();worldBuildFrame=0;
            visibleRegionCount=pendingRegionBuilds=pendingColdRegionBuilds=regionBuildsThisFrame=0;
            oldestPendingRegionFrames=regionBuildNanos=0;lastLevel=level;
        }
    }
    /** Vanilla queues packet light layers directly, without ClientChunkCache.onLightUpdate. */
    public static void lightPacket(int chunkX,int chunkZ){
        var level=Minecraft.getInstance().level;
        if(level!=null)ContinuousCollision.clientLight(level.getChunkSource(),net.minecraft.core.SectionPos.of(chunkX,0,chunkZ));
    }
    public static void previewLightChanged(int chunkX,int chunkZ){PavementLighting.previewChunkChanged(chunkX,chunkZ);PavementLighting.worldChunkChanged(chunkX,chunkZ);}
    public static void chunkAvailabilityChanged(int chunkX,int chunkZ){previewLightChanged(chunkX,chunkZ);PavementExposure.chunkChanged(chunkX,chunkZ);}
    private static int previewRelightCursor;
    public static void receive(CompoundTag t) {
        var mc=Minecraft.getInstance();
        updateLevel();
        if (mc.level==null || !mc.level.dimension().location().toString().equals(t.getString("Dimension"))) return;
        if(SignTextScreen.receive(t))return;
        if(com.sora.splineroads.editor.ClientRoadMaps.receive(t))return;
        switch(t.getString("Action")) {
            case "roadAccess" -> {
                com.sora.splineroads.editor.RoadAccess.receive(mc.level,t);
                if(t.getBoolean("Last"))RoadAsphaltModel.syncFinishes(mc);
            }
            case "tollGate" -> com.sora.splineroads.editor.TollGates.receive(mc.level,t);
            case "cameraChunksSent" -> {
                if(mc.screen instanceof EditorScreen screen&&t.hasUUID("ViewRequest"))screen.cameraChunksSent(t.getUUID("ViewRequest"),t.getLong("Center"),t.getInt("Radius"));
            }
            case "decorSync" -> {
                var decor=StreetDecorStore.client(mc.level);decor.receive(t);
                var id=t.hasUUID("Remove")?t.getUUID("Remove"):t.getCompound("Object").getUUID("Id");
                StreetDecorRender.removed(id);
                if(mc.screen instanceof EditorScreen screen)screen.selectedDecor.sync(id,decor.get(id));
            }
            case "surface" -> {
                roadStream.surface(t.getCompound("Segment"),t.getLong("Version"));
            }
            case "remove" -> {
                roadStream.remove(t.getUUID("Id"));
            }
            case "status" -> {
                if(t.getBoolean("SurfaceDecorReply")){
                    if(mc.screen instanceof SurfaceBlockScreen ui)ui.tool.receive(t);
                    else if(mc.screen instanceof EditorScreen ui)ui.blockTool.receive(t);
                }else if(mc.screen instanceof EditorScreen screen)screen.receive(t);
            }
        }
    }
    static RoadGraph.Node near(Point3 at) {
        RoadGraph.Node best=null;
        double distance=1.5;
        for (var surface:visible.values()) {
            var s=surface.segment();
            for(var node:List.of(s.start(),s.end())) {
                double d=node.position().distance(at);
                if(d<distance){distance=d; best=node;}
            }
        }
        return best;
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e) {
        if(e.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();
        EditorTerrainView.releaseIfClosed(mc);
        updateLevel();
        pollStream();
        if(mc.level!=null)ContinuousCollision.prepareVehicles(mc.level);
        while(OPEN.consumeClick())if(mc.screen==null&&mc.player!=null&&mc.player.mayBuild()&&!mc.player.isSpectator()){
            if(mc.player.isCreative())mc.setScreen(new EditorScreen(mc));else mc.setScreen(new SurfaceBlockScreen());
        }
    }
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public static void cameraPose(ViewportEvent.ComputeCameraAngles event){
        if(Minecraft.getInstance().screen instanceof EditorScreen editor)editor.opticalPose(event);
    }
    @SubscribeEvent public static void editorFog(ViewportEvent.RenderFog event){
        var mc=Minecraft.getInstance();
        if(!(mc.screen instanceof EditorScreen editor)||event.getMode()!=FogRenderer.FogMode.FOG_TERRAIN||
                event.getType()!=net.minecraft.world.level.material.FogType.NONE||event.getFarPlaneDistance()<mc.gameRenderer.getRenderDistance()*.9f)return;
        float distance=editor.viewingDistance();
        // Raising the pivot with Space increases the distance to the terrain
        // without changing zoom. Use the surface in the loaded camera column.
        var camera=event.getCamera();
        var level=mc.level;
        if(level!=null&&camera.getPosition().y-level.getMinBuildHeight()>event.getNearPlaneDistance()/1.1f){
            var pos=camera.getBlockPosition();
            var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
            if(chunk!=null){
                int surface=chunk.getHeight(Heightmap.Types.WORLD_SURFACE,pos.getX()&15,pos.getZ()&15)+1;
                if(surface>level.getMinBuildHeight())distance=Math.max(distance,(float)(camera.getPosition().y-surface));
            }
        }
        float shift=distance*1.1f-event.getNearPlaneDistance();
        if(shift<=0)return;
        event.setNearPlaneDistance(event.getNearPlaneDistance()+shift);
        event.setFarPlaneDistance(event.getFarPlaneDistance()+shift);
        event.setCanceled(true);
    }
    private static boolean meshesUseShaderPack;
    // Per-frame breakdown for the native movement harness. Rendering work is
    // unchanged; these distinguish topology preparation from driver submission.
    static long drawPrepareNanos,drawSubmitNanos;
    @SubscribeEvent public static void draw(RenderLevelStageEvent e) {
        var mc=Minecraft.getInstance();
        var stage=e.getStage();
        if(stage==RenderLevelStageEvent.Stage.AFTER_SKY)EditorTerrainView.beforeTerrain(mc,e.getCamera());
        if(stage!=RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES&&stage!=RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS)return;
        boolean shaderPack=RoadMesh.shaderPackActive();
        RoadMesh.terrainPavement=shaderPack;
        if(stage!=(mc.screen instanceof EditorScreen&&!shaderPack?RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS:RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES))return;
        long drawStarted=System.nanoTime();drawPrepareNanos=drawSubmitNanos=0;
        PavementExposure.beginFrame();
        PavementLighting.beginFrame();
        updateLevel();
        pollStream();
        // Oculus changes the entity vertex layout when the player toggles shaders in a loaded world.
        if(meshesUseShaderPack!=shaderPack){
            meshesUseShaderPack=shaderPack;
            clearMeshes();
        }
        if(mc.level==null)return;
        var stack=e.getPoseStack();
        var camera=e.getCamera().getPosition();
        var view=new Matrix4f(stack.last().pose());
        stack.pushPose();
        stack.translate(-camera.x,-camera.y,-camera.z);
        var matrix=stack.last().pose();
        var buffers=mc.renderBuffers().bufferSource();
        var editing=mc.screen instanceof EditorScreen ui?ui:null;
        boolean drewDynamic=false;
        try (var draws=RoadMesh.Batches.open()) {
            double pixelScale=Math.pow(2*Math.tan(Math.toRadians(mc.options.fov().get()/2.0))/Math.max(1,mc.getWindow().getHeight()),2);
            long epoch=ContinuousCollision.renderEpoch(mc.level);
            boolean batchStatic=editing==null||editing.batchStaticRoads();
            worldBuildFrame++;
            java.util.function.Predicate<UUID> changed=batchStatic?null:editing::individualRoad;
            // Editing one road only unbatches its region. Distant, unaffected regions retain
            // their material VBOs instead of submitting every individual road in the scene.
            // Idle editor navigation streams the same static roads as normal
            // movement. Share its build budget; selected/staged geometry below
            // remains immediate so an edit never waits behind background work.
            if(batchStatic)queueWorldRegions(mc.level,epoch,pixelScale,e.getFrustum(),view,camera,draws);
            else for(var region:regions.values()){
                // Editing may move a staged road into view while its original region
                // is outside it. Refresh every batching decision before that fallback.
                region.batched=region.canBatch(changed);
                if(region.batched&&e.getFrustum().isVisible(region.bounds))region.queue(mc.level,epoch,region.bounds.distanceToSqr(camera)*pixelScale<=region.resolution*region.resolution,view,camera,draws);
            }
            // An invisible region must not retain one of the finite CPU-buffer
            // slots while every visible replacement waits for that slot.
            for(var region:List.copyOf(buildingRegions))
                if(region.lastVisibleFrame!=worldBuildFrame&&region.lastWarmFrame!=worldBuildFrame||!region.needsBuild())region.cancelWork();
            for(var original:batchStatic?dynamicSurfaces:visible.values()){
                var originalRegion=regions.get(regionKey(original));
                if(batchStatic||originalRegion!=null&&originalRegion.batched){
                    if((!original.signs.isEmpty()||!original.signals.isEmpty())&&e.getFrustum().isVisible(original.bounds)){
                        for(var sign:original.signs)drewDynamic|=drawSign(view,buffers,sign,camera);
                        for(var head:original.signalMeshes)head.queue(e.getFrustum(),view,camera,mc.level.getGameTime(),draws);
                    }
                    continue;
                }
                var id=original.segment().edge().id();var s=editing==null?original:editing.staged.getOrDefault(id,original);
                if(editing!=null&&(editing.lanePreviewRoads.containsKey(id)||editing.replacedByInterchange(id)||editing.replacedByRoadPreview(id)))continue;
                if(editing!=null&&editing.hideLayer(id))continue;
                if(!e.getFrustum().isVisible(s.bounds))continue;
                boolean selected=editing!=null&&editing.selected(id),showPaint=s.bounds.distanceToSqr(camera)*pixelScale<=s.paintResolution*s.paintResolution;
                if(s!=original||s.mesh==null||s.checkedEpoch!=epoch||s.checkedPaint!=showPaint||s.checkedSelected!=selected){
                    boolean sameFootprint=s==original||editing!=null&&editing.previewingMarkings();
                    var clipped=sameFootprint?com.sora.splineroads.editor.ContinuousCollision.ribbon(mc.level,id):null;
                    var path=clipped==null?s.ribbon():clipped;
                    var paint=!showPaint?List.<RoadPaint.Strip>of():s.markings(path);
                    var mouth=s==original?s.liveMouth(mc.level,id,path):s.mouth(path,ContinuousCollision.laneMasks(mc.level,id),ContinuousCollision.mouthPaint(mc.level,id),ContinuousCollision.goreMasks(mc.level,id));
                    var crossings=ContinuousCollision.slowCrossings(mc.level,id);
                    var boundary=sameFootprint?ContinuousCollision.boundary(mc.level,id):List.<BoundaryMesh.Face>of();
                    var fixtures=!sameFootprint&&editing!=null&&editing.stagedFixtures.containsKey(id)?editing.stagedFixtures.get(id):ContinuousCollision.fixtures(mc.level,id);
                    if(s==original){
                        long stamp=ContinuousCollision.renderStamp(mc.level,id);
                        if(s.mesh==null||!s.mesh.matches(path,mouth,boundary,fixtures,crossings,selected,showPaint,stamp)){
                            release(s);
                            s.mesh=new RoadMesh(path,mouth,boundary,fixtures,crossings,selected,showPaint,stamp);
                            try{staticGeometry(s.mesh.local,s.mesh,s,path,mouth,selected,showPaint,paint,crossings,boundary,fixtures,0xf8f8f4);s.mesh.upload();}
                            catch(RuntimeException ex){release(s);throw ex;}
                        }
                        s.checkedEpoch=epoch;s.checkedPaint=showPaint;s.checkedSelected=selected;
                    }else staticGeometry(matrix,buffers,s,path,mouth,selected,showPaint,paint,crossings,boundary,fixtures,0x52c5d0);
                }
                if(s==original)s.mesh.queue(draws,view,camera);
                for(var sign:s.signs)drawSign(view,buffers,sign,camera);
                if(s==original)for(var head:s.signalMeshes)head.queue(e.getFrustum(),view,camera,mc.level.getGameTime(),draws);
                else for(var head:s.signals)SignalMesh.draw(buffers,matrix,head,mc.level.getGameTime());

            }
            updateHubs(mc.level);
            drewDynamic|=hubVisibility.visit(hubMeshes.values(),cached->cached.bounds,e.getFrustum()::isVisible,cached->{
                var hub=cached.hub;
                if(editing!=null&&(hub.cuts().keySet().stream().allMatch(editing::hideLayer)||hub.cuts().keySet().stream().anyMatch(id->editing.replacedByInterchange(id)||editing.replacedByRoadPreview(id))))return 0;
                if(editing!=null&&editing.lanePreviewIndex!=null&&editing.lanePreviewIndex.hubs().stream().anyMatch(h->h.node().id().equals(hub.node().id())))return 0;
                int labels=0;
                for(var label:hub.labels())if(drawSign(view,buffers,label,camera))labels++;
                if(cached.mesh==null||cached.epoch!=epoch){
                    long stamp=0;for(var arm:hub.cuts().keySet())stamp=Math.max(stamp,ContinuousCollision.renderStamp(mc.level,arm));
                    if(cached.mesh==null||cached.stamp!=stamp){
                        cached.close();cached.mesh=new RoadMesh(hub.node().position());
                        try{drawHub(cached.mesh.local,cached.mesh,hub);cached.mesh.upload();}
                        catch(RuntimeException ex){cached.close();throw ex;}
                        cached.stamp=stamp;
                    }
                    cached.epoch=epoch;
                }
                cached.mesh.queue(draws,view,camera);
                return labels;
            })>0;
            if(editing!=null&&editing.interchangePreviewIndex!=null){
                var shift=editing.templateShift;boolean shifted=shift.lengthSqr()!=0;
                var previewCamera=shifted?camera.subtract(shift):camera;
                int previewCount=editing.interchangePreview.size(),cursor=previewCount==0?0:Math.floorMod(previewRelightCursor,previewCount),index=0;
                long detailDeadline=System.nanoTime()+4_000_000L;int detailed=0;
                // A drag changes light coordinates, but never rebuild an entire
                // interchange in one frame. Existing geometry stays until its turn.
                previewRelightCursor=previewCount==0?0:(cursor+2)%previewCount;
                for(var piece:editing.interchangePreview){
                    int slot=index++;boolean relightSlot=PavementLighting.relightSlot(slot,cursor,previewCount);
                    if(!e.getFrustum().isVisible(shifted?piece.bounds.move(shift):piece.bounds))continue;
                    if(piece.mesh!=null&&relightSlot&&piece.previewLighting!=null&&
                            (!shift.equals(piece.previewLightingShift)||piece.previewLighting.dirty()&&!piece.previewLighting.unchanged(mc.level)))release(piece);
                    boolean finishDetail=detailed==0||System.nanoTime()<detailDeadline;
                    if(piece.mesh==null||!piece.previewComplete&&finishDetail){
                        if(piece.mesh!=null)release(piece);
                        var geometry=piece.interchangeGeometry(editing.interchangePreviewIndex);
                        piece.mesh=new RoadMesh(geometry.ribbon(),geometry.mouth(),List.of(),geometry.fixtures(),geometry.crossings(),true,true,epoch);
                        piece.previewLighting=new PavementLighting.Samples(true);piece.previewLightingShift=shift;
                        PavementLighting.preview(piece.previewLighting,shift);
                        try{
                            // Every road surface appears immediately. Dense furniture
                            // is uploaded over subsequent frames with a shared budget,
                            // instead of one unbounded first-frame interchange upload.
                            if(finishDetail)staticGeometry(piece.mesh.local,piece.mesh,piece,geometry.ribbon(),geometry.mouth(),true,true,geometry.paint(),
                                    geometry.crossings(),List.of(),geometry.fixtures(),0x52c5d0);
                            else pavementGeometry(piece.mesh.local,piece.mesh,piece,geometry.ribbon(),geometry.mouth(),true,true,
                                    geometry.paint(),geometry.crossings(),0x52c5d0);
                            for(var hub:editing.interchangePreviewHubs.getOrDefault(piece.segment().edge().id(),List.of()))
                                drawHub(piece.mesh.local,piece.mesh,hub);
                            piece.mesh.upload();
                            piece.previewComplete=finishDetail;if(finishDetail)detailed++;
                        }catch(RuntimeException ex){release(piece);throw ex;}
                        finally{PavementLighting.capture(null);}
                    }
                    piece.mesh.queue(draws,view,previewCamera);
                    for(var sign:piece.signs)drewDynamic|=drawSign(view,buffers,sign,previewCamera);
                    for(var hub:editing.interchangePreviewHubs.getOrDefault(piece.segment().edge().id(),List.of()))
                        for(var sign:hub.labels())drewDynamic|=drawSign(view,buffers,sign,previewCamera);
                }
            }
            // Coplanar terrain and pavement can occupy the same depth bucket at a distant camera.
            com.mojang.blaze3d.systems.RenderSystem.enablePolygonOffset();
            com.mojang.blaze3d.systems.RenderSystem.polygonOffset(-1,-8);
            StreetDecorRender.queue(mc.level,e.getFrustum(),view,camera,draws);
            drawPrepareNanos=System.nanoTime()-drawStarted;
            long submitStarted=System.nanoTime();
            try{RoadMesh.draw(draws,e.getProjectionMatrix(),view);}
            finally{drawSubmitNanos=System.nanoTime()-submitStarted;com.mojang.blaze3d.systems.RenderSystem.polygonOffset(0,0);com.mojang.blaze3d.systems.RenderSystem.disablePolygonOffset();}
        }
        var tool=editing!=null&&editing.blockMode()?editing.blockTool:mc.screen instanceof SurfaceBlockScreen panel?panel.tool:null;
        drewDynamic|=StreetDecorRender.drawBlocks(mc.level,e.getFrustum(),stack,buffers,tool);
        if(editing!=null){
            var gantry=editing.gantryPreview();
            if(gantry!=null){
                renderFixtures(matrix,buffers,gantry.parts());
                for(var face:gantry.symbols())signFace(buffers.getBuffer(RoadMesh.signInk),matrix,face.a(),face.b(),face.c(),face.c(),face.color());
                for(var sign:gantry.signs())drawSign(view,buffers,sign,camera);
            }
        }
        if(editing!=null||drewDynamic)buffers.endBatch();
        if(editing!=null&&(editing.draft!=null||editing.lanePreviewIndex!=null)){
            // Test against the completed world's depth before drawing the draft.
            // Draft markings and furniture must not occlude their own pavement.
            // COLOR_WRITE leaves the depth buffer unchanged, so normally visible
            // draft surfaces drawn afterwards retain their usual appearance.
            var overlay=buffers.getBuffer(LayerOverlay.OCCLUDED_PREVIEW);
            if(editing.lanePreviewIndex==null){
                if(editing.tollDraft.isEmpty())previewRibbon(overlay,matrix,editing.draft,editing.draftProfile());
                else for(var road:editing.tollDraft)previewRibbon(overlay,matrix,road.ribbon(),road.profile());
            }else for(var surface:editing.lanePreviewRoads.values()){
                if(!e.getFrustum().isVisible(surface.bounds))continue;
                previewSurface(overlay,matrix,surface,editing.lanePreviewIndex);
            }
            for(var surface:editing.extraRailPreviews)if(e.getFrustum().isVisible(surface.bounds))
                previewRibbon(overlay,matrix,surface.ribbon(),surface.segment().edge().profile());
            buffers.endBatch(LayerOverlay.OCCLUDED_PREVIEW);
        }
        int renderedPreviewRoads=0;
        if(mc.screen instanceof EditorScreen screen && (screen.draft!=null||screen.lanePreviewIndex!=null)){
            if(screen.lanePreviewIndex==null){
                if(screen.tollDraft.isEmpty())render(matrix,buffers,screen.draft,screen.draftProfile(),true,screen.draftMarkings());
                else for(var s:screen.tollDraft)render(matrix,buffers,s.ribbon(),s.profile(),true,s.ink());
            }
            else for(var s:screen.lanePreviewRoads.values()){
                if(!e.getFrustum().isVisible(s.bounds))continue;
                UUID id=s.segment().edge().id();var path=screen.lanePreviewIndex.ribbon(id);
                var mouth=s.mouth(path,screen.lanePreviewIndex.laneMasks(id),screen.lanePreviewIndex.mouthPaint(id),screen.lanePreviewIndex.goreMasks(id));
                boolean ramp=s.segment().start().socket()!=null||s.segment().end().socket()!=null;
                var form=s.segment().edge().surfaceForm();
                if(form!=null&&(form.classic()||!form.faces().isEmpty()))renderForm(matrix,buffers,s,ramp);
                else if(mouth==null)render(matrix,buffers,path,s.segment().edge().profile(),ramp,s.markings(path));
                else drawMouth(matrix,buffers,mouth,ramp,true);
                drawCrossings(matrix,buffers,screen.lanePreviewIndex.slowCrossings(id));
                drawGuides(matrix,buffers,s,0xf8f8f4);
                renderFixtures(matrix,buffers,screen.lanePreviewIndex.fixtures(id));renderedPreviewRoads++;
                for(var face:s.speedSymbols)signFace(buffers.getBuffer(RoadMesh.signInk),matrix,face.a(),face.b(),face.c(),face.c(),face.color());
            for(var sign:s.signs)drawSign(view,buffers,sign,camera);
            for(var head:s.signals)SignalMesh.draw(buffers,matrix,head,mc.level.getGameTime());

            }
            if(screen.lanePreviewIndex!=null)for(var hub:screen.lanePreviewIndex.hubs())drawHub(matrix,buffers,hub);
            for(var extra:screen.extraRailPreviews)render(matrix,buffers,extra.ribbon(),extra.segment().edge().profile(),true,extra.markings(extra.ribbon()));
            renderFixtures(matrix,buffers,screen.railPreviewParts);
        }
        if(editing!=null||drewDynamic)buffers.endBatch();
        if(editing!=null)editing.noteRoadPreviewRendered(renderedPreviewRoads);
        if(editing!=null){
            var ghost=buffers.getBuffer(LayerOverlay.GHOST);
            ghostParts(ghost,matrix,editing.decorGhost());
            for(var hub:ContinuousCollision.hubs(mc.level))for(var sign:hub.furniture()){
                if(sign.edit().hidden()&&editing.eligible(sign.road())&&camera.distanceToSqr(sign.foot().x(),sign.foot().y(),sign.foot().z())<=260100)
                    ghostSign(ghost,matrix,sign);
            }
            for(var surface:visible.values())if(editing.eligible(surface.segment().edge().id()))
                for(var sign:surface.segment().edge().gantries())if(Gantries.hidden(sign)&&camera.distanceToSqr(Gantries.foot(sign,surface.ribbon()).x(),Gantries.foot(sign,surface.ribbon()).y(),Gantries.foot(sign,surface.ribbon()).z())<=260100)
                    ghostParts(ghost,matrix,Gantries.frameParts(Gantries.visibility(sign,false),surface.ribbon(),surface.segment().edge().profile(),
                        surface.segment().edge().structure()==RoadGraph.Structure.ELEVATED));
            var hit=editing.fixturePanel.hit;var shift=editing.fixturePanel.shift;
            if(editing.editingFixture()&&hit!=null){
                var foot=hit.foot();
                var ghostMatrix=new Matrix4f(matrix).translate((float)(shift.x()+foot.x()),(float)(shift.y()+foot.y()),(float)(shift.z()+foot.z()))
                    .rotateY((float)-Math.toRadians(editing.fixturePanel.rotation*15)).translate((float)-foot.x(),(float)-foot.y(),(float)-foot.z());
                if(hit.head()!=null)SignalMesh.ghost(ghost,ghostMatrix,hit.head());
                else if(hit.sign()!=null)ghostSign(ghost,ghostMatrix,hit.sign());
                else ghostParts(ghost,ghostMatrix,Gantries.frameParts(Gantries.visibility(hit.gantryValue(),false),hit.road().ribbon(),
                    hit.road().segment().edge().profile(),hit.road().segment().edge().structure()==RoadGraph.Structure.ELEVATED));
            }
            buffers.endBatch(LayerOverlay.GHOST);
        }
        if(editing!=null&&editing.parking()&&editing.parkingPanel.selected()){
            editing.parkingPanel.preview(buffers.getBuffer(LayerOverlay.TYPE),matrix);
            buffers.endBatch(LayerOverlay.TYPE);
        }
        if(editing!=null&&(editing.xray||!editing.removalPreview.isEmpty())){
            var overlay=buffers.getBuffer(LayerOverlay.TYPE);
            for(var s:visible.values()){
                var id=s.segment().edge().id();if(editing.replacedByRoadPreview(id))continue;
                boolean removing=editing.removalPreview.contains(id);
                if(!removing&&(!editing.xray||!editing.eligible(id))||!e.getFrustum().isVisible(s.bounds))continue;
                var ribbon=com.sora.splineroads.editor.ContinuousCollision.ribbon(mc.level,id);
                if(ribbon==null)ribbon=s.ribbon();
                var stations=ribbon.stations();double left=-s.segment().edge().profile().width()/2;boolean selected=editing.selected(id);
                for(var band:s.segment().edge().profile().bands()){
                    double right=left+band.width();
                    for(int i=1;i<stations.size();i++){
                        var a=stations.get(i-1);var b=stations.get(i);
                        for(var p:List.of(ribbon.band(a,(left+right)/2).at(left),ribbon.band(b,(left+right)/2).at(left),ribbon.band(b,(left+right)/2).at(right),ribbon.band(a,(left+right)/2).at(right))){
                            overlay.vertex(matrix,(float)p.x(),(float)(p.y()+band.height()),(float)p.z())
                                .color(removing?236:selected?45:110,removing?76:selected?224:157,removing?73:selected?236:182,removing?165:selected?155:65).endVertex();
                        }
                    }
                    left=right;
                }
            }
            buffers.endBatch(LayerOverlay.TYPE);
        }
        stack.popPose();
    }
    private static void previewSurface(VertexConsumer overlay,Matrix4f matrix,Surface surface,SpatialRoads index){
        var road=surface.segment();var form=road.edge().surfaceForm();
        if(form!=null&&(form.classic()||!form.faces().isEmpty())){
            var origin=road.start().position();
            surface.nativeMasks=index.laneMasks(road.edge().id());
            for(var face:surface.nativeFaces())if(face.layer()==RoadForm.Layer.DECK||face.layer()==RoadForm.Layer.WALK)
                previewQuad(overlay,matrix,origin.add(face.a()),origin.add(face.b()),origin.add(face.c()),origin.add(face.c()),.025);
            return;
        }
        var id=road.edge().id();var path=index.ribbon(id);
        var mouth=surface.mouth(path,index.laneMasks(id),index.mouthPaint(id),index.goreMasks(id));
        if(mouth==null){previewRibbon(overlay,matrix,path,road.edge().profile());return;}
        for(var face:mouth.quads)if(face.layer()==JunctionFaces.Layer.BAND)
            previewQuad(overlay,matrix,face.a(),face.b(),face.c(),face.d(),face.lift()+.025);
    }
    private static void previewRibbon(VertexConsumer overlay,Matrix4f matrix,RoadRibbon ribbon,CrossSection profile){
        if(ribbon==null)return;
        double left=-profile.width()/2;var stations=ribbon.stations();
        for(var band:profile.bands()){
            double right=left+band.width(),middle=(left+right)/2;
            for(int i=1;i<stations.size();i++){
                var a=ribbon.band(stations.get(i-1),middle);var b=ribbon.band(stations.get(i),middle);
                previewQuad(overlay,matrix,a.at(left),b.at(left),b.at(right),a.at(right),band.height()+.025);
            }
            left=right;
        }
    }
    private static void previewQuad(VertexConsumer overlay,Matrix4f matrix,Point3 a,Point3 b,Point3 c,Point3 d,double lift){
        previewVertex(overlay,matrix,a,lift);previewVertex(overlay,matrix,b,lift);
        previewVertex(overlay,matrix,c,lift);previewVertex(overlay,matrix,d,lift);
    }
    private static void previewVertex(VertexConsumer overlay,Matrix4f matrix,Point3 p,double lift){
        overlay.vertex(matrix,(float)p.x(),(float)(p.y()+lift),(float)p.z()).color(42,172,255,150).endVertex();
    }
    static void release(Surface s){
        if(s==null)return;
        if(s.mesh!=null){s.mesh.close();s.mesh=null;}
        s.previewComplete=false;
        if(s.previewLighting!=null){s.previewLighting.close();s.previewLighting=null;}
        for(var head:s.signalMeshes)head.close();
    }
    static void clearMeshes(){
        StreetDecorRender.clear();RoadMesh.clearTextureFilters();signLayouts.clear();junctionLayouts.clear();signLighting.clear();
        PavementLighting.clearPreviews();
        for(var s:visible.values())release(s);for(var region:regions.values())region.close();clearHubs();
        if(Minecraft.getInstance().screen instanceof EditorScreen ui)ui.interchangePreview.forEach(CityEditor::release);
    }
    private static void staticGeometry(Matrix4f matrix,MultiBufferSource buffers,Surface s,RoadRibbon path,JunctionSurface mouth,
            boolean selected,boolean showPaint,List<RoadPaint.Strip> paint,List<SlowCrossings.Mark> crossings,List<BoundaryMesh.Face> boundary,
            List<RoadFixtures.Part> fixtures,int guideColor){
            pavementGeometry(matrix,buffers,s,path,mouth,selected,showPaint,paint,crossings,guideColor);
            renderBoundary(matrix,buffers,boundary);
            renderFixtures(matrix,buffers,fixtures,!selected&&buffers instanceof RoadMesh);
            for(var face:s.speedSymbols)signFace(buffers.getBuffer(RoadMesh.signInk),matrix,face.a(),face.b(),face.c(),face.c(),face.color());
    }
    private static void pavementGeometry(Matrix4f matrix,MultiBufferSource buffers,Surface s,RoadRibbon path,JunctionSurface mouth,
            boolean selected,boolean showPaint,List<RoadPaint.Strip> paint,List<SlowCrossings.Mark> crossings,int guideColor){
            var form=s.segment().edge().surfaceForm();
            if(form!=null&&(form.classic()||!form.faces().isEmpty()))renderForm(matrix,buffers,s,selected);
            else if(mouth==null)render(matrix,buffers,path,s.segment().edge().profile(),selected,List.of(),
                    s.segment().edge().excavation().spans().stream().anyMatch(RoadCut.Span::roof),
                    s.streamed==null?List.of():s.streamed.paving());
            else drawMouth(matrix,buffers,mouth,selected,false);
            if(showPaint)drawRoadDetail(matrix,buffers,s,mouth,paint,path);
            drawCrossings(matrix,buffers,crossings);
            drawGuides(matrix,buffers,s,guideColor);
    }
    private static void drawRoadDetail(Matrix4f matrix,MultiBufferSource buffers,Surface s,JunctionSurface mouth,List<RoadPaint.Strip> strips,RoadRibbon path){
        var form=s.segment().edge().surfaceForm();
        if(!strips.isEmpty()&&(form==null||!form.classic()&&form.faces().isEmpty())){
            if(mouth!=null)drawMouthMarkings(matrix,buffers,mouth);
            else if(s.segment().edge().profile().bands().stream().anyMatch(b->b.kind()==CrossSection.Kind.MOTOR||b.kind()==CrossSection.Kind.BUS))
                drawStrips(matrix,buffers,strips);
        }
        if(s.approaches!=null&&!s.approaches.windows().isEmpty()){
            var ink=buffers.getBuffer(RoadMesh.paintMaterial());
            for(var q:JunctionMarkings.railApproachArrows(s.segment(),path,s.approaches))
                topFace(ink,matrix,q.a(),q.b(),q.c(),q.d(),RoadPaint.SURFACE_LIFT,0xedeee2);
        }
    }
    private static void renderForm(Matrix4f matrix,MultiBufferSource buffers,Surface surface,boolean selected){
        var s=surface.segment();
        var origin=s.start().position();
        var materials=new HashMap<String,Appearance>();
        var form=s.edge().surfaceForm();
        var faces=surface.nativeFaces();
        for(int i=0;i<faces.size();i++){
            var f=faces.get(i);
            if(f.layer()==RoadForm.Layer.BUS_PAVEMENT)continue; // Legacy red overlay above the asphalt deck.
            boolean paint=f.layer()==RoadForm.Layer.PAINT;
            if(f.layer()==RoadForm.Layer.WALL&&(f.material().isEmpty()||RoadForm.displayMaterial(f).equals("minecraft:smooth_stone"))
                    &&SlabTexture.downward(f.a(),f.b(),f.c(),f.c())){
                var lift=origin.add(new Point3(0,.008,0));
                slabFace(buffers.getBuffer(RoadMesh.cutout(MATERIALS.get(RoadFixtures.Surface.CONCRETE))),matrix,
                        lift.add(f.a()),lift.add(f.b()),lift.add(f.c()),lift.add(f.c()),selected?0x52c5d0:f.color());
                continue;
            }
            var fixture=savedFixture(f);
            if(fixture!=null){
                var v=buffers.getBuffer(fixtureMaterial(fixture));
                i=drawFormFixture(v,matrix,origin,faces,i,selected?0x52c5d0:f.color(),fixture==RoadFixtures.Surface.LAMP||fixture==RoadFixtures.Surface.TOLL_BEACON);
                continue;
            }
            if(!f.material().isEmpty()&&!RoadPaint.savedPaint(f)||f.layer()==RoadForm.Layer.WALK&&!form.groundMarking(f)||form.classic()&&f.layer()==RoadForm.Layer.DECK){
                var id=RoadForm.displayMaterial(f);
                if(id.isEmpty())id=f.layer()==RoadForm.Layer.DECK?"splineroads:road/asphalt":"minecraft:smooth_stone";
                var material=materials.computeIfAbsent(id,key->appearance(key,origin));
                var v=buffers.getBuffer(PavementMaterial.band(material.texture()));
                var c=origin.add(f.c());bandFace(v,matrix,origin.add(f.a()),origin.add(f.b()),c,c,f.layer()==RoadForm.Layer.CYCLE_PAVEMENT?.016:.008,selected?0x52c5d0:material.color(),material);
                continue;
            }
            var type=paint?RoadMesh.paintMaterial():RoadMesh.cutout(switch(f.layer()){
                case DECK->ASPHALT;case SOIL->MATERIALS.get(RoadFixtures.Surface.SOIL);case LEAVES->MATERIALS.get(RoadFixtures.Surface.LEAVES);
                case METAL->MATERIALS.get(RoadFixtures.Surface.METAL);default->MATERIALS.get(RoadFixtures.Surface.CONCRETE);});
            var v=!paint&&s.edge().surfaceForm().groundMarking(f)&&buffers instanceof RoadMesh road?road.fixtureMarkings(type):buffers.getBuffer(type);
            double lift=paint?RoadPaint.SURFACE_LIFT:.008;
            int color=selected&&!paint?0x52c5d0:f.color();
            if(!paint&&RoadMesh.partitionsPaint(v)){
                GroundMarkingBuffer.split(f.a(),f.b(),f.c(),f.c(),(a,b,c,d)->{
                    formTriangle(v,matrix,origin,new RoadForm.Face(a,b,c,f.color(),f.layer()),lift,color);
                    if(!c.equals(d))formTriangle(v,matrix,origin,new RoadForm.Face(a,c,d,f.color(),f.layer()),lift,color);
                });
            }else formTriangle(v,matrix,origin,f,lift,color);
        }
    }
    private static int drawFormFixture(VertexConsumer v,Matrix4f matrix,Point3 origin,List<RoadForm.Face> faces,int i,int color,boolean luminous){
        var f=faces.get(i);var a=f.a();var b=f.b();var c=f.c();var d=c;
        if(i+1<faces.size()){
            var next=faces.get(i+1);
            if(a.equals(next.a())&&f.layer()==next.layer()&&f.color()==next.color()
                    &&f.material().equals(next.material())&&f.solidDepth()==next.solidDepth()){
                // Original quads retain their shared UV frame. A triangle clipped at a segment end can stand alone.
                if(c.equals(next.b())){d=next.c();i++;}
                else if(b.equals(next.c())){d=c;c=b;b=next.b();i++;}
            }
        }
        fixtureFace(v,matrix,origin.add(a),origin.add(b),origin.add(c),origin.add(d),color,luminous);
        return i;
    }
    private static void formTriangle(VertexConsumer v,Matrix4f matrix,Point3 origin,RoadForm.Face f,double lift,int color){
            if(f.layer()==RoadForm.Layer.WALL){
                if(verticalFormWall(v,matrix,origin,f,lift,color))return;
                var raised=origin.add(new Point3(0,lift,0));
                var a=raised.add(f.a());var b=raised.add(f.b());var c=raised.add(f.c());
                fixtureFace(v,matrix,a,b,c,c,color,false,new double[]{a.x(),a.z(),b.x(),b.z(),c.x(),c.z(),c.x(),c.z()});
                return;
            }
            if(f.layer()==RoadForm.Layer.PAINT||f.layer()==RoadForm.Layer.DECK||f.layer()==RoadForm.Layer.WALK){
                var c=origin.add(f.c());
                roadFace(v,matrix,origin.add(f.a()),origin.add(f.b()),c,c,lift,color,f.layer()==RoadForm.Layer.DECK?.25:1);
            }else for(var p:List.of(f.a(),f.b(),f.c(),f.c()))point(v,matrix,origin.add(p),lift,color);
    }
    private static boolean verticalFormWall(VertexConsumer v,Matrix4f m,Point3 origin,RoadForm.Face face,double lift,int color){
        var ab=face.b().sub(face.a());var ac=face.c().sub(face.a());
        var normal=new org.joml.Vector3d(ab.x(),ab.y(),ab.z()).cross(ac.x(),ac.y(),ac.z());
        double horizontal=Math.hypot(normal.x,normal.z);
        if(horizontal<1e-8||Math.abs(normal.y)>=horizontal)return false;
        normal.normalize();
        var viewNormal=m.transformDirection((float)normal.x,(float)normal.y,(float)normal.z,new org.joml.Vector3f()).normalize();
        boolean alongX=Math.abs(normal.z)>=Math.abs(normal.x);
        for(var local:List.of(face.a(),face.b(),face.c(),face.c())){
            var p=origin.add(local);
            int light=PavementLighting.sample(p.x(),p.y()+lift,p.z());
            RoadMesh.litVertex(v,m,p,lift,lift,15).color(color>>16&255,color>>8&255,color&255,255)
                .uv((float)(alongX?p.x():p.z()),(float)-p.y()).overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(light).normal(viewNormal.x,viewNormal.y,viewNormal.z).endVertex();
        }
        return true;
    }
    private static void render(Matrix4f m,MultiBufferSource buffers,RoadRibbon ribbon,CrossSection profile,boolean preview,List<RoadPaint.Strip> markings) {
        render(m,buffers,ribbon,profile,preview,markings,false,List.of());
    }
    private static List<RoadRibbon.Station> renderStations(RoadRibbon ribbon,CrossSection profile,boolean roofed){
        var stations=ribbon.stations();
        double step=roofed||profile.lighting().side()!=StreetLights.Side.OFF||profile.lighting().sidewalk()?3:32;
        boolean subdivide=false;
        for(int i=1;i<stations.size();i++)if(stations.get(i).length()-stations.get(i-1).length()>step){subdivide=true;break;}
        if(!subdivide)return stations;
        // Light needs short spans; unlit highways still need intermediate fog samples.
        // With one 240 m quad, both endpoints can be beyond the fog limit while
        // the middle is directly below the camera, making the whole deck sky-coloured.
        var sampled=new ArrayList<RoadRibbon.Station>();
        sampled.add(stations.get(0));
        for(int i=1;i<stations.size();i++){
            double from=stations.get(i-1).length(),to=stations.get(i).length();
            int count=(int)Math.ceil((to-from)/step);
            for(int j=1;j<count;j++)sampled.add(ribbon.station(from+(to-from)*j/count));
            sampled.add(stations.get(i));
        }
        return sampled;
    }
    private static void render(Matrix4f m,MultiBufferSource buffers,RoadRibbon ribbon,CrossSection profile,boolean preview,List<RoadPaint.Strip> markings,boolean roofed,List<PlantingPavement> paving) {
        double width=profile.width();
        double start=-width/2;
        var stations=renderStations(ribbon,profile,roofed);
        var materialOrigin=stations.get(0).center();
        var materials=new HashMap<String,Appearance>();
        for(var band:profile.bands()){
            double end=start+band.width(),center=(start+end)/2;
            // The road owns the co-planar surface at a level crossing. The MTR track renders above both decks.
            double lift=band.height()+(band.kind()==CrossSection.Kind.RAILBED?.003:.008);
            PlantingPavement.Emit draw=(p,q,r,t,id)->{
                var app=materials.computeIfAbsent(id,key->appearance(key,materialOrigin));
                var road=buffers.getBuffer(PavementMaterial.band(app.texture()));
                bandFace(road,m,p,q,r,t,lift,preview?0x52c5d0:app.color(),app);
            };
            for(int i=1;i<stations.size();i++){
                var a=stations.get(i-1);var b=stations.get(i);
                String id=ribbon.surfaceMaterial(band,(a.length()+b.length())/2,center);
                a=ribbon.band(a,center);b=ribbon.band(b,center);
                if(!paving.isEmpty()&&band.kind()==CrossSection.Kind.PLANTING&&!ribbon.dividerOpening((a.length()+b.length())/2,center,0))
                    PlantingPavement.emit(paving,band.id(),a.length(),b.length(),a.at(start),a.at(end),b.at(end),b.at(start),id,draw);
                else draw.face(a.at(start),a.at(end),b.at(end),b.at(start),id);
            }
            start=end;
        }
        var wall=buffers.getBuffer(RenderMaterials.STONE_WALL);
        for(int i=1;i<stations.size();i++){
            double offset=-width/2;
            for(int k=0;k<profile.bands().size();k++){
                var band=profile.bands().get(k);double next=offset+band.width(),top=band.height()+.008;
                var rawA=stations.get(i-1);var rawB=stations.get(i);
                var a=ribbon.band(rawA,(offset+next)/2);var b=ribbon.band(rawB,(offset+next)/2);
                double bottomA=RoadEnvelope.bandBottom(band,rawA,a)+.008,bottomB=RoadEnvelope.bandBottom(band,rawB,b)+.008;
                if(k==0)side(wall,m,b.at(offset),a.at(offset),bottomB,bottomA,top);
                if(k+1==profile.bands().size())side(wall,m,a.at(next),b.at(next),bottomA,bottomB,top);
                else {
                    var neighbor=profile.bands().get(k+1);double mid=next+neighbor.width()/2,outside=neighbor.height()+.008;
                    var a1=ribbon.band(stations.get(i-1),mid).at(next).add(new Point3(0,outside,0));
                    var b1=ribbon.band(stations.get(i),mid).at(next).add(new Point3(0,outside,0));
                    var a2=a.at(next).add(new Point3(0,top,0));var b2=b.at(next).add(new Point3(0,top,0));
                    if(Math.abs(a1.y()-a2.y())>1e-7||Math.abs(b1.y()-b2.y())>1e-7)fixtureFace(wall,m,a1,b1,b2,a2,0xa9a9a9);
                }
                // The underside meets the wall foot even when a sidewalk is raised above the carriageway.
                // Use a true downward face so shader-derived normals and back-face culling agree.
                var downA=new Point3(0,bottomA,0);var downB=new Point3(0,bottomB,0);
                slabFace(wall,m,a.at(offset).add(downA),b.at(offset).add(downB),b.at(next).add(downB),a.at(next).add(downA),0x878787);
                if(i==1&&ribbon.branchSideAtStart()==0)side(wall,m,a.at(offset),a.at(next),bottomA,bottomA,top);
                if(i==stations.size()-1&&ribbon.branchSideAtEnd()==0)side(wall,m,b.at(next),b.at(offset),bottomB,bottomB,top);
                offset=next;
            }
        }
        if(profile.bands().stream().noneMatch(b->b.kind()==CrossSection.Kind.MOTOR||b.kind()==CrossSection.Kind.BUS))return;
        drawStrips(m,buffers,markings);
    }
    private static void drawStrips(Matrix4f m,MultiBufferSource buffers,List<RoadPaint.Strip> markings){
        if(markings.isEmpty())return;
        var paint=buffers.getBuffer(RoadMesh.paintMaterial());
        for(var s:markings){
            topFace(paint,m,s.a().at(s.left()),s.a().at(s.right()),s.b().at(s.right()),s.b().at(s.left()),s.lift(),s.color());
        }
    }
    private static void drawCrossings(Matrix4f m,MultiBufferSource buffers,List<SlowCrossings.Mark> marks){
        if(marks.isEmpty())return;var ink=buffers.getBuffer(RoadMesh.paintMaterial());
        for(var mark:marks)topFace(ink,m,mark.a(),mark.b(),mark.c(),mark.c(),0,0xf7f6eb);
    }
    private static void ghostSign(com.mojang.blaze3d.vertex.VertexConsumer v,Matrix4f m,JunctionFurniture.Sign sign){
        for(var f:sign.faces())for(var point:List.of(f.a(),f.b(),f.c(),f.c()))
            v.vertex(m,(float)point.x(),(float)point.y(),(float)point.z()).color(128,211,255,72).endVertex();
        for(var part:sign.parts())if(part.visible())ghostParts(v,m,List.of(part));
    }
    private static void ghostParts(com.mojang.blaze3d.vertex.VertexConsumer v,Matrix4f matrix,List<RoadFixtures.Part> parts){
        for(var part:parts){
            var low=part.bottom();var high=part.top();
            ghostFace(v,matrix,low);ghostFace(v,matrix,high);
            for(int i=0;i<4;i++){int j=(i+1)%4;ghostFace(v,matrix,List.of(low.get(i),low.get(j),high.get(j),high.get(i)));}
        }
    }
    private static void ghostFace(com.mojang.blaze3d.vertex.VertexConsumer v,Matrix4f m,List<Point3> points){
        for(var p:points)v.vertex(m,(float)p.x(),(float)p.y(),(float)p.z()).color(128,211,255,95).endVertex();
    }
    private static void drawHub(Matrix4f matrix,MultiBufferSource buffers,RoadJunctions.Hub hub){
        renderFixtures(matrix,buffers,hub.boards());
        var panel=buffers.getBuffer(RoadMesh.signBody);
        for(var f:hub.signs()){
            if(!f.plate()){fixtureFace(panel,matrix,f.a(),f.b(),f.c(),f.c(),f.color());continue;}
            var ink=buffers.getBuffer(RoadMesh.signPlate);int color=f.color();
            for(var p:List.of(f.a(),f.b(),f.c(),f.c())){
                int light=PavementLighting.sample(p.x(),p.y(),p.z());
                RoadMesh.litVertex(ink,matrix,p,0,0,15).color(color>>16&255,color>>8&255,color&255,255).uv(.5f,.5f).uv2(light).endVertex();
            }
            panel=buffers.getBuffer(RoadMesh.signBody);
        }
        drawHubPavement(matrix,buffers,hub,0xdcdcdc);
    }
    private static void drawHubPavement(Matrix4f matrix,MultiBufferSource buffers,RoadJunctions.Hub hub,int pavement){
        var v=buffers.getBuffer(RoadMesh.cutout(ASPHALT));
        for(var face:hub.deck())if(face.strip()!=-2)roadFace(v,matrix,face.a(),face.b(),face.c(),face.c(),.008,pavement,.25);
        var ink=buffers.getBuffer(RoadMesh.paintMaterial());
        var appearances=new HashMap<String,Appearance>();
        for(var q:hub.paint()){
            if(q.kind()==JunctionMarkings.Kind.WALK||q.kind()==JunctionMarkings.Kind.CURB){
                if(q.kind()==JunctionMarkings.Kind.WALK){
                    var walking=appearances.computeIfAbsent(q.material(),id->appearance(id,q.a()));
                    var stone=buffers.getBuffer(PavementMaterial.band(walking.texture()));
                    bandFace(stone,matrix,q.a(),q.b(),q.c(),q.d(),.008,0xffffff,walking);
                }else fixtureFace(buffers.getBuffer(RoadMesh.cutout(MATERIALS.get(RoadFixtures.Surface.CONCRETE))),matrix,q.a(),q.b(),q.c(),q.d(),0xb7b7b7);
                ink=buffers.getBuffer(RoadMesh.paintMaterial());continue;
            }
            int color=switch(q.kind()){case TACTILE->0xe1b849;case TACTILE_RIDGE->0xe7c363;default->0xedeee2;};
            double lift=switch(q.kind()){case TACTILE->.017;case TACTILE_RIDGE->.037;default->.024;};
            topFace(ink,matrix,q.a(),q.b(),q.c(),q.d(),lift,color);
        }
    }
    private static void drawGuides(Matrix4f matrix,MultiBufferSource buffers,Surface s,int color){
        if(s.taperGuides.isEmpty())return;
        var lines=buffers.getBuffer(RoadMesh.paintMaterial());
        for(var guide:s.taperGuides)for(int i=1;i<guide.size();i++){
            var a=guide.get(i-1);var b=guide.get(i);double dx=b.x()-a.x(),dz=b.z()-a.z(),len=Math.hypot(dx,dz);
            if(len<1e-8)continue;
            double ox=-dz/len*.075,oz=dx/len*.075;
            topFace(lines,matrix,RoadFixtures.offset(a,ox,0,oz),RoadFixtures.offset(b,ox,0,oz),
                    RoadFixtures.offset(b,-ox,0,-oz),RoadFixtures.offset(a,-ox,0,-oz),.018,color);
        }
    }
    private static void drawMouth(Matrix4f matrix,MultiBufferSource buffers,JunctionSurface mesh,boolean selected,boolean paint){
        var appearances=new HashMap<String,Appearance>();
        for(var q:mesh.quads){
            if(q.layer()==JunctionFaces.Layer.PAINT)continue;
            var material=appearances.computeIfAbsent(q.material(),key->key.isEmpty()?new Appearance(WHITE,0xffffff):appearance(key,q.a()));
            var v=buffers.getBuffer(q.layer()==JunctionFaces.Layer.BAND?PavementMaterial.band(material.texture()):RoadMesh.cutout(material.texture()));
            int color=q.layer()==JunctionFaces.Layer.BAND?(selected?0x52c5d0:material.color()):q.color();
            if(q.layer()==JunctionFaces.Layer.WALL){
                var lift=new Point3(0,q.lift(),0);
                var a=q.a().add(lift);var b=q.b().add(lift);var c=q.c().add(lift);var d=q.d().add(lift);
                if(SlabTexture.downward(a,b,c,d))slabFace(v,matrix,a,b,c,d,color);
                else fixtureFace(v,matrix,a,b,c,d,color);
            }else bandFace(v,matrix,q.a(),q.b(),q.c(),q.d(),q.lift(),color,material);
        }
        if(paint)drawMouthMarkings(matrix,buffers,mesh);
    }
    private static void drawMouthMarkings(Matrix4f matrix,MultiBufferSource buffers,JunctionSurface mesh){
        var ink=buffers.getBuffer(RoadMesh.paintMaterial());
        for(var q:mesh.quads)if(q.layer()==JunctionFaces.Layer.PAINT)topFace(ink,matrix,q.a(),q.b(),q.c(),q.d(),q.lift(),q.color());
    }
    private static final SignTextLayout signLayouts=new SignTextLayout(),junctionLayouts=new SignTextLayout();
    private static final TickPositionLightCache signLighting=new TickPositionLightCache();
    private static final net.minecraft.core.BlockPos.MutableBlockPos signLightPosition=new net.minecraft.core.BlockPos.MutableBlockPos();
    private static final java.util.function.LongToIntFunction readSignLight=position->{
        signLightPosition.set(position);
        return LevelRenderer.getLightColor(Minecraft.getInstance().level,signLightPosition);
    };
    private static final Matrix4f signPose=new Matrix4f();
    private static final java.util.function.Function<String,SignTextLayout.Label> prepareSign=CityEditor::prepareSign;
    private static final java.util.function.Function<String,SignTextLayout.Label> prepareJunction=text->
            SignTextLayout.measure(EditorStyle.font(),EditorStyle.styled(text).getVisualOrderText());
    private static SignTextLayout.Label prepareSign(String text){
        var font=EditorStyle.font();var glyphs=EditorStyle.styled(text).getVisualOrderText();
        return new SignTextLayout.Label(glyphs,font.width(glyphs),font.lineHeight);
    }
    private static boolean drawSign(Matrix4f view,MultiBufferSource buffers,Gantries.Inscription sign,net.minecraft.world.phys.Vec3 camera){
        if(!SignTextLayout.inRange(sign,camera))return false;
        var mc=Minecraft.getInstance();var font=EditorStyle.font();var label=sign.fitInk()
                ?junctionLayouts.get(sign.text(),font,prepareJunction):signLayouts.get(sign.text(),font,prepareSign);
        int w=label.width();
        if(w<=0)return false;
        float scale=(float)Math.min(sign.width()/(sign.fitInk()?label.inkWidth():w),
                sign.height()/(sign.fitInk()?label.inkHeight():label.lineHeight()));
        var p=sign.center();var pose=SignTextLayout.pose(signPose,view,sign,camera,scale);
        if(!SignTextLayout.frontFacing(pose))return false;
        font.drawInBatch(label.glyphs(),sign.fitInk()?label.x():-w/2f,sign.fitInk()?label.y():-label.lineHeight()/2f,0xff000000|sign.color(),false,pose,buffers,net.minecraft.client.gui.Font.DisplayMode.NORMAL,0,
                signLighting.get(mc.level,mc.level.getGameTime(),signLightPosition.set(p.x(),p.y(),p.z()).asLong(),readSignLight));
        return true;
    }
    private static final Map<RoadFixtures.Surface,ResourceLocation> MATERIALS=materials();
    private static Map<RoadFixtures.Surface,ResourceLocation> materials(){
        var result=new EnumMap<RoadFixtures.Surface,ResourceLocation>(RoadFixtures.Surface.class);
        for(var surface:RoadFixtures.Surface.values()){
            var name=switch(surface){
                case PAINT,ROAD_MARKING,SIGN_BOARD,ROAD_PAVEMENT -> "";case METAL,SIGN_METAL -> "iron_block";case CONCRETE -> "smooth_stone";case SOIL -> "dirt";
                case LEAVES -> "oak_leaves";case GLASS -> "";case LAMP,TOLL_BEACON,TOLL_STRUCTURE -> "";
                default -> surface.name().toLowerCase(Locale.ROOT);
            };
            if(!name.isEmpty())result.put(surface,ResourceLocation.fromNamespaceAndPath("minecraft","textures/block/"+name+".png"));
        }
        result.put(RoadFixtures.Surface.PAINT,WHITE);
        result.put(RoadFixtures.Surface.SIGN_BOARD,WHITE);
        result.put(RoadFixtures.Surface.ROAD_MARKING,WHITE);
        result.put(RoadFixtures.Surface.ROAD_PAVEMENT,ASPHALT);
        result.put(RoadFixtures.Surface.LAMP,WHITE);
        result.put(RoadFixtures.Surface.TOLL_BEACON,WHITE);
        result.put(RoadFixtures.Surface.TOLL_STRUCTURE,WHITE);
        result.put(RoadFixtures.Surface.GLASS,ResourceLocation.fromNamespaceAndPath("splineroads","textures/road/sr_glass.png"));
        return Map.copyOf(result);
    }
    /** Vertical sign printing shares one lightmapped, non-directional pass with its backing. */
    private static void signFace(VertexConsumer v,Matrix4f matrix,Point3 a,Point3 b,Point3 c,Point3 d,int color){
        for(var p:List.of(a,b,c,d)){
            int light=PavementLighting.sample(p.x(),p.y(),p.z());
            RoadMesh.litVertex(v,matrix,p,0,0,15).color(color>>16&255,color>>8&255,color&255,255).uv(.5f,.5f).uv2(light).endVertex();
        }
    }
    private static void fixtureFace(VertexConsumer v,Matrix4f m,Point3 a,Point3 b,Point3 c,Point3 d,int color){fixtureFace(v,m,a,b,c,d,color,false);}
    private static void slabFace(VertexConsumer v,Matrix4f m,Point3 a,Point3 b,Point3 c,Point3 d,int color){
        fixtureFace(v,m,a,b,c,d,color,false,SlabTexture.coordinates(a,b,c,d));
    }
    private static void fixtureFace(VertexConsumer v,Matrix4f m,Point3 a,Point3 b,Point3 c,Point3 d,int color,boolean luminous){
        if(RoadMesh.partitionsPaint(v))GroundMarkingBuffer.split(a,b,c,d,(p,q,r,s)->fixtureFace(v,m,p,q,r,s,color,luminous,null));
        else fixtureFace(v,m,a,b,c,d,color,luminous,null);
    }
    private static final FixtureQuad.VertexSink FIXTURE_VERTEX=CityEditor::fixtureVertex;
    private static void fixtureFace(VertexConsumer v,Matrix4f m,Point3 a,Point3 b,Point3 c,Point3 d,int color,boolean luminous,double[] uv){
        FixtureQuad.emit(v,m,a,b,c,d,color,luminous,uv,FIXTURE_VERTEX);
    }
    private static void fixtureVertex(VertexConsumer v,Matrix4f matrix,Point3 point,int color,boolean luminous,
                                      float u,float textureV,float normalX,float normalY,float normalZ){
        int light=luminous?net.minecraft.client.renderer.LightTexture.FULL_BRIGHT:PavementLighting.sample(point.x(),point.y(),point.z());
        (luminous?RoadMesh.vertex(v,matrix,point,0):RoadMesh.litVertex(v,matrix,point,0,0,15)).color(color>>16&255,color>>8&255,color&255,255)
                .uv(u,textureV).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(normalX,normalY,normalZ).endVertex();
    }
    private static void liningFace(VertexConsumer v,Matrix4f matrix,RoadFixtures.Part part,List<Point3> base,List<Point3> top,int... vertices){
        var run=part.lining();var points=new Point3[4];var uv=new double[8];
        boolean horizontal=vertices[0]/4==vertices[2]/4;
        boolean endCap=!horizontal&&run.along(vertices[0]%4)==run.along(vertices[1]%4);
        for(int i=0;i<4;i++){
            int n=vertices[i],corner=n%4;var p=(n<4?base:top).get(corner);
            points[i]=p;
            uv[i*2]=endCap?run.across(corner):run.along(corner)-Math.floor(run.from());
            uv[i*2+1]=horizontal?run.across(corner):-p.y();
        }
        fixtureFace(v,matrix,points[0],points[1],points[2],points[3],part.color(),part.surface()==RoadFixtures.Surface.LAMP,uv);
    }
    private static RenderType fixtureMaterial(RoadFixtures.Surface surface){
        return switch(surface){
            case LAMP -> RoadMesh.emissive;
            case TOLL_BEACON -> RoadMesh.signalLenses;
            // A roof or header viewed edge-on must not inherit the pavement slope bias.
            case TOLL_STRUCTURE -> RoadMesh.tollStructure;
            // A plaque must never inherit the road's negative depth bias. Its own
            // pass moves only the board back by two depth units; glyphs keep normal occlusion.
            case SIGN_BOARD -> RoadMesh.tollBoard;
            case SIGN_METAL -> RoadMesh.signMetal;
            default -> RoadMesh.cutout(MATERIALS.get(surface));
        };
    }
    static void renderFixtures(Matrix4f m,MultiBufferSource buffers,List<RoadFixtures.Part> fixtures){
        renderFixtures(m,buffers,fixtures,false);
    }
    private static void renderFixtures(Matrix4f m,MultiBufferSource buffers,List<RoadFixtures.Part> fixtures,boolean baked){
        if(fixtures.isEmpty())return;
        byte[] hidden=baked?FixtureEndCaps.hidden(fixtures):null;
        for(int partIndex=0;partIndex<fixtures.size();partIndex++){
            var part=fixtures.get(partIndex);
            if(!part.visible())continue;
            var type=fixtureMaterial(part.surface());
            var v=part.surface()==RoadFixtures.Surface.ROAD_MARKING&&buffers instanceof RoadMesh road?road.fixtureMarkings(type):buffers.getBuffer(type);
            var a=part.bottom();var b=part.top(a);// Island lenses are opaque, depth-writing full-bright quads. The additive
            // eyes pass would blend the housing and the scenery through the lens.
            boolean luminous=part.surface()==RoadFixtures.Surface.LAMP||part.surface()==RoadFixtures.Surface.TOLL_BEACON;
            int color=part.color();
            // Native gore triangles are surface paint. Their buried underside and
            // four sub-centimetre side faces add five redundant quads per triangle.
            if(part.surface()==RoadFixtures.Surface.ROAD_MARKING){
                fixtureFace(v,m,b.get(0),b.get(1),b.get(2),b.get(3),color,false);continue;
            }
            if(part.surface()==RoadFixtures.Surface.ROAD_PAVEMENT){
                roadFace(v,m,b.get(0),b.get(1),b.get(2),b.get(3),.008,0xdcdcdc,.25);
                var wall=buffers.getBuffer(RoadMesh.cutout(MATERIALS.get(RoadFixtures.Surface.CONCRETE)));
                slabFace(wall,m,a.get(3),a.get(2),a.get(1),a.get(0),0x878787);
                for(int i=0;i<4;i++){int k=(i+1)%4;fixtureFace(wall,m,a.get(i),a.get(k),b.get(k),b.get(i),0xa9a9a9,false);}
                continue;
            }
            if(part.surface()==RoadFixtures.Surface.SIGN_BOARD){
                signFace(v,m,b.get(0),b.get(1),b.get(2),b.get(3),color);
                signFace(v,m,a.get(3),a.get(2),a.get(1),a.get(0),color);
                for(int i=0;i<4;i++){int k=(i+1)%4;signFace(v,m,a.get(i),a.get(k),b.get(k),b.get(i),color);}
                continue;
            }
            if(part.lining()!=null){
                if(luminous){
                    liningFace(v,m,part,a,b,3,2,1,0);
                    continue;
                }
                liningFace(v,m,part,a,b,4,5,6,7);liningFace(v,m,part,a,b,3,2,1,0);
                for(int i=0;i<4;i++){
                    if(i==0&&!part.lining().startCap()||i==2&&!part.lining().endCap())continue;
                    int k=(i+1)%4;liningFace(v,m,part,a,b,i,k,k+4,i+4);
                }
                continue;
            }
            fixtureFace(v,m,b.get(0),b.get(1),b.get(2),b.get(3),color,luminous);
            fixtureFace(v,m,a.get(3),a.get(2),a.get(1),a.get(0),color,luminous);
            for(int i=0;i<4;i++){
                if(hidden!=null&&(hidden[partIndex]&(1<<i))!=0)continue;
                int k=(i+1)%4;fixtureFace(v,m,a.get(i),a.get(k),b.get(k),b.get(i),color,luminous);
            }
        }
    }
    record Appearance(ResourceLocation texture,int color,net.minecraft.client.renderer.texture.TextureAtlasSprite sprite){
        Appearance(ResourceLocation texture,int color){this(texture,color,null);}
    }
    private static final Map<String,RoadFixtures.Surface> SAVED_FIXTURES=savedFixtures();
    private static Map<String,RoadFixtures.Surface> savedFixtures(){
        var result=new HashMap<String,RoadFixtures.Surface>();
        for(var surface:RoadFixtures.Surface.values()){
            result.put(surface.formMaterial,surface);
            if(surface.name().endsWith("_LOG")||surface.name().endsWith("_LEAVES"))
                result.put("minecraft:"+surface.name().toLowerCase(Locale.ROOT),surface);
        }
        return Map.copyOf(result);
    }
    private static RoadFixtures.Surface savedFixture(RoadForm.Face face){
        return switch(face.layer()){
            case WALL,SOIL,LEAVES,METAL -> {
                if(!face.material().isEmpty())yield SAVED_FIXTURES.get(face.material());
                // Earlier forms saved the common divider materials by layer only.
                yield switch(face.layer()){
                    case SOIL->RoadFixtures.Surface.SOIL;
                    case LEAVES->RoadFixtures.Surface.LEAVES;
                    case METAL->RoadFixtures.Surface.METAL;
                    default->null;
                };
            }
            default -> null;
        };
    }
    private static Appearance appearance(String material,Point3 where){
        var captured=backgroundAppearances.get();
        if(captured!=null){
            var value=captured.get(new MaterialKey(material,where));
            if(value==null)throw new IllegalStateException("未捕获的道路材质位置: "+material+" @ "+where);
            return value;
        }
        if(material.equals(RoadForm.CENTRAL_DIVIDER_WALL_MATERIAL))material="minecraft:smooth_stone";
        if(material.equals("splineroads:road/asphalt")||material.equals("splineroads:road/bus_asphalt"))return new Appearance(ASPHALT,0xdcdcdc);
        var mc=Minecraft.getInstance();
        var key=ResourceLocation.tryParse(material);
        var registry=net.minecraft.core.registries.BuiltInRegistries.BLOCK;
        if(key==null||!registry.containsKey(key))return new Appearance(ASPHALT,0xffffff);
        var state=registry.get(key).defaultBlockState();var model=mc.getBlockRenderer().getBlockModel(state);
        var quads=model.getQuads(state,net.minecraft.core.Direction.UP,net.minecraft.util.RandomSource.create(0));
        var quad=quads.isEmpty()?null:quads.get(0);
        var sprite=quad==null?model.getParticleIcon():quad.getSprite();var id=sprite.contents().name();
        int color=quad!=null&&quad.isTinted()?mc.getBlockColors().getColor(state,mc.level,net.minecraft.core.BlockPos.containing(where.x(),where.y(),where.z()),quad.getTintIndex()):0xffffff;
        return new Appearance(new ResourceLocation(id.getNamespace(),"textures/"+id.getPath()+".png"),color,sprite);
    }
    private static void renderBoundary(Matrix4f m,MultiBufferSource buffers,List<BoundaryMesh.Face> faces){
        if(faces.isEmpty())return;
        var materials=new HashMap<String,Appearance>();
        for(var f:faces){
            var appearance=materials.computeIfAbsent(f.material(),id->appearance(id,f.a()));
            var v=buffers.getBuffer(RoadMesh.cutout(appearance.texture()));
            if(f.endCap()){
                var a=f.a();var b=f.b();var c=f.c();
                double nx=(b.y()-a.y())*(c.z()-a.z())-(b.z()-a.z())*(c.y()-a.y());
                double nz=(b.x()-a.x())*(c.y()-a.y())-(b.y()-a.y())*(c.x()-a.x());
                boolean alongZ=Math.abs(nx)>Math.abs(nz);
                double au=alongZ?a.z()-f.cellZ():a.x()-f.cellX(),bu=alongZ?b.z()-f.cellZ():b.x()-f.cellX(),cu=alongZ?c.z()-f.cellZ():c.x()-f.cellX();
                // These are vertical soil faces. Retain their winding and actual normal;
                // lifting them like pavement would reopen the contact at the roof below.
                var uv=new double[]{au,-a.y(),bu,-b.y(),cu,-c.y(),cu,-c.y()};
                if(f.side()==0){
                    // Only roof-to-voxel contacts have side zero. Keep real lightmap values
                    // and record the same exterior block for background upload and relighting.
                    var at=TunnelRoofContact.exposedSample(f);
                    int light=PavementLighting.sample(at.x(),at.y(),at.z());
                    FixtureQuad.emit(v,m,a,b,c,c,appearance.color(),false,uv,
                            (consumer,matrix,point,color,luminous,u,t,x,y,z)->RoadMesh.litVertex(consumer,matrix,point,at)
                                    .color(color>>16&255,color>>8&255,color&255,255).uv(u,t)
                                    .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(x,y,z).endVertex());
                }else fixtureFace(v,m,a,b,c,c,appearance.color(),false,uv);
            }else if(appearance.texture().equals(ASPHALT))roadFace(v,m,f.a(),f.b(),f.c(),f.c(),.004,appearance.color(),.25);
            else topFace(v,m,f.a(),f.b(),f.c(),f.c(),.004,appearance.color(),f.cellX(),f.cellZ());
        }
    }
    private static void side(VertexConsumer v,Matrix4f m,Point3 a,Point3 b,double bottomA,double bottomB,double top){
        fixtureFace(v,m,a.add(new Point3(0,bottomA,0)),b.add(new Point3(0,bottomB,0)),
                b.add(new Point3(0,top,0)),a.add(new Point3(0,top,0)),0xa9a9a9);
    }
    // Shader pipelines can derive the normal from the submitted quad, overriding the vertex normal.
    private static void topFace(VertexConsumer v,Matrix4f m,Point3 a,Point3 b,Point3 c,Point3 d,double lift,int color){
        roadFace(v,m,a,b,c,d,lift,color,1);
    }
    private static void bandFace(VertexConsumer v,Matrix4f m,Point3 a,Point3 b,Point3 c,Point3 d,double lift,int color,Appearance material){
        if(RoadMesh.terrain()&&material.sprite()!=null){
            PavementExposure.partition(a,b,c,d,1,(p,q,r,s,covered)->rawTop(v,m,p,q,r,s,lift,color,0,0,1,covered,material.sprite()));
        }else roadFace(v,m,a,b,c,d,lift,color,material.texture().equals(ASPHALT)?.25:1);
    }
    private static void roadFace(VertexConsumer v,Matrix4f m,Point3 a,Point3 b,Point3 c,Point3 d,double lift,int color,double uvScale){
        if(RoadMesh.partitionsPaint(v)){
            GroundMarkingBuffer.split(a,b,c,d,(p,q,r,s)->roadFacePart(v,m,p,q,r,s,lift,color,uvScale));return;
        }
        roadFacePart(v,m,a,b,c,d,lift,color,uvScale);
    }
    private static void roadFacePart(VertexConsumer v,Matrix4f m,Point3 a,Point3 b,Point3 c,Point3 d,double lift,int color,double uvScale){
        if(!RoadMesh.terrain()){
            rawTop(v,m,a,b,c,d,lift,color,0,0,uvScale,false);return;
        }
        PavementExposure.partition(a,b,c,d,uvScale==.25?4:0,(p,q,r,s,covered)->rawTop(v,m,p,q,r,s,lift,color,0,0,uvScale,covered));
    }
    private static void topFace(VertexConsumer v,Matrix4f m,Point3 a,Point3 b,Point3 c,Point3 d,double lift,int color,int tileX,int tileZ){
        rawTop(v,m,a,b,c,d,lift,color,tileX,tileZ,1,false);
    }
    private static void rawTop(VertexConsumer v,Matrix4f m,Point3 a,Point3 b,Point3 c,Point3 d,double lift,int color,int tileX,int tileZ,double scale,boolean covered){
        var sprite=RoadMesh.terrain()&&scale==.25?PavementMaterial.sprite():null;
        rawTop(v,m,a,b,c,d,lift,color,tileX,tileZ,scale,covered,sprite);
    }
    private static void rawTop(VertexConsumer v,Matrix4f m,Point3 a,Point3 b,Point3 c,Point3 d,double lift,int color,int tileX,int tileZ,
            double scale,boolean covered,net.minecraft.client.renderer.texture.TextureAtlasSprite sprite){
        double normalY=(c.z()-a.z())*(d.x()-b.x())-(c.x()-a.x())*(d.z()-b.z());
        if(normalY<0){
            if(c.equals(d)){var originalB=b;b=c;c=originalB;d=originalB;}
            else{var originalB=b;b=d;d=originalB;}
        }
        double scaleU=scale,scaleV=scale,originU=0,originV=0;
        if(sprite!=null){
            // Shade with the block atlas. Every polygon lies inside one pavement repeat.
            int repeat=(int)Math.round(1/scale);
            tileX=repeat*(int)Math.floor((a.x()+b.x()+c.x()+d.x())/(4*repeat));
            tileZ=repeat*(int)Math.floor((a.z()+b.z()+c.z()+d.z())/(4*repeat));
            originU=sprite.getU0();originV=sprite.getV0();
            scaleU*=sprite.getU1()-originU;scaleV*=sprite.getV1()-originV;
        }
        point(v,m,a,lift,color,originU+(a.x()-tileX)*scaleU,originV+(a.z()-tileZ)*scaleV,covered);
        point(v,m,b,lift,color,originU+(b.x()-tileX)*scaleU,originV+(b.z()-tileZ)*scaleV,covered);
        point(v,m,c,lift,color,originU+(c.x()-tileX)*scaleU,originV+(c.z()-tileZ)*scaleV,covered);
        point(v,m,d,lift,color,originU+(d.x()-tileX)*scaleU,originV+(d.z()-tileZ)*scaleV,covered);
    }
    private static void point(VertexConsumer v,Matrix4f m,Point3 p,double lift,int color){
        point(v,m,p,lift,color,p.x(),p.z());
    }
    private static void point(VertexConsumer v,Matrix4f m,Point3 p,double lift,int color,double u,double t){
        point(v,m,p,lift,color,u,t,false);
    }
    private static void point(VertexConsumer v,Matrix4f m,Point3 p,double lift,int color,double u,double t,boolean covered){
        int light=PavementLighting.sample(p.x(),p.y()+lift+.025,p.z());
        // SR roofs are continuous geometry. The vanilla skylight engine only sees block opacity.
        if(covered)light=LightTexture.pack(LightTexture.block(light),Math.min(12,LightTexture.sky(light)));
        RoadMesh.litVertex(v,m,p,lift,lift+.025,covered?12:15).color((color>>16)&255,(color>>8)&255,color&255,255)
            .uv((float)u,(float)t).overlayCoords(OverlayTexture.NO_OVERLAY)
            .uv2(light).normal(m.m10(),m.m11(),m.m12()).endVertex();
    }
    private CityEditor() {}
}
