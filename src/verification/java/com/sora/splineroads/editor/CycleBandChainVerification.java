package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.nbt.*;

/** Cycle passages follow real continuous bands through an auxiliary motor-lane expansion. */
public final class CycleBandChainVerification {
    private static final UUID OWNER=new UUID(0,140018);
    private static int checks;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static void near(double a,double b,String message){check(Math.abs(a-b)<2e-6,message+": "+a+" / "+b);}
    private static CrossSection.Band band(String id,CrossSection.Kind kind,CrossSection.Flow flow,double width,double height){
        return new CrossSection.Band(id,kind,flow,width,height,kind==CrossSection.Kind.MOTOR?"splineroads:road/asphalt":"minecraft:stone");
    }
    private static CrossSection profile(){return profile(2.5);}
    private static CrossSection profile(double shoulderWidth){
        var bands=List.of(
            band("walk_l",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2,.15),band("cycle_l",CrossSection.Kind.CYCLE,CrossSection.Flow.REVERSE,2,0),
            band("emergency_l",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,2.5,0),band("r2",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0),band("r1",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0),
            band("median",CrossSection.Kind.MEDIAN,CrossSection.Flow.NONE,1,.15),band("f1",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0),band("f2",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0),
            band("emergency_r",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,2.5,0),band("cycle_r",CrossSection.Kind.CYCLE,CrossSection.Flow.FORWARD,2,0),band("walk_r",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2,.15));
        var adjusted=bands.stream().filter(b->shoulderWidth>0||b.kind()!=CrossSection.Kind.SHOULDER)
                .map(b->b.kind()==CrossSection.Kind.SHOULDER?band(b.id(),b.kind(),b.direction(),shoulderWidth,b.height()):b).toList();
        return new CrossSection("cycle_chain",1,adjusted,false,Map.of(),CrossSection.RoadClass.ORDINARY).withLighting(StreetLights.Config.OFF);
    }
    private static CrossSection ramp(){return new CrossSection("cycle_chain_ramp",1,List.of(band("ramp",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0)),false,Map.of(),CrossSection.RoadClass.RAMP).withLighting(StreetLights.Config.OFF);}
    private static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,CrossSection profile,UUID id,UUID alignment){
        var curve=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(id,OWNER,a.id(),b.id(),curve.out(),curve.in(),profile,5,RoadGraph.Structure.GROUND).withAlignment(alignment));
    }
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile){
        var id=UUID.randomUUID();return road(new RoadGraph.Node(UUID.randomUUID(),a),new RoadGraph.Node(UUID.randomUUID(),b),profile,id,id);
    }
    private static GraphStorage store(Collection<RoadGraph.Segment> roads){
        var data=new CompoundTag();data.putInt("Schema",1);data.putLong("Revision",1);var edges=new ListTag();
        for(var road:roads)edges.add(GraphStorage.writeSegment(road));data.put("Edges",edges);return GraphStorage.read(data);
    }
    private static List<RoadGraph.Segment> roads(GraphStorage store){return store.graph.edges().stream().map(e->store.graph.segment(e.id())).toList();}
    private static void apply(GraphStorage store,EditHistory.Change change){
        store.graph.replace(store.graph.revision(),change.before(),change.after(),OWNER,false);
        for(var before:change.before())store.spatial.remove(before.edge().id());store.spatial.installAll(change.after());
    }
    private static LaneJunctions.Target target(RoadGraph.Segment host,String id,double parameter){
        return new LaneJunctions.Target(host,LaneTapers.lanes(host.edge().profile()).stream().filter(l->l.id().equals(id)).findFirst().orElseThrow(),parameter,0,0);
    }
    private static Point3 point(LaneJunctions.Target target){var path=target.host().ribbon();return path.station(path.length()*target.parameter()).at(target.lane().center());}
    private static double[] range(CrossSection profile,String id){
        double left=-profile.width()/2;for(var band:profile.bands()){
            double right=left+band.width();if(band.id().equals(id))return new double[]{left,right,band.height()};left=right;
        }
        throw new AssertionError("missing cycle band "+id);
    }
    private static Point3 track(RoadGraph.Segment road,String id,boolean end,boolean right){
        var bounds=range(road.edge().profile(),id);var path=road.ribbon();var row=path.band(path.station(end?path.length():0),(bounds[0]+bounds[1])/2);
        return row.at(bounds[right?1:0]).add(new Point3(0,bounds[2],0));
    }
    private static void flatSideBandSeams(GraphStorage store,RoadJunctions.Layout layout,String context){
        var preview=new LinkedHashMap<UUID,RoadGraph.Segment>();
        for(var road:roads(store))preview.put(road.edge().id(),road);
        for(var road:layout.before())preview.remove(road.edge().id());
        for(var road:layout.after())preview.put(road.edge().id(),road);
        var flat=preview.values().stream().filter(r->r.edge().profile().roadClass()==CrossSection.RoadClass.ORDINARY)
                .map(r->new RoadGraph.Segment(r.start(),r.end(),r.edge().withCycleSpans(List.of()))).toList();
        for(var road:flat)for(var next:flat){
            if(!road.end().id().equals(next.start().id())||!road.edge().alignment().equals(next.edge().alignment()))continue;
            for(var band:road.edge().profile().bands())if(band.kind()==CrossSection.Kind.CYCLE||band.kind()==CrossSection.Kind.WALK)
                for(boolean right:new boolean[]{false,true})near(track(road,band.id(),true,right).distance(track(next,band.id(),false,right)),0,
                        context+": lateral "+band.id()+" edge must remain continuous before underpass refitting at "+road.end().position());
        }
    }
    private static void spanGeometry(GraphStorage store){
        var roads=roads(store);var starts=new HashMap<UUID,RoadGraph.Segment>();
        for(var road:roads)if(road.edge().profile().roadClass()==CrossSection.RoadClass.ORDINARY)starts.put(road.start().id(),road);
        for(var road:roads){
            for(var span:road.edge().cycleSpans()){
                var bounds=range(road.edge().profile(),span.band());near(span.left(),bounds[0],"span uses this work piece's nominal left edge");near(span.right(),bounds[1],"span uses this work piece's nominal right edge");
            }
            if(road.edge().profile().roadClass()!=CrossSection.RoadClass.ORDINARY)continue;
            var ribbon=road.ribbon();double offset=-road.edge().profile().width()/2;
            for(var band:road.edge().profile().bands()){
                if(band.kind()==CrossSection.Kind.SHOULDER&&!band.id().startsWith(RampSections.SIDE_BUFFER_PREFIX))
                    for(double f:new double[]{0,.25,.5,.75,1}){
                        var row=ribbon.station(ribbon.length()*f);
                        check(Math.abs(row.at(offset).distance(row.at(offset+band.width()))-band.width())<1e-6,
                                "the original shoulder keeps its exact width while the synthetic buffer carries the lateral change: "+band.id());
                    }
                offset+=band.width();
            }
            var next=starts.get(road.end().id());if(next==null||!next.edge().alignment().equals(road.edge().alignment()))continue;
            for(var band:road.edge().profile().bands())if(band.kind()==CrossSection.Kind.CYCLE)for(boolean right:new boolean[]{false,true})
                near(track(road,band.id(),true,right).distance(track(next,band.id(),false,right)),0,"cycle floor edges and height stay continuous across each work seam");
        }
    }
    private static void mappedJoins(GraphStorage store){
        for(var road:roads(store)){
            if(road.edge().profile().roadClass()!=CrossSection.RoadClass.ORDINARY)continue;
            var raw=road.ribbon();var actual=store.spatial.ribbon(road.edge().id());
            for(boolean start:new boolean[]{true,false}){
                var node=start?road.start():road.end();var arms=store.spatial.incident(node.id());if(arms.size()!=2)continue;
                var peer=arms.stream().filter(id->!id.equals(road.edge().id())).map(store.graph::segment).findFirst().orElseThrow();
                if(road.edge().profile().bands().equals(peer.edge().profile().bands())||
                        java.util.stream.Stream.of(road,peer).noneMatch(r->r.edge().profile().bands().stream().anyMatch(b->b.id().startsWith(RampSections.ADDED_PREFIX))))continue;
                for(double distance:new double[]{0,.5,1.5,3,6}){
                    double at=start?distance:raw.length()-distance;if(at<0||at>raw.length())continue;
                    double left=-road.edge().profile().width()/2;
                    for(var band:road.edge().profile().bands()){
                        double right=left+band.width();
                        if(band.kind()==CrossSection.Kind.MOTOR||band.kind()==CrossSection.Kind.MEDIAN)
                            for(double offset:new double[]{left,(left+right)/2,right})
                                near(actual.station(at).at(offset).distance(raw.station(at).at(offset)),0,
                                        "an already aligned divider must preserve actual motor/median positions and the existing auxiliary taper map: "+band.id());
                        left=right;
                    }
                }
            }
        }
    }
    private static void strict(GraphStorage store,Collection<RoadGraph.Segment> changed){
        for(var road:changed){store.spatial.validate(store.spatial.get(road.edge().id()),Set.of(road.edge().id()));checks++;}
    }
    @SuppressWarnings("unchecked")
    private static Set<Integer> shared(SpatialRoads.Geometry branch,SpatialRoads.Geometry host,List<RoadEnvelope.Deck> main,SpatialRoads.Neighbors near){
        try{
            var method=SpatialRoads.class.getDeclaredMethod("shared",SpatialRoads.Geometry.class,SpatialRoads.Geometry.class,List.class,List.class,SpatialRoads.Neighbors.class);
            method.setAccessible(true);return (Set<Integer>)method.invoke(null,branch,host,branch.decks(),main,near);
        }catch(ReflectiveOperationException failure){throw new AssertionError(failure);}
    }
    private static boolean mouthBounds(GraphStorage store,UUID alignment,RoadGraph.Segment root,RoadGraph.Segment ramp){
        var branch=store.spatial.get(ramp.edge().id());String added=root.start().socket().lane();
        var family=roads(store).stream().filter(r->r.edge().alignment().equals(alignment)).map(r->store.spatial.get(r.edge().id())).toList();
        SpatialRoads.Neighbors near=node->store.spatial.incident(node).stream().map(store.spatial::get).toList();
        for(var host:family){
            if(host.segment().edge().profile().bands().stream().anyMatch(b->b.id().equals(added)))continue;
            String inherited=SpatialRoads.continuingSlowLane(added,host,family);check("f2".equals(inherited),"the auxiliary lane keeps its recorded forward receiving lane");
            var plane=SlowCrossings.motorPlane(host.segment(),host.ribbon(),inherited);
            var crossingStrips=new HashSet<Integer>();
            for(var hostFace:host.decks())if(hostFace.contact()==RoadEnvelope.Contact.SIDEWALK&&plane.containsKey(hostFace))
                for(var face:branch.decks())if(RoadEnvelope.check(face,hostFace)!=null)crossingStrips.add(face.strip());
            if(crossingStrips.isEmpty())continue;
            check(SlowCrossings.motorPlane(host.segment(),host.ribbon(),added).isEmpty(),"the regression really passes beyond the added band's profile");
            var before=shared(branch,host,host.decks(),near);var after=shared(branch,host,SlowCrossings.atMotorPlane(host.decks(),plane),near);
            check(before.equals(after),"inheriting the motor plane must not enlarge the shared mouth's strip set");
            check(after.containsAll(crossingStrips),"every actual downstream sidewalk crossing remains inside the same continuous mouth");
            for(var face:host.decks())if(face.contact()==RoadEnvelope.Contact.SIDEWALK){
                near(face.a().y(),64.15,"the actual raised sidewalk stays at its original support height");
                near(face.b().y(),64.15,"the actual raised sidewalk stays at its original support height");
                near(face.c().y(),64.15,"the actual raised sidewalk stays at its original support height");
            }
            var detached=new RoadGraph.Segment(new RoadGraph.Node(root.start().id(),root.start().position()),root.end(),root.edge());
            var detachedRoot=SpatialRoads.Geometry.of(detached);
            SpatialRoads.Neighbors withoutSocket=node->near.at(node).stream()
                    .map(g->g.segment().edge().id().equals(root.edge().id())?detachedRoot:g).toList();
            var detachedBranch=ramp.edge().id().equals(root.edge().id())?detachedRoot:branch;
            check(shared(detachedBranch,host,SlowCrossings.atMotorPlane(host.decks(),plane),withoutSocket).isEmpty(),
                    "the same crossing without its real upstream socket does not inherit shared-mouth permission");
            return true;
        }
        return false;
    }
    private static void fixture(boolean reverse,RampOptions.Exit exit,RampOptions.Entry entry){
        fixture(reverse,exit,entry,2.5);
    }
    private static void fixture(boolean reverse,RampOptions.Exit exit,RampOptions.Entry entry,double shoulderWidth){
        var profile=profile(shoulderWidth);var a=road(new Point3(-240,64,0),new Point3(-24,64,0),profile);var b=road(new Point3(0,64,24),new Point3(0,64,240),profile);
        if(reverse){a=road(a.end().position(),a.start().position(),profile);b=road(b.end().position(),b.start().position(),profile);}
        var left=RoadJunctions.workSections(a,64,true);var right=RoadJunctions.workSections(b,64,true);var hosts=new ArrayList<>(left);hosts.addAll(right);
        var from=target(left.get(reverse?1:2),reverse?"r2":"f2",reverse?.35:.65);var to=target(right.get(reverse?2:1),reverse?"r2":"f2",reverse?.65:.35);
        var options=new RampOptions(exit,entry,RampOptions.Connection.DIRECTIONAL);var draft=RampSections.moveEndpoints(road(point(from),point(to),ramp()),from,to,options);
        var route=RampRouting.fitClearance(draft,from,to,List.of(),options,(p,r,y)->new RampRouting.Clearance(0,150,63.75,true,List.of()),hosts).segments();
        var start=RampSections.choice(new LaneJunctions.Choice(from.host().edge().id(),from.lane().id(),0,0,from.host().edge().alignment()),from.host(),options,true);
        var end=RampSections.choice(new LaneJunctions.Choice(to.host().edge().id(),to.lane().id(),0,0,to.host().edge().alignment()),to.host(),options,false);
        var store=store(hosts);var original=new HashMap<UUID,RoadGraph.Segment>();for(var host:hosts)original.put(host.edge().id(),host);
        var job=new ConstructionJobs.Job(UUID.randomUUID(),OWNER,route,0);job.startPick=start;job.endPick=end;
        boolean verifyMouth=!reverse&&exit==RampOptions.Exit.AUXILIARY&&shoulderWidth==2.5,mouthObserved=false;
        try{
            while(job.steps.size()<job.sections.size()){
                int i=job.nextSectionIndex();var layout=RoadJunctions.connect(job.sections.get(i),roads(store),i==0,i+1==job.sections.size(),start,end,false,options,job.sections);
                flatSideBandSeams(store,layout,exit+"/"+entry+" reverse="+reverse+" shoulder="+shoulderWidth+" section="+i);
                var change=CyclePassagePlanner.plan(store,new EditHistory.Change(UUID.randomUUID(),layout.before(),layout.after()));
                apply(store,change);spanGeometry(store);mappedJoins(store);
                // Automatic plan spans can put this crossing after the first work
                // section. Locate the real crossing rather than a fixed strip number.
                if(verifyMouth&&!mouthObserved)for(var ramp:change.after())
                    if(ramp.edge().alignment().equals(route.get(0).edge().alignment())){
                        var root=store.graph.segment(route.get(0).edge().id());
                        mouthObserved=mouthBounds(store,from.host().edge().alignment(),root,ramp);
                        if(mouthObserved)break;
                    }
                strict(store,change.after());job.finishSection();job.steps.add(change);
            }
            if(verifyMouth)check(mouthObserved,"the fixture reaches the original downstream raised-sidewalk conflict");
            if(exit==RampOptions.Exit.AUXILIARY||entry!=RampOptions.Entry.DIRECT)
                check(roads(store).stream().anyMatch(r->r.edge().profile().bands().stream().anyMatch(band->band.id().startsWith(RampSections.ADDED_PREFIX))),"the fixture creates a real extra motor band");
            if(exit==RampOptions.Exit.DROP_LANE){
                UUID alignment=a.edge().alignment();
                var endHost=roads(store).stream().filter(r->r.edge().alignment().equals(alignment))
                        .max(Comparator.comparingDouble(r->Math.max(r.start().position().x(),r.end().position().x()))).orElseThrow();
                var path=endHost.ribbon();var row=path.station(reverse?0:path.length());
                var lane=LaneTapers.lanes(endHost.edge().profile()).stream().filter(l->l.id().equals(reverse?"r2":"f2")).findFirst().orElseThrow();
                near(row.at(lane.center()-lane.width()/2).distance(row.at(lane.center()+lane.width()/2)),0,
                        "keeping the outer slow bands continuous must not restore the departed motor lane");
            }
            check(roads(store).stream().anyMatch(r->!r.edge().cycleSpans().isEmpty()),"the fixture creates actual cycle underpasses");
            for(var road:roads(store))check(GraphStorage.readSegment(GraphStorage.writeSegment(road)).equals(road),"local cycle bounds survive storage exactly");
            strict(store,roads(store));
            for(int i=job.steps.size()-1;i>=0;i--){var undo=job.steps.get(i).reverse();apply(store,undo);spanGeometry(store);mappedJoins(store);strict(store,undo.after());}
            var restored=new HashMap<UUID,RoadGraph.Segment>();for(var road:roads(store))restored.put(road.edge().id(),road);
            check(restored.equals(original),"undo restores exact original profiles and removes cycle passages");
            System.out.printf(Locale.ROOT,"cycle chain %s/%s reverse=%s shoulder=%.2f: %d queued steps and undo passed%n",exit,entry,reverse,shoulderWidth,job.steps.size());
        }finally{store.spatial.close();}
    }
    private static RoadGraph.Segment obstacle(double x){return road(new Point3(x,64,8),new Point3(x,64,30),ramp());}
    private static SpatialRoads.Geometry inheritanceRoad(List<String> ids,LaneTapers.Span span){
        var bands=ids.stream().map(id->band(id,CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0)).toList();
        var p=new CrossSection("inheritance",1,bands,false,Map.of(),CrossSection.RoadClass.ORDINARY).withLighting(StreetLights.Config.OFF);
        var s=road(new Point3(0,64,0),new Point3(20,64,0),p);
        return SpatialRoads.Geometry.of(new RoadGraph.Segment(s.start(),s.end(),span==null?s.edge():s.edge().withTapers(List.of(span))));
    }
    private static LaneTapers.Span inheritedSpan(String lane,String receiver){return new LaneTapers.Span(UUID.randomUUID(),lane,receiver,0,20,0,1);}
    private static void inheritance(){
        String a=RampSections.ADDED_PREFIX+"first",b=RampSections.ADDED_PREFIX+"second";
        var host=inheritanceRoad(List.of("f2"),null);
        var first=inheritanceRoad(List.of("f2",b,a),inheritedSpan(a,b));
        var second=inheritanceRoad(List.of("f2",b),inheritedSpan(b,"f2"));
        check("f2".equals(SpatialRoads.continuingSlowLane(a,host,List.of(first,second))),"consecutive auxiliary lanes follow their complete receiving-lane chain");
        check(a.equals(SpatialRoads.continuingSlowLane(a,first,List.of(first,second))),"a still-present auxiliary lane keeps its own identity");
        check(SpatialRoads.continuingSlowLane(a,host,List.of(first))==null,"a missing inherited step cannot borrow an unrelated lane");
        var ambiguous=inheritanceRoad(List.of("f2",a,b),inheritedSpan(a,"f2"));
        check(SpatialRoads.continuingSlowLane(a,host,List.of(first,second,ambiguous))==null,"two different recorded receivers are ambiguous and must not grant a plane");
        var cycle=inheritanceRoad(List.of(a,b),inheritedSpan(b,a));
        check(SpatialRoads.continuingSlowLane(a,host,List.of(first,cycle))==null,"a cyclic inheritance chain terminates without granting a plane");
        var temporary=inheritanceRoad(List.of("f2",a),new LaneTapers.Span(UUID.randomUUID(),a,"f2",0,20,0,1,.18,.28,true));
        check(SpatialRoads.continuingSlowLane(a,host,List.of(temporary))==null,"a temporary painted reservation is not geometric lane inheritance");
        var marked=inheritanceRoad(List.of("f2",a),new LaneTapers.Span(UUID.randomUUID(),a,"f2",0,20,0,1,1,1,true));
        check(SpatialRoads.continuingSlowLane(a,host,List.of(marked))==null,"paint alone cannot grant a shared motor plane");
        var reversed=new CrossSection("opposite",1,List.of(band("f2",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4,0)),false,Map.of(),CrossSection.RoadClass.ORDINARY).withLighting(StreetLights.Config.OFF);
        var opposite=SpatialRoads.Geometry.of(road(new Point3(0,64,0),new Point3(20,64,0),reversed));
        check(SpatialRoads.continuingSlowLane(a,opposite,List.of(first,second))==null,"an opposite-flow lane with a reused ID is not the recorded receiving lane");
        var raised=new CrossSection("higher",1,List.of(band("f2",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,1)),false,Map.of(),CrossSection.RoadClass.ORDINARY).withLighting(StreetLights.Config.OFF);
        var higher=SpatialRoads.Geometry.of(road(new Point3(0,64,0),new Point3(20,64,0),raised));
        check(SpatialRoads.continuingSlowLane(a,higher,List.of(first,second))==null,"an incompatible receiving-lane height cannot grant a shared plane");
        var changing=new CrossSection("changes_height",1,List.of(band("f2",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,1),
                band(a,CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0)),false,Map.of(),CrossSection.RoadClass.ORDINARY).withLighting(StreetLights.Config.OFF);
        var step=road(new Point3(0,64,0),new Point3(20,64,0),changing);
        var mismatch=SpatialRoads.Geometry.of(new RoadGraph.Segment(step.start(),step.end(),step.edge().withTapers(List.of(inheritedSpan(a,"f2")))));
        check(SpatialRoads.continuingSlowLane(a,higher,List.of(mismatch))==null,"each individual inherited step must be level even when its final receiver matches the host height");
    }
    private static void rejected(List<RoadGraph.Segment> hosts,RoadGraph.Segment obstacle,String message){
        var store=store(hosts);boolean rejected=false;
        try{CyclePassagePlanner.plan(store,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(obstacle)));}
        catch(IllegalArgumentException expected){rejected=expected.getMessage().contains("覆盖道路端点");}
        finally{store.spatial.close();}
        check(rejected,message);
    }
    private static void boundaries(){
        var p=profile();var original=road(new Point3(0,64,0),new Point3(162,64,0),p);
        var parts=RoadJunctions.workSections(original,54,true);
        rejected(List.of(parts.get(0)),obstacle(0),"a real cycle-track endpoint is still protected");
        var extra=new ArrayList<>(p.bands());extra.add(8,band(RampSections.ADDED_PREFIX+"disconnected",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4,0));
        var expanded=new CrossSection(p.id(),p.version(),extra,false,Map.of(),CrossSection.RoadClass.ORDINARY).withLighting(StreetLights.Config.OFF);
        var middle=parts.get(1);var moved=new RoadGraph.Segment(middle.start(),middle.end(),middle.edge().withProfile(expanded));
        rejected(List.of(parts.get(0),moved,parts.get(2)),obstacle(54),"an extra lane with a real cycle-edge jump must not join the two tracks");
        var branch=road(parts.get(0).end(),new RoadGraph.Node(UUID.randomUUID(),new Point3(54,64,50)),p,UUID.randomUUID(),UUID.randomUUID());
        var branched=new ArrayList<>(parts);branched.add(branch);
        rejected(branched,obstacle(54),"a real three-arm junction stops the cycle chain; a lane socket is not that third arm");

        // The compatible suffix must start at x=54 even when its last piece sorts first by UUID.
        var disconnectedBands=new ArrayList<CrossSection.Band>();
        for(var band:p.bands())disconnectedBands.add(band.id().equals("cycle_r")?new CrossSection.Band("separate_cycle",band.kind(),band.direction(),band.width(),band.height(),band.material()):band);
        var disconnected=new CrossSection(p.id(),p.version(),disconnectedBands,false,Map.of(),CrossSection.RoadClass.ORDINARY).withLighting(StreetLights.Config.OFF);
        var heads=new ArrayList<RoadGraph.Segment>();
        for(int i=0;i<3;i++){var part=parts.get(i);heads.add(road(part.start(),part.end(),i==0?disconnected:p,new UUID(0,i==2?1:100+i),original.edge().alignment()));}
        var store=store(heads);
        try{
            var narrow=new CrossSection("cycle_roof",1,List.of(band("roof",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,1,0)),false,Map.of(),CrossSection.RoadClass.RAMP).withLighting(StreetLights.Config.OFF);
            var crossing=road(new Point3(106,64,12),new Point3(110,64,12),narrow);
            var change=CyclePassagePlanner.plan(store,new EditHistory.Change(UUID.randomUUID(),List.of(),List.of(crossing)));
            check(change.after().stream().anyMatch(r->!r.edge().cycleSpans().isEmpty()),"a compatible suffix is fitted from its actual head, independently of UUID ordering");
            apply(store,change);strict(store,change.after());
        }finally{store.spatial.close();}
    }
    public static int run(){
        checks=0;
        for(boolean reverse:new boolean[]{false,true}){
            fixture(reverse,RampOptions.Exit.AUXILIARY,RampOptions.Entry.DIRECT);
            for(var entry:List.of(RampOptions.Entry.MERGE_LANE,RampOptions.Entry.ADD_LANE,RampOptions.Entry.AUXILIARY))fixture(reverse,RampOptions.Exit.DIRECT,entry);
            fixture(reverse,RampOptions.Exit.DROP_LANE,RampOptions.Entry.DIRECT);
            for(double shoulder:new double[]{0,.01}){
                fixture(reverse,RampOptions.Exit.AUXILIARY,RampOptions.Entry.DIRECT,shoulder);
                fixture(reverse,RampOptions.Exit.DROP_LANE,RampOptions.Entry.DIRECT,shoulder);
                for(var entry:List.of(RampOptions.Entry.ADD_LANE,RampOptions.Entry.AUXILIARY))fixture(reverse,RampOptions.Exit.DIRECT,entry,shoulder);
            }
        }
        boundaries();inheritance();System.out.println("Cycle band chain checks: "+checks);return checks;
    }
    public static void main(String[] args){run();}
    private CycleBandChainVerification(){}
}
