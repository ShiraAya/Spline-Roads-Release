package com.sora.splineroads.editor.client;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import com.sora.splineroads.graph.CrossSection;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import static com.sora.splineroads.editor.client.EditorStyle.*;

/** Full-size library shown over the section editor. Browsing never changes the working profile. */
final class RoadPresetPanel {
    private static final int ROWS=8;
    private final EditorScreen editor;
    private final Consumer<RoadLibrary.Entry> pick;
    private RoadLibrary library=RoadLibrary.load();
    private RoadLibrary.Filter filter=RoadLibrary.Filter.ALL;
    private String group=library.hasCustom()?"自定义":"普通",query="",message="";
    private RoadLibrary.Search search;
    private int index,page;
    private EditBox input;

    RoadPresetPanel(EditorScreen editor,Consumer<RoadLibrary.Entry> pick){
        this.editor=editor;this.pick=pick;
        update();
    }
    private void update(){
        search=library.search(group,query,filter);
        page=Math.min(page,Math.max(0,(search.matches().size()-1)/ROWS));
        index=Math.max(page*ROWS,Math.min(index,search.matches().size()-1));
    }
    private RoadLibrary.Entry selected(){return search.matches().isEmpty()?null:search.matches().get(index);}
    private void reset(){
        page=index=0;
        update();
        editor.init();
    }
    private void page(int delta){
        page+=delta;index=page*ROWS;editor.init();
    }
    private void mark(RoadLibrary.Entry entry,boolean favorite){
        try{library.remember(entry,favorite);}
        catch(IOException ex){message="未能保存道路库偏好";}
    }
    private void use(){
        var choice=selected();
        if(choice!=null){mark(choice,false);pick.accept(choice);}
    }
    void cancel(){pick.accept(null);}
    void controls(int width){
        int split=width/2;
        int bw=(split-47)/4,i=0;
        for(String type:List.of("自定义","普通","高速","匝道")){
            editor.control(26+i++*(bw+4),61,bw,24,type,type.equals(group),()->{
                group=type;filter=RoadLibrary.Filter.ALL;query="";reset();
            });
        }
        input=editor.field(26,96,split-36,query,"搜索预设");
        input.setHint(styled("搜索预设名称 / ID"));
        input.setResponder(value->{
            query=value;reset();
            editor.setFocused(input);input.setCursorPosition(value.length());
        });
        i=0;
        for(var option:RoadLibrary.Filter.values())
            editor.control(26+i++*(bw+4),124,bw,22,option.label,filter==option,()->{filter=option;reset();});
        editor.control(26+3*(bw+4),124,bw,22,"刷新",false,()->{library=RoadLibrary.load();message="";reset();});
        for(int row=0;row<ROWS;row++){
            int slot=page*ROWS+row;
            if(slot>=search.matches().size())break;
            var entry=search.matches().get(slot);
            int y=155+29*row;
            editor.control(26,y,split-68,25,entry.label(),slot==index,()->{index=slot;editor.init();}).alignLeft();
            boolean favorite=search.favorites().contains(entry.key());
            editor.control(split-37,y,27,25,favorite?"★":"☆",favorite,()->{mark(entry,true);update();editor.init();});
        }
        editor.control(26,400,80,26,"上一页",false,()->page(-1)).active=page>0;
        editor.control(split-90,400,80,26,"下一页",false,()->page(1)).active=(page+1)*ROWS<search.matches().size();
        editor.control(width-250,466,112,30,"返回编辑",false,this::cancel);
        editor.control(width-128,466,112,30,"选用预设",true,this::use).active=selected()!=null;
    }
    void draw(GuiGraphics g,int width){
        int split=width/2,x=split+27,w=width-x-30;
        label(g,"道路横截面预设库",Math.max(188,width/2-74),11,1.45f,TEXT);
        box(g,12,48,split-10,397,PANEL,LINE);
        box(g,split+12,48,width-split-24,397,PANEL,LINE);
        String hint=message.isEmpty()?library.warning():message;
        fitLabel(g,hint.isEmpty()?"实例共享 · sr_roads/*.srr  ·  放入文件后点刷新":hint,
            18,476,width-278,1.1f,hint.isEmpty()?MUTED:0xffffb56c);
        int count=search.matches().size();
        fitLabel(g,(page+1)+" / "+Math.max(1,(count+ROWS-1)/ROWS)+" 页   ·   共 "+count+" 项",
            119,407,split-223,1.16f,MUTED);
        if(count==0){
            fitLabel(g,"没有匹配的预设",32,175,split-48,1.2f,MUTED);
            fitLabel(g,"可从横截面编辑器保存预设",x,80,w,1.45f,TEXT);
            fitLabel(g,"或将 .srr 文件放入当前游戏实例的 sr_roads 后刷新",x,114,w,1.18f,MUTED);
            return;
        }
        var entry=selected();var p=entry.profile();
        fitLabel(g,entry.label(),x,71,w,1.62f,TEXT);
        String type=switch(p.roadClass()){case HIGHWAY->"高速";case ORDINARY->"普通";case RAMP->"匝道";case TURN_LANE->"转弯车道";};
        fitLabel(g,(entry.custom()?"本地文件":"内置预设")+"  ·  "+type+"  ·  "+String.format(Locale.ROOT,"%.2f m",p.width())+
            "  ·  "+p.bands().size()+" 个组件",x,101,w,1.16f,CYAN);
        int left=x;double walked=0;
        for(var b:p.bands()){
            walked+=b.width();
            int right=x+(int)Math.round(w*walked/p.width());
            int color=switch(b.kind()){
                case BUS->0xffa54c44;case CYCLE->0xff438461;
                case PLANTING,MEDIAN->0xff7c986f;case WALK,CURB,BARRIER,SHOULDER->0xffb0b4ac;
                default->0xff4d575d;
            };
            if(right>left){
                g.fill(left,142,right,245,LINE);
                if(right>left+1)g.fill(left+1,143,right,244,color);
            }
            if(right-left>10){
                String arrow=switch(b.direction()){
                    case FORWARD->"→";case REVERSE->"←";case BOTH->"↔";
                    case NONE->switch(b.kind()){
                        case WALK->"步";case CURB->"缘";case PLANTING->"绿";case MEDIAN->"中";
                        case BARRIER->"栏";case NOISE_WALL->"墙";case SHOULDER->"肩";default->"·";};
                };
                centered(g,arrow,left,right,181,1.65f);
                centered(g,new java.text.DecimalFormat("0.##").format(b.width()),left,right,222,1.04f);
            }
            left=right;
        }
        long lanes=p.bands().stream().filter(b->b.kind()==CrossSection.Kind.MOTOR||b.kind()==CrossSection.Kind.BUS).count();
        fitLabel(g,"机动车及公交车道    "+lanes+"    ·    限速    "+(p.speedLimit()==0?"未设置":p.speedLimit()+" km/h"),x,270,w,1.2f,TEXT);
        fitLabel(g,"道路灯    "+p.lighting().side().label+"    ·    高架中分    "+p.medianConversion().label,x,300,w,1.2f,TEXT);
        fitLabel(g,"ID    "+p.id(),x,336,w,1.03f,MUTED);
        fitLabel(g,"选用后可继续编辑，已建道路不会随之改变。",x,396,w,1.1f,MUTED);
    }
    private static void centered(GuiGraphics g,String s,int left,int right,int y,float size){
        int width=font().width(styled(s));
        size=Math.min(size,(right-left-3f)/Math.max(1,width));
        label(g,s,left+(int)((right-left-width*size)/2),y,size,TEXT);
    }
}
