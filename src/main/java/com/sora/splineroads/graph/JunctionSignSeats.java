package com.sora.splineroads.graph;

import java.util.*;

/** A planted support belongs to a carriageway, rather than an assumed symmetric road centre. */
final class JunctionSignSeats {
    record Seat(double lateral,double height,double width,boolean median) {}
    static List<Seat> preferred(CrossSection profile,CrossSection.Flow incoming){
        var bands=profile.bands();
        var separators=new ArrayList<Seat>();var medians=new ArrayList<Seat>();
        double x=-profile.width()/2;
        for(int i=0;i<bands.size();i++){
            var band=bands.get(i);double center=x+band.width()/2;x+=band.width();
            if(band.kind()!=CrossSection.Kind.PLANTING||band.width()<=.4)continue;
            var a=traffic(bands,i,-1);var b=traffic(bands,i,1);
            if(a==null||b==null)continue;
            boolean separatesCycle=motor(a)&&a.direction().permits(incoming)&&b.kind()==CrossSection.Kind.CYCLE
                    ||motor(b)&&b.direction().permits(incoming)&&a.kind()==CrossSection.Kind.CYCLE;
            boolean central=motor(a)&&motor(b)&&a.direction()!=CrossSection.Flow.NONE&&b.direction()!=CrossSection.Flow.NONE
                    &&a.direction()!=b.direction()&&(a.direction().permits(incoming)||b.direction().permits(incoming));
            var seat=new Seat(center,band.height()+.4,band.width(),central);
            if(separatesCycle)separators.add(new Seat(center,seat.height(),seat.width(),false));
            else if(central)medians.add(seat);
        }
        double center=LaneTapers.lanes(profile).stream().filter(l->l.flow().permits(incoming)).mapToDouble(LaneTapers.Lane::center).average().orElse(0);
        Comparator<Seat> nearest=Comparator.comparingDouble(s->Math.abs(s.lateral()-center));
        separators.sort(nearest);medians.sort(nearest);separators.addAll(medians);
        return List.copyOf(separators);
    }
    private static CrossSection.Band traffic(List<CrossSection.Band> bands,int index,int step){
        for(int i=index+step;i>=0&&i<bands.size();i+=step){
            var b=bands.get(i);
            if(motor(b)||b.kind()==CrossSection.Kind.CYCLE)return b;
            if(b.kind()==CrossSection.Kind.WALK||b.kind()==CrossSection.Kind.PLANTING)return null;
        }
        return null;
    }
    private static boolean motor(CrossSection.Band b){return b.kind()==CrossSection.Kind.MOTOR||b.kind()==CrossSection.Kind.BUS;}
    private JunctionSignSeats(){}
}
