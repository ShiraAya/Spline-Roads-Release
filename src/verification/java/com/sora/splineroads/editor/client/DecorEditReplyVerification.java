package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.StreetDecor;
import com.sora.splineroads.graph.Point3;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/** Reply-state regression; no client window or network connection is needed. */
public final class DecorEditReplyVerification {
    private static int checks;
    private static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);checks++;}
    private static void field(StreetDecorSelection selection,String name,Object value){
        try{
            var field=StreetDecorSelection.class.getDeclaredField(name);
            field.setAccessible(true);field.set(selection,value);
        }catch(ReflectiveOperationException ex){throw new AssertionError(ex);}
    }
    private static StreetDecorSelection preview(StreetDecor source,int rotation){
        var selection=new StreetDecorSelection(null);
        // Arrange the same state as a selected object with a pending rotation.
        // The methods under test must not call UI code or replace the error text.
        field(selection,"selected",source);
        field(selection,"preview",StreetDecor.preview(source.kind,source.foot,rotation));
        return selection;
    }
    private static CompoundTag reply(long request,boolean error,String text){
        var reply=new CompoundTag();reply.putLong("Request",request);
        reply.putBoolean("Error",error);reply.putString("Text",text);return reply;
    }
    public static int run(){
        checks=0;
        var source=new StreetDecor(new UUID(0,1),new UUID(0,2),StreetDecor.Kind.BUS_SHELTER,new Point3(4,64,4),23);
        var selection=preview(source,0);selection.submitted(11);
        require(selection.hiddenSourceId().equals(source.id)&&selection.hideSource(source.id),"Pending rotation hides its source");
        var ghost=selection.shown();
        selection.reply(reply(10,true,"旧请求被拒绝"));
        require(selection.shown()==ghost&&selection.hideSource(source.id),"A stale error must not clear a newer rotation preview");
        var denied=reply(11,true,"只有设施所有者或管理员可编辑");selection.reply(denied);
        require(selection.shown()==source,"Rejected rotation restores the exact server-confirmed object");
        require(selection.active(),"The rejected object stays selected for correction or cancellation");
        require(selection.hiddenSourceId()==null&&!selection.hideSource(source.id),"Rejected rotation makes the source visible to both rendering paths");
        require(selection.shown().rotation==23&&selection.shown().foot.equals(source.foot),"Rejection does not apply the proposed rotation or move");
        require(denied.getString("Text").equals("只有设施所有者或管理员可编辑"),"The server's failure explanation is retained");

        selection=preview(source,1);selection.submitted(12);selection.submitted(13);ghost=selection.shown();
        selection.reply(reply(12,true,"设施位置或朝向已改变，请重新选择"));
        require(selection.shown()==ghost,"An older edit reply cannot consume the current edit's rollback");
        selection.reply(reply(13,true,"设施范围包含未载入或受保护的位置"));
        require(selection.shown()==source&&selection.hiddenSourceId()==null,"The current edit still rolls back after an ignored older reply");

        selection=preview(source,0);selection.submitted(14);ghost=selection.shown();
        selection.reply(reply(14,false,"已调整公交站台"));
        require(selection.shown()==ghost&&selection.hideSource(source.id),"A successful acknowledgement keeps the preview until authoritative object sync");
        selection.reply(reply(14,true,"重复回复"));
        require(selection.shown()==ghost,"A consumed acknowledgement cannot later roll back the preview");

        selection=preview(source,0);field(selection,"grab",source.foot);selection.submitted(15);
        selection.reply(reply(15,true,"此处已有同类设施"));
        require(!selection.dragging()&&selection.shown()==source,"Rejection clears a drag anchor as well as its rotation preview");

        selection=preview(source,0);selection.submitted(16);selection.clear();
        require(!selection.active()&&selection.hiddenSourceId()==null,"Cancelling selection releases its hidden source");
        var other=new StreetDecor(new UUID(0,3),source.owner,StreetDecor.Kind.BENCH,source.foot,7);
        field(selection,"selected",other);field(selection,"preview",StreetDecor.preview(other.kind,other.foot,8));ghost=selection.shown();
        selection.reply(reply(16,true,"已经取消的请求"));
        require(selection.shown()==ghost&&selection.hiddenSourceId().equals(other.id),"An error after cancellation cannot alter a different selection");

        selection=new StreetDecorSelection(null);selection.reply(reply(17,true,"无待处理设施编辑"));
        require(!selection.active()&&selection.hiddenSourceId()==null,"Other tool errors are harmless when no facility edit is pending");
        return checks;
    }
    public static void main(String[] args){System.out.println("Decor edit replies: "+run()+" checks passed");}
    private DecorEditReplyVerification(){}
}
