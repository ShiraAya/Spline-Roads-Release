package com.sora.splineroads.graph;

import java.util.List;

/** Regressions for block steps, shorelines and the outside of retaining walls. */
public final class BoundaryTerrainVerification {
    private static final BoundaryMesh.Policy OFF=new BoundaryMesh.Policy(BoundaryMesh.Mode.PROTECT,2,2,"");
    private static void check(boolean condition,String message){if(!condition)throw new AssertionError(message);}
    private static RoadCut.Layout wall(RoadRibbon path){
        return new RoadCut.Layout(true,List.of(new RoadCut.Span(0,path.length(),6,6,6,false)));
    }
    private static List<BoundaryMesh.Face> wall(RoadRibbon path,BoundaryMesh.Terrain terrain){
        return BoundaryMesh.generate(path,4,RoadGraph.Structure.OPEN_CUT,OFF,BoundaryMesh.Policy.AUTO,terrain,List.of(),0,0,wall(path));
    }
    private static boolean level(BoundaryMesh.Face face){
        return Math.abs(face.a().y()-face.b().y())<1e-6&&Math.abs(face.a().y()-face.c().y())<1e-6;
    }
    private static void naturalVergeFinish(){
        for(int side:new int[]{-1,1})for(boolean backfill:new boolean[]{false,true}){
            var path=RoadRibbon.of(RoadCurve.line(new Point3(0,5,side*.36),new Point3(8,5,side*.36)));
            String inner=backfill?"minecraft:dirt":"minecraft:stone";
            String outer=backfill?"minecraft:grass_block":"minecraft:sand";
            String finish=backfill?outer:inner;
            var faces=BoundaryMesh.generate(path,4,RoadGraph.Structure.GROUND,
                    side<0?BoundaryMesh.Policy.AUTO:OFF,side>0?BoundaryMesh.Policy.AUTO:OFF,
                    (x,z,y,h)->new BoundaryMesh.Ground(5,side*(z+.5)<3?inner:outer),List.of(),.25,.25);
            check(!faces.isEmpty()&&faces.stream().allMatch(f->f.material().equals(finish)),
                    backfill?"equal-height backfill must recover the neighboring grass finish":"an equal-height sand bank must not repaint the natural stone verge");
            check(faces.stream().flatMap(f->List.of(f.a(),f.b(),f.c()).stream()).allMatch(p->side*p.z()<=3+1e-7),
                    "preserving the verge finish must not extend its geometry beyond the nearest bank");
        }
    }
    private static int obliqueContacts(){
        int checked=0;
        for(double angle:new double[]{.41,-.57,1.06,2.48,3.94,0})for(int side:new int[]{-1,1}){
            var origin=new Point3(.22,64,.37);
            var axis=new Point3(Math.cos(angle),0,Math.sin(angle));
            var normal=new Point3(-axis.z(),0,axis.x()).mul(side);
            var path=RoadRibbon.of(RoadCurve.line(origin,origin.add(axis.mul(22))));
            var edge=origin.add(normal.mul(2+RoadCut.WALL_WIDTH));
            // A wall removes every block whose footprint intersects it, even at a corner.
            java.util.function.BiPredicate<Integer,Integer> intact=(x,z)->
                    (x+(normal.x()<0?1:0)-edge.x())*normal.x()+(z+(normal.z()<0?1:0)-edge.z())*normal.z()>=-1e-7;
            var faces=BoundaryMesh.generate(path,4,RoadGraph.Structure.OPEN_CUT,
                    side<0?BoundaryMesh.Policy.AUTO:OFF,side>0?BoundaryMesh.Policy.AUTO:OFF,
                    (x,z,y,h)->intact.test(x,z)?new BoundaryMesh.Ground(66+Math.floorMod(x+z,3),"minecraft:grass_block"):
                            new BoundaryMesh.Ground(63,"minecraft:dirt"),List.of(),0,0,wall(path));
            var cells=new java.util.HashMap<Footprint.Cell,List<RoadEnvelope.Deck>>();
            for(var face:faces){
                for(var point:List.of(face.a(),face.b(),face.c())){
                    var offset=point.sub(edge);
                    check(offset.x()*normal.x()+offset.z()*normal.z()>=-1e-6,"wall fill entered the carriageway");
                }
                if(!face.endCap()&&face.a().y()>=66)
                    cells.computeIfAbsent(new Footprint.Cell(face.cellX(),face.cellZ()),key->new java.util.ArrayList<>())
                            .add(new RoadEnvelope.Deck(face.a(),face.b(),face.c(),0,0,0));
            }
            for(int i=0;i<400;i++)for(int j=0;j<30;j++){
                var at=edge.add(axis.mul(1.021+.05*i)).add(normal.mul(.015+.05*j));
                var key=new Footprint.Cell((int)Math.floor(at.x()),(int)Math.floor(at.z()));
                if(intact.test(key.x(),key.z()))continue;
                check(cells.getOrDefault(key,List.of()).stream().anyMatch(f->f.containsXZ(at)),"hole behind the wall at "+at);
                checked++;
            }
        }
        return checked;
    }
    private static int transverse(){
        int checks=0;
        for(boolean portal:new boolean[]{true,false})for(boolean start:new boolean[]{true,false}){
            var path=RoadRibbon.of(RoadCurve.line(new Point3(.31,64,.76),new Point3(26.31,64,12.76)));
            var row=path.station(start?0:path.length());
            double width=17,half=width/2+(portal?RoadCut.WALL_WIDTH:0);
            var cut=portal?new RoadCut.Layout(true,List.of(new RoadCut.Span(0,path.length(),6,6,6,true))):RoadCut.Layout.NONE;
            double x=(start?-1:1)*row.rightZ(),z=(start?1:-1)*row.rightX();
            BoundaryMesh.Terrain bank=(i,j,y,h)->(i+(x<0?1:0)-row.center().x())*x+(j+(z<0?1:0)-row.center().z())*z>=0
                    ?new BoundaryMesh.Ground(64,"minecraft:grass_block"):new BoundaryMesh.Ground(63,"minecraft:dirt");
            var faces=BoundaryMesh.exposedEnd(path,width,start,cut,bank,RoadEnvelope.decks(path,
                    StandardSections.divided(4,CrossSection.RoadClass.ORDINARY,"yellow"),5));
            for(int i=0;i<=400;i++){
                var p=row.at(half*(i/200d-1)).add(new Point3(x*1e-4,0,z*1e-4));
                if(bank.find((int)Math.floor(p.x()),(int)Math.floor(p.z()),64,1).y()==64)continue;
                check(faces.stream().anyMatch(f->new RoadEnvelope.Deck(f.a(),f.b(),f.c(),0,0,0).containsXZ(p)),
                        "bare corner at "+p);
                checks++;
            }
            for(var f:faces)for(var p:List.of(f.a(),f.b(),f.c()))
                check(p.y()<=64&&(p.x()-row.center().x())*x+(p.z()-row.center().z())*z>=-1e-7,"fill entered portal");
            check(BoundaryMesh.exposedEnd(path,width,start,cut,(i,j,y,h)->null,List.of()).isEmpty(),"filled unsupported air");
            var low=RoadRibbon.of(RoadCurve.line(new Point3(.31,63.875,.76),new Point3(26.31,63.875,12.76)));
            var patch=BoundaryMesh.exposedEnd(low,width,start,cut,bank,List.of());
            check(!patch.isEmpty(),"missing recessed road edge");
            for(double offset:new double[]{-half,half}){
                var corner=low.station(start?0:low.length()).at(offset);
                check(patch.stream().flatMap(f->List.of(f.a(),f.b(),f.c()).stream()).anyMatch(p->p.distance(corner)<1e-6),
                        "end patch skipped a corner");
            }
            for(var f:patch)for(var p:List.of(f.a(),f.b(),f.c())){
                double distance=(p.x()-row.center().x())*x+(p.z()-row.center().z())*z;
                double offset=(p.x()-row.center().x())*row.rightX()+(p.z()-row.center().z())*row.rightZ();
                boolean onEdge=distance<1e-7&&Math.abs(offset)<=half+1e-6;
                check(Math.abs(p.y()-(onEdge?63.875:64))<1e-7,"end patch failed to meet bank or deck");
                checks++;
            }
        }
        // The end line stops in (-38,14). The long edge also cuts (-38,15),
        // leaving a small exterior triangle between its skirt and the grass.
        var first=new Point3(-34.34869042137,-60.125,7.15274594478);
        var axis=new Point3(Math.cos(.41),0,Math.sin(.41));
        var path=RoadRibbon.of(RoadCurve.line(first,first.add(axis.mul(58))));
        var sideCell=BoundaryMesh.exposedEnd(path,17,true,RoadCut.Layout.NONE,(x,z,y,h)->
                x==-38&&z==15?new BoundaryMesh.Ground(-61,"minecraft:dirt"):new BoundaryMesh.Ground(-60,"minecraft:grass_block"),List.of());
        check(sideCell.stream().anyMatch(f->new RoadEnvelope.Deck(f.a(),f.b(),f.c(),0,0,0).containsXZ(new Point3(-37.96,-60,15.11))),
                "end plane stopped before the adjacent side cell");
        check(sideCell.stream().allMatch(f->f.cellX()==-38&&f.cellZ()==15),"corner fill extended past the cut");
        return checks+2;
    }
    public static int run(){
        naturalVergeFinish();
        var path=RoadRibbon.of(RoadCurve.line(new Point3(.25,64,.25),new Point3(8.25,64,.25)));
        var stepped=wall(path,(x,z,y,h)->z>=4?new BoundaryMesh.Ground(66+Math.floorMod(x,4),"minecraft:grass_block"):
                new BoundaryMesh.Ground(64,"minecraft:dirt"));
        check(!stepped.isEmpty(),"retaining wall must still meet the natural bank");
        check(stepped.stream().filter(f->!f.endCap()).allMatch(BoundaryTerrainVerification::level),
                "distinct terrain steps must not be joined by stretched grass triangles");
        check(stepped.stream().anyMatch(f->f.endCap()&&f.material().equals("minecraft:dirt")),
                "the exposed terrace side must be closed with soil, not grass-top UV");
        check(stepped.stream().noneMatch(f->f.endCap()&&f.material().equals("minecraft:grass_block")),
                "a terrace riser must not use the grass top texture");
        check(stepped.size()<400,"step transitions must not produce progressively thinner slices");

        var nearest=wall(path,(x,z,y,h)->new BoundaryMesh.Ground(z>=5?70:z==4?66:64,"minecraft:sand"));
        check(!nearest.isEmpty()&&nearest.stream().allMatch(f->level(f)&&Math.abs(f.a().y()-66)<1e-6),
                "the wall must meet the first intact bank instead of the highest nearby terrace");
        check(nearest.stream().flatMap(f->List.of(f.a(),f.b(),f.c()).stream()).allMatch(p->p.z()<=4+1e-6),
                "a wall contact must stop at the intact block face");

        var beach=wall(path,(x,z,y,h)->z==4&&x<4?new BoundaryMesh.Ground(66,"minecraft:sand"):null);
        check(!beach.isEmpty(),"the supported part of a shoreline must remain connected");
        check(beach.stream().flatMap(f->List.of(f.a(),f.b(),f.c()).stream()).allMatch(p->p.x()<=4.0001&&p.z()<=4.0001),
                "a beach contact must end at its bank without extruding into the missing or water columns");

        var diagonal=RoadRibbon.of(RoadCurve.line(new Point3(.25,64,.25),new Point3(8.25,64,4.25)));
        var angled=wall(diagonal,(x,z,y,h)->z-.5*x>=4?new BoundaryMesh.Ground(66+Math.floorMod(x,3),"minecraft:grass_block"):null);
        check(!angled.isEmpty()&&angled.stream().filter(f->!f.endCap()).allMatch(BoundaryTerrainVerification::level),
                "oblique wall contacts must follow square terrain steps without diagonal height interpolation");
        check(angled.size()<600,"an oblique bank must keep a bounded mesh at cell corners");

        var arch=BoundaryMesh.generate(path,9,RoadGraph.Structure.ARCH_TUNNEL,OFF,BoundaryMesh.Policy.AUTO,
                (x,z,y,h)->new BoundaryMesh.Ground(z>=8?73:71,z>=8?"minecraft:grass_block":"minecraft:dirt"),
                List.of(),0,0,new RoadCut.Layout(true,List.of(new RoadCut.Span(0,path.length(),6,6,6,true))));
        var crownBank=arch.stream().filter(f->f.material().equals("minecraft:grass_block")).toList();
        check(!crownBank.isEmpty()&&crownBank.stream().flatMap(f->List.of(f.a(),f.b(),f.c()).stream())
                        .anyMatch(p->Math.abs(p.y()-73)<1e-6),
                "an arch must survey beyond its lowered outside soil column to the intact high grass bank");
        check(crownBank.stream().flatMap(f->List.of(f.a(),f.b(),f.c()).stream()).allMatch(p->p.z()<=8+1e-6),
                "the restored roof-bank connection must still stop at the bank without an apron overhang");

        var flushArch=BoundaryMesh.generate(path,9,RoadGraph.Structure.ARCH_TUNNEL,OFF,BoundaryMesh.Policy.AUTO,
                (x,z,y,h)->Math.abs(73-y)<=h+1e-6?new BoundaryMesh.Ground(73,"minecraft:grass_block"):null,
                List.of(),0,0,new RoadCut.Layout(true,List.of(new RoadCut.Span(0,path.length(),6,6,6,true))));
        check(!flushArch.isEmpty()&&flushArch.stream().anyMatch(f->!f.endCap()&&!level(f)),
                "an intact grass top in a roof-edge column must not discard its sloping crown-to-bank connection");

        var noBridge=BoundaryMesh.generate(path,4,RoadGraph.Structure.ELEVATED,BoundaryMesh.Policy.AUTO,BoundaryMesh.Policy.AUTO,
                (x,z,y,h)->new BoundaryMesh.Ground(64,"minecraft:grass_block"),List.of());
        check(noBridge.isEmpty(),"the boundary fix must preserve open space under bridges");
        return 23+obliqueContacts()+transverse();
    }
    public static void main(String[] args){System.out.println("Boundary terrain checks: "+run());}
    private BoundaryTerrainVerification(){}
}
