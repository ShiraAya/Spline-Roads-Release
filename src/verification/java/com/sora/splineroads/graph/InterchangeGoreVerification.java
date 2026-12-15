package com.sora.splineroads.graph;

import java.util.*;

/** Full alignments are the unit of merge geometry; construction cuts are never new exits. */
final class InterchangeGoreVerification {
    private static final UUID OWNER=new UUID(0,27);
    private static int checks;
    private static void check(boolean valid,String message){checks++;if(!valid)throw new AssertionError(message);}
    private static double distance(Point3 p,Point3 a,Point3 b){
        var d=b.sub(a);double n=d.x()*d.x()+d.z()*d.z();double t=n<1e-10?0:Math.max(0,Math.min(1,((p.x()-a.x())*d.x()+(p.z()-a.z())*d.z())/n));
        var q=a.mix(b,t);return Math.hypot(p.x()-q.x(),p.z()-q.z());
    }
    private static int paint(List<RoadGraph.Segment> roads,RampMouths.Layout geometry,boolean rails){
        var model=new RampGore.Layout(geometry);int paint=0,posts=0;
        checks+=RampGoreGeometryVerification.mesh(model);
        for(var road:roads){
            var id=road.edge().id();var parts=model.parts(id);paint+=parts.size();
            check(parts.stream().allMatch(p->p.surface()==RoadFixtures.Surface.ROAD_MARKING&&p.height()==.008&&(p.color()&0xffffff)==RoadPaint.WHITE_COLOR),"native merge paint is the same white as 3.0 lane markings");
            if(!rails)continue;
            var barrier=Streetscape.parts(road,road.ribbon(),List.of(),(start,at)->false,(a,b,edgeA,edgeB)->model.rails(id,a,b,edgeA,edgeB));
            var spans=barrier.stream().filter(p->p.surface()==RoadFixtures.Surface.METAL&&Math.hypot(p.a().x()-p.b().x(),p.a().z()-p.b().z())>.1).toList();
            for(var post:barrier)if(post.surface()==RoadFixtures.Surface.METAL&&post.a().distance(post.b())<1e-7&&post.height()>.5){
                check(spans.stream().anyMatch(s->distance(post.a(),s.a(),s.b())<.2),"isolated guardrail post on "+road.edge().interchange().name());posts++;
            }
        }
        check(paint>0,"native guide paint is absent");
        if(rails)check(posts>0,"no real guardrail posts inspected");
        return paint;
    }
    private static void slicing(List<RoadGraph.Segment> roads){
        var before=RampMouths.layout(roads);var changed=new ArrayList<RoadGraph.Segment>();int i=0;
        for(var road:roads){
            var edge=road.edge().withPaintPhase(9000+(i++%3)*7);
            if(i%2==0)edge=edge.withProfile(edge.profile().withMarkings(Map.of("outer:right_edge",new RoadPaint.Style(RoadPaint.Pattern.WHITE,.17))));
            changed.add(new RoadGraph.Segment(road.start(),road.end(),edge));
        }
        Collections.shuffle(changed,new Random(9));var after=RampMouths.layout(changed);
        check(after.alignments().size()==before.alignments().size()&&after.mouths().size()==before.mouths().size(),"paint phases/profile-only edits split an alignment");
        for(var mouth:before.mouths()){
            var actual=after.mouths().stream().filter(m->m.start()==mouth.start()&&m.ramp().pieces().get(0).edge().alignment().equals(mouth.ramp().pieces().get(0).edge().alignment())).findFirst().orElseThrow();
            check(actual.origin().distance(mouth.origin())<1e-7&&Math.abs(actual.nose()-mouth.nose())<1e-7,"work-section metadata moved a physical nose");
        }
        var ramp=before.mouths().stream().filter(m->m.ramp().pieces().size()>3).findFirst().orElseThrow().ramp();
        var partial=new ArrayList<RoadGraph.Segment>();
        for(var road:roads)if(!road.edge().profile().roadClass().connector())partial.add(road);
        for(var road:ramp.pieces())if(road.edge().interchange().terminalFlags()==0)partial.add(road);
        var missing=RampMouths.layout(partial);
        check(missing.mouths().isEmpty(),"a chunk-truncated work section became a ramp endpoint");
        var partialPaint=new RampGore.Layout(missing);
        check(partial.stream().allMatch(r->partialPaint.parts(r.edge().id()).isEmpty()),"a partially loaded ramp produced fake parallel/gore paint");
        var unknown=partial.stream().map(r->new RoadGraph.Segment(r.start(),r.end(),r.edge().withInterchange(r.edge().interchange().withTerminalFlags(-1)))).toList();
        check(RampMouths.layout(unknown).mouths().isEmpty(),"an unmigrated partial save inferred true ends from phase");
        partial.removeIf(r->r.edge().profile().roadClass().connector());partial.addAll(ramp.pieces());
        check(!RampMouths.layout(partial).mouths().isEmpty(),"loading the complete ramp did not restore its actual mouths");
    }
    private static RoadGraph.Segment road(Point3 p,Point3 q,CrossSection profile,RoadGraph.Structure structure){
        var a=new RoadGraph.Node(UUID.randomUUID(),p);var b=new RoadGraph.Node(UUID.randomUUID(),q);var curve=RoadCurve.line(p,q);
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),OWNER,a.id(),b.id(),curve.out(),curve.in(),profile,5,structure));
    }
    private static CrossSection profile(String id){return StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals(id)).findFirst().orElseThrow();}
    private static void nativeSurface(RoadGraph.Segment road){
        var path=road.ribbon();var rows=path.stations();double half=road.edge().profile().width()/2;
        for(var knot:road.edge().interchange().knots())
            check(rows.stream().anyMatch(r->r.center().distance(knot.point())<1e-6),"native shaping removed an authored centre station");
        for(int i=1;i<rows.size();i++){
            var a=rows.get(i-1);var b=rows.get(i);var delta=b.center().sub(a.center());
            check(Math.hypot(delta.x(),delta.z())>1e-9,"native surface has duplicate horizontal stations");
            check(a.rightX()*b.rightX()+a.rightZ()*b.rightZ()>0,"native cross-section frame reversed");
            for(int side:new int[]{-1,1}){
                var boundary=b.at(side*half).sub(a.at(side*half));
                check(boundary.x()*delta.x()+boundary.z()*delta.z()>0,"native pavement boundary folded backwards");
            }
        }
        var form=road.edge().surfaceForm();
        if(form!=null){
            var deck=form.decks(road.start().position(),0);check(!deck.isEmpty(),"saved native surface lost its pavement");
            check(deck.stream().allMatch(f->Math.abs(f.area())>1e-12),"saved native pavement contains a degenerate projected face");
        }else{
            var faces=new JunctionFaces(path,road.edge().profile(),RoadPaint.strips(road,path,path),Map.of(),List.of()).quads();
            check(faces.stream().anyMatch(q->q.layer()==JunctionFaces.Layer.BAND&&Math.abs(new RoadEnvelope.Deck(q.a(),q.b(),q.c(),0,0).area())>1e-12),"native rendering has no real pavement");
        }
    }
    private static void access(){
        for(boolean down:List.of(false,true))for(boolean reverse:List.of(false,true))for(String targetProfile:List.of("o2_yellow","r1")){
            var host=road(reverse?new Point3(175,50,0):new Point3(-130,50,0),reverse?new Point3(-130,50,0):new Point3(175,50,0),profile("o6_yellow"),RoadGraph.Structure.GROUND);
            var target=road(new Point3(135,down?40:62,0),new Point3(197,down?40:62,3),profile(targetProfile),down?RoadGraph.Structure.TUNNEL:RoadGraph.Structure.ELEVATED);
            var drawn=DrawnAccessVerification.connector(host,reverse?175:130,target,reverse,false,true);
            var roads=DrawnAccess.plan(List.of(host),host,reverse?175:130,target,target.start().id(),List.of(drawn),OWNER);var model=new RampGore.Layout(roads);
            check(model.geometry().mouths().isEmpty(),"ACCESS_LINK generated a second ordinary fork: "+targetProfile);
            int nativeFaces=0;
            for(var r:roads){
                var form=r.edge().form();var masks=model.masks(r.edge().id());var origin=r.start().position();
                if(form==null)continue;
                if(form.kind()==RoadForm.Kind.ACCESS_LINK){
                    var paint=RoadPaint.strips(r,r.ribbon(),r.ribbon());
                    nativeFaces+=paint.stream().filter(p->(p.color()&0xffffff)==RoadPaint.WHITE_COLOR).count();
                    check(!paint.isEmpty(),"drawn access lost its native section markings");
                }
                for(var f:form.faces())if(f.layer()==RoadForm.Layer.PAINT){
                    if((f.color()&0xffffff)==RoadPaint.WHITE_COLOR){nativeFaces++;continue;}
                    var face=new RoadEnvelope.Deck(origin.add(f.a()),origin.add(f.b()),origin.add(f.c()),0,-1);
                    double residual=model.uncovered(face).stream().mapToDouble(v->Math.abs(v.area())).sum();
                    check(Math.abs(residual-Math.abs(face.area()))<1e-6,"saved access paint still crosses native guide masks: down="+down+", reverse="+reverse+", kind="+form.kind()+", loss="+(Math.abs(face.area())-residual)+", color="+Integer.toHexString(f.color())+", a="+face.a()+", b="+face.b()+", c="+face.c());
                }
            }
            check(nativeFaces>10,"new native median-access guidance missing: down="+down+", reverse="+reverse);
        }
    }
    static int run(){
        checks=0;int layouts=0,segments=0,markings=0,shortChords=0;long began=System.nanoTime();
        for(var style:InterchangeLayout.Style.values()){
            System.out.println("Native merge verify: "+style);
            var masks=style.selectableLoops()?List.of(3,5,6,9,10,12):List.of(style.defaultLoops());
            for(int mask:masks){int expected=-1;
                for(boolean mirror:List.of(false,true))for(boolean left:List.of(false,true)){
                    var roads=InterchangeLayout.place(style,OWNER,new Point3(181,57,-230),.37,mirror,mask,left,InterchangeLayout.Options.DEFAULT).roads();
                    var geometry=RampMouths.layout(roads);check(!geometry.mouths().isEmpty(),"no actual mouths: "+style);
                    if(expected<0)expected=geometry.mouths().size();else check(expected==geometry.mouths().size(),"mirroring/traffic side changed physical mouth count: "+style);
                    for(var road:roads){
                        var piece=road.edge().interchange();segments++;
                        var rows=road.ribbon().stations();
                        boolean shaped=DiamondLayout.matches(piece.style())||road.edge().form()!=null||!road.edge().tapers().isEmpty()||!road.edge().cycleSpans().isEmpty();
                        // The 2.2 adapter rejects a legitimate 0.25 m native
                        // auxiliary tip and cannot represent per-band shaping.
                        // Inspect actual 3.0 faces and progress instead.
                        if(shaped){nativeSurface(road);continue;}
                        var mesh=ClassicRoads.mesh(road);
                        check(mesh.samples().size()==rows.size(),"actual native station removed: "+piece.name());
                        if(!shaped)check(rows.size()==piece.knots().size(),"authored station removed: "+piece.name());
                        for(int i=0;i<rows.size();i++){
                            var row=rows.get(i);var sample=mesh.samples().get(i);
                            check(ClassicRoads.point(sample.center()).distance(row.center())<1e-6&&Math.abs(sample.halfWidth()*2-road.edge().profile().width()*row.widthScale())<1e-6,"actual measured pavement changed");
                            if(!shaped){var knot=piece.knots().get(i);check(row.center().distance(knot.point())<1e-6&&Math.abs(sample.halfWidth()*2-knot.width())<1e-6,"authored pavement changed");}
                            if(i>0&&style==InterchangeLayout.Style.TRUMPET&&sample.distance()-mesh.samples().get(i-1).distance()<.1)shortChords++;
                        }
                    }
                    if(!mirror&&!left)markings+=paint(roads,geometry,style==InterchangeLayout.Style.CLOVERLEAF||style==InterchangeLayout.Style.TURBINE);
                    if(style==InterchangeLayout.Style.CLOVERLEAF&&!mirror&&!left)slicing(roads);
                    layouts++;
                }
            }
        }
        for(var style:List.of(InterchangeLayout.Style.CLOVERLEAF,InterchangeLayout.Style.TURBINE))for(var options:List.of(
                new InterchangeLayout.Options(2,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.BARRIER,false),
                new InterchangeLayout.Options(8,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.GREEN,false))){
            var roads=InterchangeLayout.place(style,OWNER,new Point3(0,20,0),-.27,true,style.defaultLoops(),true,options).roads();
            markings+=paint(roads,RampMouths.layout(roads),false);layouts++;
        }
        for(var style:InterchangeLayout.Style.values()){
            var options=InterchangeLayout.MainRoadOptions.defaults(style)
                    .with("main_1",new InterchangeLayout.Options(2,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.YELLOW,true))
                    .with("main_2",new InterchangeLayout.Options(8,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.GREEN,false));
            if(options.roads().containsKey("main_3"))options=options.with("main_3",new InterchangeLayout.Options(4,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.BARRIER,true));
            var roads=InterchangeLayout.place(style,OWNER,new Point3(-37,16,24),.47,true,style.defaultLoops(),true,options).roads();
            markings+=paint(roads,RampMouths.layout(roads),false);layouts++;
        }
        access();
        checks+=RampGoreGeometryVerification.run();
        checks+=RampRailContinuityVerification.run();
        System.out.println("Native 3.0 merge: "+layouts+" layouts, "+segments+" strict source pieces, "+markings+" generated paint parts, "+shortChords+" retained short chords, "+((System.nanoTime()-began)/1e9)+" s");
        return checks;
    }
    public static void main(String[] args){System.out.println("checks="+run());}
    private InterchangeGoreVerification(){}
}
