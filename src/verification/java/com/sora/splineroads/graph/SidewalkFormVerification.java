package com.sora.splineroads.graph;

import java.util.*;

/** Baked turn approaches must retain their concrete underside through the saved-form codec. */
public final class SidewalkFormVerification {
    private static void require(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static double normalY(RoadForm.Face face){
        var a=face.a();var b=face.b();var c=face.c();
        return (b.z()-a.z())*(c.x()-a.x())-(b.x()-a.x())*(c.z()-a.z());
    }
    public static int run(){
        int checks=0;
        for(double height:new double[]{-.25,0,.5,2})for(double grade:new double[]{-4,0,4})for(boolean reverse:new boolean[]{false,true})for(boolean landing:new boolean[]{false,true}){
            var walk=new CrossSection.Band("walk",CrossSection.Kind.WALK,CrossSection.Flow.NONE,3,height,"minecraft:stone_bricks");
            var bands=new ArrayList<>(CrossSection.TWO_LANE.bands());bands.add(0,walk);
            var profile=new CrossSection("walk_form",1,bands);
            var from=new Point3(0,64,0);var to=new Point3(24,64+grade,6);
            var a=new RoadGraph.Node(UUID.randomUUID(),reverse?to:from);
            var b=new RoadGraph.Node(UUID.randomUUID(),reverse?from:to);
            var curve=RoadCurve.line(a.position(),b.position());
            var edge=new RoadGraph.Edge(UUID.randomUUID(),UUID.randomUUID(),a.id(),b.id(),curve.out(),curve.in(),profile,5);
            var road=new RoadGraph.Segment(a,b,edge);var path=road.ribbon();
            if(landing&&height>0)path=path.withCrossingRange(profile,8,11,x->x< -profile.width()/2+3);
            var surface=new TurnSurface(a.position());
            surface.approach(road,path,-profile.width()/2,-profile.width()/2+3,0,path.length(),false,false,false,true,0,List.of());
            var rows=path.stations().stream().map(s->new RoadForm.Row(s.center().sub(a.position()),s.rightX(),s.rightZ(),profile.width())).toList();
            var form=new RoadForm(UUID.randomUUID(),RoadForm.Kind.CLASSIC_ARM,rows,surface.faces);
            var saved=RoadForm.decode(form.encode());
            require(saved.equals(form),"Sidewalk concrete faces changed during save/load");checks++;
            var top=saved.faces().stream().filter(f->f.layer()==RoadForm.Layer.WALK).toList();
            var bottom=saved.faces().stream().filter(f->f.layer()==RoadForm.Layer.WALL&&normalY(f)<-1e-8).toList();
            require(!bottom.isEmpty()&&bottom.stream().allMatch(f->f.material().isEmpty()),"Baked sidewalk floor and sides must share the wall render lift");checks++;
            require(Math.abs(top.stream().mapToDouble(f->Math.abs(normalY(f))).sum()
                    -bottom.stream().mapToDouble(f->Math.abs(normalY(f))).sum())<1e-7,"Baked walkway has an uncovered underside");checks++;
            var up=new Point3(0,1,0);
            for(var face:top){
                var middle=face.a().add(face.b()).add(face.c()).mul(1.0/3);
                double actual=bottom.stream().mapToDouble(f->new RoadEnvelope.Deck(f.a(),f.b(),f.c(),0,0)
                        .ray(new Point3(middle.x(),-1000,middle.z()),up)).filter(Double::isFinite).min().orElseThrow()-1000;
                var world=a.position().add(middle);
                double roadBase=64+grade*(world.x()*24+world.z()*6)/(24*24+6*6)-a.position().y();
                require(Math.abs(Math.min(roadBase,middle.y())-RoadEnvelope.THICKNESS-actual)<1e-7,
                        "Saved raised walk bottom must remain on the road foundation at lowered crossings");checks++;
            }
        }
        return checks;
    }
    public static void main(String[] args){System.out.println("Saved sidewalk underside: "+run()+" checks passed");}
    private SidewalkFormVerification(){}
}
