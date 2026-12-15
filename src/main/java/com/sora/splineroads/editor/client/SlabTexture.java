package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.Point3;

/** A slab's continuous tiled underside must not inherit the arbitrary first edge of a clipped triangle. */
final class SlabTexture {
    static boolean downward(Point3 a,Point3 b,Point3 c,Point3 d){
        return (c.z()-a.z())*(d.x()-b.x())-(c.x()-a.x())*(d.z()-b.z()) < -1e-12;
    }
    static double[] coordinates(Point3 a,Point3 b,Point3 c,Point3 d){
        // Integer repeat offsets preserve the phase across independently clipped faces
        // while keeping fractional UVs precise even near the world border.
        double x=Math.floor(a.x()),z=Math.floor(a.z());
        return new double[]{a.x()-x,a.z()-z,b.x()-x,b.z()-z,c.x()-x,c.z()-z,d.x()-x,d.z()-z};
    }
    private SlabTexture(){}
}
