package com.chimafok.todo.ui

import android.graphics.*
import android.graphics.Canvas as SurfaceCanvas
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import kotlin.math.*
import kotlin.random.Random

internal enum class Scene(val label:String) {
    STARS("星尘"), SAND("沙漏"), AURORA("极光"), INK("水墨")
}

/** All geometry is in portrait/landscape design units. The same renderer drives previews. */
internal class ClockArt(private val scene:Scene,private val light:Boolean) {
    private val p=Paint(Paint.ANTI_ALIAS_FLAG)
    private val line=Path()
    private val random=Random(773)
    private val seeds=FloatArray(24000) { random.nextFloat() }

    private val grains=FloatArray(20000)
    private var old=""
    private var text=""
    private var mark=0f
    private var pulse=-20f
    private var tx=.5f
    private var ty=.5f
    private var width=0f
    private var height=0f
    private var wide=false
    private var ending=0f
    private var u=0f
    private lateinit var canvas:SurfaceCanvas
    private val digitFont=Typeface.create("sans-serif-light",Typeface.NORMAL)
    private val transform=Matrix()
    private val rays by lazy {
        intArrayOf(0x716fff,0x22e8d3,0x72ffb3).map { rgb ->
            Bitmap.createBitmap(4,256,Bitmap.Config.ARGB_8888).apply {
                val brush=Paint().apply {
                    shader=LinearGradient(0f,0f,0f,256f,
                        intArrayOf(rgb,rgb or (19 shl 24),rgb or (46 shl 24),rgb or (102 shl 24),rgb),
                        stops,Shader.TileMode.CLAMP)
                }
                SurfaceCanvas(this).drawPaint(brush)
            }
        }
    }
    private fun paint(rgb:Int,alpha:Int=255) {
        p.shader=null
        p.style=Paint.Style.FILL
        p.color=rgb or 0xff000000.toInt()
        p.alpha=alpha.coerceIn(0,255)
    }
    private fun glow(x:Float,y:Float,r:Float,rgb:Int,a:Int) {
        paint(rgb)
        p.shader=RadialGradient(x,y,r,(a.coerceIn(0,255) shl 24) or rgb,rgb,Shader.TileMode.CLAMP)
        canvas.drawCircle(x,y,r,p)
    }
    private fun line(x:Float,y:Float,x2:Float,y2:Float,d:Float) {
        p.strokeWidth=d
        canvas.drawLine(x,y,x2,y2,p)
    }
    private fun frac(v:Float)=v-floor(v)
    private fun smooth(v:Float):Float { val f=v.coerceIn(0f,1f);return f*f*(3-2*f) }
    private fun ripple(t:Float,x:Float):Float {
        val age=t-pulse
        if(age !in 0f..3f) return 0f
        val z=abs(tx-x)-age*.42f
        return cos(z*26)*exp(-z*z*38)*(1-age/3)
    }
    fun touch(x:Float,y:Float,t:Float) { tx=x;ty=y;pulse=t }

    fun prepare() {
        when(scene) {
            Scene.SAND, Scene.STARS -> Numerals.shapes
            Scene.INK -> strokes
            Scene.AURORA -> rays
        }
    }

    fun frame(c:SurfaceCanvas,w:Float,h:Float,digits:String,t:Float,progress:Float,
              still:Boolean=false,finish:Float=0f) {
        if(w<=0f || h<=0f) return
        ending=finish.coerceIn(0f,1f)
        canvas=c
        wide=w>h
        u=min(w,h)/400f
        width=w/u; height=h/u
        if(text!=digits) {
            old=if(text.length==digits.length) text else ""
            text=digits;mark=t
        }
        if(still) mark=t-3f
        c.save()
        c.scale(u,u)
        p.strokeCap=Paint.Cap.ROUND
        when(scene) {
            Scene.SAND -> sand(t,progress.coerceIn(0f,1f))
            Scene.AURORA -> aurora(t)
            Scene.INK -> ink(t)
            else -> Unit
        }
        c.restore()
    }

    private fun sand(t:Float,progress:Float) {
        val w=width;val h=height;val mid=w*.5f
        val y=h*(if(wide) .312f else .329f)
        val cap=min(w*(if(text.length>5) .169f else .255f),h*(if(wide && text.length>5) .146f else .182f))
        val neck=h*(if(wide) .51f else .505f)
        val base=h*(if(wide) .74f else .71f)
        val heap=base-(base-neck)*(.10f+.68f*sqrt(progress))
        val gold=if(light) 0x91501d else 0xffc061
        val shine=if(light) 0x613212 else 0xffe7ad
        canvas.drawColor(if(light) 0xfffff5df.toInt() else 0xff100d0b.toInt())
        glow(mid,neck,w*.59f,gold,if(light) 36 else 24)
        glow(mid,neck,60f,gold,if(light) 26 else 65)
        val bend=if(wide) max(w*.21f,cap*2.55f) else w*.45f
        for(side in listOf(-1f,1f)) {
            for(i in 0..2) {
                val rim=bend*side*(1f+i*.036f)
                line.rewind()
                line.moveTo(mid+rim,y-cap*.71f)
                line.cubicTo(mid+rim*1.04f,neck-16f,mid+side*5,neck-30f,mid+side*(4+i),neck)
                line.cubicTo(mid+side*5,neck+30f,mid+rim,base-55,mid+rim,base)
                paint(gold,if(i==0) 95 else 28)
                p.style=Paint.Style.STROKE;p.strokeWidth=if(i==0) .85f else .52f
                canvas.drawPath(line,p)
            }
        }
        // A fresh digit falls into place; its predecessor breaks up towards the throat.
        val delta=t-mark
        val glyph=Numerals.shapes
        val span=(text.count { it!=':' }*.765f+text.count { it==':' }*.31f)
        var left=mid-cap*span/2
        for((slot,ch) in text.withIndex()) {
            val dot=ch==':'
            val size=if(dot) .31f else .765f
            val changed=old.isNotEmpty() && old[slot]!=ch && delta<.82f
            val cx=left+cap*size*.5f
            val n=if(dot) 144 else glyph[0].size/2
            for(pass in 0..(if(changed) 1 else 0)) {
                val source=if(pass==0) ch else old[slot]
                var used=0
                for(i in 0 until n) {
                    val k=i+slot*1800
                    val a=seeds[k];val b=seeds[k+1500]
                    val gx=if(dot) (a-.5f)*.102f else glyph[source-'0'][2*i]
                    val gy=if(dot) (b-.5f)*.105f+(if(i%2==0) .152f else -.152f) else glyph[source-'0'][2*i+1]
                    val f=if(changed) smooth((delta-a*.26f)/.52f) else 1f
                    val start=cx+cap*gx
                    val end=y+cap*gy
                    val x=if(pass==1) start+(mid-start)*f+(b-.5f)*28*sin(3.14f*f) else start+(b-.5f)*12*(1-f)
                    val py=if(pass==1) end+(neck-end)*f*f else end-(1-f)*(a*45f+5)
                    if(pass==1 && f>=.99f || pass==0 && f<.08f) continue
                    val drain=smooth((ending-b*.16f)*2.15f)
                    if(drain<1f) {
                        grains[used++]=x+(mid-x)*drain
                        grains[used++]=py+(neck-py)*drain*drain
                    }
                }
                paint(shine,if(pass==0) 225 else 154)
                p.shader=LinearGradient(0f,y-cap*.55f,0f,y+cap*.55f,p.color,gold or 0xff000000.toInt(),Shader.TileMode.CLAMP)
                p.strokeWidth=cap*.0143f
                canvas.drawPoints(grains,0,used,p)
            }
            left+=cap*size
        }
        // Accelerated grains with a narrow waist, falling freely below it.
        for(i in 0 until 940) {
            val a=seeds[i];val b=seeds[i+2300]-.5f
            val f=frac(a+t*(.47f+seeds[i+3000]*.24f))
            val k=(f-.47f)/.53f
            val px=mid+b*(if(k<0) 6+abs(k)*bend*1.22f else 3+9*k*k)
            val py=if(k<0) neck+(neck-y-cap*.32f)*k else neck+(heap-neck)*k*k
            grains[i*2]=px;grains[i*2+1]=py
        }
        paint(gold,(156*(1-smooth(ending*1.7f))).toInt())
        p.strokeWidth=1f;canvas.drawPoints(grains,0,1880,p)
        // Two banks of wind-blown sand, plus the growing pile.
        for(layer in 0..2) {
            var count=0
            for(i in 0..1730) {
                val index=layer*1800+i
                val x=seeds[index]
                val d=abs(x-.5f)
                val v=seeds[index+6000]
                val crest=if(layer==2) heap+(base-heap)*min(1f,d*3.1f)+d*10f else
                    base+6f+layer*9+sin(x*7+t*.42f+layer*1.9f)*13f-18*d
                val depth=v*v*(if(layer==2) 32 else 49)
                grains[count++]=x*w
                grains[count++]=crest+depth+sin(t*2+seeds[index+9000]*6)*.7f-14*ripple(t,x)
            }
            paint(if(layer==2) shine else gold,if(layer==2) 153 else 84)
            p.strokeWidth=if(layer==2) 1.27f else 1f
            canvas.drawPoints(grains,0,count,p)
        }
        glow(mid,heap,24f,gold,72)
        if(ending>0f) {
            val fall=smooth(ending/.64f)
            val dropY=y+(heap-y)*fall*fall
            glow(mid,dropY,42f,gold,(fall*188).toInt())
            paint(shine,(fall*235).toInt())
            canvas.drawCircle(mid,dropY,3.5f,p)
            val wave=smooth((ending-.60f)/.40f)
            for(i in 0..2) {
                val r=(wave-i*.19f).coerceAtLeast(0f)*w*.48f
                paint(gold,((.76f-wave*.55f)*230).toInt())
                p.style=Paint.Style.STROKE
                p.strokeWidth=1.6f-i*.35f
                canvas.drawOval(mid-r,heap-r*.124f,mid+r,heap+r*.124f,p)
            }
        }
    }

    private fun aurora(t:Float) {
        val w=width;val h=height
        val horizon=h*.685f
        canvas.drawColor(if(light) 0xffecf5f7.toInt() else 0xff050d1b.toInt())
        glow(w*.23f,h*.45f,w*.72f,0x0e86aa,if(light) 52 else 68)
        glow(w*.87f,h*.50f,w*.66f,0x7459eb,if(light) 45 else 77)
        for(i in 0 until 165) {
            val x=seeds[i]*w;val y=seeds[i+300]*h*.65f
            paint(if(light) 0x297382 else 0xbcfaff,(80+70*sin(t*1.6f+seeds[i+700]*45)).toInt())
            canvas.drawCircle(x,y,.32f+seeds[i+1000]*.61f,p)
        }
        val fold=smooth(ending*1.2f)
        val beam=h*.43f
        val lines=if(wide) 410 else 252
        for(layer in 0..2) {
            val rgb=when(layer){0->0x716fff;1->0x22e8d3;else->0x72ffb3}
            for(i in 0..lines) {
                val x=i.toFloat()/lines
                val a=x*6.5f+t*.83f+layer*.57f
                val twist=.09f*sin(2*a-t*.36f)
                val px=w*(x*1.32f-.16f+twist)
                val base=beam*fold+(1-fold)*h*(.52f+.057f*cos(a)+.073f*sin(x*4.9f-t*.67f+layer*.78f)-.047f*layer+
                        .028f*sin(3*a+t*.3f)-.045f*ripple(t,x))
                val length=1f+(1-fold)*h*(.2f+.062f*sin(a*2)+.07f*seeds[i+1000])
                val lean=(1-fold)*w*(.15f*sin(t*.5f+x*2+layer*.62f)-.05f)
                val alpha=(.39f+.33f*sin(a*1.4f)+.28f*seeds[i+500])
                paint(rgb,(alpha*255).toInt())
                p.isFilterBitmap=true
                transform.setScale(w/lines*.5625f,length*1.16f/256f)
                transform.postSkew(-lean/(length*1.16f),0f)
                transform.postTranslate(px+lean,base-length)
                canvas.drawBitmap(rays[layer],transform,p)
            }
        }
        if(ending>0f) {
            val blue=if(light) 0x11656a else 0x8ffff0
            val edge=w*(.5f-.42f*fold)
            for(i in 1..7) {
                paint(blue,(fold*210/(i*i)).toInt())
                line(edge,beam,w-edge,beam,1.8f*i*i)
            }
            val x=w*(.08f+.84f*ending)
            glow(x,beam,32f,blue,(220*fold).toInt())
        }
        mountains(horizon,t,false)
        val fs=min(w/(text.length*.54f),h*.245f)
        p.typeface=digitFont;p.textSize=fs
        p.textAlign=Paint.Align.CENTER
        val space=fs*.552f
        val origin=w*.5f-space*(text.count { it!=':' }+text.count { it==':' }*.57f)*.5f
        var x=origin
        for((index,ch) in text.withIndex()) {
            val dx=if(ch==':') space*.57f else space
            val phase=if(old.isNotEmpty() && old[index]!=ch) smooth((t-mark)/.58f) else 1f
            val y=h*.414f+fs*.355f
            fun draw(c:Char,shift:Float,opacity:Float) {
                val sweep=fs*1.1f*frac(t*.56f+index*.065f)
                paint(0xffffff,(opacity*255*(1-fold)).toInt())
                val start=if(light) 0xff122d52.toInt() else 0xfff5fffb.toInt()
                val glow=if(light) 0xff18746e.toInt() else 0xff89ffd2.toInt()
                p.shader=LinearGradient(x,y-fs+sweep,x+fs*.3f,y+sweep,
                    intArrayOf(start,glow,start),null,Shader.TileMode.MIRROR)
                canvas.drawText(c.toString(),x+dx*.5f,y+shift,p)
            }
            if(phase<1) draw(old[index],-fs*.19f*phase,1-phase)
            draw(ch,fs*.19f*(1-phase),phase)
            x+=dx
        }
    }
    private val stops=floatArrayOf(0f,.54f,.80f,.89f,1f)
    private fun mountains(base:Float,t:Float,ink:Boolean) {
        val w=width
        for(k in 0..3) {
            val rgb=if(ink) (if(light) 0x284443 else 0x8fa6a3) else (if(light) 0x50889b else 0x061420)
            val h=height*(if(wide) .075f else .063f)
            line.rewind();line.moveTo(0f,base+2*h)
            for(j in 0..220) {
                val x=j/220f
                val phase=x*8.5f+1.4f*k+.19f*sin(t*.5f+k)
                val rough=sin(phase*3)*.12f+sin(phase*9)*.07f+seeds[j+200*k]*.065f
                val top=base+h*(k*.39f-.89f+.56f*cos(phase)-rough)
                line.lineTo(x*w,top)
            }
            line.lineTo(w,base+2*h);line.close()
            val opacity=if(ink) 33+k*21 else if(light) 40 else 130+k*36
            paint(rgb)
            p.shader=LinearGradient(0f,base-h*1.4f,0f,base+h*(.75f+k*.36f),
                rgb or (opacity shl 24),rgb,Shader.TileMode.CLAMP)
            canvas.drawPath(line,p)
        }
    }

    // The brush follows a separate pressure curve along each handwritten stroke.
    private val strokes by lazy {
        listOf(
            "M35 7 C17 -1 -5 98 23 96 C51 96 70 0 35 7",
            "M14 29 Q36 14 42 5 Q19 75 22 99",
            "M8 24 C48 -20 85 15 4 92 Q25 83 56 92",
            "M12 20 C57 -14 73 17 25 45 C83 31 42 123 3 88",
            "M54 3 Q32 31 3 64 L61 55 M46 21 Q31 66 26 99",
            "M57 4 Q40 12 19 9 L10 45 C73 6 50 107 0 90",
            "M54 3 C14 20 -18 99 20 96 C54 90 69 19 11 54",
            "M5 15 Q29 11 59 6 Q27 61 18 99",
            "M43 44 C94 -34 -20 15 25 47 C100 103 -32 113 12 64 Q24 51 43 44",
            "M44 43 C-15 82 11 5 45 6 C71 7 43 78 6 99"
        ).map { d ->
            val m=PathMeasure(androidx.core.graphics.PathParser.createPathFromPathData(d),false)
            val path=mutableListOf<FloatArray>()
            val xy=FloatArray(2)
            do {
                val n=m.length.toInt().coerceAtLeast(2)
                for(i in 0..n) {
                    m.getPosTan(m.length*i/n,xy,null)
                    val f=i.toFloat()/n
                    val pressure=.8f+5.25f*sin(PI*f).toFloat().coerceAtLeast(0f).pow(.48f)*(.78f+.25f*sin(f*12.6f))
                    path+=floatArrayOf(xy[0],xy[1],pressure)
                }
            } while(m.nextContour())
            path
        }
    }

    private fun ink(t:Float) {
        val w=width;val h=height
        val pigment=if(light) 0x18262b else 0xf3e9cf
        val ash=if(light) 0x667977 else 0xa5bcb7
        canvas.drawColor(if(light) 0xfff6f1e6.toInt() else 0xff11181a.toInt())
        val sunX=w*.79f;val sunY=h*(if(wide) .314f else .26f)
        val r=if(wide) 22f else 18f
        glow(sunX,sunY,r*2.4f,0xff5737,32)
        paint(if(light) 0xc83824 else 0xf95f42,225)
        canvas.drawCircle(sunX,sunY,r,p)
        // Dry paper flecks, mist drifting across overlapping ridges.
        paint(ash,32)
        for(i in 0 until 2700) { grains[2*i]=w*seeds[i];grains[2*i+1]=h*seeds[i+3600] }
        p.strokeWidth=.79f
        canvas.drawPoints(grains,0,5400,p)
        mountains(h*.658f,t,true)
        val cap=min(w/(if(text.length>5) 5.1f else 3.51f),h*.235f)
        val scale=cap*.01f
        val baseline=h*.431f
        val span=text.count { it!=':' }*73f+text.count { it==':' }*28f
        var left=-span/2
        canvas.save()
        val fade=1f-smooth(ending*2.1f)
        canvas.translate(w*.5f,baseline-cap*fade/2)
        canvas.scale(scale*fade,scale*fade)
        for((slot,ch) in text.withIndex()) {
            if(ch==':') {
                paint(pigment,230)
                for(y in listOf(34f,65f)) canvas.drawOval(left+10,y-4,left+17,y+5,p)
                left+=28f
                continue
            }
            val age=t-mark
            val changed=old.isNotEmpty() && old[slot]!=ch
            val write=if(old.isEmpty()) smooth(age*1.7f-slot*.065f) else if(changed) smooth(age*1.72f) else 1f
            if(changed && age<.69f) {
                val a=smooth(age/.69f)
                paint(ash,(76*(1-a)).toInt())
                val last=strokes[old[slot]-'0']
                for(i in last.indices step 3) {
                    val q=last[i]
                    canvas.drawCircle(left+q[0]+(seeds[i]-.5f)*a*18f,q[1]-a*13f,q[2]+a*9f,p)
                }
            }
            val stroke=strokes[ch-'0']
            val limit=(write*stroke.size).toInt()
            for(i in 0 until limit) {
                val q=stroke[i]
                val x=q[0]+left;val y=q[1]
                val spread=ripple(t,.5f+x/span)*5f
                val b=q[2]*(.86f+.25f*seeds[i+slot*110])
                paint(pigment,17)
                canvas.drawCircle(x,y,b*1.54f+abs(spread),p)
                paint(pigment,175)
                canvas.drawCircle(x+spread,y,b,p)
                if(i%3==0) {
                    paint(pigment,86)
                    canvas.drawCircle(x+(seeds[i+55]-.5f)*b*3,y+seeds[i]*b,b*.21f,p)
                }
            }
            left+=73f
        }
        canvas.restore()
        if(ending>0f) {
            val pigmentRed=if(light) 0xc13725 else 0xff644b
            val close=smooth((ending-.16f)/.84f)
            val radius=min(w,h)*.139f
            glow(w*.5f,baseline,radius*1.5f,pigmentRed,(42*close).toInt())
            for(i in 0 until (680*close).toInt()) {
                val f=i/679f
                val a=f*6.39f-1.93f
                val r=radius*(1f+.033f*sin(3*a)+.015f*sin(5*a)+.031f*seeds[i])
                val x=w*.5f+cos(a)*r
                val y=baseline+sin(a)*r
                val weight=1.05f+(1-f)*4.25f+seeds[i+800]*1.6f
                paint(pigmentRed,25)
                canvas.drawCircle(x,y,weight*1.47f,p)
                paint(pigmentRed,172)
                canvas.drawCircle(x,y,weight*.73f,p)
                if(i%3==0) canvas.drawCircle(x+cos(a)*weight*1.4f,y+sin(a)*weight*1.4f,seeds[i],p)
            }
        }
        // Drifting blooms and sparse swallows.
        for(i in 0..22) {
            val x=w*frac(seeds[i]+t*.013f)
            val y=h*(.596f+seeds[i+600]*.085f)+6*sin(t+i)
            glow(x,y,w*(.08f+seeds[i+80]*.12f),ash,14)
        }
        paint(pigment,156)
        for(i in 0..3) {
            val x=w*(.15f+.065f*i+.04f*sin(t*.5f+i*.2f))
            val y=h*.249f-13*sin(i*1.3f+t*.34f)
            val wing=3f+2.1f*sin(t*4+i)
            line.rewind();line.moveTo(x-6,y-wing);line.quadTo(x-1,y-2,x,y+1)
            line.quadTo(x+3,y-wing,x+7,y-wing*.7f)
            p.style=Paint.Style.STROKE;p.strokeWidth=1.1f
            canvas.drawPath(line,p)
        }
    }
}

@Composable
internal fun ArtClock(scene:Scene,digits:String,paused:Boolean,progress:Float,modifier:Modifier,finish:State<Float>?=null) {
    val light=Appearance.light
    val renderer=remember(scene,light) { ClockArt(scene,light) }
    val ready by produceState(false,renderer) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { renderer.prepare() }
        value=true
    }
    val elapsed=remember(scene) { mutableFloatStateOf(0f) }
    val motion=remember { mutableStateOf(true) }
    LaunchedEffect(paused,scene) {
        motion.value=coroutineContext[MotionDurationScale]?.scaleFactor!=0f
        if(paused || !motion.value) return@LaunchedEffect
        var last=0L
        while(true) withInfiniteAnimationFrameNanos { now ->
            if(last==0L) last=now
            if(now-last>=27_000_000L) {
                elapsed.floatValue+=(now-last).coerceAtMost(80000000L)*1e-9f
                last=now
            }
        }
    }
    Canvas(modifier.semantics { contentDescription=digits }.pointerInput(renderer) {
        detectTapGestures { renderer.touch(it.x/size.width,it.y/size.height,elapsed.floatValue) }
    }) {
        if(ready) renderer.frame(drawContext.canvas.nativeCanvas,size.width,size.height,digits,elapsed.floatValue,
            progress,paused || !motion.value,finish?.value ?: 0f)
    }
}
