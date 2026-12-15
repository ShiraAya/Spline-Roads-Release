package com.sora.splineroads.editor;

import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadFixtures;
import java.util.*;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/** A load path is checked against the rendered boxes, not a prescribed part count. */
public final class BusShelterSupportVerification {
    private static int checks;
    private static final double EPS=1e-8;
    private static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);checks++;}
    private static Point3 local(StreetDecor model,Point3 p){
        double angle=Math.toRadians(15*model.rotation),c=Math.rint(Math.cos(angle)*1e10)/1e10,s=Math.rint(Math.sin(angle)*1e10)/1e10;
        var delta=p.sub(model.foot);
        return new Point3(delta.x()*c+delta.z()*s,delta.y(),-delta.x()*s+delta.z()*c);
    }
    private static Point3 world(StreetDecor model,double x,double y,double z){
        double angle=Math.toRadians(15*model.rotation),c=Math.rint(Math.cos(angle)*1e10)/1e10,s=Math.rint(Math.sin(angle)*1e10)/1e10;
        return model.foot.add(new Point3(x*c-z*s,y,x*s+z*c));
    }
    private static AABB box(StreetDecor model,RoadFixtures.Part part){
        double x0=Double.POSITIVE_INFINITY,y0=x0,z0=x0,x1=-x0,y1=-x0,z1=-x0;
        var corners=new ArrayList<>(part.bottom());corners.addAll(part.top());
        for(var corner:corners){
            var p=local(model,corner);x0=Math.min(x0,p.x());y0=Math.min(y0,p.y());z0=Math.min(z0,p.z());
            x1=Math.max(x1,p.x());y1=Math.max(y1,p.y());z1=Math.max(z1,p.z());
        }
        return new AABB(x0,y0,z0,x1,y1,z1);
    }
    private static boolean joins(AABB a,AABB b){
        double x=Math.min(a.maxX,b.maxX)-Math.max(a.minX,b.minX);
        double y=Math.min(a.maxY,b.maxY)-Math.max(a.minY,b.minY);
        double z=Math.min(a.maxZ,b.maxZ)-Math.max(a.minZ,b.minZ);
        // A supported face or actual volume overlap counts; a mere edge/point does not.
        return x>=-EPS&&y>=-EPS&&z>=-EPS&&((x>EPS?1:0)+(y>EPS?1:0)+(z>EPS?1:0)>=2);
    }
    private static Set<Integer> grounded(List<AABB> boxes,int base){
        var found=new HashSet<Integer>();found.add(base);var queue=new ArrayDeque<Integer>();queue.add(base);
        while(!queue.isEmpty()){
            int at=queue.removeFirst();
            for(int i=0;i<boxes.size();i++)if(!found.contains(i)&&joins(boxes.get(at),boxes.get(i))){found.add(i);queue.addLast(i);}
        }
        return found;
    }
    private static int containing(List<AABB> boxes,double x,double y,double z){
        for(int i=0;i<boxes.size();i++)if(boxes.get(i).contains(x,y,z))return i;
        return -1;
    }
    private static void check(StreetDecor model){
        var preview=StreetDecor.preview(model.kind,model.foot,model.rotation);
        require(model.parts().equals(preview.parts()),"Placed and preview shelters use identical rendered supports at "+model.rotation);
        var solid=model.parts().stream().filter(p->p.visible()&&p.solid()).toList();
        var boxes=solid.stream().map(p->box(model,p)).toList();
        int base=containing(boxes,0,.05,0),back=containing(boxes,-.68,.82,.55),board=containing(boxes,1.02,1.4,.66);
        require(base>=0&&back>=0&&board>=0,"Platform, wooden backrest and information panel all have real geometry");
        var attached=grounded(boxes,base);
        require(attached.contains(back),"Wooden backrest has a continuous face-connected load path to the platform at "+model.rotation);
        require(attached.contains(board),"Information panel has a continuous face-connected load path to the platform at "+model.rotation);
        require(attached.size()==boxes.size(),"Every solid structural part is supported, including both sets of rails, at "+model.rotation);
        require(Math.abs(boxes.get(back).minY-.75)<EPS&&Math.abs(boxes.get(back).maxY-.91)<EPS,
                "The backrest keeps its original height rather than being lowered onto the seat");
        require(Math.abs(boxes.get(board).minY-.82)<EPS&&Math.abs(boxes.get(board).maxY-2.04)<EPS,
                "Information panel keeps its existing readable position");
        for(double x:new double[]{-1.22,-.13}){
            var p=world(model,x,.66,.55);var shapes=new ArrayList<VoxelShape>();
            model.contacts(AABB.ofSize(new Vec3(p.x(),p.y(),p.z()),.01,.01,.01),shapes);
            require(!shapes.isEmpty(),"A visible backrest upright also participates in collision at "+model.rotation);
        }
        for(double y:new double[]{.97,1.64}){
            var p=world(model,.35,y,.725);var shapes=new ArrayList<VoxelShape>();
            model.contacts(AABB.ofSize(new Vec3(p.x(),p.y(),p.z()),.01,.01,.01),shapes);
            require(!shapes.isEmpty(),"Information board mounting rail has matching collision at "+model.rotation);
        }
        require(model.seats().size()==2,"Shelter retains both seats");
        for(int i=0;i<2;i++){
            var expected=world(model,i==0?-1.15:-.20,.56,.26);var seat=model.seats().get(i);
            require(seat.at().distanceTo(new Vec3(expected.x(),expected.y(),expected.z()))<EPS,"Support repair must not shift the seat anchor");
            require(model.seatAt(seat.at())==i,"Both unchanged seats remain independently selectable");
            var interior=world(model,i==0?-1.15:-.20,1.20,-.35);var shapes=new ArrayList<VoxelShape>();
            model.contacts(AABB.ofSize(new Vec3(interior.x(),interior.y(),interior.z()),.1,.5,.1),shapes);
            require(shapes.isEmpty(),"Support repair leaves the front of the seat accessible");
        }
    }
    public static int run(){
        checks=0;
        for(int rotation=0;rotation<24;rotation++)check(new StreetDecor(UUID.randomUUID(),UUID.randomUUID(),StreetDecor.Kind.BUS_SHELTER,new Point3(10.25,64.1,-9.4),rotation));
        return checks;
    }
    public static void main(String[] args){System.out.println("Bus shelter supports: "+run()+" checks passed");}
    private BusShelterSupportVerification(){}
}
