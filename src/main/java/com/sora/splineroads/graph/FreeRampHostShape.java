package com.sora.splineroads.graph;

import java.util.*;

/** Applies local free-ramp lane changes to a surveyed access surface without
 * replacing its portal cutouts, walls or authored ground/access connection. */
public final class FreeRampHostShape {
    private static final Point3 ZERO=new Point3(0,0,0);
    private static final String PREFIX=RampSections.ADDED_PREFIX+"free_";
    private static final Map<RoadGraph.Edge,Prepared> CACHE=new IdentityHashMap<>();
    private static final ArrayDeque<RoadGraph.Edge> ORDER=new ArrayDeque<>();
    private record Band(CrossSection.Band value,double oldLow,double newLow){}
    private record Added(CrossSection.Band value,double oldAt,double newLow,int side){}
    private record VertexKey(Point3 point,int preferred){}
    private record At(double meter,double lateral){}
    private record Divider(double left,double right,CrossSection.Flow before,CrossSection.Flow after){}
    private static final class Prepared {
        final RoadRibbon path,shape;final List<Band> original;final List<Added> inserted;
        volatile RoadForm form;
        Prepared(RoadRibbon path,RoadRibbon shape,List<Band> original,List<Added> inserted){this.path=path;this.shape=shape;this.original=List.copyOf(original);this.inserted=List.copyOf(inserted);}
    }

    public static CrossSection baseProfile(CrossSection profile){
        var bands=profile.bands().stream().filter(b->!b.id().startsWith(PREFIX)).toList();
        if(bands.size()==profile.bands().size())return profile;
        return new CrossSection(profile.id(),profile.version(),bands,profile.dashedCenter(),profile.markings(),profile.roadClass(),
                profile.medianConversion(),profile.lighting(),profile.bridge(),profile.speedLimit(),profile.roadName());
    }
    public static RoadForm form(RoadGraph.Edge edge){
        var prepared=prepare(edge);if(prepared==null)return edge.form();
        var result=prepared.form;if(result!=null)return result;
        // Pure solver/picking calls use ribbon() and never pay to remap faces.
        result=buildForm(edge,prepared);prepared.form=result;return result;
    }
    public static RoadRibbon ribbon(RoadGraph.Edge edge,Point3 origin){
        var prepared=prepare(edge);if(prepared==null)return edge.form().ribbon(origin,edge.profile().width());
        var rows=new ArrayList<RoadRibbon.Station>();
        for(var row:prepared.shape.stations())rows.add(new RoadRibbon.Station(row.center().add(origin),row.rightX(),row.rightZ(),row.length(),row.widthScale(),row.widening(),row.crossGrade()));
        return new RoadRibbon(rows);
    }
    private static Prepared prepare(RoadGraph.Edge edge){
        var source=edge.form();
        if(source==null||edge.tapers().isEmpty()&&edge.profile().bands().stream().noneMatch(b->b.id().startsWith(PREFIX)))return null;
        synchronized(CACHE){var hit=CACHE.get(edge);if(hit!=null)return hit;}
        var result=build(edge);
        synchronized(CACHE){
            var hit=CACHE.get(edge);if(hit!=null)return hit;
            CACHE.put(edge,result);ORDER.addLast(edge);
            while(ORDER.size()>192)CACHE.remove(ORDER.removeFirst());
        }
        return result;
    }
    private static Prepared build(RoadGraph.Edge edge){
        var source=edge.form();var profile=edge.profile();var base=baseProfile(profile);
        var path=source.ribbon(ZERO,base.width());
        var original=new ArrayList<Band>();var inserted=new ArrayList<Added>();
        var lanes=LaneTapers.lanes(profile);
        double old=-base.width()/2,next=-profile.width()/2,leftAdded=0;
        for(var band:profile.bands()){
            if(band.id().startsWith(PREFIX)){
                var lane=lanes.stream().filter(l->l.id().equals(band.id())).findFirst().orElse(null);
                if(lane==null){
                    String group=band.id().substring(0,band.id().lastIndexOf('_')+1);
                    lane=lanes.stream().filter(l->l.id().startsWith(group)).findFirst().orElse(null);
                }
                int side=lane==null?(old<0?-1:1):RampSections.addedSide(profile,lane);
                inserted.add(new Added(band,old,next,side));if(side<0)leftAdded+=band.width();
            }else {original.add(new Band(band,old,next));old+=band.width();}
            next+=band.width();
        }
        var rows=new ArrayList<RoadRibbon.Station>();
        for(var row:path.stations()){
            var knots=new ArrayList<RoadRibbon.Lateral>();double baseAt=-base.width()/2,nominal=-profile.width()/2,added=0;
            for(var band:profile.bands()){
                boolean extra=band.id().startsWith(PREFIX);
                put(knots,nominal,lateral(row,baseAt)+added-leftAdded);
                if(extra)added+=band.width();else baseAt+=band.width();
                nominal+=band.width();put(knots,nominal,lateral(row,baseAt)+added-leftAdded);
            }
            var map=new RoadRibbon.Widening(-profile.width()/2,profile.width()/2,0,0,1,knots);
            double width=knots.get(knots.size()-1).to()-knots.get(0).to();
            rows.add(new RoadRibbon.Station(row.center(),row.rightX(),row.rightZ(),row.length(),width/profile.width(),map,row.crossGrade()));
        }
        var shape=LaneTapers.shape(new RoadRibbon(rows),profile,edge.tapers());
        return new Prepared(path,shape,original,inserted);
    }
    private static RoadForm buildForm(RoadGraph.Edge edge,Prepared prepared){
        var source=edge.form();var profile=edge.profile();var path=prepared.path;var shape=prepared.shape;
        var original=prepared.original;var inserted=prepared.inserted;
        var mapper=new Mapper(path,shape,original);
        var dividers=dividers(original);
        var faces=new ArrayList<RoadForm.Face>();var incompleteSymbols=new HashSet<String>();
        for(var face:source.faces()){
            var center=face.a().add(face.b()).add(face.c()).mul(1./3);var at=mapper.locate(center);
            int band=mapper.band(at,-1);
            if((RoadPaint.centralDivider(face)||RoadForm.centralDividerWall(face))&&inactiveDivider(face,at,band,mapper,dividers))continue;
            // The old exterior solid line is now inside the added lane group.
            // Its replacement (divider and new outside outline) comes from the
            // actual expanded section, while portal arrows and hatching remain.
            if(face.layer()==RoadForm.Layer.PAINT&&inserted.stream().anyMatch(v->Math.abs(mapper.nominal(at,band)-v.oldAt())<.24)){
                if(RoadPaint.symbolMaterial(face.material()))incompleteSymbols.add(face.material());
                continue;
            }
            var a=mapper.map(face.a(),band);var b=mapper.map(face.b(),band);var c=mapper.map(face.c(),band);
            if(areaSquared(a,b,c)>1e-16)faces.add(new RoadForm.Face(a,b,c,face.color(),face.layer(),face.solidDepth(),face.material()));
            else if(RoadPaint.symbolMaterial(face.material())&&areaSquared(face.a(),face.b(),face.c())>1e-16)incompleteSymbols.add(face.material());
        }
        if(!incompleteSymbols.isEmpty())faces.removeIf(f->incompleteSymbols.contains(f.material()));
        // Only the additional strip is filled. In particular, the original
        // access slot/tunnel hole is never replaced by a full-width rectangle.
        for(var added:inserted){
            var band=added.value();double lo=added.newLow(),hi=lo+band.width();
            var stations=shape.stations();
            for(int i=1;i<stations.size();i++){
                var a=stations.get(i-1);var b=stations.get(i);
                if(a.at(lo).distance(a.at(hi))+b.at(lo).distance(b.at(hi))<1e-7)continue;
                double lift=band.height();
                var p=a.at(lo).add(new Point3(0,lift,0));var q=b.at(lo).add(new Point3(0,lift,0));
                var r=b.at(hi).add(new Point3(0,lift,0));var s=a.at(hi).add(new Point3(0,lift,0));
                String material=band.kind()==CrossSection.Kind.MOTOR||band.kind()==CrossSection.Kind.BUS?"splineroads:road/asphalt":band.material();
                quad(faces,p,q,r,s,RoadForm.Layer.DECK,0x606466,material);
            }
        }
        if(!inserted.isEmpty())for(var stripe:RoadPaint.strips(shape,profile,edge.paintPhase())){
            double center=(stripe.left()+stripe.right())/2;
            if(inserted.stream().noneMatch(a->center>=a.newLow()-.4&&center<=a.newLow()+a.value().width()+.4))continue;
            var a=stripe.a();var b=stripe.b();double lift=stripe.lift();
            quad(faces,a.at(stripe.left()).add(new Point3(0,lift,0)),b.at(stripe.left()).add(new Point3(0,lift,0)),
                    b.at(stripe.right()).add(new Point3(0,lift,0)),a.at(stripe.right()).add(new Point3(0,lift,0)),RoadForm.Layer.PAINT,stripe.color(),"");
        }
        var savedRows=shape.stations().stream().map(row->new RoadForm.Row(row.center(),row.rightX(),row.rightZ(),row.widthScale()*profile.width(),row.widening(),0)).toList();
        var gaps=source.medianGaps().stream().map(g->new RoadForm.MedianGap(g.from(),g.to(),mapper.newNominal(g.low()),mapper.newNominal(g.high()))).toList();
        return new RoadForm(source.group(),source.kind(),savedRows,faces,source.islandAnchor(),gaps,source.priorRules());
    }
    /** Saved markings and raised sides retain their source; opening rails and
     * ledges are unrelated faces even where they meet the same central line. */
    private static List<Divider> dividers(List<Band> bands){
        var result=new ArrayList<Divider>();
        for(int i=1;i<bands.size();i++){
            var a=bands.get(i-1);var b=bands.get(i);
            if(motor(a.value())&&motor(b.value())&&a.value().direction()!=b.value().direction())
                result.add(new Divider(b.oldLow(),b.oldLow(),a.value().direction(),b.value().direction()));
        }
        for(int i=0;i<bands.size();i++){
            var band=bands.get(i);var kind=band.value().kind();
            if(kind!=CrossSection.Kind.MEDIAN&&kind!=CrossSection.Kind.PLANTING&&kind!=CrossSection.Kind.BARRIER&&kind!=CrossSection.Kind.NOISE_WALL)continue;
            CrossSection.Flow left=CrossSection.Flow.NONE,right=CrossSection.Flow.NONE;
            for(int j=i-1;j>=0;j--)if(motor(bands.get(j).value())){left=bands.get(j).value().direction();break;}
            for(int j=i+1;j<bands.size();j++)if(motor(bands.get(j).value())){right=bands.get(j).value().direction();break;}
            if(left!=CrossSection.Flow.NONE&&right!=CrossSection.Flow.NONE&&left!=right)
                result.add(new Divider(band.oldLow(),band.oldLow()+band.value().width(),left,right));
        }
        return result;
    }
    private static boolean motor(CrossSection.Band band){return band.kind()==CrossSection.Kind.MOTOR||band.kind()==CrossSection.Kind.BUS;}
    private static boolean inactiveDivider(RoadForm.Face face,At at,int band,Mapper mapper,List<Divider> dividers){
        if(dividers.isEmpty())return false;
        double nominal=mapper.nominal(at,band);
        var divider=dividers.stream().min(Comparator.comparingDouble(d->Math.max(0,Math.max(d.left()-nominal,nominal-d.right())))).orElseThrow();
        for(var point:List.of(face.a(),face.b(),face.c())){
            var row=mapper.after.station(mapper.locate(point).meter());boolean left=false,right=false;
            for(var original:mapper.bands){
                var value=original.value();if(!motor(value))continue;
                if(row.at(original.newLow()).distance(row.at(original.newLow()+value.width()))<1e-5)continue;
                left|=original.oldLow()+value.width()<=divider.left()+1e-7&&value.direction()==divider.before();
                right|=original.oldLow()>=divider.right()-1e-7&&value.direction()==divider.after();
            }
            if(left&&right)return false;
        }
        return true;
    }
    private static void put(List<RoadRibbon.Lateral> values,double x,double y){
        if(!values.isEmpty()&&Math.abs(values.get(values.size()-1).from()-x)<1e-8)values.set(values.size()-1,new RoadRibbon.Lateral(x,y));
        else values.add(new RoadRibbon.Lateral(x,y));
    }
    private static double lateral(RoadRibbon.Station row,double x){
        var p=row.at(x).sub(row.center());double n=row.rightX()*row.rightX()+row.rightZ()*row.rightZ();
        return (p.x()*row.rightX()+p.z()*row.rightZ())/Math.max(1e-12,n);
    }
    private static void quad(List<RoadForm.Face> out,Point3 a,Point3 b,Point3 c,Point3 d,RoadForm.Layer layer,int color,String material){
        if(areaSquared(a,b,c)>1e-16)out.add(new RoadForm.Face(a,b,c,color,layer,0,material));
        if(areaSquared(a,c,d)>1e-16)out.add(new RoadForm.Face(a,c,d,color,layer,0,material));
    }
    private static double areaSquared(Point3 a,Point3 b,Point3 c){
        var u=b.sub(a);var v=c.sub(a);double x=u.y()*v.z()-u.z()*v.y(),y=u.z()*v.x()-u.x()*v.z(),z=u.x()*v.y()-u.y()*v.x();
        return x*x+y*y+z*z;
    }
    private static final class Mapper {
        final RoadRibbon before,after;final List<Band> bands;
        final Map<Point3,At> positions=new HashMap<>();final Map<VertexKey,Point3> vertices=new HashMap<>();
        Mapper(RoadRibbon before,RoadRibbon after,List<Band> bands){this.before=before;this.after=after;this.bands=bands;}
        At locate(Point3 p){return positions.computeIfAbsent(p,key->{
            double meter=Gantries.project(before,key);var row=before.station(meter);var delta=key.sub(row.center());
            double n=row.rightX()*row.rightX()+row.rightZ()*row.rightZ();
            return new At(meter,(delta.x()*row.rightX()+delta.z()*row.rightZ())/Math.max(n,1e-12));
        });}
        int band(At at,int preferred){
            var row=before.station(at.meter());int best=0;double distance=Double.POSITIVE_INFINITY;
            for(int i=0;i<bands.size();i++){
                var b=bands.get(i);double low=lateral(row,b.oldLow()),high=lateral(row,b.oldLow()+b.value().width());
                double d=Math.max(0,Math.max(Math.min(low,high)-at.lateral(),at.lateral()-Math.max(low,high)));
                if(d<distance-1e-8||d<1e-8&&i==preferred){best=i;distance=d;}
            }
            return best;
        }
        double nominal(At at,int chosen){
            var b=bands.get(chosen);var row=before.station(at.meter());
            double low=lateral(row,b.oldLow()),high=lateral(row,b.oldLow()+b.value().width());
            return b.oldLow()+(Math.abs(high-low)<1e-9?.5:(at.lateral()-low)/(high-low))*b.value().width();
        }
        Point3 map(Point3 point,int preferred){return vertices.computeIfAbsent(new VertexKey(point,preferred),key->{
            var at=locate(point);int chosen=band(at,preferred);var b=bands.get(chosen);
            double nominal=nominal(at,chosen),target=b.newLow()+nominal-b.oldLow();
            return point.add(after.station(at.meter()).at(target).sub(before.station(at.meter()).at(nominal)));
        });}
        double newNominal(double old){
            for(var band:bands)if(old<=band.oldLow()+band.value().width()+1e-8)return band.newLow()+old-band.oldLow();
            var last=bands.get(bands.size()-1);return last.newLow()+old-last.oldLow();
        }
    }
    private FreeRampHostShape(){}
}
