package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.InterchangeWorldTests;
import com.sora.splineroads.editor.GraphStorage;
import com.sora.splineroads.graph.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class RoadToolsClientSmoke {
    private static int step,ticks,firstControlCount;
    private static EditorScreen editor;
    private static Point3 center,raisedControl;
    private static CompletableFuture<List<UUID>> hosts;
    private static void next(){step++;ticks=0;}
    private static void press(String text){
        for(var c:editor.children())if(c instanceof Button b&&b.active&&b.getMessage().getString().startsWith(text)){
            double scale=editor.height/506.;editor.mouseClicked((b.getX()+b.getWidth()*.5)*scale,(b.getY()+b.getHeight()*.5)*scale,0);return;
        }
        throw new IllegalStateException("找不到 "+text+" / "+editor.message());
    }
    private static void point(Point3 p){
        var xy=editor.project(p);if(xy==null)throw new IllegalStateException("投影失败");
        editor.mouseClicked(xy[0],xy[1],0);editor.mouseReleased(xy[0],xy[1],0);
    }
    private static boolean enabled(String title){
        return editor.children().stream().anyMatch(c->c instanceof Button b&&b.active&&b.getMessage().getString().equals(title));
    }
    private static void quickList(boolean departure){
        double s=editor.height/506.;
        editor.mouseClicked((editor.logicalWidth()-227+189)*s,(departure?117:166)*s,0);
        var labels=departure?Arrays.stream(RampOptions.Exit.values()).map(RampOptions.Exit::label).toList():
            Arrays.stream(RampOptions.Entry.values()).map(RampOptions.Entry::label).toList();
        for(var label:labels)if(!enabled(label))throw new IllegalStateException("quick list missing "+label);
        press(departure?"普通分离":"普通汇入");
    }
    private static Point3 previewPoint(double fraction){
        var ramps=editor.lanePreviewRoads.values().stream()
            .filter(s->s.segment().edge().profile().roadClass()==CrossSection.RoadClass.RAMP).toList();
        if(ramps.isEmpty()){
            if(editor.draft==null)throw new IllegalStateException("missing fitted ramp preview");
            return editor.draft.station(editor.draft.length()*fraction).center();
        }
        double station=ramps.stream().mapToDouble(s->s.ribbon().length()).sum()*fraction;
        for(var ramp:ramps){if(station<=ramp.ribbon().length())return ramp.ribbon().station(station).center();station-=ramp.ribbon().length();}
        return ramps.get(ramps.size()-1).segment().end().position();
    }
    private static EditBox field(String title){
        return editor.children().stream().filter(c->c instanceof EditBox box&&box.getMessage().getString().equals(title))
            .map(EditBox.class::cast).findFirst().orElseThrow(()->new IllegalStateException("missing field "+title));
    }
    private static int controlCount(){
        for(var child:editor.children())if(child instanceof Button button){
            String label=button.getMessage().getString();int separator=label.lastIndexOf(" / ");
            if(label.startsWith("控制点 ")&&separator>0)return Integer.parseInt(label.substring(separator+3));
        }
        throw new IllegalStateException("missing control point counter");
    }
    private static List<Point3> submittedControls(){return submittedControls(true);}
    private static List<Point3> submittedControls(boolean fitted){
        try{
            var write=EditorScreen.class.getDeclaredMethod("writePath",CompoundTag.class);write.setAccessible(true);
            var input=new CompoundTag();write.invoke(editor,input);
            if(input.contains("RampPlanCurves")!=fitted)throw new IllegalStateException(fitted?
                    "edited ramp lost its fitted cubic shape":"deletion request kept the removed bend as hidden cubic geometry");
            return input.getList("Via",Tag.TAG_COMPOUND).stream().map(t->GraphStorage.point((CompoundTag)t)).toList();
        }catch(ReflectiveOperationException failure){throw new IllegalStateException(failure);}
    }
    private static void expectControls(int count){
        expectControls(count,true);
    }
    private static void expectControls(int count,boolean fitted){
        if(controlCount()!=count||submittedControls(fitted).size()!=count)
            throw new IllegalStateException("expected exactly "+count+" player controls in the UI and request");
    }
    private static void capture(String name){
        var mc=Minecraft.getInstance();net.minecraft.client.Screenshot.grab(mc.gameDirectory,name,mc.getMainRenderTarget(),message->{});
    }
    private static Point3 lane(int road,double station){
        var s=CityEditor.surface(hosts.join().get(road));var band=LaneTapers.lanes(s.segment().edge().profile()).stream().filter(b->b.flow()==CrossSection.Flow.FORWARD).findFirst().orElseThrow();
        return s.ribbon().station(station).at(band.center());
    }
    @SubscribeEvent public static void run(TickEvent.ClientTickEvent e){
        if(!Boolean.getBoolean("sr.roadToolsSmoke")||e.phase!=TickEvent.Phase.END||step<0)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;ticks++;
        try{
            if(ticks>1400)throw new IllegalStateException("阶段 "+step+" "+(editor==null?"":editor.message()));
            if(step==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>30){
                String name="SR-RoadTools-"+UUID.randomUUID();var settings=new LevelSettings(name,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
                next();mc.createWorldOpenFlows().createFreshLevel(name,settings,new WorldOptions(22,false,false),r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
            }else if(step==1&&mc.player!=null&&mc.player.onGround()){
                if(mc.screen instanceof net.minecraft.client.gui.screens.PauseScreen)mc.setScreen(null);
                if(mc.screen!=null)return;
                center=new Point3(mc.player.getBlockX()+.5,mc.player.getBlockY()+2,mc.player.getBlockZ()+.5);
                var server=mc.getSingleplayerServer();var owner=mc.player.getUUID();hosts=server.submit(()->InterchangeWorldTests.rampHosts(server.getPlayerList().getPlayer(owner),center.x(),center.y(),center.z()));
                editor=new EditorScreen(mc);mc.setScreen(editor);editor.locateJob(center);editor.keyPressed(GLFW.GLFW_KEY_T,0,0);
                editor.mouseScrolled(editor.width*.5,editor.height*.5,-4);next();
            }else if(step==2&&hosts.isDone()&&hosts.join().stream().allMatch(id->CityEditor.surface(id)!=null)&&ticks>15){
                point(center.add(new Point3(-9,0,0)));point(center.add(new Point3(9,0,0)));
                if(editor.draft==null)throw new IllegalStateException("未建立直线草稿");
                press("+0.0 m");double y=center.y()+7.125;
                for(var c:editor.children())if(c instanceof EditBox box&&box.getMessage().getString().equals("整段路面 Y"))box.setValue(Double.toString(y));
                press("锁定 Y");editor.keyPressed(GLFW.GLFW_KEY_PAGE_UP,0,0);
                if(editor.draft.stations().stream().anyMatch(st->Math.abs(st.center().y()-y-1)>1e-6))throw new IllegalStateException("整段锁高或快捷键错误");
                next();
            }else if(step==3&&!editor.busy()&&ticks>12){
                press("匝道");quickList(true);quickList(false);
                press("定向连接");for(var mode:RampOptions.Connection.values())if(!enabled(mode.label()))throw new IllegalStateException("connection choice missing "+mode);
                press("定向连接");
                point(lane(0,49));point(lane(1,80));
                if(editor.draft==null||editor.jobStart().distance(lane(0,49))>.15||editor.jobEnd().distance(lane(1,80))>.15)throw new IllegalStateException("驶出或汇入车道未吸附 / "+editor.message());
                next();
            }else if(step==4&&enabled("添加控制点")&&ticks>18){
                capture("sr15-ramp-properties.png");
                var first=previewPoint(.35);press("添加控制点");point(first);editor.keyPressed(GLFW.GLFW_KEY_ESCAPE,0,0);
                press("控制点标高");
                firstControlCount=1;expectControls(1);press("返回绘制属性");next();
            }else if(step==5&&enabled("添加控制点")&&ticks>18){
                capture("sr15-ramp-one-control.png");
                press("控制点标高");expectControls(1);
                var first=submittedControls().get(0);raisedControl=first.add(new Point3(0,2.125,0));
                field("控制点世界 Y").setValue(Double.toString(raisedControl.y()));
                press("应用标高");expectControls(1);press("返回绘制属性");next();
            }else if(step==6&&enabled("添加控制点")&&ticks>18){
                press("添加控制点");point(previewPoint(.65));editor.keyPressed(GLFW.GLFW_KEY_ESCAPE,0,0);
                press("控制点标高");
                expectControls(2);
                press("返回绘制属性");next();
            }else if(step==7&&enabled("建造")&&ticks>18){
                press("控制点标高");expectControls(2);
                press("删除此控制点");expectControls(1,false);press("返回绘制属性");next();
            }else if(step==8&&enabled("添加控制点")&&ticks>18){
                press("控制点标高");expectControls(1);press("返回绘制属性");
                press("添加控制点");point(previewPoint(.65));editor.keyPressed(GLFW.GLFW_KEY_ESCAPE,0,0);
                press("控制点标高");expectControls(2);press("返回绘制属性");next();
            }else if(step==9&&enabled("建造")&&ticks>18){
                capture("sr15-ramp-control-points.png");
                press("重选汇入点");point(lane(1,85));
                if(editor.jobEnd().distance(lane(1,85))>.15||editor.jobStart().distance(lane(0,49))>.15)throw new IllegalStateException("汇入口重选失败");
                next();
            }else if(step==10&&enabled("建造")&&ticks>18){
                press("控制点标高");
                expectControls(firstControlCount+1);
                var rampRows=editor.lanePreviewRoads.values().stream().filter(s->s.segment().edge().profile().roadClass()==CrossSection.RoadClass.RAMP)
                    .flatMap(s->s.ribbon().stations().stream()).toList();
                if(rampRows.isEmpty()&&editor.draft!=null)rampRows=editor.draft.stations();
                if(rampRows.stream().noneMatch(row->row.center().distance(raisedControl)<.12))throw new IllegalStateException("authored control Y lost in server preview");
                press("返回绘制属性");press("建造");next();
            }else if(step==11&&ticks>20&&CityEditor.surfaces().stream().anyMatch(s->s.segment().edge().profile().roadClass()==CrossSection.RoadClass.RAMP)){
                if(editor.children().stream().anyMatch(c->c instanceof Button b&&b.getMessage().getString().contains("确认地形")))
                    throw new IllegalStateException("ramp build added an extra confirmation page");
                Files.writeString(Path.of("road-tools-smoke.txt"),"PASS fixed absolute Y, draft refresh, PageUp; independent 4/4/3 ramp choices; one click gives exactly one UI/request control; repeated previews preserve counts; height edit, delete and reinsert; arrival repick preserves authored controls; direct editor build. Server: "+editor.message());
                step=-1;mc.stop();
            }
        }catch(Exception ex){
            step=-1;try{Files.writeString(Path.of("road-tools-smoke.txt"),"FAIL "+ex);}catch(Exception ignored){}mc.stop();
        }
    }
}
