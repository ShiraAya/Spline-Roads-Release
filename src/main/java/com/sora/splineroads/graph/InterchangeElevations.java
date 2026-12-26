package com.sora.splineroads.graph;

import java.util.*;

/** Native vertical fitting of immutable template footprints. Runs once per template variant. */
final class InterchangeElevations {
    private record Window(double from,double to,double height) {}
    private record Footprint(InterchangeLayout.Leg leg,RoadRibbon path,List<RoadEnvelope.Deck> faces) {}
    private static final double CLEARANCE=6.0,RESERVE=.15,LANDING=8;
    private static final double EASE=.2;

    static ArrayList<InterchangeLayout.Leg> turbine(List<InterchangeLayout.Leg> source){
        var fitted=new ArrayList<InterchangeLayout.Leg>();var middle=new ArrayList<InterchangeLayout.Leg>();
        var flyovers=new ArrayList<InterchangeLayout.Leg>();
        // Two descending movements fit between the main decks. The opposite two
        // rise over the upper road; all four keep the same winding footprint.
        for(var leg:source){
            var knots=leg.knots().stream().map(k->new InterchangeLayout.Knot(
                new Point3(k.point().x(),k.point().y()*14/32,k.point().z()),k.width())).toList();
            var scaled=new InterchangeLayout.Leg(leg.name(),leg.ramp(),knots);
            if(!leg.name().endsWith(" 左转"))fitted.add(scaled);
            else if(knots.get(0).point().y()>knots.get(knots.size()-1).point().y())middle.add(scaled);
            else flyovers.add(scaled);
        }
        var existing=List.copyOf(fitted);
        for(var leg:middle)fitted.add(between(leg,existing));
        addOpposed(fitted,flyovers);
        return restoreOrder(source,fitted);
    }

    private static InterchangeLayout.Leg between(InterchangeLayout.Leg leg,List<InterchangeLayout.Leg> obstacles){
        var own=footprint(leg);double start=0,end=own.path().length();
        for(var obstacle:obstacles)for(var window:contacts(own,footprint(obstacle))){
            if(window.from()<.02)start=Math.max(start,window.to());
            if(window.to()>own.path().length()-.02)end=Math.min(end,window.from());
        }
        start+=LANDING;end-=LANDING;
        if(end<=start)throw new IllegalArgumentException("涡轮中层匝道缺少独立升降路段："+leg.name());
        double first=leg.knots().get(0).point().y(),last=leg.knots().get(leg.knots().size()-1).point().y();
        return reshape(leg,own,new Profile(first,last,start,end,first,start,start));
    }

    /** Opposite movements cross over once and under once. Their higher mouth
     * owns the upper crossing, avoiding a new level for every route in a loop. */
    private static void addOpposed(ArrayList<InterchangeLayout.Leg> fitted,List<InterchangeLayout.Leg> flyovers){
        if(flyovers.size()==2&&sameMouthLevels(flyovers.get(0),flyovers.get(1))){
            var base=new ArrayList<InterchangeLayout.Leg>();
            for(var leg:flyovers)base.add(above(leg,fitted));
            var result=new ArrayList<InterchangeLayout.Leg>();
            for(int i=0;i<flyovers.size();i++){
                var obstacles=new ArrayList<>(fitted);obstacles.add(base.get(1-i));
                result.add(above(flyovers.get(i),obstacles,true));
            }
            fitted.addAll(result);
        }else for(var leg:flyovers)fitted.add(above(leg,fitted));
    }

    static ArrayList<InterchangeLayout.Leg> indirect(List<InterchangeLayout.Leg> source){
        var fitted=new ArrayList<InterchangeLayout.Leg>();var flyovers=new ArrayList<InterchangeLayout.Leg>();
        for(var leg:source){
            if(leg.name().endsWith(" 非定向左转"))flyovers.add(leg);else fitted.add(leg);
        }
        var middle=middleIndirect(flyovers,fitted);
        if(middle!=null){fitted.addAll(middle);return restoreOrder(source,fitted);}
        // Reflecting absolute heights can turn a flyover crest into a below-ground dip.
        // Refit both indirect paths from their real mouths and the already fitted decks.
        // Give the movement returning to the lower host the lower crossing layer.
        // Its final descent has less spare height/run than the movement arriving
        // on the upper host; arm-number order reverses that role after a rotation.
        flyovers.sort(Comparator.comparingDouble(leg->leg.knots().get(leg.knots().size()-1).point().y()-leg.knots().get(0).point().y()));
        addOpposed(fitted,flyovers);
        return restoreOrder(source,fitted);
    }
    /** The indirect half-clover has two through decks with space between
     * them. Fit both turns together. A feasible pair goes over the low road
     * and under the high one, without creating a third level or moving a fork. */
    private static List<InterchangeLayout.Leg> middleIndirect(List<InterchangeLayout.Leg> turns,List<InterchangeLayout.Leg> fixed){
        if(turns.size()!=2)return null;
        var obstacles=fixed.stream().map(InterchangeElevations::footprint).toList();
        var result=new ArrayList<InterchangeLayout.Leg>();
        for(var leg:turns){
            var own=footprint(leg);double length=own.path().length();
            double first=leg.knots().get(0).point().y(),last=leg.knots().get(leg.knots().size()-1).point().y();
            double low=Math.min(first,last),high=Math.max(first,last);
            if(high-low<2*(CLEARANCE+RESERVE))return null;
            // Measure from the lower terminal so the same calculation works
            // when a quarter turn exchanges the upper/lower main roads.
            boolean ascending=first<last;
            double lowEnd=0,highEnd=length;
            var lower=new ArrayList<Window>();
            for(var obstacle:obstacles)for(var w:contacts(own,obstacle)){
                double from=ascending?w.from():length-w.to(),to=ascending?w.to():length-w.from();
                if(from<.02)lowEnd=Math.max(lowEnd,to);
                else if(to>length-.02)highEnd=Math.min(highEnd,from);
                else if(obstacle.leg().ramp()||w.height()<high-1e-6)
                    lower.add(new Window(from,to,w.height()));
            }
            lowEnd+=LANDING;highEnd-=LANDING;
            // Maximize horizontal run. On diagonally opposed loops a returning
            // branch can constrain the climb before it reaches the high road.
            for(var w:lower){
                double target=(w.height()+CLEARANCE+RESERVE-low)/(high-low);
                if(target>1)return null;
                if(target>0)highEnd=Math.min(highEnd,lowEnd+(w.from()-lowEnd)/inverseRise(target));
            }
            double start=ascending?lowEnd:length-highEnd,end=ascending?highEnd:length-lowEnd;
            if(end<=start+2)return null;
            result.add(reshape(leg,own,new Profile(first,last,start,end,first,start,start)));
        }
        // Validate the sampled, full-width surfaces, including both mutual
        // crossings when the two loop quadrants are diagonally opposed.
        var one=footprint(result.get(0));var two=footprint(result.get(1));
        if(!separated(one,two))return null;
        for(var fixedRoad:obstacles)
            if(!separated(one,fixedRoad)||!separated(two,fixedRoad))return null;
        return result;
    }
    private static boolean separated(Footprint own,Footprint other){
        // The only designed coplanar overlaps are the shared right-turn stems.
        var a=own.leg().name();var b=other.leg().name();
        boolean stem=b.endsWith(" 右转")&&(a.charAt(0)==b.charAt(0)||a.charAt(2)==b.charAt(2));
        for(var face:own.faces())for(var peer:other.faces()){
            var polygon=RoadEnvelope.overlap(face,peer);if(!RoadEnvelope.hasArea(polygon))continue;
            double low=Double.POSITIVE_INFINITY,high=Double.NEGATIVE_INFINITY;
            for(var p:polygon){
                double dy=face.yAt(p)-peer.yAt(p);
                low=Math.min(low,dy);high=Math.max(high,dy);
            }
            if(low>=CLEARANCE+RESERVE||high<=-CLEARANCE-RESERVE)continue;
            if(stem&&low>=-1e-6&&high<=1e-6)continue;
            return false;
        }
        return true;
    }
    private static boolean sameMouthLevels(InterchangeLayout.Leg a,InterchangeLayout.Leg b){
        return Math.abs(a.knots().get(0).point().y()-b.knots().get(0).point().y())<1e-7
            &&Math.abs(a.knots().get(a.knots().size()-1).point().y()-b.knots().get(b.knots().size()-1).point().y())<1e-7;
    }

    /** Keep a genuinely shared fork/merge level; the outer right-turn ramp changes
     * height only between its completed common stems, in one monotone transition. */
    static InterchangeLayout.Leg withLevelStems(InterchangeLayout.Leg leg,double firstStem,double lastStem){
        var own=footprint(leg);double length=own.path().length();
        double first=leg.knots().get(0).point().y(),last=leg.knots().get(leg.knots().size()-1).point().y();
        double end=length-lastStem;
        var profile=new Profile(first,last,firstStem,end,Math.max(first,last),last>first?end:firstStem,last>first?end:firstStem);
        if(end<=firstStem)
            throw new IllegalArgumentException("共用右转匝道缺少平顺升降长度："+leg.name());
        return reshape(leg,own,profile);
    }

    private static ArrayList<InterchangeLayout.Leg> restoreOrder(List<InterchangeLayout.Leg> source,List<InterchangeLayout.Leg> fitted){
        var byName=new HashMap<String,InterchangeLayout.Leg>();for(var leg:fitted)byName.put(leg.name(),leg);
        var result=new ArrayList<InterchangeLayout.Leg>();for(var leg:source)result.add(byName.get(leg.name()));return result;
    }

    private static Footprint footprint(InterchangeLayout.Leg leg){
        var base=RoadRibbon.fromMeasuredPoints(leg.knots().stream().map(InterchangeLayout.Knot::point).toList());
        var points=new ArrayList<RoadRibbon.Station>();double length=0;
        for(int i=0;i<base.stations().size();i++){
            var p=base.stations().get(i);
            if(i>0){var previous=base.stations().get(i-1).center();length+=Math.hypot(p.center().x()-previous.x(),p.center().z()-previous.z());}
            // A new vertical profile must not inherit the station stretch caused by
            // the old elevations. All grade and crossing bounds use horizontal run.
            points.add(new RoadRibbon.Station(p.center(),p.rightX(),p.rightZ(),length,leg.knots().get(i).width()));
        }
        var path=new RoadRibbon(points);return new Footprint(leg,path,RoadEnvelope.decks(path,1,5));
    }

    private static InterchangeLayout.Leg above(InterchangeLayout.Leg leg,List<InterchangeLayout.Leg> obstacles){
        return above(leg,obstacles,false);
    }
    private static InterchangeLayout.Leg above(InterchangeLayout.Leg leg,List<InterchangeLayout.Leg> obstacles,boolean opposedPair){
        var own=footprint(leg);var requirements=new ArrayList<Window>();double heldStart=0,heldEnd=own.path().length();
        double first=leg.knots().get(0).point().y(),last=leg.knots().get(leg.knots().size()-1).point().y();
        for(var obstacle:obstacles){
            var other=footprint(obstacle);var contacts=contacts(own,other);
            for(var window:contacts){
                if(window.from()<.02){heldStart=Math.max(heldStart,window.to());continue;}
                if(window.to()>own.path().length()-.02){heldEnd=Math.min(heldEnd,window.from());continue;}
                // Opposite movements cross twice. The movement nearer its high
                // mainline owns the upper crossing: each route crosses over once
                // and under once, rather than forcing one route above both ends.
                if(opposedPair&&(obstacle.name().endsWith(" 非定向左转")||obstacle.name().endsWith(" 左转"))){
                    boolean nearStart=window.from()+window.to()<own.path().length();
                    if(nearStart!=(first>last))continue;
                }
                requirements.add(window);
            }
        }
        if(requirements.isEmpty())return levelBetweenMouths(leg);
        double start=heldStart+LANDING,end=heldEnd-LANDING;
        if(end<=start+2)throw new IllegalArgumentException("立交匝道共用段占满升降空间："+leg.name());
        var profile=Profile.fit(requirements,first,last,start,end);
        return reshape(leg,own,profile);
    }
    private static InterchangeLayout.Leg reshape(InterchangeLayout.Leg leg,Footprint own,Profile profile){
        var knots=new ArrayList<InterchangeLayout.Knot>();
        for(int i=0;i<leg.knots().size();i++){
            var k=leg.knots().get(i);double at=own.path().stations().get(i).length();
            if(i>0){var previous=leg.knots().get(i-1);double from=own.path().stations().get(i-1).length();sample(profile,previous,k,from,at,knots,0);}
            else knots.add(raised(k,profile.height(at)));
        }
        // No graph, Level, render, or worker state is involved in this cached template fit.
        return new InterchangeLayout.Leg(leg.name(),leg.ramp(),List.copyOf(knots));
    }

    private static InterchangeLayout.Leg levelBetweenMouths(InterchangeLayout.Leg leg){
        var path=footprint(leg).path();
        double a=leg.knots().get(0).point().y(),b=leg.knots().get(leg.knots().size()-1).point().y();var result=new ArrayList<InterchangeLayout.Knot>();
        for(int i=0;i<leg.knots().size();i++){
            double t=path.stations().get(i).length()/path.length();result.add(raised(leg.knots().get(i),a+(b-a)*rise(t)));
        }
        return new InterchangeLayout.Leg(leg.name(),leg.ramp(),result);
    }

    private static InterchangeLayout.Knot raised(InterchangeLayout.Knot knot,double y){
        return new InterchangeLayout.Knot(new Point3(knot.point().x(),y,knot.point().z()),knot.width());
    }
    private static void sample(Profile profile,InterchangeLayout.Knot a,InterchangeLayout.Knot b,double from,double to,List<InterchangeLayout.Knot> output,int depth){
        double middle=(from+to)/2,expected=(profile.height(from)+profile.height(to))/2,actual=profile.height(middle);
        if(depth<9&&to-from>1&&(Math.abs(expected-actual)>.012||to-from>24)){
            var knot=new InterchangeLayout.Knot(a.point().mix(b.point(),.5),(a.width()+b.width())/2);
            sample(profile,a,knot,from,middle,output,depth+1);sample(profile,knot,b,middle,to,output,depth+1);
        }else output.add(raised(b,profile.height(to)));
    }
    /** Integral of a cubic grade ramp, followed by a constant grade and its mirror.
     * Both grade and its rate of change reach zero at a level landing. */
    private static double rise(double value){
        double t=Math.max(0,Math.min(1,value));
        if(t>1-EASE)return 1-rise(1-t);
        if(t>=EASE)return (t-EASE/2)/(1-EASE);
        double u=t/EASE;return EASE*(u*u*u-u*u*u*u/2)/(1-EASE);
    }
    private static double inverseRise(double value){
        if(value<=0)return 0;if(value>=1)return 1;
        double low=0,high=1;
        for(int i=0;i<40;i++){double middle=(low+high)/2;if(rise(middle)<value)low=middle;else high=middle;}
        return (low+high)/2;
    }
    /** One approach climb, one crossing crest and one departure descent. Lower
     * crossings may lie on either transition; they never create another hill. */
    private record Profile(double first,double last,double start,double end,double crest,double climbEnd,double descentStart){
        static Profile fit(List<Window> windows,double first,double last,double start,double end){
            double crest=Math.max(first,last);
            for(var window:windows)crest=Math.max(crest,window.height()+CLEARANCE+RESERVE);
            double climbEnd=crest<=first+1e-9?start:end;
            double descentStart=crest<=last+1e-9?end:start;
            for(var window:windows){
                double required=window.height()+CLEARANCE+RESERVE;
                if(required>first+1e-9){
                    double fraction=inverseRise((required-first)/(crest-first));
                    climbEnd=Math.min(climbEnd,start+(window.from()-start)/fraction);
                }
                if(required>last+1e-9){
                    double fraction=inverseRise((required-last)/(crest-last));
                    descentStart=Math.max(descentStart,end-(end-window.to())/fraction);
                }
            }
            return new Profile(first,last,start,end,crest,climbEnd,descentStart);
        }
        double height(double at){
            if(at<=start)return first;if(at>=end)return last;
            if(at<climbEnd)return first+(crest-first)*rise((at-start)/(climbEnd-start));
            if(at>descentStart)return last+(crest-last)*rise((end-at)/(end-descentStart));
            return crest;
        }
    }

    /** Group the complete pavement intersections, including shallow-angle overlaps. */
    private static List<Window> contacts(Footprint own,Footprint other){
        var found=new ArrayList<Window>();var points=own.path().stations();
        for(var face:own.faces()){
            var a=points.get(face.strip()-1);var b=points.get(face.strip());var delta=b.center().sub(a.center());
            double horizontal=delta.x()*delta.x()+delta.z()*delta.z();
            for(var lower:other.faces()){
                var polygon=RoadEnvelope.overlap(face,lower);if(!RoadEnvelope.hasArea(polygon))continue;
                double from=Double.POSITIVE_INFINITY,to=Double.NEGATIVE_INFINITY,height=Double.NEGATIVE_INFINITY;
                for(var p:polygon){
                    double t=((p.x()-a.center().x())*delta.x()+(p.z()-a.center().z())*delta.z())/horizontal;
                    double meter=a.length()+Math.max(0,Math.min(1,t))*(b.length()-a.length());
                    from=Math.min(from,meter);to=Math.max(to,meter);height=Math.max(height,lower.yAt(p));
                }
                found.add(new Window(from,to,height));
            }
        }
        found.sort(Comparator.comparingDouble(Window::from));var merged=new ArrayList<Window>();
        for(var window:found){
            if(!merged.isEmpty()){
                var previous=merged.get(merged.size()-1);
                if(window.from()<=previous.to()+.1){merged.set(merged.size()-1,new Window(previous.from(),Math.max(previous.to(),window.to()),Math.max(previous.height(),window.height())));continue;}
            }
            merged.add(window);
        }
        return merged;
    }
    private InterchangeElevations(){}
}
