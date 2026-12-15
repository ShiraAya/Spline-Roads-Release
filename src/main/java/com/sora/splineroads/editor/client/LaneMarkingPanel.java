package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.ContinuousCollision;
import com.sora.splineroads.editor.MarkingVisibility;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.nbt.*;

final class LaneMarkingPanel {
    private static final RoadPaint.Pattern[][] PATTERNS={
        {RoadPaint.Pattern.WHITE,RoadPaint.Pattern.DASH_WHITE,RoadPaint.Pattern.WHITE_DS,RoadPaint.Pattern.WHITE_SD},
        {RoadPaint.Pattern.YELLOW,RoadPaint.Pattern.DASH_YELLOW,RoadPaint.Pattern.YELLOW_DS,RoadPaint.Pattern.YELLOW_SD}
    };
    private static final String[] STYLES={"实线","虚线","左虚右实","左实右虚"};
    private record Hit(UUID id,long version,String key,double x,double height,double from,double to,double phase){}
    private record Candidate(Hit hit,Point3 start,Point3 end){}
    private final EditorScreen ui;
    private List<Hit> selected=List.of();
    private int color,style;
    private double x0,y0,x1,y1;
    private boolean dragging;
    LaneMarkingPanel(EditorScreen screen){ui=screen;}
    void clear(){selected=List.of();dragging=false;}
    void begin(double x,double y){clear();ui.clearTaperPreview();dragging=true;x0=x1=x;y0=y1=y;}
    void drag(double x,double y){x1=x;y1=y;}
    boolean dragging(){return dragging;}
    void release(double x,double y){
        drag(x,y);dragging=false;
        double l=Math.min(x0,x1),r=Math.max(x0,x1),t=Math.min(y0,y1),b=Math.max(y0,y1);
        if(r-l<2||b-t<2){ui.setMessage("请拖出矩形，框住分界线的一段");ui.redraw();return;}
        var candidates=new ArrayList<Candidate>();var level=Minecraft.getInstance().level;
        for(var surface:CityEditor.surfaces()){
            var edge=surface.segment().edge();
            if(!ui.eligible(edge.id())||!RoadPaint.hasAuthoredLines(edge))continue;
            var path=ContinuousCollision.ribbon(level,edge.id());if(path==null)continue;
            for(var line:RoadPaint.lines(edge.profile())){
                var spans=RoadPaint.dividerSpans(surface.segment(),surface.ribbon(),path,line);if(spans.isEmpty())continue;
                var stations=path.stations();var prev=stations.get(0);
                var xy=ui.project(prev.at(line.x()).add(new Point3(0,line.height()+RoadPaint.SURFACE_LIFT,0)));
                for(int i=1;i<stations.size();i++){
                    var st=stations.get(i);var end=ui.project(st.at(line.x()).add(new Point3(0,line.height()+RoadPaint.SURFACE_LIFT,0)));
                    var box=MarkingVisibility.withinBox(xy,end,l,t,r,b);
                    if(box!=null){
                        double length=st.length()-prev.length();
                        double start=prev.length()+box.from()*length,stop=prev.length()+box.to()*length;
                        for(var span:spans){
                            double lo=Math.max(start,span.from()),hi=Math.min(stop,span.to());
                            if(hi-lo<=1e-5)continue;
                            var lift=new Point3(0,line.height()+RoadPaint.SURFACE_LIFT,0);
                            var a=prev.at(line.x()).add(lift);var z=st.at(line.x()).add(lift);
                            candidates.add(new Candidate(new Hit(edge.id(),surface.version(),line.key(),line.x(),line.height(),lo,hi,edge.paintPhase()),
                                    a.mix(z,(lo-prev.length())/length),a.mix(z,(hi-prev.length())/length)));
                        }
                    }
                    xy=end;prev=st;
                }
            }
        }
        var hits=new ArrayList<Hit>();
        if(!candidates.isEmpty()){
            double minX=Double.POSITIVE_INFINITY,minZ=minX,maxX=Double.NEGATIVE_INFINITY,maxZ=maxX;
            for(var candidate:candidates)for(var p:List.of(candidate.start(),candidate.end())){
                minX=Math.min(minX,p.x());minZ=Math.min(minZ,p.z());maxX=Math.max(maxX,p.x());maxZ=Math.max(maxZ,p.z());
            }
            var camera=Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
            var eye=new Point3(camera.x,camera.y,camera.z);
            var front=Minecraft.getInstance().gameRenderer.getMainCamera().getNearPlane().getPointOnPlane(0,0);
            var visibility=ContinuousCollision.markingVisibility(level,eye,new Point3(front.x,front.y,front.z),minX,minZ,maxX,maxZ,id->!ui.hideLayer(id));
            for(var candidate:candidates){
                var hit=candidate.hit();double length=hit.to()-hit.from();
                for(var visible:visibility.visible(candidate.start(),candidate.end())){
                    double lo=hit.from()+length*visible.from(),hi=hit.from()+length*visible.to();
                    if(hi-lo<1e-5)continue;
                    if(!hits.isEmpty()){
                        var last=hits.get(hits.size()-1);
                        if(last.id().equals(hit.id())&&last.key().equals(hit.key())&&Math.abs(last.to()-lo)<1e-5){
                            lo=last.from();hits.remove(hits.size()-1);
                        }
                    }
                    hits.add(new Hit(hit.id(),hit.version(),hit.key(),hit.x(),hit.height(),lo,hi,hit.phase()));
                }
            }
        }
        hits.sort(Comparator.comparingDouble(h->h.phase()+h.from()));
        if(hits.isEmpty())ui.setMessage("框内没有可见的同向车道分界线");
        else{
            var first=hits.get(0);var road=ContinuousCollision.authoredRoad(level,first.id());
            boolean contiguous=true;
            for(int i=0;i<hits.size();i++){
                var h=hits.get(i);
                if(!road.contains(h.id())||!h.key().equals(first.key())){contiguous=false;break;}
                if(i>0){
                    var prev=hits.get(i-1);var old=CityEditor.surface(prev.id()).segment();var next=CityEditor.surface(h.id()).segment();
                    if(!old.end().id().equals(next.start().id())||Math.abs(old.ribbon().length()-prev.to())>.01||h.from()>.01){contiguous=false;break;}
                }
            }
            if(contiguous){selected=List.copyOf(hits);ui.setMessage("已选分界线区间，选择颜色和线型后预览");}
            else ui.setMessage("请缩小选框，只框同一根分界线的一段可见区间");
        }
        ui.redraw();
    }
    void controls(){
        int x=ui.logicalWidth()-214;
        for(int i=0;i<2;i++){int k=i;ui.control(x+i*97,105,91,25,i==0?"白色":"黄色",i==color,()->{color=k;ui.clearTaperPreview();ui.redraw();}).active=!ui.busy();}
        for(int i=0;i<4;i++){int k=i;ui.control(x+i%2*97,164+i/2*31,91,25,STYLES[i],style==i,()->{style=k;ui.clearTaperPreview();ui.redraw();}).active=!ui.busy();}
        ui.control(x,274,91,26,"预览标线",false,()->{
            var rows=new ListTag();for(var h:selected){
                var row=new CompoundTag();row.putUUID("Id",h.id());row.putLong("Version",h.version());row.putDouble("From",h.from());row.putDouble("To",h.to());rows.add(row);
            }
            ui.previewMarking(rows,selected.get(0).key(),PATTERNS[color][style]);
        }).active=!selected.isEmpty()&&!ui.busy();
        ui.control(x+97,274,91,26,"确认保存",true,ui::confirmTaper).active=ui.taperReady();
        ui.control(x,313,188,24,"重新框选",false,()->{clear();ui.clearTaperPreview();ui.setMessage("拖框选中一条同向车道分界线");ui.redraw();}).active=!ui.busy();
    }
    void draw(GuiGraphics g){
        int x=ui.logicalWidth()-227;float scale=ui.height/506f;
        if(dragging){
            int l=(int)(Math.min(x0,x1)/scale),t=(int)(Math.min(y0,y1)/scale);
            int w=(int)(Math.abs(x1-x0)/scale),h=(int)(Math.abs(y1-y0)/scale);
            g.fill(l,t,l+w,t+h,0x354bc2d4);g.renderOutline(l,t,w,h,EditorStyle.CYAN);
        }else if(!ui.taperReady())for(var hit:selected){
            var surface=CityEditor.surface(hit.id());if(surface==null)continue;
            var path=surface.ribbon();double[] prev=null;
            for(double d=hit.from();;d=Math.min(hit.to(),d+2)){
                var pt=ui.project(path.station(d).at(hit.x()).add(new Point3(0,hit.height()+RoadPaint.SURFACE_LIFT,0)));
                if(prev!=null&&pt!=null){
                    double dx=(pt[0]-prev[0])/scale,dy=(pt[1]-prev[1])/scale;var pose=g.pose();pose.pushPose();pose.translate(prev[0]/scale,prev[1]/scale,0);
                    pose.mulPose(com.mojang.math.Axis.ZP.rotation((float)Math.atan2(dy,dx)));g.fill(0,-1,(int)Math.ceil(Math.hypot(dx,dy)),1,EditorStyle.CYAN);pose.popPose();
                }
                if(d>=hit.to())break;prev=pt;
            }
        }
        EditorStyle.box(g,x,48,217,ui.rightPanelHeight(48),EditorStyle.PANEL,EditorStyle.LINE);
        EditorStyle.label(g,"局部车道标线",x+13,63,1.5f,EditorStyle.TEXT);
        EditorStyle.label(g,"颜色",x+13,86,1.1f,EditorStyle.MUTED);
        EditorStyle.label(g,"线型（按车道行驶方向）",x+13,145,1.1f,EditorStyle.MUTED);
        double meters=selected.stream().mapToDouble(h->h.to()-h.from()).sum();
        EditorStyle.label(g,selected.isEmpty()?"拖框选择单根同向分界线":String.format(Locale.ROOT,"已选 %.2f 米",meters),x+13,242,1.1f,EditorStyle.TEXT);
    }
}
