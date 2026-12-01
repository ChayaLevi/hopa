package com.hopa.catalog.registry

/**
 * The one persisted grant store this process uses. The app container installs
 * it once; the action path reads it per call, so a revoke takes effect on the
 * next step without threading a dependency through every constructor.
 */
object Grants {
    @Volatile
    var store: GrantStore? = null

    /** True when the app has a grant record and it no longer allows `act`. */
    fun refused(app: String): Boolean {
        val current = store ?: return false
        val known = current.list().any { it.app.equals(app, ignoreCase = true) }
        return known && !current.may(app, "act")
    }

    fun reason(app: String): String =
        "$app has no active grant for act; grant it again in Connected apps"
}
