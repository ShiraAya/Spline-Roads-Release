package com.sora.splineroads.graph;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;

/** Server-resolved bearings are stored with the road so rendering and collision share the same geometry. */
public final class BridgePiers {
    /** Fit the complete bearing footprint to the triangulated deck, including bends and grades. */
    public static double bearingHeight(RoadRibbon path,List<RoadEnvelope.Deck> decks,double station,
                                       double reach,boolean single,boolean portal,double depth,double fallback){
        return bearingHeight(path,decks,station,reach,single,portal,depth,fallback,0);
    }
    public static double bearingHeight(RoadRibbon path,List<RoadEnvelope.Deck> decks,double station,
                                       double reach,boolean single,boolean portal,double depth,double fallback,double lateral){
        var row=path.station(station);var axis=physicalOffset(row,lateral);
        double half=single?0:reach+(portal?.75:0);
        var a=new Point3(axis.x()-row.rightX()*half,0,axis.z()-row.rightZ()*half);
        var b=new Point3(axis.x()+row.rightX()*half,0,axis.z()+row.rightZ()*half);
        var bearing=single?post(axis,1.5,1,row.rightX(),row.rightZ()):new RoadFixtures.Part(a,b,2.1,1,0xffffffff,true,true);
        var contact=bearing.collision();
        double radius=single?Math.sqrt(2)*.75:Math.hypot(half,1.05),height=fallback;
        var rows=path.stations();
        for(var deck:decks){
            int strip=deck.strip();
            // A distant turn of a looping alignment is an obstacle, not this bearing's roof.
            if(strip>0&&strip<rows.size()&&(rows.get(strip).length()<station-radius-1
                    ||rows.get(strip-1).length()>station+radius+1))continue;
            for(var face:contact)for(var point:RoadEnvelope.overlap(deck,face))
                height=Math.min(height,point.y()-deck.thickness()-depth);
        }
        return height-1e-6;
    }

    /** Bearing reaches are measured in the physical bridge frame. RoadRibbon.at
     * takes a nominal band coordinate: its saved, possibly nonlinear widening
     * map must not be applied a second time to a surveyed support offset. */
    public static Point3 physicalOffset(RoadRibbon.Station row,double lateral){
        return new Point3(row.center().x()+row.rightX()*lateral,
                row.center().y()+row.crossGrade()*lateral,row.center().z()+row.rightZ()*lateral);
    }

    /** Square columns use the same local axes as their bridge and bearing footprint. */
    public static RoadFixtures.Part post(Point3 base,double width,double height,double rightX,double rightZ){
        return post(base,width,height,rightX,rightZ,SHAFT);
    }
    private static final int SHAFT=0xffe3e5e1, FOOT=0xff8999a1, BEAM=0xffc5cfd1;
    private static final int[] CAPITAL={0xffa6b1b5,0xffdde0dc,0xff87969c};
    private static RoadFixtures.Part post(Point3 base,double width,double height,double rightX,double rightZ,int tint){
        var right=new Point3(rightX,0,rightZ);var halfRun=new Point3(rightZ,0,-rightX).mul(width/2);
        return new RoadFixtures.Part(base.sub(halfRun),base.add(halfRun),width,height,tint,true,true,
                right,right,RoadFixtures.Surface.PIER);
    }
    /** Fit a bearing plate on the independent single shaft below a diamond ramp.
     * The four corners are surveyed on the saved ramp, never on an adjacent storey.
     * Intersecting the two plate triangles with every roof triangle also checks
     * the interior where the deck grade changes across the plate. */
    public static List<RoadFixtures.Part> parts(Pier pier,RoadGraph.Edge edge,List<RoadEnvelope.Deck> decks){
        var parts=pier.parts();
        if(!pier.single()||edge.interchange()==null||!edge.interchange().diamondRamp())return parts;
        double width=1.46;
        var footprint=post(pier.soffit(),width,1,pier.rightX(),pier.rightZ());
        var corners=footprint.bottom();var roof=new double[4];
        java.util.Arrays.fill(roof,Double.POSITIVE_INFINITY);
        var local=new ArrayList<RoadEnvelope.Deck>();
        var footprintFaces=footprint.collision();
        for(var deck:decks){
            var overlaps=false;
            for(var face:footprintFaces)if(RoadEnvelope.hasArea(RoadEnvelope.overlap(deck,face))){overlaps=true;break;}
            if(!overlaps)continue;
            local.add(deck);
            for(int i=0;i<4;i++)if(deck.containsXZ(corners.get(i)))
                roof[i]=Math.min(roof[i],deck.yAt(corners.get(i))-deck.thickness());
        }
        for(double value:roof)if(!Double.isFinite(value))return parts;
        double highest=java.util.Arrays.stream(roof).max().orElseThrow();
        if(highest-pier.soffit().y()<.001)return parts;
        double depth=highest-pier.soffit().y()+.08;
        var first=footprint.a();var last=footprint.b();
        var a=new Point3(first.x(),(roof[0]+roof[1])*.5-depth,first.z());
        var b=new Point3(last.x(),(roof[2]+roof[3])*.5-depth,last.z());
        var rightA=new Point3(pier.rightX(),(roof[1]-roof[0])/width,pier.rightZ());
        var rightB=new Point3(pier.rightX(),(roof[2]-roof[3])/width,pier.rightZ());
        var plate=new RoadFixtures.Part(a,b,width,depth,0xffa5abac,true,true,rightA,rightB,RoadFixtures.Surface.CONCRETE);
        double correction=0;
        for(var face:plate.collision())for(var deck:local)for(var p:RoadEnvelope.overlap(face,deck))
            correction=Math.max(correction,p.y()-(deck.yAt(p)-deck.thickness()));
        var shift=new Point3(0,-correction-1e-7,0);
        var fitted=new ArrayList<>(parts);
        fitted.add(new RoadFixtures.Part(a.add(shift),b.add(shift),width,depth,plate.color(),true,true,rightA,rightB,plate.surface()));
        return List.copyOf(fitted);
    }

    private static RoadEnvelope.Deck projected(RoadEnvelope.Deck face){
        return new RoadEnvelope.Deck(new Point3(face.a().x(),0,face.a().z()),new Point3(face.b().x(),0,face.b().z()),new Point3(face.c().x(),0,face.c().z()),0,-1);
    }
    private record SeatContact(List<Point3> overlap,RoadEnvelope.Deck cut){}
    /** The entire square foundation must be covered by a continuous permitted
     * lower road strip. Its lowest real deck corner becomes the bearing plane. */
    public static double seatHeight(Point3 head,double width,List<RoadEnvelope.Deck> roads){
        return seatHeight(head,width,roads,1,0);
    }
    /** Conservative footprint candidates; the full polygon-coverage and height
     * checks below remain identical to an unindexed foundation survey. */
    public static double seatHeight(Point3 head,double width,DeckClipIndex roads,double rightX,double rightZ){
        var foot=post(head,width,1,rightX,rightZ).bottom();var local=new ArrayList<RoadEnvelope.Deck>();
        roads.collect(foot.get(0),foot.get(1),foot.get(2),foot.get(3),local);
        return seatHeight(head,width,local,rightX,rightZ);
    }
    public static double seatHeight(Point3 head,double width,List<RoadEnvelope.Deck> roads,double rightX,double rightZ){
        var at=new Point3(head.x(),0,head.z());
        var foot=post(at,width,1,rightX,rightZ).collision().stream().map(BridgePiers::projected).toList();
        var candidates=roads.stream().filter(RoadEnvelope.Deck::plantingSeat).filter(d->d.containsXZ(head)&&d.yAt(head)<head.y()-.4)
            .sorted(java.util.Comparator.comparingDouble((RoadEnvelope.Deck d)->d.yAt(head)).reversed()).toList();
        if(candidates.isEmpty())return Double.NaN;
        var attempted=new HashSet<BitSet>();var contacts=new SeatContact[roads.size()];var levels=new double[roads.size()];
        for(int i=0;i<roads.size();i++)if(roads.get(i).plantingSeat())levels[i]=roads.get(i).yAt(head);
        for(var center:candidates){
            double target=center.yAt(head),low=Double.POSITIVE_INFINITY,high=Double.NEGATIVE_INFINITY;
            // Different containing triangles often select exactly the same
            // ordered surfaces. A failed coverage/height result is reusable
            // only for that identical set, never for approximately equal levels.
            var selected=new BitSet(roads.size());
            for(int i=0;i<roads.size();i++)if(roads.get(i).plantingSeat()&&!(Math.abs(levels[i]-target)>RoadEnvelope.THICKNESS))selected.set(i);
            if(!attempted.add(selected))continue;
            List<RoadEnvelope.Deck> remaining=foot;
            for(int i=selected.nextSetBit(0);i>=0;i=selected.nextSetBit(i+1)){
                var contact=contacts[i];
                if(contact==null){
                    var road=roads.get(i);var overlap=new ArrayList<Point3>();
                    for(var f:foot)overlap.addAll(RoadEnvelope.overlap(road,f));
                    contacts[i]=contact=new SeatContact(overlap,overlap.size()<3?null:projected(road));
                }
                if(contact.overlap().size()<3)continue;
                // Keep checking every selected surface even after coverage is
                // complete: a later overlapping slope can still reject the seat.
                for(var p:contact.overlap()){low=Math.min(low,p.y());high=Math.max(high,p.y());}
                var next=new ArrayList<RoadEnvelope.Deck>();
                for(var f:remaining)next.addAll(RoadEnvelope.subtract(f,contact.cut()));remaining=next;
            }
            if(remaining.isEmpty()&&high<head.y()-.4&&high-low<=RoadEnvelope.THICKNESS+1e-7)return low;
        }
        return Double.NaN;
    }

    /** The main road owns the whole frame. Ramp alignments identify the two deck bearings across work-section cuts. */
    public record SharedFrame(java.util.UUID leftRamp,java.util.UUID rightRamp,double left,double right,
                              double leftFloor,double rightFloor,double beamTop){
        public SharedFrame{
            if(leftRamp==null||rightRamp==null||leftRamp.equals(rightRamp)||!Double.isFinite(left)||!Double.isFinite(right)
                    ||left>=0||right<=0||!Double.isFinite(beamTop)||!Double.isFinite(leftFloor)||!Double.isFinite(rightFloor)
                    ||beamTop-Math.max(leftFloor,rightFloor)<=.8)throw new IllegalArgumentException("共用桥墩尺寸无效");
        }
        public boolean bears(java.util.UUID alignment){return leftRamp.equals(alignment)||rightRamp.equals(alignment);}
    }
    public record Pier(double station, Point3 soffit, double floor, double rightX, double rightZ, double reach, boolean single,Double rightFloor,double capOffset,SharedFrame shared) {
        public Pier(double station,Point3 soffit,double floor,double rightX,double rightZ,double reach,boolean single,Double rightFloor,double capOffset){
            this(station,soffit,floor,rightX,rightZ,reach,single,rightFloor,capOffset,null);
        }
        public Pier(double station,Point3 soffit,double floor,double rightX,double rightZ,double reach,boolean single,Double rightFloor){
            this(station,soffit,floor,rightX,rightZ,reach,single,rightFloor,0);
        }
        public Pier(double station,Point3 soffit,double floor,double rightX,double rightZ,double reach,boolean single){
            this(station,soffit,floor,rightX,rightZ,reach,single,null);
        }
        public List<Point3> foundations(){
            if(shared!=null)return List.of(point(0,floor),point(shared.left,shared.leftFloor),point(shared.right,shared.rightFloor));
            return rightFloor==null?List.of(point(0,floor)):List.of(point(-reach,floor),point(reach,rightFloor));
        }
        public Pier {
            if(shared!=null&&(single||rightFloor!=null||capOffset!=0||shared.beamTop>soffit.y()+1e-8||shared.beamTop-floor<=.8))
                throw new IllegalArgumentException("共用横梁的承托高度无效");
            // NBT omits zero offsets. Canonicalize signed zero so a centred
            // support remains equal to its saved/reloaded representation.
            if(capOffset==0)capOffset=0;
            if(!Double.isFinite(capOffset)||Math.abs(capOffset)>reach||(single||rightFloor!=null)&&capOffset!=0)
                throw new IllegalArgumentException("桥墩盖梁偏移无效");
            if(rightFloor!=null&&(!Double.isFinite(rightFloor)||single||rightFloor>soffit.y()-.8))throw new IllegalArgumentException("双柱桥墩基础无效");
            if (!Double.isFinite(station) || station < 0 || !Double.isFinite(floor) || !Double.isFinite(reach) || reach <= 0 || floor >= soffit.y()
                    || Math.abs(Math.hypot(rightX, rightZ) - 1) > .001) {
                throw new IllegalArgumentException("桥墩几何无效");
            }
        }
        private Point3 point(double offset, double height) {
            return new Point3(soffit.x() + rightX * offset, height, soffit.z() + rightZ * offset);
        }
        public List<RoadFixtures.Part> parts() {
            var pieces = new ArrayList<RoadFixtures.Part>();
            double top = soffit.y() - (single ? 0 : .8);
            if(shared!=null){
                double low=shared.beamTop,beamBase=low-.8,step=soffit.y()-low;
                boolean level=step<=1e-5;
                double centerTop=level?beamBase:Math.max(low,soffit.y()-.8);
                post(pieces,floor,1.9,centerTop-floor,SHAFT);
                post(pieces,floor,2.15,.36,FOOT);
                for(var base:List.of(point(shared.left,shared.leftFloor),point(shared.right,shared.rightFloor))){
                    pieces.add(BridgePiers.post(base,1.9,beamBase-base.y(),rightX,rightZ));
                    pieces.add(BridgePiers.post(base,2.15,.36,rightX,rightZ,FOOT));
                }
                if(level){
                    pieces.add(cap(shared.left-1.075,shared.right+1.075,beamBase,.8));
                }else{
                    pieces.add(cap(shared.left-1.075,-.95,beamBase,.8));
                    pieces.add(cap(.95,shared.right+1.075,beamBase,.8));
                    pieces.add(cap(-reach,reach,centerTop,soffit.y()-centerTop));
                }
                return List.copyOf(pieces);
            }
            if(rightFloor!=null){
                for(var base:foundations()){
                    pieces.add(BridgePiers.post(base,1.9,top-base.y(),rightX,rightZ));
                    pieces.add(BridgePiers.post(base,2.15,.36,rightX,rightZ,FOOT));
                }
                pieces.add(cap(-reach-.75,reach+.75,top,.8));
                return List.copyOf(pieces);
            }
            post(pieces, floor, 1.5, top - floor, SHAFT);
            if (!single) {
                post(pieces, floor, 1.9, Math.min(.35, top - floor), FOOT);
                if (top - floor > 2) {
                    for (int i=0; i<3; i++) post(pieces, top-.6+i*.2, 1.75+i*.25, .2, CAPITAL[i]);
                }
                pieces.add(cap(capOffset-reach,capOffset+reach,top,.8));
            }
            return List.copyOf(pieces);
        }
        private RoadFixtures.Part cap(double left,double right,double base,double height){
            return new RoadFixtures.Part(point(left,base),point(right,base),2.1,height,BEAM,true,true,null,null,RoadFixtures.Surface.PIER);
        }
        private void post(List<RoadFixtures.Part> pieces, double y, double width, double height, int tint) {
            var p=point(0,y);
            pieces.add(BridgePiers.post(p,width,height,rightX,rightZ,tint));
        }
    }
    public record Span(double from,double to,boolean left,boolean right){
        public Span{if(!Double.isFinite(from)||!Double.isFinite(to)||from<0||to<=from||!left&&!right)throw new IllegalArgumentException("无效的高架区间");}
    }
    public record Layout(boolean resolved,List<Pier> piers,List<Span> spans,double offset,double runLength){
        public Layout(boolean resolved,List<Pier> piers,List<Span> spans){this(resolved,piers,spans,0,0);}
        public Layout withRun(double from,double length){return new Layout(resolved,piers,spans,from,length);}
        public Layout(boolean resolved,List<Pier> piers){this(resolved,piers,List.of());}
        public boolean raised(double meter,int side){
            for(var span:spans)if(meter>=span.from()&&meter<span.to()&&(side<0?span.left():span.right()))return true;
            return false;
        }
        public static final Layout UNPLANNED=new Layout(false,List.of());
        public Layout {
            if(!Double.isFinite(offset)||!Double.isFinite(runLength)||offset<0||runLength<0)throw new IllegalArgumentException("桥梁里程无效");
            piers=List.copyOf(piers);spans=List.copyOf(spans);}
        public Layout within(double from,double to,boolean last){
            if(piers.isEmpty()&&spans.isEmpty()&&runLength==0)return this;
            var clipped=new ArrayList<Span>();
            for(var s:spans){double a=Math.max(from,s.from()),b=Math.min(to,s.to());if(b>a)clipped.add(new Span(a-from,b-from,s.left(),s.right()));}
            return new Layout(resolved,piers.stream().filter(p->p.station()>=from-1e-7&&(last||p.station()<to-1e-7))
                    .map(p->new Pier(Math.max(0,p.station()-from),p.soffit(),p.floor(),p.rightX(),p.rightZ(),p.reach(),p.single(),p.rightFloor(),p.capOffset(),p.shared())).toList(),clipped,runLength>0?offset+from:0,runLength);
        }
    }
    private BridgePiers(){}
}
