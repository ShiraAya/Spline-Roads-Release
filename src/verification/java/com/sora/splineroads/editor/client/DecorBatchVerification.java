package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.GraphStorage;
import com.sora.splineroads.editor.StreetDecor;
import com.sora.splineroads.editor.StreetDecorStore;
import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadFixtures;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.AABB;

/** Real furniture geometry and cache lifecycle checks, without requiring an OpenGL context. */
public final class DecorBatchVerification {
    private static int checks;
    private static final UUID OWNER=new UUID(17,23);
    private static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);checks++;}
    private static StreetDecor item(long id,StreetDecor.Kind kind,double x,double y,double z,int rotation){
        return new StreetDecor(new UUID(0,id),OWNER,kind,new Point3(x,y,z),rotation);
    }
    private static StreetDecor move(StreetDecor old,double x,double y,double z,int rotation){
        return new StreetDecor(old.id,old.owner,old.kind,new Point3(x,y,z),rotation);
    }
    private static boolean contains(AABB bounds,Point3 point){
        double e=1e-8;
        return point.x()>=bounds.minX-e&&point.x()<=bounds.maxX+e&&point.y()>=bounds.minY-e&&point.y()<=bounds.maxY+e
                &&point.z()>=bounds.minZ-e&&point.z()<=bounds.maxZ+e;
    }
    private static void coverage(){
        var planner=new DecorRenderRegions();var all=new ArrayList<StreetDecor>();long id=1;
        for(var kind:StreetDecor.Kind.FURNITURE)for(int rotation=0;rotation<24;rotation++){
            // Straddle nominal cell boundaries at positive, negative and large coordinates.
            double x=switch(rotation%3){case 0->-.03;case 1->31.97;default->29_999_999.75;};
            all.add(item(id++,kind,x,rotation%2==0?-64.01:63.99,-32.03,rotation));
        }
        planner.reconcile(all);
        var emitted=new HashSet<UUID>();
        for(var region:planner.regions())for(var object:region.members()){
            require(emitted.add(object.id),"A facility must not be duplicated in neighbouring batches");
            require(planner.containing(object.id)==region,"ID lookup identifies the region used by the render plan");
            boolean enclosed=true,precise=true;
            for(var part:object.parts()){
                var corners=new ArrayList<>(part.bottom());corners.addAll(part.top());
                for(var p:corners){
                    enclosed&=contains(region.bounds(),p);
                    // Match RoadMesh.vertex's double subtraction before conversion to float.
                    precise&=Math.abs(region.origin.x()+(float)(p.x()-region.origin.x())-p.x())<.00001
                            &&Math.abs(region.origin.y()+(float)(p.y()-region.origin.y())-p.y())<.00001
                            &&Math.abs(region.origin.z()+(float)(p.z()-region.origin.z())-p.z())<.00001;
                }
            }
            require(enclosed,"Culling bounds enclose every real vertex, including furniture crossing a cell edge");
            require(precise,"A regional local origin retains sub-millimetre geometry at the world boundary");
        }
        require(emitted.size()==all.size(),"Batch coverage retains all nine models at every rotation");
        require(DecorRenderRegions.Key.at(new Point3(-.001,-32.001,-64)).equals(new DecorRenderRegions.Key(-1,-2,-2)),
                "Negative coordinates use floor and exact cell boundaries stay stable");
        var lower=item(id++,StreetDecor.Kind.BENCH,4,2,4,0);
        var upper=item(id,StreetDecor.Kind.BENCH,4,66,4,0);
        planner.reconcile(List.of(lower,upper));
        require(planner.containing(lower.id)!=planner.containing(upper.id),"Vertically distant facilities do not share a render batch");
    }
    private static void lifecycle(){
        var planner=new DecorRenderRegions();
        var a=item(1,StreetDecor.Kind.BUS_SHELTER,4,64,4,0);
        var neighbour=item(2,StreetDecor.Kind.BENCH,12,64,4,0);
        var far=item(3,StreetDecor.Kind.HYDRANT,68,64,4,0);
        var all=new ArrayList<>(List.of(a,neighbour,far));
        require(planner.reconcile(all).size()==2,"Initial geometry creates only occupied cells");
        var old=planner.containing(a.id);var distant=planner.containing(far.id);
        require(planner.reconcile(new ArrayList<>(all)).isEmpty(),"Unchanged snapshots preserve every regional VBO");
        require(planner.containing(null)==null&&planner.containing(new UUID(9,9))==null,"No preview or unknown selection splits a batch");
        var rotated=move(a,4,64,4,5);all.set(0,rotated);
        require(planner.reconcile(all).equals(Set.of(old)),"Replacing the same ID within a cell invalidates only that cell");
        require(planner.containing(far.id)==distant,"An unrelated distant cache keeps its identity");
        var moved=move(rotated,70,64,6,5);all.set(0,moved);
        require(planner.reconcile(all).equals(Set.of(old,distant)),"A cross-cell move invalidates its origin and destination");
        require(old.members().size()==1&&old.members().contains(neighbour),"The old cell keeps its unchanged neighbours");
        require(!old.members().contains(a)&&!old.members().contains(rotated),"The original does not remain at an obsolete location");
        var bounds=old.bounds();
        require(bounds.equals(neighbour.bounds()),"Removing a member shrinks the culling bounds to actual remaining geometry");
        all.remove(neighbour);
        require(planner.reconcile(all).equals(Set.of(old)),"Deleting a cell's final member returns it for VBO disposal");
        require(!planner.regions().contains(old)&&planner.containing(neighbour.id)==null,"Retired regions and deleted IDs leave the plan");
        require(planner.reconcile(List.of()).equals(Set.of(distant)),"Chunk unload invalidates the last occupied region");
        require(planner.regions().isEmpty(),"Unloaded furniture cannot remain visible");
        planner.reconcile(List.of(a));var beforeClear=planner.containing(a.id);planner.clear();
        require(planner.regions().isEmpty()&&planner.containing(a.id)==null,"World/resource reset releases all planner references");
        planner.reconcile(List.of(a));
        require(planner.containing(a.id)!=beforeClear,"A fresh world/resource pass cannot reuse old regional GPU state");
    }
    private static CompoundTag packet(StreetDecor item){
        var row=GraphStorage.point(item.foot);row.putUUID("Id",item.id);row.putUUID("Owner",item.owner);
        row.putString("Kind",item.kind.name());row.putInt("Rotation",item.rotation);
        var packet=new CompoundTag();packet.put("Object",row);return packet;
    }
    private static void storeRevision(){
        var store=new StreetDecorStore();var view=store.objects();var planner=new DecorRenderRegions();
        var a=item(1,StreetDecor.Kind.BENCH,4,64,4,0);
        long initial=store.revision();store.receive(packet(a));
        require(store.revision()>initial&&view==store.objects()&&view.size()==1,"Mutation updates revision and the stable read-only view");
        planner.reconcile(view);var first=planner.containing(a.id);long revision=store.revision();
        store.receive(packet(move(a,70,64,4,0)));store.receive(packet(move(a,4,64,4,6)));
        require(store.revision()>revision,"Several packets within a render frame cannot lose invalidation");
        require(planner.reconcile(view).equals(Set.of(first))&&planner.regions().size()==1,
                "A to B to A between frames invalidates the final cell without retaining an intermediate ghost");
        require(planner.containing(a.id).members().iterator().next().rotation==6,"The latest synchronized geometry wins");
        var remove=new CompoundTag();remove.putUUID("Remove",a.id);store.receive(remove);
        revision=store.revision();store.receive(remove);
        require(store.revision()==revision&&view.isEmpty(),"Repeated removal is harmless and does not schedule another rebuild");
        require(planner.reconcile(view).equals(Set.of(first)),"Removing synchronized furniture retires its cached batch");
        try{view.clear();throw new AssertionError("Store view permits external mutation");}catch(UnsupportedOperationException expected){checks++;}
    }
    private static EnumSet<RoadFixtures.Surface> materials(Collection<StreetDecor> objects){
        var result=EnumSet.noneOf(RoadFixtures.Surface.class);
        for(var item:objects)for(var part:item.parts())if(part.visible())result.add(part.surface());
        // These actual built-in models use distinct textures: white, iron block and smooth stone.
        require(EnumSet.of(RoadFixtures.Surface.PAINT,RoadFixtures.Surface.METAL,RoadFixtures.Surface.CONCRETE).containsAll(result),
                "Material submission counts must use the renderer's distinct furniture textures");
        return result;
    }
    private static int vertices(Collection<StreetDecor> objects){
        int result=0;for(var item:objects)for(var part:item.parts())if(part.visible())result+=24;
        return result;
    }
    private static void submissions(){
        var planner=new DecorRenderRegions();var all=new ArrayList<StreetDecor>();
        for(int r=0;r<64;r++)for(int i=0;i<16;i++){
            int n=r*16+i;
            all.add(item(n+1,StreetDecor.Kind.FURNITURE.get(n%StreetDecor.Kind.FURNITURE.size()),
                    (r%8)*32+4+(i%4)*7,64,(r/8)*32+4+(i/4)*7,(n%4)*6));
        }
        planner.reconcile(all);require(planner.regions().size()==64,"Dense fixture scenario occupies 64 small regions");
        int before=0,after=0,totalVertices=0;
        for(var item:all)before+=materials(List.of(item)).size();
        for(var region:planner.regions()){after+=materials(region.members()).size();totalVertices+=vertices(region.members());}
        require(totalVertices==vertices(all),"Batching retains every face of the actual furniture models");
        require(after<before/8,"The dense scenario cuts material VBO submissions without simplifying any model");
        var selected=all.get(82);var separate=planner.containing(selected.id);
        int editing=0,split=0,drawn=0;var ids=new HashSet<UUID>();
        for(var region:planner.regions()){
            if(region==separate){
                split++;
                for(var item:region.members())if(!item.id.equals(selected.id)){
                    editing+=materials(List.of(item)).size();drawn++;require(ids.add(item.id),"Fallback peers are submitted once");
                }
            }else{
                editing+=materials(region.members()).size();drawn+=region.members().size();
                for(var item:region.members())require(ids.add(item.id),"Unaffected batches never duplicate selected-region peers");
            }
        }
        require(split==1&&drawn==all.size()-1&&!ids.contains(selected.id),"Preview removes only its source and splits only one region");
        require(editing<before/8,"Editing one facility does not turn the whole scene back into per-object rendering");
        require(planner.reconcile(all).isEmpty(),"Selection changes do not invalidate stable regional geometry");
        System.out.println("Furniture batching, 1024 actual models / 64 spatial cells: "+before+" -> "+after
                +" material VBO submissions; one edited source hidden: "+editing+"; same "+totalVertices+" vertices.");
        System.out.println("Unedited furniture culling candidates: 1024 objects -> 64 true regional bounds (32 m cells; not measured FPS).");
    }
    private static void regionalLight(){
        var planner=new DecorRenderRegions();
        var a=item(1,StreetDecor.Kind.BUS_SHELTER,4,64,4,7);var b=item(2,StreetDecor.Kind.HYDRANT,14,64,4,3);
        planner.reconcile(List.of(a,b));var samples=new PavementLighting.Samples();var values=new HashMap<Long,Integer>();
        for(var item:planner.regions().iterator().next().members())for(var part:item.parts())if(part.visible()){
            var corners=new ArrayList<>(part.bottom());corners.addAll(part.top());
            for(var p:corners){long key=BlockPos.containing(p.x(),p.y(),p.z()).asLong();values.put(key,0xf000f0);samples.record(key,0xf000f0);}
        }
        require(samples.size()==values.size()&&samples.unchanged(key->values.get(key)),"A combined capture contains exactly all participating light cells");
        for(var item:List.of(a,b)){
            var p=item.parts().get(0).bottom().get(0);long key=BlockPos.containing(p.x(),p.y(),p.z()).asLong();
            values.put(key,0xd000f0);require(!samples.unchanged(values::get),"Light changes at either member invalidate the combined mesh");
            values.put(key,0xf000f0);
        }
        values.put(BlockPos.asLong(999,64,999),0);
        require(samples.unchanged(values::get),"Unrelated distant light changes keep regional geometry cached");
    }
    private static void signalLight(){
        int heads=1024,frames=6,ticks=20;var caches=new TickLightCache[heads];var reads=new AtomicInteger();
        var sources=new IntSupplier[heads];var values=new int[heads];
        for(int i=0;i<heads;i++){caches[i]=new TickLightCache();int index=i;sources[i]=()->{reads.incrementAndGet();return values[index];};}
        for(int tick=0;tick<ticks;tick++){
            for(int i=0;i<heads;i++)values[i]=(tick<<8)^i;
            for(int frame=0;frame<frames;frame++){
                boolean correct=true;for(int i=0;i<heads;i++)correct&=caches[i].get(tick,sources[i])==values[i];
                require(correct,"Every render in a tick uses that tick's light value");
            }
        }
        require(reads.get()==heads*ticks,"Installed signals sample light once per visible game tick, independent of frame rate");
        int before=reads.get();values[0]=123456;caches[0].invalidate();
        require(caches[0].get(ticks-1,sources[0])==123456&&reads.get()==before+1,"Resource/world invalidation refreshes light even in the same tick");
        require(caches[0].get(ticks-1,sources[0])==123456&&reads.get()==before+1,"Rebuilding geometry must not force another same-tick light read");
        values[0]=98765;
        require(caches[0].get(1000,sources[0])==98765,"A signal visible again after culling samples current light");
        values[0]=45678;
        require(caches[0].get(-5,sources[0])==45678,"Moving world time backwards cannot freeze cached lighting");
        values[0]=23456;
        require(caches[0].get(Long.MIN_VALUE,sources[0])==23456,"Every long tick value is valid, including the sentinel boundary");
        System.out.println("Signal light reads, "+heads+" visible heads x "+ticks+" ticks x "+frames+" renders/tick: "
                +(heads*ticks*frames)+" -> "+(heads*ticks)+" (same tick-by-tick light values; not measured FPS).");
    }
    public static int run(){checks=0;coverage();lifecycle();storeRevision();submissions();regionalLight();signalLight();return checks;}
    public static void main(String[] args){System.out.println("Decor batching and signal light cache: "+run()+" checks passed");}
    private DecorBatchVerification(){}
}
