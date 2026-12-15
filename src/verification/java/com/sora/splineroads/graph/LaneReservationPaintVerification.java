package com.sora.splineroads.graph;

import java.util.*;

/** Inspect the emitted paint triangles, including their surface height and work-seam coverage. */
public final class LaneReservationPaintVerification {
    private static int checks;
    private static void check(boolean value,String note){if(!value)throw new AssertionError(note);checks++;}
    private static List<RoadEnvelope.Deck> faces(List<RoadPaint.Strip> paint){
        var out=new ArrayList<RoadEnvelope.Deck>();
        for(var s:paint){
            var lift=new Point3(0,s.lift(),0);var a=s.a().at(s.left()).add(lift);var b=s.a().at(s.right()).add(lift);
            var c=s.b().at(s.right()).add(lift);var d=s.b().at(s.left()).add(lift);
            for(var face:List.of(new RoadEnvelope.Deck(a,b,c,0,0),new RoadEnvelope.Deck(a,c,d,0,0)))if(Math.abs(face.area())>1e-10)out.add(face);
        }
        return out;
    }
    private static boolean covered(List<RoadEnvelope.Deck> faces,Point3 p){for(var face:faces)if(face.containsXZ(p))return true;return false;}
    private static void fixture(double angle,int side,double grade){
        double tx=Math.cos(angle),tz=Math.sin(angle),rx=-tz,rz=tx;
        var origin=new Point3(27.25,64,-13.5);var end=origin.add(new Point3(tx*80,grade*80,tz*80));
        var path=new RoadRibbon(List.of(new RoadRibbon.Station(origin,rx,rz,0,1,null,.03),new RoadRibbon.Station(end,rx,rz,80,1,null,.03)));
        var profile=new CrossSection("reservation",1,List.of(
                new CrossSection.Band("left",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,.25,"minecraft:stone"),
                new CrossSection.Band("right",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,.25,"minecraft:stone")));
        var a=new RoadGraph.Node(UUID.randomUUID(),origin);var b=new RoadGraph.Node(UUID.randomUUID(),end);var curve=RoadCurve.line(origin,end);
        var span=new LaneTapers.Span(UUID.randomUUID(),side>0?"right":"left",side>0?"left":"right",0,80,0,1,.2,.4,true);
        var edge=new RoadGraph.Edge(UUID.randomUUID(),UUID.randomUUID(),a.id(),b.id(),curve.out(),curve.in(),profile,5).withTapers(List.of(span));
        var road=new RoadGraph.Segment(a,b,edge);var emitted=LaneReservationPaint.apply(road,path,List.of());var triangles=faces(emitted);
        check(triangles.size()>80,"reservation emits a bordered hatch surface");
        check(emitted.stream().allMatch(s->s.color()==RoadPaint.WHITE_COLOR),"reservation is white road paint");
        for(var face:triangles){
            check(face.area()<0,"paint faces upward");
            for(var p:List.of(face.a(),face.b(),face.c())){
                var delta=p.sub(origin);double along=delta.x()*tx+delta.z()*tz,lateral=delta.x()*rx+delta.z()*rz;
                check(Math.abs(p.y()-(64+grade*along+.03*lateral+.25+RoadPaint.SURFACE_LIFT))<1e-7,"hatching follows longitudinal and cross grade without flattening vertices");
                check(along>=-1e-7&&along<=80+1e-7&&side*lateral>=-.076&&side*lateral<=4.000001,"reservation stays within its selected lane and border");
            }
        }
        // A large interior sample must contain separated oblique stripes, not a
        // filled white slab or only the old single taper guide.
        int ink=0,open=0;
        for(double x=19.07;x<29;x+=.21)for(double lateral=.5;lateral<3.5;lateral+=.23){
            if(covered(triangles,path.station(x).at(side*lateral)))ink++;else open++;
        }
        check(ink>30&&open>ink*3,"reserved lane contains spaced hatch stripes across its width");
        var leftPath=path.trim(0,32);var rightPath=path.trim(32,80);
        var split=new ArrayList<RoadEnvelope.Deck>();
        split.addAll(faces(LaneReservationPaint.apply(road,leftPath,List.of())));
        split.addAll(faces(LaneReservationPaint.apply(road,rightPath,List.of())));
        for(double x=30.03;x<34;x+=.071)for(double lateral=.21;lateral<3.9;lateral+=.131){
            var p=path.station(x).at(side*lateral);check(covered(triangles,p)==covered(split,p),"paint clipping does not create a stripe gap or phase jump at a work seam");
        }
        // Existing markings outside the reserved lane retain the same coverage.
        var original=RoadPaint.strips(path,profile,0);var all=faces(LaneReservationPaint.apply(road,path,original));var old=faces(original);
        for(double x=.13;x<79;x+=1.19){var p=path.station(x).at(-side*3.8);check(covered(old,p)==covered(all,p),"opposite edge paint remains intact");}
    }
    public static int run(){checks=0;for(double angle:new double[]{0,.37,1.57,2.81})for(int side:new int[]{-1,1})for(double grade:new double[]{0,.08})fixture(angle,side,grade);System.out.println("Lane reservation paint checks: "+checks);return checks;}
    public static void main(String[] args){run();}
    private LaneReservationPaintVerification(){}
}
