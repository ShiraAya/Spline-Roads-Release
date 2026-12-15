package com.sora.splineroads.graph;

import java.util.*;

/** Roadside geometry, edge paint, and topology-derived planted sign supports. */
public final class RoadSectionFeedbackVerification {
    private static int checks;
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);checks++;}
    private static CrossSection preset(String id){return StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals(id)).findFirst().orElseThrow();}
    private static RoadGraph.Segment road(CrossSection p,Point3 a,Point3 b){
        var start=new RoadGraph.Node(UUID.randomUUID(),a);var end=new RoadGraph.Node(UUID.randomUUID(),b);var curve=RoadCurve.line(a,b);
        return new RoadGraph.Segment(start,end,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,7),start.id(),end.id(),curve.out(),curve.in(),p,5));
    }
    private static double center(CrossSection p,String id){
        double x=-p.width()/2;for(var b:p.bands()){if(b.id().equals(id))return x+b.width()/2;x+=b.width();}throw new AssertionError(id);
    }
    private static CrossSection.Band band(String id,CrossSection.Kind k,CrossSection.Flow d,double w){return StandardSections.band(id,k,d,w);}
    static CrossSection divided(boolean cycle,boolean asym){
        var bands=new ArrayList<CrossSection.Band>();
        bands.add(band("left_walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,asym?5:3));
        if(cycle){
            bands.add(band("left_unrelated_green",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,1));
            bands.add(band("left_cycle",CrossSection.Kind.CYCLE,CrossSection.Flow.REVERSE,2.5));
            bands.add(band("left_green",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,2));
        }
        bands.add(band("reverse0",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4));
        bands.add(band("reverse1",CrossSection.Kind.BUS,CrossSection.Flow.REVERSE,4));
        bands.add(band("center_green",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,3));
        bands.add(band("forward0",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4));
        bands.add(band("forward1",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4));
        if(cycle){
            bands.add(band("right_green",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,2));
            bands.add(band("right_cycle",CrossSection.Kind.CYCLE,CrossSection.Flow.FORWARD,2.5));
            bands.add(band("right_unrelated_green",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,1));
        }
        bands.add(band("right_walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3));
        return new CrossSection("divided_feedback",1,bands);
    }
    private static void profiles(){
        var emergency=StandardSections.Component.EMERGENCY.create("emergency",CrossSection.RoadClass.HIGHWAY);
        check(emergency.kind()==CrossSection.Kind.SHOULDER&&emergency.direction()==CrossSection.Flow.NONE&&emergency.width()==3.5&&emergency.height()==0,
                "Emergency component must retain saved shoulder/routing semantics at its usable default width");
        check(emergency.material().equals("splineroads:road/asphalt"),"Emergency component must have paved material");
        check(StandardSections.Component.SHOULDER.create("shoulder",CrossSection.RoadClass.ORDINARY).width()==1.5,"Shoulder and emergency component defaults are distinct");
        for(var id:List.of("o2_yellow","o6_green","o4_rail","o2_dashed","o2_one")){
            var base=preset(id);var original=LaneTapers.lanes(base);
            for(var mode:List.of(StandardSections.Roadside.CURB,StandardSections.Roadside.CURB_SHOULDER)){
                var p=StandardSections.roadside(base,mode);var lanes=LaneTapers.lanes(p);
                check(lanes.size()==original.size()&&lanes.stream().allMatch(l->l.width()==base.roadClass().laneWidth),"Curb choice changed traffic lane count or width: "+id);
                check(p.bands().stream().filter(b->b.kind()==CrossSection.Kind.CURB).count()==2,"Both outside edges need actual curbs: "+id);
                check(p.bands().stream().filter(b->b.kind()==CrossSection.Kind.CURB).allMatch(b->b.height()==.2&&b.width()==.5&&b.material().equals("minecraft:smooth_stone")),"Curb shape/texture missing");
                check(StandardSections.ALL.stream().anyMatch(v->v.section().equals(p)),"Roadside variant missing from the library");
                var r=road(p,new Point3(0,64,0),new Point3(32,66,8));var ribbon=r.ribbon();var decks=RoadEnvelope.decks(ribbon,p,5);
                for(var b:p.bands())if(b.kind()==CrossSection.Kind.CURB){
                    double x=center(p,b.id());var row=ribbon.station(12);var at=row.at(x);var top=at.add(new Point3(0,b.height(),0));
                    var origin=top.add(new Point3(0,10,0));double hit=decks.stream().mapToDouble(d->d.ray(origin,new Point3(0,-1,0))).min().orElseThrow();
                    check(Math.abs(hit-10)<1e-7,"Curb's collision top differs from its visible 20 cm rise");
                    check(Math.abs(RoadEnvelope.bandBottom(b)+RoadEnvelope.THICKNESS)<1e-8,"Raised curb underside detached from road foundation");
                    check(RoadPaint.lines(p).stream().noneMatch(l->Math.abs(l.x()-x)<b.width()/2&&Math.abs(l.height()-b.height())<1e-7),"Paint is on top of the stone curb");
                }
                if(mode==StandardSections.Roadside.CURB_SHOULDER)
                    check(p.bands().stream().filter(b->b.kind()==CrossSection.Kind.SHOULDER&&b.width()==1.5).count()==2,"Separate paved shoulders missing");
            }
        }
        var mixed=new ArrayList<>(StandardSections.roadside(CrossSection.TWO_LANE,StandardSections.Roadside.CURB).bands());
        mixed.add(band("walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3));
        var p=new CrossSection("curb_and_walk",1,mixed);var r=road(p,new Point3(0,64,0),new Point3(48,64,0));
        var lowered=r.ribbon().withCrossingRange(p,15,19,x->true);
        for(var b:p.bands())if(b.raisedPaving()){
            double x=center(p,b.id());check(Math.abs(lowered.band(lowered.station(17),x).center().y()+b.height()-64)<1e-8,"Curb must lower with adjacent pedestrian crossing");
        }
    }
    private static void curbContacts(){
        for(boolean flipped:new boolean[]{false,true}){
            var curb=new CrossSection.Band("curb",CrossSection.Kind.CURB,CrossSection.Flow.NONE,.5,0,"minecraft:smooth_stone");
            var motor=band("drive",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4);
            var p=new CrossSection("flush_curb",1,flipped?List.of(motor,curb):List.of(curb,motor));
            var r=road(p,new Point3(0,64,0),new Point3(48,64,0));var decks=RoadEnvelope.decks(r.ribbon(),p,5);
            var at=r.ribbon().station(20);var c=at.at(center(p,"curb"));var lane=at.at(center(p,"drive"));
            check(decks.stream().filter(d->d.containsXZ(c)).allMatch(d->d.contact()==RoadEnvelope.Contact.SIDEWALK),"Flush curb loses its own contact classification");
            check(decks.stream().filter(d->d.containsXZ(lane)).allMatch(d->d.contact()==RoadEnvelope.Contact.ORDINARY),"Flush curb must not classify the adjacent traffic lane as sidewalk");
        }
        var p=StandardSections.roadside(preset("o2_yellow"),StandardSections.Roadside.CURB);
        var node=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,64,0));var arms=new ArrayList<RoadJunctions.Arm>();
        for(var d:List.of(new Point3(-80,64,0),new Point3(80,64,0),new Point3(0,64,80))){
            var end=new RoadGraph.Node(UUID.randomUUID(),d);var curve=RoadCurve.line(node.position(),d);
            var r=new RoadGraph.Segment(node,end,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,7),node.id(),end.id(),curve.out(),curve.in(),p,5));
            arms.add(RoadJunctions.Arm.at(r,node));
        }
        check(JunctionMarkings.throughWalks(arms).isEmpty(),"Curbs alone cannot invent a pedestrian crossing across a side street");
    }
    private static void paint(){
        for(var id:List.of("o2_yellow","o6_green","o4_rail")){
            var plain=preset(id);var walked=preset(id+"_walk");
            for(int side:new int[]{-1,1}){
                double x=side*(plain.width()/2-.2);
                check(RoadPaint.lines(plain).stream().filter(l->Math.abs(l.x()-x)<1e-8).count()==1,"Plain shoulder outer stripe should not duplicate");
                check(RoadPaint.lines(walked).stream().filter(l->Math.abs(l.x()-x)<1e-8&&l.height()==0&&l.standard().pattern()==RoadPaint.Pattern.WHITE).count()==1,
                        "Sidewalk swallowed the adjacent narrow-verge edge line: "+id);
            }
        }
        var bands=List.of(band("walkL",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3),band("drive",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4),band("walkR",CrossSection.Kind.WALK,CrossSection.Flow.NONE,2));
        var direct=new CrossSection("direct_walk",1,bands);
        check(RoadPaint.lines(direct).size()==2&&RoadPaint.lines(direct).stream().allMatch(l->l.height()==0),"Direct motor/sidewalk edges require two white lines on motor level");
        var host=road(preset("o6_green_walk"),new Point3(0,64,0),new Point3(400,64,0));
        var built=InlineStation.insert(host,200,InlineStation.defaults(host));
        var approach=built.get(1);var path=approach.ribbon();var stripes=RoadPaint.strips(approach,path,path);
        for(int side:new int[]{-1,1}){
            double expected=side*(preset("o6_green").width()/2-.2);var at=path.station(0).at(expected);
            check(stripes.stream().anyMatch(s->s.a().center().distance(at)<1e-6),"Toll edge does not meet the host's narrow verge stripe");
        }
    }
    private static void seats(){
        for(boolean cycle:new boolean[]{false,true})for(boolean asym:new boolean[]{false,true})for(boolean mirror:new boolean[]{false,true}){
            var raw=divided(cycle,asym);var p=mirror?StandardSections.mirror(raw):raw;
            for(var flow:List.of(CrossSection.Flow.FORWARD,CrossSection.Flow.REVERSE)){
                var seats=JunctionSignSeats.preferred(p,flow);var first=seats.get(0);
                String id=cycle?(flow==CrossSection.Flow.FORWARD?"right_green":"left_green"):"center_green";
                check(Math.abs(first.lateral()-center(p,id))<1e-8,"Sign support priority ignores motor/cycle adjacency or asymmetric centre");
                check(first.median()!=cycle,"Median artwork flag is wrong");
                if(cycle)check(seats.get(1).median()&&Math.abs(seats.get(1).lateral()-center(p,"center_green"))<1e-8,"Centre green must be the second choice");
                check(seats.size()==(cycle?2:1),"Outer unrelated landscaping must not count as a separating green strip");
            }
        }
        var p=divided(true,true);var center=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,64,0));var roads=new ArrayList<RoadGraph.Segment>();
        for(var d:List.of(new Point3(150,64,0),new Point3(-150,64,0),new Point3(0,64,150),new Point3(0,64,-150))){
            var end=new RoadGraph.Node(UUID.randomUUID(),d);var curve=RoadCurve.line(center.position(),d);
            roads.add(new RoadGraph.Segment(center,end,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,7),center.id(),end.id(),curve.out(),curve.in(),p,5)));
        }
        var hub=RoadJunctions.hub(center,roads);
        for(var sign:hub.furniture())if(sign.key().slot()==JunctionFurniture.ADVANCE){
            var r=roads.stream().filter(s->s.edge().id().equals(sign.road())).findFirst().orElseThrow();var row=r.ribbon().station(Gantries.project(r.ribbon(),sign.foot()));
            var delta=sign.foot().sub(row.center());double lateral=delta.x()*row.rightX()+delta.z()*row.rightZ();
            check(Math.abs(lateral-center(p,"left_green"))<1e-6,"Generated junction sign not on incoming motor/cycle separator");
        }
        var index=new TurnLightSeats();var r=road(p,new Point3(0,64,0),new Point3(100,64,0));
        Point3 a=new Point3(0,.27,6),b=new Point3(100,.27,6),c=new Point3(100,.27,8),d=new Point3(0,.27,8);
        var form=new RoadForm(UUID.randomUUID(),RoadForm.Kind.CLASSIC_ARM,List.of(new RoadForm.Row(new Point3(0,0,0),0,1,p.width()),new RoadForm.Row(new Point3(100,0,0),0,1,p.width())),
                List.of(new RoadForm.Face(a,b,c,0xffffff,RoadForm.Layer.SOIL),new RoadForm.Face(a,c,d,0xffffff,RoadForm.Layer.SOIL)));
        index.add(new RoadGraph.Segment(r.start(),r.end(),r.edge().withForm(form)));
        var moved=index.nearest(new Point3(50,64.4,4.5),new Point3(0,0,1),RoadForm.Layer.SOIL,5);
        check(moved!=null&&moved.z()>6&&moved.z()<8&&Math.abs(moved.y()-64.27)<1e-8,"Saved planted support must follow the moved soil strip");
        check(index.nearest(new Point3(50,74.4,4.5),new Point3(0,0,1),RoadForm.Layer.SOIL,5)==null,"Separate elevated road must not steal a sign's ground");
    }
    public static int run(){checks=0;profiles();curbContacts();paint();seats();return checks;}
    public static void main(String[] args){System.out.println("Road section feedback: "+run()+" checks passed");}
    private RoadSectionFeedbackVerification(){}
}
