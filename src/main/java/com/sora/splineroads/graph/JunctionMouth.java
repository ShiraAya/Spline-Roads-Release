package com.sora.splineroads.graph;

import java.util.*;

/** The connected patch of pavement shared by two approaches at their common node. */
final class JunctionMouth {
    private record Section(int first,int second){}
    private record Strip(RoadRibbon.Station near,RoadRibbon.Station far,RoadEnvelope.Deck left,RoadEnvelope.Deck right){}
    private final RoadJunctions.Arm first,second;
    private final Set<Section> shared=new HashSet<>();
    private final Map<Integer,Strip> firstStrips=new HashMap<>(),secondStrips=new HashMap<>();
    private double firstCut,secondCut;

    JunctionMouth(RoadJunctions.Arm first,RoadJunctions.Arm second){
        this.first=first;
        this.second=second;
        // Collinear approaches pointing the same way cannot make two distinct junction arms.
        double cross=first.x()*second.z()-first.z()*second.x(),dot=first.x()*second.x()+first.z()*second.z();
        if(Math.abs(cross)<1e-7&&dot>0)return;
        if(straightLevelStrip(first)&&straightLevelStrip(second)){
            firstCut=straightReach(first,second,dot,Math.abs(cross));
            secondCut=straightReach(second,first,dot,Math.abs(cross));
            if(fits())shared.add(new Section(0,0));
            return;
        }
        var seen=new HashSet<Section>();
        var queue=new ArrayDeque<Section>();
        queue.add(new Section(0,0));
        while(!queue.isEmpty()){
            var step=queue.removeFirst();
            if(!seen.add(step)||step.first<0||step.second<0||step.first>=first.ribbon().stations().size()-1
                    ||step.second>=second.ribbon().stations().size()-1)continue;
            var a=firstStrips.computeIfAbsent(step.first,i->strip(first,i));
            var b=secondStrips.computeIfAbsent(step.second,i->strip(second,i));
            if(!measure(a,b))continue;
            shared.add(step);
            // A returning bend can intersect this road again. Only walk overlaps adjoining the mouth.
            queue.add(new Section(step.first+1,step.second));queue.add(new Section(step.first-1,step.second));
            queue.add(new Section(step.first,step.second+1));queue.add(new Section(step.first,step.second-1));
        }
    }
    private static boolean straightLevelStrip(RoadJunctions.Arm arm){
        var rows=arm.ribbon().stations();
        if(rows.size()!=2)return false;
        var a=rows.get(0);var b=rows.get(1);
        return a.center().y()==b.center().y()&&a.widthScale()==b.widthScale()
            &&a.widening()==null&&b.widening()==null&&Math.abs(a.rightX()-b.rightX())<1e-12
            &&Math.abs(a.rightZ()-b.rightZ())<1e-12;
    }
    private static double straightReach(RoadJunctions.Arm a,RoadJunctions.Arm b,double dot,double det){
        if(det<1e-7)return 0;
        double halfA=a.mouthHalf(),halfB=b.mouthHalf();
        return dot<0?Math.min((halfB-dot*halfA)/det,halfA*det/-dot):(halfB+dot*halfA)/det;
    }
    private static Strip strip(RoadJunctions.Arm arm,int i){
        var rows=arm.ribbon().stations();int n=rows.size();
        var a=rows.get(arm.starts()?i:n-1-i);var b=rows.get(arm.starts()?i+1:n-2-i);
        double half=arm.nominalHalf();
        var l=a.at(-half);var r=a.at(half);var u=b.at(-half);var v=b.at(half);
        return new Strip(a,b,new RoadEnvelope.Deck(l,r,v,0,i),new RoadEnvelope.Deck(l,v,u,0,i));
    }
    private boolean measure(Strip a,Strip b){
        boolean occupied=false;
        for(var f:List.of(a.left,a.right))for(var g:List.of(b.left,b.right)){
            var poly=RoadEnvelope.overlap(f,g);
            if(!RoadEnvelope.hasArea(poly))continue;
            occupied=true;
            for(var p:poly){
                firstCut=Math.max(firstCut,distance(first,a,p));
                secondCut=Math.max(secondCut,distance(second,b,p));
            }
        }
        return occupied;
    }
    // Locate the cross-section through a shared vertex. A banked, curved approach has a
    // rotating cross-section, so projecting the vertex onto the initial tangent cuts it short.
    private static double distance(RoadJunctions.Arm arm,Strip strip,Point3 p){
        var a=strip.near;var b=strip.far;
        double lo=0,hi=1,sign=arm.starts()?1:-1;
        for(int j=0;j<32;j++){
            double t=(lo+hi)/2;
            double rx=a.rightX()+(b.rightX()-a.rightX())*t,rz=a.rightZ()+(b.rightZ()-a.rightZ())*t;
            double x=a.center().x()+(b.center().x()-a.center().x())*t,z=a.center().z()+(b.center().z()-a.center().z())*t;
            if(((p.x()-x)*rz-(p.z()-z)*rx)*sign>0)lo=t;else hi=t;
        }
        double station=a.length()+(b.length()-a.length())*hi;
        return arm.starts()?station:arm.ribbon().length()-station;
    }
    double firstCut(){return firstCut;}
    double secondCut(){return secondCut;}
    boolean fits(){return firstCut>0&&secondCut>0&&firstCut<first.ribbon().length()-1e-6&&secondCut<second.ribbon().length()-1e-6;}
    private static boolean covers(Strip strip,Point3 point){
        return strip.left.containsXZ(point)||strip.right.containsXZ(point);
    }
    boolean includes(Point3 point){
        if(!fits())return false;
        for(var entry:shared){
            var a=firstStrips.computeIfAbsent(entry.first,i->strip(first,i));
            var b=secondStrips.computeIfAbsent(entry.second,i->strip(second,i));
            if(covers(a,point)&&covers(b,point))return true;
        }
        return false;
    }
    boolean includes(int stripA,int stripB){
        int a=first.starts()?stripA-1:first.ribbon().stations().size()-1-stripA;
        int b=second.starts()?stripB-1:second.ribbon().stations().size()-1-stripB;
        return fits()&&shared.contains(new Section(a,b));
    }
}
