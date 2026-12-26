package com.sora.splineroads.graph;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Stored template paths fitted to explicit SR 3.0 sections; native geometry supplies the merge paint. */
public final class InterchangeLayout {
    public static final String SLOW_ROAD_HINT="含人行道或非机动车道的主路仅支持定向 T、定向 Y、菱形、涡轮和堆栈立交";
    public enum Style {
        TRUMPET(3,"喇叭"),DIRECTIONAL_T(3,"定向 T"),Y(3,"定向 Y"),
        DIAMOND(4,"菱形"),CLOVERLEAF(4,"苜蓿叶"),TURBINE(4,"涡轮"),STACK(4,"堆栈"),
        HYBRID(4,"半苜蓿＋定向"),DOUBLE_TRUMPET(4,"双喇叭"),ROUNDABOUT(4,"三层环形"),SPUI(4,"单点菱形"),
        DIRECTIONAL_FIVE(5,"五向全定向"),DIRECTIONAL_SIX(6,"六向全定向"),CLOVER_INDIRECT(4,"半苜蓿＋非定向匝道");
        public final int arms;public final String label;
        Style(int arms,String label){this.arms=arms;this.label=label;}
        public static List<Style> choices(int arms){return Arrays.stream(values()).filter(s->s.arms==arms).toList();}
        // In surveyed mode the parallel diamond retrofit historically uses SPUI on the wire.
        public boolean supportsSlowRoads(boolean template){
            return this==DIRECTIONAL_T||this==Y||this==TURBINE||this==STACK||this==(template?DIAMOND:SPUI);
        }
        public boolean selectableLoops(){return this==HYBRID||this==CLOVER_INDIRECT;}
        public int defaultLoops(){return this==CLOVER_INDIRECT?3:5;}
    }
    public enum Divider {
        YELLOW("双黄线","yellow"),BARRIER("中央护栏","rail"),GREEN("中央绿化带","green");
        public final String label;final String key;
        Divider(String label,String key){this.label=label;this.key=key;}
    }
    public record Options(int lanes,CrossSection.RoadClass roadClass,Divider divider,boolean lights,boolean walk,boolean cycle){
        public Options(int lanes,CrossSection.RoadClass roadClass,Divider divider,boolean lights){
            this(lanes,roadClass,divider,lights,false,false);
        }
        public boolean slow(){return walk||cycle;}
        public static final Options DEFAULT=new Options(4,CrossSection.RoadClass.HIGHWAY,Divider.YELLOW,false);
        public Options{
            Objects.requireNonNull(roadClass);Objects.requireNonNull(divider);
            if(lanes<2||lanes>12||(lanes&1)!=0)throw new IllegalArgumentException("主路车道数须为双向偶数车道，最多 12 车道");
            if(roadClass!=CrossSection.RoadClass.ORDINARY&&roadClass!=CrossSection.RoadClass.HIGHWAY)
                throw new IllegalArgumentException("立交主路须为普通道路或高速");
        }
        public CrossSection profile(boolean ordinaryCrossRoad){
            var section=StandardSections.divided(lanes,ordinaryCrossRoad?CrossSection.RoadClass.ORDINARY:roadClass,divider.key)
                .withLighting(lights?StreetLights.Config.DEFAULT:StreetLights.Config.OFF);
            if(!slow())return section;
            var bands=new ArrayList<>(section.bands());
            if(cycle){
                bands.add(0,StandardSections.band("left_cycle",CrossSection.Kind.CYCLE,CrossSection.Flow.REVERSE,4));
                bands.add(StandardSections.band("right_cycle",CrossSection.Kind.CYCLE,CrossSection.Flow.FORWARD,4));
            }
            if(walk){
                bands.add(0,StandardSections.band("left_walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3));
                bands.add(StandardSections.band("right_walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3));
            }
            return new CrossSection(section.id()+(cycle?"_cycle":"")+(walk?"_walk":""),section.version(),bands,
                section.dashedCenter(),section.markings(),section.roadClass(),section.medianConversion(),section.lighting());
        }
    }
    /** A corridor may comprise several authored paths, but shares one section setting. */
    public record MainRoad(String id,String name,List<Integer> ports,boolean ordinaryByDefault){
        public MainRoad{ports=List.copyOf(ports);}
        public String label(){
            return name+(ports.isEmpty()?"":" · "+String.join(" ↔ ",ports.stream().map(p->"口"+p).toList()));
        }
    }
    public record MainRoadOptions(Map<String,Options> roads){
        public MainRoadOptions{
            Objects.requireNonNull(roads);
            if(roads.isEmpty()||roads.size()>4)throw new IllegalArgumentException("立交主路参数数量无效");
            roads=Collections.unmodifiableMap(new LinkedHashMap<>(roads));
            roads.forEach((id,options)->{Objects.requireNonNull(id);Objects.requireNonNull(options);});
        }
        public static MainRoadOptions defaults(Style style){return uniform(style,Options.DEFAULT);}
        /** Old requests applied one selection to every corridor and forced the ground cross-road to ordinary. */
        public static MainRoadOptions uniform(Style style,Options options){
            var roads=new LinkedHashMap<String,Options>();
            for(var road:mainRoads(style))roads.put(road.id(),road.ordinaryByDefault()
                ?new Options(options.lanes(),CrossSection.RoadClass.ORDINARY,options.divider(),options.lights(),options.walk(),options.cycle()):options);
            return DiamondLayout.normalize(style,new MainRoadOptions(roads));
        }
        public Options get(String id){
            var options=roads.get(id);if(options==null)throw new IllegalArgumentException("立交缺少主路参数："+id);return options;
        }
        public MainRoadOptions with(String id,Options options){
            get(id);var updated=new LinkedHashMap<>(roads);updated.put(id,options);return new MainRoadOptions(updated);
        }
        public MainRoadOptions validate(Style style){
            var expected=new LinkedHashSet<String>();for(var road:mainRoads(style))expected.add(road.id());
            if(!style.supportsSlowRoads(true)&&roads.values().stream().anyMatch(Options::slow))
                throw new IllegalArgumentException(SLOW_ROAD_HINT);
            if(!expected.equals(roads.keySet()))throw new IllegalArgumentException("立交主路参数与所选模板不匹配");
            return this;
        }
    }
    public record Knot(Point3 point,double width){
        public Knot{if(!(width>0&&Double.isFinite(width)))throw new IllegalArgumentException("立交路宽无效");}
    }
    /** Terminal bits belong to the complete authored path, not its streaming or work fragments. */
    public record Piece(UUID group,Style style,int order,String name,List<Knot> knots,List<Knot> reference,int terminalFlags,
                        Point3 startRight,Point3 endRight){
        public Piece(UUID group,Style style,int order,String name,List<Knot> knots,List<Knot> reference,int terminalFlags){this(group,style,order,name,knots,reference,terminalFlags,null,null);}
        public Piece(UUID group,Style style,int order,String name,List<Knot> knots){this(group,style,order,name,knots,List.of(),-1);}
        public Piece(UUID group,Style style,int order,String name,List<Knot> knots,List<Knot> reference){this(group,style,order,name,knots,reference,-1);}
        public List<Knot> nominal(){return reference.isEmpty()?knots:reference;}
        public Knot nominalAt(RoadRibbon actual,double meter){
            var points=actual.stations();var ref=nominal();
            // A saved clipped host may add clearance-boundary survey rows without
            // changing this authored path. Locate its nominal point on the
            // authored stations instead of indexing the denser surface rows.
            if(points.size()!=knots.size()){
                var measured=RoadRibbon.fromMeasuredPoints(knots.stream().map(Knot::point).toList());
                meter=meter/Math.max(1e-9,actual.length())*measured.length();points=measured.stations();
            }
            int lo=0,hi=points.size()-1;
            while(hi-lo>1){int mid=(lo+hi)>>>1;if(points.get(mid).length()<meter)lo=mid;else hi=mid;}
            double t=Math.max(0,Math.min(1,(meter-points.get(lo).length())/(points.get(hi).length()-points.get(lo).length())));
            var a=ref.get(lo);var b=ref.get(hi);return new Knot(a.point().mix(b.point(),t),a.width()+(b.width()-a.width())*t);
        }
        public Piece{
            knots=List.copyOf(knots);reference=List.copyOf(reference);
            if(!reference.isEmpty()&&reference.size()!=knots.size())throw new IllegalArgumentException("立交基准点数量不匹配");
            if(knots.size()<2)throw new IllegalArgumentException("立交路段缺少路径");
            if(terminalFlags< -1||terminalFlags>3)throw new IllegalArgumentException("立交端点标志无效");
            if((startRight==null)!=(endRight==null))throw new IllegalArgumentException("立交切口方向缺失");
            if(startRight!=null)for(var frame:List.of(startRight,endRight)){
                double length=Math.hypot(frame.x(),frame.z());
                if(frame.y()!=0||!Double.isFinite(length)||length<1e-9)throw new IllegalArgumentException("立交切口方向无效");
            }
            // NBT's zero double tag has one representation. Keep axis-aligned
            // cut frames equal after saving without changing any nonzero bit.
            if(startRight!=null){
                startRight=new Point3(startRight.x()==0?0:startRight.x(),0,startRight.z()==0?0:startRight.z());
                endRight=new Point3(endRight.x()==0?0:endRight.x(),0,endRight.z()==0?0:endRight.z());
            }
        }
        public Piece withTerminalFlags(int flags){return flags==terminalFlags?this:new Piece(group,style,order,name,knots,reference,flags,startRight,endRight);}
        public Piece bend(RoadGraph.Segment road,Point3 out,Point3 in){
            var path=road.ribbon();var list=new ArrayList<Knot>();var original=new ArrayList<Knot>();
            var da=out.sub(road.edge().out());var db=in.sub(road.edge().in());
            // Sample even a two-knot straight so a dragged handle can introduce curvature.
            var meters=new TreeSet<Double>();for(var s:path.stations())meters.add(s.length());
            for(double d=2;d<path.length();d+=2)meters.add(d);
            for(double d:meters){
                original.add(nominalAt(path,d));var s=path.station(d);double t=d/path.length(),u=1-t;
                list.add(new Knot(s.center().add(da.mul(3*u*u*t)).add(db.mul(3*u*t*t)),s.widthScale()*road.edge().profile().width()));
            }
            return new Piece(group,style,order,name,list,original,terminalFlags);
        }
        public boolean diamondRamp(){return DiamondLayout.matches(style)&&name.startsWith("菱形匝道 · ");}
        public boolean junctionFill(){return name.equals("菱形端部路口")||name.equals("单点中心路口");}
        public boolean junctionApproach(){
            return style==Style.SPUI&&name.startsWith("单点接入 · ")||style==Style.DIAMOND&&name.startsWith("菱形接入 · ")
                    ||DiamondLayout.matches(style)&&(name.equals("主路 2")||name.equals("主路 3")||name.equals("主路 4"));
        }
        public Piece copy(UUID id){return new Piece(id,style,order,name,knots,reference,terminalFlags,startRight,endRight);}
        public RoadRibbon ribbon(Point3 start,Point3 end,double width){
            var a=knots.get(0).point();var b=knots.get(knots.size()-1).point();
            var base=RoadRibbon.fromPoints(knots.stream().map(Knot::point).toList());var points=new ArrayList<Point3>();
            for(var s:base.stations())points.add(s.center().add(start.sub(a).mix(end.sub(b),s.length()/base.length())));
            boolean fixed=startRight!=null&&start.equals(a)&&end.equals(b);
            if(fixed){points.set(0,start);points.set(points.size()-1,end);}
            var path=RoadRibbon.fromMeasuredPoints(points);var stations=new ArrayList<RoadRibbon.Station>();
            // Both work fragments use the measured source frame at their cut.
            // Re-estimating it from independently rounded short chords rotates
            // a wide cycle roof enough to overlap its neighbour at far sites.
            // A moved endpoint changes the path; its previous cut frame no
            // longer describes that new geometry.
            for(int i=0;i<knots.size();i++){
                var s=path.stations().get(i);var frame=fixed?(i==0?startRight:i==knots.size()-1?endRight:null):null;
                stations.add(new RoadRibbon.Station(s.center(),frame==null?s.rightX():frame.x(),frame==null?s.rightZ():frame.z(),s.length(),knots.get(i).width()/width));
            }
            return new RoadRibbon(stations);
        }
    }
    record Leg(String name,boolean ramp,List<Knot> knots){}
    private record Layout(List<Point3> directions,List<Leg> legs){}
    private record Variant(Style style,int loops){}
    private static final Map<Variant,Layout> layouts=new HashMap<>();
    private static final Map<Style,List<MainRoad>> mainRoads=new EnumMap<>(Style.class);
    /** Stable IDs follow complete corridors, including the two transitions of a double-trumpet link. */
    public static String mainRoadId(Style style,String name){
        if(name.startsWith("单点接入 · "))name=name.substring("单点接入 · ".length());
        if(name.startsWith("菱形接入 · "))name=name.substring("菱形接入 · ".length());
        if(style==Style.DOUBLE_TRUMPET&&(name.equals("AB 侧 主路 2")||name.equals("CD 侧 主路 2")||name.equals("双喇叭中央连接段")))return "link";
        for(int i=1;i<=4;i++)if(name.equals("主路 "+i)||name.startsWith("主路 "+i+" · "))return "main_"+i;
        return name.equals("E 支路")?"main_3":null;
    }
    /** Port numbers are the same numbers shown on the template preview map, also after rotation or reflection. */
    public static synchronized List<MainRoad> mainRoads(Style style){
        if(DiamondLayout.matches(style))return DiamondLayout.mainRoads(style);
        return mainRoads.computeIfAbsent(style,key->{
            var source=load(style,style.defaultLoops());var names=new LinkedHashMap<String,String>();
            for(var leg:source.legs())if(!leg.ramp()){
                String id=mainRoadId(style,leg.name());
                if(id==null)throw new IllegalArgumentException("立交主路缺少归属："+leg.name());
                names.putIfAbsent(id,id.equals("link")?"中央连接路":leg.name().equals("E 支路")?"E 支路":"主路 "+id.substring(5));
            }
            var ports=new LinkedHashMap<String,List<Integer>>();for(String id:names.keySet())ports.put(id,new ArrayList<>());
            for(int i=0;i<source.directions().size();i++){
                var target=source.directions().get(i);Leg closest=null;double best=Double.POSITIVE_INFINITY;
                for(var leg:source.legs())if(!leg.ramp())for(var tip:List.of(leg.knots().get(0),leg.knots().get(leg.knots().size()-1))){
                    double distance=Math.hypot(tip.point().x()-target.x(),tip.point().z()-target.z());
                    if(distance<best){closest=leg;best=distance;}
                }
                ports.get(mainRoadId(style,Objects.requireNonNull(closest).name())).add(i+1);
            }
            var result=new ArrayList<MainRoad>();for(var entry:names.entrySet())result.add(new MainRoad(entry.getKey(),entry.getValue(),ports.get(entry.getKey()),
                (style==Style.DIAMOND||style==Style.SPUI)&&entry.getKey().equals("main_2")));
            return List.copyOf(result);
        });
    }
    private static synchronized Layout load(Style style,int loops){
        if(style.selectableLoops()&&(loops<0||loops>15||Integer.bitCount(loops)!=2))throw new IllegalArgumentException("请选择两个左转回环的位置");
        return layouts.computeIfAbsent(new Variant(style,style.selectableLoops()?loops:0),v->{
            var s=v.style();
            String suffix=s==Style.HYBRID&&loops!=5?"_"+loops:"";
            String resource="/data/splineroads/interchanges/"+s.name().toLowerCase(Locale.ROOT)+suffix+".srt";
            try(var stream=InterchangeLayout.class.getResourceAsStream(resource)){
                if(stream==null)throw new IOException(resource);
                try(var in=new DataInputStream(new GZIPInputStream(stream))){
                    if(in.readInt()!=0x53524931)throw new IOException("template header");
                    var dirs=new ArrayList<Point3>();for(int n=in.readInt();n>0;n--)dirs.add(new Point3(in.readFloat(),0,in.readFloat()));
                    var legs=new ArrayList<Leg>();for(int n=in.readInt();n>0;n--){
                        var name=in.readUTF();var ramp=in.readBoolean();in.readInt();in.readInt();
                        var knots=new ArrayList<Knot>();for(int k=in.readInt();k>0;k--){
                            var knot=new Knot(new Point3(in.readFloat(),in.readFloat(),in.readFloat()),Math.max(.05,2*in.readFloat()));
                            if(knots.isEmpty()||knot.point().distance(knots.get(knots.size()-1).point())>1e-5)knots.add(knot);
                        }
                        if(knots.size()>=2)legs.add(new Leg(name,ramp,List.copyOf(knots)));
                    }
                    if(s==Style.DIAMOND)diamondJunctions(legs);
                    if(s==Style.SPUI){
                        legs.removeIf(leg->leg.name().equals("单点中心路口"));
                        var approaches=new ArrayList<Leg>();
                        for(var leg:legs){
                            if(leg.name().equals("主路 1"))continue;
                            var start=leg.knots().get(0);var end=leg.knots().get(leg.knots().size()-1);
                            boolean inward=start.point().distance(new Point3(0,0,0))>end.point().distance(new Point3(0,0,0));
                            var mouth=inward?end:start;
                            var center=new Knot(new Point3(0,mouth.point().y(),0),mouth.width());
                            var adjacent=leg.knots().get(inward?leg.knots().size()-2:1).point();
                            var direction=mouth.point().sub(adjacent);
                            var handle=mouth.point().add(direction.mul(mouth.point().distance(center.point())/(3*mouth.point().distance(adjacent))));
                            var curve=new RoadCurve(mouth.point(),handle,center.point().mix(mouth.point(),1./3),center.point());
                            var knots=new ArrayList<Knot>();
                            for(var at:curve.samples(.015))knots.add(new Knot(at,mouth.width()));
                            if(!inward)Collections.reverse(knots);
                            approaches.add(new Leg("单点接入 · "+leg.name(),leg.ramp(),knots));
                        }
                        legs.addAll(approaches);
                    }
                    if(s==Style.DOUBLE_TRUMPET)shortenUnusedEnds(legs);
                    if(s==Style.CLOVER_INDIRECT)legs=InterchangeElevations.indirect(indirectLoops(legs,loops));
                    if(s==Style.TURBINE)legs=InterchangeElevations.turbine(legs);
                    return new Layout(List.copyOf(dirs),List.copyOf(legs));
                }
            }catch(IOException ex){throw new IllegalArgumentException("无法打开立交模板 "+s.label,ex);}
        });
    }
    /** The two through roads only need an approach beyond their last actual
     * crossing or ramp. Keep all connected geometry, including the toll link. */
    private static void shortenUnusedEnds(List<Leg> legs){
        var source=List.copyOf(legs);
        for(int index=0;index<legs.size();index++){
            var main=legs.get(index);
            if(main.ramp()||main.knots().size()!=2||!Set.of("主路 1","主路 2").contains(main.name()))continue;
            var first=main.knots().get(0);var last=main.knots().get(1);var delta=last.point().sub(first.point());
            double length=Math.hypot(delta.x(),delta.z());if(length<1)continue;
            double dx=delta.x()/length,dz=delta.z()/length,low=length,high=0;
            for(var other:source)if(other!=main)for(int i=1;i<other.knots().size();i++){
                var a=other.knots().get(i-1);var b=other.knots().get(i);
                var pa=a.point().sub(first.point());var pb=b.point().sub(first.point());
                double acrossA=pa.z()*dx-pa.x()*dz,acrossB=pb.z()*dx-pb.x()*dz;
                double half=Math.max(a.width(),b.width())/2,reach=Math.max(first.width(),last.width())/2+half+.5;
                double from=0,to=1,change=acrossB-acrossA;
                if(Math.abs(change)<1e-9){if(Math.abs(acrossA)>reach)continue;}
                else{
                    double one=(-reach-acrossA)/change,two=(reach-acrossA)/change;
                    from=Math.max(0,Math.min(one,two));to=Math.min(1,Math.max(one,two));if(from>to)continue;
                }
                double alongA=pa.x()*dx+pa.z()*dz,alongB=pb.x()*dx+pb.z()*dz;
                double one=alongA+(alongB-alongA)*from,two=alongA+(alongB-alongA)*to;
                low=Math.min(low,Math.min(one,two)-half);high=Math.max(high,Math.max(one,two)+half);
            }
            if(low>high)continue;
            double from=Math.max(0,low-64),to=Math.min(length,high+64);
            // Trim only a genuinely redundant long straight tail. A short margin
            // beside an authored terminal must retain its original mouth geometry.
            if(from<80)from=0;if(length-to<80)to=length;
            if(from==0&&to==length)continue;
            var a=new Knot(first.point().mix(last.point(),from/length),first.width()+(last.width()-first.width())*from/length);
            var b=new Knot(first.point().mix(last.point(),to/length),first.width()+(last.width()-first.width())*to/length);
            legs.set(index,new Leg(main.name(),false,List.of(a,b)));
        }
    }
    /** Replace the legacy triangle fans with four connected approaches at each ramp terminal. */
    private static void diamondJunctions(List<Leg> legs){
        record Mouth(Knot tip,Leg road,boolean atStart){}
        var roads=new HashMap<Point3,Leg>();
        for(var road:legs)if(!road.name().equals("菱形端部路口")){
            roads.put(road.knots().get(0).point(),road);
            roads.put(road.knots().get(road.knots().size()-1).point(),road);
        }
        var terminals=new LinkedHashMap<Boolean,List<Mouth>>();
        for(var fill:legs)if(fill.name().equals("菱形端部路口")){
            var tip=fill.knots().get(0);var road=roads.get(tip.point());if(road==null)continue;
            terminals.computeIfAbsent(tip.point().z()>0,key->new ArrayList<>()).add(new Mouth(tip,road,road.knots().get(0).point().equals(tip.point())));
        }
        legs.removeIf(leg->leg.name().equals("菱形端部路口"));
        for(var mouths:terminals.values()){
            var center=mouths.stream().map(m->m.tip().point()).reduce(new Point3(0,0,0),Point3::add).mul(1d/mouths.size());
            for(var mouth:mouths){
                var middle=new Knot(center,mouth.tip().width());
                var path=mouth.atStart()?List.of(middle,mouth.tip()):List.of(mouth.tip(),middle);
                legs.add(new Leg("菱形接入 · "+mouth.road().name(),mouth.road().ramp(),path));
            }
        }
    }
    // Keep the handedness and vertical levels of the authored 2.2 ramps. Opposite arms
    // share an elevation, so a half-turn gives the complementary movement on that same level.
    private static ArrayList<Leg> indirectLoops(List<Leg> source,int mask){
        var result=new ArrayList<Leg>();var turns=new ArrayList<Leg>();
        for(var leg:source){
            if(leg.name().endsWith("环绕")||leg.name().endsWith("非定向左转")){turns.add(leg);continue;}
            if(!leg.name().startsWith("连续集散道")){result.add(leg);continue;}
            int arm=Integer.parseInt(leg.name().substring(leg.name().lastIndexOf(' ')+1));
            boolean departure=(mask&(1<<arm))!=0,arrival=(mask&(1<<((arm+1)%4)))!=0;
            if(!arrival&&!departure)continue;
            if(arrival&&departure){result.add(leg);continue;}
            var a=leg.knots().get(0);var b=leg.knots().get(leg.knots().size()-1);
            var along=b.point().sub(a.point()).mul(1/b.point().distance(a.point()));
            var mouth=departure?b:a;var points=new ArrayList<Knot>();
            for(int i=0;i<=20;i++){
                double t=i/20.,fade=t*t*(3-2*t);
                var p=mouth.point().add(along.mul((departure?-1:1)*80*t)).sub(along.left().mul(.5*fade));
                points.add(new Knot(p,mouth.width()-2*fade));
            }
            if(departure)Collections.reverse(points);
            result.add(new Leg(leg.name(),true,points));
        }
        // Rotate adjacent choices as one pair. Independently swapping a single ramp onto
        // an adjacent arm would put two indirect movements on the same level at a crossing.
        int rotation=switch(mask){case 6->1;case 12->2;case 9->3;default->0;};
        double floors=turns.get(0).knots().get(0).point().y()+turns.get(1).knots().get(0).point().y();
        for(int arm=0;arm<4;arm++){
            var base=turns.get(arm);boolean loop=(mask&(1<<arm))!=0;
            int quarter=rotation;
            if(mask==5||mask==10)quarter=loop==base.name().endsWith("环绕")?0:2;
            var mate=turns.get(Math.floorMod(arm-quarter,4));var knots=new ArrayList<Knot>();
            for(var k:mate.knots()){
                var p=k.point();for(int i=0;i<quarter;i++)p=new Point3(-p.z(),floors-p.y(),p.x());
                knots.add(new Knot(p,k.width()));
            }
            result.add(new Leg(base.name().split(" ")[0]+(loop?" 环绕":" 非定向左转"),true,knots));
        }
        return detachedIndirectMouths(result);
    }
    private record SharedMouth(Leg host,Knot tip,Point3 forward,double meter,double length){}
    private record IndirectJoin(Leg leg,SharedMouth entry,SharedMouth exit){}
    /** A non-directional movement leaves a right-turn ramp after that ramp has
     * separated from the mainline, and rejoins another right-turn ramp before its
     * common return. The complete right-turn paths own those shared stems. */
    private static ArrayList<Leg> detachedIndirectMouths(List<Leg> source){
        var joins=new HashMap<String,IndirectJoin>();var stems=new HashMap<String,double[]>();
        for(var leg:source)if(leg.name().endsWith(" 非定向左转")){
            char from=leg.name().charAt(0),to=leg.name().charAt(2);
            var entry=source.stream().filter(l->l.name().endsWith(" 右转")&&l.name().charAt(0)==from).findFirst().orElseThrow();
            var exit=source.stream().filter(l->l.name().endsWith(" 右转")&&l.name().charAt(2)==to).findFirst().orElseThrow();
            var a=sharedMouth(source,entry,true);var b=sharedMouth(source,exit,false);
            joins.put(leg.name(),new IndirectJoin(leg,a,b));
            stems.computeIfAbsent(entry.name(),k->new double[]{80,80})[0]=a.meter()+96;
            stems.computeIfAbsent(exit.name(),k->new double[]{80,80})[1]=b.length()-b.meter()+96;
        }
        var result=new ArrayList<Leg>();
        for(var leg:source){
            var join=joins.get(leg.name());var held=stems.get(leg.name());
            if(join!=null)result.add(sharedIndirect(join));
            else if(held!=null)result.add(InterchangeElevations.withLevelStems(leg,held[0],held[1]));
            else result.add(leg);
        }
        return result;
    }
    private static SharedMouth sharedMouth(List<Leg> source,Leg host,boolean start){
        var knots=host.knots();double[] stations=horizontalStations(knots);double total=stations[stations.length-1];
        for(int step=1;step<knots.size();step++){
            int i=start?step:knots.size()-step;var a=knots.get(i-1);var b=knots.get(i);
            double at=(stations[i-1]+stations[i])/2,fromEnd=start?at:total-at;
            if(fromEnd<150)continue;
            var p=a.point().mix(b.point(),.5);double width=(a.width()+b.width())/2;
            double gap=Double.POSITIVE_INFINITY;
            for(var main:source)if(!main.ramp())for(int j=1;j<main.knots().size();j++){
                var u=main.knots().get(j-1);var v=main.knots().get(j);var delta=v.point().sub(u.point());
                double norm=delta.x()*delta.x()+delta.z()*delta.z();
                double t=Math.max(0,Math.min(1,((p.x()-u.point().x())*delta.x()+(p.z()-u.point().z())*delta.z())/norm));
                var q=u.point().mix(v.point(),t);double mainWidth=u.width()+(v.width()-u.width())*t;
                gap=Math.min(gap,Math.hypot(p.x()-q.x(),p.z()-q.z())-(mainWidth+width)/2);
            }
            if(gap<12)continue;
            var delta=b.point().sub(a.point());double span=Math.hypot(delta.x(),delta.z());
            double height=knots.get(start?0:knots.size()-1).point().y();
            return new SharedMouth(host,new Knot(new Point3(p.x(),height,p.z()),width),new Point3(delta.x()/span,0,delta.z()/span),at,total);
        }
        throw new IllegalArgumentException("非定向匝道缺少已经脱离主路的共用路段："+host.name());
    }
    private static double[] horizontalStations(List<Knot> knots){
        var result=new double[knots.size()];
        for(int i=1;i<knots.size();i++){
            var a=knots.get(i-1).point();var b=knots.get(i).point();
            result[i]=result[i-1]+Math.hypot(b.x()-a.x(),b.z()-a.z());
        }
        return result;
    }
    private static double nearestStation(List<Knot> knots,double[] stations,Point3 point){
        double best=Double.POSITIVE_INFINITY,meter=0;
        for(int i=1;i<knots.size();i++){
            var a=knots.get(i-1).point();var b=knots.get(i).point();var delta=b.sub(a);
            double norm=delta.x()*delta.x()+delta.z()*delta.z();
            double t=Math.max(0,Math.min(1,((point.x()-a.x())*delta.x()+(point.z()-a.z())*delta.z())/norm));
            var p=a.mix(b,t);double distance=Math.hypot(p.x()-point.x(),p.z()-point.z());
            if(distance<best){best=distance;meter=stations[i-1]+t*(stations[i]-stations[i-1]);}
        }
        return meter;
    }
    private static Point3 planarDirection(Point3 from,Point3 to){
        var delta=to.sub(from);return new Point3(delta.x(),0,delta.z()).mul(1/Math.hypot(delta.x(),delta.z()));
    }
    private static void sharedCurve(List<Knot> result,Point3 from,Point3 to,Point3 out,Point3 in,double width){
        double run=Math.hypot(to.x()-from.x(),to.z()-from.z())/3;
        var curve=new RoadCurve(from,from.add(out.mul(run)),to.sub(in.mul(run)),to);
        for(var point:curve.samples(.025))if(result.isEmpty()||point.distance(result.get(result.size()-1).point())>1e-7)
            result.add(new Knot(point,width));
    }
    private static Leg sharedIndirect(IndirectJoin join){
        var source=join.leg().knots();var stations=horizontalStations(source);double length=stations[stations.length-1];
        var a=join.entry();var b=join.exit();
        double from=Math.min(length*.42,nearestStation(source,stations,a.tip().point())+120);
        double to=Math.max(length*.58,nearestStation(source,stations,b.tip().point())-120);
        int first=1,last=source.size()-2;
        while(first<last&&stations[first]<from)first++;
        while(last>first&&stations[last]>to)last--;
        var result=new ArrayList<Knot>();double width=a.tip().width();
        result.add(a.tip());
        var leave=a.tip().point().add(a.forward().mul(4));result.add(new Knot(leave,width));
        sharedCurve(result,leave,source.get(first).point(),a.forward(),planarDirection(source.get(first-1).point(),source.get(first+1).point()),width);
        for(int i=first+1;i<=last;i++)result.add(new Knot(source.get(i).point(),width));
        var approach=b.tip().point().sub(b.forward().mul(4));
        sharedCurve(result,source.get(last).point(),approach,planarDirection(source.get(last-1).point(),source.get(last+1).point()),b.forward(),width);
        result.add(b.tip());
        return new Leg(join.leg().name(),true,List.copyOf(result));
    }
    public static List<Point3> portPositions(Style style,boolean mirror){
        if(DiamondLayout.matches(style))return DiamondLayout.place(style,new UUID(0,0),new Point3(0,0,0),0,mirror,false,MainRoadOptions.defaults(style)).ports().stream().map(RoadGraph.Node::position).toList();
        var layout=load(style,style.defaultLoops());
        var tips=layout.legs().stream().filter(l->!l.ramp())
                .flatMap(l->java.util.stream.Stream.of(l.knots().get(0),l.knots().get(l.knots().size()-1)))
                .map(Knot::point).toList();
        return layout.directions().stream().map(d->tips.stream()
                .min(Comparator.comparingDouble(p->Math.hypot(p.x()-d.x(),p.z()-d.z()))).orElseThrow())
                .map(p->new Point3(p.x(),p.y(),mirror?-p.z():p.z()))
                .sorted(Comparator.comparingDouble(p->Math.atan2(p.z(),p.x()))).toList();
    }
    public static List<Double> portAngles(Style style,boolean mirror){
        if(DiamondLayout.matches(style))return portPositions(style,mirror).stream().map(p->Math.atan2(p.z(),p.x())).toList();
        return load(style,style.defaultLoops()).directions().stream().map(p->Math.atan2(mirror?-p.z():p.z(),p.x())).sorted().toList();
    }
    public record Plan(List<RoadGraph.Segment> roads,List<RoadGraph.Node> ports){}
    private static Point3 transform(Point3 p,Point3 center,double angle,boolean mirror){
        double c=Math.cos(angle),s=Math.sin(angle),z=mirror?-p.z():p.z();
        return new Point3(center.x()+c*p.x()-s*z,center.y()+p.y(),center.z()+s*p.x()+c*z);
    }
    public static Plan place(Style style,UUID owner,Point3 center,double angle,boolean mirror){
        return place(style,owner,center,angle,mirror,style.defaultLoops());
    }
    public static Plan place(Style style,UUID owner,Point3 center,double angle,boolean mirror,int loops){
        return place(style,owner,center,angle,mirror,loops,false);
    }
    public static Plan place(Style style,UUID owner,Point3 center,double angle,boolean mirror,int loops,boolean leftTraffic){
        return place(style,owner,center,angle,mirror,loops,leftTraffic,Options.DEFAULT);
    }
    public static Plan place(Style style,UUID owner,Point3 center,double angle,boolean mirror,int loops,boolean leftTraffic,Options options){
        return place(style,owner,center,angle,mirror,loops,leftTraffic,MainRoadOptions.uniform(style,options));
    }
    public static Plan place(Style style,UUID owner,Point3 center,double angle,boolean mirror,int loops,boolean leftTraffic,MainRoadOptions options){
        if(!Double.isFinite(angle))throw new IllegalArgumentException("旋转角无效");
        options.validate(style);
        if(DiamondLayout.matches(style))return DiamondLayout.place(style,owner,center,angle,mirror,leftTraffic,options);
        var layout=withProfiles(load(style,loops),style,options);var group=UUID.randomUUID();var roads=new ArrayList<RoadGraph.Segment>();
        var ends=new HashMap<Point3,RoadGraph.Node>();var tips=new ArrayList<RoadGraph.Node>();
        var ramp=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("r1")).findFirst().orElseThrow();
        int order=0;
        for(var leg:layout.legs()){
            var knots=new ArrayList<Knot>();double length=0,phase=0;var alignment=UUID.randomUUID();
            var section=leg.ramp()?ramp:options.get(mainRoadId(style,leg.name())).profile(false);
            // A reflected ramp sits on the opposite carriageway. Orient its physical
            // path for the side of traffic supplied by the selected main roads.
            boolean reverse=leg.ramp()&&(mirror!=leftTraffic);
            String name=reverse?reverseMovement(leg.name()):leg.name();
            if(leftTraffic&&leg.ramp())name=name.contains("左转")?name.replace("左转","右转"):name.replace("右转","左转");
            if(leg.name().startsWith("连续集散道 ")){
                String inner=leftTraffic?"right_edge":"left_edge";
                section=new CrossSection("r1_weave_"+inner,1,ramp.bands(),false,
                    Map.of("outer:"+inner,new RoadPaint.Style(RoadPaint.Pattern.DASH_WHITE,.15)),ramp.roadClass());
            }
            if(leftTraffic&&!leg.ramp())section=StandardSections.mirror(section);
            double workSpan=80;
            if(style==Style.SPUI&&leg.name().startsWith("单点接入 · ")){
                // A width-scaled approach can be just over one work section long.
                // Equal cuts keep a usable junction arm at either traffic-oriented
                // end instead of leaving a centimetre tail beside the central node.
                double total=0;
                for(int i=1;i<leg.knots().size();i++)total+=leg.knots().get(i).point().distance(leg.knots().get(i-1).point());
                workSpan=total/Math.max(1,(int)Math.ceil(total/80));
            }
            for(int i=0;i<leg.knots().size();i++){
                var raw=leg.knots().get(reverse?leg.knots().size()-1-i:i);
                var knot=new Knot(transform(raw.point(),center,angle,mirror),raw.width());
                if(!knots.isEmpty()){
                    var prev=knots.get(knots.size()-1);double dist=prev.point().distance(knot.point());
                    while(length+dist>workSpan+.0001){
                        // Reuse an authored point already within the cut tolerance.
                        // Cutting back from a tiny overshoot would reverse the final
                        // chord, flip its edge normal and desynchronise paint meters.
                        if(length>=workSpan-.0001){
                            emit(roads,ends,owner,section,new Piece(group,style,order,name,knots,List.of(),phase==0?1:0),alignment,phase);
                            phase+=length;knots=new ArrayList<>();knots.add(prev);length=0;
                            continue;
                        }
                        double fraction=(workSpan-length)/dist;
                        var seam=new Knot(prev.point().mix(knot.point(),fraction),prev.width()+(knot.width()-prev.width())*fraction);
                        knots.add(seam);
                        emit(roads,ends,owner,section,new Piece(group,style,order,name,knots,List.of(),phase==0?1:0),alignment,phase);
                        phase+=length+prev.point().distance(seam.point());knots=new ArrayList<>();knots.add(seam);length=0;
                        prev=seam;dist=prev.point().distance(knot.point());
                    }
                    length+=dist;
                }
                knots.add(knot);
            }
            if(length>1e-5)emit(roads,ends,owner,section,new Piece(group,style,order,name,knots,List.of(),(phase==0?1:0)|2),alignment,phase);
            if(!leg.ramp()){
                for(int index:new int[]{0,leg.knots().size()-1})
                    tips.add(ends.get(transform(leg.knots().get(index).point(),center,angle,mirror)));
            }
            order++;
        }
        var ports=new ArrayList<RoadGraph.Node>();
        for(var target:layout.directions()){
            var world=transform(target,center,angle,mirror);
            var best=tips.stream().filter(Objects::nonNull).filter(n->!ports.contains(n)).min(Comparator.comparingDouble(n->Math.hypot(n.position().x()-world.x(),n.position().z()-world.z()))).orElseThrow();
            ports.add(best);
        }
        return InterchangeSigns.decorate(InterchangeSlowRoutes.prepare(new Plan(List.copyOf(roads),List.copyOf(ports))));
    }
    private static boolean ordinaryCrossRoad(Style style,Leg leg){
        return (style==Style.DIAMOND||style==Style.SPUI)&&!leg.ramp()&&!leg.name().equals("主路 1");
    }
    private static double widest(Leg leg){return leg.knots().stream().mapToDouble(Knot::width).max().orElseThrow();}
    private static Point3 scale(Point3 p,double amount){return new Point3(p.x()*amount,p.y(),p.z()*amount);}
    private static double outerMotor(CrossSection section,int side){
        double x=-section.width()/2,result=0;
        for(var band:section.bands()){
            if(band.kind()==CrossSection.Kind.MOTOR||band.kind()==CrossSection.Kind.BUS)
                result=Math.max(result,side<0?-x:x+band.width());
            x+=band.width();
        }
        return result;
    }
    private record Host(Leg leg,Point3 projection,double rightX,double rightZ,double lateral,double width,double score){}
    /** Find a same-level, tangent through road; an overpass is never a merge host. */
    private static Host host(Layout layout,Point3 at,Point3 tangent){
        Host best=null;double tangentLength=Math.hypot(tangent.x(),tangent.z());
        for(var leg:layout.legs())if(!leg.ramp())for(int i=1;i<leg.knots().size();i++){
            var a=leg.knots().get(i-1);var b=leg.knots().get(i);var v=b.point().sub(a.point());
            double length=Math.hypot(v.x(),v.z());if(length<1e-7)continue;
            if(Math.abs(v.x()*tangent.x()+v.z()*tangent.z())<.92*length*tangentLength)continue;
            var delta=at.sub(a.point());double t=(delta.x()*v.x()+delta.z()*v.z())/(length*length);
            if(t<-.00001||t>1.00001)continue;t=Math.max(0,Math.min(1,t));
            var point=a.point().mix(b.point(),t);if(Math.abs(at.y()-point.y())>.2)continue;
            double rx=-v.z()/length,rz=v.x()/length,lateral=(at.x()-point.x())*rx+(at.z()-point.z())*rz;
            double width=a.width()+(b.width()-a.width())*t;
            if(Math.abs(lateral)<width*.12||Math.abs(lateral)>width/2+4)continue;
            double score=Math.abs(Math.abs(lateral)-width*.4)+10*Math.abs(at.y()-point.y());
            if(best==null||score<best.score())best=new Host(leg,point,rx,rz,lateral,width,score);
        }
        return best;
    }
    private static Point3 collectorPosition(Layout source,Map<Leg,CrossSection> profiles,Point3 at,Point3 tangent,double width,double scale){
        var match=host(source,at,tangent);if(match==null)return null;
        int side=match.lateral()<0?-1:1;
        // The collector divider replaces the host's painted edge. A narrow paved
        // verge paints 0.3 m outside the motor band; ignoring that offset left a
        // second solid line beside the dashed weaving line on ordinary roads.
        double paint=Math.abs(RampMouths.motorPaintEdge(profiles.get(match.leg()),side))*match.width()/widest(match.leg());
        double motor=outerMotor(profiles.get(match.leg()),side)*match.width()/widest(match.leg());
        double lateral=side*(Math.max(paint-.2,motor)+width/2);
        return new Point3(match.projection().x()*scale+match.rightX()*lateral,at.y(),match.projection().z()*scale+match.rightZ()*lateral);
    }
    private static Knot measuredKnot(Leg leg,double meter){
        var knots=leg.knots();double walked=0;
        for(int i=1;i<knots.size();i++){
            var a=knots.get(i-1);var b=knots.get(i);double length=a.point().distance(b.point());
            if(meter<=walked+length){double f=Math.max(0,Math.min(1,(meter-walked)/length));return new Knot(a.point().mix(b.point(),f),a.width()+(b.width()-a.width())*f);}
            walked+=length;
        }
        return knots.get(knots.size()-1);
    }
    /** A narrow paved verge cannot contain the authored highway mouth's initial
     * offset. Start its complete end face inside the actual same-level pavement;
     * the existing endpoint blend then opens it smoothly into the original ramp. */
    static double mainMouthLateral(CrossSection section,int side,double sectionScale,double lateral,double rampWidth){
        double shoulder=levelShoulder(section,side);
        if(shoulder*sectionScale>=3-1e-7)return lateral;
        double pavement=(outerMotor(section,side)+shoulder)*sectionScale;
        return Math.min(lateral,pavement-rampWidth/2);
    }
    private static double levelShoulder(CrossSection section,int side){
        var bands=section.bands();int outer=side<0?0:bands.size()-1;
        while(outer>=0&&outer<bands.size()&&bands.get(outer).kind()!=CrossSection.Kind.MOTOR&&bands.get(outer).kind()!=CrossSection.Kind.BUS)outer-=side;
        if(outer<0||outer>=bands.size())return Double.POSITIVE_INFINITY;
        var motor=bands.get(outer);double shoulder=0;
        for(int i=outer+side;i>=0&&i<bands.size();i+=side){
            var band=bands.get(i);
            if(InterchangeWeaving.auxiliary(band)||band.kind()!=CrossSection.Kind.SHOULDER||Math.abs(band.height()-motor.height())>1e-6
                    ||band.direction()!=CrossSection.Flow.NONE&&band.direction()!=motor.direction())break;
            shoulder+=band.width();
        }
        return shoulder;
    }
    // Start a narrow-verge fan inside the verge. The authored three-metre
    // cap only fits on an emergency shoulder. Anchor the inner boundary first,
    // then add half of the *current* width, including between work cuts.
    private static final double FAN_TIP=.25;
    public static boolean hasEmergencyShoulder(CrossSection profile,int side){
        return levelShoulder(profile,side)>=3-1e-7;
    }
    public record Fan(double center,double width){}
    public static Fan surveyedFan(CrossSection profile,int side,double distance,double reach,double full){
        double t=fade(distance,Math.min(18,reach/2));
        double width=FAN_TIP*t+full*(1-t);
        return new Fan(fanEdge(profile,side)+width/2,width);
    }
    public static double fanEdge(CrossSection profile,int side){
        return Math.max(outerMotor(profile,side),Math.abs(RampMouths.motorPaintEdge(profile,side))-.2);
    }
    /** The through lane owns the inside of the widening. Roll off that
     * parallel edge onto a measured outgoing tangent, not back to a fixed
     * template offset at the end of the first construction piece. */
    public record Departure(double scale,double edge,double full,double end,double rise,double slope,double turn){
        public Fan at(double distance){
            double width=FAN_TIP+(full-FAN_TIP)*(1-fade(distance*scale,18));
            double t=Math.max(0,Math.min(1,1-(end-distance)/turn));
            double tail=Math.min(turn,Math.min(24,.7*rise/Math.max(.001,slope)));
            double u=Math.max(0,1-(end-distance)/tail);
            double join=tail*slope/2;
            double bend=t*t*(3-2*t)*(rise-join)+u*u*join;
            return new Fan(edge+width/2+bend,width);
        }
        public boolean curved(double from,double to){
            return from<18/scale||to>end-turn&&from<end;
        }
    }
    public static Departure departure(RoadRibbon path,boolean start,Point3 host,Point3 outward,double scale,double edge,double full){
        var rows=path.stations();double length=path.length();
        double limit=length<110?length:Math.min(150,length*.65);
        double target=Math.min(96,limit);
        for(int i=1;i<rows.size();i++){
            var row=rows.get(start?i:rows.size()-1-i);
            double d=start?row.length():length-row.length();
            if(d+1e-6<target)continue;
            double rise=RampMouths.dot(row.center().sub(host),outward)*scale-edge-full/2;
            var next=rows.get(start?Math.min(i+1,rows.size()-1):Math.max(0,rows.size()-2-i));
            double slope=next==row?RampMouths.dot(RampMouths.tangent(row),outward)*scale*(start?1:-1):
                    RampMouths.dot(next.center().sub(row.center()),outward)*scale/Math.abs(next.length()-row.length());
            if(rise>.45&&slope>=-1e-5){
                // A smoothstep and a tangent parabola with non-negative
                // gains keep the departure monotone, even with a late turn.
                double turn=d-Math.max(18/scale,30);
                if(turn>10)return new Departure(scale,edge,full,d,rise,Math.max(0,slope),turn);
            }
            if(d>=limit-1e-5)break;
        }
        return null;
    }
    private static void roundOpening(List<Knot> knots,Approach approach,boolean start,double scale){
        if(approach==null||approach.emergency()||TrafficSignals.slowPath(approach.profile()))return;
        if(!start)Collections.reverse(knots);
        var path=RoadRibbon.fromMeasuredPoints(knots.stream().map(Knot::point).toList());
        var h=approach.host();var axis=new Point3(h.rightX(),0,h.rightZ()).mul(approach.side());
        var origin=scale(h.projection(),scale);
        var tip=knots.get(0);double edge=RampMouths.dot(tip.point().sub(origin),axis)-tip.width()/2;
        var curve=departure(path,true,origin,axis,1,edge,approach.fullWidth());
        if(curve!=null){
            var rows=path.stations();var result=new ArrayList<Knot>();result.add(tip);
            for(int i=1;i<rows.size();i++){
                var a=rows.get(i-1);var b=rows.get(i);
                if(a.length()>=curve.end()-1e-6){result.add(knots.get(i));continue;}
                int n=curve.curved(a.length(),b.length())?(int)Math.ceil((b.length()-a.length())/.5):1;
                for(int j=1;j<=n;j++){
                    // Keep the authored node and end face exactly, including
                    // short stems whose last station is the shared fork.
                    if(j==n&&b.length()>=curve.end()-1e-6){result.add(knots.get(i));continue;}
                    double t=(double)j/n;
                    var p=a.center().mix(b.center(),t);
                    var fan=curve.at(a.length()+(b.length()-a.length())*t);
                    result.add(new Knot(p.add(axis.mul(fan.center()-RampMouths.dot(p.sub(origin),axis))),fan.width()));
                }
            }
            knots.clear();knots.addAll(result);
        }
        if(!start)Collections.reverse(knots);
    }
    private record Approach(Host host,CrossSection profile,int side,boolean emergency,double tipWidth,double fullWidth){}
    private static Approach earlyApproach(Layout source,Map<Leg,CrossSection> profiles,
            Style style,Leg leg,boolean start){
        if(!leg.ramp()||leg.name().startsWith("连续集散道 "))return null;
        var knots=leg.knots();var tip=knots.get(start?0:knots.size()-1);double full=widest(leg);
        if(tip.width()>=full*.94)return null;
        var adjacent=knots.get(start?1:knots.size()-2).point();var match=host(source,tip.point(),adjacent.sub(tip.point()));
        if(match==null)return null;
        if(terminalLeg(style,match.leg().name())&&match.projection().distance(match.leg().knots().get(match.leg().knots().size()-1).point())<.05)return null;
        var profile=profiles.get(match.leg());int side=match.lateral()<0?-1:1;
        double sectionScale=match.width()/widest(match.leg());
        boolean emergency=mainMouthLateral(profile,side,sectionScale,1e6,tip.width())==1e6;
        return new Approach(match,profile,side,emergency,emergency?tip.width():Math.min(FAN_TIP,tip.width()),full);
    }
    /** Keep authored ramps at their original width while fitting their mouths to the
     * selected lanes. Wider mainlines enlarge the horizontal layout, never the lane
     * width of a single-lane ramp. Shared mouths use one displacement for every leg. */
    private static Layout withProfiles(Layout source,Style style,MainRoadOptions options){
        Objects.requireNonNull(options);double scale=1;
        var profiles=new HashMap<Leg,CrossSection>();var mainEnds=new HashSet<Point3>();
        for(var leg:source.legs())if(!leg.ramp()){
            var section=options.get(mainRoadId(style,leg.name())).profile(false);profiles.put(leg,section);
            scale=Math.max(scale,section.width()/widest(leg));
            mainEnds.add(leg.knots().get(0).point());mainEnds.add(leg.knots().get(leg.knots().size()-1).point());
        }
        var collectors=new HashSet<Point3>();
        for(var leg:source.legs())if(leg.name().startsWith("连续集散道 ")){
            collectors.add(leg.knots().get(0).point());collectors.add(leg.knots().get(leg.knots().size()-1).point());
        }
        var moves=new HashMap<Point3,Point3>();
        for(var leg:source.legs())if(leg.ramp())for(boolean start:List.of(true,false)){
            int end=start?0:leg.knots().size()-1;var knot=leg.knots().get(end);var p=knot.point();
            if(moves.containsKey(p)||mainEnds.contains(p))continue;
            var adjacent=leg.knots().get(start?1:end-1).point();var match=host(source,p,adjacent.sub(p));if(match==null)continue;
            var selected=profiles.get(match.leg());
            var old=StandardSections.divided(4,ordinaryCrossRoad(style,match.leg())?CrossSection.RoadClass.ORDINARY:CrossSection.RoadClass.HIGHWAY,"yellow");
            int side=match.lateral()<0?-1:1;
            double ratio=match.width()/widest(match.leg());
            double newMotor=outerMotor(selected,side)*ratio;
            if(collectors.contains(p))newMotor=Math.max(newMotor+.2,Math.abs(RampMouths.motorPaintEdge(selected,side))*ratio);
            double oldMotor=outerMotor(old,side)*match.width()/old.width();
            double offset=collectors.contains(p)?knot.width()/2-.2:Math.abs(match.lateral())-oldMotor;
            double lateral=side*(newMotor+offset);
            // Collectors own a shared lane along the mainline; their loop nodes
            // keep that ownership. Interior ramp-to-ramp anchors are resolved below.
            if(!collectors.contains(p)&&knot.width()<widest(leg)*.94)
                lateral=side*mainMouthLateral(selected,side,match.width()/widest(match.leg()),Math.abs(lateral),knot.width());
            // A terminal is the physical union of two 5 m ramp mouths separated by 1 m.
            // Scaling it with the upstream lane count detached both mouths from that union.
            if(terminalLeg(style,match.leg().name())&&match.projection().distance(match.leg().knots().get(match.leg().knots().size()-1).point())<.05)
                lateral=side*3;
            double shift=lateral-match.lateral()*scale;
            moves.put(p,new Point3(match.rightX()*shift,0,match.rightZ()*shift));
        }
        // An inner five-way branch often begins on a preceding ramp, within the
        // mainline search radius. Inherit that ramp's displacement instead of
        // independently moving its tip toward the mainline and leaving a spur.
        var anchors=new LinkedHashMap<Point3,RampAnchor>();
        for(var leg:source.legs())if(leg.ramp())for(boolean start:List.of(true,false)){
            int end=start?0:leg.knots().size()-1;var point=leg.knots().get(end).point();
            var adjacent=leg.knots().get(start?1:end-1).point();
            var anchor=rampAnchor(source,leg,point,adjacent.sub(point));
            if(anchor!=null)anchors.put(point,anchor);
        }
        var zero=new Point3(0,0,0);
        for(int pass=0;pass<anchors.size()+1;pass++){
            boolean changed=false;
            for(var entry:anchors.entrySet()){
                var anchor=entry.getValue();var host=anchor.host();var raw=host.knots();
                var a=moves.getOrDefault(raw.get(0).point(),zero);var b=moves.getOrDefault(raw.get(raw.size()-1).point(),zero);
                double blend=Math.min(64,anchor.length()/2);
                var next=host.name().startsWith("连续集散道 ")?a.mix(b,anchor.meter()/anchor.length()):
                    a.mul(fade(anchor.meter(),blend)).add(b.mul(fade(anchor.length()-anchor.meter(),blend)));
                if(host.name().startsWith("连续集散道 ")){
                    var at=measuredKnot(host,anchor.meter());
                    var fitted=collectorPosition(source,profiles,at.point(),raw.get(raw.size()-1).point().sub(raw.get(0).point()),at.width(),scale);
                    if(fitted!=null)next=fitted.sub(scale(at.point(),scale));
                }
                var before=moves.put(entry.getKey(),next);changed|=before==null||before.distance(next)>1e-8;
            }
            if(!changed)break;
        }
        var legs=new ArrayList<Leg>();
        for(var leg:source.legs()){
            var raw=leg.knots();var a=moves.getOrDefault(raw.get(0).point(),zero);var b=moves.getOrDefault(raw.get(raw.size()-1).point(),zero);
            double length=0;for(int i=1;i<raw.size();i++)length+=raw.get(i).point().distance(raw.get(i-1).point());
            // A one-ended weaving strip is really the start or end of one loop.
            // The wide end stays at the fitted loop node. Fit the thin end to
            // the actual shoulder before joining it to the loop below.
            boolean single=style.selectableLoops()&&singleEnded(leg);
            boolean opening=single&&raw.get(0).width()<raw.get(raw.size()-1).width();
            double full=single?widest(leg):0;
            var firstApproach=anchors.containsKey(raw.get(0).point())?null:earlyApproach(source,profiles,style,leg,true);
            var lastApproach=anchors.containsKey(raw.get(raw.size()-1).point())?null:earlyApproach(source,profiles,style,leg,false);
            double walked=0,blendLength=Math.min(64,length/2),widthScale=leg.ramp()?1:profiles.get(leg).width()/widest(leg);var knots=new ArrayList<Knot>();
            for(int i=0;i<raw.size();i++){
                var knot=raw.get(i);if(i>0)walked+=knot.point().distance(raw.get(i-1).point());
                var point=scale(knot.point(),scale);
                double width=knot.width()*widthScale;
                if(leg.ramp()){
                    if(leg.name().startsWith("连续集散道 ")){
                        // A single-ended collector has a smooth width taper. Its centre
                        // must follow that width so the shared motor edge stays fixed;
                        // linearly blending endpoint shifts made the inner seam wander.
                        var axis=raw.get(raw.size()-1).point().sub(raw.get(0).point());
                        if(single){
                            var main=host(source,knot.point(),axis);
                            if(main!=null){
                                int side=main.lateral()<0?-1:1;
                                double tip=hasEmergencyShoulder(profiles.get(main.leg()),side)?3:FAN_TIP;
                                double d=(opening?walked:length-walked)*scale;
                                width=full-(full-tip)*fade(d,Math.min(24,length*scale/2));
                            }
                        }
                        var fitted=collectorPosition(source,profiles,knot.point(),axis,width,scale);
                        point=fitted!=null?fitted:point.add(a.mix(b,walked/length));
                    }
                    else point=point.add(a.mul(fade(walked,blendLength))).add(b.mul(fade(length-walked,blendLength)));
                }
                boolean fromStart=lastApproach==null||firstApproach!=null&&walked<=length/2;
                var approach=fromStart?firstApproach:lastApproach;
                if(approach!=null){
                    double distance=(fromStart?walked:length-walked)*scale;
                    double progress=1-fade(distance,Math.min(18,length*scale/4));
                    if(!approach.emergency())width=approach.tipWidth()+(approach.fullWidth()-approach.tipWidth())*progress;
                    var adjacent=raw.get(i==raw.size()-1?i-1:i+1).point();
                    var main=host(source,knot.point(),adjacent.sub(knot.point()));
                    if(main!=null&&main.leg()==approach.host().leg()){
                        double ratio=main.width()/widest(main.leg());
                        double motor=outerMotor(approach.profile(),approach.side())*ratio;
                        double edge=Math.abs(RampMouths.motorPaintEdge(approach.profile(),approach.side()))*ratio;
                        double minimum=Math.max(motor,edge-.2)+width/2;
                        double lateral=approach.side()*((point.x()-main.projection().x()*scale)*main.rightX()+(point.z()-main.projection().z()*scale)*main.rightZ());
                        double shift=approach.side()*Math.max(0,minimum-lateral);
                        point=point.add(new Point3(main.rightX()*shift,0,main.rightZ()*shift));
                    }
                }
                if(!leg.ramp()&&terminalLeg(style,leg.name())){
                    double blend=(knot.width()-11)/(widest(leg)-11);
                    width=11+(profiles.get(leg).width()-11)*Math.max(0,Math.min(1,blend));
                }
                knots.add(new Knot(point,width));
            }
            roundOpening(knots,firstApproach,true,scale);
            roundOpening(knots,lastApproach,false,scale);
            legs.add(new Leg(leg.name(),leg.ramp(),List.copyOf(knots)));
        }
        double amount=scale;
        var fitted=collectorEndFaces(legs);
        return new Layout(source.directions().stream().map(p->scale(p,amount)).toList(),
            style.selectableLoops()?joinLoopTapers(fitted):fitted);
    }
    private static boolean singleEnded(Leg leg){
        var path=leg.knots();
        return leg.name().startsWith("连续集散道 ")&&Math.abs(path.get(0).width()-path.get(path.size()-1).width())>1e-5;
    }
    /** Only join the taper that ends at the loop's own node, in travel order.
     * The ordinary ramp pipeline now measures the real mouth and owns both
     * outlines, the guide dashes and the guardrail cut. Double-ended collector
     * lanes connecting two loops remain independent. */
    private static List<Leg> joinLoopTapers(List<Leg> legs){
        var before=new HashMap<Point3,Leg>();var after=new HashMap<Point3,Leg>();
        for(var leg:legs)if(singleEnded(leg)){
            var path=leg.knots();var start=path.get(0);var end=path.get(path.size()-1);
            if(start.width()<end.width())before.put(end.point(),leg);
            else after.put(start.point(),leg);
        }
        var joined=new ArrayList<Leg>();var used=Collections.newSetFromMap(new IdentityHashMap<Leg,Boolean>());
        for(var leg:legs){
            if(!leg.name().endsWith(" 环绕")){joined.add(leg);continue;}
            var path=leg.knots();var merged=new ArrayList<Knot>();
            var entry=before.remove(path.get(0).point());
            var exit=after.remove(path.get(path.size()-1).point());
            if(entry!=null){merged.addAll(entry.knots().subList(0,entry.knots().size()-1));used.add(entry);}
            merged.addAll(path);
            if(exit!=null){merged.addAll(exit.knots().subList(1,exit.knots().size()));used.add(exit);}
            joined.add(new Leg(leg.name(),true,List.copyOf(merged)));
        }
        joined.removeIf(used::contains);
        return List.copyOf(joined);
    }
    /** A loop and its collector meet across a full end face, not just one center
     * point. Fitting their centers independently rotated the loop's first chord
     * by about a degree, leaving a real 5--6 cm triangular hole on one side of
     * the common node. Retain the authored node and width and align the adjacent
     * loop sample with the collector's actual terminal chord. No extra pavement
     * or overlap is introduced; both pieces now end on the same cross-section. */
    private static List<Leg> collectorEndFaces(List<Leg> legs){
        var tangents=new HashMap<Point3,Point3>();
        for(var leg:legs)if(leg.name().startsWith("连续集散道 ")){
            var points=leg.knots();
            for(boolean start:new boolean[]{true,false}){
                int end=start?0:points.size()-1,near=start?1:end-1;
                var at=points.get(end).point();var delta=points.get(near).point().sub(at);
                double length=Math.hypot(delta.x(),delta.z());
                if(length>1e-8)tangents.put(at,new Point3(delta.x()/length,0,delta.z()/length));
            }
        }
        if(tangents.isEmpty())return List.copyOf(legs);
        var result=new ArrayList<Leg>(legs.size());
        for(var leg:legs){
            if(!leg.ramp()||leg.name().startsWith("连续集散道 ")){result.add(leg);continue;}
            var points=new ArrayList<>(leg.knots());boolean changed=false;
            for(boolean start:new boolean[]{true,false}){
                int end=start?0:points.size()-1,near=start?1:end-1;
                var at=points.get(end).point();var tangent=tangents.get(at);if(tangent==null)continue;
                var old=points.get(near);var delta=old.point().sub(at);
                double along=delta.x()*tangent.x()+delta.z()*tangent.z();
                if(Math.abs(along)<1e-7)continue;
                var fitted=new Point3(at.x()+tangent.x()*along,old.point().y(),at.z()+tangent.z()*along);
                points.set(near,new Knot(fitted,old.width()));changed=true;
            }
            result.add(changed?new Leg(leg.name(),leg.ramp(),List.copyOf(points)):leg);
        }
        return List.copyOf(result);
    }
    private record RampAnchor(Leg host,double meter,double length,double error){}
    private static RampAnchor rampAnchor(Layout source,Leg own,Point3 at,Point3 tangent){
        RampAnchor best=null;double tangentLength=Math.hypot(tangent.x(),tangent.z());
        for(var leg:source.legs())if(leg.ramp()&&leg!=own){
            double length=0;for(int i=1;i<leg.knots().size();i++)length+=leg.knots().get(i).point().distance(leg.knots().get(i-1).point());
            double walked=0;
            for(int i=1;i<leg.knots().size();i++){
                var a=leg.knots().get(i-1).point();var b=leg.knots().get(i).point();var v=b.sub(a);
                double span=a.distance(b),horizontal=Math.hypot(v.x(),v.z());
                if(horizontal<1e-7){walked+=span;continue;}
                double t=((at.x()-a.x())*v.x()+(at.z()-a.z())*v.z())/(horizontal*horizontal);
                if(t>=-1e-6&&t<=1+1e-6){
                    t=Math.max(0,Math.min(1,t));double meter=walked+t*span;var p=a.mix(b,t);
                    double error=p.distance(at);
                    if(meter>.05&&meter<length-.05&&error<.04&&Math.abs(v.x()*tangent.x()+v.z()*tangent.z())>.9*horizontal*tangentLength
                            &&(best==null||error<best.error()))best=new RampAnchor(leg,meter,length,error);
                }
                walked+=span;
            }
        }
        return best;
    }
    private static boolean terminalLeg(Style style,String name){
        return style.arms==3&&name.equals("主路 2")
            ||style==Style.DOUBLE_TRUMPET&&(name.equals("AB 侧 主路 2")||name.equals("CD 侧 主路 2"))
            ||style==Style.DIRECTIONAL_FIVE&&name.equals("E 支路");
    }
    /** Terminal progress is encoded by the actual surveyed width, including after work cuts. */
    public record TerminalTransition(double fullWidth,double throatWidth,double medianGap){
        public double fraction(RoadRibbon.Station at){
            double difference=fullWidth-throatWidth;
            return Math.abs(difference)<1e-8?0:Math.max(0,Math.min(1,(fullWidth-at.widthScale()*fullWidth)/difference));
        }
        /** Convert a physical lateral position back to the section coordinates used by Station.at. */
        public double sourceOffset(RoadRibbon.Station at,double physicalOffset){
            var widening=at.widening();
            if(widening==null)return physicalOffset/at.widthScale();
            var points=widening.lateral();
            if(points.isEmpty())return physicalOffset/at.widthScale();
            for(int i=1;i<points.size();i++){
                var a=points.get(i-1);var b=points.get(i);
                if(physicalOffset<=b.to()+1e-8){
                    double f=(physicalOffset-a.to())/Math.max(1e-8,b.to()-a.to());
                    return a.from()+(b.from()-a.from())*f;
                }
            }
            return points.get(points.size()-1).from();
        }
    }
    public static TerminalTransition terminalTransition(RoadGraph.Edge edge){
        var piece=edge.interchange();
        // A-mode fitting and manually bent paths carry their own surveyed reference
        // widths. The fixed B-template throat must not rescale those fitted sections.
        return piece!=null&&piece.reference().isEmpty()&&!edge.profile().roadClass().connector()&&terminalLeg(piece.style(),piece.name())
            ?new TerminalTransition(edge.profile().width(),11,1):null;
    }
    private static final Map<CrossSection,List<RoadRibbon.Lateral>> terminalMappings=Collections.synchronizedMap(new WeakHashMap<>());
    /** The inside lane continues into each ramp; surplus outside lanes close before the throat. */
    public static RoadRibbon applyTerminalSection(RoadGraph.Edge edge,RoadRibbon path){
        path=LaneTapers.shape(CycleUnderpass.sample(path,edge.cycleSpans()),edge.profile(),edge.tapers());
        if(edge.tapers().stream().anyMatch(LaneTapers.Span::opening))path=distinctCrossingRows(path,edge.profile());
        var terminal=terminalTransition(edge);if(terminal==null)return path;
        boolean transitioning=false;
        for(var at:path.stations())if(terminal.fraction(at)>1e-8){transitioning=true;break;}
        if(!transitioning)return path;
        var section=edge.profile();
        var target=terminalMappings.computeIfAbsent(section,profile->{
            var map=new TreeMap<Double,Double>();double half=profile.width()/2;
            map.put(-half,-5.5);map.put(0.,0.);map.put(half,5.5);
            var lanes=LaneTapers.lanes(profile);
            for(int side:new int[]{-1,1}){
                var outer=lanes.stream().max(Comparator.comparingDouble(l->side*l.center())).orElseThrow();
                var innerLane=lanes.stream().filter(l->side*l.center()>0).min(Comparator.comparingDouble(l->side*l.center())).orElseThrow();
                double motor=side*outer.center()+outer.width()/2;
                map.put(side*motor,side*5.);
                double retained=side*innerLane.center()+innerLane.width()/2;
                // Keep closed motor bands ordered and nondegenerate at the final sample.
                // Their two-centimetre remainder is outside the continuing lane and carries no paint.
                if(retained<motor-1e-7)map.put(side*retained,side*4.98);
            }
            double x=-half;
            for(var band:profile.bands()){
                if(band.kind()==CrossSection.Kind.BARRIER||band.kind()==CrossSection.Kind.PLANTING||band.kind()==CrossSection.Kind.MEDIAN){
                    if(x<0&&x+band.width()>0){map.put(x,-.5);map.put(x+band.width(),.5);}
                }
                x+=band.width();
            }
            return map.entrySet().stream().map(e->new RoadRibbon.Lateral(e.getKey(),e.getValue())).toList();
        });
        var stations=new ArrayList<RoadRibbon.Station>(path.stations().size());
        for(var at:path.stations()){
            double fraction=terminal.fraction(at);
            var mapping=target.stream().map(v->new RoadRibbon.Lateral(v.from(),v.from()+(v.to()-v.from())*fraction)).toList();
            var widening=new RoadRibbon.Widening(-terminal.fullWidth()/2,terminal.fullWidth()/2,0,0,1,mapping);
            stations.add(new RoadRibbon.Station(at.center(),at.rightX(),at.rightZ(),at.length(),at.widthScale(),widening,at.crossGrade()));
        }
        return new RoadRibbon(stations,path.cycleSpans(),path.curbRamps(),path.branchSideAtStart(),path.branchSideAtEnd(),path.plainPavement(),path.crossingPaintGaps());
    }
    /** Opposite separator openings can measure the same crossing boundary a
     * fraction of a nanometre apart. Keep one measured section there instead
     * of generating a nearly zero-area deck with an undefined surface plane.
     * Only geometrically identical rows are merged; real width changes and
     * every cycle/curb/paint interval remain part of the surveyed ribbon. */
    private static RoadRibbon distinctCrossingRows(RoadRibbon path,CrossSection profile){
        var rows=new ArrayList<RoadRibbon.Station>(path.stations().size());
        for(int i=0;i<path.stations().size();i++){
            var row=path.stations().get(i);
            if(!rows.isEmpty()){
                var previous=rows.get(rows.size()-1);boolean same=row.length()-previous.length()<=1e-7
                        &&row.center().distance(previous.center())<=1e-7;
                double lateral=-profile.width()/2;
                for(var band:profile.bands()){
                    if(!same)break;
                    same=row.at(lateral).distance(previous.at(lateral))<=1e-7;lateral+=band.width();
                }
                if(same&&row.at(lateral).distance(previous.at(lateral))<=1e-7){
                    if(i==path.stations().size()-1)rows.set(rows.size()-1,row);
                    continue;
                }
            }
            rows.add(row);
        }
        return rows.size()==path.stations().size()?path:new RoadRibbon(rows,path.cycleSpans(),path.curbRamps(),
                path.branchSideAtStart(),path.branchSideAtEnd(),path.plainPavement(),path.crossingPaintGaps());
    }
    private static double fade(double distance,double length){
        double t=Math.max(0,Math.min(1,distance/Math.max(1e-7,length)));return 1-t*t*(3-2*t);
    }
    private static final java.util.regex.Pattern MOVEMENT=java.util.regex.Pattern.compile("([A-F])(\\s*→\\s*)([A-F])");
    private static String reverseMovement(String name){
        if(name.contains("汇出"))return name.replace("汇出至","汇入自").replace("汇出","汇入");
        if(name.contains("汇入"))return name.replace("汇入自","汇出至").replace("汇入","汇出");
        if(name.startsWith("连续集散道 ")){
            int arm=Integer.parseInt(name.substring("连续集散道 ".length()));
            return "连续集散道 "+((arm+2)%4);
        }
        return MOVEMENT.matcher(name).replaceFirst("$3$2$1");
    }
    public static Plan trumpetToll(Plan plan,boolean enabled){
        if(!enabled)return plan;
        var link=plan.roads().stream().filter(s->s.edge().interchange().style()==Style.DOUBLE_TRUMPET&&s.edge().interchange().name().equals("双喇叭中央连接段")).toList();
        if(link.isEmpty())throw new IllegalArgumentException("所选立交没有双喇叭连接段");
        var linkProfile=link.get(0).edge().profile();var lanes=LaneTapers.lanes(linkProfile);
        int count=(int)lanes.stream().filter(l->l.flow()==CrossSection.Flow.FORWARD).count();
        var dir=new TollStation.Direction(count,count,Math.max(0,count-1),1);
        boolean left=lanes.get(0).flow()==CrossSection.Flow.FORWARD;
        var config=new TollStation.Config("连络线",true,false,left,linkProfile.roadClass()==CrossSection.RoadClass.HIGHWAY,
            dir,dir,3,linkProfile.roadClass().laneWidth,5,6);
        double length=link.stream().mapToDouble(s->s.ribbon().length()).sum();
        double transition=Math.min(31,(length-28)/2);
        if(transition<15)throw new IllegalArgumentException("连接段长度不足以布置双向收费站");
        var limits=new double[]{0,transition,transition+28,2*transition+28};
        var roads=new ArrayList<RoadGraph.Segment>();double traveled=0;
        for(var original:plan.roads()){
            if(!link.contains(original)){roads.add(original);continue;}
            var road=original;double end=traveled+road.ribbon().length();
            for(int i=0;i<3&&traveled<end-1e-5;i++){
                if(traveled>=limits[i+1]-1e-5)continue;
                double until=Math.min(end,limits[i+1]);
                var parts=until<end-1e-5?RoadJunctions.splitAt(road,(until-traveled)/(end-traveled)):List.of(road);
                var part=parts.get(0);var edge=part.edge();var source=edge.interchange();
                var zone=TollStation.Zone.values()[i];var profile=config.section(zone).withLighting(linkProfile.lighting());
                double span=limits[i+1]-limits[i],from=Math.max(0,(traveled-limits[i])/span),to=Math.min(1,(until-limits[i])/span);
                var path=part.ribbon();var knots=new ArrayList<Knot>();
                // Retain the fitted centerline and match the original pavement at both outer seams.
                var meters=new TreeSet<Double>();for(var st:path.stations())meters.add(st.length());
                for(double at=2;at<path.length();at+=2){
                    if(at-meters.floor(at)>1e-5&&meters.ceiling(at)-at>1e-5)meters.add(at);
                }
                double core=config.section(TollStation.Zone.CORE).width();
                for(var at:meters){
                    var st=path.station(at);double f=from+(to-from)*at/path.length();
                    if(zone==TollStation.Zone.B)f=1-f;
                    double blend=zone==TollStation.Zone.CORE?1:f*f*(3-2*f);
                    double width=st.widthScale()*edge.profile().width();
                    knots.add(new Knot(st.center(),width+(core-width)*blend));
                }
                var piece=new Piece(source.group(),source.style(),source.order(),source.name(),knots,List.of(),source.terminalFlags());
                var start=path.station(0);var finish=path.station(path.length());
                var out=start.center().add(path.station(Math.min(1,path.length())).center().sub(start.center()).mul(path.length()/3));
                var in=finish.center().add(path.station(Math.max(0,path.length()-1)).center().sub(finish.center()).mul(path.length()/3));
                var station=new RoadGraph.Edge(edge.id(),edge.owner(),part.start().id(),part.end().id(),out,in,profile,edge.clearance(),edge.structure())
                    .withAlignment(edge.alignment()).withPaintPhase(edge.paintPhase()).withInterchange(piece).withToll(new TollStation.Piece(config,zone,from,to)).withRampOptions(edge.rampOptions()).withFreeRamp(edge.freeRamp());
                roads.add(new RoadGraph.Segment(part.start(),part.end(),station));
                traveled=until;if(parts.size()>1)road=parts.get(1);
            }
            if(traveled<end-1e-5)roads.add(road);
            traveled=end;
        }
        return InterchangeSigns.decorate(new Plan(List.copyOf(roads),plan.ports()));
    }
    private static void emit(List<RoadGraph.Segment> roads,Map<Point3,RoadGraph.Node> ends,UUID owner,CrossSection section,Piece piece,UUID alignment,double phase){
        var knots=piece.knots();var first=knots.get(0).point();var last=knots.get(knots.size()-1).point();
        var a=ends.computeIfAbsent(first,p->new RoadGraph.Node(UUID.randomUUID(),p,Map.of(),null,TrafficSignals.NONE,true));
        var b=ends.computeIfAbsent(last,p->new RoadGraph.Node(UUID.randomUUID(),p,Map.of(),null,TrafficSignals.NONE,true));
        if(a.equals(b))throw new IllegalArgumentException("立交路径退化");
        var out=first.mix(knots.get(1).point(),1./3);var in=last.mix(knots.get(knots.size()-2).point(),1./3);
        var edge=new RoadGraph.Edge(UUID.randomUUID(),owner,a.id(),b.id(),out,in,section,5,RoadGraph.Structure.AUTO)
            .withAlignment(alignment).withPaintPhase(phase).withInterchange(piece);
        roads.add(new RoadGraph.Segment(a,b,edge));
    }
    public static boolean same(RoadGraph.Edge a,RoadGraph.Edge b){return a.interchange()!=null&&b.interchange()!=null&&a.interchange().group().equals(b.interchange().group());}
    public static int weavingSide(CrossSection section){
        return switch(section.id()){case "r1_weave_left_edge"->-1;case "r1_weave_right_edge"->1;default->0;};
    }
    /** A collector supplies its shared traffic lane across the mainline shoulder.
     * This includes a single loop's entry or exit taper; other coplanar pieces retain their order. */
    public static boolean suppliesPavement(RoadGraph.Edge a,RoadGraph.Edge b){
        boolean first=weavingSide(a.profile())!=0,second=weavingSide(b.profile())!=0;
        if(first&&!b.profile().roadClass().connector())return true;
        if(second&&!a.profile().roadClass().connector())return false;
        return a.interchange().order()<b.interchange().order();
    }
    private InterchangeLayout(){}
}
