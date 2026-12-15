package com.sora.splineroads.editor.models;

import com.google.gson.*;
import com.google.gson.stream.*;
import com.mojang.logging.LogUtils;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;
import javax.imageio.ImageIO;
import net.minecraftforge.fml.loading.FMLPaths;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Reads bounded input in place. Zip entries and saved texture paths are never extracted. */
public final class FacilityCatalog {
    static final int MIB=1024*1024;
    public record Catalog(Map<String,FacilityModel> byId,List<String> errors){}
    private static volatile Catalog current=new Catalog(Map.of(),List.of());
    public static Catalog current(){return current;}
    public static synchronized void reload(){current=load(FMLPaths.GAMEDIR.get().resolve("sr_facilities"));}
    public static Catalog load(Path root){
        var models=new LinkedHashMap<String,FacilityModel>();var errors=new ArrayList<String>();
        try{
            if(!Files.exists(root,NOFOLLOW_LINKS))Files.createDirectory(root);
            if(!Files.isDirectory(root,NOFOLLOW_LINKS))throw new IOException("sr_facilities 须为本地目录");
            try(var entries=Files.list(root)){
                var inputs=entries.filter(p->Files.isDirectory(p,NOFOLLOW_LINKS)||suffix(p,".zip")||suffix(p,".bbmodel")).sorted().toList();
                long retained=0;
                for(var file:inputs)try{
                    var model=read(file);
                    long bytes=model.textures.stream().mapToLong(t->(long)t.width()*t.height()*4+t.png().length).sum();
                    if(retained+bytes>96L*MIB)throw new IOException("目录纹理总量超过 96 MiB");
                    retained+=bytes;models.put(model.id,model);
                }catch(Exception ex){errors.add(file.getFileName()+" · "+reason(ex));}
            }
        }catch(Exception ex){errors.add(reason(ex));}
        errors.forEach(message->LogUtils.getLogger().warn("sr_facilities: {}",message));
        return new Catalog(Collections.unmodifiableMap(models),List.copyOf(errors));
    }
    private static String reason(Exception ex){
        var message=ex.getMessage();
        if(message==null)return "模型结构无效";
        return message.substring(0,Math.min(200,message.length())).replace('\n',' ').replace('\r',' ');
    }
    private static boolean suffix(Path p,String ext){return p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(ext);}
    private static byte[] readFile(Path p,int limit)throws IOException{
        if(!Files.isRegularFile(p,NOFOLLOW_LINKS)||Files.size(p)>limit)throw new IOException("文件无效或超过大小限制");
        try(var in=Files.newInputStream(p,NOFOLLOW_LINKS)){return bounded(in,limit);}
    }
    private static byte[] bounded(InputStream stream,int limit)throws IOException{
        byte[] bytes=stream.readNBytes(limit+1);
        if(bytes.length>limit)throw new IOException("资源超出大小限制");
        return bytes;
    }
    interface Images {byte[] find(String name)throws IOException;}
    private static String local(String name)throws IOException{
        if(name.isBlank()||name.equals(".")||name.equals("..")||name.contains("/")||name.contains("\\")||name.contains(":")||!name.toLowerCase(Locale.ROOT).endsWith(".png"))throw new IOException("纹理必须是模型同目录 PNG");
        return name;
    }
    private static FacilityModel read(Path input)throws Exception{
        String title=input.getFileName().toString(),kind;
        String jsonName;byte[] json;Images images;
        if(Files.isDirectory(input,NOFOLLOW_LINKS)){
            kind="文件夹";
            try(var files=Files.list(input)){
                var models=files.filter(p->suffix(p,".json")).limit(2).toList();
                if(models.size()!=1)throw new IOException("目录需要一份模型 JSON");
                jsonName=models.get(0).getFileName().toString();json=readFile(models.get(0),4*MIB);
            }
            images=n->readFile(input.resolve(local(n)),4*MIB);
        }else if(suffix(input,".zip")){
            kind="ZIP";var files=new LinkedHashMap<String,byte[]>();int entries=0,total=0;
            try(var zip=new ZipInputStream(new ByteArrayInputStream(readFile(input,12*MIB)))){
                for(ZipEntry e;(e=zip.getNextEntry())!=null;){
                    String name=e.getName();
                    if(++entries>128||name.contains("\\")||name.contains(":")||name.startsWith("/")||Arrays.stream(name.split("/")).anyMatch(s->s.equals(".")||s.equals("..")||s.isEmpty()))throw new IOException("ZIP 条目名称或数量无效");
                    var data=bounded(zip,Math.min(4*MIB,12*MIB-total));total+=data.length;
                    if(!e.isDirectory()&&files.put(name,data)!=null)throw new IOException("ZIP 中有重复文件");
                }
            }
            var models=files.keySet().stream().filter(n->n.toLowerCase(Locale.ROOT).endsWith(".json")).toList();
            if(models.size()!=1)throw new IOException("ZIP 需要一份模型 JSON");
            String path=models.get(0);String parent=path.substring(0,path.lastIndexOf('/')+1);
            if(parent.chars().filter(c->c=='/').count()>1)throw new IOException("ZIP 仅支持根目录或一层外目录");
            jsonName=path.substring(parent.length());json=files.get(path);
            images=n->{var bytes=files.get(parent+local(n));if(bytes==null)throw new IOException("缺少纹理 "+n);return bytes;};
            title=title.substring(0,title.length()-4);
        }else{
            kind="BBMODEL";jsonName=title;json=readFile(input,8*MIB);
            title=title.substring(0,title.length()-8);
            images=n->readFile(input.resolveSibling(local(n)),4*MIB);
        }
        var digest=MessageDigest.getInstance("SHA-256");
        for(String value:List.of(kind,title,jsonName))update(digest,value.getBytes(StandardCharsets.UTF_8));
        update(digest,json);
        var parser=new FacilityParser(images,jsonName);
        parser.parse(parseJson(json),kind.equals("BBMODEL"));
        for(var t:parser.textures)update(digest,t.png());
        return new FacilityModel(HexFormat.of().formatHex(digest.digest()),title,kind,parser.textures,parser.cubes);
    }
    private static void update(MessageDigest digest,byte[] bytes){
        digest.update(ByteBuffer.allocate(4).putInt(bytes.length).array());digest.update(bytes);
    }
    private static JsonObject parseJson(byte[] bytes)throws IOException{
        String input=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        try(var in=new JsonReader(new StringReader(input))){
            var object=new LimitedJson(in).value(0).getAsJsonObject();
            if(in.peek()!=JsonToken.END_DOCUMENT)throw new IOException("JSON 包含多余内容");
            return object;
        }
    }
    /** Build the tree while validating it; a catalog reload reads each JSON token once. */
    private static final class LimitedJson {
        private final JsonReader in;
        private int tokens;
        LimitedJson(JsonReader in){this.in=in;}
        private void token()throws IOException{
            if(++tokens>180000)throw new IOException("JSON 层级或长度超过限制");
        }
        JsonElement value(int depth)throws IOException{
            token();
            return switch(in.peek()){
                case BEGIN_ARRAY -> {
                    if(depth>=80)throw new IOException("JSON 层级或长度超过限制");
                    var a=new JsonArray();in.beginArray();
                    while(in.hasNext())a.add(value(depth+1));
                    token();in.endArray();yield a;
                }
                case BEGIN_OBJECT -> {
                    if(depth>=80)throw new IOException("JSON 层级或长度超过限制");
                    var o=new JsonObject();in.beginObject();
                    while(in.hasNext()){token();String key=in.nextName();o.add(key,value(depth+1));}
                    token();in.endObject();yield o;
                }
                case STRING -> new JsonPrimitive(in.nextString());
                case NUMBER -> new JsonPrimitive(new com.google.gson.internal.LazilyParsedNumber(in.nextString()));
                case BOOLEAN -> new JsonPrimitive(in.nextBoolean());
                case NULL -> {in.nextNull();yield JsonNull.INSTANCE;}
                default -> throw new IOException("JSON 内容不完整");
            };
        }
    }
    static FacilityModel.Texture png(byte[] bytes)throws IOException{
        if(bytes.length<33||ByteBuffer.wrap(bytes).getLong()!=0x89504e470d0a1a0aL)throw new IOException("纹理不是 PNG");
        var buf=ByteBuffer.wrap(bytes);int width=buf.getInt(16),height=buf.getInt(20);
        if(width<1||height<1||width>2048||height>2048||(long)width*height>2048L*1024)throw new IOException("PNG 尺寸超过限制");
        try(var input=new javax.imageio.stream.MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))){
            var reader=ImageIO.getImageReadersByFormatName("PNG").next();
            try{reader.setInput(input,true,true);var decoded=reader.read(0);decoded.flush();}finally{reader.dispose();}
        }
        return new FacilityModel.Texture(bytes,width,height);
    }
    private FacilityCatalog(){}
}
