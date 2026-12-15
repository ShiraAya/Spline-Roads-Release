package com.sora.splineroads.graph;

import java.util.*;

/** Native 3.0 junction measurements. Work sections never become new ramp terminals. */
public final class RampMouths {
    public record Alignment(List<RoadGraph.Segment> pieces,RoadRibbon path,CrossSection profile,List<Double> offsets) {
        public Alignment {pieces=List.copyOf(pieces);offsets=List.copyOf(offsets);}
        public RoadGraph.Segment owner(double meter){return pieces.get(index(meter));}
        public CrossSection profileAt(double meter){return owner(meter).edge().profile();}
        public boolean laneConnector(){return pieces.get(0).edge().laneConnector();}
        public boolean terminal(boolean start){
            var piece=pieces.get(start?0:pieces.size()-1);var node=start?piece.start():piece.end();
            var template=piece.edge().interchange();
            if(template!=null)return template.terminalFlags()>=0&&(template.terminalFlags()&(start?1:2))!=0;
            // Authored socket endpoints are real even when the host was split into work sections.
            if(node.socket()!=null)return true;
            return !node.curveCut()&&!(start?piece.edge().startPort():piece.edge().endPort())
                    .equals(RoadJunctions.cutPort(piece.edge().alignment(),node.id(),start));
        }
        public double localMeter(double meter){return Math.max(0,Math.min(owner(meter).ribbon().length(),meter-offsets.get(index(meter))));}
        private int index(double meter){int i=0;while(i+1<offsets.size()&&meter>=offsets.get(i+1)-1e-7)i++;return i;}
        public RoadRibbon.Station station(double meter){
            if(meter>=0&&meter<=path.length())return path.station(meter);
            var end=path.station(meter<0?0:path.length());double extra=meter-(meter<0?0:path.length());
            var direction=tangent(end);return new RoadRibbon.Station(end.center().add(direction.mul(extra)),end.rightX(),end.rightZ(),meter,end.widthScale(),end.widening(),end.crossGrade());
        }
        public RoadRibbon.Station fromEnd(boolean start,double distance){return station(start?distance:path.length()-distance);}
    }
    public record Projection(RoadRibbon.Station station,double distance,double lateral){}
    /** opening/nose are distances from the ramp terminal towards the interior, hostMeter belongs to the full host. */
    public record Mouth(Alignment ramp,Alignment host,boolean start,int side,double hostMeter,double opening,double nose) {
        public Point3 origin(){return ramp.fromEnd(start,0).center();}
        public Point3 direction(){return tangent(ramp.fromEnd(start,0)).mul(start?1:-1);}
        public RoadRibbon.Station rampAt(double distance){return ramp.fromEnd(start,distance);}
        public RoadRibbon.Station hostAt(double distance){
            var point=rampAt(distance).center();var at=project(host.path(),point).station();
            if(at.length()<1e-7||at.length()>host.path().length()-1e-7){
                double along=dot(point.sub(at.center()),tangent(at));
                if(at.length()<1e-7&&along<0||at.length()>host.path().length()-1e-7&&along>0)return host.station(at.length()+along);
            }
            return at;
        }
    }
    public record Layout(List<Alignment> alignments,List<Mouth> mouths) {
        public Layout {alignments=List.copyOf(alignments);mouths=List.copyOf(mouths);}
    }
    public static Point3 tangent(RoadRibbon.Station row){double n=Math.hypot(row.rightX(),row.rightZ());return new Point3(row.rightZ()/n,0,-row.rightX()/n);}
    public static double dot(Point3 a,Point3 b){return a.x()*b.x()+a.y()*b.y()+a.z()*b.z();}
    public static Projection project(RoadRibbon path,Point3 point){
        var rows=path.stations();double best=Double.POSITIVE_INFINITY,meter=0;
        for(int i=1;i<rows.size();i++){
            var a=rows.get(i-1);var b=rows.get(i);var d=b.center().sub(a.center());double length=d.x()*d.x()+d.z()*d.z();
            if(length<1e-12)continue;
            var q=point.sub(a.center());double t=Math.max(0,Math.min(1,(q.x()*d.x()+q.z()*d.z())/length));
            var at=a.center().mix(b.center(),t);double distance=Math.hypot(point.x()-at.x(),point.z()-at.z());
            if(distance<best){best=distance;meter=a.length()+(b.length()-a.length())*t;}
        }
        var row=path.station(meter);double n=Math.hypot(row.rightX(),row.rightZ());
        double lateral=((point.x()-row.center().x())*row.rightX()+(point.z()-row.center().z())*row.rightZ())/n;
        return new Projection(row,best,lateral);
    }
    public static Layout layout(Collection<RoadGraph.Segment> roads){
        var groups=new TreeMap<UUID,List<RoadGraph.Segment>>();
        for(var road:roads)if(road.edge().interchange()==null||!road.edge().interchange().junctionFill())
            groups.computeIfAbsent(road.edge().alignment(),k->new ArrayList<>()).add(road);
        var alignments=new ArrayList<Alignment>();
        for(var group:groups.values()){
            var unseen=new LinkedHashSet<>(group);var starts=new HashMap<UUID,RoadGraph.Segment>();var ends=new HashSet<UUID>();
            for(var road:group){starts.put(road.start().id(),road);ends.add(road.end().id());}
            while(!unseen.isEmpty()){
                var first=unseen.stream().filter(s->!ends.contains(s.start().id())).findFirst().orElse(unseen.iterator().next());
                var run=new ArrayList<RoadGraph.Segment>();var next=first;
                while(next!=null&&unseen.remove(next)){
                    run.add(next);var candidate=starts.get(next.end().id());
                    next=candidate!=null&&candidate.start().position().distance(next.end().position())<1e-5?candidate:null;
                }
                alignments.add(join(run));
            }
        }
        alignments.sort(Comparator.comparingInt(a->a.pieces().get(0).edge().interchange()==null?0:a.pieces().get(0).edge().interchange().order()));
        var mouths=new ArrayList<Mouth>();
        for(var ramp:alignments){
            var form=ramp.pieces().get(0).edge().form();
            // Surveyed median access has its own native two-sided grade split, even with an R1 target.
            if(form!=null&&form.kind()==RoadForm.Kind.ACCESS_LINK)continue;
            if(!ramp.laneConnector()||ramp.profile().roadClass()==CrossSection.RoadClass.TURN_LANE||InterchangeLayout.weavingSide(ramp.profile())!=0)continue;
            for(boolean start:new boolean[]{true,false}){
                if(!ramp.terminal(start))continue;
                var tip=ramp.fromEnd(start,0);Alignment host=null;Projection nearest=null;double score=Double.POSITIVE_INFINITY;
                var terminal=start?ramp.pieces().get(0).start():ramp.pieces().get(ramp.pieces().size()-1).end();
                for(var candidate:alignments){
                    if(candidate==ramp||LaneTapers.lanes(candidate.profile()).isEmpty())continue;
                    // A native socket identifies its host even when that host is another free ramp.
                    // Proximity must not reassign it to a nearby parallel/opposing carriageway.
                    if(terminal.socket()!=null){
                        if(candidate.pieces().stream().noneMatch(p->LaneJunctions.attached(terminal,p)))continue;
                    }else if(candidate.laneConnector()&&(!InterchangeLayout.same(candidate.pieces().get(0).edge(),ramp.pieces().get(0).edge())
                            ||!InterchangeLayout.suppliesPavement(candidate.pieces().get(0).edge(),ramp.pieces().get(0).edge())))continue;
                    var projection=project(candidate.path(),tip.center());var at=projection.station();
                    if(Math.abs(surfaceHeight(at,tip.center())-tip.center().y())>.12||Math.abs(dot(tangent(tip),tangent(at)))<.94)continue;
                    // A projection can clamp to a remote host endpoint. Lateral
                    // overlap alone then loses the longitudinal separation.
                    // Use the real mapped edges so asymmetric widening remains eligible.
                    double reach=horizontalRadius(at,candidate.profile().width()/2)+horizontalRadius(tip,ramp.profile().width()/2);
                    if(projection.distance()>reach+.02)continue;
                    if(projectedGap(at,candidate.profile().width()/2,tip,ramp.profile().width()/2)>.02)continue;
                    double forward=dot(tangent(tip).mul(start?1:-1),tangent(at));
                    if((forward>0?candidate.path().length()-at.length():at.length())<8)continue;
                    var ahead=ramp.fromEnd(start,Math.min(12,ramp.path().length()/2));
                    double choice=projection.distance()+.25*project(candidate.path(),ahead.center()).distance();
                    if(choice<score){host=candidate;nearest=projection;score=choice;}
                }
                if(host==null)continue;
                double lateral=nearest.lateral();
                if(Math.abs(lateral)<.01)lateral=project(host.path(),ramp.fromEnd(start,Math.min(12,ramp.path().length()/2)).center()).lateral();
                int side=lateral<0?-1:1;double available=Math.min(256,ramp.path().length()),nose=Double.NaN,full=0;
                boolean narrowing=tip.widthScale()<.94;
                for(double d=0;d<=available;d=Math.min(available,d+.5)){
                    var at=ramp.fromEnd(start,d);var projection=project(host.path(),at.center());var main=projection.station();
                    if(narrowing&&at.widthScale()<.94)full=d;
                    double gap=projectedGap(main,host.profile().width()/2,at,ramp.profile().width()/2);
                    if(d>1&&(gap>=-.02||Math.abs(at.center().y()-surfaceHeight(main,at.center()))>.12)){nose=d;break;}
                    if(d==available)break;
                }
                if(!Double.isFinite(nose))continue;
                double opening=narrowing?Math.min(nose,full+.5):0;
                if(host.laneConnector()){
                    // A shared stem can be almost coincident for its first samples. Its
                    // actual separation determines the inner side, not sub-millimetre tip noise.
                    double departure=project(host.path(),ramp.fromEnd(start,nose).center()).lateral();
                    if(Math.abs(departure)>.1)side=departure<0?-1:1;
                }
                mouths.add(new Mouth(ramp,host,start,side,nearest.station().length(),opening,nose));
            }
        }
        return new Layout(alignments,mouths);
    }
    private static Alignment join(List<RoadGraph.Segment> pieces){
        var rows=new ArrayList<RoadRibbon.Station>();var offsets=new ArrayList<Double>();double length=0;
        for(var piece:pieces){
            offsets.add(length);var path=piece.ribbon();
            for(var row:path.stations()){
                if(!rows.isEmpty()&&row.length()<1e-8)continue;
                double ratio=piece.edge().profile().width()/pieces.get(0).edge().profile().width();
                var widening=row.widening();
                if(widening!=null&&Math.abs(ratio-1)>1e-10){
                    // The joined ribbon uses the first piece's nominal offsets.
                    // Rescale the input of each later lateral map; scaling only
                    // widthScale is ignored by Station.at when a map is present.
                    var ticks=new TreeSet<Double>();double x=-piece.edge().profile().width()/2;ticks.add(x);
                    for(var band:piece.edge().profile().bands()){x+=band.width();ticks.add(x);}
                    for(var point:widening.lateral())ticks.add(point.from());
                    var values=new ArrayList<RoadRibbon.Lateral>();
                    for(double at:ticks)values.add(new RoadRibbon.Lateral(at/ratio,widening.offset(at)));
                    widening=new RoadRibbon.Widening(-pieces.get(0).edge().profile().width()/2,pieces.get(0).edge().profile().width()/2,0,0,1,values);
                }
                rows.add(new RoadRibbon.Station(row.center(),row.rightX(),row.rightZ(),length+row.length(),row.widthScale()*ratio,widening,row.crossGrade()));
            }
            length+=path.length();
        }
        return new Alignment(pieces,new RoadRibbon(rows,List.of(),List.of()),pieces.get(0).edge().profile(),offsets);
    }
    private static double surfaceHeight(RoadRibbon.Station row,Point3 point){
        double n=row.rightX()*row.rightX()+row.rightZ()*row.rightZ();
        double offset=((point.x()-row.center().x())*row.rightX()+(point.z()-row.center().z())*row.rightZ())/Math.max(1e-9,n);
        return row.center().y()+offset*row.crossGrade();
    }
    private static double horizontalRadius(RoadRibbon.Station row,double half){
        var a=row.at(-half).sub(row.center());var b=row.at(half).sub(row.center());
        return Math.max(Math.hypot(a.x(),a.z()),Math.hypot(b.x(),b.z()));
    }
    /** Signed gap between the real cross sections in the host's lateral frame. */
    private static double projectedGap(RoadRibbon.Station host,double hostHalf,RoadRibbon.Station ramp,double rampHalf){
        double n=Math.hypot(host.rightX(),host.rightZ());
        var axis=new Point3(host.rightX()/n,0,host.rightZ()/n);
        double h0=dot(host.at(-hostHalf).sub(host.center()),axis),h1=dot(host.at(hostHalf).sub(host.center()),axis);
        double r0=dot(ramp.at(-rampHalf).sub(host.center()),axis),r1=dot(ramp.at(rampHalf).sub(host.center()),axis);
        return Math.max(Math.min(h0,h1)-Math.max(r0,r1),Math.min(r0,r1)-Math.max(h0,h1));
    }
    /** The actual motor boundary, including custom lane counts and median widths. */
    public static double motorEdge(CrossSection profile,int side){
        var lanes=LaneTapers.lanes(profile);if(lanes.isEmpty())return side*(profile.width()/2-.2);
        return side<0?lanes.stream().mapToDouble(l->l.center()-l.width()/2).min().orElseThrow():lanes.stream().mapToDouble(l->l.center()+l.width()/2).max().orElseThrow();
    }
    /** Same local band meaning as the editor: a level shoulder at least 3 m wide is an emergency lane.
     * The opposite carriageway, road preset name and road class cannot supply that space. */
    public static boolean emergencyShoulder(Mouth mouth){
        var row=mouth.hostAt(0);var profile=mouth.host().profileAt(row.length());var bands=profile.bands();
        int lane=outsideMotor(profile,mouth.side());if(lane<0)return false;
        var motor=bands.get(lane);double width=0;
        for(int i=lane+mouth.side();i>=0&&i<bands.size();i+=mouth.side()){
            var band=bands.get(i);
            if(band.kind()!=CrossSection.Kind.SHOULDER||Math.abs(band.height()-motor.height())>1e-6
                    ||band.direction()!=CrossSection.Flow.NONE&&band.direction()!=motor.direction())break;
            width+=band.width();
        }
        double edge=-profile.width()/2;for(int i=0;i<lane;i++)edge+=bands.get(i).width();
        if(mouth.side()>0)edge+=motor.width();
        double scale=mouth.host().profile().width()/profile.width();
        var inside=row.at(edge*scale);var outside=row.at((edge+mouth.side()*width)*scale);
        // Widening can close a shoulder independently of the motor lanes. Its actual
        // horizontal span, not a uniform widthScale or the cross-slope length, decides.
        return Math.hypot(outside.x()-inside.x(),outside.z()-inside.z())>=3-1e-7;
    }
    /** The painted outer edge of the local carriageway, including its narrow paved verge.
     * A 0.5 m ordinary verge paints at its outside; a wide shoulder paints at the motor boundary. */
    public static double motorPaintEdge(CrossSection profile,int side){
        var bands=profile.bands();int lane=outsideMotor(profile,side);
        if(lane<0)return side*(profile.width()/2-.2);
        double edge=-profile.width()/2;for(int i=0;i<lane;i++)edge+=bands.get(i).width();
        var motor=bands.get(lane);if(side>0)edge+=motor.width();
        int next=lane+side;
        if(next<0||next>=bands.size())return edge-side*Math.min(.2,motor.width()/2);
        var outside=bands.get(next);
        if(outside.kind()!=CrossSection.Kind.SHOULDER)return edge-side*.12;
        if(outside.width()<=.55&&Math.abs(outside.height()-motor.height())<1e-7)
            return edge+side*Math.max(0,outside.width()-.2);
        return edge;
    }
    private static int outsideMotor(CrossSection profile,int side){
        var bands=profile.bands();
        for(int i=side<0?0:bands.size()-1;i>=0&&i<bands.size();i-=side)
            if(bands.get(i).kind()==CrossSection.Kind.MOTOR||bands.get(i).kind()==CrossSection.Kind.BUS)return i;
        return -1;
    }
    private RampMouths(){}
}
