package com.sora.splineroads.graph;

import java.util.*;

/** A ground carriageway keeps every original motor band while its central
 * separator opens enough room for the ramp's selected lane. */
final class DiamondCarriageways {
    private static final double FADE=32;
    private record Window(double from,double to) {
        double weight(double at){return smooth((at-from+FADE)/FADE)*smooth((to+FADE-at)/FADE);}
    }
    private record Section(CrossSection profile,double low,double high,double inserted){
        double original(double x){
            if(inserted==0)return x;
            return x<=low?x+inserted/2:x>=high?x-inserted/2:low+inserted/2;
        }
        double side(double x){return 2*Math.max(0,Math.min(1,(x-low)/(high-low)))-1;}
    }
    static List<RoadGraph.Segment> prepare(List<RoadGraph.Segment> source,UUID upperId,UUID lowerId,
            double first,double last,double preferredRun,UUID group){
        var high=DiamondLayout.alignment(source,upperId);var low=DiamondLayout.alignment(source,lowerId);
        var windows=new ArrayList<Window>();
        for(int end:new int[]{-1,1}){
            double landing=end<0?first:last;var row=low.path().station(landing);double at=Gantries.project(high.path(),row.center());
            var top=high.path().station(at);boolean same=RampMouths.dot(RampMouths.tangent(row),RampMouths.tangent(top))>=0;
            double sign=end*(same?1:-1),available=sign<0?at-4:high.path().length()-at-4;
            double run=Math.min(available,Math.max(TrafficSignals.slowPath(high.profileAt(at))?300:preferredRun,Math.abs(top.center().y()-row.center().y())*18));
            double far=Gantries.project(low.path(),high.path().station(at+sign*run).center());
            windows.add(new Window(Math.min(landing,far),Math.max(landing,far)));
        }
        var result=new ArrayList<RoadGraph.Segment>();
        for(var road:source){
            if(!road.edge().alignment().equals(lowerId)){result.add(road);continue;}
            double offset=low.offsets().get(low.pieces().indexOf(road));var raw=road.ribbon();
            if(windows.stream().noneMatch(w->offset+raw.length()>w.from()-FADE&&offset<w.to()+FADE)){result.add(road);continue;}
            if(road.edge().form()!=null)throw new IllegalArgumentException("菱形匝道范围已有接入设施，请调整范围，保留已有道路通道");
            var section=section(road.edge().profile());var profile=section.profile();
            var ticks=new TreeSet<Double>();for(var row:raw.stations())addTick(ticks,row.length());
            for(double d=2;d<raw.length();d+=2)addTick(ticks,d);
            for(var w:windows)for(double d:new double[]{w.from()-FADE,w.from(),w.to(),w.to()+FADE})if(d>offset&&d<offset+raw.length())addTick(ticks,d-offset);
            var rows=new ArrayList<RoadRibbon.Station>();boolean changed=section.inserted()>0;
            for(double d:ticks){
                var row=raw.station(d);double meter=offset+d;
                double factor=windows.stream().mapToDouble(w->w.weight(meter)).max().orElse(0);
                factor*=smooth(meter/FADE)*smooth((low.path().length()-meter)/FADE);
                var upperAt=high.path().station(Gantries.project(high.path(),row.center()));
                var upperProfile=high.profileAt(upperAt.length());
                double left=required(row,section,upperAt,upperProfile,-1),right=required(row,section,upperAt,upperProfile,1);
                changed|=factor*Math.max(left,right)>1e-7;
                var values=new ArrayList<RoadRibbon.Lateral>();double x=-profile.width()/2;
                for(int i=0;i<=profile.bands().size();i++){
                    double original=section.original(x);var at=row.at(original).sub(row.center());
                    double width=row.rightX()*row.rightX()+row.rightZ()*row.rightZ();
                    double base=(at.x()*row.rightX()+at.z()*row.rightZ())/width;
                    double side=section.side(x),shift=factor*side*(side<0?left:right);
                    values.add(new RoadRibbon.Lateral(x,base+shift));
                    if(i<profile.bands().size())x+=profile.bands().get(i).width();
                }
                var map=new RoadRibbon.Widening(-profile.width()/2,profile.width()/2,0,0,1,values);
                double physical=values.get(values.size()-1).to()-values.get(0).to();
                rows.add(new RoadRibbon.Station(row.center(),row.rightX(),row.rightZ(),d,physical/profile.width(),map,row.crossGrade()));
            }
            if(!changed){result.add(road);continue;}
            var path=new RoadRibbon(rows,raw.cycleSpans(),raw.curbRamps(),raw.branchSideAtStart(),raw.branchSideAtEnd(),raw.plainPavement(),raw.crossingPaintGaps());
            var shaped=new RoadGraph.Segment(road.start(),road.end(),road.edge().withProfile(profile));
            result.add(new RoadGraph.Segment(road.start(),road.end(),shaped.edge().withForm(surface(shaped,path,group,Map.of(),RoadPaint.strips(shaped,path,path)))));
        }
        return List.copyOf(result);
    }
    private static double required(RoadRibbon.Station row,Section section,RoadRibbon.Station upper,CrossSection upperProfile,int side){
        var outer=LaneTapers.lanes(section.profile()).stream().max(Comparator.comparingDouble(l->side*l.center())).orElseThrow();
        var selected=DiamondLayout.landingLane(section.profile(),outer.flow());
        var axis=new Point3(row.rightX()*side,0,row.rightZ()*side);double norm=Math.hypot(axis.x(),axis.z());axis=axis.mul(1/norm);
        double edge=Math.max(RampMouths.dot(upper.at(-upperProfile.width()/2).sub(row.center()),axis),
                RampMouths.dot(upper.at(upperProfile.width()/2).sub(row.center()),axis));
        double center=RampMouths.dot(row.at(section.original(selected.center())).sub(row.center()),axis);
        // Preserve a full selected motor band outside the upper deck; the ramp
        // collapses only its own paved shoulders before descending here.
        return Math.max(0,edge+1+selected.width()/2-center)/norm;
    }
    private static Section section(CrossSection original){
        var lanes=LaneTapers.lanes(original);var left=lanes.stream().filter(l->l.center()<0).max(Comparator.comparingDouble(LaneTapers.Lane::center)).orElseThrow();
        var right=lanes.stream().filter(l->l.center()>0).min(Comparator.comparingDouble(LaneTapers.Lane::center)).orElseThrow();
        double low=left.center()+left.width()/2,high=right.center()-right.width()/2;
        if(high-low>.001)return new Section(original,low,high,0);
        // A painted centre has no width to expand. Add a real separator band,
        // collapsed at the untouched ends, instead of stretching either lane.
        double inserted=.1,at=-original.width()/2;var bands=new ArrayList<CrossSection.Band>();boolean added=false;
        for(var band:original.bands()){
            if(!added&&at>=low-1e-7){bands.add(new CrossSection.Band("sr_diamond_separator",CrossSection.Kind.MEDIAN,CrossSection.Flow.NONE,inserted,0,"minecraft:stone"));added=true;}
            bands.add(band);at+=band.width();
        }
        if(!added)throw new IllegalArgumentException("下层中央分隔位置不明确，请选择双向道路");
        var profile=new CrossSection(original.id(),original.version(),bands,original.dashedCenter(),original.markings(),original.roadClass(),original.medianConversion(),original.lighting(),original.bridge(),original.speedLimit(),original.roadName());
        return new Section(profile,low-inserted/2,low+inserted/2,inserted);
    }
    static RoadForm surface(RoadGraph.Segment road,RoadRibbon path,UUID group,Map<Integer,List<RoadEnvelope.Deck>> masks,List<RoadPaint.Strip> stripes){
        var origin=road.start().position();var faces=new ArrayList<RoadForm.Face>();
        for(var q:new JunctionFaces(path,road.edge().profile(),stripes,masks,List.of()).quads()){
            var layer=q.layer()==JunctionFaces.Layer.PAINT?RoadForm.Layer.PAINT:q.layer()==JunctionFaces.Layer.WALL?RoadForm.Layer.WALL:RoadForm.Layer.DECK;
            face(faces,q.a(),q.b(),q.c(),origin,q.color(),layer,q.material());
            if(q.c().distance(q.d())>1e-9)face(faces,q.a(),q.c(),q.d(),origin,q.color(),layer,q.material());
        }
        var saved=path.stations().stream().map(r->new RoadForm.Row(r.center().sub(origin),r.rightX(),r.rightZ(),road.edge().profile().width()*r.widthScale(),r.widening(),0)).toList();
        return new RoadForm(group,RoadForm.Kind.ACCESS_HOST,saved,faces);
    }
    /** Low ground cover occupies only the part of the original motor pavement
     * explicitly removed for a shallow ramp. Other levels, slow bands and the
     * open road beneath the high deck never become planting candidates. */
    static RoadForm planting(RoadForm form,RoadGraph.Segment road,RoadRibbon path,Map<Integer,List<RoadEnvelope.Deck>> masks){
        if(masks.isEmpty())return form;
        var origin=road.start().position();var faces=new ArrayList<>(form.faces());
        DiamondPlanter.add(faces,road,path,origin,masks);
        return new RoadForm(form.group(),form.kind(),form.rows(),faces,form.islandAnchor(),form.medianGaps(),form.priorRules());
    }
    /** A saved access surface renders its own faces. Trim those faces as well
     * as the ordinary ribbon when a ground junction takes ownership of the
     * centre; otherwise lane paint and two full slabs remain under its fill. */
    static List<RoadGraph.Segment> trimJunctions(List<RoadGraph.Segment> roads,UUID group){
        var incident=new HashMap<UUID,List<RoadGraph.Segment>>();var nodes=new HashMap<UUID,RoadGraph.Node>();
        for(var road:roads)for(var node:List.of(road.start(),road.end())){
            nodes.put(node.id(),node);incident.computeIfAbsent(node.id(),id->new ArrayList<>()).add(road);
        }
        var hubs=new HashMap<UUID,RoadJunctions.Hub>();
        for(var entry:incident.entrySet())if(entry.getValue().size()>=3){
            var hub=RoadJunctions.turningHub(nodes.get(entry.getKey()),entry.getValue());
            if(hub!=null)hubs.put(entry.getKey(),hub);
        }
        var result=new ArrayList<RoadGraph.Segment>(roads.size());
        for(var road:roads){
            var form=road.edge().form();
            if(form==null||!form.group().equals(group)){result.add(road);continue;}
            var first=hubs.get(road.start().id());var last=hubs.get(road.end().id());
            double from=first==null?0:first.cuts().getOrDefault(road.edge().id(),0d);
            double cutEnd=last==null?0:last.cuts().getOrDefault(road.edge().id(),0d);
            if(from==0&&cutEnd==0){result.add(road);continue;}
            var path=road.ribbon();double to=path.length()-cutEnd;
            if(to-from<=1e-6)throw new IllegalArgumentException("菱形下层路口间距不足，请加长路口之间的道路");
            var clipped=RoadFormSplit.within(road,path,from,to,road.start().position());
            // Keep the complete authored station frame and node positions. Only
            // the visible/solid ownership changes; existing ramp holes survive.
            // Saved carriageways still generate their roadside from the full
            // ribbon. Give that generator the same junction openings, otherwise
            // it rebuilds a solid median hedge across the already-cleared fill.
            var gaps=new ArrayList<>(form.medianGaps());double half=road.edge().profile().width()/2;
            if(from>0){var gap=new RoadForm.MedianGap(0,from,-half,half);if(!gaps.contains(gap))gaps.add(gap);}
            if(cutEnd>0){var gap=new RoadForm.MedianGap(to,path.length(),-half,half);if(!gaps.contains(gap))gaps.add(gap);}
            var bounded=new RoadForm(form.group(),form.kind(),form.rows(),clipped.faces(),form.islandAnchor(),gaps,form.priorRules());
            result.add(new RoadGraph.Segment(road.start(),road.end(),road.edge().withForm(bounded)));
        }
        return List.copyOf(result);
    }
    private static void face(List<RoadForm.Face> out,Point3 a,Point3 b,Point3 c,Point3 origin,int color,RoadForm.Layer layer,String material){
        var u=b.sub(a);var v=c.sub(a);double x=u.y()*v.z()-u.z()*v.y(),y=u.z()*v.x()-u.x()*v.z(),z=u.x()*v.y()-u.y()*v.x();
        if(x*x+y*y+z*z>1e-16)out.add(new RoadForm.Face(a.sub(origin),b.sub(origin),c.sub(origin),color,layer,0,material));
    }
    private static double smooth(double value){double t=Math.max(0,Math.min(1,value));return t*t*(3-2*t);}
    private static void addTick(TreeSet<Double> ticks,double value){
        var before=ticks.floor(value);var after=ticks.ceiling(value);
        // Arc-length sums may already contain e.g. 31.999999999999982.
        // Keep real sub-micrometre pavement seams; only merge the duplicate
        // numerical representation of the same sampling station.
        if((before==null||value-before>1e-9)&&(after==null||after-value>1e-9))ticks.add(value);
    }
    private DiamondCarriageways(){}
}
