package entity;

import engine.Cooldown;
import engine.Core;
import engine.GameClock;
import java.util.Set;

/**
 * Weapon of the player's ship: fire rate, bullet type, bursts, Hyperfire,
 * Twin Cannon, grenades and weapon heat.
 *
 * The ship owns one weapon and delegates to it. The weapon knows nothing
 * about the ship's position or status; the ship passes in where to fire from
 * and whether firing is currently blocked.
 */
public class ShipWeapon {

    /** Distance from the ship center to each barrel of the Twin Cannon. */
    private static final int TWIN_CANNON_OFFSET = 8;
    /** Minimum time between two grenade launches. */
    private static final int GRENADE_COOLDOWN = 800;
    /** Maximum number of grenades the ship can carry. */
    private static final int MAX_GRENADES = 1;

    /** Time between shots, taken from the ship type. */
    private int shootingInterval;

    /** Baseline time between shots, before any buff changes it. */
    private int baseShootingInterval;

    /** Bullet type the ship is currently firing. */
    private BulletType currentBulletType;

    /** Bullets still owed by an in-flight RAPID burst. */
    private int remainingShots = 0;

    /** Time the next bullet of a burst may be fired. */
    private long nextShotTime = 0;

    /** Speed of the bullets shot by the ship, from the bullet type. */
    private int bulletSpeed;

    /** Whether the Hyperfire buff is currently enabled. */
    private boolean hyperfireEnabled = false;

    /** Heat of the gun; shooting constantly overheats and jams it. */
    private final WeaponHeat weaponHeat = new WeaponHeat();

    /** Whether the Twin Cannon buff (double barrel) is currently active. */
    private boolean twinCannonActive = false;
    /** Grenades left (given by the Cluster Grenade item). */
    private int grenadeCount = 0;
    /** Minimum time between two grenade launches. */
    private final Cooldown grenadeCooldown;

    /** Time of the last shot. */
    private long lastShotTime = 0;

    /**
     * Constructor, takes the fire rate and bullet type from the ship type.
     *
     * @param shipType
     *                 Selected ship type, source of fire rate and bullets.
     */
    public ShipWeapon(final ShipType shipType) {
        this.baseShootingInterval = shipType.getShootingInterval();
        this.shootingInterval = this.baseShootingInterval;
        this.currentBulletType = shipType.getBulletType();
        this.bulletSpeed = this.currentBulletType.getSpeed();
        this.grenadeCooldown = Core.getCooldown(GRENADE_COOLDOWN);
    }

    /**
     * Shoots a bullet upwards.
     *
     * @param bullets
     *                List of bullets on screen, to add the new bullet.
     * @param x
     *                Center of the shot on the X axis.
     * @param y
     *                Starting position of the shot on the Y axis.
     * @param blocked
     *                True if the ship cannot shoot right now.
     * @return Number of bullets added to the screen.
     */
    public final int shoot(final Set<Bullet> bullets, final int x, final int y,
                           final boolean blocked) {
        if (blocked) {
            return 0;
        }

        long currentTime = GameClock.currentTimeMillis();

        int interval = this.shootingInterval;

        if (this.hyperfireEnabled) {
            interval = (int) (this.shootingInterval * 0.40);
        }

        if (lastShotTime != 0 && currentTime - lastShotTime < interval) {
            return 0;
        }

        if (!this.weaponHeat.canShoot(currentTime)) {
            return 0;
        }

        lastShotTime = currentTime;
        this.weaponHeat.addShot(currentTime);

        // A MULTI shot spreads sideways and owes no follow-up bullets.
        if (this.currentBulletType == BulletType.MULTI) {
            int count = 0;
            if (bullets.add(BulletPool.getBullet(x, y, this.bulletSpeed, -2,
                    Bullet.Owner.PLAYER)))
                count++;
            if (bullets.add(BulletPool.getBullet(x, y, this.bulletSpeed, 0,
                    Bullet.Owner.PLAYER)))
                count++;
            if (bullets.add(BulletPool.getBullet(x, y, this.bulletSpeed, 2,
                    Bullet.Owner.PLAYER)))
                count++;
            return count;
        }

        int added = addPlayerBullets(bullets, x, y);

        this.remainingShots = this.currentBulletType.getShotCount() - 1;
        this.nextShotTime = currentTime
                + this.currentBulletType.getShotDelay();

        return added;
    }

    /**
     * Adds the bullets of one straight shot: one bullet, or two parallel
     * bullets while the Twin Cannon is active.
     *
     * @param bullets
     *            Bullets on screen, to add the new bullets.
     * @param x
     *            Center of the shot on the X axis.
     * @param y
     *            Starting position of the shot on the Y axis.
     * @return Number of bullets added.
     */
    private int addPlayerBullets(final Set<Bullet> bullets, final int x,
                                 final int y) {
        if (this.twinCannonActive) {
            int count = 0;
            if (bullets.add(BulletPool.getBullet(x - TWIN_CANNON_OFFSET, y,
                    this.bulletSpeed, Bullet.Owner.PLAYER)))
                count++;
            if (bullets.add(BulletPool.getBullet(x + TWIN_CANNON_OFFSET, y,
                    this.bulletSpeed, Bullet.Owner.PLAYER)))
                count++;
            return count;
        }
        return bullets.add(BulletPool.getBullet(x, y, this.bulletSpeed,
                Bullet.Owner.PLAYER)) ? 1 : 0;
    }

    /**
     * Fires the bullets still owed by a RAPID burst, one per shot delay.
     *
     * The Chameleon Hull blocks shoot(), so it has to block the rest of a
     * burst too. The shots are cancelled when it is picked up, and the
     * blocked flag keeps the rule true however this method is reached.
     *
     * @param bullets
     *                List of bullets on screen, to add the new bullet.
     * @param x
     *                Center of the shot on the X axis.
     * @param y
     *                Starting position of the shot on the Y axis.
     * @param blocked
     *                True if the ship cannot shoot right now.
     * @return Number of bullets added to the screen.
     */
    public final int updateBurst(final Set<Bullet> bullets, final int x,
                                 final int y, final boolean blocked) {
        if (this.remainingShots <= 0 || blocked) {
            return 0;
        }

        long currentTime = GameClock.currentTimeMillis();

        if (currentTime < this.nextShotTime) {
            return 0;
        }

        int added = addPlayerBullets(bullets, x, y);

        this.remainingShots--;
        this.nextShotTime = currentTime
                + this.currentBulletType.getShotDelay();

        return added;
    }

    /**
     * Drops the bullets a burst still owes. Used when the ship stops being
     * allowed to shoot part-way through one, so the remaining shots are
     * lost rather than fired once shooting is allowed again.
     */
    public final void cancelBurst() {
        this.remainingShots = 0;
        this.nextShotTime = 0;
    }

    /**
     * Launches a grenade upwards if the ship has one and the launcher is
     * ready.
     *
     * @param grenades
     *            Set of grenades on screen, to add the new grenade.
     * @param x
     *            Center of the launch on the X axis.
     * @param y
     *            Starting position of the launch on the Y axis.
     * @param detonationY
     *            Altitude at which the grenade explodes if it hits nothing.
     * @param blocked
     *            True if the ship cannot launch right now.
     * @return True if a grenade was launched.
     */
    public final boolean launchGrenade(final Set<Grenade> grenades,
                                       final int x, final int y, final int detonationY,
                                       final boolean blocked) {
        if (blocked) {
            return false;
        }
        if (this.grenadeCount > 0 && this.grenadeCooldown.checkFinished()) {
            this.grenadeCooldown.reset();
            this.grenadeCount--;
            grenades.add(new Grenade(x, y, detonationY));
            return true;
        }
        return false;
    }

    /**
     * Adds grenades to the ship's stock.
     *
     * @param amount
     *            Number of grenades to add.
     */
    public final void addGrenades(final int amount) {
        this.grenadeCount = Math.min(MAX_GRENADES,
                this.grenadeCount + amount);
    }

    /**
     * Getter for the number of grenades left.
     *
     * @return Number of grenades left.
     */
    public final int getGrenadeCount() {
        return this.grenadeCount;
    }

    /**
     * Enables or disables the Hyperfire shooting buff.
     *
     * @param enabled True to enable Hyperfire, false to disable it.
     */
    public final void setHyperfireEnabled(final boolean enabled) {
        this.hyperfireEnabled = enabled;
    }

    /**
     * Checks whether Hyperfire is currently enabled.
     */
    public final boolean isHyperfireEnabled() {
        return this.hyperfireEnabled;
    }

    /**
     * Enables or disables the Twin Cannon buff (double barrel).
     *
     * @param active
     *            True to shoot two parallel bullets.
     */
    public final void setTwinCannonActive(final boolean active) {
        this.twinCannonActive = active;
    }

    /**
     * Checks whether the Twin Cannon buff is currently active.
     *
     * @return True if the ship shoots two parallel bullets.
     */
    public final boolean isTwinCannonActive() {
        return this.twinCannonActive;
    }

    /**
     * Getter for the heat of the gun.
     *
     * @return Weapon heat of this ship.
     */
    public final WeaponHeat getWeaponHeat() {
        return this.weaponHeat;
    }

    /**
     * Changes the bullet type and cancels any burst still in flight.
     *
     * @param bulletType
     *                   New bullet type.
     */
    public final void setBulletType(final BulletType bulletType) {
        if (bulletType == null)
            throw new IllegalArgumentException("Bullet type cannot be null.");
        this.currentBulletType = bulletType;
        this.bulletSpeed = bulletType.getSpeed();
        cancelBurst();
    }

    /**
     * Returns the bullet type the ship is firing now. It can differ from the
     * ship type's default after setBulletType().
     *
     * @return Current bullet type.
     */
    public final BulletType getCurrentBulletType() {
        return this.currentBulletType;
    }

    /** @return Time between shots in milliseconds. */
    public final int getShootingInterval() {
        return this.shootingInterval;
    }

    /** @return Baseline time between shots in milliseconds. */
    public final int getBaseShootingInterval() {
        return this.baseShootingInterval;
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
        if (shootingInterval <= 0)
            throw new IllegalArgumentException(
                    "Shooting interval must be positive (milliseconds).");
        this.shootingInterval = shootingInterval;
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
        if (shootingInterval <= 0)
            throw new IllegalArgumentException(
                    "Base shooting interval must be positive (milliseconds).");
        this.baseShootingInterval = shootingInterval;
    }

    /** Restores the current shooting interval to its baseline. */
    public final void restoreBaseShootingInterval() {
        setShootingInterval(this.baseShootingInterval);
    }

    /**
     * Moves the weapon timers forward by the time the game was paused.
     *
     * @param pausedMillis
     *                     Pause duration in milliseconds.
     */
    public final void pauseTimers(final long pausedMillis) {
        this.grenadeCooldown.pauseFor(pausedMillis);

        if (this.lastShotTime != 0) {
            this.lastShotTime += pausedMillis;
        }

        if (this.nextShotTime != 0) {
            this.nextShotTime += pausedMillis;
        }
    }
}
