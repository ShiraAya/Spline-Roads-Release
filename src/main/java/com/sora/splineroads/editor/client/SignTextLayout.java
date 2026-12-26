package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.Gantries;
import java.util.LinkedHashMap;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.gui.Font;
import java.util.function.Function;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** Small resource-scoped cache; geometry remains camera relative and depth tested. */
final class SignTextLayout {
    static final int CAPACITY=512;
    record Label(FormattedCharSequence glyphs,int width,int lineHeight,float inkWidth,float inkHeight,float x,float y){
        Label(FormattedCharSequence glyphs,int width,int lineHeight){this(glyphs,width,lineHeight,width,lineHeight,-width/2f,-lineHeight/2f);}
    }
    // The optimized font path can batch all four vertices into one push.
    // Only link the optional implementation when this renderer actually
    // supplies the writer contract. Vanilla uses the scalar sink.
    private static final boolean PACKED = packedVertices();
    private static boolean packedVertices(){
        try {
            Class<?> writer=Class.forName("net.caffeinemc.mods.sodium.api.vertex.buffer.VertexBufferWriter",
                    false,SignTextLayout.class.getClassLoader());
            return writer.isAssignableFrom(com.mojang.blaze3d.vertex.BufferBuilder.class);
        } catch (ClassNotFoundException | LinkageError absent) {
            return false;
        }
    }

    // Measure the exact baked quads, including font fallbacks, kerning/advance,
    // overhangs and descenders. This runs once per cached legend, never per frame.
    static Label measure(Font font,FormattedCharSequence glyphs){
        var ink=PACKED?PackedSignBounds.create():new Bounds();
        font.drawInBatch(glyphs,0,0,-1,false,new Matrix4f(),type->ink,Font.DisplayMode.NORMAL,0,0);
        int width=font.width(glyphs),height=font.lineHeight;
        if(ink.left>=ink.right||ink.top>=ink.bottom)return new Label(glyphs,width,height);
        return new Label(glyphs,width,height,(float)(ink.right-ink.left),Math.max(height,(float)(ink.bottom-ink.top)),
                (float)(-.5*(ink.left+ink.right)),(float)(-.5*(ink.top+ink.bottom)));
    }
    static class Bounds implements VertexConsumer {
        double left=Double.POSITIVE_INFINITY,right=-left,top=left,bottom=-left;
        public VertexConsumer vertex(double x,double y,double z){
            left=Math.min(left,x);right=Math.max(right,x);top=Math.min(top,y);bottom=Math.max(bottom,y);
            return this;
        }
        public VertexConsumer color(int r,int g,int b,int a){return this;}
        public VertexConsumer uv(float u,float v){return this;}
        public VertexConsumer overlayCoords(int u,int v){return this;}
        public VertexConsumer uv2(int u,int v){return this;}
        public VertexConsumer normal(float x,float y,float z){return this;}
        public void endVertex(){}
        public void defaultColor(int r,int g,int b,int a){}
        public void unsetDefaultColor(){}
    }
    private final LinkedHashMap<String,Label> labels=new LinkedHashMap<>(64,.75f,true);
    private Object font;

    Label get(String text,Object currentFont,Function<String,Label> prepare){
        if(font!=currentFont){clear();font=currentFont;}
        var previous=labels.get(text);
        if(previous!=null)return previous;
        var label=prepare.apply(text);
        if(labels.size()==CAPACITY){var oldest=labels.keySet().iterator();oldest.next();oldest.remove();}
        labels.put(text,label);
        return label;
    }
    void clear(){labels.clear();font=null;}
    int size(){return labels.size();}

    static boolean inRange(Gantries.Inscription sign,Vec3 camera){
        var p=sign.center();
        return camera.distanceToSqr(p.x(),p.y(),p.z())<=sign.visible()*sign.visible();
    }
    static boolean frontFacing(Matrix4f pose){
        // The transformed local +Z axis points out from the printed side; the
        // camera is the origin in this matrix. Test before submitting any glyphs.
        return pose.m20()*pose.m30()+pose.m21()*pose.m31()+pose.m22()*pose.m32()<0;
    }
    static Matrix4f pose(Matrix4f target,Matrix4f view,Gantries.Inscription sign,Vec3 camera,float scale){
        var p=sign.center();
        // Subtract doubles before entering the float matrix, as RoadMesh does for its VBO
        // origin. Translating by -camera and +world separately loses the plaque clearance.
        target.set(view).translate((float)(p.x()-camera.x),(float)(p.y()-camera.y),(float)(p.z()-camera.z))
            .rotateY((float)-sign.yaw());
        if(sign.pitch()!=0)target.rotateX((float)sign.pitch());
        return target.scale(scale,-scale,scale);
    }
}
