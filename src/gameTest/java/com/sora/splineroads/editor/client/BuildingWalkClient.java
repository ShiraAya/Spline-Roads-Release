package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.*;
import com.sora.splineroads.graph.Point3;
import java.util.*;
import net.minecraft.client.KeyMapping;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import static com.sora.splineroads.editor.client.CustomFacilityClient.*;

/** Place using the actual menu, then steer vanilla standing/survival movement with the Forward key. */
final class BuildingWalkClient {
    private static final Point3 target=new Point3(28,-60,22);
    private static final List<FacilityBuildingWalk.Target> route=FacilityBuildingWalk.route();
    private static int phase,ticks,waypoint,wait;
    private static String name;
    private static Point3 foot;
    private static Vec3 world(double x,double z){
        return new Vec3(x/16,0,z/16).yRot((float)Math.toRadians(-15)).add(foot.x(),foot.y(),foot.z());
    }
    private static Vec3 local(){
        return mc.player.position().subtract(foot.x(),foot.y(),foot.z()).yRot((float)Math.toRadians(15)).scale(16);
    }
    static void start(){
        name=com.sora.splineroads.editor.models.FacilityCatalog.current().byId().values().stream().anyMatch(m->m.name.equals("Walk-5"))?"Walk-5":"Komachi-ya";
        server(p->{time(p,6000);p.teleportTo(p.serverLevel(),target.x(),target.y()+1,target.z()-7,0,8);});
        phase=1;
    }
    private static void next(){phase++;ticks=0;}
    static void tick()throws Exception{
        if(++ticks>650)throw new AssertionError("building timeout phase="+phase+" waypoint="+waypoint+" pos="+(foot==null?"":local()));
        if(phase==1&&ticks>30){KeyMapping.click(CityEditor.OPEN.getKey());next();}
        else if(phase==2&&mc.screen instanceof EditorScreen ed&&ticks>8){
            ui=ed;ui.locateJob(target);double x=ui.width*.5,y=ui.height*.5;
            ui.mouseClicked(x,y,2);ui.mouseDragged(x,y,2,0,-160);ui.mouseReleased(x,y,2);ui.locateJob(target);
            press("›");press("设施");press("其他设施");press("自定义");press(name);press("15° ↷");point(target);next();
        }else if(phase==3&&ticks>10){
            var ghost=ui.customGhost();
            if(ghost==null||ghost.foot.distance(target)>.3){if(ticks%8==0)point(target.add(new Point3(.015,0,0)));return;}
            check(ghost.model.name.equals(name)&&ghost.rotation==1,"candidate preview");foot=ghost.foot;
            shot("08-building-preview");click();next();
        }else if(phase==4&&ticks>10&&!ui.busy()){
            var placed=StreetDecorStore.client(mc.level).objects().stream().filter(i->i.model!=null&&i.model.name.equals(name)&&i.foot.equals(foot)).findFirst().orElseThrow();
            check(placed.rotation==1,"candidate placement rotation");
            ui.onClose();mc.options.hideGui=false;
            var pos=world(0,-150);server(p->{
                p.setGameMode(GameType.SURVIVAL);p.getAbilities().flying=false;p.onUpdateAbilities();
                p.teleportTo(p.serverLevel(),pos.x,foot.y()+.05,pos.z,15,-12);
            });next();
        }else if(phase==5&&ticks>28){shot("09-building-entry");next();}
        else if(phase==6){
            if(wait>0){wait--;return;}
            var t=route.get(waypoint);var goal=world(t.x(),t.z());
            double dx=goal.x-mc.player.getX(),dz=goal.z-mc.player.getZ(),distance=Math.hypot(dx,dz);
            if(distance<.065&&mc.player.onGround()){
                mc.options.keyUp.setDown(false);
                if(t.floor()>=0){
                    double y=mc.player.getY()-foot.y();
                    check(Math.abs(y-FacilityBuildingWalk.height(t.floor()))<.06,"wrong height at floor "+t.floor()+" pos="+local());
                    check(!mc.player.getAbilities().flying&&!mc.player.isShiftKeyDown()&&!mc.player.noPhysics,"walking mode");
                    System.out.printf(Locale.ROOT,"WALK_CLIENT angle=15 floor=%d height=%.3f waypoint=%d actual_player=%s%n",t.floor(),y,waypoint,mc.player.getUUID());
                    shot("10-walk-"+waypoint+"-floor-"+t.floor());wait=6;
                }
                if(++waypoint==route.size()){next();return;}
                ticks=0;return;
            }
            mc.player.setYRot((float)Math.toDegrees(Math.atan2(-dx,dz)));
            mc.player.setXRot(12);
            mc.options.keyUp.setDown(distance>.24||ticks%3==0);
        }else if(phase==7&&ticks>10){
            pass(name+" placed at 15 degrees. Standing survival player walked from the street through the door to every floor and returned outside.");
        }
    }
    private BuildingWalkClient(){}
}
