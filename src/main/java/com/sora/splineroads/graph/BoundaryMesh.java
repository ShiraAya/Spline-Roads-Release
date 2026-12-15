package com.sora.splineroads.graph;

import java.util.*;

/** Derived skin between the authored edge and an intact terrain top. It owns no world blocks. */
public final class BoundaryMesh {
    public enum Mode { AUTO, MATERIAL, EXTEND, PROTECT, EMBANKMENT }
    public record Range(double from,double to,Policy value){
        public Range{
            if(!Double.isFinite(from)||!Double.isFinite(to)||from<0||to<=from||!value.ranges().isEmpty())
                throw new IllegalArgumentException("边界里程须是有效的起止区间");
        }
    }
    public record Policy(Mode mode,double reach,double height,String material,List<Range> ranges){
        public Policy(Mode mode,double reach,double height,String material){this(mode,reach,height,material,List.of());}
        public Policy at(double meters){
            for(var range:ranges)if(meters>=range.from()&&meters<range.to())return range.value();
            return this;
        }
        public double maximumReach(){return ranges.stream().mapToDouble(r->r.value().reach()).reduce(reach,Math::max);}
        public double maximumHeight(){return ranges.stream().mapToDouble(r->r.value().height()).reduce(height,Math::max);}
        public Policy within(double from,double to){
            var clipped=new ArrayList<Range>();
            for(var r:ranges)if(r.from()<to && r.to()>from)
                clipped.add(new Range(Math.max(0,r.from()-from),Math.min(to,r.to())-from,r.value()));
            return new Policy(mode,reach,height,material,clipped);
        }
        public Policy paint(double from,double to,Policy value){
            var next=new ArrayList<Range>();
            for(var r:ranges){
                if(r.to()<=from||r.from()>=to){next.add(r);continue;}
                if(r.from()<from)next.add(new Range(r.from(),from,r.value()));
                if(r.to()>to)next.add(new Range(to,r.to(),r.value()));
            }
            next.add(new Range(from,to,value));next.sort(Comparator.comparingDouble(Range::from));
            return new Policy(mode,reach,height,material,next);
        }
        public static final Policy EMBANKMENT=new Policy(Mode.EMBANKMENT,24,16,"");
        public static final Policy AUTO=new Policy(Mode.AUTO,2,2,"");
        public Policy {
            Objects.requireNonNull(mode);Objects.requireNonNull(material);ranges=List.copyOf(ranges);
            if(ranges.size()>128||reach>64||height>64)throw new IllegalArgumentException("边界采样超出资源预算");
            double previous=0;
            for(var r:ranges){if(r.from()<previous)throw new IllegalArgumentException("边界里程范围重叠");previous=r.to();}
            if(!Double.isFinite(reach)||!Double.isFinite(height)||reach<0||height<0)
                throw new IllegalArgumentException("边界宽度和高差须为非负有限数");
        }
    }
    public record Ground(double y,String material) {}
    @FunctionalInterface public interface Terrain { Ground find(int x,int z,double y,double maxHeight); }
    public record Face(Point3 a,Point3 b,Point3 c,int cellX,int cellZ,String material,int side,boolean endCap){
        public Face(Point3 a,Point3 b,Point3 c,int cellX,int cellZ,String material,int side){this(a,b,c,cellX,cellZ,material,side,false);}
    }
    private record Bank(double nx,double nz,int axis,double plane,boolean followRoad,boolean outerFollowsRoad){}
    private record End(Point3 edge,Point3 outside,Point3 apron,String material,Bank bank){
        End(Point3 edge,Point3 outside,Point3 apron,String material){this(edge,outside,apron,material,null);}
    }

    public static List<Face> generate(RoadRibbon ribbon,double width,RoadGraph.Structure structure,Policy left,Policy right,
                                      Terrain terrain,List<RoadEnvelope.Deck> neighbors) {
        return generate(ribbon,width,structure,left,right,terrain,neighbors,0,0);
    }
    public static List<Face> generate(RoadRibbon ribbon,double width,RoadGraph.Structure structure,Policy left,Policy right,
                                      Terrain terrain,List<RoadEnvelope.Deck> neighbors,double leftLift,double rightLift) {
        return generate(ribbon,width,structure,left,right,terrain,neighbors,leftLift,rightLift,RoadCut.Layout.NONE);
    }
    public static List<Face> generate(RoadRibbon ribbon,double width,RoadGraph.Structure structure,Policy left,Policy right,
                                      Terrain terrain,List<RoadEnvelope.Deck> neighbors,double leftLift,double rightLift,RoadCut.Layout lining) {
        return generate(ribbon,width,structure,left,right,terrain,neighbors,leftLift,rightLift,lining,false,false);
    }
    public static List<Face> generate(RoadRibbon ribbon,double width,RoadGraph.Structure structure,Policy left,Policy right,
                                      Terrain terrain,List<RoadEnvelope.Deck> neighbors,double leftLift,double rightLift,RoadCut.Layout lining,
                                      boolean leftWalk,boolean rightWalk) {
        return generate(ribbon,width,structure,left,right,terrain,neighbors,leftLift,rightLift,lining,leftWalk,rightWalk,false);
    }
    public static List<Face> generate(RoadRibbon ribbon,double width,RoadGraph.Structure structure,Policy left,Policy right,
                                      Terrain terrain,List<RoadEnvelope.Deck> neighbors,double leftLift,double rightLift,RoadCut.Layout lining,
                                      boolean leftWalk,boolean rightWalk,boolean capNeedsSkin) {
        if(structure==RoadGraph.Structure.ELEVATED)return List.of();
        var out=new ArrayList<Face>();var nearby=new NeighborCells(neighbors);
        for(int side:new int[]{-1,1}){
            var policy=side<0?left:right;
            if(policy.ranges().isEmpty()&&(policy.mode()==Mode.PROTECT||policy.reach()==0))continue;
            var stations=ribbon.stations();
            var spans=lining.spans();int spanIndex=0;
            var closedHeights=new HashMap<Double,Double>();
            var wallHeights=new HashMap<Double,Double>();
            End lastContour=null;
            for(int i=1;i<stations.size();i++){
                var a=stations.get(i-1);var b=stations.get(i);
                double offset=side*width/2;
                double lift=side<0?leftLift:rightLift;
                // Sample just inside the outer band, whose curb or cycle path may ramp down.
                double inside=side*(width/2-Math.min(.001,width/4));
                Point3 low=ribbon.band(a,inside).at(offset),high=ribbon.band(b,inside).at(offset);
                Point3 from=new Point3(low.x(),low.y()+lift,low.z()),to=new Point3(high.x(),high.y()+lift,high.z());
                int steps=Math.max(1,(int)Math.ceil(from.distance(to)*2));
                if(steps>32768 || policy.reach()>64 || policy.height()>64)throw new IllegalArgumentException("边界采样超出资源预算");
                var cuts=new TreeSet<Double>();
                for(int j=0;j<=steps;j++)cuts.add((double)j/steps);
                while(spanIndex<spans.size()&&spans.get(spanIndex).to()<=a.length())spanIndex++;
                for(int j=spanIndex;j<spans.size()&&spans.get(j).from()<b.length();j++){
                    var span=spans.get(j);
                    if(span.from()>a.length())cuts.add((span.from()-a.length())/(b.length()-a.length()));
                    if(span.to()<b.length())cuts.add((span.to()-a.length())/(b.length()-a.length()));
                }
                for(var range:policy.ranges())for(double cut:new double[]{range.from(),range.to()})
                    if(cut>a.length()&&cut<b.length())cuts.add((cut-a.length())/(b.length()-a.length()));
                double previous=0;
                for(double f:cuts){
                    if(f<=previous)continue;
                    double meter=a.length()+(b.length()-a.length())*(f+previous)*.5;
                    var local=policy.at(meter);
                    if(local.mode()!=Mode.PROTECT&&local.reach()>0){
                        while(spanIndex<spans.size()&&spans.get(spanIndex).to()<=meter)spanIndex++;
                        double wall=0,verticalWall=0;boolean roof=false;
                        if(spanIndex<spans.size()&&spans.get(spanIndex).from()<=meter){
                            var span=spans.get(spanIndex);wall=side<0?span.left():span.right();
                            if(span.roof()&&wall>0){
                                roof=true;verticalWall=wallHeights.computeIfAbsent(span.clearance(),head->RoadCut.closedWallHeight(structure,width/2,head));
                                boolean portal=RoadCut.portalSpan(spans,spanIndex,ribbon.length());
                                wall=closedHeights.computeIfAbsent(portal?-span.clearance():span.clearance(),
                                        key->RoadCut.outsideCrownHeight(structure,width/2,span.clearance(),portal));
                            }
                        }else if(!lining.resolved()&&structure.tunnel()){roof=true;verticalWall=wallHeights.computeIfAbsent(RoadCut.HEADROOM,head->RoadCut.closedWallHeight(structure,width/2,head));wall=closedHeights.computeIfAbsent(RoadCut.HEADROOM,head->RoadCut.outsideCrownHeight(structure,width/2,head,false));}
                        // Grass meets the foot of a raised curb. Its paved top can descend separately at a crossing.
                        boolean curb=local.mode()==Mode.AUTO&&wall==0&&(side<0?leftWalk:rightWalk)&&lift>=0;
                        var start=curb?a.at(offset):from;var finish=curb?b.at(offset):to;
                        if(local.mode()==Mode.AUTO&&wall>0){
                            final double height=wall,vertical=verticalWall;final boolean covered=roof;
                            Survey survey=t->endAt(a,b,start,finish,t,side,local,terrain,height,covered,vertical);
                            // A crown can meet a higher bank along a sloping seam inside the bank's
                            // edge cell. Whole-cell top rejection would erase that valid connection.
                            lastContour=contour(out,previous,f,survey,side,nearby,roof?null:terrain,
                                    Math.max(wall,local.height()),lastContour);
                            previous=f;continue;
                        }
                        if(local.mode()!=Mode.AUTO)lastContour=null;
                        var old=endAt(a,b,start,finish,previous,side,local,terrain,wall,roof,verticalWall);
                        var next=endAt(a,b,start,finish,f,side,local,terrain,wall,roof,verticalWall);
                        double begin=previous,end=f;
                        boolean autoFill=structure==RoadGraph.Structure.AUTO&&local.mode()==Mode.AUTO&&wall==0;
                        if(autoFill&&(old==null)!=(next==null)){
                            // The two-metre automatic skirt ends inside a sampled road strip.
                            // Find that end once and close its cross-section, instead of leaving
                            // two detached side sheets when the remaining road becomes a bridge.
                            double yes=old!=null?previous:f,no=old!=null?f:previous;
                            End contact=old!=null?old:next;
                            for(int step=0;step<16;step++){
                                double middle=(yes+no)/2;
                                var probe=endAt(a,b,start,finish,middle,side,local,terrain,0,false,0);
                                if(probe!=null){yes=middle;contact=probe;}else no=middle;
                            }
                            if(old==null){begin=yes;old=contact;}else{end=yes;next=contact;}
                        }
                        if(old!=null&&next!=null&&end>begin+1e-9){
                            if(local.mode()==Mode.EMBANKMENT&&wall==0){
                                // Split the sloping face at the ballast/fill interface on each surveyed section.
                                var aLayer=ballastBase(old);var bLayer=ballastBase(next);
                                emit(out,old.edge,next.edge,bLayer,"minecraft:gravel",side,nearby);
                                emit(out,old.edge,bLayer,aLayer,"minecraft:gravel",side,nearby);
                                emit(out,aLayer,bLayer,next.outside,"minecraft:coarse_dirt",side,nearby);
                                emit(out,aLayer,next.outside,old.outside,"minecraft:coarse_dirt",side,nearby);
                                if(i==1&&previous==0)cap(out,old,a,-1,side,nearby);
                                if(i==stations.size()-1&&f==1)cap(out,next,b,1,side,nearby);
                                previous=f;continue;
                            }
                            // A diagonal edge can cross an intact block corner between its two
                            // surveys. Clip the skin against each real terrain top, including
                            // ordinary ramp skirts; an endpoint-only survey leaves buried wedges.
                            int firstSkin=out.size();
                            var skinTerrain=local.mode()==Mode.AUTO?terrain:null;
                            double skinHeight=Math.max(wall,local.height());
                            if(local.mode()==Mode.AUTO){
                                Survey survey=t->endAt(a,b,start,finish,t,side,local,terrain,0,false,0);
                                lastContour=contour(out,begin,end,survey,side,nearby,terrain,skinHeight,lastContour);
                            }else{
                                emit(out,old.edge,next.edge,next.outside,old.material,side,nearby,skinTerrain,skinHeight);
                                emit(out,old.edge,next.outside,old.outside,old.material,side,nearby,skinTerrain,skinHeight);
                            }
                            // The contact distance jumps at a block corner. Clip the short extension
                            // cell by cell so its outside edge follows the square intact grass blocks.
                            if(!old.apron.equals(old.outside)||!next.apron.equals(next.outside)){
                                double height=Math.max(wall,local.height());
                                emit(out,old.outside,next.outside,next.apron,old.material,side,nearby,terrain,height);
                                emit(out,old.outside,next.apron,old.apron,old.material,side,nearby,terrain,height);
                            }
                            // A cap closes the surviving fill. When adjacent pavement has
                            // clipped away the entire side skin, its core is open underneath.
                            if(autoFill&&(!capNeedsSkin||out.size()>firstSkin)){
                                var first=ribbon.station(a.length()+(b.length()-a.length())*begin);
                                var last=ribbon.station(a.length()+(b.length()-a.length())*end);
                                if(begin>previous+1e-9||i==1&&previous==0&&!continues(old,first,-1,side,local,terrain,nearby))
                                    cap(out,old,first,-1,side,nearby);
                                if(end<f-1e-9||i==stations.size()-1&&f==1&&!continues(next,last,1,side,local,terrain,nearby))
                                    cap(out,next,last,1,side,nearby);
                            }
                        }else lastContour=null;
                    }else lastContour=null;
                    previous=f;
                }
            }
        }
        return List.copyOf(out);
    }

    @FunctionalInterface private interface Survey { End at(double fraction); }
    private record Contour(double from,double to,End start,End end){}
    /** Terrain block tops are steps. Interpolating their heights makes steep grass wedges. */
    private static End contour(List<Face> out,double from,double to,Survey survey,int side,NeighborCells neighbors,
                               Terrain terrain,double searchHeight,End previous){
        var runs=new ArrayList<Contour>();
        double epsilon=Math.min(1e-7,(to-from)*1e-4);
        trace(runs,from,to,survey.at(from+epsilon),survey.at(to-epsilon),survey,0);
        for(var run:runs){
            if(run.start()==null||run.end()==null){previous=null;continue;}
            var first=contactAt(run.start(),survey.at(run.from()));
            var last=contactAt(run.end(),survey.at(run.to()));
            if(first==null||last==null){previous=null;continue;}
            if(previous!=null&&Math.hypot(previous.edge().x()-first.edge().x(),previous.edge().z()-first.edge().z())<1e-4)
                terraceSide(out,previous,first,side);
            emit(out,first.edge(),last.edge(),last.outside(),first.material(),side,neighbors,terrain,searchHeight);
            emit(out,first.edge(),last.outside(),first.outside(),first.material(),side,neighbors,terrain,searchHeight);
            previous=last;
        }
        return previous;
    }
    private static boolean sameTop(End a,End b){
        if(a==null||b==null)return a==b;
        boolean relative=outerFollowsRoad(a);
        if(relative!=outerFollowsRoad(b)||!a.material().equals(b.material()))return false;
        // An automatic cut shoulder follows the road grade. Natural block
        // tops still use absolute heights so their real steps stay distinct.
        double one=a.outside().y()-(relative?a.edge().y():0),two=b.outside().y()-(relative?b.edge().y():0);
        return Math.abs(one-two)<1e-6;
    }
    private static boolean outerFollowsRoad(End end){return end.bank()!=null&&end.bank().outerFollowsRoad();}
    private static double outsideY(End surface,double edgeY){
        return surface.outside().y()+(outerFollowsRoad(surface)?edgeY-surface.edge().y():0);
    }
    private static boolean sameContact(End a,End b){
        if(!sameTop(a,b)||a==null)return a==b;
        if(a.bank()==null||b.bank()==null)return a.bank()==b.bank();
        return a.bank().axis()==b.bank().axis()&&Math.abs(a.bank().plane()-b.bank().plane())<1e-6;
    }
    private static void trace(List<Contour> out,double from,double to,End a,End b,Survey survey,int depth){
        double mid=(from+to)*.5;var center=survey.at(mid);
        if(sameContact(a,b)&&sameContact(a,center)){
            append(out,new Contour(from,to,a,b));return;
        }
        if(depth>=14||to-from<1e-7){
            append(out,new Contour(from,mid,a,a));append(out,new Contour(mid,to,b,b));return;
        }
        trace(out,from,mid,a,center,survey,depth+1);
        trace(out,mid,to,center,b,survey,depth+1);
    }
    private static void append(List<Contour> out,Contour next){
        if(!out.isEmpty()){
            var last=out.get(out.size()-1);
            if(sameContact(last.end(),next.start())&&sameContact(last.start(),next.end())){
                out.set(out.size()-1,new Contour(last.from(),next.to(),last.start(),next.end()));return;
            }
        }
        out.add(next);
    }
    private static End contactAt(End surface,End exact){
        if(surface==null)return null;
        if(exact==null)return surface;
        if(sameContact(surface,exact))return exact;
        if(surface.bank()!=null&&exact.bank()!=null&&surface.bank().axis()!=0){
            var bank=surface.bank();var direction=exact.bank();
            var edge=new Point3(exact.edge().x(),bank.followRoad()?exact.edge().y():surface.edge().y(),exact.edge().z());
            double component=bank.axis()==1?direction.nx():direction.nz();
            if(Math.abs(component)>1e-10){
                double distance=Math.max(0,(bank.plane()-(bank.axis()==1?edge.x():edge.z()))/component);
                var outside=new Point3(edge.x()+distance*direction.nx(),outsideY(surface,edge.y()),edge.z()+distance*direction.nz());
                return new End(edge,outside,outside,surface.material(),new Bank(direction.nx(),direction.nz(),bank.axis(),bank.plane(),bank.followRoad(),bank.outerFollowsRoad()));
            }
        }
        // Carry a block top to the exact break without borrowing the next block's height.
        var edge=new Point3(exact.edge().x(),outerFollowsRoad(surface)?exact.edge().y():surface.edge().y(),exact.edge().z());
        double dx=exact.outside().x()-exact.edge().x(),dz=exact.outside().z()-exact.edge().z();
        double distance=Math.hypot(surface.outside().x()-surface.edge().x(),surface.outside().z()-surface.edge().z());
        double length=Math.hypot(dx,dz);
        if(length<1e-9){dx=surface.outside().x()-surface.edge().x();dz=surface.outside().z()-surface.edge().z();length=Math.hypot(dx,dz);}
        var outside=length<1e-9?new Point3(edge.x(),outsideY(surface,edge.y()),edge.z()):
            new Point3(edge.x()+dx/length*distance,outsideY(surface,edge.y()),edge.z()+dz/length*distance);
        return new End(edge,outside,outside,surface.material(),outerFollowsRoad(surface)?surface.bank():null);
    }
    private static void terraceSide(List<Face> out,End a,End b,int side){
        // A cell corner can change the contact distance without changing its height.
        // Close that small end face too; otherwise the two sloping skins leave a triangle.
        String material=a.outside().y()>b.outside().y()?a.material():b.material();
        if(material.equals("minecraft:grass_block")||material.equals("minecraft:podzol")||material.equals("minecraft:mycelium"))
            material="minecraft:dirt";
        // One soil riser closes each actual step; no vertical grass-top UV or per-height slices.
        boolean endCap=a.bank()==null||!a.bank().followRoad();
        sideTriangle(out,a.edge(),a.outside(),b.outside(),material,side,endCap);
        sideTriangle(out,a.edge(),b.outside(),b.edge(),material,side,endCap);
    }
    private static void sideTriangle(List<Face> out,Point3 a,Point3 b,Point3 c,String material,int side,boolean endCap){
        double ux=b.x()-a.x(),uy=b.y()-a.y(),uz=b.z()-a.z();
        double vx=c.x()-a.x(),vy=c.y()-a.y(),vz=c.z()-a.z();
        if(Math.pow(uy*vz-uz*vy,2)+Math.pow(uz*vx-ux*vz,2)+Math.pow(ux*vy-uy*vx,2)<1e-12)return;
        out.add(new Face(a,b,c,(int)Math.floor(a.x()),(int)Math.floor(a.z()),material,side,endCap));
    }

    private static End endAt(RoadRibbon.Station a,RoadRibbon.Station b,Point3 from,Point3 to,double f,int side,Policy policy,Terrain terrain,double wall,boolean roof,double verticalWall){
        double nx=side*((1-f)*a.rightX()+f*b.rightX()),nz=side*((1-f)*a.rightZ()+f*b.rightZ());
        var len=Math.hypot(nx,nz);
        if(len<1e-9)return null;
        var edge=from.mix(to,f);
        if(wall>0)edge=RoadFixtures.offset(edge,nx*RoadCut.WALL_WIDTH,0,nz*RoadCut.WALL_WIDTH);
        var end=project(edge,nx/len,nz/len,policy,terrain,wall,roof);
        if(end!=null&&roof&&end.edge().y()>edge.y()+verticalWall+1e-6){
            // Above the vertical face the roof is 0.05 m narrower. Contact the actual panel there.
            double inset=RoadCut.WALL_WIDTH-RoadCut.LINING;
            return new End(RoadFixtures.offset(end.edge(),-nx*inset,0,-nz*inset),end.outside(),end.apron(),end.material(),end.bank());
        }
        return end;
    }
    private static void cap(List<Face> out,End end,RoadRibbon.Station at,int direction,int side,NeighborCells neighbors){
        if(end.edge().y()-end.outside().y()<1e-5)return;
        // A slight batter gives the exposed end its own contact plane and prevents a
        // zero-area projection when the triangle is clipped against Minecraft cells.
        var foot=new Point3(end.edge().x()+direction*.08*at.rightZ(),end.outside().y(),
                end.edge().z()-direction*.08*at.rightX());
        capFace(out,end.edge(),end.outside(),foot,direction,side,neighbors,end.material());
        // End-straddling full cubes are omitted during construction. Close the
        // rectangular core too, including oblique cuts through the Minecraft grid.
        var top=at.center();var base=new Point3(top.x()+direction*.08*at.rightZ(),foot.y(),top.z()-direction*.08*at.rightX());
        capFace(out,end.edge(),foot,base,direction,side,neighbors,end.material());
        capFace(out,end.edge(),base,top,direction,side,neighbors,end.material());
    }
    private static void capFace(List<Face> out,Point3 a,Point3 b,Point3 c,int direction,int side,NeighborCells neighbors,String material){
        // Continue the exposed slope finish across its terminal face.
        // Both halves of an exposed cross-section face the same direction, including its lighting normal.
        if(direction*side<0)emit(out,a,c,b,material,side,neighbors,null,0,true);
        else emit(out,a,b,c,material,side,neighbors,null,0,true);
    }
    private static boolean continues(End end,RoadRibbon.Station at,int direction,int side,Policy policy,Terrain terrain,NeighborCells neighbors){
        var point=new Point3(at.center().x()+direction*.15*at.rightZ(),at.center().y(),
                at.center().z()-direction*.15*at.rightX());
        for(var contact:neighbors.at((int)Math.floor(point.x()),(int)Math.floor(point.z()))){
            var deck=contact.deck();
            if(deck.containsXZ(point)&&Math.abs(deck.yAt(point)-point.y())<.15){
                var edge=new Point3(end.edge().x()+direction*.15*at.rightZ(),
                        end.edge().y()+deck.yAt(point)-at.center().y(),end.edge().z()-direction*.15*at.rightX());
                if(project(edge,side*at.rightX(),side*at.rightZ(),policy,terrain,0,false)!=null)return true;
            }
        }
        return false;
    }
    private static Point3 ballastBase(End end){
        double drop=end.edge().y()-end.outside().y();
        return drop<=.45?end.outside():end.edge().mix(end.outside(),.45/drop);
    }
    private static End embankment(Point3 edge,double nx,double nz,Policy policy,Terrain terrain){
        // The road-intersecting column can have SR fill up to the track elevation.
        // Survey the first wholly exterior column to avoid the bed collapsing onto its own fill.
        double maximum=Math.min(policy.reach(),RailEmbankment.SLOPE_RUN*policy.height());
        double toe=maximum, y=edge.y()-maximum/RailEmbankment.SLOPE_RUN;
        for(double d=Math.min(1.5,maximum);d<=maximum;d=Math.min(maximum,d+.5)){
            int x=(int)Math.floor(edge.x()+nx*d),z=(int)Math.floor(edge.z()+nz*d);
            var ground=terrain.find(x,z,edge.y()-policy.height()*.5,policy.height()*.5+.01);
            if(ground!=null && ground.y()>=edge.y()-d/RailEmbankment.SLOPE_RUN){
                toe=Math.min(d,Math.max(0,(edge.y()-ground.y())*RailEmbankment.SLOPE_RUN));y=Math.min(edge.y(),ground.y());break;
            }
            if(d==maximum)break;
        }
        var outside=new Point3(edge.x()+nx*toe,y,edge.z()+nz*toe);
        return new End(edge,outside,outside,"minecraft:coarse_dirt");
    }
    private static End project(Point3 p,double nx,double nz,Policy policy,Terrain terrain,double wall,boolean roof){
        if(policy.mode()==Mode.EMBANKMENT&&wall==0)return embankment(p,nx,nz,policy,terrain);
        End best=null;double bestHeight=Double.NEGATIVE_INFINITY;
        double firstDistance=Double.NaN,t=0;
        double low=p.y()-policy.height(),high=p.y()+(wall>0?wall+(roof?policy.height():0):policy.height());
        for(int pass=0;pass<132 && t<=policy.reach()+1e-8;pass++){
            double x=p.x()+nx*(t+1e-7),z=p.z()+nz*(t+1e-7);
            int cx=(int)Math.floor(x),cz=(int)Math.floor(z);
            double tx=nx>0?(cx+1-p.x())/nx:nx<0?(cx-p.x())/nx:Double.POSITIVE_INFINITY;
            double tz=nz>0?(cz+1-p.z())/nz:nz<0?(cz-p.z())/nz:Double.POSITIVE_INFINITY;
            double exit=Math.min(tx,tz);
            var ground=terrain.find(cx,cz,(low+high)*.5,(high-low)*.5);
            if(ground!=null&&ground.y()>=low-1e-8&&ground.y()<=high+1e-8){
                double distance=t;
                if(t==0 && Math.abs(ground.y()-p.y())>1e-6)distance=Math.min(exit,policy.reach());
                double innerY=p.y(),outerY=ground.y();boolean outerFollowsRoad=false;
                var mat=switch(policy.mode()){case MATERIAL->policy.material();case EXTEND->"splineroads:road/asphalt";default->ground.material();};
                if(wall>0){
                    // Extend intact soil to the OUTSIDE face at the surrounding terrain elevation.
                    innerY=Math.max(p.y()-RoadEnvelope.THICKNESS,outerY);
                    distance=t;
                    if(roof&&innerY>p.y()+wall){
                        innerY=p.y()+wall;
                        if(distance<1e-6)distance=Math.min(exit,policy.reach());
                    }
                }else if(policy.mode()==Mode.AUTO&&outerY>p.y()+.45){
                    // A cut retains the block's own vertical side. A level gravel shoulder meets it.
                    distance=t;mat="minecraft:gravel";outerY=p.y();outerFollowsRoad=true;
                }
                var outside=new Point3(p.x()+nx*distance,outerY,p.z()+nz*distance);
                // Stop at the intact bank. A one-metre overshoot leaves floating shelves
                // across the next lower step, a shoreline or a missing terrain column.
                double apron=distance;
                int axis=Math.abs(nx)>1e-10&&Math.abs(outside.x()-Math.rint(outside.x()))<1e-6?1:
                        Math.abs(nz)>1e-10&&Math.abs(outside.z()-Math.rint(outside.z()))<1e-6?2:0;
                double plane=axis==1?Math.rint(outside.x()):axis==2?Math.rint(outside.z()):0;
                var end=new End(new Point3(p.x(),innerY,p.z()),outside,
                    new Point3(p.x()+nx*apron,outerY,p.z()+nz*apron),mat,new Bank(nx,nz,axis,plane,wall==0,outerFollowsRoad));
                if(policy.mode()!=Mode.AUTO)return end;
                if(wall==0){
                    // The partly excavated edge cell is only a fallback. Stop at the
                    // first complete outside column; a still taller terrace farther out
                    // must not pull the skirt across that nearer bank.
                    double closest=nx*((nx>=0?cx:cx+1)-p.x())+nz*((nz>=0?cz:cz+1)-p.z());
                    if(closest>=-1e-7){
                        // Equal-height natural ground keeps the verge's own finish; only
                        // exposed dirt adopts adjacent topsoil. The contact still stays here.
                        if(best!=null&&Math.abs(ground.y()-bestHeight)<1e-6&&!restoreTopsoil(best.material(),mat))
                            return new End(end.edge(),end.outside(),end.apron(),best.material(),end.bank());
                        return end;
                    }
                    if(best==null||ground.y()>bestHeight+1e-6||Math.abs(ground.y()-bestHeight)<1e-6&&restoreTopsoil(best.material(),mat)){
                        if(best==null)firstDistance=t;
                        best=end;bestHeight=ground.y();
                    }
                    t=exit;continue;
                }
                // The partly excavated wall column can expose a lower floor. Use the first
                // complete outside column, not the highest of several unrelated terraces.
                // A curved roof can clear multiple outside columns; keep surveying past its
                // lowered bare-soil fringe to the intact bank above the roof edge.
                if(!roof){
                    // Across a diagonal wall the second voxel can still have an excavated
                    // corner. Its exposed floor is not the bank. The nearest corner of a
                    // complete outside column is on or beyond the wall's tangent plane.
                    double nearest=nx*((nx>=0?cx:cx+1)-p.x())+nz*((nz>=0?cz:cz+1)-p.z());
                    if(nearest>=-1e-7)return end;
                }
                if(best==null)firstDistance=t;
                // Construction can backfill the road-intersecting cell with bare dirt to the same
                // elevation as the neighboring grass. Follow the intact surface across that cell.
                boolean topsoil=best!=null&&firstDistance==0&&restoreTopsoil(best.material(),mat);
                if(best==null||ground.y()>bestHeight+1e-6||Math.abs(ground.y()-bestHeight)<1e-6&&topsoil){
                    best=end;bestHeight=ground.y();
                }

            }
            t=exit;
            // Only look past the partly excavated edge cell(s) for the immediate undisturbed bank.
            if(best!=null&&t>firstDistance+1+Math.sqrt(2)+1e-7)break;
        }
        return best;
    }

    /** Repair the remainder of the voxel cut by an exposed transverse edge. Only
     * restore supported turf in the actual edge cells, never a strip across air. */
    public static List<Face> exposedEnd(RoadRibbon path,double width,boolean start,RoadCut.Layout lining,
                                        Terrain terrain,List<RoadEnvelope.Deck> neighbors) {
        var row=path.stations().get(start?0:path.stations().size()-1);
        double left=-width/2,right=width/2;
        var spans=lining.spans();
        if(!spans.isEmpty()){
            var span=spans.get(start?0:spans.size()-1);
            if(start?span.from()<=1e-6:span.to()>=path.length()-1e-6){
                if(span.left()>0)left-=RoadCut.WALL_WIDTH;
                if(span.right()>0)right+=RoadCut.WALL_WIDTH;
            }
        }
        var a=row.at(left);var b=row.at(right);
        double dx=b.x()-a.x(),dz=b.z()-a.z();
        double length=Math.hypot(dx,dz);
        if(length<1e-6)return List.of();
        // At a corner the side skirt can stop in a second excavated cell just
        // beyond the finite end segment. Follow the end plane for at most a
        // cell diagonal, and retain only cells also cut by the road footprint.
        double pad=Math.sqrt(2)/length;
        var from=a.mix(b,-pad);var to=a.mix(b,1+pad);
        var cuts=new TreeSet<Double>();cuts.add(-pad);cuts.add(1+pad);
        if(Math.abs(dx)>1e-8)for(int i=(int)Math.floor(Math.min(from.x(),to.x()))+1;i<Math.max(from.x(),to.x());i++)cuts.add((i-a.x())/dx);
        if(Math.abs(dz)>1e-8)for(int i=(int)Math.floor(Math.min(from.z(),to.z()))+1;i<Math.max(from.z(),to.z());i++)cuts.add((i-a.z())/dz);
        var out=new ArrayList<Face>();var nearby=new NeighborCells(neighbors);
        double last=-pad;
        for(double next:cuts){
            if(next-last<1e-8)continue;
            var center=a.mix(b,(last+next)/2);last=next;
            int x=(int)Math.floor(center.x()),z=(int)Math.floor(center.z());
            double lateral=((x+.5-a.x())*dx+(z+.5-a.z())*dz)/length;
            double extent=(Math.abs(dx)+Math.abs(dz))/(2*length);
            if(lateral+extent<=1e-8||lateral-extent>=length-1e-8)continue;
            var mid=a.mix(b,Math.max(0,Math.min(1,lateral/length)));
            var floor=terrain.find(x,z,mid.y(),1.51);
            if(floor==null||floor.y()<mid.y()-1.5||floor.y()>mid.y()+1e-6)continue;
            Ground verge=null;
            for(int r=1;r<=2&&verge==null;r++)for(int u=-r;u<=r&&verge==null;u++)for(int v=-r;v<=r;v++){
                if(Math.max(Math.abs(u),Math.abs(v))!=r||(start?1:-1)*(dx*v-dz*u)<=1e-8)continue;
                var g=terrain.find(x+u,z+v,mid.y(),.51);
                if(g!=null&&g.y()>=floor.y()&&g.y()>=mid.y()-.5&&g.y()<=mid.y()+.5&&g.y()-floor.y()<=1+1e-6
                        &&restoreTopsoil("minecraft:dirt",g.material())){verge=g;break;}
            }
            if(verge==null||floor.y()==verge.y()&&!restoreTopsoil(floor.material(),verge.material()))continue;
            // Grid corners meet the actual bank; only vertices clipped on the end
            // line meet the deck. A flat patch at a recessed deck's elevation
            // exposes dirt and samples light inside the uncut blocks on one end.
            double y=verge.y();
            var square=List.of(new Point3(x,y,z),new Point3(x+1,y,z),new Point3(x+1,y,z+1),new Point3(x,y,z+1));
            var poly=new ArrayList<>(clip(square,a,b,start?1:-1));
            if(!RoadEnvelope.hasArea(poly))continue;
            // Fan from an exterior grid vertex. Split the clipped line at the
            // actual two corners so the deck height stops at the edge of pavement.
            int anchor=0;
            for(int i=1;i<poly.size();i++)if(Math.abs(cross(a,b,poly.get(i)))>
                    Math.abs(cross(a,b,poly.get(anchor))))anchor=i;
            Collections.rotate(poly,-anchor);
            double previous=Double.NaN;
            for(int i=0;i<poly.size();i++){
                var p=poly.get(i);
                if(Math.abs(cross(a,b,p))>=1e-7){previous=Double.NaN;continue;}
                double t=((p.x()-a.x())*dx+(p.z()-a.z())*dz)/(dx*dx+dz*dz);
                if(t>=-1e-8&&t<=1+1e-8)poly.set(i,new Point3(p.x(),a.y()+t*(b.y()-a.y()),p.z()));
                // The two cuts can share a cell on a narrow path. Keep polygon order.
                for(int j=0;j<2;j++){
                    int corner=previous<t?j:1-j;
                    if(Math.min(previous,t)<corner-1e-8&&Math.max(previous,t)>corner+1e-8){
                        poly.add(i,corner==0?a:b);
                        i++;
                    }
                }
                previous=t;
            }
            for(int i=2;i<poly.size();i++)emit(out,poly.get(0),poly.get(i-1),poly.get(i),verge.material(),start?-1:1,nearby);
        }
        return List.copyOf(out);
    }

    private static boolean restoreTopsoil(String current,String surface){
        return current.equals("minecraft:dirt")&&(surface.equals("minecraft:grass_block")
            ||surface.equals("minecraft:podzol")||surface.equals("minecraft:mycelium"));
    }
    private static double cross(Point3 a,Point3 b,Point3 p){return (b.x()-a.x())*(p.z()-a.z())-(b.z()-a.z())*(p.x()-a.x());}
    private static List<Point3> clip(List<Point3> poly,Point3 a,Point3 b,double sign){
        if(poly.isEmpty())return poly;
        var result=new ArrayList<Point3>();var prev=poly.get(poly.size()-1);double last=sign*cross(a,b,prev);
        for(var p:poly){
            double d=sign*cross(a,b,p);
            if((d<0)!=(last<0))result.add(prev.mix(p,last/(last-d)));
            if(d>=0)result.add(p);prev=p;last=d;
        }
        return result;
    }
    private record Contact(RoadEnvelope.Deck deck,double low,double high){}
    private static final class NeighborCells{
        private final List<RoadEnvelope.Deck> decks;
        private final Map<Footprint.Cell,List<Contact>> clipped=new HashMap<>();
        private final Map<Footprint.Cell,List<RoadEnvelope.Deck>> chunks=new HashMap<>();
        NeighborCells(List<RoadEnvelope.Deck> decks){this.decks=decks;}
        private List<RoadEnvelope.Deck> inChunk(Footprint.Cell chunk){
            double x=chunk.x()*16.0,z=chunk.z()*16.0;
            var candidates=new ArrayList<RoadEnvelope.Deck>();
            for(var d:decks){
                var a=d.a();var b=d.b();var c=d.c();
                if(Math.max(a.x(),Math.max(b.x(),c.x()))>x&&Math.min(a.x(),Math.min(b.x(),c.x()))<x+16
                        &&Math.max(a.z(),Math.max(b.z(),c.z()))>z&&Math.min(a.z(),Math.min(b.z(),c.z()))<z+16)
                    candidates.add(d);
            }
            return candidates;
        }
        List<Contact> at(int x,int z){
            if(decks.isEmpty())return List.of();
            return clipped.computeIfAbsent(new Footprint.Cell(x,z),cell->{
                var local=new ArrayList<Contact>();
                var candidates=chunks.computeIfAbsent(new Footprint.Cell(x>>4,z>>4),this::inChunk);
                for(var deck:candidates){
                    var heights=deck.heights(x,z,x+1,z+1);
                    if(heights!=null)local.add(new Contact(deck,heights[0],heights[1]));
                }
                return local;
            });
        }
    }
    private static void emit(List<Face> out,Point3 a,Point3 b,Point3 c,String material,int side,NeighborCells neighbors){
        emit(out,a,b,c,material,side,neighbors,null,0);
    }
    private static void emit(List<Face> out,Point3 a,Point3 b,Point3 c,String material,int side,NeighborCells neighbors,Terrain terrain,double searchHeight){
        emit(out,a,b,c,material,side,neighbors,terrain,searchHeight,false);
    }
    private static void emit(List<Face> out,Point3 a,Point3 b,Point3 c,String material,int side,NeighborCells neighbors,Terrain terrain,double searchHeight,boolean endCap){
        if(Math.abs(cross(a,b,c))<1e-9)return;
        int minX=(int)Math.floor(Math.min(a.x(),Math.min(b.x(),c.x()))),maxX=(int)Math.ceil(Math.max(a.x(),Math.max(b.x(),c.x())));
        int minZ=(int)Math.floor(Math.min(a.z(),Math.min(b.z(),c.z()))),maxZ=(int)Math.ceil(Math.max(a.z(),Math.max(b.z(),c.z())));
        for(int x=minX;x<maxX;x++)for(int z=minZ;z<maxZ;z++){
            var sw=new Point3(x,0,z);var se=new Point3(x+1,0,z);var ne=new Point3(x+1,0,z+1);var nw=new Point3(x,0,z+1);
            var cell=clip(clip(clip(clip(List.of(a,b,c),sw,se,1),se,ne,1),ne,nw,1),nw,sw,1);
            if(!RoadEnvelope.hasArea(cell))continue;
            if(terrain!=null){
                double top=Double.NEGATIVE_INFINITY,bottom=Double.POSITIVE_INFINITY;
                for(var vertex:cell){top=Math.max(top,vertex.y());bottom=Math.min(bottom,vertex.y());}
                double slack=1e-6,limit=(top-bottom+searchHeight)*.5+slack;
                var ground=terrain.find(x,z,(bottom+top+searchHeight)*.5,limit);
                if(ground!=null&&(ground.y()>top+slack||ground.y()>=top-slack&&!restoreTopsoil(ground.material(),material)))continue;
                if(ground!=null&&ground.y()>bottom+slack){
                    cell=aboveTerrain(cell,ground.y());
                    if(!RoadEnvelope.hasArea(cell))continue;
                }
            }
            List<List<Point3>> fragments=List.of(cell);
            for(var contact:neighbors.at(x,z)){
                var deck=contact.deck();
                if(endCap){
                    if(contact.high()+deck.clearance()<Math.min(a.y(),Math.min(b.y(),c.y()))-1e-6
                            ||contact.low()-deck.thickness()>Math.max(a.y(),Math.max(b.y(),c.y()))+1e-6)continue;
                }else if(contact.high()<Math.min(a.y(),Math.min(b.y(),c.y()))-RoadEnvelope.THICKNESS||
                        contact.low()>Math.max(a.y(),Math.max(b.y(),c.y()))+RoadEnvelope.THICKNESS)continue;
                double sign=Math.signum(cross(deck.a(),deck.b(),deck.c()));var parts=new ArrayList<List<Point3>>();
                var edges=List.of(deck.a(),deck.b(),deck.c());
                for(var poly:fragments){
                    // A deck sharing the block can still miss this fragment entirely.
                    // Splitting by its infinite edge lines in that case multiplies fragments without removing area.
                    var shared=poly;
                    for(int i=0;i<3&&RoadEnvelope.hasArea(shared);i++)shared=clip(shared,edges.get(i),edges.get((i+1)%3),sign);
                    if(!RoadEnvelope.hasArea(shared)){parts.add(poly);continue;}
                    var interior=poly;
                    for(int i=0;i<3&&RoadEnvelope.hasArea(interior);i++){
                        var u=edges.get(i);var v=edges.get((i+1)%3);var exterior=clip(interior,u,v,-sign);
                        if(RoadEnvelope.hasArea(exterior))parts.add(exterior);interior=clip(interior,u,v,sign);
                    }
                    if(endCap&&RoadEnvelope.hasArea(interior)){
                        // An abutment belongs below its own deck. Only remove the actual
                        // pavement/clearance volume of another road, not its whole XZ shadow.
                        var below=heightClip(interior,deck,-deck.thickness()-1e-6,true);
                        var above=heightClip(interior,deck,deck.clearance()+1e-6,false);
                        if(RoadEnvelope.hasArea(below))parts.add(below);
                        if(RoadEnvelope.hasArea(above))parts.add(above);
                    }
                }
                fragments=parts;if(parts.isEmpty())break;
            }
            for(var poly:fragments)for(int i=2;i<poly.size();i++){
                if(Math.abs(cross(poly.get(0),poly.get(i-1),poly.get(i)))>1e-9)
                    out.add(new Face(poly.get(0),poly.get(i-1),poly.get(i),x,z,material,side,endCap));
            }
        }
    }
    private static List<Point3> aboveTerrain(List<Point3> polygon,double height){
        var result=new ArrayList<Point3>();var previous=polygon.get(polygon.size()-1);
        double old=previous.y()-height;
        for(var point:polygon){
            double current=point.y()-height;
            if((old<0)!=(current<0))result.add(previous.mix(point,old/(old-current)));
            if(current>=0)result.add(point);
            previous=point;old=current;
        }
        return result;
    }
    private static List<Point3> heightClip(List<Point3> input,RoadEnvelope.Deck deck,double limit,boolean below){
        if(input.isEmpty())return input;
        var result=new ArrayList<Point3>();var previous=input.get(input.size()-1);
        double old=previous.y()-deck.yAt(previous)-limit;
        for(var point:input){
            double current=point.y()-deck.yAt(point)-limit;
            if((old<0)!=(current<0))result.add(previous.mix(point,old/(old-current)));
            if(below?current<=0:current>=0)result.add(point);
            previous=point;old=current;
        }
        return result;
    }
    private BoundaryMesh(){}
}
