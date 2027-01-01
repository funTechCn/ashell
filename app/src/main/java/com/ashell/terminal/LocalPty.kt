package com.ashell.terminal

/** Small JNI bridge that allocates a PTY and runs /system/bin/sh on its slave side. */
object LocalPty {
    init {
        System.loadLibrary("localpty")
    }

    @JvmStatic
    external fun open(rows: Int, cols: Int): Int

    @JvmStatic
    external fun resize(fd: Int, rows: Int, cols: Int)
}
