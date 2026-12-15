package com.sora.splineroads.graph;

import java.util.*;

/** Text-only edits share one field model between the quick tool and authoritative validation. */
public final class SignText {
    public record Field(String key,String label,String value,int limit){}
    public static List<Field> fields(JunctionFurniture.Sign sign,RoadJunctions.Hub hub){
        var result=new ArrayList<Field>();
        for(String key:sign.fields()){
            int slash=key.lastIndexOf('/');String group=slash<0?key:key.substring(0,slash);
            String part=slash<0?"main":key.substring(slash+1),movement="道路名称";
            if(group.startsWith("arm:")){
                UUID destination=UUID.fromString(group.substring(4));
                movement=hub.turns().stream().filter(t->t.key().from().equals(sign.key().port())&&t.key().to().equals(destination))
                        .map(RoadJunctions.Turn::movement).findFirst().orElse("方向");
            }
            result.add(new Field(key,movement+" · "+(part.equals("sub")?"副文字":"主文字"),sign.words().getOrDefault(key,""),128));
        }
        return List.copyOf(result);
    }
    public static List<Field> fields(TollStation.Config station){return List.of(new Field("name","收费站名称",station.name(),40));}
    public static List<Field> fields(Gantries.Gantry sign,CrossSection profile){
        var result=new ArrayList<Field>();
        if(sign.kind()==Gantries.Kind.FRAME||sign.kind()==Gantries.Kind.LANE)return List.of();
        if(sign.kind()==Gantries.Kind.SPEED){
            var flow=sign.reverse()?CrossSection.Flow.REVERSE:CrossSection.Flow.FORWARD;int number=0;
            for(var band:profile.bands())if((band.kind()==CrossSection.Kind.MOTOR||band.kind()==CrossSection.Kind.BUS)&&band.direction()==flow){
                var panel=sign.panel(band.id());String prefix="lane/"+band.id()+"/",label="车道 "+(++number)+" · ";
                result.add(new Field(prefix+"vehicle",label+"车型",panel.vehicle(),128));
                result.add(new Field(prefix+"translation",label+"副文字",panel.translation(),128));
                result.add(new Field(prefix+"maximum",label+"最高限速",panel.maximum(),3));
                result.add(new Field(prefix+"minimum",label+"最低限速",panel.minimum(),3));
            }
        }else if(sign.kind()==Gantries.Kind.TOLL_ADVANCE){
            result.add(new Field("distance","预告距离（可含单位）",sign.advance().distance(),24));
        }else if(sign.needsBranches()){
            for(var branch:sign.routes())for(var field:GuideSigns.Field.values()){
                if(sign.kind()==Gantries.Kind.JUNCTION&&(field==GuideSigns.Field.EXIT||field==GuideSigns.Field.DISTANCE))continue;
                result.add(new Field(branch.id()+"/"+field.name(),branch.label()+" · "+field.label,sign.legend(branch.id()).get(field),128));
            }
            if(sign.kind()==Gantries.Kind.JUNCTION)for(var field:List.of(GuideSigns.Field.EXIT,GuideSigns.Field.DISTANCE))
                result.add(new Field(GuideSigns.HEADER+"/"+field.name(),"共用附牌 · "+field.label,sign.legend(GuideSigns.HEADER).get(field),128));
        }else{
            result.add(new Field("main","主文字",sign.text(),128));result.add(new Field("sub","副文字",sign.secondary(),128));
        }
        return List.copyOf(result);
    }
    public static Map<String,String> validate(List<Field> fields,Map<String,String> values){
        if(values.size()>128)throw new IllegalArgumentException("标牌文字字段过多");
        var allowed=new HashMap<String,Field>();for(var field:fields)allowed.put(field.key(),field);
        var clean=new LinkedHashMap<String,String>();
        values.forEach((key,value)->{
            var field=allowed.get(key);
            if(field==null)throw new IllegalArgumentException("标牌文字字段已改变，请重新右键");
            if(value==null||value.codePointCount(0,value.length())>field.limit()||value.codePoints().anyMatch(Character::isISOControl))
                throw new IllegalArgumentException(field.label()+"最多 "+field.limit()+" 个字符，不能含控制符");
            if((key.endsWith("/maximum")||key.endsWith("/minimum"))&&!value.matches("[0-9]{0,3}"))
                throw new IllegalArgumentException("限速须为零至三位数字");
            clean.put(key,value.strip());
        });
        return Map.copyOf(clean);
    }
    public static JunctionFurniture.Edit update(JunctionFurniture.Edit original,Map<String,String> values){
        var words=new HashMap<>(original.words());words.putAll(values);
        return new JunctionFurniture.Edit(original.offset(),original.hidden(),words,original.rotation());
    }
    public static Gantries.Gantry update(Gantries.Gantry original,Map<String,String> values){
        return update(original,values,original);
    }
    public static Gantries.Gantry update(Gantries.Gantry original,Map<String,String> values,Gantries.Gantry displayed){
        var lanes=new HashMap<>(original.lanes());var legends=new HashMap<>(original.legends());
        String main=original.text(),sub=original.secondary();var advance=original.advance();
        for(var item:values.entrySet()){
            String key=item.getKey(),value=item.getValue();
            if(original.kind()==Gantries.Kind.SPEED){
                int slash=key.lastIndexOf('/');String lane=key.substring(5,slash),field=key.substring(slash+1);
                var p=lanes.getOrDefault(lane,displayed.panel(lane));
                lanes.put(lane,new Gantries.LanePanel(field.equals("vehicle")?value:p.vehicle(),field.equals("translation")?value:p.translation(),
                        field.equals("maximum")?value:p.maximum(),field.equals("minimum")?value:p.minimum(),p.closed()));
            }else if(original.kind()==Gantries.Kind.TOLL_ADVANCE&&key.equals("distance")){
                advance=advance.withDistance(value);
            }else if(original.needsBranches()){
                int slash=key.lastIndexOf('/');String branch=key.substring(0,slash);var field=GuideSigns.Field.valueOf(key.substring(slash+1));
                legends.put(branch,legends.getOrDefault(branch,displayed.legend(branch)).with(field,value));
            }else if(key.equals("main"))main=value;else if(key.equals("sub"))sub=value;
        }
        return content(original,main,sub,lanes,legends).withAdvance(advance);
    }
    public static Gantries.Gantry content(Gantries.Gantry shape,String main,String sub,Map<String,Gantries.LanePanel> lanes,Map<String,GuideSigns.Legend> legends){
        return new Gantries.Gantry(shape.id(),shape.anchor(),shape.clearance(),shape.kind(),shape.reverse(),main,sub,shape.viewDistance(),
                lanes,shape.branches(),shape.routes(),legends,shape.post(),shape.sidewalkFeet()).withPose(shape.pose()).withAdvance(shape.advance());
    }
    /** Prove that restoring prior text reconstructs the complete prior authored object. */
    public static boolean sameGeometry(RoadGraph.Segment a,RoadGraph.Segment b){
        if(!sameNodeGeometry(a.start(),b.start())||!sameNodeGeometry(a.end(),b.end()))return false;
        var old=a.edge();var next=b.edge();
        if(old.gantries().size()!=next.gantries().size())return false;
        for(int i=0;i<old.gantries().size();i++){
            var x=old.gantries().get(i);var y=next.gantries().get(i);
            if(!x.equals(content(y,x.text(),x.secondary(),x.lanes(),x.legends()).withAdvance(y.advance().withDistance(x.advance().distance()))))return false;
            var laneKeys=new HashSet<>(x.lanes().keySet());laneKeys.addAll(y.lanes().keySet());
            for(String lane:laneKeys)if(x.panel(lane).closed()!=y.panel(lane).closed())return false;
            var keys=new HashSet<>(x.legends().keySet());keys.addAll(y.legends().keySet());
            for(String key:keys){var p=x.legend(key);var q=y.legend(key);
                boolean accessory=x.kind()==Gantries.Kind.EXIT||x.kind()==Gantries.Kind.FORK
                        ||x.kind()==Gantries.Kind.JUNCTION&&key.equals(GuideSigns.HEADER);
                if(accessory&&(p.showsExit()!=q.showsExit()||p.showsDistance()!=q.showsDistance()))return false;
                if(p.number()!=q.number()||p.roadName()!=q.roadName()||p.exit()!=q.exit()||p.distance()!=q.distance())return false;
            }
        }
        if((old.toll()==null)!=(next.toll()==null))return false;
        if(old.toll()!=null){
            var p=next.toll();
            if(!old.toll().equals(new TollStation.Piece(p.config().withName(old.toll().config().name()),p.zone(),p.from(),p.to(),p.inline(),p.approachA(),p.axis())))return false;
        }
        return old.equals(next.withGantries(old.gantries()).withToll(old.toll()));
    }
    private static boolean sameNodeGeometry(RoadGraph.Node a,RoadGraph.Node b){
        var keys=new HashSet<>(a.furniture().keySet());keys.addAll(b.furniture().keySet());var restored=b;
        for(var key:keys){
            var x=a.furniture().getOrDefault(key,JunctionFurniture.Edit.DEFAULT);var y=b.furniture().getOrDefault(key,JunctionFurniture.Edit.DEFAULT);
            if(!x.offset().equals(y.offset())||x.hidden()!=y.hidden()||x.rotation()!=y.rotation())return false;
            restored=restored.withFurniture(key,x);
        }
        return a.equals(restored);
    }
    /** Keep derived routes and placements while refreshing only their authored inscriptions. */
    public static RoadGraph.Segment overlay(RoadGraph.Segment visible,RoadGraph.Segment authored){
        var byId=new HashMap<UUID,Gantries.Gantry>();for(var g:authored.edge().gantries())byId.put(g.id(),g);
        var signs=new ArrayList<Gantries.Gantry>();
        for(var g:visible.edge().gantries()){
            var edit=byId.get(g.id());signs.add(edit==null?g:content(g,edit.text(),edit.secondary(),edit.lanes(),edit.legends())
                    .withAdvance(g.advance().withDistance(edit.advance().distance())));
        }
        return new RoadGraph.Segment(authored.start(),authored.end(),visible.edge().withGantries(signs).withToll(authored.edge().toll()));
    }
    private SignText(){}
}
