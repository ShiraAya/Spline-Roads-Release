package com.sora.splineroads.graph;

import com.sora.splineroads.editor.InterchangeOptions;
import java.util.*;
import net.minecraft.nbt.CompoundTag;

public final class InterchangeOptionsVerification {
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    private static void rejected(Runnable action){
        try{action.run();}catch(IllegalArgumentException expected){return;}
        throw new AssertionError("invalid interchange options were accepted");
    }
    public static int run(){
        int checks=0;
        for(var preset:StandardSections.ALL){
            var p=preset.section();
            // The ordinary one-way catalogue is authored in forward traffic order.
            // Its three roadside variants all use one traffic-right lamp row.
            var expected=!preset.group().equals("普通")?StreetLights.Side.OFF
                :p.id().matches("o[1-4]_one(?:_curb(?:_shoulder)?)?")?StreetLights.Side.RIGHT:StreetLights.Side.BOTH;
            check(p.lighting().side()==expected,"preset light default "+p.id());
        }
        checks++;
        check(InterchangeOptions.read(new CompoundTag()).equals(InterchangeLayout.Options.DEFAULT),"old request default");checks++;
        for(var roadClass:List.of(CrossSection.RoadClass.ORDINARY,CrossSection.RoadClass.HIGHWAY))
            for(int lanes:List.of(2,4,6,8))for(var divider:InterchangeLayout.Divider.values())for(boolean lights:List.of(false,true)){
                var options=new InterchangeLayout.Options(lanes,roadClass,divider,lights);var wire=new CompoundTag();InterchangeOptions.write(wire,options);
                check(InterchangeOptions.read(wire).equals(options),"options protocol round trip");
                var section=options.profile(false);checkSection(section,options,false);checks++;
            }
        for(int invalid:List.of(-1,0,1,3,5,7,9,100))rejected(()->new InterchangeLayout.Options(invalid,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.GREEN,false));
        rejected(()->new InterchangeLayout.Options(4,CrossSection.RoadClass.RAMP,InterchangeLayout.Divider.GREEN,false));
        for(String field:List.of("Lanes","RoadClass","Divider","Lights")){
            var wire=new CompoundTag();InterchangeOptions.write(wire,InterchangeLayout.Options.DEFAULT);wire.getCompound(InterchangeOptions.KEY).remove(field);
            rejected(()->InterchangeOptions.read(wire));
        }
        for(String field:List.of("RoadClass","Divider")){
            var wire=new CompoundTag();InterchangeOptions.write(wire,InterchangeLayout.Options.DEFAULT);wire.getCompound(InterchangeOptions.KEY).putString(field,"unknown");
            rejected(()->InterchangeOptions.read(wire));
        }
        var malformed=new CompoundTag();malformed.putString(InterchangeOptions.KEY,"highway");rejected(()->InterchangeOptions.read(malformed));
        var wrongBoolean=new CompoundTag();InterchangeOptions.write(wrongBoolean,InterchangeLayout.Options.DEFAULT);wrongBoolean.getCompound(InterchangeOptions.KEY).putByte("Lights",(byte)2);rejected(()->InterchangeOptions.read(wrongBoolean));checks++;

        // Every authored style is exercised at both extremes, with each real divider and road class.
        var cases=List.of(
            new InterchangeLayout.Options(2,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.YELLOW,true),
            new InterchangeLayout.Options(4,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.BARRIER,false),
            new InterchangeLayout.Options(8,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.GREEN,true),
            new InterchangeLayout.Options(2,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.YELLOW,false),
            new InterchangeLayout.Options(6,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.BARRIER,true),
            new InterchangeLayout.Options(8,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.GREEN,false));
        for(var style:InterchangeLayout.Style.values())for(var options:cases){
            var plan=InterchangeLayout.place(style,new UUID(0,19),new Point3(31,64,-49),.31,false,style.defaultLoops(),false,options);
            checkPlan(plan,style,options);checks++;
        }
        // Collectors must meet the actual traffic edge, including wide shoulders and physical medians.
        for(var style:List.of(InterchangeLayout.Style.CLOVERLEAF,InterchangeLayout.Style.HYBRID,InterchangeLayout.Style.CLOVER_INDIRECT))
            for(var options:cases)for(boolean mirror:List.of(false,true))for(boolean left:List.of(false,true)){
                var plan=InterchangeLayout.place(style,new UUID(0,20),new Point3(0,64,0),.31,mirror,style.defaultLoops(),left,options);
                checkCollectors(plan);checks++;
            }
        terminalPropagation();checks++;
        checks+=independentRoads();
        checks+=nearBudgetWorkCut();
        return checks;
    }
    private static InterchangeLayout.MainRoadOptions independent(InterchangeLayout.Style style,boolean swap){
        var choices=List.of(
            new InterchangeLayout.Options(2,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.YELLOW,true),
            new InterchangeLayout.Options(8,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.GREEN,false),
            new InterchangeLayout.Options(6,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.BARRIER,false));
        var options=InterchangeLayout.MainRoadOptions.defaults(style);int index=0;
        for(var road:InterchangeLayout.mainRoads(style)){
            options=options.with(road.id(),choices.get((swap&&index<2?1-index:index)%choices.size()));index++;
        }
        return DiamondLayout.normalize(style,options);
    }
    private static int independentRoads(){
        int checks=0;
        for(var style:InterchangeLayout.Style.values()){
            var corridors=InterchangeLayout.mainRoads(style);
            int expected=style==InterchangeLayout.Style.DIAMOND?4:style==InterchangeLayout.Style.SPUI||style==InterchangeLayout.Style.DIRECTIONAL_FIVE||style==InterchangeLayout.Style.DIRECTIONAL_SIX||style==InterchangeLayout.Style.DOUBLE_TRUMPET?3:2;
            check(corridors.size()==expected,"wrong number of actual main corridors: "+style);
            var ports=corridors.stream().flatMap(r->r.ports().stream()).sorted().toList();
            int portCount=style==InterchangeLayout.Style.DIAMOND?8:style==InterchangeLayout.Style.SPUI?6:style.arms;
            check(ports.equals(java.util.stream.IntStream.rangeClosed(1,portCount).boxed().toList()),"corridor labels omitted or invented a port: "+style);
            if(style.arms==3)check(corridors.get(1).ports().size()==1,"three-way branch incorrectly advertises a nonexistent fourth arm");
            var old=new CompoundTag();var legacy=new InterchangeLayout.Options(6,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.BARRIER,true);
            InterchangeOptions.write(old,legacy);
            check(InterchangeOptions.readRoads(old,style).equals(InterchangeLayout.MainRoadOptions.uniform(style,legacy)),"legacy profile no longer expands to every actual main road");
            var baseline=InterchangeLayout.place(style,new UUID(0,51),new Point3(0,64,0),.19,false);
            var baselineMouths=mainMouths(baseline);
            for(boolean swap:List.of(false,true)){
                var options=independent(style,swap);var wire=new CompoundTag();InterchangeOptions.writeRoads(wire,style,options);
                check(InterchangeOptions.readRoads(wire,style).equals(options),"independent roads protocol round trip: "+style);
                var plan=InterchangeLayout.place(style,new UUID(0,52),new Point3(0,64,0),.19,false,style.defaultLoops(),false,options);
                checkPlan(plan,style,options);checkCollectors(plan);
                for(var corridor:corridors)for(int port:corridor.ports()){
                    var node=plan.ports().get(port-1);
                    check(plan.roads().stream().anyMatch(r->!r.edge().profile().roadClass().connector()
                        &&corridor.id().equals(InterchangeLayout.mainRoadId(style,r.edge().interchange().name()))
                        &&(r.start().id().equals(node.id())||r.end().id().equals(node.id()))),"UI main road label does not identify its actual port");
                }
                var actual=mainMouths(plan);
                check(actual.entrySet().containsAll(baselineMouths.entrySet()),"independent profiles detached a ramp from its own main road: "+style+" expected="+baselineMouths+", actual="+actual);
                checks++;
            }
            var options=independent(style,false);var bad=new CompoundTag();InterchangeOptions.writeRoads(bad,style,options);
            var rows=bad.getList(InterchangeOptions.ROADS_KEY,net.minecraft.nbt.Tag.TAG_COMPOUND);
            rows.getCompound(0).putString("Id","missing_main");rejected(()->InterchangeOptions.readRoads(bad,style));
            var duplicate=new CompoundTag();InterchangeOptions.writeRoads(duplicate,style,options);
            var duplicates=duplicate.getList(InterchangeOptions.ROADS_KEY,net.minecraft.nbt.Tag.TAG_COMPOUND);
            duplicates.getCompound(1).putString("Id",duplicates.getCompound(0).getString("Id"));rejected(()->InterchangeOptions.readRoads(duplicate,style));
            var missing=new CompoundTag();InterchangeOptions.writeRoads(missing,style,options);
            missing.getList(InterchangeOptions.ROADS_KEY,net.minecraft.nbt.Tag.TAG_COMPOUND).remove(0);rejected(()->InterchangeOptions.readRoads(missing,style));
            checks++;
        }
        for(var style:List.of(InterchangeLayout.Style.CLOVERLEAF,InterchangeLayout.Style.HYBRID,InterchangeLayout.Style.CLOVER_INDIRECT))
            for(int mask:style.selectableLoops()?List.of(3,5,6,9,10,12):List.of(style.defaultLoops()))
                for(boolean mirror:List.of(false,true))for(boolean left:List.of(false,true)){
                    var plan=InterchangeLayout.place(style,new UUID(0,53),new Point3(0,64,0),-.37,mirror,mask,left,independent(style,false));
                    checkPlan(plan,style,independent(style,false));checkCollectors(plan);checks++;
                }
        for(int lanes:List.of(2,4,6,8)){
            var style=InterchangeLayout.Style.DOUBLE_TRUMPET;
            var connection=new InterchangeLayout.Options(lanes,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.GREEN,true);
            var options=independent(style,false).with("link",connection);
            var plan=InterchangeLayout.place(style,new UUID(0,54),new Point3(0,64,0),0,false,style.defaultLoops(),false,options);
            var tolled=InterchangeLayout.trumpetToll(plan,true);boolean found=false;
            for(var road:tolled.roads()){
                var edge=road.edge();if(edge.toll()==null)continue;found=true;
                check(edge.profile().roadClass()==connection.roadClass()&&LaneTapers.lanes(edge.profile()).size()==lanes,
                    "double-trumpet toll overwrote its connection's own lane count or road class");
                check(edge.profile().lighting().side()==StreetLights.Side.BOTH,"double-trumpet toll overwrote its connection lighting");
                check(edge.toll().config().forward().a()==lanes/2&&edge.toll().config().backward().b()==lanes/2,"toll interface disagrees with its main corridor");
            }
            check(found,"double-trumpet connection did not produce toll pieces");checks++;
        }
        return checks;
    }
    private static Map<String,String> mainMouths(InterchangeLayout.Plan plan){
        var result=new TreeMap<String,String>();
        for(var mouth:RampMouths.layout(plan.roads()).mouths())if(!mouth.host().profile().roadClass().connector()){
            var ramp=mouth.ramp().pieces().get(0).edge().interchange();var host=mouth.host().pieces().get(0).edge().interchange();
            result.put(ramp.order()+":"+mouth.start(),InterchangeLayout.mainRoadId(host.style(),host.name()));
        }
        return result;
    }
    private static void checkSection(CrossSection section,InterchangeLayout.Options options,boolean ordinary){
        var type=ordinary?CrossSection.RoadClass.ORDINARY:options.roadClass();
        var lanes=section.bands().stream().filter(b->b.kind()==CrossSection.Kind.MOTOR).toList();
        check(section.roadClass()==type&&lanes.size()==options.lanes(),"mainline road class or lane count");
        check(lanes.stream().allMatch(b->b.width()==type.laneWidth),"traffic lanes were squeezed to the old template width");
        check(lanes.stream().filter(b->b.direction()==CrossSection.Flow.FORWARD).count()==options.lanes()/2
                &&lanes.stream().filter(b->b.direction()==CrossSection.Flow.REVERSE).count()==options.lanes()/2,"unbalanced two-way lanes");
        check(section.lighting().side()==(options.lights()?StreetLights.Side.BOTH:StreetLights.Side.OFF),"explicit light selection was lost");
        check(section.bands().stream().anyMatch(b->b.kind()==CrossSection.Kind.PLANTING)==(options.divider()==InterchangeLayout.Divider.GREEN),"green divider mismatch");
        check(section.bands().stream().anyMatch(b->b.kind()==CrossSection.Kind.BARRIER)==(options.divider()==InterchangeLayout.Divider.BARRIER),"barrier divider mismatch");
    }
    private static Map<Integer,List<RoadGraph.Segment>> routes(InterchangeLayout.Plan plan){
        var result=new LinkedHashMap<Integer,List<RoadGraph.Segment>>();
        for(var road:plan.roads())result.computeIfAbsent(road.edge().interchange().order(),key->new ArrayList<>()).add(road);
        return result;
    }
    private static void checkPlan(InterchangeLayout.Plan plan,InterchangeLayout.Style style,InterchangeLayout.Options options){
        checkPlan(plan,style,InterchangeLayout.MainRoadOptions.uniform(style,options));
    }
    private static void checkPlan(InterchangeLayout.Plan plan,InterchangeLayout.Style style,InterchangeLayout.MainRoadOptions options){
        options=DiamondLayout.normalize(style,options);
        check(plan.ports().size()==(style==InterchangeLayout.Style.DIAMOND?8:style==InterchangeLayout.Style.SPUI?6:style.arms),"template port count "+style);
        for(var pieces:routes(plan).values()){
            var first=pieces.get(0);boolean ramp=first.edge().profile().roadClass().connector();
            if(!ramp)checkSection(first.edge().profile(),options.get(InterchangeLayout.mainRoadId(style,first.edge().interchange().name())),false);
            double phase=0,maximumWidth=0,minimumWidth=Double.POSITIVE_INFINITY;
            for(int i=0;i<pieces.size();i++){
                var piece=pieces.get(i);var path=piece.ribbon();
                check(piece.edge().interchange().terminalFlags()==((i==0?1:0)|(i==pieces.size()-1?2:0)),"80m work seam was marked as a real route terminal");
                check(piece.edge().alignment().equals(first.edge().alignment()),"80m cut changed alignment");
                check(Math.abs(piece.edge().paintPhase()-phase)<1e-6,"work cut reset paint phase: "+style+" / "+first.edge().interchange().name()
                    +" piece="+i+", expected="+phase+", actual="+piece.edge().paintPhase());
                if(i>0)check(pieces.get(i-1).end().id().equals(piece.start().id()),"split pieces do not share a node");
                phase+=path.length();
                for(var s:path.stations()){
                    check(Double.isFinite(s.widthScale())&&s.widthScale()>0,"invalid template width");
                    maximumWidth=Math.max(maximumWidth,s.widthScale()*piece.edge().profile().width());
                    minimumWidth=Math.min(minimumWidth,s.widthScale()*piece.edge().profile().width());
                }
            }
            if(ramp)check(maximumWidth<=5.000001,"mainline option widened a single-lane ramp");
            else if(InterchangeLayout.terminalTransition(first.edge())!=null){
                double full=first.edge().profile().width();var last=pieces.get(pieces.size()-1);var end=last.ribbon();
                double a=first.ribbon().station(0).widthScale()*full,b=end.station(end.length()).widthScale()*full;
                check(Math.abs(a-full)<1e-6&&Math.abs(b-11)<1e-6||Math.abs(b-full)<1e-6&&Math.abs(a-11)<1e-6,
                    "terminal does not join the selected full section to the two 5 m ramps and 1 m median: "+style);
                check(Math.abs(maximumWidth-Math.max(full,11))<1e-6&&Math.abs(minimumWidth-Math.min(full,11))<1e-6,
                    "terminal transition overshoots its two actual endpoint widths: "+style);
            }else check(Math.abs(maximumWidth-first.edge().profile().width())<1e-6,
                "full mainline does not match selected section: "+style+" / "+first.edge().interchange().name());
        }
    }
    /** This combination places an authored right-turn knot 14.7 micrometers
     * beyond the work budget. A negative cut fraction used to create a reverse
     * seam, even though all route endpoints and nominal work lengths looked valid. */
    private static int nearBudgetWorkCut(){
        var style=InterchangeLayout.Style.CLOVER_INDIRECT;
        var plan=InterchangeLayout.place(style,new UUID(0,55),new Point3(0,64,0),.19,false,style.defaultLoops(),false,independent(style,false));
        var pieces=plan.roads().stream().filter(p->p.edge().interchange().name().equals("B→C 右转")).toList();
        check(pieces.size()>9,"near-budget right-turn fixture lost its ninth work piece");
        int checks=1;
        for(int i=1;i<pieces.size();i++){
            var before=pieces.get(i-1);var after=pieces.get(i);
            check(Math.abs(after.edge().paintPhase()-before.edge().paintPhase()-before.ribbon().length())<1e-6,
                "near-budget cut did not advance by the actual preceding ribbon length");
            var a=before.edge().interchange().knots();var b=after.edge().interchange().knots();
            var incoming=a.get(a.size()-1).point().sub(a.get(a.size()-2).point());
            var outgoing=b.get(1).point().sub(b.get(0).point());
            check(incoming.x()*outgoing.x()+incoming.z()*outgoing.z()>0,
                "near-budget cut reversed the centerline and its lateral edge normal");
            checks+=2;
        }
        return checks;
    }
    private static void terminalPropagation(){
        var plan=InterchangeLayout.place(InterchangeLayout.Style.DOUBLE_TRUMPET,new UUID(0,31),new Point3(0,64,0),0,false);
        var original=plan.roads().get(0);var piece=original.edge().interchange();
        for(int flags:new int[]{-1,0,1,2,3}){
            var source=new RoadGraph.Segment(original.start(),original.end(),original.edge().withInterchange(piece.withTerminalFlags(flags)));
            double length=source.ribbon().length();
            var split=RoadJunctions.splitAtMeters(source,length*.3,length*.7);
            check(split.size()==3,"interchange split did not retain three work fragments");
            for(int i=0;i<split.size();i++){
                int expected=flags<0?-1:((i==0?flags&1:0)|(i==split.size()-1?flags&2:0));
                var part=split.get(i);var meta=part.edge().interchange();
                check(meta.terminalFlags()==expected,"interchange cut invented a terminal on an internal fragment");
                check(meta.copy(new UUID(0,32)).terminalFlags()==expected,"copy lost real endpoint metadata");
                check(meta.bend(part,part.edge().out().add(new Point3(.2,0,0)),part.edge().in()).terminalFlags()==expected,"handle edit lost real endpoint metadata");
            }
            var middle=RoadJunctions.splitAt(split.get(1),.5);
            check(middle.stream().allMatch(s->s.edge().interchange().terminalFlags()==(flags<0?-1:0)),"repeated cut promoted an internal seam to a ramp mouth");
        }
        var tolled=InterchangeLayout.trumpetToll(plan,true);
        for(var route:routes(tolled).values())for(int i=0;i<route.size();i++)
            check(route.get(i).edge().interchange().terminalFlags()==((i==0?1:0)|(i==route.size()-1?2:0)),"toll conversion lost the original route endpoints");
    }
    private static double outerMotor(CrossSection section,int side){
        double lateral=-section.width()/2,result=0;
        for(var band:section.bands()){
            if(band.kind()==CrossSection.Kind.MOTOR)result=Math.max(result,side<0?-lateral:lateral+band.width());
            lateral+=band.width();
        }
        return result;
    }
    private static void checkCollectors(InterchangeLayout.Plan plan){
        int tested=0;
        var routes=routes(plan);
        for(var route:routes.values()){
            var road=route.get(0);int inner=InterchangeLayout.weavingSide(road.edge().profile());if(inner==0)continue;
            var start=road.start();var finish=route.get(route.size()-1).end();
            var loops=routes.values().stream().filter(p->p.get(0).edge().interchange().name().endsWith(" 环绕")).toList();
            boolean incoming=loops.stream().anyMatch(p->p.get(p.size()-1).end().id().equals(start.id()));
            boolean outgoing=loops.stream().anyMatch(p->p.get(0).start().id().equals(finish.id()));
            check(incoming||outgoing,"lane options detached a collector from its served loop");
            for(var piece:route){
                var path=piece.ribbon();var meters=new TreeSet<Double>();
                for(var row:path.stations())meters.add(row.length());meters.add(path.length()/2);
                for(double meter:meters){
                var tip=path.station(meter);double best=Double.POSITIVE_INFINITY,error=Double.POSITIVE_INFINITY;
                for(var main:plan.roads())if(!main.edge().profile().roadClass().connector()){
                    var ss=main.ribbon().stations();
                    for(int i=1;i<ss.size();i++){
                        var a=ss.get(i-1);var b=ss.get(i);var v=b.center().sub(a.center());var d=tip.center().sub(a.center());
                        double length=v.x()*v.x()+v.z()*v.z();if(length<1e-8)continue;
                        double t=(d.x()*v.x()+d.z()*v.z())/length;if(t<-.000001||t>1.000001)continue;t=Math.max(0,Math.min(1,t));
                        var at=a.center().mix(b.center(),t);if(Math.abs(at.y()-tip.center().y())>.05)continue;
                        if(Math.abs(a.rightX()*tip.rightX()+a.rightZ()*tip.rightZ())<.99)continue;
                        double lateral=(tip.center().x()-at.x())*a.rightX()+(tip.center().z()-at.z())*a.rightZ();
                        if(Math.abs(lateral)>=best)continue;best=Math.abs(lateral);
                        double scale=a.widthScale()+(b.widthScale()-a.widthScale())*t;
                        double inside=Math.abs(lateral)-piece.edge().profile().width()*tip.widthScale()/2;
                        int side=lateral<0?-1:1;
                        error=inside-Math.abs(RampMouths.motorPaintEdge(main.edge().profile(),side))*scale;
                        check(inside<main.edge().profile().width()*scale/2-1e-5,"collector pavement no longer overlaps the host's real paved verge");
                    }
                }
                check(Math.abs(error+.2)<.015,"collector divider separated from the mainline painted edge: "+error);
                tested++;
                }
            }
        }
        // All clover layouts retain a shared transfer lane, including single-ended ones.
        if(plan.roads().get(0).edge().interchange().style()==InterchangeLayout.Style.CLOVERLEAF)check(tested>0,"no collector was exercised");
    }
    public static void main(String[] args){System.out.println("Interchange options checks: "+run());}
    private InterchangeOptionsVerification(){}
}
