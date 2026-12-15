package com.sora.splineroads.editor.models;

import com.google.gson.*;
import java.io.*;
import java.util.*;
import org.joml.Matrix4d;
import static com.sora.splineroads.editor.models.FacilityModel.*;

final class FacilityParser {
    final List<Texture> textures=new ArrayList<>();
    final List<Cube> cubes=new ArrayList<>();
    private final FacilityCatalog.Images images;
    private final String file;
    private final Map<String,Integer> slots=new HashMap<>();
    private final Map<String,JsonObject> elements=new LinkedHashMap<>(),groups=new HashMap<>();
    private final Set<String> used=new HashSet<>();
    private final List<double[]> uvSizes=new ArrayList<>();
    private double width=16,height=16;
    private int pixels;
    private boolean nativeFile,defaultBox,defaultTexture,separateGroups;
    FacilityParser(FacilityCatalog.Images images,String file){this.images=images;this.file=file;}
    private static IllegalArgumentException bad(String why){return new IllegalArgumentException(why);}
    private static JsonArray array(JsonObject o,String key){return o.has(key)?o.getAsJsonArray(key):new JsonArray();}
    private static String str(JsonObject o,String key,String fallback){return o.has(key)?o.get(key).getAsString():fallback;}
    private static boolean flag(JsonObject o,String key,boolean fallback){return o.has(key)?o.get(key).getAsBoolean():fallback;}
    private static double num(JsonElement e){
        double n=e.getAsDouble();
        if(!Double.isFinite(n))throw bad("坐标、尺寸或角度不是有限数值");
        return n;
    }
    private static double number(JsonObject o,String key,double fallback){return o.has(key)?num(o.get(key)):fallback;}
    private static double[] vector(JsonElement e,int size){
        var a=e.getAsJsonArray();if(a.size()!=size)throw bad("向量维数无效");
        double[] v=new double[size];for(int i=0;i<size;i++)v[i]=num(a.get(i));return v;
    }
    private static double[] vec(JsonObject o,String key){return o.has(key)?vector(o.get(key),3):new double[3];}
    private static Matrix4d transform(Matrix4d parent,double[] pivot,double[] r){
        return new Matrix4d(parent).translate(pivot[0],pivot[1],pivot[2])
                .rotateZYX(Math.toRadians(r[2]),Math.toRadians(r[1]),Math.toRadians(r[0]))
                .translate(-pivot[0],-pivot[1],-pivot[2]);
    }
    void parse(JsonObject o,boolean bb)throws IOException{
        nativeFile=bb;var base=new Matrix4d();
        if(bb){
            var meta=o.getAsJsonObject("meta");String version=str(meta,"format_version","");
            if(!(version.startsWith("4.")||version.startsWith("5.")))throw bad("仅支持 Blockbench 4.x / 5.x 工程");
            separateGroups=version.startsWith("5.");
            String format=str(meta,"model_format","");
            if(!Set.of("free","bedrock","java_block").contains(format))throw bad("未支持的 Blockbench 工程格式 "+format);
            if(format.equals("java_block"))base.translate(-8,0,-8);
            defaultBox=flag(meta,"box_uv",false);defaultTexture=format.equals("bedrock");
            var res=o.getAsJsonObject("resolution");width=number(res,"width",16);height=number(res,"height",16);
            for(var elem:array(o,"textures")){
                var t=elem.getAsJsonObject();String data=str(t,"source","");byte[] png;
                if(data.startsWith("data:image/png;base64,"))png=Base64.getDecoder().decode(data.substring(22));
                else{
                    // Absolute editor paths are never opened. A portable sibling name is sufficient.
                    String path=str(t,"relative_path","");if(path.startsWith("./"))path=path.substring(2);
                    if(path.isBlank()||path.contains("/")||path.contains("\\")||path.contains(":"))path=str(t,"name","");
                    png=images.find(path);
                }
                int i=texture(png,format.equals("free")?number(t,"uv_width",width):width,format.equals("free")?number(t,"uv_height",height):height);
                slots.put(""+i,i);if(t.has("uuid"))slots.put(t.get("uuid").getAsString(),i);
            }
            for(var e:array(o,"groups"))put(groups,e.getAsJsonObject(),"uuid");
            for(var e:array(o,"elements"))put(elements,e.getAsJsonObject(),"uuid");
            tree(array(o,"outliner"),base,false,true);
        }else if(o.has("minecraft:geometry")){bedrock(o);return;}
        else if(o.has("elements")){
            base.translate(-8,0,-8);var names=o.getAsJsonObject("textures");if(names==null)throw bad("缺少导出纹理");
            var loaded=new HashMap<String,Integer>();
            for(String slot:names.keySet()){
                if(slot.equals("particle"))continue;
                String name=names.get(slot).getAsString();var seen=new HashSet<String>();
                while(name.startsWith("#")){
                    if(!seen.add(name)||!names.has(name.substring(1)))throw bad("无效纹理别名");
                    name=names.get(name.substring(1)).getAsString();
                }
                name=name.substring(Math.max(name.lastIndexOf('/'),name.lastIndexOf(':'))+1);
                if(!name.toLowerCase(Locale.ROOT).endsWith(".png"))name+=".png";
                Integer i=loaded.get(name);if(i==null){
                    byte[] png;try{png=images.find(name);}catch(IOException ex){
                        if(names.keySet().stream().filter(s->!s.equals("particle")).count()!=1)throw ex;
                        png=images.find(stem()+".png");
                    }
                    i=texture(png,16,16);loaded.put(name,i);
                }
                slots.put("#"+slot,i);
            }
            for(var e:array(o,"elements"))elements.put(""+elements.size(),e.getAsJsonObject());
            tree(array(o,"groups"),base,false,true);
        }else throw bad("未识别 JSON，需 Java Block/Item elements 或 Bedrock minecraft:geometry");
        for(var e:elements.entrySet())if(!used.contains(e.getKey()))element(e.getValue(),base,false);
    }
    private String stem(){return file.substring(0,file.lastIndexOf('.'));}
    private int texture(byte[] bytes,double w,double h)throws IOException{
        if(w<=0||h<=0)throw bad("UV 尺寸无效");
        var t=FacilityCatalog.png(bytes);pixels+=t.width()*t.height();
        if(pixels>4*1024*1024)throw bad("模型纹理总像素超过限制");
        uvSizes.add(new double[]{w,h});textures.add(t);return textures.size()-1;
    }
    private static void put(Map<String,JsonObject> map,JsonObject item,String key){
        if(map.put(item.get(key).getAsString(),item)!=null)throw bad("模型内标识重复");
    }
    private void tree(JsonArray children,Matrix4d parent,boolean light,boolean visible){
        for(var child:children){
            if(child.isJsonPrimitive()){
                String id=child.getAsString();var e=elements.get(id);
                if(e==null||!used.add(id))throw bad("分组引用缺失或重复");
                if(visible)element(e,parent,light);
            }else{
                var node=child.getAsJsonObject();var g=groups.getOrDefault(str(node,"uuid",""),node);
                if(separateGroups&&g==node)throw bad("分组定义缺失");
                tree(array(node,"children"),transform(parent,vec(g,"origin"),vec(g,"rotation")),light||str(g,"name","").startsWith("[Light]"),
                        visible&&flag(g,"export",true)&&flag(g,"visibility",true));
            }
        }
    }
    private void element(JsonObject e,Matrix4d base,boolean light){
        if(!flag(e,"export",true)||!flag(e,"visibility",true))return;
        if(!str(e,"type","cube").equals("cube")||!e.has("from")||!e.has("to"))throw bad("仅支持方块几何，不支持网格或其他元素");
        var from=vec(e,"from");var to=vec(e,"to");var p=vec(e,"origin");double[] r=new double[3];var pose=base;
        if(e.has("rotation")){
            if(e.get("rotation").isJsonArray())r=vec(e,"rotation");
            else{
                var rot=e.getAsJsonObject("rotation");p=vec(rot,"origin");
                if(rot.has("axis")){
                    int a=List.of("x","y","z").indexOf(str(rot,"axis",""));if(a<0)throw bad("未知旋转轴");
                    r[a]=number(rot,"angle",0);
                    if(flag(rot,"rescale",false)){
                        double k=1/Math.cos(Math.toRadians(r[a]));if(k<=0||k>2)throw bad("不支持此旋转缩放");
                        pose=new Matrix4d(base).translate(p[0],p[1],p[2]).scale(a==0?1:k,a==1?1:k,a==2?1:k).translate(-p[0],-p[1],-p[2]);
                    }
                }else r=new double[]{number(rot,"x",0),number(rot,"y",0),number(rot,"z",0)};
            }
        }
        boolean box=nativeFile&&flag(e,"box_uv",defaultBox);
        var boxUV=box?boxUV(from,to,e.has("uv_offset")?vector(e.get("uv_offset"),2):new double[2],flag(e,"mirror_uv",false)):null;
        var faces=new ArrayList<Face>();var map=e.getAsJsonObject("faces");
        for(int s=0;s<6;s++){
            var f=map.getAsJsonObject(SIDES.get(s));if(f==null)continue;
            var ref=f.get("texture");if(ref!=null&&ref.isJsonNull())continue;
            Integer i=ref==null?(defaultTexture&&!textures.isEmpty()?Integer.valueOf(0):null):slots.get(ref.getAsString());
            if(i==null)throw bad("方块面纹理缺失或未分配");
            double[] uv=box?boxUV[s]:f.has("uv")?vector(f.get("uv"),4):autoUV(s,from,to);
            faces.add(face(s,i,uv,number(f,"rotation",0)));
        }
        var stretch=e.has("stretch")?vec(e,"stretch"):new double[]{1,1,1};double inflate=number(e,"inflate",0);
        for(int i=0;i<3;i++){double mid=(from[i]+to[i])/2,half=((to[i]-from[i])/2+inflate)*stretch[i];from[i]=mid-half;to[i]=mid+half;}
        add(transform(pose,p,r),from,to,faces,light);
    }
    private void add(Matrix4d pose,double[] from,double[] to,List<Face> faces,boolean light){
        if(faces.isEmpty())return;
        for(int i=0;i<3;i++)if(to[i]<=from[i])throw bad("当前不支持零厚度或反向方块");
        cubes.add(FacilityModel.cube(pose,from,to,faces,light));
    }
    private Face face(int side,int texture,double[] uv,double rot){
        if(rot%90!=0)throw bad("仅支持 90° 倍数的面 UV 旋转");
        var size=uvSizes.get(texture);
        return new Face(side,texture,uv[0]/size[0],uv[1]/size[1],uv[2]/size[0],uv[3]/size[1],Math.floorMod((int)(rot/90),4));
    }
    private static double[] autoUV(int s,double[] a,double[] b){
        return switch(s){
            case 0 -> new double[]{16-b[0],16-b[1],16-a[0],16-a[1]};
            case 1 -> new double[]{16-b[2],16-b[1],16-a[2],16-a[1]};
            case 2 -> new double[]{a[0],16-b[1],b[0],16-a[1]};
            case 3 -> new double[]{a[2],16-b[1],b[2],16-a[1]};
            case 4 -> new double[]{a[0],a[2],b[0],b[2]};
            default -> new double[]{a[0],16-b[2],b[0],16-a[2]};
        };
    }
    private static double[][] boxUV(double[] a,double[] b,double[] offset,boolean mirror){
        double x=Math.floor(b[0]-a[0]+1e-7),y=Math.floor(b[1]-a[1]+1e-7),z=Math.floor(b[2]-a[2]+1e-7);
        double[][] uv={{z,z,z+x,z+y},{0,z,z,z+y},{2*z+x,z,2*z+2*x,z+y},{z+x,z,2*z+x,z+y},{z+x,z,z,0},{z+2*x,0,z+x,z}};
        if(mirror){double[] t=uv[1];uv[1]=uv[3];uv[3]=t;}
        for(var f:uv){if(mirror){double t=f[0];f[0]=f[2];f[2]=t;}for(int i=0;i<4;i++)f[i]+=offset[i%2];}
        return uv;
    }
    private void bedrock(JsonObject root)throws IOException{
        var geometries=array(root,"minecraft:geometry");if(geometries.size()!=1)throw bad("每项需要一套 Bedrock 几何");
        var g=geometries.get(0).getAsJsonObject();var desc=g.getAsJsonObject("description");
        width=number(desc,"texture_width",16);height=number(desc,"texture_height",16);
        byte[] png;
        try{png=images.find(stem()+".png");}catch(IOException ex){if(!stem().endsWith(".geo"))throw ex;png=images.find(stem().substring(0,stem().length()-4)+".png");}
        texture(png,width,height);var bones=new LinkedHashMap<String,JsonObject>();
        for(var e:array(g,"bones"))put(bones,e.getAsJsonObject(),"name");
        record Frame(Matrix4d pose,boolean light){}
        var frames=new IdentityHashMap<JsonObject,Frame>();
        for(var bone:bones.values()){
            if(bone.has("poly_mesh")||bone.has("texture_meshes"))throw bad("未支持 Bedrock 网格几何");
            var chain=new ArrayDeque<JsonObject>();Set<JsonObject> seen=Collections.newSetFromMap(new IdentityHashMap<>());
            var parent=new Frame(new Matrix4d(),false);
            for(var b=bone;b!=null;){
                if(frames.containsKey(b)){parent=frames.get(b);break;}
                if(!seen.add(b))throw bad("骨骼层级无效");
                chain.push(b);if(!b.has("parent"))break;
                b=bones.get(b.get("parent").getAsString());if(b==null)throw bad("父骨骼缺失");
            }
            var pose=parent.pose();boolean light=parent.light();
            for(var b:chain){
                pose=bedrockPose(pose,b);light|=str(b,"name","").startsWith("[Light]");
                frames.put(b,new Frame(pose,light));
            }
            for(var e:array(bone,"cubes")){
                var c=e.getAsJsonObject();var a=vec(c,"origin");var size=vec(c,"size");a[0]=-a[0]-size[0];
                var b=new double[]{a[0]+size[0],a[1]+size[1],a[2]+size[2]};
                var uv=c.get("uv");var faces=new ArrayList<Face>();
                if(uv==null||uv.isJsonArray()){
                    var layout=boxUV(a,b,uv==null?new double[2]:vector(uv,2),flag(c,"mirror",flag(bone,"mirror",false)));
                    for(int s=0;s<6;s++)faces.add(face(s,0,layout[s],0));
                }else for(int s=0;s<6;s++){
                    var f=uv.getAsJsonObject().getAsJsonObject(SIDES.get(s));if(f==null)continue;
                    var at=vector(f.get("uv"),2);var wh=f.has("uv_size")?vector(f.get("uv_size"),2):new double[]{s==1||s==3?size[2]:size[0],s>=4?size[2]:size[1]};
                    var rect=s>=4?new double[]{at[0]+wh[0],at[1]+wh[1],at[0],at[1]}:new double[]{at[0],at[1],at[0]+wh[0],at[1]+wh[1]};
                    faces.add(face(s,0,rect,number(f,"uv_rotation",0)));
                }
                double inflate=number(c,"inflate",number(bone,"inflate",0));for(int i=0;i<3;i++){a[i]-=inflate;b[i]+=inflate;}
                add(bedrockPose(pose,c),a,b,faces,light);
            }
        }
    }
    private static Matrix4d bedrockPose(Matrix4d parent,JsonObject o){
        var p=vec(o,"pivot");var r=vec(o,"rotation");p[0]*=-1;r[0]*=-1;r[1]*=-1;
        return transform(parent,p,r);
    }
}
