package com.sora.splineroads.graph;

import java.util.*;

/** Fractional roofs meet voxel bottoms without adding hidden sheets through the whole bore. */
public final class TunnelRoofContactVerification {
    private static int checks;
    private static void require(boolean condition,String message){if(!condition)throw new AssertionError(message);checks++;}
    private static TunnelRoofContact.Shell shell(RoadCurve curve,RoadGraph.Structure type,boolean pieces){
        var a=new RoadGraph.Node(UUID.randomUUID(),curve.start());var b=new RoadGraph.Node(UUID.randomUUID(),curve.end());
        var rails=type==RoadGraph.Structure.ROUND_TUNNEL?new RoadGraph.RailPath(List.of("test:track"),List.of(curve.start(),curve.end())):RoadGraph.RailPath.NONE;
        var edge=new RoadGraph.Edge(UUID.randomUUID(),UUID.randomUUID(),a.id(),b.id(),curve.out(),curve.in(),CrossSection.TWO_LANE,6,type,rails);
        var road=new RoadGraph.Segment(a,b,edge);var path=road.ribbon();var spans=new ArrayList<RoadCut.Span>();
        double step=pieces?1:path.length();
        for(double from=0;from<path.length()-1e-7;from+=step)spans.add(new RoadCut.Span(from,Math.min(path.length(),from+step),6,6,6,true));
        var parts=new ArrayList<RoadFixtures.Part>();RoadCut.fittings(parts,path,edge.withExcavation(new RoadCut.Layout(true,spans)));
        return new TunnelRoofContact.Shell(parts,edge.profile().width());
    }
    private static List<BoundaryMesh.Face> full(TunnelRoofContact.Shell shell){
        return TunnelRoofContact.generate(shell,(x,z,low,high)->new TunnelRoofContact.Cover(Math.ceil(high-1e-7),"minecraft:grass_block"),List.of());
    }
    private static double area(BoundaryMesh.Face f){
        var u=f.b().sub(f.a());var v=f.c().sub(f.a());
        return .5*Math.sqrt(Math.pow(u.y()*v.z()-u.z()*v.y(),2)+Math.pow(u.z()*v.x()-u.x()*v.z(),2)+Math.pow(u.x()*v.y()-u.y()*v.x(),2));
    }
    private static double area(List<BoundaryMesh.Face> faces){return faces.stream().mapToDouble(TunnelRoofContactVerification::area).sum();}
    private static boolean atX(BoundaryMesh.Face f,double x){return Math.abs(f.a().x()-x)<1e-7&&Math.abs(f.b().x()-x)<1e-7&&Math.abs(f.c().x()-x)<1e-7;}
    public static int run(){
        checks=0;
        var straight=RoadCurve.line(new Point3(0,64.2,0),new Point3(16,64.2,0));
        var box=shell(straight,RoadGraph.Structure.TUNNEL,false);var faces=full(box);
        double width=box.width()+2*RoadCut.LINING,roof=71.25,gap=.75;
        require(!faces.isEmpty(),"the fractional roof must meet the next intact voxel bottom");
        require(Math.abs(area(faces)-2*(16+width)*gap)<1e-7,"only the roof perimeter closes the exact 0.75 m excavation remainder");
        require(Math.abs(area(faces.stream().filter(f->atX(f,0)).toList())-width*gap)<1e-7,"the complete portal width is sealed");
        require(faces.stream().allMatch(f->f.endCap()&&f.material().equals("minecraft:dirt")),"soil sides use side UV and dirt rather than vertical grass tops");
        require(faces.stream().allMatch(f->Math.abs((f.b().x()-f.a().x())*(f.c().z()-f.a().z())-(f.b().z()-f.a().z())*(f.c().x()-f.a().x()))<1e-8),"there are no hidden horizontal fill sheets");
        require(faces.stream().flatMap(f->List.of(f.a(),f.b(),f.c()).stream()).allMatch(p->p.y()>=roof-1e-7&&p.y()<=72+1e-7),"the seal stays strictly above the real concrete crown and below intact terrain");
        require(faces.size()<160,"the contact scales with exposed perimeter rather than roof area");
        require(TunnelRoofContact.generate(box,(x,z,l,h)->null,List.of()).isEmpty(),"an exposed roof or removed overburden must not acquire floating soil");
        require(TunnelRoofContact.generate(box,(x,z,l,h)->new TunnelRoofContact.Cover(Math.ceil(h)+2,"minecraft:stone"),List.of()).isEmpty(),"a genuine air gap above a roof must not be filled by reaching a distant ceiling");

        var middle=TunnelRoofContact.generate(box,(x,z,l,h)->x>=8?new TunnelRoofContact.Cover(72,"minecraft:stone"):null,List.of());
        require(Math.abs(area(middle.stream().filter(f->atX(f,8)).toList())-width*gap)<1e-7,"a voxel overhang beginning inside the roof is closed at its own edge");
        require(middle.stream().flatMap(f->List.of(f.a(),f.b(),f.c()).stream()).allMatch(p->p.x()>=8-1e-7),"the soil contact does not extend beyond the surviving overburden");

        for(var f:middle)if(atX(f,8)){
            var p=TunnelRoofContact.exposedSample(f);
            require(Math.floor(p.x())==7&&Math.floor(p.y())==71,"roof contact sampled the opaque overburden");
        }
        var next=shell(RoadCurve.line(new Point3(16,64.2,0),new Point3(32,64.2,0)),RoadGraph.Structure.TUNNEL,true);
        TunnelRoofContact.Terrain earth=(x,z,l,h)->new TunnelRoofContact.Cover(Math.ceil(h-1e-7),"minecraft:dirt");
        var joined=TunnelRoofContact.generate(box,earth,List.of(next));
        require(joined.stream().noneMatch(f->atX(f,16)),"connected tunnel sections must not duplicate an internal soil end cap");
        var reverseJoined=TunnelRoofContact.generate(next,earth,List.of(box));
        require(reverseJoined.stream().noneMatch(f->atX(f,16)),"neither side of a shared roof endpoint leaves an internal end cap");
        var offset=shell(RoadCurve.line(new Point3(16,64.2,.2),new Point3(32,64.2,.2)),RoadGraph.Structure.TUNNEL,true);
        var partial=TunnelRoofContact.generate(box,earth,List.of(offset));
        require(Math.abs(area(partial.stream().filter(f->atX(f,16)).toList())-.2*gap)<1e-7,
                "a peer covering only part of a grid interval must leave exactly the exposed 0.2 m contact");
        var offsetBack=TunnelRoofContact.generate(offset,earth,List.of(box));
        require(Math.abs(area(offsetBack.stream().filter(f->atX(f,16)).toList())-.2*gap)<1e-7,
                "partial shared-roof clipping works from both sides of an offset junction");
        var negative=shell(RoadCurve.line(new Point3(-20.25,64.2,-3.5),new Point3(-4.25,64.2,-3.5)),RoadGraph.Structure.TUNNEL,true);
        var angledPeer=shell(RoadCurve.line(new Point3(-4.25,64.2,-3.5),new Point3(11.75,64.2,12.5)),RoadGraph.Structure.TUNNEL,true);
        var angledJoin=TunnelRoofContact.generate(negative,earth,List.of(angledPeer));
        require(Math.abs(area(angledJoin.stream().filter(f->atX(f,-4.25)).toList())-width*.5*gap)<1e-6,
                "a diagonal peer beginning within a negative-coordinate voxel masks exactly half of the portal contact");
        var upper=shell(RoadCurve.line(new Point3(16,80.2,0),new Point3(32,80.2,0)),RoadGraph.Structure.TUNNEL,true);
        require(TunnelRoofContact.generate(box,earth,List.of(upper)).stream().anyMatch(f->atX(f,16)),"a different tunnel level must not hide the lower portal contact");

        for(boolean pieces:new boolean[]{false,true})for(var type:List.of(RoadGraph.Structure.TUNNEL,RoadGraph.Structure.ARCH_TUNNEL,RoadGraph.Structure.ROUND_TUNNEL)){
            for(var curve:List.of(straight,RoadCurve.line(straight.end(),straight.start()),
                    RoadCurve.line(new Point3(-13.25,64.2,-7.5),new Point3(5.75,65.4,2.75)),
                    new RoadCurve(new Point3(.2,64.2,.3),new Point3(12,64.4,0),new Point3(22,64.8,8),new Point3(24.2,65.2,18.3)))){
                var model=shell(curve,type,pieces);var mesh=full(model);
                require(!mesh.isEmpty(),"covered reversed, sloping, diagonal and curved roofs retain their contact: "+type);
                require(mesh.stream().allMatch(f->area(f)>1e-10),"contact has no degenerate triangles: "+type);
                require(mesh.stream().flatMap(f->List.of(f.a(),f.b(),f.c()).stream()).allMatch(p->Double.isFinite(p.x()+p.y()+p.z())),"contact coordinates stay finite: "+type);
                require(mesh.size()<1200,"arched and sloped contacts remain a bounded outer skin: "+type);
            }
        }
        var segmented=full(shell(straight,RoadGraph.Structure.TUNNEL,true));
        require(Math.abs(area(segmented)-area(faces))<1e-7,"metre-long surveyed roof panels do not add internal soil partitions");
        return checks;
    }
    public static void main(String[] args){System.out.println("Tunnel roof contact checks: "+run());}
    private TunnelRoofContactVerification(){}
}
