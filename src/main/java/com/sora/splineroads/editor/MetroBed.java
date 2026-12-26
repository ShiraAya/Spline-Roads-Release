package com.sora.splineroads.editor;

import com.sora.splineroads.graph.ForceBuild;
import com.sora.splineroads.graph.*;
import com.sora.splineroads.RoadCollisionBlocks;
import com.sora.splineroads.editor.TerrainEdits.Delta;
import com.sora.splineroads.editor.TerrainEdits.State;
import static com.sora.splineroads.editor.MetroPlan.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** A real SR railway segment per sampled MTR span. Shared turnout branches
 * occupy one varying-width bed, with both original tracks in its RailPath.
 * Only the cross-section frames are surveyed here. The standard rail material,
 * deck triangles, underside, pillars, physical raster and NBT are SR's own. */
final class MetroBed {
    private MetroBed(){}
    private static final double WIDTH=5, CLEARANCE=5;
    private static final RailFittings BARE=new RailFittings(false,false,false,24,6.5,false,RailFittings.Fence.CONCRETE);
    // Wire and cantilevers fit in the clear metre above the six-block
    // train opening. The platform-facing side of *each* track stays open.
    private static RailFittings fittings(Stop platform){
        boolean island=platform!=null&&platform.island();
        boolean side=platform!=null&&!island;
        return new RailFittings(!island,!side,true,24,6.25,side,RailFittings.Fence.CONCRETE);
    }
    private static boolean raised(MetroPlan plan,Point3 point){
        return point.y()-grade(plan,point)>=2;
    }
    private static final BoundaryMesh.Policy EDGE=new BoundaryMesh.Policy(BoundaryMesh.Mode.AUTO,0,0,"");
    private static final UUID NIL=new UUID(0,0);
    private static UUID key(UUID project,String suffix){
        return UUID.nameUUIDFromBytes(("sr/metro/bed/"+project+"/"+suffix).getBytes(StandardCharsets.UTF_8));
    }
    private static Point3 point(Vec3 p){return new Point3(p.x,p.y,p.z);}
    private static Point3 center(BlockPos p){return new Point3(p.getX()+.5,p.getY(),p.getZ()+.5);}
    private static double axis(double a){return Math.abs(a)<1e-12?0:a;}
    private static Point3 heading(int angle){
        double t=angle*Math.PI/8;return new Point3(axis(Math.cos(t)),0,axis(Math.sin(t)));
    }
    private static double dot(Point3 a,Point3 b){return a.x()*b.x()+a.z()*b.z();}
    private static int grade(MetroPlan plan,Point3 p){
        if(plan.request().corner())return bendGrade(plan.request(),p.x(),p.z());
        var dir=plan.forward();int x=dir.getStepX(),z=dir.getStepZ();
        var stops=plan.request().stops();var a=stops.get(0).surface();
        for(int i=1;i<stops.size();i++){
            var b=stops.get(i).surface();
            double u=(p.x()-a.getX()-.5)*x+(p.z()-a.getZ()-.5)*z;
            int d=(b.getX()-a.getX())*x+(b.getZ()-a.getZ())*z;
            if(u<=0)return a.getY();
            if(u<d)return a.getY()+(int)Math.round(u*(b.getY()-a.getY())/d);
            a=b;
        }
        return a.getY();
    }

    // Project onto both approach axes, clamping the straight tail beyond
    // each station. The same grade drives excavation, supports and survey.
    static int bendGrade(Request r,double x,double z){
        var a=r.stops().get(0).surface();var b=r.stops().get(1).surface();
        var da=r.sites().get(0).forward().getAxis();var db=r.sites().get(1).forward().getAxis();
        double from=Math.max(0,((da==net.minecraft.core.Direction.Axis.X?x:z)-.5-a.get(da))*r.sign(0)-r.length(0)/2-4);
        double to=Math.max(0,(b.get(db)+.5-(db==net.minecraft.core.Direction.Axis.X?x:z))*r.sign(1)-r.length(1)/2-4);
        return a.getY()+(int)Math.round((b.getY()-a.getY())*from/Math.max(1,from+to));
    }
    // End a platform stub exactly on the outer voxel face. A separately
    // purchased link begins at the very same face, never sharing a plate.
    private static Map<BlockPos,Point3> cuts(MetroPlan plan){
        var result=new HashMap<BlockPos,Point3>();var dir=plan.forward();var request=plan.request();
        for(int i=0;i<request.stops().size();i++){
            var stop=request.stops().get(i);
            if(request.mode()==Mode.LINK)dir=request.sites().get(i).forward();
            int half=request.length(i)/2;
            for(int side:new int[]{-1,1})for(int v:new int[]{stop.trackOffset(2),stop.trackOffset(1)}){
                var end=stop.center().relative(dir,side*half).relative(dir.getClockWise(),v);
                var offset=new Point3(side*dir.getStepX()*.5,0,side*dir.getStepZ()*.5);
                result.put(end,offset);result.put(end.relative(dir,side*4),offset);
            }
        }
        return result;
    }
    // Two translated S curves can draw much nearer than their end spacing.
    // Keep each single track centred, narrowing only the affected cross sections.
    // MTR samples are at most .65 m apart. Leave .10 m for chord error and seams.
    private static final class Parallel {
        final Map<Long,List<Vec3>> bins=new HashMap<>();
        private static int bin(double v){return (int)Math.floor(v/8);}
        Parallel(MetroPlan plan,Map<Span,Span> forks){
            for(var s:plan.spans())if(s.kind()==Kind.MAIN&&!forks.containsKey(s))
                for(var p:s.samples())bins.computeIfAbsent(BlockPos.asLong(bin(p.x),s.track(),bin(p.z)),k->new ArrayList<>()).add(p);
        }
        double width(Span s,Point3 p){
            if(s.kind()!=Kind.MAIN)return WIDTH;
            int x=bin(p.x()),z=bin(p.z());double distance=(WIDTH+.10)*(WIDTH+.10);
            for(int i=x-1;i<=x+1;i++)for(int j=z-1;j<=z+1;j++){
                var nearby=bins.get(BlockPos.asLong(i,3-s.track(),j));
                if(nearby!=null)for(var q:nearby){
                    double dx=q.x-p.x(),dz=q.z-p.z();
                    distance=Math.min(distance,dx*dx+dz*dz);
                }
            }
            return Math.sqrt(distance)-.10;
        }
    }
    static List<RoadGraph.Segment> roads(UUID owner,UUID project,MetroPlan plan){
        var output=new ArrayList<RoadGraph.Segment>();var shifts=cuts(plan);
        var ends=new HashMap<BlockPos,Span>();var forks=new IdentityHashMap<Span,Span>();
        for(var s:plan.spans())if(s.kind()==Kind.MAIN)for(var node:List.of(s.from(),s.to())){
            var other=ends.putIfAbsent(node,s);
            if(other!=null&&other.track()!=s.track()){forks.put(s,other);forks.put(other,s);}
        }
        var platforms=new HashMap<BlockPos,Stop>();
        var portals=new HashSet<BlockPos>();
        for(var s:plan.spans())if(s.kind()==Kind.PLATFORM&&!plan.markers()){
            var stop=plan.request().stops().get(s.station());
            if(stop.level()==Level.UNDERGROUND){portals.add(s.from());portals.add(s.to());}
            if(stop.level()==Level.ELEVATED){platforms.put(s.from(),stop);platforms.put(s.to(),stop);}
        }
        var parallel=new Parallel(plan,forks);
        for(var s:plan.spans()){
            // Only the platform rails and their own four-metre aprons
            // touch these nodes. A later link starts beyond the apron.
            var platform=platforms.getOrDefault(s.from(),platforms.get(s.to()));
            if(s.kind()==Kind.PLATFORM&&platform==null||forks.containsKey(s)&&s.track()==2)continue;
            var peer=forks.get(s);
            var a=track(s);var tracks=peer==null?List.of(a):List.of(a,track(peer));
            var ids=tracks.stream().flatMap(t->t.sources().stream()).toList();
            int n=a.points().size()-1;var start=heading(s.angle1());var finish=heading(s.angle2()).mul(-1);
            var centers=new ArrayList<Point3>();double[] widths=new double[n+1];
            for(int i=0;i<=n;i++){
                var p=a.points().get(i);var q=p;
                if(peer!=null){
                    // The paired route runs the other way. Both covers are
                    // level and mirror-symmetric about the common lead.
                    var opposite=tracks.get(1).points();q=opposite.get(opposite.size()-1-(int)Math.round((opposite.size()-1)*(double)i/n));
                }
                centers.add(peer==null?p:p.mix(q,.5));
                widths[i]=peer==null?parallel.width(s,p):WIDTH+Math.hypot(q.x()-p.x(),q.z()-p.z());
            }
            var path=RoadRibbon.fromPoints(centers);
            // Keep originals (including both endpoints) for railway selection,
            // even when the deck terminates on a half-block ownership cut.
            var capA=center(s.from());var capB=center(s.to());
            if(peer!=null){capA=capA.mix(center(peer.to()),.5);capB=capB.mix(center(peer.from()),.5);}
            if(s.kind()==Kind.ACCESS&&s.from().equals(plan.request().siding())){
                // Keep the complete existing node voxel on the depot side
                // of the cut. Its support along a diagonal is larger than
                // half a metre; an ascending bed would clip the far corner.
                capA=capA.add(start.mul(.5*(Math.abs(start.x())+Math.abs(start.z()))));
            }
            if(shifts.containsKey(s.from()))capA=capA.add(shifts.get(s.from()));
            if(shifts.containsKey(s.to()))capB=capB.add(shifts.get(s.to()));
            // Limit each work piece to a few chunks and retain its exact end
            // frame on both sides. No angle or chord is re-fit at the cut.
            for(int from=0;from<n;){
                int to=n-from<=224?n:from+192;
                // A ramp may continue into a tunnel. End the open-air
                // equipment on a surveyed section, clear of the tunnel roof.
                boolean high=raised(plan,centers.get(from));
                if(peer==null&&platform==null)for(int i=from+1;i<to;i++)
                    if(raised(plan,centers.get(i))!=high&&i>=3&&n-i>=3){to=i;break;}
                var rows=new ArrayList<RoadForm.Row>();
                var first=from==0?capA:centers.get(from);var last=to==n?capB:centers.get(to);
                double width=WIDTH;
                for(int i=from;i<=to;i++){
                    var row=path.stations().get(i);var p=row.center();double rx=row.rightX(),rz=row.rightZ();
                    if(i==0){p=capA;rx=-start.z();rz=start.x();}
                    else if(i==n){p=capB;rx=-finish.z();rz=finish.x();}
                    else if((i<=2&&dot(p.sub(capA),start)<.6)||(i>=n-2&&dot(capB.sub(p),finish)<.6))continue;
                    rows.add(new RoadForm.Row(p.sub(first),rx,rz,widths[i]));width=Math.max(width,widths[i]);
                }
                if(rows.size()<2||first.distance(last)<.01)throw new IllegalArgumentException("站间路基重合，请拉开车站距离");
                var section=tracks;
                if(from!=0||to!=n)section=List.of(new RoadGraph.Track(ids,a.points().subList(from,to+1)));
                var rail=new RoadGraph.RailPath(ids,centers.subList(from,to+1),section,high?fittings(platform):BARE);
                var uid=key(project,"piece/"+output.size());
                var nodeA=new RoadGraph.Node(key(uid,"A"),first);var nodeB=new RoadGraph.Node(key(uid,"B"),last);
                var form=new RoadForm(project,RoadForm.Kind.METRO_BED,rows,List.of());
                var profile=RailBeds.profile(width,false);
                var ribbon=form.ribbon(first,width);
                var decks=RoadEnvelope.decks(ribbon,profile,CLEARANCE);
                var supports=piers(plan,ribbon,decks,s);
                var edge=new RoadGraph.Edge(uid,owner,nodeA.id(),nodeB.id(),first.add(rows.get(1).center()),
                        first.add(rows.get(rows.size()-2).center()),profile,CLEARANCE,RoadGraph.Structure.AUTO,rail,EDGE,EDGE,false)
                        .withForm(form).withSupports(supports).withAlignment(key(project,ids.get(0)));
                if(!high&&platform==null){
                    // A station occupies the first two metres of its four-metre
                    // stub, through the outer face of the end wall. The rest
                    // terminates on exactly the same cut as a future link.
                    double begin=from==0&&portals.contains(s.from())?2:0;
                    double end=ribbon.length()-(to==n&&portals.contains(s.to())?2:0);
                    var cut=excavation(plan,ribbon,begin,end);
                    if(!cut.spans().isEmpty())edge=edge.withExcavation(cut);
                }
                output.add(new RoadGraph.Segment(nodeA,nodeB,edge));
                from=to;
            }
        }
        return List.copyOf(output);
    }
    // The MTR rail samples control grade, tangent and variable width.
    // Retain one native RoadCut span per actual ribbon interval so that the
    // soffit, retaining walls and deck use identical vertices on a curve.
    private static RoadCut.Layout excavation(MetroPlan plan,RoadRibbon path,double begin,double end){
        var spans=new ArrayList<RoadCut.Span>();
        var stations=path.stations();
        boolean straight=false;
        for(int i=1;i<stations.size();i++){
            double from=Math.max(begin,stations.get(i-1).length()),to=Math.min(end,stations.get(i).length());
            if(to<=from+1e-7)continue;
            var a=path.station(from).center();var b=path.station(to).center();
            double da=grade(plan,a)-a.y(),db=grade(plan,b)-b.y();
            if(Math.max(da,db)<=1e-6)continue;
            boolean roof=Math.min(da,db)>=RoadCut.COVER+.05-1e-6;
            double wall=roof?RoadCut.HEADROOM:Math.max(1.2,Math.max(da,db)+RoadCut.LIP);
            // Merge only equal sections on an exactly straight, constant
            // grade. Keep every bend, taper, portal lip and approach panel.
            boolean line=roof&&da>=RoadCut.COVER+1&&db>=RoadCut.COVER+1
                    &&parallelSection(stations.get(i-1),stations.get(i));
            if(straight&&line){
                int last=spans.size()-1;
                var prev=spans.get(last);
                if(prev.to()==from&&to-prev.from()<=8){
                    var start=path.station(prev.from()).center();
                    double t=(from-prev.from())/(to-prev.from());
                    if(start.mix(b,t).distance(a)<1e-10){
                        spans.remove(last);
                        from=prev.from();
                    }
                }
            }
            straight=line;
            spans.add(new RoadCut.Span(from,to,RoadCut.HEADROOM,wall,wall,roof));
        }
        return spans.isEmpty()?RoadCut.Layout.NONE:new RoadCut.Layout(true,spans);
    }

    private static boolean parallelSection(RoadRibbon.Station a,RoadRibbon.Station b){
        return a.widthScale()==b.widthScale()&&a.rightX()==b.rightX()&&a.rightZ()==b.rightZ();
    }

    // Sweep the inside and the solid pieces separately. A block touched
    // even by the upper corner of a sloping panel must be surveyed; there
    // is no second, block-shaped shoulder outside the native lining.
    static void bore(RoadGraph.Segment bed,Set<BlockPos> air,Set<BlockPos> lights){
        var path=bed.ribbon();var edge=bed.edge();
        var lift=new Point3(0,RoadCut.HEADROOM,0);
        for(var floor:RoadEnvelope.decks(path,edge.profile(),edge.clearance()))
            cover(air,new RoadEnvelope.Deck(floor.a().add(lift),floor.b().add(lift),floor.c().add(lift),0,-1,RoadCut.HEADROOM));
        if(edge.excavation().spans().isEmpty())return;
        // The last open sections at a portal can be deeper than the
        // vehicle envelope. Cut to grade through the *whole* mouth.
        for(var span:edge.excavation().spans())if(!span.roof()&&span.left()>RoadCut.HEADROOM){
            double half=edge.profile().width()/2;
            var a=path.station(span.from());var b=path.station(span.to());
            var up=new Point3(0,span.left(),0);
            var al=a.at(-half).add(up);var ar=a.at(half).add(up);
            var bl=b.at(-half).add(up);var br=b.at(half).add(up);
            double extra=span.left()-RoadCut.HEADROOM;
            cover(air,new RoadEnvelope.Deck(al,ar,br,0,-1,extra));
            cover(air,new RoadEnvelope.Deck(al,br,bl,0,-1,extra));
        }
        var parts=new ArrayList<RoadFixtures.Part>();
        RoadCut.fittings(parts,path,edge);
        for(var part:parts){
            for(var face:part.collision())cover(air,face);
            if(part.surface()==RoadFixtures.Surface.LAMP){
                var p=part.a().mix(part.b(),.5);
                lights.add(BlockPos.containing(p.x(),p.y()-.65,p.z()));
            }
        }
    }

    // Reserve even the non-solid native contact wire, which is visually
    // continuous through the cantilevers and may lie above train clearance.
    static Set<BlockPos> fittingCells(List<RoadGraph.Segment> beds){
        var cells=new LinkedHashSet<BlockPos>();
        for(var bed:beds){
            if(!bed.edge().rail().fittings().catenary())continue;
            for(var part:RoadFixtures.railParts(bed,bed.ribbon())){
                var top=part.top();
                cover(cells,new RoadEnvelope.Deck(top.get(0),top.get(1),top.get(2),0,-1,part.height()));
                cover(cells,new RoadEnvelope.Deck(top.get(0),top.get(2),top.get(3),0,-1,part.height()));
            }
        }
        return cells;
    }
    private static RoadGraph.Track track(Span s){
        return new RoadGraph.Track(List.of(MetroRails.railId(s)),s.samples().stream().map(MetroBed::point).toList());
    }
    private static BridgePiers.Layout piers(MetroPlan plan,RoadRibbon path,List<RoadEnvelope.Deck> decks,Span span){
        // Platform supports pass underneath the whole concourse rather than
        // through it. Resolve them jointly with the station's actual entrances.
        if(span.kind()==Kind.PLATFORM)return new BridgePiers.Layout(true,List.of());
        var posts=new ArrayList<BridgePiers.Pier>();
        int count=path.length()<12?0:Math.max(1,(int)Math.round(path.length()/20));
        for(int i=0;i<count;i++){
            var p=bearing(plan,path,decks,(i+.5)*path.length()/count);
            if(p!=null)posts.add(p);
        }
        return new BridgePiers.Layout(true,posts);
    }
    static BridgePiers.Pier bearing(MetroPlan plan,RoadRibbon path,List<RoadEnvelope.Deck> decks,double at){
        var row=path.station(at);var head=row.center();int floor=grade(plan,head);
        if(head.y()-floor<3)return null;
        double y=BridgePiers.bearingHeight(path,decks,at,1,true,false,0,head.y()-RoadEnvelope.THICKNESS);
        return y-floor>2?new BridgePiers.Pier(at,new Point3(head.x(),y,head.z()),floor,row.rightX(),row.rightZ(),1,true):null;
    }
    static List<RoadGraph.Segment> crossing(MetroPlan plan,List<RoadGraph.Segment> beds,
            List<RoadEnvelope.Deck> pavement,List<RoadEnvelope.Deck> fixtures,Set<BlockPos> building){
        return new MetroBearings(plan,beds,pavement,fixtures,building).fit(beds);
    }
    static Set<BlockPos> shaft(BridgePiers.Pier pier){
        var shaft=new LinkedHashSet<BlockPos>();
        for(var part:pier.parts())for(var face:part.collision())cover(shaft,face);
        // A fractional native bearing can share its bottom voxel with the
        // existing deck plate. That plate remains entirely owned by the road.
        double base=pier.rightFloor()==null?pier.floor():Math.min(pier.floor(),pier.rightFloor());
        if(base>Math.floor(base)+1e-7)shaft.removeIf(p->p.getY()<base-1e-7);
        return shaft;
    }
    static double footWidth(BridgePiers.Pier p){return p.single()?1.5:p.rightFloor()!=null?2.15:1.9;}
    record Volume(Set<BlockPos> cells,Set<BlockPos> shafts,Set<BlockPos> feet){}
    static Volume volume(MetroPlan plan){return volume(roads(NIL,NIL,plan));}
    static Volume volume(List<RoadGraph.Segment> segments){
        var cells=new LinkedHashSet<BlockPos>();var shafts=new LinkedHashSet<BlockPos>();var feet=new LinkedHashSet<BlockPos>();
        for(var road:segments){
            var e=road.edge();
            for(var face:RoadEnvelope.decks(road.ribbon(),e.profile(),e.clearance()))cover(cells,face);
            for(var pier:e.supports().piers()){
                shafts.addAll(shaft(pier));
                for(var foot:pier.foundations())for(var c:BridgeFoundations.foundationCells(foot,footWidth(pier),pier.rightX(),pier.rightZ()))
                    feet.add(new BlockPos(c.x(),(int)foot.y()-1,c.z()));
            }
        }
        return new Volume(cells,shafts,feet);
    }
    private static void cover(Set<BlockPos> cells,RoadEnvelope.Deck face){
        Footprint.forEachCell(new Footprint.Triangle(face.a(),face.b(),face.c()),16384,c->{
            var h=face.heights(c.x(),c.z(),c.x()+1,c.z()+1);if(h==null)return;
            for(int y=(int)Math.floor(h[0]-face.thickness()+1e-7);y<(int)Math.ceil(h[1]-1e-7);y++)
                cells.add(new BlockPos(c.x(),y,c.z()));
        });
    }

    /** Compare a bare native raster to a live cell. A mod can attach persistent
     * data or capabilities on placement. Never ignore any coordinate, state,
     * block entity id, Boxes entry or other tag. This is not a replacement
     * for comparing the full before-image at commit, undo and redo. */
    static boolean sameRaster(State baked,State actual){
        if(baked==null||baked.block()!=actual.block()||!baked.block().is(RoadCollisionBlocks.SHAPED.get()))return false;
        var wanted=baked.data();var live=actual.data();
        if(wanted==null||live==null||!wanted.contains("Boxes",net.minecraft.nbt.Tag.TAG_INT_ARRAY))return false;
        if(wanted.equals(live))return true;
        if(wanted.contains("ForgeData")||wanted.contains("ForgeCaps"))return false;
        var copy=live.copy();
        if(copy.contains("ForgeData",net.minecraft.nbt.Tag.TAG_COMPOUND))copy.remove("ForgeData");
        if(copy.contains("ForgeCaps",net.minecraft.nbt.Tag.TAG_COMPOUND))copy.remove("ForgeCaps");
        return wanted.equals(copy);
    }

    /** Prepare against the final excavation rather than the still uncut world.
     * The metro journal owns every changed cell, including native deck plates.
     * Undo and redo must agree with the saved receipt exactly. */
    static final class Validation implements AutoCloseable {
        private final ServerPlayer player;
        private final GraphStorage store;
        private final long revision;
        private final EditHistory.Change change;
        private final EditorServer.ChangeValidation check;
        private final boolean undo,replay;
        private final List<Delta> input;
        private final Map<BlockPos,State> projected=new HashMap<>();
        private List<SpatialRoads.Geometry> geometry;
        private BakedRoadDecks.Preparation bake;
        private SpatialRoads without;
        private final Map<BlockPos,State> pavement=new HashMap<>();
        private final List<Delta> footings=new ArrayList<>();
        private final Set<BlockPos> bases=new HashSet<>();
        private ArrayList<Delta> output;
        private List<Delta> ready;
        private int cursor,merged,plates;
        private int staleBakes,recheck;
        Validation(ServerPlayer player,GraphStorage store,UUID id,List<RoadGraph.Segment> roads,List<Delta> volume,boolean undo,boolean replay){
            this.player=player;this.store=store;this.input=volume;this.undo=undo;this.replay=replay;
            revision=store.graph.revision();
            change=undo?new EditHistory.Change(id,roads,List.of()):new EditHistory.Change(id,List.of(),roads);
            for(var road:roads){
                var e=road.edge();
                if(e.form()==null||e.form().kind()!=RoadForm.Kind.METRO_BED||!e.form().group().equals(id)||e.rail().sources().isEmpty()
                        ||!undo&&store.graph.segment(e.id())!=null)
                    throw new IllegalStateException("地铁路基记录已变化，请重新核对");
                for(var pier:e.supports().piers())for(var foot:pier.foundations())
                    for(var c:BridgeFoundations.foundationCells(foot,footWidth(pier),pier.rightX(),pier.rightZ()))
                        bases.add(new BlockPos(c.x(),(int)foot.y()-1,c.z()));
            }
            if(roads.isEmpty()){ready=input;check=null;geometry=List.of();return;}
            check=new EditorServer.ChangeValidation(player,store,change,null);
        }
        boolean advance(){
            if(revision!=store.graph.revision())throw new IllegalStateException("路网已变化，请重新预览地铁路基");
            if(ready!=null)return true;
            long deadline=System.nanoTime()+4_000_000;
            if(geometry==null){
                while(!check.advance())if(System.nanoTime()>deadline)return false;
                geometry=check.result();
                if(undo){
                    without=store.spatial.planningCopy();
                    without.applyAll(change.before().stream().map(s->s.edge().id()).toList(),List.of());
                }
            }
            while(cursor<input.size()){
                var d=input.get(cursor++);
                var target=undo?d.before():d.after();
                // An identical pre-existing plate is retained in both images.
                // Simulate empty terrain below it in BOTH directions so undo
                // does not plan to tear it out when the link disappears.
                if((!undo||d.before().equals(d.after()))&&RoadCollisionBlocks.isDeck(target.block()))target=TerrainEdits.AIR;
                // Only the changed final states need to shadow the live level.
                if(!target.equals(undo?d.after():d.before()))projected.put(d.pos(),target);
                if(bases.contains(d.pos()))footings.add(d);
                if((cursor&511)==0&&System.nanoTime()>deadline)return false;
            }
            if(bake==null){
                // A chunk version covers all heights, including activity far
                // above a tunnel. Retain the original survey, never adopt an
                // intervening edit as the new "before" state on a retry.
                if(staleBakes>0){
                    while(recheck<input.size()){
                        var d=input.get(recheck++);
                        MetroSurvey.permission(player,d.pos());
                        if(!State.raw(player.serverLevel(),d.pos()).equals(undo?d.after():d.before()))
                            throw new MetroSurvey.Conflict(d.pos(),"地铁施工范围内的方块已变化，保留现状");
                        if((recheck&127)==0&&System.nanoTime()>=deadline)return false;
                    }
                    if(staleBakes>=5)throw new IllegalArgumentException("地铁路基附近区块持续变化，本次未施工，请稍后重新预览");
                }
                if(!undo)BridgeFoundations.verify(player.serverLevel(),geometry,footings);
                var removed=change.before().stream().map(s->store.spatial.get(s.edge().id())).toList();
                bake=new BakedRoadDecks.Preparation(player,store,change,removed,geometry,projected);
            }
            if(output==null){
                List<Delta> edits;
                try{
                    while(!bake.advance())if(bake.progress()==0||System.nanoTime()>deadline)return false;
                    edits=bake.result().verify(player,store,change);
                }catch(BakedRoadDecks.Stale stale){
                    // No plates or journal have been published. Discard only
                    // the stale raster and resume on a later server tick.
                    bake.close();bake=null;staleBakes++;recheck=0;
                    return false;
                }
                for(var d:edits){
                    // A forced overlay can replace an older plate. On undo the
                    // validated pre-build block image, including its NBT, wins.
                    if(undo&&ForceBuild.enabled()&&projected.containsKey(d.pos())&&d.before().equals(projected.get(d.pos())))continue;
                    if(undo||!d.before().block().isAir()||!RoadCollisionBlocks.isDeck(d.after().block()))
                        throw new MetroSurvey.Conflict(d.pos(),"地铁路基与已有道路铺面相交");
                    pavement.put(d.pos(),d.after());
                }
                if(undo){ready=input;return true;}
                plates=pavement.size();
                if(plates==0)throw new IllegalArgumentException("地铁路基未生成碰撞板");
                output=new ArrayList<>(input.size());
            }
            while(merged<input.size()){
                var d=input.get(merged++);var plate=pavement.remove(d.pos());
                boolean oldPlate=RoadCollisionBlocks.isDeck(d.before().block());
                boolean preserve=oldPlate&&sameRaster(plate,d.before())&&(replay?d.before().equals(d.after()):d.after().block().isAir());
                if(oldPlate&&!preserve&&!ForceBuild.enabled())throw MetroSurvey.wrongBed(d.pos());
                if(preserve){
                    d=new Delta(d.pos(),d.before(),d.before());
                    plates--;
                }else if(replay){
                    if(plate==null?RoadCollisionBlocks.isDeck(d.after().block()):!plate.equals(d.after())&&!sameRaster(plate,d.after()))
                        throw new MetroSurvey.Conflict(d.pos(),"地铁路基与原预览不一致");
                }else if(plate!=null){
                    if(!d.after().block().isAir())throw new MetroSurvey.Conflict(d.pos(),"路基与站体重叠");
                    d=new Delta(d.pos(),d.before(),plate);
                }
                output.add(d);
                if((merged&511)==0&&System.nanoTime()>deadline)return false;
            }
            if(!pavement.isEmpty())throw new MetroSurvey.Conflict(pavement.keySet().iterator().next(),"路基超出施工范围");
            ready=List.copyOf(output);
            return true;
        }
        List<Delta> volume(){return ready;}
        int plates(){return plates;}
        EditHistory.Change change(){return change;}
        List<SpatialRoads.Geometry> geometry(){return geometry;}
        SpatialRoads spatial(){return without==null?store.spatial:without;}
        public void close(){
            if(bake!=null)bake.close();
            if(without!=null)without.close();
        }
    }
}
