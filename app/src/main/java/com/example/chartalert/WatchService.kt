package com.example.chartalert

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioManager
import android.media.ImageReader
import android.media.MediaProjection
import android.media.MediaProjectionManager
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.DisplayMetrics
import android.view.WindowManager
import kotlin.math.abs

class WatchService : Service() {

    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private val handler = Handler(Looper.getMainLooper())
    private val finder = LineFinder()

    // 1 = EMA above VWAP, -1 = EMA below VWAP
    private var state = 0
    private var lastSide = 0
    private var waitingRetest = false
    private var wentAway = false
    private var lastAlertTime = 0L

    private val tick = object : Runnable {
        override fun run() {
            check()
            handler.postDelayed(this, 5000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                1,
                buildNotification("Watching the chart"),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(1, buildNotification("Watching the chart"))
        }

        val code = intent?.getIntExtra("code", 0) ?: 0
        val data = intent?.getParcelableExtra<Intent>("data")
        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = mpm.getMediaProjection(code, data)
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }, handler)

        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val m = DisplayMetrics()
        wm.defaultDisplay.getRealMetrics(m)

        reader = ImageReader.newInstance(m.widthPixels, m.heightPixels, PixelFormat.RGBA_8888, 2)
        display = projection?.createVirtualDisplay(
            "chartalert", m.widthPixels, m.heightPixels, m.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader?.surface, null, null
        )

        handler.postDelayed(tick, 3000)
        return START_NOT_STICKY
    }

    private fun check() {
        val image = reader?.acquireLatestImage() ?: return
        val plane = image.planes[0]
        val w = image.width
        val h = image.height
        val rowPad = plane.rowStride - plane.pixelStride * w
        val wide = Bitmap.createBitmap(w + rowPad / plane.pixelStride, h, Bitmap.Config.ARGB_8888)
        wide.copyPixelsFromBuffer(plane.buffer)
        image.close()

        val bmp = Bitmap.createBitmap(wide, 0, 0, w, h)
        if (bmp !== wide) wide.recycle()

        val r = finder.read(bmp)
        bmp.recycle()

        var idx = -1
        for (i in r.vwap.indices.reversed()) {
            if (r.vwap[i] >= 0 && r.ema[i] >= 0) {
                idx = i
                break
            }
        }
        if (idx < 0) {
            updateNote("Chart lines not found")
            return
        }

        // Screen y grows downward, so smaller y means higher on the chart.
        val diff = r.vwap[idx] - r.ema[idx]
        val side = if (diff > 4) 1 else if (diff < -4) -1 else 0

        if (side != 0 && lastSide != 0 && side != lastSide) {
            state = side
            waitingRetest = true
            wentAway = false
            softAlert(if (side == 1) "Crossover: EMA above VWAP" else "Crossover: EMA below VWAP")
        } else if (waitingRetest) {
            if (abs(diff) > 15) {
                wentAway = true
            }
            if (wentAway && abs(diff) <= 6 && side == state) {
                waitingRetest = false
                wentAway = false
                strongAlert("Retest of VWAP")
            }
        } else {
            updateNote("Chart detected")
        }
        if (side != 0) lastSide = side
    }

    private fun softAlert(text: String) {
        if (System.currentTimeMillis() - lastAlertTime < 20000) return
        lastAlertTime = System.currentTimeMillis()
        val tg = ToneGenerator(AudioManager.STREAM_ALARM, 100)
        tg.startTone(ToneGenerator.TONE_PROP_BEEP, 400)
        vibrate(300)
        updateNote(text)
    }

    private fun strongAlert(text: String) {
        lastAlertTime = System.currentTimeMillis()
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        RingtoneManager.getRingtone(this, uri).play()
        vibrate(1500)
        updateNote(text)
    }

    private fun vibrate(ms: Long) {
        val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    private fun buildNotification(text: String): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel("watch", "Chart watch", NotificationManager.IMPORTANCE_HIGH)
        nm.createNotificationChannel(ch)
        return Notification.Builder(this, "watch")
            .setContentTitle("Chart Alert")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .build()
    }

    private fun updateNote(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(1, buildNotification(text))
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        display?.release()
        reader?.close()
        projection?.stop()
        super.onDestroy()
    }
}
