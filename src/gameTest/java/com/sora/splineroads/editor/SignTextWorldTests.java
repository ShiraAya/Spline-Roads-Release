package com.sora.splineroads.editor;

import com.sora.splineroads.SplineTools;
import com.sora.splineroads.graph.*;
import com.mojang.authlib.GameProfile;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

@GameTestHolder("sr_surface_feedback")
@PrefixGameTestTemplate(false)
public final class SignTextWorldTests {
    @GameTest(template="flat_plot",timeoutTicks=400)
    public static void quickToolPicksVerticalSignSavesAndUndoes(GameTestHelper h){
        var base=base(h,-1500,-1500);var level=h.getLevel();var store=GraphStorage.in(level);var player=player(h);
        var road=JunctionWorldTests.street(player.getUUID(),base.x()-16,base.y(),base.z(),base.x()+16,base.y(),base.z());
        var original=new Gantries.Gantry(UUID.randomUUID(),base,5.6,Gantries.Kind.SIGN,false,"旧路名","Old Road",256)
                .withPose(new FacilityTransform.Pose(new Point3(1.5,1.25,-2),5));
        road=new RoadGraph.Segment(road.start(),road.end(),road.edge().withGantries(List.of(original)));install(store,List.of(road));
        var label=Gantries.inscriptions(original,road.ribbon(),road.edge().profile()).get(0);
        var normal=new Point3(-Math.sin(label.yaw()),0,Math.cos(label.yaw()));var eye=label.center().add(normal.mul(8));
        aim(player,eye,label.center());
        var target=SignTextEdits.pick(store,eye,direction(eye,label.center()),32);
        h.assertTrue(target!=null&&target.kind()==SignTextEdits.Kind.GANTRY&&target.fixture().equals(original.id()),"Quick tool must hit rotated vertical sign faces");
        var wall=BlockPos.containing(eye.mix(label.center(),.4).x(),eye.y(),eye.mix(label.center(),.4).z());
        level.setBlock(wall,Blocks.STONE.defaultBlockState(),3);
        expect(h,()->open(player,store),"遮挡","Tool must not edit through native terrain");level.setBlock(wall,Blocks.AIR.defaultBlockState(),3);
        var stranger=player(h);aim(stranger,eye,label.center());
        expect(h,()->open(stranger,store),"所有者","Tool must retain road ownership");
        var reply=open(player,store);h.assertTrue(reply.getBoolean("SignTextOpen")&&reply.getList("Fields",Tag.TAG_COMPOUND).size()==2,"Quick dialog contains main and secondary text");
        var oldGeometry=store.spatial.get(road.edge().id());var oldTerrain=new HashMap<>(store.terrain);
        var request=save(reply,Map.of("main","滨海路🛣","sub","Coastal Road"));var saved=new CompoundTag();
        SignTextEdits.command(player,store,request,saved);h.assertTrue(saved.getBoolean("SignTextSaved"),"Text commit acknowledgment");
        var updated=store.graph.segment(road.edge().id());var sign=updated.edge().gantries().get(0);
        h.assertTrue(sign.text().equals("滨海路🛣")&&sign.secondary().equals("Coastal Road")&&sign.pose().equals(original.pose()),"Editing words preserves saved rotation and lift");
        h.assertTrue(store.spatial.get(road.edge().id()).decks()==oldGeometry.decks()&&store.terrain.equals(oldTerrain),"Text saves reuse collision decks and retain terrain ownership");
        h.assertTrue(GraphStorage.read(store.save(new CompoundTag())).graph.segment(road.edge().id()).equals(updated),"Text and transform survive world persistence");
        var undo=store.history.pending(player.getUUID(),true);EditorServer.applyRoadHistory(player,store,undo,true);
        h.assertTrue(store.graph.segment(road.edge().id()).edge().gantries().get(0).equals(original),"Text tool edits use normal undo history");
        var redo=store.history.pending(player.getUUID(),false);EditorServer.applyRoadHistory(player,store,redo,false);
        h.assertTrue(store.graph.segment(road.edge().id()).edge().gantries().get(0).equals(sign),"Redo restores only edited text");
        var stale=open(player,store);var current=store.graph.segment(road.edge().id());
        var newer=SignTextEdits.change(store,target,List.of(current),Map.of("main","较新的路名"));
        EditorServer.applyChange(player,store,store.graph.revision(),newer,SignTextEdits.geometry(store,newer));
        expect(h,()->SignTextEdits.command(player,store,save(stale,Map.of("main","过期输入")),new CompoundTag()),"已被修改","Stale dialog cannot overwrite newer changes");
        h.assertTrue(store.graph.segment(road.edge().id()).edge().gantries().get(0).text().equals("较新的路名"),"Newer text remains intact");
        remove(store,List.of(store.graph.segment(road.edge().id())),player.getUUID());SignTextEdits.forget(player.getUUID());h.succeed();
    }
    @GameTest(template="flat_plot",timeoutTicks=400)
    public static void junctionTextKeepsRotatedPostAndAllIncidentNodes(GameTestHelper h){
        var origin=base(h,-1800,-1800);var store=GraphStorage.in(h.getLevel());var player=player(h);
        var center=new RoadGraph.Node(UUID.randomUUID(),origin);var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section)
                .filter(p->p.id().equals("o6_green_walk")).findFirst().orElseThrow().withRoadName("测试路");
        var roads=new ArrayList<RoadGraph.Segment>();
        for(var d:List.of(new int[]{70,0},new int[]{0,70},new int[]{-70,0},new int[]{0,-70}))roads.add(FourthRoundTests.arm(center,d[0],d[1],player.getUUID(),profile));
        var initial=RoadJunctions.hub(center,roads);var originalSign=initial.furniture().stream().filter(s->s.key().slot()==JunctionFurniture.ROAD_NAME).findFirst().orElseThrow();
        var edit=new JunctionFurniture.Edit(new Point3(1.2,1.5,-.4),false,Map.of(),5);var edited=center.withFurniture(originalSign.key(),edit);
        roads.replaceAll(s->new RoadGraph.Segment(edited,s.end(),s.edge()));install(store,roads);
        var hub=store.spatial.hub(center.id());var selected=hub.furniture().stream().filter(s->s.key().equals(originalSign.key())).findFirst().orElseThrow();
        var face=selected.faces().stream().filter(Gantries.Face::plate).findFirst().orElseThrow();
        var middle=face.a().add(face.b()).add(face.c()).mul(1d/3);var a=vec(face.b().sub(face.a()));var b=vec(face.c().sub(face.a()));
        var n=a.cross(b).normalize();var eye=middle.add(new Point3(n.x,n.y,n.z).mul(2));aim(player,eye,middle);
        var target=SignTextEdits.pick(store,eye,direction(eye,middle),32);
        h.assertTrue(target!=null&&target.kind()==SignTextEdits.Kind.JUNCTION&&target.key().equals(selected.key()),"Quick tool picks generated rotated road-name plate");
        var reply=open(player,store);var key=selected.fields().stream().filter(k->k.endsWith("/main")).findFirst().orElseThrow();
        SignTextEdits.command(player,store,save(reply,Map.of(key,"环城路")),new CompoundTag());
        var next=store.graph.node(center.id()).furniture().get(selected.key());
        h.assertTrue(next.offset().equals(edit.offset())&&next.rotation()==edit.rotation()&&next.words().get(key).equals("环城路"),"Junction text preserves placement and rotation");
        for(var road:roads)h.assertTrue(store.graph.segment(road.edge().id()).start().furniture().get(selected.key()).equals(next),"Every incident segment stores the same edited node");
        var refreshed=store.spatial.hub(center.id()).furniture().stream().filter(s->s.key().equals(selected.key())).findFirst().orElseThrow();
        h.assertTrue(refreshed.parts().equals(selected.parts())&&refreshed.words().get(key).equals("环城路"),"Generated fixture geometry is unchanged while displayed words update");
        EditorServer.applyRoadHistory(player,store,store.history.pending(player.getUUID(),true),true);
        h.assertTrue(store.graph.node(center.id()).furniture().get(selected.key()).equals(edit),"Junction text undo restores original customization");
        remove(store,roads.stream().map(s->store.graph.segment(s.edge().id())).toList(),player.getUUID());h.succeed();
    }
    @GameTest(template="flat_plot",timeoutTicks=400)
    public static void defaultJunctionNameAcrossChunkBorderCanBeEdited(GameTestHelper h){
        var base=base(h,-2500,-2500);var store=GraphStorage.in(h.getLevel());var player=player(h);
        // The west approach's pavement ends just before the north chunk border.
        // Its default roadside name plate stands beyond it without a saved offset.
        double borderX=Math.floor(base.x()/16)*16,borderZ=Math.floor(base.z()/16)*16;
        var origin=new Point3(borderX+5.25,base.y(),borderZ-4.55);
        var center=new RoadGraph.Node(UUID.randomUUID(),origin);
        var profile=CrossSection.TWO_LANE.withRoadName("跨区块道路");var roads=new ArrayList<RoadGraph.Segment>();
        for(var d:List.of(new int[]{70,0},new int[]{0,70},new int[]{-70,0},new int[]{0,-70}))
            roads.add(FourthRoundTests.arm(center,d[0],d[1],player.getUUID(),profile));
        install(store,roads);var hub=store.spatial.hub(center.id());
        var selected=hub.furniture().stream().filter(s->s.key().slot()==JunctionFurniture.ROAD_NAME&&s.foot().x()<origin.x()-5).findFirst().orElseThrow();
        h.assertTrue(selected.edit().equals(JunctionFurniture.Edit.DEFAULT)&&center.furniture().isEmpty(),"Cross-border target must be the untouched generated name plate");
        var label=hub.labels().stream().filter(s->s.text().equals(profile.roadName())&&s.center().distance(selected.foot())<3)
                .max(Comparator.comparingDouble(s->s.center().z())).orElseThrow();
        // Use a normal, readable view from outside the road. The sign itself is
        // across the border; the test does not depend on which other roads the
        // index happens to include behind a thirty-two-metre picking ray.
        var eye=label.center().add(new Point3(0,0,3));var ray=direction(eye,label.center());
        h.assertTrue(origin.z()+profile.width()/2<borderZ&&label.center().z()>borderZ&&eye.z()>borderZ,
                "The untouched name plate and player must be across the chunk border from the approach pavement");
        var target=SignTextEdits.pick(store,eye,ray,SignTextEdits.REACH);
        h.assertTrue(target!=null&&target.kind()==SignTextEdits.Kind.JUNCTION&&target.key().equals(selected.key()),"Normal text-tool viewing must discover the actual cross-border plate");
        aim(player,eye,label.center());var reply=open(player,store);
        var key=selected.fields().stream().filter(k->k.endsWith("/main")).findFirst().orElseThrow();
        SignTextEdits.command(player,store,save(reply,Map.of(key,"跨区块已编辑")),new CompoundTag());
        var saved=store.graph.node(center.id()).furniture().get(selected.key());
        h.assertTrue(saved.offset().equals(JunctionFurniture.Edit.DEFAULT.offset())&&saved.rotation()==0&&saved.words().get(key).equals("跨区块已编辑"),
                "A default cross-border plate opens and saves without first moving the sign");
        remove(store,roads.stream().map(s->store.graph.segment(s.edge().id())).toList(),player.getUUID());SignTextEdits.forget(player.getUUID());h.succeed();
    }
    @GameTest(template="flat_plot",timeoutTicks=400)
    public static void actualNoiseAndTunnelWallsBlockQuickTextEditing(GameTestHelper h){
        var base=base(h,-2750,-2750);var level=h.getLevel();var store=GraphStorage.in(level);var player=player(h);
        var road=JunctionWorldTests.street(player.getUUID(),base.x()-16,base.y(),base.z(),base.x()+16,base.y(),base.z());
        var sign=new Gantries.Gantry(UUID.randomUUID(),base,5.6,Gantries.Kind.SIGN,false,"墙后标牌","Behind Wall",256);
        road=new RoadGraph.Segment(road.start(),road.end(),road.edge().withGantries(List.of(sign)));install(store,List.of(road));
        var label=Gantries.inscriptions(sign,road.ribbon(),road.edge().profile()).get(0);
        var normal=new Point3(-Math.sin(label.yaw()),0,Math.cos(label.yaw()));
        var eye=label.center().add(normal.mul(8));var ray=direction(eye,label.center());aim(player,eye,label.center());
        h.assertTrue(open(player,store).getBoolean("SignTextOpen"),"Unobstructed sign must be editable before installing a wall");SignTextEdits.forget(player.getUUID());
        for(boolean tunnel:new boolean[]{false,true}){
            var bands=new ArrayList<>(CrossSection.TWO_LANE.bands());
            if(!tunnel)bands.add(StandardSections.band("noise",CrossSection.Kind.NOISE_WALL,CrossSection.Flow.NONE,.4));
            var profile=tunnel?CrossSection.TWO_LANE:new CrossSection("text_occlusion_noise",1,bands);
            var blocked=label.center().add(normal.mul(4));
            // Both road structures are installed normally. Their solid right-side
            // wall crosses the view 1.2m above its pavement; no native stone is used.
            double lateral=tunnel?profile.width()/2+RoadCut.WALL_WIDTH/2:profile.width()/2-.2;
            var center=blocked.add(new Point3(lateral,-1.2,0));
            var raw=JunctionWorldTests.street(player.getUUID(),center.x(),center.y(),center.z()-12,center.x(),center.y(),center.z()+12);var e=raw.edge();
            var edge=new RoadGraph.Edge(e.id(),e.owner(),e.start(),e.end(),e.out(),e.in(),profile,6,
                    tunnel?RoadGraph.Structure.TUNNEL:RoadGraph.Structure.GROUND);
            if(tunnel)edge=edge.withExcavation(new RoadCut.Layout(true,List.of(new RoadCut.Span(0,24,6,6,6,true))));
            var barrier=new RoadGraph.Segment(raw.start(),raw.end(),edge);install(store,List.of(barrier));
            String kind=tunnel?"tunnel lining":"noise barrier";
            h.assertTrue(store.spatial.fixtures(edge.id()).stream().anyMatch(p->p.visible()&&p.solid()&&(tunnel?p.lining()!=null:p.surface()==RoadFixtures.Surface.METAL)),
                    "The installed "+kind+" must have actual visible solid fixture geometry");
            h.assertTrue(level.getBlockState(BlockPos.containing(blocked.x(),blocked.y(),blocked.z())).isAir(),"The "+kind+" test must use dynamic geometry in native air");
            h.assertTrue(!store.spatial.collisionShapes(level,new AABB(blocked.x()-.03,blocked.y()-.03,blocked.z()-.03,blocked.x()+.03,blocked.y()+.03,blocked.z()+.03)).isEmpty(),
                    "The real "+kind+" collision must intersect the line of sight");
            var vanilla=BlockGetter.traverseBlocks(vec(eye),vec(label.center()),level,
                    (world,pos)->world.getBlockState(pos).getShape(world,pos).clip(vec(eye),vec(label.center()),pos),world->null);
            h.assertTrue(vanilla==null&&ContinuousCollision.pick(level,vec(eye),vec(ray),8)==null,
                    "Native terrain and driving pavement cannot accidentally provide the "+kind+" occlusion");
            var target=SignTextEdits.pick(store,eye,ray,SignTextEdits.REACH);
            h.assertTrue(target!=null&&target.kind()==SignTextEdits.Kind.GANTRY&&target.fixture().equals(sign.id()),"The actual sign remains a pick candidate behind the "+kind);
            expect(h,()->open(player,store),"遮挡","Quick text must reject a sign hidden by the installed "+kind);
            h.assertTrue(store.graph.segment(road.edge().id()).edge().gantries().get(0).text().equals("墙后标牌"),"Occluded opening cannot mutate sign text");
            remove(store,List.of(barrier),player.getUUID());
            h.assertTrue(open(player,store).getBoolean("SignTextOpen"),"Removing the "+kind+" must restore text-tool access");SignTextEdits.forget(player.getUUID());
        }
        remove(store,List.of(road),player.getUUID());h.succeed();
    }
    @GameTest(template="flat_plot",timeoutTicks=400)
    public static void tollRenameUpdatesWholeStationWithoutTerrainWrites(GameTestHelper h){
        var base=base(h,-2200,-2200);var store=GraphStorage.in(h.getLevel());var player=player(h);
        var raw=JunctionWorldTests.street(player.getUUID(),base.x()-140,base.y(),base.z(),base.x()+140,base.y(),base.z());
        var direction=new TollStation.Direction(2,2,1,2);
        var config=new TollStation.Config("旧收费站",true,false,false,false,direction,direction,3,4,5,6);
        var roads=TollStation.plan(raw,config);install(store,roads);
        var core=roads.stream().filter(s->s.edge().toll().zone()==TollStation.Zone.CORE).findFirst().orElseThrow();
        var label=TollFurniture.build(core,core.ribbon()).signs().stream().filter(s->s.text().equals(config.name())).findFirst().orElseThrow();
        var normal=new Point3(-Math.sin(label.yaw()),0,Math.cos(label.yaw()));var eye=label.center().add(normal.mul(6));aim(player,eye,label.center());
        var reply=open(player,store);h.assertTrue(reply.getString("Title").equals("收费站名称"),"Toll canopy opens a station-name quick editor");
        var originals=new HashMap<UUID,List<RoadFixtures.Part>>();for(var s:roads)originals.put(s.edge().id(),store.spatial.get(s.edge().id()).fixtures());
        SignTextEdits.command(player,store,save(reply,Map.of("name","北港收费站")),new CompoundTag());
        for(var s:roads){
            var next=store.graph.segment(s.edge().id());
            h.assertTrue(next.edge().toll().config().name().equals("北港收费站"),"All station zones share the new name");
            h.assertTrue(store.spatial.get(s.edge().id()).fixtures()==originals.get(s.edge().id()),"Renaming keeps station collision and structures");
        }
        var clear=open(player,store);SignTextEdits.command(player,store,save(clear,Map.of("name","")),new CompoundTag());
        h.assertTrue(TollFurniture.build(store.graph.segment(core.edge().id()),core.ribbon()).parts().equals(TollFurniture.build(core,core.ribbon()).parts()),"Clearing station name keeps its sign plaque");
        var loaded=GraphStorage.read(store.save(new CompoundTag()));
        for(var s:roads)h.assertTrue(loaded.graph.segment(s.edge().id()).edge().toll().config().name().isEmpty(),"Cleared station name persists across every zone");
        remove(store,roads.stream().map(s->store.graph.segment(s.edge().id())).toList(),player.getUUID());h.succeed();
    }
    private static Point3 base(GameTestHelper h,int x,int z){
        var p=h.absolutePos(new BlockPos(4,90,4)).offset(x,0,z);
        for(int cx=(p.getX()-32)>>4;cx<=(p.getX()+32)>>4;cx++)for(int cz=(p.getZ()-32)>>4;cz<=(p.getZ()+32)>>4;cz++)h.getLevel().getChunk(cx,cz);
        return new Point3(p.getX()+.5,p.getY(),p.getZ()+.5);
    }
    private static ServerPlayer player(GameTestHelper h){
        var player=FakePlayerFactory.get(h.getLevel(),new GameProfile(UUID.randomUUID(),"SRText"));
        player.gameMode.changeGameModeForPlayer(GameType.CREATIVE);player.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(SplineTools.TEXT_TOOL.get()));return player;
    }
    private static void aim(ServerPlayer player,Point3 eye,Point3 target){
        var direction=direction(eye,target);player.moveTo(eye.x(),eye.y()-player.getEyeHeight(),eye.z());
        player.setYRot((float)Math.toDegrees(Math.atan2(-direction.x(),direction.z())));
        player.setXRot((float)-Math.toDegrees(Math.atan2(direction.y(),Math.hypot(direction.x(),direction.z()))));
    }
    private static Point3 direction(Point3 a,Point3 b){var delta=b.sub(a);return delta.mul(1/delta.distance(new Point3(0,0,0)));}
    private static Vec3 vec(Point3 p){return new Vec3(p.x(),p.y(),p.z());}
    private static void install(GraphStorage store,List<RoadGraph.Segment> roads){
        store.graph.replace(store.graph.revision(),List.of(),roads,roads.get(0).edge().owner(),false);
        for(var road:roads)store.spatial.add(SpatialRoads.Geometry.of(road));store.spatial.refreshGuides();
    }
    private static void remove(GraphStorage store,List<RoadGraph.Segment> roads,UUID owner){
        store.graph.replace(store.graph.revision(),roads,List.of(),owner,false);for(var s:roads)store.spatial.remove(s.edge().id());
    }
    private static CompoundTag open(ServerPlayer player,GraphStorage store){
        var reply=new CompoundTag();SignTextEdits.command(player,store,EditorNetwork.message("openSignText"),reply);return reply;
    }
    private static CompoundTag save(CompoundTag opened,Map<String,String> values){
        var request=EditorNetwork.message("saveSignText");request.putUUID("Token",opened.getUUID("Token"));var words=new CompoundTag();values.forEach(words::putString);request.put("Words",words);return request;
    }
    private static void expect(GameTestHelper h,Runnable operation,String reason,String failure){
        try{operation.run();h.fail(failure);}catch(IllegalArgumentException expected){h.assertTrue(expected.getMessage().contains(reason),failure+": "+expected.getMessage());}
    }
}
