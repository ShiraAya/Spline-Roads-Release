package com.sora.splineroads.graph;

import java.util.List;
import static com.sora.splineroads.graph.RoadRibbon.Station;

/** The usable part of one physical band. This never changes the pavement or lane map. */
final class FacilityStrip {
    private final RoadRibbon path;
    private final RoadGraph.Edge edge;
    private final List<RoadEnvelope.Deck> openings;
    private final double center,width;
    private final End start,end;
    private record End(double trimLeft,double trimRight,double shared,boolean owner){}
    record Span(Station a,Station b){}

    FacilityStrip(RoadGraph.Segment road,RoadRibbon path,CrossSection.Band band,double center,
                  List<RoadEnvelope.Deck> openings,Streetscape.Neighbor before,Streetscape.Neighbor after){
        this.path=path;this.center=center;this.width=band.width();
        this.edge=road.edge();this.openings=openings;
        start=match(road,band,true,openings,before);
        end=match(road,band,false,openings,after);
    }

    private static double lateral(Station row,double x){
        return row.widening()==null?x*row.widthScale():row.widening().offset(x);
    }
    // Distinguish roadside bands from dividers even on asymmetric or reversed sections.
    private static int side(List<CrossSection.Band> bands,CrossSection.Band band){
        boolean left=false,right=false,passed=false;
        for(var b:bands){
            if(b==band)passed=true;
            if(b.kind()==CrossSection.Kind.MOTOR||b.kind()==CrossSection.Kind.BUS){
                if(passed)right=true;else left=true;
            }
        }
        return left==right?0:left?1:-1;
    }
    private static boolean raised(RoadGraph.Edge edge,double d){
        return edge.structure()==RoadGraph.Structure.ELEVATED||edge.supports().raised(d,-1)||edge.supports().raised(d,1);
    }
    private static CrossSection.Kind kind(CrossSection p,CrossSection.Band band,boolean raised){
        return raised&&Streetscape.convertedMedian(p,p.bands().indexOf(band))?CrossSection.Kind.BARRIER:band.kind();
    }
    private static boolean blocked(RoadGraph.Edge edge,RoadRibbon path,Station end,boolean start,double at,double width,
                                   List<RoadEnvelope.Deck> cuts){
        if(path.dividerOpening(end.length(),at,0)||RailCrossings.open(edge,end.length()))return true;
        if(cuts.isEmpty())return false;
        var rows=path.stations();
        double inner=start?Math.min(1,rows.get(1).length()):Math.max(Math.ceil(end.length())-1,rows.get(rows.size()-2).length());
        return Streetscape.masked(end,path.station(inner),at,width,cuts);
    }
    private End match(RoadGraph.Segment road,CrossSection.Band band,boolean first,List<RoadEnvelope.Deck> cuts,Streetscape.Neighbor peer){
        if(peer==null)return null;
        var other=peer.road().edge();var profile=other.profile();
        var a=path.station(first?0:path.length());
        var b=peer.path().station(peer.start()?0:peer.path().length());
        int sign=first==peer.start()?-1:1;
        if(a.center().distance(b.center())>1e-5||Math.hypot(a.rightX()-sign*b.rightX(),a.rightZ()-sign*b.rightZ())>1e-5)return null;
        if(blocked(road.edge(),path,a,first,center,width,cuts))return null;
        double left=lateral(a,center-width/2),right=lateral(a,center+width/2);
        double x=-profile.width()/2;
        var own=road.edge().profile();
        int zone=side(own.bands(),band);
        boolean up=raised(road.edge(),first?0:Math.nextDown(a.length()));
        boolean peerUp=raised(other,peer.start()?0:Math.nextDown(b.length()));
        var kind=kind(own,band,up);
        if(kind==CrossSection.Kind.BARRIER&&(up!=peerUp||own.roadClass()!=profile.roadClass()))return null;
        double footprint=Streetscape.footprint(kind,own.roadClass()==CrossSection.RoadClass.HIGHWAY,up);
        End result=null;
        for(var mate:profile.bands()){
            double at=x+mate.width()/2;x+=mate.width();
            if(kind(profile,mate,peerUp)!=kind||Math.abs(mate.height()-band.height())>1e-6||
                    sign*side(profile.bands(),mate)!=zone)continue;
            double lo=Math.max(left,sign*lateral(b,at-sign*mate.width()/2));
            double hi=Math.min(right,sign*lateral(b,at+sign*mate.width()/2));
            if(hi-lo<Math.min(Math.min(width,mate.width()),footprint)-1e-7)continue;
            if(blocked(other,peer.path(),b,peer.start(),at,mate.width(),peer.openings()))continue;
            if(result!=null)return null; // no unique counterpart across this cut
            result=new End(lo-left,right-hi,hi-lo,road.edge().id().compareTo(other.id())<0);
        }
        return result;
    }
    boolean trimmed(){return trimmed(start)||trimmed(end);}
    private static boolean trimmed(End joint){return joint!=null&&(joint.trimLeft()>1e-7||joint.trimRight()>1e-7);}
    boolean continues(boolean first){return (first?start:end)!=null;}
    private End joint(Station row){
        return row.length()<1e-6?start:Math.abs(row.length()-path.length())<1e-6?end:null;
    }
    boolean connected(Station row){return joint(row)!=null;}
    boolean ownsPost(Station row){return joint(row)==null||joint(row).owner();}
    // The wall itself is solid. A periodic upright may be omitted where its square base
    // would project past the panel, even if the centre is outside the opening.
    boolean wallPost(Station row,double size){
        if(connected(row))return ownsPost(row);
        double d=row.length(),radius=size/Math.sqrt(2);
        if(d-radius<path.stations().get(0).length()||d+radius>path.length()
                ||path.dividerOpening(d,center,radius)||RailCrossings.open(edge,d-radius)||RailCrossings.open(edge,d+radius))return false;
        var a=path.station(d-radius);var b=path.station(d+radius);
        double need=Math.min(width,Streetscape.WALL_WIDTH);
        return frame(a).widthScale()>=need-1e-8&&frame(b).widthScale()>=need-1e-8
                &&!Streetscape.masked(a,b,center,width,openings);
    }
    // The frame origin is the fitted band centre. widthScale stores its usable width in metres.
    Station frame(Station row){
        double left=lateral(row,center-width/2),right=lateral(row,center+width/2);
        boolean first=row.length()<path.length()/2;
        var joint=first?start:end;
        if(joint!=null){
            double reach=Math.min(path.length()/2,Math.max(1,4*(joint.trimLeft()+joint.trimRight())));
            double f=Math.max(0,1-(first?row.length():path.length()-row.length())/reach);
            f=f*f*(3-2*f);
            left+=joint.trimLeft()*f;right-=joint.trimRight()*f;
        }
        double x=(left+right)/2;
        var base=path.band(row,center).center().add(new Point3(row.rightX(),row.crossGrade(),row.rightZ()).mul(x));
        return new Station(base,row.rightX(),row.rightZ(),row.length(),right-left,null,row.crossGrade());
    }
    /** Cut at the footprint crossing inside a survey interval, before emitting ANY pieces. */
    Span fit(Station a,Station b,double footprint){
        var p=frame(a);var q=frame(b);
        // A deliberately narrower partner remains a valid assembly, including its approach.
        var joint=(a.length()+b.length())<path.length()?start:end;
        double need=Math.min(joint==null?width:Math.min(width,joint.shared()),footprint);
        double da=p.widthScale()-need,db=q.widthScale()-need;
        if(Math.max(da,db)<-1e-8)return null;
        if(Math.min(da,db)<-1e-8){
            double cut=a.length()+(b.length()-a.length())*da/(da-db);
            var tip=frame(path.station(cut));
            if(da<0)p=tip;else q=tip;
        }
        return q.length()-p.length()>1e-6?new Span(p,q):null;
    }
}
