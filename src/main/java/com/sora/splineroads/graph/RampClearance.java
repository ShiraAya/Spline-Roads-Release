package com.sora.splineroads.graph;

import java.util.*;

/** Finds a continuous vertical corridor through stacked decks without moving authored knots. */
final class RampClearance {
    private static final double EPS=1e-7;
    private record Band(double low,double high){
        boolean contains(double y){return y>=low-EPS&&y<=high+EPS;}
        boolean overlaps(Band b){return low<=b.high+EPS&&high>=b.low-EPS;}
        double nearest(double y){return Math.max(low,Math.min(high,y));}
    }
    private record Reach(Band legal,Band possible){}
    private record FacePair(int first,int second){}
    private record SelfZone(List<FacePair> pairs){}
    private record Crossing(SelfZone zone,Point3 at,List<RoadEnvelope.Deck> faces){}
    private record Separation(double[] caps,double[] floors){}
    private record Bounds(double[] low,double[] high){
        @Override public boolean equals(Object other){return other instanceof Bounds b&&Arrays.equals(low,b.low)&&Arrays.equals(high,b.high);}
        @Override public int hashCode(){return 31*Arrays.hashCode(low)+Arrays.hashCode(high);}
    }
    private record State(Bounds bounds,double[] y,double cost){}
    private final RoadGraph.Segment draft;
    private final List<Point3> points;
    private final RoadRibbon footprint;
    private final double[] distance,preferred;
    private final boolean[] locked,authored;
    private final List<RampRouting.Clearance> spaces=new ArrayList<>();
    private List<SelfZone> selfZones;
    private int blockedAt;

    static double[] solve(RoadGraph.Segment draft,List<Point3> points,RoadRibbon footprint,double[] distance,double[] desired,int lead,int tail,
                          Set<Integer> anchors,boolean hasAuthored,LaneJunctions.Target from,LaneJunctions.Target to,RampRouting.ClearanceSurvey survey,Set<RoadEnvelope.Deck> required){
        if (ForceBuild.enabled()) return desired.clone();
        return new RampClearance(draft,points,footprint,distance,desired,lead,tail,anchors,hasAuthored,from,to,survey,required).solve();
    }
    /** Check world/terrain and non-geometric constraints; exact edited deck faces are checked by the caller. */
    static boolean preferredLimitsFeasible(RoadGraph.Segment draft,List<Point3> points,RoadRibbon footprint,double[] distance,double[] desired,int lead,int tail,
                          Set<Integer> anchors,boolean hasAuthored,LaneJunctions.Target from,LaneJunctions.Target to,RampRouting.ClearanceSurvey survey,Set<RoadEnvelope.Deck> required){
        if (ForceBuild.enabled()) return true;
        RampRouting.ClearanceSurvey limitsOnly=(p,r,y)->{
            var raw=survey.sample(p,r,y);
            return new RampRouting.Clearance(raw.minY(),raw.maxY(),raw.terrainFloor(),raw.excavatable(),
                    raw.obstacles().stream().filter(obstacle->obstacle.face()==null).toList());
        };
        var check=new RampClearance(draft,points,footprint,distance,desired,lead,tail,anchors,hasAuthored,from,to,limitsOnly,required);
        var low=new double[points.size()];var high=new double[points.size()];
        Arrays.fill(low,Double.NEGATIVE_INFINITY);Arrays.fill(high,Double.POSITIVE_INFINITY);
        var limits=new Bounds(low,high);Band previous=null;
        for(int i=0;i<points.size();i++){
            Band selected=null;
            for(var candidate:check.allowed(i,limits))if(candidate.contains(desired[i])){selected=candidate;break;}
            if(selected==null||previous!=null&&!check.corridor(i-1,previous,i,selected))return false;
            previous=selected;
        }
        return true;
    }
    private RampClearance(RoadGraph.Segment draft,List<Point3> points,RoadRibbon footprint,double[] distance,double[] desired,int lead,int tail,
                          Set<Integer> anchors,boolean hasAuthored,LaneJunctions.Target from,LaneJunctions.Target to,RampRouting.ClearanceSurvey survey,Set<RoadEnvelope.Deck> required){
        this.draft=draft;this.points=points;this.footprint=footprint;this.distance=distance;preferred=desired.clone();locked=new boolean[points.size()];authored=new boolean[points.size()];
        double half=draft.edge().profile().width()/2;
        var faces=RoadEnvelope.decks(footprint,draft.edge().profile().width(),0);
        for(int i=0;i<points.size();i++){
            var row=footprint.stations().get(i);
            double radius=Math.max(row.at(-half).distance(row.center()),row.at(half).distance(row.center()))+.25;
            var p=points.get(i);var raw=survey.sample(p,radius,desired[i]);var obstacles=new ArrayList<RampRouting.Obstacle>();
            for(var obstacle:raw.obstacles()){
                if(obstacle.face()!=null&&!required.contains(obstacle.face())){
                    boolean contact=false;
                    for(int j=Math.max(0,(i-1)*2);j<Math.min(faces.size(),(i+1)*2);j++)
                        if(RoadEnvelope.hasArea(RoadEnvelope.overlap(faces.get(j),obstacle.face()))){contact=true;break;}
                    if(!contact)continue;
                }
                boolean departure=i<=lead&&from!=null&&from.host().edge().alignment().equals(obstacle.pavement());
                boolean arrival=i>=tail&&to!=null&&to.host().edge().alignment().equals(obstacle.pavement());
                if(!departure&&!arrival)obstacles.add(obstacle);
            }
            spaces.add(new RampRouting.Clearance(raw.minY(),raw.maxY(),raw.terrainFloor(),raw.excavatable(),obstacles));
            authored[i]=hasAuthored&&anchors.contains(i)&&i>lead&&i<tail;
            locked[i]=i<=lead||i>=tail||authored[i];
            if(!locked[i]&&!draft.edge().structure().excavated()&&Double.isFinite(raw.terrainFloor()))preferred[i]=Math.max(preferred[i],raw.terrainFloor());
        }
    }
    private double[] solve(){
        var controls=new ArrayList<Integer>();for(int i=0;i<authored.length;i++)if(authored[i])controls.add(i);
        for(int i=0;i<controls.size();i++)for(int j=0;j<i;j++){
            int a=controls.get(i),b=controls.get(j);var p=points.get(a);var q=points.get(b);
            if(Math.hypot(p.x()-q.x(),p.z()-q.z())<1e-7&&Math.abs(preferred[a]-preferred[b])<draft.edge().clearance()+RoadEnvelope.THICKNESS+.25)
                throw new RoadEnvelope.Conflict(p,"两个明确控制点在匝道自身交叉处没有足够净空，请改变其中一个控制点的标高");
        }
        var low=new double[points.size()];var high=new double[points.size()];
        for(int i=0;i<low.length;i++){
            var s=spaces.get(i);low[i]=s.excavatable()?s.minY():Math.max(s.minY(),s.terrainFloor());high[i]=s.maxY();
            if(locked[i])low[i]=high[i]=preferred[i];
        }
        var initial=new Bounds(low,high);var y=profile(initial);
        var queue=new PriorityQueue<State>(Comparator.comparingDouble(State::cost));queue.add(new State(initial,y,cost(y)));
        var seen=new HashSet<Bounds>();seen.add(initial);RoadEnvelope.Conflict last=null;
        while(!queue.isEmpty()){
            var state=queue.remove();var crossing=crossing(state.y());if(crossing==null)return state.y();
            last=new RoadEnvelope.Conflict(crossing.at(),"匝道自身交叉处没有足够的上跨或下穿净空；请调整附近控制点标高或接点");
            double gap=draft.edge().clearance()+RoadEnvelope.THICKNESS+.25;
            // Adjacent triangles at one physical crossing have one level order.
            // Resolving them individually rebranched at every sampling seam and
            // could exhaust memory before advancing across a single loop mouth.
            // Use either branch's actual graded surface as the separating shape,
            // so a long sloping overlap is not forced onto a horizontal plateau.
            for(boolean secondAbove:new boolean[]{true,false})for(boolean keepLower:new boolean[]{true,false}){
                var separation=separation(crossing,state.y(),gap,secondAbove,keepLower);
                double minimum=Double.NEGATIVE_INFINITY,maximum=Double.POSITIVE_INFINITY,preferredCut=0;int count=0;
                for(int k=0;k<points.size();k++){
                    if(Double.isFinite(separation.caps()[k])){
                        minimum=Math.max(minimum,state.bounds().low()[k]-separation.caps()[k]);
                        preferredCut+=state.y()[k]-separation.caps()[k];count++;
                    }
                    if(Double.isFinite(separation.floors()[k])){
                        maximum=Math.min(maximum,state.bounds().high()[k]-separation.floors()[k]);
                        preferredCut+=state.y()[k]-separation.floors()[k];count++;
                    }
                }
                if(minimum>maximum+EPS)continue;
                var cuts=new TreeSet<Double>();
                for(double h:new double[]{minimum,maximum,0,preferredCut/Math.max(1,count)})
                    if(Double.isFinite(h))cuts.add(Math.max(minimum,Math.min(maximum,h)));
                for(int k=0;k<points.size();k++)for(double reference:new double[]{separation.caps()[k],separation.floors()[k]}){
                    if(!Double.isFinite(reference))continue;
                    for(var obstacle:spaces.get(k).obstacles())for(double h:new double[]{obstacle.below()-reference,obstacle.above()-reference})
                        if(h>=minimum-EPS&&h<=maximum+EPS)cuts.add(Math.max(minimum,Math.min(maximum,h)));
                }
                for(double cut:cuts){
                    var floor=state.bounds().low().clone();var ceiling=state.bounds().high().clone();
                    for(int k=0;k<points.size();k++){
                        if(Double.isFinite(separation.caps()[k]))ceiling[k]=Math.min(ceiling[k],separation.caps()[k]+cut);
                        if(Double.isFinite(separation.floors()[k]))floor[k]=Math.max(floor[k],separation.floors()[k]+cut);
                    }
                    var bounds=new Bounds(floor,ceiling);if(!seen.add(bounds))continue;
                    try{var fitted=profile(bounds);queue.add(new State(bounds,fitted,cost(fitted)));}
                    catch(RoadEnvelope.Conflict ignored){/* Try the other crossing order and available level. */}
                }
            }
        }
        throw last;
    }
    private double cost(double[] y){
        double cost=0;
        for(int i=0;i<y.length;i++){
            double length=i==0?0:distance[i]-distance[i-1],delta=y[i]-preferred[i];
            double below=Math.max(0,spaces.get(i).terrainFloor()-y[i]);if(!Double.isFinite(below))below=0;
            cost+=(delta*delta+.6*below*below)*Math.max(.01,length);
        }
        return cost;
    }
    private List<Band> allowed(int i,Bounds limits){
        var s=spaces.get(i);double min=Math.max(s.minY(),limits.low()[i]),max=Math.min(s.maxY(),limits.high()[i]);
        if(!s.excavatable())min=Math.max(min,s.terrainFloor());
        if(locked[i]){min=Math.max(min,preferred[i]);max=Math.min(max,preferred[i]);}
        if(min>max+EPS)return List.of();
        var blocked=new ArrayList<>(s.obstacles());blocked.sort(Comparator.comparingDouble(RampRouting.Obstacle::below));
        var result=new ArrayList<Band>();double at=min;
        for(var obstacle:blocked){
            if(obstacle.above()<=at+EPS||obstacle.below()>=max-EPS)continue;
            if(obstacle.below()>=at-EPS)result.add(new Band(at,Math.min(max,obstacle.below())));
            at=Math.max(at,obstacle.above());if(at>max+EPS)break;
        }
        if(at<=max+EPS)result.add(new Band(Math.min(at,max),max));return result;
    }
    private double[] profile(Bounds bounds){
        var legal=new ArrayList<List<Band>>();double min=Double.POSITIVE_INFINITY,max=Double.NEGATIVE_INFINITY,smallest=Double.POSITIVE_INFINITY;
        for(int i=0;i<points.size();i++){
            var bands=allowed(i,bounds);if(bands.isEmpty())throw failure(i);legal.add(bands);
            min=Math.min(min,bands.get(0).low());max=Math.max(max,bands.get(bands.size()-1).high());
            if(i>0&&distance[i]-distance[i-1]>1e-8)smallest=Math.min(smallest,distance[i]-distance[i-1]);
        }
        // The preferred grade shapes the result; it is never a maximum-grade rejection.
        double largest=Math.max(.15,(max-min)/Math.max(1e-8,smallest));
        for(double grade=.15;;grade=Math.min(largest,grade*2)){
            var fitted=atGrade(legal,grade);if(fitted!=null)return fitted;
            if(grade>=largest)throw failure(blockedAt);
        }
    }
    private double[] atGrade(List<List<Band>> legal,double grade){
        var reachable=new ArrayList<List<Reach>>();var first=new ArrayList<Reach>();
        for(var band:legal.get(0))first.add(new Reach(band,band));reachable.add(first);
        for(int i=1;i<legal.size();i++){
            double rise=grade*(distance[i]-distance[i-1]);var next=new ArrayList<Reach>();
            for(var band:legal.get(i)){
                var ranges=new ArrayList<Band>();
                for(var previous:reachable.get(i-1)){
                    // Different free levels cannot be joined by jumping through the deck
                    // between adjacent stations. Lock points still share their enclosing corridor.
                    if(!corridor(i-1,previous.legal(),i,band))continue;
                    double lo=Math.max(band.low(),previous.possible().low()-rise),hi=Math.min(band.high(),previous.possible().high()+rise);
                    if(lo<=hi+EPS)ranges.add(new Band(Math.min(lo,hi),hi));
                }
                ranges.sort(Comparator.comparingDouble(Band::low));Band merged=null;
                for(var range:ranges){
                    if(merged==null)merged=range;
                    else if(range.low()<=merged.high()+EPS)merged=new Band(merged.low(),Math.max(merged.high(),range.high()));
                    else{next.add(new Reach(band,merged));merged=range;}
                }
                if(merged!=null)next.add(new Reach(band,merged));
            }
            if(next.isEmpty()){blockedAt=i;return null;}reachable.add(next);
        }
        var result=new double[points.size()];Reach selected=null;double best=Double.POSITIVE_INFINITY;
        int n=result.length-1;
        for(var candidate:reachable.get(n)){double y=candidate.possible().nearest(preferred[n]),score=preference(n,y,y);if(score<best){best=score;selected=candidate;result[n]=y;}}
        for(int i=n-1;i>=0;i--){
            double rise=grade*(distance[i+1]-distance[i]);Reach chosen=null;best=Double.POSITIVE_INFINITY;
            for(var candidate:reachable.get(i)){
                if(!corridor(i,candidate.legal(),i+1,selected.legal()))continue;
                double lo=Math.max(candidate.possible().low(),result[i+1]-rise),hi=Math.min(candidate.possible().high(),result[i+1]+rise);
                if(lo>hi+EPS)continue;
                double y=new Band(Math.min(lo,hi),hi).nearest(preferred[i]),score=preference(i,y,result[i+1]);
                if(score<best){best=score;chosen=candidate;result[i]=y;}
            }
            if(chosen==null){blockedAt=i;return null;}selected=chosen;
        }
        return result;
    }
    private double preference(int i,double y,double next){double d=y-preferred[i],slope=y-next,depth=Math.max(0,spaces.get(i).terrainFloor()-y);if(!Double.isFinite(depth))depth=0;return d*d+.6*depth*depth+.05*slope*slope;}
    private boolean corridor(int a,Band first,int b,Band second){
        if(first.overlaps(second))return true;
        // A hard knot narrows a free interval to one number; restore the free
        // interval before checking which side of each persistent deck it occupies.
        double one=(first.low()+first.high())/2,two=(second.low()+second.high())/2;
        for(var left:spaces.get(a).obstacles())for(var right:spaces.get(b).obstacles()){
            if(left.pavement()!=null&&left.pavement().equals(right.pavement())
                    &&left.below()<=right.above()+EPS&&left.above()>=right.below()-EPS
                    &&(one<=left.below()+EPS&&two>=right.above()-EPS||two<=right.below()+EPS&&one>=left.above()-EPS))return false;
            if(left.below()<=right.above()+EPS&&left.above()>=right.below()-EPS
                    &&(one<=left.below()+EPS&&two>=right.above()-EPS||two<=right.below()+EPS&&one>=left.above()-EPS))return false;
        }
        return true;
    }
    private RoadEnvelope.Conflict failure(int i){
        var p=points.get(i);var s=spaces.get(i);String cause="沿线道路或设施之间没有连续的净空区间";
        for(var obstacle:s.obstacles())if(preferred[i]>obstacle.below()+EPS&&preferred[i]<obstacle.above()-EPS){
            cause=String.format(Locale.ROOT,"%s净空不足：下穿路面须不高于 Y %.2f，上跨须不低于 Y %.2f",obstacle.label(),obstacle.below(),obstacle.above());break;
        }
        if(locked[i])cause=(authored[i]?"明确控制点的标高受限，":"车道接入段须保持主路标高，")+cause;
        else if(!s.excavatable()&&s.terrainFloor()>s.maxY())cause="所选结构的地表高度超过世界可建造高度";
        return new RoadEnvelope.Conflict(p,cause+String.format(Locale.ROOT,"（%.2f, %.2f, %.2f）",p.x(),preferred[i],p.z()));
    }
    private Crossing crossing(double[] y){
        var lifted=new ArrayList<RoadRibbon.Station>();for(int i=0;i<y.length;i++){
            var row=footprint.stations().get(i);var p=points.get(i);
            lifted.add(new RoadRibbon.Station(new Point3(p.x(),y[i],p.z()),row.rightX(),row.rightZ(),row.length(),row.widthScale(),row.widening(),row.crossGrade()));
        }
        var faces=RoadEnvelope.decks(new RoadRibbon(lifted),draft.edge().profile().width(),draft.edge().clearance());
        if(selfZones==null)selfZones=contactZones(faces);
        for(var zone:selfZones)for(var pair:zone.pairs()){
            var face=faces.get(pair.first());var other=faces.get(pair.second());
            var conflict=RoadEnvelope.check(face,other);if(conflict==null)continue;
            if(Math.abs(distance[face.strip()]-distance[other.strip()])<draft.edge().profile().width()*1.5)
                throw new RoadEnvelope.Conflict(conflict.at(),"匝道转弯内侧路面回折，请调整附近控制点或接点");
            return new Crossing(zone,conflict.at(),faces);
        }
        return null;
    }
    /** Connected components in (first strip, second strip), independent of Y. */
    private static List<SelfZone> contactZones(List<RoadEnvelope.Deck> faces){
        var index=new DeckClipIndex(faces);var ids=new IdentityHashMap<RoadEnvelope.Deck,Integer>();
        for(int i=0;i<faces.size();i++)ids.put(faces.get(i),i);
        var cells=new TreeMap<Long,List<FacePair>>();var peers=new ArrayList<RoadEnvelope.Deck>();
        for(int i=0;i<faces.size();i++){
            var face=faces.get(i);peers.clear();index.collect(face.a(),face.b(),face.c(),face.c(),peers);
            for(var other:peers){
                int j=ids.get(other);if(j>=i||face.strip()-other.strip()<=1)continue;
                if(!RoadEnvelope.hasArea(RoadEnvelope.overlap(face,other)))continue;
                cells.computeIfAbsent(pairKey(other.strip(),face.strip()),key->new ArrayList<>()).add(new FacePair(j,i));
            }
        }
        var result=new ArrayList<SelfZone>();
        while(!cells.isEmpty()){
            var pending=new ArrayDeque<Long>();pending.add(cells.firstKey());var pairs=new ArrayList<FacePair>();
            while(!pending.isEmpty()){
                long key=pending.remove();var part=cells.remove(key);if(part==null)continue;pairs.addAll(part);
                int first=(int)(key>>>32),second=(int)key;
                for(int a=first-1;a<=first+1;a++)for(int b=second-1;b<=second+1;b++)
                    if(cells.containsKey(pairKey(a,b)))pending.add(pairKey(a,b));
            }
            result.add(new SelfZone(List.copyOf(pairs)));
        }
        return List.copyOf(result);
    }
    private static long pairKey(int first,int second){return ((long)first<<32)|(second&0xffffffffL);}
    private Separation separation(Crossing crossing,double[] y,double gap,boolean secondAbove,boolean keepLower){
        var caps=new double[y.length];var floors=new double[y.length];
        Arrays.fill(caps,Double.POSITIVE_INFINITY);Arrays.fill(floors,Double.NEGATIVE_INFINITY);
        for(var pair:crossing.zone().pairs()){
            int lower=secondAbove?pair.first():pair.second(),upper=secondAbove?pair.second():pair.first();
            int held=keepLower?lower:upper,projected=keepLower?upper:lower;
            var reference=crossing.faces().get(held);var face=crossing.faces().get(projected);
            for(int row=reference.strip()-1;row<=reference.strip();row++){
                if(keepLower)caps[row]=Math.min(caps[row],y[row]);else floors[row]=Math.max(floors[row],y[row]);
            }
            var vertices=List.of(face.a(),face.b(),face.c());
            for(int v=0;v<3;v++){
                int row=face.strip()-(v==0||v==1&&projected%2==0?1:0);var point=vertices.get(v);
                double bound=reference.yAt(point)-(point.y()-y[row])+(keepLower?gap:-gap);
                if(keepLower)floors[row]=Math.max(floors[row],bound);else caps[row]=Math.min(caps[row],bound);
            }
        }
        return new Separation(caps,floors);
    }
}
