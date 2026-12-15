package com.sora.splineroads.graph;

import java.util.*;

/** The native access mouth shares real lane borders and a tapered physical divider. */
public final class NativeMedianTransitionVerification {
    private static int checks;
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private static CrossSection profile(String name){return DrawnAccessVerification.profile(name);}
    private static CrossSection paved(int lanes){
        var p=profile("o"+lanes+"_green");var bands=new ArrayList<>(p.bands());
        for(int i=0;i<bands.size();i++)if(bands.get(i).kind()==CrossSection.Kind.PLANTING)
            bands.set(i,new CrossSection.Band("paved_median",CrossSection.Kind.MEDIAN,CrossSection.Flow.NONE,1.6,.16,"minecraft:smooth_stone"));
        return new CrossSection("paved_"+lanes,1,bands);
    }
    private static CrossSection.Flow reverse(CrossSection.Flow flow){return flow==CrossSection.Flow.FORWARD?CrossSection.Flow.REVERSE:
            flow==CrossSection.Flow.REVERSE?CrossSection.Flow.FORWARD:flow;}
    private static double lateral(RoadRibbon.Station row,Point3 point){var delta=point.sub(row.center());return delta.x()*row.rightX()+delta.z()*row.rightZ();}
    private record Divider(double left,double right,CrossSection.Kind kind){}
    private static Divider divider(CrossSection p){
        var lanes=LaneTapers.lanes(p);var left=lanes.stream().filter(l->l.center()<0).max(Comparator.comparingDouble(LaneTapers.Lane::center)).orElse(null);
        var right=lanes.stream().filter(l->l.center()>=0).min(Comparator.comparingDouble(LaneTapers.Lane::center)).orElse(null);
        if(left==null||right==null||left.flow()==right.flow())return null;
        double lo=left.center()+left.width()/2,hi=right.center()-right.width()/2;
        var band=p.bands().stream().filter(b->b.kind()==CrossSection.Kind.PLANTING||b.kind()==CrossSection.Kind.BARRIER||b.kind()==CrossSection.Kind.MEDIAN).findFirst().orElse(null);
        return new Divider(lo,hi,band==null?null:band.kind());
    }
    private static double medianWidth(RoadRibbon.Station row,Divider d){return row.at(d.left()).distance(row.at(d.right()));}
    private static RoadGraph.Segment receiving(List<RoadGraph.Segment> roads,UUID alignment,double x){
        return roads.stream().filter(r->r.edge().alignment().equals(alignment))
                .filter(r->x>=Math.min(r.start().position().x(),r.end().position().x())-1e-7&&x<=Math.max(r.start().position().x(),r.end().position().x())+1e-7)
                .findFirst().orElseThrow();
    }
    private static void foliageInside(RoadGraph.Segment road){
        var path=road.ribbon();var d=divider(road.edge().profile());if(d==null)return;
        for(var part:Streetscape.parts(road,path,List.of())){
            if(part.surface()!=RoadFixtures.Surface.SOIL&&part.surface()!=RoadFixtures.Surface.LEAVES)continue;
            for(var point:part.bottom()){
                var row=path.station(Gantries.project(path,point));
                double x=lateral(row,point),a=lateral(row,row.at(d.left())),b=lateral(row,row.at(d.right()));
                check(x>=Math.min(a,b)-.07&&x<=Math.max(a,b)+.07,"soil/foliage escaped the tapered median: "+point);
            }
        }
    }
    private static void scenario(CrossSection source,CrossSection destination,boolean hostReverse,boolean drawReverse,boolean below,boolean curved){
        var a=DrawnAccessVerification.node(0,40,0);var b=DrawnAccessVerification.node(360,40,0);
        var host=DrawnAccessVerification.road(hostReverse?b:a,hostReverse?a:b,
                hostReverse?DrawnAccessVerification.reverse(source):source,RoadGraph.Structure.GROUND);
        var target=DrawnAccessVerification.road(DrawnAccessVerification.node(240,below?28:52,0),DrawnAccessVerification.node(310,below?28:52,0),
                destination,below?RoadGraph.Structure.OPEN_CUT:RoadGraph.Structure.ELEVATED);
        double station=hostReverse?240:120;
        var drawn=DrawnAccessVerification.connector(host,station,target,hostReverse,drawReverse,curved);
        var roads=DrawnAccess.plan(List.of(host),host,station,target,target.start().id(),List.of(drawn),DrawnAccessVerification.OWNER);
        var link=DrawnAccessVerification.link(roads);var path=link.ribbon();boolean first=link.start().socket()!=null;
        var mouth=path.station(first?0:path.length());
        var before=receiving(roads,host.edge().alignment(),119.999);var hostPath=before.ribbon();
        var at=hostPath.station(Gantries.project(hostPath,new Point3(120,40,0)));
        var reservation=DrawnAccess.reservation(host.edge().profile(),link.edge().profile(),hostReverse!=drawReverse);
        var hostLanes=LaneTapers.lanes(host.edge().profile());var adapted=LaneTapers.lanes(before.edge().profile());
        var linkLanes=LaneTapers.lanes(link.edge().profile());
        for(var direction:reservation.directions()){
            var targets=linkLanes.stream().filter(l->((hostReverse!=drawReverse)?reverse(l.flow()):l.flow())==direction.flow())
                    .sorted(Comparator.comparingDouble(l->Math.abs(lateral(at,mouth.at(l.center()))))).toList();
            for(int i=0;i<direction.reserved().size();i++){
                String id=direction.reserved().get(i);var old=hostLanes.stream().filter(l->l.id().equals(id)).findFirst().orElseThrow();
                var now=adapted.stream().filter(l->l.id().equals(id)).findFirst().orElseThrow();var peer=targets.get(i);
                double p=lateral(at,mouth.at(peer.center()-peer.width()/2)),q=lateral(at,mouth.at(peer.center()+peer.width()/2));
                if(old.center()-old.width()/2>reservation.left()+1e-7)
                    check(Math.abs(lateral(at,at.at(now.center()-now.width()/2))-Math.min(p,q))<1e-6,
                            "left interior lane border jumps at native mouth: "+source.id()+" -> "+destination.id()+" / "+id+
                                    " reverse="+hostReverse+"/"+drawReverse+" actual="+lateral(at,at.at(now.center()-now.width()/2))+" target="+Math.min(p,q));
                if(old.center()+old.width()/2<reservation.right()-1e-7)
                    check(Math.abs(lateral(at,at.at(now.center()+now.width()/2))-Math.max(p,q))<1e-6,
                            "right interior lane border jumps at native mouth: "+source.id()+" -> "+destination.id()+" / "+id+
                                    " reverse="+hostReverse+"/"+drawReverse+" actual="+lateral(at,at.at(now.center()+now.width()/2))+" target="+Math.max(p,q));
            }
        }
        var sourceDivider=divider(before.edge().profile());var targetDivider=divider(link.edge().profile());
        if(sourceDivider!=null&&targetDivider!=null){
            double joint=medianWidth(at,sourceDivider),mate=medianWidth(mouth,targetDivider);
            check(Math.abs(joint-mate)<1e-6,"native divider widths disagree at the socket");
            double sourceWidth=sourceDivider.right()-sourceDivider.left(),targetWidth=targetDivider.right()-targetDivider.left();
            if(sourceDivider.kind()!=targetDivider.kind()&&Math.min(sourceWidth,targetWidth)>.01)
                check(joint<Math.min(sourceWidth,targetWidth)-.01,"different native median styles still meet at a square full-width end");
            if(sourceWidth-joint>.05){
                var approach=receiving(roads,host.edge().alignment(),116);var row=approach.ribbon().station(Gantries.project(approach.ribbon(),new Point3(116,40,0)));
                var d=divider(approach.edge().profile());double intermediate=medianWidth(row,d);
                check(intermediate>joint+1e-4&&intermediate<sourceWidth-1e-4,"host median does not narrow progressively toward native mouth");
            }
            if(targetWidth-mate>.05){
                double next=medianWidth(path.station(first?2:path.length()-2),targetDivider);
                check(next>mate+1e-4&&next<targetWidth-1e-4,"link median has no gradual transition back to its authored section");
            }
        }
        var original=drawn.ribbon();double half=link.edge().profile().width()/2;
        for(double f:new double[]{.03,.11,.28,.63,.91,.98}){
            var old=original.station(original.length()*f);var actual=path.station(path.length()*f);
            check(old.center().distance(actual.center())<1e-6,"median transition changed the authored centerline");
            if(targetDivider!=null&&targetDivider.right()-targetDivider.left()>.01)
                for(double side:new double[]{-half,half})check(old.at(side).distance(actual.at(side))<1e-6,
                    "median transition moved a pavement edge: "+source.id()+" -> "+destination.id()+" reversed="+hostReverse+"/"+drawReverse+
                            " fraction="+f+" distance="+old.at(side).distance(actual.at(side)));
        }
        check(link.edge().form().equals(RoadForm.decode(link.edge().form().encode())),"native taper was lost from stored rows");
        if(!hostReverse&&!drawReverse){foliageInside(before);foliageInside(link);}
    }
    public static int run(){
        checks=0;
        var styles=List.of(new CrossSection[]{profile("o6_green"),profile("o4_rail")},
                new CrossSection[]{profile("o6_rail"),profile("o4_green")},
                new CrossSection[]{profile("o6_green"),profile("o4_yellow")},
                new CrossSection[]{profile("o6_yellow"),profile("o4_green")},
                new CrossSection[]{profile("o6_green"),paved(4)},new CrossSection[]{paved(6),profile("o4_green")},
                new CrossSection[]{profile("o6_green"),profile("o6_green")},new CrossSection[]{profile("o6_green"),profile("o2_one")});
        for(var pair:styles)for(boolean hostReverse:List.of(false,true))for(boolean drawReverse:List.of(false,true))
            scenario(pair[0],pair[1],hostReverse,drawReverse,hostReverse!=drawReverse,drawReverse);
        scenario(DrawnAccessVerification.asym(3,2),DrawnAccessVerification.asym(3,1),false,false,false,true);
        scenario(DrawnAccessVerification.asym(3,2),DrawnAccessVerification.asym(3,1),true,true,true,true);
        return checks;
    }
    public static void main(String[] args){System.out.println("Native median and lane continuity checks="+run());}
    private NativeMedianTransitionVerification(){}
}
