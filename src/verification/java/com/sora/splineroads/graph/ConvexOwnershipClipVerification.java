package com.sora.splineroads.graph;

import com.google.gson.Gson;
import com.sora.splineroads.editor.SpatialRoads;
import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Fixed production ownership masks, independently measured polygon area, and
 * long thin valid regions. Face-count bounds detect repeated triangulation
 * before the old quadratic seam stitch has a chance to stall the suite. */
public final class ConvexOwnershipClipVerification {
    private static int checks;
    private static void check(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    private static Area region(RoadEnvelope.Deck d,Point3 origin){
        var path=new Path2D.Double();path.moveTo(d.a().x()-origin.x(),d.a().z()-origin.z());
        path.lineTo(d.b().x()-origin.x(),d.b().z()-origin.z());path.lineTo(d.c().x()-origin.x(),d.c().z()-origin.z());path.closePath();return new Area(path);
    }
    private static double area(Area shape){
        double[] p=new double[6];double x=0,z=0,sx=0,sz=0,sum=0;
        for(var it=shape.getPathIterator(null);!it.isDone();it.next())switch(it.currentSegment(p)){
            case PathIterator.SEG_MOVETO->{x=sx=p[0];z=sz=p[1];}
            case PathIterator.SEG_LINETO->{sum+=(x-sx)*(p[1]-sz)-(z-sz)*(p[0]-sx);x=p[0];z=p[1];}
            case PathIterator.SEG_CLOSE->{}
            default->throw new AssertionError("Clipped polygons unexpectedly became curves");
        }
        return Math.abs(sum)/2;
    }
    private static double equivalent(List<RoadEnvelope.Deck> raw,List<RoadEnvelope.Deck> masks,List<RoadEnvelope.Deck> actual,double tolerance){
        var origin=raw.get(0).a();var expected=new Area();
        for(var f:raw){
            var piece=region(f,origin);
            for(var cut:masks)if(RoadEnvelope.coplanarOverlap(f,cut))piece.subtract(region(cut,origin));
            expected.add(piece);
        }
        var emitted=new Area();double sum=0;
        for(var f:actual){emitted.add(region(f,origin));sum+=Math.abs(f.area())/2;}
        double physical=area(expected),union=area(emitted);var xor=new Area(emitted);xor.exclusiveOr(expected);double difference=area(xor);
        check(difference<=tolerance,"Ownership changed the actual pavement region by "+difference+" square metres");
        check(Math.abs(sum-union)<=tolerance,"Ownership duplicated coplanar pavement: emitted="+sum+" union="+union);
        check(Math.abs(union-physical)<=tolerance,"Ownership lost a valid thin pavement region");
        return difference;
    }
    private static void fixedProduction(){
        List<RoadGraph.Segment> roads;
        try(var stream=ConvexOwnershipClipVerification.class.getResourceAsStream("/fix11-half-clover-highway4.json")){
            if(stream==null)throw new AssertionError("Frozen half-clover input is missing");
            roads=List.of(new Gson().fromJson(new InputStreamReader(stream,StandardCharsets.UTF_8),RoadGraph.Segment[].class));
        }catch(java.io.IOException e){throw new AssertionError(e);}
        check(roads.size()==97,"Frozen input must retain the complete real interchange, including all mask suppliers");
        var owner=roads.stream().filter(r->r.edge().interchange().name().equals("主路 2")&&Math.abs(r.edge().paintPhase()-480)<1e-7).findFirst().orElseThrow();
        check(owner.edge().profile().roadClass()==CrossSection.RoadClass.HIGHWAY&&owner.ribbon().stations().size()==2,"The frozen pathological straight highway segment changed");
        try(var index=new SpatialRoads()){
            index.installAll(roads);var path=index.ribbon(owner.edge().id());var masks=index.laneMasks(owner.edge().id());
            check(masks.getOrDefault(1,List.of()).size()>=70,"The pathological near-parallel collector masks were not installed");
            double left=-owner.edge().profile().width()/2,maximumDifference=0;int total=0,firstClipped=0,firstStitched=0;
            for(var band:owner.edge().profile().bands()){
                var raw=RoadEnvelope.strip(path,left,left+band.width(),band.height(),0);left+=band.width();
                var clipped=new ArrayList<RoadEnvelope.Deck>();for(var f:raw)clipped.addAll(LaneJunctions.clip(f,masks.getOrDefault(f.strip(),List.of())));
                check(clipped.size()<=128,"Repeated triangulation fragmented a single highway band into "+clipped.size()+" faces: "+band.id());
                var stitched=PavementSeams.stitch(clipped);
                maximumDifference=Math.max(maximumDifference,equivalent(raw,masks.getOrDefault(1,List.of()),stitched,1e-8));
                if(band.id().equals("left_edge")){firstClipped=clipped.size();firstStitched=stitched.size();}
                total+=stitched.size();
            }
            var finalMesh=new JunctionFaces(path,owner.edge().profile(),List.of(),masks,index.mouthPaint(owner.edge().id()));
            long finalBands=finalMesh.quads().stream().filter(q->q.layer()==JunctionFaces.Layer.BAND).count();
            check(firstClipped>0&&firstStitched>0&&firstStitched<=128,"The formerly 55,748-face shoulder was not inspected");
            check(finalBands<=512&&total<=512,"Final native surface still contains pathological numerical fragments");
            System.out.printf(Locale.ROOT,"Fixed highway4 half-clover: left shoulder clipped=%d stitched=%d; all band faces=%d native BAND quads=%d; maximum polygon XOR %.12g m2%n",firstClipped,firstStitched,total,finalBands,maximumDifference);
        }
    }
    private static Point3 point(double x,double z,double angle,double shift){
        return new Point3(shift+Math.cos(angle)*x-Math.sin(angle)*z,.03*x+.01*z,shift+Math.sin(angle)*x+Math.cos(angle)*z);
    }
    private static RoadEnvelope.Deck face(Point3 a,Point3 b,Point3 c){return new RoadEnvelope.Deck(a,b,c,6,7,.35,true,false,RoadEnvelope.Contact.SIDEWALK);}
    private static void thinRegions(){
        for(double shift:new double[]{0,4500,-30000000,30000000})for(double angle:new double[]{0,.37})for(double width:new double[]{.0001,.000001}){
            var a=point(0,0,angle,shift);var source=face(a,point(20,0,angle,shift),point(0,20,angle,shift));
            var p=point(width,-1,angle,shift);var q=point(25,-1,angle,shift);var r=point(25,25,angle,shift);var s=point(width,25,angle,shift);
            var masks=List.of(face(p,q,r),face(p,r,s),face(p,q,r));var result=LaneJunctions.clip(source,masks);
            check(!result.isEmpty(),"A long valid micrometre-width region was discarded by an enlarged area tolerance");
            equivalent(List.of(source),masks,result,shift==0?1e-10:1e-7);
            for(var f:result){
                check(f.strip()==7&&f.clearance()==6&&f.thickness()==.35&&f.plantingSeat()&&!f.pier()&&f.contact()==RoadEnvelope.Contact.SIDEWALK,"Clipping discarded physical deck metadata");
                for(var v:List.of(f.a(),f.b(),f.c()))check(Math.abs(v.y()-source.yAt(v))<1e-6,"A clipped point left its original sloped plane");
            }
            check(LaneJunctions.clip(source,List.of()).get(0)==source,"No-mask clip lost the original face fast path");
            var raised=face(source.a().add(new Point3(0,.1,0)),source.b().add(new Point3(0,.1,0)),source.c().add(new Point3(0,.1,0)));
            check(LaneJunctions.clip(source,List.of(raised)).get(0)==source,"Another level erased valid pavement");
        }
    }
    public static int run(){checks=0;thinRegions();fixedProduction();System.out.println("Convex ownership checks: "+checks);return checks;}
    public static void main(String[] args){run();}
    private ConvexOwnershipClipVerification(){}
}
