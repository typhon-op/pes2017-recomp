package com.pes2017.recomp

import android.os.Bundle
import android.widget.Button
import android.widget.TextView

/**
 * LICENCES (P7-T04): what this build ships and under which licence.
 *
 * The list is [Licences.ASSET], read from the APK's assets rather than built in
 * code, so the page is the same text a reader can find in the repository, and
 * [LicencesTest] fails if a component the app actually ships stops being named
 * there. The page states plainly that the game and the community drivers are
 * not distributed: this app carries neither.
 */
class LicencesActivity : LocalizedActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WrapperTheme.apply(this)
        setContentView(R.layout.activity_licences)

        findViewById<Button>(R.id.licences_back).setOnClickListener { finish() }
        val body = findViewById<TextView>(R.id.licences_body)
        body.text = Licences.read(this) ?: getString(R.string.licences_missing)
    }
}
