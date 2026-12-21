package com.sora.splineroads.editor;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.*;
import net.minecraft.world.phys.Vec3;

/** Value-only interchange. Only Request is accepted from a client. The authoritative
 * spans and their sampled alignment come from the server's MTR RailMath. */
public record MetroPlan(Request request,Direction forward,List<Span> spans,Origin origin,boolean markers,List<BlockPos> passage) {
    public MetroPlan(Request request,Direction forward,List<Span> spans,Origin origin,boolean markers){
        this(request,forward,spans,origin,markers,List.of());
    }
    public MetroPlan(Request request,Direction forward,List<Span> spans,Origin origin){this(request,forward,spans,origin,false);}
    public MetroPlan(Request request,Direction forward,List<Span> spans){this(request,forward,spans,null);}
    public record Origin(BlockPos min,BlockPos max,String name) {
        CompoundTag save(){
            var t=new CompoundTag();
            t.put("Min",NbtUtils.writeBlockPos(min));t.put("Max",NbtUtils.writeBlockPos(max));
            t.putString("Name",name);return t;
        }
        static Origin read(CompoundTag t){
            return new Origin(NbtUtils.readBlockPos(t,"Min").orElseThrow(),NbtUtils.readBlockPos(t,"Max").orElseThrow(),t.getString("Name"));
        }
    }
    public enum Style { LIGHT, GALLERY, ARCH }
    public enum Level { GROUND, ELEVATED, UNDERGROUND }
    public enum Kind { MAIN, PLATFORM, TURNBACK, ACCESS }
    public record Stop(BlockPos surface,String name,Level level,int offset,boolean island,String one,String two,
                       int length,int width,List<BlockPos> exits,boolean overRoad,
                       Style entryStyle,Style platformStyle,Style hallStyle,List<Integer> turns) {
        public Stop(BlockPos surface,String name,Level level,int offset,boolean island,String one,String two,
                    int length,int width,List<BlockPos> exits,boolean overRoad,Style entryStyle,Style platformStyle,Style hallStyle){
            this(surface,name,level,offset,island,one,two,length,width,exits,overRoad,entryStyle,platformStyle,hallStyle,List.of());
        }
        public Stop(BlockPos surface,String name,Level level,int offset,boolean island,String one,String two,
                    int length,int width,List<BlockPos> exits,boolean overRoad){
            this(surface,name,level,offset,island,one,two,length,width,exits,overRoad,Style.LIGHT,Style.LIGHT,Style.LIGHT);
        }
        public Stop{
            exits=List.copyOf(exits);
            turns=turns.isEmpty()?Collections.nCopies(exits.size(),0):List.copyOf(turns);
            if(turns.size()!=exits.size()||turns.stream().anyMatch(t->t<0||t>4))
                throw new IllegalArgumentException("入口和方向不匹配，请重新选择入口");
        }
        /** Direction walking in from the street. Zero keeps the automatic layout in older saves. */
        public Direction travel(int index){
            if(exits.isEmpty())return null;
            return switch(turns.get(index)){
                case 1->Direction.NORTH;case 2->Direction.EAST;case 3->Direction.SOUTH;case 4->Direction.WEST;
                default->null;
            };
        }
        public Stop(BlockPos surface,String name,Level level,int offset,boolean island,String one,String two){
            this(surface,name,level,offset,island,one,two,0,island?9:7,List.of(),false);
        }
        public Stop surveyed(String label,int metres,boolean road){
            return new Stop(surface,label,level,offset,island,one,two,metres,width,exits,road,entryStyle,platformStyle,hallStyle,turns);
        }
        public int y(){return surface.getY()+offset;}
        public BlockPos center(){return surface.atY(y());}
        public int trackOffset(int track){
            return island?(track==1?width/2+2:-((width-1)/2+2)):(track==1?3:-3);
        }
        public int spacing(){return trackOffset(1);}
        public int hallY(){return y()+(level==Level.ELEVATED?-7:7);}
        public int halfWidth(){return island?width/2+8:width+10;}
        CompoundTag save(){
            var t=new CompoundTag();
            t.putLong("At",surface.asLong());t.putString("Name",name);t.putString("Type",level.name());
            t.putInt("Offset",offset);t.putBoolean("Island",island);
            t.putString("One",one);t.putString("Two",two);
            if(entryStyle!=Style.LIGHT)t.putString("EntryStyle",entryStyle.name());
            if(platformStyle!=Style.LIGHT)t.putString("PlatformStyle",platformStyle.name());
            if(hallStyle!=Style.LIGHT)t.putString("HallStyle",hallStyle.name());
            if(length!=0||overRoad||!exits.isEmpty()||width!=(island?9:7)){
                t.putInt("Metres",length);t.putInt("PlatformWidth",width);
                t.putLongArray("Exits",exits.stream().mapToLong(BlockPos::asLong).toArray());
                if(turns.stream().anyMatch(v->v!=0))t.putIntArray("ExitTurns",turns);
                t.putBoolean("OverRoad",overRoad);
            }
            return t;
        }
        private static Style style(CompoundTag t,String key){
            return t.contains(key)?Style.valueOf(t.getString(key)):Style.LIGHT;
        }
        static Stop read(CompoundTag t){
            return new Stop(BlockPos.of(t.getLong("At")),t.getString("Name"),Level.valueOf(t.getString("Type")),
                    t.getInt("Offset"),t.getBoolean("Island"),t.getString("One"),t.getString("Two"),
                    t.getInt("Metres"),t.contains("PlatformWidth")?t.getInt("PlatformWidth"):t.getBoolean("Island")?9:7,
                    Arrays.stream(t.getLongArray("Exits")).mapToObj(BlockPos::of).toList(),t.getBoolean("OverRoad"),
                    style(t,"EntryStyle"),style(t,"PlatformStyle"),style(t,"HallStyle"),Arrays.stream(t.getIntArray("ExitTurns")).boxed().toList());
        }
    }
    public enum Mode { SINGLE, LINK, GROUP, EXTEND }
    /** Coordinates and lengths are always resolved again from the server registry. */
    public record Site(UUID id,Stop stop,int length,Direction forward,UUID root,List<BlockPos> transfer){
        // Completed platform groups remember their two paid concourse sockets.
        // No history page or MTR object is needed to pick an unused socket.
        public Site{transfer=List.copyOf(transfer);}
        public Site(UUID id,Stop stop,int length,Direction forward,UUID root){this(id,stop,length,forward,root,List.of());}
        public Site(UUID id,Stop stop,int length,Direction forward){this(id,stop,length,forward,id);}
        public int suggestedOffset(Level level,int side){
            if(level==Level.GROUND)return 0;
            if(side!=0&&level==stop.level())return stop.offset();
            if(level==Level.UNDERGROUND)return side==0&&stop.level()==level?stop.offset()-16:-16;
            if(side!=0)return 16;
            return switch(stop.level()){
                case UNDERGROUND -> 16;
                case GROUND -> 22;
                case ELEVATED -> stop.offset()+18;
            };
        }
        public Stop extension(boolean island,int length,int width,String one,String two,int side){
            return extension(island,length,width,one,two,side,stop.level(),stop.offset(),forward);
        }
        public Stop extension(boolean island,int length,int width,String one,String two,int side,
                              Level level,int offset,Direction direction){
            if(side==0)return new Stop(stop.surface(),stop.name(),level,offset,island,one,two,length,width,List.of(),false);
            int half=island?width/2+8:width+10;
            if(direction.getAxis()!=forward.getAxis())half=Math.max(half,length/2+5);
            var cross=forward.getClockWise();
            int gap=stop.halfWidth()+16;
            // A road can put the original stair on the far sidewalk. Keep
            // its five-wide landing outside the new concourse and its wall.
            for(var exit:stop.exits()){
                var d=exit.subtract(stop.surface());
                int lateral=side*(d.getX()*cross.getStepX()+d.getZ()*cross.getStepZ());
                if(lateral>0)gap=Math.max(gap,lateral+4);
            }
            if(stop.turns().stream().anyMatch(v->v!=0))gap=MetroAccess.extensionGap(stop,forward,side,gap);
            var position=stop.surface().relative(cross,side*(gap+half));
            return new Stop(position,stop.name(),level,offset,island,one,two,length,width,List.of(),false);
        }
        public CompoundTag save(){
            var t=stop.save();
            if(!id.equals(root))t.putUUID("Root",root);
            if(!transfer.isEmpty())t.putLongArray("Transfer",transfer.stream().mapToLong(BlockPos::asLong).toArray());
            t.putUUID("Project",id);t.putInt("Length",length);t.putString("Direction",forward.name());
            return t;
        }
        public static Site read(CompoundTag t){
            var id=t.getUUID("Project");
            return new Site(id,Stop.read(t),t.getInt("Length"),Direction.valueOf(t.getString("Direction")),
                    t.hasUUID("Root")?t.getUUID("Root"):id,
                    Arrays.stream(t.getLongArray("Transfer")).mapToObj(BlockPos::of).toList());
        }
        public BlockPos platform(int side,int track){
            return stop.center().relative(forward,side*(length/2)).relative(forward.getClockWise(),stop.trackOffset(track));
        }
        public BlockPos node(int side,int track){return platform(side,track).relative(forward,side*4);}
    }
    public record Request(List<Stop> stops,int length,BlockPos siding,Mode mode,Direction direction,
                          List<Site> sites,boolean access,boolean turnback) {
        public Request{stops=List.copyOf(stops);sites=List.copyOf(sites);}
        public boolean corner(){
            return mode==Mode.LINK&&sites.size()==2&&sites.get(0).forward()!=sites.get(1).forward();
        }
        /** Sign of travel from A to B in each station's own grid. Platform
         * numbering never changes, even when leaving via the negative end. */
        public int sign(int index){
            if(!corner())return 1;
            var axis=sites.get(index).forward().getAxis();
            return sites.get(1).stop().center().get(axis)<sites.get(0).stop().center().get(axis)?-1:1;
        }
        public int track(int index,int through){return sign(index)>0?through:3-through;}
        public int linkSide(int index){return index==0?sign(0):-sign(1);}
        public int length(int index){
            if(mode==Mode.LINK)return sites.get(index).length();
            var n=stops.get(index).length();
            return n==0?length:n;
        }
        public Request(List<Stop> stops,int length,BlockPos siding){
            this(stops,length,siding,Mode.GROUP,Direction.EAST,List.of(),true,true);
        }
        public CompoundTag save(){
            var t=new CompoundTag();var rows=new ListTag();
            for(var s:stops)rows.add(s.save());
            t.put("Stops",rows);t.putInt("Length",length);
            if(mode!=Mode.GROUP){
                t.putString("Mode",mode.name());t.putString("Direction",direction.name());
                t.putBoolean("Access",access);t.putBoolean("Turnback",turnback);
                var refs=new ListTag();for(var site:sites)refs.add(site.save());t.put("Sites",refs);
            }
            if(siding!=null)t.putLong("Siding",siding.asLong());
            return t;
        }
        public static Request read(CompoundTag t){
            var rows=t.getList("Stops",Tag.TAG_COMPOUND);
            var stops=new ArrayList<Stop>();
            for(var row:rows)stops.add(Stop.read((CompoundTag)row));
            var siding=t.contains("Siding")?BlockPos.of(t.getLong("Siding")):null;
            if(!t.contains("Mode"))return new Request(stops,t.getInt("Length"),siding);
            var sites=new ArrayList<Site>();
            for(var site:t.getList("Sites",Tag.TAG_COMPOUND))sites.add(Site.read((CompoundTag)site));
            return new Request(stops,t.getInt("Length"),siding,Mode.valueOf(t.getString("Mode")),
                    Direction.valueOf(t.getString("Direction")),sites,t.getBoolean("Access"),t.getBoolean("Turnback"));
        }
    }
    public record Span(BlockPos from,BlockPos to,int angle1,int angle2,Kind kind,int station,int track,List<Vec3> samples) {
        public Span{samples=List.copyOf(samples);}
        CompoundTag save(){
            var t=new CompoundTag();
            t.putLong("From",from.asLong());t.putLong("To",to.asLong());t.putInt("A",angle1);t.putInt("B",angle2);
            t.putString("Kind",kind.name());t.putInt("Station",station);t.putInt("Track",track);
            long[] xyz=new long[samples.size()*3];int n=0;
            for(var v:samples){
                xyz[n++]=Double.doubleToLongBits(v.x);xyz[n++]=Double.doubleToLongBits(v.y);xyz[n++]=Double.doubleToLongBits(v.z);
            }
            t.putLongArray("Path",xyz);return t;
        }
        static Span read(CompoundTag t){
            long[] xyz=t.getLongArray("Path");var path=new ArrayList<Vec3>();
            for(int i=0;i<xyz.length;i+=3)path.add(new Vec3(Double.longBitsToDouble(xyz[i]),Double.longBitsToDouble(xyz[i+1]),Double.longBitsToDouble(xyz[i+2])));
            return new Span(BlockPos.of(t.getLong("From")),BlockPos.of(t.getLong("To")),t.getInt("A"),t.getInt("B"),
                    Kind.valueOf(t.getString("Kind")),t.getInt("Station"),t.getInt("Track"),path);
        }
    }
    public MetroPlan{spans=List.copyOf(spans);passage=List.copyOf(passage);}
    public CompoundTag save(){
        var t=request.save();t.putString("Forward",forward.name());var rows=new ListTag();
        for(var s:spans)rows.add(s.save());
        if(markers)t.putBoolean("Markers",true);
        if(!passage.isEmpty())t.putLongArray("Passage",passage.stream().mapToLong(BlockPos::asLong).toArray());
        if(origin!=null)t.put("Origin",origin.save());
        t.put("Rails",rows);return t;
    }
    public static MetroPlan read(CompoundTag t){
        var spans=new ArrayList<Span>();
        for(var row:t.getList("Rails",Tag.TAG_COMPOUND))spans.add(Span.read((CompoundTag)row));
        return new MetroPlan(Request.read(t),Direction.valueOf(t.getString("Forward")),spans,
                t.contains("Origin")?Origin.read(t.getCompound("Origin")):null,t.getBoolean("Markers"),
                Arrays.stream(t.getLongArray("Passage")).mapToObj(BlockPos::of).toList());
    }
}
