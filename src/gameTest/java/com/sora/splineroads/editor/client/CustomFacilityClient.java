package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.*;
import com.sora.splineroads.editor.models.*;
import com.sora.splineroads.graph.Point3;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import net.minecraft.client.*;
import net.minecraft.client.gui.components.Button;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameRules;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class CustomFacilityClient {
    static final Minecraft mc=Minecraft.getInstance();
    private static final String stage=System.getProperty("sr.customFacilitySmoke","");
    private static final String[] names={"街边灯 · 文件夹","单层","外层","灯架"};
    private static final Path root=Path.of("sr_facilities"),result=Path.of("facility-"+stage+".txt");
    static EditorScreen ui;
    private static int phase,ticks,index;
    private static UUID last;
    private static Point3 firstFoot;
    private static double[] cursor;
    private static final Point3 origin=CustomFacilityLegacyScene.STUDIO;
    static void check(boolean b,String message){if(!b)throw new AssertionError(message);}
    static void server(Consumer<ServerPlayer> action){
        var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
        server.submit(()->action.accept(server.getPlayerList().getPlayer(id))).join();
    }
    private static void next(){System.out.println("FACILITY_PHASE "+phase+" "+(ui==null?"":ui.message()));phase++;ticks=0;}
    private static Button button(String title){
        return ui.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b->b.active&&b.getMessage().getString().equals(title)).findFirst().orElseThrow(()->new IllegalStateException("missing "+title+" in "+ui.children().stream().filter(Button.class::isInstance).map(b->((Button)b).getMessage().getString()).toList()));
    }
    static void press(String title){
        var b=button(title);double scale=ui.height/506d;
        ui.mouseClicked((b.getX()+b.getWidth()*.5)*scale,(b.getY()+b.getHeight()*.5)*scale,0);
    }
    static void shot(String name){Screenshot.grab(mc.gameDirectory,name+".png",mc.getMainRenderTarget(),m->{});}
    private static void input(String... args)throws Exception{
        var command=new ArrayList<>(List.of("xdotool"));command.addAll(List.of(args));
        if(new ProcessBuilder(command).inheritIO().start().waitFor()!=0)throw new AssertionError("native input failed");
    }
    static void point(Point3 at)throws Exception{
        cursor=ui.project(at);check(cursor!=null,"offscreen "+at);
        var w=mc.getWindow();String window=Long.toString(org.lwjgl.glfw.GLFWNativeX11.glfwGetX11Window(w.getWindow()));
        input("windowfocus",window,"mousemove","--window",window,Long.toString(Math.round(cursor[0]*w.getScreenWidth()/ui.width)),Long.toString(Math.round(cursor[1]*w.getScreenHeight()/ui.height)));
    }
    static void click(){ui.mouseClicked(cursor[0],cursor[1],0);ui.mouseReleased(cursor[0],cursor[1],0);}
    private static StreetDecor item(){return StreetDecorStore.client(mc.level).get(last);}
    private static void aim(ServerPlayer p,Point3 at){
        p.getAbilities().flying=true;p.onUpdateAbilities();p.teleportTo(p.serverLevel(),at.x()+.12,at.y()+.1,at.z()-3.5,0,14);
    }
    static void time(ServerPlayer p,long t){p.serverLevel().getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,p.getServer());p.serverLevel().setDayTime(t);}
    static void pass(String label)throws Exception{Files.writeString(result,"PASS "+label);phase=-1;mc.stop();}
    @SubscribeEvent public static void frame(TickEvent.RenderTickEvent e){
        if(phase==100&&e.phase==TickEvent.Phase.END)LargeFacilityClient.renderSample();
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
        if(stage.isEmpty()||phase<0||e.phase!=TickEvent.Phase.END)return;
        ticks++;mc.options.pauseOnLostFocus=false;
        try{
            if(phase==100){LargeFacilityClient.tick();return;}
            if(phase==101){BuildingWalkClient.tick();return;}
            check(ticks<1200,"timeout "+phase);
            if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>24){
                if(stage.equals("edit")){
                    check(Files.isDirectory(root),"missing instance directory");
                    try(var files=Files.list(root)){check(files.findAny().isEmpty(),"expected empty directory on cold start");}
                }
                mc.options.guiScale().set(1);mc.resizeDisplay();next();
                mc.createWorldOpenFlows().loadLevel(mc.screen,CustomFacilityLegacyScene.WORLD);return;
            }
            if(phase==1&&mc.screen instanceof net.minecraft.client.gui.screens.ConfirmScreen screen
                    &&screen.getTitle().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents title
                    &&title.getKey().equals("selectWorld.backupQuestion.experimental")){
                for(var child:screen.children())if(child instanceof Button b&&b.getMessage().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents label&&label.getKey().equals("gui.proceed")){b.onPress();return;}
            }
            if(mc.player==null||mc.level==null)return;
            if(phase==1&&mc.screen==null&&ticks>28){
                server(CustomFacilityLegacyScene::verify);
                if(stage.equals("building-walk")){BuildingWalkClient.start();phase=101;return;}
                if(stage.startsWith("many-")){
                    LargeFacilityClient.start(stage);phase=100;return;
                }
                if(stage.equals("reopen")||stage.equals("missing")){
                    last=UUID.fromString(Files.readString(Path.of("placed-id.txt")).strip());
                    var f=Files.readString(Path.of("placed-foot.txt")).split(" ");firstFoot=new Point3(Double.parseDouble(f[0]),Double.parseDouble(f[1]),Double.parseDouble(f[2]));
                    server(p->aim(p,firstFoot));phase=23;ticks=0;return;
                }
                server(CustomFacilityLegacyScene::aimAtSign);mc.options.hideGui=true;next();
            }else if(phase==2&&ticks>75){
                shot("sign-fixed");next();
            }else if(phase==3&&ticks>12){
                server(p->{p.teleportTo(p.serverLevel(),origin.x()-3,origin.y()+1,origin.z()-3,0,15);time(p,6000);});mc.options.hideGui=false;next();
            }else if(phase==4&&ticks>30){KeyMapping.click(CityEditor.OPEN.getKey());next();}
            else if(phase==5&&mc.screen instanceof EditorScreen editor&&ticks>5){
                ui=editor;ui.locateJob(origin);
                double x=ui.width*.5,y=ui.height*.5;
                ui.mouseClicked(x,y,2);ui.mouseDragged(x,y,2,0,-165);ui.mouseReleased(x,y,2);ui.mouseScrolled(x,y,6);ui.locateJob(origin);
                press("›");press("设施");press("其他设施");next();
            }else if(phase==6&&ticks>7){
                check(button("自定义").getX()==button("长椅").getX()&&button("自定义").getY()==button("野餐桌").getY(),"wrong button cell");
                shot("01-other-facilities");press("自定义");next();
            }else if(phase==7&&ticks>8){
                shot("02-empty-catalog");CustomFacilityChecks.install(root,Path.of(System.getProperty("sr.facilityFixtures")));
                press("重新读取模型");CustomFacilityChecks.catalog();next();
            }else if(phase==8&&ticks>8){shot("03-catalog");next();}
            else if(phase==9&&ticks>6&&!ui.busy()){
                if(index>0)press("自定义");press(names[index]);
                point(origin.add(new Point3((index-2)*2.3+.6,0,0)));next();
            }else if(phase==10&&ticks>9){
                var ghost=ui.customGhost();check(ghost!=null&&ghost.model!=null,"missing ghost");
                if(ghost.foot.distance(origin.add(new Point3((index-2)*2.3+.6,0,0)))>=.3&&ticks<100){
                    if(ticks%8==0)point(origin.add(new Point3((index-2)*2.3+.6+(ticks%16==0?.02:-.02),0,0)));
                    return;
                }
                check(ghost.foot.distance(origin.add(new Point3((index-2)*2.3+.6,0,0)))<.3,"preview cursor mismatch "+ghost.foot+" wanted "+Arrays.toString(cursor)+" actual mouse "+mc.mouseHandler.xpos()+","+mc.mouseHandler.ypos());
                firstFoot=ghost.foot;shot("04-preview-"+index);click();next();
            }else if(phase==11&&ticks>8&&!ui.busy()){
                var item=StreetDecorStore.client(mc.level).objects().stream().filter(s->s.kind==StreetDecor.Kind.CUSTOM&&s.foot.distance(firstFoot)<1e-5).findFirst().orElseThrow(()->new AssertionError(ui.message()));
                last=item.id;server(p->CustomFacilityChecks.collision(p,last));
                if(++index<names.length){phase=9;ticks=0;return;}
                press("‹");press("选择");point(item.foot.add(new Point3(-.50,.55,0)));next();
            }else if(phase==12&&ticks>6){
                click();check(ui.selectedDecor.active(),"pick missed leg");press("15° ↷");next();
            }else if(phase==13&&ticks>8&&!ui.busy()){
                check(item().rotation==1,"rotated model not synced");server(p->CustomFacilityChecks.collision(p,last));
                var a=ui.project(item().foot.add(new Point3(0,.06,0)));var b=ui.project(item().foot.add(new Point3(1,.06,1.5)));
                ui.mouseClicked(a[0],a[1],0);ui.mouseDragged(b[0],b[1],0,b[0]-a[0],b[1]-a[1]);ui.mouseReleased(b[0],b[1],0);next();
            }else if(phase==14&&ticks>8&&!ui.busy()){
                check(item().foot.distance(firstFoot)>1&&Math.abs(item().foot.y()-firstFoot.y())<.02,"snapped move failed "+item().foot);
                firstFoot=item().foot;server(p->CustomFacilityChecks.collision(p,last));shot("05-rotated-moved");
                press("吸附表面 · 开");input("keydown","Control_L");next();
            }else if(phase==15&&ticks>5){
                var a=ui.project(item().foot.add(new Point3(0,.06,0)));
                ui.mouseClicked(a[0],a[1],0);ui.mouseDragged(a[0],a[1]-30,0,0,-30);ui.mouseReleased(a[0],a[1]-30,0);
                input("keyup","Control_L");next();
            }else if(phase==16&&ticks>9&&!ui.busy()){
                check(item().foot.y()>firstFoot.y()+.05,"manual lift failed "+item().foot);press("吸附表面 · 关");next();
            }else if(phase==17&&ticks>9&&!ui.busy()){
                check(Math.abs(item().foot.y()-firstFoot.y())<.03,"resnap failed");firstFoot=item().foot;press("移除设施");next();
            }else if(phase==18&&ticks>8&&!ui.busy()){
                check(item()==null,"remove failed");press("›");press("撤销");next();
            }else if(phase==19&&ticks>8&&!ui.busy()){
                check(item()!=null&&firstFoot.equals(item().foot),"undo failed");press("重做");next();
            }else if(phase==20&&ticks>8&&!ui.busy()){
                check(item()==null,"redo failed");press("撤销");next();
            }else if(phase==21&&ticks>9&&!ui.busy()){
                check(item()!=null,"restore failed");Files.writeString(Path.of("placed-id.txt"),last.toString());
                Files.writeString(Path.of("placed-foot.txt"),firstFoot.x()+" "+firstFoot.y()+" "+firstFoot.z());
                ui.onClose();server(p->{aim(p,firstFoot);time(p,6000);});mc.options.hideGui=true;next();
            }else if(phase==22&&ticks>45){shot("06-day");server(p->time(p,18000));phase=30;ticks=0;}
            else if(phase==30&&ticks>65){shot("07-night");next();}
            else if(phase==31&&ticks>10){pass("cold start, empty catalog, exports, 4 live previews/placements, base/legs/gap, selection/rotation/drag/lift/snap, remove/undo/redo, legacy objects and 14 sign approaches");}
            else if(phase==23&&ticks>50){
                check(item()!=null&&item().foot.equals(firstFoot)&&item().rotation==1,"reopen lost facility");
                if(stage.equals("reopen")){
                    check(item().model!=null,"reopen lost model");server(p->CustomFacilityChecks.collision(p,last));shot("08-reopen");next();
                }else{
                    check(item().model==null,"missing model silently rebound");mc.options.hideGui=false;KeyMapping.click(CityEditor.OPEN.getKey());phase=25;ticks=0;
                }
            }else if(phase==24&&ticks>15)pass("reopened world retains model ID, pose, contact, legacy surface block, furniture and ring signs");
            else if(phase==25&&mc.screen instanceof EditorScreen ed&&ticks>6){ui=ed;ui.locateJob(firstFoot);press("选择");next();}
            else if(phase==26&&ticks>10){point(firstFoot.add(new Point3(0,.28,0)));click();check(ui.selectedDecor.active(),"missing selection");next();}
            else if(phase==27&&ticks>8){shot("09-missing");press("移除设施");next();}
            else if(phase==28&&ticks>12&&!ui.busy()){check(item()==null,"missing item not removed");pass("missing asset stays selectable and removable");}
        }catch(Throwable error){
            try{Files.writeString(result,"FAIL phase "+phase+" / "+error+" / "+(ui==null?"":ui.message()));}catch(Exception ignored){}
            error.printStackTrace();phase=-1;mc.stop();
        }
    }
}
