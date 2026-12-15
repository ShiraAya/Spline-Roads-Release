package com.sora.splineroads.graph;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** One graph per dimension. Mutations run on its owning server thread. */
public final class RoadGraph {
    public record TurnKey(UUID from,String lane,UUID to,String target){
        public TurnKey{Objects.requireNonNull(from);Objects.requireNonNull(to);if(lane==null||lane.isBlank()||target==null||target.isBlank())throw new IllegalArgumentException("车道标识不能为空");}
    }
    public record LaneSocket(UUID hostNode,String lane,UUID firstPort,UUID secondPort,int side,UUID fixedNode,boolean slowCrossing) {
        public LaneSocket(UUID hostNode,String lane,UUID firstPort,UUID secondPort,int side,UUID fixed){this(hostNode,lane,firstPort,secondPort,side,fixed,false);}
        public LaneSocket(UUID host,String lane,UUID first,UUID second,int side){this(host,lane,first,second,side,null);}
        public LaneSocket fixedAt(UUID node){return new LaneSocket(hostNode,lane,firstPort,secondPort,side,node,slowCrossing);}
        public LaneSocket { Objects.requireNonNull(hostNode);Objects.requireNonNull(firstPort);Objects.requireNonNull(secondPort);if(lane==null||lane.isBlank())throw new IllegalArgumentException("缺少接入车道"); }
        public boolean matches(UUID port){return port.equals(firstPort)||port.equals(secondPort);}
    }
    public record Node(UUID id, Point3 position,Map<TurnKey,Boolean> rules,LaneSocket socket,TrafficSignals signals,boolean curveCut,boolean oneSide,UUID mainPort,Map<JunctionFurniture.Key,JunctionFurniture.Edit> furniture) {
        public Node(UUID id,Point3 position,Map<TurnKey,Boolean> rules,LaneSocket socket,TrafficSignals signals,boolean curveCut,boolean oneSide,UUID mainPort){
            this(id,position,rules,socket,signals,curveCut,oneSide,mainPort,Map.of());
        }
        public Node withFurniture(JunctionFurniture.Key key,JunctionFurniture.Edit edit){
            var values=new HashMap<>(furniture);
            if(edit.equals(JunctionFurniture.Edit.DEFAULT))values.remove(key);else values.put(key,edit);
            return new Node(id,position,rules,socket,signals,curveCut,oneSide,mainPort,values);
        }
        public Node(UUID id,Point3 position,Map<TurnKey,Boolean> rules,LaneSocket socket,TrafficSignals signals,boolean curveCut,boolean oneSide){
            this(id,position,rules,socket,signals,curveCut,oneSide,null);
        }
        public Node(UUID id,Point3 position,Map<TurnKey,Boolean> rules,LaneSocket socket,TrafficSignals signals,boolean curveCut){
            this(id,position,rules,socket,signals,curveCut,false);
        }
        public Node(UUID id,Point3 pos,Map<TurnKey,Boolean> rules,LaneSocket socket,TrafficSignals signals){this(id,pos,rules,socket,signals,false);}
        public Node(UUID id,Point3 position,Map<TurnKey,Boolean> rules,LaneSocket socket){this(id,position,rules,socket,TrafficSignals.NONE);}
        public Node moved(Point3 value){return new Node(id,value,rules,socket,signals,curveCut,oneSide,mainPort,furniture);}
        public Node(UUID id,Point3 position){this(id,position,Map.of());}
        public Node(UUID id,Point3 position,Map<TurnKey,Boolean> rules){this(id,position,rules,null);}
        public Node { Objects.requireNonNull(id); Objects.requireNonNull(position);rules=Map.copyOf(rules);Objects.requireNonNull(signals);
            furniture=Map.copyOf(furniture);if(furniture.size()>192)throw new IllegalArgumentException("路口设施记录过多");
            if(rules.size()>128)throw new IllegalArgumentException("路口转向规则超出单节点预算");
        }
    }
    public enum Structure {
        AUTO("自动"), GROUND("地面"), ELEVATED("高架"), EXCAVATION("地形明暗挖"), OPEN_CUT("明挖"), TUNNEL("隧道"), ARCH_TUNNEL("拱顶隧道"), ROUND_TUNNEL("圆形隧道");
        public final String label;
        Structure(String label){this.label=label;}
        public boolean excavated(){return this==EXCAVATION||this==OPEN_CUT||tunnel();}
        public boolean tunnel(){return this==TUNNEL||this==ARCH_TUNNEL||this==ROUND_TUNNEL;}
    }
    public record Track(List<String> sources,List<Point3> points){
        public Track{sources=List.copyOf(sources);points=List.copyOf(points);if(sources.isEmpty()||points.size()<2)throw new IllegalArgumentException("轨道记录缺少来源或采样");}
    }
    public record RailPath(List<String> sources,List<Point3> points,List<Track> tracks,RailFittings fittings){
        public RailPath(List<String> sources,List<Point3> points){
            this(sources,points,sources.isEmpty()?List.of():List.of(new Track(sources,points)),RailFittings.DEFAULT);
        }
        public static final RailPath NONE=new RailPath(List.of(),List.of());
        public RailPath {
            sources=List.copyOf(sources);points=List.copyOf(points);tracks=List.copyOf(tracks);Objects.requireNonNull(fittings);
            if(tracks.size()>8||sources.isEmpty()!=tracks.isEmpty())throw new IllegalArgumentException("铁路路基需选 1–8 股轨道");
            if(sources.isEmpty()!=points.isEmpty() || (!sources.isEmpty() && points.size()<2))
                throw new IllegalArgumentException("轨道来源与采样数据不一致");
        }
    }
    public record Edge(UUID id, UUID owner, UUID start, UUID end, Point3 out, Point3 in, CrossSection profile, double clearance, Structure structure,RailPath rail,
                       BoundaryMesh.Policy leftBoundary,BoundaryMesh.Policy rightBoundary,boolean terrainWork,UUID startPort,UUID endPort,double paintPhase,List<Gantries.Gantry> gantries,BridgePiers.Layout supports,RoadCut.Layout excavation,List<LaneTapers.Span> tapers,UUID alignment,TollStation.Piece toll,List<StreetLights.Site> streetLights,List<RailCrossings.Window> crossings,List<CycleUnderpass.Span> cycleSpans,InterchangeLayout.Piece interchange,RoadForm form,RampOptions rampOptions,FreeRampDraft freeRamp) {
    public Edge(UUID id, UUID owner, UUID start, UUID end, Point3 out, Point3 in, CrossSection profile, double clearance, Structure structure,RailPath rail,
                       BoundaryMesh.Policy leftBoundary,BoundaryMesh.Policy rightBoundary,boolean terrainWork,UUID startPort,UUID endPort,double paintPhase,List<Gantries.Gantry> gantries,BridgePiers.Layout supports,RoadCut.Layout excavation,List<LaneTapers.Span> tapers,UUID alignment,TollStation.Piece toll,List<StreetLights.Site> streetLights,List<RailCrossings.Window> crossings,List<CycleUnderpass.Span> cycleSpans,InterchangeLayout.Piece interchange,RoadForm form,RampOptions rampOptions) {
            this(id,owner,start,end,out,in,profile,clearance,structure,rail,leftBoundary,rightBoundary,terrainWork,startPort,endPort,paintPhase,gantries,supports,excavation,tapers,alignment,toll,streetLights,crossings,cycleSpans,interchange,form,rampOptions,null);
        }
        public Edge(UUID id, UUID owner, UUID start, UUID end, Point3 out, Point3 in, CrossSection profile, double clearance, Structure structure,RailPath rail,
                       BoundaryMesh.Policy leftBoundary,BoundaryMesh.Policy rightBoundary,boolean terrainWork,UUID startPort,UUID endPort,double paintPhase,List<Gantries.Gantry> gantries,BridgePiers.Layout supports,RoadCut.Layout excavation,List<LaneTapers.Span> tapers,UUID alignment,TollStation.Piece toll,List<StreetLights.Site> streetLights,List<RailCrossings.Window> crossings,List<CycleUnderpass.Span> cycleSpans,InterchangeLayout.Piece interchange,RoadForm form){
            this(id,owner,start,end,out,in,profile,clearance,structure,rail,leftBoundary,rightBoundary,terrainWork,startPort,endPort,paintPhase,gantries,supports,excavation,tapers,alignment,toll,streetLights,crossings,cycleSpans,interchange,form,null);
        }

        public Edge(UUID id, UUID owner, UUID start, UUID end, Point3 out, Point3 in, CrossSection profile, double clearance, Structure structure,RailPath rail,
                       BoundaryMesh.Policy leftBoundary,BoundaryMesh.Policy rightBoundary,boolean terrainWork,UUID startPort,UUID endPort,double paintPhase,List<Gantries.Gantry> gantries,BridgePiers.Layout supports,RoadCut.Layout excavation,List<LaneTapers.Span> tapers,UUID alignment,TollStation.Piece toll,List<StreetLights.Site> streetLights,List<RailCrossings.Window> crossings,List<CycleUnderpass.Span> cycleSpans,InterchangeLayout.Piece interchange){this(id,owner,start,end,out,in,profile,clearance,structure,rail,leftBoundary,rightBoundary,terrainWork,startPort,endPort,paintPhase,gantries,supports,excavation,tapers,alignment,toll,streetLights,crossings,cycleSpans,interchange,null);}
        public Edge withFreeRamp(FreeRampDraft value){return Objects.equals(freeRamp,value)?this:new Edge(id,owner,start,end,out,in,profile,clearance,structure,rail,leftBoundary,rightBoundary,terrainWork,startPort,endPort,paintPhase,gantries,supports,excavation,tapers,alignment,toll,streetLights,crossings,cycleSpans,interchange,form,rampOptions,value);}
        public Edge withRampOptions(RampOptions value){return Objects.equals(rampOptions,value)?this:new Edge(id,owner,start,end,out,in,profile,clearance,structure,rail,leftBoundary,rightBoundary,terrainWork,startPort,endPort,paintPhase,gantries,supports,excavation,tapers,alignment,toll,streetLights,crossings,cycleSpans,interchange,form,value,freeRamp);}
        /** A grade-separated lane connection can retain its ordinary authored
         * section. Its saved direct-mouth options carry that role across work
         * cuts, reloads and undo without changing the road's palette/class. */
        public boolean laneConnector(){return profile.roadClass().connector()||ordinaryGradeConnection();}
        public boolean ordinaryGradeConnection(){return profile.roadClass()==CrossSection.RoadClass.ORDINARY&&rampOptions!=null;}
        public Edge withForm(RoadForm value){return Objects.equals(form,value)?this:new Edge(id,owner,start,end,out,in,profile,clearance,structure,rail,leftBoundary,rightBoundary,terrainWork,startPort,endPort,paintPhase,gantries,supports,excavation,tapers,alignment,toll,streetLights,crossings,cycleSpans,interchange,value,rampOptions,freeRamp);}
        public Edge withProfile(CrossSection value){return profile.equals(value)?this:new Edge(id,owner,start,end,out,in,value,clearance,structure,rail,leftBoundary,rightBoundary,terrainWork,startPort,endPort,paintPhase,gantries,supports,excavation,tapers,alignment,toll,streetLights,crossings,cycleSpans,interchange,form,rampOptions,freeRamp);}
        public Edge withStructure(Structure value){return structure==value?this:new Edge(id,owner,start,end,out,in,profile,clearance,value,rail,leftBoundary,rightBoundary,terrainWork,startPort,endPort,paintPhase,gantries,supports,excavation,tapers,alignment,toll,streetLights,crossings,cycleSpans,interchange,form,rampOptions,freeRamp);}
        public Edge(UUID id,UUID owner,UUID start,UUID end,Point3 out,Point3 in,CrossSection profile,double clearance,Structure structure,RailPath rail,BoundaryMesh.Policy left,BoundaryMesh.Policy right,boolean terrain,UUID startPort,UUID endPort,double phase,List<Gantries.Gantry> gantries,BridgePiers.Layout supports,RoadCut.Layout excavation,List<LaneTapers.Span> tapers,UUID alignment,TollStation.Piece toll){
            this(id,owner,start,end,out,in,profile,clearance,structure,rail,left,right,terrain,startPort,endPort,phase,gantries,supports,excavation,tapers,alignment,toll,List.of(),List.of(),List.of(),null);
        }
        public Edge withInterchange(InterchangeLayout.Piece value){
            return Objects.equals(interchange,value)?this:new Edge(id,owner,start,end,out,in,profile,clearance,structure,rail,leftBoundary,rightBoundary,terrainWork,startPort,endPort,paintPhase,gantries,supports,excavation,tapers,alignment,toll,streetLights,crossings,cycleSpans,value,form,rampOptions,freeRamp);
        }
        public Edge withCycleSpans(List<CycleUnderpass.Span> values){
            return cycleSpans.equals(values)?this:new Edge(id,owner,start,end,out,in,profile,clearance,structure,rail,leftBoundary,rightBoundary,terrainWork,startPort,endPort,paintPhase,gantries,supports,excavation,tapers,alignment,toll,streetLights,crossings,values,interchange,form,rampOptions,freeRamp);
        }
        public Edge withRailFence(RailFittings.Fence fence){
            if(rail.sources().isEmpty())throw new IllegalArgumentException("请选择已建的铁路路基");
            var f=rail.fittings();
            var updated=new RailFittings(f.leftFence(),f.rightFence(),f.catenary(),f.spacing(),f.wireHeight(),f.poleLeft(),fence);
            return withRailFittings(updated);
        }
        public Edge withRailFittings(RailFittings updated){
            if(rail.sources().isEmpty())throw new IllegalArgumentException("请选择已建的铁路路基");
            if(updated.equals(rail.fittings()))return this;
            var path=new RailPath(rail.sources(),rail.points(),rail.tracks(),updated);
            return new Edge(id,owner,start,end,out,in,profile,clearance,structure,path,leftBoundary,rightBoundary,terrainWork,
                    startPort,endPort,paintPhase,gantries,supports,excavation,tapers,alignment,toll,streetLights,crossings,cycleSpans,interchange,form,rampOptions,freeRamp);
        }
        public Edge withCrossings(List<RailCrossings.Window> values){
            return crossings.equals(values)?this:new Edge(id,owner,start,end,out,in,profile,clearance,structure,rail,leftBoundary,rightBoundary,terrainWork,startPort,endPort,paintPhase,gantries,supports,excavation,tapers,alignment,toll,streetLights,values,cycleSpans,interchange,form,rampOptions,freeRamp);
        }
        public Edge withStreetLights(List<StreetLights.Site> sites){
            return streetLights.equals(sites)?this:new Edge(id,owner,start,end,out,in,profile,clearance,structure,rail,leftBoundary,rightBoundary,terrainWork,startPort,endPort,paintPhase,gantries,supports,excavation,tapers,alignment,toll,sites,crossings,cycleSpans,interchange,form,rampOptions,freeRamp);
        }
        public Edge(UUID id,UUID owner,UUID start,UUID end,Point3 out,Point3 in,CrossSection profile,double clearance,Structure structure,RailPath rail,BoundaryMesh.Policy left,BoundaryMesh.Policy right,boolean terrain,UUID startPort,UUID endPort,double phase,List<Gantries.Gantry> gantries,BridgePiers.Layout supports,RoadCut.Layout excavation,List<LaneTapers.Span> tapers,UUID alignment){
            this(id,owner,start,end,out,in,profile,clearance,structure,rail,left,right,terrain,startPort,endPort,phase,gantries,supports,excavation,tapers,alignment,null,List.of(),List.of(),List.of(),null);
        }
        public Edge withToll(TollStation.Piece value){
            return Objects.equals(value,toll)?this:new Edge(id,owner,start,end,out,in,profile,clearance,structure,rail,leftBoundary,rightBoundary,terrainWork,startPort,endPort,paintPhase,gantries,supports,excavation,tapers,alignment,value,streetLights,crossings,cycleSpans,interchange,form,rampOptions,freeRamp);
        }
        public Edge(UUID id,UUID owner,UUID start,UUID end,Point3 out,Point3 in,CrossSection profile,double clearance,Structure structure,RailPath rail,
                    BoundaryMesh.Policy left,BoundaryMesh.Policy right,boolean terrainWork,UUID startPort,UUID endPort,double phase,List<Gantries.Gantry> gantries,BridgePiers.Layout supports,RoadCut.Layout excavation,List<LaneTapers.Span> tapers){
            this(id,owner,start,end,out,in,profile,clearance,structure,rail,left,right,terrainWork,startPort,endPort,phase,gantries,supports,excavation,tapers,id);
        }
        public Edge withGantries(List<Gantries.Gantry> values){
            return gantries.equals(values)?this:new Edge(id,owner,start,end,out,in,profile,clearance,structure,rail,leftBoundary,rightBoundary,terrainWork,startPort,endPort,paintPhase,values,supports,excavation,tapers,alignment,toll,streetLights,crossings,cycleSpans,interchange,form,rampOptions,freeRamp);
        }
        public Edge withPaintPhase(double phase){
            return phase==paintPhase?this:new Edge(id,owner,start,end,out,in,profile,clearance,structure,rail,leftBoundary,rightBoundary,terrainWork,startPort,endPort,phase,gantries,supports,excavation,tapers,alignment,toll,streetLights,crossings,cycleSpans,interchange,form,rampOptions,freeRamp);
        }
        public Edge withAlignment(UUID value){
            return value.equals(alignment)?this:new Edge(id,owner,start,end,out,in,profile,clearance,structure,rail,leftBoundary,rightBoundary,terrainWork,startPort,endPort,paintPhase,gantries,supports,excavation,tapers,value,toll,streetLights,crossings,cycleSpans,interchange,form,rampOptions,freeRamp);
        }
        public Edge(UUID id,UUID owner,UUID start,UUID end,Point3 out,Point3 in,CrossSection profile,double clearance,Structure structure,RailPath rail,
                    BoundaryMesh.Policy left,BoundaryMesh.Policy right,boolean terrainWork,UUID startPort,UUID endPort,double phase,List<Gantries.Gantry> gantries,BridgePiers.Layout supports,RoadCut.Layout excavation){
            this(id,owner,start,end,out,in,profile,clearance,structure,rail,left,right,terrainWork,startPort,endPort,phase,gantries,supports,excavation,List.of());
        }
        public Edge withTapers(List<LaneTapers.Span> value){
            return new Edge(id,owner,start,end,out,in,profile,clearance,structure,rail,leftBoundary,rightBoundary,terrainWork,startPort,endPort,paintPhase,gantries,supports,excavation,value,alignment,toll,streetLights,crossings,cycleSpans,interchange,form,rampOptions,freeRamp);
        }
        public Edge(UUID id,UUID owner,UUID start,UUID end,Point3 out,Point3 in,CrossSection profile,double clearance,Structure structure,RailPath rail,
                    BoundaryMesh.Policy left,BoundaryMesh.Policy right,boolean terrainWork,UUID startPort,UUID endPort,double phase,List<Gantries.Gantry> gantries,BridgePiers.Layout supports){
            this(id,owner,start,end,out,in,profile,clearance,structure,rail,left,right,terrainWork,startPort,endPort,phase,gantries,supports,RoadCut.Layout.NONE);
        }
        public Edge withExcavation(RoadCut.Layout layout){
            return new Edge(id,owner,start,end,out,in,profile,clearance,structure,rail,leftBoundary,rightBoundary,terrainWork,startPort,endPort,paintPhase,gantries,supports,layout,tapers,alignment,toll,streetLights,crossings,cycleSpans,interchange,form,rampOptions,freeRamp);
        }
        public Edge(UUID id,UUID owner,UUID start,UUID end,Point3 out,Point3 in,CrossSection profile,double clearance,Structure structure,RailPath rail,
                    BoundaryMesh.Policy left,BoundaryMesh.Policy right,boolean terrainWork,UUID startPort,UUID endPort,double paintPhase,List<Gantries.Gantry> gantries){
            this(id,owner,start,end,out,in,profile,clearance,structure,rail,left,right,terrainWork,startPort,endPort,paintPhase,gantries,BridgePiers.Layout.UNPLANNED);
        }
        public Edge withSupports(BridgePiers.Layout layout){
            return new Edge(id,owner,start,end,out,in,profile,clearance,structure,rail,leftBoundary,rightBoundary,terrainWork,startPort,endPort,paintPhase,gantries,layout,excavation,tapers,alignment,toll,streetLights,crossings,cycleSpans,interchange,form,rampOptions,freeRamp);
        }
        public Edge(UUID id,UUID owner,UUID start,UUID end,Point3 out,Point3 in,CrossSection profile,double clearance,Structure structure,RailPath rail,BoundaryMesh.Policy left,BoundaryMesh.Policy right,boolean terrainWork,UUID startPort,UUID endPort,double paintPhase){
            this(id,owner,start,end,out,in,profile,clearance,structure,rail,left,right,terrainWork,startPort,endPort,paintPhase,List.of());
        }
        public Edge(UUID id,UUID owner,UUID start,UUID end,Point3 out,Point3 in,CrossSection profile,double clearance,Structure structure,RailPath rail,BoundaryMesh.Policy left,BoundaryMesh.Policy right,boolean terrainWork,UUID startPort,UUID endPort){
            this(id,owner,start,end,out,in,profile,clearance,structure,rail,left,right,terrainWork,startPort,endPort,0);
        }
        public static UUID port(UUID id,boolean start){return UUID.nameUUIDFromBytes((id+(start?"/start":"/end")).getBytes(java.nio.charset.StandardCharsets.UTF_8));}
        public Edge(UUID id,UUID owner,UUID start,UUID end,Point3 out,Point3 in,CrossSection profile,double clearance,Structure structure,RailPath rail,BoundaryMesh.Policy left,BoundaryMesh.Policy right,boolean terrainWork){
            this(id,owner,start,end,out,in,profile,clearance,structure,rail,left,right,terrainWork,port(id,true),port(id,false));
        }
        public Edge(UUID id,UUID owner,UUID start,UUID end,Point3 out,Point3 in,CrossSection profile,double clearance,Structure structure,RailPath rail,BoundaryMesh.Policy left,BoundaryMesh.Policy right){
            this(id,owner,start,end,out,in,profile,clearance,structure,rail,left,right,true);
        }
        public Edge(UUID id,UUID owner,UUID start,UUID end,Point3 out,Point3 in,CrossSection profile,double clearance,Structure structure,RailPath rail){
            this(id,owner,start,end,out,in,profile,clearance,structure,rail,BoundaryMesh.Policy.AUTO,BoundaryMesh.Policy.AUTO);
        }
        public Edge(UUID id, UUID owner, UUID start, UUID end, Point3 out, Point3 in, CrossSection profile, double clearance,Structure structure){
            this(id,owner,start,end,out,in,profile,clearance,structure,RailPath.NONE);
        }
        public Edge(UUID id, UUID owner, UUID start, UUID end, Point3 out, Point3 in, CrossSection profile, double clearance) {
            this(id,owner,start,end,out,in,profile,clearance,Structure.GROUND);
        }
        /** Rendering and collision use the surveyed surface with current local
         * lane changes. Persistence and editing retain the untouched form(). */
        public RoadForm surfaceForm(){return FreeRampHostShape.form(this);}
        public Edge {
            streetLights=List.copyOf(streetLights);crossings=List.copyOf(crossings);cycleSpans=List.copyOf(cycleSpans);
            Objects.requireNonNull(id);if(!Double.isFinite(paintPhase))throw new IllegalArgumentException("标线起始里程无效");
            Objects.requireNonNull(owner);Objects.requireNonNull(alignment);
            Objects.requireNonNull(start);
            Objects.requireNonNull(end);
            Objects.requireNonNull(out);
            Objects.requireNonNull(in);
            Objects.requireNonNull(profile);
            Objects.requireNonNull(structure);
            Objects.requireNonNull(rail);
            if(structure==Structure.ROUND_TUNNEL&&rail.sources().isEmpty())throw new IllegalArgumentException("圆形隧道需要铁路路基");
            if(structure==Structure.ARCH_TUNNEL&&!rail.sources().isEmpty())throw new IllegalArgumentException("拱顶隧道适用于公路");
            Objects.requireNonNull(startPort);Objects.requireNonNull(endPort);
            Objects.requireNonNull(supports);Objects.requireNonNull(excavation);
            tapers=List.copyOf(tapers);LaneTapers.validate(profile,tapers);
            gantries=List.copyOf(gantries);if(gantries.stream().map(Gantries.Gantry::id).distinct().count()!=gantries.size())throw new IllegalArgumentException("龙门架 ID 重复");
            Objects.requireNonNull(leftBoundary);Objects.requireNonNull(rightBoundary);
            if (!Double.isFinite(clearance) || clearance <= 0) throw new IllegalArgumentException("净空须为正数");
            if (start.equals(end)) throw new IllegalArgumentException("单段道路两端必须不同");
        }
    }
    public record Segment(Node start, Node end, Edge edge) {
        public Segment {
            if (!edge.start().equals(start.id()) || !edge.end().equals(end.id())) {
                throw new IllegalArgumentException("道路引用了不同的节点");
            }
        }
        public Segment reshaped(Node a,Node b,Point3 out,Point3 in){
            var e=edge;
            return new Segment(a,b,new Edge(e.id(),e.owner(),a.id(),b.id(),out,in,e.profile(),e.clearance(),e.structure(),e.rail(),
                e.leftBoundary(),e.rightBoundary(),e.terrainWork(),e.startPort(),e.endPort(),e.paintPhase(),e.gantries()).withAlignment(e.alignment()).withToll(e.toll()).withRampOptions(e.rampOptions()).withFreeRamp(e.freeRamp())
                .withTapers(e.tapers().isEmpty()?List.of():LaneTapers.reproject(e.tapers(),ribbon(),RoadRibbon.of(new RoadCurve(a.position(),out,in,b.position())))));
        }
        public RoadCurve curve() {
            return new RoadCurve(start.position(), edge.out(), edge.in(), end.position());
        }
        boolean framedCreateCurve(){
            var tracks=edge.rail().tracks();
            if(tracks.isEmpty()||tracks.get(0).sources().size()!=1)return false;
            var source=tracks.get(0).sources().get(0);
            return source.startsWith("create:")&&source.endsWith("/curve")
                    &&!edge.out().equals(start.position())&&!edge.in().equals(end.position());
        }
        public RoadRibbon ribbon(){
            if(edge.form()!=null)return FreeRampHostShape.ribbon(edge,start.position());
            if(edge.interchange()!=null)return InterchangeLayout.applyTerminalSection(edge,edge.interchange().ribbon(start.position(),end.position(),edge.profile().width()));
            // A native ramp's endpoint is authored tangent to its host before
            // the socket is saved as well as afterwards. A first sample chord
            // rotates a wide end cap and opens a wedge at the actual joint.
            boolean rampFrame=edge.laneConnector()&&edge.profile().roadClass()!=CrossSection.RoadClass.TURN_LANE&&edge.form()==null&&edge.interchange()==null;
            var path=edge.rail().sources().isEmpty()?RoadRibbon.of(curve(),rampFrame||start.curveCut(),rampFrame||end.curveCut()):RoadRibbon.fromPoints(edge.rail().points());
            if(framedCreateCurve())path=path.withEndpointFrames(curve(),true,true);
            if(edge.profile().roadClass()==CrossSection.RoadClass.TURN_LANE&&edge.profile().id().startsWith("slip_turn_flared_")&&start.socket()!=null&&end.socket()!=null)
                path=SlipTurns.flared(path,edge.profile().id().endsWith("_left"));
            if(edge.toll()!=null)return edge.toll().ribbon(path,edge.profile(),curve());
            if(!edge.crossings().isEmpty())path=RailCrossings.shape(path,edge);
            return FreeRampGeometry.applySurfaceFrames(LaneTapers.shape(RampSections.baseShape(CycleUnderpass.sample(path,edge.cycleSpans()),edge.profile()),edge.profile(),edge.tapers()),edge);
        }
    }

    private final Map<UUID, Node> nodes = new HashMap<>();
    private final Map<UUID, Edge> edges = new HashMap<>();
    private final Map<UUID,Long> versions=new HashMap<>();
    private final Map<UUID, Integer> degree = new HashMap<>();
    private long revision;

    public RoadGraph planningCopy(){
        var copy=new RoadGraph();
        copy.nodes.putAll(nodes);
        copy.edges.putAll(edges);
        copy.degree.putAll(degree);
        copy.versions.putAll(versions);
        copy.revision=revision;
        return copy;
    }

    public long revision() { return revision; }
    public long versionOf(UUID id){return versions.getOrDefault(id,-1L);}
    public Node node(UUID id) { return nodes.get(id); }
    public Collection<Node> nodes() { return Collections.unmodifiableCollection(nodes.values()); }
    public Collection<Edge> edges() { return Collections.unmodifiableCollection(edges.values()); }

    public Segment segment(UUID id) {
        Edge edge = edges.get(id);
        return edge == null ? null : new Segment(nodes.get(edge.start()), nodes.get(edge.end()), edge);
    }

    public void insert(long expected, Segment segment) {
        requireRevision(expected);
        if (edges.containsKey(segment.edge().id())) throw new IllegalArgumentException("路段 ID 已存在");
        checkNode(segment.start());
        checkNode(segment.end());
        for (Node node : new Node[]{segment.start(), segment.end()}) {
            nodes.put(node.id(), node);
            degree.merge(node.id(), 1, Integer::sum);
        }
        edges.put(segment.edge().id(), segment.edge());
        revision++;
        versions.put(segment.edge().id(),revision);
    }

    public Segment remove(long expected, UUID id, UUID player) {
        requireRevision(expected);
        Segment segment = segment(id);
        if (segment == null || !segment.edge().owner().equals(player)) {
            throw new IllegalArgumentException("无法删除该路段");
        }
        edges.remove(id);
        versions.remove(id);
        for (UUID node : new UUID[]{segment.start().id(), segment.end().id()}) {
            if (degree.merge(node, -1, Integer::sum) == 0) {
                degree.remove(node);
                nodes.remove(node);
            }
        }
        revision++;
        return segment;
    }

    /** Validate the whole topology delta before publishing any changed reference. */
    public void replace(long expected,List<Segment> before,List<Segment> after,UUID owner) {
        replace(expected,before,after,owner,false);
    }
    public void replace(long expected,List<Segment> before,List<Segment> after,UUID actor,boolean administrator) {
        requireRevision(expected);
        if(before.isEmpty()&&after.isEmpty())throw new IllegalArgumentException("没有变更");
        var retired=new java.util.HashSet<UUID>();
        var removedDegrees=new HashMap<UUID,Integer>();
        for(var old:before){
            if((!administrator&&!old.edge().owner().equals(actor))||!old.equals(segment(old.edge().id()))||!retired.add(old.edge().id()))
                throw new IllegalArgumentException("待修改的路段已改变或缺少权限");
            removedDegrees.merge(old.start().id(),1,Integer::sum);
            removedDegrees.merge(old.end().id(),1,Integer::sum);
        }
        var nextNodes=new HashMap<UUID,Node>();
        var newIds=new java.util.HashSet<UUID>();
        for(var s:after){
            var edge=s.edge();
            if((!administrator&&!edge.owner().equals(actor))||!newIds.add(edge.id())||(edges.containsKey(edge.id())&&!retired.contains(edge.id())))
                throw new IllegalArgumentException("新路段 ID 或所有者不一致");
            for(var n:List.of(s.start(),s.end())){
                var earlier=nextNodes.putIfAbsent(n.id(),n);
                if(earlier!=null&&!earlier.equals(n))throw new IllegalArgumentException("节点具有多个位置");
                var live=nodes.get(n.id());
                if(live!=null&&!live.equals(n)&&!Objects.equals(degree.get(n.id()),removedDegrees.get(n.id())))
                    throw new IllegalArgumentException("移动此节点须同时更新所有关联路段");
            }
        }
        for(var id:retired){edges.remove(id);versions.remove(id);}
        removedDegrees.forEach((id,n)->{if(degree.merge(id,-n,Integer::sum)==0){degree.remove(id);nodes.remove(id);}});
        for(var s:after){
            edges.put(s.edge().id(),s.edge());
            versions.put(s.edge().id(),revision+1);
            for(var n:List.of(s.start(),s.end())){nodes.put(n.id(),n);degree.merge(n.id(),1,Integer::sum);}
        }
        revision++;
    }

    public static RoadGraph restore(long revision, Collection<Segment> segments) {return restore(revision,segments,Map.of());}
    public static RoadGraph restore(long revision, Collection<Segment> segments,Map<UUID,Long> savedVersions) {
        if (revision < 0 || revision==0&&!segments.isEmpty()) throw new IllegalArgumentException("无效的路网版本");
        RoadGraph graph = new RoadGraph();
        for (Segment segment : segments) graph.insert(graph.revision, segment);
        graph.revision = revision;
        graph.versions.replaceAll((id,old)->{long restored=savedVersions.getOrDefault(id,revision);if(restored<1||restored>revision)throw new IllegalArgumentException("路段版本超出路网版本范围");return restored;});
        return graph;
    }

    private void checkNode(Node node) {
        Node saved = nodes.get(node.id());
        if (saved != null && !saved.equals(node)) throw new IllegalArgumentException("已有节点坐标不一致");
    }

    private void requireRevision(long expected) {
        if (expected != revision) throw new IllegalArgumentException("路网版本已变化，请刷新预览");
    }
}
