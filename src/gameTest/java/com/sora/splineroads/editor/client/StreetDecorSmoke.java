package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.*;
import com.sora.splineroads.graph.Point3;
import java.util.UUID;
import net.minecraft.client.*;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class StreetDecorSmoke {
    private static EditorScreen ui;
    private static int phase,ticks,index;
    private static Point3 origin;
    private static StreetDecor before;
    private static int seatType;
    private static final StreetDecor.Kind[] SEATS={StreetDecor.Kind.BENCH,StreetDecor.Kind.BUS_SHELTER,StreetDecor.Kind.PICNIC_TABLE};
    private static Point3 sample(StreetDecor.Kind kind){
        var offset=switch(kind){
            case CUSTOM,SURFACE_BLOCK -> throw new IllegalArgumentException("not a built-in furniture sample");
            case BUS_SHELTER -> new Point3(-2,0,0);
            case MANHOLE -> new Point3(.8,0,-1.8);
            case DRAIN -> new Point3(2.2,0,-1.8);
            case HYDRANT -> new Point3(1.45,0,-.4);
            case BIN -> new Point3(2.6,0,-.4);
            case DRINKING_FOUNTAIN -> new Point3(-3.2,0,3);
            case WORK_STAND -> new Point3(-1,0,3);
            case BENCH -> new Point3(2,0,1.4);
            case PICNIC_TABLE -> new Point3(4.9,0,3.4);
            case BOOM_GATE -> new Point3(-4,0,-4);
        };
        return origin.add(offset);
    }
    private static void next(){phase++;ticks=0;}
    private static void press(String label){
        var button=ui.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
            .filter(b->b.active&&b.getMessage().getString().equals(label)).findFirst().orElseThrow(()->new IllegalStateException("missing control "+label));
        double s=ui.height/506d;
        ui.mouseClicked((button.getX()+button.getWidth()*.5)*s,(button.getY()+button.getHeight()*.5)*s,0);
    }
    private static void clickAt(int index){
        var xy=ui.project(sample(StreetDecor.Kind.FURNITURE.get(index)));
        if(xy==null)throw new IllegalStateException("sample outside viewport");
        ui.mouseClicked(xy[0],xy[1],0);ui.mouseReleased(xy[0],xy[1],0);
    }
    private static void visit(StreetDecor.Kind kind,net.minecraft.world.item.ItemStack hand){
        var mc=Minecraft.getInstance();
        var item=StreetDecorStore.client(mc.level).objects().stream().filter(it->it.kind==kind).findFirst().orElseThrow();
        var center=new net.minecraft.world.phys.Vec3(item.foot.x(),item.foot.y()+.96,item.foot.z());
        var seat=item.seats().isEmpty()?new StreetDecor.Seat(center,0):item.seats().get(0);
        var at=seat.at().add(net.minecraft.world.phys.Vec3.directionFromRotation(0,seat.yaw()).scale(kind==StreetDecor.Kind.PICNIC_TABLE?-2.1:2.1));
        var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
        server.execute(()->{
            var p=server.getPlayerList().getPlayer(id);p.setGameMode(GameType.SURVIVAL);
            p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,hand);
            double floor=item.foot.y();
            var to=seat.at().subtract(at.x,floor+p.getEyeHeight(net.minecraft.world.entity.Pose.STANDING),at.z);
            p.teleportTo(p.serverLevel(),at.x,floor,at.z,(float)Math.toDegrees(Math.atan2(-to.x,to.z)),
                (float)-Math.toDegrees(Math.atan2(to.y,to.horizontalDistance())));
        });
    }
    private static void clickUse(StreetDecor.Kind expected){
        var mc=Minecraft.getInstance();var target=StreetDecorInteraction.target(mc.player);
        if(target==null||target.item().kind!=expected||mc.player.isCreative())throw new IllegalStateException("Survival target "+expected+" / "+target);
        KeyMapping.click(mc.options.keyUse.getKey());
    }
    private static void shot(String name){
        var mc=Minecraft.getInstance();Screenshot.grab(mc.gameDirectory,name+".png",mc.getMainRenderTarget(),m->{});
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
        if(!Boolean.getBoolean("sr.streetDecorSmoke")||phase<0||e.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;
        if(++ticks>900)throw new IllegalStateException("Street decor timeout at "+phase+" / "+(ui==null?"":ui.message()));
        if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>25){
            mc.options.guiScale().set(1);mc.resizeDisplay();
            var name="SR-StreetDecor-"+UUID.randomUUID();
            var cfg=new LevelSettings(name,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
            next();mc.createWorldOpenFlows().createFreshLevel(name,cfg,new WorldOptions(42,false,false),r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());return;
        }
        if(phase==1&&mc.player!=null&&mc.screen==null&&mc.player.onGround()){
            origin=new Point3(mc.player.getX()+5,mc.player.getY(),mc.player.getZ());
            mc.player.setYRot(0);ui=new EditorScreen(mc);mc.setScreen(ui);ui.locateJob(origin);
            press("›");press("设施");next();
        }else if(phase==2&&ticks>8){
            shot("street-decor-catalog");press("其他设施");next();
        }else if(phase==3&&ticks>6&&!ui.busy()){
            if(StreetDecorStore.client(mc.level).objects().size()!=index)throw new IllegalStateException("model missing after placement "+index+" / "+ui.message());
            if(index<StreetDecor.Kind.FURNITURE.size()){
                press(StreetDecor.Kind.FURNITURE.get(index).label);
                if(index==1)press("15° ↷");
                clickAt(index++);ticks=0;
            }else{
                double x=ui.width*.5,y=ui.height*.5;
                ui.mouseClicked(x,y,2);ui.mouseDragged(x,y,2,0,-160);ui.mouseReleased(x,y,2);
                ui.mouseScrolled(x,y,7);next();
            }
        }else if(phase==4&&ticks>16){
            shot("street-decor-models");
            press("‹");press("选择");
            before=StreetDecorStore.client(mc.level).objects().stream().filter(item->item.kind==StreetDecor.Kind.HYDRANT).findFirst().orElseThrow();
            var xy=ui.project(before.foot.add(new Point3(0,.45,0)));ui.mouseClicked(xy[0],xy[1],0);ui.mouseReleased(xy[0],xy[1],0);
            if(!ui.selectedDecor.active())throw new IllegalStateException("selection missed the hydrant");
            next();
        }else if(phase==5&&ticks>8&&!ui.busy()){
            shot("street-decor-selected");press("15° ↷");phase=14;ticks=0;
        }else if(phase==14&&ticks>6&&!ui.busy()){
            var turned=StreetDecorStore.client(mc.level).get(before.id);
            if(turned.rotation!=(before.rotation+1)%24||!turned.foot.equals(before.foot))throw new IllegalStateException("rotation not synced");
            var from=before.foot.add(new Point3(0,.45,0));var a=ui.project(from);var b=ui.project(from.add(new Point3(1,0,-.6)));
            ui.mouseClicked(a[0],a[1],0);ui.mouseDragged(b[0],b[1],0,b[0]-a[0],b[1]-a[1]);ui.mouseReleased(b[0],b[1],0);next();
        }else if(phase==15&&ticks>7&&!ui.busy()){
            var moved=StreetDecorStore.client(mc.level).get(before.id);
            if(moved.foot.distance(before.foot)<.85||moved.foot.distance(before.foot)>1.5||moved.rotation!=(before.rotation+1)%24)throw new IllegalStateException("drag not synced "+ui.message()+" "+moved.foot);
            shot("street-decor-moved");press("移除设施");next();
        }else if(phase==16&&ticks>7&&!ui.busy()){
            if(StreetDecorStore.client(mc.level).objects().size()!=StreetDecor.Kind.FURNITURE.size()-1||!ui.message().equals("已移除消防栓"))throw new IllegalStateException("remove failed: "+ui.message());
            ui.onClose();
            visit(SEATS[seatType],net.minecraft.world.item.ItemStack.EMPTY);
            phase=6;ticks=0;
        }else if(phase==6&&ticks>12){
            clickUse(SEATS[seatType]);next();
        }else if(phase==7&&mc.player.getVehicle() instanceof StreetSeat){
            if(SEATS[seatType]==StreetDecor.Kind.PICNIC_TABLE)mc.player.setYRot(mc.player.getYRot()+115);
            mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);next();
        }else if(phase==8&&ticks>10){
            shot("street-decor-seated-"+SEATS[seatType].name().toLowerCase(java.util.Locale.ROOT));mc.options.keyShift.setDown(true);next();
        }else if(phase==9&&!mc.player.isPassenger()){
            mc.options.keyShift.setDown(false);
            mc.options.setCameraType(CameraType.FIRST_PERSON);
            if(++seatType<SEATS.length){visit(SEATS[seatType],net.minecraft.world.item.ItemStack.EMPTY);phase=6;ticks=0;return;}
            visit(StreetDecor.Kind.WORK_STAND,net.minecraft.world.item.ItemStack.EMPTY);next();
        }else if(phase==10&&ticks>12){
            clickUse(StreetDecor.Kind.WORK_STAND);next();
        }else if(phase==11&&mc.screen instanceof net.minecraft.client.gui.screens.inventory.CraftingScreen&&ticks>7){
            shot("street-decor-workbench");mc.screen.onClose();
            visit(StreetDecor.Kind.DRINKING_FOUNTAIN,new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.GLASS_BOTTLE));next();
        }else if(phase==12&&ticks>12){
            clickUse(StreetDecor.Kind.DRINKING_FOUNTAIN);next();
        }else if(phase==13&&mc.player.getMainHandItem().is(net.minecraft.world.item.Items.POTION)&&ticks>6){
            if(net.minecraft.world.item.alchemy.PotionUtils.getPotion(mc.player.getMainHandItem())!=net.minecraft.world.item.alchemy.Potions.WATER)
                throw new IllegalStateException("wrong bottled fluid");
            shot("street-decor-water");System.out.println("STREET DECOR PASS: all models, selection-tool pick, rotate, drag and removal, three survival seating heights, sneak dismount, crafting menu, bottled water");
            phase=-1;mc.stop();
        }
    }
}
