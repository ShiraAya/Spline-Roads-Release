package com.sora.splineroads.editor;

import com.sora.splineroads.graph.Point3;
import com.sora.splineroads.graph.RoadFixtures.Part;
import com.sora.splineroads.graph.RoadFixtures.Surface;
import java.util.*;
import com.sora.splineroads.editor.models.*;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Built-in street furniture. Local box coordinates drive both the visible model and player contact. */
public final class StreetDecor {
    public enum Kind {
        BUS_SHELTER("公交站台"), MANHOLE("窨井盖"), DRAIN("排水口"), HYDRANT("消防栓"), BIN("垃圾桶"), DRINKING_FOUNTAIN("公共饮水台"), WORK_STAND("便民工作台"), BENCH("长椅"), PICNIC_TABLE("野餐桌"), BOOM_GATE("道闸"), SURFACE_BLOCK("贴面装饰"), CUSTOM("自定义");
        public static final List<Kind> FURNITURE=List.copyOf(EnumSet.complementOf(EnumSet.of(SURFACE_BLOCK,CUSTOM)));
        public final String label;
        Kind(String label){this.label=label;}
        public String useHint(){
            return switch(this){
                case BUS_SHELTER,BENCH,PICNIC_TABLE -> "空手右击座面入座，按潜行键起身";
                case DRINKING_FOUNTAIN -> "空手右击放水，手持玻璃瓶右击装水";
                case WORK_STAND -> "空手右击打开工作台";
                case BOOM_GATE -> "退出编辑器，空手右击道闸升降";
                default -> "";
            };
        }
    }
    public final BoomGate gate;
    public final UUID id,owner;
    static StreetDecor gate(UUID id,UUID owner,Point3 at,int rotation,boolean open,long changed){
        return gate(id,owner,at,rotation,open,changed,BoomGate.Mode.MANUAL);
    }
    static StreetDecor gate(UUID id,UUID owner,Point3 at,int rotation,boolean open,long changed,BoomGate.Mode mode){
        return gate(id,owner,at,rotation,open,changed,mode,BoomGate.Travel.BOTH);
    }
    static StreetDecor gate(UUID id,UUID owner,Point3 at,int rotation,boolean open,long changed,BoomGate.Mode mode,BoomGate.Travel travel){
        return new StreetDecor(id,owner,Kind.BOOM_GATE,at,rotation,id!=null,"",false,at.y(),false,"",null,"",new BoomGate(at,rotation,open,changed,mode,travel));
    }
    public final Kind kind;
    public final Point3 foot;
    public final int rotation;
    public final String modelId;
    public final FacilityModel model;
    private final FacilityCollision modelCollision;
    public String label(){return kind==Kind.CUSTOM?(model==null?"缺失的自定义设施":model.name):kind.label;}
    public static StreetDecor custom(UUID id,UUID owner,Point3 at,int rotation,String key){
        return custom(id,owner,at,rotation,key,false);
    }
    static StreetDecor custom(UUID id,UUID owner,Point3 at,int rotation,String key,boolean forced){
        return new StreetDecor(id,owner,Kind.CUSTOM,at,rotation,id!=null,"",false,at.y(),false,"",null,key,null,forced);
    }
    public StreetDecor previewAt(Point3 at,int rotation){
        if(gate!=null)return gate(null,null,at,rotation,gate.open,-1,gate.mode,gate.travel);
        return kind==Kind.CUSTOM?custom(null,null,at,rotation,modelId):preview(kind,at,rotation);
    }
    public final DecorBlockSnapshot snapshot;
    private final List<AABB> selection=new ArrayList<>();
    public final String material,support;
    public final boolean paid,manual;
    final boolean forced;
    public final double supportY;
    private final List<Part> parts=new ArrayList<>();
    private final List<VoxelShape> solids=new ArrayList<>();
    private AABB bounds;
    private final double cos,sin;
    private final boolean buildContacts;

    public StreetDecor(UUID id,UUID owner,Kind kind,Point3 foot,int rotation){
        this(id,owner,kind,foot,rotation,true,"",false,foot.y(),false,"",null);
    }
    public static StreetDecor preview(Kind kind,Point3 at,int rotation){
        return new StreetDecor(null,null,kind,at,rotation,false,"",false,at.y(),false,"",null);
    }
    public static StreetDecor block(UUID id,UUID owner,Point3 foot,int rotation,String material,boolean paid,double supportY,boolean manual,String support){
        return block(id,owner,foot,rotation,material,paid,supportY,manual,support,null);
    }
    public static StreetDecor block(UUID id,UUID owner,Point3 foot,int rotation,String material,boolean paid,double supportY,boolean manual,String support,DecorBlockSnapshot snapshot){
        return block(id,owner,foot,rotation,material,paid,supportY,manual,support,snapshot,false);
    }
    static StreetDecor block(UUID id,UUID owner,Point3 foot,int rotation,String material,boolean paid,double supportY,boolean manual,String support,DecorBlockSnapshot snapshot,boolean forced){
        return new StreetDecor(id,owner,Kind.SURFACE_BLOCK,foot,rotation,id!=null,material,paid,supportY,manual,support,snapshot,"",null,forced);
    }
    private StreetDecor(UUID id,UUID owner,Kind kind,Point3 foot,int rotation,boolean buildContacts,String material,boolean paid,double supportY,boolean manual,String support,DecorBlockSnapshot snapshot){
        this(id,owner,kind,foot,rotation,buildContacts,material,paid,supportY,manual,support,snapshot,"");
    }
    private StreetDecor(UUID id,UUID owner,Kind kind,Point3 foot,int rotation,boolean buildContacts,String material,boolean paid,double supportY,boolean manual,String support,DecorBlockSnapshot snapshot,String modelId){
        this(id,owner,kind,foot,rotation,buildContacts,material,paid,supportY,manual,support,snapshot,modelId,
                kind==Kind.BOOM_GATE?new BoomGate(foot,rotation,false,-1):null);
    }
    private StreetDecor(UUID id,UUID owner,Kind kind,Point3 foot,int rotation,boolean buildContacts,String material,boolean paid,double supportY,boolean manual,String support,DecorBlockSnapshot snapshot,String modelId,BoomGate gate){
        this(id,owner,kind,foot,rotation,buildContacts,material,paid,supportY,manual,support,snapshot,modelId,gate,false);
    }
    private StreetDecor(UUID id,UUID owner,Kind kind,Point3 foot,int rotation,boolean buildContacts,String material,boolean paid,double supportY,boolean manual,String support,DecorBlockSnapshot snapshot,String modelId,BoomGate gate,boolean forced){
        this.forced=forced;
        this.gate=gate;
        this.modelId=modelId;
        this.model=kind==Kind.CUSTOM?FacilityCatalog.current().byId().get(modelId):null;
        this.snapshot=snapshot;
        this.material=material;this.support=support;this.paid=paid;this.supportY=supportY;this.manual=manual;
        this.buildContacts=buildContacts;
        this.id=id;this.owner=owner;this.kind=kind;this.foot=foot;
        if(rotation<0||rotation>=24)throw new IllegalArgumentException("设施朝向无效");
        this.rotation=rotation;
        modelCollision=model==null?null:model.collision(rotation);
        cos=Math.rint(Math.cos(Math.toRadians(15*rotation))*1e10)/1e10;
        sin=Math.rint(Math.sin(Math.toRadians(15*rotation))*1e10)/1e10;
        switch(kind){
            case SURFACE_BLOCK -> {
                if(material.isEmpty()||rotation%6!=0)throw new IllegalArgumentException("贴面装饰参数无效");
                if(snapshot==null||!SurfaceDecorations.registered(material)){
                    bounds=new AABB(foot.x()-.5,foot.y(),foot.z()-.5,foot.x()+.5,foot.y()+1,foot.z()+.5);
                    selection.add(bounds);if(buildContacts)solids.add(Shapes.create(bounds));
                }else{
                    for(var box:snapshot.outline)selection.add(snapshot.world(box,foot,rotation));
                    if(buildContacts)for(var box:snapshot.collision)solids.add(Shapes.create(snapshot.world(box,foot,rotation)));
                    bounds=selection.get(0);
                    for(var box:selection)bounds=bounds.minmax(box);
                    for(var shape:solids)bounds=bounds.minmax(shape.bounds());
                }
            }
            case CUSTOM -> {
                var local=modelCollision==null?new AABB(-.25,0,-.25,.25,.5,.25):modelCollision.bounds();
                bounds=local.move(foot.x(),foot.y(),foot.z());
                if(modelCollision==null&&buildContacts){selection.add(bounds);solids.add(Shapes.create(bounds));}
            }
            case BOOM_GATE -> {
                gateCabinet();
                bounds=bounds.minmax(gate.sweep());
                if(!buildContacts)parts.addAll(gate.parts(Long.MAX_VALUE));
            }
            case BUS_SHELTER -> shelter();
            case BENCH -> bench();
            case PICNIC_TABLE -> picnicTable();
            case MANHOLE -> manhole();
            case DRAIN -> drain();
            case HYDRANT -> hydrant();
            case BIN -> bin();
            case DRINKING_FOUNTAIN -> drinkingFountain();
            case WORK_STAND -> workStand();
        }
    }
    public List<Part> parts(){return Collections.unmodifiableList(parts);}
    void validatePlacement(java.util.function.Consumer<AABB> check){
        if(modelCollision!=null&&buildContacts){
            modelCollision.validatePlacement(box->check.accept(box.move(foot.x(),foot.y(),foot.z())));
        }else placementBoxes().forEach(check);
    }
    Collection<AABB> placementBoxes(){
        var boxes=new LinkedHashSet<AABB>(selection);
        if(modelCollision!=null&&buildContacts){
            modelCollision.visit(modelCollision.bounds().inflate(1e-7), box->boxes.add(box.move(foot.x(),foot.y(),foot.z())));
        }
        for(var shape:solids)boxes.addAll(shape.toAabbs());
        return boxes.isEmpty()?List.of(bounds):boxes;
    }
    public AABB bounds(){return bounds;}
    void contacts(AABB probe,List<VoxelShape> out){contacts(probe,out,Long.MAX_VALUE);}
    void contacts(AABB probe,List<VoxelShape> out,long time){
        if(gate!=null&&bounds.intersects(probe))
            for(var shape:gate.contacts(time))if(shape.bounds().intersects(probe))out.add(shape);
        if(modelCollision!=null){
            if(buildContacts)modelCollision.visit(probe.move(-foot.x(),-foot.y(),-foot.z()),
                    box->out.add(Shapes.create(box.move(foot.x(),foot.y(),foot.z()))));
            return;
        }
        for(var shape:solids)if(shape.bounds().intersects(probe))out.add(shape);
    }
    public double hit(Vec3 from,Vec3 to){return hit(from,to,Long.MAX_VALUE);}
    double hit(Vec3 from,Vec3 to,long time){
        double best=Double.POSITIVE_INFINITY;
        if(gate!=null)for(var shape:gate.contacts(time)){
            var hit=shape.bounds().clip(from,to);
            if(hit.isPresent())best=Math.min(best,from.distanceTo(hit.get()));
        }
        if(modelCollision!=null){
            var start=from.subtract(foot.x(),foot.y(),foot.z());var end=to.subtract(foot.x(),foot.y(),foot.z());
            double[] closest={Double.POSITIVE_INFINITY};
            modelCollision.visit(new AABB(start,end).inflate(1e-7),box->box.clip(start,end).ifPresent(
                    point->closest[0]=Math.min(closest[0],start.distanceTo(point))));
            return closest[0];
        }
        if(kind==Kind.SURFACE_BLOCK||kind==Kind.CUSTOM){
            for(var box:selection){var hit=box.clip(from,to);if(hit.isPresent())best=Math.min(best,from.distanceTo(hit.get()));}
            return best;
        }
        for(var shape:solids){
            var hit=shape.bounds().clip(from,to);
            if(hit.isPresent())best=Math.min(best,from.distanceTo(hit.get()));
        }
        return best;
    }
    private Vec3 world(double x,double y,double z){
        double u=x*cos-z*sin,v=x*sin+z*cos;
        return new Vec3(foot.x()+u,foot.y()+y,foot.z()+v);
    }
    private void box(double x,double y,double z,double width,double height,double depth,int color,Surface material,boolean solid){
        var a=world(x-width/2,y,z);var b=world(x+width/2,y,z);
        var part=new Part(new Point3(a.x,a.y,a.z),new Point3(b.x,b.y,b.z),depth,height,color,solid,true).withSurface(material);
        parts.add(part);
        var corners=part.bottom();
        double x0=Double.POSITIVE_INFINITY,z0=x0,x1=Double.NEGATIVE_INFINITY,z1=x1;
        for(var p:corners){x0=Math.min(x0,p.x());x1=Math.max(x1,p.x());z0=Math.min(z0,p.z());z1=Math.max(z1,p.z());}
        var cell=new AABB(x0,a.y,z0,x1,a.y+height,z1);
        bounds=bounds==null?cell:bounds.minmax(cell);
        if(!solid||!buildContacts)return;
        if(rotation%6==0){solids.add(Shapes.create(cell));return;}
        // Slice the rotated footprint for vanilla's axis-aligned collision query.
        int slices=(int)Math.ceil((x1-x0)/.09);
        for(int i=0;i<slices;i++){
            double lo=x0+(x1-x0)*i/slices,hi=x0+(x1-x0)*(i+1)/slices;
            double near=Double.POSITIVE_INFINITY,far=Double.NEGATIVE_INFINITY;
            for(int k=0;k<4;k++){
                var p=corners.get(k);var q=corners.get((k+1)%4);
                if(p.x()>q.x()){var tmp=q;q=p;p=tmp;}
                if(q.x()<lo||p.x()>hi)continue;
                double dx=q.x()-p.x(),dz=q.z()-p.z();
                double u=dx==0?p.z():p.z()+dz*(Math.max(lo,p.x())-p.x())/dx;
                double v=dx==0?q.z():p.z()+dz*(Math.min(hi,q.x())-p.x())/dx;
                near=Math.min(near,Math.min(u,v));far=Math.max(far,Math.max(u,v));
            }
            if(far>near)solids.add(Shapes.box(lo,a.y,near,hi,a.y+height,far));
        }
    }
    private static final int METAL=0xff434f53, TEAL=0xff167e78, LIGHT=0xffd7ddd7, WOOD=0xffa27848;
    private void metal(double x,double y,double z,double w,double h,double d,int color){box(x,y,z,w,h,d,color,Surface.METAL,true);}
    private void detail(double x,double y,double z,double w,double h,double d,int color){box(x,y,z,w,h,d,color,Surface.PAINT,false);}
    private void gateCabinet(){
        box(0,0,0,.61,.095,.58,0xffb5b5ad,Surface.CONCRETE,true);
        metal(0,.095,0,.49,.09,.45,0xff283237);
        metal(0,.185,0,.44,1.035,.407,0xffe9ac29);
        metal(0,1.22,0,.47,.067,.44,METAL);
        for(int side:new int[]{-1,1}){
            detail(0,.26,side*.206,.348,.57,.012,0xff343f44);
            detail(0,.283,side*.214,.317,.525,.009,0xff4d595f);
            for(int i=0;i<4;i++)detail(0,.35+.053*i,side*.222,.22,.019,.011,0xff1b252a);
            detail(.09,.697,side*.222,.048,.047,.012,LIGHT);
            detail(0,.88,side*.212,.324,.064,.023,0xff272e34);
            detail(0,.895,side*.225,.266,.032,.01,gate.open?0xff22e897:0xffff3427);
        }
        metal(0,.958,-.222,.251,.244,.055,METAL);
        detail(0,1.004,-.355,.152,.152,.057,0xff242b31);
        detail(0,1.04,-.389,.08,.08,.018,0xffc3cbcb);
    }
    private void shelter(){
        box(0,0,0,4.6,.11,1.76,0xffb3b3a8,Surface.CONCRETE,true);
        for(double x:new double[]{-2.03,0,2.03})metal(x,.11,.67,.095,2.30,.10,METAL);
        metal(0,2.41,0,4.72,.14,1.94,TEAL);
        metal(0,2.55,.02,4.58,.07,1.8,0xff9aaeb1);
        for(double x:new double[]{-1.22,-.13}){
            metal(x,.11,.31,.09,.37,.45,METAL);
            // Join the underside of the backrest. Extending into the slat would
            // overlap its front and rear faces because both pieces have the same depth.
            metal(x,.42,.55,.075,.33,.07,METAL);
        }
        for(int i=0;i<3;i++)box(-.68,.48,.10+i*.14,1.95,.08,.12,WOOD,Surface.PAINT,true);
        box(-.68,.75,.55,1.95,.16,.07,WOOD,Surface.PAINT,true);
        for(double y:new double[]{.95,1.62}){
            metal(-1.015,y,.67,2.03,.045,.07,0xffa3b5b5);
            // The information panel is mounted to the two posts of this bay.
            // Put the rails behind its rear face, with real overlap at both ends.
            metal(1.015,y,.725,2.03,.045,.07,0xffa3b5b5);
        }
        metal(1.02,.82,.66,.85,1.22,.09,METAL);
        detail(1.02,.87,.605,.75,1.12,.024,0xffe3e7d9);
        detail(1.02,1.78,.587,.74,.18,.024,TEAL);
        for(int i=0;i<5;i++)detail(1.02,1.03+i*.13,.587,.50,.033,.022,0xff647a7b);
        // Route marker with a bus silhouette, windscreen and paired lamps.
        detail(-1.60,2.42,-.977,.37,.115,.018,LIGHT);
        detail(-1.60,2.47,-.992,.26,.047,.014,TEAL);
        for(double x:new double[]{-1.72,-1.48})detail(x,2.433,-.992,.033,.021,.014,TEAL);
    }
    /** Sitting surfaces are in the same local frame as their slats. */
    public record Seat(Vec3 at,float yaw){}
    public List<Seat> seats(){
        float front=rotation*15+180;
        return switch(kind){
            case BUS_SHELTER -> List.of(new Seat(world(-1.15,.56,.26),front),new Seat(world(-.20,.56,.26),front));
            case BENCH -> List.of(new Seat(world(-.50,.49,-.01),front),new Seat(world(.50,.49,-.01),front));
            case PICNIC_TABLE -> List.of(new Seat(world(-.48,.47,-.83),front-180),new Seat(world(.48,.47,-.83),front-180),
                new Seat(world(-.48,.47,.83),front),new Seat(world(.48,.47,.83),front));
            default -> List.of();
        };
    }
    int seatAt(Vec3 hit){
        var seats=seats();double nearest=.69*.69;int index=-1;
        for(int i=0;i<seats.size();i++){
            var p=seats.get(i).at();double dy=hit.y-p.y;
            if(dy<-.105||dy>.56)continue;
            double dx=p.x-hit.x,dz=p.z-hit.z,dist=dx*dx+dz*dz;
            if(dist<nearest){nearest=dist;index=i;}
        }
        return index;
    }
    private void bench(){
        for(double x:new double[]{-.76,.76}){
            metal(x,0,0,.22,.055,.56,METAL);
            metal(x,.055,0,.11,.34,.40,METAL);
            metal(x,.39,0,.13,.035,.51,METAL);
            metal(x,.42,.225,.09,.53,.08,METAL);
        }
        for(int i=0;i<4;i++)box(0,.425,-.19+i*.124,2.20,.065,.107,WOOD,Surface.PAINT,true);
        for(int i=0;i<2;i++)box(0,.65+i*.18,.24,2.16,.135,.07,WOOD,Surface.PAINT,true);
        for(double x:new double[]{-1.01,1.01}){
            metal(x,.49,-.13,.05,.17,.05,METAL);
            metal(x,.66,0,.065,.055,.34,METAL);
        }
    }
    private void picnicTable(){
        for(double x:new double[]{-.72,.72}){
            metal(x,0,0,.13,.09,1.83,0xff65706a);
            metal(x,.09,0,.12,.68,.48,METAL);
            metal(x,.34,0,.14,.065,1.95,METAL);
        }
        for(int i=0;i<5;i++)box(0,.77,(i-2)*.205,2.20,.08,.192,WOOD,Surface.PAINT,true);
        for(double z:new double[]{-.83,.83})for(int i=-1;i<=1;i++)
            box(0,.405,z+i*.118,2.14,.065,.11,0xffb38959,Surface.PAINT,true);
    }
    Vec3 spout(){return world(.22,1.04,-.02);}
    private void drinkingFountain(){
        metal(0,0,0,.67,.09,.57,METAL);
        metal(0,.09,.05,.41,.76,.38,TEAL);
        metal(0,.85,0,.74,.085,.53,LIGHT);
        for(double x:new double[]{-.35,.35})metal(x,.935,0,.04,.065,.53,LIGHT);
        for(double z:new double[]{-.245,.245})metal(0,.935,z,.66,.065,.04,LIGHT);
        detail(-.04,.935,0,.13,.01,.1,METAL);
        metal(.27,.935,.075,.075,.15,.07,METAL);
        metal(.25,1.045,.022,.10,.04,.13,METAL);
        detail(0,.68,-.147,.12,.075,.018,0xffdce4e4);
    }
    private void workStand(){
        for(double x:new double[]{-.61,.61})for(double z:new double[]{-.27,.27})
            metal(x,0,z,.095,.91,.095,METAL);
        metal(0,.18,.24,1.22,.07,.08,TEAL);
        box(0,.86,0,1.45,.13,.78,WOOD,Surface.PAINT,true);
        // A metal tool board and a small bench vise identify the working face.
        metal(0,.99,.31,1.35,.58,.055,TEAL);
        for(double x:new double[]{-.43,-.15,.13}){
            detail(x,1.14,.272,.04,.23,.022,LIGHT);
            detail(x,1.35,.268,.095,.043,.028,LIGHT);
        }
        metal(.43,.99,-.12,.28,.08,.24,METAL);
        for(double x:new double[]{.35,.51})metal(x,1.07,-.12,.055,.10,.22,METAL);
    }
    private void manhole(){
        // Five chords form a stepped round cast-iron cover.
        double[] lengths={.50,.78,.88,.78,.50};
        for(int i=0;i<5;i++)metal(0,0,(i-2)*.17,lengths[i],.032,.17,0xff53595a);
        for(int row=-2;row<=2;row++)for(int col=-1;col<=1;col++)
            detail(col*.16+(row%2)*.025,.032,row*.115,.085,.006,.027,0xff788082);
        for(double x:new double[]{-.26,.26})detail(x,.032,0,.042,.006,.11,0xff202527);
    }
    private void drain(){
        metal(0,0,0,.94,.032,.50,0xff292f32);
        for(int i=0;i<9;i++)metal((i-4)*.098,.032,0,.036,.018,.44,0xff798082);
        for(double z:new double[]{-.22,.22})metal(0,.032,z,.92,.023,.035,0xff657074);
    }
    private void hydrant(){
        int red=0xffb83a2b;
        metal(0,0,0,.45,.07,.42,METAL);
        metal(0,.07,0,.28,.63,.28,red);
        metal(0,.18,0,.35,.07,.35,0xffa73526);
        metal(0,.56,0,.53,.15,.15,red);
        for(double x:new double[]{-.28,.28})metal(x,.54,0,.065,.19,.19,0xffebc180);
        metal(0,.44,-.16,.21,.19,.17,red);
        metal(0,.45,-.26,.17,.17,.055,0xffddaf65);
        metal(0,.70,0,.34,.07,.34,red);
        metal(0,.77,0,.24,.08,.24,red);
        metal(0,.85,0,.11,.055,.11,0xffccc0aa);
    }
    private void bin(){
        metal(0,0,0,.45,.075,.42,METAL);
        metal(0,.075,0,.53,.63,.48,TEAL);
        metal(0,.705,0,.56,.08,.50,0xff34484a);
        for(double x:new double[]{-.21,.21})metal(x,.785,.14,.06,.145,.06,METAL);
        metal(0,.93,0,.59,.06,.53,TEAL);
        detail(0,.47,-.248,.19,.12,.022,LIGHT);
        for(int i=-1;i<=1;i++)detail(i*.13,.19,-.248,.021,.15,.02,0xff2d605b);
    }
}
