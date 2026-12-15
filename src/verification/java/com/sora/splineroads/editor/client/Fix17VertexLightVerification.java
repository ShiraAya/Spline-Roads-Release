package com.sora.splineroads.editor.client;

import com.google.common.collect.ImmutableMap;
import com.mojang.blaze3d.vertex.*;
import java.lang.reflect.*;
import java.nio.*;
import java.util.*;
import net.minecraft.client.renderer.LightTexture;

/** Validate real packed vertex formats without creating an OpenGL context. */
public final class Fix17VertexLightVerification {
    private static int checks;
    private static void check(boolean value,String reason){checks++;if(!value)throw new AssertionError(reason);}
    private static final class Fixture implements AutoCloseable {
        final Object data;final ByteBuffer original,lights;final byte[] bytes;final int count,stride,lightOffset;
        Fixture(VertexFormat format,int count,int recorded,boolean tracked)throws Exception{
            this.count=count;stride=format.getVertexSize();int offset=-1;
            for(int i=0;i<format.getElements().size();i++)if(format.getElements().get(i).getUsage()==VertexFormatElement.Usage.UV&&format.getElements().get(i).getIndex()==2)offset=format.getOffset(i);
            lightOffset=offset;original=ByteBuffer.allocate(count*stride+12).order(ByteOrder.nativeOrder());
            for(int i=0;i<original.capacity();i++)original.put(i,(byte)(i*37+11));
            // A nonzero slice start catches readers that ignore the draw buffer position.
            original.position(12);var source=original.slice().order(ByteOrder.nativeOrder());
            for(int i=0;i<count;i++)if(offset>=0)source.putInt(i*stride+offset,LightTexture.pack(i%16,(i*7)%16));
            bytes=new byte[original.capacity()];for(int i=0;i<bytes.length;i++)bytes[i]=original.get(i);
            var type=Class.forName("com.sora.splineroads.editor.client.RoadMesh$LocalBuilder");
            var ctor=type.getDeclaredConstructor();ctor.setAccessible(true);var builder=ctor.newInstance();
            var keys=new long[count];var caps=new byte[count];
            for(int i=0;i<count;i++){keys[i]=i%4;caps[i]=(byte)(tracked?(i%5==0?-1:i%3==0?12:15):-1);}
            set(type,builder,"lightPositions",keys);set(type,builder,"skyCaps",caps);set(type,builder,"lightVertices",recorded);
            var state=new BufferBuilder.DrawState(format,count,count/4*6,VertexFormat.Mode.QUADS,VertexFormat.IndexType.INT,false,true);
            var lightType=Class.forName("com.sora.splineroads.editor.client.RoadMesh$LightBuffer");
            var capture=lightType.getDeclaredMethod("capture",BufferBuilder.DrawState.class,ByteBuffer.class,type);capture.setAccessible(true);
            data=capture.invoke(null,state,source,builder);
            if(data==null){lights=null;return;}
            var value=lightType.getDeclaredField("values");value.setAccessible(true);lights=(ByteBuffer)value.get(data);
        }
        private static void set(Class<?> type,Object instance,String field,Object value)throws Exception{var f=type.getDeclaredField(field);f.setAccessible(true);f.set(instance,value);}
        long patch(Map<Long,Integer> changes)throws Exception{var m=data.getClass().getDeclaredMethod("patch",Map.class);m.setAccessible(true);return(long)m.invoke(data,changes);}
        public void close()throws Exception{if(data!=null){var m=data.getClass().getDeclaredMethod("close");m.setAccessible(true);m.invoke(data);}}
    }
    private static void layout(VertexFormat format)throws Exception{
        try(var f=new Fixture(format,128,128,true)){
            check(f.data!=null,"supported format has a light-only stream, stride="+f.stride);
            for(int i=0;i<f.count;i++)check(f.lights.getInt(i*4)==LightTexture.pack(i%16,(i*7)%16),"initial packed UV2 is copied exactly at real format offset");
            var changed=Map.of(0L,LightTexture.pack(7,15),1L,LightTexture.pack(2,1),3L,LightTexture.pack(10,14));
            check(f.patch(changed)>=0,"changed referenced light produces an upload range");
            for(int i=0;i<f.count;i++){
                int expected=LightTexture.pack(i%16,(i*7)%16);
                if(i%5!=0&&changed.containsKey((long)(i%4))){int raw=changed.get((long)(i%4));expected=LightTexture.pack(LightTexture.block(raw),Math.min(i%3==0?12:15,LightTexture.sky(raw)));}
                check(f.lights.getInt(i*4)==expected,"only exact referenced vertices update; lamps and sky caps retain their values");
            }
            check(f.patch(changed)==-1,"same packed values need no second GPU upload");
            check(f.patch(Map.of(99L,0))==-1,"unrelated block does not upload this mesh");
            for(int i=0;i<f.bytes.length;i++)check(f.original.get(i)==f.bytes[i],"position, UV, normals, shader extras and source light bytes remain untouched");
        }
    }
    public static int run(){
        checks=0;
        try{
            layout(DefaultVertexFormat.NEW_ENTITY);layout(DefaultVertexFormat.BLOCK);layout(DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP);
            var extended=ImmutableMap.<String,VertexFormatElement>builder();extended.putAll(DefaultVertexFormat.NEW_ENTITY.getElementMapping());
            extended.put("CustomMidUV",new VertexFormatElement(3,VertexFormatElement.Type.FLOAT,VertexFormatElement.Usage.UV,2));
            extended.put("CustomEntity",new VertexFormatElement(4,VertexFormatElement.Type.SHORT,VertexFormatElement.Usage.UV,2));
            layout(new VertexFormat(extended.build()));
            try(var incomplete=new Fixture(DefaultVertexFormat.NEW_ENTITY,8,4,true)){check(incomplete.data==null,"extra shader-emitted vertices use full-rebuild fallback");}
            try(var fixed=new Fixture(DefaultVertexFormat.NEW_ENTITY,8,8,false)){check(fixed.data==null,"constant-only vertices need no auxiliary buffer");}
            var strange=new VertexFormat(ImmutableMap.of("Position",DefaultVertexFormat.ELEMENT_POSITION,"UV2",new VertexFormatElement(2,VertexFormatElement.Type.FLOAT,VertexFormatElement.Usage.UV,2)));
            try(var unsupported=new Fixture(strange,8,8,true)){check(unsupported.data==null,"unknown light encoding takes safe full-rebuild fallback");}
        }catch(Exception ex){throw new AssertionError(ex);}
        System.out.println("Fix17 vertex-light formats: "+checks+" checks; vanilla and extended stride, exact UV2, constants, sky caps, unsupported fallback");return checks;
    }
    public static void main(String[] args){run();}
    private Fix17VertexLightVerification(){}
}
