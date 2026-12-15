package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadCurve;
import java.util.ArrayList;
import java.util.List;

/** Tests the live edit state, including hidden fitted subdivisions and a grade-change join. */
public final class Fix16RampControlStateVerification {
    private static int checks;
    private static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private static List<RoadCurve> subdivide(RoadCurve original){
        var result=new ArrayList<RoadCurve>();double used=0;
        for(double end:new double[]{.003,.012,.04,.08,.16,.24,.36,.48,.60,.73,.86,.94,.985,.997,1}){
            var cut=original.split((end-used)/(1-used));result.add(cut.first());original=cut.second();used=end;
        }
        return result;
    }
    private static void deletion(){
        var curve=RoadCurve.line(new Point3(0,64,0),new Point3(300,64,0));
        for(int removed:new int[]{0,2,4}){
            var editor=new RampControlEditor(subdivide(curve),List.of());
            for(double at:new double[]{.15,.30,.50,.70,.85})editor.add(curve.at(at));
            editor.move(removed,editor.points().get(removed).add(new Point3(0,10,8)));
            var before=editor.points();editor.remove(removed);var surviving=new ArrayList<>(before);surviving.remove(removed);
            check(editor.points().equals(surviving),"deleting a point changed surviving authored XYZ or order");
            boolean rejected=false;try{editor.curves();}catch(IllegalStateException expected){rejected=true;}
            check(rejected,"deleted deformation remains available as hidden RampPlanCurves");
            rejected=false;try{editor.move(0,editor.points().get(0).add(new Point3(0,1,0)));}catch(IllegalStateException expected){rejected=true;}
            check(rejected,"a subsequent edit reused shape data from the removed point");
            rejected=false;try{editor.add(curve.at(.43));}catch(IllegalStateException expected){rejected=true;}
            check(rejected,"adding before refit resurrected deleted hidden subdivisions");
        }
    }
    private static List<RoadCurve> graded(){
        var result=new ArrayList<RoadCurve>();
        // Coincident XZ tangents; the vertical fitter changes grade at this join.
        result.addAll(subdivide(new RoadCurve(new Point3(0,56,0),new Point3(30,56,0),new Point3(70,56,0),new Point3(100,56,0))));
        result.addAll(subdivide(new RoadCurve(new Point3(100,56,0),new Point3(130,86,0),new Point3(170,86,0),new Point3(200,86,0))));
        return result;
    }
    private static void planarContinuity(List<RoadCurve> curves){
        for(int i=1;i<curves.size();i++){
            var a=curves.get(i-1);var b=curves.get(i);check(a.end().distance(b.start())<1e-8,"drag opened a hidden subdivision gap");
            var u=a.tangent(1);var v=b.tangent(0);double au=Math.hypot(u.x(),u.z()),av=Math.hypot(v.x(),v.z());
            check(Math.hypot(u.x()/au-v.x()/av,u.z()/au-v.z()/av)<1e-7,
                    "horizontal drag kinked the plan at a fitted grade change, risking a self-overlap wedge");
        }
    }
    private static void gradeJoinDrag(){
        var source=graded();var editor=new RampControlEditor(source,List.of());editor.add(source.get(source.size()-5).end());
        var start=source.get(0);var end=source.get(source.size()-1);
        for(double delta:new double[]{.05,3,-7}){
            editor.move(0,editor.points().get(0).add(new Point3(0,0,delta)));
            planarContinuity(editor.curves());
            check(editor.curves().get(0).start().equals(start.start())&&editor.curves().get(editor.curves().size()-1).end().equals(end.end()),"drag moved a fixed lane endpoint");
            check(editor.curves().get(0).tangent(0).distance(start.tangent(0))<1e-8&&editor.curves().get(editor.curves().size()-1).tangent(1).distance(end.tangent(1))<1e-8,"drag changed host lane tangents");
        }
        var before=editor.curves();editor.move(0,editor.points().get(0).add(new Point3(0,2.125,0)));var after=editor.curves();
        for(int i=0;i<before.size();i++)for(int j=0;j<=16;j++){
            var a=before.get(i).at(j/16d);var b=after.get(i).at(j/16d);
            check(a.x()==b.x()&&a.z()==b.z(),"adjusting a control height changed its horizontal plan");
        }
    }
    public static int run(){checks=0;deletion();gradeJoinDrag();return checks;}
    public static void main(String[] args){
        checks=0;
        if(args.length==0){deletion();gradeJoinDrag();}
        else if(args[0].equals("--deletion"))deletion();
        else if(args[0].equals("--drag"))gradeJoinDrag();
        else throw new IllegalArgumentException(args[0]);
        System.out.println("Fix16RampControlStateVerification: "+checks+" checks passed");
    }
    private Fix16RampControlStateVerification(){}
}
