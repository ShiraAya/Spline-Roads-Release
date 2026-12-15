package com.sora.splineroads.graph;

import java.util.List;
import com.sora.splineroads.legacy22.RoadStructures;
import com.sora.splineroads.legacy22.RoadStructures.Part;

/** A transverse curb occupies the last 20 cm inside the planting footprint. */
final class PlanterEnd {
    static double inset(double length,boolean both){
        return Math.min(.20/Math.max(1e-8,length),both?.4:.8);
    }
    static List<Point3> section(List<Point3> quad,double from,double to){
        if(from==0&&to==1)return quad;
        return List.of(quad.get(0).mix(quad.get(3),from),quad.get(1).mix(quad.get(2),from),
            quad.get(1).mix(quad.get(2),to),quad.get(0).mix(quad.get(3),to));
    }
    static void add(List<Part> out,List<Part> row,boolean head,boolean tail){
        if(!head&&!tail){out.addAll(row);return;}
        for(var part:row){
            if(part.material()!=RoadStructures.Material.SOIL&&part.material()!=RoadStructures.Material.GREEN){out.add(part);continue;}
            double inset=inset(part.a().sub(part.b()).horizontalLength(),head&&tail);
            double from=head?inset:0,to=tail?1-inset:1;
            out.add(section(part,from,to,false));
            if(part.material()==RoadStructures.Material.SOIL){
                if(head)out.add(section(part,0,from,true));
                if(tail)out.add(section(part,to,1,true));
            }
        }
    }
    private static Part section(Part p,double from,double to,boolean concrete){
        var run=p.b().sub(p.a());var taper=p.frameB().sub(p.frameA());
        return new Part(p.a().add(run.mul(from)),p.a().add(run.mul(to)),p.width(),p.height()+(concrete?.05:0),false,
            concrete?RoadStructures.Material.CONCRETE:p.material(),p.frameA().add(taper.mul(from)),p.frameA().add(taper.mul(to)),
            concrete?"sr:planting_end":p.model());
    }
    private PlanterEnd(){}
}
