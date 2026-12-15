package com.sora.splineroads.graph;

import java.nio.file.*;
import java.util.*;

/** Exact artwork, service combinations, rigid pose, and independent text contracts. */
public final class AdvanceSignVerification {
    private static int checks;
    private static void require(boolean value,String note){checks++;if(!value)throw new AssertionError(note);}
    private static CrossSection section(){return StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("o6_green")).findFirst().orElseThrow();}
    private static RoadRibbon path(){return RoadRibbon.fromPoints(List.of(new Point3(0,64,80),new Point3(0,64,-80)));}
    private static Gantries.Gantry sign(Gantries.Kind kind,AdvanceSigns.Options options){return new Gantries.Gantry(new UUID(0,7),new Point3(0,64,0),5.6,kind,false,"服务区名称","Service Area",128).withAdvance(options);}
    private static void artwork(AdvanceSigns.Artwork art){
        require(!art.triangles().isEmpty(),"Sign contains actual printable triangles");
        for(var t:art.triangles()){
            require((t.b().x()-t.a().x())*(t.c().y()-t.a().y())-(t.b().y()-t.a().y())*(t.c().x()-t.a().x())>1e-12,"Every icon triangle has a positive area");
            for(var p:List.of(t.a(),t.b(),t.c()))require(p.x()>-art.width()/2+.04&&p.x()<art.width()/2-.04&&p.y()>.04&&p.y()<art.height()-.04,"Artwork stays inside its white border");
        }
        for(var word:art.words())require(word.width()>0&&Math.abs(word.x())+word.width()/2<art.width()/2-.04,"Text boxes fit independently inside the plate");
    }
    private static void posed(Gantries.Gantry sign){
        var path=path();var profile=section();var pose=new FacilityTransform.Pose(new Point3(9,2,-11),7);
        var plain=Gantries.symbols(sign,path,profile);var moved=Gantries.symbols(sign.withPose(pose),path,profile);
        require(plain.size()==moved.size(),"Moving and rotating retains all symbols");
        for(int i=0;i<plain.size();i++)require(moved.get(i).a().distance(FacilityTransform.around(plain.get(i).a(),sign.anchor(),pose.rotation(),pose.offset()))<1e-8,"Artwork follows the same rigid placement as the physical board");
        var parts=Gantries.frameParts(sign,path,profile,false);
        double boardWidth=parts.stream().filter(p->p.surface()==RoadFixtures.Surface.SIGN_METAL&&Math.abs(p.height()-AdvanceSigns.height(sign.kind()))<1e-8).mapToDouble(p->p.a().distance(p.b())).max().orElseThrow();
        require(Math.abs(boardWidth-AdvanceSigns.width(sign.kind(),sign.advance()))<1e-8,"Physical board uses service-dependent artwork width");
        for(var operation:List.of(sign.withPose(pose),sign.translate(new Point3(1,0,2),false),sign.translate(new Point3(1,0,2),true),sign.withRoutes(List.of(GuideSigns.THROUGH)),sign.withLegends(Map.of()),Gantries.visibility(sign,true)))
            require(operation.advance().equals(sign.advance()),"Placement, copied roads, hidden signs and text edits retain payment/services");
    }
    private static void mounting(){
        var path=path();var profile=section();
        for(var kind:List.of(Gantries.Kind.SIGN,Gantries.Kind.SPEED,Gantries.Kind.TOLL_ADVANCE,Gantries.Kind.SERVICE_AREA))
            for(double clearance:new TreeSet<>(List.of(5.6,Gantries.defaultClearance(kind))))for(boolean reverse:List.of(false,true)){
                var g=new Gantries.Gantry(UUID.randomUUID(),new Point3(0,64,0),clearance,kind,reverse,"服务区名称","Service Area",128);
                var parts=Gantries.frameParts(g,path,profile,false);
                double height=AdvanceSigns.kind(kind)?AdvanceSigns.height(kind):kind==Gantries.Kind.SPEED?2.65:3.4;
                double bottom=64+g.clearance();
                var plates=parts.stream().filter(p->p.surface()==RoadFixtures.Surface.SIGN_BOARD&&Math.abs(p.height()-height)<1e-8).toList();
                require(!plates.isEmpty()&&plates.stream().allMatch(p->Math.abs(p.a().y()-bottom)<1e-8&&Math.abs(p.b().y()-bottom)<1e-8),
                    "New and existing sign plates retain actual configured bottom clearance in both directions");
                var lower=parts.stream().filter(p->p.surface()==RoadFixtures.Surface.SIGN_METAL&&Math.abs(p.width()-.45)<1e-8
                    &&Math.abs(p.height()-.45)<1e-8&&p.a().distance(p.b())>profile.width()*.75).findFirst().orElseThrow();
                var upper=parts.stream().filter(p->p.surface()==RoadFixtures.Surface.SIGN_METAL&&Math.abs(p.width()-.45)<1e-8
                    &&Math.abs(p.height()-.30)<1e-8&&p.a().distance(p.b())>profile.width()*.75).findFirst().orElseThrow();
                require(Math.abs(lower.a().y()-bottom-1.50)<1e-8&&Math.abs(upper.a().y()-bottom-2.20)<1e-8,
                    "Tall advance plates share ordinary sign rails, instead of lifting the frame by artwork height");
                require(parts.stream().filter(p->p.surface()==RoadFixtures.Surface.SIGN_METAL&&p.a().equals(p.b())&&Math.abs(p.width()-.65)<1e-8)
                    .allMatch(p->Math.abs(p.a().y()+p.height()-bottom-2.40)<1e-8),"New plates do not add unnecessary height to support columns");
                if(!AdvanceSigns.kind(kind))continue;
                for(var face:Gantries.symbols(g,path,profile))for(var point:List.of(face.a(),face.b(),face.c()))
                    require(point.y()>bottom&&point.y()<bottom+height,"Printed artwork uses the same plate-bottom datum as physical clearance");
                for(var word:Gantries.inscriptions(g,path,profile))require(word.center().y()-word.height()/2>bottom
                    &&word.center().y()+word.height()/2<bottom+height,"Text remains inside the mounted plate after rail correction");
                var brackets=parts.stream().filter(p->p.color()==0xff697c82&&Math.abs(p.width()-.12)<1e-8
                    &&Math.abs(p.height()-.10)<1e-8&&Math.abs(p.a().y()-p.b().y())<1e-8).toList();
                require(brackets.size()==2,"Advance plates use two physical rear mounting brackets");
                for(var rail:List.of(lower,upper))require(brackets.stream().anyMatch(p->p.a().y()>=rail.a().y()
                    &&p.a().y()+p.height()<=rail.a().y()+rail.height()),"Each rear bracket actually meets its horizontal mounting rail");
            }
    }
    public static void main(String[] args)throws Exception{
        for(var kind:Gantries.Kind.values())require(Gantries.defaultClearance(kind)==(AdvanceSigns.kind(kind)?7.0:5.6),
            "New advance signs suggest 7 m actual clearance while existing sign-family defaults remain 5.6 m");
        mounting();
        for(var payment:AdvanceSigns.Payment.values()){
            var options=AdvanceSigns.Options.DEFAULT.withPayment(payment).withDistance("750 m");
            var art=AdvanceSigns.artwork(Gantries.Kind.TOLL_ADVANCE,options,"","");artwork(art);posed(sign(Gantries.Kind.TOLL_ADVANCE,options));
            require(art.words().stream().anyMatch(w->w.text().equals("750 m")),"Toll distance is editable and displayed verbatim");
            require(art.words().stream().anyMatch(w->w.text().equals("ETC"))==(payment!=AdvanceSigns.Payment.MANUAL),"Only requested ETC mode shows the ETC word");
            if(payment!=AdvanceSigns.Payment.BOTH){
                var black=art.triangles().stream().filter(t->t.color()==AdvanceSigns.BLACK).flatMap(t->java.util.stream.Stream.of(t.a(),t.b(),t.c())).toList();
                double min=black.stream().mapToDouble(AdvanceSigns.Vertex::x).min().orElseThrow(),max=black.stream().mapToDouble(AdvanceSigns.Vertex::x).max().orElseThrow();
                require(Math.abs((min+max)/2)<.001,"A single payment pictogram is centered on the full plate");
            }
        }
        for(int mask=0;mask<16;mask++)for(boolean left:List.of(false,true)){
            var options=new AdvanceSigns.Options(AdvanceSigns.Payment.BOTH,"1 km",mask,left);
            var art=AdvanceSigns.artwork(Gantries.Kind.SERVICE_AREA,options,"富士川","Fujikawa");artwork(art);posed(sign(Gantries.Kind.SERVICE_AREA,options));
            require(options.iconCount()==1+Integer.bitCount(mask),"Parking is always present, optional services are independent");
            for(var service:AdvanceSigns.Service.values())if(!options.has(service))require(AdvanceSigns.width(Gantries.Kind.SERVICE_AREA,options.toggle(service))>art.width(),"Each additional selected service lengthens the actual board");
            var main=art.words().stream().filter(w->w.text().equals("富士川")).findFirst().orElseThrow();
            var sub=art.words().stream().filter(w->w.text().equals("Fujikawa")).findFirst().orElseThrow();
            require(main.x()==sub.x()&&main.y()>sub.y()&&(left?main.x()>0:main.x()<0),"Bilingual fields are stacked opposite the traffic-side arrow");
            var emptyMain=sign(Gantries.Kind.SERVICE_AREA,options);
            emptyMain=SignText.update(emptyMain,Map.of("main","","sub","Independent subtitle"));
            var inscriptions=Gantries.inscriptions(emptyMain,path(),section());
            require(inscriptions.size()==1&&inscriptions.get(0).text().equals("Independent subtitle"),"Clearing main text does not clear its independent subtitle");
        }
        var toll=sign(Gantries.Kind.TOLL_ADVANCE,AdvanceSigns.Options.DEFAULT);
        var changed=SignText.update(toll,Map.of("distance","500 m"));
        require(changed.advance().distance().equals("500 m")&&changed.advance().payment()==AdvanceSigns.Payment.BOTH,"Quick text editing updates distance without payment changes");
        var a=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,64,80));var b=new RoadGraph.Node(UUID.randomUUID(),new Point3(0,64,-80));var curve=RoadCurve.line(a.position(),b.position());
        var road=new RoadGraph.Segment(a,b,new RoadGraph.Edge(UUID.randomUUID(),UUID.randomUUID(),a.id(),b.id(),curve.out(),curve.in(),section(),5,RoadGraph.Structure.GROUND).withGantries(List.of(toll)));
        var edited=new RoadGraph.Segment(a,b,road.edge().withGantries(List.of(changed)));
        require(SignText.sameGeometry(road,edited),"Changing the preview distance retains exact installed geometry");
        require(SignText.overlay(road,edited).edge().gantries().get(0).advance().distance().equals("500 m"),"Text-only presentation cache refreshes editable distance");
        var otherPayment=new RoadGraph.Segment(a,b,road.edge().withGantries(List.of(changed.withAdvance(changed.advance().withPayment(AdvanceSigns.Payment.MANUAL)))));
        require(!SignText.sameGeometry(road,otherPayment),"A pictogram change cannot bypass geometry invalidation through the text-only path");
        if(args.length>0){
            var out=Path.of(args[0]);Files.createDirectories(out);
            for(var payment:AdvanceSigns.Payment.values())svg(out.resolve("toll-"+payment.name().toLowerCase(Locale.ROOT)+".svg"),AdvanceSigns.artwork(Gantries.Kind.TOLL_ADVANCE,AdvanceSigns.Options.DEFAULT.withPayment(payment),"",""));
            for(int mask:new int[]{0,4,11,15})for(boolean left:List.of(false,true))svg(out.resolve("service-"+mask+"-"+(left?"left":"right")+".svg"),AdvanceSigns.artwork(Gantries.Kind.SERVICE_AREA,new AdvanceSigns.Options(AdvanceSigns.Payment.BOTH,"1 km",mask,left),"富士川","Fujikawa"));
        }
        System.out.println("Advance sign verification passed: "+checks+" checks");
    }
    private static void svg(Path file,AdvanceSigns.Artwork a)throws Exception{
        StringBuilder svg=new StringBuilder("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"1120\" height=\"")
            .append(Math.round(1120*a.height()/a.width())).append("\" viewBox=\"").append(-a.width()/2).append(" 0 ").append(a.width()).append(' ').append(a.height()).append("\">\n");
        svg.append("<rect x=\"").append(-a.width()/2).append("\" y=\"0\" width=\"").append(a.width()).append("\" height=\"").append(a.height()).append("\" rx=\".12\" fill=\"#f9fcf5\"/>\n");
        // Nearer triangles paint later, just as the native depth test does.
        var triangles=new ArrayList<>(a.triangles());triangles.sort(Comparator.comparingDouble(AdvanceSigns.Triangle::depth).reversed());
        for(var t:triangles){svg.append("<path fill=\"").append(String.format(Locale.ROOT,"#%06x",t.color())).append("\" d=\"");
            var points=List.of(t.a(),t.b(),t.c());for(int i=0;i<points.size();i++){var p=points.get(i);svg.append(i==0?'M':'L').append(p.x()).append(',').append(a.height()-p.y());}svg.append("Z\"/>\n");}
        for(var w:a.words())if(!w.text().isBlank()){
            String text=w.text().replace("&","&amp;").replace("<","&lt;").replace(">","&gt;");
            svg.append("<text text-anchor=\"middle\" dominant-baseline=\"central\" font-family=\"Noto Sans CJK SC,DejaVu Sans,sans-serif\" font-weight=\"700\" x=\"").append(w.x()).append("\" y=\"").append(a.height()-w.y()).append("\" font-size=\"").append(w.height()).append("\" fill=\"").append(String.format(Locale.ROOT,"#%06x",w.color())).append("\">").append(text).append("</text>\n");
        }
        Files.writeString(file,svg.append("</svg>\n"));
    }
}
