package com.sora.splineroads.editor.client;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.core.SectionPos;

/** Keeps vanilla terrain meshes around the editor camera while its body stays put. */
public final class EditorTerrainView {
    private static volatile LevelRenderer renderer;
    private static volatile net.minecraft.client.renderer.SectionOcclusionGraph activeGraph;
    private static ClientLevel level;
    private static ViewArea view;
    private static int cameraX,cameraZ;

    private EditorTerrainView(){}

    /** Vanilla's visibility walk also runs on a worker. A high editor camera
     * can see ground farther below it than its horizontal chunk distance. */
    public static int downwardCullOffset(int cameraMinusSectionY, net.minecraft.client.renderer.SectionOcclusionGraph owner) {
        return cameraMinusSectionY > 0 && activeGraph == owner ? 0 : cameraMinusSectionY;
    }

    /** Keep terrain centred on the optical camera during editor flight. */
    static void beforeTerrain(Minecraft mc,Camera camera){
        releaseIfClosed(mc);
        if(!(mc.screen instanceof EditorScreen)||mc.level==null||mc.player==null)return;
        var current=mc.levelRenderer;
        var area=current.viewArea;
        if(area==null)return;
        var eye=camera.getPosition();
        int x=SectionPos.posToSectionCoord(eye.x),z=SectionPos.posToSectionCoord(eye.z);
        if(current!=renderer||area!=view||mc.level!=level||x!=cameraX||z!=cameraZ){
            area.repositionCamera(eye.x,eye.z);
            current.needsUpdate();
            activeGraph=current.sectionOcclusionGraph;
            renderer=current;view=area;level=mc.level;cameraX=x;cameraZ=z;
        }
        // setupRender checks the player's section before moving its ring buffer,
        // although its culling and compilation already use the actual Camera.
        // Acknowledge that body position so it cannot undo the remote centre.
        // The player's position and the Camera entity are never changed here.
        current.lastCameraSectionX=SectionPos.posToSectionCoord(mc.player.getX());
        current.lastCameraSectionY=SectionPos.posToSectionCoord(mc.player.getY());
        current.lastCameraSectionZ=SectionPos.posToSectionCoord(mc.player.getZ());
    }

    /** Also called from the client tick so disconnecting releases the old view. */
    static void releaseIfClosed(Minecraft mc){
        if(renderer==null||(mc.screen instanceof EditorScreen&&mc.level==level))return;
        if(mc.level!=null&&mc.levelRenderer==renderer){
            // Let vanilla restore its normal centre on the very next setupRender.
            renderer.lastCameraSectionX=Integer.MIN_VALUE;
            renderer.lastCameraSectionY=Integer.MIN_VALUE;
            renderer.lastCameraSectionZ=Integer.MIN_VALUE;
            renderer.needsUpdate();
        }
        activeGraph=null;renderer=null;view=null;level=null;
    }
}
