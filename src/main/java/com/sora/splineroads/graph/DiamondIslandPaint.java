package com.sora.splineroads.graph;

import java.util.*;

/** Surveyed limits of a shallow-ramp planting slot on the lower alignment. */
record DiamondIslandPaint(CrossSection.Flow flow,double tallEnd,double lowEnd,int mergeSide) {
    private static final double TAPER=32;
    private int direction(){return flow==CrossSection.Flow.FORWARD?1:-1;}
    private boolean approaching(){return (lowEnd-tallEnd)*direction()>0;}
    private double first(){return approaching()?tallEnd-direction()*TAPER:tallEnd;}
    boolean affects(double offset,double length){
        return Math.min(first(),lowEnd)<offset+length && Math.max(first(),lowEnd)>offset;
    }
    static List<DiamondIslandPaint> survey(List<RoadGraph.Segment> ramp,RampMouths.Alignment lower,
            CrossSection.Flow flow,double minGap,double maxGap){
        var islands=new ArrayList<DiamondIslandPaint>();
        Double high=null,low=null;
        for(var piece:ramp){
            var rows=piece.ribbon().stations();
            for(int i=1;i<rows.size();i++){
                var a=rows.get(i-1).center();var b=rows.get(i).center();
                var x=RampMouths.project(lower.path(),a);var y=RampMouths.project(lower.path(),b);
                double aGap=gap(a,x),bGap=gap(b,y);
                for(double level:new double[]{minGap,maxGap}){
                    if((aGap<level)==(bGap<level))continue;
                    double meter=RampMouths.project(lower.path(),a.mix(b,(level-aGap)/(bGap-aGap))).station().length();
                    if(level==maxGap)high=meter;else low=meter;
                    if(high!=null&&low!=null){
                        int direction=flow==CrossSection.Flow.FORWARD?1:-1;
                        int side=(low-high)*direction>0?receiverSide(lower,flow,high):0;
                        islands.add(new DiamondIslandPaint(flow,high,low,side));
                        high=low=null;
                    }
                }
            }
        }
        return islands;
    }
    /** Resolve once for the whole approach. A cut can put the recorded
     * handoff and the pointed end of its paint on different work pieces.
     * The sign is in the host ribbon's lateral frame, also for reverse traffic. */
    private static int receiverSide(RampMouths.Alignment host,CrossSection.Flow flow,double nose){
        boolean forward=flow==CrossSection.Flow.FORWARD;
        double tip=nose+(forward?-TAPER:TAPER),lo=Math.min(tip,nose),hi=Math.max(tip,nose);
        var profile=host.profileAt(nose);
        var closing=DiamondLayout.landingLane(profile,flow);
        var through=new HashSet<Integer>();
        for(var lane:LaneTapers.activeLanes(profile,host.station(nose)))
            if(LaneTapers.adjacent(closing,lane))through.add(lane.center()<closing.center()?-1:1);
        var links=new HashSet<Integer>();
        for(int i=0;i<host.pieces().size();i++){
            var road=host.pieces().get(i);var edge=road.edge();double offset=host.offsets().get(i);
            double end=i+1<host.offsets().size()?host.offsets().get(i+1):host.path().length();
            if(end<=lo||offset>=hi)continue;
            var source=DiamondLayout.landingLane(edge.profile(),flow);
            var exit=forward?road.end():road.start();
            var port=forward?edge.endPort():edge.startPort();
            int next=i+(forward?1:-1);
            for(var lane:LaneTapers.lanes(edge.profile())){
                if(!LaneTapers.adjacent(source,lane))continue;
                int side=lane.center()<source.center()?-1:1;
                for(var span:edge.tapers()){
                    if(!span.lane().equals(source.id())||!span.receiver().equals(lane.id())
                            ||(span.to()>span.from())!=forward||span.end()<=span.begin())continue;
                    if(offset+Math.min(span.from(),span.to())<hi&&offset+Math.max(span.from(),span.to())>lo)
                        links.add(side);
                }
                if(next>=0&&next<host.pieces().size()&&(forward?end<=hi:offset>=lo)){
                    var peer=host.pieces().get(next).edge();
                    var key=new RoadGraph.TurnKey(port,source.id(),forward?peer.startPort():peer.endPort(),lane.id());
                    var enabled=exit.rules().get(key);
                    if(Boolean.TRUE.equals(enabled))links.add(side);
                    if(Boolean.FALSE.equals(enabled))through.remove(side);
                }
            }
        }
        // A direct outer landing has just one continuing same-flow neighbour.
        // With two continuations and no unique link keep the authored orientation.
        if(!links.isEmpty())through.retainAll(links);
        return through.size()==1?through.iterator().next():0;
    }
    private static double gap(Point3 point,RampMouths.Projection ground){
        var r=ground.station();double scale=Math.hypot(r.rightX(),r.rightZ());
        return point.y()-r.center().y()-r.crossGrade()*ground.lateral()/scale;
    }
    void apply(List<RoadPaint.Strip> paint,RoadGraph.Segment road,RoadRibbon path,double offset){
        var profile=road.edge().profile();var lane=DiamondLayout.landingLane(profile,flow);
        double a=Math.max(0,Math.min(lowEnd,tallEnd)-offset);
        double b=Math.min(path.length(),Math.max(lowEnd,tallEnd)-offset);
        var lines=RoadPaint.lines(profile);
        var dividers=lines.stream().filter(line->RoadPaint.dividerFlow(profile,line.key())==flow
                && Math.abs(Math.abs(line.x()-lane.center())-lane.width()/2)<1e-5).toList();
        for(var line:dividers){
            var style=profile.markings().getOrDefault(line.key(),line.standard());
            if(style.pattern()!=RoadPaint.Pattern.DASH_WHITE||!style.ranges().isEmpty())continue;
            if(b>a)replaceDivider(paint,path,line,style,a,b,Math.signum(line.x()-lane.center())*style.width()/2);
        }
        boolean outside=InterchangeLandings.direct(profile,lane);
        if(!approaching()||dividers.size()!=(outside?1:2))return;
        // Start opposite the receiver and open towards it. Both borders,
        // the divider cuts and both halves of every V use this one frame.
        double sign=mergeSide==0?Math.signum(lane.center()):mergeSide;
        double anchor=lane.center()-sign*lane.width()/2;
        var line=dividers.stream().min(Comparator.comparingDouble(l->Math.abs(l.x()-anchor))).orElseThrow();
        var style=profile.markings().getOrDefault(line.key(),line.standard());
        if(style.pattern()!=RoadPaint.Pattern.DASH_WHITE||!style.ranges().isEmpty())return;
        double start=first()-offset,end=tallEnd-offset;
        double lo=Math.max(0,Math.min(start,end)),hi=Math.min(path.length(),Math.max(start,end));
        if(hi<=lo)return;
        double half=style.width()/2;
        double base=outside?anchor+sign*half:anchor,baseHalf=half;
        double span=outside?lane.width()-2*half:lane.width();
        // On a direct landing the only divider can be on the receiving
        // side, opposite the tip. It is not the straight leg of the gore.
        boolean receivingDivider=outside&&sign*(line.x()-lane.center())>0;
        boolean sharedEdge=false;
        if(receivingDivider){
            for(var edge:lines){
                if(sign*(edge.x()-lane.center())>=0||edge.standard().pattern()!=RoadPaint.Pattern.WHITE
                        ||!(edge.key().startsWith(lane.id()+"/")||edge.key().endsWith("/"+lane.id())))continue;
                var ink=profile.markings().getOrDefault(edge.key(),edge.standard());
                if(ink.pattern()!=RoadPaint.Pattern.WHITE||!ink.ranges().isEmpty())continue;
                // Share the existing stripe, including any paved-verge offset.
                // Keep the receiver end fixed and use both actual stroke widths.
                base=edge.x();baseHalf=ink.width()/2;
                span=sign*(line.x()-base)-half;
                sharedEdge=true;
                break;
            }
            // The diagonal's leading edge only reaches the near half of
            // the original dash at the very end. Keep its phase up to contact.
            double join=end-direction()*TAPER*half/span;
            clearDivider(paint,path,line,Math.min(end,join),Math.max(end,join));
        }else clearDivider(paint,path,line,lo,hi);
        if(!sharedEdge)
            sloping(paint,path,start,end,0,TAPER,base,outside?base:anchor-sign*half,half,lane.height());
        // Remove the last part of the other dashed boundary only where the
        // two strokes would intersect immediately before the nose.
        if(!outside){
            var outer=dividers.stream().filter(l->l!=line).findFirst().orElseThrow();
            var outerStyle=profile.markings().getOrDefault(outer.key(),outer.standard());
            double joinLength=TAPER*style.width()*2/lane.width();
            double join=end-direction()*joinLength;
            if(outerStyle.pattern()==RoadPaint.Pattern.DASH_WHITE&&outerStyle.ranges().isEmpty())
                clearDivider(paint,path,outer,Math.min(end,join),Math.max(end,join));
        }
        // Respect the physical stroke width at the tip. The diverging line
        // begins when the two borders can meet without painting twice.
        double contact=base+sign*(baseHalf+half);
        double clear=(baseHalf+half)/span*TAPER;
        // Fill only the exposed wedge while the diagonal separates from
        // the through stripe. Their painted interiors must never overlap.
        if(sharedEdge)chevronHalf(paint,path,start,end,0,clear,base+sign*baseHalf,contact,0,half,lane.height());
        sloping(paint,path,start,end,clear,TAPER,contact,base+sign*(span+(outside?0:half)),half,lane.height());
        for(double u=6;u<TAPER-2;u+=4){
            double hatchHalf=.09;
            double inset=Math.max(baseHalf,half)+hatchHalf+.025;
            double width=span*u/TAPER-2*inset;
            if(width<.4)continue;
            double from=base+sign*inset,to=from+sign*width,mid=(from+to)/2;
            // The point faces approaching traffic. Clip both legs by station
            // at work-section boundaries in the same frame as the borders.
            double height=width*.5;
            // The forward miter and its two legs share the same cross-section.
            // Each half has its own vertices at the joint, including on a
            // widening or a work-section cut.
            double shoulder=u-height;
            double tip=shoulder-2*hatchHalf*height/(width*.5-hatchHalf);
            for(int side:new int[]{-1,1}){
                double edge=mid+side*sign*hatchHalf;
                double tail=side<0?from:to;
                chevronHalf(paint,path,start,end,tip,shoulder,mid,edge,0,hatchHalf,lane.height());
                chevronHalf(paint,path,start,end,shoulder,u,edge,tail,hatchHalf,hatchHalf,lane.height());
            }
        }
    }
    private static void chevronHalf(List<RoadPaint.Strip> paint,RoadRibbon path,double start,double end,
            double u,double v,double x,double y,double firstHalf,double lastHalf,double lift){
        double dir=Math.signum(end-start),s=start+dir*u,t=start+dir*v;
        for(int i=1;i<path.stations().size();i++){
            double a=Math.max(path.stations().get(i-1).length(),Math.min(s,t));
            double b=Math.min(path.stations().get(i).length(),Math.max(s,t));
            if(b<=a+1e-8)continue;
            var first=chevronRow(path.station(a),(a-s)/(t-s),x,y,firstHalf,lastHalf);
            var last=chevronRow(path.station(b),(b-s)/(t-s),x,y,firstHalf,lastHalf);
            paint.add(new RoadPaint.Strip(first,last,-1,1,lift+RoadPaint.SURFACE_LIFT,RoadPaint.WHITE_COLOR));
        }
    }
    private static RoadRibbon.Station chevronRow(RoadRibbon.Station row,double f,double x,double y,double a,double b){
        double center=x+(y-x)*f,half=a+(b-a)*f;
        var left=row.at(center-half);var right=row.at(center+half);var delta=right.sub(left).mul(.5);
        return new RoadRibbon.Station(left.mix(right,.5),delta.x(),delta.z(),row.length(),1,null,delta.y());
    }
    private static void replaceDivider(List<RoadPaint.Strip> paint,RoadRibbon path,RoadPaint.Line line,RoadPaint.Style style,
            double from,double to,double offset){
        clearDivider(paint,path,line,from,to);
        double half=style.width()/2,center=line.x()+offset;
        sloping(paint,path,from,to,0,to-from,center,center,half,line.height());
    }
    private static void clearDivider(List<RoadPaint.Strip> paint,RoadRibbon path,RoadPaint.Line line,double from,double to){
        var ends=new ArrayList<RoadPaint.Strip>();
        paint.removeIf(s->{
            if(s.directionArrow()||s.centralDivider()||!s.symbol().isEmpty()
                    ||Math.abs((s.left()+s.right())*.5-line.x())>1e-7||s.a().length()>=to||s.b().length()<=from)return false;
            if(s.a().length()<from)ends.add(new RoadPaint.Strip(s.a(),path.station(from),s.left(),s.right(),s.lift(),s.color()));
            if(s.b().length()>to)ends.add(new RoadPaint.Strip(path.station(to),s.b(),s.left(),s.right(),s.lift(),s.color()));
            return true;
        });
        paint.addAll(ends);
    }
    private static void sloping(List<RoadPaint.Strip> paint,RoadRibbon path,double start,double end,double u,double v,
            double x,double y,double half,double lift){
        double sign=Math.signum(end-start),s=start+sign*u,t=start+sign*v;
        for(int i=1;i<path.stations().size();i++){
            double a=Math.max(path.stations().get(i-1).length(),Math.min(s,t)),b=Math.min(path.stations().get(i).length(),Math.max(s,t));
            if(b<=a+1e-8)continue;
            var first=at(path.station(a),x+(y-x)*(a-s)/(t-s));
            var last=at(path.station(b),x+(y-x)*(b-s)/(t-s));
            paint.add(new RoadPaint.Strip(first,last,-half,half,lift+RoadPaint.SURFACE_LIFT,RoadPaint.WHITE_COLOR));
        }
    }
    private static RoadRibbon.Station at(RoadRibbon.Station row,double lateral){
        return new RoadRibbon.Station(row.at(lateral),row.rightX(),row.rightZ(),row.length(),1,null,row.crossGrade());
    }
}
