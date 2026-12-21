package com.sora.splineroads.graph;

import java.util.*;
import java.io.*;

/** Saved, local-coordinate surveyed ribbons and clipped surfaces produced by the junction planners. */
public record RoadForm(UUID group,Kind kind,List<Row> rows,List<Face> faces,Point3 islandAnchor,List<MedianGap> medianGaps,Map<RoadGraph.TurnKey,Boolean> priorRules){
    /** Provenance of native raised-median sides; portal ledges and safety rails never use it. */
    public static final String CENTRAL_DIVIDER_WALL_MATERIAL="splineroads:surface/central_divider_wall";
    public static final String PLANTER_SOIL="minecraft:rooted_dirt";
    public static boolean centralDividerWall(Face face){return face.layer()==Layer.WALL&&face.material().equals(CENTRAL_DIVIDER_WALL_MATERIAL);}
    public static String displayMaterial(Face face){return centralDividerWall(face)?"minecraft:smooth_stone":face.material();}
    public RoadForm(UUID group,Kind kind,List<Row> rows,List<Face> faces,Point3 anchor,List<MedianGap> gaps){
        this(group,kind,rows,faces,anchor,gaps,Map.of());
    }
    public RoadForm withPriorRules(Map<RoadGraph.TurnKey,Boolean> rules){return new RoadForm(group,kind,rows,faces,islandAnchor,medianGaps,rules);}
    public RoadForm(UUID group,Kind kind,List<Row> rows,List<Face> faces,Point3 islandAnchor){this(group,kind,rows,faces,islandAnchor,List.of());}
    public boolean medianOpening(double station,double lateral){return medianGaps.stream().anyMatch(g->g.at(station)&&lateral>=g.low()&&lateral<=g.high());}
    public RoadForm(UUID group,Kind kind,List<Row> rows,List<Face> faces){this(group,kind,rows,faces,null);}
    private static final int SAVED_TACTILE_COLOR=0xE9BE42;
    public record MedianGap(double from,double to,double low,double high){
        public MedianGap{
            if(!Double.isFinite(from)||!Double.isFinite(to)||!Double.isFinite(low)||!Double.isFinite(high)||from>=to||low>=high)
                throw new IllegalArgumentException("分隔带开口范围无效");
        }
        boolean at(double station){return station>from+1e-8 && station<to-1e-8;}
    }
    public enum Kind{ACCESS_HOST,ACCESS_LINK,SLIP_HOST,SLIP_LANE,CLASSIC_ARM,CLASSIC_TURN,METRO_BED}
    public RoadForm withGroup(UUID id){return new RoadForm(id,kind,rows,faces,islandAnchor,medianGaps,priorRules);}
    public boolean classic(){return kind==Kind.CLASSIC_ARM||kind==Kind.CLASSIC_TURN;}
    /** Classic saves encode tactile prisms as ordinary wall/walk faces with their dedicated surveyed colour. */
    public boolean groundMarking(Face f){
        return f.layer()==Layer.PAINT||classic()&&(f.layer()==Layer.WALL||f.layer()==Layer.WALK)
                &&f.color()==SAVED_TACTILE_COLOR;
    }
    public enum Layer{DECK,WALL,PAINT,WALK,SOIL,LEAVES,METAL,BUS_PAVEMENT,CYCLE_PAVEMENT}
    public record Row(Point3 center,double rightX,double rightZ,double width,RoadRibbon.Widening widening,double shift){
        public Row{if(widening!=null)widening=widening.lateral().isEmpty()?new RoadRibbon.Widening(widening.left(),widening.right(),widening.extra()):new RoadRibbon.Widening(widening.left(),widening.right(),widening.extra(),widening.shift(),widening.scale(),widening.lateral());}
        public Row(Point3 center,double x,double z,double width){this(center,x,z,width,null,0);}
    }
    public record Face(Point3 a,Point3 b,Point3 c,int color,Layer layer,double solidDepth,String material){
        public Face(Point3 a,Point3 b,Point3 c,int color,Layer layer,double solidDepth){this(a,b,c,color,layer,solidDepth,"");}
        public Face(Point3 a,Point3 b,Point3 c,int color,Layer layer){this(a,b,c,color,layer,0);}
        public Face { if(!Double.isFinite(solidDepth)||solidDepth<0)throw new IllegalArgumentException("设施厚度无效"); }
    }
    public List<RoadEnvelope.Deck> planterSeats(Point3 origin){
        return faces.stream().filter(f->f.layer()==Layer.SOIL&&f.solidDepth()>0&&PLANTER_SOIL.equals(f.material()))
                .map(f->new RoadEnvelope.Deck(origin.add(f.a()),origin.add(f.b()),origin.add(f.c()),0,-1,f.solidDepth(),true,false)).toList();
    }
    public List<RoadEnvelope.Deck> fixtureContacts(Point3 origin){
        var out=new ArrayList<RoadEnvelope.Deck>();
        for(var f:faces)if(f.solidDepth>0){
            var d=new RoadEnvelope.Deck(origin.add(f.a),origin.add(f.b),origin.add(f.c),0,-1,f.solidDepth);
            if(Math.abs(d.area())>1e-8)out.add(d);
        }
        return out;
    }
    public RoadForm{priorRules=Map.copyOf(priorRules);rows=List.copyOf(rows);faces=List.copyOf(faces);medianGaps=List.copyOf(medianGaps);if(rows.size()<2||rows.size()>8192||faces.size()>65536||medianGaps.size()>255)throw new IllegalArgumentException("接入设施采样超出预算");}
    public RoadRibbon ribbon(Point3 origin,double width){
        var stations=new ArrayList<RoadRibbon.Station>();double d=0;Point3 prev=null;
        for(var row:rows){var c=origin.add(row.center);if(prev!=null)d+=prev.distance(c);var w=row.widening;stations.add(new RoadRibbon.Station(c,row.rightX,row.rightZ,d,row.width/width,w==null?null:!w.lateral().isEmpty()?w:new RoadRibbon.Widening(w.left(),w.right(),w.extra(),row.shift,kind==Kind.ACCESS_LINK?(row.width()-w.extra())/width:1)));prev=c;}
        return new RoadRibbon(stations);
    }
    public List<RoadEnvelope.Deck> decks(Point3 origin,double clearance){
        var out=new ArrayList<RoadEnvelope.Deck>();
        // A painted (unraised) island is a fan from the junction-side apex.
        // Its asphalt appearance and collision depth stay unchanged. Only the
        // stationary signal post may seat here, never on the adjacent turn.
        Point3 apex=kind==Kind.CLASSIC_TURN?islandAnchor:null;
        if(kind==Kind.CLASSIC_TURN&&apex==null&&faces.stream().noneMatch(f->f.layer==Layer.WALK)){
            // Legacy baked turns have the same triangle fan but no saved apex.
            var counts=new HashMap<Point3,Integer>();
            for(var f:faces)if(f.layer==Layer.DECK)
                for(var v:List.of(f.a,f.b,f.c))counts.merge(v,1,Integer::sum);
            apex=counts.entrySet().stream().filter(e->e.getValue()>=10)
                .max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
        }
        int i=0;for(var f:faces)if(f.layer==Layer.DECK||f.layer==Layer.WALK){
            var d=new RoadEnvelope.Deck(origin.add(f.a),origin.add(f.b),origin.add(f.c),clearance,++i);
            boolean refuge=apex!=null&&(apex.equals(f.a)||apex.equals(f.b)||apex.equals(f.c));
            if(Math.abs(d.area())>.0000001)out.add(f.layer==Layer.WALK||refuge?d.withContact(RoadEnvelope.Contact.SIDEWALK):d);
        }
        return List.copyOf(out);
    }
    public List<RoadEnvelope.Deck> decks(Point3 origin,double clearance,RoadRibbon path,CrossSection profile){
        var actual=decks(origin,clearance);
        return kind==Kind.ACCESS_HOST||kind==Kind.SLIP_HOST
                ?NativeSupportSeats.apply(actual,path,profile,clearance):actual;
    }
    public byte[] encode(){
        try{var bytes=new ByteArrayOutputStream();try(var out=new DataOutputStream(new BufferedOutputStream(new java.util.zip.DeflaterOutputStream(bytes)))){
            out.writeLong(group.getMostSignificantBits());out.writeLong(group.getLeastSignificantBits());out.writeByte(kind.ordinal());
            out.writeInt(rows.size());for(var row:rows){point(out,row.center);out.writeDouble(row.rightX);out.writeDouble(row.rightZ);out.writeDouble(row.width);out.writeBoolean(row.widening!=null);if(row.widening!=null){out.writeDouble(row.widening.left());out.writeDouble(row.widening.right());out.writeDouble(row.widening.extra());out.writeDouble(row.shift);}}
            out.writeInt(faces.size());for(var f:faces){point(out,f.a);point(out,f.b);point(out,f.c);out.writeInt(f.color);out.writeByte(f.layer.ordinal());}
            out.writeBoolean(islandAnchor!=null);if(islandAnchor!=null)point(out,islandAnchor);
            out.writeByte(medianGaps.size());for(var gap:medianGaps){out.writeDouble(gap.from());out.writeDouble(gap.to());out.writeDouble(gap.low());out.writeDouble(gap.high());}
            out.writeInt((int)faces.stream().filter(f->f.solidDepth>0).count());
            for(int i=0;i<faces.size();i++)if(faces.get(i).solidDepth>0){out.writeInt(i);out.writeDouble(faces.get(i).solidDepth);}
            var materials=new LinkedHashMap<String,List<Integer>>();
            for(int i=0;i<faces.size();i++){var material=faces.get(i).material();if(!material.isEmpty())materials.computeIfAbsent(material,k->new ArrayList<>()).add(i);}
            out.writeInt(materials.size());
            for(var entry:materials.entrySet()){out.writeUTF(entry.getKey());out.writeInt(entry.getValue().size());for(int index:entry.getValue())out.writeInt(index);}
            out.writeInt(priorRules.size());
            for(var entry:priorRules.entrySet()){
                var key=entry.getKey();out.writeUTF(key.from().toString());out.writeUTF(key.lane());
                out.writeUTF(key.to().toString());out.writeUTF(key.target());out.writeBoolean(entry.getValue());
            }
            out.writeInt((int)rows.stream().filter(r->r.widening()!=null&&!r.widening().lateral().isEmpty()).count());
            for(int i=0;i<rows.size();i++){
                var w=rows.get(i).widening();if(w==null||w.lateral().isEmpty())continue;
                out.writeInt(i);out.writeDouble(w.shift());out.writeDouble(w.scale());out.writeInt(w.lateral().size());
                for(var knot:w.lateral()){out.writeDouble(knot.from());out.writeDouble(knot.to());}
            }
        }return bytes.toByteArray();}catch(IOException ex){throw new UncheckedIOException(ex);}
    }
    public static RoadForm decode(byte[] packed){
        try(var in=new DataInputStream(new java.util.zip.InflaterInputStream(new ByteArrayInputStream(packed)))){
            UUID id=new UUID(in.readLong(),in.readLong());var type=Kind.values()[in.readUnsignedByte()];
            var rows=new ArrayList<Row>();int count=in.readInt();if(count<2||count>8192)throw new IOException("row count");
            for(int i=0;i<count;i++){var p=point(in);double x=in.readDouble(),z=in.readDouble(),w=in.readDouble();
                var widening=in.readBoolean()?new RoadRibbon.Widening(in.readDouble(),in.readDouble(),in.readDouble()):null;
                rows.add(new Row(p,x,z,w,widening,widening==null?0:in.readDouble()));}
            var faces=new ArrayList<Face>();count=in.readInt();if(count<0||count>65536)throw new IOException("face count");
            for(int i=0;i<count;i++)faces.add(new Face(point(in),point(in),point(in),in.readInt(),Layer.values()[in.readUnsignedByte()]));
            var anchor=in.read()==1?point(in):null;
            var gaps=new ArrayList<MedianGap>();int size=in.read();
            for(int i=0;i<size;i++)gaps.add(new MedianGap(in.readDouble(),in.readDouble(),in.readDouble(),in.readDouble()));
            int entries;
            try{entries=in.readInt();}catch(EOFException old){entries=0;}
            if(entries<0||entries>faces.size())throw new IOException("fixture count");
            for(int i=0;i<entries;i++){int index=in.readInt();var f=faces.get(index);faces.set(index,new Face(f.a,f.b,f.c,f.color,f.layer,in.readDouble()));}
            int materials;
            try{materials=in.readInt();}catch(EOFException old){materials=0;}
            if(materials<0||materials>faces.size())throw new IOException("material count");
            int assigned=0;
            for(int i=0;i<materials;i++){
                String material=in.readUTF();int used=in.readInt();if(used<1||used>faces.size()-assigned)throw new IOException("material faces");
                assigned+=used;
                for(int j=0;j<used;j++){int index=in.readInt();var f=faces.get(index);faces.set(index,new Face(f.a,f.b,f.c,f.color,f.layer,f.solidDepth,material));}
            }
            int saved;
            try{saved=in.readInt();}catch(EOFException old){saved=0;}
            if(saved<0||saved>65536)throw new IOException("turn override count");
            var rules=new HashMap<RoadGraph.TurnKey,Boolean>();
            for(int i=0;i<saved;i++)rules.put(new RoadGraph.TurnKey(UUID.fromString(in.readUTF()),in.readUTF(),UUID.fromString(in.readUTF()),in.readUTF()),in.readBoolean());
            int mapped;
            try{mapped=in.readInt();}catch(EOFException old){mapped=0;}
            if(mapped<0||mapped>rows.size())throw new IOException("lateral row count");
            var mappedRows=new HashSet<Integer>();
            for(int i=0;i<mapped;i++){
                int index=in.readInt();if(index<0||index>=rows.size()||!mappedRows.add(index))throw new IOException("lateral row index");
                var row=rows.get(index);var w=row.widening();if(w==null)throw new IOException("lateral row width");
                double shift=in.readDouble(),scale=in.readDouble();int knots=in.readInt();
                if(knots<2||knots>256)throw new IOException("lateral knot count");
                var lateral=new ArrayList<RoadRibbon.Lateral>();
                for(int k=0;k<knots;k++)lateral.add(new RoadRibbon.Lateral(in.readDouble(),in.readDouble()));
                rows.set(index,new Row(row.center(),row.rightX(),row.rightZ(),row.width(),new RoadRibbon.Widening(w.left(),w.right(),w.extra(),shift,scale,lateral),row.shift()));
            }
            return new RoadForm(id,type,rows,faces,anchor,gaps,rules);
        }catch(IOException|IndexOutOfBoundsException ex){throw new IllegalArgumentException("无法读取接入设施图形",ex);}
    }
    private static void point(DataOutputStream out,Point3 p)throws IOException{out.writeDouble(p.x());out.writeDouble(p.y());out.writeDouble(p.z());}
    private static Point3 point(DataInputStream in)throws IOException{return new Point3(in.readDouble(),in.readDouble(),in.readDouble());}
}
