package com.sora.splineroads.graph;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** Clip the ribbon triangles to actual block columns, including negative coordinates. */
public final class Footprint {
    public record Cell(int x, int z) {}
    public static final class BudgetExceeded extends IllegalArgumentException {public BudgetExceeded(){super("预览范围超出资源预算");}}
    public record Triangle(Point3 a, Point3 b, Point3 c) {
        boolean overlapsCell(int x, int z) {
            return crosses(a, b, x, z) && crosses(b, c, x, z) && crosses(c, a, x, z);
        }
        private boolean crosses(Point3 p, Point3 q, int x, int z) {
            double nx = p.z() - q.z(), nz = q.x() - p.x();
            double reach = (Math.abs(nx) + Math.abs(nz)) * .5;
            double center = nx * (x + .5 - p.x()) + nz * (z + .5 - p.z());
            double va = nx * (a.x() - p.x()) + nz * (a.z() - p.z());
            double vb = nx * (b.x() - p.x()) + nz * (b.z() - p.z());
            double vc = nx * (c.x() - p.x()) + nz * (c.z() - p.z());
            return center + reach > Math.min(va, Math.min(vb, vc))
                    && center - reach < Math.max(va, Math.max(vb, vc));
        }
    }

    /** Exact single-column membership, matching the bounded enumerator without scanning other columns. */
    public static boolean coversCell(Triangle tri,int x,int z) {
        var a=tri.a();var b=tri.b();var c=tri.c();
        if(sameXZ(a,b)||sameXZ(b,c)||sameXZ(c,a))return false;
        if(x+1.0<=Math.min(a.x(),Math.min(b.x(),c.x()))||x>=Math.max(a.x(),Math.max(b.x(),c.x()))
                ||z+1.0<=Math.min(a.z(),Math.min(b.z(),c.z()))||z>=Math.max(a.z(),Math.max(b.z(),c.z())))return false;
        return tri.overlapsCell(x,z);
    }

    /** Validate the same per-triangle budget before storing a spatial lookup. */
    public static void validateBudget(Triangle tri,int budget) {
        var a=tri.a();var b=tri.b();var c=tri.c();
        long width=(long)(int)Math.ceil(Math.max(a.x(),Math.max(b.x(),c.x())))-(int)Math.floor(Math.min(a.x(),Math.min(b.x(),c.x())));
        long height=(long)(int)Math.ceil(Math.max(a.z(),Math.max(b.z(),c.z())))-(int)Math.floor(Math.min(a.z(),Math.min(b.z(),c.z())));
        if(width==0||height==0||sameXZ(a,b)||sameXZ(b,c)||sameXZ(c,a))return;
        if(width>budget||height>budget)throw new BudgetExceeded();
        // A tight box proves the bound for the common tiny fixture face. Broad
        // diagonals retain the exact enumerator's limit and exception behavior.
        if(width*height>budget)forEachCell(tri,budget,cell->{});
    }

    public static Set<Cell> cells(RoadRibbon ribbon, double width, int budget) {
        Set<Cell> cells = new HashSet<>();
        visit(ribbon, width, cells, budget);
        return Collections.unmodifiableSet(cells);
    }

    /** Append the road columns to the same set used for the rest of its geometry. */
    public static void visit(RoadRibbon ribbon, double width, Set<Cell> cells, int budget) {
        if (!(width > 0) || !Double.isFinite(width)) throw new IllegalArgumentException("无效的道路宽度");
        List<RoadRibbon.Station> stations = ribbon.stations();
        for (int i = 1; i < stations.size(); i++) {
            var before = stations.get(i - 1);
            var after = stations.get(i);
            // Split long straight spans into short strips so a diagonal road never scans its entire AABB.
            int steps = Math.max(1, (int)Math.ceil(before.center().distance(after.center()) / 8));
            if (steps > budget) throw new BudgetExceeded();
            Point3 l0 = before.at(-width / 2), r0 = before.at(width / 2);
            Point3 l1 = after.at(-width / 2), r1 = after.at(width / 2);
            for (int j = 1; j <= steps; j++) {
                double t0 = (double)(j - 1) / steps, t1 = (double)j / steps;
                Point3 left = l0.mix(l1, t0), right = r0.mix(r1, t0);
                Point3 nextLeft = l0.mix(l1, t1), nextRight = r0.mix(r1, t1);
                visit(new Triangle(left, right, nextRight), cells, budget);
                visit(new Triangle(left, nextRight, nextLeft), cells, budget);
            }
        }
    }

    public static void visit(Triangle tri, Set<Cell> cells, int budget) {
        scan(tri, cells, budget, null);
    }

    /** Visit each covered cell once, without an intermediate set. The budget is
     * per triangle; a callback receives at most budget cells before failure. */
    public static void forEachCell(Triangle tri, int budget, Consumer<Cell> visitor) {
        scan(tri, null, budget, java.util.Objects.requireNonNull(visitor));
    }

    private static void scan(Triangle tri, Set<Cell> cells, int budget, Consumer<Cell> visitor) {
        var a = tri.a(); var b = tri.b(); var c = tri.c();
        int minX = (int)Math.floor(Math.min(a.x(), Math.min(b.x(), c.x())));
        int maxX = (int)Math.ceil(Math.max(a.x(), Math.max(b.x(), c.x())));
        int minZ = (int)Math.floor(Math.min(a.z(), Math.min(b.z(), c.z())));
        int maxZ = (int)Math.ceil(Math.max(a.z(), Math.max(b.z(), c.z())));
        long width = (long)maxX - minX, height = (long)maxZ - minZ;
        if (width == 0 || height == 0 || sameXZ(a,b) || sameXZ(b,c) || sameXZ(c,a)) return;
        // A connected face covers at least one column in each projected row or column.
        if (width > budget || height > budget) throw new BudgetExceeded();

        // Small faces and axis-aligned strips already have a tight bounding box.
        boolean clipRows = width * height > 256 && width > 4 && height > 4;
        double[] span = clipRows ? new double[2] : null;
        // A face's three separating axes and projection bounds do not change
        // between columns. Keep the original arithmetic and strict comparisons,
        // but compute these constants once per face instead of once per cell.
        double abX=a.z()-b.z(),abZ=b.x()-a.x(),abReach=(Math.abs(abX)+Math.abs(abZ))*.5;
        double abB=abX*(b.x()-a.x())+abZ*(b.z()-a.z()),abC=abX*(c.x()-a.x())+abZ*(c.z()-a.z());
        double abMin=Math.min(0,Math.min(abB,abC)),abMax=Math.max(0,Math.max(abB,abC));
        double bcX=b.z()-c.z(),bcZ=c.x()-b.x(),bcReach=(Math.abs(bcX)+Math.abs(bcZ))*.5;
        double bcA=bcX*(a.x()-b.x())+bcZ*(a.z()-b.z()),bcC=bcX*(c.x()-b.x())+bcZ*(c.z()-b.z());
        double bcMin=Math.min(bcA,Math.min(0,bcC)),bcMax=Math.max(bcA,Math.max(0,bcC));
        double caX=c.z()-a.z(),caZ=a.x()-c.x(),caReach=(Math.abs(caX)+Math.abs(caZ))*.5;
        double caA=caX*(a.x()-c.x())+caZ*(a.z()-c.z()),caB=caX*(b.x()-c.x())+caZ*(b.z()-c.z());
        double caMin=Math.min(caA,Math.min(caB,0)),caMax=Math.max(caA,Math.max(caB,0));
        int visited = 0;
        for (int z = minZ; z < maxZ; z++) {
            int from = minX, to = maxX;
            if (clipRows) {
                span[0] = Double.POSITIVE_INFINITY;
                span[1] = Double.NEGATIVE_INFINITY;
                edgeSpan(a, b, z, span);
                edgeSpan(b, c, z, span);
                edgeSpan(c, a, z, span);
                // Allow a guard column at either rounded intersection. The SAT check
                // below decides exact contact on grid lines and shared triangle edges.
                from = Math.max(minX, (int)Math.floor(span[0]) - 1);
                to = Math.min(maxX, (int)Math.ceil(span[1]) + 1);
            }
            for (int x = from; x < to; x++) {
                if (crosses(x,z,a.x(),a.z(),abX,abZ,abReach,abMin,abMax)
                        &&crosses(x,z,b.x(),b.z(),bcX,bcZ,bcReach,bcMin,bcMax)
                        &&crosses(x,z,c.x(),c.z(),caX,caZ,caReach,caMin,caMax)) {
                    if (visitor == null) {
                        // Keep the existing set API's union budget, including
                        // repeated cells and a caller's already populated set.
                        if (cells.add(new Cell(x, z)) && cells.size() > budget) throw new BudgetExceeded();
                    } else {
                        if (++visited > budget) throw new BudgetExceeded();
                        visitor.accept(new Cell(x, z));
                    }
                }
            }
        }
    }

    private static boolean crosses(int x,int z,double px,double pz,double nx,double nz,double reach,double low,double high) {
        double center=nx*(x+.5-px)+nz*(z+.5-pz);
        return center+reach>low&&center-reach<high;
    }

    private static boolean sameXZ(Point3 a, Point3 b) {
        return a.x() == b.x() && a.z() == b.z();
    }

    private static void edgeSpan(Point3 a, Point3 b, int row, double[] span) {
        if (a.z() > b.z()) { var swap = a; a = b; b = swap; }
        if (b.z() < row || a.z() > row + 1) return;
        double x0 = a.x(), x1 = b.x();
        if (a.z() < row || b.z() > row + 1) {
            double dx = b.x() - a.x(), dz = b.z() - a.z();
            if (a.z() < row) x0 = a.x() + dx * ((row - a.z()) / dz);
            if (b.z() > row + 1) x1 = a.x() + dx * ((row + 1 - a.z()) / dz);
        }
        span[0] = Math.min(span[0], Math.min(x0, x1));
        span[1] = Math.max(span[1], Math.max(x0, x1));
    }

    private Footprint() {}
}
