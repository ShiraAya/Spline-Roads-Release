function initializeCoreMod() {
    var Opcodes = Java.type('org.objectweb.asm.Opcodes');
    var InsnList = Java.type('org.objectweb.asm.tree.InsnList');
    var VarInsnNode = Java.type('org.objectweb.asm.tree.VarInsnNode');
    var MethodInsnNode = Java.type('org.objectweb.asm.tree.MethodInsnNode');
    var API = Java.type('net.minecraftforge.coremod.api.ASMAPI');
    var vec = 'Lnet/minecraft/world/phys/Vec3;';
    return {
        'sr_road_block_collisions': {
            target:{type:'METHOD',class:'net.minecraft.world.level.CollisionGetter',methodName:API.mapMethod('m_186434_'),methodDesc:'(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;)Ljava/lang/Iterable;'},
            transformer:function(method){
                var ins=method.instructions.toArray();
                for(var i=0;i<ins.length;i++)if(ins[i].getOpcode()===Opcodes.ARETURN){
                    var hook=new InsnList();hook.add(new VarInsnNode(Opcodes.ALOAD,0));hook.add(new VarInsnNode(Opcodes.ALOAD,2));hook.add(new VarInsnNode(Opcodes.ALOAD,1));
                    hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC,'com/sora/splineroads/editor/ContinuousCollision','blockShapes','(Ljava/lang/Iterable;Lnet/minecraft/world/level/CollisionGetter;Lnet/minecraft/world/phys/AABB;Lnet/minecraft/world/entity/Entity;)Ljava/lang/Iterable;',false));
                    method.instructions.insertBefore(ins[i],hook);
                }
                return method;
            }
        },
        'sr_road_raycast': {
            target:{type:'METHOD',class:'net.minecraft.world.level.BlockGetter',methodName:API.mapMethod('m_45547_'),methodDesc:'(Lnet/minecraft/world/level/ClipContext;)Lnet/minecraft/world/phys/BlockHitResult;'},
            transformer:function(method){
                var ins=method.instructions.toArray();
                for(var i=0;i<ins.length;i++)if(ins[i].getOpcode()===Opcodes.ARETURN){
                    var hook=new InsnList();hook.add(new VarInsnNode(Opcodes.ALOAD,0));hook.add(new VarInsnNode(Opcodes.ALOAD,1));
                    hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC,'com/sora/splineroads/editor/ContinuousCollision','clip','(Lnet/minecraft/world/phys/BlockHitResult;Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/world/level/ClipContext;)Lnet/minecraft/world/phys/BlockHitResult;',false));
                    method.instructions.insertBefore(ins[i],hook);
                }
                return method;
            }
        },
        'sr_client_road_light_packet': {
            target:{type:'METHOD',class:'net.minecraft.client.multiplayer.ClientPacketListener',methodName:API.mapMethod('m_194248_'),methodDesc:'(IILnet/minecraft/network/protocol/game/ClientboundLightUpdatePacketData;)V'},
            transformer:function(method){
                var ins=method.instructions.toArray();
                for(var i=0;i<ins.length;i++)if(ins[i].getOpcode()===Opcodes.RETURN){
                    var hook=new InsnList();
                    hook.add(new VarInsnNode(Opcodes.ILOAD,1));hook.add(new VarInsnNode(Opcodes.ILOAD,2));
                    hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC,'com/sora/splineroads/editor/client/CityEditor','lightPacket','(II)V',false));
                    method.instructions.insertBefore(ins[i],hook);
                }
                return method;
            }
        },
        'sr_camera_server_light': {
            target:{type:'METHOD',class:'net.minecraft.server.level.ServerChunkCache',methodName:API.mapMethod('m_6506_'),methodDesc:'(Lnet/minecraft/world/level/LightLayer;Lnet/minecraft/core/SectionPos;)V'},
            transformer:function(method){
                var ins=method.instructions.toArray();
                for(var i=0;i<ins.length;i++)if(ins[i].getOpcode()===Opcodes.RETURN){
                    var hook=new InsnList();hook.add(new VarInsnNode(Opcodes.ALOAD,0));hook.add(new VarInsnNode(Opcodes.ALOAD,2));
                    hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC,'com/sora/splineroads/editor/ContinuousCollision','serverLight','(Lnet/minecraft/world/level/chunk/ChunkSource;Lnet/minecraft/core/SectionPos;)V',false));
                    method.instructions.insertBefore(ins[i],hook);
                }
                return method;
            }
        },
        'sr_client_mesh_light': {
            target:{type:'METHOD',class:'net.minecraft.client.multiplayer.ClientChunkCache',methodName:API.mapMethod('m_6506_'),methodDesc:'(Lnet/minecraft/world/level/LightLayer;Lnet/minecraft/core/SectionPos;)V'},
            transformer:function(method){
                var hook=new InsnList();hook.add(new VarInsnNode(Opcodes.ALOAD,0));hook.add(new VarInsnNode(Opcodes.ALOAD,2));
                hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC,'com/sora/splineroads/editor/ContinuousCollision','clientLight','(Lnet/minecraft/world/level/chunk/ChunkSource;Lnet/minecraft/core/SectionPos;)V',false));
                method.instructions.insert(hook);return method;
            }
        },
        'sr_weather_height': {
            target:{type:'METHOD',class:'net.minecraft.world.level.Level',methodName:API.mapMethod('m_6924_'),methodDesc:'(Lnet/minecraft/world/level/levelgen/Heightmap$Types;II)I'},
            transformer:function(method){
                var ins=method.instructions.toArray();
                for(var i=0;i<ins.length;i++)if(ins[i].getOpcode()===Opcodes.IRETURN){
                    var hook=new InsnList();
                    hook.add(new VarInsnNode(Opcodes.ALOAD,0));hook.add(new VarInsnNode(Opcodes.ALOAD,1));
                    hook.add(new VarInsnNode(Opcodes.ILOAD,2));hook.add(new VarInsnNode(Opcodes.ILOAD,3));
                    hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC,'com/sora/splineroads/editor/ContinuousCollision','weatherHeight',
                        '(ILnet/minecraft/world/level/Level;Lnet/minecraft/world/level/levelgen/Heightmap$Types;II)I',false));
                    method.instructions.insertBefore(ins[i],hook);
                }
                return method;
            }
        },
        'sr_weather_splashes': {
            target:{type:'METHOD',class:'net.minecraft.client.renderer.LevelRenderer',methodName:API.mapMethod('m_109693_'),methodDesc:'(Lnet/minecraft/client/Camera;)V'},
            transformer:function(method){
                var ins=method.instructions.toArray();
                for(var i=0;i<ins.length;i++)if(ins[i] instanceof MethodInsnNode && ins[i].name===API.mapMethod('m_60812_')){
                    method.instructions.set(ins[i],new MethodInsnNode(Opcodes.INVOKESTATIC,'com/sora/splineroads/editor/ContinuousCollision','rainSplashShape',
                        '(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/phys/shapes/VoxelShape;',false));
                }
                return method;
            }
        },
        'sr_boundary_terrain_change': {
            target:{type:'METHOD',class:'net.minecraft.world.level.chunk.LevelChunk',
                methodName:API.mapMethod('m_6978_'),methodDesc:'(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Z)Lnet/minecraft/world/level/block/state/BlockState;'},
            transformer:function(method){
                var ins=method.instructions.toArray();
                var Simple=Java.type('org.objectweb.asm.tree.InsnNode');
                for(var i=0;i<ins.length;i++)if(ins[i].getOpcode()===Opcodes.ARETURN){
                    var hook=new InsnList();hook.add(new Simple(Opcodes.DUP));
                    hook.add(new VarInsnNode(Opcodes.ALOAD,0));hook.add(new VarInsnNode(Opcodes.ALOAD,1));
                    hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC,'com/sora/splineroads/editor/ContinuousCollision','terrainChanged',
                        '(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/chunk/LevelChunk;Lnet/minecraft/core/BlockPos;)V',false));
                    method.instructions.insertBefore(ins[i],hook);
                }
                return method;
            }
        }
    };
}
