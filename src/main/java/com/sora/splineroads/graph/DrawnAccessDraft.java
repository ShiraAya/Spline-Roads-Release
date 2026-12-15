package com.sora.splineroads.graph;

import java.util.*;

/** Recognise a drawn access from real endpoint identities and authored endpoint tangents. */
public final class DrawnAccessDraft {
    public record Contact(RoadSnapping.Hit hit,RoadGraph.Segment road,int degree) {}
    public record Match(RoadGraph.Segment host,RoadGraph.Segment target,UUID endpoint,
                        boolean targetAtStart,double station,boolean backwards,Point3 landing,
                        CrossSection profile,List<RoadCurve> curves) {}
    private static double dot(Point3 a,Point3 b){return a.x()*b.x()+a.z()*b.z();}
    private static boolean target(Contact contact){
        if(contact==null||contact.hit()==null||contact.road()==null||contact.hit().node()==null||contact.degree()!=1)return false;
        var road=contact.road();var id=contact.hit().node();
        if(!road.start().id().equals(id)&&!road.end().id().equals(id))return false;
        var kind=road.edge().structure();
        return road.edge().rail().sources().isEmpty()&&(kind==RoadGraph.Structure.AUTO||kind==RoadGraph.Structure.ELEVATED||kind.excavated());
    }
    private static boolean ground(Contact contact){
        if(contact==null||contact.hit()==null||contact.road()==null||contact.hit().node()!=null)return false;
        var edge=contact.road().edge();
        return edge.profile().roadClass()==CrossSection.RoadClass.ORDINARY&&edge.structure()!=RoadGraph.Structure.ELEVATED
            &&!edge.structure().excavated()&&edge.form()==null&&edge.interchange()==null&&edge.rail().sources().isEmpty();
    }
    public static Match match(CrossSection profile,List<RoadCurve> curves,Contact first,Contact last){
        return match(profile,curves,first,last,CrossSection.Flow.NONE);
    }
    public static Match match(CrossSection profile,List<RoadCurve> curves,Contact first,Contact last,CrossSection.Flow groundFlow){
        if(curves.isEmpty())return null;
        boolean atStart=target(first)&&ground(last),atEnd=target(last)&&ground(first);
        if(atStart==atEnd)return null;
        var elevated=atStart?first:last;var receiving=atStart?last:first;
        var host=receiving.road();var target=elevated.road();
        double station=Gantries.project(host.ribbon(),receiving.hit().point());
        if(station<=.05||station>=host.ribbon().length()-.05)return null;
        var row=host.ribbon().station(station);var node=elevated.hit().node();
        boolean targetStarts=target.start().id().equals(node);
        var port=targetStarts?target.start():target.end();
        double height=port.position().y()-row.center().y();
        if(Math.abs(height)<.5)return null;
        if(height>0&&target.edge().structure().excavated()||height<0&&target.edge().structure()==RoadGraph.Structure.ELEVATED)return null;
        var contactCurve=curves.get(atStart?0:curves.size()-1);
        var tangent=contactCurve.tangent(atStart?0:1);
        boolean reverseTarget=dot(tangent,target.curve().tangent(targetStarts?0:1))<0;
        profile=DrawnAccess.connectionProfile(profile,target.edge().profile(),reverseTarget);
        var mouthCurve=curves.get(atStart?curves.size()-1:0);
        boolean reversed=DrawnAccess.mouthBackwards(profile,groundFlow,dot(mouthCurve.tangent(atStart?1:0),new Point3(row.rightZ(),0,-row.rightX()))<0);
        var landing=DrawnAccess.landing(host,station,profile,reversed);var connected=new ArrayList<>(curves);
        connected.set(atStart?curves.size()-1:0,DrawnAccess.mouthCurve(mouthCurve,!atStart,row,landing,reversed,groundFlow!=CrossSection.Flow.NONE));
        return new Match(host,target,node,atStart,station,reversed,landing,profile,List.copyOf(connected));
    }
    private DrawnAccessDraft(){}
}
