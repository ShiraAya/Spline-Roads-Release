package com.sora.splineroads.graph;

import java.util.*;

/** Excavation heights and retaining walls are separate quantities. All measurements are relative to the road. */
public final class RoadCut {
    public static final double HEADROOM=6, COVER=7.05, MAX_DEPTH=96, LIP=.5, LINING=1.55;
    public static final double WALL_WIDTH=1.6;
    /** Taller open cuts retain their natural rock/soil face above this lower retaining wall. */
    public static final double MAX_OPEN_WALL_HEIGHT=8;
    private static final double OPEN_WALL_RISE=1;

    /** A bounded upper envelope of the actual roadside soil, with a 1:1 longitudinal transition.
     * Work in world heights so a descending road can retain a level crest. A distant peak only
     * contributes after subtracting its along-road distance, instead of raising a nine-metre plateau. */
    public static double[] openWallHeights(RoadRibbon path,double[] depths,double lateral){
        double[] result=new double[depths.length],elevation=new double[depths.length];
        for(int i=0;i<depths.length;i++)elevation[i]=path.station(Math.min(i+.5,path.length())).at(lateral).y();
        int radius=(int)Math.ceil(MAX_OPEN_WALL_HEIGHT/OPEN_WALL_RISE);
        for(int i=0;i<depths.length;i++){
            double height=Math.min(MAX_OPEN_WALL_HEIGHT,depths[i]+LIP);
            for(int j=Math.max(0,i-radius);j<=Math.min(depths.length-1,i+radius);j++){
                double target=Math.min(MAX_OPEN_WALL_HEIGHT,depths[j]+LIP)+elevation[j]-elevation[i];
                height=Math.max(height,target-Math.abs(j-i)*OPEN_WALL_RISE);
            }
            result[i]=Math.min(MAX_OPEN_WALL_HEIGHT,Math.max(1.2,height));
        }
        return result;
    }
    /** A broad buried part of a road is a mountainside bore even if its outer shoulder is exposed.
     * A single narrow rock rib still uses an open cut. This is a geometric minimum width,
     * independent of the arbitrary height of the highest mountain column. */
    public static double minimumCoveredWidth(double roadWidth){
        return Math.min(3,Math.max(1.5,roadWidth*.25));
    }
    public record Span(double from,double to,double clearance,double left,double right,boolean roof){
        public Span{
            if(!Double.isFinite(from)||!Double.isFinite(to)||from<0||to<=from||
               !Double.isFinite(clearance)||clearance<=0||!Double.isFinite(left)||!Double.isFinite(right)||left<0||right<0)
                throw new IllegalArgumentException("挖方区间无效");
        }
    }
    public record Layout(boolean resolved,List<Span> spans){
        public static final Layout NONE=new Layout(false,List.of());
        public Layout{spans=List.copyOf(spans);}
        public Layout within(double from,double to){
            if(spans.isEmpty())return this;
            var sliced=new ArrayList<Span>();
            for(var s:spans){
                double a=Math.max(s.from,from),b=Math.min(s.to,to);
                if(b>a+1e-7)sliced.add(new Span(a-from,b-from,s.clearance,s.left,s.right,s.roof));
            }
            return new Layout(resolved,sliced);
        }
    }
    /** Join brief interruptions without turning a real covered bore into an open trench. */
    public static void normalize(int[] kind){
        record Run(int a,int b,int type){int size(){return b-a;}}
        while(true){
            var runs=new ArrayList<Run>();
            for(int i=0;i<kind.length;){
                int end=i+1;while(end<kind.length&&kind[end]==kind[i])end++;
                runs.add(new Run(i,end,kind[i]));i=end;
            }
            Run best=null;int replacement=0;
            for(int i=1;i+1<runs.size();i++){
                var a=runs.get(i-1);var b=runs.get(i);var c=runs.get(i+1);
                // A short ridge can have tens of metres of cover. Demoting its tunnel
                // classification would replace headroom with the full terrain depth and
                // excavate a shaft to the mountain top merely because the ridge is short.
                if(b.type==2&&a.type!=2)continue;
                if(a.type==c.type&&b.size()<=24&&a.size()>b.size()&&c.size()>b.size()&&(best==null||b.size()<best.size())){
                    best=b;replacement=a.type;
                }
            }
            if(best==null)return;
            Arrays.fill(kind,best.a,best.b,replacement);
        }
    }
    public record Cavity(RoadEnvelope.Deck floor,RoadEnvelope.Deck ceiling){}
    private record Rib(double x,double y){}

    // SR 2.2 uses an elliptical crown, faceted into strips shared by the shell and excavation.
    private static List<Rib> ribs(RoadGraph.Structure structure,double half,double head){
        double outer=half+LINING;
        if(structure!=RoadGraph.Structure.ROUND_TUNNEL&&structure!=RoadGraph.Structure.ARCH_TUNNEL)
            return List.of(new Rib(-outer,head),new Rib(outer,head));
        boolean round=structure==RoadGraph.Structure.ROUND_TUNNEL;
        double radius=(head/2+1)/Math.sqrt(1-half*half/(outer*outer));
        int bands=round?16:Math.max(16,(int)Math.ceil(half/3));
        var points=new ArrayList<Rib>();
        for(int i=0;i<=bands;i++){
            double u=2.0*i/bands-1,angle=u*Math.PI/2;
            points.add(round?new Rib(outer*Math.sin(angle),head/2+radius*Math.cos(angle)):
                new Rib(outer*u,head+Math.min(4,half*.38)*Math.sqrt(Math.max(0,1-u*u))));
        }
        return points;
    }
    private static double ceiling(List<Rib> ribs,double at){
        for(int i=1;i<ribs.size();i++){
            var l=ribs.get(i-1);var r=ribs.get(i);
            if(at<=r.x)return l.y+(r.y-l.y)*(at-l.x)/(r.x-l.x);
        }
        return ribs.get(ribs.size()-1).y;
    }
    private static double roofThickness(RoadGraph.Structure structure,boolean portal){
        return (structure==RoadGraph.Structure.ROUND_TUNNEL?.65:1.05)+(portal?.05:0);
    }
    static double closedWallHeight(RoadGraph.Structure structure,double half,double head){
        return ceiling(ribs(structure,half,head),half-.05);
    }
    static double outsideCrownHeight(RoadGraph.Structure type,double half,double head,boolean portal){
        double outer=half+LINING;
        return Math.max(closedWallHeight(type,half,head),ceiling(ribs(type,half,head),outer)+roofThickness(type,portal));
    }
    public static double portalTopHeight(RoadGraph.Structure structure,double half,double head,double lateral){
        if(structure!=RoadGraph.Structure.ARCH_TUNNEL&&structure!=RoadGraph.Structure.ROUND_TUNNEL)
            return head+roofThickness(structure,true);
        return ceiling(ribs(structure,half,head),lateral)+roofThickness(structure,true);
    }
    private static RoadEnvelope.Deck face(Point3 a,Point3 b,Point3 c){return new RoadEnvelope.Deck(a,b,c,0,-1,0);}
    private static Point3 liningBase(RoadRibbon.Station station,double half,double lateral){
        double edge=Math.max(-half,Math.min(half,lateral)),extra=lateral-edge;
        return RoadFixtures.offset(station.at(edge),extra*station.rightX(),0,extra*station.rightZ());
    }
    public static List<Cavity> interiors(RoadRibbon path,RoadGraph.Edge edge){
        var result=new ArrayList<Cavity>();double half=edge.profile().width()/2;
        for(var span:edge.excavation().spans()){
            var a=path.station(span.from);var b=path.station(span.to);
            var crown=ribs(edge.structure(),half,span.clearance);
            boolean curved=edge.structure()==RoadGraph.Structure.ARCH_TUNNEL||edge.structure()==RoadGraph.Structure.ROUND_TUNNEL;
            for(int i=1;i<crown.size();i++){
                var l=crown.get(i-1);var r=crown.get(i);
                double left=curved?l.x:Math.max(-half,l.x),right=curved?r.x:Math.min(half,r.x);
                var p=liningBase(a,half,left);var q=liningBase(a,half,right);var t=liningBase(b,half,left);var u=liningBase(b,half,right);
                var lp=RoadFixtures.offset(p,0,l.y,0);var rq=RoadFixtures.offset(q,0,r.y,0);
                var lt=RoadFixtures.offset(t,0,l.y,0);var ru=RoadFixtures.offset(u,0,r.y,0);
                result.add(new Cavity(face(p,q,u),face(lp,rq,ru)));result.add(new Cavity(face(p,u,t),face(lp,ru,lt)));
            }
        }
        return result;
    }
    // Lighting is recessed into the structural soffit. Reuse the same strip coordinates
    // for the lens and the roof so curved and graded spans join without a step.
    private static List<Rib> lightingRibs(List<Rib> original,double half){
        var split=new TreeMap<Double,Rib>();
        double at=Math.max(0,half-.35),radius=Math.min(.11,half*.2);
        for(var rib:original)
            if(Math.abs(Math.abs(rib.x)-at)>=radius)split.put(rib.x,rib);
        for(int side:new int[]{-1,1})for(double x:new double[]{side*at-radius,side*at+radius})
            split.putIfAbsent(x,new Rib(x,ceiling(original,x)));
        return List.copyOf(split.values());
    }
    static boolean portalSpan(List<Span> spans,int i,double length){
        var s=spans.get(i);
        if(!s.roof)return false;
        boolean starts=s.from>1e-6&&(i==0||!spans.get(i-1).roof||spans.get(i-1).to<s.from-1e-6);
        boolean ends=s.to<length-1e-6&&(i+1==spans.size()||!spans.get(i+1).roof||spans.get(i+1).from>s.to+1e-6);
        return starts||ends;
    }
    /** Only separately directed carriageways have a physical dividing line. A BOTH
     * lane is a single shared lane. Asymmetric sections need not divide at x=0. */
    static record MedianWall(double center,double width){
        static MedianWall forEdge(RoadGraph.Edge edge){
            if(!edge.profile().bridge().tunnelWall()||edge.excavation().spans().isEmpty()
                ||!edge.rail().sources().isEmpty()||edge.form()!=null&&edge.form().kind()==RoadForm.Kind.METRO_BED)return null;
            var previous=CrossSection.Flow.NONE;
            double x=-edge.profile().width()/2,inner=0;
            MedianWall best=null;
            boolean passage=false;
            for(var band:edge.profile().bands()){
                if(band.kind()==CrossSection.Kind.WALK||band.kind()==CrossSection.Kind.CYCLE)passage=true;
                if(band.kind()==CrossSection.Kind.RAILBED)return null;
                if(band.kind()==CrossSection.Kind.MOTOR||band.kind()==CrossSection.Kind.BUS){
                    var flow=band.direction();
                    if(previous==CrossSection.Flow.FORWARD&&flow==CrossSection.Flow.REVERSE
                        ||previous==CrossSection.Flow.REVERSE&&flow==CrossSection.Flow.FORWARD){
                        // Preserve a custom centre footway or cycleway as a through path.
                        double at=passage?inner:(inner+x)/2;
                        if(best==null||Math.abs(at)<Math.abs(best.center))
                            best=new MedianWall(at,passage?.32:Math.min(.56,Math.max(.32,x-inner)));
                    }
                    passage=false;
                    previous=flow;
                    inner=x+band.width();
                }
                x+=band.width();
            }
            return best;
        }
        boolean active(RoadGraph.Edge edge,RoadRibbon path,double meter){
            if(path.dividerOpening(meter,center,0)||!edge.crossings().isEmpty()&&RailCrossings.open(edge,meter)
                ||edge.form()!=null&&edge.surfaceForm().medianOpening(meter,center))return false;
            return edge.tapers().isEmpty()||LaneTapers.opposingTraffic(edge.profile(),path.station(meter));
        }
        NavigableSet<Double> cuts(RoadGraph.Edge edge,RoadRibbon path){
            if(edge.tapers().isEmpty()&&path.curbRamps().isEmpty()&&edge.form()==null&&edge.crossings().isEmpty())
                return Collections.emptyNavigableSet();
            var cuts=new TreeSet<Double>();
            // A user-drawn gap can begin and end within one survey metre.
            for(var r:path.curbRamps())if(r.divider()&&center>=r.lateralMin()-1e-7&&center<=r.lateralMax()+1e-7){
                cuts.add(r.from());cuts.add(r.to());
            }
            if(edge.form()!=null)for(var gap:edge.surfaceForm().medianGaps())if(center>=gap.low()&&center<=gap.high()){
                cuts.add(gap.from());cuts.add(gap.to());
            }
            for(var gap:edge.crossings()){cuts.add(gap.openingStart());cuts.add(gap.openingEnd());}
            for(var taper:edge.tapers()){cuts.add(taper.from());cuts.add(taper.to());}
            return cuts;
        }
        private Point3 right(RoadRibbon.Station at){
            return new Point3(at.rightX(),at.crossGrade(),at.rightZ());
        }
        RoadFixtures.Part panel(RoadRibbon.Station a,RoadRibbon.Station b,List<Rib> crown,int color){
            // Both ends share the surveyed station frames. Use a constant real
            // thickness even where a raised median tapers to a painted line.
            double crownAt=Math.copySign(Math.max(0,Math.abs(center)-width/2),center);
            double height=ceiling(crown,crownAt);
            // Do not mark this as exterior lining: its top is inside the shell,
            // never an exposed roof panel for soil support and vegetation checks.
            return new RoadFixtures.Part(a.at(center),b.at(center),width,height,color,true,true,
                    right(a),right(b),RoadFixtures.Surface.CONCRETE);
        }
    }
    public static void fittings(List<RoadFixtures.Part> parts,RoadRibbon path,RoadGraph.Edge edge){
        double half=edge.profile().width()/2;boolean railway=!edge.rail().sources().isEmpty();
        // Each metro bore already has a width fitted to the free space
        // between paired MTR paths (including turnout fans). Keep both
        // faces on that ribbon. Standard road walls extend 1.6 m outside
        // the ribbon and would pierce the opposing train on a tight bend.
        boolean bore=edge.form()!=null&&edge.form().kind()==RoadForm.Kind.METRO_BED;
        double nextLight=0,runEnd=-1;
        var spans=edge.excavation().spans();
        var divider=MedianWall.forEdge(edge);
        var wallCuts=divider==null?null:divider.cuts(edge,path);
        for(int index=0;index<spans.size();index++){
            var s=spans.get(index);
            var a=path.station(s.from);var b=path.station(s.to);
            var prev=index>0&&Math.abs(spans.get(index-1).to-s.from)<1e-6?spans.get(index-1):null;
            var next=index+1<spans.size()&&Math.abs(spans.get(index+1).from-s.to)<1e-6?spans.get(index+1):null;
            var crown=bore?List.of(new Rib(-half,s.clearance),new Rib(half,s.clearance)):ribs(edge.structure(),half,s.clearance);
            boolean portal=portalSpan(spans,index,path.length());
            int concrete=portal?0xffa8aeab:0xffc7ccc7;
            for(int side:new int[]{-1,1}){
                double wall=side<0?s.left:s.right;
                if(wall<=0||!bore&&s.roof&&railway&&!(side<0?edge.rail().fittings().leftFence():edge.rail().fittings().rightFence()))continue;
                if(s.roof)wall=ceiling(crown,side*(half-.05));
                var pa=a.at(side*half).add(new Point3(side*WALL_WIDTH/2*a.rightX(),0,side*WALL_WIDTH/2*a.rightZ()));var pb=b.at(side*half).add(new Point3(side*WALL_WIDTH/2*b.rightX(),0,side*WALL_WIDTH/2*b.rightZ()));
                double offset=side*(half+WALL_WIDTH/2),width=WALL_WIDTH;
                var ra=new Point3(a.rightX(),0,a.rightZ());var rb=new Point3(b.rightX(),0,b.rightZ());
                if(bore){
                    width=.25;
                    offset=side*(half-width/2);
                    // Hold a constant thickness even at a widening turnout.
                    pa=a.at(side*half).sub(ra.mul(side*width/2));
                    pb=b.at(side*half).sub(rb.mul(side*width/2));
                }
                double topA=pa.y()+wall,topB=pb.y()+wall;
                if(!s.roof){
                    topA=openWallTop(path,edge,spans,index,-1,side,half);
                    topB=openWallTop(path,edge,spans,index,1,side,half);
                }
                // The footing can extend below the roadbed. Keep the visible crown continuous
                // where neighboring metre-long survey spans meet on a descending approach.
                double rise=Math.max(topA-pa.y(),topB-pb.y());
                if(edge.form()!=null&&edge.form().kind()==RoadForm.Kind.ACCESS_LINK&&!s.roof&&rise<=0)continue;
                double thickness=rise+(bore?0:RoadEnvelope.THICKNESS);
                var run=new RoadFixtures.Lining(s.from,s.to,offset-width/2,offset+width/2,
                        prev==null||(side<0?prev.left:prev.right)<=0,next==null||(side<0?next.left:next.right)<=0,bore,!railway&&!bore);
                parts.add(new RoadFixtures.Part(new Point3(pa.x(),topA-thickness,pa.z()),new Point3(pb.x(),topB-thickness,pb.z()),
                    width,thickness,concrete,true,true,ra,rb,RoadFixtures.Surface.CONCRETE).withLining(run));
            }
            if(!s.roof){runEnd=-1;continue;}
            if(!railway)crown=lightingRibs(crown,half);
            if(divider!=null){
                var begin=a;
                if(!wallCuts.isEmpty())for(double d:wallCuts.subSet(s.from,false,s.to,false)){
                    if(d-begin.length()<1e-7||s.to-d<1e-7)continue;
                    var end=path.station(d);
                    if(divider.active(edge,path,(begin.length()+d)/2))parts.add(divider.panel(begin,end,crown,concrete));
                    begin=end;
                }
                if(divider.active(edge,path,(begin.length()+s.to)/2))parts.add(divider.panel(begin,b,crown,concrete));
            }
            for(int i=1;i<crown.size();i++){
                var l=crown.get(i-1);var r=crown.get(i);double at=(l.x+r.x)/2,y=(r.y+l.y)/2,width=r.x-l.x;
                if(edge.structure()==RoadGraph.Structure.ROUND_TUNNEL&&y<s.clearance&&!(at<0?edge.rail().fittings().leftFence():edge.rail().fittings().rightFence()))continue;
                // The stored ramp can widen independently of the target road profile.
                // Neighboring panels and lights share these four vertices at every station.
                var al=RoadFixtures.offset(liningBase(a,half,l.x),0,l.y,0);var ar=RoadFixtures.offset(liningBase(a,half,r.x),0,r.y,0);
                var bl=RoadFixtures.offset(liningBase(b,half,l.x),0,l.y,0);var br=RoadFixtures.offset(liningBase(b,half,r.x),0,r.y,0);
                var pa=al.mix(ar,.5);var pb=bl.mix(br,.5);
                var ra=ar.sub(al).mul(1/width);var rb=br.sub(bl).mul(1/width);
                double thickness=roofThickness(edge.structure(),portal);
                var run=new RoadFixtures.Lining(s.from,s.to,l.x,r.x,
                        prev==null||!prev.roof||prev.clearance!=s.clearance,next==null||!next.roof||next.clearance!=s.clearance,bore);
                if(!railway&&Math.abs(Math.abs(at)-Math.max(0,half-.35))<Math.min(.11,half*.2)){
                    // Leave a solid lip wherever the end of the lining is exposed, including road endpoints.
                    double lip=Math.min(.32,(s.to-s.from)*.4);
                    double t0=run.startCap()?lip/(s.to-s.from):0,t1=run.endCap()?1-lip/(s.to-s.from):1;
                    var lensA=pa.mix(pb,t0);var lensB=pa.mix(pb,t1);
                    var rightA=ra.mix(rb,t0);var rightB=ra.mix(rb,t1);
                    double from=s.from+(s.to-s.from)*t0,to=s.from+(s.to-s.from)*t1;
                    if(run.startCap())parts.add(new RoadFixtures.Part(pa,lensA,width,thickness,concrete,true,true,ra,rightA,RoadFixtures.Surface.CONCRETE)
                            .withLining(new RoadFixtures.Lining(s.from,from,l.x,r.x,true,false)));
                    if(run.endCap())parts.add(new RoadFixtures.Part(lensB,pb,width,thickness,concrete,true,true,rightB,rb,RoadFixtures.Surface.CONCRETE)
                            .withLining(new RoadFixtures.Lining(to,s.to,l.x,r.x,false,true)));
                    run=new RoadFixtures.Lining(from,to,l.x,r.x,false,false);
                    double recess=.12;
                    parts.add(new RoadFixtures.Part(lensA,lensB,width,recess,0xfffff1d2,true,true,rightA,rightB,RoadFixtures.Surface.LAMP).withLining(run));
                    pa=RoadFixtures.offset(lensA,0,recess,0);pb=RoadFixtures.offset(lensB,0,recess,0);
                    ra=rightA;rb=rightB;thickness-=recess;
                }
                parts.add(new RoadFixtures.Part(pa,pb,width,thickness,concrete,true,true,ra,rb,RoadFixtures.Surface.CONCRETE).withLining(run));
            }
            if(railway){
                if(Math.abs(runEnd-s.from)>1e-7)nextLight=s.from+6;
                runEnd=s.to;
                while(nextLight>=s.from&&nextLight<s.to){
                    double start=nextLight;nextLight+=16;
                    if(start+1>=path.length()||!roofAt(edge.excavation(),start+1))continue;
                    var from=path.station(start);var to=path.station(Math.min(path.length(),start+1.2));
                    for(int side:new int[]{-1,1}){
                        double at=side*half*.65,h=ceiling(crown,at)-.01;
                        parts.add(new RoadFixtures.Part(RoadFixtures.offset(from.at(at),0,h,0),RoadFixtures.offset(to.at(at),0,h,0),
                            .22,.2,0xfffdf5d8,false,true).withSurface(RoadFixtures.Surface.LAMP));
                    }
                }
            }
        }
    }
    private static double openWallTop(RoadRibbon path,RoadGraph.Edge edge,List<Span> spans,int index,int direction,int side,double half){
        var span=spans.get(index);double lateral=side*half;
        double mid=(span.from+span.to)/2;
        double current=path.station(mid).at(lateral).y()+(side<0?span.left:span.right);
        int other=index+direction;
        double seam=direction<0?span.from:span.to;
        boolean access=edge.structure().excavated()&&edge.form()!=null&&edge.form().kind()==RoadForm.Kind.ACCESS_LINK;
        var next=other>=0&&other<spans.size()?spans.get(other):null;
        double floor=path.station(seam).at(lateral).y();
        // Access heights are upper bounds surveyed over the entire wall prism.
        // Raising a shallow end to the road floor would pierce an overlying slab.
        double taper=current;
        // At a storage cut the two neighbouring pieces have different
        // interval midpoints. Anchor the low retaining lip to the shared
        // end station, not to either interval. Higher metro walls retain
        // the integral surface grade plus the normal half-metre lip.
        if(next==null&&edge.form()!=null&&edge.form().kind()==RoadForm.Kind.METRO_BED){
            double h=side<0?span.left:span.right;
            return h<=1.2?floor+1.2:Math.max(floor+1.2,Math.rint(current-LIP)+LIP);
        }
        if(next==null)return taper;
        double wall=side<0?next.left:next.right;
        if(Math.abs(seam-(direction<0?next.to:next.from))>1e-6||wall<=0)return taper;
        if(next.roof){
            double portal=floor+(access?portalTopHeight(edge.structure(),half,next.clearance,lateral):
                    ceiling(ribs(edge.structure(),half,next.clearance),side*(half-.05)));
            return access?Math.min(current,portal):portal;
        }
        double neighborMid=(next.from+next.to)/2;
        double neighbor=path.station(neighborMid).at(lateral).y()+wall;
        // The shared crest stays below both complete span bounds, including a
        // sloping/curved host deck whose lowest point is away from the midpoint.
        return access?Math.min(current,neighbor):current+(neighbor-current)*(seam-mid)/(neighborMid-mid);
    }
    static boolean roofAt(Layout layout,double meter){
        int lo=0,hi=layout.spans().size();
        while(lo<hi){int mid=(lo+hi)/2;if(layout.spans().get(mid).to<=meter)lo=mid+1;else hi=mid;}
        if(lo==layout.spans().size())return false;
        var span=layout.spans().get(lo);return span.from<=meter&&span.roof;
    }
    private RoadCut(){}
}
