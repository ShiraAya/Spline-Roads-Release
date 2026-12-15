package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads") @PrefixGameTestTemplate(false)
public final class BusSignalWorldTests {
    static CrossSection profile(){
        var ordinary=StandardSections.ALL.stream().map(StandardSections.Preset::section)
                .filter(p->p.id().equals("o4_yellow_walk")).findFirst().orElseThrow();
        var bands=new ArrayList<>(ordinary.bands());
        int first=-1,last=-1;
        for(int i=0;i<bands.size();i++)if(bands.get(i).kind()==CrossSection.Kind.MOTOR){if(first<0)first=i;last=i;}
        for(int i:new int[]{first,last}){
            var b=bands.get(i);bands.set(i,new CrossSection.Band(b.id(),CrossSection.Kind.BUS,b.direction(),b.width(),b.height(),b.material()));
        }
        return new CrossSection("signal_bus_walk",1,bands);
    }
    static UUID build(ServerPlayer player,Point3 center,boolean slip){
        var store=GraphStorage.in(player.serverLevel());
        var node=new RoadGraph.Node(UUID.randomUUID(),center);var roads=new ArrayList<RoadGraph.Segment>();
        for(int[] d:new int[][]{{102,0},{0,102},{-102,0},{0,-102}})
            roads.add(FourthRoundTests.arm(node,d[0],d[1],player.getUUID(),profile()));
        FourthRoundTests.commit(player,store,List.of(),roads);
        var hub=store.spatial.hub(node.id());
        if(slip){
            // The outer sidewalk bends into the space between the two loaded arms.
            // This synchronous test surveys the same chunks the preview job would request.
            var level=player.serverLevel();
            for(var road:roads)for(long chunk:SpatialRoads.Geometry.of(road).chunks()){
                int cx=net.minecraft.world.level.ChunkPos.getX(chunk),cz=net.minecraft.world.level.ChunkPos.getZ(chunk);
                for(int x=cx-2;x<=cx+2;x++)for(int z=cz-2;z<=cz+2;z++)level.getChunk(x,z);
            }
            var hosts=new HashMap<UUID,RoadGraph.Segment>();
            var updated=SlipTurns.plan(hub,roads,SlipTurns.choices(hub,roads,false).get(0),false,player.getUUID(),
                    id->store.spatial.incident(id).stream().map(store.graph::segment).toList(),hosts,EditorServer.slipTerrain(player.serverLevel(),false));
            FourthRoundTests.commit(player,store,new ArrayList<>(hosts.values()),updated);
            hub=store.spatial.hub(node.id());
            for(var id:hub.cuts().keySet())checkClassicStop(RoadJunctions.Arm.at(store.graph.segment(id),hub.node()),center);
            var oldRoads=new ArrayList<RoadGraph.Segment>();
            var current=updated.stream().map(s->store.graph.segment(s.edge().id())).toList();
            for(var road:current){
                var form=road.edge().form();
                var oldFaces=new ArrayList<>(form.faces());
                form.faces().stream().filter(f->f.layer()==RoadForm.Layer.DECK).findFirst().ifPresent(f->oldFaces.add(new RoadForm.Face(f.a(),f.b(),f.c(),0xc46558,RoadForm.Layer.BUS_PAVEMENT,0)));
                var legacy=new RoadForm(form.group(),form.kind(),form.rows(),oldFaces,form.islandAnchor(),form.medianGaps());
                oldRoads.add(new RoadGraph.Segment(road.start(),road.end(),road.edge().withForm(legacy)));
            }
            // Refresh an already-built group with the surface layers an older world stored.
            var repainted=ClassicTurnPaint.rebuild(hub.node(),oldRoads,EditorServer.slipTerrain(player.serverLevel(),false));
            FourthRoundTests.commit(player,store,current,repainted);
            hub=store.spatial.hub(node.id());
        }
        var hubNow=hub;var request=new CompoundTag();request.putString("Op","signal");request.putUUID("Node",node.id());
        var mounts=new HashMap<UUID,TrafficSignals.Mount>();var selected=new ListTag();
        for(var arm:TrafficSignals.approaches(hubNow,store.graph::segment)){
            UUID port=TrafficSignals.port(arm);var id=arm.segment().edge().id();
            var item=new CompoundTag();item.putUUID("Id",id);item.putLong("Version",store.graph.versionOf(id));selected.add(item);
            var left=hubNow.turns().stream().filter(t->t.key().from().equals(port)&&t.movement().equals("左转"))
                    .map(t->t.key().lane()).findFirst().map(Set::of).orElse(Set.of());
            mounts.put(port,new TrafficSignals.Mount(mounts.size()%2,1,true,left));
        }
        request.put("Signal",GraphStorage.signals(new TrafficSignals(true,15,3,1,0,mounts)));request.put("Selected",selected);
        var change=EditorServer.changes(player,store,request);var geometry=EditorServer.validateChange(player,store,change);
        change=TerrainEdits.prepare(player,store,change,geometry);
        EditorServer.applyChange(player,store,store.graph.revision(),change,geometry);EditorServer.checkpoint(player,change);
        hub=store.spatial.hub(node.id());
        for(var id:hub.cuts().keySet()){
            var road=store.graph.segment(id);var arm=RoadJunctions.Arm.at(road,hub.node());var path=store.spatial.ribbon(id);
            var head=TrafficSignals.heads(road,road.ribbon()).stream().filter(h->h.kind()==TrafficSignals.HeadKind.VEHICLE).findFirst().orElseThrow();
            var relative=head.origin().sub(center);
            if(relative.x()*arm.x()+relative.z()*arm.z()>=0||Math.abs(relative.y()-6.8)>.01||
                    head.frontX()*arm.x()+head.frontZ()*arm.z()<.99||head.pole().height()<7)
                throw new IllegalStateException("Far-side signal is misplaced "+head);
            if(slip){checkClassicStop(arm,center);continue;}
            double cut=hub.cuts().get(id),stop=JunctionMarkings.stopDistance(road,arm.starts(),cut);
            double stripe=arm.starts()?stop-2:road.ribbon().length()-stop+2;
            double lane=arm.starts()?stop+2:road.ribbon().length()-stop-2;
            double lateral=-road.edge().profile().width()/2;
            for(var band:road.edge().profile().bands()){
                double mid=lateral+band.width()/2;lateral+=band.width();
                if(band.kind()==CrossSection.Kind.BUS&&(!path.plainBusPavement(stripe,stripe,mid)||path.plainBusPavement(lane,lane,mid)))
                    throw new IllegalStateException("Bus surface does not change at the stop bar "+id);
            }
            var approach=arm.starts()?road.start():road.end();double lower=stop-.23,upper=stop+.23;boolean sawBar=false;
            for(var patch:hub.paint())if(patch.kind()==JunctionMarkings.Kind.STOP){
                var offset=patch.a().sub(approach.position());double meter=offset.x()*arm.x()+offset.z()*arm.z();
                if(meter<lower||meter>upper)continue;
                for(var pt:List.of(patch.a(),patch.b(),patch.c(),patch.d())){
                    var delta=pt.sub(approach.position());double across=-delta.x()*arm.z()+delta.z()*arm.x();
                    if(Math.abs(across)<.189)throw new IllegalStateException("Stop bar enters the double yellow lines");
                }
                sawBar=true;
            }
            if(!sawBar)throw new IllegalStateException("No stop line on approach");
        }
        return node.id();
    }
    static void addOldOverlay(ServerPlayer player,UUID node){
        var store=GraphStorage.in(player.serverLevel());var hub=store.spatial.hub(node);
        var arm=hub.cuts().keySet().stream().map(store.graph::segment).map(s->RoadJunctions.Arm.at(s,hub.node()))
                .filter(a->a.x()>.95).findFirst().orElseThrow();
        var road=arm.segment();var form=road.edge().form();var faces=new ArrayList<>(form.faces());var origin=road.start().position();
        var a=arm.ribbon().station(25).at(-8).sub(origin);var b=arm.ribbon().station(25).at(-4).sub(origin);
        var c=arm.ribbon().station(44).at(-4).sub(origin);var d=arm.ribbon().station(44).at(-8).sub(origin);
        faces.add(new RoadForm.Face(a,b,c,0xc46558,RoadForm.Layer.BUS_PAVEMENT));faces.add(new RoadForm.Face(a,c,d,0xc46558,RoadForm.Layer.BUS_PAVEMENT));
        var saved=new RoadForm(form.group(),form.kind(),form.rows(),faces,form.islandAnchor(),form.medianGaps());
        FourthRoundTests.commit(player,store,List.of(road),List.of(new RoadGraph.Segment(road.start(),road.end(),road.edge().withForm(saved))));
    }
    public static String jobReason(ServerPlayer player,UUID id){
        for(var item:GraphStorage.in(player.serverLevel()).jobs.save()){
            var t=(CompoundTag)item;if(t.getUUID("Id").equals(id))return t.getString("QueueReason");
        }
        throw new IllegalStateException("Missing server job "+id);
    }
    private static void checkClassicStop(RoadJunctions.Arm arm,Point3 center){
        var road=arm.segment();var form=road.edge().form();var offset=road.start().position().sub(center);
        var faces=form.faces();
        if(faces.stream().anyMatch(f->f.layer()==RoadForm.Layer.BUS_PAVEMENT))throw new IllegalStateException("Legacy red bus overlay remains after repaint");
        // Measure the outside edge of the surveyed double yellow on this approach.
        // The road's editable paint width applies to both ordinary and turning groups.
        double yellowEdge=0;
        for(var f:faces)if(f.layer()==RoadForm.Layer.PAINT&&f.color()==0xffcc40)
            for(var vertex:List.of(f.a(),f.b(),f.c())){
                var p=vertex.add(offset);
                yellowEdge=Math.max(yellowEdge,Math.abs(-p.x()*arm.z()+p.z()*arm.x()));
            }
        if(yellowEdge<.1)throw new IllegalStateException("No surveyed double yellow to check");
        boolean bar=false;
        for(var f:faces){
            if(f.layer()!=RoadForm.Layer.PAINT)continue;
            double min=Double.POSITIVE_INFINITY,max=-min,inner=Double.NEGATIVE_INFINITY,outer=-inner;
            for(var vertex:List.of(f.a(),f.b(),f.c())){
                var p=vertex.add(offset);double station=p.x()*arm.x()+p.z()*arm.z();
                double lateral=-p.x()*arm.z()+p.z()*arm.x();
                min=Math.min(min,station);max=Math.max(max,station);outer=Math.min(outer,lateral);inner=Math.max(inner,lateral);
            }
            if(min<0||Math.abs(max-min-.45)>.02||inner-outer<2)continue;
            if(inner> -yellowEdge+1e-5)throw new IllegalStateException("Baked stop bar enters the double yellow lines: stop="+inner+" outside stripe="+yellowEdge);
            bar=true;
        }
        if(!bar)throw new IllegalStateException("No baked stop bar on incoming carriageway");
    }
    @GameTest(template="flat_plot",timeoutTicks=700)
    public static void signalAndBusPavementAtOrdinaryAndSlipJunctions(GameTestHelper h){
        var player=net.minecraftforge.common.util.FakePlayerFactory.get(h.getLevel(),new com.mojang.authlib.GameProfile(UUID.randomUUID(),"BusSignals"));
        var start=h.absolutePos(new BlockPos(0,0,0));
        for(boolean slip:List.of(false,true)){
            var center=new Point3(start.getX()+47200.5,-60,start.getZ()+6300.5+(slip?256:0));
            player.moveTo(center.x(),center.y(),center.z());build(player,center,slip);
        }
        h.succeed();
    }
}
