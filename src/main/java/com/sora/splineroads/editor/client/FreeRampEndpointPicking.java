package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.*;
import java.util.*;

/** Open ports are the whole end cross-section, not a small sphere at the road centre. */
final class FreeRampEndpointPicking {
    static final class Port {
        private final ContinuationPort port;
        private final RoadGraph.Segment road;
        private final RoadGraph.Node node;
        Port(ContinuationPort port){this.port=port;road=port.road();node=port.node();}
        UUID nodeId(){return node.id();}
        UUID roadId(){return road.edge().id();}
        List<Point3> handles(boolean departure){
            if(!port.partial())return List.of(node.position());
            var flow=port.start()!=departure?CrossSection.Flow.FORWARD:CrossSection.Flow.REVERSE;
            return port.lanes().stream().filter(l->l.flow()==flow&&port.available(l)).map(this::point).toList();
        }
        private Point3 point(LaneTapers.Lane lane){
            return port.row().at(lane.center()).add(new Point3(0,lane.height(),0));
        }
        double error(Point3 pointer,double radius){
            double half=road.edge().profile().width()/2;
            double dx=pointer.x()-node.position().x(),dz=pointer.z()-node.position().z();
            // Reject distant ports before evaluating their potentially long road ribbon.
            if(Math.hypot(dx,dz)>half*4+radius||Math.abs(pointer.y()-node.position().y())>radius+2)return Double.POSITIVE_INFINITY;
            var row=port.row();var a=row.at(-half);var b=row.at(half);var ab=b.sub(a);double length=dot(ab,ab);
            double fraction=length<1e-12?0:Math.max(0,Math.min(1,dot(pointer.sub(a),ab)/length));
            var closest=a.mix(b,fraction);
            return pointer.distance(closest);
        }
        RoadSnapping.Hit handleHit(Point3 handle,Point3 raw){return hit(port.partial()?handle:raw,0);}
        RoadSnapping.Hit hit(Point3 pointer,double error){
            var lane=port.lanes().stream().min(Comparator.comparingDouble(value->point(value).distance(pointer))).orElse(null);
            if(lane==null||!port.available(lane))return null;
            return new RoadSnapping.Hit(point(lane),road.curve().tangent(port.start()?0:1),node.id(),RoadSnapping.Mode.NODE,error,road.edge().id(),lane.id(),0);
        }
    }
    private static double dot(Point3 a,Point3 b){return a.x()*b.x()+a.y()*b.y()+a.z()*b.z();}
    record Pick(RoadSnapping.Hit hit,boolean occupied){}
    static final class Index {
        private final List<Port> ports;
        Index(RoadGraph graph,UUID editingAlignment){
            ports=ContinuationPort.index(graph,editingAlignment).stream().map(Port::new).toList();
        }
        List<Port> ports(){return ports;}
        RoadSnapping.Hit find(Point3 pointer,double radius){return find(pointer,radius,id->true);}
        RoadSnapping.Hit find(Point3 pointer,double radius,java.util.function.Predicate<UUID> eligible){
            return pick(pointer,radius,eligible).hit();
        }
        Pick pick(Point3 pointer,double radius,java.util.function.Predicate<UUID> eligible){
            if(pointer==null)return new Pick(null,false);
            Port chosen=null;double best=radius;
            for(var port:ports){if(!eligible.test(port.roadId()))continue;double error=port.error(pointer,radius);if(error<best){chosen=port;best=error;}}
            var hit=chosen==null?null:chosen.hit(pointer,best);
            return new Pick(hit,chosen!=null&&hit==null&&chosen.port.partial());
        }
    }
    private FreeRampEndpointPicking(){}
}
