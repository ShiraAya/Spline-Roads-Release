/* Optional map-only block sampling. No dependency on Xaero at startup and no
 * change to LevelChunk, collision, block states or the world's rendered models. */
function initializeCoreMod(){
  var O=Java.type('org.objectweb.asm.Opcodes');
  var Call=Java.type('org.objectweb.asm.tree.MethodInsnNode');
  var API=Java.type('net.minecraftforge.coremod.api.ASMAPI');
  var List=Java.type('org.objectweb.asm.tree.InsnList');
  var Var=Java.type('org.objectweb.asm.tree.VarInsnNode');
  var helper='com/sora/splineroads/editor/RoadMapSampling';
  var chunk='Lnet/minecraft/world/level/chunk/LevelChunk;';
  function patch(node){
    var sites=[],refresh=[],heights=[],sections=[];
    for(var i=0;i<node.methods.size();i++){
      var method=node.methods.get(i);
      if((method.name==='writeTile'&&node.name==='xaero/common/minimap/write/MinimapWriter')||(method.name==='writeChunk'&&node.name==='xaero/map/MapWriter')){
        var scan=method.instructions.toArray();
        for(var r=0;r<scan.length;r++)if(scan[r].getOpcode()===O.INVOKEVIRTUAL
          &&scan[r].owner==='java/lang/reflect/Field'&&scan[r].name==='get'
          &&scan[r].desc==='(Ljava/lang/Object;)Ljava/lang/Object;')refresh.push({method:method,call:scan[r]});
      }
      var instructions=method.instructions.toArray();
      for(var h=0;h<instructions.length;h++){
        var op=instructions[h];
        if(op.getOpcode()===O.INVOKEVIRTUAL&&op.owner==='net/minecraft/world/level/chunk/LevelChunk'
          &&op.desc==='(Lnet/minecraft/world/level/levelgen/Heightmap$Types;II)I'
          &&(op.name===API.mapMethod('m_5885_')||op.name==='getHeight'||op.name==='m_5885_'))
          heights.push({method:method,call:op});
        if(method.name==='getSectionBasedHeight'&&method.desc==='('+chunk+'I)I'&&op.getOpcode()===O.IRETURN)
          sections.push({method:method,call:op});
      }
      if(method.name!=='loadPixel'&&method.name!=='findBlock')continue;
      var code=method.instructions.toArray();
      for(var j=0;j<code.length;j++){
        var n=code[j];if(n.getOpcode()===O.INVOKEVIRTUAL&&n.owner==='net/minecraft/world/level/chunk/LevelChunk'
          &&(n.name===API.mapMethod('m_8055_')||n.name==='getBlockState'||n.name==='m_8055_')
          &&n.desc==='(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;')sites.push({method:method,call:n});
      }
    }
    // Unknown writer implementations remain unchanged, with a diagnostic.
    if(sites.length===0){API.log('WARN','SR Xaero adapter found no sampling sites in '+node.name);return node;}
    if(refresh.length!==1){
      API.log('WARN','SR Xaero adapter found an unknown chunk refresh path in '+node.name);return node;
    }
    for(var r=0;r<refresh.length;r++)refresh[r].method.instructions.set(refresh[r].call,new Call(O.INVOKESTATIC,
      helper,node.name==='xaero/map/MapWriter'?'worldChunkClean':'miniChunkClean',
      '(Ljava/lang/reflect/Field;Ljava/lang/Object;)Ljava/lang/Object;',false));
    for(var k=0;k<sites.length;k++)sites[k].method.instructions.set(sites[k].call,new Call(O.INVOKESTATIC,
      'com/sora/splineroads/editor/RoadMapSampling',node.name==='xaero/map/MapWriter'?'readWorld':'readMini',
      '(Lnet/minecraft/world/level/chunk/LevelChunk;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;',false));
    for(var h=0;h<heights.length;h++){
      var site=heights[h];site.method.instructions.set(site.call,new Call(O.INVOKESTATIC,helper,'xaeroHeight','('+chunk+'Lnet/minecraft/world/level/levelgen/Heightmap$Types;II)I',false));
    }
    for(var h=0;h<sections.length;h++){
      var site=sections[h],args=new List();args.add(new Var(O.ALOAD,1));
      args.add(new Call(O.INVOKESTATIC,helper,'xaeroSection','(I'+chunk+')I',false));site.method.instructions.insertBefore(site.call,args);
    }
    API.log('INFO','SR Xaero map sampling: '+node.name+' ('+sites.length+' sites, '+refresh.length+' refresh)');return node;
  }
  return {
    sr_xaero_world_roads:{target:{type:'CLASS',name:'xaero.map.MapWriter'},transformer:patch},
    sr_xaero_mini_roads:{target:{type:'CLASS',name:'xaero.common.minimap.write.MinimapWriter'},transformer:patch}
  };
}
