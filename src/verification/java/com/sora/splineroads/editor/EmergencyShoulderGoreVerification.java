package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Shoulder policy is local physical geometry; the emitted paint must leave a usable opening. */
public final class EmergencyShoulderGoreVerification {
    private static int checks,paintScenes;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static CrossSection.Band band(String id,CrossSection.Kind kind,double width,double height,CrossSection.Flow flow){
        return new CrossSection.Band(id,kind,flow,width,height,"splineroads:road/asphalt");
    }
    private static CrossSection.Band shoulder(String id,double width){return band(id,CrossSection.Kind.SHOULDER,width,0,CrossSection.Flow.NONE);}
    /** Side lists are ordered from the outermost motor lane towards the road edge. */
    private static CrossSection profile(CrossSection.RoadClass kind,List<CrossSection.Band> left,List<CrossSection.Band> right){
        var bands=new ArrayList<>(left);Collections.reverse(bands);
        for(int i=0;i<4;i++)bands.add(band("motor"+i,CrossSection.Kind.MOTOR,3.5,0,i<2?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD));
        bands.addAll(right);return new CrossSection("same_user_section",1,bands,false,Map.of(),kind);
    }
    private static CrossSection mirror(CrossSection profile){
        var bands=new ArrayList<CrossSection.Band>();
        for(int i=profile.bands().size()-1;i>=0;i--){var b=profile.bands().get(i);
            var flow=b.direction()==CrossSection.Flow.NONE?b.direction():b.direction()==CrossSection.Flow.FORWARD?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
            bands.add(band(b.id(),b.kind(),b.width(),b.height(),flow));
        }
        return new CrossSection(profile.id(),profile.version(),bands,false,Map.of(),profile.roadClass());
    }
    private static RoadGraph.Segment road(Point3 first,Point3 last,CrossSection profile){
        var a=new RoadGraph.Node(UUID.randomUUID(),first);var b=new RoadGraph.Node(UUID.randomUUID(),last);var curve=RoadCurve.line(first,last);
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,195),a.id(),b.id(),curve.out(),curve.in(),profile,5,RoadGraph.Structure.GROUND));
    }
    private static RampMouths.Mouth mouth(CrossSection profile,int side,double scale,RoadRibbon.Widening widening){
        var host=road(new Point3(0,64,0),new Point3(200,64,0),profile);
        var rows=List.of(new RoadRibbon.Station(host.start().position(),0,1,0,scale,widening),new RoadRibbon.Station(host.end().position(),0,1,200,scale,widening));
        var h=new RampMouths.Alignment(List.of(host),new RoadRibbon(rows),profile,List.of(0.));
        var rampProfile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("r1")).findFirst().orElseThrow();
        var ramp=road(new Point3(40,64,side*profile.width()/2),new Point3(150,64,side*(profile.width()/2+20)),rampProfile);
        var r=new RampMouths.Alignment(List.of(ramp),ramp.ribbon(),rampProfile,List.of(0.));
        return new RampMouths.Mouth(r,h,true,side,40,25,65);
    }
    private static void classification(CrossSection profile,boolean left,boolean right,String label){
        for(boolean mirrored:new boolean[]{false,true})for(int side:new int[]{-1,1}){
            var actual=mirrored?mirror(profile):profile;int original=mirrored?-side:side;
            check(RampMouths.emergencyShoulder(mouth(actual,side,1,null))==(original<0?left:right),label+" mirror="+mirrored+" side="+side);
        }
    }
    private static void policies(){
        var narrow=List.of(shoulder("left",.5));
        classification(profile(CrossSection.RoadClass.HIGHWAY,narrow,List.of(shoulder("right",.5))),false,false,"highway without an emergency shoulder");
        classification(profile(CrossSection.RoadClass.ORDINARY,narrow,List.of(shoulder("right",3.5))),false,true,"ordinary road with emergency width on one side only");
        classification(profile(CrossSection.RoadClass.HIGHWAY,List.of(shoulder("left",3.5)),List.of(shoulder("right",1.5))),true,false,"opposite emergency shoulder cannot supply this direction");
        classification(profile(CrossSection.RoadClass.ORDINARY,narrow,List.of(shoulder("right",3))),false,true,"three metre inclusive boundary");
        classification(profile(CrossSection.RoadClass.ORDINARY,narrow,List.of(shoulder("right",2.999))),false,false,"sub-three-metre shoulder");
        classification(profile(CrossSection.RoadClass.ORDINARY,narrow,List.of(shoulder("right_a",1.5),shoulder("right_b",1.5))),false,true,"continuous shoulder components must add");
        classification(profile(CrossSection.RoadClass.HIGHWAY,narrow,List.of(shoulder("right_a",.5),band("rail",CrossSection.Kind.BARRIER,.3,0,CrossSection.Flow.NONE),shoulder("right_b",3.5))),false,false,"guardrail separates the distant wide shoulder");
        classification(profile(CrossSection.RoadClass.HIGHWAY,narrow,List.of(band("cycle",CrossSection.Kind.CYCLE,3.5,0,CrossSection.Flow.FORWARD),shoulder("right",3.5))),false,false,"cycle band separates the shoulder");
        classification(profile(CrossSection.RoadClass.HIGHWAY,narrow,List.of(band("raised",CrossSection.Kind.SHOULDER,3.5,.1,CrossSection.Flow.NONE))),false,false,"raised shoulder is not level emergency pavement");
        classification(profile(CrossSection.RoadClass.HIGHWAY,narrow,List.of(band("wrong_flow",CrossSection.Kind.SHOULDER,3.5,0,CrossSection.Flow.REVERSE))),false,false,"opposite-direction shoulder band");
        var wide=profile(CrossSection.RoadClass.ORDINARY,narrow,List.of(shoulder("right",3.5)));
        check(!RampMouths.emergencyShoulder(mouth(wide,1,.8,null)),"scaled actual 2.8m shoulder counted as 3.5m");
        double motor=RampMouths.motorEdge(wide,1),half=wide.width()/2;
        var compressed=new RoadRibbon.Widening(-half,half,0,0,1,List.of(new RoadRibbon.Lateral(-half,-half),new RoadRibbon.Lateral(motor,motor),new RoadRibbon.Lateral(half,motor+2.75)));
        check(!RampMouths.emergencyShoulder(mouth(wide,1,1,compressed)),"nonlinear widening did not shrink the actual shoulder");
        var thin=profile(CrossSection.RoadClass.HIGHWAY,narrow,List.of(shoulder("right",1.5)));motor=RampMouths.motorEdge(thin,1);half=thin.width()/2;
        var expanded=new RoadRibbon.Widening(-half,half,0,0,1,List.of(new RoadRibbon.Lateral(-half,-half),new RoadRibbon.Lateral(motor,motor),new RoadRibbon.Lateral(half,motor+3.25)));
        check(RampMouths.emergencyShoulder(mouth(thin,1,1,expanded)),"nonlinear widening did not expose actual emergency width");
        // Identical total width, with emergency width swapping sides at a real work cut.
        var firstProfile=profile(CrossSection.RoadClass.ORDINARY,List.of(shoulder("left",3.5)),List.of(shoulder("right",.5)));
        var secondProfile=profile(CrossSection.RoadClass.ORDINARY,List.of(shoulder("left",.5)),List.of(shoulder("right",3.5)));
        var first=road(new Point3(0,64,0),new Point3(100,64,0),firstProfile);var raw=road(new Point3(100,64,0),new Point3(200,64,0),secondProfile);
        var edge=raw.edge();var second=new RoadGraph.Segment(first.end(),raw.end(),new RoadGraph.Edge(edge.id(),edge.owner(),first.end().id(),edge.end(),edge.out(),edge.in(),secondProfile,5,RoadGraph.Structure.GROUND).withAlignment(first.edge().alignment()));
        var host=RampMouths.layout(List.of(first,second)).alignments().get(0);
        for(double x:new double[]{40,140})for(int side:new int[]{-1,1}){
            var seed=mouth(firstProfile,side,1,null);var r=road(new Point3(x,64,side*9),new Point3(x+60,64,side*25),seed.ramp().profile());
            var ramp=new RampMouths.Alignment(List.of(r),r.ribbon(),r.edge().profile(),List.of(0.));
            var m=new RampMouths.Mouth(ramp,host,true,side,x,25,55);
            check(RampMouths.emergencyShoulder(m)==(x<100?side<0:side>0),"classification used the first work section instead of the mouth's local profile");
        }
    }
    private static double area(RoadEnvelope.Deck f){return Math.abs((f.b().x()-f.a().x())*(f.c().z()-f.a().z())-(f.b().z()-f.a().z())*(f.c().x()-f.a().x()))/2;}
    private static boolean contains(RoadEnvelope.Deck face,Point3 p){
        double d=face.ray(p.add(new Point3(0,.2,0)),new Point3(0,-1,0));return Double.isFinite(d)&&d<.4;
    }
    private static boolean contains(List<RoadEnvelope.Deck> paint,Point3 p){return paint.stream().anyMatch(f->contains(f,p));}
    private static void quad(List<RoadEnvelope.Deck> out,Point3 a,Point3 b,Point3 c,Point3 d){out.add(new RoadEnvelope.Deck(a,b,c,0,-1));out.add(new RoadEnvelope.Deck(a,c,d,0,-1));}
    /** Use the real source line definition as the expected position, independently of the new helper. */
    private static Point3 edge(RampMouths.Mouth mouth,double d){
        var row=mouth.hostAt(d);var profile=mouth.host().profileAt(row.length());double motor=RampMouths.motorEdge(profile,mouth.side());
        var line=RoadPaint.lines(profile).stream().min(Comparator.comparingDouble(l->Math.abs(l.x()-motor))).orElseThrow();
        return row.at(line.x()*mouth.host().profile().width()/profile.width()).add(new Point3(0,line.height(),0));
    }
    private static double sideDistance(RampMouths.Mouth m,double d,Point3 point){
        var row=m.hostAt(d);var delta=point.sub(edge(m,d));return m.side()*(delta.x()*row.rightX()+delta.z()*row.rightZ())/Math.hypot(row.rightX(),row.rightZ());
    }
    private static void paintScene(boolean emergency,boolean mirror,boolean left){
        var style=InterchangeLayout.Style.CLOVERLEAF;String label="emergency="+emergency+", mirror="+mirror+", left="+left;
        var roads=InterchangeLayout.place(style,new UUID(0,196),new Point3(0,64,0),.23,mirror,style.defaultLoops(),left,
                new InterchangeLayout.Options(6,emergency?CrossSection.RoadClass.HIGHWAY:CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.YELLOW,false)).roads();
        var full=RampMouths.layout(roads);
        var selected=full.mouths().stream().filter(m->m.start()&&!m.host().profile().roadClass().connector()&&m.opening()>15&&m.nose()>m.opening()+16).findFirst().orElseThrow(()->new AssertionError("No real narrowing ramp inspected: "+label));
        var pair=new ArrayList<>(selected.host().pieces());pair.addAll(selected.ramp().pieces());var geometry=RampMouths.layout(pair);
        var mouth=geometry.mouths().stream().filter(m->m.start()&&m.ramp().pieces().get(0).edge().alignment().equals(selected.ramp().pieces().get(0).edge().alignment())).findFirst().orElseThrow();
        var actual=new ArrayList<RoadEnvelope.Deck>();var rawHost=new ArrayList<RoadEnvelope.Deck>();
        double earlyArea=0,noseArea=0;int parts=0;
        try(var index=new SpatialRoads()){
            pair.forEach(index::install);index.epoch();
            for(var road:pair){
                var id=road.edge().id();var path=index.ribbon(id);var mesh=new JunctionFaces(path,road.edge().profile(),RoadPaint.strips(road,road.ribbon(),path),index.laneMasks(id),index.mouthPaint(id),index.goreMasks(id));
                for(var q:mesh.quads())if(q.layer()==JunctionFaces.Layer.PAINT)quad(actual,q.a(),q.b(),q.c(),q.d());
                for(var part:index.fixtures(id))if(part.surface()==RoadFixtures.Surface.ROAD_MARKING){var q=part.top();quad(actual,q.get(0),q.get(1),q.get(2),q.get(3));}
                if(mouth.host().pieces().contains(road))for(var p:RoadPaint.strips(road,road.ribbon(),road.ribbon()))quad(rawHost,p.a().at(p.left()),p.a().at(p.right()),p.b().at(p.right()),p.b().at(p.left()));
                for(var part:index.fixtures(id))if(part.surface()==RoadFixtures.Surface.ROAD_MARKING){
                    var v=part.top();var triangle=new RoadEnvelope.Deck(v.get(0),v.get(1),v.get(2),0,-1);var at=triangle.a().add(triangle.b()).add(triangle.c()).mul(1d/3);
                    double d=RampMouths.project(mouth.ramp().path(),at).station().length();
                    if(d>2&&d<mouth.opening()-2&&sideDistance(mouth,d,at)>.45)earlyArea+=area(triangle);
                    // On a narrow ordinary verge the inner edge first emerges less than
                    // two metres before the physical split. Check that real nose, not
                    // the still-overlapping pavement eight metres upstream. The .1m
                    // lateral margin lies outside the .18m host border stroke.
                    if(d>mouth.nose()-3&&d<mouth.nose()&&sideDistance(mouth,d,at)>.1)noseArea+=area(triangle);
                    parts++;
                }
            }
            check(parts>0,"Native merge guidance disappeared: "+label);
            check(emergency?earlyArea>.2:earlyArea<1e-7,"Opening has the wrong shoulder taper paint: "+label+", area="+earlyArea);
            check(noseArea>.05,"Nose guidance/fill disappeared with the shoulder decision: "+label+", area="+noseArea);
            for(int cycle=1;cycle<=3;cycle++){
                var dash=edge(mouth,cycle*3+.75);var gap=edge(mouth,cycle*3+2.25);
                check(contains(rawHost,gap),"The source solid edge was not inspected: "+label);
                check(contains(actual,dash),"Native guide dash missed the real host edge: "+label+", cycle="+cycle);
                check(!contains(actual,gap),"Old host solid line remains under the guide dash gap: "+label+", cycle="+cycle);
            }
        }
        paintScenes++;
    }
    private static void paint(){for(boolean emergency:new boolean[]{false,true})for(boolean mirror:new boolean[]{false,true})for(boolean left:new boolean[]{false,true})paintScene(emergency,mirror,left);}
    public static int run(){checks=paintScenes=0;policies();paint();return checks;}
    public static void main(String[] args){if(args.length>0){checks=paintScenes=0;paint();}else run();System.out.println("emergency shoulder checks="+checks+", paint scenes="+paintScenes);}
    private EmergencyShoulderGoreVerification(){}
}
