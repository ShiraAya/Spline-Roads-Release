package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.GraphStorage;
import com.sora.splineroads.graph.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.nbt.CompoundTag;
import java.util.*;

final class FixturePanel {
    static final String MODE="设施选择";
    private static final Point3 ZERO=new Point3(0,0,0);
    private final EditorScreen ui;
    GantryPicking.Hit hit;
    Point3 shift=ZERO;
    private Point3 grab,startShift;
    private double plane;
    private int field;
    int rotation;
    private boolean hidden;
    private List<String> fields=List.of();
    private final Map<String,String> words=new LinkedHashMap<>();
    private final Map<String,GuideSigns.Legend> legends=new LinkedHashMap<>();
    FixturePanel(EditorScreen ui){this.ui=ui;}
    private JunctionFurniture.Edit previous(){return hit.hub().node().furniture().getOrDefault(hit.key(),JunctionFurniture.Edit.DEFAULT);}
    void open(GantryPicking.Hit target){
        hit=target;shift=ZERO;rotation=0;grab=null;field=0;words.clear();legends.clear();hidden=false;
        if(hit.gantry()){
            var sign=hit.gantryValue();hidden=Gantries.hidden(sign);legends.putAll(sign.legends());
            var entries=new ArrayList<String>();
            for(var branch:sign.routes())for(var f:GuideSigns.Field.values()){
                if(sign.kind()==Gantries.Kind.JUNCTION&&(f==GuideSigns.Field.EXIT||f==GuideSigns.Field.DISTANCE))continue;
                entries.add(branch.id()+"/"+f.name());
            }
            if(sign.kind()==Gantries.Kind.JUNCTION)for(var f:List.of(GuideSigns.Field.EXIT,GuideSigns.Field.DISTANCE))entries.add(GuideSigns.HEADER+"/"+f.name());
            fields=List.copyOf(entries);
        }else if(hit.sign()!=null){
            hidden=previous().hidden();fields=hit.sign().fields();
            for(var key:fields)if(previous().words().containsKey(key))words.put(key,previous().words().get(key));
        }else fields=List.of();
    }
    Map<String,GuideSigns.Legend> editedLegends(){return Map.copyOf(legends);}
    boolean hidden(){return hidden;}
    private String movement(){
        String group=branch();
        if(hit.gantry()){
            if(group.equals(GuideSigns.HEADER))return "共用附牌";
            return hit.gantryValue().routes().stream().filter(r->r.id().equals(group)).map(GuideSigns.Branch::label).findFirst().orElse("标牌");
        }
        if(!group.startsWith("arm:"))return "路名";
        UUID destination=UUID.fromString(group.substring(4));
        return hit.hub().turns().stream().filter(t->t.key().from().equals(hit.key().port())&&t.key().to().equals(destination))
            .map(RoadJunctions.Turn::movement).findFirst().orElse("方向");
    }
    private String name(){
        var key=fields.get(field);String suffix=key.substring(key.lastIndexOf('/')+1);
        if(hit.gantry())return GuideSigns.Field.valueOf(suffix).label;
        return suffix.equals("sub")?"副文字":"主文字";
    }
    private String branch(){var key=fields.get(field);return key.substring(0,key.lastIndexOf('/'));}
    private GuideSigns.Field legendField(){var key=fields.get(field);return GuideSigns.Field.valueOf(key.substring(key.lastIndexOf('/')+1));}
    private GuideSigns.Legend legend(){return legends.getOrDefault(branch(),hit.gantryValue().legend(branch()));}
    private String text(){var key=fields.get(field);return hit.gantry()?legend().get(legendField()):words.getOrDefault(key,hit.sign().words().getOrDefault(key,""));}
    private boolean optionalPanels(){return hit.gantry()&&!fields.isEmpty()&&switch(hit.gantryValue().kind()){
        case FORK,EXIT,JUNCTION -> true;default -> false;
    };}
    private void toggleLegend(int option){
        var value=legend();
        legends.put(branch(),new GuideSigns.Legend(value.words(),option==0?!value.number():value.number(),
            option==1?!value.roadName():value.roadName(),option==2?!value.exit():value.exit(),option==3?!value.distance():value.distance()));
        ui.clearTaperPreview();ui.redraw();
    }
    private void legendSwitch(int x,int y,String label,boolean enabled,int option){
        ui.control(x,y,91,24,label+(enabled?" · 显示":" · 隐藏"),enabled,()->toggleLegend(option));
    }
    void controls(){
        int w=ui.logicalWidth(),r=w-227;
        ui.control(r+14,92,188,26,"返回选择",false,ui::leaveFixture);
        if(!fields.isEmpty()){
            ui.control(r+14,125,188,24,movement()+" · "+name()+" "+(field+1)+"/"+fields.size(),false,()->{field=(field+1)%fields.size();ui.redraw();});
            var entry=ui.field(r+14,155,188,text(),name());entry.setMaxLength(128);
            entry.setResponder(value->{
                if(hit.gantry())legends.put(branch(),legend().with(legendField(),value));else words.put(fields.get(field),value);
                ui.clearTaperPreview();
            });
        }
        int offset=optionalPanels()?62:0;
        if(optionalPanels()){
            var current=legend();
            if(!branch().equals(GuideSigns.HEADER)){
                legendSwitch(r+14,188,"道路编号",current.number(),0);
                legendSwitch(r+111,188,"道路名称",current.roadName(),1);
            }
            if(hit.gantryValue().kind()!=Gantries.Kind.JUNCTION||branch().equals(GuideSigns.HEADER)){
                legendSwitch(r+14,218,"出口",current.exit(),2);
                legendSwitch(r+111,218,"距离",current.distance(),3);
            }
        }
        if(hit.head()==null&&hit.lamp()==null)ui.control(r+14,188+offset,188,25,hidden?"重新显示":"隐藏标牌",hidden,()->{hidden=!hidden;ui.clearTaperPreview();ui.redraw();});
        ui.control(r+14,222+offset,188,25,ui.facilitySnapLabel(),ui.facilitySnap(),()->{ui.toggleFacilitySnap();if(ui.facilitySnap())snap(Double.NaN,Double.NaN);ui.clearTaperPreview();ui.redraw();});
        ui.control(r+14,254+offset,91,25,hit.lamp()!=null?"左转 15°":"↶ 15°",false,()->rotate(-1));
        ui.control(r+111,254+offset,91,25,hit.lamp()!=null?"右转 15°":"15° ↷",false,()->rotate(1));
        ui.control(r+14,287+offset,91,26,"预览修改",false,this::preview);
        ui.control(r+111,287+offset,91,26,"确认变更",true,ui::confirmTaper).active=ui.taperReady();
        if(hit.gantry()&&hit.gantryValue().kind().available())ui.control(r+14,321+offset,188,25,"架体与文字属性",false,()->ui.openGantryProperties(hit));
        ui.toolbar(w);
    }
    void draw(GuiGraphics g){
        int w=ui.logicalWidth(),r=w-227;
        g.fill(0,0,w,36,EditorStyle.PANEL);g.fill(0,459,w,506,EditorStyle.PANEL);
        EditorStyle.label(g,"设施选择",15,11,1.3f,EditorStyle.TEXT);
        EditorStyle.box(g,r,48,217,optionalPanels()?371:309,EditorStyle.PANEL,EditorStyle.LINE);
        EditorStyle.label(g,hit.title(),r+14,65,1.4f,EditorStyle.TEXT);
        if(hit.lamp()!=null){
            var p=hit.foot().add(shift);
            EditorStyle.fitLabel(g,"拖动灯杆或灯头，预览后确认",r+14,136,188,1,EditorStyle.MUTED);
            EditorStyle.fitLabel(g,String.format(Locale.ROOT,"X %.2f  Y %.2f  Z %.2f",p.x(),p.y(),p.z()),r+14,161,188,1,EditorStyle.TEXT);
        }
        if(hit.head()!=null)EditorStyle.fitLabel(g,"相位与时长可在路口信号面板调整",r+14,144,188,1,EditorStyle.MUTED);
        EditorStyle.fitLabel(g,ui.facilityMoveHint(),20,398,Math.min(w-40,400),1,EditorStyle.MUTED);
        EditorStyle.box(g,12,410,Math.min(w-24,340),36,EditorStyle.PANEL,EditorStyle.LINE);
        EditorStyle.fitLabel(g,ui.message(),20,423,Math.min(w-40,324),1,EditorStyle.TEXT);
    }
    void begin(double x,double y,Point3 surface){
        plane=surface.y();grab=ui.onPlane(x,y,plane);if(grab==null)grab=surface;startShift=shift;
    }
    boolean dragging(){return grab!=null;}
    void drag(double x,double y,double vertical,boolean lifting){
        var at=lifting?null:ui.onPlane(x,y,plane);
        if(grab==null||!lifting&&at==null)return;
        if(lifting&&ui.facilitySnap())return;
        var next=lifting?new Point3(shift.x(),shift.y()+vertical,shift.z()):new Point3(startShift.x()+at.x()-grab.x(),shift.y(),startShift.z()+at.z()-grab.z());
        if(!next.equals(shift)){shift=next;if(!lifting&&ui.facilitySnap())snap(x,y);ui.clearTaperPreview();}
    }
    void release(){grab=null;ui.redraw();}
    void rotate(int steps){
        if(ui.busy())return;
        rotation=Math.floorMod(rotation+steps,24);if(ui.facilitySnap())snap(Double.NaN,Double.NaN);ui.clearTaperPreview();ui.redraw();
    }
    private void snap(double x,double y){
        var foot=hit.foot();
        var supports=hit.gantry()?Gantries.supportFeet(hit.gantryValue(),hit.road().ribbon(),hit.road().segment().edge().profile()):List.of(foot);
        double lift=Double.NEGATIVE_INFINITY;
        for(var support:supports){
            var moved=FacilityTransform.around(support,foot,rotation,shift);var placed=ui.snapFacility(moved,x,y);
            lift=Math.max(lift,placed.y()-moved.y());
        }
        if(Double.isFinite(lift))shift=shift.add(new Point3(0,lift,0));
    }
    boolean currentTarget(){
        if(hit==null||hit.lamp()==null)return true;
        var road=CityEditor.surface(hit.road().segment().edge().id());
        if(road==null||road.version()!=hit.road().version())return false;
        var lights=road.segment().edge().streetLights();
        return hit.index()>=0&&hit.index()<lights.size()&&hit.lamp().equals(lights.get(hit.index()))
            &&GantryPicking.editableLamp(road,hit.lamp());
    }
    private void preview(){
        try{
            var tag=new CompoundTag();
            if(hit.lamp()!=null){
                if(!currentTarget()){ui.clearTaperPreview();throw new IllegalArgumentException("路灯已变化，请返回选择后重新点选");}
                tag.putUUID("Road",hit.road().segment().edge().id());tag.putInt("LampIndex",hit.index());
                tag.put("LampFoot",GraphStorage.point(hit.foot()));tag.put("Shift",GraphStorage.point(shift));
                tag.putInt("Rotation",rotation);ui.previewFixture("streetLight",tag);
            }else if(hit.gantry()){
                tag.putUUID("FixtureId",hit.gantryValue().id());tag.put("Shift",GraphStorage.point(shift));tag.putInt("Rotation",rotation);
                tag.putBoolean("Hidden",hidden);tag.put("Legends",GraphStorage.guideLegends(legends));ui.previewFixture("rampSign",tag);
            }else{
                var key=hit.key();tag.putUUID("Node",hit.hub().node().id());tag.putUUID("Port",key.port());tag.putInt("Slot",key.slot());
                var edit=new JunctionFurniture.Edit(previous().offset().add(shift),hidden,words,previous().rotation()+rotation);
                tag.put("Edit",GraphStorage.fixtureEdit(edit));ui.previewFixture("junctionFixture",tag);
            }
        }catch(IllegalArgumentException bad){ui.setMessage(bad.getMessage());ui.redraw();}
    }
}
