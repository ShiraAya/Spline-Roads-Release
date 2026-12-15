package com.sora.splineroads.editor;

import java.util.*;
import java.nio.file.*;
import com.sora.splineroads.editor.models.FacilityCatalog;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.*;


/** Check the actual saved/synced identity, selected late parts, and a neighboring empty gap. */
public final class LargeFacilityChecks {
    static void over4096(Path fixtures)throws Exception{
        var root=Files.createTempDirectory(Path.of("."),"many-cube-import-");
        var folder=Files.createDirectory(root.resolve("5000"));
        Files.copy(fixtures.resolve("bedrock/fixture.png"),folder.resolve("part.png"));
        var cubes=new StringJoiner(",");
        for(int i=0;i<5000;i++){
            int x=i==4999?-91:i%50, y=i==4999?14:i/50;
            cubes.add("{\"origin\":["+x+","+y+",0],\"size\":[1,1,1]}");
        }
        Files.writeString(folder.resolve("part.json"),"{\"minecraft:geometry\":[{\"description\":{\"texture_width\":32,\"texture_height\":32},"
                +"\"bones\":[{\"name\":\"root\",\"cubes\":["+cubes+"]}]}]}");
        long start=System.nanoTime();
        var catalog=FacilityCatalog.load(root);
        if(catalog.byId().size()!=1)throw new AssertionError(catalog.errors());
        var model=catalog.byId().values().iterator().next();
        var geometry=model.collision(0);
        int[] full={0},tail={0};
        geometry.visit(geometry.bounds().inflate(.01),box->full[0]++);
        geometry.visit(AABB.ofSize(new Vec3(90.5/16,14.5/16,.5/16),.01,.01,.01),box->tail[0]++);
        if(model.cubes.size()!=5000||full[0]!=5000||tail[0]!=1)throw new AssertionError("per-model collision count truncation");
        System.out.printf(Locale.ROOT,"MANY compact_bedrock=%d collision_cells=%d isolated_last_cell=%d import_and_query_ms=%.2f%n",
                model.cubes.size(),full[0],tail[0],(System.nanoTime()-start)/1e6);
    }
    static void extendedGeometry(Path fixtures)throws Exception{
        var root=Files.createTempDirectory(Path.of("."),"long-import-");
        var folder=Files.createDirectory(root.resolve("tilted"));
        Files.copy(fixtures.resolve("bedrock/fixture.png"),folder.resolve("part.png"));
        var bones=new StringJoiner(",");
        for(int i=0;i<600;i++)bones.add("{\"name\":\"b"+i+"\""+(i==0?"":",\"parent\":\"b"+(i-1)+"\"")+"}");
        bones.add("{\"name\":\"end\",\"parent\":\"b599\",\"cubes\":[{\"origin\":[0,0,0],"
                +"\"size\":[480,16,16],\"rotation\":[20,20,10]}]}");
        Files.writeString(folder.resolve("part.json"),"{\"minecraft:geometry\":[{\"description\":{\"texture_width\":32,"
                +"\"texture_height\":32},\"bones\":["+bones+"]}]}");
        var catalog=FacilityCatalog.load(root);
        if(catalog.byId().size()!=1)throw new AssertionError(catalog.errors());
        var model=catalog.byId().values().iterator().next();
        var geometry=model.collision(0);int[] contacts={0};
        geometry.visit(AABB.ofSize(model.cubes.get(0).center(),.04,.04,.04),b->contacts[0]++);
        if(geometry.bounds().getXsize()<=16||contacts[0]==0)throw new AssertionError("tilted geometry truncated");
        System.out.println("MANY 601 bones, 30m tilted piece, centre probe contacts="+contacts[0]);
    }
    public static void previous(ServerPlayer player) {
        int small=0;
        for(var item:StreetDecorStore.server(player.serverLevel()).objects()){
            if(item.model!=null&&item.model.cubes.size()==5){
                CustomFacilityChecks.collision(player,item.id);
                small++;
            }
        }
        if(small!=4)throw new AssertionError("expected four persisted small folder/ZIP/native placements: "+small);
    }
    public static void placed(ServerPlayer player, StreetDecor client, int count, int rotation) {
        var item=StreetDecorStore.server(player.serverLevel()).get(client.id);
        if(item==null||item.rotation!=rotation||!item.foot.equals(client.foot)||!item.modelId.equals(client.modelId)
                ||item.model==null||item.model.cubes.size()!=count||client.model.cubes.size()!=count)
            throw new AssertionError("lost server/client geometry or pose");
        var saved=StreetDecorStore.encode(item);
        if(saved.size()>8||!saved.getString("Model").equals(item.modelId))
            throw new AssertionError("unexpected geometry in sync payload: "+saved.getAllKeys());
        long start=System.nanoTime();
        for(int i=0;i<400;i++){
            probe(player,item,45,true);
            probe(player,item,36,false);
            probe(player,item,-45,count==1000);
        }
        System.out.printf(Locale.ROOT,"MANY probes count=%d rotation=%d ms_per_1200=%.2f persisted_and_synced=%s key=%s%n",
                count,15*rotation,(System.nanoTime()-start)/1e6,item.id,item.modelId);
    }
    private static void probe(ServerPlayer player, StreetDecor item, int x, boolean expected) {
        float yaw=(float)Math.toRadians(-item.rotation*15);
        var at=new Vec3(x/16d,1,1/16d).yRot(yaw).add(item.foot.x(),item.foot.y(),item.foot.z());
        var direction=new Vec3(0,0,.7).yRot(yaw);
        boolean pick=Double.isFinite(item.hit(at.subtract(direction),at.add(direction)));
        boolean contact=StreetDecorStore.contacts(List.of(),player.serverLevel(),AABB.ofSize(at,.02,.02,.02)).iterator().hasNext();
        if(pick!=expected||contact!=expected)throw new AssertionError("late-part probe failed at x="+x);
    }
}
