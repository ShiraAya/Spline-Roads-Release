package com.sora.splineroads.editor;

import com.sora.splineroads.SplineTools;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

/** Opt-in flat-world fixture. The names use the same port keys as the text tool. */
public final class MouthReview {
    private static final String[] NAMES={"来路|Entry","机场|Airport","东站|East Stn","东站|East Hub",
            "中央商务区|Central Business District","西区|West","大学城|Campus","滨江北路|Riverside"};
    private static Point3 center(int site){return new Point3(420*site,-59.96,150);}
    public static void install(ServerPlayer p){
        var store=GraphStorage.in(p.serverLevel());
        for(int site=0;site<5;site++){
            var origin=center(site);boolean left=site==2;
            var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section)
                    .filter(s->s.id().equals("o2_yellow")).findFirst().orElseThrow();
            if(left)profile=StandardSections.mirror(profile);
            var ring=site==0?List.<RoadGraph.Segment>of():Roundabouts.create(p.getUUID(),origin,44,1,left,false,RoadGraph.Structure.GROUND,5);
            var pieces=new ArrayList<>(ring);
            var ordinary=new RoadGraph.Node(UUID.randomUUID(),origin);
            int[] indices=switch(site){
                case 3->new int[]{0,2,6};
                case 4->new int[]{0,2,4,6};
                default->new int[]{0,1,2,3,4,5,6,7};
            };
            for(int i:indices){
                var a=site==0?ordinary:ring.get(i).start();
                double angle=Math.toRadians(new double[]{-90,-45,0,45,79,101,150,200}[i]);
                var dir=site==0?new Point3(Math.cos(angle),0,Math.sin(angle)):a.position().sub(origin).mul(1d/44);
                var b=new RoadGraph.Node(UUID.randomUUID(),a.position().add(dir.mul(128)));
                var c=RoadCurve.line(a.position(),b.position());
                String name=site==4?"":site==0&&i==5?"中央大道|Avenue":NAMES[i];
                var edge=new RoadGraph.Edge(UUID.randomUUID(),p.getUUID(),a.id(),b.id(),c.out(),c.in(),profile.withRoadName(name),5,RoadGraph.Structure.GROUND);
                pieces.add(new RoadGraph.Segment(a,b,edge));
            }
            for(var road:pieces)store.graph.insert(store.graph.revision(),road);
            store.spatial.installAll(pieces);
        }
        store.setDirty();
    }
    public static List<Gantries.Inscription> aim(ServerPlayer p,int site){
        var store=GraphStorage.in(p.serverLevel());
        var at=center(site).add(site==0?new Point3(0,0,0):site==2?new Point3(44,0,0):new Point3(0,0,-44));
        var hub=store.spatial.hubs().stream().min(Comparator.comparingDouble(h->h.node().position().distance(at))).orElseThrow();
        var sign=hub.furniture().stream().filter(f->f.key().slot()==0).min(Comparator.comparingDouble(f->f.foot().z())).orElseThrow();
        var foot=sign.foot();
        var pts=sign.faces().stream().flatMap(f->java.util.stream.Stream.of(f.a(),f.b(),f.c())).filter(v->v.y()>foot.y()+5.25).toList();
        var xs=pts.stream().mapToDouble(Point3::x).summaryStatistics();var zs=pts.stream().mapToDouble(Point3::z).summaryStatistics();
        var x=(xs.getMax()+xs.getMin())*.5;var z=(zs.getMax()+zs.getMin())*.5;
        p.getAbilities().flying=true;p.onUpdateAbilities();
        p.teleportTo(p.serverLevel(),x+(site==2?3.6:0),foot.y()+4.58,z-(site==2?0:3.6),site==2?90:0,0);
        p.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(SplineTools.TEXT_TOOL.get()));
        if(site>0&&!hub.turns().stream().anyMatch(t->t.key().to().equals(sign.key().port())))throw new AssertionError("full lap missing");
        System.out.println("BOARD-SITE "+site+" fields="+sign.fields().size()+" values="+sign.words().values());
        return hub.labels().stream().filter(Gantries.Inscription::fitInk).toList();
    }
    public static void edit(ServerPlayer p,boolean reopen){
        var store=GraphStorage.in(p.serverLevel());var reply=new CompoundTag();
        SignTextEdits.command(p,store,EditorNetwork.message("openSignText"),reply);
        var fields=reply.getList("Fields",Tag.TAG_COMPOUND);var keys=new ArrayList<String>();
        for(int i=0;i<fields.size();i++){
            var f=fields.getCompound(i);
            if(Set.of("Central Business District","Avenue","Central CBD").contains(f.getString("Value")))keys.add(f.getString("Key"));
        }
        if(keys.size()!=2||keys.get(0).equals(keys.get(1)))throw new AssertionError(reply);
        if(reopen&&!fields.toString().contains("Central CBD"))throw new AssertionError("saved edit missing");
        var request=EditorNetwork.message("saveSignText");request.putUUID("Token",reply.getUUID("Token"));
        var words=new CompoundTag();words.putString(keys.get(reopen?1:0),reopen?"Avenue 2":"Central CBD");request.put("Words",words);
        var saved=new CompoundTag();SignTextEdits.command(p,store,request,saved);
        if(!saved.getBoolean("SignTextSaved"))throw new AssertionError(saved);
        System.out.println("BOARD-EDIT reopen="+reopen+" saved="+words);
    }
    private MouthReview(){}
}
