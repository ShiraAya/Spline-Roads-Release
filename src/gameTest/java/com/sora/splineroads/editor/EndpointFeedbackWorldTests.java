package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

@GameTestHolder("sr_surface_feedback")
@PrefixGameTestTemplate(false)
public final class EndpointFeedbackWorldTests {
    private static GraphStorage blank(){var tag=new CompoundTag();tag.putInt("Schema",1);return GraphStorage.read(tag);}
    @GameTest(template="flat_plot",timeoutTicks=200)
    public static void shortFreeEndsAndLongRetainedSkewRoadsKeepContinuousApproaches(GameTestHelper h){
        var player=FakePlayerFactory.get(h.getLevel(),new GameProfile(UUID.randomUUID(),"SRSkewEndpoints"));
        var center=new Point3(0,96,0);
        for(double angle:new double[]{75,60})for(double length:new double[]{240,1200})for(double grade:new double[]{0,.02,-.02}){
            var store=blank();var groups=EndpointFeedbackFixture.sources(player.getUUID(),center,angle,length,grade);
            var original=groups.stream().flatMap(Collection::stream).toList();
            for(var road:original){store.graph.insert(store.graph.revision(),road);store.spatial.install(road);}
            var site=EndpointFeedbackFixture.site(center,groups);var input=EndpointFeedbackFixture.request(store,site,true);
            var change=InterchangeEditor.plan(player,store,input);
            EndpointFeedbackFixture.verifyApproaches(change.after(),length==240);
            h.assertTrue(change.before().stream().map(s->s.edge().id()).distinct().count()==change.before().size(),"同一既有工作段被重复列入替换");
            for(var old:original)h.assertTrue(old.equals(store.graph.segment(old.edge().id())),"既有立交预览修改了原始道路");
            for(var approach:EndpointFeedbackFixture.approaches(change.after())){
                var restored=GraphStorage.readSegment(GraphStorage.writeSegment(approach));
                h.assertTrue(restored.equals(approach)&&restored.ribbon().equals(approach.ribbon()),"接回曲线、端口或交通参数在保存后变化");
                for(var node:List.of(approach.start(),approach.end()))for(var main:change.after()){
                    if(main.edge().interchange()==null||main.edge().profile().roadClass().connector())continue;
                    if(!main.start().id().equals(node.id())&&!main.end().id().equals(node.id()))continue;
                    var ribbon=main.ribbon();boolean starts=main.start().id().equals(node.id());
                    var inside=ribbon.station(starts?Math.min(1,ribbon.length()):Math.max(0,ribbon.length()-1)).center();
                    var departure=node.position().sub(inside);var actual=approach.curve().tangent(approach.start().id().equals(node.id())?0:1);
                    if(approach.end().id().equals(node.id()))actual=actual.mul(-1);
                    h.assertTrue(Math.abs(departure.y()/Math.hypot(departure.x(),departure.z())-actual.y()/Math.hypot(actual.x(),actual.z()))<1e-8,
                        "端点适配把带坡度的模板接头压平或反向");
                }
            }
            input.putBoolean("AdjustEndpoints",false);
            if(length==240){
                try{InterchangeEditor.plan(player,store,input);h.fail("关闭自动调整后仍移动了短路臂的自由端");}
                catch(IllegalArgumentException expected){h.assertTrue(expected.getMessage().contains("端点固定"),"不足空间没有返回明确的端点错误");}
            }else{
                var fixed=InterchangeEditor.plan(player,store,input);EndpointFeedbackFixture.verifyApproaches(fixed.after(),false);
                for(var group:groups)for(var end:List.of(group.get(0).start(),group.get(group.size()-1).end()))
                    h.assertTrue(fixed.before().stream().noneMatch(s->s.start().id().equals(end.id())||s.end().id().equals(end.id())),
                        "有充足接回距离时仍修改了保留远端节点");
            }
        }
        h.succeed();
    }
    @GameTest(template="flat_plot",timeoutTicks=10000)
    public static void realStagedSkewPreflightDoesNotValidateRemovedRoadsAgain(GameTestHelper h){
        var level=h.getLevel();var player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRSkewPreflight"));
        player.setGameMode(GameType.CREATIVE);var location=h.absolutePos(new BlockPos(3600,0,3600));
        var center=new Point3(location.getX(),level.getMinBuildHeight()+12,location.getZ());
        var store=blank();var groups=EndpointFeedbackFixture.sources(player.getUUID(),center,75,240,0);
        var original=groups.stream().flatMap(Collection::stream).toList();
        for(var road:original){store.graph.insert(store.graph.revision(),road);store.spatial.install(road);}
        var input=EndpointFeedbackFixture.request(store,EndpointFeedbackFixture.site(center,groups),true);
        var change=InterchangeEditor.plan(player,store,input);EndpointFeedbackFixture.verifyApproaches(change.after(),true);
        var pieces=new ArrayList<>(change.before());pieces.addAll(change.after());
        var job=new ConstructionJobs.Job(UUID.randomUUID(),player.getUUID(),pieces,store.graph.revision());
        job.removalCount=change.before().size();job.editRequest=input;
        h.onEachTick(()->{
            if(job.needed!=null)for(long key:job.needed)level.getChunk(ChunkPos.getX(key),ChunkPos.getZ(key));
            for(int i=0;i<8&&job.phase==ConstructionJobs.Phase.PLAN&&!job.paused;i++){
                Object prior=job.progress();ConstructionJobs.advance(level,store,player,job);if(prior.equals(job.progress()))break;
            }
            if(job.paused)h.fail("75-degree existing cloverleaf preflight "+job.cursor()+"/"+pieces.size()+": "+job.message);
            if(job.phase==ConstructionJobs.Phase.REVIEW){
                h.assertTrue(store.graph.edges().size()==original.size(),"完成预检改变了原路而非仅投影替换");
                for(var old:original)h.assertTrue(old.equals(store.graph.segment(old.edge().id())),"预检结束后原路发生变化");
                var approach=EndpointFeedbackFixture.approaches(change.after()).get(0);var path=approach.ribbon();var mid=path.station(path.length()/2);
                var a=new RoadGraph.Node(UUID.randomUUID(),mid.at(-24));var b=new RoadGraph.Node(UUID.randomUUID(),mid.at(24));var curve=RoadCurve.line(a.position(),b.position());
                var blocker=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),player.getUUID(),a.id(),b.id(),curve.out(),curve.in(),CrossSection.TWO_LANE,5,RoadGraph.Structure.GROUND));
                store.graph.insert(store.graph.revision(),blocker);store.spatial.install(blocker);var hits=new HashSet<UUID>();
                var removed=new HashSet<UUID>();for(var old:change.before())removed.add(old.edge().id());
                store.spatial.validate(SpatialRoads.Geometry.of(approach),removed,node->List.of(),(id,violation,label)->hits.add(id));
                h.assertTrue(hits.contains(blocker.edge().id()),"修复误报时吞掉了真实横穿新接回段的外部道路");
                h.succeed();
            }
        });
    }
    private EndpointFeedbackWorldTests(){}
}
