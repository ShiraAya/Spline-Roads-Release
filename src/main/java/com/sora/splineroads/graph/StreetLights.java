package com.sora.splineroads.graph;

import java.util.*;

public final class StreetLights {
    public enum Side {
        OFF("关"),LEFT("左侧"),RIGHT("右侧"),BOTH("两侧");
        public final String label;
        Side(String label){this.label=label;}
        public boolean includes(int sign){return this==BOTH||(sign<0?this==LEFT:this==RIGHT);}
    }
    public record Config(Side side,double spacing,boolean sidewalk){
        public static final Config DEFAULT=new Config(Side.BOTH,24,false);
        public Config(Side side,double spacing){this(side,spacing,false);}
        public static final Config OFF=new Config(Side.OFF,24);
        public Config{
            Objects.requireNonNull(side);
            if(!Double.isFinite(spacing)||spacing<8||spacing>96)throw new IllegalArgumentException("路灯间距须为 8–96 米");
        }
    }
    /** Ordinary one-way presets use the traffic-right verge; explicit later choices stay available. */
    public static Config defaults(CrossSection profile){
        return switch(profile.oneWayFlow()){
            case FORWARD->new Config(Side.RIGHT,Config.DEFAULT.spacing(),false);
            case REVERSE->new Config(Side.LEFT,Config.DEFAULT.spacing(),false);
            case NONE,BOTH->Config.DEFAULT;
        };
    }
    /** origin is the generated slot of a manually positioned lamp, never its current pivot. */
    public record Site(Point3 foot,Point3 inward,int style,boolean bracket,Point3 origin,boolean forced){
        public Site(Point3 foot,Point3 inward,int style,boolean bracket,Point3 origin){this(foot,inward,style,bracket,origin,false);}
        public Site(Point3 foot,Point3 inward,int style,boolean bracket){this(foot,inward,style,bracket,null);}
        public Point3 anchor(){return origin==null?foot:origin;}
        public Site moved(Point3 shift,int rotation){
            var next=foot.add(shift);
            var pose=new FacilityTransform.Pose(next.sub(anchor()),rotation);
            return new Site(next,FacilityTransform.rotateVector(inward,pose.rotation()),style,bracket,anchor(),ForceBuild.enabled());
        }
        public Site(Point3 foot,Point3 inward,int style){this(foot,inward,style,style==4);}
        public Site(Point3 foot,Point3 inward){this(foot,inward,0);}
        public Site{
            if(forced&&origin==null)throw new IllegalArgumentException("强制移动的路灯缺少原始位置");
            inward=new Point3(inward.x()==0?0:inward.x(),0,inward.z()==0?0:inward.z());
            if(Math.abs(Math.hypot(inward.x(),inward.z())-1)>.001)
                throw new IllegalArgumentException("路灯方向无效");
        }
        public List<RoadFixtures.Part> parts(){
            var parts=new ArrayList<RoadFixtures.Part>();
            var base=foot.add(new Point3(0,.16,0));var shaft=foot.add(new Point3(0,1.96,0));
            var metal=RoadFixtures.Surface.METAL;
            parts.add(new RoadFixtures.Part(foot,foot,.38,.16,0xffc8cbcb,true,true).withSurface(RoadFixtures.Surface.CONCRETE));
            parts.add(new RoadFixtures.Part(base,base,.22,1.8,0xff647b8c,true,true).withSurface(metal));
            double height=style==4?6:7.5;
            parts.add(new RoadFixtures.Part(shaft,shaft,.14,height-1.96,0xffb9c0c9,true,true).withSurface(metal));
            arm(parts,inward,height,style==4?1.45:2.5,style==4?.15:.65);
            if(style==1||style==2||style==5)arm(parts,inward.mul(-1),style==2?height-1.7:height,style==2?1.7:2.5,.65);
            if(style==1||style==5){
                var p=foot.add(new Point3(0,height,0));
                parts.add(new RoadFixtures.Part(p,p,.09,.65,0xffb9c0c9,true,true).withSurface(metal));
            }
            if(bracket){
                var underside=foot.add(new Point3(0,-.47,0));
                parts.add(new RoadFixtures.Part(underside,underside.add(inward.mul(1.1)),.70,.35,0xffbfc2bc,true,true).withSurface(RoadFixtures.Surface.CONCRETE));
                var riser=foot.add(new Point3(0,-.12,0));
                parts.add(new RoadFixtures.Part(riser,riser,.38,.12,0xffbfc2bc,true,true).withSurface(RoadFixtures.Surface.CONCRETE));
            }
            if(style==3){
                var p=foot.add(new Point3(0,height-1.4,0));
                for(int i=1;i<=8;i++){
                    double t=i/8d;var q=foot.add(new Point3(0,height-1.4+1.2*t,0)).add(inward.mul(-.42*Math.sin(Math.PI*t)));
                    parts.add(new RoadFixtures.Part(p,q,.07,.07,0xffaab4bb,false,true).withSurface(metal));p=q;
                }
            }
            return List.copyOf(parts);
        }
        private void arm(List<RoadFixtures.Part> parts,Point3 inward,double height,double reach,double rise){
            var metal=RoadFixtures.Surface.METAL;
            var root=foot.add(new Point3(0,height-.2,0));var last=root;
            for(int j=1;j<=8;j++){
                double t=j/8.0;
                var p=root.add(inward.mul(reach*t)).add(new Point3(0,rise*(2*t-t*t),0));
                parts.add(new RoadFixtures.Part(last,p,.10,.10,0xffaab4bb,true,true).withSurface(metal));
                last=p;
            }
            parts.add(new RoadFixtures.Part(last.sub(inward.mul(.30)),last.add(inward.mul(.55)),.36,.16,0xff75879c,true,true).withSurface(metal));
            var face=last.add(new Point3(0,-.035,0));
            parts.add(new RoadFixtures.Part(face.sub(inward.mul(.24)),face.add(inward.mul(.45)),.28,.05,0xfff7f0ca,true,true).withSurface(RoadFixtures.Surface.LAMP));
        }
    }
    public static List<Site> candidates(RoadGraph.Segment road,double startCut,double endCut){
        return candidates(road,startCut,endCut,null);
    }
    public static List<Site> candidates(RoadGraph.Segment road,double startCut,double endCut,TurnLightSeats seats){
        return candidates(road,startCut,endCut,seats,road.edge().paintPhase());
    }
    public static List<Site> candidates(RoadGraph.Segment road,double startCut,double endCut,TurnLightSeats seats,double phase){
        var edge=road.edge();var profile=edge.profile();var config=profile.lighting();
        if((config.side()==Side.OFF&&!config.sidewalk())||profile.roadClass().connector()||edge.structure().tunnel()||!edge.rail().sources().isEmpty()||edge.toll()!=null)return List.of();
        // Count physical traffic bands, not the two routing directions on a shared lane.
        // Keep the configured lighting intact so widening the profile restores its usual rule.
        int lanes=0;boolean shared=false;
        for(var band:profile.bands())if(band.kind()==CrossSection.Kind.MOTOR||band.kind()==CrossSection.Kind.BUS){
            lanes++;shared|=band.direction()==CrossSection.Flow.BOTH;
        }
        if(lanes==1&&shared)return List.of();
        var path=road.ribbon();var result=new ArrayList<Site>();
        double first=8-phase+config.spacing()*Math.ceil((startCut+phase-8)/config.spacing());
        for(double d=first;d<path.length()-endCut;d+=config.spacing()){
            var at=path.station(d);
            if(RailCrossings.open(edge,d)||RoadCut.roofAt(edge.excavation(),d)||edge.gantries().stream().anyMatch(g->g.anchor().distance(at.center())<5))continue;
            // A whole-direction departure changes only this paved reach. Keep
            // explicit lamp choices, and keep BOTH on originally one-way roads.
            var lightSide=config.side();
            if(lightSide==Side.BOTH&&profile.oneWayFlow()==CrossSection.Flow.NONE&&!edge.tapers().isEmpty()){
                var actual=LaneTapers.oneWayFlow(profile,at);
                if(actual==CrossSection.Flow.FORWARD)lightSide=Side.RIGHT;
                else if(actual==CrossSection.Flow.REVERSE)lightSide=Side.LEFT;
            }
            var bands=profile.bands();
            double x=-profile.width()/2;boolean central=false;
            for(var band:bands){
                double offset=x+band.width()/2;x+=band.width();
                if((edge.form()==null||!edge.form().medianOpening(d,offset))&&lightSide==Side.BOTH&&Math.abs(offset)<=.01&&band.kind()==CrossSection.Kind.PLANTING&&band.width()>=1.4
                        &&at.at(offset-band.width()/2).distance(at.at(offset+band.width()/2))>=1.4){
                    result.add(new Site(at.at(offset).add(new Point3(0,band.height()+.3,0)),new Point3(at.rightX(),0,at.rightZ()),1));
                    central=true;
                }
            }
            for(int side:new int[]{-1,1}){
                double half=profile.width()/2,offset=half+.55,y=0,walkSeat=0,walkY=0,separator=0,walkWidth=0,dividerWidth=0;
                CrossSection.Kind divider=null;double edgeOffset=half;boolean cycle=false;
                for(int i=side<0?0:bands.size()-1;i>=0&&i<bands.size();i-=side){
                    var band=bands.get(i);
                    if(band.kind()==CrossSection.Kind.MOTOR||band.kind()==CrossSection.Kind.BUS)break;
                    double mid=edgeOffset-band.width()/2;
                    if(band.kind()==CrossSection.Kind.CYCLE)cycle=true;
                    if(band.kind()==CrossSection.Kind.WALK){walkSeat=mid;walkWidth=band.width();walkY=band.height();offset=edgeOffset-band.width()+Math.min(.65,band.width()/2);y=walkY;}
                    if(band.kind()==CrossSection.Kind.PLANTING||band.kind()==CrossSection.Kind.BARRIER){divider=band.kind();separator=mid;dividerWidth=band.width();}
                    edgeOffset-=band.width();
                }
                boolean raised=edge.structure()==RoadGraph.Structure.ELEVATED||edge.supports().raised(d,side);
                var inward=new Point3(-side*at.rightX(),0,-side*at.rightZ());
                if(lightSide.includes(side)&&(!central||walkSeat>0||divider!=null||raised)){
                    int style=roadStyle(raised,cycle,walkSeat>0,divider,config.sidewalk());
                    if(!raised&&divider!=null){offset=separator;y=divider==CrossSection.Kind.PLANTING?.3:0;}
                    var layer=divider==CrossSection.Kind.PLANTING&&!raised?RoadForm.Layer.SOIL:walkSeat>0?RoadForm.Layer.WALK:RoadForm.Layer.DECK;
                    double width=layer==RoadForm.Layer.SOIL?dividerWidth:walkWidth;
                    double inset=switch(layer){case SOIL->width/2;case WALK->Math.min(.65,width/2);default->.55;};
                    add(result,seats,path,at,side*offset,y,inward,style,layer,inset,width);
                }
                if(config.sidewalk()&&walkSeat>0&&!raised)add(result,seats,path,at,side*walkSeat,walkY,inward,5,RoadForm.Layer.WALK,walkWidth/2,walkWidth);
            }
        }
        return result.stream().map(site->{
                    var footing=BridgeDesign.lampFooting(road,path,site.foot());
                    return footing==null?site:new Site(new Point3(site.foot().x(),footing.high(),site.foot().z()),site.inward(),site.style(),false);
                }).filter(site->supportedMedian(road,path,site)).toList();
    }
    /** A bridge's full-width outer ledge already bears the lamp base. An extra
     * underside bracket would intersect that very ledge and reject every lamp. */
    public static boolean bridgeDeckSeat(RoadGraph.Segment road,RoadRibbon path,Site site){
        var footing=BridgeDesign.lampFooting(road,path,site.foot());
        return footing!=null&&Math.abs(site.foot().y()-footing.high())<1e-5;
    }
    public static boolean movable(RoadGraph.Segment road,Site site){
        var edge=road.edge();
        if(site.bracket()||site.style()==4||edge.structure()==RoadGraph.Structure.ELEVATED||edge.structure().tunnel())return false;
        var path=road.ribbon();
        // A bridge ledge carries the post without a bracket. AUTO also has raised
        // spans, including medians and sidewalk seats with ordinary lamp meshes.
        for(var p:site.origin()==null?List.of(site.foot()):List.of(site.anchor(),site.foot())){
            double d=Gantries.project(path,p);
            if(edge.supports().raised(d,-1)||edge.supports().raised(d,1)||BridgeDesign.lampFooting(road,path,p)!=null)return false;
        }
        return true;
    }
    /** Include future work sections so a reversed route can inherit lamps at its not-yet-planned end. */
    public static Map<UUID,Double> phases(Collection<RoadGraph.Segment> proposed,Collection<RoadGraph.Segment> installed,Collection<RoadGraph.Segment> route){
        var complete=new LinkedHashMap<UUID,RoadGraph.Segment>();
        for(var road:route)complete.put(road.edge().id(),road);
        for(var road:proposed)complete.put(road.edge().id(),road);
        return phases(complete.values(),installed);
    }
    /** A reversed continuation reflects a lamp grid about 8 m, independently of dashed-paint phase. */
    public static Map<UUID,Double> phases(Collection<RoadGraph.Segment> proposed,Collection<RoadGraph.Segment> installed){
        var roads=new LinkedHashMap<UUID,RoadGraph.Segment>();var at=new HashMap<UUID,List<RoadGraph.Segment>>();
        for(var road:proposed){
            roads.put(road.edge().id(),road);
            for(var node:List.of(road.start(),road.end()))at.computeIfAbsent(node.id(),k->new ArrayList<>()).add(road);
        }
        var existing=new HashMap<UUID,List<RoadGraph.Segment>>();var oldById=new HashMap<UUID,RoadGraph.Segment>();
        for(var road:installed){
            oldById.put(road.edge().id(),road);
            for(var node:List.of(road.start(),road.end()))existing.computeIfAbsent(node.id(),k->new ArrayList<>()).add(road);
        }
        var result=new LinkedHashMap<UUID,Double>();var pending=new ArrayDeque<RoadGraph.Segment>();
        for(var road:roads.values()){
            var old=oldById.get(road.edge().id());Double phase=null;
            if(old!=null&&!old.edge().streetLights().isEmpty()&&old.edge().profile().lighting().spacing()==road.edge().profile().lighting().spacing()
                    &&old.curve().equals(road.curve())&&Objects.equals(old.edge().interchange(),road.edge().interchange())&&Objects.equals(old.edge().form(),road.edge().form()))
                phase=8-Gantries.project(road.ribbon(),old.edge().streetLights().get(0).anchor());
            for(var node:List.of(road.start(),road.end()))if(phase==null){
                var peers=existing.getOrDefault(node.id(),List.of()).stream().sorted(Comparator.comparing(s->s.edge().id())).toList();
                for(var peer:peers){
                    if(roads.containsKey(peer.edge().id())||peer.edge().streetLights().isEmpty()||!continues(road,peer,node.id()))continue;
                    var light=peer.edge().streetLights().stream().min(Comparator.comparingDouble(s->s.anchor().distance(node.position()))).orElseThrow();
                    double other=Gantries.project(peer.ribbon(),light.anchor());
                    phase=transfer(road,peer,node.id(),8-other);break;
                }
            }
            if(phase!=null){result.put(road.edge().id(),phase);pending.add(road);}
        }
        spreadPhases(at,result,pending);
        for(var road:roads.values())if(!result.containsKey(road.edge().id())){
            result.put(road.edge().id(),road.edge().paintPhase());pending.add(road);spreadPhases(at,result,pending);
        }
        return Map.copyOf(result);
    }
    private static void spreadPhases(Map<UUID,List<RoadGraph.Segment>> at,Map<UUID,Double> phases,ArrayDeque<RoadGraph.Segment> pending){
        while(!pending.isEmpty()){
            var source=pending.removeFirst();
            for(var node:List.of(source.start(),source.end()))for(var target:at.getOrDefault(node.id(),List.of()))
                if(!phases.containsKey(target.edge().id())&&continues(source,target,node.id())){
                    phases.put(target.edge().id(),transfer(target,source,node.id(),phases.get(source.edge().id())));pending.add(target);
                }
        }
    }
    private static double transfer(RoadGraph.Segment target,RoadGraph.Segment source,UUID node,double phase){
        boolean first=target.start().id().equals(node),other=source.start().id().equals(node);
        double here=first?0:target.ribbon().length(),there=other?0:source.ribbon().length();
        return 8-here-(first==other?-1:1)*(8-phase-there);
    }
    private static boolean continues(RoadGraph.Segment first,RoadGraph.Segment second,UUID node){
        if(first.edge().profile().roadClass().connector()||second.edge().profile().roadClass().connector()
                ||first.edge().profile().lighting().spacing()!=second.edge().profile().lighting().spacing())return false;
        var a=first.ribbon();var b=second.ribbon();boolean startA=first.start().id().equals(node),startB=second.start().id().equals(node);
        var ra=a.station(startA?0:a.length());var rb=b.station(startB?0:b.length());
        return (ra.rightX()*rb.rightX()+ra.rightZ()*rb.rightZ())*(startA==startB?1:-1)<-.985;
    }
    private static void add(List<Site> result,TurnLightSeats seats,RoadRibbon path,RoadRibbon.Station at,double offset,double height,Point3 inward,int style,RoadForm.Layer layer,double inset,double width){
        var foot=path.band(at,offset).at(offset).add(new Point3(0,height,0));
        if(seats!=null)foot=seats.foot(foot,inward.mul(-1),layer,inset,width,offset);
        if(foot!=null)result.add(new Site(foot,inward,style));
    }
    /** Saved lamps on native approaches still have the old road's station; the actual bed may have moved. */
    public static boolean supportedMedian(RoadGraph.Segment road,RoadRibbon path,Site site){
        var form=road.edge().form();
        if(path.curbRamps().isEmpty()&&(form==null||!form.classic()))return true;
        double d=Gantries.project(path,site.foot());var row=path.station(d);
        var delta=site.foot().sub(row.center());double lateral=delta.x()*row.rightX()+delta.z()*row.rightZ();
        if(path.dividerOpening(d,lateral,.35))return false;
        if(form==null||!form.classic())return true;
        var bands=road.edge().profile().bands();double x=-road.edge().profile().width()/2;
        for(int i=0;i<bands.size();i++){
            var band=bands.get(i);double right=x+band.width();
            if(lateral>=x&&lateral<=right&&band.kind()==CrossSection.Kind.PLANTING&&JunctionMarkings.divider(bands,i)){
                var probe=site.foot().sub(road.start().position()).add(new Point3(0,3,0));
                for(var f:form.faces())if(f.layer()==RoadForm.Layer.SOIL||f.layer()==RoadForm.Layer.LEAVES){
                    var deck=new RoadEnvelope.Deck(f.a(),f.b(),f.c(),0,0);
                    if(deck.ray(probe,new Point3(0,-1,0))<5)return true;
                }
                return false;
            }
            x=right;
        }
        return true;
    }
    private static int roadStyle(boolean raised,boolean cycle,boolean paved,CrossSection.Kind divider,boolean pathLamps){
        if(raised){
            if(!paved)return 4;
            return cycle?2:1;
        }
        if(divider==CrossSection.Kind.BARRIER&&paved&&pathLamps)return 3;
        if(divider!=null)return 2;
        return cycle||paved?1:3;
    }
    private StreetLights(){}
}
