package com.nexus.player.share

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Build
import com.nexus.player.MainActivity
import com.nexus.player.R

/** Direct Share entry for the share sheet's top row. Android decides the ranking; this only makes us eligible. */
object ShareShortcut {
    private const val ID = "share"
    private const val CATEGORY = "com.nexus.player.category.SHARE" // must match res/xml/shortcuts.xml

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class) // MainActivity is opt-in
    fun publish(context: Context) {
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return
        val shortcut = ShortcutInfo.Builder(context, ID)
            .setShortLabel("Nexus Player")
            .setIcon(Icon.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN))
            .setCategories(setOf(CATEGORY))
            .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setLongLived(true) }
            .build()
        runCatching { manager.addDynamicShortcuts(listOf(shortcut)) }
    }

    /** Usage is one of the signals Android ranks the row by. */
    fun used(context: Context) {
        publish(context)
        runCatching { context.getSystemService(ShortcutManager::class.java)?.reportShortcutUsed(ID) }
    }
}
