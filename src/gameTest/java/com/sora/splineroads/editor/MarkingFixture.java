package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerPlayer;

public final class MarkingFixture {
    public static List<UUID> build(ServerPlayer p, Point3 center){
        var store=GraphStorage.in(p.serverLevel());
        var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("o4_yellow")).findFirst().orElseThrow();
        var a=new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(-32,0,0)));
        var b=new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(32,0,0)));
        var c=RoadCurve.line(a.position(),b.position());
        var road=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),p.getUUID(),a.id(),b.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.GROUND));
        var pieces=RoadJunctions.workSections(road,33,true);
        var near=new RoadGraph.Node(UUID.randomUUID(),a.position().add(new Point3(0,0,34)));
        var far=new RoadGraph.Node(UUID.randomUUID(),b.position().add(new Point3(0,0,34)));
        var parallel=RoadCurve.line(near.position(),far.position());
        var other=new RoadGraph.Segment(near,far,new RoadGraph.Edge(UUID.randomUUID(),p.getUUID(),near.id(),far.id(),parallel.out(),parallel.in(),profile,5,RoadGraph.Structure.GROUND));
        var all=new ArrayList<>(pieces);all.add(other);VisualFeedbackScene.build(p,store,all);
        var line=divider(profile);
        var first=pieces.get(0);var msg=new CompoundTag();msg.putString("Pattern","YELLOW_DS");
        var rows=new ListTag();var row=new CompoundTag();row.putUUID("Id",first.edge().id());row.putLong("Version",store.graph.versionOf(first.edge().id()));
        row.putDouble("From",2);row.putDouble("To",8);rows.add(row);msg.put("Selected",rows);
        for(var forbidden:RoadPaint.lines(profile))if(RoadPaint.dividerFlow(profile,forbidden.key())==CrossSection.Flow.NONE){
            msg.putString("Divider",forbidden.key());reject(p,store,msg);
        }
        msg.putString("Divider",line.key());row.putDouble("From",Double.NaN);reject(p,store,msg);
        row.putDouble("From",2);row.putLong("Version",-1);reject(p,store,msg);
        row.putLong("Version",store.graph.versionOf(first.edge().id()));
        var unrelated=row.copy();unrelated.putUUID("Id",other.edge().id());unrelated.putLong("Version",store.graph.versionOf(other.edge().id()));
        rows.add(unrelated);reject(p,store,msg);rows.remove(1);
        row.putDouble("From",5);row.putDouble("To",18);
        for(var divider:RoadPaint.lines(profile)){
            var flow=RoadPaint.dividerFlow(profile,divider.key());if(flow==CrossSection.Flow.NONE)continue;
            msg.putString("Divider",divider.key());
            for(var pattern:RoadPaint.Pattern.values())if(RoadPaint.dividerPattern(pattern)){
                msg.putString("Pattern",pattern.name());var painted=LaneMarkingEdit.plan(p,store,msg).after().get(0);
                var ribbon=painted.ribbon();var newInk=RoadPaint.strips(painted,ribbon,ribbon);
                var oldInk=RoadPaint.strips(first,ribbon,ribbon);
                int color=pattern.yellow?0xffcc40:0xf8f8f4;
                for(double station:new double[]{2,21})if(!section(oldInk,station).equals(section(newInk,station)))throw new IllegalStateException("Paint changed outside interval");
                for(var otherLine:RoadPaint.lines(profile))if(!otherLine.key().equals(divider.key())){
                    for(double m:new double[]{7,10})if(!bandAt(oldInk,m,otherLine.x()).equals(bandAt(newInk,m,otherLine.x())))throw new IllegalStateException("Paint leaked onto a neighbouring line");
                }
                boolean firstDashed=pattern.name().endsWith("_DS"),secondDashed=pattern.name().endsWith("_SD");
                if(firstDashed||secondDashed){
                    double delta=(.09+divider.standard().width()/2)*(flow==CrossSection.Flow.FORWARD?1:-1);
                    expectInk(newInk,7,divider.x()-delta,color,true);expectInk(newInk,7,divider.x()+delta,color,true);
                    expectInk(newInk,10,divider.x()-delta,color,!firstDashed);expectInk(newInk,10,divider.x()+delta,color,!secondDashed);
                }else{
                    expectInk(newInk,7,divider.x(),color,true);expectInk(newInk,10,divider.x(),color,!pattern.name().startsWith("DASH_"));
                }
            }
        }
        return pieces.stream().map(part->part.edge().id()).toList();
    }
    private static List<String> section(List<RoadPaint.Strip> ink,double m){
        return ink.stream().filter(s->s.a().length()<=m&&s.b().length()>m).map(s->s.left()+","+s.right()+","+s.color()).sorted().toList();
    }
    private static List<Integer> bandAt(List<RoadPaint.Strip> ink,double m,double x){
        return ink.stream().filter(s->s.a().length()<=m&&s.b().length()>m&&Math.abs((s.left()+s.right())/2-x)<.4).map(RoadPaint.Strip::color).sorted().toList();
    }
    private static void expectInk(List<RoadPaint.Strip> ink,double m,double x,int color,boolean expected){
        boolean on=ink.stream().anyMatch(s->s.a().length()<=m&&s.b().length()>m&&s.left()<x&&s.right()>x&&s.color()==color);
        if(on!=expected)throw new IllegalStateException("Ink at station "+m+", offset "+x+", color "+color+" is "+on);
    }
    private static void reject(ServerPlayer p,GraphStorage store,CompoundTag msg){
        try{LaneMarkingEdit.plan(p,store,msg);}catch(IllegalArgumentException expected){return;}
        throw new IllegalStateException("Accepted invalid divider edit "+msg);
    }
    public static RoadPaint.Line divider(CrossSection p){
        return RoadPaint.lines(p).stream().filter(l->RoadPaint.dividerFlow(p,l.key())==CrossSection.Flow.FORWARD).findFirst().orElseThrow();
    }
    public static boolean painted(RoadGraph.Segment s){
        var style=s.edge().profile().markings().get(divider(s.edge().profile()).key());
        return style!=null&&!style.ranges().isEmpty();
    }
    public static void verifySaved(ServerPlayer p,List<UUID> ids){
        var store=GraphStorage.read(GraphStorage.in(p.serverLevel()).save(new CompoundTag()));
        double total=0;
        for(var id:ids){
            var road=store.graph.segment(id);var profile=road.edge().profile();var line=divider(profile);
            var style=profile.markings().get(line.key());
            if(style.ranges().size()!=1)throw new IllegalStateException("unexpected ranges "+style);
            var local=style.ranges().get(0);
            if(local.pattern()!=RoadPaint.Pattern.YELLOW_DS)throw new IllegalStateException("wrong style "+local);
            for(var other:profile.markings().entrySet())if(!other.getKey().equals(line.key())&&!other.getValue().ranges().isEmpty())throw new IllegalStateException("Other line changed");
            total+=local.to()-local.from();
            var path=road.ribbon();var strips=RoadPaint.strips(road,path,path);
            var yellow=strips.stream().filter(s->s.color()==0xffcc40&&Math.abs((s.left()+s.right())/2-line.x())<.4).toList();
            if(yellow.isEmpty()||yellow.stream().anyMatch(s->s.a().length()+road.edge().paintPhase()<local.from()-1e-7||s.b().length()+road.edge().paintPhase()>local.to()+1e-7))
                throw new IllegalStateException("Paint escaped station range "+local);
            for(var cut:RoadJunctions.splitAtMeters(road,road.ribbon().length()-4)){
                var ribbon=cut.ribbon();
                var part=cut.edge().profile().markings().get(line.key());double phase=cut.edge().paintPhase();
                if(part!=null&&part.ranges().stream().anyMatch(r->r.from()<phase-1e-6||r.to()>phase+ribbon.length()+1e-6))
                    throw new IllegalStateException("Split copied markings beyond the child");
                var ink=RoadPaint.strips(cut,ribbon,ribbon).stream().filter(s->s.color()==0xffcc40&&Math.abs((s.left()+s.right())/2-line.x())<.4);
                if(ink.anyMatch(s->s.a().length()+cut.edge().paintPhase()<local.from()-1e-6||s.b().length()+cut.edge().paintPhase()>local.to()+1e-6))
                    throw new IllegalStateException("Split moved absolute range");
            }
        }
        if(total<10||total>24)throw new IllegalStateException("Wrong selection length "+total);
    }
}
