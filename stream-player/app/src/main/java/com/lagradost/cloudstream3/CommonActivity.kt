package com.lagradost.cloudstream3

import android.app.Activity
import android.widget.Toast
import java.lang.ref.WeakReference

/**
 * Host-side compatibility bridge for CloudStream extensions that reference
 * the app-owned CommonActivity singleton. The CloudStream library artifact
 * intentionally does not contain this app class, so the host supplies the
 * small UI bridge required by provider code.
 *
 * Keep the Kotlin object shape: extensions link against CommonActivity.INSTANCE
 * and compiler-generated $default overloads.
 */
object CommonActivity {
    private var activityRef: WeakReference<Activity>? = null

    val activity: Activity?
        get() = activityRef?.get()

    @JvmStatic
    fun setActivityInstance(activity: Activity?) {
        activityRef = activity?.let(::WeakReference)
    }

    fun showToast(message: String?, duration: Int? = null) {
        val current = activity ?: return
        if (message.isNullOrBlank()) return
        current.runOnUiThread {
            Toast.makeText(
                current,
                message,
                duration ?: Toast.LENGTH_SHORT
            ).show()
        }
    }

    fun showToast(message: Int, duration: Int? = null) {
        val current = activity ?: return
        current.runOnUiThread {
            runCatching {
                Toast.makeText(
                    current,
                    current.getString(message),
                    duration ?: Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    fun showToast(activity: Activity?, message: String?, duration: Int? = null) {
        if (activity == null || message.isNullOrBlank()) return
        activity.runOnUiThread {
            Toast.makeText(
                activity,
                message,
                duration ?: Toast.LENGTH_SHORT
            ).show()
        }
    }
}
