package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.phys.AABB;

/** Authoritative metre-by-metre terrain survey. Reuses receipts when editing a previously excavated corridor. */
final class ExcavationSurvey {
    private final ServerLevel level;
    private final Map<BlockPos,TerrainEdits.Delta> original;
    private final Map<BlockPos,List<AABB>> probes=new HashMap<>();
    private final Map<UUID,List<RoadEnvelope.Deck>> hostDecks=new HashMap<>();
    private ExcavationSurvey(ServerLevel level,GraphStorage store,EditHistory.Change change){
        this.level=level;original=new TerrainEdits.Ownership(store.terrain).positions();
        hostDecks.putAll(collectHostDecks(store,change));
    }
    static Map<UUID,List<RoadEnvelope.Deck>> collectHostDecks(GraphStorage store,EditHistory.Change change){
        var groups=new HashSet<UUID>();
        for(var s:change.after())if(accessCut(s.edge())||classicTurn(s.edge()))groups.add(s.edge().form().group());
        if(groups.isEmpty())return Map.of();
        var hosts=new HashMap<UUID,RoadGraph.Segment>();
        for(var edge:store.graph.edges())
            if(edge.form()!=null&&groups.contains(edge.form().group())&&hostForm(edge.form()))
                hosts.put(edge.id(),store.graph.segment(edge.id()));
        for(var removed:change.before())hosts.remove(removed.edge().id());
        for(var s:change.after()){
            hosts.remove(s.edge().id());
            var form=s.edge().form();
            if(form!=null&&groups.contains(form.group())&&hostForm(form))hosts.put(s.edge().id(),s);
        }
        var byGroup=new HashMap<UUID,Map<UUID,RoadGraph.Segment>>();
        var alignmentGroups=new HashMap<UUID,Set<UUID>>();
        for(var s:hosts.values()){
            var form=s.edge().form();byGroup.computeIfAbsent(form.group(),key->new HashMap<>()).put(s.edge().id(),s);
            if(form.kind()==RoadForm.Kind.ACCESS_HOST)
                alignmentGroups.computeIfAbsent(s.edge().alignment(),key->new HashSet<>()).add(form.group());
        }
        // The access opening stops once clearance is sufficient. Farther along,
        // an open-cut link can still run beneath unchanged pieces of the same
        // surface road, which retain no ACCESS_HOST form of their own.
        var replaced=new HashSet<UUID>();var afterByAlignment=new HashMap<UUID,List<RoadGraph.Segment>>();
        for(var s:change.before())replaced.add(s.edge().id());
        for(var s:change.after()){
            replaced.add(s.edge().id());
            if(s.edge().form()==null||s.edge().form().kind()==RoadForm.Kind.ACCESS_HOST)
                afterByAlignment.computeIfAbsent(s.edge().alignment(),key->new ArrayList<>()).add(s);
        }
        for(var entry:alignmentGroups.entrySet()){
            var candidates=new ArrayList<RoadGraph.Segment>(afterByAlignment.getOrDefault(entry.getKey(),List.of()));
            // Use the alignment index once, rather than scanning the city for each wall span.
            for(var id:store.spatial.alignment(entry.getKey()))if(!replaced.contains(id)){
                var s=store.graph.segment(id);
                if(s!=null&&(s.edge().form()==null||s.edge().form().kind()==RoadForm.Kind.ACCESS_HOST))candidates.add(s);
            }
            for(var group:entry.getValue())for(var s:candidates)byGroup.get(group).put(s.edge().id(),s);
        }
        var result=new HashMap<UUID,List<RoadEnvelope.Deck>>();
        for(var entry:byGroup.entrySet()){
            var decks=new ArrayList<RoadEnvelope.Deck>();
            for(var s:entry.getValue().values()){
                var form=s.edge().surfaceForm();
                decks.addAll(form==null||form.kind()==RoadForm.Kind.CLASSIC_ARM?
                        RoadEnvelope.decks(s.ribbon(),s.edge().profile(),s.edge().clearance()):form.decks(s.start().position(),s.edge().clearance()));
            }
            result.put(entry.getKey(),List.copyOf(decks));
        }
        return Map.copyOf(result);
    }
    static EditHistory.Change plan(ServerLevel level,GraphStorage store,EditHistory.Change change){
        if(change.after().stream().noneMatch(ExcavationSurvey::needed))return change;
        var survey=new ExcavationSurvey(level,store,change);var next=new ArrayList<RoadGraph.Segment>();
        for(var s:change.after()){
            if(!needed(s)){next.add(s);continue;}
            var layout=survey.calculate(s);
            next.add(new RoadGraph.Segment(s.start(),s.end(),s.edge().withExcavation(layout)));
        }
        return new EditHistory.Change(change.id(),change.before(),next,change.previous(),change.next(),change.shared());
    }
    static void verify(ServerLevel level,GraphStorage store,EditHistory.Change change){
        ExcavationSurvey survey=null;
        for(var road:change.after()){
            if(!road.edge().excavation().resolved())continue;
            if(change.before().stream().anyMatch(s->s.edge().excavation().resolved()&&s.edge().excavation().equals(road.edge().excavation())
                &&s.curve().equals(road.curve())))continue;
            if(survey==null)survey=new ExcavationSurvey(level,store,change);
            if(!survey.calculate(road).equals(road.edge().excavation()))
                throw new IllegalStateException("开挖地形在预览后已改变，请重新规划明暗挖区间");
        }
    }
    private static boolean needed(RoadGraph.Segment s){
        var edge=s.edge();
        boolean automatic=edge.structure()==RoadGraph.Structure.AUTO&&edge.interchange()==null&&edge.toll()==null;
        return (edge.structure().excavated()||automatic)&&!edge.excavation().resolved();
    }
    private List<AABB> boxes(BlockPos p){
        if(!level.getWorldBorder().isWithinBounds(p))return List.of();
        if(!level.hasChunkAt(p))throw new BuildWorkload.NeedsChunks(p);
        return probes.computeIfAbsent(p,key->{
            var before=original.get(key);
            var state=before==null?com.sora.splineroads.RoadCollisionBlocks.terrain(level,key):before.before().block();
            if(state.isAir()||state.is(BlockTags.LEAVES)||state.is(BlockTags.LOGS))return List.of();
            return state.getCollisionShape(level,key).toAabbs();
        });
    }
    private double top(double x,double z,double probe){
        int px=(int)Math.floor(x),pz=(int)Math.floor(z),py=(int)Math.floor(probe);
        double highest=Double.NEGATIVE_INFINITY;
        for(int y=py-1;y<=py;y++){
            if(y<level.getMinBuildHeight()||y>=level.getMaxBuildHeight())continue;
            for(var b:boxes(new BlockPos(px,y,pz))){
                if(x>=px+b.minX-1e-7&&x<=px+b.maxX+1e-7&&z>=pz+b.minZ-1e-7&&z<=pz+b.maxZ+1e-7&&y+b.minY<probe-1e-7)
                    highest=Math.max(highest,y+b.maxY);
            }
        }
        return highest;
    }
    private double connected(Point3 p,double start){
        double probe=start+.0001,limit=p.y()+RoadCut.MAX_DEPTH;
        while(probe<=limit){
            double h=top(p.x(),p.z(),probe);
            if(h<=probe+1e-7)return h;
            probe=h+.0001;
        }
        return limit;
    }
    private double depth(Point3 p){
        double surface=connected(p,p.y());
        double roof=p.y()+RoadCut.COVER+.05;
        if(top(p.x(),p.z(),roof)>roof+1e-7&&top(p.x(),p.z(),roof-1.05)>roof-1.05+1e-7)
            surface=Math.max(surface,connected(p,roof));
        return Math.max(0,surface-p.y());
    }
    private static boolean classicTurn(RoadGraph.Edge edge){
        return edge.structure()==RoadGraph.Structure.AUTO&&edge.form()!=null&&edge.form().kind()==RoadForm.Kind.CLASSIC_TURN;
    }
    private static boolean hostForm(RoadForm form){return form.kind()==RoadForm.Kind.CLASSIC_ARM||form.kind()==RoadForm.Kind.ACCESS_HOST;}
    /** Survey the actual retaining wall's footprint against the travel surface shared with the host arm. */
    private static boolean wallAcrossHost(RoadRibbon.Station a,RoadRibbon.Station b,double half,int side,List<RoadEnvelope.Deck> hosts){
        var a0=a.at(side*half);var a1=RoadFixtures.offset(a0,side*RoadCut.WALL_WIDTH*a.rightX(),0,side*RoadCut.WALL_WIDTH*a.rightZ());
        var b0=b.at(side*half);var b1=RoadFixtures.offset(b0,side*RoadCut.WALL_WIDTH*b.rightX(),0,side*RoadCut.WALL_WIDTH*b.rightZ());
        var first=new RoadEnvelope.Deck(a0,a1,b1,0,-1);var second=new RoadEnvelope.Deck(a0,b1,b0,0,-1);
        for(var deck:hosts)if(RoadEnvelope.overlapsAtHeight(first,deck,RoadEnvelope.THICKNESS)||RoadEnvelope.overlapsAtHeight(second,deck,RoadEnvelope.THICKNESS))return true;
        return false;
    }
    private static boolean accessCut(RoadGraph.Edge edge){
        return edge.structure().excavated()&&edge.form()!=null&&edge.form().kind()==RoadForm.Kind.ACCESS_LINK;
    }
    static double accessWallHeight(RoadRibbon path,double from,double to,double half,int side,
                                   List<RoadEnvelope.Deck> decks,java.util.function.ToDoubleFunction<Point3> depth){
        double middle=(from+to)/2,top=Double.NEGATIVE_INFINITY;
        // Survey both ends and the full retaining width. The inner edge can be in
        // the access opening while the outer edge is already beneath the host.
        for(double at:new double[]{from,middle,to}){
            var station=path.station(at);
            for(double extra:new double[]{.001,.4,.8,1.2,RoadCut.WALL_WIDTH-.001}){
                var p=wallProbe(station,half,side,extra);double d=depth.applyAsDouble(p);
                if(d>0)top=Math.max(top,p.y()+d);
            }
        }
        if(!Double.isFinite(top))return 0;
        var a=path.station(from);var b=path.station(to);
        var a0=wallProbe(a,half,side,0);var a1=wallProbe(a,half,side,RoadCut.WALL_WIDTH);
        var b0=wallProbe(b,half,side,0);var b1=wallProbe(b,half,side,RoadCut.WALL_WIDTH);
        var footprint=List.of(new RoadEnvelope.Deck(a0,a1,b1,0,-1,0),new RoadEnvelope.Deck(a0,b1,b0,0,-1,0));
        for(var wall:footprint)for(var deck:decks){
            // Clip the host first: each intersection vertex retains the real
            // sloping host height, whose minimum bounds the whole wall prism.
            var overlap=RoadEnvelope.overlap(deck,wall);if(!positiveArea(overlap))continue;
            for(var p:overlap)top=Math.min(top,p.y()-deck.thickness()-.002);
        }
        return Math.max(0,top-path.station(middle).at(side*half).y());
    }
    private static boolean positiveArea(List<Point3> polygon){
        if(polygon.size()<3)return false;var a=polygon.get(0);
        for(int i=2;i<polygon.size();i++){
            var b=polygon.get(i-1);var c=polygon.get(i);
            double span=Math.abs(b.x()-a.x())+Math.abs(b.z()-a.z())+Math.abs(c.x()-a.x())+Math.abs(c.z()-a.z());
            double scale=Math.max(Math.abs(a.x()),Math.abs(a.z()))+span;
            if(Math.abs((b.x()-a.x())*(c.z()-a.z())-(b.z()-a.z())*(c.x()-a.x()))>
                    Math.max(1e-10,16*Math.ulp(scale)*span))return true;
        }
        return false;
    }
    private static Point3 wallProbe(RoadRibbon.Station station,double half,int side,double extra){
        return RoadFixtures.offset(station.at(side*half),side*extra*station.rightX(),0,side*extra*station.rightZ());
    }
    private RoadCut.Layout calculate(RoadGraph.Segment s){
        var r=s.ribbon();int n=(int)Math.ceil(r.length());var edge=s.edge();
        double half=edge.profile().width()/2;
        boolean linedAccess=accessCut(edge);
        boolean turning=classicTurn(edge);
        var hosts=linedAccess||turning?hostDecks.getOrDefault(edge.form().group(),List.of()):List.<RoadEnvelope.Deck>of();
        double threshold=linedAccess?.005:edge.rail().sources().isEmpty()?2:1;
        double head=Math.max(RoadCut.HEADROOM,edge.clearance());
        boolean access=edge.form()!=null&&edge.form().kind()==RoadForm.Kind.ACCESS_LINK;
        if(edge.structure().tunnel()&&!edge.profile().roadClass().connector()&&!access){
            var spans=new ArrayList<RoadCut.Span>();
            for(int i=0;i<n;i++)spans.add(new RoadCut.Span(i,Math.min(i+1,r.length()),head,head,head,true));
            return new RoadCut.Layout(true,spans);
        }
        int[] type=new int[n];double[] left=new double[n],right=new double[n],clear=new double[n];
        for(int i=0;i<n;i++){
            double to=Math.min(r.length(),i+1),mid=(i+to)/2;
            boolean buried=false;clear[i]=head;
            boolean covered=true,sideBore=true;double deepest=0;
            int across=(int)Math.ceil(4*(half+RoadCut.LINING));
            for(double at:new double[]{i+1e-6,mid,to-1e-6}){
                var st=r.station(at);double runStart=Double.NaN,wideCover=0;
                for(int k=0;k<=across;k++){
                    double offset=(2d*k/across-1)*(half+RoadCut.LINING);
                    double d=depth(st.at(offset));
                    // The whole travel section and its actual crown must fit. Three
                    // centre/shoulder samples can miss a narrow rock rib or a local cave.
                    buried|=d>=threshold-1e-7;
                    double required=RoadCut.portalTopHeight(edge.structure(),half,head,offset)+(access?RoadEnvelope.THICKNESS:0);
                    boolean crownCovered=d>=required-1e-7;
                    covered&=crownCovered;
                    // Lining outside the drivable width may be exposed at a cliff. Do not
                    // turn the whole mountain into a vertical trench for that one shoulder.
                    // Require a continuous broad band inside the actual road, rather than
                    // summing disconnected rock ribs or merely looking at the deepest point.
                    if(offset>=-half-1e-7&&offset<=half+1e-7&&crownCovered){
                        if(Double.isNaN(runStart))runStart=offset;
                        wideCover=Math.max(wideCover,offset-runStart);
                    }else runStart=Double.NaN;
                    deepest=Math.max(deepest,d);
                }
                sideBore&=wideCover>=RoadCut.minimumCoveredWidth(half*2)-1e-7;
                // Only soil at the actual wall footprint determines retaining height. A mountain
                // within the carriageway still controls clear[i], but cannot raise the opposite wall.
                for(int side:new int[]{-1,1})for(double extra:new double[]{.05,.5,1,RoadCut.WALL_WIDTH-.001}){
                    double d=depth(wallProbe(st,half,side,extra));
                    buried|=d>=threshold-1e-7;
                    if(side<0)left[i]=Math.max(left[i],d);else right[i]=Math.max(right[i],d);
                }
            }
            if(!buried)continue;
            if(linedAccess){
                left[i]=accessWallHeight(r,i,to,half,-1,hosts,this::depth);
                right[i]=accessWallHeight(r,i,to,half,1,hosts,this::depth);
            }
            // Access links must still fit their whole portal beneath the live surface road.
            // Only ordinary AUTO terrain detection accepts a partly exposed mountain bore.
            type[i]=covered||edge.structure()==RoadGraph.Structure.AUTO&&!access&&!turning&&sideBore?2:1;
            clear[i]=Math.max(head,Math.min(RoadCut.MAX_DEPTH,deepest+RoadCut.LIP));
        }
        int[] normalized=type.clone();RoadCut.normalize(normalized);
        boolean automatic=edge.structure()==RoadGraph.Structure.AUTO;
        boolean[] leftWall=automatic?autoWalls(left,threshold):null;
        boolean[] rightWall=automatic?autoWalls(right,threshold):null;
        double[] leftHeights=RoadCut.openWallHeights(r,left,-half),rightHeights=RoadCut.openWallHeights(r,right,half);
        var result=new ArrayList<RoadCut.Span>();
        for(int i=0;i<n;i++){
            if(type[i]==0&&normalized[i]==0&&!(automatic&&(leftWall[i]||rightWall[i])))continue;
            // An access portal cannot emerge through the surface road. Only close a span
            // once its full portal section and the overlying road slab fit below ground.
            boolean roof=access&&type[i]==2;
            if(!access&&normalized[i]!=0)for(int k=Math.max(0,i-4);k<=Math.min(n-1,i+4);k++)if(normalized[k]==2){roof=true;break;}
            boolean sharedLeft=false,sharedRight=false;
            if(turning&&!hosts.isEmpty()){
                var a=r.station(i);var b=r.station(Math.min(i+1,r.length()));
                sharedLeft=wallAcrossHost(a,b,half,-1,hosts);sharedRight=wallAcrossHost(a,b,half,1,hosts);
            }
            if(edge.structure()==RoadGraph.Structure.OPEN_CUT||sharedLeft||sharedRight)roof=false;
            double l=roof?head:linedAccess?left[i]:(automatic?leftWall[i]:normalized[i]!=0&&left[i]>=threshold)?leftHeights[i]:0;
            double b=roof?head:linedAccess?right[i]:(automatic?rightWall[i]:normalized[i]!=0&&right[i]>=threshold)?rightHeights[i]:0;
            result.add(new RoadCut.Span(i,Math.min(i+1,r.length()),roof?head:clear[i],sharedLeft?0:l,sharedRight?0:b,roof));
        }
        return new RoadCut.Layout(true,result);
    }
    /** Close small interruptions bounded by longer stretches of positive terrain evidence.
     * Scan the original runs so a newly joined stretch cannot absorb larger neighboring gaps. */
    static void joinShortGaps(boolean[] active,int maxGap){
        int before=0;
        for(int i=0;i<active.length;){
            int start=i;
            while(i<active.length&&!active[i])i++;
            int end=i;
            while(i<active.length&&active[i])i++;
            int after=i-end,gap=end-start;
            if(gap>0&&gap<=maxGap&&gap<before&&gap<after)Arrays.fill(active,start,end,true);
            before=after;
        }
    }
    private static boolean[] autoWalls(double[] depth,double threshold){
        boolean[] active=new boolean[depth.length];
        for(int i=0;i<active.length;i++)active[i]=depth[i]>=threshold;
        joinShortGaps(active,6);
        // Keep excavation clearance even when a brief shallow cut does not need a wall.
        for(int i=0;i<active.length;){
            if(!active[i]){i++;continue;}
            int start=i;double peak=0;
            while(i<active.length&&active[i])peak=Math.max(peak,depth[i++]);
            if(i-start<5&&peak<threshold+1.5&&start>0&&i<active.length)
                Arrays.fill(active,start,i,false);
        }
        for(int i=0;i<active.length;){
            if(active[i]){i++;continue;}
            int start=i;while(i<active.length&&!active[i])i++;
            if(start>0&&i<active.length&&i-start<=6)Arrays.fill(active,start,i,true);
        }
        return active;
    }

}
