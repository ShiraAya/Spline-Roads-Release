package com.sora.splineroads.graph;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Intersect projected deck triangles, then test heights only within their common polygon. */
public final class RoadEnvelope {
    public static final double THICKNESS=.35;
    /** Raised walks share the road's underside; their outer walls must meet this same plane. */
    public static double bandBottom(CrossSection.Band band){return bandBottom(band.kind(),band.height());}
    /** Offset from the band's shifted frame. A lowered crossing must not lower the foundation twice. */
    public static double bandBottom(CrossSection.Band band,RoadRibbon.Station original,RoadRibbon.Station shifted){
        double displacement=shifted.center().y()-original.center().y();
        return bandBottom(band.kind(),band.height()+displacement)-displacement;
    }
    public static double bandBottom(CrossSection.Kind kind,double height){
        return (kind==CrossSection.Kind.WALK||kind==CrossSection.Kind.CURB?Math.min(0,height):height)-THICKNESS;
    }
    public record Violation(Point3 at, double available, double required) {
        public String message() {
            String gap=Math.abs(available)<.1&&available!=0
                    ?String.format(Locale.ROOT,"%.3f",Math.abs(available)<.0005?0:available)
                    :String.format(Locale.ROOT,"%.2f",available==0?0:available);
            return String.format(Locale.ROOT, "在 (%.2f, %.2f, %.2f) %s：可用 %s m，需要 %.2f m",
                at.x(), at.y(), at.z(), available <= 0 ? "路面重叠" : "净空不足", gap, required);
        }
    }
    public static final class Conflict extends IllegalArgumentException {
        public final Point3 at;
        public Conflict(Violation issue){this(issue,"");}
        public Conflict(Violation issue,String context){this(issue.at(),context+issue.message());}
        public Conflict(Point3 position,String message){super(message);at=position;}
    }
    public enum Contact { ORDINARY, SIDEWALK, SIGNAL_POST, RETAINING_WALL }
    public record Deck(Point3 a, Point3 b, Point3 c, double clearance, int strip,double thickness,boolean plantingSeat,boolean pier,Contact contact) {
        public Deck(Point3 a,Point3 b,Point3 c,double clearance,int strip,double thickness,boolean plantingSeat,boolean pier){
            this(a,b,c,clearance,strip,thickness,plantingSeat,pier,Contact.ORDINARY);
        }
        public Deck withContact(Contact type){return new Deck(a,b,c,clearance,strip,thickness,plantingSeat,pier,type);}
        public Deck(Point3 a,Point3 b,Point3 c,double clearance,int strip,double thickness){this(a,b,c,clearance,strip,thickness,false,false);}
        public Deck asPier(){return new Deck(a,b,c,clearance,strip,thickness,false,true);}
        public Deck(Point3 a,Point3 b,Point3 c,double clearance,int strip){this(a,b,c,clearance,strip,THICKNESS);}
        double area() { return side(a,b,c); }
        double yAt(Point3 p) {
            double area = area();
            return (side(b,c,p)*a.y() + side(c,a,p)*b.y() + side(a,b,p)*c.y()) / area;
        }
        /** Which side of this supporting plane the placement view occupies. */
        public boolean above(Point3 eye){return Math.abs(area())>1e-12&&eye.y()>yAt(eye)+1e-6;}
        /** Distance along a normalized picking ray; the interpolated surface includes the band's own height. */
        public double ray(Point3 origin,Point3 direction){
            double ux=b.x()-a.x(),uy=b.y()-a.y(),uz=b.z()-a.z(),vx=c.x()-a.x(),vy=c.y()-a.y(),vz=c.z()-a.z();
            double nx=uy*vz-uz*vy,ny=uz*vx-ux*vz,nz=ux*vy-uy*vx;
            double denom=nx*direction.x()+ny*direction.y()+nz*direction.z();
            if(Math.abs(denom)<1e-10)return Double.POSITIVE_INFINITY;
            double d=((a.x()-origin.x())*nx+(a.y()-origin.y())*ny+(a.z()-origin.z())*nz)/denom;
            if(d<0)return Double.POSITIVE_INFINITY;
            var p=new Point3(origin.x()+direction.x()*d,origin.y()+direction.y()*d,origin.z()+direction.z()*d);
            return containsXZ(p)?d:Double.POSITIVE_INFINITY;
        }
        boolean containsXZ(Point3 p){
            double sign=Math.signum(area());
            return sign!=0&&sign*side(a,b,p)>=-1e-8&&sign*side(b,c,p)>=-1e-8&&sign*side(c,a,p)>=-1e-8;
        }
        /** True only when this horizontal face covers the entire unit column in XZ. */
        public boolean flatOverColumn(int x,int z){
            if(a.y()!=b.y()||a.y()!=c.y())return false;
            double det=area();
            if(Math.abs(det)<1e-12)return false;
            double sign=Math.signum(det);
            return insideEdge(a,b,sign,x,z)&&insideEdge(b,c,sign,x,z)&&insideEdge(c,a,sign,x,z);
        }
        private static boolean insideEdge(Point3 a,Point3 b,double sign,int x,int z){
            double dx=(b.x()-a.x())*sign,dz=(b.z()-a.z())*sign;
            // The corner farthest outside this edge bounds all four signed distances.
            return dx*(z+(dx<0?1:0)-a.z())-dz*(x+(dz>0?1:0)-a.x())>=0;
        }
        private static boolean outsideEdge(Point3 a,Point3 b,double sign,double x0,double z0,double x1,double z1){
            double dx=(b.x()-a.x())*sign,dz=(b.z()-a.z())*sign;
            double x=dz>0?x0:x1,z=dx<0?z0:z1;
            return dx*(z-a.z())-dz*(x-a.x())< -1e-9;
        }
        /** Conservative rejection shared by column selection and exact clipping. */
        public boolean mayCover(double minX,double minZ,double maxX,double maxZ){
            if(maxX<=Math.min(a.x(),Math.min(b.x(),c.x())) || minX>=Math.max(a.x(),Math.max(b.x(),c.x()))
                    || maxZ<=Math.min(a.z(),Math.min(b.z(),c.z())) || minZ>=Math.max(a.z(),Math.max(b.z(),c.z())))return false;
            double determinant=area();
            if(Math.abs(determinant)<1e-12)return false;
            double winding=Math.signum(determinant);
            return !outsideEdge(a,b,winding,minX,minZ,maxX,maxZ) && !outsideEdge(b,c,winding,minX,minZ,maxX,maxZ)
                    && !outsideEdge(c,a,winding,minX,minZ,maxX,maxZ);
        }
        public double[] heights(double minX,double minZ,double maxX,double maxZ) {
            if(!mayCover(minX,minZ,maxX,maxZ))return null;
            var sw=new Point3(minX,0,minZ);var se=new Point3(maxX,0,minZ);
            var ne=new Point3(maxX,0,maxZ);var nw=new Point3(minX,0,maxZ);
            List<Point3> p=clip(List.of(a,b,c),sw,se,1);
            p=clip(p,se,ne,1);p=clip(p,ne,nw,1);p=clip(p,nw,sw,1);
            if (!hasArea(p)) return null;
            double min=Double.POSITIVE_INFINITY,max=Double.NEGATIVE_INFINITY;
            for(var v:p){min=Math.min(min,v.y());max=Math.max(max,v.y());}
            return new double[]{min,max};
        }
    }

    public static List<Deck> decks(RoadRibbon road, double width, double clearance) {
        return strip(road,-width/2,width/2,0,clearance);
    }
    private record BandSpan(double low,double high,double height,boolean seat,boolean walk,boolean slow){}
    private static boolean refuge(CrossSection.Kind kind){return kind==CrossSection.Kind.PLANTING||kind==CrossSection.Kind.MEDIAN||kind==CrossSection.Kind.BARRIER;}
    public static List<Deck> decks(RoadRibbon road,CrossSection section,double clearance){
        double left=-section.width()/2;var spans=new ArrayList<BandSpan>();var bands=section.bands();
        for(int i=0;i<bands.size();i++){
            var band=bands.get(i);double right=left+band.width();boolean slow=SlowCrossings.slow(band);
            boolean central=refuge(band.kind())&&bands.subList(0,i).stream().anyMatch(RoadEnvelope::motor)
                &&bands.subList(i+1,bands.size()).stream().anyMatch(RoadEnvelope::motor);
            // A real outer planting strip is also a refuge; an adjacent cycle
            // track or footway is a separate, fully protected passage.
            boolean refugeSeat=central||band.kind()==CrossSection.Kind.PLANTING;
            // Keep a vehicle/curb margin. A wide guardrail band still contains a
            // real centre rail: only its two clear side pockets may carry a shaft.
            double margin=band.kind()==CrossSection.Kind.PLANTING?.25:.10;
            var cuts=new java.util.TreeSet<Double>();cuts.add(left);cuts.add(right);
            if(refugeSeat&&band.width()>=1.5+2*margin){
                cuts.add(left+margin);cuts.add(right-margin);
                if(band.kind()==CrossSection.Kind.BARRIER){double center=(left+right)/2;cuts.add(Math.max(left+margin,center-.41));cuts.add(Math.min(right-margin,center+.41));}
            }else refugeSeat=false;
            var values=new ArrayList<>(cuts);
            for(int j=1;j<values.size();j++){
                double lo=values.get(j-1),hi=values.get(j),mid=(lo+hi)/2;
                boolean seat=refugeSeat&&lo>=left+margin-1e-9&&hi<=right-margin+1e-9&&hi-lo>=1.5-1e-9
                    &&(band.kind()!=CrossSection.Kind.BARRIER||Math.abs(mid-(left+right)/2)>.41);
                var span=new BandSpan(lo,hi,band.height(),seat,band.raisedPaving(),slow);
                if(!spans.isEmpty()){
                    var prior=spans.get(spans.size()-1);
                    if(prior.high()==lo&&prior.height()==span.height()&&prior.seat()==seat&&prior.walk()==span.walk()&&!prior.slow()&&!slow){
                        spans.set(spans.size()-1,new BandSpan(prior.low(),hi,span.height(),seat,span.walk(),false));continue;
                    }
                }
                spans.add(span);
            }
            left=right;
        }
        var result=new ArrayList<Deck>();
        for(var span:spans)addBand(result,road,span.low(),span.high(),span.height(),clearance,span.seat(),span.walk());
        return List.copyOf(result);
    }
    private static boolean motor(CrossSection.Band band){return band.kind()==CrossSection.Kind.MOTOR||band.kind()==CrossSection.Kind.BUS;}
    private static void addBand(List<Deck> result,RoadRibbon road,double start,double end,double height,double clearance,boolean seat,boolean walk){
        for(var face:strip(road,start,end,height,clearance)){
            boolean planted=seat&&!road.dividerOpening((road.stations().get(face.strip-1).length()+road.stations().get(face.strip).length())/2,(start+end)/2,0);
            result.add(planted?new Deck(face.a,face.b,face.c,face.clearance,face.strip,face.thickness,true,false):walk?face.withContact(Contact.SIDEWALK):face);
        }
    }
    private static Point3 raised(Point3 p,double height){return new Point3(p.x(),p.y()+height,p.z());}
    /** Cover both the old upright curb and every height of the lowered landing in a block edit. */
    public static double landingBounds(Set<Deck> bounds,RoadRibbon path,CrossSection profile,double meter,int side){
        double from=Math.max(0,meter-1.5),to=Math.min(path.length(),meter+1.5);
        if(to<=from)return 0;
        double left=-profile.width()/2;
        for(var band:profile.bands()){
            double right=left+band.width();
            if(band.raisedPaving()&&band.height()>0&&(left+right)*side>0){
                for(var face:strip(path.trim(from,to),left,right,band.height(),0))
                    bounds.add(new Deck(face.a(),face.b(),face.c(),0,0,THICKNESS+band.height()));
                return band.height();
            }
            left=right;
        }
        return 0;
    }
    static List<Deck> strip(RoadRibbon road,double low,double high,double height,double clearance){
        var result = new ArrayList<Deck>();
        var stations = road.stations();
        for (int i = 1; i < stations.size(); i++) {
            double mid=(low+high)/2;
            var rawA=stations.get(i-1);var rawB=stations.get(i);
            var a=road.band(rawA,mid);var b=road.band(rawB,mid);
            double head=(CycleUnderpass.offset(road.cycleSpans(),rawA.length(),mid)!=0||CycleUnderpass.offset(road.cycleSpans(),rawB.length(),mid)!=0)?Math.min(clearance,CycleUnderpass.HEADROOM):clearance;
            var left = raised(a.at(low),height); var right = raised(a.at(high),height);
            var nextLeft = raised(b.at(low),height); var nextRight = raised(b.at(high),height);
            result.add(new Deck(left, right, nextRight, head, i));
            result.add(new Deck(left, nextRight, nextLeft, head, i));
        }
        return List.copyOf(result);
    }

    private static double side(Point3 a, Point3 b, Point3 p) {
        return (b.x()-a.x())*(p.z()-a.z()) - (b.z()-a.z())*(p.x()-a.x());
    }
    private static List<Point3> clip(List<Point3> input, Point3 a, Point3 b, double sign) {
        if (input.isEmpty()) return input;
        var output = new ArrayList<Point3>();
        Point3 last = input.get(input.size()-1);
        double prev = sign * side(a,b,last);
        for (Point3 cur : input) {
            double dist = sign * side(a,b,cur);
            if ((dist < 0) != (prev < 0)) output.add(last.mix(cur, prev/(prev-dist)));
            if (dist >= 0) output.add(cur);
            prev = dist; last = cur;
        }
        return output;
    }

    public static List<Point3> overlap(Deck a,Deck b){
        return disjointXZ(a,b)?List.of():clippedOverlap(a,b);
    }
    private static boolean disjointXZ(Deck a,Deck b){
        return disjoint(a.a.x(),a.b.x(),a.c.x(),b.a.x(),b.b.x(),b.c.x())||
               disjoint(a.a.z(),a.b.z(),a.c.z(),b.a.z(),b.b.z(),b.c.z());
    }
    private static List<Point3> clippedOverlap(Deck a,Deck b){
        double sign=Math.signum(b.area());
        return clip(clip(clip(List.of(a.a,a.b,a.c),b.a,b.b,sign),b.b,b.c,sign),b.c,b.a,sign);
    }
    public static boolean hasArea(List<Point3> polygon){
        if(polygon.size()<3)return false;
        var a=polygon.get(0);
        for(int i=2;i<polygon.size();i++){
            var b=polygon.get(i-1);var c=polygon.get(i);
            double span=Math.abs(b.x()-a.x())+Math.abs(b.z()-a.z())+Math.abs(c.x()-a.x())+Math.abs(c.z()-a.z());
            // Clipping shared edges in world coordinates rounds positions by several ULPs.
            double scale=Math.max(Math.abs(a.x()),Math.abs(a.z()))+span;
            if(Math.abs(side(a,b,c))>Math.max(1e-10,16*Math.ulp(scale)*span))return true;
        }
        return false;
    }
    /** True where real projected pavement overlaps at two traversable levels inside this local interchange. */
    public static boolean separatedInside(Deck a,Deck b,double minX,double minZ,double maxX,double maxZ){
        if(Math.abs(a.area())<1e-12||Math.abs(b.area())<1e-12)return false;
        var shared=overlap(a,b);if(!hasArea(shared))return false;
        var p=new Point3(minX,0,minZ);var q=new Point3(maxX,0,minZ);var r=new Point3(maxX,0,maxZ);var s=new Point3(minX,0,maxZ);
        shared=clip(clip(clip(clip(shared,p,q,1),q,r,1),r,s,1),s,p,1);
        if(!hasArea(shared))return false;
        boolean above=true,below=true;
        for(var at:shared){double dy=a.yAt(at)-b.yAt(at);above&=dy+1e-6>=b.clearance()+a.thickness();below&=-dy+1e-6>=a.clearance()+b.thickness();}
        return above||below;
    }
    public static boolean coplanarOverlap(Deck a,Deck b){return overlapsAtHeight(a,b,1e-5);}
    public static boolean overlapsAtHeight(Deck a,Deck b,double tolerance){
        if(Math.abs(a.area())<1e-12||Math.abs(b.area())<1e-12)return false;
        var shared=overlap(a,b);
        return hasArea(shared)&&shared.stream().allMatch(p->Math.abs(a.yAt(p)-b.yAt(p))<=tolerance);
    }
    /** Partition a triangle by a convex clipping triangle, emitting each outside polygon exactly once. */
    public static List<Deck> subtract(Deck face,Deck cut){
        if(!coplanarOverlap(face,cut))return List.of(face);
        var outside=new ArrayList<Deck>();
        List<Point3> remaining=List.of(face.a,face.b,face.c);
        var vertices=List.of(cut.a,cut.b,cut.c);
        double sign=Math.signum(cut.area());
        for(int i=0;i<3&&remaining.size()>=3;i++){
            var start=vertices.get(i);var end=vertices.get((i+1)%3);
            var piece=clip(remaining,start,end,-sign);
            for(int j=2;j<piece.size();j++){
                var triangle=new Deck(piece.get(0),piece.get(j-1),piece.get(j),face.clearance,face.strip,face.thickness,face.plantingSeat,face.pier,face.contact);
                if(Math.abs(triangle.area())>1e-10)outside.add(triangle);
            }
            remaining=clip(remaining,start,end,sign);
        }
        return outside;
    }
    /** Keep convex cells intact between several ownership cuts. Triangulating
     * after every cut creates artificial diagonals that later cuts split again;
     * almost parallel collector boundaries can turn one shoulder into thousands
     * of numerical slivers. These cells stay on the original source plane and
     * use exactly the same overlap, height and final triangle-area predicates. */
    static List<List<Point3>> subtractPolygon(Deck source,List<Point3> polygon,Deck cut){
        if(Math.abs(source.area())<1e-12||Math.abs(cut.area())<1e-12)return List.of(polygon);
        double minX=Double.POSITIVE_INFINITY,minZ=minX,maxX=Double.NEGATIVE_INFINITY,maxZ=maxX;
        for(var p:polygon){minX=Math.min(minX,p.x());minZ=Math.min(minZ,p.z());maxX=Math.max(maxX,p.x());maxZ=Math.max(maxZ,p.z());}
        if(maxX<=Math.min(cut.a.x(),Math.min(cut.b.x(),cut.c.x()))||minX>=Math.max(cut.a.x(),Math.max(cut.b.x(),cut.c.x()))
                ||maxZ<=Math.min(cut.a.z(),Math.min(cut.b.z(),cut.c.z()))||minZ>=Math.max(cut.a.z(),Math.max(cut.b.z(),cut.c.z())))return List.of(polygon);
        double sign=Math.signum(cut.area());var vertices=List.of(cut.a,cut.b,cut.c);
        var shared=polygon;
        for(int i=0;i<3&&!shared.isEmpty();i++)shared=clip(shared,vertices.get(i),vertices.get((i+1)%3),sign);
        if(!hasArea(shared)||shared.stream().anyMatch(p->Math.abs(source.yAt(p)-cut.yAt(p))>1e-5))return List.of(polygon);
        var outside=new ArrayList<List<Point3>>();var remaining=polygon;
        for(int i=0;i<3&&remaining.size()>=3;i++){
            var a=vertices.get(i);var b=vertices.get((i+1)%3);var piece=clip(remaining,a,b,-sign);
            // Same 1e-10 determinant threshold as subtract's triangle output,
            // without adding a larger threshold for long, thin valid pavement.
            boolean area=false;
            for(int j=2;j<piece.size();j++)if(Math.abs(side(piece.get(0),piece.get(j-1),piece.get(j)))>1e-10){area=true;break;}
            if(area)outside.add(piece);
            remaining=clip(remaining,a,b,sign);
        }
        return outside;
    }
    /** The part of a segment inside a coplanar deck, in the segment's own parameter space. */
    public static double[] coveredLine(Point3 a,Point3 b,Deck mask){
        var range=projectedLine(a,b,mask);
        if(range==null)return null;
        var p=a.mix(b,range[0]);var q=a.mix(b,range[1]);
        return Math.abs(p.y()-mask.yAt(p))<=1e-5&&Math.abs(q.y()-mask.yAt(q))<=1e-5?range:null;
    }
    /** Positive-length intersection in plan view, including a line along the edge of the triangle. */
    static double[] projectedLine(Point3 a,Point3 b,Deck mask){
        double lo=0,hi=1,sign=Math.signum(mask.area());if(sign==0)return null;
        var vertices=List.of(mask.a,mask.b,mask.c);
        for(int i=0;i<3;i++){
            var p=vertices.get(i);var q=vertices.get((i+1)%3);
            double x=sign*lineSide(p,q,a),y=sign*lineSide(p,q,b);
            if(x<0&&y<0)return null;
            if(x<0)lo=Math.max(lo,x/(x-y));
            if(y<0)hi=Math.min(hi,x/(x-y));
        }
        return hi>lo+1e-9?new double[]{lo,hi}:null;
    }
    /** Independently interpolated points on a rotated opening edge can be a few
     * coordinate ULPs outside its mask. They still belong to that edge. Use a
     * rounding-error bound, not a geometric inset: real narrow gaps stay open. */
    private static double lineSide(Point3 a,Point3 b,Point3 p){
        double dx=b.x()-a.x(),dz=b.z()-a.z(),px=p.x()-a.x(),pz=p.z()-a.z();
        double one=dx*pz,two=dz*px,value=one-two;
        double coordinate=Math.max(Math.max(Math.abs(a.x()),Math.abs(a.z())),
                Math.max(Math.max(Math.abs(b.x()),Math.abs(b.z())),Math.max(Math.abs(p.x()),Math.abs(p.z()))));
        double error=4*(Math.ulp(coordinate)*(Math.abs(dx)+Math.abs(dz)+Math.abs(px)+Math.abs(pz))
                +Math.ulp(Math.abs(one)+Math.abs(two)));
        return Math.abs(value)<=error?0:value;
    }
    public static Violation check(Deck one, Deck two) {
        if(one.pier&&two.plantingSeat||two.pier&&one.plantingSeat)return null;
        if(disjointXZ(one,two))return null;
        double lowOne=Math.min(one.a.y(),Math.min(one.b.y(),one.c.y()));
        double highOne=Math.max(one.a.y(),Math.max(one.b.y(),one.c.y()));
        double lowTwo=Math.min(two.a.y(),Math.min(two.b.y(),two.c.y()));
        double highTwo=Math.max(two.a.y(),Math.max(two.b.y(),two.c.y()));
        // Only a wholly separated upper underside may clear the lower face's
        // headroom. Intersecting height ranges still use the exact polygon test.
        if(lowOne>highTwo&&clearsHeight(one,two,lowOne-highTwo)
                ||lowTwo>highOne&&clearsHeight(two,one,lowTwo-highOne))return null;
        return checkOverlap(one,two,clippedOverlap(one,two));
    }
    private static boolean clearsHeight(Deck upper,Deck lower,double gap){
        if(!(gap-upper.thickness>lower.clearance+1e-7))return false;
        // Clipping a very large peer into a small face inherits the large
        // source coordinates' rounding, even if the final polygon is near zero.
        double positionUlp=Math.ulp(Math.max(coordinateScale(upper),coordinateScale(lower)));
        double padding=heightPadding(upper,positionUlp)+heightPadding(lower,positionUlp);
        return gap>padding&&gap-upper.thickness>lower.clearance+padding;
    }
    private static double coordinateScale(Deck face){
        return Math.max(Math.max(Math.abs(face.a.x()),Math.abs(face.a.z())),
                Math.max(Math.max(Math.abs(face.b.x()),Math.abs(face.b.z())),Math.max(Math.abs(face.c.x()),Math.abs(face.c.z()))));
    }
    private static double heightPadding(Deck face,double positionUlp){
        double span=Math.abs(face.b.x()-face.a.x())+Math.abs(face.b.z()-face.a.z())
                +Math.abs(face.c.x()-face.a.x())+Math.abs(face.c.z()-face.a.z());
        double area=Math.abs(face.area()),positionError=positionUlp*span;
        // Clipped world coordinates and barycentric yAt can exceed the vertex
        // range by a few ulps. Ill-conditioned thin faces keep the old path.
        if(area<1e-12||area<=64*positionError)return Double.POSITIVE_INFINITY;
        double height=Math.max(Math.abs(face.a.y()),Math.max(Math.abs(face.b.y()),Math.abs(face.c.y())));
        double numeric=Math.max(height,Math.max(Math.abs(face.thickness),Math.abs(face.clearance)));
        return 1e-7+64*Math.ulp(numeric)+64*height*(positionError+Math.ulp(span*span))/area;
    }

    /** Reuse the clipped polygon when validation also needs it to classify this contact. */
    public static Violation checkOverlap(Deck one,Deck two,List<Point3> poly){
        if(one.pier&&two.plantingSeat||two.pier&&one.plantingSeat||!hasArea(poly)
                ||Math.abs(one.area())<1e-12||Math.abs(two.area())<1e-12)return null;
        Point3 low = poly.get(0), high = low;
        double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY;
        for (Point3 p : poly) {
            double gap = one.yAt(p) - two.yAt(p);
            if (gap < min) { min = gap; low = p; }
            if (gap > max) { max = gap; high = p; }
        }
        // A curb-mounted column occupies its supporting sidewalk, while crossing decks above or below still need clearance.
        if(one.contact==Contact.SIGNAL_POST&&two.contact==Contact.SIDEWALK&&Math.max(Math.abs(min-one.thickness),Math.abs(max-one.thickness))<=.16
                ||two.contact==Contact.SIGNAL_POST&&one.contact==Contact.SIDEWALK&&Math.max(Math.abs(min+two.thickness),Math.abs(max+two.thickness))<=.16)return null;
        if (min <= 0 && max >= 0) {
            Point3 p = min == max ? low : low.mix(high, -min/(max-min));
            return new Violation(new Point3(p.x(), one.yAt(p), p.z()), 0, one.clearance);
        }
        double gap = (min > 0 ? min-one.thickness : -max-two.thickness);
        double required = min > 0 ? two.clearance : one.clearance;
        Point3 p = min > 0 ? low : high;
        return gap + 1e-8 >= required ? null : new Violation(new Point3(p.x(), Math.min(one.yAt(p),two.yAt(p)),p.z()),gap,required);
    }
    public static boolean aboveSurface(Deck solid,Deck surface){
        return overlap(solid,surface).stream().anyMatch(p->solid.yAt(p)>surface.yAt(p)+1e-7);
    }
    private static boolean disjoint(double a,double b,double c,double d,double e,double f){
        return Math.max(a,Math.max(b,c))<=Math.min(d,Math.min(e,f))||Math.max(d,Math.max(e,f))<=Math.min(a,Math.min(b,c));
    }
    private RoadEnvelope() {}
}
