package com.sora.splineroads.graph;

import java.util.*;

/** Pose changes must move text, mesh and collision as one rigid fixture. */
public final class FacilityTransformVerification {
    private static int checks;
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);checks++;}
    private static void near(Point3 actual,Point3 expected,String message){check(actual.distance(expected)<1e-7,message);}
    private static void partCorners(RoadFixtures.Part before,RoadFixtures.Part after,Point3 origin,FacilityTransform.Pose pose){
        for(var p:before.bottom()){
            var moved=FacilityTransform.around(p,origin,pose.rotation(),pose.offset());
            check(after.bottom().stream().anyMatch(q->q.distance(moved)<1e-7),"Every fixture base corner follows the same pose");
        }
        for(var p:before.top()){
            var moved=FacilityTransform.around(p,origin,pose.rotation(),pose.offset());
            check(after.top().stream().anyMatch(q->q.distance(moved)<1e-7),"Every fixture top corner follows the same pose");
        }
        check(before.solid()==after.solid()&&before.surface()==after.surface()&&before.curbPost()==after.curbPost(),"Pose preserves collision/material tags");
    }
    private static void gantries(){
        var path=RoadRibbon.of(RoadCurve.line(new Point3(-36,12,-17),new Point3(64,12,-17)));
        var profile=CrossSection.TWO_LANE;var at=path.station(42).center();
        for(var kind:Gantries.Kind.values()){
            var base=new Gantries.Gantry(UUID.randomUUID(),at,5.6,kind,false,"中山路","Zhongshan Road",256)
                .withRoutes(List.of(GuideSigns.THROUGH)).withLegends(Map.of("through",GuideSigns.Legend.EMPTY.with(GuideSigns.Field.MAIN,"市区")));
            if(kind==Gantries.Kind.FORK)base=base.withPost(at,new Gantries.ForkPost(0,-1,false));
            var parts=Gantries.frameParts(base,path,profile,false);var texts=Gantries.inscriptions(base,path,profile);var faces=Gantries.symbols(base,path,profile);
            check(!parts.isEmpty(),"Every gantry kind has test geometry");
            for(int step:new int[]{0,1,6,13,23}){
                var pose=new FacilityTransform.Pose(new Point3(2,1.25,-3),step);var changed=base.withPose(pose);
                var moved=Gantries.frameParts(changed,path,profile,false);
                check(moved.size()==parts.size(),"Rotation preserves fixture piece count");
                for(int i=0;i<parts.size();i++)partCorners(parts.get(i),moved.get(i),at,pose);
                var movedTexts=Gantries.inscriptions(changed,path,profile);check(movedTexts.size()==texts.size(),"Rotation retains every text field");
                for(int i=0;i<texts.size();i++){
                    var old=texts.get(i);var next=movedTexts.get(i);
                    near(next.center(),FacilityTransform.around(old.center(),at,step,pose.offset()),"Text sits on transformed plate");
                    check(Math.abs(next.yaw()-old.yaw()-Math.toRadians(step*15))<1e-9,"Text turns with plate");
                }
                var movedFaces=Gantries.symbols(changed,path,profile);check(movedFaces.size()==faces.size(),"Graphic symbols retained");
                for(int i=0;i<faces.size();i++)near(movedFaces.get(i).a(),FacilityTransform.around(faces.get(i).a(),at,step,pose.offset()),"Graphic aligns with transformed plate");
                check(changed.withLegends(base.legends()).withRoutes(base.routes()).withBranches(base.branches()).translate(new Point3(1,0,0),false).pose().equals(pose),"Text, route and road edits retain manual pose");
                near(Gantries.foot(changed,path),at.add(pose.offset()),"Pick anchor includes saved pose");
            }
        }
    }
    private static void signals(){
        var foot=new Point3(-8,70,19);var origin=new Point3(-2,76.8,19);var port=UUID.randomUUID();
        var clock=new TrafficSignals(true,20,3,1,0,Map.of(port,new TrafficSignals.Mount(0,12)));
        var head=new TrafficSignals.Head(port,clock,origin,0,1,new RoadFixtures.Part(foot,foot,.7,7.846875,0xffffffff,true,false),TrafficSignals.HeadKind.VEHICLE,JunctionFurniture.VEHICLE);
        var delta=new Point3(1,2,-3);
        for(int step=-25;step<=25;step++){
            var moved=FacilityTransform.head(head,step,delta);
            near(moved.origin(),FacilityTransform.around(origin,foot,step,delta),"Signal housing rotates around its support");
            near(moved.pole().a(),foot.add(delta),"Signal pole stays at moved anchor");
            check(moved.clock()==clock&&moved.key().equals(head.key()),"Moving signal does not change phase/identity");
            near(FacilityTransform.rotateVector(new Point3(moved.frontX(),0,moved.frontZ()),-step),new Point3(0,0,1),"Signal face direction has invertible turn");
        }
        check(new JunctionFurniture.Edit(delta,false,Map.of(),-1).rotation()==23,"Negative wheel turn normalizes");
        check(new JunctionFurniture.Edit(delta,false,Map.of(),2401).rotation()==1,"Repeated wheel turn stays in 360 degrees");
        var key=new JunctionFurniture.Key(port,0);var mapped=UUID.randomUUID();
        var edit=new JunctionFurniture.Edit(delta,false,Map.of("road/main","路名"),7);
        check(JunctionFurniture.remap(Map.of(key,edit),Map.of(port,mapped)).get(new JunctionFurniture.Key(mapped,0)).rotation()==7,"Road duplication retains fixture rotation");
    }
    public static int run(){checks=0;gantries();signals();return checks;}
    private FacilityTransformVerification(){}
}
