package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.GraphStorage;
import com.sora.splineroads.graph.CrossSection;
import com.sora.splineroads.graph.StandardSections;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import net.minecraft.nbt.*;
import net.neoforged.fml.loading.FMLPaths;

final class RoadLibrary {
    record Entry(String name,CrossSection profile){
        String key(){return profile.id()+"@"+profile.version();}
    }
    enum Filter{ALL("全部"),FAVORITE("收藏"),RECENT("最近");final String label;Filter(String label){this.label=label;}}
    record Search(List<Entry> matches,Set<String> favorites){}
    static Search search(String group,String query,Filter filter)throws IOException{
        var preferences=data();var favorites=List.copyOf(keys(preferences,"Favorites"));var recent=keys(preferences,"Recent");
        var available=new ArrayList<Entry>(list(group));
        if(group.equals("自定义")&&filter!=Filter.ALL){
            for(String kind:List.of("普通","高速"))available.addAll(list(kind));
        }
        String match=query.strip().toLowerCase(Locale.ROOT);
        available.removeIf(e->(!e.name().toLowerCase(Locale.ROOT).contains(match)&&!e.profile().id().toLowerCase(Locale.ROOT).contains(match))||
            filter==Filter.FAVORITE&&!favorites.contains(e.key())||filter==Filter.RECENT&&!recent.contains(e.key()));
        if(filter==Filter.RECENT)available.sort(Comparator.comparingInt(e->recent.indexOf(e.key())));
        return new Search(List.copyOf(available),Set.copyOf(favorites));
    }
    private static ArrayList<String> keys(CompoundTag t,String key){return new ArrayList<>(t.getList(key,Tag.TAG_STRING).stream().map(Tag::getAsString).toList());}
    static void remember(Entry entry,boolean toggleFavorite)throws IOException{
        var t=data();String key=toggleFavorite?"Favorites":"Recent";var entries=keys(t,key);
        boolean existed=entries.remove(entry.key());if(!toggleFavorite||!existed)entries.add(0,entry.key());
        var encoded=new ListTag();for(String item:entries)encoded.add(StringTag.valueOf(item));t.put(key,encoded);write(t);
    }
    static List<Entry> list(String category)throws IOException{
        if(!category.equals("自定义"))return StandardSections.ALL.stream().filter(p->p.group().equals(category)).map(p->new Entry(p.label(),p.section())).toList();
        var result=new ArrayList<Entry>();var data=data();
        for(var entry:data.getList("Versions",Tag.TAG_COMPOUND)){
            var t=(CompoundTag)entry;var profile=GraphStorage.readProfile(t);
            if(profile.roadClass()==CrossSection.RoadClass.ORDINARY||profile.roadClass()==CrossSection.RoadClass.HIGHWAY)result.add(new Entry(t.getString("Name"),profile));
        }
        Collections.reverse(result);return result;
    }
    static CrossSection.Band band(String id,CrossSection.Kind kind,CrossSection.Flow flow,double width){return StandardSections.band(id,kind,flow,width);}
    private static Path path(){return FMLPaths.CONFIGDIR.get().resolve("splineroads-editor-profile.nbt");}
    private static CompoundTag data() throws IOException{
        if(!Files.isRegularFile(path()))return new CompoundTag();
        var saved=NbtIo.readCompressed(path(),net.minecraft.nbt.NbtAccounter.unlimitedHeap());
        if(saved.contains("Bands")&&!saved.contains("Versions")){
            var legacy=saved.copy();legacy.putString("Name","自定义横截面");
            var list=new ListTag();list.add(legacy);saved=new CompoundTag();saved.put("Versions",list);
        }
        return saved;
    }
    static Entry save(String name,CrossSection profile)throws IOException{
        name=name.strip();
        if(name.isEmpty()||name.codePointCount(0,name.length())>80||name.codePoints().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("预设名称须为 1–80 个可显示字符");
        var tag=data();var versions=tag.getList("Versions",Tag.TAG_COMPOUND);int version=1;String id=UUID.randomUUID().toString();
        for(var entry:versions){
            var t=(CompoundTag)entry;if(name.equals(t.getString("Name"))){id=t.getString("Profile");version=Math.max(version,t.getInt("ProfileVersion")+1);}
        }
        var result=new CrossSection(id,version,profile.bands(),profile.dashedCenter(),profile.markings(),profile.roadClass(),profile.medianConversion(),profile.lighting(),profile.bridge(),profile.speedLimit());var record=new CompoundTag();GraphStorage.writeProfile(record,result);
        record.putString("Name",name);versions.add(record);tag.put("Versions",versions);
        write(tag);return new Entry(name,result);
    }
    private static void write(CompoundTag tag)throws IOException{
        Path dest=path(),temp=Files.createTempFile(dest.getParent(),"sr-profile-",".tmp");
        try{
            NbtIo.writeCompressed(tag,temp);
            try{Files.move(temp,dest,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
            catch(AtomicMoveNotSupportedException e){Files.move(temp,dest,StandardCopyOption.REPLACE_EXISTING);}
        }finally{Files.deleteIfExists(temp);}
    }
    private RoadLibrary(){}
}
