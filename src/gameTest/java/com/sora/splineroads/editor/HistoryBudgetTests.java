package com.sora.splineroads.editor;

import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.gametest.framework.*;
import net.minecraftforge.gametest.*;

@GameTestHolder("splineroads")
@PrefixGameTestTemplate(false)
public final class HistoryBudgetTests {
    private static GraphStorage empty(){
        var data=new CompoundTag();data.putInt("Schema",1);return GraphStorage.read(data);
    }
    private static int steps(GraphStorage store){
        var ids=new HashMap<UUID,Long>();store.history.collect(ids);return ids.size();
    }
    @GameTest(template="flat_plot")
    public static void recentFiftyAcrossPlayersDimensionsAndRedo(GameTestHelper h){
        var first=empty();var second=empty();var stores=List.of(first,second);
        UUID[] owners={UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID()};
        var all=new ArrayList<EditHistory.Change>();
        for(int i=0;i<75;i++){
            var change=new EditHistory.Change(UUID.randomUUID(),List.of(),List.of());all.add(change);
            stores.get(i%2).history.record(owners[i%3],change);
        }
        first.history.applied(owners[2],true);
        HistoryRetention.trim(stores);
        h.assertTrue(steps(first)+steps(second)==50,"shared save budget is 50");
        var seen=new HashMap<UUID,Long>();for(var store:stores)store.history.collect(seen);
        for(int i=0;i<75;i++)h.assertTrue(seen.containsKey(all.get(i).id())==(i>=25),"trim order "+i);
        var reloaded=GraphStorage.read(first.save(new CompoundTag()));
        h.assertTrue(reloaded.history.pending(owners[2],false).id().equals(all.get(74).id()),"redo survived save and load");
        h.succeed();
    }

    @GameTest(template="flat_plot")
    public static void oldCompletedJobPayloadsExpireAndActiveJobsSurvive(GameTestHelper h){
        var owner=UUID.randomUUID();var jobs=new ListTag();
        for(int i=0;i<61;i++){
            var job=new CompoundTag();job.putUUID("Owner",owner);job.putUUID("Id",UUID.randomUUID());
            job.putString("Phase",i==0?"ROLLBACK":"DONE");job.putString("Speed","BALANCED");
            jobs.add(job);
        }
        var data=new CompoundTag();data.putInt("Schema",1);data.put("Jobs",jobs);
        var migrated=GraphStorage.read(data);
        var saved=migrated.save(new CompoundTag()).getList("Jobs",Tag.TAG_COMPOUND);
        h.assertTrue(migrated.isDirty()&&saved.size()==51,"50 archived jobs plus live rollback");
        h.assertTrue(saved.getCompound(0).getUUID("Id").equals(jobs.getCompound(0).getUUID("Id")),"active rollback retained");
        h.assertTrue(saved.getCompound(1).getUUID("Id").equals(jobs.getCompound(11).getUUID("Id")),"old job payloads pruned");
        h.succeed();
    }
}
