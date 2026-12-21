package io.github.hoons1994.shuttersoundzero.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.core.net.toUri
import io.github.hoons1994.shuttersoundzero.R
import io.github.hoons1994.shuttersoundzero.data.withAppLanguage

/** Notification taps carry only a version tag. Never forward a supplied intent or URL. */
class ReleaseNotesActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            if (savedInstanceState == null) {
                releasePageForTag(intent?.identifier)?.let { openRelease(this, it) }
            }
        } finally {
            finish()
        }
    }
}

internal fun releasePageForTag(tag: String?): String? {
    if (tag == null) return null
    val version = AppVersion.parse(tag) ?: return null
    return LatestRelease(tag, version).pageUrl
}

internal fun openRelease(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: Exception) {
        Toast.makeText(context.withAppLanguage(), R.string.app_update_open_failed, Toast.LENGTH_SHORT).show()
    }
}
