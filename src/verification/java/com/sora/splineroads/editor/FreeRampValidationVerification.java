package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Exact full-scan parity for the validation broad phase and deterministic preview queue ordering.
 * Runtime latency is measured separately by FreeRampValidationTimingTests in a real level. */
public final class FreeRampValidationVerification {
    private static int checks;
    public static void main(String[] args)throws Exception{run();}
    public static int run()throws Exception{
        checks=0;candidateParity();exceptionalFaces();sparseWork();latestInput();mutationBarrier();activeCancellation();
        System.out.println("FreeRampValidationVerification: "+checks+" checks passed");return checks;
    }
    private static void check(boolean yes,String why){checks++;if(!yes)throw new AssertionError(why);}
    private static RoadEnvelope.Deck face(double x,double z,double dx,double dz,double y,double tilt,int strip){
        return new RoadEnvelope.Deck(new Point3(x,y,z),new Point3(x+dx,y+tilt,z),new Point3(x,y-tilt,z+dz),5,strip);
    }
    private static void compare(List<RoadEnvelope.Deck> faces,List<RoadEnvelope.Deck> probes,String context){
        var index=new ClearanceCandidates(faces);var positions=new BitSet();
        for(var probe:probes){
            index.collect(probe,positions);var expected=new ArrayList<Map.Entry<Integer,RoadEnvelope.Violation>>();
            var actual=new ArrayList<Map.Entry<Integer,RoadEnvelope.Violation>>();
            for(int i=0;i<faces.size();i++){
                var result=RoadEnvelope.check(probe,faces.get(i));checks++;
                if(result!=null){
                    if(!positions.get(i))throw new AssertionError("broad phase omitted an exact contact: "+context+" / "+i+" / "+result);
                    expected.add(Map.entry(i,result));
                }
            }
            for(int i=positions.nextSetBit(0);i>=0;i=positions.nextSetBit(i+1)){
                var result=RoadEnvelope.check(probe,faces.get(i));if(result!=null)actual.add(Map.entry(i,result));
            }
            check(actual.equals(expected),"candidate order or exact violation changed: "+context);
        }
    }
    private static void candidateParity(){
        var random=new Random(300303);
        for(double offset:new double[]{0,-1024.001,8,29999000.5,-29999000.5}){
            var faces=new ArrayList<RoadEnvelope.Deck>();
            for(int i=0;i<160;i++){
                double x=offset+random.nextDouble()*112-56,z=offset+random.nextDouble()*112-56;
                double dx=.02+random.nextDouble()*24,dz=.02+random.nextDouble()*24,y=56+random.nextInt(3)*5.35;
                var face=face(x,z,dx,dz,y,random.nextDouble()*.12-.06,i);
                if(i%13==0)face=face.withContact(RoadEnvelope.Contact.SIDEWALK);
                if(i%17==0)face=face.asPier();faces.add(face);
            }
            var probes=new ArrayList<>(faces.subList(0,40));
            for(int i=0;i<60;i++)probes.add(face(offset+random.nextDouble()*128-64,offset+random.nextDouble()*128-64,
                    .001+random.nextDouble()*30,.001+random.nextDouble()*30,56+random.nextDouble()*14,random.nextDouble()*.2-.1,i));
            compare(faces,probes,"offset="+offset);
        }
    }
    private static void exceptionalFaces(){
        var faces=new ArrayList<RoadEnvelope.Deck>();
        for(int i=0;i<170;i++)faces.add(face(-4096+i*.01,-4096,8192,8192,66.4+i%2*5.35,0,i));
        for(double offset:new double[]{-8,0,8,29999000,-29999000}){
            var shared=face(offset,offset,1e-4,8,66.4,0,200);faces.add(shared);faces.add(shared);
            faces.add(face(offset-1e-9,offset,1e-4,8,71.749999999,0,201));
            faces.add(face(offset,offset,0,4,66.4,0,202));
        }
        compare(faces,faces.subList(170,faces.size()),"wide fallback, duplicates, thin faces and cell boundaries");
        var shared=faces.get(170);var index=new ClearanceCandidates(faces);var found=new BitSet();index.collect(shared,found);
        check(found.get(170)&&found.get(171),"identical face occurrences collapsed");
    }
    private static void sparseWork(){
        var faces=new ArrayList<RoadEnvelope.Deck>();
        for(int i=0;i<1024;i++)faces.add(face(i*16,0,2,2,56,0,i));
        var index=new ClearanceCandidates(faces);var found=new BitSet();long work=0;
        for(var probe:faces){index.collect(probe,found);work+=found.cardinality();}
        check(work==faces.size(),"local road faces should not scan disconnected road faces: "+work);
        compare(faces,faces.subList(500,512),"sparse native-road faces");
    }
    private static void latestInput(){
        var queue=new LatestPreviewWork();var owner=new UUID(3003,1);var other=new UUID(3003,2);
        var pending=new ArrayList<LatestPreviewWork.Ticket>();var ran=new ArrayList<Integer>();
        for(int i=0;i<100;i++)pending.add(queue.offer(owner,new UUID(3003,100+i)));
        var independent=queue.offer(other,new UUID(3003,999));
        for(int i=0;i<pending.size();i++){int number=i;queue.run(pending.get(i),()->ran.add(number));}
        queue.run(independent,()->ran.add(100));check(ran.equals(List.of(99,100)),"obsolete requests consumed queued work or another owner was cancelled");
        var next=queue.offer(owner,new UUID(3003,1000));queue.cancel(owner,pending.get(99).draft);
        check(next.current(),"cancel of an older draft retired the newer input");
        queue.cancel(owner,next.draft);check(!queue.run(next,()->{throw new AssertionError("cancelled preview ran");}),"matching cancellation did not retire work");
        queue.clear();check(!independent.current(),"clear leaked an owner's outstanding preview");
    }
    private static void mutationBarrier(){
        var queue=new LatestPreviewWork();var owner=new UUID(3003,3);var ran=new ArrayList<String>();
        var before=queue.offer(owner,new UUID(3003,300));queue.seal(owner);
        var after=queue.offer(owner,new UUID(3003,301));
        queue.run(before,()->ran.add("before"));ran.add("commit");queue.run(after,()->ran.add("after"));
        check(ran.equals(List.of("before","commit","after")),"later preview jumped across an accepted mutation");
        queue.offer(owner,new UUID(3003,302));check(before.current(),"sealed accepted input was cancelled retrospectively");
        queue.clear();
    }
    private static void activeCancellation()throws Exception{
        var queue=new LatestPreviewWork();var owner=new UUID(3003,4);var old=queue.offer(owner,new UUID(3003,400));
        var began=new CountDownLatch(1);var proceed=new CountDownLatch(1);var afterCheck=new AtomicBoolean();
        var executor=Executors.newSingleThreadExecutor();
        try{
            var active=executor.submit(()->queue.run(old,()->{
                began.countDown();
                try{if(!proceed.await(2,TimeUnit.SECONDS))throw new AssertionError("cancellation fixture did not resume");}
                catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new AssertionError(interrupted);}
                LatestPreviewWork.check();afterCheck.set(true);
            }));
            check(began.await(2,TimeUnit.SECONDS),"preview did not start");
            var fresh=queue.offer(owner,new UUID(3003,401));proceed.countDown();
            check(!active.get(2,TimeUnit.SECONDS)&&!afterCheck.get(),"retired active preview continued into the next expensive stage");
            check(executor.submit(()->queue.run(fresh,LatestPreviewWork::check)).get(2,TimeUnit.SECONDS),"cancelled scope leaked into next request");
            LatestPreviewWork.check();check(true,"caller scope remains independent");
        }finally{proceed.countDown();executor.shutdownNow();queue.clear();}
    }
    private FreeRampValidationVerification(){}
}
