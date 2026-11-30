package com.nexalink.app.screen

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.app.ServiceCompat
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicReference

internal class ScreenCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var ticket: CompletableDeferred<ScreenCaptureService>? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val request = pending.get() ?: run {
            stopSelf()
            return START_NOT_STICKY
        }
        ticket = request
        try {
            ServiceCompat.startForeground(this, NOTIFICATION, createNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            val command = requireNotNull(intent)
            @Suppress("DEPRECATION")
            val data = requireNotNull(command.getParcelableExtra<Intent>("permission"))
            val manager = checkNotNull(getSystemService(MediaProjectionManager::class.java))
            val capture = manager.getMediaProjection(command.getIntExtra("result", 0), data)
                ?: error("Screen capture permission unavailable")
            projection = capture
            capture.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stopSelf() }
            }, Handler(Looper.getMainLooper()))

            val metrics = resources.displayMetrics
            val scale = 320f / maxOf(metrics.widthPixels, metrics.heightPixels)
            val width = (metrics.widthPixels * scale).toInt().coerceAtLeast(1)
            val height = (metrics.heightPixels * scale).toInt().coerceAtLeast(1)
            val images = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            synchronized(this) { reader = images }
            display = capture.createVirtualDisplay(
                "NexaLink screen sharing", width, height, metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, images.surface,
                null, null
            )
            request.complete(this)
        } catch (error: Exception) {
            request.completeExceptionally(error)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    suspend fun frame(): ByteArray {
        repeat(25) {
            readFrame()?.let { return it }
            delay(100)
        }
        throw IOException("No screen frame available")
    }

    @Synchronized
    private fun readFrame(): ByteArray? {
        val images = reader ?: throw IOException("Screen sharing stopped")
        return images.acquireLatestImage()?.use { image ->
            val plane = image.planes[0]
            check(plane.pixelStride == 4)
            val rowBytes = image.width * 4
            val pixels = ByteBuffer.allocate(rowBytes * image.height)
            for (row in 0 until image.height) {
                val source = plane.buffer.duplicate()
                val start = row * plane.rowStride
                source.position(start)
                source.limit(start + rowBytes)
                pixels.put(source)
            }
            pixels.flip()
            val frame = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
            try {
                frame.copyPixelsFromBuffer(pixels)
                ByteArrayOutputStream().use { encoded ->
                    check(frame.compress(Bitmap.CompressFormat.JPEG, 45, encoded))
                    encoded.toByteArray().also { require(it.size in 1..47_000) }
                }
            } finally {
                frame.recycle()
            }
        }
    }

    override fun onDestroy() {
        display?.release()
        synchronized(this) {
            reader?.close()
            reader = null
        }
        projection?.stop()
        ticket?.let {
            it.completeExceptionally(IOException("Screen sharing stopped"))
            pending.compareAndSet(it, null)
        }
        super.onDestroy()
    }

    private fun createNotification(): Notification {
        val manager = checkNotNull(getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(NotificationChannel(
            CHANNEL, "Screen sharing", NotificationManager.IMPORTANCE_LOW
        ))
        val stop = PendingIntent.getService(this, 0,
            Intent(this, ScreenCaptureService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("NexaLink is sharing your screen")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop sharing", stop).build())
            .build()
    }

    companion object {
        private const val CHANNEL = "nexalink-screen"
        private const val NOTIFICATION = 124
        private const val STOP = "com.nexalink.app.STOP_SCREEN_SHARE"
        private val pending = AtomicReference<CompletableDeferred<ScreenCaptureService>>()

        fun begin(context: Context, result: Int, data: Intent): CompletableDeferred<ScreenCaptureService> {
            val request = CompletableDeferred<ScreenCaptureService>()
            check(pending.compareAndSet(null, request)) { "A capture session is already active" }
            try {
                context.startForegroundService(Intent(context, ScreenCaptureService::class.java)
                    .putExtra("permission", data).putExtra("result", result))
            } catch (error: Exception) {
                pending.compareAndSet(request, null)
                throw error
            }
            return request
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ScreenCaptureService::class.java))
        }
    }
}
