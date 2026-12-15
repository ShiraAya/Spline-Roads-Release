package com.sora.splineroads.editor;
import com.sora.splineroads.editor.models.*;
import java.util.*;
import java.nio.file.*;
import java.util.zip.*;
import java.io.IOException;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.nbt.CompoundTag;

public final class CustomFacilityChecks {
    static void check(boolean b,String text){if(!b)throw new AssertionError(text);}
    public static void install(Path root,Path fixtures)throws IOException{
        Path folder=Files.createDirectory(root.resolve("街边灯"));for(String n:List.of("fixture.json","fixture.png"))Files.copy(fixtures.resolve("java").resolve(n),folder.resolve(n));
        for(String n:List.of("单层","外层"))try(var zip=new ZipOutputStream(Files.newOutputStream(root.resolve(n+".zip")))){
            for(String f:List.of("fixture.json","fixture.png")){
                zip.putNextEntry(new ZipEntry((n.equals("外层")?"模型/":"")+f));Files.copy(fixtures.resolve("bedrock").resolve(f),zip);zip.closeEntry();
            }
        }
        Files.copy(fixtures.resolve("灯架.bbmodel"),root.resolve("灯架.bbmodel"));
        String raw=Files.readString(fixtures.resolve("灯架.bbmodel"));
        var nativeJson=com.google.gson.JsonParser.parseString(raw).getAsJsonObject();
        var texture=nativeJson.getAsJsonArray("textures").get(0).getAsJsonObject();
        texture.remove("source");texture.addProperty("relative_path","fixture.png");
        Files.copy(fixtures.resolve("java/fixture.png"),root.resolve("fixture.png"));
        Files.writeString(root.resolve("街边灯.bbmodel"),nativeJson.toString());
        Files.writeString(root.resolve("损坏.bbmodel"),"{");
    }
    public static void catalog(){
        var c=FacilityCatalog.current();
        check(c.byId().size()==5,"expected 5 models: "+c.errors());
        check(c.errors().size()==1&&c.errors().get(0).startsWith("损坏"),"bad asset isolation");
        var nativeModel=c.byId().values().stream().filter(m->m.name.equals("灯架")).findFirst().orElseThrow();
        check(nativeModel.cubes.size()==5&&nativeModel.cubes.stream().filter(FacilityModel.Cube::light).count()==1,"selective emission");
        var corner=nativeModel.cubes.stream().filter(FacilityModel.Cube::light).findFirst().orElseThrow().corners().get(7);
        // Authored top corner (14,22,2) rotates +30° about the lamp pivot (6,16,0).
        check(Math.abs(corner.x-(6+8*Math.cos(Math.PI/6)-3)/16)<1e-7&&Math.abs(corner.y-(16+4+6*Math.cos(Math.PI/6))/16)<1e-7,"rotated bone pivot");
        for(var model:c.byId().values()){
            check(model.cubes.size()==5,"cube count");
            if(model.source.equals("ZIP"))check(model.cubes.stream().anyMatch(cube->cube.corners().get(7).distanceTo(corner)<1e-7),"Bedrock rotated corner differs");
        }
    }
    public static void collision(ServerPlayer p,UUID id){
        var item=StreetDecorStore.server(p.serverLevel()).get(id);
        for(double[] probe:new double[][]{{0,.05,0,1},{-.5,.6,0,1},{0,.6,0,0},{.5,.6,0,1}}){
            var local=new Vec3(probe[0],probe[1],probe[2]).yRot((float)Math.toRadians(-item.rotation*15));
            var pos=local.add(item.foot.x(),item.foot.y(),item.foot.z());var box=AABB.ofSize(pos,.025,.025,.025);
            var hits=StreetDecorStore.contacts(List.of(),p.serverLevel(),box);
            check(hits.iterator().hasNext()==(probe[3]==1),"contact mismatch "+Arrays.toString(probe));
            var d=new Vec3(0,0,1).yRot((float)Math.toRadians(-item.rotation*15));
            check(Double.isFinite(item.hit(pos.subtract(d),pos.add(d)))==(probe[3]==1),"picking disagrees with contacts");
        }
        var encoded=StreetDecorStore.encode(item);
        check(encoded.getString("Model").equals(item.modelId)&&!encoded.contains("Textures"),"saved model identity");
        var missing=encoded.copy();missing.putString("Model","0".repeat(64));
        var place=StreetDecorStore.decode(missing);check(place.model==null&&Double.isFinite(place.hit(new Vec3(place.foot.x(),place.foot.y()+.2,place.foot.z()-1),new Vec3(place.foot.x(),place.foot.y()+.2,place.foot.z()+1))),"missing asset must remain selectable");
        var msg=EditorNetwork.message("streetDecor");msg.putString("Kind","CUSTOM");msg.putString("Model","0".repeat(64));msg.put("Foot",GraphStorage.point(item.foot));msg.putInt("Rotation",0);
        try{StreetDecorStore.command(p,msg,new CompoundTag());throw new AssertionError("unknown model accepted");}
        catch(IllegalArgumentException expected){check(expected.getMessage().contains("缺少"),"wrong missing-model rejection");}
    }
}
