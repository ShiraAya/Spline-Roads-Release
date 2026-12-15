package com.sora.splineroads.editor.client;

import com.sora.splineroads.HandPaving;
import com.sora.splineroads.ParkingFloor;
import com.sora.splineroads.editor.StreetDecor;
import com.sora.splineroads.editor.StreetDecorStore;
import com.sora.splineroads.editor.StreetDecorInteraction;
import com.sora.splineroads.editor.ParkingArea;
import com.sora.splineroads.editor.ParkingChecks;
import com.sora.splineroads.editor.ParkingLayout;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.TollFurniture;
import com.sora.splineroads.graph.CrossSection;
import com.sora.splineroads.graph.StandardSections;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import net.minecraft.client.*;
import net.minecraft.client.gui.components.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

/** Run in an isolated client with -PparkingSmoke=flat, reopen, normal or normal-reopen. */
@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class ParkingSmoke {
    private static final String mode=System.getProperty("sr.parkingSmoke","");
    private static final boolean natural=mode.startsWith("normal"), reopen=mode.endsWith("reopen");
    private static final boolean extraRun=mode.matches("(avenue|shared|oriented|junction|profile|dismantle|direction|probe|photo|light|access|auto|toll|large|manual|reverse|remote)(-reopen)?");
    private static final boolean mixed=mode.startsWith("mixed");
    private static final boolean zones=mode.startsWith("zones"),gateTest=mode.startsWith("gate"),legacy=mode.startsWith("legacy");
    private static final String world=extraRun?"SR-"+mode.replace("-reopen",""):zones?"SR-zones":gateTest?"SR-gate":legacy?"SR-legacy":mixed?"SR-parking-mixed":natural?"SR-parking-normal":"SR-parking-flat";
    private static Minecraft mc;
    private static EditorScreen ui;
    private static int phase,ticks,x,y,z,w,d,spots;
    private static ParkingLayout lot;
    private static final List<String> original=new ArrayList<>();
    private static boolean aisle,bay;
    private static void log(String message){System.out.println("PARKING "+mode+" "+message);}
    private static void check(boolean ok,String error){
        if(!ok)throw new AssertionError(error+" phase="+phase+" "+(ui==null?"":ui.message()));
    }
    private static void next(){ticks=0;phase++;}
    private static void server(Consumer<ServerPlayer> action){
        var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
        server.submit(()->action.accept(server.getPlayerList().getPlayer(id))).join();
    }
    private static void shot(String label)throws Exception{
        try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())){
            image.writeToFile(Path.of(mode+"-"+label+".png"));
        }
    }
    private static Button button(String label){
        return ui.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
            .filter(b->b.getMessage().getString().equals(label)).findFirst().orElseThrow(()->new AssertionError("Missing "+label));
    }
    private static void click(double px,double py,int button){
        ui.mouseClicked(px,py,button);ui.mouseReleased(px,py,button);
    }
    private static void press(String label){
        var b=button(label);check(b.active,"Inactive "+label);
        double s=ui.height/506d;
        click((b.getX()+b.getWidth()*.5)*s,(b.getY()+b.getHeight()*.5)*s,0);
    }
    private static void enter(String label,String value){
        var box=ui.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast)
            .filter(b->b.getMessage().getString().equals(label)).findFirst().orElseThrow();
        double s=ui.height/506d;
        click((box.getX()+25)*s,(box.getY()+10)*s,0);
        ui.keyPressed(GLFW.GLFW_KEY_END,0,0);
        for(int i=0;i<2;i++)ui.keyPressed(GLFW.GLFW_KEY_BACKSPACE,0,0);
        for(char c:value.toCharArray())ui.charTyped(c,0);
        check(box.getValue().equals(value),"Failed to edit "+label);
    }
    private static String confirm(){return button("铺设地面") instanceof EditorStyle.Control c&&c.selected?"确认铺设":"确认划线";}
    // Even small selections can span several chunks. Do not assume the confirmation
    // button is ready in the mouse-release callback. Fail if the survey never finishes.
    private static boolean readyToConfirm(){
        boolean ready=button(confirm()).active;
        check(ready||ticks<80,"parking survey timeout");
        return ready;
    }
    private static void drag(int width,int depth){drag(x,z,width,depth);}
    private static void drag(int x,int z,int width,int depth){
        var a=ui.project(new Point3(x+.5,y+1,z+.5));
        var b=ui.project(new Point3(x+width-.5,y+1,z+depth-.5));
        ui.mouseClicked(a[0],a[1],0);
        ui.mouseDragged(b[0],b[1],0,b[0]-a[0],b[1]-a[1]);
        check(!button(confirm()).active,"Committed before release");
        ui.mouseReleased(b[0],b[1],0);
        log("drag "+width+"x"+depth+" active="+button(confirm()).active);
    }
    private static void site(ServerPlayer p){
        if(!natural){
            x=-15;y=-61;z=-17;w=30;d=34;
            if(gateTest||extraRun||mode.startsWith("materials"))return;
            if(zones){x=-21;z=-14;w=44;d=30;return;}
            if(mixed)ParkingChecks.installNeighbor(p);
            else ParkingChecks.conflicts(p);
            p.serverLevel().setBlock(new BlockPos(1,-60,3),Blocks.GRASS.defaultBlockState(),2);
            return;
        }
        // A level clearing in a normal seed 42 world. Do not flatten or clear the site.
        x=62;z=42;w=12;d=11;
        var level=p.serverLevel();
        for(int i:new int[]{x,x+w-1})for(int j:new int[]{z,z+d-1})level.getChunkAt(new BlockPos(i,64,j));
        level.getChunkAt(new BlockPos(43,62,20));level.getChunkAt(new BlockPos(54,62,20));
        var unsafe=ParkingLayout.Bounds.of(43,20,54,30);
        try{ParkingArea.inspect(level,unsafe,62,true);throw new AssertionError("suspended sand");}
        catch(IllegalArgumentException blocked){check(blocked.getMessage().contains("悬空"),"wrong rejection");log("refused suspended sand");}
        y=level.getHeight(Heightmap.Types.MOTION_BLOCKING,x,z)-1;
    }
    private static List<String> snapshot(Level level){
        var states=new ArrayList<String>();
        for(int i=x;i<x+w;i++)for(int j=z;j<z+d;j++)for(int h=0;h<3;h++)
            states.add(level.getBlockState(new BlockPos(i,y+h,j)).toString());
        return states;
    }
    private static void setup()throws Exception{
        var record=Path.of(world+".txt");
        if(reopen){
            original.addAll(Files.readAllLines(record));
            var dims=original.remove(0).split(" ");
            x=Integer.parseInt(dims[0]);y=Integer.parseInt(dims[1]);z=Integer.parseInt(dims[2]);
            w=Integer.parseInt(dims[3]);d=Integer.parseInt(dims[4]);
        }else{
            server(p->{site(p);original.addAll(snapshot(p.serverLevel()));});
            Files.writeString(record,x+" "+y+" "+z+" "+w+" "+d+"\n"+String.join("\n",original));
        }
        if(mixed){
            if(reopen){
                var saved=Files.readAllLines(Path.of(world+"-hashes.txt"));
                road=saved.get(0);empty=saved.get(1);planted=saved.get(2);
            }else server(p->{road=roadHash(p);empty=trees(p);});
        }
        if(!zones&&!gateTest&&!legacy&&!extraRun){
            lot=ParkingLayout.plan(x,z,x+w-1,z+d-1,natural?new ParkingLayout.Size(4,3,5):new ParkingLayout.Size(6,4,4),ParkingLayout.Direction.X);
            spots=natural?3:28;
            check(lot.count()==spots,"capacity");
        }
        log("site "+x+" "+y+" "+z+" "+w+"x"+d+" target="+spots+" preset="+(natural?"NORMAL":"FLAT"));
        server(p->{
            p.serverLevel().setDayTime(6000);
            p.setGameMode(GameType.CREATIVE);
            p.getAbilities().flying=false;p.onUpdateAbilities();
            if(mode.equals("toll-reopen"))p.teleportTo(p.serverLevel(),-7,-59.96,0,-90,2);
            else p.teleportTo(p.serverLevel(),x+.5,y+1.05,z+.5,180,0);
        });
    }
    private static void verify(Level level){verifyZone(level,lot,!mixed,ParkingFloor.Finish.ASPHALT);}
    private static void verifyZone(Level level,ParkingLayout plan,boolean stops,ParkingFloor.Finish finish){
        int paint=0,pieces=0;
        for(int u=0;u<plan.span();u++)for(int v=0;v<plan.depth();v++){
            var pos=new BlockPos(plan.x()+(plan.alongX()?u:v),y,plan.z()+(plan.alongX()?v:u));
            var state=level.getBlockState(pos);var cell=plan.cell(u,v);
            check(state.getBlock() instanceof ParkingFloor&&state.getValue(ParkingFloor.FINISH)==finish,"material "+pos+" "+state);
            var left=plan.alongX()?net.minecraft.core.Direction.WEST:net.minecraft.core.Direction.NORTH;
            var near=plan.alongX()?net.minecraft.core.Direction.NORTH:net.minecraft.core.Direction.WEST;
            var mark=ParkingFloor.Mark.of(cell.side()==0?null:cell.side()<0?left:left.getOpposite(),cell.back()==0?null:cell.back()<0?near:near.getOpposite());
            check(state.getValue(ParkingFloor.MARK)==mark,"wrong stripe "+pos+" "+state);
            if(mark!=ParkingFloor.Mark.ZONE)paint++;
            var above=level.getBlockState(pos.above());
            if(stops&&cell.stop()!=ParkingLayout.Stop.NONE){
                check(above==HandPaving.stop(cell.stop(),left)&&above.getCollisionShape(level,pos.above()).isEmpty(),"bad wheel stop "+pos);
                pieces++;
            }else check(above.isAir(),"not clear "+pos);
            check(state.isCollisionShapeFullBlock(level,pos)&&level.isEmptyBlock(pos.above(2)),"not walkable "+pos);
        }
        check(pieces==(stops?plan.count()*(plan.size().width()%2==0?2:3):0),"stop count");
        log("checked "+plan.area()+" "+finish+" tiles, "+paint+" marked, "+plan.count()+" bays, "+pieces+" stop pieces, "+plan.aisles().size()+" clear aisles");
    }
    private static void blank(Level level,int x,int z,int w,int d,ParkingFloor.Finish finish){
        for(int i=x;i<x+w;i++)for(int j=z;j<z+d;j++){
            var pos=new BlockPos(i,y,j);
            check(level.getBlockState(pos)==HandPaving.floor(finish)&&level.isEmptyBlock(pos.above()),"not clear pavement "+pos);
        }
    }
    private static void open(){
        press("›");
        var tool=button("停车场");
        check(tool.getX()+tool.getWidth()+3==button("植树").getX(),"toolbar order");
        press("停车场");
        log("P > page 2 > parking immediately left of trees");
    }
    private static void walk(){
        double distance=mc.player.getZ()-lot.z()-1;
        if(!mc.player.onGround())return;
        check(!mc.player.getAbilities().flying&&!mc.player.noPhysics&&Math.abs(mc.player.getY()-(y+1))<.001,"walking height");
        if(distance>=lot.size().length()+.5)aisle=true;
        else bay=true;
        if(distance>lot.size().length()+lot.size().aisle()-.6){
            mc.options.keyUp.setDown(false);
            check(bay&&aisle,"walk from bay to aisle");
            log("survival walk from bay to aisle, distance="+distance+" Y="+mc.player.getY());
            next();return;
        }
        mc.player.setYRot(0);mc.player.setXRot(22);mc.options.keyUp.setDown(true);
    }
    private static String road,empty,planted;
    private static String hash(Level level,String prefix,int x0,int z0,int x1,int z1,int top){
        try{
            var digest=java.security.MessageDigest.getInstance("SHA-256");
            digest.update(prefix.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            for(var pos:BlockPos.betweenClosed(x0,-61,z0,x1,top,z1))
                digest.update(level.getBlockState(pos).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest.digest());
        }catch(java.security.NoSuchAlgorithmException e){throw new AssertionError(e);}
    }
    private static String roadHash(ServerPlayer p){return hash(p.serverLevel(),ParkingChecks.roadSignature(p),-25,20,49,32,-57);}
    private static String trees(ServerPlayer p){return hash(p.serverLevel(),"",20,-14,44,14,-41);}
    private static void compare(boolean paved,boolean plantedNow){
        server(p->{
            check(road.equals(roadHash(p)),"neighboring road or its blocks changed");
            check(trees(p).equals(plantedNow?planted:empty),"planting area differs");
            if(paved)verify(p.serverLevel());
            else blank(p.serverLevel(),x,z,w,d,ParkingFloor.Finish.ASPHALT);
        });
        log(ui.message()+" | parking="+paved+" trees="+plantedNow+" road="+road.substring(0,16));
    }
    private static void mixedHistory()throws Exception{
        if(ticks<15||ui.busy())return;
        switch(phase){
            case 20 -> {
                for(int[] point:new int[][]{{22,-11},{42,-11},{42,11},{22,11}}){
                    var xy=ui.project(new Point3(point[0],-60,point[1]));click(xy[0],xy[1],0);
                }
                press("白桦");press("植树");next();
            }
            case 21 -> {
                check(ui.message().startsWith("已种植"),"plant failed");
                server(p->planted=trees(p));check(!planted.equals(empty),"no planting");
                Files.write(Path.of(world+"-hashes.txt"),List.of(road,empty,planted));
                compare(true,true);press("撤销");next();
            }
            case 22 -> {
                check(ui.message().equals("已撤销植树"),"wrong undo label");
                compare(true,false);press("撤销");next();
            }
            case 23 -> {
                check(ui.message().equals("已撤销停车区"),"wrong undo label");
                compare(false,false);press("重做");next();
            }
            case 24 -> {
                check(ui.message().equals("已重做停车区"),"wrong redo label");
                compare(true,false);press("重做");next();
            }
            case 25 -> {
                check(ui.message().equals("已重做植树"),"wrong redo label");
                compare(true,true);ui.locateJob(new Point3(24,-60,8));next();
            }
            case 26 -> {
                press("停车场");
                ui.mouseScrolled(ui.width*.5,ui.height*.5,-4);next();
            }
            case 27 -> {
                shot("both");ui.onClose();next();
            }
            case 28 -> {log("PASS");phase=-1;mc.stop();}
        }
    }
    private static List<String> beforeSecond,oldLot;
    private static final ParkingFloor.Finish custom=ParkingFloor.Finish.CYAN_CONCRETE;
    private static void firstZones(boolean both){
        var a=ParkingLayout.plan(-19,-12,-3,5,new ParkingLayout.Size(5,3,6),ParkingLayout.Direction.X);
        var b=ParkingLayout.plan(4,-12,21,5,new ParkingLayout.Size(6,4,4),ParkingLayout.Direction.Z);
        check(a.count()==10&&b.count()==8,"capacity");
        verifyZone(mc.level,a,false,custom);
        if(both)verifyZone(mc.level,b,true,custom);else blank(mc.level,4,-12,18,18,custom);
        blank(mc.level,-2,-14,6,30,custom);
        log("6m centre drive clear, zones="+(both?2:1));
    }
    private static void type(String name,String value){
        var field=ui.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast)
                .filter(b->b.getMessage().getString().equals(name)).findFirst().orElseThrow();
        field.setValue(value);check(field.getValue().equals(value),name);
    }
    private static boolean acceptRoad(){
        if(ui.children().stream().anyMatch(c->c instanceof Button b&&b.active&&b.getMessage().getString().equals("确认建造"))){
            press("确认建造");return false;
        }
        return !ui.busy();
    }
    private static com.sora.splineroads.editor.RoadAccess.Snapshot access(){
        return com.sora.splineroads.editor.RoadAccess.snapshot(mc.level).orElseThrow();
    }
    private static void hand(String id){
        server(p->p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,new net.minecraft.world.item.ItemStack(
                com.sora.splineroads.editor.SurfaceDecorations.block(id))));
    }
    private static void copyMaterial(String id){
        press("取手持方块");
        var b=ui.draftProfile().bands().get(0);
        check(b.material().equals(id),"material "+b.material());
        var a=CityEditor.resolveMaterial(new CityEditor.MaterialKey(id,new Point3(0,-60,0)));
        check(a.sprite()!=null&&!a.texture().toString().contains("missing"),"sprite "+id);
        log("hand "+id+" -> "+a.texture());
    }
    private static void reviewAccess(){
        var s=access();log("snapshot "+s);
        check(s.parking().size()==1,"lot");
        var lot=s.parking().get(0);
        check(lot.spaces()>0&&lot.surfaceY()==-60&&lot.entrances().size()==2,"entrances");
        check(lot.entrances().stream().anyMatch(e->e.entering())&&lot.entrances().stream().anyMatch(e->!e.entering()),"directions");
        var entry=lot.entrances().get(0);
        check(s.lanes().stream().filter(l->l.edge().equals(entry.edge())&&l.band().equals(entry.band())).count()==2,"shared lane");
    }
    private static void road()throws Exception{
        if(!acceptRoad())return;
        switch(phase){
            case 40 -> {
                if(reopen){
                    reviewAccess();ui.locateJob(new Point3(4,-60,0));ui.mouseScrolled(ui.width*.5,ui.height*.5,-3);
                    phase=55;ticks=0;return;
                }
                drag(-3,-15,28,32);next();
            }
            case 41 -> {press("确认铺设");next();}
            case 42 -> {
                check(access().parking().isEmpty(),"blank is not a lot");press("划车位");press("东西");if(mode.equals("dismantle"))press("已关闭");drag(2,-13,20,26);next();
            }
            case 43 -> {press("确认划线");next();}
            case 44 -> {
                check(access().parking().size()==1&&access().parking().get(0).entrances().isEmpty(),"unconnected");
                press("‹");press("横截面");press("删除");press("反向 ←");press("↔");hand("minecraft:bricks");next();
            }
            case 45 -> {
                copyMaterial("minecraft:bricks");hand("splineroads:road_block");next();
            }
            case 46 -> {copyMaterial("splineroads:road_block");hand("minecraft:cyan_concrete");next();}
            case 47 -> {
                copyMaterial("minecraft:cyan_concrete");press("→");press("删除");press("·");press("删除");
                check(ui.draftProfile().bands().size()==1,"only one band");
                press("保存预设");type("预设名称","Shared");press("保存");
                check(RoadLibrary.list("自定义").stream().anyMatch(e->e.profile().bands().equals(ui.draftProfile().bands())),"preset");
                next();
            }
            case 48 -> {
                shot("band");press("返回");ui.locateJob(new Point3(-12,-60,0));next();
            }
            case 49 -> {
                var a=ui.project(new Point3(-29,-60,mode.equals("dismantle")?-10:0));var b=ui.project(new Point3(-.85,-60,0));
                click(a[0],a[1],0);click(b[0],b[1],0);next();
            }
            case 50 -> {
                if(!ui.prepared()&&ticks<70)return;
                log(ui.message());shot("preview");check(ui.prepared(),"prepared");press("建造");next();
            }
            case 51 -> {
                if(access().lanes().isEmpty()&&ticks<120)return;
                if(ticks<65)return;
                log("visible built surfaces "+CityEditor.surfaces().size());
                reviewAccess();shot("built");press("›");press("撤销");next();
            }
            case 52 -> {
                if(!access().lanes().isEmpty()&&ticks<100)return;
                check(access().parking().get(0).entrances().isEmpty(),"undo");press("重做");next();
            }
            case 53 -> {
                if(access().lanes().isEmpty()&&ticks<100)return;
                reviewAccess();ui.onClose();mc.options.hideGui=true;phase=56;ticks=0;
            }
            case 55 -> {
                if(ticks<85)return;
                log("visible surfaces "+CityEditor.surfaces().size());shot("overview");
                ui.onClose();mc.options.hideGui=true;next();
            }
            case 56 -> {
                server(p->{p.setGameMode(GameType.SURVIVAL);p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,net.minecraft.world.item.ItemStack.EMPTY);
                    p.teleportTo(p.serverLevel(),-9,-59.96,0,-90,16);});next();
            }
            case 57 -> {if(ticks<70)return;log("walk surfaces "+CityEditor.surfaces().size());shot("approach");mc.options.keyUp.setDown(true);next();}
            case 58 -> {
                check(Math.abs(mc.player.getY()+60)<.04,"step "+mc.player.position());
                if(mc.player.getX()<-.2)return;
                log("crossed lip "+mc.player.position());mc.options.keyUp.setDown(false);
                server(p->{p.setGameMode(GameType.CREATIVE);p.teleportTo(p.serverLevel(),-9,-59.96,0,-90,16);});next();
            }
            case 59 -> done();
        }
    }
    private static void move(double px,double pz){
        server(p->{
            p.setGameMode(GameType.SURVIVAL);p.teleportTo(p.serverLevel(),px,-59.98,pz,-90,2.5f);
        });
    }
    private static void signal(boolean powered){
        var f=gateAt(0).foot;
        server(p->{
            var pos=BlockPos.containing(f.x(),f.y()+.01,f.z()).west();
            var lever=Blocks.LEVER.defaultBlockState().setValue(net.minecraft.world.level.block.LeverBlock.FACE,net.minecraft.world.level.block.state.properties.AttachFace.FLOOR)
                    .setValue(net.minecraft.world.level.block.LeverBlock.POWERED,powered);
            p.serverLevel().setBlock(pos,lever,3);
        });
    }
    private static void automatic()throws Exception{
        if(ticks<32)return;
        switch(phase){
            case 40 -> {
                if(reopen){
                    check(gateAt(0).gate.mode==com.sora.splineroads.editor.BoomGate.Mode.REDSTONE&&
                          gateAt(6).gate.mode==com.sora.splineroads.editor.BoomGate.Mode.NEARBY,"saved modes");
                    check(gateAt(0).gate.open&&!gateAt(6).gate.open,"saved state");log("modes restored");done();return;
                }
                hoverGate();press("设施");press("其他设施");press("道闸");press("道闸 · 右键开关");next();
            }
            case 41 -> {shot("redstone");var pt=gatePoint();click(pt[0],pt[1],0);next();}
            case 42 -> {
                rotation=6;hoverGate();press("设施");press("其他设施");press("道闸");press("道闸 · 红石开关");
                for(int i=0;i<6;i++)press("15° ↷");next();
            }
            case 43 -> {shot("nearby");var pt=gatePoint();click(pt[0],pt[1],0);next();}
            case 44 -> {ui.onClose();signal(true);next();}
            case 45 -> {check(gateAt(0).gate.open&&!gateAt(6).gate.open,"signal on");log("lever powers A");signal(false);next();}
            case 46 -> {
                check(!gateAt(0).gate.open&&!gateAt(6).gate.open,"signal off");
                var f=gateAt(6).foot;move(f.x()-3,f.z()+1.5);next();
            }
            case 47 -> {
                check(!gateAt(0).gate.open&&gateAt(6).gate.open,"approach");
                shot("auto");log("only B raised");move(5,-9);next();
            }
            case 48 -> {
                if(ticks<50)return;check(!gateAt(6).gate.open,"exit");log("B lowered");
                var f=gateAt(6).foot;move(f.x()+3,f.z()+1.5);next();
            }
            case 49 -> {
                if(ticks<45)return;check(gateAt(6).gate.open&&!gateAt(0).gate.open,"opposite approach");
                log("default both sides");move(5,-9);next();
            }
            case 50 -> {if(ticks<55)return;signal(true);next();}
            case 51 -> done();
        }
    }
    private static String tollState(){
        var list=new ArrayList<String>();
        for(var g:com.sora.splineroads.editor.TollGates.arms(mc.level)){
            var box=g.sweep();list.add(Math.round(box.minZ*10)+"="+g.open+"/"+g.mode);
        }
        Collections.sort(list);return list.toString();
    }
    private static void tollCheck(boolean auto,int index){
        var gates=com.sora.splineroads.editor.TollGates.arms(mc.level);
        log("toll "+tollState());
        check(gates.size()==3,"arms");
        for(var g:gates){
            int lane=(int)Math.round((g.sweep().minZ+3.24)/6.2);
            check((g.mode==com.sora.splineroads.editor.BoomGate.Mode.NEARBY)==auto,"mode");
            check(g.open==(auto?lane==index:lane!=index),"lane "+lane);
        }
    }
    private static void toll()throws Exception{
        if(!acceptRoad())return;
        boolean auto=mode.startsWith("toll");
        switch(phase){
            case 40 -> {
                if(reopen){tollCheck(auto,0);done();return;}
                press("设施");press("独立收费站");
                if(auto)press("道闸 · 右键开关");
                if(mode.equals("photo"))type("收费站站名","云 川 收 费 站");
                shot("config");press("精确输入 A / B 端坐标");type("起点 X Y Z","-72 -60 0");type("终点 X Y Z","72 -60 0");press("预览");next();
            }
            case 41 -> {
                if(!ui.prepared()&&ticks<240)return;
                if(ticks<20)return;shot("preview");log(ui.message());check(ui.prepared(),"toll preview");press("建造");next();
            }
            case 42 -> {
                if(com.sora.splineroads.editor.TollGates.arms(mc.level).size()<3&&ticks<450)return;
                log(tollState());shot("built");if(mode.equals("photo")){done();return;}ui.onClose();mc.options.hideGui=true;
                if(auto)move(-7,0);
                else server(p->{
                    p.setGameMode(GameType.SURVIVAL);p.teleportTo(p.serverLevel(),.75,-59.98,-.8,-138.64f,-17);
                });
                next();
            }
            case 43 -> {
                if(ticks<55)return;
                if(auto)tollCheck(true,0);
                else{
                    shot("pick");log("pick "+com.sora.splineroads.editor.TollGates.pick(mc.player));
                    check(com.sora.splineroads.editor.TollGates.pick(mc.player)!=null,"manual target");
                    KeyMapping.click(mc.options.keyUse.getKey());
                }
                next();
            }
            case 44 -> {
                if(ticks<40)return;
                tollCheck(auto,0);shot("laneA");
                if(!auto){move(0,0);phase=47;ticks=0;return;}
                move(-7,6.2);next();
            }
            case 45 -> {if(ticks<55)return;tollCheck(true,1);shot("laneB");move(-7,0);next();}
            case 46 -> {
                if(ticks<55)return;tollCheck(true,0);
                server(p->{
                    p.setGameMode(GameType.CREATIVE);
                    p.teleportTo(p.serverLevel(),-7,-52,0,-90,2);
                    p.getAbilities().flying=true;p.onUpdateAbilities();
                });phase=54;ticks=0;
            }
            case 47 -> {
                shot("down");check(com.sora.splineroads.editor.TollGates.pick(mc.player)!=null,"down target");
                mc.options.keyUp.setDown(true);next();
            }
            case 48 -> {
                if(ticks<34)return;
                mc.options.keyUp.setDown(false);log("closed x="+mc.player.getX());
                check(mc.player.getX()>2&&mc.player.getX()<2.6,"closed collision");move(0,0);next();
            }
            case 49 -> {KeyMapping.click(mc.options.keyUse.getKey());next();}
            case 50 -> {
                if(ticks<36)return;tollCheck(false,8);shot("up");
                mc.options.keyUp.setDown(true);next();
            }
            case 51 -> {
                if(ticks<34)return;
                mc.options.keyUp.setDown(false);log("opened x="+mc.player.getX());
                check(mc.player.getX()>4,"open collision");
                server(p->p.teleportTo(p.serverLevel(),.75,-59.98,-.8,-138.64f,-17));next();
            }
            case 52 -> {KeyMapping.click(mc.options.keyUse.getKey());next();}
            case 53 -> {if(ticks<36)return;tollCheck(false,0);done();}
            case 54 -> {
                if(ticks<55)return;tollCheck(true,8);log("upper floor ignored");
                server(p->{
                    p.teleportTo(p.serverLevel(),-7,-59.98,6.2,-90,2);
                    var cart=new net.minecraft.world.entity.vehicle.Minecart(p.serverLevel(),-7,-59.98,6.2);
                    p.serverLevel().addFreshEntity(cart);check(p.startRiding(cart,true),"mounted");
                });next();
            }
            case 55 -> {
                if(ticks<50)return;tollCheck(true,1);check(mc.player.isPassenger(),"passenger");
                log("minecart passenger in B");
                server(p->{var cart=p.getVehicle();p.stopRiding();cart.discard();});move(-7,0);next();
            }
            case 56 -> {if(ticks<55)return;tollCheck(true,0);move(-7,-6.2);next();}
            case 57 -> {if(ticks<55)return;tollCheck(true,-1);shot("etc");move(-7,0);next();}
            case 58 -> {if(ticks<55)return;tollCheck(true,0);done();}
        }
    }
    private static void large()throws Exception{
        int ax=-66,az=-22;
        if(phase==43){
            if(ticks>42&&ui.busy()){press("取消施工");next();}
            return;
        }
        if(ui.busy())return;
        switch(phase){
            case 40 -> {
                ui.locateJob(new Point3(14,-60,0));ui.mouseScrolled(ui.width*.5,ui.height*.5,-9);
                press("停车场");
                if(reopen){phase=63;ticks=0;return;}
                next();
            }
            case 63 -> {
                if(ticks<140||!mc.level.hasChunkAt(new BlockPos(65,-61,20)))return;
                var layout=ParkingLayout.plan(ax,az,ax+131,az+42,new ParkingLayout.Size(5,3,6),ParkingLayout.Direction.AUTO);
                check(access().parking().get(0).spaces()==208,"saved capacity");
                server(p->verifyZone(p.serverLevel(),layout,false,ParkingFloor.Finish.ASPHALT));
                shot("finished");done();
            }
            case 41 -> {
                if(ticks<80||!mc.level.hasChunkAt(new BlockPos(65,-61,20))||!mc.level.hasChunkAt(new BlockPos(-66,-61,-22)))return;
                drag(ax,az,132,15);phase=61;ticks=0;
            }
            case 61 -> {
                if(ticks<35)return;shot("long");check(button(confirm()).active,"single side");
                drag(-36,-32,72,64);next();
            }
            case 62 -> {
                if(ticks<35)return;shot("area");check(button(confirm()).active,"area");
                drag(ax,az,132,43);phase=42;ticks=0;
            }
            case 42 -> {if(ticks<40)return;shot("pave");press("确认铺设");next();}
            case 44 -> {
                log("cancel "+ui.message());check(ui.message().contains("取消"),"cancel");
                server(p->{for(int i=ax;i<ax+132;i++)for(int j=az;j<az+43;j++)
                    check(p.serverLevel().getBlockState(new BlockPos(i,-61,j)).is(Blocks.GRASS_BLOCK),"rollback");});
                if(!button(confirm()).active){drag(ax,az,132,43);}
                next();
            }
            case 45 -> {if(ticks<40)return;press("确认铺设");next();}
            case 46 -> {
                log(ui.message());server(p->blank(p.serverLevel(),ax,az,132,43,ParkingFloor.Finish.ASPHALT));
                press("划车位");drag(ax,az,132,43);next();
            }
            case 47 -> {if(ticks<40)return;shot("preview");press("确认划线");next();}
            case 48 -> {
                log(ui.message());check(access().parking().size()==1,"large site");
                var layout=ParkingLayout.plan(ax,az,ax+131,az+42,new ParkingLayout.Size(5,3,6),ParkingLayout.Direction.AUTO);
                server(p->verifyZone(p.serverLevel(),layout,false,ParkingFloor.Finish.ASPHALT));shot("built");press("撤销");next();
            }
            case 49 -> {
                server(p->blank(p.serverLevel(),ax,az,132,43,ParkingFloor.Finish.ASPHALT));
                check(access().parking().isEmpty(),"large undo");press("重做");next();
            }
            case 50 -> {check(access().parking().size()==1,"large redo");done();}
        }
    }
    private static void precise(String a,String b){
        press("端点坐标");type("起点 X Y Z",a);type("终点 X Y Z",b);press("预览");
    }
    private static void otherOrder()throws Exception{
        if(!acceptRoad())return;
        switch(phase){
            case 40 -> {press("‹");press("绘制");precise("-30 -60 0","-3 -60 0");next();}
            case 41,46,49 -> {
                if(!ui.prepared()&&ticks<100)return;
                check(ui.prepared(),"ready");press("建造");next();
            }
            case 42 -> {
                if(ticks<75)return;
                check(!CityEditor.surfaces().isEmpty(),"missing road");
                press("›");press("停车场");drag(-3,-15,28,32);next();
            }
            case 43 -> {shot("after-road");press("确认铺设");next();}
            case 44 -> {
                check(ui.message().startsWith("已铺设"),"road first");press("划车位");drag(3,-11,16,23);next();
            }
            case 45 -> {
                if(ticks<45)return;press("确认划线");phase=51;ticks=0;
            }
            case 51 -> {
                check(access().parking().get(0).entrances().size()==2,"road first access");
                press("‹");press("绘制");precise("38 -60 -31","13 -60 -15");phase=46;ticks=0;
            }
            case 47 -> {
                if(ticks<80)return;
                check(access().parking().get(0).entrances().size()==4,"diagonal access "+access());
                ui.locateJob(new Point3(9,-60,-6));ui.mouseScrolled(ui.width*.5,ui.height*.5,-2);next();
            }
            case 48 -> {if(ticks<55)return;shot("angle");precise("13 -54 17","13 -54 48");next();}
            case 50 -> {
                if(ticks<75)return;
                check(access().parking().get(0).entrances().size()==4,"height rejected");
                log("road first, skew entry and grade separation");done();
            }
        }
    }
    private static void submitRemote(int x,int width){
        var msg=com.sora.splineroads.editor.EditorNetwork.message("parkingArea");
        msg.putInt("X0",x);msg.putInt("Z0",0);msg.putInt("X1",x+width-1);msg.putInt("Z1",31);
        msg.putInt("Y",-61);msg.putBoolean("Remote",true);msg.putString("Op","pave");
        msg.putString("Material",ParkingFloor.Finish.ASPHALT.id());ui.submitParking(msg);
    }
    private static void remote(){
        switch(phase){
            case 40 -> {
                if(reopen){
                    if(ticks<140)return;
                    server(p->{
                        var level=p.serverLevel();blank(level,512,0,32,32,ParkingFloor.Finish.ASPHALT);
                        for(int a=560;a<688;a++)for(int b=0;b<32;b++)
                            check(level.getBlockState(new BlockPos(a,-61,b)).is(Blocks.GRASS_BLOCK),"partial after restart");
                    });
                    log("kept completed pad and recovered interrupted pad");done();return;
                }
                server(p->check(!p.serverLevel().hasChunkAt(new BlockPos(512,-61,0)),"remote already loaded"));
                press("停车场");submitRemote(512,32);next();
            }
            case 41 -> {
                if(ui.busy())return;
                log(ui.message());server(p->blank(p.serverLevel(),512,0,32,32,ParkingFloor.Finish.ASPHALT));
                press("铺设地面");submitRemote(560,128);next();
            }
            case 42 -> {
                check(ui.busy(),"no mid-job checkpoint");
                if(!ui.message().contains("正在施工")||ui.message().contains(" 0/"))return;
                log("stop at "+ui.message());done();
            }
        }
    }
    // Use copies of the same clean probe save and the same assembled toll plaza, on either build.
    private static final List<Long> frames=new ArrayList<>(),clientTicks=new ArrayList<>();
    private static final List<Long> serverTicks=Collections.synchronizedList(new ArrayList<>());
    private static volatile boolean measuring;
    private static long began,lastFrame,lastInput,serverStart;
    private static int moves,round,observed;
    private static double[] projected;
    private static String action;
    private static void beginSample(String name){
        action=name;frames.clear();clientTicks.clear();serverTicks.clear();moves=0;observed=0;projected=null;
        began=lastFrame=lastInput=System.nanoTime();measuring=true;
    }
    private static String stats(List<Long> times){
        var a=times.stream().sorted().toList();
        if(a.isEmpty())return "n=0";
        return String.format(Locale.ROOT,"%d/%.2f/%.2f/%.2f",a.size(),a.get((a.size()-1)/2)/1e6,
            a.get((int)Math.ceil(.95*a.size())-1)/1e6,a.get(a.size()-1)/1e6);
    }
    private static void finishSample(){
        measuring=false;
        double wall=(System.nanoTime()-began)/1e6;
        log(String.format(Locale.ROOT,"MEASURE %d %s %.1f frames=%s input=%s server=%s moves=%d observed=%d",
                round,action,wall,stats(frames),stats(clientTicks),stats(List.copyOf(serverTicks)),moves,observed));
    }
    @SubscribeEvent public static void frames(TickEvent.RenderTickEvent e){
        if(measuring&&e.phase==TickEvent.Phase.END){
            long now=System.nanoTime();frames.add(now-lastFrame);lastFrame=now;
            if(!mode.startsWith("probe"))return;
            var current=ui.project(new Point3(30,-60,0));
            if(projected!=null&&Math.hypot(current[0]-projected[0],current[1]-projected[1])>.001)observed++;
            projected=current;
        }
    }
    @SubscribeEvent public static void serverTime(TickEvent.ServerTickEvent e){
        if(e.phase==TickEvent.Phase.START)serverStart=System.nanoTime();
        else if(measuring&&serverStart>=began)serverTicks.add(System.nanoTime()-serverStart);
    }
    private static void probe()throws Exception{
        int width=round<3?30:132,depth=round<3?34:43,ax=-width/2,az=-((depth+1)/2);
        double px=ui.width*.5,py=ui.height*.5;
        if(measuring){
            long now=System.nanoTime();clientTicks.add(now-lastInput);lastInput=now;
            if(ui.busy()){
                if(moves==0)check(ui.mouseClicked(px,py,2),"start orbit");
                double dx=(moves&1)==0?1:-1;
                check(ui.mouseDragged(px+dx,py,2,dx,0),"move");
                moves++;
                return;
            }
            if(moves>0){
                if((moves&1)==1)ui.mouseDragged(px,py,2,-1,0);
                ui.mouseReleased(px,py,2);
            }
        }
        if(ui.busy())return;
        switch(phase){
            case 40 -> {
                if(ticks<100||!mc.level.hasChunkAt(new BlockPos(65,-61,20))||!mc.level.hasChunkAt(new BlockPos(-66,-61,-22)))return;
                if(!reopen){done();return;}
                press("标线");next();
            }
            case 41,42,43 -> {
                if(ticks<10)return;
                String label=List.of("标线","停车场","植树").get(phase-41);
                check(((EditorStyle.Control)button(label)).selected,label);
                shot("panel"+phase);press(phase==42?"植树":"停车场");next();
                if(phase==44){ui.locateJob(new Point3(14,-60,0));ui.mouseScrolled(px,py,-9);press("停车场");}
            }
            case 44 -> {
                if(ticks<30)return;
                press("铺设地面");beginSample("pave-preview");drag(ax,az,width,depth);next();
            }
            case 45,47 -> {
                if(!button(confirm()).active)return;
                finishSample();beginSample(phase==45?"pave":"mark");press(confirm());next();
            }
            case 46 -> {
                finishSample();check(ui.message().startsWith("已铺设"),"paving");
                press("划车位");beginSample("mark-preview");drag(ax,az,width,depth);next();
            }
            case 48 -> {
                finishSample();check(ui.message().startsWith("已划车位"),"marking");
                check(moves>0,"no camera motion");press("撤销");next();
            }
            case 49 -> {if(ticks<10)return;press("撤销");next();}
            case 50 -> {if(ticks<15)return;if(++round==6)done();else {phase=44;ticks=0;}}
        }
    }
    // All views are player feet and Minecraft yaw/pitch. A standing eye adds 1.62 m.
    private record TollView(String name,double x,double y,double z,float yaw,float pitch){}
    private static final List<TollView> TOLL_VIEWS=List.of(
        new TollView("front",-20,-56,0,-90,-1),
        new TollView("angle",-15,-54,7,-118,4),
        new TollView("portal",-12,-54.3,-1.6,-111,0),
        new TollView("beam",-8.4,-55.05,13.2,-142,-4),
        new TollView("nose",-14.7,-56,-3.1,-90,39),
        new TollView("exit",15,-55.1,6.6,133,39),
        new TollView("boards",-15.6,-54.45,-2.9,-87,-2),
        new TollView("lamp",-8.25,-60.16,-3.08,-90,6),
        new TollView("side",-6.76,-60.34,-1.75,-145,6));
    private static final List<TollView> TREE_VIEWS=List.of(
        new TollView("avenue",-41,-55.5,0,-90,5),
        new TollView("oak",-34,-57.25,-1,-106,-7),
        new TollView("birch",-34,-57.25,1,-74,-7),
        new TollView("alley",-41,-55.5,36,-90,5),
        new TollView("spruce",-34,-57.25,35,-106,-7),
        new TollView("cherry",-34,-57.25,37,-74,-7));
    private static void plantStreet(boolean second)throws Exception{
        var original=StandardSections.ALL.stream().map(StandardSections.Preset::section)
            .filter(p->p.id().equals("o2_yellow_walk")).findFirst().orElseThrow();
        var bands=original.bands().stream().map(b->{
            if(b.kind()!=CrossSection.Kind.WALK)return b;
            var tree=b.id().startsWith("left")?(second?CrossSection.Planting.SPRUCE:CrossSection.Planting.OAK)
                :(second?CrossSection.Planting.CHERRY:CrossSection.Planting.BIRCH);
            return new CrossSection.Band(b.id(),b.kind(),b.direction(),b.width(),b.height(),b.material(),tree,9,false);
        }).toList();
        var name=second?"AvenueB":"AvenueA";
        var entry=RoadLibrary.save(name,new CrossSection(name,1,bands));
        press("预设");press(name+" v"+entry.profile().version());
        check(ui.draftProfile().bands().equals(bands),"preset");
        precise(second?"-40 -60 36":"-40 -60 0",second?"40 -60 36":"40 -60 0");
    }
    private static void streets()throws Exception{
        if(phase>44){shoot(TREE_VIEWS,44);return;}
        if((phase==40&&ticks<16)||!acceptRoad())return;
        if(phase==40){press("‹");press("绘制");plantStreet(false);next();}
        else if(phase==41||phase==43){
            if(!ui.prepared()&&ticks<220)return;
            check(ui.prepared(),"preview");shot("preview"+phase);press("建造");next();
        }else if(phase==42||phase==44){
            if(ticks<50)return;
            if(phase==42){press("绘制");plantStreet(true);next();return;}
            check(CityEditor.surfaces().size()>=2,"street build");
            log("built "+CityEditor.surfaces().size()+" street sections");shoot(TREE_VIEWS,44);
        }
    }
    private static void photo()throws Exception{
        if(!reopen){toll();return;}
        if(phase==70){
            if(ticks<38)return;
            if(ticks==38)mc.options.keyLeft.setDown(true);
            if(ticks>=38&&ticks<64)mc.player.turn(8,0);
            if((ticks-38)%5==0){
                log("sweep x="+mc.player.getX()+" z="+mc.player.getZ()+" yaw="+mc.player.getYRot());
                shot("pan"+((ticks-38)/5));
            }
            if(ticks>=63){
                mc.options.keyLeft.setDown(false);
                check(mc.player.getZ()<1&&mc.player.getYRot()>-102,"motion and view change");
                done();
            }
            return;
        }
        shoot(TOLL_VIEWS,40);
    }
    private static void shoot(List<TollView> views,int start)throws Exception{
        if(phase==start){
            ui.onClose();mc.options.hideGui=true;
            server(p->{
                p.setGameMode(GameType.SPECTATOR);
                p.serverLevel().setDayTime(5800);
                p.serverLevel().getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,p.server);
            });
        }else{
            if(ticks<(phase==start+1?100:36))return;
            var last=views.get(phase-start-1);
            check(Math.abs(mc.player.getX()-last.x)<.01&&Math.abs(mc.player.getZ()-last.z)<.01,"camera");
            log(last+" eye="+mc.player.getEyeY());shot(last.name);
            if(phase==start+views.size()){
                if(views==TOLL_VIEWS){
                    server(p->{p.serverLevel().setDayTime(5800);p.teleportTo(p.serverLevel(),-15,-54.25,2.3,-124,0);});
                    phase=70;ticks=0;
                }else done();
                return;
            }
        }
        var cam=views.get(phase-start);
        if(cam.name.equals("lamp"))server(p->p.serverLevel().setDayTime(18000));
        server(p->p.teleportTo(p.serverLevel(),cam.x,cam.y,cam.z,cam.yaw,cam.pitch));next();
    }
    private static List<TollFurniture.Gate> tollFrames;
    private static int probeLane;
    private static Point3 travel(TollFurniture.Gate lane){return new Point3(lane.axis().z(),0,-lane.axis().x());}
    private static Point3 gateCenter(TollFurniture.Gate lane){return lane.pivot().add(lane.axis().mul(.6+lane.width()/2));}
    private static void laneView(TollFurniture.Gate lane,double distance,double offset,double y,float yaw,float pitch,boolean fly){
        var dir=travel(lane);
        var pos=gateCenter(lane).add(dir.mul(distance)).add(lane.axis().mul(offset));
        var heading=(float)Math.toDegrees(Math.atan2(-dir.x(),dir.z()))+yaw;
        server(p->{
            p.setGameMode(fly?GameType.SPECTATOR:GameType.SURVIVAL);
            p.teleportTo(p.serverLevel(),pos.x(),y,pos.z(),heading,pitch);
        });
    }
    private static void openLane(int index){
        var arms=com.sora.splineroads.editor.TollGates.arms(mc.level);
        check(arms.size()==6,"lost arm");
        int count=0;
        for(var g:arms){
            if(!g.open)continue;
            count++;
            check(index>=0,"trigger from downstream");
            var c=gateCenter(tollFrames.get(index));var box=g.sweep();
            check(Math.hypot(c.x()-box.getCenter().x,c.z()-box.getCenter().z)<.5,"adjacent lane");
        }
        check(count==(index<0?0:1),"unexpected arm count "+count);
        log("open "+(index<0?"none":tollFrames.get(index).lane())+" "+tollState());
    }
    private static void oriented()throws Exception{
        if(phase<43&&!acceptRoad())return;
        if(ticks<16)return;
        switch(phase){
            case 40 -> {
                press("设施");press("独立收费站");press("通行 · 单向 A → B");press("通行 · 单向 B → A");
                press("道闸 · 右键开关");type("收费站站名","东山高速 East Gate 18");shot("config");
                press("精确输入 A / B 端坐标");type("起点 X Y Z","-192 -60 -144");type("终点 X Y Z","192 -60 144");press("预览");next();
            }
            case 41 -> {
                if(!ui.prepared()&&ticks<250)return;
                check(ui.prepared(),"two-way preview");shot("preview");press("建造");next();
            }
            case 42 -> {
                if(com.sora.splineroads.editor.TollGates.arms(mc.level).size()<6&&ticks<900)return;
                tollFrames=CityEditor.surfaces().stream().flatMap(s->TollFurniture.gates(s.segment()).stream())
                    .sorted(java.util.Comparator.comparing(TollFurniture.Gate::lane)).toList();
                if(tollFrames.size()!=6&&ticks<900)return;
                check(tollFrames.size()==6,"six lanes "+tollFrames);log("tollFrames "+tollFrames);
                ui.onClose();mc.options.hideGui=true;
                laneView(tollFrames.get(1),-24,0,-57,0,-6,true);next();
            }
            case 43 -> {if(ticks<65)return;shot("long");laneView(tollFrames.get(1),-21,9,-55,-26,0,true);next();}
            case 44 -> {if(ticks<48)return;shot("slant");laneView(tollFrames.get(4),-16,0,-55,0,30,true);next();}
            case 45 -> {if(ticks<40)return;shot("reverse");laneView(tollFrames.get(0),4,0,-59.98,180,1,false);next();}
            case 46 -> {
                if(ticks<60)return;openLane(-1);
                laneView(tollFrames.get(probeLane),1.2,0,-59.98,180,3,false);next();
            }
            case 47 -> {
                if(ticks<42)return;openLane(-1);if(probeLane==0)shot("wrong");
                laneView(tollFrames.get(probeLane),-5,0,-59.98,0,1,false);next();
            }
            case 48 -> {
                if(ticks<54)return;openLane(probeLane);
                if(probeLane==0||probeLane==4){shot("lane"+probeLane);mc.options.keyUp.setDown(true);next();}
                else {phase=50;ticks=0;}
            }
            case 49 -> {
                var lane=tollFrames.get(probeLane);var d=travel(lane);var c=gateCenter(lane);
                var f=(mc.player.getX()-c.x())*d.x()+(mc.player.getZ()-c.z())*d.z();
                if(Math.abs(f)<.60)check(com.sora.splineroads.editor.TollGates.arms(mc.level).stream().anyMatch(a->a.open),"closed in transit");
                if(f<2&&ticks<60)return;
                mc.options.keyUp.setDown(false);check(f>1.5,"could not walk through");log("walked beyond "+lane.lane()+" by "+f);next();
            }
            case 50 -> {
                if(++probeLane>=tollFrames.size()){laneView(tollFrames.get(5),4,0,-59.98,180,1,false);next();}
                else{laneView(tollFrames.get(probeLane),4,0,-59.98,180,1,false);phase=46;ticks=0;}
            }
            case 51 -> {
                if(ticks<60)return;openLane(-1);
                mc.options.keyUp.setDown(true);next();
            }
            case 52 -> {
                if(ticks<38)return;
                mc.options.keyUp.setDown(false);openLane(-1);
                var lane=tollFrames.get(5);var d=travel(lane);var c=gateCenter(lane);
                double distance=(mc.player.getX()-c.x())*d.x()+(mc.player.getZ()-c.z())*d.z();
                check(distance>0&&distance<1.1,"reverse walk crossed or missed the barrier");
                log("reverse walk blocked downstream at "+distance);shot("downstream");done();
            }
        }
    }
    private static void shared()throws Exception{
        if(ticks<16||!acceptRoad())return;
        switch(phase){
            case 40 -> {
                press("‹");press("横截面");press("删除");press("反向 ←");press("↔");
                press("→");press("删除");press("·");press("删除");
                var p=ui.draftProfile();check(p.bands().size()==1&&p.bands().get(0).direction()==CrossSection.Flow.BOTH,"shared");
                log("shared lighting "+p.lighting());shot("band");press("返回");
                ui.locateJob(new Point3(0,-60,0));precise("-27 -60 -7","27 -60 7");next();
            }
            case 41 -> {
                if(!ui.prepared()&&ticks<180)return;
                check(ui.prepared(),"shared preview");shot("preview");press("建造");next();
            }
            case 42 -> {
                if(ticks<90)return;
                var segments=CityEditor.surfaces();check(!segments.isEmpty(),"missing shared lane");
                int lamps=segments.stream().mapToInt(s->s.segment().edge().streetLights().size()).sum();
                log("shared lamps "+lamps);check(lamps==0,"shared lights");shot("built");
                ui.onClose();mc.options.hideGui=true;server(p->{p.setGameMode(GameType.SPECTATOR);p.teleportTo(p.serverLevel(),-27,-48,-17,-51,24);});next();
            }
            case 43 -> {if(ticks<50)return;shot("street");done();}
        }
    }
    private static void directional()throws Exception{
        if(ticks<45)return;
        var a=com.sora.splineroads.editor.BoomGate.Travel.POSITIVE;
        var b=com.sora.splineroads.editor.BoomGate.Travel.NEGATIVE;
        switch(phase){
            case 40 -> {
                if(reopen){
                    check(gateAt(0).gate.travel==a&&gateAt(6).gate.travel==b,"travel restored");
                    hoverGate();press("‹");press("选择");phase=51;ticks=0;return;
                }
                hoverGate();press("设施");press("其他设施");press("道闸");press("道闸 · 右键开关");
                press("道闸 · 红石开关");press("双向");next();
            }
            case 41 -> {shot("A");var pt=gatePoint();click(pt[0],pt[1],0);next();}
            case 42 -> {
                check(gateAt(0).gate.travel==a,"A config");
                rotation=6;hoverGate();press("设施");press("其他设施");press("道闸");press("单向 A");
                for(int i=0;i<6;i++)press("15° ↷");next();
            }
            case 43 -> {shot("B");var pt=gatePoint();click(pt[0],pt[1],0);next();}
            case 44 -> {check(gateAt(6).gate.travel==b,"B config");ui.onClose();next();}
            case 45 -> {var f=gateAt(0).foot;move(f.x()+1.5,f.z()+3);next();}
            case 46 -> {check(!gateAt(0).gate.open,"A exit wrongly triggered");var f=gateAt(0).foot;move(f.x()+1.5,f.z()-3);next();}
            case 47 -> {check(gateAt(0).gate.open&&!gateAt(6).gate.open,"A entry");var f=gateAt(6).foot;move(f.x()+3,f.z()+1.5);next();}
            case 48 -> {check(!gateAt(0).gate.open&&!gateAt(6).gate.open,"B exit wrongly triggered");var f=gateAt(6).foot;move(f.x()-3,f.z()+1.5);next();}
            case 49 -> {check(gateAt(6).gate.open&&!gateAt(0).gate.open,"B entry");move(-15,-17);next();}
            case 50 -> {check(!gateAt(6).gate.open,"B lowered");log("sides and rotated gates verified");done();}
            case 51 -> {
                var q=ui.project(gateAt(0).foot.add(new Point3(0,.75,0)));
                click(q[0],q[1],0);next();
            }
            case 52 -> {shot("selected-A");press("单向 A");next();}
            case 53 -> {check(gateAt(0).gate.travel==b,"edit gate side");shot("selected-B");press("单向 B");next();}
            case 54 -> {check(gateAt(0).gate.travel.sign==0,"edit two-way");press("双向");next();}
            case 55 -> {
                check(gateAt(0).gate.travel==a&&gateAt(6).gate.travel==b,"independent settings");
                log("existing gate direction edited");ui.onClose();phase=45;ticks=0;
            }
        }
    }
    private static void dismantle()throws Exception{
        if(ticks<24||ui.busy())return;
        if(phase<44&&!reopen){road();return;}
        if(!reopen&&phase>=44&&phase<=51){
            if(phase==51){
                if(access().lanes().isEmpty()&&ticks<150)return;
                reviewAccess();press("›");press("停车场");
                server(p->ParkingChecks.laterEdits(p));
                next();return;
            }
            road();return;
        }
        switch(phase){
            case 40 -> {
                check(access().parking().isEmpty()&&!access().lanes().isEmpty(),"saved removal");
                server(p->ParkingChecks.checkRemoval(p,true));press("撤销");phase=55;ticks=0;
            }
            case 52 -> {
                press("移除铺面");var xy=ui.project(new Point3(3,-60,2));click(xy[0],xy[1],0);
                check(button("确认移除").active,"selection");next();
            }
            case 53 -> {shot("selected");press("确认移除");next();}
            case 54 -> {
                log(ui.message());check(access().parking().isEmpty()&&!access().lanes().isEmpty(),"remove parking, keep road");
                server(p->ParkingChecks.checkRemoval(p,true));shot("after");press("撤销");next();
            }
            case 55 -> {
                reviewAccess();server(p->ParkingChecks.checkRemoval(p,false));press("重做");next();
            }
            case 56 -> {
                check(access().parking().isEmpty()&&!access().lanes().isEmpty(),"redo removal");
                server(p->ParkingChecks.checkRemoval(p,true));done();
            }
        }
    }
    private static volatile String currentJob="";
    private static void interchange()throws Exception{
        if(ticks%100==0)log("progress "+phase+" "+ui.message()+" "+currentJob+" roads="+CityEditor.surfaces().size());
        switch(phase){
            case 40 -> {
                if(ticks<50)return;
                ui.locateJob(new Point3(0,-60,0));ui.mouseScrolled(ui.width*.5,ui.height*.5,-7);
                press("‹");press("自动立交");press("A · 既有主路");next();
            }
            case 41 -> {
                if(ticks<30)return;
                beginSample("interchange-preview");
                click(ui.width*.5,ui.height*.5,0);next();
            }
            case 42 -> {
                if(ui.busy()||!button("确认建造").active)return;
                finishSample();log("ready "+ui.message()+" pieces="+ui.interchangePreview.size());
                shot("ready");beginSample("interchange-build");press("确认建造");next();
            }
            case 43 -> {
                if(ticks%5==0){
                    var id=mc.player.getUUID();var srv=mc.getSingleplayerServer();
                    srv.execute(()->currentJob=ParkingChecks.state(srv.getPlayerList().getPlayer(id)));
                }
                if(!currentJob.startsWith("DONE"))return;
                finishSample();log(currentJob);next();
            }
            case 44 -> {
                if(ticks<65)return;check(!access().lanes().isEmpty(),"empty interchange");
                shot("complete");done();
            }
        }
    }
    private static void contacts(){
        var boxes=new ArrayList<net.minecraft.world.phys.AABB>();
        for(var s:CityEditor.surfaces()){
            var path=s.ribbon();
            for(int i=1;i<=4;i++){
                var p=path.station(path.length()*i/5).center();
                boxes.add(new net.minecraft.world.phys.AABB(p.x()-.30,p.y()-.25,p.z()-.30,p.x()+.30,p.y()+1.80,p.z()+.30));
            }
        }
        check(!boxes.isEmpty(),"no collision probes");
        var costs=new ArrayList<Long>();
        int hits=0;
        for(int n=-5;n<24;n++){
            long start=System.nanoTime();
            for(var box:boxes)for(var shape:com.sora.splineroads.editor.ContinuousCollision.blockShapes(List.of(),mc.level,box,mc.player))
                if(!shape.isEmpty())hits++;
            if(n>=0)costs.add(System.nanoTime()-start);
        }
        log("contacts boxes="+boxes.size()+" hits="+hits+" ms/batch="+stats(costs));
        check(hits>0,"empty contacts");
    }
    private static void profile()throws Exception{
        switch(phase){
            case 40 -> {
                if(ticks<25)return;
                ui.onClose();mc.options.hideGui=true;
                server(p->{p.setGameMode(GameType.SPECTATOR);p.teleportTo(p.serverLevel(),-32,-26,-24,-53,38);});
                next();
            }
            case 41 -> {
                if(ticks<140||CityEditor.surfaces().isEmpty())return;
                contacts();next();
            }
            case 42 -> {if(ticks<30)return;beginSample("still");next();}
            case 43 -> {
                if(ticks<140)return;finishSample();shot("still");
                server(p->p.teleportTo(p.serverLevel(),-300,-34,0,-90,21));next();
            }
            case 44 -> {if(ticks<100)return;beginSample("move");next();}
            case 45 -> {
                if(ticks%2==0){
                    var id=mc.player.getUUID();var srv=mc.getSingleplayerServer();int x=-300+ticks*2;
                    srv.execute(()->{var p=srv.getPlayerList().getPlayer(id);p.teleportTo(p.serverLevel(),x,-34,0,-90,21);});
                }
                if(ticks<300)return;
                finishSample();log("crossing x="+mc.player.getX());check(mc.player.getX()>220,"flight");shot("moved");done();
            }
        }
    }
    private static void acceptance()throws Exception{
        if(mode.startsWith("junction")){interchange();return;}
        if(mode.startsWith("profile")){profile();return;}
        if(mode.startsWith("direction")){if(!ui.busy())directional();return;}
        if(mode.startsWith("dismantle")){dismantle();return;}
        if(mode.startsWith("probe")){probe();return;}
        if(mode.startsWith("photo")){photo();return;}
        if(mode.startsWith("avenue")){streets();return;}
        if(mode.equals("oriented")){oriented();return;}
        if(mode.equals("shared")){shared();return;}
        if(ticks<16)return;
        if(mode.startsWith("large")){large();return;}
        if(mode.startsWith("remote")){remote();return;}
        if(ui.busy())return;
        if(mode.startsWith("reverse")){otherOrder();return;}
        if(mode.startsWith("access")){road();return;}
        if(mode.startsWith("auto")){automatic();return;}
        if(mode.startsWith("toll")||mode.startsWith("manual")){toll();return;}
        if(mode.equals("light"))switch(phase){
            case 40 -> {
                hoverGate();press("设施");press("其他设施");press("自定义");press("灯架");next();
            }
            case 41 -> {var pt=gatePoint();click(pt[0],pt[1],0);next();}
            case 42 -> {
                var lamp=StreetDecorStore.client(mc.level).objects().stream().filter(v->v.model!=null).findFirst().orElseThrow();
                log("light "+lamp.foot);
                check(lamp.model.cubes.stream().filter(v->v.light()).count()==1,"light");
                ui.onClose();mc.options.hideGui=true;
                server(p->{
                    p.teleportTo(p.serverLevel(),lamp.foot.x()+1.55,lamp.foot.y(),lamp.foot.z()-2.05,30,17);
                    p.serverLevel().getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,p.getServer());
                    p.serverLevel().setDayTime(14500);
                });next();
            }
            case 43 -> {if(ticks<45)return;shot("lamp");done();}
        }
    }
    private static void extra()throws Exception{
        if(extraRun){acceptance();return;}
        if(gateTest){gate();return;}
        if(ui.busy()||ticks<14)return;
        if(legacy){
            switch(phase){
                case 40 -> {
                    oldLot=snapshot(mc.level);
                    check(oldLot.stream().filter(s->s.contains("parking_stripe")).count()==392,"16.3 stripes");
                    press("划车位");drag(w,d);check(!button(confirm()).active,"legacy overwrite");
                    press("清空区域");press("撤销");next();
                }
                case 41 -> {
                    check(ui.message().equals("已撤销停车场")&&snapshot(mc.level).equals(original),"legacy undo");
                    press("重做");next();
                }
                case 42 -> {
                    check(ui.message().equals("已重做停车场")&&snapshot(mc.level).equals(oldLot),"legacy redo");
                    log("16.3 lot intact, old history undo and redo exact");done();
                }
            }
            return;
        }
        switch(phase){
            case 40 -> {
                if(reopen){
                    firstZones(true);
                    check(access().parking().size()==1&&access().parking().get(0).spaces()==18,"saved parking index");
                    log("18 existing spaces in "+access().parking().get(0).id());
                    press("划车位");shot("loaded");
                    phase=50;ticks=0;return;
                }
                press("青混凝土");drag(w,d);next();
            }
            case 41 -> {shot("paving");press("确认铺设");next();}
            case 42 -> {
                blank(mc.level,x,z,w,d,custom);log("1320 custom tiles without markings");
                press("划车位");press("东西");drag(-19,-12,17,18);next();
            }
            case 43 -> {
                shot("off");check(button("已关闭").active,"not off by default");
                press("确认划线");next();
            }
            case 44 -> {
                check(ui.message().contains("10 个车位"),"first zone");
                firstZones(false);beforeSecond=snapshot(mc.level);
                drag(-3,-12,18,18);check(!button(confirm()).active,"one-column overlap");
                next();
            }
            case 45 -> {
                shot("overlap");drag(6,-12,18,18);check(!button(confirm()).active,"one-column outside");
                check(beforeSecond.equals(snapshot(mc.level)),"partial edit");next();
            }
            case 46 -> {
                shot("outside");press("南北");enter("车位长度","6");enter("车位宽度","4");enter("车道宽度","4");
                press("已关闭");press("已开启");press("已关闭");
                drag(4,-12,18,18);next();
            }
            case 47 -> {if(!readyToConfirm())return;shot("on");press("确认划线");next();}
            case 48 -> {
                check(ui.message().contains("8 个车位"),"second zone");
                if(ticks<34)return;
                firstZones(true);shot("both");press("撤销");next();
            }
            case 49 -> {
                check(ui.message().equals("已撤销停车区")&&beforeSecond.equals(snapshot(mc.level)),"second undo");
                firstZones(false);shot("undo");press("重做");phase=53;ticks=0;
            }
            case 50 -> {
                press("东西");enter("车位长度","2");enter("车道宽度","2");
                drag(-19,8,17,6);phase=70;ticks=0;
            }
            case 70 -> {
                if(!readyToConfirm())return;
                press("确认划线");phase=51;ticks=0;
            }
            case 51 -> {
                check(ui.message().contains("5 个车位"),"additional zone");
                firstZones(true);
                verifyZone(mc.level,ParkingLayout.plan(-19,8,-3,13,new ParkingLayout.Size(2,3,2),ParkingLayout.Direction.X),false,custom);
                shot("third");press("撤销");next();
            }
            case 52 -> {
                firstZones(true);blank(mc.level,-19,8,17,6,custom);
                check(access().parking().get(0).spaces()==18,"independent capacity update");
                log("new zone after reload, removed independently");press("重做");next();
            }
            case 53 -> {
                firstZones(true);
                ui.onClose();mc.options.hideGui=true;
                server(p->p.teleportTo(p.serverLevel(),7.9,y+1.02,-8.3,76,31));next();
            }
            case 54 -> {
                shot("close");
                server(p->{
                    p.setGameMode(GameType.SPECTATOR);
                    p.teleportTo(p.serverLevel(),1,y+24,1,180,90);
                });
                next();
            }
            case 55 -> {
                shot("overview");server(p->p.teleportTo(p.serverLevel(),9,y+18,19,158,45));next();
            }
            case 56 -> {
                shot("overall");
                server(p->{p.teleportTo(p.serverLevel(),x+.5,y+1,z+.5,180,0);p.setGameMode(GameType.CREATIVE);});
                next();
            }
            case 57 -> done();
        }
    }
    private static void done(){
        if(mc.screen!=null)ui.onClose();
        mc.options.hideGui=false;log("PASS");phase=-1;mc.stop();
    }
    private static int rotation;
    private static StreetDecor gateAt(int r){
        return StreetDecorStore.client(mc.level).objects().stream().filter(o->o.gate!=null&&o.rotation==r).findFirst().orElseThrow();
    }
    private static double[] gatePoint(){
        return ui.project(rotation==0?new Point3(-2,-60,-1):new Point3(14,-60,3));
    }
    private static void hoverGate(){
        ui.locateJob(rotation==0?new Point3(-2,-60,-1):new Point3(14,-60,3));
        GLFW.glfwSetCursorPos(mc.getWindow().getWindow(),ui.width*.5,ui.height*.5);
        ui.mouseMoved(ui.width*.5,ui.height*.5);
    }
    private static void stand(double x,double z,float yaw,float pitch){
        var g=gateAt(rotation);
        server(p->{
            p.setGameMode(GameType.SURVIVAL);
            p.teleportTo(p.serverLevel(),g.foot.x()+(rotation==0?x:-z),g.foot.y(),g.foot.z()+(rotation==0?z:x),rotation*15+yaw,pitch);
        });
    }
    private static void useGate(){
        var target=StreetDecorInteraction.target(mc.player);
        check(target!=null&&target.item().rotation==rotation&&!mc.player.isCreative(),"right-click target "+target);
        KeyMapping.click(mc.options.keyUse.getKey());
        log("survival right-click "+rotation*15+" degrees");
    }
    private static void walkGate(boolean open){
        mc.options.keyUp.setDown(false);
        var g=gateAt(rotation);
        double pos=rotation==0?mc.player.getZ()-g.foot.z():g.foot.x()-mc.player.getX();
        log("walk "+rotation*15+" degrees, open="+open+", position="+pos);
        check(open?pos>.6:pos<-.55&&pos>-.8,"gate collision");
    }
    private static void gate()throws Exception{
        if(ui.busy()||ticks<12)return;
        switch(phase){
            case 40 -> {
                if(reopen){
                    check(gateAt(0).gate.open&&!gateAt(6).gate.open,"saved state");
                    log("open and closed states restored");
                    press("设施");press("其他设施");press("移除设施");phase=60;ticks=0;return;
                }
                drag(-8,-7,15,13);phase=70;ticks=0;
            }
            case 70 -> {
                if(!readyToConfirm())return;
                press("确认铺设");phase=41;ticks=0;
            }
            case 41 -> {
                hoverGate();press("设施");press("其他设施");press("道闸");next();
            }
            case 42 -> {
                shot("menu-"+rotation);var pt=gatePoint();click(pt[0],pt[1],0);next();
            }
            case 43 -> {
                check(ui.message().equals("已放置道闸"),"placement");
                log("placed at "+gateAt(rotation).foot+" rotation="+rotation*15);
                if(rotation==0){
                    rotation=6;hoverGate();press("设施");press("其他设施");press("道闸");for(int i=0;i<6;i++)press("15° ↷");phase=42;ticks=0;return;
                }
                rotation=0;ui.onClose();mc.options.hideGui=true;
                stand(3.1,-4.8,13,-12);next();
            }
            case 44 -> {
                if(ticks<26)return;shot("closed-"+rotation);stand(2,-2,0,0);next();
            }
            case 45 -> {mc.options.keyUp.setDown(true);next();}
            case 46 -> {
                if(ticks<21)return;
                walkGate(false);stand(0,-2.6,0,15);next();
            }
            case 47 -> {useGate();next();}
            case 48 -> {
                var g=gateAt(rotation);
                check(g.gate.open,"open failed");
                if(g.gate.moving(mc.level.getGameTime())){
                    if(ticks==12){log("observed intermediate arm angle");shot("moving-"+rotation);}
                    return;
                }
                stand(3.1,-4.8,13,-12);next();
            }
            case 49 -> {
                if(ticks<26)return;shot("open-"+rotation);stand(2,-2,0,0);next();
            }
            case 50 -> {mc.options.keyUp.setDown(true);next();}
            case 51 -> {
                if(ticks<21)return;
                walkGate(true);stand(0,-2.6,0,15);next();
            }
            case 52 -> {useGate();next();}
            case 53 -> {
                var g=gateAt(rotation);
                if(g.gate.moving(mc.level.getGameTime()))return;
                check(!g.gate.open,"close failed");
                if(rotation==0)rotation=6;
                else {rotation=0;stand(0,-2.6,0,15);phase=54;ticks=0;return;}
                stand(3.1,-4.8,13,-12);phase=44;ticks=0;
            }
            case 54 -> {useGate();next();}
            case 55 -> {
                if(ticks<30)return;
                check(gateAt(0).gate.open&&!gateAt(6).gate.open,"state before saving");
                done();
            }
            case 60 -> {
                var g=gateAt(rotation);
                var pt=ui.project(g.foot.add(new Point3(0,.8,0)));click(pt[0],pt[1],0);next();
            }
            case 61 -> {
                check(ui.message().equals("已移除道闸"),"remove");
                if(rotation==0){rotation=6;phase=60;ticks=0;return;}
                check(StreetDecorStore.client(mc.level).objects().isEmpty(),"stale model");
                server(p->ParkingChecks.noGate(p));
                log("removed both, no render entries or server contacts");
                done();
            }
        }
    }


    private static final String VANILLA="minecraft:oak_stairs",MODDED="create:andesite_casing";
    private static void checkSurface(int sx,String id){
        var key=new BlockPos(sx,y,z+3);
        check(id.equals(RoadAsphaltModel.customFinish(key)),"rendered material "+RoadAsphaltModel.customFinish(key));
        server(p->{
            var level=p.serverLevel();
            var parking=com.sora.splineroads.editor.GraphStorage.in(level).save(new net.minecraft.nbt.CompoundTag()).getCompound("Parking");
            var records=parking.getList("Sites",10);
            check(records.stream().map(net.minecraft.nbt.CompoundTag.class::cast)
                .anyMatch(t->t.getBoolean("Live")&&t.getString("Material").equals(id)&&t.getInt("X0")==sx),"missing material "+id);
            for(int i=0;i<13;i++)for(int j=0;j<26;j++){
                var state=level.getBlockState(key.offset(i,0,j));
                check(state.getBlock() instanceof ParkingFloor&&state.getValue(ParkingFloor.FINISH)==ParkingFloor.Finish.CUSTOM,"incorrect surface "+state);
            }
        });
        log("verified "+id+" stored and rendered at "+key+" tiles=338");
    }
    private static void materials()throws Exception{
        if(ticks<24||ui.busy())return;
        switch(phase){
            case 40 -> {
                if(reopen){
                    checkSurface(x+1,VANILLA);checkSurface(x+16,MODDED);
                    check(!access().parking().isEmpty(),"zone lost on reopen");
                    shot("loaded");press("撤销");phase=48;ticks=0;return;
                }
                hand(VANILLA);next();
            }
            case 41,44 -> {
                var id=phase==41?VANILLA:MODDED;
                check(id.equals(com.sora.splineroads.editor.SurfaceDecorations.material(mc.player.getMainHandItem())),"hand "+id);
                press("取手持方块");
                drag(x+(phase==41?1:16),z+3,13,26);next();
            }
            case 42,45 -> {
                if(!readyToConfirm())return;
                shot("hand-"+phase);press("确认铺设");next();
            }
            case 43 -> {
                checkSurface(x+1,VANILLA);press("铺设地面");hand(MODDED);next();
            }
            case 46 -> {
                checkSurface(x+16,MODDED);press("划车位");drag(x+16,z+3,13,26);next();
            }
            case 47 -> {
                if(!readyToConfirm())return;
                press("确认划线");phase=51;ticks=0;
            }
            case 51 -> {
                checkSurface(x+1,VANILLA);checkSurface(x+16,MODDED);
                check(!access().parking().isEmpty(),"missing zone");
                shot("built");done();
            }
            case 48 -> {
                blank(mc.level,x+16,z+3,13,26,ParkingFloor.Finish.CUSTOM);
                checkSurface(x+16,MODDED);press("撤销");next();
            }
            case 49 -> {
                check(RoadAsphaltModel.customFinish(new BlockPos(x+16,y,z+3))==null,"modded surface still live");
                checkSurface(x+1,VANILLA);press("撤销");next();
            }
            case 50 -> {
                check(snapshot(mc.level).equals(original),"terrain not restored");
                server(p->check(snapshot(p.serverLevel()).equals(original),"server terrain not restored"));
                check(com.sora.splineroads.editor.RoadAccess.finishes(mc.level).isEmpty(),"stale finishes");
                log("both surfaces and markings undone, original terrain restored");
                shot("undo");done();
            }
        }
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event){
        if(mode.isEmpty()||phase<0||event.phase!=TickEvent.Phase.END)return;
        mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;
        try{
            check(++ticks<(mode.startsWith("junction")?10000:1600),"timeout");
            if(phase>=40&&mode.startsWith("materials")){materials();return;}
            if(phase>=40){extra();return;}
            if(phase>=20){mixedHistory();return;}
            if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>20){
                mc.options.renderDistance().set((mode.startsWith("large")||mode.startsWith("probe"))?12:6);mc.options.simulationDistance().set(5);
                mc.options.guiScale().set(1);mc.resizeDisplay();next();
                if(reopen){mc.createWorldOpenFlows().loadLevel(mc.screen,world);return;}
                check(!Files.exists(Path.of("saves",world)),"use a fresh -PparkingDir");
                var settings=new LevelSettings(world,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
                mc.createWorldOpenFlows().createFreshLevel(world,settings,new WorldOptions(42,false,false),
                    r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(natural?WorldPresets.NORMAL:WorldPresets.FLAT).createWorldDimensions());
            }else if(phase==1&&mc.screen instanceof net.minecraft.client.gui.screens.ConfirmScreen screen){
                for(var child:screen.children())if(child instanceof Button b&&b.getMessage().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t&&t.getKey().equals("gui.proceed")){b.onPress();return;}
            }else if(phase==1&&mc.player!=null&&mc.screen==null&&ticks>45){
                setup();next();
            }else if(phase==2&&ticks>24&&mc.player.onGround()){
                KeyMapping.click(CityEditor.OPEN.getKey());next();
            }else if(phase==3&&ticks>8&&mc.screen instanceof EditorScreen screen){
                ui=screen;ui.locateJob(new Point3(x+w*.5+(natural?4:9),y+1,z+d*.5));
                if(natural)ui.mouseScrolled(ui.width*.5,ui.height*.5,4);
                if(zones)ui.mouseScrolled(ui.width*.5,ui.height*.5,-2);
                ui.keyPressed(GLFW.GLFW_KEY_T,0,0);open();next();
            }else if(phase==4&&ticks>16){
                if(legacy||gateTest||zones||extraRun||mode.startsWith("materials")){phase=40;ticks=0;return;}
                if(mixed&&reopen){compare(true,true);press("撤销");phase=22;ticks=0;return;}
                if(reopen){verify(mc.level);press("撤销");phase=9;ticks=0;return;}
                drag(w,d);next();
            }else if(phase==5&&ticks>10){
                if(!readyToConfirm())return;
                shot("surface");press("确认铺设");next();
            }else if(phase==6&&ticks>22&&!ui.busy()){
                check(ui.message().startsWith("已铺设地面"),"pave response");
                blank(mc.level,x,z,w,d,ParkingFloor.Finish.ASPHALT);
                press("划车位");drag(2,3);check(!button(confirm()).active,"small area");phase=15;ticks=0;
            }else if(phase==15&&ticks>8){
                shot("small");press("清空区域");
                press("东西");
                if(!natural){
                    enter("车位宽度","0");check(!button(confirm()).active,"zero input");
                    enter("车位宽度","4");enter("车位长度","6");enter("车道宽度","4");
                }else{enter("车位长度","4");enter("车道宽度","5");}
                drag(w,d);phase=19;ticks=0;
            }else if(phase==19){
                if(!readyToConfirm())return;
                click(ui.width*.5,ui.height*.5,1);check(!button(confirm()).active,"right-click cancel");
                drag(w,d);
                if(!mixed)press("已关闭");
                blank(mc.level,x,z,w,d,ParkingFloor.Finish.ASPHALT);phase=16;ticks=0;
            }else if(phase==16&&ticks>14){
                shot("preview");press("确认划线");phase=7;ticks=0;
            }else if(phase==7&&!ui.busy()&&ticks>24){
                check(ui.message().contains("· "+spots+" 个车位"),"build");
                verify(mc.level);server(p->verify(p.serverLevel()));shot("built");
                if(mixed){
                    compare(true,false);ui.locateJob(new Point3(40,-60,0));press("植树");
                    phase=20;ticks=0;return;
                }
                drag(w,d);check(!button(confirm()).active,"overlap");next();
            }else if(phase==8&&ticks>6){
                shot("overlap");press("清空区域");press("撤销");next();
            }else if(phase==9&&!ui.busy()&&ticks>14){
                check(ui.message().equals("已撤销停车区"),"undo");
                blank(mc.level,x,z,w,d,ParkingFloor.Finish.ASPHALT);
                press("撤销");phase=17;ticks=0;
            }else if(phase==17&&ticks>14&&!ui.busy()){
                check(ui.message().equals("已撤销停车场地面"),"undo pavement");
                check(original.equals(snapshot(mc.level)),"undo differs");
                server(p->check(original.equals(snapshot(p.serverLevel())),"undo on server"));
                log("undo restored exact ground and vegetation");press("重做");next();
            }else if(phase==18&&ticks>16&&!ui.busy()){
                blank(mc.level,x,z,w,d,ParkingFloor.Finish.ASPHALT);
                press("重做");phase=10;ticks=0;
            }else if(phase==10&&!ui.busy()&&ticks>25){
                check(ui.message().equals("已重做停车区"),"redo");verify(mc.level);
                double px=ui.width*.5,py=ui.height*.5;
                ui.mouseClicked(px,py,2);ui.mouseDragged(px,py,2,62,-95);ui.mouseReleased(px,py,2);
                if(!natural)ui.mouseScrolled(px,py,-1.5);
                next();
            }else if(phase==11&&ticks>25){
                shot("perspective");ui.onClose();
                server(p->{
                    p.setGameMode(GameType.SURVIVAL);p.getAbilities().flying=false;p.onUpdateAbilities();
                    p.teleportTo(p.serverLevel(),lot.x()+1+lot.size().width()*1.5,y+1.05,lot.z()+1.5,0,22);
                });
                next();
            }else if(phase==12&&ticks>10)walk();
            else if(phase==13&&ticks>8){
                shot("walk");server(p->p.setGameMode(GameType.CREATIVE));next();
            }else if(phase==14&&ticks>15){
                log("PASS");phase=-1;mc.stop();
            }
        }catch(Throwable failure){
            log("FAIL phase="+phase);failure.printStackTrace();phase=-1;mc.stop();
        }
    }
}
