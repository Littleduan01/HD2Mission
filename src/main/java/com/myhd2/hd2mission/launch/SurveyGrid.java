package com.myhd2.hd2mission.launch;

import java.nio.ByteBuffer;
import java.util.*;

/** Shared decoder for the server PDC, launch table and wrist. Never infer a v2
 * marker count or the location of the terrain buffer from an unchecked byte. */
public record SurveyGrid(UUID token, UUID layoutId, String digest, List<Marker> markers, int offset) {
    public static final int PIXELS = 512 * 512 * 2;
    public static final int LEGACY = 32 + PIXELS;
    public static final int LIMIT = 69 + 9*5 + PIXELS;
    public record Marker(int x,int z,int kind) {}
    public static SurveyGrid read(byte[] data) {
        if (data==null || data.length>LIMIT || data.length!=LEGACY && data.length<PIXELS+74) return null;
        var b=ByteBuffer.wrap(data);
        var token=id(b);
        boolean legacy=data.length==LEGACY;
        UUID layout=null;
        String digest=null;
        int n=4;
        if(!legacy) {
            if(b.getInt()!=0x48443232) return null;
            layout=id(b);
            if(layout.equals(new UUID(0,0)) || token.equals(new UUID(0,0))) return null;
            byte[] hash=new byte[32];
            b.get(hash);
            digest=HexFormat.of().formatHex(hash);
            n=b.get()&255;
            if(n<1 || n>9 || b.remaining()!=5*n+PIXELS) return null;
        }
        List<Marker> markers=new ArrayList<>(n);
        int exits=0,mains=0;
        for(int i=0;i<n;i++) {
            int x=b.getShort(), z=b.getShort();
            int kind=legacy?(i==1?2:i==2?1:0):b.get()&255;
            if(x< -256 || x>255 || z< -256 || z>255 || kind>2) return null;
            if(!legacy && markers.stream().anyMatch(p->p.x==x && p.z==z)) return null;
            if(kind==2) exits++;
            if(kind==1) mains++;
            markers.add(new Marker(x,z,kind));
        }
        return exits!=1 || mains==0 ? null : new SurveyGrid(token,layout,digest,List.copyOf(markers),b.position());
    }
    private static UUID id(ByteBuffer b){return new UUID(b.getLong(),b.getLong());}
}
