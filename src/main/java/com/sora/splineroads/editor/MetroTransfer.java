package com.sora.splineroads.editor;

import com.sora.splineroads.graph.ForceBuild;
import static com.sora.splineroads.editor.MetroPlan.*;
import static net.minecraft.world.level.block.Blocks.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/**
 * The paid side of the original station continues past the return fence
 * (local U = -5) to the doors at U = -7. Both ends of a transfer are
 * concourse wall centres, not street mouths or train boarding positions.
 * The centreline is also the exact stair/landing plan used for the preview.
 */
final class MetroTransfer {
    private MetroTransfer(){}
    private static final int PORT=-7;
    static Direction along(BlockPos a,BlockPos b){
        return a.getX()==b.getX()?(a.getZ()<b.getZ()?Direction.SOUTH:Direction.NORTH)
                :(a.getX()<b.getX()?Direction.EAST:Direction.WEST);
    }
    private static int dot(BlockPos a,BlockPos b,Direction d){
        return (b.getX()-a.getX())*d.getStepX()+(b.getZ()-a.getZ())*d.getStepZ();
    }
    private static BlockPos port(Stop s,Direction axis,Direction out){
        return s.surface().atY(s.hallY()).relative(axis,PORT).relative(out,s.halfWidth());
    }
    private static boolean used(MetroPlan plan,Site site,BlockPos port,Direction out){
        for(var other:plan.request().sites()){
            var trace=other.transfer();
            if(!trace.isEmpty()){
                if(trace.get(0).equals(port)||trace.get(trace.size()-1).equals(port))return true;
            }else if(!site.id().equals(other.id())&&site.transfer().isEmpty()
                    &&other.stop().hallY()==site.stop().hallY()&&site.forward()==other.forward()){
                // Historical parallel groups did not store a connection polyline.
                var b=other.stop();
                int distance=dot(site.stop().surface(),b.surface(),out);
                if(distance>0&&dot(site.stop().surface(),b.surface(),site.forward())==0)return true;
            }
        }
        return false;
    }

    static List<BlockPos> route(MetroPlan plan){
        // Completed work owns a fixed portal pair and flight, even if a
        // later group uses the other side or the heuristic changes.
        if(!plan.passage().isEmpty())return plan.passage();
        var site=plan.request().sites().get(0);
        var old=site.stop();
        var next=plan.request().stops().get(0);
        var axis=site.forward();
        var right=axis.getClockWise();
        var turn=axis.getOpposite();
        boolean parallel=plan.forward()==axis;
        int side=Integer.signum(dot(old.surface(),next.surface(),right));
        // Put the tower on the negative half of each alignment, away from
        // both the street entrances and the platform/rail volumes.
        int preferred=parallel||plan.forward()==right?-1:1;
        BlockPos blocked=null;
        // Prefer a free existing port. When overlap is requested reuse the
        // original opening only if all normal alternatives failed.
        int[] choices=side==0?new int[]{preferred,-preferred}:new int[]{side};
        int attempts=choices.length+(ForceBuild.enabled()?1:0);
        for(int i=0;i<attempts;i++){
            int sign=choices[i%choices.length];
            var out=sign>0?right:right.getOpposite();
            var a=port(old,axis,out);
            if(i<choices.length&&(used(plan,site,a,out)||!MetroAccess.paidPort(site,sign))){
                blocked=a;continue;
            }
            var other=parallel?(side==0?out:out.getOpposite()):turn;
            var b=port(next,plan.forward(),other);
            var line=new ArrayList<BlockPos>();
            line.add(a);
            if(parallel&&side!=0&&a.getY()==b.getY()){
                line.add(b);
                return List.copyOf(line);
            }
            BlockPos p,q;
            if(parallel){
                if(side==0){
                    int reach=Math.max(old.halfWidth(),next.halfWidth())+5;
                    p=a.relative(out,reach-old.halfWidth());
                    q=b.relative(out,reach-next.halfWidth()+5);
                }else{
                    p=a.relative(out,5);
                    q=b.relative(other,5);
                }
                line.add(p);
            }else{
                // The elbow to B runs outside its tracks; the stair flights
                // occupy the quadrant beyond *both* station side walls.
                int da=dot(a,b,out);
                int db=dot(a,b,turn);
                int toA=side==0?Math.max(0,da)+10:5;
                int toB=side==0?toA-5:toA+5;
                var elbow=a.relative(out,toA);
                p=elbow.relative(turn,db+5);
                q=a.relative(out,toB).relative(turn,db+5).atY(b.getY());
                line.add(elbow);line.add(p);
            }
            if(p.getY()!=q.getY())stair(line,p,q,turn);
            else line.add(q);
            if(!parallel)line.add(b.relative(other,5));
            line.add(b);
            return List.copyOf(line);
        }
        throw new MetroSurvey.Conflict(blocked,"付费区联络口已使用或被入口楼梯占用，请选择另一侧或相邻站台组");
    }

    /** Two equal flights (one step longer on odd rises) with a full-width
     * half landing. Landings extend at least three cells past each nosing. */
    private static void stair(List<BlockPos> line,BlockPos p,BlockPos q,Direction d){
        int dy=q.getY()-p.getY(),rise=Integer.signum(dy);
        int n=(Math.abs(dy)+1)/2;
        int middle=p.getY()+n*rise;
        line.add(p.relative(d,3));
        line.add(p.relative(d,n+3).atY(middle));
        line.add(p.relative(d,n+6).atY(middle));
        line.add(q.relative(d,n+6).atY(middle));
        line.add(q.relative(d,n+3).atY(middle));
        if(q.getY()!=middle)line.add(q.relative(d,3+Math.abs(dy)%2));
        line.add(q);
    }

    // A conservative exclusion for new supports. The survey still checks
    // live blocks (including player additions and any existing corridor).
    static boolean intersects(Site site,BlockPos p){
        var s=site.stop();
        int u=Math.abs(dot(s.surface(),p,site.forward()));
        int v=Math.abs(dot(s.surface(),p,site.forward().getClockWise()));
        int y=p.getY(),rail=s.y(),hall=s.hallY();
        if(u<=11&&v<=s.halfWidth()+1&&y>=hall-1&&y<=hall+5)return true;
        if(u<=site.length()/2+4&&v<=s.halfWidth()&&y>=rail-3&&y<=rail+7)return true;
        if(y>=Math.min(hall,s.surface().getY())-1&&y<=Math.max(hall,s.surface().getY())+7){
            if(s.exits().isEmpty())return u<=Math.abs(hall-s.surface().getY())+6&&v<=s.halfWidth()+6;
            for(var exit:s.exits()){
                if(Math.abs(exit.getX()-p.getX())<=3&&Math.abs(exit.getZ()-p.getZ())<=3)return true;
            }
        }
        return false;
    }

    private record Tile(boolean open,Direction stair){}
    private static void place(Map<BlockPos,Tile> tiles,BlockPos pos,boolean open,Direction rise){
        var old=tiles.get(pos);
        if(old==null||open&&!old.open())tiles.put(pos,new Tile(open,rise));
    }

    static void build(MetroWorks.Layout layout,MetroPlan plan,List<BlockPos> line){
        var tiles=new LinkedHashMap<BlockPos,Tile>();
        for(int j=1;j<line.size();j++){
            var a=line.get(j-1);var b=line.get(j);
            var d=along(a,b);
            int run=dot(a,b,d);
            int dy=b.getY()-a.getY(),step=Integer.signum(dy);
            if(run<=0||Math.abs(dy)>0&&Math.abs(dy)!=run)
                throw new MetroSurvey.Conflict(a,"换乘楼梯与站厅标高不符");
            boolean corner=j>1&&d!=along(line.get(j-2),a);
            if(corner)for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)
                place(tiles,a.offset(x,0,z),Math.abs(x)<2&&Math.abs(z)<2,null);
            // The previous project owns the first doorway and its landing.
            // The new station generates its own socket in the hall wall.
            for(int i=j==1?2:0;i<run;i++){
                var pos=a.relative(d,i).above(i*step+Math.min(step,0));
                Direction rise=step==0?null:step>0?d:d.getOpposite();
                for(int w=-2;w<=2;w++)place(tiles,pos.relative(d.getClockWise(),w),Math.abs(w)<2,rise);
            }
        }
        var next=plan.request().stops().get(0);
        tiles.forEach((p,t)->section(layout,p,t,next.surface().getY()));
        var a=line.get(0);
        var d=along(a,line.get(1));
        var end=line.get(line.size()-1);
        var back=along(end,line.get(line.size()-2));
        var first=plan.request().sites().get(0).stop();
        board(layout,a.relative(d,3),d,next);
        board(layout,end,back,first);
    }

    private static void board(MetroWorks.Layout out,BlockPos floor,Direction travel,Stop destination){
        var sign=floor.above(3);
        for(int x=-1;x<=1;x++){
            var p=sign.relative(travel).relative(travel.getClockWise(),x);
            out.blocks().put(p,x==0?BLUE_CONCRETE.defaultBlockState():SEA_LANTERN.defaultBlockState());
        }
        MetroWorks.sign(out,sign,travel.getOpposite(),"↑ 站内换乘",destination.one()+" / "+destination.two()+" 站台","Transfer");
    }
    private static void section(MetroWorks.Layout out,BlockPos p,Tile tile,int grade){
        boolean buried=p.getY()<grade;
        boolean rib=Math.floorMod(p.getX()+p.getZ(),5)==0;
        Block wall=buried?SMOOTH_QUARTZ:LIGHT_BLUE_STAINED_GLASS;
        for(int h=-1;h<=4;h++){
            Block block;
            if(h==-1)block=tile.open()?SMOOTH_STONE:POLISHED_ANDESITE;
            else if(h==4)block=tile.open()&&rib?SEA_LANTERN:WHITE_CONCRETE;
            else if(tile.open())block=AIR;
            else if(h==0)block=GRAY_CONCRETE;
            else if(h==2)block=rib?SEA_LANTERN:CYAN_TERRACOTTA;
            else block=rib?WHITE_CONCRETE:wall;
            var pos=p.above(h);
            if(out.blocks().containsKey(pos)&&!ForceBuild.enabled())throw new MetroSurvey.Conflict(pos,"换乘连廊与新增站体重叠，请调整站台高差或朝向");
            out.blocks().put(pos,h==0&&tile.open()&&tile.stair()!=null
                    ?SMOOTH_QUARTZ_STAIRS.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,tile.stair())
                    :block.defaultBlockState());
        }
    }
}
