function initializeCoreMod(){
    var O=Java.type('org.objectweb.asm.Opcodes');
    var List=Java.type('org.objectweb.asm.tree.InsnList');
    var Load=Java.type('org.objectweb.asm.tree.VarInsnNode');
    var Call=Java.type('org.objectweb.asm.tree.MethodInsnNode');
    return {sr_selected_rail_snapshot:{
        target:{type:'METHOD',class:'org.mtr.core.simulation.Simulator',methodName:'tick',methodDesc:'()V'},
        transformer:function(method){
            var ins=method.instructions.toArray();
            for(var i=0;i<ins.length;i++)if(ins[i].getOpcode()===O.RETURN){
                var hook=new List();hook.add(new Load(O.ALOAD,0));
                hook.add(new Call(O.INVOKESTATIC,'com/sora/splineroads/rail/RailSelection','tick','(Ljava/lang/Object;)V',false));
                method.instructions.insertBefore(ins[i],hook);
            }
            return method;
        }
    }};
}
