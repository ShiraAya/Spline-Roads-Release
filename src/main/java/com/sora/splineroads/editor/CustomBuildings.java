package com.sora.splineroads.editor;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;

/** One catalog per game instance, or per dedicated server. No server-side paths
 * or building data are accepted from clients. Old world books are read only. */
@net.neoforged.fml.common.EventBusSubscriber(modid="splineroads")
public final class CustomBuildings {
    private static final int MAX_CELLS=262144;
    private static final int MAX_SYNC=24*1024*1024;
    private static final Map<Integer,Template> loaded=new ConcurrentHashMap<>();
    private static volatile Map<Integer,Template> client=Map.of();
    private static volatile List<Entry> catalog=List.of();
    private static volatile LocalCatalog local;
    private static Catalog shared;
    private static UUID clientVersion;
    private static final Map<UUID,Selection> active=new LinkedHashMap<>();
    private static final TicketType<UUID> CAPTURE=TicketType.create("splineroads_capture",UUID::compareTo);
    private static boolean canWrite;
    private static final PreviewTransfer incoming=new PreviewTransfer();
    private CustomBuildings(){}
    public record Entry(int variant,StreetZone.Use use,String name,int width,int depth,int height){}
    private record Template(Entry entry,List<BlockState> palette,byte[] cells){}
    private record LocalCatalog(UUID revision,List<Template> templates){}

    public static List<Entry> entries(){return catalog;}
    public static Entry get(int id){return template(id).entry;}
    public static boolean writable(){return canWrite;}
    private static Template template(int id){
        var t=loaded.get(id);
        if(t==null)t=client.get(id);
        if(t==null)throw new IllegalArgumentException("未载入自定义建筑，请重新打开建筑预设");
        return t;
    }
    static void stop(){
        for(var s:active.values())s.release();
        active.clear();shared=null;loaded.clear();local=null;
    }
    public static void clearClient(){
        client=Map.of();catalog=List.of();clientVersion=null;canWrite=false;incoming.reset();
    }
    public static void requestCatalog(CompoundTag msg){
        if(clientVersion!=null)msg.putUUID("Known",clientVersion);
    }
    public static CompoundTag complete(CompoundTag packet){
        return packet.contains("PreviewPart")?incoming.receive(packet):packet;
    }
    public static void receive(CompoundTag response){
        canWrite=response.getBoolean("CanStore");
        if(!response.contains("Catalog"))return;
        var view=new LinkedHashMap<Integer,Template>();
        if(response.getBoolean("LocalCatalog")){
            var snapshot=local;
            if(snapshot==null||!snapshot.revision.equals(response.getUUID("Version")))
                throw new IllegalArgumentException("本地预设已更新，请重新打开建筑预设");
            for(var t:snapshot.templates)view.put(t.entry.variant,t);
        }else{
            for(var row:response.getList("Catalog",Tag.TAG_COMPOUND)){
                var t=decode((CompoundTag)row);
                if(view.putIfAbsent(t.entry.variant,t)!=null)throw new IllegalArgumentException("建筑预设编号重复");
            }
        }
        client=Map.copyOf(view);catalog=view.values().stream().map(Template::entry).toList();
        clientVersion=response.getUUID("Version");
    }

    static void dimensions(int w,int d,int h){
        if(w<1||d<1||h<1||w>96||d>96||h>255||(long)w*d*h>MAX_CELLS)
            throw new IllegalArgumentException("选区宽深最多 96，高最多 255，体积最多 262144 格");
    }
    private static String name(String raw){
        String clean=raw.strip();
        if(clean.isEmpty()||clean.length()>18||clean.chars().anyMatch(c->Character.isISOControl(c)||Character.getType(c)==16||c==167))
            throw new IllegalArgumentException("请输入 1–18 字的建筑名称");
        return clean;
    }
    private static StreetZone.Use category(String label){
        for(var u:StreetZone.Use.values())if(u!=StreetZone.Use.FARM&&u.name().equals(label))return u;
        throw new IllegalArgumentException("请选择住宅、商业、工业或办公用地");
    }
    // Only block states are portable. No block entities, commands, portals or
    // moving piston internals. Do not depend on a material or namespace list.
    private static boolean permitted(BlockState s){
        return !s.hasBlockEntity()&&!s.is(Blocks.BEDROCK)&&!s.is(Blocks.NETHER_PORTAL)
            &&!s.is(Blocks.MOVING_PISTON)&&!s.is(Blocks.PISTON_HEAD)
            &&!s.is(Blocks.END_PORTAL)&&!s.is(Blocks.END_GATEWAY)
            &&BuiltInRegistries.BLOCK.getKey(s.getBlock())!=null;
    }
    private static Rotation to(Direction from,Direction dest){
        if(from==dest)return Rotation.NONE;
        if(from.getClockWise()==dest)return Rotation.CLOCKWISE_90;
        return from.getOpposite()==dest?Rotation.CLOCKWISE_180:Rotation.COUNTERCLOCKWISE_90;
    }
    private static boolean owner(ServerPlayer p){
        var server=p.serverLevel().getServer();
        return !server.isDedicatedServer()&&server.isSingleplayerOwner(p.getGameProfile())
                &&p.connection!=null&&p.connection.getConnection().isMemoryConnection();
    }
    private static boolean writer(ServerPlayer p){
        return owner(p)||p.serverLevel().getServer().isDedicatedServer()&&p.hasPermissions(2);
    }
    private static void validate(ServerPlayer p){
        if(!p.isCreative()||!p.mayBuild()||p.isSpectator())throw new IllegalArgumentException("需要创造模式建造权限");
    }

    /** Inclusive, directional selection. Tickets are issued at most once per
     * tick and retained until the last layer. Never force synchronous loading. */
    private static final class Selection {
        final ServerLevel level;
        final ServerPlayer player;
        final Direction front;
        final Entry entry;
        final BlockPos first;
        final LinkedHashMap<BlockState,Integer> states=new LinkedHashMap<>();
        final Set<ChunkPos> tickets=new HashSet<>();
        final byte[] bytes;
        final CompoundTag response;
        int cursor,waiting;
        Selection(ServerPlayer p,CompoundTag input,CompoundTag reply){
            player=p;level=p.serverLevel();
            if(!input.getString("World").equals(level.dimension().location().toString()))
                throw new IllegalArgumentException("维度已变更，请重新选择");
            front=Direction.byName(input.getString("Front"));
            if(front==null||!front.getAxis().isHorizontal())throw new IllegalArgumentException("请选择正门朝向");
            int[] a=input.getIntArray("A"),b=input.getIntArray("B");
            for(var v:List.of(a,b)){
                if(v.length!=3)throw new IllegalArgumentException("请填写两个对角坐标");
                var pos=new BlockPos(v[0],v[1],v[2]);
                if(level.isOutsideBuildHeight(pos))throw new IllegalArgumentException("选区超出当前维度建造高度 · "+pos.toShortString());
                if(!level.getWorldBorder().isWithinBounds(pos)||!level.isInWorldBounds(pos))
                    throw new IllegalArgumentException("选区超出世界边界 · "+pos.toShortString());
            }
            int dx=Math.abs(a[0]-b[0])+1,dz=Math.abs(a[2]-b[2])+1;
            int w=front.getStepX()==0?dx:dz,d=front.getStepX()==0?dz:dx,h=Math.abs(a[1]-b[1])+1;
            dimensions(w,d,h);
            entry=new Entry(freshId(),category(input.getString("Use")),name(input.getString("Name")),w,d,h);
            int x=front==Direction.EAST||front==Direction.SOUTH?Math.max(a[0],b[0]):Math.min(a[0],b[0]);
            int z=front==Direction.SOUTH||front==Direction.WEST?Math.max(a[2],b[2]):Math.min(a[2],b[2]);
            first=new BlockPos(x,Math.min(a[1],b[1]),z);
            bytes=new byte[w*d*h];states.put(Blocks.AIR.defaultBlockState(),0);
            response=reply.copy();
        }
        void release(){
            for(var c:tickets)level.getChunkSource().removeRegionTicket(CAPTURE,c,0,player.getUUID());
            tickets.clear();
        }
        boolean advance()throws IOException{
            validate(player);
            if(!writer(player)||player.serverLevel()!=level)throw new IllegalArgumentException("已离开原维度或录入权限发生改变");
            long start=System.nanoTime();
            int end=Math.min(bytes.length,cursor+2048);
            int layer=entry.width*entry.depth;
            while(cursor<end){
                int u=cursor%entry.width,v=(cursor/entry.width)%entry.depth;
                var at=first.relative(front.getClockWise(),u).relative(front.getOpposite(),v).above(cursor/layer);
                var chunk=new ChunkPos(at);
                if(tickets.add(chunk))level.getChunkSource().addRegionTicket(CAPTURE,chunk,0,player.getUUID());
                if(!level.hasChunkAt(at)){
                    if(++waiting>1200)throw new IllegalArgumentException("等待选区区块超时 · "+at.toShortString());
                    return false;
                }
                waiting=0;
                if(!level.mayInteract(player,at)||!level.getWorldBorder().isWithinBounds(at))
                    throw new IllegalArgumentException("无法访问选区 · "+at.toShortString());
                var raw=level.getBlockState(at);
                var state=raw.isAir()?Blocks.AIR.defaultBlockState():raw;
                if(!states.containsKey(state)&&!permitted(state))
                    throw new IllegalArgumentException("无法复制特殊方块 "+BuiltInRegistries.BLOCK.getKey(state.getBlock())+" · "+at.toShortString());
                int slot=states.computeIfAbsent(state,k->states.size());
                if(slot>255)throw new IllegalArgumentException("SRB1 最多保存 255 种非空气状态");
                bytes[cursor++]=(byte)slot;
                if((cursor&127)==0&&System.nanoTime()-start>1_500_000L)break;
            }
            if(cursor<bytes.length)return false;
            if(states.size()==1)throw new IllegalArgumentException("选区内只有空气");
            var turn=to(front,Direction.NORTH);
            var t=new Template(entry,states.keySet().stream().map(s->s.rotate(turn)).toList(),bytes);
            shared.saveNew(t);var book=book(player);
            response.putInt("Added",entry.variant);
            response.putString("Text","已录入 "+entry.name+" · sr_buildings");
            reply(player,book,response);
            return true;
        }
    }

    @SubscribeEvent public static void captureTick(net.neoforged.neoforge.event.tick.ServerTickEvent.Post event){
        if(active.isEmpty())return;
        for(var it=active.values().iterator();it.hasNext();){
            var s=it.next();
            boolean live=s.level.getServer().getPlayerList().getPlayer(s.player.getUUID())==s.player;
            try{
                if(live&&!s.advance())continue;
            }catch(Exception ex){
                s.response.putBoolean("Error",true);
                s.response.putString("Text",ex instanceof IllegalArgumentException?ex.getMessage():"录入失败，请检查 sr_buildings 的写入权限");
            }
            it.remove();s.release();
            if(live)EditorNetwork.tell(s.player,s.response);
        }
    }

   public static Map<BlockPos, BlockState> blocks(StreetZone.Lot lot) {
      CustomBuildings.Template t = template(lot.variant());
      CustomBuildings.Entry e = t.entry;
      if (lot.width() == e.width && lot.depth() == e.depth && lot.use() == e.use && lot.angle() == 0 && lot.facing().getAxis().isHorizontal()) {
         LinkedHashMap<BlockPos, BlockState> result = new LinkedHashMap<>();
         Rotation rotation = to(Direction.NORTH, lot.facing());
         List<BlockState> palette = rotation == Rotation.NONE ? t.palette : t.palette.stream().map(s -> s.rotate(rotation)).toList();
         int i = 0;

         for (int h = 0; h < e.height; h++) {
            for (int v = 0; v < e.depth; v++) {
               for (int u = 0; u < e.width; u++) {
                  int index = Byte.toUnsignedInt(t.cells[i++]);
                  if (index != 0) {
                     result.put(lot.pos(u, h - 1, v), palette.get(index));
                  }
               }
            }
         }

         return result;
      } else {
         throw new IllegalArgumentException("自定义建筑尺寸或朝向已变化，请重新预览");
      }
   }

   private static CompoundTag encode(CustomBuildings.Template t) {
      CompoundTag data = new CompoundTag();
      CustomBuildings.Entry e = t.entry;
      data.putInt("Format", 1);
      data.putInt("Id", e.variant);
      data.putString("Name", e.name);
      data.putString("Use", e.use.name());
      data.putInt("Width", e.width);
      data.putInt("Depth", e.depth);
      data.putInt("Height", e.height);
      ListTag palette = new ListTag();

      for (BlockState state : t.palette) {
         palette.add(NbtUtils.writeBlockState(state));
      }

      data.put("Palette", palette);
      data.putByteArray("Cells", (byte[])t.cells.clone());
      return data;
   }

   private static CustomBuildings.Template decode(CompoundTag data) {
      int id = data.getInt("Id");
      int w = data.getInt("Width");
      int d = data.getInt("Depth");
      int h = data.getInt("Height");
      dimensions(w, d, h);
      if (data.getInt("Format") == 1 && id < -1) {
         ArrayList<BlockState> palette = new ArrayList<>();

         for (Tag tag : data.getList("Palette", 10)) {
            if (palette.size() >= 256) {
               throw new IllegalArgumentException("模板色板过大");
            }

            CompoundTag value = (CompoundTag)tag;
            BlockState state = NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), value);
            if (!permitted(state) || !value.equals(NbtUtils.writeBlockState(state))) {
               throw new IllegalArgumentException("缺失或不支持的方块 · " + value.getString("Name"));
            }

            palette.add(state);
         }

         CustomBuildings.Template t = new CustomBuildings.Template(
            new CustomBuildings.Entry(id, category(data.getString("Use")), name(data.getString("Name")), w, d, h),
            List.copyOf(palette),
            (byte[])data.getByteArray("Cells").clone()
         );
         check(t);
         return t;
      } else {
         throw new IllegalArgumentException("未知模板版本或编号");
      }
   }


    private static void check(Template t){
        var e=t.entry;
        if(t.cells.length!=e.width*e.depth*e.height||t.palette.isEmpty()||!t.palette.get(0).isAir())
            throw new IllegalArgumentException("模板数据不完整");
        boolean nonempty=false;
        for(byte b:t.cells){
            int i=Byte.toUnsignedInt(b);
            if(i>=t.palette.size())throw new IllegalArgumentException("模板色板无效");
            if(!t.palette.get(i).isAir())nonempty=true;
        }
        if(!nonempty)throw new IllegalArgumentException("模板中只有空气");
    }
    private static int freshId(){
        int id;
        do{id=ThreadLocalRandom.current().nextInt(Integer.MIN_VALUE,-1);}while(loaded.containsKey(id));
        return id;
    }

    /** Compatibility reader for Beta.2/3 saves. Never rewrites the old book.
     * Remote players' private world entries stay private. */
    private static final class Legacy extends SavedData {
        final ListTag rows;
        Catalog view;
        UUID version;
        final Set<Integer> conflicting=new HashSet<>();
        Legacy(){rows=new ListTag();}
        Legacy(CompoundTag tag){rows=tag.getList("Entries",Tag.TAG_COMPOUND);}
        @Override public CompoundTag save(CompoundTag data, net.minecraft.core.HolderLookup.Provider registries){data.put("Entries",rows.copy());return data;}
    }
    private static Legacy legacy(ServerPlayer p){
        return p.serverLevel().getServer().overworld().getDataStorage().computeIfAbsent(
            new SavedData.Factory<>(Legacy::new,(data, registries) -> new Legacy(data)),"splineroads_buildings_"+p.getUUID());
    }
    private static final class Catalog {
        final LinkedHashMap<Integer,CompoundTag> rows=new LinkedHashMap<>();
        int skipped,collisions;
        long total;
        UUID version=UUID.randomUUID();
        boolean diskError;
        void readDisk(){
            try{
                var root=BuildingFiles.directory();
                readFolder(root,false);
                for(Path folder:BuildingFiles.files(root,true))readFolder(folder,true);
            }catch(IOException|RuntimeException problem){diskError=true;}
        }
        void readFolder(Path folder,boolean old){
            try{
                for(var file:BuildingFiles.files(folder,false)){
                    try{merge(BuildingFiles.read(file),old);}
                    catch(RuntimeException|IOException error){skipped++;}
                }
            }catch(IOException|RuntimeException error){diskError=true;}
        }
        void checkSpace(CompoundTag row){
            if(total+row.sizeInBytes()>MAX_SYNC||rows.size()>=256)
                throw new IllegalArgumentException("预设库已满，请移出不用的 .srb 后重新进入");
        }
        void register(CompoundTag row,Template t){
            int id=t.entry.variant;
            if(!rows.containsKey(id)){
                checkSpace(row);
                loaded.putIfAbsent(id,t);
                total+=row.sizeInBytes();rows.put(id,row);
                version=UUID.randomUUID();
            }
        }
        void saveNew(Template t)throws IOException{
            var data=encode(t);
            checkSpace(data);
            if(loaded.containsKey(t.entry.variant))throw new IllegalArgumentException("编号冲突，请重试录入");
            BuildingFiles.store(BuildingFiles.directory(),data);
            register(data,t);
        }
        // A collision must keep *both* designs. Derive the same alternative ID
        // on subsequent loads, never overwrite a previously installed file.
        int merge(CompoundTag source,boolean promote){
            var row=source.copy();
            var t=decode(row);
            int original=t.entry.variant;
            int id=original;
            for(int attempt=0;;attempt++){
                var existing=loaded.get(id);
                if(existing==null||row.equals(encode(existing)))break;
                if(attempt==0){collisions++;id=source.hashCode()|Integer.MIN_VALUE;}
                else id=id==Integer.MIN_VALUE?-2:id-1;
                if(id==-1)id=-2;
                if(attempt>loaded.size()+1)throw new IllegalArgumentException("无法分配模板编号");
                row.putInt("Id",id);
            }
            if(rows.containsKey(id))return id;
            if(id!=original)t=decode(row);
            register(row,t);
            if(promote){
                try{BuildingFiles.store(BuildingFiles.directory(),row);}
                catch(IOException|RuntimeException error){diskError=true;}
            }
            return id;
        }
        void restore(Legacy archive){
            for(var raw:archive.rows){
                var row=(CompoundTag)raw;
                try{
                    int actual=merge(row,this==shared);
                    if(actual!=row.getInt("Id"))archive.conflicting.add(row.getInt("Id"));
                }catch(RuntimeException ex){skipped++;archive.conflicting.add(row.getInt("Id"));}
            }
        }
    }

    private static Catalog book(ServerPlayer p){
        boolean host=owner(p),dedicated=p.serverLevel().getServer().isDedicatedServer();
        var old=legacy(p);
        if((host||dedicated)&&shared==null){
            shared=new Catalog();
            shared.readDisk();
        }
        if(host){
            if(old.view==null){shared.restore(old);old.view=shared;}
            return shared;
        }
        // A LAN guest never receives the host's local library.
        if(dedicated&&old.rows.isEmpty())return shared;
        if(old.view==null||dedicated&&!shared.version.equals(old.version)){
            var view=new Catalog();
            if(dedicated){
                view.rows.putAll(shared.rows);view.total=shared.total;
                view.skipped=shared.skipped;view.diskError=shared.diskError;
                view.collisions=shared.collisions;old.version=shared.version;
            }
            view.restore(old);
            old.view=view;
        }
        return old.view;
    }

    static void ensureLoaded(ServerPlayer player,int id){
        if(!book(player).rows.containsKey(id)||legacy(player).conflicting.contains(id))
            throw new IllegalArgumentException("原自建预设不可用或旧编号冲突，请检查 sr_buildings");
    }
    public static List<Entry> forPlayer(ServerPlayer player){
        return book(player).rows.keySet().stream().map(CustomBuildings::get).toList();
    }
    private static void reply(ServerPlayer p,Catalog view,CompoundTag response){
        response.putBoolean("CanStore",writer(p));
        response.putUUID("Version",view.version);
        var catalog=new ListTag();
        if(owner(p)){
            local=new LocalCatalog(view.version,view.rows.keySet().stream().map(CustomBuildings::template).toList());
            response.putBoolean("LocalCatalog",true);
        }else catalog.addAll(view.rows.values());
        response.put("Catalog",catalog);
        if(view.skipped>0||view.diskError||view.collisions>0){
            String message=response.getString("Text");
            if(view.skipped>0)message+=" · "+view.skipped+" 款无效或超限已跳过";
            if(view.collisions>0)message+=" · 编号冲突已分配新编号";
            if(view.diskError)message+=" · 无法同步 sr_buildings，请检查目录权限";
            response.putString("Text",message);
        }
    }
    static void command(ServerPlayer player,CompoundTag input,CompoundTag response){
        validate(player);
        var view=book(player);
        if(input.getString("Action").equals("customSave")){
            if(!writer(player))throw new IllegalArgumentException("写入共享建筑库需要房主或服务器管理员权限");
            if(active.containsKey(player.getUUID()))throw new IllegalArgumentException("正在录入上一份预设");
            active.put(player.getUUID(),new Selection(player,input,response));
            response.putBoolean("CustomPending",true);
        }else{
            response.putBoolean("CanStore",writer(player));
            if(!input.hasUUID("Known")||!input.getUUID("Known").equals(view.version))reply(player,view,response);
        }
    }
}

