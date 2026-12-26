package com.gregmking.soonersaid

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Bundle

/** For phones whose button can only open an app. It has no screen: it does what a tap on the keyboard's button does. */
class DictateActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!DictationService.toggle()) startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    companion object {
        fun intent(context: Context): Intent =
            Intent(context, DictateActivity::class.java).setAction(Intent.ACTION_VIEW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)

        private fun entry(context: Context) = ComponentName(context, "com.gregmking.soonersaid.Dictate")

        /** Whether "Dictate" is among the phone's apps. */
        fun listed(context: Context) =
            context.packageManager.getComponentEnabledSetting(entry(context)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED

        fun list(context: Context, on: Boolean) = context.packageManager.setComponentEnabledSetting(
            entry(context), if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP,
        )

        /** Under a long press on the app's icon. */
        fun offerShortcut(context: Context) {
            val shortcut = ShortcutInfo.Builder(context, "dictate").setShortLabel(context.getString(R.string.dictate))
                .setIcon(Icon.createWithResource(context, R.drawable.ic_launcher)).setIntent(intent(context)).build()
            try {
                context.getSystemService(ShortcutManager::class.java)?.dynamicShortcuts = listOf(shortcut)
            } catch (_: RuntimeException) {
                // The launcher has none.
            }
        }
    }
}
