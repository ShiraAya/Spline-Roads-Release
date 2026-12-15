package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads") @PrefixGameTestTemplate(false)
public final class RoundaboutWorldTests {
    @GameTest(template="flat_plot",timeoutTicks=400)
    public static void channelizedTurnFollowsTrafficHandAndCommits(GameTestHelper h){
        var level=h.getLevel();var pos=h.absolutePos(new BlockPos(0,21,0)).offset(-5100,0,-4100);
        var p=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"TurnEditor"));
        var store=GraphStorage.in(level);var owner=p.getUUID();
        for(boolean left:List.of(false,true)){
            var center=new RoadGraph.Node(UUID.randomUUID(),new Point3(pos.getX()+(left?240.5:.5),-60,pos.getZ()+.5));
            var roads=new ArrayList<RoadGraph.Segment>();
            var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("o4_yellow")).findFirst().orElseThrow();
            if(left){
                var bands=new ArrayList<>(profile.bands());Collections.reverse(bands);
                bands.add(0,new CrossSection.Band("west_walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2,.15,"minecraft:bricks"));
                bands.add(new CrossSection.Band("east_walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2,.15,"minecraft:bricks"));
                profile=new CrossSection("left_hand",1,bands);
            }
            for(int[] dir:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}){
                var end=new RoadGraph.Node(UUID.randomUUID(),RoadFixtures.offset(center.position(),dir[0]*108,0,dir[1]*108));
                var c=RoadCurve.line(center.position(),end.position());var edge=new RoadGraph.Edge(UUID.randomUUID(),owner,center.id(),end.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.AUTO);
                var road=new RoadGraph.Segment(center,end,edge);roads.add(road);
                store.graph.insert(store.graph.revision(),road);store.spatial.install(road);
            }
            p.moveTo(center.position().x(),center.position().y(),center.position().z());
            var hub=store.spatial.hub(center.id());
            for(var road:roads)checkLaneArrows(h,road,hub);
            var choices=SlipTurns.choices(hub,roads,left);h.assertTrue(choices.size()==4,"十字路口应有四个近侧方向");
            for(var road:roads)for(long k:SpatialRoads.Geometry.of(road).chunks())level.getChunk(net.minecraft.world.level.ChunkPos.getX(k),net.minecraft.world.level.ChunkPos.getZ(k));
            var picked=choices.get(0);
            // The curved outer sidewalk can survey a chunk outside both original straight approaches.
            var turn=VisualFeedbackScene.loaded(p,()->SlipTurns.plan(hub,roads,picked,left,owner,node->List.of(),new HashMap<>(),EditorServer.slipTerrain(level,left)));
            var change=new EditHistory.Change(UUID.randomUUID(),roads,turn);
            for(var road:change.after())for(var chunk:SpatialRoads.Geometry.of(road).chunks())level.getChunk(net.minecraft.world.level.ChunkPos.getX(chunk),net.minecraft.world.level.ChunkPos.getZ(chunk));
            change=EditorServer.planStructures(level,store,change);var geo=EditorServer.validateChange(p,store,change);
            change=TerrainEdits.prepare(p,store,change,geo);EditorServer.applyChange(p,store,store.graph.revision(),change,geo);EditorServer.checkpoint(p,change);
            var lane=change.after().stream().filter(s->s.start().socket()!=null&&s.end().socket()!=null).findFirst().orElseThrow();
            var form=lane.edge().form();
            h.assertTrue(form.kind()==RoadForm.Kind.CLASSIC_TURN&&!form.faces().isEmpty(),"原版路口几何没有提交");
            h.assertTrue(form.faces().stream().anyMatch(f->f.layer()==RoadForm.Layer.PAINT),"专用道及让行标线丢失");
            if(left)h.assertTrue(form.faces().stream().anyMatch(f->f.layer()==RoadForm.Layer.WALK),"左侧通行缺少过街岛铺装");
            h.assertTrue(lane.edge().profile().width()==5&&store.graph.node(center.id()).rules().containsValue(false),"专用道宽度或中心转向错误");
            var undo=change.reverse();EditorServer.applyChange(p,store,store.graph.revision(),undo,EditorServer.validateChange(p,store,undo));EditorServer.checkpoint(p,undo);
        }h.succeed();
    }
    private static void checkLaneArrows(GameTestHelper h,RoadGraph.Segment road,RoadJunctions.Hub hub){
        var start=road.ribbon().station(0);
        double cut=hub.cuts().get(road.edge().id());
        for(var lane:LaneTapers.lanes(road.edge().profile())){
            // These four straight approaches start at the junction. Count connected longitudinal
            // paint intervals in each lane, independent of how the stem and branches are tessellated.
            var spans=new ArrayList<double[]>();
            for(var mark:hub.paint()){
                if(mark.kind()!=JunctionMarkings.Kind.ARROW)continue;
                double low=Double.POSITIVE_INFINITY,high=Double.NEGATIVE_INFINITY;
                boolean inside=true;
                for(var vertex:List.of(mark.a(),mark.b(),mark.c(),mark.d())){
                    var local=vertex.sub(start.center());
                    double side=local.x()*start.rightX()+local.z()*start.rightZ();
                    double along=local.x()*start.rightZ()-local.z()*start.rightX();
                    if(along<=cut||Math.abs(side-lane.center())>=lane.width()/2){inside=false;break;}
                    low=Math.min(low,along);high=Math.max(high,along);
                }
                if(inside)spans.add(new double[]{low,high});
            }
            spans.sort(Comparator.comparingDouble(span->span[0]));
            int groups=0;double end=Double.NEGATIVE_INFINITY;
            for(var span:spans){
                if(span[0]>end+1e-5)groups++;
                end=Math.max(end,span[1]);
            }
            int expected=lane.flow()==CrossSection.Flow.REVERSE?1:0;
            h.assertTrue(groups==expected,"车道 "+lane.id()+" 应有 "+expected+" 组箭头，实际 "+groups);
        }
    }
    @GameTest(template="flat_plot",timeoutTicks=350)
    public static void ringsProvideEightPortsAndReverseTraffic(GameTestHelper h){
        var level=h.getLevel();var pos=h.absolutePos(new BlockPos(0,15,0)).offset(5100,0,-4100);
        var p=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"RingEditor"));
        var store=GraphStorage.in(level);var center=new Point3(pos.getX()+.5,pos.getY(),pos.getZ()+.5);
        p.moveTo(center.x(),center.y(),center.z());
        for(boolean left:List.of(false,true)){
            var msg=new CompoundTag();msg.putString("Op","roundabout");msg.put("Center",GraphStorage.point(center));msg.putDouble("Radius",20);
            msg.putInt("Lanes",left?2:1);msg.putBoolean("LeftTraffic",left);msg.putBoolean("OuterRail",true);msg.putDouble("Clearance",5);msg.putString("Structure","AUTO");
            var change=EditorServer.changes(p,store,msg);var roads=change.after();
            for(var s:roads)for(var chunk:SpatialRoads.Geometry.of(s).chunks())level.getChunk(net.minecraft.world.level.ChunkPos.getX(chunk),net.minecraft.world.level.ChunkPos.getZ(chunk));
            for(int i=0;i<8;i++){
                var s=roads.get(i);var next=roads.get((i+1)%8);
                h.assertTrue(s.end().equals(next.start())&&s.edge().profile().bands().size()==(left?2:1),"环形车道数或端口不连续");
            }
            h.assertTrue((roads.get(0).curve().tangent(0).x()>0)==left,"靠左与靠右通行方向错误");
            change=EditorServer.planStructures(level,store,change);var geo=EditorServer.validateChange(p,store,change);
            change=TerrainEdits.prepare(p,store,change,geo);
            EditorServer.applyChange(p,store,store.graph.revision(),change,geo);EditorServer.checkpoint(p,change);
            var saved=GraphStorage.read(store.save(new CompoundTag()));
            for(var s:roads)h.assertTrue(saved.spatial.incident(s.start().id()).size()==2,"环岛端口未保存");
            var port=store.graph.node(roads.get(0).start().id());var point=port.position();
            var entry=JunctionWorldTests.street(p.getUUID(),point.x(),point.y(),point.z()-44,point.x(),point.y(),point.z());
            var en=entry.edge();entry=new RoadGraph.Segment(entry.start(),port,new RoadGraph.Edge(en.id(),en.owner(),entry.start().id(),port.id(),en.out(),en.in(),en.profile(),5,RoadGraph.Structure.AUTO));
            var access=SpatialRoads.Geometry.of(entry);for(long chunk:access.chunks())level.getChunk(net.minecraft.world.level.ChunkPos.getX(chunk),net.minecraft.world.level.ChunkPos.getZ(chunk));
            var entrance=EditorServer.candidate(p,store,access);EditorServer.finish(p,entrance,store,new CompoundTag());
            var connected=store.spatial.hub(port.id());
            h.assertTrue(connected!=null&&connected.cuts().size()==3&&connected.turns().stream().anyMatch(t->t.key().from().equals(en.endPort())&&!t.key().to().equals(en.endPort()))&&connected.turns().stream().anyMatch(t->t.key().to().equals(en.endPort())&&!t.key().from().equals(en.endPort())),"从普通双向道路无法进入或驶出环岛");
            var originalEntry=store.graph.segment(en.id());
            var refit=msg.copy();refit.putUUID("Ring",roads.get(0).edge().alignment());refit.putDouble("Radius",15);refit.putInt("Lanes",2);
            var rows=new net.minecraft.nbt.ListTag();
            for(var s:roads){var row=new CompoundTag();row.putUUID("Id",s.edge().id());row.putLong("Version",store.graph.versionOf(s.edge().id()));rows.add(row);}
            refit.put("Selected",rows);
            var resized=EditorServer.planStructures(level,store,EditorServer.changes(p,store,refit));
            var affected=refit.getList("RingImpact",net.minecraft.nbt.Tag.TAG_COMPOUND);
            h.assertTrue(affected.size()==1&&affected.getCompound(0).getUUID("Id").equals(en.id()),"预览缺少将跟随环缘的接入道路");
            var pieces=resized.after().stream().filter(s->s.edge().alignment().equals(en.alignment())).toList();
            h.assertTrue(pieces.size()==2&&pieces.get(0).start().equals(entry.start())&&pieces.get(0).end().position().distance(entry.curve().at(.5))<entry.ribbon().length()/2,"接入道路远端应保持原位");
            var seam=pieces.get(0).end().position();
            h.assertTrue(seam.distance(point)<=entry.ribbon().length()/3+.01&&seam.distance(entry.start().position())>0,"只允许修改接点附近一小段");
            var changed=EditorServer.validateChange(p,store,resized);resized=TerrainEdits.prepare(p,store,resized,changed);
            EditorServer.applyChange(p,store,store.graph.revision(),resized,changed);EditorServer.checkpoint(p,resized);
            for(var s:roads){var now=store.graph.segment(s.edge().id());h.assertTrue(now.start().id().equals(s.start().id())&&Math.abs(center.distance(now.start().position())-15)<.001&&now.edge().profile().bands().size()==2,"调整整环后端口、半径或车道数错误");}
            var undoResize=resized.reverse();EditorServer.applyChange(p,store,store.graph.revision(),undoResize,EditorServer.validateChange(p,store,undoResize));EditorServer.checkpoint(p,undoResize);
            h.assertTrue(store.graph.segment(en.id()).equals(originalEntry),"一次撤销应恢复完整的接入道路");
            var detach=entrance.change().reverse();EditorServer.applyChange(p,store,store.graph.revision(),detach,EditorServer.validateChange(p,store,detach));EditorServer.checkpoint(p,detach);
            var undo=change.reverse();EditorServer.applyChange(p,store,store.graph.revision(),undo,EditorServer.validateChange(p,store,undo));EditorServer.checkpoint(p,undo);
        }
        h.succeed();
    }
}
