package com.sora.splineroads.graph;

import java.util.Objects;

/** Independent departure, arrival and horizontal alignment choices for an authored ramp. */
public record RampOptions(Exit exit, Entry entry, Connection connection) {
    public static final RampOptions DEFAULT = new RampOptions(Exit.DIRECT, Entry.DIRECT, Connection.DIRECTIONAL);
    public RampOptions { Objects.requireNonNull(exit); Objects.requireNonNull(entry); Objects.requireNonNull(connection); }
    /** Only ordinary and auxiliary mouths can accept a configurable ramp section. */
    public boolean allowsCustomSection() {
        return (exit==Exit.DIRECT||exit==Exit.AUXILIARY)&&(entry==Entry.DIRECT||entry==Entry.AUXILIARY);
    }
    public CrossSection section(CrossSection requested) {
        return allowsCustomSection()?Objects.requireNonNull(requested):standardSection();
    }
    public static CrossSection standardSection(){return StandardRamp.SECTION;}
    private static final class StandardRamp {
        private static final CrossSection SECTION=StandardSections.ALL.stream().map(StandardSections.Preset::section)
                .filter(section->section.id().equals("r1")).findFirst().orElseThrow();
    }
    public enum Exit {
        KEEP_LANE("保留车道分离", "选中车道汇出，经过导流区后恢复：x → x−1 → x"),
        DROP_LANE("整车道分离", "选中车道汇出，主路下游减少该车道：x → x−1"),
        DIRECT("普通分离", "从最外侧车道或已有匝道直接分离"),
        AUXILIARY("额外车道分离", "在最外侧车道外先拓宽，再分离匝道");
        private final String label, description;
        Exit(String label, String description) { this.label=label; this.description=description; }
        public String label() { return label; }
        public String description() { return description; }
        public Exit next() { return values()[(ordinal()+1)%values().length]; }
    }
    public enum Entry {
        MERGE_LANE("汇入车道", "匝道接入选中车道，接点前后形成临时增道与导流：x → x+1 → x"),
        ADD_LANE("扩充车道", "匝道成为主路新增的外侧车道：x → x+1"),
        DIRECT("普通汇入", "汇入最外侧车道或已有匝道，保留原车道通行"),
        AUXILIARY("额外车道汇入", "在最外侧车道外形成加速车道后汇入");
        private final String label, description;
        Entry(String label, String description) { this.label=label; this.description=description; }
        public String label() { return label; }
        public String description() { return description; }
        public Entry next() { return values()[(ordinal()+1)%values().length]; }
    }
    public enum Connection {
        DIRECTIONAL("定向连接", "沿两端车流方向直接连接"),
        NON_DIRECTIONAL("非定向连接", "向外绕行后连接"),
        LOOP("回环", "形成回环后沿汇入车流方向接入");
        private final String label, description;
        Connection(String label, String description) { this.label=label; this.description=description; }
        public String label() { return label; }
        public String description() { return description; }
        public Connection next() { return values()[(ordinal()+1)%values().length]; }
    }
    /** The carriageways' order survives asymmetric sidewalks and any added outer bands.
     * Their absolute offset from the recentered cross section does not. */
    public static int outerSide(CrossSection profile,LaneTapers.Lane selected) {
        if(Roundabouts.ring(profile))return Roundabouts.left(profile)?-1:1;
        var lanes=LaneTapers.lanes(profile);
        double same=lanes.stream().filter(l->l.flow()==selected.flow()).mapToDouble(LaneTapers.Lane::center).average().orElse(selected.center());
        var opposing=lanes.stream().filter(l->l.flow()!=selected.flow()).mapToDouble(LaneTapers.Lane::center).average();
        if(opposing.isPresent()&&Math.abs(same-opposing.getAsDouble())>1e-8)return same>opposing.getAsDouble()?1:-1;
        return selected.flow()==CrossSection.Flow.FORWARD?1:-1;
    }
    public static boolean outer(LaneJunctions.Target target) {
        if (target == null) return true;
        var host=target.host();RoadRibbon.Station row=null;
        if(host.edge().tapers().stream().anyMatch(s->!s.temporary())){
            var path=host.ribbon();row=path.station(host.edge().interchange()!=null?target.parameter()*path.length():Gantries.project(path,host.curve().at(target.parameter())));
            var lane=target.lane();if(row.at(lane.center()-lane.width()/2).distance(row.at(lane.center()+lane.width()/2))<1e-6)return false;
        }
        int side=outerSide(host.edge().profile(),target.lane());
        for(var lane:LaneTapers.lanes(host.edge().profile())){
            if(lane.flow()!=target.lane().flow()||(lane.center()-target.lane().center())*side<=1e-7)continue;
            if(row==null||row.at(lane.center()-lane.width()/2).distance(row.at(lane.center()+lane.width()/2))>1e-6)return false;
        }
        return true;
    }
    public void validate(LaneJunctions.Target from,LaneJunctions.Target to) {
        if(from!=null && ((exit==Exit.AUXILIARY || exit==Exit.DIRECT && from.host().edge().profile().roadClass()!=CrossSection.RoadClass.RAMP) && !outer(from)))
            throw new IllegalArgumentException(exit.label()+"只能选择最外侧机动车道"+(exit==Exit.DIRECT?"或已有匝道":""));
        if(to!=null && ((entry==Entry.AUXILIARY || entry==Entry.ADD_LANE || entry==Entry.DIRECT && to.host().edge().profile().roadClass()!=CrossSection.RoadClass.RAMP) && !outer(to)))
            throw new IllegalArgumentException(entry.label()+"只能选择最外侧机动车道"+(entry==Entry.DIRECT?"或已有匝道":""));
    }
}
