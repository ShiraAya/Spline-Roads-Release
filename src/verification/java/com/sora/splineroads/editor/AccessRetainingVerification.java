package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import java.util.function.ToDoubleFunction;

/** Full-width access retaining walls must remain below the actual host slab. */
public final class AccessRetainingVerification {
    private static final UUID OWNER=new UUID(0,112);
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    private static CrossSection profile(String id){return StandardSections.ALL.stream().map(StandardSections.Preset::section)
            .filter(s->s.id().equals(id)).findFirst().orElseThrow().withLighting(StreetLights.Config.OFF);}
    private static RoadGraph.Node node(Point3 p){return new RoadGraph.Node(UUID.randomUUID(),p);}
    private static RoadGraph.Segment road(RoadGraph.Node a,RoadGraph.Node b,RoadCurve curve,CrossSection profile,RoadGraph.Structure structure){
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),OWNER,a.id(),b.id(),curve.out(),curve.in(),profile,5,structure));
    }
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile,RoadGraph.Structure structure){
        return road(node(a),node(b),RoadCurve.line(a,b),profile,structure);
    }
    private static List<RoadFixtures.Part> fitted(RoadGraph.Segment link,List<RoadEnvelope.Deck> hosts,ToDoubleFunction<Point3> depth){
        var path=link.ribbon();double half=link.edge().profile().width()/2;
        var spans=new ArrayList<RoadCut.Span>();
        for(int i=0;i<Math.ceil(path.length());i++){
            double to=Math.min(i+1,path.length());
            double left=ExcavationSurvey.accessWallHeight(path,i,to,half,-1,hosts,depth);
            double right=ExcavationSurvey.accessWallHeight(path,i,to,half,1,hosts,depth);
            if(left>0||right>0)spans.add(new RoadCut.Span(i,to,6,left,right,false));
        }
        var parts=new ArrayList<RoadFixtures.Part>();
        RoadCut.fittings(parts,path,link.edge().withExcavation(new RoadCut.Layout(true,spans)));
        return parts.stream().filter(p->p.lining()!=null&&Math.abs(p.width()-RoadCut.WALL_WIDTH)<1e-7).toList();
    }
    private static void clear(List<RoadFixtures.Part> walls,List<RoadEnvelope.Deck> hosts,String label){
        check(!walls.isEmpty(),label+": retaining walls were all discarded");
        for(var wall:walls)for(var face:wall.collision())for(var host:hosts){
            var collision=RoadEnvelope.check(face,host);
            check(collision==null,label+": wall crosses the host slab: "+wall+" / "+collision);
        }
    }
    private static void narrowHost(boolean outerOnly,boolean sloped){
        var raw=road(new Point3(0,40,0),new Point3(12,37,0),profile("o2_yellow"),RoadGraph.Structure.OPEN_CUT);
        var rows=raw.ribbon().stations().stream().map(s->new RoadForm.Row(s.center().sub(raw.start().position()),s.rightX(),s.rightZ(),raw.edge().profile().width())).toList();
        var form=new RoadForm(UUID.randomUUID(),RoadForm.Kind.ACCESS_LINK,rows,List.of());
        var link=new RoadGraph.Segment(raw.start(),raw.end(),raw.edge().withForm(form));
        double inner=link.edge().profile().width()/2+(outerOnly?1.48:0),outer=link.edge().profile().width()/2+1.6;
        var a=new Point3(0,sloped?39.94:40,inner);var b=new Point3(12,sloped?40.18:40,inner);
        var c=new Point3(12,sloped?40.14:40,outer);var d=new Point3(0,sloped?39.90:40,outer);
        var hosts=List.of(new RoadEnvelope.Deck(a,b,c,5,0),new RoadEnvelope.Deck(a,c,d,5,0));
        var walls=fitted(link,hosts,p->Math.max(0,40-p.y()));
        clear(walls,hosts,"narrow host outer="+outerOnly+", sloped="+sloped);
        check(walls.stream().anyMatch(p->p.height()<.75),"fixture did not exercise the shallow wall/floor transition");
    }
    private static Point3 rotate(double x,double y,double z,double angle){return new Point3(x*Math.cos(angle)-z*Math.sin(angle),y,x*Math.sin(angle)+z*Math.cos(angle));}
    private static void drawnCurve(double grade,double angle){
        var host=road(rotate(0,40,0,angle),rotate(305,40+305*grade,0,angle),profile("o6_green"),RoadGraph.Structure.GROUND);
        var target=road(rotate(220,30+220*grade,26,angle),rotate(275,30+275*grade,26,angle),profile("o2_yellow"),RoadGraph.Structure.OPEN_CUT);
        var start=node(DrawnAccess.landing(host,130*Math.hypot(1,grade),target.edge().profile(),false));
        var out=start.position().add(rotate(35,35*grade,0,angle));
        var in=target.start().position().sub(rotate(35,35*grade,0,angle));
        var curve=new RoadCurve(start.position(),out,in,target.start().position());
        var drawn=road(start,target.start(),curve,target.edge().profile(),RoadGraph.Structure.AUTO);
        var roads=DrawnAccess.plan(List.of(host),host,130*Math.hypot(1,grade),target,target.start().id(),List.of(drawn),OWNER);
        var link=roads.stream().filter(s->s.edge().form()!=null&&s.edge().form().kind()==RoadForm.Kind.ACCESS_LINK).findFirst().orElseThrow();
        var decks=new ArrayList<RoadEnvelope.Deck>();
        for(var s:roads)if(s!=link)decks.addAll(s.edge().form()==null?RoadEnvelope.decks(s.ribbon(),s.edge().profile(),5):s.edge().form().decks(s.start().position(),5));
        var walls=fitted(link,decks,p->Math.max(0,40+(p.x()*Math.cos(angle)+p.z()*Math.sin(angle))*grade-p.y()));
        clear(walls,decks,"actual 90m / 26m drawn access grade="+grade+", yaw="+angle);
        check(walls.size()>50,"actual drawn access lost most of its retaining structure");
    }
    private static void longOpenCutBeyondOpening(){
        var host=road(new Point3(0,40,0),new Point3(400,40,0),profile("o6_green"),RoadGraph.Structure.GROUND);
        var target=road(new Point3(340,26,0),new Point3(380,26,0),profile("o2_yellow"),RoadGraph.Structure.OPEN_CUT);
        var start=node(DrawnAccess.landing(host,100,target.edge().profile(),false));
        var curve=new RoadCurve(start.position(),start.position().add(new Point3(45,0,0)),
                target.start().position().sub(new Point3(45,0,0)),target.start().position());
        var drawn=road(start,target.start(),curve,target.edge().profile(),RoadGraph.Structure.AUTO);
        var roads=DrawnAccess.plan(List.of(host),host,100,target,target.start().id(),List.of(drawn),OWNER);
        var link=roads.stream().filter(s->s.edge().form()!=null&&s.edge().form().kind()==RoadForm.Kind.ACCESS_LINK).findFirst().orElseThrow();
        var ordinary=roads.stream().filter(s->s.edge().form()==null&&s.start().position().x()>100&&s.start().position().x()<330).findFirst().orElseThrow();
        check(link.edge().structure()==RoadGraph.Structure.OPEN_CUT,"long fixture no longer exercises an unroofed access");
        var actual=new ArrayList<RoadEnvelope.Deck>();var oldContext=new ArrayList<RoadEnvelope.Deck>();
        for(var s:roads)if(s!=link){
            if(s.edge().form()==null)actual.addAll(RoadEnvelope.decks(s.ribbon(),s.edge().profile(),5));
            else{var faces=s.edge().form().decks(s.start().position(),5);actual.addAll(faces);oldContext.addAll(faces);}
        }
        var empty=new net.minecraft.nbt.CompoundTag();empty.putInt("Schema",1);var store=GraphStorage.read(empty);
        try{
            for(var s:List.of(host,target)){store.graph.insert(store.graph.revision(),s);store.spatial.install(s);}
            var change=new EditHistory.Change(UUID.randomUUID(),List.of(host),roads);
            var context=ExcavationSurvey.collectHostDecks(store,change).get(link.edge().form().group());
            check(new HashSet<>(context).equals(new HashSet<>(actual)),"host context lost unchanged pavement or reintroduced the removed original opening");
            clear(fitted(link,context,p->Math.max(0,40-p.y())),actual,"long same-axis open cut beyond the ACCESS_HOST range");
            var ordinaryDecks=RoadEnvelope.decks(ordinary.ribbon(),ordinary.edge().profile(),5);
            var uncapped=fitted(link,oldContext,p->Math.max(0,40-p.y()));
            check(uncapped.stream().flatMap(p->p.collision().stream()).anyMatch(f->ordinaryDecks.stream().anyMatch(d->RoadEnvelope.check(f,d)!=null)),
                    "long fixture did not reproduce the missing ordinary-host context risk");
            store.graph.remove(store.graph.revision(),host.edge().id(),OWNER);store.spatial.remove(host.edge().id());
            for(var s:roads){store.graph.insert(store.graph.revision(),s);store.spatial.install(s);}
            var refit=new EditHistory.Change(UUID.randomUUID(),List.of(link),List.of(link));
            var savedContext=ExcavationSurvey.collectHostDecks(store,refit).get(link.edge().form().group());
            check(new HashSet<>(savedContext).equals(new HashSet<>(actual)),"a later access rebuild lost indexed unchanged host pieces");
        }finally{store.spatial.close();}
    }
    public static int run(){
        narrowHost(false,false);narrowHost(true,false);narrowHost(true,true);
        drawnCurve(0,0);drawnCurve(.025,.37);
        longOpenCutBeyondOpening();
        return 6;
    }
    public static void main(String[] args){System.out.println("Access retaining scenarios: "+run());}
    private AccessRetainingVerification(){}
}
