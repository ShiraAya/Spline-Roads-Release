package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class GantrySidewalkSmoke {
    private static int phase,ticks;
    private static CompletableFuture<UUID> ready;
    private static boolean contact(ServerPlayer p,Point3 foot){
        var box=new AABB(foot.x()-.08,foot.y()+1.3,foot.z()-.08,foot.x()+.08,foot.y()+1.7,foot.z()+.08);
        return !p.serverLevel().noCollision(p,box);
    }
    private static void checkFeet(ServerPlayer p,RoadGraph.Segment road,double meter,boolean migrated){
        var profile=road.edge().profile();var st=road.ribbon().station(meter);
        for(int side:new int[]{-1,1}){
            var walk=profile.bands().get(side<0?0:profile.bands().size()-1);
            if(walk.kind()!=CrossSection.Kind.WALK)throw new AssertionError("Expected two sidewalks");
            double inner=profile.width()/2-walk.width();
            var curb=st.at(side*(inner+.78));var outer=st.at(side*(profile.width()/2+1.3));
            boolean actualCurb=contact(p,curb),actualOuter=contact(p,outer);
            if(actualCurb!=migrated||actualOuter==migrated)
                throw new AssertionError("station "+meter+" side "+side+" curb="+actualCurb+" outside="+actualOuter+" migrated="+migrated);
        }
    }
    private static RoadGraph.Segment installGate(ServerPlayer p,GraphStorage store,RoadGraph.Segment road,UUID edit,double meter){
        var t=new CompoundTag();var selected=new ListTag();var row=new CompoundTag();
        row.putUUID("Id",road.edge().id());row.putLong("Version",store.graph.versionOf(road.edge().id()));selected.add(row);
        t.putString("Op","gantry");t.put("Selected",selected);t.putString("Kind","SPEED");
        t.putDouble("Station",meter);t.putDouble("Height",5.6);t.putDouble("Visible",192);
        t.putString("MainText","80");t.putString("SubText","40");
        if(edit!=null)t.putUUID("FixtureId",edit);
        var change=EditorServer.changes(p,store,t);
        FourthRoundTests.commit(p,store,change.before(),change.after());
        return store.graph.segment(road.edge().id());
    }
    private static UUID build(ServerPlayer p){
        var level=p.serverLevel();level.setDayTime(6000);level.setWeatherParameters(60000,0,false,false);
        var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("o6_green_walk")).findFirst().orElseThrow();
        var bands=new ArrayList<>(profile.bands());
        for(int i:List.of(0,bands.size()-1)){
            var b=bands.get(i);bands.set(i,new CrossSection.Band(b.id(),b.kind(),b.direction(),5,b.height(),b.material()));
        }
        profile=new CrossSection("gantry_sidewalk_review",1,bands);
        var origin=new Point3(p.getBlockX()+.5,p.getBlockY(),p.getBlockZ()-48+.5);
        var road=FourthRoundTests.arm(new RoadGraph.Node(UUID.randomUUID(),origin),0,128,p.getUUID(),profile);
        var oldId=UUID.randomUUID();var tag=GraphStorage.gantry(new Gantries.Gantry(oldId,road.ribbon().station(16).center(),5.6,Gantries.Kind.SIGN,false,"旧路牌","",192));
        tag.remove("SidewalkFeet");var stored=GraphStorage.gantry(tag);
        road=new RoadGraph.Segment(road.start(),road.end(),road.edge().withGantries(List.of(stored)));
        var store=GraphStorage.in(level);
        FourthRoundTests.commit(p,store,List.of(),List.of(road));
        checkFeet(p,road,16,false);
        road=installGate(p,store,road,null,72);
        checkFeet(p,road,16,false);checkFeet(p,road,72,true);
        road=installGate(p,store,road,oldId,16);
        checkFeet(p,road,16,true);checkFeet(p,road,72,true);
        if(road.edge().gantries().stream().anyMatch(g->!g.sidewalkFeet()))throw new AssertionError("Gantry migration lost");
        var station=road.ribbon().station(72).center();
        p.setGameMode(GameType.SPECTATOR);p.teleportTo(level,station.x()+1,station.y()+10,station.z()-32,1.8f,13f);
        return road.edge().id();
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event)throws Exception{
        if(!Boolean.getBoolean("sr.gantrySidewalkSmoke")||phase<0||event.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;
        if(++ticks>1200)throw new AssertionError("Gantry sidewalk scene timed out at "+phase);
        if(phase==0&&mc.screen!=null&&mc.getOverlay()==null&&ticks>25){
            mc.options.hideGui=true;mc.options.fov().set(64);mc.options.renderDistance().set(8);
            String name="SR-GantrySidewalk-"+UUID.randomUUID();
            var settings=new LevelSettings(name,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
            phase++;ticks=0;mc.createWorldOpenFlows().createFreshLevel(name,settings,new WorldOptions(42,false,false),r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
        }else if(phase==1&&mc.player!=null&&mc.player.onGround()&&mc.screen==null){
            var server=mc.getSingleplayerServer();var id=mc.player.getUUID();
            ready=server.submit(()->build(server.getPlayerList().getPlayer(id)));phase++;ticks=0;
        }else if(phase==2&&ready.isDone()){
            ready.join();phase++;ticks=0;
        }else if(phase==3&&ticks>70){
            try(var img=Screenshot.takeScreenshot(mc.getMainRenderTarget())){img.writeToFile(Path.of("gantry-sidewalk.png"));}
            System.out.println("GANTRY SIDEWALK PASS: actual editor gantry changes, both curb contacts, legacy feet preserved then migrated, both outer contacts removed.");
            phase=-1;mc.stop();
        }
    }
}
