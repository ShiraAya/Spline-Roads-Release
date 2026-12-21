package com.sora.splineroads.graph;

import java.util.*;

/** Junction markings use the approach's distance and lateral coordinates, including its slope. */
public final class JunctionMarkings {
    public enum Kind { STOP, CROSSWALK, ARROW, TACTILE, TACTILE_RIDGE, WALK, CURB, DIVIDER, GREEN_DIVIDER, WALK_WALL }
    public record Patch(Kind kind,Point3 a,Point3 b,Point3 c,Point3 d,String material){
        public Patch(Kind kind,Point3 a,Point3 b,Point3 c,Point3 d){this(kind,a,b,c,d,"minecraft:smooth_stone");}
    }
    private record LaneFrame(RoadJunctions.Arm arm,double center,double offset,double lift,double scale){
        Point3 at(double side,double forward){
            double direction=arm.starts()?-1:1;
            var station=arm.portal(center-forward*scale);
            return RoadFixtures.offset(station.at(offset+direction*side*scale),0,lift,0);
        }
        void quad(List<Patch> list,Kind kind,double l,double r,double from,double to){
            list.add(new Patch(kind,at(l,from),at(r,from),at(r,to),at(l,to)));
        }
        void stripe(List<Patch> list,double x,double y,double xx,double yy,double width){
            double dx=xx-x,dy=yy-y,len=Math.hypot(dx,dy);
            if(len<1e-7)return;
            double rx=dy*width/(2*len),ry=-dx*width/(2*len);
            list.add(new Patch(Kind.ARROW,at(x+rx,y+ry),at(xx+rx,yy+ry),at(xx-rx,yy-ry),at(x-rx,y-ry)));
        }
        void tip(List<Patch> list,double x,double y,double dx,double dy,double length,double half){
            var tip=at(x,y);list.add(new Patch(Kind.ARROW,tip,at(x-dx*length-dy*half,y-dy*length+dx*half),
                at(x-dx*length+dy*half,y-dy*length-dx*half),tip));
        }
    }
    public static double stopDistance(RoadGraph.Segment road,boolean starts,double cut){
        var node=starts?road.start():road.end();
        var mount=node.signals().mounts().get(starts?road.edge().startPort():road.edge().endPort());
        if(mount!=null)cut=Math.max(cut,mount.meters()-.3);
        return cut+(TrafficSignals.slowPath(road.edge().profile())&&(mount==null||mount.crossing())?5.725:.225);
    }
    public static double crossingEnd(RoadGraph.Segment road,boolean starts,double cut){
        var node=starts?road.start():road.end();
        var mount=node.signals().mounts().get(starts?road.edge().startPort():road.edge().endPort());
        if(!TrafficSignals.slowPath(road.edge().profile())||mount!=null&&!mount.crossing())return cut;
        return Math.max(cut,mount==null?cut:mount.meters()-.3)+5.5;
    }
    public static double passageStart(double cut,double crossingEnd){
        double stripeStart=crossingEnd-4;
        // Drop the usual short nose, but keep the median between the hub and a relocated crossing.
        return stripeStart-cut<=1.5+1e-5?cut:stripeStart;
    }
    static boolean divider(List<CrossSection.Band> bands,int index){
        var kind=bands.get(index).kind();
        if(kind!=CrossSection.Kind.PLANTING&&kind!=CrossSection.Kind.MEDIAN&&kind!=CrossSection.Kind.BARRIER&&kind!=CrossSection.Kind.NOISE_WALL)return false;
        return bands.subList(0,index).stream().anyMatch(JunctionMarkings::trafficBand)
            &&bands.subList(index+1,bands.size()).stream().anyMatch(JunctionMarkings::trafficBand);
    }
    private static boolean trafficBand(CrossSection.Band b){
        return b.kind()==CrossSection.Kind.MOTOR||b.kind()==CrossSection.Kind.BUS||b.kind()==CrossSection.Kind.CYCLE;
    }
    static List<Patch> plan(List<RoadJunctions.Arm> arms,Map<UUID,Double> cuts,List<RoadJunctions.Turn> turns){
        return plan(arms,cuts,turns,List.of());
    }
    static List<Patch> plan(List<RoadJunctions.Arm> arms,Map<UUID,Double> cuts,List<RoadJunctions.Turn> turns,List<RoadEnvelope.Deck> floor){
        return plan(arms,cuts,turns,floor,Set.of());
    }
    static List<Patch> plan(List<RoadJunctions.Arm> arms,Map<UUID,Double> cuts,List<RoadJunctions.Turn> turns,List<RoadEnvelope.Deck> floor,Set<UUID> ringCorners){
        var result=new ArrayList<Patch>();
        var crossings=throughWalks(arms);
        var firstArm=arms.get(0);
        var junction=firstArm.starts()?firstArm.segment().start():firstArm.segment().end();
        var sides=RoadJunctions.sideBranches(junction,arms);
        boolean estate=RoadJunctions.estateBranches(arms,sides);
        var branch=sides.size()==1?sides.get(0):null;
        for(var arm:arms){
            var bands=arm.segment().edge().profile().bands();var port=TrafficSignals.port(arm);
            double width=arm.segment().edge().profile().width(),left=-width/2,cut=cuts.get(arm.segment().edge().id());
            var node=arm.starts()?arm.segment().start():arm.segment().end();var mount=node.signals().mounts().get(port);
            if(mount!=null)cut=Math.max(cut,mount.meters()-.3);
            boolean mainArm=!sides.isEmpty()&&!sides.contains(arm);
            if(estate&&mainArm){
                // Through traffic does not stop at a driveway. Restore the
                // surface below the retained central barrier as well.
                dividerSurface(result,arm,cut,floor);
                continue;
            }
            boolean walk=!mainArm&&TrafficSignals.slowPath(arm.segment().edge().profile())&&(mount==null||mount.crossing());
            double stop=mainArm?cut+.225:stopDistance(arm.segment(),arm.starts(),cut),available=arm.ribbon().length();
            var incoming=arm.starts()?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
            // A zebra uses a common 1.4 m pitch across the whole carriageway, also on split-height bands.
            var centerLines=RoadPaint.lines(arm.segment().edge().profile()).stream().filter(line->line.name().equals("中央标线")).toList();
            double stripeStart=left;
            for(var b:bands){
                if(b.kind()==CrossSection.Kind.MOTOR||b.kind()==CrossSection.Kind.BUS||b.kind()==CrossSection.Kind.CYCLE)break;
                stripeStart+=b.width();
            }
            for(var band:bands){
                double right=left+band.width(),mid=(left+right)/2;
                if(!RoadJunctions.onBranchSide(arm,mid,branch)){left=right;continue;}
                boolean motor=band.kind()==CrossSection.Kind.MOTOR||band.kind()==CrossSection.Kind.BUS;
                var frame=new LaneFrame(arm,stop,mid,band.height(),1);double sign=arm.starts()?-1:1;
                if(walk&&band.tactile()&&cut+5.5<=available&&Math.abs(mid)>1e-6){
                    double towardMotor=-Math.signum(mid);
                    double trunk=mid-towardMotor*(band.width()/2-.8),terminal=mid+towardMotor*(band.width()/2-.3);
                    var landing=new LaneFrame(arm,cut+3.5,0,Math.min(0,band.height()),1);
                    landing.quad(result,Kind.TACTILE,Math.min(trunk,terminal)*sign,Math.max(trunk,terminal)*sign,-.3,.3);
                    for(double ridge:new double[]{-.18,0,.18})
                        landing.quad(result,Kind.TACTILE_RIDGE,trunk*sign,terminal*sign,ridge-.03,ridge+.03);
                    landing.quad(result,Kind.TACTILE,(terminal-.3)*sign,(terminal+.3)*sign,-.3,.3);
                    for(double x:new double[]{-.18,0,.18})for(double y:new double[]{-.18,0,.18})
                        landing.quad(result,Kind.TACTILE_RIDGE,(terminal+x-.045)*sign,(terminal+x+.045)*sign,y-.045,y+.045);
                }
                boolean divider=divider(bands,bands.indexOf(band));
                if(walk&&(trafficBand(band)||divider)&&cut+5.5<=available){
                    var zebra=new LaneFrame(arm,cut+3.5,0,divider?0:band.height(),1);
                    for(double x=stripeStart;x<right-1e-7;x+=1.4){
                        double min=Math.max(left,x),max=Math.min(right,x+.7);
                        if(max>min)zebra.quad(result,Kind.CROSSWALK,min*sign,max*sign,-2,2);
                    }
                }
                if(motor&&band.direction().permits(incoming)&&stop+.225<=available){
                    int index=bands.indexOf(band);
                    double l=-band.width()/2,r=band.width()/2;
                    if(index==1&&bands.get(0).kind()==CrossSection.Kind.SHOULDER&&bands.get(0).width()<=.55)l-=Math.max(0,bands.get(0).width()-.2);
                    if(index==bands.size()-2&&bands.get(index+1).kind()==CrossSection.Kind.SHOULDER&&bands.get(index+1).width()<=.55)r+=Math.max(0,bands.get(index+1).width()-.2);
                    for(var line:centerLines){
                        var style=arm.segment().edge().profile().markings().getOrDefault(line.key(),line.standard());
                        if(!style.pattern().yellow||style.pattern().strokes.size()!=2)continue;
                        double outer=.09+style.width();
                        if(Math.abs(line.x()-left)<1e-6)l+=outer;
                        if(Math.abs(line.x()-right)<1e-6)r-=outer;
                    }
                    if(r>l)frame.quad(result,Kind.STOP,l*sign,r*sign,-.225,.225);
                    var moves=new HashSet<String>();
                    for(var turn:turns)if(turn.enabled()&&turn.key().from().equals(port)&&turn.key().lane().equals(band.id()))moves.add(turn.movement());
                    double scale=Math.min(1,(band.width()-.5)/3.8);
                    if(scale>0){
                        double at=Math.min(stop+7,available-2.1*scale-.35);
                        if(at-2.65*scale>=stop+.225)arrow(result,new LaneFrame(arm,at,mid,band.height(),scale),moves);
                    }
                }
                left=right;
            }
        }
        for(int i=0;i<arms.size();i++){
            var first=arms.get(i);var second=arms.get((i+1)%arms.size());
            if(!ringCorners.contains(first.segment().edge().id()))pavedCorner(result,first,second,cuts,branch,crossings,floor,estate);
            var a=walkEnd(first,cuts.get(first.segment().edge().id()),1,branch);
            var b=walkEnd(second,cuts.get(second.segment().edge().id()),-1,branch);
            if(a!=null&&b!=null)tactileCorner(result,a,b);
        }
        for(var crossing:crossings.values())paintThroughWalk(result,crossing,cuts,branch,floor,estate);
        return List.copyOf(result);
    }
    /** Paint only: the existing hub triangles still carry the vehicle, and
     * retainMainRoad still owns every physical rail, post and raised median.
     * Project onto the actual triangulated road so slopes cannot bury a strip. */
    private static void dividerSurface(List<Patch> out,RoadJunctions.Arm arm,double cut,List<RoadEnvelope.Deck> floor){
        var road=arm.segment();var profile=road.edge().profile();
        var centers=RoadJunctions.centerDividers(profile);
        double left=-profile.width()/2;
        for(var band:profile.bands()){
            double lo=left,hi=left+band.width(),mid=(lo+hi)/2;
            left=hi;
            if(!divider(profile.bands(),profile.bands().indexOf(band))||centers.stream().noneMatch(c->c.contains(mid,0)))continue;
            var ribbon=road.ribbon();
            var inside=arm.starts()?ribbon.trim(0,cut):ribbon.trim(ribbon.length()-cut,ribbon.length());
            var rows=inside.stations();
            var kind=band.kind()==CrossSection.Kind.PLANTING?Kind.GREEN_DIVIDER:Kind.DIVIDER;
            var up=new Point3(0,band.height(),0);
            for(int j=1;j<rows.size();j++){
                var a=inside.band(rows.get(j-1),mid);var b=inside.band(rows.get(j),mid);
                var material=inside.surfaceMaterial(band,(a.length()+b.length())/2,mid);
                var p=a.at(lo);var q=a.at(hi);var r=b.at(hi);var s=b.at(lo);
                if(floor.isEmpty()){out.add(new Patch(kind,p.add(up),q.add(up),r.add(up),s.add(up),material));continue;}
                for(var tile:List.of(new RoadEnvelope.Deck(p,q,r,0,0),new RoadEnvelope.Deck(p,r,s,0,0)))for(var face:floor){
                    var strip=RoadEnvelope.overlap(tile,face);
                    if(!RoadEnvelope.hasArea(strip))continue;
                    var start=onDeck(strip.get(0),face).add(up);
                    for(int k=2;k<strip.size();k++){
                        var end=onDeck(strip.get(k),face).add(up);
                        out.add(new Patch(kind,start,onDeck(strip.get(k-1),face).add(up),end,end,material));
                    }
                }
            }
        }
    }
    record Paving(Point3 inner,Point3 outer,double height,String material){
        Paving(Point3 inner,Point3 outer,double height){this(inner,outer,height,"minecraft:smooth_stone");}
    }
    private static Paving paving(RoadJunctions.Arm arm,double cut,int side,RoadJunctions.Arm branch){
        var walk=paving(arm,cut,side,branch,CrossSection.Kind.WALK);
        return walk!=null?walk:paving(arm,cut,side,branch,CrossSection.Kind.CURB);
    }
    static Paving paving(RoadJunctions.Arm arm,double cut,int side,RoadJunctions.Arm branch,CrossSection.Kind kind){
        var profile=arm.segment().edge().profile();var st=arm.portal(cut);
        double x=-profile.width()/2;int facing=side*(arm.starts()?1:-1);
        for(var band:profile.bands()){
            double next=x+band.width();
            if(band.kind()==kind&&facing*(x+next)>0)
                return new Paving(st.at(facing>0?x:next),st.at(facing>0?next:x),landingHeight(arm,band,branch),band.material());
            x=next;
        }
        return null;
    }
    private static double landingHeight(RoadJunctions.Arm arm,CrossSection.Band band,RoadJunctions.Arm branch){
        if(branch!=null&&arm!=branch)return band.height();
        var road=arm.segment();var node=arm.starts()?road.start():road.end();var mount=node.signals().mounts().get(TrafficSignals.port(arm));
        return TrafficSignals.slowPath(road.edge().profile())&&(mount==null||mount.crossing())?Math.min(0,band.height()):band.height();
    }
    /** A bare side street can interrupt the continuous sidewalk of the two flanking arms. */
    public record ThroughWalk(RoadJunctions.Arm bare,RoadJunctions.Arm first,RoadJunctions.Arm second){
        public int side(UUID road){
            if(road.equals(first.segment().edge().id()))return first.starts()?1:-1;
            if(road.equals(second.segment().edge().id()))return second.starts()?-1:1;
            return 0;
        }
    }
    public static Map<UUID,ThroughWalk> throughWalks(List<RoadJunctions.Arm> approaches){
        var arms=approaches.stream().sorted(Comparator.comparingDouble(a->Math.atan2(a.z(),a.x()))).toList();
        var result=new LinkedHashMap<UUID,ThroughWalk>();
        for(int i=0;i<arms.size();i++){
            var bare=arms.get(i);var road=bare.segment();
            if(TrafficSignals.slowPath(road.edge().profile())||!road.edge().rail().sources().isEmpty())continue;
            var node=bare.starts()?road.start():road.end();var mount=node.signals().mounts().get(TrafficSignals.port(bare));
            if(mount!=null&&!mount.crossing())continue;
            var first=arms.get(Math.floorMod(i-1,arms.size()));var second=arms.get((i+1)%arms.size());
            if(first.x()*second.x()+first.z()*second.z()>-.5||paving(first,0,1,null,CrossSection.Kind.WALK)==null||paving(second,0,-1,null,CrossSection.Kind.WALK)==null)continue;
            result.put(road.edge().id(),new ThroughWalk(bare,first,second));
        }
        return result;
    }
    private static void paintThroughWalk(List<Patch> out,ThroughWalk cross,Map<UUID,Double> cuts,RoadJunctions.Arm branch,List<RoadEnvelope.Deck> floor,boolean estate){
        var f=cross.first;var s=cross.second;
        var a=terminal(paving(f,cuts.get(f.segment().edge().id()),1,branch),f,cross.bare,-1,cuts,estate).end;
        var b=terminal(paving(s,cuts.get(s.segment().edge().id()),-1,branch),s,cross.bare,1,cuts,estate).end;
        double span=a.inner.mix(a.outer,.5).distance(b.inner.mix(b.outer,.5));
        if(span<.7)return;
        int count=Math.max(1,(int)Math.floor((span+.7)/1.4));
        // Keep visible asphalt between a skew driveway's outer stripes and
        // the pavement even when the measured span just fits another stripe.
        double pitch=estate?Math.min(1.4,(span-.5)/(count-.5)):1.4;
        double margin=(span-(count*pitch-pitch/2))/2;
        for(int i=0;i<count;i++){
            double t=(margin+i*pitch)/span,u=(margin+i*pitch+pitch/2)/span;
            var p=a.inner.mix(b.inner,t);var q=a.inner.mix(b.inner,u);var r=a.outer.mix(b.outer,u);var z=a.outer.mix(b.outer,t);
            if(floor.isEmpty()){out.add(new Patch(Kind.CROSSWALK,p,q,r,z));continue;}
            for(var triangle:List.of(new RoadEnvelope.Deck(p,q,r,0,0),new RoadEnvelope.Deck(p,r,z,0,0)))for(var deck:floor){
                var strip=RoadEnvelope.overlap(triangle,deck);
                if(!RoadEnvelope.hasArea(strip))continue;
                var start=onDeck(strip.get(0),deck);
                for(int k=2;k<strip.size();k++){
                    var end=onDeck(strip.get(k),deck);
                    out.add(new Patch(Kind.CROSSWALK,start,onDeck(strip.get(k-1),deck),end,end));
                }
            }
        }
    }
    private static Point3 onDeck(Point3 p,RoadEnvelope.Deck d){return new Point3(p.x(),d.yAt(p),p.z());}
    private static Point3 onFloor(Point3 p,List<RoadEnvelope.Deck> floor){
        for(var face:floor)if(face.containsXZ(p))return onDeck(p,face);
        return p;
    }
    private static void pavedCorner(List<Patch> out,RoadJunctions.Arm a,RoadJunctions.Arm b,Map<UUID,Double> cuts,RoadJunctions.Arm branch,Map<UUID,ThroughWalk> crossings,List<RoadEnvelope.Deck> floor,boolean estate){
        var p=paving(a,cuts.get(a.segment().edge().id()),1,branch);var q=paving(b,cuts.get(b.segment().edge().id()),-1,branch);
        if(p!=null&&q!=null)pavedCorner(out,a,b,p,q);
        else if(p!=null)finishWalk(out,p,a,b,-1,cuts,crossings.containsKey(b.segment().edge().id()),floor,estate);
        else if(q!=null)finishWalk(out,q,b,a,1,cuts,crossings.containsKey(a.segment().edge().id()),floor,estate);
    }
    private record Landing(Paving start,Paving end){}
    /** The walk stops at the near edge of the bare road. A wider opposite arm may have set its cut farther back. */
    private static Landing terminal(Paving walk,RoadJunctions.Arm arm,RoadJunctions.Arm bare,int bareSide,Map<UUID,Double> cuts,boolean estate){
        double cut=cuts.get(arm.segment().edge().id());
        var edge=bare.portal(cuts.get(bare.segment().edge().id()));
        var boundary=edge.at(bareSide*(bare.starts()?1:-1)*bare.nominalHalf());
        var towardHub=arm.portal(0).center().sub(arm.portal(cut).center());
        if(estate){
            var end=driveLanding(walk,towardHub,bare,bareSide);
            if(end!=null)return end;
        }
        double nx=bareSide*(bare.starts()?1:-1)*edge.rightX(),nz=bareSide*(bare.starts()?1:-1)*edge.rightZ();
        double approach=-(towardHub.x()*nx+towardHub.z()*nz);
        var i=walk.inner;var o=walk.outer;
        if(approach>1e-6){
            double ti=Math.max(0,Math.min(1,((i.x()-boundary.x())*nx+(i.z()-boundary.z())*nz)/approach));
            double to=Math.max(0,Math.min(1,((o.x()-boundary.x())*nx+(o.z()-boundary.z())*nz)/approach));
            i=i.add(towardHub.mul(ti));o=o.add(towardHub.mul(to));
        }
        return new Landing(walk,new Paving(i,o,walk.height,walk.material));
    }
    // A shared entrance can bend sideways before it reaches the car park.
    // Intersect both sides of the pavement with the sampled driveway edge.
    // The far lip of an oblique crossing can lie past the main road's node.
    private static Landing driveLanding(Paving walk,Point3 along,RoadJunctions.Arm drive,int side){
        var across=walk.outer.sub(walk.inner);
        double det=across.x()*along.z()-across.z()*along.x();
        if(Math.abs(det)<1e-9)return null;
        double offset=side*(drive.starts()?1:-1)*drive.nominalHalf();
        var rows=drive.ribbon().stations();
        record Limit(double fraction,double reach){}
        var limits=new ArrayList<Limit>();
        double from=0,before=0,inner=Double.NaN,outer=Double.NaN;
        for(int i=0;i<rows.size();i++){
            var p=rows.get(drive.starts()?i:rows.size()-1-i).at(offset).sub(walk.inner);
            double t=(p.x()*along.z()-p.z()*along.x())/det;
            double reach=(across.x()*p.z()-across.z()*p.x())/det;
            if(i>0&&t>from+1e-9){
                if(from<=1e-7&&t>=0)inner=before+(reach-before)*(-from)/(t-from);
                if(from<=1&&t>=1-1e-7){
                    outer=before+(reach-before)*(1-from)/(t-from);
                    break;
                }
            }
            if(t>0&&t<1)limits.add(new Limit(t,reach));
            from=t;before=reach;
        }
        if(!Double.isFinite(inner)||!Double.isFinite(outer))return null;
        // A chord across a concave edge could still cover a lane. Pull it
        // back by the largest intrusion at an intermediate ribbon vertex.
        double back=0;
        for(var limit:limits)back=Math.max(back,inner+(outer-inner)*limit.fraction-limit.reach);
        inner-=back;outer-=back;
        if(inner<=0&&outer<=0)return new Landing(walk,walk);
        // At the acute corner one rail can already touch the approach's
        // trimmed edge. Clip the remaining triangle at that edge.
        var a=inner>=0?walk.inner.add(along.mul(inner)):walk.inner.mix(walk.outer,inner/(inner-outer));
        var b=outer>=0?walk.outer.add(along.mul(outer)):walk.inner.mix(walk.outer,inner/(inner-outer));
        var start=new Paving(inner<0?a:walk.inner,outer<0?b:walk.outer,walk.height,walk.material);
        return new Landing(start,new Paving(a,b,walk.height,walk.material));
    }
    // The trimmed ribbon has no outer wall past the portal. Follow only the
    // exposed longitudinal edge of the new pavement, never cap the crossing.
    static void walkWall(List<Patch> out,Point3 far,double h,Point3 near,double height){
        if(Math.hypot(far.x()-near.x(),far.z()-near.z())<=1e-7)return;
        double a=RoadEnvelope.bandBottom(CrossSection.Kind.WALK,h);
        double b=RoadEnvelope.bandBottom(CrossSection.Kind.WALK,height);
        out.add(new Patch(Kind.WALK_WALL,RoadFixtures.offset(far,0,a,0),RoadFixtures.offset(near,0,b,0),
                RoadFixtures.offset(near,0,height,0),RoadFixtures.offset(far,0,h,0)));
    }
    private static void finishWalk(List<Patch> out,Paving walk,RoadJunctions.Arm arm,RoadJunctions.Arm bare,int bareSide,Map<UUID,Double> cuts,boolean crossing,List<RoadEnvelope.Deck> floor,boolean estate){
        var landing=terminal(walk,arm,bare,bareSide,cuts,estate);
        walk=landing.start;var end=landing.end;
        var i=crossing?onFloor(end.inner,floor):end.inner;var o=crossing?onFloor(end.outer,floor):end.outer;
        double height=crossing?0:walk.height;
        var rise=new Point3(0,height,0);
        if(i.distance(walk.inner)>1e-6||o.distance(walk.outer)>1e-6){
            out.add(new Patch(Kind.WALK,walk.inner.add(rise),i.add(rise),o.add(rise),walk.outer.add(rise),walk.material));
            if(height>1e-6)out.add(new Patch(Kind.CURB,walk.inner,i,i.add(rise),walk.inner.add(rise)));
            if(bareSide<0)walkWall(out,o,height,walk.outer,height);
            else walkWall(out,walk.outer,height,o,height);
        }
        if(height>1e-6)out.add(new Patch(Kind.CURB,i,o,o.add(rise),i.add(rise)));
    }
    static void pavedCorner(List<Patch> out,RoadJunctions.Arm a,RoadJunctions.Arm b,Paving p,Paving q){
        // The two inner kerbs turn through the junction. The outside boundary follows the pavement portals.
        double det=a.x()*b.z()-a.z()*b.x();
        Point3 innerControl=intersection(p.inner,q.inner,a,b,det),outerControl=intersection(p.outer,q.outer,a,b,det);
        var inner=p.inner;var outer=p.outer;double height=p.height;
        for(int i=1;i<=12;i++){
            double t=i/12d;
            var next=p.inner.mix(innerControl,t).mix(innerControl.mix(q.inner,t),t);
            var far=p.outer.mix(outerControl,t).mix(outerControl.mix(q.outer,t),t);
            double h=p.height+(q.height-p.height)*t;
            var u=RoadFixtures.offset(inner,0,height,0);var v=RoadFixtures.offset(next,0,h,0);
            out.add(new Patch(Kind.WALK,u,v,RoadFixtures.offset(far,0,h,0),RoadFixtures.offset(outer,0,height,0),t<.5?p.material:q.material));
            if(height>1e-6||h>1e-6)out.add(new Patch(Kind.CURB,inner,next,v,u));
            walkWall(out,far,h,outer,height);
            inner=next;outer=far;height=h;
        }
    }
    private static Point3 intersection(Point3 p,Point3 q,RoadJunctions.Arm a,RoadJunctions.Arm b,double det){
        if(det<1e-5)return p.mix(q,.5);
        double t=((q.x()-p.x())*b.z()-(q.z()-p.z())*b.x())/det;
        if(t>0||-t>p.distance(q)*2)return p.mix(q,.5);
        return new Point3(p.x()+a.x()*t,(p.y()+q.y())*.5,p.z()+a.z()*t);
    }
    record WalkEnd(Point3 point,double x,double z){}
    private static WalkEnd walkEnd(RoadJunctions.Arm arm,double cut,int side,RoadJunctions.Arm branch){
        var profile=arm.segment().edge().profile();var portal=arm.portal(cut);
        int orientation=arm.starts()?1:-1;double left=-profile.width()/2,outer=0;
        WalkEnd result=null;
        for(var band:profile.bands()){
            double center=left+band.width()/2;left+=band.width();
            double distance=center*side*orientation;
            if(band.kind()!=CrossSection.Kind.WALK||distance<=outer)continue;
            outer=distance;result=null;
            if(band.tactile()){
                double offset=center+Math.signum(center)*(band.width()/2-.8);
                var at=RoadFixtures.offset(portal.at(offset),0,landingHeight(arm,band,branch),0);
                result=new WalkEnd(at,orientation*portal.rightZ(),-orientation*portal.rightX());
            }
        }
        return result;
    }
    static void tactileCorner(List<Patch> out,WalkEnd from,WalkEnd to){
        var a=from.point();var b=to.point();double dx=b.x()-a.x(),dz=b.z()-a.z(),length=Math.hypot(dx,dz);
        if(length<1e-4)return;
        double h=Math.min(length*.42,Math.max(0,-dx*from.x()-dz*from.z()));
        double k=Math.min(length*.42,Math.max(0,dx*to.x()+dz*to.z()));
        var curve=new RoadCurve(a,RoadFixtures.offset(a,-h*from.x(),(b.y()-a.y())*h/length,-h*from.z()),
            RoadFixtures.offset(b,-k*to.x(),(a.y()-b.y())*k/length,-k*to.z()),b);
        var samples=curve.parameterSamples(.01);
        RoadRibbon.Station previous=null;
        for(var sample:samples){
            var direction=curve.tangent(sample.t());double norm=Math.hypot(direction.x(),direction.z());
            double nx=-dz/length,nz=dx/length;
            if(norm>1e-7){nx=-direction.z()/norm;nz=direction.x()/norm;}
            if(sample.t()==0){nx=from.z();nz=-from.x();}
            if(sample.t()==1){nx=-to.z();nz=to.x();}
            var current=new RoadRibbon.Station(sample.at(),nx,nz,0);
            if(previous!=null){
                cornerStrip(out,Kind.TACTILE,previous,current,0,.6);
                for(double ridge:new double[]{-.18,0,.18})cornerStrip(out,Kind.TACTILE_RIDGE,previous,current,ridge,.06);
            }
            previous=current;
        }
    }
    private static void cornerStrip(List<Patch> out,Kind kind,RoadRibbon.Station a,RoadRibbon.Station b,double center,double width){
        double l=center-width/2,r=center+width/2;
        out.add(new Patch(kind,a.at(l),a.at(r),b.at(r),b.at(l)));
    }
    public static List<Patch> railApproachArrows(RoadGraph.Segment road,RoadRibbon full,RoadRibbon clipped){
        return railApproachArrows(road,clipped,RailCrossings.Approaches.local(road,clipped));
    }
    public static List<Patch> railApproachArrows(RoadGraph.Segment road,RoadRibbon local,RailCrossings.Approaches approaches){
        if(approaches.windows().isEmpty())return List.of();
        var route=approaches.path();
        double first=route.stations().get(0).length(),last=route.length();
        double localFrom=local.stations().get(0).length(),localTo=local.length();
        var result=new ArrayList<Patch>();
        for(boolean forward:new boolean[]{true,false}){
            var arm=new RoadJunctions.Arm(road,route,!forward,0,0);
            for(var crossing:approaches.windows()){
                double stop=forward?crossing.from()-1.5:crossing.to()+1.5;
                double limit=forward?first:last;
                for(var other:approaches.windows()){
                    if(forward&&other.to()<=stop)limit=Math.max(limit,other.to()+1.7);
                    if(!forward&&other.from()>=stop)limit=Math.min(limit,other.from()-1.7);
                }
                for(var lane:LaneTapers.lanes(road.edge().profile())){
                    if(!lane.flow().permits(forward?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE))continue;
                    double scale=Math.min(1,(lane.width()-.5)/3.8);
                    double clear=(forward?stop-limit:limit-stop)-2.1*scale-.35;
                    double distance=Math.min(7,clear);
                    if(scale<=0||distance<2.65*scale+.225)continue;
                    double station=forward?stop-distance:stop+distance;
                    // The center owns the whole arrow. A cut through the stem cannot duplicate or truncate it.
                    if(station<localFrom-1e-7||station>=localTo-1e-7)continue;
                    arrow(result,new LaneFrame(arm,forward?last-station:station,lane.center(),lane.height(),scale),Set.of("直行"));
                }
            }
        }
        return result;
    }
    private static void arrow(List<Patch> out,LaneFrame f,Set<String> moves){
        if(moves.isEmpty()){f.stripe(out,0,-1,0,1,.16);f.stripe(out,-.65,0,.65,0,.2);return;}
        // The stem ends on the very same two vertices that start the turn ribbon.
        final double fork=-.25;
        f.stripe(out,0,-2.1,0,fork,.22);
        if(moves.contains("直行")){f.stripe(out,0,fork,0,1.85,.22);f.tip(out,0,2.65,0,1,.95,.40);}
        for(int side:new int[]{-1,1})if(moves.contains(side<0?"左转":"右转")){
            Point3 previousLeft=null,previousRight=null;
            for(int i=0;i<=16;i++){
                double t=i/16.,x=side*.75*t*t,y=fork+1.15*t*(2-t);
                double dx=1.5*side*t,dy=2.3*(1-t),normal=.11/Math.hypot(dx,dy);
                var left=f.at(x+dy*normal,y-dx*normal);var right=f.at(x-dy*normal,y+dx*normal);
                if(previousLeft!=null)out.add(new Patch(Kind.ARROW,previousLeft,left,right,previousRight));
                previousLeft=left;previousRight=right;
            }
            f.stripe(out,side*.75,.9,side*1.15,.9,.22);f.tip(out,side*1.55,.9,side,0,.65,.32);
        }
        if(moves.contains("掉头")){
            double radius=.55,base=.65;
            if(!moves.contains("直行"))f.stripe(out,0,fork,0,base,.22);
            Point3 outer=f.at(.11,base),inner=f.at(-.11,base);
            for(int i=1;i<=20;i++){
                double angle=Math.PI*i/20;
                var nextOuter=f.at(-radius+(radius+.11)*Math.cos(angle),base+(radius+.11)*Math.sin(angle));
                var nextInner=f.at(-radius+(radius-.11)*Math.cos(angle),base+(radius-.11)*Math.sin(angle));
                out.add(new Patch(Kind.ARROW,outer,nextOuter,nextInner,inner));
                outer=nextOuter;inner=nextInner;
            }
            f.stripe(out,-2*radius,base,-2*radius,-.1,.22);
            f.tip(out,-2*radius,-.68,0,-1,.7,.34);
        }
    }
    private JunctionMarkings(){}
}
