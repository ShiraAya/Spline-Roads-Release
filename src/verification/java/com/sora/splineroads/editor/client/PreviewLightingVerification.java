package com.sora.splineroads.editor.client;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.client.renderer.LightTexture;

/** Missing preview sky is temporary; real underground light and the committed renderer remain intact. */
public final class PreviewLightingVerification {
    private static int checks;
    private static void require(boolean ok,String note){checks++;if(!ok)throw new AssertionError(note);}
    public static int run(){
        checks=0;
        for(int block=0;block<=15;block++)for(int sky=0;sky<=15;sky++){
            int original=LightTexture.pack(block,sky);
            for(boolean loaded:List.of(false,true))for(boolean open:List.of(false,true))for(boolean hasSky:List.of(false,true)){
                int actual=PavementLighting.previewValue(original,hasSky,loaded,open);
                require(LightTexture.block(actual)==block,"Preview never invents emitted/block light");
                boolean repaired=hasSky&&sky==0&&(!loaded||open);
                require(LightTexture.sky(actual)==(repaired?15:sky),"Only missing exposed-sky preview data gets a sky fallback");
                if(loaded&&!open)require(actual==original,"Known roofs and underground columns keep exact original lighting");
                if(!hasSky)require(actual==original,"A dimension without sky remains unchanged");
            }
        }
        long source=PavementLighting.position(-16.01,-48.01,15.99,0,0,0);
        require(BlockPos.getX(source)==-17&&BlockPos.getY(source)==-49&&BlockPos.getZ(source)==15,"Negative coordinates are floored, not truncated");
        long moved=PavementLighting.position(-16.01,-48.01,15.99,.25,2.5,.02);
        require(BlockPos.getX(moved)==-16&&BlockPos.getY(moved)==-46&&BlockPos.getZ(moved)==16,"All three templateShift axes change the actual sampled block");
        PavementLighting.clearPreviews();
        var first=new PavementLighting.Samples(true);var second=new PavementLighting.Samples(true);var regular=new PavementLighting.Samples();
        first.record(source,0);second.record(moved,0);regular.record(source,0);
        require(!first.dirty()&&!second.dirty(),"Fresh preview samples have no pending light update");
        PavementLighting.previewChunkChanged(-2,0);
        require(first.dirty()&&!second.dirty()&&!regular.dirty(),"A light packet invalidates only previews sampling its chunk");
        require(first.unchanged(k->0)&&!first.dirty(),"A packet with identical sampled values preserves the mesh");
        PavementLighting.previewChunkChanged(-2,0);
        require(!first.unchanged(k->LightTexture.pack(0,15)),"An arriving sky layer causes a real rebuild");
        first.close();second.close();regular.close();
        var fresh=new PavementLighting.Samples(true);fresh.record(source,0);require(!fresh.dirty(),"Released previews do not retain obsolete dirty state");fresh.close();
        for(int count:new int[]{1,2,3,96,180}){
            var seen=new HashSet<Integer>();int cursor=0;
            for(int frame=0;frame<(count+1)/2;frame++){
                int rebuilt=0;for(int i=0;i<count;i++)if(PavementLighting.relightSlot(i,cursor,count)){seen.add(i);rebuilt++;}
                require(rebuilt<=2,"Moved preview relighting has a strict two-mesh frame budget");cursor=(cursor+2)%count;
            }
            require(seen.size()==count,"Round-robin relighting eventually updates every moved piece");
        }
        System.out.println("Preview lighting coordinates and invalidation: "+checks+" checks passed");return checks;
    }
    public static void main(String[]args){run();}
    private PreviewLightingVerification(){}
}
