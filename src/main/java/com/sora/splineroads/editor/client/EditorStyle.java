package com.sora.splineroads.editor.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/** Design book v0.4 UI 01. Coordinates use a 506-unit-high canvas independent of GUI scale. */
final class EditorStyle {
    private static final net.minecraft.resources.ResourceLocation FONT=net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("splineroads","editor");
    private static final class Typeface {
        static final net.minecraft.client.gui.Font INSTANCE = new net.minecraft.client.gui.Font(
            id -> Minecraft.getInstance().font.getFontSet(id.equals(net.minecraft.network.chat.Style.DEFAULT_FONT)?FONT:id), false);
    }
    static net.minecraft.client.gui.Font font(){return Typeface.INSTANCE;}
    static Component styled(String text){return Component.literal(text).withStyle(style->style.withFont(FONT));}
    static final int PANEL=0xf518282f,LINE=0xff435961,FIELD=0xff293d47,ACTIVE=0xff29586b,
        CYAN=0xff65d0ed,TEXT=0xffe8f1f3,MUTED=0xffacbdc1;
    static void box(GuiGraphics g,int x,int y,int w,int h,int color,int border){
        int radius=color==PANEL?7:4;
        // All strips share one GUI material and retain their painter order.
        g.drawManaged(() -> {
            rounded(g,x,y,w,h,border,radius);
            rounded(g,x+1,y+1,w-2,h-2,color,Math.max(1,radius-1));
        });
    }
    private static void rounded(GuiGraphics g,int x,int y,int w,int h,int color,int radius){
        radius=Math.min(radius,Math.min(w,h)/2);
        if(w<=0||h<=0)return;
        g.fill(x,y+radius,x+w,y+h-radius,color);
        for(int row=0;row<radius;row++){
            double dy=radius-row-.5;
            int inset=(int)Math.round(radius-Math.sqrt(radius*radius-dy*dy));
            g.fill(x+inset,y+row,x+w-inset,y+row+1,color);
            g.fill(x+inset,y+h-row-1,x+w-inset,y+h-row,color);
        }
    }
    static void fitLabel(GuiGraphics g,String text,int x,int y,int width,float preferred,int color){
        if(width<=0||text.isEmpty())return;
        label(g,text,x,y,Math.min(preferred,(float)width/Math.max(1,font().width(text))),color);
    }
    /** Keep a field name and its unit in one measured run inside that field's column. */
    static void fieldCaption(GuiGraphics g,String name,String unit,int x,int y,int width){
        // Narrow parentheses have balanced bearings in the editor face. Full-width
        // CJK brackets leave the opening bracket crowded against the first unit glyph.
        fitLabel(g,name+" ("+unit+")",x,y,width,1.1f,MUTED);
    }
    static void label(GuiGraphics g,String text,int x,int y,float scale,int color){
        var p=g.pose();p.pushPose();p.translate(x,y,0);p.scale(scale,scale,1);
        g.drawString(Minecraft.getInstance().font,styled(text),0,0,color,false);p.popPose();
    }
    static final class BandSlot extends Button{
        private final com.sora.splineroads.graph.CrossSection.Band band;
        private final boolean selected;
        BandSlot(int x,int w,String title,com.sora.splineroads.graph.CrossSection.Band band,boolean selected,Runnable select){
            super(x,166,w,117,Component.literal(title),b->select.run(),DEFAULT_NARRATION);this.band=band;this.selected=selected;
        }
        @Override public void renderWidget(GuiGraphics g,int x,int y,float delta){
            int color=switch(band.kind()){case BUS->0xffa54c44;case CYCLE->0xff438461;case PLANTING,MEDIAN->0xff7c986f;case WALK,CURB,BARRIER,SHOULDER->0xffb0b4ac;default->0xff4d575d;};
            g.fill(getX(),getY(),getX()+width,getY()+height,selected?CYAN:0xffcad0cf);
            int margin=selected?2:1;g.fill(getX()+margin,getY()+margin,getX()+width-margin,getY()+height-margin,color);
            if(width<6)return;
            String title=getMessage().getString();var font=Minecraft.getInstance().font;
            float size=Math.min(1.8f,(width-2f)/Math.max(1,font.width(styled(title))));
            label(g,title,getX()+(int)((width-font.width(styled(title))*size)/2),getY()+43,size,TEXT);
            String meters=new java.text.DecimalFormat("0.##").format(band.width());size=Math.min(1.15f,(width-2f)/Math.max(1,font.width(styled(meters))));
            label(g,meters,getX()+(int)((width-font.width(styled(meters))*size)/2),getY()+98,size,TEXT);
        }
    }
    static final class Control extends Button {
        final boolean selected;
        private boolean leftAligned;
        private String icon="";
        Control tool(String name){icon=name;return this;}
        private void glyph(GuiGraphics g,int x,int y,int color){
            String[] rows=switch(icon){
                case "绘制" -> new String[]{"0010100","0010100","0101000","0101000","1010000","1010000","0000000"};
                case "路口" -> new String[]{"0010100","0010100","1100011","0000000","1100011","0010100","0010100"};
                case "匝道" -> new String[]{"0100010","0100100","0101000","0110000","0100000","0100000","0100000"};
                case "自动立交" -> new String[]{"0001000","0111110","0101010","1111111","0101010","0111110","0001000"};
                case "选择" -> new String[]{"1000000","1100000","1110000","1111000","1111100","1001000","0000100"};
                case "横截面" -> new String[]{"1010101","1010001","1010101","1010001","1010101","1010001","1010101"};
                case "边界 / 地形" -> new String[]{"0000000","0001000","0010100","0100010","1000001","1111111","0000000"};
                case "节点" -> new String[]{"0000000","0011100","0100010","0100010","0100010","0011100","0000000"};
                case MetroPanel.NAME -> new String[]{"0111110","1001001","1001001","1111111","1011101","0111110","0100010"};
                case "划区" -> new String[]{"0000111","0000101","1110111","1010101","1110111","1010101","1111111"};
                case ParkingPanel.NAME -> new String[]{"1111111","1001001","1001001","0000000","1001001","1001001","1111111"};
                case "植树" -> new String[]{"0001000","0011100","0111110","0011100","1111111","0001000","0001000"};
                case "标线" -> new String[]{"0100110","0100110","0100000","0100110","0100110","0100000","0100110"};
                case "设施" -> new String[]{"1111110","1000010","1111110","1000000","1000000","1000000","1000000"};
                default -> new String[0];
            };
            for(int row=0;row<rows.length;row++)for(int col=0;col<rows[row].length();col++)if(rows[row].charAt(col)=='1')
                g.fill(x+col*2,y+row*2,x+col*2+2,y+row*2+2,color);
        }
        Control alignLeft(){leftAligned=true;return this;}
        Control(int x,int y,int w,int h,String label,boolean selected,Runnable click){
            super(x,y,w,h,Component.literal(label),b->click.run(),DEFAULT_NARRATION);
            this.selected=selected;
        }
        @Override public void renderWidget(GuiGraphics g,int x,int y,float delta){
            boolean hot=active && isHoveredOrFocused();
            String label=getMessage().getString();
            if(label.equals("统一编辑模式")){EditorStyle.label(g,label,getX()+1,getY()+9,1.18f,CYAN);return;}
            if(label.startsWith("道路库")||label.startsWith("绘制属性")||label.startsWith("节点属性")){
                EditorStyle.label(g,label.replace("  ▾",""),getX()+6,getY()+7,1.72f,hot?CYAN:TEXT);
                g.fill(getX()+6,getY()+height-1,getX()+width-4,getY()+height,LINE);return;
            }
            box(g,getX(),getY(),width,height,selected?ACTIVE:FIELD,selected||hot?CYAN:LINE);
            var font=Minecraft.getInstance().font;
            if(!icon.isEmpty()&&width>=55){
                g.drawManaged(() -> glyph(g,getX()+6,getY()+(height-14)/2,selected?CYAN:TEXT));
                float size=Math.min(1.38f,(width-27f)/Math.max(1,font.width(styled(label))));
                EditorStyle.label(g,label,getX()+23,getY()+(int)((height-10*size)/2),size,TEXT);return;
            }
            int labelWidth=font.width(styled(label));
            float size=Math.min(1.45f,Math.min((width-(leftAligned?14f:6f))/Math.max(1,labelWidth),(height-4f)/12));
            int labelX=leftAligned?getX()+7:getX()+(int)((width-labelWidth*size)/2);
            EditorStyle.label(g,label,labelX,getY()+(int)((height-10*size)/2),size,active?TEXT:MUTED);
        }
    }
    private EditorStyle(){}
}
