package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.DiamondFeedbackFixture;
import com.sora.splineroads.editor.ContinuousCollision;
import com.sora.splineroads.graph.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;

/** Select both actual road levels and inspect both new templates through native editor controls. */
final class DiamondClientChecks {
    private static EditorScreen editor;
    private static int phase,ticks,templateCase;
    private static long frame;
    private static Point3 base,focus;
    private static CompletableFuture<DiamondFeedbackFixture.Site> installing;
    private static DiamondFeedbackFixture.Site site;
    private static DiamondFeedbackFixture.Inspection measured;
    private static DiamondFeedbackFixture.SurfaceInspection surfaces;
    private static CompletableFuture<List<RoadGraph.Segment>> installed;
    private static List<RoadGraph.Segment> built=List.of();
    private static int nativeView,plannedPieces;
    private static long requestedAt,previewReadyAt,confirmedAt;
    private static long lastConstructedReportAt;
    private static final List<String> log=new ArrayList<>();
    private static final NativeTerrainReadiness terrain=new NativeTerrainReadiness();
    private static int previewReadyFrames;
    private static int pickReadyFrames;
    private static long pickReadyFrame=-1;
    private static String renderWait="";
    private static void check(boolean value,String why){if(!value)throw new IllegalStateException("Diamond client phase="+phase+": "+why);}
    private static void next(){phase++;ticks=0;frame=editor.renderedScreenFrames();}
    private static boolean settled(){return ticks>15&&editor.renderedScreenFrames()>frame+4;}
    private static void record(String message)throws Exception{log.add(message);Files.write(Path.of("diamond-feedback-progress.txt"),log);}
    private static Button button(String text){return editor.children().stream().filter(c->c instanceof Button b&&b.active&&b.getMessage().getString().equals(text))
            .map(Button.class::cast).findFirst().orElseThrow(()->new IllegalStateException("Missing diamond control "+text+" / "+editor.message()));}
    private static void press(String text){var b=button(text);double scale=editor.height/506d;
        double x=(b.getX()+b.getWidth()*.5)*scale,y=(b.getY()+b.getHeight()*.5)*scale;editor.mouseClicked(x,y,0);editor.mouseReleased(x,y,0);}
    private static void camera(Point3 focus,double distance)throws Exception{
        camera(focus,0,58,distance);
    }
    private static void camera(Point3 focus,float yaw,float pitch,double distance)throws Exception{
        DiamondClientChecks.focus=focus;previewReadyFrames=0;terrain.reset();
        for(var name:List.of("yaw","pitch")){var field=EditorScreen.class.getDeclaredField(name);field.setAccessible(true);field.setFloat(editor,name.equals("yaw")?yaw:pitch);}
        var zoom=EditorScreen.class.getDeclaredField("zoom");zoom.setAccessible(true);zoom.setDouble(editor,distance);
        var pivot=EditorScreen.class.getDeclaredField("pivot");pivot.setAccessible(true);pivot.set(editor,new Vec3(focus.x(),focus.y(),focus.z()));
        var update=EditorScreen.class.getDeclaredMethod("updateCamera");update.setAccessible(true);update.invoke(editor);
    }
    private static void surfaceCamera()throws Exception{
        var view=surfaces.views().get(nativeView);camera(view.focus(),view.yaw(),view.pitch(),view.distance());
    }
    private static boolean terrainReady(Minecraft mc)throws Exception{
        boolean ready=terrain.ready(mc,editor,focus,DiamondClientChecks::visible);
        if(!ready)renderWait=terrain.status();return ready;
    }
    private static void click(Point3 point)throws Exception{
        var xy=editor.project(point);var inView=EditorScreen.class.getDeclaredMethod("inView",double.class,double.class);inView.setAccessible(true);
        check(xy!=null&&(boolean)inView.invoke(editor,xy[0],xy[1]),"Road choice hidden by the editor panels: "+point);
        editor.mouseClicked(xy[0],xy[1],0);editor.mouseReleased(xy[0],xy[1],0);
    }
    private static Object field(String name)throws Exception{var f=EditorScreen.class.getDeclaredField(name);f.setAccessible(true);return f.get(editor);}
    private static boolean preview(InterchangeLayout.Style style,int hubs)throws Exception{
        boolean geometry=!editor.busy()&&!editor.interchangePreview.isEmpty()&&editor.interchangePreviewIndex!=null
                &&editor.interchangePreview.stream().anyMatch(s->s.segment().edge().interchange()!=null&&s.segment().edge().interchange().style()==style)
                &&editor.interchangePreviewIndex.hubs().size()==hubs;
        if(!geometry||Boolean.TRUE.equals(field("inspectionRequested")))return false;
        check(((List<?>)field("issues")).isEmpty(),"Real preview returned conflicts: "+field("reasons"));
        return Boolean.TRUE.equals(field("inspectionClear"));
    }
    private static InterchangeLayout.Style templateStyle(){return templateCase<2?InterchangeLayout.Style.SPUI:InterchangeLayout.Style.DIAMOND;}
    private static String caseName(){return (templateCase<2?"single":"double")+"-"+(templateCase%2==0?"shoulder":"ordinary");}
    private static boolean templatePreview()throws Exception{
        return templateGeometry()&&preview(templateStyle(),templateCase<2?1:2);
    }
    private static boolean templateGeometry(){
        if(editor.interchangePreview.isEmpty()||editor.interchangePreviewIndex==null
                ||editor.interchangePreviewIndex.hubs().size()!=(templateCase<2?1:2)
                ||editor.interchangePreview.stream().noneMatch(s->s.segment().edge().interchange()!=null&&s.segment().edge().interchange().style()==templateStyle()))return false;
        var high=editor.interchangePreview.stream().map(s->s.segment()).filter(s->s.edge().interchange()!=null&&s.edge().interchange().name().equals("主路 1")).findFirst().orElseThrow();
        var low=editor.interchangePreview.stream().map(s->s.segment()).filter(s->s.edge().interchange()!=null&&s.edge().interchange().name().equals("主路 2")).findFirst().orElseThrow();
        var expected=templateCase%2==0?CrossSection.RoadClass.HIGHWAY:CrossSection.RoadClass.ORDINARY;
        if(high.edge().profile().roadClass()!=expected)return false;
        check(LaneTapers.lanes(low.edge().profile()).size()==LaneTapers.lanes(high.edge().profile()).size()+4,"Derived lower lane count changed");
        return true;
    }
    private static Point3 mouthView(boolean high){
        return (high?measured.upperMouths():measured.lowerMouths()).stream()
                .min(Comparator.comparingDouble(Point3::z).thenComparingDouble(Point3::x)).orElseThrow();
    }
    private static void setPhase(int value){phase=value;ticks=0;frame=editor.renderedScreenFrames();}
    private static void ordinaryUpper(){
        press("主路参数 · "+(templateCase<2?3:4)+" 条独立设置");
        for(int i=0;i<4;i++){
            var selector=editor.children().stream().filter(c->c instanceof Button b&&b.getY()==88).map(Button.class::cast).findFirst().orElseThrow();
            if(selector.getMessage().getString().startsWith("上层高架"))break;press(selector.getMessage().getString());
        }
        press("道路类型 · 高速");press("‹ 返回立交");
    }
    private static Set<?> selectedRoads()throws Exception{
        var field=EditorScreen.class.getDeclaredField("selection");field.setAccessible(true);
        return ((Map<?,?>)field.get(editor)).keySet();
    }
    private static Point3 upperPick(){return site.center().add(new Point3(20,10,4));}
    private static Point3 lowerPick(){return site.center().add(new Point3(20,0,-17));}
    private static CityEditor.Surface pickSurface(List<UUID> ids,Point3 point){
        for(var id:ids){
            var surface=CityEditor.surface(id);if(surface==null)continue;
            var path=surface.ribbon();var row=path.station(Gantries.project(path,point));
            var offset=point.sub(row.center());double across=offset.x()*row.rightX()+offset.z()*row.rightZ();
            if(Math.abs(across)<=surface.segment().edge().profile().width()/2&&row.at(across).distance(point)<.05)return surface;
        }
        return null;
    }
    private static boolean pickRegionReady(CityEditor.Surface surface){
        var region=surface==null?null:surface.region;
        return region!=null&&region.mesh!=null&&region.work==null&&!region.needsBuild()
                &&(!region.drawPaint||region.markings!=null)&&region.lastVisibleFrame>0;
    }
    private static boolean pickChunkReady(Minecraft mc,Point3 point){
        return mc.level.getChunkSource().getChunkNow((int)Math.floor(point.x())>>4,(int)Math.floor(point.z())>>4)!=null;
    }
    private static boolean existingPickReady(Minecraft mc)throws Exception{
        if(!terrainReady(mc)){pickReadyFrames=0;pickReadyFrame=-1;return false;}
        var upper=pickSurface(site.upper(),upperPick());var lower=pickSurface(site.lower(),lowerPick());
        boolean chunks=pickChunkReady(mc,upperPick())&&pickChunkReady(mc,lowerPick());
        boolean upperReady=pickRegionReady(upper),lowerReady=pickRegionReady(lower);
        renderWait="Existing pick targets: chunks="+chunks+" upper="+(upper==null?"missing":upper.segment().edge().id())
                +" lower="+(lower==null?"missing":lower.segment().edge().id())+" regions="+upperReady+","+lowerReady+" busy="+editor.busy();
        if(editor.busy()||!chunks||!upperReady||!lowerReady){pickReadyFrames=0;pickReadyFrame=-1;return false;}
        long rendered=editor.renderedScreenFrames();if(rendered!=pickReadyFrame){pickReadyFrame=rendered;pickReadyFrames++;}
        return pickReadyFrames>=4;
    }
    private static void pickDiagnostic(Minecraft mc,String stage,Point3 point)throws Exception{
        var xy=editor.project(point);var camera=mc.gameRenderer.getMainCamera();var origin=camera.getPosition();
        var text=new StringBuilder("Native pick ").append(stage).append(" phase=").append(phase)
                .append(" message=").append(editor.message()).append(" mode=").append(field("mode"))
                .append(" template=").append(field("placeTemplate")).append(" busy=").append(editor.busy())
                .append(" xray=").append(field("xray")).append(" selected=").append(selectedRoads())
                .append(" target=").append(point).append(" pixel=").append(Arrays.toString(xy))
                .append(" camera=").append(origin).append(" cameraEntity=").append(mc.getCameraEntity()==field("camera"))
                .append(" readiness=").append(renderWait);
        if(xy!=null){
            var ray=camera.getNearPlane().getPointOnPlane((float)(2*xy[0]/editor.width-1),(float)(1-2*xy[1]/editor.height)).normalize();
            var obstruction=mc.level.clip(new net.minecraft.world.level.ClipContext(origin,origin.add(ray.scale(510)),
                    net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,
                    (net.minecraft.world.entity.Entity)field("camera")));
            double reach=obstruction.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK?origin.distanceTo(obstruction.getLocation())+.02:510;
            text.append(" ray=").append(ray).append(" obstruction=").append(obstruction.getType()).append('@').append(obstruction.getLocation())
                    .append(" reach=").append(reach).append(" fullHits=").append(ContinuousCollision.roadHits(mc.level,origin,ray,510,editor::eligible))
                    .append(" clippedHits=").append(ContinuousCollision.roadHits(mc.level,origin,ray,reach,editor::eligible));
        }
        Files.writeString(Path.of("diamond-feedback-render-diagnostic.txt"),text.append('\n'),StandardOpenOption.CREATE,StandardOpenOption.APPEND);
    }
    private static boolean visible(Point3 point)throws Exception{
        var xy=editor.project(point);if(xy==null||xy[0]<6||xy[0]>=editor.width-6||xy[1]<6||xy[1]>=editor.height-6)return false;
        var inView=EditorScreen.class.getDeclaredMethod("inView",double.class,double.class);inView.setAccessible(true);
        if(!(boolean)inView.invoke(editor,xy[0],xy[1]))return false;
        double scale=editor.height/506d,u=xy[0]/scale,v=xy[1]/scale;
        return !(u>=9&&u<=445&&v>=386&&v<=452)&&!(u>=9&&u<=188&&v>=51&&v<=230);
    }
    private static boolean detailedPreview()throws Exception{
        if(!terrainReady(Minecraft.getInstance())){previewReadyFrames=0;return false;}
        if(!visible(focus)){previewReadyFrames=0;renderWait="Waiting for visible daylight terrain";return false;}
        int visible=0;
        for(var piece:editor.interchangePreview){
            var path=piece.ribbon();boolean inView=false;
            for(double d=0;d<=path.length();d+=8)if(visible(path.station(d).center())){inView=true;break;}
            if(!inView)continue;visible++;
            if(piece.mesh==null||!piece.previewComplete||piece.previewLighting==null
                    ||piece.previewLighting.dirty()){
                var template=piece.segment().edge().interchange();
                previewReadyFrames=0;renderWait="Pending visible preview "+piece.segment().edge().id()+" "+(template==null?"existing approach":template.name());return false;
            }
        }
        if(visible==0){previewReadyFrames=0;renderWait="No visible preview pieces";return false;}
        renderWait="Ready visible pieces="+visible;return ++previewReadyFrames>=4;
    }
    private static boolean constructedReady(Minecraft mc)throws Exception{
        if(!terrainReady(mc))return constructedWaiting(terrain.status()+" / "+terrainState(mc));
        if(!visible(focus))return constructedWaiting("Built focus is hidden: "+focus);int shown=0;
        for(var road:built){
            var path=road.ribbon();var nearest=path.station(Gantries.project(path,focus)).center();
            if(nearest.distance(focus)>75||!visible(nearest))continue;
            var surface=CityEditor.surface(road.edge().id());
            if(surface==null)return constructedWaiting("Built road missing from client: "+road.edge().id());
            if(!surface.segment().equals(road))return constructedWaiting("Built server/client road mismatch: "+segmentDifference(road,surface.segment()));shown++;
            var region=surface.region;
            if(region!=null&&!editor.batchStaticRoads()&&!region.batched){
                long epoch=ContinuousCollision.renderEpoch(mc.level);
                if(surface.mesh==null||surface.checkedEpoch!=epoch||surface.checkedSelected!=editor.selected(road.edge().id()))
                    return constructedWaiting("Built individual road "+road.edge().id()+" mesh="+(surface.mesh!=null)+" epoch="+surface.checkedEpoch+"/"+epoch
                            +" selected="+surface.checkedSelected+"/"+editor.selected(road.edge().id()));
                continue;
            }
            if(region==null)return constructedWaiting("Built road has no region: "+road.edge().id());
            if(region.mesh==null||region.work!=null||region.needsBuild()||region.lastVisibleFrame==0
                    ||region.drawPaint&&region.markings==null||region.lighting==null||region.lighting.dirty()
                    ||region.paintLighting!=null&&region.paintLighting.dirty())
                return constructedWaiting("Built region road="+road.edge().id()+" batchStatic="+editor.batchStaticRoads()+" batched="+region.batched
                        +" mesh="+(region.mesh!=null)+" work="+(region.work!=null)+" needsBuild="+region.needsBuild()+" visibleFrame="+region.lastVisibleFrame
                        +" drawPaint="+region.drawPaint+" markings="+(region.markings!=null)+" lighting="+(region.lighting==null?"null":region.lighting.dirty())
                        +" paintLighting="+(region.paintLighting==null?"null":region.paintLighting.dirty()));
        }
        if(shown==0)return constructedWaiting("No built road centre is visible within 75 m of "+focus);
        renderWait="Ready built pieces="+shown;return true;
    }
    private static boolean constructedWaiting(String reason)throws Exception{
        renderWait=reason;long now=System.nanoTime();
        if(lastConstructedReportAt==0||now-lastConstructedReportAt>=10_000_000_000L){
            lastConstructedReportAt=now;String line="Native SPUI built wait phase="+phase+" view="+nativeView+" ticks="+ticks+" / "+reason;
            System.out.println("[SR native diamond] "+line);record(line);
        }
        return false;
    }
    private static String terrainState(Minecraft mc){
        var state=new StringBuilder("day=").append(mc.level.getDayTime());
        for(var offset:List.of(new Point3(0,0,0),new Point3(24,0,0),new Point3(-24,0,0),new Point3(0,0,24),new Point3(0,0,-24))){
            var p=focus.add(offset);var at=BlockPos.containing(p.x(),p.y()+64,p.z());
            state.append(" [").append(at).append(" chunk=").append(mc.level.getChunkSource().getChunkNow(at.getX()>>4,at.getZ()>>4)!=null)
                    .append(" sky=").append(mc.level.getBrightness(LightLayer.SKY,at)).append(']');
        }
        return state.toString();
    }
    private static String segmentDifference(RoadGraph.Segment server,RoadGraph.Segment client)throws Exception{
        var changed=new ArrayList<String>();
        for(var part:RoadGraph.Edge.class.getRecordComponents())
            if(!Objects.equals(part.getAccessor().invoke(server.edge()),part.getAccessor().invoke(client.edge())))changed.add(part.getName());
        var expected=server.edge().interchange();var actual=client.edge().interchange();
        return server.edge().id()+" start="+server.start().equals(client.start())+" end="+server.end().equals(client.end())+" edgeFields="+changed
                +" serverFrame="+(expected==null?"none":frameBits(expected))+" clientFrame="+(actual==null?"none":frameBits(actual));
    }
    private static String frameBits(InterchangeLayout.Piece piece){return pointBits(piece.startRight())+" -> "+pointBits(piece.endRight());}
    private static String pointBits(Point3 point){
        return point==null?"null":"("+Double.toHexString(point.x())+","+Double.toHexString(point.y())+","+Double.toHexString(point.z())+")";
    }
    private static void captureSurface(Minecraft mc,boolean constructed)throws Exception{
        check(terrainReady(mc),"Native surface capture attempted before actual terrain was ready: "+terrain.status());
        var view=surfaces.views().get(nativeView);check(visible(view.focus()),"Native surface target is hidden by editor controls");
        var xy=editor.project(view.focus());int green=0;
        try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())){
            image.writeToFile(Path.of("freeform10-diamond-"+(constructed?"constructed-":"preview-")+view.name()+".png"));
            int x=(int)Math.round(xy[0]*image.getWidth()/editor.width),y=(int)Math.round(xy[1]*image.getHeight()/editor.height);
            for(int dy=-4;dy<=4;dy++)for(int dx=-4;dx<=4;dx++){
                int color=image.getPixelRGBA(x+dx,y+dy),r=color&255,g=color>>>8&255,b=color>>>16&255;
                if(g>35&&g>r*1.08&&g>b*1.03)green++;
            }
        }
        if(constructed&&view.planting())check(green>0,"Built low grass slot is absent from its unobstructed close-up");
        record("Native "+(constructed?"constructed ":"preview ")+view.name()+" daylight="+mc.level.getDayTime()+" focus="+view.focus()+" pixel="+Arrays.toString(xy)
                +" actual hub pavement overlap="+surfaces.overlapArea()+" m2, straight-paint overlap="+surfaces.paintArea()
                +" m2, roadside fixture faces clear="+surfaces.roadsideFaces()+", pier faces clear="+surfaces.pierFaces()
                +", low grass="+surfaces.plantedArea()+" m2, green pixels="+green+", "+terrain.status());
    }
    private static void readInstalled(Minecraft mc){
        var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();
        installed=server.submit(()->DiamondFeedbackFixture.installedTemplate(server.getPlayerList().getPlayer(owner),base,plannedPieces));
    }
    private static void capture(Minecraft mc,String name)throws Exception{
        check(terrainReady(mc),"Native capture attempted before actual terrain was ready: "+terrain.status());
        record("Terrain for native "+name+": "+terrain.status());
        try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())){
            image.writeToFile(Path.of("freeform9-"+name+".png"));
            if(!name.endsWith("upper-mouth"))return;
            int tested=0,painted=0;var diagnostic=new StringBuilder(name).append(' ').append(renderWait).append('\n');
            for(var piece:editor.interchangePreview){
                var road=piece.segment();if(!road.edge().interchange().name().equals("主路 1"))continue;
                var geometry=piece.interchangeGeometry(editor.interchangePreviewIndex);
                var uploaded=RoadMesh.class.getDeclaredField("uploaded");uploaded.setAccessible(true);
                var batches=piece.mesh==null?Map.of():(Map<?,?>)uploaded.get(piece.mesh);
                diagnostic.append("road=").append(road.edge().id())
                        .append(" laneMasks=").append(editor.interchangePreviewIndex.laneMasks(road.edge().id()).size())
                        .append(" mouthOpening=").append(editor.interchangePreviewIndex.mouthPaint(road.edge().id()).size())
                        .append(" uploadedPaint=").append(batches.containsKey(RoadMesh.paintMaterial()))
                        .append(" batches=").append(batches.size()).append(" form=").append(road.edge().form()==null?"none":road.edge().form().kind())
                        .append(" rawPaint=").append(geometry.paint().size()).append(" mouthPaint=").append(geometry.mouth()==null?-1:
                                geometry.mouth().quads.stream().filter(q->q.layer()==JunctionFaces.Layer.PAINT).count()).append('\n');
                double inner=Math.min(Math.abs(RampMouths.motorPaintEdge(road.edge().profile(),-1)),Math.abs(RampMouths.motorPaintEdge(road.edge().profile(),1)))-.5;
                for(var strip:geometry.paint()){
                    double across=(strip.left()+strip.right())/2;
                    if(strip.directionArrow()||Math.abs(across)>inner)continue;
                    var point=strip.a().at(across).mix(strip.b().at(across),.5).add(new Point3(0,strip.lift(),0));
                    if(!visible(point))continue;
                    var xy=editor.project(point);int x=(int)Math.round(xy[0]*image.getWidth()/editor.width),y=(int)Math.round(xy[1]*image.getHeight()/editor.height);
                    boolean ink=false;int peak=0;
                    for(int dy=-2;dy<=2;dy++)for(int dx=-2;dx<=2;dx++){
                        int color=image.getPixelRGBA(x+dx,y+dy),r=color&255,g=color>>>8&255,b=color>>>16&255;
                        peak=Math.max(peak,r);if(r>150&&g>135&&(b>125||r>b*1.25))ink=true;
                    }
                    tested++;if(ink)painted++;
                    else {
                        var vertex=strip.a().at(strip.left());
                        long key=PavementLighting.position(vertex.x(),vertex.y()+strip.lift()+.025,vertex.z(),0,0,0);
                        diagnostic.append("missing line at=").append(point).append(" pixel=").append(x).append(',').append(y).append(" peakRed=").append(peak)
                                .append(" lightStored=").append(piece.previewLighting!=null&&piece.previewLighting.contains(key))
                                .append(" light=").append(piece.previewLighting==null?-1:piece.previewLighting.value(key))
                                .append(" liveLight=").append(net.minecraft.client.renderer.LevelRenderer.getLightColor(mc.level,net.minecraft.core.BlockPos.of(key)))
                                .append(" stripHeight=").append(strip.lift()).append(" rawY=").append(strip.a().center().y()).append('\n');
                    }
                }
            }
            diagnostic.append("visible internal line samples=").append(tested).append(" with paint=").append(painted).append('\n');
            Files.writeString(Path.of("diamond-feedback-render-diagnostic.txt"),diagnostic,StandardOpenOption.CREATE,StandardOpenOption.APPEND);
            check(tested>=8&&painted>=tested*.8,"Rendered upper-road internal markings missing after ready preview: "+diagnostic);
        }
    }
    static boolean tick(Minecraft mc,Point3 origin)throws Exception{
        ticks++;if(ticks>3600)throw new IllegalStateException("Diamond native review timed out phase="+phase+" / "+(editor==null?"":editor.message())+" / "+renderWait);
        if(phase==0){
            if(mc.screen instanceof EditorScreen old)old.onClose();editor=new EditorScreen(mc);mc.setScreen(editor);
            var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();server.execute(()->DiamondFeedbackFixture.daylight(server.getPlayerList().getPlayer(owner)));
            base=origin.add(new Point3(1800,0,-1000));camera(base,220);press("自动立交");press("A · 既有主路");next();
        }else if(phase==1&&settled()){
            // Picking reads the last rendered MainCamera and has a real 510 m
            // reach. Let the remote ground arrive before clicking at close range.
            if(mc.level.getChunkSource().getChunkNow((int)Math.floor(base.x())>>4,(int)Math.floor(base.z())>>4)==null)return false;
            click(base);next();
        }else if(phase==2&&settled()&&templateGeometry()){
            measured=DiamondFeedbackFixture.verifyGeometry(editor.interchangePreview.stream().map(s->s.segment()).toList());
            check(measured.upperMouths().size()==4&&measured.lowerMouths().size()==4&&measured.laneSamples()>0&&measured.railOpenings()>=8,"Incomplete actual mouth and outside-lane inspection");
            camera(mouthView(true),95);next();
        }else if(phase==3&&settled()&&detailedPreview()){
            capture(mc,"diamond-"+caseName()+"-upper-overview");
            // At 95 m these authored 10/12 cm lines are only 0.49-0.62 px
            // wide. Horizontal strips can miss every single-sample pixel
            // centre. Keep that overview, then inspect actual paint up close.
            camera(mouthView(true),35);setPhase(30);
        }else if(phase==30&&settled()&&detailedPreview()){
            capture(mc,"diamond-"+caseName()+"-upper-mouth");camera(mouthView(false),88);setPhase(4);
        }else if(phase==4&&settled()&&detailedPreview()&&templatePreview()){
            capture(mc,"diamond-"+caseName()+"-lower-landing");
            record("Native "+caseName()+" template completed real inspection without conflicts; measured all four upper/lower joins, "+measured.laneSamples()+" actual outer-lane pavement samples and "+measured.railOpenings()+" real guardrail openings; native dashed separators exist at the upper merge mouths");
            if(templateCase%2==0){ordinaryUpper();templateCase++;setPhase(2);}
            else if(templateCase==1){press("样式列表");press("菱形");templateCase++;setPhase(2);}
            else setPhase(7);
        }else if(phase==7&&settled()){
            press("B · 模板放置");check(button("菱形")!=null,"Existing mode did not rename the retained single-point option");
            press("样式列表");long diamonds=editor.children().stream().filter(c->c instanceof Button b&&b.getMessage().getString().contains("菱形")).count();
            check(diamonds==1,"Existing mode retained both old diamond choices");press("菱形");
            var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();var center=base.add(new Point3(0,0,1500));
            installing=server.submit(()->DiamondFeedbackFixture.existing(server.getPlayerList().getPlayer(owner),center,2));camera(center,220);setPhase(80);
        }else if(phase==80&&installing.isDone()){
            // Fixture installation can take many frames. Its graph fragments
            // arrive before the remote chunks and region meshes, so begin a
            // fresh settling period only after the server has finished.
            site=installing.join();camera(site.center(),220);pickReadyFrames=0;pickReadyFrame=-1;setPhase(8);
        }else if(phase==8&&settled()&&existingPickReady(mc)){
            capture(mc,"diamond-existing-before-pick");pickDiagnostic(mc,"before upper",upperPick());click(upperPick());pickDiagnostic(mc,"after upper",upperPick());
            check(selectedRoads().size()==1&&site.upper().stream().anyMatch(selectedRoads()::contains),"First native pick did not select the upper road: "+editor.message()+" selected="+selectedRoads());next();
        }else if(phase==9&&settled()){
            // This camera looks from negative Z: the near-side carriageway is
            // visible below the deck, whereas the far-side ray crosses its shoulder.
            if(editor.busy()||!pickChunkReady(mc,lowerPick())||pickSurface(site.lower(),lowerPick())==null)return false;
            pickDiagnostic(mc,"before lower",lowerPick());click(lowerPick());pickDiagnostic(mc,"after lower",lowerPick());
            var selected=selectedRoads();
            check(selected.size()==2&&site.upper().stream().anyMatch(selected::contains)&&site.lower().stream().anyMatch(selected::contains),"Native picks did not select two distinct upper/lower roads: "+editor.message()+" selected="+selected);next();
        }else if(phase==10&&settled()&&preview(InterchangeLayout.Style.SPUI,2)){
            measured=DiamondFeedbackFixture.verifyGeometry(editor.interchangePreview.stream().map(s->s.segment()).toList());
            camera(site.center(),360);next();
        }else if(phase==11&&settled()&&detailedPreview()){
            capture(mc,"diamond-existing-two-junctions");
            var field=EditorScreen.class.getDeclaredField("pairLabels");field.setAccessible(true);var labels=(List<?>)field.get(editor);
            check(labels.stream().anyMatch(v->v.toString().contains("上层高架"))&&labels.stream().anyMatch(v->v.toString().contains("2 个路口")),"Native existing selection did not identify both levels and reuse the two ground junctions");
            record("Native upper deck and exposed lower carriageway selections resolve to the two distinct alignments; preview labels report upper/lower plus two reused intersections, with ramps outside the first/last junction");
            next();
        }else if(phase==12&&settled()){
            editor.onClose();editor=new EditorScreen(mc);mc.setScreen(editor);
            base=origin.add(new Point3(1800,0,3000));camera(base,220);press("自动立交");press("A · 既有主路");next();
        }else if(phase==13&&settled()&&terrainReady(mc)){
            requestedAt=System.nanoTime();click(base);next();
        }else if(phase==14&&settled()&&preview(InterchangeLayout.Style.SPUI,1)){
            previewReadyAt=System.nanoTime();var roads=editor.interchangePreview.stream().map(s->s.segment()).toList();
            DiamondFeedbackFixture.verifyGeometry(roads);surfaces=DiamondFeedbackFixture.verifySurfaces(roads);plannedPieces=roads.size();
            record(String.format(Locale.ROOT,"Native SPUI actual request to clear preflight: %.3f s; pieces=%d, junctions=%d, trimmed incoming roads=%d",(previewReadyAt-requestedAt)/1e9,plannedPieces,surfaces.junctions(),surfaces.trimmedRoads()));
            nativeView=0;surfaceCamera();next();
        }else if(phase==15&&settled()&&detailedPreview()){
            if(nativeView==0)record(String.format(Locale.ROOT,"Native SPUI first close-up mesh and daylight wait after preflight: %.3f s",(System.nanoTime()-previewReadyAt)/1e9));
            captureSurface(mc,false);
            if(++nativeView<surfaces.views().size()){surfaceCamera();setPhase(15);return false;}
            confirmedAt=System.nanoTime();press("确认建造");readInstalled(mc);next();
        }else if(phase==16&&settled()){
            if(Boolean.TRUE.equals(field("terrainDialog"))&&!editor.busy()){
                press("确认建造");record("Native SPUI confirmed the real terrain review");setPhase(16);return false;
            }
            if(!installed.isDone())return false;
            if(installed.join().isEmpty()){readInstalled(mc);return false;}
            built=installed.join();record(DiamondFeedbackFixture.verifySharedFrames(built));DiamondFeedbackFixture.verifyGeometry(built);surfaces=DiamondFeedbackFixture.verifySurfaces(built);
            check(surfaces.pierFaces()>0,"Built SPUI omitted its actual bridge supports from the junction-clearance inspection");
            record(String.format(Locale.ROOT,"Native SPUI confirmation to complete authoritative built group: %.3f s; actual saved pavement/paint overlaps zero, low grass %.3f m2",(System.nanoTime()-confirmedAt)/1e9,surfaces.plantedArea()));
            nativeView=0;surfaceCamera();next();
        }else if(phase==17&&settled()&&constructedReady(mc)){
            captureSurface(mc,true);
            if(++nativeView<surfaces.views().size()){surfaceCamera();setPhase(17);return false;}
            Files.writeString(Path.of("diamond-feedback-result.txt"),"PASS\n"+String.join("\n",log)+"\n");editor.onClose();return true;
        }
        return false;
    }
    private DiamondClientChecks(){}
}
