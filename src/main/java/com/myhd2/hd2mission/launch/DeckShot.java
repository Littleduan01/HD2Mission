package com.myhd2.hd2mission.launch;

/** Bridge camera on the centerline. A shift in the optical center leaves room for the card
 * without changing which stations are visible, or swinging the camera toward a different bay. */
public record DeckShot(double z, double y, double pitch, double shift, double verticalFov) {
    public static final int DURATION_MS=3000;
    public static DeckShot at(double time, double aspect, double reserve) {
        double recenter=smooth(time/.68);
        double t=Math.clamp(time/3,0,1);
        double push=t*t*(2.42-1.42*t);
        double impact=Math.max(0,time-2.04);
        double pulse=Math.sin(impact*41)*Math.exp(-impact*6.6);
        double shift=reserve*(1-recenter);
        double z=39.25-10.05*push;
        double y=79.58-.16*push+.055*pulse;
        double pitch=11.8+4.1*push+.33*pulse;
        double span=15.65/((z-18.4)*(1-shift));
        double half=Math.max(.98+.47*push,span);
        double fov=2*Math.toDegrees(Math.atan(half/Math.max(.48,aspect)));
        return new DeckShot(z,y,pitch,shift,Math.clamp(fov,40,145));
    }
    private static double smooth(double x) {
        double s=Math.clamp(x,0,1);
        return s*s*(3-2*s);
    }
}
