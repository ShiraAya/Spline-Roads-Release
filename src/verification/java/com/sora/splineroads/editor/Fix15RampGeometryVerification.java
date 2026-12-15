package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Reproduces the authored, shallow ramp mouths in the fix15 screenshots.
 *
 * The oracle inspects emitted pavement/paint triangles, physical lane widths and
 * legal transaction validation. A socket count or the presence of a taper is
 * deliberately insufficient: both used to pass while the displayed join had a hole.
 * Run this class directly; --all adds every exit/entry pair, reversed host order,
 * level landings and roadside bands. --export=/absolute/directory writes SVGs of
 * the actual emitted mesh with failed probes in red for visual inspection.
 */
public final class Fix15RampGeometryVerification {
    private static final UUID OWNER=new UUID(0,1515);
    private static int checks,scenes,coverageSamples,paintSamples,sequence;
    private static int heightSamples;
    private static double maximumSurfaceDelta;
    private static String maximumSurfaceScene;
    private static Point3 maximumSurfaceAt;
    private static final List<Failure> failures=new ArrayList<>();
    private static final Set<String> failureKeys=new HashSet<>();
    private record Failure(String scene,String rule,String detail,Point3 at){}
    private record Case(RampOptions.Exit exit,RampOptions.Entry entry,int lanes,boolean shoulder,
                        boolean reverse,double grade,int sides) {
        String name(){return exit+"_"+entry+"_r"+lanes+(shoulder?"_shoulder":"")+
                (reverse?"_reversed":"")+"_rise"+Math.round(grade*10)+"_sides"+sides;}
    }
    private record Scene(Case spec,List<RoadGraph.Segment> original,List<RoadGraph.Segment> roads,
                         Set<UUID> replacing,Set<UUID> changed,UUID source,UUID arrival,UUID ramp,
                         CrossSection rampProfile,LaneJunctions.Target from,LaneJunctions.Target to){}
    private record Triangle(Point3 a,Point3 b,Point3 c,int color,UUID owner,double thickness) {
        Triangle(Point3 a,Point3 b,Point3 c,int color,UUID owner){this(a,b,c,color,owner,0);}
        double area(){return cross(a,b,c);}
        Point3 center(){return a.add(b).add(c).mul(1d/3);}
        double heightAt(Point3 p){
            double det=area();if(Math.abs(det)<1e-12)return Double.NaN;
            double v=cross(a,p,c)/det,w=cross(a,b,p)/det;
            if(v< -1e-7||w< -1e-7||v+w>1.0000001)return Double.NaN;
            return a.y()+v*(b.y()-a.y())+w*(c.y()-a.y());
        }
        boolean contains(Point3 p,double tolerance){return Math.abs(heightAt(p)-p.y())<=tolerance;}
    }
    private static final class Grid {
        final List<Triangle> faces=new ArrayList<>();
        final Map<Long,List<Triangle>> cells=new HashMap<>();
        private static long key(int x,int z){return ((long)x<<32)^(z&0xffffffffL);}
        void add(Triangle t){
            if(Math.abs(t.area())<1e-10)return;
            faces.add(t);
            int minX=(int)Math.floor(Math.min(t.a().x(),Math.min(t.b().x(),t.c().x()))/4);
            int maxX=(int)Math.floor(Math.max(t.a().x(),Math.max(t.b().x(),t.c().x()))/4);
            int minZ=(int)Math.floor(Math.min(t.a().z(),Math.min(t.b().z(),t.c().z()))/4);
            int maxZ=(int)Math.floor(Math.max(t.a().z(),Math.max(t.b().z(),t.c().z()))/4);
            for(int x=minX;x<=maxX;x++)for(int z=minZ;z<=maxZ;z++)
                cells.computeIfAbsent(key(x,z),unused->new ArrayList<>()).add(t);
        }
        boolean covers(Point3 p,double tolerance){
            for(var t:cells.getOrDefault(key((int)Math.floor(p.x()/4),(int)Math.floor(p.z()/4)),List.of()))
                if(t.contains(p,tolerance))return true;
            return false;
        }
        Point3 surfaceAt(Point3 p,double tolerance){
            double best=Double.NaN,distance=Double.POSITIVE_INFINITY;
            for(var t:cells.getOrDefault(key((int)Math.floor(p.x()/4),(int)Math.floor(p.z()/4)),List.of())){
                double y=t.heightAt(p),delta=Math.abs(y-p.y());
                if(delta<=tolerance&&delta<distance){best=y;distance=delta;}
            }
            return Double.isFinite(best)?new Point3(p.x(),best,p.z()):null;
        }
        Point3 solidSupport(Point3 rendered,double renderedThickness){
            double best=Double.NaN,distance=Double.POSITIVE_INFINITY;
            for(var t:cells.getOrDefault(key((int)Math.floor(rendered.x()/4),(int)Math.floor(rendered.z()/4)),List.of())){
                double y=t.heightAt(rendered),delta=Math.abs(y-rendered.y());
                // Compare the actual road slabs. Rendering per band and merging
                // equal-height collision bands triangulate a twisted quad
                // differently; their existing deck volumes must still overlap.
                if(Double.isFinite(y)&&y+1e-7>=rendered.y()-renderedThickness
                        &&rendered.y()+1e-7>=y-t.thickness()&&delta<distance){best=y;distance=delta;}
            }
            return Double.isFinite(best)?new Point3(rendered.x(),best,rendered.z()):null;
        }
    }
    private record Mesh(Grid pavement,Grid collision,Grid paint,List<Triangle> guidePaint){}
    private record SidewalkSurface(Triangle base,Triangle top){}
    private static UUID id(){return new UUID(1515,++sequence);}
    private static double cross(Point3 a,Point3 b,Point3 p){return (b.x()-a.x())*(p.z()-a.z())-(b.z()-a.z())*(p.x()-a.x());}
    private static void check(Case c,boolean value,String rule,String detail,Point3 at){
        checks++;if(!value&&failureKeys.add(c.name()+":"+rule))failures.add(new Failure(c.name(),rule,detail,at));
    }
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile){
        var start=new RoadGraph.Node(id(),a);var end=new RoadGraph.Node(id(),b);var curve=RoadCurve.line(a,b);
        return new RoadGraph.Segment(start,end,new RoadGraph.Edge(id(),OWNER,start.id(),end.id(),
                curve.out(),curve.in(),profile,5,RoadGraph.Structure.GROUND));
    }
    private static CrossSection preset(String name){
        return StandardSections.ALL.stream().map(StandardSections.Preset::section)
                .filter(p->p.id().equals(name)).findFirst().orElseThrow().withLighting(StreetLights.Config.OFF);
    }
    private static CrossSection hostProfile(int sides){
        var base=preset("o6_green");if(sides==0)return base;
        var bands=new ArrayList<>(base.bands());
        if((sides&1)!=0){
            bands.set(0,StandardSections.band("left_edge",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,3.5));
            bands.set(bands.size()-1,StandardSections.band("right_edge",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,3.5));
        }
        if((sides&2)!=0){
            bands.add(0,StandardSections.band("cycle_left",CrossSection.Kind.CYCLE,CrossSection.Flow.REVERSE,2));
            bands.add(StandardSections.band("cycle_right",CrossSection.Kind.CYCLE,CrossSection.Flow.FORWARD,2));
        }
        if((sides&4)!=0){
            bands.add(0,new CrossSection.Band("walk_left",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2,.15,"minecraft:smooth_stone"));
            bands.add(new CrossSection.Band("walk_right",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2,.15,"minecraft:smooth_stone"));
        }
        return new CrossSection("fix15_host_"+sides,1,bands).withLighting(StreetLights.Config.OFF);
    }
    private static LaneJunctions.Target target(List<RoadGraph.Segment> roads,Point3 center,String laneId){
        for(var road:roads){
            var path=road.ribbon();double meter=Gantries.project(path,center);
            if(path.station(meter).center().distance(center)>1e-5)continue;
            var lane=LaneTapers.lanes(road.edge().profile()).stream().filter(l->l.id().equals(laneId)).findFirst().orElseThrow();
            return new LaneJunctions.Target(road,lane,meter/path.length(),0,0);
        }
        throw new AssertionError("fixture target is not on a host work piece: "+center);
    }
    private static Point3 point(LaneJunctions.Target target){
        var path=target.host().ribbon();return path.station(target.parameter()*path.length()).at(target.lane().center())
                .add(new Point3(0,target.lane().height(),0));
    }
    /** The same acceptance oracle must compile and run against the untouched rebuilt baseline. */
    private static LaneJunctions.Choice choice(LaneJunctions.Choice pick,RoadGraph.Segment host,
                                               RampOptions options,boolean departure,CrossSection ramp){
        try{
            var method=RampSections.class.getMethod("choice",LaneJunctions.Choice.class,RoadGraph.Segment.class,
                    RampOptions.class,boolean.class,CrossSection.class);
            return (LaneJunctions.Choice)method.invoke(null,pick,host,options,departure,ramp);
        }catch(NoSuchMethodException baseline){
            return RampSections.choice(pick,host,options,departure);
        }catch(InvocationTargetException failure){
            var cause=failure.getCause();if(cause instanceof RuntimeException runtime)throw runtime;
            if(cause instanceof Error error)throw error;
            throw new IllegalStateException("ramp choice failed",cause);
        }catch(ReflectiveOperationException failure){throw new IllegalStateException("cannot invoke ramp choice",failure);}
    }
    private static Scene create(Case spec){
        var profile=hostProfile(spec.sides());
        var a0=new Point3(-160,56,0);var a1=new Point3(80,56,0);
        var b0=new Point3(100,56+spec.grade(),-60);var b1=new Point3(100,56+spec.grade(),220);
        var source=road(spec.reverse()?a1:a0,spec.reverse()?a0:a1,profile);
        var arrival=road(spec.reverse()?b1:b0,spec.reverse()?b0:b1,profile);
        var left=RoadJunctions.workSections(source,64,false);var right=RoadJunctions.workSections(arrival,64,false);
        String lane=spec.reverse()?"lane_0":"lane_5";
        var from=target(left,new Point3(0,56,0),lane);var to=target(right,new Point3(100,56+spec.grade(),86),lane);
        var ramp=preset("r"+spec.lanes()+(spec.shoulder()?"_shoulder":""));
        var draft=road(point(from),point(to),ramp);var options=new RampOptions(spec.exit(),spec.entry(),RampOptions.Connection.DIRECTIONAL);
        var original=new ArrayList<>(left);original.addAll(right);
        var shifted=RampSections.moveEndpoints(draft,from,to,options);
        var route=RampRouting.fitClearance(shifted,from,to,List.of(),options,
                (at,radius,y)->new RampRouting.Clearance(-64,320,Double.NEGATIVE_INFINITY,true,List.of()),original).segments();
        var start=choice(new LaneJunctions.Choice(from.host().edge().id(),lane,0,0,source.edge().alignment()),from.host(),options,true,ramp);
        var end=choice(new LaneJunctions.Choice(to.host().edge().id(),lane,0,0,arrival.edge().alignment()),to.host(),options,false,ramp);
        var data=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var r:original)data.put(r.edge().id(),r);
        var changed=new HashSet<UUID>();var replacing=new HashSet<UUID>();
        for(int i=0;i<route.size();i++){
            var edit=RoadJunctions.connect(route.get(i),data.values(),i==0,i==route.size()-1,start,end,false,options,route);
            for(var old:edit.before()){data.remove(old.edge().id());replacing.add(old.edge().id());}
            for(var next:edit.after()){data.put(next.edge().id(),next);changed.add(next.edge().id());}
        }
        return new Scene(spec,List.copyOf(original),List.copyOf(data.values()),replacing,changed,
                source.edge().alignment(),arrival.edge().alignment(),draft.edge().alignment(),ramp,from,to);
    }
    private static void triangle(Grid into,Point3 a,Point3 b,Point3 c,int color,UUID owner){into.add(new Triangle(a,b,c,color,owner));}
    private static Mesh mesh(Scene scene,SpatialRoads index){
        var pavement=new Grid();var collision=new Grid();var paint=new Grid();var guides=new ArrayList<Triangle>();
        for(var road:scene.roads()){
            var id=road.edge().id();var path=index.ribbon(id);
            var surface=new JunctionFaces(path,road.edge().profile(),RoadPaint.strips(road,road.ribbon(),path),
                    index.laneMasks(id),index.mouthPaint(id),index.goreMasks(id));
            for(var quad:surface.quads()){
                if(quad.layer()==JunctionFaces.Layer.WALL)continue;
                var into=quad.layer()==JunctionFaces.Layer.BAND?pavement:paint;
                int color=quad.layer()==JunctionFaces.Layer.BAND?(road.edge().alignment().equals(scene.ramp())?0x3b707e:0x666b70):quad.color();
                triangle(into,quad.a(),quad.b(),quad.c(),color,id);triangle(into,quad.a(),quad.c(),quad.d(),color,id);
            }
            for(var face:index.solid(id))collision.add(new Triangle(face.a(),face.b(),face.c(),0,id,face.thickness()));
            for(var part:index.fixtures(id))if(part.surface()==RoadFixtures.Surface.ROAD_MARKING){
                var top=part.top();var a=new Triangle(top.get(0),top.get(1),top.get(2),0xffffff,id);
                var b=new Triangle(top.get(0),top.get(2),top.get(3),0xffffff,id);
                if(Math.abs(a.area())>1e-10){paint.add(a);guides.add(a);}
                if(Math.abs(b.area())>1e-10){paint.add(b);guides.add(b);}
            }
        }
        return new Mesh(pavement,collision,paint,List.copyOf(guides));
    }
    private static List<SidewalkSurface> sidewalkSurfaces(Scene scene,SpatialRoads index){
        var result=new ArrayList<SidewalkSurface>();
        for(var road:scene.roads())if(!road.edge().alignment().equals(scene.ramp())){
            var path=index.ribbon(road.edge().id());var rows=path.stations();double left=-road.edge().profile().width()/2;
            for(var band:road.edge().profile().bands()){
                double right=left+band.width();
                if(band.kind()==CrossSection.Kind.WALK&&band.height()>0)for(int i=1;i<rows.size();i++){
                    var a=rows.get(i-1);var b=rows.get(i);double mid=(left+right)/2;var lift=new Point3(0,band.height(),0);
                    var aa=path.band(a,mid);var bb=path.band(b,mid);var id=road.edge().id();
                    result.add(new SidewalkSurface(new Triangle(a.at(left),a.at(right),b.at(right),0,id),
                            new Triangle(aa.at(left).add(lift),aa.at(right).add(lift),bb.at(right).add(lift),0,id)));
                    result.add(new SidewalkSurface(new Triangle(a.at(left),b.at(right),b.at(left),0,id),
                            new Triangle(aa.at(left).add(lift),bb.at(right).add(lift),bb.at(left).add(lift),0,id)));
                }
                left=right;
            }
        }
        return List.copyOf(result);
    }
    private static Point3 expectedSurface(Point3 nominal,List<SidewalkSurface> sidewalks,Grid sharedMouth){
        if(sharedMouth==null||!sharedMouth.covers(nominal,.05))return nominal;
        // SlowCrossings explicitly retains the walking band's real height in
        // render and collision, while comparing its shared mouth at the host
        // motor plane. Only the current strip's authorized mouth mask may use
        // that surface. Derive its level independently from the host band/curb
        // design; a later crossing or a missing motor surface still fails.
        for(var sidewalk:sidewalks)if(sidewalk.base().contains(nominal,.05)){
            double y=sidewalk.top().heightAt(nominal);
            if(Double.isFinite(y))return new Point3(nominal.x(),y,nominal.z());
        }
        return nominal;
    }
    private static void coverage(Scene scene,SpatialRoads index,Mesh mesh){
        int probes=0;var sidewalks=sidewalkSurfaces(scene,index);
        for(var road:scene.roads())if(road.edge().alignment().equals(scene.ramp())){
            var profile=road.edge().profile();var path=index.ribbon(road.edge().id());
            var shared=new HashMap<Integer,Grid>();
            for(var entry:index.laneMasks(road.edge().id()).entrySet()){
                var grid=new Grid();for(var face:entry.getValue())triangle(grid,face.a(),face.b(),face.c(),0,road.edge().id());shared.put(entry.getKey(),grid);
            }
            // Include every work seam and both sides of it, not just the authored endpoints.
            var distances=new TreeSet<Double>();distances.add(0d);distances.add(path.length());
            for(double d=.1875;d<path.length();d+=.375)distances.add(d);
            var rows=path.stations();int strip=1;
            for(double d:distances){
                while(strip+1<rows.size()&&rows.get(strip).length()<d-1e-8)strip++;
                var row=path.station(d);double offset=-profile.width()/2;
                for(var band:profile.bands()){
                    for(double fraction:new double[]{.04,.25,.5,.75,.96}){
                        var nominal=path.band(row,offset+band.width()/2).at(offset+fraction*band.width()).add(new Point3(0,band.height(),0));
                        var p=expectedSurface(nominal,sidewalks,shared.get(strip));
                        var rendered=mesh.pavement().surfaceAt(p,.05);
                        check(scene.spec(),rendered!=null,"pavement-coverage",
                                "missing rendered band "+band.id()+", local distance="+d+", width fraction="+fraction,p);
                        // Support coverage and top-face deviation are separate
                        // observations. The former uses real deck thickness;
                        // the latter is reported without inventing a new product
                        // tolerance for the baseline's different triangulations.
                        var support=mesh.collision().solidSupport(rendered==null?p:rendered,RoadEnvelope.THICKNESS);
                        check(scene.spec(),support!=null,"collision-coverage",
                                "rendered ramp band lacks overlapping solid deck support "+band.id()+", local distance="+d,p);
                        if(rendered!=null&&support!=null){
                            heightSamples++;double delta=Math.abs(rendered.y()-support.y());
                            if(delta>maximumSurfaceDelta){maximumSurfaceDelta=delta;maximumSurfaceScene=scene.spec().name();maximumSurfaceAt=rendered;}
                        }
                        probes++;coverageSamples++;
                    }
                    offset+=band.width();
                }
            }
            for(boolean start:new boolean[]{true,false}){
                var node=start?road.start():road.end();if(node.socket()==null)continue;
                var row=path.station(start?0:path.length());var direction=RampMouths.tangent(row).mul(start?-.25:.25);
                for(var lane:LaneTapers.lanes(profile))for(double fraction:new double[]{-.4,0,.4}){
                    var p=row.at(lane.center()+lane.width()*fraction).add(direction).add(new Point3(0,lane.height(),0));
                    check(scene.spec(),mesh.pavement().covers(p,.05),start?"departure-mouth-width":"arrival-mouth-width",
                            "motor lane "+lane.id()+" has no receiving pavement beyond its terminal",p);
                }
            }
        }
        check(scene.spec(),probes>100,"fixture-ramp-coverage","fixture must exercise real fitted ramp surfaces",null);
    }
    private static double coordinate(Point3 point,RoadRibbon.Station row){
        double n=Math.hypot(row.rightX(),row.rightZ());return ((point.x()-row.center().x())*row.rightX()+(point.z()-row.center().z())*row.rightZ())/n;
    }
    private static void clearMotorPaint(Scene scene,SpatialRoads index,Mesh mesh){
        // Actual additional guide/gore triangles must not cross an open ramp lane.
        // This is deliberately restricted to the RAMP alignment. KEEP_LANE's
        // reserved host lane is supposed to contain hatching and is not probed.
        // Existing divider paint on a two-lane ramp is intentionally not part of this list.
        for(var road:scene.roads())if(road.edge().alignment().equals(scene.ramp())){
            var path=index.ribbon(road.edge().id());var lanes=LaneTapers.lanes(road.edge().profile());
            for(var face:mesh.guidePaint()){
                var p=face.center();var projection=RampMouths.project(path,p);var row=projection.station();
                var tangent=RampMouths.tangent(row);var delta=p.sub(row.center());
                double along=delta.x()*tangent.x()+delta.z()*tangent.z();
                if(row.length()<1e-6&&along<-.02||row.length()>path.length()-1e-6&&along>.02)continue;
                double lateral=coordinate(p,row);
                for(var lane:lanes){
                    double a=coordinate(row.at(lane.center()-lane.width()/2),row),b=coordinate(row.at(lane.center()+lane.width()/2),row);
                    if(lateral<=Math.min(a,b)+.35||lateral>=Math.max(a,b)-.35)continue;
                    var floor=row.at(lane.center()).y()+lane.height();if(Math.abs(p.y()-floor)>.08)continue;
                    paintSamples++;
                    check(scene.spec(),false,"guide-inside-ramp-lane","additional guide/gore paint crosses "+lane.id()+", local distance="+row.length(),p);
                }
            }
        }
    }
    private static double motorWidth(RoadRibbon.Station row,CrossSection profile,CrossSection.Flow flow){
        double width=0;for(var lane:LaneTapers.lanes(profile))if(lane.flow()==flow)
            width+=row.at(lane.center()-lane.width()/2).distance(row.at(lane.center()+lane.width()/2));
        return width;
    }
    private static void downstreamWidths(Scene scene,SpatialRoads index){
        var spec=scene.spec();var flow=spec.reverse()?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
        double rampMotorWidth=LaneTapers.lanes(scene.rampProfile()).stream().mapToDouble(LaneTapers.Lane::width).sum();
        for(boolean departure:new boolean[]{true,false}){
            var alignment=departure?scene.source():scene.arrival();
            var last=scene.roads().stream().filter(r->r.edge().alignment().equals(alignment))
                    .max(Comparator.comparingDouble(r->departure?Math.max(r.start().position().x(),r.end().position().x()):Math.max(r.start().position().z(),r.end().position().z()))).orElseThrow();
            var path=index.ribbon(last.edge().id());var row=path.station(spec.reverse()?0:path.length());
            double expected=12;
            if(departure&&spec.exit()==RampOptions.Exit.DROP_LANE)expected-=rampMotorWidth;
            if(!departure&&spec.entry()==RampOptions.Entry.ADD_LANE)expected+=rampMotorWidth;
            double actual=motorWidth(row,last.edge().profile(),flow);
            check(spec,Math.abs(actual-expected)<1e-5,departure?"departure-lane-count":"arrival-lane-count",
                    "actual motor width="+actual+", expected="+expected,row.center());
            check(spec,Math.abs(motorWidth(row,last.edge().profile(),flow==CrossSection.Flow.FORWARD?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD)-12)<1e-5,
                    "opposite-carriageway","ramp mode altered the opposite carriageway",row.center());
        }
    }
    private static void validate(Scene scene,SpatialRoads finished){
        var geometries=new LinkedHashMap<UUID,SpatialRoads.Geometry>();
        for(var road:scene.roads())geometries.put(road.edge().id(),SpatialRoads.Geometry.of(road));
        SpatialRoads.Neighbors near=node->scene.roads().stream().filter(r->r.start().id().equals(node)||r.end().id().equals(node)).map(r->geometries.get(r.edge().id())).toList();
        try(var original=new SpatialRoads();var inside=new SpatialRoads()){
            original.installAll(scene.original());
            for(var road:scene.roads())if(scene.changed().contains(road.edge().id())){
                var geometry=SpatialRoads.mouthGeometry(geometries.get(road.edge().id()),near);
                try{
                    original.validate(geometry,scene.replacing(),near,SpatialRoads.REJECT,g->finished.solid(g.segment().edge().id()));
                    inside.validate(geometry,Set.of(),near,SpatialRoads.REJECT,g->finished.solid(g.segment().edge().id()));
                    check(scene.spec(),true,"valid-connected-mouth","",null);
                }catch(RoadEnvelope.Conflict conflict){check(scene.spec(),false,"valid-connected-mouth",conflict.getMessage(),conflict.at);}
                inside.add(geometry);
            }
        }
        if(scene.spec().exit()==RampOptions.Exit.DIRECT&&scene.spec().entry()==RampOptions.Entry.DIRECT&&scene.spec().lanes()==1&&!scene.spec().shoulder()){
            var ramps=scene.roads().stream().filter(r->r.edge().alignment().equals(scene.ramp())).toList();
            var middle=ramps.get(ramps.size()/2);var path=finished.ribbon(middle.edge().id());var row=path.station(path.length()/2);
            var across=new Point3(row.rightX()*9,0,row.rightZ()*9);
            var obstacle=road(row.center().sub(across),row.center().add(across),preset("o1_one"));boolean rejected=false;
            try{finished.validate(SpatialRoads.Geometry.of(obstacle));}catch(RoadEnvelope.Conflict expected){rejected=true;}
            check(scene.spec(),rejected,"unrelated-overlap","a new unrelated road through the ramp must still be rejected",row.center());
        }
    }
    private static void scene(Case spec,Path export){
        scenes++;int before=failures.size();
        try{
            var scene=create(spec);
            try(var index=new SpatialRoads()){
                index.installAll(scene.roads());var mesh=mesh(scene,index);
                coverage(scene,index,mesh);clearMotorPaint(scene,index,mesh);downstreamWidths(scene,index);validate(scene,index);
                if(export!=null)writeSvg(export,scene,mesh);
            }
        }catch(RuntimeException|AssertionError failure){
            check(spec,false,"scene-construction",failure.getClass().getSimpleName()+": "+failure.getMessage(),failure instanceof RoadEnvelope.Conflict c?c.at:null);
        }
        System.out.println(spec.name()+": "+(failures.size()==before?"PASS":"FAIL ("+(failures.size()-before)+" distinct issues)"));
    }
    private static void polygon(StringBuilder out,Triangle t){
        out.append("<path d=\"M ").append(t.a().x()).append(' ').append(t.a().z()).append(" L ")
                .append(t.b().x()).append(' ').append(t.b().z()).append(" L ").append(t.c().x()).append(' ').append(t.c().z())
                .append(" Z\" fill=\"#").append(String.format(Locale.ROOT,"%06x",t.color()&0xffffff)).append("\"/>\n");
    }
    private static void writeSvg(Path directory,Scene scene,Mesh mesh){
        var points=mesh.pavement().faces.stream().flatMap(t->java.util.stream.Stream.of(t.a(),t.b(),t.c())).toList();
        double x=points.stream().mapToDouble(Point3::x).min().orElse(0)-5,z=points.stream().mapToDouble(Point3::z).min().orElse(0)-5;
        double width=points.stream().mapToDouble(Point3::x).max().orElse(1)-x+5,height=points.stream().mapToDouble(Point3::z).max().orElse(1)-z+5;
        var out=new StringBuilder("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"1400\" height=\"1200\" viewBox=\"")
                .append(x).append(' ').append(z-8).append(' ').append(width).append(' ').append(height+8).append("\">\n")
                .append("<rect x=\"").append(x).append("\" y=\"").append(z-8).append("\" width=\"").append(width).append("\" height=\"").append(height+8).append("\" fill=\"#ddd4b0\"/>\n")
                .append("<text x=\"").append(x+3).append("\" y=\"").append(z-2).append("\" font-size=\"3.2\" font-family=\"sans-serif\">").append(scene.spec().name()).append("</text>\n");
        for(var face:mesh.pavement().faces)polygon(out,face);for(var face:mesh.paint().faces)polygon(out,face);
        for(var failure:failures)if(failure.scene().equals(scene.spec().name())&&failure.at()!=null)
            out.append("<circle cx=\"").append(failure.at().x()).append("\" cy=\"").append(failure.at().z()).append("\" r=\"1.25\" fill=\"none\" stroke=\"#ff3030\" stroke-width=\".3\"><title>").append(failure.rule()).append("</title></circle>\n");
        out.append("</svg>\n");
        try{Files.createDirectories(directory);Files.writeString(directory.resolve(scene.spec().name()+".svg"),out,StandardCharsets.UTF_8);}
        catch(IOException failure){throw new IllegalStateException("cannot export actual ramp mesh",failure);}
    }
    private static List<Case> cases(boolean all){
        var result=new LinkedHashSet<Case>();
        var options=List.of(RampOptions.DEFAULT,
                new RampOptions(RampOptions.Exit.AUXILIARY,RampOptions.Entry.DIRECT,RampOptions.Connection.DIRECTIONAL),
                new RampOptions(RampOptions.Exit.DIRECT,RampOptions.Entry.AUXILIARY,RampOptions.Connection.DIRECTIONAL),
                new RampOptions(RampOptions.Exit.KEEP_LANE,RampOptions.Entry.ADD_LANE,RampOptions.Connection.DIRECTIONAL),
                new RampOptions(RampOptions.Exit.DROP_LANE,RampOptions.Entry.ADD_LANE,RampOptions.Connection.DIRECTIONAL),
                new RampOptions(RampOptions.Exit.DROP_LANE,RampOptions.Entry.MERGE_LANE,RampOptions.Connection.DIRECTIONAL),
                new RampOptions(RampOptions.Exit.KEEP_LANE,RampOptions.Entry.DIRECT,RampOptions.Connection.DIRECTIONAL),
                new RampOptions(RampOptions.Exit.AUXILIARY,RampOptions.Entry.AUXILIARY,RampOptions.Connection.DIRECTIONAL));
        // fix16's explicit user rule permits wider sections only at ordinary /
        // auxiliary mouths on both ends. Keep this end-to-end matrix within
        // allowed editor inputs; paint-only stress tests cover other raw meshes.
        for(var option:options)for(int lanes:new int[]{1,2})for(boolean shoulder:new boolean[]{false,true})
            if(option.allowsCustomSection()||lanes==1&&!shoulder)
                result.add(new Case(option.exit(),option.entry(),lanes,shoulder,false,10.4,0));
        if(all){
            for(var exit:RampOptions.Exit.values())for(var entry:RampOptions.Entry.values())for(int lanes:new int[]{1,2})
                for(boolean shoulder:new boolean[]{false,true})for(boolean reverse:new boolean[]{false,true})for(double grade:new double[]{0,10.4})
                    if(new RampOptions(exit,entry,RampOptions.Connection.DIRECTIONAL).allowsCustomSection()||lanes==1&&!shoulder)
                        result.add(new Case(exit,entry,lanes,shoulder,reverse,grade,0));
            for(int sides:new int[]{1,2,4,6,7})for(int lanes:new int[]{1,2})for(boolean shoulder:new boolean[]{false,true})
                result.add(new Case(RampOptions.Exit.DIRECT,RampOptions.Entry.DIRECT,lanes,shoulder,false,10.4,sides));
        }
        return List.copyOf(result);
    }
    public static int run(){return run(false,null,null);}
    private static int run(boolean all,Path export,String filter){
        checks=0;scenes=0;coverageSamples=0;paintSamples=0;sequence=0;heightSamples=0;maximumSurfaceDelta=0;maximumSurfaceScene=null;maximumSurfaceAt=null;failures.clear();failureKeys.clear();
        for(var spec:cases(all))if(filter==null||spec.name().contains(filter))scene(spec,export);
        if(scenes==0)throw new IllegalArgumentException("no scenario matches filter: "+filter);
        System.out.println("Fix15 actual geometry: scenes="+scenes+", checks="+checks+", pavement/collision probes="+coverageSamples+", forbidden paint samples="+paintSamples+", distinct failures="+failures.size());
        System.out.printf(Locale.ROOT,"Rendered/collision top-height observations: %d, maximum difference=%.9f m, scene=%s, at=%s%n",
                heightSamples,maximumSurfaceDelta,maximumSurfaceScene,maximumSurfaceAt);
        if(!failures.isEmpty()){
            var why=new StringBuilder("Fix15 actual ramp geometry failed:\n");
            for(var failure:failures)why.append(failure.scene()).append(" | ").append(failure.rule()).append(" | ").append(failure.detail()).append(" | ").append(failure.at()).append('\n');
            throw new AssertionError(why.toString());
        }
        return checks;
    }
    public static void main(String[] args){
        boolean all=false;Path export=null;String filter=null;
        for(String arg:args){if(arg.equals("--all"))all=true;else if(arg.startsWith("--export="))export=Path.of(arg.substring(9));
            else if(arg.startsWith("--case="))filter=arg.substring(7);else throw new IllegalArgumentException("unknown option: "+arg);}
        System.out.println("Fix15RampGeometryVerification passed: "+run(all,export,filter)+" checks");
    }
    private Fix15RampGeometryVerification(){}
}
