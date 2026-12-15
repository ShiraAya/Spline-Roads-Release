package com.sora.splineroads.graph;

import java.util.*;

/** Independent differential geometry checks for the actual selected cubic plan. */
public final class Fix16PlanGeometryVerification {
    private static int checks,scenes;
    private static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private record Scene(String name,Point3 a,Point3 b,Point3 from,Point3 to){}
    private record Measure(double turn,double absolute,double maxCurvature,double minSpeed,double longest,int majorTurns){}
    private static double cross(Point3 a,Point3 b){return a.x()*b.z()-a.z()*b.x();}
    private static double dot(Point3 a,Point3 b){return a.x()*b.x()+a.z()*b.z();}
    private static double angle(Point3 a,Point3 b){return Math.atan2(cross(a,b),dot(a,b));}
    private static double horizontal(Point3 a,Point3 b){return Math.hypot(a.x()-b.x(),a.z()-b.z());}
    private static Point3 transform(Point3 p,boolean mirror,double rotation,boolean direction){
        double x=p.x(),z=mirror?-p.z():p.z();
        return new Point3((direction?0:8192.25)+x*Math.cos(rotation)-z*Math.sin(rotation),p.y(),(direction?0:-4096.75)+x*Math.sin(rotation)+z*Math.cos(rotation));
    }
    private static Scene transform(Scene s,boolean mirror,double rotation){return new Scene(s.name()+"/"+(mirror?"mirror":"rotated"),
            transform(s.a(),mirror,rotation,false),transform(s.b(),mirror,rotation,false),transform(s.from(),mirror,rotation,true),transform(s.to(),mirror,rotation,true));}
    private static Measure measure(List<RoadCurve> curves){
        double turn=0,absolute=0,max=0,min=Double.POSITIVE_INFINITY,run=0,longest=0;int majors=0;Point3 previous=null;
        for(var c:curves)for(int i=0;i<=256;i++){
            double t=i/256d;var first=c.tangent(t);
            var second=c.in().sub(c.out().mul(2)).add(c.start()).mul(6*(1-t))
                    .add(c.end().sub(c.in().mul(2)).add(c.out()).mul(6*t));
            double speed=Math.hypot(first.x(),first.z());min=Math.min(min,speed);
            max=Math.max(max,Math.abs(cross(first,second))/(speed*speed*speed));
            if(previous!=null&&i>0){
                double a=angle(previous,first);turn+=a;absolute+=Math.abs(a);
                if(Math.abs(a)<1e-10||a*run<0){if(Math.abs(run)>Math.PI+1e-6)majors++;longest=Math.max(longest,Math.abs(run));run=0;}
                if(Math.abs(a)>=1e-10)run+=a;
            }
            previous=first;
        }
        if(Math.abs(run)>Math.PI+1e-6)majors++;longest=Math.max(longest,Math.abs(run));
        return new Measure(turn,absolute,max,min,longest,majors);
    }
    private static RampPlanGeometry.Candidate selected(Scene s,RampOptions.Connection mode){
        var plans=RampPlanGeometry.candidates(s.a(),s.b(),s.from(),s.to(),5,0,0,mode);
        check(!plans.isEmpty(),s.name()+"/"+mode+" has no plan");return plans.get(0);
    }
    private static Measure verify(Scene s,RampOptions.Connection mode,RampPlanGeometry.Candidate candidate){
        var curves=candidate.curves();check(!curves.isEmpty(),"actual selected plan is nonempty");
        check(curves.get(0).start().distance(s.a())<1e-7&&curves.get(curves.size()-1).end().distance(s.b())<1e-7,"plan fixes endpoint XYZ");
        check(Math.abs(angle(s.from(),curves.get(0).tangent(0)))<1e-8,"picked departure tangent survives planning");
        check(Math.abs(angle(s.to(),curves.get(curves.size()-1).tangent(1)))<1e-8,"picked arrival tangent survives planning");
        for(int i=1;i<curves.size();i++){
            check(curves.get(i-1).end().distance(curves.get(i).start())<1e-7,"adjacent cubic positions match");
            check(Math.abs(angle(curves.get(i-1).tangent(1),curves.get(i).tangent(0)))<1e-8,"adjacent cubic tangents match analytically");
        }
        var measured=measure(curves);
        check(measured.minSpeed()>1e-7&&Double.isFinite(measured.maxCurvature()),"no cusp or zero speed");
        check(measured.maxCurvature()*2.5<1-1e-6,"actual 5m pavement offset folds at the inside bend");
        check(Math.abs(measured.turn()-candidate.totalTurn())<1e-6,"reported winding matches independent dense derivative integration");
        if(mode==RampOptions.Connection.LOOP){
            check(measured.majorTurns()==1,"loop needs exactly one continuous main turn over 180 degrees, got "+measured.majorTurns());
            check(measured.longest()<=Math.PI*2+1e-5,"one main turn must not introduce an extra revolution: "+measured.longest());
        }else check(measured.majorTurns()==0,"ordinary directional/alternative plan adds an entire unwanted loop");
        scenes++;System.out.printf(Locale.ROOT,"PASS fix16 plan %s/%s family=%s turn=%.3fdeg absolute=%.3fdeg radius=%.3fm%n",s.name(),mode,candidate.family(),Math.toDegrees(measured.turn()),Math.toDegrees(measured.absolute()),1/measured.maxCurvature());
        return measured;
    }
    private static void boundsAndProfiles(){
        for(double distance:new double[]{.25,1.5,4097,20000}){
            var s=new Scene("distance-"+distance,new Point3(0,64,0),new Point3(distance,64,0),new Point3(1,0,0),new Point3(1,0,0));
            var path=selected(s,RampOptions.Connection.DIRECTIONAL);verify(s,RampOptions.Connection.DIRECTIONAL,path);
            check(Math.abs(path.length()-distance)<1e-7,"safe straight route length is not clipped to an arbitrary range");
            for(var curve:path.curves())for(int i=0;i<=16;i++)check(Math.abs(curve.at(i/16d).y()-64)<1e-8,"flat route does not create an elevation bump");
        }
        for(double[] grades:new double[][]{{.15,.15},{.15,-.10},{1.5,1.5}}){
            boolean monotone=grades[0]*grades[1]>0;double end=monotone?66.4:56;
            var s=new Scene("local-grade-"+grades[0]+"-"+grades[1],new Point3(0,56,0),new Point3(3000,end,0),new Point3(1,grades[0],0),new Point3(1,grades[1],0));
            var path=selected(s,RampOptions.Connection.DIRECTIONAL);verify(s,RampOptions.Connection.DIRECTIONAL,path);
            var first=path.curves().get(0).tangent(0);var last=path.curves().get(path.curves().size()-1).tangent(1);
            check(Math.abs(first.y()/Math.hypot(first.x(),first.z())-grades[0])<1e-8,"source host grade survives the local vertical blend");
            check(Math.abs(last.y()/Math.hypot(last.x(),last.z())-grades[1])<1e-8,"target host grade survives the local vertical blend");
            double prior=s.a().y();
            for(var curve:path.curves())for(int i=0;i<=128;i++){
                var p=curve.at(i/128d);
                check(monotone?p.y()>=56-1e-8&&p.y()<=end+1e-8:p.y()>=54&&p.y()<=58,"endpoint slope must not cause a route-length-amplified hump: "+p);
                if(monotone)check(p.y()>=prior-1e-8,"same-direction host grades keep the route elevation monotone");
                prior=p.y();
            }
        }
        for(var mode:new RampOptions.Connection[]{RampOptions.Connection.DIRECTIONAL,RampOptions.Connection.NON_DIRECTIONAL}){
            var s=new Scene("quarter-quality",new Point3(0,56,0),new Point3(90,66.4,75),new Point3(1,0,0),new Point3(0,0,1));
            var path=selected(s,mode);var m=measure(path.curves());
            check(m.absolute()<Math.PI/2+.001,"a simple quarter turn must not add repeated S bends");
            check(1/m.maxCurvature()>35,"a roomy 90m by 75m bend should use a broad turn");
            if(mode==RampOptions.Connection.NON_DIRECTIONAL)check(path.family().equals("OUTWARD"),"non-directional uses the exterior-bow family");
        }
    }
    public static int run(boolean probe){
        checks=scenes=0;int failures=0;
        var cases=List.of(
                new Scene("quarter",new Point3(0,56,0),new Point3(90,66.4,75),new Point3(1,0,0),new Point3(0,0,1)),
                new Scene("shallow20",new Point3(0,56,0),new Point3(150,56,32),new Point3(1,0,0),new Point3(Math.cos(Math.PI/9),0,Math.sin(Math.PI/9))),
                new Scene("parallel-offset",new Point3(0,56,0),new Point3(140,56,48),new Point3(1,0,0),new Point3(1,0,0)),
                new Scene("opposed",new Point3(0,56,0),new Point3(70,56,65),new Point3(1,0,0),new Point3(-1,0,0)));
        for(var s:cases)for(var mode:RampOptions.Connection.values())try{
            var original=selected(s,mode);var observed=verify(s,mode,original);
            for(boolean mirrored:new boolean[]{false,true}){
                var changed=transform(s,mirrored,.47);var transformed=selected(changed,mode);var next=verify(changed,mode,transformed);
                // Parallel free-side ports can have equally ranked clockwise
                // and anticlockwise plans. The equivalent mirror must exist;
                // an arbitrary tie order is not a geometry defect.
                double expectedTurn=mirrored?-observed.turn():observed.turn();
                boolean equivalent=Math.abs(next.turn()-expectedTurn)<1e-6;
                if(!equivalent)for(var alternative:RampPlanGeometry.candidates(changed.a(),changed.b(),changed.from(),changed.to(),5,0,0,mode))
                    if(Math.abs(alternative.length()-original.length())<1e-5&&Math.abs(measure(alternative.curves()).turn()-expectedTurn)<1e-6){equivalent=true;break;}
                check(equivalent,"rotation/mirror loses the geometrically equivalent route");
                check(Math.abs(transformed.length()-original.length())<1e-5,"translation/rotation/mirror changes chosen geometric path length");
            }
        }catch(RuntimeException|AssertionError failure){failures++;System.out.println("FAIL fix16 plan "+s.name()+"/"+mode+": "+failure);if(!probe)throw failure;}
        boundsAndProfiles();
        System.out.printf(Locale.ROOT,"Fix16 selected plans: %d scenes, %d failed, %d checks%n",scenes,failures,checks);
        if(failures>0)throw new AssertionError("fix16 mode geometry failures: "+failures);
        return checks;
    }
    public static void main(String[] args){run(Arrays.asList(args).contains("--probe"));}
    private Fix16PlanGeometryVerification(){}
}
