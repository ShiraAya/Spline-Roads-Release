import com.sora.splineroads.core.*;
import com.sora.splineroads.core.RoadGeometry.*;
import java.util.*;
import java.io.*;
import java.nio.file.*;
import java.util.zip.GZIPOutputStream;

/** Export validated SR 2.2 template paths, including their taper widths, into the SR 3 editor. */
public class BakeInterchanges {
    static Node node(double x,double y,double z){return new Node(new V(x,y,z),0,0);}
    static void simplify(List<Sample> samples,int lo,int hi,BitSet keep){
        if(hi-lo<2)return;
        var a=samples.get(lo);var b=samples.get(hi);double length=b.distance()-a.distance();
        double error=.035;int best=-1;
        for(int i=lo+1;i<hi;i++){
            var p=samples.get(i);double t=(p.distance()-a.distance())/Math.max(1e-9,length);
            var expected=a.center().add(b.center().sub(a.center()).mul(t));
            double e=Math.max(p.center().distance(expected),Math.abs(p.halfWidth()-a.halfWidth()-(b.halfWidth()-a.halfWidth())*t));
            if(e>error){error=e;best=i;}
        }
        if(best>=0){keep.set(best);simplify(samples,lo,best,keep);simplify(samples,best,hi,keep);}
    }
    public static void main(String[] args) throws Exception{
        Path out=Path.of(args[0]);Files.createDirectories(out);
        var style=Style.H4_RAIL;
        var settings=new Settings(Mode.STRAIGHT,style,style.defaultWidth(),1,.4,90);
        for(var preset:InterchangePlanner.Preset.values()){
            if(!preset.supported()||args.length>1&&!preset.name().equals(args[1]))continue;
            try{
                var options=new InterchangePlanner.Options(preset,false,1,64,preset==InterchangePlanner.Preset.CLOVERLEAF?64:32,5,1);
                if(args.length>2&&preset==InterchangePlanner.Preset.HYBRID)options=options.loops(Integer.parseInt(args[2]));
                boolean street=preset==InterchangePlanner.Preset.DIAMOND||preset==InterchangePlanner.Preset.SPUI;
                var second=street?new Settings(Mode.STRAIGHT,Style.O4_YELLOW,Style.O4_YELLOW.defaultWidth(),1,.4,90):settings;
                if(preset==InterchangePlanner.Preset.DOUBLE_TRUMPET)options=new InterchangePlanner.Options(preset,false,1,80,48,5,1,0,true,true,0);
                double gap=InterchangePlanner.minimumDifference(settings,second,options);
                Node[] nodes={node(-500,gap,0),node(500,gap,0),node(0,0,-500),node(0,0,500)};
                if(preset==InterchangePlanner.Preset.DOUBLE_TRUMPET)nodes=new Node[]{node(-1200,gap,0),node(1200,gap,0),node(0,0,-1200),node(0,0,1200)};
                if(preset.multi()){
                    options=new InterchangePlanner.Options(preset,false,1,96,20,5,2,0,true,true,0);
                    int n=preset==InterchangePlanner.Preset.DIRECTIONAL_FIVE?5:6;nodes=new Node[n];
                    for(int i=0;i<n;i++){
                        double angle=(i/2)*Math.PI/3+(i%2==0?Math.PI:0);
                        nodes[i]=node(640*Math.cos(angle),0,640*Math.sin(angle));
                    }
                }
                InterchangePlanner.Plan plan=null;
                if(preset==InterchangePlanner.Preset.DOUBLE_TRUMPET){
                    outer:for(double radius:new double[]{16,20,12,24,32,48})for(double reach:new double[]{320,600,900,1400})for(int upper:new int[]{1,2}){
                        options=new InterchangePlanner.Options(preset,false,1,64,radius,5,upper,0,false);
                        nodes=new Node[]{node(-reach,gap,0),node(reach,gap,0),node(0,0,-reach),node(0,0,reach)};
                        try{plan=InterchangePlanner.plan(nodes,settings,second,options);break outer;}catch(IllegalArgumentException ignored){}
                    }
                    if(plan==null)throw new IllegalArgumentException("双喇叭未找到可用布置");
                }else plan=InterchangePlanner.plan(nodes,settings,second,options);
                var bytes=new ByteArrayOutputStream();
                try(var data=new DataOutputStream(new GZIPOutputStream(bytes))){
                    data.writeInt(0x53524931);int count=preset.three?3:nodes.length;
                    data.writeInt(count);
                    for(int i=0;i<count;i++){var p=nodes[i].position();data.writeFloat((float)p.x());data.writeFloat((float)p.z());}
                    data.writeInt(plan.legs().size());
                    for(var leg:plan.legs()){
                        var mesh=leg.mesh();data.writeUTF(leg.name());data.writeBoolean(mesh.settings().style().ramp());
                        data.writeInt(leg.from());data.writeInt(leg.to());var samples=mesh.samples();
                        var keep=new BitSet();keep.set(0);keep.set(samples.size()-1);simplify(samples,0,samples.size()-1,keep);
                        data.writeInt(keep.cardinality());
                        for(int i=keep.nextSetBit(0);i>=0;i=keep.nextSetBit(i+1)){
                            var s=samples.get(i);var p=s.center();
                            data.writeFloat((float)p.x());data.writeFloat((float)p.y());data.writeFloat((float)p.z());data.writeFloat((float)s.halfWidth());
                        }
                    }
                }
                String variant=args.length>2&&preset==InterchangePlanner.Preset.HYBRID&&options.loopMask()!=5?"_"+options.loopMask():"";
                Files.write(out.resolve(preset.name().toLowerCase(Locale.ROOT)+variant+".srt"),bytes.toByteArray());
                System.out.println(preset+" "+plan.legs().size()+" paths");
            }catch(RuntimeException ex){System.err.println(preset+" "+ex.getMessage());}
        }
        if(args.length==1||args.length==2&&args[1].equals("HYBRID"))
            for(int mask:List.of(10,3,6,12,9))main(new String[]{args[0],"HYBRID",Integer.toString(mask)});
    }
}
