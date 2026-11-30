package com.nexalink.app.protocol

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.RequiresApi

private const val MAX_FILE_BYTES = 8 * 1024 * 1024
private const val MAX_CHUNK_BYTES = 32 * 1024

/** Publish only a complete file. The receiving user chooses the display name. */
@RequiresApi(Build.VERSION_CODES.Q)
internal fun receiveDownload(
    context: Context,
    name: String,
    send: (ByteArray) -> Unit,
    receive: () -> ByteArray,
    requireApproval: () -> Unit
) {
    require(name.length in 1..128 && name != "." && name != ".." &&
        name.none { it.isISOControl() || it == '/' || it == '\\' })
    requireApproval()
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
    var published = false
    try {
        send("nexalink-file-ready-v1".toByteArray())
        check(receive().contentEquals("nexalink-file-v1".toByteArray()))
        val end = "nexalink-file-end-v1".toByteArray()
        val chunkOk = "nexalink-file-chunk-ok-v1".toByteArray()
        checkNotNull(resolver.openOutputStream(uri, "w")).use { output ->
            var written = 0
            while (true) {
                val value = receive()
                if (value.contentEquals(end)) break
                check(value.size in 2..(MAX_CHUNK_BYTES + 1) && value[0] == 1.toByte())
                written += value.size - 1
                check(written <= MAX_FILE_BYTES)
                output.write(value, 1, value.size - 1)
                send(chunkOk)
            }
        }
        requireApproval()
        val publish = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        check(resolver.update(uri, publish, null, null) == 1) { "Could not publish the download" }
        published = true
        send("nexalink-file-saved-v1".toByteArray())
    } finally {
        if (!published) resolver.delete(uri, null, null)
    }
}
