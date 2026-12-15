package com.sora.splineroads.graph;

import java.util.*;

/** Station furniture is clipped in station coordinates when construction divides the core. */
public final class TollFurniture {
    public static final double TEXT_VIEW_DISTANCE=256;
    private final TollStation.Piece piece;
    private final double begin,end;
    private final RoadRibbon equipmentPath;
    private final Point3 normal;
    private final RoadRibbon.Station origin;
    private final Point3 forward;
    private final List<RoadFixtures.Part> parts=new ArrayList<>();
    private final List<Gantries.Inscription> signs=new ArrayList<>();
    public record Gate(String lane,Point3 pivot,Point3 axis,double width,boolean automatic){}
    private final List<Gate> gates=new ArrayList<>();
    public static List<Gate> gates(RoadGraph.Segment road){
        var piece=road.edge().toll();
        if(piece==null||piece.zone()!=TollStation.Zone.CORE)return List.of();
        var model=new TollFurniture(road,road.ribbon());model.populate(road.edge().profile(),true);
        return List.copyOf(model.gates);
    }
    public record Model(List<RoadFixtures.Part> parts,List<Gantries.Inscription> signs){}
    public static Model build(RoadGraph.Segment road,RoadRibbon path){
        var piece=road.edge().toll();
        if(piece==null)return new Model(List.of(),List.of());
        var model=new TollFurniture(road,path);model.populate(road.edge().profile(),false);
        return new Model(List.copyOf(model.parts),List.copyOf(model.signs));
    }
    private TollFurniture(RoadGraph.Segment road,RoadRibbon path){
        this.piece=road.edge().toll();
        equipmentPath=piece.zone()==TollStation.Zone.CORE?piece.wholePath(road.curve()):path;
        double middle=equipmentPath.length()/2;
        origin=equipmentPath.station(middle);
        var front=equipmentPath.station(middle+.25).center().sub(equipmentPath.station(middle-.25).center());
        double horizontal=Math.hypot(front.x(),front.z()),length=front.distance(new Point3(0,0,0));
        forward=front.mul(1/length);
        normal=horizontal<1e-8?new Point3(0,1,0):new Point3(-front.x()*front.y()/(horizontal*length),horizontal/length,-front.z()*front.y()/(horizontal*length));
        begin=!piece.axis().isEmpty()?piece.from()*28-14:piece.from()==0?-14:Gantries.project(equipmentPath,road.start().position())/equipmentPath.length()*28-14;
        end=!piece.axis().isEmpty()?piece.to()*28-14:piece.to()==1?14:Gantries.project(equipmentPath,road.end().position())/equipmentPath.length()*28-14;
    }
    private RoadRibbon.Station station(double at){return equipmentPath.station((at+14)/28*equipmentPath.length());}
    private Point3 at(double meter,double lateral,double up){
        // Keep the canopy planar across a bend and seat each island foot on the actual pavement.
        if(up==0)return station(meter).at(lateral);
        return origin.at(lateral).add(forward.mul(meter*equipmentPath.length()/28)).add(normal.mul(up));
    }
    private static final int WHITE=0xfff3f2e9,ALLOY=0xffcdd5d3,ZINC=0xff9da9ab,STEEL=0xff65737a,
        DARK=0xff313c42,BLACK=0xff162127,GLASS=0xff426779,GREEN=0xff08725e,RED=0xffdf4739,
        YELLOW=0xfff9aa24;
    private static final int[] SIDES={-1,1};
    private Point3 right(){return new Point3(origin.rightX(),0,origin.rightZ());}
    private void box(double from,double to,double x,double w,double bottom,double h,int color,
                     boolean solid,boolean visible,RoadFixtures.Surface surface){
        double a=Math.max(begin,Math.min(from,to)),b=Math.min(end,Math.max(from,to));
        if(b-a<=1e-7)return;
        var first=bottom==0?station(a):origin;var last=bottom==0?station(b):origin;
        parts.add(new RoadFixtures.Part(at(a,x,bottom),at(b,x,bottom),w,h,color,solid,visible,
            new Point3(first.rightX(),0,first.rightZ()),new Point3(last.rightX(),0,last.rightZ()),surface,normal));
    }
    private void solid(double a,double b,double x,double w,double y,double h,int color){
        box(a,b,x,w,y,h,color,true,true,RoadFixtures.Surface.TOLL_STRUCTURE);
    }
    // Keep Test 1 contact volumes where a new profile, recess or overhang replaces the old box.
    private void hull(double a,double b,double x,double w,double y,double h){
        box(a,b,x,w,y,h,0,true,false,RoadFixtures.Surface.TOLL_STRUCTURE);
    }
    private void trim(double a,double b,double x,double w,double y,double h,int color){
        box(a,b,x,w,y,h,color,false,true,RoadFixtures.Surface.TOLL_STRUCTURE);
    }
    private void lamp(double a,double b,double x,double w,double y,double h,int color){
        box(a,b,x,w,y,h,color,false,true,RoadFixtures.Surface.LAMP);
    }
    // Frames and faces must use the same depth convention, especially at oblique angles.
    private void panel(double z,double depth,double x,double w,double y,double h,int color){
        box(z-depth/2,z+depth/2,x,w,y,h,color,false,true,RoadFixtures.Surface.SIGN_BOARD);
    }
    private void sign(String text,double z,double x,double y,double w,double h,boolean reverse){
        if(text.isBlank()||z<begin||z>=end)return;
        var s=origin;double yaw=Math.atan2(s.rightZ(),s.rightX())+(reverse?Math.PI:0);
        double pitch=Math.atan2(-normal.x()*Math.sin(yaw)+normal.z()*Math.cos(yaw),normal.y());
        signs.add(new Gantries.Inscription(at(z,x,y),yaw,w,h,text,0xffffff,TEXT_VIEW_DISTANCE,pitch,true));
    }
    // Inclined structural members in the transverse plane. Rotate both cross-section
    // vectors in the local road frame so the corners also follow a graded station.
    private void strut(double from,double to,double x0,double y0,double x1,double y1,double w,int color){
        double a=Math.max(begin,Math.min(from,to)),b=Math.min(end,Math.max(from,to));
        if(b-a<=1e-7)return;
        double dx=x1-x0,dy=y1-y0,h=Math.hypot(dx,dy);
        var cross=right().mul(dy/h).add(normal.mul(-dx/h));
        var up=right().mul(dx/h).add(normal.mul(dy/h));
        parts.add(new RoadFixtures.Part(at(a,x0,y0),at(b,x0,y0),w,h,color,false,true,cross,cross,RoadFixtures.Surface.TOLL_STRUCTURE,up));
    }
    // Clip the slope, not just the footprint. Adjacent construction pieces meet at the same height.
    private void rake(double from,double to,double x,double w,double y0,double y1,double h,int color){
        double a=Math.max(begin,Math.min(from,to)),b=Math.min(end,Math.max(from,to));
        if(b-a<=1e-7)return;
        double slope=(y1-y0)/(to-from);
        parts.add(new RoadFixtures.Part(at(a,x,y0+slope*(a-from)),at(b,x,y0+slope*(b-from)),w,h,
            color,false,true,right(),right(),RoadFixtures.Surface.TOLL_STRUCTURE,normal));
    }

    // The painted run-out follows the pavement, including curved and graded cores.
    // A taper stays inside the 1.2 m median without extending its physical kerb into the approach.
    private void taper(double from,double to,double x,double w0,double w1,double lift,int color){
        double a=Math.max(begin,Math.min(from,to)),b=Math.min(end,Math.max(from,to));
        if(b-a<=1e-7)return;
        var s=station(a);var t=station(b);
        double slope=(w1-w0)/(to-from);
        var u=new Point3(s.rightX(),0,s.rightZ()).mul(w0+slope*(a-from));
        var v=new Point3(t.rightX(),0,t.rightZ()).mul(w0+slope*(b-from));
        parts.add(new RoadFixtures.Part(s.at(x),t.at(x),1,lift,color,false,true,u,v,RoadFixtures.Surface.ROAD_MARKING,normal));
    }
    private void island(double x,double clear,boolean leftBay,boolean rightBay){
        box(-6,6,x,1.2,0,.35,0xffd3cfc2,true,true,RoadFixtures.Surface.CONCRETE);
        // One longitudinal runner per island, interrupted by the two cross girders.
        for(double[] span:new double[][]{{-5.67,-4.73},{-4.27,4.27},{4.73,5.67}})
            trim(span[0],span[1],x,.34,clear+.76,.39,WHITE);
        for(int side:SIDES){
            trim(-5.98,5.98,x+side*.55,.098,.34,.036,WHITE);
            trim(-5.98,5.98,x+side*.594,.012,.035,.048,STEEL);
            pier(side*4.5,x,clear,leftBay,rightBay);
            for(int k=0;k<TollMarkings.TAPER_COUNT;k++){
                double z=TollMarkings.ISLAND_END+k*TollMarkings.TAPER_STEP,w=1.19-k*.21;
                taper(side*z,side*(z+TollMarkings.TAPER_STEP),x,w,w-.21,.021,WHITE);
                taper(side*z,side*(z+.70),x,w-.195,w-.329,.029,STEEL);
            }
            // Short crash cushion inside the existing block, with diagonals on the approaching face.
            trim(side*5.17,side*5.98,x,1.12,.35,.53,WHITE);
            trim(side*5.14,side*5.99,x,1.14,.88,.063,ZINC);
            trim(side*5.90,side*6.005,x,1.18,.07,.13,DARK);
            for(int d:SIDES){
                for(int k=0;k<2;k++){
                    double xx=x+d*(.052+k*.251);
                    strut(side*5.98,side*6.003,xx,.36,xx+d*.20,.855,.125,RED);
                }
                trim(side*5.27,side*5.84,x+d*.563,.01,.55,.14,RED);
                trim(side*5.71,side*5.85,x+d*.445,.088,.94,.19,STEEL);
                box(side*5.69,side*5.87,x+d*.445,.128,1.13,.09,YELLOW,false,true,RoadFixtures.Surface.TOLL_BEACON);
            }
        }
    }
    private void pier(double z,double x,double clear,boolean leftBay,boolean rightBay){
        hull(z-.24,z+.24,x,.46,.35,clear+.8);
        solid(z-.32,z+.32,x,.62,.35,.22,STEEL);
        trim(z-.265,z+.265,x,.53,.57,.66,ZINC);
        trim(z-.27,z+.27,x,.54,1.23,.068,WHITE);
        // Terminate each knee at the underside of its own girder. The outside face of
        // a perimeter post used to protrude through the soffit by half a shaft.
        trim(z-.24,z+.24,x,.46,1.298,clear+.70-1.298,ALLOY);
        trim(z-.27,z+.27,x,.50,clear+.70,.06,STEEL);
        for(int side:SIDES){
            rake(z+side*.24,z+side*1.06,x,.29,clear-1.37,clear+.57,.23,ALLOY);
            if(side<0?leftBay:rightBay)
                section(z-.18,z+.18,x+side*.207,clear+.015,.24,x+side*1.14,clear+.76,.24,ALLOY);
        }
    }
    private void booth(double x){
        hull(-1.4,1.4,x,.92,.35,1.1);
        hull(-1.36,1.36,x,.84,1.45,1.08);
        solid(-1.50,1.50,x,1.05,2.53,.17,WHITE);
        trim(-1.40,1.40,x,.92,.35,.14,DARK);
        trim(-1.395,1.395,x,.913,.49,.60,GREEN);
        trim(-1.40,1.40,x,.94,1.09,.068,ALLOY);
        trim(-1.38,1.38,x,.91,2.31,.22,WHITE);
        trim(-1.53,1.53,x,1.095,2.50,.045,STEEL);
        trim(-1.52,1.52,x,1.08,2.69,.045,ZINC);
        trim(-.67,.48,x,.72,2.73,.24,ALLOY);
        for(int k=0;k<4;k++)trim(-.58+k*.245,-.45+k*.245,x,.735,2.785,.104,STEEL);
        // Two recessed sliding sashes and a transaction tray at driver elbow height.
        // The service opening has actual depth and a counter, not a dark overlay on a glass box.
        trim(-.61,.61,x,.80,1.158,.038,WHITE);
        trim(-.68,-.47,x,.31,1.19,.33,DARK);
        trim(-.59,.51,x,.042,1.19,.71,0xff39484b);
        trim(-.62,.62,x,.043,1.9,.43,GLASS);
        for(int side:SIDES){
            double face=x+side*.425;
            trim(side*1.325,side*1.375,x,.84,1.155,1.16,GLASS);
            trim(side*1.37,side*1.39,x,.042,1.155,1.16,WHITE);
            trim(side*1.365,side*1.40,x,.89,1.93,.047,WHITE);
            for(int end:SIDES){
                trim(end*.60,end*1.34,face,.038,1.155,1.16,GLASS);
                trim(end*.59,end*1.33,x+side*.447,.03,1.93,.049,WHITE);
            }
            for(double z:new double[]{-1.34,-.59,.59,1.34})
                trim(z-.036,z+.036,face,.073,1.15,1.18,WHITE);
            trim(-.57,.57,face,.037,1.965,.35,GLASS);
            trim(-.61,.61,face,.081,1.93,.05,WHITE);
            trim(-.59,.59,x+side*.484,.205,1.139,.063,WHITE);
            trim(-.235,.235,x+side*.474,.202,1.202,.016,STEEL);
            trim(-.61,-.31,x+side*.381,.101,1.205,.365,DARK);
            trim(-.555,-.367,x+side*.438,.014,1.35,.16,BLACK);
            trim(-.52,-.396,x+side*.448,.013,1.403,.029,ZINC);
            trim(.28,.52,x+side*.457,.04,.82,.12,BLACK);
            trim(.295,.505,x+side*.48,.009,.86,.027,ALLOY);
            trim(-.88,.88,x+side*.49,.204,2.305,.068,GREEN);
            lamp(-.49,.49,x+side*.503,.083,2.29,.015,0xfffff6dd);
        }
    }
    private void roof(double x,double pitch,double clear,double front,boolean leftEnd,boolean rightEnd){
        // One sloping slab per half bay. The outside bays extend to the edge of the
        // end supports, whereas neighbouring bays meet exactly over a shared post.
        double low=x-pitch*.5-(leftEnd?.31:0),high=x+pitch*.5+(rightEnd?.31:0);
        double mid=(low+high)*.5,w=high-low;
        hull(-5.7,5.7,x,pitch,clear+1,.35);
        for(int side:SIDES){
            double z=side*5.76;
            hull(z-.09,z+.09,x,pitch,clear+.75,.44);
            trim(z-.09,z+.09,mid,w,clear+.75,.066,STEEL);
            trim(z-.09,z+.09,mid,w,clear+.816,.374,WHITE);
            trim(z-.09,z+.09,mid,w,clear+1.19,.19,ZINC);
            trim(z-.09,z+.09,mid,w,clear+1.38,.047,WHITE);
            rake(side*5.67,0,mid,w,clear+1,clear+1.15,.35,ALLOY);
            for(int rib=-2;rib<=2;rib++)
                rake(side*5.67,0,x+rib*pitch/5,.045,clear+1.35,clear+1.50,.032,ZINC);
            trim(side*4.5-.23,side*4.5+.23,mid,w,clear+.76,.282,ZINC);
            for(int k=-1;k<=1;k++){
                double line=x+side*pitch*.249;
                trim(k*3-.84,k*3+.84,line,.28,clear+.905,.25,STEEL);
                lamp(k*3-.75,k*3+.75,line,.205,clear+.88,.025,0xfffff6e4);
            }
        }
        for(int k=0;k<8;k++){
            double z=-5.6+k*1.4;
            hull(z,z+1.38,x,pitch-.05,clear+1.35+.15*(1-Math.abs(k-3.5)/3.5),.10);
        }
        hull(front-.15,front+.15,x,pitch-1.2,clear+.05,.7);
    }
    private void signal(double z,double x,double bottom,int flow){
        // Lane availability above the road, independent of the moving arm at the payment point.
        trim(z-.13,z+.13,x,1.12,bottom,.37,ALLOY);
        trim(z-.145,z+.145,x,.99,bottom+.032,.30,BLACK);
        for(int side:SIDES){
            double lens=x+side*.25,face=z-flow*.16;
            trim(face-flow*.105,face+flow*.055,lens,.356,bottom+.33,.038,DARK);
            int color=side==flow?0xff41ffad:0xff733e37;
            for(int i=-1;i<=1;i++){
                double y=bottom+.143+i*.077,w=i==0?.245:.17;
                if(side==flow)lamp(face-.027,face+.027,lens,w,y,.078,color);
                else trim(face-.027,face+.027,lens,w,y,.078,color);
            }
        }
    }
    // An extruded transverse trapezoid with level ends. The two widths can also
    // describe a mitered elbow. Clip depth on the station axis, including work cuts.
    private void section(double from,double to,double x0,double y0,double w0,double x1,double y1,double w1,int color){
        double a=Math.max(begin,Math.min(from,to)),b=Math.min(end,Math.max(from,to));
        if(b-a<=1e-7)return;
        parts.add(new RoadFixtures.Part(at(b,x0,y0),at(b,x1,y1),1,(b-a)*equipmentPath.length()/28,
            color,false,true,right().mul(w0),right().mul(w1),RoadFixtures.Surface.TOLL_STRUCTURE,forward.mul(-1)));
    }
    private void laneHead(double x,double pitch,double clear,int flow,boolean etc){
        double z=-flow*(etc?8.05:5.95);
        double width=etc?2.56:2.06;
        double base=clear+(etc?.68:.415);
        if(etc){
            // The ETC reader is a freestanding arch, not another stripe on the canopy.
            // Each leg springs from the existing splitter, then leans forward to meet the head.
            double span=pitch*.5-.19;
            for(int side:SIDES){
                double leg=x+side*span;
                trim(-flow*5.72,-flow*5.35,leg,.30,.943,1.945,ZINC);
                trim(-flow*5.745,-flow*5.325,leg,.322,1.02,.31,DARK);
                // The raked leg ends at the rear face of the head. The shoulder and
                // fascia share a horizontal cut instead of four intersecting bars.
                rake(-flow*5.72,z+flow*.24,leg,.30,2.36,clear+.01,.528,ZINC);
                section(z-.24,z+.24,leg,clear+.01,.30,leg-side*.12,clear+.57,.30,ALLOY);
                // The two narrow reader posts and camera aim along the lane from within the median.
                double sensor=x+side*(pitch*.5-.44);
                trim(-flow*3.615,-flow*3.39,sensor,.15,.35,2.11,ALLOY);
                trim(-flow*3.64,-flow*3.595,sensor,.097,.53,1.74,BLACK);
                trim(-flow*3.74,-flow*3.29,sensor,.225,2.45,.214,STEEL);
                trim(-flow*3.75,-flow*3.74,sensor,.15,2.49,.126,BLACK);
            }
            double edge=span+.03,knee=span-.185,top=span-.62;
            section(z-.24,z+.24,x,clear+.57,2*edge,x,clear+1.20,2*knee,ALLOY);
            section(z-.24,z+.24,x,clear+1.20,2*knee,x,clear+1.645,2*top,ALLOY);
            double back=z-flow*.24,face=z-flow*.266;
            section(back,face,x,clear+.635,2*(edge-.11),x,clear+1.565,2*(top-.021),BLACK);
            trim(z-.22,z+.22,x,pitch-2.33,clear+.476,.113,STEEL);
            trim(z-.215,z+.215,x,1.02,clear+.405,.075,WHITE);
            signal(z,x,clear+.046,flow);
        }else{
            for(int side:SIDES)trim(z-.09*flow,z+.49*flow,x+side*.71,.067,clear+.805,.185,STEEL);
            panel(z,.21,x,width+.11,base-.035,.651,DARK);
            signal(z,x,clear+.012,flow);
        }
        double face=z-flow*(etc?.315:.12),h=etc?.75:.59;
        panel(face,.05,x,width,base,h,WHITE);
        panel(face,.064,x,width-.094,base+.045,h-.09,etc?0xff007446:0xff125a9d);
        sign(etc?"ETC":"人工",face-flow*.049,x,base+h*.5,width-.17,h-.145,flow<0);
    }
    private void payment(double island,int flow){
        // The display faces traffic ahead of the cabinet. The moving arm and pivot come from TollGates.
        solid(flow*2.4,flow*3.4,island,.52,.35,1.2,0xffeca52a);
        trim(flow*2.36,flow*3.44,island,.57,.35,.12,STEEL);
        trim(flow*2.38,flow*3.42,island,.555,1.485,.08,ALLOY);
        trim(flow*2.63,flow*2.93,island,.585,1.337,.293,DARK);
        trim(flow*2,flow*2.16,island,.125,.35,1.12,STEEL);
        trim(flow*1.968,flow*2.21,island,.676,1.435,.78,ALLOY);
        trim(flow*1.946,flow*1.969,island,.599,1.49,.646,BLACK);
        trim(flow*1.84,flow*2.22,island,.706,2.202,.053,DARK);
        for(int i=0;i<3;i++)lamp(flow*1.93,flow*1.95,island-.105+i*.105,.071,1.86,.039,YELLOW);
        trim(flow*1.93,flow*1.95,island,.45,1.695,.026,STEEL);
        // Small reader on the upstream island, before the attendant.
        trim(-flow*2.52,-flow*2.17,island,.34,.35,1.3,ALLOY);
        trim(-flow*2.55,-flow*2.14,island,.382,1.54,.46,DARK);
        trim(-flow*2.578,-flow*2.545,island,.287,1.613,.309,BLACK);
        trim(-flow*2.6,-flow*2.543,island,.213,1.77,.034,ZINC);
    }
    private void stationName(double center,double span,int side,double clear,String name){
        double z=side*5.8,plaque=Math.min(12,span-.6);
        hull(z-.11,z+.11,center,plaque,clear+1.5,.95);
        double y=clear+1.73;
        for(int s:SIDES){
            trim(z-.24,z+.24,center+s*plaque*.31,.14,clear+1.41,.40,STEEL);
            trim(z-.34,z+.34,center+s*plaque*.31,.32,clear+1.415,.053,DARK);
        }
        // A raised, shallow framed plate on two feet. Leave room for the complete configured name.
        panel(z,.29,center,plaque,y,1.14,ALLOY);
        panel(z,.30,center,plaque-.16,y+.079,.984,0xff173f3b);
        trim(z-.184,z+.184,center,plaque+.06,y+1.117,.065,STEEL);
        sign(name,z+side*.168,center,y+.57,Math.min(11.6,span-.8),.707,side>0);
    }
    private void populate(CrossSection profile,boolean gatesOnly){
        if(piece.zone()!=TollStation.Zone.CORE)return;
        double half=profile.width()/2;
        var bands=profile.bands();var c=piece.config();double x=-half;
        for(int i=0;i<bands.size();i++){
            var band=bands.get(i);
            double center=x+band.width()/2;x+=band.width();
            if(band.id().startsWith("island_")){
                if(!gatesOnly)island(center,c.height(),
                    i>0&&bands.get(i-1).id().startsWith("lane_"),
                    i+1<bands.size()&&bands.get(i+1).id().startsWith("lane_"));
            }else if(band.id().startsWith("lane_")){
                var fields=band.id().split("_");int dir=Integer.parseInt(fields[1]),index=Integer.parseInt(fields[2]);
                if(!c.active(dir))continue;
                boolean rev=c.reversed(dir);int n=c.side(dir).units(),flow=rev?-1:1;
                boolean etc=(rev?n-1-index:index)<c.side(dir).etc();double pitch=band.width()+1.2;
                double island=center-flow*pitch/2;
                if(gatesOnly){
                    double hinge=flow*2.775;
                    if(hinge>=begin&&hinge<end){
                        var axis=new Point3(origin.rightX()*flow,0,origin.rightZ()*flow);
                        gates.add(new Gate(band.id(),at(hinge,island,1.5),axis,band.width(),c.automatic()));
                    }
                    continue;
                }
                roof(center,pitch,c.height(),-flow*5.4,index==0,index==n-1);
                laneHead(center,pitch,c.height(),flow,etc);
                payment(island,flow);
                if(!etc)booth(island);
            }
        }
        if(gatesOnly)return;
        for(int direction:c.order()){
            if(!c.active(direction))continue;
            double low=Double.POSITIVE_INFINITY,high=Double.NEGATIVE_INFINITY,left=-half;
            for(var band:bands){
                double right=left+band.width();
                if(band.id().startsWith("lane_"+direction+"_")){low=Math.min(low,left-.6);high=Math.max(high,right+.6);}
                left=right;
            }
            if(high>low)stationName((low+high)/2,high-low,c.reversed(direction)?1:-1,c.height(),c.name());
        }
    }
}
