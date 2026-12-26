package com.sora.splineroads.graph;

import java.util.*;

/** Cross-sections intersect the selected MTR polylines. Offset and width cover every surveyed track. */
public final class RailBeds {
    public record Bed(RoadGraph.RailPath path,double width){}
    private record TrackHit(Point3 point,int span,double along){}
    private static final class SeparateBeds extends IllegalArgumentException{
        SeparateBeds(String reason){super(reason);}
    }
    // Independent beds retain each real centreline. Never fabricate a common
    // cross-section for tracks that do not admit a single-valued projection.
    private static IllegalArgumentException incompatible(String reason){
        return ForceBuild.enabled()?new SeparateBeds(reason):new IllegalArgumentException(reason);
    }
    public static List<Bed> arrange(List<RoadGraph.RailPath> selected,RailFittings fittings,double requested){
        try{return List.of(joined(selected,fittings,requested));}
        catch(SeparateBeds split){return selected.stream().map(path->joined(List.of(path),fittings,requested)).toList();}
    }
    public static Bed joined(List<RoadGraph.RailPath> selected,RailFittings fittings,double requested){
        if(selected.isEmpty()||selected.size()>8||!Double.isFinite(requested)||requested<0)throw new IllegalArgumentException("无效的铁路路基断面");
        var tracks=selected.stream().map(line->new RoadGraph.Track(line.sources(),line.points())).toList();
        var ids=new LinkedHashSet<String>();for(var t:tracks)for(var id:t.sources())if(!ids.add(id))throw new IllegalArgumentException("同一轨道重复");
        var base=RoadRibbon.fromPoints(tracks.get(0).points());double min=Double.POSITIVE_INFINITY,max=-min,margin=2.85;
        // MTR reserves the sweep of its long fixed-length vehicles. Create consists are
        // player-built and can negotiate much tighter curves. Size their bed to the rail
        // envelope; the requested width still allows a wider formation.
        for(var t:tracks)if(!t.sources().get(0).startsWith("create:"))margin=Math.max(margin,2.85+swept(t.points()));
        var stations=new TreeSet<Double>();for(var p:base.stations())stations.add(p.length());
        for(var track:tracks.subList(1,tracks.size()))for(var point:track.points())stations.add(nearestStation(base,point));
        var anchors=new ArrayList<RoadRibbon.Station>();var floors=new ArrayList<Double>();
        var firstOrder=new double[tracks.size()];
        for(double meters:stations){
            var at=base.station(meters);double floor=at.center().y();var offsets=new double[tracks.size()];
            for(int k=0;k<tracks.size();k++){
                var p=k==0?at.center():crossSection(at,tracks.get(k).points()).point();
                if(Math.abs(p.y()-at.center().y())>1e-5)throw new SeparateBeds("轨道标高不同");
                double lateral=(p.x()-at.center().x())*at.rightX()+(p.z()-at.center().z())*at.rightZ();
                if(anchors.isEmpty())firstOrder[k]=lateral;
                for(int j=0;j<k;j++)if(Math.abs(lateral-offsets[j])<2.5-1e-7||(firstOrder[k]-firstOrder[j])*(lateral-offsets[j])<=0)
                    throw incompatible("相邻轨道间距不足或互相穿越");
                offsets[k]=lateral;min=Math.min(min,lateral);max=Math.max(max,lateral);floor=Math.min(floor,p.y());
            }
            anchors.add(at);floors.add(floor);
        }
        double minimum=Math.ceil((max-min+margin*2-1e-9)*2)/2;
        double width=requested==0?minimum:requested;
        if(width+1e-6<minimum||width>64){
            String reason="路基宽度需覆盖实轨，最小 "+minimum+" m，最大 64 m";
            if(tracks.size()>1&&requested<=64)throw incompatible(reason);
            throw new IllegalArgumentException(reason);
        }
        var centers=new ArrayList<Point3>();for(int i=0;i<anchors.size();i++){
            var p=anchors.get(i).at((min+max)/2);centers.add(new Point3(p.x(),floors.get(i),p.z()));
        }
        return new Bed(new RoadGraph.RailPath(List.copyOf(ids),centers,tracks,fittings),width);
    }
    private static double nearestStation(RoadRibbon r,Point3 p){
        double best=Double.POSITIVE_INFINITY,station=0;
        for(int i=1;i<r.stations().size();i++){
            var a=r.stations().get(i-1);var b=r.stations().get(i);double x=b.center().x()-a.center().x(),z=b.center().z()-a.center().z();
            double t=Math.max(0,Math.min(1,((p.x()-a.center().x())*x+(p.z()-a.center().z())*z)/(x*x+z*z)));
            var at=a.center().mix(b.center(),t);double d=Math.hypot(p.x()-at.x(),p.z()-at.z());
            if(d<best){best=d;station=a.length()+(b.length()-a.length())*t;}
        }
        return station;
    }
    static Point3 crossingPoint(RoadRibbon.Station at,RoadRibbon track){
        return crossSection(at,track.stations().stream().map(RoadRibbon.Station::center).toList()).point();
    }
    private static TrackHit crossSection(RoadRibbon.Station at,List<Point3> track){
        TrackHit result=null;double dx=at.rightZ(),dz=-at.rightX();
        for(int i=1;i<track.size();i++){
            var a=track.get(i-1);var b=track.get(i);double ea=(a.x()-at.center().x())*dx+(a.z()-at.center().z())*dz;
            double eb=(b.x()-at.center().x())*dx+(b.z()-at.center().z())*dz;
            if(Math.abs(ea-eb)<1e-8)continue;
            var t=ea/(ea-eb);if(t< -1e-5||t>1.00001)continue;
            var p=a.mix(b,Math.max(0,Math.min(1,t)));if(p.distance(at.center())>64)continue;
            if(result!=null&&result.point().distance(p)>1e-5)throw incompatible("邻轨多次穿过同一断面，请分段选轨");
            result=new TrackHit(p,i-1,t);
        }
        if(result==null)throw incompatible("相邻实轨未覆盖整个区间");return result;
    }
    private static double swept(List<Point3> points){
        double margin=0;
        for(int i=1;i+1<points.size();i++){
            var a=points.get(i-1);var b=points.get(i);var c=points.get(i+1);
            double ab=Math.hypot(b.x()-a.x(),b.z()-a.z()),bc=Math.hypot(c.x()-b.x(),c.z()-b.z()),ac=Math.hypot(c.x()-a.x(),c.z()-a.z());
            double cross=Math.abs((b.x()-a.x())*(c.z()-a.z())-(b.z()-a.z())*(c.x()-a.x()));
            if(ab*bc*ac>1e-10)margin=Math.max(margin,88*cross/(ab*bc*ac));
        }
        return margin;
    }
    public static boolean groundStyleAllowed(RoadGraph.Edge edge){
        return !edge.rail().sources().isEmpty() && (edge.structure()==RoadGraph.Structure.GROUND
                || edge.structure()==RoadGraph.Structure.AUTO && edge.supports().resolved())
                && edge.supports().piers().isEmpty() && edge.supports().spans().isEmpty() && edge.excavation().spans().isEmpty();
    }
    public static CrossSection restyle(CrossSection source,boolean embankment){
        String material=embankment?"minecraft:gravel":"minecraft:smooth_stone";
        var bands=source.bands().stream().map(b->b.kind()!=CrossSection.Kind.RAILBED?b:
                new CrossSection.Band(b.id(),b.kind(),b.direction(),b.width(),b.height(),material,b.planting(),b.spacing(),b.tactile())).toList();
        return new CrossSection(embankment?"rail_embankment":"mtr_bed",source.version(),bands,source.dashedCenter(),source.markings(),
                source.roadClass(),source.medianConversion(),source.lighting(),source.bridge(),source.speedLimit(),source.roadName());
    }
    public static CrossSection profile(double width,boolean embankment){
        var band=new CrossSection.Band("rail",CrossSection.Kind.RAILBED,CrossSection.Flow.NONE,width,0,embankment?"minecraft:gravel":"minecraft:smooth_stone");
        return new CrossSection(embankment?"rail_embankment":"mtr_bed",1,List.of(band));
    }
    private RailBeds(){}
}
