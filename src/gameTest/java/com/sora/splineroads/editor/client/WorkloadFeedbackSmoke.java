package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.BusSignalWorldTests;
import com.sora.splineroads.graph.Point3;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.*;
import net.minecraft.world.level.GameType;

/** Drive the real drawing screen and assert that the server job and client notice agree. */
public final class WorkloadFeedbackSmoke {
    private static EditorScreen editor;
    private static int phase,ticks,ready;
    private static Point3 start;
    private static CompletableFuture<?> task;
    public static void begin(Minecraft mc,Point3 center){
        var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
        start=center.add(new Point3(0,3,26));phase=0;ticks=ready=0;
        task=server.submit(()->{
            var level=server.overworld();var player=server.getPlayerList().getPlayer(id);
            player.setGameMode(GameType.CREATIVE);player.teleportTo(level,start.x(),start.y()+4,start.z(),0,30);
            for(int x=-1;x<=2;x++)for(int z=-1;z<=1;z++)level.getChunk(((int)start.x()>>4)+x,((int)start.z()>>4)+z);
        });
    }
    private static Object field(String name)throws ReflectiveOperationException{
        var f=EditorScreen.class.getDeclaredField(name);f.setAccessible(true);return f.get(editor);
    }
    private static void prepare(int meters)throws ReflectiveOperationException{
        // Supply deterministic world picks, then use the ordinary editor validation/packet path.
        var a=EditorScreen.class.getDeclaredField("start");a.setAccessible(true);a.set(editor,start);
        var b=EditorScreen.class.getDeclaredField("end");b.setAccessible(true);b.set(editor,start.add(new Point3(meters,0,0)));
        var method=EditorScreen.class.getDeclaredMethod("prepare");method.setAccessible(true);method.invoke(editor);
        ticks=ready=0;
    }
    private static void capture(Minecraft mc,String name)throws Exception{
        try(var pixels=Screenshot.takeScreenshot(mc.getMainRenderTarget())){pixels.writeToFile(Path.of(name));}
    }
    public static boolean step(Minecraft mc)throws Exception{
        if(++ticks>420)throw new IllegalStateException("Workload preview timed out in "+phase+": "+(editor==null?"":editor.message()));
        if(phase==0&&task.isDone()){
            task.join();editor=new EditorScreen(mc);mc.setScreen(editor);prepare(12);phase=1;
        }else if(phase==1&&field("token")!=null&&++ready>=5){
            if(field("queuedDraft")!=null||!editor.message().contains("Enter"))throw new IllegalStateException("Short preview did not offer immediate construction: "+editor.message());
            capture(mc,"round16-short-build-preview.png");System.out.println("WORKLOAD SHORT direct token: "+editor.message());
            prepare(2048);phase=2;
        }else if(phase==2&&field("queuedDraft") instanceof UUID job&&++ready>=5){
            var message=editor.message();var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
            task=server.submit(()->{
                var reason=BusSignalWorldTests.jobReason(server.getPlayerList().getPlayer(id),job);
                if(reason.isBlank()||!message.contains(reason))throw new IllegalStateException("Queue reason failed real packet round trip: "+reason+" / "+message);
                System.out.println("WORKLOAD LONG server="+reason+" / client="+message);
            });
            capture(mc,"round16-long-build-preview.png");phase=3;
        }else if(phase==3&&task.isDone()){task.join();editor.onClose();return true;}
        return false;
    }
    private WorkloadFeedbackSmoke(){}
}
