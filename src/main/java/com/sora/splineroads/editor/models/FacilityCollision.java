package com.sora.splineroads.editor.models;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Shared by placements at one orientation. Only materialize the cells touched by a query. */
public final class FacilityCollision {
    private static final int STRIPS_PER_BLOCK = 48;
    private final Part[] parts;
    private final Node root;

    FacilityCollision(List<FacilityModel.Cube> cubes, int rotation) {
        parts = new Part[cubes.size()];
        for (int i = 0; i < parts.length; i++) parts[i] = new Part(cubes.get(i), rotation);
        root = new Node(0, parts.length);
    }

    /** An empty envelope proves every cell inside it clear. Only subdivide near obstructions. */
    public void validatePlacement(Consumer<AABB> check){
        for(var part:parts){
            try{check.accept(part.box);}
            catch(IllegalArgumentException obstructed){part.visit(part.box.inflate(1e-7),check);}
        }
    }

    public AABB bounds() { return root.box; }

    public void visit(AABB probe, Consumer<AABB> output) { root.visit(probe, output); }

    private final class Node {
        final int start, end;
        final AABB box;
        final Node left, right;

        Node(int start, int end) {
            this.start = start;
            this.end = end;
            AABB bounds = parts[start].box;
            for (int i = start + 1; i < end; i++) bounds = bounds.minmax(parts[i].box);
            box = bounds;
            if (end - start <= 8) {
                left = right = null;
                return;
            }
            double x = box.getXsize(), y = box.getYsize(), z = box.getZsize();
            Comparator<Part> compare = x >= y && x >= z ? Comparator.comparingDouble(p -> p.box.minX + p.box.maxX)
                    : y >= z ? Comparator.comparingDouble(p -> p.box.minY + p.box.maxY)
                    : Comparator.comparingDouble(p -> p.box.minZ + p.box.maxZ);
            Arrays.sort(parts, start, end, compare);
            int mid = (start + end) >>> 1;
            left = new Node(start, mid);
            right = new Node(mid, end);
        }

        void visit(AABB probe, Consumer<AABB> output) {
            if (!box.intersects(probe)) return;
            if (left != null) {
                left.visit(probe, output);
                right.visit(probe, output);
            } else {
                for (int i = start; i < end; i++)
                    if (parts[i].box.intersects(probe)) parts[i].visit(probe, output);
            }
        }
    }

    private static final class Part {
        final int nx, ny, nz;
        final Vec3 dx, dy, dz;
        final AABB box, first;
        final UprightFootprint footprint;

        Part(FacilityModel.Cube cube, int rotation) {
            var c = cube.corners();
            float angle = (float)Math.toRadians(-rotation * 15);
            Vec3 o = c.get(0).yRot(angle);
            Vec3 a = c.get(1).yRot(angle).subtract(o);
            Vec3 b = c.get(2).yRot(angle).subtract(o);
            Vec3 d = c.get(4).yRot(angle).subtract(o);
            nx = slices(a); ny = slices(b); nz = slices(d);
            box = envelope(o, a, b, d);
            double cellCount = (double)nx * ny * nz;
            int strips = Math.max(1, (int)Math.ceil(box.getXsize()*STRIPS_PER_BLOCK));
            footprint = cellCount > strips ? UprightFootprint.of(o, a, b, d, strips) : null;
            dx = a.scale(1d/nx); dy = b.scale(1d/ny); dz = d.scale(1d/nz);
            first = nx == 1 && ny == 1 && nz == 1 ? box : envelope(o, dx, dy, dz);
        }

        void visit(AABB probe, Consumer<AABB> output) {
            if (footprint != null) {
                footprint.visit(box, probe, output);
                return;
            }
            if (first == box) {
                output.accept(box);
                return;
            }
            cells(probe,output,0,nx,0,ny,0,nz);
        }

        // Cull whole ranges in world space. The leaf shape is unchanged even at steep rotations.
        void cells(AABB probe, Consumer<AABB> out,int x,int w,int y,int h,int z,int d){
            var offset=dx.scale(x).add(dy.scale(y)).add(dz.scale(z));
            var cell=first.move(offset);
            if(w==1&&h==1&&d==1){if(cell.intersects(probe))out.accept(cell);return;}
            var box=cell.expandTowards(dx.scale(w-1)).expandTowards(dy.scale(h-1)).expandTowards(dz.scale(d-1));
            if(!box.intersects(probe))return;
            if(w>=h&&w>=d){
                cells(probe,out,x,w/2,y,h,z,d);cells(probe,out,x+w/2,w-w/2,y,h,z,d);
            }else if(h>=d){
                cells(probe,out,x,w,y,h/2,z,d);cells(probe,out,x,w,y+h/2,h-h/2,z,d);
            }else{
                cells(probe,out,x,w,y,h,z,d/2);cells(probe,out,x,w,y,h,z+d/2,d-d/2);
            }
        }
    }

    /** For an upright prism, clip its exact horizontal rectangle into narrow world-X strips.
     * Floors and treads retain their original heights. Only strips near the player are visited. */
    private static final class UprightFootprint {
        final double[] xs, zs;
        final int strips;

        private UprightFootprint(Vec3 o, Vec3 a, Vec3 b, int strips) {
            xs = new double[]{o.x, o.x+a.x, o.x+a.x+b.x, o.x+b.x};
            zs = new double[]{o.z, o.z+a.z, o.z+a.z+b.z, o.z+b.z};
            this.strips = strips;
        }
        static UprightFootprint of(Vec3 o, Vec3 a, Vec3 b, Vec3 d, int strips) {
            if (upright(b) && flat(a) && flat(d)) return new UprightFootprint(o, a, d, strips);
            if (upright(a) && flat(b) && flat(d)) return new UprightFootprint(o, b, d, strips);
            if (upright(d) && flat(a) && flat(b)) return new UprightFootprint(o, a, b, strips);
            return null;
        }
        private static boolean upright(Vec3 edge) { return Math.abs(edge.x)+Math.abs(edge.z)<1e-9; }
        private static boolean flat(Vec3 edge) { return Math.abs(edge.y)<1e-9; }

        void visit(AABB bounds, AABB query, Consumer<AABB> output) {
            double width=bounds.getXsize()/strips;
            int first=Math.max(0,(int)Math.floor((query.minX-bounds.minX)/width));
            int last=Math.min(strips-1,(int)Math.floor((query.maxX-bounds.minX)/width));
            for(int i=first;i<=last;i++){
                double lo=bounds.minX+i*width, hi=i+1==strips?bounds.maxX:bounds.minX+(i+1)*width;
                double minZ=Double.POSITIVE_INFINITY, maxZ=Double.NEGATIVE_INFINITY;
                for(int j=0;j<4;j++){
                    int k=(j+1)%4;
                    if(xs[j]>=lo&&xs[j]<=hi){minZ=Math.min(minZ,zs[j]);maxZ=Math.max(maxZ,zs[j]);}
                    double left=Math.min(xs[j],xs[k]), right=Math.max(xs[j],xs[k]);
                    if(right==left)continue;
                    double slope=(zs[k]-zs[j])/(xs[k]-xs[j]);
                    if(left<=lo&&lo<=right){
                        double z=zs[j]+(lo-xs[j])*slope;minZ=Math.min(minZ,z);maxZ=Math.max(maxZ,z);
                    }
                    if(left<=hi&&hi<=right){
                        double z=zs[j]+(hi-xs[j])*slope;minZ=Math.min(minZ,z);maxZ=Math.max(maxZ,z);
                    }
                }
                if(minZ<query.maxZ&&maxZ>query.minZ&&minZ<maxZ)
                    output.accept(new AABB(lo,bounds.minY,minZ,hi,bounds.maxY,maxZ));
            }
        }
    }

    private static AABB envelope(Vec3 o, Vec3 a, Vec3 b, Vec3 d) {
        var low = new Vec3(Math.min(0,a.x)+Math.min(0,b.x)+Math.min(0,d.x),
                Math.min(0,a.y)+Math.min(0,b.y)+Math.min(0,d.y),
                Math.min(0,a.z)+Math.min(0,b.z)+Math.min(0,d.z));
        return new AABB(o.add(low), o.add(a).add(b).add(d).subtract(low));
    }

    private static int slices(Vec3 edge) {
        double x = Math.abs(edge.x), y = Math.abs(edge.y), z = Math.abs(edge.z);
        double middle = Math.max(Math.min(x, y), Math.min(Math.max(x, y), z));
        return Math.max(1, (int)Math.ceil(middle * 24 - 1e-5));
    }
}
