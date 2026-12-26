package com.sora.splineroads.editor.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sora.splineroads.ParkingFloor.Finish;
import com.sora.splineroads.editor.SurfaceDecorations;
import com.sora.splineroads.editor.EditorNetwork;
import com.sora.splineroads.editor.ParkingArea;
import com.sora.splineroads.graph.ForceBuild;
import com.sora.splineroads.editor.RoadAccess;
import com.sora.splineroads.editor.ParkingLayout;
import com.sora.splineroads.graph.RoadPaint;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

final class ParkingPanel {
    static final String NAME="停车场";
    static final String HINT="左键拖框 · 右键清空 · T 俯视";
    private static final String[] LABELS={"车位长度","车位宽度","车道宽度"};
    private static final String[] DIRECTIONS={"自动","东西","南北"};
    private static final Finish[] MATERIALS={Finish.ASPHALT,Finish.GRAY_CONCRETE,Finish.SMOOTH_STONE,Finish.BRICKS,Finish.CYAN_CONCRETE,Finish.STONE_BRICKS};
    private static final String[] FINISH_NAMES={"沥青","灰混凝土","平滑石","红砖","青混凝土","石砖"};
    private final EditorScreen ui;
    private boolean paving=true,removing;
    private RoadAccess.Parking target;
    private String material=Finish.ASPHALT.id();
    private ParkingLayout.Bounds box;
    private Finish finish;
    private final String[] values={"5","3","6"};
    private ParkingLayout.Direction direction=ParkingLayout.Direction.AUTO;
    private EditorStyle.Control confirm,clear;
    private BlockPos start,end;
    private boolean dragging,stops;
    private String warning="";
    private ParkingLayout lot;
    private ParkingArea.Survey survey,partial;
    private long scanned;
    private boolean remote;
    private static final Executor GEOMETRY=Executors.newSingleThreadExecutor(task->{
        var thread=new Thread(task,"SplineRoads-parking-preview");thread.setDaemon(true);return thread;
    });
    private CompletableFuture<ParkingPreview> pending;
    private ParkingPreview mesh;
    private void buttons(){
        if(confirm!=null)confirm.active=!ui.busy()&&!dragging&&(removing?target!=null:survey!=null);
        if(clear!=null)clear.active=ui.busy()||start!=null;
    }
    void advance(){
        if(box==null||survey!=null||partial==null||dragging||ui.busy())return;
        var level=Minecraft.getInstance().level;
        long until=System.nanoTime()+2_000_000;
        try{
            for(int n=0;n<8&&scanned<box.pages();n++){
                var b=box.page(scanned++);
                if(!level.hasChunkAt(new BlockPos(b.x(),start.getY(),b.z())))remote=true;
                else partial=partial.next(ParkingArea.inspect(level,b,start.getY(),paving,box));
                if(System.nanoTime()>=until)break;
            }
            if(scanned==box.pages()){
                survey=partial;warning=remote?"含远端区块，确认后由服务端逐块校验":"";
            }else warning="检查区块 "+scanned+" / "+box.pages();
        }catch(IllegalArgumentException ex){partial=null;warning=ex.getMessage();}
        buttons();
    }

    ParkingPanel(EditorScreen ui){this.ui=ui;}
    boolean dragging(){return dragging;}
    boolean selected(){return start!=null && end!=null;}
    void clear(){
        dragging=false;target=null;start=end=null;refresh();
        ui.setMessage(removing?"点击已有停车场铺面 · 右键清空":HINT);
    }
    void built(){paving=removing;removing=false;clear();}
    private void select(boolean pave){
        if(!removing&&paving==pave)return;
        removing=false;
        paving=pave;clear();ui.redraw();
    }
    void begin(Vec3 hit){
        clear();
        if(hit==null){ui.setMessage("请从已加载的地面开始框选");return;}
        if(removing){
            target=RoadAccess.surfaceAt(Minecraft.getInstance().level,hit.x,hit.y,hit.z);
            if(target==null){ui.setMessage("没有找到这块铺面的施工记录");return;}
            var b=target.area();
            start=new BlockPos(b.x(),target.surfaceY()-1,b.z());
            end=start.offset(b.width()-1,0,b.depth()-1);
            ui.setMessage("橙色范围内的铺面和所属车位将被移除");buttons();return;
        }
        start=BlockPos.containing(hit.x,hit.y-.001,hit.z);
        dragging=true;drag(hit,false);
    }
    void drag(Vec3 hit,boolean release){
        dragging=!release;
        BlockPos next=hit==null?null:BlockPos.containing(hit.x,hit.y-.001,hit.z);
        if(!release && next!=null && next.equals(end))return;
        end=next;
        if(end==null){
            ui.setMessage("请将框选终点放在已加载的地面上");
            if(release)start=null;
        }else ui.setMessage(HINT);
        refresh();
    }
    private int value(int i){return values[i].isEmpty()?0:Integer.parseInt(values[i]);}
    void refresh(){
        mesh=null;lot=null;box=null;partial=survey=null;finish=null;warning="";scanned=0;remote=false;
        if(removing){buttons();return;}
        try{
            if(paving)finish=Finish.parse(material);
            var size=paving?null:new ParkingLayout.Size(value(0),value(1),value(2));
            if(selected()){
                box=ParkingLayout.Bounds.of(start.getX(),start.getZ(),end.getX(),end.getZ());
                if(!paving){
                    lot=ParkingLayout.plan(box,size,direction);
                    if(ForceBuild.enabled())box=new ParkingLayout.Bounds(lot.x(),lot.z(),lot.widthX(),lot.widthZ());
                }
                partial=new ParkingArea.Survey(0,0);advance();
            }
        }catch(IllegalArgumentException invalid){warning=invalid.getMessage();}
        buttons();
    }
    private void build(){
        if(ui.busy()||dragging)return;
        var msg=EditorNetwork.message("parkingArea");
        if(removing){
            if(target==null)return;
            msg.putString("Op","remove");msg.putUUID("Pad",target.id());ui.submitParking(msg);return;
        }
        if(survey==null)return;
        msg.putInt("X0",start.getX());msg.putInt("Z0",start.getZ());msg.putInt("Y",start.getY());
        msg.putInt("X1",end.getX());msg.putInt("Z1",end.getZ());
        msg.putString("Op",paving?"pave":"mark");
        msg.putLong("Ground",survey.fingerprint());msg.putBoolean("Remote",remote);
        if(paving)msg.putString("Material",material);
        else{
            msg.putInt("Length",lot.size().length());msg.putInt("Width",lot.size().width());msg.putInt("Aisle",lot.size().aisle());
            msg.putString("Direction",direction.name());msg.putBoolean("Stops",stops);
        }
        ui.submitParking(msg);
    }
    void controls(){
        int x=ui.logicalWidth()-214;
        ui.control(x+93,55,95,24,"移除铺面",removing,()->{removing=!removing;clear();ui.redraw();}).active=!ui.busy();
        ui.control(x,86,91,24,"铺设地面",!removing&&paving,()->select(true)).active=!ui.busy();
        ui.control(x+97,86,91,24,"划车位",!removing&&!paving,()->select(false)).active=!ui.busy();
        if(!removing){if(paving)materials(x);else dimensions(x);}
        confirm=ui.control(x,384,98,27,removing?"确认移除":paving?"确认铺设":"确认划线",true,this::build);
        clear=ui.control(x+103,384,85,27,ui.busy()?"取消施工":"清空区域",false,()->{if(ui.busy())EditorNetwork.send(EditorNetwork.message("cancelParking"));else clear();});
        // Keep the accepted preview while the server works. Revalidate when it replies.
        if(ui.busy())buttons();else refresh();
    }
    private void materials(int x){
        for(int i=0;i<MATERIALS.length;i++){
            String id=MATERIALS[i].id();
            ui.control(x+i%3*64,140+i/3*28,60,24,FINISH_NAMES[i],id.equals(material),()->{material=id;ui.redraw();}).active=!ui.busy();
        }
        var field=ui.field(x,222,188,material,"方块注册名");
        field.setMaxLength(32767);field.setValue(material);field.setEditable(!ui.busy());
        field.setResponder(v->{material=v.strip();refresh();});
        ui.control(x+106,195,82,22,"取手持方块",false,()->{
            material=SurfaceDecorations.material(Minecraft.getInstance().player.getMainHandItem());ui.redraw();
        }).active=!ui.busy();
    }
    private void dimensions(int x){
        for(int i=0;i<3;i++){
            int index=i,y=118+i*28;
            var box=ui.field(x+101,y+2,58,values[i],LABELS[i]);
            box.setMaxLength(2);box.setFilter(v->v.matches("[0-9]*"));box.setEditable(!ui.busy());
            box.setResponder(v->{values[index]=v;refresh();});
            for(int sign:new int[]{-1,1}){
                ui.control(x+(sign>0?165:72),y,23,23,sign>0?"+":"−",false,
                    ()->box.setValue(Integer.toString(Math.max(2,Math.min(32,value(index)+sign))))).active=!ui.busy();
            }
        }
        for(var d:ParkingLayout.Direction.values()){
            int i=d.ordinal();
            ui.control(x+i*64,222,60,24,DIRECTIONS[i],direction==d,()->{direction=d;ui.redraw();}).active=!ui.busy();
        }
        ui.control(x+111,251,77,24,stops?"已开启":"已关闭",stops,()->{stops=!stops;ui.redraw();}).active=!ui.busy();
    }
    void draw(GuiGraphics g){
        int x=ui.logicalWidth()-214;
        EditorStyle.box(g,x-13,48,217,ui.rightPanelHeight(48),EditorStyle.PANEL,EditorStyle.LINE);
        EditorStyle.label(g,NAME,x,62,1.55f,EditorStyle.TEXT);
        if(removing){
            String summary=target==null?"请点击已有铺面":target.area().width()+" × "+target.area().depth()+" 米 · "+target.spaces()+" 个车位";
            EditorStyle.fitLabel(g,summary,x,136,188,1.22f,target==null?EditorStyle.TEXT:0xffffab55);
            EditorStyle.fitLabel(g,"移除整块铺面及所属标线、挡车器",x,174,188,1,EditorStyle.TEXT);
            EditorStyle.fitLabel(g,"断开停车场出入口，保留相邻道路",x,196,188,1,EditorStyle.MUTED);
            EditorStyle.fitLabel(g,"保留独立设施和后续改动的方块",x,218,188,1,EditorStyle.MUTED);
            EditorStyle.fitLabel(g,"确认后可整步撤销",x,350,188,1,EditorStyle.CYAN);
            return;
        }
        if(paving){
            EditorStyle.label(g,"地面材质",x,121,1.1f,EditorStyle.TEXT);
            EditorStyle.label(g,"方块注册名",x,201,1.08f,EditorStyle.TEXT);
            EditorStyle.fitLabel(g,"可选原版或模组方块",x,255,188,1.05f,EditorStyle.MUTED);
        }else{
            for(int i=0;i<3;i++)EditorStyle.fieldCaption(g,LABELS[i],"m",x,124+i*28,68);
            EditorStyle.label(g,"车道方向",x,205,1.1f,EditorStyle.TEXT);
            EditorStyle.fitLabel(g,"自动选择车位更多的方向",x+67,206,122,1f,EditorStyle.MUTED);
            EditorStyle.label(g,"车位挡车器",x,258,1.12f,EditorStyle.TEXT);
        }
        g.fill(x,280,x+188,281,EditorStyle.LINE);
        String area=box!=null?"框选 "+box.width()+" × "+box.depth()+" 米":paving?"从目标标高拖框":"在铺面内框选";
        EditorStyle.fitLabel(g,area,x,289,106,1.1f,EditorStyle.TEXT);
        EditorStyle.fitLabel(g,paving?"整片铺设":"四边各留 1 米",x+110,289,78,1.04f,EditorStyle.MUTED);
        if(lot!=null){
            String count=(survey==null?"预计 ":"")+lot.count()+" 个车位";
            EditorStyle.fitLabel(g,count,x,309,101,1.36f,survey==null?EditorStyle.MUTED:EditorStyle.CYAN);
            EditorStyle.fitLabel(g,lot.aisles().size()+" 条"+(lot.alongX()?"东西":"南北")+"向车道",x+106,312,82,1.08f,EditorStyle.TEXT);
        }else{
            String info=paving&&box!=null?"铺面 "+box.area()+" 平方米":selected()?"0 个可用车位":"拖动选择区域，按区块施工";
            EditorStyle.fitLabel(g,info,x,310,188,1.13f,survey==null?EditorStyle.MUTED:EditorStyle.CYAN);
        }
        String info=paving?(survey==null||remote?"按起点标高挖填、覆水、清障":"挖 "+survey.cut()+" · 填 "+survey.fill()+" · 水 "+survey.water()+" · 清障 "+survey.grass()):
            lot==null?"分区可逐块提交，保留中间通道":"占地 "+lot.widthX()+" × "+lot.widthZ()+" 米 · 保留原铺面";
        EditorStyle.fitLabel(g,info,x,331,188,1.05f,EditorStyle.MUTED);
        String hint=paving?"铺好后可在地面内多次划车位":"白线为车位，蓝色为通行车道";
        EditorStyle.fitLabel(g,warning.isEmpty()?hint:warning,x,353,188,1.1f,warning.isEmpty()?EditorStyle.CYAN:0xffff847e);
    }

    /** Render in the same world-space overlay as road selection, including in an oblique view. */
    void preview(VertexConsumer out,Matrix4f matrix){
        int x=Math.min(start.getX(),end.getX()),z=Math.min(start.getZ(),end.getZ());
        int w=Math.abs(start.getX()-end.getX())+1,d=Math.abs(start.getZ()-end.getZ())+1;
        var frame=new Pad(out,new Matrix4f(matrix).translate(x,start.getY()+1.03f,z),true);
        int edge=removing?0xffffab55:survey==null&&partial==null?0xffff655d:EditorStyle.CYAN;
        frame.rect(0,-.12f,w,0,edge);frame.rect(0,d,w,d+.12f,edge);
        frame.rect(-.12f,0,0,d,edge);frame.rect(w,0,w+.12f,d,edge);
        if(removing){frame.rect(0,0,w,d,0x77e57829);return;}
        if(paving&&box!=null){
            int color=0x99472526;
            if(survey!=null){
                var level=Minecraft.getInstance().level;
                color=finish==Finish.ASPHALT?0xd0424249:0xd0000000|SurfaceDecorations.block(material).defaultBlockState().getMapColor(level,start).col;
            }
            frame.rect(0,0,w,d,color);
        }
        if(lot==null)return;
        var pad=new Pad(out,new Matrix4f(matrix).translate(lot.x(),start.getY()+1.04f,lot.z()),lot.alongX());
        int paint=0xff000000|RoadPaint.WHITE_COLOR;
        int ground=survey==null?0x99472526:0xbd233642,drive=survey==null?0x99cb524c:0xad168fb7;
        // Never queue all intermediate drag positions or reuse a stale selection.
        var camera=Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        int a=(int)camera.x-lot.x(),b=(int)camera.z-lot.z();
        int u=lot.alongX()?a:b,v=lot.alongX()?b:a;
        if(pending!=null&&pending.isDone()){
            var ready=pending.join();pending=null;
            if(ready.covers(lot,stops,u,v))mesh=ready;
        }
        if(pending==null&&(mesh==null||!mesh.covers(lot,stops,u,v))){
            var selected=lot;boolean bumpers=stops;
            pending=CompletableFuture.supplyAsync(()->ParkingPreview.build(selected,bumpers,u,v),GEOMETRY);
        }
        if(mesh==null){pad.rect(0,0,lot.span(),lot.depth(),ground);return;}
        for(var f:mesh.faces()){
            int color=switch(f.ink()){
                case ParkingPreview.GROUND -> ground;
                case ParkingPreview.DRIVE -> drive;
                case ParkingPreview.PAINT -> paint;
                default -> f.ink();
            };
            pad.rect(f.x(),f.z(),f.endX(),f.endZ(),color);
        }
    }
    private record Pad(VertexConsumer out,Matrix4f matrix,boolean alongX){
        void vertex(float u,float v,int color){
            out.vertex(matrix,alongX?u:v,0,alongX?v:u).color(color).endVertex();
        }
        void rect(float u,float v,float endU,float endV,int color){
            if(endU<=u||endV<=v)return;
            vertex(u,v,color);vertex(u,endV,color);vertex(endU,endV,color);vertex(endU,v,color);
        }
    }
}
