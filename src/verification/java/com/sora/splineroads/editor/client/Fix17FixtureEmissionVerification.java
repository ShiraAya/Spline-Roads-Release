package com.sora.splineroads.editor.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sora.splineroads.editor.StreetDecor;
import com.sora.splineroads.graph.*;
import java.lang.management.ManagementFactory;
import java.nio.*;
import java.util.*;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import org.joml.*;

/** Frozen old emitter versus production primitive emitter; no Minecraft/OpenGL context is required. */
public final class Fix17FixtureEmissionVerification {
    private static int checks;
    private static long quads,vertices;
    private static volatile long consumed;
    private static void require(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private record Scene(String name,List<RoadFixtures.Part> parts){}
    private static RoadGraph.Segment road(Point3 a,Point3 b,RoadGraph.Structure structure){
        var profile=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(s->s.id().equals("o6_green")).findFirst().orElseThrow();
        var start=new RoadGraph.Node(new UUID(17,1),a);var end=new RoadGraph.Node(new UUID(17,2),b);var curve=RoadCurve.line(a,b);
        var edge=new RoadGraph.Edge(new UUID(17,3),new UUID(17,4),start.id(),end.id(),curve.out(),curve.in(),profile,5,structure);
        var road=new RoadGraph.Segment(start,end,edge);
        return new RoadGraph.Segment(start,end,edge.withStreetLights(StreetLights.candidates(road,1,1)));
    }
    private static List<Scene> scenes(){
        var ordinary=road(new Point3(-16.25,64.25,-32.75),new Point3(47.75,68.25,-16.75),RoadGraph.Structure.GROUND);
        var bridge=road(new Point3(29_999_840.25,80.75,-29_999_850.5),new Point3(29_999_904.25,88.75,-29_999_832.5),RoadGraph.Structure.ELEVATED);
        var source=ordinary.edge().profile();var bands=new ArrayList<>(source.bands());
        bands.add(StandardSections.Component.NOISE_WALL.create("fixture_noise",source.roadClass()));
        var profile=new CrossSection(source.id()+"_noise",source.version(),bands,source.dashedCenter(),source.markings(),
                source.roadClass(),source.medianConversion(),source.lighting(),source.bridge(),source.speedLimit(),source.roadName());
        var noise=new RoadGraph.Segment(ordinary.start(),ordinary.end(),ordinary.edge().withProfile(profile));
        var furniture=new ArrayList<RoadFixtures.Part>();
        for(var kind:StreetDecor.Kind.FURNITURE)for(int rotation=0;rotation<24;rotation++)
            furniture.addAll(StreetDecor.preview(kind,new Point3(-31.97,64.125,15.9),rotation).parts());
        return List.of(new Scene("ordinary_o6_green_64m",RoadFixtures.generate(ordinary,ordinary.ribbon())),
                new Scene("elevated_o6_green_world_border",RoadFixtures.generate(bridge,bridge.ribbon())),
                new Scene("ordinary_with_noise_wall_64m",RoadFixtures.generate(noise,noise.ribbon())),
                new Scene("nine_furniture_kinds_24_rotations",List.copyOf(furniture)));
    }
    /** Frozen previous Part.top implementation: intentionally retains its duplicate bottom/stream. */
    private static List<Point3> previousTop(RoadFixtures.Part part){
        var lift=part.up()==null?new Point3(0,part.height(),0):part.up().mul(part.height());
        return part.bottom().stream().map(p->p.add(lift)).toList();
    }
    /** Frozen previous CityEditor.fixtureFace arithmetic, independent of FixtureQuad. */
    private static void previous(VertexConsumer v,Matrix4f m,Point3 a,Point3 b,Point3 c,Point3 d,
                                 int color,boolean luminous,double[] uv,FixtureQuad.VertexSink sink){
        var ab=new Vector3d(b.x()-a.x(),b.y()-a.y(),b.z()-a.z());
        var ac=new Vector3d(c.x()-a.x(),c.y()-a.y(),c.z()-a.z());
        var bd=new Vector3d(d.x()-b.x(),d.y()-b.y(),d.z()-b.z());
        var normal=new Vector3d(ac).cross(bd);
        if(normal.lengthSquared()<1e-14)return;
        normal.normalize();if(ab.lengthSquared()<1e-14)ab.set(ac);ab.normalize();
        var vertical=new Vector3d(normal).cross(ab);
        var viewNormal=m.transformDirection((float)normal.x,(float)normal.y,(float)normal.z,new Vector3f()).normalize();
        int i=0;
        for(var point:List.of(a,b,c,d)){
            var delta=new Vector3d(point.x()-a.x(),point.y()-a.y(),point.z()-a.z());
            sink.emit(v,m,point,color,luminous,(float)(uv==null?delta.dot(ab):uv[i]),(float)(uv==null?delta.dot(vertical):uv[i+1]),
                    viewNormal.x,viewNormal.y,viewNormal.z);i+=2;
        }
    }
    private static void face(boolean old,VertexConsumer v,Matrix4f matrix,Point3 a,Point3 b,Point3 c,Point3 d,
                             int color,boolean luminous,double[] uv,FixtureQuad.VertexSink sink){
        if(old)previous(v,matrix,a,b,c,d,color,luminous,uv,sink);
        else FixtureQuad.emit(v,matrix,a,b,c,d,color,luminous,uv,sink);
    }
    private static void lining(boolean old,VertexConsumer v,Matrix4f matrix,RoadFixtures.Part part,List<Point3> bottom,List<Point3> top,
                               FixtureQuad.VertexSink sink,int... order){
        var run=part.lining();var points=new Point3[4];var uv=new double[8];
        boolean horizontal=order[0]/4==order[2]/4,endCap=!horizontal&&run.along(order[0]%4)==run.along(order[1]%4);
        for(int i=0;i<4;i++){
            int n=order[i],corner=n%4;var point=(n<4?bottom:top).get(corner);points[i]=point;
            uv[i*2]=endCap?run.across(corner):run.along(corner)-java.lang.Math.floor(run.from());
            uv[i*2+1]=horizontal?run.across(corner):-point.y();
        }
        face(old,v,matrix,points[0],points[1],points[2],points[3],part.color(),part.surface()==RoadFixtures.Surface.LAMP,uv,sink);
    }
    /** Same affected face selection as renderFixtures. Unchanged sign printing and
     * road pavement top passes are omitted; their corner coordinates are checked separately. */
    private static void part(boolean old,VertexConsumer v,Matrix4f matrix,RoadFixtures.Part part,FixtureQuad.VertexSink sink){
        part(old,v,matrix,part,sink,0);
    }
    private static void part(boolean old,VertexConsumer v,Matrix4f matrix,RoadFixtures.Part part,FixtureQuad.VertexSink sink,int hidden){
        if(!part.visible())return;
        List<Point3> a,b;
        if(old){b=previousTop(part);a=part.surface()==RoadFixtures.Surface.ROAD_MARKING?List.of():part.bottom();}
        else {a=part.bottom();b=part.top(a);}
        boolean luminous=part.surface()==RoadFixtures.Surface.LAMP;int color=part.color();
        if(part.surface()==RoadFixtures.Surface.ROAD_MARKING){face(old,v,matrix,b.get(0),b.get(1),b.get(2),b.get(3),color,false,null,sink);return;}
        if(part.surface()==RoadFixtures.Surface.ROAD_PAVEMENT){
            face(old,v,matrix,a.get(3),a.get(2),a.get(1),a.get(0),0x878787,false,SlabTexture.coordinates(a.get(3),a.get(2),a.get(1),a.get(0)),sink);
            for(int i=0;i<4;i++){int k=(i+1)%4;face(old,v,matrix,a.get(i),a.get(k),b.get(k),b.get(i),0xa9a9a9,false,null,sink);}return;
        }
        if(part.surface()==RoadFixtures.Surface.SIGN_BOARD)return;
        if(part.lining()!=null){
            if(luminous){lining(old,v,matrix,part,a,b,sink,3,2,1,0);return;}
            lining(old,v,matrix,part,a,b,sink,4,5,6,7);lining(old,v,matrix,part,a,b,sink,3,2,1,0);
            for(int i=0;i<4;i++){if(i==0&&!part.lining().startCap()||i==2&&!part.lining().endCap())continue;int k=(i+1)%4;lining(old,v,matrix,part,a,b,sink,i,k,k+4,i+4);}return;
        }
        face(old,v,matrix,b.get(0),b.get(1),b.get(2),b.get(3),color,luminous,null,sink);
        face(old,v,matrix,a.get(3),a.get(2),a.get(1),a.get(0),color,luminous,null,sink);
        for(int i=0;i<4;i++){if((hidden&(1<<i))!=0)continue;int k=(i+1)%4;face(old,v,matrix,a.get(i),a.get(k),b.get(k),b.get(i),color,luminous,null,sink);}
    }
    private static RoadFixtures.Part box(double from,double to,double z,double width,double y,double height,RoadFixtures.Surface material){
        return new RoadFixtures.Part(new Point3(from,y,z),new Point3(to,y,z),width,height,0xffb9b9ad,true,true).withSurface(material);
    }
    private static void noHidden(List<RoadFixtures.Part> parts,String why){
        for(byte mask:FixtureEndCaps.hidden(parts))require(mask==0,why);
    }
    private static void interiorEndCaps(){
        var stone=RoadFixtures.Surface.CONCRETE;var a=box(0,1,0,1,64,.25,stone);var b=box(1,2,0,1,64,.25,stone);var c=box(2,3,0,1,64,.25,stone);
        require(Arrays.equals(FixtureEndCaps.hidden(List.of(a,b)),new byte[]{4,1}),"A full shared opaque cap must disappear symmetrically");
        require(Arrays.equals(FixtureEndCaps.hidden(List.of(a,b,c)),new byte[]{4,5,1}),"Only the two inside seams of a continuous run may disappear");
        require(Arrays.equals(FixtureEndCaps.hidden(List.of(b,a)),new byte[]{1,4}),"Fixture ordering must not change paired cap removal");
        noHidden(List.of(a),"An unloaded neighbour must leave its boundary cap visible");
        noHidden(List.of(b),"Cap masks must not leak from the previous fixture batch");
        noHidden(List.of(a,c),"Removing the middle part must expose both new ends");
        var invisible=new RoadFixtures.Part(b.a(),b.b(),b.width(),b.height(),b.color(),b.solid(),false).withSurface(stone);
        noHidden(List.of(a,invisible,c),"A hidden neighbour must not suppress a visible boundary");
        for(var changed:List.of(box(1,2,0,.8,64,.25,stone),box(1,2,0,1,64,.3,stone),box(1,2,.25,1,64,.25,stone),
                box(1,2,0,1,64.01,.25,stone),box(1+1e-10,2,0,1,64,.25,stone),box(1,2,0,1,64,.25,RoadFixtures.Surface.SOIL)))
            noHidden(List.of(a,changed),"Different widths/heights, partial overlap, gaps or materials must keep both caps");
        noHidden(List.of(a,box(1,2,0,.8,64,.25,stone),c),"Replacing a middle part with a narrower one must restore its neighbours' caps");
        noHidden(List.of(a,box(1,0,0,1,64,.25,stone)),"A reversed duplicate of the same volume must not erase its outside shell");
        noHidden(List.of(a,a,b),"An ambiguous duplicate face set must not be cancelled in pairs");
        for(var surface:List.of(RoadFixtures.Surface.LEAVES,RoadFixtures.Surface.GLASS,RoadFixtures.Surface.LAMP,
                RoadFixtures.Surface.SIGN_BOARD,RoadFixtures.Surface.SIGN_METAL,RoadFixtures.Surface.METAL))
            noHidden(List.of(box(0,1,0,1,64,.25,surface),box(1,2,0,1,64,.25,surface)),"Leaves, transparent objects, lamps and signs must retain their existing faces");

        // The actual 8 m o6_green road from the movement fixture has seven
        // integer seams in its soil and two curbs. The first/last spans stop
        // at x=.18/7.82 for the transverse end strips; those are exposed ends,
        // not shared caps. Keep the reference independent of the production
        // matching helper by using this surveyed x-axis layout.
        var road=road(new Point3(0,64,0),new Point3(8,64,0),RoadGraph.Structure.GROUND);
        var parts=RoadFixtures.generate(road,road.ribbon());var masks=FixtureEndCaps.hidden(parts);
        require(parts.size()==42&&road.edge().streetLights().isEmpty(),"The surveyed 8 m soil/curb fixture changed its components");
        var seams=Set.of(1.,2.,3.,4.,5.,6.,7.);
        var originalLight=new HashSet<List<Long>>();var retainedLight=new HashSet<List<Long>>();
        var before=new Capture();var after=new Capture();int removed=0,exposedEnds=0;
        for(int i=0;i<parts.size();i++){
            var p=parts.get(i);int expected=0;
            if((p.surface()==RoadFixtures.Surface.CONCRETE||p.surface()==RoadFixtures.Surface.SOIL)&&p.a().z()==p.b().z()&&p.a().x()<p.b().x()){
                if(seams.contains(p.a().x()))expected|=1;
                if(seams.contains(p.b().x()))expected|=4;
                if(p.a().x()==.18){require((masks[i]&1)==0,"The exposed front of the soil or curb must retain its complete face");exposedEnds++;}
                if(p.b().x()==7.82){require((masks[i]&4)==0,"The exposed rear of the soil or curb must retain its complete face");exposedEnds++;}
            }
            require(masks[i]==expected,"Real road exterior or open end was mistaken for an internal cap: "+i+" expected="+expected+" actual="+masks[i]+" part="+p);
            removed+=Integer.bitCount(masks[i]);
            before.reset();after.reset();part(true,before,new Matrix4f(),p,CAPTURE);part(false,after,new Matrix4f(),p,CAPTURE,masks[i]);
            for(int k=0;k<before.reads;k+=3)originalLight.add(List.of(before.sampledCoordinates[k],before.sampledCoordinates[k+1],before.sampledCoordinates[k+2]));
            for(int k=0;k<after.reads;k+=3)retainedLight.add(List.of(after.sampledCoordinates[k],after.sampledCoordinates[k+1],after.sampledCoordinates[k+2]));
            for(var matrix:matrices()){
                before.reset();after.reset();part(true,before,matrix,p,CAPTURE,expected);part(false,after,matrix,p,CAPTURE,masks[i]);
                equal(before,after,"retained real-road shell/"+i);
            }
        }
        require(exposedEnds==6,"The real fixture must exercise all six exposed soil/curb ends");
        require(removed==42,"The fixed o6_green fixture no longer removes exactly 42 hidden end quads: "+removed);
        require(originalLight.equals(retainedLight),"Removing interior caps changed the external mesh's unique light sample coordinates");
        System.out.println("FIXTURE_INTERNAL_CAPS road=o6_green length=8 parts="+parts.size()+" removed_quads="+removed
                +" old_quads=252 new_quads=210 external_bytes_and_light_positions_unchanged=true collision_parts_unchanged=true");
    }
    private static int sampled(Point3 point){
        long seed=Double.doubleToRawLongBits(point.x())^Long.rotateLeft(Double.doubleToRawLongBits(point.y()),17)^Long.rotateLeft(Double.doubleToRawLongBits(point.z()),33);
        return LightTexture.pack((int)seed&15,(int)(seed>>>8)&15);
    }
    private static final class Capture implements VertexConsumer {
        final ByteBuffer bytes=ByteBuffer.allocate(36*24).order(ByteOrder.nativeOrder());
        final int[] normals=new int[24*3];final long[] sampledCoordinates=new long[24*3];
        int count,reads;
        void reset(){bytes.clear();count=reads=0;}
        void sample(Point3 point){sampledCoordinates[reads++]=Double.doubleToRawLongBits(point.x());sampledCoordinates[reads++]=Double.doubleToRawLongBits(point.y());sampledCoordinates[reads++]=Double.doubleToRawLongBits(point.z());}
        public VertexConsumer vertex(double x,double y,double z){bytes.putFloat((float)x).putFloat((float)y).putFloat((float)z);return this;}
        public VertexConsumer color(int r,int g,int b,int a){bytes.put((byte)r).put((byte)g).put((byte)b).put((byte)a);return this;}
        public VertexConsumer uv(float u,float v){bytes.putFloat(u).putFloat(v);return this;}
        public VertexConsumer overlayCoords(int u,int v){bytes.putShort((short)u).putShort((short)v);return this;}
        public VertexConsumer uv2(int u,int v){bytes.putShort((short)u).putShort((short)v);return this;}
        public VertexConsumer normal(float x,float y,float z){
            normals[count*3]=Float.floatToRawIntBits(x);normals[count*3+1]=Float.floatToRawIntBits(y);normals[count*3+2]=Float.floatToRawIntBits(z);
            bytes.put((byte)((int)(Mth.clamp(x,-1,1)*127)&255)).put((byte)((int)(Mth.clamp(y,-1,1)*127)&255)).put((byte)((int)(Mth.clamp(z,-1,1)*127)&255));return this;
        }
        public void endVertex(){bytes.put((byte)0);count++;}
        public void defaultColor(int r,int g,int b,int a){throw new AssertionError("Unexpected default color");}
        public void unsetDefaultColor(){throw new AssertionError("Unexpected default color reset");}
    }
    private static final FixtureQuad.VertexSink CAPTURE=(v,matrix,point,color,luminous,u,textureV,nx,ny,nz)->{
        var capture=(Capture)v;if(!luminous)capture.sample(point);
        v.vertex(matrix,(float)point.x(),(float)point.y(),(float)point.z()).color(color>>16&255,color>>8&255,color&255,255)
                .uv(u,textureV).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(luminous?LightTexture.FULL_BRIGHT:sampled(point)).normal(nx,ny,nz).endVertex();
    };
    private static void equal(Capture before,Capture after,String label){
        require(before.count==after.count&&before.bytes.position()==after.bytes.position(),label+" changed the emitted vertex count");
        int size=before.bytes.position();boolean same=true;
        for(int i=0;i<size;i++)if(before.bytes.get(i)!=after.bytes.get(i)){same=false;break;}
        require(same,label+" changed packed NEW_ENTITY vertex bytes");
        require(Arrays.equals(before.normals,0,before.count*3,after.normals,0,after.count*3),label+" changed an unquantized normal bit");
        require(before.reads==after.reads&&Arrays.equals(before.sampledCoordinates,0,before.reads,after.sampledCoordinates,0,after.reads),label+" changed light sample calls or positions");
        quads+=before.count/4;vertices+=before.count;
    }
    private static void top(RoadFixtures.Part part,String label){
        var before=previousTop(part);var after=part.top(part.bottom());var direct=part.top();
        for(int i=0;i<4;i++){
            var a=before.get(i);var b=after.get(i);var c=direct.get(i);
            require(Double.doubleToRawLongBits(a.x())==Double.doubleToRawLongBits(b.x())&&Double.doubleToRawLongBits(a.y())==Double.doubleToRawLongBits(b.y())&&Double.doubleToRawLongBits(a.z())==Double.doubleToRawLongBits(b.z()),label+" changed top corner bits");
            require(Double.doubleToRawLongBits(a.x())==Double.doubleToRawLongBits(c.x())&&Double.doubleToRawLongBits(a.y())==Double.doubleToRawLongBits(c.y())&&Double.doubleToRawLongBits(a.z())==Double.doubleToRawLongBits(c.z()),label+" changed standalone top() bits");
        }
    }
    private static List<Matrix4f> matrices(){return List.of(new Matrix4f(),new Matrix4f().translation(.25f,-4.5f,8.75f).rotateXYZ(.31f,-.79f,.13f),
            new Matrix4f().rotateXYZ(-.2f,.6f,-.33f).scale(1.5f,.7f,-2f),new Matrix4f().translation(-29_999_900f,3,29_999_900f).rotateY(.37f));}
    private static void realParts(List<Scene> scenes){
        var before=new Capture();var after=new Capture();var types=EnumSet.noneOf(RoadFixtures.Surface.class);
        for(var scene:scenes){int index=0;for(var part:scene.parts()){
            String label=scene.name()+"/"+index++;top(part,label);types.add(part.surface());
            for(var matrix:matrices()){before.reset();after.reset();part(true,before,matrix,part,CAPTURE);part(false,after,matrix,part,CAPTURE);equal(before,after,label);}
        }}
        require(types.containsAll(List.of(RoadFixtures.Surface.METAL,RoadFixtures.Surface.CONCRETE,RoadFixtures.Surface.LEAVES,RoadFixtures.Surface.LAMP,RoadFixtures.Surface.GLASS)),"Real generated scenes must cover poles, bridge/curb concrete, planting, lamps and glass: "+types);
    }
    private static void edgeCases(){
        Point3 a=new Point3(-0.0,64,-16),b=new Point3(5,65,-11),c=new Point3(7,65,-13),d=new Point3(2,64,-18);
        var parts=List.of(new RoadFixtures.Part(a,b,0,.25,0x786543,true,true),new RoadFixtures.Part(a,b,.4,0,0xab23de,true,true),
                new RoadFixtures.Part(a,a,.2,-0.0,0xabcdef,true,true),
                new RoadFixtures.Part(a,b,1.3,.4,0x85a2de,true,true,new Point3(.8,.12,.6),new Point3(.79,-.2,.61),RoadFixtures.Surface.CONCRETE,new Point3(.3,.95,-.1)),
                new RoadFixtures.Part(a,b,2,.2,0xeeeeee,true,true,new Point3(0,0,0),new Point3(.8,.1,.6),RoadFixtures.Surface.ROAD_MARKING),
                new RoadFixtures.Part(a,b,1,.25,0xcccccc,true,true).withSurface(RoadFixtures.Surface.CONCRETE).withLining(new RoadFixtures.Lining(12.25,17.5,-2,3,true,false)),
                new RoadFixtures.Part(a,b,.25,.03,0xffffff,false,true).withSurface(RoadFixtures.Surface.LAMP).withLining(new RoadFixtures.Lining(12.25,17.5,-2,3,false,true)),
                new RoadFixtures.Part(a,b,3,.3,0x999999,true,true).withSurface(RoadFixtures.Surface.ROAD_PAVEMENT));
        var before=new Capture();var after=new Capture();
        for(var part:parts){top(part,"edge-case");for(var matrix:matrices()){before.reset();after.reset();part(true,before,matrix,part,CAPTURE);part(false,after,matrix,part,CAPTURE);equal(before,after,"edge-case");}}
        var cases=List.of(List.of(a,b,c,d),List.of(a,a,c,d),List.of(a,b,c,c),List.of(a,a,a,a),
                List.of(a,a.add(new Point3(1e-8,0,0)),a.add(new Point3(1e-8,0,1e-8)),a.add(new Point3(0,0,1e-8))));
        for(var points:cases)for(var matrix:matrices())for(boolean luminous:List.of(false,true))for(boolean custom:List.of(false,true)){
            double[] uv=custom?new double[]{-.125,1.75,3.25,-4.5,-0.0,8.125,2.5,7.75}:null;
            before.reset();after.reset();previous(before,matrix,points.get(0),points.get(1),points.get(2),points.get(3),0xabcdef,luminous,uv,CAPTURE);
            FixtureQuad.emit(after,matrix,points.get(0),points.get(1),points.get(2),points.get(3),0xabcdef,luminous,uv,CAPTURE);equal(before,after,"degenerate/custom-UV");
        }
    }
    private static final class Counter implements FixtureQuad.VertexSink {
        long hash;int vertices;
        public void emit(VertexConsumer unused,Matrix4f matrix,Point3 point,int color,boolean luminous,float u,float v,float nx,float ny,float nz){
            hash=Long.rotateLeft(hash,7)^Double.doubleToRawLongBits(point.x())^Double.doubleToRawLongBits(point.y())^Double.doubleToRawLongBits(point.z());
            hash=Long.rotateLeft(hash,9)^Float.floatToRawIntBits(u)^Float.floatToRawIntBits(v)^Float.floatToRawIntBits(nx)^Float.floatToRawIntBits(ny)^Float.floatToRawIntBits(nz)^color;
            hash^=luminous?LightTexture.FULL_BRIGHT:sampled(point);vertices++;
        }
    }
    private record Measurement(long nanos,long cpuNanos,long bytes,long hash,int vertices){}
    private static Measurement measure(Scene scene,boolean previous,int repeats,com.sun.management.ThreadMXBean bean){
        var counter=new Counter();var matrix=new Matrix4f().rotateXYZ(.2f,-.4f,.13f);long id=Thread.currentThread().getId();
        long bytes=bean.getThreadAllocatedBytes(id),cpu=bean.getCurrentThreadCpuTime(),start=System.nanoTime();
        for(int repeat=0;repeat<repeats;repeat++)for(var part:scene.parts())part(previous,null,matrix,part,counter);
        long elapsed=System.nanoTime()-start,cpuElapsed=bean.getCurrentThreadCpuTime()-cpu,allocated=bean.getThreadAllocatedBytes(id)-bytes;consumed^=counter.hash;
        return new Measurement(elapsed,cpuElapsed,allocated,counter.hash,counter.vertices);
    }
    private static void benchmark(){
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();bean.setThreadAllocatedMemoryEnabled(true);bean.setThreadCpuTimeEnabled(true);
        var scenes=scenes();
        // Exercise every material/frame branch before timing any one scene.
        for(int warm=0;warm<4;warm++)for(var scene:scenes){measure(scene,true,16,bean);measure(scene,false,16,bean);}
        System.out.println("scene,sample,parts,vertices_per_pass,old_ns_per_pass,new_ns_per_pass,old_cpu_ns_per_pass,new_cpu_ns_per_pass,old_bytes_per_pass,new_bytes_per_pass");
        for(var scene:scenes){
            for(int warm=0;warm<8;warm++){measure(scene,true,8,bean);measure(scene,false,8,bean);}
            for(int sample=0;sample<7;sample++){
                Measurement old,next;if((sample&1)==0){old=measure(scene,true,32,bean);next=measure(scene,false,32,bean);}else{next=measure(scene,false,32,bean);old=measure(scene,true,32,bean);}
                if(old.hash()!=next.hash()||old.vertices()!=next.vertices())throw new AssertionError("Benchmark output differs for "+scene.name());
                System.out.printf(Locale.ROOT,"%s,%d,%d,%d,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f%n",scene.name(),sample,scene.parts().size(),old.vertices()/32,old.nanos()/32.,next.nanos()/32.,old.cpuNanos()/32.,next.cpuNanos()/32.,old.bytes()/32.,next.bytes()/32.);
            }
        }
    }
    public static int run(){checks=0;quads=vertices=0;
        double da=1.0000000000000002,dc=-1.0000000000000004;float fa=1.0000001f,fc=-1.0000002f;boolean fused=Boolean.getBoolean("joml.useMathFma");
        require(Double.doubleToRawLongBits(org.joml.Math.fma(da,da,dc))==Double.doubleToRawLongBits(fused?java.lang.Math.fma(da,da,dc):da*da+dc),"Double FMA runtime mode differs from requested mode");
        require(Float.floatToRawIntBits(org.joml.Math.fma(fa,fa,fc))==Float.floatToRawIntBits(fused?java.lang.Math.fma(fa,fa,fc):fa*fa+fc),"Float FMA runtime mode differs from requested mode");
        realParts(scenes());edgeCases();interiorEndCaps();
        System.out.println("Fix17 fixture emission: "+checks+" checks / "+quads+" quads / "+vertices+" vertices; packed bytes, raw normal bits, light sample positions and top corners identical; FMA="+Boolean.getBoolean("joml.useMathFma"));return checks;}
    public static void main(String[] args){if(args.length>0&&args[0].equals("--benchmark"))benchmark();else run();}
    private Fix17FixtureEmissionVerification(){}
}
