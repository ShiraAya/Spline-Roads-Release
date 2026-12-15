package com.sora.splineroads.editor;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Random;
import java.util.zip.GZIPInputStream;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;

public final class CheckpointCompressionVerification {
    public static void main(String[] args) throws IOException {
        int count=0;
        for(int length:new int[]{0,1,262112,262144,262145,524288,900000}){
            for(boolean noisy:new boolean[]{false,true}){
                byte[] data=new byte[length];
                if(noisy)new Random(9753).nextBytes(data);
                else for(int i=0;i<data.length;i++)data[i]=(byte)((i%32561)/103);
                var root=new CompoundTag();root.putByteArray("terrain",data);
                var raw=new ByteArrayOutputStream();NbtIo.write(root,new DataOutputStream(raw));
                var out=new ByteArrayOutputStream();CheckpointCompression.write(root,out);
                byte[] compressed=out.toByteArray();
                try(var in=new GZIPInputStream(new ByteArrayInputStream(compressed))){
                    if(!Arrays.equals(raw.toByteArray(),in.readAllBytes()))throw new AssertionError("changed bytes at length "+length);
                }
                if(!root.equals(NbtIo.readCompressed(new ByteArrayInputStream(compressed))))throw new AssertionError("vanilla read failed");
                count++;
            }
        }
        var multi=new CompoundTag();multi.putByteArray("world",new byte[1048576]);
        try{
            CheckpointCompression.write(multi,new OutputStream(){
                int written;
                @Override public void write(int value)throws IOException{if(++written>64)throw new IOException("injected write failure");}
            });
            throw new AssertionError("write failure lost");
        }catch(IOException expected){if(!expected.getMessage().equals("injected write failure"))throw expected;}
        System.out.println("CHECKPOINT_COMPRESSION_PASS roundTrips="+count+" failurePropagated=true");
    }
}
