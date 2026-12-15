package com.sora.splineroads.editor;

import com.sora.splineroads.graph.CrossSection;
import com.sora.splineroads.graph.InterchangeLayout;
import java.util.LinkedHashMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** One validated representation is used by the request, preview and final build. */
public final class InterchangeOptions {
    public static final String KEY="TemplateRoad";
    public static final String ROADS_KEY="TemplateRoads";
    public static InterchangeLayout.Options read(CompoundTag request){
        // Requests recorded before template profiles were added retain the old four-lane default.
        if(!request.contains(KEY))return InterchangeLayout.Options.DEFAULT;
        if(!request.contains(KEY,Tag.TAG_COMPOUND))throw invalid();
        return readOptions(request.getCompound(KEY));
    }
    private static InterchangeLayout.Options readOptions(CompoundTag tag){
        if(!tag.contains("Lanes",Tag.TAG_INT)||!tag.contains("RoadClass",Tag.TAG_STRING)
                ||!tag.contains("Divider",Tag.TAG_STRING)||!tag.contains("Lights",Tag.TAG_BYTE))throw invalid();
        int lights=tag.getByte("Lights");if(lights!=0&&lights!=1)throw invalid();
        for(var key:new String[]{"Walk","Cycle"})if(tag.contains(key)&&(!tag.contains(key,Tag.TAG_BYTE)||(tag.getByte(key)&~1)!=0))throw invalid();
        try{
            return new InterchangeLayout.Options(tag.getInt("Lanes"),CrossSection.RoadClass.valueOf(tag.getString("RoadClass")),
                InterchangeLayout.Divider.valueOf(tag.getString("Divider")),lights==1,tag.getBoolean("Walk"),tag.getBoolean("Cycle"));
        }catch(IllegalArgumentException ex){throw invalid();}
    }
    public static void write(CompoundTag request,InterchangeLayout.Options options){
        request.remove(ROADS_KEY);request.put(KEY,writeOptions(options));
    }
    private static CompoundTag writeOptions(InterchangeLayout.Options options){
        var tag=new CompoundTag();tag.putInt("Lanes",options.lanes());tag.putString("RoadClass",options.roadClass().name());
        tag.putString("Divider",options.divider().name());tag.putBoolean("Lights",options.lights());
        if(options.walk())tag.putBoolean("Walk",true);
        if(options.cycle())tag.putBoolean("Cycle",true);
        return tag;
    }
    public static InterchangeLayout.MainRoadOptions readRoads(CompoundTag request,InterchangeLayout.Style style){
        var legacy=read(request);
        if(!request.contains(ROADS_KEY))return InterchangeLayout.MainRoadOptions.uniform(style,legacy).validate(style);
        if(!request.contains(ROADS_KEY,Tag.TAG_LIST))throw invalid();
        var list=request.getList(ROADS_KEY,Tag.TAG_COMPOUND);
        if(list.size()!=InterchangeLayout.mainRoads(style).size())throw invalid();
        var roads=new LinkedHashMap<String,InterchangeLayout.Options>();
        for(var value:list){
            var row=(CompoundTag)value;if(!row.contains("Id",Tag.TAG_STRING))throw invalid();
            if(roads.putIfAbsent(row.getString("Id"),readOptions(row))!=null)throw invalid();
        }
        if(!style.supportsSlowRoads(true)&&roads.values().stream().anyMatch(InterchangeLayout.Options::slow))
            throw new IllegalArgumentException(InterchangeLayout.SLOW_ROAD_HINT);
        try{return com.sora.splineroads.graph.DiamondLayout.normalize(style,new InterchangeLayout.MainRoadOptions(roads).validate(style));}
        catch(IllegalArgumentException ex){throw invalid();}
    }
    public static void writeRoads(CompoundTag request,InterchangeLayout.Style style,InterchangeLayout.MainRoadOptions options){
        options=com.sora.splineroads.graph.DiamondLayout.normalize(style,options.validate(style));var rows=new ListTag();
        for(var road:InterchangeLayout.mainRoads(style)){
            var row=writeOptions(options.get(road.id()));row.putString("Id",road.id());rows.add(row);
        }
        request.put(KEY,writeOptions(options.get(InterchangeLayout.mainRoads(style).get(0).id())));
        request.put(ROADS_KEY,rows);
    }
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("立交主路参数无效：请选择双向共 2、4、6 或 8 车道、普通道路或高速，以及中央分隔类型");}
    private InterchangeOptions(){}
}
