package com.sora.splineroads.graph;

import java.util.*;

/** Quick text edits preserve every authored pose, mount and non-text control. */
public final class SignTextVerification {
    private static int checks;
    private static final UUID OWNER=new UUID(12,20261205);
    private static void require(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static void rejects(Runnable operation,String message){
        boolean rejected=false;try{operation.run();}catch(IllegalArgumentException expected){rejected=true;}
        require(rejected,message);
    }
    private static RoadGraph.Segment road(){
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(-32,64,-17));
        var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(368,64,-17));
        var curve=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),OWNER,a.id(),b.id(),curve.out(),curve.in(),CrossSection.TWO_LANE,5));
    }
    private static RoadGraph.Segment with(RoadGraph.Segment road,Gantries.Gantry sign){
        return new RoadGraph.Segment(road.start(),road.end(),road.edge().withGantries(List.of(sign)));
    }
    private static Gantries.Gantry sign(RoadGraph.Segment road,Gantries.Kind kind,boolean reverse){
        return new Gantries.Gantry(UUID.randomUUID(),road.ribbon().station(30).center(),6.2,kind,reverse,"城西","West",240)
            .withPose(new FacilityTransform.Pose(new Point3(1.25,2.5,-3.75),7));
    }
    private static void ordinary(){
        var road=road();var original=sign(road,Gantries.Kind.SIGN,false);var fields=SignText.fields(original,road.edge().profile());
        require(fields.size()==2&&fields.get(0).key().equals("main")&&fields.get(1).key().equals("sub"),"ordinary sign exposes main and secondary fields");
        var changed=SignText.update(original,SignText.validate(fields,Map.of("main","  新城区  ","sub","New City")));
        require(changed.text().equals("新城区")&&changed.secondary().equals("New City"),"text validation trims submitted values");
        require(original.pose().equals(changed.pose())&&original.anchor().equals(changed.anchor())&&original.viewDistance()==changed.viewDistance(),"text edit keeps full placement and render range");
        require(SignText.sameGeometry(with(road,original),with(road,changed)),"ordinary text recognised as geometry preserving");
        require(Gantries.frameParts(original,road.ribbon(),road.edge().profile(),false).equals(Gantries.frameParts(changed,road.ribbon(),road.edge().profile(),false)),"ordinary text retains exact support and plate parts");
        var moved=changed.withPose(new FacilityTransform.Pose(new Point3(1.3,2.5,-3.75),7));
        require(!SignText.sameGeometry(with(road,original),with(road,moved)),"text-only fast path rejects offset change");
        var rotated=changed.withPose(new FacilityTransform.Pose(original.pose().offset(),8));
        require(!SignText.sameGeometry(with(road,original),with(road,rotated)),"text-only fast path rejects rotation change");
        var hidden=Gantries.visibility(original,true);var renamedHidden=SignText.update(hidden,Map.of("main","保留隐藏"));
        require(Gantries.hidden(renamedHidden)&&SignText.sameGeometry(with(road,hidden),with(road,renamedHidden)),"renaming a hidden sign keeps its visibility");
        require(!SignText.sameGeometry(with(road,original),with(road,renamedHidden)),"text-only fast path rejects visibility change");
        require(SignText.fields(sign(road,Gantries.Kind.FRAME,false),road.edge().profile()).isEmpty()&&SignText.fields(sign(road,Gantries.Kind.LANE,false),road.edge().profile()).isEmpty(),"textless equipment is not offered as an editable sign");
    }
    private static void speeds(){
        var road=road();
        for(boolean reverse:new boolean[]{false,true}){
            var flow=reverse?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
            var lane=road.edge().profile().bands().stream().filter(b->b.direction()==flow&&b.kind()==CrossSection.Kind.MOTOR).findFirst().orElseThrow();
            var original=sign(road,Gantries.Kind.SPEED,reverse);
            original=SignText.content(original,original.text(),original.secondary(),Map.of(lane.id(),new Gantries.LanePanel("小型车","Cars","90","50",true)),original.legends());
            var fields=SignText.fields(original,road.edge().profile());String prefix="lane/"+lane.id()+"/";
            require(fields.size()==4&&fields.stream().allMatch(f->f.key().startsWith(prefix)),"speed editor uses only the selected traffic direction");
            var changed=SignText.update(original,SignText.validate(fields,Map.of(prefix+"maximum","100",prefix+"minimum","",prefix+"vehicle","客车")));
            var panel=changed.panel(lane.id());
            require(panel.maximum().equals("100")&&panel.minimum().isEmpty()&&panel.vehicle().equals("客车")&&panel.translation().equals("Cars")&&panel.closed(),"speed edit preserves untouched translation and closed-lane status");
            require(changed.pose().equals(original.pose())&&SignText.sameGeometry(with(road,original),with(road,changed)),"speed text preserves placement");
            require(Gantries.frameParts(original,road.ribbon(),road.edge().profile(),false).equals(Gantries.frameParts(changed,road.ribbon(),road.edge().profile(),false)),"speed text retains exact physical plates");
            var reopened=SignText.content(changed,changed.text(),changed.secondary(),Map.of(lane.id(),new Gantries.LanePanel(panel.vehicle(),panel.translation(),panel.maximum(),panel.minimum(),false)),changed.legends());
            require(!SignText.sameGeometry(with(road,original),with(road,reopened)),"text-only path rejects lane state changes");
            for(String bad:List.of("-1","1.5","1200","速"," 80"))rejects(()->SignText.validate(fields,Map.of(prefix+"maximum",bad)),"invalid speed rejected: "+bad);
            require(SignText.validate(fields,Map.of(prefix+"maximum","0",prefix+"minimum","999")).size()==2,"zero and three-digit speed strings remain accepted");
        }
    }
    private static void branches(){
        var road=road();
        var branch=new GuideSigns.Branch("generated:left",-1,GuideSigns.Form.DIRECT,"");
        var secondary=new GuideSigns.Branch("generated:right",1,GuideSigns.Form.DIRECT,"");
        for(var kind:List.of(Gantries.Kind.INTERSECTION,Gantries.Kind.FORK,Gantries.Kind.JUNCTION,Gantries.Kind.EXIT)){
            var authored=sign(road,kind,false);
            var displayed=authored.withRoutes(List.of(branch,secondary));
            if(kind==Gantries.Kind.FORK)displayed=displayed.withPost(authored.anchor(),new Gantries.ForkPost(1,0,false));
            var fields=SignText.fields(displayed,road.edge().profile());
            require(fields.stream().anyMatch(f->f.key().equals(branch.id()+"/MAIN")&&f.value().equals("城西")),"generated primary route exposes inherited main text");
            var edit=SignText.validate(fields,Map.of(branch.id()+"/ROAD","绕城路"));
            var changed=SignText.update(authored,edit,displayed);
            require(changed.routes().equals(authored.routes())&&changed.pose().equals(authored.pose())&&Objects.equals(changed.post(),authored.post()),"saving text retains authored shape and does not bake derived route placement");
            require(changed.legend(branch.id()).get(GuideSigns.Field.MAIN).equals("城西")&&changed.legend(branch.id()).get(GuideSigns.Field.SUB).equals("West"),"editing another generated field preserves inherited main and secondary text");
            require(changed.legend(branch.id()).get(GuideSigns.Field.ROAD).equals("绕城路"),"edited generated branch field applied");
            require(changed.legend(secondary.id()).equals(authored.legend(secondary.id())),"unrelated branch remains unchanged");
            require(SignText.sameGeometry(with(road,authored),with(road,changed)),"derived-route fallback edit is text-only");
            var overlay=SignText.overlay(with(road,displayed),with(road,changed)).edge().gantries().get(0);
            require(overlay.routes().equals(displayed.routes())&&Objects.equals(overlay.post(),displayed.post())&&overlay.pose().equals(displayed.pose()),"render overlay retains derived routes, mount and pose");
            require(Gantries.frameParts(displayed,road.ribbon(),road.edge().profile(),false).equals(Gantries.frameParts(overlay,road.ribbon(),road.edge().profile(),false)),"render overlay changes no physical board geometry");
            var cleared=SignText.update(changed,Map.of(branch.id()+"/MAIN",""),overlay);
            require(cleared.legend(branch.id()).get(GuideSigns.Field.MAIN).isEmpty()&&cleared.legend(branch.id()).get(GuideSigns.Field.SUB).equals("West"),"explicit blank main text does not erase another field");
            var legend=changed.legend(branch.id());
            var toggled=changed.withLegends(Map.of(branch.id(),new GuideSigns.Legend(legend.words(),!legend.number(),legend.roadName(),legend.exit(),legend.distance())));
            require(!SignText.sameGeometry(with(road,changed),with(road,toggled)),"text-only path rejects layout toggle");
            if(kind==Gantries.Kind.JUNCTION)require(fields.stream().filter(f->f.key().startsWith(GuideSigns.HEADER+"/")).count()==2&&fields.stream().noneMatch(f->f.key().equals(branch.id()+"/EXIT")),"junction header fields remain shared rather than duplicated per branch");
        }
    }
    private static void nodeWords(){
        var road=road();var key=new JunctionFurniture.Key(road.edge().startPort(),JunctionFurniture.ADVANCE);
        var original=new JunctionFurniture.Edit(new Point3(2.5,1,-4),true,Map.of("main","旧名字","sub","Old"),11);
        var before=new RoadGraph.Segment(road.start().withFurniture(key,original),road.end(),road.edge());
        var changed=SignText.update(original,Map.of("main","新名字"));
        var after=new RoadGraph.Segment(before.start().withFurniture(key,changed),road.end(),road.edge());
        require(changed.offset().equals(original.offset())&&changed.hidden()&&changed.rotation()==11&&changed.words().get("sub").equals("Old"),"node sign edit preserves position, rotation, visibility and other words");
        require(SignText.sameGeometry(before,after)&&SignText.sameGeometry(after,before),"node text can use fast path in save and undo directions");
        for(var bad:List.of(new JunctionFurniture.Edit(new Point3(2.6,1,-4),true,changed.words(),11),new JunctionFurniture.Edit(original.offset(),false,changed.words(),11),new JunctionFurniture.Edit(original.offset(),true,changed.words(),12)))
            require(!SignText.sameGeometry(before,new RoadGraph.Segment(before.start().withFurniture(key,bad),road.end(),road.edge())),"node geometry changes rejected from text-only path");
        var fresh=new RoadGraph.Segment(road.start().withFurniture(key,SignText.update(JunctionFurniture.Edit.DEFAULT,Map.of("main","首次编辑"))),road.end(),road.edge());
        require(SignText.sameGeometry(road,fresh)&&SignText.sameGeometry(fresh,road),"adding and undoing a first text override does not alter geometry");
    }
    private static void limitsAndToll(){
        var road=road();var fields=SignText.fields(sign(road,Gantries.Kind.SIGN,false),road.edge().profile());
        String supplementary="🚏".repeat(128);
        require(SignText.validate(fields,Map.of("main",supplementary)).get("main").equals(supplementary),"Unicode limit counts code points rather than UTF-16 halves");
        rejects(()->SignText.validate(fields,Map.of("main",supplementary+"甲")),"overlength supplementary text rejected");
        rejects(()->SignText.validate(fields,Map.of("main","换\n行")),"control characters rejected");
        rejects(()->SignText.validate(fields,Map.of("not-a-field","文字")),"unknown fields rejected");
        var nullText=new HashMap<String,String>();nullText.put("main",null);rejects(()->SignText.validate(fields,nullText),"null text rejected");
        var excess=new HashMap<String,String>();for(int i=0;i<129;i++)excess.put("field"+i,"");rejects(()->SignText.validate(fields,excess),"oversized field map rejected");
        for(boolean twoWay:new boolean[]{false,true}){
            var c=new TollStation.Config("原收费站",twoWay,false,false,false,new TollStation.Direction(2,2,1,1),new TollStation.Direction(2,2,1,1),twoWay?3:1,4,4,6);
            var pieces=TollStation.plan(road,c);
            require(SignText.fields(c).equals(List.of(new SignText.Field("name","收费站名称",c.name(),40))),"toll tool exposes a bounded station name field");
            require(SignText.validate(SignText.fields(c),Map.of("name","🚏".repeat(40))).get("name").codePointCount(0,80)==40,"station accepts forty supplementary codepoints");
            rejects(()->SignText.validate(SignText.fields(c),Map.of("name","站".repeat(41))),"station rejects overlong name");
            for(var part:pieces){
                var p=part.edge().toll();var renamed=new RoadGraph.Segment(part.start(),part.end(),part.edge().withToll(new TollStation.Piece(c.withName(""),p.zone(),p.from(),p.to(),p.inline(),p.approachA())));
                require(SignText.sameGeometry(part,renamed)&&SignText.sameGeometry(renamed,part),"clearing or restoring a toll name is text-only for every zone");
                require(TollFurniture.build(part,part.ribbon()).parts().equals(TollFurniture.build(renamed,renamed.ribbon()).parts()),"blank/nonblank station names leave exact same physical plaques");
            }
        }
    }
    public static int run(){checks=0;ordinary();speeds();branches();nodeWords();limitsAndToll();return checks;}
    public static void main(String[] args){System.out.println("SignTextVerification: "+run()+" checks passed");}
    private SignTextVerification(){}
}
