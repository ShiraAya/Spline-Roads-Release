package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import java.util.function.Function;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;

/** Resolve bearings during preview. Skipping one span never advances the station of the next. */
final class BridgeFoundations {
    private static boolean needsLayout(RoadGraph.Segment s){
        return (s.edge().interchange()==null||!s.edge().interchange().junctionFill())&&(s.edge().structure()==RoadGraph.Structure.ELEVATED||s.edge().structure()==RoadGraph.Structure.AUTO)&&!s.edge().supports().resolved();
    }
    static EditHistory.Change plan(ServerLevel level,GraphStorage store,EditHistory.Change change){
        return plan(level,store,change,Map.of(),p0->com.sora.splineroads.RoadCollisionBlocks.terrain(level,p0));
    }
    static EditHistory.Change plan(ServerLevel level,GraphStorage store,EditHistory.Change change,Map<Long,List<RoadEnvelope.Deck>> reserved,Function<BlockPos,BlockState> blocks){
        return plan(level,store,change,reserved,blocks,change.after());
    }
    static EditHistory.Change plan(ServerLevel level,GraphStorage store,EditHistory.Change change,Map<Long,List<RoadEnvelope.Deck>> reserved,
            Function<BlockPos,BlockState> blocks,Collection<RoadGraph.Segment> route){
        if(change.after().stream().noneMatch(BridgeFoundations::needsLayout))return change;
        var replacing=new HashSet<UUID>();
        for(var old:change.before())replacing.add(old.edge().id());
        var authored=change.after().stream().map(SpatialRoads.Geometry::of).toList();
        var placed=new ArrayList<RoadGraph.Segment>();
        var newContacts=new ArrayList<RoadEnvelope.Deck>();
        for(var g:authored){
            var s=g.segment();
            if(!needsLayout(s)){placed.add(s);continue;}
            var obstacles=new ArrayList<>(newContacts);
            var availableSeats=new ArrayList<RoadEnvelope.Deck>();
            var crossSections=new TreeSet<Double>();
            var rampSections=new TreeSet<Double>();
            var sharedRows=new ArrayList<BridgePiers.Pier>();
            boolean diamondRamp=s.edge().interchange()!=null&&s.edge().interchange().diamondRamp();
            // A fallback portal can put a foot beyond the pavement's current chunks.
            // Include that complete search area before accepting any bearing there.
            var supportChunks=new HashSet<Long>();
            for(long key:g.chunks()){
                int x=net.minecraft.world.level.ChunkPos.getX(key),z=net.minecraft.world.level.ChunkPos.getZ(key);
                for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)
                    supportChunks.add(net.minecraft.world.level.ChunkPos.asLong(x+dx,z+dz));
            }
            if(!reserved.isEmpty()){
                var decks=new HashSet<RoadEnvelope.Deck>();
                for(long key:supportChunks)decks.addAll(reserved.getOrDefault(key,List.of()));
                obstacles.addAll(decks);
            }
            var ids=new HashSet<UUID>();
            for(long key:supportChunks)ids.addAll(store.spatial.in(key));
            ids.removeAll(replacing);
            for(var id:ids){
                var other=store.spatial.get(id);
                var seats=seatingDecks(store.spatial.solid(id),other.segment());
                obstacles.addAll(seats);availableSeats.addAll(seats);obstacles.addAll(other.fittings());
                if(diamondRamp)addCrossSections(crossSections,rampSections,sharedRows,g,other.segment());
                var hubs=new HashSet<RoadJunctions.Hub>();store.spatial.gatherHubs(other,hubs);
                for(var hub:hubs){obstacles.addAll(hub.deck());availableSeats.addAll(hub.deck());}
            }
            for(var peer:authored){
                if(peer!=g){
                    var seats=seatingDecks(peer.decks(),peer.segment());
                    obstacles.addAll(seats);availableSeats.addAll(seats);
                }
                obstacles.addAll(peer.fittings());
            }
            if(diamondRamp)for(var earlier:placed)addCrossSections(crossSections,rampSections,sharedRows,g,earlier);
            var spans=s.edge().structure()==RoadGraph.Structure.ELEVATED
                    ?List.of(new BridgePiers.Span(0,g.ribbon().length(),true,true)):exposedSpans(level,g,blocks);
            var piers=spans.isEmpty()?List.<BridgePiers.Pier>of():resolve(level,g,obstacles,availableSeats,spans,blocks,crossSections,rampSections,sharedRows);
            piers=DiamondPierFrames.plan(level,blocks,g,piers,route.isEmpty()?change.after():route,obstacles,availableSeats);
            for(var pier:piers)for(var piece:BridgePiers.parts(pier,s.edge(),g.decks()))newContacts.addAll(piece.collision());
            placed.add(new RoadGraph.Segment(s.start(),s.end(),s.edge().withSupports(new BridgePiers.Layout(true,piers,spans,s.edge().supports().offset(),s.edge().supports().runLength()))));
        }
        return new EditHistory.Change(change.id(),change.before(),placed,change.previous(),change.next(),change.shared());
    }

    // Intersect the real main-deck bearing plane with each parallel ramp. Use
    // the shaft's local transverse axis, including on curved or reversed roads.
    private static void addCrossSections(Set<Double> mainRows,Set<Double> rampRows,List<BridgePiers.Pier> sharedRows,SpatialRoads.Geometry ramp,RoadGraph.Segment upper){
        var piece=upper.edge().interchange();
        if(piece==null||!piece.group().equals(ramp.segment().edge().interchange().group()))return;
        boolean main=piece.order()==0&&upper.edge().structure()==RoadGraph.Structure.ELEVATED;
        if(!main&&(!piece.diamondRamp()||upper.edge().alignment().equals(ramp.segment().edge().alignment())))return;
        var stations=main?mainRows:rampRows;
        var rows=ramp.ribbon().stations();
        for(var pier:upper.edge().supports().piers()){
            if(pier.shared()!=null&&pier.shared().bears(ramp.segment().edge().alignment()))sharedRows.add(pier);
            var forward=new Point3(pier.rightZ(),0,-pier.rightX());
            for(int i=1;i<rows.size();i++){
                var a=rows.get(i-1);var b=rows.get(i);
                double from=RampMouths.dot(a.center().sub(pier.soffit()),forward);
                double to=RampMouths.dot(b.center().sub(pier.soffit()),forward);
                if(from*to>0||Math.abs(to-from)<1e-8)continue;
                double f=-from/(to-from);
                stations.add(a.length()+f*(b.length()-a.length()));
            }
        }
    }
    // SR 2.2 probes the usable half-width on either side of the construction axis.
    private static List<BridgePiers.Span> exposedSpans(ServerLevel level,SpatialRoads.Geometry g){
        return exposedSpans(level,g,pos->com.sora.splineroads.RoadCollisionBlocks.terrain(level,pos));
    }
    private static List<BridgePiers.Span> exposedSpans(ServerLevel level,SpatialRoads.Geometry g,Function<BlockPos,BlockState> blocks){
        var path=g.ribbon();double length=path.length(),half=g.segment().edge().profile().width()*.5;
        int count=(int)Math.ceil(length*2);
        int[] rows=new int[count],stable=new int[count],drop=new int[count];
        var p=new BlockPos.MutableBlockPos();
        for(int i=0;i<count;i++){
            var row=path.station(Math.min(length,(i+.5)*.5));
            for(int side:new int[]{-1,1}){
                int unsupported=0;
                for(double fraction:new double[]{.35,.65,.9}){
                    var at=row.at(side*half*fraction);
                    boolean supported=false;int y=(int)Math.floor(at.y()+.001);
                    for(int j=(int)Math.floor(at.y()-RoadEnvelope.THICKNESS)-1;j<=y&&!supported;j++){
                        p.set((int)Math.floor(at.x()),j,(int)Math.floor(at.z()));
                        if(!level.hasChunkAt(p))throw new BuildWorkload.NeedsChunks(p);
                        var state=com.sora.splineroads.RoadCollisionBlocks.terrain(level,p);if(state.isAir())continue;
                        for(var box:state.getCollisionShape(level,p).toAabbs()){
                            if(at.x()>=p.getX()+box.minX&&at.x()<=p.getX()+box.maxX&&at.z()>=p.getZ()+box.minZ&&at.z()<=p.getZ()+box.maxZ
                                    &&at.y()>=j+box.minY-.001&&at.y()-j-box.maxY<=RoadEnvelope.THICKNESS+.000001){supported=true;break;}
                        }
                    }
                    if(!supported)unsupported++;
                }
                if(unsupported>=2)rows[i]|=side<0?1:2;
                // Length smoothing must not discard a narrow canyon or a cave mouth.
                // Probe the actual outer shoulder: three inboard samples can all sit
                // on rock while the last half metre of roadway overlooks a deep drop.
                var shoulder=row.at(side*Math.max(0,half-.1));
                if(!nearGround(level,blocks,shoulder,2))drop[i]|=side<0?1:2;
            }
        }
        // A retaining wall on the uphill shoulder and a raised downhill shoulder can coexist.
        int[] walls=new int[count];
        for(var span:g.segment().edge().excavation().spans()){
            int mask=(span.roof()||span.left()>0?1:0)|(span.roof()||span.right()>0?2:0);
            for(int i=Math.max(0,(int)Math.ceil(span.from()*2-.5));i<count&&i+.5<span.to()*2;i++)walls[i]|=mask;
        }
        for(int side:new int[]{1,2}){
            var exposed=new boolean[count];
            for(int i=0;i<count;i++)exposed[i]=((rows[i]|drop[i])&side)!=0&&(walls[i]&side)==0;
            ExcavationSurvey.joinShortGaps(exposed,6);
            for(int i=0;i<count;){
                if(!exposed[i]||(walls[i]&side)!=0){i++;continue;}
                int start=i;boolean both=true,deep=false;
                while(i<count&&exposed[i]&&(walls[i]&side)==0){both&=rows[i]==3;deep|=(drop[i]&side)!=0;i++;}
                if(deep||i-start>=Math.min(both?6:12,count))for(int k=start;k<i;k++)stable[k]|=side;
            }
            for(int i=0;i<count;){
                if(((stable[i]|walls[i])&side)!=0){i++;continue;}
                int start=i;
                while(i<count&&((stable[i]|walls[i])&side)==0)i++;
                if(start==0||i==count)continue;
                boolean bridgeBefore=(stable[start-1]&side)!=0,bridgeAfter=(stable[i]&side)!=0;
                if(!bridgeBefore&&!bridgeAfter)continue;
                // Carry the railing over a short ground pocket or up to a nearby cut wall.
                int gapLimit=bridgeBefore&&bridgeAfter?12:24;
                if(i-start<=gapLimit)for(int k=start;k<i;k++)stable[k]|=side;
            }
        }
        var result=new ArrayList<BridgePiers.Span>();
        for(int i=0;i<count;){int start=i,mask=stable[i++];while(i<count&&stable[i]==mask)i++;
            if(mask!=0)result.add(new BridgePiers.Span(start*.5,Math.min(length,i*.5),(mask&1)!=0,(mask&2)!=0));
        }
        return List.copyOf(result);
    }
    private static boolean nearGround(ServerLevel level,Function<BlockPos,BlockState> blocks,Point3 at,double maximumDrop){
        int x=(int)Math.floor(at.x()),z=(int)Math.floor(at.z());
        for(int y=Math.max(level.getMinBuildHeight(),(int)Math.floor(at.y()-maximumDrop)-1);y<=(int)Math.floor(at.y()+.001);y++){
            var pos=new BlockPos(x,y,z);if(!level.hasChunkAt(pos))throw new BuildWorkload.NeedsChunks(pos);
            var state=blocks.apply(pos);if(state.isAir())continue;
            for(var box:state.getCollisionShape(level,pos).toAabbs())if(at.x()>=x+box.minX&&at.x()<=x+box.maxX
                    &&at.z()>=z+box.minZ&&at.z()<=z+box.maxZ&&at.y()>=y+box.minY-.001
                    &&at.y()-y-box.maxY<=maximumDrop+1e-7)return true;
        }
        return false;
    }
    private record Attempt(double shift,boolean lateral,boolean portal){}
    private static List<Attempt> bearingAttempts(boolean onMainRow,SortedSet<Double> adjacent,double nominal,Set<Double> shifts){
        var attempts=new ArrayList<Attempt>();
        var preferred=new LinkedHashSet<Double>();
        if(onMainRow){
            preferred.add(0.);
            // A main cap may already fill this cross-section. In that case try
            // the opposite ramp's actual bearing before moving independently.
            adjacent.stream().sorted(Comparator.comparingDouble(d->Math.abs(d-nominal)))
                    .forEach(d->preferred.add(d-nominal));
            for(double shift:preferred){
                attempts.add(new Attempt(shift,false,false));attempts.add(new Attempt(shift,true,true));
            }
        }
        for(boolean lateral:new boolean[]{false,true})for(double shift:shifts)
            if(!preferred.contains(shift))attempts.add(new Attempt(shift,lateral,false));
        return attempts;
    }
    static List<BridgePiers.Pier> resolve(LevelReader level,SpatialRoads.Geometry g,List<RoadEnvelope.Deck> obstacles,
            List<RoadEnvelope.Deck> availableSeats,List<BridgePiers.Span> spans,Function<BlockPos,BlockState> blocks,TreeSet<Double> crossSections,TreeSet<Double> rampSections,List<BridgePiers.Pier> sharedRows){
        var edge=g.segment().edge();var ribbon=g.ribbon();var result=new ArrayList<BridgePiers.Pier>();
        var indexed=new DeckClipIndex(obstacles);
        // Reserved future roads constrain pier clearance, but do not yet exist
        // as bearings. Only installed or same-transaction native surfaces may
        // support a foot; otherwise it must reach the surveyed real terrain.
        var seats=availableSeats.stream().filter(RoadEnvelope.Deck::plantingSeat).toList();
        var seatIndex=new DeckClipIndex(seats);boolean nativeSeats=!seats.isEmpty();
        boolean bridge=edge.structure()==RoadGraph.Structure.ELEVATED;
        double pitch=bridge?edge.profile().bridge().span():24;
        double phase=bridge&&edge.supports().runLength()>0?edge.supports().offset():edge.paintPhase();
        double station=pitch/2+pitch*Math.ceil((phase-pitch/2-1e-7)/pitch)-phase;
        double last=-100,width=edge.profile().width();
        if(width<2.4)return List.of();
        double lift=edge.profile().bands().stream().mapToDouble(CrossSection.Band::height).min().orElse(0);

        var stations=new TreeSet<Double>();
        if(bridge&&edge.profile().bridge().type()!=BridgeDesign.Type.STANDARD){
            double length=edge.supports().runLength()>0?edge.supports().runLength():ribbon.length();
            double offset=edge.supports().runLength()>0?edge.supports().offset():0;
            int count=Math.max(1,(int)Math.ceil(length/pitch-.001));double span=length/count;
            int lo=Math.max(0,(int)Math.floor(offset/span)-1),hi=Math.min(count-1,(int)((offset+ribbon.length())/span));
            for(int i=lo;i<=hi;i++){
                double start=i*span,end=start+span;
                stations.add(Math.min(length-1,Math.max(1,start))-offset);
                if(i==count-1)stations.add(length-1-offset);
                var type=edge.profile().bridge().type();
                if(type==BridgeDesign.Type.CABLE||type==BridgeDesign.Type.SUSPENSION){
                    double trim=Math.min(6,span*.12);
                    if(i==0)start+=trim;if(i==count-1)end-=trim;
                    stations.add(start+(end-start)*.2-offset);stations.add(start+(end-start)*.8-offset);
                }
            }
        }else for(double d=Math.max(0,station);d<ribbon.length()-1e-7;d+=pitch)stations.add(d);
        if(!crossSections.isEmpty()){
            double window=pitch*.55;
            stations.removeIf(d->!crossSections.subSet(d-window,true,d+window,true).isEmpty());
            stations.addAll(crossSections);
        }
        for(double nominal:stations){
            if(nominal<0||nominal>=ribbon.length()||DiamondPierFrames.carried(ribbon.station(nominal).center(),sharedRows,pitch*.55))continue;
            var shifts=new LinkedHashSet<Double>(List.of(0d,-4d,4d,-8d,8d));
            if(nativeSeats)
                for(double delta=.25;delta<=Math.min(pitch*.48,16);delta+=.25){shifts.add(delta);shifts.add(-delta);}
            int before=result.size();
            // Preserve the bridge axis whenever an adjacent usable station
            // exists. Searching every lateral offset at the nominal station
            // first used to accept a visibly eccentric column even though a
            // centred pier fitted a short distance along the same span.
            boolean aligned=crossSections.contains(nominal);
            var adjacent=rampSections.subSet(nominal-8,true,nominal+8,true);
            stationSearch: for(var attempt:bearingAttempts(aligned,adjacent,nominal,shifts)){
                double at=nominal+attempt.shift();
                if(at<0||at>=ribbon.length()||DiamondPierFrames.carried(ribbon.station(at).center(),sharedRows,10)||at-last<10||spans.stream().noneMatch(s->at>=s.from()&&at<s.to()))continue;
                var sample=ribbon.station(at);var axis=sample.center();double localWidth=width*sample.widthScale();boolean single=localWidth<6;
                double depth=bridge?edge.profile().bridge().girderDepth():0;
                double roof=axis.y()+lift-RoadEnvelope.THICKNESS-depth;
                double reach=Math.min(localWidth/2,Math.max(1.4,localWidth*.39));
                var type=edge.profile().bridge().type();
                if(!attempt.lateral()&&bridge&&type!=BridgeDesign.Type.STANDARD&&type!=BridgeDesign.Type.BEAM&&!single){
                    double leg=type==BridgeDesign.Type.OVERPASS?localWidth/2+1.4:localWidth*.31;
                    var soffit=new Point3(axis.x(),BridgePiers.bearingHeight(ribbon,g.decks(),at,leg,false,true,depth,roof),axis.z());
                    var side=new Point3(sample.rightX()*leg,0,sample.rightZ()*leg);
                    double left=foundation(level,blocks,soffit.sub(side),2.15,seatIndex,sample.rightX(),sample.rightZ()),right=foundation(level,blocks,soffit.add(side),2.15,seatIndex,sample.rightX(),sample.rightZ());
                    if(Double.isFinite(left)&&Double.isFinite(right)&&soffit.y()-Math.max(left,right)>2){
                        var portal=new BridgePiers.Pier(at,soffit,left,sample.rightX(),sample.rightZ(),leg,false,(double)right);
                        if(fits(level,blocks,portal,indexed,edge.terrainWork())){result.add(portal);last=at;break stationSearch;}
                    }
                }
                var lateralOffsets=new ArrayList<Double>();if(!attempt.lateral())lateralOffsets.add(0.);
                double limit=Math.max(0,localWidth/2-(single?1.1:1.4));
                if(attempt.lateral())for(double delta=.5;delta<=limit+1e-7;delta+=.5){lateralOffsets.add(delta);lateralOffsets.add(-delta);}
                for(double lateral:lateralOffsets){
                    // The shaft may use an offset refuge. Its cap still bears
                    // the bridge across the construction axis and also reaches
                    // the actual shaft; it does not shrink into a one-sided hat.
                    double span=single?reach:Math.min(localWidth/2,Math.max(reach,Math.abs(lateral)+1.25));
                    var center=BridgePiers.physicalOffset(sample,lateral);
                    var soffit=new Point3(center.x(),BridgePiers.bearingHeight(ribbon,g.decks(),at,span,single,false,depth,roof,single?lateral:0),center.z());
                    double floor=foundation(level,blocks,soffit,single?1.5:1.9,seatIndex,sample.rightX(),sample.rightZ());
                    if(!Double.isFinite(floor)||soffit.y()-floor<2)continue;
                    var candidate=new BridgePiers.Pier(at,soffit,floor,sample.rightX(),sample.rightZ(),span,single,null,single?0:-lateral);
                    if(fitsParts(level,blocks,BridgePiers.parts(candidate,edge,g.decks()),indexed,edge.terrainWork())){
                        result.add(candidate);last=at;break stationSearch;
                    }
                }
                if(attempt.portal()){
                    var portal=fallbackPortal(level,blocks,g,at,indexed,seatIndex);
                    if(portal!=null){result.add(portal);last=at;break stationSearch;}
                }
            }
            if(result.size()!=before)continue;
            // Automatic roads and ordinary bridges need the same second chance as
            // a named overpass: span the lower road when no central shaft will fit.
            for(double shift:shifts){
                double at=nominal+shift;
                if(at<0||at>=ribbon.length()||DiamondPierFrames.carried(ribbon.station(at).center(),sharedRows,10)||at-last<10||spans.stream().noneMatch(s->at>=s.from()&&at<s.to()))continue;
                var portal=fallbackPortal(level,blocks,g,at,indexed,seatIndex);
                if(portal!=null){result.add(portal);last=at;break;}
            }
        }
        return List.copyOf(result);
    }

    private record PortalFoot(double lateral,double floor){}
    private static BridgePiers.Pier fallbackPortal(LevelReader level,Function<BlockPos,BlockState> blocks,
            SpatialRoads.Geometry geometry,double at,DeckClipIndex obstacles,DeckClipIndex seats){
        var edge=geometry.segment().edge();var path=geometry.ribbon();var row=path.station(at);
        double width=edge.profile().width()*row.widthScale(),first=width/2+1.4;
        // Keep a bounded structural search, including very wide custom profiles.
        if(first*2>48)return null;
        double depth=edge.structure()==RoadGraph.Structure.ELEVATED?edge.profile().bridge().girderDepth():0;
        double lift=edge.profile().bands().stream().mapToDouble(CrossSection.Band::height).min().orElse(0);
        double roof=row.center().y()+lift-RoadEnvelope.THICKNESS-depth;
        var left=portalFeet(level,blocks,row,-1,first,roof,obstacles,seats,edge.terrainWork());
        if(left.isEmpty())return null;
        var right=portalFeet(level,blocks,row,1,first,roof,obstacles,seats,edge.terrainWork());
        if(right.isEmpty())return null;
        for(var a:left)for(var b:right){
            double reach=(b.lateral()-a.lateral())/2,lateral=(b.lateral()+a.lateral())/2;
            if(reach*2>48+1e-7)continue;
            var axis=BridgePiers.physicalOffset(row,lateral);
            double height=BridgePiers.bearingHeight(path,geometry.decks(),at,reach,false,true,depth,roof,lateral);
            if(height-Math.max(a.floor(),b.floor())<=2)continue;
            var candidate=new BridgePiers.Pier(at,new Point3(axis.x(),height,axis.z()),a.floor(),
                    row.rightX(),row.rightZ(),reach,false,b.floor());
            if(fits(level,blocks,candidate,obstacles,edge.terrainWork()))return candidate;
        }
        return null;
    }
    private static List<PortalFoot> portalFeet(LevelReader level,Function<BlockPos,BlockState> blocks,
            RoadRibbon.Station row,int side,double first,double roof,DeckClipIndex obstacles,DeckClipIndex seats,boolean mayCut){
        var result=new ArrayList<PortalFoot>();
        // The two sides are surveyed independently; a verge obstruction on one
        // side must not force both columns outward or discard a valid other foot.
        double maximum=Math.min(first+12,48-first);
        for(double lateral=first;lateral<=maximum+1e-7;lateral+=.5){
            var point=BridgePiers.physicalOffset(row,side*lateral);
            var head=new Point3(point.x(),roof,point.z());
            double floor=foundation(level,blocks,head,2.15,seats,row.rightX(),row.rightZ());
            if(!Double.isFinite(floor)||roof-floor<=2)continue;
            var base=new Point3(point.x(),floor,point.z());
            var shaft=List.of(BridgePiers.post(base,1.9,roof-.8-floor,row.rightX(),row.rightZ()),
                    BridgePiers.post(base,2.15,.36,row.rightX(),row.rightZ()));
            if(fitsParts(level,blocks,shaft,obstacles,mayCut))result.add(new PortalFoot(side*lateral,floor));
        }
        return result;
    }

    static List<RoadEnvelope.Deck> seatingDecks(List<RoadEnvelope.Deck> decks,RoadGraph.Segment road){
        var edge=road.edge();
        if(!edge.structure().tunnel()){
            if(edge.form()==null||edge.form().kind()!=RoadForm.Kind.ACCESS_HOST)return decks;
            var planted=edge.surfaceForm().planterSeats(road.start().position());
            if(planted.isEmpty())return decks;
            var seats=new ArrayList<>(decks);seats.addAll(planted);return seats;
        }
        return decks.stream().map(d->new RoadEnvelope.Deck(d.a(),d.b(),d.c(),d.clearance(),d.strip(),d.thickness(),false,d.pier(),d.contact())).toList();
    }
    static double foundation(LevelReader level,Function<BlockPos,BlockState> blocks,Point3 head,double width,DeckClipIndex roads,double rightX,double rightZ){
        double pavement=BridgePiers.seatHeight(head,width,roads,rightX,rightZ);
        if(Double.isFinite(pavement))return pavement;
        int terrain=foundation(level,blocks,head,width,rightX,rightZ);
        return terrain==Integer.MIN_VALUE?Double.NaN:terrain;
    }
    static Set<Footprint.Cell> foundationCells(Point3 head,double width,double rightX,double rightZ){
        var cells=new LinkedHashSet<Footprint.Cell>();
        var faces=BridgePiers.post(new Point3(head.x(),0,head.z()),width,1,rightX,rightZ).collision();
        for(var face:faces)Footprint.visit(new Footprint.Triangle(face.a(),face.b(),face.c()),cells,16384);
        cells.removeIf(c->faces.stream().noneMatch(f->f.heights(c.x(),c.z(),c.x()+1,c.z()+1)!=null));
        return cells;
    }
    private static int foundation(LevelReader level,Function<BlockPos,BlockState> blocks,Point3 head,double width,double rightX,double rightZ){
        int floor=Integer.MAX_VALUE;
        var pos=new BlockPos.MutableBlockPos();var cells=foundationCells(head,width,rightX,rightZ);
        for(var cell:cells){
            pos.set(cell.x(),(int)Math.floor(head.y()),cell.z());
            if(!level.getWorldBorder().isWithinBounds(pos))return Integer.MIN_VALUE;
            if(!level.hasChunkAt(pos))throw new BuildWorkload.NeedsChunks(pos);
            int y=Math.min(level.getMaxBuildHeight()-1,(int)Math.floor(head.y())-1);
            for(;y>=level.getMinBuildHeight();y--){
                pos.setY(y);if(blocks.apply(pos).isFaceSturdy(level,pos,Direction.UP))break;
            }
            if(y<level.getMinBuildHeight())return Integer.MIN_VALUE;
            floor=Math.min(floor,y+1);
        }
        for(var cell:cells){
            pos.set(cell.x(),floor-1,cell.z());if(!blocks.apply(pos).isFaceSturdy(level,pos,Direction.UP))return Integer.MIN_VALUE;
        }
        return floor;
    }
    private static boolean fits(LevelReader level,Function<BlockPos,BlockState> blocks,BridgePiers.Pier candidate,DeckClipIndex obstacles,boolean mayCut){
        return fitsParts(level,blocks,candidate.parts(),obstacles,mayCut);
    }
    static boolean fitsParts(LevelReader level,Function<BlockPos,BlockState> blocks,List<RoadFixtures.Part> parts,DeckClipIndex obstacles,boolean mayCut){
        return fitsParts(level,blocks,parts,obstacles,mayCut,state->true);
    }
    static boolean fitsParts(LevelReader level,Function<BlockPos,BlockState> blocks,List<RoadFixtures.Part> parts,
                             DeckClipIndex obstacles,boolean mayCut,java.util.function.Predicate<BlockState> allowed){
        var pos=new BlockPos.MutableBlockPos();var local=new ArrayList<RoadEnvelope.Deck>();
        boolean force=ForceBuild.enabled();
        for(var part:parts)for(var face:part.collision()){
            if(!force){
                local.clear();obstacles.collect(face.a(),face.b(),face.c(),face.c(),local);var solid=face.asPier();
                for(var other:local)if(RoadEnvelope.check(solid,other)!=null)return false;
            }
            var cells=new HashSet<Footprint.Cell>();Footprint.visit(new Footprint.Triangle(face.a(),face.b(),face.c()),cells,16384);
            for(var cell:cells){
                var h=face.heights(cell.x(),cell.z(),cell.x()+1,cell.z()+1);if(h==null)continue;
                for(int y=(int)Math.floor(h[0]-face.thickness()+1e-7);y<(int)Math.ceil(h[1]-1e-7);y++){
                    pos.set(cell.x(),y,cell.z());if(!level.getWorldBorder().isWithinBounds(pos))return false;
                    if(force&&level.isOutsideBuildHeight(pos))return false;
                    if(!level.hasChunkAt(pos))throw new BuildWorkload.NeedsChunks(pos);
                    var state=blocks.apply(pos);
                    if(!force&&(!allowed.test(state)||state.is(Blocks.BEDROCK)||!mayCut&&!state.getCollisionShape(level,pos).isEmpty()))return false;
                }
            }
        }
        return true;
    }
    static void verifyExposure(ServerLevel level,EditHistory.Change change,List<SpatialRoads.Geometry> geometry){
        var previous=new HashMap<UUID,RoadGraph.Segment>();
        for(var s:change.before())previous.put(s.edge().id(),s);
        for(var g:geometry){
            var s=g.segment();var e=s.edge();
            if(e.structure()!=RoadGraph.Structure.AUTO||!e.supports().resolved())continue;
            var old=previous.get(e.id());
            if(PierPriority.onlySupports(old,s))continue;
            if(old!=null&&old.edge().supports().equals(e.supports())&&old.curve().equals(s.curve())
                    &&old.edge().profile().sameBaseAs(e.profile()))continue;
            if(!exposedSpans(level,g).equals(e.supports().spans()))
                throw new IllegalStateException("架空区间的地形在预览后已变化，请重新预览");
        }
    }
    static void verify(ServerLevel level,List<SpatialRoads.Geometry> geometry,List<TerrainEdits.Delta> edits){
        verify(level,geometry,edits,Set.of());
    }
    static void verify(ServerLevel level,EditHistory.Change change,List<SpatialRoads.Geometry> geometry){
        var removed=new HashSet<UUID>();for(var old:change.before())removed.add(old.edge().id());
        verify(level,geometry,change.deltas(),removed);
    }
    private static void verify(ServerLevel level,List<SpatialRoads.Geometry> geometry,List<TerrainEdits.Delta> edits,Set<UUID> removed){
        if(geometry.stream().noneMatch(g->!g.segment().edge().supports().piers().isEmpty()))return;
        var finalBlocks=new HashMap<BlockPos,net.minecraft.world.level.block.state.BlockState>();
        for(var delta:edits)finalBlocks.put(delta.pos(),delta.after().block());
        var authored=new HashSet<UUID>();for(var g:geometry)authored.add(g.segment().edge().id());
        var seats=new ArrayList<RoadEnvelope.Deck>();var nearby=new HashSet<UUID>();var store=GraphStorage.in(level);
        for(var g:geometry){seats.addAll(seatingDecks(g.decks(),g.segment()));for(long chunk:g.chunks())nearby.addAll(store.spatial.in(chunk));}
        nearby.removeAll(authored);nearby.removeAll(removed);
        for(var id:nearby)seats.addAll(seatingDecks(store.spatial.solid(id),store.spatial.get(id).segment()));
        var indexed=new DeckClipIndex(seats);
        var empty=new DeckClipIndex(List.of());
        for(var g:geometry)for(var pier:g.segment().edge().supports().piers()){
            var edge=g.segment().edge();var old=store.graph.segment(edge.id());
            if(PierPriority.onlySupports(old,g.segment())&&!old.edge().supports().piers().contains(pier)){
                // Validate the actual final state on commit and history replay.
                // A later player edit is an obstruction, never permission to dig.
                Function<BlockPos,BlockState> finalState=pos->finalBlocks.containsKey(pos)?finalBlocks.get(pos):
                        com.sora.splineroads.RoadCollisionBlocks.terrain(level,pos);
                if(!fitsParts(level,finalState,BridgePiers.parts(pier,edge,g.decks()),empty,false,s->!s.hasBlockEntity()))
                    throw new IllegalStateException("桥墩新位置已被占用，请重新预览："+pier.soffit());
            }
            double half=pier.shared()!=null||pier.rightFloor()!=null?1.075:pier.single()?.75:.95;
            for(var p:pier.foundations()){
            double nativeFloor=BridgePiers.seatHeight(new Point3(p.x(),p.y()+1,p.z()),half*2,indexed,pier.rightX(),pier.rightZ());
            if(Double.isFinite(nativeFloor)&&Math.abs(nativeFloor-p.y())<1e-7)continue;
            if(Math.abs(p.y()-Math.rint(p.y()))>1e-7)throw new IllegalStateException(String.format(Locale.ROOT,
                    "桥墩原生路面基础已变化，请重新预览：(%.2f, %.2f, %.2f)",p.x(),p.y(),p.z()));
            int y=(int)Math.round(p.y())-1;
            for(var cell:foundationCells(p,half*2,pier.rightX(),pier.rightZ())){
                    var pos=new BlockPos(cell.x(),y,cell.z());
                    // Earthwork in this transaction may itself open a crossing
                    // through the bearing. Never excuse a changed external block.
                    if(!level.hasChunkAt(pos)||!(ForceBuild.enabled()&&finalBlocks.containsKey(pos))
                            &&!finalBlocks.getOrDefault(pos,com.sora.splineroads.RoadCollisionBlocks.terrain(level,pos)).isFaceSturdy(level,pos,Direction.UP))
                        throw new IllegalStateException("桥墩基础已变化，请重新预览："+pos.toShortString());
                }
            }
        }
    }
    private BridgeFoundations(){}
}
