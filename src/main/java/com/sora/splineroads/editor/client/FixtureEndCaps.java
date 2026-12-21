package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadFixtures;
import java.util.*;

/** Removes paired interior end faces only within one immutable fixture batch.
 * External faces keep their vertices, UVs and light sample positions. This is
 * a render mask; authored parts and collision geometry are never modified. */
final class FixtureEndCaps {
    private record Vertex(double x,double y,double z) implements Comparable<Vertex> {
        Vertex(Point3 p){this(p.x()==0?0:p.x(),p.y()==0?0:p.y(),p.z()==0?0:p.z());}
        public int compareTo(Vertex p){
            int value=Double.compare(x,p.x);if(value==0)value=Double.compare(y,p.y);
            return value==0?Double.compare(z,p.z):value;
        }
    }
    private record Key(RoadFixtures.Surface material,int color,Vertex a,Vertex b,Vertex c,Vertex d){}
    private record Face(int part,int side,Point3 anchor,Point3 normal,Point3 inside){}
    private static final class Pair {
        final Face first;Face second;int count=1;
        Pair(Face first){this.first=first;}
        void add(Face face){count++;if(count==2)second=face;}
    }
    static byte[] hidden(List<RoadFixtures.Part> parts){
        var faces=new HashMap<Key,Pair>();
        for(int index=0;index<parts.size();index++){
            var part=parts.get(index);
            // Opaque SR contact wires share the same surveyed end sections as
            // concrete parapets. Never suppress caps at a cut or a loose joint.
            boolean wire=part.surface()==RoadFixtures.Surface.PAINT&&!part.solid()&&part.width()==.035&&part.height()==.035
                    &&part.startRight()!=null&&part.endRight()!=null&&part.color()==0xff444a4d;
            if(!part.visible()||part.lining()!=null||part.up()!=null||part.height()<=1e-7
                    ||part.a().distance(part.b())<=1e-7
                    ||part.surface()!=RoadFixtures.Surface.CONCRETE&&part.surface()!=RoadFixtures.Surface.SOIL&&!wire)continue;
            var bottom=part.bottom();var top=part.top(bottom);
            var inside=part.a().mix(part.b(),.5).add(new Point3(0,part.height()/2,0));
            for(int side:new int[]{0,2}){
                int next=side+1;var a=bottom.get(side);var b=bottom.get(next);var c=top.get(next);var d=top.get(side);
                var u=b.sub(a);var v=d.sub(a);
                var normal=new Point3(u.y()*v.z()-u.z()*v.y(),u.z()*v.x()-u.x()*v.z(),u.x()*v.y()-u.y()*v.x());
                if(dot(normal,normal)<1e-20)continue;
                var corners=new Vertex[]{new Vertex(a),new Vertex(b),new Vertex(c),new Vertex(d)};Arrays.sort(corners);
                if(corners[0].equals(corners[1])||corners[1].equals(corners[2])||corners[2].equals(corners[3]))continue;
                var key=new Key(part.surface(),part.color(),corners[0],corners[1],corners[2],corners[3]);
                var face=new Face(index,side,a,normal,inside);var pair=faces.get(key);
                if(pair==null)faces.put(key,new Pair(face));else pair.add(face);
            }
        }
        byte[] hidden=new byte[parts.size()];
        for(var pair:faces.values()){
            // Duplicate or overlapping copies are ambiguous. Never cancel an
            // exterior face merely because it was emitted more than once.
            if(pair.count!=2)continue;
            var a=pair.first;var b=pair.second;if(a.part()==b.part())continue;
            double normalDot=dot(a.normal(),b.normal()),aa=dot(a.normal(),a.normal()),bb=dot(b.normal(),b.normal());
            if(normalDot>=0||normalDot*normalDot<aa*bb*(1-1e-10))continue;
            double sideA=dot(a.normal(),a.inside().sub(a.anchor())),sideB=dot(a.normal(),b.inside().sub(a.anchor()));
            if(sideA*sideB>=0||Math.min(Math.abs(sideA),Math.abs(sideB))<Math.sqrt(aa)*1e-7)continue;
            hidden[a.part()]|=(byte)(1<<a.side());hidden[b.part()]|=(byte)(1<<b.side());
        }
        return hidden;
    }
    private static double dot(Point3 a,Point3 b){return a.x()*b.x()+a.y()*b.y()+a.z()*b.z();}
    private FixtureEndCaps(){}
}
