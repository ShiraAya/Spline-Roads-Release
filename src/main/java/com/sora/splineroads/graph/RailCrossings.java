package com.sora.splineroads.graph;

import java.util.*;

/** Shared deck interval of one ordinary ground road and one fixed railway alignment. */
public final class RailCrossings {
    public record Marker(Point3 foot,double rightX,double rightZ){
        public Marker{if(!Double.isFinite(rightX)||!Double.isFinite(rightZ)||Math.abs(Math.hypot(rightX,rightZ)-1)>.001)throw new IllegalArgumentException("道口警示牌朝向无效");}
        public void parts(List<RoadFixtures.Part> out){
            int white=0xffecede7,red=0xffbd342d;
            for(int i=0;i<7;i++){
                var p=RoadFixtures.offset(foot,0,.4*i,0);
                out.add(new RoadFixtures.Part(p,p,.12,Math.min(.4,2.6-.4*i),i%2==0?white:red,true,true));
            }
            for(int slope:new int[]{-1,1})for(int i=0;i<3;i++){
                double a=i==0?-.6:i==1?-.4:.4,b=i==0?-.4:i==1?.4:.6;
                var left=RoadFixtures.offset(foot,a*rightX,2.59+slope*.7*a,a*rightZ);
                var right=RoadFixtures.offset(foot,b*rightX,2.59+slope*.7*b,b*rightZ);
                out.add(new RoadFixtures.Part(left,right,.08,.14,i==1?white:red,true,true));
            }
        }
    }
    public record Window(UUID peer,double from,double to,Point3 origin,double gx,double gz,double approach,List<Marker> markers){
        public Window(UUID peer,double from,double to,Point3 origin,double gx,double gz,double approach){this(peer,from,to,origin,gx,gz,approach,List.of());}
        public Window marked(List<Marker> sites){return new Window(peer,from,to,origin,gx,gz,approach,sites);}
        public Window{
            Objects.requireNonNull(peer);Objects.requireNonNull(origin);markers=List.copyOf(markers);if(markers.size()>2)throw new IllegalArgumentException("每处道口最多两块警示牌");
            if(!Double.isFinite(from)||!Double.isFinite(to)||from<0||to<=from||!Double.isFinite(gx)||!Double.isFinite(gz)||
                    !Double.isFinite(approach)||approach<0||approach>128)throw new IllegalArgumentException("道口里程或接坡无效");
        }
        double openingStart(){return from-OPEN_MARGIN;}
        double openingEnd(){return to+OPEN_MARGIN;}
        double height(Point3 p){return origin.y()+(p.x()-origin.x())*gx+(p.z()-origin.z())*gz;}
        boolean contains(double station,double margin){return station>=from-margin&&station<=to+margin;}
        double weight(double d){
            if(contains(d,0))return 1;
            if(approach==0)return 0;
            double t=Math.max(0,1-Math.max(from-d,d-to)/approach);return t*t*(3-2*t);
        }
    }
    /** Distances are relative to the segment being painted, including approach space across work cuts. */
    public record Approaches(RoadRibbon path,List<RoadPaint.DividerSpan> windows){
        public static Approaches local(RoadGraph.Segment road,RoadRibbon path){
            return new Approaches(path,localWindows(road.edge()));
        }
    }
    public static List<RoadPaint.DividerSpan> localWindows(RoadGraph.Edge edge){
        if(edge.crossings().isEmpty()||!edge.rail().sources().isEmpty())return List.of();
        return edge.crossings().stream().map(w->new RoadPaint.DividerSpan(w.from(),w.to())).toList();
    }
    public record Pair(Window road,Window rail){}
    private static boolean ground(RoadGraph.Edge edge,double lo,double hi){
        if(edge.structure()==RoadGraph.Structure.GROUND)return true;
        return edge.structure()==RoadGraph.Structure.AUTO&&edge.supports().spans().stream().noneMatch(s->s.to()>lo&&s.from()<hi)
                &&edge.excavation().spans().stream().noneMatch(s->s.to()>lo&&s.from()<hi);
    }
    public static boolean railway(RoadGraph.Segment road){return !road.edge().rail().sources().isEmpty();}
    private static double cross(double x,double z,double dx,double dz){return x*dz-z*dx;}
    public static List<Pair> find(RoadGraph.Segment road,RoadGraph.Segment rail){
        if(railway(road)||!railway(rail)||road.edge().profile().roadClass()!=CrossSection.RoadClass.ORDINARY||
                road.edge().toll()!=null||Roundabouts.ring(road.edge().profile()))return List.of();
        var path=road.ribbon();var bed=rail.ribbon();var result=new ArrayList<Pair>();
        for(int i=1;i<path.stations().size();i++){
            var a=path.stations().get(i-1);var b=path.stations().get(i);var d=b.center().sub(a.center());double len=Math.hypot(d.x(),d.z());
            for(int j=1;j<bed.stations().size();j++){
                var p=bed.stations().get(j-1);var q=bed.stations().get(j);var v=q.center().sub(p.center());
                double l=Math.hypot(v.x(),v.z()),det=cross(d.x(),d.z(),v.x(),v.z());if(l*len<1e-10||Math.abs(det)/(l*len)<.014142)continue;
                var delta=p.center().sub(a.center());double t=cross(delta.x(),delta.z(),v.x(),v.z())/det,u=cross(delta.x(),delta.z(),d.x(),d.z())/det;
                if(t< -1e-7||t>1.0000001||u< -1e-7||u>1.0000001)continue;
                double along=a.length()+t*(b.length()-a.length()),alongRail=p.length()+u*(q.length()-p.length());
                double sin=Math.abs(det)/(l*len),cos=Math.abs(d.x()*v.x()+d.z()*v.z())/(l*len);
                double roadHalf=road.edge().profile().width()/2,railHalf=rail.edge().profile().width()/2;
                double extent=(railHalf+roadHalf*cos)/sin,railExtent=(roadHalf+railHalf*cos)/sin;
                double lo=Math.max(0,along-extent),hi=Math.min(path.length(),along+extent);
                double rlo=Math.max(0,alongRail-railExtent),rhi=Math.min(bed.length(),alongRail+railExtent);
                if(!ground(road.edge(),lo,hi)||!ground(rail.edge(),rlo,rhi))continue;
                var origin=p.center().mix(q.center(),u);double gx=v.y()*v.x()/(l*l),gz=v.y()*v.z()/(l*l);
                double variation=0;
                for(double meter:new double[]{lo,along,hi})for(int side:new int[]{-1,1}){
                    var point=path.station(meter).at(side*roadHalf);
                    variation=Math.max(variation,Math.abs(origin.y()+(point.x()-origin.x())*gx+(point.z()-origin.z())*gz-point.y()));
                }
                if(variation>1.0000001)continue;
                double limit=road.edge().profile().bridge().maxGrade();
                double transition=variation<1e-6?0:Math.max(4,Math.max(40*variation,limit>0?1.6*variation/limit:0));
                transition=Math.min(transition,Math.min(128,Math.min(lo,path.length()-hi)));
                if(variation>=1e-6&&transition<1e-6){
                    if(ForceBuild.enabled())continue;
                    throw new IllegalArgumentException("公铁道口覆盖道路端点，无法保持端点高程连接");
                }
                if(result.stream().anyMatch(pair->Math.abs(pair.road().from()-lo)<.01))continue;
                result.add(new Pair(new Window(rail.edge().id(),lo,hi,origin,gx,gz,transition),new Window(road.edge().id(),rlo,rhi,origin,gx,gz,0)));
            }
        }
        return List.copyOf(result);
    }
    private static NavigableSet<Double> ticks(RoadRibbon path,List<Window> windows,boolean railway){
        var ticks=new TreeSet<Double>();for(var st:path.stations())ticks.add(st.length());
        for(var c:windows){
            for(double d:new double[]{c.openingStart(),c.from(),c.to(),c.openingEnd()})if(d>0&&d<path.length())ticks.add(d);
            if(!railway&&c.approach()>0)for(double d=Math.max(0,c.from()-c.approach());d<c.to()+c.approach()&&d<path.length();d+=1)ticks.add(d);
        }
        return ticks;
    }
    /** An incompatible forced overlap is kept as two independent surfaces.
     * Decide before recording either half, without making saved geometry
     * depend on the setting in force when a chunk is subsequently loaded. */
    public static boolean compatible(RoadRibbon path,List<Window> existing,Window candidate){
        var windows=new ArrayList<>(existing);windows.add(candidate);
        for(double d:ticks(path,windows,false)){
            double low=Double.POSITIVE_INFINITY,high=Double.NEGATIVE_INFINITY;
            Point3 point=null;
            for(var c:windows)if(c.weight(d)>.999999){
                if(point==null)point=path.station(d).center();
                double y=c.height(point);
                low=Math.min(low,y);high=Math.max(high,y);
                if(high-low>.02)return false;
            }
        }
        return true;
    }
    public static RoadRibbon shape(RoadRibbon path,RoadGraph.Edge edge){
        boolean railway=!edge.rail().sources().isEmpty();
        var ticks=ticks(path,edge.crossings(),railway);
        var rows=new ArrayList<RoadRibbon.Station>();
        for(double d:ticks){
            var s=path.station(d);double weight=0,height=s.center().y(),bank=0;
            if(!railway)for(var c:edge.crossings()){
                double w=c.weight(d);if(w<=0)continue;
                double target=c.height(s.center());if(w>.999999&&weight>.999999&&Math.abs(height-target)>.02)throw new IllegalArgumentException("相邻道口的轨面高度冲突");
                if(w>weight){weight=w;height=target;bank=c.gx()*s.rightX()+c.gz()*s.rightZ();}
            }
            var p=s.center();rows.add(new RoadRibbon.Station(new Point3(p.x(),p.y()+(height-p.y())*weight,p.z()),s.rightX(),s.rightZ(),d,s.widthScale(),s.widening(),weight*bank));
        }
        var shaped=new RoadRibbon(rows);
        if(!railway)for(var window:edge.crossings())shaped=shaped.withRailOpening(edge.profile(),window.openingStart(),window.openingEnd());
        return shaped;
    }
    static final double OPEN_MARGIN=.25;
    public static boolean open(RoadGraph.Edge edge,double d){return edge.crossings().stream().anyMatch(c->c.contains(d,OPEN_MARGIN));}
    public static boolean shared(RoadGraph.Segment road,RoadRibbon path,RoadGraph.Segment other,RoadRibbon otherPath,List<Point3> overlap){
        if(road.edge().crossings().isEmpty()||other.edge().crossings().isEmpty()||railway(road)==railway(other)||overlap.isEmpty())return false;
        for(var c:road.edge().crossings())if(c.peer().equals(other.edge().id())&&overlap.stream().allMatch(p->c.contains(Gantries.project(path,p),.30))){
            for(var peer:other.edge().crossings())if(peer.peer().equals(road.edge().id())&&overlap.stream().allMatch(p->peer.contains(Gantries.project(otherPath,p),.30)))return true;
        }
        return false;
    }
    public static void stopLines(List<RoadFixtures.Part> out,RoadGraph.Edge edge,RoadRibbon path){
        if(!edge.rail().sources().isEmpty())return;
        for(var c:edge.crossings())for(var marker:c.markers())marker.parts(out);
        for(var c:edge.crossings())for(int end:new int[]{-1,1}){
            double d=(end<0?c.from():c.to())+end*1.5;if(d<.3||d>path.length()-.3)continue;
            for(var lane:LaneTapers.lanes(edge.profile())){
                if(!lane.flow().permits(end<0?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE))continue;
                var a=path.station(d-.2);var b=path.station(d+.2);var offset=new Point3(0,lane.height()+.021,0);
                out.add(new RoadFixtures.Part(a.at(lane.center()).add(offset),b.at(lane.center()).add(offset),lane.width(),.008,0xfff1f0de,false,true,
                        new Point3(a.rightX(),a.crossGrade(),a.rightZ()),new Point3(b.rightX(),b.crossGrade(),b.rightZ()),RoadFixtures.Surface.ROAD_MARKING));
            }
        }
    }
    private RailCrossings(){}
}
