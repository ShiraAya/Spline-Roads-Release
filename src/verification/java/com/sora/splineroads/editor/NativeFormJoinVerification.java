package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import java.nio.file.*;
import java.io.IOException;

/** An editable road must meet a saved native portal without exposing terrain or paving its excavation. */
public final class NativeFormJoinVerification {
    private static final UUID OWNER=new UUID(0,13501);
    private static final Point3 ORIGIN=new Point3(941.25,63,-127.75),DOWN=new Point3(0,-1,0);
    private static int checks;
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private static CrossSection profile(String id){return StandardSections.ALL.stream().map(StandardSections.Preset::section)
            .filter(p->p.id().equals(id)).findFirst().orElseThrow().withLighting(StreetLights.Config.OFF);}
    private static CrossSection reverse(CrossSection p){
        var bands=new ArrayList<CrossSection.Band>();
        for(var b:p.bands())bands.add(0,new CrossSection.Band(b.id(),b.kind(),
                b.direction()==CrossSection.Flow.FORWARD?CrossSection.Flow.REVERSE:
                b.direction()==CrossSection.Flow.REVERSE?CrossSection.Flow.FORWARD:CrossSection.Flow.NONE,
                b.width(),b.height(),b.material(),b.planting(),b.spacing(),b.tactile()));
        return new CrossSection(p.id()+"_reverse",1,bands,p.dashedCenter(),p.markings(),p.roadClass(),p.medianConversion(),p.lighting(),p.bridge());
    }
    private static RoadGraph.Node node(Point3 p){return new RoadGraph.Node(UUID.randomUUID(),p);}
    private static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,RoadCurve c,CrossSection p,RoadGraph.Structure structure){
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),OWNER,a.id(),b.id(),c.out(),c.in(),p,5,structure));
    }
    private static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,CrossSection p,RoadGraph.Structure structure){
        return road(a,b,RoadCurve.line(a.position(),b.position()),p,structure);
    }
    private record Scene(SpatialRoads index,List<RoadGraph.Segment> nativeRoads,RoadGraph.Segment endpoint,
            RoadGraph.Segment ordinary,RoadGraph.Node joint,Point3 along,Point3 right,boolean ordinaryStarts) implements AutoCloseable {
        public void close(){index.close();}
        List<RoadEnvelope.Deck> decks(){var result=new ArrayList<RoadEnvelope.Deck>();
            for(var r:nativeRoads)if(r.edge().form()!=null&&r.edge().form().kind()==RoadForm.Kind.ACCESS_HOST)result.addAll(index.solid(r.edge().id()));
            result.addAll(index.solid(ordinary.edge().id()));return result;}
    }
    private static Scene scene(double angle,double bend,boolean hostBack,boolean drawBack,boolean curved,
            String ordinaryProfile,double length,boolean equalAccess){
        var along=new Point3(Math.cos(angle),0,Math.sin(angle));var right=new Point3(-Math.sin(angle),0,Math.cos(angle));
        var a=node(ORIGIN);var b=node(ORIGIN.add(along.mul(320)));var source=profile("o6_green");
        var host=road(hostBack?b:a,hostBack?a:b,hostBack?reverse(source):source,RoadGraph.Structure.GROUND);
        var access=profile(equalAccess?"o6_green":"o4_rail");
        var t=node(ORIGIN.add(along.mul(180)).add(new Point3(0,-12,0)));
        var te=node(ORIGIN.add(along.mul(250)).add(new Point3(0,-12,0)));
        var target=road(t,te,access,RoadGraph.Structure.OPEN_CUT);
        double local=hostBack?296:24;
        var landing=node(DrawnAccess.landing(host,local,access,hostBack));
        var link=road(landing,t,access,RoadGraph.Structure.AUTO);
        var nativeRoads=DrawnAccess.plan(List.of(host),host,local,target,t.id(),List.of(link),OWNER);
        var endpoint=nativeRoads.stream().filter(r->r.start().id().equals(a.id())||r.end().id().equals(a.id())).findFirst().orElseThrow();
        if(endpoint.edge().form()==null)throw new AssertionError("fixture did not reach saved surface endpoint");
        var direction=new Point3(Math.cos(angle+bend),0,Math.sin(angle+bend));
        var far=node(ORIGIN.sub(direction.mul(length)));var c=RoadCurve.line(far.position(),a.position());
        if(curved){var offset=new Point3(-direction.z(),0,direction.x()).mul(Math.min(3,length*.03));
            c=new RoadCurve(c.start(),c.out().add(offset),c.in().add(offset),c.end());}
        if(drawBack)c=new RoadCurve(c.end(),c.in(),c.out(),c.start());
        var plainProfile=profile(ordinaryProfile);
        var ordinary=road(drawBack?a:far,drawBack?far:a,c,drawBack?reverse(plainProfile):plainProfile,RoadGraph.Structure.GROUND);
        var index=new SpatialRoads();index.installAll(nativeRoads);index.install(target);index.install(ordinary);
        return new Scene(index,nativeRoads,endpoint,ordinary,a,along,right,drawBack);
    }
    private static boolean covered(Point3 p,List<RoadEnvelope.Deck> decks){
        var ray=p.add(new Point3(0,2,0));
        for(var d:decks)if(d.ray(ray,DOWN)<2.5)return true;return false;
    }
    private static double distanceFromJoint(Scene scene,RoadRibbon.Station row){
        var path=scene.index().ribbon(scene.ordinary().edge().id());
        return scene.ordinaryStarts()?row.length():path.length()-row.length();
    }
    private static void verify(Scene scene){
        var path=scene.index().ribbon(scene.ordinary().edge().id());var raw=scene.ordinary().ribbon();
        var end=path.station(scene.ordinaryStarts()?0:path.length());
        var saved=scene.endpoint().ribbon();boolean nativeStarts=scene.endpoint().start().id().equals(scene.joint().id());
        var fixed=saved.station(nativeStarts?0:saved.length());
        int sign=scene.ordinaryStarts()==nativeStarts?-1:1;
        check(Math.hypot(end.rightX()-sign*fixed.rightX(),end.rightZ()-sign*fixed.rightZ())<1e-10,
                "ordinary end still uses half a miter against the saved native square end");
        var all=scene.decks();
        double half=Math.min(scene.ordinary().edge().profile().width()/2,
                fixed.at(scene.endpoint().edge().profile().width()/2).distance(fixed.center()))-.3;
        for(double lateral=-half;lateral<=half;lateral+=.55)for(double outside:new double[]{.0001,.005,.03}){
            var p=scene.joint().position().add(scene.right().mul(lateral)).sub(scene.along().mul(outside));
            check(covered(p,all),"terrain gap immediately outside saved portal at lateral "+lateral+" offset "+outside);
        }
        for(var row:path.stations())check(row.center().distance(raw.station(row.length()).center())<1e-9,"joining a saved end changed authored centerline");
        for(var strip:RoadPaint.strips(scene.ordinary(),raw,path)){
            if(Math.min(distanceFromJoint(scene,strip.a()),distanceFromJoint(scene,strip.b()))>24)continue;
            var a=strip.a().at(strip.left());var b=strip.a().at(strip.right());
            var c=strip.b().at(strip.right());var d=strip.b().at(strip.left());
            for(var p:List.of(a,b,c,d,a.mix(b,.5),b.mix(c,.5),c.mix(d,.5),d.mix(a,.5),a.mix(c,.5)))
                check(covered(p,all),"joined lane/outer paint escaped actual pavement at "+p);
        }
        int opening=0,seams=0;
        for(var nativeRoad:scene.nativeRoads()){
            var form=nativeRoad.edge().form();if(form==null||form.kind()!=RoadForm.Kind.ACCESS_HOST)continue;
            check(scene.index().get(nativeRoad.edge().id()).segment().edge().form()==form,"join rewrote authoritative native cut faces");
            check(scene.index().solid(nativeRoad.edge().id()).equals(form.decks(nativeRoad.start().position(),nativeRoad.edge().clearance())),
                    "saved native cut surface was replaced by full profile pavement");
            for(var gap:form.medianGaps())if(gap.low()<0&&gap.high()>0&&gap.to()-gap.from()>.5){
                var p=nativeRoad.ribbon().station((gap.from()+gap.to())/2).at(0);
                check(!covered(p,all),"ordinary join filled the native excavation");opening++;
            }
            // Work-section seams inside one saved access remain coincident even
            // though neither of their clipped surfaces may use an ordinary miter.
            for(var mate:scene.nativeRoads())if(mate!=nativeRoad&&nativeRoad.end().id().equals(mate.start().id())&&
                    mate.edge().form()!=null&&mate.edge().form().kind()==RoadForm.Kind.ACCESS_HOST){
                var first=nativeRoad.ribbon().station(nativeRoad.ribbon().length());var second=mate.ribbon().station(0);
                double h=nativeRoad.edge().profile().width()/2;
                for(double x:new double[]{-h,0,h})check(first.at(x).distance(second.at(x))<1e-7,"two native work sections changed their surveyed seam");
                seams++;
            }
        }
        check(opening>0&&seams>0,"fixture did not verify the open cut and native/native seam");
    }
    private static void lifecycle(Scene scene){
        var before=scene.index().ribbon(scene.ordinary().edge().id());
        var saved=scene.index().solid(scene.endpoint().edge().id());
        scene.index().remove(scene.ordinary().edge().id());scene.index().install(scene.ordinary());
        check(scene.index().ribbon(scene.ordinary().edge().id()).equals(before),"remove/restore kept an obsolete half-miter");
        check(scene.index().solid(scene.endpoint().edge().id()).equals(saved),"neighbour removal changed native excavation faces");
        try(var copy=scene.index().planningCopy()){
            check(copy.ribbon(scene.ordinary().edge().id()).equals(before),"preview copy lost the saved-surface join");
        }
    }
    private static void checkChain(SpatialRoads index,Scene scene,List<RoadGraph.Segment> pieces){
        var all=new ArrayList<RoadEnvelope.Deck>();
        for(var road:scene.nativeRoads())if(road.edge().form()!=null&&road.edge().form().kind()==RoadForm.Kind.ACCESS_HOST)all.addAll(index.solid(road.edge().id()));
        for(var road:pieces)all.addAll(index.solid(road.edge().id()));
        for(int i=1;i<pieces.size();i++){
            var a=index.ribbon(pieces.get(i-1).edge().id());var b=index.ribbon(pieces.get(i).edge().id());
            double half=pieces.get(i).edge().profile().width()/2;
            for(double x:new double[]{-half,0,half})check(a.station(a.length()).at(x).distance(b.station(0).at(x))<1e-7,
                    "saved end correction moved the gap to a short work-section seam");
        }
        double half=scene.ordinary().edge().profile().width()/2-.3;
        for(double lateral=-half;lateral<=half;lateral+=.45)
            check(covered(scene.joint().position().add(scene.right().mul(lateral)).sub(scene.along().mul(.005)),all),
                    "native / short work-section seam exposes terrain");
        for(var road:pieces){
            var path=index.ribbon(road.edge().id());
            for(var strip:RoadPaint.strips(road,road.ribbon(),path))for(var p:List.of(strip.a().at(strip.left()),strip.a().at(strip.right()),
                    strip.b().at(strip.left()),strip.b().at(strip.right())))check(covered(p,all),"short-chain paint escaped its surface");
            var cells=new HashSet<Footprint.Cell>();
            for(var deck:index.solid(road.edge().id()))Footprint.visit(new Footprint.Triangle(deck.a(),deck.b(),deck.c()),cells,16384);
            for(var cell:cells)check(index.in(net.minecraft.world.level.ChunkPos.asLong(cell.x()>>4,cell.z()>>4)).contains(road.edge().id()),
                    "joined short pavement extends outside indexed chunks");
        }
    }
    private static void checkFresh(SpatialRoads index,Collection<RoadGraph.Segment> roads,List<RoadGraph.Segment> pieces){
        try(var fresh=new SpatialRoads()){
            fresh.installAll(roads);
            for(var piece:pieces)if(index.get(piece.edge().id())!=null){
                check(index.ribbon(piece.edge().id()).equals(fresh.ribbon(piece.edge().id())),"native chain ribbon depends on install/remove order");
                check(index.solid(piece.edge().id()).equals(fresh.solid(piece.edge().id())),"native chain deck cache survived a topology change");
                check(index.fixtures(piece.edge().id()).equals(fresh.fixtures(piece.edge().id())),"native chain fixture cache survived a topology change");
                check(index.get(piece.edge().id()).cells().equals(fresh.get(piece.edge().id()).cells()),"native join left stale footprint cells after a topology change");
                check(index.get(piece.edge().id()).chunks().equals(fresh.get(piece.edge().id()).chunks()),"native join left stale tracking chunks after a topology change");
            }
        }
    }
    private static void shortWorkChains(){
        for(boolean reverse:new boolean[]{false,true})try(var scene=scene(.73,Math.toRadians(reverse?-8:8),reverse,reverse,false,"o6_green",65.5,false)){
            var pieces=RoadJunctions.splitAtMeters(scene.ordinary(),reverse?new double[]{1.5,3}:new double[]{62.5,64});
            var active=new ArrayList<>(scene.nativeRoads());active.addAll(pieces);
            try(var index=new SpatialRoads()){
                index.installAll(scene.nativeRoads());
                var order=new ArrayList<>(pieces);if(reverse)Collections.reverse(order);
                for(var piece:order)index.install(piece);
                checkChain(index,scene,pieces);checkFresh(index,active,pieces);
                index.remove(scene.endpoint().edge().id());active.remove(scene.endpoint());checkFresh(index,active,pieces);
                index.install(scene.endpoint());active.add(scene.endpoint());checkFresh(index,active,pieces);checkChain(index,scene,pieces);
                var middle=pieces.get(1);index.remove(middle.edge().id());active.remove(middle);checkFresh(index,active,pieces);
                index.install(middle);active.add(middle);checkFresh(index,active,pieces);checkChain(index,scene,pieces);
                var split=pieces.get(1).start();var branch=road(split,node(split.position().add(scene.right().mul(80))),profile("o2_yellow"),RoadGraph.Structure.GROUND);
                index.install(branch);active.add(branch);checkFresh(index,active,pieces);
                index.remove(branch.edge().id());active.remove(branch);checkFresh(index,active,pieces);checkChain(index,scene,pieces);
            }
        }
    }
    public static int run(){
        checks=0;int scenes=0;
        for(double angle:new double[]{0,.713,Math.PI/2})for(boolean hostBack:new boolean[]{false,true})for(boolean drawBack:new boolean[]{false,true}){
            double bend=Math.toRadians(hostBack?-28:14);
            try(var scene=scene(angle,bend,hostBack,drawBack,drawBack,"o6_green",96,false)){verify(scene);scenes++;}
        }
        for(String section:new String[]{"o4_yellow","o6_rail"})for(boolean reverse:new boolean[]{false,true})
            try(var scene=scene(.92,Math.toRadians(reverse?-38:22),reverse,reverse,false,section,80,false)){verify(scene);scenes++;}
        for(double length:new double[]{1.5,4,12})for(boolean reverse:new boolean[]{false,true})
            try(var scene=scene(.37,Math.toRadians(reverse?-8:8),reverse,!reverse,false,"o6_green",length,false)){verify(scene);scenes++;}
        try(var scene=scene(.41,Math.toRadians(50),false,false,true,"o6_green",90,true)){verify(scene);lifecycle(scene);scenes++;}
        shortWorkChains();
        System.out.println("Native form join scenes="+scenes);return checks;
    }
    private static void point(StringBuilder out,Point3 p,Scene s){
        var q=p.sub(s.joint().position());out.append('[').append(q.x()*s.along().x()+q.z()*s.along().z()).append(',')
                .append(q.x()*s.right().x()+q.z()*s.right().z()).append(',').append(p.y()).append(']');
    }
    private static void export(Path file)throws IOException{
        try(var scene=scene(.713,Math.toRadians(14),false,false,false,"o6_green",96,false)){
            var out=new StringBuilder("{\"surfaces\":[");boolean comma=false;
            for(var road:List.of(scene.endpoint(),scene.ordinary()))for(var face:scene.index().solid(road.edge().id())){
                if(comma)out.append(',');comma=true;out.append("{\"kind\":\"").append(road==scene.ordinary()?"ordinary":"native").append("\",\"points\":[");
                point(out,face.a(),scene);out.append(',');point(out,face.b(),scene);out.append(',');point(out,face.c(),scene);out.append("]}");
            }
            out.append("],\"paint\":[");comma=false;
            for(var road:List.of(scene.endpoint(),scene.ordinary())){
                var form=road.edge().form();
                if(form!=null)for(var face:form.faces())if(face.layer()==RoadForm.Layer.PAINT){
                    if(comma)out.append(',');comma=true;out.append('[');
                    point(out,road.start().position().add(face.a()),scene);out.append(',');point(out,road.start().position().add(face.b()),scene);out.append(',');
                    point(out,road.start().position().add(face.c()),scene);out.append(']');
                }
                if(form==null)for(var strip:RoadPaint.strips(road,road.ribbon(),scene.index().ribbon(road.edge().id()))){
                    if(comma)out.append(',');comma=true;out.append('[');point(out,strip.a().at(strip.left()),scene);out.append(',');
                    point(out,strip.a().at(strip.right()),scene);out.append(',');point(out,strip.b().at(strip.right()),scene);out.append(',');
                    point(out,strip.b().at(strip.left()),scene);out.append(']');
                }
            }
            out.append("]}");Files.createDirectories(file.toAbsolutePath().getParent());Files.writeString(file,out);
        }
    }
    public static void main(String[] args)throws IOException{
        if(args.length==2&&args[0].equals("--export")){export(Path.of(args[1]));return;}
        System.out.println("Native form join checks="+run());
    }
    private NativeFormJoinVerification(){}
}
