package com.myhd2.hd2mission.starmap;

import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class StarMathTest {
    @Test void frontRimBackAndHalfTurn() {
        double[] lons = {0,60,170};
        for (double lon : lons) {
            var n = StarMath.normal(8,lon);
            assertEquals(lon != 170,StarMath.facing(6.8*n.z(),1.48));
            assertEquals(lon == 170,StarMath.facing(-6.8*n.z(),1.48));
        }
        assertFalse(StarMath.facing(1.48,1.48));
    }

    @Test void seamAndPoles() {
        assertEquals(StarMath.normal(0,-180).z(), StarMath.normal(0,180).z(),1e-12);
        for(double lat : new double[]{-90,-70,0,70,90}) for (int lon=-180;lon<=180;lon+=2) {
            var n=StarMath.normal(lat,lon);
            assertEquals(1,n.x()*n.x()+n.y()*n.y()+n.z()*n.z(),1e-9);
        }
    }

    @Test void dragIsNotClickEvenAfterReturning() {
        var d = new StarMath.Drag();
        d.press(0,0); d.move(2,0,100); assertTrue(d.release());
        d.press(0,0); d.move(200,1000,100);
        assertEquals(Math.PI, d.yaw(),1e-6); assertEquals(Math.PI/2,d.pitch(),1e-6);
        d.move(0,0,100); assertFalse(d.release());
        d.press(0,0); d.reset(); assertFalse(d.release());
    }

    @Test void resizingAndPicking() throws IOException {
        var source=getClass().getResourceAsStream("/data/hd2mission/starmap/catalog.json");
        assertNotNull(source);
        StarCatalog catalog;
        try(source){catalog=StarCatalog.parse(new String(source.readAllBytes(),StandardCharsets.UTF_8));}
        for (int[] size : new int[][]{{320,240},{427,240},{840,360},{480,480},{900,320},{640,360},{1280,720}}) {
            for(var p : catalog.planets()) {
                var disc=StarMath.layout(p,size[0],size[1]);
                assertTrue(disc.x()-disc.r()>0 && disc.x()+disc.r()<size[0]);
                assertTrue(disc.y()-disc.r()>0 && disc.y()+disc.r()<size[1]);
                assertTrue(disc.contains(disc.x(), disc.y()));
                assertFalse(disc.contains(disc.x()+disc.r()+.01, disc.y()));
                for (var other : catalog.planets()) if (other!=p) {
                    var b=StarMath.layout(other,size[0],size[1]);
                    assertTrue(Math.hypot(disc.x()-b.x(),disc.y()-b.y()) > disc.r()+b.r());
                }
            }
        }
    }

    @Test void projectionUsesRealViewportAndRejectsBehind() {
        float[] vp={1,0,0,0, 0,2,0,0, 0,0,-1,-1, 0,0,-.1f,0};
        for(int scale=1;scale<=4;scale++) {
            var p=StarMath.project(vp,2,1,-4,1600.0/scale,900.0/scale);
            assertEquals(1200,p.x()*scale,.001);
            assertEquals(225,p.y()*scale,.001);
        }
        assertNull(StarMath.project(vp,0,0,1,400,300));
    }
}
