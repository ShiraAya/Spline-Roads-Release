package com.sora.splineroads.graph;
import java.util.*;
public final class RampBoundaryClearanceVerification {
 static RoadGraph.Segment road(Point3 a,Point3 b,CrossSection p){var x=new RoadGraph.Node(UUID.randomUUID(),a);var y=new RoadGraph.Node(UUID.randomUUID(),b);var c=RoadCurve.line(a,b);return new RoadGraph.Segment(x,y,new RoadGraph.Edge(UUID.randomUUID(),new UUID(0,14),x.id(),y.id(),c.out(),c.in(),p,5,RoadGraph.Structure.AUTO));}
 static LaneJunctions.Target target(RoadGraph.Segment h,double t){return new LaneJunctions.Target(h,LaneTapers.lanes(h.edge().profile()).stream().filter(l->l.flow()==CrossSection.Flow.FORWARD).findFirst().orElseThrow(),t,0,0);}
 static Point3 at(LaneJunctions.Target t){var r=t.host().ribbon();return r.station(r.length()*t.parameter()).at(t.lane().center());}
 public static int run(){
  var host=new CrossSection("h",1,List.of(StandardSections.band("r",CrossSection.Kind.MOTOR,CrossSection.Flow.REVERSE,4),StandardSections.band("f",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4)));
  var rp=new CrossSection("r1",1,List.of(StandardSections.band("lane",CrossSection.Kind.MOTOR,CrossSection.Flow.FORWARD,4)),false,Map.of(),CrossSection.RoadClass.RAMP);
  var a=road(new Point3(-240,64,0),new Point3(-24,64,0),host);var b=road(new Point3(0,64,24),new Point3(0,64,240),host);var from=target(a,.6);var to=target(b,.4);var draft=road(at(from),at(to),rp);
  var controls=RampRouting.automaticVia(draft,from,to,RampOptions.Connection.DIRECTIONAL);var plan=RampRouting.plan(draft,from,to,controls,RampOptions.Connection.DIRECTIONAL);
  var points=new ArrayList<Point3>();points.add(draft.start().position());for(var c:plan){int n=Math.max(2,(int)Math.ceil((c.start().distance(c.out())+c.out().distance(c.in())+c.in().distance(c.end()))*1.6));for(int i=1;i<=n;i++)points.add(c.at((double)i/n));}
  var sampled=RoadEnvelope.decks(RoadRibbon.fromPoints(points),rp.width(),0);var route=RampRouting.fitClearance(draft,from,to,List.of(),RampOptions.DEFAULT,(p,r,y)->new RampRouting.Clearance(0,100,0,true,List.of()),List.of(a,b)).segments();
  RoadEnvelope.Deck missing=null;outer:for(var s:route)for(var face:RoadEnvelope.decks(s.ribbon(),rp,5)){
   var center=face.a().add(face.b()).add(face.c()).mul(1d/3);if(center.x()< -90||center.x()> -10||center.z()<20||center.z()>90)continue;
   for(var part:LaneJunctions.clip(face,sampled)){if(Math.abs(part.area())<1e-6)continue;var mid=part.a().add(part.b()).add(part.c()).mul(1d/3);var test=new RoadEnvelope.Deck(mid.mix(part.a(),.2),mid.mix(part.b(),.2),mid.mix(part.c(),.2),5,1);boolean outside=true;for(var source:sampled)if(RoadEnvelope.hasArea(RoadEnvelope.overlap(test,source))){outside=false;break;}if(outside){missing=test;break outer;}}
  }
  if(missing==null)throw new AssertionError("edge-facet fixture did not exercise the final-ribbon difference");final var obstacle=missing;UUID owner=null; // A fixture has no host-pavement exemption.
  var fitted=RampRouting.fitClearance(draft,from,to,List.of(),RampOptions.DEFAULT,(p,r,y)->{var h=obstacle.heights(p.x()-r,p.z()-r,p.x()+r,p.z()+r);return new RampRouting.Clearance(0,100,0,true,h==null?List.of():List.of(new RampRouting.Obstacle(h[0]-.35-5-.25,h[1]+5+.35+.25,owner,"edge facet",obstacle)));},List.of(a,b)).segments();
  int collisions=0;RoadEnvelope.Violation first=null;for(var s:fitted)for(var face:RoadEnvelope.decks(s.ribbon(),rp,5)){var hit=RoadEnvelope.check(face,obstacle);if(hit!=null){collisions++;first=hit;}}
  if(collisions!=0)throw new AssertionError("final sampled cubic still collides with edge facet: "+first);
  System.out.println("Final-ribbon edge-facet clearance: PASS");return 2;
 }
 public static void main(String[] args){run();}
}
