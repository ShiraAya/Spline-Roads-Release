package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import com.sora.splineroads.graph.InterchangeLayout.*;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;

/** The same NE channelized crossing for the client and the GameTest server. */
public final class WideSignalFixture {
    public static RoadGraph.Node install(ServerPlayer p,boolean turn){
        var center=new RoadGraph.Node(UUID.randomUUID(),new Point3(turn?359:1059,-60,-87));
        if(p instanceof net.minecraftforge.common.util.FakePlayer)p.moveTo(center.position().x(),-50,-87);
        else p.teleportTo(center.position().x(),-50,-87);
        var profile=new Options(8,CrossSection.RoadClass.ORDINARY,Divider.YELLOW,false).profile(false);
        List<RoadGraph.Segment> inputs=new ArrayList<>();
        for(int[] d:List.of(new int[]{130,0},new int[]{0,130},new int[]{-130,0},new int[]{0,-130})){
            var end=new RoadGraph.Node(UUID.randomUUID(),center.position().add(new Point3(d[0],0,d[1])));
            var line=RoadCurve.line(center.position(),end.position());
            inputs.add(new RoadGraph.Segment(center,end,new RoadGraph.Edge(UUID.randomUUID(),p.getUUID(),center.id(),end.id(),
                line.out(),line.in(),profile,5,RoadGraph.Structure.GROUND)));
        }
        if(turn){
            var base=RoadJunctions.hub(center,inputs);
            var choice=SlipTurns.choices(base,inputs,false).stream().filter(c->c.label().equals("东 → 北")).findFirst().orElseThrow();
            inputs=SlipTurns.plan(base,inputs,choice,false,p.getUUID());
        }
        DiamondFeedbackFixture.build(p,new EditHistory.Change(UUID.randomUUID(),List.of(),inputs));
        return center;
    }
    private WideSignalFixture(){}
}
