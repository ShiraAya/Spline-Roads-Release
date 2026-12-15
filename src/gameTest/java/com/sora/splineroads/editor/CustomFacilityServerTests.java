package com.sora.splineroads.editor;

import com.sora.splineroads.editor.models.FacilityCatalog;
import com.sora.splineroads.graph.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads") @PrefixGameTestTemplate(false)
public final class CustomFacilityServerTests {
    @GameTest(template="flat_plot",timeoutTicks=400)
    public static void loadServerOwnedGeometry(GameTestHelper h)throws Exception{
        var dir=Path.of("sr_facilities");
        h.assertTrue(Files.isDirectory(dir),"server startup did not create sr_facilities");
        if(!Files.exists(dir.resolve("灯架.bbmodel")))CustomFacilityChecks.install(dir,Path.of(System.getProperty("sr.facilityFixtures")));
        FacilityCatalog.reload();CustomFacilityChecks.catalog();
        verifyRejectedInputs(Path.of(System.getProperty("sr.facilityFixtures")));
        var level=h.getLevel();var p=FakePlayerFactory.get(level,new com.mojang.authlib.GameProfile(UUID.randomUUID(),"FacilityTester"));
        var pos=h.absolutePos(new BlockPos(2,2,2));p.moveTo(pos.getX(),pos.getY(),pos.getZ());
        var model=FacilityCatalog.current().byId().values().stream().filter(m->m.name.equals("灯架")).findFirst().orElseThrow();
        var msg=EditorNetwork.message("streetDecor");msg.putString("Kind","CUSTOM");msg.putString("Model",model.id);
        msg.putInt("Rotation",3);msg.put("Foot",GraphStorage.point(new Point3(pos.getX(),pos.getY(),pos.getZ())));
        StreetDecorStore.command(p,msg,new CompoundTag());
        var item=StreetDecorStore.server(level).objects().stream().filter(d->d.owner.equals(p.getUUID())).findFirst().orElseThrow();
        CustomFacilityChecks.collision(p,item.id);
        LargeFacilityChecks.extendedGeometry(Path.of(System.getProperty("sr.facilityFixtures")));
        LargeFacilityChecks.over4096(Path.of(System.getProperty("sr.facilityFixtures")));
        var candidate=System.getProperty("sr.facilityWalkFile");
        if(candidate!=null)FacilityBuildingWalk.verify(h,p,Path.of(candidate));
        checkSignRules(h);
        h.succeed();
    }
    private static void verifyRejectedInputs(Path fixtures)throws Exception{
        Path root=Files.createTempDirectory(Path.of("."),"facility-validation-");
        var good=Files.createDirectory(root.resolve("good"));
        for(var name:List.of("fixture.json","fixture.png"))Files.copy(fixtures.resolve("java").resolve(name),good.resolve(name));
        var tooBig=Files.createDirectory(root.resolve("oversize"));
        Files.copy(good.resolve("fixture.json"),tooBig.resolve("fixture.json"));
        var png=Files.readAllBytes(good.resolve("fixture.png"));
        java.nio.ByteBuffer.wrap(png).putInt(16,4096);
        Files.write(tooBig.resolve("fixture.png"),png);
        var ambiguous=Files.createDirectory(root.resolve("ambiguous"));
        for(var name:List.of("one.json","two.json"))Files.copy(good.resolve("fixture.json"),ambiguous.resolve(name));
        var json=com.google.gson.JsonParser.parseString(Files.readString(fixtures.resolve("灯架.bbmodel"))).getAsJsonObject();
        json.getAsJsonArray("elements").get(0).getAsJsonObject().addProperty("type","mesh");
        Files.writeString(root.resolve("mesh.bbmodel"),json.toString());
        var checked=FacilityCatalog.load(root);
        if(checked.byId().size()!=1||!checked.byId().values().iterator().next().name.equals("good")||checked.errors().size()!=3)
            throw new AssertionError("import errors did not isolate invalid entries: "+checked.errors());
    }
    private static void checkSignRules(GameTestHelper h){
        for(boolean left:List.of(false,true)){
            var center=new Point3(0,60,0);var owner=UUID.randomUUID();
            var ring=Roundabouts.create(owner,center,30,1,left,false,RoadGraph.Structure.GROUND,5);
            var profiles=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("o4_yellow")).findFirst().orElseThrow();
            if(left){var b=new ArrayList<>(profiles.bands());Collections.reverse(b);profiles=new CrossSection("left",1,b);}
            var all=new ArrayList<>(ring);var entries=new ArrayList<RoadJunctions.Arm>();
            for(int index:List.of(0,2,4,6)){
                var a=ring.get(index).start();var b=new RoadGraph.Node(UUID.randomUUID(),a.position().add(a.position().sub(center).mul(3)));
                var c=RoadCurve.line(a.position(),b.position());
                var s=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),owner,a.id(),b.id(),c.out(),c.in(),profiles,5,RoadGraph.Structure.GROUND));
                all.add(s);entries.add(RoadJunctions.Arm.at(s,a));
            }
            var local=new HashMap<UUID,List<RoadJunctions.Arm>>();var hubs=new HashMap<UUID,RoadJunctions.Hub>();
            for(var s:ring){
                var n=s.start();var near=all.stream().filter(r->r.start().id().equals(n.id())||r.end().id().equals(n.id())).toList();
                local.put(n.id(),near.stream().map(r->RoadJunctions.Arm.at(r,n)).toList());
                var hub=RoadJunctions.hub(n,near);if(hub!=null)hubs.put(n.id(),hub);
            }
            var entry=entries.get(0);var restricted=entries.get(1);var blocked=TrafficSignals.port(restricted);
            var posted=hubs.get(entry.segment().start().id());
            h.assertTrue(posted.turns().stream().anyMatch(t->t.key().to().equals(TrafficSignals.port(entry))),"legal full-lap departure unavailable");
            var node=restricted.segment().start();var rules=new HashMap<RoadGraph.TurnKey,Boolean>();
            hubs.get(node.id()).options().stream().filter(t->t.key().to().equals(blocked)).forEach(t->rules.put(t.key(),false));
            h.assertTrue(!rules.isEmpty(),"missing legal turns to restrict");
            var changed=new RoadGraph.Node(node.id(),node.position(),rules,null,node.signals(),node.curveCut());
            hubs.put(node.id(),RoadJunctions.hub(changed,local.get(node.id()).stream().map(RoadJunctions.Arm::segment).toList()));
            var diagram=new RoundaboutSigns(ring,local,hubs::get).from(entry);
            var arms=diagram.exits().stream().map(e->TrafficSignals.port(e.arm())).collect(java.util.stream.Collectors.toSet());
            h.assertTrue(arms.equals(Set.of(TrafficSignals.port(entries.get(2)),TrafficSignals.port(entries.get(3)))),"posted restricted exits (left="+left+"): "+arms+" expected "+Set.of(TrafficSignals.port(entries.get(2)),TrafficSignals.port(entries.get(3))));
            var ordinary=entries.stream().map(a->{
                var b=a.segment().end();var n=new RoadGraph.Node(owner,center);
                var c=RoadCurve.line(center,b.position());
                return new RoadGraph.Segment(n,b,new RoadGraph.Edge(UUID.randomUUID(),owner,n.id(),b.id(),c.out(),c.in(),a.segment().edge().profile(),5,RoadGraph.Structure.GROUND));
            }).toList();
            var cross=RoadJunctions.hub(ordinary.get(0).start(),ordinary);
            h.assertTrue(cross.furniture().stream().filter(f->f.key().slot()==0).count()==4,"ordinary cross lost advance signs");
            for(var f:cross.furniture())if(f.key().slot()==0)h.assertTrue(f.fields().stream().filter(k->k.startsWith("arm:")).map(k->k.split("/")[0]).distinct().count()==3,"ordinary sign lost a destination");
        }
    }
}
