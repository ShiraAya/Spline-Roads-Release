package com.sora.splineroads.editor;

import static com.sora.splineroads.editor.MetroPlan.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/** No optional classes or track registrations. Reuse the standard station
 * endpoint calculation for a physical survey marker at each node block. */
final class MetroMarkers {
    private MetroMarkers(){}
    static MetroPlan plan(Request request){
        if(request.mode()!=Mode.SINGLE||request.stops().size()!=1)
            throw new IllegalArgumentException("无可用 MTR 时请选择单独建站");
        var stop=request.stops().get(0);
        var site=new Site(new UUID(0,0),stop,request.length(0),request.direction());
        int angle=site.forward()==Direction.EAST?0:4;
        var spans=new ArrayList<Span>();
        for(int track=1;track<=2;track++){
            int sign=track==1?1:-1;
            int heading=track==1?angle:angle+8;
            var a=site.platform(-sign,track);var b=site.platform(sign,track);
            spans.add(line(site.node(-sign,track),a,heading,Kind.MAIN,track));
            spans.add(line(a,b,heading,Kind.PLATFORM,track));
            spans.add(line(b,site.node(sign,track),heading,Kind.MAIN,track));
        }
        return new MetroPlan(request,site.forward(),spans,null,true);
    }
    private static Span line(BlockPos a,BlockPos b,int angle,Kind kind,int track){
        return new Span(a,b,angle,(angle+8)%16,kind,kind==Kind.PLATFORM?0:-1,track,
                List.of(Vec3.atBottomCenterOf(a),Vec3.atBottomCenterOf(b)));
    }
}
