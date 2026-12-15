package com.sora.splineroads.graph;
import java.util.Objects;
/** For RELATIVE, position.y is an offset from the straight endpoint elevation baseline. */
public record RampWaypoint(Point3 position, ElevationMode elevationMode, double tension) {
    public RampWaypoint {
        Objects.requireNonNull(position); Objects.requireNonNull(elevationMode);
        if(!Double.isFinite(tension)||tension<=0||tension>8)throw new IllegalArgumentException("曲线张力须大于 0 且不超过 8");
    }
    public RampWaypoint(Point3 position){this(position,ElevationMode.AUTO,1);}
    public RampWaypoint withPosition(Point3 value,boolean lockHeight){return new RampWaypoint(value,lockHeight?ElevationMode.LOCKED_Y:elevationMode,tension);}
    /** A handle can display a solved world Y different from the authored baseline or relative offset. */
    public RampWaypoint movedXZ(Point3 at){return new RampWaypoint(new Point3(at.x(),position.y(),at.z()),elevationMode,tension);}
    public RampWaypoint withElevationMode(ElevationMode value){return new RampWaypoint(position,value,tension);}
    public RampWaypoint withTension(double value){return new RampWaypoint(position,elevationMode,value);}
}
