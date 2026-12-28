package io.github.grapedjuice.ytmrs.player

import android.content.SharedPreferences
import io.github.grapedjuice.ytmrs.innertube.Session
import io.github.grapedjuice.ytmrs.innertube.Who
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The streaming quality: the one picked in settings, and until one is, what the account is good
 * for ([QualityRules.effective]). Only a pick is saved, so this never writes.
 */
internal class PickedQuality {
    /** Null: none was ever picked. */
    private var picked: Quality? = null
    private var premium = false
    private val _quality = MutableStateFlow(Quality.Standard)
    val quality: StateFlow<Quality> = _quality.asStateFlow()

    val neverPicked: Boolean
        @Synchronized get() = picked == null

    /** Takes what is saved under [key]; nothing there means none was picked. A pick made before this stands. */
    @Synchronized
    fun read(prefs: SharedPreferences, key: String) {
        if (picked != null) return
        picked = if (prefs.contains(key)) Quality.entries.getOrNull(prefs.getInt(key, 0)) ?: Quality.Standard else null
        update()
    }

    @Synchronized
    fun pick(q: Quality) {
        picked = q
        update()
    }

    /** Whether the signed-in account is known to have Premium. */
    @Synchronized
    fun premium(has: Boolean) {
        premium = has
        update()
    }

    private fun update() {
        _quality.value = QualityRules.effective(picked, premium)
    }
}

/**
 * Finds out whether the signed-in account has Premium, for the quality of someone who never
 * picked one. [follow] runs on [scope], which must run one thing at a time and be the one the
 * account changes on.
 */
internal class PremiumQuality(
    private val scope: CoroutineScope,
    private val account: () -> Session?,
    /** Waits for the saved settings, then says whether the answer is still of use. */
    private val wanted: suspend () -> Boolean,
    private val ask: suspend (Session) -> Boolean,
    private val put: (Boolean) -> Unit,
) {
    private var who: Who? = null
    private var asking: Job? = null

    /** The account may have changed, or a check that failed is worth another try. */
    fun follow() {
        val session = account()
        if (session?.who != who) {
            who = session?.who
            asking?.cancel()
            asking = null
            // Not Premium until the new account is known to be.
            put(false)
        }
        if (session == null || asking?.isActive == true) return
        asking = scope.launch {
            if (!wanted()) return@launch
            val has = withContext(Dispatchers.IO) { ask(session) }
            // An answer for an account that has since gone is dropped.
            if (account()?.who == session.who) put(has)
        }
    }
}
