package com.sora.splineroads.graph;

import java.util.*;

/** Paint is specified separately from drivable bands and clipped by the same station limits as the surface. */
public final class RoadPaint {
    public static final double SURFACE_LIFT=.036;
    public static final int WHITE_COLOR=0xf8f8f4;
    /** Saved PAINT provenance, not a textured surface. It survives form clipping and serialization. */
    public static final String DIRECTION_ARROW_MATERIAL="splineroads:paint/direction_arrow";
    public static final String CENTRAL_DIVIDER_MATERIAL="splineroads:paint/central_divider";
    public static final String SYMBOL_MATERIAL="splineroads:paint/symbol/";
    private static final double APPROACH_SOLID=12;
    public enum Stroke { ABSENT, SOLID, DASH }
    public enum Pattern {
        NONE("隐藏",false,Stroke.ABSENT), WHITE("白实线",false,Stroke.SOLID), DASH_WHITE("白虚线",false,Stroke.DASH),
        YELLOW("黄实线",true,Stroke.SOLID), DASH_YELLOW("黄虚线",true,Stroke.DASH),
        DOUBLE_WHITE("双白实线",false,Stroke.SOLID,Stroke.SOLID), DOUBLE_YELLOW("双黄实线",true,Stroke.SOLID,Stroke.SOLID),
        WHITE_SD("左实右虚（白）",false,Stroke.SOLID,Stroke.DASH), WHITE_DS("左虚右实（白）",false,Stroke.DASH,Stroke.SOLID),
        YELLOW_SD("左实右虚（黄）",true,Stroke.SOLID,Stroke.DASH), YELLOW_DS("左虚右实（黄）",true,Stroke.DASH,Stroke.SOLID);
        public final String label;public final boolean yellow;final List<Stroke> strokes;
        Pattern(String label,boolean yellow,Stroke... strokes){this.label=label;this.yellow=yellow;this.strokes=List.of(strokes);}
    }
    public record Range(double from,double to,Pattern pattern){
        public Range{
            if(!Double.isFinite(from)||!Double.isFinite(to)||from>=to||!dividerPattern(pattern))
                throw new IllegalArgumentException("车道分界线区间或线型无效");
        }
    }
    public static boolean dividerPattern(Pattern p){
        return p!=null&&switch(p){case WHITE,DASH_WHITE,WHITE_SD,WHITE_DS,YELLOW,DASH_YELLOW,YELLOW_SD,YELLOW_DS->true;default->false;};
    }
    public record Style(Pattern pattern,double width,List<Range> ranges){
        public Style(Pattern pattern,double width){this(pattern,width,List.of());}
        public Style{
            Objects.requireNonNull(pattern);if(!Double.isFinite(width)||width<=0)throw new IllegalArgumentException("标线宽度须为正数");
            ranges=List.copyOf(ranges);if(ranges.size()>256)throw new IllegalArgumentException("单根分界线的局部设置超过 256 段");
            double end=Double.NEGATIVE_INFINITY;for(var r:ranges){if(r.from()<end)throw new IllegalArgumentException("标线区间重叠");end=r.to();}
        }
        public Style paint(Range change){
            var next=new ArrayList<Range>();
            for(var old:ranges){
                if(old.to()<=change.from()||old.from()>=change.to()){next.add(old);continue;}
                if(old.from()<change.from())next.add(new Range(old.from(),change.from(),old.pattern()));
                if(old.to()>change.to())next.add(new Range(change.to(),old.to(),old.pattern()));
            }
            next.add(change);next.sort(Comparator.comparingDouble(Range::from));
            var merged=new ArrayList<Range>();
            for(var r:next){
                if(!merged.isEmpty()){
                    var prev=merged.get(merged.size()-1);
                    if(prev.pattern()==r.pattern()&&Math.abs(prev.to()-r.from())<1e-7){merged.set(merged.size()-1,new Range(prev.from(),r.to(),r.pattern()));continue;}
                }
                merged.add(r);
            }
            return new Style(pattern,width,merged);
        }
    }
    public record Line(String key,String name,double x,double height,Style standard){}
    /** A symbol ID joins every disconnected stroke of one indivisible ground glyph. */
    public record Strip(RoadRibbon.Station a,RoadRibbon.Station b,double left,double right,double lift,int color,boolean directionArrow,boolean centralDivider,String symbol){
        public Strip(RoadRibbon.Station a,RoadRibbon.Station b,double left,double right,double lift,int color){this(a,b,left,right,lift,color,false,false,"");}
        public Strip(RoadRibbon.Station a,RoadRibbon.Station b,double left,double right,double lift,int color,boolean directionArrow){this(a,b,left,right,lift,color,directionArrow,false,"");}
        public Strip(RoadRibbon.Station a,RoadRibbon.Station b,double left,double right,double lift,int color,boolean directionArrow,boolean centralDivider){this(a,b,left,right,lift,color,directionArrow,centralDivider,"");}
        public Strip withSymbol(String key){return new Strip(a,b,left,right,lift,color,directionArrow,centralDivider,key);}
    }
    public static String material(Strip strip){
        if(strip.directionArrow())return DIRECTION_ARROW_MATERIAL+(strip.symbol().isEmpty()?"":"/"+strip.symbol());
        if(!strip.symbol().isEmpty())return SYMBOL_MATERIAL+strip.symbol();
        return strip.centralDivider()?CENTRAL_DIVIDER_MATERIAL:"";
    }
    public static boolean directionArrow(RoadForm.Face face){
        return face.layer()==RoadForm.Layer.PAINT&&(face.material().equals(DIRECTION_ARROW_MATERIAL)||face.material().startsWith(DIRECTION_ARROW_MATERIAL+"/"));
    }
    public static boolean centralDivider(RoadForm.Face face){
        return face.layer()==RoadForm.Layer.PAINT&&face.material().equals(CENTRAL_DIVIDER_MATERIAL);
    }
    public static boolean savedPaint(RoadForm.Face face){return directionArrow(face)||centralDivider(face)||face.layer()==RoadForm.Layer.PAINT&&face.material().startsWith(SYMBOL_MATERIAL);}
    public static boolean symbolMaterial(String material){return material.startsWith(SYMBOL_MATERIAL)||material.startsWith(DIRECTION_ARROW_MATERIAL+"/");}
    static String symbolKey(String kind,String lane,double meter){return kind+"_"+Integer.toUnsignedString(lane.hashCode(),16)+"_"+Long.toHexString(Math.round(meter*1e6));}
    static double area(Point3 a,Point3 b,Point3 c){return Math.abs((b.x()-a.x())*(c.z()-a.z())-(b.z()-a.z())*(c.x()-a.x()))*.5;}
    static double area(Strip s){
        var a=s.a().at(s.left());var b=s.a().at(s.right());var c=s.b().at(s.right());var d=s.b().at(s.left());
        return area(a,b,c)+area(a,c,d);
    }
    /** A mask may clip continuous line paint, but never one stroke of a larger symbol. */
    static List<Strip> completeSymbols(List<Strip> original,List<Strip> clipped){
        var expected=new HashMap<String,Double>();var actual=new HashMap<String,Double>();
        for(var s:original)if(!s.symbol().isEmpty())expected.merge(s.symbol(),area(s),Double::sum);
        if(expected.isEmpty())return clipped;
        for(var s:clipped)if(!s.symbol().isEmpty())actual.merge(s.symbol(),area(s),Double::sum);
        var missing=new HashSet<String>();
        expected.forEach((key,value)->{if(actual.getOrDefault(key,0d)<value-Math.max(1e-8,value*1e-6))missing.add(key);});
        return missing.isEmpty()?clipped:clipped.stream().filter(s->!missing.contains(s.symbol())).toList();
    }
    static List<RoadForm.Face> completeFaces(List<RoadForm.Face> original,List<RoadForm.Face> clipped){
        var expected=new HashMap<String,Double>();var actual=new HashMap<String,Double>();
        for(var face:original)if(face.layer()==RoadForm.Layer.PAINT&&symbolMaterial(face.material()))expected.merge(face.material(),area(face.a(),face.b(),face.c()),Double::sum);
        if(expected.isEmpty())return clipped;
        for(var face:clipped)if(expected.containsKey(face.material()))actual.merge(face.material(),area(face.a(),face.b(),face.c()),Double::sum);
        var incomplete=new HashSet<String>();expected.forEach((key,value)->{if(actual.getOrDefault(key,0d)<value-Math.max(1e-8,value*1e-6))incomplete.add(key);});
        return incomplete.isEmpty()?clipped:clipped.stream().filter(f->!incomplete.contains(f.material())).toList();
    }
    static double approachEnd(double stop){return stop+.225+APPROACH_SOLID;}
    /** A baked junction arm can span several work sections. The stop station is local to this section,
     * and is deliberately allowed outside it so its solid lead-in continues across the seam. */
    static List<Strip> approachStrips(RoadGraph.Segment road,RoadRibbon path,List<Strip> source,boolean starts,double stop){
        var result=new ArrayList<>(source);var profile=road.edge().profile();
        double lo=Math.max(path.stations().get(0).length(),starts?stop+.225:stop-.225-APPROACH_SOLID);
        double hi=Math.min(path.length(),starts?stop+.225+APPROACH_SOLID:stop-.225);
        if(hi<=lo+1e-7)return result;
        var incoming=starts?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
        for(var line:lines(profile)){
            if(dividerFlow(profile,line.key())!=incoming)continue;
            var style=profile.markings().getOrDefault(line.key(),line.standard());
            if(style.pattern()==Pattern.NONE)continue;
            var available=new ArrayList<DividerSpan>();available.add(new DividerSpan(lo,hi));
            // Explicit line edits and actual crossings keep priority over the default approach paint.
            for(var range:style.ranges())exclude(available,range.from()-road.edge().paintPhase(),range.to()-road.edge().paintPhase());
            for(var crossing:RailCrossings.localWindows(road.edge()))exclude(available,crossing.from()-1.7,crossing.to()+1.7);
            for(var gap:path.crossingPaintGaps())if(line.x()>=gap.left()&&line.x()<=gap.right())exclude(available,gap.from(),gap.to());
            for(var span:available){
                clearDivider(result,path,line,style,span.from(),span.to());
                var rows=path.stations();
                for(int i=1;i<rows.size();i++){
                    double a=Math.max(span.from(),rows.get(i-1).length()),b=Math.min(span.to(),rows.get(i).length());
                    if(b>a)result.add(strip(path.station(a),path.station(b),line.x(),style,line));
                }
            }
        }
        return result;
    }
    private static void exclude(List<DividerSpan> spans,double from,double to){
        var kept=new ArrayList<DividerSpan>();
        for(var span:spans){
            if(to<=span.from()||from>=span.to()){kept.add(span);continue;}
            if(from>span.from())kept.add(new DividerSpan(span.from(),from));
            if(to<span.to())kept.add(new DividerSpan(to,span.to()));
        }
        spans.clear();spans.addAll(kept);
    }
    static List<Strip> outsidePaintGaps(List<Strip> strips,RoadRibbon path,List<RoadRibbon.Pavement> gaps){
        for(var gap:gaps){
            var outside=new ArrayList<Strip>();
            for(var s:strips){
                double mid=(s.left()+s.right())/2;
                if(mid<gap.left()||mid>gap.right()||s.b().length()<=gap.from()||s.a().length()>=gap.to()){outside.add(s);continue;}
                if(s.a().length()<gap.from())outside.add(new Strip(s.a(),path.station(gap.from()),s.left(),s.right(),s.lift(),s.color(),s.directionArrow(),s.centralDivider(),s.symbol()));
                if(s.b().length()>gap.to())outside.add(new Strip(path.station(gap.to()),s.b(),s.left(),s.right(),s.lift(),s.color(),s.directionArrow(),s.centralDivider(),s.symbol()));
            }
            strips=outside;
        }
        return strips;
    }
    /** Split children keep only their own authored interval, even if a child is later extended. */
    static CrossSection within(CrossSection profile,double from,double to){
        if(profile.markings().values().stream().allMatch(s->s.ranges().isEmpty()))return profile;
        var next=new HashMap<>(profile.markings());
        for(var line:lines(profile)){
            var style=next.get(line.key());if(style==null||style.ranges().isEmpty())continue;
            var ranges=new ArrayList<Range>();
            for(var r:style.ranges()){
                double a=Math.max(from,r.from()),b=Math.min(to,r.to());if(b>a)ranges.add(new Range(a,b,r.pattern()));
            }
            var clipped=new Style(style.pattern(),style.width(),ranges);
            if(clipped.equals(line.standard()))next.remove(line.key());else next.put(line.key(),clipped);
        }
        return profile.withMarkings(next);
    }
    private static boolean motor(CrossSection.Band b){return b.kind()==CrossSection.Kind.MOTOR||b.kind()==CrossSection.Kind.BUS;}
    public static boolean hasAuthoredLines(RoadGraph.Edge e){
        return e.rail().sources().isEmpty()&&e.toll()==null&&(e.interchange()==null||!e.interchange().junctionFill())
                &&(e.form()==null||!e.form().classic()&&e.form().faces().isEmpty());
    }
    public static CrossSection.Flow dividerFlow(CrossSection profile,String key){
        var bands=profile.bands();
        for(int i=1;i<bands.size();i++){
            var a=bands.get(i-1);var b=bands.get(i);
            if(motor(a)&&motor(b)&&a.direction()!=CrossSection.Flow.NONE&&a.direction()==b.direction()&&lineKey(a,b).equals(key))return a.direction();
        }
        return CrossSection.Flow.NONE;
    }
    private static String lineKey(CrossSection.Band a,CrossSection.Band b){return a.id().compareTo(b.id())<0?a.id()+"/"+b.id():b.id()+"/"+a.id();}
    public static List<Line> lines(CrossSection profile){
        var list=new ArrayList<Line>();var bands=profile.bands();if(bands.stream().noneMatch(RoadPaint::motor))return list;
        double x=-profile.width()/2;CrossSection.Band before=null;
        for(var band:bands){
            if(before!=null){
                boolean l=motor(before),r=motor(band);double h=Math.max(before.height(),band.height());
                String key=lineKey(before,band);
                if(l&&r){
                    boolean opposite=before.direction()!=band.direction();
                    Pattern p=opposite?(profile.dashedCenter()?Pattern.DASH_YELLOW:Pattern.DOUBLE_YELLOW):Pattern.DASH_WHITE;
                    list.add(new Line(key,opposite?"中央标线":"车道分界线",x,h,new Style(p,opposite&&!profile.dashedCenter()?.1:.12)));
                }else if(l||r){
                    var other=l?band:before;double outward=l?1:-1;
                    double shift=other.kind()==CrossSection.Kind.SHOULDER?0:-outward*.12;
                    boolean narrow=other.kind()==CrossSection.Kind.SHOULDER&&other.width()<=.55
                            &&Math.abs(other.height()-(l?before.height():band.height()))<1e-7;
                    if(narrow){
                        int otherIndex=bands.indexOf(other),outside=otherIndex+(l?1:-1);
                        // A thin paved verge owns the edge paint even when a sidewalk follows it.
                        // At a bare outside boundary the outer line below already supplies the same stripe.
                        if(outside<0||outside>=bands.size()){before=band;x+=band.width();continue;}
                        shift=outward*Math.max(0,other.width()-.2);
                    }
                    list.add(new Line(key,"车道边线",x+shift,l?before.height():band.height(),new Style(Pattern.WHITE,narrow?.15:.12)));
                }
            }
            before=band;x+=band.width();
        }
        for(int side:new int[]{-1,1}){
            int i=side<0?0:bands.size()-1;var b=bands.get(i);
            if(b.kind()==CrossSection.Kind.SHOULDER||motor(b))
                list.add(new Line("outer:"+b.id(),side<0?"左侧边缘线":"右侧边缘线",side*(profile.width()/2-Math.min(.2,b.width()/2)),b.height(),new Style(Pattern.WHITE,.15)));
        }
        list.sort(Comparator.comparingDouble(Line::x));return List.copyOf(list);
    }
    public static List<Strip> strips(RoadGraph.Segment segment,RoadRibbon full,RoadRibbon clipped){
        return strips(segment,full,clipped,RailCrossings.localWindows(segment.edge()));
    }
    public static List<Strip> strips(RoadGraph.Segment segment,RoadRibbon full,RoadRibbon clipped,List<DividerSpan> windows){
        if(segment.edge().interchange()!=null&&segment.edge().interchange().junctionFill())return List.of();
        var edge=segment.edge();
        if(edge.toll()!=null)return TollMarkings.build(segment,full,clipped);
        var strips=new ArrayList<>(strips(clipped,edge.profile(),edge.paintPhase(),edge));
        double cutA=clipped.stations().get(0).length(),cutB=full.length()-clipped.length();
        if(cutA>1e-5||cutB>1e-5){
            var dividers=new HashMap<Double,CrossSection.Flow>();
            var bands=edge.profile().bands();double boundary=-edge.profile().width()/2;
            for(int i=1;i<bands.size();i++){
                var previous=bands.get(i-1);boundary+=previous.width();
                if(motor(previous)&&motor(bands.get(i))&&previous.direction()==bands.get(i).direction())dividers.put(boundary,previous.direction());
            }
            var trimmed=new ArrayList<Strip>();
            int sideA=clipped.branchSideAtStart(),sideB=clipped.branchSideAtEnd();
            double first=cutA>1e-5&&sideA==0?JunctionMarkings.crossingEnd(segment,true,cutA):cutA;
            double last=full.length()-(cutB>1e-5&&sideB==0?JunctionMarkings.crossingEnd(segment,false,cutB):cutB);
            double stopA=sideA==0?JunctionMarkings.stopDistance(segment,true,cutA):cutA+.225;
            double stopB=sideB==0?JunctionMarkings.stopDistance(segment,false,cutB):cutB+.225;
            for(var line:strips){
                double center=(line.left()+line.right())/2;double lo=Math.max(first,line.a().length()),hi=Math.min(last,line.b().length());
                for(var entry:dividers.entrySet())if(Math.abs(entry.getKey()-center)<.45){
                    if(cutA>1e-5&&(sideA==0||sideA*center>0)&&entry.getValue()==CrossSection.Flow.REVERSE)lo=Math.max(lo,stopA+.225+APPROACH_SOLID);
                    if(cutB>1e-5&&(sideB==0||sideB*center>0)&&entry.getValue()==CrossSection.Flow.FORWARD)hi=Math.min(hi,full.length()-stopB-.225-APPROACH_SOLID);
                }
                if(hi>lo+1e-6)trimmed.add(new Strip(clipped.station(lo),clipped.station(hi),line.left(),line.right(),line.lift(),line.color(),line.directionArrow(),line.centralDivider(),line.symbol()));
            }
            for(var line:lines(edge.profile())){
                var flow=dividers.get(line.x());if(flow==null)continue;
                boolean start=flow==CrossSection.Flow.REVERSE;
                double cut=start?cutA:cutB;if(cut<1e-5)continue;
                var style=edge.profile().markings().getOrDefault(line.key(),line.standard());
                if(style.pattern()==Pattern.NONE)continue;
                int side=start?sideA:sideB;if(side!=0&&side*line.x()<=0)continue;
                double end=(start?stopA:stopB)+.225;
                double lo=start?end:full.length()-end-APPROACH_SOLID,hi=start?end+APPROACH_SOLID:full.length()-end;
                var stations=clipped.stations();
                for(int i=1;i<stations.size();i++){
                    double a=Math.max(lo,stations.get(i-1).length()),b=Math.min(hi,stations.get(i).length());
                    if(b>a)trimmed.add(strip(clipped.station(a),clipped.station(b),line.x(),style,line));
                }
            }
            strips=trimmed;
        }
        if(!windows.isEmpty())railApproaches(strips,segment,full,clipped,windows);
        applyRanges(strips,segment,full,clipped,windows);
        busSymbols(strips,clipped,edge.profile(),edge.paintPhase());
        var guidance=CurveGuidance.paint(segment,clipped);
        strips.addAll(guidance);
        var symbols=List.copyOf(strips);
        strips=new ArrayList<>(outsidePaintGaps(strips,clipped,clipped.crossingPaintGaps()));
        var visible=windows.isEmpty()?strips:outsideRailWindows(strips,clipped,windows);
        var lines=shoulderOutlines(segment,withoutCollapsedDividers(TerminalMarkings.apply(edge,clipped,visible),clipped,edge.profile()));
        var paint=withDirectionArrows(segment,clipped,completeSymbols(symbols,LaneReservationPaint.apply(segment,clipped,lines)),windows);
        return guidance.isEmpty()?paint:CurveGuidance.keepCenterPaint(paint);
    }
    private static List<Strip> outsideRailWindows(List<Strip> strips,RoadRibbon clipped,List<DividerSpan> windows){
        var visible=new ArrayList<Strip>();
        for(var stripe:strips){
            double begin=stripe.a().length(),end=stripe.b().length();
            if(!stripe.symbol().isEmpty()){
                boolean blocked=false;for(var c:windows)if(c.to()+1.7>begin&&c.from()-1.7<end){blocked=true;break;}
                if(!blocked)visible.add(stripe);
                continue;
            }
            for(var c:windows){
                if(c.to()+1.7<=begin||c.from()-1.7>=end)continue;
                if(c.from()-1.7>begin)visible.add(new Strip(clipped.station(begin),clipped.station(c.from()-1.7),stripe.left(),stripe.right(),stripe.lift(),stripe.color(),stripe.directionArrow(),stripe.centralDivider(),stripe.symbol()));
                begin=Math.max(begin,c.to()+1.7);
            }
            if(begin<end)visible.add(new Strip(clipped.station(begin),stripe.b(),stripe.left(),stripe.right(),stripe.lift(),stripe.color(),stripe.directionArrow(),stripe.centralDivider(),stripe.symbol()));
        }
        return visible;
    }
    /** A shrinking shoulder changes pavement width, not the physical paint
     * width or its inset from the edge. Retain nominal strip coordinates so the
     * mouth renderer still recognises and clips this as the outside outline. */
    private static List<Strip> shoulderOutlines(RoadGraph.Segment road,List<Strip> source){
        var tapered=road.edge().tapers().stream().filter(LaneTapers.Span::shoulder).map(LaneTapers.Span::lane).collect(java.util.stream.Collectors.toSet());
        if(tapered.isEmpty())return source;
        var profile=road.edge().profile();var lines=lines(profile).stream().filter(l->l.key().startsWith("outer:")&&tapered.contains(l.key().substring(6))).toList();
        if(lines.isEmpty())return source;
        var result=new ArrayList<Strip>();
        for(var stripe:source){
            if(!stripe.symbol().isEmpty()){result.add(stripe);continue;}
            double center=(stripe.left()+stripe.right())/2;var line=lines.stream().filter(l->Math.abs(l.x()-center)<1e-7).findFirst().orElse(null);
            if(line==null){result.add(stripe);continue;}
            int side=line.x()<0?-1:1;double half=profile.width()/2,inset=half-Math.abs(line.x());
            result.add(new Strip(physicalOutline(stripe.a(),center,side,half,inset),physicalOutline(stripe.b(),center,side,half,inset),stripe.left(),stripe.right(),stripe.lift(),stripe.color(),stripe.directionArrow(),stripe.centralDivider(),stripe.symbol()));
        }
        return List.copyOf(result);
    }
    private static RoadRibbon.Station physicalOutline(RoadRibbon.Station row,double center,int side,double half,double inset){
        double n=Math.hypot(row.rightX(),row.rightZ());if(n<1e-9)return row;
        double rx=row.rightX()/n,rz=row.rightZ()/n,grade=row.crossGrade()/n;
        var edge=row.at(side*half);double offset=side*inset+center;
        var origin=edge.sub(new Point3(rx*offset,grade*offset,rz*offset));
        return new RoadRibbon.Station(origin,rx,rz,row.length(),1,null,grade);
    }
    /** Any divider requires both adjacent traffic bands. This includes double
     * yellow center lines after an entire direction has left the host road. */
    private static List<Strip> withoutCollapsedDividers(List<Strip> source,RoadRibbon path,CrossSection profile){
        if(path.stations().stream().noneMatch(r->r.widening()!=null&&!r.widening().lateral().isEmpty()))return source;
        record Boundary(double x,double left,double right){}
        var candidates=new ArrayList<Boundary>();var bands=profile.bands();double x=-profile.width()/2;
        for(int i=1;i<bands.size();i++){
            var a=bands.get(i-1);var b=bands.get(i);x+=a.width();
            if(motor(a)&&motor(b))candidates.add(new Boundary(x,x-a.width(),x+b.width()));
        }
        if(candidates.isEmpty())return source;
        var result=new ArrayList<Strip>();
        for(var stripe:source){
            if(!stripe.symbol().isEmpty()){result.add(stripe);continue;}
            boolean hidden=false;double center=(stripe.left()+stripe.right())/2;
            for(var line:candidates){
                if(Math.abs(center-line.x())>.45)continue;
                var a=stripe.a();var b=stripe.b();
                boolean left=a.at(line.x()).distance(a.at(line.left()))<1e-5&&b.at(line.x()).distance(b.at(line.left()))<1e-5;
                boolean right=a.at(line.x()).distance(a.at(line.right()))<1e-5&&b.at(line.x()).distance(b.at(line.right()))<1e-5;
                if(left||right){hidden=true;break;}
            }
            if(!hidden)result.add(stripe);
        }
        return List.copyOf(result);
    }
    public record DividerSpan(double from,double to){}
    public static List<DividerSpan> dividerSpans(RoadGraph.Segment road,RoadRibbon full,RoadRibbon path,Line line){
        return dividerSpans(road,full,path,line,RailCrossings.localWindows(road.edge()));
    }
    private static List<DividerSpan> dividerSpans(RoadGraph.Segment road,RoadRibbon full,RoadRibbon path,Line line,List<DividerSpan> windows){
        var flow=dividerFlow(road.edge().profile(),line.key());
        if(flow==CrossSection.Flow.NONE)return List.of();
        double cutA=path.stations().get(0).length(),cutB=full.length()-path.length();
        double from=cutA,to=path.length();
        if(cutA>1e-5&&path.branchSideAtStart()==0)from=JunctionMarkings.crossingEnd(road,true,cutA);
        if(cutB>1e-5&&path.branchSideAtEnd()==0)to=full.length()-JunctionMarkings.crossingEnd(road,false,cutB);
        if(cutA>1e-5&&flow==CrossSection.Flow.REVERSE&&path.branchSideAtStart()*line.x()>=0)
            from=Math.max(from,(path.branchSideAtStart()==0?JunctionMarkings.stopDistance(road,true,cutA):cutA+.225)+.225);
        if(cutB>1e-5&&flow==CrossSection.Flow.FORWARD&&path.branchSideAtEnd()*line.x()>=0)
            to=Math.min(to,full.length()-(path.branchSideAtEnd()==0?JunctionMarkings.stopDistance(road,false,cutB):cutB+.225)-.225);
        var spans=new ArrayList<DividerSpan>();
        for(var crossing:windows){
            if(crossing.to()+1.7<=from||crossing.from()-1.7>=to)continue;
            if(crossing.from()-1.7>from)spans.add(new DividerSpan(from,crossing.from()-1.7));
            from=Math.max(from,crossing.to()+1.7);
        }
        if(to>from)spans.add(new DividerSpan(from,to));return List.copyOf(spans);
    }
    private static void clearDivider(List<Strip> result,RoadRibbon path,Line line,Style style,double lo,double hi){
        var ends=new ArrayList<Strip>();
        result.removeIf(s->{
            double offset=Math.abs((s.left()+s.right())/2-line.x());
            if(offset>1e-6&&Math.abs(offset-(.09+style.width()/2))>1e-6||s.a().length()>=hi||s.b().length()<=lo)return false;
            if(s.a().length()<lo)ends.add(new Strip(s.a(),path.station(lo),s.left(),s.right(),s.lift(),s.color(),s.directionArrow(),s.centralDivider(),s.symbol()));
            if(s.b().length()>hi)ends.add(new Strip(path.station(hi),s.b(),s.left(),s.right(),s.lift(),s.color(),s.directionArrow(),s.centralDivider(),s.symbol()));
            return true;
        });
        result.addAll(ends);
    }
    private static void railApproaches(List<Strip> result,RoadGraph.Segment road,RoadRibbon full,RoadRibbon path,List<DividerSpan> windows){
        var profile=road.edge().profile();
        for(var line:lines(profile)){
            var flow=dividerFlow(profile,line.key());
            var style=profile.markings().getOrDefault(line.key(),line.standard());
            if(flow==CrossSection.Flow.NONE||style.pattern()==Pattern.NONE)continue;
            var available=dividerSpans(road,full,path,line,windows);
            for(var crossing:windows){
                boolean forward=flow==CrossSection.Flow.FORWARD;
                double stop=forward?crossing.from()-1.7:crossing.to()+1.7;
                for(var span:available){
                    double lo=Math.max(span.from(),forward?stop-APPROACH_SOLID:stop);
                    double hi=Math.min(span.to(),forward?stop:stop+APPROACH_SOLID);
                    if(hi<=lo)continue;
                    clearDivider(result,path,line,style,lo,hi);
                    var stations=path.stations();
                    for(int k=1;k<stations.size();k++){
                        double a=Math.max(lo,stations.get(k-1).length()),b=Math.min(hi,stations.get(k).length());
                        if(b>a)result.add(strip(path.station(a),path.station(b),line.x(),style,line));
                    }
                }
            }
        }
    }
    private static void applyRanges(ArrayList<Strip> result,RoadGraph.Segment road,RoadRibbon full,RoadRibbon path,List<DividerSpan> windows){
        var edge=road.edge();var profile=edge.profile();
        if(profile.markings().values().stream().noneMatch(s->!s.ranges().isEmpty()))return;
        for(var line:lines(profile)){
            var style=profile.markings().get(line.key());if(style==null||style.ranges().isEmpty())continue;
            var flow=dividerFlow(profile,line.key());if(flow==CrossSection.Flow.NONE)continue;
            for(var span:dividerSpans(road,full,path,line,windows))for(var range:style.ranges()){
                double lo=Math.max(span.from(),range.from()-edge.paintPhase()),hi=Math.min(span.to(),range.to()-edge.paintPhase());
                if(hi<=lo+1e-7)continue;
                clearDivider(result,path,line,style,lo,hi);
                var pat=range.pattern();var ink=new Style(pat,style.width());
                for(int i=0;i<pat.strokes.size();i++){
                    double x=line.x()+(pat.strokes.size()==1?0:(i==0?-1:1)*(.09+style.width()/2)*(flow==CrossSection.Flow.REVERSE?-1:1));
                    var stations=path.stations();
                    for(int k=1;k<stations.size();k++){
                        double a=Math.max(lo,stations.get(k-1).length()),b=Math.min(hi,stations.get(k).length());
                        if(b>a)stroke(result,path,line,ink,x,pat.strokes.get(i),a,b,edge.paintPhase());
                    }
                }
            }
        }
    }
    private static void stroke(List<Strip> out,RoadRibbon path,Line line,Style style,double x,Stroke stroke,double a,double b,double phase){
        if(stroke==Stroke.SOLID){out.add(strip(path.station(a),path.station(b),x,style,line));return;}
        for(double first=a;first<b-1e-8;){
            double d=first+phase;double cycle=d-6*Math.floor(d/6);if(cycle>6-1e-8)cycle=0;
            boolean on=cycle<3-1e-8;double last=Math.min(b,first+(on?3:6)-cycle);
            if(last<=first)break;if(on)out.add(strip(path.station(first),path.station(last),x,style,line));first=last;
        }
    }
    public static List<Strip> strips(RoadRibbon ribbon,CrossSection profile,double phase){
        return withoutCollapsedDividers(strips(ribbon,profile,phase,null),ribbon,profile);
    }
    static boolean convertsYellow(CrossSection profile,Line line){
        return profile.medianConversion().yellow && line.name().equals("中央标线")
                && profile.markings().getOrDefault(line.key(),line.standard()).pattern()==Pattern.DOUBLE_YELLOW;
    }
    private static List<Strip> strips(RoadRibbon ribbon,CrossSection profile,double phase,RoadGraph.Edge edge){
        var out=new ArrayList<Strip>();var stations=ribbon.stations();
        for(var line:lines(profile)){
            var style=profile.markings().getOrDefault(line.key(),line.standard());var pattern=style.pattern();
            for(int i=0;i<pattern.strokes.size();i++){
                var stroke=pattern.strokes.get(i);if(stroke==Stroke.ABSENT)continue;
                double x=line.x()+(pattern.strokes.size()==1?0:(i==0?-1:1)*(.09+style.width()/2));
                for(int k=1;k<stations.size();k++){
                    var a=stations.get(k-1);var b=stations.get(k);
                    if(stroke==Stroke.SOLID){
                        if(edge==null||!convertsYellow(profile,line))out.add(strip(a,b,x,style,line));
                        else if(edge.structure()!=RoadGraph.Structure.ELEVATED){
                            double start=a.length();
                            for(var span:edge.supports().spans()){
                                if(span.to()<=start||span.from()>=b.length())continue;
                                if(start<span.from())out.add(strip(ribbon.station(start),ribbon.station(span.from()),x,style,line));
                                start=Math.max(start,span.to());
                            }
                            if(start<b.length())out.add(strip(ribbon.station(start),b,x,style,line));
                        }
                        continue;
                    }
                    stroke(out,ribbon,line,style,x,stroke,a.length(),b.length(),phase);
                }
            }
        }
        return List.copyOf(out);
    }
    // Front-view bus silhouette based on the public-domain AIGA/DOT transit pictogram.
    private static final String[] BUS_ROWS = {
        "   ##########   ", "  ############  ", " ###        ### ", " ############## ",
        " ##          ## ", "###          ###", "###          ###", "###          ###",
        " ##          ## ", " ############## ", " ############## ", " ##  ######  ## ",
        " ############## ", "  ############  ", "  ###      ###  ", "  ###      ###  "
    };
    private static List<Strip> withDirectionArrows(RoadGraph.Segment segment,RoadRibbon path,List<Strip> paint,List<DividerSpan> windows){
        var arrows=directionArrows(segment,path,windows);
        if(arrows.isEmpty())return paint;
        var result=new ArrayList<>(paint);result.addAll(arrows);return List.copyOf(result);
    }
    /** Small straight arrows disclose the flow of ordinary one-way roads away from junctions.
     * The shared paint phase survives construction cuts. A work piece either owns the complete glyph or omits it. */
    public static List<Strip> directionArrows(RoadGraph.Segment segment,RoadRibbon path,List<DividerSpan> windows){
        var edge=segment.edge();var profile=edge.profile();var nominal=profile.oneWayFlow();
        if((nominal==CrossSection.Flow.NONE&&edge.tapers().isEmpty())||profile.roadClass()==CrossSection.RoadClass.TURN_LANE
                ||edge.toll()!=null||!edge.rail().sources().isEmpty()||edge.interchange()!=null
                ||edge.form()!=null&&!edge.form().faces().isEmpty())return List.of();
        return arrows(profile,edge,path,windows);
    }
    public static List<Strip> previewStrips(RoadRibbon path,CrossSection profile){
        return strips(path,profile,0);
    }
    private static List<Strip> arrows(CrossSection profile,RoadGraph.Edge edge,RoadRibbon path,List<DividerSpan> windows){
        var nominal=profile.oneWayFlow();
        double lo=path.stations().get(0).length(),hi=path.length(),phase=edge.paintPhase();
        var result=new ArrayList<Strip>();
        for(var lane:LaneTapers.lanes(profile)){
            // BUS lanes already carry their own large surface legend.
            if(profile.bands().stream().anyMatch(b->b.id().equals(lane.id())&&b.kind()==CrossSection.Kind.BUS))continue;
            double scale=Math.min(1,(lane.width()-.5)/3.8);if(scale<=0)continue;
            for(double d=16-phase+48*Math.ceil((lo-2.65*scale+phase-16)/48);d<hi+2.65*scale;d+=48){
                var flow=edge.tapers().isEmpty()?nominal:LaneTapers.oneWayFlow(profile,path.station(Math.max(lo,Math.min(hi,d))));
                if(flow==CrossSection.Flow.NONE||lane.flow()!=flow)continue;
                int direction=flow==CrossSection.Flow.REVERSE?-1:1;
                double begin=d-2.65*scale,end=d+2.65*scale;
                if(begin<lo-1e-7||end>hi+1e-7)continue;
                if(windows.stream().anyMatch(w->w.from()-4<end&&w.to()+4>begin))continue;
                if(path.crossingPaintGaps().stream().anyMatch(g->g.from()-3<end&&g.to()+3>begin&&lane.center()>=g.left()&&lane.center()<=g.right()))continue;
                boolean room=true;
                for(double probe:new double[]{Math.max(lo,begin),Math.max(lo,Math.min(hi,d)),Math.min(hi,end)}){
                    var row=path.station(probe);
                    if(row.at(lane.center()-lane.width()/2).distance(row.at(lane.center()+lane.width()/2))<2
                            ||edge!=null&&!edge.tapers().isEmpty()&&LaneTapers.oneWayFlow(profile,row)!=flow){room=false;break;}
                }
                if(!room)continue;
                String symbol=symbolKey("arrow",lane.id(),phase+d);
                arrowPart(result,path,lane,d,direction,scale,-2.1,1.7,.11,.11,lo,hi,symbol);
                arrowPart(result,path,lane,d,direction,scale,1.7,2.65,.4,0,lo,hi,symbol);
            }
        }
        return List.copyOf(result);
    }
    private static void arrowPart(List<Strip> out,RoadRibbon path,LaneTapers.Lane lane,double center,int direction,double scale,
                                  double from,double to,double halfA,double halfB,double lo,double hi,String symbol){
        double first=center+direction*scale*from,last=center+direction*scale*to;
        if(first>last){double swap=first;first=last;last=swap;swap=halfA;halfA=halfB;halfB=swap;}
        double a=Math.max(lo,first),end=Math.min(hi,last);if(end<=a+1e-8)return;
        while(a<end-1e-8){
            double b=Math.min(end,a+.5);
            double wa=scale*(halfA+(halfB-halfA)*(a-first)/(last-first));
            double wb=scale*(halfA+(halfB-halfA)*(b-first)/(last-first));
            out.add(new Strip(arrowRow(path.station(a),lane.center(),wa),arrowRow(path.station(b),lane.center(),wb),
                    -.5,.5,lane.height()+SURFACE_LIFT,WHITE_COLOR,true,false,symbol));a=b;
        }
    }
    private static RoadRibbon.Station arrowRow(RoadRibbon.Station row,double offset,double half){
        var left=row.at(offset-half);var right=row.at(offset+half);var width=right.sub(left);
        return new RoadRibbon.Station(left.mix(right,.5),width.x(),width.z(),row.length(),1,null,width.y());
    }

    private static void busSymbols(List<Strip> out,RoadRibbon road,CrossSection profile,double phase){
        double x=-profile.width()/2,lo=road.stations().get(0).length(),hi=road.length();
        for(var band:profile.bands()){
            double center=x+band.width()/2;x+=band.width();
            if(band.kind()!=CrossSection.Kind.BUS)continue;
            double width=Math.min(2.3,band.width()*.78),length=3.6;
            int direction=band.direction()==CrossSection.Flow.REVERSE?-1:1;
            for(double d=16-phase+120*Math.ceil((lo-length/2+phase-16)/120);d<hi+length/2;d+=120){
                if(d-length/2<lo-1e-7||d+length/2>hi+1e-7||road.plainBusPavement(d-length/2,d+length/2,center))continue;
                String symbol=symbolKey("bus",band.id(),phase+d);
                for(int i=0;i<BUS_ROWS.length;i++){
                    String row=BUS_ROWS[i];
                    double from=d+direction*length*(.5-(double)i/BUS_ROWS.length);
                    double to=d+direction*length*(.5-(i+1d)/BUS_ROWS.length);
                    double a=Math.max(lo,Math.min(from,to)),b=Math.min(hi,Math.max(from,to));
                    if(b<=a)continue;
                    for(int col=0;col<row.length();){
                        if(row.charAt(col)==' '){col++;continue;}
                        int end=col+1;
                        while(end<row.length()&&row.charAt(end)=='#')end++;
                        double l=center+direction*width*((double)col/row.length()-.5);
                        double r=center+direction*width*((double)end/row.length()-.5);
                        out.add(new Strip(road.station(a),road.station(b),Math.min(l,r),Math.max(l,r),band.height()+SURFACE_LIFT,0xfff8f3,false,false,symbol));
                        col=end;
                    }
                }
            }
        }
    }
    private static Strip strip(RoadRibbon.Station a,RoadRibbon.Station b,double x,Style style,Line line){
        // Only an originally opposing motor-lane boundary has a yellow default.
        // Its provenance survives an authored white override or later lane drop.
        return new Strip(a,b,x-style.width()/2,x+style.width()/2,line.height()+SURFACE_LIFT,style.pattern().yellow?0xffcc40:WHITE_COLOR,false,line.standard().pattern().yellow);
    }
    private RoadPaint(){}
}
