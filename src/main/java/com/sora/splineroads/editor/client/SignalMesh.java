package com.sora.splineroads.editor.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sora.splineroads.graph.*;
import com.sora.splineroads.legacy22.*;
import com.sora.splineroads.legacy22.RoadGeometry.V;
import com.sora.splineroads.legacy22.RoadStructures.Material;
import com.sora.splineroads.legacy22.RoadStructures.Part;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** Use the same housing, lens, mounting spine and tapered mast geometry as SR 2.2. */
final class SignalMesh {
    private record Aspect(List<RoadSurface.Face> unlit,List<RoadSurface.Face> illuminated){}
    private record Model(List<RoadSurface.Face> frame,List<Aspect> lamps){}
    private static final Map<TrafficSignals.Head,Model> cache=new WeakHashMap<>();
    private static V vertex(Point3 p){return new V(p.x(),p.y(),p.z());}
    private static Model build(TrafficSignals.Head head){
        var origin=vertex(head.origin());var front=new V(head.frontX(),0,head.frontZ());
        var material=switch(head.kind()){
            case VEHICLE->Material.SIGNAL_VEHICLE;case LEFT->Material.SIGNAL_LEFT;case PEDESTRIAN->Material.SIGNAL_PEDESTRIAN;
        };
        var housing=new Part(origin,origin.add(front.mul(.939)),.657,1.594,false,material);
        var frame=new ArrayList<>(RoadJunctionSignalModel.faces(housing,false,0));
        if(head.kind()!=TrafficSignals.HeadKind.LEFT&&head.pole().solid()){
            var foot=vertex(head.pole().a());
            frame.addAll(RoadPoleModel.faces(new Part(foot.sub(front.mul(.35)),foot.add(front.mul(.35)),.7,1,false,Material.CB_BASE)));
            frame.addAll(RoadPoleModel.faces(new Part(foot.sub(front.mul(.19)),foot.add(front.mul(.19)),.38,head.pole().height(),false,Material.CB_POST)));
            if(head.kind()==TrafficSignals.HeadKind.VEHICLE){
                var far=origin;
                if(!head.clock().mounts().get(head.port()).leftLanes().isEmpty()){
                    var arrow=origin.add(front.left());
                    if(arrow.distance(foot)>far.distance(foot))far=arrow;
                }
                double y=origin.y()+.796875;
                var top=new V(foot.x(),y,foot.z());var end=new V(far.x(),y,far.z());
                end=end.add(end.sub(top).horizontalUnit().mul(.5));
                frame.addAll(RoadPoleModel.faces(new Part(top,end,.22,.22,false,Material.CB_ARM)));
            }
        }
        var lamps=new ArrayList<Aspect>();
        for(int state=0;state<3;state++){
            var lenses=RoadJunctionSignalModel.faces(housing,true,state);
            lamps.add(new Aspect(lenses.stream().filter(f->!f.emissive()).toList(),
                    lenses.stream().filter(RoadSurface.Face::emissive).toList()));
        }
        return new Model(frame,lamps);
    }
    static double hit(net.minecraft.world.phys.Vec3 eye,net.minecraft.world.phys.Vec3 dir,TrafficSignals.Head head){
        double closest=Double.POSITIVE_INFINITY;
        var model=cache.computeIfAbsent(head,SignalMesh::build);
        for(var face:model.frame()){
            var points=face.points();var a=vec(points.get(0));
            for(int i=1;i+1<points.size();i++)closest=Math.min(closest,GantryPicking.triangle(eye,dir,a,vec(points.get(i)),vec(points.get(i+1))));
        }
        return closest;
    }
    private static net.minecraft.world.phys.Vec3 vec(V p){return new net.minecraft.world.phys.Vec3(p.x(),p.y(),p.z());}
    static void ghost(VertexConsumer v,Matrix4f m,TrafficSignals.Head head){
        for(var face:cache.computeIfAbsent(head,SignalMesh::build).frame()){
            var points=face.points();
            for(int i=1;i+1<points.size();i++)for(var p:List.of(points.get(0),points.get(i),points.get(i+1),points.get(i+1)))
                v.vertex(m,(float)p.x(),(float)p.y(),(float)p.z()).color(119,212,255,112).endVertex();
        }
    }
    /** Installed heads own their buffers until their road is replaced or its resources are reloaded. */
    static final class Installed {
        private final TrafficSignals.Head head;
        private final BlockPos sample;
        private final AABB bounds;
        private RoadMesh frame;
        private final RoadMesh[] lamps=new RoadMesh[3];
        private int ambient;
        private final TickLightCache lighting=new TickLightCache();
        private final java.util.function.IntSupplier readLight;
        private long phaseTick=Long.MIN_VALUE;
        private int state;

        Installed(TrafficSignals.Head head){
            this.head=head;
            var p=head.origin();var foot=head.pole().a();
            sample=BlockPos.containing(p.x(),p.y(),p.z());
            readLight=()->LevelRenderer.getLightColor(Minecraft.getInstance().level,sample);
            bounds=new AABB(p.x(),p.y(),p.z(),foot.x(),foot.y(),foot.z()).inflate(2);
        }
        void queue(Frustum frustum,Matrix4f view,Vec3 eye,long time,RoadMesh.Batches draws){
            if(!frustum.isVisible(bounds))return;
            int light=lighting.get(time,readLight);
            if(frame==null||light!=ambient){
                closeGeometry();ambient=light;
                frame=bake(-1);
            }
            if (phaseTick != time) {
                state=phase(head,time);
                phaseTick=time;
            }
            if(lamps[state]==null)lamps[state]=bake(state);
            frame.queue(draws,view,eye);
            lamps[state].queue(draws,view,eye);
        }
        private RoadMesh bake(int state){
            var mesh=new RoadMesh(head.origin());
            try{
                var model=cache.computeIfAbsent(head,SignalMesh::build);
                var opaque=mesh.getBuffer(RoadMesh.signBody);
                if(state<0)faces(opaque,mesh.local,model.frame(),ambient,1,head.origin());
                else{
                    var aspect=model.lamps().get(state);
                    faces(opaque,mesh.local,aspect.unlit(),ambient,1,head.origin());
                    faces(mesh.getBuffer(RoadMesh.signalLenses),mesh.local,aspect.illuminated(),LightTexture.FULL_BRIGHT,lensExposure(),head.origin());
                }
                mesh.upload();return mesh;
            }catch(RuntimeException ex){mesh.close();throw ex;}
        }
        void close(){lighting.invalidate();closeGeometry();}
        private void closeGeometry(){
            if(frame!=null){frame.close();frame=null;}
            for(int i=0;i<lamps.length;i++)if(lamps[i]!=null){lamps[i].close();lamps[i]=null;}
        }
    }
    private static int phase(TrafficSignals.Head head,long time){
        return head.kind()==TrafficSignals.HeadKind.PEDESTRIAN?head.clock().pedestrian(head.port(),time):
                head.clock().lamp(head.port(),time,head.kind()==TrafficSignals.HeadKind.LEFT);
    }
    private static float lensExposure(){return RoadMesh.terrainPavement?.47f:1;}
    private static final Point3 WORLD_ORIGIN=new Point3(0,0,0);
    static void draw(MultiBufferSource buffers,Matrix4f m,TrafficSignals.Head head,long time){
        var model=cache.computeIfAbsent(head,SignalMesh::build);
        int state=phase(head,time);
        var o=head.origin();
        int light=LevelRenderer.getLightColor(Minecraft.getInstance().level,BlockPos.containing(o.x(),o.y(),o.z()));
        var aspect=model.lamps().get(state);
        var opaque=buffers.getBuffer(RoadMesh.signBody);
        faces(opaque,m,model.frame(),light,1,WORLD_ORIGIN);
        faces(opaque,m,aspect.unlit(),light,1,WORLD_ORIGIN);
        // An opaque emissive pass writes the lens colour once, independently of the housing's lighting.
        // Shader packs expose emissive sources through HDR and bloom; leave headroom for the lens hue.
        faces(buffers.getBuffer(RoadMesh.signalLenses),m,aspect.illuminated(),LightTexture.FULL_BRIGHT,lensExposure(),WORLD_ORIGIN);
    }
    private static void faces(VertexConsumer v,Matrix4f m,List<RoadSurface.Face> faces,int ambient,float intensity,Point3 origin){
        for(var face:faces){
            var points=face.points();var a=points.get(0);var b=points.get(1);var c=points.get(2);
            var normal=new org.joml.Vector3f((float)(b.x()-a.x()),(float)(b.y()-a.y()),(float)(b.z()-a.z()))
                    .cross((float)(c.x()-a.x()),(float)(c.y()-a.y()),(float)(c.z()-a.z()));
            if(normal.lengthSquared()<1e-16f)continue;
            int dominant=Math.abs(normal.y)>Math.abs(normal.x)&&Math.abs(normal.y)>Math.abs(normal.z)?1:Math.abs(normal.x)>Math.abs(normal.z)?0:2;
            m.transformDirection(normal).normalize();
            int color=face.color(),red=Math.round((color>>16&255)*intensity),green=Math.round((color>>8&255)*intensity),blue=Math.round((color&255)*intensity);
            for(int j=1;j+1<points.size();j++){
                for(int corner=0;corner<4;corner++){
                    var p=points.get(corner==0?0:corner==1?j:j+1);
                    float u=(float)(dominant==0?p.z()-a.z():p.x()-a.x()),vCoord=(float)(dominant==1?p.z()-a.z():p.y()-a.y());
                    v.vertex(m,(float)(p.x()-origin.x()),(float)(p.y()-origin.y()),(float)(p.z()-origin.z())).color(red,green,blue,255)
                            .uv(u,vCoord).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(face.emissive()?LightTexture.FULL_BRIGHT:ambient)
                            .normal(normal.x,normal.y,normal.z).endVertex();
                }
            }
        }
    }
    private SignalMesh(){}
}
