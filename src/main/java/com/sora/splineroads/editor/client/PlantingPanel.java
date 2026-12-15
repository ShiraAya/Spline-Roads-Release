package com.sora.splineroads.editor.client;

import com.mojang.math.Axis;
import com.sora.splineroads.editor.*;
import com.sora.splineroads.graph.Point3;
import java.util.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.phys.Vec3;

final class PlantingPanel {
    private final EditorScreen ui;
    private final List<Point3> vertices=new ArrayList<>();
    private AreaPlanting.Species species=AreaPlanting.Species.OAK;
    private String densityText="1.25";
    private double density(){
        try{return Double.parseDouble(densityText);}catch(NumberFormatException ignored){return Double.NaN;}
    }

    PlantingPanel(EditorScreen ui){this.ui=ui;}
    void clear(){vertices.clear();}
    void click(Vec3 p,int button){
        if(ui.busy())return;
        if(button==1){if(!vertices.isEmpty())vertices.remove(vertices.size()-1);}
        else if(button==0){
            if(p==null){ui.setMessage("请点击已加载的地面");return;}
            if(vertices.size()>=AreaPlanting.MAX_VERTICES){ui.setMessage("已达到区域顶点上限");return;}
            vertices.add(new Point3(p.x,p.y,p.z));
        }
        ui.setMessage("左键添加顶点 · 右键撤回上一点");ui.redraw();
    }
    void controls(){
        int x=ui.logicalWidth()-214;
        for(var kind:AreaPlanting.Species.values()){
            int i=kind.ordinal();
            ui.control(x+i%3*64,106+i/3*29,62,25,kind.label,kind==species,()->{species=kind;ui.redraw();}).active=!ui.busy();
        }
        var field=ui.field(x,194,188,densityText,"每 100 平方米目标株数");
        field.setMaxLength(12);field.setFilter(v->v.matches("[0-9]*([.][0-9]*)?"));field.setEditable(!ui.busy());
        var plant=ui.control(x,352,92,26,"植树",true,()->{
            var msg=EditorNetwork.message("plantArea");var points=new ListTag();
            vertices.forEach(p->points.add(GraphStorage.point(p)));msg.put("Vertices",points);
            msg.putString("Species",species.name());msg.putDouble("TreesPer100",density());ui.submitPlanting(msg);
        });
        plant.active=!ui.busy()&&vertices.size()>=3&&AreaPlanting.validDensity(density());
        field.setResponder(value->{
            densityText=value;
            plant.active=!ui.busy()&&vertices.size()>=3&&AreaPlanting.validDensity(density());
        });
        ui.control(x+96,352,92,26,"清空区域",false,()->{clear();ui.redraw();}).active=!ui.busy()&&!vertices.isEmpty();
    }
    void draw(GuiGraphics g){
        float scale=ui.height/506f;
        for(int i=0;i<vertices.size();i++){
            var a=ui.project(vertices.get(i));if(a==null)continue;
            var b=ui.project(vertices.get((i+1)%vertices.size()));
            int x=(int)(a[0]/scale),y=(int)(a[1]/scale);
            if(b!=null&&vertices.size()>1){
                double dx=(b[0]-a[0])/scale,dy=(b[1]-a[1])/scale;
                var pose=g.pose();pose.pushPose();pose.translate(x,y,0);pose.mulPose(Axis.ZP.rotation((float)Math.atan2(dy,dx)));
                g.fill(0,0,(int)Math.ceil(Math.hypot(dx,dy)),1,EditorStyle.CYAN);pose.popPose();
            }
            g.fill(x-2,y-2,x+3,y+3,EditorStyle.CYAN);
        }
        int x=ui.logicalWidth()-227;
        EditorStyle.box(g,x,48,217,ui.rightPanelHeight(48),EditorStyle.PANEL,EditorStyle.LINE);
        EditorStyle.label(g,"区域植树",x+13,62,1.5f,EditorStyle.TEXT);
        EditorStyle.label(g,"树种",x+13,88,1.1f,EditorStyle.MUTED);
        EditorStyle.label(g,"每 100 平方米目标株数",x+13,172,1.1f,EditorStyle.MUTED);
        EditorStyle.label(g,"0.01 至 100 株，可输入小数",x+13,221,1.0f,AreaPlanting.validDensity(density())?EditorStyle.MUTED:0xffff847e);
        EditorStyle.fitLabel(g,"外框最多 16384 平方米，单边最多 256 米",x+13,253,188,1f,EditorStyle.MUTED);
        EditorStyle.fitLabel(g,"一次最多修改 16384 个方块",x+13,270,188,1f,EditorStyle.MUTED);
        EditorStyle.fitLabel(g,"按可种植地面计算，树冠空间不足会减量",x+13,290,188,1f,EditorStyle.MUTED);
        EditorStyle.label(g,"已绘制 "+vertices.size()+" 个顶点",x+13,323,1.1f,EditorStyle.TEXT);
    }
}
