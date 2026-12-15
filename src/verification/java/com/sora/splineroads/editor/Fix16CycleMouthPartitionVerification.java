package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import java.util.function.*;
import net.minecraft.nbt.*;

/** Fixed reverse auxiliary-mouth capture, including deterministic owner orders. */
public final class Fix16CycleMouthPartitionVerification {
    private static int checks;
    private static final UUID BRANCH=UUID.fromString("21733ebd-bfa8-45b3-ba85-e1bc4bd1a302");
    private static void check(boolean yes,String why){checks++;if(!yes)throw new AssertionError(why);}
    private static double cross(Point3 a,Point3 b,Point3 c){return (b.x()-a.x())*(c.z()-a.z())-(b.z()-a.z())*(c.x()-a.x());}
    private static double area(List<Point3> polygon){double value=0;for(int i=2;i<polygon.size();i++)value+=cross(polygon.get(0),polygon.get(i-1),polygon.get(i));return Math.abs(value)/2;}
    private static double meshArea(List<RoadEnvelope.Deck> faces){double value=0;for(var f:faces)value+=area(List.of(f.a(),f.b(),f.c()));return value;}
    private static void triangles(List<RoadEnvelope.Deck> out,List<Point3> polygon,RoadEnvelope.Deck source){
        for(int i=2;i<polygon.size();i++)if(Math.abs(cross(polygon.get(0),polygon.get(i-1),polygon.get(i)))>1e-10)
            out.add(new RoadEnvelope.Deck(polygon.get(0),polygon.get(i-1),polygon.get(i),source.clearance(),source.strip()));
    }
    private static void disjoint(List<RoadEnvelope.Deck> faces,String context){
        var index=new DeckClipIndex(faces);var seen=Collections.newSetFromMap(new IdentityHashMap<RoadEnvelope.Deck,Boolean>());
        var local=new ArrayList<RoadEnvelope.Deck>();
        for(var face:faces){local.clear();index.collect(face.a(),face.b(),face.c(),face.c(),local);
            for(var other:local)if(seen.contains(other))check(RoadEnvelope.check(face,other)==null,context+": actual resulting faces overlap "+face+" / "+other);
            seen.add(face);
        }
    }
    private static Point3 p(double x,double z){return new Point3(x,64,z);}
    @SuppressWarnings("unchecked")
    private static void capturedCut(){
        var source=new RoadEnvelope.Deck(p(-87.68980621578183,8.933769640007144),p(-88.06661369658414,12.915982105761755),p(-85.17609899222268,13.235539859485584),5,4);
        var owner=new RoadEnvelope.Deck(p(-86,11.960134765625),p(-86.89999999999999,.4999999999999991),p(-86.89999999999999,12.265624999999998),5,16);
        var polygon=List.of(p(-86.89999999999999,10.285384826678989),p(-86.89999999999999,12.265624999999648),p(-86.8933699756086,13.045688807298273),p(-85.17609899222268,13.235539859485584));
        try{
            java.lang.reflect.Method method;Object limits;
            try{method=RampMouthSurface.class.getDeclaredMethod("partition",RoadEnvelope.Deck.class,List.class,RoadEnvelope.Deck.class,List.class);limits=List.of();}
            catch(NoSuchMethodException original){method=RampMouthSurface.class.getDeclaredMethod("partition",RoadEnvelope.Deck.class,List.class,RoadEnvelope.Deck.class,UnaryOperator.class);limits=null;}
            method.setAccessible(true);var result=method.invoke(null,source,List.of(polygon),owner,limits);
            var sharedMethod=result.getClass().getDeclaredMethod("shared");sharedMethod.setAccessible(true);
            var remainderMethod=result.getClass().getDeclaredMethod("remaining");remainderMethod.setAccessible(true);
            var faces=new ArrayList<>((List<RoadEnvelope.Deck>)sharedMethod.invoke(result));
            for(var part:(List<List<Point3>>)remainderMethod.invoke(result))triangles(faces,part,source);
            double expected=area(polygon),actual=meshArea(faces);
            check(Math.abs(actual-expected)<1e-10,"captured owner cut duplicates area: before="+expected+" after="+actual);
            disjoint(faces,"captured owner cut");
            System.out.printf(Locale.ROOT,"captured cycle cut: original %.12f m2, partition %.12f m2%n",expected,actual);
        }catch(ReflectiveOperationException failure){throw new AssertionError(failure);}
    }
    private static <T> List<T> order(List<T> values,int variant,long salt){
        var result=new ArrayList<>(values);if(variant==1)Collections.reverse(result);
        if(variant>=2)Collections.shuffle(result,new Random(0x16330000L+variant*131L+salt));return List.copyOf(result);
    }
    private static void capturedGraph(){
        CompoundTag fixture;
        try(var stream=Fix16CycleMouthPartitionVerification.class.getResourceAsStream("/cycle-reverse-mouth-partition.nbt")){
            if(stream==null)throw new AssertionError("missing fixed cycle mouth graph resource");fixture=NbtIo.readCompressed(stream);
        }catch(java.io.IOException failure){throw new AssertionError(failure);}
        for(int variant=0;variant<4;variant++){
            var data=fixture.copy();
            var store=GraphStorage.read(data);
            try{
                var road=store.graph.segment(BRANCH);check(road!=null,"captured branch identity survives storage");
                var all=store.graph.edges().stream().map(e->store.graph.segment(e.id())).toList();final int selected=variant;
                Function<UUID,List<RoadGraph.Segment>> near=node->all.stream().filter(r->r.start().id().equals(node)||r.end().id().equals(node)).toList();
                Function<RoadGraph.Segment,RoadRibbon> ribbons=r->r.edge().alignment().equals(road.edge().alignment())?r.ribbon():store.spatial.get(r.edge().id()).ribbon();
                Function<RoadGraph.Segment,List<RoadEnvelope.Deck>> surfaces=r->order(store.spatial.get(r.edge().id()).decks(),selected,r.edge().id().getLeastSignificantBits());
                var path=RampMouthSurface.apply(road.ribbon(),road,near,ribbons);var raw=RoadEnvelope.decks(path,road.edge().profile(),road.edge().clearance());
                var exact=RampMouthSurface.conform(raw,path,road,near,ribbons,surfaces);
                check(exact.size()>raw.size(),"every owner order must exercise the actual mouth partition, not an unbound raw route");
                check(Math.abs(meshArea(exact)-meshArea(raw))<1e-8,"captured graph loses/duplicates pavement area in owner order "+variant);
                disjoint(exact,"captured graph owner order "+variant);
                for(var face:exact)for(var point:List.of(face.a(),face.b(),face.c()))check(Math.abs(point.y()-64)<1e-8,"flat captured mouth changed level in order "+variant);
                var installed=store.spatial.get(BRANCH);
                store.spatial.validate(installed,Set.of(BRANCH));check(true,"fixed graph installs without collisions");
                System.out.printf(Locale.ROOT,"captured graph order=%d: raw %.12f exact %.12f m2, faces=%d%n",variant,meshArea(raw),meshArea(exact),exact.size());
            }finally{store.spatial.close();}
        }
    }
    public static int run(){checks=0;capturedCut();capturedGraph();System.out.println("Fix16 cycle mouth partition: "+checks+" checks");return checks;}
    public static void main(String[] args){run();}
    private Fix16CycleMouthPartitionVerification(){}
}
