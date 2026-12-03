package ai.opencode.android.server

/**
 * Static facts about the staged upstream runtime. Kept in one place so the Gradle
 * versionName, the staging script, and the About screen cannot drift apart silently.
 */
object ServerConstants {
    /** Upstream opencode release this port stages (tag in anomalyco/opencode). */
    const val UPSTREAM_VERSION = "2.4.4"

    /** Bun runtime line the bundle targets (official android builds). */
    const val BUN_VERSION = "1.4.4"
}