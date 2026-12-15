package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import static com.sora.splineroads.editor.UltraTurnAccessTests.*;

/** A real, isolated quadrant of the disposable SR-Ultra save for each of sites 1, 2 and 6. */
public final class UltraNaviFixture {
    public static final List<Integer> SITES=List.of(1,6,2);
    public static Point3 center(int site){return new Point3(site==1?-92:92,-60,site==6?-92:92);}
    public record Audit(long revision,List<JunctionMarkings.Patch> paint,String movements){}
    public static Audit install(ServerPlayer player){
        var level=player.serverLevel();var store=GraphStorage.in(level);
        if(level.getSeed()!=22||store.graph.edges().size()!=8)throw new IllegalStateException("Use a fresh SR-Ultra seed copy");
        var roads=new ArrayList<RoadGraph.Segment>();
        for(int site:SITES){
            var profile=site==6?StandardSections.divided(4,CrossSection.RoadClass.ORDINARY,"yellow"):CrossSection.TWO_LANE;
            roads.addAll(arms(site,profile,site!=2,Map.of(),false,player.getUUID(),center(site),52));
        }
        DiamondFeedbackFixture.build(player,new EditHistory.Change(UUID.randomUUID(),List.of(),List.copyOf(roads)));
        return audit(player,false);
    }
    public static Audit audit(ServerPlayer player,boolean closed){
        var store=GraphStorage.in(player.serverLevel());
        var all=new ArrayList<JunctionMarkings.Patch>();var moves=new TreeMap<Integer,Set<String>>();
        for(int site:SITES){
            var hub=store.spatial.hubs().stream().filter(h->h.node().id().equals(new UUID(site,0))).findFirst().orElseThrow();
            var source=port(site,0);
            var lane=site==6?"lane_1":"reverse";
            var to=site==6?"lane_2":"forward";
            var forward=new TreeSet<String>();
            for(var turn:hub.turns())if(turn.key().from().equals(source)&&turn.key().lane().equals(lane)){
                forward.add(turn.movement());
                if(turn.key().to().equals(source)&&!turn.key().target().equals(to))
                    throw new IllegalStateException("Incorrect U-turn destination "+turn.key());
            }
            Set<String> expected=switch(site){
                case 1 -> Set.of("直行","右转");
                case 6 -> Set.of("掉头");
                default -> closed?Set.of("直行","左转","右转"):Set.of("直行","左转","右转","掉头");
            };
            if(!forward.equals(expected))throw new IllegalStateException("Unexpected movements at "+site+" "+forward);
            var rules=closed&&site==2?Map.of(key(2,0,0),false):Map.<RoadGraph.TurnKey,Boolean>of();
            if(!hub.node().rules().equals(rules)||hub.paint().stream().noneMatch(p->p.kind()==JunctionMarkings.Kind.ARROW))
                throw new IllegalStateException("Missing paint or unexpected player rules at "+site+" "+hub.node().rules());
            all.addAll(hub.paint());moves.put(site,forward);
        }
        return new Audit(store.graph.revision(),List.copyOf(all),moves.toString());
    }
    private UltraNaviFixture(){}
}
