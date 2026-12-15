package com.sora.splineroads.graph;

import java.util.*;
import java.util.function.Function;

/** Exact mouth partitions must stay disjoint after translation into a world.
 * This checks resulting physical faces, not the implementation's clip steps. */
public final class Fix16MouthPartitionVerification {
    private static int checks;
    private static long sequence;
    private static final UUID OWNER=new UUID(0,1624);
    private static UUID id(){return new UUID(1624,++sequence);}
    private static void check(boolean yes,String why){checks++;if(!yes)throw new AssertionError(why);}
    private static final CrossSection PROFILE=StandardSections.ALL.stream().map(StandardSections.Preset::section)
            .filter(p->p.id().equals("r1")).findFirst().orElseThrow().withLighting(StreetLights.Config.OFF);
    private record Frame(double x,double z,double angle){
        Point3 at(double px,double y,double pz){
            return new Point3(x+Math.cos(angle)*px-Math.sin(angle)*pz,y,z+Math.sin(angle)*px+Math.cos(angle)*pz);
        }
    }
    private static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,UUID alignment){
        var c=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(id(),OWNER,a.id(),b.id(),c.out(),c.in(),PROFILE,5,RoadGraph.Structure.AUTO).withAlignment(alignment));
    }
    private static double area(Collection<RoadEnvelope.Deck> faces){return faces.stream().mapToDouble(f->Math.abs(f.area())/2).sum();}
    private static List<RoadEnvelope.Deck> triangles(List<Point3> polygon,int strip){
        var result=new ArrayList<RoadEnvelope.Deck>();
        for(int i=2;i<polygon.size();i++){
            var face=new RoadEnvelope.Deck(polygon.get(0),polygon.get(i-1),polygon.get(i),0,strip);
            if(Math.abs(face.area())>1e-10)result.add(face);
        }
        return result;
    }
    private static RoadRibbon path(Frame frame,double grade){
        double[] xs={0,8,14,18,22,26,30,34,45},zs={0,.08,.3,.7,1.25,1.9,2.7,4.8,8};
        var points=new ArrayList<Point3>();
        for(int i=0;i<xs.length;i++)points.add(frame.at(xs[i],-51.75+grade*Math.max(0,xs[i]-20),zs[i]));
        var rows=new ArrayList<RoadRibbon.Station>();double meter=0;
        for(int i=0;i<points.size();i++){
            if(i>0)meter+=points.get(i).distance(points.get(i-1));
            var direction=points.get(Math.min(points.size()-1,i+1)).sub(points.get(Math.max(0,i-1)));double length=Math.hypot(direction.x(),direction.z());
            rows.add(new RoadRibbon.Station(points.get(i),-direction.z()/length,direction.x()/length,meter));
        }
        return new RoadRibbon(rows);
    }
    private static void partition(Frame frame,double grade){
        var start=new RoadGraph.Node(id(),frame.at(0,-51.75,0));var seam=new RoadGraph.Node(id(),frame.at(20,-51.75,0));
        var end=new RoadGraph.Node(id(),frame.at(80,-51.75+grade*60,0));var alignment=id();
        var first=road(start,seam,alignment);var last=road(seam,end,alignment);var lane=LaneTapers.lanes(PROFILE).get(0);
        var socket=new RoadGraph.Node(id(),start.position(),Map.of(),new RoadGraph.LaneSocket(start.id(),lane.id(),first.edge().startPort(),first.edge().startPort(),0));
        var original=path(frame,grade);var branch=road(socket,new RoadGraph.Node(id(),original.stations().get(original.stations().size()-1).center()),id());
        var all=List.of(first,last,branch);
        Function<UUID,List<RoadGraph.Segment>> near=node->all.stream().filter(r->r.start().id().equals(node)||r.end().id().equals(node)).toList();
        Function<RoadGraph.Segment,RoadRibbon> ribbons=r->r.edge().id().equals(branch.edge().id())?original:r.ribbon();
        Function<RoadGraph.Segment,List<RoadEnvelope.Deck>> surfaces=r->RoadEnvelope.decks(ribbons.apply(r),r.edge().profile(),5);
        var fitted=RampMouthSurface.apply(original,branch,near,ribbons);var raw=RoadEnvelope.decks(fitted,PROFILE,5);
        var exact=RampMouthSurface.conform(raw,fitted,branch,near,ribbons,surfaces);
        String context="frame="+frame+" grade="+grade;
        // Only this assertion's numerical measurement budget scales with the
        // representable world-coordinate resolution. Collision rules do not.
        double scale=Math.max(1,Math.max(Math.abs(frame.x()),Math.abs(frame.z())));
        double areaBudget=1e-8+128*Math.ulp(scale)*fitted.length();
        check(Math.abs(area(raw)-area(exact))<=areaBudget,"partition loses/duplicates projected area: "+context+" delta="+(area(exact)-area(raw)));
        var index=new DeckClipIndex(exact);var ids=new IdentityHashMap<RoadEnvelope.Deck,Integer>();
        for(int i=0;i<exact.size();i++)ids.put(exact.get(i),i);
        var candidates=new ArrayList<RoadEnvelope.Deck>();
        for(int i=0;i<exact.size();i++){
            var face=exact.get(i);candidates.clear();index.collect(face.a(),face.b(),face.c(),face.c(),candidates);
            for(var other:candidates)if(ids.get(other)<i){
                checks++;var conflict=RoadEnvelope.check(face,other);
                if(conflict!=null)throw new AssertionError("partition produces self-overlap: "+context+" faces="+i+"/"+ids.get(other)+" "+face+" "+other+" "+conflict);
            }
        }
        var owners=new ArrayList<RoadEnvelope.Deck>();owners.addAll(surfaces.apply(first));owners.addAll(surfaces.apply(last));
        var masks=new HashMap<Integer,List<RoadEnvelope.Deck>>();var shared=new ArrayList<RoadEnvelope.Deck>();
        for(var face:exact)for(var owner:owners){
            var overlap=RoadEnvelope.overlap(face,owner);if(!RoadEnvelope.hasArea(overlap))continue;
            check(RoadEnvelope.coplanarOverlap(face,owner),"shared fragment drifts off its real owner plane: "+context);
            shared.addAll(triangles(overlap,face.strip()));masks.computeIfAbsent(face.strip(),k->new ArrayList<>()).add(owner);
        }
        var physical=new ArrayList<RoadEnvelope.Deck>();for(var face:exact)physical.addAll(LaneJunctions.clip(face,masks.getOrDefault(face.strip(),List.of())));
        check(Math.abs(area(physical)+area(shared)-area(raw))<=areaBudget,"host and remaining pavement do not cover footprint: "+context);
        var rendered=new ArrayList<RoadEnvelope.Deck>();
        for(var quad:new JunctionFaces(fitted,PROFILE,List.of(),RampMouthSurface.renderMasks(fitted,PROFILE,exact,masks),List.of()).quads())
            if(quad.layer()==JunctionFaces.Layer.BAND)rendered.addAll(triangles(List.of(quad.a(),quad.b(),quad.c(),quad.d()),0));
        check(Math.abs(area(rendered)-area(physical))<=areaBudget,"rendered/physical uncovered areas disagree: "+context);
        System.out.printf(Locale.ROOT,"partition %s: raw %.12f exact %.12f rendered %.12f faces=%d%n",context,area(raw),area(exact),area(rendered),exact.size());
    }
    private static void narrowRealOverlap(double width){
        double x=56125.2,z=38076.76,y=-51.75;
        var a=new RoadEnvelope.Deck(new Point3(x,y,z),new Point3(x+2,y,z),new Point3(x,y,z+2),5,1);
        var b=new RoadEnvelope.Deck(new Point3(x,y,z+width),new Point3(x+2,y,z+width),new Point3(x+2,y,z-2),5,2);
        var shared=RoadEnvelope.overlap(a,b);
        check(RoadEnvelope.hasArea(shared),"real narrow contact at world coordinates remains measurable");
        double measured=area(triangles(shared,1));
        check(measured>width&&measured<3*width,"negative contact is an actual narrow strip, width="+width+" area="+measured);
        var path=new RoadRibbon(List.of(new RoadRibbon.Station(new Point3(x,y,z),0,1,0),
                new RoadRibbon.Station(new Point3(x+2,y,z),0,1,2)));
        var projection=new RampMouthSurface.Projection(a);var owned=projection.add(path,List.of(b),0,2);var partition=projection.faces();
        check(Math.abs(area(owned)-measured)<width*.001,"local clipping preserves an actual narrow shared fragment: "+width);
        check(Math.abs(area(partition)-Math.abs(a.area())/2)<1e-9,"narrow shared cut preserves its full source footprint");
        check(partition.stream().anyMatch(face->RoadEnvelope.check(face,b)!=null),"real narrow same-height crossing still fails clearance after partition");
        var above=new Point3(0,6,0);
        var high=new RoadEnvelope.Deck(b.a().add(above),b.b().add(above),b.c().add(above),5,2);
        check(partition.stream().noneMatch(face->RoadEnvelope.check(face,high)!=null),"same footprint with sufficient real clearance remains valid");
    }
    /** Captured after several real owner cuts in rise10.4/at0.5. Two entries
     * reconstruct the same owner corner; their tiny edge used to duplicate a
     * much larger outside triangle. Keep this exact input independent of route
     * selection and check geometric conservation, rather than vertex count. */
    private static void capturedConvexCut(){
        var source=new RoadEnvelope.Deck(new Point3(81.97149209108825,66.40052237982887,60.604058303136604),
                new Point3(77.17786131517813,66.39999999999985,62.054862343429086),new Point3(82.03180188662625,66.40000000000022,60.85517075675473),5,59);
        var owner=new RoadEnvelope.Deck(new Point3(85.31876938295397,66.4,59.15372415239415),
                new Point3(80.74102207552895,66.4,61.16475115105999),new Point3(80.83442777678884,66.4,61.38356064078457),5,41);
        var a=new Point3(80.74376794967563,66.40001958617141,61.16354487498727);
        var b=new Point3(80.74102207552906,66.40001855010404,61.16475115105994);
        var duplicate=new Point3(80.74102207552895,66.40001855010404,61.16475115105999);
        var c=new Point3(80.69875458185714,66.40000000000012,61.18464443131464);
        var d=new Point3(80.74785939247221,66.40000000000012,61.17250777094705);
        var e=new Point3(80.7446697615395,66.40000000000012,61.173296114631576);
        var polygon=List.of(a,b,c,d);var shared=List.of(a,b,duplicate,e,d);
        check(b.distance(duplicate)>0&&b.distance(duplicate)<1e-12,"captured cut retains its actual non-identical corner copies");
        try{
            var method=RampMouthSurface.class.getDeclaredMethod("partition",RoadEnvelope.Deck.class,List.class,RoadEnvelope.Deck.class,List.class);method.setAccessible(true);
            var result=method.invoke(null,source,List.of(polygon),owner,List.of());
            var remainingMethod=result.getClass().getDeclaredMethod("remaining");remainingMethod.setAccessible(true);
            var sharedMethod=result.getClass().getDeclaredMethod("shared");sharedMethod.setAccessible(true);
            @SuppressWarnings("unchecked") var outside=(List<List<Point3>>)remainingMethod.invoke(result);
            @SuppressWarnings("unchecked") var projected=(List<RoadEnvelope.Deck>)sharedMethod.invoke(result);
            var triangles=new ArrayList<RoadEnvelope.Deck>();for(var fragment:outside)triangles.addAll(triangles(fragment,59));
            double expected=area(triangles(polygon,59)),owned=area(projected),remaining=area(triangles);
            check(Math.abs(owned-area(triangles(shared,59)))<1e-11,"original owner preserves the captured shared footprint without deriving new cut planes");
            check(Math.abs(owned+remaining-expected)<1e-12,"a repeated clipped corner cannot duplicate outside pavement: excess="+(owned+remaining-expected));
            for(var face:triangles)check(!RoadEnvelope.hasArea(RoadEnvelope.overlap(face,owner)),"raw remainder cannot overlap the real owner after convex subtraction");
            System.out.printf(Locale.ROOT,"captured repeated corner: separation %.12g m, input %.12g m2, shared %.12g m2, outside %.12g m2%n",
                    b.distance(duplicate),expected,owned,remaining);
        }catch(ReflectiveOperationException failure){throw new AssertionError(failure);}
    }
    public static int run(){
        checks=0;
        for(var frame:List.of(new Frame(0,0,0),new Frame(56132.5,38000.5,0),new Frame(56132.5,38000.5,.73),new Frame(-56132.5,-38000.5,.73)))
            for(double grade:new double[]{0,.15})partition(frame,grade);
        narrowRealOverlap(1e-5);narrowRealOverlap(1e-7);capturedConvexCut();System.out.println("Fix16 mouth partition: "+checks+" checks");return checks;
    }
    public static void main(String[] args){if(Arrays.asList(args).contains("captured")){checks=0;capturedConvexCut();}else run();}
    private Fix16MouthPartitionVerification(){}
}
