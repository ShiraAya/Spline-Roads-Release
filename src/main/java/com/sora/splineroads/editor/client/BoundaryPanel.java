package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.ContinuousCollision;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;

/** Figure 12. Both diagrams use the actual selection or the current unsaved ribbon. */
final class BoundaryPanel {
    private final EditorScreen ui;
    private BoundaryMesh.Mode mode;
    private String reach,height,material,from="",to="",feedback="";
    private EditBox reachBox,heightBox,materialBox,fromBox,toBox;
    private boolean details,range,preview,allowTerrain;
    private List<BoundaryMesh.Face> faces=List.of();
    private int turnIndex;
    BoundaryPanel(EditorScreen ui){this.ui=ui;}
    void open(){allowTerrain=ui.terrainWork;readSide();preview=false;details=false;turnIndex=0;feedback="";}
    private void readSide(){
        var p=ui.editLeft?ui.leftBoundary:ui.rightBoundary;
        mode=p.mode();reach=Double.toString(p.reach());height=Double.toString(p.height());material=p.material();
        range=false;from="";to="";faces=List.of();
    }
    private void capture(){
        if(reachBox!=null)reach=reachBox.getValue();
        if(heightBox!=null)height=heightBox.getValue();
        if(materialBox!=null)material=materialBox.getValue();
        if(fromBox!=null){from=fromBox.getValue();to=toBox.getValue();}
    }
    private BoundaryMesh.Policy rule(){
        var p=new BoundaryMesh.Policy(mode,Double.parseDouble(reach),Double.parseDouble(height),material);
        if(mode==BoundaryMesh.Mode.MATERIAL){
            var key=net.minecraft.resources.ResourceLocation.tryParse(material);
            if(key==null||!net.minecraft.core.registries.BuiltInRegistries.BLOCK.containsKey(key))throw new IllegalArgumentException("请输入已注册的方块 ID");
        }
        return p;
    }
    private void use(boolean save){
        capture();
        try{
            var p=rule();Double a=range?Double.valueOf(from):null,b=range?Double.valueOf(to):null;
            var side=ui.editLeft?ui.leftBoundary:ui.rightBoundary;
            var next=range?side.paint(a,b,p):new BoundaryMesh.Policy(p.mode(),p.reach(),p.height(),p.material(),side.ranges());
            if(save){ui.terrainWork=allowTerrain;ui.applyBoundary(p,a,b);return;}
            var ribbon=ui.selectedRibbon();
            if(ribbon==null){feedback="请先绘制或框选一个路段";return;}
            var surface=ui.inspected();var edge=surface==null||ui.draft!=null?null:surface.segment().edge();
            var section=edge==null?ui.draftProfile():edge.profile();
            faces=ContinuousCollision.preview(Minecraft.getInstance().level,ribbon,section,edge==null?ui.draftStructure():edge.structure(),
                    ui.editLeft?next:ui.leftBoundary,ui.editLeft?ui.rightBoundary:next,edge==null?RoadCut.Layout.NONE:edge.excavation(),edge==null?null:edge.id());
            preview=true;feedback="已预览 · "+faces.size()+" 个边界三角面";ui.redraw();
        }catch(IllegalArgumentException ex){feedback=ex instanceof NumberFormatException?"请输入有效的宽度、高差和里程":ex.getMessage();}
    }
    private String modeName(){return switch(mode){case AUTO->"自动 / 邻接方块";case MATERIAL->"指定材质";case EXTEND->"延伸路面";case PROTECT->"保留自然边界";case EMBANKMENT->"梯形路堤";};}
    void controls(){
        int w=ui.logicalWidth(),half=w/2,x=w-178;
        reachBox=heightBox=materialBox=fromBox=toBox=null;
        ui.control(x,118,163,30,ui.editLeft?"左侧":"右侧",false,()->{ui.editLeft=!ui.editLeft;readSide();ui.redraw();});
        ui.control(x,174,163,30,modeName(),false,()->{capture();mode=mode==BoundaryMesh.Mode.EMBANKMENT?BoundaryMesh.Mode.AUTO:BoundaryMesh.Mode.values()[(mode.ordinal()+1)%4];if(mode==BoundaryMesh.Mode.MATERIAL&&material.isBlank())material="minecraft:grass_block";ui.redraw();});
        reachBox=ui.field(x+2,234,158,reach,"过渡宽度");
        if(details){
            heightBox=ui.field(x+2,283,158,height,"最大高差");
            if(mode==BoundaryMesh.Mode.MATERIAL)materialBox=ui.field(x+2,327,158,material,"指定材质");
            if(range){fromBox=ui.field(x+2,369,74,from,"起点里程");toBox=ui.field(x+83,369,77,to,"终点里程");}
        }else if(mode==BoundaryMesh.Mode.MATERIAL)materialBox=ui.field(x+2,294,158,material,"指定材质");
        ui.control(x,411,162,29,"仅预览地形",preview,()->use(false));
        int bw=(w-20)/6;
        ui.control(12,464,bw-5,30,"自动规则",!details,()->{capture();details=false;range=false;ui.redraw();});
        ui.control(12+bw,464,bw-5,30,details?(range?"指定里程":"整段覆盖"):"手动覆盖",details,()->{capture();if(details)range=!range;details=true;ui.redraw();});
        ui.control(12+2*bw,464,bw-5,30,"左 / 右侧",true,()->{ui.editLeft=!ui.editLeft;readSide();ui.redraw();});
        ui.control(12+3*bw,464,bw-5,30,allowTerrain?"挖填 · 允许":"挖填 · 禁止",allowTerrain,()->{capture();allowTerrain=!allowTerrain;ui.redraw();});
        ui.control(12+4*bw,464,bw-5,30,"应用",false,()->use(true));
        ui.control(12+5*bw,464,bw-5,30,"取消",false,ui::returnToWorld);
    }
    private RoadJunctions.Turn option(RoadJunctions.Hub hub){
        return hub==null||hub.options().isEmpty()?null:hub.options().get(Math.floorMod(turnIndex,hub.options().size()));
    }
    private static void label(GuiGraphics g,String s,int x,int y,float z,int color){EditorStyle.label(g,s,x,y,z,color);}
    void draw(GuiGraphics g){
        int w=ui.logicalWidth(),half=w/2,x=w-178;
        g.fill(0,0,w,506,0xff26353d);g.fill(0,0,w,36,EditorStyle.PANEL);g.fill(0,454,w,506,EditorStyle.PANEL);
        label(g,"SPLINE ROADS / 3.1.1",14,10,1.82f,EditorStyle.TEXT);
        label(g,"边界 / 地形",Math.min(274,w/3),12,1.35f,EditorStyle.TEXT);
        EditorStyle.box(g,10,48,w-20,396,EditorStyle.PANEL,EditorStyle.LINE);
        label(g,"自适应边界预览",22,61,1.6f,EditorStyle.TEXT);
        label(g,"边界侧",x,99,1.2f,EditorStyle.MUTED);label(g,"模式 / 材质",x,155,1.2f,EditorStyle.MUTED);
        label(g,"过渡宽度 (m)",x,215,1.2f,EditorStyle.MUTED);
        if(details){label(g,"最大高差 (m)",x,263,1.2f,EditorStyle.MUTED);if(range)label(g,"起止里程 (m)",x,347,1.2f,EditorStyle.MUTED);}
        if(mode==BoundaryMesh.Mode.MATERIAL)label(g,"方块 ID",x,details?307:273,1.1f,EditorStyle.MUTED);
        int mapX=22,mapW=x-mapX-10;
        var selected=ui.selectedRibbon();var surface=ui.inspected();
        double width=surface==null||ui.draft!=null?ui.draftProfile().width():surface.segment().edge().profile().width();
        plot(g,mapX,98,mapW,294,selected,width,true);
        if(!feedback.isEmpty())label(g,feedback,24,413,1.05f,EditorStyle.CYAN);
        else if(selected==null)label(g,"请先绘制或框选一个路段",24,413,1.1f,EditorStyle.MUTED);
    }
    void planMap(GuiGraphics g,List<CityEditor.Surface> roads,List<Point3> ports,List<Point3> armEnds,List<Point3> issues,String selectedMainRoad){
        double left=Double.POSITIVE_INFINITY,top=left,right=-left,bottom=-left;
        for(var s:roads){left=Math.min(left,s.bounds.minX);right=Math.max(right,s.bounds.maxX);top=Math.min(top,s.bounds.minZ);bottom=Math.max(bottom,s.bounds.maxZ);}
        double scale=155/Math.max(1,Math.max(right-left,bottom-top));
        var view=new MapView(100-(left+right)*.5*scale,141-(top+bottom)*.5*scale,scale);
        EditorStyle.box(g,12,51,176,180,EditorStyle.PANEL,EditorStyle.LINE);
        if(mapTexture==null||cachedFirst!=roads.get(0)||cachedCount!=roads.size()||!Objects.equals(cachedMainRoad,selectedMainRoad)){
            clearMap();cachedFirst=roads.get(0);cachedCount=roads.size();cachedMainRoad=selectedMainRoad;
            var image=new com.mojang.blaze3d.platform.NativeImage(352,360,true);
            image.fillRect(0,0,352,360,0);
            for(var road:roads){
                var points=road.ribbon().stations();double half=road.segment().edge().profile().width()/2;
                int color=road.segment().edge().profile().roadClass().connector()?0xffdccb75:0xffbcc2bb;
                var piece=road.segment().edge().interchange();
                if(selectedMainRoad!=null&&piece!=null&&selectedMainRoad.equals(InterchangeLayout.mainRoadId(piece.style(),piece.name())))color=0xffffd353;
                for(int i=1;i<points.size();i++){
                    var a=points.get(i-1);var b=points.get(i);
                    fillMap(image,view,a.at(-half),a.at(half),b.at(half),color);
                    fillMap(image,view,a.at(-half),b.at(half),b.at(-half),color);
                }
            }
            var texture=new net.minecraft.client.renderer.texture.DynamicTexture(image);
            mapTexture=Minecraft.getInstance().getTextureManager().register("sr_interchange_preview",texture);
        }
        g.blit(mapTexture,12,51,176,180,0,0,352,360,352,360);
        for(var hit:issues){
            int x=(int)Math.round(view.x()+hit.x()*scale),y=(int)Math.round(view.y()+hit.z()*scale);
            g.fill(x-2,y-2,x+3,y+3,0xffff4949);
        }
        for(int i=0;i<ports.size();i++)mapLabel(g,view,ports.get(i),"口"+(i+1),false);
        for(int i=0;i<armEnds.size();i++)mapLabel(g,view,armEnds.get(i),"臂"+(i+1),true);
    }
    private net.minecraft.resources.ResourceLocation mapTexture;
    private CityEditor.Surface cachedFirst;
    private int cachedCount;
    private String cachedMainRoad;
    void clearMap(){
        if(mapTexture!=null)Minecraft.getInstance().getTextureManager().release(mapTexture);
        mapTexture=null;cachedFirst=null;cachedCount=0;cachedMainRoad=null;
    }
    private static void fillMap(com.mojang.blaze3d.platform.NativeImage image,MapView v,Point3 a,Point3 b,Point3 c,int color){
        double ax=2*(v.x()+a.x()*v.scale()-12),ay=2*(v.y()+a.z()*v.scale()-51);
        double bx=2*(v.x()+b.x()*v.scale()-12),by=2*(v.y()+b.z()*v.scale()-51);
        double cx=2*(v.x()+c.x()*v.scale()-12),cy=2*(v.y()+c.z()*v.scale()-51);
        int x0=Math.max(0,(int)Math.floor(Math.min(ax,Math.min(bx,cx)))),x1=Math.min(image.getWidth()-1,(int)Math.ceil(Math.max(ax,Math.max(bx,cx))));
        int y0=Math.max(0,(int)Math.floor(Math.min(ay,Math.min(by,cy)))),y1=Math.min(image.getHeight()-1,(int)Math.ceil(Math.max(ay,Math.max(by,cy))));
        for(int y=y0;y<=y1;y++)for(int x=x0;x<=x1;x++){
            double px=x+.5,py=y+.5,ab=(bx-ax)*(py-ay)-(by-ay)*(px-ax),bc=(cx-bx)*(py-by)-(cy-by)*(px-bx),ca=(ax-cx)*(py-cy)-(ay-cy)*(px-cx);
            if(ab>=0&&bc>=0&&ca>=0||ab<=0&&bc<=0&&ca<=0)image.setPixelRGBA(x,y,color);
        }
    }
    private static void mapLabel(GuiGraphics g,MapView view,Point3 point,String name,boolean approach){
        int x=(int)Math.round(view.x()+point.x()*view.scale()),y=(int)Math.round(view.y()+point.z()*view.scale());
        int width=EditorStyle.font().width(name)+4;
        x=Math.max(14,Math.min(186-width,x-width/2));
        y=Math.max(53,Math.min(219,approach?y+1:y-10));
        g.fill(x,y,x+width,y+10,EditorStyle.PANEL);
        EditorStyle.label(g,name,x+2,y+1,1,approach?0xffffd790:EditorStyle.CYAN);
    }
    void junctionMap(GuiGraphics g,int option){
        var s=ui.inspected();if(s==null||ui.selectedHub()==null)return;turnIndex=option;
        plot(g,15,55,148,135,s.ribbon(),s.segment().edge().profile().width(),false);
    }
    private void plot(GuiGraphics g,int x,int y,int w,int h,RoadRibbon selected,double width,boolean side){
        if(w<5)return;
        double uiScale=ui.height/506.0;
        g.enableScissor((int)Math.floor(x*uiScale),(int)Math.floor(y*uiScale),(int)Math.ceil((x+w)*uiScale),(int)Math.ceil((y+h)*uiScale));
        g.fill(x,y,x+w,y+h,0xff7f9472);
        for(int i=x;i<x+w;i+=24)g.fill(i,y,i+1,y+h,0xff718767);
        for(int i=y;i<y+h;i+=24)g.fill(x,i,x+w,i+1,0xff718767);
        if(selected!=null){
            double minX=Double.POSITIVE_INFINITY,minZ=minX,maxX=-minX,maxZ=-minX;
            for(var s:selected.stations())for(double offset:new double[]{-width*.5,width*.5}){
                var p=s.at(offset);minX=Math.min(minX,p.x());maxX=Math.max(maxX,p.x());minZ=Math.min(minZ,p.z());maxZ=Math.max(maxZ,p.z());
            }
            var hub=side?null:ui.selectedHub();
            if(hub!=null){
                double reach=hub.cuts().values().stream().mapToDouble(Double::doubleValue).max().orElse(width)+width;
                minX=hub.node().position().x()-reach;maxX=minX+2*reach;minZ=hub.node().position().z()-reach;maxZ=minZ+2*reach;
            }
            double zoom=Math.min((w-10)/(maxX-minX+6),(h-10)/(maxZ-minZ+6));
            var view=new MapView(x+w*.5-(minX+maxX)*.5*zoom,y+h*.5-(minZ+maxZ)*.5*zoom,zoom);
            if(!side)for(var other:CityEditor.surfaces())paintRoad(g,view,other.ribbon(),other.segment().edge().profile().width(),false);
            paintRoad(g,view,selected,width,side);
            if(hub!=null){for(var turn:hub.turns())turnLine(g,view,hub,turn,0xff77a498);var focus=option(hub);if(focus!=null)turnLine(g,view,hub,focus,EditorStyle.CYAN);}
            if(side&&preview)for(var f:faces)triangle(g,view,f.a(),f.b(),f.c(),0xffd3c78c);
        }
        g.flush();g.disableScissor();
    }
    private record MapView(double x,double y,double scale){}
    private void paintRoad(GuiGraphics g,MapView v,RoadRibbon r,double w,boolean outline){
        for(int i=1;i<r.stations().size();i++){
            var a=r.stations().get(i-1);var b=r.stations().get(i);
            strip(g,v,a,b,-w/2,w/2,0xff4d5a61);strip(g,v,a,b,-.06,.06,0xffe4e8e7);
            if(outline){double edge=(ui.editLeft?-1:1)*w/2;strip(g,v,a,b,edge-.13,edge+.13,EditorStyle.CYAN);}
        }
    }
    private static void turnLine(GuiGraphics g,MapView v,RoadJunctions.Hub hub,RoadJunctions.Turn t,int color){
        var middle=hub.node().position();var last=t.a();
        for(int i=1;i<=12;i++){
            double f=i/12d;var p=t.a().mix(middle,f).mix(middle.mix(t.b(),f),f);
            var pose=g.pose();pose.pushPose();pose.translate(v.x()+last.x()*v.scale(),v.y()+last.z()*v.scale(),0);
            pose.mulPose(com.mojang.math.Axis.ZP.rotation((float)Math.atan2(p.z()-last.z(),p.x()-last.x())));
            g.fill(0,-1,Math.max(1,(int)Math.ceil(last.distance(p)*v.scale())),1,color);pose.popPose();last=p;
        }
    }
    private static void strip(GuiGraphics g,MapView v,RoadRibbon.Station a,RoadRibbon.Station b,double l,double r,int color){
        triangle(g,v,a.at(l),a.at(r),b.at(r),color);triangle(g,v,a.at(l),b.at(r),b.at(l),color);
    }
    private static void triangle(GuiGraphics g,MapView v,Point3 a,Point3 b,Point3 c,int color){
        var pose=g.pose().last().pose();var consumer=g.bufferSource().getBuffer(net.minecraft.client.renderer.RenderType.gui());
        // GUI quads are culled. Orient the triangle in screen coordinates.
        boolean reverse=(b.x()-a.x())*(c.z()-a.z())-(b.z()-a.z())*(c.x()-a.x())>0;
        for(var p:reverse?List.of(a,c,b,b):List.of(a,b,c,c))
            consumer.vertex(pose,(float)(v.x()+p.x()*v.scale()),(float)(v.y()+p.z()*v.scale()),0)
                    .color((color>>16)&255,(color>>8)&255,color&255,255).endVertex();
    }
}
