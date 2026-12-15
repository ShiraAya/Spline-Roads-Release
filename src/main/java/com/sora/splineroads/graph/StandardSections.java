package com.sora.splineroads.graph;

import java.util.*;

/** Explicit SR 3.0 traffic lanes, dividers, shoulders and roadside facility defaults. */
public final class StandardSections {
    public record Preset(String group,String label,CrossSection section){}
    public static final List<Preset> ALL=catalog();
    private static List<Preset> catalog(){
        var list=new ArrayList<Preset>();
        for(String group:List.of("普通","高速")){
            boolean highway=group.equals("高速");String prefix=highway?"h":"o";
            double width=(highway?CrossSection.RoadClass.HIGHWAY:CrossSection.RoadClass.ORDINARY).laneWidth;
            for(int n:highway?new int[]{4,6,8}:new int[]{2,4,6,8}){
                for(String center:List.of("yellow","rail","green")){
                    if(highway&&n==8&&center.equals("yellow"))continue;
                    String feature=switch(center){case "yellow"->"双黄线";case "rail"->"中央护栏";default->"中央绿带";};
                    add(list,group,"双向 "+n+" 车道 · "+feature,prefix+n+"_"+center,n,true,width,highway,center);
                }
            }
            if(!highway)add(list,group,"双向 2 车道 · 黄虚线","o2_dashed",2,true,4,false,"dashed");
            for(int n=1;n<=4;n++)add(list,group,"单向 "+n+" 车道",prefix+n+"_one",n,false,width,highway&&n!=1,"none");
        }
        for(int n:new int[]{1,2})for(boolean shoulder:new boolean[]{false,true})
            add(list,"匝道",n+" 车道"+(shoulder?" · 应急带":""),"r"+n+(shoulder?"_shoulder":""),n,false,CrossSection.RoadClass.RAMP.laneWidth,shoulder,"none");
        for(var base:List.copyOf(list)){
            var section=base.section();
            if(!List.of("o2_yellow","o4_yellow","o6_green","o4_rail").contains(section.id()))continue;
            var bands=new ArrayList<>(section.bands());
            bands.add(0,band("left_walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3));
            bands.add(band("right_walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3));
            list.add(new Preset("普通",base.label()+" · 双侧人行道",
                new CrossSection(section.id()+"_walk",1,bands).withLighting(section.lighting())));
        }
        // Keep all existing IDs; the new variants carry real pavement bands, never wider traffic lanes.
        for(var base:List.copyOf(list)){
            if(!base.group().equals("普通")||base.section().bands().stream().anyMatch(b->b.kind()==CrossSection.Kind.WALK))continue;
            int slot=list.indexOf(base);
            list.set(slot,new Preset(base.group(),base.label()+" · 无路缘",base.section()));
            list.add(new Preset(base.group(),base.label()+" · 有路缘",roadside(base.section(),Roadside.CURB)));
            list.add(new Preset(base.group(),base.label()+" · 有路缘加路肩",roadside(base.section(),Roadside.CURB_SHOULDER)));
        }
        return List.copyOf(list);
    }
    private static void add(List<Preset> result,String group,String label,String id,int n,boolean both,double width,boolean shoulder,String center){
        var bands=new ArrayList<CrossSection.Band>();
        bands.add(band("left_edge",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5+(both&&shoulder?3:0)));
        for(int i=0;i<n;i++){
            if(both&&i==n/2){
                if(center.equals("green"))bands.add(band("central_green",CrossSection.Kind.PLANTING,CrossSection.Flow.NONE,3));
                if(center.equals("rail"))bands.add(band("central_barrier",CrossSection.Kind.BARRIER,CrossSection.Flow.NONE,1));
            }
            var flow=both&&i<n/2?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
            bands.add(band("lane_"+i,CrossSection.Kind.MOTOR,flow,width));
        }
        bands.add(band("right_edge",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,.5+(shoulder?3:0)));
        var profile=id.equals("o2_yellow")?CrossSection.TWO_LANE:new CrossSection(id,1,bands);
        result.add(new Preset(group,label,profile.withLighting(group.equals("普通")?StreetLights.defaults(profile):StreetLights.Config.OFF)));
    }
    /** Template mainlines use complete bands, including their real lane widths and divider. */
    public static CrossSection divided(int lanes,CrossSection.RoadClass roadClass,String center){
        if(lanes<2||lanes>12||(lanes&1)!=0||roadClass!=CrossSection.RoadClass.ORDINARY&&roadClass!=CrossSection.RoadClass.HIGHWAY
                ||!Set.of("yellow","rail","green").contains(center))throw new IllegalArgumentException("立交主路断面无效");
        boolean highway=roadClass==CrossSection.RoadClass.HIGHWAY;var result=new ArrayList<Preset>();
        add(result,highway?"高速":"普通","",(highway?"h":"o")+lanes+"_"+center,lanes,true,roadClass.laneWidth,highway,center);
        return result.get(0).section();
    }
    public static CrossSection.Band band(String id,CrossSection.Kind kind,CrossSection.Flow flow,double width){
        String material=switch(kind){case WALK,CURB,MEDIAN,BARRIER,NOISE_WALL,RAILBED->"minecraft:smooth_stone";case PLANTING->"minecraft:grass_block";default->"splineroads:road/asphalt";};
        return new CrossSection.Band(id,kind,flow,width,kind==CrossSection.Kind.WALK?.5:kind==CrossSection.Kind.CURB?.2:0,material);
    }
    /** Library entries are distinct from the persisted band kind: emergency lanes remain compatible shoulders. */
    public enum Component {
        MOTOR("机动车道",CrossSection.Kind.MOTOR,-1), BUS("公交专用道",CrossSection.Kind.BUS,-1),
        CYCLE("非机动车道",CrossSection.Kind.CYCLE,4), WALK("人行道",CrossSection.Kind.WALK,3),
        PLANTING("绿化带",CrossSection.Kind.PLANTING,2), MEDIAN("中央分隔带",CrossSection.Kind.MEDIAN,1),
        EMERGENCY("应急车道",CrossSection.Kind.SHOULDER,3.5), SHOULDER("路肩",CrossSection.Kind.SHOULDER,1.5),
        CURB("路缘",CrossSection.Kind.CURB,.5), BARRIER("护栏",CrossSection.Kind.BARRIER,1),
        NOISE_WALL("隔音墙",CrossSection.Kind.NOISE_WALL,.4);
        public final String label;public final CrossSection.Kind kind;private final double width;
        Component(String label,CrossSection.Kind kind,double width){this.label=label;this.kind=kind;this.width=width;}
        public CrossSection.Band create(String id,CrossSection.RoadClass roadClass){
            var flow=switch(kind){case MOTOR,BUS,CYCLE->CrossSection.Flow.FORWARD;default->CrossSection.Flow.NONE;};
            return band(id,kind,flow,width<0?roadClass.laneWidth:width);
        }
    }
    public enum Roadside { PLAIN, CURB, CURB_SHOULDER }
    public static CrossSection roadside(CrossSection source,Roadside option){
        if(option==Roadside.PLAIN)return source;
        var bands=new ArrayList<>(source.bands());
        for(int side:new int[]{-1,1}){
            int index=side<0?0:bands.size()-1;var outside=bands.get(index);
            if(outside.kind()==CrossSection.Kind.SHOULDER&&outside.width()<=.55)bands.remove(index);
            if(option==Roadside.CURB_SHOULDER){
                var shoulder=band(side<0?"left_shoulder":"right_shoulder",CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,1.5);
                bands.add(side<0?0:bands.size(),shoulder);
            }
            var curb=band(side<0?"left_curb":"right_curb",CrossSection.Kind.CURB,CrossSection.Flow.NONE,.5);
            bands.add(side<0?0:bands.size(),curb);
        }
        return new CrossSection(source.id()+(option==Roadside.CURB?"_curb":"_curb_shoulder"),source.version(),bands,
                source.dashedCenter(),source.markings(),source.roadClass(),source.medianConversion(),source.lighting(),source.bridge(),source.speedLimit(),source.roadName());
    }
    public static CrossSection mirror(CrossSection source){
        var bands=new ArrayList<CrossSection.Band>();for(var b:source.bands())bands.add(0,b);
        return new CrossSection(source.id()+"_mirrored",source.version(),bands,source.dashedCenter(),source.markings(),source.roadClass(),source.medianConversion(),source.lighting(),source.bridge(),source.speedLimit(),source.roadName());
    }
    private StandardSections(){}
}
