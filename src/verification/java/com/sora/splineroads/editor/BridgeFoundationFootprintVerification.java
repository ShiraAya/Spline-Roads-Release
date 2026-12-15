package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;

/** Empty terrain outside a rotated pad must not be mistaken for a missing bearing. */
public final class BridgeFoundationFootprintVerification {
    public static int run(){
        int count=0;
        for(double angle:new double[]{.17,.37,Math.PI/4,1.27}){
            var at=new Point3(.25,64,.25);double rx=Math.sin(angle),rz=Math.cos(angle),width=3;
            var cells=BridgeFoundations.foundationCells(at,width,rx,rz);
            var faces=BridgePiers.post(at,width,1,rx,rz).collision();
            double half=width/2*(Math.abs(rx)+Math.abs(rz));
            int bounds=((int)Math.ceil(at.x()+half)-(int)Math.floor(at.x()-half))
                    *((int)Math.ceil(at.z()+half)-(int)Math.floor(at.z()-half));
            if(cells.isEmpty()||Math.abs(angle-Math.PI/4)<1e-8&&cells.size()>=bounds)
                throw new AssertionError("diagonal bearing still uses its enlarged world-axis rectangle");
            for(var cell:cells){
                if(faces.stream().noneMatch(f->f.heights(cell.x(),cell.z(),cell.x()+1,cell.z()+1)!=null))
                    throw new AssertionError("terrain bearing includes a cell outside its rotated geometry");
                count++;
            }
        }
        return count;
    }
    public static void main(String[] args){System.out.println("Bridge foundation footprint checks: "+run());}
    private BridgeFoundationFootprintVerification(){}
}
