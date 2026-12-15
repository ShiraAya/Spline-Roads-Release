package com.sora.splineroads.graph;

import java.util.*;

/** Bicycle floors are measured along the host alignment. A section can continue across a construction seam. */
public final class CycleUnderpass {
    public static final double HEADROOM=4.4,ROOF=.25,GRADE=.16;
    public record Span(String band,double left,double right,double start,double from,double to,double end,double drop){
        public Span{
            if(band==null||band.isBlank()||!(left<right&&start<from&&from<=to&&to<end&&drop>0)||
                    !Double.isFinite(left+right+start+from+to+end+drop))throw new IllegalArgumentException("无效的非机动车道下穿范围");
        }
        public Span shift(double d){return new Span(band,left,right,start+d,from+d,to+d,end+d,drop);}
        double height(double d){
            if(d<=start||d>=end)return 0;
            double t=d<from?(d-start)/(from-start):d>to?(end-d)/(end-to):1;
            return -drop*t*t*t*(10+t*(-15+6*t));
        }
    }
    static double offset(List<Span> spans,double d,double lateral){
        for(var s:spans)if(lateral>s.left()&&lateral<s.right()&&d>s.start()&&d<s.end())return s.height(d);
        return 0;
    }
    static RoadRibbon sample(RoadRibbon path,List<Span> spans){
        if(spans.isEmpty())return path;
        var ticks=new TreeSet<Double>();for(var s:path.stations())ticks.add(s.length());
        for(var s:spans){
            for(double d:new double[]{s.start(),s.from(),s.to(),s.end()})if(d>0&&d<path.length())addTick(ticks,d);
            for(double d=Math.max(0,s.start());d<Math.min(s.end(),path.length());d+=1)addTick(ticks,d);
        }
        return new RoadRibbon(ticks.stream().map(path::station).toList(),spans,path.curbRamps(),path.branchSideAtStart(),path.branchSideAtEnd(),path.plainPavement(),path.crossingPaintGaps());
    }
    private static void addTick(TreeSet<Double> ticks,double d){
        var a=ticks.floor(d);var b=ticks.ceiling(d);
        if((a==null||d-a>1e-6)&&(b==null||b-d>1e-6))ticks.add(d);
    }
    /** Channelized near-side turns share a level street crossing. Only a ramp
     * or an explicitly authored grade connection may lower the cycle track. */
    public static boolean requiresSeparation(RoadGraph.Segment road){
        return road.edge().profile().roadClass()==CrossSection.RoadClass.RAMP||road.edge().ordinaryGradeConnection();
    }
    public record Core(double from,double to,double drop){}
    public static List<Core> hits(RoadRibbon path,double left,double right,double lift,List<RoadEnvelope.Deck> obstacles){
        return obstacles.isEmpty()?List.of():hits(path,left,right,lift,new DeckClipIndex(obstacles));
    }
    private static List<Core> hits(RoadRibbon path,double left,double right,double lift,DeckClipIndex obstacles){
        var hits=new ArrayList<Core>();var nearby=new ArrayList<RoadEnvelope.Deck>();
        var projected=new HashMap<Point3,Double>();
        for(var track:RoadEnvelope.strip(path,left,right,lift,HEADROOM)){
            nearby.clear();obstacles.collect(track.a(),track.b(),track.c(),track.c(),nearby);
            // The index is only a conservative broad phase. Keep the original
            // exact collision/height checks and the original obstacle order.
            for(var obstacle:nearby){
                if(RoadEnvelope.check(track,obstacle)==null)continue;
                var overlap=RoadEnvelope.overlap(track,obstacle);
                double lo=Double.POSITIVE_INFINITY,hi=-lo,drop=0;
                for(var p:overlap){
                    double d=projected.computeIfAbsent(p,point->Gantries.project(path,point));lo=Math.min(lo,d);hi=Math.max(hi,d);
                    drop=Math.max(drop,track.yAt(p)-obstacle.yAt(p)+obstacle.thickness()+HEADROOM+ROOF+.10);
                }
                if(hi>lo+1e-6&&drop>0)hits.add(new Core(Math.max(0,lo-.4),Math.min(path.length(),hi+.4),drop));
            }
        }
        return hits;
    }
    public static List<Span> fit(String id,double left,double right,List<Core> obstacles,double gradeRoom,double length){
        if(obstacles.isEmpty())return List.of();
        // The nominal grade chooses a comfortable approach when space exists; it never rejects a valid shorter connection.
        double advisory=Double.isFinite(gradeRoom)&&gradeRoom>.001?gradeRoom:GRADE;
        var cores=new ArrayList<>(obstacles);cores.sort(Comparator.comparingDouble(Core::from));
        var fitted=new ArrayList<Span>();
        for(var core:cores){
            double from=core.from(),to=core.to(),drop=core.drop();
            double lead=Math.max(24,1.875*drop/advisory);
            while(!fitted.isEmpty()&&fitted.get(fitted.size()-1).end()>from-lead){
                var last=fitted.remove(fitted.size()-1);from=Math.min(from,last.from());to=Math.max(to,last.to());
                drop=Math.max(drop,last.drop());lead=Math.max(24,1.875*drop/advisory);
            }
            if(from<=.001||to>=length-.001)throw new IllegalArgumentException("非机动车道下穿覆盖道路端点，无法保持端点连接");
            fitted.add(new Span(id,left,right,Math.max(0,from-lead),from,to,Math.min(length,to+lead),drop));
        }
        return fitted;
    }
    /** Geometry belongs to one planning call. Identity keys keep before/after
     * copies of an edge distinct even when they share the same stable UUID. */
    public static final class PlanningGeometry {
        private final Map<RoadGraph.Segment,RoadRibbon> actual=new IdentityHashMap<>(),plain=new IdentityHashMap<>();
        private final Map<RoadGraph.Segment,List<RoadEnvelope.Deck>> decks=new IdentityHashMap<>();
        private final Map<UUID,RoadGraph.Segment> current;
        public PlanningGeometry(){current=null;}
        private PlanningGeometry(Map<UUID,RoadGraph.Segment> current){this.current=current;}
        public static PlanningGeometry forInspection(){return new PlanningGeometry(new HashMap<>());}
        // RoadGraph.segment creates wrappers. Only identical immutable inputs
        // can share ribbons/decks across steps. Never cache plans or terrain.
        private RoadGraph.Segment key(RoadGraph.Segment road){
            if(current==null)return road;
            var id=road.edge().id();var prior=current.get(id);
            if(prior!=null){
                if(prior.start()==road.start()&&prior.end()==road.end()&&prior.edge()==road.edge())return prior;
                actual.remove(prior);plain.remove(prior);decks.remove(prior);
            }
            current.put(id,road);return road;
        }
        public RoadRibbon actual(RoadGraph.Segment road){return actual.computeIfAbsent(key(road),RoadGraph.Segment::ribbon);}
        public RoadRibbon plain(RoadGraph.Segment road){
            return plain.computeIfAbsent(key(road),s->s.edge().cycleSpans().isEmpty()?actual(s):
                    new RoadGraph.Segment(s.start(),s.end(),s.edge().withCycleSpans(List.of())).ribbon());
        }
        private List<RoadEnvelope.Deck> decks(RoadGraph.Segment road){
            return decks.computeIfAbsent(key(road),s->RoadEnvelope.decks(actual(s),s.edge().profile(),s.edge().clearance()));
        }
    }
    /** Shared preview/server planner. Only cycle bands change elevation; motor
     * lanes and pedestrian bands retain their authored horizontal/vertical route. */
    public static Map<UUID,List<Span>> plan(List<RoadGraph.Segment> chain,Collection<RoadGraph.Segment> branches,Collection<RoadGraph.Segment> railways){
        return plan(chain,branches,railways,new PlanningGeometry());
    }
    public static Map<UUID,List<Span>> plan(List<RoadGraph.Segment> chain,Collection<RoadGraph.Segment> branches,Collection<RoadGraph.Segment> railways,PlanningGeometry geometry){
        if(chain.isEmpty()||chain.get(0).edge().profile().bands().stream().noneMatch(b->b.kind()==CrossSection.Kind.CYCLE))return Map.of();
        var ramps=new ArrayList<RoadEnvelope.Deck>();var rails=new ArrayList<RoadEnvelope.Deck>();
        for(var road:branches)if(requiresSeparation(road))ramps.addAll(geometry.decks(road));
        for(var road:railways)rails.addAll(geometry.decks(road));
        if(ramps.isEmpty())return Map.of();
        var rampIndex=new DeckClipIndex(ramps);var railIndex=new DeckClipIndex(rails);
        var paths=chain.stream().map(geometry::plain).toList();
        double total=paths.stream().mapToDouble(RoadRibbon::length).sum();var result=new HashMap<UUID,List<Span>>();
        for(var band:chain.get(0).edge().profile().bands())if(band.kind()==CrossSection.Kind.CYCLE){
            var cores=new ArrayList<Core>();var beds=new ArrayList<Core>();double offset=0,maxGrade=0,minRatio=1;
            for(int i=0;i<chain.size();i++){
                var profile=chain.get(i).edge().profile();var local=bandRange(profile,band.id());var path=paths.get(i);
                for(var core:hits(path,local[0],local[1],local[2],rampIndex))cores.add(new Core(core.from()+offset,core.to()+offset,core.drop()));
                if(!rails.isEmpty())for(var core:hits(path,local[0],local[1],local[2],railIndex))beds.add(new Core(core.from()+offset,core.to()+offset,core.drop()));
                for(int j=1;j<path.stations().size();j++){
                    var a=path.stations().get(j-1);var b=path.stations().get(j);var delta=b.at((local[0]+local[1])/2).sub(a.at((local[0]+local[1])/2));
                    double run=Math.hypot(delta.x(),delta.z());if(run>1e-6){maxGrade=Math.max(maxGrade,Math.abs(delta.y())/run);minRatio=Math.min(minRatio,run/(b.length()-a.length()));}
                }
                offset+=path.length();
            }
            var first=bandRange(chain.get(0).edge().profile(),band.id());List<Span> spans;
            while(true){
                spans=fit(band.id(),first[0],first[1],cores,(GRADE-maxGrade)*minRatio,total);
                var current=spans;var added=beds.stream().filter(c->current.stream().anyMatch(s->s.end()>c.from()&&s.start()<c.to())).toList();
                if(added.isEmpty())break;cores.addAll(added);beds.removeAll(added);
            }
            offset=0;
            for(int i=0;i<chain.size();i++){
                double end=offset+paths.get(i).length();var local=bandRange(chain.get(i).edge().profile(),band.id());
                for(var span:spans)if(span.end()>offset&&span.start()<end)
                    result.computeIfAbsent(chain.get(i).edge().id(),id->new ArrayList<>()).add(new Span(span.band(),local[0],local[1],span.start()-offset,span.from()-offset,span.to()-offset,span.end()-offset,span.drop()));
                offset=end;
            }
        }
        result.replaceAll((id,spans)->List.copyOf(spans));return Map.copyOf(result);
    }
    private static double[] bandRange(CrossSection profile,String id){
        double left=-profile.width()/2;for(var band:profile.bands()){double right=left+band.width();if(band.id().equals(id))return new double[]{left,right,band.height()};left=right;}
        throw new IllegalArgumentException("相连道路缺少非机动车道 "+id);
    }
    public static List<RoadCut.Cavity> openCuts(RoadRibbon path,CrossSection section){
        var result=new ArrayList<RoadCut.Cavity>();var raw=new RoadRibbon(path.stations());
        for(var span:path.cycleSpans()){
            var band=section.bands().stream().filter(b->b.id().equals(span.band())).findFirst().orElseThrow();
            var floor=RoadEnvelope.strip(path,span.left(),span.right(),band.height(),0);
            var surface=RoadEnvelope.strip(raw,span.left(),span.right(),band.height(),0);
            for(int i=0;i<floor.size();i++){
                int strip=floor.get(i).strip();
                double d=(path.stations().get(strip-1).length()+path.stations().get(strip).length())/2;
                if(d>span.start()&&d<span.end()&&(d<span.from()||d>span.to()))
                    result.add(new RoadCut.Cavity(floor.get(i),surface.get(i)));
            }
        }
        return result;
    }
    static void lining(List<RoadFixtures.Part> out,RoadRibbon ribbon,CrossSection section){
        if(ribbon.cycleSpans().isEmpty())return;
        var stations=ribbon.stations();
        for(var span:ribbon.cycleSpans()){
            double lift=section.bands().stream().filter(b->b.id().equals(span.band())).mapToDouble(CrossSection.Band::height).findFirst().orElse(0);
            for(int i=1;i<stations.size();i++){
                var a=stations.get(i-1);var b=stations.get(i);double mid=(a.length()+b.length())*.5;
                if(mid<=span.start()||mid>=span.end())continue;
                var fa=ribbon.band(a,(span.left()+span.right())*.5);var fb=ribbon.band(b,(span.left()+span.right())*.5);
                double h=Math.min(HEADROOM+ROOF,Math.max(-span.height(a.length()),-span.height(b.length())));
                for(double x:new double[]{span.left()+.10,span.right()-.10}){
                    var p=RoadFixtures.offset(fa.at(x),0,lift,0);var q=RoadFixtures.offset(fb.at(x),0,lift,0);
                    // A narrowing carriageway translates this wall sideways.
                    // Its end faces still belong to the actual road cross sections,
                    // rather than the normal of that diagonal wall segment.
                    var rightA=fa.at(x+.10).sub(fa.at(x-.10)).mul(5);
                    var rightB=fb.at(x+.10).sub(fb.at(x-.10)).mul(5);
                    out.add(new RoadFixtures.Part(p,q,.20,Math.max(.01,h),0xffa7aca9,true,true,rightA,rightB,RoadFixtures.Surface.CONCRETE));
                }
                for(double x:new double[]{span.left()+.32,span.right()-.32}){
                    out.add(new RoadFixtures.Part(RoadFixtures.offset(fa.at(x),0,lift+.014,0),RoadFixtures.offset(fb.at(x),0,lift+.014,0),.12,.008,0xffeeeeee,false,true).withSurface(RoadFixtures.Surface.ROAD_MARKING));
                }
                if(mid<span.from()||mid>span.to())continue;
                double x=(span.left()+span.right())*.5;
                out.add(new RoadFixtures.Part(RoadFixtures.offset(fa.at(x),0,lift+HEADROOM,0),RoadFixtures.offset(fb.at(x),0,lift+HEADROOM,0),
                    span.right()-span.left(),ROOF,0xffa7aca9,true,true,new Point3(a.rightX(),0,a.rightZ()),new Point3(b.rightX(),0,b.rightZ()),RoadFixtures.Surface.CONCRETE));
            }
        }
    }
    private CycleUnderpass(){}
}
