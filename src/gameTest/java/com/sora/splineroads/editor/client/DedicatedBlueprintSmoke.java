package com.sora.splineroads.editor.client;

import java.nio.file.*;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerStatusPinger;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** A normal Forge multiplayer client connects to the loopback release server and draws a new saved section. */
@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class DedicatedBlueprintSmoke {
    private static final int PORT=Integer.getInteger("sr.dedicatedSmokePort",0);
    private static final String REOPEN=System.getProperty("sr.dedicatedRoad","");
    private static int phase,ticks;
    private static EditorScreen screen;
    private static final ServerStatusPinger pinger=new ServerStatusPinger();
    private static ServerData destination;
    private static List<String> source;
    private static double ax,az,ay;
    private static void next(){phase++;ticks=0;}
    private static boolean click(String title){
        for(var child:screen.children())if(child instanceof Button b&&b.active&&b.getMessage().getString().equals(title)){
            double scale=screen.height/506.;screen.mouseClicked((b.getX()+b.getWidth()/2.)*scale,(b.getY()+b.getHeight()/2.)*scale,0);return true;
        }return false;
    }
    private static void field(String title,String text){
        for(var child:screen.children())if(child instanceof EditBox box&&box.getMessage().getString().equals(title)){box.setValue(text);return;}
        throw new IllegalStateException("missing field "+title);
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event){
        if(PORT<=0||phase<0||event.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;
        try{
            if(mc.screen instanceof DisconnectedScreen lost)throw new IllegalStateException(lost.getNarrationMessage().getString());
            if(++ticks>900)throw new IllegalStateException("connection or server reply timed out in phase "+phase+" screen="+mc.screen+" status="+(screen==null?"":screen.message()));
            if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>30){
                if(destination==null){
                    source=Files.readAllLines(Path.of("qa-blueprint-source.txt"));String address="127.0.0.1:"+PORT;
                    destination=new ServerData("SR isolated Forge",address,false);destination.ping=-1;
                    pinger.pingServer(destination,()->{});
                }
                pinger.tick();
                if(destination.ping>=0||ticks>=150){
                    pinger.removeAll();next();
                    ConnectScreen.startConnecting(mc.screen,mc,ServerAddress.parseString(destination.ip),destination,false);
                }
            }else if(phase==1&&mc.player!=null&&mc.player.isCreative()&&mc.player.onGround()&&ticks>30){
                if(mc.getSingleplayerServer()!=null)throw new IllegalStateException("expected a dedicated server");
                if(!REOPEN.isEmpty()){
                    var target=CityEditor.surface(java.util.UUID.fromString(REOPEN));
                    if(target==null)return;
                    var edge=target.segment().edge();var band=edge.profile().bands().get(0);
                    if(!edge.profile().id().equals(source.get(1))||edge.profile().version()!=2||band.width()!=1.75||
                        !band.material().equals("minecraft:bricks")||!edge.gantries().isEmpty()||!edge.owner().equals(mc.player.getUUID()))
                        throw new IllegalStateException("reopened road lost its cross-section or owner");
                    Files.writeString(Path.of("dedicated-restart-result.txt"),"PASS reopened "+edge.id()+" owner="+edge.owner()+" profile="+edge.profile().id()+" v2 / 1.75 m / minecraft:bricks / 0 gantries");
                    phase=-1;mc.stop();return;
                }
                screen=new EditorScreen(mc);mc.setScreen(screen);
                if(!click("预设"))throw new IllegalStateException("preset library unavailable");
                for(int i=0;!click(source.get(0)+" v2");i++)if(i>100||!click("下一页"))throw new IllegalStateException("personal section missing on server");
                if(!click("+0.0 m  ·  自动")||!click("精确坐标"))throw new IllegalStateException("precise entry unavailable");
                ax=mc.player.getBlockX()+12.5;ay=mc.player.getBlockY()+7;az=mc.player.getBlockZ()+8.5;
                field("起点 X Y Z",ax+" "+ay+" "+az);field("终点 X Y Z",(ax+22)+" "+ay+" "+az);
                if(!click("预览"))throw new IllegalStateException("preview missing");next();
            }else if(phase==2&&click("建造")){next();}
            else if(phase==3){
                var built=CityEditor.surfaces().stream().map(CityEditor.Surface::segment)
                    .filter(s->s.edge().profile().id().equals(source.get(1))&&s.start().position().x()==ax&&s.start().position().y()==ay&&s.start().position().z()==az).findFirst().orElse(null);
                if(built==null)return;
                var e=built.edge();var first=e.profile().bands().get(0);
                if(e.profile().version()!=2||first.width()!=1.75||!first.material().equals("minecraft:bricks")||!e.gantries().isEmpty()||!e.owner().equals(mc.player.getUUID()))
                    throw new IllegalStateException("incorrect authoritative section or owner");
                Files.writeString(Path.of("dedicated-blueprint-result.txt"),"PASS remote Forge server, local profile="+e.profile().id()+" version=2 width=1.75 material=minecraft:bricks gantries=0 road="+e.id()+" owner="+e.owner()+" position="+ax+","+ay+","+az);
                phase=-1;screen.onClose();mc.stop();
            }
        }catch(Exception ex){phase=-1;try{Files.writeString(Path.of(REOPEN.isEmpty()?"dedicated-blueprint-result.txt":"dedicated-restart-result.txt"),"FAIL "+ex);}catch(Exception ignored){}ex.printStackTrace();mc.stop();}
    }
    private DedicatedBlueprintSmoke(){}
}
