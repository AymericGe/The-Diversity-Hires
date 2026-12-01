package entity;

import engine.Cooldown;
import engine.Core;
import engine.GameClock;
import engine.DrawManager.SpriteType;
import java.awt.Color;
import java.util.Set;

/**
 * Implements a ship, to be controlled by the player.
 *
 * @author <a href="mailto:RobertoIA1987@gmail.com">Roberto Izquierdo Amo</a>
 *
 */
public class Ship extends Entity {
    private Color baseColor = DEFAULT_COLOR;

    /** Type of this ship, which supplies its speed, fire rate and lives. */
    private final ShipType shipType;

    /** Movement of the ship for each unit of time, from the ship type. */
    private int speed;

    /** Baseline movement speed, before any buff changes it. */
    private int baseSpeed;

    /** Number of times the current stats have explicitly been restored. */
    private long baseStatsRestoreVersion;

    /** Weapon of this ship: fire rate, bullets, grenades and heat. */
    private final ShipWeapon weapon;

    /** Time spent inactive between hits. */
    private Cooldown destructionCooldown;
    /**
     * Time during which a hit cannot land. It outlasts
     * {@link #destructionCooldown} on purpose: the player gets the tail of it
     * back in control, which is the only chance they have to leave the spot
     * the enemies aimed at while the ship could not move.
     */
    private Cooldown invulnerabilityCooldown;

    private boolean isShieldActive = false;

    private static final Color[] CHAMELEON_COLORS = {
            Color.CYAN,
            Color.MAGENTA,
            Color.YELLOW,
            Color.ORANGE,
            Color.BLUE
    };

    private boolean chameleonHullActive;
    private long chameleonActivationTime;
    private Color colorBeforeChameleon;
    private double chameleonMovementRemainder;

    /** Whether the player-status slow debuff is affecting ship movement. */
    private boolean slowDebuffActive;
    /** Fractional slow movement retained independently for each direction. */
    private final double[] slowMovementRemainders = new double[4];

    private int widthBeforeChameleon;
    private int heightBeforeChameleon;
    private int normalPositionY;

    /** Duration of the damage flashing feedback in milliseconds (0.5s). */
    private static final int DAMAGE_FEEDBACK_DURATION = 500;
    /** Duration of the protection after a hit, in milliseconds (2s). */
    private static final int INVULNERABILITY_DURATION = 2000;
    /** Time the ship cannot move after a hit, in milliseconds (1s). */
    private static final int STUN_DURATION = 1000;
    /** Rate in ms at which the ship color alternates during damage feedback. */
    private static final int FLASH_INTERVAL = 100;
    /** Default normal color of the ship. */
    private static final Color DEFAULT_COLOR = Color.GREEN;

    /** Cooldown tracking the 0.5s damage feedback duration. */
    private Cooldown damageFeedbackCooldown;
    /** Timestamp tracking when the damage effect started. */
    private long damageFeedbackStartTime;

    /**
     * Constructor, establishes the ship's properties.
     *
     * @param positionX
     *                  Initial position of the ship in the X axis.
     * @param positionY
     *                  Initial position of the ship in the Y axis.
     */
    public Ship(final int positionX, final int positionY) {
        this(positionX, positionY, ShipType.STANDARD);
    }

    /**
     * Constructor, establishes the ship's properties from a selected type.
     *
     * @param positionX
     *                  Initial position of the ship in the X axis.
     * @param positionY
     *                  Initial position of the ship in the Y axis.
     * @param shipType
     *                  Selected ship type, source of speed, fire rate and lives.
     */
    public Ship(final int positionX, final int positionY,
                final ShipType shipType) {
        super(positionX, positionY, 13 * 2, 8 * 2, Color.GREEN);

        if (shipType == null)
            throw new IllegalArgumentException("Ship type cannot be null.");

        this.shipType = shipType;
        this.baseSpeed = shipType.getSpeed();
        this.speed = this.baseSpeed;
        this.weapon = new ShipWeapon(shipType);
        this.spriteType = SpriteType.Ship;
        this.destructionCooldown = Core.getCooldown(STUN_DURATION);
        this.invulnerabilityCooldown =
                Core.getCooldown(INVULNERABILITY_DURATION);
        this.damageFeedbackCooldown = Core.getCooldown(DAMAGE_FEEDBACK_DURATION);
    }

    /**
     * Moves the ship speed uni ts right, or until the right screen border is
     * reached.
     */
    public final void moveRight() {
        if (this.slowDebuffActive) {
            this.positionX += getSlowedMovementPixels(0);
            return;
        }
        this.positionX += this.speed;
        addChameleonMovement(1);
    }

    /**
     * Moves the ship speed units left, or until the left screen border is
     * reached.
     */
    public final void moveLeft() {
        if (this.slowDebuffActive) {
            this.positionX -= getSlowedMovementPixels(1);
            return;
        }
        this.positionX -= this.speed;
        addChameleonMovement(-1);
    }

    /** Enables or disables the PlayerStatus-owned slow movement modifier. */
    final void setSlowDebuffActive(final boolean active) {
        if (this.slowDebuffActive != active)
            resetSlowMovementRemainders();
        this.slowDebuffActive = active;
    }

    /** Clears fractional movement after the effective speed changes. */
    final void resetSlowMovementRemainders() {
        for (int i = 0; i < this.slowMovementRemainders.length; i++)
            this.slowMovementRemainders[i] = 0;
    }

    /**
     * Applies half of the current movement distance while retaining fractional
     * pixels per direction. Separate remainders prevent a direction change
     * from converting a fraction in one direction into movement in the other.
     *
     * @param direction Direction slot, kept separate to avoid cross-direction
     *                  carry.
     * @return Whole pixels to move in this update.
     */
    private int getSlowedMovementPixels(final int direction) {
        double movement = getMovementSpeed() * 0.5
                + this.slowMovementRemainders[direction];
        int wholePixels = (int) Math.floor(movement + 1e-9);
        this.slowMovementRemainders[direction] = movement - wholePixels;
        return wholePixels;
    }

    /**
     * Shoots a bullet upwards.
     *
     * @param bullets
     *                List of bullets on screen, to add the new bullet.
     * @return Number of bullets added to the screen.
     */
    public final int shoot(final Set<Bullet> bullets) {
        return this.weapon.shoot(bullets, this.positionX + this.width / 2,
                this.positionY, this.chameleonHullActive);
    }

    /**
     * Fires the bullets still owed by a RAPID burst, one per shot delay.
     *
     * @param bullets
     *                List of bullets on screen, to add the new bullet.
     * @return Number of bullets added to the screen.
     */
    public final int updateBurst(final Set<Bullet> bullets) {
        return this.weapon.updateBurst(bullets,
                this.positionX + this.width / 2, this.positionY,
                this.chameleonHullActive || this.isDestroyed());
    }

    /**
     * Enables or disables the Hyperfire shooting buff.
     *
     * @param enabled True to enable Hyperfire, false to disable it.
     */
    public final void setHyperfireEnabled(final boolean enabled) {
        this.weapon.setHyperfireEnabled(enabled);
    }

    /**
     * Checks whether Hyperfire is currently enabled.
     */
    public final boolean isHyperfireEnabled() {
        return this.weapon.isHyperfireEnabled();
    }

    /**
     * Enables or disables the Twin Cannon buff (double barrel).
     *
     * @param active
     *            True to shoot two parallel bullets.
     */
    public final void setTwinCannonActive(final boolean active) {
        this.weapon.setTwinCannonActive(active);
    }

    /**
     * Checks whether the Twin Cannon buff is currently active.
     *
     * @return True if the ship shoots two parallel bullets.
     */
    public final boolean isTwinCannonActive() {
        return this.weapon.isTwinCannonActive();
    }

    /**
     * Adds grenades to the ship's stock.
     *
     * @param amount
     *            Number of grenades to add.
     */
    public final void addGrenades(final int amount) {
        this.weapon.addGrenades(amount);
    }

    /**
     * Getter for the number of grenades left.
     *
     * @return Number of grenades left.
     */
    public final int getGrenadeCount() {
        return this.weapon.getGrenadeCount();
    }

    /**
     * Launches a grenade upwards if the ship has one and the launcher is
     * ready. Like the bullets, grenades cannot be launched while the
     * Chameleon Hull is active.
     *
     * @param grenades
     *            Set of grenades on screen, to add the new grenade.
     * @param detonationY
     *            Altitude at which the grenade explodes if it hits nothing.
     * @return True if a grenade was launched.
     */
    public final boolean launchGrenade(final Set<Grenade> grenades,
                                       final int detonationY) {
        return this.weapon.launchGrenade(grenades,
                this.positionX + this.width / 2, this.positionY, detonationY,
                this.chameleonHullActive || this.isDestroyed());
    }

    /**
     * Updates status and visual feedback of the ship.
     */
    public final void update() {
        if (this.chameleonHullActive) {
            long elapsed = GameClock.nanoTime() - this.chameleonActivationTime;

            int index = (int) ((elapsed / entity.item.ChameleonHull.COLOR_INTERVAL_NANOS)
                    % CHAMELEON_COLORS.length);

            setColor(CHAMELEON_COLORS[index]);
        } else if (this.damageFeedbackCooldown != null
                && !this.damageFeedbackCooldown.checkFinished()) {
            // Alternate red and normal for 0.5s immediately after damage
            long elapsed = GameClock.currentTimeMillis() - this.damageFeedbackStartTime;
            if ((elapsed / FLASH_INTERVAL) % 2 == 0) {
                setColor(Color.RED);
            } else {
                setColor(this.baseColor);
            }
        } else {
            // Restore default color once the feedback is over
            setColor(this.baseColor);
        }

        if (!this.destructionCooldown.checkFinished())
            this.spriteType = SpriteType.ShipDestroyed;
        else
            this.spriteType = SpriteType.Ship;
    }

    /**
     * Switches the ship to its destroyed state.
     */
    public final void destroy() {
        if (this.chameleonHullActive) {
            return;
        }

        // The Twin Cannon buff expires when a life is lost.
        this.weapon.setTwinCannonActive(false);
        deactivateChameleonHull();
        this.destructionCooldown.reset();
        this.invulnerabilityCooldown.reset();
    }

    /**
     * Checks if the ship is destroyed.
     *
     * @return True if the ship is currently destroyed.
     */
    public final boolean isDestroyed() {
        return !this.destructionCooldown.checkFinished();
    }

    /**
     * Checks if the ship is still protected by the recovery from an earlier
     * hit. The protection lasts longer than {@link #isDestroyed()}, so a ship
     * that has its controls back can still be immune for a moment.
     *
     * @return True if a hit cannot land on the ship right now.
     */
    public final boolean isInvulnerable() {
        return !this.invulnerabilityCooldown.checkFinished();
    }

    /**
     * Getter for the ship's speed.
     *
     * @return Speed of the ship.
     */
    public final int getSpeed() {
        return this.speed;
    }

    /**
     * Getter for the type this ship was created from.
     *
     * @return Selected ship type.
     */
    public final ShipType getShipType() {
        return this.shipType;
    }

    /**
     * Getter for the heat of the gun.
     *
     * @return Weapon heat of this ship.
     */
    public final WeaponHeat getWeaponHeat() {
        return this.weapon.getWeaponHeat();
    }

    /**
     * Changes the bullet type and cancels any burst still in flight.
     *
     * @param bulletType
     *                   New bullet type.
     */
    public final void setBulletType(final BulletType bulletType) {
        this.weapon.setBulletType(bulletType);
    }

    /**
     * Returns the bullet type the ship is firing now. It can differ from the
     * ship type's default after setBulletType().
     *
     * @return Current bullet type.
     */
    public final BulletType getCurrentBulletType() {
        return this.weapon.getCurrentBulletType();
    }

    /** @return Time between shots in milliseconds. */
    public final int getShootingInterval() {
        return this.weapon.getShootingInterval();
    }

    /** @return Baseline movement speed. */
    public final int getBaseSpeed() {
        return this.baseSpeed;
    }

    /** @return Baseline time between shots in milliseconds. */
    public final int getBaseShootingInterval() {
        return this.weapon.getBaseShootingInterval();
    }

    /**
     * Changes the ship's current movement speed. Zero stops movement.
     *
     * @param speed
     *              Non-negative movement distance per update.
     * @throws IllegalArgumentException
     *                                  If the speed is negative.
     */
    public final void setSpeed(final int speed) {
        if (speed < 0)
            throw new IllegalArgumentException(
                    "Ship speed must be non-negative.");
        this.speed = speed;
    }

    /**
     * Sets the baseline movement speed without changing the current speed.
     *
     * @param speed
     *              Positive movement distance per update.
     * @throws IllegalArgumentException
     *                                  If the baseline speed is not positive.
     */
    public final void setBaseSpeed(final int speed) {
        if (speed <= 0)
            throw new IllegalArgumentException(
                    "Base ship speed must be positive.");
        this.baseSpeed = speed;
    }

    /**
     * Changes the firing interval. The upstream ship measures the interval
     * from the time of the last shot, so there is no cooldown to restart.
     *
     * @param shootingInterval
     *                         Positive interval in milliseconds.
     * @throws IllegalArgumentException
     *                                  If the interval is not positive.
     */
    public final void setShootingInterval(final int shootingInterval) {
        this.weapon.setShootingInterval(shootingInterval);
    }

    /**
     * Sets the baseline shooting interval without changing the current one.
     *
     * @param shootingInterval
     *                         Positive interval in milliseconds.
     * @throws IllegalArgumentException
     *                                  If the baseline interval is not positive.
     */
    public final void setBaseShootingInterval(final int shootingInterval) {
        this.weapon.setBaseShootingInterval(shootingInterval);
    }

    /** Restores the current speed and shooting interval to their baselines. */
    public final void restoreBaseStats() {
        this.speed = this.baseSpeed;
        this.weapon.restoreBaseShootingInterval();
        this.baseStatsRestoreVersion++;
    }

    /** @return Version used internally to detect an explicit base-stat restore. */
    final long getBaseStatsRestoreVersion() {
        return this.baseStatsRestoreVersion;
    }

    public boolean isShieldActive() {
        return this.isShieldActive;
    }

    /**
     * Turns the Energy Shield on or off. A ship that is not shield-capable
     * ignores a request to turn it on, so any item or buff that raises the
     * shield through here follows the same rule (R1). Turning it off always
     * works.
     *
     * @param active
     *            Whether the Energy Shield should be up.
     */
    public void setShieldActive(final boolean active) {
        if (active && !this.shipType.isShieldCapable())
            return;
        this.isShieldActive = active;
    }

    /**
     * Drops the bullets a burst still owes. Used when the ship stops being
     * allowed to shoot part-way through one, so the remaining shots are
     * lost rather than fired once shooting is allowed again.
     */
    public final void cancelBurst() {
        this.weapon.cancelBurst();
    }

    public final void activateChameleonHull() {
        if (!this.chameleonHullActive) {
            cancelBurst();
            this.colorBeforeChameleon = getColor();
            this.widthBeforeChameleon = this.width;
            this.heightBeforeChameleon = this.height;
            this.normalPositionY = this.positionY;

            this.width = entity.item.ChameleonHull.BALL_SIZE;
            this.height = entity.item.ChameleonHull.BALL_SIZE;
        }

        this.chameleonHullActive = true;
        this.chameleonActivationTime = GameClock.nanoTime();

        setColor(CHAMELEON_COLORS[0]);
    }

    public final void deactivateChameleonHull() {
        if (this.chameleonHullActive) {
            setColor(this.colorBeforeChameleon);

            this.width = this.widthBeforeChameleon;
            this.height = this.heightBeforeChameleon;
            this.positionY = this.normalPositionY;
        }

        this.chameleonHullActive = false;
        this.chameleonMovementRemainder = 0;
    }

    public final boolean isChameleonHullActive() {
        return this.chameleonHullActive;
    }

    public final double getMovementSpeed() {
        return this.speed * (this.chameleonHullActive
                ? entity.item.ChameleonHull.SPEED_MULTIPLIER
                : 1.0);
    }

    /** Adds the power-up movement; the original movement code is preserved. */
    private void addChameleonMovement(final int direction) {
        if (!this.chameleonHullActive) {
            return;
        }

        this.chameleonMovementRemainder += direction * this.speed
                * (entity.item.ChameleonHull.SPEED_MULTIPLIER - 1.0);

        int extraPixels = (int) (this.chameleonMovementRemainder >= 0
                ? Math.floor(this.chameleonMovementRemainder + 1e-9)
                : Math.ceil(this.chameleonMovementRemainder - 1e-9));

        this.positionX += extraPixels;
        this.chameleonMovementRemainder -= extraPixels;
    }

    public final void moveUp() {
        if (this.chameleonHullActive && !isDestroyed()) {
            if (this.slowDebuffActive)
                this.positionY -= getSlowedMovementPixels(2);
            else
                this.positionY -= (int) getMovementSpeed();
        }
    }

    public final void moveDown() {
        if (this.chameleonHullActive && !isDestroyed()) {
            if (this.slowDebuffActive)
                this.positionY += getSlowedMovementPixels(3);
            else
                this.positionY += (int) getMovementSpeed();
        }
    }

    /**
     * Triggers the 0.5-second red flashing damage feedback.
     */
    public final void triggerDamageFeedback() {
        if (this.chameleonHullActive || this.isShieldActive) {
            return;
        }
        this.damageFeedbackStartTime = GameClock.currentTimeMillis();
        this.damageFeedbackCooldown.reset();
    }
    public final void setBaseColor(final Color color) {
        if (color == null) {
            throw new IllegalArgumentException("Base color cannot be null.");
        }

        this.baseColor = color;
        setColor(color);
    }

    public final void pauseTimers(final long pausedMillis) {
        if (pausedMillis < 0) {
            throw new IllegalArgumentException(
                    "Pause duration cannot be negative.");
        }

        this.destructionCooldown.pauseFor(pausedMillis);
        this.invulnerabilityCooldown.pauseFor(pausedMillis);
        this.damageFeedbackCooldown.pauseFor(pausedMillis);
        this.weapon.pauseTimers(pausedMillis);

        if (this.damageFeedbackStartTime != 0) {
            this.damageFeedbackStartTime += pausedMillis;
        }

        if (this.chameleonHullActive) {
            this.chameleonActivationTime += pausedMillis * 1_000_000L;
        }
    }


}
