package com.sora.splineroads.graph;

import java.util.*;

/** A terminal keeps its inner lane and paints the closing outside lanes as a real taper. */
final class TerminalMarkings {
    private TerminalMarkings(){}
    private enum Kind { INNER, DIVIDER, OUTER, SHOULDER }
    private record Side(double retained,double motor,double rim,int lanes){}
    private record Source(Kind kind,double x,Side side){}

    static List<RoadPaint.Strip> apply(RoadGraph.Edge edge,RoadRibbon path,List<RoadPaint.Strip> source){
        var transition=InterchangeLayout.terminalTransition(edge);
        if(transition==null||path.stations().stream().noneMatch(s->transition.fraction(s)>1e-8))return source;
        var profile=edge.profile();var lanes=LaneTapers.lanes(profile);var sides=new HashMap<Integer,Side>();
        for(int sign:new int[]{-1,1}){
            var local=lanes.stream().filter(l->sign*l.center()>0).sorted(Comparator.comparingDouble(l->sign*l.center())).toList();
            var inner=local.get(0);var outer=local.get(local.size()-1);
            sides.put(sign,new Side(sign*inner.center()+inner.width()/2,sign*outer.center()+outer.width()/2,profile.width()/2-.2,local.size()));
        }
        double inner=lanes.stream().mapToDouble(l->Math.max(0,Math.abs(l.center())-l.width()/2)).min().orElse(0);
        var definitions=new HashMap<Long,Source>();
        for(var line:RoadPaint.lines(profile)){
            var style=profile.markings().getOrDefault(line.key(),line.standard());
            Kind kind=RoadPaint.dividerFlow(profile,line.key())!=CrossSection.Flow.NONE?Kind.DIVIDER:
                Math.abs(line.x())<=inner+.2?Kind.INNER:line.key().startsWith("outer:")?Kind.OUTER:Kind.SHOULDER;
            var definition=new Source(kind,line.x(),sides.get(line.x()<0?-1:1));
            definitions.put(key(line.x()),definition);
            double split=.09+style.width()/2;
            definitions.put(key(line.x()-split),definition);definitions.put(key(line.x()+split),definition);
        }
        var result=new ArrayList<RoadPaint.Strip>(source.size());
        for(var strip:source){
            if(!strip.symbol().isEmpty()){result.add(strip);continue;}
            double x=(strip.left()+strip.right())/2;var definition=definitions.get(key(x));
            if(definition==null){result.add(strip);continue;}
            var kept=clip(strip,path,transition,definition);if(kept==null)continue;
            if(definition.kind()==Kind.INNER&&Math.abs(x)<1e-7){
                add(result,kept,path,transition,definition,-1);add(result,kept,path,transition,definition,1);
            }else add(result,kept,path,transition,definition,Math.signum(x));
        }
        for(int side:new int[]{-1,1})if(sides.get(side).lanes()>1)closure(result,edge,path,transition,sides.get(side),side);
        return List.copyOf(result);
    }
    private static long key(double x){return Math.round(x*1_000_000);}
    private static double physical(RoadRibbon.Station at,double x){
        var delta=at.at(x).sub(at.center());
        return (delta.x()*at.rightX()+delta.z()*at.rightZ())/(at.rightX()*at.rightX()+at.rightZ()*at.rightZ());
    }
    private static double smooth(double t){t=Math.max(0,Math.min(1,t));return t*t*(3-2*t);}
    /** Close the extra lanes early, then keep one constant usable lane beside the median. */
    static double closureBoundary(RoadRibbon.Station at,InterchangeLayout.TerminalTransition transition,double retained,double motor,int side){
        double outside=Math.abs(physical(at,side*motor)),inside=Math.abs(physical(at,side*retained));
        return outside+(inside-outside)*smooth(transition.fraction(at)/.4);
    }
    private static double boundary(RoadRibbon.Station at,InterchangeLayout.TerminalTransition transition,Side spec,int side){
        return closureBoundary(at,transition,spec.retained(),spec.motor(),side);
    }
    private static double room(RoadRibbon.Station at,InterchangeLayout.TerminalTransition transition,Source source){
        double f=transition.fraction(at);if(f<1e-9)return 1;
        int side=source.x()<0?-1:1;
        if(source.kind()==Kind.DIVIDER)
            return boundary(at,transition,source.side(),side)-Math.abs(physical(at,source.x()))-.16;
        if(source.kind()==Kind.SHOULDER)
            return (source.side().rim()-Math.abs(source.x()))*(1-f)-.22;
        return 1;
    }
    private static RoadPaint.Strip clip(RoadPaint.Strip strip,RoadRibbon path,InterchangeLayout.TerminalTransition transition,Source source){
        double a=room(strip.a(),transition,source),b=room(strip.b(),transition,source);
        if(a>=0&&b>=0)return strip;if(a<0&&b<0)return null;
        double lo=strip.a().length(),hi=strip.b().length();
        for(int i=0;i<16;i++){double mid=(lo+hi)/2;if((room(path.station(mid),transition,source)>=0)==(a>=0))lo=mid;else hi=mid;}
        var cut=path.station((lo+hi)/2);
        return new RoadPaint.Strip(a<0?cut:strip.a(),b<0?cut:strip.b(),strip.left(),strip.right(),strip.lift(),strip.color(),strip.directionArrow(),strip.centralDivider(),strip.symbol());
    }
    private static void add(List<RoadPaint.Strip> out,RoadPaint.Strip strip,RoadRibbon path,
                            InterchangeLayout.TerminalTransition transition,Source source,double side){
        double a=transition.fraction(strip.a()),b=transition.fraction(strip.b()),cutoff=.12;
        if(source.kind()==Kind.INNER&&(a-cutoff)*(b-cutoff)<-1e-12){
            double length=strip.a().length()+(strip.b().length()-strip.a().length())*(cutoff-a)/(b-a);
            var cut=path.station(length);
            emit(out,new RoadPaint.Strip(strip.a(),cut,strip.left(),strip.right(),strip.lift(),strip.color(),strip.directionArrow(),strip.centralDivider(),strip.symbol()),transition,source,side);
            emit(out,new RoadPaint.Strip(cut,strip.b(),strip.left(),strip.right(),strip.lift(),strip.color(),strip.directionArrow(),strip.centralDivider(),strip.symbol()),transition,source,side);
        }else emit(out,strip,transition,source,side);
    }
    private static void emit(List<RoadPaint.Strip> out,RoadPaint.Strip strip,InterchangeLayout.TerminalTransition transition,Source source,double side){
        double x=(strip.left()+strip.right())/2;
        double fraction=(transition.fraction(strip.a())+transition.fraction(strip.b()))/2;
        if(fraction<1e-8){if(side<=0||Math.abs(x)>1e-7)out.add(strip);return;}
        int color=source.kind()==Kind.INNER&&fraction>=.12?RoadPaint.WHITE_COLOR:strip.color();
        var a=relocate(strip.a(),transition,source,x,side);var b=relocate(strip.b(),transition,source,x,side);
        out.add(new RoadPaint.Strip(a,b,strip.left(),strip.right(),strip.lift(),color,strip.directionArrow(),strip.centralDivider(),strip.symbol()));
    }
    private static RoadRibbon.Station relocate(RoadRibbon.Station at,InterchangeLayout.TerminalTransition transition,Source source,double x,double side){
        double fraction=transition.fraction(at);
        double target=switch(source.kind()){
            case INNER->x+(side*.7-x)*fraction;
            case OUTER->x+(side*5.3-x)*fraction;
            case SHOULDER,DIVIDER->physical(at,x);
        };
        return relocated(at,transition,target,x);
    }
    private static RoadRibbon.Station relocated(RoadRibbon.Station at,InterchangeLayout.TerminalTransition transition,double target,double sourceX){
        var middle=at.at(transition.sourceOffset(at,target));
        var center=middle.sub(new Point3(at.rightX()*sourceX,at.crossGrade()*sourceX,at.rightZ()*sourceX));
        return new RoadRibbon.Station(center,at.rightX(),at.rightZ(),at.length(),1,null,at.crossGrade());
    }
    private static void closure(List<RoadPaint.Strip> out,RoadGraph.Edge edge,RoadRibbon path,
                                InterchangeLayout.TerminalTransition transition,Side spec,int side){
        double from=path.stations().get(0).length(),to=path.length();
        // The boundary and hatch use the same measured taper; no dashed paint can enter its closed side.
        for(double d=from;d<to-1e-7;){
            double next=Math.min(to,d+1);var a=path.station(d);var b=path.station(next);
            double innerA=boundary(a,transition,spec,side),innerB=boundary(b,transition,spec,side);
            double outerA=Math.abs(physical(a,side*spec.motor())),outerB=Math.abs(physical(b,side*spec.motor()));
            if(Math.min(outerA-innerA,outerB-innerB)>.18){
                double key=side*spec.retained();
                out.add(new RoadPaint.Strip(relocated(a,transition,side*innerA,key),relocated(b,transition,side*innerB,key),key-.075,key+.075,RoadPaint.SURFACE_LIFT,RoadPaint.WHITE_COLOR));
            }
            d=next;
        }
        double phase=edge.paintPhase(),pitch=4,slant=1.6;
        for(double d=Math.floor((from+phase-slant)/pitch)*pitch-phase;d<to;d+=pitch){
            double a=Math.max(from,d),b=Math.min(to,d+slant);if(b<=a+1e-7)continue;
            var first=path.station(a);var last=path.station(b);
            double ia=boundary(first,transition,spec,side),ib=boundary(last,transition,spec,side);
            double oa=Math.abs(physical(first,side*spec.motor())),ob=Math.abs(physical(last,side*spec.motor()));
            if(Math.min(oa-ia,ob-ib)<.38)continue;
            double t0=(a-d)/slant,t1=(b-d)/slant;
            var p=first.at(transition.sourceOffset(first,side*((oa-.1)*(1-t0)+(ia+.1)*t0)));
            var q=last.at(transition.sourceOffset(last,side*((ob-.1)*(1-t1)+(ib+.1)*t1)));
            var delta=q.sub(p);double length=Math.hypot(delta.x(),delta.z());if(length<.1)continue;
            double nx=-delta.z()/length,nz=delta.x()/length;
            out.add(new RoadPaint.Strip(new RoadRibbon.Station(p,nx,nz,a),new RoadRibbon.Station(q,nx,nz,b),-.09,.09,RoadPaint.SURFACE_LIFT,RoadPaint.WHITE_COLOR));
        }
    }
}
