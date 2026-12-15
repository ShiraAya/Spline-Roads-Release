package com.sora.splineroads.editor.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import java.util.List;
import java.util.UUID;

/** Pages through the same affected road IDs in the immediate preview and the construction queue. */
final class RingImpactList {
    private List<UUID> roads=List.of();
    private int page;
    boolean contains(UUID road){return roads.contains(road);}
    void clear(){roads=List.of();page=0;}
    void read(CompoundTag message){
        var next=message.getList("RingImpact",Tag.TAG_COMPOUND).stream().map(t->((CompoundTag)t).getUUID("Id")).toList();
        if(!roads.equals(next)){roads=next;page=0;}
    }
    void controls(EditorScreen screen,int x,int y){
        if(roads.size()<=4)return;
        screen.control(x,y,62,23,"上一页",false,()->{page--;screen.redraw();}).active=page>0;
        screen.control(x+66,y,62,23,"下一页",false,()->{page++;screen.redraw();}).active=(page+1)*4<roads.size();
    }
    void draw(GuiGraphics g,int x,int y){
        if(roads.isEmpty())return;
        EditorStyle.label(g,"受影响的接入路段 · "+roads.size(),x,y,1.1f,EditorStyle.CYAN);
        for(int i=page*4;i<Math.min(roads.size(),(page+1)*4);i++)
            EditorStyle.label(g,roads.get(i).toString().substring(0,8),x,y+19*(i%4+1),1.1f,EditorStyle.TEXT);
    }
}
