package com.sora.splineroads.editor.client;

import com.sora.splineroads.SplineTools;
import com.sora.splineroads.editor.EditorNetwork;
import com.sora.splineroads.graph.SignText;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.bus.api.*;
import net.neoforged.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

/** A small world-side editor, independent of the road camera and construction interface. */
@net.neoforged.fml.common.EventBusSubscriber(modid="splineroads",value=Dist.CLIENT)
public final class SignTextScreen extends Screen {
    private static long requestSequence,openingRequest,openingUntil;
    private final UUID token;
    private final List<SignText.Field> fields;
    private final Map<String,String> values=new LinkedHashMap<>();
    private int page,rows=1,left,top,panelWidth,panelHeight;
    private boolean waiting;
    private String status="只修改文字 · 保存后可在道路编辑器撤销";
    private SignTextScreen(CompoundTag reply){
        super(Component.literal(reply.getString("Title")));token=reply.getUUID("Token");
        var entries=new ArrayList<SignText.Field>();
        for(var item:reply.getList("Fields",Tag.TAG_COMPOUND)){
            var row=(CompoundTag)item;var field=new SignText.Field(row.getString("Key"),row.getString("Label"),row.getString("Value"),row.getInt("Limit"));
            entries.add(field);values.put(field.key(),field.value());
        }
        fields=List.copyOf(entries);
    }
    @SubscribeEvent(priority=EventPriority.HIGH)
    public static void use(InputEvent.InteractionKeyMappingTriggered event){
        var mc=Minecraft.getInstance();
        if(!event.isUseItem()||event.getHand()!=InteractionHand.MAIN_HAND||mc.screen!=null||mc.player==null
                ||!mc.player.getMainHandItem().is(SplineTools.TEXT_TOOL.get()))return;
        event.setCanceled(true);event.setSwingHand(false);
        long now=net.minecraft.Util.getMillis();if(openingRequest!=0&&now<openingUntil)return;
        openingRequest=++requestSequence;openingUntil=now+30_000;
        var message=EditorNetwork.message("openSignText");message.putLong("Request",openingRequest);EditorNetwork.send(message);
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event){openingRequest=0;openingUntil=0;}
    static boolean receive(CompoundTag reply){
        if(!reply.getBoolean("SignTextReply"))return false;
        var mc=Minecraft.getInstance();if(mc.player==null)return true;
        if(reply.getBoolean("SignTextOpening")){
            if(reply.getLong("Request")!=openingRequest)return true;
            openingRequest=0;openingUntil=0;
        }
        if(reply.getBoolean("SignTextOpen")){
            if(mc.screen==null&&mc.player.getMainHandItem().is(SplineTools.TEXT_TOOL.get()))mc.setScreen(new SignTextScreen(reply));
            return true;
        }
        if(reply.getBoolean("SignTextCanceled"))return true;
        if(mc.screen instanceof SignTextScreen screen&&(!reply.hasUUID("Token")||screen.token.equals(reply.getUUID("Token")))){
            if(reply.getBoolean("SignTextSaved")){mc.setScreen(null);mc.player.displayClientMessage(Component.literal(reply.getString("Text")),true);}
            else{screen.waiting=false;screen.status=reply.getString("Text");screen.rebuildWidgets();}
        }else if(reply.contains("Text"))mc.player.displayClientMessage(Component.literal(reply.getString("Text")),true);
        return true;
    }
    @Override protected void init(){
        panelWidth=Math.min(560,Math.max(240,width-24));panelHeight=Math.min(408,Math.max(170,height-24));
        left=(width-panelWidth)/2;top=(height-panelHeight)/2;
        rows=Math.max(1,(panelHeight-116)/43);page=Math.min(page,Math.max(0,(fields.size()-1)/rows));
        for(int i=0;i<rows&&page*rows+i<fields.size();i++){
            var field=fields.get(page*rows+i);var box=new EditBox(font,left+16,top+61+i*43,panelWidth-32,20,Component.literal(field.label()));
            box.setMaxLength(field.limit()*2);box.setValue(values.get(field.key()));
            box.setFilter(s->s.codePointCount(0,s.length())<=field.limit()&&s.codePoints().noneMatch(Character::isISOControl));
            box.setResponder(v->values.put(field.key(),v));box.setEditable(!waiting);addRenderableWidget(box);
            if(i==0)setInitialFocus(box);
        }
        int bottom=top+panelHeight-30;
        if(fields.size()>rows){
            var previous=Button.builder(Component.literal("‹"),b->{page--;rebuildWidgets();}).bounds(left+16,bottom,26,20).build();
            previous.active=page>0&&!waiting;addRenderableWidget(previous);
            var next=Button.builder(Component.literal("›"),b->{page++;rebuildWidgets();}).bounds(left+86,bottom,26,20).build();
            next.active=(page+1)*rows<fields.size()&&!waiting;addRenderableWidget(next);
        }
        var save=Button.builder(Component.literal(waiting?"保存中…":"保存"),b->save()).bounds(left+panelWidth-172,bottom,74,20).build();
        save.active=!waiting;addRenderableWidget(save);
        addRenderableWidget(Button.builder(Component.literal("取消"),b->onClose()).bounds(left+panelWidth-90,bottom,74,20).build());
    }
    private void save(){
        if(waiting)return;
        try{
            var changed=new LinkedHashMap<String,String>();
            for(var field:fields)if(!field.value().equals(values.get(field.key())))changed.put(field.key(),values.get(field.key()));
            var valid=SignText.validate(fields,changed);var msg=EditorNetwork.message("saveSignText");var words=new CompoundTag();
            valid.forEach(words::putString);msg.put("Words",words);msg.putUUID("Token",token);
            waiting=true;status="正在保存文字…";rebuildWidgets();EditorNetwork.send(msg);
        }catch(IllegalArgumentException bad){status=bad.getMessage();}
    }
    @Override public boolean keyPressed(int key,int scan,int modifiers){
        if((key==GLFW.GLFW_KEY_ENTER||key==GLFW.GLFW_KEY_KP_ENTER)&&hasControlDown()){save();return true;}
        return super.keyPressed(key,scan,modifiers);
    }
    @Override public void onClose(){
        var msg=EditorNetwork.message("cancelSignText");msg.putUUID("Token",token);EditorNetwork.send(msg);minecraft.setScreen(null);
    }
    @Override public boolean isPauseScreen(){return false;}
    @Override public void renderBackground(GuiGraphics graphics, int x, int y, float delta) {}

    @Override public void render(GuiGraphics g,int mouseX,int mouseY,float partialTick){
        super.renderBackground(g,mouseX,mouseY,partialTick);g.fill(left,top,left+panelWidth,top+panelHeight,0xf0203037);
        g.fill(left,top,left+panelWidth,top+2,0xff66c8df);
        g.drawString(font,Component.literal("文字工具 · ").append(title),left+16,top+15,0xffe6eff2,false);
        g.drawString(font,"Ctrl + Enter 保存",left+16,top+31,0xffaabcc3,false);
        for(int i=0;i<rows&&page*rows+i<fields.size();i++)
            g.drawString(font,fields.get(page*rows+i).label(),left+16,top+49+i*43,0xffd0dfe4,false);
        g.drawString(font,font.plainSubstrByWidth(status,panelWidth-32),left+16,top+panelHeight-47,0xff9ed6e4,false);
        if(fields.size()>rows)g.drawCenteredString(font,(page+1)+"/"+((fields.size()+rows-1)/rows),left+64,top+panelHeight-24,0xffe6eff2);
        super.render(g,mouseX,mouseY,partialTick);
    }
}
