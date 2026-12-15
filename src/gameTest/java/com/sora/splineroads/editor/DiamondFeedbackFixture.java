package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;

/** Real construction fixtures shared by diamond world tests and native editor review. */
public final class DiamondFeedbackFixture {
    private static final TicketType<UUID> TICKET=TicketType.create("sr_diamond_feedback",UUID::compareTo);
    public record Site(Point3 center,List<UUID> upper,List<UUID> lower,List<UUID> junctions,List<UUID> transverse){}
    public record Inspection(List<Point3> upperMouths,List<Point3> lowerMouths,List<Point3> slowMouths,int laneSamples,int railOpenings){}
    public record SurfaceView(String name,Point3 focus,float yaw,float pitch,double distance,boolean planting){}
    public record SurfaceInspection(List<SurfaceView> views,int junctions,int trimmedRoads,double overlapArea,double paintArea,double plantedArea,int roadsideFaces,int pierFaces){}
    public static void daylight(ServerPlayer player){
        var level=player.serverLevel();level.setDayTime(6000);level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,level.getServer());
    }
    /** Inspect saved native triangles, including the exact junction footprint.
     * A rendered screenshot alone cannot distinguish two coincident slabs. */
    public static SurfaceInspection verifySurfaces(Collection<RoadGraph.Segment> input){
        var roads=List.copyOf(input);var nodes=new LinkedHashMap<UUID,RoadGraph.Node>();var incident=new HashMap<UUID,List<RoadGraph.Segment>>();
        for(var road:roads)for(var node:List.of(road.start(),road.end())){
            nodes.put(node.id(),node);incident.computeIfAbsent(node.id(),id->new ArrayList<>()).add(road);
        }
        var hubs=new ArrayList<RoadJunctions.Hub>();
        for(var node:nodes.values())if(incident.get(node.id()).size()>=3){var hub=RoadJunctions.hub(node,incident.get(node.id()));if(hub!=null)hubs.add(hub);}
        require(!hubs.isEmpty(),"Native diamond review has no actual surface junction");
        var occluders=new ArrayList<RoadEnvelope.Deck>();var greens=new ArrayList<RoadEnvelope.Deck>();
        int trimmed=0,roadsideFaces=0,pierFaces=0;double overlap=0,paint=0,planted=0;
        for(var road:roads){
            for(var pier:road.edge().supports().piers())for(var part:pier.parts())for(var face:part.collision()){
                pierFaces++;occluders.add(face);
                for(var hub:hubs)for(var pavement:hub.deck()){
                    var conflict=RoadEnvelope.check(face,pavement);
                    require(conflict==null,"Native bridge pier obstructs the surface junction: road="+road.edge().id()
                            +" node="+hub.node().id()+" conflict="+conflict);
                }
            }
            var form=road.edge().surfaceForm();var origin=road.start().position();
            if(form==null){occluders.addAll(RoadEnvelope.decks(road.ribbon(),road.edge().profile(),0));continue;}
            for(var face:form.faces()){
                var triangle=new RoadEnvelope.Deck(origin.add(face.a()),origin.add(face.b()),origin.add(face.c()),0,0);
                if(face.layer()==RoadForm.Layer.LEAVES&&face.solidDepth()>0)greens.add(triangle);
                if(face.layer()!=RoadForm.Layer.PAINT)occluders.add(triangle);
                if(face.layer()==RoadForm.Layer.SOIL&&face.solidDepth()>0&&face.material().equals(RoadForm.PLANTER_SOIL)){
                    double area=area(triangle)/2;require(area>1e-10,"Native low planting contains an empty triangle");planted+=area;
                }
            }
            for(var hub:hubs)if(hub.cuts().containsKey(road.edge().id())){
                trimmed++;roadsideFaces+=verifyRoadsideClearance(road,hub);
                for(var face:form.faces()){
                    var triangle=new RoadEnvelope.Deck(origin.add(face.a()),origin.add(face.b()),origin.add(face.c()),0,0);
                    if(face.layer()==RoadForm.Layer.DECK||face.layer()==RoadForm.Layer.WALK)overlap+=overlap(triangle,hub.deck());
                    if(face.layer()==RoadForm.Layer.PAINT)paint+=overlap(triangle,hub.deck());
                }
            }
        }
        require(trimmed>=2,"Native diamond did not inspect both saved lower carriageways");
        require(roadsideFaces>0,"Native diamond did not inspect actual roadside collision faces");
        require(overlap<1e-6,"Native saved pavement still overlaps junction fill: "+overlap+" square metres");
        require(paint<1e-6,"Native saved straight lane paint still crosses junction: "+paint+" square metres");
        require(planted>100,"Native shallow ramp slots are still bare: planting="+planted+" square metres");
        for(var hub:hubs)occluders.addAll(hub.deck());
        var views=new ArrayList<SurfaceView>();var hub=hubs.stream().min(Comparator.comparingDouble(h->h.node().position().z())).orElseThrow();
        views.add(clearView("surface-junction",hub.node().position(),false,occluders));
        greens.sort(Comparator.comparingDouble(DiamondFeedbackFixture::area).reversed());
        SurfaceView planting=null;
        for(var green:greens){
            var center=green.a().add(green.b()).add(green.c()).mul(1d/3);
            planting=tryView("low-planting-slot",center,true,occluders);if(planting!=null)break;
        }
        require(planting!=null,"Native low planting has no unobstructed side view");views.add(planting);
        return new SurfaceInspection(List.copyOf(views),hubs.size(),trimmed,overlap,paint,planted,roadsideFaces,pierFaces);
    }
    public static String verifySharedFrames(Collection<RoadGraph.Segment> roads){
        int level=0,stepped=0,contacts=0,duplicates=0;
        double minClearance=Double.POSITIVE_INFINITY;
        var lower=new ArrayList<RoadEnvelope.Deck>();
        var ramps=new HashMap<UUID,List<RoadEnvelope.Deck>>();
        for(var road:roads){
            var piece=road.edge().interchange();
            if(piece==null)continue;
            if(piece.diamondRamp())ramps.computeIfAbsent(road.edge().alignment(),k->new ArrayList<>()).addAll(SpatialRoads.Geometry.of(road).decks());
            if(piece.name().equals("主路 2"))lower.addAll(SpatialRoads.Geometry.of(road).decks());
        }
        var ground=new DeckClipIndex(lower);
        for(var road:roads)for(var pier:road.edge().supports().piers()){
            var frame=pier.shared();if(frame==null)continue;
            boolean even=pier.soffit().y()-frame.beamTop()<=1e-5;
            if(even)level++;else stepped++;
            var parts=pier.parts();require(parts.size()==(even?7:9)&&pier.foundations().size()==3,"Shared support must have exactly three shafts and feet");
            for(var target:List.of(road.edge().alignment(),frame.leftRamp(),frame.rightRamp())){
                boolean main=target.equals(road.edge().alignment());double y=main?pier.soffit().y():frame.beamTop();
                var decks=main?SpatialRoads.Geometry.of(road).decks():ramps.get(target);
                require(decks!=null,"Shared frame lost a branch");
                double nearest=Double.POSITIVE_INFINITY;
                for(var part:parts.subList(6,parts.size()))for(var beam:part.collision()){
                    if(Math.abs(beam.a().y()-y)>1e-5)continue;
                    for(var deck:decks){
                        var overlap=RoadEnvelope.overlap(deck,beam);
                        if(RoadEnvelope.hasArea(overlap))for(var p:overlap)nearest=Math.min(nearest,p.y()-deck.thickness()-y);
                    }
                }
                require(nearest>=-1e-5&&nearest<.0021,"Deck lost shared bearing: "+nearest);
                contacts++;
            }
            for(var other:roads)if(frame.bears(other.edge().alignment()))for(var old:other.edge().supports().piers()){
                double distance=Math.abs((old.soffit().x()-pier.soffit().x())*pier.rightZ()-(old.soffit().z()-pier.soffit().z())*pier.rightX());
                if(distance<9.99)duplicates++;
            }
            for(var part:parts)for(var face:part.collision()){
                var local=new ArrayList<RoadEnvelope.Deck>();ground.collect(face.a(),face.b(),face.c(),face.c(),local);
                for(var deck:local){
                    require(RoadEnvelope.check(face.asPier(),deck)==null,"Shared support occupies lower road or clearance");
                    if(part.height()>.8+1e-7||deck.plantingSeat()||deck.clearance()<4)continue;
                    var overlap=RoadEnvelope.overlap(deck,face);
                    if(RoadEnvelope.hasArea(overlap))for(var p:overlap)minClearance=Math.min(minClearance,face.a().y()-face.thickness()-p.y());
                }
            }
        }
        require(level>0&&stepped>0&&duplicates==0,"Missing shared bearing or duplicate ramp pier: "+level+"/"+stepped+"/"+duplicates);
        return "sharedLevel="+level+" sharedStepped="+stepped+" deckBearings="+contacts+" redundant="+duplicates+" minimumOverLanes="+minClearance;
    }
    private static int verifyRoadsideClearance(RoadGraph.Segment road,RoadJunctions.Hub hub){
        int checked=0;
        // A saved form uses the complete ribbon for procedural streetscape.
        // Checking only saved DECK/PAINT misses a hedge crossing the junction.
        for(var part:Streetscape.parts(road,road.ribbon(),List.of()))for(var face:part.collision()){
            checked++;
            for(var pavement:hub.deck()){
                var conflict=RoadEnvelope.check(face,pavement);
                require(conflict==null,"Native roadside fixture obstructs the surface junction: road="+road.edge().id()
                        +" node="+hub.node().id()+" conflict="+conflict);
            }
        }
        return checked;
    }
    private static double area(RoadEnvelope.Deck t){return Math.abs((t.b().x()-t.a().x())*(t.c().z()-t.a().z())-(t.b().z()-t.a().z())*(t.c().x()-t.a().x()));}
    private static double height(RoadEnvelope.Deck t,Point3 p){
        var a=t.a();var b=t.b();var c=t.c();double bx=b.x()-a.x(),bz=b.z()-a.z(),cx=c.x()-a.x(),cz=c.z()-a.z(),det=bx*cz-bz*cx;
        double px=p.x()-a.x(),pz=p.z()-a.z();return a.y()+(b.y()-a.y())*(px*cz-pz*cx)/det+(c.y()-a.y())*(bx*pz-bz*px)/det;
    }
    private static double overlap(RoadEnvelope.Deck source,List<RoadEnvelope.Deck> decks){
        if(area(source)<1e-9)return 0;double result=0;
        for(var deck:decks){
            if(area(deck)<1e-9)continue;var polygon=RoadEnvelope.overlap(source,deck);
            if(polygon.size()<3||polygon.stream().anyMatch(p->Math.abs(height(source,p)-height(deck,p))>.05))continue;
            for(int i=2;i<polygon.size();i++)result+=area(new RoadEnvelope.Deck(polygon.get(0),polygon.get(i-1),polygon.get(i),0,0))/2;
        }
        return result;
    }
    private static SurfaceView clearView(String name,Point3 focus,boolean green,List<RoadEnvelope.Deck> occluders){
        var view=tryView(name,focus,green,occluders);require(view!=null,"Native target is hidden by another road level: "+focus);return view;
    }
    private static SurfaceView tryView(String name,Point3 focus,boolean green,List<RoadEnvelope.Deck> occluders){
        for(float pitch:(green?new float[]{8,12,18,28}:new float[]{28,18,12,8}))for(float yaw:new float[]{0,180,90,270}){
            double distance=green?9:38,angle=Math.toRadians(yaw),down=Math.toRadians(pitch);
            var direction=new Point3(-Math.sin(angle)*Math.cos(down),-Math.sin(down),Math.cos(angle)*Math.cos(down));
            var camera=focus.sub(direction.mul(distance));
            if(occluders.stream().noneMatch(face->{double hit=face.ray(camera,direction);return hit<distance-.15;}))
                return new SurfaceView(name,focus,yaw,pitch,distance,green);
        }
        return null;
    }
    /** Poll only the new native template, never an earlier fixture group. */
    public static List<RoadGraph.Segment> installedTemplate(ServerPlayer player,Point3 center,int expected){
        var graph=GraphStorage.in(player.serverLevel()).graph;
        var nearest=graph.edges().stream().filter(e->e.interchange()!=null&&e.interchange().style()==InterchangeLayout.Style.SPUI&&e.interchange().name().equals("主路 2"))
                .map(e->graph.segment(e.id())).min(Comparator.comparingDouble(r->RampMouths.project(r.ribbon(),center).distance())).orElse(null);
        if(nearest==null||RampMouths.project(nearest.ribbon(),center).distance()>20)return List.of();
        var group=nearest.edge().interchange().group();var result=graph.edges().stream().filter(e->e.interchange()!=null&&e.interchange().group().equals(group)).map(e->graph.segment(e.id())).toList();
        return result.size()>=expected?result:List.of();
    }
    /** Read the same saved road faces and native rail/gore model used by the
     * editor. These points are deliberately close to the actual join, not the
     * interchange centre, so native captures expose the driving corridor. */
    public static Inspection verifyGeometry(Collection<RoadGraph.Segment> input){
        var roads=List.copyOf(input);var model=new RampGore.Layout(roads);var high=new ArrayList<Point3>();var low=new ArrayList<Point3>();var slow=new ArrayList<Point3>();
        var decks=new HashMap<UUID,DeckClipIndex>();int samples=0,openings=0;
        for(var run:model.geometry().alignments()){
            var template=run.pieces().get(0).edge().interchange();
            if(template==null||!DiamondLayout.matches(template.style())||!template.name().startsWith("菱形匝道"))continue;
            var first=run.pieces().get(0).start();var last=run.pieces().get(run.pieces().size()-1).end();
            var landing=first.socket()!=null&&first.socket().side()==0?first:last;
            require(landing.socket()!=null&&landing.socket().side()==0,"菱形低口缺少第二外车道原生接点");
            var host=model.geometry().alignments().stream().filter(a->a.pieces().stream().anyMatch(r->LaneJunctions.attached(landing,r))).findFirst().orElseThrow();
            boolean fromStart=landing.id().equals(first.id());low.add(run.fromEnd(fromStart,12).center());
            for(double d=0;d<=run.path().length();d+=4){
                var row=run.fromEnd(fromStart,d);var q=RampMouths.project(host.path(),row.center());var at=q.station();
                double height=row.center().y()-at.center().y();if(height<-.01||height>5.8)continue;
                var road=host.owner(at.length());var profile=road.edge().profile();
                var selected=LaneTapers.lanes(profile).stream().filter(l->l.id().equals(landing.socket().lane())).findFirst().orElseThrow();
                var outside=DiamondLayout.lane(profile,selected.flow(),0);
                require(DiamondLayout.lane(profile,selected.flow(),1).id().equals(selected.id()),"浅坡没有跟随原第二外车道");
                require(Math.abs(LaneTapers.physicalWidth(outside,at)-outside.width())<1e-4,"下层最外侧通行车道被缩窄");
                require(Math.abs(LaneTapers.physicalWidth(selected,at)-selected.width())<1e-4,"下层接入车道宽度被缩放");
                var inner=at.at(selected.center()-selected.width()/2);var outer=at.at(selected.center()+selected.width()/2);
                var axis=new Point3(at.rightX(),0,at.rightZ());double a=RampMouths.dot(inner.sub(at.center()),axis),b=RampMouths.dot(outer.sub(at.center()),axis);
                for(double side:new double[]{-1,1}){
                    var edge=row.at(side*run.profile().width()/2);double value=RampMouths.dot(edge.sub(at.center()),axis);
                    require(value>=Math.min(a,b)-.025&&value<=Math.max(a,b)+.025,"浅坡占用了第二外车道之外的通行路面");
                }
                var index=decks.computeIfAbsent(road.edge().id(),id->new DeckClipIndex(actualDecks(road)));
                for(double fraction:new double[]{.05,.25,.5,.75,.95}){
                    var point=at.at(outside.center()+outside.width()*(fraction-.5)).add(new Point3(0,outside.height(),0));
                    var near=new ArrayList<RoadEnvelope.Deck>();index.collect(point,point,point,point,near);
                    require(near.stream().anyMatch(f->covers(f,point,1e-4)),"下层最外侧车道实际铺装被匝道裁空："+point);samples++;
                }
            }
        }
        for(var mouth:model.geometry().mouths()){
            var route=mouth.ramp();var edge=route.pieces().get(0).edge();
            var node=mouth.start()?route.pieces().get(0).start():route.pieces().get(route.pieces().size()-1).end();
            if(node.socket()!=null&&node.socket().slowCrossing())slow.add(mouth.rampAt(Math.max(18,mouth.nose()-8)).center());
            if(edge.interchange()==null||!DiamondLayout.matches(edge.interchange().style())||node.socket()==null||node.socket().side()==0)continue;
            high.add(mouth.rampAt(18).center());int local=0;
            for(double d:new double[]{10,14,18,22}){
                var a=mouth.hostAt(d-.1);var b=mouth.hostAt(d+.1);double nominal=mouth.side()*mouth.host().profile().width()/2;
                var ea=a.at(nominal);var eb=b.at(nominal);var point=ea.mix(eb,.5);
                boolean shared=route.pieces().stream().flatMap(r->RoadEnvelope.decks(r.ribbon(),r.edge().profile(),0).stream()).anyMatch(f->covers(f,point,.04));
                if(!shared)continue;
                double inset=mouth.host().profile().roadClass()==CrossSection.RoadClass.HIGHWAY?.31:.21;
                var id=mouth.host().owner((a.length()+b.length())/2).edge().id();
                double blocked=model.rails(id,a.at(nominal-mouth.side()*inset),b.at(nominal-mouth.side()*inset),ea,eb).stream().mapToDouble(l->l.a().distance(l.b())).sum();
                require(blocked<1e-5,"上层护栏仍截断真实共面匝道口");local++;openings++;
            }
            require(local>=2,"上层缺少可实际汇入/汇出的共面开口");
            var ink=route.pieces().stream().flatMap(r->model.parts(r.edge().id()).stream()).toList();
            boolean guide=false;
            for(var part:ink){
                var p=part.a().mix(part.b(),.5);double d=RampMouths.project(route.path(),p).station().length();d=mouth.start()?d:route.path().length()-d;
                if(d<2||d>17)continue;var row=mouth.hostAt(d);var profile=mouth.host().profileAt(row.length());
                var line=row.at(RampMouths.motorPaintEdge(profile,mouth.side()));
                if(Math.hypot(p.x()-line.x(),p.z()-line.z())<.35)guide=true;
            }
            require(guide,"上层匝道与最外侧机动车道之间缺少原生虚线引导");
        }
        if(!low.isEmpty())require(low.size()==4&&high.size()==4,"菱形未完整检查四组高低口");
        for(var road:roads)for(var opening:road.edge().tapers())if(opening.opening()){
            var path=road.ribbon();double x=-road.edge().profile().width()/2;
            for(var band:road.edge().profile().bands()){
                double mid=x+band.width()/2;x+=band.width();if(!band.id().equals(opening.lane()))continue;
                double d=(opening.from()+opening.to())/2;var row=path.station(d);
                require(path.dividerOpening(d,mid,0)&&path.surfaceMaterial(band,d,mid).equals("splineroads:road/asphalt"),"慢行隔离带开口未形成真实沥青通道");
                var point=path.band(row,mid).at(mid).add(new Point3(0,band.height(),0));
                require(RoadEnvelope.decks(path,road.edge().profile(),5).stream().noneMatch(f->f.plantingSeat()&&covers(f,point,1e6)),"车辆开口仍被标成可落桥墩绿带");
            }
        }
        return new Inspection(List.copyOf(high),List.copyOf(low),List.copyOf(slow),samples,openings);
    }
    private static List<RoadEnvelope.Deck> actualDecks(RoadGraph.Segment road){return road.edge().form()==null?RoadEnvelope.decks(road.ribbon(),road.edge().profile(),5):road.edge().surfaceForm().decks(road.start().position(),5);}
    private static boolean covers(RoadEnvelope.Deck face,Point3 p,double tolerance){
        var a=face.a();var b=face.b();var c=face.c();double bx=b.x()-a.x(),bz=b.z()-a.z(),cx=c.x()-a.x(),cz=c.z()-a.z();
        double area=bx*cz-bz*cx;if(Math.abs(area)<1e-12)return false;
        double px=p.x()-a.x(),pz=p.z()-a.z(),u=(px*cz-pz*cx)/area,v=(bx*pz-bz*px)/area;
        return u>=-1e-7&&v>=-1e-7&&u+v<=1+1e-7&&Math.abs(a.y()+(b.y()-a.y())*u+(c.y()-a.y())*v-p.y())<tolerance;
    }
    private static void require(boolean value,String message){if(!value)throw new IllegalStateException(message);}
    public record SlowInspection(List<Point3> crossings,List<Point3> cycleFloors,int walkCutSamples,int floorSamples){}
    public static SlowInspection verifySlowGeometry(Collection<RoadGraph.Segment> input){
        var roads=input.stream().map(r->{var restored=GraphStorage.readSegment(GraphStorage.writeSegment(r));require(restored.equals(r),"慢行接入口保存读档丢失真实断面");return restored;}).toList();
        var floors=new ArrayList<Point3>();var crossings=new ArrayList<Point3>();var protectedFloors=new ArrayList<RoadEnvelope.Deck>();int samples=0,marks=0;
        boolean markedWalk=false;
        try(var index=new SpatialRoads()){
            index.installAll(roads);
            var ramps=new DeckClipIndex(roads.stream().filter(r->r.edge().profile().roadClass()==CrossSection.RoadClass.RAMP)
                    .flatMap(r->index.solid(r.edge().id()).stream()).toList());
            for(var road:roads){
                var profile=road.edge().profile();if(road.edge().laneConnector())continue;var path=index.ribbon(road.edge().id());
                var deck=new DeckClipIndex(index.solid(road.edge().id()));double x=-profile.width()/2;
                for(var band:profile.bands()){
                    double left=x,right=x+band.width();x=right;if(band.kind()!=CrossSection.Kind.WALK&&band.kind()!=CrossSection.Kind.CYCLE)continue;
                    for(int i=1;i<path.stations().size();i++){
                        var a=path.band(path.stations().get(i-1),(left+right)/2);var b=path.band(path.stations().get(i),(left+right)/2);var lift=new Point3(0,band.height(),0);
                        protectedFloors.add(new RoadEnvelope.Deck(a.at(left).add(lift),a.at(right).add(lift),b.at(right).add(lift),0,-1));
                        protectedFloors.add(new RoadEnvelope.Deck(a.at(left).add(lift),b.at(right).add(lift),b.at(left).add(lift),0,-1));
                    }
                    // These are the actual tessellated rows. Evaluating the
                    // analytic underpass curve at an unrelated six-metre grid
                    // does not lie exactly on its rendered linear triangles.
                    for(var row:path.stations()){
                        var floor=path.band(row,(left+right)/2);
                        require(Math.abs(floor.at(right).distance(floor.at(left))-band.width())<1e-4,"慢行带宽在匝道口被吃掉");
                        if(band.kind()==CrossSection.Kind.WALK)require(Math.abs(floor.center().y()-row.center().y())<=band.height()+1e-4,"行人路线被改造成自行车下穿坡");
                        for(double f:new double[]{.15,.5,.85}){
                            var point=floor.at(left+f*band.width()).add(new Point3(0,band.height(),0));var near=new ArrayList<RoadEnvelope.Deck>();deck.collect(point,point,point,point,near);
                            boolean retained=near.stream().anyMatch(v->covers(v,point,1e-4));
                            if(band.kind()==CrossSection.Kind.WALK){
                                var base=row.at(left+f*band.width());
                                var motor=new ArrayList<RoadEnvelope.Deck>();ramps.collect(base,base,base,base,motor);
                                if(motor.stream().anyMatch(v->covers(v,base,.025))){
                                    // The common edge of two cuts can leave a zero-width remnant
                                    // (e.g. two vertices 5e-11 m apart). Match the actual collision
                                    // query, which clips to the body and requires a positive area.
                                    boolean raised=retained&&near.stream().anyMatch(v->covers(v,point,1e-4)&&
                                            v.heights(point.x()-.22,point.z()-.22,point.x()+.22,point.z()+.22)!=null);
                                    require(!raised||band.height()<.001,"匝道碰撞面仍被抬高人行道覆盖："+point);
                                    crossings.add(base);marks++;continue;
                                }
                            }
                            require(retained,"慢行带实际铺装不连续："+point);samples++;
                        }
                    }
                }
                for(var span:road.edge().cycleSpans()){
                    double from=Math.max(path.stations().get(0).length(),span.from()),to=Math.min(path.length(),span.to());if(to<=from)continue;
                    double d=(from+to)/2,mid=(span.left()+span.right())/2;var row=path.station(d);var floor=path.band(row,mid);
                    require(row.center().y()-floor.center().y()>=span.drop()-1e-4,"持久化非机动车下穿只有记录、路面没有实际下降");
                    floors.add(floor.at(mid));
                    require(RoadFixtures.fixed(road,path).stream().anyMatch(p->p.solid()&&p.height()>1&&Math.abs(p.a().y()-floor.center().y())<2),"自行车下穿没有随真实地板生成护墙");
                }
                require(index.slowCrossings(road.edge().id()).isEmpty(),"匝道保留了悬空的过街标线");
            }
            var model=new RampGore.Layout(roads);var slowIndex=new DeckClipIndex(protectedFloors);
            for(var mouth:model.geometry().mouths()){
                var node=mouth.start()?mouth.ramp().pieces().get(0).start():mouth.ramp().pieces().get(mouth.ramp().pieces().size()-1).end();
                markedWalk|=node.socket()!=null&&node.socket().slowCrossing()&&mouth.host().profile().bands().stream().anyMatch(b->b.kind()==CrossSection.Kind.WALK);
            }
            for(var road:roads)for(var part:model.parts(road.edge().id())){
                var vertices=part.top();
                var ink=new RoadEnvelope.Deck(vertices.get(0),vertices.get(1),vertices.get(2),0,-1);
                var near=new ArrayList<RoadEnvelope.Deck>();slowIndex.collect(ink.a(),ink.b(),ink.c(),ink.c(),near);
                // Test the whole triangle. Touching the clipped edge has zero
                // area, while a narrow overlap can miss the centroid entirely.
                require(near.stream().noneMatch(v->RoadEnvelope.overlapsAtHeight(v,ink,.18)),
                        "机动车导流线覆盖了仍在使用的自行车/人行通道："+ink);
            }
            if(markedWalk)require(marks>0,"未找到接管人行道交叠处的匝道实际路面");
        }
        return new SlowInspection(List.copyOf(crossings),List.copyOf(floors),marks,samples);
    }
    public static EditHistory.Change build(ServerPlayer player,EditHistory.Change proposed){
        var level=player.serverLevel();var store=GraphStorage.in(level);var chunks=new HashSet<Long>();
        try{
            var affected=new ArrayList<>(proposed.before());affected.addAll(proposed.after());
            for(var road:affected)for(long key:SpatialRoads.Geometry.of(road).chunks())for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                var chunk=new ChunkPos(ChunkPos.getX(key)+dx,ChunkPos.getZ(key)+dz);
                if(chunks.add(chunk.toLong())){level.getChunkSource().addRegionTicket(TICKET,chunk,0,player.getUUID());level.getChunk(chunk.x,chunk.z);}
            }
            var structured=withTerrain(player,chunks,()->EditorServer.planStructures(level,store,proposed));
            List<SpatialRoads.Geometry> geometry;
            try{geometry=withTerrain(player,chunks,()->EditorServer.validateChange(player,store,structured));}
            catch(RoadEnvelope.Conflict conflict){
                try{fixtureContactDiagnostics(structured,conflict.at);}catch(RuntimeException diagnostic){
                    System.out.println("FIXTURE_CONTACT_DIAGNOSTIC_FAILED "+diagnostic);
                }
                throw conflict;
            }
            var change=withTerrain(player,chunks,()->TerrainEdits.prepare(player,store,structured,geometry));
            withTerrain(player,chunks,()->{BridgeFoundations.verify(level,change,geometry);TerrainEdits.verify(player,change.deltas());return null;});
            EditorServer.applyChange(player,store,store.graph.revision(),change,geometry);EditorServer.checkpoint(player,change);TerrainJournal.finishQueued(level);
            return change;
        }finally{for(long key:chunks)level.getChunkSource().removeRegionTicket(TICKET,new ChunkPos(key),0,player.getUUID());}
    }
    /** Test diagnostics only: inspect the actual proposed fixed surfaces at the
     * rejected point, then preserve the original production validation failure. */
    private record ContactOwner(int index,RoadGraph.Segment road,RoadFixtures.Part part){}
    private static void fixtureContactDiagnostics(EditHistory.Change structured,Point3 at){
        var owners=new IdentityHashMap<RoadEnvelope.Deck,ContactOwner>();
        var fixtures=new ArrayList<RoadEnvelope.Deck>();var decks=new ArrayList<RoadEnvelope.Deck>();
        for(int i=0;i<structured.after().size();i++){
            var road=structured.after().get(i);var g=SpatialRoads.Geometry.of(road);
            for(var face:g.decks())if(nearContact(face,at)){decks.add(face);owners.put(face,new ContactOwner(i,road,null));}
            var piers=new HashSet<RoadFixtures.Part>();for(var pier:road.edge().supports().piers())piers.addAll(pier.parts());
            for(var part:g.fixtures())for(var raw:part.collision()){
                var face=piers.contains(part)?raw.asPier():raw;
                if(nearContact(face,at)){fixtures.add(face);owners.put(face,new ContactOwner(i,road,part));}
            }
        }
        System.out.println("FIXTURE_CONTACT_DIAGNOSTIC at="+at+" structuredRoads="+structured.after().size()+" nearbyFixtures="+fixtures.size()+" nearbyDecks="+decks.size());
        int count=0;
        for(var a:fixtures)for(int kind=0;kind<2;kind++)for(var b:kind==0?decks:fixtures){
            var first=owners.get(a);var second=owners.get(b);
            if(first.index()==second.index()||kind==1&&first.index()>second.index())continue;
            var issue=RoadEnvelope.check(a,b);if(issue==null)continue;
            if(count++<24){
                System.out.println("FIXTURE_CONTACT_PAIR kind="+(kind==0?"fixture/deck":"fixture/fixture")+" issue="+issue);
                System.out.println("FIXTURE_CONTACT_A "+contactDescription(first,a));
                System.out.println("FIXTURE_CONTACT_B "+contactDescription(second,b));
            }
        }
        System.out.println("FIXTURE_CONTACT_DIAGNOSTIC_END exactPairs="+count+" originalFailurePreserved=true");
    }
    private static boolean nearContact(RoadEnvelope.Deck f,Point3 at){
        return Math.min(f.a().x(),Math.min(f.b().x(),f.c().x()))<=at.x()+1&&Math.max(f.a().x(),Math.max(f.b().x(),f.c().x()))>=at.x()-1
                &&Math.min(f.a().z(),Math.min(f.b().z(),f.c().z()))<=at.z()+1&&Math.max(f.a().z(),Math.max(f.b().z(),f.c().z()))>=at.z()-1;
    }
    private static String contactDescription(ContactOwner owner,RoadEnvelope.Deck face){
        var road=owner.road();var edge=road.edge();var part=owner.part();
        double area=Math.abs((face.b().x()-face.a().x())*(face.c().z()-face.a().z())-(face.b().z()-face.a().z())*(face.c().x()-face.a().x()));
        return "road="+edge.id()+" alignment="+edge.alignment()+" name="+(edge.interchange()==null?edge.profile().id():edge.interchange().name())
                +" start="+road.start()+" end="+road.end()+" structure="+edge.structure()+" cycleSpans="+edge.cycleSpans()
                +(part==null?" deck":" part="+part.surface()+" width="+part.width()+" height="+part.height()+" from="+part.a()+" to="+part.b()+" length="+part.a().distance(part.b()))
                +" faceArea="+area+" face="+face;
    }
    /** Synchronous world fixtures honour the same requested terrain chunks as
     * the native background builder. Support-seat searches can extend beyond
     * the original road's coarse bounds; never treat a missing chunk as clear. */
    private static <T> T withTerrain(ServerPlayer player,Set<Long> held,java.util.function.Supplier<T> action){
        var seen=new HashSet<Long>();var level=player.serverLevel();
        while(true)try{return action.get();}catch(BuildWorkload.NeedsChunks missing){
            if(!seen.add(missing.chunk)||seen.size()>4096)throw missing;
            var chunk=new ChunkPos(missing.chunk);
            if(held.add(missing.chunk))level.getChunkSource().addRegionTicket(TICKET,chunk,0,player.getUUID());
            level.getChunk(chunk.x,chunk.z);
        }
    }
    public static EditHistory.Change template(ServerPlayer player,Point3 center,InterchangeLayout.Style style){
        return template(player,center,style,CrossSection.RoadClass.HIGHWAY,false);
    }
    public static EditHistory.Change template(ServerPlayer player,Point3 center,InterchangeLayout.Style style,CrossSection.RoadClass type,boolean mirror){
        var request=new CompoundTag();request.putString("Style",style.name());request.putBoolean("Place",true);request.put("Center",GraphStorage.point(center));
        request.putBoolean("Mirror",mirror);
        var options=InterchangeLayout.MainRoadOptions.defaults(style);
        options=options.with("main_1",new InterchangeLayout.Options(4,type,InterchangeLayout.Divider.BARRIER,false));
        InterchangeOptions.writeRoads(request,style,options);
        return build(player,InterchangeEditor.plan(player,GraphStorage.in(player.serverLevel()),request));
    }
    public static CrossSection slowSection(boolean cycle,boolean walk,boolean left){
        var original=StandardSections.divided(4,CrossSection.RoadClass.ORDINARY,"yellow").withLighting(StreetLights.Config.OFF);
        return slowSection(original,cycle,walk,left);
    }
    public static CrossSection sixLaneSlowSection(boolean cycle,boolean walk,boolean left){
        return slowSection(StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"green").withLighting(StreetLights.Config.OFF),cycle,walk,left);
    }
    private static CrossSection slowSection(CrossSection original,boolean cycle,boolean walk,boolean left){
        if(!cycle&&!walk)return left?StandardSections.mirror(original):original;
        var bands=new ArrayList<CrossSection.Band>();
        if(walk)bands.add(new CrossSection.Band("walk_left",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3,.15,"minecraft:smooth_stone"));
        bands.add(new CrossSection.Band("green_left",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,2.5,0,"minecraft:grass_block"));
        if(cycle)bands.add(new CrossSection.Band("cycle_left",CrossSection.Kind.CYCLE,CrossSection.Flow.REVERSE,3,0,"splineroads:road/asphalt"));
        bands.addAll(original.bands());
        if(cycle)bands.add(new CrossSection.Band("cycle_right",CrossSection.Kind.CYCLE,CrossSection.Flow.FORWARD,3,0,"splineroads:road/asphalt"));
        bands.add(new CrossSection.Band("green_right",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,2.5,0,"minecraft:grass_block"));
        if(walk)bands.add(new CrossSection.Band("walk_right",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3,.15,"minecraft:smooth_stone"));
        var profile=new CrossSection("feedback_slow_"+cycle+"_"+walk,1,bands,false,Map.of(),CrossSection.RoadClass.ORDINARY);
        return left?StandardSections.mirror(profile):profile;
    }
    /** Exercise the ordinary fitted-interchange request, including source-road
     * selection, instead of installing a synthetic already-fitted preview. */
    public static EditHistory.Change slowRoutes(ServerPlayer player,Point3 center,boolean cycle,boolean walk,boolean mirror,boolean left){
        var profile=slowSection(cycle,walk,left);var node=new RoadGraph.Node(UUID.randomUUID(),center);var before=new ArrayList<RoadGraph.Segment>();
        var picked=new ArrayList<UUID>();
        for(int axis=0;axis<2;axis++){
            UUID alignment=UUID.randomUUID();
            for(int sign:new int[]{-1,1}){
                var outer=new RoadGraph.Node(UUID.randomUUID(),center.add(axis==0?new Point3(sign*900,0,0):new Point3(0,0,sign*900)));
                var road=road(player.getUUID(),sign<0?outer:node,sign<0?node:outer,profile,RoadGraph.Structure.GROUND,alignment);
                var parts=RoadJunctions.workSections(road,64);before.addAll(parts);if(sign<0)picked.add(parts.get(parts.size()-1).edge().id());
            }
        }
        build(player,new EditHistory.Change(UUID.randomUUID(),List.of(),before));var store=GraphStorage.in(player.serverLevel());
        var selected=new ListTag();for(var id:picked){var tag=new CompoundTag();tag.putUUID("Id",id);tag.putLong("Version",store.graph.versionOf(id));selected.add(tag);}
        var request=new CompoundTag();request.putString("Style","CLOVERLEAF");request.put("Selected",selected);request.putBoolean("Mirror",mirror);request.putBoolean("AdjustEndpoints",true);
        return build(player,InterchangeEditor.plan(player,store,request));
    }
    public static Site existing(ServerPlayer player,Point3 center,int junctions){
        return existing(player,center,junctions,false,false,false);
    }
    public static Site existing(ServerPlayer player,Point3 center,int junctions,boolean cycle,boolean walk,boolean left){
        var section=slowSection(StandardSections.divided(8,CrossSection.RoadClass.ORDINARY,"green").withLighting(StreetLights.Config.OFF),cycle,walk,left);
        var start=new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(-500,0,0)));
        var end=new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(500,0,0)));
        var lower=road(player.getUUID(),start,end,section,RoadGraph.Structure.GROUND,UUID.randomUUID());
        double[] stations=junctions==0?new double[0]:junctions==1?new double[]{500}:junctions==2?new double[]{380,620}:new double[]{380,500,620};
        var split=stations.length==0?List.of(lower):RoadJunctions.splitAtMeters(lower,stations);
        var ground=new ArrayList<RoadGraph.Segment>();var nodes=new LinkedHashMap<UUID,RoadGraph.Node>();
        for(int i=0;i<stations.length;i++){
            var old=split.get(i).end();nodes.put(old.id(),new RoadGraph.Node(old.id(),old.position(),old.rules(),old.socket(),old.signals(),false));
        }
        for(var s:split){var fixed=new RoadGraph.Segment(nodes.getOrDefault(s.start().id(),s.start()),nodes.getOrDefault(s.end().id(),s.end()),s.edge());
            ground.addAll(RoadJunctions.workSections(fixed,64));}
        var cross=StandardSections.divided(4,CrossSection.RoadClass.ORDINARY,"yellow").withLighting(StreetLights.Config.OFF);
        if(left)cross=StandardSections.mirror(cross);
        var transverse=new ArrayList<UUID>();
        for(var node:nodes.values()){
            var alignment=UUID.randomUUID();
            for(int side:new int[]{-1,1}){
                var far=new RoadGraph.Node(UUID.randomUUID(),node.position().add(new Point3(0,0,side*100)));
                var s=road(player.getUUID(),side<0?far:node,side<0?node:far,cross,RoadGraph.Structure.GROUND,alignment);
                ground.add(s);transverse.add(s.edge().id());
            }
        }
        build(player,new EditHistory.Change(UUID.randomUUID(),List.of(),ground));
        var upperSection=StandardSections.divided(4,CrossSection.RoadClass.HIGHWAY,"rail").withLighting(StreetLights.Config.OFF);
        if(left)upperSection=StandardSections.mirror(upperSection);
        var a=new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(-500,10,0)));
        var b=new RoadGraph.Node(UUID.randomUUID(),center.add(new Point3(500,10,0)));
        var high=RoadJunctions.workSections(road(player.getUUID(),a,b,upperSection,RoadGraph.Structure.ELEVATED,UUID.randomUUID()),64);
        build(player,new EditHistory.Change(UUID.randomUUID(),List.of(),high));
        return new Site(center,high.stream().map(r->r.edge().id()).toList(),ground.stream().filter(r->r.edge().alignment().equals(lower.edge().alignment())).map(r->r.edge().id()).toList(),List.copyOf(nodes.keySet()),List.copyOf(transverse));
    }
    public static CompoundTag request(ServerPlayer player,Site site){
        var store=GraphStorage.in(player.serverLevel());var selection=new ListTag();
        for(var ids:List.of(site.upper(),site.lower())){
            var road=ids.stream().map(store.graph::segment).filter(Objects::nonNull)
                    .min(Comparator.comparingDouble(s->Math.abs(s.ribbon().station(s.ribbon().length()/2).center().x()-site.center().x()))).orElseThrow();
            var row=new CompoundTag();row.putUUID("Id",road.edge().id());row.putLong("Version",store.graph.versionOf(road.edge().id()));selection.add(row);
        }
        var input=new CompoundTag();input.putString("Op","interchange");input.putString("Style","SPUI");input.putDouble("DiamondRange",600);input.put("Selected",selection);return input;
    }
    public static EditHistory.Change retrofit(ServerPlayer player,Site site){
        return build(player,InterchangeEditor.plan(player,GraphStorage.in(player.serverLevel()),request(player,site)));
    }
    /** Put a legal, actually built old median column exactly where the missing
     * lower junction will be added. This is not a random pier-placement fixture. */
    public static BridgePiers.Pier forceOldPierAtMissingJunction(ServerPlayer player,Site site){
        var store=GraphStorage.in(player.serverLevel());var proposal=InterchangeEditor.plan(player,store,request(player,site));
        var cross=proposal.after().stream().filter(s->s.edge().interchange()!=null&&s.edge().interchange().name().equals("主路 3")).toList();
        if(cross.size()!=2)throw new IllegalStateException("Targeted column fixture needs an automatically created cross road");
        var at=cross.get(0).end().position();
        var host=site.upper().stream().map(store.graph::segment).filter(Objects::nonNull)
                .min(Comparator.comparingDouble(s->RampMouths.project(s.ribbon(),at).distance())).orElseThrow();
        var path=host.ribbon();double meter=Gantries.project(path,at);var row=path.station(meter);
        var old=host.edge().supports();var nearest=site.upper().stream().map(store.graph::segment).filter(Objects::nonNull)
                .flatMap(s->s.edge().supports().piers().stream()).min(Comparator.comparingDouble(p->Math.hypot(p.soffit().x()-at.x(),p.soffit().z()-at.z()))).orElseThrow();
        var pier=new BridgePiers.Pier(meter,new Point3(row.center().x(),nearest.soffit().y(),row.center().z()),nearest.floor(),row.rightX(),row.rightZ(),nearest.reach(),false);
        var piers=new ArrayList<BridgePiers.Pier>();for(var p:old.piers())if(Math.abs(p.station()-meter)>12)piers.add(p);piers.add(pier);
        var changed=new RoadGraph.Segment(host.start(),host.end(),host.edge().withSupports(new BridgePiers.Layout(true,piers,old.spans(),old.offset(),old.runLength())));
        build(player,new EditHistory.Change(UUID.randomUUID(),List.of(host),List.of(changed)));
        return pier;
    }
    private static RoadGraph.Segment road(UUID owner,RoadGraph.Node a,RoadGraph.Node b,CrossSection profile,RoadGraph.Structure structure,UUID alignment){
        var curve=RoadCurve.line(a.position(),b.position());return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),owner,a.id(),b.id(),curve.out(),curve.in(),profile,5,structure).withAlignment(alignment));
    }
    private DiamondFeedbackFixture(){}
}
