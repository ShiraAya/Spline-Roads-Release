package com.sora.splineroads.editor;

import com.sora.splineroads.editor.MetroPlan.Site;
import com.sora.splineroads.editor.TerrainEdits.Delta;
import com.sora.splineroads.editor.TerrainEdits.State;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.SignText;

/** One name belongs to the physical station, including all its platform groups.
 * Construction receipts stay immutable. Rename is its own reversible history step. */
final class MetroRename {
    private final Map<UUID,Site> stations;
    private final Map<UUID,List<Board>> boards=new HashMap<>();
    private final Map<UUID,Change> history=new LinkedHashMap<>();
    MetroRename(Map<UUID,Site> stations){this.stations=stations;}

    private record Board(BlockPos pos,int line,State template){
        State named(String name){
            var data=template.data().copy();
            var text=SignText.DIRECT_CODEC.parse(NbtOps.INSTANCE,data.get("front_text")).result().orElseThrow();
            var updated=text.setMessage(line,Component.literal(name));
            data.put("front_text",SignText.DIRECT_CODEC.encodeStart(NbtOps.INSTANCE,updated).result().orElseThrow());
            return new State(template.block(),data);
        }
    }
    // Never search the world for matching text. These are the exact signs
    // produced by this project, with metadata for both faces and the wax seal.
    private static List<Board> boards(MetroPage page){
        var out=new ArrayList<Board>();
        String name=page.plan().request().stops().get(0).name();
        for(var d:page.volume()){
            var state=d.after();
            if(!state.block().is(Blocks.DARK_OAK_WALL_SIGN)||state.data()==null)continue;
            var text=SignText.DIRECT_CODEC.parse(NbtOps.INSTANCE,state.data().get("front_text")).result().orElse(null);
            if(text==null)continue;
            String sub=text.getMessage(2,false).getString();
            int line=switch(sub){
                case "向东","向西","向南","向北" -> 0;
                case "IN","OUT" -> 1;
                default -> sub.endsWith(" 入口")?1:-1;
            };
            if(line>=0&&text.getMessage(line,false).getString().equals(name))out.add(new Board(d.pos(),line,state));
        }
        return List.copyOf(out);
    }
    void remember(MetroPage page,boolean undo){
        if(undo)boards.remove(page.id());else boards.put(page.id(),boards(page));
    }
    private record Change(UUID site,String before,String after,Set<UUID> groups,Set<BlockPos> signs){}
    boolean owns(UUID id){return history.containsKey(id);}
    void trim(EditHistory book){history.keySet().removeIf(id->!book.contains(id));}
    Job start(ServerPlayer player,CompoundTag t,Executor worker){
        if(!t.hasUUID("SiteId"))throw new IllegalArgumentException("请先选择已建车站");
        String raw=t.getString("Name"),name=raw.strip();
        if(name.isBlank()||raw.length()>80||raw.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("站名请填 1 至 80 个字符，不能含控制符");
        String before=t.getString("ExpectedName");
        if(name.equals(before))throw new IllegalArgumentException("站名未变化");
        return new Job(player,t.getLong("Request"),UUID.randomUUID(),
                new Change(t.getUUID("SiteId"),before,name,null,null),false,false,worker);
    }
    Job replay(ServerPlayer p,long request,UUID id,boolean undo,Executor worker){
        return new Job(p,request,id,history.get(id),true,undo,worker);
    }

    final class Job extends MetroJobs.Operation {
        final Change change;
        final boolean replay,undo;
        final String from,to;
        final List<Site> sites;
        final Set<UUID> groups=new LinkedHashSet<>();
        final Set<ChunkPos> chunks=new LinkedHashSet<>();
        final Set<BlockPos> touched=new LinkedHashSet<>();
        final CompletableFuture<Map<UUID,List<Board>>> legacy;
        CompletableFuture<Consumer<ServerLevel>> update;
        UUID transaction;
        int written,skipped;
        Job(ServerPlayer player,long request,UUID id,Change change,boolean replay,boolean undo,Executor worker){
            super(player,id,request);
            this.change=change;this.replay=replay;this.undo=undo;
            from=undo?change.after:change.before;to=undo?change.before:change.after;
            var picked=stations.get(change.site);
            if(picked==null||!stations.containsKey(picked.root()))throw new IllegalArgumentException("车站已变化，请刷新站表");
            sites=stations.values().stream().filter(s->s.root().equals(picked.root())).toList();
            var missing=new LinkedHashMap<UUID,Path>();
            for(var s:sites){
                if(!s.stop().name().equals(from))throw new IllegalArgumentException("站名已变化，请刷新站表");
                groups.add(s.id());
                chunks.add(new ChunkPos(s.stop().center()));
                if(!boards.containsKey(s.id()))missing.put(s.id(),MetroPage.path(player.serverLevel(),s.id()));
            }
            if(replay&&!groups.equals(change.groups))throw new IllegalArgumentException("站台组已变化，请先撤销相关变更");
            // Older builds may have an original history page but no sign index.
            // No surviving receipt means no authority to modify those signs.
            legacy=CompletableFuture.supplyAsync(()->{
                var found=new HashMap<UUID,List<Board>>();
                missing.forEach((key,file)->{
                    if(!Files.isRegularFile(file))return;
                    try{
                        var page=MetroPage.decode(NbtIo.readCompressed(file,net.minecraft.nbt.NbtAccounter.unlimitedHeap()));
                        if(page.id().equals(key))found.put(key,boards(page));
                    }catch(IOException e){throw new UncheckedIOException("读取车站标牌记录失败",e);}
                });
                return found;
            },worker);
        }
        private void prepare(ServerLevel world,GraphStorage store,ServerPlayer player){
            if(player==null)throw new IllegalArgumentException("玩家已离开或失去建造权限");
            if(!legacy.isDone())return;
            boards.putAll(legacy.join());
            for(var group:groups)for(var board:boards.getOrDefault(group,List.of()))chunks.add(new ChunkPos(board.pos));
            if(!loaded(world,chunks))return;
            if(!TerrainJournal.advanceCheckpoint(world)){
                if(TerrainJournal.checkpointFailed(world))throw new IllegalStateException("存档检查点未完成");
                return;
            }
            if(replay&&!store.history.pending(owner,undo).id().equals(id))
                throw new IllegalArgumentException("撤销记录已变化，请重试");
            var edits=new ArrayList<Delta>();
            for(var s:sites){
                MetroSurvey.permission(player,s.stop().center());
                for(var board:boards.getOrDefault(s.id(),List.of())){
                    if(replay&&!change.signs.contains(board.pos))continue;
                    MetroSurvey.permission(player,board.pos);
                    var current=State.raw(world,board.pos);
                    if(!current.equals(board.named(from))){skipped++;continue;}
                    edits.add(new Delta(board.pos,current,board.named(to)));
                    touched.add(board.pos);
                }
            }
            if(!edits.isEmpty()){
                try{transaction=TerrainJournal.begin(world,edits,TerrainJournal.prepare(edits,true));}
                catch(IOException ex){throw new UncheckedIOException("无法保存站牌修改记录",ex);}
                TerrainJournal.zoneInstalling(world,true);
                for(var d:edits){written++;d.after().install(world,d.pos());}
            }
            update=MetroBridge.rename(world,sites,from,to);
        }
        boolean advance(ServerLevel world,GraphStorage store){
            if(update==null){prepare(world,store,player(world));return false;}
            if(!update.isDone())return false;
            var packet=update.join();
            for(var site:sites){
                var s=site.stop();
                stations.put(site.id(),new Site(site.id(),s.surveyed(to,s.length(),s.overRoad()),
                        site.length(),site.forward(),site.root(),site.transfer()));
            }
            if(replay)store.history.move(owner,id,undo);
            else{
                history.put(id,new Change(change.site,from,to,groups,touched));
                store.history.record(owner,new EditHistory.Change(id,List.of(),List.of()));
            }
            store.setDirty();
            if(transaction!=null){
                store.lastTerrainTransaction=transaction;transaction=null;
                TerrainJournal.zoneInstalling(world,false);
                TerrainJournal.queueCheckpoint(world);
            }
            packet.accept(world);
            var player=player(world);
            if(player!=null){
                String verb=undo?"已撤销改名":replay?"已重做改名":"已改站名";
                var msg=MetroJobs.status(request,verb+" · "+to+" · 更新 "+written+" 块站牌"
                        +(skipped==0?"":" · 保留 "+skipped+" 块手改站牌"));
                msg.putBoolean("MetroRenamed",true);msg.putUUID("SiteId",change.site);
                var rows=new ListTag();for(var s:stations.values())rows.add(s.save());
                msg.put("MetroSites",rows);EditorNetwork.tell(player,msg);
            }
            return true;
        }
    }
    void save(CompoundTag root){
        var index=new ListTag();
        boards.forEach((id,list)->{
            var row=new CompoundTag();row.putUUID("Id",id);var cells=new ListTag();
            for(var b:list){
                var cell=b.template.save();
                cell.putLong("At",b.pos.asLong());cell.putInt("Line",b.line);cells.add(cell);
            }
            row.put("Signs",cells);index.add(row);
        });
        if(!index.isEmpty())root.put("MetroBoards",index);
        var steps=new ListTag();
        history.forEach((id,c)->{
            var row=new CompoundTag();row.putUUID("Id",id);row.putUUID("Site",c.site);
            row.putString("Old",c.before);row.putString("New",c.after);
            var sites=new ListTag();for(var s:c.groups)sites.add(NbtUtils.createUUID(s));
            row.put("Groups",sites);row.putLongArray("Signs",c.signs.stream().mapToLong(BlockPos::asLong).toArray());
            steps.add(row);
        });
        if(!steps.isEmpty())root.put("MetroRenames",steps);
    }
    void read(CompoundTag root){
        for(var item:root.getList("MetroBoards",Tag.TAG_COMPOUND)){
            var row=(CompoundTag)item;var list=new ArrayList<Board>();
            for(var value:row.getList("Signs",Tag.TAG_COMPOUND)){
                var t=(CompoundTag)value;list.add(new Board(BlockPos.of(t.getLong("At")),t.getInt("Line"),State.read(t)));
            }
            boards.put(row.getUUID("Id"),List.copyOf(list));
        }
        for(var item:root.getList("MetroRenames",Tag.TAG_COMPOUND)){
            var row=(CompoundTag)item;var groups=new LinkedHashSet<UUID>();var signs=new LinkedHashSet<BlockPos>();
            for(var site:row.getList("Groups",Tag.TAG_INT_ARRAY))groups.add(NbtUtils.loadUUID(site));
            for(var at:row.getLongArray("Signs"))signs.add(BlockPos.of(at));
            history.put(row.getUUID("Id"),new Change(row.getUUID("Site"),row.getString("Old"),row.getString("New"),groups,signs));
        }
    }
}
