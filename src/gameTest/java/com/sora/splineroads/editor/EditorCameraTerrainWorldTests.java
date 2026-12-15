package com.sora.splineroads.editor;

import com.mojang.authlib.GameProfile;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.*;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.*;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.*;

/** Inspect the actual vanilla terrain packet sent to a distant editor camera,
 * including its decoded block contents after excavation and restoration. */
@GameTestHolder("sr_free_ramp") @PrefixGameTestTemplate(false)
public final class EditorCameraTerrainWorldTests {
    private static final class CameraClient extends Connection {
        final List<ClientboundLevelChunkWithLightPacket> chunks=new ArrayList<>();
        CameraClient(){super(PacketFlow.SERVERBOUND);}
        @Override public void send(Packet<?> packet){if(packet instanceof ClientboundLevelChunkWithLightPacket full)chunks.add(full);}
        // The vanilla player listener uses this overload; Forge custom payloads
        // used by other protocol fixtures take the single-argument entry point.
        @Override public void send(Packet<?> packet,PacketSendListener listener){send(packet);}
    }
    @GameTest(template="flat_plot",batch="editor_camera_terrain",timeoutTicks=600)
    public static void remoteCameraReceivesExcavationAndUndoWithoutClosingEditor(GameTestHelper h){
        var scenario=new CameraScenario(h);scenario.begin();
    }
    private static final class CameraScenario {
        final GameTestHelper h;final ServerLevel level;final BlockPos sample;final ChunkPos center;
        final ServerPlayer player;final ServerGamePacketListenerImpl prior;final CameraClient client=new CameraClient();
        int phase,ticks;long changedAt;boolean finished;
        CameraScenario(GameTestHelper h){
            this.h=h;level=h.getLevel();var origin=h.absolutePos(BlockPos.ZERO).offset(15400,0,15600);
            sample=new BlockPos(origin.getX()+8,level.getMinBuildHeight()+12,origin.getZ()+8);center=new ChunkPos(sample);
            player=FakePlayerFactory.get(level,new GameProfile(UUID.randomUUID(),"SRCameraTerrain"));
            player.setGameMode(GameType.CREATIVE);player.moveTo(sample.getX()+2048,sample.getY()+20,sample.getZ()+2048);
            prior=player.connection;player.connection=new ServerGamePacketListenerImpl(level.getServer(),client,player);
        }
        void begin(){
            try{
                h.assertTrue(player.isCreative(),"camera fixture player must have creative permissions");
                for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)level.getChunk(center.x+x,center.z+z);
                level.setBlock(sample,Blocks.STONE.defaultBlockState(),Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE);
                h.assertTrue(level.getBlockState(sample).is(Blocks.STONE),"fixture failed to place the initial obstruction");
                EditorChunkView.update(player,center,2,Set.of());h.onEachTick(this::tick);
            }catch(RuntimeException|Error failure){release();throw failure;}
        }
        void advance(){phase++;ticks=0;changedAt=level.getGameTime();client.chunks.clear();}
        void release(){if(finished)return;finished=true;EditorChunkView.forget(player.getUUID());player.connection=prior;}
        String diagnostics(){
            var chunk=level.getChunkSource().getChunkNow(center.x,center.z);
            return "phase="+phase+", creative="+player.isCreative()+", watched="+EditorChunkView.watches(player.getUUID(),center.toLong())
                    +", chunkNow="+(chunk!=null)+", lightReady="+(chunk!=null&&chunk.isLightCorrect())+", packets="+client.chunks.size();
        }
        void tick(){
            if(finished)return;
            try{
                h.assertTrue(++ticks<150,"remote camera packet did not arrive: "+diagnostics());
                if(phase<3)EditorChunkView.update(player,center,2,Set.of());
                // Chunk-holder publication and light processing advance on real
                // server ticks. Repeating tick() synchronously cannot make them ready.
                EditorChunkView.tick(player,Set.of());var received=packet(client,center);
                if(phase==0){
                    if(received==null)return;
                    h.assertTrue(block(level,received,sample).is(Blocks.STONE),"initial remote terrain packet did not contain the obstruction");
                    advance();
                    // Exercise the actual setBlock -> coremod -> subscription path.
                    for(int i=0;i<40;i++){
                        level.setBlock(sample,Blocks.DIRT.defaultBlockState(),Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE);
                        level.setBlock(sample,Blocks.AIR.defaultBlockState(),Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE);
                    }
                }else if(phase==1){
                    if(received==null)return;
                    h.assertTrue(block(level,received,sample).isAir(),"camera kept the old obstruction after server excavation");
                    h.assertTrue(client.chunks.stream().filter(p->p.getX()==center.x&&p.getZ()==center.z).count()==1,
                            "repeated block changes sent more than one terrain packet per chunk in a tick");
                    advance();level.setBlock(sample,Blocks.STONE.defaultBlockState(),Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE);
                }else if(phase==2){
                    if(received==null)return;
                    h.assertTrue(block(level,received,sample).is(Blocks.STONE),"camera did not receive restored terrain while remaining in the editor");
                    EditorChunkView.close(player,Set.of());advance();
                    level.setBlock(sample,Blocks.AIR.defaultBlockState(),Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE);
                }else if(level.getGameTime()>=changedAt+2){
                    h.assertTrue(client.chunks.isEmpty(),"closed camera retained a stale terrain subscription");
                    release();System.out.println("EDITOR_CAMERA_TERRAIN initial=stone excavation=air restore=stone coalesced=true released=true");h.succeed();
                }
            }catch(Throwable failure){String details=diagnostics();release();h.fail(failure+"; "+details);}
        }
    }
    private static ClientboundLevelChunkWithLightPacket packet(CameraClient client,ChunkPos chunk){
        return client.chunks.stream().filter(p->p.getX()==chunk.x&&p.getZ()==chunk.z).reduce((a,b)->b).orElse(null);
    }
    private static net.minecraft.world.level.block.state.BlockState block(net.minecraft.server.level.ServerLevel level,ClientboundLevelChunkWithLightPacket packet,BlockPos pos){
        var data=packet.getChunkData().getReadBuffer();
        try{
            for(int i=0;i<level.getSectionsCount();i++){
                var section=new LevelChunkSection(level.registryAccess().registryOrThrow(Registries.BIOME));section.read(data);
                if(i==level.getSectionIndex(pos.getY()))return section.getBlockState(pos.getX()&15,pos.getY()&15,pos.getZ()&15);
            }
            throw new AssertionError("missing target section in terrain packet");
        }finally{data.release();}
    }
    private EditorCameraTerrainWorldTests(){}
}
