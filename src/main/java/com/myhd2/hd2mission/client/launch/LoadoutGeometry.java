package com.myhd2.hd2mission.client.launch;

/** One logical coordinate system for all four columns, including mouse hit tests at small GUI sizes. */
final class LoadoutGeometry {
    static final int BOOSTER=4, GEAR=5, READY=6;
    record Box(int x,int y,int w,int h) {
        int cx(){return x+w/2;}
        int cy(){return y+h/2;}
        int right(){return x+w;}
        int bottom(){return y+h;}
        boolean contains(int a,int b){return a>=x && a<right() && b>=y && b<bottom();}
    }
    final int width,height,top,bottom,first,card,gap,side,ready,slots,tasks,taskSide,gear;
    final float scale;
    LoadoutGeometry(int screenWidth,int screenHeight) {
        int w=Math.max(1,screenWidth),h=Math.max(1,screenHeight);
        float small=Math.min(w/520f,h/300f);
        scale=small<1?small:Math.max(1,Math.min(w/810f,h/456f));
        width=Math.round(w/scale);
        height=Math.round(h/scale);
        gap=Math.clamp(width/38,10,22);
        card=Math.min(205,(width-2*Math.clamp(width/32,12,26)-3*gap)/4);
        first=(width-4*card-3*gap)/2;
        int box=Math.min(height-73,360);
        top=(height-box)/2-3;
        bottom=top+box;
        ready=bottom-Math.clamp(height/20,16,23);
        side=(card-19)/5;
        slots=ready-5-side;
        taskSide=Math.clamp(side*2/3,13,24);
        tasks=slots-taskSide-7;
        gear=tasks-34;
    }
    int cursor(double pixel){return (int)Math.floor(pixel/scale);}
    int left(int col){return first+(card+gap)*col;}
    Box header(int col){return new Box(left(col),top,card,31);}
    Box portrait(int col){return new Box(left(col)+3,top+32,card-6,gear-top-34);}
    Box config(int col){return new Box(left(col)+1,gear,card-2,17);}
    Box slot(int col,int slot) {
        int x=left(col)+(card-5*side-9)/2;
        return new Box(x+slot*(side+2)+(slot==BOOSTER?1:0),slots,side,side);
    }
    Box mission(int col,int slot){return new Box(left(col)+6+slot*(taskSide+4),tasks,taskSide,taskSide);}
    Box bar(int col){return new Box(left(col),ready,card,bottom-ready);}
    Box chooseBooster(){return new Box(width/2-91,height/2+20,182,20);}
    int hot(int col,int x,int y) {
        if(col<0 || col>=4)return -1;
        if(config(col).contains(x,y))return GEAR;
        if(bar(col).contains(x,y))return READY;
        for(int i=0;i<=BOOSTER;i++)if(slot(col,i).contains(x,y))return i;
        return -1;
    }
}
