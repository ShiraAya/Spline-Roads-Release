package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Compare streaming coverage with the frozen pre-streaming enumerator. */
public final class FootprintStreamingVerification {
    private static int checks;
    private static void require(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static boolean exceeds(Runnable action){
        try{action.run();return false;}catch(Footprint.BudgetExceeded expected){return true;}
    }
    private static Point3 at(double x,double z,double world,double angle,double y){
        return new Point3(world+Math.cos(angle)*x-Math.sin(angle)*z,y,-world+Math.sin(angle)*x+Math.cos(angle)*z);
    }
    private static Footprint.Triangle triangle(double world,double angle,double x,double z,double length,double width){
        return new Footprint.Triangle(at(x,z,world,angle,-63),at(x+length,z,world,angle,80),at(x,z+width,world,angle,-12));
    }
    private static void compare(String label,Footprint.Triangle tri,int budget,Set<Footprint.Cell> initial){
        var expected=new HashSet<>(initial);var actual=new HashSet<>(initial);
        boolean oldFailure=exceeds(()->referenceVisit(tri,expected,budget));
        boolean setFailure=exceeds(()->Footprint.visit(tri,actual,budget));
        require(setFailure==oldFailure,label+" set budget differs: "+tri+" budget="+budget);
        require(actual.equals(expected),label+" existing-set contents differ, including failed additions: "+tri+" budget="+budget);

        var ordered=new LinkedHashSet<Footprint.Cell>();var emitted=new ArrayList<Footprint.Cell>();
        boolean freshFailure=exceeds(()->referenceVisit(tri,ordered,budget));
        boolean streamFailure=exceeds(()->Footprint.forEachCell(tri,budget,emitted::add));
        require(streamFailure==freshFailure,label+" per-face budget differs: "+tri+" budget="+budget);
        // The old set contains the first over-budget addition. The streaming API
        // documents that this final cell is not delivered to its callback.
        var expectedOrder=new ArrayList<>(ordered);
        if(freshFailure&&expectedOrder.size()>Math.max(0,budget))expectedOrder.remove(expectedOrder.size()-1);
        require(emitted.equals(expectedOrder),label+" row/column enumeration differs: "+tri+" budget="+budget);
        require(new HashSet<>(emitted).size()==emitted.size(),label+" emitted a cell twice: "+tri);
    }
    private static void boundariesAndBudgets(){
        for(double world:new double[]{-30000000,-16,-1,0,16,30000000})
            for(double angle:new double[]{0,.17,Math.PI/4,Math.PI/2})
                for(double offset:new double[]{-1e-7,-Math.ulp(Math.max(1,Math.abs(world))),0,Math.ulp(Math.max(1,Math.abs(world))),1e-7}){
                    var tri=triangle(world,angle,offset,-offset,18,31);
                    for(int budget:new int[]{-1,0,8,64,1024})compare("grid boundary",tri,budget,Set.of(new Footprint.Cell(-40000000,17)));
                    compare("reversed winding",new Footprint.Triangle(tri.a(),tri.c(),tri.b()),1024,Set.of());
                }
        for(var tri:List.of(triangle(0,0,0,0,0,8),triangle(0,0,0,0,8,0),
                new Footprint.Triangle(new Point3(0,0,0),new Point3(0,10,0),new Point3(4,0,5)),
                new Footprint.Triangle(new Point3(-16,1,-16),new Point3(0,2,0),new Point3(16,3,16)),
                triangle(-16,.3,0,0,128,1e-8),triangle(0,.37,0,0,96,3),triangle(0,0,0,0,160,160))){
            for(int budget:new int[]{0,1,16,256,16384})compare("degenerate/thin/clipped rows",tri,budget,Set.of());
        }
        var tri=triangle(0,0,0,0,4,4);var occupied=new HashSet<Footprint.Cell>();referenceVisit(tri,occupied,100);
        occupied.add(new Footprint.Cell(200,200));
        require(occupied.size()>4,"overfull-existing fixture did not exceed budget");
        compare("all cells already present, union may already exceed budget",tri,4,occupied);
        var withNew=new HashSet<>(occupied);withNew.remove(new Footprint.Cell(0,0));
        compare("first genuinely new cell must fail an overfull union",tri,4,withNew);
    }
    private static void randomTriangles(){
        var random=new Random(0x51ce11L);
        for(int sample=0;sample<160;sample++){
            double world=switch(sample%3){case 0->-30000000;case 1->30000000;default->0;};
            double angle=random.nextDouble()*Math.PI*2;
            var tri=new Footprint.Triangle(at(random.nextDouble()*80-40,random.nextDouble()*80-40,world,angle,random.nextDouble()*100),
                    at(random.nextDouble()*80-40,random.nextDouble()*80-40,world,angle,random.nextDouble()*100),
                    at(random.nextDouble()*80-40,random.nextDouble()*80-40,world,angle,random.nextDouble()*100));
            for(int budget:new int[]{1,32,128,8192})compare("seed=0x51ce11 sample="+sample,tri,budget,Set.of());
        }
    }
    private static Map<Footprint.Cell,List<RoadEnvelope.Deck>> referenceMap(List<RoadEnvelope.Deck> faces,int budget){
        var map=new HashMap<Footprint.Cell,List<RoadEnvelope.Deck>>();
        for(var face:faces){
            var covered=new HashSet<Footprint.Cell>();referenceVisit(new Footprint.Triangle(face.a(),face.b(),face.c()),covered,budget);
            for(var cell:covered)map.computeIfAbsent(cell,key->new ArrayList<>()).add(face);
        }
        return map;
    }
    private static void orderedMap(Map<Footprint.Cell,List<RoadEnvelope.Deck>> expected,Map<Footprint.Cell,List<RoadEnvelope.Deck>> actual,String label){
        require(actual.keySet().equals(expected.keySet()),label+" covered keys differ");
        for(var entry:expected.entrySet()){
            var got=actual.get(entry.getKey());var want=entry.getValue();
            require(got.size()==want.size(),label+" occurrence count differs at "+entry.getKey());
            for(int i=0;i<want.size();i++)require(got.get(i)==want.get(i),label+" face identity/order differs at "+entry.getKey()+" occurrence="+i);
        }
    }
    private static void repeatedFaces(){
        var tri=triangle(-16,.37,0,0,18,31);
        var first=new RoadEnvelope.Deck(tri.a(),tri.b(),tri.c(),5,3,.4);
        var equal=new RoadEnvelope.Deck(tri.a(),tri.b(),tri.c(),5,3,.4);
        var slope=new RoadEnvelope.Deck(tri.a().add(new Point3(0,2,0)),tri.b(),tri.c(),0,4,2);
        var faces=List.of(first,slope,first,equal,slope);
        var expected=referenceMap(faces,1024);var actual=new HashMap<Footprint.Cell,List<RoadEnvelope.Deck>>();
        for(var face:faces)Footprint.forEachCell(new Footprint.Triangle(face.a(),face.b(),face.c()),1024,
                cell->actual.computeIfAbsent(cell,key->new ArrayList<>()).add(face));
        orderedMap(expected,actual,"duplicate identities and equal distinct faces");

        var separate=new ArrayList<RoadEnvelope.Deck>();
        for(int i=0;i<4;i++){var t=triangle(0,0,i*4+.1,.1,.5,.5);separate.add(new RoadEnvelope.Deck(t.a(),t.b(),t.c(),0,i));}
        var union=new HashMap<Footprint.Cell,List<RoadEnvelope.Deck>>();
        for(var face:separate)Footprint.forEachCell(new Footprint.Triangle(face.a(),face.b(),face.c()),1,
                cell->union.computeIfAbsent(cell,key->new ArrayList<>()).add(face));
        require(union.size()==4,"streaming per-face budget became a global map limit");
        orderedMap(referenceMap(separate,1),union,"independent per-face budgets");
    }
    private static void productionCoverage(){
        int fixture=0;
        for(double world:new double[]{-30000000,-16,0,30000000})for(double angle:new double[]{0,.37}){
            var start=new RoadGraph.Node(new UUID(0,++fixture),at(0,0,world,angle,64));
            var end=new RoadGraph.Node(new UUID(0,++fixture),at(48,0,world,angle,64));var curve=RoadCurve.line(start.position(),end.position());
            var profile=StandardSections.divided(6,CrossSection.RoadClass.ORDINARY,"green");
            var edge=new RoadGraph.Edge(new UUID(0,++fixture),new UUID(0,900),start.id(),end.id(),curve.out(),curve.in(),profile,5);
            var road=new RoadGraph.Segment(start,end,edge);var lights=StreetLights.candidates(road,0,0);
            require(!lights.isEmpty(),"production fixture needs a central light");
            var duplicate=new ArrayList<>(lights);duplicate.add(lights.get(0));
            road=new RoadGraph.Segment(start,end,edge.withStreetLights(duplicate));
            var geometry=SpatialRoads.Geometry.of(road);var expected=referenceMap(geometry.fittings(),16384);
            orderedMap(expected,geometry.fixtureCells(),"Geometry.build world="+world+" angle="+angle);
            var union=new HashSet<Footprint.Cell>();referenceRibbon(geometry.ribbon(),profile.width(),union,16384);
            union.addAll(expected.keySet());require(geometry.cells().equals(union),"Geometry.build changed road/fixture cell union");
            try(var spatial=new SpatialRoads()){
                spatial.install(road);var contacts=spatial.roadsideContacts(edge.id());
                require(!contacts.isEmpty(),"production roadside fixture is empty");
                var expectedRoadside=referenceMap(contacts,16384);var actualRoadside=new HashMap<Footprint.Cell,List<RoadEnvelope.Deck>>();
                int minX=Integer.MAX_VALUE,minZ=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,maxZ=Integer.MIN_VALUE;
                for(var cell:expectedRoadside.keySet()){minX=Math.min(minX,cell.x());minZ=Math.min(minZ,cell.z());maxX=Math.max(maxX,cell.x());maxZ=Math.max(maxZ,cell.z());}
                for(int x=minX-1;x<=maxX+1;x++)for(int z=minZ-1;z<=maxZ+1;z++){
                    var cell=new Footprint.Cell(x,z);var found=spatial.roadsideCell(edge.id(),cell);
                    if(!found.isEmpty())actualRoadside.put(cell,found);
                }
                orderedMap(expectedRoadside,actualRoadside,"SpatialRoads.roadside world="+world+" angle="+angle);
            }
        }
    }

    // Frozen old enumeration, including the old set's partial state on failure.
    // It does not call either production visit/scan or Triangle.overlapsCell.
    private static void referenceVisit(Footprint.Triangle tri,Set<Footprint.Cell> cells,int budget){
        var a=tri.a();var b=tri.b();var c=tri.c();
        int minX=(int)Math.floor(Math.min(a.x(),Math.min(b.x(),c.x()))),maxX=(int)Math.ceil(Math.max(a.x(),Math.max(b.x(),c.x())));
        int minZ=(int)Math.floor(Math.min(a.z(),Math.min(b.z(),c.z()))),maxZ=(int)Math.ceil(Math.max(a.z(),Math.max(b.z(),c.z())));
        long width=(long)maxX-minX,height=(long)maxZ-minZ;
        if(width==0||height==0||sameXZ(a,b)||sameXZ(b,c)||sameXZ(c,a))return;
        if(width>budget||height>budget)throw new Footprint.BudgetExceeded();
        boolean clipRows=width*height>256&&width>4&&height>4;double[] span=new double[2];
        for(int z=minZ;z<maxZ;z++){
            int from=minX,to=maxX;
            if(clipRows){
                span[0]=Double.POSITIVE_INFINITY;span[1]=Double.NEGATIVE_INFINITY;
                edgeSpan(a,b,z,span);edgeSpan(b,c,z,span);edgeSpan(c,a,z,span);
                from=Math.max(minX,(int)Math.floor(span[0])-1);to=Math.min(maxX,(int)Math.ceil(span[1])+1);
            }
            for(int x=from;x<to;x++)if(crosses(tri,a,b,x,z)&&crosses(tri,b,c,x,z)&&crosses(tri,c,a,x,z)
                    &&cells.add(new Footprint.Cell(x,z))&&cells.size()>budget)throw new Footprint.BudgetExceeded();
        }
    }
    private static boolean crosses(Footprint.Triangle tri,Point3 p,Point3 q,int x,int z){
        double nx=p.z()-q.z(),nz=q.x()-p.x();double reach=(Math.abs(nx)+Math.abs(nz))*.5;
        double center=nx*(x+.5-p.x())+nz*(z+.5-p.z());
        double va=nx*(tri.a().x()-p.x())+nz*(tri.a().z()-p.z());
        double vb=nx*(tri.b().x()-p.x())+nz*(tri.b().z()-p.z());
        double vc=nx*(tri.c().x()-p.x())+nz*(tri.c().z()-p.z());
        return center+reach>Math.min(va,Math.min(vb,vc))&&center-reach<Math.max(va,Math.max(vb,vc));
    }
    private static boolean sameXZ(Point3 a,Point3 b){return a.x()==b.x()&&a.z()==b.z();}
    private static void edgeSpan(Point3 a,Point3 b,int row,double[] span){
        if(a.z()>b.z()){var swap=a;a=b;b=swap;}
        if(b.z()<row||a.z()>row+1)return;
        double x0=a.x(),x1=b.x();
        if(a.z()<row||b.z()>row+1){
            double dx=b.x()-a.x(),dz=b.z()-a.z();
            if(a.z()<row)x0=a.x()+dx*((row-a.z())/dz);
            if(b.z()>row+1)x1=a.x()+dx*((row+1-a.z())/dz);
        }
        span[0]=Math.min(span[0],Math.min(x0,x1));span[1]=Math.max(span[1],Math.max(x0,x1));
    }
    private static void referenceRibbon(RoadRibbon ribbon,double width,Set<Footprint.Cell> cells,int budget){
        var stations=ribbon.stations();
        for(int i=1;i<stations.size();i++){
            var before=stations.get(i-1);var after=stations.get(i);int steps=Math.max(1,(int)Math.ceil(before.center().distance(after.center())/8));
            if(steps>budget)throw new Footprint.BudgetExceeded();
            var l0=before.at(-width/2);var r0=before.at(width/2);var l1=after.at(-width/2);var r1=after.at(width/2);
            for(int j=1;j<=steps;j++){
                double t0=(double)(j-1)/steps,t1=(double)j/steps;
                var left=l0.mix(l1,t0);var right=r0.mix(r1,t0);var nextLeft=l0.mix(l1,t1);var nextRight=r0.mix(r1,t1);
                referenceVisit(new Footprint.Triangle(left,right,nextRight),cells,budget);referenceVisit(new Footprint.Triangle(left,nextRight,nextLeft),cells,budget);
            }
        }
    }
    public static int run(){
        checks=0;boundariesAndBudgets();randomTriangles();repeatedFaces();productionCoverage();
        System.out.println("Footprint streaming: "+checks+" coverage/budget/ordered-map checks passed");return checks;
    }
    public static void main(String[] args){run();}
    private FootprintStreamingVerification(){}
}
