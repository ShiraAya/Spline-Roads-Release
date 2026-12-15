package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

/** Survey one physical support for a main deck and its two parallel diamond ramps. */
final class DiamondPierFrames {
    private record Ramp(RoadGraph.Segment road,RoadRibbon path,List<RoadEnvelope.Deck> decks){}
    private record Crossing(Ramp ramp,Point3 point,double lateral,double halfWidth){}
    private record Foot(double lateral,double floor){}

    static List<BridgePiers.Pier> plan(ServerLevel level,Function<BlockPos,BlockState> blocks,SpatialRoads.Geometry main,
            List<BridgePiers.Pier> original,Collection<RoadGraph.Segment> route,List<RoadEnvelope.Deck> obstacles,List<RoadEnvelope.Deck> seats){
        var edge=main.segment().edge();var piece=edge.interchange();
        if(original.isEmpty()||piece==null||!DiamondLayout.matches(piece.style())||piece.order()!=0
                ||edge.structure()!=RoadGraph.Structure.ELEVATED||edge.profile().bridge().type()!=BridgeDesign.Type.STANDARD)return original;
        var ramps=new ArrayList<Ramp>();
        for(var road:route){
            var other=road.edge().interchange();
            if(other!=null&&other.group().equals(piece.group())&&other.diamondRamp()){
                var path=road.ribbon();ramps.add(new Ramp(road,path,RoadEnvelope.decks(path,road.edge().profile(),road.edge().clearance())));
            }
        }
        if(ramps.isEmpty())return original;
        var indexed=new DeckClipIndex(obstacles);var seatIndex=new DeckClipIndex(seats.stream().filter(RoadEnvelope.Deck::plantingSeat).toList());
        var result=new ArrayList<BridgePiers.Pier>(original.size());
        for(var old:original){
            var row=main.ribbon().station(old.station());
            var crossing=new Crossing[2];boolean ambiguous=false;
            for(var ramp:ramps){
                var hit=crossing(row,ramp);if(hit==null)continue;
                int side=hit.lateral<0?0:1;
                if(crossing[side]!=null&&!crossing[side].ramp.road.edge().alignment().equals(ramp.road.edge().alignment())){ambiguous=true;break;}
                crossing[side]=hit;
            }
            BridgePiers.Pier shared=null;
            if(!ambiguous&&crossing[0]!=null&&crossing[1]!=null)
                shared=survey(level,blocks,main,row,old,crossing[0],crossing[1],indexed,seatIndex);
            result.add(shared==null?old:shared);
        }
        return List.copyOf(result);
    }
    private static Crossing crossing(RoadRibbon.Station row,Ramp ramp){
        var axis=row.center();var forward=new Point3(row.rightZ(),0,-row.rightX());var rows=ramp.path.stations();
        for(int i=1;i<rows.size();i++){
            var a=rows.get(i-1);var b=rows.get(i);
            double from=RampMouths.dot(a.center().sub(axis),forward),to=RampMouths.dot(b.center().sub(axis),forward);
            if(from*to>1e-9||Math.abs(to-from)<1e-8)continue;
            double frac=Math.max(0,Math.min(1,-from/(to-from)));
            var s=ramp.path.station(a.length()+frac*(b.length()-a.length()));
            if(Math.abs(s.rightX()*row.rightX()+s.rightZ()*row.rightZ())<.94)continue;
            var delta=s.center().sub(axis);double lateral=delta.x()*row.rightX()+delta.z()*row.rightZ();
            return new Crossing(ramp,s.center(),lateral,ramp.road.edge().profile().width()*s.widthScale()/2);
        }
        return null;
    }
    private static BridgePiers.Pier survey(ServerLevel level,Function<BlockPos,BlockState> blocks,SpatialRoads.Geometry main,
            RoadRibbon.Station row,BridgePiers.Pier old,Crossing left,Crossing right,DeckClipIndex obstacles,DeckClipIndex seats){
        // Only the two approved cross-sections. Equality here is survey precision, not a grading rule.
        if(Math.abs(left.point.y()-right.point.y())>.001||left.point.y()>row.center().y()+.001)return null;
        var axis=row.center();double reach=Math.max(1.4,main.segment().edge().profile().width()*row.widthScale()*.39);
        double high=BridgePiers.bearingHeight(main.ribbon(),main.decks(),old.station(),reach,false,false,
                main.segment().edge().profile().bridge().girderDepth(),axis.y()-RoadEnvelope.THICKNESS);
        // Survey the lowest actual soffit over the beam's entire longitudinal bearing footprint.
        var beam=new RoadFixtures.Part(at(row,left.lateral-left.halfWidth-1,high),at(row,right.lateral+right.halfWidth+1,high),2.1,.8,0xffffffff,true,true);
        double l=soffit(left,beam),r=soffit(right,beam);
        if(!Double.isFinite(l)||!Double.isFinite(r)||Math.abs(l-r)>.002)return null;
        double low=Math.min(high,Math.min(l,r)-1e-6);
        double centerFloor=BridgeFoundations.foundation(level,blocks,at(row,0,low),2.15,seats,row.rightX(),row.rightZ());
        if(!Double.isFinite(centerFloor)||low-centerFloor<=2)return null;
        boolean cut=main.segment().edge().terrainWork();
        var lowerBeam=new RoadFixtures.Part(at(row,left.lateral,low-.8),at(row,right.lateral,low-.8),2.1,.8,0xffffffff,true,true);
        if(!BridgeFoundations.fitsParts(level,blocks,List.of(lowerBeam),obstacles,cut))return null;
        var a=foot(level,blocks,row,left,low,obstacles,seats,cut);if(a==null)return null;
        var b=foot(level,blocks,row,right,low,obstacles,seats,cut);if(b==null)return null;
        var frame=new BridgePiers.SharedFrame(left.ramp.road.edge().alignment(),right.ramp.road.edge().alignment(),a.lateral,b.lateral,a.floor,b.floor,low);
        var pier=new BridgePiers.Pier(old.station(),at(row,0,high),centerFloor,row.rightX(),row.rightZ(),reach,false,null,0,frame);
        return BridgeFoundations.fitsParts(level,blocks,pier.parts(),obstacles,cut)?pier:null;
    }
    private static double soffit(Crossing c,RoadFixtures.Part beam){
        double min=Double.POSITIVE_INFINITY;
        var contact=beam.collision();
        for(var face:c.ramp.decks)for(var strip:contact){
            var overlap=RoadEnvelope.overlap(face,strip);
            if(RoadEnvelope.hasArea(overlap))for(var p:overlap)min=Math.min(min,p.y()-face.thickness());
        }
        return min;
    }
    private static Foot foot(ServerLevel level,Function<BlockPos,BlockState> blocks,RoadRibbon.Station row,
            Crossing ramp,double low,DeckClipIndex obstacles,DeckClipIndex seats,boolean cut){
        int side=ramp.lateral<0?-1:1;
        for(double d=0;d<=ramp.halfWidth+12;d+=.5){
            double x=ramp.lateral+side*d;var head=at(row,x,low);
            double floor=BridgeFoundations.foundation(level,blocks,head,2.15,seats,row.rightX(),row.rightZ());
            if(!Double.isFinite(floor)||low-floor<=2)continue;
            var base=at(row,x,floor);
            var shaft=List.of(BridgePiers.post(base,1.9,low-.8-floor,row.rightX(),row.rightZ()),BridgePiers.post(base,2.15,.36,row.rightX(),row.rightZ()));
            if(BridgeFoundations.fitsParts(level,blocks,shaft,obstacles,cut))return new Foot(x,floor);
        }
        return null;
    }
    static boolean carried(Point3 center,List<BridgePiers.Pier> frames,double distance){
        for(var p:frames){
            var d=center.sub(p.soffit());
            if(Math.abs(d.x()*p.rightZ()-d.z()*p.rightX())<distance)return true;
        }
        return false;
    }
    private static Point3 at(RoadRibbon.Station row,double offset,double y){
        return new Point3(row.center().x()+row.rightX()*offset,y,row.center().z()+row.rightZ()*offset);
    }
    private DiamondPierFrames(){}
}
