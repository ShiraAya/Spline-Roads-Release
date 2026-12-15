package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.ContinuousCollision;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

final class SignalPanel {
    private final EditorScreen ui;
    private List<RoadJunctions.Hub> hubs=List.of();
    private List<RoadJunctions.Arm> arms=List.of();
    private final Map<UUID,TrafficSignals.Mount> mounts=new HashMap<>();
    private int selected,approach,laneIndex;
    private boolean enabled;
    private final String[] values=new String[4];
    private static final String[] LABELS={"绿灯","黄灯","全红","时差"};
    SignalPanel(EditorScreen ui){this.ui=ui;}
    void open(){
        var surface=ui.inspected();if(surface==null)return;
        var id=surface.segment().edge().id();
        hubs=ContinuousCollision.hubs(Minecraft.getInstance().level).stream().filter(h->h.cuts().containsKey(id))
            .sorted(Comparator.comparing(h->!h.node().id().equals(surface.segment().start().id()))).toList();
        var focused=ui.selectedHub();int at=focused==null?-1:hubs.indexOf(focused);
        if(!hubs.isEmpty())select(Math.max(0,at));
    }
    private void select(int index){
        selected=index;approach=0;var hub=hubs.get(index);var saved=hub.node().signals();
        arms=TrafficSignals.approaches(hub,id->{var s=CityEditor.surface(id);return s==null?null:s.segment();});
        mounts.clear();for(int i=0;i<arms.size();i++){
            var arm=arms.get(i);var port=TrafficSignals.port(arm);
            mounts.put(port,saved.mounts().getOrDefault(port,new TrafficSignals.Mount(i%8,hub.cuts().get(arm.segment().edge().id()))));
        }
        enabled=saved.enabled();int[] times={saved.green(),saved.yellow(),saved.allRed(),saved.offset()};
        for(int i=0;i<values.length;i++)values[i]=Integer.toString(times[i]);
        ui.redraw();
    }
    void controls(int r){
        for(int i=0;i<hubs.size();i++){
            int k=i;var p=hubs.get(i).node().position();
            ui.control(17,94+i*32,151,26,String.format(Locale.ROOT,"路口  %.0f, %.0f",p.x(),p.z()),selected==k,()->select(k));
        }
        if(hubs.isEmpty())return;
        ui.control(r+14,97,189,26,enabled?"控制方式 · 信号灯":"控制方式 · 无信号灯",enabled,()->{enabled=!enabled;ui.redraw();});
        for(int i=0;i<values.length;i++){int k=i;ui.field(r+14+(i%2)*96,153+(i/2)*54,89,values[i],LABELS[i]+" (秒)").setResponder(v->values[k]=v);}
        if(!arms.isEmpty()){
            var arm=arms.get(approach);var port=TrafficSignals.port(arm);var mount=mounts.get(port);
            String label=Math.abs(arm.x())>Math.abs(arm.z())?(arm.x()>0?"东":"西"):(arm.z()>0?"南":"北");
            ui.control(r+14,256,91,26,label+"侧入口 "+(approach+1),false,()->{approach=(approach+1)%arms.size();ui.redraw();});
            ui.control(r+110,256,92,26,"相位 "+(mount.phase()+1),false,()->{mounts.put(port,new TrafficSignals.Mount((mount.phase()+1)%8,mount.meters(),mount.crossing(),mount.leftLanes()));ui.redraw();});
            var left=hubs.get(selected).turns().stream().filter(t->t.key().from().equals(port)&&(t.movement().equals("左转")||t.movement().equals("掉头"))).map(t->t.key().lane()).distinct().sorted().toList();
            if(!left.isEmpty()){
                String lane=left.get(Math.floorMod(laneIndex,left.size()));
                ui.control(r+14,292,91,23,"车道 "+(Math.floorMod(laneIndex,left.size())+1),false,()->{laneIndex++;ui.redraw();});
                ui.control(r+110,292,92,23,mount.leftLanes().contains(lane)?"左转专放":"随车道放行",false,()->{
                    var lanes=new HashSet<>(mount.leftLanes());if(!lanes.remove(lane))lanes.add(lane);
                    mounts.put(port,new TrafficSignals.Mount(mount.phase(),mount.meters(),mount.crossing(),lanes));ui.redraw();
                });
            }
            if(TrafficSignals.slowPath(arm.segment().edge().profile()))ui.control(r+14,325,188,23,mount.crossing()?"人行横道 · 开":"人行横道 · 关",mount.crossing(),()->{
                mounts.put(port,new TrafficSignals.Mount(mount.phase(),mount.meters(),!mount.crossing(),mount.leftLanes()));ui.redraw();});
        }
        ui.control(r+14,366,188,26,"预览信号设置",true,()->{
            try{ui.previewSignal(hubs.get(selected),new TrafficSignals(enabled,Integer.parseInt(values[0]),Integer.parseInt(values[1]),Integer.parseInt(values[2]),Integer.parseInt(values[3]),mounts));}
            catch(NumberFormatException error){ui.setMessage("配时须填写整秒");}
            catch(IllegalArgumentException error){ui.setMessage(error.getMessage());}
        }).active=!arms.isEmpty();
    }
    void draw(GuiGraphics g,int r){
        EditorStyle.box(g,10,48,167,133,EditorStyle.PANEL,EditorStyle.LINE);
        EditorStyle.box(g,r,48,217,ui.rightPanelHeight(48),EditorStyle.PANEL,EditorStyle.LINE);
        EditorStyle.label(g,"选择路口",19,64,1.4f,EditorStyle.TEXT);EditorStyle.label(g,"路口信号",r+14,64,1.4f,EditorStyle.TEXT);
        for(int i=0;i<LABELS.length;i++)EditorStyle.fieldCaption(g,LABELS[i],"秒",r+14+(i%2)*96,135+(i/2)*54,89);
        EditorStyle.label(g,"入口与放行相位",r+14,237,1.1f,EditorStyle.MUTED);
        EditorStyle.label(g,ui.message(),18,412,1.1f,EditorStyle.MUTED);
    }
}

