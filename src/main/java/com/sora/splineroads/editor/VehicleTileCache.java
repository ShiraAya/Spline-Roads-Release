package com.sora.splineroads.editor;

import com.google.common.hash.Hashing;
import com.sora.splineroads.RoadCollisionBlocks;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadEnvelope;
import it.unimi.dsi.fastutil.ints.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.fml.loading.FMLPaths;

/** Optional derived data. A cache slot is reusable only for the exact triangles in this chunk. */
final class VehicleTileCache {
    private static final Comparator<Point3> POINT=Comparator.comparingDouble(Point3::x)
        .thenComparingDouble(Point3::y).thenComparingDouble(Point3::z);
    static final Comparator<RoadEnvelope.Deck> ORDER=Comparator.comparing(RoadEnvelope.Deck::a,POINT)
        .thenComparing(RoadEnvelope.Deck::b,POINT).thenComparing(RoadEnvelope.Deck::c,POINT)
        .thenComparingDouble(RoadEnvelope.Deck::thickness).thenComparing(RoadEnvelope.Deck::contact);
    static byte[] stamp(Collection<RoadEnvelope.Deck> faces,Level level){
        var hash=Hashing.sha256().newHasher();
        hash.putInt(level.getMinBuildHeight()).putInt(level.getMaxBuildHeight());
        for(var f:faces){
            put(hash,f.a());put(hash,f.b());put(hash,f.c());hash.putDouble(f.thickness()).putBoolean(f.contact()==RoadEnvelope.Contact.SIDEWALK);
        }
        return hash.hash().asBytes();
    }
    private static void put(com.google.common.hash.Hasher hash,Point3 p){
        hash.putDouble(p.x()).putDouble(p.y()).putDouble(p.z());
    }
    static Path file(Level level,int cx,int cz){
        var dim=level.dimension().location();
        return FMLPaths.GAMEDIR.get().resolve("cache/splineroads/vehicle-v1")
            .resolve(dim.getNamespace()).resolve(dim.getPath()).resolve("r."+(cx>>5)+"."+(cz>>5)).resolve(cx+"."+cz+".bin");
    }
    private static boolean valid(int[] boxes){
        for(int i=0;i<boxes.length;i+=6){
            for(int k=0;k<3;k++)if(boxes[i+k]>=boxes[i+k+3]||boxes[i+k+3]>4096)return false;
            if((boxes[i]|boxes[i+2]|boxes[i+3]|boxes[i+5])%512!=0)return false;
        }
        return true;
    }
    static Int2ObjectMap<VoxelShape> read(Path file,byte[] stamp,int minY,int maxY){
        if(!Files.isRegularFile(file))return null;
        try(var in=new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(file))))){
            if(!Arrays.equals(stamp,in.readNBytes(stamp.length)))return null;
            int count=in.readInt(),limit=256*(maxY-minY);
            if(count<0||count>limit)return null;
            var palette=new VoxelShape[count];int total=0;
            for(int i=0;i<count;i++){
                int length=in.readInt();
                if(length<=0||length%6!=0||length>196608||(total+=length)>4000000)return null;
                var boxes=new int[length];for(int j=0;j<length;j++)boxes[j]=in.readUnsignedShort();
                if(!valid(boxes))return null;
                palette[i]=RoadCollisionBlocks.preparedShape(boxes);
            }
            int cells=in.readInt();if(cells<count||cells>limit)return null;
            var result=new Int2ObjectOpenHashMap<VoxelShape>(cells);
            for(int i=0;i<cells;i++){
                int key=in.readInt(),id=in.readInt();
                if((key>>8)<minY||(key>>8)>=maxY||id<0||id>=count||result.put(key,palette[id])!=null)return null;
            }
            return in.read()==-1?result:null;
        }catch(IOException ex){return null;}
    }
    static void write(Path file,byte[] stamp,List<int[]> palette,Int2IntMap cells){
        Path temp=null;
        try{
            Files.createDirectories(file.getParent());temp=Files.createTempFile(file.getParent(),"vehicle-",".tmp");
            try(var out=new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(temp))))){
                out.write(stamp);out.writeInt(palette.size());
                for(var boxes:palette){out.writeInt(boxes.length);for(int coordinate:boxes)out.writeShort(coordinate);}
                out.writeInt(cells.size());
                for(var cell:cells.int2IntEntrySet()){out.writeInt(cell.getIntKey());out.writeInt(cell.getIntValue());}
            }
            Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }catch(IOException ignored){
            // Cache maintenance is optional. The completed in-memory collision stays authoritative.
        }finally{if(temp!=null)try{Files.deleteIfExists(temp);}catch(IOException ignored){}}
    }
    private VehicleTileCache(){}
}
