package com.sora.splineroads.editor;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.CRC32;
import net.minecraft.nbt.*;
import net.minecraftforge.fml.loading.FMLPaths;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** SRB1, including files saved by Beta.3. Paths come only from this game instance. */
final class BuildingFiles {
    private static final int MAGIC=0x53524231;
    private static final int MAX_BYTES=512*1024;
    private BuildingFiles(){}

    static Path directory()throws IOException{
        Path root=FMLPaths.GAMEDIR.get().resolve("sr_buildings");
        try{Files.createDirectory(root);}catch(FileAlreadyExistsException exists){/* verify below */}
        if(!Files.isDirectory(root,NOFOLLOW_LINKS))throw new IOException("Invalid SR building folder");
        return root;
    }
    static Path path(Path root,int id){
        return root.resolve(Integer.toUnsignedString(id)+".srb");
    }
    static List<Path> files(Path root,boolean legacy)throws IOException{
        // Only one level of old UUID directories. Reject symlinks at both levels.
        try(var stream=Files.list(root)){
            return stream.filter(p->{
                String name=p.getFileName().toString();
                if(legacy)return name.matches("(?i)[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}") && Files.isDirectory(p,NOFOLLOW_LINKS);
                return name.toLowerCase(Locale.ROOT).endsWith(".srb");
            }).sorted().toList();
        }
    }

    static void store(Path folder,CompoundTag row)throws IOException{
        Path target=path(folder,row.getInt("Id"));
        if(Files.exists(target,NOFOLLOW_LINKS)){
            if(row.equals(read(target)))return;
            throw new FileAlreadyExistsException(target.toString());
        }
        var bytes=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(bytes)){
            out.writeInt(MAGIC);
            out.writeInt(row.getInt("Id"));
            out.writeUTF(row.getString("Use"));
            out.writeUTF(row.getString("Name"));
            for(String key:List.of("Width","Depth","Height"))out.writeByte(row.getInt(key));
            var palette=row.getList("Palette",Tag.TAG_COMPOUND);
            out.writeShort(palette.size());
            for(Tag tag:palette){
                var state=(CompoundTag)tag;
                out.writeUTF(state.getString("Name"));
                var props=state.getCompound("Properties");
                out.writeByte(props.size());
                for(var key:new TreeSet<>(props.getAllKeys())){
                    out.writeUTF(key);out.writeUTF(props.getString(key));
                }
            }
            out.write(row.getByteArray("Cells"));
            var crc=new CRC32();crc.update(bytes.toByteArray());out.writeInt((int)crc.getValue());
        }
        if(bytes.size()>MAX_BYTES)throw new IOException("SR building too large");
        var tmp=Files.createTempFile(folder,".sr-",".tmp");
        try{
            Files.write(tmp,bytes.toByteArray());
            Files.move(tmp,target);
        }finally{Files.deleteIfExists(tmp);}
    }
    static CompoundTag read(Path file)throws IOException{
        if(!Files.isRegularFile(file,NOFOLLOW_LINKS))throw new IOException("Not a regular SR building");
        byte[] bytes;
        try(var stream=Files.newInputStream(file,NOFOLLOW_LINKS)){
            bytes=stream.readNBytes(MAX_BYTES+1);
        }
        if(bytes.length>MAX_BYTES||bytes.length<16)throw new IOException("Invalid SR building length");
        var crc=new CRC32();crc.update(bytes,0,bytes.length-4);
        try(var in=new DataInputStream(new ByteArrayInputStream(bytes))){
            if(in.readInt()!=MAGIC)throw new IOException("Unknown SR building format");
            var row=new CompoundTag();
            row.putInt("Format",1);row.putInt("Id",in.readInt());
            row.putString("Use",in.readUTF());row.putString("Name",in.readUTF());
            for(String key:List.of("Width","Depth","Height"))row.putInt(key,in.readUnsignedByte());
            int w=row.getInt("Width"),d=row.getInt("Depth"),h=row.getInt("Height");
            CustomBuildings.dimensions(w,d,h);
            var palette=new ListTag();
            int count=in.readUnsignedShort();
            if(count<1||count>256)throw new IOException("Invalid palette length");
            for(int i=0;i<count;i++){
                var state=new CompoundTag();
                state.putString("Name",in.readUTF());
                var props=new CompoundTag();
                int n=in.readUnsignedByte();
                if(n>32)throw new IOException("Invalid property count");
                for(int j=0;j<n;j++)props.putString(in.readUTF(),in.readUTF());
                if(props.size()!=n)throw new IOException("Duplicate property");
                if(n>0)state.put("Properties",props);
                palette.add(state);
            }
            row.put("Palette",palette);
            row.putByteArray("Cells",in.readNBytes(w*d*h));
            if(in.readInt()!=(int)crc.getValue()||in.read()!=-1)throw new IOException("Invalid SR building checksum");
            return row;
        }
    }
}
