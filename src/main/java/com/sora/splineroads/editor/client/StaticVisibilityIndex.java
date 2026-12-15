package com.sora.splineroads.editor.client;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import net.minecraft.world.phys.AABB;

/** A stable bounds hierarchy for a convex frustum; camera and lighting changes do not rebuild it. */
final class StaticVisibilityIndex<T> {
    private static final int LEAF_SIZE=4,LINEAR_LIMIT=16;
    private static final AABB[] NO_CORNERS={};
    private record Entry<T>(T value,AABB bounds){}
    private static final class Node {
        final AABB bounds;
        final int start,end;
        final Node left,right;
        Node(AABB bounds,int start,int end,Node left,Node right){
            this.bounds=bounds;this.start=start;this.end=end;this.left=left;this.right=right;
        }
    }
    private List<Entry<T>> entries=List.of();
    private Node root;
    private AABB[] rootCorners=NO_CORNERS;
    private boolean dirty=true;
    private long rebuilds;

    void invalidate(){dirty=true;}
    void clear(){entries=List.of();root=null;rootCorners=NO_CORNERS;dirty=true;}
    long rebuilds(){return rebuilds;}
    /** Build from an immutable membership snapshot before publishing it. */
    void prepare(Collection<T> values,Function<T,AABB> bounds){rebuild(values,bounds);}

    /** Visits every visible value once, summing the visitor's counts without short-circuiting. */
    int visit(Collection<T> values,Function<T,AABB> bounds,Predicate<AABB> visible,ToIntFunction<T> visitor){
        if(dirty)rebuild(values,bounds);
        var snapshot=entries;
        if(snapshot.size()<=LINEAR_LIMIT)return leaves(snapshot,0,snapshot.size(),visible,visitor);
        var tree=root;var corners=rootCorners;
        if(tree==null||!visible.test(tree.bounds))return 0;
        // A convex frustum containing all eight corners contains every member.
        // This keeps a zoomed-out whole-city view from testing extra tree nodes.
        boolean contained=true;
        for(int i=0;i<corners.length;i++)if(!visible.test(corners[i])){contained=false;break;}
        if(contained){
            int count=0;
            for(int i=0;i<snapshot.size();i++)count+=visitor.applyAsInt(snapshot.get(i).value);
            return count;
        }
        return visit(tree,snapshot,visible,visitor,true);
    }
    private void rebuild(Collection<T> values,Function<T,AABB> bounds){
        var next=new ArrayList<Entry<T>>(values.size());
        for(var value:values){var box=bounds.apply(value);if(box!=null)next.add(new Entry<>(value,box));}
        var tree=next.isEmpty()?null:build(next,0,next.size());
        entries=List.copyOf(next);root=tree;rootCorners=tree==null?NO_CORNERS:corners(tree.bounds);dirty=false;rebuilds++;
    }
    private static AABB[] corners(AABB box){
        var result=new AABB[8];
        for(int i=0;i<8;i++){
            double x=(i&1)==0?box.minX:box.maxX,y=(i&2)==0?box.minY:box.maxY,z=(i&4)==0?box.minZ:box.maxZ;
            result[i]=new AABB(x,y,z,x,y,z);
        }
        return result;
    }
    private Node build(List<Entry<T>> data,int start,int end){
        var box=data.get(start).bounds;
        for(int i=start+1;i<end;i++)box=box.minmax(data.get(i).bounds);
        if(end-start<=LEAF_SIZE)return new Node(box,start,end,null,null);
        double x=box.maxX-box.minX,y=box.maxY-box.minY,z=box.maxZ-box.minZ;
        int axis=x>=y&&x>=z?0:y>=z?1:2;
        data.subList(start,end).sort(Comparator.comparingDouble(entry->center(entry.bounds,axis)));
        int middle=(start+end)>>>1;
        return new Node(box,start,end,build(data,start,middle),build(data,middle,end));
    }
    private static double center(AABB box,int axis){
        return switch(axis){case 0->(box.minX+box.maxX)*.5;case 1->(box.minY+box.maxY)*.5;default->(box.minZ+box.maxZ)*.5;};
    }
    private int visit(Node node,List<Entry<T>> snapshot,Predicate<AABB> visible,ToIntFunction<T> visitor,boolean tested){
        if(node==null||!tested&&!visible.test(node.bounds))return 0;
        if(node.left==null){
            if(node.end-node.start==1)return visitor.applyAsInt(snapshot.get(node.start).value);
            return leaves(snapshot,node.start,node.end,visible,visitor);
        }
        // The parent is the union of actual bounds, not the nominal region grid:
        // a long bridge or moved junction sign remains eligible outside its cell.
        return visit(node.left,snapshot,visible,visitor,false)+visit(node.right,snapshot,visible,visitor,false);
    }
    private int leaves(List<Entry<T>> snapshot,int start,int end,Predicate<AABB> visible,ToIntFunction<T> visitor){
        int count=0;
        for(int i=start;i<end;i++){
            var entry=snapshot.get(i);
            if(visible.test(entry.bounds))count+=visitor.applyAsInt(entry.value);
        }
        return count;
    }
}
