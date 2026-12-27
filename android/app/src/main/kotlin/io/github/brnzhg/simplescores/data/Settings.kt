package io.github.brnzhg.simplescores.data

import android.content.Context
import android.view.KeyEvent
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Preferences for this device. They aren't synced: tablets differ in size, pen and pedal. */
data class Settings(
    val halfTurns: Boolean = false,
    val twoPagesInLandscape: Boolean = true,
    val drawWithFinger: Boolean = false,
    val nextKeys: Set<Int> = defaultNextKeys,
    val previousKeys: Set<Int> = defaultPreviousKeys,
) {
    fun withKey(key: Int, forNext: Boolean) = copy(
        nextKeys = if (forNext) nextKeys + key else nextKeys - key,
        previousKeys = if (forNext) previousKeys - key else previousKeys + key,
    )

    companion object {
        // What page-turn pedals send in their various modes, plus the volume keys.
        val defaultNextKeys = setOf(
            KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_NEXT,
        )
        val defaultPreviousKeys = setOf(
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_MEDIA_PREVIOUS,
        )
    }
}

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val places = context.getSharedPreferences("places", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<Settings> = _state.asStateFlow()

    fun update(change: (Settings) -> Settings) {
        val s = change(_state.value)
        _state.value = s
        prefs.edit {
            putBoolean("halfTurns", s.halfTurns)
            putBoolean("twoPagesInLandscape", s.twoPagesInLandscape)
            putBoolean("drawWithFinger", s.drawWithFinger)
            putStringSet("nextKeys", s.nextKeys.map(Int::toString).toSet())
            putStringSet("previousKeys", s.previousKeys.map(Int::toString).toSet())
        }
    }

    /** Where a piece was left open. */
    fun lastPage(pieceId: String): Int? = places.getInt("$pieceId/page", -1).takeIf { it >= 0 }
    fun lastMarkingSet(pieceId: String): String? = places.getString("$pieceId/set", null)
    fun savePlace(pieceId: String, page: Int, setId: String?) = places.edit {
        putInt("$pieceId/page", page)
        putString("$pieceId/set", setId)
    }

    private fun read(): Settings {
        val d = Settings()
        fun keys(name: String, default: Set<Int>) =
            prefs.getStringSet(name, null)?.mapNotNull { it.toIntOrNull() }?.toSet() ?: default
        return Settings(
            halfTurns = prefs.getBoolean("halfTurns", d.halfTurns),
            twoPagesInLandscape = prefs.getBoolean("twoPagesInLandscape", d.twoPagesInLandscape),
            drawWithFinger = prefs.getBoolean("drawWithFinger", d.drawWithFinger),
            nextKeys = keys("nextKeys", d.nextKeys),
            previousKeys = keys("previousKeys", d.previousKeys),
        )
    }
}
