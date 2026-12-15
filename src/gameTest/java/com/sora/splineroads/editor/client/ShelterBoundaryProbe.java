package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.Point3;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import java.util.*;

/** One broad face crosses both edges of the parallel overhead road. Verify its
 * emitted polygons against the world's actual rain columns in the same frame. */
public final class ShelterBoundaryProbe {
    public static void verify(Minecraft mc) {
        int y=mc.level.getSeaLevel()+6;
        var tiles=new ArrayList<List<Point3>>();var states=new ArrayList<Boolean>();
        PavementExposure.partition(new Point3(-8,y,12),new Point3(9,y,12),new Point3(9,y,20),new Point3(-8,y,20),4,
                (a,b,c,d,sheltered)->{tiles.add(List.of(a,b,c,d));states.add(sheltered);});
        int dry=0,wet=0;
        for(int z=12;z<20;z++)for(int x=-8;x<9;x++){
            boolean expected=!mc.level.isRainingAt(new BlockPos(x,y+2,z));Boolean actual=null;
            for(int i=0;i<tiles.size();i++)if(inside(tiles.get(i),x+.5,z+.5)){
                if(actual!=null&&actual!=states.get(i))throw new IllegalStateException("Overlapping dry and wet polygons");
                actual=states.get(i);
            }
            if(actual==null||expected!=actual)throw new IllegalStateException("Pavement rain boundary at "+x+","+z+" expected "+expected+" got "+actual);
            if(actual)dry++;else wet++;
        }
        if(wet==0||dry==0)throw new IllegalStateException("Missing mixed coverage");
        System.out.println("PARTIAL PAVEMENT MASK "+dry+" sheltered + "+wet+" exposed columns; "+tiles.size()+" quads");
    }
    private static boolean inside(List<Point3> p,double x,double z) {
        boolean pos=false,neg=false;
        for(int i=0;i<p.size();i++){
            var a=p.get(i);var b=p.get((i+1)%p.size());
            double cross=(b.x()-a.x())*(z-a.z())-(b.z()-a.z())*(x-a.x());
            pos|=cross>1e-7;neg|=cross< -1e-7;
        }
        return pos!=neg;
    }
}
