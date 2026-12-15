package com.sora.splineroads.graph;

import java.util.*;

/** Sign seats and destinations derived from the actual saved turning lane and its sockets. */
public final class ClassicSignRoutes {
    /** Each saved section indexes its sign support surfaces only when a junction uses it. */
    public static final class Group {
        private final Map<UUID,RoadGraph.Segment> sections=new HashMap<>();
        private final Map<UUID,Ground> ground=new HashMap<>();
        private TurnLightSeats planted;
        public Collection<RoadGraph.Segment> sections(){return sections.values();}
        public void add(RoadGraph.Segment s){sections.put(s.edge().id(),s);ground.remove(s.edge().id());planted=null;}
        public void remove(UUID id){sections.remove(id);ground.remove(id);planted=null;}
        Point3 planted(Point3 candidate,Point3 axis,double reach){
            if(planted==null){planted=new TurnLightSeats();for(var road:sections.values())planted.add(road);}
            return planted.nearest(candidate,axis,RoadForm.Layer.SOIL,reach);
        }
        private Ground surface(RoadGraph.Segment s){return ground.computeIfAbsent(s.edge().id(),id->new Ground(s.edge().form()));}
    }
    private static final class Ground {
        private final Map<Long,List<RoadForm.Face>> tiles=new HashMap<>();
        private static int tile(double v){return (int)Math.floor(v/16);}
        private static long key(int x,int z){return ((long)x<<32)|(z&0xffffffffL);}
        Ground(RoadForm form){
            for(var f:form.faces())if(f.layer()==RoadForm.Layer.WALK||f.layer()==RoadForm.Layer.DECK){
                var a=f.a();var b=f.b();var c=f.c();
                int x0=tile(Math.min(a.x(),Math.min(b.x(),c.x()))),x1=tile(Math.max(a.x(),Math.max(b.x(),c.x())));
                int z0=tile(Math.min(a.z(),Math.min(b.z(),c.z()))),z1=tile(Math.max(a.z(),Math.max(b.z(),c.z())));
                for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++)tiles.computeIfAbsent(key(x,z),k->new ArrayList<>()).add(f);
            }
        }
        List<RoadForm.Face> at(double x,double z){return tiles.getOrDefault(key(tile(x),tile(z)),List.of());}
    }
    record Route(UUID destination,RoadRibbon.Station advance,Point3 roadside,Point3 outside) {}
    private record Host(UUID port,RoadGraph.Node seam,List<RoadGraph.Segment> upstream) {}

    static Map<UUID,Route> from(RoadGraph.Node center,Collection<RoadGraph.Segment> group){
        if(group.isEmpty())return Map.of();
        var arms=new HashMap<UUID,List<RoadGraph.Segment>>();
        var connectors=new HashMap<UUID,RoadGraph.Segment>();
        for(var s:group){
            if(s.edge().form().kind()==RoadForm.Kind.CLASSIC_TURN){connectors.put(s.start().id(),s);continue;}
            arms.computeIfAbsent(s.start().id(),k->new ArrayList<>()).add(s);
            arms.computeIfAbsent(s.end().id(),k->new ArrayList<>()).add(s);
        }
        var incoming=arms.getOrDefault(center.id(),List.of());
        if(incoming.size()<3||connectors.isEmpty())return Map.of();
        var hosts=new HashMap<UUID,Host>();
        for(var first:incoming){
            var sections=new ArrayList<RoadGraph.Segment>();var seams=new ArrayList<RoadGraph.Node>();
            var visited=new HashSet<UUID>();var section=first;var node=center;
            while(visited.add(section.edge().id())){
                sections.add(section);node=other(section,node);seams.add(node);
                var next=arms.get(node.id());if(next.size()!=2)break;
                section=next.get(0)==section?next.get(1):next.get(0);
            }
            UUID port=first.start().id().equals(center.id())?first.edge().startPort():first.edge().endPort();
            for(int i=0;i<seams.size();i++)hosts.put(seams.get(i).id(),new Host(port,seams.get(i),sections.subList(i+1,sections.size())));
        }
        var result=new HashMap<UUID,Route>();
        for(var first:connectors.values()){
            if(first.start().socket()==null)continue;
            var source=hosts.get(first.start().socket().hostNode());if(source==null)continue;
            var last=first;var seen=new HashSet<UUID>();
            while(last!=null&&last.end().socket()==null&&seen.add(last.edge().id()))last=connectors.get(last.end().id());
            if(last==null||last.end().socket()==null)continue;
            var target=hosts.get(last.end().socket().hostNode());if(target==null)continue;
            var row=first.edge().form().rows().get(0);
            var fork=first.start().position().add(row.center());
            var outside=new Point3(row.rightX(),0,row.rightZ());
            var towardEdge=fork.sub(source.seam().position());
            if(outside.x()*towardEdge.x()+outside.z()*towardEdge.z()<0)outside=outside.mul(-1);
            var foot=fork.add(outside.mul(row.width()/2+.65));
            result.put(source.port(),new Route(target.port(),advance(source),foot,outside));
        }
        return result;
    }

    private static RoadRibbon.Station advance(Host host){
        double remaining=36;var node=host.seam();
        for(int i=0;i<host.upstream().size();i++){
            var section=host.upstream().get(i);var path=section.ribbon();
            if(remaining<=path.length()||i+1==host.upstream().size()){
                double distance=Math.min(remaining,Math.max(0,path.length()-1));
                boolean fromStart=section.start().id().equals(node.id());
                var s=path.station(fromStart?distance:path.length()-distance);
                // The station's right vector follows travel toward the junction.
                int sign=fromStart?-1:1;
                return new RoadRibbon.Station(s.center(),sign*s.rightX(),sign*s.rightZ(),0,s.widthScale(),null,sign*s.crossGrade());
            }
            remaining-=path.length();node=other(section,node);
        }
        return null;
    }

    /** Follow the surveyed sidewalk top. At a changing shoulder, keep going out to the
     * first sidewalk or bare roadside. Ordinary continuation sections retain their own height. */
    static Point3 ground(Group group,Point3 candidate,Point3 outside,double roadY){
        if(group==null)return candidate;
        // Account for both the pole base and the inside curb on a bending sidewalk.
        var side=new Point3(-outside.z(),0,outside.x());
        for(int step=0;;step++){
            var at=candidate.add(outside.mul(step*.25));
            double y=surfaceHeight(group,at,roadY);
            boolean walk=Double.isFinite(y),clear=y==Double.NEGATIVE_INFINITY;
            for(int i:new int[]{-1,1})for(int j:new int[]{-1,1}){
                double h=surfaceHeight(group,at.add(outside.mul(i*.48)).add(side.mul(j*.48)),roadY);
                walk&=Double.isFinite(h);clear&=h==Double.NEGATIVE_INFINITY;
            }
            if(walk||clear)return new Point3(at.x(),walk?y:step==0?candidate.y():roadY,at.z());
        }
    }
    private static double surfaceHeight(Group group,Point3 at,double roadY){
        boolean motor=false;double walk=Double.NEGATIVE_INFINITY;
            for(var section:group.sections()){
                var origin=section.start().position();double x=at.x()-origin.x(),z=at.z()-origin.z();
                for(var f:group.surface(section).at(x,z)){
                    var a=f.a();var b=f.b();var c=f.c();
                    if(x<Math.min(a.x(),Math.min(b.x(),c.x()))-1e-6||x>Math.max(a.x(),Math.max(b.x(),c.x()))+1e-6||
                       z<Math.min(a.z(),Math.min(b.z(),c.z()))-1e-6||z>Math.max(a.z(),Math.max(b.z(),c.z()))+1e-6)continue;
                    double bx=b.x()-a.x(),bz=b.z()-a.z(),cx=c.x()-a.x(),cz=c.z()-a.z(),det=bx*cz-bz*cx;
                    if(Math.abs(det)<1e-8)continue;
                    double dx=x-a.x(),dz=z-a.z(),u=(dx*cz-dz*cx)/det,v=(bx*dz-bz*dx)/det;
                    if(u< -1e-6||v< -1e-6||u+v>1.000001)continue;
                    double y=origin.y()+a.y()+u*(b.y()-a.y())+v*(c.y()-a.y());
                    if(Math.abs(y-roadY)>2)continue;
                    if(f.layer()==RoadForm.Layer.WALK)walk=Math.max(walk,y);else motor=true;
                }
            }
        return Double.isFinite(walk)?walk:motor?Double.POSITIVE_INFINITY:Double.NEGATIVE_INFINITY;
    }

    private static RoadGraph.Node other(RoadGraph.Segment section,RoadGraph.Node node){
        return section.start().id().equals(node.id())?section.end():section.start();
    }
    private ClassicSignRoutes(){}
}
