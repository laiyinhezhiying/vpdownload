package com.picvideodown.app

import android.app.Application
import android.util.Log
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL

class App : Application() {
    companion object {
        @Volatile
        var engineReady: Boolean = false
        @Volatile
        var initError: String? = null
    }

    override fun onCreate() {
        super.onCreate()
        Thread {
            try {
                YoutubeDL.getInstance().init(this)
                FFmpeg.getInstance().init(this)
                engineReady = true
            } catch (e: Exception) {
                initError = e.message ?: e.toString()
                Log.e("PicVideoDown", "Engine init failed", e)
            }
        }.start()
    }
}
