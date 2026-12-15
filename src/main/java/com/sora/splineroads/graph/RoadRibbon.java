package com.sora.splineroads.graph;

import java.util.ArrayList;
import java.util.List;

/** The same stations feed the draft, the committed surface and the terrain footprint. */
public record RoadRibbon(List<Station> stations,List<CycleUnderpass.Span> cycleSpans,List<CurbRamp> curbRamps,int branchSideAtStart,int branchSideAtEnd,List<Pavement> plainPavement,List<Pavement> crossingPaintGaps) {
    public RoadRibbon(List<Station> stations,List<CycleUnderpass.Span> spans,List<CurbRamp> ramps,int start,int end,List<Pavement> plain){
        this(stations,spans,ramps,start,end,plain,List.of());
    }
    public record Pavement(double from,double to,double left,double right){}
    public RoadRibbon(List<Station> stations,List<CycleUnderpass.Span> spans,List<CurbRamp> ramps,int start,int end){
        this(stations,spans,ramps,start,end,List.of());
    }
    public boolean plainBusPavement(double from,double to,double lateral){
        for(var p:plainPavement)if(from<=p.to()&&to>=p.from()&&lateral>=p.left()&&lateral<=p.right())return true;
        return false;
    }
    public RoadRibbon withPlainBusPavement(CrossSection profile,double from,double to,java.util.function.DoublePredicate include){
        if(from>=length()||to<=stations.get(0).length()||to<=from)return this;
        var ranges=new ArrayList<>(plainPavement);
        double x=-profile.width()/2;
        for(var band:profile.bands()){
            if(band.kind()==CrossSection.Kind.BUS&&include.test(x+band.width()/2))ranges.add(new Pavement(from,to,x,x+band.width()));
            x+=band.width();
        }
        if(ranges.size()==plainPavement.size())return this;
        var samples=new java.util.TreeMap<Double,Station>();
        for(var s:stations)samples.put(s.length(),s);
        for(double cut:new double[]{from,to})if(cut>stations.get(0).length()&&cut<length())samples.put(cut,station(cut));
        return new RoadRibbon(List.copyOf(samples.values()),cycleSpans,curbRamps,branchSideAtStart,branchSideAtEnd,ranges,crossingPaintGaps);
    }
    public RoadRibbon(List<Station> stations,List<CycleUnderpass.Span> cycleSpans,List<CurbRamp> curbRamps){this(stations,cycleSpans,curbRamps,0,0);}
    public RoadRibbon withBranchSides(int start,int end){
        return start==branchSideAtStart&&end==branchSideAtEnd?this:new RoadRibbon(stations,cycleSpans,curbRamps,start,end,plainPavement,crossingPaintGaps);
    }
    public RoadRibbon(List<Station> stations,List<CycleUnderpass.Span> cycleSpans){this(stations,cycleSpans,List.of());}
    public record CurbRamp(double lateralMin,double lateralMax,double from,double to,double drop,boolean divider){
        public CurbRamp(double lateralMin,double lateralMax,double from,double to,double drop){this(lateralMin,lateralMax,from,to,drop,false);}
        double offset(double meter,double lateral){
            if(lateral<lateralMin||lateral>lateralMax)return 0;
            double outside=Math.max(from-meter,meter-to);
            return -drop*Math.max(0,1-Math.max(0,outside)/1.5);
        }
    }
    public RoadRibbon withCrossing(RoadGraph.Segment road,boolean starts,double cut){
        return withCrossing(road,starts,cut,lateral->true);
    }
    public RoadRibbon withCrossing(RoadGraph.Segment road,boolean starts,double cut,java.util.function.DoublePredicate crosses){
        double limit=JunctionMarkings.crossingEnd(road,starts,cut);
        if(limit<=cut)return this;
        double begin=JunctionMarkings.passageStart(cut,limit);
        double from=starts?begin:road.ribbon().length()-limit,end=starts?limit:road.ribbon().length()-begin;
        if(end>length()||from<stations.get(0).length())return this;
        return withCrossingRange(road.edge().profile(),from,end,crosses);
    }
    public RoadRibbon withCrossingRange(CrossSection profile,double from,double end,java.util.function.DoublePredicate crosses){
        return withCrossingRange(profile,from,end,crosses,false);
    }
    public RoadRibbon withSidewalkLanding(CrossSection profile,double at,int side){
        double x=-profile.width()/2;
        for(var band:profile.bands()){
            double low=x,high=x+band.width();x=high;
            if(band.kind()==CrossSection.Kind.WALK&&(low+high)*side>0)
                return withCrossingRange(profile,at,at,v->v>low&&v<high,false);
        }
        return this;
    }
    public RoadRibbon withRailOpening(CrossSection profile,double from,double end){
        return withCrossingRange(profile,from,end,x->true,true);
    }
    public RoadRibbon withDividerOpening(CrossSection profile,double from,double end,String id){
        double x=-profile.width()/2;
        for(var band:profile.bands()){
            double low=x,high=x+band.width();x=high;
            if(band.id().equals(id))return withCrossingRange(profile,from,end,v->v>low&&v<high,true);
        }
        return this;
    }
    private RoadRibbon withCrossingRange(CrossSection profile,double from,double end,java.util.function.DoublePredicate crosses,boolean railway){
        if(end+1.5<=stations.get(0).length()||from-1.5>=length())return this;
        var ramps=new ArrayList<>(curbRamps);
        var gaps=new ArrayList<>(crossingPaintGaps);
        double x=-profile.width()/2;
        for(int i=0;i<profile.bands().size();i++){
            var band=profile.bands().get(i);
            if(crosses.test(x+band.width()/2)){
                if(!railway&&end>from){
                    if(!gaps.isEmpty()){
                        var prev=gaps.get(gaps.size()-1);
                        if(prev.from()==from&&prev.to()==end&&Math.abs(prev.right()-x)<1e-8)
                            gaps.set(gaps.size()-1,new Pavement(from,end,prev.left(),x+band.width()));
                        else gaps.add(new Pavement(from,end,x,x+band.width()));
                    }else gaps.add(new Pavement(from,end,x,x+band.width()));
                }
                if(railway)ramps.add(new CurbRamp(x,x+band.width(),from,end,band.height(),true));
                else if(band.raisedPaving()&&band.height()>0)ramps.add(new CurbRamp(x,x+band.width(),from,end,band.height()));
                if(!railway&&JunctionMarkings.divider(profile.bands(),i))
                    ramps.add(new CurbRamp(x,x+band.width(),from,end,band.height(),true));
            }
            x+=band.width();
        }
        if(profile.medianConversion().yellow)
            for(var line:RoadPaint.lines(profile))if(RoadPaint.convertsYellow(profile,line)&&crosses.test(line.x()))
                ramps.add(new CurbRamp(line.x()-.32,line.x()+.32,from,end,0,true));
        if(ramps.size()==curbRamps.size()&&gaps.equals(crossingPaintGaps))return this;
        var samples=new java.util.TreeMap<Double,Station>();
        for(var st:stations)samples.put(st.length(),st);
        for(double at:new double[]{from-1.5,from,end,end+1.5})
            if(at>stations.get(0).length()&&at<length())samples.put(at,station(at));
        return new RoadRibbon(List.copyOf(samples.values()),cycleSpans,ramps,branchSideAtStart,branchSideAtEnd,plainPavement,List.copyOf(gaps));
    }
    public boolean asphaltSurface(CrossSection.Band band,double meter,double lateral){
        return band.kind()==CrossSection.Kind.BUS&&band.material().equals("splineroads:road/bus_asphalt")||dividerOpening(meter,lateral,0);
    }
    public String surfaceMaterial(CrossSection.Band band,double meter,double lateral){
        return asphaltSurface(band,meter,lateral)?"splineroads:road/asphalt":band.material();
    }
    public boolean dividerOpening(double meter,double lateral,double margin){
        for(var ramp:curbRamps)if(ramp.divider&&lateral>=ramp.lateralMin-1e-7&&lateral<=ramp.lateralMax+1e-7
                &&meter>=ramp.from-margin-1e-7&&meter<=ramp.to+margin+1e-7)return true;
        return false;
    }
    public RoadRibbon(List<Station> stations){this(stations,List.of());}
    public Station band(Station s,double lateral){
        double dy=CycleUnderpass.offset(cycleSpans,s.length(),lateral);
        double lower=0,upper=0;for(var ramp:curbRamps){
            double offset=ramp.offset(s.length(),lateral);lower=Math.min(lower,offset);upper=Math.max(upper,offset);
        }
        dy+=lower+upper;
        return dy==0?s:new Station(RoadFixtures.offset(s.center(),0,dy,0),s.rightX(),s.rightZ(),s.length(),s.widthScale(),s.widening(),s.crossGrade());
    }
    /** A lateral control point in metres, before and after widening. */
    public record Lateral(double from,double to) {}
    /** A toll approach can preserve each separator and outer path while widening its motor groups. */
    public record Widening(double left,double right,double extra,double shift,double scale,List<Lateral> lateral) {
        public Widening(double left,double right,double extra,double shift,double scale){this(left,right,extra,shift,scale,List.of());}
        public Widening(double left,double right,double extra,double shift){this(left,right,extra,shift,1);}
        public Widening(double left,double right,double extra){this(left,right,extra,0);}
        public Widening{lateral=List.copyOf(lateral);}
        double offset(double at) {
            if(!lateral.isEmpty()){
                var first=lateral.get(0);if(at<=first.from())return at+first.to()-first.from();
                for(int i=1;i<lateral.size();i++){
                    var b=lateral.get(i);if(at>b.from())continue;
                    var a=lateral.get(i-1);double fraction=(at-a.from())/(b.from()-a.from());
                    return a.to()+(b.to()-a.to())*fraction;
                }
                var last=lateral.get(lateral.size()-1);return at+last.to()-last.from();
            }
            double fraction=Math.max(0,Math.min(1,(at-left)/(right-left)));
            return at*scale+extra*(fraction-.5)+shift;
        }
        Widening mix(Widening other,double fraction){
            if(lateral.isEmpty()&&other.lateral.isEmpty())
                return new Widening(left,right,extra+(other.extra-extra)*fraction,shift+(other.shift-shift)*fraction,scale+(other.scale-scale)*fraction);
            var knots=new java.util.TreeSet<Double>();
            if(lateral.isEmpty()){knots.add(left);knots.add(right);}else lateral.forEach(v->knots.add(v.from()));
            if(other.lateral.isEmpty()){knots.add(other.left);knots.add(other.right);}else other.lateral.forEach(v->knots.add(v.from()));
            var mapped=new ArrayList<Lateral>(knots.size());
            for(double at:knots)mapped.add(new Lateral(at,offset(at)+(other.offset(at)-offset(at))*fraction));
            return new Widening(left,right,extra+(other.extra-extra)*fraction,0,1,mapped);
        }
    }
    public record Station(Point3 center, double rightX, double rightZ, double length,double widthScale,Widening widening,double crossGrade) {
        public Station(Point3 center,double rightX,double rightZ,double length,double widthScale,Widening widening){this(center,rightX,rightZ,length,widthScale,widening,0);}
        public Station(Point3 center,double rightX,double rightZ,double length,double widthScale){this(center,rightX,rightZ,length,widthScale,null);}
        public Station(Point3 center,double rightX,double rightZ,double length){this(center,rightX,rightZ,length,1);}
        public Point3 at(double offset) {
            double lateral=widening==null?offset*widthScale:widening.offset(offset);
            return new Point3(center.x()+rightX*lateral,center.y()+lateral*crossGrade,center.z()+rightZ*lateral);
        }
    }
    public RoadRibbon {
        plainPavement=List.copyOf(plainPavement);stations = List.copyOf(stations);cycleSpans=List.copyOf(cycleSpans);curbRamps=List.copyOf(curbRamps);
        if (stations.size() < 2) throw new IllegalArgumentException("路段缺少有效里程");
    }

    public double length(){return stations.get(stations.size()-1).length();}
    public Station station(double meters){
        if(meters<=stations.get(0).length())return stations.get(0);if(meters>=length())return stations.get(stations.size()-1);
        int lo=0,hi=stations.size()-1;while(hi-lo>1){int mid=(lo+hi)/2;if(stations.get(mid).length()<meters)lo=mid;else hi=mid;}
        var a=stations.get(lo);var b=stations.get(hi);double f=(meters-a.length())/(b.length()-a.length());
        double nx=a.rightX()+(b.rightX()-a.rightX())*f,nz=a.rightZ()+(b.rightZ()-a.rightZ())*f,len=Math.hypot(nx,nz);
        // A miter frame deliberately has length greater than one. Interpolate the deck
        // edges linearly so dashed paint and intermediate lighting vertices stay on them.
        if(Math.abs(a.rightX()*a.rightX()+a.rightZ()*a.rightZ()-1)>1e-8
                ||Math.abs(b.rightX()*b.rightX()+b.rightZ()*b.rightZ()-1)>1e-8)len=1;
        var wa=a.widening();var wb=b.widening();
        var widening=wa==null||wb==null?null:wa.mix(wb,f);
        return new Station(a.center().mix(b.center(),f),len>1e-9?nx/len:a.rightX(),len>1e-9?nz/len:a.rightZ(),meters,a.widthScale()+(b.widthScale()-a.widthScale())*f,widening,a.crossGrade()+(b.crossGrade()-a.crossGrade())*f);
    }
    public RoadRibbon trim(double begin,double end){
        if(begin<=0&&end>=length())return this;
        if(end<=begin)throw new IllegalArgumentException("路口接入区占满整段道路");
        var result=new ArrayList<Station>();result.add(station(begin));
        for(var s:stations)if(s.length()>begin+1e-7&&s.length()<end-1e-7)result.add(s);
        result.add(station(end));return new RoadRibbon(result,cycleSpans,curbRamps,branchSideAtStart,branchSideAtEnd,plainPavement,crossingPaintGaps);
    }
    public static RoadRibbon of(RoadCurve curve) {
        return of(curve,false,false);
    }
    public static RoadRibbon of(RoadCurve curve,boolean startCut,boolean endCut){
        var sampled=fromPoints(curve.samples(.025));
        return sampled.withEndpointFrames(curve,startCut,endCut);
    }
    RoadRibbon withEndpointFrames(RoadCurve curve,boolean startCut,boolean endCut){
        if(!startCut&&!endCut)return this;
        var stations=new ArrayList<>(stations());
        // Both fragments of a cubic use its tangent at the cut, independent of their sample spacing.
        for(int end=0;end<=1;end++){
            if(end==0?!startCut:!endCut)continue;
            int index=end==0?0:stations.size()-1;
            var direction=curve.tangent(end);double length=Math.hypot(direction.x(),direction.z());
            if(length>1e-9){
                var s=stations.get(index);
                stations.set(index,new Station(s.center(),-direction.z()/length,direction.x()/length,s.length()));
            }
        }
        return new RoadRibbon(stations);
    }

    public static RoadRibbon fromPoints(List<Point3> points) {
        return fromPoints(points,false);
    }

    static RoadRibbon fromMeasuredPoints(List<Point3> points) {
        return fromPoints(points,true);
    }

    private static RoadRibbon fromPoints(List<Point3> points,boolean measured) {
        var stations = new ArrayList<Station>(points.size());
        double distance = 0;
        for (int i = 0; i < points.size(); i++) {
            Point3 here = points.get(i);
            Point3 before = points.get(Math.max(0, i - 1));
            Point3 after = points.get(Math.min(points.size() - 1, i + 1));
            if (i > 0) distance += before.distance(here);
            double dx = after.x() - before.x();
            double dz = after.z() - before.z();
            if(measured&&i>0&&i+1<points.size()){
                // A construction cut can leave centimeters on one side of an authored knot.
                // Estimate its derivative in meters so the long chord cannot rotate the edge across the short one.
                double ax=here.x()-before.x(),az=here.z()-before.z(),bx=after.x()-here.x(),bz=after.z()-here.z();
                double a=Math.hypot(ax,az),b=Math.hypot(bx,bz);
                if(a<1e-9||b<1e-9)throw new IllegalArgumentException("道路切线退化，无法定义左右侧");
                dx=(b/a)*ax+(a/b)*bx;
                dz=(b/a)*az+(a/b)*bz;
            }
            double horizontal = Math.hypot(dx, dz);
            if (horizontal < 1e-9) throw new IllegalArgumentException("道路切线退化，无法定义左右侧");
            stations.add(new Station(here, -dz / horizontal, dx / horizontal, distance));
        }
        return new RoadRibbon(stations);
    }
}
