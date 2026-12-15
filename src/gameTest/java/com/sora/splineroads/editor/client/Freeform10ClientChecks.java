package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.Freeform10ClientFixture;
import com.sora.splineroads.graph.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.world.phys.Vec3;

/** Two actual independent-turn button/preview/confirm transactions on ordinary cycle roads. */
final class Freeform10ClientChecks {
    private static EditorScreen editor;
    private static int phase,ticks,view;
    private static long frame,requestedAt,confirmedAt;
    private static Point3 focus;
    private static Freeform10ClientFixture.Site site;
    private static Freeform10ClientFixture.Inspection inspection;
    private static CompletableFuture<Freeform10ClientFixture.Site> installing;
    private static CompletableFuture<Freeform10ClientFixture.Inspection> installed;
    private static final List<String> log=new ArrayList<>();
    private static final NativeTerrainReadiness terrain=new NativeTerrainReadiness();
    private static String renderWait="";
    private static void check(boolean value,String message){if(!value)throw new IllegalStateException("Freeform10 native phase="+phase+": "+message);}
    private static void next(){setPhase(phase+1);}
    private static void setPhase(int value){phase=value;ticks=0;frame=editor.renderedScreenFrames();}
    private static boolean settled(){return ticks>16&&editor.renderedScreenFrames()>frame+4;}
    private static void record(String value)throws Exception{log.add(value);Files.write(Path.of("freeform10-native-progress.txt"),log);}
    private static Object field(String name)throws Exception{var f=EditorScreen.class.getDeclaredField(name);f.setAccessible(true);return f.get(editor);}
    private static Button button(String label){return editor.children().stream().filter(c->c instanceof Button b&&b.active&&b.getMessage().getString().equals(label))
            .map(Button.class::cast).findFirst().orElseThrow(()->new IllegalStateException("Missing native button "+label+" / "+editor.message()));}
    private static void press(String label){var b=button(label);double scale=editor.height/506d;
        double x=(b.getX()+b.getWidth()*.5)*scale,y=(b.getY()+b.getHeight()*.5)*scale;editor.mouseClicked(x,y,0);editor.mouseReleased(x,y,0);}
    private static void camera(Point3 point,float yaw,float pitch,double distance)throws Exception{
        focus=point;terrain.reset();
        for(String name:List.of("yaw","pitch")){var f=EditorScreen.class.getDeclaredField(name);f.setAccessible(true);f.setFloat(editor,name.equals("yaw")?yaw:pitch);}
        var zoom=EditorScreen.class.getDeclaredField("zoom");zoom.setAccessible(true);zoom.setDouble(editor,distance);
        var pivot=EditorScreen.class.getDeclaredField("pivot");pivot.setAccessible(true);pivot.set(editor,new Vec3(point.x(),point.y(),point.z()));
        var update=EditorScreen.class.getDeclaredMethod("updateCamera");update.setAccessible(true);update.invoke(editor);
    }
    private static boolean visible(Point3 point)throws Exception{
        var xy=editor.project(point);if(xy==null||xy[0]<8||xy[0]>editor.width-8||xy[1]<8||xy[1]>editor.height-8)return false;
        var inView=EditorScreen.class.getDeclaredMethod("inView",double.class,double.class);inView.setAccessible(true);
        if(!(boolean)inView.invoke(editor,xy[0],xy[1]))return false;
        double scale=editor.height/506d,u=xy[0]/scale,v=xy[1]/scale;
        return !(u<445&&v>386)&&!(u<188&&v<240);
    }
    private static void click(Point3 point)throws Exception{
        check(visible(point),"required world point is hidden by an editor panel: "+point);
        var xy=editor.project(point);editor.mouseClicked(xy[0],xy[1],0);editor.mouseReleased(xy[0],xy[1],0);
    }
    @SuppressWarnings("unchecked")
    private static void choose(int arm)throws Exception{
        press("路口");click(site.center());press("独立近侧转弯");
        var choices=(List<SlipTurns.Choice>)field("slipChoices");var alignment=site.original().get(arm).edge().alignment();
        var choice=choices.stream().filter(c->{var road=CityEditor.surface(c.from());return road!=null&&road.segment().edge().alignment().equals(alignment);}).findFirst().orElseThrow();
        requestedAt=System.nanoTime();press(choice.label());record("Actual direction button: "+choice.label());
    }
    private static boolean previewReady()throws Exception{
        if(editor.busy()||!editor.lanePreviewReady()||editor.lanePreviewRoads.isEmpty()||editor.lanePreviewIndex==null)return false;
        check(!Boolean.TRUE.equals(field("slipError")),"native preview failed: "+editor.message());
        return true;
    }
    private static boolean localTerrainReady(Minecraft mc)throws Exception{
        boolean ready=terrain.ready(mc,editor,focus,Freeform10ClientChecks::visible);
        if(!ready)renderWait=terrain.status();return ready;
    }
    private static boolean previewRendered(Minecraft mc)throws Exception{
        // Lane previews are rendered immediately through renderForm, unlike
        // the separately budgeted interchange mesh upload. Observe actual
        // completed frames and pixels, not unused interchange-only fields.
        if(!previewReady()||!localTerrainReady(mc)||editor.renderedScreenFrames()<=frame+4)return false;int shown=0;
        for(var surface:editor.lanePreviewRoads.values()){
            var path=surface.ribbon();var nearest=path.station(Gantries.project(path,focus)).center();
            if(nearest.distance(focus)>55||!visible(nearest))continue;shown++;
        }
        return shown>0;
    }
    private static boolean worldReady(Minecraft mc,List<RoadGraph.Segment> roads)throws Exception{
        if(!localTerrainReady(mc))return false;int shown=0;
        for(var road:roads){
            var path=road.ribbon();var nearest=path.station(Gantries.project(path,focus)).center();
            if(nearest.distance(focus)>55||!visible(nearest))continue;
            var surface=CityEditor.surface(road.edge().id());
            if(surface==null||!surface.segment().equals(road)){renderWait="Waiting for authoritative client segment "+road.edge().id()+" present="+(surface!=null);return false;}
            var region=surface.region;shown++;
            if(region!=null&&!editor.batchStaticRoads()&&!region.batched){
                // Selected roads deliberately bypass the static region VBO.
                // CityEditor uploads their Surface.mesh immediately instead.
                long epoch=com.sora.splineroads.editor.ContinuousCollision.renderEpoch(mc.level);
                if(surface.mesh==null||surface.checkedEpoch!=epoch||surface.checkedSelected!=editor.selected(road.edge().id())){
                    renderWait="Waiting for individual rendered surface "+road.edge().id()+" mesh="+(surface.mesh!=null)+" epoch="+surface.checkedEpoch+"/"+epoch;return false;
                }
                continue;
            }
            if(region==null||region.mesh==null||region.work!=null||region.needsBuild()||region.lastVisibleFrame==0
                    ||region.drawPaint&&region.markings==null||region.lighting==null||region.lighting.dirty()
                    ||region.paintLighting!=null&&region.paintLighting.dirty()){
                renderWait="Waiting for static rendered region "+road.edge().id()+" region="+(region!=null)
                        +(region==null?"":" mesh="+(region.mesh!=null)+" work="+(region.work!=null)+" build="+region.needsBuild()+" batched="+region.batched);return false;
            }
        }
        renderWait="Ready actual rendered roads="+shown;
        return shown>0;
    }
    private static void readInstalled(Minecraft mc,int turns){
        var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();
        installed=server.submit(()->Freeform10ClientFixture.installed(server.getPlayerList().getPlayer(owner),site,turns));
    }
    private static boolean built(Minecraft mc,int turns)throws Exception{
        if(Boolean.TRUE.equals(field("terrainDialog"))&&!editor.busy()){
            press("确认建造");record("Confirmed the displayed terrain review for turn "+turns);return false;
        }
        if(installed==null){readInstalled(mc,turns);return false;}
        if(!installed.isDone())return false;var found=installed.join();installed=null;
        if(found==null)return false;inspection=found;
        record("Turn "+turns+" actual build completed after "+((System.nanoTime()-confirmedAt)/1_000_000)+" ms; incoming lanes="+found.arrows().size()
                +", unchanged cycle-ground samples="+found.supportSamples()+", native cycle collision samples="+found.collisionSamples());
        return true;
    }
    private static void arrowView(int arm)throws Exception{
        var arrows=inspection.arrows().stream().filter(a->a.arm()==arm).toList();
        var center=arrows.stream().map(Freeform10ClientFixture.Arrow::tip).reduce(new Point3(0,0,0),Point3::add).mul(1d/arrows.size());
        camera(center,90+arm*90,58,82);
    }
    private static void cycleView()throws Exception{
        var desired=site.center().add(new Point3(0,0,76));
        var point=inspection.cycleFloors().stream().min(Comparator.comparingDouble(p->p.distance(desired))).orElseThrow();
        camera(point,-125,37,68);
    }
    private static void capture(Minecraft mc,String name,int arm)throws Exception{
        check(localTerrainReady(mc),"native capture attempted before actual terrain was ready: "+terrain.status());
        record("Capture "+name+": "+terrain.status()+", focus="+focus);
        try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())){
            image.writeToFile(Path.of("freeform10-"+name+".png"));
            if(arm<0)return;
            for(var arrow:inspection.arrows())if(arrow.arm()==arm){
                check(visible(arrow.tip()),"arrowhead is obscured in its native capture: "+arrow);
                var xy=editor.project(arrow.tip());int x=(int)Math.round(xy[0]*image.getWidth()/editor.width),y=(int)Math.round(xy[1]*image.getHeight()/editor.height);
                boolean white=false;
                for(int dx=-2;dx<=2;dx++)for(int dy=-2;dy<=2;dy++){
                    if(x+dx<0||x+dx>=image.getWidth()||y+dy<0||y+dy>=image.getHeight())continue;
                    int color=image.getPixelRGBA(x+dx,y+dy),r=color&255,g=color>>>8&255,b=color>>>16&255;
                    if(r>160&&g>150&&b>140&&Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b))<65)white=true;
                }
                check(white,"saved arrow exists but its actual rendered arrowhead is missing: "+arrow);
                record("Rendered arrow arm="+arm+" lane="+arrow.lane()+" pixel="+x+","+y+" movements="+arrow.movements());
            }
        }
    }
    static boolean tick(Minecraft mc,Point3 origin)throws Exception{
        ticks++;if(ticks>5000)throw new IllegalStateException("Freeform10 native timed out phase="+phase+" / "+(editor==null?"":editor.message())+" / "+renderWait);
        if(ticks%400==0)record("Native wait phase="+phase+" ticks="+ticks+" / "+renderWait);
        if(phase==0){
            if(mc.screen instanceof EditorScreen old)old.onClose();editor=new EditorScreen(mc);mc.setScreen(editor);
            var center=origin.add(new Point3(1200,0,0));camera(center,0,62,190);
            var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();
            installing=server.submit(()->Freeform10ClientFixture.install(server.getPlayerList().getPlayer(owner),center));next();
        }else if(phase==1&&settled()&&installing.isDone()){
            site=installing.join();if(!worldReady(mc,site.original()))return false;
            choose(0);next();
        }else if(phase==2&&settled()&&previewReady()&&previewRendered(mc)){
            inspection=Freeform10ClientFixture.geometry(editor.lanePreviewRoads.values().stream().map(CityEditor.Surface::segment).toList(),site,1);
            record("First actual preview after "+((System.nanoTime()-requestedAt)/1_000_000)+" ms; every incoming lane keeps straight movement and ordinary cycle Y");
            var turn=inspection.roads().stream().filter(r->r.edge().form().kind()==RoadForm.Kind.CLASSIC_TURN&&r.start().socket()!=null).findFirst().orElseThrow();
            var path=turn.ribbon();camera(path.station(path.length()/2).center(),0,58,85);setPhase(20);
        }else if(phase==20&&settled()&&previewRendered(mc)){
            check(visible(focus),"first independent-turn preview is hidden by editor panels");
            capture(mc,"ordinary-first-turn-preview",-1);confirmedAt=System.nanoTime();press("确认转弯车道");setPhase(3);
        }else if(phase==3&&settled()&&built(mc,1)){
            camera(site.center(),0,62,190);next();
        }else if(phase==4&&settled()&&worldReady(mc,inspection.roads())){
            choose(1);next();
        }else if(phase==5&&settled()&&previewReady()){
            inspection=Freeform10ClientFixture.geometry(editor.lanePreviewRoads.values().stream().map(CityEditor.Surface::segment).toList(),site,2);
            record("Second actual preview after "+((System.nanoTime()-requestedAt)/1_000_000)+" ms; no zero-exit main lane with both independent turns present");
            arrowView(1);next();
        }else if(phase==6&&settled()&&previewRendered(mc)){
            capture(mc,"two-turns-arrow-preview",1);confirmedAt=System.nanoTime();press("确认转弯车道");next();
        }else if(phase==7&&settled()&&built(mc,2)){
            view=0;arrowView(view);next();
        }else if(phase==8&&settled()&&worldReady(mc,inspection.roads())){
            capture(mc,"two-turns-constructed-approach-"+view,view);
            if(++view<4){arrowView(view);ticks=0;frame=editor.renderedScreenFrames();}
            else{cycleView();next();}
        }else if(phase==9&&settled()&&worldReady(mc,inspection.roads())){
            check(visible(focus),"ordinary cycle strip is hidden in the close-up");capture(mc,"ordinary-cycle-level-constructed",-1);
            record("Both independent turns constructed through real editor controls; 12 actual arrowheads visible, ordinary cycle bands stay at Y="+site.center().y()
                    +" with "+inspection.supportSamples()+" unchanged ground cells and "+inspection.collisionSamples()+" real floor-ray checks");
            editor.onClose();next();
        }else if(phase==10&&mc.getCameraEntity()==mc.player&&mc.screen==null){
            Files.writeString(Path.of("freeform10-native-result.txt"),"PASS real ordinary-road independent-turn preview/build regression\n"+String.join("\n",log)+"\n");return true;
        }
        return false;
    }
    private Freeform10ClientChecks(){}
}
