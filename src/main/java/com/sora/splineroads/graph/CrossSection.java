package com.sora.splineroads.graph;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Slots retain their ID when other bands are inserted or re-ordered. */
public record CrossSection(String id, int version, List<Band> bands,boolean dashedCenter,java.util.Map<String,RoadPaint.Style> markings,RoadClass roadClass,MedianConversion medianConversion,StreetLights.Config lighting,BridgeDesign.Settings bridge,int speedLimit,String roadName) {
    public CrossSection(String id,int version,List<Band> bands,boolean dashedCenter,java.util.Map<String,RoadPaint.Style> markings,RoadClass roadClass,MedianConversion medianConversion,StreetLights.Config lighting,BridgeDesign.Settings bridge,int speedLimit){
        this(id,version,bands,dashedCenter,markings,roadClass,medianConversion,lighting,bridge,speedLimit,"");
    }
    public CrossSection withRoadName(String name){
        return new CrossSection(id,version,bands,dashedCenter,markings,roadClass,medianConversion,lighting,bridge,speedLimit,name);
    }
    public CrossSection withMarkings(java.util.Map<String,RoadPaint.Style> value){
        return new CrossSection(id,version,bands,dashedCenter,value,roadClass,medianConversion,lighting,bridge,speedLimit,roadName);
    }
    /** A local paint interval can cross an automatic cut without changing the road cross section. */
    public boolean sameBaseAs(CrossSection other){
        if(equals(other))return true;
        if(!withMarkings(other.markings).equals(other))return false;
        if(markings.values().stream().noneMatch(s->!s.ranges().isEmpty())&&other.markings.values().stream().noneMatch(s->!s.ranges().isEmpty()))return false;
        for(var line:RoadPaint.lines(this)){
            var a=markings.getOrDefault(line.key(),line.standard());var b=other.markings.getOrDefault(line.key(),line.standard());
            if(a.pattern()!=b.pattern()||a.width()!=b.width())return false;
        }
        return true;
    }
    public CrossSection(String id,int version,List<Band> bands,boolean dashedCenter,java.util.Map<String,RoadPaint.Style> markings,RoadClass roadClass,MedianConversion medianConversion,StreetLights.Config lighting,BridgeDesign.Settings bridge){
        this(id,version,bands,dashedCenter,markings,roadClass,medianConversion,lighting,bridge,0);
    }
    public CrossSection withLighting(StreetLights.Config value){
        return new CrossSection(id,version,bands,dashedCenter,markings,roadClass,medianConversion,value,bridge,speedLimit,roadName);
    }
    public CrossSection withSpeedLimit(int limit){
        return new CrossSection(id,version,bands,dashedCenter,markings,roadClass,medianConversion,lighting,bridge,limit,roadName);
    }
    public CrossSection(String id,int version,List<Band> bands,boolean dashedCenter,java.util.Map<String,RoadPaint.Style> markings,RoadClass roadClass,MedianConversion medianConversion,StreetLights.Config lighting){
        this(id,version,bands,dashedCenter,markings,roadClass,medianConversion,lighting,BridgeDesign.Settings.DEFAULT);
    }
    public CrossSection withBridge(BridgeDesign.Settings design){
        return new CrossSection(id,version,bands,dashedCenter,markings,roadClass,medianConversion,lighting,design,speedLimit,roadName);
    }
    public CrossSection(String id,int version,List<Band> bands,boolean dashedCenter,java.util.Map<String,RoadPaint.Style> markings,RoadClass roadClass,MedianConversion medianConversion){
        this(id,version,bands,dashedCenter,markings,roadClass,medianConversion,StreetLights.Config.OFF);
    }
    public enum MedianConversion {
        OFF("关",false,false), YELLOW("仅双黄线",true,false), GREEN("仅绿化带",false,true), BOTH("双黄线和绿化带",true,true);
        public final String label;
        public final boolean yellow,green;
        MedianConversion(String label,boolean yellow,boolean green){this.label=label;this.yellow=yellow;this.green=green;}
    }
    public CrossSection(String id,int version,List<Band> bands,boolean dashedCenter,java.util.Map<String,RoadPaint.Style> markings,RoadClass roadClass){
        this(id,version,bands,dashedCenter,markings,roadClass,MedianConversion.OFF);
    }
    public CrossSection(String id,int version,List<Band> bands){this(id,version,bands,"o2_dashed".equals(id),java.util.Map.of());}
    public CrossSection(String id,int version,List<Band> bands,boolean dashedCenter,java.util.Map<String,RoadPaint.Style> markings){
        this(id,version,bands,dashedCenter,markings,RoadClass.fromLegacyId(id));
    }
    public enum RoadClass {
        ORDINARY(4), HIGHWAY(4.5), RAMP(4), TURN_LANE(4);
        public final double laneWidth;
        RoadClass(double laneWidth){this.laneWidth=laneWidth;}
        public boolean connector(){return this==RAMP||this==TURN_LANE;}
        public static RoadClass fromLegacyId(String id){
            if(id!=null&&id.length()>2&&Character.isDigit(id.charAt(1))&&id.charAt(2)=='_'){
                if(id.charAt(0)=='h')return HIGHWAY;
                if(id.charAt(0)=='r')return RAMP;
            }
            if(id!=null&&(id.equals("r1")||id.equals("r2")||id.startsWith("c1_ramp")||id.startsWith("c1_highway_ramp")))return RAMP;
            return ORDINARY;
        }
    }
    public enum Kind { MOTOR, BUS, CYCLE, WALK, SHOULDER, MEDIAN, PLANTING, RAILBED, BARRIER, NOISE_WALL, CURB }
    public enum Flow {
        FORWARD, REVERSE, NONE, BOTH;
        /** Travel relative to the edge's start → end frame. BOTH still occupies one physical band. */
        public boolean permits(Flow travel){
            return (travel==FORWARD||travel==REVERSE)&&(this==BOTH||this==travel);
        }
    }
    public enum Planting {
        NONE("无"), OAK("橡木"), BIRCH("白桦"), SPRUCE("云杉"), CHERRY("樱花树"), FLOWERS("花坛");
        public final String label;
        Planting(String label){this.label=label;}
    }
    public record Band(String id, Kind kind, Flow direction, double width, double height, String material,Planting planting,double spacing,boolean tactile) {
        public Band(String id,Kind kind,Flow direction,double width,double height,String material){
            this(id,kind,direction,width,height,material,Planting.NONE,16,false);
        }
        /** Raised paving shares one foundation and ramps down at pedestrian crossings. */
        public boolean raisedPaving(){return kind==Kind.WALK||kind==Kind.CURB;}
        public Band {
            Objects.requireNonNull(kind);Objects.requireNonNull(planting);
            if(!Double.isFinite(spacing)||spacing<8||spacing>64)throw new IllegalArgumentException("种植间距须为 8–64 米");
            if(tactile&&(kind!=Kind.WALK||width<2))throw new IllegalArgumentException("盲道需要至少 2 米宽的人行道");
            if(planting!=Planting.NONE&&kind!=Kind.WALK&&kind!=Kind.PLANTING)throw new IllegalArgumentException("种植需要人行道或绿化带");
            Objects.requireNonNull(direction);
            if(direction==Flow.BOTH&&kind!=Kind.MOTOR)throw new IllegalArgumentException("只有机动车道支持双向共用");
            if (id == null || id.isBlank() || material == null || material.isBlank()
                    || !(width > 0) || !Double.isFinite(width) || !Double.isFinite(height)) {
                throw new IllegalArgumentException("无效的横截面组件");
            }
        }
    }

    public CrossSection {
        roadName=roadName.strip();if(roadName.length()>32)throw new IllegalArgumentException("路名最多 32 个字符");
        if(speedLimit<0||speedLimit>999)throw new IllegalArgumentException("限速须为 0 至 999 km/h");
        bands = List.copyOf(bands);markings=java.util.Map.copyOf(markings);Objects.requireNonNull(roadClass);Objects.requireNonNull(medianConversion);Objects.requireNonNull(lighting);Objects.requireNonNull(bridge);
        if (id == null || id.isBlank() || version < 1 || bands.isEmpty()) {
            throw new IllegalArgumentException("无效的横截面");
        }
        var ids = new HashSet<String>();
        for (Band band : bands) {
            if (!ids.add(band.id())) throw new IllegalArgumentException("横截面组件 ID 重复");
        }
    }

    /** The common motor direction, or NONE for two-way and non-motor sections. */
    public Flow oneWayFlow() {
        Flow direction=Flow.NONE;
        for(var band:bands)if(band.kind()==Kind.MOTOR||band.kind()==Kind.BUS){
            if(band.direction()==Flow.NONE||band.direction()==Flow.BOTH)return Flow.NONE;
            if(direction!=Flow.NONE&&direction!=band.direction())return Flow.NONE;
            direction=band.direction();
        }
        return direction;
    }

    public double width() {
        return bands.stream().mapToDouble(Band::width).sum();
    }

    // SR 2.2 O2_YELLOW, plain section: two 4 m lanes and 0.5 m edge strips.
    /** Local two-way access from a zoned site to the public street. Like the
     * other profiles this is saved as a complete, editable cross-section. */
    public static final CrossSection ESTATE_DRIVE=new CrossSection("sr_estate_drive",1,List.of(
            band("lane_0",Kind.MOTOR,Flow.REVERSE,3.5),
            band("lane_1",Kind.MOTOR,Flow.FORWARD,3.5)),true,java.util.Map.of()).withSpeedLimit(20);

    public static final CrossSection TWO_LANE = new CrossSection("o2_yellow", 1, List.of(
        band("left_edge", Kind.SHOULDER, Flow.NONE, .5),
        band("reverse", Kind.MOTOR, Flow.REVERSE, 4),
        band("forward", Kind.MOTOR, Flow.FORWARD, 4),
        band("right_edge", Kind.SHOULDER, Flow.NONE, .5)));

    private static Band band(String id, Kind kind, Flow direction, double width) {
        return new Band(id, kind, direction, width, 0, "splineroads:road/asphalt");
    }
}
