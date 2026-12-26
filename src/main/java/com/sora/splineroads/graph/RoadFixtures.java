package com.sora.splineroads.graph;

import java.util.*;

/** Road-local procedural models. Points and dimensions are shared between the renderer and contact geometry. */
public final class RoadFixtures {
    public enum Surface {
        PAINT, METAL, CONCRETE, GLASS, SOIL, LEAVES, LAMP, OAK_LOG, BIRCH_LOG, SPRUCE_LOG, CHERRY_LOG,
        OAK_LEAVES, BIRCH_LEAVES, SPRUCE_LEAVES, CHERRY_LEAVES, ROAD_MARKING, SIGN_BOARD, SIGN_METAL, ROAD_PAVEMENT, TOLL_BEACON, TOLL_STRUCTURE, PIER;
        public final String formMaterial="splineroads:fixture/"+name().toLowerCase(Locale.ROOT);
    }
    /** Survey coordinates shared by consecutive lining panels. Faces 0/2 close the ends of a run. */
    public record Lining(double from,double to,double left,double right,boolean startCap,boolean endCap,boolean inset,boolean roadWall){
        public Lining(double from,double to,double left,double right,boolean startCap,boolean endCap,boolean inset){
            this(from,to,left,right,startCap,endCap,inset,false);
        }
        public Lining(double from,double to,double left,double right,boolean startCap,boolean endCap){
            this(from,to,left,right,startCap,endCap,false);
        }
        /** Inset walls sit under the crown; standard walls extend past it. */
        public boolean roofPanel(double outer){
            return inset?left<0&&right>0:left>=-outer-1e-6&&right<=outer+1e-6;
        }
        public double along(int corner){return corner<2?from:to;}
        public double across(int corner){return corner==0||corner==3?left:right;}
    }
    public record Part(Point3 a,Point3 b,double width,double height,int color,boolean solid,boolean visible,Point3 startRight,Point3 endRight,Surface surface,Point3 up,Lining lining,boolean curbPost){
        public Part(Point3 a,Point3 b,double w,double h,int color,boolean solid,boolean visible,Point3 r1,Point3 r2,Surface surface,Point3 up,Lining lining){
            this(a,b,w,h,color,solid,visible,r1,r2,surface,up,lining,false);
        }
        public Part asCurbPost(){return new Part(a,b,width,height,color,solid,visible,startRight,endRight,surface,up,lining,true);}
        public Part(Point3 a,Point3 b,double w,double h,int color,boolean solid,boolean visible,Point3 r1,Point3 r2,Surface surface,Point3 up){this(a,b,w,h,color,solid,visible,r1,r2,surface,up,null);}
        public Part(Point3 a,Point3 b,double w,double h,int color,boolean solid,boolean visible,Point3 r1,Point3 r2,Surface surface){this(a,b,w,h,color,solid,visible,r1,r2,surface,null);}
        public Part(Point3 a,Point3 b,double w,double h,int color,boolean solid,boolean visible,Point3 startRight,Point3 endRight){this(a,b,w,h,color,solid,visible,startRight,endRight,Surface.PAINT);}
        public Part withSurface(Surface material){return new Part(a,b,width,height,color,solid,visible,startRight,endRight,material,up,lining,curbPost);}
        public Part withLining(Lining run){return new Part(a,b,width,height,color,solid,visible,startRight,endRight,surface,up,run,curbPost);}
        public Part(Point3 a,Point3 b,double width,double height,int color,boolean solid,boolean visible){this(a,b,width,height,color,solid,visible,null,null);}
        public List<Point3> bottom(){
            if(startRight!=null&&endRight!=null){
                double w=width/2;
                return List.of(offset(a,-w*startRight.x(),-w*startRight.y(),-w*startRight.z()),offset(a,w*startRight.x(),w*startRight.y(),w*startRight.z()),
                    offset(b,w*endRight.x(),w*endRight.y(),w*endRight.z()),offset(b,-w*endRight.x(),-w*endRight.y(),-w*endRight.z()));
            }
            double dx=b.x()-a.x(),dz=b.z()-a.z(),length=Math.hypot(dx,dz);
            if(length<1e-8){
                double half=width/2;
                return List.of(offset(a,-half,0,-half),offset(a,-half,0,half),offset(a,half,0,half),offset(a,half,0,-half));
            }
            double nx=-dz/length*width/2,nz=dx/length*width/2;
            return List.of(offset(a,-nx,0,-nz),offset(a,nx,0,nz),offset(b,nx,0,nz),offset(b,-nx,0,-nz));
        }
        public List<Point3> top(){return top(bottom());}
        /** The renderer already needs the bottom corners; share that calculation
         * while keeping the same additions and immutable top coordinates. */
        public List<Point3> top(List<Point3> bottom){
            double x=up==null?0:up.x()*height,y=up==null?height:up.y()*height,z=up==null?0:up.z()*height;
            return List.of(offset(bottom.get(0),x,y,z),offset(bottom.get(1),x,y,z),
                    offset(bottom.get(2),x,y,z),offset(bottom.get(3),x,y,z));
        }
        public List<RoadEnvelope.Deck> collision(){
            if(!solid)return List.of();
            if(up!=null&&Math.hypot(up.x(),up.z())>1e-5){
                var base=bottom();var result=new ArrayList<RoadEnvelope.Deck>();
                int count=Math.max(1,(int)Math.ceil(height*Math.hypot(up.x(),up.z())/.04));
                for(int k=1;k<=count;k++){
                    var shift=up.mul(height*k/count);double depth=up.y()*height/count;
                    var v=base.stream().map(p->p.add(shift)).toList();
                    result.add(new RoadEnvelope.Deck(v.get(0),v.get(1),v.get(2),0,-1,depth));
                    result.add(new RoadEnvelope.Deck(v.get(0),v.get(2),v.get(3),0,-1,depth));
                }
                return result;
            }
            var v=top();
            var contact=curbPost?RoadEnvelope.Contact.SIGNAL_POST:lining!=null&&lining.roadWall()?
                    RoadEnvelope.Contact.RETAINING_WALL:RoadEnvelope.Contact.ORDINARY;
            return List.of(new RoadEnvelope.Deck(v.get(0),v.get(1),v.get(2),0,-1,height,false,false,contact),
                    new RoadEnvelope.Deck(v.get(0),v.get(2),v.get(3),0,-1,height,false,false,contact));
        }
    }
    public static Point3 offset(Point3 p,double x,double y,double z){return new Point3(p.x()+x,p.y()+y,p.z()+z);}
    private static void span(List<Part> out,RoadRibbon r,double from,double to,double lateral,double lift,double width,double height,int color,boolean solid){
        out.add(new Part(offset(r.station(from).at(lateral),0,lift,0),offset(r.station(to).at(lateral),0,lift,0),width,height,color,solid,true));
    }
    public static List<Part> generate(RoadGraph.Segment segment,RoadRibbon ribbon){
        var out=new ArrayList<>(fixed(segment,ribbon));out.addAll(Streetscape.parts(segment,ribbon,List.of()));return List.copyOf(out);
    }
    public static List<Part> fixed(RoadGraph.Segment segment,RoadRibbon ribbon){
        var edge=segment.edge();
        var decks=edge.supports().piers().stream().anyMatch(BridgePiers.Pier::single)
                && edge.interchange()!=null && edge.interchange().diamondRamp()
                ?RoadEnvelope.decks(ribbon,edge.profile(),edge.clearance()):List.<RoadEnvelope.Deck>of();
        var piers=edge.supports().piers().stream().flatMap(p->BridgePiers.parts(p,edge,decks).stream()).toList();
        return fixed(segment,ribbon,piers);
    }
    public static List<Part> fixed(RoadGraph.Segment segment,RoadRibbon ribbon,List<Part> piers){
        var edge=segment.edge();var out=new ArrayList<Part>();

        for(var light:edge.streetLights())out.addAll(light.parts());
        RailCrossings.stopLines(out,edge,ribbon);
        CycleUnderpass.lining(out,ribbon,edge.profile());
        BridgeDesign.structure(out,segment,ribbon);
        Roundabouts.island(out,segment,ribbon);
        TrafficSignals.heads(segment,ribbon).stream().map(TrafficSignals.Head::pole).distinct().forEach(out::add);
        if(edge.toll()!=null)out.addAll(TollFurniture.build(segment,ribbon).parts());
        RoadCut.fittings(out,ribbon,edge);
        out.addAll(piers);
        for(var gantry:edge.gantries()){
            double at=Gantries.project(ribbon,gantry.anchor());
            boolean bridge=edge.structure()==RoadGraph.Structure.ELEVATED||edge.structure()==RoadGraph.Structure.AUTO
                    &&(edge.supports().raised(at,-1)||edge.supports().raised(at,1));
            out.addAll(Gantries.frameParts(gantry,ribbon,edge.profile(),bridge));
        }
        if(!edge.rail().sources().isEmpty())railParts(out,segment,ribbon);
        return List.copyOf(out);
    }
    // The construction survey uses exactly the same masts, cantilevers, wire
    // and parapets that become native fixtures in the published road index.
    public static List<Part> railParts(RoadGraph.Segment segment,RoadRibbon ribbon){
        var parts=new ArrayList<Part>();
        if(!segment.edge().rail().sources().isEmpty())railParts(parts,segment,ribbon);
        return parts;
    }
    private static boolean metro(RoadGraph.Edge e){
        return e.form()!=null&&e.form().kind()==RoadForm.Kind.METRO_BED;
    }
    // An elevated station owns a 4 m lead. Its first 2 m are enclosed
    // by the station's end wall, the outer 2 m need a parapet on both
    // sides. Both surveyed cuts are shifted half a cell outwards, so
    // their shared shift also tells us which end faces the station.
    private static RoadRibbon apron(RoadGraph.Edge edge,RoadRibbon ribbon){
        var path=edge.rail();var f=path.fittings();
        if(!metro(edge)||f.leftFence()==f.rightFence()||Math.abs(ribbon.length()-4)>1e-6)return null;
        var points=path.points();
        var a=points.get(0);var b=points.get(points.size()-1);
        var cut=ribbon.station(0).center();var shift=cut.sub(a);
        if(Math.abs(cut.distance(a)-.5)>1e-6||shift.distance(ribbon.station(ribbon.length()).center().sub(b))>1e-6)
            return null;
        var axis=b.sub(a);
        return shift.x()*axis.x()+shift.z()*axis.z()>0?ribbon.trim(2,ribbon.length()):ribbon.trim(0,2);
    }
    private static void railParts(List<Part> out,RoadGraph.Segment segment,RoadRibbon ribbon){
        var edge=segment.edge();var rails=edge.rail();double width=edge.profile().width();
        var f=rails.fittings();boolean metro=metro(edge),alignFence=metro||segment.framedCreateCurve();
        boolean allRoof=edge.structure().tunnel();
        for(int side:new int[]{-1,1}){
            if(allRoof)continue;
            var barrier=(side<0?f.leftFence():f.rightFence())?ribbon:apron(edge,ribbon);
            if(barrier==null)continue;
            double edgeAt=side*(width/2-.175);
            for(int i=1;i<barrier.stations().size();i++){
                var a=barrier.stations().get(i-1);var b=barrier.stations().get(i);
                if(RailCrossings.open(edge,(a.length()+b.length())/2))continue;
                var rightA=alignFence?new Point3(a.rightX(),0,a.rightZ()):null;
                var rightB=alignFence?new Point3(b.rightX(),0,b.rightZ()):null;
                if(f.fence()==RailFittings.Fence.CONCRETE)out.add(new Part(a.at(edgeAt),b.at(edgeAt),.35,1.2,0xffb9b9ad,true,true,rightA,rightB,Surface.CONCRETE));
                else{
                    // A single contact panel per span and a separate green wire lattice.
                    out.add(new Part(a.at(edgeAt),b.at(edgeAt),.10,1.65,0,true,false,rightA,rightB));
                    for(double h=.12;h<1.6;h+=.2)span(out,barrier,a.length(),b.length(),edgeAt,h,.016,.016,0xff287958,false);
                    span(out,barrier,a.length(),b.length(),edgeAt,.08,.05,.045,0xff287958,false);
                    span(out,barrier,a.length(),b.length(),edgeAt,1.55,.05,.045,0xff287958,false);
                }
            }
            if(f.fence()==RailFittings.Fence.MESH){
                // Crossing cuts are inserted in the ribbon. Cap each continuous run at
                // its actual end, including runs whose length is not a multiple of 0.2 m.
                boolean drawing=false;
                for(int i=1;i<barrier.stations().size();i++){
                    var a=barrier.stations().get(i-1);var b=barrier.stations().get(i);
                    boolean visible=!RailCrossings.open(edge,(a.length()+b.length())*.5);
                    if(visible!=drawing)meshPost(out,a,edgeAt,true);
                    drawing=visible;
                    if(!visible)continue;
                    for(int k=(int)Math.floor(a.length()*5)+1;k<=Math.floor(b.length()*5);k++){
                        double d=k/5.;
                        if(Math.abs(d-barrier.length())<.031||RailCrossings.open(edge,d-.03)||RailCrossings.open(edge,d+.03))continue;
                        meshPost(out,barrier.station(d),edgeAt,k%20==0);
                    }
                }
                if(drawing)meshPost(out,ribbon.station(barrier.length()),edgeAt,true);
            }
        }
        if(f.catenary()&&!allRoof){
            var tracks=metro&&rails.tracks().size()==1?List.of(ribbon):
                    rails.tracks().stream().map(t->RoadRibbon.fromPoints(t.points())).toList();
            var supports=catenarySupports(edge,ribbon);
            if(supports.isEmpty())return;
            // Independently surveyed metro segments meet at an exact cut,
            // not necessarily at the underlying rail node or a shared UUID.
            for(var track:tracks)contactWire(out,edge,ribbon,track,metro?0:supports.get(0),
                    metro?ribbon.length():supports.get(supports.size()-1));
            for(double d:supports){
                var station=ribbon.station(d);var center=station.center();var wire=new ArrayList<Point3>();
                for(var track:tracks)wire.add(wireAt(edge,ribbon,track,d));
                if(metro&&wire.size()>1){
                    // At a turnout the distance between rails tends to zero.
                    // Across the shared throat carry both wires from the edges.
                    var left=station.at(-width/2+.16);var right=station.at(width/2-.16);
                    for(var foot:List.of(left,right))out.add(new Part(foot,foot,.18,f.wireHeight()+.55,0xff848c8e,true,true));
                    out.add(new Part(offset(left,0,f.wireHeight()+.25,0),offset(right,0,f.wireHeight()+.25,0),
                            .12,.12,0xff81898c,true,true));
                    for(var point:wire){
                        var contact=offset(point,0,f.wireHeight(),0);
                        out.add(new Part(contact,contact,.10,.25,0xff464c50,true,true));
                    }
                    continue;
                }
                wire.sort(Comparator.comparingDouble(p->(p.x()-center.x())*station.rightX()+(p.z()-center.z())*station.rightZ()));
                for(int k=0;k<wire.size();k+=2){
                    Point3 foot=wire.size()==1?station.at((f.poleLeft()?-1:1)*(width/2-.16)):
                        (k+1<wire.size()?wire.get(k).mix(wire.get(k+1),.5):null);
                    if(foot==null)continue;
                    var top=offset(foot,0,f.wireHeight()+.25,0);
                    out.add(new Part(foot,foot,.18,f.wireHeight()+.55,0xff848c8e,true,true));
                    int end=k+3==wire.size()?wire.size():Math.min(k+2,wire.size());
                    for(int i=k;i<end;i++){
                        var contact=offset(wire.get(i),0,f.wireHeight(),0);out.add(new Part(top,offset(contact,0,.25,0),.12,.12,0xff81898c,true,true));
                        out.add(new Part(contact,contact,.10,.25,0xff464c50,true,true));
                    }
                }
            }
        }
    }
    private static void meshPost(List<Part> out,RoadRibbon.Station station,double offset,boolean post){
        var p=station.at(offset);out.add(new Part(p,p,post?.06:.016,post?1.65:1.55,0xff287958,false,true));
    }
    private static List<Double> catenarySupports(RoadGraph.Edge edge,RoadRibbon ribbon){
        double length=ribbon.length(),inset=Math.min(.65,length/2);
        if(metro(edge)){
            // Half a pitch at either end keeps consecutive pieces within
            // spacing and avoids four posts crowded into a 4 m station stub.
            int n=Math.max(1,(int)Math.ceil(length/edge.rail().fittings().spacing()));
            var supports=new ArrayList<Double>();
            for(int i=0;i<n;i++)supports.add((i+.5)*length/n);
            return supports;
        }
        int spans=(int)Math.ceil((length-2*inset)/edge.rail().fittings().spacing());
        var result=new ArrayList<Double>();
        for(int i=0;i<=spans;i++){
            double d=spans==0?inset:inset+(length-2*inset)*i/spans;
            if(!RailCrossings.open(edge,d)&&!RoadCut.roofAt(edge.excavation(),d))result.add(d);
        }
        return result;
    }
    private static Point3 wireAt(RoadGraph.Edge edge,RoadRibbon bed,RoadRibbon track,double d){
        var at=bed.station(d);
        if(track==bed)return at.center();
        if(metro(edge)&&(d==0||d==bed.length())){
            // A turnout owns the section up to the same half-block cut as
            // the next independent single track. Retain its lateral offset.
            var a=track.station(0).center();var b=track.station(track.length()).center();
            var v=(a.distance(at.center())<b.distance(at.center())?a:b).sub(at.center());
            return at.at((v.x()*at.rightX()+v.z()*at.rightZ())/at.widthScale());
        }
        // The shortest point on a merging track can be metres away from
        // the actual crossbeam. Drop the hanger at the beam's own section.
        return metro(edge)?RailBeds.crossingPoint(at,track):nearest(track,at.center());
    }
    private static void contactWire(List<Part> out,RoadGraph.Edge edge,RoadRibbon bed,RoadRibbon track,double from,double to){
        if(to-from<1e-7)return;
        var ticks=new TreeSet<Double>();ticks.add(from);ticks.add(to);
        for(double d=Math.floor(from/2)*2+2;d<to;d+=2)ticks.add(d);
        for(var span:edge.excavation().spans())if(span.roof()){
            if(span.from()>from&&span.from()<to)ticks.add(span.from());
            if(span.to()>from&&span.to()<to)ticks.add(span.to());
        }
        double last=from,height=edge.rail().fittings().wireHeight();
        if(metro(edge))ticks.addAll(catenarySupports(edge,bed));
        var previous=offset(wireAt(edge,bed,track,from),0,height,0);
        for(double d:ticks.tailSet(from,false)){
            var next=offset(wireAt(edge,bed,track,d),0,height,0);
            if(!RoadCut.roofAt(edge.excavation(),(last+d)*.5)&&previous.distance(next)>1e-7){
                if(metro(edge)){
                    var a=bed.station(last);var b=bed.station(d);
                    out.add(new Part(previous,next,.035,.035,0xff444a4d,false,true,
                            new Point3(a.rightX(),0,a.rightZ()),new Point3(b.rightX(),0,b.rightZ())));
                }else out.add(new Part(previous,next,.035,.035,0xff444a4d,false,true));
            }
            previous=next;last=d;
        }
    }
    /** Join only matching electrified track ends. Each road owns the wire up to its
     * survey endpoint, so removing either bed restores the other's supported end. */
    public static void connectContactWires(List<Part> out,RoadGraph.Segment road,RoadRibbon bed,
                                          boolean start,Collection<RoadGraph.Segment> neighbors){
        var edge=road.edge();if(!edge.rail().fittings().catenary()||edge.structure().tunnel()||metro(edge))return;
        double end=start?0:bed.length();
        if(RoadCut.roofAt(edge.excavation(),end))return;
        var supports=catenarySupports(edge,bed);if(supports.isEmpty())return;
        double hanger=supports.get(start?0:supports.size()-1);
        for(var track:edge.rail().tracks()){
            var path=RoadRibbon.fromPoints(track.points());
            var tip=nearest(path,bed.station(end).center());
            var points=track.points();boolean first=tip.distance(points.get(0))<.05;
            if(!first&&tip.distance(points.get(points.size()-1))>=.05)continue;
            var inside=points.get(first?1:points.size()-2);
            if(neighbors.stream().anyMatch(other->continues(edge,tip,inside,other)))
                contactWire(out,edge,bed,path,Math.min(end,hanger),Math.max(end,hanger));
        }
    }
    private static boolean continues(RoadGraph.Edge edge,Point3 tip,Point3 inside,RoadGraph.Segment other){
        var peer=other.edge();
        if(peer.id().equals(edge.id())||peer.rail().sources().isEmpty()||peer.structure().tunnel()||
                !peer.rail().fittings().catenary()||Math.abs(peer.rail().fittings().wireHeight()-edge.rail().fittings().wireHeight())>.01)return false;
        for(var t:peer.rail().tracks()){
            var points=t.points();
            for(boolean first:new boolean[]{true,false}){
                var q=points.get(first?0:points.size()-1);if(q.distance(tip)>.04)continue;
                var next=points.get(first?1:points.size()-2);
                double ax=inside.x()-tip.x(),az=inside.z()-tip.z(),bx=next.x()-q.x(),bz=next.z()-q.z();
                if(ax*bx+az*bz>=-.8*Math.hypot(ax,az)*Math.hypot(bx,bz))continue;
                var path=other.ribbon();double d=q.distance(other.start().position())<q.distance(other.end().position())?0:path.length();
                if(!RoadCut.roofAt(peer.excavation(),d)&&!catenarySupports(peer,path).isEmpty())return true;
            }
        }
        return false;
    }
    private static Point3 nearest(RoadRibbon rail,Point3 point){
        double best=Double.POSITIVE_INFINITY;Point3 found=rail.stations().get(0).center();
        for(int i=1;i<rail.stations().size();i++){
            var a=rail.stations().get(i-1).center();var b=rail.stations().get(i).center();double x=b.x()-a.x(),z=b.z()-a.z(),den=x*x+z*z;
            if(den<1e-12)continue;double t=Math.max(0,Math.min(1,((point.x()-a.x())*x+(point.z()-a.z())*z)/den));var p=a.mix(b,t);
            double distance=Math.hypot(p.x()-point.x(),p.z()-point.z());if(distance<best){best=distance;found=p;}
        }return found;
    }
    private RoadFixtures(){}
}
