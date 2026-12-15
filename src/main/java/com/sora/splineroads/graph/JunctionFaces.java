package com.sora.splineroads.graph;

import java.util.*;

/** Cached faces for a lane mouth. The host supplies the shared pavement and both outlines open at the fork. */
public final class JunctionFaces {
    public enum Layer { BAND, WALL, PAINT }
    public record Quad(Point3 a,Point3 b,Point3 c,Point3 d,String material,int color,double lift,Layer layer){}
    private List<Quad> quads=new ArrayList<>();
    public List<Quad> quads(){return quads;}
    private static Point3 raised(Point3 p,double y){return RoadFixtures.offset(p,0,y,0);}
    private static Point3 onStripe(RoadEnvelope.Deck stripe,Point3 p){
        return new Point3(p.x(),stripe.yAt(p),p.z());
    }
    private static List<RoadEnvelope.Deck> clipPaint(DeckClipIndex index,RoadEnvelope.Deck stripe,
            List<RoadEnvelope.Deck> before,List<RoadEnvelope.Deck> after,boolean rampOutline){
        if(!rampOutline)return index.clip(stripe,before,after);
        // A narrow stripe and its entire shoulder use different triangle diagonals.
        // At a grade transition their interpolated heights differ by micrometres.
        // Transfer only the matching nose masks to the stripe's plane, without
        // changing the height test for pavement, normal dividers or structures.
        var masks=new ArrayList<RoadEnvelope.Deck>();
        index.collect(stripe.a(),stripe.b(),stripe.c(),stripe.c(),masks);
        List<RoadEnvelope.Deck> extra=null;
        for(var mask:masks)if(mask.strip()==RampGore.OWN_OUTLINE&&RoadEnvelope.overlapsAtHeight(stripe,mask,.001)
                &&!RoadEnvelope.coplanarOverlap(stripe,mask)){
            if(extra==null)extra=new ArrayList<>(after);
            extra.add(new RoadEnvelope.Deck(onStripe(stripe,mask.a()),onStripe(stripe,mask.b()),onStripe(stripe,mask.c()),0,0));
        }
        return index.clip(stripe,before,extra==null?after:extra);
    }
    private void surface(Point3 a,Point3 b,Point3 c,Point3 d,List<RoadEnvelope.Deck> masks,String material,int color,double lift,Layer layer){
        if(masks.isEmpty()){quads.add(new Quad(a,b,c,d,material,color,lift,layer));return;}
        var one=new RoadEnvelope.Deck(a,b,c,0,0);var two=new RoadEnvelope.Deck(a,c,d,0,0);
        var first=LaneJunctions.clip(one,masks);var second=LaneJunctions.clip(two,masks);
        if(layer==Layer.BAND&&first.size()==1&&first.get(0)==one&&second.size()==1&&second.get(0)==two){
            quads.add(new Quad(a,b,c,d,material,color,lift,layer));return;
        }
        var pieces=new ArrayList<RoadEnvelope.Deck>(first.size()+second.size());pieces.addAll(first);pieces.addAll(second);
        // Each half can acquire a different set of cuts on their common diagonal.
        // Reuse those existing points locally; a float T-junction otherwise exposes
        // the dark underside even though the double-precision area remains closed.
        var joined=layer==Layer.BAND?PavementSeams.stitch(pieces):pieces;
        for(var f:joined)quads.add(new Quad(f.a(),f.b(),f.c(),f.c(),material,color,lift,layer));
        // A diagonal cut creates an edge that is not an original ribbon boundary.
        // Only the surviving top can have an exposed curb. Internal mask edges
        // therefore never add vertical faces across the driving surface.
        if(layer==Layer.BAND)for(var cut:masks){
            if(cut.contact()!=RoadEnvelope.Contact.SIDEWALK||cut.clearance()!=0||cut.thickness()<=1e-6)continue;
            for(var f:joined){
                curb(f.a(),f.b(),cut);curb(f.b(),f.c(),cut);curb(f.c(),f.a(),cut);
            }
        }
    }
    private void curb(Point3 a,Point3 b,RoadEnvelope.Deck cut){
        var range=RoadEnvelope.coveredLine(a,b,cut);
        if(range!=null)wall(a.mix(b,range[0]),a.mix(b,range[1]),cut.thickness(),List.of());
    }
    private void underside(Point3 a,Point3 b,Point3 c,double da,double db,double dc,List<RoadEnvelope.Deck> masks){
        double det=(b.x()-a.x())*(c.z()-a.z())-(b.z()-a.z())*(c.x()-a.x());
        if(Math.abs(det)<1e-12)return;
        var triangle=new RoadEnvelope.Deck(a,b,c,0,0);
        for(var face:LaneJunctions.clip(triangle,masks)){
            var lowA=lower(face.a(),a,b,c,da,db,dc);
            var lowB=lower(face.b(),a,b,c,da,db,dc);
            var lowC=lower(face.c(),a,b,c,da,db,dc);
            quads.add(new Quad(lowA,lowB,lowC,lowC,"minecraft:smooth_stone",0x878787,.008,Layer.WALL));
        }
    }
    private static Point3 lower(Point3 p,Point3 a,Point3 b,Point3 c,double da,double db,double dc){
        double det=(b.x()-a.x())*(c.z()-a.z())-(b.z()-a.z())*(c.x()-a.x());
        double wb=((p.x()-a.x())*(c.z()-a.z())-(p.z()-a.z())*(c.x()-a.x()))/det;
        double wc=((b.x()-a.x())*(p.z()-a.z())-(b.z()-a.z())*(p.x()-a.x()))/det;
        return raised(p,-(da+(db-da)*wb+(dc-da)*wc));
    }
    private void wall(Point3 a,Point3 b,double depth,List<RoadEnvelope.Deck> masks){
        wall(a,b,raised(a,-depth),raised(b,-depth),masks);
    }
    private void wall(Point3 a,Point3 b,Point3 otherA,Point3 otherB,List<RoadEnvelope.Deck> masks){
        wall(a,b,otherA,otherB,masks,false);
    }
    private void wall(Point3 a,Point3 b,Point3 otherA,Point3 otherB,List<RoadEnvelope.Deck> masks,boolean central){
        if(a.distance(otherA)<1e-7&&b.distance(otherB)<1e-7)return;
        double span=a.distance(b);
        if(span<1e-7)return;
        for(var line:LaneJunctions.exposed(a,b,masks)){
            var lowA=otherA.mix(otherB,a.distance(line.a())/span);
            var lowB=otherA.mix(otherB,a.distance(line.b())/span);
            quads.add(new Quad(lowA,lowB,line.b(),line.a(),central?RoadForm.CENTRAL_DIVIDER_WALL_MATERIAL:"minecraft:smooth_stone",0xa9a9a9,.008,Layer.WALL));
        }
    }
    /** An inset edge stripe belongs to the exposed pavement outline. Clipping the
     * stripe itself against both overlapping roads erased both owners at a fork. */
    private static List<double[]> edgePaintRanges(Point3 a,Point3 b,Point3 outsideA,Point3 outsideB,
                                                  List<RoadEnvelope.Deck> owners,List<RoadEnvelope.Deck> branches){
        var covered=new ArrayList<double[]>();
        // A higher-priority owner also wins an exactly coincident outside edge.
        for(var mask:owners){var range=RoadEnvelope.coveredLine(a,b,mask);if(range!=null)covered.add(range);}
        // A subordinate branch only hides this edge where its pavement continues outside it.
        for(var mask:branches){var range=RoadEnvelope.coveredLine(outsideA,outsideB,mask);if(range!=null)covered.add(range);}
        covered.sort(Comparator.comparingDouble(r->r[0]));
        var visible=new ArrayList<double[]>();double from=0;
        for(var range:covered){if(range[0]>from+1e-8)visible.add(new double[]{from,range[0]});from=Math.max(from,range[1]);}
        if(from<1-1e-8)visible.add(new double[]{from,1});return visible;
    }
    private static boolean outsideLine(double x,double[] lines){
        for(double line:lines)if(Math.abs(line-x)<1e-6)return true;
        return false;
    }
    private static boolean sameFrame(RoadRibbon.Station a,RoadRibbon.Station b){
        return a.center().distance(b.center())<1e-6&&Math.abs(a.rightX()-b.rightX())<1e-6&&Math.abs(a.rightZ()-b.rightZ())<1e-6;
    }
    /** A subordinate mouth opens the host outline, but its real extra lanes still
     * need the host's lane dividers. The branch paint is already clipped by the
     * higher-priority host. Symbols use local frames and are not lane dividers. */
    private static boolean laneDivider(RoadPaint.Strip paint,RoadRibbon ribbon,double[] lines){
        double x=(paint.left()+paint.right())/2;
        boolean matches=false;for(double line:lines)if(Math.abs(line-x)<.45){matches=true;break;}
        return matches&&sameFrame(paint.a(),ribbon.station(paint.a().length()))&&sameFrame(paint.b(),ribbon.station(paint.b().length()));
    }
    public JunctionFaces(RoadRibbon ribbon,CrossSection profile,List<RoadPaint.Strip> paint,Map<Integer,List<RoadEnvelope.Deck>> masks,List<RoadEnvelope.Deck> opening){
        this(ribbon,profile,paint,masks,opening,List.of());
    }
    public JunctionFaces(RoadRibbon ribbon,CrossSection profile,List<RoadPaint.Strip> paint,Map<Integer,List<RoadEnvelope.Deck>> masks,List<RoadEnvelope.Deck> opening,List<RoadEnvelope.Deck> paintMasks){
        this(ribbon,profile,paint,masks,opening,paintMasks,List.of());
    }
    public JunctionFaces(RoadRibbon ribbon,CrossSection profile,List<RoadPaint.Strip> paint,Map<Integer,List<RoadEnvelope.Deck>> masks,
                         List<RoadEnvelope.Deck> opening,List<RoadEnvelope.Deck> paintMasks,List<PlantingPavement> paving){
        var path=ribbon.stations();var bands=profile.bands();
        var central=new boolean[bands.size()];for(int i=0;i<bands.size();i++)central[i]=LaneTapers.centralBand(profile,i);
        for(int i=1;i<path.size();i++){
            var a=path.get(i-1);var b=path.get(i);var shared=masks.getOrDefault(i,List.of());
            var exterior=new ArrayList<>(shared);exterior.addAll(opening);
            double left=-profile.width()/2;
            for(int k=0;k<bands.size();k++){
                var band=bands.get(k);double right=left+band.width(),y=band.height();
                double center=(left+right)/2;
                var floorA=ribbon.band(a,center);var floorB=ribbon.band(b,center);
                var al=raised(floorA.at(left),y);var ar=raised(floorA.at(right),y);var bl=raised(floorB.at(left),y);var br=raised(floorB.at(right),y);
                // Same diagonal as RoadEnvelope.decks, including on non-planar, graded corners.
                String material=ribbon.surfaceMaterial(band,(a.length()+b.length())/2,center);
                if(!paving.isEmpty()&&band.kind()==CrossSection.Kind.PLANTING&&!ribbon.dividerOpening((a.length()+b.length())/2,center,0))
                    PlantingPavement.emit(paving,band.id(),a.length(),b.length(),al,ar,br,bl,material,
                            (p,q,r,t,id)->surface(p,q,r,t,shared,id,0xffffff,.008,Layer.BAND));
                else surface(al,ar,br,bl,shared,material,0xffffff,.008,Layer.BAND);
                double depthA=y-RoadEnvelope.bandBottom(band,a,floorA),depthB=y-RoadEnvelope.bandBottom(band,b,floorB);
                // Clip in the original top plane before lowering; masks still own the same footprint.
                // Interpolate each triangle separately so lowered crossings share the road foundation.
                if(shared.isEmpty())quads.add(new Quad(raised(al,-depthA),raised(bl,-depthB),raised(br,-depthB),raised(ar,-depthA),
                        "minecraft:smooth_stone",0x878787,.008,Layer.WALL));
                else{
                    underside(al,bl,br,depthA,depthB,depthB,shared);
                    underside(al,br,ar,depthA,depthB,depthA,shared);
                }
                if(k==0)wall(al,bl,raised(al,-depthA),raised(bl,-depthB),exterior);
                if(k+1==bands.size())wall(ar,br,raised(ar,-depthA),raised(br,-depthB),exterior);
                else{
                    var adjacent=bands.get(k+1);double mid=right+adjacent.width()/2;
                    var lowerA=raised(ribbon.band(a,mid).at(right),adjacent.height());
                    var lowerB=raised(ribbon.band(b,mid).at(right),adjacent.height());
                    wall(ar,br,lowerA,lowerB,exterior,central[k]||central[k+1]);
                }
                if(i==1&&ribbon.branchSideAtStart()==0)wall(al,ar,depthA,exterior);
                if(i==path.size()-1&&ribbon.branchSideAtEnd()==0)wall(bl,br,depthB,exterior);
                left=right;
            }
        }
        int index=1;
        int sharedSide=InterchangeLayout.weavingSide(profile);
        // Streaming another work section can change a mouth. A paint strip occupies
        // centimetres of one road, so it must not run polygon subtraction against
        // every gore triangle along all the other work sections of that road.
        var paintIndex=new DeckClipIndex(paintMasks);
        var outsideLines=RoadPaint.lines(profile).stream().filter(l->l.key().startsWith("outer:")).mapToDouble(RoadPaint.Line::x).toArray();
        var dividerLines=RoadPaint.lines(profile).stream().filter(l->RoadPaint.dividerFlow(profile,l.key())!=CrossSection.Flow.NONE).mapToDouble(RoadPaint.Line::x).toArray();
        for(var p:paint){
            String material=RoadPaint.material(p);
            while(index>1&&p.a().length()<path.get(index-1).length()-1e-7)index--;
            while(index+1<path.size()&&p.a().length()>=path.get(index).length()-1e-7)index++;
            var cuts=masks.getOrDefault(index,List.of());
            double y=p.lift()-RoadPaint.SURFACE_LIFT;
            var a=raised(p.a().at(p.left()),y);var b=raised(p.a().at(p.right()),y);
            var c=raised(p.b().at(p.right()),y);var d=raised(p.b().at(p.left()),y);
            // The host shoulder meets this lane along its dashed weaving line.
            // Open the overlapping solid outlines, but retain that shared divider.
            var exterior=sharedSide*(p.left()+p.right())<=0&&!laneDivider(p,ribbon,dividerLines)?opening:List.<RoadEnvelope.Deck>of();
            double x=(p.left()+p.right())/2;
            boolean outer=outsideLine(x,outsideLines);
            boolean rampOutline=outer&&profile.roadClass()==CrossSection.RoadClass.RAMP;
            if((!cuts.isEmpty()||!exterior.isEmpty())&&outer){
                int side=x<0?-1:1;double half=profile.width()/2;
                var rowA=ribbon.station(p.a().length());var rowB=ribbon.station(p.b().length());
                var edgeA=raised(rowA.at(side*half),y);var edgeB=raised(rowB.at(side*half),y);
                var outA=raised(rowA.at(side*(half+.00001)),y);var outB=raised(rowB.at(side*(half+.00001)),y);
                for(var range:edgePaintRanges(edgeA,edgeB,outA,outB,cuts,exterior)){
                    var aa=a.mix(d,range[0]);var bb=b.mix(c,range[0]);var cc=b.mix(c,range[1]);var dd=a.mix(d,range[1]);
                    if(paintMasks.isEmpty())surface(aa,bb,cc,dd,List.of(),material,p.color(),RoadPaint.SURFACE_LIFT,Layer.PAINT);
                    else for(var face:List.of(new RoadEnvelope.Deck(aa,bb,cc,0,0),new RoadEnvelope.Deck(aa,cc,dd,0,0)))
                        for(var f:clipPaint(paintIndex,face,List.of(),List.of(),rampOutline))quads.add(new Quad(f.a(),f.b(),f.c(),f.c(),material,p.color(),RoadPaint.SURFACE_LIFT,Layer.PAINT));
                }
                continue;
            }
            if(paintMasks.isEmpty()){
                var all=new ArrayList<>(cuts);all.addAll(exterior);
                surface(a,b,c,d,all,material,p.color(),RoadPaint.SURFACE_LIFT,Layer.PAINT);
            }else for(var face:List.of(new RoadEnvelope.Deck(a,b,c,0,0),new RoadEnvelope.Deck(a,c,d,0,0)))
                for(var f:clipPaint(paintIndex,face,cuts,exterior,rampOutline))quads.add(new Quad(f.a(),f.b(),f.c(),f.c(),material,p.color(),RoadPaint.SURFACE_LIFT,Layer.PAINT));
        }
        // Compare the entire symbol footprint after the exact pavement/gore
        // subtraction. Even one clipped arrowhead or bus pictogram pixel
        // suppresses the whole glyph; continuous road lines keep their cuts.
        var expected=new HashMap<String,Double>();var actual=new HashMap<String,Double>();
        for(var stripe:paint)if(!stripe.symbol().isEmpty())expected.merge(RoadPaint.material(stripe),RoadPaint.area(stripe),Double::sum);
        if(!expected.isEmpty()){
            for(var quad:quads)if(expected.containsKey(quad.material()))actual.merge(quad.material(),RoadPaint.area(quad.a(),quad.b(),quad.c())+RoadPaint.area(quad.a(),quad.c(),quad.d()),Double::sum);
            var incomplete=new HashSet<String>();
            expected.forEach((key,value)->{if(actual.getOrDefault(key,0d)<value-Math.max(1e-8,value*1e-6))incomplete.add(key);});
            if(!incomplete.isEmpty())quads.removeIf(q->incomplete.contains(q.material()));
        }
        quads=List.copyOf(quads);
    }
}
