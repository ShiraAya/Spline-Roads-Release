package com.sora.splineroads.editor;

import com.sora.splineroads.graph.Point3;
import java.nio.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;
import org.joml.FrustumIntersection;
import org.lwjgl.system.MemoryUtil;
import static org.lwjgl.opengl.GL33C.*;

/** Draw original fractional road cross sections in DH's opaque framebuffer before its
 * fog/composite pass. The vanilla depth buffer is never stretched to cover distant terrain. */
public final class FarRoadRenderer {
    private static final boolean ENABLED=Boolean.parseBoolean(System.getProperty("splineroads.dhRoads","true"));
    private static final Map<UUID,Buffer> buffers=new HashMap<>();
    private static final List<Buffer> visible=new ArrayList<>();
    private static net.minecraft.client.multiplayer.ClientLevel passLevel,previousPass;
    static void beginFrame(){previousPass=passLevel;passLevel=null;}
    /** The previous frame covers shader pipelines that run their DH pass after normal road drawing. */
    public static boolean active(){
        var level=Minecraft.getInstance().level;
        return level!=null&&(passLevel==level||previousPass==level);
    }
    private static int program,matrixUniform,offsetUniform,luminanceUniform,nearUniform,jitterUniform,curveUniform;
    // DH 3.3.3 leaves phase zero unjittered and shifts its other seven terrain samples in clip space.
    private static final float[] SAMPLE_X={0,-.125f,.625f,.375f,-.625f,-.875f,.375f,.875f};
    private static final float[] SAMPLE_Y={0,.375f,.125f,-.625f,.625f,-.125f,-.875f,.875f};
    private static int terrainProgram=-1,phaseLocation,widthLocation,heightLocation,curveLocation;
    private static final String VERTEX="""
        #version 150
        in vec3 position;
        in vec4 tint;
        uniform mat4 viewProjection;
        uniform vec3 offset;
        uniform vec2 clipSample;
        uniform vec2 curvature;
        out vec4 color;
        out vec3 eye;
        void main(){
          eye=position+offset;
          vec3 projected=eye;
          if(abs(curvature.x)>1.0){
            float radius=curvature.x+curvature.y+eye.y;
            float phi=length(eye.xz)/radius;
            if(abs(phi)>0.000001){projected.y+=(cos(phi)-1.0)*radius;projected.xz*=sin(phi)/phi;}
          }
          gl_Position=viewProjection*vec4(projected,1.0);
          gl_Position.xy+=clipSample*gl_Position.w;
          color=tint;
        }
        """;
    private static final String FRAGMENT="""
        #version 150
        in vec4 color;
        in vec3 eye;
        uniform float brightness;
        uniform float nearRadius;
        out vec4 fragColor;
        void main(){
          if(dot(eye,eye)<nearRadius*nearRadius)discard;
          fragColor=vec4(color.rgb*brightness,1.0);
        }
        """;
    private static int shader(int type,String source){
        int id=glCreateShader(type);glShaderSource(id,source);glCompileShader(id);
        if(glGetShaderi(id,GL_COMPILE_STATUS)==GL_FALSE)throw new IllegalStateException(glGetShaderInfoLog(id));
        return id;
    }
    private static void init(){
        if(program!=0)return;
        int v=shader(GL_VERTEX_SHADER,VERTEX),f=shader(GL_FRAGMENT_SHADER,FRAGMENT);
        program=glCreateProgram();glAttachShader(program,v);glAttachShader(program,f);
        glBindAttribLocation(program,0,"position");glBindAttribLocation(program,1,"tint");glBindFragDataLocation(program,0,"fragColor");
        glLinkProgram(program);glDeleteShader(v);glDeleteShader(f);
        if(glGetProgrami(program,GL_LINK_STATUS)==GL_FALSE)throw new IllegalStateException(glGetProgramInfoLog(program));
        matrixUniform=glGetUniformLocation(program,"viewProjection");offsetUniform=glGetUniformLocation(program,"offset");
        jitterUniform=glGetUniformLocation(program,"clipSample");curveUniform=glGetUniformLocation(program,"curvature");
        nearUniform=glGetUniformLocation(program,"nearRadius");luminanceUniform=glGetUniformLocation(program,"brightness");
    }
    private static final class Buffer {
        final Point3 origin;
        final CartographicMesh mesh;
        int vao,vbo,vertices;
        Buffer(CartographicMesh mesh){
            this.mesh=mesh;
            origin=mesh.faces.get(0).triangle().a();
        }
        void vertex(ByteBuffer out,Point3 p,double lift,int rgb,double shade,int face){
            out.putFloat((float)(p.x()-origin.x())).putFloat((float)(p.y()+lift-origin.y())).putFloat((float)(p.z()-origin.z()));
            out.put((byte)((rgb>>16&255)*shade)).put((byte)((rgb>>8&255)*shade)).put((byte)((rgb&255)*shade)).put((byte)face);
        }
        void upload(){
            if(mesh.faces.isEmpty())return;
            ByteBuffer data=MemoryUtil.memAlloc(Math.multiplyExact(mesh.faces.size(),24*16));
            try{
                for(var f:mesh.faces){
                    // Both DH renderers share this VBO. Pavement paint belongs only to the near model.
                    if(f.color()==0||f.groundMarking())continue;
                    var d=f.triangle();var a=d.a();var b=d.b();var c=d.c();
                    double bias=f.material()==CartographicMesh.Material.ASPHALT||f.material()==CartographicMesh.Material.PAVING?.055:.018;
                    double ux=b.x()-a.x(),uy=b.y()-a.y(),uz=b.z()-a.z();
                    double vx=c.x()-a.x(),vy=c.y()-a.y(),vz=c.z()-a.z();
                    double nx=uy*vz-uz*vy,ny=uz*vx-ux*vz,nz=ux*vy-uy*vx;
                    int face=ny<0?direction(-nx,-ny,-nz):direction(nx,ny,nz);
                    int color=f.color();vertex(data,a,bias,color,1,face);vertex(data,b,bias,color,1,face);vertex(data,c,bias,color,1,face);
                    double bottom=bias-d.thickness();
                    if(d.thickness()<.05)continue;
                    vertex(data,c,bottom,color,.68,face^1);vertex(data,b,bottom,color,.68,face^1);vertex(data,a,bottom,color,.68,face^1);
                    side(data,a,b,c,bias,bottom,color);side(data,b,c,a,bias,bottom,color);side(data,c,a,b,bias,bottom,color);
                }
                data.flip();vertices=data.remaining()/16;vao=glGenVertexArrays();vbo=glGenBuffers();
                glBindVertexArray(vao);glBindBuffer(GL_ARRAY_BUFFER,vbo);glBufferData(GL_ARRAY_BUFFER,data,GL_STATIC_DRAW);
                glEnableVertexAttribArray(0);glVertexAttribPointer(0,3,GL_FLOAT,false,16,0L);
                glEnableVertexAttribArray(1);glVertexAttribPointer(1,4,GL_UNSIGNED_BYTE,true,16,12L);
                RoadMapSampling.count("lodBuffersUploaded");
            }finally{MemoryUtil.memFree(data);}
        }
        private static int direction(double x,double y,double z){
            if(Math.abs(y)>=Math.max(Math.abs(x),Math.abs(z)))return y<0?0:1;
            if(Math.abs(z)>=Math.abs(x))return z<0?2:3;
            return x<0?4:5;
        }
        void side(ByteBuffer out,Point3 a,Point3 b,Point3 inside,double high,double low,int color){
            double x=b.z()-a.z(),z=a.x()-b.x();
            double inward=x*(inside.x()-a.x())+z*(inside.z()-a.z());
            int face=inward>0?direction(-x,0,-z):direction(x,0,z);
            double shade=Math.abs(z)>Math.abs(x)?.8:.88;
            vertex(out,a,high,color,shade,face);vertex(out,b,high,color,shade,face);vertex(out,b,low,color,shade,face);
            vertex(out,a,high,color,shade,face);vertex(out,b,low,color,shade,face);vertex(out,a,low,color,shade,face);
        }
        void close(){if(vao!=0){glDeleteVertexArrays(vao);RoadMapSampling.count("lodBuffersReleased");}if(vbo!=0)glDeleteBuffers(vbo);}
    }

    private static void matchTerrain(int bound,double cameraY){
        if(bound!=terrainProgram){
            terrainProgram=bound;
            phaseLocation=bound==0?-1:glGetUniformLocation(bound,"uFrameMod8");
            widthLocation=bound==0?-1:glGetUniformLocation(bound,"uViewWidth");
            heightLocation=bound==0?-1:glGetUniformLocation(bound,"uViewHeight");
            curveLocation=bound==0?-1:glGetUniformLocation(bound,"uEarthRadius");
        }
        int phase=phaseLocation<0?-1:(int)glGetUniformf(bound,phaseLocation);
        if(phase>0&&phase<8&&widthLocation>=0&&heightLocation>=0){
            glUniform2f(jitterUniform,SAMPLE_X[phase]/Math.max(1,glGetUniformf(bound,widthLocation)),
                    SAMPLE_Y[phase]/Math.max(1,glGetUniformf(bound,heightLocation)));
        }else glUniform2f(jitterUniform,0,0);
        glUniform2f(curveUniform,curveLocation<0?0:glGetUniformf(bound,curveLocation),(float)cameraY);
    }

    public static void draw(float[] values,float farPlane,float nearPlane,double cameraX,double cameraY,double cameraZ){
        if(!ENABLED)return;
        var mc=Minecraft.getInstance();if(mc.level==null||mc.player==null)return;
        passLevel=mc.level;
        ClientRoadMaps.distantView((int)Math.ceil(farPlane/16));
        var scene=RoadMapSampling.current;if(scene==null||scene.level!=mc.level||scene.meshes.isEmpty())return;
        var camera=new net.minecraft.world.phys.Vec3(cameraX,cameraY,cameraZ);
        var vp=new Matrix4f().set(values).transpose();
        var frustum=new FrustumIntersection(vp);
        // The projection near plane and DH's blend region follow the actual camera and its speed.
        // A second vanilla-distance cutout leaves a hole where the near scene is already fading.
        float near=Math.max(0,nearPlane);
        visible.clear();
        for(var entry:scene.meshes.entrySet()){
            var m=entry.getValue();
            double x=Math.max(Math.abs(m.minX-camera.x),Math.abs(m.maxX-camera.x));
            double y=Math.max(Math.abs(m.minY-camera.y),Math.abs(m.maxY-camera.y));
            double z=Math.max(Math.abs(m.minZ-camera.z),Math.abs(m.maxZ-camera.z));
            if(m.faces.isEmpty()||x*x+y*y+z*z<near*near)continue;
            if(frustum.testAab((float)(m.minX-camera.x),(float)(m.minY-camera.y),(float)(m.minZ-camera.z),
                    (float)(m.maxX-camera.x),(float)(m.maxY-camera.y),(float)(m.maxZ-camera.z)))
                visible.add(buffers.computeIfAbsent(entry.getKey(),k->new Buffer(m)));
        }
        if(visible.isEmpty())return;
        int previousProgram=glGetInteger(GL_CURRENT_PROGRAM),previousVao=glGetInteger(GL_VERTEX_ARRAY_BINDING),previousBuffer=glGetInteger(GL_ARRAY_BUFFER_BINDING);
        boolean cull=glIsEnabled(GL_CULL_FACE),blend=glIsEnabled(GL_BLEND),depth=glIsEnabled(GL_DEPTH_TEST),write=glGetBoolean(GL_DEPTH_WRITEMASK);
        boolean pack=OculusFarRoads.begin(previousProgram,near);
        try{
            glDisable(GL_CULL_FACE);glDisable(GL_BLEND);glEnable(GL_DEPTH_TEST);glDepthMask(true);
            if(!pack){
                init();glUseProgram(program);matchTerrain(previousProgram,cameraY);
                glUniformMatrix4fv(matrixUniform,true,values);
                glUniform1f(luminanceUniform,1-.035f*mc.level.getSkyDarken());
                glUniform1f(nearUniform,near);
            }
            int uploads=0;
            for(var buffer:visible){
                if(buffer.vao==0){if(uploads>=2)continue;buffer.upload();uploads++;}
                if(buffer.vao==0)continue;
                float x=(float)(buffer.origin.x()-camera.x),y=(float)(buffer.origin.y()-camera.y),z=(float)(buffer.origin.z()-camera.z);
                if(pack)OculusFarRoads.draw(buffer.vbo,buffer.vertices,x,y,z);
                else{
                    glUniform3f(offsetUniform,x,y,z);glBindVertexArray(buffer.vao);glDrawArrays(GL_TRIANGLES,0,buffer.vertices);
                }
                RoadMapSampling.count("lodRoadDraws");
            }
        }finally{
            if(pack)OculusFarRoads.end();
            if(cull)glEnable(GL_CULL_FACE);if(blend)glEnable(GL_BLEND);if(!depth)glDisable(GL_DEPTH_TEST);
            glDepthMask(write);glBindVertexArray(previousVao);glBindBuffer(GL_ARRAY_BUFFER,previousBuffer);glUseProgram(previousProgram);
        }
    }
    static void changed(UUID id){var old=buffers.remove(id);if(old!=null)old.close();}
    static void reset(){
        for(var b:buffers.values())b.close();buffers.clear();visible.clear();terrainProgram=-1;passLevel=null;previousPass=null;OculusFarRoads.reset();
        if(program!=0){glDeleteProgram(program);program=0;RoadMapSampling.count("lodProgramsReleased");}
    }
    private FarRoadRenderer(){}
}
