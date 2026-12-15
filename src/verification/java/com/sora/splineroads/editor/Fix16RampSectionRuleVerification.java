package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import net.minecraft.nbt.*;

/** The UI rule and server request normalization share all 16 endpoint combinations. */
public final class Fix16RampSectionRuleVerification {
    private static int checks;
    private static final Set<String> CUSTOM=Set.of("DIRECT/DIRECT","DIRECT/AUXILIARY","AUXILIARY/DIRECT","AUXILIARY/AUXILIARY");
    private static void check(boolean ok,String why){checks++;if(!ok)throw new AssertionError(why);}
    private static RoadGraph.Segment road(CrossSection profile){
        var a=new RoadGraph.Node(new UUID(0,161601),new Point3(0,64,0));
        var b=new RoadGraph.Node(new UUID(0,161602),new Point3(100,68,80));var curve=RoadCurve.line(a.position(),b.position());
        return new RoadGraph.Segment(a,b,new RoadGraph.Edge(new UUID(0,161603),new UUID(0,161604),a.id(),b.id(),curve.out(),curve.in(),profile,5,RoadGraph.Structure.AUTO));
    }
    private static CompoundTag request(CrossSection profile,RampOptions options){
        var road=road(profile);var tag=GraphStorage.writeSegment(road);
        tag.putString("RampExit",options.exit().name());tag.putString("RampEntry",options.entry().name());tag.putString("RampConnection",options.connection().name());
        tag.putUUID("DraftId",new UUID(0,161605));tag.putBoolean("ManualQueue",true);
        var via=new ListTag();via.add(GraphStorage.point(new Point3(24,71,15)));via.add(GraphStorage.point(new Point3(67,65,49)));tag.put("Via",via);
        var curves=new ListTag();var c=new CompoundTag();c.put("Start",tag.get("Start").copy());c.put("End",tag.get("End").copy());
        c.put("Out",tag.get("Out").copy());c.put("In",tag.get("In").copy());curves.add(c);tag.put("RampPlanCurves",curves);
        tag.put("RampGeneratedVia",via.copy());
        tag.put("StartPick",GraphStorage.choice(new LaneJunctions.Choice(new UUID(0,161606),"lane_5",0,4)));
        tag.put("EndPick",GraphStorage.choice(new LaneJunctions.Choice(new UUID(0,161607),"lane_5",0,5)));
        return tag;
    }
    public static int run(){
        checks=0;var standard=RampOptions.standardSection();
        check(standard.id().equals("r1")&&LaneTapers.lanes(standard).size()==1,"canonical restricted section is not the standard single-lane ramp");
        check(standard.bands().stream().noneMatch(b->b.kind()==CrossSection.Kind.SHOULDER&&b.width()>1),"canonical restricted section has an emergency shoulder");
        var profiles=new ArrayList<CrossSection>();
        for(var preset:StandardSections.ALL)if(preset.group().equals("匝道")){
            var profile=preset.section();
            if(!profile.equals(standard))profile=profile.withLighting(StreetLights.Config.DEFAULT).withRoadName("旧自定义断面")
                    .withBridge(new BridgeDesign.Settings(BridgeDesign.Type.ARCH,96,4,0))
                    .withMarkings(Map.of("old",new RoadPaint.Style(RoadPaint.Pattern.DOUBLE_WHITE,.2)));
            profiles.add(profile);
        }
        var wide=profiles.stream().filter(p->p.id().equals("r2_shoulder")).findFirst().orElseThrow();
        profiles.add(new CrossSection("r1",99,wide.bands(),wide.dashedCenter(),wide.markings(),wide.roadClass(),wide.medianConversion(),wide.lighting(),wide.bridge(),wide.speedLimit(),wide.roadName()));
        for(var connection:RampOptions.Connection.values())for(var exit:RampOptions.Exit.values())for(var entry:RampOptions.Entry.values()){
            var options=new RampOptions(exit,entry,connection);boolean allowed=CUSTOM.contains(exit.name()+"/"+entry.name());
            check(options.allowsCustomSection()==allowed,"wrong section permission for "+options);
            var installed=road(standard.withRoadName("已建匝道").withSpeedLimit(65).withLighting(StreetLights.Config.DEFAULT)).edge().withRampOptions(options);
            var reloaded=GraphStorage.readSegment(GraphStorage.writeSegment(new RoadGraph.Segment(road(standard).start(),road(standard).end(),installed))).edge();
            check(options.equals(reloaded.rampOptions()),"stored endpoint modes do not survive an installed-edge NBT round trip");
            for(var profile:profiles){
                var expected=allowed?profile:standard;var input=request(profile,options);var before=input.copy();
                check(options.section(profile).equals(expected),"client profile choice does not enforce mode pair "+options);
                var normalized=EditorServer.inputProfile(input);
                check(normalized.equals(expected)&&GraphStorage.readProfile(input).equals(expected),"server packet kept the wrong section for "+options+" / "+profile.id());
                for(var key:List.of("Start","End","Via","StartPick","EndPick","DraftId","ManualQueue","Structure","Clearance"))
                    check(Objects.equals(input.get(key),before.get(key)),"section reset changed authored data: "+key);
                boolean reset=!allowed&&!profile.equals(standard);
                check(input.contains("RampPlanCurves")!=reset&&input.contains("RampGeneratedVia")!=reset,"section reset retained stale wide geometry or discarded an unchanged plan");
                if(!allowed)check(!input.contains("BridgeDesign")&&!input.contains("LampSide")&&!input.contains("Markings"),"canonical reset retained default-omitted profile fields");
                var canonical=input.copy();EditorServer.normalizeRampSectionRequest(input);
                check(input.equals(canonical),"repeat normalization changed a canonical saved request");
                EditorServer.requireRampSection(List.of(road(expected)),input);
                boolean rejected=false;try{EditorServer.requireRampSection(List.of(road(profile)),input);}catch(IllegalArgumentException expectedFailure){rejected=true;}
                check(rejected==reset,"precomputed/background route bypasses the section rule for "+options);
                // This is the same restricted rule after NBT copy/restore; no client UI state is needed.
                var saved=input.copy();check(EditorServer.inputProfile(saved).equals(expected)&&saved.equals(input),"saved request restores the wrong section");
                var edit=EditorServer.editedSection(reloaded,profile);
                check(edit.equals(allowed?profile.withRoadName(installed.profile().roadName()):installed.profile()),"later generic profile edit bypasses the stored rule or resets ordinary properties");
                check(EditorServer.editedSection(installed.withProfile(installed.profile().withSpeedLimit(80)),profile)
                        .equals(allowed?profile.withRoadName(installed.profile().roadName()):installed.profile().withSpeedLimit(80)),"section guard blocks an ordinary speed edit");
            }
        }
        var ordinary=StandardSections.ALL.stream().map(StandardSections.Preset::section).filter(p->p.id().equals("o2_yellow")).findFirst().orElseThrow();
        var tag=GraphStorage.writeSegment(road(ordinary));var before=tag.copy();EditorServer.normalizeRampSectionRequest(tag);
        check(tag.equals(before),"ordinary road input was changed by a ramp-only rule");
        var spoof=request(ordinary,new RampOptions(RampOptions.Exit.DROP_LANE,RampOptions.Entry.DIRECT,RampOptions.Connection.DIRECTIONAL));
        check(EditorServer.inputProfile(spoof).equals(standard),"explicit restricted ramp mode can bypass the rule by changing RoadClass");
        check(EditorServer.editedSection(road(standard).edge(),wide).equals(wide.withRoadName("")),"unknown legacy ramp was guessed to be restricted");
        System.out.println("Fix16RampSectionRuleVerification: "+checks+" checks passed (16 endpoint pairs, 3 connection modes, 5 profiles)");return checks;
    }
    public static void main(String[] args){run();}
    private Fix16RampSectionRuleVerification(){}
}
