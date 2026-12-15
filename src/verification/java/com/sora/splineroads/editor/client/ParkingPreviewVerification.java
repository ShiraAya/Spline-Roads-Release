package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.ParkingLayout;

/** Compare the area, paint and aisle coverage of the batched preview to each logical tile. */
public final class ParkingPreviewVerification {
    private static int tiles;
    private static int verify(ParkingLayout lot,boolean stops,int u,int v){
        var revision=ParkingPreview.build(lot,stops,u,v);
        if(!revision.covers(lot,stops,u+16,v-16)||revision.covers(lot,!stops,u,v)||revision.covers(lot,stops,u+17,v))
            throw new AssertionError("preview invalidation");
        int size=Math.toIntExact(lot.area());
        double[] surface=new double[size],paint=new double[size],aisle=new double[size],stop=new double[size];
        for(var f:revision.faces()){
            if(f.x()<0||f.z()<0||f.endX()>lot.span()||f.endZ()>lot.depth())throw new AssertionError(f);
            for(int i=(int)f.x();i<f.endX();i++)for(int j=(int)f.z();j<f.endZ();j++){
                int k=i*lot.depth()+j;
                double coverage=(Math.min(i+1,f.endX())-Math.max(i,f.x()))*(Math.min(j+1,f.endZ())-Math.max(j,f.z()));
                surface[k]+=coverage;
                if(f.ink()==ParkingPreview.PAINT)paint[k]+=coverage;
                else if(f.ink()==ParkingPreview.DRIVE)aisle[k]+=coverage;
                else if(f.ink()!=ParkingPreview.GROUND)stop[k]+=coverage;
            }
        }
        for(int i=0;i<lot.span();i++)for(int j=0;j<lot.depth();j++){
            var cell=lot.cell(i,j);int k=i*lot.depth()+j;
            boolean visible=i>=u-112&&i<u+112&&j>=v-112&&j<v+112;
            double line=1.25/16;
            double blank=(cell.side()==0?1:1-line)*(cell.back()==0?1:1-line);
            if(surface[k]!=1||paint[k]!=(visible?1-blank:0)||aisle[k]!=(visible&&cell.aisle()?blank:0)
                ||(stop[k]>0)!=(visible&&stops&&cell.stop()!=ParkingLayout.Stop.NONE))
                throw new AssertionError("preview tile "+i+","+j+" "+cell+" "+surface[k]+" "+paint[k]+" "+aisle[k]+" "+stop[k]);
            tiles++;
        }
        return revision.faces().size();
    }
    public static void main(String[] args){
        for(var direction:ParkingLayout.Direction.values())for(int width:new int[]{2,3,4,5,8}){
            var lot=ParkingLayout.plan(-66,-22,65,20,new ParkingLayout.Size(5,width,6),direction);
            int count=verify(lot,false,lot.span()/2,lot.depth()/2);
            if(width==3&&direction==ParkingLayout.Direction.AUTO){
                // The 16.4 overlay emitted ground per cell and one quad for each painted edge.
                long old=lot.area();
                for(int i=0;i<lot.span();i++)for(int j=0;j<lot.depth();j++){
                    var tile=lot.cell(i,j);
                    old+=(tile.side()==0?0:1)+(tile.back()==0?0:1);
                }
                if(count>=old)throw new AssertionError("no batching");
                System.out.println("Preview "+lot.count()+" stalls, "+lot.area()+" tiles, "+old+" -> "+count+" quads");
            }
            verify(lot,true,lot.span()/2,lot.depth()/2);
            verify(lot,true,lot.span(),lot.depth());
            verify(lot,false,-300,-300);
        }
        System.out.println("Parking preview coverage passed for "+tiles+" tiles");
    }
}
