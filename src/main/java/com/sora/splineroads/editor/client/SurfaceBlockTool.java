package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.*;
import com.sora.splineroads.graph.Point3;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.Vec3;

final class SurfaceBlockTool {
    boolean snapping=true,removing,lifting;
    int rotation;
    StreetDecor preview,target;
    Point3 contact,seat;
    String support;
    Double manualY;
    String message="手持方块，点击表面放置装饰";
    private long lastTick=Long.MIN_VALUE;
    private Vec3 lastEye,lastRay;
    String registryId="";
    void registry(String text){registryId=text.strip();clear();}
    private boolean fromRegistry(){return Minecraft.getInstance().player.isCreative()&&!registryId.isEmpty();}
    private String lastMaterial;
    private DecorBlockSnapshot snapshot;
    private long pending;
    private static long sequence;
    static final String NAME="贴面装饰";
    static final String USE_HINT="此处放置装饰；容器、红石等功能请用普通放置";
    void toggleSnap(){snapping=!snapping;manualY=snapping||preview==null?null:preview.foot.y();lifting=false;invalidate();}
    void rotate(int steps){rotation=Math.floorMod(rotation+steps*6,24);invalidate();}
    void invalidate(){lastTick=Long.MIN_VALUE;}
    void clear(){preview=target=null;contact=seat=null;lifting=false;invalidate();}
    void hover(double x,double y,int width,int height){
        if(lifting)return;
        var mc=Minecraft.getInstance();var camera=mc.gameRenderer.getMainCamera();var eye=camera.getPosition();
        var ray=camera.getNearPlane().getPointOnPlane((float)(2*x/width-1),(float)(1-2*y/height)).normalize();
        String material=fromRegistry()?(SurfaceDecorations.registered(registryId)?registryId:""):SurfaceDecorations.material(mc.player.getMainHandItem());long tick=mc.level.getGameTime();
        if(tick==lastTick&&eye.equals(lastEye)&&ray.equals(lastRay)&&material.equals(lastMaterial))return;
        lastTick=tick;lastEye=eye;lastRay=ray;lastMaterial=material;
        double range=mc.player.isCreative()?510:mc.player.blockInteractionRange();
        var hit=FacilitySurface.pointing(mc.level,eye,ray,range,mc.getCameraEntity());
        target=null;preview=null;contact=seat=null;
        if(removing){
            var picked=StreetDecorStore.client(mc.level).pick(eye,hit==null?eye.add(ray.scale(range)):hit.add(ray.scale(.001)));
            if(picked!=null&&picked.kind==StreetDecor.Kind.SURFACE_BLOCK)target=picked;
        }else if(hit!=null&&!material.isEmpty()){
            contact=new Point3(hit.x,hit.y,hit.z);
            snapshot=fromRegistry()?DecorBlockSnapshot.registered(mc.player,SurfaceDecorations.block(material),contact):DecorBlockSnapshot.capture(mc.player,mc.player.getMainHandItem(),contact);
            seat=SurfaceDecorations.seat(mc.level,contact,snapshot,rotation);
            if(seat!=null){
                support=SurfaceDecorations.support(mc.level,contact,new Point3(eye.x,eye.y,eye.z));
                if(support.isEmpty())return;
                if(!snapping&&manualY==null)manualY=seat.y();
                updatePreview(material,snapping?seat.y():manualY);
            }
        }
    }
    private void updatePreview(String material,double y){
        if(y+.00001<seat.y()){preview=null;return;}
        var foot=new Point3(seat.x(),y,seat.z());
        preview=StreetDecor.block(null,null,foot,rotation,snapshot.material(),false,contact.y(),!snapping,support,snapshot);
    }
    void lift(double dy){
        if(lifting&&seat!=null){
            manualY=Math.max(seat.y(),manualY+dy);updatePreview(lastMaterial,manualY);
        }
    }
    void click(boolean ctrl){
        if(pending!=0)return;
        if(removing){if(target!=null)remove(target);else message="请选择可见的贴面装饰";return;}
        if(preview==null){message=lastMaterial==null||lastMaterial.isEmpty()?"请手持已注册的方块物品":"没有可用的承托位置";return;}
        if(ctrl&&!snapping){lifting=true;return;}
        var t=EditorNetwork.message("surfaceDecor");t.putString("Op","place");t.putUUID("Id",UUID.randomUUID());
        t.putString("Block",lastMaterial);if(fromRegistry())t.putString("Registry",lastMaterial);t.putInt("Rotation",rotation);t.putBoolean("Manual",!snapping);
        t.put("View",GraphStorage.point(new Point3(lastEye.x,lastEye.y,lastEye.z)));t.putString("Support",support);t.put("Contact",GraphStorage.point(contact));t.put("Foot",GraphStorage.point(preview.foot));send(t);
    }
    void remove(StreetDecor item){
        var t=EditorNetwork.message("surfaceDecor");t.putString("Op","remove");t.putUUID("Id",item.id);send(t);
    }
    void history(boolean undo){var t=EditorNetwork.message("surfaceDecor");t.putString("Op",undo?"undo":"redo");send(t);}
    private void send(CompoundTag t){
        if(pending!=0)return;pending=++sequence;t.putLong("Request",pending);EditorNetwork.send(t);message="正在提交";
    }
    void receive(CompoundTag t){
        if(t.getLong("Request")!=pending)return;
        message=t.getString("Text");pending=0;invalidate();
    }
    static String missingHint(StreetDecor item){
        return item!=null&&item.kind==StreetDecor.Kind.SURFACE_BLOCK&&!SurfaceDecorations.registered(item.material)
            ?"缺失材质 "+item.material+" · 拆除无物品返还":"";
    }
    String status(){String hint=missingHint(target);return hint.isEmpty()?message:hint;}
    String held(){if(fromRegistry())return SurfaceDecorations.registered(registryId)?registryId:"未知方块 "+registryId;var s=Minecraft.getInstance().player.getMainHandItem();return SurfaceDecorations.material(s).isEmpty()?"手持物品不支持":s.getHoverName().getString();}
}
