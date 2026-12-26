package com.kilombino.pyblockwatch.widget

/**
 * The phone's "open this?" step for a widget or notification tap. The desktop has no widget, and a notification
 * there does not open an activity: only the names the shared notifications build their intents with.
 */
class WidgetOpenActivity : androidx.activity.ComponentActivity() {
    companion object {
        const val EXTRA_TARGET = "target"
        const val EXTRA_URL = "url"
        const val EXTRA_WHAT = "what"
        const val EXTRA_TITLE = "title"
        const val TARGET_APP = "app"
        const val TARGET_CONVERTER = "converter"
        const val TARGET_URL = "url"
    }
}
