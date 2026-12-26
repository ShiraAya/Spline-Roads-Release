package com.sora.splineroads.editor;

import com.sora.splineroads.graph.ForceBuild;
import com.sora.splineroads.editor.StreetZone.*;
import com.sora.splineroads.graph.Footprint.Cell;
import com.sora.splineroads.graph.RoadGraph.Segment;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Edit one member of a detached, server-owned preview. All accepted moves
 * still go through the ordinary survey, road batch and undo journal. */
final class ZoneMove {
    private ZoneMove(){}

    static IllegalArgumentException error(String reason,BlockPos p){
        return new IllegalArgumentException(reason+" · "+p.toShortString());
    }

    static List<ZoneLayout.Group> replan(Request request,Collection<Segment> snapshot,UUID first,UUID last,
                                         ListTag original,int[] move){
        return replan(request,snapshot,first,last,original,move,null);
    }

    static List<ZoneLayout.Group> replan(Request request,Collection<Segment> snapshot,UUID first,UUID last,
                                         ListTag original,int[] move,ListTag origin){
        var rows=new ArrayList<ZoneLayout.Group>();
        for(int i=0;i<original.size();i++)
            rows.add(new ZoneLayout.Group(ungraded(Lot.read(original.getCompound(i))),List.of()));
        int row=move[0],index=move[1],dx=move[2],dz=move[3];
        if(dx==0&&dz==0)return rows;
        if(row<0||row>=rows.size()||index<0||index>rows.get(row).lot().wings().size())
            throw new IllegalArgumentException("请重新选择楼栋");
        var lot=rows.get(row).lot();
        var held=new ZoneLayout.Reservations(request.held());
        for(var p:lot.coverage())if(held.contains(p))throw error("请先取消该地块留空",p);
        if(Math.abs((long)dx)>60000000L||Math.abs((long)dz)>60000000L)
            throw new IllegalArgumentException("超出世界边界");
        Lot moved;
        var initial=origin==null?null:ungraded(Lot.read(origin.getCompound(row)));
        if(initial!=null&&returnsHome(initial,lot,index,dx,dz)){
            // Re-projecting a block-centred door onto a diagonal street can
            // change the apron by a tile. Restore its surveyed geometry and
            // decoration order, then run the normal live checks on it.
            var restored=new HashSet<BlockPos>();
            for(var p:initial.coverage())restored.add(p.atY(0));
            for(int i=0;i<rows.size();i++)if(i!=row)
                for(var p:rows.get(i).lot().coverage())if(!ForceBuild.enabled()&&restored.contains(p.atY(0)))
                    throw error("原位置已被相邻地块占用",p);
            moved=initial;
        }else if(ZoneFarm.isFarm(lot)){
            var door=ZoneFarm.house(lot).door().offset(dx,0,dz);
            moved=lot.adjustment(door.equals(lot.door())?null:door,true);
            farmWalk(moved);
        }else if(!lot.wings().isEmpty())moved=compound(lot,index,dx,dz);
        else moved=ZoneLayout.drag(request,snapshot,first,last,rows,row,dx,dz,held);
        for(var p:moved.coverage())if(held.contains(p))throw error("占用预留地块",p);
        rows.set(row,new ZoneLayout.Group(moved,List.of()));
        return rows;
    }

    private static boolean returnsHome(Lot original,Lot lot,int index,int dx,int dz){
        if(ZoneFarm.isFarm(lot))return ZoneFarm.house(lot).door().offset(dx,0,dz).atY(0)
                .equals(ZoneFarm.house(original).door().atY(0));
        var before=original.members();var now=lot.members();
        if(before.size()!=now.size())return false;
        for(int i=0;i<before.size();i++){
            var p=now.get(i).door();
            if(i==index)p=p.offset(dx,0,dz);
            if(!p.atY(0).equals(before.get(i).door().atY(0)))return false;
        }
        return true;
    }

    static boolean onApproach(Lot lot,BlockPos at){
        if(lot.estate()!=null||!lot.wings().isEmpty()||ZoneFarm.isFarm(lot))return false;
        for(var p:lot.path())if(p.getX()==at.getX()&&p.getZ()==at.getZ())return true;
        return false;
    }

    // Trim the detached house's planned paving to the connected component
    // from its door to its original kerb. Never claim new tiles during repair.
    static List<Lot> detour(Lot lot,Set<Cell> occupied){
        var open=new HashSet<BlockPos>();
        for(var p:lot.path())if(!occupied.contains(new Cell(p.getX(),p.getZ())))open.add(p);
        var door=lot.door().relative(lot.facing()).below();
        var kerb=lot.path().get(lot.path().size()-1);
        if(!open.remove(door))return List.of();
        var queue=new ArrayDeque<BlockPos>();
        var walk=new ArrayList<BlockPos>();
        queue.add(door);
        while(!queue.isEmpty()){
            var p=queue.remove();
            walk.add(p);
            for(var d:Direction.Plane.HORIZONTAL){
                var q=p.relative(d);
                if(open.remove(q))queue.add(q);
            }
        }
        if(!walk.remove(kerb))return List.of();
        walk.add(kerb);
        return List.of(new Lot(lot.use(),lot.variant(),lot.seed(),lot.width(),lot.depth(),lot.floors(),
                lot.door(),lot.facing(),walk,lot.station(),lot.side(),lot.angle(),List.of()).adjustment(null,true));
    }

    // Path heights and support digests belong to the previous survey.
    // Do not apply its lift a second time on revalidation or a second drag.
    private static Lot ungraded(Lot lot){
        int dy=lot.lift();
        if(lot.ground()==0&&dy==0)return lot;
        var gate=lot.estate();
        int y=lot.door().getY()-dy-1;
        return new Lot(lot.use(),lot.variant(),lot.seed(),lot.width(),lot.depth(),lot.floors(),
                lot.door().below(dy),lot.facing(),lot.path().stream().map(p->p.atY(y)).toList(),
                lot.station(),lot.side(),lot.angle(),lot.wings().stream().map(ZoneMove::ungraded).toList(),
                lot.apronSize(),0,0,List.of(),gate==null?null:new Estate(gate.gate().below(dy),gate.width(),gate.depth()),
                lot.farmDoor()==null?null:lot.farmDoor().below(dy),lot.adjusted());
    }

    private static Lot compound(Lot lot,int index,int dx,int dz){
        var members=new ArrayList<>(lot.members());
        var base=members.get(index);
        var shifted=new Lot(base.use(),base.variant(),base.seed(),base.width(),base.depth(),base.floors(),
                base.door().offset(dx,0,dz),base.facing(),List.of(),base.station(),base.side(),base.angle(),List.of());
        members.set(index,shifted);
        var shell=new HashSet<BlockPos>();
        for(int i=0;i<members.size();i++)if(i!=index)shell.addAll(members.get(i).footprint());
        var path=new LinkedHashSet<>(lot.path());
        path.addAll(base.footprint());
        var kerb=lot.path().get(lot.path().size()-1);
        var apron=new HashSet<>(lot.path().subList(0,lot.apronSize()-1));
        for(var p:shifted.footprint()){
            boolean shared=shell.contains(p);
            if(shared&&!ForceBuild.enabled())throw error("与其他楼栋重叠",p);
            // The first footprint owns a shared cell. It is already absent
            // from the court. Keep the kerb as the last path entry.
            if(!path.remove(p)&&!shared||p.equals(kerb)&&!ForceBuild.enabled())
                throw error("超出当前地块或占用接路口",p);
            apron.remove(p);
        }
        path.remove(kerb);path.add(kerb);
        var main=members.get(0);
        var result=new Lot(main.use(),main.variant(),main.seed(),main.width(),main.depth(),main.floors(),
                main.door(),main.facing(),List.copyOf(path),main.station(),main.side(),main.angle(),
                members.subList(1,members.size()),apron.size()+1,0,0,List.of(),lot.estate(),null,true);
        access(result,shifted);
        return result;
    }

    static Set<BlockPos> farmWalk(Lot lot){
        var house=ZoneFarm.house(lot);
        var cells=new HashSet<>(lot.footprint());
        for(var p:house.footprint())if(!cells.remove(p))throw error("农舍超出田界",p);
        var walk=new HashSet<BlockPos>();
        for(var p:cells)walk.add(p.atY(0));
        var roots=new LinkedHashSet<BlockPos>();
        for(var p:lot.path())roots.add(p.atY(0));
        return routes(walk,roots,List.of(house));
    }

    private static Set<BlockPos> access(Lot lot,Lot moved){
        var walk=new HashSet<BlockPos>();
        Set<BlockPos> roots;
        if(lot.estate()!=null)roots=ZoneEstate.access(lot,moved,walk);
        else{
            for(var p:lot.path())walk.add(p.atY(0));
            roots=Set.of(lot.path().get(lot.path().size()-1).atY(0));
        }
        return routes(walk,roots,lot.members());
    }

    // Multi-source flood from the uninterrupted gate sidewalks, or the
    // original kerb for a compact court. Diagonal corner contact is insufficient.
    private static Set<BlockPos> routes(Set<BlockPos> walk,Set<BlockPos> roots,List<Lot> members){
        var parent=new HashMap<BlockPos,BlockPos>();
        var queue=new ArrayDeque<BlockPos>();
        for(var p:roots){parent.put(p,null);queue.add(p);}
        while(!queue.isEmpty()){
            var p=queue.remove();
            for(var d:Direction.Plane.HORIZONTAL){
                var q=p.relative(d);
                if(walk.contains(q)&&!parent.containsKey(q)){parent.put(q,p);queue.add(q);}
            }
        }
        var clear=new HashSet<BlockPos>();
        for(var member:members){
            var entry=member.door().relative(member.facing());
            var p=entry.atY(0);
            if(!parent.containsKey(p)){
                if(ForceBuild.enabled())continue;
                throw error("门前无法接通步道",entry);
            }
            while(p!=null&&clear.add(p))p=parent.get(p);
        }
        return clear;
    }

    static void pave(Lot lot,Map<BlockPos,BlockState> blocks){
        var clear=access(lot,null);
        for(var p:lot.path())if(clear.contains(p.atY(0))){
            blocks.put(p,Blocks.SMOOTH_STONE.defaultBlockState());
            // Replace only planned court decorations. Retain the underlying
            // survey's air edits for vegetation which must be cleared.
            for(int h=1;h<=3;h++)blocks.computeIfPresent(p.above(h),(k,s)->s.isAir()?s:Blocks.AIR.defaultBlockState());
        }
    }
}
