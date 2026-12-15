package com.sora.splineroads.graph;

import java.util.*;

/** Stable approach port and model slot survive road subdivision and junction regeneration. */
public final class JunctionFurniture {
    public static final int ADVANCE=0, ROAD_NAME=1, VEHICLE=2, WALK_FIRST=3;
    public record Key(UUID port,int slot) {
        public Key { Objects.requireNonNull(port);if(slot<0||slot>35)throw new IllegalArgumentException("无效的设施编号"); }
    }
    public record Edit(Point3 offset,boolean hidden,Map<String,String> words,int rotation) {
        public Edit(Point3 offset,boolean hidden,Map<String,String> words){this(offset,hidden,words,0);}
        public static final Edit DEFAULT=new Edit(new Point3(0,0,0),false,Map.of());
        public Edit {
            Objects.requireNonNull(offset);rotation=Math.floorMod(rotation,24);
            if(offset.distance(new Point3(0,0,0))>64)throw new IllegalArgumentException("设施调整范围为原位置周围 64 米");
            words=Map.copyOf(words);
            if(words.size()>64)throw new IllegalArgumentException("标牌文字字段过多");
            words.forEach((k,v)->{
                if(k.isEmpty()||k.length()>100)throw new IllegalArgumentException("标牌文字字段无效");
                Gantries.Gantry.check(v);
            });
        }
    }
    public record Sign(UUID road,Key key,Point3 foot,List<RoadFixtures.Part> parts,List<Gantries.Face> faces,
                       List<String> fields,Map<String,String> words,Edit edit) {}
    public static Map<Key,Edit> remap(Map<Key,Edit> source,Map<UUID,UUID> ports){
        var result=new HashMap<Key,Edit>();
        source.forEach((key,value)->{
            UUID mapped=ports.get(key.port());if(mapped==null)return;
            var words=new HashMap<String,String>();
            value.words().forEach((name,text)->{
                if(!name.startsWith("arm:")){words.put(name,text);return;}
                int end=name.indexOf('/');
                if(end>4){
                    UUID target=ports.get(UUID.fromString(name.substring(4,end)));
                    if(target!=null)words.put("arm:"+target+name.substring(end),text);
                }
            });
            result.put(new Key(mapped,key.slot()),new Edit(value.offset(),value.hidden(),words,value.rotation()));
        });
        return Map.copyOf(result);
    }
    private JunctionFurniture(){}
}
