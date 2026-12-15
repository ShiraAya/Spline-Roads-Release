package com.sora.splineroads.graph;

import java.util.*;

/** Continuous station coordinates for markings and ramps across road work-section seams. */
final class TurnApproach {
    private final RoadJunctions.Arm arm;
    final List<RoadGraph.Segment> sections;
    final List<TurnSurface> markings=new ArrayList<>();
    private final List<Double> seams=new ArrayList<>();
    TurnApproach(RoadGraph.Node center,List<RoadGraph.Segment> sections){
        this.sections=sections;
        var first=RoadJunctions.Arm.at(sections.get(0),center);var rows=new ArrayList<RoadRibbon.Station>();
        var node=center;double total=0;
        for(var section:sections){
            boolean forward=section.start().id().equals(node.id());var path=section.ribbon();var stations=path.stations();
            for(int k=rows.isEmpty()?0:1;k<stations.size();k++){
                var s=stations.get(forward?k:stations.size()-1-k);
                double sign=first.starts()==forward?1:-1;
                rows.add(new RoadRibbon.Station(s.center(),s.rightX()*sign,s.rightZ()*sign,total+(forward?s.length():path.length()-s.length()),s.widthScale(),s.widening(),s.crossGrade()*sign));
            }
            total+=path.length();seams.add(total);markings.add(new TurnSurface(section.start().position()));
            node=forward?section.end():section.start();
        }
        if(!first.starts()){
            Collections.reverse(rows);
            for(int i=0;i<rows.size();i++){var s=rows.get(i);rows.set(i,new RoadRibbon.Station(s.center(),s.rightX(),s.rightZ(),total-s.length(),s.widthScale(),s.widening(),s.crossGrade()));}
        }
        arm=new RoadJunctions.Arm(first.segment(),new RoadRibbon(rows),first.starts(),first.x(),first.z());
    }
    RoadJunctions.Arm arm(){return arm;}
    void paint(JunctionMarkings.Patch patch,int color,List<TurnCrosswalks> islands){
        for(var tile:List.of(new RoadEnvelope.Deck(patch.a(),patch.b(),patch.c(),0,0),new RoadEnvelope.Deck(patch.a(),patch.c(),patch.d(),0,0))){
            if(Math.abs(tile.area())<1e-10)continue;
            for(var face:TurnCrosswalks.outsideIslands(tile,islands))distribute(face,color);
        }
    }
    private void distribute(RoadEnvelope.Deck face,int color){
        List<Point3> rest=List.of(face.a(),face.b(),face.c());
        for(int i=0;i<sections.size()&&rest.size()>=3;i++){
            List<Point3> poly=rest;
            if(i+1<sections.size()){
                var row=arm.portal(seams.get(i));int sign=arm.starts()?1:-1;
                poly=clip(rest,row,-sign);rest=clip(rest,row,sign);
            }
            var out=markings.get(i);
            for(int k=2;k<poly.size();k++)out.tri(poly.get(0),poly.get(k-1),poly.get(k),RoadForm.Layer.PAINT,color,"",0);
        }
    }
    private static List<Point3> clip(List<Point3> poly,RoadRibbon.Station seam,int sign){
        var out=new ArrayList<Point3>();var last=poly.get(poly.size()-1);
        double a=along(last,seam)*sign;
        for(var p:poly){
            double b=along(p,seam)*sign;if(a*b<0)out.add(last.mix(p,a/(a-b)));
            if(b>=0)out.add(p);a=b;last=p;
        }
        return out;
    }
    private static double along(Point3 p,RoadRibbon.Station seam){return (p.x()-seam.center().x())*seam.rightZ()-(p.z()-seam.center().z())*seam.rightX();}
}
