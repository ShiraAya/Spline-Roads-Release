package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.*;
import net.minecraft.client.gui.GuiGraphics;
import java.util.*;

/** Top-down editing uses the actual port and lane keys submitted to the server. */
final class LaneConnectionPanel {
    private final EditorScreen ui;
    private final Map<RoadGraph.TurnKey,Boolean> changes=new LinkedHashMap<>();
    private record Lane(UUID port,String id,boolean entering){}
    private final Map<Lane,Point3> points=new LinkedHashMap<>();
    private Lane source;
    private double zoom,x0,y0;
    private static final int ENTRY=0xff64d9f1,EXIT=0xff85e49b,SELECT=0xffffd774;
    LaneConnectionPanel(EditorScreen ui){this.ui=ui;}
    void open(){changes.clear();points.clear();source=null;ui.setMessage("先选青色驶入点，再点绿色驶出点");}
    void controls(){
        int x=ui.logicalWidth()-205;
        var hub=ui.selectedHub();
        if(source!=null&&hub!=null){
            int index=0;
            for(String movement:List.of("直行","左转","右转","掉头")){
                var targets=hub.options().stream().filter(t->from(t).equals(source)&&t.movement().equals(movement)).toList();
                boolean permitted=targets.stream().anyMatch(t->changes.getOrDefault(t.key(),t.enabled()));
                ui.control(x+90*(index%2),211+26*(index/2),86,23,movement+(permitted?" ✓":""),permitted,()->{
                    if(permitted)for(var target:targets)update(target,false);
                    else{
                        var automatic=targets.stream().filter(RoadJunctions.Turn::automatic).toList();
                        for(var target:automatic.isEmpty()?targets:automatic)update(target,true);
                    }
                    ui.laneDraftChanged();
                }).active=!targets.isEmpty();index++;
            }
        }
        boolean repaint=changes.isEmpty()&&ui.classicLaneGroup(hub);
        String action=ui.lanePreviewReady()?"确认保存":repaint?"预览重绘路口":"预览变更";
        ui.control(x,272,180,28,action,true,()->ui.previewLaneRules(changes)).active=!ui.busy()&&(repaint||!changes.isEmpty());
        ui.control(x,311,180,25,"撤回本次修改",false,()->{open();ui.laneDraftChanged();ui.setMessage("已恢复当前路口配置");}).active=!changes.isEmpty();
    }
    private void update(RoadJunctions.Turn turn,boolean allowed){
        if(allowed==turn.enabled())changes.remove(turn.key());else changes.put(turn.key(),allowed);
    }
    private int px(Point3 p){return (int)Math.round(x0+p.x()*zoom);}
    private int py(Point3 p){return (int)Math.round(y0+p.z()*zoom);}
    private void line(GuiGraphics g,int x,int y,int endX,int endY,double w,int color){
        var pose=g.pose();pose.pushPose();pose.translate(x,y,0);
        pose.mulPose(com.mojang.math.Axis.ZP.rotation((float)Math.atan2(endY-y,endX-x)));
        int thickness=Math.max(1,(int)Math.ceil(w));
        g.fill(0,-thickness/2,(int)Math.ceil(Math.hypot(endX-x,endY-y)),(thickness+1)/2,color);pose.popPose();
    }
    private Lane from(RoadJunctions.Turn t){return new Lane(t.key().from(),t.key().lane(),true);}
    private Lane to(RoadJunctions.Turn t){return new Lane(t.key().to(),t.key().target(),false);}
    void draw(GuiGraphics g){
        int w=ui.logicalWidth(),right=w-217,mapWidth=right-25;
        EditorStyle.box(g,10,50,mapWidth,370,EditorStyle.PANEL,EditorStyle.LINE);
        EditorStyle.box(g,right,50,207,ui.rightPanelHeight(50),EditorStyle.PANEL,EditorStyle.LINE);
        EditorStyle.label(g,"逐车道连接图",right+12,66,1.45f,EditorStyle.TEXT);
        EditorStyle.label(g,"● 驶入车道",right+12,104,1.15f,ENTRY);
        EditorStyle.label(g,"● 驶出车道",right+12,126,1.15f,EXIT);
        EditorStyle.label(g,source==null?"点选一个驶入点":"点驶出点可接通或断开",right+12,166,1f,EditorStyle.TEXT);
        EditorStyle.label(g,"已改 "+changes.size()+" 条连接",right+12,187,1f,EditorStyle.MUTED);
        EditorStyle.label(g,ui.message(),16,436,1f,EditorStyle.TEXT);
        var hub=ui.selectedHub();points.clear();if(hub==null)return;
        var center=hub.node().position();double extent=12;
        for(var turn:hub.options()){
            points.putIfAbsent(from(turn),turn.a());points.putIfAbsent(to(turn),turn.b());
            for(var p:List.of(turn.a(),turn.b()))extent=Math.max(extent,Math.max(Math.abs(p.x()-center.x()),Math.abs(p.z()-center.z())));
        }
        zoom=Math.min(mapWidth-24,342)/(2*(extent+8));x0=10+mapWidth/2d-center.x()*zoom;y0=235-center.z()*zoom;
        for(var id:hub.cuts().keySet()){
            var obj=CityEditor.surface(id);if(obj==null)continue;
            var road=obj.segment();var arm=RoadJunctions.Arm.at(road,hub.node());
            double cut=hub.cuts().get(id);var ray=new Point3(arm.x(),0,arm.z());
            var end=center.add(ray.mul(cut+7));
            line(g,px(center),py(center),px(end),py(end),road.edge().profile().width()*zoom,0xff42545b);
        }
        for(var id:hub.cuts().keySet()){
            var obj=CityEditor.surface(id);if(obj==null)continue;
            var road=obj.segment();var arm=RoadJunctions.Arm.at(road,hub.node());double cut=hub.cuts().get(id);
            var station=obj.ribbon().station(arm.starts()?cut:obj.ribbon().length()-cut);
            var ray=new Point3(arm.x(),0,arm.z());var profile=road.edge().profile();double x=-profile.width()/2;
            for(var band:profile.bands()){
                if(band.kind()==CrossSection.Kind.PLANTING||band.kind()==CrossSection.Kind.BARRIER){
                    var mid=station.at(x+band.width()/2);var end=mid.add(ray.mul(7));
                    line(g,px(mid),py(mid),px(end),py(end),band.width()*zoom,band.kind()==CrossSection.Kind.PLANTING?0xff64846d:0xffadb9b7);
                }
                var edge=station.at(x);
                for(int d=0;d<7;d+=3){
                    var p=edge.add(ray.mul(d));var q=edge.add(ray.mul(d+1.6));
                    line(g,px(p),py(p),px(q),py(q),1,0xffa2b6b9);
                }
                x+=band.width();
            }
        }
        for(var t:hub.options())if(from(t).equals(source)&&changes.getOrDefault(t.key(),t.enabled())){
            var last=t.a();for(int step=1;step<=14;step++){
                double f=step/14d;var p=t.a().mix(center,f).mix(center.mix(t.b(),f),f);
                line(g,px(last),py(last),px(p),py(p),2,SELECT);last=p;
            }
        }
        var rays=new HashMap<UUID,Point3>();
        for(var id:hub.cuts().keySet()){
            var road=CityEditor.surface(id);if(road==null)continue;
            var arm=RoadJunctions.Arm.at(road.segment(),hub.node());
            rays.put(TrafficSignals.port(arm),new Point3(arm.x(),0,arm.z()));
        }
        for(var entry:points.entrySet()){
            var p=entry.getValue();int x=px(p),y=py(p),c=entry.getKey().equals(source)?SELECT:entry.getKey().entering?ENTRY:EXIT;
            g.fill(x-6,y-6,x+7,y+7,0xff17262b);g.fill(x-5,y-5,x+6,y+6,c);
            var ray=rays.get(entry.getKey().port());if(ray==null)continue;
            int sign=entry.getKey().entering()?-1:1;
            var pose=g.pose();pose.pushPose();pose.translate(x+.5,y+.5,0);
            pose.mulPose(com.mojang.math.Axis.ZP.rotation((float)Math.atan2(sign*ray.z(),sign*ray.x())));
            g.fill(-4,-1,3,1,0xff15272d);
            for(int j=0;j<4;j++)g.fill(j,-3+j,j+1,4-j,0xff15272d);
            pose.popPose();
        }
    }
    void click(double x,double y){
        Lane closest=null;double best=100;
        for(var entry:points.entrySet()){
            double dx=px(entry.getValue())-x,dy=py(entry.getValue())-y,d=dx*dx+dy*dy;
            if(d<best){best=d;closest=entry.getKey();}
        }
        if(closest==null)return;
        if(closest.entering){source=closest;ui.redraw();return;}
        var hub=ui.selectedHub();if(source==null||hub==null)return;
        for(var turn:hub.options())if(from(turn).equals(source)&&to(turn).equals(closest)){
            boolean next=!changes.getOrDefault(turn.key(),turn.enabled());
            update(turn,next);
            ui.laneDraftChanged();return;
        }
    }
}
