package com.sora.splineroads.editor;

import java.util.AbstractList;
import java.util.List;

/** Coordinates u run along the aisle, v across it. Every row opens onto a full-width aisle. */
public record ParkingLayout(int x, int z, boolean alongX, int columns, int depth, Size size,
                            List<Row> rows, List<Integer> aisles) {
    public enum Direction { AUTO, X, Z }
    public record Size(int length, int width, int aisle) {
        public Size {
            if(length<2 || length>32 || width<2 || width>32 || aisle<2 || aisle>32)
                throw new IllegalArgumentException("尺寸须为 2 至 32 米的整数");
        }
    }
    // Both the paint on the outside of each line and the open ends of each aisle sit on this apron.
    public static final int RIM=1;
    public record Row(int start, boolean opensForward) {}
    public long count(){return (long)columns*rows.size();}
    public int span(){return columns*size.width+2*RIM;}
    public long area(){return (long)span()*depth;}
    /** Signed edges select the low / high face of the tile. Each painted face owns only its half
     * of the stripe, including the apron. No two painted surfaces occupy the same space. */
    public record Cell(int side,int back,boolean aisle,Stop stop) {}
    public enum Stop {
        NONE, LEFT_CAP, CENTRE, RIGHT_CAP, LEFT_HALF, RIGHT_HALF;
        public static Stop at(int column,int width){
            int offset=2*column+1-width;
            return switch(offset){
                case -2 -> LEFT_CAP;
                case -1 -> LEFT_HALF;
                case 0 -> CENTRE;
                case 1 -> RIGHT_HALF;
                case 2 -> RIGHT_CAP;
                default -> NONE;
            };
        }
    }
    public Cell cell(int u,int v){
        boolean outer=u==0||u==span()-1;
        int cycle=2*size.length+size.aisle;
        int local=Math.floorMod(v-RIM,cycle);
        int index=Math.floorDiv(v-RIM,cycle)*2+(local>=size.length+size.aisle?1:0);
        if(index>=0&&index<rows.size()&&(local<size.length||local>=size.length+size.aisle)){
            var row=rows.get(index);
            int offset=v-row.start;
            int column=Math.floorMod(u-RIM,size.width);
            int side=u==0?1:u==span()-1?-1:column==0?-1:column==size.width-1?1:0;
            boolean end=offset==(row.opensForward?0:size.length-1);
            int back=end&&!outer?(row.opensForward?-1:1):0;
            return new Cell(side,back,false,back==0?Stop.NONE:Stop.at(column,size.width));
        }
        if(v==0)return new Cell(0,outer?0:1,false,Stop.NONE);
        if(v==depth-1)return new Cell(0,outer||rows.get(rows.size()-1).opensForward?0:-1,false,Stop.NONE);
        return new Cell(0,0,true,Stop.NONE);
    }
    public int widthX(){return alongX?span():depth;}
    public int widthZ(){return alongX?depth:span();}

    public record Bounds(int x,int z,int width,int depth) {
        public long area(){return (long)width*depth;}
        private int chunksX(){return ((x+width-1)>>4)-(x>>4)+1;}
        public long pages(){return (long)chunksX()*(((z+depth-1)>>4)-(z>>4)+1);}
        public Bounds page(long index){
            int u=((x>>4)+(int)(index%chunksX()))<<4,v=((z>>4)+(int)(index/chunksX()))<<4;
            int a=Math.max(x,u),b=Math.max(z,v);
            return new Bounds(a,b,Math.min(x+width,u+16)-a,Math.min(z+depth,v+16)-b);
        }
        public boolean contains(Bounds b){
            return x<=b.x&&z<=b.z&&x+width>=b.x+b.width&&z+depth>=b.z+b.depth;
        }
        public static Bounds of(int x0,int z0,int x1,int z1){
            int x=Math.min(x0,x1),z=Math.min(z0,z1);
            long w=(long)Math.max(x0,x1)-x+1,d=(long)Math.max(z0,z1)-z+1;
            if(x< -29999984||z< -29999984||x+w>29999984||z+d>29999984)
                throw new IllegalArgumentException("超出世界范围");
            return new Bounds(x,z,(int)w,(int)d);
        }
    }
    public static ParkingLayout plan(int x0,int z0,int x1,int z1,Size size,Direction direction){
        return plan(Bounds.of(x0,z0,x1,z1),size,direction);
    }
    public static ParkingLayout plan(Bounds box,Size size,Direction direction){
        int x=box.x,z=box.z,w=box.width,d=box.depth;
        var east=fit(x,z,w,d,size,true);
        var south=fit(x,z,d,w,size,false);
        var layout=switch(direction){
            case X -> east;
            case Z -> south;
            case AUTO -> east.count()>=south.count()?east:south;
        };
        if(layout.count()==0){
            int a=size.width+2*RIM,b=size.length+size.aisle+2*RIM;
            String min=direction==Direction.Z?b+" × "+a:a+" × "+b;
            throw new IllegalArgumentException("含四边各 1 米，至少 "+min+" 米"+(direction==Direction.AUTO?"（可旋转）":""));
        }
        return layout;
    }

    private static ParkingLayout fit(int x,int z,int along,int across,Size s,boolean alongX){
        int columns=Math.max(0,along-2*RIM)/s.width;
        int free=Math.max(0,across-2*RIM),cycle=s.length*2+s.aisle;
        int pairs=free/cycle,extra=free%cycle>=s.length+s.aisle?1:0;
        int used=pairs*cycle+extra*(s.length+s.aisle)+2*RIM;
        int u=(along-columns*s.width-2*RIM)/2,v=(across-used)/2;
        var rows=new AbstractList<Row>(){
            public int size(){return pairs*2+extra;}
            public Row get(int i){
                java.util.Objects.checkIndex(i,size());
                return new Row(RIM+i/2*cycle+i%2*(s.length+s.aisle),i%2==0);
            }
        };
        var aisles=new AbstractList<Integer>(){
            public int size(){return pairs+extra;}
            public Integer get(int i){return RIM+java.util.Objects.checkIndex(i,size())*cycle+s.length;}
        };
        return new ParkingLayout(x+(alongX?u:v),z+(alongX?v:u),alongX,columns,used,s,rows,aisles);
    }
}
