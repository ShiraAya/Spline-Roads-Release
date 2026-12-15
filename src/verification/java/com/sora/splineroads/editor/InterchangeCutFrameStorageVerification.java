package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.io.*;
import java.util.*;
import net.minecraft.nbt.*;

/** Exercise the real segment codec and compressed NBT, including rejecting
 * incomplete or invalid cut-frame data before constructing road geometry. */
public final class InterchangeCutFrameStorageVerification {
    private static int checks;
    private static void check(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
    private static RoadGraph.Segment roundTrip(RoadGraph.Segment road)throws IOException{
        var tag=GraphStorage.writeSegment(road);var bytes=new ByteArrayOutputStream();NbtIo.writeCompressed(tag,bytes);
        var decoded=NbtIo.readCompressed(new ByteArrayInputStream(bytes.toByteArray()));return GraphStorage.readSegment(decoded);
    }
    private static void rejected(CompoundTag tag,String why){
        boolean rejected=false;try{GraphStorage.readSegment(tag);}catch(IllegalArgumentException expected){rejected=true;}
        check(rejected,why);
    }
    private static void sameRoad(RoadGraph.Segment expected,RoadGraph.Segment actual,String phase){
        if(!expected.equals(actual)){
            var a=expected.edge().interchange();var b=actual==null?null:actual.edge().interchange();
            System.out.println("INTERCHANGE_STORAGE_MISMATCH phase="+phase+" road="+expected.edge().id()+" name="+(a==null?"none":a.name())
                    +" framesBefore="+(a==null?"none":a.startRight()+" / "+a.endRight())+" framesAfter="+(b==null?"none":b.startRight()+" / "+b.endRight()));
            if(actual!=null)try{
                for(var field:RoadGraph.Edge.class.getRecordComponents())if(!Objects.equals(field.getAccessor().invoke(expected.edge()),field.getAccessor().invoke(actual.edge())))
                    System.out.println("INTERCHANGE_STORAGE_FIELD phase="+phase+" field="+field.getName());
            }catch(ReflectiveOperationException ex){throw new AssertionError(ex);}
        }
        check(expected.equals(actual),"full graph "+phase+" changed a saved road "+expected.edge().id());
    }
    private static void wholeSpui()throws IOException{
        var style=InterchangeLayout.Style.SPUI;
        var options=InterchangeLayout.MainRoadOptions.defaults(style).with("main_1",new InterchangeLayout.Options(4,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.BARRIER,false));
        var roads=InterchangeLayout.place(style,UUID.randomUUID(),new Point3(63600.25,-59.75,59600.25),0,false,style.defaultLoops(),false,options).roads();
        var world=new CompoundTag();world.putInt("Schema",1);world.putLong("Revision",1);var edges=new ListTag();
        for(var road:roads)edges.add(GraphStorage.writeSegment(road));world.put("Edges",edges);
        var first=GraphStorage.read(world);
        try{
            for(var road:roads)sameRoad(road,first.graph.segment(road.edge().id()),"first-read");
            var bytes=new ByteArrayOutputStream();NbtIo.writeCompressed(first.save(new CompoundTag()),bytes);
            var restored=GraphStorage.read(NbtIo.readCompressed(new ByteArrayInputStream(bytes.toByteArray())));
            try{for(var road:roads)sameRoad(road,restored.graph.segment(road.edge().id()),"compressed-world-read");}
            finally{restored.spatial.close();}
        }finally{first.spatial.close();}
        System.out.println("INTERCHANGE_STORAGE_SPUI_PASS roads="+roads.size()+" fullGraphReads=2 compressedNbt=true");
    }
    public static int run()throws IOException{
        InterchangeCutFrameVerification.run();checks=0;var roads=InterchangeCutFrameVerification.persistenceCases();
        wholeSpui();
        for(var road:roads){
            var piece=road.edge().interchange();check(piece.startRight()!=null&&piece.endRight()!=null,"storage fixture lacks real surveyed cut frames");
            var restored=roundTrip(road);check(restored.equals(road),"compressed NBT changed a road or its source cut frames");
            check(restored.ribbon().equals(road.ribbon()),"compressed NBT changed exact sampled stations");
            check(RoadEnvelope.decks(restored.ribbon(),restored.edge().profile(),5).equals(RoadEnvelope.decks(road.ribbon(),road.edge().profile(),5)),"compressed NBT changed pavement faces");
            check(RoadFixtures.fixed(restored,restored.ribbon()).equals(RoadFixtures.fixed(road,road.ribbon())),"compressed NBT changed a solid cycle roof or wall");
            var work=RoadJunctions.workSections(restored,7.3,true);
            for(int i=1;i<work.size();i++){
                var a=work.get(i-1).ribbon();var b=work.get(i).ribbon();var end=a.station(a.length());var start=b.station(0);
                check(end.center().equals(start.center())&&Double.doubleToLongBits(end.rightX())==Double.doubleToLongBits(start.rightX())
                        &&Double.doubleToLongBits(end.rightZ())==Double.doubleToLongBits(start.rightZ()),"re-cutting a restored road lost an exact joint");
            }
        }
        var original=GraphStorage.writeSegment(roads.get(0));
        var missing=original.copy();missing.getCompound("InterchangePiece").remove("EndRight");rejected(missing,"one missing cut frame was accepted");
        var type=original.copy();type.getCompound("InterchangePiece").putString("StartRight","invalid");rejected(type,"wrong cut-frame tag type was accepted");
        var zero=original.copy();zero.getCompound("InterchangePiece").put("StartRight",GraphStorage.point(new Point3(0,0,0)));rejected(zero,"a zero cut frame was accepted");
        var tilted=original.copy();tilted.getCompound("InterchangePiece").put("StartRight",GraphStorage.point(new Point3(1,.1,0)));rejected(tilted,"a non-horizontal cut frame was accepted");
        var nan=original.copy();nan.getCompound("InterchangePiece").getCompound("StartRight").putDouble("X",Double.NaN);rejected(nan,"a non-finite cut frame was accepted");
        var source=InterchangeCutFrameVerification.source(new Point3(0,48,0),false,true);
        check(source.equals(roundTrip(source)),"an uncut current-format curve changed through NBT");
        System.out.println("INTERCHANGE_CUT_FRAME_STORAGE_PASS roads="+roads.size()+" checks="+checks+" compressedNbt=true malformedFramesRejected=true");return checks;
    }
    public static void main(String[] args)throws IOException{run();}
    private InterchangeCutFrameStorageVerification(){}
}
