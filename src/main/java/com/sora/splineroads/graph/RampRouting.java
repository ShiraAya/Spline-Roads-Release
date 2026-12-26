package com.sora.splineroads.graph;

import java.util.*;

/** Fits the plan to both lane travel directions, then propagates required clearance along the alignment. */
public final class RampRouting {
    @FunctionalInterface public interface Survey { double minimum(Point3 at,double radius,double gradeHeight); }
    /** A road deck excludes the open interval (below, above) for the ramp surface. */
    public record Obstacle(double below,double above,UUID pavement,String label,RoadEnvelope.Deck face){
        public Obstacle(double below,double above,UUID pavement,String label){this(below,above,pavement,label,null);}
        public Obstacle{if(!Double.isFinite(below)||!Double.isFinite(above)||below>above)throw new IllegalArgumentException("净空区间无效");label=label==null?"道路或设施":label;}
    }
    public record Clearance(double minY,double maxY,double terrainFloor,boolean excavatable,List<Obstacle> obstacles){
        public Clearance{if(!Double.isFinite(minY)||!Double.isFinite(maxY)||minY>maxY)throw new IllegalArgumentException("世界高度范围无效");obstacles=List.copyOf(obstacles);}
    }
    @FunctionalInterface public interface ClearanceSurvey { Clearance sample(Point3 at,double radius,double gradeHeight); }
    public record Routed(List<RoadGraph.Segment> segments,List<Point3> generatedVia){public Routed{segments=List.copyOf(segments);generatedVia=List.copyOf(generatedVia);}}
    private static final double SUGGESTED_GRADE=.15;
    private static Point3 tangent(LaneJunctions.Target end){
        var host=end.host();var v=host.curve().tangent(end.parameter());
        if(host.edge().interchange()!=null){var path=host.ribbon();var frame=path.station(end.parameter()*path.length());v=new Point3(frame.rightZ(),0,-frame.rightX());}double h=Math.hypot(v.x(),v.z());
        if(h<1e-8)throw new IllegalArgumentException("接入车道的水平切线退化");
        return v.mul((end.lane().flow()==CrossSection.Flow.REVERSE?-1:1)/h);
    }
    private static Point3 height(Point3 p,double y){return new Point3(p.x(),y,p.z());}
    private record Mouth(RoadRibbon path,LaneTapers.Lane lane,List<RoadEnvelope.Deck> pavement,List<RoadEnvelope.Deck> surface,
                         Map<RoadEnvelope.Deck,RoadEnvelope.Deck> slowPlanes){
        static Mouth of(LaneJunctions.Target target){
            return of(target,new RampSections.MouthExtension(0,0));
        }
        static Mouth of(LaneJunctions.Target target,Collection<RoadGraph.Segment> hosts,RampSections.MouthExtension extension){
            if(target==null)return null;var base=of(target,extension);if(hosts.isEmpty())return base;
            var faces=new ArrayList<RoadEnvelope.Deck>(base.pavement());var surface=new ArrayList<RoadEnvelope.Deck>(base.surface());var slowPlanes=new HashMap<>(base.slowPlanes());
            var seen=new HashSet<UUID>();seen.add(target.host().edge().id());
            for(var host:hosts)if(host.edge().alignment().equals(target.host().edge().alignment())&&seen.add(host.edge().id()))
                for(var lane:LaneTapers.lanes(host.edge().profile()))if(lane.id().equals(target.lane().id())){
                    var part=of(new LaneJunctions.Target(host,lane,0,0,target.side()),extension);
                    faces.addAll(part.pavement());surface.addAll(part.surface());slowPlanes.putAll(part.slowPlanes());
                }
            return new Mouth(base.path(),base.lane(),List.copyOf(faces),List.copyOf(surface),Map.copyOf(slowPlanes));
        }
        private static Mouth of(LaneJunctions.Target target,RampSections.MouthExtension extension){
            if(target==null)return null;
            var path=target.host().ribbon();var lane=target.lane();
            double left=lane.center()-lane.width()/2+extension.left(),right=lane.center()+lane.width()/2+extension.right();
            var bands=target.host().edge().profile().bands();
            for(int i=0;i<bands.size();i++)if(bands.get(i).id().equals(lane.id())){
                for(int j=i-1;j>=0&&levelShoulder(bands.get(j),lane);j--)left-=bands.get(j).width();
                for(int j=i+1;j<bands.size()&&levelShoulder(bands.get(j),lane);j++)right+=bands.get(j).width();
                break;
            }
            if(RampOptions.outer(target)&&SlowCrossings.requires(target.host().edge().profile(),lane)){
                int side=RampOptions.outerSide(target.host().edge().profile(),lane);
                if(side<0)left=-target.host().edge().profile().width()/2+extension.left();else right=target.host().edge().profile().width()/2+extension.right();
            }
            var faces=RoadEnvelope.strip(path,left,right,lane.height(),0);
            var actual=RoadEnvelope.decks(path,target.host().edge().profile(),target.host().edge().clearance());
            // Use the same selected slow-band reference as an installed marked
            // socket, retaining each actual raised face as the permission key.
            var slowPlanes=RampOptions.outer(target)?SlowCrossings.motorPlane(target.host(),path,lane.id()):Map.<RoadEnvelope.Deck,RoadEnvelope.Deck>of();
            return new Mouth(path,lane,faces,SlowCrossings.atMotorPlane(actual,slowPlanes),Map.copyOf(slowPlanes));
        }
        private static boolean levelShoulder(CrossSection.Band band,LaneTapers.Lane lane){
            return band.kind()==CrossSection.Kind.SHOULDER&&Math.abs(band.height()-lane.height())<1e-6;
        }
        Mouth attachedTo(RoadRibbon footprint,double width,Point3 socket){
            var branch=RoadEnvelope.decks(footprint,width,0);
            var connected=RampMouthSurface.contactComponent(pavement,branch,socket);
            return connected.isEmpty()?null:new Mouth(path,lane,connected,RampMouthSurface.contactComponent(surface,branch,socket),slowPlanes);
        }
        boolean touches(RoadRibbon.Station row,double halfWidth){
            var left=row.at(-halfWidth);var right=row.at(halfWidth);
            for(var face:pavement)if(RoadEnvelope.projectedLine(left,right,face)!=null)return true;
            return false;
        }
        double floor(Point3 p){
            RoadEnvelope.Deck nearest=null;double distance=Double.POSITIVE_INFINITY;
            for(var face:pavement){
                if(Math.abs(face.area())<1e-12)continue;
                if(face.containsXZ(p))return face.yAt(p);
                for(var edge:List.of(new Point3[]{face.a(),face.b()},new Point3[]{face.b(),face.c()},new Point3[]{face.c(),face.a()})){
                    var a=edge[0];var b=edge[1];double dx=b.x()-a.x(),dz=b.z()-a.z(),square=dx*dx+dz*dz;
                    double u=square==0?0:Math.max(0,Math.min(1,((p.x()-a.x())*dx+(p.z()-a.z())*dz)/square));
                    double d=Math.hypot(p.x()-a.x()-dx*u,p.z()-a.z()-dz*u);
                    if(d<distance){distance=d;nearest=face;}
                }
            }
            if(nearest==null)throw new IllegalArgumentException("接入车道路面退化，无法确定标高");
            return nearest.yAt(p);
        }
    }
    public static List<RoadGraph.Segment> fit(RoadGraph.Segment draft,LaneJunctions.Target from,LaneJunctions.Target to,Survey survey){
        return fitLegacy(draft,from,to,List.of(),survey);
    }
    public static List<RoadGraph.Segment> fit(RoadGraph.Segment draft,LaneJunctions.Target from,LaneJunctions.Target to,List<Point3> via,Survey survey){
        return fitLegacy(draft,from,to,via,survey);
    }
    /** Historical grade-fitting callers supply tangent references, not necessarily lane-centre sockets. */
    private static List<RoadGraph.Segment> fitLegacy(RoadGraph.Segment draft,LaneJunctions.Target from,LaneJunctions.Target to,List<Point3> via,Survey survey){
        ShortApproach best=null;
        for(double reach:new double[]{.42,.30,.22,.58})try{
            return fit(draft,from,to,List.copyOf(via),!via.isEmpty(),survey,null,RampOptions.DEFAULT,List.of(),reach);
        }catch(ShortApproach ex){if(best==null||ex.deficit<best.deficit)best=ex;}
        throw new RoadEnvelope.Conflict(best.at,best.getMessage());
    }
    /** Explicit ramp modes use real lane sockets, including later crossings of their hosts. */
    public static List<RoadGraph.Segment> fit(RoadGraph.Segment draft,LaneJunctions.Target from,LaneJunctions.Target to,List<Point3> via,RampOptions options,Survey survey){
        options.validate(from,to);
        var family=new LinkedHashMap<UUID,RoadGraph.Segment>();
        for(var target:new LaneJunctions.Target[]{from,to})if(target!=null)family.put(target.host().edge().id(),target.host());
        var hosts=List.copyOf(family.values());
        var faces=new LinkedHashMap<UUID,List<RoadEnvelope.Deck>>();
        for(var host:hosts)faces.computeIfAbsent(host.edge().alignment(),key->new ArrayList<>())
                .addAll(RoadEnvelope.decks(host.ribbon(),host.edge().profile(),host.edge().clearance()));
        // The scalar API has no ceiling. Bound its numerical search using the
        // existing station budget, enough for a separate level at every station.
        double budget=32768*(draft.edge().clearance()+RoadEnvelope.THICKNESS+.25);
        double low=Math.min(draft.start().position().y(),draft.end().position().y()),high=Math.max(draft.start().position().y(),draft.end().position().y());
        for(var p:via){low=Math.min(low,p.y());high=Math.max(high,p.y());}
        final double bottom=low-budget,top=high+budget;
        ClearanceSurvey adapter=(p,r,y)->{
            double floor=survey.minimum(p,r,y);var obstacles=new ArrayList<Obstacle>();
            for(var host:faces.entrySet())for(var face:host.getValue()){
                var h=face.heights(p.x()-r,p.z()-r,p.x()+r,p.z()+r);if(h==null)continue;
                obstacles.add(new Obstacle(h[0]-face.thickness()-draft.edge().clearance()-.25,
                        h[1]+face.clearance()+RoadEnvelope.THICKNESS+.25,host.getKey(),"接入主路",face));
            }
            return new Clearance(Math.max(bottom,floor),Math.max(top,floor+budget),Double.NEGATIVE_INFINITY,true,obstacles);
        };
        if(!via.isEmpty()||from!=null&&!RampOptions.outer(from)||to!=null&&!RampOptions.outer(to))
            return fitClearance(draft,from,to,via,options,adapter,hosts).segments();
        var choices=new ArrayList<>(automaticPlans(draft,from,to,options.connection()));
        var preferred=preferredPlan(draft,from,to,options.connection());choices.remove(preferred);choices.add(0,preferred);
        IllegalArgumentException first=null;var planSurvey=new PlanSurvey(draft,from,to);
        for(var candidate:choices)try{
            if(!planSurvey.clearSpatial(candidate.curves()))continue;
            return fitClearancePlan(draft,from,to,List.of(),false,options,adapter,hosts,new InnerPlan(candidate.curves(),false,false)).segments();
        }catch(IllegalArgumentException blocked){if(first==null)first=blocked;}
        if(first!=null)throw first;
        throw new IllegalArgumentException("所选接点之间没有可用的"+options.connection().label());
    }
    /** Survey complete free-height intervals, including the underside of every crossing deck. */
    public static Routed fitClearance(RoadGraph.Segment draft,LaneJunctions.Target from,LaneJunctions.Target to,List<Point3> via,RampOptions options,ClearanceSurvey survey){
        return fitClearance(draft,from,to,via,options,survey,List.of());
    }
    public static Routed fitClearance(RoadGraph.Segment draft,LaneJunctions.Target from,LaneJunctions.Target to,List<Point3> via,RampOptions options,ClearanceSurvey survey,Collection<RoadGraph.Segment> hosts){
        options.validate(from,to);boolean authored=!via.isEmpty();IllegalArgumentException first=null;
        boolean innerStart=from!=null&&!RampOptions.outer(from)&&(options.exit()==RampOptions.Exit.KEEP_LANE||options.exit()==RampOptions.Exit.DROP_LANE);
        boolean innerEnd=to!=null&&!RampOptions.outer(to)&&options.entry()==RampOptions.Entry.MERGE_LANE;
        if(innerStart||innerEnd)return fitInnerClearance(draft,from,to,via,options,survey,hosts,innerStart,innerEnd);
        if(authored)return fitClearancePlan(draft,from,to,via,true,options,survey,hosts);
        var planSurvey=new PlanSurvey(draft,from,to);
        for(var candidate:automaticPlans(draft,from,to,options.connection())){
            try{
                if(!planSurvey.clearSpatial(candidate.curves()))continue;
                return fitClearancePlan(draft,from,to,List.of(),false,options,survey,hosts,new InnerPlan(candidate.curves(),false,false));
            }catch(IllegalArgumentException blocked){if(first==null||!(first instanceof RoadEnvelope.Conflict))first=blocked;}
        }
        if(first!=null)throw first;
        throw new RoadEnvelope.Conflict(draft.start().position(),"所有自动连接方案均与路面或净空冲突，请调整车道接点");
    }
    private record InnerPlan(List<RoadCurve> curves,boolean departure,boolean arrival,boolean edited){
        InnerPlan(List<RoadCurve> curves,boolean departure,boolean arrival){this(curves,departure,arrival,false);}
    }
    /** The editor retains the actual cubic plan. Only deliberately inserted handles are height locks. */
    public static Routed fitEditedClearance(RoadGraph.Segment draft,LaneJunctions.Target from,LaneJunctions.Target to,
            List<Point3> controls,List<RoadCurve> curves,RampOptions options,ClearanceSurvey survey,Collection<RoadGraph.Segment> hosts){
        options.validate(from,to);
        if(curves.isEmpty()||curves.size()>1024||controls.isEmpty()||controls.size()>254)
            throw new IllegalArgumentException("匝道编辑曲线或控制点数量无效");
        if(curves.get(0).start().distance(draft.start().position())>1e-6
                ||curves.get(curves.size()-1).end().distance(draft.end().position())>1e-6)
            throw new IllegalArgumentException("匝道接点已改变，请重新生成曲线后编辑");
        var joints=new ArrayList<Point3>();double budget=0;
        for(int i=0;i<curves.size();i++){
            var c=curves.get(i);
            if(i>0){
                if(curves.get(i-1).end().distance(c.start())>1e-6)throw new IllegalArgumentException("匝道编辑曲线未连续连接");
                joints.add(c.start());
            }
            double length=c.start().distance(c.out())+c.out().distance(c.in())+c.in().distance(c.end());
            if(length<1e-7)throw new IllegalArgumentException("匝道编辑曲线包含重合段");
            budget+=length;
            if(budget>16384)throw new IllegalArgumentException("匝道路径过长，请分段绘制");
        }
        int after=0;
        for(var point:controls){
            while(after<joints.size()&&joints.get(after).distance(point)>1e-6)after++;
            if(after==joints.size())throw new IllegalArgumentException("匝道控制点未位于编辑曲线上");
            after++;
        }
        for(boolean end:new boolean[]{false,true}){
            var target=end?to:from;if(target==null)continue;
            var c=curves.get(end?curves.size()-1:0);var direction=end?c.end().sub(c.in()):c.out().sub(c.start());
            double size=Math.hypot(direction.x(),direction.z());var expected=tangent(target);
            if(size<1e-9||(direction.x()*expected.x()+direction.z()*expected.z())/size<1-1e-6)
                throw new IllegalArgumentException("匝道端部方向须与所选车道相切");
        }
        boolean departure=from!=null&&!RampOptions.outer(from)&&(options.exit()==RampOptions.Exit.KEEP_LANE||options.exit()==RampOptions.Exit.DROP_LANE);
        boolean arrival=to!=null&&!RampOptions.outer(to)&&options.entry()==RampOptions.Entry.MERGE_LANE;
        return fitClearancePlan(draft,from,to,List.copyOf(controls),true,options,survey,hostFamily(from,to,hosts),
                new InnerPlan(List.copyOf(curves),departure,arrival,true));
    }
    private static Routed fitInnerClearance(RoadGraph.Segment draft,LaneJunctions.Target from,LaneJunctions.Target to,List<Point3> via,RampOptions options,
            ClearanceSurvey survey,Collection<RoadGraph.Segment> hosts,boolean departure,boolean arrival){
        var family=hostFamily(from,to,hosts);
        if(!via.isEmpty()){
            var plan=balancedHandles(alignInnerTangents(metricTangents(planCurves(draft,from,to,via,.42)),from,to,family,departure,arrival));
            return fitClearancePlan(draft,from,to,via,true,options,survey,family,new InnerPlan(plan,departure,arrival));
        }
        IllegalArgumentException first=null;
        double[] directions=draft.edge().structure().excavated()?new double[]{-1,1}:new double[]{1,-1};
        for(double startSign:departure?directions:new double[]{0})for(double endSign:arrival?directions:new double[]{0}){
            var head=departure?innerGuide(from,family,false,startSign,draft):List.<RoadCurve>of();
            var foot=arrival?innerGuide(to,family,true,endSign,draft):List.<RoadCurve>of();
            var a=head.isEmpty()?draft.start().position():head.get(head.size()-1).end();
            var b=foot.isEmpty()?draft.end().position():foot.get(0).start();
            var center=draft.reshaped(draft.start().moved(a),draft.end().moved(b),draft.edge().out().add(a.sub(draft.start().position())),draft.edge().in().add(b.sub(draft.end().position())));
            var planSurvey=new PlanSurvey(center,from,to);
            var chord=b.sub(a);var outgoing=head.isEmpty()?(from==null?chord:tangent(from)):head.get(head.size()-1).tangent(1);
            var incoming=foot.isEmpty()?(to==null?chord:tangent(to)):foot.get(0).tangent(0);
            for(var candidate:RampPlanGeometry.candidates(a,b,outgoing,incoming,draft.edge().profile().width(),outsideSign(from),outsideSign(to),options.connection())){
                var middle=candidate.curves();
                if(!planSurvey.clearSpatial(middle))continue;
                var plan=new ArrayList<RoadCurve>();plan.addAll(head);plan.addAll(middle);plan.addAll(foot);
                try{return fitClearancePlan(draft,from,to,List.of(),false,options,survey,family,new InnerPlan(List.copyOf(plan),departure,arrival));}
                catch(IllegalArgumentException blocked){if(first==null)first=blocked;}
            }
        }
        if(first!=null)throw first;
        throw new RoadEnvelope.Conflict(draft.start().position(),"内侧车道的升降接入段没有可用净空，请调整接点或明确控制点");
    }
    private static List<RoadGraph.Segment> hostFamily(LaneJunctions.Target from,LaneJunctions.Target to,Collection<RoadGraph.Segment> hosts){
        var family=new LinkedHashMap<UUID,RoadGraph.Segment>();for(var host:hosts)family.put(host.edge().id(),host);
        for(var target:new LaneJunctions.Target[]{from,to})if(target!=null)family.put(target.host().edge().id(),target.host());return List.copyOf(family.values());
    }
    private static List<RoadCurve> innerGuide(LaneJunctions.Target target,Collection<RoadGraph.Segment> hosts,boolean arrival,double sign,RoadGraph.Segment draft){
        double gap=(sign>0?target.host().edge().clearance():draft.edge().clearance())+RoadEnvelope.THICKNESS+.25;
        var sampled=LaneTransfers.guide(target,arrival,hosts,Math.max(24,gap/SUGGESTED_GRADE+draft.edge().profile().width()*2));
        if(sampled.size()<2)throw new RoadEnvelope.Conflict(arrival?draft.end().position():draft.start().position(),"内侧车道接点没有可用的沿车道升降引段");
        var ground=new ArrayList<Point3>();ground.add(sampled.get(0));
        for(int i=1;i+1<sampled.size();i++){
            var a=sampled.get(i).sub(ground.get(ground.size()-1));var b=sampled.get(i+1).sub(sampled.get(i));
            double scale=Math.max(1e-12,a.distance(new Point3(0,0,0))*b.distance(new Point3(0,0,0)));
            double turn=Math.sqrt(Math.pow(a.y()*b.z()-a.z()*b.y(),2)+Math.pow(a.z()*b.x()-a.x()*b.z(),2)+Math.pow(a.x()*b.y()-a.y()*b.x(),2));
            if(turn/scale>1e-8||a.x()*b.x()+a.y()*b.y()+a.z()*b.z()<0)ground.add(sampled.get(i));
        }
        ground.add(sampled.get(sampled.size()-1));
        double total=0;for(int i=1;i<ground.size();i++)total+=ground.get(i).distance(ground.get(i-1));
        var points=new ArrayList<Point3>();double used=0;
        for(int i=0;i<ground.size();i++){
            if(i>0)used+=ground.get(i).distance(ground.get(i-1));var p=ground.get(i);double t=used/Math.max(1e-9,total);
            points.add(height(p,p.y()+sign*gap*(3*t*t-2*t*t*t)));
        }
        if(arrival)Collections.reverse(points);
        var curves=new ArrayList<>(ThroughRoute.curves(points.get(0),points.subList(1,points.size()-1),points.get(points.size()-1)));
        var first=curves.get(0);var last=curves.get(curves.size()-1);double slope=tangent(target).y();
        curves.set(0,new RoadCurve(first.start(),height(first.out(),first.start().y()+slope*Math.hypot(first.out().x()-first.start().x(),first.out().z()-first.start().z())),first.in(),first.end()));
        last=curves.get(curves.size()-1);
        curves.set(curves.size()-1,new RoadCurve(last.start(),last.out(),height(last.in(),last.end().y()-slope*Math.hypot(last.end().x()-last.in().x(),last.end().z()-last.in().z())),last.end()));
        return List.copyOf(curves);
    }
    private static List<RoadCurve> alignInnerTangents(List<RoadCurve> input,LaneJunctions.Target from,LaneJunctions.Target to,Collection<RoadGraph.Segment> hosts,boolean departure,boolean arrival){
        var plan=new ArrayList<>(input);
        for(boolean end:new boolean[]{false,true}){
            if(end?!arrival:!departure)continue;var target=end?to:from;
            for(int step=0;step<plan.size();step++){
                int i=end?plan.size()-1-step:step;var c=plan.get(i);var entry=end?c.end():c.start();var exit=end?c.start():c.end();
                var direction=laneDirection(entry,target,hosts);if(direction==null)break;
                var out=c.out();var in=c.in();
                if(end)in=height(c.end().sub(direction.mul(Math.hypot(c.end().x()-in.x(),c.end().z()-in.z()))),in.y());
                else out=height(c.start().add(direction.mul(Math.hypot(out.x()-c.start().x(),out.z()-c.start().z()))),out.y());
                var next=laneDirection(exit,target,hosts);
                if(next!=null){
                    if(end)out=height(c.start().add(next.mul(Math.hypot(out.x()-c.start().x(),out.z()-c.start().z()))),out.y());
                    else in=height(c.end().sub(next.mul(Math.hypot(c.end().x()-in.x(),c.end().z()-in.z()))),in.y());
                }
                plan.set(i,new RoadCurve(c.start(),out,in,c.end()));if(next==null)break;
            }
        }
        return List.copyOf(plan);
    }
    /** Height-fitting nodes may be centimetres apart next to a long bend.
     * Keep their tangent directions, but do not let adjacent handle lengths
     * consume the short chord and fold its finite-width pavement. */
    private static List<RoadCurve> metricTangents(List<RoadCurve> input){
        var result=new ArrayList<>(input);
        for(int i=1;i<result.size();i++){
            var before=result.get(i-1);var after=result.get(i);var p=after.start();
            var a=p.sub(before.start());var b=after.end().sub(p);double first=Math.hypot(a.x(),a.z()),second=Math.hypot(b.x(),b.z());
            if(first<1e-9||second<1e-9)continue;
            var direction=a.mul(second/first).add(b.mul(first/second));double size=Math.hypot(direction.x(),direction.z());
            if(size<1e-9)continue;direction=direction.mul(1/size);
            double in=Math.hypot(p.x()-before.in().x(),p.z()-before.in().z()),out=Math.hypot(after.out().x()-p.x(),after.out().z()-p.z());
            result.set(i-1,new RoadCurve(before.start(),before.out(),height(p.sub(direction.mul(in)),before.in().y()),p));
            result.set(i,new RoadCurve(p,height(p.add(direction.mul(out)),after.out().y()),after.in(),after.end()));
        }
        return List.copyOf(result);
    }
    private static List<RoadCurve> balancedHandles(List<RoadCurve> input){
        var result=new ArrayList<RoadCurve>();
        for(var c:input){
            double limit=Math.hypot(c.end().x()-c.start().x(),c.end().z()-c.start().z())/3;
            double out=Math.hypot(c.out().x()-c.start().x(),c.out().z()-c.start().z()),in=Math.hypot(c.end().x()-c.in().x(),c.end().z()-c.in().z());
            result.add(new RoadCurve(c.start(),out>limit?c.start().mix(c.out(),limit/out):c.out(),in>limit?c.end().mix(c.in(),limit/in):c.in(),c.end()));
        }
        return List.copyOf(result);
    }
    private static Point3 laneDirection(Point3 p,LaneJunctions.Target target,Collection<RoadGraph.Segment> hosts){
        for(var host:hosts)if(host.edge().alignment().equals(target.host().edge().alignment())){
            var lane=LaneTapers.lanes(host.edge().profile()).stream().filter(l->l.id().equals(target.lane().id())).findFirst().orElse(null);if(lane==null)continue;
            var rows=host.ribbon().stations();for(int i=1;i<rows.size();i++){
                var a=rows.get(i-1).at(lane.center());var b=rows.get(i).at(lane.center());double dx=b.x()-a.x(),dz=b.z()-a.z(),square=dx*dx+dz*dz;
                if(square<1e-12)continue;double u=((p.x()-a.x())*dx+(p.z()-a.z())*dz)/square;if(u< -1e-7||u>1+1e-7)continue;
                if(Math.hypot(p.x()-a.x()-dx*u,p.z()-a.z()-dz*u)>1e-6)continue;
                double flow=lane.flow()==CrossSection.Flow.FORWARD?1:-1;return new Point3(dx,0,dz).mul(flow/Math.sqrt(square));
            }
        }
        return null;
    }
    private static Routed fitClearancePlan(RoadGraph.Segment draft,LaneJunctions.Target from,LaneJunctions.Target to,List<Point3> controls,boolean authored,RampOptions options,ClearanceSurvey survey,Collection<RoadGraph.Segment> hosts){
        return fitClearancePlan(draft,from,to,controls,authored,options,survey,hosts,null);
    }
    private static Routed fitClearancePlan(RoadGraph.Segment draft,LaneJunctions.Target from,LaneJunctions.Target to,List<Point3> controls,boolean authored,RampOptions options,ClearanceSurvey survey,Collection<RoadGraph.Segment> hosts,InnerPlan inner){
        IllegalArgumentException first=null;
        var transfers=inner==null?Map.<UUID,List<RoadEnvelope.Deck>>of():transfers(CircularRoute.segments(draft,inner.curves()),from,to,hosts,inner);
        for(double reach:inner==null?new double[]{.42,.30,.22,.58}:new double[]{.42}){
            var required=new HashSet<RoadEnvelope.Deck>();
            while(true)try{
                var contacts=new LinkedHashMap<ContactSource,Obstacle>();
                ClearanceSurvey collecting=(p,r,y)->{var space=survey.sample(p,r,y);for(var obstacle:space.obstacles())if(obstacle.face()!=null)contacts.put(new ContactSource(obstacle.face(),obstacle.pavement()),obstacle);return transferred(space,p,r,transfers,required);};
                var route=fit(draft,from,to,controls,authored,null,collecting,options,hosts,reach,required,contacts,inner);
                var handles=new ArrayList<Point3>();
                if(!authored)for(int i=0;i+1<route.size();i++){
                    var p=route.get(i).end().position();if(handles.isEmpty()||handles.get(handles.size()-1).distance(p)>1e-7)handles.add(p);
                }
                return new Routed(route,handles);
            }catch(FinalContact blocked){
                // The committed cubic pieces use their own exact end tangents and
                // adaptive samples. Keep a discovered edge facet in the next solve
                // even if the coarser planning ribbon narrowly missed it.
                if(required.add(blocked.face))continue;
                if(first==null)first=new RoadEnvelope.Conflict(blocked.at,blocked.getMessage());break;
            }catch(IllegalArgumentException blocked){if(first==null)first=blocked;break;}
        }
        if(first instanceof ShortApproach shortApproach)throw new RoadEnvelope.Conflict(shortApproach.at,shortApproach.getMessage());
        throw first;
    }
    private static Map<UUID,List<RoadEnvelope.Deck>> transfers(List<RoadGraph.Segment> route,LaneJunctions.Target from,LaneJunctions.Target to,Collection<RoadGraph.Segment> hosts,InnerPlan inner){
        var family=hostFamily(from,to,hosts);var alignments=new HashMap<UUID,UUID>();for(var host:family)alignments.put(host.edge().id(),host.edge().alignment());
        var result=new HashMap<UUID,List<RoadEnvelope.Deck>>();
        for(boolean arrival:new boolean[]{false,true}){
            if(arrival?!inner.arrival():!inner.departure())continue;
            LaneTransfers.plan(route,arrival?to:from,arrival,family).forEach((id,faces)->result.computeIfAbsent(alignments.get(id),k->new ArrayList<>()).addAll(faces));
        }
        return result;
    }
    private static Clearance transferred(Clearance raw,Point3 point,double radius,Map<UUID,List<RoadEnvelope.Deck>> transfers,Set<RoadEnvelope.Deck> required){
        if(transfers.isEmpty())return raw;var obstacles=new ArrayList<Obstacle>();
        for(var obstacle:raw.obstacles()){
            var masks=obstacle.pavement()==null?null:transfers.get(obstacle.pavement());
            if(masks==null||obstacle.face()==null){obstacles.add(obstacle);continue;}
            var original=obstacle.face();var old=original.heights(point.x()-radius,point.z()-radius,point.x()+radius,point.z()+radius);
            if(old==null)continue;
            for(var face:LaneTransfers.clip(List.of(original),masks)){
                var h=face.heights(point.x()-radius,point.z()-radius,point.x()+radius,point.z()+radius);if(h==null)continue;
                if(required.contains(original))required.add(face);
                obstacles.add(new Obstacle(h[0]+obstacle.below()-old[0],h[1]+obstacle.above()-old[1],obstacle.pavement(),obstacle.label(),face));
            }
        }
        return new Clearance(raw.minY(),raw.maxY(),raw.terrainFloor(),raw.excavatable(),obstacles);
    }
    private static final class FinalContact extends IllegalArgumentException {
        final RoadEnvelope.Deck face;final Point3 at;
        FinalContact(RoadEnvelope.Deck face,RoadEnvelope.Violation issue,String label){super(label+issue.message());this.face=face;at=issue.at();}
    }
    /** Coincident geometry can belong to different roads; mouth permission belongs to its source. */
    private record ContactSource(RoadEnvelope.Deck face,UUID pavement){}
    /** Informational subdivision points; never promote these to authored control points. */
    public static List<Point3> automaticVia(RoadGraph.Segment draft,LaneJunctions.Target from,LaneJunctions.Target to,RampOptions.Connection mode){
        return preferredPlan(draft,from,to,mode).internalPoints();
    }
    private record AutomaticKey(Point3 a,Point3 b,LaneJunctions.Target from,LaneJunctions.Target to,double width,RampOptions.Connection mode){}
    private static final ThreadLocal<LinkedHashMap<AutomaticKey,List<RampPlanGeometry.Candidate>>> AUTOMATIC=ThreadLocal.withInitial(()->new LinkedHashMap<>(16,.75f,true){
        @Override protected boolean removeEldestEntry(Map.Entry<AutomaticKey,List<RampPlanGeometry.Candidate>> entry){return size()>32;}
    });
    private static List<RampPlanGeometry.Candidate> automaticPlans(RoadGraph.Segment draft,LaneJunctions.Target from,LaneJunctions.Target to,RampOptions.Connection mode){
        var key=new AutomaticKey(draft.start().position(),draft.end().position(),from,to,draft.edge().profile().width(),mode);
        return AUTOMATIC.get().computeIfAbsent(key,k->RampPlanGeometry.candidates(draft,from,to,mode));
    }
    private static RampPlanGeometry.Candidate preferredPlan(RoadGraph.Segment draft,LaneJunctions.Target from,LaneJunctions.Target to,RampOptions.Connection mode){
        var survey=new PlanSurvey(draft,from,to);var choices=automaticPlans(draft,from,to,mode);
        // Keep the same mode priority as fitClearance. A later host or self
        // crossing is resolved by the vertical solver; preferring every fully
        // clear plan first made directional and outward modes select the same
        // distant outward detour despite valid, distinct leading candidates.
        for(var choice:choices)if(survey.clearSpatial(choice.curves()))return choice;
        throw new IllegalArgumentException("所选接点之间没有可用的"+mode.label()+"，请调整接点或控制点");
    }
    private static int outsideSign(LaneJunctions.Target target){
        if(target==null||target.host().edge().profile().roadClass()==CrossSection.RoadClass.RAMP||Math.abs(target.lane().center())<1e-7)return 0;
        return RampOptions.outerSide(target.host().edge().profile(),target.lane())*(target.lane().flow()==CrossSection.Flow.REVERSE?-1:1);
    }
    private static final class PlanSurvey {
        final RoadGraph.Segment draft;final LaneJunctions.Target from,to;
        final Map<UUID,List<RoadEnvelope.Deck>> hosts=new HashMap<>();
        PlanSurvey(RoadGraph.Segment draft,LaneJunctions.Target from,LaneJunctions.Target to){
            this.draft=draft;this.from=from;this.to=to;
            for(var target:new LaneJunctions.Target[]{from,to})if(target!=null)hosts.computeIfAbsent(target.host().edge().id(),id->
                    RoadEnvelope.decks(target.host().ribbon(),target.host().edge().profile().width(),0));
        }
        boolean clearSpatial(List<RoadCurve> curves){
            // The first/last shared mouth must leave and enter on the chosen
            // carriageway side. Crossings after leaving that contact region can
            // still be separated by the vertical solver.
            var path=CircularRoute.ribbon(curves);var faces=RoadEnvelope.decks(path,draft.edge().profile().width(),0);
            for(var curve:curves){
                var local=RoadEnvelope.decks(RoadRibbon.of(curve,true,true),draft.edge().profile().width(),0);
                if(overlapsItself(local))return false;
            }
            for(var entry:hosts.entrySet()){
                int strips=path.stations().size()-1;var hit=new boolean[strips];
                for(var face:faces)for(var host:entry.getValue())if(RoadEnvelope.hasArea(RoadEnvelope.overlap(face,host))){hit[face.strip()-1]=true;break;}
                boolean starts=from!=null&&from.host().edge().id().equals(entry.getKey());
                boolean ends=to!=null&&to.host().edge().id().equals(entry.getKey());
                int first=0,last=strips;
                if(starts)while(first<strips&&hit[first])first++;
                if(ends)while(last>0&&hit[last-1])last--;
                if(starts&&ends&&first>=last)return false;
                if(starts&&!outsideMouth(path,from,0,first,draft.start().position()))return false;
                if(ends&&!outsideMouth(path,to,last,strips,draft.end().position()))return false;
            }
            return true;
        }
        private boolean overlapsItself(List<RoadEnvelope.Deck> faces){
            var index=new DeckClipIndex(faces);var seen=Collections.newSetFromMap(new IdentityHashMap<RoadEnvelope.Deck,Boolean>());
            var candidates=new ArrayList<RoadEnvelope.Deck>();
            for(var face:faces){
                candidates.clear();index.collect(face.a(),face.b(),face.c(),face.c(),candidates);
                for(var other:candidates)if(seen.contains(other)&&RoadEnvelope.hasArea(RoadEnvelope.overlap(face,other)))return true;
                seen.add(face);
            }
            return false;
        }
        private boolean outsideMouth(RoadRibbon path,LaneJunctions.Target target,int first,int last,Point3 socket){
            if(Math.abs(target.lane().center())<1e-7||target.host().edge().profile().roadClass()==CrossSection.RoadClass.RAMP)return true;
            var host=target.host().ribbon();double side=RampOptions.outerSide(target.host().edge().profile(),target.lane());
            // Multi-lane mouths are aligned by their pavement edge, so their
            // centre can differ from the selected host lane's nominal centre.
            var anchor=host.station(Gantries.project(host,socket));
            double reference=(socket.x()-anchor.center().x())*anchor.rightX()+(socket.z()-anchor.center().z())*anchor.rightZ();
            for(int i=first;i<=last;i++){
                var p=path.stations().get(i).center();var frame=host.station(Gantries.project(host,p));
                double offset=(p.x()-frame.center().x())*frame.rightX()+(p.z()-frame.center().z())*frame.rightZ();
                if((offset-reference)*side<-.025)return false;
            }
            return true;
        }
    }
    private static final class ShortApproach extends IllegalArgumentException {
        final Point3 at;
        final double deficit;
        ShortApproach(Point3 at,double deficit,String reason){
            super(String.format(Locale.ROOT,"%s (%.1f, %.1f, %.1f)",reason,at.x(),at.y(),at.z()));
            this.at=at;this.deficit=deficit;
        }
    }
    private static List<RoadGraph.Segment> fit(RoadGraph.Segment draft,LaneJunctions.Target from,LaneJunctions.Target to,List<Point3> via,boolean authored,Survey survey,ClearanceSurvey space,RampOptions options,Collection<RoadGraph.Segment> hosts,double reach){
        return fit(draft,from,to,via,authored,survey,space,options,hosts,reach,Set.of(),null);
    }
    private static List<RoadGraph.Segment> fit(RoadGraph.Segment draft,LaneJunctions.Target from,LaneJunctions.Target to,List<Point3> via,boolean authored,Survey survey,ClearanceSurvey space,RampOptions options,Collection<RoadGraph.Segment> hosts,double reach,Set<RoadEnvelope.Deck> required,Map<ContactSource,Obstacle> contacts){
        return fit(draft,from,to,via,authored,survey,space,options,hosts,reach,required,contacts,null);
    }
    private static List<RoadGraph.Segment> fit(RoadGraph.Segment draft,LaneJunctions.Target from,LaneJunctions.Target to,List<Point3> via,boolean authored,Survey survey,ClearanceSurvey space,RampOptions options,Collection<RoadGraph.Segment> hosts,double reach,Set<RoadEnvelope.Deck> required,Map<ContactSource,Obstacle> contacts,InnerPlan inner){
        var a=draft.start().position();var b=draft.end().position();
        double distance=Math.hypot(b.x()-a.x(),b.z()-a.z());
        if(!Double.isFinite(distance))throw new IllegalArgumentException("匝道端点坐标无效");
        if(from==null&&to==null)throw new IllegalArgumentException("匝道至少一端须接入机动车道");
        var plan=inner==null?planCurves(draft,from,to,via,reach):inner.curves();
        var points=new ArrayList<Point3>();points.add(a);
        var starts=new TreeMap<Integer,RoadCurve>();
        for(var leg:plan){
            starts.put(points.size()-1,leg);
            double length=leg.start().distance(leg.out())+leg.out().distance(leg.in())+leg.in().distance(leg.end());
            int samples=Math.max(2,(int)Math.ceil(length*1.6));
            if((long)points.size()+samples>32768)throw new IllegalArgumentException("匝道路径过长，请分段绘制");
            for(int j=1;j<=samples;j++)points.add(leg.at((double)j/samples));
        }
        int n=points.size()-1;double[] d=new double[n+1],y=new double[n+1];
        for(int i=0;i<=n;i++){var p=points.get(i);y[i]=p.y();
            if(i>0){var prev=points.get(i-1);d[i]=d[i-1]+Math.hypot(p.x()-prev.x(),p.z()-prev.z());}
        }
        double half=draft.edge().profile().width()/2;
        var footprint=sampledShape(draft,plan,points,starts,from,to,options);
        boolean edited=inner!=null&&inner.edited();
        var originalY=y.clone();
        var departure=inner!=null&&inner.departure()?null:Mouth.of(from,hosts,from==null?null:RampSections.mouthExtension(from.host().edge().profile(),from.lane().id(),options,true,draft.edge().profile()));
        var arrival=inner!=null&&inner.arrival()?null:Mouth.of(to,hosts,to==null?null:RampSections.mouthExtension(to.host().edge().profile(),to.lane().id(),options,false,draft.edge().profile()));
        if(space!=null){
            if(departure!=null)departure=departure.attachedTo(footprint,half*2,a);
            if(arrival!=null)arrival=arrival.attachedTo(footprint,half*2,b);
        }
        // During forced placement pin just the real contacts and authored
        // controls. A host can occupy the entire interior of the ramp.
        boolean forced=ForceBuild.enabled();
        int lead=0,tail=n;
        while(!forced&&departure!=null&&lead<n&&departure.touches(footprint.stations().get(lead+1),half))lead++;
        while(!forced&&arrival!=null&&tail>0&&arrival.touches(footprint.stations().get(tail-1),half))tail--;
        if(lead>=tail)throw new ShortApproach(points.get((lead+tail)/2),Double.POSITIVE_INFINITY,"两端接入区重叠，请移远车道接点");
        // A slope must start at a cross section that has already cleared the host pavement.
        if(!forced&&!edited&&tail-lead>2){if(departure!=null)lead++;if(arrival!=null)tail--;}
        if(departure!=null)for(int i=0;i<=lead;i++)y[i]=departure.floor(points.get(i));
        if(arrival!=null)for(int i=tail;i<=n;i++)y[i]=arrival.floor(points.get(i));
        y[0]=a.y();y[n]=b.y();
        var anchors=new TreeSet<Integer>();anchors.add(lead);anchors.add(tail);
        var authoredIndices=new HashSet<Integer>();
        if(authored)for(int index:starts.keySet())
            if(!edited||via.stream().anyMatch(point->point.distance(points.get(index))<=1e-6))authoredIndices.add(index);
        for(int index:authoredIndices)if(index>lead&&index<tail)anchors.add(index);
        for(int index:authoredIndices)if(index>0&&(index<=lead||index>=tail)){
            double desired=points.get(index).y(),difference=Math.abs(y[index]-desired);
            if(difference>1e-6)throw new ShortApproach(points.get(index),difference,"控制点位于主路接入区内，请移到分离后的匝道上");
            y[index]=desired;
        }
        if(draft.edge().structure().excavated()&&!authored){
            double depth=draft.edge().structure()==RoadGraph.Structure.OPEN_CUT?4:RoadCut.COVER+.5;
            for(int i=lead+1;i<tail;i++){
                double t=(d[i]-d[lead])/(d[tail]-d[lead]);
                y[i]-=depth*Math.pow(Math.sin(Math.PI*t),2);
            }
        }
        var locked=y.clone();
        // Inserting an edit handle is a subdivision, not a request to reshape the road.
        // Keep a legal cubic exactly, including its original vertical handles. Survey and
        // final triangle checks still run; a blocked plan goes through the normal solver.
        if(edited&&space!=null){
            boolean unchanged=true;for(int i=0;i<=n;i++)if(Math.abs(originalY[i]-y[i])>1e-6){unchanged=false;break;}
            if(unchanged){
                var exact=RampSections.shoulderTapers(CircularRoute.segments(draft,plan),from,to,options);
                var permitted=new HashMap<RoadEnvelope.Deck,MouthPatch>();
                exactMouth(exact,from,departure,false,permitted);exactMouth(exact,to,arrival,true,permitted);
                boolean feasible=RampClearance.preferredLimitsFeasible(draft,points,footprint,d,y,lead,tail,anchors,true,from,to,space,required);
                if(feasible){
                    // Only coincident triangles in the first continuous mouth are removed
                    // from the survey. Later crossings remain subject to normal clearance.
                    try{
                        if(contacts!=null)verifyOutput(exact,new ArrayList<>(Collections.nCopies(exact.size(),null)),contacts,transfers(exact,from,to,hosts,inner),permitted);
                        return exact;
                    }catch(FinalContact blocked){required.add(blocked.face);}
                }
            }
        }
        if(!forced&&edited&&tail-lead>2){
            // A changed height needs the same fully cleared cross-section as an
            // automatic fit. Keep the unpadded mouth only for exact subdivision.
            anchors.remove(lead);anchors.remove(tail);
            if(departure!=null){lead++;for(int i=0;i<=lead;i++)y[i]=departure.floor(points.get(i));}
            if(arrival!=null){tail--;for(int i=tail;i<=n;i++)y[i]=arrival.floor(points.get(i));}
            y[0]=a.y();y[n]=b.y();anchors.add(lead);anchors.add(tail);
            for(int index:authoredIndices){
                if(index>lead&&index<tail)anchors.add(index);
                else if(index>0){
                    double difference=Math.abs(y[index]-points.get(index).y());
                    if(difference>1e-6)throw new ShortApproach(points.get(index),difference,"控制点位于主路接入区内，请移到分离后的匝道上");
                    y[index]=points.get(index).y();
                }
            }
            locked=y.clone();
        }
        if(space!=null)y=RampClearance.solve(draft,points,footprint,d,y,lead,tail,anchors,authored,from,to,space,required);
        else if(!forced) {
        // Clearance remains mandatory. The usual 15% grade is a shaping preference,
        // so a short but otherwise valid connection is allowed to use a steeper ramp.
        double grade=Math.max(SUGGESTED_GRADE,Math.abs(y[tail]-y[lead])/(d[tail]-d[lead]));
        for(int i=0;i<=n;i++){
            var p=points.get(i);double minimum=survey.minimum(p,half+.25,y[i]);
            if(i<=lead||i>=tail||authored&&anchors.contains(i)){
                if(minimum>locked[i]+.015)
                    throw new ShortApproach(height(p,locked[i]),minimum-locked[i],
                            String.format(Locale.ROOT,"接入区内净空不足，要求路面达到 Y %.2f",minimum));
                continue;
            }
            y[i]=Math.max(y[i],minimum);
            grade=Math.max(grade,Math.max((y[i]-y[lead])/(d[i]-d[lead]),(y[i]-y[tail])/(d[tail]-d[i])));
        }
        int anchor=lead;
        for(int finish:anchors.tailSet(lead,false)){
            double localGrade=Math.max(grade,Math.abs(y[finish]-y[anchor])/Math.max(1e-6,d[finish]-d[anchor]));
            for(int i=anchor+1;i<finish;i++)localGrade=Math.max(localGrade,Math.max((y[i]-y[anchor])/(d[i]-d[anchor]),(y[i]-y[finish])/(d[finish]-d[i])));
            for(int i=anchor+1;i<finish;i++)y[i]=Math.max(y[i],y[i-1]-localGrade*(d[i]-d[i-1]));
            for(int i=finish-1;i>anchor;i--)y[i]=Math.max(y[i],y[i+1]-localGrade*(d[i+1]-d[i]));
            anchor=finish;
        }
        }
        var ticks=new TreeSet<Integer>();ticks.addAll(starts.keySet());ticks.add(lead);ticks.add(tail);ticks.add(n);
        var pending=new ArrayDeque<int[]>();
        int previous=0;for(var tick:ticks.tailSet(0,false)){pending.add(new int[]{previous,tick});previous=tick;}
        while(!pending.isEmpty()){
            var range=pending.removeLast();int lo=range[0],hi=range[1],split=-1;double worst=.025;
            for(int i=lo+1;i<hi;i++){
                double u=(double)(i-lo)/(hi-lo),difference=Math.abs(y[i]-(y[lo]+u*(y[hi]-y[lo])));
                if(difference>worst){worst=difference;split=i;}
            }
            if(split>lo){ticks.add(split);pending.add(new int[]{lo,split});pending.add(new int[]{split,hi});}
        }
        var spans=new ArrayList<RoadCurve>();var mouths=new ArrayList<UUID>();int lo=0;
        for(var hi:ticks.tailSet(0,false)){
            var entry=starts.floorEntry(lo);var curve=entry.getValue();int start=entry.getKey();
            var next=starts.higherKey(start);double count=(next==null?n:next)-start;
            double u=(lo-start)/count,v=(hi-start)/count;var p=curve.at(u);var q=curve.at(v);
            var out=p.add(curve.tangent(u).mul((v-u)/3));var in=q.sub(curve.tangent(v).mul((v-u)/3));
            double delta=y[hi]-y[lo];
            var mouth=hi<=lead?departure:lo>=tail?arrival:null;
            mouths.add(mouth==departure&&departure!=null?from.host().edge().alignment():mouth==arrival&&arrival!=null?to.host().edge().alignment():null);
            double outY=mouth==null?y[lo]+delta/3:mouth.floor(out),inY=mouth==null?y[hi]-delta/3:mouth.floor(in);
            if(inner!=null&&inner.departure()&&lo==0)outY=y[lo]+tangent(from).y()*Math.hypot(out.x()-p.x(),out.z()-p.z());
            if(inner!=null&&inner.arrival()&&hi==n)inY=y[hi]-tangent(to).y()*Math.hypot(q.x()-in.x(),q.z()-in.z());
            spans.add(new RoadCurve(height(p,y[lo]),height(out,outY),height(in,inY),height(q,y[hi])));lo=hi;
        }
        if(space!=null&&!authored){
            var editable=new ArrayList<RoadCurve>();var sockets=new ArrayList<UUID>();
            for(int i=0;i<spans.size();i++)editableCuts(spans.get(i),mouths.get(i),editable,sockets,0);
            spans=editable;mouths=sockets;
        }
        var result=RampSections.shoulderTapers(CircularRoute.segments(draft,spans),from,to,options);
        if(contacts!=null){
            // Actual cubic sampling may put a coplanar mouth fragment just
            // beyond a planning station. Authorize only that exact contiguous
            // overlap; a later crossing still needs full physical clearance.
            var permitted=new HashMap<RoadEnvelope.Deck,MouthPatch>();
            exactMouth(result,from,departure,false,permitted);exactMouth(result,to,arrival,true,permitted);
            verifyOutput(result,mouths,contacts,inner==null?Map.of():transfers(result,from,to,hosts,inner),permitted);
        }
        return result;
    }
    /** Sample the same shoulder spans used by the committed road. In particular,
     * a wide emergency shoulder cannot enlarge the throat in clearance alone. */
    private static RoadRibbon sampledShape(RoadGraph.Segment draft,List<RoadCurve> plan,List<Point3> points,
            NavigableMap<Integer,RoadCurve> starts,LaneJunctions.Target from,LaneJunctions.Target to,RampOptions options){
        var raw=RoadRibbon.fromPoints(points);
        var pieces=RampSections.shoulderTapers(CircularRoute.segments(draft,plan),from,to,options);
        if(pieces.stream().allMatch(piece->piece.edge().tapers().isEmpty()))return raw;
        var paths=new TreeMap<Integer,RoadRibbon>();int piece=0;
        for(var index:starts.keySet())paths.put(index,pieces.get(piece++).ribbon());
        var rows=new ArrayList<RoadRibbon.Station>();
        for(int i=0;i<points.size();i++){
            var row=raw.stations().get(i);var path=paths.floorEntry(i).getValue();
            var shaped=path.station(Gantries.project(path,points.get(i)));
            rows.add(new RoadRibbon.Station(row.center(),row.rightX(),row.rightZ(),row.length(),shaped.widthScale(),shaped.widening(),row.crossGrade()));
        }
        return new RoadRibbon(rows);
    }
    private record MouthPatch(RampMouthSurface.Projection geometry,Map<UUID,List<RoadEnvelope.Deck>> sources,
                              Map<UUID,Map<RoadEnvelope.Deck,RoadEnvelope.Deck>> slowPlanes){
        MouthPatch(RoadEnvelope.Deck face){this(new RampMouthSurface.Projection(face),new HashMap<>(),new HashMap<>());}
    }
    private static void exactMouth(List<RoadGraph.Segment> route,LaneJunctions.Target target,Mouth mouth,boolean arrival,
                                   Map<RoadEnvelope.Deck,MouthPatch> permitted){
        if(target==null||mouth==null)return;
        // The chosen lane determines the grade lock, while the physical shared
        // mouth includes the ramp's narrow shoulders on adjacent coplanar paving.
        // Using only the lane strip here turned an unchanged inserted handle into
        // a fictitious crossing and lifted the road by one full clearance level.
        var boundary=new DeckClipIndex(mouth.surface());var near=new ArrayList<RoadEnvelope.Deck>();
        for(int step=0;step<route.size();step++){
            var road=route.get(arrival?route.size()-1-step:step);var path=road.ribbon();
            double leave=RampMouthSurface.firstMouthEnd(path,road.edge().profile().width(),!arrival,mouth.surface());
            double low=arrival&&Double.isFinite(leave)?path.length()-leave:0,high=!arrival&&Double.isFinite(leave)?leave:path.length();
            for(var face:RoadEnvelope.decks(path,road.edge().profile(),road.edge().clearance())){
                near.clear();boundary.collect(face.a(),face.b(),face.c(),face.c(),near);
                if(near.isEmpty())continue;
                var patch=permitted.computeIfAbsent(face,MouthPatch::new);
                var shared=patch.geometry().add(path,near,low,high);
                if(!shared.isEmpty()){
                    var alignment=target.host().edge().alignment();
                    patch.sources().computeIfAbsent(alignment,unused->new ArrayList<>()).addAll(shared);
                    if(!mouth.slowPlanes().isEmpty()){
                        // Most faces belong to one mouth. Share its immutable
                        // provenance map instead of copying the full host mesh.
                        var previous=patch.slowPlanes().putIfAbsent(alignment,mouth.slowPlanes());
                        if(previous!=null&&previous!=mouth.slowPlanes()){
                            var merged=new HashMap<>(previous);merged.putAll(mouth.slowPlanes());patch.slowPlanes().put(alignment,Map.copyOf(merged));
                        }
                    }
                }
            }
            if(Double.isFinite(leave))break;
        }
    }
    /** Keep genuine horizontal bend information in the editable span nodes.
     * De Casteljau subdivision preserves the automatic curve exactly. */
    private static void editableCuts(RoadCurve curve,UUID mouth,List<RoadCurve> curves,List<UUID> mouths,int depth){
        var a=curve.out().sub(curve.start());var b=curve.in().sub(curve.out());var c=curve.end().sub(curve.in());
        double turn=horizontalTurn(a,b)+horizontalTurn(b,c);
        if(turn>Math.PI/12&&depth<12){var split=curve.split(.5);editableCuts(split.first(),mouth,curves,mouths,depth+1);editableCuts(split.second(),mouth,curves,mouths,depth+1);}
        else {curves.add(curve);mouths.add(mouth);}
    }
    private static double horizontalTurn(Point3 a,Point3 b){
        if(Math.hypot(a.x(),a.z())<1e-10||Math.hypot(b.x(),b.z())<1e-10)return 0;
        return Math.abs(Math.atan2(a.x()*b.z()-a.z()*b.x(),a.x()*b.x()+a.z()*b.z()));
    }
    private static void verifyOutput(List<RoadGraph.Segment> route,List<UUID> mouths,Map<ContactSource,Obstacle> contacts,Map<UUID,List<RoadEnvelope.Deck>> transfers){
        verifyOutput(route,mouths,contacts,transfers,Map.of());
    }
    private static void verifyOutput(List<RoadGraph.Segment> route,List<UUID> mouths,Map<ContactSource,Obstacle> contacts,Map<UUID,List<RoadEnvelope.Deck>> transfers,
                                     Map<RoadEnvelope.Deck,MouthPatch> localMouths){
        if (ForceBuild.enabled()) return;
        var clipped=new LinkedHashMap<RoadEnvelope.Deck,List<Obstacle>>();
        for(var obstacle:contacts.values()){
            var masks=obstacle.pavement()==null?null:transfers.get(obstacle.pavement());
            for(var face:masks==null?List.of(obstacle.face()):LaneTransfers.clip(List.of(obstacle.face()),masks))
                clipped.computeIfAbsent(face,unused->new ArrayList<>()).add(obstacle);
        }
        var obstacles=new DeckClipIndex(List.copyOf(clipped.keySet()));var near=new ArrayList<RoadEnvelope.Deck>();var own=new ArrayList<RoadEnvelope.Deck>();
        for(int i=0;i<route.size();i++){
            var road=route.get(i);
            for(var raw:RoadEnvelope.decks(road.ribbon(),road.edge().profile(),road.edge().clearance())){
                var patch=localMouths.get(raw);var sources=patch==null?Map.<UUID,List<RoadEnvelope.Deck>>of():patch.sources();
                // The installed socket projects its shared fragments onto the
                // actual host triangles. Verify those same physical pieces;
                // a diagonal host grade seam need not be coplanar with the raw
                // ramp ribbon, and uncovered pavement must stay unmodified.
                var physical=patch==null?List.of(raw):patch.geometry().faces();
                for(var face:physical){
                    near.clear();obstacles.collect(face.a(),face.b(),face.c(),face.c(),near);
                    for(var deck:near)for(var obstacle:clipped.get(deck)){
                        var masks=obstacle.pavement()==null?null:sources.get(obstacle.pavement());
                        // A shared alignment may return at another level. Only
                        // masks on this particular obstacle plane authorize it.
                        // A marked slow crossing compares only its exact source
                        // face against the motor plane; other raised surfaces
                        // and other owners still require physical clearance.
                        var slowPlanes=patch==null||obstacle.pavement()==null?Map.<RoadEnvelope.Deck,RoadEnvelope.Deck>of():patch.slowPlanes().getOrDefault(obstacle.pavement(),Map.of());
                        var comparison=slowPlanes.getOrDefault(obstacle.face(),deck);
                        var matching=masks==null?List.<RoadEnvelope.Deck>of():masks.stream().filter(mask->RoadEnvelope.coplanarOverlap(mask,comparison)).toList();
                        for(var remaining:matching.isEmpty()?List.of(face):LaneTransfers.clip(List.of(face),matching)){
                            var issue=RoadEnvelope.check(remaining,deck);if(issue!=null)throw new FinalContact(obstacle.face(),issue,obstacle.label()+" ");
                        }
                    }
                    own.add(face);
                }
            }
        }
        var index=new DeckClipIndex(own);var seen=Collections.newSetFromMap(new IdentityHashMap<RoadEnvelope.Deck,Boolean>());
        for(var face:own){near.clear();index.collect(face.a(),face.b(),face.c(),face.c(),near);
            for(var other:near)if(seen.contains(other)){var issue=RoadEnvelope.check(face,other);if(issue!=null)throw new RoadEnvelope.Conflict(issue,"匝道自身 ");}seen.add(face);}
    }
    public static List<RoadCurve> plan(RoadGraph.Segment draft,LaneJunctions.Target from,LaneJunctions.Target to,List<Point3> via,RampOptions.Connection connection){
        return via.isEmpty()?preferredPlan(draft,from,to,connection).curves():List.copyOf(planCurves(draft,from,to,via,.42));
    }
    private static ArrayList<RoadCurve> planCurves(RoadGraph.Segment draft,LaneJunctions.Target from,LaneJunctions.Target to,List<Point3> via,double reach){
        var a=draft.start().position();var b=draft.end().position();
        // Elevation must not change the horizontal knot spacing or handle reach.
        // Fit the plan in XZ, then interpolate the authored heights without
        // overshooting an extremum. The clearance solver can still add a local
        // crossing rise/fall where the actual surrounding decks require it.
        var flat=new ArrayList<Point3>();for(var p:via)flat.add(height(p,0));
        var plan=new ArrayList<>(ThroughRoute.curves(height(a,0),flat,height(b,0)));
        var head=plan.get(0);
        if(from!=null){var p=height(a,0);double length=Math.hypot(a.x()-head.end().x(),a.z()-head.end().z());
            plan.set(0,new RoadCurve(p,height(p.add(tangent(from).mul(length*reach)),0),head.in(),head.end()));}
        var foot=plan.get(plan.size()-1);
        if(to!=null){var p=height(b,0);double length=Math.hypot(b.x()-foot.start().x(),b.z()-foot.start().z());
            plan.set(plan.size()-1,new RoadCurve(foot.start(),foot.out(),height(p.sub(tangent(to).mul(length*reach)),0),p));}
        // Closely spaced authored knots next to a long span need metric tangent
        // weights too. Centripetal handles alone can fold the inner pavement even
        // when those knots came from a perfectly legal generated circular bend.
        plan=new ArrayList<>(balancedHandles(metricTangents(plan)));
        var authored=new ArrayList<Point3>();authored.add(a);authored.addAll(via);authored.add(b);
        int n=plan.size();var run=new double[n];var delta=new double[n];var slope=new double[n+1];
        for(int i=0;i<n;i++){
            run[i]=RoadRibbon.of(plan.get(i),true,true).length();
            if(run[i]<1e-8)throw new IllegalArgumentException("相邻匝道控制点的水平位置重合");
            delta[i]=(authored.get(i+1).y()-authored.get(i).y())/run[i];
        }
        slope[0]=delta[0];slope[n]=delta[n-1];
        for(int i=1;i<n;i++){
            if(delta[i-1]*delta[i]<=0){slope[i]=0;continue;}
            double first=2*run[i]+run[i-1],second=run[i]+2*run[i-1];
            slope[i]=(first+second)/(first/delta[i-1]+second/delta[i]);
        }
        // Keep each cubic's vertical control polygon ordered. Reducing a shared
        // knot slope also preserves the already-limited neighboring segment.
        for(int i=0;i<n;i++){
            var c=plan.get(i);double first=Math.hypot(c.out().x()-c.start().x(),c.out().z()-c.start().z());
            double second=Math.hypot(c.end().x()-c.in().x(),c.end().z()-c.in().z());
            double used=Math.abs(slope[i])*first+Math.abs(slope[i+1])*second;
            double available=Math.abs(authored.get(i+1).y()-authored.get(i).y());
            if(used>available&&used>0){double scale=available/used;slope[i]*=scale;slope[i+1]*=scale;}
        }
        for(int i=0;i<n;i++){
            var c=plan.get(i);double first=Math.hypot(c.out().x()-c.start().x(),c.out().z()-c.start().z());
            double second=Math.hypot(c.end().x()-c.in().x(),c.end().z()-c.in().z());
            plan.set(i,new RoadCurve(authored.get(i),height(c.out(),authored.get(i).y()+slope[i]*first),
                    height(c.in(),authored.get(i+1).y()-slope[i+1]*second),authored.get(i+1)));
        }
        return plan;
    }
    private RampRouting(){}
}
