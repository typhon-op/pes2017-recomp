package com.pes2017.recomp

import android.content.Context
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

/**
 * Every screen this app draws. It does one thing its subclass does not have to
 * remember: before the screen resolves a colour, a string or an inflated
 * layout, its context is put into the language saved in [Prefs]
 * ([Localization.wrap]). That is what makes a newly opened screen, a dialog and
 * a recreated screen all read the same choice, in this process and in the
 * game's.
 *
 * It also hands the choice to Android 13's per-app language once the screen
 * exists, which is the only point at which the framework API can take it.
 * Doing it here rather than in `Application.onCreate` is the fix for the launch
 * that used to come up in the phone's language: without a live window the
 * framework call has no context to act on and is silently dropped.
 */
open class LocalizedActivity : AppCompatActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(Localization.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Localization.syncSystemLocale(this)
    }
}
