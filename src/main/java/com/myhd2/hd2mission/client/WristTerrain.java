package com.myhd2.hd2mission.client;

import com.myhd2.hd2mission.field.WristMap;
import com.myhd2.hd2mission.network.LaunchPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import java.util.BitSet;
import java.util.UUID;

/** The launch survey is already public at the drop table. Re-entry without it only
 * discovers the surface of locally loaded chunks. No work runs on a world thread. */
public final class WristTerrain {
    private WristTerrain(){}
    private static final ResourceLocation ID=ResourceLocation.fromNamespaceAndPath("hd2mission","wrist_terrain");
    private static byte[] pending;
    private static UUID token,attempt;
    private static int ttl,chunk;
    private static WristMap.Surface surface;
    private static DynamicTexture texture;
    private static WristMap.Lens uploaded;
    private static final int DIAMETER=256;
    private static final int CHUNK_SCAN_TOTAL=1033;
    private static final BitSet scannedChunks=new BitSet(CHUNK_SCAN_TOTAL);
    private static boolean dirty;

    public static void prepare(byte[] grid){
        pending=new LaunchPayload.Grid(grid).valid()?grid:null;
        token=null;ttl=20*360;
        chunk=0;scannedChunks.clear();
    }
    public static void commit(UUID mission){
        if(pending!=null && !new LaunchPayload.Grid(pending).token().equals(mission))pending=null;
        token=mission;ttl=20*90;
    }
    public static void clear(){
        release();
        pending=null;token=null;ttl=0;
    }
    /** Keep committed launch survey across Velocity transfer into the mission server. */
    public static void leaveKeepCommitted(){
        release();
        if(token==null){pending=null;ttl=0;}
    }
    private static void release(){
        if(texture!=null)Minecraft.getInstance().getTextureManager().release(ID);
        texture=null;uploaded=null;surface=null;attempt=null;chunk=0;dirty=false;
        scannedChunks.clear();
    }
    static void tick(UUID mission,UUID session,boolean open){
        if(ttl>0 && --ttl==0){pending=null;token=null;}
        if(attempt!=null && !attempt.equals(session))release();
        if(session==null)return;
        if(surface==null && (open || mission.equals(token))){
            surface=new WristMap.Surface(mission.equals(token)?pending:null);
            chunk=0;scannedChunks.clear();dirty=true;
            attempt=session;
            pending=null;token=null;ttl=0;
        }
        if(open)updateChunks();
    }
    private static void updateChunks(){
        if(surface==null || scannedChunks.cardinality()>=CHUNK_SCAN_TOTAL)return;
        var mc=Minecraft.getInstance();
        var level=mc.level;
        if(level==null || mc.player==null)return;
        var pos=new BlockPos.MutableBlockPos();
        // Two tiles per tick. Visit a 3x3 patch around the player immediately on first open.
        // Each sequence slot is attempted once per surface and the scan stops after 1,033 slots.
        int done=0,guard=0;
        while(done<2 && guard<CHUNK_SCAN_TOTAL && scannedChunks.cardinality()<CHUNK_SCAN_TOTAL){
            int seq=chunk;
            chunk=(seq+1)%CHUNK_SCAN_TOTAL;
            guard++;
            if(scannedChunks.get(seq))continue;
            scannedChunks.set(seq);
            done++;
            int cx=seq<9?Math.floorDiv(mc.player.getBlockX(),16)+seq%3-1:((seq-9)&31)-16;
            int cz=seq<9?Math.floorDiv(mc.player.getBlockZ(),16)+seq/3-1:(((seq-9)>>5)&31)-16;
            if(cx < -16 || cx>15 || cz < -16 || cz>15)continue;
            var tile=level.getChunkSource().getChunk(cx,cz,ChunkStatus.FULL,false);
            if(tile==null)continue;
            boolean changed=false;
            for(int dz=0;dz<16;dz++)for(int dx=0;dx<16;dx++){
                int x=cx*16+dx,z=cz*16+dz;
                int y=tile.getHeight(Heightmap.Types.WORLD_SURFACE,dx,dz);
                if(y<level.getMinBuildHeight() || y>=level.getMaxBuildHeight())continue;
                pos.set(x,y,z);
                int rgb=tile.getBlockState(pos).getMapColor(level,pos).col;
                if(rgb!=0 && surface.set(x,z,y,rgb))changed=true;
            }
            if(changed)dirty=true;
        }
    }
    static void draw(GuiGraphics g,WristMap.Frame frame,WristMap.Lens lens){
        if(surface==null)return;
        if(texture==null){
            texture=new DynamicTexture(DIAMETER,DIAMETER,false);
            Minecraft.getInstance().getTextureManager().register(ID,texture);
        }
        if(dirty || !lens.equals(uploaded)){
            var pixels=texture.getPixels();
            if(pixels==null){release();return;}
            for(int v=0;v<DIAMETER;v++)for(int u=0;u<DIAMETER;u++){
                int abgr=surface.abgr(u,v,DIAMETER,lens);
                pixels.setPixelRGBA(u,v,abgr);
            }
            texture.upload();texture.setFilter(true,false);
            dirty=false;uploaded=lens;
        }
        var r=frame.r();
        boolean blend=org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL11.GL_BLEND);
        com.mojang.blaze3d.systems.RenderSystem.enableBlend();
        try {g.blit(ID,frame.x()-r,frame.y()-r,r*2,r*2,0,0,DIAMETER,DIAMETER,DIAMETER,DIAMETER);}
        finally {if(!blend)com.mojang.blaze3d.systems.RenderSystem.disableBlend();}
    }
}
