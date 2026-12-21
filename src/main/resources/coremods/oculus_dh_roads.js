// Extend the packed terrain input adapter before Oculus links the shader pack's DH terrain program.
function initializeCoreMod() {
  var O = Java.type('org.objectweb.asm.Opcodes');
  var Var = Java.type('org.objectweb.asm.tree.VarInsnNode');
  var Call = Java.type('org.objectweb.asm.tree.MethodInsnNode');
  var Insn = Java.type('org.objectweb.asm.tree.InsnNode');
  var List = Java.type('org.objectweb.asm.tree.InsnList');
  var stages = 'Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;';
  var ctor = '(Ljava/lang/String;ZZLnet/irisshaders/iris/gl/blending/BlendModeOverride;' +
      '[Lnet/irisshaders/iris/gl/blending/BufferBlendOverride;' + stages +
      'Lnet/irisshaders/iris/uniforms/custom/CustomUniforms;Lnet/irisshaders/iris/pipeline/IrisRenderingPipeline;)V';
  return {sr_oculus_dh_vertices:{target:{type:'CLASS',name:'net.irisshaders.iris.compat.dh.IrisLodRenderProgram'},transformer:function(node) {
    for (var i = 0; i < node.methods.size(); i++) {
      var m = node.methods.get(i);
      if (m.name !== '<init>' || m.desc !== ctor) continue;
      var sequence = new List();
      // In this exact constructor slots 2/3 indicate shadow/translucent.
      sequence.add(new Var(O.ILOAD,2));
      sequence.add(new Var(O.ILOAD,3));
      for (var n = 6; n <= 10; n++) sequence.add(new Var(O.ALOAD,n));
      sequence.add(new Call(O.INVOKESTATIC,'com/sora/splineroads/editor/OculusFarRoads','inputs',
          '(ZZ' + stages + ')[Ljava/lang/String;',false));
      sequence.add(new Insn(O.DUP));
      for (var j = 0; j < 2; j++) {
        sequence.add(new Insn(j === 0 ? O.ICONST_0 : O.ICONST_1));
        sequence.add(new Insn(O.AALOAD)); sequence.add(new Var(O.ASTORE,j === 0 ? 6 : 10));
      }
      m.instructions.insert(sequence);
    }
    return node;
  }}};
}
