package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.GraphStorage;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.*;
import net.minecraft.client.gui.components.*;
import net.minecraft.core.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class TerrainReviewSmoke {
    private static EditorScreen editor;
    private static int phase,ticks,buildPolls;
    private static BlockPos start;
    private static CompletableFuture<Boolean> verified;
    private static void next(){phase++;ticks=0;}
    private static Button button(String title){
        return editor.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b->b.active && b.getMessage().getString().equals(title)).findFirst().orElseThrow(()->new IllegalStateException("Missing "+title));
    }
    private static boolean present(String title){
        return editor.children().stream().anyMatch(w->w instanceof Button b && b.active && b.getMessage().getString().equals(title));
    }
    private static void click(String title){
        var b=button(title);double scale=editor.height/506d;
        editor.mouseClicked((b.getX()+b.getWidth()/2d)*scale,(b.getY()+b.getHeight()/2d)*scale,0);
    }
    private static void preview(int length){
        click("端点坐标");
        var fields=editor.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).toList();
        fields.get(0).setValue(start.toShortString());
        fields.get(1).setValue(start.east(length).toShortString());
        click("预览");
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event)throws Exception{
        if(!Boolean.getBoolean("sr.terrainReviewSmoke") || event.phase!=TickEvent.Phase.END || phase<0)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;
        if(++ticks>900)throw new IllegalStateException("Terrain feedback timed out in stage "+phase+" / "+(editor==null?"":editor.message()));
        if(phase==0 && mc.screen!=null && mc.getOverlay()==null && ticks>30){
            String world="SR-TerrainReview-"+UUID.randomUUID();
            var cfg=new LevelSettings(world,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
            next();mc.createWorldOpenFlows().createFreshLevel(world,cfg,new WorldOptions(22,false,false),
                    r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());return;
        }
        var server=mc.getSingleplayerServer();
        if(phase==1 && mc.player!=null && mc.screen==null && mc.player.onGround()){
            start=mc.player.blockPosition().south(8);
            verified=server.submit(()->{
                for(int i=1;i<=10;i++)server.overworld().setBlockAndUpdate(start.east(i).above(),Blocks.STONE.defaultBlockState());
                return true;
            });next();
        }else if(phase==2 && verified.isDone()){
            verified.join();editor=new EditorScreen(mc);mc.setScreen(editor);click("直线");preview(13);next();
        }else if(phase==3 && editor.prepared()){
            button("建造");preview(16);next();
        }else if(phase==4 && ticks>8 && editor.prepared()){
            Screenshot.grab(mc.gameDirectory,"round14-preview.png",mc.getMainRenderTarget(),m->{});
            click("建造");click("下一页");next();
        }else if(phase==5 && ticks>10){
            button("上一页");Screenshot.grab(mc.gameDirectory,"round14-build-review.png",mc.getMainRenderTarget(),m->{});
            click("返回预览");button("端点坐标");
            click("建造");editor.keyPressed(GLFW.GLFW_KEY_ESCAPE,0,0);
            verified=server.submit(()->GraphStorage.in(server.overworld()).graph.edges().isEmpty() &&
                    server.overworld().getBlockState(start.east(1).above()).is(Blocks.STONE));
            next();
        }else if(phase==6 && verified.isDone()){
            if(!verified.join())throw new IllegalStateException("Preview changed the world");
            click("建造");click("确认建造");next();
        }else if(phase==7 && ticks>12){
            verified=server.submit(()->{
                var graph=GraphStorage.in(server.overworld()).graph;
                return graph.edges().size()==1 && graph.segment(graph.edges().iterator().next().id()).end().position().x()==start.getX()+16 &&
                        server.overworld().getBlockState(start.east(1).above()).isAir();
            });next();
        }else if(phase==8 && verified.isDone()){
            if(!verified.join())throw new IllegalStateException("Edited endpoint or confirmed terrain change missing");
            System.out.println("TERRAIN REVIEW PASS: edited 13 to 16, paged, dismissed with mouse and Escape, world unchanged until confirm.");
            editor.onClose();start=start.south(40);
            verified=server.submit(()->{
                for(int i=1;i<=10;i++)server.overworld().setBlockAndUpdate(start.east(i).above(),Blocks.STONE.defaultBlockState());
                return true;
            });next();
        }else if(phase==9 && verified.isDone()){
            verified.join();editor=new EditorScreen(mc);mc.setScreen(editor);preview(384);click("端点坐标");
            var fields=editor.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).toList();
            fields.get(1).setValue(start.east(383).toShortString());next();
        }else if(phase==10 && editor.message().contains("后台规划")){
            var fields=editor.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).toList();
            if(!fields.get(1).getValue().equals(start.east(383).toShortString()))throw new IllegalStateException("Background preview erased endpoint input");
            click("返回");button("端点坐标");click("建造");next();
        }else if(phase==11 && present("返回预览")){
            click("返回预览");preview(320);next();
        }else if(phase==12 && editor.message().contains("后台规划")){
            verified=server.submit(()->{
                var store=GraphStorage.in(server.overworld());
                return store.graph.edges().size()==1 && server.overworld().getBlockState(start.east(1).above()).is(Blocks.STONE)
                        && store.save(new CompoundTag()).getList("Jobs",Tag.TAG_COMPOUND).size()==1;
            });next();
        }else if(phase==13 && verified.isDone()){
            if(!verified.join())throw new IllegalStateException("Superseded background preview survived or changed the world");
            click("建造");next();
        }else if(phase==14 && present("下一页")){
            click("下一页");next();
        }else if(phase==15 && present("上一页") && ticks>9){
            Screenshot.grab(mc.gameDirectory,"round14-queued-review.png",mc.getMainRenderTarget(),m->{});
            click("确认建造");next();
        }else if(phase==16 && ticks%10==0 && verified.isDone()){
            verified=server.submit(()->{
                var graph=GraphStorage.in(server.overworld()).graph;
                return graph.edges().stream().anyMatch(e->graph.segment(e.id()).end().position().x()==start.getX()+320)
                        && server.overworld().getBlockState(start.east(1).above()).isAir();
            });
            next();
        }else if(phase==17 && verified.isDone()){
            if(!verified.join()){if(++buildPolls>90)throw new IllegalStateException("Timed out waiting for the queued build");phase=16;return;}
            System.out.println("QUEUED TERRAIN REVIEW PASS: 384 to 320, old draft removed, paged the new draft, committed after confirmation.");
            editor.onClose();phase=-1;mc.stop();
        }
    }
}
