package com.sora.splineroads.graph;

import com.sora.splineroads.legacy22.SmartSigns;
import com.sora.splineroads.legacy22.RoadGeometry.V;
import java.util.*;

/** JunctionSignRoads.placement in graph station coordinates; the board artwork is SmartSigns itself. */
final class JunctionSigns {
    static void plan(RoadJunctions.Arm arm,List<RoadJunctions.Arm> arms,RoadJunctions.Arm sideBranch,List<RoadJunctions.Turn> turns,double cut,ClassicSignRoutes.Route slip,ClassicSignRoutes.Group survey,RoundaboutSigns routes,List<RoadFixtures.Part> solids,List<Gantries.Face> faces,List<Gantries.Inscription> labels,List<JunctionFurniture.Sign> objects){
        var road=arm.segment();var profile=road.edge().profile();int side=arm.starts()?-1:1;
        var motor=LaneTapers.lanes(profile);var incoming=arm.starts()?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
        var approach=motor.stream().filter(l->l.flow().permits(incoming)).toList();if(approach.isEmpty())return;
        if(sideBranch!=null&&approach.stream().noneMatch(l->RoadJunctions.onBranchSide(arm,l.center(),sideBranch)))return;
        var destinations=new HashSet<UUID>();
        for(var turn:turns)if(turn.enabled()&&turn.key().from().equals(TrafficSignals.port(arm)))destinations.add(turn.key().to());
        if(slip!=null)destinations.add(slip.destination());
        boolean left=approach.stream().mapToDouble(LaneTapers.Lane::center).average().orElse(0)*side<-.01;
        int trafficSide=left?-1:1;double edge=profile.width()/2;
        boolean circulating=Roundabouts.ring(profile);
        boolean entrance=!circulating&&arms.stream().anyMatch(a->Roundabouts.ring(a.segment().edge().profile()));
        var diagram=entrance&&routes!=null?routes.from(arm):null;
        for(int slot=0;slot<2;slot++){
            boolean advance=slot==0;
            var key=new JunctionFurniture.Key(TrafficSignals.port(arm),slot);
            var node=arm.starts()?road.start():road.end();
            var edit=node.furniture().getOrDefault(key,JunctionFurniture.Edit.DEFAULT);
            if(circulating&&edit.equals(JunctionFurniture.Edit.DEFAULT)||entrance&&advance&&diagram==null)continue;
            var parts=new ArrayList<RoadFixtures.Part>();var polygons=new ArrayList<Gantries.Face>();
            var inscriptions=new ArrayList<Gantries.Inscription>();var fields=new LinkedHashSet<String>();
            double distance=Math.min(JunctionMarkings.stopDistance(road,arm.starts(),cut)+(advance?36:6),arm.ribbon().length()-2);
            double crossingEnd=JunctionMarkings.crossingEnd(road,arm.starts(),cut);
            if(slip==null&&(distance<=cut||crossingEnd>cut&&distance<=crossingEnd+.35))continue;
            var st=arm.portal(distance);
            if(advance&&slip!=null&&slip.advance()!=null){
                var a=slip.advance();
                st=new RoadRibbon.Station(a.center(),side*a.rightX(),side*a.rightZ(),0,a.widthScale(),null,side*a.crossGrade());
            }
            var right=new Point3(st.rightX(),0,st.rightZ()).mul(side);var front=new Point3(right.z(),0,-right.x()).mul(-1);
            double lateral=side*trafficSide*(edge+(advance?.8:.45)),height=0,offset=-edge;
            boolean median=false,planted=false;Double walkSeat=null;double walkHeight=0;
            for(var band:profile.bands()){
                double mid=offset+band.width()/2;offset+=band.width();
                if(band.kind()==CrossSection.Kind.WALK&&mid*side*trafficSide>0){
                    walkSeat=mid-Math.signum(mid)*(band.width()/2-Math.min(band.width()/2,advance?.8:.45));walkHeight=band.height();
                }
            }
            if(walkSeat!=null){lateral=walkSeat;height=walkHeight;}
            var foot=st.at(lateral).add(new Point3(0,height,0));
            if(advance)for(var seat:JunctionSignSeats.preferred(profile,incoming)){
                var candidate=st.at(seat.lateral()).add(new Point3(0,seat.height(),0));
                // Native turning roads retain the surveyed planter top, including its moved separator.
                if(survey!=null){
                    var soil=survey.planted(candidate,new Point3(st.rightX(),0,st.rightZ()),Math.max(2,seat.width()+2));
                    if(soil==null)continue;
                    candidate=soil.add(new Point3(0,.13,0));
                }
                foot=candidate;median=seat.median();planted=true;break;
            }
            var normal=advance?front:right.mul(-trafficSide);
            if(!advance&&slip!=null){
                foot=slip.roadside().add(new Point3(0,walkHeight,0));
                normal=slip.outside().mul(-1);
            }
            if(!planted)foot=ClassicSignRoutes.ground(survey,foot,!advance&&slip!=null?slip.outside():right.mul(trafficSide),st.center().y());
            foot=foot.add(edit.offset());
            var axis=advance?right:new Point3(normal.z(),0,-normal.x());
            var branches=new ArrayList<SmartSigns.Branch>();var words=new HashMap<String,String>();
            if(advance){
                if(median)branches.add(new SmartSigns.Branch("__median__",List.of(),0,true,List.of()));
                if(diagram!=null){
                    branches.add(new SmartSigns.Branch("__entry__",List.of(),0,true,List.of(project(diagram.entry(),right,front))));
                    for(var exit:diagram.exits()){
                        var d=project(exit.radial(),right,front);
                        String id="arm:"+TrafficSignals.port(exit.arm());
                        branches.add(new SmartSigns.Branch(id,List.of(),Math.abs(d.x())<.1?0:d.x()<0?-1:1,true,List.of(d)));
                        name(words,id,exit.arm());
                    }
                }else for(var exit:arms){
                    if(exit.segment().edge().id().equals(road.edge().id()))continue;
                    if(!destinations.contains(TrafficSignals.port(exit)))continue;

                    var outward=new Point3(exit.x(),0,exit.z());double x=outward.x()*right.x()+outward.z()*right.z();
                    double z=-outward.x()*front.x()-outward.z()*front.z();
                    String id="arm:"+TrafficSignals.port(exit);branches.add(new SmartSigns.Branch(id,List.of(),Math.abs(x)<.22&&z>0?0:x<0?-1:1,true,List.of(new V(x,0,z))));
                    name(words,id,exit);
                }
            }else{name(words,"road",arm);branches.add(new SmartSigns.Branch("road",List.of(),0,true,List.of()));}
            words.putAll(edit.words());
            var mode=advance?SmartSigns.Mode.JUNCTION_ADVANCE:SmartSigns.Mode.ROAD_NAME;
            axis=FacilityTransform.rotateVector(axis,edit.rotation());normal=FacilityTransform.rotateVector(normal,edit.rotation());
            var mount=new SmartSigns.Support(ClassicRoads.v(foot),ClassicRoads.v(axis),ClassicRoads.v(normal),left);
            var state=SmartSigns.State.empty(new SmartSigns.Key(road.edge().id(),slot,1)).layout(mode,road.edge().id(),branches,"",advance&&diagram!=null?(diagram.clockwise()?"roundabout_cw":"roundabout_ccw"):"junction").supported(mount);
            // A blank or duplicate destination still owns two independently editable fields.
            for(var branch:branches)if(!branch.path().isEmpty()&&!branch.id().equals("__entry__")){
                fields.add(branch.id()+"/main");fields.add(branch.id()+"/sub");
            }
            var layout=SmartSigns.junctionLayout(state,id->words.getOrDefault(id,""));
            for(var view:SmartSigns.views(layout,mode)){
                for(var face:com.sora.splineroads.legacy22.SmartSignFaces.compose(view)){
                    var vs=face.points().stream().map(ClassicRoads::point).toList();
                    for(int i=1;i+1<vs.size();i++)polygons.add(new Gantries.Face(vs.get(0),vs.get(i),vs.get(i+1),face.color(),com.sora.splineroads.legacy22.SmartSignFaces.front(face,view)));
                }
                for(var field:view.fields()){
                    fields.add(field.id());String text=words.getOrDefault(field.id(),"");if(text.isEmpty())continue;
                    double y=field.y()-(advance?0:field.id().equals("road/main")?.042:.026);
                    var pos=ClassicRoads.point(view.at(field.x(),y,SmartSigns.TEXT+.012));
                    inscriptions.add(new Gantries.Inscription(pos,Math.atan2(-view.front().x(),view.front().z()),field.width(),advance?field.height():field.height()*.94,text,field.color(),120,0,advance));
                }
            }
            parts.add(new RoadFixtures.Part(foot,foot,advance?.14:.09,advance?6.73:2.13,0xffbdc7c9,true,false));
            if(median){var base=foot.add(new Point3(0,-.4,0));parts.add(new RoadFixtures.Part(base,base,.65,.4,0xff979b94,true,true).withSurface(RoadFixtures.Surface.CONCRETE));}
            var board=layout.boards().get(0);var p=ClassicRoads.point(layout.at(board.x()-board.width()/2+.06,board.bottom()+.06,.19));
            var q=ClassicRoads.point(layout.at(board.x()+board.width()/2-.06,board.bottom()+.06,.19));
            parts.add(new RoadFixtures.Part(p,q,.10,board.height()-.12,0xff879793,true,false));
            objects.add(new JunctionFurniture.Sign(road.edge().id(),key,foot,List.copyOf(parts),List.copyOf(polygons),
                    List.copyOf(fields),Map.copyOf(words),edit));
            if(!edit.hidden()){solids.addAll(parts);faces.addAll(polygons);labels.addAll(inscriptions);}
        }
    }
    private static V project(Point3 p,Point3 right,Point3 front){
        return new V(p.x()*right.x()+p.z()*right.z(),0,-p.x()*front.x()-p.z()*front.z());
    }
    private static void name(Map<String,String> words,String id,RoadJunctions.Arm arm){
        String name=arm.segment().edge().profile().roadName();if(name.isEmpty())return;
        int sep=name.indexOf('|');words.put(id+"/main",sep<0?name:name.substring(0,sep).strip());if(sep>=0)words.put(id+"/sub",name.substring(sep+1).strip());
    }
    private JunctionSigns(){}
}
