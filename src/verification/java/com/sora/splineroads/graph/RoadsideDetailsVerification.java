package com.sora.splineroads.graph;

import java.util.*;

/** Complete road symbols, exposed guardrail ends and supported bridge lamps. */
public final class RoadsideDetailsVerification {
    private static int checks;
    private static final UUID OWNER=new UUID(5,1208);
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private static CrossSection profile(String id){return StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals(id)).findFirst().orElseThrow();}
    private static RoadGraph.Segment road(CrossSection profile,RoadGraph.Structure structure,double length,double rise){
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,64,0));var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(length,64+rise,0));var curve=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),OWNER,a.id(),b.id(),curve.out(),curve.in(),profile,5,structure));
    }
    private static List<RoadFixtures.Part> structure(RoadGraph.Segment road){var out=new ArrayList<RoadFixtures.Part>();BridgeDesign.structure(out,road,road.ribbon());return out;}
    private static boolean blocked(StreetLights.Site site,List<RoadFixtures.Part> parts){
        var obstacles=parts.stream().flatMap(p->p.collision().stream()).toList();
        return site.parts().stream().flatMap(p->p.collision().stream()).anyMatch(a->obstacles.stream().anyMatch(b->RoadEnvelope.check(a,b)!=null));
    }
    private static void bridgeLamps(){
        for(var type:List.of(BridgeDesign.Type.CABLE,BridgeDesign.Type.SUSPENSION,BridgeDesign.Type.ARCH,BridgeDesign.Type.EMPTY)){
            var design=new BridgeDesign.Settings(type,type.span,0,0);
            var road=road(profile("o4_rail").withBridge(design),RoadGraph.Structure.ELEVATED,240,0);
            var deck=structure(road);var lamps=StreetLights.candidates(road,1,1);
            check(lamps.size()>=12,"ordinary bridge lost its configured lamp candidates: "+type);
            check(lamps.stream().allMatch(l->!l.bracket()&&StreetLights.bridgeDeckSeat(road,road.ribbon(),l)),"wide bridge ledge did not own the complete lamp base: "+type);
            check(lamps.stream().filter(l->!blocked(l,deck)).count()>=lamps.size()-4,"bridge fittings rejected the entire lamp row: "+type);
            check(lamps.stream().anyMatch(l->blocked(new StreetLights.Site(l.foot(),l.inward(),l.style(),true),deck)),"fixture failed to reproduce the former bracket/ledge collision: "+type);
            var highway=road(profile("h4_rail").withBridge(design),RoadGraph.Structure.ELEVATED,240,0);
            check(StreetLights.candidates(highway,1,1).isEmpty(),"bridge correction enabled highway lamps by default");
        }
        var narrow=road(profile("o4_rail").withBridge(new BridgeDesign.Settings(BridgeDesign.Type.VIADUCT,64,0,0)),RoadGraph.Structure.ELEVATED,120,0);
        check(StreetLights.candidates(narrow,1,1).stream().allMatch(l->!l.bracket()&&StreetLights.bridgeDeckSeat(narrow,narrow.ribbon(),l)),"continuous-beam ledge does not bear its complete lamp bases");
    }
    private static void gradedBridgeLamps(){
        for(var type:List.of(BridgeDesign.Type.SUSPENSION,BridgeDesign.Type.CABLE,BridgeDesign.Type.VIADUCT))for(double angle:new double[]{0,.72}){
            var design=new BridgeDesign.Settings(type,type.span,12,0);
            var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(1811,88.05,695));
            var b=new RoadGraph.Node(UUID.randomUUID(),a.position().add(new Point3(120*Math.cos(angle),0,120*Math.sin(angle))));
            var c=RoadCurve.line(a.position(),b.position());
            var source=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),OWNER,a.id(),b.id(),c.out(),c.in(),profile("o4_rail").withBridge(design),5,RoadGraph.Structure.ELEVATED));
            var work=new ArrayList<RoadGraph.Segment>();
            for(var part:BridgeDesign.prepare(List.of(source)))work.addAll(RoadJunctions.splitAtMeters(part,
                    java.util.stream.DoubleStream.iterate(32,d->d<part.ribbon().length()-1,d->d+32).toArray()));
            var installed=new ArrayList<RoadGraph.Segment>();
            for(var part:work){var lamps=StreetLights.candidates(part,1,1);installed.add(new RoadGraph.Segment(part.start(),part.end(),part.edge().withStreetLights(lamps)));}
            var structure=new ArrayList<RoadFixtures.Part>();for(var part:installed)structure.addAll(structure(part));
            int lamps=0,raised=0;
            for(var part:installed)for(var lamp:part.edge().streetLights()){
                lamps++;check(!blocked(lamp,structure),"graded bridge lamp intersects its own ledge or mounting pad: "+type+" angle="+angle);
                var footing=BridgeDesign.lampFooting(part,part.ribbon(),lamp.foot());
                check(footing!=null&&Math.abs(footing.high()-lamp.foot().y())<1e-7,"bridge lamp base has incomplete physical bearing");
                if(footing.high()-footing.low()>.001)raised++;
            }
            check(lamps>=8&&raised>=4,"slope bridge fixture did not cover enough lamp feet on rising/falling work sections");
        }
    }
    private static void bridgeBearings(){
        for(var type:List.of(BridgeDesign.Type.CABLE,BridgeDesign.Type.SUSPENSION))for(double rise:new double[]{24,-24}){
            var full=road(profile("o4_rail").withBridge(new BridgeDesign.Settings(type,192,0,0)),RoadGraph.Structure.ELEVATED,180,rise);
            var prepared=BridgeDesign.prepare(List.of(full));var source=prepared.get(0);
            var deck=RoadEnvelope.decks(source.ribbon(),source.edge().profile(),0);
            var complete=structure(source).stream().filter(p->Math.abs(p.height()-1.2)<1e-7&&p.width()>=2.4&&p.a().distance(p.b())>source.edge().profile().width()).toList();
            check(complete.size()==2,"expected two full-width lower tower ties");
            for(var beam:complete)check(beam.collision().stream().noneMatch(a->deck.stream().anyMatch(b->RoadEnvelope.check(a,b)!=null)),"lower tower tie intrudes into a graded bridge deck: "+type+" rise="+rise);
            // Cut exactly at a tower: its support footprint straddles two work sections.
            double cut=source.ribbon().length()*.2+3.6;
            var pieces=RoadJunctions.splitAtMeters(source,cut);
            for(var part:pieces)for(var beam:structure(part))if(Math.abs(beam.height()-1.2)<1e-7&&beam.width()>=2.4&&beam.a().distance(beam.b())>source.edge().profile().width())
                check(beam.collision().stream().noneMatch(a->deck.stream().anyMatch(b->RoadEnvelope.check(a,b)!=null)),"construction seam fitted only half of the bearing footprint");
        }
    }
    private static void railEnds(){
        var original=road(profile("o4_rail"),RoadGraph.Structure.AUTO,80,0);
        var layout=new BridgePiers.Layout(true,List.of(),List.of(new BridgePiers.Span(30.35,62.25,true,true)));
        var road=new RoadGraph.Segment(original.start(),original.end(),original.edge().withSupports(layout));
        var parts=Streetscape.parts(road,road.ribbon(),List.of());
        for(double at:new double[]{30.35,62.25})check(parts.stream().anyMatch(p->p.a().distance(p.b())<1e-8&&Math.abs(p.a().x()-at)<1e-6&&Math.abs(p.a().z())<.01&&p.height()>=1.17-1e-7),"central rail transition leaves two bare horizontal beam ends at "+at);
        check(parts.stream().filter(p->p.a().distance(p.b())<1e-8&&Math.abs(p.a().x()-30.35)<1e-6&&Math.abs(p.a().z())<.01).count()==1,"rail transition created overlapping terminal posts");
    }
    private static Map<String,Double> symbols(List<RoadPaint.Strip> strips){
        var out=new HashMap<String,Double>();for(var s:strips)if(!s.symbol().isEmpty())out.merge(RoadPaint.material(s),RoadPaint.area(s),Double::sum);return out;
    }
    private static Map<String,Double> symbols(JunctionFaces faces){
        var out=new HashMap<String,Double>();for(var q:faces.quads())if(q.layer()==JunctionFaces.Layer.PAINT&&RoadPaint.symbolMaterial(q.material()))out.merge(q.material(),RoadPaint.area(q.a(),q.b(),q.c())+RoadPaint.area(q.a(),q.c(),q.d()),Double::sum);return out;
    }
    private static List<RoadEnvelope.Deck> mask(double x0,double x1,double z0,double z1){
        var a=new Point3(x0,64,z0);var b=new Point3(x1,64,z0);var c=new Point3(x1,64,z1);var d=new Point3(x0,64,z1);
        return List.of(new RoadEnvelope.Deck(a,b,c,0,0),new RoadEnvelope.Deck(a,c,d,0,0));
    }
    private static void wholeSymbols(){
        for(boolean reverse:new boolean[]{false,true}){
            var road=road(profile("o2_one"),RoadGraph.Structure.GROUND,100,0);if(reverse)road=TrafficDirections.reverse(road);
            var path=road.ribbon();var paint=RoadPaint.directionArrows(road,path,List.of());var full=symbols(paint);
            check(full.size()==4,"expected two full arrow stations in two lanes");
            var q=new JunctionFaces(path,road.edge().profile(),paint,Map.of(),List.of());var raw=new ArrayList<RoadForm.Face>();
            for(var f:q.quads())if(f.layer()==JunctionFaces.Layer.PAINT){
                raw.add(new RoadForm.Face(f.a().sub(road.start().position()),f.b().sub(road.start().position()),f.c().sub(road.start().position()),f.color(),RoadForm.Layer.PAINT,0,f.material()));
                raw.add(new RoadForm.Face(f.a().sub(road.start().position()),f.c().sub(road.start().position()),f.d().sub(road.start().position()),f.color(),RoadForm.Layer.PAINT,0,f.material()));
            }
            var origin=road.start().position();double savedWidth=road.edge().profile().width();
            var rows=path.stations().stream().map(r->new RoadForm.Row(r.center().sub(origin),r.rightX(),r.rightZ(),savedWidth)).toList();
            var form=new RoadForm(UUID.randomUUID(),RoadForm.Kind.ACCESS_HOST,rows,raw);
            check(RoadForm.decode(form.encode()).equals(form),"complete glyph identities did not survive saving a native surface");
            var formed=new RoadGraph.Segment(road.start(),road.end(),road.edge().withForm(form));
            var cutsOfForm=RoadJunctions.splitAtMeters(formed,16);
            var savedKeys=cutsOfForm.stream().flatMap(p->p.edge().form().faces().stream()).filter(RoadPaint::directionArrow).map(RoadForm.Face::material).collect(java.util.stream.Collectors.toSet());
            check(savedKeys.size()==2,"splitting a saved native form left half an arrow in each child");
            var split=RoadJunctions.splitAtMeters(road,16);
            var remaining=split.stream().flatMap(p->RoadPaint.directionArrows(p,p.ribbon(),List.of()).stream()).toList();
            check(symbols(remaining).size()==2,"a cut through the arrow retained a headless shaft");
            for(var entry:symbols(remaining).entrySet())check(Math.abs(entry.getValue()-full.get(entry.getKey()))<1e-8,"a construction seam emitted a partial glyph");
            // Clip only 6 cm of an arrowhead, not its centre or shaft.
            double head=16+(reverse?-1:1)*2.15;
            var cuts=mask(head-.03,head+.03,-2.32,-1.68);
            var clipped=new JunctionFaces(path,road.edge().profile(),paint,Map.of(),List.of(),cuts);var actual=symbols(clipped);
            check(actual.size()==3,"a tiny arrowhead clip must suppress the entire affected glyph");
            for(var entry:actual.entrySet())check(Math.abs(entry.getValue()-full.get(entry.getKey()))<1e-8,"gore clipping retained a broken glyph");
        }
        var bands=new ArrayList<>(profile("o1_one").bands());
        for(int i=0;i<bands.size();i++)if(bands.get(i).kind()==CrossSection.Kind.MOTOR){var b=bands.get(i);bands.set(i,new CrossSection.Band(b.id(),CrossSection.Kind.BUS,b.direction(),b.width(),b.height(),b.material()));}
        var bus=road(new CrossSection("bus_symbol",1,bands),RoadGraph.Structure.GROUND,100,0);var path=bus.ribbon();
        var paint=RoadPaint.strips(bus,path,path);var full=symbols(paint);check(full.size()==1,"bus pictogram does not have one complete symbol identity");
        var clipped=new JunctionFaces(path,bus.edge().profile(),paint,Map.of(),List.of(),mask(15.2,15.3,-1.0,1.0));
        check(symbols(clipped).isEmpty(),"bus marking was chopped into disconnected pixels");
    }
    private static RoadGraph.Segment curve(CrossSection profile,RoadGraph.Structure structure,double radius){
        double handle=radius*4*Math.tan(Math.PI/8)/3;
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,64,0));var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(radius,64,radius));
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),OWNER,a.id(),b.id(),new Point3(handle,64,0),new Point3(radius,64,radius-handle),profile,5,structure));
    }
    private static java.awt.geom.Area footprint(RoadPaint.Strip s){
        var p=new java.awt.geom.Path2D.Double();var a=s.a().at(s.left());p.moveTo(a.x(),a.z());
        for(var v:List.of(s.a().at(s.right()),s.b().at(s.right()),s.b().at(s.left())))p.lineTo(v.x(),v.z());
        p.closePath();return new java.awt.geom.Area(p);
    }
    private static double projectedArea(java.awt.geom.Area area){
        double sum=0,x=0,z=0,startX=0,startZ=0;var point=new double[6];
        for(var path=area.getPathIterator(null);!path.isDone();path.next()){
            int type=path.currentSegment(point);
            if(type==java.awt.geom.PathIterator.SEG_MOVETO){startX=x=point[0];startZ=z=point[1];continue;}
            double xx=type==java.awt.geom.PathIterator.SEG_CLOSE?startX:point[0],zz=type==java.awt.geom.PathIterator.SEG_CLOSE?startZ:point[1];
            sum+=x*zz-xx*z;x=xx;z=zz;
        }
        return Math.abs(sum)*.5;
    }
    private static void yellowPriority(){
        var base=CrossSection.TWO_LANE;
        var key=RoadPaint.lines(base).stream().filter(l->l.standard().pattern().yellow).findFirst().orElseThrow().key();
        for(var pattern:List.of(RoadPaint.Pattern.DOUBLE_YELLOW,RoadPaint.Pattern.YELLOW_SD,RoadPaint.Pattern.DOUBLE_WHITE,RoadPaint.Pattern.NONE)){
            for(double width:new double[]{.1,.22}){
                var profile=new CrossSection(base.id(),base.version(),base.bands(),false,Map.of(key,new RoadPaint.Style(pattern,width)));
                var road=curve(profile,RoadGraph.Structure.ELEVATED,24);var path=road.ribbon();var strips=RoadPaint.strips(road,path,path);
                var raw=new java.awt.geom.Area();var yellow=new java.awt.geom.Area();var visible=new java.awt.geom.Area();
                var keys=new HashSet<String>();var retained=new HashSet<String>();
                for(var s:CurveGuidance.paint(road,path)){raw.add(footprint(s));keys.add(s.symbol());}
                for(var s:strips){
                    if(s.centralDivider()&&s.color()==0xffcc40)yellow.add(footprint(s));
                    if(s.symbol().startsWith("curve")){visible.add(footprint(s));retained.add(s.symbol());}
                }
                check(!keys.isEmpty()&&keys.equals(retained),"centre paint deleted a complete curve glyph");
                var overlap=new java.awt.geom.Area(raw);overlap.intersect(yellow);
                check(pattern.yellow?projectedArea(overlap)>.1:overlap.isEmpty(),"missing real overlap or cut a non-yellow line");
                raw.subtract(yellow);raw.exclusiveOr(visible);
                check(projectedArea(raw)<1e-6,"white remainder differs from original minus actual yellow strokes: "+pattern+" "+width+" "+projectedArea(raw));
            }
        }
        var a=new Point3(0,0,0);var b=new Point3(1,0,0);var c=new Point3(0,0,1);
        var glyph=new RoadForm.Face(a,b,c,RoadPaint.WHITE_COLOR,RoadForm.Layer.PAINT,0,RoadPaint.SYMBOL_MATERIAL+"curve1_lane_0");
        var center=new RoadForm.Face(a,b,new Point3(0,0,.5),0xffcc40,RoadForm.Layer.PAINT,0,RoadPaint.CENTRAL_DIVIDER_MATERIAL);
        var stored=List.of(glyph,center);var shown=CurveGuidance.keepCenterFaces(stored);
        check(shown.contains(center)&&Math.abs(shown.stream().filter(f->f.material().equals(glyph.material())).mapToDouble(f->RoadPaint.area(f.a(),f.b(),f.c())).sum()-.25)<1e-8,"saved paint lost wrong area");
        check(stored.get(0)==glyph&&stored.get(1)==center,"saved triangles changed");
    }
    private static void curveGuidance(){
        for(String id:List.of("o4_rail","h4_rail")){
            var road=curve(profile(id),RoadGraph.Structure.ELEVATED,id.startsWith("o")?24:90);var path=road.ribbon();
            var bends=CurveGuidance.bends(road,path);check(!bends.isEmpty()&&bends.stream().allMatch(b->b.turn()==1),"sharp right curve did not receive correct curvature direction");
            var paint=CurveGuidance.paint(road,path);check(!paint.isEmpty(),"sharp curve has no longitudinal white diagonal blocks");
            check(paint.stream().allMatch(p->p.color()==RoadPaint.WHITE_COLOR&&!p.symbol().isEmpty()),"curve treatment introduced yellow bars or ungrouped fragments");
            // A remote rail crossing must not reconstruct unaffected glyphs
            // using the road centre's frame instead of each white block's frame.
            var windows=List.of(new RoadPaint.DividerSpan(20,22));
            var uncut=new HashMap<String,RoadPaint.Strip>();for(var p:paint)uncut.put(p.symbol(),p);
            var crossingPaint=RoadPaint.strips(road,path,path,windows).stream().filter(p->p.symbol().startsWith("curve")).toList();
            check(!crossingPaint.isEmpty()&&crossingPaint.size()<paint.size(),"rail crossing did not suppress complete curve glyphs in its window");
            for(var p:crossingPaint)check(p.equals(uncut.get(p.symbol())),"a rail window moved or cropped an unaffected white curve block");
            var laneFootprints=LaneTapers.lanes(road.edge().profile()).stream().flatMap(l->RoadEnvelope.strip(path,l.center()-l.width()/2,l.center()+l.width()/2,l.height(),0).stream()).toList();
            for(var p:paint){
                var vertices=List.of(p.a().at(p.left()),p.a().at(p.right()),p.b().at(p.right()),p.b().at(p.left()));
                // Long edges follow one lane boundary for a whole metre. Old
                // diagonal bars drifted 0.45 m inward over their full length.
                var edge=vertices.get(3).sub(vertices.get(0));var frame=path.station((p.a().length()+p.b().length())/2);
                double drift=Math.abs(edge.x()*frame.rightX()+edge.z()*frame.rightZ())/Math.hypot(edge.x(),edge.z());
                check(drift<.08,"curve rhomboid long edge drifts diagonally across its lane: "+drift);
                for(var point:vertices)check(laneFootprints.stream().anyMatch(t->t.containsXZ(point)),
                        "curve block escaped its actual motor-lane footprint: "+point);
            }
            var fixtures=Streetscape.parts(road,path,List.of());
            var boards=fixtures.stream().filter(p->p.surface()==RoadFixtures.Surface.SIGN_BOARD&&p.color()==0xff19477e).toList();
            check(boards.size()>=2,"curve guardrails are missing blue chevrons");
            for(int side:new int[]{-1,1})check(boards.stream().anyMatch(p->{var centre=p.a().mix(p.b(),.5);var row=path.station(Gantries.project(path,centre));var d=centre.sub(row.center());return side*(d.x()*row.rightX()+d.z()*row.rightZ())>road.edge().profile().width()/2;}),"opposing traffic chevrons share one side instead of their own guardrails");
            var obstacle=RoadEnvelope.decks(path,road.edge().profile(),5);
            var conflict=fixtures.stream().filter(p->p.surface()==RoadFixtures.Surface.SIGN_BOARD).filter(p->p.collision().stream().anyMatch(a->obstacle.stream().anyMatch(b->RoadEnvelope.check(a,b)!=null))).findFirst().orElse(null);
            check(conflict==null,"chevron plate projects inside usable lane clearance: "+id+" "+conflict);
            var hidden=Streetscape.parts(road,path,List.of(),(start,at)->false,(a,b,c,d)->List.of());
            check(hidden.stream().noneMatch(p->p.surface()==RoadFixtures.Surface.SIGN_BOARD),"chevron floats where its guardrail was removed by a mouth mask");
        }
        var ordinary=curve(profile("o4_rail"),RoadGraph.Structure.GROUND,40);
        check(CurveGuidance.bends(ordinary,ordinary.ribbon()).isEmpty(),"ordinary ground road received the elevated-only treatment");
        var slow=curve(profile("o4_rail").withSpeedLimit(30),RoadGraph.Structure.ELEVATED,40);
        check(CurveGuidance.bends(slow,slow.ribbon()).isEmpty(),"authored speed was ignored by the visual threshold");
        var medium=curve(profile("o4_rail"),RoadGraph.Structure.ELEVATED,40);
        check(CurveGuidance.bends(medium,medium.ribbon()).isEmpty(),"moderate ordinary bend still triggers the old over-sensitive threshold");
        var gentle=curve(profile("h4_rail"),RoadGraph.Structure.ELEVATED,180);
        check(CurveGuidance.bends(gentle,gentle.ribbon()).isEmpty(),"gentle highway curve received sharp-curve guidance");
        var straight=road(profile("h4_rail"),RoadGraph.Structure.ELEVATED,160,0);
        check(CurveGuidance.paint(straight,straight.ribbon()).isEmpty(),"straight highway received a curve warning");
    }
    private static void gentleCurveBoardsAndTrafficSides(){
        for(double radius:new double[]{100,150,180}){
            var road=curve(profile("o4_rail"),RoadGraph.Structure.ELEVATED,radius);var path=road.ribbon();
            check(!CurveGuidance.signBends(road,path).isEmpty(),"sustained gentle ordinary bend was denied direction boards: "+radius);
            check(CurveGuidance.paint(road,path).isEmpty(),"gentle direction guidance incorrectly enabled speed-reduction paint: "+radius);
            long boards=Streetscape.parts(road,path,List.of()).stream().filter(p->p.surface()==RoadFixtures.Surface.SIGN_BOARD&&p.color()==0xff19477e).count();
            check(boards>=4&&boards<=14,"gentle bend boards are missing or packed at the former sharp-curve interval: "+radius+" boards="+boards);
            // Normal construction splitting must not erase long-curve guidance.
            var pieces=RoadJunctions.splitAtMeters(road,32);
            check(pieces.stream().flatMap(p->Streetscape.parts(p,p.ribbon(),List.of()).stream()).anyMatch(p->p.surface()==RoadFixtures.Surface.SIGN_BOARD),
                    "work sections erased a sustained gentle curve's boards");
        }
        var base=road(profile("o4_rail"),RoadGraph.Structure.ELEVATED,160,0);
        var nearLine=new RoadGraph.Segment(base.start(),base.end(),new RoadGraph.Edge(base.edge().id(),OWNER,base.start().id(),base.end().id(),
                new Point3(53,64,.25),new Point3(107,64,-.25),base.edge().profile(),5,RoadGraph.Structure.ELEVATED));
        check(CurveGuidance.signBends(nearLine,nearLine.ribbon()).isEmpty(),"near-straight control-point wobble generated direction boards");
        for(var section:List.of(profile("o4_rail"),TrafficDirections.reverse(profile("o4_rail")))){
            var road=curve(section,RoadGraph.Structure.ELEVATED,100);var path=road.ribbon();
            var boards=Streetscape.parts(road,path,List.of()).stream().filter(p->p.surface()==RoadFixtures.Surface.SIGN_BOARD&&p.color()==0xff19477e).toList();
            check(boards.size()>=4,"traffic-side test did not build both directions");
            for(var board:boards){
                var center=board.a().mix(board.b(),.5);var row=path.station(Gantries.project(path,center));
                var edge=board.b().sub(board.a());var delta=center.sub(row.center());
                var flow=edge.x()*row.rightX()+edge.z()*row.rightZ()>0?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE;
                double lanes=LaneTapers.activeLanes(section,row).stream().filter(l->l.flow()==flow).mapToDouble(LaneTapers.Lane::center).average().orElseThrow();
                check(lanes*(delta.x()*row.rightX()+delta.z()*row.rightZ())>0,"direction board was mounted across the road after reversing traffic");
            }
        }
    }
    private static void continuousChevrons(){
        for(int turn:new int[]{-1,1}){
            var rail=new RoadRibbon.Station(new Point3(0,64,0),1,0,0);
            var parts=Gantries.curveChevron(rail,1,turn,1.2);
            var ink=parts.stream().filter(p->!p.solid()&&p.surface()==RoadFixtures.Surface.SIGN_BOARD).toList();
            check(ink.size()==4,"chevron silhouette unexpectedly fragmented");
            // Raster sample the horizontal shared tip: every interior pixel
            // between the concave corner and outer tip must be covered.
            for(double x=.045;x<.345;x+=.005){
                var point=new Point3(1.02+turn*x,64+1.42+1.15/2,.548);
                check(ink.stream().anyMatch(p->insideSignTriangle(p.bottom(),point)),"chevron has a seam or missing tip pixel");
            }
            var back=parts.stream().filter(p->p.surface()==RoadFixtures.Surface.SIGN_METAL&&Math.abs(p.width()-.16)<1e-7).findFirst().orElseThrow();
            double plateBack=back.bottom().stream().mapToDouble(Point3::z).min().orElseThrow();
            check(parts.stream().filter(p->p.surface()==RoadFixtures.Surface.SIGN_METAL&&p.width()==.10&&p.a().distance(p.b())>.5)
                    .allMatch(p->p.bottom().stream().mapToDouble(Point3::z).max().orElseThrow()>=plateBack),"bracket still floats behind the sign plate");
        }
    }
    private static boolean insideSignTriangle(List<Point3> vertices,Point3 p){
        var a=vertices.get(0);var b=vertices.get(1);var c=vertices.get(2);
        double u=(b.x()-a.x())*(p.y()-a.y())-(b.y()-a.y())*(p.x()-a.x());
        double v=(c.x()-b.x())*(p.y()-b.y())-(c.y()-b.y())*(p.x()-b.x());
        double w=(a.x()-c.x())*(p.y()-c.y())-(a.y()-c.y())*(p.x()-c.x());
        return u>=-1e-9&&v>=-1e-9&&w>=-1e-9||u<=1e-9&&v<=1e-9&&w<=1e-9;
    }
    public static int run(){checks=0;bridgeLamps();gradedBridgeLamps();bridgeBearings();railEnds();wholeSymbols();yellowPriority();curveGuidance();gentleCurveBoardsAndTrafficSides();continuousChevrons();System.out.println("RoadsideDetailsVerification: "+checks+" checks passed");return checks;}
    public static void main(String[] args){run();}
    private RoadsideDetailsVerification(){}
}
