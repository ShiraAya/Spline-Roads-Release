package com.sora.splineroads.graph;

import java.util.Objects;

/** Shared 15 degree editor transforms. Saved poses always use normalized turns. */
public final class FacilityTransform {
    public record Pose(Point3 offset,int rotation) {
        public static final Pose IDENTITY=new Pose(new Point3(0,0,0),0);
        public Pose {
            Objects.requireNonNull(offset);rotation=Math.floorMod(rotation,24);
            if(offset.distance(new Point3(0,0,0))>64)throw new IllegalArgumentException("设施调整范围为原位置周围 64 米");
        }
    }
    public static Point3 rotateVector(Point3 p,int steps){
        if(p==null)return null;
        int turn=Math.floorMod(steps,24);if(turn==0)return p;
        double radians=Math.toRadians(turn*15),c=Math.rint(Math.cos(radians)*1e12)/1e12,s=Math.rint(Math.sin(radians)*1e12)/1e12;
        return new Point3(p.x()*c-p.z()*s,p.y(),p.x()*s+p.z()*c);
    }
    public static Point3 around(Point3 p,Point3 foot,int steps,Point3 shift){return foot.add(rotateVector(p.sub(foot),steps)).add(shift);}
    public static RoadFixtures.Part part(RoadFixtures.Part p,Point3 foot,Pose pose){
        Point3 a=p.a(),b=p.b();
        // A point part represents a world-aligned square; turn it into an oriented strip
        // before rotation so the preview, saved mesh and collision keep identical corners.
        if(a.x()==b.x()&&a.z()==b.z()&&p.startRight()==null&&pose.rotation()!=0){
            a=a.add(new Point3(-p.width()/2,0,0));b=b.add(new Point3(p.width()/2,0,0));
        }
        return new RoadFixtures.Part(around(a,foot,pose.rotation(),pose.offset()),around(b,foot,pose.rotation(),pose.offset()),p.width(),p.height(),p.color(),p.solid(),p.visible(),
            rotateVector(p.startRight(),pose.rotation()),rotateVector(p.endRight(),pose.rotation()),p.surface(),rotateVector(p.up(),pose.rotation()),p.lining(),p.curbPost());
    }
    public static TrafficSignals.Head head(TrafficSignals.Head head,int steps,Point3 shift){
        if(Math.floorMod(steps,24)==0&&shift.equals(Pose.IDENTITY.offset()))return head;
        var p=head.pole();var foot=p.a();var direction=rotateVector(new Point3(head.frontX(),0,head.frontZ()),steps);
        var pole=new RoadFixtures.Part(foot.add(shift),around(p.b(),foot,steps,shift),p.width(),p.height(),p.color(),p.solid(),p.visible(),
                rotateVector(p.startRight(),steps),rotateVector(p.endRight(),steps),p.surface(),rotateVector(p.up(),steps),p.lining(),p.curbPost());
        return new TrafficSignals.Head(head.port(),head.clock(),around(head.origin(),foot,steps,shift),direction.x(),direction.z(),pole,head.kind(),head.slot());
    }
    private FacilityTransform(){}
}
