package com.sora.splineroads.graph;

import java.util.*;

/** A work cut must reuse one measured cross section on both fragments. Tiny
 * independently rounded chords used to rotate the cycle roof at far sites. */
public final class InterchangeCutFrameVerification {
    private static int checks,seams;
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private static Point3 right(RoadRibbon.Station row){return new Point3(row.rightX(),0,row.rightZ());}
    private static CrossSection profile(){
        var main=StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"green").withLighting(StreetLights.Config.OFF);
        var bands=new ArrayList<CrossSection.Band>();
        bands.add(new CrossSection.Band("cycle_left",CrossSection.Kind.CYCLE,CrossSection.Flow.REVERSE,3,0,"splineroads:road/asphalt"));
        bands.addAll(main.bands());
        bands.add(new CrossSection.Band("cycle_right",CrossSection.Kind.CYCLE,CrossSection.Flow.FORWARD,3,0,"splineroads:road/asphalt"));
        return new CrossSection("cut_frame_cycle",1,bands,false,Map.of(),CrossSection.RoadClass.ORDINARY);
    }
    public static RoadGraph.Segment source(Point3 origin,boolean reversed,boolean curved){
        return source(origin,reversed,curved?.002:0);
    }
    private static RoadGraph.Segment source(Point3 origin,boolean reversed,double curvature){
        var section=profile();var knots=new ArrayList<InterchangeLayout.Knot>();double angle=Math.toRadians(82.5);
        for(int i=0;i<=200;i++){
            double d=i*.5,bend=curvature*d*d;
            knots.add(new InterchangeLayout.Knot(origin.add(new Point3(Math.cos(angle)*d-Math.sin(angle)*bend,0,
                    Math.sin(angle)*d+Math.cos(angle)*bend)),section.width()));
        }
        if(reversed)Collections.reverse(knots);
        var a=new RoadGraph.Node(UUID.randomUUID(),knots.get(0).point());var b=new RoadGraph.Node(UUID.randomUUID(),knots.get(knots.size()-1).point());
        var piece=new InterchangeLayout.Piece(UUID.randomUUID(),InterchangeLayout.Style.CLOVERLEAF,0,"主路 2",knots,List.of(),3);
        var curve=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,61210),a.id(),b.id(),curve.out(),curve.in(),section,5,RoadGraph.Structure.AUTO).withInterchange(piece));
    }
    private static List<RoadGraph.Segment> cuts(RoadGraph.Segment source){
        return RoadJunctions.splitAtMeters(source,17.2,17.7,40,65);
    }
    private static RoadGraph.Segment lined(RoadGraph.Segment road){
        var spans=new ArrayList<CycleUnderpass.Span>();double lateral=-road.edge().profile().width()/2;
        for(var band:road.edge().profile().bands()){
            if(band.kind()==CrossSection.Kind.CYCLE)spans.add(new CycleUnderpass.Span(band.id(),lateral,lateral+band.width(),-50,-20,road.ribbon().length()+20,road.ribbon().length()+50,5.1));
            lateral+=band.width();
        }
        return new RoadGraph.Segment(road.start(),road.end(),road.edge().withCycleSpans(spans));
    }
    private static List<RoadEnvelope.Deck> lining(RoadGraph.Segment road){
        return RoadFixtures.fixed(road,road.ribbon()).stream().filter(p->p.surface()==RoadFixtures.Surface.CONCRETE)
                .flatMap(p->p.collision().stream()).toList();
    }
    private static void noCollision(List<RoadEnvelope.Deck> left,List<RoadEnvelope.Deck> right,String why){
        var index=new DeckClipIndex(right);var near=new ArrayList<RoadEnvelope.Deck>();
        for(var a:left){near.clear();index.collect(a.a(),a.b(),a.c(),a.c(),near);for(var b:near){
            var issue=RoadEnvelope.check(a,b);check(issue==null,why+": "+issue+" first="+a+" second="+b);
        }}
    }
    /** The exact original Piece.ribbon formula, retained as the curved-path
     * oracle. This fix must not change any curved panel or junction frame. */
    private static RoadRibbon legacyRibbon(RoadGraph.Segment road){
        var piece=road.edge().interchange();var knots=piece.knots();var a=knots.get(0).point();var b=knots.get(knots.size()-1).point();
        var base=RoadRibbon.fromPoints(knots.stream().map(InterchangeLayout.Knot::point).toList());var points=new ArrayList<Point3>();
        for(var s:base.stations())points.add(s.center().add(road.start().position().sub(a).mix(road.end().position().sub(b),s.length()/base.length())));
        var path=RoadRibbon.fromMeasuredPoints(points);var rows=new ArrayList<RoadRibbon.Station>();
        for(int i=0;i<knots.size();i++){var s=path.stations().get(i);rows.add(new RoadRibbon.Station(s.center(),s.rightX(),s.rightZ(),s.length(),knots.get(i).width()/road.edge().profile().width()));}
        return InterchangeLayout.applyTerminalSection(road.edge(),new RoadRibbon(rows));
    }
    private static void legacyCurve(RoadGraph.Segment road){
        check(road.edge().interchange().startRight()==null&&road.edge().interchange().endRight()==null,"a curved path was mistaken for a straight survey");
        var old=legacyRibbon(road);var current=road.ribbon();
        check(current.equals(old),"curved stations differ from the original chord construction");
        check(RoadEnvelope.decks(current,road.edge().profile(),5).equals(RoadEnvelope.decks(old,road.edge().profile(),5)),"curved pavement faces changed");
        var lined=lined(road);check(RoadFixtures.fixed(lined,lined.ribbon()).equals(RoadFixtures.fixed(lined,legacyRibbon(lined))),"curved fixed fixtures changed");
    }
    private static void inspect(List<RoadGraph.Segment> pieces,boolean exact){
        if(!exact)for(var road:pieces)legacyCurve(road);
        for(int i=1;i<pieces.size();i++){
            var a=pieces.get(i-1);var b=pieces.get(i);var first=a.ribbon();var second=b.ribbon();
            var end=first.station(first.length());var start=second.station(0);
            check(a.end().equals(b.start()),"work sections do not share the same actual node");
            if(exact)check(end.center().equals(a.end().position())&&start.center().equals(b.start().position()),"work sample moved its exact shared node");
            if(exact)check(right(end).equals(right(start)),"adjacent cuts independently rounded their endpoint frame: "+right(end)+" / "+right(start));
            double lateral=-a.edge().profile().width()/2;
            for(var band:a.edge().profile().bands()){
                if(exact)check(end.at(lateral).equals(start.at(lateral)),"shared band boundary differs at "+band.id());lateral+=band.width();
            }
            if(exact)check(end.at(lateral).equals(start.at(lateral)),"shared outer edge differs");
            var roofA=lining(lined(a));var roofB=lining(lined(b));
            check(!roofA.isEmpty()&&!roofB.isEmpty(),"roof seam regression did not generate solid cycle lining");
            if(exact){noCollision(roofA,roofB,"adjacent cycle roofs overlap after a construction cut at "+a.end().position());seams++;}
        }
    }
    public static List<RoadGraph.Segment> persistenceCases(){
        var source=source(new Point3(60000.25,-47.75,22000.25),false,false);
        var roads=new ArrayList<>(cuts(source).stream().map(InterchangeCutFrameVerification::lined).toList());
        var section=profile();var origin=new Point3(60000.25,-47.75,22000.25);
        for(var direction:List.of(new Point3(1,0,0),new Point3(0,0,1),new Point3(-1,0,0),new Point3(0,0,-1))){
            var a=new RoadGraph.Node(UUID.randomUUID(),origin);var b=new RoadGraph.Node(UUID.randomUUID(),origin.add(direction.mul(100)));
            var knots=List.of(new InterchangeLayout.Knot(a.position(),section.width()),new InterchangeLayout.Knot(b.position(),section.width()));
            var piece=new InterchangeLayout.Piece(UUID.randomUUID(),InterchangeLayout.Style.CLOVERLEAF,0,"主路 2",knots,List.of(),3);
            var curve=RoadCurve.line(a.position(),b.position());
            var road=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,61210),a.id(),b.id(),curve.out(),curve.in(),section,5,RoadGraph.Structure.AUTO).withInterchange(piece));
            roads.addAll(cuts(road).stream().map(InterchangeCutFrameVerification::lined).toList());
        }
        return List.copyOf(roads);
    }
    private static void scenario(Point3 origin,boolean reversed,boolean curved){
        System.out.println("INTERCHANGE_CUT_FRAME_CASE origin="+origin+" reversed="+reversed+" curved="+curved);
        var source=source(origin,reversed,curved);var path=source.ribbon();var pieces=cuts(source);
        for(int i=0;i<pieces.size();i++){
            var road=pieces.get(i);var p=road.edge().interchange();double from=road.edge().paintPhase(),to=i+1<pieces.size()?pieces.get(i+1).edge().paintPhase():path.length();
            if(!curved){
                check(p.startRight()!=null&&p.endRight()!=null,"a straight surveyed cut failed to save its source frames");
                check(p.startRight().equals(right(path.station(from)))&&p.endRight().equals(right(path.station(to))),"saved frame differs from the real pre-cut source station");
                check(p.copy(UUID.randomUUID()).startRight().equals(p.startRight())&&p.withTerminalFlags(0).endRight().equals(p.endRight()),"a metadata-only copy discarded the measured cut frames");
            }
        }
        inspect(pieces,!curved);
        var repeated=new ArrayList<RoadGraph.Segment>();for(var road:pieces)repeated.addAll(RoadJunctions.workSections(road,7.3,true));
        inspect(repeated,!curved);
        var p=pieces.get(1).edge().interchange();var moved=pieces.get(1).start().position().add(new Point3(.5,0,0));
        var ordinary=new InterchangeLayout.Piece(p.group(),p.style(),p.order(),p.name(),p.knots(),p.reference(),p.terminalFlags());
        check(p.ribbon(moved,pieces.get(1).end().position(),source.edge().profile().width()).equals(ordinary.ribbon(moved,pieces.get(1).end().position(),source.edge().profile().width())),
                "moving an endpoint reused a stale source frame");
    }
    private static void invalidFrames(){
        var p=cuts(source(new Point3(0,0,0),false,false)).get(0).edge().interchange();
        for(var frame:Arrays.asList((Point3)null,new Point3(0,0,0),new Point3(1,.1,0))){
            boolean rejected=false;try{new InterchangeLayout.Piece(p.group(),p.style(),p.order(),p.name(),p.knots(),p.reference(),p.terminalFlags(),frame,p.endRight());}
            catch(IllegalArgumentException expected){rejected=true;}check(rejected,"invalid or partial cut frame was accepted");
        }
        var parts=cuts(source(new Point3(60000.25,-47.75,22000.25),false,false));
        var a=parts.get(0);var b=parts.get(1);var row=b.ribbon().station(0);var shift=new Point3(-row.rightZ()*.01,0,row.rightX()*.01);
        var first=lining(lined(a));var second=lining(lined(b));boolean collision=false;
        for(var face:second){
            var moved=new RoadEnvelope.Deck(face.a().add(shift),face.b().add(shift),face.c().add(shift),face.clearance(),face.strip(),face.thickness(),face.plantingSeat(),face.pier(),face.contact());
            if(first.stream().anyMatch(f->RoadEnvelope.check(f,moved)!=null)){collision=true;break;}
        }
        check(collision,"a real centimetre overlap escaped the unchanged exact collision check");
    }
    public static int run(){
        checks=seams=0;
        for(var origin:List.of(new Point3(0,48,0),new Point3(60000.25,-47.75,22000.25),new Point3(-60000.25,48,-22000.25),new Point3(20000000.25,48,-20000000.25)))
            for(boolean reversed:new boolean[]{false,true})for(boolean curved:new boolean[]{false,true})scenario(origin,reversed,curved);
        for(var origin:List.of(new Point3(0,48,0),new Point3(60000.25,-47.75,22000.25),new Point3(20000000.25,48,-20000000.25)))
            for(var road:cuts(source(origin,false,.000001)))legacyCurve(road);
        var cardinal=persistenceCases();
        for(int i=5;i<cardinal.size();i+=5){
            var pieces=cardinal.subList(i,i+5);inspect(pieces,true);var repeated=new ArrayList<RoadGraph.Segment>();
            for(var road:pieces){
                var p=road.edge().interchange();
                for(var frame:List.of(p.startRight(),p.endRight()))for(double value:new double[]{frame.x(),frame.y(),frame.z()})
                    check(value!=0||Double.doubleToLongBits(value)==0,"axis cut frame retained a signed zero lost by NBT");
                repeated.addAll(RoadJunctions.workSections(road,7.3,true));
            }
            inspect(repeated,true);
        }
        invalidFrames();System.out.println("INTERCHANGE_CUT_FRAME_PASS cases=16 cardinalAxes=4 gentleCurves=3 exactStraightSeams="+seams+" checks="+checks+" curvedFacesBitExact=true realOverlapRejected=true");return checks;
    }
    public static void main(String[] args){run();}
    private InterchangeCutFrameVerification(){}
}
