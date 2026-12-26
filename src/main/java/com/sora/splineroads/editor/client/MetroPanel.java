package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.EditorNetwork;
import com.sora.splineroads.editor.MetroBridge;
import com.sora.splineroads.editor.MetroPlan;
import com.sora.splineroads.editor.MetroWorks;
import com.sora.splineroads.editor.MetroPlan.*;
import com.sora.splineroads.graph.Point3;
import java.util.*;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.phys.Vec3;
import static com.sora.splineroads.editor.client.EditorStyle.*;

/** Station order, access and level choices stay local until the server has surveyed
 * the route. The only build input is the token for the currently visible plan. */
final class MetroPanel {
    static final String NAME="地铁";
    private static final String NEED="无可用 MTR · 仅建站，原木标记节点";
    private static final int PAGE=4;
    private Mode mode=Mode.SINGLE;
    private Direction direction=Direction.EAST;
    private List<Site> sites=List.of();
    private final Map<UUID,Integer> badgeRows=new HashMap<>();
    private final List<Site> chosen=new ArrayList<>(2);
    private boolean loaded,access,turnback;
    private int page,side=1;
    private enum ExitTool { ADD, MOVE, SELECT }
    private ExitTool exitTool=ExitTool.ADD;
    private boolean waitingForCenter,editingExits,dragging,editingStyle;
    private int exit=-1;
    private double pressX,pressY;
    private BlockPos dragPoint;
    private final EditorScreen ui;
    private final List<Draft> stops=new ArrayList<>();
    private int selected=-1,serial,excavate,place;
    private Draft first=new Draft(1);
    private String siding="",coords="",newName="";
    private boolean picking,enabled,transit;
    private MetroPlan plan;
    private MetroPlan extensionDraft;
    private List<Stop> rejectedStops=List.of();
    private long[] entrances=new long[0];
    private UUID token;
    private MetroPreview preview;
    private Control confirm;

    // A builder may need to close the editor to walk out of the work area.
    // Save just the form on screen removal, never a survey, screen or approval.
    private record Form(List<Draft> stops,int selected,int serial,Draft first,
                        String siding,String coords,Direction direction,
                        List<Site> chosen,boolean access,boolean turnback,int side,long committing){}
    private final EnumMap<Mode,Form> forms=new EnumMap<>(Mode.class);
    private record Saved(UUID owner,Mode mode,Map<Mode,Form> forms){}
    private static Saved saved;
    private long committing;
    static void leaveWorld(){saved=null;}
    private Form form(){
        return new Form(List.copyOf(stops),selected,serial,first,siding,coords,direction,
                List.copyOf(chosen),access,turnback,side,committing);
    }
    private void restore(Mode next){
        mode=next;
        var f=forms.remove(mode);
        clear();
        if(f==null)return;
        stops.addAll(f.stops);selected=f.selected;serial=f.serial;first=f.first;
        siding=f.siding;coords=f.coords;direction=f.direction;side=f.side;
        chosen.addAll(f.chosen);access=f.access;turnback=f.turnback;committing=f.committing;
    }
    private void switchMode(Mode next){
        if(mode==next)return;
        if(!transit&&next!=Mode.SINGLE){ui.setMessage(NEED);return;}
        forms.put(mode,form());restore(next);
        if(choosingBase()||mode==Mode.LINK){readSites();return;}
        ui.setMessage(hint());ui.redraw();
    }
    void stash(UUID owner){
        if(!enabled)return;
        var copy=new EnumMap<>(forms);copy.put(mode,form());
        saved=new Saved(owner,mode,Map.copyOf(copy));
    }
    static void finished(long request,MetroPanel open){
        if(request<=0)return;
        if(saved!=null&&saved.forms.values().stream().anyMatch(f->f.committing==request)){
            var copy=new EnumMap<Mode,Form>(Mode.class);copy.putAll(saved.forms);
            copy.values().removeIf(f->f.committing==request);
            saved=copy.isEmpty()?null:new Saved(saved.owner,saved.mode,Map.copyOf(copy));
        }
        if(open==null)return;
        open.forms.values().removeIf(f->f.committing==request);
        if(open.committing==request){
            open.completed();
            if(open.ui.metro()&&!open.ui.busy()){open.ui.setMessage("地铁工程已完成");open.ui.redraw();}
        }
    }
    private void resume(){
        var prior=saved;saved=null;
        var player=net.minecraft.client.Minecraft.getInstance().player;
        if(prior==null||player==null||!prior.owner.equals(player.getUUID()))return;
        forms.putAll(prior.forms);restore(prior.mode);
    }
    private static final class Draft {
        BlockPos at;
        String name,one="1",two="2",height="14",length="64",width="9";
        List<BlockPos> exits=List.of();
        List<Integer> turns=List.of();
        List<Site> groups=List.of();
        boolean suggested,explicitHeight;
        Style entryStyle=Style.LIGHT,platformStyle=Style.LIGHT,hallStyle=Style.LIGHT;
        boolean island=true;
        Level level=Level.UNDERGROUND;
        Draft(int id){name="车站 "+id;}
        int offset(){
            if(level==Level.GROUND)return 0;
            int metres=number(height,"高差");
            if(metres<=0)throw new IllegalArgumentException("请填写正数高差（米）");
            return level==Level.ELEVATED?metres:-metres;
        }
        int length(){return number(length,"站台长度");}
        int width(){return number(width,"站台宽度");}
        List<Integer> directions(int n){
            var values=new ArrayList<>(Collections.nCopies(n,0));
            for(int i=0;i<Math.min(n,turns.size());i++)values.set(i,turns.get(i));
            return values;
        }
        void portals(List<BlockPos> positions,List<Integer> directions){
            exits=List.copyOf(positions);turns=List.copyOf(directions);
        }
        Stop stop(){return stop(exits,turns);}
        Stop stop(List<BlockPos> points,List<Integer> directions){
            return new Stop(at,name.strip(),level,offset(),island,one.strip(),two.strip(),length(),width(),points,
                    false,entryStyle,platformStyle,hallStyle,directions);
        }
        void copyStyle(Draft other){
            level=other.level;island=other.island;height=other.height;
            length=other.length;width=other.width;
            entryStyle=other.entryStyle;platformStyle=other.platformStyle;hallStyle=other.hallStyle;
        }
    }
    MetroPanel(EditorScreen ui){this.ui=ui;}
    MetroPreview preview(){return preview;}
    int selectedStation(){return selected;}
    int selectedExit(){return exit;}
    // Never grants build approval. During a drag only the visual copy moves.
    MetroPlan draftPlan(){
        if(!enabled||mode==Mode.LINK||choosingBase()||mode!=Mode.EXTEND&&stops.isEmpty())return null;
        if(plan!=null&&dragPoint==null)return plan;
        if(mode==Mode.EXTEND&&extensionDraft!=null)return extensionDraft;
        try{
            var drafts=new ArrayList<Stop>();
            var along=heading();
            if(mode==Mode.EXTEND){
                // The local drawing also needs every existing transfer socket.
                // Only the selected base goes on the wire; the server resolves
                // this same list from its own registry before issuing a token.
                var r=new Request(List.of(expansion()),first.length(),null,mode,along,first.groups,false,false);
                extensionDraft=new MetroPlan(r,along,List.of());
                return extensionDraft;
            }
            for(int i=0;i<stops.size();i++){
                var draft=stops.get(i);
                if(i==selected&&dragPoint!=null){
                    var pts=new ArrayList<>(points(i));
                    if(exit<0||exit>=pts.size())return null;
                    pts.set(exit,dragPoint);drafts.add(draft.stop(pts,draft.directions(pts.size())));
                }else drafts.add(draft.stop());
            }
            var data=new Request(drafts,drafts.get(0).length(),null,mode,along,chosen,false,false);
            return new MetroPlan(data,along,List.of(),null,!transit);
        }catch(IllegalArgumentException incomplete){return null;}
    }
    boolean picking(){return enabled&&picking;}
    private Draft current(){return selected<0?first:stops.get(selected);}
    private static int number(String text,String label){
        try{return Integer.parseInt(text.strip());}
        catch(NumberFormatException bad){throw new IllegalArgumentException(label+"请填写整数");}
    }
    private static BlockPos position(String text,String label){
        var values=text.strip().split("[,，\\s]+");
        if(values.length!=3)throw new IllegalArgumentException(label+"请填写 X Y Z 三个整数");
        var p=new BlockPos(number(values[0],label),number(values[1],label),number(values[2],label));
        if(!p.equals(BlockPos.of(p.asLong())))throw new IllegalArgumentException(label+"超出坐标范围");
        return p;
    }
    private static String show(BlockPos p){return p.getX()+" "+p.getY()+" "+p.getZ();}
    private void discard(){
        plan=extensionDraft=null;token=null;preview=null;entrances=new long[0];rejectedStops=List.of();
        if(confirm!=null)confirm.active=false;
    }
    private void invalidate(){discard();picking=false;ui.clearMetroConflict();}
    void forgetPreview(){
        invalidate();sites=List.of();badgeRows.clear();loaded=false;page=0;finishExits();editingStyle=false;
    }
    private boolean ready(){
        return switch(mode){
            case SINGLE->stops.size()==1;
            case LINK->loaded&&chosen.size()==2;
            case GROUP->stops.size()>=2;
            case EXTEND->chosen.size()==1;
        };
    }
    private boolean choosingBase(){return mode==Mode.EXTEND&&chosen.isEmpty();}
    private String hint(){
        if(waitingForCenter)return "点地面固定站心 · 入口保持原位 · 右键取消";
        if(editingExits)return switch(exitTool){
            case ADD->"点地面添加入口 · 拖动编号移位 · R 旋转 · Delete 删除";
            case MOVE->"点击新位置移动入口 "+exitName(exit)+" · 右键取消选点";
            case SELECT->"拖动编号移位 · R 旋转 · 点「添加入口」继续布置";
        };
        if(choosingBase())return "选择要增建站台的原站 · 运营线路由玩家在 MTR 配置";
        if(mode==Mode.EXTEND)return "选择新站台的高度、朝向和位置 · 预览站内换乘通道";
        if(!transit)return NEED;
        if(ready())return "请预览本次工程 · 车厂与运营由玩家在 MTR 设置";
        return switch(mode){
            case EXTEND->"请确认新站台组的尺寸与编号";
            case SINGLE->"先点路边放入口 A · 自动拟定站心 · 可再加入口或调整站台";
            case GROUP->"顺序点地面放站，至少两站 · 点站名切换编辑";
            case LINK->!loaded?"请读取站表，选择单独建造的车站":"点车站改名 · 再选另一站接轨 · 点已选站取消";
        };
    }
    void enter(){
        if(!enabled){enabled=true;transit=MetroBridge.available();resume();}
        if(!transit&&mode!=Mode.SINGLE)restore(Mode.SINGLE);
        forgetPreview();
        if(choosingBase()||mode==Mode.LINK){readSites();return;}
        ui.setMessage(!transit?NEED:stops.isEmpty()?hint():"已保留本次编辑的站点 · 重新预览后可建造");
    }
    private void clear(){
        committing=0;stops.clear();serial=0;first=new Draft(1);selected=-1;coords=siding=newName="";side=1;
        direction=Direction.EAST;chosen.clear();access=turnback=false;
        forgetPreview();
    }
    private void completed(){
        if(mode!=Mode.SINGLE){
            if(mode==Mode.EXTEND){
                // The legacy shortcut consumed the selected A station. A fresh
                // link should not silently reuse that endpoint after building.
                var used=chosen.get(0);
                restore(Mode.LINK);
                if(chosen.size()==1&&chosen.get(0).equals(used))clear();
            }
            else clear();
            return;
        }
        // Keep dimensions and orientation for the next station, never its site or name.
        var previous=current();
        first=new Draft(serial+1);
        first.copyStyle(previous);
        first.one=previous.one;first.two=previous.two;
        committing=0;stops.clear();selected=-1;coords="";forgetPreview();
    }
    private void changed(){
        committing=0;invalidate();ui.setMessage(hint());
    }
    private void select(int index){
        selected=index;picking=false;exit=-1;dragging=false;dragPoint=null;ui.redraw();
    }
    private void move(int delta){
        Collections.swap(stops,selected,selected+delta);
        changed();select(selected+delta);
    }
    private void style(Level value){
        var s=current();
        if(s.level==value)return;
        if(mode==Mode.EXTEND){
            var original=chosen.get(0).stop();
            s.level=value;
            // A surface platform at the same centre would either coincide
            // with the original one or run into the elevated concourse.
            boolean beside=value==Level.GROUND&&side==0&&(original.level()==Level.GROUND
                    ||original.level()==Level.ELEVATED&&original.offset()<21);
            if(beside)side=freeSide();
            suggestHeight();changed();
            if(beside)ui.setMessage("原站同一位置放不下地面站台 · 已选侧边，可调整方位");
            ui.redraw();return;
        }
        s.level=value;s.height=switch(value){case GROUND->"0";case ELEVATED->"14";case UNDERGROUND->"14";};
        changed();ui.redraw();
    }
    private void platform(boolean island){
        if(current().island==island)return;
        var s=current();
        if(s.width.equals(s.island?"9":"7"))s.width=island?"9":"7";
        s.island=island;changed();ui.redraw();
    }
    private void typed(boolean move){
        try{place(position(coords,"地表坐标"),move);}
        catch(IllegalArgumentException bad){ui.setMessage(bad.getMessage());}
    }
    private void place(BlockPos p,boolean move){
        if(!enabled||ui.busy())return;
        if(mode==Mode.LINK)return;
        if(mode==Mode.SINGLE)move=!stops.isEmpty();
        for(int i=0;i<stops.size();i++)if(stops.get(i).at.equals(p)){
            if(move&&i==selected)break;
            if(!move||selected==i){coords="";select(i);}
            ui.setMessage("此处已有第 "+(i+1)+" 站");return;
        }
        if(!move){
            var previous=current();
            var s=stops.isEmpty()?first:new Draft(serial+1);
            s.copyStyle(previous);
            serial++;stops.add(s);selected=stops.size()-1;
        }
        current().at=p;current().suggested=false;coords="";changed();
        if(waitingForCenter){
            waitingForCenter=false;exitTool=ExitTool.SELECT;
            ui.setMessage("已固定站心 "+show(p)+" · 各入口保持原位");ui.redraw();return;
        }
        ui.setMessage(mode==Mode.SINGLE?"站中心 "+show(p)+" · 再点地面可移站":
                "第 "+(selected+1)+" 站 · "+show(p)+(stops.size()<2?" · 请继续放置下一站":" · 继续加站或预览工程"));
        ui.redraw();
    }
    void place(Vec3 at){
        if(!enabled){ui.setMessage(NEED);return;}
        if(mode==Mode.LINK||choosingBase()){
            var site=at==null?null:siteAt(at);
            if(site==null)ui.setMessage(hint());else choose(site);
            return;
        }
        if(mode==Mode.EXTEND){ui.setMessage(hint());return;}
        if(at==null){ui.setMessage("请选择已加载的地表或输入坐标");return;}
        if(waitingForCenter){place(surface(at),selected>=0);return;}
        if(mode==Mode.SINGLE&&stops.isEmpty()){addExit(surface(at));return;}
        if(editingExits){
            switch(exitTool){
                case ADD->addExit(surface(at));
                case MOVE->moveExit(surface(at));
                case SELECT->ui.setMessage(hint());
            }
            return;
        }
        place(surface(at),false);
    }
    void removeSelected(){
        if(ui.busy())return;
        if(editingStyle){toggleStyles();return;}
        if(editingExits){removeExit();return;}
        if(mode==Mode.EXTEND){cancelExtension();return;}
        if(mode==Mode.LINK){if(!chosen.isEmpty())choose(chosen.get(chosen.size()-1));return;}
        if(selected<0)return;
        stops.remove(selected);
        if(stops.isEmpty()){selected=-1;first=new Draft(1);serial=0;}
        else selected=Math.min(selected,stops.size()-1);
        changed();ui.redraw();
    }
    void back(){
        if(!enabled)return;
        if(picking){picking=false;ui.setMessage("已退出侧线选点");ui.redraw();}
        else if(editingStyle)toggleStyles();
        else if(waitingForCenter){waitingForCenter=false;ui.setMessage(hint());ui.redraw();}
        else if(editingExits){if(exitTool==ExitTool.MOVE)useExitTool(ExitTool.SELECT);else closeExits();}
        else if(mode==Mode.LINK||mode==Mode.EXTEND)removeSelected();
        else if(!stops.isEmpty()){selected=stops.size()-1;removeSelected();}
    }
    private static BlockPos surface(Vec3 at){return BlockPos.containing(at.x,Math.ceil(at.y-1e-5),at.z);}
    private Direction heading(){
        if(mode!=Mode.GROUP||stops.size()<2)return direction;
        var delta=stops.get(stops.size()-1).at.subtract(stops.get(0).at);
        if(Math.abs(delta.getX())>=Math.abs(delta.getZ()))return delta.getX()>0?Direction.EAST:Direction.WEST;
        return delta.getZ()>0?Direction.SOUTH:Direction.NORTH;
    }
    private List<BlockPos> points(int index){
        if(index<0||index>=stops.size())return List.of();
        var s=stops.get(index);
        // Editing one portal after a survey must keep the other portals at
        // their surveyed positions, including any automatic road clearance.
        if(plan!=null){
            int start=0;
            for(int i=0;i<index;i++)start+=exitCount(i);
            int end=start+exitCount(index);
            if(end<=entrances.length)return Arrays.stream(entrances,start,end).mapToObj(BlockPos::of).toList();
        }
        if(!s.exits.isEmpty())return s.exits;
        // Same automatic landing calculation as the build, including the
        // group axis when the last station lies west or north of the first.
        Stop stop;
        try{
            // A failed road fit can still have moved the automatic stairs or
            // shifted their grade. Keep the handles on that same ghost until
            // an edit materializes the mouths or invalidates the survey.
            stop=plan!=null?plan.request().stops().get(index):
                    index<rejectedStops.size()?rejectedStops.get(index):s.stop();
        }
        catch(IllegalArgumentException incomplete){return List.of();}
        if(!stop.exits().isEmpty())return stop.exits();
        var req=new Request(List.of(stop),stop.length(),null,mode,heading(),List.of(),false,false);
        return MetroWorks.entrances(new MetroPlan(req,heading(),List.of()));
    }
    private int exitCount(int index){
        var pts=plan==null?stops.get(index).exits:plan.request().stops().get(index).exits();
        return pts.isEmpty()?2:pts.size();
    }
    private void openExits(){
        try{current().stop();points(selected);}
        catch(IllegalArgumentException bad){ui.setMessage(bad.getMessage());ui.redraw();return;}
        picking=false;editingExits=true;exit=selected<0?-1:0;exitTool=ExitTool.ADD;
        ui.setMessage(hint());ui.redraw();
    }
    private void finishExits(){
        waitingForCenter=false;editingExits=false;exit=-1;dragging=false;dragPoint=null;exitTool=ExitTool.ADD;
    }
    private void closeExits(){
        finishExits();ui.setMessage(hint());ui.redraw();
    }
    private void useExitTool(ExitTool next){
        waitingForCenter=false;exitTool=next;dragging=false;dragPoint=null;
        ui.setMessage(hint());ui.redraw();
    }
    // For opposite entrances put the concourse between them. Along a single
    // frontage choose the closest side with room for a transverse landing.
    // Only adding/removing entrances refits a suggestion. A drag always moves
    // exactly one entrance, and an explicit station centre always wins.
    private BlockPos suggestedCenter(List<BlockPos> pts){
        var s=current().stop();
        var axis=heading();var cross=axis.getClockWise();
        int margin=s.halfWidth()+7;
        int run=Math.abs(s.offset()+(s.level()==Level.ELEVATED?-7:7))+4;
        int min=Integer.MAX_VALUE,max=Integer.MIN_VALUE;
        var lanes=new TreeSet<Integer>();
        for(var p:pts){
            int u=p.get(axis.getAxis());
            min=Math.min(min,u);max=Math.max(max,u);lanes.add(p.get(cross.getAxis()));
        }
        int middle=Math.floorDiv(lanes.first()+lanes.last(),2);
        int low=middle,high=middle;
        for(int v:lanes.descendingSet())if(Math.abs(low-v)<margin)low=v-margin;
        for(int v:lanes)if(Math.abs(high-v)<margin)high=v+margin;
        int lane=middle-low<=high-middle?low:high;
        int u=Math.floorDiv(min+max,2);
        int y=pts.get(0).getY();
        var center=(axis.getStepX()!=0?new BlockPos(u,y,lane):new BlockPos(lane,y,u)).relative(axis,-run);
        if(!center.equals(BlockPos.of(center.asLong())))throw new IllegalArgumentException("建议站心超出坐标范围，请检查尺寸和高差");
        return center;
    }
    private void refit(){
        if(current().exits.isEmpty())return;
        try{
            var s=current();s.at=suggestedCenter(s.exits);s.suggested=true;waitingForCenter=false;
            changed();ui.setMessage("已按入口拟定站心 "+show(s.at)+" · 可点「定站心」调整");ui.redraw();
        }catch(IllegalArgumentException bad){ui.setMessage(bad.getMessage());}
    }
    private void addExit(BlockPos p){
        var pts=new ArrayList<>(points(selected));
        if(pts.contains(p)){
            exit=pts.indexOf(p);ui.setMessage("已选择入口 "+exitName(exit));ui.redraw();return;
        }
        pts.add(p);
        var s=current();
        if(selected<0||s.suggested){
            try{s.at=suggestedCenter(pts);}
            catch(IllegalArgumentException bad){ui.setMessage(bad.getMessage());return;}
            s.suggested=true;
        }
        if(selected<0){stops.add(s);selected=0;serial++;}
        s.portals(pts,s.directions(pts.size()));editingExits=true;exit=pts.size()-1;exitTool=ExitTool.ADD;
        changed();ui.setMessage("已放入口 "+exitName(exit)+" · 可继续点地面添加，或预览站厅与站台");ui.redraw();
    }
    void highlightExit(int station,int number){
        if(mode==Mode.LINK||mode==Mode.EXTEND||station<0||number<0||number>=points(station).size())return;
        selected=station;exit=number;editingExits=true;editingStyle=false;waitingForCenter=false;
        exitTool=ExitTool.SELECT;dragging=false;dragPoint=null;picking=false;
    }
    private int turn(){
        var values=current().turns;
        return exit>=0&&exit<values.size()?values.get(exit):0;
    }
    private static final String[] DIR={"自动","北","东","南","西"};
    void rotateExit(){
        if(ui.busy()||dragging||mode==Mode.LINK||mode==Mode.EXTEND)return;
        if(selected<0||points(selected).isEmpty()){ui.setMessage("请先点地面放置入口");return;}
        if(exit<0)exit=0;
        turnExit(turn()%4+1);
    }
    private void turnExit(int value){
        var pts=points(selected);
        if(exit<0||exit>=pts.size()||ui.busy()||dragging)return;
        editingExits=true;editingStyle=false;waitingForCenter=false;
        if(exitTool==ExitTool.MOVE)exitTool=ExitTool.SELECT;
        if(turn()!=value){
            var values=current().directions(pts.size());values.set(exit,value);
            current().portals(pts,values);changed();
        }
        ui.setMessage("入口 "+exitName(exit)+(value==0?" · 自动选向":" · 向"+DIR[value]+"进站")+" · 请重新预览");
        ui.redraw();
    }
    private void moveExit(BlockPos p){
        var pts=new ArrayList<>(points(selected));
        if(exit<0||exit>=pts.size()){ui.setMessage("请先选中入口");return;}
        if(!pts.get(exit).equals(p)&&pts.contains(p)){
            ui.setMessage("此处已有出入口 · 已保留原位置");return;
        }
        exitTool=ExitTool.SELECT;
        if(!pts.get(exit).equals(p)){
            pts.set(exit,p);current().portals(pts,current().directions(pts.size()));changed();
            ui.setMessage("入口 "+exitName(exit)+" 已移至 "+show(p)+" · 请重新预览");
        }else ui.setMessage("入口位置未变");
        ui.redraw();
    }
    private void removeExit(){
        var pts=new ArrayList<>(points(selected));
        if(exit<0||exit>=pts.size()){ui.setMessage("请先点选入口编号");return;}
        if(pts.size()==1){ui.setMessage("仅剩一个出入口 · 可将它拖到新位置或先添加另一个");return;}
        var s=current();var turns=s.directions(pts.size());turns.remove(exit);pts.remove(exit);
        if(s.suggested){
            try{s.at=suggestedCenter(pts);}
            catch(IllegalArgumentException bad){ui.setMessage(bad.getMessage());return;}
        }
        exit=Math.min(exit,pts.size()-1);exitTool=ExitTool.SELECT;waitingForCenter=false;
        s.portals(pts,turns);changed();ui.redraw();
    }
    private void exitControls(int x){
        int n=points(selected).size();
        boolean active=exit>=0&&exit<n;
        button(x,112,60,"上一处",false,exit>0,()->{exit--;ui.redraw();});
        button(x+64,112,60,"下一处",false,exit+1<n,()->{exit++;ui.redraw();});
        button(x+128,112,60,"定位",false,active,()->ui.focusMetro(Vec3.atBottomCenterOf(points(selected).get(exit))));
        button(x,157,60,"添加入口",!waitingForCenter&&exitTool==ExitTool.ADD,true,()->useExitTool(ExitTool.ADD));
        button(x+64,157,60,"移动入口",!waitingForCenter&&exitTool==ExitTool.MOVE,active,()->useExitTool(ExitTool.MOVE));
        button(x+128,157,60,"删除入口",false,n>1&&active,this::removeExit);
        for(int i=0;i<DIR.length;i++){
            int value=i;
            button(x+(i==0?0:12+36*i),208,i==0?44:32,DIR[i],active&&turn()==i,active,()->turnExit(value));
        }
        button(x,260,92,"定站心",waitingForCenter,n>0,()->{
            waitingForCenter=!waitingForCenter;exitTool=ExitTool.SELECT;
            ui.setMessage(hint());ui.redraw();
        });
        button(x+96,260,92,"按入口拟定",current().suggested,!current().exits.isEmpty(),this::refit);
        button(x,310,92,"恢复默认",false,!current().exits.isEmpty(),()->{
            var s=current();s.portals(List.of(),List.of());s.suggested=false;waitingForCenter=false;
            exit=0;exitTool=ExitTool.ADD;changed();ui.redraw();
        });
        button(x+96,310,92,"站台设置",false,true,this::closeExits);
    }
    private void drawExitPanel(GuiGraphics g,int x){
        var pts=points(selected);
        fitLabel(g,clip(current().name,97)+" · "+pts.size()+" 处出入口",x,88,188,1.12f,TEXT);
        if(exit>=0&&exit<pts.size()){
            var p=dragPoint==null?pts.get(exit):dragPoint;
            fitLabel(g,"入口 "+exitName(exit)+"   "+show(p),x,139,188,1.05f,CYAN);
        }else fitLabel(g,"先在路边点击，放置第一个入口",x,139,188,1.05f,CYAN);
        String action=switch(exitTool){
            case ADD->"点路边空地，可连续添加入口";
            case MOVE->"点新位置移动 "+exitName(exit)+" 口，右键取消";
            case SELECT->"拖动编号移位 · R 旋转选中入口";
        };
        fitLabel(g,exit<0?"每个入口可单独选进站方向":
                "入口 "+exitName(exit)+"  ·  "+(turn()==0?"自动选择进站方向":"向"+DIR[turn()]+"进站"),x,187,188,1.1f,CYAN);
        var s=current();
        fitLabel(g,waitingForCenter?"请点击地面选择站心":s.at==null?"放置入口后自动拟定站心":
                (s.suggested?"建议站心  ":"固定站心  ")+show(s.at),x,288,188,1.04f,TEXT);
        if(plan==null){
            fitLabel(g,waitingForCenter?"点地面固定站心 · 右键取消":action,x,353,188,1.08f,CYAN);
            fitLabel(g,ui.conflictMarker()!=null?"F 定位冲突 · 可继续拖动或转向":"拖动入口时，站心和其他入口不动",
                    x,372,188,1.04f,ui.conflictMarker()!=null?0xffff847e:TEXT);
            fitLabel(g,"预览核对楼梯、站厅和站台净空",x,391,188,1.04f,MUTED);
        }
    }
    private record Mark(int station,int number,int x,int y){}
    private List<Mark> marks(){
        var result=new ArrayList<Mark>();
        if(mode==Mode.LINK||mode==Mode.EXTEND)return result;
        int cursor=0;
        for(int i=0;i<stops.size();i++){
            if(plan==null&&i!=selected)continue;
            var pts=plan==null?points(i):null;
            int count=pts!=null?pts.size():exitCount(i);
            for(int j=0;j<count;j++){
                if(pts==null&&cursor>=entrances.length)return result;
                var p=pts==null?BlockPos.of(entrances[cursor++]):pts.get(j);
                if(i==selected&&j==exit&&dragPoint!=null)p=dragPoint;
                var xy=ui.project(new Point3(p.getX()+.5,p.getY(),p.getZ()+.5));
                if(xy==null)continue;
                int u=(int)(xy[0]/ui.metroScale()),v=(int)(xy[1]/ui.metroScale());
                if(u>=6&&u<ui.logicalWidth()-230&&v>40&&v<450)result.add(new Mark(i,j,u,v));
            }
        }
        return result;
    }
    private static String exitName(int i){return i<26?String.valueOf((char)('A'+i)):Integer.toString(i+1);}
    private void drawExits(GuiGraphics g){
        for(var m:marks()){
            String title=(stops.size()>1?(m.station+1)+"-":"")+exitName(m.number);
            int radius=Math.max(8,(font().width(title)+8)/2);
            boolean active=m.station==selected&&exit==m.number;
            int color=active?TEXT:MetroPreview.colors[3];
            box(g,m.x-radius,m.y-8,2*radius+1,17,active?ACTIVE:PANEL,color);
            label(g,title,m.x-font().width(title)/2,m.y-4,1f,color);
        }
    }
    private boolean beginDrag(double x,double y){
        Mark closest=null;double distance=12;
        for(var m:marks()){
            double d=Math.hypot(x/ui.metroScale()-m.x,y/ui.metroScale()-m.y);
            if(d<distance){distance=d;closest=m;}
        }
        if(closest==null)return false;
        editingExits=true;dragging=true;pressX=x;pressY=y;dragPoint=null;
        if(exitTool==ExitTool.MOVE)exitTool=ExitTool.SELECT;
        selected=closest.station;exit=closest.number;ui.setMessage(hint());ui.redraw();
        return true;
    }
    boolean dragging(){return dragging;}
    void drag(double x,double y,Vec3 at,boolean release){
        if(!dragging)return;
        boolean moved=Math.hypot(x-pressX,y-pressY)>2*ui.metroScale();
        dragPoint=moved&&at!=null?surface(at):null;
        if(!release)return;
        dragging=false;
        var target=dragPoint;dragPoint=null;
        if(target!=null&&!ui.busy())moveExit(target);
        else ui.redraw();
    }
    private record Endpoint(BlockPos pos,int x,int y){}
    private List<BlockPos> sidings=List.of();
    private long updateAt;
    private List<Endpoint> visibleSidings(){
        if(!transit)return List.of();
        if(net.minecraft.Util.getMillis()>=updateAt){
            sidings=MtrRailPick.openSidings();
            updateAt=net.minecraft.Util.getMillis()+500;
        }
        var visible=new ArrayList<Endpoint>();
        for(var p:sidings){
            var xy=ui.project(new Point3(p.getX()+.5,p.getY()+.5,p.getZ()+.5));
            if(xy==null)continue;
            int x=(int)(xy[0]/ui.metroScale()),y=(int)(xy[1]/ui.metroScale());
            if(x>6&&x<ui.logicalWidth()-234&&y>42&&y<450)visible.add(new Endpoint(p,x,y));
        }
        return visible;
    }
    private Endpoint nearest(List<Endpoint> nodes,double x,double y){
        double best=10;Endpoint hit=null;
        for(var node:nodes){
            double d=Math.hypot(x/ui.metroScale()-node.x,y/ui.metroScale()-node.y);
            if(d<best){hit=node;best=d;}
        }
        return hit;
    }
    private void drawSidings(GuiGraphics g,int x,int y){
        var nodes=visibleSidings();
        var hovered=nearest(nodes,x,y);
        for(var n:nodes){
            int color=n==hovered?TEXT:MetroPreview.colors[3];
            g.fill(n.x-6,n.y-6,n.x+7,n.y+7,PANEL);
            g.renderOutline(n.x-6,n.y-6,13,13,color);
            g.fill(n.x-2,n.y-2,n.x+3,n.y+3,color);
        }
        if(hovered!=null){
            int u=Math.min(hovered.x+10,ui.logicalWidth()-356),v=Math.max(38,hovered.y-25);
            box(g,u,v,124,18,PANEL,LINE);
            fitLabel(g,"侧线  "+show(hovered.pos),u+5,v+4,114,1.05f,TEXT);
        }
    }
    void pickSiding(double x,double y,BlockPos point){
        var node=nearest(visibleSidings(),x,y);
        if(node!=null)point=node.pos;
        if(point==null){ui.setMessage("请点已加载的 MTR 列车侧线节点，或填入节点坐标");return;}
        siding=show(point);changed();ui.setMessage("已选择接轨点 · "+siding);ui.redraw();
    }
    Vec3 focus(){
        var at=chosen.isEmpty()?current().at:chosen.get(0).stop().surface();
        return at==null?null:Vec3.atBottomCenterOf(at);
    }
    private void readSites(){
        forgetPreview();
        ui.submitMetro(EditorNetwork.message("metro_sites"),"正在读取本维度已建车站");
    }
    private static int axis(Site site){
        var p=site.stop().surface();
        return site.forward()==Direction.EAST?p.getX():p.getZ();
    }
    private Site siteAt(Vec3 at){
        if(!loaded)return null;
        double best=Double.POSITIVE_INFINITY;
        Site closest=null;
        for(var site:sites){
            var stop=site.stop();var p=stop.surface();
            double x=at.x-p.getX()-.5,z=at.z-p.getZ()-.5;
            boolean east=site.forward()==Direction.EAST;
            double u=Math.abs(east?x:z),v=Math.abs(east?z:x);
            if(u<=site.length()/2.0+3&&v<=stop.halfWidth()+1){
                double cost=v+u*.1+Math.abs(stop.y()-at.y)*.1;
                if(cost<best){best=cost;closest=site;}
            }
            for(var entry:stop.exits()){
                double d=Vec3.atBottomCenterOf(entry).distanceTo(at);
                if(d<4&&d<best){best=d;closest=site;}
            }
        }
        return closest;
    }
    private void rename(){
        if(mode!=Mode.LINK||!loaded||chosen.size()!=1||ui.busy())return;
        String name=newName.strip();
        if(name.isEmpty()||name.chars().anyMatch(Character::isISOControl)){
            ui.setMessage("请填写有效的新站名");return;
        }
        var site=chosen.get(0);
        if(site.stop().name().equals(name)){ui.setMessage("站名未更改");return;}
        invalidate();
        var msg=EditorNetwork.message("metro_rename");
        msg.putUUID("SiteId",site.id());msg.putString("ExpectedName",site.stop().name());msg.putString("Name",name);
        ui.submitMetro(msg,"正在更新本站站名");
    }
    private void syncName(){
        newName=chosen.size()==1?chosen.get(0).stop().name():"";
    }
    private List<Site> groups(Site base){
        var result=new ArrayList<Site>();
        result.add(base);
        for(var peer:sites)if(peer.root().equals(base.root())&&!peer.id().equals(base.id()))result.add(peer);
        return List.copyOf(result);
    }
    private void refreshSelection(){
        var updated=new HashMap<UUID,Site>();
        for(var site:sites)updated.put(site.id(),site);
        chosen.replaceAll(old->updated.getOrDefault(old.id(),old));
        // A suspended expansion form may refer to a different platform group
        // of the renamed station. Keep the player's sizes, style and numbers.
        var f=forms.get(Mode.EXTEND);
        if(f!=null&&f.chosen.size()==1){
            var base=updated.get(f.chosen.get(0).id());
            if(base!=null){
                f.first.name=base.stop().name();
                f.first.groups=groups(base);
                forms.put(Mode.EXTEND,new Form(f.stops,f.selected,f.serial,f.first,f.siding,f.coords,
                        f.direction,List.of(base),f.access,f.turnback,f.side,f.committing));
            }
        }
    }
    private void choose(Site site){
        if(choosingBase()){
            if(site.stop().length()==0){ui.setMessage("此旧站未预留扩建通道，仍可用于接轨");return;}
            chosen.add(site);beginExtension();return;
        }
        boolean removingA=!chosen.isEmpty()&&chosen.get(0).equals(site);
        if(!chosen.remove(site)){
            if(chosen.size()==2){ui.setMessage("已选两站 · 点已选车站可取消选择");return;}
            if(!chosen.isEmpty()){
                if(site.root().equals(chosen.get(0).root())){ui.setMessage("同站站台组已由站厅连通 · 请选择另一座车站");return;}
            }
            chosen.add(site);
            if(site.forward()==chosen.get(0).forward())chosen.sort(Comparator.comparingInt(MetroPanel::axis));
        }
        syncName();changed();
        if(removingA&&!siding.isBlank()){
            siding="";ui.setMessage("已移除 A 站和对应侧线坐标 · 可重新选取侧线");
        }
        ui.redraw();
    }
    private void request(){
        if(!enabled||ui.busy()||dragging)return;
        if(!coords.isBlank()){ui.setMessage("坐标尚未应用 · 请点加站或移站，或清空坐标框");return;}
        if(!ready()){ui.setMessage(hint());return;}
        invalidate();
        try{
            var node=(mode==Mode.GROUP||mode==Mode.LINK&&access)&&!siding.isBlank()?position(siding,"侧线节点"):null;
            var data=switch(mode){
                case SINGLE->new Request(List.of(current().stop()),current().length(),null,
                        mode,direction,List.of(),false,false);
                case EXTEND->new Request(List.of(expansion()),first.length(),null,mode,
                        direction,chosen,false,false);
                case LINK->new Request(List.of(),0,node,mode,Direction.EAST,chosen,access,turnback);
                case GROUP->new Request(stops.stream().map(Draft::stop).toList(),stops.stream().mapToInt(Draft::length).max().orElseThrow(),node);
            };
            var msg=EditorNetwork.message("metro_preview");msg.put("Metro",data.save());
            ui.submitMetro(msg,transit?"正在检查施工区域与 MTR 轨道":"正在检查站体与原木节点");
        }catch(IllegalArgumentException bad){ui.setMessage(bad.getMessage());}
    }
    private void build(){
        if(token==null||ui.busy()||!enabled||dragging)return;
        var msg=EditorNetwork.message("metro_commit");msg.putUUID("MetroToken",token);token=null;
        committing=ui.submitMetro(msg,"正在提交地铁工程");
    }
    void enterKey(){
        if(waitingForCenter||editingExits&&exitTool==ExitTool.MOVE){ui.setMessage(hint());return;}
        if(token==null)request();else build();
    }
    void receive(CompoundTag msg){
        if(msg.getBoolean("MetroBuilt")){
            if(committing!=0)completed();
            if(!msg.getBoolean("MetroRefresh"))return;
        }
        try{
            if(msg.getBoolean("Error")){
                committing=0;discard();
                if(msg.contains("MetroRejected")&&stops.stream().anyMatch(s->s.exits.isEmpty())){
                    var failed=Request.read(msg.getCompound("MetroRejected"));
                    if(failed.mode()==mode&&failed.stops().size()==stops.size())rejectedStops=failed.stops();
                }
                return;
            }
            if((mode==Mode.LINK||choosingBase())&&msg.contains("MetroSites")){
                var list=new ArrayList<Site>();
                for(var entry:msg.getList("MetroSites",Tag.TAG_COMPOUND))list.add(Site.read((CompoundTag)entry));
                sites=List.copyOf(list);loaded=true;page=0;
                // The table and scene use the same platform-group identities.
                // Fan out badges sharing a centre so every layer is clickable.
                badgeRows.clear();
                var columns=new HashMap<BlockPos,Integer>();
                for(var site:sites){
                    int row=columns.merge(site.stop().surface().atY(0),1,Integer::sum)-1;
                    if(row>0)badgeRows.put(site.id(),row);
                }
                if(msg.getBoolean("MetroRenamed"))refreshSelection();
                boolean lostA=!chosen.isEmpty()&&!sites.contains(chosen.get(0));
                chosen.retainAll(sites);syncName();
                if(msg.getBoolean("MetroRefresh")){
                    if(lostA)siding="";
                    return;
                }
                if(lostA&&!siding.isBlank()){
                    siding="";ui.setMessage("原 A 站已变化 · 已移除对应侧线坐标，请重新选站");
                }else if(msg.getBoolean("MetroRenamed")&&chosen.size()==1){
                    page=sites.indexOf(chosen.get(0))/PAGE;ui.setMessage("已改名为 "+newName+" · 可继续选择另一站");
                }else ui.setMessage(sites.isEmpty()?"当前维度还没有单独建造的 SR 车站":"已读取 "+sites.size()+" 组站台 · "+hint());
                return;
            }
            if(!ready()||!msg.contains("MetroPlan")||!msg.hasUUID("MetroToken"))return;
            plan=MetroPlan.read(msg.getCompound("MetroPlan"));
            if(plan.request().mode()!=mode){discard();return;}
            entrances=msg.getLongArray("MetroEntrances");
            preview=new MetroPreview(plan,entrances);
            excavate=msg.getInt("Excavate");place=msg.getInt("Place");
            token=msg.getUUID("MetroToken");
        }catch(IllegalArgumentException invalid){
            discard();ui.setMessage("无法读取地铁预览，请检查两端版本并重新预览");
        }
    }
    private void field(int x,int y,int width,String value,String caption,int limit,Consumer<String> save){
        var box=ui.field(x,y,width,value,caption);
        box.setMaxLength(limit);box.setEditable(!ui.busy());
        box.setResponder(v->{save.accept(v);changed();});
    }
    private Control button(int x,int y,int w,String name,boolean active,boolean use,Runnable action){
        var c=ui.control(x,y,w,21,name,active,action);c.active=use&&!ui.busy();return c;
    }
    void controls(){
        int x=ui.logicalWidth()-214;
        button(x,55,43,"单独建站",mode==Mode.SINGLE,true,()->switchMode(Mode.SINGLE));
        button(x+46,55,44,"添加站台",mode==Mode.EXTEND,transit,()->switchMode(Mode.EXTEND));
        button(x+93,55,50,"已有站接轨",mode==Mode.LINK,transit,()->switchMode(Mode.LINK));
        button(x+146,55,42,"批量建站",mode==Mode.GROUP,transit,()->switchMode(Mode.GROUP));
        if(editingStyle)styleControls(x);
        else if(editingExits)exitControls(x);
        else if(mode==Mode.LINK||choosingBase())linkControls(x);
        else if(mode==Mode.EXTEND)extensionControls(x);
        else stationControls(x);
        if(!editingExits&&!editingStyle&&(mode==Mode.GROUP||mode==Mode.LINK&&access&&chosen.size()==2))sidingControls(x);
        var title=switch(mode){case SINGLE->"预览车站";case GROUP->"预览工程";case LINK->"预览接轨";case EXTEND->"预览扩建";};
        boolean canSubmit=!waitingForCenter&&!ui.busy()&&(!editingExits||exitTool!=ExitTool.MOVE);
        ui.control(x,413,89,27,title,token==null,this::request).active=canSubmit&&ready();
        confirm=ui.control(x+94,413,94,27,"确认建造",token!=null,this::build);
        confirm.active=canSubmit&&token!=null;
    }
    private void orient(Direction value){
        if(direction!=value){direction=value;changed();ui.redraw();}
    }
    private void reset(){
        clear();ui.setMessage(hint());ui.redraw();
    }
    private void stationControls(int x){
        var s=current();boolean set=selected>=0;
        boolean prev=selected>0,next=set&&selected+1<stops.size();
        if(mode==Mode.SINGLE){
            button(x,81,60,"朝东",direction==Direction.EAST,true,()->orient(Direction.EAST));
            button(x+64,81,60,"朝南",direction==Direction.SOUTH,true,()->orient(Direction.SOUTH));
            button(x+128,81,60,"清空",false,true,this::reset);
        }else{
            button(x,81,48,"上一站",false,prev,()->select(selected-1));
            button(x+52,81,48,"下一站",false,next,()->select(selected+1));
            button(x+104,81,40,"删站",false,set,this::removeSelected);
            button(x+148,81,40,"清空",false,set,this::reset);
        }
        field(x+34,108,154,s.name,"站名",80,v->s.name=v);
        platformControls(x,s);
        field(x,229,100,coords,"中心坐标 X Y Z",36,v->coords=v);
        button(x+104,228,40,"加站",false,!set||mode==Mode.GROUP,()->typed(false));
        button(x+148,228,40,"移站",false,set,()->typed(true));
        if(mode==Mode.GROUP){
            button(x,254,32,"前移",false,prev,()->move(-1));
            button(x+36,254,32,"后移",false,next,()->move(1));
            button(x+72,254,32,"定位",false,set,()->ui.focusMetro(focus()));
            button(x+108,254,44,"出入口",waitingForCenter,true,this::openExits);
            button(x+156,254,32,"样式",false,true,this::toggleStyles);
        }else{
            button(x,254,86,"出入口",waitingForCenter,true,this::openExits);
            button(x+90,254,47,"样式",false,true,this::toggleStyles);
            button(x+141,254,47,"定位",false,set,()->ui.focusMetro(focus()));
        }
        sizeFields(x,s);
    }
    private void platformControls(int x,Draft s){
        button(x,133,60,"地下",s.level==Level.UNDERGROUND,true,()->style(Level.UNDERGROUND));
        button(x+64,133,60,"地面",s.level==Level.GROUND,true,()->style(Level.GROUND));
        button(x+128,133,60,"高架",s.level==Level.ELEVATED,true,()->style(Level.ELEVATED));
        button(x,159,44,"岛式",s.island,true,()->platform(true));
        button(x+48,159,44,"侧式",!s.island,true,()->platform(false));
        if(s.level!=Level.GROUND)field(x+143,160,45,s.height,"高差",8,v->{
            s.height=v;s.explicitHeight=!v.isBlank();
        });
        field(x+43,186,46,s.one,"站台 1",24,v->s.one=v);
        field(x+141,186,47,s.two,"站台 2",24,v->s.two=v);
    }
    private void sizeFields(int x,Draft s){
        field(x+42,283,48,s.length,"站台长度",8,v->s.length=v);
        field(x+140,283,48,s.width,"站台宽度",8,v->s.width=v);
    }
    private void toggleStyles(){
        editingStyle=!editingStyle;picking=false;ui.setMessage(editingStyle?"此站的各部分可分别切换样式":hint());ui.redraw();
    }
    private void styleRow(int x,int y,Style selected,Consumer<Style> save){
        int column=0;
        for(var item:Style.values()){
            String title=switch(item){case LIGHT->"轻型";case GALLERY->"通廊";case ARCH->"拱廊";};
            button(x+column++*64,y,60,title,selected==item,true,()->{
                if(selected!=item){save.accept(item);changed();ui.redraw();}
            });
        }
    }
    private void styleControls(int x){
        var s=current();
        if(mode!=Mode.EXTEND)styleRow(x,133,s.entryStyle,v->s.entryStyle=v);
        styleRow(x,185,s.platformStyle,v->s.platformStyle=v);
        styleRow(x,237,s.hallStyle,v->s.hallStyle=v);
        button(x,276,188,"完成样式",false,true,this::toggleStyles);
    }
    private void drawStyles(GuiGraphics g,int x){
        fitLabel(g,"样式 · "+clip(current().name,134),x,88,188,1.14f,TEXT);
        if(mode!=Mode.EXTEND)label(g,"地面出入口",x,115,1.09f,MUTED);
        else fitLabel(g,"共用已有出入口",x,120,188,1.06f,MUTED);
        label(g,"站台",x,167,1.09f,MUTED);label(g,"站厅",x,219,1.09f,MUTED);
        fitLabel(g,"仅调整本次所选站点",x,315,188,1.04f,MUTED);
    }
    private void beginExtension(){
        if(chosen.size()!=1||chosen.get(0).stop().length()==0)return;
        var base=chosen.get(0);var s=base.stop();
        if(mode==Mode.LINK){
            forms.put(Mode.LINK,form());forms.remove(Mode.EXTEND);
            siding="";access=turnback=false;
        }
        mode=Mode.EXTEND;first=new Draft(1);direction=base.forward();side=0;
        first.name=s.name();first.island=s.island();first.groups=groups(base);
        first.width=""+s.width();first.length=""+s.length();
        first.platformStyle=s.platformStyle();first.hallStyle=s.hallStyle();
        suggestHeight();
        var used=new HashSet<String>();
        for(var site:first.groups){
            used.add(site.stop().one());used.add(site.stop().two());
        }
        int i=1;while(used.contains(""+i))i++;
        first.one=""+i;i++;while(used.contains(""+i))i++;
        first.two=""+i;
        changed();ui.focusMetro(focus());ui.redraw();
    }
    private void cancelExtension(){
        if(choosingBase()){switchMode(Mode.SINGLE);return;}
        chosen.clear();first=new Draft(1);side=1;editingStyle=false;changed();
        if(!loaded)readSites();else ui.redraw();
    }
    private Stop expansion(){
        var s=chosen.get(0).extension(first.island,first.length(),first.width(),first.one.strip(),first.two.strip(),
                side,first.level,first.offset(),direction);
        return new Stop(s.surface(),s.name(),s.level(),s.offset(),s.island(),s.one(),s.two(),
                s.length(),s.width(),s.exits(),s.overRoad(),s.entryStyle(),first.platformStyle,first.hallStyle);
    }
    private int freeSide(){
        var base=chosen.get(0);var cross=base.forward().getClockWise();
        for(var site:first.groups){
            var delta=site.stop().surface().subtract(base.stop().surface());
            if(delta.get(cross.getAxis())*cross.getAxisDirection().getStep()>0)return -1;
        }
        return 1;
    }
    private void suggestHeight(){
        var base=chosen.get(0);
        int offset=base.suggestedOffset(first.level,side);
        if(side==0&&first.level!=Level.GROUND){
            // Offer a free level when the same centre already has multiple
            // platform groups. This is an editable suggestion, never a limit.
            var centre=base.stop().surface();
            for(var group:first.groups){
                var other=group.stop();
                if(other.level()!=first.level||!other.surface().atY(0).equals(centre.atY(0)))continue;
                int next=group.suggestedOffset(first.level,0)+other.surface().getY()-centre.getY();
                offset=first.level==Level.UNDERGROUND?Math.min(offset,next):Math.max(offset,next);
            }
        }
        first.height=Integer.toString(Math.abs(offset));first.explicitHeight=false;
    }
    private void expandSide(int value){
        if(value==side)return;
        if(value==0&&first.level==Level.GROUND&&chosen.get(0).stop().level()==Level.GROUND){
            ui.setMessage("两组地面站台不能同位叠放，请选地下、高架或左右侧");return;
        }
        int prior=side;side=value;
        if(!first.explicitHeight&&(prior==0)!=(side==0))suggestHeight();
        changed();ui.redraw();
    }
    private void extensionControls(int x){
        var site=chosen.get(0);boolean east=site.forward()==Direction.EAST;
        button(x,81,60,"返回站表",false,true,this::cancelExtension);
        button(x+64,81,60,"定位原站",false,true,()->ui.focusMetro(focus()));
        button(x+128,81,60,"定位新台",false,true,()->{
            var next=draftPlan();
            if(next==null){ui.setMessage("请先补全新站台参数");return;}
            var p=next.request().stops().get(0);
            if(Math.abs((long)p.offset())>4096||p.length()<1||p.width()<1||!p.surface().equals(BlockPos.of(p.surface().asLong()))){
                ui.setMessage("请先核对新站台参数");return;
            }
            ui.focusMetro(Vec3.atBottomCenterOf(p.surface()));
        });
        platformControls(x,first);
        button(x,212,60,"东西向",direction==Direction.EAST,true,()->orient(Direction.EAST));
        button(x+64,212,60,"南北向",direction==Direction.SOUTH,true,()->orient(Direction.SOUTH));
        button(x+128,212,60,"样式",false,true,this::toggleStyles);
        button(x,238,60,"叠层",side==0,true,()->expandSide(0));
        button(x+64,238,60,east?"北侧":"东侧",side<0,true,()->expandSide(-1));
        button(x+128,238,60,east?"南侧":"西侧",side>0,true,()->expandSide(1));
        sizeFields(x,first);
    }
    private void drawExtension(GuiGraphics g,int x){
        var base=chosen.get(0);var s=base.stop();
        fitLabel(g,clip(s.name(),82)+"  ·  接入 "+clip(s.one()+"/"+s.two(),52)+" 台",x,112,188,1.1f,CYAN);
        platformLabels(g,x,first);
        String label="请填写新站台高差";
        try{
            int y=plan==null?s.surface().getY()+first.offset():plan.request().stops().get(0).y();
            label="原轨面 Y "+s.y()+"    新轨面 Y "+y;
        }catch(IllegalArgumentException incomplete){/* Allow clearing the height field. */}
        fitLabel(g,label,x,265,188,1.05f,TEXT);
        drawSizes(g,x);
        fitLabel(g,"原站台  ·  "+(base.forward()==Direction.EAST?"东西向":"南北向")+"  ·  "+(s.island()?"岛式":"侧式"),x,311,188,1.04f,MetroPreview.ORIGINAL);
        fitLabel(g,"新站台在付费区内接入原站厅",x,332,188,1.04f,TEXT);
        if(plan==null){
            boolean conflict=ui.conflictMarker()!=null;
            var advice=side==0&&first.level==Level.GROUND&&s.level()==Level.UNDERGROUND&&direction!=base.forward()
                    ?"F 定位冲突 · 可改侧边或同向":"F 定位冲突 · 可调整高度和方位";
            fitLabel(g,conflict?advice:"预览后核对换乘通道及净空",x,353,188,1.04f,conflict?0xffff847e:MUTED);
            drawLimits(g,x,first);
        }
    }
    private static String clip(String value,int width){
        return font().width(value)<=width?value:font().plainSubstrByWidth(value,width-font().width("…"))+"…";
    }
    private void linkControls(int x){
        button(x,81,65,"读取站表",!loaded,true,this::readSites);
        button(x+69,81,36,"上页",false,page>0,()->{page--;ui.redraw();});
        button(x+152,81,36,"下页",false,(page+1)*PAGE<sites.size(),()->{page++;ui.redraw();});
        for(int i=0;i<PAGE&&page*PAGE+i<sites.size();i++){
            var site=sites.get(page*PAGE+i);var stop=site.stop();
            var description=clip(stop.name(),55)+(site.root().equals(site.id())?"   ":" 加 ")+clip(stop.one(),21)+"/"+clip(stop.two(),21)
                    +"  "+(site.forward()==Direction.EAST?"东":"南")+" "+site.length()+"m  Y"+stop.y();
            button(x,107+24*i,188,description,chosen.contains(site),true,()->choose(site)).alignLeft();
        }
        if(choosingBase()){
            button(x,302,188,"返回单独建站",false,true,this::cancelExtension);
            return;
        }
        for(int i=0;i<chosen.size();i++){
            var site=chosen.get(i);String side=i==0?"A":"B";
            String text=side+"  "+clip(site.stop().name(),58)+"   "+show(site.stop().surface());
            button(x,224+24*i,140,text,true,true,()->choose(site)).alignLeft();
            button(x+144,224+24*i,44,"定位"+side,false,true,
                    ()->ui.focusMetro(Vec3.atBottomCenterOf(site.stop().surface())));
        }
        if(chosen.size()==1&&loaded){
            button(x+101,248,87,"添加线路",false,chosen.get(0).stop().length()>0,this::beginExtension);
            field(x,273,126,newName,"新站名",80,v->newName=v);
            button(x+130,272,58,"改名",false,true,this::rename);
        }
        if(chosen.size()!=2)return;
        button(x,273,92,"引出",access,true,()->{access=!access;changed();ui.redraw();});
        button(x+96,273,92,"折返",turnback,true,()->{turnback=!turnback;changed();ui.redraw();});
    }
    private void sidingControls(int x){
        field(x,325,125,siding,"侧线 X Y Z",36,v->siding=v);
        button(x+129,324,59,picking?"取消":"选侧线",picking,true,()->{
            if(picking){back();return;}
            invalidate();picking=true;updateAt=0;
            ui.setMessage("请选择"+(mode==Mode.LINK?" A 端":"首站后方")+"车厂侧线的开口端 · 右键取消");ui.redraw();
        });
    }
    private record Badge(int x,int y,int width,String text){}
    private Badge badge(int i){
        boolean table=mode==Mode.LINK||choosingBase();
        boolean expanding=mode==Mode.EXTEND&&!table;
        Stop station=null;
        if(table)station=sites.get(i).stop();
        else if(expanding){
            if(i==0)station=chosen.get(0).stop();
            else{
                var next=draftPlan();
                if(next==null)return null;
                station=next.request().stops().get(0);
            }
        }
        var p=(station==null?stops.get(i).at:expanding?station.center():station.surface()).above();
        var xy=ui.project(new Point3(p.getX()+.5,p.getY(),p.getZ()+.5));
        if(xy==null)return null;
        String text;int row=0;
        if(table){
            var site=sites.get(i);
            var prefix=switch(chosen.indexOf(site)){case 0->"A  ";case 1->"B  ";default->"";};
            text=prefix+clip(station.name(),60)+"  "+clip(station.one()+"/"+station.two(),30);
            row=badgeRows.getOrDefault(site.id(),0);
        }else if(expanding)text=(i==0?"原  ":"新  ")+clip(station.one()+"/"+station.two(),38)+"  Y "+station.y();
        else text=(i+1)+"  "+clip(stops.get(i).name,70);
        int width=Math.min(98,Math.max(34,font().width(text)+12));
        int left=(int)(xy[0]/ui.metroScale())-width/2;
        if(expanding&&side==0)left+=(i==0?-1:1)*(width/2+4);
        return new Badge(left,(int)(xy[1]/ui.metroScale())-23-row*21,width,text);
    }
    boolean selectAt(double x,double y){
        if(editingStyle){ui.setMessage("请点完成样式返回站点设置");return true;}
        if(mode==Mode.LINK||choosingBase()){
            x/=ui.metroScale();y/=ui.metroScale();
            for(int i=sites.size()-1;i>=0;i--){
                var b=badge(i);
                if(b!=null&&x>=b.x&&x<=b.x+b.width&&y>=b.y&&y<=b.y+18){choose(sites.get(i));return true;}
            }
            return false;
        }
        if(mode==Mode.EXTEND){ui.setMessage(hint());return true;}
        // A one-block nudge can still be inside the source marker's hit box.
        if(waitingForCenter||editingExits&&exitTool==ExitTool.MOVE)return false;
        if(beginDrag(x,y))return true;
        if(editingExits)return false;
        x/=ui.metroScale();y/=ui.metroScale();
        for(int i=stops.size()-1;i>=0;i--){
            var b=badge(i);
            if(b!=null&&x>=b.x&&x<=b.x+b.width&&y>=b.y&&y<=b.y+18){select(i);return true;}
        }
        return false;
    }
    private void drawStops(GuiGraphics g){
        boolean table=mode==Mode.LINK||choosingBase();
        int count=table?sites.size():mode==Mode.EXTEND?2:stops.size();
        for(int i=0;i<count;i++){
            var b=badge(i);
            if(b==null||b.x+b.width<0||b.x>=ui.logicalWidth()-226||b.y<36||b.y>439)continue;
            boolean active=table?chosen.contains(sites.get(i)):selected==i||mode==Mode.EXTEND&&i==1;
            int accent=active?CYAN:mode==Mode.EXTEND&&!table?MetroPreview.ORIGINAL:MUTED;
            box(g,b.x,b.y,b.width,17,active?ACTIVE:PANEL,accent);
            fitLabel(g,b.text,b.x+6,b.y+4,b.width-12,1.02f,TEXT);
            if(table&&badgeRows.containsKey(sites.get(i).id()))continue;
            int mid=b.x+b.width/2;
            if(!table&&mode==Mode.EXTEND&&side==0)mid=i==0?b.x+b.width-5:b.x+5;
            g.fill(mid-1,b.y+17,mid+1,b.y+23,accent);
            g.fill(mid-3,b.y+21,mid+3,b.y+26,accent);
        }
    }
    void draw(GuiGraphics g,int mx,int my){
        int x=ui.logicalWidth()-214;
        drawStops(g);
        if(!editingStyle)drawExits(g);
        if(picking())drawSidings(g,mx,my);
        var tip=switch(mode){
            case EXTEND->"增建站台组  ·  接入原站厅  ·  右键返回站表";
            case SINGLE->selected<0?"先点地面布置入口  ·  自动拟定站心  ·  再预览各层":
                    "拖动编号移入口 · R 旋转 · 点地面移站心 · Enter 预览或确认";
            case LINK->"点场景车站或站表选站 · 一站可改名 · 两站可接轨";
            case GROUP->"点地面加站  ·  点站名编辑  ·  右键撤回末站  ·  Enter 预览或确认";
        };
        if(choosingBase())tip="点击场景车站或站表选原站，增建实体站台和连廊";
        if(editingStyle)tip="每站分别选择样式  ·  右键返回";
        else if(editingExits||waitingForCenter)tip=hint();
        if(ui.logicalWidth()<540)tip=mode==Mode.EXTEND?"添加站台 · 共用站厅":
                editingExits?"拖动编号 · R 旋转":mode==Mode.LINK?"选择两站接轨":mode==Mode.SINGLE?"点地面放入口":"放站后点「出入口」";
        fitLabel(g,tip,193,12,ui.logicalWidth()-244,1.12f,TEXT);
        box(g,x-13,48,217,ui.rightPanelHeight(48),PANEL,LINE);
        if(editingStyle)drawStyles(g,x);
        else if(mode==Mode.LINK||choosingBase())drawLinks(g,x,mx,my);
        else if(mode==Mode.EXTEND)drawExtension(g,x);
        else if(editingExits)drawExitPanel(g,x);
        else drawStation(g,x);
        if(plan!=null){
            fitLabel(g,"开挖 "+excavate+" 格   ·   铺设 "+place+" 格",x,353,188,1.08f,TEXT);
            var stops=plan.request().stops();
            var info=mode==Mode.LINK?"接轨面 Y   A "+stops.get(0).y()+"   ·   B "+stops.get(1).y():
                    mode==Mode.EXTEND?"站厅 Y "+stops.get(0).hallY()+"  ·  站内换乘":
                    "轨面 Y "+stops.get(selected).y()+" · 高差 "+stops.get(selected).offset()+" m · "+exitCount(selected)+" 个口";
            fitLabel(g,info,x,372,188,1.08f,MUTED);
            var legend=!transit?List.of("木标","木标","站台","出入"):mode==Mode.LINK?List.of("正向","反向","端点","尾轨"):
                    List.of("正向","反向","站台",mode==Mode.EXTEND?"换乘":"出入");
            for(int i=0;i<4;i++){
                if(!transit&&i==1)continue;
                int u=x+i*48;
                g.fill(u,392,u+8,400,MetroPreview.colors[i]);
                label(g,!transit&&i==0?"原木节点":legend.get(i),u+12,391,1f,TEXT);
            }
        }
    }
    private void drawSizes(GuiGraphics g,int x){
        fitLabel(g,"台长 m",x,288,39,1.06f,TEXT);
        fitLabel(g,"台宽 m",x+98,288,39,1.06f,TEXT);
    }
    private void drawLimits(GuiGraphics g,int x,Draft s){
        fitLabel(g,"长为偶数 ≥ 24 m · "+(s.island?"岛宽 ≥ 7 m":"单侧宽 ≥ 5 m"),x,372,188,1.04f,MUTED);
        fitLabel(g,s.level==Level.ELEVATED?"架高 ≥ 7 m · 跨路须留足净空":"地下埋深 ≥ 12 m · 架高 ≥ 7 m",x,391,188,1.04f,MUTED);
    }
    private void platformLabels(GuiGraphics g,int x,Draft s){
        if(s.level==Level.GROUND)fitLabel(g,"与地面齐平",x+105,165,83,1.06f,MUTED);
        else fitLabel(g,s.level==Level.ELEVATED?"架高 m":"埋深 m",x+99,165,42,1.05f,MUTED);
        label(g,"正向台",x,191,1.06f,MUTED);label(g,"反向台",x+98,191,1.06f,MUTED);
    }
    private void drawStation(GuiGraphics g,int x){
        var s=current();
        label(g,"站名",x,113,1.09f,MUTED);
        platformLabels(g,x,s);
        var order=mode==Mode.GROUP&&selected>=0?"第 "+(selected+1)+"/"+stops.size()+" 站  ":"";
        fitLabel(g,s.at==null?"地表坐标  X Y Z  ·  站中心":order+"地表中心  "+show(s.at),x,211,188,1.05f,TEXT);
        drawSizes(g,x);
        if(mode==Mode.SINGLE){
            fitLabel(g,selected<0?"先在路边点入口 · 可添加多处":
                    "出入口 "+exitCount(selected)+" 处 · 可拖动、旋转、增删",x,311,188,1.08f,CYAN);
            fitLabel(g,transit?(direction==Direction.EAST?"正向朝东":"正向朝南")+" · 两端各留 4 m 短轨":
                    "无可用 MTR · 仅可单独建站",x,332,188,1.04f,MUTED);
        }else fitLabel(g,(selected<0?"":"本站 "+exitCount(selected)+" 个口 · ")+"车厂侧线 X Y Z 选填",x,308,188,1.04f,TEXT);
        if(plan==null){
            var info=!transit?"站台两端及向外 4 m 各放原木":mode==Mode.SINGLE?"车厂与运营由玩家在 MTR 设置":picking?"点击绿色标记或侧线开口端":"首站后方引出 · 末站前方折返";
            fitLabel(g,info,x,353,188,1.04f,picking?CYAN:MUTED);
            drawLimits(g,x,s);
        }
    }
    private void drawLinks(GuiGraphics g,int x,int mx,int my){
        int pages=(sites.size()+PAGE-1)/PAGE;
        fitLabel(g,(pages==0?0:page+1)+" / "+pages,x+111,87,36,1.04f,TEXT);
        if(sites.isEmpty()){
            fitLabel(g,loaded?"没有可列出的单建车站":"请先读取本维度的站表",x,122,188,1.10f,TEXT);
            fitLabel(g,choosingBase()?"先用「单独建站」建一座车站":"用「单独建站」建两座车站",x,146,188,1.04f,MUTED);
            fitLabel(g,"可用不同台长，无需先建车厂",x,168,188,1.04f,MUTED);
        }
        String line="站名 · 站台号 · 朝向与台长 · 轨面";
        int u=(int)(mx/ui.metroScale())-x,v=(int)(my/ui.metroScale())-107;
        int index=page*PAGE+v/24;
        if(u>=0&&u<188&&v>=0&&v<24*PAGE&&index<sites.size()){
            var stop=sites.get(index).stop();
            line="地表 "+show(stop.surface())+"   轨面 Y "+stop.y();
            int w=Math.min(236,x-38),y=107+(v/24)*24;
            if(w>=106){
                var rows=font().split(styled(stop.name()+"\n正向台  "+stop.one()+"\n反向台  "+stop.two()),w-16);
                box(g,x-21-w,y,w,rows.size()*14+12,PANEL,LINE);
                for(var row:rows){g.drawString(font(),row,x-13-w,y+7,TEXT,false);y+=14;}
            }
        }
        fitLabel(g,line,x,207,188,1.03f,MUTED);
        if(choosingBase()){
            fitLabel(g,"点选一组原站台，即可扩建",x,231,188,1.13f,CYAN);
            fitLabel(g,"可选叠层或侧边，自定高度和朝向",x,254,188,1.04f,TEXT);
            fitLabel(g,"站内直接换乘，共用原出入口",x,276,188,1.04f,TEXT);
            fitLabel(g,"只增建站台、轨道和换乘连廊",x,355,188,1.04f,MUTED);
            fitLabel(g,"运营线路由玩家在 MTR 创建",x,380,188,1.04f,MUTED);
            return;
        }
        if(chosen.isEmpty())fitLabel(g,"A   点站表选择第一站",x+6,229,180,1.03f,MUTED);
        if(chosen.size()<2)fitLabel(g,chosen.isEmpty()?"B   点站表选择第二站":"B   请再选一站",x+6,253,93,1.03f,MUTED);
        if(chosen.size()<2){
            fitLabel(g,chosen.isEmpty()?"可直接点场景内的站名或站体":"输入新站名后点「改名」应用",x,305,188,1.08f,CYAN);
            fitLabel(g,chosen.isEmpty()?"选一站改名或增建站台":"同站的所有站台组共用站名",x,326,188,1.04f,TEXT);
            fitLabel(g,"另选一站，可预览两站间的轨道",x,353,188,1.04f,TEXT);
            fitLabel(g,"支持不同朝向 · 自动选择接轨端",x,372,188,1.04f,MUTED);
            fitLabel(g,"车厂与运营由玩家在 MTR 设置",x,391,188,1.04f,MUTED);
            return;
        }
        fitLabel(g,"A 端引出  "+(access?"开":"关"),x+4,298,88,1.04f,access?CYAN:MUTED);
        fitLabel(g,"B 端折返  "+(turnback?"开":"关"),x+100,298,88,1.04f,turnback?CYAN:MUTED);
        if(access)fitLabel(g,"侧线 X Y Z · 留空则预留尾轨",x,311,188,1.02f,TEXT);
        else fitLabel(g,"两端设施可独立选择，也可都不选",x,323,188,1.03f,TEXT);
        if(plan==null){
            var order=chosen.get(0).forward()!=chosen.get(1).forward()?"按点选顺序排列 · 自动选择接轨端":
                    chosen.get(0).forward()==Direction.EAST?"A 在西，B 在东 · 正向朝东":"A 在北，B 在南 · 正向朝南";
            fitLabel(g,picking?"点击绿色标记或侧线开口端":order,x,353,188,1.04f,CYAN);
            fitLabel(g,"只接轨，保留已有车站和站台",x,372,188,1.04f,MUTED);
            fitLabel(g,"车厂与运营由玩家在 MTR 设置",x,391,188,1.04f,MUTED);
        }
    }
}
