package com.chimafok.todo

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import com.chimafok.todo.ui.*
import java.io.File
import java.util.Locale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35], application=Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SceneTest {
    @Test fun films() {
        val film=System.getenv("QING_RECORD")=="yes"
        val stills=System.getenv("QING_RECORD")=="wide"
        val out=File(System.getenv("QING_PREVIEW_DIR"),"art55")
        if(film || stills) out.mkdirs()
        for(scene in listOf(Scene.SAND,Scene.AURORA,Scene.INK)) for(light in listOf(false,true)) {
            val art=ClockArt(scene,light)
            val bmp=Bitmap.createBitmap(if(light) 960 else 520,if(light) 440 else 1000,Bitmap.Config.ARGB_8888)
            val c=Canvas(bmp)
            for(i in if(film && !light) (0..149) else listOf(0,23,57,72)) {
                if(i==57) art.touch(.55f,.60f,i/25f)
                art.frame(c,bmp.width.toFloat(),bmp.height.toFloat(),String.format(Locale.ROOT,"24:%02d",59-i/25),i/25f,i/149f)
                if(film || (stills && light)) File(out,if(light) "$scene-wide.png" else "$scene-$i.png").outputStream().use {
                    check(bmp.compress(Bitmap.CompressFormat.PNG,100,it))
                }
            }
            val sample=IntArray(bmp.width*32)
            bmp.getPixels(sample,0,bmp.width,0,bmp.height*2/5,bmp.width,32)
            check(sample.toSet().size>12)
            bmp.recycle()
        }
    }
}
