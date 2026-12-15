package com.sora.splineroads.graph;

import java.util.*;

/** Physical toll medians and direction-specific canopy names survive widening and construction slicing. */
public final class TollFeedbackVerification {
    private static int checks;
    private static final UUID OWNER=new UUID(7,20261205);
    private static void require(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    private static RoadGraph.Segment road(CrossSection profile){
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(-181.25,64,-91.5));
        var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(418.75,64,-91.5));
        var curve=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),OWNER,a.id(),b.id(),curve.out(),curve.in(),profile,5));
    }
    private static Map<String,double[]> spans(CrossSection profile){
        var result=new LinkedHashMap<String,double[]>();double x=-profile.width()/2;
        for(var b:profile.bands()){result.put(b.id(),new double[]{x,x+b.width()});x+=b.width();}
        return result;
    }
    private static CrossSection green(){
        var source=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("o6_green_walk")).findFirst().orElseThrow();
        return new CrossSection("toll_green_bypasses",1,source.bands().stream().map(b->b.kind()==CrossSection.Kind.SHOULDER?
            StandardSections.band(b.id(),CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,1.5):b).toList());
    }
    private static void fixedWidths(RoadGraph.Segment approach,CrossSection core){
        var profile=approach.edge().profile();var source=spans(profile);var target=spans(core);var ribbon=approach.ribbon();
        for(int i=0;i<=16;i++){
            var s=ribbon.station(ribbon.length()*i/16);
            double previous=Double.NEGATIVE_INFINITY;
            for(var band:profile.bands()){
                var bounds=source.get(band.id());
                double low=s.widening().offset(bounds[0]),high=s.widening().offset(bounds[1]);
                require(low>=previous-1e-7&&high>low,"toll bands stay ordered with positive width");previous=high;
                if(band.kind()==CrossSection.Kind.MOTOR||band.kind()==CrossSection.Kind.BUS||!target.containsKey(band.id()))continue;
                require(Math.abs(s.at(bounds[0]).distance(s.at(bounds[1]))-band.width())<1e-7,"toll preserves physical width of "+band.id());
            }
        }
        double coreAt=approach.edge().toll().zone()==TollStation.Zone.A?ribbon.length():0;
        var edge=ribbon.station(coreAt);
        for(var band:profile.bands()){
            if(band.kind()==CrossSection.Kind.MOTOR||band.kind()==CrossSection.Kind.BUS||!target.containsKey(band.id()))continue;
            var before=source.get(band.id());var after=target.get(band.id());
            require(Math.abs(edge.widening().offset(before[0])-after[0])<1e-7&&Math.abs(edge.widening().offset(before[1])-after[1])<1e-7,
                "fixed strip reaches matching core bounds including asymmetric toll groups");
        }
        for(var slice:RoadJunctions.workSections(approach,9.75)){
            var row=slice.ribbon().station(slice.ribbon().length()/2);
            for(var band:profile.bands())if(band.kind()!=CrossSection.Kind.MOTOR&&band.kind()!=CrossSection.Kind.BUS&&target.containsKey(band.id())){
                var bound=source.get(band.id());
                require(Math.abs(row.at(bound[1]).distance(row.at(bound[0]))-band.width())<1e-7,"construction slices retain separator width");
            }
        }
        for(var part:Streetscape.parts(approach,ribbon,List.of()))if(part.surface()==RoadFixtures.Surface.CONCRETE&&Math.abs(part.width()-.2)<1e-8){
            require(Math.abs(part.startRight().distance(new Point3(0,0,0))-1)<1e-7&&Math.abs(part.endRight().distance(new Point3(0,0,0))-1)<1e-7,
                "planter kerbstones retain physical thickness on widening and narrowing toll fans");
        }
    }
    private static void medians(){
        for(boolean mirror:new boolean[]{false,true})for(boolean shrinking:new boolean[]{false,true}){
            var host=road(mirror?StandardSections.mirror(green()):green());var c=InlineStation.defaults(host);
            var f=new TollStation.Direction(c.forward().a(),c.forward().b(),shrinking?0:1,shrinking?1:3);
            var r=new TollStation.Direction(c.backward().a(),c.backward().b(),0,shrinking?1:2);
            var cfg=new TollStation.Config("测试收费站",c.twoWay(),c.reverse(),c.left(),c.highway(),f,r,3,c.lane(),4,6);
            var plan=InlineStation.insert(host,300,cfg);var core=plan.get(2).edge().profile();
            fixedWidths(plan.get(1),core);fixedWidths(plan.get(3),core);
        }
        var c=new TollStation.Config("独立站",true,false,false,false,new TollStation.Direction(2,2,1,3),new TollStation.Direction(3,3,0,2),3,4,4,6);
        var plan=TollStation.plan(road(c.section(TollStation.Zone.A)),c);
        fixedWidths(plan.get(0),plan.get(1).edge().profile());fixedWidths(plan.get(2),plan.get(1).edge().profile());
    }
    private static void labels(){
        for(boolean twoWay:new boolean[]{false,true})for(boolean reversed:new boolean[]{false,true})for(boolean left:new boolean[]{false,true}){
            int mask=twoWay?3:1;
            var c=new TollStation.Config("入口收费站",twoWay,reversed,left,false,new TollStation.Direction(2,2,1,2),new TollStation.Direction(2,2,0,2),mask,4,4,6);
            var plan=TollStation.plan(road(c.section(TollStation.Zone.A)),c);var core=plan.get(1);
            var model=TollFurniture.build(core,core.ribbon());
            var labels=model.signs().stream().filter(v->v.text().equals(c.name())).toList();
            require(labels.size()==(twoWay?2:1),"one station-name plate per charged incoming carriageway");
            require(model.signs().stream().allMatch(s->s.visible()>=256),"station and lane text remains visible to 256 m");
            var axis=TollStation.coreCenter(core);var all=spans(core.edge().profile());
            for(int direction:c.order()){
                double low=Double.POSITIVE_INFINITY,high=Double.NEGATIVE_INFINITY;
                for(var e:all.entrySet())if(e.getKey().startsWith("lane_"+direction+"_")){low=Math.min(low,e.getValue()[0]-.6);high=Math.max(high,e.getValue()[1]+.6);}
                double center=(low+high)/2;double side=c.reversed(direction)?1:-1;
                var incoming=labels.stream().filter(label->side*(label.center().x()-axis.center().x())>5.8).toList();
                require(incoming.size()==1,"name is on arriving roof edge only");
                var label=incoming.get(0);
                require(Math.abs(label.center().z()-axis.center().z()-center)<1e-7,"name is centred above its own carriageway");
                require(Math.abs(label.width()-Math.min(11.6,high-low-.8))<1e-7,"name board fits its own canopy");
            }
            var split=RoadJunctions.workSections(core,3.25);
            var divided=split.stream().flatMap(s->TollFurniture.build(s,s.ribbon()).signs().stream()).toList();
            require(divided.size()==model.signs().size(),"sliced core does not duplicate or lose canopy text");
            for(var piece:split)require(TollStation.coreCenter(piece).center().distance(axis.center())<1e-7,"selection centre survives core construction slices");
        }
        var c=new TollStation.Config("单侧收费",true,false,false,false,new TollStation.Direction(2,2,1,1),new TollStation.Direction(2,2,1,1),1,4,4,6);
        var core=TollStation.plan(road(c.section(TollStation.Zone.A)),c).get(1);
        var signs=TollFurniture.build(core,core.ribbon()).signs();
        require(signs.stream().filter(v->v.text().equals(c.name())).count()==1,"unbilled carriageway has no floating station name");
        require(c.withName("新站名").section(TollStation.Zone.CORE).equals(c.section(TollStation.Zone.CORE)),"quick rename preserves physical station configuration");
        var blank=new RoadGraph.Segment(core.start(),core.end(),core.edge().withToll(new TollStation.Piece(c.withName(""),TollStation.Zone.CORE,0,1)));
        require(TollFurniture.build(blank,blank.ribbon()).parts().equals(TollFurniture.build(core,core.ribbon()).parts()),"clearing station name preserves canopy plaque geometry");
    }
    private static void approachClearance(){
        for(boolean reverse:new boolean[]{false,true})for(int width:new int[]{4,5,7}){
            double clear=width==7?10:6;
            var lanes=new TollStation.Direction(2,2,2,1);
            var config=new TollStation.Config("云川",false,reverse,false,false,lanes,lanes,1,4,width,clear);
            var core=TollStation.plan(road(config.section(TollStation.Zone.A)),config).get(1);
            var axis=TollStation.coreCenter(core).center();
            var model=TollFurniture.build(core,core.ribbon());
            var spans=spans(core.edge().profile());
            var gates=TollFurniture.gates(core);
            require(gates.size()==3,"one boom per lane");
            int flow=reverse?-1:1;
            for(var gate:gates){
                double[] lane=spans.get(gate.lane());
                double center=(lane[0]+lane[1])/2;
                double x=axis.z()+center;
                var sign=model.signs().stream().filter(p->!p.text().equals(config.name())&&Math.abs(p.center().z()-x)<1e-7).findFirst().orElseThrow();
                boolean etc=center*flow<=1e-7;
                require(sign.text().equals(etc?"ETC":"人工"),"label follows lane type and direction");
                double upstream=(axis.x()-sign.center().x())*flow;
                require(etc?upstream>8&&upstream<9:upstream>5.8&&upstream<6.2,"reader arch ahead of manual header");
                require(Math.abs(gate.pivot().x()-axis.x()-flow*2.775)<1e-6
                    &&Math.abs(gate.pivot().z()-x+flow*(width+1.2)/2)<1e-7
                    &&Math.abs(gate.pivot().y()-axis.y()-1.5)<1e-7,"Test 1 boom hinge retained");
                for(var part:model.parts()){
                    var corners=new ArrayList<>(part.bottom());corners.addAll(part.top());
                    if(corners.stream().allMatch(p->p.y()>=axis.y()+clear-1e-7))continue;
                    require(corners.stream().allMatch(p->p.z()<=axis.z()+lane[0]+1e-7)
                        ||corners.stream().allMatch(p->p.z()>=axis.z()+lane[1]-1e-7),
                        "all solid and cosmetic equipment below clearance stays on splitters "+part);
                }
            }
        }
    }
    public static int run(){checks=0;medians();labels();approachClearance();return checks;}
    public static void main(String[] args){System.out.println("TollFeedbackVerification: "+run()+" checks passed");}
    private TollFeedbackVerification(){}
}
