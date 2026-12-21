package com.sora.splineroads.editor.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import java.util.*;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import org.joml.Matrix4f;

/**
 * The ordinary preview path submits vertices after applying the camera matrix.
 * Reuse that exact stream while the editor is stationary. Never substitute a
 * local-space road model: its split origin gives different cylindrical fog.
 * No GPU or level access off the render thread.
 */
final class LanePreviewCache implements AutoCloseable {
    private static final long MAX_BYTES = 32L << 20;
    private static long allocated;
    static long hits, builds, rejected;
    static String lastReject;
    private final Matrix4f pose = new Matrix4f();
    private final List<Pass> passes = new ArrayList<>();
    private boolean seen,ready,unsupported;
    private Object path, mouth, marks, masks, crossings, fixtures, symbols;
    private boolean ramp;
    private long bytes;
    private PavementLighting.Samples lighting;
    private record Pass(RenderType type, VertexBuffer vertices) {}

    boolean use(ClientLevel level, Matrix4f matrix, Object ribbon, Object junction, boolean onRamp,
                Object paint, Object nativeMasks, Object slow, Object parts, Object signs,
                Collection<RenderType> fixed, java.util.function.Consumer<MultiBufferSource> emit) {
        boolean same = seen && pose.equals(matrix) && path==ribbon && mouth==junction && ramp==onRamp
                && marks==paint && masks==nativeMasks && crossings==slow && fixtures==parts && symbols==signs;
        if (!same) {
            close();
            pose.set(matrix);
            path=ribbon;mouth=junction;ramp=onRamp;marks=paint;masks=nativeMasks;
            crossings=slow;fixtures=parts;symbols=signs;seen=true;
            return false;
        }
        if (unsupported) return false;
        if (ready && lighting.dirty() && !lighting.unchanged(level)) {
            close();
            return false;
        }
        if (!ready) {
            var collector = new Collector(fixed);
            lighting = new PavementLighting.Samples();
            PavementLighting.capture(lighting);
            try {
                emit.accept(collector);
                collector.flush();
                ready=true;builds++;
            } catch (Skip ex) {
                close();seen=true;unsupported=true;rejected++;
                return false;
            } catch (RuntimeException ex) {
                close();
                throw ex;
            } finally {
                PavementLighting.capture(null);
                collector.abandon();
                VertexBuffer.unbind();
            }
        }
        hits++;
        for (Pass pass : passes) {
            pass.type.setupRenderState();
            try {
                pass.vertices.bind();
                pass.vertices.drawWithShader(RenderSystem.getModelViewMatrix(),RenderSystem.getProjectionMatrix(),RenderSystem.getShader());
            } finally {
                VertexBuffer.unbind();
                pass.type.clearRenderState();
            }
        }
        return true;
    }

    @Override public void close(){
        if(lighting!=null)lighting.close();
        lighting=null;
        for(Pass pass:passes)pass.vertices.close();
        passes.clear();
        allocated-=bytes;bytes=0;
        seen=ready=unsupported=false;
    }

    private static final class Skip extends RuntimeException {
        Skip(){super(null,null,false,false);}
    }

    /** Equivalent to BufferSource.immediateWithBuffers for this group of
     * road materials. Only accepts the layers used by laneGeometry. */
    private final class Collector implements MultiBufferSource {
        final Map<RenderType, BufferBuilder> buffers = new LinkedHashMap<>();
        final java.util.Map<BufferBuilder, com.mojang.blaze3d.vertex.ByteBufferBuilder> allocations = new java.util.IdentityHashMap<>();
        RenderType last;
        BufferBuilder temporary;
        Collector(Collection<RenderType> fixed) {
            for(var type:fixed)buffers.put(type,null);
        }
        private BufferBuilder begin(RenderType type) {
            var memory=new com.mojang.blaze3d.vertex.ByteBufferBuilder(4096);
            var b=new BufferBuilder(memory,type.mode(),type.format());
            allocations.put(b,memory);
            return b;
        }
        @Override public VertexConsumer getBuffer(RenderType type) {
            if (type!=last && temporary!=null) finishTemporary();
            last=type;
            if(buffers.containsKey(type))return buffers.computeIfAbsent(type,this::begin);
            // laneGeometry also requests CityEditor's solid stone wall and
            // texture-specific entityCutoutNoCull layers (e.g. curbs). Keep
            // them in immediate request order, not in the fixed material map.
            boolean band=type.mode()==VertexFormat.Mode.QUADS && type.format()==DefaultVertexFormat.NEW_ENTITY;
            if(!band && type!=RoadMesh.signBody && type!=RoadMesh.signInk && type!=RoadMesh.signPlate
                && type!=RoadMesh.signMetal && type!=RoadMesh.tollStructure && type!=RoadMesh.tollBoard
                && type!=RoadMesh.emissive && type!=RoadMesh.signalLenses){
                lastReject=String.valueOf(type);
                throw new Skip();
            }
            if(temporary==null)temporary=begin(type);
            return temporary;
        }
        void finishTemporary(){
            var value=temporary;temporary=null;
            if(value!=null)upload(last,value);
        }
        void flush(){
            finishTemporary();
            for(var entry:buffers.entrySet()){
                var b=entry.getValue();
                if(b!=null){entry.setValue(null);upload(entry.getKey(),b);}
            }
        }
        void abandon(){
            allocations.values().forEach(com.mojang.blaze3d.vertex.ByteBufferBuilder::close);allocations.clear();
        }
        void upload(RenderType type, BufferBuilder builder){
            try(var memory=allocations.remove(builder)){uploadMesh(type,builder);}
        }
        void uploadMesh(RenderType type, BufferBuilder builder){
            var data=builder.build();
            if(data==null)return;
            int size=data.vertexBuffer().remaining();
            if(allocated+size>MAX_BYTES||passes.size()>=1024){
                lastReject="budget";data.close();throw new Skip();
            }
            var vbo=new VertexBuffer(VertexBuffer.Usage.STATIC);
            boolean consumed=false;
            try {
                vbo.bind();consumed=true;vbo.upload(data);
                passes.add(new Pass(type,vbo));bytes+=size;allocated+=size;
            } catch(RuntimeException ex) {
                if(!consumed)data.close();
                vbo.close();throw ex;
            }
        }
    }
}
