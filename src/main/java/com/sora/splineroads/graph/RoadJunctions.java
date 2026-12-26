package com.sora.splineroads.graph;

import java.util.*;

/** Authored paths stay cubic. A new at-grade crossing splits both at a single shared logical node. */
public final class RoadJunctions {
    private static final double EPS=1e-7;
    public record Layout(List<RoadGraph.Segment> before,List<RoadGraph.Segment> after,List<RoadGraph.Node> junctions,RoadGraph.Node end){}
    private record Cut(double t,RoadGraph.Node node){}
    private record Hit(double proposed,double known,Point3 point){}
    private static double cross(double x,double z,double u,double v){return x*v-z*u;}
    private static double clamp(double n){return Math.max(0,Math.min(1,n));}
    private static List<Hit> intersections(RoadCurve one,RoadCurve two){
        var aa=one.parameterSamples(.0125);var bb=two.parameterSamples(.0125);var hits=new ArrayList<Hit>();
        for(int i=1;i<aa.size();i++)for(int j=1;j<bb.size();j++){
            var l=aa.get(i-1);var r=aa.get(i);var m=bb.get(j-1);var n=bb.get(j);
            var p=l.at();var q=m.at();double ax=r.at().x()-p.x(),az=r.at().z()-p.z(),bx=n.at().x()-q.x(),bz=n.at().z()-q.z();
            double det=cross(ax,az,bx,bz);if(Math.abs(det)<EPS)continue;
            double dx=q.x()-p.x(),dz=q.z()-p.z();
            double u=cross(dx,dz,bx,bz)/det,v=cross(dx,dz,ax,az)/det;
            if(u< -EPS||u>1+EPS||v< -EPS||v>1+EPS)continue;
            double s=l.t()+clamp(u)*(r.t()-l.t()),t=m.t()+clamp(v)*(n.t()-m.t());
            for(int k=0;k<10;k++){
                var a=one.at(s);var b=two.at(t);double ex=b.x()-a.x(),ez=b.z()-a.z();
                if(Math.hypot(ex,ez)<EPS)break;
                var da=one.tangent(s);var db=two.tangent(t);double d=cross(da.x(),da.z(),db.x(),db.z());
                if(Math.abs(d)<EPS)break;
                s=clamp(s+cross(ex,ez,db.x(),db.z())/d);t=clamp(t+cross(ex,ez,da.x(),da.z())/d);
            }
            var pos=one.at(s);if(pos.distance(two.at(t))>1e-5)continue;
            boolean repeat=false;for(var h:hits)if(Math.abs(h.proposed-s)<EPS&&Math.abs(h.known-t)<EPS)repeat=true;
            if(!repeat)hits.add(new Hit(s,t,pos));
        }
        for(int end=0;end<=1;end++){
            endpointHit(one,two,bb,end,false,hits);
            endpointHit(two,one,aa,end,true,hits);
        }
        return hits;
    }
    private static void endpointHit(RoadCurve branch,RoadCurve host,List<RoadCurve.Sample> samples,int end,boolean reverse,List<Hit> hits){
        for(var old:hits)if(Math.abs((reverse?old.known:old.proposed)-end)<EPS)return;
        var point=end==0?branch.start():branch.end();
        double t=JunctionContacts.endpointParameter(point,host,samples);
        if(!Double.isFinite(t))return;
        var a=branch.tangent(end);var b=host.tangent(t);
        if(Math.abs(cross(a.x(),a.z(),b.x(),b.z()))<EPS)return;
        hits.add(reverse?new Hit(t,end,point):new Hit(end,t,point));
    }
    private static RoadGraph.Node endpoint(RoadGraph.Segment seg,double t){return t<EPS?seg.start():t>1-EPS?seg.end():null;}
    public static List<RoadGraph.Segment> continueMarkings(List<RoadGraph.Segment> route,Collection<RoadGraph.Segment> near){
        if(route.isEmpty()||near.isEmpty())return route;
        for(boolean atStart:new boolean[]{true,false}){
            var leg=atStart?route.get(0):route.get(route.size()-1);
            if(leg.edge().toll()!=null||leg.edge().profile().roadClass().connector()||!leg.edge().rail().sources().isEmpty())return route;
            var endpoint=atStart?leg.start():leg.end();var p=endpoint.position();
            var linked=near.stream().filter(s->s.start().position().distance(p)<1e-6||s.end().position().distance(p)<1e-6).toList();
            if(linked.size()!=1)continue;
            var old=linked.get(0);if(old.edge().toll()!=null||!old.edge().rail().sources().isEmpty())continue;
            boolean oldStart=old.start().position().distance(p)<1e-6;
            double phase=old.edge().paintPhase()+(oldStart?0:old.ribbon().length());
            if(oldStart==atStart)phase=3-phase;
            double shift=phase-leg.edge().paintPhase()-(atStart?0:leg.ribbon().length());
            if(Math.abs(shift)<1e-8)return route;
            return route.stream().map(s->new RoadGraph.Segment(s.start(),s.end(),s.edge().withPaintPhase(s.edge().paintPhase()+shift))).toList();
        }
        return route;
    }
    public static Layout connect(RoadGraph.Segment proposal,Collection<RoadGraph.Segment> nearby){
        return connect(proposal,nearby,true,true);
    }
    public static Layout connect(RoadGraph.Segment proposal,Collection<RoadGraph.Segment> nearby,boolean startContact,boolean endContact){
        return connect(proposal,nearby,startContact,endContact,null,null);
    }
    public static Layout connect(RoadGraph.Segment proposal,Collection<RoadGraph.Segment> nearby,boolean startContact,boolean endContact,LaneJunctions.Choice from,LaneJunctions.Choice to){
        return connect(proposal,nearby,startContact,endContact,from,to,false);
    }
    public static Layout connect(RoadGraph.Segment proposal,Collection<RoadGraph.Segment> nearby,boolean startContact,boolean endContact,LaneJunctions.Choice from,LaneJunctions.Choice to,boolean singleSide){
        return connect(proposal,nearby,startContact,endContact,from,to,singleSide,RampOptions.DEFAULT);
    }
    public static Layout connect(RoadGraph.Segment proposal,Collection<RoadGraph.Segment> nearby,boolean startContact,boolean endContact,LaneJunctions.Choice from,LaneJunctions.Choice to,boolean singleSide,RampOptions options){
        return connect(proposal,nearby,startContact,endContact,from,to,singleSide,options,List.of(proposal));
    }
    /** Classify an authored grade connection before it is cut into work pieces.
     * A nearly level endpoint piece still belongs to the same saved connection,
     * and every middle piece needs the same road frame and mouth clipping. */
    public static List<RoadGraph.Segment> gradeLaneRoute(List<RoadGraph.Segment> route,
            Collection<RoadGraph.Segment> nearby,LaneJunctions.Choice from,LaneJunctions.Choice to){
        if(route.isEmpty())return route;
        var first=route.get(0);var last=route.get(route.size()-1);
        boolean grade=Math.abs(first.start().position().y()-last.end().position().y())>=.5;
        if(!grade)return route;
        var roads=List.copyOf(nearby);
        if(gradeContact(first,true,roads,from,true)==null&&gradeContact(last,false,roads,to,true)==null)return route;
        return route.stream().map(s->s.edge().profile().roadClass()==CrossSection.RoadClass.ORDINARY
                &&s.edge().form()==null&&s.edge().toll()==null&&s.edge().interchange()==null&&DrawnAccess.singleLane(s.edge().profile())
                ?new RoadGraph.Segment(s.start(),s.end(),s.edge().withRampOptions(RampOptions.DEFAULT)):s).toList();
    }
    public static Layout connect(RoadGraph.Segment proposal,Collection<RoadGraph.Segment> nearby,boolean startContact,boolean endContact,LaneJunctions.Choice from,LaneJunctions.Choice to,boolean singleSide,RampOptions options,Collection<RoadGraph.Segment> rampRoute){
        if(!proposal.edge().rail().sources().isEmpty())return new Layout(List.of(),List.of(proposal),List.of(),proposal.end());
        var own=new ArrayList<Cut>();var cuts=new LinkedHashMap<RoadGraph.Segment,List<Cut>>();
        var hubs=new ArrayList<RoadGraph.Node>();
        var sorted=nearby.stream().sorted(Comparator.comparing(s->s.edge().id())).toList();
        boolean ramp=proposal.edge().profile().roadClass()==CrossSection.RoadClass.RAMP;
        var directFrom=!ramp&&startContact?gradeContact(proposal,true,sorted,from):null;
        var directTo=!ramp&&endContact?gradeContact(proposal,false,sorted,to):null;
        if(directFrom!=null||directTo!=null)
            proposal=new RoadGraph.Segment(proposal.start(),proposal.end(),proposal.edge().withRampOptions(RampOptions.DEFAULT));
        var seams=proposal.edge().profile().roadClass()==CrossSection.RoadClass.ORDINARY&&proposal.edge().toll()==null
                ?JunctionContacts.workSeams(sorted):Set.<UUID>of();
        double halfWidth=proposal.edge().profile().width()/2;
        if(!ramp&&proposal.edge().toll()==null){
            var oldA=proposal.start();var oldB=proposal.end();
            var a=startContact&&directFrom==null?surfaceContact(oldA,proposal,sorted,from,seams,halfWidth):oldA;
            var b=endContact&&directTo==null?surfaceContact(oldB,proposal,sorted,to,seams,halfWidth):oldB;
            if(!a.equals(oldA)||!b.equals(oldB)){
                var chord=RoadCurve.line(oldA.position(),oldB.position());
                boolean straight=proposal.edge().out().distance(chord.out())<1e-6&&proposal.edge().in().distance(chord.in())<1e-6;
                var snapped=RoadCurve.line(a.position(),b.position());
                proposal=proposal.reshaped(a,b,straight?snapped.out():shiftedControl(proposal.edge().out(),oldA.position(),a.position()),
                    straight?snapped.in():shiftedControl(proposal.edge().in(),oldB.position(),b.position()));
            }
        }
        // Record all moved sections in the same reversible topology change as
        // the cuts. Never publish an intermediate, half-moved work seam.
        var originals=new HashMap<UUID,RoadGraph.Segment>();
        var adjusted=StraightJunctions.adjust(proposal,sorted,seams);
        for(int i=0;i<sorted.size();i++)if(adjusted.get(i)!=sorted.get(i)){
            originals.put(sorted.get(i).edge().id(),sorted.get(i));
            cuts.put(adjusted.get(i),new ArrayList<>());
        }
        sorted=adjusted;
        if(startContact&&endContact)proposal=continueMarkings(List.of(proposal),sorted).get(0);
        var departure=ramp&&startContact&&proposal.start().socket()==null?LaneJunctions.find(proposal.start(),sorted,from):directFrom;
        var arrival=ramp&&endContact&&proposal.end().socket()==null?LaneJunctions.find(proposal.end(),sorted,to):directTo;
        if(!ForceBuild.enabled()&&departure!=null&&arrival!=null&&departure.host().equals(arrival.host())&&
            proposal.ribbon().stations().stream().allMatch(s->{
                var host=departure.host().ribbon();var at=host.station(Gantries.project(host,s.center()));
                return at.center().distance(s.center())<=departure.host().edge().profile().width()/2+1e-7;
            })) throw new IllegalArgumentException("匝道全段与主路重叠，请将匝道拉出主路");
        var start=socket(proposal.start(),departure,cuts,sorted);
        var end=socket(proposal.end(),arrival,cuts,sorted);
        if(start!=proposal.start()||end!=proposal.end())proposal=new RoadGraph.Segment(start,end,proposal.edge());
        for(var s:sorted){
            if(s.edge().interchange()!=null||!s.edge().rail().sources().isEmpty())continue;
            for(var h:intersections(proposal.curve(),s.curve())){
                if(s.edge().toll()!=null&&h.known>EPS&&h.known<1-EPS||proposal.edge().toll()!=null&&h.proposed>EPS&&h.proposed<1-EPS){if(ForceBuild.enabled())continue;throw new IllegalArgumentException("道路与收费站相交，请连接站区端口");}
                if(h.proposed<EPS&&departure!=null&&s.equals(departure.host())||
                    h.proposed>1-EPS&&arrival!=null&&s.equals(arrival.host()))continue;
                var n=endpoint(s,h.known);
                boolean reuseSeam=false;
                if(n==null&&!seams.isEmpty()&&!(StraightJunctions.linear(proposal)&&StraightJunctions.linear(s))&&endpoint(proposal,h.proposed)==null&&proposal.start().position().distance(h.point)>halfWidth
                        &&proposal.end().position().distance(h.point)>halfWidth){
                    var seam=JunctionContacts.nearbySeam(s,h.known,h.point,halfWidth,seams);
                    if(seam!=null&&own.stream().noneMatch(c->c.node.id().equals(seam.id())&&Math.abs(c.t-h.proposed)>EPS)){
                        n=seam;reuseSeam=true;
                    }
                }
                if(n!=null&&n.oneSide()&&endpoint(proposal,h.proposed)==null){
                    // Preserve the existing socket. The new centreline may
                    // cross through it without rewriting the one-sided node.
                    if(ForceBuild.enabled())continue;
                    throw new IllegalArgumentException("单边路口仅允许从主路另一侧接入支路端点");
                }
                if(n==null)for(var prior:hubs)if(prior.position().distance(h.point)<1e-5){n=prior;break;}
                if(n==null)n=endpoint(proposal,h.proposed);
                if(n==null)n=new RoadGraph.Node(UUID.randomUUID(),h.point);
                if(!hubs.contains(n))hubs.add(n);
                own.add(new Cut(h.proposed,n));
                if(!reuseSeam&&h.known>EPS&&h.known<1-EPS)cuts.computeIfAbsent(s,k->new ArrayList<>()).add(new Cut(h.known,n));
            }
        }
        var proposed=parts(proposal,own);var after=new ArrayList<>(proposed);
        for(var entry:cuts.entrySet())after.addAll(parts(entry.getKey(),entry.getValue()));
        var before=cuts.keySet().stream().map(s->originals.getOrDefault(s.edge().id(),s)).toList();
        var layout=new Layout(before,List.copyOf(after),List.copyOf(hubs),proposed.get(proposed.size()-1).end());
        if(ramp)layout=RampSections.apply(layout,nearby,departure,arrival,options,rampRoute);
        return singleSide||hubs.stream().anyMatch(RoadGraph.Node::oneSide)
            ?singleSideContacts(layout,proposal,nearby,startContact,endContact,singleSide):layout;
    }
    /** The drawing tool's selected outer lane/edge is already a world-space
     * endpoint. Moving an ascending/descending parallel access to the host's
     * centreline creates an unseen road through its median and bridge columns.
     * A transverse ordinary street still uses the ordinary junction planner. */
    private static LaneJunctions.Target gradeContact(RoadGraph.Segment road,boolean start,
            List<RoadGraph.Segment> nearby,LaneJunctions.Choice choice){
        return gradeContact(road,start,nearby,choice,road.edge().laneConnector()
                ||Math.abs(road.start().position().y()-road.end().position().y())>=.5);
    }
    private static LaneJunctions.Target gradeContact(RoadGraph.Segment road,boolean start,
            List<RoadGraph.Segment> nearby,LaneJunctions.Choice choice,boolean grade){
        var edge=road.edge();var node=start?road.start():road.end();
        if(edge.profile().roadClass()!=CrossSection.RoadClass.ORDINARY||edge.toll()!=null||edge.form()!=null
                ||edge.interchange()!=null||node.socket()!=null||!DrawnAccess.singleLane(edge.profile())
                ||!grade)return null;
        if(choice==null)return null;
        var target=LaneJunctions.find(node,nearby,choice);if(target==null)return null;
        var branch=road.curve().tangent(start?0:1);var host=target.host().curve().tangent(target.parameter());
        double norm=Math.hypot(branch.x(),branch.z())*Math.hypot(host.x(),host.z());
        if(norm<1e-9||Math.abs(branch.x()*host.x()+branch.z()*host.z())<.94*norm)return null;
        if(!RampOptions.outer(target))throw new IllegalArgumentException("高差连接请选择最外侧机动车道或道路外缘");
        return target;
    }
    private static Layout singleSideContacts(Layout layout,RoadGraph.Segment branch,Collection<RoadGraph.Segment> nearby,boolean start,boolean end,boolean requested){
        var before=new LinkedHashMap<UUID,RoadGraph.Segment>();var after=new LinkedHashMap<UUID,RoadGraph.Segment>();
        var roads=new LinkedHashMap<UUID,RoadGraph.Segment>();
        for(var s:nearby)roads.put(s.edge().id(),s);
        for(var s:layout.before()){before.put(s.edge().id(),s);roads.remove(s.edge().id());}
        for(var s:layout.after()){after.put(s.edge().id(),s);roads.put(s.edge().id(),s);}
        var nodes=new ArrayList<RoadGraph.Node>();var last=layout.end();
        for(var n:layout.junctions()){
            boolean attach=start&&n.position().distance(branch.start().position())<1e-5||end&&n.position().distance(branch.end().position())<1e-5;
            var connected=roads.values().stream().filter(s->s.start().id().equals(n.id())||s.end().id().equals(n.id())).toList();
            if(!attach||connected.size()<3||!requested&&!n.oneSide()){nodes.add(n);continue;}
            var arms=connected.stream().map(s->Arm.at(s,n)).toList();
            var original=nearby.stream().filter(s->s.start().id().equals(n.id())||s.end().id().equals(n.id())).map(s->Arm.at(s,n)).toList();
            UUID main=n.mainPort();
            if(n.oneSide()&&original.size()==3&&arms.size()==4){
                var oldBranch=sideBranch(original);
                if(oldBranch!=null)main=original.stream().filter(a->a!=oldBranch).map(TrafficSignals::port).findFirst().orElseThrow();
            }
            var node=new RoadGraph.Node(n.id(),n.position(),n.rules(),n.socket(),n.signals(),n.curveCut(),true,main,n.furniture());
            var branches=sideBranches(node,arms);
            if(branches.stream().noneMatch(a->a.segment().edge().alignment().equals(branch.edge().alignment())))
                throw new IllegalArgumentException("单边路口须从双向主路的空闲一侧接入支路");
            for(var s:connected){
                var id=s.edge().id();if(!after.containsKey(id))before.put(id,s);
                var replacement=new RoadGraph.Segment(s.start().id().equals(n.id())?node:s.start(),s.end().id().equals(n.id())?node:s.end(),s.edge());
                roads.put(id,replacement);after.put(id,replacement);
            }
            nodes.add(node);if(last.id().equals(n.id()))last=node;
        }
        return new Layout(List.copyOf(before.values()),List.copyOf(after.values()),List.copyOf(nodes),last);
    }
    private static Point3 shiftedControl(Point3 control,Point3 old,Point3 next){
        return RoadFixtures.offset(control,next.x()-old.x(),next.y()-old.y(),next.z()-old.z());
    }
    private static RoadGraph.Node surfaceContact(RoadGraph.Node anchor,RoadGraph.Segment branch,List<RoadGraph.Segment> roads,LaneJunctions.Choice choice,Set<UUID> seams,double halfWidth){
        if(anchor.socket()!=null||anchor.curveCut())return anchor;
        var alignment=branch.edge().alignment();
        var p=anchor.position();
        for(var road:roads)for(var n:List.of(road.start(),road.end()))
            if(n.id().equals(anchor.id())||n.position().distance(p)<1e-6)return n;
        // The centre fill belongs to the junction even between the rectangular approach ribbons.
        var incident=new LinkedHashMap<RoadGraph.Node,List<RoadGraph.Segment>>();
        for(var road:roads)for(var node:List.of(road.start(),road.end())){
            if(Math.abs(node.position().y()-p.y())<.5&&node.position().distance(p)<road.edge().profile().width()*3)
                incident.computeIfAbsent(node,k->new ArrayList<>()).add(road);
        }
        var probe=p.add(new Point3(0,.24,0));var down=new Point3(0,-1,0);
        for(var group:incident.entrySet())if(group.getValue().size()>=3){
            var junction=hub(group.getKey(),group.getValue());
            if(junction!=null&&junction.deck().stream().anyMatch(f->f.ray(probe,down)<=.48))return group.getKey();
        }
        double best=Double.POSITIVE_INFINITY;RoadGraph.Node target=anchor;
        for(var host:roads){
            if(host.edge().alignment().equals(alignment)||host.edge().toll()!=null||!host.edge().rail().sources().isEmpty())continue;
            if(choice!=null&&!host.edge().id().equals(choice.road())&&!host.edge().alignment().equals(choice.alignment()))continue;
            var curve=host.curve();var ribbon=host.ribbon();var profile=host.edge().profile();
            boolean surveyed=host.edge().interchange()!=null||host.edge().form()!=null;
            // A stored MAIN/form is a surveyed path, not the proxy cubic in its
            // edge. Their sample counts and station parameters need not agree.
            var original=surveyed?ribbon:RoadRibbon.of(curve,host.start().curveCut(),host.end().curveCut());
            var samples=surveyed?ribbon.stations().stream().map(row->new RoadCurve.Sample(row.length()/ribbon.length(),row.center())).toList()
                    :curve.parameterSamples(.025);
            for(int i=1;i<samples.size();i++){
                var a=samples.get(i-1);var b=samples.get(i);
                double dx=b.at().x()-a.at().x(),dz=b.at().z()-a.at().z(),den=dx*dx+dz*dz;
                if(den<1e-12)continue;
                double u=((p.x()-a.at().x())*dx+(p.z()-a.at().z())*dz)/den;
                if(u< -EPS||u>1+EPS)continue;
                double meter=original.stations().get(i-1).length()+clamp(u)*(original.stations().get(i).length()-original.stations().get(i-1).length());
                var frame=ribbon.station(meter);double half=profile.width()/2;
                var edgeLeft=frame.at(-half).sub(frame.center());var edgeRight=frame.at(half).sub(frame.center());
                double physicalHalf=Math.max(Math.hypot(edgeLeft.x(),edgeLeft.z()),Math.hypot(edgeRight.x(),edgeRight.z()));
                double range=Math.min(best,physicalHalf+.035)+.025;
                if(Math.hypot(p.x()-a.at().x()-u*dx,p.z()-a.at().z()-u*dz)>range)continue;
                double t=surveyed?meter/ribbon.length():JunctionContacts.project(curve,p,a.t()+clamp(u)*(b.t()-a.t()),a.t(),b.t());
                var center=surveyed?frame.center():curve.at(t);double left=-half;
                double dist=Math.hypot(p.x()-center.x(),p.z()-center.z());
                if(dist>physicalHalf+.035||dist>=best)continue;
                for(var band:profile.bands()){
                    double right=left+band.width();
                    var low=frame.at(left);var high=frame.at(right);var across=high.sub(low);
                    double square=across.x()*across.x()+across.z()*across.z();
                    double lateral=square<1e-12?Double.NaN:((p.x()-low.x())*across.x()+(p.z()-low.z())*across.z())/square;
                    double margin=.035/Math.sqrt(square);
                    if(!(lateral>=-margin&&lateral<=1+margin)){left=right;continue;}
                    // A road drawn on the road datum can end inside its raised
                    // footway. The deck top and the datum are two distinct tests.
                    double above=p.y()-low.mix(high,lateral).y();
                    boolean straight=StraightJunctions.linear(host)&&StraightJunctions.linear(branch);
                    boolean onBase=band.raisedPaving()&&Math.abs(above)<1e-6&&dist<=physicalHalf+1e-6
                            &&host.edge().profile().roadClass()==CrossSection.RoadClass.ORDINARY
                            &&branch.edge().profile().roadClass()==CrossSection.RoadClass.ORDINARY;
                    if(straight&&choice==null&&dist>physicalHalf+1e-6){left=right;continue;}
                    if(Math.abs(above-band.height())<=.06||onBase){
                        var meeting=straight?StraightJunctions.terminal(host,branch,anchor,roads,seams):null;
                        if(meeting!=null){target=anchor.moved(meeting);best=dist;break;}
                        var existing=endpoint(host,t);
                        if(existing==null&&!straight)existing=JunctionContacts.nearbySeam(host,t,center,halfWidth,seams);
                        target=existing==null?anchor.moved(center):existing;best=dist;break;
                    }
                    left=right;
                }
            }
        }
        return target;
    }
    private static RoadGraph.Node socket(RoadGraph.Node branch,LaneJunctions.Target target,Map<RoadGraph.Segment,List<Cut>> cuts,List<RoadGraph.Segment> roads){
        if(target==null)return branch;
        var host=target.host();double t=target.parameter();var station=endpoint(host,t);
        if(station==null){
            var existing=cuts.computeIfAbsent(host,k->new ArrayList<>());
            for(var v:existing)if(Math.abs(v.t-t)<EPS){station=v.node;break;}
            if(station==null){station=new RoadGraph.Node(UUID.randomUUID(),host.edge().interchange()==null?host.curve().at(t):host.ribbon().station(host.ribbon().length()*t).center());existing.add(new Cut(t,station));}
        }
        var first=t<EPS?host.edge().startPort():t>1-EPS?host.edge().endPort():cutPort(host.edge().id(),station.id(),false);
        var second=t<EPS||t>1-EPS?first:cutPort(host.edge().id(),station.id(),true);
        if(first.equals(second)){
            var stationId=station.id();
            var adjacent=roads.stream().filter(s->s.start().id().equals(stationId)||s.end().id().equals(stationId)).toList();
            if(adjacent.size()==2){
                var next=adjacent.get(0).equals(host)?adjacent.get(1):adjacent.get(0);
                boolean nextStart=next.start().id().equals(stationId);
                boolean reversed=(t<EPS)==nextStart;
                int side=reversed?-target.side():target.side();
                try{
                    var pick=side==0?null:new LaneJunctions.Choice(next.edge().id(),"",side,0);
                    var match=LaneJunctions.find(branch,List.of(next),pick);
                    if(match!=null&&(match.lane().flow()==target.lane().flow())!=reversed &&
                        (nextStart?match.parameter()<EPS:match.parameter()>1-EPS))
                        second=nextStart?next.edge().startPort():next.edge().endPort();
                }catch(IllegalArgumentException ignored){/* The chosen edge can end at this profile transition. */}
            }
        }
        return new RoadGraph.Node(branch.id(),branch.position(),branch.rules(),new RoadGraph.LaneSocket(station.id(),target.lane().id(),first,second,target.side(),null,SlowCrossings.requires(host.edge().profile(),target.lane())),branch.signals(),branch.curveCut(),branch.oneSide(),branch.mainPort(),branch.furniture());
    }
    public static UUID cutPort(UUID road,UUID node,boolean starts){
        return UUID.nameUUIDFromBytes((road+"/"+node+(starts?"/start":"/end")).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    public static List<RoadGraph.Segment> workSections(RoadGraph.Segment source,double maximum){
        return workSections(source,maximum,false);
    }
    public static List<RoadGraph.Segment> workSections(RoadGraph.Segment source,double maximum,boolean balance){
        return workSections(source,maximum,balance,List.of());
    }
    private record Mouth(double from,double to){}
    private static List<Mouth> protectedMouths(RoadGraph.Segment road,Collection<RoadGraph.Segment> nearby){
        var spans=new ArrayList<Mouth>();var ribbon=road.ribbon();
        // Include a pre-existing dead end on the proposed carriageway before
        // allocating work sections, or the work cut itself can occupy the T.
        for(var peer:StraightJunctions.terminals(road,List.copyOf(nearby))){
            if(!peer.edge().rail().sources().isEmpty()||peer.edge().interchange()!=null||peer.edge().alignment().equals(road.edge().alignment()))continue;
            for(var hit:intersections(road.curve(),peer.curve())){
                var u=road.curve().tangent(hit.proposed);var v=peer.curve().tangent(hit.known);
                double run=Math.hypot(u.x(),u.z()),norm=run*Math.hypot(v.x(),v.z());
                double det=Math.abs(cross(u.x(),u.z(),v.x(),v.z()));
                if(det<EPS||norm<EPS)continue;
                // The projected rectangle overlap is measured in plan, while sections use 3-D chainage.
                double planRadius=(peer.edge().profile().width()*norm+road.edge().profile().width()*Math.abs(u.x()*v.x()+u.z()*v.z()))/(2*det);
                double radius=planRadius*Math.hypot(run,u.y())/run+.5;
                double center=Gantries.project(ribbon,hit.point);
                spans.add(new Mouth(Math.max(0,center-radius),Math.min(ribbon.length(),center+radius)));
            }
        }
        spans.sort(Comparator.comparingDouble(Mouth::from));
        var merged=new ArrayList<Mouth>();
        for(var m:spans){
            int last=merged.size()-1;
            if(last<0||merged.get(last).to<m.from)merged.add(m);
            else merged.set(last,new Mouth(merged.get(last).from,Math.max(merged.get(last).to,m.to)));
        }
        return merged;
    }
    public static List<RoadGraph.Segment> workSections(RoadGraph.Segment source,double maximum,boolean balance,Collection<RoadGraph.Segment> nearby){
        if(!(maximum>0)||!Double.isFinite(maximum))throw new IllegalArgumentException("施工分段长度无效");
        if(source.edge().interchange()!=null||source.edge().form()!=null){
            var path=source.ribbon();
            if(path.length()<=maximum)return List.of(source);
            double count=Math.ceil(path.length()/maximum);
            if(count>8193)throw new IllegalArgumentException("超过单个施工任务的区段预算");
            double spacing=balance?path.length()/count:maximum;
            var cuts=new ArrayList<Cut>();
            for(int i=1;i*spacing<path.length()-1e-7;i++)cuts.add(surveyedCut(path,i*spacing,null));
            return parts(source,cuts);
        }
        var path=source.curve();var samples=path.parameterSamples(.025);var cuts=new ArrayList<Cut>();
        double total=0;
        for(int i=1;i<samples.size();i++)total+=samples.get(i-1).at().distance(samples.get(i).at());
        double spacing=balance&&total>maximum?total/Math.ceil(total/maximum):maximum;
        var mouths=nearby.isEmpty()?List.<Mouth>of():protectedMouths(source,nearby);
        double traveled=0,previous=0;
        int sample=1,mouth=0;
        while(previous+spacing<total-EPS){
            double next=previous+spacing;
            while(mouth<mouths.size()&&mouths.get(mouth).to<=next)mouth++;
            if(mouth<mouths.size()&&mouths.get(mouth).from<next){
                var m=mouths.get(mouth);
                next=m.to-previous<=maximum||m.from<=previous+1?m.to:m.from;
            }
            if(next>=total-EPS)break;
            while(sample<samples.size()-1&&traveled+samples.get(sample-1).at().distance(samples.get(sample).at())<next){
                traveled+=samples.get(sample-1).at().distance(samples.get(sample).at());sample++;
            }
            var a=samples.get(sample-1);var b=samples.get(sample);
            double t=a.t()+(b.t()-a.t())*(next-traveled)/a.at().distance(b.at());
            cuts.add(new Cut(t,new RoadGraph.Node(UUID.randomUUID(),path.at(t),Map.of(),null,TrafficSignals.NONE,true)));
            if(cuts.size()>8192)throw new IllegalArgumentException("超过单个施工任务的区段预算");
            previous=next;
        }
        return parts(source,cuts);
    }
    private static List<RoadGraph.Segment> parts(RoadGraph.Segment source,List<Cut> cuts){
        if(cuts.isEmpty())return List.of(source);
        if(source.edge().interchange()!=null||source.edge().form()!=null)return surveyedParts(source,cuts);
        var sorted=new TreeMap<Double,RoadGraph.Node>();sorted.put(0d,source.start());sorted.put(1d,source.end());
        for(var cut:cuts){
            var floor=sorted.floorKey(cut.t);var ceiling=sorted.ceilingKey(cut.t);
            var key=floor!=null&&cut.t-floor<EPS?floor:ceiling!=null&&ceiling-cut.t<EPS?ceiling:cut.t;
            sorted.put(key,cut.node);
        }
        var curve=source.curve();var a=sorted.firstEntry().getValue();double previous=0,meters=0;var edge=source.edge();
        var sourcePath=edge.gantries().isEmpty()&&edge.toll()==null?null:source.ribbon();
        var result=new ArrayList<RoadGraph.Segment>();
        for(var section:sorted.tailMap(0d,false).entrySet()){
            double to=section.getKey();var b=section.getValue();var halves=curve.split((to-previous)/(1-previous));var sub=halves.first();
            // Moving a crossing onto a neighboring work seam preserves both approach tangents.
            if(sub.start().distance(a.position())>1e-6||sub.end().distance(b.position())>1e-6)
                sub=new RoadCurve(a.position(),shiftedControl(sub.out(),sub.start(),a.position()),shiftedControl(sub.in(),sub.end(),b.position()),b.position());
            double length=RoadRibbon.of(sub).length();var id=result.isEmpty()?edge.id():UUID.randomUUID();
            var profile=RoadPaint.within(edge.profile(),edge.paintPhase()+meters,edge.paintPhase()+meters+length);
            result.add(new RoadGraph.Segment(a,b,new RoadGraph.Edge(id,edge.owner(),a.id(),b.id(),sub.out(),sub.in(),profile,edge.clearance(),
                edge.structure(),edge.rail(),edge.leftBoundary().within(meters,meters+length),edge.rightBoundary().within(meters,meters+length),edge.terrainWork(),
                previous==0?edge.startPort():cutPort(edge.id(),a.id(),true),to==1?edge.endPort():cutPort(edge.id(),b.id(),false),edge.paintPhase()+meters,
                sourcePath==null?List.of():Gantries.within(edge.gantries(),sourcePath,meters,to==1?Double.POSITIVE_INFINITY:meters+length,to==1),edge.supports().within(meters,meters+length,to==1),edge.excavation().within(meters,meters+length),LaneTapers.within(edge.tapers(),meters,to==1?Double.POSITIVE_INFINITY:meters+length),edge.alignment()).withToll(edge.toll()==null?null:edge.toll().within(previous,to,meters/sourcePath.length(),to==1?1:Math.min(1,(meters+length)/sourcePath.length()),a.position().sub(source.start().position()))).withRampOptions(edge.rampOptions()).withFreeRamp(edge.freeRamp())));
            curve=halves.second();a=b;previous=to;meters+=length;
        }
        return result;
    }
    private static List<RoadGraph.Segment> surveyedParts(RoadGraph.Segment source,List<Cut> cuts){
        if(cuts.isEmpty())return List.of(source);
        var e=source.edge();var piece=e.interchange();var path=source.ribbon();
        boolean straight=straightSurvey(path);
        var limits=new TreeMap<Double,RoadGraph.Node>();limits.put(0d,source.start());limits.put(1d,source.end());
        for(var cut:cuts){
            double fraction=e.form()==null?cut.t():Gantries.project(path,cut.node().position())/path.length();
            if(fraction>EPS&&fraction<1-EPS)limits.put(fraction,cut.node());
        }
        var result=new ArrayList<RoadGraph.Segment>();var a=source.start();double lo=0;
        for(var limit:limits.tailMap(0d,false).entrySet()){
            double hi=limit.getKey()*path.length();var b=limit.getValue();
            var rows=distinctSurveyRows(path.trim(lo,hi).stations());
            InterchangeLayout.Piece part=null;
            if(piece!=null){
                // Tapers are sliced below and replayed by the child edge. Keep
                // the authored width here so a removed shoulder/lane is not
                // baked into the knots and then removed a second time.
                var authored=piece.ribbon(source.start().position(),source.end().position(),e.profile().width());
                var knots=new ArrayList<InterchangeLayout.Knot>(rows.size());
                for(int i=0;i<rows.size();i++){
                    var s=rows.get(i);var point=straight?(i==0?a.position():i==rows.size()-1?b.position():s.center()):s.center();
                    knots.add(new InterchangeLayout.Knot(point,e.tapers().isEmpty()?s.widthScale()*e.profile().width():authored.station(s.length()).widthScale()*e.profile().width()));
                }
                var ref=rows.stream().map(s->piece.nominalAt(path,s.length())).toList();
                int flags=piece.terminalFlags()<0?-1:((lo==0?piece.terminalFlags()&1:0)|(limit.getKey()==1?piece.terminalFlags()&2:0));
                var first=rows.get(0);var last=rows.get(rows.size()-1);
                part=new InterchangeLayout.Piece(piece.group(),piece.style(),piece.order(),piece.name(),knots,ref,flags,
                        straight?new Point3(first.rightX(),0,first.rightZ()):null,straight?new Point3(last.rightX(),0,last.rightZ()):null);
            }
            var out=a.position().mix(rows.get(1).center(),1./3);var in=b.position().mix(rows.get(rows.size()-2).center(),1./3);
            var profile=RoadPaint.within(e.profile(),e.paintPhase()+lo,e.paintPhase()+hi);
            var next=new RoadGraph.Edge(lo==0?e.id():UUID.randomUUID(),e.owner(),a.id(),b.id(),out,in,profile,e.clearance(),e.structure(),e.rail(),
                e.leftBoundary().within(lo,hi),e.rightBoundary().within(lo,hi),e.terrainWork(),lo==0?e.startPort():cutPort(e.id(),a.id(),true),
                b==source.end()?e.endPort():cutPort(e.id(),b.id(),false),e.paintPhase()+lo,Gantries.within(e.gantries(),path,lo,hi,b==source.end()),
                e.supports().within(lo,hi,b==source.end()),e.excavation().within(lo,hi),LaneTapers.within(e.tapers(),lo,hi),e.alignment()).withInterchange(part).withToll(e.toll()==null?null:e.toll().within(lo/path.length(),hi/path.length(),lo/path.length(),hi/path.length(),a.position().sub(source.start().position()))).withRampOptions(e.rampOptions()).withFreeRamp(e.freeRamp());
            if(e.form()!=null)next=next.withForm(RoadFormSplit.within(source,path,lo,hi,a.position()));
            result.add(new RoadGraph.Segment(a,b,next));a=b;lo=hi;
        }
        return result;
    }
    /** Preserve frames only on a genuinely straight surveyed plan line. A
     * curved fragment keeps its existing complete chord-frame construction;
     * replacing only its two end frames would change that curve's panels.
     * The bound below accounts only for coordinate rounding, not curvature. */
    private static boolean straightSurvey(RoadRibbon path){
        var a=path.stations().get(0).center();var b=path.stations().get(path.stations().size()-1).center();
        double dx=b.x()-a.x(),dz=b.z()-a.z(),length=Math.hypot(dx,dz);
        if(length<1e-9)return false;
        double scale=Math.max(Math.max(Math.abs(a.x()),Math.abs(a.z())),Math.max(Math.abs(b.x()),Math.abs(b.z())));
        double tolerance=4*Math.ulp(scale)+4*Math.ulp(length);
        for(var row:path.stations()){
            var p=row.center();double cross=dx*(p.z()-a.z())-dz*(p.x()-a.x());
            if(Math.abs(cross)>tolerance*length)return false;
        }
        return true;
    }
    /** Independent cycle, curb and work-boundary samples can represent the
     * same world point with slightly different chainages. Keep one measured
     * row before storing a Piece, retaining the exact two cut endpoints and
     * using this same row list for both authored and reference knots. */
    private static List<RoadRibbon.Station> distinctSurveyRows(List<RoadRibbon.Station> samples){
        var rows=new ArrayList<RoadRibbon.Station>(samples.size());
        for(int i=0;i<samples.size();i++){
            var row=samples.get(i);
            if(!rows.isEmpty()&&rows.get(rows.size()-1).center().distance(row.center())<=1e-7){
                if(i==samples.size()-1&&rows.size()>1)rows.set(rows.size()-1,row);
            }else rows.add(row);
        }
        if(rows.size()<2)throw new IllegalArgumentException("施工分段缺少有效长度");
        return List.copyOf(rows);
    }
    /** Cut once on the original distance scale so exterior ports, fixtures and boundary ranges follow their fragments. */
    public static List<RoadGraph.Segment> splitAtMeters(RoadGraph.Segment road,double... meters){
        return splitAtMeters(road,null,meters);
    }
    private static List<RoadGraph.Segment> splitAtMeters(RoadGraph.Segment road,UUID seam,double... meters){
        if(road.edge().interchange()!=null||road.edge().form()!=null){
            var path=road.ribbon();var cuts=new ArrayList<Cut>();
            for(double at:meters){
                if(!Double.isFinite(at)||at<=0||at>=path.length())throw new IllegalArgumentException("分割点超出路段");
                cuts.add(surveyedCut(path,at,seam));
            }
            return parts(road,cuts);
        }
        var curve=road.curve();var samples=curve.parameterSamples(.025);var cuts=new ArrayList<Cut>();
        int i=1;double prior=0;
        for(double meter:meters){
            while(i<samples.size()){
                var a=samples.get(i-1);var b=samples.get(i);double span=a.at().distance(b.at());
                if(meter<=prior+span&&span>0){
                    double t=a.t()+(meter-prior)/span*(b.t()-a.t());
                    cuts.add(new Cut(t,new RoadGraph.Node(seam==null?UUID.randomUUID():seam,curve.at(t),Map.of(),null,TrafficSignals.NONE,true)));break;
                }
                prior+=span;i++;
            }
        }
        if(cuts.size()!=meters.length)throw new IllegalArgumentException("站区超出道路里程");
        return parts(road,cuts);
    }
    private static Cut surveyedCut(RoadRibbon path,double meter,UUID nodeId){
        var node=new RoadGraph.Node(nodeId==null?UUID.randomUUID():nodeId,path.station(meter).center(),Map.of(),null,TrafficSignals.NONE,true);
        return new Cut(meter/path.length(),node);
    }
    public static List<RoadGraph.Segment> splitAt(RoadGraph.Segment road,double t){
        if(!(t>0&&t<1))throw new IllegalArgumentException("分割点超出路段");
        var position=road.edge().interchange()==null&&road.edge().form()==null?road.curve().at(t):road.ribbon().station(t*road.ribbon().length()).center();
        return parts(road,List.of(new Cut(t,new RoadGraph.Node(UUID.randomUUID(),position))));
    }
    /** Keep the original curve beyond a stable seam when a shared ring port moves again. */
    public static List<RoadGraph.Segment> moveRingApproach(RoadGraph.Segment road,boolean start,RoadGraph.Node target){
        var endpoint=start?road.start():road.end();
        if(endpoint.position().distance(target.position())<1e-7)return List.of(road);
        var port=start?road.edge().startPort():road.edge().endPort();
        var seam=UUID.nameUUIDFromBytes(("ring-approach/"+port).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var parts=List.of(road);
        if(!(start?road.end():road.start()).id().equals(seam)){
            var ribbon=road.ribbon();
            double reach=Math.min(ribbon.length()/3,Math.max(road.edge().profile().width(),2*endpoint.position().distance(target.position())));
            parts=splitAtMeters(road,seam,start?reach:ribbon.length()-reach);
        }
        var result=new ArrayList<>(parts);int index=start?0:parts.size()-1;
        var near=parts.get(index);var fixed=start?near.end():near.start();var curve=near.curve();
        var tangent=start?curve.tangent(1):curve.tangent(0);
        var a=start?target:fixed;var b=start?fixed:target;
        var chord=RoadCurve.line(a.position(),b.position());
        double projection=(b.position().x()-a.position().x())*tangent.x()+(b.position().z()-a.position().z())*tangent.z();
        if(projection<=0)throw new IllegalArgumentException("接入道路局部空间不足以跟随环缘，请调整半径");
        double scale=Math.min(1,a.position().distance(b.position())/curve.start().distance(curve.end()));
        var out=start?chord.out():a.position().mix(curve.out(),scale);
        var in=start?b.position().mix(curve.in(),scale):chord.in();
        result.set(index,near.reshaped(a,b,out,in));return List.copyOf(result);
    }
    private static Point3 projectTo(RoadEnvelope.Deck plane,Point3 p){return new Point3(p.x(),plane.yAt(p),p.z());}
    public record Arm(RoadGraph.Segment segment,RoadRibbon ribbon,boolean starts,double x,double z){
        double nominalHalf(){return segment.edge().profile().width()/2;}
        double mouthHalf(){return nominalHalf()*portal(0).widthScale();}
        public static Arm at(RoadGraph.Segment s,RoadGraph.Node n){
            boolean start=s.start().id().equals(n.id());var ribbon=s.ribbon();
            var station=ribbon.station(start?0:ribbon.length());double sign=start?1:-1;
            return new Arm(s,ribbon,start,sign*station.rightZ(),-sign*station.rightX());
        }
        RoadRibbon.Station portal(double meters){return ribbon.station(starts?meters:ribbon.length()-meters);}
    }
    public record Turn(RoadGraph.TurnKey key,String movement,Point3 a,Point3 b,boolean automatic,boolean enabled){}
    public record Hub(RoadGraph.Node node,Map<UUID,Double> cuts,List<RoadEnvelope.Deck> deck,List<Turn> options,List<JunctionMarkings.Patch> paint,List<RoadFixtures.Part> boards,List<Gantries.Inscription> labels,List<Gantries.Face> signs,List<JunctionFurniture.Sign> furniture){
        @Override public int hashCode(){return node.id().hashCode();}
        public List<Turn> turns(){return options.stream().filter(Turn::enabled).toList();}
    }
    public static double reach(Arm first,Arm second){
        return new JunctionMouth(first,second).firstCut();
    }

    /** One connected mouth per shared endpoint. Baked junction faces have arbitrary face IDs. */
    public static final class LocalOverlap {
        private final List<JunctionMouth> mouths=new ArrayList<>(2);
        private final boolean baked;
        private final ContinuationMouth continuation;

        private LocalOverlap(RoadGraph.Segment a,RoadGraph.Segment b,RoadRibbon path,RoadRibbon other){
            baked=baked(a)||baked(b);
            continuation=ContinuationMouth.between(a,b,path,other);
            for(var node:List.of(a.start(),a.end())){
                if(b.start().id().equals(node.id())||b.end().id().equals(node.id()))
                    mouths.add(new JunctionMouth(Arm.at(a,node),Arm.at(b,node)));
            }
        }
        private static boolean baked(RoadGraph.Segment s){
            var form=s.edge().form();
            return form!=null&&(form.classic()||!form.faces().isEmpty());
        }
        public boolean test(int firstStrip,int secondStrip){
            for(var mouth:mouths)if(mouth.includes(firstStrip,secondStrip))return true;
            return false;
        }
        private boolean contains(Point3 at){
            for(var mouth:mouths)if(mouth.includes(at))return true;
            return false;
        }
        public boolean allows(RoadEnvelope.Deck first,RoadEnvelope.Deck second,List<Point3> polygon){
            if(continuation!=null&&continuation.allows(first,second,polygon))return true;
            if(!baked)return test(first.strip(),second.strip());
            return !mouths.isEmpty()&&!polygon.isEmpty()&&polygon.stream().allMatch(this::contains);
        }
    }
    public static LocalOverlap localOverlap(RoadGraph.Segment a,RoadGraph.Segment b){return new LocalOverlap(a,b,null,null);}
    /** Use the same fitted station indices as the two deck lists being tested. */
    public static LocalOverlap localOverlap(RoadGraph.Segment a,RoadGraph.Segment b,RoadRibbon path,RoadRibbon other){
        return new LocalOverlap(a,b,path,other);
    }
    public static boolean localOverlap(RoadGraph.Segment a,RoadGraph.Segment b,Point3 at){
        return localOverlap(a,b).contains(at);
    }
    public static Hub hub(RoadGraph.Node n,Collection<RoadGraph.Segment> segments){return hub(n,segments,a->a);}
    public static Hub hub(RoadGraph.Node n,Collection<RoadGraph.Segment> segments,java.util.function.UnaryOperator<Arm> extend){
        return hub(n,segments,extend,null);
    }
    public static Hub hub(RoadGraph.Node n,Collection<RoadGraph.Segment> segments,java.util.function.UnaryOperator<Arm> extend,ClassicSignRoutes.Group turnGroup){
        return hub(n,segments,extend,turnGroup,true);
    }
    static Hub turningHub(RoadGraph.Node node,Collection<RoadGraph.Segment> segments){
        return hub(node,segments,a->a,null,false);
    }
    static Hub turningHub(RoadGraph.Node node,Collection<RoadGraph.Segment> segments,java.util.function.UnaryOperator<Arm> extend){
        return hub(node,segments,extend,null,false);
    }
    private static Hub hub(RoadGraph.Node n,Collection<RoadGraph.Segment> segments,java.util.function.UnaryOperator<Arm> extend,ClassicSignRoutes.Group turnGroup,boolean signsNeeded){
        return hub(n,segments,extend,turnGroup,signsNeeded,null);
    }
    static Hub withRingWalk(RoadGraph.Node node,List<RoadGraph.Segment> roads,java.util.function.UnaryOperator<Arm> extend,RoundaboutWalks.Port walk){
        return hub(node,roads,extend,null,false,walk);
    }
    private static Hub hub(RoadGraph.Node n,Collection<RoadGraph.Segment> segments,java.util.function.UnaryOperator<Arm> extend,ClassicSignRoutes.Group turnGroup,boolean signsNeeded,RoundaboutWalks.Port walk){
        var arms=segments.stream().map(s->Arm.at(s,n)).sorted(Comparator.comparingDouble(a->Math.atan2(a.z,a.x))).toList();
        if(arms.size()<3)return null;
        var cuts=new HashMap<UUID,Double>();var ring=new ArrayList<Point3>();var turns=new ArrayList<Turn>();
        for(int i=0;i<arms.size();i++)for(int j=0;j<i;j++){
            var a=arms.get(i);var b=arms.get(j);var mouth=new JunctionMouth(a,b);
            cuts.merge(a.segment.edge().id(),mouth.firstCut(),Math::max);
            cuts.merge(b.segment.edge().id(),mouth.secondCut(),Math::max);
        }
        RoundaboutWalks.trim(arms,cuts);
        for(var a:arms){
            double d=cuts.get(a.segment.edge().id());
            if(d<=EPS||d>=a.ribbon.length()-1e-6)return null;
            var portal=a.portal(d);
            double side=a.starts?1:-1;
            ring.add(portal.at(-side*a.nominalHalf()));ring.add(portal.at(side*a.nominalHalf()));
        }
        // The six approaches of a single-point diamond share one paved central
        // intersection. Re-entrant corners between its paired ramps would leave
        // triangular grass notches inside that intersection.
        boolean singlePoint=arms.size()==6&&arms.stream().allMatch(a->
                a.segment.edge().interchange()!=null&&a.segment.edge().interchange().style()==InterchangeLayout.Style.SPUI);
        if(walk!=null)for(int i=0;i<arms.size();i++){
            var arc=walk.corners.get(arms.get(i).segment.edge().id());
            if(arc==null)continue;
            ring.set(2*i+1,arc.get(0));ring.set((2*i+2)%ring.size(),arc.get(arc.size()-1));
        }
        var outline=new ArrayList<Point3>();
        for(int i=0;i<arms.size();i++){
            var one=arms.get(i);var two=arms.get((i+1)%arms.size());
            var p=ring.get(2*i+1);var q=ring.get((2*i+2)%ring.size());
            outline.add(ring.get(2*i));outline.add(p);
            if(walk!=null){
                var arc=walk.corners.get(one.segment.edge().id());
                if(arc!=null){outline.addAll(arc.subList(1,arc.size()-1));continue;}
            }
            double det=cross(one.x,one.z,two.x,two.z);
            if(det<EPS||singlePoint)continue;
            double dx=q.x()-p.x(),dz=q.z()-p.z();
            double t=cross(dx,dz,two.x,two.z)/det,u=cross(dx,dz,one.x,one.z)/det;
            if(t<=EPS&&u<=EPS&&-t<=cuts.get(one.segment.edge().id())&&-u<=cuts.get(two.segment.edge().id())){
                var corner=new Point3(p.x()+one.x*t,(p.y()+q.y())*.5,p.z()+one.z*t);
                if(corner.distance(p)>EPS&&corner.distance(q)>EPS)outline.add(corner);
            }
        }
        ring=outline;
        var faces=new ArrayList<RoadEnvelope.Deck>();double clearance=segments.stream().mapToDouble(s->s.edge().clearance()).max().orElse(5);
        for(int i=0;i<ring.size();i++){
            var a=ring.get(i);var b=ring.get((i+1)%ring.size());
            double area=cross(a.x()-n.position().x(),a.z()-n.position().z(),b.x()-n.position().x(),b.z()-n.position().z());
            if(Math.abs(area)>EPS)faces.add(new RoadEnvelope.Deck(n.position(),a,b,clearance,0));
        }
        var sideArms=sideBranches(n,arms);
        boolean estate=estateBranches(arms,sideArms);
        var sideBranch=sideArms.size()==1?sideArms.get(0):null;
        var receiving=new HashMap<UUID,List<Lane>>();
        for(var arm:arms)receiving.put(arm.segment.edge().id(),receivingLanes(arm,arms,n.rules()));
        for(var a:arms){
            var incoming=lanes(a,true);
            var available=new HashSet<String>();
            for(var exit:arms)if(exit!=a&&!lanes(exit,false).isEmpty())available.add(movement(a,exit));
            for(var b:arms){
            var outgoing=lanes(b,false);if(outgoing.isEmpty())continue;
            var availableTargets=receiving.get(b.segment.edge().id());
            boolean fromSide=sideArms.contains(a),toSide=sideArms.contains(b);
            // A shallow driveway is still a turn, even below the street-to-
            // street 45 degree threshold. Lane lists are in driver order.
            boolean access=estate&&fromSide!=toSide;
            // Site access turns to/from the kerb lane of the public road.
            // Its index in driver order is zero in left-hand traffic.
            boolean leftAccess=access&&AdvanceSigns.leftTraffic((fromSide?b:a).segment.edge().profile());
            int kerbLane=leftAccess?0:incoming.size()-1;
            String movement=access?(cross(-a.x,-a.z,b.x,b.z)>EPS?"右转":"左转"):movement(a,b);
            for(int i=0;i<incoming.size();i++){
                var src=incoming.get(i);
                var selected=availableTargets.isEmpty()?null:availableTargets.get(access&&fromSide
                        ?(leftAccess?0:availableTargets.size()-1):Math.min(availableTargets.size()-1,
                        (int)((i+.5)*availableTargets.size()/incoming.size())));
                for(int k=0;k<outgoing.size();k++){
                    var dst=outgoing.get(k);var key=new RoadGraph.TurnKey(a.starts?a.segment.edge().startPort():a.segment.edge().endPort(),src.id,
                        b.starts?b.segment.edge().startPort():b.segment.edge().endPort(),dst.id);
                    if(!sideArms.isEmpty()&&(a==b||fromSide&&toSide||!fromSide&&!toSide&&!movement.equals("直行")
                        ||fromSide&&!onBranchSide(b,dst.offset,a)||toSide&&!onBranchSide(a,src.offset,b)))continue;
                    boolean uTurnLane=sideArms.isEmpty()&&arms.size()==3&&incoming.size()>=2&&i==0&&available.contains("直行")
                        &&available.contains("右转")&&!available.contains("左转")&&!lanes(a,false).isEmpty();
                    boolean auto=dst.equals(selected)&&(!sideArms.isEmpty()
                            ?movement.equals("直行")||movement.equals(leftAccess?"左转":"右转")&&(fromSide||i==kerbLane)
                            :uTurnLane?a==b:a!=b&&assigned(movement,i,incoming.size(),available));
                    turns.add(new Turn(key,movement,a.portal(cuts.get(a.segment.edge().id())).at(src.offset),
                        b.portal(cuts.get(b.segment.edge().id())).at(dst.offset),auto,n.rules().getOrDefault(key,auto)));
                }
            }
        }
        }
        var approachPaths=arms.stream().map(extend).toList();
        var boards=new ArrayList<RoadFixtures.Part>();var labels=new ArrayList<Gantries.Inscription>();
        if(!sideArms.isEmpty())retainMainRoad(boards,arms,sideArms,cuts);
        var signs=new ArrayList<Gantries.Face>();var furniture=new ArrayList<JunctionFurniture.Sign>();
        var signRoutes=turnGroup==null?Map.<UUID,ClassicSignRoutes.Route>of():ClassicSignRoutes.from(n,turnGroup.sections());
        if(signsNeeded)for(var arm:approachPaths)JunctionSigns.plan(arm,arms,sideBranch,turns,cuts.get(arm.segment.edge().id()),signRoutes.get(TrafficSignals.port(arm)),turnGroup,null,boards,signs,labels,furniture);
        if(arms.stream().allMatch(arm->arm.segment.edge().form()!=null&&arm.segment.edge().form().kind()==RoadForm.Kind.CLASSIC_ARM))
            return new Hub(n,Map.copyOf(cuts),List.of(),List.copyOf(turns),List.of(),List.copyOf(boards),List.copyOf(labels),List.copyOf(signs),List.copyOf(furniture));
        var paint=JunctionMarkings.plan(approachPaths,cuts,turns,faces,walk==null?Set.of():walk.corners.keySet());
        var paving=new ArrayList<RoadEnvelope.Deck>();
        for(var patch:paint)if(patch.kind()==JunctionMarkings.Kind.WALK){
            for(var tile:List.of(new RoadEnvelope.Deck(patch.a(),patch.b(),patch.c(),clearance,-2),
                                 new RoadEnvelope.Deck(patch.a(),patch.c(),patch.d(),clearance,-2))){
                if(Math.abs(tile.area())<=EPS)continue;
                var remaining=new ArrayList<RoadEnvelope.Deck>();
                for(var asphalt:faces){
                    if(!RoadEnvelope.hasArea(RoadEnvelope.overlap(asphalt,tile))){remaining.add(asphalt);continue;}
                    var mask=new RoadEnvelope.Deck(projectTo(asphalt,tile.a()),projectTo(asphalt,tile.b()),projectTo(asphalt,tile.c()),0,-2);
                    remaining.addAll(RoadEnvelope.subtract(asphalt,mask));
                }
                faces=remaining;paving.add(tile);
            }
        }
        faces.addAll(paving);
        if(walk!=null){
            faces.addAll(walk.deck);
            var joined=new ArrayList<>(paint);joined.addAll(walk.paint);paint=List.copyOf(joined);
        }
        // A left-turn lane can also allow a return without acquiring a second arrow.
        // Keep the authored markings and signs above independent of this traffic rule.
        if(!n.oneSide()&&n.socket()==null&&arms.size()<=4&&arms.stream().allMatch(RoadJunctions::streetArm))
            for(var arm:arms)allowLeftReturn(n,arm,receiving.get(arm.segment.edge().id()),turns,faces,clearance);
        return new Hub(n,Map.copyOf(cuts),List.copyOf(faces),List.copyOf(turns),paint,List.copyOf(boards),List.copyOf(labels),List.copyOf(signs),List.copyOf(furniture));
    }
    private static boolean streetArm(Arm arm){
        var e=arm.segment.edge();
        return e.profile().roadClass()==CrossSection.RoadClass.ORDINARY&&!e.laneConnector()&&e.form()==null
                &&e.interchange()==null&&e.toll()==null&&e.rail().sources().isEmpty()&&e.crossings().isEmpty();
    }
    private static void allowLeftReturn(RoadGraph.Node node,Arm arm,List<Lane> receiving,List<Turn> turns,
                                        List<RoadEnvelope.Deck> floor,double clearance){
        var e=arm.segment.edge();var profile=e.profile();
        if(profile.dashedCenter()||!e.tapers().isEmpty()||centerDividers(profile).size()!=1)return;
        // The two motor bands must meet at the painted centre. Determine the inside
        // from their physical order and flow, including mirrored cross sections.
        var bands=profile.bands();var flow=arm.starts?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
        for(int i=1;i<bands.size();i++){
            var a=bands.get(i-1);var b=bands.get(i);
            if(a.kind()!=CrossSection.Kind.MOTOR||b.kind()!=CrossSection.Kind.MOTOR||a.direction()==b.direction()
                    ||a.direction()==CrossSection.Flow.BOTH||b.direction()==CrossSection.Flow.BOTH)continue;
            var src=a.direction()==flow?a:b;var dst=a.direction()==flow?b:a;
            if(src.direction()!=flow||dst.direction()==CrossSection.Flow.NONE||src.height()!=dst.height()
                    ||receiving.stream().noneMatch(l->l.id.equals(dst.id())))return;
            var port=TrafficSignals.port(arm);
            var key=new RoadGraph.TurnKey(port,src.id(),port,dst.id());
            // Keep edited source rows, explicit prohibitions and dedicated returns intact.
            for(var rule:node.rules().keySet())if(rule.from().equals(port)&&rule.lane().equals(src.id())&&!rule.equals(key))return;
            boolean left=false;int option=-1;
            for(int j=0;j<turns.size();j++){
                var turn=turns.get(j);var k=turn.key();
                if(!k.from().equals(port))continue;
                if(turn.enabled()&&turn.movement().equals("掉头"))return;
                if(turn.enabled()&&k.lane().equals(src.id())&&turn.movement().equals("左转"))left=true;
                if(k.equals(key))option=j;
            }
            if(!left||option<0)return;
            var turn=turns.get(option);
            if(returnFits(node,turn,floor,clearance))
                turns.set(option,new Turn(key,turn.movement(),turn.a(),turn.b(),true,node.rules().getOrDefault(key,true)));
            return;
        }
    }
    /** The editor's lane connection is a quadratic with the junction node as its
     * control point. Prove its entire control triangle lies on validated asphalt. */
    private static boolean returnFits(RoadGraph.Node node,Turn turn,List<RoadEnvelope.Deck> floor,double clearance){
        var triangle=new RoadEnvelope.Deck(turn.a(),node.position(),turn.b(),clearance,0);
        if(Math.abs(triangle.area())<=EPS)return false;
        List<RoadEnvelope.Deck> pending=List.of(triangle);
        for(var face:floor)if(face.strip()==0&&face.clearance()>=clearance){
            var rest=new ArrayList<RoadEnvelope.Deck>();
            for(var part:pending)rest.addAll(RoadEnvelope.subtract(part,face));
            if(rest.isEmpty())return true;
            pending=rest;
        }
        return false;
    }
    /** Reprint a ring junction from the settled turns of every port, reusing its deck and paint. */
    public static Hub ringSigns(Hub base,List<Arm> arms,java.util.function.UnaryOperator<Arm> extend,RoundaboutSigns routes){
        var boards=new ArrayList<RoadFixtures.Part>();var labels=new ArrayList<Gantries.Inscription>();
        var signs=new ArrayList<Gantries.Face>();var furniture=new ArrayList<JunctionFurniture.Sign>();
        var sides=sideBranches(base.node(),arms);var branch=sides.size()==1?sides.get(0):null;
        if(!sides.isEmpty())retainMainRoad(boards,arms,sides,base.cuts());
        for(var arm:arms)JunctionSigns.plan(extend.apply(arm),arms,branch,base.options(),base.cuts().get(arm.segment().edge().id()),
                null,null,routes,boards,signs,labels,furniture);
        return new Hub(base.node(),base.cuts(),base.deck(),base.options(),base.paint(),List.copyOf(boards),List.copyOf(labels),List.copyOf(signs),List.copyOf(furniture));
    }
    public static Arm sideBranch(List<Arm> arms){
        if(arms.size()!=3)return null;
        Arm branch=null;double best=-.86;
        for(int i=0;i<3;i++){
            var a=arms.get((i+1)%3);var b=arms.get((i+2)%3);double dot=a.x*b.x+a.z*b.z;
            if(dot<best&&!lanes(a,true).isEmpty()&&!lanes(a,false).isEmpty()&&!lanes(b,true).isEmpty()&&!lanes(b,false).isEmpty()){
                best=dot;branch=arms.get(i);
            }
        }
        return branch;
    }
    public static List<Arm> sideBranches(RoadGraph.Node node,List<Arm> arms){
        if(!node.oneSide())return List.of();
        if(arms.size()==3){
            var branch=sideBranch(arms);return branch==null?List.of():List.of(branch);
        }
        if(arms.size()!=4||node.mainPort()==null)return List.of();
        var main=arms.stream().filter(a->node.mainPort().equals(TrafficSignals.port(a))).findFirst().orElse(null);
        if(main==null)return List.of();
        var opposite=arms.stream().filter(a->a!=main&&a.x*main.x+a.z*main.z<-.86)
                .min(Comparator.comparingDouble(a->a.x*main.x+a.z*main.z)).orElse(null);
        if(opposite==null)return List.of();
        var sides=arms.stream().filter(a->a!=main&&a!=opposite).toList();
        return cross(main.x,main.z,sides.get(0).x,sides.get(0).z)*cross(main.x,main.z,sides.get(1).x,sides.get(1).z)<-EPS?sides:List.of();
    }
    /** A site access is a split in the through road, not a public intersection.
     * Use the saved access profile AND its role at this node. In particular a
     * one-sided T, the far end of a drive, and a mixed four-arm junction are
     * not site entrances. No migration of already built estates is needed. */
    public static boolean estateEntrance(RoadGraph.Node node,Collection<RoadGraph.Segment> incident){
        return !estateDrivePorts(node,incident).isEmpty();
    }
    /** Private-branch ports in the same UUID space as TurnKey.from/to. */
    public static Set<UUID> estateDrivePorts(RoadGraph.Node node,Collection<RoadGraph.Segment> incident){
        if(!node.oneSide())return Set.of();
        var arms=incident.stream().filter(s->s.start().id().equals(node.id())||s.end().id().equals(node.id()))
                .map(s->Arm.at(s,node)).toList();
        var sides=sideBranches(node,arms);
        if(!estateBranches(arms,sides))return Set.of();
        return Set.copyOf(sides.stream().map(TrafficSignals::port).toList());
    }
    public static boolean estateBranches(List<Arm> arms,List<Arm> branches){
        return !branches.isEmpty()&&arms.size()==branches.size()+2&&arms.stream().allMatch(a->
                branches.contains(a)==a.segment.edge().profile().id().equals(CrossSection.ESTATE_DRIVE.id()));
    }
    public static boolean onBranchSide(Arm arm,double offset,Arm branch){
        if(branch==null||arm.segment.edge().id().equals(branch.segment.edge().id()))return true;
        var st=arm.portal(0);return offset*(st.rightX()*branch.x+st.rightZ()*branch.z)>0;
    }
    record Divider(double left,double right){
        boolean contains(double x,double margin){return x>=left-margin&&x<=right+margin;}
    }
    static List<Divider> centerDividers(CrossSection profile){
        // Lanes with opposite traffic meet at the painted centerline, or straddle a physical median.
        var dividers=new ArrayList<Divider>();double x=-profile.width()/2,last=0;
        var flow=CrossSection.Flow.NONE;
        for(var band:profile.bands()){
            if(band.kind()==CrossSection.Kind.MOTOR||band.kind()==CrossSection.Kind.BUS){
                if(flow!=CrossSection.Flow.NONE&&flow!=band.direction())dividers.add(new Divider(last,x));
                flow=band.direction();last=x+band.width();
            }
            x+=band.width();
        }
        return dividers;
    }
    private static void retainMainRoad(List<RoadFixtures.Part> parts,List<Arm> arms,List<Arm> branches,Map<UUID,Double> cuts){
        var branch=branches.get(0);
        boolean estate=estateBranches(arms,branches);
        for(var arm:arms){
            if(branches.contains(arm))continue;
            var road=arm.segment();var profile=road.edge().profile();var ribbon=arm.ribbon();
            double cut=cuts.get(road.edge().id());
            var inside=arm.starts()?ribbon.trim(0,cut):ribbon.trim(ribbon.length()-cut,ribbon.length());
            var centers=centerDividers(profile);
            // Keep the original divider and everything on the far carriageway, including off-centre medians.
            double offset=-profile.width()/2,sign=onBranchSide(arm,1,branch)?1:-1;
            double divider=centers.stream().mapToDouble(d->sign>0?d.right():-d.left()).max().orElse(0)*sign;
            for(int i=0;i<profile.bands().size();i++){
                var band=profile.bands().get(i);
                double bandCenter=offset+band.width()/2;
                boolean keep=branches.size()==1?(bandCenter-divider)*sign<=.01:centers.stream().anyMatch(d->d.contains(bandCenter,0));
                if(keep&&JunctionMarkings.divider(profile.bands(),i)){
                    if(band.kind()==CrossSection.Kind.MEDIAN||band.height()>0){
                        var rows=inside.stations();double mid=offset+band.width()/2;
                        for(int j=1;j<rows.size();j++){
                            var a=rows.get(j-1);var b=rows.get(j);
                            parts.add(new RoadFixtures.Part(a.at(mid),b.at(mid),band.width(),Math.max(.012,band.height()),0xffcacac8,true,true,
                                    new Point3(a.rightX(),0,a.rightZ()),new Point3(b.rightX(),0,b.rightZ())).withSurface(RoadFixtures.Surface.CONCRETE));
                        }
                    }
                }
                offset+=band.width();
            }
            for(var part:Streetscape.parts(road,inside.withBranchSides((int)sign,(int)sign),List.of(),(atStart,lateral)->true)){
                var center=part.a().mix(part.b(),.5);var at=inside.station(Gantries.project(inside,center));
                double lateral=(center.x()-at.center().x())*at.rightX()+(center.z()-at.center().z())*at.rightZ();
                if(branches.size()==1?(lateral-divider)*sign<=.01:centers.stream().anyMatch(d->d.contains(lateral,.01)))parts.add(part);
            }
            // Keep the original paint phase and authored ranges inside the
            // clipped mouth. Only the kerb-side line may open for a driveway.
            var paint=estate?RoadPaint.estatePaint(road,inside):RoadPaint.strips(inside,profile,road.edge().paintPhase());
            for(var line:paint){
                double lateral=(line.left()+line.right())/2;
                boolean retained=branches.size()==1?(lateral-divider)*sign<=.20:centers.stream().anyMatch(d->d.contains(lateral,.25));
                if(!retained&&!estate)continue;
                if(!retained&&!RoadPaint.internalMarking(profile,lateral))continue;
                var a=line.a();var b=line.b();var up=new Point3(0,line.lift()-.004,0);
                parts.add(new RoadFixtures.Part(a.at(lateral).add(up),b.at(lateral).add(up),line.right()-line.left(),.004,
                        0xff000000|line.color(),false,true,new Point3(a.rightX(),0,a.rightZ()),new Point3(b.rightX(),0,b.rightZ()),RoadFixtures.Surface.ROAD_MARKING));
            }
        }
    }
    private static String movement(Arm a,Arm b){
        if(a==b)return "掉头";
        double dot=-a.x*b.x-a.z*b.z;
        return dot>Math.sqrt(.5)?"直行":cross(-a.x,-a.z,b.x,b.z)>0?"右转":"左转";
    }
    private static boolean assigned(String move,int index,int size,Set<String> available){
        if(size==1||available.size()==1)return true;
        if(!available.contains("直行"))return move.equals("左转")?index<(size+1)/2:index>=(size+1)/2;
        if(move.equals("左转"))return index==0;
        if(move.equals("右转"))return index==size-1;
        return move.equals("直行");
    }
    private record Lane(String id,double offset){}
    /** A channelized turn owns its receiving lane from the hub to its merge.
     * Its rules close that whole target column, so automatic through traffic
     * must be distributed among the remaining targets. A single user-disabled
     * connection does not close a column or enable any replacement connection. */
    private static List<Lane> receivingLanes(Arm destination,List<Arm> approaches,Map<RoadGraph.TurnKey,Boolean> rules){
        var outgoing=lanes(destination,false);
        if(rules.isEmpty())return outgoing;
        var target=TrafficSignals.port(destination);var result=new ArrayList<Lane>();
        for(var lane:outgoing){
            boolean hasIncoming=false,open=false;
            for(var approach:approaches)if(approach!=destination){
                var source=TrafficSignals.port(approach);
                for(var incoming:lanes(approach,true)){
                    hasIncoming=true;
                    if(!Boolean.FALSE.equals(rules.get(new RoadGraph.TurnKey(source,incoming.id,target,lane.id)))){open=true;break;}
                }
                if(open)break;
            }
            if(open||!hasIncoming)result.add(lane);
        }
        return result;
    }
    private static List<Lane> lanes(Arm arm,boolean incoming){
        var profile=arm.segment.edge().profile();double x=-profile.width()/2;var result=new ArrayList<Lane>();
        var flow=arm.starts==incoming?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
        var row=arm.ribbon.station(arm.starts?0:arm.ribbon.length());
        for(var band:profile.bands()){
            if(band.direction().permits(flow)&&(band.kind()==CrossSection.Kind.MOTOR||band.kind()==CrossSection.Kind.BUS)
                    &&row.at(x).distance(row.at(x+band.width()))>1e-5)result.add(new Lane(band.id(),x+band.width()/2));
            x+=band.width();
        }
        if(flow==CrossSection.Flow.REVERSE)Collections.reverse(result);
        return result;
    }
    private RoadJunctions(){}
}
