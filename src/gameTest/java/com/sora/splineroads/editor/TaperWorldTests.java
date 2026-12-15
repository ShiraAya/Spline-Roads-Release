package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class TaperWorldTests {
    private static RoadGraph.Node node(double x,double y,double z){return new RoadGraph.Node(UUID.randomUUID(),new Point3(x,y,z));}
    private static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,CrossSection profile,UUID owner){
        var c=RoadCurve.line(a.position(),b.position());return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),owner,a.id(),b.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.AUTO));
    }
    public static UUID install(ServerPlayer p,double x,double y,double z){
        var left=new CrossSection.Band("inner",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt");
        var right=new CrossSection.Band("outer",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0,"splineroads:road/asphalt");
        var profile=new CrossSection("qa_oneway",1,List.of(left,right));var owner=p.getUUID();
        var a=node(x,y,z);var seam=node(x+30,y,z);var j=node(x+40,y,z);
        var edges=List.of(road(a,seam,profile,owner),road(seam,j,profile,owner),road(j,node(x+60,y,z),profile,owner),road(j,node(x+40,y,z+20),CrossSection.TWO_LANE,owner));
        var store=GraphStorage.in(p.serverLevel());var change=new EditHistory.Change(UUID.randomUUID(),List.of(),edges);
        var geometry=EditorServer.validateChange(p,store,change);change=TerrainEdits.prepare(p,store,change,geometry);
        EditorServer.applyChange(p,store,store.graph.revision(),change,geometry);EditorServer.checkpoint(p,change);
        return edges.get(0).edge().id();
    }
    @GameTest(template="slope_plot",timeoutTicks=300)
    public static void taperAcrossWorkSeamPersistsAndUndoes(GameTestHelper h){
        var level=h.getLevel();var pos=h.absolutePos(new BlockPos(3,56,8));
        var p=net.minecraftforge.common.util.FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"SRTaper"));
        p.moveTo(pos.getX(),pos.getY(),pos.getZ());
        var id=install(p,pos.getX()+.5,pos.getY(),pos.getZ()+.5);var store=GraphStorage.in(level);
        try{
        var input=new CompoundTag();input.putString("Lane","outer");input.putString("Receiver","inner");
        input.putDouble("Station",23.5);input.putDouble("Length",32);
        var change=LaneMergeEdit.change(store,store.graph.segment(id),input);
        h.assertTrue(change.after().size()==2&&Math.abs(LaneMergeEdit.addedLength(change)-12)<1e-6,"接入范围没有在实际路口前缩至 12 米");
        var check=EditorServer.validateChange(p,store,change);change=TerrainEdits.prepare(p,store,change,check);
        var tail=change.after().get(change.after().size()-1);var finalSpan=tail.edge().tapers().get(0);
        var frame=tail.ribbon().station(finalSpan.to());
        var drop=LaneTapers.lanes(tail.edge().profile()).stream().filter(l->l.id().equals(finalSpan.lane())).findFirst().orElseThrow();
        var keep=LaneTapers.lanes(tail.edge().profile()).stream().filter(l->l.id().equals(finalSpan.receiver())).findFirst().orElseThrow();
        h.assertTrue(frame.at(drop.center()-drop.width()/2).distance(frame.at(drop.center()+drop.width()/2))<1e-6,"合流终点仍保留被并入车道宽度");
        h.assertTrue(Math.abs(frame.at(keep.center()-keep.width()/2).distance(frame.at(keep.center()+keep.width()/2))-keep.width())<1e-6,"合流压窄了接收车道");
        EditorServer.applyChange(p,store,store.graph.revision(),change,check);EditorServer.checkpoint(p,change);
        var reload=GraphStorage.read(store.save(new CompoundTag()));var span=reload.graph.segment(id).edge().tapers().get(0);
        h.assertTrue(reload.spatial.taperRoads(span.id()).size()==2,"重进后跨段合流缺失");
        var remove=new CompoundTag();remove.putUUID("RemoveTaper",span.id());var removed=LaneMergeEdit.change(reload,reload.graph.segment(id),remove);
        h.assertTrue(removed.after().size()==2&&removed.after().stream().allMatch(s->s.edge().tapers().isEmpty()),"移除没有覆盖全部路段");
        var undo=change.reverse();EditorServer.applyChange(p,store,store.graph.revision(),undo,EditorServer.validateChange(p,store,undo));EditorServer.checkpoint(p,undo);
        h.assertTrue(store.graph.segment(id).edge().tapers().isEmpty()&&store.spatial.taperRoads(span.id()).isEmpty(),"撤销残留合流区");
        }finally{
            var roads=store.graph.edges().stream().filter(e->e.owner().equals(p.getUUID())).map(e->store.graph.segment(e.id())).toList();
            var cleanup=new EditHistory.Change(UUID.randomUUID(),roads,List.of());
            var geometry=EditorServer.validateChange(p,store,cleanup);cleanup=TerrainEdits.prepare(p,store,cleanup,geometry);
            EditorServer.applyChange(p,store,store.graph.revision(),cleanup,geometry);EditorServer.checkpoint(p,cleanup);
        }
        h.succeed();
    }
}
