package com.sora.splineroads.graph;

import java.util.*;

/** Writes the native road, refuge, verge and marking surfaces in one section's local frame. */
final class TurnSurface {
    static final int ASPHALT=0xffffff,WHITE=0xf8f8f4,TACTILE=0xe9be42;
    final List<RoadForm.Face> faces=new ArrayList<>();
    final Point3 origin;
    TurnSurface(Point3 origin){this.origin=origin;}
    static Point3 up(Point3 p,double h){return new Point3(p.x(),p.y()+h,p.z());}
    void tri(Point3 a,Point3 b,Point3 c,RoadForm.Layer layer,int color,String material,double depth){
        var ab=b.sub(a);var ac=c.sub(a);
        double nx=ab.y()*ac.z()-ab.z()*ac.y(),ny=ab.z()*ac.x()-ab.x()*ac.z(),nz=ab.x()*ac.y()-ab.y()*ac.x();
        if(nx*nx+ny*ny+nz*nz<1e-16)return;
        if(ny<0){var swap=b;b=c;c=swap;}
        if(layer==RoadForm.Layer.DECK&&material.isEmpty())material="splineroads:road/asphalt";
        faces.add(new RoadForm.Face(a.sub(origin),b.sub(origin),c.sub(origin),color,layer,depth,material));
    }
    void quad(Point3 a,Point3 b,Point3 c,Point3 d,RoadForm.Layer layer,int color,String material){
        tri(a,b,c,layer,color,material,0);tri(a,c,d,layer,color,material,0);
    }
    void paint(Point3 a,Point3 b,double width,int color){
        var d=b.sub(a);double length=Math.hypot(d.x(),d.z());if(length<1e-7)return;
        var n=d.left().mul(width/(2*length));
        quad(a.add(n),b.add(n),b.sub(n),a.sub(n),RoadForm.Layer.PAINT,color,"");
    }
    private void band(CrossSection.Band b,Point3 a,Point3 c,Point3 d,Point3 e,double h,double h2,String material,double shifted,double nextShifted){
        boolean walk=b.raisedPaving();
        boolean cycle=b.kind()==CrossSection.Kind.CYCLE&&!material.equals("splineroads:road/asphalt");
        var layer=walk?RoadForm.Layer.WALK:RoadForm.Layer.DECK;
        quad(up(a,h),up(c,h),up(d,h2),up(e,h2),layer,ASPHALT,cycle?"splineroads:road/asphalt":material);
        if(cycle)quad(up(a,h),up(c,h),up(d,h2),up(e,h2),RoadForm.Layer.CYCLE_PAVEMENT,ASPHALT,material);
        if(walk){
            double low=RoadEnvelope.bandBottom(b.kind(),h+shifted)-shifted;
            double nextLow=RoadEnvelope.bandBottom(b.kind(),h2+nextShifted)-nextShifted;
            quad(up(a,low),up(e,nextLow),up(e,h2),up(a,h),RoadForm.Layer.WALL,0xb9b8b2,"");
            quad(up(d,nextLow),up(c,low),up(c,h),up(d,h2),RoadForm.Layer.WALL,0xb9b8b2,"");
            underside(up(a,low),up(c,low),up(d,nextLow),up(e,nextLow));
        }
    }
    private void underside(Point3 a,Point3 b,Point3 c,Point3 d){
        // Saved turn meshes need their own bottom; top-only triangle normalization would flip it up.
        double normalY=(c.z()-a.z())*(d.x()-b.x())-(c.x()-a.x())*(d.z()-b.z());
        if(Math.abs(normalY)<1e-12)return;
        if(normalY>0){var swap=b;b=d;d=swap;}
        // Use the wall layer's shared render lift, so the bottom and both curb walls meet exactly.
        a=a.sub(origin);b=b.sub(origin);c=c.sub(origin);d=d.sub(origin);
        faces.add(new RoadForm.Face(a,b,c,0x878787,RoadForm.Layer.WALL));
        faces.add(new RoadForm.Face(a,c,d,0x878787,RoadForm.Layer.WALL));
    }
    private void divider(CrossSection.Band b,List<RoadRibbon.Station> path,boolean start,boolean end){
        if(path.size()<2)return;
        var parts=new ArrayList<RoadFixtures.Part>();
        Streetscape.junctionDivider(parts,b,new RoadRibbon(path),start,end);
        for(var part:parts){
            var layer=switch(part.surface()){
                case SOIL -> RoadForm.Layer.SOIL;
                case LEAVES,OAK_LEAVES,BIRCH_LEAVES,SPRUCE_LEAVES,CHERRY_LEAVES -> RoadForm.Layer.LEAVES;
                case METAL -> RoadForm.Layer.METAL;
                default -> RoadForm.Layer.WALL;
            };
            var high=part.top();var low=part.bottom();
            fixtureQuad(high.get(0),high.get(1),high.get(2),high.get(3),part,layer,part.solid()?part.height():0);
            fixtureQuad(low.get(3),low.get(2),low.get(1),low.get(0),part,layer,0);
            for(int i=0;i<4;i++){
                int j=(i+1)%4;
                fixtureQuad(low.get(i),low.get(j),high.get(j),high.get(i),part,layer,0);
            }
        }
    }
    private void fixtureQuad(Point3 a,Point3 b,Point3 c,Point3 d,RoadFixtures.Part part,RoadForm.Layer layer,double depth){
        // Preserve the fixture's winding and first edge. The native fixture renderer uses these for lighting and UVs.
        a=a.sub(origin);b=b.sub(origin);c=c.sub(origin);d=d.sub(origin);
        faces.add(new RoadForm.Face(a,b,c,part.color(),layer,depth,part.surface().formMaterial));
        faces.add(new RoadForm.Face(a,c,d,part.color(),layer,depth,part.surface().formMaterial));
    }
    static boolean fixture(CrossSection.Kind k){
        return k==CrossSection.Kind.PLANTING||k==CrossSection.Kind.MEDIAN||k==CrossSection.Kind.BARRIER||k==CrossSection.Kind.NOISE_WALL;
    }
    private static RoadRibbon.Station frame(RoadRibbon.Station s,Point3 p,double scale){
        return new RoadRibbon.Station(p,s.rightX(),s.rightZ(),s.length(),scale);
    }
    void approach(RoadGraph.Segment road,RoadRibbon path,double left,double right,double paintFrom,double paintTo,boolean crossingFits,boolean joinStart,boolean joinEnd,
            boolean starts,double stop,List<RoadRibbon.Pavement> openings){
        var profile=road.edge().profile();
        double min=-profile.width()/2;
        for(var band:profile.bands()){
            double max=min+band.width(),l=Math.max(min,left),r=Math.min(max,right);min=max;
            if(r-l<1e-7)continue;
            boolean furnishing=fixture(band.kind());
            var run=new ArrayList<RoadRibbon.Station>();
            var rows=path.stations();double mid=(l+r)/2;
            for(int k=1;k<rows.size();k++){
                var s=rows.get(k-1);var t=rows.get(k);var a=path.band(s,mid);var b=path.band(t,mid);
                double h=furnishing?0:band.height();
                band(band,a.at(l),a.at(r),b.at(r),b.at(l),h,h,path.surfaceMaterial(band,(s.length()+t.length())/2,mid),
                        a.center().y()-s.center().y(),b.center().y()-t.center().y());
                if(band.tactile()){
                    double x=mid+Math.signum(mid)*(band.width()/2-.8);
                    tactile(a.at(x),b.at(x),h,h);
                }
                if(!furnishing)continue;
                if(path.dividerOpening((s.length()+t.length())/2,mid,0)){
                    divider(band,run,joinStart&&!run.isEmpty()&&run.get(0).length()==rows.get(0).length(),false);
                    run.clear();continue;
                }
                if(run.isEmpty())run.add(frame(s,s.at(mid),1));
                run.add(frame(t,t.at(mid),1));
            }
            if(furnishing&&!run.isEmpty())divider(band,run,joinStart&&run.get(0).length()==rows.get(0).length(),joinEnd);
        }
        var ribbon=road.ribbon();
        var paint=RoadPaint.approachStrips(road,path,RoadPaint.strips(road,ribbon,crossingFits?path:ribbon),starts,stop);
        for(var strip:RoadPaint.outsidePaintGaps(paint,path,openings)){
            if(strip.left()<left-1e-6||strip.right()>right+1e-6)continue;
            double from=Math.max(paintFrom,strip.a().length()),to=Math.min(paintTo,strip.b().length());
            if(to<=from+1e-7)continue;
            var a=from==strip.a().length()?strip.a():path.station(from);
            var b=to==strip.b().length()?strip.b():path.station(to);
            double h=strip.lift()-RoadPaint.SURFACE_LIFT;
            quad(up(a.at(strip.left()),h),up(a.at(strip.right()),h),
                    up(b.at(strip.right()),h),up(b.at(strip.left()),h),RoadForm.Layer.PAINT,strip.color(),"");
        }
    }
    private void tactile(Point3 a,Point3 b,double h,double next){
        var v=b.sub(a);double len=Math.hypot(v.x(),v.z());if(len<1e-6)return;
        var n=v.left().mul(.3/len);
        quad(up(a.add(n),h+.003),up(b.add(n),next+.003),up(b.sub(n),next+.003),up(a.sub(n),h+.003),RoadForm.Layer.WALL,TACTILE,"");
    }

    void bypass(TurnGeometry t,TurnCrosswalks crossings,SlipTurns.Ground ground){
        var rows=t.ribbon.stations(); var walks=t.entry.verge().stream().filter(b->b.kind()==CrossSection.Kind.WALK).toList();
        var dest=t.exit.verge().stream().filter(b->b.kind()==CrossSection.Kind.WALK).toList();
        boolean raised=!walks.isEmpty()||!dest.isEmpty()||t.entry.width(CrossSection.Kind.CYCLE)+t.exit.width(CrossSection.Kind.CYCLE)>0;
        var islandMaterial=!walks.isEmpty()?walks.get(0).material():!dest.isEmpty()?dest.get(0).material():"minecraft:stone_bricks";
        for(int i=1;i<rows.size();i++){
            var a=rows.get(i-1);var b=rows.get(i);
            var p=t.inner(a);var q=t.inner(b);var u=t.outer(a);var v=t.outer(b);
            quad(p,u,v,q,RoadForm.Layer.DECK,ASPHALT,"");
            boolean opening=raised&&Math.abs((a.length()+b.length())*.5-t.ribbon.length()*.5)<TurnCrosswalks.HALF;
            if(!opening){
                var inkA=outerInk(t,a);var inkB=outerInk(t,b);
                quad(inkA[0],inkB[0],inkB[1],inkA[1],RoadForm.Layer.PAINT,WHITE,"");
                if(i>t.bendStart||(i/3)%2==0){
                    double half=i>t.bendStart?.09:.07;
                    // Keep the entire stripe inside the asphalt around a raised refuge.
                    // Both adjoining triangles use the same ribbon station for each edge.
                    double shift=raised&&i>t.bendStart?t.outside*(half+.07):0;
                    quad(TurnGeometry.offset(a,p,shift-half,0),TurnGeometry.offset(b,q,shift-half,0),
                            TurnGeometry.offset(b,q,shift+half,0),TurnGeometry.offset(a,p,shift+half,0),RoadForm.Layer.PAINT,WHITE,"");
                }
            }
            if(i<=t.bendStart)continue;
            if(!raised){
                tri(p,q,t.corner,RoadForm.Layer.DECK,ASPHALT,"",0);
                hatch(t.corner,p,q);
            }
        }
        if(raised)crossings.island(this,islandMaterial);
        else for(var p:List.of(t.inner(rows.get(t.bendStart)),t.inner(rows.get(rows.size()-1))))paint(p,t.corner,.18,WHITE);
        // Each outer band follows the same turn rows. Match bands by kind and ordinal,
        // so a missing cycleway can taper without moving or duplicating the adjacent sidewalk.
        var order=new ArrayList<CrossSection.Kind>();
        for(var b:t.entry.verge())order.add(b.kind());
        var seen=new EnumMap<CrossSection.Kind,Integer>(CrossSection.Kind.class);
        for(int i=0;i<t.exit.verge().size();i++){
            var k=t.exit.verge().get(i).kind();int n=seen.merge(k,1,Integer::sum);
            if(Collections.frequency(order,k)<n)order.add(Math.min(i,order.size()),k);
        }
        var offsets=new double[rows.size()];seen.clear();
        int lastCycle=order.lastIndexOf(CrossSection.Kind.CYCLE);
        for(int index=0;index<order.size();index++){
            var kind=order.get(index);
            int ordinal=seen.merge(kind,1,Integer::sum)-1;
            var source=t.entry.verge().stream().filter(b->b.kind()==kind).skip(ordinal).findFirst().orElse(null);
            var target=t.exit.verge().stream().filter(b->b.kind()==kind).skip(ordinal).findFirst().orElse(null);
            var centers=new ArrayList<RoadRibbon.Station>();var widths=new double[rows.size()];var heights=new double[rows.size()];
            for(int k=0;k<rows.size();k++){
                var row=rows.get(k);double f=TurnGeometry.smooth(row.length()/t.ribbon.length());
                widths[k]=(source==null?0:source.width())*(1-f)+(target==null?0:target.width())*f;
                heights[k]=(source==null?0:source.height())*(1-f)+(target==null?0:target.height())*f;
                if(raised&&!fixture(kind))heights[k]*=TurnCrosswalks.sidewalkScale(row.length(),t.ribbon.length());
            }
            for(int k=1;k<rows.size();k++){
                var a=rows.get(k-1);var b=rows.get(k);int sign=t.outside;
                var spec=(a.length()+b.length())/2<t.ribbon.length()/2?source:target;
                if(spec==null)spec=source==null?target:source;
                var p=TurnGeometry.offset(a,t.outer(a),sign*offsets[k-1],0);
                var q=TurnGeometry.offset(b,t.outer(b),sign*offsets[k],0);
                var u=TurnGeometry.offset(a,p,sign*widths[k-1],0);var v=TurnGeometry.offset(b,q,sign*widths[k],0);
                boolean fixture=fixture(kind);
                boolean crossing=raised&&Math.abs((a.length()+b.length())/2-t.ribbon.length()*.5)<TurnCrosswalks.HALF;
                band(spec,p,u,v,q,fixture?0:heights[k-1],fixture?0:heights[k],crossing&&fixture?"splineroads:road/asphalt":spec.material(),0,0);
                if(crossing&&index<=lastCycle&&kind!=CrossSection.Kind.WALK){
                    double h1=fixture?0:heights[k-1],h2=fixture?0:heights[k];
                    crossings.vergeStripes(this,up(p,h1),up(u,h1),up(q,h2),up(v,h2),
                            offsets[k-1],widths[k-1],offsets[k],widths[k],index==lastCycle);
                }
                if(kind==CrossSection.Kind.WALK||kind==CrossSection.Kind.CURB){
                    double y=ground.top(u.x(),u.z(),u.y()),next=ground.top(v.x(),v.z(),v.y());
                    // Carry the exposed outer curb down to the terrain near the deck.
                    if(Double.isFinite(y)&&Double.isFinite(next)&&(y<u.y()-.01||next<v.y()-.01))
                        quad(up(u,y-u.y()),up(v,next-v.y()),v,u,RoadForm.Layer.WALL,0xb9b8b2,"");
                    if(spec.tactile())tactile(TurnGeometry.offset(a,u,-sign*Math.min(.8,widths[k-1]/2),0),
                        TurnGeometry.offset(b,v,-sign*Math.min(.8,widths[k]/2),0),heights[k-1],heights[k]);
                }
                if(fixture){
                    if(crossing){
                        divider(spec,centers,true,false);centers.clear();continue;
                    }
                    if(centers.isEmpty())centers.add(frame(a,p.mix(u,.5),widths[k-1]/spec.width()));
                    centers.add(frame(b,q.mix(v,.5),widths[k]/spec.width()));
                }
            }
            if(fixture(kind))divider(target!=null?target:source,centers,false,true);
            for(int k=0;k<rows.size();k++)offsets[k]+=widths[k];
        }
        if(raised)crossings.zebra(this,lastCycle>=0);
        turnArrow(t);
        var bar=t.ribbon.station(t.ribbon.length()*.80);
        for(double x=-2;x<2;x+=1){
            var tip=t.ribbon.station(bar.length()+.75).at(x+.40);
            tri(bar.at(x),bar.at(x+.8),tip,RoadForm.Layer.PAINT,WHITE,"",0);
        }
    }
    private void turnArrow(TurnGeometry turn){
        double at=.665*turn.ribbon.length();
        // The stem follows the lane, then bends toward the driver's nearside.
        // Place it between the crossing and the row of yield triangles.
        double side=turn.outside;
        var rows=turn.ribbon;
        var stem=rows.station(at-2.8).at(-side*.55);
        for(double d=at-2.3;d<=at+.00001;d+=.5){
            var next=rows.station(d).at(-side*.55);paint(stem,next,.22,WHITE);stem=next;
        }
        var corner=rows.station(at).at(-side*.55);
        paint(stem,corner,.22,WHITE);
        for(int i=1;i<=8;i++){
            double angle=i*Math.PI/16;
            var next=rows.station(at+Math.sin(angle)).at(side*(.45-Math.cos(angle)));
            paint(corner,next,.22,WHITE);corner=next;
        }
        tri(rows.station(at+.45).at(side*.40),rows.station(at+1.55).at(side*.40),
                rows.station(at+1).at(side*1.35),RoadForm.Layer.PAINT,WHITE,"",0);
    }
    private static Point3[] outerInk(TurnGeometry t,RoadRibbon.Station row){
        boolean start=row.length()<t.ribbon.length()/2;
        double distance=start?row.length():t.ribbon.length()-row.length();
        double blend=TurnGeometry.smooth(Math.min(1,distance/8));
        double stripe=(start?t.entry:t.exit).edgeStripe();
        double half=.07*(Double.isFinite(stripe)?1:blend);
        double offset=Double.isFinite(stripe)?stripe*(1-blend)-.14*blend:-.14*blend;
        return new Point3[]{TurnGeometry.offset(row,t.outer(row),t.outside*(offset-half),0),
            TurnGeometry.offset(row,t.outer(row),t.outside*(offset+half),0)};
    }
    private void hatch(Point3 a,Point3 b,Point3 c){
        SlipRefuges.hatch(List.of(a,b,c),polygon->{
            for(int i=2;i<polygon.size();i++)tri(polygon.get(0),polygon.get(i-1),polygon.get(i),RoadForm.Layer.PAINT,WHITE,"",0);
        });
    }
}
