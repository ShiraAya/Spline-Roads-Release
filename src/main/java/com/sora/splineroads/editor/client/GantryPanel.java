package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.nbt.CompoundTag;

final class GantryPanel {
    private final EditorScreen screen;
    private int index, page;
    private UUID editingId;
    private List<Gantries.Gantry> displayed=List.of();
    // The commit reply can arrive before the client receives the new road.
    // Rebuild once when the list actually changes. Never reselect an editing target.
    void syncList(){
        if(!adding()||screen.busy())return;
        var road=screen.inspected();
        if(road==null)return;
        var next=road.segment().edge().gantries();
        if(displayed.equals(next))return;
        if(next.size()>displayed.size())page=(next.size()-1)/6;
        screen.redraw();
    }
    boolean adding(){return index<0;}
    private Gantries.Kind kind;
    private String meters,height,visible,title,subtitle,error="";
    private boolean reverse,picking,lifting,hidden,commitAfterPreview,heightCustomized;
    private AdvanceSigns.Options advance=AdvanceSigns.Options.DEFAULT;
    private FacilityTransform.Pose pose=FacilityTransform.Pose.IDENTITY;
    record Preview(List<RoadFixtures.Part> parts,List<Gantries.Face> symbols,List<Gantries.Inscription> signs){}
    private Gantries.Gantry ghostValue;private CrossSection ghostProfile;private Preview ghostPreview;
    private final Map<String,Gantries.LanePanel> lanes=new HashMap<>();
    private int activeLane;
    private final Map<String,GuideSigns.Legend> legends=new LinkedHashMap<>();
    private List<GuideSigns.Branch> routes=List.of();
    private Gantries.Kind originalKind;
    private int branchIndex;
    private boolean guideKind(){return kind==Gantries.Kind.INTERSECTION;}
    private List<GuideSigns.Branch> choices(){return kind==originalKind&&!routes.isEmpty()?routes:List.of(GuideSigns.THROUGH);}
    private GuideSigns.Branch currentBranch(){var list=choices();return list.get(Math.floorMod(branchIndex,list.size()));}
    private String legendKey(){return currentBranch().id();}
    private GuideSigns.Legend legend(){
        String key=legendKey();
        boolean primary=key.equals("through")||(!key.equals(GuideSigns.HEADER)&&choices().get(0).id().equals(key)&&choices().stream().noneMatch(b->b.side()==0));
        return legends.getOrDefault(key,primary?GuideSigns.Legend.EMPTY.with(GuideSigns.Field.MAIN,title).with(GuideSigns.Field.SUB,subtitle):GuideSigns.Legend.EMPTY);
    }
    private void word(int x,int y,int width,GuideSigns.Field f){
        var input=screen.field(x,y,width,legend().get(f),f.label);input.setMaxLength(128);
        input.setResponder(value->{legends.put(legendKey(),legend().with(f,value));screen.clearTaperPreview();});
    }
    private void guideFields(int r){
        var b=currentBranch();var values=choices();
        screen.control(r+13,181,190,22,b.label()+" "+(Math.floorMod(branchIndex,values.size())+1)+"/"+values.size(),false,()->{branchIndex++;screen.redraw();});
        word(r+13,228,190,GuideSigns.Field.MAIN);
        word(r+13,267,190,GuideSigns.Field.SUB);
    }
    private void guideLabels(GuiGraphics g,int r){
        label(g,"目的地",r+13,210);label(g,"目的地副文字",r+13,250);
    }
    private boolean panelKind(){return kind==Gantries.Kind.SPEED||kind==Gantries.Kind.LANE;}
    private List<CrossSection.Band> boards(){
        var flow=reverse?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
        return screen.inspected().segment().edge().profile().bands().stream().filter(b->(b.kind()==CrossSection.Kind.MOTOR||b.kind()==CrossSection.Kind.BUS)&&b.direction().permits(flow)).toList();
    }
    private Gantries.LanePanel defaultLanePanel(){
        int limit=screen.inspected().segment().edge().profile().speedLimit();
        String maximum=title.matches("[0-9]{1,3}")?title:kind==Gantries.Kind.SPEED&&index<0&&limit>0?Integer.toString(limit):"";
        return new Gantries.LanePanel(title.matches("[0-9]{1,3}")?"":title,subtitle.matches("[0-9]{1,3}")?"":subtitle,maximum,subtitle.matches("[0-9]{1,3}")?subtitle:"",false);
    }
    private void laneFields(int r){
        var boards=boards();if(boards.isEmpty())return;activeLane=Math.floorMod(activeLane,boards.size());
        String id=boards.get(activeLane).id();
        var panel=lanes.getOrDefault(id,defaultLanePanel());
        screen.control(r+13,184,190,23,"车道 "+(activeLane+1)+" / "+boards.size(),false,()->{activeLane++;screen.redraw();});
        if(kind==Gantries.Kind.LANE){
            screen.control(r+13,231,190,26,panel.closed()?"禁止通行 ×":"允许通行 ↓",false,()->{lanes.put(id,new Gantries.LanePanel(panel.vehicle(),panel.translation(),panel.maximum(),panel.minimum(),!panel.closed()));screen.clearTaperPreview();screen.redraw();});
        }else{
            String[] fields={panel.vehicle(),panel.translation(),panel.maximum(),panel.minimum()};
            String[] names={"车型","英文","最高限速","最低限速"};
            for(int i=0;i<4;i++){int k=i;var field=screen.field(r+13+(i%2)*97,230+(i/2)*43,91,fields[i],names[i]);
                if(i>=2)field.setFilter(v->v.matches("[0-9]{0,3}"));
                field.setResponder(v->{fields[k]=v;lanes.put(id,new Gantries.LanePanel(fields[0],fields[1],fields[2],fields[3],panel.closed()));screen.clearTaperPreview();});
            }
        }
    }
    GantryPanel(EditorScreen screen){this.screen=screen;}
    private void changed(){commitAfterPreview=false;screen.clearTaperPreview();}
    private void edit(UUID id){
        var road=screen.inspected();if(road==null){screen.returnToFacilities();return;}
        var signs=road.segment().edge().gantries();
        for(int i=0;i<signs.size();i++)if(signs.get(i).id().equals(id)){
            screen.inspectGantryRoad(road);
            screen.setMessage("正在编辑已有标牌，点击保存修改生效");
            select(i);
            return;
        }
        error="标牌已变化，请重新选择";screen.redraw();
    }
    void select(int value){
        var road=screen.inspected();if(road==null){screen.returnToFacilities();return;}
        if(value>=0&&value<road.segment().edge().gantries().size()&&!road.segment().edge().gantries().get(value).kind().available()){
            screen.openStoredSign(road,value);return;
        }
        changed();
        legends.clear();routes=List.of();originalKind=null;ghostValue=null;pose=FacilityTransform.Pose.IDENTITY;lifting=false;hidden=false;branchIndex=0;lanes.clear();activeLane=0;var fixtures=road.segment().edge().gantries();picking=false;index=Math.max(-1,Math.min(value,fixtures.size()-1));error="";
        editingId=index<0?null:fixtures.get(index).id();
        page=Math.max(0,index)/6;
        if(index<0){
            kind=Gantries.Kind.SIGN;reverse=road.segment().edge().profile().oneWayFlow()==CrossSection.Flow.REVERSE;meters=format(road.ribbon().length()/2);height=Double.toString(Gantries.defaultClearance(kind));heightCustomized=false;visible="128";title="";subtitle="";
            advance=AdvanceSigns.Options.DEFAULT.withTraffic(AdvanceSigns.leftTraffic(road.segment().edge().profile()));
        }else{
            var g=fixtures.get(index);pose=g.pose();hidden=Gantries.hidden(g);routes=g.routes();originalKind=g.kind();legends.putAll(g.legends());lanes.putAll(g.lanes());kind=g.kind();reverse=g.reverse();meters=format(Gantries.project(road.ribbon(),g.anchor()));height=Double.toString(g.clearance());visible=Double.toString(g.viewDistance());title=g.text();subtitle=g.secondary();
            advance=g.advance();heightCustomized=true;
        }screen.redraw();
    }
    private static String format(double v){return String.format(Locale.ROOT,"%.3f",v).replaceFirst("\\.?(?:0+)$","");}
    void click(Point3 point){
        if(screen.busy())return;
        if(point==null){error="请点击所选道路的可见路面";return;}
        changed();meters=format(Gantries.project(screen.inspected().ribbon(),point));picking=false;if(screen.facilitySnap())snap();error="位置已设置，点击安装";screen.redraw();
    }
    Point3 focus(){
        var road=screen.inspected();if(road==null)return null;
        try{
            var station=road.ribbon().station(Double.parseDouble(meters)).center();
            return RoadFixtures.offset(station,0,Double.parseDouble(height)*.5,0).add(pose.offset());
        }catch(IllegalArgumentException ex){return null;}
    }
    void marker(GuiGraphics g){
        var road=screen.inspected();if(road==null)return;
        try{
            var hover=picking?screen.gantryHover():null;double distance=hover==null?Double.parseDouble(meters):Gantries.project(road.ribbon(),hover);
            var st=road.ribbon().station(distance);
            var feet=Gantries.markerFeet(st,road.segment().edge().profile()).stream()
                .map(p->FacilityTransform.around(p,st.center(),pose.rotation(),pose.offset())).toList();
            var a=screen.project(feet.get(0));var b=screen.project(feet.get(1));if(a==null||b==null)return;
            double scale=screen.height/506.;double dx=(b[0]-a[0])/scale,dy=(b[1]-a[1])/scale;
            var pose=g.pose();pose.pushPose();pose.translate(a[0]/scale,a[1]/scale,0);pose.mulPose(com.mojang.math.Axis.ZP.rotation((float)Math.atan2(dy,dx)));
            int len=(int)Math.ceil(Math.hypot(dx,dy));g.fill(0,-1,len,1,EditorStyle.CYAN);g.fill(-2,-3,2,3,EditorStyle.CYAN);g.fill(len-2,-3,len+2,3,EditorStyle.CYAN);pose.popPose();
        }catch(NumberFormatException ignored){}
    }
    void controls(){
        var road=screen.inspected();if(road==null)return;
        int w=screen.logicalWidth(),r=w-227;var entries=road.segment().edge().gantries();
        displayed=entries;
        screen.control(18,100,148,27,"新建龙门架",index<0,()->{
            screen.setMessage("点选安装位置，或从左侧列表编辑已有标牌");
            select(-1);
        });
        page=Math.min(page,Math.max(0,entries.size()-1)/6);
        for(int i=page*6;i<Math.min(entries.size(),page*6+6);i++){
            var g=entries.get(i);screen.control(18,139+(i%6)*30,148,25,"编辑 · "+(g.text().isBlank()?g.kind().label:g.text()),g.id().equals(editingId),()->edit(g.id()));
        }
        if(page>0)screen.control(18,333,70,23,"上一页",false,()->{page--;screen.redraw();});
        if((page+1)*6<entries.size())screen.control(93,333,70,23,"下一页",false,()->{page++;screen.redraw();});
        screen.control(r+13,97,190,24,kind.label,false,()->{
            var enabled=Arrays.stream(Gantries.Kind.values()).filter(Gantries.Kind::available).toList();kind=enabled.get((enabled.indexOf(kind)+1)%enabled.size());
            if(index<0&&!heightCustomized)height=Double.toString(Gantries.defaultClearance(kind));
            changed();screen.redraw();
        });
        screen.positionFields(r+13,154,89,18,418,205,"里程",meters,v->meters=v);field(r+110,154,93,height,"净高",v->{height=v;heightCustomized=true;});
        if(kind==Gantries.Kind.SERVICE_AREA)serviceFields(r);
        else if(kind==Gantries.Kind.TOLL_ADVANCE){
            screen.control(r+13,190,190,25,advance.payment().label,false,()->{advance=advance.withPayment(advance.payment().next());changed();screen.redraw();});
            var distance=screen.field(r+13,250,190,advance.distance(),"预告距离");distance.setMaxLength(24);
            distance.setResponder(v->{advance=advance.withDistance(v);changed();});
        }else if(guideKind())guideFields(r);else if(panelKind())laneFields(r);else{field(r+13,212,190,title,"主文字",v->title=v);field(r+13,259,190,subtitle,"副文字",v->subtitle=v);}
        int lower=kind==Gantries.Kind.SERVICE_AREA?44:0;
        field(r+13,316+lower,89,visible,"可见距离",v->visible=v);screen.control(r+109,314+lower,94,24,reverse?"反向":"正向",false,()->{reverse=!reverse;changed();screen.redraw();});
        screen.control(r+13,344+lower,190,18,screen.facilitySnapLabel(),screen.facilitySnap(),()->{screen.toggleFacilitySnap();if(screen.facilitySnap())snap();changed();screen.redraw();});
        screen.control(r+13,365+lower,93,23,index<0?"预览设施":"预览修改",false,()->apply(false,false));
        screen.control(r+113,365+lower,90,23,"拆除",false,()->apply(true,true)).active=index>=0;
        screen.control(r+13,399+(lower==0?0:35),190,23,picking?"请点击所选道路路面":"点选安装位置",picking,()->{picking=!picking;error="请点击所选道路的可见路面";screen.redraw();});
        screen.control(18,367,70,25,"返回设施",false,screen::returnToFacilities);
        screen.control(91,367,76,25,index<0?"安装":"保存修改",true,this::install).active=!screen.busy();
        screen.toolbar(w);
        if(screen.busy())for(var child:screen.children())if(child instanceof net.minecraft.client.gui.components.AbstractWidget widget&&widget.getY()<459)widget.active=false;
    }
    private void serviceFields(int r){
        int i=0;for(var service:AdvanceSigns.Service.values()){
            int row=i/2,column=i%2;i++;
            screen.control(r+13+column*97,195+row*24,93,21,service.label+" · "+(advance.has(service)?"开":"关"),advance.has(service),()->{advance=advance.toggle(service);changed();screen.redraw();});
        }
        screen.control(r+13,245,190,23,advance.leftTraffic()?"靠左行驶 ↖":"靠右行驶 ↗",false,()->{advance=advance.withTraffic(!advance.leftTraffic());changed();screen.redraw();});
        field(r+13,286,190,title,"主文字",v->title=v);field(r+13,323,190,subtitle,"副文字",v->subtitle=v);
    }
    private void field(int x,int y,int w,String val,String label,java.util.function.Consumer<String> set){screen.field(x,y,w,val,label).setResponder(v->{set.accept(v);changed();});}
    private void install(){if(screen.busy())return;if(screen.taperReady())screen.confirmTaper();else apply(false,true);}
    void received(CompoundTag reply){
        if(reply.getBoolean("Error")||reply.getBoolean("BatchDone")){commitAfterPreview=false;return;}
        if(commitAfterPreview&&reply.hasUUID("BatchToken")){commitAfterPreview=false;screen.confirmTaper();}
    }
    private void apply(boolean remove,boolean commit){
        if(screen.busy())return;
        var s=screen.inspected();if(s==null)return;
        try{
            var t=new CompoundTag();if(index>=0)t.putUUID("FixtureId",editingId);
            t.putBoolean("Remove",remove);
            if(!remove){
                t.putBoolean("Hidden",hidden);t.put("Pose",com.sora.splineroads.editor.GraphStorage.facilityPose(pose));t.put("Advance",com.sora.splineroads.editor.GraphStorage.gantryOptions(advance));t.putDouble("Station",Double.parseDouble(meters));t.putDouble("Height",Double.parseDouble(height));t.putDouble("Visible",Double.parseDouble(visible));
                if(index<0&&kind==Gantries.Kind.SPEED&&s.segment().edge().profile().speedLimit()>0)
                    for(var band:boards())lanes.putIfAbsent(band.id(),defaultLanePanel());
                t.put("Legends",com.sora.splineroads.editor.GraphStorage.guideLegends(legends));t.putString("Kind",kind.name());t.putBoolean("Reverse",reverse);t.put("Lanes",com.sora.splineroads.editor.GraphStorage.lanePanels(lanes));t.putString("MainText",title);t.putString("SubText",subtitle);
            }
            error="";commitAfterPreview=commit;screen.applyGantry(t);
        }catch(IllegalArgumentException ex){commitAfterPreview=false;error=ex instanceof NumberFormatException?"里程、净高和可见距离须为有效数字":ex.getMessage();}
    }
    void edited(Point3 shift,int rotation,Map<String,GuideSigns.Legend> words,boolean hidden){adjust(shift,rotation);legends.putAll(words);this.hidden=hidden;}
    void adjust(Point3 shift,int rotation){
        pose=new FacilityTransform.Pose(pose.offset().add(shift),pose.rotation()+rotation);screen.clearTaperPreview();
    }
    void rotate(int steps){if(screen.busy())return;adjust(new Point3(0,0,0),steps);if(screen.facilitySnap())snap();error="朝向 "+pose.rotation()*15+"° · "+screen.facilityMoveHint();screen.redraw();}
    void beginHeight(){lifting=!screen.busy()&&!screen.facilitySnap();}
    boolean dragging(){return lifting;}
    void dragHeight(double amount){
        if(!lifting||screen.facilitySnap())return;
        try{adjust(new Point3(0,amount,0),0);}catch(IllegalArgumentException ex){error=ex.getMessage();}
    }
    void release(){lifting=false;screen.redraw();}
    private Gantries.Gantry draft(){
        var road=screen.inspected();if(road==null)return null;
        try{
            var at=road.ribbon().station(Double.parseDouble(meters)).center();
            return new Gantries.Gantry(index<0?new UUID(0,0):editingId,at,
                Double.parseDouble(height),kind,reverse,title,subtitle,Double.parseDouble(visible),lanes,0,choices(),legends).withRoutes(choices()).withPose(pose).withAdvance(advance);
        }catch(IllegalArgumentException ex){return null;}
    }
    Preview preview(){
        var item=draft();var road=screen.inspected();if(item==null||road==null)return null;
        // An existing sign is part of its road's static fixture mesh. Its
        // authoritative staged preview replaces that mesh; do not overlay a
        // second opaque copy while it is still installed or already staged.
        if(index>=0||screen.staged.containsKey(road.segment().edge().id())||screen.lanePreviewRoads.containsKey(road.segment().edge().id()))return null;
        var profile=road.segment().edge().profile();
        if(!item.equals(ghostValue)||!profile.equals(ghostProfile)){
            ghostValue=item;ghostProfile=profile;ghostPreview=new Preview(Gantries.frameParts(item,road.ribbon(),profile,road.segment().edge().structure()==RoadGraph.Structure.ELEVATED),
                Gantries.symbols(item,road.ribbon(),profile),Gantries.inscriptions(item,road.ribbon(),profile));
        }
        return ghostPreview;
    }
    private void snap(){
        var item=draft();var road=screen.inspected();if(item==null||road==null)return;
        double lift=Double.NEGATIVE_INFINITY;
        for(var foot:Gantries.supportFeet(item,road.ribbon(),road.segment().edge().profile())){
            var surface=screen.snapFacility(foot,Double.NaN,Double.NaN);lift=Math.max(lift,surface.y()-foot.y());
        }
        if(Double.isFinite(lift))pose=new FacilityTransform.Pose(pose.offset().add(new Point3(0,lift,0)),pose.rotation());
    }
    private static void label(GuiGraphics g,String s,int x,int y){EditorStyle.label(g,s,x,y,1.3f,EditorStyle.TEXT);}
    void draw(GuiGraphics g){
        int w=screen.logicalWidth(),r=w-227;
        marker(g);g.fill(0,0,w,36,EditorStyle.PANEL);g.fill(0,459,w,506,EditorStyle.PANEL);
        label(g,"SPLINE ROADS / 3.1.1",15,11);label(g,adding()?"新建龙门架":"编辑龙门架",w/3,11);
        EditorStyle.box(g,10,48,167,349,EditorStyle.PANEL,EditorStyle.LINE);label(g,"道路设施",19,65);
        EditorStyle.box(g,r,48,217,screen.rightPanelHeight(48),EditorStyle.PANEL,EditorStyle.LINE);label(g,"架体与朝向",r+13,69);label(g,"里程 / m",r+13,134);label(g,"净高 / m",r+111,134);
        if(kind==Gantries.Kind.SERVICE_AREA){
            EditorStyle.label(g,"提供服务 · 停车 P 必选",r+13,179,1.05f,EditorStyle.MUTED);
            EditorStyle.label(g,"主文字",r+13,273,1.05f,EditorStyle.MUTED);EditorStyle.label(g,"副文字",r+13,310,1.05f,EditorStyle.MUTED);
        }else if(kind==Gantries.Kind.TOLL_ADVANCE){
            label(g,"收费方式",r+13,175);EditorStyle.label(g,"预告距离（可含单位）",r+13,231,1.1f,EditorStyle.MUTED);
        }else if(guideKind())guideLabels(g,r);else if(!panelKind()){label(g,"主文字",r+13,193);label(g,"副文字",r+13,240);}
        else if(kind==Gantries.Kind.SPEED){label(g,"车型",r+13,212);label(g,"英文",r+110,212);label(g,"最高限速",r+13,255);label(g,"最低限速",r+110,255);}
        if(kind==Gantries.Kind.SERVICE_AREA)EditorStyle.label(g,"可见距离 / m",r+13,346,1.05f,EditorStyle.MUTED);else label(g,"可见距离 / m",r+13,296);
        EditorStyle.box(g,10,398,222,55,EditorStyle.PANEL,EditorStyle.LINE);
        EditorStyle.label(g,"坐标 X Y Z · 投影至路面中心线",18,402,1f,EditorStyle.MUTED);
        EditorStyle.fitLabel(g,error.isBlank()?screen.facilityMoveHint():error,18,439,205,1f,EditorStyle.TEXT);
        String message=screen.message();
        if(!message.isBlank()){
            int width=Math.max(100,r-245);EditorStyle.box(g,238,398,width,55,EditorStyle.PANEL,EditorStyle.LINE);
            var lines=EditorStyle.font().split(EditorStyle.styled(message),width-16);
            for(int i=0;i<Math.min(4,lines.size());i++)g.drawString(EditorStyle.font(),lines.get(i),246,405+i*11,EditorStyle.TEXT,false);
        }
    }
}
