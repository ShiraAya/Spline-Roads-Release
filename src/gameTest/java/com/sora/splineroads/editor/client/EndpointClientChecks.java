package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.EndpointFeedbackFixture;
import com.sora.splineroads.editor.GraphStorage;
import com.sora.splineroads.graph.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.world.phys.Vec3;

/** Real A-mode selection, completed inspection and construction at the reported skew crossing. */
final class EndpointClientChecks {
    private static EditorScreen editor;
    private static int phase,ticks,view,plannedInterchangeCount;
    private static long frame;
    private static CompletableFuture<EndpointFeedbackFixture.Site> installing;
    private static CompletableFuture<List<RoadGraph.Segment>> installed;
    private static CompletableFuture<List<RoadGraph.Segment>> original;
    private static EndpointFeedbackFixture.Site site;
    private static List<RoadGraph.Segment> approaches;
    private static final List<String> log=new ArrayList<>();
    private static final NativeTerrainReadiness terrain=new NativeTerrainReadiness();
    private static Point3 focus;
    private static void check(boolean value,String why){if(!value)throw new IllegalStateException("Endpoint client phase="+phase+": "+why);}
    private static void next(){phase++;ticks=0;frame=editor.renderedScreenFrames();}
    private static boolean settled(){return ticks>20&&editor.renderedScreenFrames()>frame+4;}
    private static void record(String message)throws Exception{log.add(message);Files.write(Path.of("endpoint-feedback-progress.txt"),log);}
    private static Object field(String name)throws Exception{var f=EditorScreen.class.getDeclaredField(name);f.setAccessible(true);return f.get(editor);}
    private static Button button(String text){return editor.children().stream().filter(c->c instanceof Button b&&b.active&&b.getMessage().getString().equals(text))
            .map(Button.class::cast).findFirst().orElseThrow(()->new IllegalStateException("Missing endpoint control "+text+" / "+editor.message()));}
    private static void press(String text){var b=button(text);double scale=editor.height/506d;
        double x=(b.getX()+b.getWidth()*.5)*scale,y=(b.getY()+b.getHeight()*.5)*scale;editor.mouseClicked(x,y,0);editor.mouseReleased(x,y,0);}
    private static void camera(Point3 focus,float yaw,double distance)throws Exception{
        EndpointClientChecks.focus=focus;terrain.reset();
        for(var name:List.of("yaw","pitch")){var f=EditorScreen.class.getDeclaredField(name);f.setAccessible(true);f.setFloat(editor,name.equals("yaw")?yaw:58);}
        var zoom=EditorScreen.class.getDeclaredField("zoom");zoom.setAccessible(true);zoom.setDouble(editor,distance);
        var pivot=EditorScreen.class.getDeclaredField("pivot");pivot.setAccessible(true);pivot.set(editor,new Vec3(focus.x(),focus.y(),focus.z()));
        var update=EditorScreen.class.getDeclaredMethod("updateCamera");update.setAccessible(true);update.invoke(editor);
    }
    private static void click(Point3 point)throws Exception{
        var xy=editor.project(point);var inView=EditorScreen.class.getDeclaredMethod("inView",double.class,double.class);inView.setAccessible(true);
        check(xy!=null&&(boolean)inView.invoke(editor,xy[0],xy[1]),"Road choice hidden by the editor panels: "+point);
        editor.mouseClicked(xy[0],xy[1],0);editor.mouseReleased(xy[0],xy[1],0);
    }
    private static Set<?> selected()throws Exception{return ((Map<?,?>)field("selection")).keySet();}
    private static Point3 lowerPick(){return site.center().add(new Point3(100*Math.cos(Math.toRadians(75)),0,100*Math.sin(Math.toRadians(75))));}
    private static boolean preview()throws Exception{
        if(editor.busy()||editor.interchangePreview.isEmpty()||Boolean.TRUE.equals(field("inspectionRequested")))return false;
        if(editor.interchangePreview.stream().noneMatch(s->s.segment().edge().interchange()!=null&&s.segment().edge().interchange().style()==InterchangeLayout.Style.CLOVERLEAF))return false;
        check(((List<?>)field("issues")).isEmpty(),"Real completed 75-degree preflight returned conflicts: "+field("reasons"));
        return Boolean.TRUE.equals(field("inspectionClear"));
    }
    private static void approachView(int index)throws Exception{
        var road=approaches.get(index);var path=road.ribbon();var direction=road.end().position().sub(road.start().position());
        float yaw=(float)Math.toDegrees(Math.atan2(-direction.z(),direction.x()));
        camera(path.station(path.length()/2).center(),yaw,105);
    }
    private static boolean terrainReady(Minecraft mc)throws Exception{return terrain.ready(mc,editor,focus,EndpointClientChecks::visible);}
    private static boolean visible(Point3 point)throws Exception{
        var xy=editor.project(point);if(xy==null||xy[0]<8||xy[0]>editor.width-8||xy[1]<8||xy[1]>editor.height-8)return false;
        var inView=EditorScreen.class.getDeclaredMethod("inView",double.class,double.class);inView.setAccessible(true);
        if(!(boolean)inView.invoke(editor,xy[0],xy[1]))return false;
        double scale=editor.height/506d,u=xy[0]/scale,v=xy[1]/scale;
        return !(u<445&&v>386)&&!(u<188&&v<240);
    }
    private static void capture(Minecraft mc,String name)throws Exception{
        check(terrainReady(mc),"Native endpoint capture attempted before actual terrain was ready: "+terrain.status());
        try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())){image.writeToFile(Path.of("freeform9-"+name+".png"));}
        record("Terrain for native "+name+": "+terrain.status());
    }
    private static boolean builtApproachVisible(Minecraft mc)throws Exception{
        if(!terrainReady(mc))return false;
        var expected=approaches.get(view);var surface=CityEditor.surface(expected.edge().id());
        if(surface==null||!surface.segment().equals(expected))return false;
        var center=surface.ribbon().station(surface.ribbon().length()/2).center();
        if(mc.level.getChunkSource().getChunkNow((int)Math.floor(center.x())>>4,(int)Math.floor(center.z())>>4)==null)return false;
        var region=surface.region;
        return region!=null&&region.mesh!=null&&region.work==null&&!region.needsBuild()
                &&(!region.drawPaint||region.markings!=null)&&region.lastVisibleFrame>0;
    }
    private static void readInstalled(Minecraft mc){
        var server=mc.getSingleplayerServer();installed=server.submit(()->{
            var graph=GraphStorage.in(server.overworld()).graph;
            if(original.join().stream().anyMatch(s->s.equals(graph.segment(s.edge().id()))))return List.<RoadGraph.Segment>of();
            var roads=graph.edges().stream().map(e->graph.segment(e.id())).toList();
            long built=roads.stream().filter(s->s.edge().interchange()!=null&&s.edge().interchange().style()==InterchangeLayout.Style.CLOVERLEAF).count();
            return built>=plannedInterchangeCount&&EndpointFeedbackFixture.approaches(roads).size()==4?roads:List.<RoadGraph.Segment>of();
        });
    }
    static boolean tick(Minecraft mc,Point3 origin)throws Exception{
        ticks++;if(ticks>12000)throw new IllegalStateException("Endpoint native review timed out phase="+phase+" / "+(editor==null?"":editor.message())+" / "+terrain.status());
        if(phase==0){
            if(mc.screen instanceof EditorScreen old)old.onClose();editor=new EditorScreen(mc);mc.setScreen(editor);
            var center=origin.add(new Point3(3000,0,1800));camera(center,0,220);press("自动立交");press("样式列表");press("苜蓿叶");
            if(!Boolean.TRUE.equals(field("adjustEndpoints")))press("自动调整端点 · 关");
            var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();
            installing=server.submit(()->{
                var player=server.getPlayerList().getPlayer(owner);var level=player.serverLevel();
                level.getGameRules().getRule(net.minecraft.world.level.GameRules.RULE_DAYLIGHT).set(false,server);level.setDayTime(6000);
                return EndpointFeedbackFixture.install(player,center);
            });next();
        }else if(phase==1&&settled()&&installing.isDone()){
            site=installing.join();
            // Wait for the segment actually being picked. Far work pieces can
            // be outside the native camera's streamed chunk radius by design.
            if(CityEditor.surface(site.first().get(site.first().size()/2))==null)return false;
            var server=mc.getSingleplayerServer();original=server.submit(()->{
                var graph=GraphStorage.in(server.overworld()).graph;
                return java.util.stream.Stream.concat(site.first().stream(),site.second().stream()).map(graph::segment).toList();
            });
            click(site.center().add(new Point3(40,10,3)));check(selected().size()==1&&site.first().stream().anyMatch(selected()::contains),"First actual click did not select the upper main road");
            camera(lowerPick(),0,190);next();
        }else if(phase==2&&settled()){
            if(CityEditor.surface(site.second().get(site.second().size()/2+1))==null)return false;
            click(lowerPick());var ids=selected();check(ids.size()==2&&site.first().stream().anyMatch(ids::contains)&&site.second().stream().anyMatch(ids::contains),"Actual native picks did not select both skew roads");next();
        }else if(phase==3&&settled()&&preview()){
            var roads=editor.interchangePreview.stream().map(s->s.segment()).toList();EndpointFeedbackFixture.verifyApproaches(roads,true);
            plannedInterchangeCount=(int)roads.stream().filter(s->s.edge().interchange()!=null&&s.edge().interchange().style()==InterchangeLayout.Style.CLOVERLEAF).count();
            approaches=EndpointFeedbackFixture.approaches(roads).stream().sorted(Comparator.comparingDouble(s->s.start().position().x())).toList();
            record("Actual A-mode 75-degree existing-road selection and complete inspection passed without a conflict; four exterior approaches retain their width and tangent, with no sideways wave");
            approachView(0);next();
        }else if(phase==4&&settled()&&terrainReady(mc)){
            capture(mc,"existing-skew-approach-"+(view+1));
            if(++view<4){approachView(view);ticks=0;frame=editor.renderedScreenFrames();}
            else{camera(site.center(),0,450);next();}
        }else if(phase==5&&settled()&&terrainReady(mc)){
            capture(mc,"existing-skew-inspection-clear");press("确认建造");readInstalled(mc);next();
        }else if(phase==6&&settled()&&installed.isDone()){
            if(installed.join().isEmpty()){readInstalled(mc);return false;}
            var server=mc.getSingleplayerServer();installed=server.submit(()->{
                var graph=GraphStorage.in(server.overworld()).graph;
                check(original.join().stream().noneMatch(s->s.equals(graph.segment(s.edge().id()))),"Commit retained superseded road geometry underneath the new cloverleaf");
                var roads=graph.edges().stream().map(e->graph.segment(e.id())).toList();EndpointFeedbackFixture.verifyApproaches(roads,true);return roads;
            });next();
        }else if(phase==7&&settled()&&installed.isDone()){
            approaches=EndpointFeedbackFixture.approaches(installed.join()).stream().sorted(Comparator.comparingDouble(s->s.start().position().x())).toList();
            record("Native confirmation committed the fitted interchange, replaced the superseded source geometry (including retained edge identities), and preserved the four continuous exterior approaches in the authoritative world graph");
            view=0;approachView(view);next();
        }else if(phase==8&&settled()&&builtApproachVisible(mc)){
            capture(mc,"existing-skew-constructed-approach-"+(view+1));
            if(++view<4){approachView(view);ticks=0;frame=editor.renderedScreenFrames();return false;}
            record("All four committed approaches were inspected again after their current world meshes and lane markings became visible");
            Files.writeString(Path.of("endpoint-feedback-result.txt"),"PASS\n"+String.join("\n",log)+"\n");editor.onClose();return true;
        }
        return false;
    }
    private EndpointClientChecks(){}
}
