package com.myhd2.hd2mission.core;

import java.util.SplittableRandom;

/** A bounded disturbance and counter-thrust profile for one three-second landing hold. */
public final class PelicanHoverMotion {
    public record Sample(double x, double y, double z, float pitch, float roll, float enginePitch, float engineRoll) {}
    private record Point(double x, double y, double z) {}

    public static final Sample NEUTRAL = new Sample(0, 0, 0, 0, 0, 0, 0);

    private final double sideAmplitude;
    private final double forwardAmplitude;
    private final double liftAmplitude;
    private final double gustPhase;
    private final double secondPhase;
    private final double frequency;

    public PelicanHoverMotion(long seed) {
        var random = new SplittableRandom(seed);
        sideAmplitude = random.nextDouble(.64, 1.24);
        forwardAmplitude = random.nextDouble(.30, .73);
        liftAmplitude = random.nextDouble(.12, .27);
        gustPhase = random.nextDouble(0, Math.TAU);
        secondPhase = random.nextDouble(0, Math.TAU);
        frequency = random.nextDouble(.83, 1.27);
    }

    public Sample sample(int age) {
        if (age <= 0 || age >= PelicanFlight.HOVER_TICKS) return NEUTRAL;
        Point center = point(age);
        Point previous = point(age - 1);
        Point next = point(age + 1);
        double lateral = (previous.x + next.x - 2 * center.x) * 400;
        double longitudinal = (previous.z + next.z - 2 * center.z) * 400;
        double envelope = envelope(age);
        float pitchDemand = tilt(longitudinal, envelope);
        float rollDemand = tilt(-lateral, envelope);
        // The hull leans partway into the correction and the lift pods supply the rest.
        float pitch = pitchDemand * .46F;
        float roll = rollDemand * .46F;
        return new Sample(center.x, center.y, center.z, pitch, roll,
                pitchDemand - pitch, rollDemand - roll);
    }

    private Point point(int age) {
        double theta = Math.TAU * frequency * age / PelicanFlight.HOVER_TICKS;
        double fade = envelope(age);
        return new Point(sideAmplitude * fade * Math.sin(theta + gustPhase),
                liftAmplitude * fade * Math.sin(theta * .83 + secondPhase),
                forwardAmplitude * fade * Math.sin(theta * 1.17 + secondPhase));
    }

    private static double envelope(int age) {
        if (age <= 0 || age >= PelicanFlight.HOVER_TICKS) return 0;
        double rise = Math.sin(Math.PI * age / PelicanFlight.HOVER_TICKS);
        return rise * rise;
    }

    private static float tilt(double acceleration, double fade) {
        return (float) (Math.clamp(Math.toDegrees(Math.atan2(acceleration, 11)), -7.0, 7.0) * fade);
    }
}
