package com.ashell.sftp

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import android.util.Log
import com.ashell.BuildConfig
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Logger
import java.util.concurrent.Executors

/**
 * JSch's ChannelSftp relies on JDK PipedInputStream, which closes the pipe when the
 * thread that first read from it dies.  Running every SFTP operation on one stable
 * thread prevents "java.io.IOException: Pipe closed" between directory navigations.
 */
object SftpDispatchers {
    val sftp: CoroutineDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "ashell-sftp-io").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    init {
        if (BuildConfig.DEBUG) {
            JSch.setLogger(object : Logger {
                override fun isEnabled(level: Int): Boolean = level <= Logger.DEBUG
                override fun log(level: Int, message: String?) {
                    Log.d("AshellJSch", "[$level] $message")
                }
            })
        }
    }
}
