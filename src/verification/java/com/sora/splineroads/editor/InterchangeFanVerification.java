package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import com.sora.splineroads.graph.InterchangeLayout.*;
import java.util.*;

/** Exercise both paths into the same paved fan, including layouts with collectors. */
public final class InterchangeFanVerification {
    private static final Point3 ORIGIN=new Point3(0,-60,0);
    private static final UUID OWNER=new UUID(0,301);
    private static Options ordinary(int lanes){
        return new Options(lanes,CrossSection.RoadClass.ORDINARY,Divider.YELLOW,false);
    }
    private static Plan survey(Style style,boolean mirror){
        var raw=InterchangeLayout.place(style,OWNER,ORIGIN,mirror?.407:0,mirror);
        var axes=new ArrayList<InterchangeEditor.Axis>();
        var ports=new ArrayList<>(raw.ports());
        ports.sort(Comparator.comparingDouble(p->Math.atan2(p.position().z(),p.position().x())));
        for(var port:ports){
            var road=raw.roads().stream().filter(r->!r.edge().laneConnector()&&(r.start().equals(port)||r.end().equals(port))).findFirst().orElseThrow();
            var path=road.ribbon();var tip=path.station(road.start().equals(port)?0:path.length());
            var p=port.position();var begin=new Point3(0,p.y(),0);
            var end=begin.add(p.sub(begin).mul(160/Math.hypot(p.x(),p.z())));
            var lanes=Math.abs(p.x())>Math.abs(p.z())?6:4;
            axes.add(new InterchangeEditor.Axis(RoadRibbon.fromPoints(List.of(begin,end)),ordinary(lanes).profile(false),
                    tip.widthScale()*road.edge().profile().width(),p));
        }
        return InterchangeEditor.adapt(raw,ORIGIN,axes,false);
    }
    private static void clear(Plan plan){
        var all=plan.roads().stream().map(SpatialRoads.Geometry::of).toList();
        var nodes=new HashMap<UUID,List<SpatialRoads.Geometry>>();
        for(var g:all)for(var n:List.of(g.segment().start(),g.segment().end()))
            nodes.computeIfAbsent(n.id(),id->new ArrayList<>()).add(g);
        var session=new SpatialRoads.ValidationSession(id->nodes.getOrDefault(id,List.of()),all);
        try(var index=new SpatialRoads()){
            for(var g:all){
                index.validate(g,Set.of(),SpatialRoads.REJECT,SpatialRoads.Geometry::decks,session);
                index.add(g);
            }
        }
    }
    private static int check(Style style,Plan plan){
        var geometry=RampMouths.layout(plan.roads());
        if(style==Style.CLOVERLEAF&&geometry.alignments().stream().filter(r->InterchangeLayout.weavingSide(r.profile())!=0).count()!=4)
            throw new AssertionError("collector lost");
        int starts=0,ends=0;
        for(var mouth:geometry.mouths()){
            var r=mouth.ramp();var host=mouth.host();
            if(host.laneConnector()||InterchangeLayout.weavingSide(r.profile())!=0)continue;
            double half=r.profile().width()/2;
            double tip=mouth.rampAt(0).widthScale()*2*half;
            double full=mouth.rampAt(22).widthScale()*2*half;
            if(tip>=full*.94)continue; // full-width loop terminals
            if(mouth.start())starts++;else ends++;
            if(Math.abs(tip-.25)>1e-5||full<4)throw new AssertionError(style+" taper "+tip+" -> "+full);
            double previous=0;
            for(double d=0;d<=Math.min(90,r.path().length()*.49);d+=.5){
                var row=mouth.rampAt(d);var h=mouth.hostAt(d);
                var v=row.center().sub(h.center());
                double offset=mouth.side()*(v.x()*h.rightX()+v.z()*h.rightZ());
                double inside=offset-half*row.widthScale(),outside=offset+half*row.widthScale();
                if(inside+1e-4<Math.abs(RampMouths.motorEdge(host.profile(),mouth.side()))*h.widthScale())
                    throw new AssertionError(style+" through lane at "+d);
                if(outside+1e-4<previous)throw new AssertionError(style+" return at "+d);
                previous=outside;
            }
            var rows=r.path().stations();
            for(int i=1;i+1<rows.size();i++){
                var b=rows.get(i);
                if((mouth.start()?b.length():r.path().length()-b.length())>22)continue;
                for(double x:new double[]{-half,0,half}){
                    var before=b.at(x).sub(rows.get(i-1).at(x));var after=rows.get(i+1).at(x).sub(b.at(x));
                    var angle=Math.atan2(before.x()*after.z()-before.z()*after.x(),before.x()*after.x()+before.z()*after.z());
                    if(Math.abs(angle)>Math.toRadians(4))throw new AssertionError(style+" kink "+Math.toDegrees(angle));
                }
            }
        }
        if(starts==0||ends==0)throw new AssertionError(style+" missing fan");
        return starts+ends;
    }
    public static void main(String[] args){
        int checked=0;
        for(var style:Style.values()){
            if(style==Style.DIAMOND||style==Style.SPUI)continue; // dedicated diamond geometry
            checked+=check(style,InterchangeLayout.place(style,OWNER,ORIGIN,0,false,style.defaultLoops(),false,ordinary(4)));
            for(boolean mirror:new boolean[]{false,true}){
                var plan=survey(style,mirror);checked+=check(style,plan);
                if(!mirror&&(style==Style.CLOVERLEAF||style==Style.HYBRID||style==Style.CLOVER_INDIRECT))clear(plan);
            }
        }
        System.out.println("InterchangeFanVerification passed, mouths="+checked);
    }
}
