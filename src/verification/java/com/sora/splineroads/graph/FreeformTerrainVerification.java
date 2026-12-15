package com.sora.splineroads.graph;

import java.util.*;

/** Oblique ramp skirts must not leave triangular patches inside intact terrain cells. */
public final class FreeformTerrainVerification {
    private static int checks;
    private static void check(boolean condition,String message){checks++;if(!condition)throw new AssertionError(message);}
    private static int exteriorBank(RoadCurve curve,double bank,boolean stepped){
        var ribbon=RoadRibbon.of(curve);double width=4;
        var cut=Footprint.cells(ribbon,width,100000);
        BoundaryMesh.Terrain terrain=(x,z,near,reach)->{
            double y=cut.contains(new Footprint.Cell(x,z))?63:bank+(stepped?Math.floorMod(x,3):0);
            return new BoundaryMesh.Ground(y,"minecraft:sandstone");
        };
        var faces=BoundaryMesh.generate(ribbon,width,RoadGraph.Structure.AUTO,
                BoundaryMesh.Policy.AUTO,BoundaryMesh.Policy.AUTO,terrain,List.of());
        check(!faces.isEmpty(),"ramp must still meet the excavated edge cells");
        int visibleAboveBank=0;
        for(var face:faces){
            if(face.endCap())continue;
            double ground=bank+(stepped?Math.floorMod(face.cellX(),3):0);
            if(Math.max(face.a().y(),Math.max(face.b().y(),face.c().y()))>ground+1e-6)visibleAboveBank++;
            if(cut.contains(new Footprint.Cell(face.cellX(),face.cellZ())))continue;
            check(Math.min(face.a().y(),Math.min(face.b().y(),face.c().y()))>=ground-1e-6,
                    "boundary penetrates intact bank at "+face.cellX()+","+face.cellZ()+": "+face);
        }
        return visibleAboveBank;
    }
    /** The actual world fixture has 24 ribbon rows, 151 excavated cells and
     * intact sandstone steps. A continuous cut shoulder must not be mistaken
     * for millions of microscopic terrain terraces along its road grade. */
    private static void slopingCutShoulder(){
        int floor=-59,x=9200,z=9400;
        var curve=new RoadCurve(new Point3(x+.2,floor+.02,z+.3),new Point3(x+9.1,floor+.07,z+1.2),
                new Point3(x+12.7,floor+.3,z+13.6),new Point3(x+20.4,floor+.6,z+16.8));
        var path=RoadRibbon.of(curve);var cut=Footprint.cells(path,4,100000);int[] queries={0};
        BoundaryMesh.Terrain terrain=(cx,cz,near,limit)->{
            if(++queries[0]>=100000)throw new AssertionError("a sloping cut shoulder recursively expanded a continuous road grade");
            int min=Math.max(-63,(int)Math.ceil(near-limit)),max=(int)Math.floor(near+limit);
            int top=cut.contains(new Footprint.Cell(cx,cz))?floor-1:floor+1+Math.floorMod(cx,3);
            // Match the exposed-top and entirely-buried-column cases used by WorldBoundary.
            return top>=min&&top<=max?new BoundaryMesh.Ground(top,"minecraft:sandstone"):
                    top>max&&min-1<max?new BoundaryMesh.Ground(max+1,"minecraft:sandstone"):null;
        };
        var faces=BoundaryMesh.generate(path,4,RoadGraph.Structure.AUTO,BoundaryMesh.Policy.AUTO,BoundaryMesh.Policy.AUTO,terrain,List.of());
        check(queries[0]<100000,"the short cut must keep terrain surveys bounded");
        check(!faces.isEmpty()&&faces.size()<10000,"the short sloping cut must have a bounded, nonempty skirt mesh");
        check(faces.stream().filter(f->!f.endCap()&&!cut.contains(new Footprint.Cell(f.cellX(),f.cellZ())))
                .allMatch(f->Math.min(f.a().y(),Math.min(f.b().y(),f.c().y()))>=floor+1+Math.floorMod(f.cellX(),3)-1e-6),
                "the sloping skirt crosses into an intact sandstone column");
        check(faces.stream().filter(f->f.material().equals("minecraft:gravel"))
                .anyMatch(f->Math.abs(f.a().y()-f.b().y())>1e-6||Math.abs(f.a().y()-f.c().y())>1e-6),
                "the cut shoulder flattened the road's real longitudinal grade");
    }
    public static int run(){
        checks=0;slopingCutShoulder();
        exteriorBank(RoadCurve.line(new Point3(.17,64.08,.27),new Point3(18.37,64.38,9.63)),65,false);
        exteriorBank(new RoadCurve(new Point3(.2,64.02,.3),new Point3(9.1,64.07,1.2),new Point3(12.7,64.3,13.6),new Point3(20.4,64.6,16.8)),65,true);
        exteriorBank(RoadCurve.line(new Point3(-20.2,64.15,-12.5),new Point3(-.3,64.9,2.2)),65,false);
        check(exteriorBank(RoadCurve.line(new Point3(.17,64.08,.27),new Point3(18.37,67.38,9.63)),65,false)>0,
                "partially buried boundaries must retain the visible part above the bank");
        var flat=RoadRibbon.of(RoadCurve.line(new Point3(.1,64,.2),new Point3(15.7,64,8.6)));
        var cover=BoundaryMesh.generate(flat,4,RoadGraph.Structure.AUTO,BoundaryMesh.Policy.AUTO,BoundaryMesh.Policy.AUTO,
                (x,z,y,h)->new BoundaryMesh.Ground(64,"minecraft:sandstone"),List.of());
        check(cover.isEmpty(),"flush natural terrain must not receive a duplicate coplanar skin");
        return checks;
    }
    public static void main(String[] args){System.out.println("Freeform terrain checks: "+run());}
    private FreeformTerrainVerification(){}
}
