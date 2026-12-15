package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.nbt.*;

/** Checks physical widths, surviving stripes, work seams and reversible production edits. */
public final class Fix14RoadGeometryVerification {
    private static final UUID OWNER=new UUID(0,140140);
    private static int checks;
    private static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private static RoadGraph.Node node(Point3 point){return new RoadGraph.Node(UUID.randomUUID(),point);}
    private static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,CrossSection p){
        var curve=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),OWNER,a.id(),b.id(),curve.out(),curve.in(),p,5,RoadGraph.Structure.GROUND));
    }
    private static CrossSection section(int count,int sides,String median){
        var base=StandardSections.divided(count,CrossSection.RoadClass.ORDINARY,median);var bands=new ArrayList<>(base.bands());
        for(int side:new int[]{-1,1}){
            var extra=new ArrayList<CrossSection.Band>();
            if((sides&1)!=0)extra.add(StandardSections.band("emergency_"+side,CrossSection.Kind.SHOULDER,CrossSection.Flow.NONE,3));
            if((sides&2)!=0)extra.add(StandardSections.band("cycle_"+side,CrossSection.Kind.CYCLE,side<0?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD,2));
            if((sides&4)!=0)extra.add(StandardSections.band("walk_"+side,CrossSection.Kind.WALK,CrossSection.Flow.NONE,2.5));
            if(side<0){Collections.reverse(extra);bands.addAll(0,extra);}else bands.addAll(extra);
        }
        return new CrossSection("fix14_geometry_"+count+"_"+sides+"_"+median,1,bands).withLighting(StreetLights.Config.OFF);
    }
    private static CrossSection reverse(CrossSection p){
        var bands=new ArrayList<CrossSection.Band>();
        for(var b:p.bands())bands.add(0,new CrossSection.Band(b.id(),b.kind(),b.direction()==CrossSection.Flow.FORWARD?CrossSection.Flow.REVERSE:b.direction()==CrossSection.Flow.REVERSE?CrossSection.Flow.FORWARD:b.direction(),b.width(),b.height(),b.material(),b.planting(),b.spacing(),b.tactile()));
        return new CrossSection(p.id()+"_reverse",1,bands).withLighting(StreetLights.Config.OFF);
    }
    private static double width(RoadRibbon.Station row,CrossSection p){return row.at(p.width()/2).distance(row.at(-p.width()/2));}
    private static double bandWidth(RoadRibbon.Station row,CrossSection p,String id){
        double x=-p.width()/2;
        for(var band:p.bands()){if(band.id().equals(id))return row.at(x).distance(row.at(x+band.width()));x+=band.width();}
        throw new AssertionError("missing band "+id);
    }
    private static GraphStorage storage(List<RoadGraph.Segment> roads){
        var data=new CompoundTag();data.putInt("Schema",1);data.putLong("Revision",1);var edges=new ListTag();
        for(var road:roads)edges.add(GraphStorage.writeSegment(road));data.put("Edges",edges);return GraphStorage.read(data);
    }
    private static void transitions(int features,boolean reversed){
        double angle=Math.toRadians(33);var direction=new Point3(Math.cos(angle),0,Math.sin(angle));var joint=node(new Point3(15.7,62,15.7));
        var wide=section(6,features,"yellow");var narrow=section(2,features,"yellow");
        var far=node(joint.position().sub(direction.mul(65.5)));var finish=node(joint.position().add(direction.mul(90)));
        var authored=road(far,joint,wide);var pieces=RoadJunctions.workSections(authored,64,false);
        check(pieces.size()==2&&Math.abs(pieces.get(1).ribbon().length()-1.5)<1e-6,"fixture lost 64m + 1.5m automatic short chain");
        var next=reversed?road(finish,joint,reverse(narrow)):road(joint,finish,narrow);
        var all=new ArrayList<>(pieces);all.add(next);
        try(var spatial=new SpatialRoads()){
            spatial.installAll(all);var last=spatial.ribbon(pieces.get(1).edge().id());var other=spatial.ribbon(next.edge().id());
            var end=last.station(last.length());var counterpart=other.station(reversed?other.length():0);
            check(Math.abs(width(end,wide)-width(counterpart,next.edge().profile()))<1e-6,"different lane counts still meet at a square width step");
            check(end.at(-wide.width()/2).distance(counterpart.at((reversed?1:-1)*narrow.width()/2))<1e-6,"left transition edge does not meet the neighbouring deck");
            check(end.at(wide.width()/2).distance(counterpart.at((reversed?-1:1)*narrow.width()/2))<1e-6,"right transition edge does not meet the neighbouring deck");
            var first=spatial.ribbon(pieces.get(0).edge().id());
            for(var lane:LaneTapers.lanes(wide))for(double side:new double[]{-.5,.5}){
                double x=lane.center()+side*lane.width();
                check(first.station(first.length()).at(x).distance(last.station(0).at(x))<1e-6,"short work seam split a lane transition");
            }
            check(width(first.station(40),wide)<wide.width()&&width(first.station(40),wide)>narrow.width(),"width transition is confined to the 1.5m remainder instead of spreading through the authored road");
            for(var p:pieces){
                var path=spatial.ribbon(p.edge().id());
                for(var row:path.stations()){
                    double x=-wide.width()/2;Point3 old=row.at(x);
                    for(var band:wide.bands()){
                        x+=band.width();var current=row.at(x);
                        check((current.x()-old.x())*row.rightX()+(current.z()-old.z())*row.rightZ()>=-1e-7,"transition folds a physical band");
                        if(band.kind()!=CrossSection.Kind.MOTOR)check(Math.abs(current.distance(old)-band.width())<1e-6,"transition stretches a sidewalk, cycle lane or shoulder");
                        old=current;
                    }
                }
                for(var face:spatial.solid(p.edge().id())){
                    var cells=new HashSet<Footprint.Cell>();Footprint.visit(new Footprint.Triangle(face.a(),face.b(),face.c()),cells,16384);
                    check(spatial.get(p.edge().id()).cells().containsAll(cells),"transition pavement escaped its spatial coverage");
                }
            }
            spatial.remove(next.edge().id());
            for(var p:pieces)check(Math.abs(width(spatial.ribbon(p.edge().id()).station(p.ribbon().length()),wide)-wide.width())<1e-6,"deleting the neighbour leaves a stale lane transition");
            spatial.installAll(List.of(next));
            check(Math.abs(width(spatial.ribbon(pieces.get(1).edge().id()).station(1.5),wide)-narrow.width())<1e-6,"restoring the neighbour did not restore the same transition");
        }
    }
    private static void merge(int features,boolean backward){
        var profile=section(6,features,"green");var first=node(new Point3(0,62,0));var last=node(new Point3(192,62,0));
        var source=road(first,last,profile);var pieces=RoadJunctions.workSections(source,64,false);var store=storage(pieces);
        try{
            var flow=backward?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
            var lanes=LaneTapers.lanes(profile).stream().filter(l->l.flow()==flow).sorted(Comparator.comparingDouble(l->Math.abs(l.center()))).toList();
            var dropping=lanes.get(lanes.size()-1);var receiving=lanes.get(lanes.size()-2);
            var picked=pieces.get(backward?2:0);double anchor=backward?14:50;
            var request=new CompoundTag();request.putString("Lane",dropping.id());request.putString("Receiver",receiving.id());request.putDouble("Station",anchor);request.putDouble("Length",32);
            var edit=LaneMergeEdit.change(store,picked,request);
            check(edit.after().size()==3,"permanent merge failed to carry closure to all downstream work pieces");
            check(Math.abs(LaneMergeEdit.addedLength(edit)-32)<1e-6,"a downstream hold changed the requested merge length");
            for(var segment:edit.after()){
                var span=segment.edge().tapers().get(0);var path=segment.ribbon();
                for(double d:new double[]{0,10,31,50,64}){
                    var row=path.station(d);double expected=dropping.width()*(1-span.shift(d));
                    check(Math.abs(bandWidth(row,profile,dropping.id())-expected)<1e-6,"physical disappearing lane width disagrees with its merge progress");
                    check(Math.abs(bandWidth(row,profile,receiving.id())-receiving.width())<1e-6,"merge squeezed the receiving lane");
                    double x=-profile.width()/2;
                    for(var band:profile.bands()){
                        if(band.kind()!=CrossSection.Kind.MOTOR)check(Math.abs(row.at(x+band.width()).distance(row.at(x))-band.width())<1e-6,"merge changed a slow-path or emergency width");
                        x+=band.width();
                    }
                }
                var restored=GraphStorage.readSegment(GraphStorage.writeSegment(segment));
                check(restored.edge().tapers().equals(segment.edge().tapers()),"new closed-lane state was not serialized");
                var split=RoadJunctions.workSections(segment,16,false);
                for(var slice:split){
                    double start=Gantries.project(segment.ribbon(),slice.start().position());
                    check(Math.abs(bandWidth(slice.ribbon().station(0),profile,dropping.id())-bandWidth(path.station(start),profile,dropping.id()))<1e-6,"re-splitting reopened a dropped lane");
                }
                if(span.begin()==1&&span.end()==1){
                    var stripes=RoadPaint.strips(segment,path,path);
                    double boundary=(dropping.center()+receiving.center())/2;
                    check(stripes.stream().noneMatch(s->Math.abs((s.left()+s.right())/2-boundary)<.1),"the removed lane's old dashed boundary survives downstream");
                    var ghost=path.station(path.length()/2).at(dropping.center()).add(new Point3(0,dropping.height(),0));
                    var snap=RoadSnapping.find(ghost,List.of(segment),Set.of(RoadSnapping.Mode.LANE),.1,true);
                    check(snap==null||!snap.band().equals(dropping.id()),"interactive snapping still selects the vanished source lane");
                    var real=path.station(path.length()/2).at(receiving.center()).add(new Point3(0,receiving.height(),0));
                    snap=RoadSnapping.find(real,List.of(segment),Set.of(RoadSnapping.Mode.LANE),.1,true);
                    check(snap!=null&&snap.band().equals(receiving.id()),"interactive snapping lost the surviving receiver lane");
                }
            }
            var rebuilt=storage(edit.after());
            try{
                var removal=new CompoundTag();removal.putUUID("RemoveTaper",edit.after().get(0).edge().tapers().get(0).id());
                var removed=LaneMergeEdit.change(rebuilt,edit.after().get(0),removal);
                check(removed.after().size()==3&&removed.after().stream().allMatch(r->r.edge().tapers().isEmpty()),"remove did not restore every affected work piece");
                for(var road:removed.after())check(Math.abs(width(road.ribbon().station(32),profile)-profile.width())<1e-6,"removing the merge failed to restore physical road width");
            }finally{rebuilt.spatial.close();}
        }finally{store.spatial.close();}
    }
    private static void managedTransitions(boolean reservation){
        var base=section(4,7,"yellow");CrossSection wide;
        if(reservation)wide=section(6,7,"yellow");
        else {
            var bands=new ArrayList<>(base.bands());int at=0;while(!bands.get(at).id().equals("lane_3"))at++;
            bands.add(at+1,StandardSections.band("sr_ramp_open",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,base.bands().get(at).width()));
            wide=new CrossSection("fully_open_added",1,bands).withLighting(StreetLights.Config.OFF);
        }
        var a=node(new Point3(0,62,0));var joint=node(new Point3(80,62,0));var b=node(new Point3(160,62,0));
        var upstream=road(a,joint,wide);var downstream=road(joint,b,base);
        if(reservation){
            var lanes=LaneTapers.lanes(wide).stream().filter(l->l.flow()==CrossSection.Flow.FORWARD).toList();
            var temporary=new LaneTapers.Span(UUID.randomUUID(),lanes.get(lanes.size()-1).id(),lanes.get(lanes.size()-2).id(),16,60,0,1,.25,.5,true);
            upstream=new RoadGraph.Segment(a,joint,upstream.edge().withTapers(List.of(temporary)));
        }
        try(var spatial=new SpatialRoads()){
            spatial.installAll(List.of(upstream,downstream));var path=spatial.ribbon(upstream.edge().id());var next=spatial.ribbon(downstream.edge().id());
            check(path.station(path.length()).at(-wide.width()/2).distance(next.station(0).at(-base.width()/2))<1e-7,"managed full-width section left edge ends in a square step");
            check(path.station(path.length()).at(wide.width()/2).distance(next.station(0).at(base.width()/2))<1e-7,"managed full-width section right edge ends in a square step");
            check(width(path.station(path.length()-8),wide)>base.width()&&width(path.station(path.length()-8),wide)<wide.width(),"managed section did not transition before its narrower next alignment");
            if(reservation){var paint=RoadPaint.strips(upstream,path,path);check(paint.stream().anyMatch(line->line.left()==-.5&&line.right()==.5&&line.b().rightX()==0&&line.b().rightZ()==0),"temporary reserved-lane hatch vanished when normal section transition was applied");}
        }
    }
    public static int run(){
        checks=0;
        for(int sides=0;sides<8;sides++)for(boolean reverse:new boolean[]{false,true}){transitions(sides,reverse);merge(sides,reverse);}
        managedTransitions(false);managedTransitions(true);
        return checks;
    }
    public static void main(String[] args){System.out.println("Fix14RoadGeometryVerification passed: "+run()+" checks");}
    private Fix14RoadGeometryVerification(){}
}
