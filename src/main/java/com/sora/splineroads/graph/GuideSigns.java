package com.sora.splineroads.graph;

import java.util.*;

/** A sign carries a movement and its destination. Its artwork is independent of world coordinates. */
public final class GuideSigns {
    public enum Form {
        THROUGH("直行"), DIRECT("定向"), INDIRECT("非定向"), LOOP("回环");
        public final String label;
        Form(String label){this.label=label;}
    }
    public record Branch(String id,int side,Form form,String lane){
        public Branch {
            if(id==null||id.isBlank()||id.length()>100||Math.abs(side)>1||(side==0)!=(form==Form.THROUGH))
                throw new IllegalArgumentException("标牌分支无效");
            Objects.requireNonNull(form);Objects.requireNonNull(lane);
        }
        public String label(){return side==0?"直行":form.label+(side<0?"左转":"右转");}
    }
    public static final Branch THROUGH=new Branch("through",0,Form.THROUGH,"");
    public static final String HEADER="header";
    public enum Field {
        MAIN("目的地"), SUB("目的地副文字"), ROUTE("道路编号"), ROAD("道路名称"), ROAD_SUB("道路名称副文字"), EXIT("出口号／立交名"), DISTANCE("距离（含单位）");
        public final String label;Field(String label){this.label=label;}
    }
    public record Legend(Map<Field,String> words,boolean number,boolean roadName,boolean exit,boolean distance){
        public static final Legend EMPTY=new Legend(Map.of(),true,true,true,true);
        public Legend{
            words=Map.copyOf(words);
            for(String word:words.values())Gantries.Gantry.check(word);
        }
        public String get(Field f){return words.getOrDefault(f,"");}
        public boolean showsNumber(){return number&&!get(Field.ROUTE).isBlank();}
        public boolean showsRoadName(){return roadName&&(!get(Field.ROAD).isBlank()||!get(Field.ROAD_SUB).isBlank());}
        public boolean showsExit(){return exit&&!get(Field.EXIT).isBlank();}
        public boolean showsDistance(){return distance&&!get(Field.DISTANCE).isBlank();}
        public Legend with(Field f,String value){
            var copy=new EnumMap<Field,String>(Field.class);copy.putAll(words);
            if(value.isEmpty())copy.remove(f);else copy.put(f,value);
            return new Legend(copy,number,roadName,exit,distance);
        }
    }
    /** Bearings are in the driver's frame, clockwise towards the right. Opposing wiggles cancel. */
    public static Branch classify(String id,int departureSide,double destinationBearing,double winding,String lane){
        int side=Math.abs(Math.sin(destinationBearing))>.12?(Math.sin(destinationBearing)<0?-1:1):departureSide;
        Form form=Math.abs(winding)>Math.PI&&Math.signum(winding)!=side?Form.LOOP:departureSide==side?Form.DIRECT:Form.INDIRECT;
        return new Branch(id,side,form,lane);
    }
    public static int columns(List<Branch> branches){
        int left=0,right=0;for(var b:branches){if(b.side()<0)left++;if(b.side()>0)right++;}return Math.max(1,Math.max(left,right));
    }
    /** Coordinates in metres on the face, measured up from the main board's bottom and from its centre. */
    public static List<Point3> symbol(Branch branch,int column){
        var p=new ArrayList<Point3>();
        if(branch.side()==0)return List.of(point(0,.21),point(0,2.94));
        double side=branch.side(),tip=1.74+1.95*column;
        double level=.59+.11*column;
        p.add(point(0,.21));
        switch(branch.form()){
            case DIRECT -> {
                p.add(point(0,level));
                for(int i=1;i<=12;i++){
                    double a=i*Math.PI/24;
                    p.add(point(side*.62*(1-Math.cos(a)),level+.49*Math.sin(a)));
                }
                p.add(point(side*tip,level+.49));
            }
            case INDIRECT -> {
                p.add(point(0,level));
                for(var xy:new double[][]{{-.20,.18},{-.31,.31},{-.33,.42},{-.25,.52},{-.08,.57},{.14,.58},{tip,.58}})
                    p.add(point(side*xy[0],level+xy[1]));
            }
            case LOOP -> {
                p.add(point(0,level+.80));
                for(int i=1;i<=24;i++){
                    double a=i*Math.PI*1.5/24;
                    p.add(point(side*.25*(Math.cos(a)-1),level+.80+.23*Math.sin(a)));
                }
                p.add(point(side*tip,level+.57));
            }
            default -> throw new IllegalArgumentException("匝道图例无效");
        }
        return List.copyOf(p);
    }
    private static Point3 point(double x,double y){return new Point3(x,0,y);}
    private GuideSigns(){}
}
