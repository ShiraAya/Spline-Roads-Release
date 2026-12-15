package com.sora.splineroads.graph;

import java.util.*;

/** Tangent-constrained horizontal ramp plans, retained as actual cubic spans. */
public final class RampPlanGeometry {
    /** Angles are radians; totalTurn is signed, longestTurn is a same-direction sweep. */
    public record Candidate(List<RoadCurve> curves,double length,double longestTurn,double totalTurn,String family){
        public Candidate{curves=List.copyOf(curves);}
        public List<Point3> internalPoints(){return curves.subList(1,curves.size()).stream().map(RoadCurve::start).toList();}
    }
    private record Measure(double length,double longest,double turn,double absolute,double energy,double variation,double maximum,int reversals,int majorTurns){}
    private record Choice(Candidate candidate,Measure measure){}
    private static final double TAU=2*Math.PI,EPS=1e-8;

    public static List<Candidate> candidates(RoadGraph.Segment draft,LaneJunctions.Target from,LaneJunctions.Target to,RampOptions.Connection mode){
        var a=draft.start().position();var b=draft.end().position();var chord=horizontalUnit(b.sub(a));
        return candidates(a,b,from==null?chord:travel(from),to==null?chord:travel(to),draft.edge().profile().width(),outside(from),outside(to),mode);
    }
    /** Outside is -1/1 relative to travel.left(), or zero when either side is available. */
    public static List<Candidate> candidates(Point3 a,Point3 b,Point3 departure,Point3 arrival,double width,
            int departureOutside,int arrivalOutside,RampOptions.Connection mode){
        Objects.requireNonNull(mode);
        double distance=horizontal(a,b);
        if(!Double.isFinite(distance)||distance<EPS)throw new IllegalArgumentException("匝道端点的水平位置重合");
        if(!Double.isFinite(width)||width<=0||Math.abs(departureOutside)>1||Math.abs(arrivalOutside)>1)
            throw new IllegalArgumentException("匝道平面断面或外侧方向无效");
        double departureGrade=departure.y()/Math.max(EPS,Math.hypot(departure.x(),departure.z()));
        double arrivalGrade=arrival.y()/Math.max(EPS,Math.hypot(arrival.x(),arrival.z()));
        var f=horizontalUnit(departure);var t=horizontalUnit(arrival);
        var first=height(a,0);var last=height(b,0);var choices=new ArrayList<Choice>();
        if(mode!=RampOptions.Connection.LOOP){
            double angle=Math.acos(clamp(dot(f,t),-1,1));double cross=cross(f,t);
            if(Math.abs(cross)>1e-7&&angle<Math.PI-1e-5){
                var delta=last.sub(first);double head=cross(delta,t)/cross,tail=cross(f,delta)/cross;
                // The circular fillet handle ratio avoids the arbitrary .42*chord
                // handles which become S bends near a tangent intersection.
                double ratio=4*Math.tan(angle/4)/(3*Math.tan(angle/2));
                if(head>EPS&&tail>EPS)add(choices,List.of(new RoadCurve(first,first.add(f.mul(head*ratio)),last.sub(t.mul(tail*ratio)),last)),
                        "TANGENT_CUBIC",a,b,departureGrade,arrivalGrade,width,departureOutside,arrivalOutside);
            }
            boolean returning=dot(last.sub(first),f)<0||dot(last.sub(first),t)<0;
            for(double reach:returning?new double[]{.7,1.1,1.6}:new double[]{1.0/3,.42,.55,.7})for(double balance:new double[]{1,.55,1.8})
                add(choices,List.of(new RoadCurve(first,first.add(f.mul(distance*reach)),last.sub(t.mul(distance*reach*balance)),last)),
                        "TANGENT_CUBIC",a,b,departureGrade,arrivalGrade,width,departureOutside,arrivalOutside);
            if(dot(f,t)>.999999&&dot(f,horizontalUnit(last.sub(first)))>.999999)
                add(choices,List.of(RoadCurve.line(first,last)),"STRAIGHT",a,b,departureGrade,arrivalGrade,width,departureOutside,arrivalOutside);
            outward(choices,first,last,f,t,a,b,departureGrade,arrivalGrade,width,departureOutside,arrivalOutside);
        }
        var radii=new TreeSet<Double>();double minimum=width/2+1,preferred=Math.max(12,width*3);
        for(double factor:new double[]{.08,.12,.18,.24,.32,.45,.65,1,1.5})radii.add(Math.max(minimum,distance*factor));
        for(double factor:new double[]{.6,1,1.5,2})radii.add(Math.max(minimum,preferred*factor));
        radii.add(minimum);
        double turn=Math.acos(clamp(dot(f,t),-1,1));double determinant=cross(f,t);
        if(turn>1e-6&&turn<Math.PI-1e-6&&Math.abs(determinant)>1e-7){
            var delta=last.sub(first);double head=cross(delta,t)/determinant,tail=cross(f,delta)/determinant;
            if(head>0&&tail>0)radii.add(Math.max(minimum,Math.min(head,tail)/Math.tan(turn/2)));
        }
        for(int s:sides(departureOutside))for(int e:sides(arrivalOutside))for(double radius:radii){
            var c1=first.add(f.left().mul(s*radius));var c2=last.add(t.left().mul(e*radius));
            var delta=c2.sub(c1);double span=Math.hypot(delta.x(),delta.z());
            if(span<1e-7){
                if(s==e){var curves=new ArrayList<RoadCurve>();arc(curves,first,last,c1,s);
                    add(choices,curves,"CIRCLE",a,b,departureGrade,arrivalGrade,width,departureOutside,arrivalOutside);}
                continue;
            }
            double offset=(e-s)*radius;
            if(Math.abs(offset)<=span+1e-7){
                double heading=Math.atan2(delta.z(),delta.x())-Math.asin(clamp(offset/span,-1,1));
                var direction=new Point3(Math.cos(heading),0,Math.sin(heading));
                var p=c1.sub(direction.left().mul(s*radius));var q=c2.sub(direction.left().mul(e*radius));
                if(dot(q.sub(p),direction)>=-1e-7){
                    var curves=new ArrayList<RoadCurve>();arc(curves,first,p,c1,s);line(curves,p,q);arc(curves,q,last,c2,e);
                    add(choices,curves,"CSC_"+side(s)+side(e),a,b,departureGrade,arrivalGrade,width,departureOutside,arrivalOutside);
                }
            }
            // The three-arc family is necessary for close ports and a true long
            // return. It has distinct entry/exit tangencies, never a closed circle
            // followed by a chord through that circle.
            if(s==e&&span<=4*radius+1e-7){
                var center=c1.mix(c2,.5);var normal=delta.left().mul(1/span);
                double h=Math.sqrt(Math.max(0,4*radius*radius-span*span/4));
                for(int side:new int[]{-1,1}){
                    var middle=center.add(normal.mul(side*h));var p=c1.mix(middle,.5);var q=middle.mix(c2,.5);
                    var curves=new ArrayList<RoadCurve>();arc(curves,first,p,c1,s);arc(curves,p,q,middle,-s);arc(curves,q,last,c2,e);
                    add(choices,curves,"CCC_"+side(s)+side(-s)+side(e),a,b,departureGrade,arrivalGrade,width,departureOutside,arrivalOutside);
                }
            }
        }
        // Keep topology selection separate from construction. A long loop is an
        // actual continuous turn, not a large arbitrary lateral waypoint offset.
        choices.removeIf(choice->mode==RampOptions.Connection.LOOP?!loop(choice.measure()):choice.measure().majorTurns()>0||Math.abs(choice.measure().turn())>Math.PI+.001);
        // An outward connection keeps its topology even when the direct path is
        // shorter. Rank that family by curvature as well as distance; an enormous
        // fixed score bonus previously selected very tight, repeated S bends.
        boolean hasOutward=mode==RampOptions.Connection.NON_DIRECTIONAL&&choices.stream().anyMatch(choice->choice.candidate().family().equals("OUTWARD"));
        choices.sort(Comparator.comparingInt((Choice choice)->hasOutward&&!choice.candidate().family().equals("OUTWARD")?1:0)
                .thenComparingDouble(choice->score(choice,mode,width))
                .thenComparing(c->c.candidate().family()));
        var result=new ArrayList<Candidate>();var seen=new HashSet<List<RoadCurve>>();
        for(var choice:choices)if(seen.add(choice.candidate().curves()))result.add(choice.candidate());
        return List.copyOf(result);
    }
    private static double score(Choice choice,RampOptions.Connection mode,double width){
        var m=choice.measure();double result=m.length()+width*.6*m.absolute()+width*2*m.reversals()
                +12*width*width*m.energy()+8*width*width*m.variation();
        // An outward alternative prefers a stable-radius tangent construction;
        // no extra bends are inserted merely to force a different point list.
        if(choice.candidate().family().equals("OUTWARD"))
            result+=mode==RampOptions.Connection.NON_DIRECTIONAL?-Math.min(width*8,m.length()*.14):width*3;
        else if(mode==RampOptions.Connection.NON_DIRECTIONAL&&(choice.candidate().family().startsWith("CSC")||choice.candidate().family().equals("CIRCLE")))
            result-=Math.min(width*2,m.length()*.025);
        return result;
    }
    private static boolean loop(Measure measure){
        return measure.majorTurns()==1&&measure.longest()<=TAU+.001&&Math.abs(measure.turn())<=TAU+.001;
    }
    private static String side(int turn){return turn<0?"R":"L";}
    private static int[] sides(int outside){return outside==0?new int[]{-1,1}:new int[]{outside};}
    private static Point3 travel(LaneJunctions.Target target){
        var host=target.host();var direction=host.curve().tangent(target.parameter());
        if(host.edge().interchange()!=null){var path=host.ribbon();var row=path.station(target.parameter()*path.length());direction=new Point3(row.rightZ(),0,-row.rightX());}
        return direction.mul(target.lane().flow()==CrossSection.Flow.REVERSE?-1:1);
    }
    private static int outside(LaneJunctions.Target target){
        if(target==null||target.host().edge().profile().roadClass()==CrossSection.RoadClass.RAMP||Math.abs(target.lane().center())<1e-7)return 0;
        return RampOptions.outerSide(target.host().edge().profile(),target.lane())*(target.lane().flow()==CrossSection.Flow.REVERSE?-1:1);
    }
    private static double dot(Point3 a,Point3 b){return a.x()*b.x()+a.z()*b.z();}
    private static double cross(Point3 a,Point3 b){return a.x()*b.z()-a.z()*b.x();}
    private static double horizontal(Point3 a,Point3 b){return Math.hypot(a.x()-b.x(),a.z()-b.z());}
    private static Point3 horizontalUnit(Point3 vector){double size=Math.hypot(vector.x(),vector.z());if(size<EPS)throw new IllegalArgumentException("接入车道的水平切线退化");return new Point3(vector.x()/size,0,vector.z()/size);}
    private static Point3 height(Point3 p,double y){return new Point3(p.x(),y,p.z());}
    private static double clamp(double value,double min,double max){return Math.max(min,Math.min(max,value));}
    private static double positive(double angle){double result=angle%TAU;if(result<0)result+=TAU;return result>TAU-1e-8?0:result;}
    private static void line(List<RoadCurve> curves,Point3 a,Point3 b){if(horizontal(a,b)>1e-7)curves.add(RoadCurve.line(a,b));}
    /** Offset by the road width, rather than .65 of the entire port separation.
     * Quintic end blends have zero initial/final curvature and keep lane headings. */
    private static void outward(List<Choice> choices,Point3 first,Point3 last,Point3 f,Point3 t,Point3 a,Point3 b,
            double gradeA,double gradeB,double width,int outsideA,int outsideB){
        double distance=horizontal(first,last);
        // One smooth exterior bow avoids forcing two short parallel chicanes
        // around the main turn. Collinear end triples make its end curvature
        // zero while the interior controls choose the outside of each port.
        for(int s:sides(outsideA))for(int e:sides(outsideB))for(double scale:new double[]{1,2.5,4})for(double reach:new double[]{.4,.65,.9}){
            double handle=distance*reach,offset=width*scale;
            var controls=List.of(first,first.add(f.mul(handle/3)),first.add(f.mul(2*handle/3)),
                    first.add(f.mul(handle)).add(f.left().mul(s*offset)),
                    last.sub(t.mul(handle)).add(t.left().mul(e*offset)),
                    last.sub(t.mul(2*handle/3)),last.sub(t.mul(handle/3)),last);
            var curves=new ArrayList<RoadCurve>();polynomial(curves,controls);
            add(choices,curves,"OUTWARD",a,b,gradeA,gradeB,width,outsideA,outsideB);
        }
        for(int s:sides(outsideA))for(int e:sides(outsideB))for(double scale:new double[]{1,2.5,4})for(double fraction:new double[]{.18,.3}){
            double offset=width*scale,lead=Math.max(width*3,distance*fraction);
            var p=first.add(f.mul(lead)).add(f.left().mul(s*offset));var q=last.sub(t.mul(lead)).add(t.left().mul(e*offset));
            if(horizontal(p,q)<1)continue;
            for(double reach:new double[]{.4,.7}){
                var curves=new ArrayList<RoadCurve>();quintic(curves,first,f,p,f,lead*.55);
                double handle=horizontal(p,q)*reach;
                curves.add(new RoadCurve(p,p.add(f.mul(handle)),q.sub(t.mul(handle)),q));
                quintic(curves,q,t,last,t,lead*.55);
                add(choices,curves,"OUTWARD",a,b,gradeA,gradeB,width,outsideA,outsideB);
            }
        }
    }
    private static void quintic(List<RoadCurve> curves,Point3 a,Point3 f,Point3 b,Point3 t,double handle){
        var controls=List.of(a,a.add(f.mul(handle/2)),a.add(f.mul(handle)),b.sub(t.mul(handle)),b.sub(t.mul(handle/2)),b);
        polynomial(curves,controls);
    }
    private static void polynomial(List<RoadCurve> curves,List<Point3> controls){
        var derivatives=new ArrayList<Point3>();for(int i=1;i<controls.size();i++)derivatives.add(controls.get(i).sub(controls.get(i-1)).mul(controls.size()-1));
        int begin=curves.size();
        approximate(curves,controls,derivatives,0,1,0);
        // Hermite approximation can leave a sub-millimetre reversal where the
        // exact quintic has zero curvature. Intersect the two tangent lines to
        // retain exact endpoint flatness without changing either joint heading.
        curves.set(begin,flatEnd(curves.get(begin),true));int end=curves.size()-1;
        curves.set(end,flatEnd(curves.get(end),false));
    }
    private static RoadCurve flatEnd(RoadCurve curve,boolean first){
        var f=horizontalUnit(curve.tangent(0));var t=horizontalUnit(curve.tangent(1));double determinant=cross(f,t);
        if(Math.abs(determinant)<1e-12)return curve;
        var delta=curve.end().sub(curve.start());double distance=horizontal(curve.start(),curve.end());
        if(first){double tail=cross(f,delta)/determinant;
            if(tail>EPS&&tail<distance*4)return new RoadCurve(curve.start(),curve.out(),curve.end().sub(t.mul(tail)),curve.end());
        }else{double head=cross(delta,t)/determinant;
            if(head>EPS&&head<distance*4)return new RoadCurve(curve.start(),curve.start().add(f.mul(head)),curve.in(),curve.end());
        }
        return curve;
    }
    private static void approximate(List<RoadCurve> curves,List<Point3> controls,List<Point3> derivatives,double from,double to,int depth){
        double span=to-from;var a=evaluate(controls,from);var b=evaluate(controls,to);
        var curve=new RoadCurve(a,a.add(evaluate(derivatives,from).mul(span/3)),b.sub(evaluate(derivatives,to).mul(span/3)),b);
        double error=0;for(double t:new double[]{.25,.5,.75})error=Math.max(error,horizontal(curve.at(t),evaluate(controls,from+span*t)));
        if(error<=.001||depth>=12){curves.add(curve);return;}
        double middle=(from+to)/2;approximate(curves,controls,derivatives,from,middle,depth+1);approximate(curves,controls,derivatives,middle,to,depth+1);
    }
    private static Point3 evaluate(List<Point3> controls,double t){
        var points=controls.toArray(Point3[]::new);for(int n=points.length-1;n>0;n--)for(int i=0;i<n;i++)points[i]=points[i].mix(points[i+1],t);return points[0];
    }
    private static void arc(List<RoadCurve> curves,Point3 a,Point3 b,Point3 center,int sign){
        double radius=horizontal(a,center),angle=Math.atan2(a.z()-center.z(),a.x()-center.x());
        double sweep=positive(sign*(Math.atan2(b.z()-center.z(),b.x()-center.x())-angle));
        if(sweep<1e-8){line(curves,a,b);return;}
        int pieces=Math.max(1,(int)Math.ceil(sweep/(Math.PI/4)));double delta=sign*sweep/pieces;
        double handle=4*radius*Math.tan(Math.abs(delta)/4)/3;Point3 first=a;
        for(int i=1;i<=pieces;i++){
            double before=angle+delta*(i-1),after=angle+delta*i;
            var last=i==pieces?b:new Point3(center.x()+radius*Math.cos(after),0,center.z()+radius*Math.sin(after));
            var f=new Point3(-Math.sin(before)*sign,0,Math.cos(before)*sign);var t=new Point3(-Math.sin(after)*sign,0,Math.cos(after)*sign);
            curves.add(new RoadCurve(first,first.add(f.mul(handle)),last.sub(t.mul(handle)),last));first=last;
        }
    }
    private static void add(List<Choice> choices,List<RoadCurve> flat,String family,Point3 a,Point3 b,double gradeA,double gradeB,double width,int outsideA,int outsideB){
        if(flat.isEmpty()||flat.size()>128)return;
        var first=flat.get(0);var last=flat.get(flat.size()-1);
        if(horizontal(first.start(),a)>1e-6||horizontal(last.end(),b)>1e-6)return;
        if(!outward(first,true,outsideA)||!outward(last,false,outsideB))return;
        var measure=measure(flat);if(measure==null||!Double.isFinite(measure.length())||measure.maximum()*(width/2+.35)>=1)return;
        var curves=elevate(flat,measure.length(),a.y(),b.y(),gradeA,gradeB);
        choices.add(new Choice(new Candidate(curves,measure.length(),measure.longest(),measure.turn(),family),measure));
    }
    private static boolean outward(RoadCurve curve,boolean first,int outside){
        if(outside==0)return true;
        double at=first?0:1;double k=curvature(curve,at);
        if(Math.abs(k)<1e-9)k=curvature(curve,first?.04:.96);
        return Math.abs(k)<1e-9||k*outside>=0;
    }
    private static double curvature(RoadCurve curve,double at){
        var d=curve.tangent(at);var a=curve.in().sub(curve.out().mul(2)).add(curve.start());
        var b=curve.end().sub(curve.in().mul(2)).add(curve.out());var dd=a.mul(6*(1-at)).add(b.mul(6*at));
        double speed=Math.hypot(d.x(),d.z());return speed<EPS?Double.POSITIVE_INFINITY:cross(d,dd)/(speed*speed*speed);
    }
    private static Measure measure(List<RoadCurve> curves){
        double length=0,turn=0,run=0,longest=0,absolute=0,energy=0,variation=0,maximum=0,previousCurvature=0;int reversals=0,lastSign=0;Point3 previousDirection=null,previousPoint=null;
        var runs=new ArrayList<Double>();
        for(var curve:curves){
            var direction=curve.tangent(0);if(Math.hypot(direction.x(),direction.z())<EPS)return null;
            direction=horizontalUnit(direction);
            if(previousDirection!=null&&(dot(previousDirection,direction)<1-1e-8||horizontal(previousPoint,curve.start())>1e-6))return null;
            for(int i=0;i<=32;i++){
                double t=i/32.0;var at=curve.at(t);var raw=curve.tangent(t);if(Math.hypot(raw.x(),raw.z())<EPS)return null;
                var current=horizontalUnit(raw);double k=curvature(curve,t);if(!Double.isFinite(k))return null;maximum=Math.max(maximum,Math.abs(k));
                variation+=Math.abs(k-previousCurvature);previousCurvature=k;
                if(previousPoint!=null&&i>0){double ds=horizontal(previousPoint,at);length+=ds;energy+=k*k*ds;
                    double delta=Math.atan2(cross(previousDirection,current),dot(previousDirection,current));turn+=delta;absolute+=Math.abs(delta);
                    int sign=Math.abs(delta)<1e-8?0:delta<0?-1:1;
                    if(sign!=0){if(lastSign!=0&&sign!=lastSign){reversals++;runs.add(run);run=0;}lastSign=sign;run+=delta;longest=Math.max(longest,Math.abs(run));}
                    else if(Math.abs(k)<1e-10&&ds>1e-5&&Math.abs(run)>EPS){runs.add(run);run=0;lastSign=0;}
                }
                previousDirection=current;previousPoint=at;
            }
        }
        runs.add(run);int major=(int)runs.stream().filter(r->Math.abs(r)>Math.PI+.01).count();
        variation+=Math.abs(previousCurvature);
        return new Measure(length,longest,turn,absolute,energy,variation,maximum,reversals,major);
    }
    private static List<RoadCurve> elevate(List<RoadCurve> flat,double total,double yA,double yB,double gradeA,double gradeB){
        var curves=new ArrayList<RoadCurve>();double used=0;var profile=new HeightProfile(total,yA,yB,gradeA,gradeB);
        for(var c:flat){
            double[] stations=new double[33];var old=c.start();
            for(int i=1;i<=32;i++){var at=c.at(i/32.0);stations[i]=stations[i-1]+horizontal(old,at);old=at;}
            double length=stations[32];var cuts=new TreeMap<Double,Double>();cuts.put(0d,used);
            for(double knot:profile.knots())if(knot>used+EPS&&knot<used+length-EPS){
                double local=knot-used;int index=1;while(stations[index]<local)index++;
                double t=(index-1+(local-stations[index-1])/(stations[index]-stations[index-1]))/32;
                cuts.put(t,knot);
            }
            cuts.put(1d,used+length);var remaining=c;double previous=0,station=used;
            for(var cut:cuts.entrySet()){
                if(cut.getKey()==0)continue;
                RoadCurve piece;
                if(cut.getKey()==1)piece=remaining;
                else{var split=remaining.split((cut.getKey()-previous)/(1-previous));piece=split.first();remaining=split.second();}
                double ya=profile.y(station),yb=profile.y(cut.getValue());
                double out=ya+profile.grade(station)*horizontal(piece.start(),piece.out());
                double in=yb-profile.grade(cut.getValue())*horizontal(piece.end(),piece.in());
                curves.add(new RoadCurve(height(piece.start(),ya),height(piece.out(),out),height(piece.in(),in),height(piece.end(),yb)));
                previous=cut.getKey();station=cut.getValue();
            }
            used+=length;
        }
        return List.copyOf(curves);
    }
    /** Endpoint road slopes act locally. A whole-route Hermite polynomial
     * multiplied either slope by the entire ramp length and raised long loops
     * tens of metres even when both selected endpoints were nearly level. */
    private static final class HeightProfile {
        final double length,a,b,first,last,span,middle;
        HeightProfile(double length,double a,double b,double first,double last){
            this.length=length;this.a=a;this.b=b;this.first=first;this.last=last;
            double reach=Math.min(length/2,24),delta=b-a,sign=Math.signum(delta);
            if(sign!=0&&sign*first>=0&&sign*last>=0&&Math.abs(first)+Math.abs(last)>EPS)
                reach=Math.min(reach,1.8*Math.abs(delta)/(Math.abs(first)+Math.abs(last)));
            span=reach;middle=(delta-span*(first+last)/2)/(length-span);
        }
        double[] knots(){return new double[]{span/2,span,length-span,length-span/2};}
        double y(double station){
            if(station<=0)return a;if(station>=length)return b;
            if(station<span)return a+integral(first,middle,station);
            if(station>length-span)return b-integral(last,middle,length-station);
            return a+span*(first+middle)/2+middle*(station-span);
        }
        double grade(double station){
            if(station<=0)return first;if(station>=length)return last;
            if(station<span)return blend(first,middle,station/span);
            if(station>length-span)return blend(last,middle,(length-station)/span);
            return middle;
        }
        private double integral(double from,double to,double d){double t=d/span;return from*d+(to-from)*span*(t*t*t-.5*t*t*t*t);}
        private static double blend(double from,double to,double t){return from+(to-from)*t*t*(3-2*t);}
    }
    private RampPlanGeometry(){}
}
