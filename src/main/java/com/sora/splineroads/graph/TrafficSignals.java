package com.sora.splineroads.graph;

import java.util.*;
import java.util.function.Function;

/** Mounts are tied to the stable approach ports. Clients evaluate the same clock from world time. */
public record TrafficSignals(boolean enabled, int green, int yellow, int allRed, int offset, Map<UUID, Mount> mounts) {
    public static final TrafficSignals NONE = new TrafficSignals(false, 20, 3, 1, 0, Map.of());
    // Offsets follow the approach tangent when a saved junction is moved or rotated.
    public record Pedestal(Point3 foot,Point3 front,boolean shared,UUID mastPort){
        public Pedestal(Point3 foot,Point3 front,boolean shared){this(foot,front,shared,null);}
    }
    public record Installation(Point3 head,Point3 foot,List<Pedestal> pedestrians){
        public Installation(Point3 head,Point3 foot){this(head,foot,List.of());}
        public Installation{pedestrians=List.copyOf(pedestrians);}
    }
    public record Mount(int phase,double meters,boolean crossing,Set<String> leftLanes,Installation installation) {
        public Mount(int phase,double meters,boolean crossing,Set<String> leftLanes){this(phase,meters,crossing,leftLanes,null);}
        public Mount(int phase,double meters){this(phase,meters,true,Set.of());}
        public Mount {
            leftLanes=Set.copyOf(leftLanes);
            if (phase < 0 || phase > 7 || !Double.isFinite(meters) || meters <= 0)
                throw new IllegalArgumentException("路口相位或灯杆里程无效");
        }
    }
    public TrafficSignals {
        mounts = Map.copyOf(mounts);
        if (green < 5 || green > 120 || yellow < 0 || yellow > 10 || allRed < 0 || allRed > 10 ||
                offset < -86400 || offset > 86400 || mounts.size() > 32)
            throw new IllegalArgumentException("绿灯 5–120 秒，黄灯和全红 0–10 秒，时差最多一天");
    }
    public static List<RoadJunctions.Arm> approaches(RoadJunctions.Hub hub, Function<UUID,RoadGraph.Segment> roads) {
        var incoming = new HashSet<UUID>();
        for (var turn : hub.turns()) incoming.add(turn.key().from());
        return hub.cuts().keySet().stream().map(roads).filter(Objects::nonNull).map(s -> RoadJunctions.Arm.at(s,hub.node()))
            .filter(a -> incoming.contains(port(a))).sorted(Comparator.comparingDouble(a -> Math.atan2(a.z(),a.x()))).toList();
    }
    public static UUID port(RoadJunctions.Arm arm) {
        return arm.starts() ? arm.segment().edge().startPort() : arm.segment().edge().endPort();
    }
    public int state(UUID port,long time){return lamp(port,time,false);}
    public int pedestrian(UUID controller,long time){
        var mount=mounts.get(controller);
        if(!enabled||mount==null||!mount.crossing())return 0;
        long tick=phaseTick(mount,time);
        return lamp(mount,tick,false)==0&&lamp(mount,tick,true)==0?1:0;
    }
    public int lamp(UUID port,long time,boolean left) {
        var mount = mounts.get(port);
        if (!enabled || mount == null || left&&mount.leftLanes().isEmpty()) return 0;
        return lamp(mount,phaseTick(mount,time),left);
    }
    /** Mount validates phases as 0..7; this sorted set needs no tree or temporary view. */
    private long phaseTick(Mount mount,long time){
        int phases=0;
        for(var value:mounts.values())phases|=1<<value.phase();
        long slot = (green + yellow + allRed) * 20L;
        long period = Integer.bitCount(phases) * slot;
        long at = Math.floorMod(Math.floorMod(time,period) + offset * 20L,period);
        int index=Integer.bitCount(phases&((1<<mount.phase())-1));
        return at/slot==index?at%slot:-1;
    }
    private int lamp(Mount mount,long tick,boolean left){
        if(tick<0||left&&mount.leftLanes().isEmpty())return 0;
        if(!mount.leftLanes().isEmpty()){
            if(!left)return tick<green*10L?1:0;
            if(tick<green*10L)return 0;
        }
        return tick < green * 20L ? 1 : tick < (green + yellow) * 20L ? 2 : 0;
    }
    public TrafficSignals remap(Map<UUID,UUID> ports) {
        var result = new HashMap<UUID,Mount>();
        mounts.forEach((id,m) -> {
            if(!ports.containsKey(id))return;
            var saved=m.installation();
            if(saved!=null){
                var walks=saved.pedestrians().stream().map(p->p.mastPort()==null?p:new Pedestal(p.foot(),p.front(),ports.containsKey(p.mastPort()),ports.get(p.mastPort()))).toList();
                saved=new Installation(saved.head(),saved.foot(),walks);
            }
            result.put(ports.get(id),new Mount(m.phase(),m.meters(),m.crossing(),m.leftLanes(),saved));
        });
        return result.isEmpty() ? NONE : new TrafficSignals(enabled,green,yellow,allRed,offset,result);
    }
    public enum HeadKind { VEHICLE, LEFT, PEDESTRIAN }
    public record Head(UUID port,TrafficSignals clock,Point3 origin,double frontX,double frontZ,RoadFixtures.Part pole,HeadKind kind,int slot) {
        public JunctionFurniture.Key key(){return new JunctionFurniture.Key(port,slot);}
    }
    private static Point3 displacement(RoadGraph.Node node,UUID port,int slot){
        return node.furniture().getOrDefault(new JunctionFurniture.Key(port,slot),JunctionFurniture.Edit.DEFAULT).offset();
    }
    public static boolean slowPath(CrossSection profile){
        return profile.bands().stream().anyMatch(b->b.kind()==CrossSection.Kind.WALK||b.kind()==CrossSection.Kind.CYCLE);
    }
    static Point3 local(Point3 point,Point3 node,double x,double z){
        var d=point.sub(node);return new Point3(d.x()*x+d.z()*z,d.y(),-d.x()*z+d.z()*x);
    }
    private static Point3 world(Point3 offset,Point3 node,double x,double z){
        return node.add(new Point3(offset.x()*x-offset.z()*z,offset.y(),offset.x()*z+offset.z()*x));
    }
    private static double incomingCenter(RoadGraph.Segment road,boolean starts){
        var profile=road.edge().profile();double x=-profile.width()/2,lo=Double.POSITIVE_INFINITY,hi=-lo;
        for(var b:profile.bands()){
            if((b.kind()==CrossSection.Kind.BUS||b.kind()==CrossSection.Kind.MOTOR)&&
                    b.direction().permits(starts?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD)){
                lo=Math.min(lo,x);hi=Math.max(hi,x+b.width());
            }
            x+=b.width();
        }
        return Double.isFinite(lo)?(lo+hi)/2*(starts?1:-1):0;
    }
    private static Point3 curbSeat(RoadRibbon.Station station,CrossSection profile,double facing){
        double edge=-profile.width()/2,best=Double.POSITIVE_INFINITY;
        CrossSection.Band seat=null;
        for(var band:profile.bands()){
            double inner=facing>0?edge:-edge-band.width();
            if(band.kind()==CrossSection.Kind.WALK&&band.width()>=.95&&inner>=0&&inner<best){best=inner;seat=band;}
            edge+=band.width();
        }
        if(seat==null)return station.at(facing*(profile.width()/2+.7));
        return RoadFixtures.offset(station.at(facing*(best+Math.min(.70,seat.width()/2))),0,seat.height(),0);
    }
    public static Mount fitMount(RoadJunctions.Arm arm,double meter,Mount requested,RoadJunctions.Hub hub,List<RoadJunctions.Arm> arms,
                                 Collection<RoadEnvelope.Deck> pavement,List<RoadEnvelope.Deck> poles,Mount fixedWalks){
        var node=hub.node().position();double fx=arm.x(),fz=arm.z(),rightX=-fz,rightZ=fx;
        var other=arms.stream().filter(a->a.x()*fx+a.z()*fz<-.85)
                .min(Comparator.comparingDouble(a->a.x()*fx+a.z()*fz)).orElse(null);
        double middle=incomingCenter(arm.segment(),arm.starts()),side=middle>0?1:-1;
        // At a T junction the far curb belongs to a side arm.
        double sideX=rightX*side,sideZ=rightZ*side;
        var curb=other!=null?other:arms.stream().filter(a->!port(a).equals(port(arm)))
                .max(Comparator.comparingDouble(a->a.x()*sideX+a.z()*sideZ)).orElseThrow();
        double station=hub.cuts().get(curb.segment().edge().id())+.65;
        var far=curb.portal(station);
        double farRoadY=far.center().y();
        double facing=other!=null?(far.rightX()*sideX+far.rightZ()*sideZ>=0?1:-1)
                :(far.rightX()*fx+far.rightZ()*fz>0?-1:1);
        var foot=curbSeat(far,curb.segment().edge().profile(),facing);
        var form=arm.segment().edge().form();
        boolean surveyed=form!=null&&form.kind()==RoadForm.Kind.CLASSIC_ARM;
        if(surveyed){
            // The nearest surveyed curb in this quadrant is the island nose when the turn is channelized.
            double best=Double.POSITIVE_INFINITY;Point3 corner=null;
            for(var face:pavement)if(face.contact()==RoadEnvelope.Contact.SIDEWALK){
                for(var v:List.of(face.a(),face.b(),face.c())){
                    var d=v.sub(node);double along=-(d.x()*fx+d.z()*fz),across=(d.x()*rightX+d.z()*rightZ)*side;
                    if(along<1||across<Math.abs(middle)+1.25||Math.abs(v.y()-farRoadY)>1.5)continue;
                    double dist=d.x()*d.x()+d.z()*d.z();if(dist>=best)continue;
                    best=dist;corner=v;
                }
            }
            if(corner!=null){
                // The two curb normals need not be orthogonal. Try both
                // sides of the bisector before looking across the turn.
                search:for(double inset:new double[]{.7,1,1.35,1.7})for(double skew:new double[]{1,.65,1.5,.4,2}){
                    var inside=RoadFixtures.offset(corner,inset*(rightX*side-skew*fx),0,inset*(rightZ*side-skew*fz));
                    double y=walkHeight(inside,farRoadY,pavement);
                    if(!Double.isFinite(y))continue;
                    var base=new Point3(inside.x(),y,inside.z());
                    var solid=pole(base,farRoadY+7.846875-y,.7).asCurbPost().collision();
                    if(solid.stream().anyMatch(p->pavement.stream().anyMatch(f->RoadEnvelope.check(p,f)!=null)||
                            poles.stream().anyMatch(f->RoadEnvelope.check(p,f)!=null)))continue;
                    foot=base;break search;
                }
            }
        }
        // A channelized corner can put the entire initial search ray inside
        // the perpendicular carriageway. Keep the original candidates first,
        // then follow the actual opposite curb away from the intersection.
        for(int row=0;row<=64;row++){
            if(row>0){
                if(station+row*.5>curb.ribbon().length())break;
                far=curb.portal(station+row*.5);
                farRoadY=far.center().y();
                foot=curbSeat(far,curb.segment().edge().profile(),facing);
            }
            double outX=far.rightX()*facing,outZ=far.rightZ()*facing;
            for(int step=0;step<=128-2*row;step++){
                var base=RoadFixtures.offset(foot,outX*step*.25,0,outZ*step*.25);
                double top=walkHeight(base,farRoadY,pavement);
                if(Double.isFinite(top))base=new Point3(base.x(),top,base.z());
                double headY=farRoadY+6.8;
                var shaft=pole(base,headY+1.046875-base.y(),.7).asCurbPost();
                var contacts=shaft.collision();
                if(contacts.stream().anyMatch(part->pavement.stream().anyMatch(d->RoadEnvelope.check(part,d)!=null)||
                        poles.stream().anyMatch(d->RoadEnvelope.check(part,d)!=null)))continue;
                // Keep the lens above the controlled lanes and put the arm across traffic at the final pole station.
                var localFoot=local(base,node,fx,fz);
                var installation=new Installation(new Point3(localFoot.x(),headY-node.y(),middle),localFoot);
                var saved=fixedWalks==null?null:fixedWalks.installation();
                if(saved!=null)installation=new Installation(installation.head(),installation.foot(),saved.pedestrians());
                poles.addAll(contacts);
                return new Mount(requested.phase(),saved==null?meter:fixedWalks.meters(),requested.crossing(),requested.leftLanes(),installation);
            }
        }
        throw new IllegalArgumentException("接入口外没有可安全安装信号灯的位置");
    }
    /** Locate a foot on the actual refuge or sidewalk of a baked turn. */
    private static double walkHeight(Point3 p,double roadY,Collection<RoadEnvelope.Deck> pavement){
        double best=Double.NEGATIVE_INFINITY;
        for(var face:pavement){
            if(face.contact()!=RoadEnvelope.Contact.SIDEWALK||!face.containsXZ(p))continue;
            double y=face.yAt(p);
            if(Math.abs(y-roadY)<2)best=Math.max(best,y);
        }
        return best;
    }
    private static List<Pedestal> surveyedWalks(RoadJunctions.Arm arm,double meter,boolean crossing,
            Collection<RoadEnvelope.Deck> pavement,List<RoadEnvelope.Deck> occupied){
        var section=arm.segment().edge().profile();
        if(!crossing||!slowPath(section))return List.of();
        var node=(arm.starts()?arm.segment().start():arm.segment().end()).position();
        var row=arm.portal(meter+.35);
        var result=new ArrayList<Pedestal>();
        for(int side:new int[]{-1,1}){
            boolean found=false;
            double motorEdge=0,edge=-section.width()/2;
            for(var b:section.bands()){
                double far=edge+b.width();
                if(b.kind()==CrossSection.Kind.MOTOR||b.kind()==CrossSection.Kind.BUS)
                    motorEdge=Math.max(motorEdge,side>0?far:-edge);
                edge=far;
            }
            // The receiving lane of a bypass starts beyond the crossing.
            // Seek the actual island edge one lane in, at the near flank
            // of that crossing. Leave non-channelized approaches unchanged.
            var form=arm.segment().edge().form();
            double start=Math.max(.65,motorEdge-5);
            if(form!=null&&form.kind()==RoadForm.Kind.CLASSIC_ARM){
                double outer=0;
                for(var lane:LaneTapers.lanes(section))
                    if(Math.abs(side*lane.center()+lane.width()/2-motorEdge)<1e-5)outer=lane.width();
                start=Math.max(.65,motorEdge-outer+.5);
            }
            for(double d=start;d<=section.width()/2+36;d+=.25){
                var candidate=row.at(side*d);double height=walkHeight(candidate,row.center().y(),pavement);
                if(!Double.isFinite(height)&&d<section.width()/2+.65)continue;
                var foot=new Point3(candidate.x(),Double.isFinite(height)?height:candidate.y(),candidate.z());
                var solid=pole(foot,3.45,.38).asCurbPost().collision();
                if(solid.stream().anyMatch(p->pavement.stream().anyMatch(f->RoadEnvelope.check(p,f)!=null)||
                        occupied.stream().anyMatch(f->RoadEnvelope.check(p,f)!=null)))continue;
                occupied.addAll(solid);
                var front=new Point3(-side*row.rightX(),0,-side*row.rightZ());
                result.add(new Pedestal(local(foot,node,arm.x(),arm.z()),local(front,new Point3(0,0,0),arm.x(),arm.z()),false));
                found=true;break;
            }
            if(!found)return null;
        }
        return result;
    }
    public static Mount fitPedestrians(RoadJunctions.Arm arm,Mount mount,Collection<RoadEnvelope.Deck> pavement,List<RoadEnvelope.Deck> occupied){
        var walks=surveyedWalks(arm,mount.meters(),mount.crossing(),pavement,occupied);
        if(walks==null)throw new IllegalArgumentException("人行横道两端没有可安全安装信号灯的位置");
        var install=mount.installation();
        return new Mount(mount.phase(),mount.meters(),mount.crossing(),mount.leftLanes(),new Installation(install.head(),install.foot(),walks));
    }
    /** Both signal types keep their own approach phase when they share a physical mast. */
    public static void sharePoles(Map<UUID,Mount> mounts,List<RoadJunctions.Arm> arms,RoadGraph.Node node,Set<UUID> fixedWalks){
        var feet=new TreeMap<UUID,Point3>();
        for(var a:arms){
            var port=port(a);var m=mounts.get(port);
            if(m!=null&&m.installation()!=null&&displacement(node,port,JunctionFurniture.VEHICLE).equals(JunctionFurniture.Edit.DEFAULT.offset()))
                feet.put(port,world(m.installation().foot(),node.position(),a.x(),a.z()));
        }
        for(var a:arms){
            var port=port(a);var m=mounts.get(port);
            if(m==null||m.installation()==null||fixedWalks.contains(port))continue;
            var saved=m.installation();var walks=new ArrayList<Pedestal>();
            for(var p:saved.pedestrians()){
                var foot=world(p.foot(),node.position(),a.x(),a.z());var front=world(p.front(),new Point3(0,0,0),a.x(),a.z());
                var row=a.portal(m.meters());double best=6;var walk=p;
                for(var e:feet.entrySet()){
                    var mast=e.getValue();var d=mast.sub(foot);double across=d.x()*front.x()+d.z()*front.z();
                    double along=d.x()*a.x()+d.z()*a.z()+.35;
                    if(Math.abs(d.y())>.3||Math.abs(across)>1.25||mast.distance(foot)>=best)continue;
                    // Allow a post on either flank but never in the crossing itself.
                    if(along>.8&&along<5.65)continue;
                    var inward=row.center().sub(mast);
                    if(inward.x()*front.x()+inward.z()*front.z()<=0)continue;
                    best=mast.distance(foot);walk=new Pedestal(local(mast,node.position(),a.x(),a.z()),p.front(),true,e.getKey());
                }
                walks.add(walk);
            }
            mounts.put(port,new Mount(m.phase(),m.meters(),m.crossing(),m.leftLanes(),new Installation(saved.head(),saved.foot(),walks)));
        }
    }
    private static RoadFixtures.Part pole(Point3 base,double height,double width){
        return new RoadFixtures.Part(base,base,width,height,0xffcad2d7,true,false);
    }
    private static List<RoadFixtures.Part> pedestrianPoles(RoadGraph.Segment road,RoadRibbon ribbon,boolean start,double meters,boolean crossing){
        var profile=road.edge().profile();
        if(!crossing||!slowPath(profile)||meters+6.7>ribbon.length())return List.of();
        var st=ribbon.station(start?meters+.55:ribbon.length()-meters-.55);
        var poles=new ArrayList<RoadFixtures.Part>();
        for(int side:new int[]{-1,1}){
            var foot=st.at(side*(profile.width()/2+.7));
            poles.add(pole(foot,3.45,.38));
        }
        return poles;
    }
    public static List<Head> heads(RoadGraph.Segment road,RoadRibbon ribbon) {
        var result = new ArrayList<Head>();
        for (boolean start : new boolean[]{true,false}) {
            var signal = (start ? road.start() : road.end()).signals();
            var port = start ? road.edge().startPort() : road.edge().endPort();
            var mount = signal.mounts().get(port);
            if (!signal.enabled() || mount == null) continue;
            
            var end=start?road.start():road.end();
            var arm=RoadJunctions.Arm.at(road,end);
            double fx=arm.x(),fz=arm.z(),middle=incomingCenter(road,start);
            var installation=mount.installation();
            // Older saves contain only the stop station. Mirror that station to the far side.
            double far=mount.meters()+(mount.crossing()&&slowPath(road.edge().profile())?5.5:0)+1;
            var headOffset=installation==null?new Point3(-far,6.8,middle):installation.head();
            var footOffset=installation==null?new Point3(-far,0,(middle>0?1:-1)*(road.edge().profile().width()/2+.7)):installation.foot();
            var shift=displacement(end,port,JunctionFurniture.VEHICLE);
            var origin=world(headOffset,end.position(),fx,fz).add(shift);var base=world(footOffset,end.position(),fx,fz).add(shift);
            var pole=pole(base,origin.y()+1.046875-base.y(),.7).asCurbPost();
            result.add(new Head(port,signal,origin,fx,fz,pole,HeadKind.VEHICLE,JunctionFurniture.VEHICLE));
            if(!mount.leftLanes().isEmpty())
                result.add(new Head(port,signal,RoadFixtures.offset(origin,-fz,0,fx),fx,fz,pole,HeadKind.LEFT,JunctionFurniture.VEHICLE));
            if(installation!=null&&!installation.pedestrians().isEmpty()){
                int slot=JunctionFurniture.WALK_FIRST;
                if(mount.crossing())for(var saved:installation.pedestrians()){
                    var delta=displacement(end,port,slot);
                    var hostShift=saved.mastPort()==null?shift:displacement(end,saved.mastPort(),JunctionFurniture.VEHICLE);
                    boolean onMast=saved.shared()&&delta.equals(JunctionFurniture.Edit.DEFAULT.offset());
                    var foot=world(saved.foot(),end.position(),fx,fz).add(onMast?hostShift:delta);var front=world(saved.front(),new Point3(0,0,0),fx,fz);
                    var post=new RoadFixtures.Part(foot,foot,.38,3.45,0xffcad2d7,!onMast,false).asCurbPost();
                    result.add(new Head(port,signal,RoadFixtures.offset(foot,front.x()*.19,2.3,front.z()*.19),front.x(),front.z(),post,HeadKind.PEDESTRIAN,slot++));
                }
                continue;
            }
            var pedestrians=pedestrianPoles(road,ribbon,start,mount.meters(),mount.crossing());
            var cross=ribbon.station(start?mount.meters()+.55:ribbon.length()-mount.meters()-.55);
            for(int i=0;i<pedestrians.size();i++){
                int side=i==0?-1:1;int slot=JunctionFurniture.WALK_FIRST+i;
                var foot=pedestrians.get(i).a().add(displacement(end,port,slot));var post=pole(foot,3.45,.38);
                result.add(new Head(port,signal,RoadFixtures.offset(foot,-side*cross.rightX()*.19,2.3,-side*cross.rightZ()*.19),-side*cross.rightX(),-side*cross.rightZ(),post,HeadKind.PEDESTRIAN,slot));
            }
        }
        return result.stream().map(head->{
            var node=road.edge().startPort().equals(head.port())?road.start():road.end();
            int rotation=node.furniture().getOrDefault(head.key(),JunctionFurniture.Edit.DEFAULT).rotation();
            return FacilityTransform.head(head,rotation,new Point3(0,0,0));
        }).toList();
    }
}

