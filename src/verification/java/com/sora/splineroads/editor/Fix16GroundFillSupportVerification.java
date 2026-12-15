package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.nbt.CompoundTag;

/** A block column shared by work sections cannot receive soil above its lowest pavement. */
public final class Fix16GroundFillSupportVerification {
    private static int checks;
    private static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private static double minimum(List<RoadEnvelope.Deck> faces,Footprint.Cell cell){
        double y=Double.POSITIVE_INFINITY;
        for(var f:faces){var h=f.heights(cell.x(),cell.z(),cell.x()+1,cell.z()+1);if(h!=null)y=Math.min(y,h[0]);}
        return y;
    }
    private static GraphStorage empty(){var tag=new CompoundTag();tag.putInt("Schema",1);return GraphStorage.read(tag);}
    private static RoadGraph.Segment road(double x,double z){
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(x-19.7,63.8002,z+.5));
        var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(x+20.3,64.2002,z+.5));var c=RoadCurve.line(a.position(),b.position());
        var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("r1")).findFirst().orElseThrow().withLighting(StreetLights.Config.OFF);
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),UUID.randomUUID(),a.id(),b.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.GROUND));
    }
    private static void partitionOrders(){
        for(int offset:new int[]{0,88979,-88979}){
            var pieces=RoadJunctions.workSections(road(offset,-offset),20.00099997500125,true);
            check(pieces.size()==2,"fixture must have a fractional-height work cut inside a column");
            var cell=new Footprint.Cell(offset,-offset);var low=SpatialRoads.Geometry.of(pieces.get(0));var high=SpatialRoads.Geometry.of(pieces.get(1));
            double before=minimum(high.decks(),cell),expected=minimum(low.decks(),cell);
            check(Math.floor(before)>Math.floor(expected),"higher work section must cross the next integer fill level");
            var full=new EditHistory.Change(UUID.randomUUID(),List.of(),pieces);
            var joint=GroundFillSupport.finished(empty(),full,List.of(low,high),List.of());
            check(Math.abs(joint.limit(cell,before)-expected)<1e-9,"instant multi-section edit omitted its lower pavement");
            var drop=new Point3(0,-.5,0);
            var reshaped=pieces.stream().map(r->r.reshaped(r.start().moved(r.start().position().add(drop)),
                    r.end().moved(r.end().position().add(drop)),r.edge().out().add(drop),r.edge().in().add(drop))).toList();
            var shaped=reshaped.stream().map(SpatialRoads.Geometry::of).toList();
            double shapedFloor=minimum(shaped.get(0).decks(),cell);
            var current=new EditHistory.Change(UUID.randomUUID(),List.of(),reshaped);
            var authoritative=GroundFillSupport.finished(empty(),current,shaped,pieces);
            check(Math.abs(authoritative.limit(cell,before)-shapedFloor)<1e-9,"saved raw route overwrote current validated physical surface");
            for(var order:List.of(pieces,List.of(pieces.get(1),pieces.get(0)))){
                for(var selected:List.of(low,high)){
                    var change=new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(selected.segment()));
                    var support=GroundFillSupport.finished(empty(),change,List.of(selected),order);
                    double actual=support.limit(cell,minimum(selected.decks(),cell));
                    check(Math.abs(actual-expected)<1e-9,"queued support changed with start end or section order");
                    check(Math.floor(actual)<=Math.floor(expected),"new full-block fill crosses a final pavement");
                    check(support.limit(new Footprint.Cell(offset+50,-offset+50),70)==70,"uncovered terrain column acquired a fill restriction");
                    check(support.limit(cell,expected-2)==expected-2,"an existing stricter embankment limit was raised");
                }
            }
        }
    }
    private static void capturedWorldColumn(){
        var a=new Point3(88980.48696479257,-54.0316269085977,54120.919937018974);
        var b=new Point3(88976.71695697118,-54.0316269085977,54124.20430012721);
        var c=new Point3(88978.21748949154,-53.9992073265948,54125.97526350998);
        var d=new Point3(88982.07630977387,-53.9992073265948,54122.79571856946);
        var e=new Point3(88979.66873996431,-53.9667877445919,54127.786694826835);
        var lower=List.of(new RoadEnvelope.Deck(a,b,c,5,8),new RoadEnvelope.Deck(a,c,d,5,8));
        var upper=List.of(new RoadEnvelope.Deck(d,c,e,5,1));var all=new ArrayList<>(lower);all.addAll(upper);
        var cell=new Footprint.Cell(88979,54124);double old=minimum(upper,cell),floor=minimum(lower,cell);
        check((int)Math.floor(old)-1==-55,"captured higher piece no longer reproduces the DIRT proposal");
        var joint=new GroundFillSupport(all);double next=joint.limit(cell,old);
        check(Math.abs(next-(-54.012831031428426))<1e-10,"captured world floor differs from exact physical triangles");
        check((int)Math.floor(next)-1==-56,"captured AIR to DIRT block must never be proposed");
        check(next==floor,"captured lower deck was ignored");
        check(GroundFillSupport.EMPTY.limit(cell,old)==old,"legacy single-piece plan contract changed without context");
        check(joint.limit(new Footprint.Cell(88974,54128),old)==old,"outside the real deck was treated as paved");
    }
    public static int run(){checks=0;capturedWorldColumn();partitionOrders();System.out.println("PASS fix16 joint ground fill: exact world seam, instant/queued/start-end orders and uncovered columns; checks="+checks);return checks;}
    public static void main(String[] args){run();}
}
