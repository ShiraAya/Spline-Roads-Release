package com.sora.splineroads.editor.client;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Exercises the actual editor executor while a preview worker is occupied. */
public final class TemplatePreviewExecutorVerification {
    private static final AtomicInteger checks=new AtomicInteger();
    private static void check(boolean value,String message){checks.incrementAndGet();if(!value)throw new AssertionError(message);}
    private static void await(CountDownLatch latch,String message)throws InterruptedException{
        check(latch.await(5,TimeUnit.SECONDS),message);
    }
    public static void main(String[] args)throws Exception{
        net.minecraft.SharedConstants.tryDetectVersion();
        var executor=EditorScreen.newTemplatePreviewExecutor();
        var started=new CountDownLatch(1);var release=new CountDownLatch(1);
        var cleanup=new AtomicInteger();var active=new AtomicInteger();var maximum=new AtomicInteger();
        var worker=new AtomicReference<Thread>();var interrupted=new AtomicBoolean();
        var executions=new ArrayList<Integer>();var pending=new ArrayList<FutureTask<Void>>();
        var blocker=new FutureTask<Void>(()->{
            worker.set(Thread.currentThread());maximum.accumulateAndGet(active.incrementAndGet(),Math::max);started.countDown();
            try{release.await();}
            catch(InterruptedException cancelled){interrupted.set(true);Thread.currentThread().interrupt();}
            finally{active.decrementAndGet();cleanup.incrementAndGet();}
            return null;
        });
        try{
            executor.execute(blocker);await(started,"dedicated preview task did not start");
            check(worker.get()!=Thread.currentThread(),"preview ran on its caller");
            check(worker.get().getName().equals("SplineRoads-template-preview"),"preview did not use its dedicated named worker");
            check(worker.get().isDaemon(),"preview worker can keep a closed game alive");
            check(executor.getCorePoolSize()==1&&executor.getMaximumPoolSize()==1,"preview execution is not bounded to one worker");
            check(executor.getQueue().remainingCapacity()==1,"preview waiting queue is not bounded to one snapshot");
            check(executor.allowsCoreThreadTimeOut(),"idle preview worker never retires");

            // A real vanilla worker must still execute while preview geometry is blocked.
            var vanilla=new CompletableFuture<Thread>();
            net.minecraft.Util.backgroundExecutor().execute(()->vanilla.complete(Thread.currentThread()));
            var vanillaWorker=vanilla.get(5,TimeUnit.SECONDS);
            check(vanillaWorker!=worker.get(),"template preview shares Minecraft's generation/lighting worker");
            check(!blocker.isDone(),"isolation check did not overlap an occupied preview worker");

            // Rapid screen/request replacement must retain only the newest waiting task.
            // Exercise the actual full-queue policy, including a predecessor from another screen.
            for(int i=0;i<64;i++){
                int generation=i;
                var next=new FutureTask<Void>(()->{
                    maximum.accumulateAndGet(active.incrementAndGet(),Math::max);
                    try{
                        check(!Thread.currentThread().isInterrupted(),"cancelled preview leaked its interrupt into the replacement");
                        executions.add(generation);
                    }finally{active.decrementAndGet();}
                    return null;
                });
                pending.add(next);executor.execute(next);
                check(executor.getQueue().size()==1,"obsolete previews accumulated in the waiting queue");
                if(i>0)check(pending.get(i-1).isCancelled(),"superseded waiting future was silently abandoned without cancellation");
            }
            check(executions.isEmpty(),"queued preview ran concurrently with the current worker");
            check(blocker.cancel(true),"running preview future could not be cancelled");
            pending.get(pending.size()-1).get(5,TimeUnit.SECONDS);
            check(interrupted.get(),"FutureTask cancellation did not reach the actual preview worker");
            check(cleanup.get()==1,"cancelled worker did not finish its owned-resource cleanup exactly once");
            check(executions.equals(List.of(63)),"an obsolete queued preview was executed: "+executions);
            check(maximum.get()==1&&executor.getLargestPoolSize()==1,"screen replacement created parallel preview workers");
            check(executor.getQueue().isEmpty(),"completed preview retained queued work");

        }finally{
            release.countDown();blocker.cancel(true);pending.forEach(task->task.cancel(true));executor.shutdownNow();
            check(executor.awaitTermination(5,TimeUnit.SECONDS),"verification left a preview worker running");
        }
        System.out.println("TEMPLATE_PREVIEW_EXECUTOR_PASS checks="+checks.get()+" replacements=64 workers=1 pending=1 vanillaPoolIndependent=true cancellationCleanup=true latestOnly=true");
    }
    private TemplatePreviewExecutorVerification(){}
}
