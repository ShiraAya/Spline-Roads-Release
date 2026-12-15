package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.*;
import java.util.*;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;

/** Real Minecraft frustum equivalence and visibility-only CPU timings, not a game FPS measurement. */
public final class StaticVisibilityVerification {
    private static int checks;
    private static volatile long sink;
    private static final class Entry {
        final int id;AABB bounds;
        Entry(int id,AABB bounds){this.id=id;this.bounds=bounds;}
    }
    private static final Function<Entry,AABB> BOUNDS=e->e.bounds;
    private static final ToIntFunction<Entry> COUNT=e->1;
    private static void require(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}

    private static AABB roadBounds(int id,double x,double y,double z){
        var a=new RoadGraph.Node(new UUID(id,1),new Point3(x,y,z));
        var b=new RoadGraph.Node(new UUID(id,2),new Point3(x+45,y+2,z+24));
        var c=RoadCurve.line(a.position(),b.position());
        var edge=new RoadGraph.Edge(new UUID(id,3),new UUID(5,20261205),a.id(),b.id(),c.out(),c.in(),CrossSection.TWO_LANE,5);
        var road=new RoadGraph.Segment(a,b,edge);
        return new CityEditor.Surface(road,road.ribbon(),0).bounds;
    }
    private static List<Entry> city(){
        var result=new ArrayList<Entry>();
        for(int x=0;x<64;x++)for(int z=0;z<32;z++){
            int id=x*32+z;
            result.add(new Entry(id,roadBounds(id,(x-32)*64,60+(x%3)*12,(z-16)*64)));
        }
        return result;
    }
    private static Frustum frustum(double x,double y,double z,double yaw,double pitch,double far){
        var view=new Matrix4f().rotateX((float)pitch).rotateY((float)yaw);
        var projection=new Matrix4f().perspective((float)Math.toRadians(70),16f/9,.05f,(float)far);
        var frustum=new Frustum(view,projection);frustum.prepare(x,y,z);return frustum;
    }
    private static Set<Integer> linear(List<Entry> entries,Frustum frustum){
        var expected=new HashSet<Integer>();
        for(var entry:entries)if(entry.bounds!=null&&frustum.isVisible(entry.bounds))expected.add(entry.id);
        return expected;
    }
    private static Set<Integer> indexed(StaticVisibilityIndex<Entry> index,List<Entry> entries,Frustum frustum){
        var actual=new HashSet<Integer>();
        int submitted=index.visit(entries,BOUNDS,frustum::isVisible,e->{
            if(!actual.add(e.id))throw new AssertionError("Visible entry submitted twice: "+e.id);
            return 1;
        });
        require(submitted==actual.size(),"Visitor counts include every visible entry exactly once");
        return actual;
    }
    private static void equivalent(StaticVisibilityIndex<Entry> index,List<Entry> entries,Frustum frustum,String why){
        require(indexed(index,entries,frustum).equals(linear(entries,frustum)),why);
    }
    private static void views(List<Entry> city){
        var entries=new ArrayList<Entry>();
        for(var original:city)entries.add(new Entry(original.id,original.bounds));
        // Long roads/bridges and displaced junction furniture must use their real
        // bounds, even when the object centre or nominal region lies out of view.
        entries.add(new Entry(3000,new AABB(-3000,68,-120,3000,82,-100)));
        entries.add(new Entry(3001,new AABB(-12,350,-12,12,365,12)));
        entries.add(new Entry(3002,new AABB(-1500,-20,-800,-1490,0,800)));
        var index=new StaticVisibilityIndex<Entry>();
        int frames=0;
        for(double[] camera:new double[][]{{0,70,0},{-700,95,-900},{1100,68,600},{0,500,0},{29000000,70,-29000000}})
            for(double yaw:new double[]{0,.4,1.2,2.4,3.5,5.9})for(double pitch:new double[]{-.55,0,.65})for(double far:new double[]{256,512,8192}){
                equivalent(index,entries,frustum(camera[0],camera[1],camera[2],yaw,pitch,far),
                        "Hierarchy matches the actual Minecraft Frustum after camera movement, rotation and far-plane changes");
                frames++;
            }
        require(index.rebuilds()==1,"Camera, view angle and lighting-frame changes do not rebuild static topology");
        for(var entry:entries)entry.bounds=entry.bounds.move(29000000,0,-29000000);
        index.invalidate();
        for(double yaw:new double[]{0,.8,2.1,4.0})equivalent(index,entries,frustum(29000000,70,-29000000,yaw,.1,512),
                "Large positive and negative world coordinates preserve exact frustum results");
        require(index.rebuilds()==2,"Moving geometry rebuilds the hierarchy only after explicit invalidation");
        System.out.println("Static visibility: "+frames+" real-Frustum camera/angle/far-plane combinations match a full scan, including long cross-region geometry; one topology build.");
    }
    private static void lifecycle(List<Entry> city){
        var entries=new ArrayList<Entry>();
        for(var original:city)entries.add(new Entry(original.id,original.bounds));
        var index=new StaticVisibilityIndex<Entry>();var view=frustum(0,70,0,0,0,512);
        equivalent(index,entries,view,"Initial scene matches linear culling");
        var added=new Entry(5000,new AABB(-2,68,-20,2,74,-16));entries.add(added);index.invalidate();
        equivalent(index,entries,view,"Newly received roads and hubs appear immediately");
        require(indexed(index,entries,view).contains(5000),"A just-added visible item is submitted");
        added.bounds=added.bounds.move(5000,0,0);index.invalidate();
        equivalent(index,entries,view,"Moving a region out of view removes its old visible bounds");
        require(!indexed(index,entries,view).contains(5000),"Old location no longer renders after a bounds change");
        added.bounds=added.bounds.move(-5000,0,0);index.invalidate();
        equivalent(index,entries,view,"Moving back into view is not hidden by stale parent bounds");
        entries.remove(added);index.invalidate();
        equivalent(index,entries,view,"Removal excludes retired objects and branches");
        index.clear();
        equivalent(index,entries,view,"Resource reload can rebuild a cleared hub cache without a new packet");
        entries.clear();index.clear();
        require(indexed(index,entries,view).isEmpty(),"World changes discard all previous bounds");
        entries.add(new Entry(6000,new AABB(-2,68,-20,2,74,-16)));index.invalidate();
        require(indexed(index,entries,view).equals(Set.of(6000)),"The next world has only its own members");
        entries.add(new Entry(6001,null));index.invalidate();
        require(indexed(index,entries,view).equals(Set.of(6000)),"Empty/retired regions with no bounds are ignored");

        // The index's visitor does not short-circuit after the first positive count.
        int total=index.visit(entries,BOUNDS,b->true,e->7);
        require(total==7,"Visitor result aggregation keeps its documented count semantics");
        var nested=new StaticVisibilityIndex<Entry>();var original=city.subList(0,32);
        int visits=nested.visit(original,BOUNDS,b->true,e->{
            if(e.id==original.get(0).id){nested.clear();nested.visit(entries,BOUNDS,b->true,COUNT);}
            return 1;
        });
        require(visits==original.size(),"A nested view/reload does not replace the outer traversal's immutable bounds snapshot");
    }
    private static void editing(){
        var original=roadBounds(7000,4000,70,0);var staged=original.move(-4000,0,-80);
        var view=frustum(0,70,0,0,0,512);
        require(!view.isVisible(original)&&view.isVisible(staged),"Fixture places original region offscreen and its edited road onscreen");
        var region=new CityEditor.Region();var id=new UUID(7000,3);region.members.put(id,null);region.batched=true;
        // Editing deliberately retains the all-region canBatch pass before the
        // individual-road fallback; culling cannot leave this old true flag intact.
        region.batched=region.canBatch(id::equals);
        require(!region.batched,"An edited offscreen original region cannot retain its static batch flag");
        require(region.canBatch(null),"Returning to ordinary rendering permits the static region again");
    }
    private static long linearCount(List<Entry> entries,Frustum[] frames,int repeat){
        long sum=0;
        for(int i=0;i<repeat;i++){
            var view=frames[i%frames.length];
            for(var entry:entries)if(view.isVisible(entry.bounds))sum++;
        }
        return sum;
    }
    private static long indexedCount(StaticVisibilityIndex<Entry> index,List<Entry> entries,Frustum[] frames,int repeat){
        long sum=0;
        for(int i=0;i<repeat;i++)sum+=index.visit(entries,BOUNDS,frames[i%frames.length]::isVisible,COUNT);
        return sum;
    }
    private static void benchmark(List<Entry> entries){
        var index=new StaticVisibilityIndex<Entry>();var frames=new Frustum[24];
        for(int i=0;i<frames.length;i++)frames[i]=frustum(i*3-36,76,20-i*2,i*.025-.3,.04,384);
        var queries=new long[1];long accepted=0;
        for(var view:frames)accepted+=index.visit(entries,BOUNDS,b->{queries[0]++;return view.isVisible(b);},COUNT);
        long before=(long)entries.size()*frames.length;
        require(queries[0]<before/4,"A city view must skip whole offscreen subtrees, not merely reorganize the same full scan");
        require(accepted==linearCount(entries,frames,frames.length),"Measured work reduction retains every visible item");
        require(accepted>0&&accepted<before/2,"The benchmark must contain both visible and culled actual roads");
        long builds=index.rebuilds();
        final int rounds=5,repeat=1000;
        sink=linearCount(entries,frames,300)+indexedCount(index,entries,frames,300);
        var linear=new long[rounds];var hierarchical=new long[rounds];
        for(int n=0;n<rounds;n++){
            long begin=System.nanoTime();long a=linearCount(entries,frames,repeat);linear[n]=System.nanoTime()-begin;
            begin=System.nanoTime();long b=indexedCount(index,entries,frames,repeat);hierarchical[n]=System.nanoTime()-begin;
            require(a==b,"Timed moving-camera runs submit identical objects");sink=a+b;
        }
        require(index.rebuilds()==builds,"Steady rendered frames do not revisit the complete source collection or rebuild the tree");
        Arrays.sort(linear);Arrays.sort(hierarchical);
        System.out.printf(Locale.ROOT,"Static visibility, %d real road bounds x %d moving views: %d -> %d Frustum tests, %d visible submissions unchanged.%n",
                entries.size(),frames.length,before,queries[0],accepted);
        System.out.printf(Locale.ROOT,"Visibility-only CPU traversal, median of %d x %d warmed queries: %.3f -> %.3f microseconds/query (local JVM; not FPS or GPU timing).%n",
                rounds,repeat,linear[rounds/2]/(repeat*1000.0),hierarchical[rounds/2]/(repeat*1000.0));
        var overview=frustum(0,3000,0,0,Math.PI/2,8192);queries[0]=0;
        int whole=index.visit(entries,BOUNDS,b->{queries[0]++;return overview.isVisible(b);},COUNT);
        require(linear(entries,overview).size()==entries.size()&&whole==entries.size(),"A wide editor overview keeps every actual road");
        require(queries[0]==9,"A fully contained city needs only the root bound and its eight precomputed corner tests");
        System.out.println("Whole-city overview: "+entries.size()+" -> "+queries[0]+" Frustum tests, all "+whole+" roads retained.");
    }
    public static int run(){checks=0;var city=city();views(city);lifecycle(city);editing();benchmark(city);return checks;}
    public static void main(String[] args){System.out.println("Static visibility: "+run()+" checks passed");}
    private StaticVisibilityVerification(){}
}
