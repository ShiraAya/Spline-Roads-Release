package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.StreetDecor;
import com.sora.splineroads.graph.Point3;
import java.util.*;
import net.minecraft.world.phys.AABB;

/** Small spatial batches for installed furniture; edits only invalidate their old and new cells. */
final class DecorRenderRegions {
    static final int SIZE=32;
    record Key(int x,int y,int z){
        static Key at(Point3 p){return new Key(cell(p.x()),cell(p.y()),cell(p.z()));}
        private static int cell(double value){return (int)Math.floor(value/SIZE);}
        Point3 origin(){return new Point3((double)x*SIZE,(double)y*SIZE,(double)z*SIZE);}
    }
    static final class Region {
        final Key key;
        final Point3 origin;
        private final Map<UUID,StreetDecor> members=new LinkedHashMap<>();
        private final Collection<StreetDecor> view=Collections.unmodifiableCollection(members.values());
        final List<StreetDecor> blocks=new ArrayList<>(),gates=new ArrayList<>();
        private AABB bounds;
        Region(Key key){this.key=key;origin=key.origin();}
        Collection<StreetDecor> members(){return view;}
        AABB bounds(){return bounds;}
        private void updateBounds(){
            bounds=null;blocks.clear();gates.clear();
            for(var item:members.values()){
                bounds=bounds==null?item.bounds():bounds.minmax(item.bounds());
                if(item.gate!=null)gates.add(item);
                if(item.kind==StreetDecor.Kind.SURFACE_BLOCK||item.kind==StreetDecor.Kind.CUSTOM)blocks.add(item);
            }
        }
    }
    private final Map<Key,Region> regions=new LinkedHashMap<>();
    private final Collection<Region> view=Collections.unmodifiableCollection(regions.values());
    private final Set<Region> blockRegions=new LinkedHashSet<>();
    Collection<Region> blockRegions(){return blockRegions;}
    private final Map<UUID,StreetDecor> items=new HashMap<>();
    private final Map<UUID,Region> locations=new HashMap<>();

    Collection<Region> regions(){return view;}
    Region containing(UUID id){return id==null?null:locations.get(id);}

    /** Called only when the store changes. The returned identities include retired regions. */
    Set<Region> reconcile(Collection<StreetDecor> current){
        var next=new HashMap<UUID,StreetDecor>(current.size());
        for(var item:current)next.put(Objects.requireNonNull(item.id),item);
        var changed=new HashSet<Region>();
        for(var previous:items.entrySet()){
            if(next.get(previous.getKey())==previous.getValue())continue;
            var region=locations.remove(previous.getKey());
            region.members.remove(previous.getKey());changed.add(region);
        }
        for(var item:next.values()){
            if(items.get(item.id)==item)continue;
            var region=regions.computeIfAbsent(Key.at(item.foot),Region::new);
            region.members.put(item.id,item);locations.put(item.id,region);changed.add(region);
        }
        for(var region:changed){
            region.updateBounds();
            if(region.blocks.isEmpty())blockRegions.remove(region);else blockRegions.add(region);
            if(region.members.isEmpty())regions.remove(region.key);
        }
        items.clear();items.putAll(next);
        return changed;
    }
    void clear(){regions.clear();blockRegions.clear();items.clear();locations.clear();}
}
