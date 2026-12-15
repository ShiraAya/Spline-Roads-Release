package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.nbt.CompoundTag;

/** Main editor properties for a local lane merge. The server resolves the effective distance. */
final class TaperPanel {
    private final EditorScreen ui;
    boolean open,picking,temporary;
    double length=LaneTapers.DEFAULT_LENGTH,station;
    private String source="",receiver="",requested="32";
    private int existing;
    TaperPanel(EditorScreen ui){this.ui=ui;}
    void open(){
        var road=ui.inspected();if(road==null)return;
        var slots=LaneTapers.lanes(road.segment().edge().profile());
        existing=0;source="";receiver="";requested="32";station=road.ribbon().length()/2;
        for(var slot:slots)if(!neighbors(slots,slot.id()).isEmpty()){setLane(slots,slot.id());break;}
        open=true;picking=false;temporary=false;
    }
    private static List<LaneTapers.Lane> neighbors(List<LaneTapers.Lane> slots,String id){
        var list=new ArrayList<LaneTapers.Lane>();
        for(int i=0;i<slots.size();i++)if(slots.get(i).id().equals(id)){
            for(int k:new int[]{i-1,i+1})if(k>=0&&k<slots.size()&&LaneTapers.adjacent(slots.get(i),slots.get(k)))list.add(slots.get(k));
        }
        return list;
    }
    private void setLane(List<LaneTapers.Lane> slots,String id){
        source=id;var choices=neighbors(slots,id);receiver=choices.isEmpty()?"":choices.get(0).id();
    }
    void pick(Point3 p){
        var road=ui.inspected();if(road==null||p==null)return;
        var ribbon=road.ribbon();double at=Gantries.project(ribbon,p);
        var frame=ribbon.station(at);double lateral=(p.x()-frame.center().x())*frame.rightX()+(p.z()-frame.center().z())*frame.rightZ();
        var slots=LaneTapers.lanes(road.segment().edge().profile());
        for(var candidate:slots){
            if(Math.abs(candidate.center()-lateral)>candidate.width()/2||Math.abs(p.y()-frame.center().y()-candidate.height())>.5)continue;
            station=at;setLane(slots,candidate.id());picking=false;ui.clearTaperPreview();ui.setMessage("已选接入点 · "+candidate.id());ui.redraw();return;
        }
        ui.setMessage("请点击所选主路的机动车道或公交道");
    }
    void controls(int r){
        var road=ui.inspected();if(road==null)return;
        var slots=LaneTapers.lanes(road.segment().edge().profile());var spans=road.segment().edge().tapers().stream().filter(span->!span.shoulder()).toList();
        var distance=ui.field(r+13,109,90,String.format(Locale.ROOT,"%.3f",station),"接入点里程");
        var size=ui.field(r+111,109,92,requested,"渐变长度");
        distance.setResponder(v->{try{station=Double.parseDouble(v);}catch(NumberFormatException ex){station=Double.NaN;}ui.clearTaperPreview();});
        size.setResponder(v->{requested=v;ui.clearTaperPreview();});
        ui.control(r+13,145,90,26,picking?"点击车道":"拾取接入点",picking,()->{picking=!picking;ui.redraw();});
        ui.control(r+111,145,92,26,temporary?"封闭并恢复":"单向合流",temporary,()->{temporary=!temporary;ui.clearTaperPreview();ui.redraw();});
        ui.control(r+13,190,190,26,"起始车道 "+source,false,()->{
            var choices=slots.stream().filter(s->!neighbors(slots,s.id()).isEmpty()).map(LaneTapers.Lane::id).toList();
            if(!choices.isEmpty()){setLane(slots,choices.get((choices.indexOf(source)+1)%choices.size()));ui.clearTaperPreview();ui.redraw();}
        });
        ui.control(r+13,224,190,26,"接收车道 "+receiver,false,()->{
            var choices=neighbors(slots,source).stream().map(LaneTapers.Lane::id).toList();
            if(!choices.isEmpty()){receiver=choices.get((choices.indexOf(receiver)+1)%choices.size());ui.clearTaperPreview();ui.redraw();}
        });
        ui.control(r+13,269,90,26,"预览渐变",true,()->{
            try{length=Double.parseDouble(requested);if(!Double.isFinite(length)||!Double.isFinite(station)||length<=0)throw new NumberFormatException();
                var t=new CompoundTag();t.putBoolean("Temporary",temporary);t.putString("Lane",source);t.putString("Receiver",receiver);t.putDouble("Station",station);t.putDouble("Length",length);ui.planTaper(t);}
            catch(NumberFormatException ex){ui.setMessage("请输入有效的接入点里程和渐变长度");}
        }).active=!receiver.isEmpty();
        ui.control(r+111,269,92,26,"确认变更",true,ui::confirmTaper).active=ui.taperReady();
        if(!spans.isEmpty()){
            existing=Math.floorMod(existing,spans.size());
            ui.control(r+13,308,90,25,"已有 "+(existing+1)+"/"+spans.size(),false,()->{existing=(existing+1)%spans.size();ui.redraw();});
            ui.control(r+111,308,92,25,spans.get(existing).temporary()?"恢复全段":"移除合流",false,()->{var t=new CompoundTag();t.putUUID("RemoveTaper",spans.get(existing).id());ui.planTaper(t);});
        }
        ui.control(r+13,347,190,25,"返回主界面",false,()->{open=false;picking=false;ui.clearTaperPreview();ui.returnToWorld();});
    }
}
