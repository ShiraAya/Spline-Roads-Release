package com.sora.splineroads.graph;

import java.awt.BasicStroke;
import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.util.*;

/** The normal two-tier hedge and stone edging fitted inside the actual shallow-ramp cut. */
final class DiamondPlanter {
    private record V(double x,double z){}
    private record Side(V a,V b){
        double at(double x){return a.z+(x-a.x)*(b.z-a.z)/(b.x-a.x);}
    }
    private final RoadRibbon path;
    private final Point3 origin;
    private final List<RoadForm.Face> faces;
    private final DeckClipIndex roofs;
    private final double rx,rz;
    private final Map<V,Point3> bases=new HashMap<>();
    private final Map<V,Double> scales=new HashMap<>();

    private DiamondPlanter(List<RoadForm.Face> faces,RoadRibbon path,Point3 origin,Map<Integer,List<RoadEnvelope.Deck>> masks){
        this.faces=faces;this.path=path;this.origin=origin;
        rx=path.stations().get(0).rightX();rz=path.stations().get(0).rightZ();
        roofs=new DeckClipIndex(masks.values().stream().flatMap(Collection::stream).toList());
    }
    static void add(List<RoadForm.Face> faces,RoadGraph.Segment road,RoadRibbon path,Point3 origin,Map<Integer,List<RoadEnvelope.Deck>> masks){
        var planter=new DiamondPlanter(faces,path,origin,masks);
        var outlines=new TreeMap<Double,Path2D.Double>();
        for(var lane:LaneTapers.lanes(road.edge().profile())){
            var outline=outlines.computeIfAbsent(lane.height(),k->new Path2D.Double());
            for(var surface:RoadEnvelope.strip(path,lane.center()-lane.width()/2,lane.center()+lane.width()/2,lane.height(),0)){
                for(var mask:masks.getOrDefault(surface.strip(),List.of())){
                    var polygon=RoadEnvelope.overlap(surface,mask);
                    if(!RoadEnvelope.hasArea(polygon))continue;
                    for(int i=0;i<polygon.size();i++){
                        var p=polygon.get(i);var v=planter.frame(p);
                        if(i==0)outline.moveTo(v.x,v.z);else outline.lineTo(v.x,v.z);
                        if(i>=2){
                            var a=polygon.get(0);var b=polygon.get(i-1);
                            if(Math.abs(new RoadEnvelope.Deck(a,b,p,0,0).area())>1e-10){
                                var up=new Point3(0,.025,0).sub(origin);
                                faces.add(new RoadForm.Face(a.add(up),b.add(up),p.add(up),0x82684a,RoadForm.Layer.SOIL,.05,RoadForm.PLANTER_SOIL));
                            }
                        }
                    }
                    outline.closePath();
                }
            }
        }
        outlines.forEach((height,outline)->planter.build(height,new Area(outline)));
    }
    private V frame(Point3 p){
        var d=p.sub(origin);
        return new V(Math.rint((d.x()*rz-d.z()*rx)*1e6)/1e6,Math.rint((d.x()*rx+d.z()*rz)*1e6)/1e6);
    }
    private Point3 base(V v){
        return bases.computeIfAbsent(v,k->{
            double x=origin.x()+v.x*rz+v.z*rx,z=origin.z()-v.x*rx+v.z*rz;
            var at=new Point3(x,origin.y(),z);var row=RampMouths.project(path,at).station();
            var delta=at.sub(row.center());
            return new Point3(x-origin.x(),row.center().y()-origin.y()+row.crossGrade()*(delta.x()*row.rightX()+delta.z()*row.rightZ()),z-origin.z());
        });
    }
    private Point3 point(V v,double lane,double lift){
        var b=base(v);
        double scale=scales.computeIfAbsent(v,k->{
            var p=b.add(origin);var local=new ArrayList<RoadEnvelope.Deck>();
            roofs.collect(p,p,p,p,local);
            double h=1.07;
            for(var roof:local)if(roof.containsXZ(p))h=Math.min(h,roof.yAt(p)-RoadEnvelope.THICKNESS-p.y()-lane-.025);
            return Math.max(.4,h)/1.07;
        });
        return b.add(new Point3(0,lane+lift*scale,0));
    }
    private static List<Side> sides(Area area){
        var result=new ArrayList<Side>();var it=area.getPathIterator(null,.001);double[] xy=new double[6];V start=null,prev=null;
        while(!it.isDone()){
            int type=it.currentSegment(xy);var v=type==PathIterator.SEG_CLOSE?start:new V(xy[0],xy[1]);
            if(type==PathIterator.SEG_MOVETO)start=v;
            else if(!prev.equals(v))result.add(new Side(prev,v));
            prev=v;it.next();
        }
        return result;
    }
    private boolean seam(Side side){
        for(var row:List.of(path.stations().get(0),path.stations().get(path.stations().size()-1))){
            var center=frame(row.center());
            // The survey is stored in independent road sections. Their common cut must stay open.
            double fx=rz*row.rightZ()+rx*row.rightX(),fz=rx*row.rightZ()-rz*row.rightX();
            if(Math.abs((side.a.x-center.x)*fx+(side.a.z-center.z)*fz)<.00001
                    &&Math.abs((side.b.x-center.x)*fx+(side.b.z-center.z)*fz)<.00001)return true;
        }
        return false;
    }
    // Clipped deck triangles in the local frame can disagree by a few
    // micrometres. Stroking both sides of such an internal seam cuts a full
    // curb-width slot across the hedge. Only inset genuine exposed edges.
    private boolean exposed(Area area,Side side){
        if(seam(side))return false;
        double dx=side.b.x-side.a.x,dz=side.b.z-side.a.z;
        double length=Math.hypot(dx,dz);
        if(length<1e-5)return false;
        double x=(side.a.x+side.b.x)/2,z=(side.a.z+side.b.z)/2;
        double nx=-dz*1e-5/length,nz=dx*1e-5/length;
        return !area.contains(x+nx,z+nz)||!area.contains(x-nx,z-nz);
    }
    private void build(double lane,Area area){
        if(area.isEmpty())return;
        scales.clear();
        var border=new Path2D.Double();
        for(var s:sides(area))if(exposed(area,s)){border.moveTo(s.a.x,s.a.z);border.lineTo(s.b.x,s.b.z);}
        mesh(area,lane,0,Streetscape.CURB_HEIGHT,RoadForm.Layer.WALL,Streetscape.CURB_COLOR,RoadFixtures.Surface.CONCRETE.formMaterial);
        // An opaque planted core backs the cutout leaves. The rooted footing is fully enclosed.
        var core=inset(area,border,Streetscape.HEDGE.get(0).inset()+.018);
        mesh(core,lane,.30,.79,RoadForm.Layer.WALL,0xffffff,"minecraft:green_concrete");
        for(var tier:Streetscape.HEDGE){
            mesh(inset(area,border,tier.inset()),lane,tier.bottom(),tier.bottom()+tier.height(),
                    RoadForm.Layer.LEAVES,tier.color(),RoadFixtures.Surface.LEAVES.formMaterial);
        }
    }
    private static Area inset(Area area,Path2D.Double border,double width){
        var inside=new Area(area);
        inside.subtract(new Area(new BasicStroke((float)(2*width),BasicStroke.CAP_SQUARE,BasicStroke.JOIN_MITER).createStrokedShape(border)));
        return inside;
    }
    private void mesh(Area area,double lane,double bottom,double top,RoadForm.Layer layer,int color,String material){
        var sides=sides(area);var ticks=new TreeSet<Double>();
        for(var s:sides){
            ticks.add(s.a.x);ticks.add(s.b.x);

        }
        // Keep the UV panels and vertical interpolation local, even on a long straight bed.
        if(ticks.isEmpty())return;
        for(double x=Math.ceil(ticks.first()/2)*2;x<ticks.last();x+=2)ticks.add(x);
        for(var side:sides)if(exposed(area,side)){
            var prev=side.a;
            boolean increasing=side.a.x<side.b.x;
            var interior=ticks.subSet(Math.min(side.a.x,side.b.x),false,Math.max(side.a.x,side.b.x),false);
            for(double x:increasing?interior:interior.descendingSet()){
                var next=new V(x,side.at(x));
                sidePanel(prev,next,lane,bottom,top,layer,color,material);prev=next;
            }
            sidePanel(prev,side.b,lane,bottom,top,layer,color,material);
        }
        double lo=ticks.first();
        for(double hi:ticks){
            if(hi-lo<=1e-7)continue;
            double mid=(lo+hi)/2;
            var crossing=sides.stream().filter(s->mid>Math.min(s.a.x,s.b.x)&&mid<Math.max(s.a.x,s.b.x))
                    .sorted(Comparator.comparingDouble(s->s.at(mid))).toList();
            for(int j=1;j<crossing.size();j+=2){
                var a=crossing.get(j-1);var b=crossing.get(j);
                var p=new V(lo,a.at(lo));var q=new V(hi,a.at(hi));var r=new V(hi,b.at(hi));var t=new V(lo,b.at(lo));
                // The opaque backing has no separate collision surface; the native hedge encloses it.
                var first=point(p,lane,top);
                double depth=material.equals("minecraft:green_concrete")?0:first.y()-point(p,lane,bottom).y();
                quad(first,point(t,lane,top),point(r,lane,top),point(q,lane,top),layer,depth,color,material);
            }
            lo=hi;
        }
    }
    private void sidePanel(V a,V b,double lane,double bottom,double top,RoadForm.Layer layer,int color,String material){
        quad(point(a,lane,bottom),point(b,lane,bottom),point(b,lane,top),point(a,lane,top),layer,0,color,material);
    }
    private static double area(Point3 a,Point3 b,Point3 c){
        var u=b.sub(a);var v=c.sub(a);
        return Math.hypot(Math.hypot(u.y()*v.z()-u.z()*v.y(),u.z()*v.x()-u.x()*v.z()),u.x()*v.y()-u.y()*v.x());
    }
    private void quad(Point3 a,Point3 b,Point3 c,Point3 d,RoadForm.Layer layer,double depth,int color,String material){
        if(area(a,b,c)>1e-9)faces.add(new RoadForm.Face(a,b,c,color,layer,depth,material));
        if(area(a,c,d)>1e-9)faces.add(new RoadForm.Face(a,c,d,color,layer,depth,material));
    }
}
