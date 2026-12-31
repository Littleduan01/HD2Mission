package com.myhd2.hd2mission.core;

public record LandingPoint(double x, double y, double z) {
    public double horizontalDistanceSquared(LandingPoint other) {
        double dx = x - other.x;
        double dz = z - other.z;
        return dx * dx + dz * dz;
    }
}
