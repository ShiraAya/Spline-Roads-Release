package com.sora.splineroads.graph;

import java.util.*;
import com.sora.splineroads.graph.CrossSection.Planting;
import com.sora.splineroads.graph.RoadFixtures.Part;

/** Deterministic branching trees. Variants change crown topology, not just scale. */
final class RoadPlants {
  static List<Part> model(Point3 foot,Planting type,Point3 along){
    if(type==Planting.FLOWERS)return flowers(foot,along);
    if(type==Planting.NONE)return List.of();
    int variant=variant(foot,type);
    Point3 side=along.left();
    Material bark=bark(type);
    Material leaf=leaves(type);
    var out=new ArrayList<Part>();double fork=4.7;
    double stem=stem(type);
    out.add(part(foot,foot,stem,fork+.45,true,bark));
    Point3 root=foot.add(new Point3(0,fork,0));
    if(type==Planting.SPRUCE){
      // Whorled, tapered conifers: full, open, swept, twin leader, uneven and broad-base.
      int tiers=spruceTiers(variant);
      double step=spruceStep(variant);
      out.add(part(root,root,.28,tiers*step+.65,true,bark));
      for(int tier=0;tier<tiers;tier++){
        double radius=(variant==5?2.35:1.95)*(1-tier/(double)(tiers+.3));
        Point3 center=root.add(along.mul(variant==2?tier*.13:0)).add(new Point3(0,tier*step,0));
        int spokes=(variant==1?4:5)+(tier+variant)%2;
        for(int k=0;k<spokes;k++){
          double angle=k*2*Math.PI/spokes+tier*.63+variant*.7;
          Point3 dir=along.mul(Math.cos(angle)).add(side.mul(Math.sin(angle)));
          double reach=radius*(variant==4&&k%2==0?.66:1);
          Point3 tip=center.add(dir.mul(reach));
          branch(out,center,tip.add(new Point3(0,.22,0)),.13,bark);
          crown(out,center.add(dir.mul(reach*.65)),along,reach*.72,.64,.62,leaf,variant+k);
        }
        crown(out,center,along,radius*.66,radius*.66,.9,leaf,tier);
      }
      crown(out,root.add(new Point3(0,tiers*step-.15,0)),along,.36,.36,.95,leaf,variant);
      if(variant==3){Point3 split=root.add(side.mul(.9)).add(new Point3(0,1.4,0));branch(out,root,split,.19,bark);crown(out,split,along,.68,.68,2.2,leaf,4);}
    }else{
      // Distinct branch graphs: round, spreading, forked, irregular, tiered and open vase.
      int arms=new int[]{5,4,2,6,3,5}[variant];
      double reach=type==Planting.CHERRY?2.05:type==Planting.BIRCH?1.05:1.65;
      double rise=type==Planting.BIRCH?2.0:type==Planting.CHERRY?.65:1.15;
      for(int arm=0;arm<arms;arm++){
        double angle=arm*2*Math.PI/arms+variant*.67;
        Point3 dir=along.mul(Math.cos(angle)).add(side.mul(Math.sin(angle)));
        double spread=reach*(variant==1?1.15:variant==2?.82:variant==5?1.08:1);
        double uneven=variant==3?(arm%3-1)*.45:variant==4?arm*.52:0;
        Point3 elbow=root.add(dir.mul(spread*.48)).add(new Point3(0,.4+Math.max(0,uneven),0));
        Point3 tip=root.add(dir.mul(spread)).add(new Point3(0,rise+uneven,0));
        branch(out,root,elbow,stem*.65,bark);branch(out,elbow,tip,.19,bark);
        double rx=type==Planting.BIRCH?.85:type==Planting.CHERRY?1.45:1.2;
        double ry=type==Planting.BIRCH?2.3:type==Planting.CHERRY?1.15:1.65;
        crown(out,tip,along,rx,rx*(variant==1?1.1:.85),ry,leaf,variant+arm);
        if(variant==2||variant==3||variant==5){
          Point3 twig=tip.add(side.mul((arm%2==0?1:-1)*.65)).add(new Point3(0,.65,0));
          branch(out,elbow,twig,.12,bark);crown(out,twig,along,rx*.75,rx*.7,ry*.78,leaf,arm+2);
        }
      }
      if(variant!=5){
        double height=type==Planting.BIRCH?2.65:type==Planting.CHERRY?1.1:1.8;
        Point3 top=root.add(new Point3(0,height,0));branch(out,root,top,stem*.6,bark);
        crown(out,top,along,type==Planting.BIRCH?.9:1.6,type==Planting.BIRCH?.85:1.35,type==Planting.CHERRY?1.25:1.65,leaf,variant+1);
      }
    }
    return List.copyOf(out);
  }
  private static Material bark(Planting type){return switch(type){case BIRCH->Material.BIRCH_LOG;case SPRUCE->Material.SPRUCE_LOG;case CHERRY->Material.CHERRY_LOG;default->Material.OAK_LOG;};}
  private static Material leaves(Planting type){return switch(type){case BIRCH->Material.BIRCH_LEAVES;case SPRUCE->Material.SPRUCE_LEAVES;case CHERRY->Material.CHERRY_LEAVES;default->Material.OAK_LEAVES;};}
  private static double stem(Planting type){return type==Planting.BIRCH?.34:type==Planting.SPRUCE?.44:.52;}
  private static int spruceTiers(int v){return new int[]{5,4,6,4,5,3}[v];}
  private static double spruceStep(int v){return new double[]{.82,1.15,.72,1.02,.9,1.3}[v];}
  /** Street trees share the legacy stem contacts. Only WALK bands select these crowns.
   * Planting strips, junctions, freestanding decorations and flower beds keep their models. */
  static List<Part> sidewalk(Point3 foot,Planting type,Point3 along){
    if(type==Planting.NONE||type==Planting.FLOWERS)return model(foot,type,along);
    int v=variant(foot,type);
    var out=new ArrayList<Part>();
    var bark=bark(type);var leaves=leaves(type);
    double stem=stem(type),fork=4.7;
    out.add(part(foot,foot,stem,fork+.45,true,bark));
    var root=raised(foot,fork);
    if(type==Planting.SPRUCE){
      double leader=spruceTiers(v)*spruceStep(v)+.65;
      out.add(part(root,root,.28,leader,true,bark));
      spruce(out,root,along,v,leader,bark,leaves);
    }else deciduous(out,root,along,type,v,stem,bark,leaves);
    return List.copyOf(out);
  }
  private static Point3 raised(Point3 p,double h){return RoadFixtures.offset(p,0,h,0);}
  private static Point3 radial(Point3 along,double a){return along.mul(Math.cos(a)).add(along.left().mul(Math.sin(a)));}
  // A spray narrows to its tip and follows the slope of the branch it grows from.
  private static void spray(List<Part> out,Point3 a,Point3 b,Point3 side,double base,double tip,double h,Material leaf){
    out.add(new Part(a,b,1,h,leaf.color,false,true,side.mul(base),side.mul(tip),leaf.surface));
  }
  private static void spruce(List<Part> out,Point3 root,Point3 along,int v,double leader,Material bark,Material leaf){
    int rows=7+v%3;
    for(int row=0;row<rows;row++){
      double t=row/(double)rows;
      double spread=(2.05+.13*(v%4))*(1-t)+.18;
      var seat=raised(root,.24+t*leader);
      int arms=8-row*3/rows;
      for(int i=0;i<arms;i++){
        var dir=radial(along,i*2*Math.PI/arms+row*2.4+v*.53);
        double len=spread*(.91+.11*Math.sin(i*7.7+row*3.4+v));
        var tip=raised(seat.add(dir.mul(len)),-len*.22);
        var elbow=raised(seat.add(dir.mul(len*.6)),-len*.15);
        branch(out,seat,elbow,.115,bark);
        spray(out,seat,elbow,dir.left(),.36,len*.64,.57,leaf);
        spray(out,elbow,tip,dir.left(),len*.64,.16,.47,leaf);
        if(row<4){
          var twig=tip.add(dir.left().mul(len*(i%2==0?.19:-.19)));
          spray(out,raised(elbow,-.14),raised(twig,-.13),dir.left(),len*.35,.12,.31,leaf);
        }
      }
    }
    box(out,raised(root,leader-.55),along,.51,.55,.81,leaf);
    box(out,raised(root,leader+.26),along,.23,.22,.44,leaf);
  }
  private static void deciduous(List<Part> out,Point3 root,Point3 along,Planting type,int v,
                                double stem,Material bark,Material leaf){
    boolean birch=type==Planting.BIRCH,cherry=type==Planting.CHERRY;
    int arms=(birch?7:6)+v%3;
    double height=birch?3.52:cherry?1.62:2.65;
    var leader=raised(root.add(radial(along,v).mul(.18)),height);
    branch(out,root,leader,stem*.55,bark);
    for(int i=0;i<arms;i++){
      double t=i/(double)arms,phase=v*.82+i*2.39996;
      var dir=radial(along,phase);
      double radius=(birch?1.13:cherry?2.37:1.91)*(1-.38*t)*(.98+.115*Math.cos(phase*3));
      double rise=(birch?-.1:.12)+height*t+.25*Math.sin(i*4.1+v);
      var fork=raised(root,-1.0+t*height*.84);
      var bend=raised(root.add(dir.mul(radius*.41)),rise-.42);
      var tip=raised(root.add(dir.mul(radius)),rise);
      branch(out,fork,bend,stem*.56,bark);branch(out,bend,tip,stem*.36,bark);
      double width=(birch?.82:cherry?1.26:1.22)*(1-t*.22);
      double h=(birch?2.12:cherry?1.37:1.91)*(.97+.11*Math.sin(i+v));
      tuft(out,raised(tip,-.23),dir,width,h,leaf,i+v);
      var offshoot=radial(dir,(i%2==0?1:-1)*1.21);
      var twig=raised(bend.add(offshoot.mul(width*.84)),.56+.18*Math.sin(phase));
      branch(out,bend,twig,.113,bark);
      tuft(out,twig,offshoot,width*.81,h*.83,leaf,v+2*i);
      if(cherry||birch){
        var end=tip.add(dir.mul(width*.59));
        box(out,raised(end,-.48-.23*Math.sin(i*2.3)),dir,width*.63,width*.53,.83,leaf);
      }
    }
    tuft(out,raised(leader,-.32),radial(along,v),birch?.75:1.29,birch?1.93:1.62,leaf,v);
  }
  // Disjoint strips make a clipped, asymmetric silhouette without coincident leaf faces.
  private static void tuft(List<Part> out,Point3 origin,Point3 dir,double radius,double h,Material leaf,int seed){
    for(int layer=0;layer<3;layer++){
      double f=layer==0?.77:layer==1?1:.67;
      double length=radius*f,width=radius*f*.91;
      var mid=raised(origin,h*layer/3).add(dir.left().mul(.14*Math.sin(layer+seed)));
      var first=mid.sub(dir.mul(length*.46));var last=mid.add(dir.mul(length*.53));
      spray(out,mid.sub(dir.mul(length)),first,dir.left(),width,2*width,h/3,leaf);
      spray(out,first,last,dir.left(),2*width,2*width,h/3,leaf);
      spray(out,last,mid.add(dir.mul(length)),dir.left(),2*width,.87*width,h/3,leaf);
    }
  }
  private static void branch(List<Part> out,Point3 a,Point3 b,double size,Material material){out.add(part(a,b,size,size,false,material));}
  /** Stepped leaf masses, with clipped corners and offset lobes instead of flat discs. */
  private static void crown(List<Part> out,Point3 base,Point3 along,double rx,double rz,double height,Material leaf,int shape){
    Point3 side=along.left();
    double[] profile=shape%3==0?new double[]{.62,.92,1,.76,.42}:shape%3==1?new double[]{.78,1,.88,.65,.3}:new double[]{.48,.8,1,.9,.56};
    for(int level=0;level<profile.length;level++){
      double f=profile[level],dy=height*level/profile.length;
      Point3 center=base.add(along.mul(Math.sin(shape+level*1.2)*.09)).add(side.mul(Math.cos(shape*1.7+level)*.08)).add(new Point3(0,dy,0));
      double h=height/profile.length+.035;
      box(out,center,along,2*rx*f,1.32*rz*f,h,leaf);
      box(out,center,along,1.32*rx*f,2*rz*f,h,leaf);
    }
  }
  private static void box(List<Part> out,Point3 center,Point3 along,double length,double width,double height,Material material){
    out.add(part(center.sub(along.mul(length/2)),center.add(along.mul(length/2)),width,height,false,material));
  }
  private static int variant(Point3 foot,Planting type){
    long x=Math.round(foot.x()*16),z=Math.round(foot.z()*16);
    long h=x*0x9E3779B97F4A7C15L^z*0xC2B2AE3D27D4EB4FL^type.ordinal()*0x165667B19E3779F9L;
    h=(h^(h>>>30))*0xBF58476D1CE4E5B9L;h=(h^(h>>>27))*0x94D049BB133111EBL;
    return (int)Math.floorMod(h^(h>>>31),6);
  }
  private static List<Part> flowers(Point3 foot,Point3 along){
    var out=new ArrayList<Part>();var side=along.left();
      // Recessed soil surrounded by a real continuous rim, with planted clusters and petals.
      box(out,foot.add(new Point3(0,.025,0)),along,3.5,1.65,.16,Material.SOIL);
      for(int sign:new int[]{-1,1}){
        box(out,foot.add(side.mul(sign*.84)),along,3.8,.16,.32,Material.CONCRETE);
        box(out,foot.add(along.mul(sign*1.84)),side,1.65,.16,.32,Material.CONCRETE);
      }
      for(int row=-1;row<=1;row++)for(int i=-3;i<=3;i++){
        double h=.3+.05*Math.sin(i*2.3+row);Point3 at=foot.add(along.mul(i*.48+row*.05)).add(side.mul(row*.45)).add(new Point3(0,.16,0));
        box(out,at,along,.43,.36,h,Material.OAK_LEAVES);
        Point3 bloom=at.add(new Point3(0,h+.02,0));Material petal=((i-row)%3==0)?Material.FLOWER_WHITE:((i+row)%2==0)?Material.FLOWER_PINK:Material.FLOWER_YELLOW;
        box(out,bloom,along,.28,.11,.055,petal);box(out,bloom,side,.28,.11,.055,petal);
        box(out,bloom.add(new Point3(0,.045,0)),along,.07,.07,.04,Material.FLOWER_YELLOW);
      }return List.copyOf(out);
  }
  private enum Material {
    OAK_LOG(RoadFixtures.Surface.OAK_LOG,0xffffffff),
    BIRCH_LOG(RoadFixtures.Surface.BIRCH_LOG,0xffffffff),
    SPRUCE_LOG(RoadFixtures.Surface.SPRUCE_LOG,0xffffffff),
    CHERRY_LOG(RoadFixtures.Surface.CHERRY_LOG,0xffffffff),
    OAK_LEAVES(RoadFixtures.Surface.OAK_LEAVES,0xff83ac58),
    BIRCH_LEAVES(RoadFixtures.Surface.BIRCH_LEAVES,0xff95b965),
    SPRUCE_LEAVES(RoadFixtures.Surface.SPRUCE_LEAVES,0xff63895d),
    CHERRY_LEAVES(RoadFixtures.Surface.CHERRY_LEAVES,0xffffffff),
    SOIL(RoadFixtures.Surface.SOIL,0xffcab5a0),
    CONCRETE(RoadFixtures.Surface.CONCRETE,0xffc1c3be),
    FLOWER_WHITE(RoadFixtures.Surface.PAINT,0xfff3f1db),
    FLOWER_PINK(RoadFixtures.Surface.PAINT,0xfff79bc1),
    FLOWER_YELLOW(RoadFixtures.Surface.PAINT,0xfff5cf58);
    final RoadFixtures.Surface surface;final int color;
    Material(RoadFixtures.Surface surface,int color){this.surface=surface;this.color=color;}
  }
  private static Part part(Point3 a,Point3 b,double width,double height,boolean solid,Material material){
    return new Part(a,b,width,height,material.color,solid,true).withSurface(material.surface);
  }
  private RoadPlants(){}
}
