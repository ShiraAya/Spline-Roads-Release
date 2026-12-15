package com.sora.splineroads.editor.client;

import com.sora.splineroads.editor.*;
import com.sora.splineroads.graph.Point3;
import java.util.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;

/** UI 08. The progress grid, timings and rates all use the selected job's server snapshot. */
final class JobPanel {
    private final EditorScreen screen;
    private final RingImpactList ringImpact=new RingImpactList();
    private final String[] tabs={"当前任务","待建队列","历史 / 失败","详细计时","设置"};
    private int tab,ticks,page;
    private boolean details,creating,open;
    private String error="",from="",to="";
    private CompoundTag job=new CompoundTag();
    JobPanel(EditorScreen screen){this.screen=screen;}
    void open(){open=true;tab=0;creating=false;details=false;page=0;error="";job=new CompoundTag();send("list",null);}
    void show(CompoundTag selected){open=true;creating=false;tab=0;details=false;page=0;error="";job=selected;ringImpact.read(selected);send("list",id());}
    CompoundTag snapshot(){return job.copy();}
    void tick(){if(!creating&&++ticks%8==0)send("list",id());}
    private UUID id(){return job.hasUUID("JobId")?job.getUUID("JobId"):null;}
    private void send(String op,UUID id){
        var t=EditorNetwork.message("job");t.putString("Op",op);if(id!=null)t.putUUID("JobId",id);
        t.putString("Group",tab==1?"queue":tab==2?"history":"");t.putInt("Page",page);t.putBoolean("Details",details);
        EditorNetwork.send(t);
    }
    void receive(CompoundTag data){
        if(!open)return;
        if(data.getBoolean("Error")){error=data.getString("Text");screen.redraw();return;}
        error="";boolean rebuild=!Objects.equals(id(),data.hasUUID("JobId")?data.getUUID("JobId"):null)||
            !job.getString("Phase").equals(data.getString("Phase"))||job.getBoolean("Paused")!=data.getBoolean("Paused")||
            !job.getString("Speed").equals(data.getString("Speed"))||job.getInt("Page")!=data.getInt("Page")||
            job.getInt("Jobs")!=data.getInt("Jobs")||job.contains("Deltas")!=data.contains("Deltas");
        ringImpact.read(data);job=data;if(data.contains("Page"))page=data.getInt("Page");if(rebuild&&!creating)screen.redraw();
    }
    private void tab(int selected){tab=selected;creating=false;details=false;page=0;error="";send("list",tab==1||tab==2?null:id());screen.redraw();}
    static String coordinates(Point3 p){return p.x()+" "+p.y()+" "+p.z();}
    static Point3 point(String text){
        String[] s=text.strip().split("[,，\\s]+");if(s.length!=3)throw new IllegalArgumentException("请按 X Y Z 输入三个坐标");
        return new Point3(Double.parseDouble(s[0]),Double.parseDouble(s[1]),Double.parseDouble(s[2]));
    }
    private void create(){creating=true;details=false;from=coordinates(screen.jobStart());to=coordinates(screen.jobEnd());screen.redraw();}
    private void submit(){
        try{screen.queueJob(point(from),point(to));creating=false;tab=0;job=new CompoundTag();screen.redraw();}
        catch(IllegalArgumentException ex){error=ex instanceof NumberFormatException?"坐标或净空不是有效数字":ex.getMessage();}
    }
    private void setSpeed(String speed){
        if(id()==null)return;var t=EditorNetwork.message("job");t.putString("Op","speed");t.putUUID("JobId",id());t.putString("Speed",speed);EditorNetwork.send(t);
    }
    private int right(){return Math.max(310,screen.logicalWidth()-326);}
    void controls(){
        int w=screen.logicalWidth(),r=right(),bw=(w-20)/5;
        screen.control(w-31,6,22,22,"×",false,()->{open=false;screen.returnToWorld();});
        for(int i=0;i<5;i++){int k=i;screen.control(10+i*bw,464,bw-5,30,tabs[i],i==tab,()->tab(k));}
        if(creating){
            screen.field(26,156,r-52,from,"起点 X Y Z").setResponder(v->from=v);
            screen.field(26,221,r-52,to,"终点 X Y Z").setResponder(v->to=v);
            screen.control(26,370,100,31,"排队规划",true,this::submit);
            screen.control(134,370,76,31,"返回",false,()->{creating=false;screen.redraw();});
        }else if(details){
            screen.control(23,397,70,25,"上一页",false,()->{page--;send("page",id());}).active=page>0;
            screen.control(100,397,70,25,"下一页",false,()->{page++;send("page",id());}).active=page+1<job.getInt("Pages");
            screen.control(177,397,78,25,"返回任务",false,()->{details=false;screen.redraw();});
        }else if(tab==1||tab==2||id()==null){
            screen.control(24,364,70,28,"上一任务",false,()->send("list",job.getUUID("Prev"))).active=job.hasUUID("Prev");
            screen.control(100,364,70,28,"下一任务",false,()->send("list",job.getUUID("Next"))).active=job.hasUUID("Next");
            if(id()!=null)screen.control(176,364,70,28,"查看任务",true,()->tab(0));
            if(tab!=2)screen.control(24,401,95,28,"新建任务",true,this::create);
        }else if(tab==0){
            int u=(r-36)/4;String phase=job.getString("Phase");boolean paused=job.getBoolean("Paused"),review=phase.equals("REVIEW");
            screen.control(22,372,u-4,30,review?"确认建造":paused?"继续":"暂停",review,()->send(review?"build":paused?"resume":"pause",id()))
                .active=review||Set.of("PLAN","BUILD","ROLLBACK").contains(phase);
            screen.control(22+u,372,u-4,30,"取消 / 回滚",false,()->send("cancel",id())).active=!phase.equals("CANCELLED");
            screen.control(22+u*2,372,u-4,30,"定位任务",true,()->{open=false;screen.locateJob(GraphStorage.point(job.getCompound("Start")));});
            screen.control(22+u*3,372,u-4,30,"查看影响范围",false,()->{details=true;page=0;send("page",id());screen.redraw();}).active=!phase.equals("PLAN");
            if(paused&&job.getInt("Built")==0)screen.control(r-115,411,97,24,"重新规划",false,()->send("reviewAgain",id()));
        }
        if(tab==0&&!details&&!creating&&id()!=null)ringImpact.controls(screen,25,205);
        if(id()!=null){
            String[] names={"流畅","均衡","快速"},speeds={"SMOOTH","BALANCED","FAST"};int b=(w-r-38)/3;
            for(int i=0;i<3;i++){String speed=speeds[i];screen.control(r+16+i*b,215,b-5,30,names[i],speed.equals(job.getString("Speed")),()->setSpeed(speed));}
        }
    }
    private static String phase(String p){return switch(p){case "PLAN"->"正在规划区块批次";case "REVIEW"->"完整规划已验证 · 待确认建造";case "BUILD"->"正在提交区块批次";case "ROLLBACK"->"正在回滚施工区段";case "DONE"->"施工完成";case "CANCELLED"->"已取消 / 回滚";default->"尚无任务";};}
    private static String seconds(long ms){return String.format(Locale.ROOT,"%.1f 秒",ms/1000.0);}
    private static void label(GuiGraphics g,String s,int x,int y,int color){EditorStyle.label(g,s,x,y,1.38f,color);}
    void draw(GuiGraphics g){
        int w=screen.logicalWidth(),r=right(),text=EditorStyle.TEXT,muted=EditorStyle.MUTED,cyan=EditorStyle.CYAN;
        g.fill(0,0,w,506,0xff25343c);g.fill(0,0,w,36,EditorStyle.PANEL);g.fill(0,453,w,506,EditorStyle.PANEL);
        EditorStyle.label(g,"SPLINE ROADS / 3.0.0",14,10,1.82f,text);label(g,"建造任务管理器",Math.min(274,w/3),11,text);
        EditorStyle.fitLabel(g,"施工状态 / 性能诊断",w-178,12,139,1.38f,cyan);
        EditorStyle.box(g,10,48,r-14,395,EditorStyle.PANEL,EditorStyle.LINE);EditorStyle.box(g,r+4,48,w-r-14,395,EditorStyle.PANEL,EditorStyle.LINE);
        label(g,"性能与施工模式",r+17,65,text);g.fill(r+16,93,w-22,94,EditorStyle.LINE);
        label(g,"总用时（实际） / 预计剩余",r+16,106,text);
        int total=job.getInt("Total"),count=job.getInt("Built"),planned=job.getInt("Planned");long elapsed=job.getLong("Elapsed");
        label(g,seconds(elapsed)+" / "+estimate(),r+16,137,muted);g.fill(r+16,165,w-22,166,EditorStyle.LINE);
        label(g,"优先缩短实际完成时间",r+16,180,cyan);
        label(g,String.format(Locale.ROOT,"%.1f 方块/秒   %d 区块",elapsed>0?1000.0*job.getLong("Writes")/elapsed:0,job.getInt("Chunks")),r+16,273,text);
        label(g,String.format(Locale.ROOT,"%.1f MSPT   %d 当前请求",job.getDouble("Mspt"),job.getInt("Tickets")),r+16,301,muted);
        label(g,"动态限制加载与提交并发",r+16,333,muted);
        String title=creating?"新建长距离任务":details?"影响范围与方块差量":tab==0&&id()!=null?"任务 "+(job.getInt("Index")+1)+" · 道路工程":tabs[tab];
        label(g,title,23,65,text);g.fill(23,93,r-14,94,EditorStyle.LINE);
        if(creating){
            label(g,"起点 X Y Z",26,126,muted);label(g,"终点 X Y Z",26,191,muted);label(g,"沿用当前横截面、净空及边界设置",26,265,muted);
        }else if(details){
            label(g,"预计改变 "+job.getInt("Count")+" 个方块",24,107,cyan);
            int y=140;for(var row:job.getList("Deltas",Tag.TAG_COMPOUND)){
                var d=(CompoundTag)row;var p=BlockPos.of(d.getLong("At"));String old=d.getString("From").replace("minecraft:",""),next=d.getString("To").replace("minecraft:","");
                EditorStyle.label(g,p.toShortString()+"   "+old+" → "+next,24,y,1.08f,text);y+=23;
            }
            label(g,"第 "+(page+1)+" / "+Math.max(1,job.getInt("Pages"))+" 页",24,354,muted);
        }else if(id()==null){label(g,"此处还没有施工任务",24,126,muted);}
        else if(tab==3){
            var ns=job.getLongArray("Timing");String[] stages={"规划","待确认","提交","回滚"};
            for(int i=0;i<Math.min(stages.length,ns.length);i++)label(g,stages[i]+"   "+String.format(Locale.ROOT,"%.2f ms",ns[i]/1e6),24,131+40*i,text);
        }else if(tab==4){label(g,"施工模式按任务保存",24,132,text);label(g,"高负载时每次仅申请一个新区块",24,175,muted);}
        else{
            String state=job.getString("Phase");label(g,(job.getBoolean("Paused")?"已暂停 · ":"")+phase(state),24,108,cyan);
            int n=state.equals("PLAN")?planned:count,length=r-49;g.fill(24,150,24+length,163,EditorStyle.FIELD);
            int percent=total==0?0:100*n/total;g.fill(24,150,24+length*percent/100,163,cyan);
            label(g,(state.equals("PLAN")?"已规划 ":"已提交 ")+n+" / "+total+"   "+percent+"%",24,180,text);
            if(job.contains("RingImpact"))ringImpact.draw(g,25,237);
else{
            int cells=Math.min(total,24),col=Math.max(2,length/12);
            for(int i=0;i<cells;i++){int x=24+i%12*col,y=219+i/12*33;g.fill(x,y,x+col-4,y+26,i*total<cells*n?0xff528c76:i*total<cells*(n+1)?0xff4495ae:EditorStyle.FIELD);}
            label(g,"已完成 / 施工中 / 等待区段",24,299,muted);
            }
            if(!state.equals("PLAN"))label(g,"建造前方块差量   "+job.getInt("Count"),24,334,text);
        }
        String notice=error.isEmpty()?job.getString("ErrorText"):error;
        if(!notice.isEmpty()){
            int width=r-49-(tab==0&&!details&&job.getBoolean("Paused")&&job.getInt("Built")==0?104:0);
            var lines=EditorStyle.font().split(net.minecraft.network.chat.Component.literal(notice),width);
            int end=details?392:creating?359:436;
            int visibleLines=Math.min(2,lines.size());
            for(int i=0;i<visibleLines;i++)g.drawString(EditorStyle.font(),lines.get(i),24,end-(visibleLines-i)*13,0xffffad80,false);
        }
        else if(job.contains("LaneSockets"))EditorStyle.label(g,job.getString("Text"),24,431,1f,cyan);
    }
    private String estimate(){
        int n=job.getInt("Built");if(job.getString("Phase").equals("DONE"))return seconds(0);if(n<1||!job.getString("Phase").equals("BUILD"))return "—";
        return seconds(job.getLong("Elapsed")*(job.getInt("Total")-n)/n);
    }
}
