package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads") @PrefixGameTestTemplate(false)
public final class RoadMapTests {
    @GameTest(template="flat_plot")
    public static void cartographicVolumesKeepTunnelAndBridgeClear(GameTestHelper h){
        // Intentionally stay entirely in negative chunk coordinates.
        var original=JunctionWorldTests.street(UUID.randomUUID(),-47.5,70,-23.5,-16.5,70,-23.5);
        var e=original.edge();
        var section=new CrossSection("map",1,List.of(
            new CrossSection.Band("plant",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,3,.18,"soil"),
            new CrossSection.Band("road",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,9,0,"asphalt"),
            new CrossSection.Band("rail",CrossSection.Kind.BARRIER,CrossSection.Flow.NONE,.7,.12,"concrete")));
        var edge=new RoadGraph.Edge(e.id(),e.owner(),e.start(),e.end(),e.out(),e.in(),section,6,RoadGraph.Structure.ELEVATED);
        var pier=new BridgePiers.Pier(8,new Point3(-39.5,69.65,-23.5),51,0,1,2,true);
        edge=edge.withSupports(new BridgePiers.Layout(true,List.of(pier),List.of(new BridgePiers.Span(0,31,true,true))));
        var index=new SpatialRoads();index.install(new RoadGraph.Segment(original.start(),original.end(),edge));
        var key=ChunkPos.asLong(-3,-2);
        var tile=new CartographicMesh.Tile(key,List.of(CartographicMesh.capture(index,e.id())));
        h.assertTrue(tile.at(-36,69,-24)!=null&&tile.at(-36,69,-24).is(Blocks.GRAY_CONCRETE),"Bridge pavement absent");
        h.assertTrue(tile.at(-36,65,-24)==null,"Space under bridge filled");
        h.assertTrue(tile.at(-40,56,-24)!=null&&tile.at(-40,56,-24).is(Blocks.LIGHT_GRAY_CONCRETE),"Pier absent");
        boolean plants=false,guard=false;
        for(int z=-32;z<-16;z++)for(int y=70;y<=72;y++){
            var state=tile.at(-36,y,z);if(state==null)continue;
            plants|=state.is(Blocks.MOSS_BLOCK)||state.is(Blocks.OAK_LEAVES);
            guard|=state.is(Blocks.IRON_BLOCK);
        }
        h.assertTrue(plants&&guard,"Missing green strip or guardrail");
        var tunnel=new RoadGraph.Edge(e.id(),e.owner(),e.start(),e.end(),e.out(),e.in(),CrossSection.TWO_LANE,6,RoadGraph.Structure.TUNNEL)
                .withExcavation(new RoadCut.Layout(true,List.of(new RoadCut.Span(0,31,6,7,7,true))));
        index.install(new RoadGraph.Segment(original.start(),original.end(),tunnel));
        tile=new CartographicMesh.Tile(key,List.of(CartographicMesh.capture(index,e.id())));
        h.assertTrue(tile.at(-36,73,-24)==null,"Tunnel bore filled");
        boolean roof=false;
        for(int y=75;y<=80;y++){var value=tile.at(-36,y,-24);roof|=value!=null&&value.is(Blocks.LIGHT_GRAY_CONCRETE);}
        h.assertTrue(roof,"Tunnel roof missing");h.succeed();
    }
    @GameTest(template="flat_plot")
    public static void cartographyPersistsAndOnlyInvalidatesAffectedRoads(GameTestHelper h)throws java.io.IOException{
        var a=JunctionWorldTests.street(UUID.randomUUID(),0,70,0,35,70,0);
        var b=JunctionWorldTests.street(UUID.randomUUID(),15,70,-18,15,70,18);
        var c=JunctionWorldTests.street(UUID.randomUUID(),450,70,450,490,70,450);
        var root=new net.minecraft.nbt.CompoundTag();root.putInt("Schema",1);root.putLong("Revision",3);
        var list=new net.minecraft.nbt.ListTag();
        for(var s:List.of(a,b,c)){var edge=GraphStorage.writeSegment(s);edge.putLong("EdgeVersion",1);list.add(edge);}
        root.put("Edges",list);var old=GraphStorage.read(root);var world=old.mapIdentity();
        root=old.save(new net.minecraft.nbt.CompoundTag());var restored=GraphStorage.read(root);
        h.assertTrue(restored.mapIdentity().equals(world),"Cartographic identity changed on reopen");
        for(var s:List.of(a,b,c)){
            var id=s.edge().id();
            h.assertTrue(RoadMapNetwork.geometryStamp(old,id)==RoadMapNetwork.geometryStamp(restored,id),"Reopen invalidated road");
        }
        root.putLong("Revision",4);
        for(var tag:root.getList("Edges",net.minecraft.nbt.Tag.TAG_COMPOUND)){
            var edge=(net.minecraft.nbt.CompoundTag)tag;if(edge.getUUID("Id").equals(a.edge().id()))edge.putLong("EdgeVersion",4);
        }
        var edited=GraphStorage.read(root);
        for(var s:List.of(a,b,c)){
            var id=s.edge().id();boolean changed=RoadMapNetwork.geometryStamp(old,id)!=RoadMapNetwork.geometryStamp(edited,id);
            h.assertTrue(changed==(s!=c),"Wrong road cache invalidated "+id);
        }
        var branch=root.copy();
        for(var tag:branch.getList("Edges",net.minecraft.nbt.Tag.TAG_COMPOUND)){
            var edge=(net.minecraft.nbt.CompoundTag)tag;
            if(edge.getUUID("Id").equals(a.edge().id()))edge.putBoolean("DashedCenter",!edge.getBoolean("DashedCenter"));
        }
        var fork=GraphStorage.read(branch);
        h.assertTrue(fork.mapIdentity().equals(edited.mapIdentity())&&fork.graph.versionOf(a.edge().id())==edited.graph.versionOf(a.edge().id()),"Branch setup");
        for(var s:List.of(a,b,c)){
            var id=s.edge().id();boolean changed=RoadMapNetwork.geometryStamp(edited,id)!=RoadMapNetwork.geometryStamp(fork,id);
            h.assertTrue(changed==(s!=c),"Different same-revision branches shared the wrong cache "+id);
        }
        var mesh=CartographicMesh.capture(old.spatial,a.edge().id());
        var decoded=CartographicMesh.decode(mesh.encode());
        h.assertTrue(mesh.faces.size()==decoded.faces.size()&&mesh.chunks().equals(decoded.chunks()),"Vector geometry changed on disk round trip");
        var ink=decoded.faces.stream().filter(f->f.material()==CartographicMesh.Material.INK).toList();
        h.assertTrue(!ink.isEmpty()&&ink.stream().allMatch(CartographicMesh.Face::groundMarking),"Persisted lane paint is eligible for DH");
        h.assertTrue(decoded.faces.stream().anyMatch(f->!f.groundMarking()&&f.material()==CartographicMesh.Material.ASPHALT),"DH lost the physical deck");
        h.succeed();
    }
    private RoadMapTests(){}
}
