// In Vettura 1.2.3, wheels and body samples read LevelChunk directly, bypassing CollisionGetter.
function initializeCoreMod() {
    var O = Java.type('org.objectweb.asm.Opcodes');
    var API = Java.type('net.minecraftforge.coremod.api.ASMAPI');
    var InsnList = Java.type('org.objectweb.asm.tree.InsnList');
    var Var = Java.type('org.objectweb.asm.tree.VarInsnNode');
    var Insn = Java.type('org.objectweb.asm.tree.InsnNode');
    var Field = Java.type('org.objectweb.asm.tree.FieldInsnNode');
    var Call = Java.type('org.objectweb.asm.tree.MethodInsnNode');
    var vehicle = 'com/antaurora/vettura/vehicle/physics/LevelVehicleWorld';
    var level = 'Lnet/minecraft/world/level/Level;';
    var state = 'Lnet/minecraft/world/level/block/state/BlockState;';
    var pos = 'Lnet/minecraft/core/BlockPos;';
    var view = 'Lnet/minecraft/world/level/BlockGetter;';
    var shape = 'Lnet/minecraft/world/phys/shapes/VoxelShape;';
    var bridge = 'com/sora/splineroads/editor/ContinuousCollision';
    function matches(call,owner,desc,name,srg) {
        return call.getOpcode()===O.INVOKEVIRTUAL&&call.owner===owner&&call.desc===desc&&
            (call.name===name||call.name===srg||call.name===API.mapMethod(srg));
    }
    function probe(name, desc) {
        return {
            target:{type:'METHOD', class:'com.antaurora.vettura.vehicle.physics.LevelVehicleWorld', methodName:name, methodDesc:desc},
            transformer:function(method) {
                var calls=method.instructions.toArray(),reads=[],shapes=[];
                for(var i=0;i<calls.length;i++){
                    var call=calls[i];
                    if(matches(call,'net/minecraft/world/level/chunk/LevelChunk','('+pos+')'+state,'getBlockState','m_8055_'))reads.push(call);
                    if(matches(call,'net/minecraft/world/level/block/state/BlockState','('+view+pos+')'+shape,'getCollisionShape','m_60812_'))shapes.push(call);
                }
                // Version 1.2.3 reads one cell per loop and consumes that cell's state at one shape call.
                // Retain the state-only bridge if a different method layout is encountered.
                var paired=reads.length===1&&shapes.length===1&&method.instructions.indexOf(reads[0])<method.instructions.indexOf(shapes[0]);
                var sample=method.maxLocals;
                if(paired)method.maxLocals++;
                for(var i=0;i<reads.length;i++){
                    var ins=new InsnList();
                    if(paired)ins.add(new Insn(O.DUP));
                    ins.add(new Var(O.ALOAD,0));ins.add(new Field(O.GETFIELD,vehicle,'level',level));
                    ins.add(new Var(O.ALOAD,0));ins.add(new Field(O.GETFIELD,vehicle,'pos','Lnet/minecraft/core/BlockPos$MutableBlockPos;'));
                    if(paired){
                        ins.add(new Call(O.INVOKESTATIC,bridge,'vehicleSample','('+state+level+pos+')'+shape,false));
                        ins.add(new Insn(O.DUP));ins.add(new Var(O.ASTORE,sample));
                        ins.add(new Call(O.INVOKESTATIC,bridge,'vehicleState','('+state+shape+')'+state,false));
                    }else ins.add(new Call(O.INVOKESTATIC,bridge,'vehicleState','('+state+level+pos+')'+state,false));
                    method.instructions.insert(reads[i],ins);
                }
                if(paired){
                    method.instructions.insertBefore(shapes[0],new Var(O.ALOAD,sample));
                    method.instructions.set(shapes[0],new Call(O.INVOKESTATIC,bridge,'vehicleShape','('+state+view+pos+shape+')'+shape,false));
                }
                return method;
            }
        };
    }
    return {
        'sr_vettura_wheels':probe('top','(IIDDDD)Z'),
        'sr_vettura_body':probe('solid','(DDDLcom/antaurora/vettura/vehicle/physics/VehicleWorld$Push;)Z'),
        'sr_vettura_body_exit':probe('solidBox','(DDD)Lnet/minecraft/world/phys/AABB;')
    };
}
