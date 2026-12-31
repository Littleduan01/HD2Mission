package com.myhd2.hd2mission.client.starmap;

import com.myhd2.hd2mission.client.starmap.StarProjection.Point;
import java.util.List;

/** Resolve labels after the finite-distance/occlusion checks. A label can
 * never make a hidden location clickable, or cover a neighbouring marker. */
final class SectorLabels {
    static final int HEIGHT = 25;

    record Tag(Point pin, String title, String faction, int x, int y, int width) {
        boolean contains(double px, double py) {
            return px>=x && px<x+width && py>=y && py<y+HEIGHT;
        }
    }

    static void place(List<Tag> placed,List<Point> pins,Point pin,String title,String faction,
                      int size,int width,int height) {
        int px=(int)Math.round(pin.pixel().x()), py=(int)Math.round(pin.pixel().y());
        int gap=(int)Math.ceil(pin.pixel().r())+3;
        int center=px-size/2;
        for (int i=0;i<4;i++) {
            int x=i<2 ? center : i==2 ? px+gap : px-size-gap;
            int y=i>=2 ? py-HEIGHT/2 : i==0 ? py-HEIGHT-gap : py+gap;
            x=Math.clamp(x,3,Math.max(3,width-size-3));
            y=Math.clamp(y,30,Math.max(30,height-HEIGHT-22));
            if (clear(placed,pins,x,y,size)) {
                placed.add(new Tag(pin,title,faction,x,y,size));
                return;
            }
        }
        // When several pins converge near a limb, keep readable edge rows.
        for (int y=30;y+HEIGHT<=height-22;y+=HEIGHT+2) {
            for (int i=0;i<2;i++) {
                int x=(px<width/2)==(i==0) ? 3 : width-size-3;
                if (clear(placed,pins,x,y,size)) {
                    placed.add(new Tag(pin,title,faction,x,y,size));
                    return;
                }
            }
        }
    }

    private static boolean clear(List<Tag> placed,List<Point> pins,int x,int y,int width) {
        for (var prev : placed)
            if (x<prev.x+prev.width+2 && x+width+2>prev.x && y<prev.y+HEIGHT+2 && y+HEIGHT+2>prev.y) return false;
        for (var point : pins) {
            var p=point.pixel();
            double margin=p.r()+1;
            if (x<p.x()+margin && x+width>p.x()-margin && y<p.y()+margin && y+HEIGHT>p.y()-margin) return false;
        }
        return true;
    }

    private SectorLabels() {}
}
