package com.sora.splineroads.editor.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Survival uses the player's ordinary view and reach without leasing an editor camera. */
final class SurfaceBlockScreen extends Screen {
    final SurfaceBlockTool tool=new SurfaceBlockTool();
    SurfaceBlockScreen(){super(Component.literal(SurfaceBlockTool.NAME));}
    @Override public boolean isPauseScreen(){return false;}
    private void button(int y,String label,Runnable action){
        addRenderableWidget(Button.builder(Component.literal(label),b->{action.run();rebuildWidgets();}).bounds(width-115,y,110,20).build());
    }
    @Override protected void init(){
        button(27,tool.snapping?"吸附表面 · 开":"吸附表面 · 关",tool::toggleSnap);
        button(50,"旋转 90°",()->tool.rotate(1));
        button(73,tool.removing?"切换为放置":"拆除贴面装饰",()->{tool.removing=!tool.removing;tool.clear();});
        button(96,"撤销装饰",()->tool.history(true));button(119,"重做装饰",()->tool.history(false));
        button(142,"关闭",this::onClose);
    }
    @Override public void tick(){if(minecraft.player==null||!minecraft.player.mayBuild()||minecraft.player.isSpectator())onClose();}
    @Override public void render(GuiGraphics g,int x,int y,float delta){
        if(x<width-118)tool.hover(x,y,width,height);else if(!tool.lifting)tool.clear();
        g.drawString(font,"贴面装饰 · "+tool.held(),7,8,0xffffff);
        g.drawString(font,tool.status(),7,height-18,0xffffff);
        g.drawString(font,SurfaceBlockTool.USE_HINT,7,192,0xbfc8ce);
        super.render(g,x,y,delta);
    }
    @Override public boolean mouseClicked(double x,double y,int b){
        if(super.mouseClicked(x,y,b))return true;
        if(b==0&&x<width-118){tool.hover(x,y,width,height);tool.click(hasControlDown());return true;}return false;
    }
    @Override public boolean mouseDragged(double x,double y,int b,double dx,double dy){
        if(b==0&&tool.lifting){tool.lift(-dy*5/height);return true;}return super.mouseDragged(x,y,b,dx,dy);
    }
    @Override public boolean mouseReleased(double x,double y,int b){tool.lifting=false;return super.mouseReleased(x,y,b);}
    @Override public boolean mouseScrolled(double x,double y,double horizontal,double amount){
        if(hasControlDown()){tool.rotate(amount>0?1:-1);return true;}return super.mouseScrolled(x,y,horizontal,amount);
    }

    // The editor draws over the active world. Screen.render now calls this hook itself.
    @Override public void renderBackground(GuiGraphics graphics,int x,int y,float delta) {}
}
