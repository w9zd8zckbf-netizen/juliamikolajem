package com.example.santasleighrace

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** Julia mikołajem — an original, offline, zero-adverts Christmas sleigh racer. */
class MainActivity : Activity() {
    private lateinit var game: GameView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        game = GameView(this)
        setContentView(game)
    }

    override fun onPause() {
        if (::game.isInitialized) game.pauseForBackground()
        super.onPause()
    }

    private enum class Screen { MENU, PLAYING, PAUSED, OVER }
    private enum class Kind { TREE, SNOWMAN, ICE, GIFT, GOLD, SHIELD }
    private data class Thing(val lane: Int, var y: Float, val kind: Kind, val phase: Float)
    private data class Flake(var x: Float, var y: Float, val radius: Float, val speed: Float)
    private data class Spark(var x: Float, var y: Float, var vx: Float, var vy: Float,
                             var life: Float, val color: Int, val radius: Float)
    private data class Popup(val title: String, var y: Float, var life: Float, val color: Int)

    private inner class GameView(context: Context) : View(context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val regular = Typeface.create("sans-serif", Typeface.NORMAL)
        private val strong = Typeface.create("sans-serif-black", Typeface.BOLD)
        private val lanes = floatArrayOf(111f, 200f, 289f)
        private val rng = Random(4417)
        private val things = mutableListOf<Thing>()
        private val sparks = mutableListOf<Spark>()
        private val popups = mutableListOf<Popup>()
        private val flakes = MutableList(85) {
            Flake(rng.nextFloat() * 400f, rng.nextFloat() * 800f,
                0.8f + rng.nextFloat() * 2.4f, 35f + rng.nextFloat() * 95f)
        }
        private val stars = List(48) {
            Triple(rng.nextFloat() * 400f, 10f + rng.nextFloat() * 260f,
                rng.nextFloat() * 6.28f)
        }
        private val poster: Bitmap = BitmapFactory.decodeResource(resources, R.drawable.julia_poster)
        private val preferences = getSharedPreferences("julia_sleigh_deluxe", MODE_PRIVATE)
        private var soundOn = preferences.getBoolean("sound", true)
        private var record = preferences.getInt("record", 0)
        private var screen = Screen.MENU
        private var lane = 1
        private var playerX = 200f
        private val playerY = 640f
        private var time = 0f
        private var elapsed = 0f
        private var distance = 0f
        private var speed = 240f
        private var nextRow = 1.15f
        private var score = 0
        private var bonuses = 0
        private var collected = 0
        private var lives = 3
        private var combo = 0
        private var comboTimer = 0f
        private var shield = 0f
        private var turbo = 0f
        private var invulnerable = 0f
        private var flash = 0f
        private var lastTime = 0L
        private val soundPool = SoundPool.Builder().setMaxStreams(5).build()
        private val sGift = soundPool.load(context, R.raw.gift, 1)
        private val sCrash = soundPool.load(context, R.raw.crash, 1)
        private val sPower = soundPool.load(context, R.raw.power, 1)
        private val sTap = soundPool.load(context, R.raw.tap, 1)
        private val music: MediaPlayer? = try {
            MediaPlayer.create(context, R.raw.winter_theme)?.apply {
                isLooping = true
                setVolume(0.28f, 0.28f)
            }
        } catch (_: Exception) { null }

        private fun rgb(r: Int, g: Int, b: Int) = Color.rgb(r, g, b)
        private val midnight = rgb(8, 24, 65)
        private val navy = rgb(13, 35, 83)
        private val gold = rgb(255, 215, 112)
        private val iceBlue = rgb(203, 238, 255)
        private val red = rgb(218, 48, 65)
        private val white = Color.WHITE

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val nano = System.nanoTime()
            val dt = if (lastTime == 0L) 0f else
                ((nano - lastTime) / 1_000_000_000f).coerceIn(0f, 0.05f)
            lastTime = nano
            update(dt)

            canvas.drawColor(midnight)
            val s = min(width / 400f, height / 800f)
            canvas.save()
            canvas.translate((width - 400f * s) / 2f, (height - 800f * s) / 2f)
            canvas.scale(s, s)
            drawWorld(canvas)
            for (thing in things) drawThing(canvas, thing)
            if (!(invulnerable > 0f && sin(time * 23f) > 0.48f)) drawPlayer(canvas)
            drawSparks(canvas)
            drawSnow(canvas)
            drawHud(canvas)
            when (screen) {
                Screen.MENU -> drawMenu(canvas)
                Screen.PAUSED -> drawPause(canvas)
                Screen.OVER -> drawGameOver(canvas)
                Screen.PLAYING -> Unit
            }
            canvas.restore()
            postInvalidateOnAnimation()
        }

        private fun update(dt: Float) {
            time += dt
            for (f in flakes) {
                f.y += dt * f.speed
                f.x += dt * (5f + f.radius * 5f)
                if (f.y > 810f) { f.y = -10f; f.x = rng.nextFloat() * 400f }
                if (f.x > 408f) f.x = -6f
            }
            val ps = sparks.iterator()
            while (ps.hasNext()) {
                val a = ps.next()
                a.x += a.vx * dt
                a.y += a.vy * dt
                a.vy += 90f * dt
                a.life -= dt
                if (a.life <= 0f) ps.remove()
            }
            val pops = popups.iterator()
            while (pops.hasNext()) {
                val a = pops.next()
                a.y -= 32f * dt
                a.life -= dt
                if (a.life <= 0f) pops.remove()
            }
            if (screen != Screen.PLAYING) return
            elapsed += dt
            val level = 1 + (elapsed / 20f).toInt()
            speed = min(535f, 245f + 14f * level + elapsed * 3.5f)
            distance += speed * dt / 27f
            score = (distance * 6f).toInt() + bonuses
            playerX += (lanes[lane] - playerX) * min(1f, 13f * dt)
            if (comboTimer > 0f) comboTimer -= dt else combo = 0
            shield = max(0f, shield - dt)
            turbo = max(0f, turbo - dt)
            invulnerable = max(0f, invulnerable - dt)
            flash = max(0f, flash - dt)
            nextRow -= dt
            if (nextRow <= 0f) {
                addRow(level)
                nextRow = max(0.62f, 1.13f - level * 0.043f) *
                    (0.90f + rng.nextFloat() * 0.25f)
            }
            val it = things.iterator()
            while (it.hasNext()) {
                val thing = it.next()
                thing.y += speed * dt * if (turbo > 0f) 1.20f else 1f
                if (thing.y > 860f) { it.remove(); continue }
                if (abs(thing.y - playerY + 10f) < 49f && abs(lanes[thing.lane] - playerX) < 46f) {
                    when (thing.kind) {
                        Kind.GIFT -> collectGift(thing, false)
                        Kind.GOLD -> collectGift(thing, true)
                        Kind.SHIELD -> {
                            shield = 8f
                            bursts(thing.lane, thing.y, iceBlue, 22)
                            popups.add(Popup("TARCZA OCHRONNA!", 559f, 1.5f, iceBlue))
                            play(sPower)
                        }
                        else -> hit(thing)
                    }
                    it.remove()
                    if (screen != Screen.PLAYING) break
                }
            }
        }

        private fun addRow(level: Int) {
            val hazardLane = rng.nextInt(3)
            val hazardKind = when (rng.nextInt(3)) {
                0 -> Kind.TREE
                1 -> Kind.SNOWMAN
                else -> Kind.ICE
            }
            things.add(Thing(hazardLane, -78f, hazardKind, time))
            val free = (0..2).filter { it != hazardLane }.shuffled(rng)
            val doubleHazard = level >= 3 && rng.nextFloat() < 0.19f
            if (doubleHazard) {
                things.add(Thing(free[0], -78f, Kind.TREE, time))
            }
            val giftLane = if (doubleHazard) free[1] else free[rng.nextInt(free.size)]
            if (rng.nextFloat() < 0.79f) {
                val roll = rng.nextFloat()
                val kind = when {
                    roll < 0.055f -> Kind.SHIELD
                    roll < 0.16f -> Kind.GOLD
                    else -> Kind.GIFT
                }
                things.add(Thing(giftLane, -78f, kind, time))
            }
        }

        private fun collectGift(thing: Thing, golden: Boolean) {
            collected++
            combo = if (comboTimer > 0f) (combo + 1).coerceAtMost(4) else 1
            comboTimer = 4.5f
            val value = (if (golden) 300 else 100) * combo * if (turbo > 0f) 2 else 1
            bonuses += value
            score += value
            val color = if (golden) gold else rgb(255, 120, 170)
            bursts(thing.lane, thing.y, color, if (golden) 23 else 14)
            popups.add(Popup("+$value  x$combo", 572f, 1.15f, gold))
            play(sGift)
            // Every seventh gift grants a short, magical invulnerable turbo run.
            if (collected % 7 == 0) {
                turbo = 5.5f
                bursts(1, playerY, gold, 32)
                popups.add(Popup("MAGICZNE TURBO!", 521f, 1.6f, gold))
                play(sPower)
            }
        }

        private fun hit(thing: Thing) {
            if (shield > 0f || turbo > 0f || invulnerable > 0f) {
                bursts(thing.lane, thing.y, iceBlue, 18)
                if (shield > 0f && turbo <= 0f) shield = 0f
                play(sPower)
                return
            }
            lives--
            combo = 0
            comboTimer = 0f
            invulnerable = 1.9f
            flash = 0.30f
            bursts(thing.lane, thing.y, red, 26)
            play(sCrash)
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            popups.add(Popup(if (lives > 0) "OJOJ! UWAŻAJ!" else "KONIEC WYŚCIGU", 545f, 1.4f, white))
            if (lives <= 0) {
                screen = Screen.OVER
                if (score > record) {
                    record = score
                    preferences.edit().putInt("record", record).apply()
                }
                pauseMusic()
            }
        }

        private fun bursts(laneNo: Int, y: Float, color: Int, amount: Int) {
            val x = lanes[laneNo.coerceIn(0, 2)]
            repeat(amount) {
                val angle = rng.nextFloat() * (PI * 2).toFloat()
                val force = 50f + rng.nextFloat() * 175f
                sparks.add(Spark(x, y, cos(angle) * force, sin(angle) * force,
                    .40f + rng.nextFloat() * .55f, color, 2.4f + rng.nextFloat() * 3f))
            }
            if (sparks.size > 200) sparks.subList(0, sparks.size - 200).clear()
        }

        private fun fill(color: Int) {
            p.reset()
            p.isAntiAlias = true
            p.isFilterBitmap = true
            p.color = color
            p.style = Paint.Style.FILL
        }
        private fun rect(c: Canvas, l: Float, t: Float, r: Float, b: Float, color: Int) {
            fill(color); c.drawRect(l,t,r,b,p)
        }
        private fun round(c: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) {
            fill(color); c.drawRoundRect(RectF(l,t,r,b), radius,radius,p)
        }
        private fun circle(c: Canvas, x: Float, y: Float, radius: Float, color: Int) {
            fill(color); c.drawCircle(x,y,radius,p)
        }
        private fun oval(c: Canvas, l: Float,t: Float,r: Float,b: Float,color: Int) {
            fill(color);c.drawOval(RectF(l,t,r,b),p)
        }
        private fun line(c: Canvas, x: Float,y: Float, xx: Float,yy: Float, color: Int, sw: Float) {
            fill(color);p.strokeWidth=sw;p.strokeCap=Paint.Cap.ROUND;c.drawLine(x,y,xx,yy,p)
        }
        private fun triangle(c: Canvas, x: Float,y: Float,x2: Float,y2: Float,x3: Float,y3: Float,color: Int) {
            fill(color);val path=Path();path.moveTo(x,y);path.lineTo(x2,y2)
            path.lineTo(x3,y3);path.close();c.drawPath(path,p)
        }
        private fun label(c: Canvas, value: String, x: Float, y: Float,
                          size: Float, color: Int, bold: Boolean = false,
                          align: Paint.Align = Paint.Align.LEFT) {
            fill(color);p.textSize=size;p.typeface=if(bold) strong else regular;p.textAlign=align
            c.drawText(value,x,y,p)
        }
        private fun stroke(c: Canvas, x: Float, y: Float, radius: Float, color: Int, sw: Float) {
            fill(color);p.style=Paint.Style.STROKE;p.strokeWidth=sw;c.drawCircle(x,y,radius,p)
        }
        private fun drawStar(c: Canvas,x:Float,y:Float,r:Float,color:Int) {
            val path=Path()
            for (i in 0..9) {
                val a = i * Math.PI / 5.0 - Math.PI / 2.0
                val rr=if(i%2==0)r else r*.46f
                val sx=x+(cos(a)*rr).toFloat();val sy=y+(sin(a)*rr).toFloat()
                if(i==0) path.moveTo(sx,sy) else path.lineTo(sx,sy)
            }
            path.close();fill(color);c.drawPath(path,p)
        }

        private fun drawWorld(c: Canvas) {
            fill(navy)
            p.shader = LinearGradient(0f,0f,0f,800f,
                intArrayOf(midnight,rgb(27,75,134),rgb(57,137,173)),null,Shader.TileMode.CLAMP)
            c.drawRect(0f,0f,400f,800f,p);p.shader=null
            for ((x,y,phase) in stars) {
                circle(c,x,y,0.8f+0.9f*(1+sin(time*2.2f+phase))/2f,
                    Color.argb(110+(70*(1+sin(time*2.2f+phase))/2f).toInt(),235,247,255))
            }
            oval(c,305f,89f,374f,158f,rgb(192,225,249))
            circle(c,337f,120f,29f,rgb(255,247,214))
            fill(Color.argb(26,104,255,207));p.strokeWidth=37f;p.style=Paint.Style.STROKE
            val aurora=Path();aurora.moveTo(-30f,164f);aurora.cubicTo(95f,90f,210f,207f,421f,99f)
            c.drawPath(aurora,p)
            triangle(c,-45f,283f,82f,161f,214f,283f,rgb(43,95,142))
            triangle(c,155f,284f,303f,161f,467f,284f,rgb(47,103,149))
            triangle(c,-7f,247f,82f,161f,156f,247f,rgb(220,241,247))
            triangle(c,218f,244f,303f,161f,398f,244f,rgb(220,241,247))
            // Snow banks and frosty scrolling racetrack.
            rect(c,0f,250f,400f,800f,rgb(232,249,255))
            rect(c,58f,0f,342f,800f,rgb(187,218,237))
            rect(c,67f,0f,333f,800f,rgb(226,242,252))
            rect(c,76f,0f,324f,800f,rgb(240,250,255))
            line(c,69f,0f,69f,800f,rgb(164,210,239),5f)
            line(c,331f,0f,331f,800f,rgb(164,210,239),5f)
            // Scrolling gold-blue dashed separators add a sense of motion.
            val stripeOffset=(distance*11f)%100f
            for (separator in floatArrayOf(155.5f,244.5f)) {
                var y=-90f+stripeOffset
                while(y<820f) {
                    round(c,separator-2.2f,y,separator+2.2f,y+44f,2.4f,rgb(169,207,225))
                    y+=100f
                }
            }
            for(i in 0..9) {
                val y = ((i*104f + distance*6f)%1000f)-120f
                val left= if (i%2==0) 27f else 17f
                drawTree(c,left,y,if(i%2==0)1f else .78f,i%3==0)
                drawTree(c,400f-left,y+44f,if(i%2==0).84f else 1.06f,i%4==0)
            }
            if(flash>0f) rect(c,0f,0f,400f,800f,Color.argb((flash*100).toInt(),255,65,86))
        }

        private fun drawTree(c:Canvas,x:Float,y:Float,s:Float,lights:Boolean) {
            c.save();c.translate(x,y);c.scale(s,s)
            oval(c,-24f,23f,24f,31f,rgb(183,219,230))
            rect(c,-5f,3f,5f,31f,rgb(122,76,45))
            triangle(c,0f,-52f,-28f,14f,28f,14f,rgb(20,103,85))
            triangle(c,0f,-67f,-23f,-6f,23f,-6f,rgb(31,143,108))
            triangle(c,0f,-78f,-18f,-32f,18f,-32f,rgb(39,161,122))
            line(c,-13f,-31f,13f,-31f,rgb(232,250,251),4f)
            line(c,-17f,-5f,18f,-5f,rgb(232,250,251),4f)
            if(lights) {
                circle(c,-9f,-22f,3f,gold);circle(c,10f,6f,3f,rgb(255,103,137))
                drawStar(c,0f,-76f,7f,gold)
            }
            c.restore()
        }
        private fun drawSnow(c:Canvas) {
            for(f in flakes) circle(c,f.x,f.y,f.radius,Color.argb(185,255,255,255))
        }

        private fun drawThing(c:Canvas,t:Thing) {
            val x=lanes[t.lane];val y=t.y
            c.save();c.translate(x,y)
            oval(c,-30f,26f,30f,40f,Color.argb(43,41,95,126))
            when(t.kind) {
                Kind.GIFT,Kind.GOLD -> {
                    val isGold=t.kind==Kind.GOLD
                    val b=3f*sin(time*6f+t.phase)
                    c.translate(0f,b)
                    round(c,-25f,-23f,25f,26f,6f,if(isGold)rgb(255,190,43)else rgb(231,66,100))
                    round(c,-25f,-25f,25f,-12f,4f,if(isGold)rgb(255,228,104)else rgb(255,119,135))
                    rect(c,-5f,-25f,5f,26f,if(isGold)white else gold)
                    rect(c,-25f,-5f,25f,4f,if(isGold)white else gold)
                    fill(if(isGold)white else gold);p.style=Paint.Style.STROKE;p.strokeWidth=4f
                    c.drawOval(RectF(-19f,-36f,0f,-22f),p);c.drawOval(RectF(0f,-36f,19f,-22f),p)
                    if(isGold) { drawStar(c,0f,1f,9f,rgb(250,142,18));drawStar(c,27f,-25f,6f,gold) }
                }
                Kind.TREE -> {
                    rect(c,-6f,7f,6f,41f,rgb(117,66,48))
                    triangle(c,0f,-56f,-35f,25f,35f,25f,rgb(16,111,85))
                    triangle(c,0f,-69f,-27f,-2f,27f,-2f,rgb(29,150,106))
                    triangle(c,0f,-80f,-19f,-25f,19f,-25f,rgb(48,170,114))
                    line(c,-20f,-2f,21f,-2f,white,5f)
                    line(c,-13f,-28f,13f,-28f,white,4f)
                    drawStar(c,0f,-80f,8f,gold)
                    circle(c,-13f,12f,4f,red);circle(c,9f,-19f,3.8f,gold)
                }
                Kind.SNOWMAN -> {
                    circle(c,0f,13f,29f,rgb(247,254,255))
                    circle(c,0f,-26f,22f,white)
                    circle(c,-8f,-33f,3f,navy);circle(c,8f,-33f,3f,navy)
                    triangle(c,0f,-25f,18f,-21f,0f,-19f,rgb(250,131,45))
                    circle(c,0f,1f,2.8f,navy);circle(c,0f,15f,2.8f,navy)
                    rect(c,-25f,-52f,25f,-44f,navy)
                    round(c,-17f,-72f,17f,-48f,3f,navy)
                    line(c,-20f,-16f,20f,-16f,red,8f)
                    line(c,-24f,2f,-41f,-13f,rgb(119,85,58),4f)
                }
                Kind.ICE -> {
                    val path=Path();path.moveTo(0f,-63f);path.lineTo(31f,-13f)
                    path.lineTo(20f,31f);path.lineTo(-22f,31f);path.lineTo(-32f,-13f);path.close()
                    fill(rgb(102,207,242));c.drawPath(path,p)
                    triangle(c,0f,-63f,12f,18f,0f,8f,white)
                    triangle(c,0f,-63f,-24f,-12f,-8f,6f,rgb(193,246,255))
                    line(c,7f,-25f,18f,4f,white,3f)
                }
                Kind.SHIELD -> {
                    val r=29f+2.5f*sin(time*6f)
                    circle(c,0f,-9f,r+7f,Color.argb(75,73,219,244))
                    stroke(c,0f,-9f,r,iceBlue,4f)
                    val shieldPath=Path();shieldPath.moveTo(0f,-32f)
                    shieldPath.lineTo(19f,-23f);shieldPath.lineTo(16f,-4f)
                    shieldPath.quadTo(7f,13f,0f,17f)
                    shieldPath.quadTo(-18f,4f,-19f,-23f);shieldPath.close()
                    fill(rgb(98,199,254));c.drawPath(shieldPath,p)
                    drawStar(c,0f,-12f,11f,white)
                }
            }
            c.restore()
        }

        private fun drawPlayer(c:Canvas) {
            c.save();c.translate(playerX,playerY+2.5f*sin(time*9f))
            c.rotate(2.4f*sin(time*8f))
            if(turbo>0f) {
                for(i in 0..4) {
                    val y=42f+i*16f
                    oval(c,-28f-i*2f,y,28f+i*2f,y+13f,Color.argb(120-i*20,255,214,78))
                }
            }
            oval(c,-48f,32f,49f,51f,Color.argb(70,23,70,115))
            // Tiny Rudolph, reins and bells.
            line(c,-19f,-20f,-10f,-79f,gold,2.3f)
            line(c,19f,-20f,10f,-79f,gold,2.3f)
            drawReindeer(c)
            // Gold runners, ruby-red sleigh with elegant curled front.
            line(c,-39f,48f,36f,48f,gold,6f)
            line(c,-42f,40f,-40f,48f,gold,4f)
            line(c,40f,40f,36f,48f,gold,4f)
            round(c,-45f,-8f,45f,38f,16f,rgb(146,25,48))
            round(c,-40f,-19f,40f,31f,15f,red)
            round(c,-37f,20f,37f,30f,5f,gold)
            circle(c,-32f,3f,3.6f,gold);circle(c,31f,3f,3.6f,gold)
            // Julia's red coat, hair and face.
            oval(c,-23f,-56f,23f,9f,red)
            oval(c,-23f,-90f,23f,-39f,rgb(105,59,39))
            circle(c,0f,-65f,19f,rgb(255,218,190))
            oval(c,-22f,-78f,-15f,-48f,rgb(102,56,40))
            oval(c,15f,-78f,22f,-48f,rgb(102,56,40))
            // Big BLACK eyeglasses make Julia instantly recognisable.
            round(c,-18f,-72f,-1f,-59f,5f,rgb(25,27,42))
            round(c,1f,-72f,18f,-59f,5f,rgb(25,27,42))
            round(c,-15f,-69f,-4f,-62f,3f,rgb(241,250,255))
            round(c,4f,-69f,15f,-62f,3f,rgb(241,250,255))
            circle(c,-9f,-65f,2.6f,rgb(61,51,60));circle(c,9f,-65f,2.6f,rgb(61,51,60))
            line(c,-3f,-67f,3f,-67f,rgb(25,27,42),2.6f)
            circle(c,-15f,-56f,3f,rgb(255,152,145));circle(c,15f,-56f,3f,rgb(255,152,145))
            fill(rgb(178,58,66));p.style=Paint.Style.STROKE;p.strokeWidth=2f
            c.drawArc(RectF(-7f,-61f,7f,-50f),15f,150f,false,p)
            // Santa hat and white trim.
            triangle(c,-23f,-83f,-1f,-119f,24f,-83f,red)
            oval(c,-25f,-90f,25f,-80f,white)
            circle(c,0f,-115f,7f,white)
            // Gloves resting on the sleigh's edge.
            circle(c,-22f,-9f,9f,red);circle(c,22f,-9f,9f,red)
            circle(c,-22f,-7f,5f,rgb(255,130,141));circle(c,22f,-7f,5f,rgb(255,130,141))
            // Sparkly safe bubble and turbo crown.
            if(shield>0f) {
                circle(c,0f,-35f,71f,Color.argb(32,109,245,255))
                stroke(c,0f,-35f,70f,Color.argb(200,150,242,255),4f)
                drawStar(c,-50f,-81f,7f,white)
                drawStar(c,57f,-7f,6f,white)
            }
            if(turbo>0f) {drawStar(c,-33f,-98f,10f,gold);drawStar(c,33f,-106f,10f,gold)}
            c.restore()
        }

        private fun drawReindeer(c:Canvas) {
            c.save();c.translate(0f,-96f)
            line(c,-7f,-3f,-17f,-34f,rgb(122,74,43),4f)
            line(c,-17f,-34f,-24f,-42f,rgb(122,74,43),3f)
            line(c,-17f,-26f,-9f,-37f,rgb(122,74,43),3f)
            line(c,7f,-3f,17f,-34f,rgb(122,74,43),4f)
            line(c,17f,-34f,24f,-42f,rgb(122,74,43),3f)
            line(c,17f,-26f,9f,-37f,rgb(122,74,43),3f)
            oval(c,-13f,-18f,13f,17f,rgb(174,100,58))
            oval(c,-23f,-15f,-8f,0f,rgb(165,90,54))
            oval(c,8f,-15f,23f,0f,rgb(165,90,54))
            circle(c,-6f,-5f,2.4f,navy);circle(c,6f,-5f,2.4f,navy)
            oval(c,-9f,2f,9f,16f,rgb(241,199,153))
            circle(c,0f,6f,6f,rgb(255,61,83))
            c.restore()
        }
        private fun drawSparks(c:Canvas) {
            for(a in sparks) circle(c,a.x,a.y,a.radius,
                Color.argb((min(1f,a.life)*250).toInt(),Color.red(a.color),Color.green(a.color),Color.blue(a.color)))
            for(a in popups) label(c,a.title,200f,a.y,22f,a.color,true,Paint.Align.CENTER)
        }

        private fun drawHeart(c:Canvas,x:Float,y:Float,alive:Boolean) {
            val path=Path();path.moveTo(x,y+12f)
            path.cubicTo(x-25f,y-4f,x-14f,y-17f,x,y-7f)
            path.cubicTo(x+14f,y-17f,x+25f,y-4f,x,y+12f)
            path.close();fill(if(alive)rgb(250,77,102)else rgb(99,129,161))
            c.drawPath(path,p)
        }
        private fun drawHud(c:Canvas) {
            round(c,10f,10f,390f,96f,20f,Color.argb(215,7,31,76))
            label(c,"WYNIK",24f,35f,12f,iceBlue,true)
            label(c,score.toString(),23f,68f,31f,white,true)
            label(c,"REKORD $record",375f,35f,14f,gold,true,Paint.Align.RIGHT)
            for(i in 0..2) drawHeart(c,304f+i*27f,62f,i<lives)
            label(c,"PREZENTY  $collected",26f,87f,13f,gold,true)
            if(screen==Screen.PLAYING || screen==Screen.PAUSED) {
                round(c,336f,106f,392f,151f,14f,Color.argb(190,8,31,75))
                label(c,"Ⅱ",364f,138f,25f,white,true,Paint.Align.CENTER)
            }
            if(screen==Screen.PLAYING) {
                val level=1+(elapsed/20f).toInt()
                round(c,12f,107f,132f,138f,13f,Color.argb(188,10,43,89))
                label(c,"POZIOM $level",72f,128f,14f,white,true,Paint.Align.CENTER)
                if(combo>1) {
                    round(c,151f,110f,261f,139f,14f,red)
                    label(c,"KOMBO x$combo",206f,130f,15f,white,true,Paint.Align.CENTER)
                }
                if(turbo>0f || shield>0f) {
                    val active=if(turbo>0f)turbo else shield
                    val maxTime=if(turbo>0f)5.5f else 8f
                    round(c,68f,744f,332f,771f,13f,Color.argb(188,8,33,81))
                    round(c,72f,748f,72f+256f*(active/maxTime),767f,10f,if(turbo>0f)gold else iceBlue)
                    label(c,if(turbo>0f)"MAGICZNE TURBO" else "TARCZA",200f,763f,12f,navy,true,Paint.Align.CENTER)
                } else {
                    // Subtle steering helpers when no power-up is active.
                    round(c,24f,726f,84f,779f,19f,Color.argb(117,5,39,88))
                    label(c,"‹",54f,761f,38f,white,true,Paint.Align.CENTER)
                    round(c,316f,726f,376f,779f,19f,Color.argb(117,5,39,88))
                    label(c,"›",346f,761f,38f,white,true,Paint.Align.CENTER)
                }
            }
        }

        private fun drawBasePanel(c:Canvas,l:Float,t:Float,r:Float,b:Float) {
            rect(c,0f,0f,400f,800f,Color.argb(125,2,14,39))
            round(c,l+3f,t+7f,r+3f,b+7f,31f,Color.argb(80,0,9,38))
            round(c,l,t,r,b,30f,Color.argb(244,8,30,78))
            fill(gold);p.style=Paint.Style.STROKE;p.strokeWidth=2.5f
            c.drawRoundRect(RectF(l,t,r,b),30f,30f,p)
        }
        private fun drawButton(c:Canvas,t:Float,b:Float,value:String) {
            round(c,64f,t+7f,336f,b+7f,20f,rgb(138,68,22))
            round(c,64f,t,336f,b,20f,gold)
            round(c,74f,t+4f,326f,t+12f,7f,rgb(255,239,160))
            label(c,value,200f,(t+b)/2f+11f,27f,rgb(96,36,47),true,Paint.Align.CENTER)
        }
        private fun drawMenu(c:Canvas) {
            drawBasePanel(c,18f,99f,382f,733f)
            val art=RectF(43f,115f,357f,412f)
            val clip=Path();clip.addRoundRect(art,20f,20f,Path.Direction.CW)
            c.save();c.clipPath(clip)
            fill(white);c.drawBitmap(poster,null,art,p)
            c.restore()
            label(c,"JULIA",200f,469f,47f,gold,true,Paint.Align.CENTER)
            label(c,"MIKOŁAJEM",200f,508f,34f,white,true,Paint.Align.CENTER)
            label(c,"Świąteczny wyścig sań",200f,542f,17f,iceBlue,false,Paint.Align.CENTER)
            drawButton(c,567f,632f,"GRAJ!")
            label(c,"Dotykaj toru albo przesuwaj palcem",200f,664f,13f,white,false,Paint.Align.CENTER)
            label(c,"Zbieraj prezenty • Omijaj przeszkody",200f,687f,13f,iceBlue,false,Paint.Align.CENTER)
            label(c,"REKORD: $record",200f,714f,15f,gold,true,Paint.Align.CENTER)
            drawSoundToggle(c)
        }
        private fun drawSoundToggle(c:Canvas) {
            round(c,324f,104f,369f,148f,12f,Color.argb(220,6,26,69))
            label(c,if(soundOn)"♪" else "×",346f,136f,26f,gold,true,Paint.Align.CENTER)
        }
        private fun drawPause(c:Canvas) {
            drawBasePanel(c,21f,235f,379f,605f)
            drawStar(c,200f,303f,28f,gold)
            label(c,"PAUZA",200f,374f,40f,white,true,Paint.Align.CENTER)
            label(c,"Renifery odpoczywają!",200f,413f,18f,iceBlue,false,Paint.Align.CENTER)
            drawButton(c,451f,518f,"WRÓĆ DO GRY")
            label(c,"Dotknij tutaj, aby kontynuować",200f,560f,14f,iceBlue,false,Paint.Align.CENTER)
            drawSoundToggle(c)
        }
        private fun drawGameOver(c:Canvas) {
            drawBasePanel(c,19f,178f,381f,652f)
            drawStar(c,200f,250f,34f,gold)
            label(c,"KONIEC WYŚCIGU",200f,325f,27f,white,true,Paint.Align.CENTER)
            label(c,"ZDOBYTE PUNKTY",200f,366f,16f,iceBlue,true,Paint.Align.CENTER)
            label(c,"$score",200f,428f,57f,gold,true,Paint.Align.CENTER)
            label(c,"PREZENTY: $collected",200f,467f,18f,white,true,Paint.Align.CENTER)
            label(c,"REKORD: $record",200f,492f,17f,iceBlue,true,Paint.Align.CENTER)
            drawButton(c,527f,593f,"JESZCZE RAZ!")
            label(c,"Dotknij, aby zagrać ponownie",200f,626f,13f,iceBlue,false,Paint.Align.CENTER)
            drawSoundToggle(c)
        }

        private fun play(id:Int) {
            if(soundOn && id>0) try { soundPool.play(id,.66f,.66f,1,0,1f) } catch (_:Exception) {}
        }
        private fun resumeMusic() {
            if(soundOn) try { if(music?.isPlaying==false) music.start() } catch (_:Exception) {}
        }
        private fun pauseMusic() {
            try { if(music?.isPlaying==true) music.pause() } catch (_:Exception) {}
        }
        private fun toggleSound() {
            soundOn=!soundOn
            preferences.edit().putBoolean("sound",soundOn).apply()
            if(soundOn && screen==Screen.PLAYING) resumeMusic() else if(!soundOn) pauseMusic()
            play(sTap)
        }
        private fun startGame() {
            screen=Screen.PLAYING
            lane=1;playerX=lanes[1]
            things.clear();sparks.clear();popups.clear()
            elapsed=0f;distance=0f;speed=245f;nextRow=1.30f
            score=0;bonuses=0;collected=0;lives=3;combo=0;comboTimer=0f
            shield=0f;turbo=0f;invulnerable=0f;flash=0f
            lastTime=System.nanoTime()
            play(sTap);resumeMusic()
        }
        private fun mapX(eventX:Float):Float {
            val sc=min(width/400f,height/800f)
            return (eventX-(width-400f*sc)/2f)/sc
        }
        private fun mapY(eventY:Float):Float {
            val sc=min(width/400f,height/800f)
            return (eventY-(height-800f*sc)/2f)/sc
        }
        private fun steer(x:Float,y:Float) {
            if(y>706f) {
                if(x<98f) lane=(lane-1).coerceAtLeast(0)
                else if(x>302f) lane=(lane+1).coerceAtMost(2)
                else lane=lanes.indices.minByOrNull { abs(lanes[it]-x) } ?: 1
            } else lane=lanes.indices.minByOrNull { abs(lanes[it]-x) } ?: 1
        }
        override fun onTouchEvent(event:MotionEvent):Boolean {
            if(event.actionMasked!=MotionEvent.ACTION_DOWN && event.actionMasked!=MotionEvent.ACTION_MOVE) return true
            val x=mapX(event.x);val y=mapY(event.y)
            if(event.actionMasked==MotionEvent.ACTION_MOVE) {
                if(screen==Screen.PLAYING && y>159f && y<702f) steer(x,y)
                return true
            }
            when(screen) {
                Screen.MENU -> if(x>313f && y in 96f..160f) toggleSound() else startGame()
                Screen.PLAYING -> {
                    if(y<168f && x>310f) {screen=Screen.PAUSED;pauseMusic();play(sTap)}
                    else steer(x,y)
                }
                Screen.PAUSED -> {
                    if(x>313f && y in 96f..160f) toggleSound()
                    else {screen=Screen.PLAYING;lastTime=System.nanoTime();resumeMusic();play(sTap)}
                }
                Screen.OVER -> if(x>313f && y in 96f..160f) toggleSound() else startGame()
            }
            performClick()
            invalidate()
            return true
        }
        override fun performClick():Boolean {super.performClick();return true}
        fun pauseForBackground() {
            if(screen==Screen.PLAYING) screen=Screen.PAUSED
            pauseMusic()
            lastTime=0L
        }
        override fun onDetachedFromWindow() {
            pauseMusic()
            music?.release()
            soundPool.release()
            poster.recycle()
            super.onDetachedFromWindow()
        }
    }
}
