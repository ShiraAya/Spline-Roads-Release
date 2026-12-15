package com.sora.splineroads.graph;

import java.util.*;
import static com.sora.splineroads.graph.RoadRibbon.Station;

/** Only the portion of a planting band which its fitted bed no longer covers.
 * Left/right are the surviving fractions across the source band at each end.
 * These cuts affect the top material only, never survey rows or lane masks. */
public record PlantingPavement(String band,double from,double to,double leftA,double rightA,
                              double leftB,double rightB,String paving) {
    static void collect(List<PlantingPavement> result,RoadRibbon path,CrossSection profile,CrossSection.Band band,
                        double center,Station a,Station b,FacilityStrip.Span span,FacilityStrip strip){
        double from=a.length(),to=b.length();
        if(span==null){
            fill(result,path,profile,band,center,from,to);return;
        }
        var p=span.a();var q=span.b();
        if(p.length()>from)fill(result,path,profile,band,center,from,p.length());
        // Maintain station order per band, including a partial bed with a trimmed side.
        if(strip.trimmed()){
            double la=fraction(path,band,center,p,-.5),ra=fraction(path,band,center,p,.5);
            double lb=fraction(path,band,center,q,-.5),rb=fraction(path,band,center,q,.5);
            if(la>0||lb>0||ra<1||rb<1)
                result.add(new PlantingPavement(band.id(),p.length(),q.length(),la,ra,lb,rb,
                        adjacent(path,profile,band,center,(p.length()+q.length())/2)));
        }
        if(q.length()<to)fill(result,path,profile,band,center,q.length(),to);
    }
    private static double fraction(RoadRibbon path,CrossSection.Band band,double at,Station frame,double side){
        var row=path.station(frame.length());
        var l=row.at(at-band.width()/2);var r=row.at(at+band.width()/2);
        var v=r.sub(l);var w=frame.at(side).sub(l);
        double widthSquared=v.x()*v.x()+v.z()*v.z();
        if(widthSquared<1e-16)return side<0?0:1;
        double f=(v.x()*w.x()+v.z()*w.z())/widthSquared;
        return f<1e-7?0:f>1-1e-7?1:f;
    }
    private static void fill(List<PlantingPavement> result,RoadRibbon path,CrossSection profile,CrossSection.Band band,
                             double center,double from,double to){
        String material=adjacent(path,profile,band,center,(from+to)/2);
        result.add(new PlantingPavement(band.id(),from,to,0,0,0,0,material));
    }
    private static String adjacent(RoadRibbon path,CrossSection profile,CrossSection.Band band,double at,double meter){
        double x=-profile.width()/2,best=Double.POSITIVE_INFINITY;
        String material="splineroads:road/asphalt";
        // Prefer the closest usable same-grade lane, then a shoulder or cycleway.
        var row=path.station(meter);
        for(var other:profile.bands()){
            double left=x;x+=other.width();
            if(Math.abs(other.height()-band.height())>1e-6)continue;
            double priority=switch(other.kind()){
                case MOTOR,BUS -> 0;
                case SHOULDER,CYCLE -> profile.width();
                default -> Double.POSITIVE_INFINITY;
            };
            double distance=priority+Math.min(Math.abs(at-left),Math.abs(at-x));
            if(distance<best&&row.at(left).distance(row.at(x))>1e-7){
                best=distance;material=path.surfaceMaterial(other,meter,(left+x)/2);
            }
        }
        return material;
    }
    @FunctionalInterface public interface Emit {
        void face(Point3 a,Point3 b,Point3 c,Point3 d,String material);
    }

    /** Both streamed and clipped meshes paint the same disjoint parts of the original quad. */
    public static void emit(List<PlantingPavement> cuts,String band,double from,double to,
                            Point3 a,Point3 b,Point3 c,Point3 d,String material,Emit out){
        double last=0;
        for(var cut:cuts){
            if(!band.equals(cut.band)||cut.to<=from||cut.from>=to)continue;
            double lo=Math.max(cut.from,from),hi=Math.min(cut.to,to);
            double start=(lo-from)/(to-from),end=(hi-from)/(to-from);
            double f=(lo-cut.from)/(cut.to-cut.from),g=(hi-cut.from)/(cut.to-cut.from);
            double l=cut.leftA+(cut.leftB-cut.leftA)*f,r=cut.rightA+(cut.rightB-cut.rightA)*f;
            double m=cut.leftA+(cut.leftB-cut.leftA)*g,n=cut.rightA+(cut.rightB-cut.rightA)*g;
            var tile=new Tile(a,b,c,d,out);
            tile.part(last,start,0,1,0,1,material);
            tile.part(start,end,0,l,0,m,cut.paving);
            tile.part(start,end,l,r,m,n,material);
            tile.part(start,end,r,1,n,1,cut.paving);
            last=end;
        }
        if(last==0)out.face(a,b,c,d,material);
        else if(last<1)new Tile(a,b,c,d,out).part(last,1,0,1,0,1,material);
    }
    // Clip in the unit square, keeping the original a-c diagonal even on a banked bend.
    private record Corner(double u,double v){}
    private record Tile(Point3 a,Point3 b,Point3 c,Point3 d,Emit out){
        void part(double start,double end,double l,double r,double m,double n,String id){
            if(start>=end||l==r&&m==n)return;
            if(start==0&&end==1&&l==0&&m==0&&r==1&&n==1){out.face(a,b,c,d,id);return;}
            var corners=List.of(new Corner(l,start),new Corner(r,start),new Corner(n,end),new Corner(m,end));
            for(int sign:new int[]{-1,1}){
                var poly=new ArrayList<Point3>(5);
                var prev=corners.get(3);
                for(var p:corners){
                    double s=prev.u-prev.v,t=p.u-p.v;
                    if(s*t<0)poly.add(a.mix(c,prev.v+(p.v-prev.v)*s/(s-t)));
                    if(t*sign>=0)poly.add(a.add(c.sub(a).mul(Math.min(p.u,p.v))).add((t>=0?b:d).sub(a).mul(Math.abs(t))));
                    prev=p;
                }
                for(int i=2;i<poly.size();i++){
                    var x=poly.get(0);var y=poly.get(i-1);var z=poly.get(i);
                    if(!x.equals(y)&&!x.equals(z)&&!y.equals(z))out.face(x,y,z,z,id);
                }
            }
        }
    }
}
