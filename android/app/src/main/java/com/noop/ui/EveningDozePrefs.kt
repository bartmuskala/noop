package com.noop.ui

import android.content.Context
import com.noop.analytics.EveningDoze

/** Fork: the couch dozes the wearer confirmed as sleep, or dismissed from the Sleep tab (by start minute). */
object EveningDozePrefs {
    private const val CONFIRMED = "fork_evening_doze_confirmed"
    private const val DISMISSED = "fork_evening_doze_dismissed"

    private fun read(ctx: Context, key: String): Set<Long> =
        runCatching { NoopPrefs.of(ctx).getStringSet(key, emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet() }
            .getOrDefault(emptySet())

    private fun write(ctx: Context, key: String, set: Set<Long>) {
        // Keep the last few hundred; older nights are far outside every rescoring window.
        val kept = set.sortedDescending().take(400).map { it.toString() }.toSet()
        NoopPrefs.of(ctx).edit().putStringSet(key, kept).apply()
    }

    /** Loads the confirmed set into the analytics layer. Call once at start. */
    fun install(ctx: Context) { EveningDoze.confirmed = read(ctx, CONFIRMED) }

    fun dismissed(ctx: Context): Set<Long> = read(ctx, DISMISSED)

    fun confirm(ctx: Context, start: Long) {
        val set = read(ctx, CONFIRMED) + EveningDoze.key(start)
        write(ctx, CONFIRMED, set)
        EveningDoze.confirmed = set
        EveningDoze.recent.remove(EveningDoze.key(start))
    }

    fun dismiss(ctx: Context, start: Long) = write(ctx, DISMISSED, read(ctx, DISMISSED) + EveningDoze.key(start))
}
