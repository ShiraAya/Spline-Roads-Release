package com.sora.splineroads.rail;

import com.sora.splineroads.editor.GraphStorage;
import com.sora.splineroads.graph.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraftforge.gametest.*;
import net.minecraftforge.registries.ForgeRegistries;
import org.mtr.core.data.*;
import org.mtr.core.tool.Angle;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.mod.packet.PacketUpdateData;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class MtrWorldTests {
    @GameTest(template="slope_plot",timeoutTicks=400)
    public static void distinctTrackElevations(GameTestHelper h){
        var level=h.getLevel();var base=h.absolutePos(new BlockPos(4,12,2));
        var node=ForgeRegistries.BLOCKS.getValues().stream().filter(RailSelection::node).findFirst().orElseThrow();
        var pairs=new ArrayList<RailSelection.Pair>();
        for(int i=0;i<3;i++){
            var a=base.offset(0,i==2?3:0,i*6);var b=a.offset(26,0,0);
            level.setBlockAndUpdate(a,node.defaultBlockState());level.setBlockAndUpdate(b,node.defaultBlockState());
            var p=new Position(a.getX(),a.getY(),a.getZ());var q=new Position(b.getX(),b.getY(),b.getZ());
            var style=new ObjectArrayList<String>();style.add("default");
            var rail=Rail.newRail(p,Angle.E,q,Angle.W,Rail.Shape.TWO_RADII,0,style,80,80,false,false,true,false,true,TransportMode.TRAIN);
            PacketUpdateData.sendDirectlyToServerRail(new org.mtr.mapping.holder.ServerWorld(level),rail);pairs.add(new RailSelection.Pair(a,b));
        }
        h.runAfterDelay(25,()->{
            var future=RailSelection.readAll(UUID.randomUUID(),level,pairs);
            h.succeedWhen(()->{
                h.assertTrue(future.isDone(),"wait for three MTR tracks");var paths=future.join();
                var fittings=new RailFittings(true,true,true,8,6.5,false,RailFittings.Fence.MESH);
                var common=RailBeds.arrange(paths.subList(0,2),fittings,0);
                h.assertTrue(common.size()==1&&common.get(0).width()==12&&common.get(0).path().tracks().size()==2,"同高双轨未共享足宽路基");
                var separate=RailBeds.arrange(paths,fittings,0);h.assertTrue(separate.size()==3,"不同高度的轨道没有分开承托");
                for(int i=0;i<3;i++){
                    var bed=separate.get(i);var path=bed.path();var a=new RoadGraph.Node(UUID.randomUUID(),path.points().get(0));
                    var b=new RoadGraph.Node(UUID.randomUUID(),path.points().get(path.points().size()-1));
                    h.assertTrue(path.points().equals(paths.get(i).points()),"独立路基改变了实轨几何");
                    var profile=new CrossSection("rail",1,List.of(new CrossSection.Band("bed",CrossSection.Kind.RAILBED,CrossSection.Flow.NONE,bed.width(),0,"minecraft:smooth_stone")));
                    var edge=new RoadGraph.Edge(UUID.randomUUID(),UUID.randomUUID(),a.id(),b.id(),a.position(),b.position(),profile,6,RoadGraph.Structure.AUTO,path);
                    var s=new RoadGraph.Segment(a,b,edge);var parts=RoadFixtures.generate(s,s.ribbon());
                    h.assertTrue(parts.stream().anyMatch(t->t.solid()&&!t.visible()&&t.height()==1.65),"铁路护栏网缺少单独碰撞");
                    h.assertTrue(parts.stream().anyMatch(t->t.visible()&&!t.solid()&&t.width()==.035),"缺少接触网导线");
                    h.assertTrue(GraphStorage.readSegment(GraphStorage.writeSegment(s)).equals(s),"独立轨道参数未能重载");
                }
            });
        });
    }
    @GameTest(template="slope_plot",timeoutTicks=500)
    public static void readBuiltRail(GameTestHelper h){
        var level=h.getLevel();var from=h.absolutePos(new BlockPos(3,4,6));var to=from.offset(20,0,0);
        var node=ForgeRegistries.BLOCKS.getValues().stream().filter(RailSelection::node).findFirst().orElseThrow();
        level.setBlockAndUpdate(from,node.defaultBlockState());level.setBlockAndUpdate(to,node.defaultBlockState());
        var a=new Position(from.getX(),from.getY(),from.getZ());var b=new Position(to.getX(),to.getY(),to.getZ());
        var styles=new ObjectArrayList<String>();styles.add("default");
        var rail=Rail.newRail(a,Angle.E,b,Angle.W,Rail.Shape.TWO_RADII,0,styles,80,80,false,false,true,false,true,TransportMode.TRAIN);
        h.assertTrue(rail.isValid()&&!rail.canConnectRemotely(),"MTR test track is invalid");
        PacketUpdateData.sendDirectlyToServerRail(new org.mtr.mapping.holder.ServerWorld(level),rail);
        h.runAfterDelay(25,()->{
            var owner=UUID.randomUUID();
            var future=RailSelection.read(owner,level,from,to);
            h.succeedWhen(()->{
                h.assertTrue(future.isDone(),"wait for MTR simulator");
                if(future.isCompletedExceptionally()){h.fail("MTR failed to return the selected train track");return;}
                var path=future.join();var points=path.points();
                h.assertTrue(path.sources().equals(List.of(rail.getHexId())),"wrong MTR track identity");
                h.assertTrue(points.size()>=20,"missing MTR samples");
                for(int i=0;i<points.size();i++){
                    var exact=rail.railMath.getPosition(rail.railMath.getLength()*i/(points.size()-1),a.compareTo(b)>0);
                    h.assertTrue(points.get(i).distance(new Point3(exact.x,exact.y,exact.z))<1e-8,"rail alignment mismatch");
                }
                var start=new RoadGraph.Node(UUID.randomUUID(),points.get(0));var end=new RoadGraph.Node(UUID.randomUUID(),points.get(points.size()-1));
                var profile=new CrossSection("mtr_bed",1,List.of(new CrossSection.Band("rail",CrossSection.Kind.RAILBED,CrossSection.Flow.NONE,6,0,"minecraft:smooth_stone")));
                var edge=new RoadGraph.Edge(UUID.randomUUID(),owner,start.id(),end.id(),start.position(),end.position(),profile,6,RoadGraph.Structure.AUTO,path);
                var segment=new RoadGraph.Segment(start,end,edge);
                h.assertTrue(GraphStorage.readSegment(GraphStorage.writeSegment(segment)).equals(segment),"detached rail data did not round-trip");
            });
        });
    }
}
