package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.*;
import com.sora.splineroads.graph.Point3;
import java.util.UUID;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.nbt.CompoundTag;

final class StreetDecorSelection {
    private final EditorScreen ui;
    private StreetDecor selected,preview;
    private Point3 grab;
    private Point3 startFoot;
    private double plane,pressX,pressY;
    private long pendingRequest=Long.MIN_VALUE;
    StreetDecorSelection(EditorScreen ui){this.ui=ui;}
    boolean active(){return selected!=null;}
    boolean dragging(){return grab!=null;}
    StreetDecor shown(){return preview==null?selected:preview;}
    boolean hideSource(UUID id){return preview!=null&&selected.id.equals(id);}
    UUID hiddenSourceId(){return preview==null?null:selected.id;}
    void clear(){selected=preview=null;grab=null;pendingRequest=Long.MIN_VALUE;}
    void submitted(long request){pendingRequest=request;}
    void reply(CompoundTag reply){
        if(pendingRequest==Long.MIN_VALUE||reply.getLong("Request")!=pendingRequest)return;
        pendingRequest=Long.MIN_VALUE;
        // The selected instance is server-confirmed. Rejected edits must expose it
        // again, without replacing the server's error text with a local status.
        if(reply.getBoolean("Error")){preview=null;grab=null;}
    }
    void begin(StreetDecor item,double x,double y,double hitY){
        if(selected==null||!selected.id.equals(item.id)){selected=item;preview=null;}
        if(item.kind==StreetDecor.Kind.SURFACE_BLOCK){grab=null;ui.setMessage("贴面装饰 · "+item.material);ui.redraw();return;}
        plane=hitY;grab=ui.onPlane(x,y,plane);if(grab==null)grab=shown().foot;startFoot=shown().foot;pressX=x;pressY=y;
        ui.setMessage("已选中"+item.label());ui.redraw();
    }
    void sync(UUID id,StreetDecor item){
        if(selected==null||!selected.id.equals(id))return;
        selected=item;preview=null;grab=null;
        if(!ui.busy())ui.setMessage(item==null?"设施已移除":"设施已更新");
        ui.redraw();
    }
    void drag(double x,double y,double vertical,boolean lifting){
        if(grab==null||Math.hypot(x-pressX,y-pressY)<2&&preview==null)return;
        var at=lifting?null:ui.onPlane(x,y,plane);if(!lifting&&at==null)return;
        var foot=shown().foot;
        if(lifting&&ui.facilitySnap())return;
        var next=lifting?new Point3(foot.x(),foot.y()+vertical,foot.z()):
            new Point3(startFoot.x()+at.x()-grab.x(),foot.y(),startFoot.z()+at.z()-grab.z());
        if(!lifting&&ui.facilitySnap())next=ui.snapFacility(next,x,y);
        preview=selected.previewAt(next,shown().rotation);
    }
    void release(){
        grab=null;if(preview!=null&&(!preview.foot.equals(selected.foot)||preview.rotation!=selected.rotation))edit(preview.foot,preview.rotation,false);
        preview=null;
    }
    void remove(){
        if(selected==null||ui.busy())return;
        if(selected.kind==StreetDecor.Kind.SURFACE_BLOCK)ui.blockTool.remove(selected);else edit(selected.foot,selected.rotation,true);
    }
    void rotate(int steps){
        if(selected==null||ui.busy()||selected.kind==StreetDecor.Kind.SURFACE_BLOCK)return;
        var value=shown();int rotation=Math.floorMod(value.rotation+steps,24);
        preview=value.previewAt(value.foot,rotation);
        if(grab==null)edit(value.foot,rotation,false);
    }
    void snap(){
        if(selected==null||ui.busy())return;
        ui.toggleFacilitySnap();
        if(ui.facilitySnap()){
            var foot=ui.snapFacility(shown().foot,Double.NaN,Double.NaN);
            if(!foot.equals(shown().foot))edit(foot,shown().rotation,false);
        }
        ui.redraw();
    }
    private void edit(Point3 at,int rotation,boolean removing){
        edit(at,rotation,removing,null);
    }
    private void edit(Point3 at,int rotation,boolean removing,BoomGate.Mode mode){
        edit(at,rotation,removing,mode,null);
    }
    private void edit(Point3 at,int rotation,boolean removing,BoomGate.Mode mode,BoomGate.Travel travel){
        var msg=EditorNetwork.message("streetDecor");
        if(travel!=null)msg.putString("GateTravel",travel.name());
        if(mode!=null)msg.putString("GateMode",mode.name());
        msg.putUUID(removing?"Remove":"Edit",selected.id);msg.put("PreviousFoot",GraphStorage.point(selected.foot));
        msg.putInt("PreviousRotation",selected.rotation);msg.put("Foot",GraphStorage.point(at));msg.putInt("Rotation",rotation);
        ui.sendDecorEdit(msg);
    }
    void controls(){
        int w=ui.logicalWidth(),r=w-227;
        ui.control(w-34,4,29,27,"×",false,ui::onClose);
        if(selected.kind==StreetDecor.Kind.SURFACE_BLOCK){
            ui.control(r+13,114,190,26,"拆除贴面装饰",false,this::remove);ui.toolbar(w);return;
        }
        ui.control(r+13,114,91,26,"↶ 15°",false,()->rotate(-1)).active=!ui.busy();
        ui.control(r+112,114,91,26,"15° ↷",false,()->rotate(1)).active=!ui.busy();
        ui.control(r+13,150,190,26,ui.facilitySnapLabel(),ui.facilitySnap(),this::snap).active=!ui.busy();
        boolean auto=selected.gate!=null&&selected.gate.mode==BoomGate.Mode.NEARBY;
        if(auto)ui.control(r+141,257,62,26,selected.gate.travel.label,false,
                ()->edit(selected.foot,selected.rotation,false,null,selected.gate.travel.next())).active=!ui.busy();
        if(selected.gate!=null)ui.control(r+13,257,auto?124:190,26,"道闸 · "+selected.gate.mode.label,false,
                ()->edit(selected.foot,selected.rotation,false,selected.gate.mode.next())).active=!ui.busy();
        ui.control(r+13,186,190,26,"移除设施",false,this::remove).active=!ui.busy();
        ui.control(r+13,222,190,26,"取消选择",false,()->{clear();ui.redraw();}).active=!ui.busy();
        ui.toolbar(w);
    }
    void draw(GuiGraphics g){
        if(selected.gate!=null&&selected.gate.mode==BoomGate.Mode.NEARBY)ui.gateArrow(g,shown(),selected.gate.travel);
        var bounds=shown().bounds();
        double minX=Double.MAX_VALUE,minY=minX,maxX=-minX,maxY=-minX,scale=ui.height/506d;
        for(double x:new double[]{bounds.minX,bounds.maxX})for(double y:new double[]{bounds.minY,bounds.maxY})for(double z:new double[]{bounds.minZ,bounds.maxZ}){
            var xy=ui.project(new Point3(x,y,z));if(xy==null)continue;
            minX=Math.min(minX,xy[0]/scale);minY=Math.min(minY,xy[1]/scale);
            maxX=Math.max(maxX,xy[0]/scale);maxY=Math.max(maxY,xy[1]/scale);
        }
        if(maxX>=minX&&maxY>=minY)g.renderOutline((int)minX-2,(int)minY-2,(int)Math.ceil(maxX-minX)+5,(int)Math.ceil(maxY-minY)+5,EditorStyle.CYAN);
        int w=ui.logicalWidth(),r=w-227;
        g.fill(0,0,w,36,EditorStyle.PANEL);g.fill(0,459,w,506,EditorStyle.PANEL);
        EditorStyle.label(g,"选择 · 其他设施",15,11,1.3f,EditorStyle.TEXT);
        EditorStyle.box(g,r,48,217,selected.gate!=null?246:210,EditorStyle.PANEL,EditorStyle.LINE);
        EditorStyle.fitLabel(g,selected.label(),r+13,63,190,1.5f,EditorStyle.TEXT);
        EditorStyle.fitLabel(g,"朝向 "+(15*shown().rotation)+"°",r+13,93,190,1,EditorStyle.MUTED);
        EditorStyle.box(g,12,396,Math.min(w-24,390),50,EditorStyle.PANEL,EditorStyle.LINE);
        String missing=SurfaceBlockTool.missingHint(selected);
        EditorStyle.fitLabel(g,missing.isEmpty()?ui.facilityMoveHint():missing,20,405,Math.min(w-40,370),1,EditorStyle.MUTED);
        EditorStyle.fitLabel(g,ui.message(),20,425,Math.min(w-40,370),1,EditorStyle.TEXT);
    }
}
