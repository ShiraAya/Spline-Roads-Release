package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.MetroPlan;
import com.sora.splineroads.editor.MetroWorks;
import java.util.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import static com.sora.splineroads.editor.client.EditorStyle.*;

/** The editable ghost is deliberately separate from the approved, token-backed plan. */
final class MetroScene {
    private final EditorScreen ui;
    int station=-1,exit=-1;
    String label="";
    private MetroPlan cached,failed,original;
    private MetroPreview mesh;
    private boolean passagePending;
    private BlockPos obstruction;
    MetroScene(EditorScreen ui){this.ui=ui;}
    void clear(){
        station=exit=-1;label="";failed=original=cached=null;mesh=null;obstruction=null;passagePending=false;
    }
    void receive(CompoundTag t){
        if(!t.contains("MetroConflict"))return;
        clear();
        obstruction=BlockPos.of(t.getLong("MetroConflict"));
        label=t.getString("MetroLabel");
        station=t.getInt("MetroStation");exit=t.getInt("MetroExit");
        var panel=ui.metroPanel;
        original=panel.draftPlan();
        if(t.contains("MetroRejectedLink")){
            var link=MetroPlan.read(t.getCompound("MetroRejectedLink"));
            if(link.request().mode()==MetroPlan.Mode.LINK)mesh=new MetroPreview(link,new long[0]);
        }
        if(original!=null&&t.contains("MetroRejected")){
            var req=MetroPlan.Request.read(t.getCompound("MetroRejected"));
            if(req.mode()==original.request().mode()&&req.stops().size()==original.request().stops().size())
                failed=new MetroPlan(req,original.forward(),List.of(),null,original.markers());
        }
        if(original!=null&&station>=0&&station<original.request().stops().size()&&exit>=0)
            panel.highlightExit(station,exit);
    }
    MetroPreview view(){
        var panel=ui.metroPanel;
        if(panel.preview()!=null&&!panel.dragging())return panel.preview();
        var p=panel.draftPlan();
        if(p==null)return obstruction==null?null:mesh;
        if(failed!=null&&original.equals(p))p=failed;
        if(p.equals(cached))return mesh;
        cached=p;mesh=null;passagePending=false;
        // Avoid expanding invalid text edits or remote, incomplete group coordinates
        // into millions of cells during a frame. The server remains authoritative.
        long runs=0;
        for(var s:p.request().stops()){
            if(s.width()<1||s.length()<1||s.width()>30_000_000||Math.abs((long)s.offset())>4096)return null;
            for(var mouth:s.exits())runs+=mouth.distManhattan(s.center())+32L;
            if(p.request().mode()==MetroPlan.Mode.EXTEND){
                var base=p.request().sites().get(0).stop();
                runs+=base.center().distManhattan(s.center())+(long)s.halfWidth()+base.halfWidth();
            }
        }
        try{
            var mouths=MetroWorks.entrances(p).stream().mapToLong(BlockPos::asLong).toArray();
            passagePending=runs>4096;
            mesh=new MetroPreview(p,mouths,true,runs<=4096);
        }catch(IllegalArgumentException incomplete){
            // If adjusted stairs cannot reach the paid area, keep the two
            // station volumes visible while the player changes the layout.
            if(p.request().mode()!=MetroPlan.Mode.EXTEND)return null;
            passagePending=true;
            mesh=new MetroPreview(p,new long[0],true,false);
        }
        return mesh;
    }
    void hud(GuiGraphics g){
        var panel=ui.metroPanel;
        var plan=panel.preview()!=null&&!panel.dragging()?panel.draftPlan():cached;
        int right=ui.logicalWidth()-233;
        if(plan!=null&&plan.request().mode()!=MetroPlan.Mode.LINK&&!plan.request().stops().isEmpty()){
            int number=Math.max(0,Math.min(panel.selectedStation(),plan.request().stops().size()-1));
            var s=plan.request().stops().get(number);
            String state=panel.preview()!=null&&!panel.dragging()?"已核准":"草稿";
            var text=state+"   站厅 Y "+s.hallY()+"    站台 Y "+(s.y()+1);
            if(plan.request().mode()==MetroPlan.Mode.EXTEND){
                var prior=plan.request().sites().get(0).stop();
                text=state+"   原站厅 Y "+prior.hallY()+"    新站厅 Y "+s.hallY();
                if(passagePending&&panel.preview()==null)text+="   需重新预览通道";
            }
            int w=Math.min(right-12,font().width(text)+22);
            box(g,10,46,w,21,PANEL,LINE);
            fitLabel(g,text,18,52,w-14,1f,TEXT);
            g.fill(17,63,17+w/2-9,65,MetroPreview.colors[3]);
            g.fill(17+w/2-9,63,10+w-7,65,MetroPreview.colors[2]);
        }
        if(obstruction==null||ui.conflictMarker()==null||panel.dragging())return;
        var xy=ui.project(ui.conflictMarker());
        int x=xy==null?-1:(int)(xy[0]/ui.metroScale());
        int y=xy==null?-1:(int)(xy[1]/ui.metroScale());
        int hot=0xffff6351;
        boolean visible=x>9&&x<right-9&&y>44&&y<430;
        int w=Math.min(right-14,Math.max(126,font().width(label)+16));
        int left=visible?Math.max(8,Math.min(right-w,x+20)):10;
        int top=visible?y<99?y+24:y-52:77;
        if(visible){
            for(int dx:new int[]{-1,1})for(int dy:new int[]{-1,1}){
                int a=x+dx*12,b=y+dy*12;
                g.fill(a,b,a-dx*7,b-dy*2,hot);g.fill(a,b,a-dx*2,b-dy*7,hot);
            }
            int ux=Math.min(right-3,x+15);
            g.fill(ux-1,y,ux+1,top+15,hot);
            g.fill(ux,top+14,left+5,top+16,hot);
        }
        box(g,left,top,w,32,0xf6491c22,hot);
        fitLabel(g,label,left+7,top+5,w-14,1f,0xffffede6);
        fitLabel(g,obstruction.toShortString()+"   F 定位",left+7,top+18,w-14,1f,0xffffb7a9);
    }
}
