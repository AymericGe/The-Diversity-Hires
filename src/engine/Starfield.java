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
import java.awt.image.BufferedImage;
import java.util.Random;

/**
 * Animated background: a scrolling starfield plus a celestial body, both
 * becoming more intense as the game progresses.
 *
 * There are two ways to drive the intensity:
 *  - campaign mode: setLevel(level), with a level from 1 to 7;
 *  - endless mode:  setEndlessElapsed(seconds), to be called every frame
 *                   with the elapsed play time.
 *
 * Internally everything is reduced to a continuous "stage" from 1.0 to 7.0.
 * Body shown for each stage: 1 Moon, 2 Mars, 3 Jupiter, 4 Saturn,
 * 5 Supernova, 6 Galaxy, 7 Universe.
 */
public final class Starfield {

    /** Number of stars allocated; the number drawn grows with intensity. */
    private static final int MAX_STARS = 320;
    /** Number of stars drawn at the lowest intensity. */
    private static final int MIN_STARS = 60;
    /** Number of stages (and therefore of celestial bodies). */
    private static final int STAGE_COUNT = 7;

    /** Endless mode: seconds needed to go from one stage to the next. */
    public static final double ENDLESS_SECONDS_PER_STAGE = 45.0;

    /** Maximum opacity of the bodies: they are only a subtle decoration. */
    private static final float BODY_ALPHA = 0.28f;

    /**
     * Speed of a body, as a fraction of the screen width per second.
     * It is constant: a body always moves at the same slow pace, whatever
     * the distance to its destination.
     */
    private static final double BODY_SPEED = 0.016;

    /** Area (as screen fractions) where a body can start and stop. */
    private static final double BODY_MIN_X = 0.15;
    private static final double BODY_MAX_X = 0.85;
    private static final double BODY_MIN_Y = 0.12;
    private static final double BODY_MAX_Y = 0.55;

    /** Minimum distance (as a fraction of the screen width) between a body
     *  and its next destination, so it never hovers around one spot. */
    private static final double BODY_MIN_TRAVEL = 0.3;

    /** Arrival distance (in pixels) at which a new destination is picked. */
    private static final double BODY_ARRIVAL_DISTANCE = 6.0;

    /** Number of points used to draw the spiral galaxy. */
    private static final int SPIRAL_POINTS = 800;
    /** Number of small distant galaxies drawn in the Universe stage. */
    private static final int FAR_GALAXIES = 12;

    /** Fully transparent color, used as the outer end of gradients. */
    private static final Color CLEAR = new Color(0, 0, 0, 0);

    /**
     * Nebula clouds of the Universe stage, one row per cloud:
     * {x, y (screen fractions), radius factor, red, green, blue, alpha}.
     */
    private static final double[][] NEBULA_CLOUDS = {
            {0.25, 0.30, 1.0, 120, 40, 180, 90},
            {0.75, 0.25, 0.9, 40, 90, 210, 80},
            {0.55, 0.70, 1.1, 210, 50, 120, 75},
            {0.15, 0.80, 0.8, 50, 170, 200, 60},
            {0.85, 0.75, 0.8, 150, 60, 200, 65}
    };

    private final int width;
    private final int height;

    /** Star positions, in pixels. */
    private final double[] x = new double[MAX_STARS];
    private final double[] y = new double[MAX_STARS];
    /** Parallax factor per star (0.5..1.5): higher values move faster. */
    private final double[] depth = new double[MAX_STARS];
    /** Twinkle phase offset per star, in radians. */
    private final double[] phase = new double[MAX_STARS];
    private final Random random = new Random();

    /** Normalized (-1..1) points of the spiral galaxy; spiralT is the
     *  distance from the center (0 = core, 1 = outer edge). */
    private final double[] spiralX = new double[SPIRAL_POINTS];
    private final double[] spiralY = new double[SPIRAL_POINTS];
    private final double[] spiralT = new double[SPIRAL_POINTS];

    /** Small distant galaxies of the Universe stage (position as screen
     *  fractions, size as a fraction of the screen, and angle). */
    private final double[] farX = new double[FAR_GALAXIES];
    private final double[] farY = new double[FAR_GALAXIES];
    private final double[] farSize = new double[FAR_GALAXIES];
    private final double[] farAngle = new double[FAR_GALAXIES];

    /** Current stage (1..7), eased towards targetStage. */
    private double stage = 1.0;
    /** Stage requested by setLevel or setEndlessElapsed. */
    private double targetStage = 1.0;
    /** Normalized intensity (0..1) derived from the stage. */
    private double intensity;
    /** Accumulated animation time, in seconds. */
    private double time;
    /** True once a level or elapsed time has been set; until then only
     *  the stars are drawn, without background color or body. */
    private boolean levelConfigured;

    /** Current position of the body, in pixels. */
    private double bodyX;
    private double bodyY;
    /** Current velocity of the body, in pixels per second. */
    private double bodyVx;
    private double bodyVy;
    /** Destination the body is moving towards, in pixels. */
    private double bodyTargetX;
    private double bodyTargetY;
    /** Body shown during the previous update, to detect a body change. */
    private int lastBodyIndex;

    /**
     * Pre-rendered nebula clouds of the Universe stage, in the same order as
     * NEBULA_CLOUDS. Drawing five full-size radial gradients every frame is
     * slow, so each cloud is rendered once, on first use, and then only
     * copied to the screen at its current position.
     */
    private BufferedImage[] cloudImages;

    public Starfield(final int width, final int height) {
        this.width = width;
        this.height = height;

        // Random start position, depth (parallax factor) and twinkle phase per star.
        for (int i = 0; i < MAX_STARS; i++) {
            x[i] = random.nextInt(width);
            y[i] = random.nextInt(height);
            depth[i] = 0.5 + random.nextDouble();
            phase[i] = random.nextDouble() * Math.PI * 2;
        }

        // Precompute the spiral galaxy once: two logarithmic-like arms, with
        // points scattered more widely away from the center.
        // Coordinates are normalized to -1..1 and scaled when drawn.
        for (int i = 0; i < SPIRAL_POINTS; i++) {
            int arm = i % 2;
            double t = Math.pow(random.nextDouble(), 0.8);
            double theta = t * 3.4 * Math.PI + arm * Math.PI;
            double scatter = 0.05 + 0.10 * t;
            spiralX[i] = t * Math.cos(theta) + random.nextGaussian() * scatter;
            spiralY[i] = t * Math.sin(theta) + random.nextGaussian() * scatter;
            spiralT[i] = t;
        }

        // Positions are stored as fractions of the screen, so they stay valid
        // for any resolution.
        for (int i = 0; i < FAR_GALAXIES; i++) {
            farX[i] = random.nextDouble();
            farY[i] = random.nextDouble();
            farSize[i] = 0.012 + 0.025 * random.nextDouble();
            farAngle[i] = random.nextDouble() * Math.PI;
        }

        // First body: random start position and first destination.
        startNewBodyPath();
    }

    /**
     * Places the body at a random position and picks a first destination.
     * Called when a new body appears.
     */
    private void startNewBodyPath() {
        bodyX = randomBodyX();
        bodyY = randomBodyY();
        pickBodyTarget();

        // Start already moving towards the destination, at full speed.
        double[] dir = directionToTarget();
        double speed = BODY_SPEED * width;
        bodyVx = dir[0] * speed;
        bodyVy = dir[1] * speed;
    }

    /**
     * Picks a random destination, far enough from the current position.
     */
    private void pickBodyTarget() {
        double minTravel = BODY_MIN_TRAVEL * width;

        // A few attempts are enough; keep the last one if none is far enough.
        for (int attempt = 0; attempt < 10; attempt++) {
            bodyTargetX = randomBodyX();
            bodyTargetY = randomBodyY();
            if (Math.hypot(bodyTargetX - bodyX, bodyTargetY - bodyY)
                    >= minTravel) {
                return;
            }
        }
    }

    private double randomBodyX() {
        return width * (BODY_MIN_X
                + random.nextDouble() * (BODY_MAX_X - BODY_MIN_X));
    }

    private double randomBodyY() {
        return height * (BODY_MIN_Y
                + random.nextDouble() * (BODY_MAX_Y - BODY_MIN_Y));
    }

    /** Unit vector from the body to its destination (zero if already there). */
    private double[] directionToTarget() {
        double dx = bodyTargetX - bodyX;
        double dy = bodyTargetY - bodyY;
        double length = Math.hypot(dx, dy);
        if (length < 1e-6) {
            return new double[] {0, 0};
        }
        return new double[] {dx / length, dy / length};
    }

    /**
     * Campaign mode: sets the intensity and the body from the level (1 to 7).
     * Levels outside this range are clamped.
     */
    public void setLevel(final int level) {
        int safeLevel = Math.max(1, Math.min(STAGE_COUNT, level));
        targetStage = safeLevel;

        if (!levelConfigured) {
            // Start from the previous level's stage for a smooth transition.
            stage = Math.max(1, safeLevel - 1);
            levelConfigured = true;
        }
    }

    /**
     * Endless mode: sets the intensity and the body from the elapsed play time.
     * The background progresses continuously and is capped at stage 7.
     *
     * @param elapsedSeconds Elapsed play time, in seconds.
     */
    public void setEndlessElapsed(final double elapsedSeconds) {
        // Ignore invalid values (NaN, infinity, negative time).
        double s = Double.isFinite(elapsedSeconds)
                ? Math.max(0, elapsedSeconds) : 0;
        targetStage = Math.min(STAGE_COUNT,
                1.0 + s / ENDLESS_SECONDS_PER_STAGE);

        if (!levelConfigured) {
            // First call: start directly at the requested stage.
            stage = targetStage;
            levelConfigured = true;
        }
    }

    /**
     * Advances the animation: eases the stage, moves the current body and
     * scrolls the stars.
     *
     * @param deltaSeconds Time elapsed since the previous call, in seconds.
     */
    public void update(final double deltaSeconds) {
        if (!Double.isFinite(deltaSeconds) || deltaSeconds <= 0) {
            return;
        }

        // Cap the time step so a long frame (window drag, shop...) does not
        // make stars or bodies jump.
        double dt = Math.min(deltaSeconds, 0.1);
        time += dt;

        // Smoothly approach the target stage.
        // Exponential easing: frame-rate independent, never overshoots.
        stage += (targetStage - stage) * (1.0 - Math.exp(-dt * 2.0));
        intensity = (stage - 1.0) / (STAGE_COUNT - 1.0);

        // A new body appears at a random place with its own destination;
        // otherwise the current body keeps moving towards its destination.
        int bodyIndex = currentBodyIndex();
        if (bodyIndex != lastBodyIndex) {
            lastBodyIndex = bodyIndex;
            startNewBodyPath();
        } else {
            moveBody(dt);
        }

        // Scroll speed grows with intensity; deeper stars move faster (parallax).
        double speed = 30.0 + 260.0 * intensity;

        for (int i = 0; i < MAX_STARS; i++) {
            y[i] += speed * depth[i] * dt;

            // Star left the bottom: wrap to the top at a new random column.
            if (y[i] >= height) {
                y[i] %= height;
                x[i] = random.nextInt(width);
            }
        }
    }

    /**
     * Moves the body towards its destination at a constant speed. The
     * velocity is eased towards the desired direction, so a change of
     * destination makes a smooth curve instead of a sharp turn.
     */
    private void moveBody(final double dt) {
        double speed = BODY_SPEED * width;
        double[] dir = directionToTarget();

        double ease = 1.0 - Math.exp(-dt * 0.8);
        bodyVx += (dir[0] * speed - bodyVx) * ease;
        bodyVy += (dir[1] * speed - bodyVy) * ease;

        bodyX += bodyVx * dt;
        bodyY += bodyVy * dt;

        // Destination reached: pick another random one.
        if (Math.hypot(bodyTargetX - bodyX, bodyTargetY - bodyY)
                < BODY_ARRIVAL_DISTANCE) {
            pickBodyTarget();
        }
    }

    /**
     * Draws the background, the current body and the stars.
     * Does nothing to the caller's graphics state (uses its own copy).
     *
     * @param graphics Target graphics context.
     */
    public void draw(final Graphics graphics) {
        // Use a separate context to preserve the caller's graphics state.
        Graphics2D g = (Graphics2D) graphics.create();

        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);

            if (levelConfigured) {
                // Dark blue -> dark purple/red. Kept dark so enemies and
                // bullets remain visible.
                int red = (int) (3 + 45 * intensity);
                int green = (int) (3 + 5 * intensity * intensity);
                int blue = (int) (20 + 22 * Math.sin(Math.PI * intensity));
                g.setColor(new Color(red, green, blue));
                g.fillRect(0, 0, width, height);

                // Body first, so the stars are drawn on top of it.
                drawBody(g);
            }

            drawStars(g);
        } finally {
            g.dispose();
        }
    }

    // ------------------------------------------------------------------
    // Stars
    // ------------------------------------------------------------------

    private void drawStars(final Graphics2D g) {
        // From 60 to 320 stars depending on the intensity.
        double count = MIN_STARS + (MAX_STARS - MIN_STARS) * intensity;

        for (int i = 0; i < Math.ceil(count); i++) {
            int sx = (int) x[i];
            int sy = (int) y[i];

            // Slow brightness oscillation, different for each star.
            double twinkle = 0.75 + 0.25 * Math.sin(time * 3.0 + phase[i]);
            // The last star fades in progressively as the count grows.
            int alpha = (int) (210 * Math.max(0, Math.min(1.0, count - i))
                    * twinkle);

            // Trail length grows with intensity (speed streaks).
            int trail = (int) (30 * intensity * depth[i]);
            if (trail > 0) {
                g.setColor(new Color(160, 100, 190, alpha / 3));
                g.drawLine(sx, sy - trail, sx, sy);
            }

            // Star color shifts from cool blue-white to warm pink.
            g.setColor(new Color(
                    130 + (int) (90 * intensity),
                    140 - (int) (50 * intensity),
                    200 - (int) (40 * intensity),
                    alpha));

            // Close (deep) stars are slightly bigger at high intensity.
            int size = (intensity > 0.5 && depth[i] > 1.3) ? 3 : 2;
            g.fillRect(sx, sy, size, size);
        }
    }

    // ------------------------------------------------------------------
    // Celestial bodies
    // ------------------------------------------------------------------

    /** Index (1..7) of the body matching the current stage. */
    private int currentBodyIndex() {
        return Math.max(1, Math.min(STAGE_COUNT, (int) Math.round(stage)));
    }

    /** Draws the body of the current stage with its fade, position and opacity. */
    private void drawBody(final Graphics2D g) {
        int nearest = (int) Math.round(stage);
        double distance = Math.abs(stage - nearest);

        // Cross-fade between two bodies (mostly useful in endless mode).
        // Fully visible within +-0.25 of an integer stage, fading to 0 at +-0.5,
        // so two bodies never overlap.
        double fade = Math.max(0, Math.min(1, (0.5 - distance) * 4));
        if (fade <= 0.01) {
            return;
        }

        int index = currentBodyIndex();

        // Base size unit; every body is sized relative to the screen.
        double unit = Math.min(width, height) * 0.14;

        // The body stays on screen and slowly wanders between random places.
        double cx = bodyX;
        double cy = bodyY;

        // Draw the whole body with reduced opacity so it stays a background decoration.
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

    /** Circle shape centered on (cx, cy). */
    private static Shape circle(final double cx, final double cy,
                                final double r) {
        return new Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r);
    }

    /** Fills an area with a radial gradient centered on (cx, cy). */
    private static void radial(final Graphics2D g, final double cx,
                               final double cy, final double r, final float[] fractions,
                               final Color[] colors, final Shape area) {
        g.setPaint(new RadialGradientPaint(new Point2D.Double(cx, cy),
                (float) r, fractions, colors));
        g.fill(area);
    }

    /** Draws a sphere lit from the top left. */
    private static void sphere(final Graphics2D g, final double cx,
                               final double cy, final double r, final Color light,
                               final Color base) {
        g.setPaint(new RadialGradientPaint(
                new Point2D.Double(cx - 0.3 * r, cy - 0.3 * r),
                (float) (r * 1.5), new float[] {0f, 1f},
                new Color[] {light, base}));
        g.fill(circle(cx, cy, r));
    }

    /** Darkens the bottom-right side of the disc to give it volume. */
    private static void shade(final Graphics2D g, final double cx,
                              final double cy, final double r) {
        radial(g, cx - 0.4 * r, cy - 0.4 * r, r * 1.8,
                new float[] {0f, 0.5f, 1f},
                new Color[] {CLEAR, CLEAR, new Color(0, 0, 0, 190)},
                circle(cx, cy, r));
    }

    /** Moon: pale gray sphere with a few craters. */
    private void drawMoon(final Graphics2D g, final double cx,
                          final double cy, final double r) {
        sphere(g, cx, cy, r, new Color(225, 225, 230), new Color(140, 140, 150));

        // Craters: {x offset, y offset, radius}, as fractions of the Moon radius.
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

    /** Mars: red sphere with dark patches, a polar cap and a thin atmosphere. */
    private void drawMars(final Graphics2D g, final double cx,
                          final double cy, final double r) {
        // Thin atmosphere: a halo that peaks at the planet's edge.
        radial(g, cx, cy, r * 1.25, new float[] {0f, 0.8f, 1f},
                new Color[] {CLEAR, new Color(255, 140, 90, 80), CLEAR},
                circle(cx, cy, r * 1.25));

        sphere(g, cx, cy, r, new Color(235, 135, 85), new Color(165, 65, 35));

        // Clip to the disc so the surface details stay inside the planet.
        Shape oldClip = g.getClip();
        g.clip(circle(cx, cy, r));
        // Dark surface patches.
        g.setColor(new Color(120, 50, 35, 140));
        g.fill(new Ellipse2D.Double(cx - 0.6 * r, cy - 0.1 * r,
                0.7 * r, 0.35 * r));
        g.fill(new Ellipse2D.Double(cx + 0.1 * r, cy + 0.3 * r,
                0.55 * r, 0.3 * r));
        // Polar cap.
        g.setColor(new Color(255, 255, 255, 210));
        g.fill(new Ellipse2D.Double(cx - 0.4 * r, cy - 1.05 * r,
                0.8 * r, 0.35 * r));
        g.setClip(oldClip);

        shade(g, cx, cy, r);
    }

    /** Jupiter: banded gas giant with the Great Red Spot. */
    private void drawJupiter(final Graphics2D g, final double cx,
                             final double cy, final double r) {
        sphere(g, cx, cy, r, new Color(235, 205, 165), new Color(190, 140, 95));

        Shape oldClip = g.getClip();
        g.clip(circle(cx, cy, r));

        // Alternating dark and light horizontal cloud bands.
        int bands = 9;
        double step = 2 * r / bands;
        for (int k = 0; k < bands; k++) {
            g.setColor(k % 2 == 0
                    ? new Color(165, 105, 70, 150)
                    : new Color(240, 220, 185, 110));
            g.fill(new java.awt.geom.Rectangle2D.Double(
                    cx - r, cy - r + k * step + step * 0.15, 2 * r, step * 0.7));
        }

        // Great Red Spot.
        g.setColor(new Color(190, 70, 50, 210));
        g.fill(new Ellipse2D.Double(cx + 0.15 * r, cy + 0.30 * r,
                0.5 * r, 0.26 * r));
        g.setClip(oldClip);

        shade(g, cx, cy, r);
    }

    /**
     * Saturn: tilted planet with three rings. The rings are drawn twice: first
     * entirely (behind the planet), then only their lower half on top of it,
     * so the rings appear to pass in front of and behind the planet.
     */
    private void drawSaturn(final Graphics2D g, final double cx,
                            final double cy, final double r) {
        AffineTransform oldTransform = g.getTransform();
        Shape oldClip = g.getClip();
        java.awt.Stroke oldStroke = g.getStroke();

        // Tilt the whole planet and its rings (restored at the end).
        g.rotate(-0.35, cx, cy);

        // Pass 0: complete rings behind the planet.
        // Pass 1: the planet, then the front half of the rings.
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
                    // Lower half only: it passes in front of the planet.
                    g.draw(new Arc2D.Double(cx - rx, cy - ry, 2 * rx, 2 * ry,
                            180, 180, Arc2D.OPEN));
                }
            }
        }

        g.setStroke(oldStroke);
        g.setTransform(oldTransform);
        g.setClip(oldClip);
    }

    /** Supernova: pulsing white core, gas envelope and rotating rays. */
    private void drawSupernova(final Graphics2D g, final double cx,
                               final double cy, final double unit) {
        // Pulse factor applied to the size of every part (0.7..1.0).
        double pulse = 0.85 + 0.15 * Math.sin(time * 2.2);

        // Rays: 12 lines slowly rotating, long and short alternating.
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

        // Glow and gas envelope: white-yellow center, orange, then purple.
        double glow = unit * 2.4 * pulse;
        radial(g, cx, cy, glow, new float[] {0f, 0.2f, 0.5f, 1f},
                new Color[] {
                        new Color(255, 245, 225, 240),
                        new Color(255, 150, 60, 170),
                        new Color(170, 40, 120, 80),
                        CLEAR},
                circle(cx, cy, glow));

        // White core.
        g.setColor(new Color(255, 255, 255, 235));
        g.fill(circle(cx, cy, unit * 0.3 * pulse));
    }

    /** Spiral galaxy seen at an angle, slowly rotating. */
    private void drawGalaxy(final Graphics2D g, final double cx,
                            final double cy, final double r) {
        // Soft halo.
        radial(g, cx, cy, r * 1.1, new float[] {0f, 0.4f, 1f},
                new Color[] {new Color(255, 225, 180, 150),
                        new Color(110, 100, 200, 50), CLEAR},
                circle(cx, cy, r * 1.1));

        // Each point is rotated by the spin angle, flattened vertically
        // (0.45 = viewing angle), then tilted on screen. Inner points are
        // yellowish and bright, outer points bluish and dimmer.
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

        // Bright core.
        radial(g, cx, cy, r * 0.28, new float[] {0f, 1f},
                new Color[] {new Color(255, 245, 215, 255), CLEAR},
                circle(cx, cy, r * 0.28));
    }

    /**
     * Renders every nebula cloud once into its own transparent image.
     * Each image holds one radial gradient fading to transparent at its edge,
     * exactly what used to be painted every frame.
     */
    private void buildCloudImages() {
        // Base radius of the nebula clouds.
        double big = Math.max(width, height) * 0.55;

        cloudImages = new BufferedImage[NEBULA_CLOUDS.length];
        for (int i = 0; i < NEBULA_CLOUDS.length; i++) {
            double[] c = NEBULA_CLOUDS[i];
            double radius = big * c[2];
            int size = (int) Math.ceil(2 * radius);
            double center = size / 2.0;

            BufferedImage image = new BufferedImage(size, size,
                    BufferedImage.TYPE_INT_ARGB);
            Graphics2D ig = image.createGraphics();
            try {
                ig.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                        RenderingHints.VALUE_ANTIALIAS_ON);
                radial(ig, center, center, radius, new float[] {0f, 1f},
                        new Color[] {new Color((int) c[3], (int) c[4],
                                (int) c[5], (int) c[6]), CLEAR},
                        circle(center, center, radius));
            } finally {
                ig.dispose();
            }
            cloudImages[i] = image;
        }
    }

    /**
     * Universe: covers the whole screen with drifting nebula clouds, small
     * distant galaxies and a pulsing central glow. Unlike the other bodies,
     * it does not move between places; it only drifts in place.
     */
    private void drawUniverse(final Graphics2D g) {
        // Slow drift offsets, shared by the nebula clouds.
        double sway = Math.sin(time * 0.12);
        double sway2 = Math.cos(time * 0.09);

        // Build the cached cloud images the first time this stage is drawn.
        if (cloudImages == null) {
            buildCloudImages();
        }

        // Even and odd clouds drift in opposite phases.
        for (int i = 0; i < NEBULA_CLOUDS.length; i++) {
            double[] c = NEBULA_CLOUDS[i];
            double ox = (i % 2 == 0 ? sway : sway2) * width * 0.03;
            double oy = (i % 2 == 0 ? sway2 : sway) * height * 0.03;
            BufferedImage image = cloudImages[i];

            // The image is centered on the cloud position.
            int imageX = (int) Math.round(c[0] * width + ox
                    - image.getWidth() / 2.0);
            int imageY = (int) Math.round(c[1] * height + oy
                    - image.getHeight() / 2.0);
            g.drawImage(image, imageX, imageY, null);
        }

        // Small distant galaxies: flattened glowing ellipses, each rotated
        // around its own center (the transform is restored after each one).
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

        // Pulsing central glow.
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
