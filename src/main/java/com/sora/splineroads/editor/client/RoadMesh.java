package com.sora.splineroads.editor.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.client.renderer.*;
import org.joml.Matrix4f;
import net.minecraft.resources.ResourceLocation;
import com.mojang.blaze3d.platform.GlStateManager;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.system.MemoryUtil;

/** Static vertex data in road-local coordinates. Draws sharing a material share render state. */
final class RoadMesh implements MultiBufferSource,AutoCloseable {
    private final RoadRibbon path;
    private final JunctionSurface mouth;
    private final List<?> boundary,fixtures,crossings;
    private final boolean selected,paint;
    private final long stamp;
    private final Point3 origin;
    final Matrix4f local;
    // BufferBuilder allocates native memory. Reuse its storage across mesh uploads.
    private static final ThreadLocal<Deque<LocalBuilder>> freeBuilders=ThreadLocal.withInitial(java.util.concurrent.ConcurrentLinkedDeque::new);
    private final Map<RenderType,LocalBuilder> builders=new LinkedHashMap<>();
    private final Map<RenderType,VertexBuffer> uploaded=new LinkedHashMap<>();
    private final Map<RenderType,LocalBuilder> fixturePaintBuilders=new LinkedHashMap<>();
    private final Map<RenderType,VertexBuffer> fixturePaintBuffers=new LinkedHashMap<>();
    private static final Draw[] NO_DRAWS = {};
    private Draw[] submissions = NO_DRAWS;
    private final Matrix4f submissionTransform = new Matrix4f();
    private boolean transformInUse;
    private final boolean recordLighting;
    private final List<LightBuffer> lightBuffers=new ArrayList<>();
    private boolean relightSupported=true;
    private static final int UPLOAD_VERTICES=8192;
    private final List<PreparedUpload> preparedUploads=new ArrayList<>();
    private final List<Draw> streamedDraws=new ArrayList<>();
    private int uploadCursor;
    private boolean background,sealed;
    private java.util.function.BooleanSupplier cancelled=()->false;
    // Package counters support the client movement harness without per-frame logging.
    static long geometryUploads,geometryUploadBytes,lightUploads,lightUploadBytes;
    static long streamedVertices,largestStreamUploadBytes;
    static long drawCalls,modelViewUploads;
    private static final boolean HAS_DH=com.sora.splineroads.editor.DhVersion.supported();
    RoadMesh(RoadRibbon path,JunctionSurface mouth,List<?> boundary,List<?> fixtures,List<?> crossings,boolean selected,boolean paint,long stamp){
        this.path=path;this.mouth=mouth;this.boundary=boundary;this.fixtures=fixtures;this.crossings=crossings;
        this.selected=selected;this.paint=paint;this.stamp=stamp;origin=path.stations().get(0).center();recordLighting=false;
        local=new Matrix4f();
    }
    RoadMesh(Point3 origin){
        this.path=null;this.mouth=null;this.boundary=this.fixtures=this.crossings=List.of();
        this.selected=this.paint=false;this.stamp=0;this.origin=origin;this.local=new Matrix4f();recordLighting=true;
    }
    static RoadMesh background(Point3 origin,java.util.function.BooleanSupplier cancelled){
        var mesh=new RoadMesh(origin);mesh.background=true;mesh.cancelled=cancelled;return mesh;
    }
    boolean matches(RoadRibbon p,JunctionSurface m,List<?> b,List<?> f,List<?> c,boolean sel,boolean ink,long light){
        return p==path&&m==mouth&&b==boundary&&f==fixtures&&c==crossings&&sel==selected&&ink==paint&&light==stamp;
    }
    private static final class LocalBuilder extends BufferBuilder{
        Point3 origin;GroundMarkingBuffer.Layout markings;LocalBuilder(){super(256);}
        RoadMesh owner;RenderType type;int chunkVertices;
        Deque<LocalBuilder> pool;
        long[] lightPositions=new long[256];byte[] skyCaps=new byte[256];int lightVertices;boolean recordLighting;
        void light(long position,int skyCap){
            if(lightVertices==lightPositions.length){lightPositions=Arrays.copyOf(lightPositions,lightVertices*2);skyCaps=Arrays.copyOf(skyCaps,lightVertices*2);}
            lightPositions[lightVertices]=position;skyCaps[lightVertices++]=(byte)skyCap;
        }
        @Override public void endVertex(){
            super.endVertex();
            if(owner!=null&&owner.background&&++chunkVertices==UPLOAD_VERTICES){
                owner.finishChunk(this);begin(type.mode(),type.format());lightVertices=0;chunkVertices=0;
            }
        }
    }
    static VertexConsumer vertex(VertexConsumer v,Matrix4f m,Point3 p,double lift){
        return vertex(v,m,p,lift,0,-1);
    }
    /** Record the exact light lookup independently of the rendered vertex's lift.
     * Fullbright vertices use vertex() and remain constants when a neighbouring lamp changes. */
    static VertexConsumer litVertex(VertexConsumer v,Matrix4f m,Point3 p,double lift,double lightLift,int skyCap){
        return vertex(v,m,p,lift,PavementLighting.position(p.x(),p.y()+lightLift,p.z(),0,0,0),skyCap);
    }
    static VertexConsumer litVertex(VertexConsumer v,Matrix4f m,Point3 p,Point3 sample){
        return vertex(v,m,p,0,PavementLighting.position(sample.x(),sample.y(),sample.z(),0,0,0),15);
    }
    private static VertexConsumer vertex(VertexConsumer v,Matrix4f m,Point3 p,double lift,long lightPosition,int skyCap){
        if(v instanceof LocalBuilder b){
            if(b.recordLighting)b.light(lightPosition,skyCap);
            if(b.markings!=null)b.markings.vertex(p,lift);
            return v.vertex(p.x()-b.origin.x(),p.y()+lift-b.origin.y(),p.z()-b.origin.z());
        }
        return v.vertex(m,(float)p.x(),(float)(p.y()+lift),(float)p.z());
    }
    public VertexConsumer getBuffer(RenderType type){
        return builders.computeIfAbsent(type,key->builder(key,HAS_DH&&key==paintMaterial()));
    }
    VertexConsumer fixtureMarkings(RenderType type){
        if(!HAS_DH)return getBuffer(type);
        return fixturePaintBuilders.computeIfAbsent(type,key->builder(key,true));
    }
    static boolean partitionsPaint(VertexConsumer consumer){return consumer instanceof LocalBuilder b&&b.markings!=null;}
    private LocalBuilder builder(RenderType key,boolean markings){
            var builder=freeBuilders.get().pollFirst();
            if(builder==null){builder=new LocalBuilder();builder.pool=freeBuilders.get();}
            builder.origin=origin;builder.markings=markings?new GroundMarkingBuffer.Layout():null;builder.lightVertices=0;builder.recordLighting=recordLighting;
            builder.owner=this;builder.type=key;builder.chunkVertices=0;
            builder.begin(key.mode(),key.format());return builder;
    }
    private static final class PreparedUpload {
        final RenderType type;final BufferBuilder.RenderedBuffer data;final LightBuffer lighting;
        final it.unimi.dsi.fastutil.longs.LongIterator positions;
        boolean sampled,consumed;
        PreparedUpload(RenderType type,BufferBuilder.RenderedBuffer data,LightBuffer lighting){
            this.type=type;this.data=data;this.lighting=lighting;
            positions=lighting==null?null:lighting.heads.keySet().iterator();sampled=positions==null;
        }
    }
    private void finishChunk(LocalBuilder builder){
        if(cancelled.getAsBoolean())throw new java.util.concurrent.CancellationException();
        var data=builder.endOrDiscardIfEmpty();if(data==null)return;
        LightBuffer lighting=null;
        try{
            lighting=LightBuffer.capture(data.drawState(),data.vertexBuffer(),builder);
            if(lighting==null&&LightBuffer.hasSamples(builder))throw new IllegalStateException("后台路面格式缺少光照属性");
            preparedUploads.add(new PreparedUpload(builder.type,data,lighting));
        }catch(RuntimeException failure){data.release();if(lighting!=null)lighting.close();throw failure;}
    }
    /** Finish CPU buffers on their owning worker. Nothing here touches GL. */
    void seal(){
        if(!background||sealed)throw new IllegalStateException("Road mesh ownership");
        for(var builder:builders.values())finishChunk(builder);
        for(var builder:fixturePaintBuilders.values())finishChunk(builder);
        sealed=true;
    }
    /** Small VBO uploads share the caller's deadline; light reads are bounded.
     * The complete replacement is not drawable until every chunk is uploaded. */
    boolean uploadComplete(){return sealed&&uploadCursor>=preparedUploads.size();}
    boolean advanceUpload(net.minecraft.client.multiplayer.ClientLevel level,PavementLighting.Samples samples,long deadline){
        if(!sealed)throw new IllegalStateException("Road mesh not sealed");
        if(uploadCursor>=preparedUploads.size()){if(!builders.isEmpty()||!fixturePaintBuilders.isEmpty())recycleBuilders();return true;}
        int read=0,visited=0,uploaded=0;
        while(uploadCursor<preparedUploads.size()){
        var part=preparedUploads.get(uploadCursor);
        while(!part.sampled&&read<512&&(visited==0||System.nanoTime()<deadline)){
            if(!part.positions.hasNext()){part.sampled=true;break;}
            long position=part.positions.nextLong();int light;
            if(samples.contains(position))light=samples.value(position);
            else{light=PavementLighting.readWorld(level,position);samples.record(position,light);read++;}
            part.lighting.patchValue(position,light);visited++;
        }
        if(!part.sampled&&!part.positions.hasNext())part.sampled=true;
        // An expired call still takes one small step: sample one position, or
        // upload one already sampled buffer. Once sampling made progress this
        // call, uploading can wait; the next call must not wait forever again.
        if(!part.sampled||(visited>0||uploaded>0)&&System.nanoTime()>=deadline)return false;
        var vbo=new VertexBuffer(VertexBuffer.Usage.STATIC);boolean uploadedPart=false;
        try{
            var state=part.data.drawState();geometryUploads++;geometryUploadBytes+=state.vertexBufferSize();
            largestStreamUploadBytes=Math.max(largestStreamUploadBytes,state.vertexBufferSize());streamedVertices+=state.vertexCount();
            vbo.bind();part.consumed=true;vbo.upload(part.data);
            if(part.lighting!=null){part.lighting.attach(vbo);lightBuffers.add(part.lighting);}
            streamedDraws.add(new Draw(part.type,vbo,submissionTransform));uploadedPart=true;uploadCursor++;uploaded++;
        }finally{VertexBuffer.unbind();if(!uploadedPart)vbo.close();}
        if(uploadCursor==preparedUploads.size()){
            submissions=streamedDraws.toArray(NO_DRAWS);recycleBuilders();return true;
        }
        // A cheap upload is not a reason to wait for an entire extra frame.
        // The same absolute deadline covers all surface/paint chunks.
        if(read>=512||System.nanoTime()>=deadline)return false;
        }
        return false;
    }
    void upload(){
        try{
            for(var entry:builders.entrySet()){
                var vbo=upload(entry.getValue());if(vbo!=null)uploaded.put(entry.getKey(),vbo);
            }
            for(var entry:fixturePaintBuilders.entrySet()){
                var vbo=upload(entry.getValue());if(vbo!=null)fixturePaintBuffers.put(entry.getKey(),vbo);
            }
            var commands = new ArrayList<Draw>(uploaded.size() + fixturePaintBuffers.size());
            uploaded.forEach((type, buffer) -> commands.add(new Draw(type, buffer, submissionTransform)));
            fixturePaintBuffers.forEach((type, buffer) -> commands.add(new Draw(type, buffer, submissionTransform)));
            submissions = commands.toArray(NO_DRAWS);
        }finally{VertexBuffer.unbind();recycleBuilders();}
    }
    private VertexBuffer upload(LocalBuilder builder){
        var data=builder.endOrDiscardIfEmpty();if(data==null)return null;
        var vbo=builder.markings==null?new VertexBuffer(VertexBuffer.Usage.STATIC):new GroundMarkingBuffer(builder.markings);
        LightBuffer lighting=null;boolean consumed=false;
        try{
            var state=data.drawState();
            lighting=LightBuffer.capture(state,data.vertexBuffer(),builder);
            if(lighting==null&&LightBuffer.hasSamples(builder))relightSupported=false;
            geometryUploads++;geometryUploadBytes+=state.vertexBufferSize();
            vbo.bind();consumed=true;vbo.upload(data);
            if(lighting!=null){lighting.attach(vbo);lightBuffers.add(lighting);}
            return vbo;
        }catch(RuntimeException ex){if(!consumed)data.release();if(lighting!=null)lighting.close();vbo.close();throw ex;}
    }
    /** Refresh only the light attribute. Texture coordinates, normals and every
     * shader-added field stay in the original static geometry buffer. */
    boolean relight(Map<Long,Integer> changed){
        if(changed.isEmpty())return true;
        if(!relightSupported)return false;
        for(var lighting:lightBuffers)lighting.update(changed);
        return true;
    }
    private static final class LightBuffer implements AutoCloseable {
        final VertexFormatElement element;final int attribute;
        final ByteBuffer values;
        final it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap heads;
        final int[] next;
        final byte[] skyCaps;
        int buffer;boolean closed;
        LightBuffer(VertexFormatElement element,int attribute,ByteBuffer values,it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap heads,int[] next,byte[] skyCaps){
            this.element=element;this.attribute=attribute;this.values=values;this.heads=heads;this.next=next;this.skyCaps=skyCaps;
        }
        static boolean hasSamples(LocalBuilder builder){for(int i=0;i<builder.lightVertices;i++)if(builder.skyCaps[i]>=0)return true;return false;}
        static LightBuffer capture(BufferBuilder.DrawState state,ByteBuffer original,LocalBuilder builder){
            if(!hasSamples(builder))return null;
            if(builder.lightVertices!=state.vertexCount()||state.indexOnly())return null;
            var format=state.format();int attribute=-1,offset=-1;
            for(int i=0;i<format.getElements().size();i++){
                var e=format.getElements().get(i);
                if(e.getUsage()==VertexFormatElement.Usage.UV&&e.getIndex()==2){attribute=i;offset=format.getOffset(i);break;}
            }
            if(attribute<0)return null;
            var element=format.getElements().get(attribute);
            if(element.getType()!=VertexFormatElement.Type.SHORT||element.getCount()!=2||element.getByteSize()!=4)return null;
            int stride=format.getVertexSize(),count=state.vertexCount();
            if(offset<0||offset+4>stride||original.remaining()<(long)count*stride)return null;
            var values=MemoryUtil.memAlloc(Math.multiplyExact(count,4)).order(ByteOrder.nativeOrder());
            var source=original.duplicate().order(ByteOrder.nativeOrder());int base=source.position();
            var heads=new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();heads.defaultReturnValue(-1);
            var next=new int[count];var caps=Arrays.copyOf(builder.skyCaps,count);
            try{
                for(int i=0;i<count;i++){
                    values.putInt(i*4,source.getInt(base+i*stride+offset));
                    if(caps[i]>=0)next[i]=heads.put(builder.lightPositions[i],i);
                }
                return new LightBuffer(element,attribute,values,heads,next,caps);
            }catch(RuntimeException ex){MemoryUtil.memFree(values);throw ex;}
        }
        void attach(VertexBuffer owner){
            int previous=GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
            buffer=GL15.glGenBuffers();
            try{
                owner.bind();GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER,buffer);
                GL15.glBufferData(GL15.GL_ARRAY_BUFFER,values,GL15.GL_DYNAMIC_DRAW);
                // The actual uploaded format determines the attribute location.
                // Oculus can extend its stride without affecting this four-byte stream.
                element.setupBufferState(attribute,0L,4);
            }finally{GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER,previous);}
        }
        long patch(Map<Long,Integer> changed){
            int first=Integer.MAX_VALUE,last=-1;
            for(var entry:changed.entrySet()){
                for(int vertex=heads.get(entry.getKey().longValue());vertex>=0;vertex=next[vertex]){int cap=skyCaps[vertex];
                    int packed=LightTexture.pack(LightTexture.block(entry.getValue()),Math.min(cap,LightTexture.sky(entry.getValue())));
                    int at=vertex*4;if(values.getInt(at)==packed)continue;
                    values.putInt(at,packed);first=Math.min(first,at);last=Math.max(last,at+4);
                }
            }
            return last<0?-1:((long)first<<32)|(last&0xffffffffL);
        }
        void patchValue(long position,int light){
            for(int vertex=heads.get(position);vertex>=0;vertex=next[vertex])
                values.putInt(vertex*4,LightTexture.pack(LightTexture.block(light),Math.min(skyCaps[vertex],LightTexture.sky(light))));
        }
        void update(Map<Long,Integer> changed){
            long span=patch(changed);if(span<0)return;
            int first=(int)(span>>>32),last=(int)span;
            int previous=GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
            try{
                GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER,buffer);
                var range=values.duplicate().order(ByteOrder.nativeOrder());range.position(first);range.limit(last);
                GL15.glBufferSubData(GL15.GL_ARRAY_BUFFER,first,range);
                lightUploadBytes+=last-first;
                lightUploads++;
            }finally{GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER,previous);}
        }
        public void close(){if(closed)return;closed=true;if(buffer!=0){GlStateManager._glDeleteBuffers(buffer);buffer=0;}MemoryUtil.memFree(values);}
    }
    private void recycleBuilders(){
        fixturePaintBuilders.values().forEach(RoadMesh::recycle);fixturePaintBuilders.clear();
        builders.values().forEach(RoadMesh::recycle);builders.clear();
    }
    private static void recycle(LocalBuilder builder){
            if(builder.building()){
                var unfinished=builder.endOrDiscardIfEmpty();
                if(unfinished!=null)unfinished.release();
            }
            builder.discard();builder.origin=null;builder.markings=null;builder.lightVertices=0;builder.owner=null;builder.type=null;builder.pool.addLast(builder);
    }
    private record Draw(RenderType type, VertexBuffer buffer, Matrix4f transform) {}

    static final class Batches implements AutoCloseable {
        private static final Deque<Batches> available = new ArrayDeque<>();
        private final Map<RenderType,List<Draw>> materials = new LinkedHashMap<>();
        private final List<List<Draw>> lists = new ArrayList<>();
        private final List<RoadMesh> leased = new ArrayList<>();

        static Batches open() {
            var previous = available.pollFirst();
            return previous == null ? new Batches() : previous;
        }

        private void add(Draw draw) {
            var bucket = materials.get(draw.type);
            if (bucket == null) {
                int index = materials.size();
                if (index == lists.size()) lists.add(new ArrayList<>());
                bucket = lists.get(index);
                materials.put(draw.type, bucket);
            }
            bucket.add(draw);
        }

        @Override public void close() {
            for (int i = 0; i < materials.size(); i++) lists.get(i).clear();
            materials.clear();
            for (int i = 0; i < leased.size(); i++) leased.get(i).transformInUse = false;
            leased.clear();
            available.addFirst(this);
        }
    }

    void queue(Batches batches, Matrix4f matrix, net.minecraft.world.phys.Vec3 camera) {
        if (submissions.length == 0) return;
        // A second placement in the same or a nested render pass must retain its own origin.
        boolean reuse = !transformInUse;
        var pose = reuse ? submissionTransform : new Matrix4f();
        if (reuse) {
            batches.leased.add(this);
            transformInUse = true;
        }
        pose.set(matrix).translate((float)(origin.x()-camera.x), (float)(origin.y()-camera.y), (float)(origin.z()-camera.z));
        int radius = HAS_DH && com.sora.splineroads.editor.ClientRoadMaps.farRoadsActive()
                ? net.minecraft.client.Minecraft.getInstance().options.getEffectiveRenderDistance()*16 : 0;
        for (var draw : submissions) {
            if (draw.buffer instanceof GroundMarkingBuffer ink && !ink.visible(camera.x, camera.y, camera.z, radius)) continue;
            batches.add(reuse ? draw : new Draw(draw.type, draw.buffer, pose));
        }
    }
  private static final org.joml.Matrix3f WORLD_AXES=new org.joml.Matrix3f();
  private static final String[] SAMPLER_NAMES={"Sampler0","Sampler1","Sampler2","Sampler3","Sampler4","Sampler5","Sampler6","Sampler7","Sampler8","Sampler9","Sampler10","Sampler11"};
  private static void setupShader(ShaderInstance shader,Matrix4f projection,org.joml.Matrix3f worldFromView) {
    for (int i = 0; i < SAMPLER_NAMES.length; i++) shader.setSampler(SAMPLER_NAMES[i], RenderSystem.getShaderTexture(i));

    if (shader.PROJECTION_MATRIX != null) shader.PROJECTION_MATRIX.set(projection);
    if (shader.INVERSE_VIEW_ROTATION_MATRIX != null)
      shader.INVERSE_VIEW_ROTATION_MATRIX.set(WORLD_AXES);
    if (shader.COLOR_MODULATOR != null) shader.COLOR_MODULATOR.set(RenderSystem.getShaderColor());
    if (shader.GLINT_ALPHA != null) shader.GLINT_ALPHA.set(RenderSystem.getShaderGlintAlpha());
    if (shader.FOG_START != null) shader.FOG_START.set(RenderSystem.getShaderFogStart());
    if (shader.FOG_END != null) shader.FOG_END.set(RenderSystem.getShaderFogEnd());
    if (shader.FOG_COLOR != null) shader.FOG_COLOR.set(RenderSystem.getShaderFogColor());
    // Local VBOs carry their origin in ModelViewMat. The cylindrical entity formula adds that
    // translation to both split axes, which can fog a nearby long road from its far endpoint.
    if (shader.FOG_SHAPE != null) shader.FOG_SHAPE.set(com.mojang.blaze3d.shaders.FogShape.SPHERE.getIndex());
    if (shader.TEXTURE_MATRIX != null) shader.TEXTURE_MATRIX.set(RenderSystem.getTextureMatrix());
    if (shader.GAME_TIME != null) shader.GAME_TIME.set(RenderSystem.getShaderGameTime());
    if (shader.SCREEN_SIZE != null) {
      var window = net.minecraft.client.Minecraft.getInstance().getWindow();
      shader.SCREEN_SIZE.set((float) window.getWidth(), (float) window.getHeight());
    }
    RenderSystem.setupShaderLights(shader);
    // Entity shaders expect view-space normals. Our cached vertices carry world-space normals.
    for(var light:new com.mojang.blaze3d.shaders.Uniform[]{shader.LIGHT0_DIRECTION,shader.LIGHT1_DIRECTION}){
        if(light==null)continue;
        var values=light.getFloatBuffer();
        light.set(worldFromView.transform(new org.joml.Vector3f(values.get(0),values.get(1),values.get(2))));
    }
    shader.apply();
  }

    private static final java.util.function.BooleanSupplier shaderPack=shaderPackProbe();
    private static java.util.function.BooleanSupplier shaderPackProbe(){
        for(String name:List.of("net.irisshaders.iris.api.v0.IrisApi","net.coderbot.iris.api.v0.IrisApi"))try{
            var type=Class.forName(name);var instance=type.getMethod("getInstance").invoke(null);var active=type.getMethod("isShaderPackInUse");
            return ()->{try{return (boolean)active.invoke(instance);}catch(ReflectiveOperationException ex){return false;}};
        }catch(ReflectiveOperationException|LinkageError ignored){}
        return ()->false;
    }
    static boolean shaderPackActive(){return shaderPack.getAsBoolean();}
    static boolean supportsBackground(){return !terrainPavement&&!HAS_DH;}
    private static final Map<RenderType,ResourceLocation> cutoutTextures=new IdentityHashMap<>();
    private static final ThreadLocal<Map<ResourceLocation,RenderType>> backgroundTypes=new ThreadLocal<>();
    static boolean backgroundDrawing(){return backgroundTypes.get()!=null;}
    static void backgroundTypes(Map<ResourceLocation,RenderType> types){if(types==null)backgroundTypes.remove();else backgroundTypes.set(types);}
    static boolean terrainPavement;
    static boolean terrain(){return !backgroundDrawing()&&terrainPavement;}
    static RenderType paintMaterial(){return terrain() ? PavementMaterial.paint : markings;}
    static RenderType cutout(ResourceLocation texture){
        var types=backgroundTypes.get();
        if(types!=null){var type=types.get(texture);if(type==null)throw new IllegalStateException("未捕获的道路材质: "+texture);return type;}
        if(texture.equals(PavementMaterial.ASPHALT))
            return terrain() ? PavementMaterial.terrain : PavementMaterial.vanilla;
        var type=RenderType.entityCutoutNoCull(texture);
        cutoutTextures.putIfAbsent(type,texture);
        return type;
    }
    private static void drawBuffers(ShaderInstance shader,List<Draw> draws){
        Matrix4f previous=null;
        for(var d:draws){
            // A streamed region has several bounded VBOs but one immutable
            // placement for this draw pass. Reusing that placement avoids a
            // driver uniform update for every small upload chunk. Reset for
            // each material/shader call; nested placements own other matrices.
            if(shader.MODEL_VIEW_MATRIX!=null&&previous!=d.transform){
                shader.MODEL_VIEW_MATRIX.set(d.transform);shader.MODEL_VIEW_MATRIX.upload();modelViewUploads++;
            }
            previous=d.transform;d.buffer.bind();d.buffer.draw();drawCalls++;
        }
    }
    private static void drawMaterial(RenderType type,List<Draw> draws,Matrix4f projection,org.joml.Matrix3f inverse){
        type.setupRenderState();
        try{
            var shader=RenderSystem.getShader();
            if(shader.getClass()!=ShaderInstance.class){
                for(var d:draws){d.buffer.bind();d.buffer.drawWithShader(d.transform,projection,shader);drawCalls++;}
                return;
            }
            setupShader(shader,projection,inverse);
            try{drawBuffers(shader,draws);}finally{shader.clear();}
        }finally{VertexBuffer.unbind();type.clearRenderState();}
    }
    private static final Map<ShaderInstance,Integer> diffuseUnits=new WeakHashMap<>();
    private static int diffuseUnit(ShaderInstance shader){
        return diffuseUnits.computeIfAbsent(shader,s->{
            int location=org.lwjgl.opengl.GL20.glGetUniformLocation(s.getId(),"Sampler0");
            return location<0?-1:org.lwjgl.opengl.GL20.glGetUniformi(s.getId(),location);
        });
    }
    private static final Map<net.minecraft.client.renderer.texture.AbstractTexture,Integer> filteredTextures=new IdentityHashMap<>();
    static void clearTextureFilters(){filteredTextures.clear();PavementMaterial.reset();}
    private static void bindCutout(net.minecraft.client.renderer.texture.AbstractTexture texture){
        int id=texture.getId();
        // Reapply after a reload, a new GL allocation or another material changing this texture.
        if(filteredTextures.getOrDefault(texture,-1)!=id||texture.blur||texture.mipmap){
            texture.setFilter(false,false);filteredTextures.put(texture,id);
        }
        GlStateManager._bindTexture(id);
    }
    static void draw(Batches queued,Matrix4f projection,Matrix4f view){
        var batches=queued.materials;
        if(batches.isEmpty())return;
        var inverse=new org.joml.Matrix3f(view).transpose();
        RenderType first=null;
        for(var entry:batches.entrySet()){
            if(cutoutTextures.containsKey(entry.getKey())&&first==null)first=entry.getKey();
        }
        for(var entry:batches.entrySet())if(!cutoutTextures.containsKey(entry.getKey())&&entry.getKey()!=paintMaterial()&&entry.getKey()!=emissive&&entry.getKey()!=signBody&&entry.getKey()!=tollBoard&&entry.getKey()!=signMetal&&entry.getKey()!=signPlate&&entry.getKey()!=signInk&&entry.getKey()!=signalLenses){
            // Keep the station in the opaque pass, ahead of lamp emission. Its beams
            // need actual depth even when viewed edge-on, without pavement bias.
            boolean station=entry.getKey()==tollStructure;
            if(station)RenderSystem.polygonOffset(0,0);
            try{drawMaterial(entry.getKey(),entry.getValue(),projection,inverse);}
            finally{if(station)RenderSystem.polygonOffset(-1,-8);}
        }
        if(first!=null){
        // All registered materials use exactly the same vanilla cutout state except for their diffuse texture.
        first.setupRenderState();
        var shader=RenderSystem.getShader();int unit=-1;
        try{
            if(shader.getClass()==ShaderInstance.class){
                setupShader(shader,projection,inverse);
                try{
                    unit=diffuseUnit(shader);
                    if(unit>=0){
                        int old=GlStateManager._getActiveTexture();
                        try{
                            GlStateManager._activeTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0+unit);
                            var textures=net.minecraft.client.Minecraft.getInstance().getTextureManager();
                            for(var entry:batches.entrySet()){
                                var key=cutoutTextures.get(entry.getKey());if(key==null)continue;
                                bindCutout(textures.getTexture(key));
                                drawBuffers(shader,entry.getValue());
                            }
                        }finally{GlStateManager._activeTexture(old);}
                    }
                }finally{shader.clear();}
            }
        }finally{VertexBuffer.unbind();first.clearRenderState();}
        if(unit<0)for(var entry:batches.entrySet())if(cutoutTextures.containsKey(entry.getKey()))
            drawMaterial(entry.getKey(),entry.getValue(),projection,inverse);
        }
        for(var entry:batches.entrySet())if(entry.getKey()==paintMaterial()||entry.getKey()==emissive){
            boolean paint=entry.getKey()==paintMaterial();
            if(paint){RenderSystem.enablePolygonOffset();RenderSystem.polygonOffset(-2,-16);}
            try{drawMaterial(entry.getKey(),entry.getValue(),projection,inverse);}
            finally{if(paint)RenderSystem.polygonOffset(-1,-8);}
        }
        // Sign frames and boards share a constant depth offset, without the road's slope bias.
        RenderSystem.disablePolygonOffset();
        for(var material:List.of(signMetal,signBody,tollBoard,signPlate,signInk,signalLenses)){
            var signage=batches.get(material);if(signage!=null)drawMaterial(material,signage,projection,inverse);
        }
    }
    static final RenderType tollStructure=RenderType.entityCutout(new ResourceLocation("splineroads","textures/road/white.png"));
    static final RenderType signBody=RenderType.entitySolid(new ResourceLocation("splineroads","textures/road/white.png"));
    private static final RenderType signSteel=RenderType.entitySolid(new ResourceLocation("minecraft","textures/block/iron_block.png"));
    // A slope-biased crossbeam can slice through a plaque. Different constant offsets
    // also put its backing in front of the green face at 256 m, so both use (0,+2).
    static final RenderType signMetal=new RenderType("splineroads_sign_metal",signSteel.format(),signSteel.mode(),signSteel.bufferSize(),signSteel.affectsCrumbling(),false,
        ()->{signSteel.setupRenderState();RenderSystem.enablePolygonOffset();RenderSystem.polygonOffset(0,2);},
        ()->{RenderSystem.polygonOffset(0,0);RenderSystem.disablePolygonOffset();signSteel.clearRenderState();}){};
    // Glyphs keep their real depth so intervening walls still hide them. The shared
    // two-unit board/frame offset resolves their 1 cm surface gap at 256 metres.
    // The text shader retains world light and fog without the directional diffuse
    // factor used for metal. Green backing, route badge and lettering now agree.
    static final RenderType signPlate=RenderType.text(new ResourceLocation("splineroads","textures/road/white.png"));
    static final RenderType tollBoard=new RenderType("splineroads_toll_board",signPlate.format(),signPlate.mode(),signPlate.bufferSize(),signPlate.affectsCrumbling(),false,
        ()->{signPlate.setupRenderState();RenderSystem.enablePolygonOffset();RenderSystem.polygonOffset(0,2);},
        ()->{RenderSystem.polygonOffset(0,0);RenderSystem.disablePolygonOffset();signPlate.clearRenderState();}){};
    // Unlike road paint, vertical artwork uses real depth, no slope offset, and
    // outward winding. A rear view cannot reveal arrows or badges at any distance.
    // CULL is the text material's normal/default state; its clearRenderState keeps
    // that default, while later NO_CULL materials manage their own disable/restore.
    static final RenderType signInk=new RenderType("splineroads_sign_ink",signPlate.format(),signPlate.mode(),signPlate.bufferSize(),signPlate.affectsCrumbling(),false,
        ()->{signPlate.setupRenderState();RenderSystem.disablePolygonOffset();RenderSystem.enableCull();},
        ()->{signPlate.clearRenderState();}){};
    static final RenderType signalLenses=RenderType.beaconBeam(new ResourceLocation("splineroads","textures/road/white.png"),false);
    static final RenderType emissive=RenderType.eyes(new ResourceLocation("splineroads","textures/road/white.png"));
    static final RenderType markings=RenderType.entityCutoutNoCull(new ResourceLocation("splineroads","textures/road/white.png"),false);
    public void close(){
        submissions=NO_DRAWS;
        for(var part:preparedUploads){if(!part.consumed){part.data.release();part.consumed=true;}if(part.lighting!=null)part.lighting.close();}
        preparedUploads.clear();
        streamedDraws.forEach(draw->draw.buffer().close());streamedDraws.clear();
        recycleBuilders();lightBuffers.forEach(LightBuffer::close);lightBuffers.clear();uploaded.values().forEach(VertexBuffer::close);uploaded.clear();fixturePaintBuffers.values().forEach(VertexBuffer::close);fixturePaintBuffers.clear();
    }
}
