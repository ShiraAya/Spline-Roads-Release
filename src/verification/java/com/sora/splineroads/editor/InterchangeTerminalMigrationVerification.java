package com.sora.splineroads.editor;

import java.util.*;
import net.minecraft.nbt.*;

/** NBT-only checks: migration sees saved world topology while individual chunk records stay unknown. */
public final class InterchangeTerminalMigrationVerification {
    private static UUID id(int value){return new UUID(0,value);}
    private static CompoundTag road(int edge,int group,int alignment,int from,int to,Integer flags){
        var row=new CompoundTag();row.putUUID("Id",id(edge));row.putUUID("Alignment",id(alignment));row.putUUID("From",id(from));row.putUUID("To",id(to));
        var piece=new CompoundTag();piece.putUUID("Group",id(group));if(flags!=null)piece.putInt("TerminalFlags",flags);row.put("InterchangePiece",piece);return row;
    }
    private static ListTag rows(CompoundTag... rows){var result=new ListTag();for(var row:rows)result.add(row);return result;}
    private static int flags(CompoundTag road){return GraphStorage.terminalFlags(road.getCompound("InterchangePiece"));}
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    private static CompoundTag step(ListTag before,ListTag after){var step=new CompoundTag();step.put("Before",before);step.put("After",after);return step;}
    public static int run(){
        int checks=0;
        var first=road(10,1,9,100,101,null);var middle=road(11,1,9,101,102,null);var last=road(12,1,9,102,103,null);
        var world=new CompoundTag();world.put("Edges",rows(first,middle,last));
        check(InterchangeTerminalMigration.upgrade(world)&&flags(first)==1&&flags(middle)==0&&flags(last)==2,"full legacy alignment must recover only its real endpoints");checks++;
        check(!InterchangeTerminalMigration.upgrade(world),"migration must be idempotent");checks++;
        for(String phase:List.of("PLAN","REVIEW","BUILD","ROLLBACK")){
            first=road(10,1,9,100,101,null);middle=road(11,1,9,101,102,null);last=road(12,1,9,102,103,null);
            var built=first.copy();var pending=new CompoundTag();pending.putString("Phase",phase);pending.putInt("Applied",1);
            pending.put("Sections",rows(first,middle,last));var recorded=first.copy();pending.put("Steps",rows(step(rows(),rows(recorded))));
            world=new CompoundTag();world.put("Edges",rows(built));world.put("Jobs",rows(pending));
            check(InterchangeTerminalMigration.upgrade(world)&&flags(built)==1&&flags(first)==1&&flags(middle)==0&&flags(last)==2&&flags(recorded)==1,
                    "unfinished "+phase+" job must not turn its built frontier into a ramp end");checks++;
        }
        var old=road(20,2,19,200,203,null);first=road(20,2,19,200,201,null);last=road(21,2,19,201,203,null);
        var book=new CompoundTag();book.put("Undo",rows(step(rows(old),rows(first,last))));world=new CompoundTag();world.put("History",rows(book));
        check(InterchangeTerminalMigration.upgrade(world)&&flags(old)==3&&flags(first)==1&&flags(last)==2,"old whole edge and new split history must retain their own endpoint roles");checks++;
        first=road(30,3,29,300,301,null);middle=road(31,3,29,301,302,null);last=road(32,3,29,302,303,null);
        book=new CompoundTag();book.put("Redo",rows(step(rows(),rows(first,middle,last))));world=new CompoundTag();world.put("History",rows(book));
        check(InterchangeTerminalMigration.upgrade(world)&&flags(first)==1&&flags(middle)==0&&flags(last)==2,"deleted template present only in redo history must remain complete");checks++;
        var copied=road(41,5,39,401,402,null);var original=road(40,4,39,400,401,null);var otherAlignment=road(42,4,49,401,403,null);
        world=new CompoundTag();world.put("Edges",rows(original,copied,otherAlignment));InterchangeTerminalMigration.upgrade(world);
        check(flags(original)==3&&flags(copied)==3&&flags(otherAlignment)==3,"neither a copied group nor a different alignment may join migration topology");checks++;
        var known=road(50,5,59,501,502,0);var unknown=known.copy();unknown.getCompound("InterchangePiece").putInt("TerminalFlags",-1);
        world=new CompoundTag();world.put("Edges",rows(known));book=new CompoundTag();book.put("Undo",rows(step(rows(unknown),rows(known.copy()))));world.put("History",rows(book));
        check(InterchangeTerminalMigration.upgrade(world)&&flags(known)==0&&flags(unknown)==0,"authoritative internal flags must not be replaced with guessed endpoints");checks++;
        for(int value=-1;value<=3;value++){
            var part=road(60,6,69,601,602,value);check(flags(part)==value,"standalone chunk metadata must retain "+value);checks++;
        }
        var missing=road(61,6,69,602,603,null);check(flags(missing)==-1&&!missing.getCompound("InterchangePiece").contains("TerminalFlags"),"reading a partial legacy chunk must not infer endpoints");checks++;
        for(int invalid:new int[]{-2,4,255}){
            try{flags(road(70,7,79,701,702,invalid));throw new AssertionError("invalid terminal flags accepted");}
            catch(IllegalArgumentException expected){checks++;}
        }
        var wrongType=road(71,7,79,702,703,null);wrongType.getCompound("InterchangePiece").putString("TerminalFlags","1");
        try{flags(wrongType);throw new AssertionError("wrong terminal flag type accepted");}catch(IllegalArgumentException expected){checks++;}
        return checks;
    }
    public static void main(String[] args){System.out.println("Interchange terminal migration checks: "+run());}
    private InterchangeTerminalMigrationVerification(){}
}
