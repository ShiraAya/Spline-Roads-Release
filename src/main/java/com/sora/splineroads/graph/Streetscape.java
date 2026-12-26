package com.sora.splineroads.graph;

import java.util.*;

/** Roadside and median assemblies follow the clipped road and stop at real lane mouths. */
public final class Streetscape {
    private static final int STEEL=0xffb8c1c2,STONE=0xffc1c3be;
    private record Section(RoadRibbon.Station a,RoadRibbon.Station b,double mid,boolean raised){}
    private record Rail(Section section,double at,double height,boolean highway){}
    @FunctionalInterface public interface RailClip {
        List<LaneJunctions.Line> exposed(Point3 a,Point3 b,Point3 edgeA,Point3 edgeB);
        default double phase(double fallback){return fallback;}
        default RoadRibbon.Station joint(boolean start,int side){return null;}
        default Point3 stitch(Point3 foot,Point3 edge){return foot;}
        default boolean ownsPost(Point3 foot){return true;}
    }
    private record Bed(double from,double to,double at,double width,double y,boolean shrubs,boolean divider){}
    public static List<RoadFixtures.Part> parts(RoadGraph.Segment s,RoadRibbon path,List<RoadEnvelope.Deck> openings){
        return parts(s,path,openings,(start,at)->(start?s.start():s.end()).curveCut());
    }
    public static List<RoadFixtures.Part> parts(RoadGraph.Segment s,RoadRibbon path,List<RoadEnvelope.Deck> openings,
            java.util.function.BiPredicate<Boolean,Double> continues){
        return parts(s,path,openings,continues,null);
    }
    public static List<RoadFixtures.Part> parts(RoadGraph.Segment s,RoadRibbon path,List<RoadEnvelope.Deck> openings,
            java.util.function.BiPredicate<Boolean,Double> continues,RailClip clip){
        return parts(s,path,openings,continues,clip,start->null);
    }
    public record Neighbor(RoadGraph.Segment road,RoadRibbon path,boolean start,List<RoadEnvelope.Deck> openings){}
    public static boolean fittedBands(RoadGraph.Edge edge){
        var kind=edge.profile().roadClass();
        return edge.form()==null&&edge.interchange()==null&&edge.toll()==null&&edge.rail().sources().isEmpty()
                &&(kind==CrossSection.RoadClass.ORDINARY||kind==CrossSection.RoadClass.HIGHWAY);
    }
    public static List<RoadFixtures.Part> parts(RoadGraph.Segment s,RoadRibbon path,List<RoadEnvelope.Deck> openings,
            java.util.function.BiPredicate<Boolean,Double> continues,RailClip clip,java.util.function.Function<Boolean,Neighbor> neighbor){
        return parts(s,path,openings,continues,clip,neighbor,null);
    }
    public static List<RoadFixtures.Part> parts(RoadGraph.Segment s,RoadRibbon path,List<RoadEnvelope.Deck> openings,
            java.util.function.BiPredicate<Boolean,Double> continues,RailClip clip,java.util.function.Function<Boolean,Neighbor> neighbor,
            List<PlantingPavement> planterCuts){
        if(s.edge().interchange()!=null&&s.edge().interchange().junctionFill())return List.of();
        var edge=s.edge();var profile=edge.profile();var bands=profile.bands();
        if(!edge.rail().sources().isEmpty())return List.of();
        boolean highway=profile.roadClass()==CrossSection.RoadClass.HIGHWAY;
        boolean ring=Roundabouts.ring(profile),ringRail=ring&&profile.id().endsWith("_rail");
        boolean outside=highway||profile.roadClass()==CrossSection.RoadClass.RAMP||ringRail;
        boolean manual=edge.structure()==RoadGraph.Structure.ELEVATED;
        boolean accessSlope=edge.form()!=null&&edge.form().kind()==RoadForm.Kind.ACCESS_LINK&&!edge.structure().excavated();
        boolean bakedMedian=edge.form()!=null&&edge.form().kind()==RoadForm.Kind.ACCESS_LINK&&edge.form().faces().stream().anyMatch(f->f.solidDepth()>0);
        if(edge.toll()==null&&!outside&&!manual&&!accessSlope&&edge.supports().spans().isEmpty()&&edge.tapers().isEmpty()&&bands.stream().noneMatch(b->feature(b.kind())||b.tactile()||b.planting()!=CrossSection.Planting.NONE))return List.of();
        var result=new ArrayList<RoadFixtures.Part>();double half=profile.width()/2;
        var toll=edge.toll();
        var margins=toll!=null&&toll.inline()?InlineStation.margins(profile):null;
        boolean tollLeft=toll!=null&&(margins==null||!hasSlowPath(margins.left()));
        boolean tollRight=toll!=null&&(margins==null||!hasSlowPath(margins.right()));
        var yellow=profile.medianConversion().yellow?RoadPaint.lines(profile).stream().filter(line->RoadPaint.convertsYellow(profile,line)).toList():List.<RoadPaint.Line>of();
        var retained=path.branchSideAtStart()!=0||path.branchSideAtEnd()!=0?RoadJunctions.centerDividers(profile):List.<RoadJunctions.Divider>of();
        var green=new HashSet<String>();
        for(int i=1;i<bands.size()-1;i++)if(convertedMedian(profile,i))green.add(bands.get(i).id());
        double start=path.stations().get(0).length(),end=path.length(),fullEnd=s.ribbon().length();
        var ticks=new TreeSet<Double>();ticks.add(start);ticks.add(end);
        var tunnelWall=RoadCut.MedianWall.forEdge(edge);
        if(tunnelWall!=null)for(var span:edge.excavation().spans())if(span.roof()){
            if(span.from()>start&&span.from()<end)ticks.add(span.from());
            if(span.to()>start&&span.to()<end)ticks.add(span.to());
        }
        for(var st:path.stations())ticks.add(st.length());
        if(edge.form()!=null)for(var gap:edge.surfaceForm().medianGaps())for(double d:new double[]{gap.from(),gap.to()})if(d>start&&d<end)ticks.add(d);
        for(double d=Math.floor(start)+1;d<end;d++)ticks.add(d);
        for(var span:edge.supports().spans())for(double d:new double[]{span.from(),span.to()})if(d>start&&d<end)ticks.add(d);
        for(var window:edge.crossings())for(double d:new double[]{window.openingStart(),window.openingEnd()})
            if(d>start&&d<end)ticks.add(d);
        var strips=new HashMap<String,FacilityStrip>();
        if(fittedBands(edge)&&bands.stream().anyMatch(band->feature(band.kind()))){
            var before=neighbor.apply(true);var after=neighbor.apply(false);
            if(before!=null||after!=null||!path.curbRamps().isEmpty()||path.stations().stream().anyMatch(row->row.widening()!=null)){
                double x=-half;
                for(var band:bands){
                    if(feature(band.kind()))strips.put(band.id(),new FacilityStrip(s,path,band,x+band.width()/2,openings,before,after));
                    x+=band.width();
                }
            }
        }
        var beds=new LinkedHashMap<Object,List<Bed>>();
        var bandRails=new LinkedHashMap<String,List<Rail>>();
        var a=path.station(start);
        var outerRails=List.of(new ArrayList<Rail>(),new ArrayList<Rail>());
        for(var to:ticks.tailSet(start,false)){
            var b=path.station(to);double mid=(a.length()+to)/2;
            // Survey boundaries and serialized ribbon lengths can differ by a
            // few ULPs. A numerical sliver cannot own a full-height hedge end.
            if(to-a.length()<=1e-6){a=b;continue;}
            if(RailCrossings.open(edge,mid)){a=b;continue;}
            // The native access has already separated from the surface lanes.
            // Its edge needs a continuous guard even before the first bridge pier.
            boolean left=manual||accessSlope||edge.supports().raised(mid,-1),right=manual||accessSlope||edge.supports().raised(mid,1);
            var section=new Section(a,b,mid,left||right);
            boolean enclosed=tunnelWall!=null&&RoadCut.roofAt(edge.excavation(),mid)&&tunnelWall.active(edge,path,mid);
            if(section.raised()&&!bakedMedian)for(var line:yellow){
                if(enclosed&&Math.abs(line.x()-tunnelWall.center())<=tunnelWall.width()*.5)continue;
                if(LaneTapers.opposingTraffic(profile,path.station(mid))&&!path.dividerOpening(mid,line.x(),0)&&!masked(a,b,line.x(),.64,openings))bandRails.computeIfAbsent("yellow:"+line.key(),k->new ArrayList<>()).add(new Rail(section,line.x(),line.height(),highway));
            }
            for(var span:edge.tapers()){
                if(!span.temporary()||span.painted()||mid<Math.min(span.from(),span.to())||mid>Math.max(span.from(),span.to())||
                    edge.structure().tunnel()||RoadCut.roofAt(edge.excavation(),mid))continue;
                var lanes=LaneTapers.lanes(profile);
                var lane=lanes.stream().filter(l->l.id().equals(span.lane())).findFirst().orElseThrow();
                var target=LaneTapers.receiver(profile,span);
                double fraction=Math.min(span.shift(a.length()),span.shift(to));
                double w=lane.width()*fraction-.32;if(w<.35||manual||edge.supports().raised(mid,lane.center()<0?-1:1))continue;
                double outer=lane.center()+Math.signum(lane.center()-target.center())*(lane.width()/2-.12-w/2);
                if(masked(a,b,outer,w,openings))continue;
                piece(result,section,outer,lane.height()+.025,w,.11,STONE,RoadFixtures.Surface.CONCRETE);
                if(fraction>.98&&w>1.25)beds.computeIfAbsent(span,k->new ArrayList<>())
                        .add(new Bed(a.length(),to,outer,w-.18,lane.height()+.135,true,false));
            }
            double bandStart=-half;
            for(var band:bands){
                double w=band.width(),center=bandStart+w*.5;bandStart+=w;
                if(band.tactile()){
                    double at=center+Math.signum(center)*(w/2-.8);
                    if(!masked(a,b,at,.6,openings)){
                        var paving=new Section(path.band(a,at),path.band(b,at),mid,section.raised());
                        piece(result,paving,at,band.height()+.002,.6,.015,0xffe1b849,RoadFixtures.Surface.ROAD_MARKING);
                        for(double offset:new double[]{-.18,0,.18})piece(result,paving,at+offset,band.height()+.017,.06,.02,0xffe7c363,RoadFixtures.Surface.ROAD_MARKING);
                    }
                }
                if(path.dividerOpening(mid,center,0)||edge.form()!=null&&edge.surfaceForm().medianOpening(mid,center))continue;
                if(!(feature(band.kind())||edge.toll()!=null&&band.id().equals("median"))||masked(a,b,center,w,openings))continue;
                boolean divider=JunctionMarkings.divider(bands,bands.indexOf(band));
                if(divider&&Math.max(a.at(center-w/2).distance(a.at(center+w/2)),b.at(center-w/2).distance(b.at(center+w/2)))<1e-5)continue;
                boolean central=divider&&retained.stream().anyMatch(d->d.contains(center,0));
                if(bakedMedian&&divider)continue;
                // Keep all verge furniture. Only the median occupied by the
                // tunnel partition loses its hedge, noise screen or guardrail.
                if(enclosed&&Math.abs(center-tunnelWall.center())<(w+tunnelWall.width())*.5-1e-7)continue;
                var strip=strips.get(band.id());
                var kind=section.raised()&&green.contains(band.id())?CrossSection.Kind.BARRIER:band.kind();
                Section base;
                if(strip!=null){
                    var span=strip.fit(a,b,footprint(kind,highway,section.raised()));
                    if(planterCuts!=null&&kind==CrossSection.Kind.PLANTING)
                        PlantingPavement.collect(planterCuts,path,profile,band,center,a,b,span,strip);
                    if(span==null)continue;
                    base=new Section(span.a(),span.b(),mid,section.raised());
                }else base=new Section(path.band(a,center),path.band(b,center),mid,section.raised());
                double at=strip==null?center:0;
                switch(kind){
                    case MEDIAN -> {
                        if(edge.toll()!=null&&band.id().equals("median"))bandRails.computeIfAbsent(band.id(),k->new ArrayList<>()).add(new Rail(section,center,band.height(),highway));
                    }
                    case PLANTING -> beds.computeIfAbsent(band,k->new ArrayList<>()).add(new Bed(base.a().length(),base.b().length(),
                            center,w,band.height(),band.planting()==CrossSection.Planting.NONE,central));
                    case NOISE_WALL -> {
                        if(strip!=null)base=new Section(wallFrame(base.a()),wallFrame(base.b()),mid,section.raised());
                        noise(result,base,at,band.height(),center<0?-1:1,strip);
                    }
                    case BARRIER -> {
                        if(strip==null&&band.kind()==CrossSection.Kind.BARRIER){
                            boolean capStart=a.length()==start&&start>1e-5&&endsHere(path.branchSideAtStart(),center,central)||path.dividerOpening(a.length(),center,0);
                            boolean capEnd=to==end&&end<fullEnd-1e-5&&endsHere(path.branchSideAtEnd(),center,central)||path.dividerOpening(to,center,0);
                            var first=capStart?path.band(path.station(Math.min(to,a.length()+.09)),center):base.a();
                            var last=capEnd?path.band(path.station(Math.max(first.length(),to-.09)),center):base.b();
                            base=new Section(first,last,mid,section.raised());
                        }
                        bandRails.computeIfAbsent(band.id(),k->new ArrayList<>()).add(new Rail(base,at,band.height(),highway));
                    }
                    default -> {}
                }
            }
            for(int side:new int[]{-1,1}){
                if(ring&&(side==(Roundabouts.left(profile)?1:-1)||!ringRail))continue;
                boolean raised=side<0?left:right;
                boolean stationRail=side<0?tollLeft:tollRight;
                if(!raised&&!outside&&!stationRail)continue;
                var outer=bands.get(side<0?0:bands.size()-1);
                if(outer.kind()==CrossSection.Kind.BARRIER||outer.kind()==CrossSection.Kind.NOISE_WALL)continue;
                double inset=highway&&raised?.31:raised?.21:.15;
                boolean worldInset=toll!=null||clip!=null;
                var first=worldInset?edgeFrame(a,side*half):a;
                var last=worldInset?edgeFrame(b,side*half):b;
                if(clip!=null){
                    if(a.length()<1e-7)first=jointFrame(first,clip.joint(true,side),side*half);
                    if(fullEnd-b.length()<1e-7)last=jointFrame(last,clip.joint(false,side),side*half);
                }
                double at=side*((worldInset?0:half)-inset);
                if(clip==null&&masked(first,last,at,.64,openings))continue;
                if(edge.excavation().spans().stream().anyMatch(v->mid>=v.from()&&mid<v.to()&&(v.roof()||(side<0?v.left():v.right())>0)))continue;
                var footA=first.at(at);var footB=last.at(at);
                var visible=clip==null?List.of(new LaneJunctions.Line(footA,footB)):
                    clip.exposed(footA,footB,first.center(),last.center());
                double span=footA.distance(footB);if(span<1e-7)continue;
                for(var line:visible){
                    if(line.a().distance(line.b())<1e-5)continue;
                    double from=footA.distance(line.a())/span,toFraction=footA.distance(line.b())/span;
                    var leftEnd=clip!=null&&(from>1e-7||a.length()<1e-7)?clip.stitch(line.a(),first.center().mix(last.center(),from)):line.a();
                    var rightEnd=clip!=null&&(toFraction<1-1e-7||fullEnd-b.length()<1e-7)?clip.stitch(line.b(),first.center().mix(last.center(),toFraction)):line.b();
                    var rowA=railFrame(first,last,leftEnd,from);var rowB=railFrame(first,last,rightEnd,toFraction);
                    outerRails.get(side<0?0:1).add(new Rail(new Section(rowA,rowB,(rowA.length()+rowB.length())/2,raised),0,outer.height(),highway));
                }
            }
            a=b;
        }
        for(var rails:outerRails){
            if(clip==null)finishRails(result,rails,null);
            else finishOuter(result,rails,clip,edge,fullEnd,rails==outerRails.get(0)?-1:1);
        }
        bandRails.forEach((id,rails)->finishRails(result,rails,strips.get(id)));
        result.addAll(CurveGuidance.signs(s,path,(meter,side)->{
            var candidates=outerRails.get(side<0?0:1);
            for(var rail:candidates)if(meter>=rail.section().a().length()&&meter<rail.section().b().length()){
                double f=(meter-rail.section().a().length())/(rail.section().b().length()-rail.section().a().length());
                var foot=rail.section().a().at(rail.at()).mix(rail.section().b().at(rail.at()),f).add(new Point3(0,rail.height(),0));
                return new CurveGuidance.RailSeat(foot,rail.highway()&&rail.section().raised()?1.15:railHeight(rail));
            }
            return null;
        }));
        for(var entry:beds.entrySet()){
            var slices=entry.getValue();
            if(edge.interchange()!=null)
                slices=mergeSurveyCuts(slices,path);
            finishBeds(result,slices,path,0,fullEnd,continues,entry.getKey() instanceof CrossSection.Band band?strips.get(band.id()):null);
        }
        double edgeAt=-half;
        for(var band:bands){
            double width=band.width(),at=edgeAt+width/2;edgeAt+=width;
            if(band.planting()==CrossSection.Planting.NONE||width<1.5)continue;
            boolean flower=band.planting()==CrossSection.Planting.FLOWERS;
            if(band.kind()==CrossSection.Kind.WALK){
                double seat=flower?.94:.6;
                if(width<(band.tactile()?2.3+seat:2*seat))continue;
                at-=Math.signum(at)*(width/2-seat);
            }else if(flower&&width<1.9)continue;
            double pitch=band.spacing(),phase=edge.paintPhase();
            double d=8-phase+Math.ceil((start+3+phase-8)/pitch)*pitch;
            for(;d<end-3;d+=pitch){
                if(path.dividerOpening(d,at,2.5)||edge.form()!=null&&(edge.surfaceForm().medianOpening(d-1.25,at)||edge.surfaceForm().medianOpening(d,at)||edge.surfaceForm().medianOpening(d+1.25,at))||manual||edge.supports().raised(d,at<0?-1:1)||RoadCut.roofAt(edge.excavation(),d))continue;
                if(masked(path.station(d-2),path.station(d+2),at,Math.min(width,2.5),openings))continue;
                var station=path.station(d);
                var strip=strips.get(band.id());
                var seat=strip==null?station:strip.frame(station);
                double room=strip==null?station.at(at-width/2).distance(station.at(at+width/2)):seat.widthScale();
                if(room<Math.min(width,flower?1.6:1.2))continue;
                if(strip!=null&&!onBed(beds.get(band),d))continue;
                var plantingFoot=RoadFixtures.offset(strip==null?station.at(at):seat.center(),0,band.height()+(band.kind()==CrossSection.Kind.PLANTING?.27:0),0);
                if(edge.gantries().stream().anyMatch(g->g.anchor().distance(station.center())<4))continue;
                if(edge.streetLights().stream().anyMatch(lamp->lamp.foot().distance(plantingFoot)<2.3))continue;
                var foot=plantingFoot;
                if(band.kind()==CrossSection.Kind.WALK){
                    var bed=RoadFixtures.offset(foot,0,.015,0);
                    double radius=Math.min(flower?.82:.58,width*.4);
                    result.add(new RoadFixtures.Part(bed,bed,2*radius,.16,STONE,true,true).withSurface(RoadFixtures.Surface.CONCRETE));
                    result.add(new RoadFixtures.Part(RoadFixtures.offset(bed,0,.16,0),RoadFixtures.offset(bed,0,.16,0),
                        2*radius-.16,.03,0xff85704e,false,true).withSurface(RoadFixtures.Surface.SOIL));
                    foot=RoadFixtures.offset(foot,0,.205,0);
                }
                var along=new Point3(station.rightZ(),0,-station.rightX());
                result.addAll(band.kind()==CrossSection.Kind.WALK?RoadPlants.sidewalk(foot,band.planting(),along)
                    :RoadPlants.model(foot,band.planting(),along));
            }
        }
        return List.copyOf(result);
    }
    private static boolean onBed(List<Bed> beds,double d){
        if(beds!=null)for(var bed:beds)if(d>=bed.from()&&d<=bed.to())return true;
        return false;
    }
    static void junctionDivider(List<RoadFixtures.Part> out,CrossSection.Band band,RoadRibbon path,boolean joinStart,boolean joinEnd){
        var beds=new ArrayList<Bed>();
        var rows=path.stations();
        for(int i=1;i<rows.size();i++){
            var a=rows.get(i-1);var b=rows.get(i);
            var span=new Section(a,b,(a.length()+b.length())*.5,false);
            switch(band.kind()){
                case PLANTING -> beds.add(new Bed(a.length(),b.length(),0,band.width(),band.height(),band.planting()==CrossSection.Planting.NONE,true));
                case BARRIER -> barrier(out,span,0,band.height(),false,true);
                case NOISE_WALL -> noise(out,span,0,band.height(),1,null);
                case MEDIAN -> {
                    if(band.height()>0)piece(out,span,0,0,band.width(),band.height(),STONE,RoadFixtures.Surface.CONCRETE);
                }
                default -> {}
            }
        }
        if(!beds.isEmpty()){
            finishBeds(out,beds,path,rows.get(0).length(),path.length(),(start,at)->start?joinStart:joinEnd,null);
            if(band.planting()!=CrossSection.Planting.NONE&&band.width()>=1.5){
                for(double d=rows.get(0).length()+8;d<path.length()-3;d+=band.spacing()){
                    var s=path.station(d);
                    out.addAll(RoadPlants.model(RoadFixtures.offset(s.center(),0,band.height()+.27,0),band.planting(),new Point3(s.rightZ(),0,-s.rightX())));
                }
            }
        }
    }
    private static boolean hasSlowPath(List<CrossSection.Band> bands){
        return bands.stream().anyMatch(b->b.kind()==CrossSection.Kind.WALK||b.kind()==CrossSection.Kind.CYCLE);
    }
    // Keep the curb and rail inset in world metres even while the toll approach widens.
    private static RoadRibbon.Station edgeFrame(RoadRibbon.Station row,double lateral){
        return new RoadRibbon.Station(row.at(lateral),row.rightX(),row.rightZ(),row.length(),1,null,row.crossGrade());
    }
    private static boolean feature(CrossSection.Kind kind){return kind==CrossSection.Kind.BARRIER||kind==CrossSection.Kind.PLANTING||kind==CrossSection.Kind.NOISE_WALL;}
    public static boolean convertedMedian(CrossSection profile,int index){
        var bands=profile.bands();
        if(!profile.medianConversion().green||index<=0||index>=bands.size()-1||bands.get(index).kind()!=CrossSection.Kind.PLANTING)return false;
        var left=bands.get(index-1).direction();var right=bands.get(index+1).direction();
        return left!=CrossSection.Flow.NONE&&right!=CrossSection.Flow.NONE&&left!=right;
    }
    private static boolean endsHere(int branchSide,double center,boolean divider){
        return branchSide==0||!divider&&(branchSide==RoadRibbon.ESTATE_BOTH||center*branchSide>0);
    }
    static boolean masked(RoadRibbon.Station a,RoadRibbon.Station b,double at,double width,List<RoadEnvelope.Deck> cuts){
        if(cuts.isEmpty())return false;
        var p=a.at(at-width/2);var q=a.at(at+width/2);var r=b.at(at+width/2);var t=b.at(at-width/2);
        for(var f:List.of(new RoadEnvelope.Deck(p,q,r,0,-1),new RoadEnvelope.Deck(p,r,t,0,-1)))
            for(var cut:cuts)if(RoadEnvelope.hasArea(RoadEnvelope.overlap(f,cut)))return true;
        return false;
    }
    private static void piece(List<RoadFixtures.Part> out,Section s,double center,double y,double width,double height,int color,RoadFixtures.Surface material){
        var a=s.a();var b=s.b();
        double scaleA=MedianTransitions.furnishingScale(a,center),scaleB=MedianTransitions.furnishingScale(b,center);
        if(Math.max(scaleA,scaleB)<.015)return;
        var p=RoadFixtures.offset(a.at(center),0,y,0);var q=RoadFixtures.offset(b.at(center),0,y,0);
        out.add(new RoadFixtures.Part(p,q,width,height,color,true,true,new Point3(a.rightX()*scaleA,0,a.rightZ()*scaleA),new Point3(b.rightX()*scaleB,0,b.rightZ()*scaleB),material));
    }
    private static void post(List<RoadFixtures.Part> out,Section s,double center,double y,double width,double height,int color){
        if(MedianTransitions.furnishingScale(s.a(),center)<.35)return;
        var p=RoadFixtures.offset(s.a().at(center),0,y,0);
        out.add(new RoadFixtures.Part(p,p,width,height,color,true,true).withSurface(RoadFixtures.Surface.METAL));
    }
    static final double CURB_HEIGHT=.35,CURB_WIDTH=.2,WALL_WIDTH=.40;
    private static final double BED_WIDTH=2*CURB_WIDTH+.08; // two curbs and the soil core
    static double footprint(CrossSection.Kind kind,boolean highway,boolean raised){
        if(kind==CrossSection.Kind.PLANTING)return BED_WIDTH;
        if(kind==CrossSection.Kind.NOISE_WALL)return WALL_WIDTH;
        // Terminal posts have a square world-aligned footprint. Reserve their diagonal on bends.
        return raised?(highway?.62:.42):highway?.30:.16*Math.sqrt(2);
    }
    private static RoadRibbon.Station wallFrame(RoadRibbon.Station row){
        // The tilted upper lip extends .33 + .035 towards the lane.
        double scale=Math.min(1,row.widthScale()/.73);
        return new RoadRibbon.Station(row.center(),row.rightX()*scale,row.rightZ()*scale,row.length());
    }
    private static void barrier(List<RoadFixtures.Part> out,Section s,double at,double y,boolean highway,boolean support){
        var metal=RoadFixtures.Surface.METAL;var concrete=RoadFixtures.Surface.CONCRETE;
        if(highway&&s.raised()){
            piece(out,s,at,y,.62,.8,STONE,concrete);piece(out,s,at,y+.8,.36,.35,STONE,concrete);return;
        }
        double low=s.raised()?.65:highway?.58:.38,high=s.raised()?1.05:highway?.8:.95;
        double w=s.raised()?.12:highway?.3:.1,h=s.raised()?.12:highway?.18:.1;
        if(s.raised())piece(out,s,at,y,.42,.45,STONE,concrete);
        piece(out,s,at,y+low,w,h,STEEL,metal);piece(out,s,at,y+high,w,h,STEEL,metal);
        double pitch=s.raised()||highway?2:1;
        if(support&&Math.abs(s.a().length()/pitch-Math.rint(s.a().length()/pitch))<1e-6)
            post(out,s,at,y+(s.raised()?.45:0),.13,s.raised()?.7:highway?.94:1.05,STEEL);
    }
    private static RoadRibbon.Station railFrame(RoadRibbon.Station a,RoadRibbon.Station b,Point3 center,double fraction){
        double rightX=a.rightX()+(b.rightX()-a.rightX())*fraction,rightZ=a.rightZ()+(b.rightZ()-a.rightZ())*fraction;
        return new RoadRibbon.Station(center,rightX,rightZ,a.length()+(b.length()-a.length())*fraction,1);
    }
    private static RoadRibbon.Station jointFrame(RoadRibbon.Station end,RoadRibbon.Station joint,double offset){
        if(joint==null)return end;
        var shared=edgeFrame(joint,offset);
        if(shared.center().distance(end.center())>.25)return end;
        return new RoadRibbon.Station(shared.center(),shared.rightX(),shared.rightZ(),end.length());
    }
    /** Use one two-metre support grid through an alignment, including clipped
     * curves. Internal work cuts do not terminate beams or own end posts. */
    private static void finishOuter(List<RoadFixtures.Part> out,List<Rail> rails,RailClip clip,RoadGraph.Edge edge,double fullEnd,int side){
        double phase=clip.phase(edge.paintPhase());
        for(int i=0;i<rails.size();){
            int first=i++;
            var a=rails.get(first);
            while(i<rails.size()&&touching(rails.get(i-1),rails.get(i))
                    &&rails.get(i).section().raised()==a.section().raised())i++;
            var b=rails.get(i-1);
            double from=a.section().a().length(),to=b.section().b().length();
            boolean before=from<1e-6&&clip.joint(true,side)!=null;
            boolean after=fullEnd-to<1e-6&&clip.joint(false,side)!=null;
            if(!before&&!after&&to-from<.25)continue;
            boolean posts=!(a.highway()&&a.section().raised());
            boolean startPost=posts&&!before&&(first==0||!touching(rails.get(first-1),a));
            boolean endPost=posts&&!after;
            if(startPost&&clip.ownsPost(a.section().a().center()))endPost(out,a.section().a(),0,a.height(),railHeight(a));
            double pitch=a.section().raised()||a.highway()?2:1;
            double next=Math.ceil((phase+from+(startPost?pitch*.55:0)-1e-7)/pitch)*pitch-phase;
            double limit=to-(endPost?pitch*.55:0);
            for(int j=first;j<i;j++){
                var rail=rails.get(j);var section=rail.section();
                barrier(out,section,0,rail.height(),rail.highway(),false);
                if(!posts)continue;
                while(next<limit-1e-7&&next<section.b().length()-1e-7){
                    double t=Math.max(0,(next-section.a().length())/(section.b().length()-section.a().length()));
                    var row=railFrame(section.a(),section.b(),section.a().center().mix(section.b().center(),t),t);
                    if(clip.ownsPost(row.center()))post(out,new Section(row,section.b(),next,section.raised()),0,rail.height()+(section.raised()?.45:0),
                            .13,section.raised()?.7:rail.highway()?.94:1.05,STEEL);
                    next+=pitch;
                }
            }
            if(endPost&&clip.ownsPost(b.section().b().center())&&(!startPost||to-from>=pitch*.55))endPost(out,b.section().b(),0,b.height(),railHeight(b));
        }
    }
    private static void finishRails(List<RoadFixtures.Part> out,List<Rail> rails,FacilityStrip strip){
        for(int first=0;first<rails.size();){
            int end=first+1;double length=rails.get(first).section().a().center().distance(rails.get(first).section().b().center());
            while(end<rails.size()){
                var a=rails.get(end-1);var b=rails.get(end);
                if(Math.abs(a.section().b().length()-b.section().a().length())>1e-5
                        ||a.section().b().at(a.at()).distance(b.section().a().at(b.at()))>1e-5
                        ||a.section().raised()!=b.section().raised()||a.highway()!=b.highway()
                        ||Math.abs(a.height()-b.height())>1e-7)break;
                length+=b.section().a().center().distance(b.section().b().center());end++;
            }
            if(strip!=null){
                fittedRailRun(out,rails,first,end,length,strip);
            }else if(length>=.25){
                var a=rails.get(first);var b=rails.get(end-1);
                for(int i=first;i<end;i++){var rail=rails.get(i);barrier(out,rail.section(),rail.at(),rail.height(),rail.highway(),true);}
                var previous=first==0?null:rails.get(first-1);
                var following=end==rails.size()?null:rails.get(end);
                // A style/height transition is a real end of both horizontal
                // beams even when the pavement itself stays continuous.
                if(!(a.highway()&&a.section().raised())&&!touching(previous,a))
                    endPost(out,a.section().a(),a.at(),a.height(),railHeight(a));
                if(!(b.highway()&&b.section().raised()))
                    endPost(out,b.section().b(),b.at(),b.height(),Math.max(railHeight(b),touching(b,following)?railHeight(following):0));
            }
            first=end;
        }
    }
    // Keep square end posts entirely inside the remaining run, even between adjacent openings.
    // A continuation has a single shared support and no inset on either side.
    private static void fittedRailRun(List<RoadFixtures.Part> out,List<Rail> rails,int first,int end,double length,FacilityStrip strip){
        var a=rails.get(first);var b=rails.get(end-1);
        var start=a.section().a();var finish=b.section().b();
        var previous=first==0?null:rails.get(first-1);
        var next=end==rails.size()?null:rails.get(end);
        boolean posts=!(a.highway()&&a.section().raised());
        double size=Math.min(.16,length/3);
        double from=posts&&!strip.connected(start)&&!touching(previous,a)?size/Math.sqrt(2):0;
        double to=length-(posts&&!strip.connected(finish)&&!touching(b,next)?size/Math.sqrt(2):0);
        double distance=0;
        for(int i=first;i<end;i++){
            var rail=rails.get(i);var section=rail.section();
            var p=section.a();var q=section.b();
            double span=p.center().distance(q.center()),lo=Math.max(from,distance),hi=Math.min(to,distance+span);
            if(hi>lo+1e-8){
                var left=lo==distance?p:between(p,q,(lo-distance)/span);
                var right=hi==distance+span?q:between(p,q,(hi-distance)/span);
                boolean support=lo-from>.16&&to-lo>.16;
                barrier(out,new Section(left,right,section.mid(),section.raised()),0,rail.height(),rail.highway(),support);
                if(posts&&lo==from&&!touching(previous,a)&&strip.ownsPost(start))
                    fittedPost(out,left,size,a.height(),railHeight(a));
                if(posts&&hi==to&&strip.ownsPost(finish))
                    fittedPost(out,right,size,b.height(),Math.max(railHeight(b),touching(b,next)?railHeight(next):0));
            }
            distance+=span;
        }
    }
    private static RoadRibbon.Station between(RoadRibbon.Station a,RoadRibbon.Station b,double t){
        return new RoadRibbon.Station(a.center().mix(b.center(),t),a.rightX()+(b.rightX()-a.rightX())*t,
                a.rightZ()+(b.rightZ()-a.rightZ())*t,a.length()+(b.length()-a.length())*t,
                a.widthScale()+(b.widthScale()-a.widthScale())*t);
    }
    private static void fittedPost(List<RoadFixtures.Part> out,RoadRibbon.Station row,double size,double y,double height){
        var foot=RoadFixtures.offset(row.center(),0,y,0);
        out.add(new RoadFixtures.Part(foot,foot,Math.min(size,row.widthScale()/Math.sqrt(2)),height,STEEL,true,true)
                .withSurface(RoadFixtures.Surface.METAL));
    }
    private static boolean touching(Rail a,Rail b){
        return a!=null&&b!=null&&!(a.highway()&&a.section().raised())
                &&Math.abs(a.height()-b.height())<1e-7
                &&a.section().b().at(a.at()).distance(b.section().a().at(b.at()))<1e-5;
    }
    private static double railHeight(Rail rail){return rail.section().raised()?1.17:1.05;}
    private static void endPost(List<RoadFixtures.Part> parts,RoadRibbon.Station station,double offset,double y,double height){
        var foot=RoadFixtures.offset(station.at(offset),0,y,0);
        parts.add(new RoadFixtures.Part(foot,foot,.16,height,STEEL,true,true).withSurface(RoadFixtures.Surface.METAL));
    }
    // Determine exposed ends after all clipping, including rail crossings and branch lane masks.
    // Ramp footprint clipping can add several survey rows inside one paving unit.
    // Keep openings and bends, but do not restart the curb texture at every cut.
    private static List<Bed> mergeSurveyCuts(List<Bed> beds,RoadRibbon path){
        var result=new ArrayList<Bed>();
        for(int i=0;i<beds.size();){
            var first=beds.get(i++);double end=first.to();
            while(i<beds.size()){
                var next=beds.get(i);
                if(Math.abs(next.from()-end)>1e-7||next.to()>Math.floor(first.from()+1e-8)+1+1e-7
                        ||next.at()!=first.at()||next.width()!=first.width()||next.y()!=first.y()
                        ||next.shrubs()!=first.shrubs()||next.divider()!=first.divider())break;
                var a=path.band(path.station(first.from()),first.at());
                var b=path.band(path.station(next.to()),first.at());
                var mid=path.band(path.station(end),first.at());
                double t=(end-first.from())/(next.to()-first.from());
                boolean straight=true;
                for(int side:new int[]{-1,1}){
                    double x=first.at()+side*(first.width()/2+.1);
                    if(mid.at(x).distance(a.at(x).mix(b.at(x),t))>.0005){straight=false;break;}
                }
                if(!straight)break;
                end=next.to();i++;
            }
            result.add(new Bed(first.from(),end,first.at(),first.width(),first.y(),first.shrubs(),first.divider()));
        }
        return result;
    }
    private static void finishBeds(List<RoadFixtures.Part> out,List<Bed> slices,RoadRibbon path,double fullStart,double fullEnd,
            java.util.function.BiPredicate<Boolean,Double> continues,FacilityStrip strip){
        double start=path.stations().get(0).length(),end=path.length();
        if(strip!=null)continues=(side,at)->strip.continues(side);
        for(int i=0;i<slices.size();){
            int next=i+1;
            while(next<slices.size()&&Math.abs(slices.get(next-1).to()-slices.get(next).from())<=1e-6)next++;
            var first=slices.get(i);var last=slices.get(next-1);
            boolean closeStart=Math.abs(first.from()-start)>1e-6||(start>fullStart+1e-5?endsHere(path.branchSideAtStart(),first.at(),first.divider()):!continues.test(true,first.at()));
            boolean closeEnd=Math.abs(last.to()-end)>1e-6||(end<fullEnd-1e-5?endsHere(path.branchSideAtEnd(),last.at(),last.divider()):!continues.test(false,last.at()));
            double depth=Math.min(.18,(last.to()-first.from())/(strip==null?2:4));
            double innerStart=first.from()+(closeStart?depth:0),innerEnd=last.to()-(closeEnd?depth:0);
            for(;i<next;i++){
                var bed=slices.get(i);
                double a=Math.max(innerStart,bed.from()),b=Math.min(innerEnd,bed.to());
                if(strip!=null){
                    if(b-a>1e-6)fittedPlanting(out,strip.frame(path.station(a)),strip.frame(path.station(b)),bed);
                }else if(b>a)planting(out,new Section(path.band(path.station(a),bed.at()),path.band(path.station(b),bed.at()),(a+b)/2,false),
                        bed.at(),bed.width(),bed.y(),bed.shrubs());
                if(bed.from()<innerStart)cap(out,path,bed,bed.from(),Math.min(bed.to(),innerStart),strip);
                if(bed.to()>innerEnd)cap(out,path,bed,Math.max(bed.from(),innerEnd),bed.to(),strip);
            }
        }
    }
    private static void cap(List<RoadFixtures.Part> out,RoadRibbon path,Bed bed,double from,double to,FacilityStrip strip){
        if(to-from<=1e-6)return;
        var a=strip==null?path.band(path.station(from),bed.at()):strip.frame(path.station(from));
        var b=strip==null?path.band(path.station(to),bed.at()):strip.frame(path.station(to));
        double half=strip==null?Math.max(.08,bed.width()-.3)/2+.2:.5;
        double at=strip==null?bed.at():0;
        var lift=new Point3(0,bed.y(),0);
        var leftA=a.at(at-half).add(lift);var leftB=b.at(at-half).add(lift);
        var rightA=a.at(at+half).add(lift);var rightB=b.at(at+half).add(lift);
        double depth=to-from;
        out.add(new RoadFixtures.Part(leftA.mix(leftB,.5),rightA.mix(rightB,.5),depth,.35,STONE,true,true,
                leftA.sub(leftB).mul(1/depth),rightA.sub(rightB).mul(1/depth),RoadFixtures.Surface.CONCRETE));
    }
    record HedgeTier(double inset,double minimumWidth,double bottom,double height,int color){}
    static final List<HedgeTier> HEDGE=List.of(new HedgeTier(.25,.06,.26,.55,0xff72a14d),
            new HedgeTier(.425,.04,.82,.25,0xff80ae56));
    static final int CURB_COLOR=STONE;
    /** Decorative fill of an SR planting seat. Trees, edging and any other
     * feature must remain protected even on wide bearing strips. */
    public static boolean plantingFill(RoadFixtures.Part part){
        if(part.surface()==RoadFixtures.Surface.SOIL)return part.height()==.245&&part.color()==0xffcab5a0;
        if(part.surface()==RoadFixtures.Surface.LEAVES)for(var tier:HEDGE)
            if(part.color()==tier.color()&&part.height()==tier.height())return true;
        return false;
    }
    // Fit the same cross section on either side of a shared station, independent of authored width.
    private static void fittedPlanting(List<RoadFixtures.Part> out,RoadRibbon.Station a,RoadRibbon.Station b,Bed bed){
        double wa=a.widthScale(),wb=b.widthScale();
        double ca=CURB_WIDTH*Math.min(1,wa/BED_WIDTH),cb=CURB_WIDTH*Math.min(1,wb/BED_WIDTH);
        stripPart(out,a,b,0,0,wa-2*ca,wb-2*cb,bed.y()+.025,.245,0xffcab5a0,RoadFixtures.Surface.SOIL);
        if(bed.shrubs())for(var tier:HEDGE)
            stripPart(out,a,b,0,0,Math.max(tier.minimumWidth(),wa-2*tier.inset()),Math.max(tier.minimumWidth(),wb-2*tier.inset()),
                    bed.y()+tier.bottom(),tier.height(),tier.color(),RoadFixtures.Surface.LEAVES);
        for(int side:new int[]{-1,1})
            stripPart(out,a,b,side*(wa-ca)/2,side*(wb-cb)/2,ca,cb,bed.y(),CURB_HEIGHT,CURB_COLOR,RoadFixtures.Surface.CONCRETE);
    }
    private static void stripPart(List<RoadFixtures.Part> out,RoadRibbon.Station a,RoadRibbon.Station b,
            double xA,double xB,double wa,double wb,double y,double height,int color,RoadFixtures.Surface material){
        var lift=new Point3(0,y,0);
        var left=new Point3(a.rightX(),a.crossGrade(),a.rightZ());
        var right=new Point3(b.rightX(),b.crossGrade(),b.rightZ());
        double width=(wa+wb)/2;
        out.add(new RoadFixtures.Part(a.center().add(left.mul(xA)).add(lift),b.center().add(right.mul(xB)).add(lift),
                width,height,color,true,true,left.mul(wa/width),right.mul(wb/width),material));
    }
    private static void planting(List<RoadFixtures.Part> out,Section s,double at,double w,double y,boolean shrubs){
        double soil=Math.max(.08,w-.3);
        piece(out,s,at,y+.025,soil+.025,.245,0xffcab5a0,RoadFixtures.Surface.SOIL);
        if(shrubs){
            for(var tier:HEDGE)piece(out,s,at,y+tier.bottom(),Math.max(tier.minimumWidth(),w-2*tier.inset()),
                    tier.height(),tier.color(),RoadFixtures.Surface.LEAVES);
        }
        for(int side:new int[]{-1,1})piece(out,s,at+side*(soil/2+.1),y,CURB_WIDTH,CURB_HEIGHT,CURB_COLOR,RoadFixtures.Surface.CONCRETE);
    }
    private static void noise(List<RoadFixtures.Part> out,Section s,double at,double y,int side,FacilityStrip strip){
        piece(out,s,at,y,.42,.5,STONE,RoadFixtures.Surface.CONCRETE);
        piece(out,s,at,y+.5,.15,1.35,0xff36884a,RoadFixtures.Surface.METAL);
        piece(out,s,at,y+.52,.22,.09,STEEL,RoadFixtures.Surface.METAL);
        for(double rib=.23;rib<1.3;rib+=.16){
            piece(out,s,at,y+.5+rib,.188,.035,0xff4a9d5a,RoadFixtures.Surface.METAL);
        }
        piece(out,s,at,y+1.84,.22,.09,STEEL,RoadFixtures.Surface.METAL);
        piece(out,s,at,y+1.93,.05,.77,0xffbed3bf,RoadFixtures.Surface.GLASS);
        piece(out,s,at,y+2.7,.22,.08,STEEL,RoadFixtures.Surface.METAL);
        piece(out,s,at-side*.14,y+2.78,.32,.08,0xff397e46,RoadFixtures.Surface.METAL);
        piece(out,s,at-side*.33,y+2.86,.07,.145,STEEL,RoadFixtures.Surface.METAL);
        boolean regular=Math.abs(s.a().length()/2-Math.rint(s.a().length()/2))<1e-6;
        if(strip==null?regular:(regular||strip.connected(s.a()))&&strip.wallPost(s.a(),.15))
            post(out,s,at,y+.5,.15,2.28,STEEL);
        if(strip!=null&&strip.connected(s.b())&&strip.ownsPost(s.b()))
            post(out,new Section(s.b(),s.a(),s.mid(),s.raised()),at,y+.5,.15,2.28,STEEL);
    }
    private Streetscape(){}
}
