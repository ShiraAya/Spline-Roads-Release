package com.sora.splineroads.graph;

import java.awt.geom.*;
import java.util.*;

final class SlipPavingVerification {
    private static final double Y=64;
    private static final UUID OWNER=new UUID(1,914);
    private static final String ASPHALT="splineroads:road/asphalt";
    private static final String BRICKS="minecraft:bricks";
    private static RoadGraph.Node node(double x,double z){return new RoadGraph.Node(UUID.randomUUID(),new Point3(x,Y,z));}
    private static List<RoadGraph.Segment> arms(RoadGraph.Node hub,CrossSection p){
        var roads=new ArrayList<RoadGraph.Segment>();
        for(var d:List.of(new int[]{115,50},new int[]{-115,-50},new int[]{-50,115})){
            var end=node(hub.position().x()+d[0],hub.position().z()+d[1]);var path=RoadCurve.line(hub.position(),end.position());
            roads.add(new RoadGraph.Segment(hub,end,new RoadGraph.Edge(UUID.randomUUID(),OWNER,hub.id(),end.id(),path.out(),path.in(),p,5)));
        }
        return roads;
    }
    private static List<RoadForm.Face> surveyed(List<RoadGraph.Segment> sections){
        var faces=new ArrayList<RoadForm.Face>();
        for(var road:sections){
            var form=road.edge().form();check(form.equals(RoadForm.decode(form.encode())),"Lost material after save/load");
            var o=road.start().position();
            for(var f:form.faces())faces.add(new RoadForm.Face(o.add(f.a()),o.add(f.b()),o.add(f.c()),f.color(),f.layer(),f.solidDepth(),f.material()));
        }return faces;
    }
    private static boolean covers(RoadForm.Face f,Point3 p,double y){
        var d=new RoadEnvelope.Deck(f.a(),f.b(),f.c(),0,0);
        if(Math.abs(d.area())<1e-9)return false;
        return Double.isFinite(d.ray(new Point3(p.x(),y+1,p.z()),new Point3(0,-1,0)))&&Math.abs(d.yAt(p)-y)<.002;
    }
    private static void disjointWalks(List<RoadForm.Face> walks){
        var cells=new HashMap<Long,List<RoadEnvelope.Deck>>();
        for(var f:walks){
            var tile=new RoadEnvelope.Deck(f.a(),f.b(),f.c(),0,0);if(Math.abs(tile.area())<1e-7)continue;
            int x0=(int)Math.floor(Math.min(f.a().x(),Math.min(f.b().x(),f.c().x()))/8);
            int x1=(int)Math.floor(Math.max(f.a().x(),Math.max(f.b().x(),f.c().x()))/8);
            int z0=(int)Math.floor(Math.min(f.a().z(),Math.min(f.b().z(),f.c().z()))/8);
            int z1=(int)Math.floor(Math.max(f.a().z(),Math.max(f.b().z(),f.c().z()))/8);
            var checked=Collections.newSetFromMap(new IdentityHashMap<RoadEnvelope.Deck,Boolean>());
            for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++){
                var bucket=cells.computeIfAbsent(((long)x<<32)^(z&0xffffffffL),k->new ArrayList<>());
                for(var old:bucket)if(checked.add(old)){
                    var patch=RoadEnvelope.overlap(old,tile);
                    if(RoadEnvelope.hasArea(patch)&&patch.stream().allMatch(p->Math.abs(tile.yAt(p)-old.yAt(p))<1e-5))
                        throw new AssertionError("Overlapping coplanar pavements at "+patch.get(0));
                }
                bucket.add(tile);
            }
        }
    }
    private static CrossSection street(boolean tactile,String cycle){
        var p=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("o4_yellow")).findFirst().orElseThrow();
        var bands=new ArrayList<>(p.bands());
        for(boolean start:new boolean[]{true,false}){
            int i=start?0:bands.size();
            bands.add(i,new CrossSection.Band(start?"lc":"rc",CrossSection.Kind.CYCLE,start?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD,4,0,cycle));
            bands.add(start?0:bands.size(),new CrossSection.Band(start?"lw":"rw",CrossSection.Kind.WALK,CrossSection.Flow.NONE,8,.5,BRICKS,CrossSection.Planting.NONE,16,tactile));
        }
        return new CrossSection("custom",1,bands);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void paved(boolean left,boolean tactile,String cycle,int direction){
        var center=node(-624.65,-99.41);var profile=street(tactile,cycle);var input=arms(center,profile);var hub=RoadJunctions.hub(center,input);
        var choices=SlipTurns.choices(hub,input,left);var roads=SlipTurns.plan(hub,input,choices.get(direction),left,OWNER);
        var faces=surveyed(roads);var walks=faces.stream().filter(f->f.layer()==RoadForm.Layer.WALK).toList();
        check(!walks.isEmpty()&&walks.stream().allMatch(f->f.material().equals(BRICKS)),"Walk did not keep its configured block");
        disjointWalks(walks);
        check(faces.stream().noneMatch(f->f.color()==0x536f61),"Legacy plain green cycle overlay");
        check(faces.stream().anyMatch(f->f.layer()==RoadForm.Layer.CYCLE_PAVEMENT&&f.material().equals(cycle))!=cycle.equals(ASPHALT),"Lost the cycle finish");
        check(faces.stream().anyMatch(f->f.color()==TurnSurface.TACTILE)==tactile,"Tactile switch changed");
        for(var approach:input){
            var path=approach.ribbon();var end=path.station(path.length()-.07);
            for(int side:new int[]{-1,1}){
                var at=end.at(side*(profile.width()/2-3));
                check(walks.stream().anyMatch(f->covers(f,at,Y+.5)),"Footway disconnected from original height at "+at+" mirror="+left+" direction="+direction);
            }
        }
        var connector=roads.stream().filter(s->s.edge().form().kind()==RoadForm.Kind.CLASSIC_TURN).findFirst().orElseThrow();
        for(var cut:RoadJunctions.splitAtMeters(connector,connector.ribbon().length()*.45))
            check(cut.edge().form().faces().stream().filter(f->f.layer()==RoadForm.Layer.WALK).allMatch(f->f.material().equals(BRICKS)),"Split lost pavement material");
    }
    private static void outlined(boolean left,int direction){
        var center=node(-624.65,-99.41);
        var section=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("o6_green")).findFirst().orElseThrow();
        var input=arms(center,section);var hub=RoadJunctions.hub(center,input);var choice=SlipTurns.choices(hub,input,left).get(direction);
        var roads=SlipTurns.plan(hub,input,choice,left,OWNER);
        var connector=roads.stream().filter(s->s.edge().form().kind()==RoadForm.Kind.CLASSIC_TURN).findFirst().orElseThrow();
        var corners=new Path2D.Double();
        var sectionOrigin=connector.start().position();
        for(var face:connector.edge().form().faces())if(face.layer()==RoadForm.Layer.DECK){
            // A refuge triangle has the same corner vertex throughout its fan. The
            // channel surface itself is built in separate, two-triangle cross-sections.
            var tri=List.of(sectionOrigin.add(face.a()),sectionOrigin.add(face.b()),sectionOrigin.add(face.c()));
            int shared=0;
            for(var v:List.of(face.a(),face.b(),face.c())){
                long owners=connector.edge().form().faces().stream().filter(f->f.layer()==RoadForm.Layer.DECK&&
                    (f.a().equals(v)||f.b().equals(v)||f.c().equals(v))).limit(9).count();
                if(owners>=9)shared++;
            }
            if(shared!=1)continue;
            corners.moveTo(tri.get(0).x(),tri.get(0).z());corners.lineTo(tri.get(1).x(),tri.get(1).z());
            corners.lineTo(tri.get(2).x(),tri.get(2).z());corners.closePath();
        }
        var area=new Area(corners);
        var white=new Path2D.Double();
        for(var f:surveyed(roads))if(f.layer()==RoadForm.Layer.PAINT&&f.color()==TurnSurface.WHITE){
            var b=f.b();var c=f.c();if(new RoadEnvelope.Deck(f.a(),b,c,0,0).area()<0){b=f.c();c=f.b();}
            white.moveTo(f.a().x(),f.a().z());white.lineTo(b.x(),b.z());white.lineTo(c.x(),c.z());white.closePath();
        }
        var ink=new Area(white);double[] point=new double[6];double startX=0,startZ=0,lastX=0,lastZ=0,length=0;
        for(var path=area.getPathIterator(null);!path.isDone();path.next()){
            int op=path.currentSegment(point);
            if(op==PathIterator.SEG_MOVETO){lastX=startX=point[0];lastZ=startZ=point[1];continue;}
            double x=op==PathIterator.SEG_CLOSE?startX:point[0],z=op==PathIterator.SEG_CLOSE?startZ:point[1];
            double span=Math.hypot(x-lastX,z-lastZ);int count=(int)Math.ceil(span/.2);length+=span;
            for(int i=0;i<count;i++){
                double t=(i+.5)/count,a=lastX+(x-lastX)*t,b=lastZ+(z-lastZ)*t;
                double nx=(z-lastZ)/span*.02,nz=(lastX-x)/span*.02;
                if(area.contains(a+nx,b+nz)==area.contains(a-nx,b-nz))continue; // Discard zero-width boolean seams.
                check(ink.intersects(a-.025,b-.025,.05,.05),"Unpainted refuge perimeter at "+a+","+b+" mirror="+left+" direction="+direction);
            }
            lastX=x;lastZ=z;
        }
        check(length>60,"Fixture did not contain a complete painted island");
    }
    private static void differentEnds(){
        var center=node(30,40);var profile=street(false,ASPHALT);var input=new ArrayList<>(arms(center,profile));
        var rough=RoadJunctions.hub(center,input);var turn=SlipTurns.choices(rough,input,false).get(0);
        for(int i=0;i<input.size();i++){
            var road=input.get(i);boolean exit=road.edge().id().equals(turn.to());double rise=exit?.72:.28;
            var bands=profile.bands().stream().map(b->b.kind()!=CrossSection.Kind.WALK?b:new CrossSection.Band(b.id(),b.kind(),b.direction(),b.width(),rise,exit?"minecraft:quartz_block":BRICKS,CrossSection.Planting.NONE,16,exit)).toList();
            var end=road.end().moved(road.end().position().add(new Point3(0,exit?.08:-.08,0)));
            var curve=RoadCurve.line(center.position(),end.position());
            input.set(i,new RoadGraph.Segment(center,end,new RoadGraph.Edge(road.edge().id(),OWNER,center.id(),end.id(),curve.out(),curve.in(),new CrossSection("custom",1,bands),5)));
        }
        var hub=RoadJunctions.hub(center,input);var built=SlipTurns.plan(hub,input,turn,false,OWNER);
        var connector=built.stream().filter(s->s.edge().form().kind()==RoadForm.Kind.CLASSIC_TURN).findFirst().orElseThrow();
        var path=connector.ribbon();
        var surface=surveyed(built);
        var walks=surface.stream().filter(f->f.layer()==RoadForm.Layer.WALK).toList();
        var tactile=surface.stream().filter(f->f.color()==TurnSurface.TACTILE).toList();
        double worstError=0;
        for(double t:new double[]{.22,.33,.46,.54,.67,.78}){
            var row=path.station(t*path.length());
            var p=TurnGeometry.offset(row,row.at(2.5),6.5,0);
            double h=.28+(.72-.28)*t*t*(3-2*t);
            var hit=walks.stream().filter(f->covers(f,p,new RoadEnvelope.Deck(f.a(),f.b(),f.c(),0,0).yAt(p))).toList();
            check(!hit.isEmpty(),"Missing sloped footway at "+t);
            var f=hit.get(0);double actual=new RoadEnvelope.Deck(f.a(),f.b(),f.c(),0,0).yAt(p);
            worstError=Math.max(worstError,Math.abs(actual-(row.center().y()+h)));
            check(Math.abs(actual-(row.center().y()+h))<.012,"Footway jumped heights at "+t+" y="+actual+" expected="+(row.center().y()+h));
            check(f.material().equals(t<.5?BRICKS:"minecraft:quartz_block"),"Lost end finish at "+t);
            if(t==.22||t==.78){
                var at=TurnGeometry.offset(row,row.at(2.5),4.5+8-.8,0);
                boolean enabled=tactile.stream().anyMatch(q->covers(q,at,new RoadEnvelope.Deck(q.a(),q.b(),q.c(),0,0).yAt(at)));
                check(enabled==(t>.5),"Wrong endpoint tactile setting at "+t);
            }
        }
        System.out.printf(Locale.ROOT,"Graded bypass six-point maximum vertical error %.5f m%n",worstError);
    }
    private static void cycleLanding(){
        var center=node(9,-7);var p=street(false,ASPHALT);
        var input=arms(center,new CrossSection("cycle_no_walk",1,p.bands().stream().filter(b->b.kind()!=CrossSection.Kind.WALK).toList()));
        var hub=RoadJunctions.hub(center,input);var faces=surveyed(SlipTurns.plan(hub,input,SlipTurns.choices(hub,input,false).get(0),false,OWNER));
        check(faces.stream().anyMatch(f->f.layer()==RoadForm.Layer.WALK&&f.material().equals("minecraft:stone_bricks")),"Lost cycle-only refuge");
        check(faces.stream().noneMatch(f->f.color()==TurnSurface.TACTILE),"Cycle-only refuge acquired a tactile route");
    }
    private static void dividerMaterials(){
        var center=node(5,-9);
        var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("o6_green_walk")).findFirst().orElseThrow();
        var roads=arms(center,profile);var hub=RoadJunctions.hub(center,roads);
        var faces=surveyed(SlipTurns.plan(hub,roads,SlipTurns.choices(hub,roads,false).get(0),false,OWNER));
        var decks=faces.stream().filter(f->f.layer()==RoadForm.Layer.DECK).map(RoadForm.Face::material).collect(java.util.stream.Collectors.toSet());
        check(decks.equals(Set.of(ASPHALT,"minecraft:grass_block")),"Lost asphalt or planting bed finish: "+decks);
        for(var surface:List.of(RoadFixtures.Surface.LEAVES,RoadFixtures.Surface.SOIL,RoadFixtures.Surface.CONCRETE)){
            var parts=faces.stream().filter(f->f.material().equals(surface.formMaterial)).toList();
            check(!parts.isEmpty()&&parts.size()%2==0,"Missing paired faces for "+surface);
            boolean vertical=false;
            for(int i=0;i<parts.size();i+=2){
                var f=parts.get(i);var g=parts.get(i+1);
                check(f.a().equals(g.a())&&f.c().equals(g.b())&&f.color()==g.color(),"Lost native fixture UV frame for "+surface);
                if(Math.abs(f.a().y()-f.c().y())>.1)vertical=true;
            }
            check(vertical,"Missing textured sides for "+surface);
        }
    }
    private static void crossings(boolean left){
        var hubNode=node(40,60);
        var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("o6_green_walk")).findFirst().orElseThrow();
        var approaches=new ArrayList<RoadGraph.Segment>();
        for(var direction:List.of(new int[]{120,12},new int[]{-26,120},new int[]{-120,-12},new int[]{26,-120})){
            double dx=direction[0],dz=direction[1];
            var end=new RoadGraph.Node(UUID.randomUUID(),hubNode.position().add(new Point3(dx,.018*dx-.012*dz,dz)));
            var curve=RoadCurve.line(hubNode.position(),end.position());
            approaches.add(new RoadGraph.Segment(hubNode,end,new RoadGraph.Edge(UUID.randomUUID(),OWNER,hubNode.id(),end.id(),curve.out(),curve.in(),profile,5)));
        }
        var hub=RoadJunctions.hub(hubNode,approaches);
        var choice=SlipTurns.choices(hub,approaches,left).get(0);
        var shortRoad=approaches.stream().filter(r->!Set.of(choice.from(),choice.to()).contains(r.edge().id())).findFirst().orElseThrow();
        double end=JunctionMarkings.crossingEnd(shortRoad,true,hub.cuts().get(shortRoad.edge().id()));
        var split=RoadJunctions.splitAtMeters(shortRoad,end-2.4);int index=approaches.indexOf(shortRoad);approaches.set(index,split.get(0));
        hub=RoadJunctions.hub(hubNode,approaches);
        var all=new ArrayList<>(approaches);all.add(split.get(1));
        var saved=SlipTurns.plan(hub,approaches,choice,left,OWNER,
                id->all.stream().filter(r->r.start().id().equals(id)||r.end().id().equals(id)).toList(),new HashMap<>());
        var center=saved.stream().flatMap(r->java.util.stream.Stream.of(r.start(),r.end())).filter(n->n.id().equals(hubNode.id())).findFirst().orElseThrow();
        var rebuilt=ClassicTurnPaint.rebuild(center,saved,SlipTurns.flatTerrain());
        for(var roads:List.of(saved,rebuilt)){
            var turn=roads.stream().filter(r->r.edge().form().kind()==RoadForm.Kind.CLASSIC_TURN).findFirst().orElseThrow();
            var path=turn.ribbon();double mid=path.length()/2;
            var faces=surveyed(List.of(turn));var ink=faces.stream().filter(f->f.layer()==RoadForm.Layer.PAINT).toList();
            var walks=faces.stream().filter(f->f.layer()==RoadForm.Layer.WALK).toList();
            int side=left?-1:1;
            for(double at:new double[]{mid-1.8,mid,mid+1.8}){
                var row=path.station(at);double width=path.station(mid).widthScale();
                for(double across:new double[]{-1.4,0,1.4}){
                    var stripe=row.at(across/width);var gap=row.at((across+.55)/width);
                    check(ink.stream().anyMatch(f->covers(f,stripe,stripe.y())),"Bypass zebra stripe missing along driving direction at "+at);
                    check(ink.stream().noneMatch(f->covers(f,gap,gap.y())),"Bypass zebra fills pedestrian gap at "+at);
                }
                for(int edge:new int[]{-1,1}){
                    for(double inset:new double[]{0,.08,.15,.22}){
                        var gap=TurnGeometry.offset(row,row.at(edge*2.5),-edge*inset,0);
                        check(ink.stream().noneMatch(f->covers(f,gap,gap.y())),"Unbroken lane-edge stripe across bypass pedestrian landing");
                    }
                }
                var outer=TurnGeometry.offset(row,row.at(side*2.5),side*1.1,0);
                var island=TurnGeometry.offset(row,row.at(-side*2.5),-side*.18,0);
                for(var p:List.of(outer,island))check(walks.stream().anyMatch(f->covers(f,p,p.y())),"Raised curb at bypass crossing "+p+" mirror="+left);
            }
            var arm=RoadJunctions.Arm.at(shortRoad,hubNode);
            var host=surveyed(roads.stream().filter(r->split.stream().anyMatch(piece->piece.edge().id().equals(r.edge().id()))).toList());
            for(double at=end-3.8;at<end;at+=.4){
                var row=arm.portal(at);int bands=0;boolean previous=false;
                for(double x=-8;x<=8;x+=.1){
                    var p=row.at(x);boolean hit=host.stream().anyMatch(f->f.layer()==RoadForm.Layer.PAINT&&covers(f,p,p.y()));
                    if(hit&&!previous)bands++;previous=hit;
                }
                check(bands>=10,"Short approach lost zebra at work-section seam "+at);
            }
            var islandTops=walks.stream().filter(f->{
                var c=f.a().add(f.b()).add(f.c()).mul(1.0/3);var at=path.station(Gantries.project(path,c));
                return (c.x()-at.center().x())*at.rightX()*side+(c.z()-at.center().z())*at.rightZ()*side<0;
            }).map(f->new RoadEnvelope.Deck(f.a(),f.b(),f.c(),0,0)).toList();
            for(var f:surveyed(roads))if(f.layer()==RoadForm.Layer.PAINT){
                var tile=new RoadEnvelope.Deck(f.a(),f.b(),f.c(),0,0);
                check(islandTops.stream().noneMatch(island->RoadEnvelope.hasArea(RoadEnvelope.overlap(tile,island))),"Lane or crossing paint extends under an island");
            }
        }
        // With no continuation there is room for neither a crossing nor its opening.
        var marked=split.get(0);
        var line=RoadPaint.lines(profile).stream().filter(l->Math.abs(l.x())>2&&Math.abs(l.x())<8).findFirst().orElseThrow();
        var look=profile.withMarkings(Map.of(line.key(),new RoadPaint.Style(RoadPaint.Pattern.WHITE,.16)));
        approaches.set(index,new RoadGraph.Segment(marked.start(),marked.end(),marked.edge().withProfile(look)));
        var shortGroup=SlipTurns.plan(RoadJunctions.hub(hubNode,approaches),approaches,choice,left,OWNER);
        var shortFaces=surveyed(shortGroup.stream().filter(r->r.edge().id().equals(marked.edge().id())).toList());
        var row=marked.ribbon().station(end-3);
        var walk=row.at(profile.width()/2-1);var white=row.at(line.x());
        check(shortFaces.stream().anyMatch(f->f.layer()==RoadForm.Layer.WALK&&covers(f,walk,walk.y()+.5)),"Partial crossing flattened short sidewalk");
        check(shortFaces.stream().anyMatch(f->f.layer()==RoadForm.Layer.PAINT&&covers(f,white,white.y())),"Partial crossing removed lane divider");
        var farSplit=RoadJunctions.splitAtMeters(shortRoad,40);
        for(boolean crossing:new boolean[]{true,false}){
            var mount=new TrafficSignals.Mount(0,50,crossing,Set.of());
            var config=new TrafficSignals(true,20,3,1,0,Map.of(farSplit.get(0).edge().startPort(),mount));
            var moved=new RoadGraph.Node(hubNode.id(),hubNode.position(),Map.of(),null,config,false,false,null);
            var incident=new ArrayList<RoadGraph.Segment>();
            for(int i=0;i<approaches.size();i++){
                var r=i==index?farSplit.get(0):approaches.get(i);
                incident.add(new RoadGraph.Segment(moved,r.end(),r.edge()));
            }
            var connected=new ArrayList<>(incident);connected.add(farSplit.get(1));
            var group=SlipTurns.plan(RoadJunctions.hub(moved,incident),incident,choice,left,OWNER,
                    id->connected.stream().filter(r->r.start().id().equals(id)||r.end().id().equals(id)).toList(),new HashMap<>());
            var far=group.stream().filter(r->r.edge().id().equals(farSplit.get(1).edge().id())).toList();
            check(!far.isEmpty(),"Moved stop or crossing did not follow the approach past 40 m");
            {
                var farInk=surveyed(far).stream().filter(f->f.layer()==RoadForm.Layer.PAINT).toList();
                var station=shortRoad.ribbon().station(53);
                int painted=0;for(double x=-8;x<8;x+=.1){
                    var q=station.at(x);if(farInk.stream().anyMatch(f->covers(f,q,q.y())))painted++;
                }
                check((painted>60)==crossing,"Moved crossing lost stripes or ignored its disabled switch on the next section");
            }
        }
    }
    private static void separatedCycleCrossing(boolean left){
        var profile=street(false,"minecraft:blue_concrete");
        var bands=new ArrayList<CrossSection.Band>();
        for(var b:profile.bands()){
            var divider=StandardSections.band(b.id()+"_bed",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,1.5);
            if(b.kind()==CrossSection.Kind.CYCLE&&b.direction()==CrossSection.Flow.FORWARD)bands.add(divider);
            bands.add(b);
            if(b.kind()==CrossSection.Kind.CYCLE&&b.direction()==CrossSection.Flow.REVERSE)bands.add(divider);
        }
        var center=node(-37,201);var input=arms(center,new CrossSection("cycle_beds",1,bands));
        var hub=RoadJunctions.hub(center,input);var choice=SlipTurns.choices(hub,input,left).get(0);
        var built=SlipTurns.plan(hub,input,choice,left,OWNER);
        var turn=built.stream().filter(s->s.edge().form().kind()==RoadForm.Kind.CLASSIC_TURN).findFirst().orElseThrow();
        var faces=surveyed(List.of(turn));var ribbon=turn.ribbon();int side=left?-1:1;
        var actual=RoadJunctions.turningHub(built.stream().filter(r->r.start().id().equals(center.id())).findFirst().orElseThrow().start(),
                built.stream().filter(r->r.start().id().equals(center.id())||r.end().id().equals(center.id())).toList());
        var links=actual.cuts().keySet().stream().map(id->built.stream().filter(r->r.edge().id().equals(id)).findFirst().orElseThrow())
                .map(r->RoadJunctions.Arm.at(r,actual.node())).toList();
        var deck=built.stream().flatMap(r->r.edge().form().decks(r.start().position(),5).stream()).toList();
        for(var arm:links){
            double station=actual.cuts().get(arm.segment().edge().id())+.3;
            var fit=TrafficSignals.fitMount(arm,station,new TrafficSignals.Mount(0,station),actual,links,deck,new ArrayList<>(),null).installation();
            check(Math.abs(fit.head().x()-fit.foot().x())<1e-7,"Mast sweeps diagonally across the junction");
            check(Math.abs(fit.head().z()-fit.foot().z())>1,"Signal head collapsed onto its mast "+fit+" arm="+arm.x()+","+arm.z()+" mirror="+left);
        }
        for(double delta:new double[]{-1.6,0,1.6}){
            var row=ribbon.station(ribbon.length()/2+delta);var outer=row.at(side*2.5);
            var opening=TurnGeometry.offset(row,outer,side*(.5+.75),0);
            check(faces.stream().anyMatch(f->f.layer()==RoadForm.Layer.DECK&&f.material().equals(ASPHALT)&&covers(f,opening,Y)),"No asphalt through the hedge opening");
            check(faces.stream().noneMatch(f->f.material().equals("minecraft:grass_block")&&covers(f,opening,Y)),"Grass in hedge opening");
            double scale=ribbon.station(ribbon.length()/2).widthScale(),half=2.5*scale;
            double firstCenter=-((int)Math.floor(2*half/1.4)-1)*.7;
            boolean paintedDivider=false;
            for(double u=firstCenter;u<half+6-.2;u+=1.4){
                for(double offset:new double[]{-.26,0,.26,.7}){
                    double at=u+offset;if(at>=half+6-.2)continue;
                    var point=at<=half?row.at(side*at/scale):TurnGeometry.offset(row,outer,side*(at-half),0);
                    boolean white=faces.stream().anyMatch(f->f.layer()==RoadForm.Layer.PAINT&&covers(f,point,Y));
                    check(white==(offset<.35),"Uneven zebra at lateral "+at+" longitudinal "+delta+" mirror="+left);
                    if(white&&at>half+.5&&at<half+2)paintedDivider=true;
                }
            }
            check(paintedDivider,"No zebra stripe through the paved separator");

        }
    }
    private static void dividerSeamAndPaintGap(){
        var center=node(0,0);var p=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("o6_green_walk")).findFirst().orElseThrow();
        var road=arms(center,p).get(0);var path=road.ribbon();var clipped=path.trim(12,28);
        var bed=p.bands().stream().filter(b->b.kind()==CrossSection.Kind.PLANTING).findFirst().orElseThrow();
        for(boolean joined:new boolean[]{true,false}){
            var parts=new ArrayList<RoadFixtures.Part>();Streetscape.junctionDivider(parts,bed,clipped,joined,joined);
            for(double station:new double[]{12.02,27.98}){
                var point=path.station(station).center();
                check(parts.stream().filter(v->v.surface()==RoadFixtures.Surface.LEAVES).anyMatch(v->{
                    var top=v.top();
                    return new RoadEnvelope.Deck(top.get(0),top.get(1),top.get(2),0,0).containsXZ(point)||
                            new RoadEnvelope.Deck(top.get(0),top.get(2),top.get(3),0,0).containsXZ(point);
                })==joined,"Incorrect hedge termination on a clipped section at "+station);
            }
        }
        var regular=RoadPaint.strips(road,path,path);
        check(regular.stream().anyMatch(v->v.a().length()<4),"Missing control strip on continuation");
        var gap=path.withCrossingRange(p,-2,4,x->true);
        check(RoadPaint.strips(road,path,gap).stream().allMatch(v->v.a().length()>=4),"Ordinary lane line projects through crossing on the next section");
    }
    private static void restoreRules(){
        var node=node(100,200);var input=arms(node,street(false,ASPHALT));var hub=RoadJunctions.hub(node,input);
        var choice=SlipTurns.choices(hub,input,false).get(0);
        var from=input.stream().filter(s->s.edge().id().equals(choice.from())).findFirst().orElseThrow().edge().startPort();
        var to=input.stream().filter(s->s.edge().id().equals(choice.to())).findFirst().orElseThrow().edge().startPort();
        var overridden=hub.options().stream().map(v->v.key()).filter(k->k.from().equals(from)&&k.to().equals(to)).limit(2).toList();
        var unrelated=hub.options().stream().map(v->v.key()).filter(k->!k.from().equals(from)&&!k.to().equals(to)).findFirst().orElseThrow();
        var rules=new HashMap<RoadGraph.TurnKey,Boolean>();rules.put(unrelated,false);
        check(overridden.size()==2,"Fixture needs two independently configured turns");rules.put(overridden.get(0),false);rules.put(overridden.get(1),true);
        var center=new RoadGraph.Node(node.id(),node.position(),rules,null);
        input=input.stream().map(s->new RoadGraph.Segment(center,s.end(),s.edge())).toList();
        var built=SlipTurns.plan(RoadJunctions.hub(center,input),input,choice,false,OWNER);
        var baked=built.stream().filter(s->s.start().id().equals(center.id())).findFirst().orElseThrow().start();
        var saved=built.stream().map(s->new RoadGraph.Segment(s.start(),s.end(),s.edge().withForm(RoadForm.decode(s.edge().form().encode())))).toList();
        var ordinary=ClassicTurnPaint.restore(baked,saved);
        check(ordinary.stream().allMatch(s->s.edge().form()==null)&&ordinary.size()==saved.size()-1,"Bypass did not detach cleanly");
        check(ordinary.stream().filter(s->s.start().id().equals(center.id())).allMatch(s->s.start().rules().equals(rules)),"Restoring an ordinary junction changed lane permissions");
    }
    static void run(){
        for(boolean left:new boolean[]{false,true})for(int direction:new int[]{0,1}){
            paved(left,direction==1,direction==0?ASPHALT:"minecraft:blue_concrete",direction);
            outlined(left,direction);
        }
        crossings(false);crossings(true);
        differentEnds();
        cycleLanding();dividerMaterials();separatedCycleCrossing(false);separatedCycleCrossing(true);dividerSeamAndPaintGap();restoreRules();
    }
    public static void main(String[] args){run();System.out.println("SlipPavingVerification passed: 8 directional layouts, 24 original-height seams, 4 complete perimeters at 20 cm, 6 mixed-height/material samples on grade and a cycle-only refuge");}
}
