package com.chimafok.todo.ui

import android.graphics.Bitmap
import android.graphics.Canvas as NativeCanvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.*
import kotlin.random.Random

private const val GRAINS=1450
private const val MAX=GRAINS*6+360
private const val HALO=1200

/** Sample the device font once, off the UI thread. No font rasterization on clock ticks. */
internal object Numerals {
    val shapes by lazy {
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
            textSize=144f
            color=android.graphics.Color.WHITE
        }
        val bitmap=Bitmap.createBitmap(136,144,Bitmap.Config.ARGB_8888)
        val canvas=NativeCanvas(bitmap)
        val pixels=IntArray(bitmap.width*bitmap.height)
        val ink=IntArray(pixels.size)
        val box=Rect()
        val random=Random(485)
        val glyphs=Array(10) { digit ->
            val label=digit.toString()
            paint.getTextBounds(label,0,1,box)
            bitmap.eraseColor(0)
            canvas.drawText(label,4f-box.left,4f-box.top,paint)
            bitmap.getPixels(pixels,0,bitmap.width,0,0,bitmap.width,bitmap.height)
            var n=0
            for(i in pixels.indices) if((pixels[i] ushr 24)>112) ink[n++]=i
            val samples=FloatArray(GRAINS*2)
            for(i in 0 until GRAINS) {
                val pixel=ink[random.nextInt(n)]
                val y=(pixel/bitmap.width-4+random.nextFloat())/box.height()
                samples[i*2]=(pixel%bitmap.width-4+random.nextFloat()-box.width()*.5f)/box.height()*.955f
                samples[i*2+1]=y-.5f
            }
            samples
        }
        bitmap.recycle()
        glyphs
    }
}

internal class Cloud(private val glyphs:Array<FloatArray>) {
    private val rng=Random.Default
    private val x=FloatArray(MAX)
    private val y=FloatArray(MAX)
    private val tx=FloatArray(MAX)
    private val ty=FloatArray(MAX)
    private val vx=FloatArray(MAX)
    private val vy=FloatArray(MAX)
    private val kind=IntArray(MAX){rng.nextInt(100)}
    private val fieldX=FloatArray(84)
    private val fieldY=FloatArray(84)
    private val bins=Array(5){ FloatArray((MAX+HALO)*2) }
    private val sizes=IntArray(bins.size)
    private val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap=Paint.Cap.ROUND }
    private val dustX=FloatArray(HALO)
    private val dustY=FloatArray(HALO)
    private val dx=FloatArray(HALO)
    private val dy=FloatArray(HALO)
    private val life=FloatArray(HALO)
    private val size=FloatArray(HALO)
    private var count=0
    private var digits=""
    private var span=0f
    private var lastH=0f
    private var lastLight=false
    var touchX=0f
    var touchY=0f
    var force=0f
    var held=false
    private fun noise()=rng.nextFloat()*2-1
    private fun point(group:Int,a:Float,b:Float) {
        val i=sizes[group]
        bins[group][i]=a
        bins[group][i+1]=b
        sizes[group]=i+2
    }
    private fun seed(i:Int,scatter:Boolean) {
        val j=rng.nextInt(count)
        val speed=.12f+rng.nextFloat()*.5f
        val angle=rng.nextFloat()*6.283f
        dx[i]=cos(angle)*speed
        dy[i]=sin(angle)*speed
        val offset=if(scatter) rng.nextFloat()*1.8f else .02f
        dustX[i]=tx[j]+dx[i]*offset
        dustY[i]=ty[j]+dy[i]*offset
        life[i]=if(scatter) rng.nextFloat() else 1f
        size[i]=rng.nextFloat()
    }
    private fun target(value:String,animate:Boolean) {
        val reset=digits.length!=value.length
        val width=if(value.length>5) .76f else .79f
        span=value.count { it!=':' }*width+value.count { it==':' }*.30f
        var left=-span/2
        count=0
        for((slot,c) in value.withIndex()) {
            val dot=c==':'
            val w=if(dot) .30f else width
            val changed=reset || c!=digits[slot]
            val n=if(dot) 180 else GRAINS
            if(changed) for(j in 0 until n) {
                val i=count+j
                if(dot) {
                    val distance=sqrt(rng.nextFloat())*.066f
                    val a=rng.nextFloat()*6.283f
                    tx[i]=left+w/2+distance*cos(a)
                    ty[i]=(if(j%2==0) -.16f else .16f)+distance*sin(a)
                } else {
                    val glyph=glyphs[c-'0']
                    tx[i]=left+w/2+glyph[2*j]
                    ty[i]=glyph[2*j+1]
                }
                if(reset || !animate) {
                    val r=if(animate) rng.nextFloat()*.62f else 0f
                    x[i]=tx[i]+noise()*r
                    y[i]=ty[i]+noise()*r
                    vx[i]=0f; vy[i]=0f
                } else {
                    // Release the old stroke with a tangential impulse. Springs catch each grain.
                    vx[i]+=noise()*2.4f-ty[i]*2f
                    vy[i]+=noise()*2.4f+(x[i]-left-w/2)*2f
                }
            }
            count+=n
            left+=w
        }
        digits=value
        if(reset) for(i in life.indices) seed(i,true)
    }

    fun render(canvas:NativeCanvas,w:Float,h:Float,wide:Boolean,light:Boolean,value:String,
               dt:Float,moving:Boolean,animate:Boolean,finish:Float=0f) {
        if(w<=0f || h<=0f) return
        if(digits!=value) target(value,animate && moving)
        val unit=min(w*(if(wide) .73f else .93f)/span,h*(if(wide) .34f else .25f))
        val cx=w*.5f
        val cy=h*(if(wide) .435f else .432f)
        if(lastH!=unit || lastLight!=light) {
            lastH=unit;lastLight=light
            val colors=if(light) intArrayOf(0xff144839.toInt(),0xff134f50.toInt(),0xff247068.toInt(),0xff517639.toInt())
                else intArrayOf(0xfff5ffc3.toInt(),0xffd5ff83.toInt(),0xff86ffde.toInt(),0xff91cfff.toInt())
            pen.shader=LinearGradient(-unit*1.12f,-unit*.6f,unit*.92f,unit*.66f,colors,null,Shader.TileMode.CLAMP)
        }
        sizes.fill(0)
        val step=if(animate && moving) dt else 0f
        if(step>0) {
            // Random, correlated velocity field. No pre-baked path or repeating phase.
            for(i in fieldX.indices) {
                fieldX[i]+=noise()*.72f-fieldX[i]*.036f
                fieldY[i]+=noise()*.72f-fieldY[i]*.036f
            }
            if(!held) force=(force-2.9f*step).coerceAtLeast(0f)
        }
        val fx=(touchX-cx)/unit
        val fy=(touchY-cy)/unit
        for(i in 0 until count) {
            val k=kind[i]
            var a=x[i]
            var b=y[i]
            if(step>0) {
                val f=((tx[i]+3)*3.4f).toInt().coerceIn(0,20)+21*((ty[i]+.5f)*4).toInt().coerceIn(0,3)
                val soft=k<14
                val spring=if(soft) 52f else if(k<52) 112f else 190f
                val drag=if(soft) 9f else if(k<52) 16f else 22f
                val breeze=if(soft) 1.1f else .20f
                var ax=(tx[i]-a)*spring+fieldX[f]*breeze+noise()*1.5f
                var ay=(ty[i]-b)*spring+fieldY[f]*breeze+noise()*1.5f
                if(force>0) {
                    val rx=a-fx
                    val ry=b-fy
                    val r=rx*rx+ry*ry
                    if(r<.32f) {
                        val impulse=(.32f-r)*force*116f/(r+.034f)
                        ax+=(rx-.55f*ry)*impulse
                        ay+=(ry+.55f*rx)*impulse
                    }
                }
                vx[i]+=(ax-vx[i]*drag)*step
                vy[i]+=(ay-vy[i]*drag)*step
                a+=vx[i]*step; b+=vy[i]*step
                x[i]=a;y[i]=b
            }
            if(finish>0f) {
                // Each grain contracts into the center, then leaves it on a curved orbit.
                val phase=(finish*1.15f-k*.0015f).coerceIn(0f,1f)
                val shrink=(1-phase*2.6f).coerceAtLeast(0f)
                val spread=((phase-.29f)/.71f).coerceIn(0f,1f)
                val angle=(i*2.399963f)%6.283185f+1.8f*spread+k*.027f
                val radius=(1-(1-spread).pow(3))*(.52f+.053f*sin(i*7f)+.044f*sin(angle*3+k*.05f)+
                    (if(k<16) k*.013f else 0f))
                a=a*shrink+cos(angle)*radius
                b=b*shrink+sin(angle)*radius
            }
            point(when { k<14->1; k<44->2; k<91->3; else->4 },a*unit,b*unit)
        }
        for(i in life.indices) {
            if(step>0) {
                life[i]-=step*(.34f+size[i]*.62f)
                if(life[i]<=0f) seed(i,false)
                val f=i%fieldX.size
                dx[i]+=(fieldX[f]*.52f-dx[i]*.64f)*step
                dy[i]+=(fieldY[f]*.52f-dy[i]*.64f-.08f)*step
                dustX[i]+=dx[i]*step; dustY[i]+=dy[i]*step
            }
            val energy=life[i]*size[i]
            point(when { energy<.15f->0;energy<.4f->1;energy<.81f->2;else->3 },dustX[i]*unit,dustY[i]*unit)
        }
        canvas.save()
        canvas.translate(cx,cy)
        val radius=unit*.0103f
        fun layer(group:Int,weight:Float,alpha:Int) {
            pen.strokeWidth=max(.8f,radius*weight)
            pen.alpha=alpha
            canvas.drawPoints(bins[group],0,sizes[group],pen)
        }
        if(!light) {
            layer(4,10f,8)
            layer(2,4f,9)
        }
        layer(0,.74f,48)
        layer(1,.98f,92)
        layer(2,.93f,161)
        layer(3,1.42f,232)
        layer(4,2.1f,255)
        canvas.restore()
    }
}

@Composable
internal fun ParticleClock(digits:String,wide:Boolean,paused:Boolean,modifier:Modifier,finish:State<Float>?=null) {
    val light=Appearance.light
    val shapes by produceState<Array<FloatArray>?>(null) { value=withContext(Dispatchers.Default) { Numerals.shapes } }
    val glyphs=shapes ?: return
    val cloud=remember(glyphs) { Cloud(glyphs) }
    val frame=remember { mutableLongStateOf(0L) }
    val enabled=remember { mutableStateOf(true) }
    LaunchedEffect(paused) {
        enabled.value=coroutineContext[MotionDurationScale]?.scaleFactor!=0f
        if(paused || !enabled.value) return@LaunchedEffect
        while(true) withInfiniteAnimationFrameNanos { now -> frame.longValue=now }
    }
    val last=remember { longArrayOf(0) }
    val glow=if(light) Color(0xff96c796) else Color(0xff36695B)
    Canvas(modifier.semantics { contentDescription=digits }.pointerInput(cloud) {
        awaitEachGesture {
            val down=awaitFirstDown()
            cloud.held=true
            cloud.force=1f
            cloud.touchX=down.position.x
            cloud.touchY=down.position.y
            try {
                do {
                    val p=awaitPointerEvent().changes.first()
                    cloud.touchX=p.position.x
                    cloud.touchY=p.position.y
                    p.consume()
                } while(p.pressed)
            } finally { cloud.held=false }
        }
    }) {
        val now=frame.longValue
        val dt=if(last[0]==0L) .016f else ((now-last[0])*1e-9f).coerceIn(0f,.032f)
        last[0]=now
        val centerPoint=Offset(size.width*.5f,size.height*.43f)
        drawRect(Brush.radialGradient(listOf(glow.copy(.22f),Color.Transparent),centerPoint,size.minDimension*.61f))
        cloud.render(drawContext.canvas.nativeCanvas,size.width,size.height,wide,light,digits,dt,!paused,enabled.value,finish?.value ?: 0f)
    }
}
