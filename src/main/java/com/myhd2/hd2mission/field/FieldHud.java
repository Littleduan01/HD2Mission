package com.myhd2.hd2mission.field;

import com.myhd2.hd2mission.field.TacticalMap.Badge;

/** Shared drawing commands for GuiGraphics and the headless layout preview. */
public final class FieldHud {
    private FieldHud() {}
    public interface Pen {
        void box(int x,int y,int w,int h,int argb);
        void text(String value,int x,int y,int maxWidth,int color);
        int width(String value);
        void weaponIcon(int x,int y);
        void reinforcementIcon(int x,int y,boolean empty);
    }
    public static final int IVORY=0xfffff6da, CRITICAL=0xffff3535;
    private static final int SOFT=0xffedd9ab, DIM=0x9ddac69b, EDGE=0x75ffebbb,
            SHADOW=0x9021160b, BLACK=0xff271f16, GOLD=0xffffd471;
    public static int healthColor(float hp,float max){
        return hp<max/10f?CRITICAL:IVORY;
    }
    public record Layout(int width,int height,float scale,int left,int baseline) {
        public static Layout fit(int w,int h){
            float scale=Math.max(.5f,Math.min(w/620f,h/540f));
            int width=(int)(w/scale),height=(int)(h/scale);
            return new Layout(width,height,scale,Math.max(15,Math.min(34,width/36)),height-39);
        }
    }
    private static void outline(Pen g,int x,int y,int w,int h,int color){
        g.box(x,y,w,1,color);g.box(x,y+h-1,w,1,color);
        g.box(x,y+1,1,h-2,color);g.box(x+w-1,y+1,1,h-2,color);
    }
    private static void bracket(Pen g,int x,int y,int h,boolean right,int color){
        g.box(x,y,1,h,color);
        int a=x-(right?3:0);
        g.box(a,y,4,1,color);g.box(a,y+h-1,4,1,color);
    }
    private static void key(Pen g,String label,int x,int y,int width){
        g.box(x-1,y-1,width+2,13,SHADOW);
        g.box(x,y+1,width,11,DIM);g.box(x,y,width,10,IVORY);
        g.text(label,x+Math.max(1,(width-g.width(label))/2),y+1,width-2,BLACK);
    }
    private static void badge(Pen g,Badge b,int x,int y){
        int color=b.tint().rgb;
        g.box(x,y,22,13,SHADOW);
        outline(g,x,y,22,13,color);
        g.box(x,y,2,13,color);
        g.text(b.tag(),x+5,y+3,16,color);
    }
    private static void health(Pen g,int x,int y,int w,float value,float max,int h){
        int amount= Math.clamp(Math.round(w*value/Math.max(.001f,max)),value>0?1:0,w);
        g.box(x-2,y-2,w+4,h+4,SHADOW);
        g.box(x,y,w,h,0x66cdbb92);
        if(amount>0)g.box(x,y,amount,h,healthColor(value,max));
        bracket(g,x-2,y-3,h+6,false,IVORY);bracket(g,x+w+1,y-3,h+6,true,IVORY);
    }
    /** Fixed centre, equal loss at each end. The empty track itself flashes when no fill remains. */
    public static void endurance(Pen g,Layout l,int percent,boolean sprint,boolean recovering,long ms){
        if(percent>=100 && !sprint)return;
        int cx=l.width()/2,y=l.height()-6,extent=Math.min(148,l.width()/5);
        int half=Math.round(extent*Math.clamp(percent,0,100)/100f);
        int pulse=(int)(165+90*Math.cos(ms*Math.PI/450));
        g.box(cx-extent-1,y-1,extent*2+2,4,SHADOW);
        g.box(cx-extent,y,extent*2,2,0x45ffffff);
        if(percent<=0)g.box(cx-extent,y,extent*2,2,(pulse<<24)|0xff3232);
        else g.box(cx-half,y,half*2,2,recovering?(pulse<<24)|0xffffff:0xffffffff);
    }
    public static void teammate(Pen g,Layout l,int index,Badge b,String name,String distance,int hp,boolean waiting){
        int x=l.left(),y=l.baseline()-50-index*21;
        badge(g,b,x,y);
        g.text(name,x+28,y-1,90,b.tint().rgb);
        if(waiting)g.text("待增援",x+123,y,48,GOLD);
        else {
            g.text(distance,x+123,y,44,SOFT);
            health(g,x+29,y+12,86,hp,100,2);
        }
    }
    public static void player(Pen g,Layout l,Badge b,float hp,float max,int stamina,
                              int needles,int capacity,String medical,int progress,String pose){
        int x=l.left(),y=l.baseline();
        bracket(g,x-17,y-29,47,false,EDGE);
        g.box(x-11,y+4,2,6,b.tint().rgb);g.box(x-9,y+5,2,4,b.tint().rgb);g.box(x-7,y+6,2,2,b.tint().rgb);
        badge(g,b,x,y);
        health(g,x+29,y+4,96,hp,max,5);
        if(capacity>0){
            int a=x+133;
            // Syringe with plunger, finger grip and needle.
            g.box(a,y+6,6,1,SOFT);g.box(a+5,y+5,3,3,SOFT);
            g.box(a+8,y+4,10,5,SOFT);g.box(a+18,y+3,1,7,SOFT);
            g.box(a+19,y+5,3,3,SOFT);g.box(a+22,y+4,1,5,SOFT);
            String n="×"+needles;
            g.text(n,a+27,y+3,23,needles==0?GOLD:IVORY);
            g.text("/"+capacity,a+27+g.width(n),y+3,24,SOFT);
            if(!medical.isEmpty())g.text(medical,a+27,y+14,68,GOLD);
            if(progress>=0){
                g.box(a,y+14,23,2,SHADOW);
                if(progress>0)g.box(a,y+14,Math.min(23,progress*23/100+1),2,IVORY);
            }
        }
        if(!pose.isEmpty())g.text(pose,x+29,y+19,90,SOFT);
    }
    public static void grenade(Pen g,Layout l,String button,String type,int count,int max){
        int x=l.left()+1,y=l.baseline()-23;
        key(g,button,x,y,14);
        g.text(type,x+32,y+1,23,SOFT);
        g.text(count+"/"+max,x+56,y+1,29,count==0?GOLD:IVORY);
        g.box(x+82,y-2,1,15,EDGE);
    }
    public static void weapon(Pen g,Layout l,String slot,String item,String rounds,String reserve,String mode){
        int x=l.left()+90,y=l.baseline()-23;
        key(g,slot,x,y,12);
        if(rounds.isEmpty()){
            g.weaponIcon(x+19,y-2);
            g.text(item,x+69,y+1,132,IVORY);return;
        }
        // Curved magazine and reserve column.
        g.box(x+19,y,6,3,SOFT);g.box(x+19,y+4,6,3,SOFT);
        g.box(x+20,y+7,6,3,SOFT);g.box(x+21,y+10,6,2,SOFT);
        g.text(rounds,x+31,y+1,50,IVORY);
        int sep=x+36+Math.min(g.width(rounds),50);
        g.box(sep,y-2,1,15,EDGE);
        g.text(reserve,sep+6,y+1,31,SOFT);
        int a=sep+11+Math.min(g.width(reserve),31);
        g.weaponIcon(a,y-2);
        g.text(mode,a+49,y+1,38,SOFT);
    }
    public static void reserve(Pen g,Layout l,int count,int seconds){
        int x=l.left(),y=17;
        g.reinforcementIcon(x,y,count==0);
        String n=""+count;
        int w=Math.max(10,g.width(n)+3);
        key(g,n,x+26-w,y+14,w);
        String timer=countdown(count,seconds);
        if(!timer.isEmpty()){
            int width=g.width(timer),left=x+(23-width)/2;
            g.box(left-3,y+28,width+6,13,SHADOW);
            g.text(timer,left,y+30,width,0xffff4842);
        }
    }
    public static String countdown(int count,int seconds){
        if(count>0 || seconds<=0)return "";
        return "0"+seconds/60+":"+(seconds%60<10?"0":"")+seconds%60;
    }
    public static void objective(Pen g,Layout l,int index,String title,String detail,int percent,boolean primary,boolean done){
        objective(g,l,index,title,detail,percent,primary,done,17);
    }
    /** Variant with explicit layout top Y for row 0 (ClientHudRouter pushes it below SocialHud's pill). */
    public static void objective(Pen g,Layout l,int index,String title,String detail,int percent,boolean primary,boolean done,int topY){
        int right=l.width()-l.left(),x=right-182,y=topY+index*34;
        int accent=done?0xff97f3c3:primary?GOLD:IVORY;
        bracket(g,right+14,y-3,31,true,EDGE);
        g.text(title,x,y,128,accent);
        String pct=percent+"%";
        g.text(pct,right-16-g.width(pct),y,34,IVORY);
        g.text(detail,x,y+12,176,IVORY);
        g.box(x,y+24,180,2,0x65fff1d3);
        if(percent>0)g.box(x,y+24,Math.clamp(percent*180/100,1,180),2,accent);
        g.box(x,y+23,1,4,IVORY);g.box(x+179,y+23,1,4,IVORY);
        for(int i=-5;i<=5;i++){
            int dx=5-Math.abs(i);
            g.box(right-6-dx,y+4+i,2,1,accent);g.box(right-6+dx,y+4+i,2,1,accent);
        }
    }
    public static void mapKey(Pen g,Layout l,String label){
        int x=l.width()-l.left()-11,y=l.height()-53;
        // Three leaves of a folded map.
        for(int i=0;i<3;i++)for(int col=0;col<7;col++){
            int dy=(i==1?col:6-col)/2;
            g.box(x+i*8+col,y+dy,1,15,i==1?0xffd7c7a6:IVORY);
        }
        int width=Math.clamp(g.width(label)+5,25,62);
        key(g,label,x+11-width/2,y+23,width);
    }
}
