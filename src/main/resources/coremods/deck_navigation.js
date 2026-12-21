function initializeCoreMod() {
    var op=Java.type('org.objectweb.asm.Opcodes');
    var list=Java.type('org.objectweb.asm.tree.InsnList');
    var variable=Java.type('org.objectweb.asm.tree.VarInsnNode');
    var call=Java.type('org.objectweb.asm.tree.MethodInsnNode');
    var field=Java.type('org.objectweb.asm.tree.FieldInsnNode');
    var api=Java.type('net.neoforged.coremod.api.ASMAPI');
    var view='Lnet/minecraft/world/level/BlockGetter;',pos='Lnet/minecraft/core/BlockPos;',level='Lnet/minecraft/world/level/Level;';
    var type='Lnet/minecraft/world/level/pathfinder/PathType;',path='Lnet/minecraft/world/level/pathfinder/Path;';
    var contact='com/sora/splineroads/editor/ContinuousCollision';
    function returned(name,result,opcode,hookName){
        return {target:{type:'METHOD',class:'net.minecraft.world.level.pathfinder.WalkNodeEvaluator',methodName:name,methodDesc:'('+view+pos+')'+result},
            transformer:function(method){
                var instructions=method.instructions.toArray();
                for(var i=0;i<instructions.length;i++)if(instructions[i].getOpcode()===opcode){
                    var patch=new list();patch.add(new variable(op.ALOAD,0));patch.add(new variable(op.ALOAD,1));
                    patch.add(new call(op.INVOKESTATIC,contact,hookName,'('+result+view+pos+')'+result,false));
                    method.instructions.insertBefore(instructions[i],patch);
                }
                return method;
            }};
    }
    return {
        sr_path_floor:returned('getFloorLevel','D',op.DRETURN,'floor'),
        sr_path_support:returned('getPathTypeFromState',type,op.ARETURN,'pathType'),
        sr_path_ground_target:{
            target:{type:'METHOD',class:'net.minecraft.world.entity.ai.navigation.GroundPathNavigation',methodName:'createPath',methodDesc:'('+pos+'I)'+path},
            transformer:function(method){
                var ins=method.instructions.toArray();var entry=new list();entry.add(new variable(op.ALOAD,0));
                entry.add(new field(op.GETFIELD,'net/minecraft/world/entity/ai/navigation/PathNavigation','level',level));
                entry.add(new variable(op.ALOAD,1));entry.add(new call(op.INVOKESTATIC,contact,'navTarget','('+level+pos+')'+pos,false));entry.add(new variable(op.ASTORE,1));
                method.instructions.insert(entry);
                for(var i=0;i<ins.length;i++)if(ins[i].getOpcode()===op.INVOKEVIRTUAL&&ins[i].name==='isAir'){
                    var patch=new list();patch.add(new variable(op.ALOAD,0));
                    patch.add(new field(op.GETFIELD,'net/minecraft/world/entity/ai/navigation/PathNavigation','level',level));
                    patch.add(new variable(op.ALOAD,1));patch.add(new call(op.INVOKESTATIC,contact,'targetAir','(Z'+level+pos+')Z',false));
                    method.instructions.insert(ins[i],patch);return method;
                }
                throw new Error('Missing ground navigation target normalization');
            }}
    };
}
