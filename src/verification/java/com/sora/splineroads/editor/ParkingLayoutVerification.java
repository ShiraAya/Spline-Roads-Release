package com.sora.splineroads.editor;

import com.sora.splineroads.editor.ParkingLayout.Direction;
import com.sora.splineroads.editor.ParkingLayout.Size;
import java.util.Arrays;
import java.util.UUID;
import java.util.List;
import com.sora.splineroads.graph.Point3;

/** Independent capacity bound: r rows require at least ceil(r/2) aisles. */
public final class ParkingLayoutVerification {
    private static int capacity(int along,int across,Size size){
        along-=2;across-=2;
        int rows=0;
        while((rows+1)*size.length()+((rows+2)/2)*size.aisle()<=across)rows++;
        return rows*(along/size.width());
    }
    private static void verify(int w,int d,Size size,Direction direction){
        int x=capacity(w,d,size),z=capacity(d,w,size);
        int expected=switch(direction){case AUTO->Math.max(x,z);case X->x;case Z->z;};
        ParkingLayout p;
        try{p=ParkingLayout.plan(w-21,d-31,-20,-30,size,direction);}
        catch(IllegalArgumentException failure){if(expected!=0)throw failure;return;}
        if(expected==0||expected!=p.count()||!p.equals(ParkingLayout.plan(-20,-30,w-21,d-31,size,direction)))
            throw new AssertionError("capacity or drag order "+p);
        if(p.x()< -20||p.z()< -30||p.x()+p.widthX()>w-20||p.z()+p.widthZ()>d-30)
            throw new AssertionError("overflow "+p);
        int[] strips=new int[p.depth()];
        if(p.span()!=2+p.columns()*size.width())throw new AssertionError("missing side margins");
        strips[0]=strips[strips.length-1]=1;
        for(var row:p.rows()){
            int aisle=row.opensForward()?row.start()+size.length():row.start()-size.aisle();
            if(!p.aisles().contains(aisle))throw new AssertionError("blocked row "+p);
            for(int i=0;i<size.length();i++)strips[row.start()+i]++;
        }
        for(int aisle:p.aisles())for(int i=0;i<size.aisle();i++)strips[aisle+i]++;
        if(Arrays.stream(strips).anyMatch(n->n!=1))throw new AssertionError("gap or overlap "+p);
    }
    private static void checkPaint(Size size,int rows){
        int w=size.width()*3+2,d=rows*size.length()+((rows+1)/2)*size.aisle()+2;
        var p=ParkingLayout.plan(0,0,w-1,d-1,size,Direction.X);
        int stops=0;
        for(int v=0;v<d;v++)for(int u=0;u<w;u++){
            var c=p.cell(u,v);
            if(c.side()!=0&&p.cell(u+c.side(),v).side()!=-c.side())throw new AssertionError("half side");
            if(c.back()!=0&&p.cell(u,v+c.back()).back()!=-c.back())throw new AssertionError("half back");
            if(c.aisle()&&(c.side()!=0||c.back()!=0||c.stop()!=ParkingLayout.Stop.NONE))throw new AssertionError("blocked");
            if(c.stop()!=ParkingLayout.Stop.NONE){
                if(c.back()==0)throw new AssertionError("stop outside bay");
                stops+=switch(c.stop()){case CENTRE->16;case LEFT_CAP,RIGHT_CAP->5;default->13;};
            }
        }
        if(stops!=26*p.count())throw new AssertionError("wrong stop size");
        for(var row:p.rows())for(int u=1;u<w-1;u++){
            int back=row.start()+(row.opensForward()?0:size.length()-1);
            if(p.cell(u,back).back()!=(row.opensForward()?-1:1))throw new AssertionError("missing back");
            for(int v=row.start();v<row.start()+size.length();v++){
                int i=(u-1)%size.width();
                if(p.cell(u,v).side()!=(i==0?-1:i==size.width()-1?1:0))throw new AssertionError("missing side");
            }
        }
    }
    private static void edges(){
        var pad=new RoadAccess.Parking(UUID.randomUUID(),new ParkingLayout.Bounds(0,0,28,32),64,0,List.of());
        var right=new RoadAccess.Parking(UUID.randomUUID(),new ParkingLayout.Bounds(30,0,28,32),64,0,List.of());
        var one=List.of(pad);var start=new Point3(-46,64,11);
        var end=new Point3(0,64,11);
        if(!RoadAccess.snap(one,new Point3(2.49,64,11),2,start).equals(end))throw new AssertionError("inside edge");
        if(!RoadAccess.snap(one,new Point3(-1.6,64,11),2,new Point3(-28,64,-8)).equals(end))
            throw new AssertionError("diagonal");
        for(var p:List.of(new Point3(2.51,64,11),new Point3(-.2,65,11),new Point3(-.3,64,1.95)))
            if(!RoadAccess.snap(one,p,2,start).equals(p))throw new AssertionError("false positive "+p);
        var parallel=new Point3(-.2,64,12);
        if(!RoadAccess.snap(one,parallel,2,new Point3(-.2,64,-20)).equals(parallel))throw new AssertionError("parallel");
        for(var pads:List.of(List.of(pad,right),List.of(right,pad))){
            var middle=new Point3(29,64,11);
            if(!RoadAccess.snap(pads,middle,2,null).equals(middle))throw new AssertionError("ambiguous");
            if(!RoadAccess.snap(pads,new Point3(28.75,64,11),2,null).equals(new Point3(28,64,11)))throw new AssertionError("nearest");
            if(!RoadAccess.snap(pads,new Point3(28.75,64,11),2,new Point3(25,64,11)).equals(new Point3(30,64,11)))
                throw new AssertionError("interior side selected");
        }
        System.out.println("Parking edges: normal, oblique, distance, elevation, corner, parallel, competing sides checked");
    }
    public static void main(String[] args){
        edges();
        for(int width=2;width<=32;width++)for(int rows=1;rows<=6;rows++)
            checkPaint(new Size(3,width,2),rows);
        var huge=ParkingLayout.plan(-100000,-100000,100000,100000,new Size(2,2,2),Direction.X);
        if(huge.area()<=Integer.MAX_VALUE||huge.count()<=Integer.MAX_VALUE)throw new AssertionError("overflow");
        for(int w:new int[]{65,129,513})verify(w,98,new Size(5,3,6),Direction.AUTO);
        int cases=0;
        for(var size:new Size[]{new Size(2,2,2),new Size(5,3,6),new Size(6,4,4),new Size(32,32,32),new Size(3,7,4)})
            for(int w=1;w<=128;w++)for(int d=1;d<=128&&w*d<=4096;d++)
                for(var dir:Direction.values()){verify(w,d,size,dir);cases++;}
        for(int[] bad:new int[][]{{Integer.MIN_VALUE,0,Integer.MAX_VALUE,10}}){
            try{ParkingLayout.plan(bad[0],bad[1],bad[2],bad[3],new Size(5,3,6),Direction.AUTO);throw new AssertionError("oversized");}
            catch(IllegalArgumentException expected){}
        }
        System.out.println("PARKING LAYOUT PASS "+cases+" capacity, margins, paired stripes, wheel stops, reversed drags, aisle access and world bounds");
    }
}
