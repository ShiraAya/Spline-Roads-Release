package com.sora.splineroads.graph;

import com.sora.splineroads.legacy22.RoadGeometry.Mesh;
import com.sora.splineroads.legacy22.RoadGeometry.V;
import com.sora.splineroads.legacy22.RoadStructures;
import com.sora.splineroads.legacy22.RoadGeometry.Settings;
import com.sora.splineroads.legacy22.RoadProfile;
import com.sora.splineroads.legacy22.RoadLanes;
import com.sora.splineroads.legacy22.RoadTransitions;
import java.util.*;

/** Adjacent carriageways share one divider width and center at their common cut. */
public final class MedianTransitions {
    private record Divider(double center,double width,CrossSection.Kind kind,double height){}
    private static boolean motor(CrossSection.Band band){
        return band.kind()==CrossSection.Kind.MOTOR||band.kind()==CrossSection.Kind.BUS;
    }
    private static Divider divider(CrossSection profile){
        var bands=profile.bands();int previous=-1;
        double x=-profile.width()/2,end=0;
        for(int i=0;i<bands.size();i++){
            var b=bands.get(i);
            if(motor(b)){
                if(previous>=0&&bands.get(previous).direction()!=b.direction()){
                    if(previous+1==i)return new Divider(x,0,null,0);
                    if(previous+2==i&&JunctionMarkings.divider(bands,i-1))
                        return new Divider((end+x)/2,x-end,bands.get(i-1).kind(),bands.get(i-1).height());
                    return null;
                }
                previous=i;end=x+b.width();
            }
            x+=b.width();
        }
        return null;
    }
    static Settings settings(CrossSection profile,Settings settings,RoadLanes.Counts counts){
        var divider=divider(profile);
        if(!counts.twoWay()||divider==null)return settings;
        var type=RoadProfile.catalog(settings).type();
        if(type!=RoadProfile.Type.ORDINARY&&type!=RoadProfile.Type.HIGHWAY)return settings;
        var median=divider.kind==CrossSection.Kind.PLANTING?RoadProfile.Median.GREEN:
            divider.kind!=null?RoadProfile.Median.RAIL:RoadProfile.Median.DOUBLE_YELLOW;
        var lanes=LaneTapers.lanes(profile);
        double left=Double.POSITIVE_INFINITY,right=Double.NEGATIVE_INFINITY;
        var dividers=new ArrayList<Double>();
        for(int i=0;i<lanes.size();i++){
            var lane=lanes.get(i);double lo=lane.center()-lane.width()/2,hi=lane.center()+lane.width()/2;
            left=Math.min(left,lo);right=Math.max(right,hi);
            if(i>0&&lanes.get(i-1).flow()==lane.flow())dividers.add(lo);
        }
        var layout=RoadProfile.layout(settings,profile.width());
        if(layout.catalog().median()==median&&Math.abs(layout.median()-divider.width)<.0001
            &&Math.abs(layout.medianCenter()-divider.center)<.0001&&Math.abs(layout.motorMin()-left)<.0001&&Math.abs(layout.motorMax()-right)<.0001)return settings;
        var style=RoadLanes.carrier(type,counts,median);
        var port=new RoadTransitions.Port(left,right,divider.width,dividers,0,0,divider.center);
        return new Settings(settings.mode(),style,profile.width(),settings.thickness(),settings.tension(),settings.arcDegrees())
                .options(settings.options().lanes(counts).ends(settings.options().ends().port(port)));
    }
    private static double mapped(RoadRibbon.Station row,double offset){
        return row.widening()==null?offset*row.widthScale():row.widening().offset(offset);
    }
    /** An inserted outer lane can change nominal offsets without moving the existing divider. */
    public static RoadRibbon join(RoadRibbon path,CrossSection profile,boolean first,CrossSection other,boolean reverse,RoadRibbon.Station otherEnd){
        var here=divider(profile);var there=divider(other);
        if(here!=null&&there!=null&&here.kind==there.kind&&Math.abs(here.height-there.height)<1e-7){
            var end=path.stations().get(first?0:path.stations().size()-1);
            double a=mapped(end,here.center-here.width/2),b=mapped(end,here.center+here.width/2);
            double c=mapped(otherEnd,there.center-there.width/2),d=mapped(otherEnd,there.center+there.width/2);
            if(reverse){double old=c;c=-d;d=-old;}
            if(Math.abs(a-c)<1e-7&&Math.abs(b-d)<1e-7)return path;
        }
        return join(path,profile,first,other,reverse);
    }
    public static RoadRibbon join(RoadRibbon path,CrossSection profile,boolean first,CrossSection other,boolean reverse){
        var here=divider(profile);var there=divider(other);
        if(here==null||there==null)return path;
        double width=Math.min(here.width,there.width);
        double center=(here.center+(reverse?-there.center:there.center))*.5;
        if(here.kind!=there.kind&&here.width>0&&there.width>0)width=Math.min(width,.6);
        double change=width-here.width,shift=center-here.center;
        if(Math.abs(change)+Math.abs(shift)<1e-7)return path;
        double lo=path.stations().get(0).length(),hi=path.length();
        double reach=Math.min((hi-lo)*.49,Math.max(6,Math.abs(change)*4));
        if(reach<.05)return path;
        var distances=new TreeSet<Double>();
        for(var row:path.stations())distances.add(row.length());
        for(double d=0;d<reach;d+=1)distances.add(first?lo+d:hi-d);
        distances.add(first?lo+reach:hi-reach);
        var rows=new ArrayList<RoadRibbon.Station>();
        // A painted divider has no physical band. Its two center lines move together if the mate is offset.
        double half=Math.max(.001,here.width/2);
        for(double d:distances){
            var row=path.station(d);double t=Math.max(0,1-(first?d-lo:hi-d)/reach);
            if(t==0&&row.widening()!=null){rows.add(row);continue;}
            double w=t*t*(3-2*t);
            var shape=new RoadRibbon.Widening(here.center-half,here.center+half,change*w,shift*w);
            rows.add(new RoadRibbon.Station(row.center(),row.rightX(),row.rightZ(),d,row.widthScale(),shape,row.crossGrade()));
        }
        return new RoadRibbon(rows,path.cycleSpans(),path.curbRamps(),path.branchSideAtStart(),path.branchSideAtEnd(),path.plainPavement(),path.crossingPaintGaps());
    }
    /** Native links keep their authored pavement edges. Only their internal divider and
     * lane boundaries taper to the shared nose, before returning to the target section. */
    static RoadRibbon nativeLink(RoadRibbon path,CrossSection profile,boolean first,CrossSection host,boolean raised){
        var own=divider(profile);var mate=divider(host);
        if(own==null||mate==null||own.width<=0)return path;
        var kind=own.kind;
        if(raised&&(kind==CrossSection.Kind.PLANTING&&profile.medianConversion().green||kind==null&&profile.medianConversion().yellow))
            kind=CrossSection.Kind.BARRIER;
        double width=Math.min(own.width,mate.width);
        if(kind!=mate.kind&&width>0)width=Math.min(width,.6);
        if(Math.abs(width-own.width)<1e-7)return path;
        double start=path.stations().get(0).length(),end=path.length();
        double reach=Math.min((end-start)*.49,Math.max(6,(own.width-width)*4));
        if(reach<.05)return path;
        var distances=new TreeSet<Double>();for(var row:path.stations())distances.add(row.length());
        for(double d=0;d<reach;d+=1)distances.add(first?start+d:end-d);
        distances.add(first?start+reach:end-reach);
        double left=own.center-own.width/2,right=own.center+own.width/2,half=profile.width()/2;
        var rows=new ArrayList<RoadRibbon.Station>();
        for(double d:distances){
            var row=path.station(d);double f=Math.max(0,1-(first?d-start:end-d)/reach);f=f*f*(3-2*f);
            double now=own.width+(width-own.width)*f;
            var mapped=List.of(new RoadRibbon.Lateral(-half,-half),new RoadRibbon.Lateral(left,own.center-now/2),
                    new RoadRibbon.Lateral(right,own.center+now/2),new RoadRibbon.Lateral(half,half));
            var widening=new RoadRibbon.Widening(left,right,0,0,1,mapped);
            rows.add(new RoadRibbon.Station(row.center(),row.rightX(),row.rightZ(),d,row.widthScale(),widening,row.crossGrade()));
        }
        return new RoadRibbon(rows,path.cycleSpans(),path.curbRamps(),path.branchSideAtStart(),path.branchSideAtEnd(),path.plainPavement(),path.crossingPaintGaps());
    }
    /** A different divider is still a connected divider; its approach must taper, not be removed early. */
    static boolean nativeDivider(CrossSection host,CrossSection target,CrossSection.Band band){
        if(divider(host)==null||divider(target)==null)return false;
        return JunctionMarkings.divider(host.bands(),host.bands().indexOf(band));
    }
    static double furnishingScale(RoadRibbon.Station row,double offset){
        var w=row.widening();
        if(w==null)return 1;
        if(!w.lateral().isEmpty()){
            for(int i=1;i<w.lateral().size();i++){
                var a=w.lateral().get(i-1);var b=w.lateral().get(i);
                if(offset<a.from()-1e-7||offset>b.from()+1e-7)continue;
                return Math.max(0,(b.to()-a.to())/(b.from()-a.from()));
            }
            return 1;
        }
        if(w.extra()>=0||offset<w.left()-1e-6||offset>w.right()+1e-6)return 1;
        return Math.max(0,1+w.extra()/(w.right()-w.left()));
    }
    /** The stored access road already contains the old planner's full width, handedness and median hold.
     * Bake the divider from that exact layout so it follows the painted borders along the bend. */
    static RoadForm access(RoadForm form,Mesh path,Mesh drivingPath,CrossSection host,CrossSection target,boolean targetFirst,boolean below){
        var source=divider(host);var destination=divider(target);
        if(source==null||destination==null)return form;
        var mouth=(targetFirst?path.first():path.last()).center();
        boolean mouthAtStart=mouth.distance(drivingPath.first().center())<.01;
        var endKind=destination.kind;
        if(!below&&(endKind==CrossSection.Kind.PLANTING&&target.medianConversion().green||
                endKind==null&&target.medianConversion().yellow))endKind=CrossSection.Kind.BARRIER;
        var furniture=new ArrayList<RoadStructures.Part>();
        var beds=new ArrayList<List<RoadStructures.Part>>();
        var settings=drivingPath.settings();
        double length=drivingPath.length(),span=RoadTransitions.span(settings,length);
        for(double d=0;d<length-1e-7;d+=1){
            double to=Math.min(d+1,length),mid=(d+to)/2;
            double sourceWeight=RoadTransitions.endWeight(settings,mouthAtStart?mid:length-mid,length,mouthAtStart,span);
            var a=RoadStructures.sample(drivingPath,d);var b=RoadStructures.sample(drivingPath,to);
            var at=RoadProfile.layout(drivingPath,a);var bt=RoadProfile.layout(drivingPath,b);
            double wa=at.median(),wb=bt.median(),w=Math.min(wa,wb);
            double y=source.height*sourceWeight+destination.height*(1-sourceWeight);
            var first=a.at(at.medianCenter(),0).add(new V(0,y,0));var last=b.at(bt.medianCenter(),0).add(new V(0,y,0));
            double green=weight(source.kind,endKind,CrossSection.Kind.PLANTING,sourceWeight);
            double rail=weight(source.kind,endKind,CrossSection.Kind.BARRIER,sourceWeight);
            double paved=weight(source.kind,endKind,CrossSection.Kind.MEDIAN,sourceWeight);
            if(w>.5&&green>.12){
                double sa=RoadTransitions.endWeight(settings,mouthAtStart?d:length-d,length,mouthAtStart,span);
                double sb=RoadTransitions.endWeight(settings,mouthAtStart?to:length-to,length,mouthAtStart,span);
                var start=a.at(at.medianCenter(),0).add(new V(0,source.height*sa+destination.height*(1-sa),0));
                var end=b.at(bt.medianCenter(),0).add(new V(0,source.height*sb+destination.height*(1-sb),0));
                beds.add(RoadStructures.planting(start,end,a.left(),b.left(),wa,wb,weight(source.kind,endKind,CrossSection.Kind.PLANTING,sa),
                    weight(source.kind,endKind,CrossSection.Kind.PLANTING,sb),0));
            }else beds.add(List.of());
            if(paved>.02&&w>.12){
                // Grow the paved nose while the previous planting or railing narrows.
                wa*=paved;wb*=paved;
                int pieces=Math.max(1,(int)Math.ceil(Math.max(wa,wb)/8));
                for(int tile=0;tile<pieces;tile++){
                    double offset=(tile+.5)/pieces-.5;
                    double height=Math.max(.015,y);
                    var base=new V(0,-y,0);
                    furniture.add(new RoadStructures.Part(first.add(a.left().mul(offset*wa)).add(base),last.add(b.left().mul(offset*wb)).add(base),
                        Math.max(wa,wb)/pieces,height,false,RoadStructures.Material.CONCRETE,a.left().mul(wa/(2*pieces)),b.left().mul(wb/(2*pieces))));
                }
            }
            if(rail>.05&&green<=.12&&(w>.25||destination.width==0&&endKind==CrossSection.Kind.BARRIER))
                RoadStructures.barrier(furniture,first,last,target.roadClass()==CrossSection.RoadClass.HIGHWAY,!below&&first.y()>mouth.y()+1,d);
        }
        boolean joinsStart=(mouthAtStart?source.kind:endKind)==CrossSection.Kind.PLANTING;
        boolean joinsEnd=(mouthAtStart?endKind:source.kind)==CrossSection.Kind.PLANTING;
        for(int i=0;i<beds.size();i++){
            boolean head=i==0?!joinsStart:beds.get(i-1).isEmpty();
            boolean tail=i+1==beds.size()?!joinsEnd:beds.get(i+1).isEmpty();
            PlanterEnd.add(furniture,beds.get(i),head,tail);
        }
        var rows=new ArrayList<RoadForm.Row>();
        boolean reversed=path.first().center().distance(drivingPath.last().center())<.01;
        for(int i=0;i<form.rows().size();i++){
            var row=form.rows().get(i);var sample=drivingPath.samples().get(reversed?form.rows().size()-1-i:i);
            var layout=RoadProfile.layout(drivingPath,sample);double actual=layout.median();
            double scale=(row.width()-actual)/(target.width()-destination.width);
            double extra=actual-destination.width*scale,half=Math.max(.001,destination.width/2);
            double shift=(reversed?-1:1)*layout.medianCenter()-scale*destination.center;
            var w=new RoadRibbon.Widening(destination.center-half,destination.center+half,extra);
            rows.add(new RoadForm.Row(row.center(),row.rightX(),row.rightZ(),row.width(),w,shift));
        }
        var faces=new ArrayList<>(form.faces());var origin=path.first().center();
        for(var part:furniture){
            for(var face:part.faces()){
                var layer=switch(face.texture()){
                    case SOIL->RoadForm.Layer.SOIL;
                    case LEAVES->RoadForm.Layer.LEAVES;
                    case METAL->RoadForm.Layer.METAL;
                    default->RoadForm.Layer.WALL;
                };
                double depth=part.top().containsAll(face.points())?part.height():0;
                var points=face.points();
                for(int i=2;i<points.size();i++)faces.add(new RoadForm.Face(ClassicRoads.point(points.get(0).sub(origin)),
                    ClassicRoads.point(points.get(i-1).sub(origin)),ClassicRoads.point(points.get(i).sub(origin)),face.color(),layer,depth));
            }
        }
        return new RoadForm(form.group(),form.kind(),rows,faces,form.islandAnchor(),form.medianGaps(),form.priorRules());
    }
    private static double weight(CrossSection.Kind source,CrossSection.Kind target,CrossSection.Kind type,double sourceWeight){
        return (source==type?sourceWeight:0)+(target==type?1-sourceWeight:0);
    }
    private MedianTransitions(){}
}
