package com.sora.splineroads.graph;

import java.util.*;

/** Actual pavement regressions for the reported turbine, indirect-loop and terminal faults. */
public final class InterchangeGeometryFeedbackVerification {
    private static int checks,crossingFaces;
    private static double minimumGap;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static String name(List<RoadGraph.Segment> line){return line.get(0).edge().interchange().name();}
    private static Map<Integer,List<RoadGraph.Segment>> paths(InterchangeLayout.Plan plan){
        var result=new LinkedHashMap<Integer,List<RoadGraph.Segment>>();
        for(var road:plan.roads())result.computeIfAbsent(road.edge().interchange().order(),k->new ArrayList<>()).add(road);
        return result;
    }
    private static boolean lifted(String name){return name.endsWith(" 左转")||name.endsWith(" 非定向左转");}
    private static void clearance(InterchangeLayout.Plan plan,double base){
        var paths=paths(plan);var decks=new LinkedHashMap<Integer,List<RoadEnvelope.Deck>>();
        for(var entry:paths.entrySet()){
            var all=new ArrayList<RoadEnvelope.Deck>();
            for(var road:entry.getValue()){
                var ribbon=road.ribbon();var stations=ribbon.stations();
                for(int i=0;i<stations.size();i++){
                    var at=stations.get(i).center();check(at.y()>=base-1e-7,"a rotated indirect ramp dives below the template ground");
                    if(i>0){var previous=stations.get(i-1).center();double horizontal=Math.hypot(at.x()-previous.x(),at.z()-previous.z());
                        check(Math.abs(at.y()-previous.y())/horizontal<.151,"native flyover introduced an excessive grade");}
                }
                all.addAll(RoadEnvelope.decks(ribbon,road.edge().profile(),5));
            }
            decks.put(entry.getKey(),all);
        }
        for(var a:decks.entrySet())for(var b:decks.entrySet()){
            if(a.getKey()<=b.getKey())continue;
            String first=name(paths.get(a.getKey())),second=name(paths.get(b.getKey()));
            if(!lifted(first)&&!lifted(second))continue;
            for(var one:a.getValue())for(var two:b.getValue()){
                var common=RoadEnvelope.overlap(one,two);if(!RoadEnvelope.hasArea(common))continue;
                double min=Double.POSITIVE_INFINITY,max=0;
                for(var point:common){double gap=Math.abs(one.yAt(point)-two.yAt(point));min=Math.min(min,gap);max=Math.max(max,gap);}
                // Coplanar mouths are the actual traversable fork/merge surfaces. Every
                // other overlapping polygon must satisfy full deck clearance, not only
                // a sparse centerline crossing sample.
                if(max<.02)continue;
                crossingFaces++;minimumGap=Math.min(minimumGap,min);
                check(RoadEnvelope.checkOverlap(one,two,common)==null,"pavement clearance failed: "+first+" / "+second+" gap="+min);
            }
        }
    }
    private static double nearestCenter(Point3 point,List<RoadGraph.Segment> route){
        double best=Double.POSITIVE_INFINITY;
        for(var road:route){var samples=road.ribbon().stations();for(int i=1;i<samples.size();i++){
            var a=samples.get(i-1).center();var b=samples.get(i).center();var v=b.sub(a);double n=v.x()*v.x()+v.y()*v.y()+v.z()*v.z();
            var d=point.sub(a);double t=Math.max(0,Math.min(1,(d.x()*v.x()+d.y()*v.y()+d.z()*v.z())/n));best=Math.min(best,point.distance(a.mix(b,t)));
        }}return best;
    }
    private static void nestedMouths(InterchangeLayout.Plan plan){
        var paths=paths(plan);var names=new HashMap<String,List<RoadGraph.Segment>>();paths.values().forEach(p->names.put(name(p),p));
        // These are actual successive branches, not a numerical near-road assumption.
        for(String[] pair:List.of(new String[]{"定向 A → D","定向 A → C"},new String[]{"定向 A → E","定向 A → C"},
                new String[]{"定向 B → E","定向 B → C"},new String[]{"定向 B → D","定向 B → C"},
                new String[]{"定向 C → B","定向 C → A"},new String[]{"定向 C → E","定向 C → B"},
                new String[]{"定向 D → B","定向 D → A"},new String[]{"定向 D → E","定向 D → A"},
                new String[]{"定向 E → B","定向 E → A"},new String[]{"定向 E → C","定向 E → A"},
                new String[]{"定向 E → D","定向 E → B"})){
            var child=names.get(pair[0]);var parent=names.get(pair[1]);if(child==null||parent==null)continue;
            // Mirrored traffic reverses physical path ordering and movement labels.
            double first=nearestCenter(child.get(0).start().position(),parent);
            double last=nearestCenter(child.get(child.size()-1).end().position(),parent);
            check(Math.min(first,last)<.06,"successive ramp moved off its parent: "+pair[0]+" / "+pair[1]+" gap="+Math.min(first,last));
        }
    }
    private static void terminalScope(){
        int untouched=0,changed=0,adapted=0;
        for(var style:List.of(InterchangeLayout.Style.TRUMPET,InterchangeLayout.Style.DOUBLE_TRUMPET,InterchangeLayout.Style.DIRECTIONAL_FIVE)){
            var plan=InterchangeLayout.place(style,new UUID(0,919),new Point3(0,0,0),.37,false,style.defaultLoops(),false,InterchangeLayout.Options.DEFAULT);
            for(var road:plan.roads()){
                var transition=InterchangeLayout.terminalTransition(road.edge());if(transition==null)continue;
                var source=road.edge().interchange();
                var raw=source.ribbon(road.start().position(),road.end().position(),road.edge().profile().width());
                var actual=InterchangeLayout.applyTerminalSection(road.edge(),raw);
                var plain=new RoadRibbon(raw.stations().stream().map(s->new RoadRibbon.Station(s.center(),s.rightX(),s.rightZ(),s.length(),1)).toList());
                check(InterchangeLayout.applyTerminalSection(road.edge(),plain)==plain,"a full-width terminal path lost the straight-strip fast path");untouched++;
                if(source.knots().stream().allMatch(k->Math.abs(k.width()-road.edge().profile().width())<1e-8)){
                    check(actual==raw,"a full-width work piece lost the unmodified straight-strip fast path");
                }else{
                    check(actual.stations().stream().allMatch(s->s.widening()!=null),"mixed terminal work piece cannot interpolate its mapped shoulders");changed++;
                }
                // A fitting stores the surveyed, scaled path alongside its original
                // template reference, and may replace the nominal road section. Its
                // actual edges must keep the fitted width at both scale extremes.
                for(double scale:new double[]{.85,1.15}){
                    var profile=StandardSections.divided(scale<1?2:8,scale<1?CrossSection.RoadClass.ORDINARY:CrossSection.RoadClass.HIGHWAY,scale<1?"yellow":"green");
                    var knots=source.knots().stream().map(k->new InterchangeLayout.Knot(k.point().mul(scale),k.width()*scale)).toList();
                    var piece=new InterchangeLayout.Piece(source.group(),source.style(),source.order(),source.name(),knots,source.knots(),source.terminalFlags());
                    var a=road.start().moved(knots.get(0).point());var b=road.end().moved(knots.get(knots.size()-1).point());
                    var fitted=new RoadGraph.Segment(a,b,road.edge().withProfile(profile).withInterchange(piece));
                    var path=fitted.ribbon();
                    for(int i=0;i<path.stations().size();i++){
                        var at=path.stations().get(i);double half=profile.width()/2;
                        double width=at.at(-half).distance(at.at(half))/Math.hypot(at.rightX(),at.rightZ());
                        check(Math.abs(width-knots.get(i).width())<1e-7,"fixed template throat changed an A-mode surveyed width");
                        check(at.widening()==null,"A-mode reference acquired a B-template lateral mapping");
                    }
                    check(InterchangeLayout.terminalTransition(fitted.edge())==null,"A-mode reference acquired fixed-throat paint");adapted++;
                }
            }
        }
        check(untouched>0&&changed>0&&adapted>0,"terminal scope did not exercise plain, tapered and fitted work pieces");
    }
    public static int run(){
        checks=0;crossingFaces=0;minimumGap=Double.POSITIVE_INFINITY;int layouts=0;
        var options=List.of(InterchangeLayout.Options.DEFAULT,
            new InterchangeLayout.Options(2,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.YELLOW,false),
            new InterchangeLayout.Options(8,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.GREEN,false));
        for(var style:List.of(InterchangeLayout.Style.TURBINE,InterchangeLayout.Style.CLOVER_INDIRECT))
            for(int mask:style.selectableLoops()?List.of(3,5,6,9,10,12):List.of(style.defaultLoops()))for(int i=0;i<options.size();i++){
                var plan=InterchangeLayout.place(style,new UUID(0,917),new Point3(75,41,-83),.37,i==1,mask,i==2,options.get(i));
                clearance(plan,41);layouts++;
                if(style==InterchangeLayout.Style.TURBINE){
                    var mains=plan.roads().stream().filter(r->!r.edge().profile().roadClass().connector()).toList();
                    double low=mains.stream().mapToDouble(r->r.start().position().y()).min().orElseThrow();
                    double high=mains.stream().mapToDouble(r->r.start().position().y()).max().orElseThrow();
                    check(Math.abs(high-low-14)<1e-7,"turbine main decks need room for the intermediate pair");
                    String turnSuffix=i==2?" 右转":" 左转";
                    var turns=RampMouths.layout(plan.roads()).alignments().stream().filter(a->name(a.pieces()).endsWith(turnSuffix)).toList();
                    check(turns.size()==4,"turbine omitted one turning movement");
                    long intermediate=turns.stream().filter(a->a.path().stations().stream().allMatch(s->s.center().y()<=high+1e-7)).count();
                    check(intermediate==2,"turbine must place exactly two winding ramps between the mainlines");
                    check(turns.stream().filter(a->a.path().stations().stream().anyMatch(s->s.center().y()>high+5.35)).count()==2,
                        "turbine must place exactly two winding ramps above the mainlines");
                }
            }
        for(var selected:options){
            var plan=InterchangeLayout.place(InterchangeLayout.Style.DIRECTIONAL_FIVE,new UUID(0,918),new Point3(0,0,0),.27,false,5,false,selected);
            nestedMouths(plan);layouts++;
        }
        terminalScope();
        check(crossingFaces>100,"no complete crossing polygons exercised");
        System.out.printf(Locale.ROOT,"Interchange geometry feedback: %d layouts, %d noncoplanar pavement intersections, minimum deck separation %.6f m, %d checks%n",layouts,crossingFaces,minimumGap,checks);
        return checks;
    }
    public static void main(String[] args){run();}
    private InterchangeGeometryFeedbackVerification(){}
}
