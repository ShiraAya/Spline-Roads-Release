package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Compare movement contacts to the unchanged fix13 clipping oracle, including large coordinates. */
public final class CollisionRasterVerification {
    private static int checks;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static List<AABB> original(Collection<RoadEnvelope.Deck> faces,int x,int z){
        var result=new ArrayList<AABB>();
        for(var face:faces){
            double thickness=Math.max(1./4096,face.thickness());
            if(face.flatOverColumn(x,z)){double top=face.a().y();result.add(Shapes.box(x,top-thickness,z,x+1,top,z+1).bounds());continue;}
            if(face.heights(x,z,x+1,z+1)==null)continue;
            int n=Math.max(face.a().y(),Math.max(face.b().y(),face.c().y()))-Math.min(face.a().y(),Math.min(face.b().y(),face.c().y()))>1e-5?8:4;
            for(int j=0;j<n;j++){
                double z0=z+(double)j/n,z1=z+(j+1.)/n;int begin=0;double[] span=null;
                for(int i=0;i<=n;i++){
                    var next=i==n?null:face.heights(x+(double)i/n,z0,x+(i+1.)/n,z1);
                    if(Arrays.equals(span,next))continue;
                    if(span!=null)result.add(Shapes.box(x+(double)begin/n,span[0]-thickness,z0,x+(double)i/n,span[1],z1).bounds());
                    begin=i;span=next;
                }
            }
        }
        return result;
    }
    private static void clipping(){
        var random=new Random(2026120614L);var clip=new CollisionColumnRaster.Clip();
        for(int i=0;i<800;i++){
            double shift=i%5==0?29_900_000:i%5==1?-29_900_000:0;
            double x=shift+random.nextDouble()*80-40,z=-shift+random.nextDouble()*80-40;
            double y=random.nextDouble()*330-60;
            var a=new Point3(x,y,z);
            var b=new Point3(x+(random.nextDouble()-.5)*16,i%4==0?y:y+(random.nextDouble()-.5)*8,z+(random.nextDouble()-.5)*16);
            var c=new Point3(x+(random.nextDouble()-.5)*16,i%4==0?y:y+(random.nextDouble()-.5)*8,z+(random.nextDouble()-.5)*16);
            var face=new RoadEnvelope.Deck(a,b,c,5,0,i%7==0?2:.35);clip.face(face);
            for(int cell=0;cell<12;cell++){
                double xx=x+(random.nextDouble()-.5)*12,zz=z+(random.nextDouble()-.5)*12;
                double size=cell%2==0?.125:1;
                var expected=face.heights(xx,zz,xx+size,zz+size);
                boolean found=clip.heights(xx,zz,xx+size,zz+size);
                check(found==(expected!=null),"rectangle coverage differs at fixture "+i+" cell "+cell);
                if(found)check(Double.doubleToLongBits(clip.low)==Double.doubleToLongBits(expected[0])
                        &&Double.doubleToLongBits(clip.high)==Double.doubleToLongBits(expected[1]),"height arithmetic differs at fixture "+i);
            }
            int cx=(int)Math.floor((a.x()+b.x()+c.x())/3),cz=(int)Math.floor((a.z()+b.z()+c.z())/3);
            var expected=original(List.of(face),cx,cz);
            var actual=CollisionColumnRaster.shapes(List.of(face),cx,cz).stream().map(VoxelShape::bounds).toList();
            check(actual.equals(expected),"full raster changed contact order or precision at fixture "+i);
        }
        var cases=List.of(
                new RoadEnvelope.Deck(new Point3(-1,64,0),new Point3(1,64,0),new Point3(0,64,1),5,0),
                new RoadEnvelope.Deck(new Point3(0,64,0),new Point3(1,65,0),new Point3(2,66,0),5,0),
                new RoadEnvelope.Deck(new Point3(-1,64,0),new Point3(1,64.000001,0),new Point3(0,64,1),5,0));
        for(var face:cases)for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)
            check(original(List.of(face),x,z).equals(CollisionColumnRaster.shapes(List.of(face),x,z).stream().map(VoxelShape::bounds).toList()),
                    "edge-only, degenerate or shallow contact changed");
    }
    private static void contactIndex(){
        var random=new Random(141413L);var faces=new ArrayList<RoadEnvelope.Deck>();
        for(int i=0;i<80;i++){
            double x=random.nextDouble()*64-32,z=random.nextDouble()*64-32;
            var face=new RoadEnvelope.Deck(new Point3(x,64,z),new Point3(x+random.nextDouble()*8,66,z+random.nextDouble()*8),
                    new Point3(x+random.nextDouble()*8,68,z+random.nextDouble()*8),0,i);
            faces.add(face);if(i%5==0)faces.add(face);
        }
        faces.add(new RoadEnvelope.Deck(new Point3(-1.5,64,0),new Point3(-1.5,66,4),new Point3(-1.5,68,7),0,100));
        var expected=new HashMap<Footprint.Cell,List<RoadEnvelope.Deck>>();
        for(var face:faces)Footprint.forEachCell(new Footprint.Triangle(face.a(),face.b(),face.c()),16384,
                cell->expected.computeIfAbsent(cell,key->new ArrayList<>()).add(face));
        var index=new CollisionFaceIndex(faces);
        for(int x=-40;x<=44;x++)for(int z=-40;z<=44;z++){
            var cell=new Footprint.Cell(x,z);var actual=index.at(cell);var reference=expected.getOrDefault(cell,List.of());
            check(actual.size()==reference.size(),"roadside index changed coverage or duplicate count at "+cell);
            for(int i=0;i<actual.size();i++)check(actual.get(i)==reference.get(i),"roadside index changed exact face order at "+cell);
        }
        for(var face:faces)for(int budget:new int[]{-1,0,1,4,16,256}){
            var tri=new Footprint.Triangle(face.a(),face.b(),face.c());boolean original=false,indexed=false;
            try{Footprint.forEachCell(tri,budget,cell->{});}catch(Footprint.BudgetExceeded ignored){original=true;}
            try{Footprint.validateBudget(tri,budget);}catch(Footprint.BudgetExceeded ignored){indexed=true;}
            check(original==indexed,"roadside lookup changed the resource budget");
        }
        var huge=new RoadEnvelope.Deck(new Point3(0,64,0),new Point3(40000,64,0),new Point3(0,64,40000),0,1);
        boolean rejected=false;try{new CollisionFaceIndex(List.of(huge));}catch(Footprint.BudgetExceeded ignored){rejected=true;}
        check(rejected,"roadside index accepted an over-budget face");
    }
    private static final BoundaryMesh.Policy OFF=new BoundaryMesh.Policy(BoundaryMesh.Mode.PROTECT,0,0,"");
    static RoadGraph.Segment road(double height){
        var a=new RoadGraph.Node(new UUID(0,141),new Point3(-320.5,height,-32.5));
        var b=new RoadGraph.Node(new UUID(0,142),new Point3(-32.5,height+10,-16.5));
        var curve=new RoadCurve(a.position(),new Point3(-220,height+3,48),new Point3(-120,height+7,-80),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(new UUID(0,143),new UUID(0,144),a.id(),b.id(),curve.out(),curve.in(),
                CrossSection.TWO_LANE.withLighting(StreetLights.Config.OFF),5,RoadGraph.Structure.ELEVATED,RoadGraph.RailPath.NONE,OFF,OFF));
    }
    private static void lazyColumns(){
        var road=road(64);var path=road.ribbon();var index=new SpatialRoads();index.install(road);
        for(double meter=4;meter<path.length()-4;meter+=2){
            var p=path.station(meter).center();
            check(index.collisionShapes(null,new AABB(p.x()-.3,150,p.z()-.3,p.x()+.3,151.8,p.z()+.3)).isEmpty(),"high flight must be clear");
        }
        check(index.rasterizedCollisionColumns()==0,"high flight eagerly rasterized road contacts");
        var p=path.station(path.length()/2).center();
        var contact=new AABB(p.x()-.3,p.y()-.1,p.z()-.3,p.x()+.3,p.y()+1.8,p.z()+.3);
        check(!index.collisionShapes(null,contact).isEmpty(),"landing after high flight must immediately see road collision");
        check(index.rasterizedCollisionColumns()>0,"real landing must compute its local collision");
        index.install(road(84));
        check(index.collisionShapes(null,contact).isEmpty(),"editing after broad-phase cache must remove the old contact");
        check(!index.collisionShapes(null,contact.move(0,20,0)).isEmpty(),"edited road must be available on first contact");
        index.remove(road.edge().id());
        check(index.collisionShapes(null,contact.move(0,20,0)).isEmpty(),"removed road left a collision");
    }
    public static int run(){checks=0;clipping();contactIndex();lazyColumns();System.out.println("Collision raster checks: "+checks);return checks;}
    public static void main(String[] args){run();}
}
