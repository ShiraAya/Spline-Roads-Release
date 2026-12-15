package com.sora.splineroads.graph;

import java.util.*;

/** The three low landings of a turning refuge, on the same road planes as their crossings. */
final class TurnCrosswalks {
    static final double HALF=2, TRANSITION=1.5;
    private static final double PLATFORM=.20;
    private record SurfacePoint(Point3 base,double height) {
        Point3 top(){return new Point3(base.x(),height,base.z());}
        SurfacePoint mix(SurfacePoint b,double t){return new SurfacePoint(base.mix(b.base,t),height+(b.height-height)*t);}
    }
    private record Landing(Point3 at,Point3 tangent,Point3 inward,double slope,double bank){
        double u(Point3 p){var d=p.sub(at);return tangent.x()*d.x()+tangent.z()*d.z();}
        double v(Point3 p){var d=p.sub(at);return inward.x()*d.x()+inward.z()*d.z();}
        double height(Point3 base,double height){
            // A level entrance extends into the island. The other three sides of the
            // landing slope back up to the platform.
            double run=Math.max(Math.abs(u(base))-HALF,v(base)-.85);
            double factor=Math.max(0,Math.min(1,run/TRANSITION));
            double floor=at.y()+slope*u(base)+bank*v(base);
            return floor+(height-floor)*factor;
        }
        Point3 point(double u,double v){return at.add(tangent.mul(u)).add(inward.mul(v));}
    }
    private final TurnGeometry turn;
    private final double motorHalfWidth,firstStripe;
    private final int motorStripes;
    private final List<Landing> landings=new ArrayList<>();
    private final List<RoadEnvelope.Deck> footprint=new ArrayList<>();
    private final List<Box> triangleBounds=new ArrayList<>();
    private final Box bounds;
    private final RefugeBoundary surveyed;
    private record Box(double minX,double minZ,double maxX,double maxZ){
        static Box of(RoadEnvelope.Deck t){return new Box(
            Math.min(t.a().x(),Math.min(t.b().x(),t.c().x())),Math.min(t.a().z(),Math.min(t.b().z(),t.c().z())),
            Math.max(t.a().x(),Math.max(t.b().x(),t.c().x())),Math.max(t.a().z(),Math.max(t.b().z(),t.c().z())));}
        Box union(Box b){return new Box(Math.min(minX,b.minX),Math.min(minZ,b.minZ),Math.max(maxX,b.maxX),Math.max(maxZ,b.maxZ));}
        boolean intersects(Box b){return b.maxX>minX&&maxX>b.minX&&b.maxZ>minZ&&maxZ>b.minZ;}
    }
    private static final double DEPTH=4; // Extends beyond the curved edge at both ends of the crossing.
    TurnCrosswalks(TurnGeometry turn,RoadJunctions.Hub hub,List<List<RoadJunctions.Arm>> arms,List<List<RoadJunctions.Arm>> finishedArms){
        this.turn=turn;
        var path=turn.ribbon;
        double mid=path.length()/2;
        var row=path.station(mid);
        motorHalfWidth=2.5*row.widthScale();
        motorStripes=(int)Math.floor(2*motorHalfWidth/1.4);
        firstStripe=-(motorStripes*1.4-.7)/2;
        var dir=new Point3(row.rightZ(),0,-row.rightX());
        var normal=new Point3(-turn.outside*row.rightX(),0,-turn.outside*row.rightZ());
        var lo=turn.inner(path.station(mid-1));var hi=turn.inner(path.station(mid+1));
        double along=(hi.x()-lo.x())*dir.x()+(hi.z()-lo.z())*dir.z();
        landings.add(new Landing(turn.inner(row),dir,normal,(hi.y()-lo.y())/along,0));
        for(boolean entry:List.of(true,false)){
            var chain=arms.get(entry?turn.source:turn.target);var arm=chain.get(0);var side=entry?turn.entry:turn.exit;
            double cut=hub.cuts().get(arm.segment().edge().id());
            double end=JunctionMarkings.crossingEnd(arm.segment(),arm.starts(),cut);
            if(end<=cut)continue;
            double distance=end-HALF;
            if(chain.stream().mapToDouble(r->r.ribbon().length()).sum()<end)continue;
            var station=TurnGeometry.at(chain,distance);
            var tangent=new Point3(station.rightZ(),0,-station.rightX()).mul(arm.starts()?1:-1);
            var inward=new Point3(station.rightX(),0,station.rightZ()).mul(side.sign());
            double edge=side.edge()-(entry?0:side.sign()*side.lane().width());
            var near=TurnGeometry.at(chain,distance-.5).at(edge);var far=TurnGeometry.at(chain,distance+.5).at(edge);
            landings.add(new Landing(station.at(edge),tangent,inward,far.y()-near.y(),station.crossGrade()*side.sign()));
        }
        var rows=path.stations();
        surveyed=RefugeBoundary.surveyed(turn,finishedArms);
        if(surveyed!=null)footprint.addAll(surveyed.tiles);
        else for(int i=turn.bendStart+1;i<rows.size();i++)footprint.add(new RoadEnvelope.Deck(turn.corner,turn.inner(rows.get(i-1)),turn.inner(rows.get(i)),0,0));
        for(var triangle:footprint)triangleBounds.add(Box.of(triangle));
        bounds=triangleBounds.stream().reduce(Box::union).orElseThrow();
    }
    List<RoadEnvelope.Deck> footprint(){return footprint;}
    static double sidewalkScale(double distance,double length){return Math.max(0,Math.min(1,(Math.abs(distance-length*.5)-HALF)/TRANSITION));}

    /** Each triangle is split at the platform/landing creases before writing its
     * collision top and curb. Shared edges get identical interpolated elevations. */
    void island(TurnSurface out,String material){
        for(int i=0;i<footprint.size();i++){
            var f=footprint.get(i);
            List<List<SurfacePoint>> tiles=List.of(List.of(raised(f.a()),raised(f.b()),raised(f.c())));
            for(var landing:landings){
                var next=new ArrayList<List<SurfacePoint>>();
                for(var polygon:tiles)lower(polygon,landing,next);
                tiles=next;
            }
            for(var poly:tiles){
                for(int j=2;j<poly.size();j++)out.tri(poly.get(0).top(),poly.get(j-1).top(),poly.get(j).top(),RoadForm.Layer.WALK,TurnSurface.ASPHALT,material,0);
                var prev=poly.get(poly.size()-1);
                for(var p:poly){
                    if((surveyed==null||surveyed.outer(f.b(),f.c()))&&edge(prev.base,p.base,f.b(),f.c())||(surveyed==null?i==0:surveyed.outer(f.a(),f.b()))&&edge(prev.base,p.base,f.a(),f.b())
                            ||(surveyed==null?i==footprint.size()-1:surveyed.outer(f.a(),f.c()))&&edge(prev.base,p.base,f.a(),f.c()))
                        out.quad(prev.base,p.base,p.top(),prev.top(),RoadForm.Layer.WALL,0xb9b8b2,"");
                    prev=p;
                }
            }
        }
    }
    private static SurfacePoint raised(Point3 p){return new SurfacePoint(p,p.y()+PLATFORM);}
    private static boolean edge(Point3 a,Point3 b,Point3 start,Point3 end){
        double x=end.x()-start.x(),z=end.z()-start.z();
        double tol=1e-7*Math.hypot(x,z);
        return Math.abs((a.x()-start.x())*z-(a.z()-start.z())*x)<tol&&Math.abs((b.x()-start.x())*z-(b.z()-start.z())*x)<tol;
    }
    private interface Distance{double at(Point3 p);}
    private static List<SurfacePoint> half(List<SurfacePoint> poly,Distance plane){
        var next=new ArrayList<SurfacePoint>();if(poly.isEmpty())return next;
        var prev=poly.get(poly.size()-1);double a=plane.at(prev.base);
        for(var v:poly){
            double b=plane.at(v.base);
            if(a*b<0)next.add(prev.mix(v,a/(a-b)));
            if(b>=0)next.add(v);
            prev=v;a=b;
        }
        return next;
    }
    private static void lower(List<SurfacePoint> poly,Landing l,List<List<SurfacePoint>> out){
        double w=HALF+TRANSITION,depth=.85+TRANSITION;
        List<Distance> surround=List.of(p->l.u(p)+w,p->w-l.u(p),p->l.v(p)+DEPTH,p->depth-l.v(p));
        if(surround.stream().anyMatch(d->poly.stream().allMatch(v->d.at(v.base)<=0))){out.add(poly);return;}
        var inside=poly;
        for(var d:surround){
            var outside=half(inside,p->-d.at(p));if(outside.size()>=3)out.add(outside);
            inside=half(inside,d);if(inside.size()<3)return;
        }
        // Split at every change in the piecewise-linear ramp surface. No sampling
        // grid or distance-dependent rendering bias is used to form a ramp.
        List<List<SurfacePoint>> pieces=List.of(inside);
        for(Distance cut:List.<Distance>of(p->l.u(p)-HALF,p->l.u(p)+HALF,p->l.v(p)-.85,
                p->l.u(p)-HALF-(l.v(p)-.85),p->-l.u(p)-HALF-(l.v(p)-.85))){
            var next=new ArrayList<List<SurfacePoint>>();
            for(var part:pieces){
                boolean positive=false,negative=false;
                for(var v:part){double k=cut.at(v.base);positive|=k>1e-9;negative|=k< -1e-9;}
                if(!positive||!negative){next.add(part);continue;}
                var lobe=half(part,cut);var other=half(part,p->-cut.at(p));
                if(lobe.size()>=3)next.add(lobe);if(other.size()>=3)next.add(other);
            }
            pieces=next;
        }
        for(var part:pieces)out.add(part.stream().map(v->new SurfacePoint(v.base,l.height(v.base,v.height))).toList());
    }
    // Use one stripe origin from the refuge to the outer curb. At a band boundary,
    // clip that same stripe to both surfaces so its two halves meet on the shared edge.
    private void stripeRow(TurnSurface surface,Point3 a,Point3 b,Point3 c,Point3 d,
            double startA,double endA,double startB,double endB,double margin,int limit){
        for(int i=0;i<limit;i++){
            double x=firstStripe+i*1.4;
            if(x>=Math.max(endA,endB)-margin)break;
            if(x+.7<=Math.min(startA,startB))continue;
            double widthA=endA-startA,widthB=endB-startB;
            double loA=stripeFraction(x-startA,widthA,margin),hiA=stripeFraction(x+.7-startA,widthA,margin);
            double loB=stripeFraction(x-startB,widthB,margin),hiB=stripeFraction(x+.7-startB,widthB,margin);
            if(hiA>loA||hiB>loB)surface.quad(a.mix(b,loA),a.mix(b,hiA),c.mix(d,hiB),c.mix(d,loB),RoadForm.Layer.PAINT,TurnSurface.WHITE,"");
        }
    }
    private static double stripeFraction(double position,double width,double margin){
        return width<=0?0:Math.max(0,Math.min(width-margin,position))/width;
    }
    void vergeStripes(TurnSurface surface,Point3 a,Point3 b,Point3 c,Point3 d,double offsetA,double widthA,
            double offsetB,double widthB,boolean outermost){
        double startA=motorHalfWidth+offsetA,startB=motorHalfWidth+offsetB;
        stripeRow(surface,a,b,c,d,startA,startA+widthA,startB,startB+widthB,outermost?.2:0,Integer.MAX_VALUE);
    }
    void zebra(TurnSurface surface,boolean crossesVerge){
        var path=turn.ribbon;double mid=path.length()/2;
        var rows=path.trim(mid-HALF,mid+HALF).stations();
        for(int i=1;i<rows.size();i++){
            var a=rows.get(i-1);var b=rows.get(i);
            stripeRow(surface,turn.inner(a),turn.outer(a),turn.inner(b),turn.outer(b),-motorHalfWidth,motorHalfWidth,
                    -motorHalfWidth,motorHalfWidth,0,crossesVerge?Integer.MAX_VALUE:motorStripes);
        }
    }
    static void trimApproach(TurnSurface surface,List<TurnCrosswalks> islands){
        var faces=new ArrayList<RoadForm.Face>();
        for(var f:surface.faces){
            if(f.layer()!=RoadForm.Layer.DECK&&f.layer()!=RoadForm.Layer.WALK&&f.layer()!=RoadForm.Layer.PAINT&&f.layer()!=RoadForm.Layer.CYCLE_PAVEMENT){
                faces.add(f);continue;
            }
            var o=surface.origin;
            var tile=new RoadEnvelope.Deck(f.a().add(o),f.b().add(o),f.c().add(o),0,0);
            var outside=outsideIslands(tile,islands);
            if(outside.size()==1&&outside.get(0)==tile){faces.add(f);continue;}
            for(var patch:outside)faces.add(new RoadForm.Face(patch.a().sub(o),patch.b().sub(o),patch.c().sub(o),f.color(),f.layer(),f.solidDepth(),f.material()));
        }
        surface.faces.clear();surface.faces.addAll(faces);
    }
    static List<RoadEnvelope.Deck> outsideIslands(RoadEnvelope.Deck face,List<TurnCrosswalks> islands){
        List<RoadEnvelope.Deck> remaining=List.of(face);
        var box=Box.of(face);
        for(var island:islands){
            if(!island.bounds.intersects(box))continue;
            for(int i=0;i<island.footprint.size();i++){
                if(!island.triangleBounds.get(i).intersects(box))continue;
                var mask=island.footprint.get(i);
                if(remaining.isEmpty())return remaining;
                if(!RoadEnvelope.hasArea(RoadEnvelope.overlap(face,mask)))continue;
                var cut=new RoadEnvelope.Deck(on(face,mask.a()),on(face,mask.b()),on(face,mask.c()),0,0);
                var next=new ArrayList<RoadEnvelope.Deck>();
                for(var p:remaining)next.addAll(RoadEnvelope.subtract(p,cut));remaining=next;
            }
        }
        return remaining;
    }
    private static Point3 on(RoadEnvelope.Deck tile,Point3 p){return new Point3(p.x(),tile.yAt(p),p.z());}
}
