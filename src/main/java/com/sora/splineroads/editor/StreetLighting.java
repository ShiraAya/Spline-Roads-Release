package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

final class StreetLighting {
    private record Placed(StreetLights.Site site,RoadRibbon ribbon){}
    static EditHistory.Change plan(net.minecraft.server.level.ServerLevel level,GraphStorage store,EditHistory.Change change,Map<Long,List<RoadEnvelope.Deck>> reserved,java.util.function.Function<net.minecraft.core.BlockPos,net.minecraft.world.level.block.state.BlockState> blocks){
        return plan(level,store,change,reserved,blocks,List.of());
    }
    static EditHistory.Change plan(net.minecraft.server.level.ServerLevel level,GraphStorage store,EditHistory.Change change,Map<Long,List<RoadEnvelope.Deck>> reserved,java.util.function.Function<net.minecraft.core.BlockPos,net.minecraft.world.level.block.state.BlockState> blocks,Collection<RoadGraph.Segment> route){
        change=includeRampHostLights(store.spatial,change,route);
        change=includeSignNeighbors(store,change);
        if(change.after().stream().noneMatch(road->road.edge().profile().lighting().side()!=StreetLights.Side.OFF||road.edge().profile().lighting().sidewalk()||!road.edge().streetLights().isEmpty()))return change;
        var authored=new LinkedHashMap<UUID,SpatialRoads.Geometry>();var replacing=new HashSet<UUID>();
        for(var road:change.before())replacing.add(road.edge().id());
        for(var road:change.after()){
            var clean=new RoadGraph.Segment(road.start(),road.end(),road.edge().withStreetLights(List.of()));
            authored.put(road.edge().id(),SpatialRoads.Geometry.of(clean));replacing.add(road.edge().id());
        }
        var phaseContext=new LinkedHashMap<UUID,RoadGraph.Segment>();
        var phaseRoads=new LinkedHashMap<UUID,RoadGraph.Segment>();
        for(var road:route)phaseRoads.put(road.edge().id(),road);
        for(var geometry:authored.values())phaseRoads.put(geometry.segment().edge().id(),geometry.segment());
        for(var road:phaseRoads.values()){
            var old=store.graph.segment(road.edge().id());
            if(old!=null)phaseContext.put(old.edge().id(),old);
            for(var node:List.of(road.start(),road.end()))for(var id:store.spatial.incident(node.id())){
                var peer=store.graph.segment(id);if(peer!=null)phaseContext.put(id,peer);
            }
        }
        var phases=StreetLights.phases(authored.values().stream().map(SpatialRoads.Geometry::segment).toList(),phaseContext.values(),route);
        var sight=new ArrayList<Gantries.Sightline>();
        var inspected=new HashSet<UUID>();
        for(var g:authored.values()){
            sight.addAll(Gantries.sightlines(store.spatial.guided(g.segment())));
        }
        var turnSeats=new HashMap<UUID,TurnLightSeats>();
        for(var geometry:authored.values()){
            var s=geometry.segment();var form=s.edge().form();
            if(form==null||!form.classic())continue;
            var seats=turnSeats.computeIfAbsent(form.group(),group->{
                var index=new TurnLightSeats();
                for(var other:store.spatial.turnSections(group))if(!replacing.contains(other.edge().id()))index.add(other);
                return index;
            });
            seats.add(s);
        }
        // A restored auto slot can land on a lamp moved from a different slot,
        // even on another road later in this batch. Reserve only retained poses
        // before testing auto sites. Keep the original traversal and lamp order.
        java.util.function.Function<RoadGraph.Segment,List<StreetLights.Site>> generate=road->{
            var form=road.edge().form();
            return StreetLights.candidates(road,cut(road,road.start(),store,replacing,authored),
                    cut(road,road.end(),store,replacing,authored),form==null?null:turnSeats.get(form.group()),phases.get(road.edge().id()));
        };
        var retained=new HashMap<UUID,List<StreetLights.Site>>();
        var manual=new ManualLamps();
        for(var geometry:authored.values()){
            var road=geometry.segment();var id=road.edge().id();var old=phaseContext.get(id);
            if(old==null||old.edge().streetLights().stream().noneMatch(site->site.origin()!=null))continue;
            var candidates=retainMoves(old,road,generate.apply(road));
            retained.put(id,candidates);
            for(var site:candidates)if(site.origin()!=null)manual.reserve(site);
        }
        var sites=new ArrayList<Placed>();
        var result=new ArrayList<RoadGraph.Segment>();
        var collisionChecks=new ObstacleChecks();
        for(var geometry:authored.values()){
            var road=geometry.segment();var id=road.edge().id();
            double spacing=road.edge().profile().lighting().spacing();
            var form=road.edge().form();
            var seats=form==null?null:turnSeats.get(form.group());
            var candidates=retained.get(id);
            if(candidates==null)candidates=generate.apply(road);
            var placed=new ArrayList<StreetLights.Site>();
            var own=reserved.isEmpty()?Set.<RoadEnvelope.Deck>of():Set.copyOf(geometry.decks());
            for(var site:candidates){
                boolean onPaving=seats!=null&&seats.bears(site.foot());
                var lamp=site.origin()!=null||onPaving?site:supportedLight(level,blocks,geometry,site);
                // Automatic slots retain normal spacing. An explicitly moved lamp
                // survives a forced crossing even when it overlaps a new fixture.
                if(lamp.origin()!=null&&ForceBuild.enabled()){
                    sites.add(new Placed(lamp,geometry.ribbon()));placed.add(lamp);continue;
                }
                var foot=lamp.foot();double distance=Math.min(12,spacing*.45);
                for(var neighbor:store.spatial.query(foot.x()-32,foot.z()-32,foot.x()+32,foot.z()+32)){
                    var key=neighbor.segment().edge().id();
                    if(!replacing.contains(key)&&inspected.add(key))sight.addAll(Gantries.sightlines(neighbor.presented()));
                }
                if(sight.stream().anyMatch(zone->zone.blocks(foot)))continue;
                if(sites.stream().anyMatch(other->near(lamp,geometry.ribbon(),other.site(),other.ribbon(),distance)))continue;
                var parts=lamp.parts().stream().flatMap(part->part.collision().stream()).toList();
                if(manual.blocks(lamp,parts,collisionChecks))continue;
                if(collisionChecks.blocked(parts,geometry.fittings())||blocksPlannedRoad(parts,foot,reserved,own,onPaving))continue;
                if(authored.values().stream().anyMatch(other->other!=geometry&&(collisionChecks.blocked(parts,other.decks(),onPaving&&other.segment().edge().form()!=null&&form.group().equals(other.segment().edge().form().group()))||collisionChecks.blocked(parts,other.fittings()))))continue;
                var existing=store.spatial.query(foot.x()-distance,foot.z()-distance,foot.x()+distance,foot.z()+distance);
                boolean conflict=false;
                for(var other:existing){
                    var key=other.segment().edge().id();if(replacing.contains(key))continue;
                    if(other.segment().edge().streetLights().stream().anyMatch(light->near(lamp,geometry.ribbon(),light,other.ribbon(),distance))||
                            collisionChecks.blocked(parts,store.spatial.solid(key),onPaving&&other.segment().edge().form()!=null&&form.group().equals(other.segment().edge().form().group()))||collisionChecks.blocked(parts,other.fittings())||collisionChecks.blocked(parts,store.spatial.roadsideContacts(key))){
                        conflict=true;break;
                    }
                }
                if(!conflict){sites.add(new Placed(lamp,geometry.ribbon()));placed.add(lamp);}
            }
            for(var lamp:candidates)if(lamp.origin()!=null&&!placed.contains(lamp))
                throw new RoadEnvelope.Conflict(lamp.foot(),"已移动的地面路灯与新设施冲突，请先调整路灯");
            result.add(new RoadGraph.Segment(road.start(),road.end(),road.edge().withStreetLights(placed)));
        }
        return new EditHistory.Change(change.id(),change.before(),result,change.previous(),change.next(),change.shared());
    }
    private static final class ManualLamps {
        private final List<RoadEnvelope.Deck> faces=new ArrayList<>();
        private final IdentityHashMap<RoadEnvelope.Deck,StreetLights.Site> owners=new IdentityHashMap<>();
        void reserve(StreetLights.Site lamp){
            for(var part:lamp.parts())for(var face:part.collision()){
                faces.add(face);owners.put(face,lamp);
            }
        }
        boolean blocks(StreetLights.Site lamp,List<RoadEnvelope.Deck> parts,ObstacleChecks checks){
            if(faces.isEmpty())return false;
            if(lamp.origin()==null)return checks.blocked(parts,faces);
            // The same lamp's parts overlap by design. Distinct manual lamps
            // may be arbitrarily close, but neither may displace the other.
            var nearby=new ArrayList<RoadEnvelope.Deck>();
            for(var part:parts)for(var other:checks.candidates(part,faces,nearby))
                if(owners.get(other)!=lamp&&RoadEnvelope.check(part,other)!=null)
                    throw new RoadEnvelope.Conflict(lamp.foot(),"手动移动的地面路灯相互重叠，请先调整灯位");
            return false;
        }
    }
    /** Keep manual poses on unchanged slots when a nearby junction or sign causes a replan. */
    static List<StreetLights.Site> retainMoves(RoadGraph.Segment old,RoadGraph.Segment road,List<StreetLights.Site> candidates){
        if(old==null||!old.curve().equals(road.curve())||!old.edge().profile().lighting().equals(road.edge().profile().lighting()))return candidates;
        var manual=old.edge().streetLights().stream().filter(site->site.origin()!=null).toList();
        if(manual.isEmpty())return candidates;
        var result=new ArrayList<>(candidates);
        for(var prior:manual){
            if(!StreetLights.movable(road,prior))continue;
            int nearest=-1;double distance=1;
            for(int i=0;i<result.size();i++){
                var site=result.get(i);if(site.origin()!=null||site.style()!=prior.style())continue;
                double d=prior.anchor().distance(site.foot());
                if(d<distance){distance=d;nearest=i;}
            }
            if(nearest>=0)result.set(nearest,prior);
            else if(old.edge().profile().equals(road.edge().profile())&&old.edge().structure()==road.edge().structure())
                result.add(prior); // A new sign may cover the old slot, but not the actual lamp.
        }
        return result;
    }
    private static StreetLights.Site supportedLight(net.minecraft.server.level.ServerLevel level,java.util.function.Function<net.minecraft.core.BlockPos,net.minecraft.world.level.block.state.BlockState> blocks,SpatialRoads.Geometry road,StreetLights.Site site){
        if(site.bracket()||StreetLights.bridgeDeckSeat(road.segment(),road.ribbon(),site))return site;
        var foot=site.foot();var path=road.ribbon();var at=path.station(Gantries.project(path,foot));
        double lateral=Math.abs((foot.x()-at.center().x())*at.rightX()+(foot.z()-at.center().z())*at.rightZ());
        if(lateral<=road.segment().edge().profile().width()*at.widthScale()/2)return site;
        int missing=0;
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)if(dx!=0||dz!=0){
            double x=foot.x()+dx*.65,z=foot.z()+dz*.65;
            var p=net.minecraft.core.BlockPos.containing(x,foot.y()-.0001,z);
            if(!level.hasChunkAt(p))throw new BuildWorkload.NeedsChunks(p);
            boolean bearing=blocks.apply(p).getCollisionShape(level,p).toAabbs().stream().anyMatch(b->x-p.getX()>=b.minX&&x-p.getX()<=b.maxX&&z-p.getZ()>=b.minZ&&z-p.getZ()<=b.maxZ&&p.getY()+b.maxY>=foot.y()-.125);
            if(!bearing)missing++;
        }
        return missing>=5?new StreetLights.Site(foot,site.inward(),site.style(),true):site;
    }
    /** Include only connected host work pieces whose generated lamps obstruct this ramp.
     * This is the commit half of EditorServer.rampHostFittings: omitted survey lamps must
     * actually be replanned, with their previous placement retained for undo. */
    static EditHistory.Change includeRampHostLights(SpatialRoads spatial,EditHistory.Change change,Collection<RoadGraph.Segment> route){
        var ramps=new LinkedHashMap<UUID,RoadGraph.Segment>();
        // The complete route supplies pieces not yet in this construction step;
        // committed candidates carry the newly connected endpoint sockets and
        // must override their unsocketed pre-connection draft with the same ID.
        for(var parts:List.of(route,change.after()))for(var road:parts)
            if(road.edge().interchange()==null&&(road.edge().profile().roadClass()==CrossSection.RoadClass.RAMP&&road.edge().form()==null
                    ||road.edge().form()!=null&&road.edge().form().kind()==RoadForm.Kind.ACCESS_LINK))
                ramps.put(road.edge().id(),road);
        if(ramps.isEmpty())return change;
        var roots=new LinkedHashSet<UUID>();
        var hostAlignments=new HashSet<UUID>();
        for(var ramp:ramps.values())for(var node:List.of(ramp.start(),ramp.end())){
            // Native bridge/tunnel access shares an ordinary endpoint with
            // its upper/lower target; only its ground end uses a lane socket.
            // Bring both connected target families into the reversible change.
            for(var id:spatial.incident(node.id())){
                var host=spatial.get(id);
                if(host!=null&&!ramps.containsKey(id)){roots.add(id);hostAlignments.add(host.segment().edge().alignment());}
            }
            for(var host:change.after())if(!ramps.containsKey(host.edge().id())
                    &&(host.start().id().equals(node.id())||host.end().id().equals(node.id())))hostAlignments.add(host.edge().alignment());
            if(node.socket()==null)continue;
            for(var host:change.after())if(LaneJunctions.attached(node,host))hostAlignments.add(host.edge().alignment());
            for(var id:spatial.incident(node.socket().hostNode())){
                var host=spatial.get(id);
                if(host!=null&&LaneJunctions.attached(node,host.segment())){roots.add(id);hostAlignments.add(host.segment().edge().alignment());}
            }
        }
        // A newly inserted socket is absent from the live index until this transaction commits.
        // Its removed pre-split piece identifies the same connected authored host component.
        for(var old:change.before())if(hostAlignments.contains(old.edge().alignment())&&spatial.get(old.edge().id())!=null)roots.add(old.edge().id());
        if(roots.isEmpty())return change;
        var family=new TreeSet<UUID>();for(var root:roots)family.addAll(spatial.authoredRoad(root));
        var before=new LinkedHashMap<UUID,RoadGraph.Segment>();var after=new LinkedHashMap<UUID,RoadGraph.Segment>();
        for(var road:change.before())before.put(road.edge().id(),road);for(var road:change.after())after.put(road.edge().id(),road);
        var pavement=new ArrayList<RoadEnvelope.Deck>();
        for(var ramp:ramps.values())pavement.addAll(RoadEnvelope.decks(ramp.ribbon(),ramp.edge().profile(),ramp.edge().clearance()));
        var checks=new ObstacleChecks();
        for(var id:family){
            if(before.containsKey(id)||after.containsKey(id))continue;
            var geometry=spatial.get(id);if(geometry==null)continue;
            var host=geometry.segment();boolean conflict=false;
            for(var lamp:host.edge().streetLights()){
                var parts=lamp.parts().stream().flatMap(part->part.collision().stream()).toList();
                if(checks.blocked(parts,pavement)){conflict=true;break;}
            }
            if(conflict){before.put(id,host);after.put(id,host);}
        }
        if(before.size()==change.before().size())return change;
        return new EditHistory.Change(change.id(),List.copyOf(before.values()),List.copyOf(after.values()),change.previous(),change.next(),change.shared());
    }
    private static EditHistory.Change includeSignNeighbors(GraphStorage store,EditHistory.Change change){
        var before=new LinkedHashMap<UUID,RoadGraph.Segment>();var after=new LinkedHashMap<UUID,RoadGraph.Segment>();
        for(var part:change.before())before.put(part.edge().id(),part);
        for(var part:change.after())after.put(part.edge().id(),part);
        var neighbors=new TreeSet<UUID>();
        // Relocate existing generated lamps when an additional arm expands a junction mouth.
        for(var road:change.after())for(var node:List.of(road.start(),road.end())){
            var incident=store.spatial.incident(node.id());
            if(incident.size()<2||incident.contains(road.edge().id()))continue;
            for(var id:incident){
                var neighbor=store.graph.segment(id);
                if(!before.containsKey(id)&&!after.containsKey(id)&&!neighbor.edge().streetLights().isEmpty())neighbors.add(id);
            }
        }
        for(var group:List.of(change.before(),change.after()))for(var road:group){
            for(var sign:road.edge().gantries())if(sign.kind()==Gantries.Kind.INTERSECTION){
                double r=32+road.edge().profile().width();var p=sign.anchor();
                for(var other:store.spatial.query(p.x()-r,p.z()-r,p.x()+r,p.z()+r)){
                    var e=other.segment().edge();if(e.profile().lighting().side()!=StreetLights.Side.OFF&&!before.containsKey(e.id())&&!after.containsKey(e.id()))neighbors.add(e.id());
                }
            }
        }
        if(neighbors.isEmpty())return change;
        for(var id:neighbors){var s=store.graph.segment(id);before.put(id,s);after.put(id,s);}
        return new EditHistory.Change(change.id(),List.copyOf(before.values()),List.copyOf(after.values()),change.previous(),change.next(),change.shared());
    }
    private static boolean blocksPlannedRoad(List<RoadEnvelope.Deck> lamp,Point3 foot,Map<Long,List<RoadEnvelope.Deck>> reserved,Set<RoadEnvelope.Deck> own,boolean onPaving){
        if(reserved.isEmpty())return false;
        // A staged job may not yet have installed a crossing mainline or ramp in the spatial index.
        for(int x=(int)Math.floor(foot.x()-4)>>4;x<=(int)Math.floor(foot.x()+4)>>4;x++)
            for(int z=(int)Math.floor(foot.z()-4)>>4;z<=(int)Math.floor(foot.z()+4)>>4;z++)
                for(var deck:reserved.getOrDefault(net.minecraft.world.level.ChunkPos.asLong(x,z),List.of()))
                    if(!own.contains(deck)&&lamp.stream().anyMatch(part->obstructs(part,deck,onPaving)))return true;
        return false;
    }
    private static boolean near(StreetLights.Site a,RoadRibbon first,StreetLights.Site b,RoadRibbon second,double distance){
        if(a.origin()!=null||b.origin()!=null)return false; // Manual spacing is intentional.
        if((a.style()==5)!=(b.style()==5)||a.inward().x()*b.inward().x()+a.inward().z()*b.inward().z()<=.5||
                a.foot().distance(b.foot())>=distance)return false;
        if(Math.abs(a.foot().y()-b.foot().y())<.75)return true;
        // Spacing belongs to one surface. Lamps vertically stacked on separate
        // road decks still need their own rows; physical intersections below are
        // checked by the unchanged full lamp/deck/fixture collision tests.
        var middle=a.foot().mix(b.foot(),.5);
        return Math.abs(surfaceHeight(first,middle)-surfaceHeight(second,middle))<.75;
    }
    private static double surfaceHeight(RoadRibbon path,Point3 point){
        var at=path.station(Gantries.project(path,point));
        double lateral=(point.x()-at.center().x())*at.rightX()+(point.z()-at.center().z())*at.rightZ();
        return at.center().y()+lateral*at.crossGrade();
    }
    /** Immutable obstacle lists are reused only during one plan, never across edits. */
    static final class ObstacleChecks {
        private final IdentityHashMap<List<RoadEnvelope.Deck>,DeckClipIndex> indexes=new IdentityHashMap<>();
        List<RoadEnvelope.Deck> candidates(RoadEnvelope.Deck lamp,List<RoadEnvelope.Deck> obstacles,ArrayList<RoadEnvelope.Deck> scratch){
            if(obstacles.size()<64)return obstacles;
            scratch.clear();
            indexes.computeIfAbsent(obstacles,DeckClipIndex::new).collect(lamp.a(),lamp.b(),lamp.c(),lamp.c(),scratch);
            return scratch;
        }
        boolean blocked(List<RoadEnvelope.Deck> lights,List<RoadEnvelope.Deck> obstacles){
            return blocked(lights,obstacles,false);
        }
        boolean blocked(List<RoadEnvelope.Deck> lights,List<RoadEnvelope.Deck> obstacles,boolean onPaving){
            if(lights.isEmpty()||obstacles.isEmpty())return false;
            if(obstacles.size()<64){
                for(var lamp:lights)for(var surface:obstacles)if(obstructs(lamp,surface,onPaving))return true;
                return false;
            }
            var nearby=new ArrayList<RoadEnvelope.Deck>();
            // collect keeps original obstacle order and duplicate occurrences;
            // each lamp still visits the same first exact obstruction.
            for(var lamp:lights)for(var surface:candidates(lamp,obstacles,nearby))
                if(obstructs(lamp,surface,onPaving))return true;
            return false;
        }
    }
    private static boolean obstructs(RoadEnvelope.Deck lamp,RoadEnvelope.Deck surface,boolean onPaving){
        if(RoadEnvelope.check(lamp,surface)==null)return false;
        if(onPaving&&surface.contact()==RoadEnvelope.Contact.SIDEWALK){
            // A lamp may sit on a sibling's pavement. Keep the physical slab, including overhead slabs.
            var slab=new RoadEnvelope.Deck(surface.a(),surface.b(),surface.c(),0,surface.strip(),surface.thickness());
            return RoadEnvelope.check(lamp,slab)!=null;
        }
        return true;
    }
    private static double cut(RoadGraph.Segment road,RoadGraph.Node node,GraphStorage store,Set<UUID> replacing,Map<UUID,SpatialRoads.Geometry> authored){
        var arms=new ArrayList<RoadGraph.Segment>();
        for(var key:store.spatial.incident(node.id()))if(!replacing.contains(key))arms.add(store.graph.segment(key));
        for(var geometry:authored.values()){
            var s=geometry.segment();if(s.start().id().equals(node.id())||s.end().id().equals(node.id()))arms.add(s);
        }
        if(arms.size()==2)return 0;
        var hub=RoadJunctions.hub(node,arms);
        if(hub==null)return 1;
        double cut=hub.cuts().getOrDefault(road.edge().id(),0d);
        return JunctionMarkings.crossingEnd(road,road.start().id().equals(node.id()),cut)+1;
    }
    private StreetLighting(){}
}
