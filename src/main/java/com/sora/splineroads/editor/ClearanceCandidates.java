package com.sora.splineroads.editor;

import com.sora.splineroads.graph.RoadEnvelope;
import java.util.*;

/** A bounded, conservative XZ broad phase. Exact RoadEnvelope tests still decide every contact.
 * Positions, not deck values, preserve duplicate faces and their original reporting order. */
final class ClearanceCandidates {
    private static final int CELL=8, MAX_CELLS=256, MAX_REFERENCES=32_768;
    private static final double EPS=1e-7;
    private final double[] minX,minZ,maxX,maxZ;
    private final Map<Long,List<Integer>> cells=new HashMap<>();
    private final BitSet wide=new BitSet();
    ClearanceCandidates(List<RoadEnvelope.Deck> faces){
        int count=faces.size(),references=0;
        minX=new double[count];minZ=new double[count];maxX=new double[count];maxZ=new double[count];
        for(int i=0;i<count;i++){
            var face=faces.get(i);var a=face.a();var b=face.b();var c=face.c();
            minX[i]=Math.min(a.x(),Math.min(b.x(),c.x()));maxX[i]=Math.max(a.x(),Math.max(b.x(),c.x()));
            minZ[i]=Math.min(a.z(),Math.min(b.z(),c.z()));maxZ[i]=Math.max(a.z(),Math.max(b.z(),c.z()));
            int x0=cell(minX[i]-EPS),x1=cell(maxX[i]+EPS),z0=cell(minZ[i]-EPS),z1=cell(maxZ[i]+EPS);
            long n=(1L+x1-x0)*(1L+z1-z0);
            if(count<24||n>MAX_CELLS||n<0||references+n>MAX_REFERENCES){wide.set(i);continue;}
            for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++)cells.computeIfAbsent(key(x,z),ignored->new ArrayList<>()).add(i);
            references+=n;
        }
    }
    private static int cell(double value){return (int)Math.floor(value/CELL);}
    private static long key(int x,int z){return (x&0xffffffffL)|((long)z<<32);}
    void collect(RoadEnvelope.Deck face,BitSet out){
        out.clear();if(minX.length==0)return;
        var a=face.a();var b=face.b();var c=face.c();
        double x0=Math.min(a.x(),Math.min(b.x(),c.x())),x1=Math.max(a.x(),Math.max(b.x(),c.x()));
        double z0=Math.min(a.z(),Math.min(b.z(),c.z())),z1=Math.max(a.z(),Math.max(b.z(),c.z()));
        int left=cell(x0-EPS),right=cell(x1+EPS),top=cell(z0-EPS),bottom=cell(z1+EPS);
        long n=(1L+right-left)*(1L+bottom-top);
        if(n>MAX_CELLS||n<0)out.set(0,minX.length);
        else{
            out.or(wide);
            for(int x=left;x<=right;x++)for(int z=top;z<=bottom;z++)for(int i:cells.getOrDefault(key(x,z),List.of()))out.set(i);
        }
        for(int i=out.nextSetBit(0);i>=0;i=out.nextSetBit(i+1))
            if(x0>maxX[i]+EPS||x1<minX[i]-EPS||z0>maxZ[i]+EPS||z1<minZ[i]-EPS)out.clear(i);
    }
}
