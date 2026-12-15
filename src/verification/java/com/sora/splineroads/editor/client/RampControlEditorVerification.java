package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadCurve;
import java.util.ArrayList;
import java.util.List;

/** Real cubic-shape invariants for authoring handles on a densely subdivided survey result. */
public final class RampControlEditorVerification {
    private static int checks;
    private static void require(boolean condition,String message){if(!condition)throw new AssertionError(message);checks++;}
    private static RoadCurve original(){return new RoadCurve(new Point3(0,56,0),new Point3(40,56,34),new Point3(80,66.4,42),new Point3(120,66.4,80));}
    private static List<RoadCurve> surveyed(RoadCurve curve){
        var parts=new ArrayList<RoadCurve>();double used=0;
        for(double end:new double[]{.005,.01,.019,.03,.049,.08,.12,.2,.31,.47,.62,.79,.85,.9,.93,.952,.968,.98,.99,.995,1}){
            var split=curve.split((end-used)/(1-used));parts.add(split.first());curve=split.second();used=end;
        }
        return parts;
    }
    private static Point3 atX(List<RoadCurve> curves,double x){
        for(var curve:curves)if(x>=curve.start().x()-1e-8&&x<=curve.end().x()+1e-8){
            double a=0,b=1;for(int j=0;j<48;j++){double middle=(a+b)/2;if(curve.at(middle).x()<x)a=middle;else b=middle;}
            return curve.at((a+b)/2);
        }
        throw new AssertionError("No edited span at x="+x);
    }
    private static void sameShape(List<RoadCurve> actual,RoadCurve expected){
        for(int i=0;i<=240;i++)require(atX(actual,i*.5).distance(expected.at(i/240.0))<1e-8,"insertion refitted the surveyed curve at "+i);
    }
    private static void continuous(List<RoadCurve> curves){
        for(int i=1;i<curves.size();i++){
            var a=curves.get(i-1);var b=curves.get(i);
            require(a.end().distance(b.start())<1e-8,"drag left an internal curve gap");
            var u=a.tangent(1);var v=b.tangent(0);double lu=u.distance(new Point3(0,0,0)),lv=v.distance(new Point3(0,0,0));
            if(lu>1e-10&&lv>1e-10)require(u.mul(1/lu).distance(v.mul(1/lv))<1e-7,"drag kinked a hidden survey subdivision");
        }
    }
    public static int run(){
        checks=0;var source=original();var editor=new RampControlEditor(surveyed(source),List.of());
        require(editor.points().isEmpty(),"automatic nodes became visible user points");
        var first=editor.add(source.at(.43));require(first.created()&&first.index()==0&&editor.points().size()==1,"one click must create exactly one control");
        sameShape(editor.curves(),source);
        var same=editor.add(editor.points().get(0));require(!same.created()&&editor.points().size()==1,"selecting a control added another one");
        var second=editor.add(source.at(.72));require(second.created()&&editor.points().size()==2,"second click must create exactly one more control");
        var upstream=editor.add(source.at(.18));require(upstream.index()==0&&editor.points().size()==3,"upstream control did not preserve route order");
        sameShape(editor.curves(),source);
        var before=editor.curves();var controls=editor.points();var raised=controls.get(1).add(new Point3(0,2.125,6));
        editor.move(1,raised);var after=editor.curves();
        require(editor.points().get(1).distance(raised)<1e-8,"selected control did not reach its requested XYZ");
        require(editor.points().get(0).equals(controls.get(0))&&editor.points().get(2).equals(controls.get(2)),"drag moved another player control");
        require(after.get(0).equals(before.get(0))&&after.get(after.size()-1).equals(before.get(before.size()-1)),"drag moved a fixed lane mouth");
        require(after.get(0).tangent(0).equals(before.get(0).tangent(0))&&after.get(after.size()-1).tangent(1).equals(before.get(before.size()-1).tangent(1)),"drag changed a mouth tangent");
        require(atX(after,48).distance(atX(before,48))>.1,"dense hidden nodes pinned the curve next to the moved point");
        continuous(after);
        var accepted=new RampControlEditor(after,editor.points());
        require(accepted.points().size()==3,"server preview regenerated extra player controls");
        for(int i=0;i<3;i++)require(accepted.points().get(i).distance(editor.points().get(i))<1e-8,"server preview changed an authored XYZ");
        accepted.remove(1);
        require(accepted.points().size()==2,"deletion removed another authored point");
        boolean staleRejected=false;try{accepted.curves();}catch(IllegalStateException expected){staleRejected=true;}
        require(staleRejected,"deletion retained the deleted bend as reusable hidden geometry");
        var single=new RampControlEditor(surveyed(source),List.of());single.add(source.at(.5));
        var saved=single.curves();single.move(0,single.points().get(0).add(new Point3(0,3,0)));
        require(single.curves().get(0).start().equals(saved.get(0).start())&&single.curves().get(single.curves().size()-1).end().equals(saved.get(saved.size()-1).end()),"single handle moved lane endpoints");
        require(single.curves().get(0).tangent(0).distance(saved.get(0).tangent(0))<1e-8&&single.curves().get(single.curves().size()-1).tangent(1).distance(saved.get(saved.size()-1).tangent(1))<1e-8,"single handle changed entry/exit slope");
        continuous(single.curves());
        checks+=Fix16RampControlStateVerification.run();
        return checks;
    }
    public static void main(String[] args){System.out.println("RampControlEditorVerification: "+run()+" checks passed");}
}
