package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

final class RailCrossingPlanner {
    static EditHistory.Change plan(net.minecraft.server.level.ServerLevel level,GraphStorage store,EditHistory.Change change){
        var affected=new HashSet<UUID>();var before=new LinkedHashMap<UUID,RoadGraph.Segment>();
        var roads=new LinkedHashMap<UUID,RoadGraph.Segment>();
        for(var s:change.before()){affected.add(s.edge().id());before.put(s.edge().id(),s);}
        for(var s:change.after()){affected.add(s.edge().id());roads.put(s.edge().id(),s);}
        var peers=new HashSet<UUID>();
        for(var old:change.before())for(var c:old.edge().crossings())peers.add(c.peer());
        for(var road:change.after()){
            if(road.edge().toll()!=null||road.edge().structure()!=RoadGraph.Structure.GROUND&&road.edge().structure()!=RoadGraph.Structure.AUTO)continue;
            var path=road.ribbon();double pad=road.edge().profile().width()/2+1;
            for(int i=1;i<path.stations().size();i++){
                var p=path.stations().get(i-1).center();var q=path.stations().get(i).center();
                for(var g:store.spatial.query(Math.min(q.x(),p.x())-pad,Math.min(p.z(),q.z())-pad,Math.max(q.x(),p.x())+pad,Math.max(q.z(),p.z())+pad))
                    if(RailCrossings.railway(road)!=RailCrossings.railway(g.segment()))peers.add(g.segment().edge().id());
            }
        }
        peers.removeAll(affected);
        if(peers.isEmpty()&&roads.values().stream().noneMatch(RailCrossings::railway)&&
                change.before().stream().allMatch(s->s.edge().crossings().isEmpty()))return change;
        for(var id:new TreeSet<>(peers)){var s=store.graph.segment(id);if(s!=null)roads.put(id,s);}
        var windows=new LinkedHashMap<UUID,List<RailCrossings.Window>>();
        var plain=new ArrayList<RoadGraph.Segment>();
        for(var s:roads.values()){
            var keep=new ArrayList<RailCrossings.Window>();
            if(!affected.contains(s.edge().id()))for(var c:s.edge().crossings())if(!affected.contains(c.peer()))keep.add(c);
            windows.put(s.edge().id(),keep);
            plain.add(new RoadGraph.Segment(s.start(),s.end(),s.edge().withCrossings(List.of())));
        }
        var beds=plain.stream().filter(RailCrossings::railway).toList();
        for(var road:plain){
            if(RailCrossings.railway(road))continue;
            for(var rail:beds){
                if(!affected.contains(road.edge().id())&&!affected.contains(rail.edge().id()))continue;
                for(var pair:RailCrossings.find(road,rail)){
                    var prior=windows.get(road.edge().id());
                    if(!prior.isEmpty()&&ForceBuild.enabled()&&!RailCrossings.compatible(road.ribbon(),prior,pair.road()))continue;
                    prior.add(mark(level,road,pair.road(),prior));
                    windows.get(rail.edge().id()).add(pair.rail());
                }
            }
        }
        var after=new ArrayList<RoadGraph.Segment>();
        for(var s:roads.values()){
            var value=windows.get(s.edge().id());value.sort(Comparator.comparingDouble(RailCrossings.Window::from).thenComparing(RailCrossings.Window::peer));
            var edge=s.edge().withCrossings(value);
            if(!affected.contains(edge.id())){
                if(edge==s.edge())continue;
                before.put(edge.id(),s);
            }
            after.add(edge==s.edge()?s:new RoadGraph.Segment(s.start(),s.end(),edge));
        }
        return new EditHistory.Change(change.id(),List.copyOf(before.values()),after,change.previous(),change.next(),change.shared());
    }
    private static RailCrossings.Window mark(net.minecraft.server.level.ServerLevel level,RoadGraph.Segment road,RailCrossings.Window window,List<RailCrossings.Window> previous){
        var sites=new ArrayList<RailCrossings.Marker>();var path=road.ribbon();var profile=road.edge().profile();
        for(int end:new int[]{-1,1}){
            var flow=end<0?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE;
            var center=LaneTapers.lanes(profile).stream().filter(l->l.flow()==flow).mapToDouble(LaneTapers.Lane::center).average();
            if(center.isEmpty())continue;
            double side=Math.abs(center.getAsDouble())>.01?Math.signum(center.getAsDouble()):-end;
            for(double setback:new double[]{2,4,6}){
                double d=(end<0?window.from():window.to())+end*setback;
                if(d<1||d>path.length()-1)continue;
                var at=path.station(d);var p=at.at(side*(profile.width()/2+1.2));var pos=net.minecraft.core.BlockPos.containing(p.x(),p.y(),p.z());
                if(!level.getWorldBorder().isWithinBounds(pos))continue;
                if(!level.hasChunkAt(pos))throw new BuildWorkload.NeedsChunks(pos);
                int y=(int)Math.floor(p.y()+.5);
                for(;y>=Math.ceil(p.y()-2.5);y--){
                    var ground=new net.minecraft.core.BlockPos(pos.getX(),y,pos.getZ());
                    if(!com.sora.splineroads.RoadCollisionBlocks.terrain(level,ground).isFaceSturdy(level,ground,net.minecraft.core.Direction.UP))continue;
                    boolean clear=true;for(int h=1;h<=4;h++){
                        var block=ground.above(h);if(!com.sora.splineroads.RoadCollisionBlocks.terrain(level,block).getCollisionShape(level,block).isEmpty())clear=false;
                    }
                    if(!clear||Math.abs(y+1-p.y())>1.5)break;
                    var foot=new Point3(p.x(),y+1,p.z());
                    if(previous.stream().flatMap(c->c.markers().stream()).noneMatch(m->m.foot().distance(foot)<2))
                        sites.add(new RailCrossings.Marker(foot,at.rightX(),at.rightZ()));
                    break;
                }
                if(!sites.isEmpty()&&sites.get(sites.size()-1).foot().distance(p)<1.501)break;
            }
        }
        return window.marked(sites);
    }
    private RailCrossingPlanner(){}
}
