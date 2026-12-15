package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import net.minecraft.world.level.ChunkPos;
import java.util.*;

/** Replay real chunk membership changes and compare retained caches to a fresh client index. */
public final class InterchangeStreamingVerification {
    private static int checks;
    private static void check(boolean ok,String message){checks++;if(!ok)throw new AssertionError(message);}
    record Cached(List<RoadEnvelope.Deck> masks,List<RoadFixtures.Part> parts,long stamp){}
    private static Set<UUID> view(SpatialRoads server,int center,int radius){
        var result=new TreeSet<UUID>();
        for(int x=center-radius;x<=center+radius;x++)for(int z=-radius;z<=radius;z++)result.addAll(server.in(ChunkPos.asLong(x,z)));
        return result;
    }
    private static void streaming(){
        var roads=InterchangeLayout.place(InterchangeLayout.Style.CLOVERLEAF,new UUID(0,49),new Point3(0,0,0),0,false).roads();
        var server=new SpatialRoads();for(var road:roads)server.install(road);
        var client=new SpatialRoads();Set<UUID> loaded=Set.of();var previous=new HashMap<UUID,Cached>();
        int reused=0,changed=0;
        for(int x:new int[]{-32,-28,-24,-18,-12,-6,-2,0,4,10,16,22,28,32,28,22}){
            var wanted=view(server,x,6);var removed=new HashSet<>(loaded);removed.removeAll(wanted);var added=new TreeSet<>(wanted);added.removeAll(loaded);
            for(var id:removed){client.remove(id);previous.remove(id);}for(var id:added)client.install(server.get(id).segment());
            client.epoch(); // Renderer/collision frame boundary resolves the whole batch once.
            var fresh=new SpatialRoads();for(var id:wanted)fresh.install(server.get(id).segment());
            for(var id:wanted){
                var masks=client.goreMasks(id);var parts=client.fixtures(id);var stamp=client.renderStamp(id);var old=previous.get(id);
                check(masks.equals(fresh.goreMasks(id)),"streamed gore masks differ from fresh geometry at camera chunk "+x);
                check(parts.equals(fresh.fixtures(id)),"streamed roadside paint/rails differ from fresh geometry at camera chunk "+x);
                if(old!=null){
                    if(!old.masks.equals(masks)||!old.parts.equals(parts)){changed++;check(stamp>old.stamp,"changed native geometry did not advance its render revision");}
                    else if(old.masks==masks&&old.parts==parts)reused++;
                }
                previous.put(id,new Cached(masks,parts,stamp));
            }
            if(!wanted.isEmpty()){
                var id=wanted.iterator().next();var road=server.get(id).segment();var old=previous.get(id);long epoch=client.epoch();
                client.install(new RoadGraph.Segment(road.start(),road.end(),road.edge()));
                check(client.epoch()==epoch&&client.goreMasks(id)==old.masks&&client.fixtures(id)==old.parts,"duplicate surface synchronization invalidated an unchanged road");
            }
            loaded=wanted;
        }
        check(reused>10,"moving only distant chunk membership still discarded every local cache");
        check(changed>0,"streaming regression did not exercise a changed real ramp mouth");
        for(var id:loaded)client.remove(id);client.epoch();check(client.empty(),"leaving the interchange retained streamed road geometry");
    }
    public static int run(){checks=0;streaming();return checks;}
    public static void main(String[] args){System.out.println("Interchange streaming checks="+run());}
    private InterchangeStreamingVerification(){}
}
