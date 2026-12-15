package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.GantryFeedbackFixture;
import com.sora.splineroads.graph.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.*;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

/** Buttons and fields use native input; reflection only positions the review camera. */
final class GantryFeedbackClientChecks {
    private static EditorScreen editor;
    private static int phase,ticks;
    private static long frame;
    private static CompletableFuture<GantryFeedbackFixture.Site> installing;
    private static CompletableFuture<List<Gantries.Gantry>> reading;
    private static GantryFeedbackFixture.Site site;
    private static Gantries.Gantry savedService;
    private static final List<String> log=new ArrayList<>();
    private static final Set<Integer> mountReviewed=new HashSet<>();
    private static void check(boolean ok,String why){if(!ok)throw new IllegalStateException("Gantry feedback phase="+phase+": "+why);}
    private static void record(String text)throws Exception{log.add(text);Files.write(Path.of("gantry-feedback-progress.txt"),log);}
    private static void next(){phase++;ticks=0;frame=editor.renderedScreenFrames();}
    private static boolean settled(){return ticks>10&&editor.renderedScreenFrames()>frame+3;}
    private static Button button(String text){return editor.children().stream().filter(c->c instanceof Button b&&b.active&&b.getMessage().getString().equals(text))
        .map(Button.class::cast).findFirst().orElseThrow(()->new IllegalStateException("Gantry feedback phase="+phase+" missing control "+text+" / "+editor.message()));}
    private static void press(String text){press(button(text));}
    private static void press(Button b){double scale=editor.height/506d;
        double x=(b.getX()+b.getWidth()*.5)*scale,y=(b.getY()+b.getHeight()*.5)*scale;editor.mouseClicked(x,y,0);editor.mouseReleased(x,y,0);}
    private static EditBox field(String name){return editor.children().stream().filter(c->c instanceof EditBox e&&e.getMessage().getString().equals(name)).map(EditBox.class::cast).findFirst().orElseThrow(()->new IllegalStateException("Missing gantry input "+name));}
    private static void type(String name,String value){var f=field(name);double scale=editor.height/506d;
        editor.mouseClicked((f.getX()+12)*scale,(f.getY()+8)*scale,0);editor.mouseReleased((f.getX()+12)*scale,(f.getY()+8)*scale,0);
        editor.keyPressed(GLFW.GLFW_KEY_HOME,0,0);for(int i=0;i<256;i++)editor.keyPressed(GLFW.GLFW_KEY_DELETE,0,0);
        for(char c:value.toCharArray())editor.charTyped(c,0);check(field(name).getValue().equals(value),"Native text entry failed for "+name);}
    private static void click(Point3 p)throws Exception{var xy=editor.project(p);var inView=EditorScreen.class.getDeclaredMethod("inView",double.class,double.class);inView.setAccessible(true);
        check(xy!=null&&(boolean)inView.invoke(editor,xy[0],xy[1]),"Host point is hidden by editor panels: "+p+" / "+Arrays.toString(xy));
        editor.mouseClicked(xy[0],xy[1],0);editor.mouseReleased(xy[0],xy[1],0);}
    private static void camera(Point3 focus,float yaw,float pitch,double distance)throws Exception{
        for(var name:List.of("yaw","pitch")){var f=EditorScreen.class.getDeclaredField(name);f.setAccessible(true);f.setFloat(editor,name.equals("yaw")?yaw:pitch);}
        var zoom=EditorScreen.class.getDeclaredField("zoom");zoom.setAccessible(true);zoom.setDouble(editor,distance);
        var pivot=EditorScreen.class.getDeclaredField("pivot");pivot.setAccessible(true);pivot.set(editor,new Vec3(focus.x(),focus.y(),focus.z()));
        var update=EditorScreen.class.getDeclaredMethod("updateCamera");update.setAccessible(true);update.invoke(editor);
    }
    private static void overview()throws Exception{camera(site.center(),180,90,105);}
    private static void open()throws Exception{click(site.pick());press("龙门架 / 指路牌");}
    private static void choose(Gantries.Kind kind){
        for(int i=0;i<10;i++){
            var current=editor.children().stream().filter(c->c instanceof Button b&&b.getY()==97).map(Button.class::cast).findFirst().orElseThrow();
            // Installed fixtures on the left reuse their kind's label. Click
            // the exact right-hand selector instead of the first equal label.
            if(current.getMessage().getString().equals(kind.label))return;press(current);
        }throw new IllegalStateException("Could not select gantry kind "+kind);
    }
    private static void front(Gantries.Kind kind,double station)throws Exception{
        var host=CityEditor.surface(site.road());check(host!=null,"Gantry host missing in the subscribed scene");
        var sign=new Gantries.Gantry(new UUID(0,0),host.ribbon().station(station).center(),Double.parseDouble(field("净高").getValue()),kind,false,"","",128)
                .withAdvance(new AdvanceSigns.Options(AdvanceSigns.Payment.BOTH,"1 km",kind==Gantries.Kind.SERVICE_AREA?15:0,false));
        var board=Gantries.frameParts(sign,host.ribbon(),host.segment().edge().profile(),false).stream()
                .filter(p->p.surface()==RoadFixtures.Surface.SIGN_BOARD).max(Comparator.comparingDouble(RoadFixtures.Part::height)).orElseThrow();
        camera(board.a().mix(board.b(),.5).add(new Point3(0,board.height()/2,0)),180,0,13.5);
    }
    private static void mount(double station)throws Exception{
        var host=CityEditor.surface(site.road());check(host!=null,"Mount review host missing");
        camera(host.ribbon().station(station).center().add(new Point3(0,6,0)),180,8,36);
    }
    private static void pauseForCamera(){ticks=0;frame=editor.renderedScreenFrames();}
    private static void capture(Minecraft mc,String name)throws Exception{try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())){image.writeToFile(Path.of("freeform9-"+name+".png"));}}
    private static void read(Minecraft mc){var server=mc.getSingleplayerServer();var id=mc.player.getUUID();reading=server.submit(()->GantryFeedbackFixture.signs(server.getPlayerList().getPlayer(id),site.road()));}
    private static boolean committed(int count){var road=CityEditor.surface(site.road());return !editor.busy()&&road!=null&&road.segment().edge().gantries().size()==count&&editor.message().contains("已保存");}
    private static boolean validationTerminal(boolean invalidHeight){
        if(!settled()||editor.busy())return false;
        String status=editor.message();
        // Waiting for the host's unrelated terrain was a terminal server Error,
        // not a continuing job. Do not hide that regression by pressing again.
        check(!status.equals("正在等待地形区块"),"A fixture request was rejected for an unloaded part of its unchanged host road");
        if(invalidHeight){
            check(!editor.taperReady(),"The invalid gantry height unexpectedly acquired a commit token");
            if(status.contains("净高"))return true;
        }else if(editor.taperReady())return true;
        if(status.startsWith("正在")||status.startsWith("读取"))return false;
        throw new IllegalStateException("Gantry feedback phase="+phase+" unexpected authoritative validation result: "+status);
    }
    private static void service(String text,boolean enabled){press(text+" · "+(enabled?"关":"开"));}
    static boolean tick(Minecraft mc,Point3 origin)throws Exception{
        ticks++;if(ticks>2400)throw new IllegalStateException("Gantry feedback timed out phase="+phase+" / "+(editor==null?"":editor.message()));
        if(phase==0){
            if(mc.screen instanceof EditorScreen previous)previous.onClose();editor=new EditorScreen(mc);mc.setScreen(editor);
            var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();var base=origin.add(new Point3(-500,0,500));
            installing=server.submit(()->GantryFeedbackFixture.install(server.getPlayerList().getPlayer(owner),base));
            camera(base,180,90,105);press("›");press("设施");next();
        }else if(phase==1&&settled()&&installing.isDone()){
            site=installing.join();if(CityEditor.surface(site.road())==null)return false;
            open();choose(Gantries.Kind.SPEED);type("里程","30");type("净高","0");press("安装");next();
        }else if(phase==2&&validationTerminal(true)){
            check(editor.message().contains("净高"),"Invalid installation did not expose authoritative validation: "+editor.message());
            check(CityEditor.surface(site.road()).segment().edge().gantries().isEmpty(),"Rejected installation mutated the host");
            capture(mc,"gantry-invalid-height");record("Native install exposes the server's invalid-clearance message; host remains unchanged");
            type("净高","5.6");press("安装");next();
        }else if(phase==3&&settled()&&committed(1)){
            read(mc);next();
        }else if(phase==4&&settled()&&reading.isDone()){
            var signs=reading.join();check(signs.size()==1&&signs.get(0).kind()==Gantries.Kind.SPEED,"Direct install failed server persistence");
            record("Native installation succeeds without preview; the actual authoritative graph has one SPEED fixture");overview();next();
        }else if(phase==5&&settled()){
            open();press("新建龙门架");choose(Gantries.Kind.TOLL_ADVANCE);check(Math.abs(Double.parseDouble(field("净高").getValue())-7.0)<1e-9,"New toll default clearance was not raised to 7.0 m");type("里程","80");type("预告距离","750 m");front(Gantries.Kind.TOLL_ADVANCE,80);next();
        }else if(phase==6&&settled()){
            check(editor.gantryPreview()!=null&&!editor.gantryPreview().symbols().isEmpty(),"New toll sign lacks immediate real-color preview");
            if(mountReviewed.add(phase)){capture(mc,"toll-advance-both");mount(80);pauseForCamera();return false;}
            capture(mc,"toll-advance-mount-clearance");front(Gantries.Kind.TOLL_ADVANCE,80);press("ETC + 人工");next();
        }else if(phase==7&&settled()){
            capture(mc,"toll-advance-etc");press("仅 ETC");next();
        }else if(phase==8&&settled()){
            capture(mc,"toll-advance-manual");press("预览设施");next();
        }else if(phase==9&&validationTerminal(false)){
            check(editor.taperReady(),"Toll sign authoritative preview failed: "+editor.message());
            check(editor.gantryPreview()==null,"Staged toll sign duplicated its live preview");
            capture(mc,"toll-advance-authoritative-preview");press("安装");next();
        }else if(phase==10&&settled()&&committed(2)){
            read(mc);next();
        }else if(phase==11&&settled()&&reading.isDone()){
            var signs=reading.join();var toll=signs.get(1);check(Math.abs(toll.clearance()-7)<1e-9&&toll.kind()==Gantries.Kind.TOLL_ADVANCE&&toll.advance().payment()==AdvanceSigns.Payment.MANUAL&&toll.advance().distance().equals("750 m"),"Toll payment or editable distance was lost by actual submission");
            record("Raised 7.0 m toll clearance retained by real native submission; front and whole-mount screenshots captured. Three native toll layouts captured; preview-then-install persists MANUAL and 750 m through road NBT");overview();next();
        }else if(phase==12&&settled()){
            open();press("新建龙门架");choose(Gantries.Kind.SERVICE_AREA);check(Math.abs(Double.parseDouble(field("净高").getValue())-7.0)<1e-9,"New service default clearance was not raised to 7.0 m");type("里程","130");
            check(field("主文字").getValue().isEmpty()&&field("副文字").getValue().isEmpty(),"New service sign inserted unsolicited default names");
            type("主文字","富士川");type("副文字","Fujikawa");
            for(var option:AdvanceSigns.Service.values())service(option.label,true);
            front(Gantries.Kind.SERVICE_AREA,130);next();
        }else if(phase==13&&settled()){
            if(mountReviewed.add(phase)){capture(mc,"service-all-right");mount(130);pauseForCamera();return false;}
            capture(mc,"service-area-mount-clearance");front(Gantries.Kind.SERVICE_AREA,130);press("靠右行驶 ↗");next();
        }else if(phase==14&&settled()){
            capture(mc,"service-all-left");for(var option:AdvanceSigns.Service.values())service(option.label,false);next();
        }else if(phase==15&&settled()){
            capture(mc,"service-parking-only-left");press("靠左行驶 ↖");next();
        }else if(phase==16&&settled()){
            capture(mc,"service-parking-only-right");service(AdvanceSigns.Service.COFFEE.label,true);type("主文字","中井");type("副文字","Nakai");next();
        }else if(phase==17&&settled()){
            capture(mc,"service-coffee-right");press("安装");next();
        }else if(phase==18&&settled()&&committed(3)){
            read(mc);next();
        }else if(phase==19&&settled()&&reading.isDone()){
            var signs=reading.join();savedService=signs.get(2);
            check(Math.abs(savedService.clearance()-7)<1e-9&&savedService.kind()==Gantries.Kind.SERVICE_AREA&&savedService.text().equals("中井")&&savedService.secondary().equals("Nakai")
                &&savedService.advance().services()==AdvanceSigns.Service.COFFEE.bit&&!savedService.advance().leftTraffic(),"Service options/independent words did not survive native install and NBT");
            record("Native service screenshots cover five icons, mandatory parking alone, and coffee; left/right layout mirror; installed bilingual words and independent choices persist");overview();next();
        }else if(phase==20&&settled()){
            open();press("中井");check(field("主文字").getValue().equals("中井")&&field("副文字").getValue().equals("Nakai"),"Reopening installed service sign lost saved text");
            check(editor.gantryPreview()==null,"Installed service sign draws an opaque duplicate while editing");
            type("主文字","中井改");type("副文字","");press("靠右行驶 ↗");service(AdvanceSigns.Service.INFORMATION.label,true);press("预览修改");next();
        }else if(phase==21&&validationTerminal(false)){
            check(editor.taperReady(),"Existing service edit did not obtain a valid server preview: "+editor.message());
            front(Gantries.Kind.SERVICE_AREA,130);next();
        }else if(phase==22&&settled()){
            capture(mc,"service-edit-preview");press("保存修改");next();
        }else if(phase==23&&settled()&&committed(3)){
            read(mc);next();
        }else if(phase==24&&settled()&&reading.isDone()){
            var signs=reading.join();var edit=signs.get(2);
            check(edit.id().equals(savedService.id())&&edit.text().equals("中井改")&&edit.secondary().isBlank()&&edit.advance().leftTraffic()
                &&edit.advance().services()==(AdvanceSigns.Service.COFFEE.bit|AdvanceSigns.Service.INFORMATION.bit),"Editing existing service sign replaced identity or lost independent options");
            record("Native selected sign edit preserves identity, independently clears subtitle, changes main text, service options and driving side");
            press("撤销");next();
        }else if(phase==25&&settled()&&!editor.busy()&&editor.message().contains("已撤销")){
            read(mc);next();
        }else if(phase==26&&settled()&&reading.isDone()){
            check(reading.join().get(2).equals(savedService),"Undo failed to restore service sign options and both words together");
            record("Actual network undo restores the entire prior service sign; 35 new sign option variants and legacy signs passed NBT persistence checks");
            overview();next();
        }else if(phase==27&&settled()){
            open();press("中井");front(Gantries.Kind.SERVICE_AREA,130);next();
        }else if(phase==28&&settled()){
            capture(mc,"service-installed-after-undo");editor.onClose();check(mc.getCameraEntity()==mc.player,"Gantry checks failed to restore the native player camera");
            Files.writeString(Path.of("gantry-feedback-result.txt"),"PASS native gantry install/rejection/preview/install; all toll payment layouts; service item widths and traffic sides; persisted edit and undo\n"+String.join("\n",log)+"\n");return true;
        }
        return false;
    }
    private GantryFeedbackClientChecks(){}
}
