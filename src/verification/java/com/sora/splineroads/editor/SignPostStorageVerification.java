package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Current dev-format persistence for a sign's solid asphalt nose and display switches. */
public final class SignPostStorageVerification {
    public static int run(){
        int checks=0;
        for(int mask=0;mask<16;mask++)for(boolean hidden:List.of(false,true)){
            var legend=new GuideSigns.Legend(Map.of(GuideSigns.Field.MAIN,"目的地",GuideSigns.Field.ROUTE,"G15"),
                (mask&1)!=0,(mask&2)!=0,(mask&4)!=0,(mask&8)!=0);
            var original=new Gantries.Gantry(new UUID(9,9),new Point3(34,72,-18),5.6,Gantries.Kind.FORK,false,"","",256)
                .withRoutes(List.of(new GuideSigns.Branch("exit",1,GuideSigns.Form.DIRECT,"lane")))
                .withLegends(Map.of("exit",legend))
                .withPost(new Point3(34,72,-18),new Gantries.ForkPost(.6,.8,hidden,List.of(new Gantries.PadFace(new Point3(-2,0,-2),new Point3(2,0,2),new Point3(2,0,-2)))))
                .withPose(new FacilityTransform.Pose(new Point3(.3,.7,-.2),7));
            var copy=GraphStorage.gantry(GraphStorage.gantry(original));
            if(!copy.equals(original))throw new AssertionError("Current sign format must retain pavement triangles, pose, words and every display flag");
            checks++;
            var toggled=Gantries.visibility(copy,!hidden);
            if(!toggled.post().pavement().equals(original.post().pavement()))throw new AssertionError("Hide/show may not detach the pole");
            checks++;
        }
        var signedZero=new Gantries.Gantry(new UUID(9,10),new Point3(34,72,-18),5.6,Gantries.Kind.FORK,false,"","",256)
            .withPost(new Point3(34,72,-18),new Gantries.ForkPost(1,-0.0,false,List.of(new Gantries.PadFace(new Point3(-0.0,-.35,-0.0),new Point3(1,-0.0,-0.0),new Point3(1,0,1)))));
        if(!GraphStorage.gantry(GraphStorage.gantry(signedZero)).equals(signedZero))throw new AssertionError("Signed zero in a relative sign attachment is not stable across NBT storage");
        checks++;
        int generated=0;
        var selected=new InterchangeLayout.Options(6,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.GREEN,true);
        for(var style:InterchangeLayout.Style.values())for(double angle:List.of(0.,Math.toRadians(37)))
            for(boolean mirror:List.of(false,true))for(boolean left:List.of(false,true)){
                var plan=InterchangeLayout.place(style,new UUID(0,56),new Point3(117,57,-83),angle,mirror,style.defaultLoops(),left,selected);
                for(var road:plan.roads())for(var original:road.edge().gantries()){
                    var restored=GraphStorage.gantry(GraphStorage.gantry(original));
                    if(!restored.equals(original))throw new AssertionError("Generated sign changed after NBT storage: "+style+", mirror="+mirror+", left="+left+", angle="+angle);
                    generated++;checks++;
                }
            }
        if(generated<500)throw new AssertionError("Generated sign storage cases were not exercised");
        System.out.println("Sign current-format storage: "+checks+" checks passed");return checks;
    }
    public static void main(String[]args){run();}
    private SignPostStorageVerification(){}
}
