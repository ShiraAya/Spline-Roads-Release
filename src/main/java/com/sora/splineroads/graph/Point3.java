package com.sora.splineroads.graph;

public record Point3(double x, double y, double z) {
    public Point3 {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IllegalArgumentException("坐标必须是有限数值");
        }
    }

    public Point3 add(Point3 v){return new Point3(x+v.x,y+v.y,z+v.z);}
    public Point3 sub(Point3 v){return new Point3(x-v.x,y-v.y,z-v.z);}
    public Point3 mul(double k){return new Point3(x*k,y*k,z*k);}
    public Point3 left(){return new Point3(-z,0,x);}
    public Point3 mix(Point3 end, double t) {
        return new Point3(x + (end.x - x) * t, y + (end.y - y) * t, z + (end.z - z) * t);
    }

    public double distance(Point3 end) {
        return Math.hypot(Math.hypot(x - end.x, z - end.z), y - end.y);
    }
}
