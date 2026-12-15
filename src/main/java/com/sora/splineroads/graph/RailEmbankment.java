package com.sora.splineroads.graph;

import java.util.*;

/** Highest safe top of a full Minecraft fill block at the edges of a sloped rail bed. */
public final class RailEmbankment {
    public static final double SLOPE_RUN=1.5;
    private RailEmbankment(){}
    public static Map<Footprint.Cell,Double> fillLimits(RoadGraph.Edge edge,RoadRibbon ribbon){
        if(edge.rail().sources().isEmpty()||edge.structure()!=RoadGraph.Structure.GROUND)return Map.of();
        var left=edge.leftBoundary();var right=edge.rightBoundary();
        if(left.mode()!=BoundaryMesh.Mode.EMBANKMENT&&right.mode()!=BoundaryMesh.Mode.EMBANKMENT)return Map.of();
        var limits=new HashMap<Footprint.Cell,Double>();
        double half=edge.profile().width()*.5;var stations=ribbon.stations();
        for(int i=1;i<stations.size();i++){
            var a=stations.get(i-1);var b=stations.get(i);double d=(a.length()+b.length())*.5;
            if(left.at(d).mode()==BoundaryMesh.Mode.EMBANKMENT)edgeCells(limits,a.at(-half),b.at(-half),-1);
            if(right.at(d).mode()==BoundaryMesh.Mode.EMBANKMENT)edgeCells(limits,a.at(half),b.at(half),1);
        }
        // The visible end face closes the formation. A cube spanning that plane
        // would leave a square ledge in front of the triangular face at any Y.
        for(var end:List.of(stations.get(0),stations.get(stations.size()-1))){
            if(left.at(end.length()).mode()==BoundaryMesh.Mode.EMBANKMENT)edgeCells(limits,end.at(-half),end.center(),0);
            if(right.at(end.length()).mode()==BoundaryMesh.Mode.EMBANKMENT)edgeCells(limits,end.center(),end.at(half),0);
        }
        return limits;
    }
    private static void edgeCells(Map<Footprint.Cell,Double> limits,Point3 from,Point3 to,int side){
        double dx=to.x()-from.x(),dz=to.z()-from.z(),length=Math.hypot(dx,dz);
        if(length<1e-8)return;
        // Clip short strips to keep a long diagonal from scanning its full bounding box.
        int steps=Math.max(1,(int)Math.ceil(length/4));var a=from;
        for(int n=1;n<=steps;n++){
            var b=from.mix(to,(double)n/steps);
            for(int x=(int)Math.floor(Math.min(a.x(),b.x()));x<Math.ceil(Math.max(a.x(),b.x()));x++)
                for(int z=(int)Math.floor(Math.min(a.z(),b.z()));z<Math.ceil(Math.max(a.z(),b.z()));z++){
                    // Inside the bounds and straddling the infinite line implies this
                    // finite segment crosses the cell interior (axis-aligned SAT).
                    double distance=side*((x+.5-from.x())*(-dz)+(z+.5-from.z())*dx)/length;
                    double extent=(Math.abs(dx)+Math.abs(dz))*.5/length;
                    if(side!=0&&Math.abs(distance)>=extent-1e-8)continue;
                    if(side==0&&Math.abs((x+.5-from.x())*(-dz)+(z+.5-from.z())*dx)>=extent*length-1e-8)continue;
                    double limit=Double.NEGATIVE_INFINITY;
                    if(side!=0){
                        limit=Double.POSITIVE_INFINITY;
                        for(int cx=x;cx<=x+1;cx++)for(int cz=z;cz<=z+1;cz++){
                            double t=((cx-from.x())*dx+(cz-from.z())*dz)/(length*length);
                            double lateral=side*((cx-from.x())*(-dz)+(cz-from.z())*dx)/length;
                            double y=from.y()+Math.max(0,Math.min(1,t))*(to.y()-from.y());
                            limit=Math.min(limit,y-Math.max(0,lateral)/SLOPE_RUN);
                        }
                    }
                    limits.merge(new Footprint.Cell(x,z),limit,Math::min);
                }
            a=b;
        }
    }
}
