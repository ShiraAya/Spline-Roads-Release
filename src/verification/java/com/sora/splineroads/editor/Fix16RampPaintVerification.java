package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.lang.reflect.InvocationTargetException;
import java.util.*;

/** Regression oracles against the emitted paint, real socket edges and saved
 * shoulder geometry. The paint boundary is reconstructed independently with
 * java.awt Area, rather than asking RampGore for the outline it just generated.
 * Wide KEEP_LANE inputs below stress the low-level geometry only; the editor's
 * section rule now locks such mode combinations to the standard r1 section. */
public final class Fix16RampPaintVerification {
    private static int checks,scenes,probes;
    private static long sequence;
    private static final UUID OWNER=new UUID(0,1617);
    private static UUID id(){return new UUID(1617,++sequence);}
    private static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private static CrossSection profile(String name){return StandardSections.ALL.stream().map(StandardSections.Preset::section)
            .filter(p->p.id().equals(name)).findFirst().orElseThrow().withLighting(StreetLights.Config.OFF);}
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile){
        var start=new RoadGraph.Node(id(),a);var end=new RoadGraph.Node(id(),b);var c=RoadCurve.line(a,b);
        return new RoadGraph.Segment(start,end,new RoadGraph.Edge(id(),OWNER,start.id(),end.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.GROUND));
    }
    private static LaneJunctions.Target target(RoadGraph.Segment road,boolean reversed){
        var lane=LaneTapers.lanes(road.edge().profile()).stream().filter(l->l.id().equals(reversed?"lane_0":"lane_5")).findFirst().orElseThrow();
        return new LaneJunctions.Target(road,lane,.5,0,0);
    }
    private static Point3 at(LaneJunctions.Target target){var p=target.host().ribbon();return p.station(p.length()*.5).at(target.lane().center());}
    private record Scene(List<RoadGraph.Segment> roads,UUID host,UUID branch){}
    private static Scene retained(int lanes,boolean shoulder,boolean reversed){
        var p=profile("o6_green");
        var a=road(new Point3(reversed?160:-160,64,0),new Point3(reversed?-160:160,64,0),p);
        var b=road(new Point3(100,64,reversed?206:-34),new Point3(100,64,reversed?-34:206),p);
        var from=target(a,reversed);var to=target(b,reversed);var ramp=profile("r"+lanes+(shoulder?"_shoulder":""));
        var options=new RampOptions(RampOptions.Exit.KEEP_LANE,RampOptions.Entry.DIRECT,RampOptions.Connection.DIRECTIONAL);
        var draft=RampSections.moveEndpoints(road(at(from),at(to),ramp),from,to,options);
        var route=RampRouting.fitClearance(draft,from,to,List.of(),options,
                (point,radius,y)->new RampRouting.Clearance(-64,320,Double.NEGATIVE_INFINITY,true,List.of()),List.of(a,b)).segments();
        var pickA=RampSections.choice(new LaneJunctions.Choice(a.edge().id(),from.lane().id(),0,0,a.edge().alignment()),a,options,true,ramp);
        var pickB=RampSections.choice(new LaneJunctions.Choice(b.edge().id(),to.lane().id(),0,0,b.edge().alignment()),b,options,false,ramp);
        var state=new LinkedHashMap<UUID,RoadGraph.Segment>();state.put(a.edge().id(),a);state.put(b.edge().id(),b);
        for(int i=0;i<route.size();i++){
            var edit=RoadJunctions.connect(route.get(i),state.values(),i==0,i+1==route.size(),pickA,pickB,false,options,route);
            for(var old:edit.before())state.remove(old.edge().id());for(var next:edit.after())state.put(next.edge().id(),next);
        }
        return new Scene(List.copyOf(state.values()),a.edge().alignment(),draft.edge().alignment());
    }
    private static Area polygon(Point3... points){
        var path=new Path2D.Double();path.moveTo(points[0].x(),points[0].z());
        for(int i=1;i<points.length;i++)path.lineTo(points[i].x(),points[i].z());path.closePath();return new Area(path);
    }
    private record Triangle(Point3 a,Point3 b,Point3 c){
        private static double side(Point3 a,Point3 b,Point3 p){return (b.x()-a.x())*(p.z()-a.z())-(b.z()-a.z())*(p.x()-a.x());}
        boolean contains(Point3 p){double area=side(a,b,c);if(Math.abs(area)<1e-12)return false;double sign=Math.signum(area);
            return side(a,b,p)*sign>=-1e-8&&side(b,c,p)*sign>=-1e-8&&side(c,a,p)*sign>=-1e-8;}
    }
    private static final class Paint {
        private final Map<Long,List<Triangle>> cells=new HashMap<>();
        private static long key(int x,int z){return ((long)x<<32)^(z&0xffffffffL);}
        void add(Point3 a,Point3 b,Point3 c){
            var triangle=new Triangle(a,b,c);
            for(int x=(int)Math.floor(Math.min(a.x(),Math.min(b.x(),c.x()))/4);x<=(int)Math.floor(Math.max(a.x(),Math.max(b.x(),c.x()))/4);x++)
                for(int z=(int)Math.floor(Math.min(a.z(),Math.min(b.z(),c.z()))/4);z<=(int)Math.floor(Math.max(a.z(),Math.max(b.z(),c.z()))/4);z++)
                    cells.computeIfAbsent(key(x,z),k->new ArrayList<>()).add(triangle);
        }
        boolean covers(Point3 point){
            for(var triangle:cells.getOrDefault(key((int)Math.floor(point.x()/4),(int)Math.floor(point.z()/4)),List.of()))if(triangle.contains(point))return true;
            return false;
        }
    }
    private static Paint emitted(Scene scene,SpatialRoads index){
        var paint=new Paint();
        for(var road:scene.roads()){
            var key=road.edge().id();var path=index.ribbon(key);
            var surface=new JunctionFaces(path,road.edge().profile(),RoadPaint.strips(road,road.ribbon(),path),index.laneMasks(key),index.mouthPaint(key),index.goreMasks(key));
            for(var face:surface.quads())if(face.layer()==JunctionFaces.Layer.PAINT){paint.add(face.a(),face.b(),face.c());paint.add(face.a(),face.c(),face.d());}
            for(var part:index.fixtures(key))if(part.surface()==RoadFixtures.Surface.ROAD_MARKING){var top=part.top();paint.add(top.get(0),top.get(1),top.get(2));paint.add(top.get(0),top.get(2),top.get(3));}
        }
        return paint;
    }
    private static Point3 inset(RoadRibbon.Station row,double nominal,int sign){
        double n=Math.hypot(row.rightX(),row.rightZ());return row.at(nominal).add(new Point3(sign*.2*row.rightX()/n,0,sign*.2*row.rightZ()/n));
    }
    private static Area expectedIsland(Scene scene,int side){
        var reserved=new Area();var branch=new Area();
        for(var road:scene.roads()){
            var path=road.ribbon();
            if(road.edge().alignment().equals(scene.host())){
                var spans=road.edge().tapers().stream().filter(s->s.temporary()&&s.painted()).toList();if(spans.isEmpty())continue;
                var laneIds=spans.stream().map(LaneTapers.Span::lane).collect(java.util.stream.Collectors.toSet());
                var selected=LaneTapers.lanes(road.edge().profile()).stream().filter(l->laneIds.contains(l.id())).toList();
                double inner=side>0?selected.stream().mapToDouble(l->l.center()-l.width()/2).min().orElseThrow():selected.stream().mapToDouble(l->l.center()+l.width()/2).max().orElseThrow();
                // This fixture has a narrow .5m paved verge, whose existing edge
                // stripe is exactly .2m inside the physical outer pavement.
                double outside=side*(road.edge().profile().width()/2-.2);var span=spans.get(0);
                double lo=Math.max(0,Math.min(span.from(),span.to())),hi=Math.min(path.length(),Math.max(span.from(),span.to()));
                for(double a=lo;a<hi-1e-8;){double b=Math.min(hi,a+.5);
                    double left=outside+(inner-outside)*span.shift(a),right=outside+(inner-outside)*span.shift(b);
                    reserved.add(polygon(path.station(a).at(left),path.station(a).at(outside),path.station(b).at(outside),path.station(b).at(right)));a=b;
                }
            }else if(road.edge().alignment().equals(scene.branch())){
                double half=road.edge().profile().width()/2;
                var rows=path.stations();for(int i=1;i<rows.size();i++){var first=rows.get(i-1);var last=rows.get(i);
                    branch.add(polygon(inset(first,-half,1),inset(first,half,-1),inset(last,half,-1),inset(last,-half,1)));
                }
            }
        }
        check(!reserved.isEmpty(),"retained-lane fixture produces a reserved island");reserved.subtract(branch);return reserved;
    }
    private static void border(Paint paint,Area area,Point3 from,Point3 to,String name){
        double distance=from.distance(to);int count=Math.max(1,(int)Math.ceil(distance/.25));
        if(distance<1e-10)return;double nx=-(to.z()-from.z())/distance,nz=(to.x()-from.x())/distance;
        for(int i=0;i<count;i++){
            var point=from.mix(to,(i+.5)/count);
            // AWT can attach a zero-width spike at coincident segment caps.
            // A physical outline has island area immediately on one side;
            // an isolated numerical spike has no island area on either side.
            if(!area.contains(point.x()+nx*.0001,point.z()+nz*.0001)&&!area.contains(point.x()-nx*.0001,point.z()-nz*.0001))continue;
            probes++;
            // The line has width .15m. A 2cm probe displacement accommodates
            // the independently tessellated branch cut without accepting the
            // old .3m offset or an absent border between hatch tips.
            boolean covered=false;
            for(double x:new double[]{0,-.02,.02})for(double z:new double[]{0,-.02,.02})covered|=paint.covers(point.add(new Point3(x,0,z)));
            check(covered,"missing retained-island boundary "+name+" at "+point+" edge="+from+" -> "+to);
        }
    }
    private static void paintCase(int lanes,boolean shoulder,boolean reversed){
        var scene=retained(lanes,shoulder,reversed);String name="r"+lanes+(shoulder?"_shoulder":"")+"/reverse="+reversed;
        try(var index=new SpatialRoads()){
            index.installAll(scene.roads());var paint=emitted(scene,index);var area=expectedIsland(scene,reversed?-1:1);
            var iterator=area.getPathIterator(null,.001);double[] coordinates=new double[6];var contour=new ArrayList<Point3>();
            while(!iterator.isDone()){
                int type=iterator.currentSegment(coordinates);var point=new Point3(coordinates[0],64,coordinates[1]);
                if(type==PathIterator.SEG_MOVETO){contour.clear();contour.add(point);}
                else if(type==PathIterator.SEG_LINETO)contour.add(point);
                else if(type==PathIterator.SEG_CLOSE){
                    double signed=0;for(int i=0;i<contour.size();i++){var a=contour.get(i);var b=contour.get((i+1)%contour.size());signed+=a.x()*b.z()-b.x()*a.z();}
                    // Area subtraction can leave an effectively zero-width
                    // contour at two independently sampled work-piece caps.
                    // Such roundoff fragments are not island boundaries.
                    if(Math.abs(signed)>1e-7)for(int i=0;i<contour.size();i++)border(paint,area,contour.get(i),contour.get((i+1)%contour.size()),name);
                }
                else throw new AssertionError("expected polygonal boundary");iterator.next();
            }
        }
        scenes++;System.out.println("PASS retained-island paint "+name);
    }
    /** Keep this oracle runnable against delivered fix15 to demonstrate that a
     * straight constant-width shoulder did not satisfy the socket-edge contract. */
    @SuppressWarnings("unchecked")
    private static List<RoadGraph.Segment> taper(List<RoadGraph.Segment> roads,LaneJunctions.Target from,LaneJunctions.Target to,RampOptions options){
        try{return (List<RoadGraph.Segment>)RampSections.class.getMethod("shoulderTapers",List.class,LaneJunctions.Target.class,LaneJunctions.Target.class,RampOptions.class).invoke(null,roads,from,to,options);}
        catch(NoSuchMethodException baseline){return roads;}
        catch(InvocationTargetException failure){throw new IllegalStateException(failure.getCause());}
        catch(ReflectiveOperationException failure){throw new IllegalStateException(failure);}
    }
    private static void shoulderCase(int lanes,boolean reversed){
        var hp=profile("o6_green");var rp=profile("r"+lanes+"_shoulder");var host=road(new Point3(reversed?100:-100,64,0),new Point3(reversed?-100:100,64,0),hp);
        var target=target(host,reversed);var base=host.ribbon().station(100);
        var point=base.at(target.lane().center()+RampSections.offset(hp,target.lane().id(),RampOptions.DEFAULT,true,rp));
        var draft=road(point,point.add(new Point3(101.25,0,0)),rp);var raw=RoadJunctions.workSections(draft,29,false);
        var route=taper(raw,target,null,RampOptions.DEFAULT);check(route.equals(taper(route,target,null,RampOptions.DEFAULT)),"shoulder taper application is idempotent");
        for(int i=0;i<route.size();i++){
            var part=route.get(i);var restored=GraphStorage.readSegment(GraphStorage.writeSegment(part));
            var path=part.ribbon();check(restored.edge().tapers().equals(part.edge().tapers()),"saved shoulder phase and width round trip");
            for(int j=1;j<path.stations().size();j++)check(path.stations().get(j).length()-path.stations().get(j-1).length()>1e-10,"no numerical duplicate width stations");
            for(double meter=0;meter<=path.length();meter+=.25)for(var lane:LaneTapers.lanes(rp))for(double edge:new double[]{lane.center()-lane.width()/2,lane.center()+lane.width()/2}){
                check(path.station(meter).at(edge).distance(raw.get(i).ribbon().station(meter).at(edge))<1e-8,"shoulder transition preserves full motor lane width");
                check(path.station(meter).at(edge).distance(restored.ribbon().station(meter).at(edge))<1e-8,"saved motor edge is unchanged");
            }
            if(i>0)check(route.get(i-1).ribbon().station(route.get(i-1).ribbon().length()).at(rp.width()/2).distance(path.station(0).at(rp.width()/2))<1e-8,"width transition survives work-piece splitting");
        }
        var start=route.get(0);var expected=base.at((reversed?-1:1)*hp.width()/2);
        check(start.ribbon().station(0).at(rp.width()/2).distance(expected)<1e-8,"wide shoulder tapers exactly onto the real host edge, lanes="+lanes+" reversed="+reversed);
        double nominal=rp.width()/2-.2;
        var line=RoadPaint.strips(start,start.ribbon(),start.ribbon()).stream().filter(s->Math.abs((s.left()+s.right())/2-nominal)<1e-8&&s.a().length()==0).findFirst().orElseThrow();
        check(line.a().at(nominal).distance(base.at((reversed?-1:1)*(hp.width()/2-.2)))<1e-8,"physical paint inset matches the existing host edge");
        check(Math.abs(line.a().at(line.right()).distance(line.a().at(line.left()))-(line.right()-line.left()))<1e-8,"shoulder taper does not shrink line thickness");
        scenes++;System.out.println("PASS wide shoulder transition r"+lanes+" reverse="+reversed);
    }
    public static int run(String only){
        checks=scenes=probes=0;
        if(!"shoulder".equals(only))for(int lanes:new int[]{1,2})for(boolean shoulder:new boolean[]{false,true})for(boolean reversed:new boolean[]{false,true})paintCase(lanes,shoulder,reversed);
        if(!"paint".equals(only))for(int lanes:new int[]{1,2})for(boolean reversed:new boolean[]{false,true})shoulderCase(lanes,reversed);
        System.out.printf(Locale.ROOT,"Fix16 paint/shoulder: %d scenes, %d boundary probes, %d checks%n",scenes,probes,checks);return checks;
    }
    public static void main(String[] args){run(args.length==0?"":args[0]);}
    private Fix16RampPaintVerification(){}
}
