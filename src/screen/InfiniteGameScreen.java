package screen;

import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import vfx.ParticleSystem;

import audio.AudioManager;
import records.RunSession;
import records.Achievement;
import records.RecordsService;
import event.EnemyDefeatedEvent;
import event.GameplayEventListener;
import event.GameplayEventPublisher;
import java.util.Map;
import java.util.IdentityHashMap;
import java.util.UUID;

import engine.Cooldown;
import engine.ControlsConfig;
import engine.Core;
import engine.DrawManager.SpriteType;
import engine.GameState;
import entity.Bullet;
import entity.BulletPool;
import entity.Entity;
import entity.Ship;
import entity.BulletType;
import engine.CampaignUpgrades;
import entity.ShipType;
import entity.ZigzagEnemyShip;
import engine.DifficultyAdjustWhilePlaying;

/**
 * Implements the infinite mode game screen: zigzagging enemies keep spawning
 * from the top of the screen until the player runs out of lives or quits.
 */
public class InfiniteGameScreen extends Screen {

    private static final int SEPARATION_LINE_HEIGHT = 40;
    private static final int SIDE_MARGIN = 20;
    private static final int INPUT_DELAY = 6000;
    private static final int ENEMY_WIDTH = 12 * 2;
    private static final int INITIAL_SPAWN_INTERVAL = 1000;
    private static final int MINIMUM_SPAWN_INTERVAL = 300;
    private static final int SPAWN_INTERVAL_STEP = 10;
    private static final int KILLS_PER_SPEED_UP = 20;
    private static final int MAXIMUM_FALL_SPEED = 3;
    private static final int SCREEN_CHANGE_INTERVAL = 1500;
    private static final int ENEMY_BULLET_SPEED = 4;
    private static final double ENEMY_FIRE_CHANCE = 0.003;

    /** Opens the Endless Shop. Ignored if bound to movement or firing. */
    private static final int SHOP_KEY = KeyEvent.VK_O;
    /** Toggles Rapid Burst. Ignored if bound to movement or firing. */
    private static final int RAPID_BURST_KEY = KeyEvent.VK_B;
    /** Leaves the run. It cannot be bound to a control. */
    private static final int LEAVE_KEY = KeyEvent.VK_ESCAPE;

    private int getEnemyBulletSpeed() {
        return (int) DifficultyAdjustWhilePlaying.getInstance().adjustEnemyBulletSpeed(ENEMY_BULLET_SPEED);
    }

    private Ship ship;
    private List<ZigzagEnemyShip> enemies;
    private Set<Bullet> bullets;
    private Set<Bullet> enemyBullets;
    private Cooldown spawnCooldown;
    private Cooldown screenFinishedCooldown;
    private int score;
    private int lives;
    /** Lives the player started with. */
    private int maxLives;
    /** Ship selected by the player in Hangar. */
    private final ShipType selectedShipType;
    /** Total bullets shot by the player. */
    private int bulletsShot;
    private int shipsDestroyed;
    private boolean gameOver;

    /** Whether the player requested the Endless Shop. */
    private boolean shopRequested;

    /** Prevents opening the Shop repeatedly while holding the shop key. */
    private boolean shopKeyHeld;

    /** Prevents Esc from abandoning the run after closing Shop. */
    private boolean ignoreEscapeUntilRelease;

    /** Prevents repeated Rapid Burst switching while holding its key. */
    private boolean rapidBurstKeyHeld;

    /** Upgrades owned during this Endless run. */
    private CampaignUpgrades activeUpgrades = CampaignUpgrades.none();

    private RunSession runSession;
    private boolean abandoned;
    private RecordsService recordsService;
    private Achievement visibleAchievement;
    private long achievementNoticeUntil;
    private final GameplayEventPublisher recordsEvents = new GameplayEventPublisher();
    private final Map<Entity,String> defeatIds = new IdentityHashMap<Entity,String>();
    private ParticleSystem particleSystem;
    private long gameStartTime;
    /** Active play time in seconds (pause, shop and game over excluded); drives the background. */
    private double elapsedPlaySeconds;
    /** Time of the previous counted frame, or 0 when the clock must restart. */
    private long lastTickNanos;
    private int lastCountdown = -1;
    /** Pause menu; P opens it during play (Esc still leaves the run). */
    private final PauseMenu pauseMenu = new PauseMenu();

    public InfiniteGameScreen(final GameState gameState, final int width,
                              final int height, final int fps) {
        this(gameState, width, height, fps, null);
    }

    public InfiniteGameScreen(final GameState gameState, final int width,
                              final int height, final int fps, final RunSession runSession) {
        this(gameState, width, height, fps,
                runSession, ShipType.STANDARD);
    }

    public InfiniteGameScreen(final GameState gameState, final int width,
                              final int height, final int fps, final RunSession runSession,
                              final ShipType selectedShipType) {

        super(width, height, fps);

        if (selectedShipType == null) {
            throw new IllegalArgumentException(
                    "Selected ship type cannot be null.");
        }

        this.selectedShipType = selectedShipType;
        this.runSession = runSession;
        this.recordsService = Core.getRecordsService();
        this.recordsEvents.subscribe(EnemyDefeatedEvent.class,
                new GameplayEventListener<EnemyDefeatedEvent>() {
                    public void onEvent(final EnemyDefeatedEvent event) {
                        if (recordsService != null)
                            recordsService.enemyDefeated(event.getRunId(), event.getEventId());
                    }
                });

        this.score = gameState.getScore();
        this.lives = gameState.getLivesRemaining();
        this.maxLives = this.lives;
        this.bulletsShot = gameState.getBulletsShot();
        this.shipsDestroyed = gameState.getShipsDestroyed();
    }

    public final void initialize() {
        super.initialize();

        this.ship = new Ship(
                this.width / 2,
                this.height - 30,
                this.selectedShipType);

        this.ship.setBaseColor(ShipCustomization.getColor());
        this.enemies = new ArrayList<ZigzagEnemyShip>();
        this.bullets = new HashSet<Bullet>();
        this.enemyBullets = new HashSet<Bullet>();
        this.spawnCooldown = Core.getCooldown(INITIAL_SPAWN_INTERVAL);
        this.spawnCooldown.reset();
        this.screenFinishedCooldown = Core.getCooldown(SCREEN_CHANGE_INTERVAL);
        this.particleSystem = new ParticleSystem();
        this.gameStartTime = System.currentTimeMillis();
        this.elapsedPlaySeconds = 0;
        this.lastTickNanos = 0;
        setBackgroundEndlessTime(0);
        this.lastCountdown = -1;
        this.inputDelay = Core.getCooldown(INPUT_DELAY);
        this.inputDelay.reset();

        AudioManager.playBGM("audio/bgm/music_game.wav");
    }

    public final int run() {
        try { super.run(); }
        finally {
            // Never leave the gameplay clock stopped for the next screen.
            this.pauseMenu.close(null);
            if (runSession != null) runSession.stopActiveSegment(System.nanoTime());
        }

        this.logger.info("Infinite mode ended with a score of " + this.score);
        return this.returnCode;
    }

    protected final void update() {
        super.update();
        // While paused, only the pause menu runs; the game stays frozen.
        if (updatePause()) {
            // The background clock stops while paused.
            this.lastTickNanos = 0;
            return;
        }
        updateBackgroundClock();
        if (this.recordsService != null) {
            long now = System.currentTimeMillis();
            if (this.visibleAchievement == null || now >= this.achievementNoticeUntil) {
                this.visibleAchievement = this.recordsService.pollNotification();
                if (this.visibleAchievement != null) {
                    AudioManager.playSFX("audio/sfx/achievement_unlock.wav");
                }
                this.achievementNoticeUntil = this.visibleAchievement == null ? 0 : now + 3000;
            }
        }

        //update the current lives remaining to the DifficultyAdjustWhilePlaying class
        DifficultyAdjustWhilePlaying.getInstance().update(this.lives);

        if (this.inputDelay.checkFinished() && !this.gameOver) {

            // Open the Shop once per shop key press. Ignored if the key is
            // also bound to movement or firing, so a shot cannot open it.
            boolean shopKeyDown = !isKeyBoundElsewhere(SHOP_KEY)
                    && inputManager.isKeyDown(SHOP_KEY);

            boolean openShop =
                    shopKeyDown && !this.shopKeyHeld;

            this.shopKeyHeld = shopKeyDown;

            if (openShop) {
                this.shopRequested = true;
                this.isRunning = false;
                return;
            }

            if (runSession != null) runSession.startActiveSegment(System.nanoTime());
            if (runSession != null && recordsService != null)
                recordsService.activeDuration(runSession.getRunId(), runSession.getActiveDurationMillis(System.nanoTime()));

            boolean escapeDown =
                    inputManager.isKeyDown(LEAVE_KEY);

            // After closing the Shop, ignore Esc until it has been released.
            if (this.ignoreEscapeUntilRelease && !escapeDown) {
                this.ignoreEscapeUntilRelease = false;
            }

            if (escapeDown
                    && !this.ignoreEscapeUntilRelease
                    && this.pauseMenu.isEscapeFree(inputManager)) {
                abandonRun();
                return;
            }

            updatePlayerControls();
            spawnEnemy();
            moveEnemies();
            shootEnemies();
        }

        this.ship.update();
        manageCollisions();
        cleanBullets();
        this.particleSystem.update();
        draw();

        if (this.lives == 0 && !this.gameOver) {
            this.gameOver = true;
            AudioManager.playSFX("audio/sfx/game_over.wav");
            if (runSession != null) runSession.stopActiveSegment(System.nanoTime());
            this.screenFinishedCooldown.reset();
        }

        if (this.gameOver && this.screenFinishedCooldown.checkFinished())
            this.isRunning = false;
    }

    /**
     * Advances the play-time clock and updates the background intensity.
     * The clock only runs while the player can act, so the background gets
     * more intense with the time actually played.
     */
    private void updateBackgroundClock() {
        long now = System.nanoTime();
        if (this.inputDelay.checkFinished() && !this.gameOver) {
            if (this.lastTickNanos != 0) {
                double dt = (now - this.lastTickNanos) / 1_000_000_000.0;
                // Ignore long gaps (shop, window freeze) instead of counting them.
                if (dt > 0 && dt < 0.25)
                    this.elapsedPlaySeconds += dt;
            }
            this.lastTickNanos = now;
        } else {
            this.lastTickNanos = 0;
        }
        setBackgroundEndlessTime(this.elapsedPlaySeconds);
    }

    /** Leaves the run early; it counts as abandoned for the records. */
    private void abandonRun() {
        this.abandoned = true;
        if (recordsService != null && runSession != null) recordsService.abandonRun(runSession.getRunId());
        if (runSession != null) runSession.stopActiveSegment(System.nanoTime());
        // Leaving plays the same back sound as the menu screens.
        AudioManager.playSFX("audio/sfx/menu_back.wav");
        this.isRunning = false;
    }

    /**
     * Opens, runs and closes the pause menu. P opens it during play; P or
     * Esc closes it. Esc outside the menu still leaves the run, as before.
     * While paused the gameplay clock is stopped.
     *
     * @return True if the game is paused (or was just quit) this frame, so
     *         the rest of the update must be skipped.
     */
    private boolean updatePause() {
        boolean togglePressed = this.pauseMenu.pollToggle(inputManager, false);

        if (!this.pauseMenu.isOpen()) {
            if (!togglePressed || !this.inputDelay.checkFinished()
                    || this.gameOver)
                return false;
            this.pauseMenu.open();
            if (runSession != null) runSession.stopActiveSegment(System.nanoTime());
            this.logger.info("Endless run paused.");
        } else if (togglePressed) {
            this.pauseMenu.close(inputManager);
            AudioManager.playSFX("audio/sfx/menu_select.wav");
            this.logger.info("Endless run resumed.");
            return false;
        } else {
            PauseMenu.Action action = this.pauseMenu.handleInput(inputManager);
            if (action == PauseMenu.Action.RESUME) {
                this.pauseMenu.close(inputManager);
                AudioManager.playSFX("audio/sfx/menu_select.wav");
                this.logger.info("Endless run resumed.");
                return false;
            }
            if (action == PauseMenu.Action.QUIT) {
                this.pauseMenu.close(inputManager);
                abandonRun();
                return true;
            }
        }
        draw();
        return true;
    }

    /**
     * Reports whether the run is paused.
     *
     * @return True while the pause menu is shown.
     */
    public final boolean isPaused() {
        return this.pauseMenu.isOpen();
    }

    void updatePlayerControls() {
        if (this.ship.isDestroyed())
            return;

        // Switch between original weapon and purchased Rapid Burst.
        // Ignored if the key is also bound to movement or firing.
        boolean burstKeyDown = !isKeyBoundElsewhere(RAPID_BURST_KEY)
                && inputManager.isKeyDown(RAPID_BURST_KEY);

        if (this.activeUpgrades.hasRapidBurst()
                && this.selectedShipType != ShipType.SPEEDSTER
                && burstKeyDown
                && !this.rapidBurstKeyHeld) {

            BulletType nextType =
                    this.ship.getCurrentBulletType() == BulletType.RAPID
                            ? this.selectedShipType.getBulletType()
                            : BulletType.RAPID;

            this.ship.setBulletType(nextType);
        }

        this.rapidBurstKeyHeld = burstKeyDown;

        boolean moveRight = inputManager.isKeyDown(
                ControlsConfig.getKey(ControlsConfig.RIGHT));
        boolean moveLeft = inputManager.isKeyDown(
                ControlsConfig.getKey(ControlsConfig.LEFT));
        boolean isRightBorder = this.ship.getPositionX()
                + this.ship.getWidth() + this.ship.getSpeed() > this.width - 1;
        boolean isLeftBorder = this.ship.getPositionX()
                - this.ship.getSpeed() < 1;

        if (moveRight && !isRightBorder)
            this.ship.moveRight();
        if (moveLeft && !isLeftBorder)
            this.ship.moveLeft();
        if (inputManager.isKeyDown(ControlsConfig.getKey(ControlsConfig.FIRE))) {
            int fired = this.ship.shoot(this.bullets);
            this.bulletsShot += fired;
            // Play the shot sound only when a bullet was actually fired.
            if (fired > 0)
                AudioManager.playSFX("audio/sfx/player_shoot.wav");
        }
        if (!this.ship.isDestroyed()) {
            // Follow-up bullets of a rapid burst play the same shot sound,
            // so a burst does not sound like a single shot.
            int burstFired = this.ship.updateBurst(this.bullets);
            this.bulletsShot += burstFired;
            if (burstFired > 0)
                AudioManager.playSFX("audio/sfx/player_shoot.wav");
        }
    }

    /**
     * Checks whether a hotkey is also bound to movement or firing.
     *
     * @param keyCode
     *            Key to check.
     * @return True if the key is used by another control.
     */
    static boolean isKeyBoundElsewhere(final int keyCode) {
        return ControlsConfig.getKey(ControlsConfig.LEFT) == keyCode
                || ControlsConfig.getKey(ControlsConfig.RIGHT) == keyCode
                || ControlsConfig.getKey(ControlsConfig.FIRE) == keyCode;
    }

    private void spawnEnemy() {
        if (!this.spawnCooldown.checkFinished())
            return;

        int amplitude = ZigzagEnemyShip.getZigzagAmplitude();
        int minX = SIDE_MARGIN + amplitude;
        int maxX = this.width - SIDE_MARGIN - amplitude - ENEMY_WIDTH;
        int positionX = minX + (int) (Math.random() * (maxX - minX));

        SpriteType spriteType;
        double roll = Math.random();
        if (roll < 0.2)
            spriteType = SpriteType.EnemyShipC1;
        else if (roll < 0.6)
            spriteType = SpriteType.EnemyShipB1;
        else
            spriteType = SpriteType.EnemyShipA1;

        int fallSpeed = Math.min(MAXIMUM_FALL_SPEED,
                1 + this.shipsDestroyed / KILLS_PER_SPEED_UP);

        this.enemies.add(new ZigzagEnemyShip(positionX,
                SEPARATION_LINE_HEIGHT, spriteType, fallSpeed));

        int interval = Math.max(MINIMUM_SPAWN_INTERVAL, INITIAL_SPAWN_INTERVAL
                - this.shipsDestroyed * SPAWN_INTERVAL_STEP);
        this.spawnCooldown = Core.getCooldown(interval);
        this.spawnCooldown.reset();
    }

    private void moveEnemies() {
        Iterator<ZigzagEnemyShip> iterator = this.enemies.iterator();
        while (iterator.hasNext()) {
            ZigzagEnemyShip enemy = iterator.next();
            enemy.zigzagMove();
            enemy.update();
            if (enemy.getPositionY() > this.height)
                iterator.remove();
        }
    }

    private void shootEnemies() {
        for (ZigzagEnemyShip enemy : this.enemies) {
            if (Math.random() < ENEMY_FIRE_CHANCE) {
                this.enemyBullets.add(BulletPool.getBullet(
                        enemy.getPositionX() + enemy.getWidth() / 2,
                        enemy.getPositionY() + enemy.getHeight(),
                        getEnemyBulletSpeed()));
                // Same enemy shot sound as the Campaign formation.
                AudioManager.playSFX("audio/sfx/enemy_shoot.wav");
            }
        }
    }

    private void draw() {
        drawManager.initDrawing(this);

        drawManager.drawEntity(this.ship, this.ship.getPositionX(),
                this.ship.getPositionY());

        for (ZigzagEnemyShip enemy : this.enemies)
            drawManager.drawEntity(enemy, enemy.getPositionX(),
                    enemy.getPositionY());

        for (Bullet bullet : this.bullets)
            drawManager.drawEntity(bullet, bullet.getPositionX(),
                    bullet.getPositionY());

        for (Bullet bullet : this.enemyBullets)
            drawManager.drawEntity(bullet, bullet.getPositionX(),
                    bullet.getPositionY());

        drawManager.drawScore(this, this.score);
        drawManager.drawLives(this, this.lives, this.maxLives);
        drawManager.drawWeaponHeat(this, this.ship);
        try {
            drawManager.drawCredits(this, Core.getAssetHudSnapshot().getCredits());
        } catch (IllegalStateException e) {
            // Assets are not initialized (e.g. screen-only tests): skip credits.
        }
        drawManager.drawHorizontalLine(this, SEPARATION_LINE_HEIGHT - 1);

        if (this.visibleAchievement != null)
            drawManager.drawAchievementNotice(this, this.visibleAchievement);
        drawManager.drawParticles(this.particleSystem);

        if (!this.inputDelay.checkFinished()) {
            int countdown = (int) ((INPUT_DELAY
                    - (System.currentTimeMillis() - this.gameStartTime)) / 1000);
            playCountdownSound(countdown);
            drawManager.drawCountDown(this, "Infinite Mode", countdown);
            drawManager.drawHorizontalLine(this,
                    this.height / 2 - this.height / 12);
            drawManager.drawHorizontalLine(this,
                    this.height / 2 + this.height / 12);
        }
        if (!this.gameOver
                && this.inputDelay.checkFinished()
                && !this.pauseMenu.isOpen()) {
            drawManager.drawEndlessShopHint(this);
        }
        if (this.pauseMenu.isOpen())
            drawManager.drawPauseMenu(this, PauseMenu.OPTIONS,
                    this.pauseMenu.getSelection());
        drawManager.completeDrawing(this);
    }

    private void playCountdownSound(final int countdown) {
        if (countdown == this.lastCountdown)
            return;

        this.lastCountdown = countdown;
        if (countdown == 0)
            AudioManager.playSFX("audio/sfx/countdown_go.wav");
        else if (countdown <= 3)
            AudioManager.playSFX("audio/sfx/countdown_beep.wav");
    }

    private void cleanBullets() {
        Set<Bullet> recyclable = new HashSet<Bullet>();
        for (Bullet bullet : this.bullets) {
            bullet.update();
            if (bullet.getPositionY() < SEPARATION_LINE_HEIGHT
                    || bullet.getPositionY() > this.height)
                recyclable.add(bullet);
        }
        this.bullets.removeAll(recyclable);
        BulletPool.recycle(recyclable);

        Set<Bullet> recyclableEnemy = new HashSet<Bullet>();
        for (Bullet bullet : this.enemyBullets) {
            bullet.update();
            if (bullet.getPositionY() > this.height)
                recyclableEnemy.add(bullet);
        }
        this.enemyBullets.removeAll(recyclableEnemy);
        BulletPool.recycle(recyclableEnemy);
    }

    private void manageCollisions() {
        if (this.gameOver) return;
        Set<Bullet> recyclable = new HashSet<Bullet>();

        for (Bullet bullet : this.bullets) {
            Iterator<ZigzagEnemyShip> iterator = this.enemies.iterator();
            while (iterator.hasNext()) {
                ZigzagEnemyShip enemy = iterator.next();
                if (checkCollision(bullet, enemy)) {
                    this.score += enemy.getPointValue();
                    this.shipsDestroyed++;

                    recordEnemyDefeat(enemy);
                    AudioManager.playSFX("audio/sfx/enemy_explosion.wav");
                    this.particleSystem.spawnEnemyExplosion(
                            enemy.getPositionX() + enemy.getWidth() / 2,
                            enemy.getPositionY() + enemy.getHeight() / 2);
                    iterator.remove();
                    recyclable.add(bullet);
                    break;
                }
            }
        }
        this.bullets.removeAll(recyclable);
        BulletPool.recycle(recyclable);

        if (this.gameOver || this.ship.isDestroyed())
            return;

        Iterator<Bullet> bulletIterator = this.enemyBullets.iterator();
        while (bulletIterator.hasNext()) {
            Bullet bullet = bulletIterator.next();
            if (checkCollision(bullet, this.ship)) {
                bulletIterator.remove();
                BulletPool.recycle(Collections.singleton(bullet));
                this.ship.destroy();
                this.ship.triggerDamageFeedback();
                // Hit by an enemy bullet: same hit sound as Campaign mode.
                AudioManager.playSFX("audio/sfx/player_hit.wav");
                this.particleSystem.spawnPlayerExplosion(
                        this.ship.getPositionX() + this.ship.getWidth() / 2,
                        this.ship.getPositionY() + this.ship.getHeight() / 2);
                this.lives--;
                if (this.lives == 1) {
                    AudioManager.playBGM("audio/bgm/music_game_urgent.wav");
                }
                this.logger.info("Hit by enemy bullet, " + this.lives
                        + " lives remaining.");
                return;
            }
        }

        Iterator<ZigzagEnemyShip> iterator = this.enemies.iterator();
        while (iterator.hasNext()) {
            ZigzagEnemyShip rammed = iterator.next();
            if (checkCollision(rammed, this.ship)) {
                iterator.remove();
                // The crashing enemy explodes like an enemy that is shot down.
                AudioManager.playSFX("audio/sfx/enemy_explosion.wav");
                this.particleSystem.spawnEnemyExplosion(
                        rammed.getPositionX() + rammed.getWidth() / 2,
                        rammed.getPositionY() + rammed.getHeight() / 2);
                this.ship.destroy();
                this.ship.triggerDamageFeedback();
                // Crashed into an enemy: same hit sound as a bullet hit.
                AudioManager.playSFX("audio/sfx/player_hit.wav");
                this.particleSystem.spawnPlayerExplosion(
                        this.ship.getPositionX() + this.ship.getWidth() / 2,
                        this.ship.getPositionY() + this.ship.getHeight() / 2);
                this.lives--;
                if (this.lives == 1) {
                    AudioManager.playBGM("audio/bgm/music_game_urgent.wav");
                }
                this.logger.info("Hit on player ship, " + this.lives
                        + " lives remaining.");
                break;
            }
        }
    }

    private boolean checkCollision(final Entity a, final Entity b) {
        int centerAX = a.getPositionX() + a.getWidth() / 2;
        int centerAY = a.getPositionY() + a.getHeight() / 2;
        int centerBX = b.getPositionX() + b.getWidth() / 2;
        int centerBY = b.getPositionY() + b.getHeight() / 2;

        int maxDistanceX = a.getWidth() / 2 + b.getWidth() / 2;
        int maxDistanceY = a.getHeight() / 2 + b.getHeight() / 2;

        int distanceX = Math.abs(centerAX - centerBX);
        int distanceY = Math.abs(centerAY - centerBY);

        return distanceX < maxDistanceX && distanceY < maxDistanceY;
    }

    /** Whether the player has requested the Shop. */
    public final boolean isShopRequested() {
        return this.shopRequested;
    }

    /**
     * Applies purchases and resumes the existing Endless game.
     * Enemies, bullets, score and current lives are preserved.
     */
    public final void resumeAfterShop(
            final CampaignUpgrades upgrades,
            final long pausedMillis) {

        if (upgrades == null || pausedMillis < 0) {
            throw new IllegalArgumentException(
                    "Invalid Endless Shop resume arguments.");
        }

        // The time spent in the Shop does not count for the background.
        this.lastTickNanos = 0;

        // Preserve time remaining on active cooldowns.
        this.spawnCooldown.pauseFor(pausedMillis);
        this.ship.pauseTimers(pausedMillis);

        // Apply permanent-for-this-run combat upgrades.
        upgrades.initializeShip(this.ship);
        this.activeUpgrades = upgrades;

        // Increasing maximum HP does not automatically heal damage.
        this.maxLives =
                upgrades.getMaxLives(this.selectedShipType);

        // Allow gameplay to continue, not abandon the run.
        this.shopRequested = false;
        this.ignoreEscapeUntilRelease = true;

        // Restore gameplay music.
        if (this.lives <= 1) {
            AudioManager.playBGM(
                    "audio/bgm/music_game_urgent.wav");
        } else {
            AudioManager.playBGM(
                    "audio/bgm/music_game.wav");
        }
    }

    /** Current HP of the Endless player. */
    public final int getCurrentLives() {
        return this.lives;
    }

    /**
     * Restores one purchased life without resetting the run.
     */
    public final void restorePurchasedLife(
            final int upgradedMaxLives) {

        if (upgradedMaxLives < 1) {
            throw new IllegalArgumentException(
                    "Maximum lives must be positive.");
        }

        this.maxLives = Math.max(
                this.maxLives, upgradedMaxLives);

        if (this.lives > 0 && this.lives < this.maxLives) {
            this.lives++;
        }
    }

    public boolean isAbandoned() { return this.abandoned; }

    public final GameState getGameState() {
        return new GameState(1, this.score, this.lives, this.bulletsShot,
                this.shipsDestroyed);
    }

    private void recordEnemyDefeat(final Entity enemy) {
        if (this.runSession == null) return;
        String id = this.defeatIds.get(enemy);
        if (id == null) { id=UUID.randomUUID().toString(); this.defeatIds.put(enemy,id); }
        this.recordsEvents.publish(new EnemyDefeatedEvent(this.runSession.getRunId(),id));
    }

    public GameplayEventPublisher getGameplayEvents() { return this.recordsEvents; }

    public String getActiveRunId() { return this.runSession == null ? null : this.runSession.getRunId(); }
}
