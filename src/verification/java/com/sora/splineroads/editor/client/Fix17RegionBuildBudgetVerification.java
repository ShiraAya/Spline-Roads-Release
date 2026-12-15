package com.sora.splineroads.editor.client;

import com.sora.splineroads.graph.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/** Deterministic scheduling and the real Region membership-invalidation lifecycle. */
public final class Fix17RegionBuildBudgetVerification {
    private static int checks;
    private static void require(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private record Work(int id,long queued,double distance) {}

    private static void deadline(){
        var now=new AtomicLong();var budget=new RegionBuildBudget(4_000_000L,now::get);
        budget.begin();now.set(7_000_000L);
        require(budget.admit(),"Geometry preparation exhausting the allowance must still admit one complete build");
        require(!budget.admit(),"An over-budget first build prevents a second expensive build in the same pass");
        require(budget.builds()==1,"Rejected work does not count as a completed scheduling slot");
        budget.begin();now.addAndGet(500_000L);require(budget.admit(),"Fresh pass resets the guaranteed slot");
        now.addAndGet(2_000_000L);require(budget.admit(),"Several small complete builds may share one allowance");
        now.addAndGet(1_500_000L);require(!budget.admit(),"The exact deadline closes further admissions");
        require(budget.elapsed()==4_000_000L,"The deadline includes preparation and every admitted upload");
        var zero=new RegionBuildBudget(0,now::get);zero.begin();
        require(zero.admit()&&!zero.admit(),"Zero allowance still makes one build of progress and then stops");
        // Use the same admission-and-advance operation as queueWorldRegions.
        // Merely admitting an expired region used to leave its cold mesh idle
        // behind a second time check in the render loop on every frame.
        int[] steps={0};
        for(int frame=0;frame<6;frame++){
            budget.begin();now.addAndGet(7_000_000L);
            require(budget.advance(()->steps[0]++),"Expired preparation must still advance its first cold region");
            require(!budget.advance(()->steps[0]++),"The forced step must not admit a second region after the deadline");
        }
        require(steps[0]==6,"An always-expired scene failed to make forward progress on every frame");
        boolean rejected=false;try{new RegionBuildBudget(-1,now::get);}catch(IllegalArgumentException expected){rejected=true;}
        require(rejected,"Negative deadlines are invalid");
    }
    private static void priority(){
        require(RegionBuildBudget.compare(1,1,4,1,400)<0,"Fresh visible regions prefer the near camera geometry");
        require(RegionBuildBudget.compare(9,1,400,9,0)<0,"An aged distant region wins over newly arriving near work");
        require(RegionBuildBudget.compare(20,1,400,2,0)<0,"Aged work uses queue order so new arrivals cannot overtake it forever");
        var waiting=new ArrayList<Work>();for(int i=0;i<5;i++)waiting.add(new Work(i,1,1000+i));
        var completed=new HashMap<Integer,Long>();var now=new AtomicLong();var budget=new RegionBuildBudget(0,now::get);
        for(long frame=1;frame<=30;frame++){
            waiting.add(new Work(1000+(int)frame,frame,0));long current=frame;
            waiting.sort((a,b)->RegionBuildBudget.compare(current,a.queued(),a.distance(),b.queued(),b.distance()));
            budget.begin();int count=0;
            for(var work:List.copyOf(waiting)){
                if(!budget.admit())break;waiting.remove(work);completed.put(work.id(),frame);count++;
            }
            require(count==1,"Continuous load remains bounded to one complete build when the budget is spent");
        }
        for(int i=0;i<5;i++)require(completed.containsKey(i)&&completed.get(i)<=RegionBuildBudget.PRIORITY_WAIT_FRAMES+5,
                "All original far work completes despite an unending stream of closer arrivals");
        require(completed.get(1001)==1,"Fairness does not prevent the nearest fresh road from rendering first");
    }
    private static void waitingForAnotherRegion(){
        var waiting=new ArrayList<Integer>(List.of(0,1));long[] attempted={0,0};
        boolean[] slotReleased={false},completed={false,false};
        var now=new AtomicLong();var budget=new RegionBuildBudget(0,now::get);
        for(long frame=20;frame<=22;frame++){
            long current=frame;
            waiting.sort((a,b)->RegionBuildBudget.compare(current,1+a,attempted[a],100+a,1+b,attempted[b],100+b));
            budget.begin();
            for(int id:List.copyOf(waiting))if(!budget.advance(()->{
                attempted[id]=current;
                if(id==1){slotReleased[0]=true;completed[1]=true;waiting.remove(Integer.valueOf(id));}
                else if(slotReleased[0]){completed[0]=true;waiting.remove(Integer.valueOf(id));}
            }))break;
        }
        require(completed[0]&&completed[1],"The oldest region monopolized expired frames while a later upload held its required buffer slot");
        require(attempted[1]==21&&attempted[0]==22,"Old resumable jobs must rotate between actual attempts before retrying blocked work");
    }
    private static void membership(){
        var a=new RoadGraph.Node(new UUID(17,1),new Point3(0,64,0));
        var b=new RoadGraph.Node(new UUID(17,2),new Point3(0,64,12));var line=RoadCurve.line(a.position(),b.position());
        var segment=new RoadGraph.Segment(a,b,new RoadGraph.Edge(new UUID(17,3),new UUID(17,4),a.id(),b.id(),line.out(),line.in(),CrossSection.TWO_LANE,5));
        var region=new CityEditor.Region();region.members.put(segment.edge().id(),new CityEditor.Surface(segment,segment.ribbon(),1));
        region.buildQueuedAt=17;region.buildAttemptFrame=19;region.refreshPending=true;region.update();
        require(region.buildQueuedAt==17,"Membership updates preserve waiting age until the visible build completes");
        require(region.buildAttemptFrame==19,"Membership updates must preserve fairness against other unfinished regions");
        require(!region.refreshPending&&region.mesh==null&&region.markings==null,"Membership edits discard the old renderable state instead of keeping a stale refresh fallback");
        require(region.needsBuild()&&region.bounds!=null,"An updated nonempty region requests a complete cold build");
        region.buildQueuedAt=17;region.update();require(region.buildQueuedAt==17,"Repeated incoming topology does not reset a starving region's age");
        region.members.clear();region.update();
        require(region.buildQueuedAt==0&&region.bounds==null,"Disappearing regions release their queue position and visibility bounds");
        region.buildQueuedAt=23;region.refreshPending=true;region.close();
        require(region.buildQueuedAt==0&&!region.refreshPending,"World/resource disposal clears queued refresh state");
    }
    public static int run(){checks=0;deadline();priority();waitingForAnotherRegion();membership();return checks;}
    public static void main(String[] args){System.out.println("PASS region build budget: "+run()+" checks");}
}
