package com.ashell.sftp

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

object DownloadSaver {
    /** Saves bytes into Downloads/Ashell (API 29+) or app external Downloads (API 26-28). */
    fun save(context: Context, fileName: String, data: ByteArray): String {
        val safeName = fileName.replace(Regex("[/\\\\]"), "_")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Ashell")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                values
            ) ?: error("无法在下载目录创建文件。")
            context.contentResolver.openOutputStream(uri)?.use { stream ->
                stream.write(data)
            } ?: error("无法写入下载目录。")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
            return "Download/Ashell/$safeName"
        }

        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "Ashell")
        dir.mkdirs()
        val file = File(dir, safeName)
        file.writeBytes(data)
        return file.absolutePath
    }

    /** Shares a downloaded text file via the system share sheet. */
    fun share(context: Context, fileName: String, data: ByteArray) {
        val safeName = fileName.replace(Regex("[/\\\\]"), "_")
        val file = File(context.cacheDir, "share_$safeName")
        file.writeBytes(data)
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, safeName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "分享 $safeName"))
    }
}
