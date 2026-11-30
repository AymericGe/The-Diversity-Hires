package engine;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RadialGradientPaint;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.BasicStroke;
import java.awt.geom.AffineTransform;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Point2D;
import java.util.Random;

public final class Starfield {

    private static final int MAX_STARS = 320;
    private static final int MIN_STARS = 60;
    private static final int STAGE_COUNT = 7;

    private static final double ENDLESS_SECONDS_PER_STAGE = 45.0;

    private static final float BODY_ALPHA = 0.65f;

    private static final int SPIRAL_POINTS = 800;
    private static final int FAR_GALAXIES = 12;

    private static final Color CLEAR = new Color(0, 0, 0, 0);

    private final int width;
    private final int height;
    private final double[] x = new double[MAX_STARS];
    private final double[] y = new double[MAX_STARS];
    private final double[] depth = new double[MAX_STARS];
    private final double[] phase = new double[MAX_STARS];
    private final Random random = new Random();

    private final double[] spiralX = new double[SPIRAL_POINTS];
    private final double[] spiralY = new double[SPIRAL_POINTS];
    private final double[] spiralT = new double[SPIRAL_POINTS];

    private final double[] farX = new double[FAR_GALAXIES];
    private final double[] farY = new double[FAR_GALAXIES];
    private final double[] farSize = new double[FAR_GALAXIES];
    private final double[] farAngle = new double[FAR_GALAXIES];

    private double stage = 1.0;
    private double targetStage = 1.0;
    private double intensity;
    private double time;
    private boolean levelConfigured;

    public Starfield(final int width, final int height) {
        this.width = width;
        this.height = height;

        for (int i = 0; i < MAX_STARS; i++) {
            x[i] = random.nextInt(width);
            y[i] = random.nextInt(height);
            depth[i] = 0.5 + random.nextDouble();
            phase[i] = random.nextDouble() * Math.PI * 2;
        }

        for (int i = 0; i < SPIRAL_POINTS; i++) {
            int arm = i % 2;
            double t = Math.pow(random.nextDouble(), 0.8);
            double theta = t * 3.4 * Math.PI + arm * Math.PI;
            double scatter = 0.05 + 0.10 * t;
            spiralX[i] = t * Math.cos(theta) + random.nextGaussian() * scatter;
            spiralY[i] = t * Math.sin(theta) + random.nextGaussian() * scatter;
            spiralT[i] = t;
        }

        for (int i = 0; i < FAR_GALAXIES; i++) {
            farX[i] = random.nextDouble();
            farY[i] = random.nextDouble();
            farSize[i] = 0.012 + 0.025 * random.nextDouble();
            farAngle[i] = random.nextDouble() * Math.PI;
        }
    }

    public void setLevel(final int level) {
        int safeLevel = Math.max(1, Math.min(STAGE_COUNT, level));
        targetStage = safeLevel;

        if (!levelConfigured) {
            stage = Math.max(1, safeLevel - 1);
            levelConfigured = true;
        }
    }

    public void setEndlessElapsed(final double elapsedSeconds) {
        double s = Double.isFinite(elapsedSeconds)
                ? Math.max(0, elapsedSeconds) : 0;
        targetStage = Math.min(STAGE_COUNT,
                1.0 + s / ENDLESS_SECONDS_PER_STAGE);

        if (!levelConfigured) {
            stage = targetStage;
            levelConfigured = true;
        }
    }

    public void update(final double deltaSeconds) {
        if (!Double.isFinite(deltaSeconds) || deltaSeconds <= 0) {
            return;
        }

        double dt = Math.min(deltaSeconds, 0.1);
        time += dt;

        stage += (targetStage - stage) * (1.0 - Math.exp(-dt * 2.0));
        intensity = (stage - 1.0) / (STAGE_COUNT - 1.0);

        double speed = 30.0 + 260.0 * intensity;

        for (int i = 0; i < MAX_STARS; i++) {
            y[i] += speed * depth[i] * dt;

            if (y[i] >= height) {
                y[i] %= height;
                x[i] = random.nextInt(width);
            }
        }
    }

    public void draw(final Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();

        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);

            if (levelConfigured) {
                int red = (int) (3 + 45 * intensity);
                int green = (int) (3 + 5 * intensity * intensity);
                int blue = (int) (20 + 22 * Math.sin(Math.PI * intensity));
                g.setColor(new Color(red, green, blue));
                g.fillRect(0, 0, width, height);

                drawBody(g);
            }

            drawStars(g);
        } finally {
            g.dispose();
        }
    }

    private void drawStars(final Graphics2D g) {
        double count = MIN_STARS + (MAX_STARS - MIN_STARS) * intensity;

        for (int i = 0; i < Math.ceil(count); i++) {
            int sx = (int) x[i];
            int sy = (int) y[i];

            double twinkle = 0.75 + 0.25 * Math.sin(time * 3.0 + phase[i]);
            int alpha = (int) (210 * Math.max(0, Math.min(1.0, count - i))
                    * twinkle);

            int trail = (int) (30 * intensity * depth[i]);
            if (trail > 0) {
                g.setColor(new Color(160, 100, 190, alpha / 3));
                g.drawLine(sx, sy - trail, sx, sy);
            }

            g.setColor(new Color(
                    130 + (int) (90 * intensity),
                    140 - (int) (50 * intensity),
                    200 - (int) (40 * intensity),
                    alpha));

            int size = (intensity > 0.5 && depth[i] > 1.3) ? 3 : 2;
            g.fillRect(sx, sy, size, size);
        }
    }

    private void drawBody(final Graphics2D g) {
        int nearest = (int) Math.round(stage);
        double distance = Math.abs(stage - nearest);

        double fade = Math.max(0, Math.min(1, (0.5 - distance) * 4));
        if (fade <= 0.01) {
            return;
        }

        int index = Math.max(1, Math.min(STAGE_COUNT, nearest));

        double unit = Math.min(width, height) * 0.14;
        double cx = width * 0.72 + Math.sin(time * 0.10) * width * 0.02;
        double cy = height * 0.24 + Math.cos(time * 0.08) * height * 0.015;

        java.awt.Composite oldComposite = g.getComposite();
        g.setComposite(AlphaComposite.SrcOver.derive(
                (float) (fade * BODY_ALPHA)));

        switch (index) {
            case 1: drawMoon(g, cx, cy, unit * 0.8); break;
            case 2: drawMars(g, cx, cy, unit * 0.75); break;
            case 3: drawJupiter(g, cx, cy, unit * 1.25); break;
            case 4: drawSaturn(g, cx, cy, unit * 0.85); break;
            case 5: drawSupernova(g, cx, cy, unit); break;
            case 6: drawGalaxy(g, cx, cy, unit * 3.0); break;
            default: drawUniverse(g); break;
        }

        g.setComposite(oldComposite);
    }

    private static Shape circle(final double cx, final double cy,
                                final double r) {
        return new Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r);
    }

    private static void radial(final Graphics2D g, final double cx,
                               final double cy, final double r, final float[] fractions,
                               final Color[] colors, final Shape area) {
        g.setPaint(new RadialGradientPaint(new Point2D.Double(cx, cy),
                (float) r, fractions, colors));
        g.fill(area);
    }

    private static void sphere(final Graphics2D g, final double cx,
                               final double cy, final double r, final Color light,
                               final Color base) {
        g.setPaint(new RadialGradientPaint(
                new Point2D.Double(cx - 0.3 * r, cy - 0.3 * r),
                (float) (r * 1.5), new float[] {0f, 1f},
                new Color[] {light, base}));
        g.fill(circle(cx, cy, r));
    }

    private static void shade(final Graphics2D g, final double cx,
                              final double cy, final double r) {
        radial(g, cx - 0.4 * r, cy - 0.4 * r, r * 1.8,
                new float[] {0f, 0.5f, 1f},
                new Color[] {CLEAR, CLEAR, new Color(0, 0, 0, 190)},
                circle(cx, cy, r));
    }

    private void drawMoon(final Graphics2D g, final double cx,
                          final double cy, final double r) {
        sphere(g, cx, cy, r, new Color(225, 225, 230), new Color(140, 140, 150));

        double[][] craters = {
                {-0.35, -0.25, 0.22}, {0.30, -0.40, 0.14}, {0.20, 0.25, 0.26},
                {-0.40, 0.35, 0.12}, {0.55, 0.05, 0.10}, {-0.05, -0.60, 0.09}
        };
        g.setColor(new Color(105, 105, 118, 130));
        for (double[] c : craters) {
            g.fill(circle(cx + c[0] * r, cy + c[1] * r, c[2] * r));
        }
        shade(g, cx, cy, r);
    }

    private void drawMars(final Graphics2D g, final double cx,
                          final double cy, final double r) {
        radial(g, cx, cy, r * 1.25, new float[] {0f, 0.8f, 1f},
                new Color[] {CLEAR, new Color(255, 140, 90, 80), CLEAR},
                circle(cx, cy, r * 1.25));

        sphere(g, cx, cy, r, new Color(235, 135, 85), new Color(165, 65, 35));

        Shape oldClip = g.getClip();
        g.clip(circle(cx, cy, r));
        g.setColor(new Color(120, 50, 35, 140));
        g.fill(new Ellipse2D.Double(cx - 0.6 * r, cy - 0.1 * r,
                0.7 * r, 0.35 * r));
        g.fill(new Ellipse2D.Double(cx + 0.1 * r, cy + 0.3 * r,
                0.55 * r, 0.3 * r));
        g.setColor(new Color(255, 255, 255, 210));
        g.fill(new Ellipse2D.Double(cx - 0.4 * r, cy - 1.05 * r,
                0.8 * r, 0.35 * r));
        g.setClip(oldClip);

        shade(g, cx, cy, r);
    }

    private void drawJupiter(final Graphics2D g, final double cx,
                             final double cy, final double r) {
        sphere(g, cx, cy, r, new Color(235, 205, 165), new Color(190, 140, 95));

        Shape oldClip = g.getClip();
        g.clip(circle(cx, cy, r));

        int bands = 9;
        double step = 2 * r / bands;
        for (int k = 0; k < bands; k++) {
            g.setColor(k % 2 == 0
                    ? new Color(165, 105, 70, 150)
                    : new Color(240, 220, 185, 110));
            g.fill(new java.awt.geom.Rectangle2D.Double(
                    cx - r, cy - r + k * step + step * 0.15, 2 * r, step * 0.7));
        }

        g.setColor(new Color(190, 70, 50, 210));
        g.fill(new Ellipse2D.Double(cx + 0.15 * r, cy + 0.30 * r,
                0.5 * r, 0.26 * r));
        g.setClip(oldClip);

        shade(g, cx, cy, r);
    }

    private void drawSaturn(final Graphics2D g, final double cx,
                            final double cy, final double r) {
        AffineTransform oldTransform = g.getTransform();
        Shape oldClip = g.getClip();
        java.awt.Stroke oldStroke = g.getStroke();

        g.rotate(-0.35, cx, cy);

        Color[] ringColors = {
                new Color(215, 195, 150, 170),
                new Color(170, 150, 115, 130),
                new Color(230, 215, 175, 150)
        };
        for (int pass = 0; pass < 2; pass++) {
            if (pass == 1) {
                sphere(g, cx, cy, r, new Color(245, 225, 175),
                        new Color(185, 150, 100));
                g.clip(circle(cx, cy, r));
                g.setColor(new Color(160, 125, 85, 90));
                for (int k = 0; k < 4; k++) {
                    g.fill(new java.awt.geom.Rectangle2D.Double(
                            cx - r, cy - r + (0.25 + k * 0.45) * r,
                            2 * r, 0.18 * r));
                }
                g.setClip(oldClip);
                shade(g, cx, cy, r);
            }
            for (int k = 0; k < 3; k++) {
                double rx = r * (1.45 + 0.28 * k);
                double ry = rx * 0.27;
                g.setStroke(new BasicStroke((float) (r * 0.14)));
                g.setColor(ringColors[k]);
                if (pass == 0) {
                    g.draw(new Ellipse2D.Double(cx - rx, cy - ry, 2 * rx, 2 * ry));
                } else {
                    g.draw(new Arc2D.Double(cx - rx, cy - ry, 2 * rx, 2 * ry,
                            180, 180, Arc2D.OPEN));
                }
            }
        }

        g.setStroke(oldStroke);
        g.setTransform(oldTransform);
        g.setClip(oldClip);
    }

    private void drawSupernova(final Graphics2D g, final double cx,
                               final double cy, final double unit) {
        double pulse = 0.85 + 0.15 * Math.sin(time * 2.2);

        java.awt.Stroke oldStroke = g.getStroke();
        g.setStroke(new BasicStroke(2f));
        for (int k = 0; k < 12; k++) {
            double angle = k * Math.PI / 6 + time * 0.10;
            double len = unit * (k % 2 == 0 ? 3.0 : 2.0) * pulse;
            g.setColor(new Color(255, 220, 180, k % 2 == 0 ? 110 : 70));
            g.drawLine((int) cx, (int) cy,
                    (int) (cx + Math.cos(angle) * len),
                    (int) (cy + Math.sin(angle) * len));
        }
        g.setStroke(oldStroke);

        double glow = unit * 2.4 * pulse;
        radial(g, cx, cy, glow, new float[] {0f, 0.2f, 0.5f, 1f},
                new Color[] {
                        new Color(255, 245, 225, 240),
                        new Color(255, 150, 60, 170),
                        new Color(170, 40, 120, 80),
                        CLEAR},
                circle(cx, cy, glow));

        g.setColor(new Color(255, 255, 255, 235));
        g.fill(circle(cx, cy, unit * 0.3 * pulse));
    }

    private void drawGalaxy(final Graphics2D g, final double cx,
                            final double cy, final double r) {
        radial(g, cx, cy, r * 1.1, new float[] {0f, 0.4f, 1f},
                new Color[] {new Color(255, 225, 180, 150),
                        new Color(110, 100, 200, 50), CLEAR},
                circle(cx, cy, r * 1.1));

        double spin = time * 0.06;
        double cs = Math.cos(spin);
        double sn = Math.sin(spin);
        double tilt = 0.5;
        double ct = Math.cos(tilt);
        double st = Math.sin(tilt);

        for (int i = 0; i < SPIRAL_POINTS; i++) {
            double rx = (spiralX[i] * cs - spiralY[i] * sn) * r;
            double ry = (spiralX[i] * sn + spiralY[i] * cs) * r * 0.45;

            int px = (int) (cx + rx * ct - ry * st);
            int py = (int) (cy + rx * st + ry * ct);

            double t = spiralT[i];
            int rr = (int) (255 - 115 * t);
            int gg = (int) (220 - 50 * t);
            int bb = (int) (170 + 85 * t);
            int a = (int) (200 - 110 * t);
            g.setColor(new Color(rr, gg, bb, a));
            g.fillRect(px, py, 2, 2);
        }

        radial(g, cx, cy, r * 0.28, new float[] {0f, 1f},
                new Color[] {new Color(255, 245, 215, 255), CLEAR},
                circle(cx, cy, r * 0.28));
    }

    private void drawUniverse(final Graphics2D g) {
        double big = Math.max(width, height) * 0.55;
        double sway = Math.sin(time * 0.12);
        double sway2 = Math.cos(time * 0.09);

        double[][] clouds = {
                {0.25, 0.30, 1.0, 120, 40, 180, 90},
                {0.75, 0.25, 0.9, 40, 90, 210, 80},
                {0.55, 0.70, 1.1, 210, 50, 120, 75},
                {0.15, 0.80, 0.8, 50, 170, 200, 60},
                {0.85, 0.75, 0.8, 150, 60, 200, 65}
        };
        for (int i = 0; i < clouds.length; i++) {
            double[] c = clouds[i];
            double ox = (i % 2 == 0 ? sway : sway2) * width * 0.03;
            double oy = (i % 2 == 0 ? sway2 : sway) * height * 0.03;
            double ccx = c[0] * width + ox;
            double ccy = c[1] * height + oy;
            double rad = big * c[2];
            radial(g, ccx, ccy, rad, new float[] {0f, 1f},
                    new Color[] {new Color((int) c[3], (int) c[4], (int) c[5],
                            (int) c[6]), CLEAR},
                    circle(ccx, ccy, rad));
        }

        AffineTransform old = g.getTransform();
        for (int i = 0; i < FAR_GALAXIES; i++) {
            double gx = farX[i] * width;
            double gy = farY[i] * height;
            double s = farSize[i] * Math.max(width, height);
            g.rotate(farAngle[i] + time * 0.02, gx, gy);
            radial(g, gx, gy, s, new float[] {0f, 0.35f, 1f},
                    new Color[] {new Color(255, 245, 230, 200),
                            new Color(190, 180, 255, 90), CLEAR},
                    new Ellipse2D.Double(gx - s, gy - s * 0.4, 2 * s, 0.8 * s));
            g.setTransform(old);
        }

        double pulse = 0.9 + 0.1 * Math.sin(time * 1.3);
        double cx = width * 0.5;
        double cy = height * 0.4;
        double rad = Math.min(width, height) * 0.30 * pulse;
        radial(g, cx, cy, rad, new float[] {0f, 0.3f, 1f},
                new Color[] {new Color(255, 240, 255, 170),
                        new Color(200, 120, 255, 70), CLEAR},
                circle(cx, cy, rad));
    }
}
