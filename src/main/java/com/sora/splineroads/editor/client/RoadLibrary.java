package com.sora.splineroads.editor.client;

import com.mojang.logging.LogUtils;
import com.sora.splineroads.editor.GraphStorage;
import com.sora.splineroads.graph.CrossSection;
import com.sora.splineroads.graph.StandardSections;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import net.minecraft.nbt.*;
import net.fabricmc.loader.api.FabricLoader;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** One compressed cross section per version, shared by the worlds of this client instance. */
final class RoadLibrary {
    record Entry(String name,CrossSection profile,boolean custom) {
        String key(){return profile.id()+"@"+profile.version();}
        String label(){return custom?name+" v"+profile.version():name;}
    }
    enum Filter{ALL("全部"),FAVORITE("收藏"),RECENT("最近");final String label;Filter(String label){this.label=label;}}
    record Search(List<Entry> matches,Set<String> favorites){}
    private static final String CUSTOM="自定义";
    private static final String MIGRATED="ImportedProfiles";
    private static final int FORMAT=1;
    private final Map<Entry,Long> entries=new LinkedHashMap<>();
    private CompoundTag preferences=new CompoundTag();
    private String warning="";

    private static Path directory() throws IOException {
        var root=FabricLoader.getInstance().getGameDir().resolve("sr_roads");
        try{Files.createDirectory(root);}catch(FileAlreadyExistsException exists){/* check type below */}
        if(!Files.isDirectory(root,NOFOLLOW_LINKS))throw new IOException("sr_roads 须为本地目录");
        return root;
    }
    private static Path preferencesPath(){return FabricLoader.getInstance().getConfigDir().resolve("splineroads-road-library.nbt");}
    private void issue(String text,Exception error){
        warning=text;
        LogUtils.getLogger().warn("sr_roads: {}",text,error);
    }
    String warning(){return warning;}
    boolean hasCustom(){return !entries.isEmpty();}

    // Refresh on opening a catalog or explicitly reloading. Search, preview and paging use this snapshot.
    static RoadLibrary load(){
        var library=new RoadLibrary();
        try{
            if(Files.isRegularFile(preferencesPath(),NOFOLLOW_LINKS))
                library.preferences=NbtIo.readCompressed(preferencesPath(),NbtAccounter.unlimitedHeap());
        }catch(IOException|RuntimeException ex){library.issue("未能读取道路收藏记录",ex);}
        try{
            Path root=directory();
            try(var files=Files.list(root)){
                for(var p:files.filter(f->f.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".srr")).sorted().toList()){
                    if(!Files.isRegularFile(p,NOFOLLOW_LINKS))continue;
                    try(var in=new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(p,NOFOLLOW_LINKS))))){
                        var t=NbtIo.read(in,NbtAccounter.create(16L*1024*1024));
                        if(t.getInt("Format")!=FORMAT||in.read()!=-1)throw new IOException("未知道路预设格式");
                        library.entries.put(decode(t),t.getLong("Saved"));
                    }catch(IOException|RuntimeException ex){library.issue("已跳过无效预设 "+p.getFileName(),ex);}
                }
            }
            library.migrate(root);
        }catch(IOException|RuntimeException ex){library.issue("请检查 sr_roads 或旧道路库的读写权限",ex);}
        return library;
    }
    private static Entry decode(CompoundTag row){
        var profile=GraphStorage.readProfile(row);
        if(!Double.isFinite(profile.width()))throw new IllegalArgumentException("道路宽度无效");
        String name=row.getString("Name").strip();
        return new Entry(name.isEmpty()?"自定义横截面":name,profile,true);
    }
    // The old config is left intact. A committed marker prevents re-import after a player moves a file away.
    private void migrate(Path root)throws IOException{
        if(preferences.getBoolean(MIGRATED))return;
        Path path=FabricLoader.getInstance().getConfigDir().resolve("splineroads-editor-profile.nbt");
        if(!Files.isRegularFile(path,NOFOLLOW_LINKS))return;
        var old=NbtIo.readCompressed(path,NbtAccounter.unlimitedHeap());
        for(String key:List.of("Favorites","Recent"))
            if(!preferences.contains(key)&&old.contains(key))preferences.put(key,old.getList(key,Tag.TAG_STRING).copy());
        var rows=old.getList("Versions",Tag.TAG_COMPOUND);
        if(rows.isEmpty()&&old.contains("Bands"))rows.add(old.copy());
        boolean done=true;
        for(int i=0;i<rows.size();i++){
            try{
                Entry entry=decode(rows.getCompound(i));
                if(entries.containsKey(entry))continue;
                long saved=i+1L;
                entries.put(entry,saved);
                store(root,entry,saved);
            }catch(IOException|RuntimeException ex){done=false;issue("部分旧版预设未能迁移，原文件已保留",ex);}
        }
        preferences.putBoolean(MIGRATED,done);
        writePreferences();
    }

    Search search(String group,String query,Filter filter){
        var favorites=Set.copyOf(keys(preferences,"Favorites"));var recent=keys(preferences,"Recent");
        var available=new ArrayList<Entry>();
        if(group.equals(CUSTOM)){
            entries.entrySet().stream().sorted(Map.Entry.<Entry,Long>comparingByValue().reversed())
                .map(Map.Entry::getKey).forEach(available::add);
        }
        for(var p:StandardSections.ALL)if(p.group().equals(group)||group.equals(CUSTOM)&&filter!=Filter.ALL&&!p.group().equals("匝道"))
            available.add(new Entry(p.label(),p.section(),false));
        String match=query.strip().toLowerCase(Locale.ROOT);
        available.removeIf(e->(!e.name().toLowerCase(Locale.ROOT).contains(match)&&!e.profile().id().toLowerCase(Locale.ROOT).contains(match))||
            filter==Filter.FAVORITE&&!favorites.contains(e.key())||filter==Filter.RECENT&&!recent.contains(e.key()));
        if(filter==Filter.RECENT)available.sort(Comparator.comparingInt(e->recent.indexOf(e.key())));
        return new Search(List.copyOf(available),favorites);
    }
    private static ArrayList<String> keys(CompoundTag t,String key){return new ArrayList<>(t.getList(key,Tag.TAG_STRING).stream().map(Tag::getAsString).toList());}
    void remember(Entry entry,boolean toggleFavorite)throws IOException{
        String key=toggleFavorite?"Favorites":"Recent";var list=keys(preferences,key);
        boolean existed=list.remove(entry.key());if(!toggleFavorite||!existed)list.add(0,entry.key());
        var encoded=new ListTag();for(String item:list)encoded.add(StringTag.valueOf(item));preferences.put(key,encoded);
        writePreferences();
    }
    static Entry save(String name,CrossSection profile)throws IOException{
        name=name.strip();
        if(name.isEmpty()||name.codePointCount(0,name.length())>80||name.codePoints().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("预设名称须为 1–80 个可显示字符");
        int highest=0;String id=UUID.randomUUID().toString();
        for(var e:load().entries.keySet())if(name.equals(e.name())&&e.profile().version()>highest){
            id=e.profile().id();highest=e.profile().version();
        }
        var saved=new CrossSection(id,highest+1,profile.bands(),profile.dashedCenter(),profile.markings(),profile.roadClass(),
            profile.medianConversion(),profile.lighting(),profile.bridge(),profile.speedLimit(),profile.roadName());
        var result=new Entry(name,saved,true);
        store(directory(),result,System.currentTimeMillis());
        return result;
    }
    private static void store(Path folder,Entry entry,long saved)throws IOException{
        var tag=new CompoundTag();GraphStorage.writeProfile(tag,entry.profile());
        tag.putString("Name",entry.name());tag.putInt("Format",FORMAT);tag.putLong("Saved",saved);
        // A truncated/escaped filename never determines identity. Keep the full player label inside the record.
        String name=entry.name().replaceAll("[^\\p{L}\\p{N} _.-]","_");
        int end=name.offsetByCodePoints(0,Math.min(name.codePointCount(0,name.length()),48));
        String stem="Road_"+name.substring(0,end)+"_v"+entry.profile().version();
        var temp=Files.createTempFile(folder,".sr-road-",".tmp");
        try{
            NbtIo.writeCompressed(tag,temp);
            for(int suffix=0;;suffix++){
                var dest=folder.resolve(stem+(suffix==0?"":"_"+suffix)+".srr");
                try{Files.move(temp,dest);return;}
                catch(FileAlreadyExistsException occupied){/* a copied file or another preset with the same safe name */}
            }
        }finally{Files.deleteIfExists(temp);}
    }
    private void writePreferences()throws IOException{
        Path dest=preferencesPath(),temp=Files.createTempFile(dest.getParent(),"sr-profile-",".tmp");
        try{
            NbtIo.writeCompressed(preferences,temp);
            try{Files.move(temp,dest,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
            catch(AtomicMoveNotSupportedException e){Files.move(temp,dest,StandardCopyOption.REPLACE_EXISTING);}
        }finally{Files.deleteIfExists(temp);}
    }
    private RoadLibrary(){}
}
