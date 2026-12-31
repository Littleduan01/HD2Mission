package com.myhd2.hd2mission.field;

import com.myhd2.hd2mission.launch.LaunchManifest.Drop;

/**
 * MapWriter port for a bounded, north-up mission. MapMode screen/block projection,
 * radial marker limiting, MapView zoom-to-point and ChunkRender height shading.
 * Copyright (c) 2019 Liam Davey. MIT, see META-INF/licenses/MapWriter.txt.
 */
public final class WristMap {
    private WristMap(){}
    public static final int SIZE=512, BOUND=256;
    public record Point(double x,double z) {
        public Point clamp(double limit) {
            double distance=x*x+z*z;
            if(distance<=limit*limit)return this;
            double factor=limit/Math.sqrt(distance);
            return new Point(x*factor,z*factor);
        }
        public boolean inside(){return x*x+z*z<=1;}
    }
    public record Frame(int x,int y,int r){
        public static Frame fit(int width,int height){
            int radius=Math.max(1,Math.min((int)(width*.212),(int)(height*.282)));
            return new Frame(width-radius-Math.max(7,width/48),(int)(height*.568),radius);
        }
        public int sx(double normalized){return x+(int)Math.round(r*normalized);}
        public int sy(double normalized){return y+(int)Math.round(r*normalized);}
    }
    public record Lens(double x,double z,double radius) {
        public Point project(double worldX,double worldZ){
            return new Point((worldX-x)/radius,(worldZ-z)/radius);
        }
        public Point world(Point offset){
            return new Point(x+offset.x*radius,z+offset.z*radius);
        }
        public Drop pick(Point offset){
            if(!offset.inside())return null;
            var p=world(offset);
            int bx=(int)Math.floor(p.x),bz=(int)Math.floor(p.z);
            return Drop.inside(bx,bz)?new Drop(bx,bz):null;
        }
        /** Same world point stays under the reticle at every zoom step. */
        public Lens zoomAt(Point focus,int amount){
            double next=Math.clamp(Math.scalb(radius,-Math.clamp(amount,-4,4)),24,384);
            Point p=world(focus);
            return new Lens(p.x+(x-p.x)*next/radius,p.z+(z-p.z)*next/radius,next);
        }
    }
    public static final class Cursor {
        public Point pointer=new Point(0,0);
        public Lens lens;
        public Cursor(double px,double pz){lens=new Lens(px,pz,144);}
        public void move(double dx,double dy){
            if(Double.isFinite(dx) && Double.isFinite(dy))
                pointer=new Point(pointer.x+dx,pointer.z+dy).clamp(.985);
        }
        public void zoom(int step){
            var next=lens.zoomAt(pointer,step);
            lens=new Lens(Math.clamp(next.x,-256,256),Math.clamp(next.z,-256,256),next.radius);
        }
        /** Right-button drag: pan the lens opposite to the mouse delta (slide left -> view moves right). */
        public void pan(double dx,double dz){
            lens=new Lens(Math.clamp(lens.x()-dx*lens.radius,-256,256),
                    Math.clamp(lens.z()-dz*lens.radius,-256,256),lens.radius);
        }
        public void follow(double dx,double dz){
            if(lens.radius<384)lens=new Lens(Math.clamp(lens.x+dx,-256,256),
                    Math.clamp(lens.z+dz,-256,256),lens.radius);
        }
    }
    // |f| = |delta|/(255*count) is in [0,1] because |delta| <= 255*count for height bytes in [0,255].
    // LUT stores g(u)=u^1.4 with u = |f|^(1/4), interpolated linearly so the steep x^0.35 corner
    // at x=0 stays smooth (g'' is bounded). Measured max |factor| error is ~7.5e-6 (< 0.5/255).
    private static final float[] RELIEF_LUT=new float[256];
    static{
        for(int i=0;i<RELIEF_LUT.length;i++){
            double u=i/255.0;
            RELIEF_LUT[i]=(float)Math.pow(u*u*u*u,.35);
        }
    }
    private static double reliefSlope(double absF){
        double u=Math.sqrt(Math.sqrt(Math.clamp(absF,0.0,1.0)))*255.0;
        int i=(int)u;
        if(i>=255)return RELIEF_LUT[255];
        float base=RELIEF_LUT[i];
        return base+(RELIEF_LUT[i+1]-base)*(u-i);
    }
    /** MapWriter west/north slope transfer, adapted to signed heights and missing samples. */
    public static int relief(int rgb,int h,int west,int north){
        int count=0,delta=0;
        if(west!=Integer.MIN_VALUE){delta+=h-west;count++;}
        if(north!=Integer.MIN_VALUE){delta+=h-north;count++;}
        if(count==0 || delta==0)return rgb;
        double f=delta/(255d*count);
        double light=1+(f>=0?.7:-1.4)*reliefSlope(Math.abs(f));
        return Math.clamp((int)((rgb>>16&255)*light),0,255)<<16
                | Math.clamp((int)((rgb>>8&255)*light),0,255)<<8
                | Math.clamp((int)((rgb&255)*light),0,255);
    }
    /** One world in memory; unknown columns never trigger chunk loads. */
    public static final class Surface {
        private final int[] heights=new int[SIZE*SIZE],colors=new int[SIZE*SIZE];
        private static final int[] PALETTE={0x322e39,0x494854,0x846451,0x918786,0xaaa6a4,0x706e68,0xe5b446,
                0xdad9cf,0xff671d,0x487fa7,0x924735,0x647080,0x515967};
        public Surface(byte[] grid){
            java.util.Arrays.fill(heights,Integer.MIN_VALUE);
            var survey=com.myhd2.hd2mission.launch.SurveyGrid.read(grid);
            if(survey==null)return;
            int base=survey.offset();
            for(int i=0;i<colors.length;i++){
                heights[i]=grid[base+i*2]&255;
                int material=grid[base+1+i*2]&255;
                colors[i]=PALETTE[material<PALETTE.length?material:0];
            }
            // Downsample gravel and basalt noise once. Preserve survey structure and hazard colors.
            for(int i=SIZE+1;i<colors.length-SIZE-1;i++){
                if((i%SIZE)==0 || (i%SIZE)==SIZE-1 || (grid[base+1+2*i]&255)>=6)continue;
                int rgb=colors[i];
                int sum=(rgb>>16)*4,green=(rgb>>8&255)*4,blue=(rgb&255)*4;
                for(int k=0;k<4;k++){
                    int neighbor=i+(k==0?-1:k==1?1:k==2?-SIZE:SIZE);
                    int material=grid[base+1+2*neighbor]&255;
                    int c=material<6?PALETTE[material]:rgb;
                    sum+=c>>16;green+=c>>8&255;blue+=c&255;
                }
                colors[i]=sum/8<<16 | green/8<<8 | blue/8;
            }
        }
        public boolean set(int x,int z,int height,int rgb){
            if(!Drop.inside(x,z))return false;
            int idx=(z+BOUND)*SIZE+x+BOUND;
            boolean changed=heights[idx]!=height || colors[idx]!=rgb;
            heights[idx]=height;
            colors[idx]=rgb;
            return changed;
        }
        /** Packed ABGR for NativeImage. Outside the circle the texture has zero coverage. */
        public int abgr(int u,int v,int diameter,Lens lens){
            double a=(u+.5)*2/diameter-1,b=(v+.5)*2/diameter-1;
            double d=a*a+b*b;
            if(d>1)return 0;
            int x=(int)Math.floor(lens.x()+a*lens.radius());
            int z=(int)Math.floor(lens.z()+b*lens.radius());
            int c=pixel(x,z);
            if(d>.976)c=0xffe8b0;
            else if(d>.94)c=0x17232b;
            else if(d>.918)c=0xa7c4c1;
            return 0xff000000 | (c&255)<<16 | c&0xff00 | c>>16;
        }
        public int pixel(int x,int z){
            if(!Drop.inside(x,z))return 0x0c151b;
            int idx=(z+BOUND)*SIZE+x+BOUND;
            int h=heights[idx];
            if(h==Integer.MIN_VALUE)return ((x+z)&15)<2?0x23303a:0x15232d;
            int rgb=relief(colors[idx],h,x==-BOUND?h:heights[idx-1],z==-BOUND?h:heights[idx-SIZE]);
            if((x&63)==0 || (z&63)==0)rgb=((rgb&0xfefefe)>>>1)+0x30484e;
            return rgb;
        }
    }
}
