package com.sora.splineroads.editor;

import com.sora.splineroads.graph.*;
import java.util.*;
import java.io.*;
import java.util.zip.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;

/** Block-resolution samples of the visible meshes. The real level and its collision shapes stay independent. */
final class CartographicMesh {
    enum Material {
        ASPHALT(Blocks.GRAY_CONCRETE), PAVING(Blocks.SMOOTH_STONE), RAILBED(Blocks.GRAVEL),
        CONCRETE(Blocks.LIGHT_GRAY_CONCRETE), STEEL(Blocks.IRON_BLOCK), SOIL(Blocks.DIRT),
        GREEN(Blocks.MOSS_BLOCK), LOG(Blocks.OAK_LOG), LEAVES(Blocks.OAK_LEAVES),
        CHERRY(Blocks.CHERRY_LEAVES), GLASS(Blocks.LIGHT_GRAY_STAINED_GLASS), INK(Blocks.WHITE_CONCRETE);
        final BlockState state;
        Material(Block block){state=block.defaultBlockState();}
    }

    record Face(RoadEnvelope.Deck triangle,Material material,int color,boolean groundMarking){}
    private static final int[] COLORS={0xff35383d,0xff9b9c96,0xff73716e,0xffb9b9ae,0xffa1aaad,0xff76553a,
        0xff698941,0xff725137,0xff52773b,0xffcb94a6,0xff809395,0xffeeeeea};
    final List<Face> faces=new ArrayList<>();
    double minX=Double.POSITIVE_INFINITY,minY=minX,minZ=minX,maxX=-minX,maxY=-minX,maxZ=-minX;
    static final int FORMAT=6;
    private static final Material[] MATERIALS=Material.values();
    byte[] encode() throws IOException {
        var bytes=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(new BufferedOutputStream(new DeflaterOutputStream(bytes)))){
            out.writeInt(FORMAT);out.writeInt(faces.size());
            for(var f:faces){
                var d=f.triangle();out.writeByte(f.material().ordinal()|(f.groundMarking()?0x80:0));out.writeInt(f.color());
                for(var p:List.of(d.a(),d.b(),d.c())){out.writeDouble(p.x());out.writeDouble(p.y());out.writeDouble(p.z());}
                out.writeFloat((float)d.thickness());
            }
        }
        return bytes.toByteArray();
    }
    static CartographicMesh decode(byte[] bytes)throws IOException{
        var mesh=new CartographicMesh();
        try(var in=new DataInputStream(new BufferedInputStream(new InflaterInputStream(new ByteArrayInputStream(bytes))))){
            if(in.readInt()!=FORMAT)throw new IOException("Road mesh version");
            int count=in.readInt();if(count<0||count>1000000)throw new IOException("Road mesh size");
            for(int i=0;i<count;i++){
                int flags=in.readUnsignedByte(),m=flags&0x7f,rgb=in.readInt();
                if(m>=MATERIALS.length)throw new IOException("Road material");
                var a=point(in);var b=point(in);var c=point(in);float depth=in.readFloat();
                if(!Float.isFinite(depth)||Math.abs(depth)>4096||Math.max(Math.abs(a.x()-b.x()),Math.abs(a.z()-b.z()))>4096
                   ||Math.max(Math.abs(a.x()-c.x()),Math.abs(a.z()-c.z()))>4096)throw new IOException("Road face bounds");
                mesh.add(new RoadEnvelope.Deck(a,b,c,0,-1,depth),MATERIALS[m],rgb,(flags&0x80)!=0);
            }
            if(in.read()!=-1)throw new IOException("Road mesh trailing data");
        }
        return mesh;
    }
    private static Point3 point(DataInputStream in)throws IOException{
        double x=in.readDouble(),y=in.readDouble(),z=in.readDouble();
        if(!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z)||Math.abs(x)>30000016||Math.abs(z)>30000016||Math.abs(y)>8192)
            throw new IOException("Road coordinate");
        return new Point3(x,y,z);
    }
    private final Map<Long,List<Face>> byChunk=new HashMap<>();
    Set<Long> chunks(){return byChunk.keySet();}

    static CartographicMesh capture(SpatialRoads index,UUID id){
        var mesh=new CartographicMesh();
        var geometry=index.get(id);
        var s=geometry.segment();var edge=s.edge();var profile=edge.profile();
        for(var face:index.solid(id))mesh.add(face,Material.ASPHALT,0);
        var form=edge.surfaceForm();
        if(form!=null&&!form.faces().isEmpty()){
            var o=s.start().position();
            for(var f:form.faces()){
                var material=switch(f.layer()){
                    case PAINT -> Material.INK;
                    case DECK,BUS_PAVEMENT,CYCLE_PAVEMENT -> Material.ASPHALT;
                    case WALK -> Material.PAVING;
                    case SOIL -> Material.SOIL;
                    case LEAVES -> Material.GREEN;
                    case WALL -> Material.CONCRETE;
                    case METAL -> Material.STEEL;
                };
                if(material!=null){
                    var face=new RoadEnvelope.Deck(o.add(f.a()),o.add(f.b()),o.add(f.c()),0,-1,Math.max(.018,f.solidDepth()));
                    mesh.add(face,material,material==Material.INK?f.color():COLORS[material.ordinal()],form.groundMarking(f));
                }
            }
        }else{
            var path=index.ribbon(id);
            double left=-profile.width()/2;
            for(var band:profile.bands()){
                double right=left+band.width();
                var material=switch(band.kind()){
                    case WALK -> Material.PAVING;
                    case PLANTING -> Material.GREEN;
                    case RAILBED -> Material.RAILBED;
                    case BARRIER,NOISE_WALL,MEDIAN,CURB -> Material.CONCRETE;
                    default -> Material.ASPHALT;
                };
                if(material!=null){
                    Point3 previousLeft=null,previousRight=null;double previousMeter=0;
                    double center=(left+right)/2;
                    for(var row:path.stations()){
                        var frame=path.band(row,center);
                        var lift=new Point3(0,band.height(),0);
                        var a=frame.at(left).add(lift);var b=frame.at(right).add(lift);
                        if(previousLeft!=null){
                            var surface=path.asphaltSurface(band,(previousMeter+row.length())/2,center)?Material.ASPHALT:material;
                            mesh.face(previousLeft,previousRight,b,.20,surface);
                            mesh.face(previousLeft,b,a,.20,surface);
                        }
                        previousLeft=a;previousRight=b;previousMeter=row.length();
                    }
                }
                left=right;
            }
            for(var stripe:RoadPaint.strips(s,geometry.ribbon(),path)){
                var lift=new Point3(0,stripe.lift()+.06,0);var a=stripe.a();var b=stripe.b();
                var al=a.at(stripe.left()).add(lift);var ar=a.at(stripe.right()).add(lift);
                var bl=b.at(stripe.left()).add(lift);var br=b.at(stripe.right()).add(lift);
                mesh.add(new RoadEnvelope.Deck(al,ar,br,0,-1,.01),Material.INK,stripe.color());
                mesh.add(new RoadEnvelope.Deck(al,br,bl,0,-1,.01),Material.INK,stripe.color());
            }
        }
        var hubs=new HashSet<RoadJunctions.Hub>();index.gatherHubs(geometry,hubs);
        for(var hub:hubs){
            for(var face:hub.deck())if(face.strip()!=-2)mesh.add(face,Material.ASPHALT);
            for(var patch:hub.paint()){
                var material=switch(patch.kind()){
                    case WALK -> Material.PAVING;
                    case CURB -> Material.CONCRETE;
                    default -> Material.INK;
                };
                int color=switch(patch.kind()){
                    case TACTILE -> 0xffe1b849;
                    case TACTILE_RIDGE -> 0xffe7c363;
                    default -> COLORS[material.ordinal()];
                };
                double lift=material==Material.INK?.06:0;
                var up=new Point3(0,lift,0);
                var a=patch.a().add(up);var b=patch.b().add(up);var c=patch.c().add(up);var d=patch.d().add(up);
                mesh.add(new RoadEnvelope.Deck(a,b,c,0,-1,.02),material,color);
                if(!a.equals(d))mesh.add(new RoadEnvelope.Deck(a,c,d,0,-1,.02),material,color);
            }
        }
        for(var part:index.fixtures(id)){
            if(!part.visible()||part.height()<.055&&part.width()<.12)continue;
            var material=switch(part.surface()){
                case METAL,SIGN_METAL -> Material.STEEL;
                case GLASS -> Material.GLASS;
                case SOIL -> Material.SOIL;
                case LEAVES,OAK_LEAVES,SPRUCE_LEAVES,BIRCH_LEAVES -> Material.LEAVES;
                case CHERRY_LEAVES -> Material.CHERRY;
                case OAK_LOG,BIRCH_LOG,SPRUCE_LOG,CHERRY_LOG -> Material.LOG;
                case PAINT,ROAD_MARKING,SIGN_BOARD,TOLL_STRUCTURE -> part.solid()||part.height()>.09?Material.CONCRETE:null;
                case CONCRETE -> Material.CONCRETE;
                case ROAD_PAVEMENT -> Material.ASPHALT;
                case LAMP,TOLL_BEACON -> Material.PAVING;
            };
            if(material==null)continue;
            boolean marking=part.surface()==RoadFixtures.Surface.ROAD_MARKING;
            var top=part.top();
            double depth=Math.max(.05,part.height()*(part.up()==null?1:Math.abs(part.up().y())));
            int color=part.surface()==RoadFixtures.Surface.ROAD_PAVEMENT?0:part.color();
            mesh.add(new RoadEnvelope.Deck(top.get(0),top.get(1),top.get(2),0,-1,depth),material,color,marking);
            mesh.add(new RoadEnvelope.Deck(top.get(0),top.get(2),top.get(3),0,-1,depth),material,color,marking);
            if(part.up()!=null&&Math.hypot(part.up().x(),part.up().z())>.01){
                var bottom=part.bottom();
                for(int i=0;i<4;i++){
                    int j=(i+1)%4;
                    mesh.add(new RoadEnvelope.Deck(bottom.get(i),bottom.get(j),top.get(j),0,-1,.05),material,COLORS[material.ordinal()],marking);
                    mesh.add(new RoadEnvelope.Deck(bottom.get(i),top.get(j),top.get(i),0,-1,.05),material,COLORS[material.ordinal()],marking);
                }
            }
        }
        return mesh;
    }
    private void face(Point3 a,Point3 b,Point3 c,double depth,Material material){
        add(new RoadEnvelope.Deck(a,b,c,0,-1,depth),material);
    }
    private void add(RoadEnvelope.Deck d,Material material){add(d,material,COLORS[material.ordinal()]);}
    private void add(RoadEnvelope.Deck d,Material material,int color){add(d,material,color,material==Material.INK);}
    private void add(RoadEnvelope.Deck d,Material material,int color,boolean groundMarking){
        var a=d.a();var b=d.b();var c=d.c();
        int west=(int)Math.floor(Math.min(a.x(),Math.min(b.x(),c.x())));
        int east=(int)Math.ceil(Math.max(a.x(),Math.max(b.x(),c.x())))-1;
        int north=(int)Math.floor(Math.min(a.z(),Math.min(b.z(),c.z())));
        int south=(int)Math.ceil(Math.max(a.z(),Math.max(b.z(),c.z())))-1;
        var face=new Face(d,material,color,groundMarking);faces.add(face);
        minX=Math.min(minX,Math.min(a.x(),Math.min(b.x(),c.x())));maxX=Math.max(maxX,Math.max(a.x(),Math.max(b.x(),c.x())));
        minY=Math.min(minY,Math.min(a.y(),Math.min(b.y(),c.y()))-d.thickness());maxY=Math.max(maxY,Math.max(a.y(),Math.max(b.y(),c.y())));
        minZ=Math.min(minZ,Math.min(a.z(),Math.min(b.z(),c.z())));maxZ=Math.max(maxZ,Math.max(a.z(),Math.max(b.z(),c.z())));
        if(material==Material.INK)return;
        for(int x=west>>4;x<=east>>4;x++)for(int z=north>>4;z<=south>>4;z++)
            byChunk.computeIfAbsent(ChunkPos.asLong(x,z),k->new ArrayList<>()).add(face);
    }

    static final class Tile {
        private final Int2ObjectOpenHashMap<Material> cells=new Int2ObjectOpenHashMap<>();
        final int[] tops=new int[256];
        int highest=Integer.MIN_VALUE, lowest=Integer.MAX_VALUE;
        Tile(long chunk,List<CartographicMesh> meshes){
            Arrays.fill(tops,Integer.MIN_VALUE);
            var pos=new ChunkPos(chunk);
            var elevations=new it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap();
            elevations.defaultReturnValue(Float.NEGATIVE_INFINITY);
            for(var m:meshes)for(var face:m.byChunk.getOrDefault(chunk,List.of()))raster(pos,face,elevations);
        }
        private void raster(ChunkPos pos,Face f,it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap elevations){
            var d=f.triangle();var a=d.a();var b=d.b();var c=d.c();
            int west=Math.max(pos.getMinBlockX(),(int)Math.floor(Math.min(a.x(),Math.min(b.x(),c.x()))));
            int east=Math.min(pos.getMaxBlockX(),(int)Math.ceil(Math.max(a.x(),Math.max(b.x(),c.x())))-1);
            int north=Math.max(pos.getMinBlockZ(),(int)Math.floor(Math.min(a.z(),Math.min(b.z(),c.z()))));
            int south=Math.min(pos.getMaxBlockZ(),(int)Math.ceil(Math.max(a.z(),Math.max(b.z(),c.z())))-1);
            for(int z=north;z<=south;z++)for(int x=west;x<=east;x++){
                var heights=d.heights(x,z,x+1,z+1);
                if(heights==null)continue;
                int top=(int)Math.ceil(heights[1]-1e-6)-1;
                int bottom=(int)Math.floor(heights[0]-Math.max(d.thickness(),.05)+1e-6);
                int column=((z&15)<<4)|(x&15);
                tops[column]=Math.max(tops[column],top);
                highest=Math.max(highest,top);lowest=Math.min(lowest,bottom);
                for(int y=bottom;y<=top;y++){
                    int cell=(y<<8)|column;
                    var old=cells.get(cell);
                    float elevation=(float)Math.min(y+1,heights[1]);
                    float previous=elevations.get(cell);
                    if(elevation>previous||elevation==previous&&(old==null||f.material().ordinal()>old.ordinal())){
                        cells.put(cell,f.material());elevations.put(cell,elevation);
                    }
                }
            }
        }
        void write(DataOutput out)throws IOException{
            out.writeInt(cells.size());
            for(var it=cells.int2ObjectEntrySet().fastIterator();it.hasNext();){
                var e=it.next();out.writeInt(e.getIntKey());out.writeByte(e.getValue().ordinal());
            }
        }
        Tile(DataInput in)throws IOException{
            Arrays.fill(tops,Integer.MIN_VALUE);
            int count=in.readInt();if(count<0||count>256*4096)throw new IOException("Road tile size");
            for(int i=0;i<count;i++){
                int k=in.readInt(),m=in.readUnsignedByte(),y=k>>8;
                if(m>=MATERIALS.length||Math.abs(y)>8192)throw new IOException("Road tile cell");
                cells.put(k,MATERIALS[m]);tops[k&255]=Math.max(tops[k&255],y);
                highest=Math.max(highest,y);lowest=Math.min(lowest,y);
            }
        }
        BlockState at(int x,int y,int z){
            if(y<lowest||y>highest)return null;
            var material=cells.get((y<<8)|((z&15)<<4)|(x&15));
            return material==null?null:material.state;
        }
    }
}
