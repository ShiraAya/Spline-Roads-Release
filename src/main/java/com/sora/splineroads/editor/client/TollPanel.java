package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.*;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphics;

final class TollPanel {
    private final EditorScreen ui;
    private int page,charged=1;
    private String name="",lane="4",passage="5",height="6";
    private boolean both,reverse,left,highway,inline,editing,automatic;
    boolean editing(){return editing;}
    private String station="";
    private TollSelection.Marker builtMarker;
    private InlineStation.Corridor corridor;
    private RoadRibbon corridorPath;
    void openInline(TollStation.Config c,double center,TollStation.Piece built){
        automatic=c.automatic();editing=built!=null;inline=!editing||built.inline();page=0;name=c.name();both=c.twoWay();reverse=c.reverse();left=c.left();highway=c.highway();charged=c.charged();
        lane=Double.toString(c.lane());passage=Double.toString(c.passage());height=Double.toString(c.height());
        corridor=null;corridorPath=null;
        if(!editing){
            var selected=ui.inspected();
            corridor=InlineStation.corridor(CityEditor.surfaces().stream().map(CityEditor.Surface::segment).toList(),selected.segment().edge().id());
            corridorPath=corridor.ribbon();center+=corridor.selectedOffset();
            var limits=InlineStation.limits(corridor,c);if(limits.available())center=limits.nearest(center);
        }
        station=String.format(java.util.Locale.ROOT,"%.3f",center);
        builtMarker=editing?TollSelection.marker(ui.inspected()):null;
        int i=0;for(var side:java.util.List.of(c.forward(),c.backward()))
            counts[i++]=new String[]{""+side.a(),""+side.b(),""+side.etc(),""+side.manual()};
    }
    double meter(){return Double.parseDouble(station);}
    double localMeter(){return meter()-(corridor==null?0:corridor.selectedOffset());}
    boolean contains(java.util.UUID id){return corridor!=null&&corridor.contains(id);}
    String placementHint(){
        if(corridor==null)return "点击原路路面设置站中心 · 两侧慢行通道绕行";
        try{return InlineStation.limits(corridor,config()).explanation();}
        catch(IllegalArgumentException error){return error.getMessage();}
    }
    private void nearestCenter(){
        try{var limits=InlineStation.limits(corridor,config());station=String.format(java.util.Locale.ROOT,"%.3f",limits.nearest(meter()));changed();ui.setMessage("站中心已移至最近可用位置，点击预览站区");}
        catch(IllegalArgumentException error){ui.setMessage(error.getMessage());}
    }
    Point3 focus(){var marker=marker();return marker==null?null:marker.frame().center();}
    private TollSelection.Marker marker(){
        if(editing)return builtMarker;
        if(!inline)return null;
        var road=ui.inspected();if(road==null||corridorPath==null)return null;
        try{double at=meter();if(!Double.isFinite(at)||at<0||at>corridorPath.length())return null;
            return new TollSelection.Marker(corridorPath.station(at),road.segment().edge().profile().width()/2);
        }catch(NumberFormatException ignored){return null;}
    }
    private void drawCenter(GuiGraphics g){
        var marker=marker();if(marker==null)return;
        var row=marker.frame();var center=ui.project(row.center().add(new Point3(0,.10,0)));
        if(center==null)return;
        double scale=ui.height/506d;
        var a=ui.project(row.at(-marker.halfWidth()).add(new Point3(0,.10,0)));
        var b=ui.project(row.at(marker.halfWidth()).add(new Point3(0,.10,0)));
        if(a!=null&&b!=null){
            var pose=g.pose();pose.pushPose();pose.translate(a[0]/scale,a[1]/scale,0);
            pose.mulPose(com.mojang.math.Axis.ZP.rotation((float)Math.atan2(b[1]-a[1],b[0]-a[0])));
            int length=(int)Math.ceil(Math.hypot(b[0]-a[0],b[1]-a[1])/scale);
            g.fill(0,-2,length,3,0xc020383e);g.fill(0,-1,length,1,EditorStyle.CYAN);pose.popPose();
        }
        int x=(int)(center[0]/scale),y=(int)(center[1]/scale);
        g.fill(x-1,y-16,x+2,y+2,EditorStyle.CYAN);
        EditorStyle.box(g,x-5,y-5,11,11,EditorStyle.FIELD,EditorStyle.CYAN);
        g.fill(x-1,y-1,x+2,y+2,EditorStyle.TEXT);
        String label=editing?"站中心":"站中心 · "+String.format(java.util.Locale.ROOT,"%.1f m",meter());
        int width=EditorStyle.font().width(EditorStyle.styled(label));
        EditorStyle.box(g,x-width/2-5,y-33,width+10,15,EditorStyle.PANEL,EditorStyle.CYAN);
        EditorStyle.label(g,label,x-width/2,y-30,1,EditorStyle.TEXT);
    }
    void pick(Point3 point){
        var road=ui.inspected();if(point==null||road==null){ui.setMessage("请点击所选路段的路面");return;}
        station=String.format(java.util.Locale.ROOT,"%.3f",Gantries.project(corridorPath==null?road.ribbon():corridorPath,point));
        ui.clearTaperPreview();ui.setMessage("站中心已定位，可预览站区");ui.redraw();
    }
    private final String[][] counts={{"2","2","1","2"},{"2","2","1","2"}};
    private final String[] pages={"站区与接口","A → B 通道","B → A 通道","通行尺寸"};
    TollPanel(EditorScreen ui){this.ui=ui;}
    private TollStation.Direction direction(int index){
        var n=counts[index];return new TollStation.Direction(Integer.parseInt(n[0]),Integer.parseInt(n[1]),Integer.parseInt(n[2]),Integer.parseInt(n[3]));
    }
    TollStation.Config config(){
        return new TollStation.Config(name,both,reverse,left,highway,direction(0),direction(1),charged,Double.parseDouble(lane),Double.parseDouble(passage),Double.parseDouble(height),automatic);
    }
    private net.minecraft.client.gui.components.EditBox field(int x,int y,String title,String value,Consumer<String> save){
        var box=ui.field(x,y,187,value,title);box.setMaxLength(80);
        box.setResponder(v->{save.accept(v);ui.clearTaperPreview();});return box;
    }
    private void changed(){ui.clearTaperPreview();ui.redraw();}
    void controls(int r){
        for(int i=0;i<pages.length;i++){
            int k=i;ui.control(17,94+i*34,151,27,pages[i],page==i,()->{page=k;ui.redraw();}).active=i!=2||both;
        }
        ui.control(17,227,151,25,automatic?"所在车道有玩家时开启":"道闸 · 右键开关",automatic,()->{automatic=!automatic;changed();});
        if(page==0){
            field(r+14,110,"收费站站名",name,v->name=v);
            ui.control(r+14,148,188,25,both?"通行 · 双向":reverse?"通行 · 单向 B → A":"通行 · 单向 A → B",false,()->{
                if(both){both=false;reverse=false;}else if(!reverse)reverse=true;else{both=true;reverse=false;}
                charged=both?3:1;changed();
            }).active=!inline;
            ui.control(r+14,180,91,25,left?"靠左行驶":"靠右行驶",false,()->{left=!left;changed();}).active=!inline;
            ui.control(r+111,180,91,25,highway?"高速接口":"普通接口",false,()->{highway=!highway;lane=highway?"4.5":"4";changed();}).active=!inline;
            ui.control(r+14,212,188,25,"收费方向 · "+(both?(charged==3?"双向":charged==1?"A → B":"B → A"):"单向"),false,()->{charged=charged%3+1;changed();}).active=both;
            if(inline&&!editing){
                ui.control(r+14,239,188,15,"移到最近可用站中心",false,this::nearestCenter).active=corridor!=null;
                ui.positionFields(corridorPath,r+14,279,187,18,282,172,"站中心里程",station,v->station=v);
            }
            else if(!editing){ui.control(r+14,245,188,25,"结构 · "+switch(ui.draftStructure()){case GROUND->"地面";case ELEVATED->"高架";default->"自动";},false,ui::cycleStationStructure);
            ui.control(r+14,279,188,25,"精确输入 A / B 端坐标",false,ui::stationCoordinates);}
        }else if(page==3){
            field(r+14,115,"接口车道宽",lane,v->lane=v).setEditable(!inline);
            field(r+14,173,"收费通道净宽",passage,v->passage=v);
            field(r+14,231,"最低净高",height,v->height=v);
        }else{
            int d=page-1;
            for(int i=0;i<4;i++){int k=i;field(r+14,110+i*51,countLabel(i),counts[d][i],v->counts[d][k]=v).setEditable(!inline||i>=2);}
        }
        ui.control(r+14,309,188,20,"手动加入施工队列",false,ui::queueStation).active=!ui.busy();
        ui.control(r+14,334,90,27,"预览站区",true,(inline||editing)?ui::previewInline:ui::previewStation);
        ui.control(r+110,334,92,27,(inline||editing)?"确认变更":"建造",true,(inline||editing)?ui::confirmTaper:ui::buildStation).active=(inline||editing)?(ui.taperReady()||ui.facilityQueueReady()):ui.prepared()&&!ui.busy();
    }
    private static String countLabel(int k){return new String[]{"A 端车道数","B 端车道数","ETC 通道数","人工通道数"}[k];}
    void draw(GuiGraphics g,int r){
        drawCenter(g);
        EditorStyle.box(g,10,48,167,211,EditorStyle.PANEL,EditorStyle.LINE);label(g,editing?"编辑收费站":inline?"路内收费站":"独立收费站",18,65);
        EditorStyle.box(g,r,48,217,ui.rightPanelHeight(48),EditorStyle.PANEL,EditorStyle.LINE);label(g,pages[page],r+14,65);
        if(page==0){label(g,"站名",r+14,91);if(inline&&!editing){
            label(g,"站中心里程 / m",r+14,257);
            EditorStyle.box(g,10,262,189,50,EditorStyle.PANEL,EditorStyle.LINE);
            EditorStyle.label(g,"坐标 X Y Z · 投影至路面中心线",18,266,1f,EditorStyle.MUTED);
        }}
        else if(page==3){label(g,"接口车道宽（米）",r+14,96);label(g,"收费通道净宽（米）",r+14,154);label(g,"最低净高（米）",r+14,212);}
        else for(int i=0;i<4;i++)label(g,countLabel(i),r+14,91+i*51);
        EditorStyle.box(g,12,396,Math.min(ui.logicalWidth()-24,425),42,EditorStyle.PANEL,EditorStyle.LINE);
        EditorStyle.fitLabel(g,editing?"预览站区后确认 · 可撤销整次修改":inline?placementHint():"点击放置 A、B 两端 · 可吸附已有道路端点",21,403,Math.min(ui.logicalWidth()-44,401),1.14f,EditorStyle.TEXT);EditorStyle.fitLabel(g,ui.message(),21,420,Math.min(ui.logicalWidth()-44,401),1.14f,EditorStyle.CYAN);
    }
    private static void label(GuiGraphics g,String value,int x,int y){EditorStyle.label(g,value,x,y,1.14f,EditorStyle.TEXT);}
}

