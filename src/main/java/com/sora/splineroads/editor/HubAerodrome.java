package com.sora.splineroads.editor;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** Full-size SR airport lots. The small terminal is a single-level split hall.
 * Medium and large terminals put departing passengers on the upper deck.
 * Coordinates refer to the entrance datum. The airfield is part of the same
 * lot and the same construction transaction as the landside facilities. */
final class HubAerodrome extends HubBuildings {
    private static final Block WHITE = Blocks.WHITE_CONCRETE;
    private static final Block YELLOW = Blocks.YELLOW_CONCRETE;
    private static final Block BLUE = Blocks.CYAN_CONCRETE;
    private static final Block LIGHT = Blocks.SEA_LANTERN;
    private static final Block PAVEMENT = Blocks.POLISHED_ANDESITE;
    private static final Block STONE = Blocks.SMOOTH_QUARTZ;
    private static final Block DARK = Blocks.POLISHED_DEEPSLATE;
    private static final Block AIR = Blocks.AIR;

    private final int model = style(lot.variant());
    private final int end = n == 1 ? 34 : n == 2 ? 46 : 56;
    private final int half = n == 1 ? 41 : n == 2 ? 62 : 98;
    private final int up = n == 1 ? 0 : n == 2 ? 5 : 6;
    private final int security = n == 1 ? 19 : n == 2 ? 26 : 31;
    private final int cross = security + (n == 1 ? 5 : 8);
    private final int[] gates = switch(n) {
        case 1 -> new int[]{-30,-8};
        case 2 -> new int[]{-52,-30,-8,18,40};
        default -> new int[]{-80,-56,-32,-8,16,40,64,88};
    };
    private final int bridgeLength = n == 1 ? 14 : n == 2 ? 20 : 24;
    private final int taxi = d - (n == 1 ? 22 : n == 2 ? 30 : 41);
    private final int runwayHalf = n == 1 ? 5 : n == 2 ? 6 : 8;
    private final int runway = d - runwayHalf - 2;

    HubAerodrome(StreetZone.Lot lot) {
        super(lot);
    }

    @Override
    void build() {
        plaza(half,false);
        hall(half,end,up+7,up+10+n,5);
        terminal();
        field();
        concourse();
        arrivals();
        groundServices();
        tower();
    }

    private void terminal() {
        // Landside and secure areas have distinct routes. Leave a common
        // nine-metre central entry before the passenger streams split.
        fill(0,0,0,3,10,end,trim);
        if(up != 0) {
            floor(-half+1,half-1,up,9,end-1,STONE);
            fill(-half+1,half-1,up,up,9,9,Blocks.GLASS);
            for(int x=-half+5;x<half;x+=8) {
                for(int z=12;z<end;z+=7) put(x,up-1,z,LIGHT);
            }
            for(int x=18;x<half-9;x+=21) {
                for(int side : new int[]{1,-1}) {
                    column(side*x,0,up-2,11,trim);
                    column(side*x,0,up-2,security,trim);
                }
            }
            flight(-8,0,10,0,1,up);
            overhead(-8,0,9,front,"出发 ↑","Departures");
            desk(-half+8,0,15,"行李寄存","Storage");
            amenities(-half+8,0,21);
            desk(-20,0,18,"机场问讯","Information");
            desk(-20,0,25,"地面服务","Services");
            desk(-half+8,0,end-8,"接驳巴士","Shuttle");
            for(int z=18;z<end-4;z+=4) {
                for(int x=-half+16;x<-29;x+=9) bank(x,0,z,5,front);
            }
            amenities(half-9,up,13);
            desk(16,up,17,"航班问讯","Information");
            desk(30,up,17,"超限行李","Oversize");
            if (n == 3) {
                desk(43,up,17,"无障碍服务","Assistance");
                desk(58,up,17,"中转服务","Transfers");
            }
            for(int z=13;z<security-4;z+=4) {
                for(int x=3;x<=9;x+=6) bank(x,up,z,4,front);
            }
        }
        int check = up == 0 ? 14 : up + 14;
        int desks = n == 1 ? 3 : n == 2 ? 6 : 10;
        for(int j=0; j<desks; j++) {
            int x=-17-8*j;
            desk(x,up,check,j==0?"值机 · 托运":"人工值机 "+(j+1),"Check-in");
            if (up != 0) {
                floor(x,x,up,check-4,check-1,YELLOW);
                for(int s : new int[]{-1,1}) {
                    column(x+s*2,up,up,check-3,trim);
                }
            }
        }
        for(int x=-5;x<=-1;x+=2) {
            put(x,up,check,trim);
            put(x,up+1,check,Blocks.BLACK_CONCRETE);
            put(x,up+2,check,LIGHT);
        }
        overhead(-3,up,check,front,"自助值机","Kiosks");
        fill(-half+1,up==0 ? -1 : half-1,up,up+2,security,security,pane);
        for(int j=0;j<n;j++) {
            int x=-8-j*20;
            fill(x-3,x+3,up,up+2,security,security,AIR);
            control(x,up,security,front,"安检 "+(j+1),"Security",true);
            floor(x,x,up,up==0 ? 9 : check-2,cross,YELLOW);
        }
        overhead(-8,up,security+3,front,"候机厅","Gates");
        int last=gates[gates.length-1];
        floor(gates[0],last,up,cross,cross,YELLOW);
        if(up==0) {
            amenities(-half+6,0,25);
            desk(-20,0,28,"餐饮区","Café");
        } else {
            amenities(half-7,up,security+2);
            desk(-half+7,up,security+4,"餐饮区","Café");
            desk(half-7,up,end-8,"贵宾室","Lounge");
        }
    }

    private void concourse() {
        // The satellite has exactly one departures connector. All passengers
        // transfer along the airside gallery to their gate. The other plans
        // have directly adjoining, paired or offset departure fingers.
        int first=gates[0], last=gates[gates.length-1];
        int tip=end+bridgeLength-(model==1 ? 6 : 0);
        int satelliteEnd=tip-4;
        if(model==3) {
            enclosed(-11,-5,end,satelliteEnd-8,up);
            enclosed(first-6,last+6,satelliteEnd-8,satelliteEnd,up);
            fill(-10,-6,up,up+2,end,satelliteEnd-5,AIR);
            floor(-8,-8,up,cross,satelliteEnd-4,YELLOW);
            floor(first,last,up,satelliteEnd-4,satelliteEnd-4,YELLOW);
            overhead(-8,up,end+1,front,"卫星厅 →","Satellite");
            for(int x=first-4; x<=last+4; x+=9) {
                if (nearGate(x)) continue;
                bank(x-1,up,satelliteEnd-6,3,back);
            }
        }
        for (int i=0;i<gates.length;i++) {
            int x=gates[i];
            int bankStart=cross+2;
            for(int z=bankStart;z<end-4;z+=3) {
                bank(x+3,up,z,4,back);
                if (up!=0 || x==last) bank(x-6,up,z,4,front);
            }
            if(model!=3) {
                floor(x,x,up,cross,end,YELLOW);
                control(x,up,end-3,front,"登机口 "+(i+1),"Boarding",false);
            } else {
                control(x,up,satelliteEnd-2,front,"登机口 "+(i+1),"Boarding",false);
            }
            int jetX=x;
            int start=model==3?satelliteEnd:end;
            if (model==2) {
                int reach=end+bridgeLength-6;
                enclosed(x-4,x+4,end,reach,up);
                for(int z=end+3;z<reach-1;z+=3) {
                    bank(x-3,up,z,2,front);
                    bank(x+2,up,z,2,back);
                }
                // Pair neighbouring fingers, keeping the space between pairs
                // available for service vehicles and the arrivals corridor.
                if (i%2==0 && i+1<gates.length && (x>0 || gates[i+1]<0)) {
                    int adjacent=gates[i+1];
                    int mid=end+4;
                    enclosed(x+4,adjacent-4,mid-2,mid+2,up);
                    fill(x+4,x+4,up,up+2,mid-1,mid+1,AIR);
                }
                if(i%2==1 && (gates[i-1]>0 || x<0))
                    fill(x-4,x-4,up,up+2,end+3,end+5,AIR);
                fill(x-1,x+1,up,up+2,end,end,AIR);
                start=reach;
            } else if (model==4) {
                // Both joints are walkable turns, not sloped blocks or a
                // diagonal chain joined only by its corners.
                jetX=x+(x<0?-4:4);
                int bend=end+bridgeLength/2;
                enclosed(x-2,x+2,end,bend-2,up);
                enclosed(Math.min(x,jetX)-2,Math.max(x,jetX)+2,bend-2,bend+2,up);
                fill(x-1,x+1,up,up+2,end,end,AIR);
                fill(x-1,x+1,up,up+2,bend-2,bend,AIR);
                floor(Math.min(jetX,x),Math.max(jetX,x),up,bend,bend,YELLOW);
                start=bend+2;
            }
            enclosed(jetX-2,jetX+2,start,tip,up);
            fill(jetX-1,jetX+1,up,up+2,start,start,AIR);
            fill(jetX-1,jetX+1,up,up+2,tip,tip,AIR);
            floor(jetX,jetX,up,start,tip,YELLOW);
            overhead(jetX,up,tip-1,front,"登机桥 "+(i+1),"Bridge");
            if (up>0) flight(jetX,0,tip+up,0,-1,up);
            int stop = tip+up+5;
            floor(jetX,jetX,0,tip+up+1,stop,YELLOW);
            stand(jetX,stop);
        }
        // Kept clear from end to end so that each bridge also has a ground
        // route to the common arrivals channel.
        int z=tip+up+6;
        floor(first-5,Math.max(9,last+5),0,z,z,BLUE);
        floor(9,9,0,end,z,BLUE);
    }

    private boolean nearGate(int x) {
        for(int gate:gates) if(Math.abs(gate-x)<=3) return true;
        return false;
    }

    private void enclosed(int l,int r,int lo,int hi,int y) {
        floor(l,r,y,lo,hi,STONE);
        for(int x=l;x<=r;x++) for(int z=lo;z<=hi;z++) {
            boolean frame=(x==l||x==r)&&(z==lo||z==hi);
            if (frame && y>0) column(x,0,y-2,z,trim);
            if(x==l||x==r||z==lo||z==hi) column(x,y,y+2,z,frame?trim:pane);
            put(x,y+3,z,(z%5==0 ? (x%4==0?LIGHT:trim) : skin));
        }
    }

    private void arrivals() {
        floor(9,9,0,10,end,BLUE);
        floor(3,9,0,10,10,BLUE);
        fill(7,11,0,2,end,end,AIR);
        for(int x:new int[]{6,12}) fill(x,x,0,2,end+1,end+5,pane);
        floor(6,12,4,end+1,end+5,trim);
        overhead(9,0,end+5,back,"到达","Arrivals");
        fill(1,5,0,2,end-4,end-4,pane);
        fill(13,half-1,0,2,end-4,end-4,pane);
        control(9,0,end-4,back,"到达通道","Arrivals",false);
        int count=2*n;
        int z=end-12;
        for(int i=0;i<count;i++) {
            int x=17+12*i;
            for(int a=-4;a<=4;a++) for(int b=-3;b<=3;b++) {
                int radius=Math.max(0,Math.abs(a)-1)+Math.abs(b);
                if(radius<6) put(x+a,0,z+b,radius>=4||Math.abs(a)==4||Math.abs(b)==3?DARK:trim);
            }
            fill(x-1,x+1,1,1,z-1,z+1,skin);
            label(x,2,z,back,"行李提取","Belt "+(i+1));
            label(x,2,z,front,"行李提取","Belt "+(i+1));
            put(x-2,1,z-2,Blocks.RED_CONCRETE);
            put(x+2,1,z+2,Blocks.YELLOW_CONCRETE);
        }
        desk(half-7,0,13,"行李查询","Lost bags");
        desk(16,0,13,"问讯","Info");
        if (up==0) amenities(26,0,13);
        else amenities(half-7,0,19);
        overhead(9,0,12,back,"出口 ↓","Exit");
        if(up>0) {
            for(int x=15;x<half-16;x+=11)
                for(int row=17;row<end-16;row+=4) bank(x,0,row,5,front);
        }
    }

    private void field() {
        int ramp=taxi-4-n;
        floor(-c,c,0,end+1,ramp,Blocks.LIGHT_GRAY_CONCRETE);
        // Service lane parallel to the terminal.
        floor(-c,c,0,end+2,end+5,PAVEMENT);
        for(int x=-c;x<=c;x+=4) put(x,-1,end+4,WHITE);
        int t=n+1;
        floor(-c,c,0,taxi-t,taxi+t,PAVEMENT);
        floor(-c,c,0,runway-runwayHalf,runway+runwayHalf,Blocks.GRAY_CONCRETE);
        for(int x=-c;x<=c;x++) {
            int edge=c-Math.abs(x);
            put(x,-1,taxi,YELLOW);
            if(Math.abs(x)%10<5 && edge>8) put(x,-1,runway,WHITE);
            for(int s:new int[]{-1,1}) {
                put(x,-1,runway+s*(runwayHalf-1),x%8==0?LIGHT:WHITE);
                if(edge>=3&&edge<=8)
                    for(int k=1;k<runwayHalf-1;k+=2) put(x,-1,runway+s*k,WHITE);
                if(edge==10 || edge==11) put(x,-1,runway+s*2,WHITE);
                if(x%7==0) put(x,-1,taxi+s*t,Blocks.LIGHT_BLUE_CONCRETE);
                if (x%14==0) put(x,-1,ramp-2,LIGHT);
                if (edge<2 && x%2==0) put(x,-1,runway+s*(runwayHalf-2),LIGHT);
            }
        }
        for(int side : new int[]{-1,1}) {
            int x=side*(c-14);
            floor(x-t,x+t,0,taxi+1,runway-2,PAVEMENT);
            floor(x,x,0,taxi+1,runway-1,YELLOW);
            for(int k=0;k<=t;k++) put(x-side*(t-k),-1,taxi+k,YELLOW);
            floor(x-t,x+t,0,taxi-t-4,taxi-t-1,PAVEMENT);
            floor(x,x,0,taxi-t-4,taxi,YELLOW);
        }
    }

    private void stand(int x,int start) {
        int halfBay=6+n;
        int base=taxi-7-n;
        floor(x,x,0,start,taxi,YELLOW);
        floor(x-3,x+3,0,start+2,start+2,YELLOW);
        for(int s:new int[]{-1,1}) {
            int line=x+s*halfBay;
            floor(line,line,0,start+1,base,WHITE);
            for(int z=start+3;z<base-2;z+=4) put(line-s,-1,z,Blocks.RED_CONCRETE);
            floor(Math.min(x+3*s,line),Math.max(x+3*s,line),0,base,base,WHITE);
        }
    }

    private void groundServices() {
        int x=c-(n==3 ? 14 : 9);
        int rear=end+8+4*n;
        int width=n+5;
        for(int side:new int[]{-1,1}) {
            int wall=x+side*width;
            fill(wall,wall,0,6,end+2,rear,skin);
            fill(wall,wall,0,5,rear-3,rear,trim);
        }
        fill(x-width,x+width,0,6,end+2,end+2,trim);
        for(int i=-width;i<=width;i++) {
            int h=6+(width-Math.abs(i))/3;
            floor(x+i,x+i,h+1,end+2,rear,i%4==0?Blocks.GLASS:skin);
            column(x+i,6,h,rear,trim);
            column(x+i,6,h,end+2,trim);
        }
        label(x,5,rear,back,"地勤机库","Hangar");
        desk(x,0,end+6,"维修","Maintenance");
        // Mark an independent service route to the hangar.
        floor(x,x,0,rear,taxi,YELLOW);
        for(int side : new int[]{-1,1})
            floor(x+side*width,x+side*width,0,rear+1,taxi-n-3,WHITE);
    }

    private void tower() {
        int x=c-7;
        int z=14+3*n;
        int h=8+2*n;
        fill(x-1,x+1,0,h-1,z-1,z+1,skin);
        floor(x-3,x+3,h,z-3,z+3,trim);
        for(int i=-3;i<=3;i++) for(int k=-3;k<=3;k++)
            if(Math.abs(i)==3||Math.abs(k)==3)
                column(x+i,h,h+2,z+k,Math.abs(i*k)==9?skin:pane);
        for(int i=0;i<h;i++) face(x,i,z-2,Blocks.LADDER,front);
        // A gap in the cabin sill gives the ladder a real landing.
        put(x,h-1,z-1,trim);
        label(x,3,z+1,back,"塔台","Tower");
        floor(x-4,x+4,h+4,z-4,z+4,trim);
        fill(x-2,x+2,h,h,z+2,z+2,Blocks.BLACK_CONCRETE);
        bank(x-1,h,z,3,back);
        put(x,h+2,z,LIGHT);
        column(x,h+4,h+5,z,WHITE);
        put(x,h+6,z,Blocks.RED_CONCRETE);
    }
}
