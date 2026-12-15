package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraftforge.fml.ModList;
import static com.sora.splineroads.editor.UltraTurnAccessTests.*;

/** Test-only bridge to a real Navi 1.0.1-parking-test.4 client. Never writes to Navi's network. */
public final class UltraNaviAccess {
    private static final String PREFIX="dev.sora.soranav.";
    private static final List<String> failures=new ArrayList<>();
    private static long started,requested,lastReport,previousSr=-1;
    private static int previousNavi=-1;
    private static boolean phaseClosed;
    private static Class<?> state,router,network,transition,point,options;
    private static Method navigate,route;
    private static void log(String s)throws Exception{
        System.out.println("ULTRA_NAVI "+s);
        Files.writeString(Path.of("ultra-navi-routes.log"),s+System.lineSeparator(),StandardOpenOption.CREATE,StandardOpenOption.APPEND);
    }
    private static void init()throws Exception{
        var version=ModList.get().getModContainerById("soranav").orElseThrow().getModInfo().getVersion().toString();
        if(!version.equals("1.0.1-parking-test.4"))throw new IllegalStateException("Unexpected Navi "+version);
        state=Class.forName(PREFIX+"client.NavState");
        router=Class.forName(PREFIX+"core.Router");
        network=Class.forName(PREFIX+"core.NavData$Network");
        transition=Class.forName(PREFIX+"core.NavData$Transition");
        point=Class.forName(PREFIX+"core.NavData$Point");
        options=Class.forName(PREFIX+"core.NavData$Options");
        navigate=router.getMethod("isNavigableMovement",network,transition);
        route=router.getMethod("route",network,point,point,options);
        log("mod=soranav version="+version+" RoadAccess="+RoadAccess.VERSION+" source=NavState.network entry=Router.route");
    }
    private static Object get(Object o,String name)throws Exception{
        return o.getClass().getField(name).get(o);
    }
    private static Object current(String field)throws Exception{return state.getField(field).get(null);}
    private static Object point(Point3 p)throws Exception{
        return point.getConstructor(double.class,double.class,double.class).newInstance(p.x(),p.y(),p.z());
    }
    private static String source(Object net,String id)throws Exception{
        var road=((Map<?,?>)get(net,"roads")).get(id);
        return road==null?"":String.valueOf(get(road,"sourceId"));
    }
    private static boolean movement(Object net,Object step,UUID from,UUID to)throws Exception{
        return step!=null&&Boolean.FALSE.equals(get(step,"fromForward"))&&Boolean.TRUE.equals(get(step,"toForward"))
            &&source(net,(String)get(step,"fromRoad")).equals(from.toString())
            &&source(net,(String)get(step,"toRoad")).equals(to.toString());
    }
    private static Set<String> movements(Object net,int site,int arm,boolean report)throws Exception{
        var choices=new TreeSet<String>();
        for(var t:(List<?>)get(net,"transitions")){
            if(!source(net,(String)get(t,"fromRoad")).equals(edge(site,arm).toString())||(boolean)get(t,"fromForward"))continue;
            var kind=(String)get(t,"turn");
            var lanes=(List<?>)get(t,"lanes");
            boolean usable=(boolean)navigate.invoke(null,net,t);
            if(report)log("site="+site+" arm="+arm+" turn="+kind+" to="+source(net,(String)get(t,"toRoad"))
                +" navLanes="+lanes+" directions="+get(t,"laneDirections")+" usable="+usable);
            if(!usable)continue;
            if("UTURN".equals(kind)&&!movement(net,t,edge(site,arm),edge(site,arm)))throw new IllegalStateException("Incorrect U-turn target");
            if(lanes.contains(1))choices.add(kind);
            if("UTURN".equals(kind)&&!lanes.equals(List.of(1)))throw new IllegalStateException("Incorrect U-turn lane "+lanes);
        }
        return choices;
    }
    private static void verify(boolean condition,String message)throws Exception{
        if(!condition){failures.add(message);log("MISMATCH "+message);}
    }
    private static RoadAccess.Lane lane(RoadAccess.Snapshot graph,UUID road,String band,boolean forward){
        return graph.lanes().stream().filter(l->l.edge().equals(road)&&l.band().equals(band)&&l.forward()==forward).findFirst().orElseThrow();
    }
    /** Probe actual coordinates on opposite carriageways. Keep every answer, including any opposite-side fallback. */
    private static void drive(RoadAccess.Snapshot graph,Object net,int site,int arm,int target,String turn,boolean permitted)throws Exception{
        var from=edge(site,arm);var to=edge(site,target);
        var a=lane(graph,from,site==6?"lane_1":"reverse",false);
        var b=lane(graph,to,site==6?"lane_2":"forward",true);
        var start=a.start().mix(a.end(),.40);
        var finish=b.start().mix(b.end(),.82);
        var result=route.invoke(null,net,point(start),point(finish),options.getConstructor().newInstance());
        var description=new ArrayList<String>();boolean used=false;
        for(var step:(List<?>)get(result,"steps")){
            var exit=get(step,"exit");
            description.add(source(net,(String)get(step,"roadId"))+"/"+get(step,"forward")+"/"+(exit==null?"end":get(exit,"turn")));
            if(movement(net,exit,from,to)&&turn.equals(get(exit,"turn")))used=true;
        }
        boolean success=(boolean)result.getClass().getMethod("success").invoke(result);
        log("route site="+site+" arm="+arm+" to="+target+" query="+turn+" allowed="+permitted+" start="+start+" finish="+finish+
            " success="+success+" used="+used+" opposite="+get(result,"destinationOppositeSide")+" length="+get(result,"length")+
            " steps="+description+" code="+get(result,"failureCode")+" message="+get(result,"message"));
        verify(permitted?success&&used:!used,"route site="+site+" arm="+arm+" turn="+turn+" allowed="+permitted);
    }
    public static boolean tick(boolean closed,UUID crossEdge,String inLane,String outLane)throws Exception{
        if(state==null)init();
        long now=System.currentTimeMillis();
        if(started==0||phaseClosed!=closed){phaseClosed=closed;started=now;requested=lastReport=0;}
        var graph=RoadAccess.snapshot(Minecraft.getInstance().level).orElse(null);
        var cross=new RoadGraph.TurnKey(RoadGraph.Edge.port(crossEdge,true),inLane,RoadGraph.Edge.port(crossEdge,true),outLane);
        boolean ready=graph!=null&&graph.revision()>previousSr&&graph.turns().stream().anyMatch(t->t.key().equals(cross)&&t.enabled()!=closed);
        int rev=(int)current("networkRevision");
        boolean report=now-lastReport>4000;
        if(report){
            log("closed="+closed+" apiReady="+ready+" NaviRevision="+rev+" status="+current("syncStatus"));lastReport=now;
        }
        if(now-started>30000)throw new IllegalStateException("Navi sync timeout "+current("status")+" / "+current("syncStatus"));
        if(!ready||!(boolean)state.getMethod("ready").invoke(null))return false;
        if(requested==0){
            requested=now;
            state.getMethod("refreshSr",boolean.class).invoke(null,true);
            return false;
        }
        var net=current("network");if(net==null||rev<=previousNavi)return false;
        var actual=movements(net,2,0,report);
        if(report)log("pending cross="+actual+" roads="+((Map<?,?>)get(net,"roads")).size()+" diagnostics="+get(net,"diagnostics"));
        if(actual.isEmpty()||actual.contains("UTURN")==closed)return false;
        log("phase="+(closed?"closed":"open")+" SRRevision="+graph.revision()+" NaviRevision="+rev+
            " roads="+((Map<?,?>)get(net,"roads")).size()+" transitions="+((List<?>)get(net,"transitions")).size());
        verify(movements(net,1,0,true).equals(Set.of("STRAIGHT","RIGHT")),"circled approach");
        verify(movements(net,1,1,true).equals(Set.of("STRAIGHT","LEFT","UTURN")),"opposite T approach");
        verify(movements(net,2,0,true).equals(closed?Set.of("STRAIGHT","LEFT","RIGHT"):Set.of("STRAIGHT","LEFT","RIGHT","UTURN")),"cross approach");
        verify(movements(net,6,0,true).equals(Set.of("UTURN")),"dedicated lane");
        drive(graph,net,1,0,0,"UTURN",false);
        drive(graph,net,1,1,1,"UTURN",true);
        drive(graph,net,2,0,0,"UTURN",!closed);
        drive(graph,net,2,0,2,"LEFT",true);
        drive(graph,net,6,0,0,"UTURN",true);
        previousSr=graph.revision();previousNavi=rev;
        log("phaseComplete closed="+closed+" mismatches="+failures.size());
        if(closed&&!failures.isEmpty())throw new IllegalStateException("Navi route mismatches "+failures);
        return true;
    }
    private UltraNaviAccess(){}
}
