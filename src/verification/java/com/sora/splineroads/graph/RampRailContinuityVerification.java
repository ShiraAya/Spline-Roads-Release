package com.sora.splineroads.graph;

import java.util.*;

/** Raised highway parapets and ramp rails must cover the same continuous outer boundary. */
final class RampRailContinuityVerification {
    private static int checks;
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private static long key(int x,int z){return ((long)x<<32)^(z&0xffffffffL);}
    private static final class Rails {
        final Map<Long,List<RoadFixtures.Part>> cells=new HashMap<>();
        void add(RoadFixtures.Part part){
            var a=part.a();var b=part.b();
            for(int x=(int)Math.floor(Math.min(a.x(),b.x())/8);x<=(int)Math.floor(Math.max(a.x(),b.x())/8);x++)
                for(int z=(int)Math.floor(Math.min(a.z(),b.z())/8);z<=(int)Math.floor(Math.max(a.z(),b.z())/8);z++)
                    cells.computeIfAbsent(key(x,z),k->new ArrayList<>()).add(part);
        }
        double distance(Point3 p){
            double best=Double.POSITIVE_INFINITY;
            for(int x=(int)Math.floor((p.x()-.7)/8);x<=(int)Math.floor((p.x()+.7)/8);x++)
                for(int z=(int)Math.floor((p.z()-.7)/8);z<=(int)Math.floor((p.z()+.7)/8);z++)
                    for(var rail:cells.getOrDefault(key(x,z),List.of()))best=Math.min(best,distance(p,rail));
            return best;
        }
        private static double distance(Point3 p,RoadFixtures.Part part){
            var a=part.a();var b=part.b();var d=b.sub(a);double n=d.x()*d.x()+d.z()*d.z();if(n<1e-10)return Double.POSITIVE_INFINITY;
            double t=Math.max(0,Math.min(1,((p.x()-a.x())*d.x()+(p.z()-a.z())*d.z())/n));var q=a.mix(b,t);
            if(q.y()<p.y()-.1||q.y()>p.y()+1.5)return Double.POSITIVE_INFINITY;
            return Math.hypot(p.x()-q.x(),p.z()-q.z());
        }
    }
    private static Point3 outside(RampMouths.Mouth m,double d){
        var r=m.rampAt(d);var h=m.hostAt(d);var delta=h.center().sub(r.center());
        int toward=delta.x()*r.rightX()+delta.z()*r.rightZ()>0?1:-1;
        var ramp=r.at(-toward*m.ramp().profile().width()/2);var main=h.at(m.side()*m.host().profile().width()/2);
        return (ramp.x()-main.x())*h.rightX()*m.side()+(ramp.z()-main.z())*h.rightZ()*m.side()>0?ramp:main;
    }
    private static void variant(boolean mirror,boolean left){
        var plan=InterchangeLayout.place(InterchangeLayout.Style.CLOVERLEAF,new UUID(0,82),new Point3(221,30,-171),.47,mirror,15,left,InterchangeLayout.Options.DEFAULT);
        // Preview roads have no terrain survey. Supply the completed elevated spans
        // so both different real barrier insets, 0.31 m and 0.21 m, are exercised.
        var roads=plan.roads().stream().map(r->new RoadGraph.Segment(r.start(),r.end(),r.edge().withSupports(
                new BridgePiers.Layout(true,List.of(),List.of(new BridgePiers.Span(0,r.ribbon().length(),true,true)),0,r.ribbon().length())))).toList();
        var model=new RampGore.Layout(roads);var rails=new Rails();var posts=new ArrayList<RoadFixtures.Part>();
        for(var road:roads){
            var id=road.edge().id();var parts=Streetscape.parts(road,road.ribbon(),List.of(),(start,at)->false,(a,b,edgeA,edgeB)->model.rails(id,a,b,edgeA,edgeB));
            for(var p:parts){
                if(p.surface()!=RoadFixtures.Surface.METAL&&p.surface()!=RoadFixtures.Surface.CONCRETE)continue;
                if(p.a().distance(p.b())>.01)rails.add(p);
                else if(p.surface()==RoadFixtures.Surface.METAL&&p.height()>.5)posts.add(p);
            }
        }
        String label="mirror="+mirror+", left="+left;int mouths=0,seams=0,openings=0;
        for(var mouth:model.geometry().mouths())if(mouth.opening()>0&&!mouth.host().profile().roadClass().connector()){
            mouths++;double end=Math.min(mouth.nose()+12,mouth.ramp().path().length()/2);
            for(double d=0;d<end;d+=.5)
                check(rails.distance(outside(mouth,d))<.55,"outer barrier gap at "+d+" m: "+label+", "+mouth.ramp().pieces().get(0).edge().interchange().name()+", start="+mouth.start());
            for(double cut:mouth.ramp().offsets()){
                double d=mouth.start()?cut:mouth.ramp().path().length()-cut;if(d<1||d>end-1)continue;
                for(double delta:new double[]{-.125,0,.125})check(rails.distance(outside(mouth,d+delta))<.55,"barrier gap at an automatic work-section cut: "+label);seams++;
            }
            double d=(mouth.opening()+mouth.nose())/2;var h0=mouth.hostAt(d-.1);var h1=mouth.hostAt(d+.1);
            double edge=mouth.side()*mouth.host().profile().width()/2;
            var e0=h0.at(edge);var e1=h1.at(edge);var mid=e0.mix(e1,.5);
            boolean shared=RoadEnvelope.decks(mouth.ramp().path(),mouth.ramp().profile().width(),0).stream()
                    .anyMatch(f->f.containsXZ(mid)&&Math.abs(f.yAt(mid)-mid.y())<.04);
            if(shared){
                var a=h0.at(edge-mouth.side()*.31);var b=h1.at(edge-mouth.side()*.31);
                var id=mouth.host().owner((h0.length()+h1.length())/2).edge().id();
                check(model.rails(id,a,b,e0,e1).stream().mapToDouble(line->line.a().distance(line.b())).sum()<1e-6,"restored outer rail blocks a real ramp opening: "+label);openings++;
            }
        }
        check(mouths==8,"all eight cloverleaf taper joins must be inspected");
        check(seams>=8,"verification did not cross the existing automatic work-section cuts");
        check(openings>=4,"no real ramp opening was inspected");
        for(var post:posts)check(rails.distance(post.a())<.2,"isolated guardrail post after clipping: "+label);
    }
    static int run(){checks=0;for(boolean mirror:new boolean[]{false,true})for(boolean left:new boolean[]{false,true})variant(mirror,left);return checks;}
    public static void main(String[] args){System.out.println("ramp-rail continuity checks="+run());}
    private RampRailContinuityVerification(){}
}
