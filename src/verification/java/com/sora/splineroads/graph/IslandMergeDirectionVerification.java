package com.sora.splineroads.graph;

import java.util.*;

/** Only the receiver changes between the two three-lane approaches.
 * Check the complete advance marking, including the halves of every V. */
public final class IslandMergeDirectionVerification {
    private static final Point3 ORIGIN=new Point3(23,64,-116);
    private static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection profile){
        var start=new RoadGraph.Node(UUID.randomUUID(),a);var end=new RoadGraph.Node(UUID.randomUUID(),b);
        var c=RoadCurve.line(a,b);
        var e=new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,72),start.id(),end.id(),c.out(),c.in(),profile,5,RoadGraph.Structure.AUTO);
        return new RoadGraph.Segment(start,end,e);
    }

    private static List<String> sample(double angle,boolean mirror,boolean forward,int target,boolean span){
        boolean direct=target==0;
        var options=new InterchangeLayout.Options(direct?4:6,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.YELLOW,false,direct,direct);
        var profile=mirror?StandardSections.mirror(options.profile(false)):options.profile(false);
        var flow=forward?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE;
        var axis=new Point3(Math.cos(angle),0,Math.sin(angle));var lateral=new Point3(-axis.z(),0,axis.x());
        int d=forward?1:-1;
        var parts=new ArrayList<>(RoadJunctions.splitAtMeters(road(ORIGIN,ORIGIN.add(axis.mul(140)),profile),70-16*d));
        var closing=DiamondLayout.landingLane(profile,flow);
        int side=direct?(mirror?d:-d):target*d;
        var receiver=LaneTapers.lanes(profile).stream().filter(l->LaneTapers.adjacent(closing,l)
            &&side*(l.center()-closing.center())>0).findFirst().orElseThrow();
        if(!direct){
            var a=parts.get(0);var b=parts.get(1);
            if(span){
                // The tip is in another work section. Only the last piece
                // carries a lane-to-lane instruction for this approach.
                var p=forward?b:a;
                var t=new LaneTapers.Span(UUID.randomUUID(),closing.id(),receiver.id(),forward?2:84,forward?14:72,0,.1);
                parts.set(forward?1:0,new RoadGraph.Segment(p.start(),p.end(),p.edge().withTapers(List.of(t))));
            }else{
                var key=new RoadGraph.TurnKey(forward?a.edge().endPort():b.edge().startPort(),closing.id(),
                        forward?b.edge().startPort():a.edge().endPort(),receiver.id());
                var joint=new RoadGraph.Node(a.end().id(),a.end().position(),Map.of(key,true));
                parts.set(0,new RoadGraph.Segment(a.start(),joint,a.edge()));
                parts.set(1,new RoadGraph.Segment(joint,b.end(),b.edge()));
            }
        }
        var host=DiamondLayout.alignment(parts,parts.get(0).edge().alignment());
        var center=ORIGIN.add(axis.mul(70)).add(lateral.mul(closing.center()));
        var ramp=road(center.add(axis.mul(-22*d)).add(new Point3(0,8,0)),center.add(axis.mul(58*d)),DiamondLayout.rampProfile(4));
        var islands=DiamondIslandPaint.survey(List.of(ramp),host,flow,.85,5.8);
        if(islands.size()!=1)throw new AssertionError("expected a surveyed approach");
        var vertices=new ArrayList<String>();int chevrons=0,tips=0;
        for(int i=0;i<parts.size();i++){
            var p=parts.get(i);var paint=new ArrayList<RoadPaint.Strip>();
            islands.get(0).apply(paint,p,p.ribbon(),host.offsets().get(i));
            for(var strip:paint){
                if(d*RampMouths.dot(strip.a().center().mix(strip.b().center(),.5).sub(center),axis)>=-1e-5)continue;
                boolean hatch=strip.right()==1;
                if(hatch)chevrons++;
                for(var row:List.of(strip.a(),strip.b())){
                    double station=d*RampMouths.dot(row.center().sub(center),axis);
                    if(station< -31.99){
                        tips++;
                        if(side*RampMouths.dot(row.center().sub(center),lateral)>-1.9)
                            throw new AssertionError("tip must be opposite receiver "+receiver.id()+" at "+angle+" forward="+forward+" mirrored="+mirror);
                    }
                    for(double x:new double[]{strip.left(),strip.right()}){
                        var v=row.at(x).sub(center);
                        vertices.add((hatch?"V":"E")+Math.round(station*1e6)+"/"+Math.round(side*RampMouths.dot(v,lateral)*1e6));
                    }
                }
            }
        }
        if(tips==0||chevrons==0)throw new AssertionError("missing taper or chevrons");
        Collections.sort(vertices);return vertices;
    }

    public static void main(String[] args){
        int inputs=0;
        for(double a:new double[]{0,.41,2.3})for(boolean forward:new boolean[]{true,false}){
            var right=sample(a,false,forward,0,false);
            if(!right.equals(sample(a,true,forward,0,false)))throw new AssertionError("direct mirror changed contour or hatch");
            inputs+=2;
            for(boolean mirror:new boolean[]{false,true}){
                var left=sample(a,mirror,forward,-1,false);
                if(!left.equals(sample(a,mirror,forward,1,false)))throw new AssertionError("changing link did not reflect all paint");
                sample(a,mirror,forward,-1,true);sample(a,mirror,forward,1,true);inputs+=4;
            }
        }
        System.out.println("Island merge directions passed: "+inputs+" inputs");
    }
}
