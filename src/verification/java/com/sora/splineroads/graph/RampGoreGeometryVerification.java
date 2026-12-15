package com.sora.splineroads.graph;

import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.util.*;

/** Assertions against the emitted mesh, including connected V bands and sloped paint planes. */
final class RampGoreGeometryVerification {
    private static int checks;
    private static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private static final class Index {
        final Map<Long,List<RoadEnvelope.Deck>> cells=new HashMap<>();
        private Set<Long> cells(RoadEnvelope.Deck f){
            var result=new HashSet<Long>();
            int x0=(int)Math.floor(Math.min(f.a().x(),Math.min(f.b().x(),f.c().x()))/4),x1=(int)Math.floor(Math.max(f.a().x(),Math.max(f.b().x(),f.c().x()))/4);
            int z0=(int)Math.floor(Math.min(f.a().z(),Math.min(f.b().z(),f.c().z()))/4),z1=(int)Math.floor(Math.max(f.a().z(),Math.max(f.b().z(),f.c().z()))/4);
            for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++)result.add(((long)x<<32)^(z&0xffffffffL));return result;
        }
        void add(RoadEnvelope.Deck f){for(long key:cells(f))cells.computeIfAbsent(key,k->new ArrayList<>()).add(f);}
        Set<RoadEnvelope.Deck> near(RoadEnvelope.Deck f){var result=new HashSet<RoadEnvelope.Deck>();for(long key:cells(f))result.addAll(cells.getOrDefault(key,List.of()));return result;}
    }
    private static double signedArea(List<Point3> polygon){double sum=0;for(int i=2;i<polygon.size();i++)sum+=new RoadEnvelope.Deck(polygon.get(0),polygon.get(i-1),polygon.get(i),0,-1).area()/2;return sum;}
    private static double area(List<Point3> polygon){return Math.abs(signedArea(polygon));}
    private static RoadEnvelope.Deck face(RoadFixtures.Part p){var v=p.top();return new RoadEnvelope.Deck(v.get(0),v.get(1),v.get(2),0,-1);}
    static int mesh(RampGore.Layout layout){
        checks=0;var used=new Index();var pavement=new Index();
        for(var road:layout.geometry().alignments())for(var piece:road.pieces()){
            var form=piece.edge().surfaceForm();
            if(form!=null&&!form.faces().isEmpty()){
                for(var f:form.faces())if(f.layer()==RoadForm.Layer.DECK){var o=piece.start().position();pavement.add(new RoadEnvelope.Deck(o.add(f.a()),o.add(f.b()),o.add(f.c()),0,-1));}
            }else{
                // JunctionFaces emits each authored band with its own
                // diagonal. Collision decks merge coplanar-height neighbours
                // and use a different plane on a non-planar graded corner.
                double left=-piece.edge().profile().width()/2;
                for(var band:piece.edge().profile().bands()){
                    double right=left+band.width();for(var f:RoadEnvelope.strip(piece.ribbon(),left,right,band.height(),0))pavement.add(f);left=right;
                }
            }
        }
        for(var road:layout.geometry().alignments())for(var piece:road.pieces())for(var part:layout.parts(piece.edge().id())){
            var f=face(part);check(Math.abs(f.area())>1e-9,"zero-area painted triangle");
            for(var prior:used.near(f)){
                var shared=RoadEnvelope.overlap(f,prior);if(!RoadEnvelope.hasArea(shared)||shared.stream().anyMatch(p->Math.abs(f.yAt(p)-prior.yAt(p))>.00001))continue;
                check(area(shared)<1e-7,"coplanar paint layers overlap by "+area(shared)+" square metres");
            }
            used.add(f);var middle=f.a().add(f.b()).add(f.c()).mul(1d/3);double best=Double.POSITIVE_INFINITY;
            for(var deck:pavement.near(f))if(deck.containsXZ(middle)){
                double error=0;for(var p:List.of(f.a(),f.b(),f.c()))error=Math.max(error,Math.abs(p.y()-deck.yAt(p)-RoadPaint.SURFACE_LIFT-.024));
                best=Math.min(best,error);
            }
            check(best<1e-6,"paint triangle no longer follows its underlying 3D surface: "+best+" face="+f);
        }
        return checks;
    }
    private static Area region(List<Point3> polygon){var path=new Path2D.Double();path.moveTo(polygon.get(0).x(),polygon.get(0).z());for(int i=1;i<polygon.size();i++)path.lineTo(polygon.get(i).x(),polygon.get(i).z());path.closePath();return new Area(path);}
    private static List<List<Point3>> components(Area area){
        var output=new ArrayList<List<Point3>>();ArrayList<Point3> current=null;double[] p=new double[6];
        for(var it=area.getPathIterator(null);!it.isDone();it.next())switch(it.currentSegment(p)){
            case PathIterator.SEG_MOVETO->{current=new ArrayList<>();current.add(new Point3(p[0],0,p[1]));}
            case PathIterator.SEG_LINETO->current.add(new Point3(p[0],0,p[1]));
            case PathIterator.SEG_CLOSE->{if(current.size()>2)output.add(current);current=null;}
            default->throw new AssertionError("paint unexpectedly became a curved Java2D path");
        }
        return output;
    }
    private record Connected(List<Point3> points,double area){}
    private static List<Connected> connected(Area area){
        var pieces=components(area);int[] root=new int[pieces.size()];for(int i=0;i<root.length;i++)root[i]=i;
        // Clipping and the triangle-to-Part round trip can differ by a few double ULPs.
        // Treat boundaries within ten micrometres as the same edge, rather than accepting
        // Area's exact-float disconnected paths as actual visible fragments.
        for(int i=0;i<pieces.size();i++)for(int j=i+1;j<pieces.size();j++){
            var a=pieces.get(i);var b=pieces.get(j);var bounds=region(a).getBounds2D();bounds.setRect(bounds.getX()-1e-5,bounds.getY()-1e-5,bounds.getWidth()+2e-5,bounds.getHeight()+2e-5);
            if(!bounds.intersects(region(b).getBounds2D()))continue;
            var closed=new ArrayList<>(b);closed.add(b.get(0));
            if(a.stream().noneMatch(p->distance(p,closed)<1e-5))continue;
            int ri=i,rj=j;while(root[ri]!=ri)ri=root[ri];while(root[rj]!=rj)rj=root[rj];root[rj]=ri;
        }
        var groups=new LinkedHashMap<Integer,List<List<Point3>>>();
        for(int i=0;i<pieces.size();i++){int r=i;while(root[r]!=r)r=root[r];groups.computeIfAbsent(r,k->new ArrayList<>()).add(pieces.get(i));}
        var result=new ArrayList<Connected>();
        for(var rings:groups.values()){
            // Area emits closed boundaries, including tiny zero-width retraces.
            // Sum signed areas per ring; concatenating separate rings invents
            // joining edges, and absolute triangle fans overcount concave rings.
            var points=rings.stream().flatMap(List::stream).toList();
            result.add(new Connected(points,Math.abs(rings.stream().mapToDouble(RampGoreGeometryVerification::signedArea).sum())));
        }
        return List.copyOf(result);
    }
    private static double distance(Point3 p,List<Point3> path){double result=Double.POSITIVE_INFINITY;for(int i=1;i<path.size();i++){
        var a=path.get(i-1);var b=path.get(i);var d=b.sub(a);double n=d.x()*d.x()+d.z()*d.z();double t=n==0?0:Math.max(0,Math.min(1,((p.x()-a.x())*d.x()+(p.z()-a.z())*d.z())/n));
        var q=a.mix(b,t);result=Math.min(result,Math.hypot(p.x()-q.x(),p.z()-q.z()));}return result;}
    private static Point3 hostEdge(RampMouths.Mouth m,double d){var row=m.hostAt(d);double edge=RampMouths.motorEdge(m.host().profile(),m.side());if(Math.abs(edge)>m.host().profile().width()/2-.15)edge-=m.side()*.15;return row.at(edge);}
    private static Point3 rampEdge(RampMouths.Mouth m,double d){var row=m.rampAt(d);var host=m.hostAt(d);int side=(host.center().x()-row.center().x())*row.rightX()+(host.center().z()-row.center().z())*row.rightZ()>0?1:-1;var p=row.at(side*m.ramp().profile().width()/2);double n=Math.hypot(row.rightX(),row.rightZ());return p.sub(new Point3(side*row.rightX()*.2/n,0,side*row.rightZ()*.2/n));}
    private static void connectedChevrons(RampGore.Layout model,RampMouths.Mouth mouth){
        var left=new ArrayList<Point3>();var right=new ArrayList<Point3>();double from=mouth.nose()-8;
        for(double d=from;d<=mouth.nose()+1e-7;d+=.125){var a=hostEdge(mouth,d);var b=rampEdge(mouth,d);var span=b.sub(a);double width=Math.hypot(span.x(),span.z());if(width<=.55)continue;var inset=span.mul(.23/width);left.add(a.add(inset));right.add(b.sub(inset));}
        var polygon=new ArrayList<>(left);var reverse=new ArrayList<>(right);Collections.reverse(reverse);polygon.addAll(reverse);var interior=region(polygon);var paint=new Area();
        for(var road:mouth.ramp().pieces())for(var p:model.parts(road.edge().id())){var triangle=region(p.top());if(triangle.getBounds2D().intersects(interior.getBounds2D()))paint.add(triangle);}
        paint.intersect(interior);int complete=0;
        for(var shape:connected(paint)){
            var component=shape.points();
            if(shape.area()<1e-6)continue;
            // The artificial inspection window may cut the first stripe; all following
            // connected components must meet both real side borders of the gore.
            if(component.stream().anyMatch(p->distance(p,List.of(left.get(0),right.get(0)))<1e-5))continue;
            boolean meetsLeft=component.stream().anyMatch(p->distance(p,left)<1e-5),meetsRight=component.stream().anyMatch(p->distance(p,right)<1e-5);
            check(meetsLeft&&meetsRight,"incomplete final chevron/one-sided shard at "+mouth.ramp().pieces().get(0).edge().interchange().name()+", start="+mouth.start()+", area="+shape.area()+", bounds="+region(component).getBounds2D()+", sides="+meetsLeft+"/"+meetsRight+", n="+component.size()+", rightDistance="+component.stream().mapToDouble(p->distance(p,right)).min().orElseThrow());complete++;
        }
        check(complete>=2,"not enough complete V bands inspected");
    }
    private static void dashedOpening(RampGore.Layout model,RampMouths.Mouth mouth){
        var paint=new ArrayList<RoadEnvelope.Deck>();for(var road:mouth.ramp().pieces())for(var p:model.parts(road.edge().id()))paint.add(face(p));
        var masks=new HashSet<RoadEnvelope.Deck>();for(var road:mouth.host().pieces())masks.addAll(model.masks(road.edge().id()));
        for(int cycle=1;cycle<5;cycle++){
            var dash=hostEdge(mouth,cycle*3+.75);var gap=hostEdge(mouth,cycle*3+2.25);
            check(paint.stream().anyMatch(f->f.containsXZ(dash)),"auxiliary approach dash absent before full ramp width");
            check(paint.stream().noneMatch(f->f.containsXZ(gap)),"auxiliary approach gap painted solid");
            check(masks.stream().anyMatch(f->f.containsXZ(gap)),"old host solid edge still visible beneath the dash gap");
        }
    }
    private static void sharedProfileEdit(){
        var plan=InterchangeLayout.place(InterchangeLayout.Style.TURBINE,new UUID(0,83),new Point3(0,0,0),0,false).roads();
        var mouth=RampMouths.layout(plan).mouths().stream().filter(m->m.start()&&m.host().profile().roadClass().connector()).findFirst().orElseThrow();
        var pair=new ArrayList<>(mouth.host().pieces());pair.addAll(mouth.ramp().pieces());var single=new RampGore.Layout(pair);
        check(pair.stream().allMatch(r->single.parts(r.edge().id()).isEmpty()),"one shared connector lane received auxiliary divider paint");
        var old=mouth.host().profile();var bands=new ArrayList<CrossSection.Band>();
        for(var band:old.bands()){
            if(band.kind()!=CrossSection.Kind.MOTOR){bands.add(band);continue;}
            for(int i=0;i<2;i++)bands.add(new CrossSection.Band(band.id()+i,band.kind(),band.direction(),band.width()/2,band.height(),band.material()));
        }
        var split=new CrossSection(old.id(),old.version(),bands,old.dashedCenter(),old.markings(),old.roadClass(),old.medianConversion(),old.lighting(),old.bridge(),old.speedLimit(),old.roadName());
        var host=mouth.host().pieces().get(0).edge().alignment();
        var edited=pair.stream().map(r->r.edge().alignment().equals(host)?new RoadGraph.Segment(r.start(),r.end(),r.edge().withProfile(split)):r).toList();
        var multiple=new RampGore.Layout(edited,single);
        check(edited.stream().anyMatch(r->!multiple.parts(r.edge().id()).isEmpty()),"multi-lane connector reused the empty shared-lane cache despite unchanged outer geometry");
        var restored=new RampGore.Layout(pair,multiple);
        check(pair.stream().allMatch(r->restored.parts(r.edge().id()).isEmpty()),"returning to one shared lane retained stale auxiliary divider paint");
    }
    private static Point3 p(double x,double z){return new Point3(x,0,z);}
    private static void areaOracle(){
        var retrace=List.of(p(9.798804065093186,90.04877163235598),p(9.798828766893273,90.04899059678222),
            p(9.798828766893301,90.04899059678222),p(10.198912408696915,90.2530612244898),
            p(10.19891240869691,90.2530612244898),p(9.798828766893273,90.04899059678223),
            p(9.798828766893275,90.04899059678223),p(9.798804065093185,90.04877163235598));
        double old=0;for(int i=2;i<retrace.size();i++)old+=Math.abs(new RoadEnvelope.Deck(retrace.get(0),retrace.get(i-1),retrace.get(i),0,0).area())/2;
        check(old>1e-6&&area(retrace)<1e-12,"The captured zero-width retrace must expose the old absolute-fan false positive");
        var concave=List.of(p(0,0),p(4,0),p(4,4),p(3,4),p(3,1),p(1,1),p(1,4),p(0,4));
        check(Math.abs(area(concave)-10)<1e-12,"Concave paint area must retain its sign through each triangle fan");
        var first=region(List.of(p(0,0),p(1,0),p(1,1),p(0,1)));
        first.add(region(List.of(p(1.000005,.5),p(2.000005,.5),p(2.000005,1.5),p(1.000005,1.5))));
        var separate=connected(first);
        check(separate.size()==1&&Math.abs(separate.get(0).area()-2)<1e-12,"Near-touching rings must keep their own closing edges when their areas are summed");
        var shard=List.of(p(0,.5),p(.2,.5),p(0,.9));var left=List.of(p(0,0),p(0,2));var right=List.of(p(2,0),p(2,2));
        boolean meetsLeft=shard.stream().anyMatch(q->distance(q,left)<1e-5),meetsRight=shard.stream().anyMatch(q->distance(q,right)<1e-5);
        check(area(shard)>1e-6&&meetsLeft&&!meetsRight,"A real positive-area one-sided paint shard must still fail the unchanged two-border rule");
    }
    static int run(){
        checks=0;areaOracle();var roads=InterchangeLayout.place(InterchangeLayout.Style.CLOVERLEAF,new UUID(0,71),new Point3(0,0,0),0,false).roads();var model=new RampGore.Layout(roads);
        check(roads.stream().flatMap(r->model.parts(r.edge().id()).stream()).anyMatch(p->Math.abs(p.startRight().y())>1e-5),"sloped marking triangles were flattened");
        for(var m:model.geometry().mouths())if(m.opening()==0&&m.ramp().pieces().get(0).edge().interchange().name().startsWith("A→C"))connectedChevrons(model,m);
        var approach=model.geometry().mouths().stream().filter(m->m.opening()>15&&m.start()).findFirst().orElseThrow();dashedOpening(model,approach);
        sharedProfileEdit();
        int result=checks;result+=mesh(model);return result;
    }
    public static void main(String[]args){System.out.println("mesh checks="+run());}
    private RampGoreGeometryVerification(){}
}
