package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.*;
import java.util.*;

/** A clipped bridge soffit keeps the same texture phase and direction as the uncut slab. */
public final class SlabTextureVerification {
    private static int checks;
    private static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private static double[] at(JunctionFaces.Quad q,Point3 p){
        var uv=SlabTexture.coordinates(q.a(),q.b(),q.c(),q.d());var corners=List.of(q.a(),q.b(),q.c(),q.d());
        for(var ids:List.of(new int[]{0,1,2},new int[]{0,2,3})){
            var a=corners.get(ids[0]);var b=corners.get(ids[1]);var c=corners.get(ids[2]);
            double det=(b.x()-a.x())*(c.z()-a.z())-(b.z()-a.z())*(c.x()-a.x());
            if(Math.abs(det)<1e-12)continue;
            double v=((p.x()-a.x())*(c.z()-a.z())-(p.z()-a.z())*(c.x()-a.x()))/det;
            double w=((b.x()-a.x())*(p.z()-a.z())-(b.z()-a.z())*(p.x()-a.x()))/det;
            if(v<-.000001||w<-.000001||v+w>1.000001)continue;
            var out=new double[2];for(int i=0;i<2;i++)out[i]=(1-v-w)*uv[ids[0]*2+i]+v*uv[ids[1]*2+i]+w*uv[ids[2]*2+i];
            return out;
        }
        return null;
    }
    private static double phaseDifference(double a,double b){double d=a-b;return Math.abs(d-Math.rint(d));}
    private static void scene(double yaw,Point3 start){
        var end=start.add(new Point3(Math.cos(yaw)*40,8,Math.sin(yaw)*40));
        var path=RoadRibbon.of(RoadCurve.line(start,end));
        var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("o6_green")).findFirst().orElseThrow();
        var original=new JunctionFaces(path,profile,List.of(),Map.of(),List.of()).quads().stream()
                .filter(q->SlabTexture.downward(q.a(),q.b(),q.c(),q.d())).toList();
        var a=path.station(5).at(1);var b=path.station(34).at(9);var c=path.station(34).at(17);var d=path.station(5).at(17);
        var cuts=List.of(new RoadEnvelope.Deck(a,b,c,0,0),new RoadEnvelope.Deck(a,c,d,0,0));
        var masks=new HashMap<Integer,List<RoadEnvelope.Deck>>();
        for(int i=1;i<path.stations().size();i++)masks.put(i,cuts);
        var clipped=new JunctionFaces(path,profile,List.of(),masks,List.of()).quads().stream()
                .filter(q->q.layer()==JunctionFaces.Layer.WALL&&SlabTexture.downward(q.a(),q.b(),q.c(),q.d())).toList();
        check(clipped.stream().filter(q->q.c().equals(q.d())).count()>8,"scenario did not produce the independently clipped underside triangles");
        for(var q:clipped){
            // Barycentric probes include the edges where independent triangles used to restart or rotate their UVs.
            for(var p:List.of(q.a(),q.b(),q.c(),q.a().mix(q.b(),.37),q.a().add(q.b()).add(q.c()).mul(1.0/3))){
                var base=original.stream().map(face->at(face,p)).filter(Objects::nonNull).findFirst().orElseThrow();
                var actual=at(q,p);
                check(actual!=null&&phaseDifference(base[0],actual[0])<1e-6&&phaseDifference(base[1],actual[1])<1e-6,
                        "clipping changed the slab texture at a fixed world point, yaw="+yaw+", point="+p);
            }
            var uv=SlabTexture.coordinates(q.a(),q.b(),q.c(),q.d());
            check(Arrays.stream(uv).allMatch(v->Math.abs(v)<100),"world-border coordinates lost fractional brick UV precision");
        }
    }
    public static int run(){
        checks=0;
        scene(0,new Point3(17.35,60,-24.18));
        scene(.37,new Point3(-47.2,30,93.4));
        scene(-.68,new Point3(29_999_850.23,80,-29_999_850.47));
        return checks;
    }
    public static void main(String[] args){System.out.println("Slab texture checks="+run());}
    private SlabTextureVerification(){}
}
