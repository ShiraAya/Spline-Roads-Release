package com.sora.splineroads.editor.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sora.splineroads.editor.MetroPlan;
import com.sora.splineroads.editor.MetroWorks;
import com.sora.splineroads.editor.MetroPlan.*;
import java.util.*;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** X-ray view of the approved station envelopes and MTR's directed RailMath
 * samples. No game objects or guessed spline geometry are needed for drawing. */
final class MetroPreview {
    private static final int OUT=0xff53ddff,BACK=0xffffaf55,PLATFORM=0xfff6edaf,ACCESS=0xff69f5af;
    static final int ORIGINAL=0xffc9b1ff;
    static final int[] colors={OUT,BACK,PLATFORM,ACCESS};
    private record Face(Vec3 a,Vec3 b,Vec3 c,Vec3 d,int argb){
        void draw(VertexConsumer out,Matrix4f m){
            vertex(out,m,a);vertex(out,m,b);vertex(out,m,c);vertex(out,m,d);
        }
        private void vertex(VertexConsumer out,Matrix4f m,Vec3 p){
            out.vertex(m,(float)p.x,(float)p.y,(float)p.z).color(argb).endVertex();
        }
    }
    private record Section(AABB area,List<Face> faces){}
    private final List<Section> sections=new ArrayList<>();
    private final Vec3 along,across;
    private static int tint(int rgb,int alpha){return rgb&0xffffff|alpha<<24;}

    MetroPreview(MetroPlan plan,long[] entrances){
        this(plan,entrances,false,true);
    }
    private MetroPreview(Direction axis){
        along=Vec3.atLowerCornerOf(axis.getNormal());
        across=Vec3.atLowerCornerOf(axis.getClockWise().getNormal());
    }
    MetroPreview(MetroPlan plan,long[] entrances,boolean draft,boolean route){
        this(plan.forward());
        boolean transit=!plan.markers();
        var stops=plan.request().stops();
        if(plan.request().mode()==Mode.LINK){
            // The stations are already built. Mark only the ends used by the
            // new spans, using each station's own length, orientation and track spacing.
            var a=plan.request().sites().get(0);var b=plan.request().sites().get(1);
            int first=plan.request().linkSide(0),last=plan.request().linkSide(1);
            endpoints(a,first);endpoints(b,last);
            if(plan.request().access())endpoints(a,-first);
            if(plan.request().turnback())endpoints(b,-last);
        }else{
            boolean extending=plan.request().mode()==Mode.EXTEND;
            if(extending){
                // A crossing station can have a different axis, level, width
                // and layout. Keep the reference geometry in its own frame.
                var sites=plan.request().sites();
                for(int i=sites.size()-1;i>=0;i--){
                    var site=sites.get(i);
                    var original=new MetroPreview(site.forward());
                    original.station(site.stop(),site.length(),true,true);
                    if(site.transfer().size()>1)original.passage(site.transfer(),false);
                    int intensity=i==0?2:1;
                    for(var section:original.sections){
                        section.faces.replaceAll(f->new Face(f.a,f.b,f.c,f.d,tint(ORIGINAL,(f.argb>>>24)*intensity/3)));
                        sections.add(section);
                    }
                }
            }
            for(int i=0;i<stops.size();i++)station(stops.get(i),plan.request().length(i),transit,false);
            int index=0;
            if(route)for(var path:draft?MetroWorks.sketch(plan):MetroWorks.connections(plan)){
                if(path.isEmpty())continue;
                passage(path,index<entrances.length&&path.get(0).equals(BlockPos.of(entrances[index])));
                index++;
            }
        }
        if(transit)for(var span:plan.spans())track(span);
    }
    private void endpoints(Site site,int side){
        for(int track=1;track<=2;track++){
            var p=Vec3.atBottomCenterOf(site.node(side,track)).add(0,.18,0);
            var faces=new ArrayList<Face>();
            var u=along.scale(1.4);var v=across.scale(1.4);
            for(int k:new int[]{-1,1}){
                var a=p.add(u.scale(k));var b=p.add(v.scale(k));
                strip(faces,a.subtract(v),a.add(v),.25,PLATFORM);
                strip(faces,b.subtract(u),b.add(u),.25,PLATFORM);
            }
            sections.add(new Section(new AABB(p,p).inflate(2),faces));
        }
    }
    private void station(Stop stop,int length,boolean transit,boolean original){
        var faces=new ArrayList<Face>();
        var p=Vec3.atBottomCenterOf(stop.center());
        boolean high=stop.level()==Level.ELEVATED;
        int floor=switch(stop.level()){case GROUND->-1;case UNDERGROUND->-2;case ELEVATED->-3;};
        int body=stop.island()?stop.spacing()+4:stop.width()+5;
        var bodyArea=envelope(faces,p,length/2.0+2.5,body+.5,floor,stop.level()==Level.UNDERGROUND?7:8,0x4c152943);
        double half=length/2.0;
        double radius=stop.width()*.5;
        if(stop.island()){
            platform(faces,p,(stop.width()%2==0?.5:0),radius,half);
            flight(faces,p,0,high,stop.width()>=9);
        }else for(int sign:new int[]{-1,1}){
            platform(faces,p,sign*(4.5+radius),radius,half);
            flight(faces,p,sign*(5+stop.width()/2),high,stop.width()>=7);
        }
        var hall=p.add(0,stop.hallY()-stop.y(),0);
        var hallArea=envelope(faces,hall,11.5,stop.halfWidth()+.5,-1,high?6:5,tint(ACCESS,63));
        if(original){
            for(int track=1;track<=2;track++){
                var rail=p.add(across.scale(stop.trackOffset(track)));
                var reach=along.scale(half+4);
                strip(faces,rail.subtract(reach),rail.add(reach),.46,ORIGINAL);
            }
        }
        if(!transit)for(int side:new int[]{-1,1})for(int track=1;track<=2;track++){
            var q=p.add(across.scale(stop.trackOffset(track))).add(along.scale(side*half));
            for(int dist:new int[]{0,4}){
                var pos=q.add(along.scale(side*dist));
                envelope(faces,pos,.5,.5,0,1,OUT);
                strip(faces,pos.subtract(along.scale(.5)).add(0,1,0),pos.add(along.scale(.5)).add(0,1,0),.5,OUT);
            }
        }
        sections.add(new Section(bodyArea.minmax(hallArea).inflate(4),faces));
    }
    private AABB envelope(List<Face> faces,Vec3 p,double u,double v,int floor,int top,int floorColor){
        var a=p.add(0,floor,0).subtract(along.scale(u)).subtract(across.scale(v));
        var b=a.add(along.scale(2*u));var c=b.add(across.scale(2*v));var d=a.add(across.scale(2*v));
        var ceiling=new Vec3(0,top-floor,0);
        faces.add(new Face(a,b,c,d,floorColor));
        for(var edge:List.of(new Vec3[]{a,b},new Vec3[]{b,c},new Vec3[]{c,d},new Vec3[]{d,a})){
            faces.add(new Face(edge[0],edge[1],edge[1].add(ceiling),edge[0].add(ceiling),0x36539cb3));
            strip(faces,edge[0].add(ceiling),edge[1].add(ceiling),.19,0xb3effaff);
        }
        return new AABB(a,c.add(ceiling));
    }
    private void platform(List<Face> faces,Vec3 center,double offset,double radius,double half){
        var p=center.add(across.scale(offset)).add(0,1,0);
        var start=p.subtract(along.scale(half+1.5));var end=p.add(along.scale(half+1.5));
        strip(faces,start,end,radius,tint(PLATFORM,155));
        for(int edge:new int[]{-1,1}){
            var shift=across.scale(edge*(radius-.3));
            strip(faces,start.add(shift),end.add(shift),.20,PLATFORM);
        }
    }
    private void flight(List<Face> faces,Vec3 p,int offset,boolean high,boolean wide){
        var landing=p.add(across.scale(offset)).add(0,high?-7:7,0);
        for(int sign:new int[]{-1,1}){
            var d=along.scale(sign);
            stairs(faces,landing.add(d.scale(2)),landing.add(d.scale(high?11:9)).add(0,high?8:-6,0),wide?1.5:.5);
        }
    }
    private static void stairs(List<Face> faces,Vec3 from,Vec3 to,double radius){
        strip(faces,from,to,radius,tint(ACCESS,170));
        int count=(int)Math.abs(to.y-from.y);
        var step=to.subtract(from).multiply(1,0,1).normalize();
        for(int i=1;i<=count;i++){
            var p=from.lerp(to,i/(count+1.0));
            strip(faces,p.subtract(step.scale(.15)),p.add(step.scale(.15)),radius,0xffd7ffec);
        }
    }
    private void passage(List<BlockPos> points,boolean entry){
        var faces=new ArrayList<Face>();
        var start=Vec3.atBottomCenterOf(points.get(0));
        var area=new AABB(start,start);
        var a=start;
        for(int i=1;i<points.size();i++){
            var b=Vec3.atBottomCenterOf(points.get(i));
            area=area.minmax(new AABB(a,b));
            strip(faces,a,b,2.5,tint(ACCESS,80));
            if(a.y==b.y)strip(faces,a,b,1.5,tint(ACCESS,180));
            else stairs(faces,a,b,1.5);
            if(entry&&i==1){
                var d=b.subtract(a).normalize();var across=new Vec3(-d.z*2.5,0,d.x*2.5);
                var tail=a.subtract(d.scale(3)).add(0,4.65,0);
                var head=tail.add(d.scale(6.5));
                strip(faces,tail,head,.26,0xfff6fffc);
                for(int sign:new int[]{1,-1})strip(faces,head,head.subtract(d.scale(2.1)).add(across.scale(sign*.63)),.31,0xfff6fffc);
                var s=a.subtract(d.scale(.5));var t=a.add(d.scale(2.5));
                for(int k:new int[]{-1,1}){
                    var left=s.add(across.scale(k));var right=t.add(across.scale(k));
                    faces.add(new Face(left,right,right.add(0,4,0),left.add(0,4,0),tint(ACCESS,120)));
                }
                strip(faces,s.add(0,4,0),t.add(0,4,0),2.5,tint(ACCESS,175));
            }
            a=b;
        }
        sections.add(new Section(area.inflate(5),faces));
    }
    private static void strip(List<Face> faces,Vec3 a,Vec3 b,double width,int color){
        var d=b.subtract(a);double length=d.horizontalDistance();
        if(length<1e-6)return;
        var side=new Vec3(-d.z*width/length,0,d.x*width/length);
        faces.add(new Face(a.subtract(side),a.add(side),b.add(side),b.subtract(side),color));
    }
    private void track(Span span){
        var path=span.samples();
        int color=switch(span.track()){case 1->OUT;case 2->BACK;default->ACCESS;};
        for(int start=0;start+1<path.size();start+=32){
            var group=new ArrayList<Face>();
            var area=new AABB(path.get(start),path.get(start));
            for(int i=start+1;i<=Math.min(start+32,path.size()-1);i++){
                var a=path.get(i-1);var b=path.get(i);
                area=area.minmax(new AABB(a,b));
                if(span.kind()!=Kind.PLATFORM)strip(group,a,b,3.85,tint(color,65));
                strip(group,a,b,.82,tint(color,228));
                if(span.track()!=0&&i%32==15){
                    var d=b.subtract(a).normalize();var wing=new Vec3(-d.z*1.9,0,d.x*1.9);
                    var tip=b.add(d.scale(2.2));var tail=b.subtract(d.scale(1.4));
                    strip(group,tail.add(wing),tip,.42,0xfff6ffff);
                    strip(group,tail.subtract(wing),tip,.42,0xfff6ffff);
                }
            }
            sections.add(new Section(area.inflate(4),group));
        }
    }
    void draw(VertexConsumer out,Matrix4f matrix,Frustum frustum){
        for(var section:sections)if(frustum.isVisible(section.area))
            for(var face:section.faces)face.draw(out,matrix);
    }
}
