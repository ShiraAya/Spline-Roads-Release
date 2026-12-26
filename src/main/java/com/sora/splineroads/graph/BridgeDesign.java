package com.sora.splineroads.graph;

import java.util.*;
import java.util.function.DoubleUnaryOperator;

/** Bridge stations follow the complete authored alignment, including across construction sections. */
public final class BridgeDesign {
    public enum Type {
        STANDARD("普通高架",24),BEAM("小河梁桥",32),OVERPASS("跨线桥",64),ARCH("大河拱桥",96),
        CABLE("斜拉桥",192),SUSPENSION("悬索桥",256),VIADUCT("跨海连续梁",64),EMPTY("空桥梁",24);
        public final String label;public final double span;
        Type(String label,double span){this.label=label;this.span=span;}
    }
    public enum Extension {
        OFF("关闭"), START("仅起点"), END("仅终点"), BOTH("两端");
        public final String label;
        Extension(String label){this.label=label;}
    }
    public record Settings(Type type,double span,double rise,double maxGrade,double tunnelDepth,Extension extension,boolean tunnelWall){
        // Retain the descriptor used by older callers and profiles.
        public Settings(Type type,double span,double rise,double maxGrade,double tunnelDepth,Extension extension){
            this(type,span,rise,maxGrade,tunnelDepth,extension,false);
        }
        public Settings withTunnelWall(boolean enabled){
            return enabled==tunnelWall?this:new Settings(type,span,rise,maxGrade,tunnelDepth,extension,enabled);
        }
        public Settings(Type type,double span,double rise,double maxGrade,double tunnelDepth){this(type,span,rise,maxGrade,tunnelDepth,Extension.OFF);}
        public Settings(Type type,double span,double rise,double maxGrade){this(type,span,rise,maxGrade,0);}
        public static final Settings DEFAULT=new Settings(Type.STANDARD,24,0,0);
        public Settings {
            Objects.requireNonNull(type);Objects.requireNonNull(extension);
            if(!Double.isFinite(span)||span<12||span>2048||!Double.isFinite(rise)||rise<0||rise>96||
                !Double.isFinite(maxGrade)||maxGrade<0||!Double.isFinite(tunnelDepth)||tunnelDepth<0||tunnelDepth>96)throw new IllegalArgumentException("桥跨 12–2048 米，抬升或下潜 0–96 米，建议坡度须为非负有限数");
        }
        public double girderDepth(){
            return switch(type){case STANDARD->0;case BEAM->.7;case OVERPASS->.9;default->1.2;};
        }
    }
    /** A wall edit is local to a surveyed bore. Re-fitting its selected middle piece
     * would apply the original dip a second time and move the shared approach nodes. */
    public static List<RoadGraph.Segment> prepareEdit(List<RoadGraph.Segment> ordered, RoadGraph graph){
        boolean changed=false;
        var preserved=new ArrayList<RoadGraph.Segment>(ordered.size());
        for(var proposed:ordered){
            var next=proposed.edge();
            var installed=graph.segment(next.id());
            if(installed==null||!next.structure().tunnel()||installed.edge().structure()!=next.structure())return prepare(ordered);
            var old=installed.edge();
            var design=next.profile().bridge();
            if(!old.profile().bridge().withTunnelWall(design.tunnelWall()).equals(design))return prepare(ordered);
            changed|=old.profile().bridge().tunnelWall()!=design.tunnelWall();
            preserved.add(new RoadGraph.Segment(installed.start(),installed.end(),old.withProfile(old.profile().withBridge(design))));
        }
        return changed?List.copyOf(preserved):prepare(ordered);
    }
    private static final RoadFixtures.Surface CONCRETE=RoadFixtures.Surface.CONCRETE,METAL=RoadFixtures.Surface.METAL;
    private static final int GRAY=0xffb6bbbe,STEEL=0xffa6b4bd,ARCH=0xffac7464;
    private record Height(double y,double slope){}
    private static Height transition(double d,double run,double a,double b,double startSlope,double endSlope){
        double t=Math.max(0,Math.min(1,d/run)),t2=t*t;
        return new Height(a+(b-a)*(3*t2-2*t2*t)+run*(startSlope*t*(1-t)*(1-t)+endSlope*t2*(t-1)),
                (b-a)*6*t*(1-t)/run+startSlope*(1-4*t+3*t2)+endSlope*(3*t2-2*t));
    }
    private static double slope(Point3 a,Point3 b){
        return (b.y()-a.y())/Math.max(1e-9,Math.hypot(b.x()-a.x(),b.z()-a.z()));
    }
    private static Point3 atY(Point3 p,double y){return new Point3(p.x(),y,p.z());}
    private static double horizontal(Point3 a,Point3 b){return Math.hypot(a.x()-b.x(),a.z()-b.z());}
    private static boolean gradeFits(RoadCurve c,double limit,int depth){
        var a=c.start();var b=c.out();var d=c.in();var e=c.end();
        double length=horizontal(a,e);if(length<1e-8)return Math.abs(e.y()-a.y())<1e-7;
        double dx=(e.x()-a.x())/length,dz=(e.z()-a.z())/length;
        var legs=List.of(b.sub(a),d.sub(b),e.sub(d));
        if(legs.stream().allMatch(v->Math.abs(v.y())<=limit*(v.x()*dx+v.z()*dz)+1e-8))return true;
        if(depth==16||Math.abs(slope(a,b))>limit+1e-7||Math.abs(slope(d,e))>limit+1e-7)return false;
        var halves=c.split(.5);return gradeFits(halves.first(),limit,depth+1)&&gradeFits(halves.second(),limit,depth+1);
    }
    /** Fit the complete bridge before splitting it into junction arms or queued construction pieces. */
    public static List<RoadGraph.Segment> prepare(List<RoadGraph.Segment> roads){
        if(roads.isEmpty())return roads;
        var fitted=fit(roads);var design=roads.get(0).edge().profile().bridge();
        var extension=design.extension();
        double limit=design.maxGrade()>0?design.maxGrade():(roads.get(0).edge().structure().tunnel()?.2:.5);
        if(extension==Extension.OFF||suggestedGradeFits(fitted,limit))return fitted;
        // Explicit automatic extension still tries to attain the requested grade,
        // but an unattainable suggestion never rejects the authored bridge.
        var first=roads.get(0).curve();var last=roads.get(roads.size()-1).curve();
        if(Math.abs(slope(first.start(),first.out()))>limit||Math.abs(slope(last.in(),last.end()))>limit)return fitted;
        double lo=0,hi=8;List<RoadGraph.Segment> best;
        while(true){
            var candidate=fit(extend(roads,extension,hi));
            if(suggestedGradeFits(candidate,limit)){best=candidate;break;}
            if(hi>=16384)return fitted;
            lo=hi;hi*=2;
        }
        while(hi-lo>1){
            double mid=Math.floor((lo+hi)/2);var candidate=fit(extend(roads,extension,mid));
            if(suggestedGradeFits(candidate,limit)){best=candidate;hi=mid;}else lo=mid;
        }
        return best;
    }
    private static boolean suggestedGradeFits(List<RoadGraph.Segment> roads,double limit){
        return roads.stream().allMatch(s->gradeFits(s.curve(),limit,0));
    }
    private static List<RoadGraph.Segment> extend(List<RoadGraph.Segment> roads,Extension mode,double extra){
        var result=new ArrayList<>(roads);
        for(boolean start:new boolean[]{true,false}){
            if(start&&mode==Extension.END||!start&&mode==Extension.START)continue;
            int index=start?0:result.size()-1;
            var road=result.get(index);var c=road.curve();
            var tangent=c.tangent(start?0:1);double h=Math.hypot(tangent.x(),tangent.z());
            if(h<1e-8)throw new IllegalArgumentException("桥隧端点缺少可延长的水平方向");
            double amount=(start?-1:1)*extra/(mode==Extension.BOTH?2:1);
            var delta=new Point3(tangent.x()*amount/h,0,tangent.z()*amount/h);
            var a=start?road.start().moved(c.start().add(delta)):road.start();
            var b=start?road.end():road.end().moved(c.end().add(delta));
            var out=c.out().add(delta.mul(start?2./3:1./3));var in=c.in().add(delta.mul(start?1./3:2./3));
            out=atY(out,a.position().y()+slope(c.start(),c.out())*horizontal(a.position(),out));
            in=atY(in,b.position().y()-slope(c.in(),c.end())*horizontal(b.position(),in));
            result.set(index,road.reshaped(a,b,out,in));
        }
        return result;
    }
    private static List<RoadGraph.Segment> fit(List<RoadGraph.Segment> roads){
        if(roads.isEmpty())return roads;
        var first=roads.get(0);var last=roads.get(roads.size()-1);var design=first.edge().profile().bridge();
        boolean tunnel=first.edge().structure().tunnel();
        if((!tunnel&&first.edge().structure()!=RoadGraph.Structure.ELEVATED)||design.equals(Settings.DEFAULT))return roads;
        boolean reshape=tunnel?design.tunnelDepth()>0:design.rise()>0;
        double approach=tunnel?.45:.30;
        double total=roads.stream().mapToDouble(s->s.ribbon().length()).sum();
        double startY=first.start().position().y(),endY=last.end().position().y(),high=tunnel?Math.min(startY,endY)-design.tunnelDepth():Math.max(startY,endY)+design.rise();
        double startSlope=slope(first.start().position(),first.edge().out()),endSlope=slope(last.edge().in(),last.end().position());
        var shaped=new ArrayList<RoadGraph.Segment>();var nodes=new HashMap<UUID,RoadGraph.Node>();double offset=0;
        for(var road:roads){
            double length=road.ribbon().length();var cuts=new ArrayList<Double>();
            if(reshape)for(double target:new double[]{total*approach,total*(1-approach)}){
                double local=target-offset;if(local>1e-5&&local<length-1e-5)cuts.add(local);
            }
            var pieces=cuts.isEmpty()?List.of(road):RoadJunctions.splitAtMeters(road,cuts.stream().mapToDouble(Double::doubleValue).toArray());
            double local=0;
            for(var part:pieces){
                double end=local+part.ribbon().length();var curve=part.curve();
                if(reshape){
                    Height[] ends=new Height[2];int i=0;
                    for(double d:new double[]{offset+local,offset+end}){
                        ends[i++]=d<=total*approach?transition(d,total*approach,startY,high,startSlope,0):
                            d>=total*(1-approach)?transition(d-total*(1-approach),total*approach,high,endY,0,endSlope):new Height(high,0);
                    }
                    var a=atY(curve.start(),ends[0].y());var b=atY(curve.end(),ends[1].y());
                    var out=atY(curve.out(),a.y()+ends[0].slope()*horizontal(a,curve.out()));
                    var in=atY(curve.in(),b.y()-ends[1].slope()*horizontal(b,curve.in()));
                    var left=part.start().moved(a);var right=part.end().moved(b);
                    nodes.putIfAbsent(left.id(),left);nodes.putIfAbsent(right.id(),right);
                    part=part.reshaped(nodes.get(left.id()),nodes.get(right.id()),out,in);
                }
                shaped.add(part);local=end;
            }
            offset+=length;
        }
        double finished=shaped.stream().mapToDouble(s->s.ribbon().length()).sum();offset=0;
        var result=new ArrayList<RoadGraph.Segment>();
        for(var part:shaped){
            var edge=part.edge();
            result.add(new RoadGraph.Segment(part.start(),part.end(),edge.withSupports(edge.supports().withRun(offset,finished))));
            offset+=part.ribbon().length();
        }
        return List.copyOf(result);
    }
    private record Span(List<RoadFixtures.Part> out,RoadRibbon ribbon,double offset,double half,double run,List<RoadEnvelope.Deck> deck){
        double end(){return offset+ribbon.length();}
        Point3 point(double d,double lateral,double up){
            return ribbon.station(d-offset).at(lateral).add(new Point3(0,up,0));
        }
        boolean owns(double d){return d>=offset-1e-7&&(d<end()-1e-7||Math.abs(end()-run)<1e-6&&d<=end()+1e-7);}
        void post(double d,double x,double low,double high,double size,int color,RoadFixtures.Surface mat){
            if(owns(d)&&high>low){var foot=point(d,x,low);out.add(new RoadFixtures.Part(foot,foot,size,high-low,color,true,true).withSurface(mat));}
        }
        void across(double d,double reach,double y,double w,double h,int color,RoadFixtures.Surface mat){
            if(owns(d))out.add(new RoadFixtures.Part(point(d,-reach,y),point(d,reach,y),w,h,color,true,true).withSurface(mat));
        }
        void bearingAcross(double d,double reach,double y,double w,double h,int color,RoadFixtures.Surface mat){
            if(!owns(d))return;
            var beam=new RoadFixtures.Part(point(d,-reach,y),point(d,reach,y),w,h,color,true,true).withSurface(mat);
            double lower=0;
            for(var contact:beam.collision())for(var roof:deck)for(var p:RoadEnvelope.overlap(roof,contact))
                lower=Math.max(lower,contact.yAt(p)-(p.y()-roof.thickness())+1e-6);
            var shift=new Point3(0,-lower,0);
            out.add(new RoadFixtures.Part(beam.a().add(shift),beam.b().add(shift),w,h,color,true,true).withSurface(mat));
        }
        void beam(double from,double to,double x,DoubleUnaryOperator height,double width,double thick,int color,RoadFixtures.Surface mat){
            double begin=Math.max(offset,from),finish=Math.min(end(),to);if(finish<=begin+1e-7)return;
            double d=begin;
            while(d<finish-1e-7){
                double next=Math.min(finish,d+3);
                out.add(new RoadFixtures.Part(point(d,x,height.applyAsDouble(d)),point(next,x,height.applyAsDouble(next)),width,thick,color,true,true).withSurface(mat));d=next;
            }
        }
    }
    /** Structural deck outside the authored road edge, shared with supported lamp seats. */
    public static double ledgeWidth(RoadGraph.Segment road){
        if(road.edge().structure()!=RoadGraph.Structure.ELEVATED||!road.edge().rail().sources().isEmpty())return 0;
        return switch(road.edge().profile().bridge().type()){
            case CABLE,SUSPENSION,EMPTY->2.1;
            case ARCH->1.25;
            case VIADUCT->.9;
            default->0;
        };
    }
    public static void structure(List<RoadFixtures.Part> out,RoadGraph.Segment road,RoadRibbon ribbon){
        var edge=road.edge();var design=edge.profile().bridge();
        if(edge.structure()!=RoadGraph.Structure.ELEVATED||design.type()==Type.STANDARD||!edge.rail().sources().isEmpty())return;
        var layout=edge.supports();double run=layout.runLength()>0?layout.runLength():ribbon.length();
        var span=new Span(out,ribbon,layout.offset(),edge.profile().width()/2,run,supportingDeck(road,ribbon));
        int count=Math.max(1,(int)Math.ceil(run/design.span()-.001));double pitch=run/count,depth=design.girderDepth();
        for(int side:new int[]{-1,1}){
            span.beam(span.offset(),span.end(),side*span.half()*.62,d->-RoadEnvelope.THICKNESS-depth,Math.min(2.4,span.half()*.4),depth,GRAY,CONCRETE);
            if(design.type()!=Type.BEAM&&design.type()!=Type.OVERPASS){
                out.addAll(ledgeParts(road,ribbon,side));
            }
        }
        // Level mounting pads carry the complete square lamp base on sloped
        // approaches. The old flat base penetrated the uphill half of its own
        // bridge deck, so normal obstacle checks rejected otherwise valid lamps.
        for(var lamp:edge.streetLights()){
            var footing=lampFooting(road,ribbon,lamp.foot());
            if(footing==null||lamp.bracket()||Math.abs(lamp.foot().y()-footing.high())>.005)continue;
            double height=lamp.foot().y()-footing.low();
            if(height>1e-5){var bottom=new Point3(lamp.foot().x(),footing.low(),lamp.foot().z());
                out.add(new RoadFixtures.Part(bottom,bottom,.38,height,GRAY,true,true).withSurface(CONCRETE));}
        }
        for(int i=Math.max(0,(int)(span.offset()/pitch));i<count&&i*pitch<span.end();i++){
            double trim=Math.min(6,pitch*.12),from=i*pitch+(i==0?trim:0),to=(i+1)*pitch-(i+1==count?trim:0);
            if(design.type()==Type.ARCH)arch(span,from,to);
            if(design.type()==Type.CABLE||design.type()==Type.SUSPENSION)cables(span,from,to,design.type());
        }
    }
    /** Exact same edge panels supply visible support and the lamp survey. */
    private static List<RoadFixtures.Part> ledgeParts(RoadGraph.Segment road,RoadRibbon path,int side){
        double ledge=ledgeWidth(road);if(ledge<=0)return List.of();
        var out=new ArrayList<RoadFixtures.Part>();double half=road.edge().profile().width()/2;
        for(int i=1;i<path.stations().size();i++){
            var a=path.stations().get(i-1);var b=path.stations().get(i);
            var a0=a.at(side*half);var a1=a.at(side*(half+ledge));
            var b0=b.at(side*half);var b1=b.at(side*(half+ledge));
            var down=new Point3(0,-RoadEnvelope.THICKNESS,0);
            out.add(new RoadFixtures.Part(a0.mix(a1,.5).add(down),b0.mix(b1,.5).add(down),1,RoadEnvelope.THICKNESS,
                    GRAY,true,true,a1.sub(a0),b1.sub(b0),CONCRETE));
        }
        return out;
    }
    public record LampFooting(double low,double high){}
    /** Full base-footprint survey, including diagonal placements and the actual
     * triangle interpolation. A centre-only height misses the uphill corners. */
    public static LampFooting lampFooting(RoadGraph.Segment road,RoadRibbon path,Point3 foot){
        if(ledgeWidth(road)<=0)return null;
        double station=Gantries.project(path,foot);var row=path.station(station);var delta=foot.sub(row.center());
        int side=delta.x()*row.rightX()+delta.z()*row.rightZ()<0?-1:1;
        var deck=new ArrayList<RoadEnvelope.Deck>();
        for(var part:ledgeParts(road,path,side)){
            var p=part.top();
            // Narrow the probe to the local panel before triangle clipping.
            double lowX=p.stream().mapToDouble(Point3::x).min().orElseThrow(),highX=p.stream().mapToDouble(Point3::x).max().orElseThrow();
            double lowZ=p.stream().mapToDouble(Point3::z).min().orElseThrow(),highZ=p.stream().mapToDouble(Point3::z).max().orElseThrow();
            if(highX<foot.x()-.19||lowX>foot.x()+.19||highZ<foot.z()-.19||lowZ>foot.z()+.19)continue;
            deck.add(new RoadEnvelope.Deck(p.get(0),p.get(1),p.get(2),0,0));
            deck.add(new RoadEnvelope.Deck(p.get(0),p.get(2),p.get(3),0,0));
        }
        for(int x:new int[]{-1,1})for(int z:new int[]{-1,1}){
            var corner=new Point3(foot.x()+x*.19,0,foot.z()+z*.19);
            if(deck.stream().noneMatch(d->d.containsXZ(corner)))return null;
        }
        double low=Double.POSITIVE_INFINITY,high=Double.NEGATIVE_INFINITY;
        for(var panel:deck){var bounds=panel.heights(foot.x()-.19,foot.z()-.19,foot.x()+.19,foot.z()+.19);
            if(bounds!=null){low=Math.min(low,bounds[0]);high=Math.max(high,bounds[1]);}}
        return Double.isFinite(low)&&Double.isFinite(high)?new LampFooting(low,high):null;
    }
    private static List<RoadEnvelope.Deck> supportingDeck(RoadGraph.Segment road,RoadRibbon path){
        var result=new ArrayList<>(RoadEnvelope.decks(path,road.edge().profile(),0));
        double ledge=ledgeWidth(road),half=road.edge().profile().width()/2;
        if(ledge>0)for(int side:new int[]{-1,1})for(int i=1;i<path.stations().size();i++){
            var a=path.stations().get(i-1);var b=path.stations().get(i);
            var p=a.at(side*half);var q=a.at(side*(half+ledge));var r=b.at(side*(half+ledge));var t=b.at(side*half);
            result.add(new RoadEnvelope.Deck(p,q,r,0,i));result.add(new RoadEnvelope.Deck(p,r,t,0,i));
        }
        // A construction cut can bisect the bearing footprint. Carry the
        // endpoint tangent through that small missing half instead of fitting
        // only the higher half of a graded beam to its owning work piece.
        for(boolean start:new boolean[]{true,false}){
            var row=path.station(start?0:path.length());var tangent=road.curve().tangent(start?0:1);
            double horizontal=Math.hypot(tangent.x(),tangent.z());if(horizontal<1e-8)continue;
            var delta=tangent.mul((start?-1:1)*4/horizontal);
            var a=row.at(-half-ledge);var b=row.at(half+ledge);var c=b.add(delta);var d=a.add(delta);
            result.add(new RoadEnvelope.Deck(a,b,c,0,0));result.add(new RoadEnvelope.Deck(a,c,d,0,0));
        }
        return result;
    }
    private static void arch(Span s,double a,double b){
        double n=b-a,rise=Math.min(28,Math.max(7,n*.22)),x=s.half()+.8;
        DoubleUnaryOperator h=d->{double t=(d-a)/n;return 1+4*rise*t*(1-t);};
        for(int side:new int[]{-1,1}){
            s.beam(a,b,side*x,h,.8,.8,ARCH,METAL);
            int steps=Math.max(12,(int)Math.ceil(n/3));for(int j=0;j<=steps;j+=2){
                double d=a+n*j/steps;s.post(d,side*x,-.35,h.applyAsDouble(d),j==0||j==steps?.8:.18,GRAY,METAL);
            }
        }
        for(double f:new double[]{.3,.5,.7})s.across(a+n*f,x,h.applyAsDouble(a+n*f),.45,.5,ARCH,METAL);
    }
    private static void cables(Span s,double a,double b,Type type){
        double n=b-a,tower=Math.max(12,n*(type==Type.CABLE?.22:.18)),w=Math.min(7,1.5+Math.max(0,tower-24)*.035);
        double x=s.half()+.55+w*.71,brace=Math.max(1.1,w*.7),stay=Math.min(.8,.14+Math.max(0,tower-24)*.003);
        for(double f:new double[]{.2,.8}){
            double top=a+n*f;
            for(int side:new int[]{-1,1})s.post(top,side*x,-.35,tower,w,GRAY,CONCRETE);
            s.across(top,x,tower*.8,brace,brace,GRAY,CONCRETE);s.bearingAcross(top,x,-1.55,Math.max(2.4,w+.4),1.2,GRAY,CONCRETE);
            if(type==Type.CABLE)for(int j=0;j<=10;j++){
                double t=(f<.5?0:.5)+j*.05,anchor=a+n*t;if(Math.abs(f-t)<.03)continue;
                for(int side:new int[]{-1,1})s.beam(Math.min(anchor,top),Math.max(anchor,top),side*x,d->.12+(tower-.92)*(d-anchor)/(top-anchor),stay,stay+.02,STEEL,METAL);
            }
        }
        if(type==Type.SUSPENSION){
            DoubleUnaryOperator h=d->{double t=(d-a)/n;return t<.2?1+(tower-1)*t/.2:t>.8?1+(tower-1)*(1-t)/.2:tower*.35+tower*.65*Math.pow((t-.5)/.3,2);};
            int steps=Math.max(24,(int)Math.ceil(n/3));
            for(int side:new int[]{-1,1}){
                double saddle=w*.5;
                s.beam(a,a+.2*n-saddle,side*x,h,.32,.35,STEEL,METAL);
                s.beam(a+.2*n+saddle,a+.8*n-saddle,side*x,h,.32,.35,STEEL,METAL);
                s.beam(a+.8*n+saddle,b,side*x,h,.32,.35,STEEL,METAL);
                for(int j=0;j<=steps;j+=2){double d=a+n*j/steps;if(Math.min(Math.abs(d-a-.2*n),Math.abs(d-a-.8*n))<=saddle+.06)continue;s.post(d,side*x,.1,h.applyAsDouble(d),.12,STEEL,METAL);}
            }
        }
    }
    private BridgeDesign(){}
}
