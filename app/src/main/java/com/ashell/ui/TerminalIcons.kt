package com.ashell.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Small monochrome icons for the compact terminal top bar (Material Design path data). */
object TerminalIcons {
    val History: ImageVector by lazy {
        materialIcon(
            "History",
            "M13 3a9 9 0 0 0-9 9H1l3.89 3.89.07.14L9 12H6a7 7 0 1 1 7 7 " +
                "6.96 6.96 0 0 1-4.95-2.05l-1.42 1.42A8.94 8.94 0 0 0 13 21a9 9 0 0 0 0-18zm-1 5v5" +
                "l4.28 2.54.72-1.21-3.5-2.08V8H12z"
        )
    }

    val Quick: ImageVector by lazy {
        materialIcon("Quick", "M7 2v11h3v9l7-12h-4l4-8z")
    }

    val Folder: ImageVector by lazy {
        materialIcon(
            "Folder",
            "M10 4H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2h-8l-2-2z"
        )
    }

    val Sync: ImageVector by lazy {
        materialIcon(
            "Sync",
            "M12 4V1L8 5l4 4V6c3.31 0 6 2.69 6 6 0 1.01-.25 1.97-.7 2.8l1.46 1.46A7.93 7.93 0 0 0 20 12" +
                "c0-4.42-3.58-8-8-8zm0 14c-3.31 0-6-2.69-6-6 0-1.01.25-1.97.7-2.8L5.24 7.74A7.93 7.93 0 0 0 4 12" +
                "c0 4.42 3.58 8 8 8v3l4-4-4-4v3z"
        )
    }

    /** Material "swap_horiz" used for SSH port forwarding. */
    val Forward: ImageVector by lazy {
        materialIcon(
            "Forward",
            "M6.99 11L3 15l3.99 4v-3H14v-2H6.99v-3zM21 9l-3.99-4v3H10v2h7.01v3L21 9z"
        )
    }

    /** Material "usb" used for ADB device connections. */
    val Adb: ImageVector by lazy {
        materialIcon(
            "Adb",
            "M15 7v4h1v2h-3V5h2l-3-4-3 4h2v8H8v-2.07c.7-.37 1.2-1.08 1.2-1.93 " +
                "0-1.21-.99-2.2-2.2-2.2S4.8 7.79 4.8 9c0 .85.5 1.56 1.2 1.93V13c0 1.11.89 2 2 2h3 " +
                "v3.05c-.71.37-1.2 1.1-1.2 1.95a2.2 2.2 0 1 0 4.4 0c0-.85-.49-1.58-1.2-1.95V15h3 " +
                "c1.11 0 2-.89 2-2v-2h1V7h-4z"
        )
    }

    /** Material "keyboard" used by the ADB remote text input action. */
    val Keyboard: ImageVector by lazy {
        materialIcon(
            "Keyboard",
            "M20 5H4c-1.1 0-1.99.9-1.99 2L2 17c0 1.1.9 2 2 2h16c1.1 0 " +
                "2-.9 2-2V7c0-1.1-.9-2-2-2zm-9 3h2v2h-2V8zm0 3h2v2h-2v-2zM8 8h2v2H8V8z" +
                "m0 3h2v2H8v-2zm-1 2H5v-2h2v2zm0-3H5V8h2v2zm9 7H8v-2h8v2zm0-4h-2v-2h2v2z" +
                "m0-3h-2V8h2v2zm3 3h-2v-2h2v2zm0-3h-2V8h2v2z"
        )
    }

    private fun materialIcon(name: String, pathData: String): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).addPath(
            pathData = addPathNodes(pathData),
            fill = SolidColor(Color.Black)
        ).build()
}
