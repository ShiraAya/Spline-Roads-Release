package com.sora.splineroads.graph;

import java.util.*;
import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;

/** Broad-phase filtering and local subdivision must preserve the exact painted area. */
public final class DeckClipIndexVerification {
    private static int checks;
    private static void check(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    private static Point3 point(double x,double z,double angle,double tx,double tz){
        double c=Math.cos(angle),s=Math.sin(angle),a=x*c-z*s+tx,b=x*s+z*c+tz;
        return new Point3(a,20+.04*a-.07*b,b);
    }
    private static List<RoadEnvelope.Deck> rectangle(double x0,double z0,double x1,double z1,double angle,double tx,double tz){
        var a=point(x0,z0,angle,tx,tz);var b=point(x1,z0,angle,tx,tz);var c=point(x1,z1,angle,tx,tz);var d=point(x0,z1,angle,tx,tz);
        return List.of(new RoadEnvelope.Deck(a,b,c,0,1),new RoadEnvelope.Deck(a,c,d,0,1));
    }
    private static double area(List<RoadEnvelope.Deck> faces){return faces.stream().mapToDouble(f->Math.abs(f.area())/2).sum();}
    private static boolean covers(List<RoadEnvelope.Deck> faces,Point3 p){
        return faces.stream().anyMatch(f->Double.isFinite(f.ray(p.add(new Point3(0,2,0)),new Point3(0,-1,0))));
    }
    private static Area region(List<RoadEnvelope.Deck> faces,Point3 origin){
        var result=new Area();for(var f:faces){var path=new Path2D.Double();path.moveTo(f.a().x()-origin.x(),f.a().z()-origin.z());path.lineTo(f.b().x()-origin.x(),f.b().z()-origin.z());path.lineTo(f.c().x()-origin.x(),f.c().z()-origin.z());path.closePath();result.add(new Area(path));}return result;
    }
    private static double area(Area region){
        double[] p=new double[6];double x=0,z=0,sx=0,sz=0,sum=0;
        for(var it=region.getPathIterator(null);!it.isDone();it.next())switch(it.currentSegment(p)){
            case PathIterator.SEG_MOVETO->{x=sx=p[0];z=sz=p[1];}
            case PathIterator.SEG_LINETO->{sum+=(x-sx)*(p[1]-sz)-(z-sz)*(p[0]-sx);x=p[0];z=p[1];}
            case PathIterator.SEG_CLOSE->{}
            default->throw new AssertionError("Paint region unexpectedly contains curves");
        }return Math.abs(sum)/2;
    }
    private static void sameRegion(RoadEnvelope.Deck source,List<RoadEnvelope.Deck> one,List<RoadEnvelope.Deck> two,String message){
        var expected=region(one,source.a());var actual=region(two,source.a());var xor=new Area(actual);xor.exclusiveOr(expected);
        check(area(xor)<1e-8,message+": clipped coverage differs");
        check(Math.abs(area(two)-area(actual))<1e-8,message+": duplicate or missing coplanar paint");
        for(var f:two){
            check(f.strip()==source.strip()&&f.clearance()==source.clearance()&&f.thickness()==source.thickness()&&f.plantingSeat()==source.plantingSeat()&&f.pier()==source.pier()&&f.contact()==source.contact(),message+": physical metadata changed");
            for(var p:List.of(f.a(),f.b(),f.c()))check(Math.abs(p.y()-source.yAt(p))<1e-9,message+": clipped point left its source plane");
        }
    }
    /** Paint's index retains ordered triangle subtraction, while pavement now
     * retains convex cells until the final triangulation. Their regions agree;
     * triangle coordinates/order are compared to this unchanged ordered oracle. */
    private static List<RoadEnvelope.Deck> ordered(RoadEnvelope.Deck source,List<RoadEnvelope.Deck> masks){
        List<RoadEnvelope.Deck> pieces=List.of(source);
        for(var mask:masks){var next=new ArrayList<RoadEnvelope.Deck>();for(var f:pieces)next.addAll(RoadEnvelope.subtract(f,mask));pieces=next;if(pieces.isEmpty())break;}
        return pieces;
    }
    private static void clippedPaint(){
        for(double angle:new double[]{0,.37,Math.PI/2,2.67}){
            var source=rectangle(-65,-.11,65,.11,angle,-31.25,-48.0);
            var masks=new ArrayList<RoadEnvelope.Deck>();
            for(int i=0;i<130;i++){
                double x=-65+i;
                masks.addAll(rectangle(x,-.16,x+.47,.035,angle,-31.25,-48));
                masks.addAll(rectangle(x+.18,-.035,x+.63,.16,angle,-31.25,-48));
                masks.addAll(rectangle(x,40,x+.8,41,angle,-31.25,-48));
            }
            var before=rectangle(-62,-.2,-61,.2,angle,-31.25,-48);
            var after=rectangle(61,-.2,62,.2,angle,-31.25,-48);
            var all=new ArrayList<>(before);all.addAll(masks);all.addAll(after);
            var index=new DeckClipIndex(masks);var expected=new ArrayList<RoadEnvelope.Deck>();var actual=new ArrayList<RoadEnvelope.Deck>();
            for(var face:source){expected.addAll(LaneJunctions.clip(face,all));actual.addAll(index.clip(face,before,after));}
            check(Math.abs(area(expected)-area(actual))<1e-7,"indexed paint clipping changed total area at rotation "+angle);
            for(var face:actual)for(var p:List.of(face.a(),face.b(),face.c()))check(Math.abs(p.y()-(20+.04*p.x()-.07*p.z()))<1e-9,"subdivision moved a banked paint face out of its original plane");
            var random=new Random(71);
            for(int n=0;n<400;n++){
                var p=point(-65+130*random.nextDouble(),-.11+.22*random.nextDouble(),angle,-31.25,-48);
                check(covers(expected,p)==covers(actual,p),"indexed clipping covered or omitted an area left different by exact subtraction");
            }
        }
    }
    private static void candidates(){
        var masks=new ArrayList<RoadEnvelope.Deck>();
        for(int i=-20;i<20;i++)masks.addAll(rectangle(i*8,-8,i*8+1,8,0,0,0));
        // Broad faces use the bounded fallback and retain their original order.
        masks.addAll(rectangle(-10000,-10000,10000,10000,0,0,0));
        var index=new DeckClipIndex(masks);
        for(double x:new double[]{-160,-8,-.00000001,0,8,152}){
            var query=rectangle(x,-.25,x+.2,.25,0,0,0);var candidates=new ArrayList<RoadEnvelope.Deck>();
            var a=query.get(0);var b=query.get(1);index.collect(a.a(),a.b(),a.c(),b.c(),candidates);
            int position=-1;
            for(var candidate:candidates){int next=masks.indexOf(candidate);check(next>position,"mask candidates changed source order or duplicated a face");position=next;}
            for(var mask:masks)if(query.stream().anyMatch(f->RoadEnvelope.coplanarOverlap(f,mask)))check(candidates.contains(mask),"negative-coordinate/chunk-boundary broad phase missed a real contact");
        }
        var repeated=new ArrayList<>(masks);
        repeated.add(2,masks.get(masks.size()-1));
        var indexed=new DeckClipIndex(repeated);
        for(double x:new double[]{-160,-8,-1e-7,0,8,152}){
            var face=rectangle(x,-.25,x+.2,.25,0,0,0).get(0);
            var ordered=new ArrayList<RoadEnvelope.Deck>();
            indexed.collect(face.a(),face.b(),face.c(),face.c(),ordered);
            var direct=new ArrayList<RoadEnvelope.Deck>();
            DeckClipIndex.collectDirect(face,repeated,direct);
            check(direct.equals(ordered),"direct mask screening changed candidates, duplicates or order at "+x);
        }
        var source=rectangle(-2,-2,2,2,0,0,0).get(0);
        var elevated=masks.stream().map(f->new RoadEnvelope.Deck(f.a().add(new Point3(0,2,0)),f.b().add(new Point3(0,2,0)),f.c().add(new Point3(0,2,0)),0,1)).toList();
        var untouched=new DeckClipIndex(elevated).clip(source,List.of(),List.of());
        check(Math.abs(area(untouched)-Math.abs(source.area())/2)<1e-9,"broad phase removed paint at a separate bridge height");
    }
    private static RoadEnvelope.Deck lift(RoadEnvelope.Deck face,double a,double b,double c){
        return new RoadEnvelope.Deck(face.a().add(new Point3(0,a,0)),face.b().add(new Point3(0,b,0)),face.c().add(new Point3(0,c,0)),0,1);
    }
    private static void irrelevantNoses(){
        for(double angle:new double[]{.37,.74,2.67})for(var face:rectangle(-40,-.11,40,.11,angle,0,0)){
            var masks=new ArrayList<RoadEnvelope.Deck>();
            for(int i=0;i<80;i++)masks.addAll(rectangle(-30+i*.75,1.2,-29.7+i*.75,1.5,angle,0,0));
            var index=new DeckClipIndex(masks);var broad=new ArrayList<RoadEnvelope.Deck>();
            index.collect(face.a(),face.b(),face.c(),face.c(),broad);
            check(broad.size()>24,"diagonal stripe fixture must reproduce dense AABB-only nose candidates");
            check(index.clip(face,List.of(),List.of()).equals(List.of(face)),"nearby noses with no real overlap fragmented an untouched stripe");
            var real=rectangle(-2,-.2,2,.2,angle,0,0);masks.addAll(real);
            var expected=LaneJunctions.clip(face,masks);var actual=new DeckClipIndex(masks).clip(face,List.of(),List.of());
            check(actual.equals(new DeckClipIndex(real).clip(face,List.of(),List.of())),"irrelevant candidates changed exact indexed geometry around the only real cut");
            check(expected.equals(LaneJunctions.clip(face,real)),"irrelevant candidates changed exact convex-cell geometry around the only real cut");
            check(actual.equals(ordered(face,masks)),"indexed clipping changed ordered triangle subtraction around the only real cut");
            sameRegion(face,expected,actual,"independent convex-cell and indexed nose clipping");
            var high=new ArrayList<RoadEnvelope.Deck>();for(int i=0;i<32;i++)high.add(lift(face,2,2,2));
            check(new DeckClipIndex(high).clip(face,List.of(),List.of()).equals(List.of(face)),"different-level overlapping noses fragmented untouched paint");
        }
    }
    private static void localNose(){
        for(double angle:new double[]{0,.37,2.67}){
            var masks=new ArrayList<RoadEnvelope.Deck>();
            for(int i=0;i<32;i++)masks.addAll(rectangle(-1+i/16.0,-.2,-.85+i/16.0,.2,angle,0,0));
            var index=new DeckClipIndex(masks);
            for(var source:rectangle(-80,-.11,80,.11,angle,0,0)){
                var actual=index.clip(source,List.of(),List.of());var expected=LaneJunctions.clip(source,masks);
                check(Math.abs(area(actual)-area(expected))<1e-7,"local nose subdivision changed exact clipped area");
                long distant=actual.stream().filter(face->{
                    var center=face.a().add(face.b()).add(face.c()).mul(1.0/3);
                    return Math.abs(center.x()*Math.cos(angle)+center.z()*Math.sin(angle))>10;
                }).count();
                check(distant<=4,"a two-metre nose fragmented the unmodified long tails of its paint stripe");
                var random=new Random(91);
                for(int n=0;n<200;n++){
                    var p=point(-80+160*random.nextDouble(),-.11+.22*random.nextDouble(),angle,0,0);
                    check(covers(actual,p)==covers(expected,p),"local subdivision changed painted coverage outside or inside the nose");
                }
            }
        }
    }
    private static void heightOrdering(){
        var source=rectangle(-40,-.11,40,.11,0,0,0).get(0);
        // Full overlap exceeds the exact clipper's tolerance, but after a previous
        // cut its remaining small left tip is inside that same 1e-5 tolerance.
        var crossing=lift(source,0,.0008,.0008);
        check(!RoadEnvelope.coplanarOverlap(source,crossing),"height fixture must not be wholly coplanar");
        var masks=new ArrayList<RoadEnvelope.Deck>();for(int i=0;i<32;i++)masks.add(crossing);
        var index=new DeckClipIndex(masks);
        check(index.clip(source,List.of(),List.of()).equals(List.of(source)),"partitioning changed a noncoplanar mask into a partial height cut");
        var before=rectangle(-39.5,-1,41,1,0,0,0);
        var all=new ArrayList<>(before);all.addAll(masks);
        var expected=LaneJunctions.clip(source,all);var actual=index.clip(source,before,List.of());
        check(expected.isEmpty(),"the earlier cut must leave only the locally coplanar overlap");
        check(actual.equals(expected),"height filtering lost a mask that becomes effective after an earlier cut");
        // The same ordering hazard also applies to the explicit after masks.
        var strips=new ArrayList<RoadEnvelope.Deck>();
        for(int i=0;i<32;i++)strips.addAll(rectangle(30+i*.1,-1,30.05+i*.1,1,0,0,0));
        var trailing=List.of(crossing);var combined=new ArrayList<>(strips);combined.addAll(trailing);
        var exact=LaneJunctions.clip(source,combined);var filtered=new DeckClipIndex(strips).clip(source,List.of(),trailing);
        check(Math.abs(area(exact)-area(filtered))<1e-7,"subdivision changed the height semantics of a trailing mask");
    }
    private static List<RoadEnvelope.Deck> move(List<RoadEnvelope.Deck> faces,double x,double z,double y){
        var offset=new Point3(x,y,z);
        return faces.stream().map(f->new RoadEnvelope.Deck(f.a().add(offset),f.b().add(offset),f.c().add(offset),
            f.clearance(),f.strip(),f.thickness(),f.plantingSeat(),f.pier(),f.contact())).toList();
    }
    private static void distantCoordinates(){
        for(int sign:new int[]{-1,1})for(double height:new double[]{0,8e-6,1.005e-5}){
            double tx=sign*29_999_900.0,tz=-tx,angle=.37;
            var source=move(rectangle(-40,-.11,40,.11,angle,0,0),tx,tz,0);
            var masks=new ArrayList<RoadEnvelope.Deck>();
            for(int i=0;i<64;i++)masks.addAll(move(rectangle(-24+i*.75,1.2,-23.7+i*.75,1.5,angle,0,0),tx,tz,0));
            // Only several coordinate ULPs separate this mask from the edge.
            masks.addAll(move(rectangle(-20,.11+2e-8,20,.13,angle,0,0),tx,tz,0));
            masks.addAll(move(rectangle(-2,-.2,2,.2,angle,0,0),tx,tz,height));
            var index=new DeckClipIndex(masks);
            for(var face:source){
                var exact=LaneJunctions.clip(face,masks);var actual=index.clip(face,List.of(),List.of());
                check(Math.abs(area(exact)-area(actual))<1e-7,"distant-coordinate fast rejection changed exact area at "+tx+", height="+height);
                for(double x:new double[]{-39,-2.01,-1.99,-1,0,1,1.99,2.01,39})for(double z:new double[]{-.1,0,.1}){
                    var p=point(x,z,angle,0,0).add(new Point3(tx,0,tz));
                    check(covers(exact,p)==covers(actual,p),"distant-coordinate near-edge or height-tolerance rejection changed paint coverage");
                }
            }
        }
    }
    private static void orderedOutput(){
        var base=rectangle(-8,-.11,8,.11,.37,0,0).get(0);
        var source=new RoadEnvelope.Deck(base.a(),base.b(),base.c(),7,31,.43,true,false,RoadEnvelope.Contact.SIDEWALK);
        var before=rectangle(-7,-.2,-6,.2,.37,0,0);var after=rectangle(6,-.2,7,.2,.37,0,0);
        var masks=new ArrayList<RoadEnvelope.Deck>();
        masks.addAll(rectangle(-2,-.2,-1,.2,.37,0,0));
        masks.addAll(move(rectangle(-3,-.2,3,.2,.37,0,0),0,0,2));
        masks.addAll(rectangle(1,-.2,2,.2,.37,0,0));
        var all=new ArrayList<>(before);all.addAll(masks);all.addAll(after);
        var index=new DeckClipIndex(masks);
        var actual=index.clip(source,before,after);
        check(actual.equals(ordered(source,all)),"ordered clipping changed coordinates, metadata or triangle order across an unchanged middle cut");
        sameRegion(source,LaneJunctions.clip(source,all),actual,"ordered before/middle/after cuts");
        var remove=rectangle(-9,-1,9,1,.37,0,0);
        check(index.clip(source,before,remove).isEmpty(),"a final cut did not remove every remaining fragment");
    }
    public static int run(){checks=0;clippedPaint();candidates();irrelevantNoses();localNose();heightOrdering();distantCoordinates();orderedOutput();return checks;}
    public static void main(String[] args){System.out.println("Deck clip index checks="+run());}
    private DeckClipIndexVerification(){}
}
