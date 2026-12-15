package com.sora.splineroads.graph;

import com.sora.splineroads.legacy22.RoadGeometry.V;
import com.sora.splineroads.legacy22.SmartSigns;
import com.sora.splineroads.legacy22.SmartSigns.*;
import java.util.*;

/** Inspect the actual face triangles in local sign coordinates, before paint compositing. */
public final class JunctionBoardVerification {
    private static int checks;
    private static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private static V direction(double degrees){
        double a=Math.toRadians(degrees);
        return new V(Math.sin(a),0,Math.cos(a));
    }
    private static void board(String kind,int angle,boolean left,int mask){
        boolean ring=!kind.equals("junction");
        var branches=new ArrayList<Branch>();var words=new HashMap<String,String>();
        if(ring)branches.add(new Branch("__entry__",List.of(),0,true,List.of(direction(angle+180))));
        for(int side=-1;side<=1;side++){
            if((mask&(1<<(side+1)))==0)continue;
            for(int i=0;i<3;i++){
                String id="arm:"+side+"-"+i;
                var d=direction(angle+(side==0?i*8-8:side*(i==0?45:90)));
                branches.add(new Branch(id,List.of(),side,true,List.of(d)));
                words.put(id+"/main","路名 ABC 长文本");
                words.put(id+"/sub",i==0?"Town North":"Town South");
            }
        }
        UUID road=new UUID(1,1);
        var state=State.empty(new Key(road,0,1)).layout(Mode.JUNCTION_ADVANCE,road,branches,"",kind)
                .supported(new Support(new V(0,0,0),new V(1,0,0),new V(0,0,1),left));
        var layout=SmartSigns.junctionLayout(state,k->words.getOrDefault(k,""));
        var b=layout.boards().get(0);
        int symbol=0,markers=0;
        for(var face:layout.faces()){
            if(face.points().size()!=3||face.color()!=SmartSigns.WHITE)continue;
            V tip=face.points().get(0).sub(layout.origin());
            if(Math.abs(tip.z()-SmartSigns.INK-.008)<1e-6){markers++;continue;}
            if(Math.abs(tip.z()-SmartSigns.INK-.011)>1e-6)continue;
            var base=face.points().get(1).add(face.points().get(2)).mul(.5).sub(layout.origin());
            double dx=tip.x()-base.x(),dy=tip.y()-base.y();
            int bit=Math.abs(dx)<1e-6&&dy>0?2:Math.abs(dy)<1e-6?(dx<0?1:4):0;
            check(bit!=0&&(symbol&bit)==0,"oblique, duplicate or downward exit");
            symbol|=bit;
        }
        check(symbol==mask&&markers==(ring?1:0),"exit mask or circulation marker");
        var fields=layout.fields();
        check(fields.size()==Integer.bitCount(mask)*4,"dedup must preserve distinct translations");
        for(int i=0;i<fields.size();i++){
            var f=fields.get(i);double x=f.x()-b.x();
            check(Math.abs(x)+f.width()/2<=1.42&&f.y()+f.height()/2<=1.92,"border");
            check(f.y()-f.height()/2>(Math.abs(x)<.1?1.21:.66),"arrow overlap");
            for(int j=0;j<i;j++){
                var g=fields.get(j);
                check(Math.abs(g.x()-f.x())>(g.width()+f.width())/2||Math.abs(g.y()-f.y())>(g.height()+f.height())/2,"text overlap");
            }
        }
        var empty=SmartSigns.junctionLayout(state,k->"  ");
        check(empty.fields().isEmpty()&&empty.faces().equals(layout.faces()),"empty text must retain symbols");
        check(state.branches().equals(branches)&&state.drafts().isEmpty(),"layout mutated edit state");
    }
    public static void main(String[] args){
        for(boolean left:List.of(true,false))for(int i=0;i<8;i++){
            for(int angle:new int[]{0,17,90,133,225,330})board(left?"roundabout_cw":"roundabout_ccw",angle,left,i);
            board("junction",0,left,i);
        }
        System.out.println("112 junction boards passed, "+checks+" checks");
    }
}
