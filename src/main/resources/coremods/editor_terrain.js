function initializeCoreMod() {
    var api = Java.type('net.minecraftforge.coremod.api.ASMAPI');
    var op = Java.type('org.objectweb.asm.Opcodes');
    var InsnList = Java.type('org.objectweb.asm.tree.InsnList');
    var VarInsn = Java.type('org.objectweb.asm.tree.VarInsnNode');
    var Call = Java.type('org.objectweb.asm.tree.MethodInsnNode');
    var renderer = 'net/minecraft/client/renderer/LevelRenderer';
    var chunk = 'Lnet/minecraft/client/renderer/chunk/ChunkRenderDispatcher$RenderChunk;';

    return {
        sr_editor_downward_visibility: {
            target: {
                type: 'METHOD',
                class: 'net.minecraft.client.renderer.LevelRenderer',
                methodName: api.mapMethod('m_109728_'),
                methodDesc: '(Lnet/minecraft/core/BlockPos;' + chunk + 'Lnet/minecraft/core/Direction;)' + chunk
            },
            transformer: function(method) {
                var instructions = method.instructions.toArray();
                var yOffset = null;
                for (var i = 1; i < instructions.length; i++) {
                    var previous = instructions[i - 1];
                    if (instructions[i].getOpcode() === op.ISUB && previous instanceof Call &&
                            previous.name === api.mapMethod('m_123342_') && previous.desc === '()I') {
                        if (yOffset !== null) throw new Error('Ambiguous terrain visibility Y offset');
                        yOffset = instructions[i];
                    }
                }
                if (yOffset === null) throw new Error('Terrain visibility Y offset missing');
                var patch = new InsnList();
                patch.add(new VarInsn(op.ALOAD, 0));
                patch.add(new Call(op.INVOKESTATIC, 'com/sora/splineroads/editor/client/EditorTerrainView',
                    'downwardCullOffset', '(IL' + renderer + ';)I', false));
                method.instructions.insert(yOffset, patch);
                return method;
            }
        }
    };
}
