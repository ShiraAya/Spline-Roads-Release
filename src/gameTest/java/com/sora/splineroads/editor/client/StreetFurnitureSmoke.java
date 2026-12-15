package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.ContinuousCollision;
import com.sora.splineroads.graph.*;
import java.nio.file.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.*;

final class StreetFurnitureSmoke {
    private static int step, ticks;
    private static JunctionFurniture.Key key;
    private static Point3 original;
    private static TrafficSignals.Head originalLamp;
    private static double boardMoved;
    private static final String TEXT="江滨南路";
    private static void next(){step++;ticks=0;}
    private static Button button(EditorScreen ui,String name){
        return ui.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
            .filter(b->b.active && b.getMessage().getString().equals(name)).findFirst().orElseThrow(()->new IllegalStateException(name+" / "+ui.message()));
    }
    private static void press(EditorScreen ui,String name){
        Button b=button(ui,name);
        double s=ui.height/506d;
        ui.mouseClicked((b.getX()+b.getWidth()*.5)*s,(b.getY()+b.getHeight()*.5)*s,0);
    }
    private static void shot(Minecraft mc,String name)throws Exception{
        try(var im=Screenshot.takeScreenshot(mc.getMainRenderTarget())){im.writeToFile(Path.of("round17-"+name+".png"));}
    }
    private static Point3 board(JunctionFurniture.Sign f){
        var p=f.parts().get(f.parts().size()-1);
        return p.a().mix(p.b(),.5).add(new Point3(0,p.height()*.5,0));
    }
    private static void click(EditorScreen ui,Point3 point){
        var xy=ui.project(point);ui.mouseClicked(xy[0],xy[1],0);ui.mouseReleased(xy[0],xy[1],0);
    }
    static void tick(Minecraft mc,EditorScreen ui,Point3 center)throws Exception{
        if(++ticks>320)throw new IllegalStateException("设施操作超时 "+step+" / "+ui.message());
        if(ticks<8||ui.busy())return;
        var hub=ContinuousCollision.hubs(mc.level).stream().filter(h->h.node().position().distance(center)<.01).findFirst().orElseThrow();
        var sign=hub.furniture().stream().filter(f->key==null?f.key().slot()==JunctionFurniture.ADVANCE:f.key().equals(key)).findFirst().orElseThrow();
        switch(step){
            case 0 -> {
                key=sign.key();original=sign.foot();
                var target=board(sign);
                ui.locateJob(target);
                var cam=mc.gameRenderer.getMainCamera();var toward=center.sub(sign.foot());
                double yaw=Math.toDegrees(Math.atan2(-toward.x(),toward.z()));
                double x=ui.width*.5,y=ui.height*.5;
                ui.mouseClicked(x,y,2);ui.mouseDragged(x,y,2,(yaw-cam.getYRot())/.35,(20-cam.getXRot())/.35);ui.mouseReleased(x,y,2);
                ui.mouseScrolled(x,y,6);ui.locateJob(target);press(ui,"选择"); next();
            }
            case 1 -> {click(ui,board(sign));button(ui,"隐藏标牌");next();}
            case 2 -> {
                shot(mc,"sign-selected");
                var text=ui.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow();
                text.setValue(TEXT);press(ui,"隐藏标牌");press(ui,"预览修改");next();
            }
            case 3 -> {if(ui.taperReady()){press(ui,"确认变更");next();}}
            case 4 -> {
                if(!sign.edit().hidden()||!sign.edit().words().containsValue(TEXT))return;
                ui.locateJob(board(sign));press(ui,"选择");next();
            }
            case 5 -> {shot(mc,"hidden-sign-editor");click(ui,board(sign));press(ui,"重新显示");press(ui,"预览修改");next();}
            case 6 -> {if(ui.taperReady()){press(ui,"确认变更");next();}}
            case 7 -> {
                if(sign.edit().hidden())return;
                ui.locateJob(board(sign));press(ui,"选择");next();
            }
            case 8 -> {
                var xy=ui.project(board(sign));
                ui.mouseClicked(xy[0],xy[1],0);
                ui.mouseDragged(xy[0]+38,xy[1],0,38,0);ui.mouseReleased(xy[0]+38,xy[1],0);
                press(ui,"预览修改");next();
            }
            case 9 -> {if(ui.taperReady()){press(ui,"确认变更");next();}}
            case 10 -> {
                double moved=original.distance(sign.foot());
                if(moved<.2)return;
                if(!sign.edit().words().containsValue(TEXT))throw new IllegalStateException("移动丢失文字");
                shot(mc,"sign-restored-moved");
                boardMoved=moved;
                originalLamp=hub.cuts().keySet().stream().map(CityEditor::surface).flatMap(r->r.signals.stream())
                    .filter(l->l.kind()==TrafficSignals.HeadKind.VEHICLE).findFirst().orElseThrow();
                ui.locateJob(originalLamp.pole().a().add(new Point3(0,2.8,0)));press(ui,"选择");next();
            }
            case 11 -> {
                var foot=originalLamp.pole().a();var target=foot.add(new Point3(0,2.8,0));
                var xy=ui.project(target);var outward=foot.sub(center);double length=Math.hypot(outward.x(),outward.z());
                var end=ui.project(target.add(new Point3(1.5*outward.x()/length,0,1.5*outward.z()/length)));
                ui.mouseClicked(xy[0],xy[1],0);
                if(!ui.editingFixture()||ui.fixturePanel.hit.head()==null)throw new IllegalStateException("选择未命中灯柱");
                ui.mouseDragged(end[0],end[1],0,end[0]-xy[0],end[1]-xy[1]);ui.mouseReleased(end[0],end[1],0);
                press(ui,"预览修改");next();
            }
            case 12 -> {if(ui.taperReady()){shot(mc,"signal-drag");press(ui,"确认变更");next();}}
            case 13 -> {
                var lamp=hub.cuts().keySet().stream().map(CityEditor::surface).flatMap(r->r.signals.stream())
                    .filter(l->l.kind()==TrafficSignals.HeadKind.VEHICLE&&l.port().equals(originalLamp.port())).findFirst().orElseThrow();
                double delta=lamp.pole().a().distance(originalLamp.pole().a());
                if(delta<.2)return;
                if(!lamp.clock().equals(originalLamp.clock())||Math.abs(delta-lamp.origin().distance(originalLamp.origin()))>.001)
                    throw new IllegalStateException("实机信号灯移动后灯组或配时错误");
                shot(mc,"signal-moved");
                String result="PASS 通过实际选择、文字输入、隐藏、选择隐藏模型、恢复显示和拖动保存。标牌移动 "+boardMoved+" m，灯头与灯杆移动 "+delta+" m，配时保持";
                Files.writeString(Path.of("street-details-smoke.txt"),result);System.out.println(result);mc.stop();next();
            }
        }
    }
}
