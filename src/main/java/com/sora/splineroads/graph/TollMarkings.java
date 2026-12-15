package com.sora.splineroads.graph;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleUnaryOperator;

/** Plaza paint is laid out along the station axis. Zero is the A-side boundary of the 28 m core. */
final class TollMarkings {
    private static final int WHITE=0xfafaf0;
    // Distance from the centre to the painted tip, shared with the rendered island.
    static final double ISLAND_END=6, TAPER_STEP=1.1;
    static final int TAPER_COUNT=5;
    static final double TIP=ISLAND_END+TAPER_STEP*TAPER_COUNT;
    private final TollStation.Piece piece;
    private final CrossSection profile;
    private final RoadRibbon clipped;
    private final double zoneStart,zoneLength,offset,scale;
    private final List<RoadPaint.Strip> result=new ArrayList<>();

    static List<RoadPaint.Strip> build(RoadGraph.Segment road,RoadRibbon full,RoadRibbon clipped){
        var paint=new TollMarkings(road,full,clipped);
        paint.generate();
        return List.copyOf(paint.result);
    }
    private TollMarkings(RoadGraph.Segment road,RoadRibbon full,RoadRibbon clipped){
        this.clipped=clipped;
        piece=road.edge().toll();
        profile=road.edge().profile();
        var range=piece.range(road.curve(),full.length());
        zoneLength=piece.zone()==TollStation.Zone.CORE?28:range.total();
        zoneStart=switch(piece.zone()){case A->-zoneLength;case CORE->0;case B->28;};
        offset=zoneStart+zoneLength*range.begin()/range.total();
        scale=zoneLength*(range.end()-range.begin())/(range.total()*full.length());
    }
    private void generate(){
        var config=piece.config();
        var zone=piece.zone();
        var core=profile;
        if(zone!=TollStation.Zone.CORE)
            core=piece.inline()?InlineStation.coreProfile(profile,config,InlineStation.margins(profile)):config.section(TollStation.Zone.CORE);
        for(int side:new int[]{-1,1}){
            double x=edge(profile,side),wide=edge(core,side);
            stroke(zoneStart,zoneStart+zoneLength,0,false,.12,m->blend(x,wide,m));
        }
        var portMedian=median(profile);var coreMedian=median(core);
        if(portMedian!=null&&coreMedian!=null)for(int i=0;i<2;i++){
            double from=portMedian[i],to=coreMedian[i];
            stroke(zoneStart,zoneStart+zoneLength,0,false,.12,m->blend(from,to,m));
        }
        for(int direction:config.order()){
            var flow=config.reversed(direction)?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
            var portLanes=LaneTapers.lanes(profile).stream().filter(l->l.flow()==flow).toList();
            var coreLanes=LaneTapers.lanes(core).stream().filter(l->l.flow()==flow).toList();
            if(!config.active(direction)){
                for(int k=1;k<coreLanes.size();k++){
                    double fraction=(double)k/coreLanes.size();
                    double port=divider(portLanes,fraction),wide=divider(coreLanes,fraction);
                    stroke(zoneStart,zoneStart+zoneLength,-piece.approachA(),true,.15,m->blend(port,wide,m));
                }
                continue;
            }
            double portRun=Math.min(10,zoneLength*.22),boothRun=Math.min(16,zoneLength*.28);
            if(zone!=TollStation.Zone.CORE){
                double begin=zone==TollStation.Zone.A?zoneStart:zoneStart+zoneLength-portRun;
                for(int k=1;k<portLanes.size();k++){
                    double x=divider(portLanes,(double)k/portLanes.size());
                    stroke(begin,begin+portRun,begin,true,.15,m->x);
                }
            }
            // On older worlds the core has no saved A length. Use the island nose as a shared dash origin.
            double aPhase=piece.approachA()>0?-Math.min(16,piece.approachA()*.28):8;
            for(int k=1;k<coreLanes.size();k++){
                double x=divider(coreLanes,(double)k/coreLanes.size());
                if(zone!=TollStation.Zone.B)stroke(zone==TollStation.Zone.A?-boothRun:0,14-TIP,aPhase,true,.15,m->x);
                if(zone!=TollStation.Zone.A)stroke(14+TIP,28+(zone==TollStation.Zone.B?boothRun:0),20,true,.15,m->x);
            }
        }
    }
    private static double[] median(CrossSection section){
        var bands=section.bands();double x=-section.width()/2;
        for(int i=0;i<bands.size();i++){
            var b=bands.get(i);double right=x+b.width();
            if(!b.id().startsWith("island_")&&(b.kind()==CrossSection.Kind.BARRIER||b.kind()==CrossSection.Kind.MEDIAN||b.kind()==CrossSection.Kind.PLANTING)
                    &&i>0&&i<bands.size()-1&&bands.subList(0,i).stream().anyMatch(TollMarkings::motor)
                    &&bands.subList(i+1,bands.size()).stream().anyMatch(TollMarkings::motor))
                return new double[]{x-.12,right+.12};
            x=right;
        }
        return null;
    }
    private static boolean motor(CrossSection.Band b){return b.kind()==CrossSection.Kind.MOTOR||b.kind()==CrossSection.Kind.BUS;}
    private double edge(CrossSection section,int side){
        double x=side*section.width()/2;
        if(!piece.inline())return x-side*.2;
        // Match the ordinary road's stripe exactly at the unchanged outer margin.
        // A half-metre paved verge is still present when a sidewalk follows it.
        var bands=section.bands();CrossSection.Band adjacent=null;
        for(int i=side<0?0:bands.size()-1;i>=0&&i<bands.size();i-=side){
            var band=bands.get(i);
            if(motor(band)||band.id().startsWith("island_")){
                if(adjacent!=null&&adjacent.kind()==CrossSection.Kind.SHOULDER&&Math.abs(adjacent.height()-band.height())<1e-7)
                    return adjacent.width()<=.55?x+side*Math.max(0,adjacent.width()-.2):x;
                return x-side*.12;
            }
            x-=side*band.width();adjacent=band;
        }
        return x-side*.12;
    }
    private static double divider(List<LaneTapers.Lane> lanes,double fraction){
        // At an island the divider aims at its centre, between the neighbouring clear passages.
        double f=fraction*lanes.size();int k=(int)Math.round(f);
        if(Math.abs(f-k)<1e-7&&k>0&&k<lanes.size()){
            var a=lanes.get(k-1);var b=lanes.get(k);
            return (a.center()+a.width()/2+b.center()-b.width()/2)/2;
        }
        int i=Math.min((int)Math.floor(f),lanes.size()-1);var lane=lanes.get(i);
        return lane.center()+(f-i-.5)*lane.width();
    }
    private double blend(double port,double core,double meter){
        if(piece.zone()==TollStation.Zone.CORE)return core;
        double t=(meter-zoneStart)/zoneLength;
        if(piece.zone()==TollStation.Zone.B)t=1-t;
        t=Math.max(0,Math.min(1,t));
        return port+(core-port)*t*t*t*(10+t*(-15+6*t));
    }
    private void stroke(double lower,double upper,double phase,boolean dashed,double width,DoubleUnaryOperator lateral){
        var stations=clipped.stations();
        for(int i=1;i<stations.size();i++){
            double begin=Math.max(lower,offset+scale*stations.get(i-1).length());
            double end=Math.min(upper,offset+scale*stations.get(i).length());
            if(end<=begin+1e-8)continue;
            if(!dashed){emit(begin,end,width,lateral);continue;}
            // Four metres painted, three metres clear. Boundaries stay fixed across rendering and construction cuts.
            double dash=phase+7*Math.floor((begin-phase)/7);
            for(;dash<end-1e-8;dash+=7){
                double a=Math.max(begin,dash),b=Math.min(end,dash+4);
                if(b>a+1e-8)emit(a,b,width,lateral);
            }
        }
    }
    private void emit(double a,double b,double width,DoubleUnaryOperator lateral){
        result.add(new RoadPaint.Strip(point(a,lateral.applyAsDouble(a)),point(b,lateral.applyAsDouble(b)),
            -width/2,width/2,.022,WHITE));
    }
    private RoadRibbon.Station point(double meter,double lateral){
        var s=clipped.station((meter-offset)/scale);
        // Lateral offsets here are already in metres on the widened pavement.
        double left=-profile.width()/2,height=0;
        for(var band:profile.bands()){
            double right=left+band.width();
            double edge=s.widening()==null?right*s.widthScale():s.widening().offset(right);
            if(lateral<=edge){height=band.height();break;}
            left=right;
        }
        var p=s.center();
        return new RoadRibbon.Station(new Point3(p.x()+s.rightX()*lateral,p.y()+height,p.z()+s.rightZ()*lateral),
            s.rightX(),s.rightZ(),s.length());
    }
}

