package com.sora.splineroads.graph;

import java.util.*;

/** A lane junction links the authored ramp endpoint to a station on the unchanged host alignment. */
public final class LaneJunctions {
    public record Choice(UUID road,String lane,int side,long revision,UUID alignment,double offset){
        public Choice(UUID road,String lane,int side,long revision,UUID alignment){this(road,lane,side,revision,alignment,0);}
        public Choice(UUID road,String lane,int side,long revision){this(road,lane,side,revision,road);}
        public Choice{Objects.requireNonNull(road);Objects.requireNonNull(lane);Objects.requireNonNull(alignment);if(!Double.isFinite(offset)||Math.abs((long)side)>1)throw new IllegalArgumentException("道路边缘无效");}
    }
    public record Target(RoadGraph.Segment host, LaneTapers.Lane lane, double parameter, double error,int side) {}

    public static Target find(RoadGraph.Node endpoint, Collection<RoadGraph.Segment> roads) {
        return find(endpoint,roads,null);
    }
    public static Target find(RoadGraph.Node endpoint, Collection<RoadGraph.Segment> roads,Choice choice) {
        Target best = null;
        for (var host : roads) {
            if(choice!=null&&!host.edge().id().equals(choice.road())&&!host.edge().alignment().equals(choice.alignment()))continue;
            if (host.edge().interchange()!=null&&(choice==null||host.edge().interchange().junctionFill())||host.edge().toll()!=null || !host.edge().rail().sources().isEmpty() || endpoint.id().equals(host.start().id()) || endpoint.id().equals(host.end().id())) continue;
            boolean template=host.edge().interchange()!=null;
            var samples=template?null:host.curve().parameterSamples(.025);
            var original=template?null:RoadRibbon.of(host.curve(),host.start().curveCut(),host.end().curveCut());
            var ribbon=host.ribbon();
            var profile=host.edge().profile();var lanes=LaneTapers.lanes(profile);
            int side=choice==null?0:choice.side();
            for (var lane : lanes) {
                if(choice!=null&&(side==0?!lane.id().equals(choice.lane()):!lane.equals(side<0?lanes.get(0):lanes.get(lanes.size()-1))))continue;
                double offset=side==0?lane.center()+(choice==null?0:choice.offset()):side*profile.width()/2;
                double height=side==0?lane.height():profile.bands().get(side<0?0:profile.bands().size()-1).height();
                for (int i = 1; i < ribbon.stations().size(); i++) {
                    var a = ribbon.stations().get(i - 1).at(offset);
                    var b = ribbon.stations().get(i).at(offset);
                    var p = RoadFixtures.offset(endpoint.position(), 0, -height, 0);
                    double dx=b.x()-a.x(), dy=b.y()-a.y(), dz=b.z()-a.z();
                    double lengthSquared=dx*dx+dy*dy+dz*dz;
                    if (lengthSquared<1e-12) continue;
                    double f=Math.max(0,Math.min(1,((p.x()-a.x())*dx+(p.y()-a.y())*dy+(p.z()-a.z())*dz)/lengthSquared));
                    double error=a.mix(b,f).distance(p);
                    if (error>.035 || best!=null && error>=best.error()-1e-8) continue;
                    double meter=ribbon.stations().get(i-1).length()+f*(ribbon.stations().get(i).length()-ribbon.stations().get(i-1).length());
                    var frame=ribbon.station(meter);
                    if(side==0&&frame.at(lane.center()-lane.width()/2).distance(frame.at(lane.center()+lane.width()/2))<1e-5)continue;
                    double t=template?meter/ribbon.length():parameterAt(meter,original,samples);
                    best=new Target(host,lane,t,error,side);
                }
            }
        }
        if(choice!=null&&best==null)throw new IllegalArgumentException("选中的接入车道或边缘已改变，请重新点选");
        return best;
    }

    private static double parameterAt(double meter,RoadRibbon original,List<RoadCurve.Sample> samples) {
        var rows=original.stations();
        for(int i=1;i<rows.size();i++)if(rows.get(i).length()>=meter){
            double f=(meter-rows.get(i-1).length())/Math.max(1e-12,rows.get(i).length()-rows.get(i-1).length());
            return samples.get(i-1).t()+f*(samples.get(i).t()-samples.get(i-1).t());
        }
        return 1;
    }
    public static boolean attached(RoadGraph.Node endpoint,RoadGraph.Segment host) {
        var socket=endpoint.socket();
        return socket!=null && (socket.hostNode().equals(host.start().id())&&socket.matches(host.edge().startPort())
            || socket.hostNode().equals(host.end().id())&&socket.matches(host.edge().endPort()));
    }
    public static boolean sitsOnLane(RoadGraph.Node endpoint,RoadGraph.Segment host){
        if(!attached(endpoint,host))return false;
        boolean start=endpoint.socket().hostNode().equals(host.start().id());
        var ribbon=host.ribbon();var frame=ribbon.station(start?0:ribbon.length());
        var p=endpoint.position();
        var form=host.edge().form();
        if(form!=null&&form.kind()==RoadForm.Kind.CLASSIC_ARM){
            var at=host.start().position();
            boolean touch=form.faces().stream().filter(f->f.layer()==RoadForm.Layer.DECK).anyMatch(f->{
                var face=new RoadEnvelope.Deck(at.add(f.a()),at.add(f.b()),at.add(f.c()),0,0);
                if(Math.abs(face.area())<1e-8)return false;
                return face.heights(p.x()-.05,p.z()-.05,p.x()+.05,p.z()+.05)!=null&&Math.abs(face.yAt(p)-p.y())<.08;
            });
            if(touch&&Math.abs(p.sub(frame.center()).x()*frame.rightZ()-p.sub(frame.center()).z()*frame.rightX())<.3)return true;
        }
        double dx=p.x()-frame.center().x(),dz=p.z()-frame.center().z();
        if(DrawnAccess.SOCKET.equals(endpoint.socket().lane())&&form!=null&&form.kind()==RoadForm.Kind.ACCESS_HOST){
            double along=Math.abs(dx*frame.rightZ()-dz*frame.rightX());
            double across=dx*frame.rightX()+dz*frame.rightZ();
            var l=frame.at(-host.edge().profile().width()/2);var r=frame.at(host.edge().profile().width()/2);
            double left=(l.x()-frame.center().x())*frame.rightX()+(l.z()-frame.center().z())*frame.rightZ();
            double right=(r.x()-frame.center().x())*frame.rightX()+(r.z()-frame.center().z())*frame.rightZ();
            return along<.15&&Math.abs(p.y()-frame.center().y()-across*frame.crossGrade())<.15&&across>=left-.1&&across<=right+.1;
        }
        for(var lane:LaneTapers.lanes(host.edge().profile())){
            if(!lane.id().equals(endpoint.socket().lane()))continue;
            if(endpoint.socket().side()==0&&LaneTapers.physicalWidth(lane,frame)<1e-5)continue;
            int side=endpoint.socket().side();var profile=host.edge().profile();
            if(host.edge().form()!=null && host.edge().form().kind()==RoadForm.Kind.SLIP_HOST && frame.widening()!=null){
                double slot=lane.center()+(frame.widening().extra()>lane.width()*.9?Math.signum(lane.center())*lane.width()/4:0);
                var expected=RoadFixtures.offset(frame.at(slot),0,lane.height(),0);
                if(expected.distance(p)<=.15)return true;
            }
            // Native ordinary interchange mouths are authored on the selected
            // motor pavement, inside any cycle/walk verge. Their saved side is
            // the chosen carriageway, not a request to move onto the outer walk.
            boolean motorMouth=side!=0&&(endpoint.socket().slowCrossing()||host.edge().interchange()!=null
                    &&profile.roadClass()==CrossSection.RoadClass.ORDINARY);
            double height=side==0||motorMouth?lane.height():profile.bands().get(side<0?0:profile.bands().size()-1).height();
            double across=dx*frame.rightX()+dz*frame.rightZ();
            if(Math.abs(p.y()-frame.center().y()-height-across*frame.crossGrade())>.035)continue;
            // The split cubic has the same tangent, but the adaptive polygon can have a new end chord.
            var tangent=host.curve().tangent(start?0:1);double l=Math.hypot(tangent.x(),tangent.z());
            if(l<1e-8)continue;
            double along=Math.min(Math.abs(dx*frame.rightZ()-dz*frame.rightX()),Math.abs((dx*tangent.x()+dz*tangent.z())/l));
            var low=frame.at(lane.center()-lane.width()/2).sub(frame.center());var high=frame.at(lane.center()+lane.width()/2).sub(frame.center());
            double laneLow=low.x()*frame.rightX()+low.z()*frame.rightZ(),laneHigh=high.x()*frame.rightX()+high.z()*frame.rightZ();
            boolean matches;
            if(side==0)matches=across>=Math.min(laneLow,laneHigh)-.035&&across<=Math.max(laneLow,laneHigh)+.035;
            else if(motorMouth){
                double nominal=lane.center()+side*lane.width()/2;
                int selected=-1;for(int i=0;i<profile.bands().size();i++)if(profile.bands().get(i).id().equals(lane.id()))selected=i;
                for(int i=selected+side;selected>=0&&i>=0&&i<profile.bands().size();i+=side){
                    var shoulder=profile.bands().get(i);
                    if(shoulder.kind()!=CrossSection.Kind.SHOULDER||Math.abs(shoulder.height()-lane.height())>1e-6
                            ||shoulder.direction()!=CrossSection.Flow.NONE&&shoulder.direction()!=lane.flow())break;
                    nominal+=side*shoulder.width();
                }
                var exterior=frame.at(nominal).sub(frame.center());double outer=exterior.x()*frame.rightX()+exterior.z()*frame.rightZ();
                double inner=side<0?Math.max(laneLow,laneHigh):Math.min(laneLow,laneHigh);
                matches=across>=Math.min(inner,outer)-.035&&across<=Math.max(inner,outer)+.035;
            }else{
                var exterior=frame.at(side*profile.width()/2).sub(frame.center());
                double outer=exterior.x()*frame.rightX()+exterior.z()*frame.rightZ();
                matches=Math.abs(across-outer)<=.1;
            }
            if(along<=.035+lane.width()*.015&&matches)return true;
        }
        return false;
    }

    /** Only the contiguous overlap at this endpoint can share pavement. A later return across the host remains a crossing. */
    public static Set<Integer> sharedStrips(RoadGraph.Segment branch,RoadGraph.Segment host,
                                            List<RoadEnvelope.Deck> ramp,List<RoadEnvelope.Deck> main) {
        boolean start=attached(branch.start(),host), end=attached(branch.end(),host);
        return sharedStrips(start,end,ramp,main);
    }
    public static Set<Integer> sharedStrips(boolean start,boolean end,List<RoadEnvelope.Deck> ramp,List<RoadEnvelope.Deck> main){
        if (!start&&!end) return Set.of();
        return sharedStrips(start,end,ramp,new DeckClipIndex(main));
    }
    public static Set<Integer> sharedStrips(boolean start,boolean end,List<RoadEnvelope.Deck> ramp,DeckClipIndex main){
        if (!start&&!end) return Set.of();
        var touching=new TreeSet<Integer>();
        var candidates=new ArrayList<RoadEnvelope.Deck>();
        for(var a:ramp){
            if(touching.contains(a.strip()))continue;
            candidates.clear();main.collect(a.a(),a.b(),a.c(),a.c(),candidates);
            for(var b:candidates)if(RoadEnvelope.coplanarOverlap(a,b)){
                touching.add(a.strip());break;
            }
        }
        if (touching.isEmpty()) return Set.of();
        int last=ramp.stream().mapToInt(RoadEnvelope.Deck::strip).max().orElse(0);
        var allowed=new HashSet<Integer>();
        if(start)for(int i=1;touching.contains(i);i++)allowed.add(i);
        if(end)for(int i=last;touching.contains(i);i--)allowed.add(i);
        return allowed;
    }
    /** Preserve source face identity, order and duplicates while testing the
     * original exact coplanar predicate only against spatial candidates. */
    public static void appendOverlappingPavement(List<RoadEnvelope.Deck> out,List<RoadEnvelope.Deck> source,DeckClipIndex targets){
        var nearby=new ArrayList<RoadEnvelope.Deck>();
        for(var face:source){
            nearby.clear();targets.collect(face.a(),face.b(),face.c(),face.c(),nearby);
            for(var main:nearby)if(RoadEnvelope.coplanarOverlap(face,main)){out.add(face);break;}
        }
    }
    public static List<RoadEnvelope.Deck> clip(RoadEnvelope.Deck face,List<RoadEnvelope.Deck> masks){
        if(masks.isEmpty())return List.of(face);
        var original=List.of(face.a(),face.b(),face.c());
        List<List<Point3>> pieces=List.of(original);
        for(var cut:masks){
            ArrayList<List<Point3>> next=null;
            for(int i=0;i<pieces.size();i++){
                var piece=pieces.get(i);var clipped=RoadEnvelope.subtractPolygon(face,piece,cut);
                boolean same=clipped.size()==1&&clipped.get(0)==piece;
                if(next==null){
                    if(same)continue;
                    next=new ArrayList<>(pieces.size()+2);
                    for(int previous=0;previous<i;previous++)next.add(pieces.get(previous));
                }
                if(same)next.add(piece);
                else for(var child:clipped)next.add(child);
            }
            if(next!=null)pieces=next;
            if(pieces.isEmpty())break;
        }
        if(pieces.size()==1&&pieces.get(0)==original)return List.of(face);
        var result=new ArrayList<RoadEnvelope.Deck>();
        for(var polygon:pieces)for(int i=2;i<polygon.size();i++){
            var triangle=new RoadEnvelope.Deck(polygon.get(0),polygon.get(i-1),polygon.get(i),face.clearance(),face.strip(),face.thickness(),face.plantingSeat(),face.pier(),face.contact());
            if(Math.abs(triangle.area())>1e-10)result.add(triangle);
        }
        return result;
    }
    /** Physical deck cuts keep the original strip masks intact. Each local
     * index only excludes distant masks; source order, duplicate entries and
     * the exact polygon subtraction remain unchanged. */
    public static List<RoadEnvelope.Deck> clipAll(List<RoadEnvelope.Deck> faces,Map<Integer,List<RoadEnvelope.Deck>> masks){
        var queries=new HashMap<Integer,Integer>();
        for(var face:faces)if(masks.getOrDefault(face.strip(),List.of()).size()>=24)
            queries.merge(face.strip(),1,Integer::sum);
        var indexes=new HashMap<Integer,DeckClipIndex>();var nearby=new ArrayList<RoadEnvelope.Deck>();
        var result=new ArrayList<RoadEnvelope.Deck>();
        for(var face:faces){
            var cuts=masks.getOrDefault(face.strip(),List.of());
            if(cuts.size()>=24){
                nearby.clear();
                if(queries.get(face.strip())<=2)DeckClipIndex.collectDirect(face,cuts,nearby);
                else{
                    var index=indexes.computeIfAbsent(face.strip(),strip->new DeckClipIndex(cuts));
                    index.collect(face.a(),face.b(),face.c(),face.c(),nearby);
                }
                result.addAll(clip(face,nearby));
            }else result.addAll(clip(face,cuts));
        }
        return result;
    }
    public record Line(Point3 a,Point3 b){}
    public static List<Line> exposed(Point3 a,Point3 b,List<RoadEnvelope.Deck> masks){
        var covered=new ArrayList<double[]>();
        for(var mask:masks){var hit=RoadEnvelope.coveredLine(a,b,mask);if(hit!=null)covered.add(hit);}
        covered.sort(Comparator.comparingDouble(v->v[0]));
        var result=new ArrayList<Line>();double first=0;
        for(var hit:covered){
            if(first<hit[0]-1e-8)result.add(new Line(a.mix(b,first),a.mix(b,hit[0])));
            first=Math.max(first,hit[1]);
        }
        if(first<1-1e-8)result.add(new Line(a.mix(b,first),b));
        return result;
    }
    private LaneJunctions() {}
}
