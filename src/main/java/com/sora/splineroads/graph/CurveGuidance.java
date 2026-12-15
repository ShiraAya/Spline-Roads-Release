package com.sora.splineroads.graph;

import java.util.*;

/** Visual curve guidance for elevated ordinary roads and highways.
 * The threshold is a game presentation rule, not a statutory design standard. */
public final class CurveGuidance {
    public record Bend(double from,double to,int turn){}
    public record RailSeat(Point3 foot,double top){}
    @FunctionalInterface public interface Seats { RailSeat at(double meter,int side); }
    /** An authored limit controls the display threshold; otherwise use the
     * game's 40/80 km/h ordinary/highway presentation speeds. */
    public static double radiusThreshold(CrossSection profile){
        double speed=profile.speedLimit()>0?profile.speedLimit():profile.roadClass()==CrossSection.RoadClass.HIGHWAY?80:40;
        double velocity=speed/3.6;
        return Math.max(20,Math.min(400,velocity*velocity/3.5));
    }
    private static boolean eligible(RoadGraph.Segment road,double meter){
        var edge=road.edge();var type=edge.profile().roadClass();
        if(edge.toll()!=null||!edge.rail().sources().isEmpty()||edge.structure().tunnel()||RoadCut.roofAt(edge.excavation(),meter))return false;
        return type==CrossSection.RoadClass.HIGHWAY||type==CrossSection.RoadClass.ORDINARY
                &&(edge.structure()==RoadGraph.Structure.ELEVATED||edge.supports().raised(meter,-1)||edge.supports().raised(meter,1));
    }
    public static List<Bend> bends(RoadGraph.Segment road,RoadRibbon path){
        return bends(road,path,radiusThreshold(road.edge().profile()),8);
    }
    /** Guidance boards also describe sustained, gentler bends. Speed-reduction
     * paint keeps the separate sharp-bend threshold above. Short wiggles and
     * nearly straight tangents do not receive a row of boards. */
    public static List<Bend> signBends(RoadGraph.Segment road,RoadRibbon path){
        double radius=Math.max(240,Math.min(720,radiusThreshold(road.edge().profile())*4));
        return bends(road,path,radius,20).stream().filter(b->turning(path,b)>=Math.toRadians(6)).toList();
    }
    private static double turning(RoadRibbon path,Bend bend){
        var previous=path.station(bend.from());double angle=0;
        for(double at=bend.from();at<bend.to();){
            at=Math.min(bend.to(),at+2);var next=path.station(at);
            angle+=bend.turn()*Math.atan2(previous.rightX()*next.rightZ()-previous.rightZ()*next.rightX(),
                    previous.rightX()*next.rightX()+previous.rightZ()*next.rightZ());previous=next;
        }
        return angle;
    }
    private static List<Bend> bends(RoadGraph.Segment road,RoadRibbon path,double radius,double minimumLength){
        var profile=road.edge().profile();
        if(profile.roadClass()!=CrossSection.RoadClass.ORDINARY&&profile.roadClass()!=CrossSection.RoadClass.HIGHWAY)return List.of();
        if(path.stations().size()<3)return List.of();
        double low=path.stations().get(0).length(),high=path.length(),threshold=1/radius;
        var result=new ArrayList<Bend>();double begin=low;int active=0;
        for(double at=low;at<high+1e-7;at=Math.min(high,at+1)){
            int sign=0;
            if(at<high&&eligible(road,at)){
                var a=path.station(Math.max(low,at-3));var b=path.station(Math.min(high,at+3));
                double distance=Math.hypot(b.center().x()-a.center().x(),b.center().z()-a.center().z());
                if(distance>1e-6){
                    double angle=Math.atan2(a.rightX()*b.rightZ()-a.rightZ()*b.rightX(),a.rightX()*b.rightX()+a.rightZ()*b.rightZ());
                    if(Math.abs(angle)/distance>=threshold)sign=angle<0?-1:1;
                }
            }
            if(sign!=active){if(active!=0&&at-begin>=minimumLength)result.add(new Bend(begin,at,active));begin=at;active=sign;}
            if(at>=high)break;
        }
        return List.copyOf(result);
    }
    /** Narrow rhomboids follow each lane edge. Their long sides run along the
     * lane boundary; only the short ends are diagonal, so adjacent lanes never
     * combine into a loose arrow around the dashed divider. */
    public static List<RoadPaint.Strip> paint(RoadGraph.Segment road,RoadRibbon path){
        var bends=bends(road,path);if(bends.isEmpty())return List.of();
        var result=new ArrayList<RoadPaint.Strip>();var profile=road.edge().profile();double phase=road.edge().paintPhase();
        var lines=RoadPaint.lines(profile);
        for(var bend:bends)for(double d=phaseGrid(bend.from()+.5,phase,2);d+1.3<=bend.to();d+=2){
            if(RailCrossings.open(road.edge(),d)||RailCrossings.open(road.edge(),d+1.3))continue;
            double from=d,to=d+1.3;
            if(path.crossingPaintGaps().stream().anyMatch(g->g.from()<to&&g.to()>from))continue;
            for(var lane:LaneTapers.activeLanes(profile,path.station(d))){
                if(LaneTapers.physicalWidth(lane,path.station(d))<2.8||LaneTapers.physicalWidth(lane,path.station(d+1.3))<2.8)continue;
                int direction=lane.flow()==CrossSection.Flow.REVERSE?-1:1;
                for(int side:new int[]{-1,1}){
                    double boundary=lane.center()+side*lane.width()/2;
                    // The 0.05 m gap starts at the paint's inner edge. The
                    // rhomboid is 0.30 m across and 1 m along each long side.
                    double lineHalf=lines.stream().filter(l->Math.abs(l.x()-boundary)<.26)
                            .mapToDouble(l->profile.markings().getOrDefault(l.key(),l.standard()).width()/2).max().orElse(.075);
                    double outer=boundary-side*(lineHalf+.05),inner=outer-side*.30;
                    double outsideStart=d+(direction<0?.30:0),insideStart=d+(direction>0?.30:0);
                    var a=path.station(outsideStart).at(outer);var b=path.station(insideStart).at(inner);
                    var c=path.station(insideStart+1).at(inner);var e=path.station(outsideStart+1).at(outer);
                    result.add(new RoadPaint.Strip(row(a,b,d),row(e,c,d+1.3),-.5,.5,lane.height()+RoadPaint.SURFACE_LIFT,
                            RoadPaint.WHITE_COLOR,false,false,RoadPaint.symbolKey("curve"+side,lane.id(),phase+d)));
                }
            }
        }
        return List.copyOf(result);
    }
    /** Subtract only emitted yellow divider quads from curve rhomboids. Work in
     * the source triangle's plane so the surviving edges keep their grade. */
    static List<RoadPaint.Strip> keepCenterPaint(List<RoadPaint.Strip> paint){
        if(paint.stream().noneMatch(CurveGuidance::isRhomboid))return paint;
        var byStation=new HashMap<Integer,List<RoadPaint.Strip>>();
        for(var stripe:paint)if(stripe.centralDivider()&&stripe.color()==0xffcc40){
            for(int bin=bin(stripe.a().length());bin<=bin(stripe.b().length());bin++)
                byStation.computeIfAbsent(bin,k->new ArrayList<>()).add(stripe);
        }
        if(byStation.isEmpty())return paint;
        var result=new ArrayList<RoadPaint.Strip>(paint.size());
        for(var white:paint){
            if(!isRhomboid(white)){result.add(white);continue;}
            var cuts=new LinkedHashSet<RoadPaint.Strip>();
            for(int bin=bin(white.a().length());bin<=bin(white.b().length());bin++)
                cuts.addAll(byStation.getOrDefault(bin,List.of()));
            var q=corners(white);
            var parts=new ArrayList<List<Point3>>();boolean changed=false;
            for(int i=1;i<=2;i++){
                var source=new RoadEnvelope.Deck(q.get(0),q.get(i),q.get(i+1),0,0);
                var triangle=List.of(source.a(),source.b(),source.c());
                if(Math.abs(source.area())<1e-12){parts.add(triangle);continue;}
                List<List<Point3>> pieces=List.of(triangle);
                for(var stripe:cuts){
                    if(stripe.b().length()<white.a().length()||stripe.a().length()>white.b().length()||Math.abs(white.lift()-stripe.lift())>.001)continue;
                    var yellow=corners(stripe);
                    for(int k=1;k<=2;k++){
                        var cut=new RoadEnvelope.Deck(project(source,yellow.get(0)),project(source,yellow.get(k)),project(source,yellow.get(k+1)),0,0);
                        var next=new ArrayList<List<Point3>>();
                        for(var piece:pieces)next.addAll(RoadEnvelope.subtractPolygon(source,piece,cut));
                        pieces=next;
                    }
                }
                changed|=pieces.size()!=1||pieces.get(0)!=triangle;
                parts.addAll(pieces);
            }
            if(!changed){result.add(white);continue;}
            for(var piece:parts)for(int k=1;k+1<piece.size();k++)
                if(RoadPaint.area(piece.get(0),piece.get(k),piece.get(k+1))>1e-12)
                    result.add(new RoadPaint.Strip(row(piece.get(0),piece.get(k),white.a().length()),
                        row(piece.get(k+1),piece.get(k+1),white.b().length()),-.5,.5,white.lift(),white.color(),false,false,white.symbol()));
        }
        return List.copyOf(result);
    }
    /** Old authored arms carry triangulated paint. Clip only expressly tagged
     * curve glyphs against surviving yellow centre faces in the render copy. */
    static List<RoadForm.Face> keepCenterFaces(List<RoadForm.Face> faces){
        String prefix=RoadPaint.SYMBOL_MATERIAL+"curve";
        if(faces.stream().noneMatch(f->f.layer()==RoadForm.Layer.PAINT&&f.material().startsWith(prefix)))return faces;
        var yellow=faces.stream().filter(f->RoadPaint.centralDivider(f)&&f.color()==0xffcc40)
                .map(f->new RoadEnvelope.Deck(f.a(),f.b(),f.c(),0,0)).toList();
        if(yellow.isEmpty())return faces;
        var index=new DeckClipIndex(yellow);var nearby=new ArrayList<RoadEnvelope.Deck>();
        var kept=new ArrayList<RoadForm.Face>(faces.size());
        for(var face:faces){
            if(face.layer()!=RoadForm.Layer.PAINT||!(face.material().startsWith(prefix+"1_")||face.material().startsWith(prefix+"-1_"))){kept.add(face);continue;}
            var source=new RoadEnvelope.Deck(face.a(),face.b(),face.c(),0,0);
            if(Math.abs(source.area())<1e-12){kept.add(face);continue;}
            nearby.clear();index.collect(face.a(),face.b(),face.c(),face.c(),nearby);
            var triangle=List.of(face.a(),face.b(),face.c());List<List<Point3>> pieces=List.of(triangle);
            for(var cut:nearby){
                var overlap=RoadEnvelope.overlap(source,cut);
                if(!RoadEnvelope.hasArea(overlap)||overlap.stream().anyMatch(v->Math.abs(source.yAt(v)-cut.yAt(v))>.03))continue;
                var mask=new RoadEnvelope.Deck(project(source,cut.a()),project(source,cut.b()),project(source,cut.c()),0,0);
                var next=new ArrayList<List<Point3>>();for(var piece:pieces)next.addAll(RoadEnvelope.subtractPolygon(source,piece,mask));
                pieces=next;
            }
            if(pieces.size()==1&&pieces.get(0)==triangle){kept.add(face);continue;}
            for(var piece:pieces)for(int k=1;k+1<piece.size();k++)
                if(RoadPaint.area(piece.get(0),piece.get(k),piece.get(k+1))>1e-12)
                    kept.add(new RoadForm.Face(piece.get(0),piece.get(k),piece.get(k+1),face.color(),face.layer(),face.solidDepth(),face.material()));
        }
        return List.copyOf(kept);
    }
    private static int bin(double station){return (int)Math.floor(station/8);}
    private static boolean isRhomboid(RoadPaint.Strip s){return s.symbol().startsWith("curve-1_")||s.symbol().startsWith("curve1_");}
    private static List<Point3> corners(RoadPaint.Strip s){
        return List.of(s.a().at(s.left()),s.a().at(s.right()),s.b().at(s.right()),s.b().at(s.left()));
    }
    private static Point3 project(RoadEnvelope.Deck plane,Point3 p){return new Point3(p.x(),plane.yAt(p),p.z());}
    private static RoadRibbon.Station row(Point3 left,Point3 right,double station){
        var width=right.sub(left);
        return new RoadRibbon.Station(left.mix(right,.5),width.x(),width.z(),station,1,null,width.y());
    }
    private static double phaseGrid(double from,double phase,double pitch){return Math.ceil((from+phase)/pitch)*pitch-phase;}
    /** Place boards only on actual retained outer rails, after openings and
     * short fragments have been removed by the same guardrail generator. */
    public static List<RoadFixtures.Part> signs(RoadGraph.Segment road,RoadRibbon path,Seats seats){
        var result=new ArrayList<RoadFixtures.Part>();var profile=road.edge().profile();double phase=road.edge().paintPhase();
        for(var bend:signBends(road,path)){
        double radius=(bend.to()-bend.from())/Math.max(1e-6,turning(path,bend));
        // Round the interval so separately built pieces of the same curve keep
        // their phase despite small differences in sampled curvature.
        double pitch=Math.max(18,Math.min(60,6*Math.round(radius*.3/6)));
        for(double d=phaseGrid(bend.from()+1.25,phase,pitch);d<=bend.to()-1.25;d+=pitch){
            var row=path.station(d);var active=LaneTapers.activeLanes(profile,row);
            boolean opposing=active.stream().anyMatch(l->l.flow()==CrossSection.Flow.FORWARD)
                    &&active.stream().anyMatch(l->l.flow()==CrossSection.Flow.REVERSE);
            for(var flow:List.of(CrossSection.Flow.FORWARD,CrossSection.Flow.REVERSE)){
                if(active.stream().noneMatch(l->l.flow()==flow))continue;
                int direction=flow==CrossSection.Flow.FORWARD?1:-1;
                // Opposing traffic belongs to its actual side of the profile,
                // including a reversed or left-driving lane arrangement.
                // A one-way road uses its traffic-right outer guardrail.
                double lateral=active.stream().filter(l->l.flow()==flow).mapToDouble(l->{
                    var delta=row.at(l.center()).sub(row.center());return delta.x()*row.rightX()+delta.z()*row.rightZ();
                }).average().orElse(0);
                int side=opposing?(lateral<0?-1:1):direction;var seat=seats.at(d,side);
                if(seat==null||seats.at(d-1,side)==null||seats.at(d+1,side)==null)continue;
                double norm=Math.hypot(row.rightX(),row.rightZ());if(norm<1e-8)continue;
                var face=new RoadRibbon.Station(seat.foot(),direction*row.rightX()/norm,direction*row.rightZ()/norm,d);
                result.addAll(Gantries.curveChevron(face,side*direction,bend.turn()*direction,seat.top()));
            }
        }
        }
        return List.copyOf(result);
    }
    private CurveGuidance(){}
}
