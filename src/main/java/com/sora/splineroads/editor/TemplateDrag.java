package com.sora.splineroads.editor;

import com.sora.splineroads.graph.Point3;

/** Incremental placement delta: changing the Ctrl mode never reuses an obsolete ground anchor. */
public final class TemplateDrag {
    public static Point3 move(Point3 offset,Point3 previousPlane,Point3 currentPlane,boolean vertical,double rise){
        if(vertical)return offset.add(new Point3(0,rise,0));
        if(previousPlane==null||currentPlane==null)return offset;
        return offset.add(new Point3(currentPlane.x()-previousPlane.x(),0,currentPlane.z()-previousPlane.z()));
    }
    private TemplateDrag(){}
}
