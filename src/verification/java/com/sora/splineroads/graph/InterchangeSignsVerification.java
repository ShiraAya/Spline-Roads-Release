package com.sora.splineroads.graph;

import java.util.*;

/** Exercise complete final templates, including reflected/left-traffic movements and construction cuts. */
public final class InterchangeSignsVerification {
    private static int checks;
    private static void require(boolean ok,String note){checks++;if(!ok)throw new AssertionError(note);}
    public static int run(){
        checks=0;int layouts=0,signs=0;
        for(var style:InterchangeLayout.Style.values()){
            var masks=style.selectableLoops()?List.of(3,5,6,9,10,12):List.of(style.defaultLoops());
            for(int mask:masks)for(int orientation=0;orientation<4;orientation++){
                boolean mirror=(orientation&1)!=0,leftTraffic=(orientation&2)!=0;
                var options=new InterchangeLayout.Options(mirror?8:4,mirror?CrossSection.RoadClass.ORDINARY:CrossSection.RoadClass.HIGHWAY,
                    mirror?InterchangeLayout.Divider.GREEN:InterchangeLayout.Divider.YELLOW,false);
                var plan=InterchangeLayout.place(style,new UUID(6,27),new Point3(70,64,-120),mirror?.74:0,mirror,mask,leftTraffic,options);
                signs+=verify(plan,style+" mask="+mask+" mirror="+mirror+" leftTraffic="+leftTraffic);layouts++;
            }
        }
        for(var roadClass:List.of(CrossSection.RoadClass.ORDINARY,CrossSection.RoadClass.HIGHWAY)){
            var narrow=InterchangeLayout.place(InterchangeLayout.Style.CLOVERLEAF,new UUID(6,27),new Point3(0,64,0),.19,false,5,false,
                new InterchangeLayout.Options(2,roadClass,InterchangeLayout.Divider.YELLOW,false));
            signs+=verify(narrow,"two-lane "+roadClass);layouts++;
            require(narrow.roads().stream().flatMap(r->r.edge().gantries().stream()).allMatch(g->g.routes().size()==1),
                "a single lane per direction receives one readable exit panel instead of splitting it into two narrow boards");
        }
        // Independent mainline settings change the physical nose and receiving lane.
        // Exercise their widest mismatch together with the automatic sign placement.
        for(var style:InterchangeLayout.Style.values()){
            var options=InterchangeLayout.MainRoadOptions.defaults(style);int roadIndex=0;
            for(var corridor:InterchangeLayout.mainRoads(style))options=options.with(corridor.id(),roadIndex++%2==0
                ?new InterchangeLayout.Options(2,CrossSection.RoadClass.ORDINARY,InterchangeLayout.Divider.BARRIER,true)
                :new InterchangeLayout.Options(8,CrossSection.RoadClass.HIGHWAY,InterchangeLayout.Divider.GREEN,false));
            var plan=InterchangeLayout.place(style,new UUID(7,27),new Point3(21,64,33),.31,true,style.defaultLoops(),false,options);
            signs+=verify(plan,"asymmetric mainlines "+style);layouts++;
        }
        var clover=InterchangeLayout.place(InterchangeLayout.Style.CLOVERLEAF,new UUID(6,27),new Point3(0,0,0),0,false);
        var original=clover.roads().stream().flatMap(r->r.edge().gantries().stream()).filter(g->g.kind()==Gantries.Kind.FORK).findFirst().orElseThrow();
        var fields=SignText.fields(original,clover.roads().stream().filter(r->r.edge().gantries().contains(original)).findFirst().orElseThrow().edge().profile());
        var key=fields.stream().filter(f->f.key().startsWith("exit:")&&f.key().endsWith("/MAIN")).findFirst().orElseThrow().key();
        var edited=Gantries.visibility(SignText.update(original,SignText.validate(fields,Map.of(key,"西郊出口")))
            .withPose(new FacilityTransform.Pose(new Point3(.4,1.2,-.6),3)),true);
        var roads=clover.roads().stream().map(r->new RoadGraph.Segment(r.start(),r.end(),r.edge().withGantries(r.edge().gantries().stream()
            .map(g->g.id().equals(original.id())?edited:g).toList()))).toList();
        var regenerated=InterchangeSigns.decorate(new InterchangeLayout.Plan(roads,clover.ports()));
        var restored=regenerated.roads().stream().flatMap(r->r.edge().gantries().stream()).filter(g->g.id().equals(original.id())).findFirst().orElseThrow();
        require(restored.equals(edited),"regenerating current FORK geometry keeps text, pose, hidden state and the stable sign ID");
        require(InterchangeSigns.decorate(regenerated).equals(regenerated),"final plan decoration is idempotent across preview/adapt/toll hooks");
        System.out.println("Native interchange exit signs: "+layouts+" layouts, "+signs+" signs, "+checks+" checks");
        return checks;
    }
    private static int verify(InterchangeLayout.Plan plan,String note){
        var layout=RampMouths.layout(plan.roads());var signs=new HashMap<UUID,Gantries.Gantry>();var owners=new HashMap<UUID,RoadGraph.Segment>();
        for(var road:plan.roads())for(var sign:road.edge().gantries()){
            require(signs.put(sign.id(),sign)==null,"duplicate sign across construction pieces: "+note);owners.put(sign.id(),road);
        }
        var supportDecks=plan.roads().stream().flatMap(r->RoadEnvelope.decks(r.ribbon(),r.edge().profile(),0).stream()).toList();
        int exits=0,surfaceEntries=0;
        for(var mouth:layout.mouths())if(InterchangeSigns.outgoing(mouth)){
            var piece=mouth.ramp().pieces().get(0).edge().interchange();if(piece==null)continue;
            var sign=signs.get(InterchangeSigns.id(piece));
            if(surfaceEntry(mouth)){
                // The new parallel diamond climbs from the lower road's second
                // outer lane. It has an interior lane socket, not an outside
                // exit gore where the automatic FORK pedestal can safely stand.
                require(sign==null,"an interior surface-road entry must not receive an exit pedestal in its through lanes: "+note+" "+piece.name());
                surfaceEntries++;continue;
            }
            require(sign!=null,"missing automatic exit: "+note+" "+piece.name());
            var road=owners.get(sign.id());
            checks+=SignFixtureVerification.verifyAttachment(sign,road.ribbon(),road.edge().profile(),supportDecks,note);
            int direction=RampMouths.dot(mouth.direction(),RampMouths.tangent(mouth.host().path().station(mouth.hostMeter())))<0?-1:1;
            var approach=mouth.host().path().station(mouth.hostMeter());
            require(!sign.reverse()&&Math.abs(sign.post().rightX()-direction*approach.rightX())<1e-7
                &&Math.abs(sign.post().rightZ()-direction*approach.rightZ())<1e-7,"FORK post faces approaching traffic without double-reversing its text: "+note);
            require(mouth.host().pieces().stream().anyMatch(r->r.edge().id().equals(road.edge().id())),"sign belongs to its actual incoming mainline: "+note);
            double meter=RampMouths.project(mouth.host().path(),sign.anchor()).station().length();
            double nose=RampMouths.project(mouth.host().path(),mouth.rampAt(mouth.nose()).center()).station().length();
            require(Math.abs(meter-nose)<52,"exit confirmation stays beside its physical nose, not on a remote advance gantry: "+note);
            require(sign.kind()==Gantries.Kind.FORK&&Gantries.supportFeet(sign,road.ribbon(),road.edge().profile()).size()==1,"one original FORK support per exit or fork: "+note);
            int branches=mouth.host().profile().roadClass().connector()?2:1;
            require(sign.post()!=null&&sign.routes().size()==branches,"fork signs keep every outgoing destination: "+note);
            if(branches==2)require(sign.routes().stream().map(GuideSigns.Branch::side).collect(java.util.stream.Collectors.toSet()).equals(Set.of(-1,1)),
                "the two physical branches have left and right panels: "+note);
            var branch=sign.routes().stream().filter(b->b.id().startsWith("exit:")).findFirst().orElseThrow();
            require(branch.side()==mouth.side()*direction,"exit arrow follows actual departure side, including left-hand traffic: "+note);
            require(sign.legends().values().stream().allMatch(l->l.words().values().stream().allMatch(String::isBlank)),"automatic signs do not fill any placeholder text: "+note);
            require(Gantries.inscriptions(sign,road.ribbon(),road.edge().profile()).isEmpty(),"new exit signs contain no generated destination, EXIT or distance: "+note);
            var fields=SignText.fields(sign,road.edge().profile());
            require(fields.size()==branches*GuideSigns.Field.values().length&&fields.stream().allMatch(f->f.value().isEmpty()),
                "pencil exposes each original FORK field separately, initially blank: "+note);
            var edited=SignText.update(sign,SignText.validate(fields,Map.of(branch.id()+"/MAIN","玩家目的地",branch.id()+"/SUB","Player destination")));
            var text=Gantries.inscriptions(edited,road.ribbon(),road.edge().profile());
            require(text.size()==2&&text.stream().allMatch(t->t.visible()==256),"player text uses the 256 m visibility range: "+note);
            if(branches==2){
                var other=sign.routes().stream().filter(b->!b.id().equals(branch.id())).findFirst().orElseThrow();
                var both=SignText.update(edited,SignText.validate(fields,Map.of(other.id()+"/MAIN","另一去向",other.id()+"/SUB","Other destination")));
                require(both.legend(branch.id()).equals(edited.legend(branch.id()))
                    &&Gantries.inscriptions(both,road.ribbon(),road.edge().profile()).stream().map(Gantries.Inscription::text)
                        .collect(java.util.stream.Collectors.toSet()).equals(Set.of("玩家目的地","Player destination","另一去向","Other destination")),
                    "left and right fork destinations render and edit independently: "+note);
            }
            require(Gantries.frameParts(sign,road.ribbon(),road.edge().profile(),false).equals(Gantries.frameParts(edited,road.ribbon(),road.edge().profile(),false)),"text-only editing preserves the physical nose marker: "+note);
            require(Gantries.frameParts(sign,road.ribbon(),road.edge().profile(),false).stream().allMatch(p->p.surface()==RoadFixtures.Surface.SIGN_METAL||p.surface()==RoadFixtures.Surface.SIGN_BOARD||p.surface()==RoadFixtures.Surface.ROAD_PAVEMENT),"exit plate and its beams use true-depth sign materials: "+note);
            var a=road.ribbon().stations().get(0).length();double local=Gantries.project(road.ribbon(),sign.anchor());
            require(local>=a&&local<=road.ribbon().length(),"sign anchor remains inside the owning work section: "+note);
            exits++;
        }
        require(exits>0,"template has no detected exits: "+note);
        if(plan.roads().stream().anyMatch(r->r.edge().interchange()!=null&&DiamondLayout.matches(r.edge().interchange().style())))
            require(exits==2&&surfaceEntries==2,"parallel diamond retains both complete elevated exits and both interior surface-road entries: "+note);
        require(exits==signs.size(),"one sign per real exit or fork, no signs at joins or inbound merges: "+note);
        return exits;
    }
    private static boolean surfaceEntry(RampMouths.Mouth mouth){
        var pieces=mouth.ramp().pieces();var first=pieces.get(0);var last=pieces.get(pieces.size()-1);
        var piece=first.edge().interchange();var socket=first.start().socket();
        if(piece==null||!DiamondLayout.matches(piece.style())||!mouth.start()||socket==null||socket.side()!=0)return false;
        var host=mouth.host().owner(mouth.hostMeter());
        return host.edge().profile().roadClass()==CrossSection.RoadClass.ORDINARY&&host.edge().structure()==RoadGraph.Structure.GROUND
                &&last.end().position().y()>first.start().position().y()+1;
    }
    public static void main(String[] args){run();}
    private InterchangeSignsVerification(){}
}
