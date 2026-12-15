package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.ParkingLayout;
import java.util.ArrayList;
import java.util.List;

/** Detached geometry only. Adjacent equal tiles along a stall share a quad.
 * Keep the half-lines at both apron edges and clip stops to their own tiles. */
record ParkingPreview(ParkingLayout lot,boolean stops,int u,int v,List<Rect> faces){
    static final int GROUND=0,DRIVE=1,PAINT=2;
    private static final int[] STOP_EDGES={-13,-9,-3,3,9,13};
    record Rect(float x,float z,float endX,float endZ,int ink){}
    boolean covers(ParkingLayout layout,boolean bumpers,int cu,int cv){
        return layout==lot&&bumpers==stops&&Math.abs(cu-u)<=16&&Math.abs(cv-v)<=16;
    }
    static ParkingPreview build(ParkingLayout lot,boolean stops,int cu,int cv){
        var faces=new ArrayList<Rect>();
        int u0=Math.min(lot.span(),Math.max(0,cu-112)),u1=Math.max(0,Math.min(lot.span(),cu+112));
        int v0=Math.min(lot.depth(),Math.max(0,cv-112)),v1=Math.max(0,Math.min(lot.depth(),cv+112));
        add(faces,0,0,lot.span(),v0,GROUND);add(faces,0,v1,lot.span(),lot.depth(),GROUND);
        add(faces,0,v0,u0,v1,GROUND);add(faces,u1,v0,lot.span(),v1,GROUND);
        float line=1.25f/16;
        for(int x=u0;x<u1;x++){
            int z=v0;
            while(z<v1){
                var cell=lot.cell(x,z);int end=z+1;
                if(cell.back()==0)while(end<v1&&cell.equals(lot.cell(x,end)))end++;
                float left=cell.side()<0?x+line:x,right=cell.side()>0?x+1-line:x+1;
                float low=cell.back()<0?z+line:z,high=cell.back()>0?end-line:end;
                add(faces,x,z,x+1,low,PAINT);add(faces,x,high,x+1,end,PAINT);
                add(faces,x,low,left,high,PAINT);add(faces,right,low,x+1,high,PAINT);
                if(stops&&cell.stop()!=ParkingLayout.Stop.NONE){
                    int column=(x-ParkingLayout.RIM)%lot.size().width();
                    float center=x-column+lot.size().width()*.5f;
                    float a=z+.375f,b=z+.625f,last=left;
                    add(faces,left,low,right,a,GROUND);add(faces,left,b,right,high,GROUND);
                    for(int i=0;i<STOP_EDGES.length;i++){
                        float next=Math.min(right,center+STOP_EDGES[i]/16f);
                        add(faces,last,a,next,b,i==0?GROUND:i%2==1?0xff12151b:0xffffc529);
                        last=Math.max(last,next);
                    }
                    add(faces,last,a,right,b,GROUND);
                }else add(faces,left,low,right,high,cell.aisle()?DRIVE:GROUND);
                z=end;
            }
        }
        return new ParkingPreview(lot,stops,cu,cv,List.copyOf(faces));
    }
    private static void add(List<Rect> faces,float x,float z,float endX,float endZ,int ink){
        if(endX>x&&endZ>z)faces.add(new Rect(x,z,endX,endZ,ink));
    }
}
