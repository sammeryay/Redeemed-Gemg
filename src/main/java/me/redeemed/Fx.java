package me.redeemed;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.util.Vector;
import java.util.Random;

final class Fx {
    static final Random R = new Random();

    private Fx() {}

    static Particle.DustOptions dust(int rgb, float size) {
        return new Particle.DustOptions(Color.fromRGB(rgb), size);
    }

    // Particles flying outward in every direction
    static void burst(Location c, Particle type, int count, double speed) {
        for (int i = 0; i < count; i++) {
            Vector v = new Vector(R.nextGaussian(), R.nextGaussian(), R.nextGaussian());
            if (v.lengthSquared() < 1e-6) continue;
            v.normalize();
            c.getWorld().spawnParticle(type, c, 0, v.getX(), v.getY(), v.getZ(), speed);
        }
    }

    static void ring(Location c, double r, int points, Particle.DustOptions d) {
        for (int i = 0; i < points; i++) {
            double a = i * Math.PI * 2 / points;
            c.getWorld().spawnParticle(Particle.DUST, c.clone().add(Math.cos(a) * r, 0, Math.sin(a) * r), 1, 0, 0, 0, 0, d);
        }
    }

    // A ring standing upright, facing along dir
    static void ringFacing(Location c, Vector dir, double r, int points, Particle.DustOptions d) {
        Vector n = dir.clone().normalize();
        Vector u = n.clone().crossProduct(new Vector(0, 1, 0));
        if (u.lengthSquared() < 1e-4) u = new Vector(1, 0, 0);
        u.normalize();
        Vector v = n.clone().crossProduct(u).normalize();
        for (int i = 0; i < points; i++) {
            double a = i * Math.PI * 2 / points;
            Vector o = u.clone().multiply(Math.cos(a) * r).add(v.clone().multiply(Math.sin(a) * r));
            c.getWorld().spawnParticle(Particle.DUST, c.clone().add(o), 1, 0, 0, 0, 0, d);
        }
    }
}
