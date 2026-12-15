package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.*;
import com.sora.splineroads.editor.models.FacilityCatalog;
import com.sora.splineroads.graph.Point3;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.KeyMapping;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import static com.sora.splineroads.editor.client.CustomFacilityClient.*;

final class LargeFacilityClient {
    private static final int[] counts={257,1000};
    private static final Point3 center=new Point3(8,-60,-3);
    private static final UUID[] ids=new UUID[2];
    private static final Path record=Path.of("large-placement-ids.txt");
    private static int phase,ticks,index;
    private static String mode;
    private static Point3 at;
    private static long start;
    private static final List<Long> frames=new ArrayList<>();
    static void start(String stage)throws Exception{
        mode=stage;
        server(p->{LargeFacilityChecks.previous(p);time(p,6000);});
        if(mode.equals("many-reopen")){
            var lines=Files.readAllLines(record);
            for(int i=0;i<2;i++)ids[i]=UUID.fromString(lines.get(i));
            phase=8;
        }else{
            KeyMapping.click(CityEditor.OPEN.getKey());
            phase=1;
        }
    }
    private static void next(){phase++;ticks=0;}
    private static StreetDecor item(){return StreetDecorStore.client(mc.level).get(ids[index]);}
    private static void aim(ServerPlayer p, StreetDecor s){
        var offset=new Vec3(0,0,-8).yRot((float)Math.toRadians(-s.rotation*15));
        p.getAbilities().flying=true;p.onUpdateAbilities();
        p.teleportTo(p.serverLevel(),s.foot.x()+offset.x,s.foot.y()+1,s.foot.z()+offset.z,s.rotation*15,6);
    }
    static void renderSample(){
        if(phase==9&&ticks>=20&&ticks<85)frames.add(mc.getFrameTimeNs());
    }
    private static void importTimings()throws Exception{
        var dir=Files.createTempDirectory(Path.of("."),"import-timing-");
        for(int count:counts){
            var sample=Path.of("sr_facilities","Parts"+count+".bbmodel");
            var test=Files.copy(sample,dir.resolve(sample.getFileName()));
            var times=new ArrayList<Double>();
            for(int i=0;i<5;i++){
                long now=System.nanoTime();
                var cat=FacilityCatalog.load(dir);
                times.add((System.nanoTime()-now)/1e6);
                check(cat.byId().size()==1&&cat.errors().isEmpty(),"isolated import");
            }
            Collections.sort(times);
            System.out.printf(Locale.ROOT,"MANY count=%d import_single_ms_min_median_max=%.2f/%.2f/%.2f n=5%n",
                    count,times.get(0),times.get(2),times.get(4));
            Files.delete(test);
        }
        Files.delete(dir);
    }
    static void tick()throws Exception{
        if(++ticks>900)throw new AssertionError("large fixture timeout at "+phase);
        if(phase==1&&mc.screen instanceof EditorScreen editor&&ticks>8){
            ui=editor;ui.locateJob(center);
            double x=ui.width*.5,y=ui.height*.5;
            ui.mouseClicked(x,y,2);ui.mouseDragged(x,y,2,0,-165);ui.mouseReleased(x,y,2);
            ui.mouseScrolled(x,y,5);ui.locateJob(center);
            press("›");press("设施");press("其他设施");press("自定义");next();
        }else if(phase==2&&ticks>8){
            start=System.nanoTime();press("重新读取模型");
            System.out.printf(Locale.ROOT,"MANY reload_all_7_models_ms=%.2f%n",(System.nanoTime()-start)/1e6);
            importTimings();
            var cat=FacilityCatalog.current();
            check(cat.errors().isEmpty()&&cat.byId().size()==7,"bad catalog: "+cat.errors());next();
        }else if(phase==3&&ticks>8){
            if(index==0)shot("02-fix-catalog");else press("自定义");
            start=System.nanoTime();press("Parts"+counts[index]);
            if(index==1)for(int r=0;r<3;r++)press("15° ↷");
            at=center.add(new Point3(index==0?-4:4,0,0));point(at);next();
        }else if(phase==4&&ticks>10){
            var preview=ui.customGhost();
            if(preview==null||preview.foot.distance(at)>.3){
                if(ticks%8==0)point(at.add(new Point3(ticks%16==0?.02:-.02,0,0)));
                return;
            }
            check(preview.model.cubes.size()==counts[index],"incomplete preview");
            at=preview.foot;
            shot("03-preview-"+counts[index]);start=System.nanoTime();click();next();
        }else if(phase==5&&!ui.busy()){
            var placed=StreetDecorStore.client(mc.level).objects().stream()
                    .filter(s->s.model!=null&&s.model.name.equals("Parts"+counts[index])&&s.foot.distance(at)<1e-5).findFirst();
            if(placed.isEmpty())return;
            System.out.printf(Locale.ROOT,"MANY count=%d place_to_client_echo_ms=%.2f%n",counts[index],(System.nanoTime()-start)/1e6);
            var s=placed.get();ids[index]=s.id;server(p->LargeFacilityChecks.placed(p,s,counts[index],index*3));
            if(++index<2){phase=3;ticks=0;return;}
            Files.writeString(record,ids[0]+"\n"+ids[1]+"\n");ui.onClose();mc.options.hideGui=true;
            index=0;phase=8;ticks=0;
        }else if(phase==8&&ticks>24){
            var s=item();check(s!=null&&s.model!=null,"model not restored");
            server(p->{LargeFacilityChecks.placed(p,s,counts[index],index*3);aim(p,s);});mc.options.hideGui=true;frames.clear();next();
        }else if(phase==9&&ticks>85){
            if(!frames.isEmpty()){
                Collections.sort(frames);
                System.out.printf(Locale.ROOT,"MANY count=%d frame_ms_median_p95=%.2f/%.2f n=%d%n",
                        counts[index],frames.get(frames.size()/2)/1e6,frames.get((frames.size()-1)*95/100)/1e6,frames.size());
            }
            shot((mode.equals("many-reopen")?"05-reopen-":"04-placed-")+counts[index]);
            if(++index<2){phase=8;ticks=0;}else next();
        }else if(phase==10&&ticks>12){
            pass(mode+" completed, complete 257 and 1000 cubes, late parts collidable and pickable, 4 small assets and legacy objects");
        }
    }
    private LargeFacilityClient(){}
}
