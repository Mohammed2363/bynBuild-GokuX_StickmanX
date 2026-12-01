package com.gokux.stickmanfighter

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.InputAdapter
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.OrthographicCamera
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.utils.viewport.FitViewport
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * A self-contained 2D stick-figure arena prototype.
 * Combat is deliberately stylized and abstract: punch/kick hit zones, no realistic weapon simulation.
 */
class StickmanFighter : ApplicationAdapter() {
    private val worldWidth = 960f
    private val worldHeight = 540f
    private lateinit var camera: OrthographicCamera
    private lateinit var viewport: FitViewport
    private lateinit var shapes: ShapeRenderer
    private lateinit var batch: SpriteBatch
    private lateinit var font: BitmapFont
    private lateinit var prefs: com.badlogic.gdx.Preferences

    private val player = Fighter(x = 180f, y = 92f, isPlayer = true)
    private val enemies = mutableListOf<Fighter>()
    private val particles = mutableListOf<Particle>()

    private var score = 0
    private var coins = 0
    private var level = 1
    private var waveRemaining = 3
    private var spawnTimer = 0f
    private var gameState = State.MENU
    private var moveDirection = 0f
    private var attackCooldown = 0f
    private var jumpRequested = false
    private var attackRequested = false
    private var bestScore = 0

    private enum class State { MENU, PLAYING, PAUSED, WON, LOST }

    private data class Fighter(
        var x: Float,
        var y: Float,
        val isPlayer: Boolean,
        var vx: Float = 0f,
        var vy: Float = 0f,
        var health: Float = if (isPlayer) 100f else 45f,
        var maxHealth: Float = if (isPlayer) 100f else 45f,
        var facing: Float = 1f,
        var grounded: Boolean = true,
        var attackTimer: Float = 0f,
        var hurtTimer: Float = 0f,
        var alive: Boolean = true,
        var walkPhase: Float = 0f
    )

    private data class Particle(
        var x: Float, var y: Float, var vx: Float, var vy: Float,
        var life: Float, val color: Color
    )

    override fun create() {
        camera = OrthographicCamera()
        viewport = FitViewport(worldWidth, worldHeight, camera)
        shapes = ShapeRenderer()
        batch = SpriteBatch()
        font = BitmapFont()
        font.data.setScale(1.35f)
        prefs = Gdx.app.getPreferences("stickman-fighter-save")
        coins = prefs.getInteger("coins", 0)
        bestScore = prefs.getInteger("best", 0)
        level = prefs.getInteger("level", 1).coerceIn(1, 60)
        Gdx.input.inputProcessor = TouchInput()
        resetRound()
    }

    override fun resize(width: Int, height: Int) {
        viewport.update(width, height, true)
    }

    override fun render() {
        val delta = min(Gdx.graphics.deltaTime, 1f / 30f)
        if (gameState == State.PLAYING) update(delta)

        Gdx.gl.glClearColor(0.035f, 0.047f, 0.075f, 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT)
        viewport.apply()
        camera.update()
        shapes.projectionMatrix = camera.combined
        batch.projectionMatrix = camera.combined

        drawArena()
        drawFighter(player)
        enemies.forEach { drawFighter(it) }
        drawParticles()
        drawHud()
        if (gameState != State.PLAYING) drawOverlay()
    }

    private fun update(dt: Float) {
        attackCooldown = max(0f, attackCooldown - dt)
        player.hurtTimer = max(0f, player.hurtTimer - dt)
        player.attackTimer = max(0f, player.attackTimer - dt)

        // Keyboard controls are included for desktop testing; touch controls are the main mobile input.
        val keyboardMove = (if (Gdx.input.isKeyPressed(Input.Keys.RIGHT) || Gdx.input.isKeyPressed(Input.Keys.D)) 1f else 0f) -
            (if (Gdx.input.isKeyPressed(Input.Keys.LEFT) || Gdx.input.isKeyPressed(Input.Keys.A)) 1f else 0f)
        val direction = if (abs(moveDirection) > 0.01f) moveDirection else keyboardMove
        player.vx = direction * 270f
        if (direction != 0f) player.facing = Math.signum(direction)
        if (jumpRequested || Gdx.input.isKeyJustPressed(Input.Keys.SPACE)) {
            if (player.grounded) {
                player.vy = 610f
                player.grounded = false
            }
            jumpRequested = false
        }
        if (attackRequested || Gdx.input.isKeyJustPressed(Input.Keys.J)) {
            playerAttack()
            attackRequested = false
        }

        applyPhysics(player, dt)
        player.x = player.x.coerceIn(42f, 918f)
        player.walkPhase += abs(player.vx) * dt * 0.035f

        spawnTimer -= dt
        if (waveRemaining > 0 && spawnTimer <= 0f && enemies.size < 5) {
            spawnEnemy()
            waveRemaining--
            spawnTimer = 1.0f
        }

        val iterator = enemies.iterator()
        while (iterator.hasNext()) {
            val enemy = iterator.next()
            if (!enemy.alive) {
                iterator.remove()
                continue
            }
            enemy.hurtTimer = max(0f, enemy.hurtTimer - dt)
            enemy.attackTimer = max(0f, enemy.attackTimer - dt)
            val dx = player.x - enemy.x
            enemy.facing = if (dx >= 0f) 1f else -1f
            if (abs(dx) > 62f) {
                enemy.vx = enemy.facing * (115f + level * 1.5f)
            } else {
                enemy.vx = 0f
                if (enemy.attackTimer <= 0f && player.hurtTimer <= 0f) {
                    enemy.attackTimer = 1.25f
                    player.health = max(0f, player.health - (8f + level * 0.25f))
                    player.hurtTimer = 0.45f
                    spawnBurst(player.x, player.y + 45f, Color.SCARLET)
                    if (player.health <= 0f) finish(false)
                }
            }
            applyPhysics(enemy, dt)
            enemy.x = enemy.x.coerceIn(28f, 932f)
            enemy.walkPhase += abs(enemy.vx) * dt * 0.035f
        }

        updateParticles(dt)
        if (waveRemaining == 0 && enemies.isEmpty() && gameState == State.PLAYING) {
            finish(true)
        }
    }

    private fun applyPhysics(f: Fighter, dt: Float) {
        f.vy -= 1450f * dt
        f.x += f.vx * dt
        f.y += f.vy * dt
        if (f.y <= 92f) {
            f.y = 92f
            f.vy = 0f
            f.grounded = true
        }
    }

    private fun playerAttack() {
        if (attackCooldown > 0f || gameState != State.PLAYING) return
        attackCooldown = 0.42f
        player.attackTimer = 0.22f
        val reach = 104f
        val target = enemies.firstOrNull {
            it.alive && abs(it.y - player.y) < 85f &&
                (it.x - player.x) * player.facing in 0f..reach
        }
        if (target != null) {
            target.health -= 24f
            target.hurtTimer = 0.28f
            spawnBurst(target.x, target.y + 43f, Color.GOLD)
            if (target.health <= 0f) {
                target.alive = false
                score += 100
                coins += 5
                prefs.putInteger("coins", coins)
                prefs.flush()
            }
        }
    }

    private fun spawnEnemy() {
        val spawnX = if (Random.nextBoolean()) 875f else 85f
        enemies += Fighter(
            x = spawnX, y = 92f, isPlayer = false,
            health = 42f + level * 2f, maxHealth = 42f + level * 2f
        )
    }

    private fun finish(won: Boolean) {
        if (gameState != State.PLAYING) return
        gameState = if (won) State.WON else State.LOST
        if (won) {
            score += 250
            coins += 20
            level = min(60, level + 1)
            prefs.putInteger("level", level)
            prefs.putInteger("coins", coins)
        }
        bestScore = max(bestScore, score)
        prefs.putInteger("best", bestScore)
        prefs.flush()
    }

    private fun resetRound() {
        player.x = 180f
        player.y = 92f
        player.vx = 0f
        player.vy = 0f
        player.health = 100f
        player.alive = true
        player.hurtTimer = 0f
        player.grounded = true
        enemies.clear()
        particles.clear()
        score = 0
        waveRemaining = 2 + min(3, level / 5)
        spawnTimer = 0.35f
    }

    private fun startGame() {
        resetRound()
        gameState = State.PLAYING
    }

    private fun drawArena() {
        shapes.begin(ShapeRenderer.ShapeType.Filled)
        // Subtle night gradient made from layered bands.
        for (i in 0..8) {
            val c = Color(0.075f + i * 0.006f, 0.105f + i * 0.008f, 0.16f + i * 0.009f, 1f)
            shapes.color = c
            shapes.rect(0f, 92f + i * 48f, worldWidth, 48f)
        }
        shapes.color = Color(0.09f, 0.11f, 0.16f, 1f)
        shapes.rect(0f, 0f, worldWidth, 92f)
        shapes.color = Color(0.95f, 0.19f, 0.29f, 1f)
        shapes.rect(0f, 90f, worldWidth, 4f)
        // Background skyline silhouettes.
        for (i in 0..9) {
            val x = i * 108f
            shapes.color = Color(0.10f, 0.15f, 0.22f, 1f)
            shapes.rect(x, 180f, 70f, 80f + (i % 4) * 23f)
            shapes.color = Color(0.28f, 0.34f, 0.43f, 1f)
            for (j in 0..2) shapes.rect(x + 12f + j * 17f, 200f, 5f, 9f)
        }
        shapes.end()
        drawTouchButtons()
    }

    private fun drawFighter(f: Fighter) {
        val cx = f.x
        val base = f.y
        val phase = if (f.grounded) MathUtils.sin(f.walkPhase) * 13f else 5f
        val armSwing = if (f.grounded) MathUtils.sin(f.walkPhase + 1.5f) * 9f else -4f
        val main = when {
            f.hurtTimer > 0f -> Color(1f, 0.35f, 0.38f, 1f)
            f.isPlayer -> Color(0.92f, 0.95f, 1f, 1f)
            else -> Color(1f, 0.72f, 0.35f, 1f)
        }
        shapes.begin(ShapeRenderer.ShapeType.Filled)
        shapes.color = main
        shapes.circle(cx, base + 76f, 13f, 24)
        shapes.end()

        shapes.begin(ShapeRenderer.ShapeType.Line)
        shapes.color = main
        shapes.line(cx, base + 62f, cx, base + 29f, 4f)
        if (f.isPlayer && f.attackTimer > 0f) {
            shapes.line(cx, base + 54f, cx + f.facing * 43f, base + 48f, 4f)
            shapes.line(cx, base + 48f, cx + f.facing * 70f, base + 53f, 3f)
        } else {
            shapes.line(cx, base + 54f, cx - 18f, base + 39f + armSwing, 4f)
            shapes.line(cx, base + 54f, cx + 18f, base + 39f - armSwing, 4f)
        }
        shapes.line(cx, base + 29f, cx - 15f + phase, base + 3f, 4f)
        shapes.line(cx, base + 29f, cx + 15f - phase, base + 3f, 4f)
        shapes.end()

        // Health bars above enemies.
        if (!f.isPlayer) {
            shapes.begin(ShapeRenderer.ShapeType.Filled)
            shapes.color = Color(0.18f, 0.12f, 0.16f, 1f)
            shapes.rect(cx - 25f, base + 105f, 50f, 5f)
            shapes.color = Color(0.95f, 0.22f, 0.31f, 1f)
            shapes.rect(cx - 25f, base + 105f, 50f * (f.health / f.maxHealth).coerceIn(0f, 1f), 5f)
            shapes.end()
        }
    }

    private fun drawTouchButtons() {
        shapes.begin(ShapeRenderer.ShapeType.Filled)
        shapes.color = Color(0.12f, 0.16f, 0.23f, 0.88f)
        shapes.circle(88f, 55f, 34f)
        shapes.circle(172f, 55f, 34f)
        shapes.color = Color(0.70f, 0.12f, 0.20f, 0.92f)
        shapes.circle(852f, 55f, 42f)
        shapes.circle(748f, 55f, 34f)
        shapes.end()
        shapes.begin(ShapeRenderer.ShapeType.Line)
        shapes.color = Color(0.75f, 0.82f, 0.95f, 0.9f)
        shapes.circle(88f, 55f, 34f)
        shapes.circle(172f, 55f, 34f)
        shapes.circle(748f, 55f, 34f)
        shapes.circle(852f, 55f, 42f)
        shapes.end()
        batch.begin()
        font.color = Color.WHITE
        font.draw(batch, "◀", 76f, 62f)
        font.draw(batch, "▶", 160f, 62f)
        font.draw(batch, "JUMP", 721f, 61f)
        font.draw(batch, "HIT", 835f, 62f)
        batch.end()
    }

    private fun drawParticles() {
        if (particles.isEmpty()) return
        shapes.begin(ShapeRenderer.ShapeType.Filled)
        particles.forEach {
            shapes.color = it.color
            shapes.circle(it.x, it.y, 3.5f)
        }
        shapes.end()
    }

    private fun spawnBurst(x: Float, y: Float, color: Color) {
        repeat(12) {
            val angle = Random.nextFloat() * MathUtils.PI2
            val speed = 45f + Random.nextFloat() * 150f
            particles += Particle(x, y, MathUtils.cos(angle) * speed, MathUtils.sin(angle) * speed,
                0.35f + Random.nextFloat() * 0.25f, Color(color))
        }
    }

    private fun updateParticles(dt: Float) {
        val it = particles.iterator()
        while (it.hasNext()) {
            val p = it.next()
            p.x += p.vx * dt
            p.y += p.vy * dt
            p.vy -= 240f * dt
            p.life -= dt
            if (p.life <= 0f) it.remove()
        }
    }

    private fun drawHud() {
        batch.begin()
        font.color = Color.WHITE
        font.draw(batch, "LEVEL $level", 28f, 510f)
        font.draw(batch, "SCORE $score", 28f, 480f)
        font.draw(batch, "COINS $coins", 780f, 510f)
        font.draw(batch, "BEST $bestScore", 780f, 480f)
        // Player health bar.
        shapes.projectionMatrix = camera.combined
        batch.end()

        shapes.begin(ShapeRenderer.ShapeType.Filled)
        shapes.color = Color(0.18f, 0.12f, 0.17f, 1f)
        shapes.rect(365f, 495f, 230f, 15f)
        shapes.color = if (player.health > 35f) Color(0.24f, 0.85f, 0.55f, 1f) else Color.SCARLET
        shapes.rect(365f, 495f, 230f * (player.health / player.maxHealth).coerceIn(0f, 1f), 15f)
        shapes.end()
    }

    private fun drawOverlay() {
        shapes.begin(ShapeRenderer.ShapeType.Filled)
        shapes.color = Color(0.015f, 0.025f, 0.045f, 0.82f)
        shapes.rect(0f, 0f, worldWidth, worldHeight)
        shapes.color = Color(0.11f, 0.15f, 0.23f, 1f)
        shapes.rect(230f, 150f, 500f, 245f)
        shapes.color = Color(0.92f, 0.18f, 0.29f, 1f)
        shapes.rect(230f, 390f, 500f, 5f)
        shapes.end()

        batch.begin()
        font.data.setScale(2.5f)
        font.color = Color.WHITE
        val title = when (gameState) {
            State.MENU -> "STICKMAN FIGHTER"
            State.PAUSED -> "PAUSED"
            State.WON -> "LEVEL CLEARED!"
            State.LOST -> "GAME OVER"
            else -> ""
        }
        font.draw(batch, title, 330f, 340f)
        font.data.setScale(1.45f)
        font.color = Color(0.82f, 0.87f, 0.95f, 1f)
        val message = when (gameState) {
            State.MENU -> "Tap START to enter the arena"
            State.PAUSED -> "Tap RESUME to continue"
            State.WON -> "Great fight! Next level unlocked"
            State.LOST -> "Try again and improve your score"
            else -> ""
        }
        font.draw(batch, message, 330f, 285f)
        font.color = Color.GOLD
        val buttonText = if (gameState == State.PAUSED) "RESUME" else "START / RETRY"
        font.draw(batch, buttonText, 390f, 215f)
        font.color = Color.WHITE
        font.data.setScale(1.1f)
        font.draw(batch, "Touch the red HIT button to punch", 340f, 175f)
        font.data.setScale(1.35f)
        batch.end()
    }

    private inner class TouchInput : InputAdapter() {
        private val pointers = mutableMapOf<Int, Float>()

        override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
            val point = viewport.unproject(Vector2(screenX.toFloat(), screenY.toFloat()))
            pointers[pointer] = point.x
            if (gameState != State.PLAYING) {
                if (point.x in 230f..730f && point.y in 150f..395f) {
                    if (gameState == State.PAUSED) gameState = State.PLAYING else startGame()
                } else if (gameState == State.MENU || gameState == State.WON || gameState == State.LOST) {
                    startGame()
                }
                return true
            }
            if (point.y < 110f) {
                when {
                    point.x < 130f -> moveDirection = -1f
                    point.x < 220f -> moveDirection = 1f
                    point.x > 800f -> attackRequested = true
                    point.x > 680f -> jumpRequested = true
                }
            } else if (point.x > 900f && point.y > 440f) {
                gameState = State.PAUSED
            }
            return true
        }

        override fun touchUp(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
            pointers.remove(pointer)
            if (pointers.isEmpty()) moveDirection = 0f
            else {
                val xs = pointers.values
                moveDirection = when {
                    xs.any { it < 130f } -> -1f
                    xs.any { it in 130f..220f } -> 1f
                    else -> 0f
                }
            }
            return true
        }

        override fun touchDragged(screenX: Int, screenY: Int, pointer: Int): Boolean {
            val point = viewport.unproject(Vector2(screenX.toFloat(), screenY.toFloat()))
            pointers[pointer] = point.x
            return true
        }
    }

    override fun dispose() {
        shapes.dispose()
        batch.dispose()
        font.dispose()
    }
}
