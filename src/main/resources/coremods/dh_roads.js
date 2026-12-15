/* DH 3.3 uses a separate opaque color/depth target. Draw there immediately after its opaque
 * terrain, before AO, water, fog, scaling and composition. No hooks run in its voxel loops. */
function initializeCoreMod(){
  var O=Java.type('org.objectweb.asm.Opcodes'), API=Java.type('net.minecraftforge.coremod.api.ASMAPI');
  var Call=Java.type('org.objectweb.asm.tree.MethodInsnNode'), Var=Java.type('org.objectweb.asm.tree.VarInsnNode');
  var Field=Java.type('org.objectweb.asm.tree.FieldInsnNode'), List=Java.type('org.objectweb.asm.tree.InsnList');
  var params='com/seibel/distanthorizons/api/methods/events/sharedParameterObjects/DhApiRenderParam';
  var matrix='com/seibel/distanthorizons/api/objects/math/DhApiMat4f';
  return {sr_dh_render:{target:{type:'CLASS',name:'com.seibel.distanthorizons.core.render.renderer.LodRenderer'},transformer:function(node){
    for(var i=0;i<node.methods.size();i++){
      var method=node.methods.get(i);if(method.name!=='renderTerrain'||method.desc!=='(Lcom/seibel/distanthorizons/core/render/RenderParams;Lcom/seibel/distanthorizons/core/wrapperInterfaces/minecraft/IProfilerWrapper;Z)V')continue;
      var code=method.instructions.toArray();
      for(var j=0;j<code.length;j++){
        var call=code[j];if(call.getOpcode()!==O.INVOKESPECIAL||call.owner!==node.name||call.name!=='renderTerrain'||call.desc.indexOf('(Lcom/seibel/distanthorizons/core/wrapperInterfaces/render/renderPass/IDhTerrainRenderer;')!==0)continue;
        var args=new List();
        var done=new (Java.type('org.objectweb.asm.tree.LabelNode'))();
        args.add(new Call(O.INVOKESTATIC,'com/sora/splineroads/editor/DhVersion','legacy','()Z',false));
        args.add(new (Java.type('org.objectweb.asm.tree.JumpInsnNode'))(O.IFEQ,done));
        args.add(new Var(O.ALOAD,1));args.add(new Field(O.GETFIELD,params,'dhMvmProjMatrix','L'+matrix+';'));
        args.add(new Call(O.INVOKEVIRTUAL,matrix,'getValuesAsArray','()[F',false));
        args.add(new Var(O.ALOAD,1));args.add(new Field(O.GETFIELD,params,'farClipPlane','F'));
        args.add(new Var(O.ALOAD,1));args.add(new Field(O.GETFIELD,params,'nearClipPlane','F'));
        var vector='com/seibel/distanthorizons/core/util/math/DhVec3d';
        var position=['x','y','z'];
        for(var n=0;n<3;n++){
          args.add(new Var(O.ALOAD,1));
          args.add(new Field(O.GETFIELD,'com/seibel/distanthorizons/core/render/RenderParams','exactCameraPosition','L'+vector+';'));
          args.add(new Field(O.GETFIELD,vector,position[n],'D'));
        }
        args.add(new Call(O.INVOKESTATIC,'com/sora/splineroads/editor/FarRoadRenderer','draw','([FFFDDD)V',false));
        args.add(done);method.instructions.insert(call,args);API.log('INFO','SR DH vector roads bound to opaque terrain pass');return node;
      }
    }
    return node; // Other versions have their own selection and diagnostics.
  }}};
}
