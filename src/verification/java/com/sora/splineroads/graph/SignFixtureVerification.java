package com.sora.splineroads.graph;

import java.nio.file.*;
import java.util.*;

/** Generated sign meshes: side mount, optional plates, consistent front winding and solid asphalt seating. */
public final class SignFixtureVerification {
    private static int checks;
    private static void require(boolean value,String note){checks++;if(!value)throw new AssertionError(note);}
    private static double dot(Point3 a,Point3 b){return a.x()*b.x()+a.y()*b.y()+a.z()*b.z();}
    private static Point3 normal(Gantries.Face f){var a=f.b().sub(f.a());var b=f.c().sub(f.a());return new Point3(a.y()*b.z()-a.z()*b.y(),a.z()*b.x()-a.x()*b.z(),a.x()*b.y()-a.y()*b.x());}
    private static CrossSection profile(){return new InterchangeLayout.Options(4,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.YELLOW,false).profile(false);}
    private static RoadRibbon path(double yaw){return RoadRibbon.fromPoints(List.of(new Point3(0,64,0),new Point3(Math.sin(yaw)*100,64,-Math.cos(yaw)*100)));}
    private static Gantries.Gantry sign(RoadRibbon path,CrossSection profile,int side,boolean pair){
        var at=path.station(50);var foot=at.at(side*(profile.width()/2+.32));
        var routes=new ArrayList<GuideSigns.Branch>();routes.add(new GuideSigns.Branch("exit",side,GuideSigns.Form.DIRECT,""));
        if(pair)routes.add(new GuideSigns.Branch("continue",-side,GuideSigns.Form.DIRECT,""));
        return new Gantries.Gantry(new UUID(0,21),foot,5.5,Gantries.Kind.FORK,false,"","",256)
            .withRoutes(routes).withPost(foot,new Gantries.ForkPost(at.rightX(),at.rightZ(),false,List.of(
                new Gantries.PadFace(new Point3(-2,0,-2),new Point3(2,0,2),new Point3(2,0,-2)),
                new Gantries.PadFace(new Point3(-2,0,-2),new Point3(-2,0,2),new Point3(2,0,2)))));
    }
    public static int verifyAttachment(Gantries.Gantry sign,RoadRibbon path,CrossSection profile,List<RoadEnvelope.Deck> decks,String note){
        int before=checks;var mount=sign.post();
        require(mount!=null&&!mount.pavement().isEmpty(),"Generated pole has a saved solid asphalt nose: "+note);
        var parts=Gantries.frameParts(sign,path,profile,true);
        var paving=parts.stream().filter(p->p.surface()==RoadFixtures.Surface.ROAD_PAVEMENT).toList();
        require(paving.size()==mount.pavement().size(),"Every surveyed pavement triangle is an actual native slab: "+note);
        var contacts=paving.stream().flatMap(p->p.collision().stream()).filter(d->Math.abs(d.area())>1e-10).toList();
        for(var part:paving){
            require(part.solid()&&part.height()==RoadEnvelope.THICKNESS,"Nose has normal road thickness and physical collision: "+note);
            for(int i=0;i<4;i++)require(Math.abs(part.top().get(i).y()-part.bottom().get(i).y()-RoadEnvelope.THICKNESS)<1e-8,"Asphalt slab has a complete underside: "+note);
        }
        var base=parts.stream().filter(p->p.surface()==RoadFixtures.Surface.SIGN_METAL&&p.width()==.40&&p.height()==.17).findFirst().orElseThrow();
        for(var p:base.bottom())require(contacts.stream().anyMatch(d->d.containsXZ(p)&&Math.abs(d.yAt(p)-p.y())<1e-7),"Every base corner rests on asphalt at its exact height: "+note+" "+p);
        long connected=mount.pavement().stream().flatMap(f->java.util.stream.Stream.of(f.a(),f.b(),f.c())).distinct().map(sign.anchor()::add)
            .filter(p->decks.stream().anyMatch(d->d.containsXZ(p)&&Math.abs(d.yAt(p)-p.y())<1e-6)).count();
        require(connected>=3,"Pavement reaches the surveyed road boundaries instead of a small foot square: "+note);
        require(parts.stream().noneMatch(p->p.surface()==RoadFixtures.Surface.SIGN_METAL&&p.width()==.30&&p.height()==.24),"No suspended underside bracket remains: "+note);
        return checks-before;
    }
    private static void joints(Gantries.Gantry sign,RoadRibbon path,CrossSection profile){
        var parts=Gantries.frameParts(sign,path,profile,true);
        var axis=new Point3(sign.post().rightZ(),0,-sign.post().rightX());
        double angle=Math.toRadians(sign.pose().rotation()*15);
        axis=new Point3(axis.x()*Math.cos(angle)-axis.z()*Math.sin(angle),0,axis.x()*Math.sin(angle)+axis.z()*Math.cos(angle));
        var forward=axis;var lateral=new Point3(-axis.z(),0,axis.x());
        var pole=parts.stream().filter(p->p.surface()==RoadFixtures.Surface.SIGN_METAL&&p.width()==.30&&p.height()>5).findFirst().orElseThrow();
        var low=pole.bottom();var high=pole.top();var center=pole.a().mix(pole.b(),.5).add(new Point3(0,pole.height()/2,0));
        var faces=new ArrayList<List<Point3>>();faces.add(high);faces.add(List.of(low.get(3),low.get(2),low.get(1),low.get(0)));
        for(int i=0;i<4;i++){int k=(i+1)%4;faces.add(List.of(low.get(i),low.get(k),high.get(k),high.get(i)));}
        for(var face:faces){
            var a=face.get(0);var b=face.get(1);var c=face.get(2);var d=face.get(3);var ac=c.sub(a);var bd=d.sub(b);
            var n=new Point3(ac.y()*bd.z()-ac.z()*bd.y(),ac.z()*bd.x()-ac.x()*bd.z(),ac.x()*bd.y()-ac.y()*bd.x());
            require(dot(n,a.mix(c,.5).sub(center))>1e-8,"Every actual stem face has a nondegenerate outward normal");
        }
        require(new HashSet<>(faces).size()==6,"One metal stem contains exactly six distinct faces");
        double plane=pole.bottom().stream().mapToDouble(p->dot(p,forward)).min().orElseThrow();
        for(var arm:parts.stream().filter(p->p.width()==.16&&p.height()==.17).toList()){
            double back=arm.bottom().stream().mapToDouble(p->dot(p,forward)).max().orElseThrow();
            require(Math.abs(back-plane)<1e-8,"Arm and pole share the exact same world mating plane");
            double lo=Math.max(pole.bottom().stream().mapToDouble(p->dot(p,lateral)).min().orElseThrow(),arm.bottom().stream().mapToDouble(p->dot(p,lateral)).min().orElseThrow());
            double hi=Math.min(pole.bottom().stream().mapToDouble(p->dot(p,lateral)).max().orElseThrow(),arm.bottom().stream().mapToDouble(p->dot(p,lateral)).max().orElseThrow());
            require(hi-lo>.149,"Arm and pole mating faces have positive shared width, not point contact");
            require(arm.a().y()>pole.a().y()&&arm.a().y()+arm.height()<pole.a().y()+pole.height(),"Arm is inside the vertical support's actual height");
            double frontPlane=arm.bottom().stream().mapToDouble(p->dot(p,forward)).min().orElseThrow();
            for(var panel:parts.stream().filter(p->p.surface()==RoadFixtures.Surface.SIGN_METAL&&p.width()==.16&&p.height()==3.4).toList())
                require(Math.abs(panel.bottom().stream().mapToDouble(p->dot(p,forward)).max().orElseThrow()-frontPlane)<1e-8,"Arm front also meets the panel backing exactly");
        }
    }
    public static int run(){
        checks=0;var profile=profile();
        for(double yaw:new double[]{0,.37,Math.PI/2,Math.PI})for(int side:new int[]{-1,1})for(boolean pair:new boolean[]{false,true}){
            var path=path(yaw);var sign=sign(path,profile,side,pair);var front=new Point3(-sign.post().rightZ(),0,sign.post().rightX());
            var parts=Gantries.frameParts(sign,path,profile,true);
            require(parts.stream().filter(p->p.width()==.16&&p.height()==.17).count()==2,"Exactly two continuous support arms");
            require(parts.stream().noneMatch(p->p.width()==.12&&p.height()==.10),"FORK has no duplicated rear stiffeners");
            require(parts.stream().noneMatch(p->p.surface()==RoadFixtures.Surface.SIGN_METAL&&p.a().y()<sign.anchor().y()-1e-8),"Metal stem starts on pavement instead of sampling buried ground light");
            joints(sign,path,profile);joints(sign.withPose(new FacilityTransform.Pose(new Point3(30,.7,-28),5)),path,profile);
            for(boolean both:List.of(false,true)){
                var display=both?sign:sign.withPose(new FacilityTransform.Pose(new Point3(2,.4,-3),5));
                double angle=both?0:Math.toRadians(75);var facing=new Point3(front.x()*Math.cos(angle)-front.z()*Math.sin(angle),0,front.x()*Math.sin(angle)+front.z()*Math.cos(angle));
                for(var face:Gantries.symbols(display,path,profile))require(dot(normal(face),facing)>1e-10,"Every badge and arrow triangle faces the printed side after pose rotation");
            }
            if(!pair){
                var board=parts.stream().filter(p->p.color()==0xff1c8a36&&p.height()>3).findFirst().orElseThrow();
                var right=new Point3(sign.post().rightX(),0,sign.post().rightZ());
                require(side*dot(board.a().sub(sign.anchor()),right)>.35&&side*dot(board.b().sub(sign.anchor()),right)>.35,"Single exit board is completely beside the pole");
            }
            var words=new EnumMap<GuideSigns.Field,String>(GuideSigns.Field.class);
            for(var field:GuideSigns.Field.values())words.put(field,field.name());
            for(int mask=0;mask<16;mask++)for(boolean blank:new boolean[]{false,true}){
                boolean number=(mask&1)!=0,roadName=(mask&2)!=0,exit=(mask&4)!=0,distance=(mask&8)!=0;
                var labelsToShow=new EnumMap<>(words);
                if(blank){
                    if(!number)labelsToShow.remove(GuideSigns.Field.ROUTE);
                    if(!roadName){labelsToShow.remove(GuideSigns.Field.ROAD);labelsToShow.remove(GuideSigns.Field.ROAD_SUB);}
                    if(!exit)labelsToShow.remove(GuideSigns.Field.EXIT);
                    if(!distance)labelsToShow.remove(GuideSigns.Field.DISTANCE);
                }
                var legend=new GuideSigns.Legend(labelsToShow,blank||number,blank||roadName,blank||exit,blank||distance);
                var legends=new LinkedHashMap<String,GuideSigns.Legend>();for(var branch:sign.routes())legends.put(branch.id(),legend);
                var edited=sign.withLegends(legends);var labels=Gantries.inscriptions(edited,path,profile);
                var text=labels.stream().map(Gantries.Inscription::text).collect(java.util.stream.Collectors.toSet());
                require(text.contains("MAIN")&&text.contains("SUB"),"Destination survives optional-field changes");
                require(text.contains("ROUTE")==number,"Route visibility applies to lettering");
                require(text.contains("ROAD")==roadName&&text.contains("ROAD_SUB")==roadName,"Road-name visibility applies to both languages");
                require(text.contains("EXIT")==exit&&text.contains("DISTANCE")==distance,"Exit and distance can be hidden independently");
                var shape=Gantries.frameParts(edited,path,profile,true);
                boolean topPlate=shape.stream().anyMatch(p->p.a().y()>sign.anchor().y()+sign.clearance()+3.4);
                require(topPlate==(exit||distance),"Hiding both header fields removes the entire physical top plate");
                var ink=Gantries.symbols(edited,path,profile);
                long badge=ink.stream().filter(f->f.color()==0x1c8a36).count();
                require((badge>0)==number,"Hiding route number removes its colored badge mesh");
                if(!number&&!roadName)require(ink.size()==sign.routes().size()*3,"Hiding the complete route header leaves only arrow triangles");
            }
        }
        System.out.println("Sign fixture geometry: "+checks+" checks passed");return checks;
    }
    public record Solid(int color,String surface,List<List<Point3>> faces){}
    public record Ink(int color,Point3 a,Point3 b,Point3 c){}
    public record Model(List<Solid> parts,List<Ink> ink){}
    public static void export(Path file)throws Exception{
        var profile=profile();var path=path(0);var sign=sign(path,profile,1,false);var solid=new ArrayList<Solid>();
        var origin=sign.anchor();
        for(var part:Gantries.frameParts(sign,path,profile,true)){
            var a=part.bottom().stream().map(p->p.sub(origin)).toList();var b=part.top().stream().map(p->p.sub(origin)).toList();
            var faces=new ArrayList<List<Point3>>();faces.add(b);faces.add(List.of(a.get(3),a.get(2),a.get(1),a.get(0)));
            for(int i=0;i<4;i++){int k=(i+1)%4;faces.add(List.of(a.get(i),a.get(k),b.get(k),b.get(i)));}
            solid.add(new Solid(part.color(),part.surface().name(),faces));
        }
        var ink=Gantries.symbols(sign,path,profile).stream().map(f->new Ink(f.color(),f.a().sub(origin),f.b().sub(origin),f.c().sub(origin))).toList();
        Files.writeString(file,new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(new Model(solid,ink)));
    }
    public static void main(String[]args)throws Exception{if(args.length==2&&args[0].equals("--export"))export(Path.of(args[1]));else run();}
    private SignFixtureVerification(){}
}
