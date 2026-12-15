package com.sora.splineroads.graph;

import java.util.*;

/** Direct approaches share the existing longitudinal edge. The opposite
 * dashed line is still a lane divider up to the sloping stroke's footprint. */
public final class IslandEdgeJoinVerification {
    private static final Point3 ORIGIN=new Point3(17,68,-51);
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile){
        var start=new RoadGraph.Node(UUID.randomUUID(),a);var end=new RoadGraph.Node(UUID.randomUUID(),b);
        var curve=RoadCurve.line(a,b);
        var edge=new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,3),start.id(),end.id(),curve.out(),curve.in(),profile,5,RoadGraph.Structure.AUTO);
        return new RoadGraph.Segment(start,end,edge);
    }
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    private static boolean dash(RoadPaint.Strip p,double x){
        return Math.abs((p.left()+p.right())*.5-x)<1e-7;
    }
    private static double lateral(RoadRibbon.Station row,double x,Point3 side){
        return RampMouths.dot(row.at(x).sub(ORIGIN),side);
    }
    private static void verify(double angle,boolean mirror,int d,int mode){
        var options=new InterchangeLayout.Options(4,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.YELLOW,false,mode!=1,mode!=2);
        var section=mirror?StandardSections.mirror(options.profile(false)):options.profile(false);
        var axis=new Point3(Math.cos(angle),0,Math.sin(angle));var side=new Point3(-axis.z(),0,axis.x());
        var flow=d>0?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE;
        var lane=DiamondLayout.landingLane(section,flow);
        var lines=RoadPaint.lines(section);
        var divider=lines.stream().filter(l->RoadPaint.dividerFlow(section,l.key())==flow).findFirst().orElseThrow();
        var edge=lines.stream().filter(l->l.standard().pattern()==RoadPaint.Pattern.WHITE&&l.x()*lane.center()>0).findFirst().orElseThrow();
        double outward=Math.signum(edge.x()-divider.x()),edgeHalf=edge.standard().width()/2,half=divider.standard().width()/2;
        double tip=68-32*d,span=Math.abs(edge.x()-divider.x())-half;
        double contact=32*(edgeHalf+half)/span,stop=32-32*half/span;
        var cuts=new double[]{tip+d*.43,tip+d*16.2,tip+d*31.6};Arrays.sort(cuts);
        var parts=RoadJunctions.splitAtMeters(road(ORIGIN,ORIGIN.add(axis.mul(140)),section),cuts);
        var host=DiamondLayout.alignment(parts,parts.get(0).edge().alignment());
        var center=ORIGIN.add(axis.mul(68)).add(side.mul(lane.center()));
        var ramp=road(center.add(axis.mul(-22*d)).add(new Point3(0,8,0)),center.add(axis.mul(58*d)),DiamondLayout.rampProfile(4));
        var island=DiamondIslandPaint.survey(List.of(ramp),host,flow,.85,5.8).get(0);
        int samples=0,retained=0,trimmed=0;
        for(int i=0;i<parts.size();i++){
            var r=parts.get(i);var path=r.ribbon();double offset=host.offsets().get(i);
            var source=RoadPaint.strips(r,path,path);var result=new ArrayList<>(source);
            island.apply(result,r,path,offset);
            for(var p:source)if(!dash(p,divider.x()))check(result.contains(p),"unrelated line or through edge changed");
            for(double u=-5.013;u<32;u+=.023){
                double at=tip+d*u-offset;if(at<0||at>=path.length())continue;
                boolean wasDash=source.stream().anyMatch(p->dash(p,divider.x())&&p.a().length()<=at&&p.b().length()>at);
                boolean isDash=result.stream().anyMatch(p->dash(p,divider.x())&&p.a().length()<=at&&p.b().length()>at);
                check(isDash==(wasDash&&u<stop),"divider phase or footprint at "+u);
                if(u>0&&isDash)retained++;
                if(wasDash&&u>stop)trimmed++;
                if(u<0||u>contact+2)continue;
                // In a section before the first chevron there should be exactly
                // one new stroke, narrowing to zero at the native edge.
                int strokes=0;
                for(var p:result){
                    if(p.a().length()>at||p.b().length()<=at||source.contains(p)||dash(p,divider.x()))continue;
                    double f=(at-p.a().length())/(p.b().length()-p.a().length());
                    double x=lateral(p.a(),p.left(),side)*(1-f)+lateral(p.b(),p.left(),side)*f;
                    double y=lateral(p.a(),p.right(),side)*(1-f)+lateral(p.b(),p.right(),side)*f;
                    double near=Math.min(outward*(edge.x()-x),outward*(edge.x()-y));
                    double far=Math.max(outward*(edge.x()-x),outward*(edge.x()-y));
                    check(Math.abs(near-Math.max(edgeHalf,span*u/32-half))<1e-6,"gap or overlap at tip "+u);
                    // The exposed wedge grows from zero to one full stripe;
                    // only after separation does its width stay constant.
                    double width=2*half*Math.min(1,u/contact);
                    check(Math.abs(far-near-width)<1e-6,"diagonal changed side or width at "+u);
                    strokes++;
                }
                check(strokes==1,"missing or duplicate tip stroke");samples++;
            }
        }
        check(samples>100&&retained>500&&trimmed>0,"insufficient seam or dash coverage");
    }
    public static void main(String[] args){
        int inputs=0;
        for(double a:new double[]{0,.41,2.3})for(boolean mirror:new boolean[]{true,false})
            for(int d:new int[]{1,-1})for(int mode=0;mode<3;mode++){verify(a,mirror,d,mode);inputs++;}
        System.out.println("Island edge join verification passed: "+inputs+" inputs");
    }
}
