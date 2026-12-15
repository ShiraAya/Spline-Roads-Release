package com.sora.splineroads.graph;

import java.util.*;

/** Editable toll and service artwork in one shared, exact two-dimensional layout.
 * The same triangles and text boxes are used by live previews and installed signs. */
public final class AdvanceSigns {
    public enum Payment {
        BOTH("ETC + 人工"), ETC("仅 ETC"), MANUAL("仅人工");
        public final String label;
        Payment(String label){this.label=label;}
        public Payment next(){return values()[(ordinal()+1)%values().length];}
    }
    public enum Service {
        FUEL(1,"加油"), FOOD(2,"餐厅"), COFFEE(4,"自动餐厅"), INFORMATION(8,"指引窗口");
        public final int bit;public final String label;
        Service(int bit,String label){this.bit=bit;this.label=label;}
    }
    public record Options(Payment payment,String distance,int services,boolean leftTraffic){
        public static final Options DEFAULT=new Options(Payment.BOTH,"1 km",0,false);
        public Options{
            Objects.requireNonNull(payment);distance=Gantries.Gantry.check(distance);
            if(distance.codePointCount(0,distance.length())>24)throw new IllegalArgumentException("预告距离最多 24 个字符");
            if(services<0||(services&~15)!=0)throw new IllegalArgumentException("服务项目无效");
        }
        public boolean has(Service service){return (services&service.bit)!=0;}
        public Options withPayment(Payment value){return new Options(value,distance,services,leftTraffic);}
        public Options withDistance(String value){return new Options(payment,value,services,leftTraffic);}
        public Options toggle(Service value){return new Options(payment,distance,services^value.bit,leftTraffic);}
        public Options withTraffic(boolean value){return new Options(payment,distance,services,value);}
        public int iconCount(){return 1+Integer.bitCount(services);}
    }
    public record Vertex(double x,double y){}
    public record Triangle(Vertex a,Vertex b,Vertex c,int color,double depth){}
    public record Word(String text,double x,double y,double width,double height,int color){}
    public record Artwork(double width,double height,List<Triangle> triangles,List<Word> words){
        public Artwork{triangles=List.copyOf(triangles);words=List.copyOf(words);}
    }
    public static final int WHITE=0xf9fcf5,GREEN=0x007c68,TOLL_GREEN=0x007638,YELLOW=0xffe500,BLACK=0x050806;
    public static boolean kind(Gantries.Kind value){return value==Gantries.Kind.TOLL_ADVANCE||value==Gantries.Kind.SERVICE_AREA;}
    public static double width(Gantries.Kind kind,Options options){
        return kind==Gantries.Kind.TOLL_ADVANCE?5.6:2.8+1.05*(options.iconCount()-1);
    }
    public static double height(Gantries.Kind kind){return kind==Gantries.Kind.TOLL_ADVANCE?4.6:3.4;}
    public static boolean leftTraffic(CrossSection profile){
        var lanes=LaneTapers.lanes(profile);
        double forward=lanes.stream().filter(l->l.flow()==CrossSection.Flow.FORWARD).mapToDouble(LaneTapers.Lane::center).average().orElse(0);
        double reverse=lanes.stream().filter(l->l.flow()==CrossSection.Flow.REVERSE).mapToDouble(LaneTapers.Lane::center).average().orElse(0);
        return forward<reverse-.01;
    }
    public static Artwork artwork(Gantries.Kind kind,Options options,String main,String sub){
        if(!kind(kind))throw new IllegalArgumentException("不是预告标牌");
        double width=width(kind,options),height=height(kind);var pen=new Pen();var words=new ArrayList<Word>();
        double left=-width/2+.10,right=width/2-.10;
        int green=kind==Gantries.Kind.TOLL_ADVANCE?TOLL_GREEN:GREEN;
        pen.rect(left,.10,right,height-.10,green,-.535);
        if(kind==Gantries.Kind.TOLL_ADVANCE){
            pen.rect(left,1.35,right,height-.10,YELLOW,-.538);
            pen.rect(left,1.29,right,1.35,WHITE,-.540);
            if(options.payment()!=Payment.MANUAL){
                double cx=options.payment()==Payment.BOTH?-1.31:0;
                etc(pen,cx,2.09,2.25,2.02);
                words.add(new Word("ETC",cx,1.87,2.0,.51,BLACK));
            }
            if(options.payment()!=Payment.ETC)manual(pen,options.payment()==Payment.BOTH?1.27:0,1.73,2.32,2.47);
            words.add(new Word("收费站",-1.02,.71,2.85,.72,WHITE));
            words.add(new Word(options.distance(),1.65,.66,1.70,.62,WHITE));
        }else{
            double divider=1.47,arrowWidth=1.35,arrowSide=options.leftTraffic()?-1:1;
            double arrowCenter=arrowSide*(width/2-.10-arrowWidth/2);
            double textLeft=options.leftTraffic()?left+arrowWidth+.055:left;
            double textRight=options.leftTraffic()?right:right-arrowWidth-.055;
            pen.rect(textLeft,.10,textRight,divider,WHITE,-.538);
            pen.rect(left,divider,right,divider+.06,WHITE,-.539);
            double cx=(textLeft+textRight)/2,available=textRight-textLeft-.18;
            words.add(new Word(main,cx,.98,available,.57,GREEN));
            words.add(new Word(sub,cx,.44,available,.34,GREEN));
            pen.arrow(arrowCenter-arrowSide*.36,.34,arrowCenter+arrowSide*.39,1.14,.19,.40,WHITE);
            int count=options.iconCount();double stride=(width-.30)/count;
            var icons=new ArrayList<Service>();icons.add(null);for(var service:Service.values())if(options.has(service))icons.add(service);
            for(int i=0;i<count;i++){
                double x=-width/2+.15+stride*(i+.5),iconWidth=Math.min(1.14,stride*.82);
                var service=icons.get(i);var icon=new Icon(pen,x-iconWidth/2,1.74,iconWidth,1.34,WHITE,GREEN);
                if(service==null)parking(icon);else switch(service){
                    case FUEL -> fuel(icon);case FOOD -> food(icon);case COFFEE -> coffee(icon);case INFORMATION -> information(icon);
                }
            }
        }
        return new Artwork(width,height,pen.triangles,words);
    }
    private static void parking(Icon p){
        p.poly(.11,0,.29,0,.29,.38,.56,.38,.75,.43,.85,.57,.85,.82,.76,.96,.57,1,.11,1);
        p.cut(.29,.56,.56,.56,.66,.61,.66,.77,.60,.84,.29,.84);
    }
    private static void fuel(Icon p){
        p.poly(.29,.03,.74,.03,.74,.88,.68,.98,.36,.98,.29,.88);
        p.cut(.37,.65,.65,.65,.65,.82,.37,.82);
        p.rect(.24,0,.80,.06);
        p.stroke(.29,.70,.18,.64,.065);p.stroke(.18,.64,.11,.50,.065);p.stroke(.11,.50,.10,.22,.065);
        p.stroke(.10,.22,.16,.16,.065);p.stroke(.16,.16,.22,.20,.065);p.stroke(.22,.20,.22,.72,.065);
        p.poly(.16,.69,.29,.69,.29,.81,.24,.81,.24,.74,.16,.74);
    }
    private static void food(Icon p){
        p.poly(.19,.02,.31,.02,.31,.48,.42,.66,.40,.98,.35,1,.32,.75,.29,.98,.25,1,.22,.75,.19,.98,.15,1,.12,.72,.12,.65,.19,.48);
        p.poly(.69,.02,.83,.02,.83,1,.75,.96,.65,.73,.60,.57,.60,.43,.69,.38);
    }
    private static void coffee(Icon p){
        p.poly(.12,.67,.80,.67,.75,.42,.65,.25,.55,.19,.34,.19,.25,.25,.17,.42);
        p.poly(.75,.67,.95,.67,.93,.52,.85,.40,.73,.35,.70,.45,.81,.48,.85,.57,.76,.57);
        p.poly(.06,.12,.93,.12,.83,.03,.17,.03);
    }
    private static void information(Icon p){
        p.disc(.50,.84,.145);p.poly(.26,.63,.62,.63,.62,.14,.67,.08,.79,.06,.79,.01,.20,.01,.20,.06,.33,.09,.36,.14,.36,.52,.26,.56);
    }
    private static void etc(Pen pen,double center,double y,double w,double h){
        int first=pen.triangles.size();
        var p=new Icon(pen,center-w/2,y,w,h,BLACK,YELLOW);
        p.poly(.01,.18,.03,.36,.10,.42,.21,.58,.36,.64,.59,.64,.74,.49,.91,.43,.99,.32,.98,.18,.86,.15,.19,.15);
        p.cut(.23,.48,.30,.57,.41,.59,.42,.47);
        p.cut(.46,.47,.45,.59,.58,.59,.70,.47);
        for(double x:new double[]{.22,.80}){p.disc(x,.18,.125);p.circle(x,.18,.070,YELLOW);}
        p.arc(.64,.66,.13,.05,1.34,.020);p.arc(.64,.66,.24,.05,1.34,.020);p.arc(.64,.66,.35,.05,1.34,.020);
        pen.centerInk(first,BLACK,center);
    }
    private static void manual(Pen pen,double center,double y,double w,double h){
        // The booth-to-cash envelope is .03..1.03, so centre the printed
        // pictogram itself rather than its construction coordinate origin.
        var p=new Icon(pen,center-w*.53,y,w,h,BLACK,YELLOW);
        p.rect(.03,.02,.11,.98);p.rect(.03,.91,.80,.98);p.rect(.72,.74,.80,.98);p.rect(.03,.02,.80,.09);
        p.disc(.38,.66,.113);
        p.poly(.19,.14,.19,.40,.21,.48,.27,.50,.48,.50,.55,.45,.62,.36,.78,.36,.83,.32,.83,.26,.77,.25,.59,.28,.48,.37,.48,.14);
        p.rect(.89,.31,1.03,.40);
    }
    private static final class Icon{
        final Pen p;final double x,y,w,h;final int ink,bg;
        Icon(Pen p,double x,double y,double w,double h,int ink,int bg){this.p=p;this.x=x;this.y=y;this.w=w;this.h=h;this.ink=ink;this.bg=bg;}
        void poly(double... v){polygon(ink,v);}
        void cut(double... v){polygon(bg,v);}
        void polygon(int color,double... v){double[] points=v.clone();for(int i=0;i<points.length;i+=2){points[i]=x+points[i]*w;points[i+1]=y+points[i+1]*h;}p.poly(color,color==bg?-.554:-.548,points);}
        void rect(double a,double b,double c,double d){poly(a,b,c,b,c,d,a,d);}
        void disc(double a,double b,double r){circle(a,b,r,ink);}
        void circle(double a,double b,double r,int color){p.ellipse(x+a*w,y+b*h,r*w,r*h,color,color==bg?-.554:-.548);}
        void stroke(double a,double b,double c,double d,double thick){p.stroke(x+a*w,y+b*h,x+c*w,y+d*h,thick*Math.min(w,h),ink,-.548);}
        void arc(double cx,double cy,double radius,double from,double to,double thick){
            for(int i=0;i<18;i++){double a=from+(to-from)*i/18,b=from+(to-from)*(i+1)/18;stroke(cx+radius*Math.cos(a),cy+radius*Math.sin(a),cx+radius*Math.cos(b),cy+radius*Math.sin(b),thick);}
        }
    }
    private static final class Pen{
        final List<Triangle> triangles=new ArrayList<>();
        void centerInk(int first,int ink,double center){
            double lo=Double.POSITIVE_INFINITY,hi=Double.NEGATIVE_INFINITY;
            for(int i=first;i<triangles.size();i++){var t=triangles.get(i);if(t.color!=ink)continue;
                lo=Math.min(lo,Math.min(t.a.x,Math.min(t.b.x,t.c.x)));hi=Math.max(hi,Math.max(t.a.x,Math.max(t.b.x,t.c.x)));}
            double offset=center-(lo+hi)/2;
            for(int i=first;i<triangles.size();i++){var t=triangles.get(i);triangles.set(i,new Triangle(new Vertex(t.a.x+offset,t.a.y),new Vertex(t.b.x+offset,t.b.y),new Vertex(t.c.x+offset,t.c.y),t.color,t.depth));}
        }
        void rect(double l,double b,double r,double t,int color,double depth){poly(color,depth,l,b,r,b,r,t,l,t);}
        void poly(int color,double depth,double... coordinates){
            var points=new ArrayList<Vertex>();for(int i=0;i<coordinates.length;i+=2)points.add(new Vertex(coordinates[i],coordinates[i+1]));
            double area=0;for(int i=0;i<points.size();i++){var a=points.get(i);var b=points.get((i+1)%points.size());area+=a.x*b.y-a.y*b.x;}
            if(area<0)Collections.reverse(points);
            while(points.size()>3){
                boolean clipped=false;
                for(int i=0;i<points.size();i++){
                    int previous=(i+points.size()-1)%points.size(),next=(i+1)%points.size();
                    var a=points.get(previous);var b=points.get(i);var c=points.get(next);
                    if(cross(a,b,c)<=1e-12)continue;
                    boolean occupied=false;
                    for(int j=0;j<points.size();j++)if(j!=previous&&j!=i&&j!=next){var p=points.get(j);if(cross(a,b,p)>=-1e-12&&cross(b,c,p)>=-1e-12&&cross(c,a,p)>=-1e-12){occupied=true;break;}}
                    if(occupied)continue;
                    triangles.add(new Triangle(a,b,c,color,depth));points.remove(i);clipped=true;break;
                }
                if(!clipped)throw new IllegalStateException("标牌图标轮廓不能三角化");
            }
            if(points.size()==3&&cross(points.get(0),points.get(1),points.get(2))>1e-12)triangles.add(new Triangle(points.get(0),points.get(1),points.get(2),color,depth));
        }
        private static double cross(Vertex a,Vertex b,Vertex c){return (b.x-a.x)*(c.y-a.y)-(b.y-a.y)*(c.x-a.x);}
        void ellipse(double x,double y,double rx,double ry,int color,double depth){
            var center=new Vertex(x,y);for(int i=0;i<40;i++){double a=i*Math.PI/20,b=(i+1)*Math.PI/20;triangles.add(new Triangle(center,new Vertex(x+rx*Math.cos(a),y+ry*Math.sin(a)),new Vertex(x+rx*Math.cos(b),y+ry*Math.sin(b)),color,depth));}
        }
        void stroke(double x,double y,double xx,double yy,double width,int color,double depth){
            double distance=Math.hypot(xx-x,yy-y);if(distance<1e-12)return;
            double rx=(yy-y)*width/(2*distance),ry=(x-xx)*width/(2*distance);
            poly(color,depth,x+rx,y+ry,x-rx,y-ry,xx-rx,yy-ry,xx+rx,yy+ry);
        }
        void arrow(double x,double y,double xx,double yy,double width,double head,int color){
            double distance=Math.hypot(xx-x,yy-y),dx=(xx-x)/distance,dy=(yy-y)/distance;
            double bx=xx-dx*head,by=yy-dy*head;
            stroke(x,y,bx,by,width,color,-.548);poly(color,-.548,bx-dy*head*.72,by+dx*head*.72,bx+dy*head*.72,by-dx*head*.72,xx,yy);
        }
    }
    private AdvanceSigns(){}
}
