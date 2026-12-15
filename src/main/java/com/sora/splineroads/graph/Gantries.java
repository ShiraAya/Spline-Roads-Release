package com.sora.splineroads.graph;

import java.util.*;

/** Frames follow a road's local axes. Text, supports and physical clearances use the same station. */
public final class Gantries {
    public enum Kind {
        FRAME("设备框架"), SIGN("指路龙门架"), EXIT("出口预告"), SPEED("限速牌"), JUNCTION("枢纽预告"), LANE("车道指示"),INTERSECTION("路口预告"), FORK("分流告示牌"),
        TOLL_ADVANCE("收费站预告"), SERVICE_AREA("服务区指示");
        public boolean available(){return this!=EXIT&&this!=JUNCTION&&this!=FORK;}
        public final String label;Kind(String label){this.label=label;}
    }
    /** Suggested clearance for a newly created sign; saved/user-entered values remain authoritative. */
    public static double defaultClearance(Kind kind){return AdvanceSigns.kind(kind)?7.0:5.6;}
    public record LanePanel(String vehicle,String translation,String maximum,String minimum,boolean closed){
        public LanePanel{
            vehicle=Gantry.check(vehicle);translation=Gantry.check(translation);
            maximum=speed(maximum);minimum=speed(minimum);
        }
        private static String speed(String s){if(s==null||!s.matches("[0-9]{0,3}"))throw new IllegalArgumentException("限速须为零至三位数字");return s;}
    }
    /** Surveyed asphalt triangles, relative to the pole. They are full road slabs, not paint or an underside bracket. */
    public record PadFace(Point3 a,Point3 b,Point3 c){
        public PadFace{a=ForkPost.canonicalZero(a);b=ForkPost.canonicalZero(b);c=ForkPost.canonicalZero(c);}
        public RoadEnvelope.Deck deck(Point3 origin){return new RoadEnvelope.Deck(origin.add(a),origin.add(b),origin.add(c),0,-1);}
    }
    public record ForkPost(double rightX,double rightZ,boolean hidden,List<PadFace> pavement){
        public ForkPost(double rightX,double rightZ,boolean hidden){this(rightX,rightZ,hidden,List.of());}
        private static Point3 canonicalZero(Point3 point){
            if(point==null||Double.doubleToRawLongBits(point.x())!=Long.MIN_VALUE
                    &&Double.doubleToRawLongBits(point.y())!=Long.MIN_VALUE&&Double.doubleToRawLongBits(point.z())!=Long.MIN_VALUE)return point;
            return new Point3(point.x()==0?0:point.x(),point.y()==0?0:point.y(),point.z()==0?0:point.z());
        }
        public ForkPost{
            if(Math.abs(Math.hypot(rightX,rightZ)-1)>1e-5||!Double.isFinite(rightX)||!Double.isFinite(rightZ))throw new IllegalArgumentException("告示牌朝向无效");
            if(rightX==0)rightX=0;if(rightZ==0)rightZ=0;
            pavement=List.copyOf(pavement);
            if(pavement.size()>512)throw new IllegalArgumentException("告示牌路面平台超出预算");
        }
    }
    public record Gantry(UUID id,Point3 anchor,double clearance,Kind kind,boolean reverse,String text,String secondary,
                         double viewDistance,Map<String,LanePanel> lanes,int branches,List<GuideSigns.Branch> routes,Map<String,GuideSigns.Legend> legends,ForkPost post,boolean sidewalkFeet,FacilityTransform.Pose pose,AdvanceSigns.Options advance){
        public Gantry(UUID id,Point3 anchor,double clearance,Kind kind,boolean reverse,String text,String secondary,double viewDistance,Map<String,LanePanel> lanes,int branches,List<GuideSigns.Branch> routes,Map<String,GuideSigns.Legend> legends,ForkPost post,boolean sidewalkFeet,FacilityTransform.Pose pose){
            this(id,anchor,clearance,kind,reverse,text,secondary,viewDistance,lanes,branches,routes,legends,post,sidewalkFeet,pose,AdvanceSigns.Options.DEFAULT);
        }
        public Gantry(UUID id,Point3 anchor,double clearance,Kind kind,boolean reverse,String text,String secondary,double viewDistance,Map<String,LanePanel> lanes,int branches,List<GuideSigns.Branch> routes,Map<String,GuideSigns.Legend> legends,ForkPost post,boolean sidewalkFeet){
            this(id,anchor,clearance,kind,reverse,text,secondary,viewDistance,lanes,branches,routes,legends,post,sidewalkFeet,FacilityTransform.Pose.IDENTITY);
        }
        public Gantry withPose(FacilityTransform.Pose value){return new Gantry(id,anchor,clearance,kind,reverse,text,secondary,viewDistance,lanes,branches,routes,legends,post,sidewalkFeet,value,advance);}
        public Gantry withAdvance(AdvanceSigns.Options value){return new Gantry(id,anchor,clearance,kind,reverse,text,secondary,viewDistance,lanes,branches,routes,legends,post,sidewalkFeet,pose,value);}
        public Gantry(UUID id,Point3 anchor,double clearance,Kind kind,boolean reverse,String text,String secondary,double viewDistance,Map<String,LanePanel> lanes,int branches,List<GuideSigns.Branch> routes,Map<String,GuideSigns.Legend> legends,ForkPost post){
            this(id,anchor,clearance,kind,reverse,text,secondary,viewDistance,lanes,branches,routes,legends,post,true);
        }
        public Gantry(UUID id,Point3 anchor,double clearance,Kind kind,boolean reverse,String text,String secondary,double viewDistance,Map<String,LanePanel> lanes,int branches,List<GuideSigns.Branch> routes,Map<String,GuideSigns.Legend> legends){
            this(id,anchor,clearance,kind,reverse,text,secondary,viewDistance,lanes,branches,routes,legends,null);
        }
        public Gantry withPost(Point3 foot,ForkPost mount){return new Gantry(id,foot,clearance,kind,reverse,text,secondary,viewDistance,lanes,branches,routes,legends,mount,sidewalkFeet,pose,advance);}
        public Gantry(UUID id,Point3 anchor,double clearance,Kind kind,boolean reverse,String text,String secondary,double viewDistance,Map<String,LanePanel> lanes,int branches){
            this(id,anchor,clearance,kind,reverse,text,secondary,viewDistance,lanes,branches,List.of(),Map.of());
        }
        public Gantry withRoutes(List<GuideSigns.Branch> value){
            int mask=0;for(var b:value)mask|=b.side()==0?THROUGH:b.side()<0?LEFT:RIGHT;
            return new Gantry(id,anchor,clearance,kind,reverse,text,secondary,viewDistance,lanes,mask,value,legends,post,sidewalkFeet,pose,advance);
        }
        public Gantry withLegends(Map<String,GuideSigns.Legend> value){
            return new Gantry(id,anchor,clearance,kind,reverse,text,secondary,viewDistance,lanes,branches,routes,value,post,sidewalkFeet,pose,advance);
        }
        public GuideSigns.Legend legend(String key){
            var saved=legends.get(key);if(saved!=null)return saved;
            boolean primary=key.equals("through")||(!routes.isEmpty()&&routes.stream().noneMatch(b->b.side()==0)&&routes.get(0).id().equals(key));
            return primary?GuideSigns.Legend.EMPTY.with(GuideSigns.Field.MAIN,text).with(GuideSigns.Field.SUB,secondary):GuideSigns.Legend.EMPTY;
        }
        public Gantry(UUID id,Point3 anchor,double clearance,Kind kind,boolean reverse,String text,String secondary,double viewDistance,Map<String,LanePanel> lanes){
            this(id,anchor,clearance,kind,reverse,text,secondary,viewDistance,lanes,0);
        }
        public boolean needsBranches(){return kind==Kind.EXIT||kind==Kind.JUNCTION||kind==Kind.INTERSECTION||kind==Kind.FORK;}
        public Gantry withBranches(int value){return value==branches?this:new Gantry(id,anchor,clearance,kind,reverse,text,secondary,viewDistance,lanes,value,List.of(),legends,post,sidewalkFeet,pose,advance);}
        public Gantry(UUID id,Point3 anchor,double clearance,Kind kind,boolean reverse,String text,String secondary,double viewDistance){
            this(id,anchor,clearance,kind,reverse,text,secondary,viewDistance,Map.of());
        }
        public LanePanel panel(String lane){
            return lanes.getOrDefault(lane,new LanePanel(text.matches("[0-9]{1,3}")?"":text,secondary.matches("[0-9]{1,3}")?"":secondary,
                text.matches("[0-9]{1,3}")?text:"",secondary.matches("[0-9]{1,3}")?secondary:"",false));
        }
        public Gantry{
            Objects.requireNonNull(id);Objects.requireNonNull(kind);if(branches<0||branches>7)throw new IllegalArgumentException("指路方向无效");text=check(text);secondary=check(secondary);
            Objects.requireNonNull(anchor);Objects.requireNonNull(pose);Objects.requireNonNull(advance);lanes=Map.copyOf(lanes);
            routes=List.copyOf(routes);legends=Map.copyOf(legends);
            if(routes.size()>16||routes.stream().map(GuideSigns.Branch::id).distinct().count()!=routes.size()||legends.size()>64||legends.keySet().stream().anyMatch(k->k.isBlank()||k.length()>100))throw new IllegalArgumentException("指路牌分支信息无效");
            if(lanes.size()>128||lanes.keySet().stream().anyMatch(s->s.isBlank()||s.length()>128))throw new IllegalArgumentException("标牌车道无效");
            if(!Double.isFinite(clearance)||clearance<=0||
                !Double.isFinite(viewDistance)||viewDistance<=0)throw new IllegalArgumentException("龙门架锚点、净高或可见距离无效");
        }
        static String check(String s){
            if(s==null||s.codePointCount(0,s.length())>128||s.codePoints().anyMatch(Character::isISOControl))throw new IllegalArgumentException("标牌文字无效");
            return s.strip();
        }
        public Gantry translate(Point3 offset,boolean duplicate){
            return new Gantry(duplicate?UUID.randomUUID():id,RoadFixtures.offset(anchor,offset.x(),offset.y(),offset.z()),clearance,kind,reverse,text,secondary,viewDistance,lanes,kind.available()?0:branches,kind.available()?List.of():routes,legends,post,sidewalkFeet,pose,advance);
        }
    }
    public record Inscription(Point3 center,double yaw,double width,double height,String text,int color,double visible,double pitch,boolean fitInk){
        public Inscription(Point3 center,double yaw,double width,double height,String text,int color,double visible,double pitch){
            this(center,yaw,width,height,text,color,visible,pitch,false);
        }
        public Inscription(Point3 center,double yaw,double width,double height,String text,int color,double visible){this(center,yaw,width,height,text,color,visible,0);}
    }
    public static double project(RoadRibbon path,Point3 anchor){
        var stations=path.stations();double closest=Double.POSITIVE_INFINITY,meter=0;
        for(int i=1;i<stations.size();i++){
            var a=stations.get(i-1);var b=stations.get(i);var p=a.center();var q=b.center();
            double x=q.x()-p.x(),y=q.y()-p.y(),z=q.z()-p.z(),l=x*x+y*y+z*z;if(l<1e-14)continue;
            double t=Math.max(0,Math.min(1,((anchor.x()-p.x())*x+(anchor.y()-p.y())*y+(anchor.z()-p.z())*z)/l));
            double d=p.mix(q,t).distance(anchor);if(d<closest){closest=d;meter=a.length()+(b.length()-a.length())*t;}
        }
        return meter;
    }
    public static List<Gantry> within(List<Gantry> source,RoadRibbon path,double start,double end,boolean last){
        var out=new ArrayList<Gantry>();
        for(var g:source){
            double at=project(path,g.anchor());
            if(at<start-1e-7||(!last&&at>=end-1e-7)||at>end+1e-7)continue;
            out.add(g);
        }
        return List.copyOf(out);
    }
    private record Frame(RoadRibbon.Station station,double half,boolean reverse){
        Point3 at(double lateral,double ahead,double lift){
            double x=station.rightX(),z=station.rightZ(),f=reverse?-ahead:ahead,l=reverse?-lateral:lateral;
            return RoadFixtures.offset(station.center(),x*l+z*f,lift,z*l-x*f);
        }
        void bar(List<RoadFixtures.Part> out,double x1,double y1,double z1,double x2,double y2,double z2,double w,double h,int color){
            var material=switch(color){
                case 0xffc3cdcf,0xff697c82->RoadFixtures.Surface.SIGN_METAL;
                case 0xffb9b9ad->RoadFixtures.Surface.CONCRETE;
                default->RoadFixtures.Surface.SIGN_BOARD;
            };
            out.add(new RoadFixtures.Part(at(x1,z1,y1),at(x2,z2,y2),w,h,color,true,true).withSurface(material));
        }
        void support(List<RoadFixtures.Part> parts,Foot foot,double lift,double width,double height,int color){
            bar(parts,foot.x(),foot.height()+lift,0,foot.x(),foot.height()+lift,0,width,height,color);
            if(foot.onWalk()){
                int last=parts.size()-1;
                parts.set(last,parts.get(last).asCurbPost());
            }
        }
        void forkPost(List<RoadFixtures.Part> out,Gantry sign,double width,double height,int color){
            double half=width/2;
            var corners=List.of(at(-half,-half,0),at(half,-half,0),at(half,half,0),at(-half,half,0)).stream()
                .map(p->new Point3(p.x(),SignPavement.height(sign,p),p.z())).toList();
            var a=corners.get(0).mix(corners.get(1),.5);var b=corners.get(3).mix(corners.get(2),.5);
            out.add(new RoadFixtures.Part(a,b,width,height,color,true,true,corners.get(1).sub(corners.get(0)).mul(1/width),
                corners.get(2).sub(corners.get(3)).mul(1/width)).withSurface(RoadFixtures.Surface.SIGN_METAL));
        }
    }
    private static Frame frame(Gantry g,RoadRibbon path,double width){
        var station=g.post()!=null&&!g.kind().available()?new RoadRibbon.Station(g.anchor(),g.post().rightX(),g.post().rightZ(),0):path.station(project(path,g.anchor()));
        return new Frame(station,g.kind()==Kind.FORK?0:width/2+1.3,g.kind()!=Kind.FORK&&g.reverse());
    }
    /** Ground anchor for manual movement; unlike the road station it includes the saved offset. */
    public static Point3 foot(Gantry g,RoadRibbon path){return frame(g,path,0).station.center().add(g.pose().offset());}
    public static List<Point3> supportFeet(Gantry g,RoadRibbon path,CrossSection profile){
        var frame=frame(g,path,profile.width());
        if(g.kind()==Kind.FORK)return List.of(frame.station.center().add(g.pose().offset()));
        return List.of(-1,1).stream().map(side->footing(frame,profile,side,g.sidewalkFeet()))
            .map(foot->frame.at(foot.x(),0,foot.height()))
            .map(p->FacilityTransform.around(p,frame.station.center(),g.pose().rotation(),g.pose().offset())).toList();
    }
    public record Sightline(RoadRibbon path,double station,int direction,double left,double right){
        public boolean blocks(Point3 foot){
            double d=project(path,foot);var at=path.station(d);var delta=foot.sub(at.center());
            double along=delta.x()*at.rightZ()-delta.z()*at.rightX();
            double before=direction*(station-d-along);
            double across=direction*(delta.x()*at.rightX()+delta.z()*at.rightZ());
            return before>=-3&&before<=24&&Math.abs(delta.y())<3&&across>=left-3.1&&across<=right+3.1;
        }
    }
    public static List<Sightline> sightlines(RoadGraph.Segment road){
        var result=new ArrayList<Sightline>();var profile=road.edge().profile();var path=road.ribbon();
        for(var sign:road.edge().gantries())if(sign.kind()==Kind.INTERSECTION){
            double d=project(path,sign.anchor());
            for(var board:boards(sign,profile))result.add(new Sightline(path,d,sign.reverse()?-1:1,board.x()-board.width()/2,board.x()+board.width()/2));
        }
        return result;
    }
    private record Board(String lane,double x,double width,boolean shoulder){}
    private static List<Board> boards(Gantry g,CrossSection profile){
        if(g.needsBranches()&&g.branches()==0)return List.of();
        if(g.kind()==Kind.FORK){
            var keys=g.routes().stream().sorted(Comparator.comparingInt(GuideSigns.Branch::side).thenComparing(GuideSigns.Branch::id)).toList();
            var result=new ArrayList<Board>();
            for(int i=0;i<keys.size();i++){
                // A single exit plate is cantilevered beside its pole. A two-way
                // fork keeps one plate on either side of the common support.
                double center=keys.size()==1?(keys.get(i).side()<0?-1:1)*2.55:(i-(keys.size()-1)/2.)*4.7;
                result.add(new Board(keys.get(i).id(),center,4.15,false));
            }
            return result;
        }
        if(g.kind()!=Kind.SPEED&&g.kind()!=Kind.LANE){
            var direction=g.reverse()?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
            var lanes=LaneTapers.lanes(profile).stream().filter(l->l.flow()==direction).toList();
            if(lanes.isEmpty())return List.of();
            var first=lanes.get(0);var last=lanes.get(lanes.size()-1);
            double lo=first.center()-first.width()/2,hi=last.center()+last.width()/2;
            double center=(lo+hi)/2*(g.reverse()?-1:1);
            if(AdvanceSigns.kind(g.kind()))return List.of(new Board("",center,AdvanceSigns.width(g.kind(),g.advance()),false));
            if(g.kind()==Kind.JUNCTION)return List.of(new Board("",center,4+(GuideSigns.columns(g.routes())-1)*3.9,false));
            if(g.kind()==Kind.EXIT&&!g.routes().isEmpty()){
                var ordered=new ArrayList<>(g.routes());
                ordered.sort(Comparator.comparingInt(GuideSigns.Branch::side).thenComparing(GuideSigns.Branch::id));
                // Give each branch a separate panel. Outer exits occupy their lanes, through uses the remaining span.
                var weights=new ArrayList<Double>();
                double laneWidth=0;
                for(var branch:ordered){
                    double share=lanes.stream().filter(l->l.id().equals(branch.lane())).mapToDouble(LaneTapers.Lane::width).findFirst().orElse((hi-lo)/lanes.size());
                    if(branch.side()!=0)laneWidth+=share;
                    weights.add(share);
                }
                for(int i=0;i<ordered.size();i++)if(ordered.get(i).side()==0)
                    weights.set(i,Math.max((hi-lo)/lanes.size(),hi-lo-laneWidth));
                double total=weights.stream().mapToDouble(Double::doubleValue).sum(),cursor=center-(hi-lo)/2;
                var panels=new ArrayList<Board>();
                for(int i=0;i<ordered.size();i++){
                    double slot=(hi-lo)*weights.get(i)/total;
                    panels.add(new Board(ordered.get(i).id(),cursor+slot/2,Math.max(.3,Math.min(7.8,slot-.20)),false));cursor+=slot;
                }
                return panels;
            }
            return List.of(new Board("",center,Math.min(7.8,Math.max(1.2,hi-lo-.25)),false));
        }
        var result=new ArrayList<Board>();double left=-profile.width()/2;
        var flow=g.reverse()?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;
        for(var band:profile.bands()){
            if((band.kind()==CrossSection.Kind.MOTOR||band.kind()==CrossSection.Kind.BUS)&&band.direction().permits(flow)){
                double x=(left+band.width()/2)*(g.reverse()?-1:1);
                result.add(new Board(band.id(),x,g.kind()==Kind.LANE?Math.min(1.3,Math.max(.2,band.width()-.2)):Math.min(3.4,Math.max(1.2,band.width()-.22)),false));
            }
            left+=band.width();
        }
        if(!result.isEmpty()){
            var outer=profile.bands().get(g.reverse()?0:profile.bands().size()-1);
            if(outer.kind()==CrossSection.Kind.SHOULDER&&outer.width()>.55)
                result.add(new Board(outer.id(),(profile.width()-outer.width())/2,g.kind()==Kind.LANE?1.2:Math.max(1.2,outer.width()-.16),true));
        }
        return List.copyOf(result);
    }
    public static boolean hidden(Gantry g){return g.post()!=null&&g.post().hidden();}
    public static Gantry visibility(Gantry g,boolean hidden){
        if(hidden(g)==hidden)return g;
        var post=g.post();
        return g.withPost(g.anchor(),new ForkPost(post==null?1:post.rightX(),post==null?0:post.rightZ(),hidden,post==null?List.of():post.pavement()));
    }
    private record Foot(double x,double height,boolean onWalk) {}

    private static Foot footing(Frame frame,CrossSection profile,int frameSide,boolean sidewalkFeet) {
        if(!sidewalkFeet)return new Foot(frameSide*frame.half,0,false);
        int roadSide=frame.reverse ? -frameSide : frameSide;
        var bands=profile.bands();
        double outer=profile.width()/2;
        // Footprints are world-aligned squares; allow their full projection on diagonal streets.
        double margin=.6*(Math.abs(frame.station.rightX())+Math.abs(frame.station.rightZ()));
        for(int i=0;i<bands.size();i++){
            var band=bands.get(roadSide<0 ? i : bands.size()-1-i);
            if(band.kind()==CrossSection.Kind.MOTOR||band.kind()==CrossSection.Kind.BUS)break;
            double inner=outer-band.width();
            if(band.kind()==CrossSection.Kind.WALK && band.width()>=2*margin){
                double offset=inner+Math.min(band.width()/2,margin+.18);
                return new Foot(frameSide*offset,band.height(),true);
            }
            outer=inner;
        }
        return new Foot(frameSide*frame.half,0,false);
    }
    public static List<Point3> markerFeet(RoadRibbon.Station station,CrossSection profile){
        var frame=new Frame(station,profile.width()/2+1.3,false);
        return List.of(-1,1).stream().map(side->footing(frame,profile,side,true))
            .map(foot->frame.at(foot.x(),0,foot.height())).toList();
    }
    public static List<RoadFixtures.Part> frameParts(Gantry g,RoadRibbon path,CrossSection profile,boolean bridge){
        if(!g.pose().equals(FacilityTransform.Pose.IDENTITY)){
            var origin=frame(g,path,profile.width()).station.center();
            return frameParts(g.withPose(FacilityTransform.Pose.IDENTITY),path,profile,bridge).stream()
                .map(p->FacilityTransform.part(p,origin,g.pose())).toList();
        }
        if(hidden(g))return List.of();
        double width=profile.width();
        // Clearance is the bottom of the plate, for every sign family. Tall
        // advance plates use the same mounting rails as ordinary guide signs:
        // increasing their artwork height must not lift the frame and leave
        // most of the plate hanging below it.
        var f=frame(g,path,width);var p=new ArrayList<RoadFixtures.Part>();double base=g.clearance()+(g.kind()==Kind.LANE?1.4:1.5);
        int steel=0xffc3cdcf,dark=0xff697c82,concrete=0xffb9b9ad,white=0xfff4f3dc;
        if(g.kind()==Kind.FORK&&(g.post()==null||g.post().hidden()||g.routes().isEmpty()))return List.of();
        if(g.kind()==Kind.FORK){
            p.addAll(SignPavement.parts(g));
            f.forkPost(p,g,.30,g.clearance()+2.55,steel);
            f.forkPost(p,g,.40,.17,dark);
            var boards=boards(g,profile);double lo=Math.min(0,boards.get(0).x()-1.8),hi=Math.max(0,boards.get(boards.size()-1).x()+1.8);
            // Both mating planes are exact: arm back=-.15 meets pole front=-.15;
            // arm front=-.31 meets the panel backing at -.31. All axes rotate together.
            for(double dy:new double[]{1.1,2.1})f.bar(p,lo,g.clearance()+dy,-.23,hi,g.clearance()+dy,-.23,.16,.17,steel);
        }else{
            var leftFoot=footing(f,profile,-1,g.sidewalkFeet());
            var rightFoot=footing(f,profile,1,g.sidewalkFeet());
            double lo=leftFoot.x(),hi=rightFoot.x();
            for(var foot:List.of(leftFoot,rightFoot)){
                double x=foot.x(),y=foot.height();
                f.support(p,foot,0,.65,Math.max(.45,base+.9-y),steel);
                f.support(p,foot,0,1.2,.45,concrete);
                // On a sidewalk the collar is embedded in the base and shares its contact plane.
                f.support(p,foot,foot.onWalk()?0:.45,.85,foot.onWalk()?.57:.12,dark);
                if(bridge&&!foot.onWalk())f.bar(p,x,-.57,0,Math.copySign(width/2-.5,x),-.57,0,1.2,.45,concrete);
            }
            boolean truss=g.kind()==Kind.FRAME;
            for(int layer=0;layer<2;layer++){
                double y=base+layer*(truss?.82:.70);
                f.bar(p,lo,y,0,hi,y,0,truss?1:.45,truss?.18:layer==0?.45:.30,steel);
            }
            int bays=Math.max(2,(int)Math.ceil((hi-lo)/2.8));
            for(int i=0;i<bays;i++)for(int side:truss?new int[]{-1,1}:new int[]{0}){
                double left=lo+(hi-lo)*i/bays,right=lo+(hi-lo)*(i+1)/bays;
                f.bar(p,left,base+(i%2==0?.18:.72),side*.42,right,base+(i%2==0?.72:.18),side*.42,.12,.10,dark);
            }
            if(truss){
                f.bar(p,lo,base-1.25,0,lo+1.6,base,0,.22,.22,steel);
                f.bar(p,hi,base-1.25,0,hi-1.6,base,0,.22,.22,steel);
            }
        }
        if(g.kind()!=Kind.FRAME)for(var board:boards(g,profile)){
            double x=board.x(),half=board.width()/2,h=panelHeight(g);
            if(g.kind()==Kind.LANE){
                for(double at:new double[]{x-.30,x+.30})f.bar(p,at,g.clearance()+1.1,-.31,at,g.clearance()+1.1,-.31,.09,.4,steel);
            }
            f.bar(p,x-half,g.clearance(),-.39,x+half,g.clearance(),-.39,.16,h,steel);
            // FORK already has two continuous support arms; do not add a second pair behind each plate.
            if(g.kind()!=Kind.FORK)for(double y:AdvanceSigns.kind(g.kind())
                    ?new double[]{base+.15,base+.80}:new double[]{g.clearance()+h*.24,g.clearance()+h*.74}){
                f.bar(p,x-half+.14,y,-.26,x+half-.14,y,-.26,.12,.10,dark);
            }
            f.bar(p,x-half,g.clearance(),-.475,x+half,g.clearance(),-.475,.024,h,g.kind()==Kind.LANE?0xff121a19:white);
            int faceColor=g.kind()==Kind.LANE?0xff1c292a:g.kind()==Kind.INTERSECTION?0xff19477e:g.kind()==Kind.SERVICE_AREA?0xff007c68:g.kind()==Kind.TOLL_ADVANCE?0xff007638:0xff1c8a36;
            f.bar(p,x-half+.09,g.clearance()+.09,-.509,x+half-.09,g.clearance()+.09,-.509,.036,h-.18,faceColor);
            if(g.kind()==Kind.EXIT||g.kind()==Kind.JUNCTION||g.kind()==Kind.FORK){
                String key=g.kind()==Kind.JUNCTION?GuideSigns.HEADER:board.lane();var legend=g.legend(key);
                if(legend.showsExit()||legend.showsDistance()){
                    double hw=accessoryWidth(g,board,legend),bottom=g.clearance()+h+.13;
                    for(double bx:new double[]{x-hw*.28,x+hw*.28})f.bar(p,bx,bottom-.32,-.31,bx,bottom-.32,-.31,.09,.65,steel);
                    f.bar(p,x-hw/2,bottom,-.39,x+hw/2,bottom,-.39,.16,.62,steel);
                    f.bar(p,x-hw/2,bottom,-.475,x+hw/2,bottom,-.475,.024,.62,white);
                    f.bar(p,x-hw/2+.055,bottom+.055,-.509,x+hw/2-.055,bottom+.055,-.509,.036,.51,0xff1c8a36);
                }
            }
        }
        return List.copyOf(p);
    }
    /** Guardrail-mounted blue/white chevron, using the same backed plates and
     * metal brackets as the editable sign family. All ink stays on the plate. */
    public static List<RoadFixtures.Part> curveChevron(RoadRibbon.Station rail,int outside,int turn,double railTop){
        var out=new ArrayList<RoadFixtures.Part>();double shift=outside*1.02;
        var center=rail.at(shift);var f=new Frame(new RoadRibbon.Station(center,rail.rightX(),rail.rightZ(),rail.length()),0,false);
        double bottom=Math.max(1.35,railTop+.22),height=1.15,half=.62;
        int metal=0xffc3cdcf,white=0xfff4f3dc,blue=0xff19477e;
        // The upright is anchored at the retained guardrail. Each bracket
        // starts inside that mast and ends flush with the back of the plate.
        double mastBase=Math.max(.4,railTop-.25),mastTop=bottom+height;
        f.bar(out,-shift,mastBase,0,-shift,mastBase,0,.11,mastTop-mastBase,metal);
        for(double up:new double[]{.16,.96}){
            f.bar(out,-shift,bottom+up,0,-shift,bottom+up,-.28,.10,.10,metal);
            f.bar(out,-shift,bottom+up,-.28,0,bottom+up,-.28,.10,.10,metal);
        }
        f.bar(out,-half,bottom,-.39,half,bottom,-.39,.16,height,metal);
        f.bar(out,-half,bottom,-.475,half,bottom,-.475,.024,height,white);
        f.bar(out,-half+.055,bottom+.055,-.509,half-.055,bottom+.055,-.509,.036,height-.11,blue);
        // One closed six-point silhouette, triangulated as two joined quads.
        // Independent stroked rectangles leave a notch at their shared tip.
        var ink=new ArrayList<Face>();double mid=bottom+height/2;
        var a=f.at(-turn*.34,-.548,mid+.40);var b=f.at(turn*.35,-.548,mid);
        var c=f.at(-turn*.34,-.548,mid-.40);var d=f.at(-turn*.43,-.548,mid-.24);
        var e=f.at(turn*.04,-.548,mid);var h=f.at(-turn*.43,-.548,mid+.24);
        ink.add(new Face(a,b,e,white));ink.add(new Face(a,e,h,white));
        ink.add(new Face(b,c,d,white));ink.add(new Face(b,d,e,white));
        var normal=new Point3(-rail.rightZ(),0,rail.rightX());
        for(var face:ink)out.add(new RoadFixtures.Part(face.a().mix(face.b(),.5),face.c(),1,.0015,face.color(),false,true,
                face.b().sub(face.a()),new Point3(0,0,0),RoadFixtures.Surface.SIGN_BOARD,normal));
        return List.copyOf(out);
    }
    private static double accessoryWidth(Gantry g,Board b,GuideSigns.Legend legend){
        if(g.kind()==Kind.JUNCTION)return legend.showsExit()&&legend.showsDistance()?3.4:legend.showsExit()?2.35:1.1;
        double full=Math.max(.25,Math.min(b.width()-.15,g.kind()==Kind.FORK?3.95:5.4));
        return legend.showsExit()&&legend.showsDistance()?full:Math.min(full,Math.max(1,full*(legend.showsExit()?.72:.34)));
    }
    private static void inscription(List<Inscription> out,Frame f,Gantry g,double yaw,String text,double x,double y,double w,double h){
        inscription(out,f,g,yaw,text,x,y,w,h,0xf6f8ee);
    }
    private static void inscription(List<Inscription> out,Frame f,Gantry g,double yaw,String text,double x,double y,double w,double h,int color){
        if(!text.isEmpty()&&w>.04)out.add(new Inscription(f.at(x,-.57,g.clearance()+y),yaw,w,h,text,color,g.viewDistance()));
    }
    private static void rectangle(List<Face> ink,Frame f,double left,double bottom,double right,double top,double depth,int color){
        var a=f.at(left,depth,bottom);var b=f.at(right,depth,bottom);var c=f.at(right,depth,top);var d=f.at(left,depth,top);
        ink.add(new Face(a,b,c,color));ink.add(new Face(a,c,d,color));
    }
    private static void routeHeader(List<Inscription> words,List<Face> ink,Frame f,Gantry g,double yaw,GuideSigns.Legend legend,double x,double y,double width,double height){
        if(!legend.showsNumber()&&!legend.showsRoadName())return;
        double badge=legend.showsNumber()?Math.min(width*.38,.9):0,left=legend.showsRoadName()?x-width/2:x-badge/2,cx=left+badge/2;
        if(ink!=null){
            double lo=y+g.clearance()-height/2,hi=lo+height;
            rectangle(ink,f,left,lo,legend.showsRoadName()?x+width/2:left+badge,hi,-.548,0xf6f8ee);
            if(legend.showsNumber()&&badge>.08)rectangle(ink,f,left+.036,lo+.036,left+badge-.036,hi-.036,-.552,0x1c8a36);
        }
        if(words!=null){
            if(legend.showsNumber())inscription(words,f,g,yaw,legend.get(GuideSigns.Field.ROUTE),cx,y,badge-.08,height*.72);
            if(legend.showsRoadName())inscription(words,f,g,yaw,legend.get(GuideSigns.Field.ROAD),x+badge/2,y+height*.18,width-badge-.08,height*.52,0x124921);
            if(legend.showsRoadName())inscription(words,f,g,yaw,legend.get(GuideSigns.Field.ROAD_SUB),x+badge/2,y-height*.28,width-badge-.08,height*.30,0x124921);
        }
    }
    private static void guideLayout(List<Inscription> words,List<Face> ink,Frame f,Gantry g,double yaw,Board b){
        boolean junction=g.kind()==Kind.JUNCTION,street=g.kind()==Kind.INTERSECTION;
        if(!street&&words!=null){
            var header=g.legend(junction?GuideSigns.HEADER:b.lane());double w=accessoryWidth(g,b,header);
            double y=panelHeight(g)+.44;boolean both=header.showsExit()&&header.showsDistance();
            if(header.showsExit())inscription(words,f,g,yaw,header.get(GuideSigns.Field.EXIT),b.x()-(both?w*.145:0),y,w*(both?.63:1)-.12,.39);
            if(header.showsDistance())inscription(words,f,g,yaw,header.get(GuideSigns.Field.DISTANCE),b.x()+(both?w*.325:0),y,w*(both?.29:1)-.09,.30);
        }
        int left=0,right=0;
        for(var branch:g.routes()){
            if(!junction&&!street&&!b.lane().equals(branch.id()))continue;
            var legend=g.legend(branch.id());boolean through=branch.side()==0;
            int column=through?0:branch.side()<0?left++:right++;
            double x,y,w,h,subY,subH;
            if(junction){
                x=b.x()+(through?-.94:branch.side()*(1.06+column*1.95));w=through?1.65:1.62;
                routeHeader(words,ink,f,g,yaw,legend,through?b.x()+.94:x,through?3.52:2.66,w,through?.58:.48);
                y=through?3.57:2.22;subY=through?3.22:1.90;h=through?.38:.33;subH=through?.25:.22;
            }else if(street){
                int same=(int)g.routes().stream().filter(r->r.side()==branch.side()).count();
                x=b.x()+branch.side()*b.width()*.31;y=through?2.98:2.34-column*(.65/Math.max(1,same-1));
                w=b.width()*(through?.34:.30);h=.3;subY=y-.32;subH=.21;
            }else{
                double span=symbolWidth(b),side=branch.side()==0?1:branch.side();
                x=b.x()-side*(span/2+.02);w=Math.max(.15,b.width()-span-.32);
                routeHeader(words,ink,f,g,yaw,legend,x,2.73,w,.72);
                y=1.88;subY=1.11;h=.75;subH=.44;
            }
            if(words!=null){
                inscription(words,f,g,yaw,legend.get(GuideSigns.Field.MAIN),x,y,w,h);
                inscription(words,f,g,yaw,legend.get(GuideSigns.Field.SUB),x,subY,w,subH);
            }
        }
    }
    private static double panelHeight(Gantry g){return AdvanceSigns.kind(g.kind())?AdvanceSigns.height(g.kind()):g.kind()==Kind.LANE?1.2:g.kind()==Kind.SPEED?2.65:g.kind()==Kind.JUNCTION?4:3.4;}
    public static List<Inscription> inscriptions(Gantry g,RoadRibbon path,CrossSection profile){
        if(!g.pose().equals(FacilityTransform.Pose.IDENTITY)){
            var origin=frame(g,path,profile.width()).station.center();
            return inscriptions(g.withPose(FacilityTransform.Pose.IDENTITY),path,profile).stream()
                .map(p->new Inscription(FacilityTransform.around(p.center(),origin,g.pose().rotation(),g.pose().offset()),p.yaw()+Math.toRadians(g.pose().rotation()*15),p.width(),p.height(),p.text(),p.color(),p.visible(),p.pitch())).toList();
        }
        double width=profile.width();
        if(hidden(g)||g.kind()==Kind.FRAME||g.kind()==Kind.LANE)return List.of();
        var f=frame(g,path,width);double yaw=Math.atan2(f.station.rightZ(),f.station.rightX())+(g.reverse()?Math.PI:0);
        int color=g.kind()==Kind.LANE?0x62f393:0xf6f8ee;
        var lines=new ArrayList<Inscription>();
        String main=g.text();
        for(var board:boards(g,profile)){
            double x=board.x(),w=board.width()-.32;
            if(AdvanceSigns.kind(g.kind())){
                for(var word:AdvanceSigns.artwork(g.kind(),g.advance(),g.text(),g.secondary()).words())
                    inscription(lines,f,g,yaw,word.text(),x+word.x(),word.y(),word.width(),word.height(),word.color());
            }else if(g.kind()==Kind.SPEED){
                var panel=g.panel(board.lane());
                String vehicle=board.shoulder()?"应急车道":panel.vehicle(),sub=board.shoulder()?"Emergency Lane":panel.translation();
                if(!vehicle.isEmpty())lines.add(new Inscription(f.at(x,-.565,g.clearance()+2.12),yaw,w,.40,vehicle,color,g.viewDistance()));
                if(!sub.isEmpty())lines.add(new Inscription(f.at(x,-.565,g.clearance()+1.66),yaw,w,.28,sub,color,g.viewDistance()));
                if(!board.shoulder()&&!panel.maximum().isEmpty())lines.add(new Inscription(f.at(x-board.width()*.29,-.565,g.clearance()+.77),yaw,w*.31,.36,panel.maximum(),0x182220,g.viewDistance()));
                if(!board.shoulder()&&!panel.minimum().isEmpty())lines.add(new Inscription(f.at(x+board.width()*.29,-.565,g.clearance()+.77),yaw,w*.31,.36,panel.minimum(),color,g.viewDistance()));
            }else if(g.needsBranches()){
                guideLayout(lines,null,f,g,yaw,board);
            }else{
                double symbolWidth=symbolWidth(board),side=guideSide(g),textX=x-side*(symbolWidth/2+.02);
                double fieldWidth=board.width()-symbolWidth-.38;
                if(!main.isEmpty())lines.add(new Inscription(f.at(textX,-.565,g.clearance()+1.88),yaw,fieldWidth,.78,main,color,g.viewDistance()));
                if(!g.secondary().isEmpty())lines.add(new Inscription(f.at(textX,-.565,g.clearance()+1.11),yaw,fieldWidth,.45,g.secondary(),color,g.viewDistance()));
            }
        }
        return List.copyOf(lines);
    }
    public record Face(Point3 a,Point3 b,Point3 c,int color,boolean plate){
        public Face(Point3 a,Point3 b,Point3 c,int color){this(a,b,c,color,false);}
    }
    public static List<Face> symbols(Gantry g,RoadRibbon path,CrossSection profile){
        if(!g.pose().equals(FacilityTransform.Pose.IDENTITY)){
            var origin=frame(g,path,profile.width()).station.center();
            return symbols(g.withPose(FacilityTransform.Pose.IDENTITY),path,profile).stream()
                .map(p->new Face(FacilityTransform.around(p.a(),origin,g.pose().rotation(),g.pose().offset()),FacilityTransform.around(p.b(),origin,g.pose().rotation(),g.pose().offset()),FacilityTransform.around(p.c(),origin,g.pose().rotation(),g.pose().offset()),p.color(),p.plate())).toList();
        }
        if(hidden(g)||g.kind()==Kind.FRAME)return List.of();
        var f=frame(g,path,profile.width());var faces=new ArrayList<Face>();
        for(var board:boards(g,profile)){
            if(AdvanceSigns.kind(g.kind())){
                for(var triangle:AdvanceSigns.artwork(g.kind(),g.advance(),g.text(),g.secondary()).triangles())
                    faces.add(new Face(f.at(board.x()+triangle.a().x(),triangle.depth(),g.clearance()+triangle.a().y()),
                        f.at(board.x()+triangle.b().x(),triangle.depth(),g.clearance()+triangle.b().y()),
                        f.at(board.x()+triangle.c().x(),triangle.depth(),g.clearance()+triangle.c().y()),triangle.color()));
                continue;
            }
            if(g.kind()!=Kind.SPEED&&g.kind()!=Kind.LANE){
                guideSymbols(faces,f,board,g);continue;
            }
            double dx=board.width()*.29,r=Math.min(.47,board.width()*.18),x=board.x(),y=g.clearance()+.77;
            if(g.kind()==Kind.LANE||board.shoulder()){
                if(board.shoulder()){
                    double cy=g.clearance()+(g.kind()==Kind.LANE?.6:.84);
                    disc(faces,f,x,cy,.43,-.534,0xca3030);disc(faces,f,x,cy,.32,-.540,g.kind()==Kind.LANE?0x121a19:0x3163a9);
                    stroke(faces,f,x-.24,cy-.24,x+.24,cy+.24,.09,0xca3030);
                    if(g.kind()==Kind.SPEED)stroke(faces,f,x-.24,cy+.24,x+.24,cy-.24,.09,0xca3030);
                }else if(g.panel(board.lane()).closed()){
                    stroke(faces,f,x-.32,g.clearance()+.28,x+.32,g.clearance()+.92,.15,0xf13835);
                    stroke(faces,f,x+.32,g.clearance()+.28,x-.32,g.clearance()+.92,.15,0xf13835);
                }else arrow(faces,f,x,g.clearance()+.99,g.clearance()+.22,.16,0x35ff66);
                continue;
            }
            disc(faces,f,x-dx,y,r,-.534,0xca3030);disc(faces,f,x-dx,y,r*.79,-.541,0xf4f3df);
            disc(faces,f,x+dx,y,r,-.534,0x3163a9);
            double lo=Math.PI-Math.asin(-.62),hi=2*Math.PI+Math.asin(-.62);
            var first=f.at(x+dx+r*Math.cos(lo),-.541,y+r*Math.sin(lo));var prev=first;
            for(int i=1;i<=24;i++){double a=lo+(hi-lo)*i/24;var next=f.at(x+dx+r*Math.cos(a),-.541,y+r*Math.sin(a));if(i>1)faces.add(new Face(first,prev,next,0xf4f3df));prev=next;}
            arrow(faces,f,x,g.clearance()+1.04,g.clearance()+.37,Math.min(.15,board.width()*.04),0xf4f3df);
        }
        // The printing pass culls back faces. Normalize the 2-D motifs here once
        // when the immutable mesh is built, including shafts drawn in either direction.
        double nx=(f.reverse?1:-1)*f.station.rightZ(),nz=(f.reverse?-1:1)*f.station.rightX();
        for(int i=0;i<faces.size();i++){
            var face=faces.get(i);var ab=face.b().sub(face.a());var ac=face.c().sub(face.a());
            double facing=(ab.y()*ac.z()-ab.z()*ac.y())*nx+(ab.x()*ac.y()-ab.y()*ac.x())*nz;
            if(facing<0)faces.set(i,new Face(face.a(),face.c(),face.b(),face.color(),face.plate()));
        }
        return List.copyOf(faces);
    }
    public static final int LEFT=1,RIGHT=2,THROUGH=4;
    private static int guideSide(Gantry g){return (g.branches()&(LEFT|RIGHT))==LEFT?-1:1;}
    private static double symbolWidth(Board board){return Math.min(1.5,board.width()*.30);}
    private static void guideSymbols(List<Face> faces,Frame f,Board b,Gantry g){
        if(g.needsBranches()){
            guideLayout(null,faces,f,g,0,b);int left=0,right=0;
            for(var branch:g.routes()){
                if(g.kind()==Kind.JUNCTION){
                    int column=branch.side()==0?0:branch.side()<0?left++:right++;
                    drawMotif(faces,f,b.x(),g.clearance(),GuideSigns.symbol(branch,column));
                }else if((g.kind()==Kind.EXIT||g.kind()==Kind.FORK)&&b.lane().equals(branch.id())){
                    double side=branch.side()==0?1:branch.side(),span=symbolWidth(b);
                    double x=b.x()+side*(b.width()/2-span/2-.12),reach=branch.side()*span*.32;
                    guideArrow(faces,f,x-reach,g.clearance()+.73,x+reach,g.clearance()+(branch.side()==0?2.85:2.47),0xf6f8ee);
                }else if(g.kind()==Kind.INTERSECTION){
                    double x=b.x(),y=g.clearance()+1.22;
                    stroke(faces,f,x,g.clearance()+.41,x,y,.13,0xf6f8ee);
                    if(branch.side()==0)guideArrow(faces,f,x,y,x,g.clearance()+2.58,0xf6f8ee);
                    else guideArrow(faces,f,x,y,x+branch.side()*b.width()*.38,y,0xf6f8ee);
                }
            }
            return;
        }
        int ink=0xf6f8ee,flags=g.needsBranches()?g.branches():THROUGH;
        double span=symbolWidth(b),x=b.x()+guideSide(g)*(b.width()/2-span/2-.12),floor=g.clearance();
        double y=floor+.73,joint=floor+1.56;
        stroke(faces,f,x,y,x,joint+.06,.17,ink);
        if((flags&THROUGH)!=0)guideArrow(faces,f,x,joint,x,floor+2.85,ink);
        for(int side:new int[]{-1,1})if((flags&(side<0?LEFT:RIGHT))!=0)
            guideArrow(faces,f,x,joint,x+side*span*.34,floor+2.47,ink);
        for(double bolt:new double[]{b.x()-b.width()/2+.16,b.x()+b.width()/2-.16})
            for(double yy:new double[]{floor+.16,floor+3.24})disc(faces,f,bolt,yy,.026,-.548,0xcfddd5);
    }
    private static void drawMotif(List<Face> faces,Frame f,double x,double y,List<Point3> stations){
        int tipIndex=stations.size()-1;var tip=stations.get(tipIndex);var before=stations.get(tipIndex-1);
        double len=Math.hypot(tip.x()-before.x(),tip.z()-before.z());
        double ux=(tip.x()-before.x())/len,uy=(tip.z()-before.z())/len,head=Math.min(.28,len*.75);
        var shaft=new ArrayList<>(stations);shaft.set(tipIndex,new Point3(tip.x()-ux*head*.88,0,tip.z()-uy*head*.88));
        Point3 prevLeft=null,prevRight=null;
        for(int i=0;i<shaft.size();i++){
            var a=shaft.get(Math.max(0,i-1));var p=shaft.get(i);var z=shaft.get(Math.min(i+1,tipIndex));
            double an=Math.hypot(p.x()-a.x(),p.z()-a.z()),bn=Math.hypot(z.x()-p.x(),z.z()-p.z());
            double ax=an>0?(p.z()-a.z())/an:0,ay=an>0?(a.x()-p.x())/an:0,bx=bn>0?(z.z()-p.z())/bn:0,by=bn>0?(p.x()-z.x())/bn:0;
            double nx=ax+bx,ny=ay+by,scale=.048/Math.max(.4,Math.max(nx*ax+ny*ay,nx*bx+ny*by));
            var l=f.at(x+p.x()+nx*scale,-.552,y+p.z()+ny*scale);var r=f.at(x+p.x()-nx*scale,-.552,y+p.z()-ny*scale);
            if(prevLeft!=null){faces.add(new Face(prevLeft,prevRight,r,0xf6f8ee));faces.add(new Face(prevLeft,r,l,0xf6f8ee));}
            prevLeft=l;prevRight=r;
        }
        double tx=x+tip.x(),ty=y+tip.z();
        faces.add(new Face(f.at(tx-ux*head-uy*.135,-.554,ty-uy*head+ux*.135),f.at(tx-ux*head+uy*.135,-.554,ty-uy*head-ux*.135),f.at(tx,-.554,ty),0xf6f8ee));
    }
    private static void guideArrow(List<Face> faces,Frame f,double x,double y,double tx,double ty,int ink){
        double dx=tx-x,dy=ty-y,len=Math.hypot(dx,dy),ux=dx/len,uy=dy/len;
        double head=Math.min(.34,len*.8),baseX=tx-ux*head,baseY=ty-uy*head;
        stroke(faces,f,x,y,baseX,baseY,.17,ink);
        faces.add(new Face(f.at(baseX-uy*.22,-.548,baseY+ux*.22),f.at(baseX+uy*.22,-.548,baseY-ux*.22),f.at(tx,-.548,ty),ink));
    }
    private static void stroke(List<Face> out,Frame f,double x,double y,double xx,double yy,double w,int color){
        double d=Math.hypot(xx-x,yy-y),rx=(yy-y)*w/(2*d),ry=(x-xx)*w/(2*d);
        var a=f.at(x+rx,-.548,y+ry);var b=f.at(x-rx,-.548,y-ry);var c=f.at(xx-rx,-.548,yy-ry);var e=f.at(xx+rx,-.548,yy+ry);
        out.add(new Face(a,b,c,color));out.add(new Face(a,c,e,color));
    }
    private static void arrow(List<Face> out,Frame f,double x,double top,double bottom,double w,int color){
        double shoulder=bottom+(top-bottom)*.43;stroke(out,f,x,top,x,shoulder,w,color);
        out.add(new Face(f.at(x-1.65*w,-.548,shoulder),f.at(x+1.65*w,-.548,shoulder),f.at(x,-.548,bottom),color));
    }
    private static void disc(List<Face> out,Frame f,double x,double y,double radius,double depth,int color){
        var center=f.at(x,depth,y);
        for(int i=0;i<32;i++){
            double a=i*Math.PI/16,b=(i+1)*Math.PI/16;
            out.add(new Face(center,f.at(x+radius*Math.cos(a),depth,y+radius*Math.sin(a)),
                f.at(x+radius*Math.cos(b),depth,y+radius*Math.sin(b)),color));
        }
    }
    private Gantries(){}
}
